package com.nishiyu.lunex.bio.entity.grid;

import com.nishiyu.lunex.common.Config;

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
