package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * ビヘイビアツリーのノード（実行時のインスタンス。COMPILATION_SPEC §10.5 PT・決定 LM）。
 * <p>
 * ノードは毎 tick {@link Status#SUCCESS} / {@link Status#FAILURE} / {@link Status#RUNNING} のどれかを返す。
 * 呼び出しの順は必ず {@link #start} → {@link #update}（{@code RUNNING} の間くり返す）→ {@link #stop}。
 * {@code stop} は、終わったとき（{@code interrupted = false}）にも、親に中断されたとき（{@link #halt}、{@code interrupted = true}）にも
 * 必ず 1 回呼ばれる。採掘の進み具合・移動の経路などの片付けはここで行う。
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
    }

    /**
     * 中断時の片付けで取り合いになる資源。上位の枝が移動を始めた直後に、中断した下位の枝の {@code stop} が
     * 経路を消さないよう、持ち主だけが片付ける。
     */
    public enum Resource {
        MOVE, MINE
    }

    private String label = "";
    private boolean active;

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

    /** 1 tick 進める。 */
    public final Status tick(Context ctx) {
        Status s;
        try {
            if (!active) {
                active = true;
                start(ctx);
            }
            s = update(ctx);
        } catch (RuntimeException e) {
            ctx.reportError(this, e);
            s = Status.FAILURE;
            haltChildren(ctx);
        }
        if (s == null) s = Status.FAILURE;
        if (s != Status.RUNNING) {
            active = false;
            safeStop(ctx, false);
        }
        return s;
    }

    /** 実行中なら中断する（子から順に {@code stop(…, true)} を呼ぶ）。実行中でなければ何もしない。 */
    public final void halt(Context ctx) {
        if (!active) return;
        active = false;
        haltChildren(ctx);
        safeStop(ctx, true);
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

    /** 子ノード（葉は空）。 */
    public List<BtNode> children() {
        return List.of();
    }

    protected void haltChildren(Context ctx) {
        for (BtNode c : children()) c.halt(ctx);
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

    /** 常に失敗する葉（必要特性を持たないモブでの葉の代わりなど）。 */
    public static BtNode failing() {
        return new Condition(ctx -> false);
    }

    /** 1 tick で終わる行動（{@code true} で成功）。 */
    public static BtNode instant(Test body) {
        return new Condition(body);
    }
}
