package com.nishiyu.lunex.bio.entity.bt;

import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;

/**
 * ビヘイビアツリーの評価器（COMPILATION_SPEC §10.5 PE-4）。ワールドに依存しない（単体テストで参照実装と比べる）。
 * <p>
 * <b>イベント駆動</b>（{@link Mode#EVENT}。既定）: 木の評価（根からたどる判断）は、次のときだけ行う。
 * <ul>
 *   <li>初回・木の組み直し・停止の後（{@code INIT}）と、tick されなかった間の後（{@code RESUME}）</li>
 *   <li>通知（被害・クリック・命令。{@link #post}）</li>
 *   <li>前回の評価で読まれたセンサーの値が変わった（{@code SENSOR}。センサーごとの間隔で見回る）</li>
 *   <li>予約した時刻（{@code DEADLINE}。{@link #wakeAt}。タイマー・期限・確率の当たり）</li>
 *   <li>開始済みの行動（タスク）の完了（{@code TASK}。同じ tick に評価し直す）</li>
 *   <li>依存先を宣言しなかった葉があった（{@code VOLATILE}。次の tick にも評価する）</li>
 * </ul>
 * それ以外の tick はタスクだけを木の順に進める（{@link BtNode#progress}）。
 * <p>
 * <b>参照実装</b>（{@link Mode#REFERENCE}）: PT と同じく毎 tick 根から評価する。単体テストで同じ入力・乱数・時刻の行動列を比べる。
 * <p>
 * 評価の最中に届いた通知は次の tick の評価に回す。評価の間に記憶を書き換えたときは、その値を読む条件のセンサー
 * （{@code lunex:memory} など）が次の見回りで気付く。
 */
public abstract class BtRunner implements BtNode.Context {

    public enum Mode {
        /** 通知・期限・センサーの変化・完了で評価する。 */
        EVENT,
        /** 毎 tick 評価する（PT と同じ。比較用）。 */
        REFERENCE
    }

    private static final int NONE = Integer.MIN_VALUE;

    private Mode mode = Mode.EVENT;
    @Nullable
    private BtNode root;
    private final List<BtNode> ambient = new ArrayList<>();
    private final EnumMap<BtNode.Resource, BtNode> owners = new EnumMap<>(BtNode.Resource.class);

    // ---- 起こす理由 ----
    @Nullable
    private BrainMetrics.Wake wake = BrainMetrics.Wake.INIT;
    private int deadline = Integer.MAX_VALUE;
    private final List<Watch> watches = new ArrayList<>();
    private int arms;
    private boolean volatileWake;
    private boolean evaluating;
    private int epoch;
    private int lastTick = NONE;
    private int throttle = 1;

    // ---- タスク ----
    private List<BtNode> tasks = new ArrayList<>();
    private List<BtNode> collecting = new ArrayList<>();
    private int nextTaskId = 1;
    private int generation;
    private final EnumMap<MobEvent.Kind, MobEvent> lastEvents = new EnumMap<>(MobEvent.Kind.class);
    @Nullable
    private Consumer<TaskResult> taskListener;

    /** 前回の評価で読まれたセンサーと、そのときの値。 */
    private static final class Watch {
        final Sensor sensor;
        final Object value;
        int nextPoll;

        Watch(Sensor sensor, @Nullable Object value, int nextPoll) {
            this.sensor = sensor;
            this.value = value;
            this.nextPoll = nextPoll;
        }
    }

    // ==========================================
    // 設定
    // ==========================================

    public final Mode mode() {
        return mode;
    }

    /** 評価の方式を変える（実行中の行動は中断し、次の tick に評価し直す）。 */
    public final void setMode(Mode mode) {
        if (this.mode == mode) return;
        halt();
        this.mode = mode;
    }

    /** 木を差し替える（実行中の行動は中断する）。次の tick に評価する。 */
    protected final void setTrees(@Nullable BtNode root, List<BtNode> ambient) {
        halt();
        this.root = root;
        this.ambient.clear();
        this.ambient.addAll(ambient);
        generation++;
    }

    @Nullable
    protected final BtNode root() {
        return root;
    }

    public final boolean hasTree() {
        return root != null || !ambient.isEmpty();
    }

