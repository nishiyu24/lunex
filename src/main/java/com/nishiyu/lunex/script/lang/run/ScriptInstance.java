package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * プログラムを動かす 1 個体（コンピューター 1 台・モブ 1 体など、ホスト 1 つ）の実行状態。命令列は個体どうしで共有し、変数・タスク・購読は個体に閉じる。
 *
 * <p>所有スレッド（サーバーならサーバースレッド）だけが進める。他のスレッド（HTTP などの仮想スレッド）から呼べるのは {@link #dispatch}、
 * {@link HostOp} の完了、{@link #completeHostOp}・{@link #failHostOp} だけで、どれも受付順に待ち行列へ入り、次の tick の開始時に
 * 所有スレッドで反映する（処理中に届いた通知は次の tick に回る。§5.2）。ホストへの誤りの通知も所有スレッドだけから行う。
 * 完了の値は渡した後に書き換えないこと（Lunex の値への変換は所有スレッドで行う）。
 *
 * <p>個体どうしは {@link CompiledProgram} と {@link Natives} を共有するだけなので、別々の個体を別々のスレッドが同時に進めてもよい
 * （登録した関数がスレッド安全である限り）。1 つの個体を 2 つのスレッドから進めてはいけない。
 *
 * <pre>{@code
 * ScriptInstance inst = ScriptInstance.create(program, natives, host, Limits.DEFAULT);
 * inst.start();               // void Main() をタスクとして動かす
 * scheduler.add(inst);
 * scheduler.tick();            // tick ごと
 * byte[] saved = inst.save(); // tick の間で保存
 * }</pre>
 */
public final class ScriptInstance {

    /** 同期の呼び出しの結果。 */
    public record InvokeResult(boolean ok, Object value, ScriptError error) {
    }

    /** 読み込めない（プログラムが使う関数がホストにない）。 */
    public static final class LinkException extends IllegalStateException {
        private final Set<String> missing;

        LinkException(Set<String> missing) {
            super("missing natives: " + missing);
            this.missing = missing;
        }

        public Set<String> missing() {
            return missing;
        }
    }

    record Subscription(long id, String event, Object function) {
    }

    /**
     * ホストが持ち続ける値（PE-5）。AI の木（{@code Main} が返した値）・イベントの関数など、スクリプトの変数からは届かないが
     * ホストが後で使う値を、名前（{@code tag}）付きで個体に結び付ける。保存・復元される（共有と循環も保つ）。
     */
    public record Pin(String tag, Object value) {
    }

    sealed interface Intake permits EventIntake, CompletionIntake {
    }

    record EventIntake(String event, Object[] args) implements Intake {
    }

    record CompletionIntake(long opId, int generation, Object value, String error) implements Intake {
    }

    private static final int MAX_ERROR_LOG = 64;

    private final CompiledProgram program;
    private final Natives natives;
    private final ScriptHost host;
    private final Limits limits;
    final Interpreter interp;

    final Object[] module;
    long clock;
    volatile int generation;
    long nextFiberId = 1;
    long nextTaskId = 1;
    long nextOpId = 1;
    long nextSubscriptionId = 1;
    long rng;
    boolean started;
    volatile boolean stopped;

    final ArrayDeque<Fiber> ready = new ArrayDeque<>();
    /** 動いている（完了していない）タスク。 */
    final LinkedHashMap<Long, Fiber> fibers = new LinkedHashMap<>();
    final TreeSet<ScriptTask> timers = new TreeSet<>(Comparator.comparingLong((ScriptTask t) -> t.deadline).thenComparingLong(t -> t.id));
    /** 結果を待っている外部の処理（ID → タスク）。 */
    final LinkedHashMap<Long, ScriptTask> hostOps = new LinkedHashMap<>();
    final List<Subscription> subscriptions = new ArrayList<>();
    final List<Pin> pins = new ArrayList<>();
    final ConcurrentLinkedQueue<Intake> intake = new ConcurrentLinkedQueue<>();
    private final AtomicInteger intakeCount = new AtomicInteger();
    /** 待ち行列にあるイベントの数（完了は上限に数えない。完了を捨てると待っているタスクが止まったままになるため）。 */
    private final AtomicInteger queuedEvents = new AtomicInteger();
    private final AtomicInteger rejectedEvents = new AtomicInteger();
    private volatile String firstRejectedEvent;

    private final List<ScriptError> errors = new ArrayList<>();
    private long errorCount;
    /** 失敗したとき、だれも待っていなかったタスク。この tick のうちに await されなければ通知する（PC-6g）。 */
    private final List<Unobserved> unobserved = new ArrayList<>();

    /** @param thrown そのときの {@link ScriptError#thrown}（同じ 1 回の throw を待っていた 2 つのタスクは、1 度だけ知らせる） */
    private record Unobserved(ScriptTask task, int thrown) {
    }

    /** この tick は飛ばす（{@link ScriptScheduler} が書く）。 */
    boolean paused;
    /** 保存する状態が変わったか（{@link #takeChanged}）。 */
    private boolean changed;
    /** {@link #runReady}・{@link #invoke} の入れ子の深さ。 */
    private int running;
    /** 実行した命令の累計（{@link #invoke} と {@link #runReady}。所有スレッドだけが書く）。 */
    private long instructions;
    private final AtomicInteger staleCompletions = new AtomicInteger();
    private int duplicateCompletions;

    private ScriptInstance(CompiledProgram program, Natives natives, ScriptHost host, Limits limits) {
        this.program = program;
        this.natives = natives;
        this.host = host;
        this.limits = limits;
        this.module = new Object[program.moduleSlots()];
        java.util.Arrays.fill(module, Values.UNSET);
        this.interp = new Interpreter(this);
    }

    /**
     * 個体を作り、一番外側の const と関数を用意する（{@code Main} はまだ呼ばない）。
     *
     * @throws LinkException プログラムが使う関数がホストにない
     * @throws ScriptError   一番外側の const の計算に失敗した
     */
    public static ScriptInstance create(CompiledProgram program, Natives natives, ScriptHost host, Limits limits) {
        return create(program, natives, host, limits, 0);
    }

    /** 乱数の種を決めて作る（フィールドの初期値も乱数を使える。PC-6i）。 */
    public static ScriptInstance create(CompiledProgram program, Natives natives, ScriptHost host, Limits limits, long seed) {
        ScriptInstance inst = blank(program, natives, host, limits);
        inst.rng = seed;
        Closure init = new Closure(program.function(0), new Cell[0]);
        InvokeResult r = inst.invoke(init);
        if (!r.ok()) throw r.error();
        return inst;
    }

    /** 中身のない個体（復元で使う）。 */
    static ScriptInstance blank(CompiledProgram program, Natives natives, ScriptHost host, Limits limits) {
        Set<String> missing = natives.missing(program.requiredNatives());
        if (!missing.isEmpty()) throw new LinkException(missing);
        return new ScriptInstance(program, natives, host == null ? new ScriptHost() {
        } : host, limits);
    }

    // ==================================================================
    // 外から使う
    // ==================================================================

    public CompiledProgram program() {
        return program;
    }

    public Natives natives() {
        return natives;
    }

    public ScriptHost host() {
        return host;
    }

    public Limits limits() {
        return limits;
    }

    /** 個体の時刻（ホストが動いた tick の数）。{@code Wait(n)} はこの時刻で n 後に再開できる。 */
    public long clock() {
        return clock;
    }

    /** 世代。停止と復元で変わり、古い世代の完了は捨てる。 */
    public int generation() {
        return generation;
    }

    public boolean isStopped() {
        return stopped;
    }

    public boolean isStarted() {
        return started;
    }

    /**
     * {@code Main} をタスクとして始める（コンピューターの {@code void Main()} など）。最初の tick から動く。
     * 復元した個体はもう始まっているので呼べない（初期化を 2 度しない）。
     */
    public ScriptTask start(Object... args) {
        Closure main = entry();
        started = true;
        Fiber f = newFiber(main, convert(args));
        makeReady(f);
        return f.task;
    }

    /** {@code Main} を同期で呼ぶ（AI の {@code Node Main(Mob mob)} など。await は使えず、{@link Limits#syncBudget()} を超えたら誤り）。 */
    public InvokeResult invokeMain(Object... args) {
        Closure main = entry();
        started = true;
        return invoke(main, args);
    }

    private Closure entry() {
        if (stopped) throw new IllegalStateException("stopped");
        if (started) throw new IllegalStateException("already started");
        if (program.entrySlot() < 0) throw new IllegalStateException("the program has no Main");
        return (Closure) module[program.entrySlot()];
    }

    /**
     * 関数の値を同期で呼ぶ（AI の条件・判断など）。完了していない処理は待てない。命令数が {@link Limits#syncBudget()} を超えたら誤り。
     * 誤りはホストへ通知したうえで結果にも入る。
     */
    public InvokeResult invoke(Object function, Object... args) {
        if (stopped) return new InvokeResult(false, null, new ScriptError(RuntimeCode.STOPPED));
        changed = true;
        running++;
        try {
            return invokeInner(function, args);
        } finally {
            running--;
            reportUnobserved();
            endRun();
        }
    }

    private InvokeResult invokeInner(Object function, Object[] args) {
        Object[] a = convert(args);
        Interpreter.Budget b = new Interpreter.Budget(limits.syncBudget());
        if (function instanceof MethodRef m) {
            Fiber f = syncFiber();
            try {
                Object r = interp.invoke(f, m, a);
                if (f.frames.isEmpty()) return new InvokeResult(true, r, null);
            } catch (ScriptError e) {
                report(e);
                return new InvokeResult(false, null, e);
            }
            throw new IllegalArgumentException("cannot invoke " + m.name() + " synchronously");
        }
        if (!(function instanceof Closure c)) throw new IllegalArgumentException("not a function: " + function);
        Fiber f = syncFiber();
        f.frames.add(Interpreter.newFrame(c, a));
        interp.run(f, b);
        instructions += limits.syncBudget() - Math.max(0, b.remaining);
        ScriptTask t = f.task;
        if (t.state == ScriptTask.State.DONE) return new InvokeResult(true, t.result, null);
        return new InvokeResult(false, null, t.error);
    }

    private Fiber syncFiber() {
        Fiber f = new Fiber(0, new ScriptTask(0, ScriptTask.Kind.FIBER));
        f.sync = true;
        return f;
    }

    private static Object[] convert(Object[] args) {
        Object[] a = new Object[args.length];
        for (int i = 0; i < args.length; i++) a[i] = Values.fromJava(args[i]);
        return a;
    }

    /**
     * イベントを通知する（他のスレッドからでもよい）。次の tick の開始時に、購読した関数を受付順にタスクとして動かす。
     * 待ち行列が満杯なら受け付けず、誤りを通知して false を返す（黙って捨てない）。
     */
    public boolean dispatch(String event, Object... args) {
        if (stopped) return false;
        Object[] converted = convert(args);
        natives.tagEventArgs(event, converted);
        while (true) {
            int n = queuedEvents.get();
            if (n >= limits.maxQueuedEvents()) {
                // 他のスレッドからホストへ通知しない。数えておき、次の tick の開始時に所有スレッドでまとめて通知する
                if (rejectedEvents.getAndIncrement() == 0) firstRejectedEvent = event;
                return false;
            }
            if (queuedEvents.compareAndSet(n, n + 1)) break;
        }
        intakeCount.incrementAndGet();
        intake.add(new EventIntake(event, converted));
        return true;
    }

    /** 受け付けて、まだ tick に反映していないイベント・完了があるか。 */
    public boolean hasPendingIntake() {
        return intakeCount.get() > 0;
    }

    /** 停止する。タスク・時間待ち・購読・外部の処理の待ちを解放し、世代を変える（後から届く完了は捨てる）。 */
    public void stop() {
        if (lineSaved) line.setLength(0); // 保存した行は、復元した側が続きと合わせて渡す（ここで渡すと 2 度になる）
        flushLine();
        stopped = true;
        generation++;
        ready.clear();
        for (Fiber f : fibers.values()) {
            f.state = Fiber.State.DONE;
            f.frames.clear();
        }
        fibers.clear();
        timers.clear();
        hostOps.clear();
        subscriptions.clear();
        pins.clear();
        unobserved.clear();
        intake.clear();
        intakeCount.set(0);
        queuedEvents.set(0);
        rejectedEvents.set(0);
    }

    /** 実行状態を保存する（tick の間に呼ぶ）。 */
    public byte[] save() {
        byte[] data = Snapshot.save(this);
        lineSaved = true;
        return data;
    }

    /** 保存した実行状態から個体を作り直す。{@code Main} と一番外側の初期化はやり直さない。 */
    public static Snapshot.Result restore(CompiledProgram program, Natives natives, ScriptHost host, Limits limits, byte[] data) {
        return Snapshot.restore(program, natives, host, limits, data);
    }

    /** これまでの実行時の誤り（新しい 64 件まで）。 */
    public List<ScriptError> errors() {
        return List.copyOf(errors);
    }

    public long errorCount() {
        return errorCount;
    }

    /**
     * 前に呼んでから、保存する状態が変わったか。何かを実行した・時間待ちが減った・届いたものがあるときに true。
     * 時刻だけが進んだときは数えない（プログラムからは見えないので、戻っても結果が同じ）。
     */
    public boolean takeChanged() {
        boolean out = changed || hasPendingIntake();
        changed = false;
        return out;
    }

    /** 動いている（完了していない）タスクの数。 */
    public int liveTasks() {
        return fibers.size();
    }

    /** 次の tick に動けるタスクがあるか。 */
    public boolean hasReadyTasks() {
        return !ready.isEmpty();
    }

    public int subscriptionCount() {
        return subscriptions.size();
    }

    public int pendingHostOps() {
        return hostOps.size();
    }

    public int pendingTimers() {
        return timers.size();
    }

    /** 実行した命令の累計（同期の呼び出しとタスク。予算を超えた分は数えない）。 */
    public long instructions() {
        return instructions;
    }

    /** {@code event} を購読しているか（ホストが通知を省く判断に使う。所有スレッドから呼ぶ。PL-6）。 */
    public boolean isSubscribed(String event) {
        for (Subscription s : subscriptions) if (s.event().equals(event)) return true;
        return false;
    }

    // ==================================================================
    // ホストが持ち続ける値（PE-5）
    // ==================================================================

    /** 値を名前付きで結び付ける（保存・復元される）。上限は {@link Limits#maxTasks()} 個。 */
    public void pin(String tag, Object value) {
        if (pins.size() >= limits.maxTasks()) throw new ScriptError(RuntimeCode.TOO_MANY_TASKS, limits.maxTasks());
        pins.add(new Pin(tag, Values.fromJava(value)));
    }

    /** 名前と値が等しい（{@link Values#equal}）結び付けのうち、最後の 1 つを外す。外したら true。 */
    public boolean unpin(String tag, Object value) {
        for (int i = pins.size() - 1; i >= 0; i--) {
            Pin p = pins.get(i);
            if (p.tag().equals(tag) && Values.equal(p.value(), value)) {
                pins.remove(i);
                return true;
            }
        }
        return false;
    }

    /** 結び付けた値（結び付けた順）。 */
    public List<Pin> pins() {
        return List.copyOf(pins);
    }

    /** 名前の値（最初のもの。なければ null）。 */
    public Object pinned(String tag) {
        for (Pin p : pins) if (p.tag().equals(tag)) return p.value();
        return null;
    }

    /** 古い世代から届いて捨てた完了の数。 */
    public int staleCompletions() {
        return staleCompletions.get();
    }

    /** 同じ処理の 2 度目以降の完了として捨てた数。 */
    public int duplicateCompletions() {
        return duplicateCompletions;
    }

    // ==================================================================
    // tick（ScriptScheduler から）
    // ==================================================================

    /** tick の開始: 時刻を進め、期限の来た時間待ちと、受付順のイベント・完了を受け取る。 */
    void beginTick() {
        if (stopped) return;
        clock++;
        if (!timers.isEmpty() || hasPendingIntake()) changed = true;
        while (!timers.isEmpty() && timers.first().deadline <= clock) {
            ScriptTask t = timers.pollFirst();
            if (t.state != ScriptTask.State.PENDING) continue;
            t.state = ScriptTask.State.DONE;
            wakeTask(t);
        }
        int rejected = rejectedEvents.getAndSet(0);
        if (rejected > 0) {
            report(new ScriptError(RuntimeCode.EVENT_QUEUE_FULL, firstRejectedEvent, limits.maxQueuedEvents(), rejected));
        }
        int n = intakeCount.get();
        for (int i = 0; i < n; i++) {
            Intake x = intake.poll();
            if (x == null) break;
            intakeCount.decrementAndGet();
            switch (x) {
                case EventIntake e -> {
                    queuedEvents.decrementAndGet();
                    deliverEvent(e);
                }
                case CompletionIntake c -> deliverCompletion(c);
            }
        }
    }

    private void deliverEvent(EventIntake e) {
        for (Subscription s : List.copyOf(subscriptions)) {
            if (!s.event().equals(e.event())) continue;
            if (s.function() instanceof Closure c) {
                try {
                    makeReady(newFiber(c, e.args().clone()));
                } catch (ScriptError err) {
                    report(err);
                }
            } else {
                invoke(s.function(), e.args());
            }
        }
    }

    private void deliverCompletion(CompletionIntake c) {
        if (c.generation() != generation) {
            staleCompletions.incrementAndGet();
            return;
        }
        ScriptTask t = hostOps.remove(c.opId());
        if (t == null || t.state != ScriptTask.State.PENDING) {
            duplicateCompletions++;
            return;
        }
        if (c.error() != null) {
            t.state = ScriptTask.State.FAILED;
            t.error = new ScriptError(RuntimeCode.HOST_ERROR, t.hostKind, c.error());
        } else {
            try {
                t.result = natives.tagTaskResult(t.nativeKey, Values.fromJava(c.value()));
                t.state = ScriptTask.State.DONE;
            } catch (IllegalArgumentException ex) {
                t.state = ScriptTask.State.FAILED;
                t.error = new ScriptError(RuntimeCode.HOST_ERROR, t.hostKind, ex.getMessage());
            }
        }
        wakeTask(t);
    }

    /**
     * 動けるタスクを、予算 {@code allowance} の範囲で受付順に進める。1 タスクは 1 tick に {@link Limits#taskBudget()} まで。
     * 予算切れで止めたタスクは次の tick に続きから動く。使った命令数を返す。
     */
    long runReady(long allowance) {
        if (stopped) return 0;
        if (!ready.isEmpty()) changed = true;
        running++;
        try {
            return runReadyInner(allowance);
        } finally {
            running--;
            reportUnobserved();
            endRun();
        }
    }

    /** だれも受け取らなかった失敗を知らせる（一番外側の実行が終わったとき）。 */
    private void reportUnobserved() {
        if (running > 0 || unobserved.isEmpty()) return;
        List<Unobserved> failed = new ArrayList<>(unobserved);
        unobserved.clear();
        Map<ScriptError, Set<Integer>> done = new IdentityHashMap<>();
        for (Unobserved u : failed) {
            if (stopped) return;
            if (!u.task().observed && done.computeIfAbsent(u.task().error, e -> new HashSet<>()).add(u.thrown())) report(u.task().error);
        }
    }

    private long runReadyInner(long allowance) {
        long used = 0;
        List<Fiber> deferred = new ArrayList<>();
        while (used < allowance && !ready.isEmpty() && !stopped) {
            Fiber f = ready.poll();
            if (f.state != Fiber.State.READY || fibers.get(f.id) != f) continue;
            if (f.lastRunTick == clock) {
                deferred.add(f);
                continue;
            }
            f.lastRunTick = clock;
            long slice = Math.min(limits.taskBudget(), allowance - used);
            Interpreter.Budget b = new Interpreter.Budget(slice);
            interp.run(f, b);
            used += slice - b.remaining;
        }
        ready.addAll(deferred);
        instructions += used;
        return used;
    }

    // ==================================================================
    // 実行器から
    // ==================================================================

    Fiber newFiber(Closure c, Object[] args) {
        if (fibers.size() >= limits.maxTasks()) throw new ScriptError(RuntimeCode.TOO_MANY_TASKS, limits.maxTasks());
        ScriptTask t = new ScriptTask(nextTaskId++, ScriptTask.Kind.FIBER);
        Fiber f = new Fiber(nextFiberId++, t);
        f.frames.add(Interpreter.newFrame(c, args));
        fibers.put(f.id, f);
        return f;
    }

    void makeReady(Fiber f) {
        f.state = Fiber.State.READY;
        ready.add(f);
    }

    void completeFiber(Fiber f, Object value) {
        f.state = Fiber.State.DONE;
        fibers.remove(f.id);
        f.task.state = ScriptTask.State.DONE;
        f.task.result = value;
        wakeTask(f.task);
    }

    void failFiber(Fiber f, ScriptError e) {
        f.state = Fiber.State.DONE;
        f.frames.clear();
        if (f.waitingOn != null) {
            f.waitingOn.waiters.remove(f);
            f.waitingOn = null;
        }
        if (!f.sync) fibers.remove(f.id);
        f.task.state = ScriptTask.State.FAILED;
        f.task.error = e;
        if (!e.reported) {
            // 待っている側があれば、その側が受けるか失敗する。なければ、すぐ後で await されるかもしれないので実行の終わりに知らせる
            if (f.sync) report(e);
            else if (f.task.waiters.isEmpty()) unobserved.add(new Unobserved(f.task, e.thrown));
        }
        wakeTask(f.task);
    }

    void wakeTask(ScriptTask t) {
        if (t.waiters.isEmpty()) return;
        List<Fiber> ws = new ArrayList<>(t.waiters);
        t.waiters.clear();
        for (Fiber w : ws) {
            w.waitingOn = null;
            if (t.state == ScriptTask.State.DONE) w.resumeValue = t.result;
            else w.resumeError = t.error;
            makeReady(w);
        }
    }

    void report(ScriptError e) {
        flushLine();
        e.reported = true;
        errorCount++;
        errors.add(e);
        if (errors.size() > MAX_ERROR_LOG) errors.remove(0);
        host.reportError(e);
    }

    ScriptTask timer(int ticks) {
        ScriptTask t = new ScriptTask(nextTaskId++, ScriptTask.Kind.TIMER);
        t.deadline = clock + ticks;
        timers.add(t);
        return t;
    }

    HostOp beginHostOp(String kind, String payload) {
        ScriptTask t = new ScriptTask(nextTaskId++, ScriptTask.Kind.HOST);
        t.hostKind = kind;
        t.payload = payload;
        t.opId = nextOpId++;
        hostOps.put(t.opId, t);
        return new HostOp(this, t, generation);
    }

    void enqueueCompletion(long opId, int generation, Object value, String error) {
        if (stopped || generation != this.generation) {
            staleCompletions.incrementAndGet(); // 停止・復元より前の世代（待ち行列に積まない）
            return;
        }
        intakeCount.incrementAndGet();
        intake.add(new CompletionIntake(opId, generation, value, error));
    }

    long subscribe(String event, Object function) {
        if (!(function instanceof Closure) && !(function instanceof MethodRef)) {
            throw new ScriptError(RuntimeCode.NULL_REFERENCE, "handler");
        }
        if (subscriptions.size() >= limits.maxTasks()) throw new ScriptError(RuntimeCode.TOO_MANY_TASKS, limits.maxTasks());
        long id = nextSubscriptionId++;
        subscriptions.add(new Subscription(id, event, function));
        return id;
    }

    /**
     * 購読を外す（C# の {@code -=}）。同じイベントで同じ関数（{@link Values#equal}: 同じメソッドか、同じ所で作り同じ変数をとらえた
     * ラムダ）の購読のうち、最後の 1 つを外す。なければ何もしない（null も何もしない）。外したら true。
     */
    boolean unsubscribe(String event, Object function) {
        if (function == null) return false;
        for (int i = subscriptions.size() - 1; i >= 0; i--) {
            Subscription s = subscriptions.get(i);
            if (s.event().equals(event) && Values.equal(s.function(), function)) {
                subscriptions.remove(i);
                return true;
            }
        }
        return false;
    }

    void log(String text) {
        flushLine();
        host.log(text);
    }

    // ---- Console.Write（PC-6h）。ホストの記録は 1 行ずつなので、改行までためて渡す ----

    /** まだ改行していない {@code Console.Write} の文字。 */
    final StringBuilder line = new StringBuilder();
    /** {@link #line} の今の中身を {@link #save} した。 */
    private boolean lineSaved;

    void write(String text) {
        int from = 0;
        for (int at = text.indexOf('\n'); at >= 0; at = text.indexOf('\n', from)) {
            writeLine(text.substring(from, at));
            from = at + 1;
        }
        if (line.length() + text.length() - from > limits.maxStringLength()) flushLine();
        line.append(text, from, text.length());
        lineSaved = false;
    }

    void writeLine(String text) {
        if (line.length() + text.length() > limits.maxStringLength()) flushLine();
        String whole = line.isEmpty() ? text : line + text;
        line.setLength(0);
        host.log(whole);
    }

    /** ためた文字を 1 行として渡す。 */
    private void flushLine() {
        if (line.isEmpty()) return;
        String text = line.toString();
        line.setLength(0);
        host.log(text);
    }

    /** 実行の終わり: 次の tick に続きを動かすタスクがなければ、ためた文字を渡す（予算の切れ目では行を分けない）。 */
    private void endRun() {
        if (running == 0 && ready.isEmpty()) flushLine();
    }

    double nextRandom() {
        rng += 0x9E3779B97F4A7C15L;
        long z = rng;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z = z ^ (z >>> 31);
        return (z >>> 11) * 0x1.0p-53;
    }

    void checkString(String s) {
        if (s.length() > limits.maxStringLength()) throw new ScriptError(RuntimeCode.STRING_TOO_LONG, limits.maxStringLength());
    }

    /**
     * 外部の処理の完了を ID と世代で届ける（{@link HostOp} を持たず、自分の記録から個体を引き直すホスト向け）。
     * 世代が違えば捨てる（停止・復元より前に始めた処理の完了）。
     */
    public void completeHostOp(long opId, int generation, Object value) {
        enqueueCompletion(opId, generation, value, null);
    }

    public void failHostOp(long opId, int generation, String message) {
        enqueueCompletion(opId, generation, null, message == null ? "failed" : message);
    }

    /** 復元: 受け付け待ちのイベントを戻す。 */
    void restoreIntake(EventIntake e) {
        queuedEvents.incrementAndGet();
        intakeCount.incrementAndGet();
        intake.add(e);
    }
}
