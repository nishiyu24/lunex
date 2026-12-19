package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * ビヘイビアツリーのノード（実行時のインスタンス。COMPILATION_SPEC §10.5 PT・PE・決定 LM / LN）。
 * <p>
 * ノードは評価のたびに {@link Status#SUCCESS} / {@link Status#FAILURE} / {@link Status#RUNNING} のどれかを返す。
 * 呼び出しの順は必ず {@link #start} → {@link #update}（{@code RUNNING} の間くり返す）→ {@link #stop}。
 * {@code stop} は、終わったとき（{@code interrupted = false}）にも、親に中断されたとき（{@link #halt}、{@code interrupted = true}）にも
 * 必ず 1 回呼ばれる。採掘の進み具合・移動の経路などの片付けはここで行う。
 * <p>
 * <b>判断と行動の分離（PE-3・PE-4）</b>: {@code RUNNING} を返した葉は<b>タスク</b>（開始済みの行動）になる。木の評価（根からたどる判断）は
 * 通知・期限・センサーの変化・タスクの完了のときだけ行い（{@link BtRunner}）、その間はタスクだけを {@link #progress} で進める。
 * 評価の間に終わったタスクの結果は葉が覚えておき、次の評価で親に 1 度だけ返す。中断・終了はどちらも理由付きで 1 度だけ
 * {@link Context#taskEnded} に通知する。
 * <p>
 * <b>依存先の宣言（PE-4）</b>: 葉は結果を左右するもの（センサー {@link Context#sense}・時刻 {@link Context#wakeAt}・通知
 * {@link Context#watchEvent}）を評価のたびに宣言する。何も宣言せずに終わった葉は、次の tick にも評価する（{@link Context#volatileLeaf}。
 * 宣言しないアドオンの葉も、PT と同じく毎 tick 評価されるので正しく動く）。続きから動いて終わったノード（実行中だった列が終わった等）も、
 * 次の tick には始めからたどり直すので、次の tick にも評価する。
 * <p>
 * インスタンスはモブ 1 体の木 1 つにつき 1 つ（{@link BtNodeSpec#create} が宣言から作る）。状態はフィールドに持つ。
 */
public abstract class BtNode {

    /** ノードの結果。 */
    public enum Status {
        SUCCESS, FAILURE, RUNNING
    }

    /** ノードへ渡す実行時の文脈（モブ 1 体につき 1 つ。{@link MobBrain}）。 */
    public interface Context {
        /** 木を動かしているモブ（ワールド不要の単体テストでは null）。 */
        CustomBioMobEntity mob();

        Blackboard blackboard();

        /** 現在の tick（モブの {@code tickCount}）。 */
        int now();

        /** 葉が投げた例外を記録する（ログは葉ごとに初回だけ）。ノードはその tick を {@code FAILURE} として扱う。 */
        void reportError(BtNode node, RuntimeException e);

        /** 移動・採掘などの資源を、このノードが使い始めたことを記録する。 */
        void claim(Resource resource, BtNode owner);

        /** このノードが資源の持ち主なら手放して true（別のノードが使い始めていれば何もしない）。 */
        boolean release(Resource resource, BtNode owner);

        // ---- PE-2〜4。既定の実装は「毎 tick 評価する」文脈（単体テストの偽物など）向け ----

        /** センサーの今の値を読み、変化したら木を評価し直すよう登録する。 */
        @Nullable
        default Object sense(Sensor sensor) {
            return sensor.read(this);
        }

        /** {@code tick} に木を評価し直す（期限・タイマー）。 */
        default void wakeAt(int tick) {
        }

        /** 通知（被害など）で木を評価し直す。通知は種類を問わず木を起こすので、これは「依存先を宣言した」印。 */
        default void watchEvent(MobEvent.Kind kind) {
        }

        /** 依存先を何も宣言せずに終わった葉・続きから動いて終わったノード（次の tick にも評価する）。 */
        default void volatileLeaf(BtNode leaf) {
        }

        /** 宣言の数（葉が依存先を宣言したかを調べる）。 */
        default int armCount() {
            return 0;
        }

        /** 評価の通し番号（木を評価するたびに増える）。 */
        default int epoch() {
            return now();
        }

        /** 葉がタスク（RUNNING）になった。タスクの通し番号を返す。 */
        default int taskStarted(BtNode leaf) {
            return 0;
        }

        /** タスクが評価で実行中だった（評価の間に進める一覧に入れる）。 */
        default void taskRunning(BtNode leaf) {
        }

        /** タスクが終わった・中断された（1 つのタスクにつき 1 回）。 */
        default void taskEnded(BtNode leaf, TaskResult result) {
        }

        /** 最後に受けた通知（無ければ null）。 */
        @Nullable
        default MobEvent lastEvent(MobEvent.Kind kind) {
            return null;
        }

        /** 技が発動した（{@code bt.action.skill}。テスト・診断用）。 */
        default void skillActivated(String skill, int startedAt) {
        }

        /** 0 以上 1 未満の乱数（確率の条件が使う。モブでは {@code mob.getRandom()}）。 */
        default double nextRandom() {
            return Math.random();
        }
    }

    /**
     * 中断時の片付けで取り合いになる資源。上位の枝が移動を始めた直後に、中断した下位の枝の {@code stop} が
     * 経路を消さないよう、持ち主だけが片付ける。
     */
    public enum Resource {
        MOVE, MINE
    }

    /** 中断の理由（{@link TaskResult#reason()}）。 */
    public static final String PREEMPTED = "preempted";
    public static final String GUARD_FAILED = "guard_failed";
    public static final String TIMED_OUT = "timeout";
    public static final String SIBLING_DONE = "parallel_done";
    public static final String HALTED = "halted";

    private String label = "";
    private boolean active;
    /** タスクとして RUNNING を返したことがある（終了・中断を通知する）。 */
    private boolean task;
    private int taskId;
    /** 評価の間に {@link #progress} で終わったタスクの結果（次の評価で親に返す）。 */
    @Nullable
    private Status completed;
    /** {@link #progress} で進めた tick（同じ tick の評価で二重に進めない）。 */
    private int progressedAt = Integer.MIN_VALUE;
    /** 直近の失敗の理由（{@link #fail}）。 */
    @Nullable
    private String reason;

    /** 表示名（実行中の枝の表示・エラーログに使う）。 */
    public final String label() {
        return label;
    }

    public final BtNode label(String label) {
        this.label = label == null ? "" : label;
        return this;
    }

    /** {@code start} 済みで、まだ {@code stop} していない。 */
    public final boolean isActive() {
        return active;
    }

    /** 評価の間に終わり、結果を親に返していない。 */
    public final boolean hasPendingResult() {
        return completed != null;
    }

    /** タスクの通し番号（{@link BtRunner} が振る。0 は未割り当て）。 */
    public final int taskId() {
        return taskId;
    }

    /** 葉（子を持たない）。 */
    public final boolean isLeaf() {
        return children().isEmpty();
    }

    /** 評価で 1 回進める。 */
    public final Status tick(Context ctx) {
        if (completed != null) {
            // 評価の間にタスクが終わっていた。結果を 1 度だけ返す（依存先は宣言していないので、次の tick にも評価する）
            Status s = completed;
            completed = null;
            ctx.volatileLeaf(this);
            return s;
        }
        if (active && progressedAt == ctx.now()) {
            // この tick はタスクとして進め済み
            ctx.taskRunning(this);
            return Status.RUNNING;
        }
        int armed = ctx.armCount();
        boolean resumed = active;
        Status s = step(ctx);
        if (s == Status.RUNNING) {
            if (isLeaf()) {
                if (!task) {
                    task = true;
                    taskId = ctx.taskStarted(this);
                }
                ctx.taskRunning(this);
            }
        } else if (resumed || (isLeaf() && ctx.armCount() == armed)) {
            // 続きから動いて終わったノードは、次に親から始めからたどられる（毎 tick 評価なら次の tick に別の道をたどる）。
            // 依存先を宣言せずに終わった葉も同じく、次の tick にも評価する
            ctx.volatileLeaf(this);
        }
        return s;
    }

    /**
     * 評価の間にタスクを 1 tick 進める（{@link BtRunner} だけが呼ぶ）。終わったら true（結果は次の評価で親に返す）。
     */
    final boolean progress(Context ctx) {
        if (!active || completed != null) return false;
        progressedAt = ctx.now();
        Status s = step(ctx);
        if (s == Status.RUNNING) return false;
        completed = s;
        return true;
    }

    private Status step(Context ctx) {
        Status s;
        reason = null;
        try {
            if (!active) {
                active = true;
                task = false;
                start(ctx);
            }
            s = update(ctx);
        } catch (RuntimeException e) {
            ctx.reportError(this, e);
            s = Status.FAILURE;
            reason = "error: " + e.getClass().getSimpleName();
            haltChildren(ctx, HALTED);
        }
        if (s == null) s = Status.FAILURE;
        if (s != Status.RUNNING) {
            active = false;
            safeStop(ctx, false);
            if (task) {
                task = false;
                String why = reason != null ? reason : (s == Status.SUCCESS ? "done" : "failed");
                ctx.taskEnded(this, new TaskResult(taskId, label, s == Status.SUCCESS ? TaskResult.Outcome.SUCCESS : TaskResult.Outcome.FAILURE, why));
            }
        }
        return s;
    }

    /**
     * 別のノードの中で動かす葉を 1 回進める（PE-5。Lunex Script の {@code Bt.Run} が、関数の返した行動の葉を自分の中で動かす）。
     * 開始・更新・終了と例外の扱いは {@link #tick} と同じだが、タスクとしては数えない（タスクは包む側のノード）。
     * 中断は {@link #halt(Context, String)}。
     */
    public static Status stepInner(BtNode inner, Context ctx) {
        return inner.step(ctx);
    }

    /** 実行中なら中断する（子から順に {@code stop(…, true)} を呼ぶ）。評価の間に終わっていた結果も捨てる。 */
    public final void halt(Context ctx) {
        halt(ctx, "interrupted");
    }

    /** 理由付きで中断する（{@link TaskResult#reason()} に入る）。 */
    public final void halt(Context ctx, String why) {
        completed = null;
        if (!active) {
            // 子が評価の間に終えた結果も捨てる（親は実行中でなくても、子の結果だけが残っていることがある）
            for (BtNode c : children()) c.discardPending();
            return;
        }
        active = false;
        haltChildren(ctx, why);
        safeStop(ctx, true);
        if (task) {
            task = false;
            ctx.taskEnded(this, new TaskResult(taskId, label, TaskResult.Outcome.INTERRUPTED, why));
        }
    }

    private void discardPending() {
        completed = null;
        for (BtNode c : children()) c.discardPending();
    }

    private void safeStop(Context ctx, boolean interrupted) {
        try {
            stop(ctx, interrupted);
        } catch (RuntimeException e) {
            ctx.reportError(this, e);
        }
    }

    protected void start(Context ctx) {
    }

    protected abstract Status update(Context ctx);

    /** 終了・中断の片付け。{@code interrupted} は親に中断されたとき true。 */
    protected void stop(Context ctx, boolean interrupted) {
    }

    /** 理由付きの失敗（タスクの終了通知に理由が入る）。 */
    protected final Status fail(String why) {
        this.reason = why;
        return Status.FAILURE;
    }

    /** 子ノード（葉は空）。 */
    public List<BtNode> children() {
        return List.of();
    }

    protected void haltChildren(Context ctx) {
        haltChildren(ctx, "interrupted");
    }

    protected void haltChildren(Context ctx, String why) {
        for (BtNode c : children()) c.halt(ctx, why);
    }

    /** 実行中の子（実行中の枝の表示用）。 */
    @Nullable
    public BtNode runningChild() {
        for (BtNode c : children()) if (c.isActive()) return c;
        return null;
    }

    // ==========================================
    // 葉
    // ==========================================

    /** 条件の葉。副作用を持たず（黒板への書き込みを除く）、{@code SUCCESS} か {@code FAILURE} だけを返す。 */
    @FunctionalInterface
    public interface Test {
        boolean test(Context ctx);
    }

    /** 条件の葉のノード。 */
    public static final class Condition extends BtNode {
        private final Test test;

        public Condition(Test test) {
            this.test = test;
        }

        @Override
        protected Status update(Context ctx) {
            return test.test(ctx) ? Status.SUCCESS : Status.FAILURE;
        }
    }

    /** 常に失敗する葉（必要特性を持たないモブでの葉の代わりなど）。何にも依存しないので、評価し直さない。 */
    public static BtNode failing() {
        return new Condition(ctx -> {
            ctx.wakeAt(Integer.MAX_VALUE);
            return false;
        });
    }

    /** 1 tick で終わる行動（{@code true} で成功）。 */
    public static BtNode instant(Test body) {
        return new Condition(body);
    }
}
