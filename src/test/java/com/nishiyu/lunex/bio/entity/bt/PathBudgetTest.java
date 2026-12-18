package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.bio.entity.bt.PathBudget.Queue;
import com.nishiyu.lunex.bio.entity.bt.PathBudget.Request;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 経路計算の開始数の予算（COMPILATION_SPEC §10.5 PE-1）の単体テスト。ワールドを使わない。
 * 「開始数が上限内」「近い個体を優先」「待ち時間で繰り上がり、遠い個体も処理される」「無効・取り消した予約が残らない」を固定する。
 */
class PathBudgetTest {

    /** 始まった順に名前を記録する要求を出す。 */
    private static Request submit(Queue q, List<String> log, String name, Object mob, double distance, long now) {
        return q.submit(mob, new Object(), () -> distance, () -> true, () -> {
            log.add(name);
            return true;
        }, now);
    }

    @Test
    void startsImmediatelyWhileTheBudgetLastsAndQueuesTheRest() {
        Queue q = new Queue();
        List<String> log = new ArrayList<>();
        q.beginTick(0, 2);
        Request a = submit(q, log, "a", "m1", 5, 0);
        Request b = submit(q, log, "b", "m2", 5, 0);
        Request c = submit(q, log, "c", "m3", 5, 0);
        assertTrue(a.started() && a.ok());
        assertTrue(b.started());
        assertTrue(c.pending(), "上限を超えた要求は待つ");
        assertEquals(1, q.size());
        assertEquals(2, q.startedThisTick());

        q.beginTick(1, 2);
        assertTrue(c.started(), "次の tick の初めに始まる");
        assertEquals(List.of("a", "b", "c"), log);
    }

    @Test
    void neverStartsMoreThanTheLimitPerTick() {
        Queue q = new Queue();
        List<String> log = new ArrayList<>();
        for (long t = 0; t < 50; t++) {
            q.beginTick(t, 3);
            int before = log.size();
            for (int i = 0; i < 7; i++) submit(q, log, "r" + t + "_" + i, "m" + i, i, t);
            assertTrue(log.size() - before <= 3, "tick " + t + " の開始数 " + (log.size() - before));
        }
    }

    @Test
    void theBudgetIsResetOnlyAtTheStartOfTheLevelTick() {
        // ゲーム時刻は LevelTickEvent.Pre の後に進む。エンティティの要求の時刻が Pre と違っても、同じ tick の予算を使う
        Queue q = new Queue();
        List<String> log = new ArrayList<>();
        q.beginTick(10, 2);
        for (int i = 0; i < 5; i++) submit(q, log, "r" + i, "m" + i, 1, 11);
        assertEquals(2, log.size(), "Pre の後に時刻が進んでも上限は 2");
        q.beginTick(11, 2);
        assertEquals(4, log.size());
    }

    @Test
    void nearerMobsStartFirstWhenTheBudgetIsShort() {
        Queue q = new Queue();
        List<String> log = new ArrayList<>();
        q.beginTick(0, 1);
        submit(q, log, "filler", "m0", 0, 0); // 予算を使い切る
        submit(q, log, "far", "m1", 100, 0);
        submit(q, log, "near", "m2", 3, 0);
        submit(q, log, "mid", "m3", 40, 0);
        for (long t = 1; t <= 3; t++) q.beginTick(t, 1);
        assertEquals(List.of("filler", "near", "mid", "far"), log);
    }

    @Test
    void waitingRaisesThePrioritySoFarMobsAreNotStarved() {
        Queue q = new Queue();
        List<String> log = new ArrayList<>();
        q.beginTick(0, 1);
        submit(q, log, "filler", "m0", 0, 0);
        Request far = submit(q, log, "far", "far", 200, 0);
        submit(q, log, "near0", "n0", 0, 0);
        long startedAt = -1;
        // 毎 tick、近い個体（距離 0）が 1 件ずつ要求し続ける（開始数 1 と同じ流量）
        for (long t = 1; t <= 300 && startedAt < 0; t++) {
            q.beginTick(t, 1);
            if (far.started()) startedAt = t;
            submit(q, log, "near" + t, "n" + t, 0, t);
        }
        assertTrue(startedAt > 1, "近い個体が先: " + startedAt);
        // 点数 = 距離 − 2×待ち tick。距離 200 の個体は約 100 tick で、新しく来る距離 0 の要求より前に出る
        assertTrue(startedAt <= 110, "遠い個体も上限付きの待ちで始まる: " + startedAt);
    }

    @Test
    void aNewRequestFromTheSameOwnerReplacesThePendingOne() {
        Queue q = new Queue();
        List<String> log = new ArrayList<>();
        q.beginTick(0, 1);
        submit(q, log, "filler", "m0", 0, 0);
        Object owner = new Object();
        Request old = q.submit("m1", owner, () -> 1, () -> true, () -> log.add("old"), 0);
        Request fresh = q.submit("m1", owner, () -> 1, () -> true, () -> log.add("new"), 0);
        assertEquals(Request.State.CANCELLED, old.state(), "古い経路は捨てる");
        assertEquals(1, q.size());
        q.beginTick(1, 1);
        assertTrue(fresh.started());
        assertEquals(List.of("filler", "new"), log);
    }

    @Test
    void cancelledAndRemovedMobsLeaveNoReservation() {
        Queue q = new Queue();
        List<String> log = new ArrayList<>();
        q.beginTick(0, 1);
        submit(q, log, "filler", "m0", 0, 0);
        Request a = submit(q, log, "a", "gone", 1, 0);
        Request b = submit(q, log, "b", "gone", 1, 0);
        Request c = submit(q, log, "c", "stays", 1, 0);
        boolean[] alive = {true};
        Request d = q.submit("dies", new Object(), () -> 1, () -> alive[0], () -> log.add("d"), 0);
        Request e = submit(q, log, "e", "stays", 1, 0);
        e.cancel();
        q.cancelMob("gone");
        alive[0] = false;
        assertEquals(List.of(a.state(), b.state(), e.state()), List.of(Request.State.CANCELLED, Request.State.CANCELLED, Request.State.CANCELLED));
        assertEquals(2, q.size(), "c と d が残る");
        q.beginTick(1, 5);
        assertEquals(Request.State.CANCELLED, d.state(), "除去された個体の予約は始めずに捨てる");
        assertTrue(c.started());
        assertEquals(0, q.size());
        assertEquals(List.of("filler", "c"), log);
    }

    @Test
    void cancellingAStartedRequestChangesNothing() {
        Queue q = new Queue();
        q.beginTick(0, 1);
        Request r = q.submit("m", new Object(), () -> 1, () -> true, () -> false, 0);
        r.cancel();
        assertTrue(r.started());
        assertFalse(r.ok(), "経路が見つからなかった結果はそのまま");
    }
}
