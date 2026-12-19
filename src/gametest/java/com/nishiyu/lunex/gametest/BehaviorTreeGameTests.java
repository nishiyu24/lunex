package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.BtActions;
import com.nishiyu.lunex.bio.entity.bt.BtConditions;
import com.nishiyu.lunex.bio.entity.bt.BtNodes;
import com.nishiyu.lunex.bio.entity.bt.BtSensing;
import com.nishiyu.lunex.bio.entity.bt.Stage;
import com.nishiyu.lunex.bio.entity.bt.TreeSpec;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

import static com.nishiyu.lunex.gametest.BioMobBehaviorGameTests.spawn;

/**
 * ビヘイビアツリー（COMPILATION_SPEC §10.5 PT・決定 LM）のワールド上テスト。
 * <ul>
 *   <li>段の割り込み: 敵が来たら伐採を中断し（掘りかけは元に戻る）、敵がいなくなったら伐採に戻る</li>
 *   <li>そばにいるプレイヤーへの追従は、仕事（伐採）を妨げない</li>
 *   <li>プログラムの再起動はビヘイビアの木を残す（旧実装は Goal を全部消し、mechanical の移動が止まっていた）</li>
 *   <li>実行中の枝が設定画面へ同期される・旧 NBT（素のビヘイビアキー）から木が組まれる</li>
 * </ul>
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class BehaviorTreeGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos CENTER = new BlockPos(3, 2, 3);

    private static String path(CustomBioMobEntity mob) {
        return mob.brain.runningPath();
    }

    // ==========================================
    // 段の割り込み
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 900)
    public static void combatInterruptsWorkAndWorkResumes(GameTestHelper helper) {
        BlockPos log = new BlockPos(1, 2, 4);
        helper.setBlock(log, Blocks.OAK_LOG);
        CustomBioMobEntity mob = spawn(helper, new BlockPos(1, 2, 2), List.of(), List.of("fighter", "lumberjack"), 9);
        Husk[] husk = new Husk[1];
        helper.startSequence()
                // 伐採を始め、掘りかけの状態にする
                .thenWaitUntil(() -> {
                    helper.assertTrue(mob.fakePlayerContext.miningProgress() > 0.1F, "掘り始める: " + path(mob));
                    helper.assertTrue(path(mob).contains("WORK") && path(mob).endsWith("mine"), "実行中の枝: " + path(mob));
                })
                .thenExecute(() -> husk[0] = helper.spawnWithNoFreeWill(EntityType.HUSK, new BlockPos(5, 2, 2)))
                // 敵が見えたら戦闘の段が伐採を中断する。掘りかけは元に戻る（中断時の stop が呼ばれる）
                .thenWaitUntil(() -> helper.assertTrue(path(mob).contains("COMBAT"), "戦闘に切り替わる: " + path(mob)))
                .thenExecute(() -> {
                    helper.assertTrue(mob.fakePlayerContext.miningPos() == null && mob.fakePlayerContext.miningProgress() == 0F,
                            "中断で掘りかけを戻す: " + mob.fakePlayerContext.miningProgress());
                    helper.assertTrue(!helper.getBlockState(log).isAir(), "原木はまだ残っている");
                    helper.assertTrue(mob.getTarget() == husk[0], "攻撃中はバニラの攻撃対象にも入る");
                })
                .thenWaitUntil(() -> helper.assertTrue(husk[0].getHealth() < husk[0].getMaxHealth(), "敵を攻撃する"))
                .thenExecute(() -> husk[0].discard())
                // 敵がいなくなったら伐採に戻り、最後まで壊す
                .thenWaitUntil(() -> helper.assertTrue(helper.getBlockState(log).isAir(), "伐採に戻って壊し切る: " + path(mob)))
                .thenExecute(() -> {
                    helper.assertTrue(mob.getTarget() == null, "攻撃対象を外す");
                    helper.assertTrue(mob.brain.errorCount() == 0, "木のエラーなし");
                    mob.discard();
                })
                .thenSucceed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void lumberjackFinishesALogWhileFollowingAPlayer(GameTestHelper helper) {
        // 旧 FollowPlayer はプレイヤーが近くにいる限り移動を握り続け、そばの原木でも伐採が動けなかった。
        // 木では WORK 段が FOLLOW 段より上にあり、仕事がある間は追従に移動を奪われない
        CustomBioMobEntity mob = spawn(helper, new BlockPos(1, 2, 1), List.of(), List.of("follower", "lumberjack"), 9);
        @SuppressWarnings("removal")
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        Vec3 p = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 2, 5)));
        player.teleportTo(p.x, p.y, p.z);
        BlockPos log = new BlockPos(1, 2, 4);
        helper.setBlock(log, Blocks.OAK_LOG);
        helper.succeedWhen(() -> {
            helper.assertTrue(helper.getBlockState(log).isAir(), "プレイヤーのそばの原木を壊し切る: " + path(mob));
            helper.getLevel().getServer().getPlayerList().remove(player);
            mob.discard();
        });
    }

    // ==========================================
    // 軽量化（実行中の枝の表示・探索の位相）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void runningPathIsRebuiltOnlyWhenTheBranchChanges(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, CENTER, List.of(), List.of("wait"), 0);
        // 条件 in_water は毎 tick 評価され（開始・終了をくり返し）ても、実行中の枝（idle）は変わらない
        mob.brain.setScriptTree(BtNodes.priority(
                BtNodes.sequence(BtConditions.IN_WATER.with(), BtActions.WAIT.with("ticks", 0)),
                BtActions.WAIT.with("ticks", 0).named("idle")), false);
        String[] shown = new String[1];
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(path(mob).endsWith("idle"), "実行中の枝: " + path(mob)))
                .thenExecute(() -> {
                    shown[0] = path(mob);
                    helper.assertTrue(mob.getSyncedRunningPath().equals(shown[0]), "同期値: " + mob.getSyncedRunningPath());
                })
                .thenIdle(20)
                .thenExecute(() -> {
                    helper.assertTrue(path(mob) == shown[0], "枝が変わらない間は文字列を作り直さない（同じインスタンス）");
                    mob.brain.clearScriptTree();
                    helper.assertTrue(path(mob).isEmpty() && mob.getSyncedRunningPath().isEmpty(),
                            "木を外すと同期値も空になる: " + mob.getSyncedRunningPath());
                    mob.discard();
                })
                .thenSucceed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void mobsLoadedTogetherScanOnDifferentTicks(GameTestHelper helper) {
        java.util.Set<Integer> phases = new java.util.HashSet<>();
        List<CustomBioMobEntity> mobs = new java.util.ArrayList<>();
        for (int i = 0; i < BtSensing.SEARCH_INTERVAL; i++) {
            CustomBioMobEntity mob = spawn(helper, new BlockPos(i % 7, 2, i / 7), List.of(), List.of("fighter"), 0);
            mobs.add(mob);
            phases.add(BtSensing.nextScan(mob, mob.tickCount, BtSensing.SEARCH_INTERVAL));
        }
        helper.assertTrue(phases.size() == BtSensing.SEARCH_INTERVAL,
                "同じ tick に現れた 20 体の初回の探索は 20 個の別々の tick: " + phases.size());
        mobs.forEach(CustomBioMobEntity::discard);
        helper.succeed();
    }

    // Lua の mob.setTree・黒板の読み書きは PL-6b で廃止した（個別プログラムは Lunex Script。木は共有 AI の setAi）。
    // SCRIPT 段そのものは Java から載せる試験（上の試験・BioMobBehaviorGameTests）が確かめる。プログラムの再起動で SCRIPT 段が外れることは
    // MobScriptGameTests

    // ==========================================
    // 旧 NBT・段の並び
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void legacyNbtBuildsTreesInStageOrder(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, CENTER, List.of(), List.of("wait"), 0);
        CompoundTag tag = mob.saveWithoutId(new CompoundTag());
        // 旧形式: 名前空間の無いビヘイビアキー。選んだ順（follower → lumberjack → fighter）に関係なく、段の順に並ぶ
        ListTag behaviors = new ListTag();
        behaviors.add(StringTag.valueOf("follower"));
        behaviors.add(StringTag.valueOf("lumberjack"));
        behaviors.add(StringTag.valueOf("fighter"));
        behaviors.add(StringTag.valueOf("torch_placing"));
        tag.put("Behaviors", behaviors);
        mob.load(tag);

        TreeSpec root = mob.brain.rootSpec();
        helper.assertTrue(root != null && root.node().equals(BtNodes.PRIORITY.id()), "根は priority: " + root);
        List<String> stages = root.children().stream().map(TreeSpec::label).toList();
        helper.assertTrue(stages.equals(List.of(Stage.COMBAT.name(), Stage.WORK.name(), Stage.FOLLOW.name())), "段の順: " + stages);
        helper.assertTrue(root.children().get(1).children().get(0).label().equals("lumberjack"), "段の中はビヘイビア名");
        BioMobBehaviorGameTests.assertOnlyTreeGoals(helper, mob);

        // 同じ NBT をもう一度読んでも木は同じ（重複しない）
        CustomBioMobEntity copy = ModRegistries.CUSTOM_BIO_MOB.get().create(helper.getLevel());
        helper.assertTrue(copy != null, "エンティティ生成");
        copy.load(mob.saveWithoutId(new CompoundTag()));
        helper.assertTrue(java.util.Objects.equals(copy.brain.rootSpec(), root), "保存 → 読込で同じ木");
        mob.discard();
        helper.succeed();
    }
}
