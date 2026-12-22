package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 共有 AI の個体（PE-5。{@link AiAgent}・{@link AiRunner}）をワールドなしで確かめる。
 * <ul>
 *   <li>定義 1 件（命令列 1 組）を N 体が共有し、変数・イベント・条件・失敗は個体ごと</li>
 *   <li>条件は入力（イベント・行動・観測の値）が変わったときだけ計算し直す</li>
 *   <li>観測の値がまだなければ誤りにせず、値が届いた次の区間でやり直す</li>
 *   <li>予算超過・実行時の誤りはその個体だけを止める。全体の予算が尽きたら次の区間に回す</li>
 *   <li>保存と復元で変数・木・購読が戻る。定義が変わったら main からやり直す（コメントだけの違いなら続きから）</li>
 *   <li>並列に動かしても 1 スレッドと同じ結果</li>
 * </ul>
 */
class AiAgentTest {

    /** DESIGN_PLAN.md B §3.1 の例。 */
    static final String MAID = """
            public class Program : AiScript {
                public override Node Main(Mob mob) {
                    Entity? enemy = null;
                    var task = "idle";

                    mob.Sense("@monster", radius: 12, filter: "attackable", found: e => { enemy = e; }, lost: e => {
                            if (enemy == e) {
                                enemy = null;
                            }
                        });
                    mob.Command += name => { task = name; };

                    return Bt.Priority(
                        Bt.When(() => enemy != null, Bt.Timeout(300, Bt.Run(() => {
                            var target = enemy;
                            if (target == null) {
                                return mob.LookAround();
                            }
                            return mob.AttackMelee(target, speed: 1.2);
                        }))),
                        Bt.When(() => task == "harvest", Bt.Behavior("lunex:farming")),
                        Bt.Run(() => mob.LookAround())
                    );
                }
            }
            """;

    private static long versions = 1;

    static AiDefinition define(String id, String text) {
        AiLibrary.Compiled c = AiLibrary.get().compile(id, "test", text, versions++);
        assertTrue(c.ok(), () -> id + ": " + c.problem());
        return c.definition();
    }

    static AiAgent agent(AiDefinition def, int n) {
        return agent(def, n, null);
    }

    static AiAgent agent(AiDefinition def, int n, byte[] saved) {
        return new AiAgent(def, new EntityRef("Mob", "00000000-0000-0000-0000-" + String.format("%012d", n)), saved, Limits.DEFAULT);
    }

    static void pass(AiAgent... agents) {
        for (AiAgent a : agents) if (a.needsWork()) a.work(Limits.DEFAULT.instanceBudget());
    }

    // ==========================================
    // 共有と個体ごとの状態
    // ==========================================

    @Test
    void oneDefinitionIsSharedAndTheTreeIsBuiltOnce() {
        AiDefinition def = define("test:maid", MAID);
        List<AiAgent> agents = new ArrayList<>();
        for (int i = 0; i < 3; i++) agents.add(agent(def, i));
        pass(agents.toArray(AiAgent[]::new));
        for (AiAgent a : agents) {
            assertEquals(AiAgent.State.ACTIVE, a.state(), a.failure());
            assertSame(def.program(), a.instance().program(), "命令列は定義の 1 組を共有する");
            assertSame(def.natives(), a.instance().natives());
            AiTree t = a.takeTree();
            assertNotNull(t);
            assertNull(a.takeTree(), "木は 1 度だけ渡す");
            assertEquals("lunex:composite/priority", t.kind());
            assertEquals(3, t.children().size());
            AiTree guard = t.children().get(0);
            assertEquals("lunex:decorator/guard", guard.kind());
            assertEquals(AiTree.CHECK, guard.children().get(0).kind());
            assertEquals(0, guard.children().get(0).slot());
            AiTree timeout = guard.children().get(1);
            assertEquals("lunex:decorator/timeout", timeout.kind());
            assertEquals(300, ((Number) timeout.params().get("ticks")).intValue());
            assertEquals(AiTree.RUN, timeout.children().get(0).kind());
            assertEquals("lunex:composite/behavior", t.children().get(1).children().get(1).kind());
            assertEquals("lunex:farming", t.children().get(1).children().get(1).params().get("id"));
            assertEquals(1, t.children().get(2).slot());
            assertEquals(List.of(new AiAgent.Sense(0, "@monster", 12, "attackable")), a.takeNewSenses());
            assertTrue(a.subscribed().contains("Command"));
        }
        assertNotSame(agents.get(0).instance(), agents.get(1).instance(), "実行状態は個体ごと");
    }

