package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.common.registry.ModRegistries;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.BehaviorTree;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridActionCost;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * 旧タートル機能を移植した BioMob グリッド動作のワールド上テスト（COMPILATION_SPEC.md §10.5 P0）。
 * <p>
 * テンプレート {@code lunex:grid_floor}: 7×6×7、構造の y=0 が石の床。
 * GameTestHelper の相対座標は構造ブロック（構造の 1 段下）が原点のため、床は相対 y=1、モブは相対 (3,2,3) に置く。
 * 実行: {@code ./gradlew runGameTestServer}
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class BioMobGridGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos START = new BlockPos(3, 2, 3);

    // ==========================================
    // ヘルパー
    // ==========================================

    private static CustomBioMobEntity spawnMechanical(GameTestHelper helper, Direction facing, int energy) {
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), new Vec3(START.getX() + 0.5, START.getY(), START.getZ() + 0.5));
        mob.initializeMob(List.of(), List.of(), List.of(com.nishiyu.lunex.bio.entity.ModBehaviors.MECHANICAL.getId()), 0,
                BioMobGenerator.calculateStatus(Map.of(), List.of()));
        float yaw = GridDirection.toYaw(facing);
        mob.setYRot(yaw);
        mob.setYBodyRot(yaw);
        mob.setYHeadRot(yaw);
        mob.energy.setStored(energy);
        return mob;
    }

    private static BlockPos cellOf(GameTestHelper helper, CustomBioMobEntity mob) {
        return mob.blockPosition().subtract(helper.absolutePos(BlockPos.ZERO));
    }

    private static void assertDone(GameTestHelper helper, CompletableFuture<Boolean> f, boolean expected, String what) {
        helper.assertTrue(f.isDone(), what + ": まだ完了していない");
        helper.assertTrue(f.getNow(!expected) == expected, what + ": 結果が " + expected + " ではない");
    }

    // ==========================================
    // 移動
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void forwardMovesOneCellAndChargesEnergy(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        CompletableFuture<Boolean> f = mob.grid.requestMove(mob.grid.getFacing());
        helper.assertTrue(mob.isGridLocked(), "移動要求でグリッドロックに入る");
        helper.assertTrue(!f.isDone(), "移動は数 tick かけて完了する");

        helper.succeedWhen(() -> {
            assertDone(helper, f, true, "forward");
            helper.assertTrue(cellOf(helper, mob).equals(START.north()), "1 マス北へ移動: " + cellOf(helper, mob));
            helper.assertTrue(Math.abs(mob.getX() - Math.floor(mob.getX()) - 0.5) < 1.0e-6, "ブロック中心にスナップ");
            helper.assertTrue(mob.energy.getEnergyStored() == 10_000 - GridActionCost.MOVE.cost(), "移動コストを消費");
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void upAndDownHoverWithoutGravity(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        CompletableFuture<Boolean> up = mob.grid.requestMove(Direction.UP);
        helper.runAfterDelay(20, () -> {
            assertDone(helper, up, true, "up");
            helper.assertTrue(cellOf(helper, mob).equals(START.above()), "上昇後も落下しない: " + cellOf(helper, mob));
            CompletableFuture<Boolean> down = mob.grid.requestMove(Direction.DOWN);
            helper.runAfterDelay(20, () -> {
                assertDone(helper, down, true, "down");
                helper.assertTrue(cellOf(helper, mob).equals(START), "元の高さへ戻る");
                helper.succeed();
            });
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void blockedMoveFailsWithoutCost(GameTestHelper helper) {
        helper.setBlock(START.north(), Blocks.STONE);
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        CompletableFuture<Boolean> f = mob.grid.requestMove(Direction.NORTH);
        assertDone(helper, f, false, "blocked forward");
        helper.assertTrue("blocked".equals(mob.grid.getLastFailure()), "理由: " + mob.grid.getLastFailure());
        helper.assertTrue(mob.energy.getEnergyStored() == 10_000, "障害物で失敗したときはコストを取らない");
        helper.runAfterDelay(10, () -> {
            helper.assertTrue(cellOf(helper, mob).equals(START), "位置は変わらない");
            helper.succeed();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void headHeightObstacleAlsoBlocks(GameTestHelper helper) {
        // 身長 1.8 のモブは頭の高さの障害物でも進めない（旧タートルとの差分）
        helper.setBlock(START.north().above(), Blocks.STONE);
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        CompletableFuture<Boolean> f = mob.grid.requestMove(Direction.NORTH);
        assertDone(helper, f, false, "head blocked");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void moveWithoutEnergyFails(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, GridActionCost.MOVE.cost() - 1);
        CompletableFuture<Boolean> f = mob.grid.requestMove(Direction.NORTH);
        assertDone(helper, f, false, "no energy");
        helper.assertTrue("no_energy".equals(mob.grid.getLastFailure()), "理由: " + mob.grid.getLastFailure());
        helper.assertTrue(mob.energy.getEnergyStored() == GridActionCost.MOVE.cost() - 1, "不足時は消費しない");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void secondRequestWhileBusyIsRejected(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        CompletableFuture<Boolean> first = mob.grid.requestMove(Direction.NORTH);
        CompletableFuture<Boolean> second = mob.grid.requestTurn(true);
        assertDone(helper, second, false, "busy");
        helper.assertTrue("busy".equals(mob.grid.getLastFailure()), "理由: " + mob.grid.getLastFailure());
        helper.succeedWhen(() -> assertDone(helper, first, true, "first move"));
    }

    // ==========================================
    // 旋回
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void turnRightThenLeft(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        CompletableFuture<Boolean> right = mob.grid.requestTurn(false);
        helper.runAfterDelay(10, () -> {
            assertDone(helper, right, true, "turnRight");
            helper.assertTrue(mob.grid.getFacing() == Direction.EAST, "右旋回で東: " + mob.grid.getFacing());
            helper.assertTrue(mob.getSyncedGridFacing() == Direction.EAST, "クライアント同期値も東");
            helper.assertTrue(Math.abs(net.minecraft.util.Mth.wrapDegrees(mob.getYRot() - GridDirection.toYaw(Direction.EAST))) < 0.01f, "Y 回転も一致");
            CompletableFuture<Boolean> left = mob.grid.requestTurn(true);
            helper.runAfterDelay(10, () -> {
                assertDone(helper, left, true, "turnLeft");
                helper.assertTrue(mob.grid.getFacing() == Direction.NORTH, "左旋回で北へ戻る");
                helper.assertTrue(cellOf(helper, mob).equals(START), "旋回では移動しない");
                helper.assertTrue(mob.energy.getEnergyStored() == 10_000 - 2 * GridActionCost.TURN.cost(), "旋回コスト ×2");
                helper.succeed();
            });
        });
    }

    // ==========================================
    // 採掘・設置・燃料
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void digClearsBodyHeightColumnIntoRecoverySlot(GameTestHelper helper) {
        helper.setBlock(START.north(), Blocks.STONE);
        helper.setBlock(START.north().above(), Blocks.STONE);
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        ItemStack pick = new ItemStack(Items.IRON_PICKAXE);
        mob.inventory.setItem(0, pick);

        CompletableFuture<Boolean> f = mob.grid.requestDig(0, 1, Direction.NORTH);
        helper.assertTrue(!f.isDone(), "採掘には時間がかかる");
        helper.succeedWhen(() -> {
            assertDone(helper, f, true, "dig");
            helper.assertBlockPresent(Blocks.AIR, START.north());
            helper.assertBlockPresent(Blocks.AIR, START.north().above());
            ItemStack loot = mob.inventory.getItem(1);
            helper.assertTrue(loot.is(Items.COBBLESTONE) && loot.getCount() == 2, "回収スロットに丸石 2: " + loot);
            helper.assertTrue(mob.inventory.getItem(0).getDamageValue() == 2, "ツール耐久を 2 消費: " + mob.inventory.getItem(0).getDamageValue());
            helper.assertTrue(mob.energy.getEnergyStored() == 10_000 - GridActionCost.DIG.cost(), "採掘コストは 1 回分");
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void digStoneWithoutPickaxeIsRefused(GameTestHelper helper) {
        helper.setBlock(START.north(), Blocks.STONE);
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        CompletableFuture<Boolean> f = mob.grid.requestDig(-1, 1, Direction.NORTH);
        assertDone(helper, f, false, "bare-hand stone");
        helper.assertTrue("nothing_to_dig".equals(mob.grid.getLastFailure()), "理由: " + mob.grid.getLastFailure());
        helper.assertBlockPresent(Blocks.STONE, START.north());
        helper.assertTrue(mob.energy.getEnergyStored() == 10_000, "掘れないときはコストを取らない");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void digDownWithBareHandsCollectsDirt(GameTestHelper helper) {
        helper.setBlock(START.below(), Blocks.DIRT);
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        CompletableFuture<Boolean> f = mob.grid.requestDig(-1, 4, Direction.DOWN);
        helper.succeedWhen(() -> {
            assertDone(helper, f, true, "dig down");
            helper.assertBlockPresent(Blocks.AIR, START.below());
            helper.assertTrue(mob.inventory.getItem(4).is(Items.DIRT), "回収スロット 5 番（index 4）に土");
            helper.assertTrue(cellOf(helper, mob).equals(START), "ロック中は足元を掘っても落ちない");
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void placePutsBlockFromSlot(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        mob.inventory.setItem(2, new ItemStack(Items.OAK_PLANKS, 3));
        boolean ok = mob.grid.place(2, Direction.EAST);
        helper.assertTrue(ok, "設置成功: " + mob.grid.getLastFailure());
        helper.assertBlockPresent(Blocks.OAK_PLANKS, START.east());
        helper.assertTrue(mob.inventory.getItem(2).getCount() == 2, "1 個消費");
        helper.assertTrue(mob.energy.getEnergyStored() == 10_000 - GridActionCost.PLACE.cost(), "設置コスト");

        boolean again = mob.grid.place(2, Direction.EAST);
        helper.assertTrue(!again && "blocked".equals(mob.grid.getLastFailure()), "埋まっている場所には置けない");
        helper.assertTrue(!mob.grid.place(5, Direction.WEST) && "not_a_block".equals(mob.grid.getLastFailure()), "空スロット");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void refuelBurnsCoalWithoutOverflow(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 0);
        mob.inventory.setItem(0, new ItemStack(Items.COAL, 10));
        int gained = mob.grid.refuel(0, 2);
        helper.assertTrue(gained == 32_000, "石炭 2 個 = 32,000 FE: " + gained);
        helper.assertTrue(mob.inventory.getItem(0).getCount() == 8, "2 個消費");

        int rest = mob.grid.refuel(0, Integer.MAX_VALUE);
        helper.assertTrue(rest == 64_000 && mob.energy.getEnergyStored() == 96_000, "溢れる分（7 個目）は燃やさない: " + rest);
        helper.assertTrue(mob.inventory.getItem(0).getCount() == 4, "残り 4 個");

        mob.inventory.setItem(1, new ItemStack(Items.DIRT, 5));
        helper.assertTrue(mob.grid.refuel(1, 5) == 0 && "not_fuel".equals(mob.grid.getLastFailure()), "燃料でないものは拒否");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void energyCapabilityAcceptsExternalPower(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 0);
        IEnergyStorage cap = mob.getCapability(Capabilities.EnergyStorage.ENTITY, null);
        helper.assertTrue(cap != null, "Lua 制御モブは FE 受電口を公開する");
        helper.assertTrue(cap.receiveEnergy(5_000, false) == 1_000, "受電レートは 1,000 FE/回");
        helper.assertTrue(mob.getSyncedEnergy() == 1_000, "同期値へ反映");
        helper.succeed();
    }

    // ==========================================
    // AI 調停・永続化
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void gridLockSuspendsMachineMoveUntilReleased(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        boolean noGravityBefore = mob.isNoGravity();
        mob.brain.blackboard().set(BehaviorTree.DESTINATION, helper.absolutePos(new BlockPos(5, 2, 5)));

        mob.grid.lock();
        helper.assertTrue(!mob.brain.blackboard().has(BehaviorTree.DESTINATION), "ロック時に目的地（黒板の destination）を破棄");
        helper.assertTrue(mob.isGridLocked() && mob.isNoGravity(), "ロック中は重力なし");

        helper.runAfterDelay(10, () -> {
            helper.assertTrue(cellOf(helper, mob).equals(START), "ロック中は AI で動かない");
            mob.grid.release();
            helper.assertTrue(!mob.isGridLocked(), "解除");
            helper.assertTrue(mob.isNoGravity() == noGravityBefore, "重力設定を元に戻す");
            helper.succeed();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void programResetAbortsMotionButKeepsAnchor(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        CompletableFuture<Boolean> f = mob.grid.requestMove(Direction.NORTH);
        helper.runAfterDelay(2, () -> {
            mob.resetForProgram(); // プログラム停止・再起動時に呼ばれる
            assertDone(helper, f, false, "aborted move");
            helper.assertTrue(mob.isGridLocked(), "アンカーは維持");
            helper.assertTrue(cellOf(helper, mob).equals(START), "移動元セルへ戻る");
            helper.assertTrue(!mob.grid.isBusy(), "動作はクリア");
            helper.succeed();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void gridStateAndEnergySurviveSaveLoad(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.WEST, 12_345);
        mob.grid.lock();
        CompoundTag tag = mob.saveWithoutId(new CompoundTag());

        CustomBioMobEntity copy = ModRegistries.CUSTOM_BIO_MOB.get().create(helper.getLevel());
        helper.assertTrue(copy != null, "エンティティ生成");
        copy.load(tag);
        helper.assertTrue(copy.isGridLocked() && copy.grid.isLocked(), "ロック状態を復元");
        helper.assertTrue(copy.grid.getFacing() == Direction.WEST, "向きを復元: " + copy.grid.getFacing());
        helper.assertTrue(copy.energy.getEnergyStored() == 12_345, "エネルギーを復元");
        helper.assertTrue(copy.isNoGravity(), "ロック中の無重力を復元");
        helper.assertTrue(copy.inventory.getContainerSize() == 18, "Lua 制御モブのインベントリは最低 18");
        helper.succeed();
    }

    // ==========================================
    // Lua 経由の統合
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void luaProgramDrivesGridMovement(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        mob.inventory.setItem(0, new ItemStack(Items.COAL, 1));
        String code = """
                assert(mob.isMechanical(), "mechanical")
                assert(Direction.FRONT == "front", "Direction 定数")
                assert(mob.getItemCount(1) == 1, "石炭 1 個")
                assert(mob.refuel(1) == 16000, "refuel")
                assert(type(mob.getLastGridError()) == "string", "Java の String は Lua の string として返る")
                assert(mob.forward(), "forward: " .. tostring(mob.getLastGridError()))
                assert(mob.turnRight(), "turnRight")
                assert(mob.getFacing() == "east", "facing " .. mob.getFacing())
                assert(mob.forward(), "forward2")
                assert(mob.getItemDetail(1) == nil, "石炭は消費済み")
                assert(not mob.dig(1, 2, "sideways"), "不明な方向は失敗")
                print("grid lua ok")
                while true do system.sleep(1000) end
                """;
        mob.vm.startCode(code, "grid_test.lua");

        helper.succeedWhen(() -> {
            String err = mob.getPersistentData().getString("LastError");
            if (!err.isEmpty()) helper.fail("Lua エラー: " + err);
            helper.assertTrue(cellOf(helper, mob).equals(START.north().east()), "北→東へ 1 マスずつ: " + cellOf(helper, mob));
            helper.assertTrue(mob.grid.getFacing() == Direction.EAST, "東向き");
            helper.assertTrue(!mob.grid.isBusy(), "動作完了");
            helper.assertTrue(mob.energy.getEnergyStored() == 10_000 + 16_000 - 2 * GridActionCost.MOVE.cost() - GridActionCost.TURN.cost(), "コスト集計");
            mob.vm.stopProgram();
        });
    }

    /**
     * PE-0 の再確認（移行台帳）: {@code mob.refuel} / {@code mob.transferTo} の個数を省略・明示の両方で呼べる。
     * 旧記録では数値の {@code count} を渡すと引数の変換エラーになっていた。
     */
    @GameTest(template = TEMPLATE, timeoutTicks = 1200)
    public static void luaRefuelAndTransferAcceptOmittedAndExplicitCount(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 0);
        mob.inventory.setItem(0, new ItemStack(Items.COAL, 3));
        mob.inventory.setItem(2, new ItemStack(Items.COBBLESTONE, 10));
        String code = """
                local ok, r = pcall(function() return mob.refuel(1, 1) end)
                refuelExplicit = ok and r or ("error: " .. tostring(r))
                ok, r = pcall(function() return mob.refuel(1) end)
                refuelOmitted = ok and r or ("error: " .. tostring(r))
                ok, r = pcall(function() return mob.transferTo(3, 4, 4) end)
                transferExplicit = ok and r or ("error: " .. tostring(r))
                ok, r = pcall(function() return mob.transferTo(3, 5) end)
                transferOmitted = ok and r or ("error: " .. tostring(r))
                done = true
                while true do system.sleep(1000) end
                """;
        mob.vm.startCode(code, "count_test.lua");
        helper.succeedWhen(() -> {
            helper.assertTrue(mob.vm.globals != null && mob.vm.globals.get("done").toboolean(), "Lua の実行が終わる: " + mob.getPersistentData().getString("LastError"));
            String explicit = mob.vm.globals.get("refuelExplicit").tojstring();
            String omitted = mob.vm.globals.get("refuelOmitted").tojstring();
            String tExplicit = mob.vm.globals.get("transferExplicit").tojstring();
            String tOmitted = mob.vm.globals.get("transferOmitted").tojstring();
            helper.assertTrue(explicit.equals("16000"), "refuel(1, 1) は石炭 1 個分: " + explicit);
            helper.assertTrue(omitted.equals("32000"), "refuel(1) は残り 2 個分: " + omitted);
            helper.assertTrue(tExplicit.equals("4"), "transferTo(3, 4, 4) は 4 個: " + tExplicit);
            helper.assertTrue(tOmitted.equals("6"), "transferTo(3, 5) は残り 6 個: " + tOmitted);
            mob.vm.stopProgram();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void luaMoveToReleasesGridForAi(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnMechanical(helper, Direction.NORTH, 10_000);
        BlockPos target = helper.absolutePos(START.north());
        String code = "mob.forward()\n"
                + "mob.moveTo(" + target.getX() + ", " + target.getY() + ", " + target.getZ() + ")\n"
                + "done = true\n"
                + "while true do system.sleep(1000) end\n";
        mob.vm.startCode(code, "release_test.lua");

        helper.succeedWhen(() -> {
            String err = mob.getPersistentData().getString("LastError");
            if (!err.isEmpty()) helper.fail("Lua エラー: " + err);
            helper.assertTrue(target.equals(mob.brain.blackboard().block(BehaviorTree.DESTINATION)), "moveTo が黒板の destination に入る");
            helper.assertTrue(!mob.isGridLocked(), "moveTo（AI 系 API）でグリッドモードを抜ける");
            helper.assertTrue(!mob.isNoGravity(), "重力が戻る");
            mob.vm.stopProgram();
        });
    }
}
