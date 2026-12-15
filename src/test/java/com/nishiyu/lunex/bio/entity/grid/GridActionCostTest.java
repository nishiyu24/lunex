package com.nishiyu.lunex.bio.entity.grid;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridActionCost;

class GridActionCostTest {

    @Test
    void baseCostsMatchLegacyTurtle() {
        assertEquals(200, GridActionCost.MOVE.baseCost());
        assertEquals(50, GridActionCost.TURN.baseCost());
        assertEquals(150, GridActionCost.DIG.baseCost());
        assertEquals(50, GridActionCost.PLACE.baseCost());
    }

    @Test
    void multiplierScalesAndRoundsUp() {
        assertEquals(200, GridActionCost.MOVE.cost(1.0));
        assertEquals(400, GridActionCost.MOVE.cost(2.0));
        assertEquals(17, GridActionCost.TURN.cost(0.33)); // 16.5 → 17
        assertEquals(1, GridActionCost.PLACE.cost(0.001));
    }

    @Test
    void zeroNegativeOrNaNMultiplierMakesActionsFree() {
        for (GridActionCost c : GridActionCost.values()) {
            assertEquals(0, c.cost(0.0));
            assertEquals(0, c.cost(-1.0));
            assertEquals(0, c.cost(Double.NaN));
        }
    }

    @Test
    void currentMultiplierDefaultsToOneWhenConfigIsNotLoaded() {
        double m = GridActionCost.currentMultiplier();
        assertEquals(1.0, m, 1e-9);
    }
}
