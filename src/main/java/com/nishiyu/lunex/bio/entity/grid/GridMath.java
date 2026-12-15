package com.nishiyu.lunex.bio.entity.grid;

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
     * @param requested        Lua から要求された最大個数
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

    /** Lua 制御（mechanical）モブに保証する最小インベントリ（旧タートルの 16 スロットを 9 の倍数へ切り上げ）。 */
    public static final int MECHANICAL_MIN_INVENTORY = 18;
    public static final int MAX_INVENTORY = 54;

    /**
     * モブのインベントリサイズ。9 の倍数へ切り上げ、上限 54。Lua 制御モブは最低 {@link #MECHANICAL_MIN_INVENTORY}。
     */
    public static int inventorySize(int requested, boolean mechanical) {
        int size = requested > 0 ? Math.min((int) Math.ceil(requested / 9.0) * 9, MAX_INVENTORY) : 0;
        return mechanical ? Math.max(size, MECHANICAL_MIN_INVENTORY) : size;
    }

    /** Lua の 1 始まりスロット番号を 0 始まりへ変換する。範囲外なら -1。 */
    public static int toSlotIndex(int luaSlot, int containerSize) {
        int index = luaSlot - 1;
        return (index >= 0 && index < containerSize) ? index : -1;
    }
}
