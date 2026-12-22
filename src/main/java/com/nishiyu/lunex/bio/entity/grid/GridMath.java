package com.nishiyu.lunex.bio.entity.grid;

import com.nishiyu.lunex.common.Config;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * グリッド動作の数値計算（ワールド非依存・単体テスト対象）。
 */
public final class GridMath {

    /** 燃料 1 燃焼 tick あたりのエネルギー量（石炭 1600tick → 16,000 FE）。 */
    public static final int FE_PER_BURN_TICK = 10;
    /** 採掘時間係数（旧タートルと同じ「硬度 × 30 / 道具速度」tick）。 */
    public static final float DIG_TICKS_PER_HARDNESS = 30.0f;

    private GridMath() {
    }

    /**
     * 1 ブロックの採掘に要する tick 数。
     *
     * @param hardness          ブロック硬度（負なら破壊不能）
     * @param toolSpeed         道具の採掘速度（素手 1.0）
     * @param correctTool       適正ツール、またはツール不要ブロックか
     * @param speedMultiplier   特性による採掘速度倍率
     * @return 必要 tick（1 以上）。破壊できない場合は -1
     */
    public static int digTicks(float hardness, float toolSpeed, boolean correctTool, float speedMultiplier) {
        if (hardness < 0 || !correctTool) return -1;
        float speed = Math.max(toolSpeed, 0.0001f) * (speedMultiplier > 0 ? speedMultiplier : 1.0f);
        return Math.max(1, (int) Math.ceil(hardness * DIG_TICKS_PER_HARDNESS / speed));
    }

    /**
     * 燃料投入で消費するアイテム数。バッファを溢れさせる分は消費しない。
     *
     * @param burnTicksPerItem 1 個あたりの燃焼 tick（0 以下は燃料ではない）
     * @param available        スロット内の個数
     * @param requested        プログラムが要求した最大個数
     * @param space            バッファの空き容量
     */
    public static int fuelItemsToBurn(int burnTicksPerItem, int available, int requested, int space) {
        if (burnTicksPerItem <= 0 || available <= 0 || requested <= 0 || space <= 0) return 0;
        long perItem = (long) burnTicksPerItem * FE_PER_BURN_TICK;
        long fit = space / perItem;
        return (int) Math.min(Math.min(available, requested), fit);
    }

    /** 燃料 n 個から得られるエネルギー。 */
    public static int fuelEnergy(int burnTicksPerItem, int items) {
        if (burnTicksPerItem <= 0 || items <= 0) return 0;
        long energy = (long) burnTicksPerItem * FE_PER_BURN_TICK * items;
        return (int) Math.min(Integer.MAX_VALUE, energy);
    }

    /**
     * モブが占有する縦方向のセル数（足元セルから頭までのブロック数）。
     * 例: 通常サイズ（高さ 1.8）→ 2、縮小（0.9）→ 1。
     */
    public static int cellHeight(float bbHeight) {
        return Math.max(1, (int) Math.ceil(bbHeight - 1.0e-4f));
    }

    /** mechanical のモブに保証する最小インベントリ（旧タートルの 16 スロットを 9 の倍数へ切り上げ）。 */
    public static final int MECHANICAL_MIN_INVENTORY = 18;
    public static final int MAX_INVENTORY = 54;

    /**
     * モブのインベントリサイズ。9 の倍数へ切り上げ、上限 54。mechanical のモブは最低 {@link #MECHANICAL_MIN_INVENTORY}。
     */
    public static int inventorySize(int requested, boolean mechanical) {
        int size = requested > 0 ? Math.min((int) Math.ceil(requested / 9.0) * 9, MAX_INVENTORY) : 0;
        return mechanical ? Math.max(size, MECHANICAL_MIN_INVENTORY) : size;
    }

    /** プログラムの 1 始まりスロット番号を 0 始まりへ変換する。範囲外なら -1。 */
    public static int toSlotIndex(int slot, int containerSize) {
        int index = slot - 1;
        return (index >= 0 && index < containerSize) ? index : -1;
    }

    /**
     * BioMob のグリッド動作（旧タートル API 互換）で使う方向指定の解決ロジック。
     * <p>
     * Lunex Script の {@code Direction.Front} など（ホストが小文字の名前にする）で方向を受け取り、
     * モブの現在のグリッド向き（水平 4 方向）を基準にワールド上の {@link Direction} へ変換する。
     */
    public static final class GridDirection {