    @Test
    void variablesEventsAndConditionsBelongToEachAgent() {
        AiDefinition def = define("test:maid", MAID);
        AiAgent a = agent(def, 1);
        AiAgent b = agent(def, 2);
        pass(a, b);
        pass(a, b);
        assertFalse(a.condition(0));
        assertEquals(bits(0, 1), a.takeChangedConditions(), "初めて計算した条件は変わったものとして渡す");
        EntityRef zombie = a.handle("11111111-0000-0000-0000-000000000000", "Entity");
        a.sensed(0, true, zombie);
        b.post("Command", "harvest");
        pass(a, b);
        assertTrue(a.condition(0), "敵を見つけた個体だけ");
        assertFalse(b.condition(0));
        assertFalse(a.condition(1));
        assertTrue(b.condition(1), "命令を受けた個体だけ");
        assertEquals(bits(0), a.takeChangedConditions());
        a.sensed(0, false, zombie);
        pass(a);
        assertFalse(a.condition(0), "見失ったら null に戻る");
    }

    @Test
    void conditionsAreRecomputedOnlyWhenInputsChange() {
        AiDefinition def = define("test:maid", MAID);
        AiAgent a = agent(def, 1);
        pass(a);
        pass(a);
        long passes = a.conditionPasses();
        assertFalse(a.needsWork(), "入力がなければ仕事はない");
        for (int i = 0; i < 10; i++) pass(a);
        assertEquals(passes, a.conditionPasses());
        a.post("not_subscribed", 1);
        assertFalse(a.needsWork(), "購読していないイベントは積まない");
        a.post("Command", "harvest");
        assertTrue(a.needsWork());
        pass(a);
        assertEquals(passes + 1, a.conditionPasses());
    }

    // ==========================================
    // 行動
    // ==========================================

    @Test
    void runRequestsProduceActsWithValuesNotMemoryKeys() {
        AiDefinition def = define("test:maid", MAID);
        AiAgent a = agent(def, 1);
        pass(a);
        long idle = a.requestRun(1);
        pass(a);
        List<AiAgent.ActResult> acts = a.takeActs();
        assertEquals(1, acts.size());
        assertEquals(idle, acts.get(0).requestId());
        assertEquals("lunex:action/look_around", acts.get(0).act().spec());

        EntityRef zombie = a.handle("22222222-0000-0000-0000-000000000000", "Entity");
        a.sensed(0, true, zombie);
        long attack = a.requestRun(0);
        long cancelled = a.requestRun(1);
        a.cancelRun(cancelled);
        pass(a);
        acts = a.takeActs();
        assertEquals(1, acts.size(), "取り消した要求は呼ばない");
        AiAgent.Act act = acts.get(0).act();
        assertEquals(attack, acts.get(0).requestId());
        assertEquals("lunex:action/attack_melee", act.spec());
        assertSame(zombie, act.target(), "記憶のキーではなく値（取っ手）を渡す");
        assertEquals(1.2, ((Number) act.params().get("speed")).doubleValue());
        assertFalse(act.params().containsKey("key"), "キーの引数は主スレッドが決める");
    }

    @Test
    void findBlockReturnsThePositionThroughTheFunction() {
        AiDefinition def = define("test:finder", """
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        Pos? log = null;
                        return Bt.Sequence(
                            Bt.Run(() => mob.FindBlock("minecraft:oak_log", p => { log = p; }, radius: 8)),
                            Bt.Check(() => log != null)
                        );
                    }
                }
                """);
        AiAgent a = agent(def, 1);
        pass(a);
        long req = a.requestRun(0);
        pass(a);
        AiAgent.Act act = a.takeActs().get(0).act();
        assertEquals("lunex:action/find_block", act.spec());
        assertEquals("store", act.store());
        assertEquals(8, ((Number) act.params().get("radius")).intValue());
        assertNotEquals(0, act.callback());
        assertFalse(a.condition(0));
        a.found(0, act.callback() + 99, 1, 2, 3);
        pass(a);
        assertFalse(a.condition(0), "古い行動の結果は捨てる");
        a.found(0, act.callback(), 1, 2, 3);
        pass(a);
        assertTrue(a.condition(0));
        assertTrue(req > 0);
    }

