package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.script.ai.AiAgent;
import com.nishiyu.lunex.script.ai.AiDefinition;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import com.nishiyu.lunex.script.ai.AiScheduler;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

import static com.nishiyu.lunex.gametest.BioMobBehaviorGameTests.spawn;

/**
 * Lunex Script の共有 AI（COMPILATION_SPEC §10.5 PE-5）をワールドで確かめる。
 * <ul>
 *   <li>データパックの定義 1 件を N 体が共有し（命令列は 1 組）、AI 段がビヘイビアの段より先に動く</li>
 *   <li>{@code mob.sense} で敵に気付いて攻撃する。命令は送った個体だけを切り替える</li>
 *   <li>読み込みに失敗した・ない定義、予算超過の個体はビヘイビアの木だけで動く（ほかの個体は動き続ける）</li>
 *   <li>定義を差し替えると世代交代し、保存と読み込みで変数が戻る。除去で区間から外れる</li>
 * </ul>
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class SharedAiGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final String GUARD = "lunex_gametest:guard";
    private static final String RETRY = "lunex_gametest:retry";

    private static CustomBioMobEntity mob(GameTestHelper helper, BlockPos rel, String ai) {
        CustomBioMobEntity mob = spawn(helper, rel, List.of(), List.of("wander"), 0);
        mob.ai.assign(ai);
        return mob;
    }

    private static boolean inPath(CustomBioMobEntity mob, String label) {
        return mob.brain.runningPath().contains(label);
    }

    private static Husk dummy(GameTestHelper helper, BlockPos rel) {
        Husk husk = helper.spawn(EntityType.HUSK, new Vec3(rel.getX() + 0.5, rel.getY(), rel.getZ() + 0.5));
        husk.setNoAi(true);
        husk.setPersistenceRequired();
        husk.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(200);
        husk.setHealth(200);
        return husk;
    }

    // ==========================================
    // 共有と AI 段
    // ==========================================

    /**
     * {@code bt.run} の行動がすぐに失敗し、再試行の時刻を予約しなかったら、次の tick以降にまた関数を呼ぶ（PE-6）。
     * 失敗の後の待ちを「予約がなければ永久」にしていた不具合（NPC の見本で {@code wander} が失敗すると自由の枝が止まった）の回帰試験。
     */
    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void aFailedActWithoutARetryTimeIsTriedAgain(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, new BlockPos(3, 2, 3), RETRY);
        int[] attempts = {0};
        boolean[] inDig = {false};
        helper.onEachTick(() -> {
            // 掘る行動は始めた次の tick に失敗するので、実行中の葉で数える（実行中の枝の表示は見回しのまま変わらないことがある）
            boolean now = "dig".equals(mob.brain.activeLeaf());
            if (now && !inDig[0]) attempts[0]++;
            inDig[0] = now;
        });
        helper.runAfterDelay(120, () -> {
            helper.assertTrue(mob.ai.isRunning(), mob.ai.describe());
            // 失敗は毎回すぐ（予約なし）なので、BT の木と同じく何度も試す。永久に待つ不具合なら 1 回
            helper.assertTrue(attempts[0] >= 10, "掘る枝を始めた回数 " + attempts[0] + ": " + mob.brain.runningPath());
            helper.succeed();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void oneDatapackDefinitionIsSharedByManyMobs(GameTestHelper helper) {
        AiDefinition def = AiDefinitions.get(GUARD);
        helper.assertTrue(def != null, "データパックの定義を読む: " + AiDefinitions.problems());
        List<CustomBioMobEntity> mobs = List.of(
                mob(helper, new BlockPos(1, 2, 1), GUARD),
                mob(helper, new BlockPos(3, 2, 1), GUARD),
                mob(helper, new BlockPos(5, 2, 1), GUARD));
        helper.succeedWhen(() -> {
            for (CustomBioMobEntity m : mobs) {
                AiAgent a = m.ai.agent();
                helper.assertTrue(a != null && a.state() == AiAgent.State.ACTIVE, "AI が動く: " + m.ai.describe());
                helper.assertTrue(a.instance().program() == def.program(), "命令列は 1 組");
                helper.assertTrue(m.brain.hasAiTree(), "AI 段");
                helper.assertTrue(m.brain.runningPath().startsWith("root > AI"), "AI 段がビヘイビアより先: " + m.brain.runningPath());
                helper.assertTrue(inPath(m, "look"), "見回しの枝: " + m.brain.runningPath());
            }
            helper.assertTrue(mobs.get(0).ai.agent().instance() != mobs.get(1).ai.agent().instance(), "実行状態は個体ごと");
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 120)
    public static void senseFindsAnEnemyAndCommandsSwitchOnlyThatMob(GameTestHelper helper) {
        CustomBioMobEntity fighter = mob(helper, new BlockPos(1, 2, 3), GUARD);
        CustomBioMobEntity a = mob(helper, new BlockPos(1, 2, 1), GUARD);
        CustomBioMobEntity b = mob(helper, new BlockPos(5, 2, 1), GUARD);
        boolean[] commanded = {false};
        boolean[] switched = {false};
        helper.onEachTick(() -> {
            if (!commanded[0] && a.ai.isRunning()) {
                a.ai.command("stay");
                commanded[0] = true;
            } else if (commanded[0] && !switched[0] && inPath(a, "stay")) {
                // 敵を置く前に: 命令を受けた個体だけが切り替わっている
                helper.assertTrue(inPath(b, "look"), "命令を受けていない個体はそのまま: " + b.brain.runningPath());
                helper.assertTrue(inPath(fighter, "look"), "命令は送った個体だけ: " + fighter.brain.runningPath());
                switched[0] = true;
                dummy(helper, new BlockPos(4, 2, 3));
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(switched[0], "命令で切り替わる前: " + a.brain.runningPath());
            helper.assertTrue("attack_melee".equals(fighter.brain.activeLeaf()) && inPath(fighter, "fight"),
                    "敵に気付いて攻撃: " + fighter.brain.runningPath());
            helper.assertTrue("attack_melee".equals(a.brain.activeLeaf()), "戦闘の枝は命令より優先: " + a.brain.runningPath());
        });
    }

    // ==========================================
    // 位置と名前（PH-2）
    // ==========================================

    private static final String GREETER = """
            public class Program : AiScript {
                Player? guest;
                string state = "";
                public override Node Main(Mob mob) {
                    var home = mob.Position;
                    mob.Click += p => { guest = p; state = p.Name; };
                    return Bt.Priority(
                        Bt.Named("lost", Bt.When(() => guest != null && guest.Position == null && guest.Name == state, Bt.Run(() => mob.Wait(ticks: 0)))),
                        Bt.Named("met", Bt.When(() => guest?.Position is Pos p && p.Y == home?.Y, Bt.Run(() => mob.Wait(ticks: 0)))),
                        Bt.Named("alone", Bt.When(() => home != null, Bt.Run(() => mob.Wait(ticks: 0)))));
                }
            }
            """;

    /** 共有 AI でも同じ名前で読める。相手が別のディメンションへ移ると、位置は null になり条件が起きる（200 tick 変化がなかった後でも）。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    @SuppressWarnings("removal")
    public static void sharedAiSeesPositionsAndNoticesADimensionChange(GameTestHelper helper) {
        String id = "test:greeter_" + System.nanoTime();
        AiDefinitions.putForTest(id, GREETER);
        helper.assertTrue(AiDefinitions.get(id) != null, "定義: " + AiDefinitions.problem(id));
        CustomBioMobEntity m = mob(helper, new BlockPos(3, 2, 3), id);
        net.minecraft.server.level.ServerPlayer player = helper.makeMockServerPlayerInLevel();
        net.minecraft.server.level.ServerLevel nether = helper.getLevel().getServer().getLevel(net.minecraft.world.level.Level.NETHER);
        BlockPos at = helper.absolutePos(new BlockPos(1, 2, 1));
        long[] met = {-1};
        int[] phase = {0};
        helper.succeedWhen(() -> {
            helper.assertTrue(m.ai.isRunning(), m.ai.describe());
            if (phase[0] == 0) {
                helper.assertTrue(inPath(m, "alone"), "自分の位置が読める: " + m.brain.runningPath());
                player.setPos(at.getX() + 0.5, m.getBlockY(), at.getZ() + 0.5);
                m.ai.fire("Click", player);
                phase[0] = 1;
            }
            if (phase[0] == 1) {
                helper.assertTrue(inPath(m, "met"), "相手の位置が読める: " + m.brain.runningPath());
                if (met[0] < 0) met[0] = helper.getTick();
                helper.assertTrue(helper.getTick() > met[0] + 220, "写しの更新が外れる長さだけ待つ");
                player.teleportTo(nether, 0.5, 100, 0.5, 0, 0);
                phase[0] = 2;
            }
            helper.assertTrue(inPath(m, "lost"), "位置が null になり、名前は残る: " + m.brain.runningPath());
            helper.getLevel().getServer().getPlayerList().remove(player);
            AiDefinitions.putForTest(id, null);
        });
    }

    /** 長く読まれず毎 tick の写しから外れた取っ手も、次に読むときは今の位置（古い位置を返さない）。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void anUnusedHandleGivesItsCurrentPositionWhenReadAgain(GameTestHelper helper) {
        String id = "test:keeper_" + System.nanoTime();
        AiDefinitions.putForTest(id, """
                public class Program : AiScript {
                    Entity? seen;
                    string state = "wait";
                    int first;
                    public override Node Main(Mob mob) {
                        mob.Hurt += (amount, source, attacker) => { seen = attacker; first = seen?.Position?.X ?? 0; };
                        mob.Command += name => { state = seen?.Position is Pos p ? (p.X == first + 2 ? "moved" : "stale") : "none"; };
                        return Bt.Priority(
                            Bt.Named("moved", Bt.When(() => state == "moved", Bt.Run(() => mob.Wait(ticks: 0)))),
                            Bt.Named("stale", Bt.When(() => state == "stale", Bt.Run(() => mob.Wait(ticks: 0)))),
                            Bt.Named("waiting", Bt.Run(() => mob.Wait(ticks: 0))));
                    }
                }
                """);
        helper.assertTrue(AiDefinitions.get(id) != null, "定義: " + AiDefinitions.problem(id));
        CustomBioMobEntity m = mob(helper, new BlockPos(5, 2, 5), id);
        Husk husk = dummy(helper, new BlockPos(1, 2, 1));
        long[] at = {-1};
        boolean[] asked = {false};
        helper.succeedWhen(() -> {
            helper.assertTrue(m.ai.isRunning() && !inPath(m, "stale"), "古い位置を読まない: " + m.brain.runningPath());
            if (at[0] < 0) {
                m.ai.fire("Hurt", 1.0, "test", husk);
                at[0] = helper.getTick();
            }
            helper.assertTrue(helper.getTick() > at[0] + 230, "外れるまで待つ");
            if (!asked[0]) {
                helper.assertTrue(m.ai.agent().dormantHandles().size() == 1, "毎 tick の写しから外れた");
                husk.setPos(husk.getX() + 2, husk.getY(), husk.getZ());
                m.ai.command("look");
                asked[0] = true;
            }
            helper.assertTrue(inPath(m, "moved"), "今の位置: " + m.brain.runningPath());
            AiDefinitions.putForTest(id, null);
        });
    }

    // ==========================================
    // 失敗
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void aBrokenDefinitionFallsBackToBehaviors(GameTestHelper helper) {
        String id = "test:broken_" + helper.getTick() + "_" + System.nanoTime();
        AiDefinitions.putForTest(id, "public class Program : AiScript { public override Node Main(Mob mob) { return Bt.Priority(; } }");
        helper.assertTrue(AiDefinitions.get(id) == null, "誤りのある定義は使えない");
        helper.assertTrue(AiDefinitions.problem(id) != null, "誤りを記録する");
        CustomBioMobEntity broken = mob(helper, new BlockPos(1, 2, 1), id);
        CustomBioMobEntity missing = mob(helper, new BlockPos(5, 2, 1), "test:does_not_exist");
        helper.runAfterDelay(20, () -> {
            for (CustomBioMobEntity m : List.of(broken, missing)) {
                helper.assertFalse(m.brain.hasAiTree(), "AI 段なし: " + m.ai.describe());
                helper.assertFalse(inPath(m, "AI"), "ビヘイビアの木だけ: " + m.brain.runningPath());
                helper.assertTrue(m.ai.agent() == null, "個体を作らない");
            }
            AiDefinitions.putForTest(id, null);
            helper.succeed();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void budgetOverflowStopsOnlyThatMob(GameTestHelper helper) {
        String id = "test:fragile_" + System.nanoTime();
        AiDefinitions.putForTest(id, """
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        var go = true;
                        mob.Command += name => {
                            while (name == "loop") {
                                go = false;
                            }
                        };
                        return Bt.Named("idle", Bt.When(() => go, Bt.Run(() => mob.Wait(ticks: 0))));
                    }
                }
                """);
        CustomBioMobEntity bad = mob(helper, new BlockPos(1, 2, 1), id);
        CustomBioMobEntity good = mob(helper, new BlockPos(5, 2, 1), id);
        boolean[] sent = {false};
        helper.onEachTick(() -> {
            if (!sent[0] && bad.ai.isRunning() && good.ai.isRunning()) {
                bad.ai.command("loop");
                sent[0] = true;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(sent[0], "命令を送る前");
            AiAgent a = bad.ai.agent();
            helper.assertTrue(a != null && a.state() == AiAgent.State.FAILED, "予算超過で止める: " + bad.ai.describe());
            helper.assertTrue(a.failure().contains("sync_budget"), "理由: " + a.failure());
            helper.assertFalse(bad.brain.hasAiTree(), "AI 段を外す");
            helper.assertTrue(good.ai.isRunning() && inPath(good, "idle"), "同じ定義のほかの個体は動き続ける: " + good.ai.describe());
            AiDefinitions.putForTest(id, null);
        });
    }

    // ==========================================
    // 世代交代・保存・除去
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 120)
    public static void replacingTheDefinitionRestartsItsMobs(GameTestHelper helper) {
        String id = "test:swap_" + System.nanoTime();
        String v1 = "public class Program : AiScript { public override Node Main(Mob mob) { return Bt.Named(\"first\", Bt.Run(() => mob.Wait(ticks: 0))); } }";
        String v2 = "public class Program : AiScript { public override Node Main(Mob mob) { return Bt.Named(\"second\", Bt.Run(() => mob.Wait(ticks: 0))); } }";
        AiDefinitions.putForTest(id, v1);
        CustomBioMobEntity m = mob(helper, new BlockPos(3, 2, 3), id);
        int[] phase = {0};
        helper.onEachTick(() -> {
            if (phase[0] == 0 && inPath(m, "first")) {
                long before = AiDefinitions.get(id).version();
                AiDefinitions.putForTest(id, "// コメントだけ\n" + v1);
                helper.assertTrue(AiDefinitions.get(id).version() != before, "内容が違えば版を変える");
                AiDefinitions.putForTest(id, v2);
                phase[0] = 1;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(phase[0] == 1, "差し替え前");
            helper.assertTrue(inPath(m, "second"), "新しい版の木: " + m.brain.runningPath());
            helper.assertTrue(m.ai.starts() >= 2, "実行状態を作り直す: " + m.ai.starts());
            helper.assertTrue(m.ai.agent().definition().version() == AiDefinitions.get(id).version(), "今の版");
            AiDefinitions.putForTest(id, null);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 160)
    public static void saveAndLoadKeepTheVariables(GameTestHelper helper) {
        CustomBioMobEntity m = mob(helper, new BlockPos(3, 2, 3), GUARD);
        CustomBioMobEntity[] copy = {null};
        boolean[] sent = {false};
        helper.onEachTick(() -> {
            if (!sent[0] && m.ai.isRunning()) {
                m.ai.command("stay");
                sent[0] = true;
            } else if (copy[0] == null && sent[0] && inPath(m, "stay")) {
                CompoundTag tag = m.saveWithoutId(new CompoundTag());
                helper.assertTrue(tag.getCompound("LunexAi").contains("State"), "実行状態を保存する");
                copy[0] = BioMobBehaviorGameTests.reload(helper, m);
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(copy[0] != null, "読み込み直す前");
            CustomBioMobEntity c = copy[0];
            helper.assertTrue(GUARD.equals(c.ai.id()), "ID が戻る");
            helper.assertTrue(c.ai.agent() != null && c.ai.agent().restored(), "続きから: " + c.ai.describe());
            helper.assertTrue(inPath(c, "stay"), "変数 task が戻る: " + c.brain.runningPath());
            helper.assertTrue(m.ai.agent() == null, "除去した元の個体は実行状態を手放す");
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 80)
    public static void removedMobsLeaveTheScheduler(GameTestHelper helper) {
        CustomBioMobEntity m = mob(helper, new BlockPos(3, 2, 3), GUARD);
        int[] before = {-1};
        AiAgent[] agent = {null};
        helper.onEachTick(() -> {
            if (before[0] < 0 && m.ai.isRunning()) {
                before[0] = AiScheduler.activeCount();
                agent[0] = m.ai.agent();
                m.discard();
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(agent[0] != null, "動き始める前");
            helper.assertTrue(agent[0].state() == AiAgent.State.STOPPED, "除去で止める: " + agent[0].state());
            helper.assertTrue(agent[0].instance().isStopped(), "実行状態を解放する");
            helper.assertTrue(m.ai.agent() == null, "個体を手放す");
        });
    }
}
