package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

import static com.nishiyu.lunex.gametest.BioMobBehaviorGameTests.spawn;

/**
 * イベント駆動の木（COMPILATION_SPEC §10.5 PE-2〜4）をワールドで確かめる。
 * <ul>
 *   <li>変化の無い間は木を評価しない（センサーの見回りだけ）。敵が現れたら探索で気付き、戦闘に切り替える</li>
 *   <li>被害の通知から 2 tick 以内に逃げ始める</li>
 *   <li>作業（移動）を逃走が中断し（理由 {@code preempted}。結末はタスクごとに 1 度）、逃走の後に作業へ戻る</li>
 *   <li>技の見本 3 種（叩きつけ・突進・回復）の発動 tick と効果</li>
 *   <li>命令（Lua の記憶の書き換え・移動の指示）で見回りを待たずに起きる</li>
 * </ul>
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class EventDrivenBrainGameTests {

    private static final String TEMPLATE = "grid_floor";

    private static Husk dummy(GameTestHelper helper, BlockPos rel) {
        Husk husk = helper.spawn(EntityType.HUSK, new Vec3(rel.getX() + 0.5, rel.getY(), rel.getZ() + 0.5));
        husk.setNoAi(true);
        husk.setPersistenceRequired();
        husk.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(200);
        husk.setHealth(200);
        return husk;
    }

    // ==========================================
    // 評価の契機
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void anIdleFighterIsNotReevaluatedUntilAMonsterAppears(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, new BlockPos(1, 2, 3), List.of(), List.of("fighter"), 0);
        int[] base = {-1};
        int[] spawnedAt = {-1};
        helper.onEachTick(() -> {
            long t = helper.getTick();
            if (t == 30) base[0] = mob.brain.evaluations();
            if (t == 110) {
                int delta = mob.brain.evaluations() - base[0];
                // 参照実装（bioBrainEventDriven = false や LUNEX_BENCH_MODE=reference）では毎 tick 評価する
                if (mob.brain.mode() == BtRunner.Mode.EVENT) {
                    helper.assertTrue(delta == 0, "変化の無い 80 tick に評価 " + delta + " 回（見回り " + mob.brain.watchedSensors() + "）");
                }
                dummy(helper, new BlockPos(4, 2, 3));
                spawnedAt[0] = mob.tickCount;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(spawnedAt[0] >= 0, "敵を置く前");
            helper.assertTrue("attack_melee".equals(mob.brain.activeLeaf()), "戦闘に切り替わる: " + mob.brain.runningPath());
            int waited = mob.tickCount - spawnedAt[0];
            // 周辺の探索は 20 tick ごと（モブごとに位相をずらす）。気付くまでは評価しない
            helper.assertTrue(waited <= BtSensing.SEARCH_INTERVAL + 2, "探索の間隔のうちに気付く: " + waited);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void hurtSwitchesToPanicWithinTwoTicks(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, new BlockPos(3, 2, 3), List.of(), List.of("timid"), 0);
        Husk attacker = dummy(helper, new BlockPos(1, 2, 1));
        int[] hurtAt = {-1};
        helper.onEachTick(() -> {
            if (helper.getTick() == 20) {
                helper.assertTrue(mob.brain.activeLeaf().isEmpty(), "攻撃される前は何もしない: " + mob.brain.runningPath());
                mob.hurt(mob.damageSources().mobAttack(attacker), 1.0F);
                hurtAt[0] = mob.tickCount;
            } else if (hurtAt[0] >= 0 && !"panic".equals(mob.brain.activeLeaf())) {
                helper.assertTrue(mob.tickCount - hurtAt[0] < 2, "通知から 2 tick 以内に逃げ始める（" + (mob.tickCount - hurtAt[0]) + " tick 経過）");
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(hurtAt[0] >= 0 && "panic".equals(mob.brain.activeLeaf()), "逃げている: " + mob.brain.runningPath());
            helper.assertTrue(mob.brain.lastEvent(MobEvent.Kind.HURT) != null, "被害の通知を受けた");
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void aCommandWakesTheTreeWithoutWaitingForASensor(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, new BlockPos(1, 2, 1), List.of(), List.of("mechanical"), 0);
        int[] before = {-1};
        int[] orderedAt = {-1};
        helper.onEachTick(() -> {
            if (helper.getTick() == 20) {
                before[0] = mob.brain.evaluations();
                mob.brain.blackboard().set(BehaviorTree.DESTINATION, helper.absolutePos(new BlockPos(5, 2, 5)));
                mob.brain.command("moveTo");
                orderedAt[0] = mob.tickCount;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(orderedAt[0] >= 0, "命令の前");
            helper.assertTrue("move_to".equals(mob.brain.activeLeaf()) || mob.distanceToSqr(Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(5, 2, 5)))) < 2,
                    "移動を始める: " + mob.brain.runningPath());
            helper.assertTrue(mob.tickCount - orderedAt[0] <= 2, "命令から 2 tick 以内: " + (mob.tickCount - orderedAt[0]));
            helper.assertTrue(mob.brain.evaluations() - before[0] <= 2, "評価は命令の 1 回と移動の開始だけ: " + (mob.brain.evaluations() - before[0]));
        });
    }

    /** 作業（mechanical の移動）を逃走が中断し、逃走の後に作業へ戻る。 */
    @GameTest(template = TEMPLATE, batch = "lunex_brain_resume", timeoutTicks = 900)
    public static void panicPreemptsWorkAndWorkResumesAfterwards(GameTestHelper helper) {
        int size = 24;
        GameTestArena.build(helper, size, 2);
        CustomBioMobEntity mob = spawn(helper, new BlockPos(2, 2, 2), List.of(), List.of("mechanical", "timid"), 0);
        Husk attacker = dummy(helper, new BlockPos(20, 2, 2));
        BlockPos goal = new BlockPos(21, 2, 21);
        mob.brain.blackboard().set(BehaviorTree.DESTINATION, helper.absolutePos(goal));
        mob.brain.command("moveTo");
        boolean[] hurt = {false};
        helper.onEachTick(() -> {
            if (!hurt[0] && "move_to".equals(mob.brain.activeLeaf()) && mob.tickCount > 20) {
                hurt[0] = true;
                mob.hurt(mob.damageSources().mobAttack(attacker), 1.0F);
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(hurt[0], "移動中に攻撃する前");
            List<TaskResult> results = mob.brain.recentTasks();
            List<TaskResult> preempted = results.stream().filter(r -> r.label().equals("move_to") && r.reason().equals(BtNode.PREEMPTED)).toList();
            // 逃走の場所が見つからない tick は作業に戻るため、中断は 1 回とは限らない（毎 tick 評価の PT と同じ）。結末はタスクごとに 1 回
            helper.assertTrue(!preempted.isEmpty(), "移動は逃走に中断される（理由 preempted）: " + results);
            helper.assertTrue(results.stream().map(TaskResult::id).distinct().count() == results.size(), "結末はタスクごとに 1 回: " + results);
            helper.assertTrue(results.stream().anyMatch(r -> r.label().equals("panic")), "逃走が終わった: " + results);
            double d = Math.sqrt(mob.distanceToSqr(Vec3.atBottomCenterOf(helper.absolutePos(goal))));
            helper.assertTrue(d <= 1.6, "逃走の後に作業へ戻って着く: 残り " + d + " 枝 " + mob.brain.runningPath());
            mob.discard();
            attacker.discard();
            GameTestArena.clear(helper, size, 2);
        });
    }

    // ==========================================
    // 技（PE-3）
    // ==========================================

    /** 木を技 1 つにして、発動 tick（開始から溜めの tick 数）と終了 tick（溜め + 発動 + 硬直）を確かめる。 */
    private static void runSkill(GameTestHelper helper, String id, BlockPos targetAt, java.util.function.Consumer<CustomBioMobEntity> setup, SkillCheck check) {
        CustomBioMobEntity mob = spawn(helper, new BlockPos(1, 2, 3), List.of(), List.of(), 0);
        setup.accept(mob);
        Husk husk = dummy(helper, targetAt);
        SkillSpec spec = SkillSpec.get(com.nishiyu.lunex.common.registry.ModRegistries.parseId(id));
        helper.assertTrue(spec != null, "技 " + id + " が登録されている");
        float[] before = {0, 0};
        int[] doneAt = {-1};
        helper.runAtTickTime(5, () -> {
            before[0] = mob.getHealth();
            before[1] = husk.getHealth();
            mob.brain.blackboard().set("enemy", husk);
            mob.brain.setScriptTree(BtActions.SKILL.with("id", id, "key", "enemy"), true);
        });
        helper.onEachTick(() -> {
            if (doneAt[0] < 0 && mob.brain.recentTasks().stream().anyMatch(r -> r.outcome() == TaskResult.Outcome.SUCCESS)) {
                doneAt[0] = mob.tickCount;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(doneAt[0] >= 0, "技が終わる: " + mob.brain.recentTasks() + " / " + mob.brain.runningPath());
            BtRunner.SkillUse use = mob.brain.skillUses().get(0);
            helper.assertTrue(use.skill().equals(id), "発動した技: " + use);
            helper.assertTrue(use.tick() - use.startedAt() == spec.windup(), id + " の発動は開始から " + spec.windup() + " tick 後: " + use);
            int total = spec.windup() + spec.active() + spec.recovery();
            helper.assertTrue(doneAt[0] - use.startedAt() == total, id + " の終了は開始から " + total + " tick 後: " + (doneAt[0] - use.startedAt()));
            check.verify(mob, husk, before[0], before[1]);
        });
    }

    @FunctionalInterface
    private interface SkillCheck {
        void verify(CustomBioMobEntity mob, Husk husk, float mobHealthBefore, float huskHealthBefore);
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 120)
    public static void slamDamagesNearbyEnemiesAfterItsWindup(GameTestHelper helper) {
        runSkill(helper, "lunex:slam", new BlockPos(3, 2, 3), mob -> {
        }, (mob, husk, mh, hh) ->
                helper.assertTrue(husk.getHealth() < hh - 3, "周囲の敵に被害: " + hh + " → " + husk.getHealth()));
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 120)
    public static void dashLungesTowardsTheTarget(GameTestHelper helper) {
        runSkill(helper, "lunex:dash", new BlockPos(5, 2, 3), mob -> {
        }, (mob, husk, mh, hh) -> {
            double moved = mob.getX() - helper.absoluteVec(new Vec3(1.5, 2, 3.5)).x;
            helper.assertTrue(moved > 1.0, "相手の方へ跳んだ: " + moved);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 120)
    public static void healRestoresAQuarterOfMaxHealth(GameTestHelper helper) {
        runSkill(helper, "lunex:heal", new BlockPos(5, 2, 5), mob -> mob.setHealth(mob.getMaxHealth() * 0.5F), (mob, husk, mh, hh) ->
                helper.assertTrue(mob.getHealth() >= Math.min(mob.getMaxHealth(), mh + mob.getMaxHealth() * 0.25F) - 0.01F,
                        "最大体力の 25% を回復: " + mh + " → " + mob.getHealth() + "（最大 " + mob.getMaxHealth() + "）"));
    }
}