    // ==========================================
    // 観測
    // ==========================================

    @Test
    void observationsAreRequestedAndRetriedInsteadOfGuessed() {
        AiDefinition def = define("test:observe", """
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        return Bt.When(() => !mob.HealthBelow(50), Bt.Run(() => mob.LookAround()));
                    }
                }
                """);
        AiAgent a = agent(def, 1);
        pass(a);
        pass(a);
        assertFalse(a.condition(0), "値がない間は偽（推測で真にしない）");
        List<AiAgent.ObsRequest> req = a.takeObservationRequests();
        assertEquals(1, req.size());
        assertEquals("lunex:condition/health_below", req.get(0).spec());
        assertEquals(50.0, ((Number) req.get(0).params().get("percent")).doubleValue());
        assertEquals(AiAgent.State.ACTIVE, a.state(), "値がないのは誤りではない");
        assertTrue(a.needsWork(), "値が届くまで待つ");
        a.setObservation(req.get(0).key(), false);
        pass(a);
        assertTrue(a.condition(0));
        assertFalse(a.needsWork());
        a.setObservation(req.get(0).key(), false);
        assertFalse(a.needsWork(), "同じ値では計算し直さない");
        a.setObservation(req.get(0).key(), true);
        pass(a);
        assertFalse(a.condition(0));
        assertTrue(a.takeObservationRequests().isEmpty(), "同じ観測は 1 度だけ求める");
    }

    /**
     * 式のプロパティを読む条件（PC-6i）: 中の観測も、値が届くまでやり直す。フィールド・プロパティの値は個体ごとで、保存・復元される。
     */
    @Test
    void conditionsReadPropertiesAndMembersBelongToEachAgent() {
        AiDefinition def = define("test:members", """
                public class Program : AiScript {
                    int Hits { get; set; } = Limit() - 1;
                    static int Limit() => 3;
                    Mob? self;
                    bool Healthy => self != null && !self.HealthBelow(50);
                    bool Angry => this.Hits > Limit();

                    public override Node Main(Mob mob) {
                        self = mob;
                        mob.Command += name => { this.Hits++; };
                        return Bt.Priority(Bt.When(() => Healthy, Bt.Run(() => mob.LookAround())), Bt.When(() => Angry, Bt.Run(() => mob.LookAround())));
                    }
                }
                """);
        AiAgent a = agent(def, 1);
        AiAgent b = agent(def, 2);
        pass(a, b);
        pass(a, b);
        assertFalse(a.condition(0), "値がない間は偽");
        List<AiAgent.ObsRequest> req = a.takeObservationRequests();
        assertEquals(1, req.size());
        a.setObservation(req.get(0).key(), false);
        pass(a);
        assertTrue(a.condition(0));
        assertFalse(a.condition(1));
        for (int i = 0; i < 2; i++) {
            a.post("Command", "x");
            pass(a);
        }
        b.post("Command", "x");
        pass(b);
        assertTrue(a.condition(1), "2 + 2 > 3");
        AiAgent again = agent(def, 1, a.save());
        pass(again);
        pass(again);
        assertTrue(again.restored());
        assertTrue(again.condition(1), "プロパティの値が戻る");
        b.takeObservationRequests().forEach(r -> b.setObservation(r.key(), false));
        pass(b);
        assertFalse(b.condition(1), "もう 1 体は 2 + 1");
        for (AiAgent x : List.of(a, b, again)) assertEquals(AiAgent.State.ACTIVE, x.state(), x.failure());
    }

