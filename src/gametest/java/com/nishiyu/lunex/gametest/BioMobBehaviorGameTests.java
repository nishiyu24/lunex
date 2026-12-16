package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.api.bio.EntitySystemAPI;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.BehaviorTreeRunner;
import com.nishiyu.lunex.bio.entity.bt.BlockSearch;
import com.nishiyu.lunex.bio.entity.bt.TreeSpec;
import com.nishiyu.lunex.bio.entity.traits.TraitRegistry;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.lua.ServerProgramData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.*;

import static com.nishiyu.lunex.bio.entity.bt.BtActions.*;
import static com.nishiyu.lunex.bio.entity.bt.BtConditions.*;
import static com.nishiyu.lunex.bio.entity.bt.BtNodes.*;

/**
 * BioMob の安定化（COMPILATION_SPEC.md §10.5 PB）のワールド上テスト。
 * <ul>
 *   <li>全ビヘイビア（20 種）の「生成 → 200 tick → 保存 → 読込 → 200 tick」が例外・木のエラーなしで通り、読込後も同じ木になる</li>
 *   <li>保存・読込を繰り返しても traits / behaviors / abilities が重複しない</li>
 *   <li>Lua 実行中のモブを除去すると VM スレッド・タイマースレッドが残らない（決定 LI）</li>
 *   <li>代表動作（follower / wander の葉 / collector / farming）</li>
 * </ul>
 * テンプレート {@code lunex:grid_floor}（7×6×7 の石床。床は相対 y=1）。実行: {@code ./gradlew runGameTestServer}
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class BioMobBehaviorGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos CENTER = new BlockPos(3, 2, 3);
    private static final int RUN_TICKS = 200;

    // ==========================================
    // ヘルパー
    // ==========================================

    /** 特性・ビヘイビアは名前空間を省いたキー（{@code "wander"} → {@code lunex:wander}）で指定する。 */
    static CustomBioMobEntity spawn(GameTestHelper helper, BlockPos rel, List<String> traits, List<String> behaviors, int inventorySize) {
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), new Vec3(rel.getX() + 0.5, rel.getY(), rel.getZ() + 0.5));
        List<ResourceLocation> traitIds = ids(traits);
        mob.initializeMob(traitIds, List.of(), ids(behaviors), inventorySize, BioMobGenerator.calculateStatus(Map.of(), traitIds));
        return mob;
    }

    static List<ResourceLocation> ids(List<String> keys) {
        return keys.stream().map(ModRegistries::parseId).toList();
    }

    /** 保存して元を除去し、同じ UUID の新しいエンティティとして読み込み直す（チャンクの再読込に相当）。 */
    static CustomBioMobEntity reload(GameTestHelper helper, CustomBioMobEntity mob) {
        CompoundTag tag = mob.saveWithoutId(new CompoundTag());
        mob.discard();
        CustomBioMobEntity copy = ModRegistries.CUSTOM_BIO_MOB.get().create(helper.getLevel());
        helper.assertTrue(copy != null, "エンティティ生成");
        copy.load(tag);
        helper.assertTrue(helper.getLevel().addFreshEntity(copy), "読み込み直したモブをワールドへ追加");
        return copy;
    }

    /** モブの Goal は FloatGoal と BehaviorTreeRunner だけ（PT・決定 LM）。 */
    static void assertOnlyTreeGoals(GameTestHelper helper, CustomBioMobEntity mob) {
        helper.assertTrue(mob.goalSelector.getAvailableGoals().size() == 2, "Goal は 2 つ: " + mob.goalSelector.getAvailableGoals().size());
        helper.assertTrue(mob.goalSelector.getAvailableGoals().stream().anyMatch(w -> w.getGoal() instanceof BehaviorTreeRunner), "BehaviorTreeRunner");
        helper.assertTrue(mob.targetSelector.getAvailableGoals().isEmpty(), "攻撃対象の Goal は無い（木の葉が選ぶ）");
    }

    // ==========================================
    // 全ビヘイビアの生成・保存/読込・連続稼働（PB-1）
    // ==========================================

    @GameTestGenerator
    public static Collection<TestFunction> everyBehaviorSurvivesSpawnSaveLoad() {
        List<TestFunction> tests = new ArrayList<>();
        for (BehaviorSpec.Entry def : BehaviorSpec.all()) {
            if (!def.id().getNamespace().equals(Lunex.MODID)) continue; // アドオンの宣言は LedgerAddonGameTests で扱う
            String key = def.id().getPath();
            tests.add(new TestFunction("defaultBatch", "biomobbehaviorgametests.lifecycle_" + key, Lunex.MODID + ":" + TEMPLATE,
                    RUN_TICKS * 2 + 60, 0L, true, helper -> runLifecycle(helper, key)));
        }
        return tests;
    }

    private static void runLifecycle(GameTestHelper helper, String behavior) {
        CustomBioMobEntity mob = spawn(helper, CENTER, List.of(), List.of(behavior), 9);
        assertOnlyTreeGoals(helper, mob);
        TreeSpec tree = mob.brain.rootSpec();
        if (!behavior.equals("wait")) helper.assertTrue(mob.brain.hasTree(), behavior + ": 木が組まれる");

        helper.runAfterDelay(RUN_TICKS, () -> {
            helper.assertTrue(mob.brain.errorCount() == 0, behavior + ": 稼働中の木のエラー " + mob.brain.errorCount());
            if (!mob.isAlive()) {
                helper.succeed(); // 自爆型などで消えた場合は、ここまで例外なく動いたことで良しとする
                return;
            }
            CustomBioMobEntity copy = reload(helper, mob);
            helper.assertTrue(copy.behaviors.equals(ids(List.of(behavior))), behavior + ": 読込後のビヘイビア " + copy.behaviors);
            helper.assertTrue(Objects.equals(copy.brain.rootSpec(), tree), behavior + ": 読込後も同じ木");
            assertOnlyTreeGoals(helper, copy);
            helper.runAfterDelay(RUN_TICKS, () -> {
                helper.assertTrue(copy.brain.errorCount() == 0, behavior + ": 読込後の木のエラー " + copy.brain.errorCount());
                copy.discard();
                helper.succeed();
            });
        });
    }

    // ==========================================
    // 永続化の往復（PB-1）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void repeatedLoadDoesNotDuplicateState(GameTestHelper helper) {
        ResourceLocation trait = TraitRegistry.all().get(0).id();
        CustomBioMobEntity mob = spawn(helper, CENTER, List.of(trait.toString()), List.of("follower", "wander"), 0);
        mob.abilities.add("test_ability");
        CompoundTag tag = mob.saveWithoutId(new CompoundTag());

        mob.load(tag);
        mob.load(tag);
        helper.assertTrue(mob.traits.equals(Set.of(trait)), "traits: " + mob.traits);
        helper.assertTrue(mob.behaviors.equals(ids(List.of("follower", "wander"))), "behaviors: " + mob.behaviors);
        helper.assertTrue(mob.abilities.equals(Set.of("test_ability")), "abilities は保存・復元される: " + mob.abilities);

        CustomBioMobEntity copy = ModRegistries.CUSTOM_BIO_MOB.get().create(helper.getLevel());
        helper.assertTrue(copy != null, "エンティティ生成");
        copy.load(mob.saveWithoutId(new CompoundTag()));
        copy.load(copy.saveWithoutId(new CompoundTag()));
        helper.assertTrue(copy.behaviors.equals(ids(List.of("follower", "wander"))), "2 回往復後の behaviors: " + copy.behaviors);
        helper.assertTrue(copy.abilities.equals(Set.of("test_ability")), "2 回往復後の abilities: " + copy.abilities);
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void unknownBehaviorIsSkippedNotCrashing(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, CENTER, List.of(), List.of("wander"), 0);
        TreeSpec wanderOnly = mob.brain.rootSpec();
        CompoundTag tag = mob.saveWithoutId(new CompoundTag());
        net.minecraft.nbt.ListTag behaviors = new net.minecraft.nbt.ListTag();
        behaviors.add(net.minecraft.nbt.StringTag.valueOf("removed_behavior"));
        behaviors.add(net.minecraft.nbt.StringTag.valueOf("wander"));
        tag.put("Behaviors", behaviors);
        mob.load(tag); // 未登録のビヘイビアは WARN を出して無視し、読み込み自体は成功する
        helper.assertTrue(Objects.equals(mob.brain.rootSpec(), wanderOnly), "wander の木だけが組まれる: " + mob.brain.rootSpec());
        helper.succeed();
    }

    // ==========================================
    // 木の検証と安全側の失敗（決定 LH）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void invalidTreesFailClosed(GameTestHelper helper) {
        // Lua からの木は mob.setTree の時点で LuaError にする（LedgerAddonGameTests）。ここでは検証を通さずに Java から直接
        // 載せた不正な木でも、モブが壊れず、組み立てられない木だけを外す（ビヘイビアの木は残す）ことを確かめる
        CustomBioMobEntity mob = spawn(helper, CENTER, List.of(), List.of("wander"), 0);
        TreeSpec before = mob.brain.rootSpec();
        mob.brain.setScriptTree(sequence(ENTITY_NEAR.with("type", "minecraft:no_such_mob")), false);
        helper.assertTrue(mob.brain.errorCount() == 1, "組み立ての失敗を数える: " + mob.brain.errorCount());
        helper.assertTrue(!mob.brain.hasScriptTree(), "組み立てられない Lua の木は外す");
        helper.assertTrue(Objects.equals(mob.brain.rootSpec(), before), "ビヘイビアの木は動かし続ける");

        // near の distance は省略可能（0 = 操作可能距離）
        mob.brain.blackboard().set("spot", helper.absolutePos(CENTER.north()));
        mob.brain.setScriptTree(sequence(NEAR.with("key", "spot"), WAIT.with("ticks", 0)), true);
        helper.runAfterDelay(10, () -> {
            helper.assertTrue(mob.brain.runningPath().endsWith("wait"), "near（既定の距離）が成り立ち wait に進む: " + mob.brain.runningPath());
            helper.assertTrue(mob.brain.errorCount() == 1, "実行時のエラーは増えない");
            mob.discard();
            helper.succeed();
        });
    }

    // ==========================================
    // ブロック探索の分割（PB-4）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void blockSearchIsSplitAndNearestFirst(GameTestHelper helper) {
        helper.setBlock(new BlockPos(5, 2, 5), Blocks.GOLD_BLOCK);
        helper.setBlock(new BlockPos(4, 2, 3), Blocks.GOLD_BLOCK);
        BlockPos center = helper.absolutePos(CENTER);

        BlockSearch search = BlockSearch.forBlock(center, BlockSearch.MAX_RADIUS, BlockSearch.MAX_RADIUS, Blocks.GOLD_BLOCK);
        helper.assertTrue(!search.step(helper.getLevel(), 1), "予算 1 では 1 回で終わらない");
        search.runToCompletion(helper.getLevel());
        List<BlockPos> found = search.results();
        helper.assertTrue(found.size() >= 2, "金ブロック 2 つを見つける: " + found);
        helper.assertTrue(found.get(0).equals(helper.absolutePos(new BlockPos(4, 2, 3))), "近い順: " + found);
        helper.assertTrue(search.skippedSections() > 0, "対象を含まないセクションはパレットで飛ばす");
        helper.assertTrue(search.scannedBlocks() < 33 * 33 * 33, "全ブロックは走査しない: " + search.scannedBlocks());
        helper.succeed();
    }

    // ==========================================
    // VM の寿命（PB-1・決定 LI）
    // ==========================================

    private static CustomBioMobEntity spawnLua(GameTestHelper helper, String code) {
        CustomBioMobEntity mob = spawn(helper, CENTER, List.of(), List.of("mechanical"), 0);
        mob.energy.setStored(10_000);
        mob.vm.startCode(code, "lifetime_test.lua");
        return mob;
    }

    // スレッドの終了は実時間（待機の 50ms 周期）で起きる。GameTest サーバーは tick を詰めて進めるため、tick 数に余裕を持たせる
    // （旧実装の不具合＝永久に待ち続ける、は余裕を持たせても検出できる）
    @GameTest(template = TEMPLATE, timeoutTicks = 1200)
    public static void discardStopsVmAndTimerThreads(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnLua(helper, "system.startTimer(50, 'ping')\n");
        EntitySystemAPI[] api = new EntitySystemAPI[1];
        helper.runAfterDelay(20, () -> {
            api[0] = mob.vm.systemApi();
            helper.assertTrue(mob.vm.isRunning, "VM は動いている: " + mob.getPersistentData().getString("LastError"));
            helper.assertTrue(api[0] != null && api[0].liveTimerThreads() == 1, "タイマースレッドが 1 本");
            mob.discard();
            helper.succeedWhen(() -> {
                helper.assertTrue(!mob.vm.isRunning, "除去で VM が止まる");
                helper.assertTrue(!mob.vm.hasActiveThread(), "VM スレッドが終了している");
                helper.assertTrue(api[0].liveTimerThreads() == 0, "タイマースレッドが終了している: " + api[0].liveTimerThreads());
            });
        });
    }

    // スレッドの終了は実時間（待機の 50ms 周期）で起きる。GameTest サーバーは tick を詰めて進めるため、tick 数に余裕を持たせる
    // （旧実装の不具合＝永久に待ち続ける、は余裕を持たせても検出できる）
    @GameTest(template = TEMPLATE, timeoutTicks = 1200)
    public static void discardReleasesThreadWaitingForMainThread(GameTestHelper helper) {
        // メインスレッド呼び出し（getItemCount）を繰り返す。除去後はモブが tick せず要求が処理されないため、
        // 旧実装では future.get() で永久に待っていた。
        // （メインスレッドを経由しない純 Lua の無限ループは割り込めない。tick 駆動ランタイムの P3 で扱う）
        CustomBioMobEntity mob = spawnLua(helper, "while true do mob.getItemCount(1) end\n");
        helper.runAfterDelay(20, () -> {
            helper.assertTrue(mob.vm.hasActiveThread(), "VM スレッドが動いている");
            mob.discard();
            helper.succeedWhen(() -> helper.assertTrue(!mob.vm.hasActiveThread(), "待機中のスレッドも解放される"));
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void luaErrorIsRecordedOnMainThread(GameTestHelper helper) {
        CustomBioMobEntity mob = spawnLua(helper, "error('pb boom')\n");
        helper.succeedWhen(() -> {
            String err = mob.getPersistentData().getString("LastError");
            helper.assertTrue(err.contains("pb boom"), "LastError はモブの tick で記録される: '" + err + "'");
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void reloadRestartsProgramOnceAfterJoin(GameTestHelper helper) {
        String ws = "lunex_gametest_autostart";
        ServerProgramData.getPrograms(ws).put("auto.lua", "system.startTimer(50, 'ping')\n");
        ServerProgramData.save(ws);

        CustomBioMobEntity mob = spawn(helper, CENTER, List.of(), List.of("mechanical"), 0);
        mob.workspaceId = ws;
        mob.programName = "auto.lua";
        mob.vm.startCode(ServerProgramData.getPrograms(ws).get("auto.lua"), "auto.lua");

        helper.runAfterDelay(20, () -> {
            helper.assertTrue(mob.vm.isRunning, "元のモブで実行中");
            CompoundTag tag = mob.saveWithoutId(new CompoundTag());
            helper.assertTrue(tag.getBoolean("WasRunning"), "実行中フラグを保存");
            mob.discard();

            CustomBioMobEntity copy = ModRegistries.CUSTOM_BIO_MOB.get().create(helper.getLevel());
            helper.assertTrue(copy != null, "エンティティ生成");
            copy.load(tag);
            helper.assertTrue(!copy.vm.isRunning, "読込処理中には VM を起動しない");
            helper.assertTrue(helper.getLevel().addFreshEntity(copy), "ワールドへ追加");

            helper.succeedWhen(() -> {
                helper.assertTrue(copy.vm.isRunning, "ワールド参加後に再開: " + copy.getPersistentData().getString("LastError"));
                helper.assertTrue(!mob.vm.hasActiveThread(), "元のモブの VM は止まっている");
                EntitySystemAPI api = copy.vm.systemApi();
                helper.assertTrue(api != null && api.liveTimerThreads() == 1, "タイマーは 1 本だけ（重複起動しない）");
                CompoundTag again = copy.saveWithoutId(new CompoundTag());
                copy.vm.stopProgram();
                helper.assertTrue(again.getBoolean("WasRunning"), "再開後も実行中として保存");
                helper.assertTrue(!copy.saveWithoutId(new CompoundTag()).getBoolean("WasRunning"), "停止後は自動再開しない");
                copy.discard();
                ServerProgramData.getPrograms(ws).clear();
                ServerProgramData.save(ws);
            });
        });
    }

    // ==========================================
    // 代表動作（PB-1）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    @SuppressWarnings("removal")
    public static void followerApproachesPlayer(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, new BlockPos(1, 2, 1), List.of(), List.of("follower"), 0);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        Vec3 p = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(5, 2, 5)));
        player.teleportTo(helper.getLevel(), p.x, p.y, p.z, 0, 0);
        double start = mob.distanceTo(player);
        helper.succeedWhen(() -> {
            double now = mob.distanceTo(player);
            helper.assertTrue(now < 3.5 && now < start - 1.0, "プレイヤーへ近づく: " + start + " → " + now);
            helper.getLevel().getServer().getPlayerList().remove(player);
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void wanderLeafMoves(GameTestHelper helper) {
        // ビヘイビア wander の歩き出しは確率的（平均 120 tick に 1 回。BehaviorScenarioGameTests で長めに確かめる）。
        // ここでは葉 wander を SCRIPT 段に載せ、他の段に塞がれず実際に動くことを確かめる
        CustomBioMobEntity mob = spawn(helper, CENTER, List.of(), List.of("wander"), 0);
        mob.brain.setScriptTree(loop(0, com.nishiyu.lunex.bio.entity.bt.BtActions.WANDER.with("speed", 1.0, "radius", 4)), false);
        Vec3 start = mob.position();
        helper.succeedWhen(() -> {
            double moved = mob.position().distanceTo(start);
            helper.assertTrue(moved > 0.5, "移動する: " + moved);
            helper.assertTrue(mob.brain.errorCount() == 0, "木のエラーなし");
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void collectorPicksUpItem(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, new BlockPos(1, 2, 1), List.of(), List.of("collector"), 9);
        ItemEntity item = new ItemEntity(helper.getLevel(), 0, 0, 0, new ItemStack(Items.DIAMOND, 3));
        Vec3 p = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(5, 2, 5)));
        item.setPos(p);
        item.setDeltaMovement(Vec3.ZERO);
        item.setNeverPickUp();
        helper.getLevel().addFreshEntity(item);
        helper.succeedWhen(() -> {
            int count = 0;
            for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
                if (mob.inventory.getItem(i).is(Items.DIAMOND)) count += mob.inventory.getItem(i).getCount();
            }
            helper.assertTrue(count == 3, "ダイヤを 3 個拾う: " + count);
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void farmingBreaksWheat(GameTestHelper helper) {
        BlockPos wheat = new BlockPos(5, 2, 5);
        helper.setBlock(wheat.below(), Blocks.FARMLAND);
        helper.setBlock(wheat, Blocks.WHEAT);
        CustomBioMobEntity mob = spawn(helper, new BlockPos(1, 2, 1), List.of(), List.of("farming"), 9);
        helper.succeedWhen(() -> {
            helper.assertBlockNotPresent(Blocks.WHEAT, wheat);
            helper.assertTrue(mob.brain.errorCount() == 0, "木のエラーなし");
            mob.discard();
        });
    }
}
