package com.nishiyu.lunex.bio.entity.bt;

import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * 組み立てノードと修飾ノード（COMPILATION_SPEC §10.5 PT）。ワールドに依存しない（単体テストで網羅する）。
 * <ul>
 *   <li>{@link Sequence}: 順に実行し、失敗で打ち切る（実行中の子から再開する）</li>
 *   <li>{@link Selector}: 上から試し、最初の成功を採用する（実行中の子から再開する）</li>
 *   <li>{@link Priority}: 毎 tick 上の子から評価し直し、上の子が成り立てば実行中の下の子を中断する</li>
 *   <li>{@link Parallel}: 子を同時に実行する（{@code ALL}: 全部の成功で成功・1 つの失敗で失敗、{@code ANY}: その逆）</li>
 *   <li>修飾: {@link Invert}・{@link Succeed}・{@link Loop}・{@link Retry}・{@link Cooldown}・{@link Timeout}・{@link Guard}</li>
 * </ul>
 * イベント駆動の評価（PE-4）のため、時刻に依存する修飾は次に評価すべき tick を予約する（{@link BtNode.Context#wakeAt}）。
 * 中断には理由を付ける（{@link BtNode#PREEMPTED} など。タスクの結末に入る）。
 */
public final class BtComposites {

    private BtComposites() {
    }

    /** 子を持つノードの共通部分。 */
    public abstract static class WithChildren extends BtNode {
        protected final List<BtNode> children;

        protected WithChildren(List<BtNode> children) {
            this.children = List.copyOf(children);
        }

        @Override
        public List<BtNode> children() {
            return children;
        }
    }

    // ==========================================
    // 組み立て
    // ==========================================

    public static final class Sequence extends WithChildren {
        private int index;

        public Sequence(List<BtNode> children) {
            super(children);
        }

        @Override
        protected Status update(Context ctx) {
            while (index < children.size()) {
                Status s = children.get(index).tick(ctx);
                if (s == Status.RUNNING) return Status.RUNNING;
                if (s == Status.FAILURE) return Status.FAILURE;
                index++;
            }
            return Status.SUCCESS;
        }

        @Override
        protected void stop(Context ctx, boolean interrupted) {
            index = 0;
        }
    }

    public static final class Selector extends WithChildren {
        private int index;

        public Selector(List<BtNode> children) {
            super(children);
        }

        @Override
        protected Status update(Context ctx) {
            while (index < children.size()) {
                Status s = children.get(index).tick(ctx);
                if (s == Status.RUNNING) return Status.RUNNING;
                if (s == Status.SUCCESS) return Status.SUCCESS;
                index++;
            }
            return Status.FAILURE;
        }

        @Override
        protected void stop(Context ctx, boolean interrupted) {
            index = 0;
        }
    }

    /**
     * 優先度つきの選択。毎 tick 上の子から評価し直す。子 {@code i} が失敗しなかったら、それより下で実行中の子を中断して結果を返す。
     * 実行中の子より上の子は毎 tick 評価されるため、上の子の条件が成り立った時点で下の子は中断される（割り込み）。
     */
    public static final class Priority extends WithChildren {
        public Priority(List<BtNode> children) {
            super(children);
        }

        @Override
        protected Status update(Context ctx) {
            for (int i = 0; i < children.size(); i++) {
                BtNode child = children.get(i);
                Status s = child.tick(ctx);
                if (s == Status.FAILURE) continue;
                for (int j = i + 1; j < children.size(); j++) children.get(j).halt(ctx, PREEMPTED);
                return s;
            }
            return Status.FAILURE;
        }
    }

    public enum Policy {
        /** 全部の成功で成功、1 つの失敗で失敗。 */
        ALL,
        /** 1 つの成功で成功、全部の失敗で失敗。 */
        ANY
    }

    public static final class Parallel extends WithChildren {
        private final Policy policy;
        private final Status[] results;

        public Parallel(Policy policy, List<BtNode> children) {
            super(children);
            this.policy = policy;
            this.results = new Status[children.size()];
        }

        @Override
        protected void start(Context ctx) {
            java.util.Arrays.fill(results, null);
        }

        @Override
        protected Status update(Context ctx) {
            int success = 0, failure = 0;
            for (int i = 0; i < children.size(); i++) {
                if (results[i] == null) {
                    Status s = children.get(i).tick(ctx);
                    if (s != Status.RUNNING) results[i] = s;
                }
                if (results[i] == Status.SUCCESS) success++;
                else if (results[i] == Status.FAILURE) failure++;
            }
            Status done = null;
            if (policy == Policy.ALL) {
                if (failure > 0) done = Status.FAILURE;
                else if (success == children.size()) done = Status.SUCCESS;
            } else {
                if (success > 0) done = Status.SUCCESS;
                else if (failure == children.size()) done = Status.FAILURE;
            }
            if (done == null) return Status.RUNNING;
            haltChildren(ctx, SIBLING_DONE);
            return done;
        }
    }

    // ==========================================
    // 修飾
    // ==========================================

    /** 子 1 つを持つ修飾ノード。 */
    public abstract static class Decorator extends WithChildren {
        protected Decorator(BtNode child) {
            super(List.of(child));
        }

        protected BtNode child() {
            return children.get(0);
        }
    }

    public static final class Invert extends Decorator {
        public Invert(BtNode child) {
            super(child);
        }

        @Override
        protected Status update(Context ctx) {
            return switch (child().tick(ctx)) {
                case SUCCESS -> Status.FAILURE;
                case FAILURE -> Status.SUCCESS;
                case RUNNING -> Status.RUNNING;
            };
        }
    }

    /** 子が失敗しても成功を返す（実行中はそのまま）。 */
    public static final class Succeed extends Decorator {
        public Succeed(BtNode child) {
            super(child);
        }

        @Override
        protected Status update(Context ctx) {
            return child().tick(ctx) == Status.RUNNING ? Status.RUNNING : Status.SUCCESS;
        }
    }

    /** 子の成功を {@code times} 回くり返す（0 以下で無限）。子の失敗で失敗。1 tick に 1 回まで。 */
    public static final class Loop extends Decorator {
        private final int times;
        private int done;

        public Loop(BtNode child, int times) {
            super(child);
            this.times = times;
        }

        @Override
        protected void start(Context ctx) {
            done = 0;
        }

        @Override
        protected Status update(Context ctx) {
            Status s = child().tick(ctx);
            if (s == Status.FAILURE) return Status.FAILURE;
            if (s == Status.SUCCESS && times > 0 && ++done >= times) return Status.SUCCESS;
            // 子が終わったら次の tick にやり直す（実行中のタスクが無いので、評価を予約する）
            if (s == Status.SUCCESS) ctx.wakeAt(ctx.now() + 1);
            return Status.RUNNING;
        }
    }

    /** 子が失敗したら、合わせて {@code times} 回まで試す。1 tick に 1 回まで。 */
    public static final class Retry extends Decorator {
        private final int times;
        private int attempts;

        public Retry(BtNode child, int times) {
            super(child);
            this.times = Math.max(1, times);
        }

        @Override
        protected void start(Context ctx) {
            attempts = 0;
        }

        @Override
        protected Status update(Context ctx) {
            Status s = child().tick(ctx);
            if (s != Status.FAILURE) return s;
            if (++attempts >= times) return Status.FAILURE;
            ctx.wakeAt(ctx.now() + 1);
            return Status.RUNNING;
        }
    }

    /** 子が終わってから {@code ticks} の間は、子を動かさずに失敗する。 */
    public static final class Cooldown extends Decorator {
        private final int ticks;
        private int readyAt = Integer.MIN_VALUE;

        public Cooldown(BtNode child, int ticks) {
            super(child);
            this.ticks = ticks;
        }

        @Override
        protected Status update(Context ctx) {
            if (!child().isActive() && ctx.now() < readyAt) {
                ctx.wakeAt(readyAt);
                return Status.FAILURE;
            }
            Status s = child().tick(ctx);
            if (s != Status.RUNNING) {
                readyAt = ctx.now() + ticks;
                // 冷却が明けたら子をまた動かす（毎 tick 評価なら明けた tick に子を評価し、冷却が始まり直す）
                ctx.wakeAt(readyAt);
            }
            return s;
        }
    }

    /** 子が {@code ticks} を超えて実行中なら中断して失敗する。 */
    public static final class Timeout extends Decorator {
        private final int ticks;
        private int startedAt;

        public Timeout(BtNode child, int ticks) {
            super(child);
            this.ticks = ticks;
        }

        @Override
        protected void start(Context ctx) {
            startedAt = ctx.now();
        }

        @Override
        protected Status update(Context ctx) {
            if (ctx.now() - startedAt >= ticks) {
                child().halt(ctx, TIMED_OUT);
                return Status.FAILURE;
            }
            Status s = child().tick(ctx);
            if (s == Status.RUNNING) ctx.wakeAt(startedAt + ticks);
            return s;
        }
    }

    /** 毎 tick 条件（1 つ目の子）を評価し、成り立たなければ本体（2 つ目の子）を中断して失敗する。 */
    public static final class Guard extends WithChildren {
        public Guard(BtNode condition, BtNode body) {
            super(List.of(condition, body));
        }

        @Override
        protected Status update(Context ctx) {
            BtNode condition = children.get(0);
            BtNode body = children.get(1);
            Status c = condition.tick(ctx);
            if (c != Status.SUCCESS) {
                condition.halt(ctx, GUARD_FAILED);
                body.halt(ctx, GUARD_FAILED);
                return Status.FAILURE;
            }
            return body.tick(ctx);
        }

        @Nullable
        @Override
        public BtNode runningChild() {
            return children.get(1).isActive() ? children.get(1) : null;
        }
    }
}