    /** フィールドの初期値の乱数も個体ごとの種で決まる（全部の個体が同じ値にならない。同じ個体なら同じ値）。 */
    @Test
    void randomFieldInitializersDifferBetweenAgents() {
        AiDefinition def = define("test:random_field", """
                public class Program : AiScript {
                    readonly int seed = Random.Shared.Next(1000000);
                    public override Node Main(Mob mob) => Bt.When(() => seed % 2 == 0, Bt.Run(() => mob.LookAround()));
                }
                """);
        List<Boolean> first = new ArrayList<>();
        List<Boolean> second = new ArrayList<>();
        for (List<Boolean> out : List.of(first, second)) {
            for (int n = 1; n <= 16; n++) {
                AiAgent a = agent(def, n);
                pass(a);
                pass(a);
                assertEquals(AiAgent.State.ACTIVE, a.state(), a.failure());
                out.add(a.condition(0));
            }
        }
        assertEquals(first, second);
        assertTrue(first.contains(true) && first.contains(false), first.toString());
    }

    /** 共有 AI のイベントも C# と同じく、登録したハンドラーをすべて呼び、-= で最後の 1 つを外す。全部外すと購読しない。 */
    @Test
    void aiEventsAreMulticastAndRemovedWithMinusEquals() {
        AiDefinition def = define("test:multicast", """
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        var total = 0;
                        void One(string name) { total += 1; }
                        void Ten(string name) { total += 10; }
                        mob.Command += One;
                        mob.Command += Ten;
                        mob.Command += One;
                        mob.Command -= One;
                        mob.Click += p => { };
                        mob.Click -= p => { };
                        return Bt.When(() => total == 11, Bt.Run(() => mob.LookAround()));
                    }
                }
                """);
        AiAgent a = agent(def, 1);
        pass(a);
        pass(a);
        assertTrue(a.subscribed().contains("Command"));
        assertTrue(a.subscribed().contains("Click"), "別の所に書いたラムダは外れない");
        assertFalse(a.condition(0));
        a.post("Command", "go");
        pass(a);
        assertTrue(a.condition(0), "One と Ten が 1 回ずつ（外した One は呼ばない）");

        AiDefinition none = define("test:unsubscribed", """
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        void Handle(string name) { }
                        mob.Command += Handle;
                        mob.Command -= Handle;
                        return Bt.Run(() => mob.LookAround());
                    }
                }
                """);
        AiAgent b = agent(none, 2);
        pass(b);
        pass(b);
        assertFalse(b.subscribed().contains("Command"), "全部外すと購読しない");
    }

    /** 外からの入力の回数（{@code Bt.Run} が失敗の後の待ちをやめる目安。PE-6）。行動の関数の呼び出しは数えない。 */
    @Test
    void inputsCountOutsideChangesButNotActFunctions() {
        AiDefinition def = define("test:inputs", """
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        var task = "a";
                        mob.Command += name => { task = name; };
                        return Bt.When(() => task == "a" && !mob.HealthBelow(50), Bt.Run(() => mob.LookAround()));
                    }
                }
                """);
        AiAgent a = agent(def, 1);
        pass(a);
        pass(a);
        List<AiAgent.ObsRequest> req = a.takeObservationRequests();
        assertEquals(1, req.size());
        long before = a.inputs();
        a.requestRun(0);
        pass(a);
        assertEquals(1, a.takeActs().size());
        assertEquals(before, a.inputs(), "行動の関数の呼び出しは数えない");
        a.post("Click", "x");
        assertEquals(before, a.inputs(), "購読していないイベントは積まず、数えない");
        a.post("Command", "b");
        assertEquals(before + 1, a.inputs(), "イベント");
        a.setObservation(req.get(0).key(), false);
        assertEquals(before + 2, a.inputs(), "観測の値の変化");
        a.setObservation(req.get(0).key(), false);
        assertEquals(before + 2, a.inputs(), "同じ観測の値は数えない");
        a.markDirty();
        assertEquals(before + 3, a.inputs(), "取っ手の写しの変化");
    }

    // ==========================================
    // 失敗と予算
    // ==========================================

    static final String FRAGILE = """
            public class Program : AiScript {
                public override Node Main(Mob mob) {
                    var mode = "idle";
                    mob.Command += name => {
                        if (name == "loop") {
                            var i = 0;
                            while (true) {
                                i++;
                            }
                        }
                        if (name == "crash") {
                            int[] xs = [];
                            mode = $"{xs[3]}";
                        }
                        mode = name;
                    };
                    return Bt.When(() => mode == "go", Bt.Run(() => mob.LookAround()));
                }
            }
            """;

