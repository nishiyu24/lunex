package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.Blackboard;
import com.nishiyu.lunex.bio.entity.bt.BtNode;
import com.nishiyu.lunex.bio.entity.bt.MobEvent;
import com.nishiyu.lunex.bio.entity.bt.Sensor;
import com.nishiyu.lunex.bio.entity.bt.TaskResult;
import org.jetbrains.annotations.Nullable;

/**
 * Lunex Script の AI の木のノード（PE-5）。どちらも主スレッドで動き、スクリプトは呼ばない（スクリプトは並列の区間で動く）。
 */
final class AiNodes {

    private AiNodes() {
    }

    /**
     * {@code bt.check}（{@code bt.when} は BT の guard とこのノードで組む）。並列の区間で計算した条件の値を返す。
     * 値が変わると {@link MobEvent.Kind#SCRIPT} の通知で木を起こすので、通知を依存先として宣言する。
     */
    static final class Check extends BtNode {
        private final MobAi ai;
        private final int slot;

        Check(MobAi ai, int slot) {
            this.ai = ai;
            this.slot = slot;
        }

        @Override
        protected Status update(Context ctx) {
            ctx.watchEvent(MobEvent.Kind.SCRIPT);
            return ai.condition(slot) ? Status.SUCCESS : Status.FAILURE;
        }
    }

    /**
     * {@code bt.run}。始めると行動の関数を呼ぶよう求め（並列の区間で呼ぶ）、返った行動（BT の行動の葉）を自分の中で動かす。
     * 関数の結果を待つ間も実行中（タスク）なので、開始は要求の次の tick になる。中断されたら葉を止め、まだ呼んでいない要求は取り消す。
     * <p>
     * <b>失敗の後の待ち（PE-6）</b>: 行動の葉が失敗したら、その葉が次に動ける時刻（失敗のときに予約した時刻。{@code find_block} の
     * 探し直しなど）まで、始め直しても関数を呼ばずに失敗する。予約がなければ同じ tick の間だけ待つ（{@code wander} の失敗など。
     * 次の tick には関数を呼ぶ）。その前でも、この個体が外から入力（イベント・感知・観測の値・取っ手の写しの変化。
     * {@link AiAgent#inputs()}）を受けたら待ちをやめる。変数が変わって、関数が別の行動を返しうるため。BT の木では同じ葉がその時刻まですぐに失敗するので、それと同じ時刻に揃える。待たないと、
     * 関数の結果を待つ 1 tick の間は実行中に見えるため、{@code bt.priority} が失敗する枝を 2 tick ごとに始め直し、下の枝が動けない
     * （毎 tick 評価とスクリプトの呼び出しが続く）。
     */
    static final class Run extends BtNode {
        private final MobAi ai;
        private final int slot;
        private final Recorder recorder = new Recorder();
        private long request;
        @Nullable
        private BtNode inner;
        @Nullable
        private AiAgent.Act act;
        /** この tick より前に始め直したら、関数を呼ばずに失敗する（その間に外から入力を受けていなければ）。 */
        private int coolUntil = Integer.MIN_VALUE;
        /** 失敗したときの、外からの入力の回数。 */
        private long cooledInputs;
        private boolean cooling;

        Run(MobAi ai, int slot) {
            this.ai = ai;
            this.slot = slot;
        }

        @Override
        protected void start(Context ctx) {
            inner = null;
            act = null;
            cooling = ctx.now() < coolUntil && ai.inputs() == cooledInputs;
            request = cooling ? 0 : ai.requestRun(slot);
        }

        @Override
        protected Status update(Context ctx) {
            if (cooling) {
                ctx.wakeAt(coolUntil);
                return fail("cooldown");
            }
            if (inner == null) {
                AiAgent.Act a = ai.takeAct(slot, request);
                if (a == null) return ai.running() ? Status.RUNNING : fail("ai_stopped");
                request = 0;
                inner = ai.buildAct(slot, a);
                if (inner == null) return fail("bad_act");
                act = a;
            }
            Status s = BtNode.stepInner(inner, recorder.wrap(ctx));
            if (s == Status.SUCCESS && act != null && act.callback() != 0) ai.reportFound(slot, act);
            if (s == Status.FAILURE) {
                coolUntil = recorder.wake != Recorder.UNSET && recorder.wake > ctx.now() ? recorder.wake : ctx.now() + 1;
                cooledInputs = ai.inputs();
            }
            return s;
        }

        /** 始め直しても関数を呼ばずに失敗する最後の tick の次（テスト・診断用。なければ {@link Integer#MIN_VALUE}）。 */
        int coolUntil() {
            return coolUntil;
        }

        @Override
        protected void stop(Context ctx, boolean interrupted) {
            if (request != 0) ai.cancelRun(request);
            request = 0;
            if (inner != null && inner.isActive()) inner.halt(ctx, HALTED);
            inner = null;
            act = null;
            cooling = false;
        }

        @Nullable
        @Override
        public BtNode runningChild() {
            return inner != null && inner.isActive() ? inner : null;
        }
    }

    /**
     * 行動の葉が予約した時刻（{@link Context#wakeAt}）を記録して、すべてを元の文脈へ渡す文脈。{@link Context} のメソッドはすべて渡す
     * （{@code AiNodesTest} が漏れを確かめる）。
     */
    static final class Recorder implements BtNode.Context {
        /** 予約がなかった印（{@link Integer#MAX_VALUE} は「二度と評価しない」の予約なので別にする）。 */
        static final int UNSET = Integer.MIN_VALUE;
        private BtNode.Context delegate;
        int wake;

        Recorder wrap(BtNode.Context ctx) {
            this.delegate = ctx;
            this.wake = UNSET;
            return this;
        }

        @Override
        public CustomBioMobEntity mob() {
            return delegate.mob();
        }

        @Override
        public Blackboard blackboard() {
            return delegate.blackboard();
        }

        @Override
        public int now() {
            return delegate.now();
        }

        @Override
        public void reportError(BtNode node, RuntimeException e) {
            delegate.reportError(node, e);
        }

        @Override
        public void claim(BtNode.Resource resource, BtNode owner) {
            delegate.claim(resource, owner);
        }

        @Override
        public boolean release(BtNode.Resource resource, BtNode owner) {
            return delegate.release(resource, owner);
        }

        @Nullable
        @Override
        public Object sense(Sensor sensor) {
            return delegate.sense(sensor);
        }

        @Override
        public void wakeAt(int tick) {
            if (wake == UNSET || tick < wake) wake = tick;
            delegate.wakeAt(tick);
        }

        @Override
        public void watchEvent(MobEvent.Kind kind) {
            delegate.watchEvent(kind);
        }

        @Override
        public void volatileLeaf(BtNode leaf) {
            delegate.volatileLeaf(leaf);
        }

        @Override
        public int armCount() {
            return delegate.armCount();
        }

        @Override
        public int epoch() {
            return delegate.epoch();
        }

        @Override
        public int taskStarted(BtNode leaf) {
            return delegate.taskStarted(leaf);
        }

        @Override
        public void taskRunning(BtNode leaf) {
            delegate.taskRunning(leaf);
        }

        @Override
        public void taskEnded(BtNode leaf, TaskResult result) {
            delegate.taskEnded(leaf, result);
        }

        @Nullable
        @Override
        public MobEvent lastEvent(MobEvent.Kind kind) {
            return delegate.lastEvent(kind);
        }

        @Override
        public void skillActivated(String skill, int startedAt) {
            delegate.skillActivated(skill, startedAt);
        }

        @Override
        public double nextRandom() {
            return delegate.nextRandom();
        }
    }
}
