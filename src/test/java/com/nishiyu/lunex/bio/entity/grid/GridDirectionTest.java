package com.nishiyu.lunex.bio.entity.grid;

import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection;

class GridDirectionTest {

    @ParameterizedTest(name = "facing={0}, {1} -> {2}")
    @CsvSource({
            // 相対方向（旧 TurtleAPI.parseDirection と同じ対応）
            "north, front, north", "north, forward, north", "north, back, south", "north, backward, south",
            "north, left, west", "north, right, east",
            "east, front, east", "east, left, north", "east, right, south", "east, back, west",
            "south, left, east", "west, right, north",
            // 絶対方向・上下は向きに依存しない
            "east, north, north", "east, south, south", "west, east, east", "south, west, west",
            "north, up, up", "west, down, down",
    })
    void resolvesRelativeAndAbsoluteDirections(String facing, String input, String expected) {
        assertEquals(Direction.byName(expected), GridDirection.resolve(Direction.byName(facing), input));
    }

    @Test
    void resolveIsCaseAndWhitespaceInsensitive() {
        assertEquals(Direction.WEST, GridDirection.resolve(Direction.NORTH, "  LEFT "));
        assertEquals(Direction.UP, GridDirection.resolve(Direction.NORTH, "Up"));
    }

    @Test
    void resolveRejectsUnknownAndNull() {
        assertNull(GridDirection.resolve(Direction.NORTH, "sideways"));
        assertNull(GridDirection.resolve(Direction.NORTH, ""));
        assertNull(GridDirection.resolve(Direction.NORTH, null));
    }

    @Test
    void verticalFacingFallsBackToNorthForRelativeDirections() {
        assertEquals(Direction.NORTH, GridDirection.resolve(Direction.UP, "front"));
        assertEquals(Direction.WEST, GridDirection.turn(Direction.DOWN, true));
    }

    @Test
    void turnRotatesNinetyDegrees() {
        assertEquals(Direction.WEST, GridDirection.turn(Direction.NORTH, true));
        assertEquals(Direction.EAST, GridDirection.turn(Direction.NORTH, false));
        Direction d = Direction.SOUTH;
        for (int i = 0; i < 4; i++) d = GridDirection.turn(d, false);
        assertEquals(Direction.SOUTH, d, "4 回右旋回で元の向きへ戻る");
    }

    @Test
    void yawRoundTripForAllHorizontalDirections() {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            assertEquals(d, GridDirection.fromYaw(GridDirection.toYaw(d)));
            assertEquals(d, GridDirection.fromYaw(GridDirection.toYaw(d) + 30.0f), "近い角度は同じ向きへスナップする");
            assertEquals(d, GridDirection.fromYaw(GridDirection.toYaw(d) + 360.0f));
        }
    }

    @Test
    void everyDirectionConstantResolves() {
        assertEquals(10, GridDirection.CONSTANTS.size());
        for (String key : GridDirection.CONSTANTS) {
            assertNotNull(GridDirection.resolve(Direction.NORTH, key.toLowerCase()), "方向の名前はすべて解決できる: " + key);
        }
    }
}
