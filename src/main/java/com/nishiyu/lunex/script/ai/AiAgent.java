package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptArray;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.ScriptHost;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.run.Snapshot;

import java.util.ArrayDeque;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 共有 AI を動かす個体 1 体の、ワールドに依存しない部分（PE-5。COMPILATION_SPEC §10.5 PE・DESIGN_PLAN.md B §5.5）。
 * <p>
 * <b>スレッド</b>: スクリプトは並列の区間（{@link AiRunner}）でワーカーが動かす（{@link #work}）。それ以外のメソッドは主スレッドが、
 * 区間の外で呼ぶ。区間の開始と終了で前後関係ができるので、同期は要らない。1 つの個体を 2 つのワーカーが同時に動かすことはない。
 * <p>
 * <b>1 回の区間でする仕事</b>（受付順）: (1) 初期化（復元か {@code Main}）、(2) 届いたイベントの関数、(3) 要求された行動の関数（{@code Bt.Run}）、
 * (4) 条件の関数（{@code Bt.When}・{@code Bt.Check}）。条件は、イベント・行動・観測の値・取っ手の写しが変わったときだけ計算し直す
 * （条件は観測した値だけを読み、代入・乱数・時刻を使えない（{@code observe}）ので、それ以外では値が変わらない）。
 * 結果は主スレッドが区間の後に受け取り、次の tick の木の評価で使う（約 1 tick 遅れる）。
 * <p>
 * <b>失敗</b>: 初期化・イベント・行動・条件のどれかが誤り（予算超過 {@code SYNC_BUDGET} を含む）になったら、この個体の AI を止める
 * （{@link State#FAILED}）。ほかの個体と共有するのは命令列と関数の結び付けだけなので、影響はこの個体に閉じる。
 * 観測の値がまだないとき（{@link RuntimeCode#NOT_READY}）は誤りにせず、主スレッドが値を用意した次の区間でやり直す。
 */
public final class AiAgent implements ScriptHost {

    public enum State {
        /** まだ初期化していない（次の区間で復元か main）。 */
        NEW,
        ACTIVE,
        /** 誤りで止めた（{@link #failure()}）。定義が変わるまでやり直さない。 */
        FAILED,
        /** 外した（アンロード・除去・定義の差し替え）。 */
        STOPPED
    }

    /** 行動の関数の結果（{@code error} が null なら {@code act} がある）。 */
    public record ActResult(long requestId, int slot, Act act) {
    }

    /**
     * 行動 1 つ。{@code spec} は BT の行動の ID、{@code params} は引数（記憶のキーの引数は除く）、{@code target} は対象（{@link EntityRef}・
     * {@code Pos}・null）。{@code callback} が 0 でなければ、成功したとき書き込みのキー（{@code store}）の位置を {@link #found} で返す。
     */
    public record Act(String spec, Map<String, Object> params, Object target, long callback, String store) {
    }

    /** 主スレッドに観測の値を求める（BT の条件の葉を、この引数と対象で評価する）。 */
    public record ObsRequest(String key, String spec, Map<String, Object> params, Object target) {
    }

    /** {@code mob.sense} の登録（{@code index} は登録順）。 */
    public record Sense(int index, String group, int radius, String filter) {
    }

    private record Event(String name, Object[] args) {
    }

    private record RunRequest(int slot, long id) {
    }

    private record Callback(long id, Object fn) {
    }

    private static final class Obs {
        Boolean value;
        long usedAt;
        long condPass = -1;
    }

    /** 主スレッドが値を用意していない観測を、使われなくなったとみなすまでの tick 数（条件が使う観測は外さない）。 */
    static final int OBSERVATION_TTL = 200;
    /** 取っ手の写しを更新し続ける、最後に使われてからの tick 数。 */
    static final int HANDLE_TTL = 200;

    static final String PIN_ROOT = "root";
    static final String PIN_SENSE = "sense";
    static final String PIN_ON = "on:";
    static final String EVENT_SENSE = "$sense";
    static final String EVENT_FOUND = "$found";

    private final AiDefinition definition;
    private final EntityRef self;
    private final Limits limits;
    private byte[] saved;

    private ScriptInstance instance;
    private State state = State.NEW;
    private String failure = "";
    private String restoreNote = "";
    private boolean restored;

    // ---- 木 ----
    private AiTree tree;
    private boolean treeReady;
    private final List<Object> conditions = new ArrayList<>();
    private final List<Object> runs = new ArrayList<>();
    private Boolean[] conditionValues = new Boolean[0];
    private final BitSet changedConditions = new BitSet();

    // ---- 入力（主スレッドが積む） ----
    private final ArrayDeque<Event> events = new ArrayDeque<>();
    private final List<RunRequest> runRequests = new ArrayList<>();
    private long nextRequestId = 1;
    private boolean dirty = true;
    /** 外からの入力（イベント・感知・観測の値・取っ手の写し）を受けた回数。行動の関数の呼び出しは数えない。 */
    private long inputs;
    private long now;

    // ---- 出力（主スレッドが受け取る） ----
    private final List<ActResult> acts = new ArrayList<>();
    private final List<ObsRequest> obsRequests = new ArrayList<>();
    private final List<String> droppedObservations = new ArrayList<>();
    private final List<Sense> newSenses = new ArrayList<>();
    private final Set<String> subscribed = new LinkedHashSet<>();

    // ---- 個体の状態 ----
    /** 毎 tick 写しを更新する取っ手。 */
    private final Map<String, EntityRef> handles = new HashMap<>();
    /** しばらく使われず更新から外したが、スクリプトがまだ持っているかもしれない取っ手（個体を動かす前にだけ更新する）。 */
    private final Map<String, WeakReference<EntityRef>> dormant = new HashMap<>();
    private final Map<String, Obs> observations = new LinkedHashMap<>();
    private final Map<Integer, Callback> callbacks = new HashMap<>();
    private long nextCallbackId = 1;
    private int senseCount;
    private boolean evaluatingConditions;
    private long conditionPass;
    private long lastPassInstructions;

    /**
     * @param saved 保存した実行状態（なければ null。合わなければ捨てて {@code Main} からやり直す）
     */
    public AiAgent(AiDefinition definition, EntityRef self, byte[] saved, Limits limits) {
        this.definition = definition;
        this.self = self;
        this.saved = saved;
        this.limits = limits;
        handles.put(self.hostId(), self);
    }

    // ==========================================
    // 主スレッド: 状態
    // ==========================================

    public AiDefinition definition() {
        return definition;
    }

    public EntityRef self() {
        return self;
    }

    public State state() {
        return state;
    }

    /** 止めた理由（{@link State#FAILED}。位置付きの誤りの文）。 */
    public String failure() {
        return failure;
    }

    /** 保存した状態を使えなかった理由（使えた・なかったなら空）。 */
    public String restoreNote() {
        return restoreNote;
    }

    /** 保存した状態から再開した。 */
    public boolean restored() {
        return restored;
    }

    /** 実行状態（テスト・診断用。初期化前・停止後は null）。 */
    public ScriptInstance instance() {
        return instance;
    }

    /** 直前の区間で動かした命令数。 */
    public long lastPassInstructions() {
        return lastPassInstructions;
    }

    /** 条件を計算し直した回数（テスト・診断用）。 */
    public long conditionPasses() {
        return conditionPass;
    }

    /** 次の区間でする仕事があるか。 */
    public boolean needsWork() {
        return state == State.NEW || (state == State.ACTIVE && (dirty || !events.isEmpty() || !runRequests.isEmpty()));
    }

    /** 区間の前に、主スレッドの時刻（tick）を渡す。 */
    public void setNow(long tick) {
        this.now = tick;
    }

    // ==========================================
    // 主スレッド: 入力
    // ==========================================

    /** イベントを積む（次の区間で、{@code mob.Hurt += …} などで登録した関数を受付順に呼ぶ。名前は PascalCase）。購読していなければ積まない。 */
    public void post(String name, Object... args) {
        if (state == State.FAILED || state == State.STOPPED) return;
        if (state == State.ACTIVE && !subscribed.contains(name)) return;
        if (events.size() >= limits.maxQueuedEvents()) {
            fail(new ScriptError(RuntimeCode.EVENT_QUEUE_FULL, name, limits.maxQueuedEvents(), 1).describe(definition.program().source()));
            return;
        }
        events.add(new Event(name, args));
        inputs++;
    }

    /** {@code mob.Hurt += …} などで登録しているか（主スレッドが毎 tick 呼ぶので写しを作らない）。 */
    public boolean isSubscribed(String name) {
        return subscribed.contains(name);
    }

    /** 登録しているイベント（{@code Hurt} などの名前。写し）。 */
    public Set<String> subscribed() {
        return Set.copyOf(subscribed);
    }

    /** {@code mob.sense} が見つけた・見失った（{@code index} は {@link Sense#index()}）。 */
    public void sensed(int index, boolean found, EntityRef entity) {
        if (state != State.ACTIVE) return;
        events.add(new Event(EVENT_SENSE, new Object[]{index, found, entity}));
        inputs++;
    }

    /** 探す行動（{@code mob.findBlock}）が位置を見つけた。 */
    public void found(int slot, long callback, int x, int y, int z) {
        if (state != State.ACTIVE) return;
        events.add(new Event(EVENT_FOUND, new Object[]{slot, callback, AiValues.pos(x, y, z)}));
        inputs++;
    }

    /** 行動の関数を呼ぶよう求める（{@code Bt.Run} が始まった）。結果は {@link #takeActs()} に要求の ID 付きで出る。 */
    public long requestRun(int slot) {
        long id = nextRequestId++;
        runRequests.add(new RunRequest(slot, id));
        return id;
    }

    /** まだ呼んでいない行動の要求を取り消す（ノードが中断された）。 */
    public void cancelRun(long id) {
        runRequests.removeIf(r -> r.id == id);
    }

    /** 観測の値を渡す（変わったら条件を計算し直す）。 */
    public void setObservation(String key, boolean value) {
        Obs o = observations.get(key);
        if (o == null) return;
        if (o.value == null || o.value != value) {
            o.value = value;
            dirty = true;
            inputs++;
        }
    }

    /** 取っ手の写しが変わった・条件を計算し直したい。 */
    public void markDirty() {
        dirty = true;
        inputs++;
    }

    /**
     * 外からの入力（イベント・感知・探す行動の結果・観測の値・取っ手の写しの変化）を受けた回数。行動の関数の呼び出しは数えない。
     * {@code Bt.Run} は、失敗の後にこれが増えたら待ちをやめる（PE-6）。主スレッドだけが読み書きする。
     */
    public long inputs() {
        return inputs;
    }

    /** UUID の取っ手（同じエンティティには同じ取っ手を返す）。 */
    public EntityRef handle(String uuid, String hostType) {
        EntityRef r = handles.get(uuid);
        if (r == null) {
            WeakReference<EntityRef> old = dormant.remove(uuid);
            r = old == null ? null : old.get(); // スクリプトが持っている取っ手と別のものを作らない
            if (r == null) r = new EntityRef(hostType, uuid);
            handles.put(uuid, r);
        }
        r.touchedAt = now;
        return r;
    }

    /** 毎 tick 写しを更新する取っ手（使われなくなった取っ手は外す。自分と、今の条件が読んでいるものは外さない）。 */
    public List<EntityRef> liveHandles() {
        for (Iterator<EntityRef> it = handles.values().iterator(); it.hasNext(); ) {
            EntityRef r = it.next();
            if (r == self || r.touchedAt >= now - HANDLE_TTL || r.condPass == conditionPass) continue;
            it.remove();
            dormant.put(r.hostId(), new WeakReference<>(r));
        }
        return List.copyOf(handles.values());
    }

    /** 更新から外したが、スクリプトがまだ持っている取っ手。個体を動かす tick にだけ写しを更新する（古い値を読ませない）。 */
    public List<EntityRef> dormantHandles() {
        if (dormant.isEmpty()) return List.of();
        List<EntityRef> out = new ArrayList<>(dormant.size());
        for (Iterator<WeakReference<EntityRef>> it = dormant.values().iterator(); it.hasNext(); ) {
            EntityRef r = it.next().get();
            if (r == null) it.remove();
            else out.add(r);
        }
        return out;
    }

    // ==========================================
    // 主スレッド: 出力
    // ==========================================

    /** 木ができた（初期化・復元の後に 1 度）。 */
    public AiTree takeTree() {
        if (!treeReady) return null;
        treeReady = false;
        return tree;
    }

    /** 値が変わった条件の番号。 */
    public BitSet takeChangedConditions() {
        BitSet out = (BitSet) changedConditions.clone();
        changedConditions.clear();
        return out;
    }

    /** 値が変わった条件があったか（あれば忘れる）。毎 tick 全個体で呼ぶので、番号の写しを作らない。 */
    public boolean takeAnyConditionChanged() {
        if (changedConditions.isEmpty()) return false;
        changedConditions.clear();
        return true;
    }

    /** 条件の値（まだ計算できていなければ偽）。 */
    public boolean condition(int slot) {
        return slot >= 0 && slot < conditionValues.length && Boolean.TRUE.equals(conditionValues[slot]);
    }

    public List<ActResult> takeActs() {
        List<ActResult> out = List.copyOf(acts);
        acts.clear();
        return out;
    }

    public List<ObsRequest> takeObservationRequests() {
        List<ObsRequest> out = List.copyOf(obsRequests);
        obsRequests.clear();
        return out;
    }

    public List<String> takeDroppedObservations() {
        List<String> out = List.copyOf(droppedObservations);
        droppedObservations.clear();
        return out;
    }

    public List<Sense> takeNewSenses() {
        List<Sense> out = List.copyOf(newSenses);
        newSenses.clear();
        return out;
    }

    // ==========================================
    // 主スレッド: 保存・停止
    // ==========================================

    /** 実行状態を保存する（動いていなければ null。大きすぎれば例外）。 */
    public byte[] save() {
        if (state != State.ACTIVE || instance == null) return null;
        return instance.save();
    }

    public void stop() {
        if (instance != null) instance.stop();
        if (state != State.FAILED) state = State.STOPPED;
        events.clear();
        runRequests.clear();
        callbacks.clear();
    }

    // ==========================================
    // ワーカー: 区間の仕事
    // ==========================================

    /**
     * 区間の仕事をする（ワーカー）。命令数が {@code allowance} を超えたら残りを次の区間に回す（1 回の呼び出しは同期の上限まで）。
     * 使った命令数を返す。
     */
    public long work(long allowance) {
        long start = instance == null ? 0 : instance.instructions();
        try {
            if (state == State.NEW) {
                initialize(); // 新しい・復元した実行状態の命令数は 0 から数える
                start = 0;
                if (state != State.ACTIVE || restored) {
                    // 復元した直後は取っ手の写しがまだないので、条件は次の区間で計算する
                    return lastPassInstructions = instance == null ? 0 : instance.instructions();
                }
            }
            if (state != State.ACTIVE) return lastPassInstructions = 0;
            runEvents(start, allowance);
            if (state == State.ACTIVE) runActions(start, allowance);
            if (state == State.ACTIVE && dirty && used(start) < allowance) evaluateConditions(start, allowance);
        } catch (RuntimeException e) {
            // 実行器の外の不具合（ホストの関数の誤りは実行器が ScriptError にする）。この個体だけを止める
            fail("internal error: " + e);
        }
        return lastPassInstructions = instance == null ? 0 : used(start);
    }

    private long used(long start) {
        return instance.instructions() - start;
    }

    private void initialize() {
        if (saved != null) {
            Snapshot.Result r = ScriptInstance.restore(definition.program(), definition.natives(), this, limits, saved);
            saved = null;
            if (r instanceof Snapshot.Restored ok) {
                instance = ok.instance();
                restored = true;
            } else if (r instanceof Snapshot.Rejected no) {
                // 定義が変わった（PROGRAM_CHANGED）・壊れていた。AI の main はワールドを変えないので、やり直してよい
                restoreNote = no.reason().name() + ": " + no.detail();
            }
        }
        if (instance == null) {
            try {
                instance = ScriptInstance.create(definition.program(), definition.natives(), this, limits,
                        self.hostId().hashCode() * 0x9E3779B97F4A7C15L);
            } catch (ScriptInstance.LinkException e) {
                fail("missing natives: " + e.missing());
                return;
            } catch (ScriptError e) {
                fail(e.describe(definition.program().source()));
                return;
            }
            ScriptInstance.InvokeResult r = instance.invokeMain(self);
            if (!r.ok()) {
                fail(describe(r.error()));
                return;
            }
            instance.pin(PIN_ROOT, r.value());
        }
        link();
    }

    /** 結び付けた値（木・購読）から、木の形と条件・行動の関数の一覧を作る。 */
    private void link() {
        Object root = instance.pinned(PIN_ROOT);
        if (!AiValues.isNode(root)) {
            fail("Main did not return a Node");
            return;
        }
        conditions.clear();
        runs.clear();
        try {
            tree = toTree((ScriptArray) root, 0);
        } catch (IllegalArgumentException e) {
            fail(e.getMessage());
            return;
        }
        conditionValues = new Boolean[conditions.size()];
        senseCount = 0;
        newSenses.clear(); // 登録の元は結び付けた値（main の中の mob.sense もここで数え直す）
        subscribed.clear();
        for (ScriptInstance.Pin p : instance.pins()) {
            if (p.tag().equals(PIN_SENSE) && p.value() instanceof ScriptArray s) registerSense(s);
            else if (p.tag().startsWith(PIN_ON)) subscribed.add(p.tag().substring(PIN_ON.length()));
        }
        treeReady = true;
        state = State.ACTIVE;
        dirty = true;
    }

    private static final int MAX_TREE_DEPTH = 64;
    private static final int MAX_TREE_NODES = 4096;

    private AiTree toTree(ScriptArray node, int depth) {
        if (depth > MAX_TREE_DEPTH) throw new IllegalArgumentException("the tree is deeper than " + MAX_TREE_DEPTH);
        if (conditions.size() + runs.size() > MAX_TREE_NODES) throw new IllegalArgumentException("the tree has more than " + MAX_TREE_NODES + " nodes");
        String kind = AiValues.kind(node);
        int slot = -1;
        if (kind.equals(AiTree.CHECK)) {
            slot = conditions.size();
            conditions.add(AiValues.fn(node));
        } else if (kind.equals(AiTree.RUN)) {
            slot = runs.size();
            runs.add(AiValues.fn(node));
        }
        List<AiTree> children = new ArrayList<>();
        for (Object c : AiValues.children(node)) {
            if (!AiValues.isNode(c)) throw new IllegalArgumentException("a child of " + kind + " is not a Node");
            children.add(toTree((ScriptArray) c, depth + 1));
        }
        return new AiTree(kind, AiValues.params(node), children, slot, AiValues.label(node));
    }

    private void registerSense(ScriptArray s) {
        Sense sense = new Sense(senseCount++, (String) s.get(0), ((Number) s.get(1)).intValue(), (String) s.get(2));
        newSenses.add(sense);
    }

    private void runEvents(long start, long allowance) {
        while (!events.isEmpty() && state == State.ACTIVE && used(start) < allowance) {
            Event e = events.peek();
            Boolean done = deliver(e);
            if (done == null) return; // 観測を待つ（次の区間でこのイベントからやり直す）
            events.poll();
            dirty = true;
        }
    }

    /** イベントの関数を呼ぶ。null なら観測を待ってやり直す。 */
    private Boolean deliver(Event e) {
        switch (e.name()) {
            case EVENT_SENSE -> {
                ScriptArray s = sensePin((Integer) e.args()[0]);
                if (s == null) return true;
                Object fn = s.get(Boolean.TRUE.equals(e.args()[1]) ? 3 : 4);
                return fn == null ? true : call(fn, e.args()[2]);
            }
            case EVENT_FOUND -> {
                int slot = (Integer) e.args()[0];
                Callback cb = callbacks.get(slot);
                if (cb == null || cb.id != (Long) e.args()[1]) return true; // 新しい行動に置き換わった
                Boolean r = call(cb.fn, e.args()[2]);
                if (r != null) callbacks.remove(slot);
                return r;
            }
            default -> {
                for (ScriptInstance.Pin p : instance.pins()) {
                    if (!p.tag().startsWith(PIN_ON) || !p.tag().regionMatches(PIN_ON.length(), e.name(), 0, e.name().length())
                            || p.tag().length() != PIN_ON.length() + e.name().length()) continue;
                    Boolean r = call(p.value(), e.args());
                    if (r == null || state != State.ACTIVE) return r;
                }
                return true;
            }
        }
    }

    private ScriptArray sensePin(int index) {
        int i = 0;
        for (ScriptInstance.Pin p : instance.pins()) {
            if (!p.tag().equals(PIN_SENSE)) continue;
            if (i++ == index) return (ScriptArray) p.value();
        }
        return null;
    }

    private void runActions(long start, long allowance) {
        for (Iterator<RunRequest> it = runRequests.iterator(); it.hasNext() && state == State.ACTIVE; ) {
            if (used(start) >= allowance) return;
            RunRequest req = it.next();
            if (req.slot < 0 || req.slot >= runs.size()) {
                it.remove();
                continue;
            }
            ScriptInstance.InvokeResult r = instance.invoke(runs.get(req.slot));
            if (!r.ok()) {
                if (notReady(r.error())) continue;
                fail(describe(r.error()));
                return;
            }
            it.remove();
            dirty = true; // 行動の関数は変数を書き換えうる
            if (!AiValues.isAct(r.value())) {
                fail("bt.run: the function did not return an Act");
                return;
            }
            ScriptArray a = (ScriptArray) r.value();
            long cb = 0;
            Object foundFn = a.get(AiValues.A_FOUND);
            if (foundFn != null) {
                cb = nextCallbackId++;
                callbacks.put(req.slot, new Callback(cb, foundFn));
            }
            Object store = a.get(AiValues.A_STORE);
            acts.add(new ActResult(req.id, req.slot, new Act((String) a.get(AiValues.A_SPEC), AiValues.params(a), a.get(AiValues.A_TARGET), cb,
                    store instanceof String s ? s : null)));
        }
    }

    private void evaluateConditions(long start, long allowance) {
        boolean incomplete = false;
        conditionPass++;
        evaluatingConditions = true;
        try {
            for (int i = 0; i < conditions.size(); i++) {
                if (used(start) >= allowance) {
                    incomplete = true;
                    break;
                }
                ScriptInstance.InvokeResult r = instance.invoke(conditions.get(i));
                if (!r.ok()) {
                    if (notReady(r.error())) {
                        incomplete = true;
                        continue;
                    }
                    fail(describe(r.error()));
                    return;
                }
                Boolean v = (Boolean) r.value();
                if (!v.equals(conditionValues[i])) {
                    conditionValues[i] = v;
                    changedConditions.set(i);
                }
            }
        } finally {
            evaluatingConditions = false;
        }
        dirty = incomplete;
        if (!incomplete) dropUnusedObservations();
    }

    /** 条件が読まなくなり、行動の関数も長く読んでいない観測を外す（主スレッドの見回りをやめる）。 */
    private void dropUnusedObservations() {
        for (Iterator<Map.Entry<String, Obs>> it = observations.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Obs> e = it.next();
            Obs o = e.getValue();
            if (o.condPass == conditionPass || o.usedAt >= now - OBSERVATION_TTL) continue;
            it.remove();
            droppedObservations.add(e.getKey());
        }
    }

    private static boolean notReady(ScriptError e) {
        return e != null && e.code() == RuntimeCode.NOT_READY;
    }

    /** 関数を呼ぶ。成功なら true、観測を待つなら null、誤りなら止めて false。 */
    private Boolean call(Object fn, Object... args) {
        ScriptInstance.InvokeResult r = instance.invoke(fn, args);
        if (r.ok()) return true;
        if (notReady(r.error())) return null;
        fail(describe(r.error()));
        return false;
    }

    private String describe(ScriptError e) {
        if (e == null) return "unknown error";
        String d = e.describe(definition.program().source());
        return d.startsWith("? ") ? d.substring(2) : d; // 予算超過などは位置を持たない
    }

    /** 区間の中の想定外の失敗（{@link AiRunner} から。実行器の外の Error など）。 */
    void crash(Throwable t) {
        fail("internal error: " + t);
    }

    private void fail(String why) {
        state = State.FAILED;
        failure = why;
        if (instance != null) instance.stop();
        events.clear();
        runRequests.clear();
        callbacks.clear();
    }

    // ==========================================
    // ワーカー: ホストの関数から（AiNatives）
    // ==========================================

    /** 観測の値（{@code mob.HealthBelow(50.0)} など）。値がまだなければ主スレッドに求め、NOT_READY で呼び出しをやり直させる。 */
    Object observe(String spec, Map<String, Object> params, Object target, String display) {
        StringBuilder key = new StringBuilder(spec);
        params.forEach((k, v) -> key.append('|').append(k).append('=').append(AiValues.keyOf(v)));
        key.append("|@").append(AiValues.keyOf(target));
        String k = key.toString();
        Obs o = observations.get(k);
        if (o == null) {
            o = new Obs();
            observations.put(k, o);
            obsRequests.add(new ObsRequest(k, spec, params, target));
        }
        o.usedAt = now;
        if (evaluatingConditions) o.condPass = conditionPass;
        if (o.value == null) throw new ScriptError(RuntimeCode.NOT_READY, display);
        return o.value;
    }

    /** {@code mob.Hurt += …} など（イベントへの登録。PC-3）。 */
    void subscribe(String event, Object fn) {
        instance.pin(PIN_ON + event, fn);
        subscribed.add(event);
    }

    /** {@code mob.Hurt -= h}（C# と同じく、同じハンドラーの最後の 1 つを外す。なければ何もしない）。 */
    void unsubscribe(String event, Object fn) {
        if (fn == null || !instance.unpin(PIN_ON + event, fn)) return;
        for (ScriptInstance.Pin p : instance.pins()) if (p.tag().equals(PIN_ON + event)) return;
        subscribed.remove(event);
    }

    /** {@code mob.Sense(group, radius:, filter:, found:, lost:)}。 */
    void sense(String group, int radius, String filter, Object found, Object lost) {
        instance.pin(PIN_SENSE, java.util.Arrays.asList(group, radius, filter, found, lost));
        newSenses.add(new Sense(senseCount++, group, radius, filter));
    }

    /** 取っ手が読まれた（写しを更新し続ける）。 */
    void touch(EntityRef r) {
        r.touchedAt = now;
        if (evaluatingConditions) r.condPass = conditionPass;
        if (handles.putIfAbsent(r.hostId(), r) == null) dormant.remove(r.hostId());
    }

    // ==========================================
    // ScriptHost
    // ==========================================

    @Override
    public com.nishiyu.lunex.script.lang.run.HostValue resolve(String hostType, String hostId) {
        if (hostId.equals(self.hostId())) return self;
        if (hostType.equals("Entity") || hostType.equals("Player") || hostType.equals("Mob")) return handle(hostId, hostType);
        return null; // Node・Act などを一番外側の値に置いたもの（復元せず main からやり直す）
    }

    @Override
    public void log(String text) {
        com.nishiyu.lunex.Lunex.LOGGER.info("[AI {}] {}", definition.id(), text);
    }
}