    @Test
    void budgetOverflowAndErrorsStopOnlyThatAgent() {
        AiDefinition def = define("test:fragile", FRAGILE);
        AiAgent looping = agent(def, 1);
        AiAgent crashing = agent(def, 2);
        AiAgent healthy = agent(def, 3);
        pass(looping, crashing, healthy);
        looping.post("Command", "loop");
        crashing.post("Command", "crash");
        healthy.post("Command", "go");
        pass(looping, crashing, healthy);
        assertEquals(AiAgent.State.FAILED, looping.state());
        assertTrue(looping.failure().contains("sync_budget") || looping.failure().contains(RuntimeCode.SYNC_BUDGET.id()), looping.failure());
        assertEquals(AiAgent.State.FAILED, crashing.state());
        assertTrue(crashing.failure().contains(RuntimeCode.INDEX_OUT_OF_RANGE.id()), crashing.failure());
        assertTrue(crashing.failure().contains(":"), "位置付き: " + crashing.failure());
        assertEquals(AiAgent.State.ACTIVE, healthy.state(), "同じ定義のほかの個体は動き続ける");
        assertTrue(healthy.condition(0));
        assertTrue(looping.instance().isStopped(), "止めた個体の実行状態は解放する");
        assertFalse(looping.needsWork());
        looping.post("Command", "go");
        assertFalse(looping.needsWork(), "止めた個体はイベントを受けない");
    }

    @Test
    void theGlobalBudgetDefersAgentsToTheNextPass() {
        AiDefinition def = define("test:heavy", """
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        var total = 0;
                        for (int i = 0; i < 100; i++) {
                            total += i;
                        }
                        return Bt.Check(() => total > 0);
                    }
                }
                """);
        AiAgent probe = agent(def, 99);
        long u = probe.work(Long.MAX_VALUE);
        assertTrue(u > 100, "初期化の命令数: " + u);
        // 1 体の上限 I = u + 10。全体 T は 2 体ぶん確保できて 3 体目は確保できない量
        Limits tight = Limits.DEFAULT.withInstanceBudget(u + 10).withTickBudget(2 * u + 10 + u / 2);
        List<AiAgent> agents = new ArrayList<>();
        for (int i = 0; i < 5; i++) agents.add(agent(def, i));
        try (AiRunner runner = new AiRunner(1)) {
            AiRunner.Result r = runner.run(agents, tight);
            assertEquals(2, r.ran());
            assertEquals(List.of(agents.get(2), agents.get(3), agents.get(4)), r.deferred(), "受付順に回す");
            assertEquals(AiAgent.State.NEW, agents.get(2).state(), "回した個体は動かしていない");
            AiRunner.Result r2 = runner.run(r.deferred(), tight);
            assertEquals(2, r2.ran());
            AiRunner.Result r3 = runner.run(r2.deferred(), tight);
            assertEquals(1, r3.ran());
            assertTrue(r3.deferred().isEmpty());
        }
        for (AiAgent a : agents) assertEquals(AiAgent.State.ACTIVE, a.state());
    }

    // ==========================================
    // 保存と復元
    // ==========================================

    @Test
    void saveAndRestoreKeepVariablesTreeAndSubscriptions() {
        AiDefinition def = define("test:maid", MAID);
        AiAgent a = agent(def, 1);
        pass(a);
        a.post("Command", "harvest");
        pass(a);
        assertTrue(a.condition(1));
        byte[] saved = a.save();
        a.stop();
        assertTrue(a.instance().isStopped());

        AiAgent b = agent(def, 1, saved);
        pass(b);
        assertTrue(b.restored(), b.restoreNote());
        assertEquals(AiAgent.State.ACTIVE, b.state());
        AiTree t = b.takeTree();
        assertNotNull(t);
        assertEquals(3, t.children().size());
        assertEquals(1, b.takeNewSenses().size(), "mob.sense の登録も戻る（main はやり直さない）");
        assertTrue(b.subscribed().contains("Command"));
        assertFalse(b.condition(1), "復元の直後は条件を計算していない");
        pass(b);
        assertTrue(b.condition(1), "変数 task が戻る");
        b.post("Command", "idle");
        pass(b);
        assertFalse(b.condition(1), "購読も戻る");
    }

