package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.BtComposites.*;
import com.nishiyu.lunex.bio.entity.bt.BtNode.Status;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * イベント駆動の評価器（COMPILATION_SPEC §10.5 PE-2〜4）の単体テスト。ワールドもモブも使わない。
 * <ul>
 *   <li>乱数で作った木を、同じセンサー入力・乱数・時刻で参照実装（毎 tick 評価）とイベント駆動で動かし、tick ごとの行動列が一致する</li>
 *   <li>タスクの結末は理由付きで 1 度だけ（中断・先取り・ガード・期限・並列の打ち切り・停止）</li>
 *   <li>通知の無い tick では木を評価しない。間引きの解除で再同期する。確率は毎 tick 試したときと同じ分布</li>
 *   <li>技の溜め・発動・硬直の tick と、溜め中の中断</li>
 * </ul>
 */
class BtRunnerTest {

    // ==========================================
    // 試験用の評価器と葉
    // ==========================================

    /** 時刻を外から進める評価器（モブ無し）。 */
    static final class TestRunner extends BtRunner {
        final Blackboard blackboard = new Blackboard();
        final Random random;
        final List<TaskResult> ended = new ArrayList<>();
        final List<Integer> started = new ArrayList<>();
        int now;

        TestRunner(Mode mode, long seed) {
            this.random = new Random(seed);
            setMode(mode);
        }

        void load(BtNode root, BtNode... ambient) {
            setTrees(root, List.of(ambient));
        }

        void step() {
            tickRunner();
            now++;
        }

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
            throw new AssertionError(node.label(), e);
        }

        @Override
        public double nextRandom() {
            return random.nextDouble();
        }

        @Override
        public int taskStarted(BtNode leaf) {
            int id = super.taskStarted(leaf);
            started.add(id);
            return id;
        }

