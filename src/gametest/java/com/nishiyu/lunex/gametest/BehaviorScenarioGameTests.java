package com.nishiyu.lunex.gametest;

import com.mojang.authlib.GameProfile;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

import static com.nishiyu.lunex.gametest.BioMobBehaviorGameTests.spawn;

/**
 * BioMob の目標動作のシナリオ（COMPILATION_SPEC §10.5 PT-0）。
 * <p>
 * AI の作り（バニラの Goal かビヘイビアツリーか）に依存しないよう、モブを<b>ビヘイビアの ID だけ</b>で生成し、
 * ワールドに起きた結果（ブロックが壊れた・相手の体力が減った・アイテムを拾った・移動した）だけを確かめる。
 * PT（ビヘイビアツリー化）の前後で同じテストを走らせ、結果を比べる（前後の結果は §10.5 PT の到達点に記録）。
 * <ul>
 *   <li>実機確認で使った構成: 防衛＋伐採＋追従、追従中の収集</li>
 *   <li>全 20 ビヘイビアの代表動作（follower / collector / farming は {@link BioMobBehaviorGameTests} の代表動作で扱う）</li>
 * </ul>
 * テンプレート {@code lunex:grid_floor}（7×6×7 の石床。床は相対 y=1）。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class BehaviorScenarioGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos CENTER = new BlockPos(3, 2, 3);

    // ==========================================
    // ヘルパー
    // ==========================================

    private static CustomBioMobEntity mob(GameTestHelper helper, BlockPos rel, String... behaviors) {
        return spawn(helper, rel, List.of(), List.of(behaviors), 18);
    }

    /** 創造モードの試験用プレイヤー（攻撃対象にはならない）。 */
    private static ServerPlayer creativePlayer(GameTestHelper helper, BlockPos rel) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        moveTo(helper, player, rel);
        return player;
    }

    /** サバイバルの試験用プレイヤー（敵対ビヘイビアの攻撃対象になる）。 */
    static ServerPlayer survivalPlayer(GameTestHelper helper, BlockPos rel) {
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "test-survival"), false);
        ServerPlayer player = new ServerPlayer(helper.getLevel().getServer(), helper.getLevel(), cookie.gameProfile(), cookie.clientInformation()) {
            @Override
            public boolean isSpectator() {
                return false;
            }

            @Override
            public boolean isCreative() {
                return false;
            }
        };
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        helper.getLevel().getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        moveTo(helper, player, rel);
        return player;
    }

    @SuppressWarnings("removal")
    private static void moveTo(GameTestHelper helper, ServerPlayer player, BlockPos rel) {
        Vec3 p = Vec3.atBottomCenterOf(helper.absolutePos(rel));
        player.teleportTo(helper.getLevel(), p.x, p.y, p.z, 0, 0);
    }

    private static void removePlayer(GameTestHelper helper, ServerPlayer player) {
        helper.getLevel().getServer().getPlayerList().remove(player);
    }

    /** 日光で燃えず、自分からは動かない的（モンスター）。 */
    private static Husk dummyMonster(GameTestHelper helper, BlockPos rel) {
        return helper.spawnWithNoFreeWill(EntityType.HUSK, rel);
    }

    private static int count(CustomBioMobEntity mob, net.minecraft.world.item.Item item) {
        int n = 0;
        for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
            if (mob.inventory.getItem(i).is(item)) n += mob.inventory.getItem(i).getCount();
        }
        return n;
    }

    private static boolean hurt(LivingEntity e, float startHealth) {
        return !e.isAlive() || e.getHealth() < startHealth;
    }

    // ==========================================
    // 実機確認の構成
    // ==========================================

    /** 防衛＋伐採＋追従: 敵がいても最後には原木を壊し切り、敵も攻撃する。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 900)
    public static void defendChopAndFollow(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, new BlockPos(1, 2, 1), "fighter", "lumberjack", "follower");
        ServerPlayer player = creativePlayer(helper, new BlockPos(3, 2, 5));
        BlockPos log = new BlockPos(1, 2, 5);
        helper.setBlock(log, Blocks.OAK_LOG);
        Husk husk = dummyMonster(helper, new BlockPos(5, 2, 2));
        // 攻撃力 0.5 のモブでも数回で倒せる体力にする（満タンの 20 では 900 tick で倒し切れず、伐採まで進まない）
        husk.setHealth(4.0F);
        helper.succeedWhen(() -> {
            helper.assertTrue(!husk.isAlive(), "敵を倒す: " + husk.getHealth() + " 枝 " + mob.brain.runningPath());
            helper.assertTrue(helper.getBlockState(log).isAir(), "倒した後で原木を壊し切る: 枝 " + mob.brain.runningPath());
            removePlayer(helper, player);
            mob.discard();
        });
    }

    /** 追従中でも、近くのアイテムを拾う。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void collectWhileFollowing(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, new BlockPos(1, 2, 1), "follower", "collector");
        ServerPlayer player = creativePlayer(helper, new BlockPos(5, 2, 5));
        ItemEntity item = new ItemEntity(helper.getLevel(), 0, 0, 0, new ItemStack(Items.BREAD, 3));
        Vec3 ip = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(3, 2, 1)));
        item.setPos(ip.x, ip.y, ip.z);
        helper.getLevel().addFreshEntity(item);
        helper.succeedWhen(() -> {
            helper.assertTrue(count(mob, Items.BREAD) == 3, "パンを拾う: " + count(mob, Items.BREAD) + " 枝 " + mob.brain.runningPath()
                    + " mob " + mob.position() + " アイテム " + (item.isAlive() ? item.position() + " 遅延 " + item.hasPickUpDelay() : "消えた"));
            removePlayer(helper, player);
            mob.discard();
        });
    }

    // ==========================================
    // 全ビヘイビアの代表動作
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void waitStaysInPlace(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, CENTER, "wait");
        Vec3 start = mob.position();
        helper.runAfterDelay(150, () -> {
            helper.assertTrue(mob.position().distanceTo(start) < 0.3, "その場に留まる: " + mob.position().distanceTo(start));
            mob.discard();
            helper.succeed();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 900)
    public static void wanderWalksAround(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, CENTER, "wander");
        Vec3 start = mob.position();
        helper.succeedWhen(() -> {
            helper.assertTrue(mob.position().distanceTo(start) > 0.5, "歩き回る: " + mob.position().distanceTo(start));
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 600)
    public static void autonomousLooksAround(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, CENTER, "autonomous");
        float start = mob.getYHeadRot();
        helper.succeedWhen(() -> {
            helper.assertTrue(Math.abs(mob.getYHeadRot() - start) > 10.0F, "見回す: " + start + " → " + mob.getYHeadRot());
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void hostileAttacksSurvivalPlayer(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, new BlockPos(1, 2, 1), "hostile");
        ServerPlayer player = survivalPlayer(helper, new BlockPos(5, 2, 5));
        float start = player.getHealth();
        helper.succeedWhen(() -> {
            helper.assertTrue(player.getHealth() < start, "プレイヤーを攻撃する: " + player.getHealth() + " / " + start);
            removePlayer(helper, player);
            mob.discard();
        });
    }

    /** fighter / swordsman / hit_and_run / berserker: 近くの敵（berserker は生き物すべて）を攻撃する。 */
    private static void attacksMonster(GameTestHelper helper, String behavior) {
        CustomBioMobEntity mob = mob(helper, new BlockPos(1, 2, 1), behavior);
        Husk husk = dummyMonster(helper, new BlockPos(5, 2, 4));
        float start = husk.getHealth();
        helper.succeedWhen(() -> {
            helper.assertTrue(hurt(husk, start), behavior + ": 敵を攻撃する: " + husk.getHealth() + " / " + start);
            husk.discard();
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void fighterAttacksMonster(GameTestHelper helper) {
        attacksMonster(helper, "fighter");
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void swordsmanAttacksMonster(GameTestHelper helper) {
        attacksMonster(helper, "swordsman");
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void hitAndRunAttacksMonster(GameTestHelper helper) {
        attacksMonster(helper, "hit_and_run");
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void archerShootsMonster(GameTestHelper helper) {
        attacksMonster(helper, "archer");
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void berserkerAttacksAnimal(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, new BlockPos(1, 2, 1), "berserker");
        Pig pig = helper.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(5, 2, 4));
        float start = pig.getHealth();
        helper.succeedWhen(() -> {
            helper.assertTrue(hurt(pig, start), "豚も攻撃する: " + pig.getHealth() + " / " + start);
            pig.discard();
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void kamikazeExplodesNearMonster(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, new BlockPos(1, 2, 1), "kamikaze");
        Husk husk = dummyMonster(helper, new BlockPos(5, 2, 4));
        helper.succeedWhen(() -> {
            helper.assertTrue(!mob.isAlive(), "敵に近づいて自爆する");
            husk.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void loyalAttacksWhatThePlayerAttacked(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, new BlockPos(1, 2, 1), "loyal");
        ServerPlayer player = creativePlayer(helper, new BlockPos(2, 2, 2));
        Pig pig = helper.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(5, 2, 4));
        float start = pig.getHealth();
        player.setLastHurtMob(pig); // プレイヤーが豚を攻撃した
        helper.succeedWhen(() -> {
            helper.assertTrue(hurt(pig, start), "主人が攻撃した相手を攻撃する: " + pig.getHealth() + " / " + start);
            pig.discard();
            removePlayer(helper, player);
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void timidFleesWhenHurt(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, CENTER, "timid");
        ServerPlayer player = creativePlayer(helper, new BlockPos(3, 2, 4));
        Vec3 start = mob.position();
        mob.hurt(helper.getLevel().damageSources().playerAttack(player), 1.0F);
        helper.succeedWhen(() -> {
            helper.assertTrue(mob.position().distanceTo(start) > 1.5, "攻撃されると逃げる: " + mob.position().distanceTo(start));
            removePlayer(helper, player);
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void torchPlacerLightsADarkSpot(GameTestHelper helper) {
        // 中央の 1 マスを石で囲って真っ暗にする
        for (int x = 2; x <= 4; x++) {
            for (int z = 2; z <= 4; z++) {
                helper.setBlock(new BlockPos(x, 5, z), Blocks.STONE);
                if (x == 3 && z == 3) continue;
                for (int y = 2; y <= 4; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
            }
        }
        CustomBioMobEntity mob = mob(helper, CENTER, "torch_placing");
        mob.inventory.setItem(0, new ItemStack(Items.TORCH, 4));
        helper.succeedWhen(() -> {
            helper.assertBlockPresent(Blocks.TORCH, CENTER);
            helper.assertTrue(count(mob, Items.TORCH) == 3, "松明を 1 本使う: " + count(mob, Items.TORCH));
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void lumberjackChopsLog(GameTestHelper helper) {
        BlockPos log = new BlockPos(5, 2, 5);
        helper.setBlock(log, Blocks.OAK_LOG);
        CustomBioMobEntity mob = mob(helper, new BlockPos(1, 2, 1), "lumberjack");
        helper.succeedWhen(() -> {
            helper.assertBlockNotPresent(Blocks.OAK_LOG, log);
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void breederFeedsCow(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, new BlockPos(1, 2, 1), "breeder");
        mob.inventory.setItem(0, new ItemStack(Items.WHEAT, 8));
        Cow cow = helper.spawnWithNoFreeWill(EntityType.COW, new BlockPos(5, 2, 4));
        helper.succeedWhen(() -> {
            helper.assertTrue(cow.isInLove(), "牛に餌を与える");
            helper.assertTrue(count(mob, Items.WHEAT) == 7, "小麦を 1 つ使う: " + count(mob, Items.WHEAT));
            cow.discard();
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 1400)
    public static void fisherCatchesSomething(GameTestHelper helper) {
        // 床の上に石で囲った水源を作る
        for (int x = 4; x <= 6; x++) {
            for (int z = 4; z <= 6; z++) helper.setBlock(new BlockPos(x, 2, z), Blocks.STONE);
        }
        helper.setBlock(new BlockPos(5, 2, 5), Blocks.WATER);
        CustomBioMobEntity mob = mob(helper, new BlockPos(1, 2, 1), "fisher");
        helper.succeedWhen(() -> {
            boolean any = false;
            for (int i = 0; i < mob.inventory.getContainerSize(); i++) any |= !mob.inventory.getItem(i).isEmpty();
            helper.assertTrue(any, "何かを釣り上げる");
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void mechanicalMovesToDestination(GameTestHelper helper) {
        CustomBioMobEntity mob = mob(helper, new BlockPos(1, 2, 1), "mechanical");
        mob.energy.setStored(10_000);
        BlockPos target = helper.absolutePos(new BlockPos(5, 2, 5));
        mob.vm.startCode("mob.moveTo(" + target.getX() + ", " + target.getY() + ", " + target.getZ() + ")\n"
                + "while true do system.sleep(1000) end\n", "scenario_move.lua");
        helper.succeedWhen(() -> {
            String err = mob.getPersistentData().getString("LastError");
            if (!err.isEmpty()) helper.fail("Lua エラー: " + err);
            helper.assertTrue(mob.position().distanceTo(Vec3.atBottomCenterOf(target)) < 1.6, "目的地へ着く: " + mob.position());
            mob.vm.stopProgram();
            mob.discard();
        });
    }
}
