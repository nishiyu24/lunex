package com.nishiyu.lunex.bio.entity.grid;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MobEnergyBufferTest {

    @Test
    void defaultsMatchLegacyTurtleBuffer() {
        MobEnergyBuffer b = new MobEnergyBuffer(v -> {
        });
        assertEquals(100_000, b.getMaxEnergyStored());
        assertEquals(0, b.getEnergyStored());
        assertTrue(b.canReceive());
        assertFalse(b.canExtract());
    }

    @Test
    void receiveIsLimitedByRateAndCapacity() {
        MobEnergyBuffer b = new MobEnergyBuffer(2_500, 1_000, v -> {
        });
        assertEquals(1_000, b.receiveEnergy(5_000, false));
        assertEquals(1_000, b.receiveEnergy(5_000, false));
        assertEquals(500, b.receiveEnergy(5_000, false), "残り容量で頭打ち");
        assertEquals(0, b.receiveEnergy(5_000, false));
        assertEquals(2_500, b.getEnergyStored());
        assertEquals(0, b.receiveEnergy(-5, false));
    }

    @Test
    void simulateDoesNotChangeState() {
        List<Integer> events = new ArrayList<>();
        MobEnergyBuffer b = new MobEnergyBuffer(10_000, 1_000, events::add);
        assertEquals(1_000, b.receiveEnergy(1_000, true));
        assertEquals(0, b.getEnergyStored());
        assertTrue(events.isEmpty());
    }

    @Test
    void extractIsAlwaysRejected() {
        MobEnergyBuffer b = new MobEnergyBuffer(v -> {
        });
        b.add(5_000);
        assertEquals(0, b.extractEnergy(1_000, false));
        assertEquals(5_000, b.getEnergyStored());
    }

    @Test
    void consumeIsAllOrNothing() {
        MobEnergyBuffer b = new MobEnergyBuffer(v -> {
        });
        b.add(250);
        assertTrue(b.consume(200));
        assertEquals(50, b.getEnergyStored());
        assertFalse(b.consume(200), "不足時は失敗");
        assertEquals(50, b.getEnergyStored(), "失敗時は消費しない");
        assertTrue(b.consume(0), "コスト 0（無償設定）は常に成功");
        assertTrue(b.consume(-3));
        assertEquals(50, b.getEnergyStored());
    }

    @Test
    void addIgnoresReceiveRateButNotCapacity() {
        MobEnergyBuffer b = new MobEnergyBuffer(20_000, 1_000, v -> {
        });
        assertEquals(16_000, b.add(16_000), "燃料投入は受電レート制限を受けない");
        assertEquals(4_000, b.add(16_000));
        assertEquals(20_000, b.getEnergyStored());
        assertEquals(0, b.space());
    }

    @Test
    void listenerFiresOnlyOnActualChange() {
        List<Integer> events = new ArrayList<>();
        MobEnergyBuffer b = new MobEnergyBuffer(1_000, 1_000, events::add);
        b.setStored(500);
        b.setStored(500);
        b.setStored(5_000);
        b.setStored(-1);
        assertEquals(List.of(500, 1_000, 0), events);
    }
}