    @Test
    void aChangedDefinitionStartsOverButCommentsDoNot() {
        AiDefinition v1 = define("test:maid", MAID);
        AiAgent a = agent(v1, 1);
        pass(a);
        a.post("Command", "harvest");
        pass(a);
        byte[] saved = a.save();

        AiDefinition commented = define("test:maid", "// 説明を足しただけ\n" + MAID);
        assertEquals(v1.programId(), commented.programId());
        AiAgent b = agent(commented, 1, saved);
        pass(b);
        pass(b);
        assertTrue(b.restored());
        assertTrue(b.condition(1), "続きから");

        AiDefinition v2 = define("test:maid", MAID.replace("\"idle\"", "\"rest\""));
        assertNotEquals(v1.programId(), v2.programId());
        AiAgent c = agent(v2, 1, saved);
        pass(c);
        pass(c);
        assertFalse(c.restored());
        assertTrue(c.restoreNote().startsWith("PROGRAM_CHANGED"), c.restoreNote());
        assertEquals(AiAgent.State.ACTIVE, c.state(), "main からやり直す");
        assertFalse(c.condition(1), "変数は初期値");
    }

    // ==========================================
    // 位置と名前（PH-2）
    // ==========================================

    private static final String GUEST = """
            public class Program : AiScript {
                Player? guest;
                int calls;
                public override Node Main(Mob mob) {
                    Console.WriteLine(mob.Position?.X ?? -1);
                    mob.Click += p => { guest = p; };
                    mob.Command += name => {
                        calls++;
                        Console.WriteLine($"{name} {guest?.Name} {guest?.Health} {guest?.Position}");
                    };
                    return Bt.Priority(
                        Bt.When(() => guest != null && guest.Position is Pos p && p.X > 10, Bt.Run(() => {
                            var at = guest?.Position;
                            return at != null ? mob.MoveTo(at) : mob.LookAround();
                        })),
                        Bt.When(() => guest?.Position == null, Bt.Run(() => mob.LookAround())));
                }
            }
            """;

    private static EntityRef guest(AiAgent a) {
        EntityRef r = a.handle("66666666-0000-0000-0000-000000000000", "Player");
        r.name("Alex");
        r.moveTo(1, 64, 2);
        r.update(null, "minecraft:player", 20, true);
        return r;
    }

    /** 主スレッドの 1 tick（取っ手の写しを更新する代わりに {@code refresh} を呼ぶ）。 */
    private static void tick(AiAgent a, long now, java.util.function.Consumer<EntityRef> refresh) {
        a.setNow(now);
        a.liveHandles().stream().filter(r -> r != a.self()).forEach(refresh);
        if (!a.needsWork()) return;
        a.dormantHandles().forEach(refresh);
        a.work(Limits.DEFAULT.instanceBudget());
    }

    private static boolean tracked(AiAgent a, EntityRef r) {
        return a.liveHandles().contains(r);
    }

    @Test
    void positionsAreReadFromTheCopyAndMovementAloneDoesNotWakeTheAgent() {
        AiAgent a = agent(define("test:guest", GUEST), 1);
        pass(a);
        pass(a);
        assertEquals(AiAgent.State.ACTIVE, a.state(), a.failure());
        assertTrue(a.condition(1), "相手がいない");
        EntityRef g = guest(a);
        a.post("Click", g);
        pass(a);
        assertFalse(a.condition(0));
        assertFalse(a.condition(1));
        long passes = a.conditionPasses();
        long inputs = a.inputs();
        g.moveTo(12, 64, 2);
        assertFalse(g.update(null, "minecraft:player", 20, true), "位置だけの変化は知らせない");
        assertFalse(a.needsWork());
        assertEquals(inputs, a.inputs());
        assertEquals(passes, a.conditionPasses());
        a.post("Command", "here");
        pass(a);
        assertTrue(a.condition(0), "ほかの入力で計算し直すときは、今の位置を読む");
        long run = a.requestRun(0);
        pass(a);
        AiAgent.ActResult act = a.takeActs().get(0);
        assertEquals(run, act.requestId());
        assertArrayEquals(new int[]{12, 64, 2}, AiValues.posOf(act.act().target()), act.act().toString());
        // いなくなったら null。最後の位置は返さず、条件も計算し直す
        assertTrue(g.update(null, "minecraft:player", 20, false));
        a.markDirty();
        pass(a);
        assertFalse(a.condition(0));
        assertTrue(a.condition(1));
        assertEquals("Alex", g.name(), "名前は、いなくなっても残る");
    }