    /** 木を組み直した回数（タスクの結末を受け取る側が古い木の結果を見分ける）。 */
    public final int generation() {
        return generation;
    }

    /** タスクの結末を受け取る（テスト・診断用。1 つのタスクにつき 1 回）。 */
    public final void onTaskEnded(@Nullable Consumer<TaskResult> listener) {
        this.taskListener = listener;
    }

    /**
     * センサーの見回りの間引き（1・2・4 倍）。倍率を下げたとき（間引きの解除）は、次の tick にすべてのセンサーを読み直す（再同期）。
     */
    public final void setThrottle(int factor) {
        factor = Math.max(1, factor);
        if (factor < throttle) {
            for (Watch w : watches) w.nextPoll = NONE;
        }
        throttle = factor;
    }

    public final int throttle() {
        return throttle;
    }

    /** 見回りの位相（モブごとにずらす。0〜interval-1）。 */
    protected int phase(int interval) {
        return 0;
    }

    // ==========================================
    // 実行
    // ==========================================

    /** 1 tick 進める。 */
    public final void tickRunner() {
        int now = now();
        if (mode == Mode.REFERENCE) {
            lastTick = now;
            evaluate(BrainMetrics.Wake.REFERENCE);
            return;
        }
        if (lastTick != NONE && now - lastTick > 1 && wake == null) wake = BrainMetrics.Wake.RESUME;
        lastTick = now;
        if (wake == null && now >= deadline) wake = BrainMetrics.Wake.DEADLINE;
        if (wake == null) pollSensors(now);
        if (wake != null) {
            evaluate(wake);
            return;
        }
        if (tasks.isEmpty()) return;
        long t0 = BrainMetrics.on ? System.nanoTime() : 0;
        boolean done = false;
        int steps = 0;
        for (int i = 0; i < tasks.size(); i++) {
            steps++;
            if (tasks.get(i).progress(this)) done = true;
        }
        tasks.removeIf(t -> !t.isActive());
        if (BrainMetrics.on) BrainMetrics.task(System.nanoTime() - t0, steps);
        if (done) evaluate(BrainMetrics.Wake.TASK);
    }

    private void pollSensors(int now) {
        if (watches.isEmpty()) return;
        long t0 = BrainMetrics.on ? System.nanoTime() : 0;
        int polls = 0;
        for (Watch w : watches) {
            if (now < w.nextPoll) continue;
            polls++;
            Object v = w.sensor.read(this);
            w.nextPoll = nextPoll(w.sensor, now);
            if (!w.sensor.same(w.value, v)) {
                wake = BrainMetrics.Wake.SENSOR;
                break;
            }
        }
        if (BrainMetrics.on) BrainMetrics.sense(System.nanoTime() - t0, polls);
    }

    private int nextPoll(Sensor sensor, int now) {
        int interval = sensor.interval() * throttle;
        return BtSensing.nextScan(phase(interval), now + 1, interval);
    }

    private void evaluate(BrainMetrics.Wake reason) {
        long t0 = BrainMetrics.on ? System.nanoTime() : 0;
        wake = null;
        evaluating = true;
        epoch++;
        deadline = Integer.MAX_VALUE;
        watches.clear();
        arms = 0;
        volatileWake = false;
        collecting.clear();
        try {
            for (BtNode n : ambient) n.tick(this);
            if (root != null) root.tick(this);
        } finally {
            evaluating = false;
        }
        List<BtNode> swap = tasks;
        tasks = collecting;
        collecting = swap;
        collecting.clear();
        // 同じ評価の中で始まって中断されたタスク（並列の打ち切りなど）は、毎 tick 評価なら次の tick にもまた始まる。次の tick にも評価する
        for (int i = tasks.size() - 1; i >= 0; i--) {
            if (!tasks.get(i).isActive()) {
                tasks.remove(i);
                volatileWake = true;
            }
        }
        if (mode == Mode.EVENT && wake == null) {
            // 依存先を宣言しなかった葉があった。または木が実行中なのに、進めるタスクも起こす理由もない（組み立てノードだけが実行中）
            if (volatileWake || (arms == 0 && tasks.isEmpty() && anyActive())) wake = BrainMetrics.Wake.VOLATILE;
        }
        if (BrainMetrics.on) BrainMetrics.decide(System.nanoTime() - t0, reason);
    }

