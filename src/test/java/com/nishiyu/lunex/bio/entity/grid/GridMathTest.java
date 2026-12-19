package com.nishiyu.lunex.bio.entity.grid;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GridMathTest {

    @Test
    void digTicksFollowLegacyTurtleFormula() {
        // 石（硬度 1.5）を鉄ツルハシ（速度 6）で: ceil(1.5*30/6) = 8 tick
        assertEquals(8, GridMath.digTicks(1.5f, 6.0f, true, 1.0f));
        // 土（硬度 0.5）を素手で: ceil(0.5*30/1) = 15 tick
        assertEquals(15, GridMath.digTicks(0.5f, 1.0f, true, 1.0f));
        // 硬度 0（草花など）でも最低 1 tick
        assertEquals(1, GridMath.digTicks(0.0f, 1.0f, true, 1.0f));
    }

    @Test
    void miningSpeedTraitShortensDigTime() {
        assertEquals(4, GridMath.digTicks(1.5f, 6.0f, true, 2.0f));
        assertEquals(8, GridMath.digTicks(1.5f, 6.0f, true, 0.0f), "倍率 0 以下は 1.0 扱い");
    }

    @Test
    void unbreakableOrWrongToolCannotBeDug() {
        assertEquals(-1, GridMath.digTicks(-1.0f, 8.0f, true, 1.0f), "岩盤など");
        assertEquals(-1, GridMath.digTicks(1.5f, 1.0f, false, 1.0f), "適正ツールなし");
    }

    @Test
    void fuelItemsNeverOverflowTheBuffer() {
        int coal = 1600; // 1 個 16,000 FE
        assertEquals(4, GridMath.fuelItemsToBurn(coal, 64, 4, 100_000));
        assertEquals(6, GridMath.fuelItemsToBurn(coal, 64, Integer.MAX_VALUE, 100_000), "100,000 / 16,000 = 6 個まで");
        assertEquals(3, GridMath.fuelItemsToBurn(coal, 3, 10, 100_000), "手持ち数で頭打ち");
        assertEquals(0, GridMath.fuelItemsToBurn(coal, 64, 10, 15_999), "1 個分の空きがなければ燃やさない");
        assertEquals(0, GridMath.fuelItemsToBurn(0, 64, 10, 100_000), "燃料でない");
        assertEquals(0, GridMath.fuelItemsToBurn(coal, 0, 10, 100_000));
        assertEquals(0, GridMath.fuelItemsToBurn(coal, 64, 0, 100_000));
    }

    @Test
    void fuelEnergy() {
        assertEquals(16_000, GridMath.fuelEnergy(1600, 1));
        assertEquals(48_000, GridMath.fuelEnergy(1600, 3));
        assertEquals(0, GridMath.fuelEnergy(0, 3));
        assertEquals(Integer.MAX_VALUE, GridMath.fuelEnergy(Integer.MAX_VALUE, 2), "オーバーフローしない");
    }

    @Test
    void cellHeightRoundsUpBodyHeight() {
        assertEquals(2, GridMath.cellHeight(1.8f));
        assertEquals(1, GridMath.cellHeight(0.9f));
        assertEquals(1, GridMath.cellHeight(1.0f), "ちょうど 1 ブロックは 1");
        assertEquals(4, GridMath.cellHeight(3.6f));
        assertEquals(1, GridMath.cellHeight(0.0f));
    }

    @Test
    void scriptSlotsAreOneBased() {
        assertEquals(0, GridMath.toSlotIndex(1, 18));
        assertEquals(17, GridMath.toSlotIndex(18, 18));
        assertEquals(-1, GridMath.toSlotIndex(0, 18));
        assertEquals(-1, GridMath.toSlotIndex(19, 18));
        assertEquals(-1, GridMath.toSlotIndex(-3, 18));
    }

    @Test
    void mechanicalMobsGetAtLeastEighteenSlots() {
        assertEquals(18, GridMath.inventorySize(0, true));
        assertEquals(18, GridMath.inventorySize(9, true));
        assertEquals(27, GridMath.inventorySize(20, true));
        assertEquals(0, GridMath.inventorySize(0, false));
        assertEquals(9, GridMath.inventorySize(1, false));
        assertEquals(54, GridMath.inventorySize(999, false));
        assertEquals(54, GridMath.inventorySize(999, true));
    }
}