    /** 条件が読んでいる取っ手は、値が 200 tick 以上変わらなくても写しの更新から外さない（外すと、その後の変化で条件が起きない）。 */
    @Test
    void handlesReadByConditionsStayTracked() {
        AiAgent a = agent(define("test:guest", GUEST), 1);
        pass(a);
        pass(a);
        EntityRef g = guest(a);
        a.post("Click", g);
        for (int t = 1; t <= AiAgent.HANDLE_TTL * 3; t++) tick(a, t, r -> { });
        assertTrue(tracked(a, g));
        assertFalse(a.condition(1));
        tick(a, AiAgent.HANDLE_TTL * 3 + 1, r -> {
            if (r.update(null, "minecraft:player", 0, false)) a.markDirty();
        });
        assertTrue(a.condition(1), "いなくなったことに気付く");
    }

    /** 更新から外した取っ手も、スクリプトが読む tick の前に更新する。古い位置・体力は読ませない。 */
    @Test
    void unusedHandlesAreRefreshedBeforeTheScriptRunsAgain() {
        AiAgent a = agent(define("test:keep", """
                public class Program : AiScript {
                    Entity? seen;
                    bool near;
                    public override Node Main(Mob mob) {
                        mob.Click += p => { seen = p; };
                        mob.Command += name => { near = seen?.Position is Pos p && p.X == 50 && seen?.Health == 7; };
                        return Bt.When(() => near, Bt.Run(() => mob.LookAround()));
                    }
                }
                """), 1);
        pass(a);
        pass(a);
        EntityRef g = guest(a);
        a.post("Click", g);
        pass(a);
        int[] refreshed = {0};
        for (int t = 1; t <= AiAgent.HANDLE_TTL * 2; t++) {
            tick(a, t, r -> refreshed[0]++);
        }
        assertFalse(tracked(a, g), "使わない取っ手は毎 tick 写さない");
        assertTrue(refreshed[0] <= AiAgent.HANDLE_TTL + 1, "" + refreshed[0]);
        assertEquals(List.of(g), a.dormantHandles());
        a.post("Command", "look");
        tick(a, AiAgent.HANDLE_TTL * 2 + 1, r -> {
            r.moveTo(50, 64, 0);
            r.update(null, "minecraft:player", 7, true);
        });
        assertTrue(a.condition(0), "動かす前に写した値を読む");
        assertTrue(tracked(a, g), "読んだので、また毎 tick 写す");
        assertEquals(List.of(), a.dormantHandles());
        // 外れている間に同じ相手がまた来ても、別の取っ手を作らない（片方だけが古いままにならない）
        for (int t = 1; t <= AiAgent.HANDLE_TTL * 2; t++) tick(a, AiAgent.HANDLE_TTL * 3L + t, r -> { });
        assertFalse(tracked(a, g));
        assertSame(g, a.handle(g.hostId(), "Player"));
        assertEquals(List.of(), a.dormantHandles());
    }

    /** 保存するのは型と UUID だけ。復元の直後は「いない」で、写しが届いてから位置を返す。 */
    @Test
    void restoredHandlesHaveNoPositionUntilTheyAreFound() {
        AiDefinition def = define("test:guest", GUEST);
        AiAgent a = agent(def, 1);
        pass(a);
        a.post("Click", guest(a));
        pass(a);
        AiAgent b = agent(def, 1, a.save());
        pass(b);
        pass(b);
        assertTrue(b.restored(), b.restoreNote());
        assertTrue(b.condition(1), "見つけ直すまでは null");
        EntityRef g = b.handle("66666666-0000-0000-0000-000000000000", "Player");
        assertFalse(g.present());
        assertFalse(g.nameChecked());
        g.moveTo(30, 64, 0);
        if (g.update(null, "minecraft:player", 20, true)) b.markDirty();
        pass(b);
        assertTrue(b.condition(0));
    }

