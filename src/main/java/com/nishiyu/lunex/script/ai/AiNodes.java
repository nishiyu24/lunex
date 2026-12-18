package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.bio.entity.bt.BtNode;
import com.nishiyu.lunex.bio.entity.bt.MobEvent;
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
     */
    static final class Run extends BtNode {
        private final MobAi ai;
        private final int slot;
        private long request;
        @Nullable
        private BtNode inner;
        @Nullable
        private AiAgent.Act act;

        Run(MobAi ai, int slot) {
            this.ai = ai;
            this.slot = slot;
        }

        @Override
        protected void start(Context ctx) {
            inner = null;
            act = null;
            request = ai.requestRun(slot);
        }

        @Override
        protected Status update(Context ctx) {
            if (inner == null) {
                AiAgent.Act a = ai.takeAct(slot, request);
                if (a == null) return ai.running() ? Status.RUNNING : fail("ai_stopped");
                request = 0;
                inner = ai.buildAct(slot, a);
                if (inner == null) return fail("bad_act");
                act = a;
            }
            Status s = BtNode.stepInner(inner, ctx);
            if (s == Status.SUCCESS && act != null && act.callback() != 0) ai.reportFound(slot, act);
            return s;
        }

        @Override
        protected void stop(Context ctx, boolean interrupted) {
            if (request != 0) ai.cancelRun(request);
            request = 0;
            if (inner != null && inner.isActive()) inner.halt(ctx, HALTED);
            inner = null;
            act = null;
        }

        @Nullable
        @Override
        public BtNode runningChild() {
            return inner != null && inner.isActive() ? inner : null;
        }
    }
}