        @Override
        public void taskEnded(BtNode leaf, TaskResult result) {
            ended.add(result);
            super.taskEnded(leaf, result);
        }
    }

    /** センサーの入力（tick ごとの値。外から書き換える）。 */
    static final class World {
        final boolean[] values;

        World(int n) {
            values = new boolean[n];
        }
    }

    /** 世界の値 i を読む条件（センサーの間隔 1）。 */
    static BtNode cond(World world, int i, List<String> log) {
        Sensor s = Sensor.of("test:" + i, 1, ctx -> world.values[i]);
        return new BtNode.Condition(ctx -> Boolean.TRUE.equals(ctx.sense(s))).label("c" + i);
    }

    /** {@code steps} 回の update で終わるタスク（結果は {@code result}）。開始・各 step・中断を記録する。 */
    static final class Task extends BtNode {
        final List<String> log;
        final int steps;
        final Status result;
        int done;

        Task(String name, List<String> log, int steps, Status result) {
            this.log = log;
            this.steps = steps;
            this.result = result;
            label(name);
        }

        @Override
        protected void start(Context ctx) {
            done = 0;
            log.add(ctx.now() + " " + label() + " start");
        }

        @Override
        protected Status update(Context ctx) {
            done++;
            log.add(ctx.now() + " " + label() + " step" + done);
            return done >= steps ? result : Status.RUNNING;
        }

        @Override
        protected void stop(Context ctx, boolean interrupted) {
            log.add(ctx.now() + " " + label() + (interrupted ? " halt" : " end"));
        }
    }

    /** 1 tick で終わる行動（依存先を宣言しない）。 */
    static BtNode instant(String name, List<String> log, boolean ok) {
        return new BtNode.Condition(ctx -> {
            log.add(ctx.now() + " " + name + " do");
            return ok;
        }).label(name);
    }

    // ==========================================
    // 乱数の木
    // ==========================================

    /** 同じ種から同じ形の木を作る（2 つの評価器に別々のインスタンスを渡すため）。 */
    static final class TreeGen {
        final Random r;
        final World world;
        final List<String> log;
        int names;

        TreeGen(long seed, World world, List<String> log) {
            this.r = new Random(seed);
            this.world = world;
            this.log = log;
        }

        BtNode node(int depth) {
            int k = depth >= 4 ? r.nextInt(4) : r.nextInt(16);
            return switch (k) {
                case 0, 1 -> cond(world, r.nextInt(world.values.length), log);
                case 2 -> new Task("t" + names++, log, 1 + r.nextInt(6), r.nextInt(4) == 0 ? Status.FAILURE : Status.SUCCESS);
                case 3 -> r.nextBoolean() ? instant("i" + names++, log, r.nextBoolean()) : new BtConditions.Chance(0.05 + r.nextDouble() * 0.3);
                case 4, 5 -> new Sequence(children(depth));
                case 6, 7 -> new Selector(children(depth));
                case 8, 9 -> new Priority(children(depth));
                case 10 -> new Parallel(r.nextBoolean() ? Policy.ALL : Policy.ANY, children(depth));
                case 11 -> r.nextBoolean() ? new Invert(node(depth + 1)) : new Succeed(node(depth + 1));
                case 12 -> new Loop(node(depth + 1), r.nextInt(4));
                case 13 -> new Retry(node(depth + 1), 1 + r.nextInt(3));
                case 14 -> r.nextBoolean() ? new Cooldown(node(depth + 1), 1 + r.nextInt(15)) : new Timeout(node(depth + 1), 1 + r.nextInt(12));
                default -> new Guard(cond(world, r.nextInt(world.values.length), log), node(depth + 1));
            };
        }

        List<BtNode> children(int depth) {
            int n = 1 + r.nextInt(3);
            List<BtNode> out = new ArrayList<>();
            for (int i = 0; i < n; i++) out.add(node(depth + 1));
            return out;
        }
    }

    /** 2 つの方式で同じ木を動かし、tick ごとの行動（記録の並びは tick 内で整列）を比べる。 */
    private static void compare(long seed, int ticks) {
        int sensors = 4;
        World worldA = new World(sensors), worldB = new World(sensors);
        List<String> logA = new ArrayList<>(), logB = new ArrayList<>();
        TestRunner ref = new TestRunner(BtRunner.Mode.REFERENCE, seed);
        TestRunner evt = new TestRunner(BtRunner.Mode.EVENT, seed);
        TreeGen genA = new TreeGen(seed, worldA, logA), genB = new TreeGen(seed, worldB, logB);
        ref.load(genA.node(0), genA.node(2));
        evt.load(genB.node(0), genB.node(2));
        Random inputs = new Random(seed * 31 + 7);
        for (int t = 0; t < ticks; t++) {
            // 入力はときどき変わる（同じ tick に両方へ同じ値）
            for (int i = 0; i < sensors; i++) {
                if (inputs.nextInt(25) == 0) {
                    boolean v = !worldA.values[i];
                    worldA.values[i] = v;
                    worldB.values[i] = v;
                }
            }
            int a = logA.size(), b = logB.size();
            ref.step();
            evt.step();
            List<String> stepA = new ArrayList<>(logA.subList(a, logA.size()));
            List<String> stepB = new ArrayList<>(logB.subList(b, logB.size()));
            Collections.sort(stepA);
            Collections.sort(stepB);
            if (!stepA.equals(stepB)) {
                fail("種 " + seed + " の tick " + t + " で行動が違う\n参照: " + stepA + "\nイベント: " + stepB
                        + "\n直前の参照の記録: " + logA.subList(Math.max(0, a - 12), a));
            }
        }
    }

    @Test
    void eventDrivenEvaluationMatchesTheReferenceOnRandomTrees() {
        for (long seed = 1; seed <= 400; seed++) compare(seed, 300);
    }

    @Test
    void eventDrivenEvaluationSkipsQuietTicks() {
        // 400 本の乱数の木を 300 tick。イベント駆動の評価回数は参照実装（毎 tick）より少ない。
        // 乱数の木は依存先を宣言しない葉（即時の行動）が多く、それを含む木は毎 tick 評価に近づくため、削減は実際の木より小さい
        long ref = 0, evt = 0;
        for (long seed = 1; seed <= 400; seed++) {
            World w = new World(4);
            TestRunner r = new TestRunner(BtRunner.Mode.EVENT, seed);
            TreeGen g = new TreeGen(seed, w, new ArrayList<>());
            r.load(g.node(0), g.node(2));
            Random inputs = new Random(seed * 31 + 7);
            for (int t = 0; t < 300; t++) {
                for (int i = 0; i < 4; i++) if (inputs.nextInt(25) == 0) w.values[i] = !w.values[i];
                r.step();
            }
            ref += 300;
            evt += r.evaluations();
        }
        assertTrue(evt < ref * 0.8, "評価回数 " + evt + " / 参照 " + ref);
    }

    // ==========================================
    // 評価の契機
    // ==========================================

    @Test
    void anIdleTreeIsNotEvaluatedUntilASensorChanges() {
        World w = new World(1);
        List<String> log = new ArrayList<>();
        TestRunner r = new TestRunner(BtRunner.Mode.EVENT, 1);
        r.load(new Sequence(List.of(cond(w, 0, log), new Task("work", log, 3, Status.SUCCESS))));
        for (int t = 0; t < 50; t++) r.step();
        assertEquals(1, r.evaluations(), "初回だけ評価する");
        assertEquals(List.of("test:0"), r.watchedSensors());
        w.values[0] = true;
        r.step(); // t=50: 変化に気付いて評価し、work を始める
        assertEquals(2, r.evaluations());
        assertEquals(List.of("50 work start", "50 work step1"), log);
        r.step();
        r.step(); // t=52: work が終わり、同じ tick に評価し直す（列は成功で終わる）
        assertTrue(log.contains("52 work step3"), log.toString());
        assertTrue(log.contains("52 work end"), log.toString());
        assertEquals(3, r.evaluations(), "初回 + 変化 + 完了: " + log);
        r.step(); // t=53: 完了を返した葉は依存先を宣言していないので次の tick にも評価し、毎 tick 評価と同じく作業をやり直す
        assertEquals(4, r.evaluations());
        assertTrue(log.contains("53 work start"), log.toString());
    }

    @Test
    void eventsWakeTheTreeAndEventsDuringEvaluationWaitForTheNextTick() {
        List<String> log = new ArrayList<>();
        TestRunner r = new TestRunner(BtRunner.Mode.EVENT, 1);
        int[] seen = {0};
        BtNode probe = new BtNode.Condition(ctx -> {
            ctx.watchEvent(MobEvent.Kind.HURT);
            MobEvent e = ctx.lastEvent(MobEvent.Kind.HURT);
            seen[0]++;
            if (e != null && e.detail().equals("first")) {
                // 評価の最中の通知は次の tick に回る
                ((TestRunner) ctx).post(new MobEvent(MobEvent.Kind.HURT, ctx.now(), null, "second"));
            }
            return false;
        });
        r.load(probe);
        r.step();
        r.step();
        assertEquals(1, seen[0]);
        r.post(new MobEvent(MobEvent.Kind.HURT, r.now, null, "first"));
        r.step(); // 通知で評価 → 評価中に 2 つ目の通知
        assertEquals(2, seen[0]);
        r.step(); // 2 つ目の通知で評価
        assertEquals(3, seen[0]);
        r.step();
        assertEquals(3, seen[0], "それ以上は起こさない");
        assertTrue(log.isEmpty());
    }

    @Test
    void timersWakeAtTheirDeadline() {
        List<String> log = new ArrayList<>();
        TestRunner r = new TestRunner(BtRunner.Mode.EVENT, 1);
        // 終わってから 10 tick は失敗する冷却。冷却中は 10 tick 後に評価を予約する
        r.load(new Cooldown(new Task("swing", log, 1, Status.SUCCESS), 10));
        for (int t = 0; t < 25; t++) r.step();
        assertEquals(List.of("0 swing start", "0 swing step1", "0 swing end", "10 swing start", "10 swing step1", "10 swing end",
                "20 swing start", "20 swing step1", "20 swing end"), log);
        assertTrue(r.evaluations() <= 3 * 2 + 1, "冷却の間は評価しない: " + r.evaluations());
    }

    @Test
    void aTimeoutInterruptsAtItsDeadline() {
        List<String> log = new ArrayList<>();
        TestRunner r = new TestRunner(BtRunner.Mode.EVENT, 1);
        r.load(new Timeout(new Task("long", log, 100, Status.SUCCESS), 5));
        for (int t = 0; t < 7; t++) r.step();
        assertEquals("5 long halt", log.get(6), log.toString());
        assertEquals("6 long start", log.get(7), "根が終わったので次の tick に始め直す: " + log);
        assertEquals(new TaskResult(1, "long", TaskResult.Outcome.INTERRUPTED, BtNode.TIMED_OUT), r.ended.get(0));
    }

    @Test
    void resumingAfterAGapReevaluates() {
        World w = new World(1);
        List<String> log = new ArrayList<>();
        TestRunner r = new TestRunner(BtRunner.Mode.EVENT, 1);
        r.load(new Sequence(List.of(cond(w, 0, log), new Task("work", log, 1000, Status.SUCCESS))));
        w.values[0] = true;
        r.step();
        int before = r.evaluations();
        r.now += 40; // 40 tick の間 tick されなかった（Goal が止まっていた等）
        r.step();
        assertEquals(before + 1, r.evaluations(), "間があいたら評価し直す");
    }

    @Test
    void throttlingSkipsPollsAndReleasingItResyncs() {
        World w = new World(1);
        List<String> log = new ArrayList<>();
        TestRunner r = new TestRunner(BtRunner.Mode.EVENT, 1);
        r.load(new Sequence(List.of(cond(w, 0, log), new Task("work", log, 3, Status.SUCCESS))));
        r.step(); // t=0 初回の評価
        r.setThrottle(4);
        r.step(); // t=1 で見回る（見回りの予定は評価のときに決まる）
        w.values[0] = true;
        r.step(); // t=2: 4 倍の間引き中は、次の見回り（t=4）まで気付かない
        r.step(); // t=3
        assertTrue(log.isEmpty(), log.toString());
        r.setThrottle(1); // 解除 → 次の tick にすべてのセンサーを読み直す
        r.step(); // t=4
        assertEquals("4 work start", log.get(0));
    }

    // ==========================================
    // タスクの結末
    // ==========================================

    @Test
    void everyTaskEndsExactlyOnceWithAReason() {
        for (long seed = 1; seed <= 200; seed++) {
            final long s = seed;
            World w = new World(4);
            TestRunner r = new TestRunner(BtRunner.Mode.EVENT, seed);
            TreeGen g = new TreeGen(seed, w, new ArrayList<>());
            r.load(g.node(0), g.node(2));
            Random inputs = new Random(seed);
            Set<Integer> ended = new HashSet<>();
            r.onTaskEnded(result -> {
                assertTrue(r.started.contains(result.id()), "種 " + s + ": 始まっていないタスクの結末 " + result);
                assertTrue(ended.add(result.id()), "種 " + s + ": 2 度目の結末 " + result);
                assertFalse(result.reason().isEmpty());
            });
            for (int t = 0; t < 200; t++) {
                for (int i = 0; i < 4; i++) if (inputs.nextInt(20) == 0) w.values[i] = !w.values[i];
                r.step();
            }
            r.halt();
            assertEquals(new HashSet<>(r.started), ended, "種 " + seed + ": 停止で全タスクが終わる");
        }
    }

    @Test
    void interruptionReasonsNameWhoInterrupted() {
        World w = new World(1);
        List<String> log = new ArrayList<>();
        TestRunner r = new TestRunner(BtRunner.Mode.EVENT, 1);
        r.load(new Parallel(Policy.ANY, List.of(
                new Priority(List.of(new Sequence(List.of(cond(w, 0, log), new Task("urgent", log, 2, Status.SUCCESS))),
                        new Task("chore", log, 100, Status.SUCCESS))),
                new Guard(new BtNode.Condition(ctx -> !Boolean.TRUE.equals(ctx.sense(Sensor.of("test:0b", 1, c -> w.values[0])))),
                        new Task("guarded", log, 100, Status.SUCCESS)))));
        r.step();
        w.values[0] = true;
        r.step();
        r.step();
        r.step();
        Map<String, String> reasons = new HashMap<>();
        for (TaskResult t : r.ended) reasons.put(t.label(), t.outcome() + "/" + t.reason());
        assertEquals("INTERRUPTED/" + BtNode.PREEMPTED, reasons.get("chore"));
        assertEquals("INTERRUPTED/" + BtNode.GUARD_FAILED, reasons.get("guarded"));
        assertEquals("SUCCESS/done", reasons.get("urgent"));
        r.load(new Parallel(Policy.ANY, List.of(new Task("quick", log, 2, Status.SUCCESS), new Task("slow", log, 100, Status.SUCCESS))));
        r.ended.clear();
        r.step();
        r.step();
        assertEquals(List.of("SUCCESS/done", "INTERRUPTED/" + BtNode.SIBLING_DONE),
                r.ended.stream().map(t -> t.outcome() + "/" + t.reason()).toList(), r.ended.toString());
    }

    @Test
    void haltDiscardsAResultFinishedBetweenEvaluations() {
        List<String> log = new ArrayList<>();
        TestRunner r = new TestRunner(BtRunner.Mode.EVENT, 1);
        Task t = new Task("job", log, 2, Status.SUCCESS);
        r.load(new Sequence(List.of(t)));
        r.step(); // 評価で開始
        assertTrue(t.progress(r), "評価の間に進めて終わる");
        assertTrue(t.hasPendingResult());
        r.halt();
        assertFalse(t.hasPendingResult(), "中断で古い完了を捨てる");
        assertEquals(1, r.ended.size(), "結末は完了の 1 回だけ（中断で 2 度目を出さない）");
    }

    // ==========================================
    // 確率
    // ==========================================

    @Test
    void chanceDrawsTheSameDistributionAsTryingEveryTick() {
        Random rnd = new Random(42);
        double p = 0.05;
        int n = 200_000;
        double sum = 0;
        for (int i = 0; i < n; i++) sum += BtConditions.Chance.draw(0, p, rnd.nextDouble());
        // 失敗の回数（幾何分布）の平均は (1-p)/p = 19
        assertEquals((1 - p) / p, sum / n, 0.3);
        assertEquals(5, BtConditions.Chance.draw(5, 1.0, 0.7));
        assertEquals(Integer.MAX_VALUE, BtConditions.Chance.draw(5, 0.0, 0.7));
    }

    @Test
    void chanceWakesTheTreeOnlyWhenItHits() {
        List<String> log = new ArrayList<>();
        TestRunner r = new TestRunner(BtRunner.Mode.EVENT, 3);
        r.load(new Sequence(List.of(new BtConditions.Chance(0.01), instant("act", log, true))));
        for (int t = 0; t < 2000; t++) r.step();
        int hits = log.size();
        assertTrue(hits > 5 && hits < 40, "当たりの回数 " + hits);
        // 当たり 1 回につき、当たりの評価と、依存先の無い葉の次 tick の評価の 2 回 + 初回
        assertTrue(r.evaluations() <= 2 * hits + 1, "評価 " + r.evaluations() + " 当たり " + hits);
    }

    // ==========================================
    // 技
    // ==========================================

    @Test
    void skillActivatesAfterWindupAndEndsAfterRecovery() {
        List<Integer> activated = new ArrayList<>();
        List<Integer> during = new ArrayList<>();
        SkillSpec spec = SkillSpec.builder().timing(7, 3, 4).describe("t", "t")
                .effect(new SkillSpec.Effect() {
                    @Override
                    public boolean activate(SkillSpec.Use use) {
                        return activated.add(0);
                    }

                    @Override
                    public void during(SkillSpec.Use use, int tick) {
                        during.add(tick);
                    }
                }).build();
        for (BtRunner.Mode mode : BtRunner.Mode.values()) {
            activated.clear();
            during.clear();
            TestRunner r = new TestRunner(mode, 1);
            r.now = 100;
            r.load(new BtActions.Skill("test:skill", spec, null));
            for (int t = 0; t < 20; t++) r.step();
            assertEquals(List.of(new BtRunner.SkillUse("test:skill", 107, 100)), r.skillUses().subList(0, 1), mode.name());
            assertEquals(List.of(1, 2, 3), during.subList(0, 3), mode.name());
            TaskResult first = r.ended.get(0);
            assertEquals(TaskResult.Outcome.SUCCESS, first.outcome(), mode.name());
        }
    }

    @Test
    void interruptingASkillDuringWindupPreventsActivationAndReleasesMovement() {
        World w = new World(1);
        List<String> log = new ArrayList<>();
        SkillSpec spec = SkillSpec.builder().timing(10, 0, 5).describe("t", "t").effect(use -> {
            log.add("activated");
            return true;
        }).build();
        TestRunner r = new TestRunner(BtRunner.Mode.EVENT, 1);
        BtActions.Skill skill = new BtActions.Skill("test:skill", spec, null);
        r.load(new Priority(List.of(new Sequence(List.of(cond(w, 0, log), new Task("dodge", log, 50, Status.SUCCESS))), skill)));
        for (int t = 0; t < 5; t++) r.step();
        assertFalse(r.release(BtNode.Resource.MOVE, new Task("other", log, 1, Status.SUCCESS)), "溜めの間は技が移動を持つ");
        w.values[0] = true;
        r.step();
        assertFalse(skill.isActive());
        for (int t = 0; t < 20; t++) r.step();
        assertFalse(log.contains("activated"), log.toString());
        assertTrue(r.skillUses().isEmpty());
        assertFalse(r.release(BtNode.Resource.MOVE, skill), "中断で移動を手放した");
        assertEquals(new TaskResult(1, "", TaskResult.Outcome.INTERRUPTED, BtNode.PREEMPTED), r.ended.get(0));
    }

    @Test
    void aSkillWithoutItsTargetFailsWithAReason() {
        SkillSpec spec = SkillSpec.builder().timing(5, 0, 5).target(3).describe("t", "t").effect(use -> true).build();
        TestRunner r = new TestRunner(BtRunner.Mode.EVENT, 1);
        BtNode skill = new BtActions.Skill("test:skill", spec, "enemy");
        Supplier<Status> once = () -> skill.tick(r);
        assertEquals(Status.FAILURE, once.get());
        assertTrue(r.ended.isEmpty(), "始めた tick に失敗した葉はタスクにならない");
    }
}
