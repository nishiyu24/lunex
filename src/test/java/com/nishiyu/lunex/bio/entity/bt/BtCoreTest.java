package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.BtComposites.*;
import com.nishiyu.lunex.bio.entity.bt.BtNode.Status;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ビヘイビアツリーの核（組み立て・修飾ノード）の単体テスト（COMPILATION_SPEC §10.5 PT-1）。ワールドもモブも使わない。
 * <p>
 * 葉は台本どおりの結果を返す偽物（{@link Scripted}）で、start / update / stop の呼び出しを記録する。
 * 「中断されたら必ず stop が呼ばれる」「実行中の子から再開する」「上の子が成り立てば下の子を中断する」を固定する。
 */
class BtCoreTest {

    /** 時刻を進められる文脈（モブ無し）。 */
    static final class FakeContext implements BtNode.Context {
        final Blackboard blackboard = new Blackboard();
        final EnumMap<BtNode.Resource, BtNode> owners = new EnumMap<>(BtNode.Resource.class);
        final List<String> errors = new ArrayList<>();
        int now;

        @Override
        public CustomBioMobEntity mob() {
            return null;
        }

        @Override
        public Blackboard blackboard() {
            return blackboard;
        }

        @Override
        public int now() {
            return now;
        }

        @Override
        public void reportError(BtNode node, RuntimeException e) {
            errors.add(node.label() + ": " + e.getMessage());
        }

        @Override
        public void claim(BtNode.Resource resource, BtNode owner) {
            owners.put(resource, owner);
        }

        @Override
        public boolean release(BtNode.Resource resource, BtNode owner) {
            if (owners.get(resource) != owner) return false;
            owners.remove(resource);
            return true;
        }

        Status tick(BtNode root) {
            Status s = root.tick(this);
            now++;
            return s;
        }
    }

    /** 台本どおりに結果を返し、呼び出しを記録する葉。台本を使い切ったら最後の結果をくり返す。 */
    static final class Scripted extends BtNode {
        final List<String> log;
        final Status[] script;
        int step;

        Scripted(String name, List<String> log, Status... script) {
            this.log = log;
            this.script = script;
            label(name);
        }

        @Override
        protected void start(Context ctx) {
            log.add(label() + ".start");
        }

        @Override
        protected Status update(Context ctx) {
            Status s = script[Math.min(step++, script.length - 1)];
            log.add(label() + "." + s.name().toLowerCase());
            return s;
        }

        @Override
        protected void stop(Context ctx, boolean interrupted) {
            log.add(label() + (interrupted ? ".halt" : ".stop"));
        }
    }

    private static final Status S = Status.SUCCESS, F = Status.FAILURE, R = Status.RUNNING;

    // ==========================================
    // 組み立て
    // ==========================================

    @Test
    void sequenceRunsInOrderAndResumesAtTheRunningChild() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Scripted a = new Scripted("a", log, S);
        Scripted b = new Scripted("b", log, R, S);
        Sequence seq = new Sequence(List.of(a, b));