        /** 方向の名前（{@code Direction} の値。解決には小文字にして渡す）。 */
        public static final List<String> CONSTANTS = List.of(
                "UP", "DOWN", "LEFT", "RIGHT", "FRONT", "BACK", "NORTH", "SOUTH", "EAST", "WEST");

        private GridDirection() {
        }

        /**
         * 方向文字列をワールド方向へ解決する。
         *
         * @param facing 現在のグリッド向き（水平方向のみ）
         * @param name   {@code front/forward/back/backward/left/right/up/down/north/south/east/west}（大文字小文字は不問）
         * @return 解決した方向。未知の文字列・null の場合は null
         */
        @Nullable
        public static Direction resolve(Direction facing, @Nullable String name) {
            if (name == null) return null;
            Direction horizontal = facing.getAxis().isHorizontal() ? facing : Direction.NORTH;
            return switch (name.trim().toLowerCase(Locale.ROOT)) {
                case "up" -> Direction.UP;
                case "down" -> Direction.DOWN;
                case "front", "forward" -> horizontal;
                case "back", "backward" -> horizontal.getOpposite();
                case "left" -> horizontal.getCounterClockWise();
                case "right" -> horizontal.getClockWise();
                case "north" -> Direction.NORTH;
                case "south" -> Direction.SOUTH;
                case "east" -> Direction.EAST;
                case "west" -> Direction.WEST;
                default -> null;
            };
        }

        /** 90 度旋回後の向き。 */
        public static Direction turn(Direction facing, boolean left) {
            Direction horizontal = facing.getAxis().isHorizontal() ? facing : Direction.NORTH;
            return left ? horizontal.getCounterClockWise() : horizontal.getClockWise();
        }

        /** エンティティの Y 回転角から最も近い水平方向を求める。 */
        public static Direction fromYaw(float yaw) {
            return Direction.fromYRot(yaw);
        }

        /** 水平方向をエンティティの Y 回転角へ変換する。 */
        public static float toYaw(Direction facing) {
            return facing.toYRot();
        }

    }

    /**
     * グリッド動作 1 回あたりの稼働コスト（FE）。旧タートルの消費量をそのまま基準値とする。
     * 実際の消費量は設定 {@code bioGridActionCostMultiplier} を掛けた値（0 で無償化）。
     */
    public enum GridActionCost {
        MOVE(200),
        TURN(50),
        DIG(150),
        PLACE(50);

        private final int baseCost;

        GridActionCost(int baseCost) {
            this.baseCost = baseCost;
        }

        public int baseCost() {
            return this.baseCost;
        }

        /** 倍率を適用したコスト（切り上げ、負の倍率は 0 扱い）。 */
        public int cost(double multiplier) {
            if (!(multiplier > 0)) return 0;
            return (int) Math.ceil(this.baseCost * multiplier);
        }

        /** 現在の設定倍率で計算したコスト。 */
        public int cost() {
            return cost(currentMultiplier());
        }

        /** 設定ファイルの倍率。設定未ロード時（単体テストなど）は 1.0。 */
        public static double currentMultiplier() {
            try {
                return Config.BIO_GRID_ACTION_COST_MULTIPLIER.get();
            } catch (IllegalStateException | NullPointerException e) {
                return 1.0;
            }
        }
    }

    /**
     * BioMob インベントリ（{@link Container}）のスロット指定操作。
     * スロット番号はすべて 0 始まり（プログラムからの 1 始まり変換は呼び出し側で行う）。
     */
    public static final class GridInventory {

        private GridInventory() {
        }

        /**
         * 指定スロットを優先してアイテムを格納し、入りきらない分は他スロットへ詰める。
         *
         * @return 格納できなかった残り（空なら全量格納）
         */
        public static ItemStack insert(Container container, int preferredSlot, ItemStack stack) {
            ItemStack remaining = stack.copy();
            if (remaining.isEmpty()) return ItemStack.EMPTY;

            if (preferredSlot >= 0 && preferredSlot < container.getContainerSize()) {
                remaining = mergeInto(container, preferredSlot, remaining, true);
            }
            // 既存スタックへの合流 → 空きスロットの順で詰める
            for (int i = 0; i < container.getContainerSize() && !remaining.isEmpty(); i++) {
                if (!container.getItem(i).isEmpty()) remaining = mergeInto(container, i, remaining, false);
            }
            for (int i = 0; i < container.getContainerSize() && !remaining.isEmpty(); i++) {
                if (container.getItem(i).isEmpty()) remaining = mergeInto(container, i, remaining, true);
            }
            return remaining;
        }

