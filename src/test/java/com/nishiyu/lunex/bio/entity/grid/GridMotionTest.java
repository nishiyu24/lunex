package com.nishiyu.lunex.bio.entity.grid;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridMotion;

class GridMotionTest {

    private static final double EPS = 1.0e-6;

    @Test
    void movesFromStartToTargetInExactTickCount() {
        Vec3 from = new Vec3(0.5, 64, 0.5);
        Vec3 to = new Vec3(0.5, 64, -0.5);
        GridMotion m = new GridMotion(from, to, 180f, 180f, 6);

        assertEquals(0.0, m.position().distanceTo(from), EPS);
        for (int i = 0; i < 5; i++) {
            m.tick();
            assertFalse(m.isDone(), "tick " + (i + 1) + " ではまだ完了しない");
        }
        m.tick();
        assertTrue(m.isDone());
        assertEquals(0.0, m.position().distanceTo(to), EPS);
        assertEquals(to, m.target());
    }

    @Test
    void easedProgressIsMonotonicAndSymmetric() {
        GridMotion m = new GridMotion(Vec3.ZERO, new Vec3(1, 0, 0), 0f, 0f, 10);
        float prev = -1;
        for (int i = 0; i <= 10; i++) {
            float p = m.easedProgress();
            assertTrue(p >= prev, "進捗は単調増加");
            prev = p;
            m.tick();
        }
        assertEquals(0.5f, GridMotion.ease(0.5f), 1e-6);
        assertEquals(1.0f - GridMotion.ease(0.2f), GridMotion.ease(0.8f), 1e-6);
        assertEquals(0.0f, GridMotion.ease(-1f), 1e-6);
        assertEquals(1.0f, GridMotion.ease(2f), 1e-6);
    }

    @Test
    void tickDoesNotOvershoot() {
        GridMotion m = new GridMotion(Vec3.ZERO, new Vec3(0, 1, 0), 0f, 0f, 2);
        for (int i = 0; i < 10; i++) m.tick();
        assertEquals(1.0f, m.linearProgress(), 1e-6);
        assertEquals(1.0, m.position().y, EPS);
    }

    @Test
    void yawTakesShortestPathAcrossWrapAround() {
        // 350° → 10° は -340° ではなく +20° 回る
        GridMotion m = new GridMotion(Vec3.ZERO, Vec3.ZERO, 350f, 10f, 4);
        m.tick();
        m.tick();
        assertEquals(360f, m.yaw(), 1e-3);
        assertEquals(370f, m.targetYaw(), 1e-3);
    }

    @Test
    void turnLeftFromNorthRotatesMinusNinety() {
        GridMotion m = new GridMotion(Vec3.ZERO, Vec3.ZERO, 180f, 90f, 6);
        assertEquals(90f, m.targetYaw(), 1e-3);
    }

    @Test
    void nonPositiveDurationCompletesInOneTick() {
        GridMotion m = new GridMotion(Vec3.ZERO, new Vec3(1, 0, 0), 0f, 0f, 0);
        assertEquals(1, m.totalTicks());
        m.tick();
        assertTrue(m.isDone());
    }
}