        assertEquals(R, ctx.tick(seq));
        assertEquals(S, ctx.tick(seq), "2 tick 目は b から再開する（a をやり直さない）");
        assertEquals(List.of("a.start", "a.success", "a.stop", "b.start", "b.running", "b.success", "b.stop"), log);
        assertFalse(seq.isActive());
    }

    @Test
    void sequenceFailsAtTheFirstFailureAndRestartsFromTheTop() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Sequence seq = new Sequence(List.of(new Scripted("a", log, F, S), new Scripted("b", log, S)));
        assertEquals(F, ctx.tick(seq));
        assertEquals(List.of("a.start", "a.failure", "a.stop"), log);
        log.clear();
        assertEquals(S, ctx.tick(seq), "失敗の後は先頭からやり直す");
        assertEquals(List.of("a.start", "a.success", "a.stop", "b.start", "b.success", "b.stop"), log);
    }

    @Test
    void selectorTakesTheFirstSuccessAndResumesAtTheRunningChild() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Scripted a = new Scripted("a", log, F);
        Scripted b = new Scripted("b", log, R, S);
        Scripted c = new Scripted("c", log, S);
        Selector sel = new Selector(List.of(a, b, c));
        assertEquals(R, ctx.tick(sel));
        assertEquals(S, ctx.tick(sel));
        assertEquals(List.of("a.start", "a.failure", "a.stop", "b.start", "b.running", "b.success", "b.stop"), log,
                "実行中の b から再開し、a は評価し直さない。c は使わない");
        assertEquals(F, ctx.tick(new Selector(List.of(new Scripted("x", log, F), new Scripted("y", log, F)))));
    }

    @Test
    void priorityInterruptsARunningLowerChildWhenAHigherOneApplies() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Scripted high = new Scripted("high", log, F, F, R);
        Scripted low = new Scripted("low", log, R);
        Priority p = new Priority(List.of(high, low));

        assertEquals(R, ctx.tick(p));
        assertEquals(R, ctx.tick(p));
        assertTrue(low.isActive());
        log.clear();
        assertEquals(R, ctx.tick(p), "high が実行中になったら low を中断する");
        assertEquals(List.of("high.start", "high.running", "low.halt"), log);
        assertFalse(low.isActive());
        assertSame(high, p.runningChild());
    }

    @Test
    void priorityReevaluatesHigherChildrenEveryTick() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Priority p = new Priority(List.of(new Scripted("high", log, F), new Scripted("low", log, R)));
        ctx.tick(p);
        ctx.tick(p);
        assertEquals(2, log.stream().filter(l -> l.equals("high.failure")).count(), "上の子は毎 tick 評価し直す");
        assertEquals(1, log.stream().filter(l -> l.equals("low.start")).count(), "実行中の下の子は始め直さない");
    }

    @Test
    void parallelPolicies() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Scripted slow = new Scripted("slow", log, R, R, S);
        Scripted fast = new Scripted("fast", log, S);
        Parallel all = new Parallel(BtComposites.Policy.ALL, List.of(slow, fast));
        assertEquals(R, ctx.tick(all));
        assertEquals(R, ctx.tick(all));
        assertEquals(S, ctx.tick(all), "all: 全部の成功で成功");
        assertEquals(1, log.stream().filter(l -> l.equals("fast.success")).count(), "終わった子は動かし直さない");

        log.clear();
        Scripted running = new Scripted("running", log, R);
        Parallel any = new Parallel(BtComposites.Policy.ANY, List.of(running, new Scripted("done", log, S)));
        assertEquals(S, ctx.tick(any), "any: 1 つの成功で成功");
        assertTrue(log.contains("running.halt"), "残りの実行中の子は中断する");

        Parallel allFails = new Parallel(BtComposites.Policy.ALL, List.of(new Scripted("r", log, R), new Scripted("f", log, F)));
        assertEquals(F, ctx.tick(allFails));
    }

    // ==========================================
    // 修飾
    // ==========================================

    @Test
    void invertAndSucceed() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        assertEquals(F, ctx.tick(new Invert(new Scripted("a", log, S))));
        assertEquals(S, ctx.tick(new Invert(new Scripted("a", log, F))));
        assertEquals(R, ctx.tick(new Invert(new Scripted("a", log, R))));
        assertEquals(S, ctx.tick(new Succeed(new Scripted("a", log, F))));
        assertEquals(R, ctx.tick(new Succeed(new Scripted("a", log, R))));
    }

    @Test
    void loopRepeatsSuccessesAndStopsOnFailure() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Loop loop = new Loop(new Scripted("a", log, S), 3);
        assertEquals(R, ctx.tick(loop));
        assertEquals(R, ctx.tick(loop));
        assertEquals(S, ctx.tick(loop), "3 回目の成功で成功");
        assertEquals(3, log.stream().filter(l -> l.equals("a.start")).count(), "くり返しごとに start から始める");

        assertEquals(F, ctx.tick(new Loop(new Scripted("b", log, F), 0)));
        Loop forever = new Loop(new Scripted("c", log, S), 0);
        for (int i = 0; i < 10; i++) assertEquals(R, ctx.tick(forever), "times = 0 は終わらない");
    }

    @Test
    void retryTriesUpToTimes() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Retry retry = new Retry(new Scripted("a", log, F, F, S), 3);
        assertEquals(R, ctx.tick(retry));
        assertEquals(R, ctx.tick(retry));
        assertEquals(S, ctx.tick(retry), "3 回目で成功");
        Retry giveUp = new Retry(new Scripted("b", log, F), 2);
        assertEquals(R, ctx.tick(giveUp));
        assertEquals(F, ctx.tick(giveUp), "2 回失敗したら失敗");
    }

    @Test
    void cooldownSkipsTheChildAfterItFinishes() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Cooldown cd = new Cooldown(new Scripted("a", log, S), 5);
        assertEquals(S, ctx.tick(cd));
        for (int i = 0; i < 4; i++) assertEquals(F, ctx.tick(cd), "待ち時間の間は子を動かさずに失敗");
        assertEquals(1, log.stream().filter(l -> l.equals("a.start")).count());
        assertEquals(S, ctx.tick(cd), "待ち時間が過ぎたら動かす");
    }

    @Test
    void timeoutInterruptsTheChild() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Timeout t = new Timeout(new Scripted("a", log, R), 3);
        assertEquals(R, ctx.tick(t));
        assertEquals(R, ctx.tick(t));
        assertEquals(R, ctx.tick(t));
        assertEquals(F, ctx.tick(t), "3 tick を超えたら失敗");
        assertEquals("a.halt", log.get(log.size() - 1), "子は中断される");
    }

    @Test
    void guardInterruptsTheBodyWhenTheConditionStopsHolding() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Scripted cond = new Scripted("cond", log, S, S, F);
        Scripted body = new Scripted("body", log, R);
        Guard g = new Guard(cond, body);
        assertEquals(R, ctx.tick(g));
        assertEquals(R, ctx.tick(g));
        assertEquals(F, ctx.tick(g));
        assertEquals("body.halt", log.get(log.size() - 1));
        assertSame(null, g.runningChild());
    }

    // ==========================================
    // 中断・例外・実行中の枝
    // ==========================================

    @Test
    void haltStopsEveryActiveNodeOnceDeepestFirst() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        Scripted leaf = new Scripted("leaf", log, R);
        Sequence inner = (Sequence) new Sequence(List.of(leaf)).label("inner");
        Priority root = (Priority) new Priority(List.of(inner)).label("root");
        ctx.tick(root);
        assertEquals(List.of("root", "inner", "leaf"), BehaviorTree.runningPath(root));
        log.clear();
        root.halt(ctx);
        root.halt(ctx);
        assertEquals(List.of("leaf.halt"), log, "中断は 1 回だけ、葉の stop(interrupted = true) が呼ばれる");
        assertFalse(root.isActive() || inner.isActive() || leaf.isActive());
        assertEquals(List.of(), BehaviorTree.runningPath(root));
    }

    @Test
    void scansAreSpreadAcrossTicksByThePhaseOfEachMob() {
        int interval = BtSensing.SEARCH_INTERVAL;
        for (int phase = 0; phase < interval; phase++) {
            for (int from = -5; from < 45; from++) {
                int t = BtSensing.nextScan(phase, from, interval);
                assertTrue(t >= from && t < from + interval, "次の探索は from 以降の 1 周期以内: " + t);
                assertEquals(0, Math.floorMod(t + phase, interval), "位相に揃う");
            }
        }
        // 同じ tick（0）に読み込まれた 20 体（連番の位相）は、20 個の別々の tick に探索する（以前は全員が同じ tick だった）
        Set<Integer> ticks = new HashSet<>();
        for (int phase = 0; phase < interval; phase++) ticks.add(BtSensing.nextScan(phase, 0, interval));
        assertEquals(interval, ticks.size());
        // 探索した直後の次の探索はちょうど 1 周期後（位相を保つ）
        int first = BtSensing.nextScan(7, 0, interval);
        assertEquals(first + interval, BtSensing.nextScan(7, first + 1, interval));
        assertEquals(5, BtSensing.nextScan(3, 5, 1), "間隔 1 は毎 tick");
        assertEquals(0, BtSensing.phase(null, interval), "モブなし（単体テスト）は位相 0");
    }

    @Test
    void anExceptionFailsTheNodeAndIsReported() {
        List<String> log = new ArrayList<>();
        FakeContext ctx = new FakeContext();
        BtNode boom = new BtNode() {
            @Override
            protected Status update(Context c) {
                throw new IllegalStateException("boom");
            }

            @Override
            protected void stop(Context c, boolean interrupted) {
                log.add("boom.stop");
            }
        }.label("boom");
        Selector sel = new Selector(List.of(boom, new Scripted("fallback", log, S)));
        assertEquals(S, ctx.tick(sel), "例外は失敗として扱い、次の子へ進む");
        assertEquals(List.of("boom: boom"), ctx.errors);
        assertTrue(log.contains("boom.stop"), "例外のときも stop は呼ばれる");
    }

    @Test
    void onlyTheOwnerOfAResourceCleansItUp() {
        FakeContext ctx = new FakeContext();
        BtNode lower = new Scripted("lower", new ArrayList<>(), R);
        BtNode higher = new Scripted("higher", new ArrayList<>(), R);
        ctx.claim(BtNode.Resource.MOVE, lower);
        ctx.claim(BtNode.Resource.MOVE, higher);
        assertFalse(ctx.release(BtNode.Resource.MOVE, lower), "後から使い始めたノードが持ち主");
        assertTrue(ctx.release(BtNode.Resource.MOVE, higher));
    }

    @Test
    void blackboardDropsMissingValuesAndNormalizesNumbers() {
        Blackboard bb = new Blackboard();
        bb.set("n", 3);
        assertEquals(3.0, bb.get("n"));
        assertEquals(3.0, bb.number("n", 0));
        bb.set("n", null);
        assertFalse(bb.has("n"));
        assertThrows(IllegalArgumentException.class, () -> bb.set("bad", new Object()));
        assertTrue(Blackboard.Type.TARGET.accepts(Blackboard.Type.ENTITY));
        assertTrue(Blackboard.Type.TARGET.accepts(Blackboard.Type.BLOCK));
        assertFalse(Blackboard.Type.ENTITY.accepts(Blackboard.Type.BLOCK));
        assertTrue(Blackboard.Type.ANY.accepts(Blackboard.Type.NUMBER));
    }
}
