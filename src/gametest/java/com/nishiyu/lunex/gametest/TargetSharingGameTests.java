package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.goals.DynamicComponentGoal;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

import static com.nishiyu.lunex.bio.entity.goals.GoalActions.*;
import static com.nishiyu.lunex.bio.entity.goals.GoalConditions.*;

/**
 * モブのターゲット欄（エンティティ 1 つ・ブロック 1 つ）を複数の Goal で共有するときの挙動（実機確認で判明）。
 * <p>
 * 追従の Goal がプレイヤーをターゲットにしていると、{@code TargetEntity.FindAndTarget} は「生きているターゲットがいる」ため
 * 別の種類を探さず、プリセット {@code PickupItem} は「ターゲットが空」のときしか探さなかった。その結果、プレイヤーの近くでは
 * アイテムを拾わず、敵を狙えず、敵が近いだけで上位の Goal が移動を占有して伐採が途中で止まっていた。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class TargetSharingGameTests {

    private static final String TEMPLATE = "grid_floor";

    private static ServerPlayer playerAt(GameTestHelper helper, BlockPos rel) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        Vec3 p = Vec3.atBottomCenterOf(helper.absolutePos(rel));
        player.teleportTo(helper.getLevel(), p.x, p.y, p.z, 0, 0);
        return player;
    }

    private static void cleanup(GameTestHelper helper, ServerPlayer player, CustomBioMobEntity mob) {
        helper.getLevel().getServer().getPlayerList().remove(player);
        mob.discard();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void collectorPicksUpItemsWhileFollowingAPlayer(GameTestHelper helper) {
        CustomBioMobEntity mob = BioMobBehaviorGameTests.spawn(helper, new BlockPos(1, 2, 1), List.of(), List.of("follower", "collector"), 9);
        ServerPlayer player = playerAt(helper, new BlockPos(5, 2, 5));
        mob.targetEntity = player; // 追従中（ターゲットはプレイヤー）
        ItemEntity item = new ItemEntity(helper.getLevel(), 0, 0, 0, new ItemStack(Items.BREAD, 3));
        Vec3 ip = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(3, 2, 1)));
        item.setPos(ip.x, ip.y, ip.z);
        helper.getLevel().addFreshEntity(item);
        helper.succeedWhen(() -> {
            int bread = 0;
            for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
                if (mob.inventory.getItem(i).is(Items.BREAD)) bread += mob.inventory.getItem(i).getCount();
            }
            helper.assertTrue(bread == 3, "プレイヤーを追従中でもパンを拾う: " + bread);
            cleanup(helper, player, mob);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void lumberjackFinishesALogWhileFollowingAPlayer(GameTestHelper helper) {
        // follower を先に選んでいる（優先）ので、プレイヤーのそばの原木で確かめる。以前の FollowPlayer はプレイヤーが
        // 近くにいる限り移動を握り続け、そばの原木でも伐採が動けなかった（離れた原木では、追従が優先されるのが仕様）
        CustomBioMobEntity mob = BioMobBehaviorGameTests.spawn(helper, new BlockPos(1, 2, 1), List.of(), List.of("follower", "lumberjack"), 9);
        ServerPlayer player = playerAt(helper, new BlockPos(2, 2, 5));
        mob.targetEntity = player;
        BlockPos log = new BlockPos(1, 2, 4);
        helper.setBlock(log, Blocks.OAK_LOG);
        helper.succeedWhen(() -> {
            String state = "動作中の Goal=" + mob.goalSelector.getAvailableGoals().stream()
                    .filter(net.minecraft.world.entity.ai.goal.WrappedGoal::isRunning)
                    .map(w -> w.getPriority() + ":" + w.getGoal()).toList()
                    + " targetPos=" + mob.targetPos + " (原木 " + helper.absolutePos(log) + ") mob=" + mob.blockPosition()
                    + " プレイヤーまで " + String.format("%.2f", mob.distanceTo(player));
            helper.assertTrue(helper.getBlockState(log).isAir(), "プレイヤーのそばの原木を壊し切る: " + state);
            cleanup(helper, player, mob);
        });
    }

    /** 実機確認スクリプトのモード 1 と同じ「防衛（上位）＋伐採＋追従」の構成。敵がいても伐採が最後まで進み、敵も攻撃する。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 600)
    public static void defenderRetargetsFromThePlayerToTheEnemy(GameTestHelper helper) {
        CustomBioMobEntity mob = BioMobBehaviorGameTests.spawn(helper, new BlockPos(1, 2, 1), List.of(), List.of("wait"), 0);
        mob.goalSelector.removeAllGoals(g -> true);
        ServerPlayer player = playerAt(helper, new BlockPos(5, 2, 5));

        // 防衛（優先 1）: 豚を狙って殴る
        mob.goalSelector.addGoal(1, new DynamicComponentGoal(mob, GoalDefinition.builder()
                .canUse(SYSTEM_IS_ENTITY_NEAR.with("entityId", "minecraft:pig", "distance", 10))
                .tick(TARGET_ENTITY_FIND_AND_TARGET.with("entityId", "minecraft:pig", "radius", 10), TARGET_ENTITY_IS_TYPE.not("entityId", "minecraft:pig"))
                .tick(MOVE_TO_TARGET_ENTITY.with("distance", 1.5, "speed", 1.3), TARGET_ENTITY_IS_TYPE.with("entityId", "minecraft:pig"))
                .tick(TARGET_ENTITY_ATTACK_MELEE.with(), TARGET_ENTITY_IS_TYPE.with("entityId", "minecraft:pig"), TARGET_ENTITY_IS_NEAR.with("distance", 2.5))
                .build(), "defend"));
        // 追従（優先 5）: プレイヤーをターゲットにする
        mob.goalSelector.addGoal(5, new DynamicComponentGoal(mob, GoalDefinition.builder()
                .canUse(SYSTEM_IS_ENTITY_NEAR.with("entityId", "minecraft:player", "distance", 12))
                .tick(TARGET_ENTITY_FIND_AND_TARGET.with("entityId", "minecraft:player", "radius", 12), TARGET_ENTITY_IS_TYPE.not("entityId", "minecraft:player"))
                .tick(MOVE_TO_TARGET_ENTITY.with("distance", 3, "speed", 1.0))
                .build(), "follow"));
        mob.targetEntity = player; // 追従の Goal がプレイヤーを捕まえている状態から始める

        Pig pig = helper.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(4, 2, 1));
        float start = pig.getHealth();
        helper.succeedWhen(() -> {
            helper.assertTrue(mob.targetEntity == pig || !pig.isAlive(), "ターゲットがプレイヤーから豚へ替わる: " + mob.targetEntity);
            helper.assertTrue(!pig.isAlive() || pig.getHealth() < start, "豚を攻撃する: " + pig.getHealth() + " / " + start);
            pig.discard();
            cleanup(helper, player, mob);
        });
    }
}