    private boolean anyActive() {
        if (root != null && root.isActive()) return true;
        for (BtNode n : ambient) if (n.isActive()) return true;
        return false;
    }

    /** 実行中のノードをすべて中断する（片付けを呼ぶ）。次の tick に根から評価し直す。 */
    public void halt() {
        if (root != null) root.halt(this, BtNode.HALTED);
        for (BtNode n : ambient) n.halt(this, BtNode.HALTED);
        owners.clear();
        tasks.clear();
        watches.clear();
        deadline = Integer.MAX_VALUE;
        wake = BrainMetrics.Wake.INIT;
    }

    /** 通知を受け付ける。評価の最中なら次の tick に回す。 */
    public final void post(MobEvent event) {
        lastEvents.put(event.kind(), event);
        if (wake == null) wake = BrainMetrics.Wake.EVENT;
    }

    // ==========================================
    // 診断
    // ==========================================

    /** 評価した回数。 */
    public final int evaluations() {
        return epoch;
    }

    /** 次の tick に評価するか（その理由。無ければ null）。 */
    @Nullable
    public final BrainMetrics.Wake pendingWake() {
        return wake;
    }

    /** 予約した時刻（無ければ {@link Integer#MAX_VALUE}）。 */
    public final int deadline() {
        return deadline;
    }

    /** 見回っているセンサーの種類（評価で読まれた順）。 */
    public final List<String> watchedSensors() {
        List<String> out = new ArrayList<>(watches.size());
        for (Watch w : watches) out.add(w.sensor.kind());
        return out;
    }

    /** 進めているタスクの表示名。 */
    public final List<String> runningTasks() {
        List<String> out = new ArrayList<>(tasks.size());
        for (BtNode t : tasks) out.add(t.label());
        return out;
    }

    // ==========================================
    // BtNode.Context
    // ==========================================

    @Override
    public void claim(BtNode.Resource resource, BtNode owner) {
        owners.put(resource, owner);
    }

    @Override
    public boolean release(BtNode.Resource resource, BtNode owner) {
        if (owners.get(resource) != owner) return false;
        owners.remove(resource);
        return true;
    }

    @Nullable
    @Override
    public final Object sense(Sensor sensor) {
        Object v = sensor.read(this);
        if (evaluating && mode == Mode.EVENT) {
            arms++;
            for (Watch w : watches) if (w.sensor == sensor) return v;
            watches.add(new Watch(sensor, v, nextPoll(sensor, now())));
        }
        return v;
    }

    @Override
    public final void wakeAt(int tick) {
        arms++;
        if (tick < deadline) deadline = tick;
    }

    @Override
    public final void watchEvent(MobEvent.Kind kind) {
        arms++;
    }

    @Override
    public final void volatileLeaf(BtNode leaf) {
        if (evaluating) volatileWake = true;
    }

    @Override
    public final int armCount() {
        return arms;
    }

    @Override
    public final int epoch() {
        return epoch;
    }

    @Override
    public int taskStarted(BtNode leaf) {
        return nextTaskId++;
    }

    @Override
    public final void taskRunning(BtNode leaf) {
        if (evaluating) collecting.add(leaf);
    }

    @Override
    public void taskEnded(BtNode leaf, TaskResult result) {
        if (taskListener != null) taskListener.accept(result);
    }

    /** 技の発動（技の ID、発動した tick、技を始めた tick）。 */
    public record SkillUse(String skill, int tick, int startedAt) {
    }

    private final ArrayDeque<SkillUse> skillUses = new ArrayDeque<>();

    @Override
    public final void skillActivated(String skill, int startedAt) {
        if (skillUses.size() >= 16) skillUses.removeFirst();
        skillUses.addLast(new SkillUse(skill, now(), startedAt));
    }

    /** 直近の技の発動（古い順。最大 16 件）。 */
    public final List<SkillUse> skillUses() {
        return List.copyOf(skillUses);
    }

    @Nullable
    @Override
    public final MobEvent lastEvent(MobEvent.Kind kind) {
        return lastEvents.get(kind);
    }
}