    // ==========================================
    // 並列
    // ==========================================

    /** 並列に動かしても、位置と名前は 1 スレッドと同じ。 */
    @Test
    void positionsReadInParallelMatchOneThread() {
        AiDefinition def = define("test:guest", GUEST);
        assertEquals(walk(def, 1), walk(def, 4));
    }

    private static List<String> walk(AiDefinition def, int threads) {
        List<AiAgent> agents = new ArrayList<>();
        for (int i = 0; i < 200; i++) agents.add(agent(def, i));
        List<String> log = new ArrayList<>();
        Random rnd = new Random(20261222);
        try (AiRunner runner = new AiRunner(threads)) {
            for (int step = 0; step < 30; step++) {
                for (AiAgent a : agents) {
                    EntityRef g = guest(a);
                    g.moveTo(rnd.nextInt(20), 64, step);
                    if (g.update(null, "minecraft:player", 20, rnd.nextInt(5) > 0)) a.markDirty();
                    if (step == 2) a.post("Click", g);
                    if (rnd.nextInt(3) == 0) a.post("Command", "x");
                    if (rnd.nextInt(3) == 0) a.requestRun(0);
                }
                AiRunner.Result res = runner.run(agents.stream().filter(AiAgent::needsWork).toList(), Limits.DEFAULT.withTickBudget(Long.MAX_VALUE / 4));
                assertTrue(res.deferred().isEmpty());
                for (AiAgent a : agents) {
                    assertEquals(AiAgent.State.ACTIVE, a.state(), a.failure());
                    StringBuilder sb = new StringBuilder().append(a.condition(0)).append(a.condition(1));
                    for (AiAgent.ActResult r : a.takeActs()) sb.append(r.act().spec()).append(java.util.Arrays.toString(AiValues.posOf(r.act().target())));
                    log.add(sb.toString());
                }
            }
        }
        assertTrue(log.stream().anyMatch(l -> l.contains("[")), "位置を使った行動がある");
        return log;
    }

    @Test
    void parallelPassesGiveTheSameResultsAsOneThread() {
        AiDefinition def = define("test:maid", MAID);
        int n = 200;
        List<String> sequential = simulate(def, n, 1);
        List<String> parallel = simulate(def, n, 4);
        assertEquals(sequential, parallel);
    }

    private static List<String> simulate(AiDefinition def, int n, int threads) {
        List<AiAgent> agents = new ArrayList<>();
        for (int i = 0; i < n; i++) agents.add(agent(def, i));
        Random rnd = new Random(20261219);
        String[] commands = {"harvest", "idle", "rest"};
        List<String> log = new ArrayList<>();
        try (AiRunner runner = new AiRunner(threads)) {
            for (int step = 0; step < 30; step++) {
                for (AiAgent a : agents) {
                    int r = rnd.nextInt(10);
                    if (r == 0) a.post("Command", commands[rnd.nextInt(commands.length)]);
                    else if (r == 1) a.sensed(0, true, a.handle("33333333-0000-0000-0000-00000000000" + rnd.nextInt(5), "Entity"));
                    else if (r == 2) a.requestRun(rnd.nextInt(2));
                }
                List<AiAgent> busy = agents.stream().filter(AiAgent::needsWork).toList();
                AiRunner.Result res = runner.run(busy, Limits.DEFAULT.withTickBudget(Long.MAX_VALUE / 4));
                assertTrue(res.deferred().isEmpty());
                for (int i = 0; i < n; i++) {
                    AiAgent a = agents.get(i);
                    StringBuilder sb = new StringBuilder().append(i).append(':').append(a.condition(0)).append(a.condition(1));
                    for (AiAgent.ActResult act : a.takeActs()) sb.append(' ').append(act.requestId()).append(act.act().spec()).append(act.act().target());
                    log.add(sb.toString());
                }
            }
        }
        return log;
    }

    private static BitSet bits(int... i) {
        BitSet b = new BitSet();
        for (int x : i) b.set(x);
        return b;
    }
}