        /** {@code stack} と同じアイテムが、あと何個入るか（{@link #insert} で入る数と同じ）。 */
        public static int space(Container container, ItemStack stack) {
            if (stack.isEmpty()) return 0;
            int limit = Math.min(stack.getMaxStackSize(), container.getMaxStackSize());
            long space = 0;
            for (int i = 0; i < container.getContainerSize(); i++) {
                ItemStack existing = container.getItem(i);
                if (existing.isEmpty()) {
                    if (container.canPlaceItem(i, stack)) space += limit;
                } else if (ItemStack.isSameItemSameComponents(existing, stack)) {
                    space += Math.max(0, limit - existing.getCount());
                }
            }
            return (int) Math.min(Integer.MAX_VALUE, space);
        }

        /**
         * スロット間でアイテムを移動する。
         *
         * @return 実際に移動した個数
         */
        public static int transfer(Container container, int fromSlot, int toSlot, int count) {
            int size = container.getContainerSize();
            if (fromSlot < 0 || fromSlot >= size || toSlot < 0 || toSlot >= size || fromSlot == toSlot || count <= 0) return 0;

            ItemStack source = container.getItem(fromSlot);
            if (source.isEmpty()) return 0;

            int moving = Math.min(count, source.getCount());
            ItemStack request = source.copyWithCount(moving);
            ItemStack rest = mergeInto(container, toSlot, request, true);
            int moved = moving - rest.getCount();
            if (moved > 0) {
                source.shrink(moved);
                if (source.isEmpty()) container.setItem(fromSlot, ItemStack.EMPTY);
                container.setChanged();
            }
            return moved;
        }

        private static ItemStack mergeInto(Container container, int slot, ItemStack stack, boolean allowEmpty) {
            ItemStack existing = container.getItem(slot);
            int limit = Math.min(stack.getMaxStackSize(), container.getMaxStackSize());

            if (existing.isEmpty()) {
                if (!allowEmpty || !container.canPlaceItem(slot, stack)) return stack;
                int put = Math.min(limit, stack.getCount());
                container.setItem(slot, stack.copyWithCount(put));
                container.setChanged();
                return stack.copyWithCount(stack.getCount() - put);
            }

            if (!ItemStack.isSameItemSameComponents(existing, stack)) return stack;
            int put = Math.min(limit - existing.getCount(), stack.getCount());
            if (put <= 0) return stack;
            existing.grow(put);
            container.setChanged();
            return stack.copyWithCount(stack.getCount() - put);
        }
    }

    /**
     * グリッド移動・旋回 1 回分の補間状態（サーバー tick 駆動）。
     * <p>
     * 位置と Y 回転角を ease-in-out（サイン補間）で {@code from} → {@code to} へ動かす。
     * ワールドへの依存を持たないため単体テスト可能。
     */
    public static final class GridMotion {

        private final Vec3 from;
        private final Vec3 to;
        private final float fromYaw;
        private final float yawDelta;
        private final int totalTicks;
        private int elapsedTicks;

        public GridMotion(Vec3 from, Vec3 to, float fromYaw, float toYaw, int totalTicks) {
            this.from = from;
            this.to = to;
            this.fromYaw = fromYaw;
            this.yawDelta = Mth.wrapDegrees(toYaw - fromYaw);
            this.totalTicks = Math.max(1, totalTicks);
        }

        /** 1 tick 進める。 */
        public void tick() {
            if (this.elapsedTicks < this.totalTicks) this.elapsedTicks++;
        }

        public boolean isDone() {
            return this.elapsedTicks >= this.totalTicks;
        }

        /** 0..1 の線形進捗。 */
        public float linearProgress() {
            return (float) this.elapsedTicks / this.totalTicks;
        }

        /** 0..1 の ease-in-out 進捗。 */
        public float easedProgress() {
            return ease(linearProgress());
        }

        public Vec3 position() {
            return this.from.lerp(this.to, easedProgress());
        }

        public float yaw() {
            return this.fromYaw + this.yawDelta * easedProgress();
        }

        public Vec3 target() {
            return this.to;
        }

        public float targetYaw() {
            return this.fromYaw + this.yawDelta;
        }

        public int totalTicks() {
            return this.totalTicks;
        }

        static float ease(float t) {
            float clamped = Mth.clamp(t, 0.0f, 1.0f);
            return (float) (0.5 - 0.5 * Math.cos(clamped * Math.PI));
        }
    }
}
