package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.BtRunner;
import com.nishiyu.lunex.common.block.BioPrinterBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.script.ai.AiDefinition;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

import static com.nishiyu.lunex.gametest.BioMobBehaviorGameTests.spawn;

/**
 * 同梱の共有 AI の見本（COMPILATION_SPEC §10.5 PE-6。{@code data/lunex/lunex_ai/}）をワールドで確かめる。
 * <ul>
 *   <li>ボス（{@code lunex:boss}）: 体力 50% 以下で第 2 段階（技）に移り、回復しても戻らない</li>
 *   <li>NPC（{@code lunex:npc}）: 時刻で予定（仕事・自由・休む）を変え、それぞれの場所へ向かう。時刻を変えるので専用のバッチ</li>
 *   <li>メイド（{@code lunex:maid}）: 収穫を命令で止め・再開し、敵の割り込みの後に残りの収穫を続ける</li>
 *   <li>BioPrinter で選んだ共有 AI を、作ったモブに載せる</li>
 * </ul>
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class AiSamplesGameTests {

    private static final String TEMPLATE = "grid_floor";

    private static CustomBioMobEntity mob(GameTestHelper helper, BlockPos rel, String ai) {
        AiDefinition def = AiDefinitions.get(ai);
        helper.assertTrue(def != null && def.origin().equals(AiDefinition.DATAPACK), "同梱の定義 " + ai + ": " + AiDefinitions.problems());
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
        husk.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);
        husk.setHealth(200);
        return husk;
    }

    /** 実行中の枝の移り変わり（失敗の説明用。最初の 40 件と直近の 8 件）。 */
    private static final class Trace {
        private final CustomBioMobEntity mob;
        private final List<String> first = new java.util.ArrayList<>();
        private final java.util.ArrayDeque<String> recent = new java.util.ArrayDeque<>();
        private String last = "";
        private int tick;

        Trace(CustomBioMobEntity mob) {
            this.mob = mob;
        }

        void tick() {
            tick++;
            String now = mob.brain.runningPath() + " [" + mob.brain.activeLeaf() + "]";
            if (now.equals(last)) return;
            last = now;
            String line = tick + ": " + now;
            if (first.size() < 40) {
                first.add(line);
                return;
            }
            recent.add(line);
            if (recent.size() > 8) recent.removeFirst();
        }

        @Override
        public String toString() {
            return "\n  " + String.join("\n  ", first) + "\n  ...\n  " + String.join("\n  ", recent);
        }
    }

    private static double distance(GameTestHelper helper, CustomBioMobEntity mob, BlockPos rel) {
        return mob.position().distanceTo(Vec3.atBottomCenterOf(helper.absolutePos(rel)));
    }

    // ==========================================
    // ボス: 体力 50% で段階を変える
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void bossEntersPhaseTwoAtHalfHealth(GameTestHelper helper) {
        CustomBioMobEntity boss = mob(helper, new BlockPos(1, 2, 3), "lunex:boss");
        boss.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40);
        boss.setHealth(40);
        Husk husk = dummy(helper, new BlockPos(4, 2, 3));
        int[] stage = {0};
        int[] since = {0};
        boolean[] usedSkill = {false};
        // 被害から反応するまでの tick（1 回目: 殴り始める、2 回目: 第 2 段階の枝に入る）
        int[] reaction = {-1, -1};
        helper.onEachTick(() -> {
            since[0]++;
            if (stage[0] >= 2 && "skill".equals(boss.brain.activeLeaf())) usedSkill[0] = true;
            if (stage[0] == 1 && reaction[0] < 0 && "attack_melee".equals(boss.brain.activeLeaf())) reaction[0] = since[0];
            if (stage[0] == 2 && reaction[1] < 0 && inPath(boss, "enraged")) reaction[1] = since[0];
            switch (stage[0]) {
                case 0 -> {
                    if (boss.ai.isRunning() && inPath(boss, "guard")) {
                        // 80%: 第 1 段階のまま、攻撃してきた相手と戦う
                        helper.assertTrue(boss.hurt(helper.getLevel().damageSources().mobAttack(husk), 8), "被害を受ける");
                        stage[0] = 1;
                        since[0] = 0;
                    }
                }
                case 1 -> {
                    if (since[0] < 30 || !inPath(boss, "fight")) return;
                    helper.assertFalse(inPath(boss, "enraged"), "体力 80% は第 1 段階: " + boss.brain.runningPath());
                    helper.assertTrue("attack_melee".equals(boss.brain.activeLeaf()), "殴る: " + boss.brain.runningPath());
                    // 45%: 第 2 段階へ（無敵時間を待ってから）
                    if (boss.hurt(helper.getLevel().damageSources().mobAttack(husk), 14)) {
                        stage[0] = 2;
                        since[0] = 0;
                    }
                }
                case 2 -> {
                    if (!inPath(boss, "enraged")) return;
                    helper.assertTrue(boss.getHealth() <= 20, "50% 以下: " + boss.getHealth());
                    boss.setHealth(40); // 回復しても戻らないことを確かめる
                    stage[0] = 3;
                    since[0] = 0;
                }
                case 3 -> {
                    if (since[0] < 60) {
                        helper.assertTrue(inPath(boss, "enraged"), "回復しても第 2 段階のまま: " + boss.brain.runningPath());
                        return;
                    }
                    stage[0] = 4;
                }
                default -> {
                }
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 4, "段階 " + stage[0] + ": " + boss.ai.describe());
            helper.assertTrue(usedSkill[0], "第 2 段階で技を使う: " + boss.brain.runningPath());
            // 判断は約 1 tick 遅れ、bt.run の行動はさらに 1 tick 後に始まる（SCRIPT_LANGUAGE.md §5.5）
            helper.assertTrue(reaction[0] >= 0 && reaction[0] <= 3, "被害から殴り始めるまで " + reaction[0] + " tick");
            helper.assertTrue(reaction[1] >= 0 && reaction[1] <= 3, "被害から第 2 段階まで " + reaction[1] + " tick");
            Lunex.LOGGER.info("[AiSamples] boss reaction: hurt -> attack_melee {} ticks, hurt -> enraged {} ticks", reaction[0], reaction[1]);
        });
    }

    // ==========================================
    // NPC: 時刻で予定を変える
    // ==========================================

    private static void bed(GameTestHelper helper, BlockPos foot, Direction facing) {
        BlockState state = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, facing);
        helper.setBlock(foot, state.setValue(BedBlock.PART, BedPart.FOOT));
        helper.setBlock(foot.relative(facing), state.setValue(BedBlock.PART, BedPart.HEAD));
    }

    @GameTest(template = TEMPLATE, batch = "lunex_ai_clock", timeoutTicks = 900)
    public static void npcChangesItsScheduleWithTheTimeOfDay(GameTestHelper helper) {
        BlockPos composter = new BlockPos(1, 2, 1);
        BlockPos bed = new BlockPos(5, 2, 4);
        helper.setBlock(composter, Blocks.COMPOSTER);
        bed(helper, bed, Direction.SOUTH);
        CustomBioMobEntity npc = mob(helper, new BlockPos(3, 2, 3), "lunex:npc");
        ServerLevel level = helper.getLevel();
        long original = level.getDayTime();
        long day = original - Math.floorMod(original, 24000L);
        level.setDayTime(day + 2000); // 朝: 仕事
        int[] stage = {0};
        Trace trace = new Trace(npc);
        helper.onEachTick(() -> {
            trace.tick();
            switch (stage[0]) {
                case 0 -> {
                    if (inPath(npc, "work") && distance(helper, npc, composter) <= 3.5) {
                        level.setDayTime(day + 13000); // 夜: 休む
                        stage[0] = 1;
                    }
                }
                case 1 -> {
                    if (inPath(npc, "sleep") && distance(helper, npc, bed) <= 3.0) {
                        level.setDayTime(day + 10000); // 夕方: 歩き回る
                        stage[0] = 2;
                    }
                }
                case 2 -> {
                    if (inPath(npc, "free")) {
                        helper.assertFalse(inPath(npc, "sleep") || inPath(npc, "work"), npc.brain.runningPath());
                        level.setDayTime(original);
                        stage[0] = 3;
                    }
                }
                default -> {
                }
            }
        });
        helper.succeedWhen(() -> helper.assertTrue(stage[0] == 3, "段階 " + stage[0] + ": " + npc.brain.runningPath()
                + " 時刻 " + Math.floorMod(level.getDayTime(), 24000L) + trace));
    }

    // ==========================================
    // メイド: 命令と割り込みの後の作業復帰
    // ==========================================

    private static int pumpkins(GameTestHelper helper, List<BlockPos> at) {
        int n = 0;
        for (BlockPos p : at) if (helper.getBlockState(p).is(Blocks.PUMPKIN)) n++;
        return n;
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 1600)
    public static void maidResumesHarvestingAfterCommandsAndAnInterruption(GameTestHelper helper) {
        List<BlockPos> crops = List.of(new BlockPos(5, 2, 1), new BlockPos(5, 2, 5), new BlockPos(1, 2, 5));
        for (BlockPos p : crops) helper.setBlock(p, Blocks.PUMPKIN);
        CustomBioMobEntity maid = mob(helper, new BlockPos(1, 2, 1), "lunex:maid");
        int[] stage = {0};
        int[] since = {0};
        int[] kept = {-1};
        Husk[] husk = {null};
        Trace trace = new Trace(maid);
        helper.onEachTick(() -> {
            trace.tick();
            since[0]++;
            int left = pumpkins(helper, crops);
            switch (stage[0]) {
                case 0 -> {
                    if (left == 2) { // 1 つ収穫した
                        maid.ai.command("stay");
                        stage[0] = 1;
                        since[0] = 0;
                    }
                }
                case 1 -> {
                    if (!inPath(maid, "stay")) return;
                    if (kept[0] < 0) kept[0] = left;
                    helper.assertTrue(left == kept[0], "待機中は収穫しない: " + left);
                    if (since[0] >= 60) {
                        maid.ai.command("work");
                        stage[0] = 2;
                        since[0] = 0;
                    }
                }
                case 2 -> {
                    if (!inPath(maid, "work")) return;
                    husk[0] = dummy(helper, new BlockPos(3, 2, 3)); // 割り込み
                    stage[0] = 3;
                }
                case 3 -> {
                    if (!inPath(maid, "defend") || !"attack_melee".equals(maid.brain.activeLeaf())) return;
                    kept[0] = left;
                    stage[0] = 4;
                    since[0] = 0;
                }
                case 4 -> {
                    helper.assertTrue(left == kept[0], "戦っている間は収穫しない: " + left);
                    if (since[0] >= 40) {
                        husk[0].discard(); // 敵が去る
                        stage[0] = 5;
                    }
                }
                default -> {
                }
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 5, "段階 " + stage[0] + ": " + maid.brain.runningPath() + trace);
            helper.assertTrue(pumpkins(helper, crops) == 0, "残りも収穫する: " + pumpkins(helper, crops) + " / " + maid.brain.runningPath());
        });
    }

    /**
     * 仕事がない（カボチャがない）メイドは、探し直しの予約まで仕事の枝を始め直さず、見回しの枝で待つ（PE-6 で直した不具合の回帰試験）。
     * 直す前は、関数の結果を待つ 1 tick の間に仕事の枝が実行中に見え、2 tick ごとに評価とスクリプトの呼び出しが起きていた。
     */
    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void idleMaidDoesNotRetryItsWorkEveryTick(GameTestHelper helper) {
        CustomBioMobEntity maid = mob(helper, new BlockPos(3, 2, 3), "lunex:maid");
        int[] start = {-1};
        long[] passes = {0};
        helper.runAfterDelay(60, () -> {
            start[0] = maid.brain.evaluations();
            passes[0] = maid.ai.agent().conditionPasses();
        });
        helper.runAfterDelay(260, () -> {
            int evaluations = maid.brain.evaluations() - start[0];
            long scriptPasses = maid.ai.agent().conditionPasses() - passes[0];
            helper.assertTrue(maid.ai.isRunning(), maid.ai.describe());
            // 200 tick の間: 見回し（20〜40 tick）と探し直し（20 tick ごと）のたびに数回ずつ。2 tick ごとなら 100 回を超える
            // 参照実装（bioBrainEventDriven = false や LUNEX_BENCH_MODE=reference）では毎 tick 評価するので、評価の回数は数えない
            if (maid.brain.mode() == BtRunner.Mode.EVENT) {
                helper.assertTrue(evaluations <= 60, "評価 " + evaluations + " 回 / 200 tick: " + maid.brain.runningPath());
            }
            helper.assertTrue(scriptPasses <= 60, "スクリプトの区間 " + scriptPasses + " 回 / 200 tick");
            helper.succeed();
        });
    }

    // ==========================================
    // BioPrinter
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void bioPrinterPutsTheChosenAiOnThePrintedMob(GameTestHelper helper) {
        BlockPos at = new BlockPos(3, 2, 3);
        helper.setBlock(at, ModRegistries.BIO_PRINTER_BLOCK.get());
        BioPrinterBlockEntity printer = helper.getBlockEntity(at);
        var registries = helper.getLevel().registryAccess();
        CompoundTag tag = printer.saveWithoutMetadata(registries);
        tag.putInt("CurrentTotal", 100);
        tag.putInt("MaxMaterials", 100);
        tag.putFloat("FailureRate", -1.0F); // 失敗（スライム）にしない
        CompoundTag materials = new CompoundTag();
        materials.putInt("minecraft:bone", 50);
        materials.putInt("minecraft:beef", 50);
        tag.put("Materials", materials);
        printer.loadWithComponents(tag, registries);
        while (printer.energyStorage.getEnergyStored() < 100000) printer.energyStorage.receiveEnergy(1000, false);

        helper.assertFalse(printer.selectAi("lunex:does_not_exist"), "読み込んでいない ID は拒む");
        helper.assertTrue(printer.getAiId().isEmpty(), "拒んだら変えない");
        helper.assertTrue(printer.getAiChoices().contains("lunex:maid"), "選べる一覧: " + printer.getAiChoices());
        helper.assertTrue(printer.selectAi("lunex:maid"), "同梱の定義を選ぶ");
        helper.assertTrue("lunex:maid".equals(printer.saveWithoutMetadata(registries).getString("AiId")), "選択を保存する");
        helper.assertTrue(printer.getUpdateTag(registries).getList("AiChoices", 8).size() == AiDefinitions.all().size(), "一覧をクライアントへ送る");

        printer.forceGenerate();
        helper.assertTrue(printer.getAiId().isEmpty(), "作ったら選択を空に戻す");
        AABB box = new AABB(helper.absolutePos(at)).inflate(3);
        List<CustomBioMobEntity> made = helper.getLevel().getEntitiesOfClass(CustomBioMobEntity.class, box);
        helper.assertTrue(made.size() == 1, "モブを 1 体作る: " + made.size());
        CustomBioMobEntity mob = made.get(0);
        helper.assertTrue("lunex:maid".equals(mob.ai.id()), "選んだ AI を載せる: " + mob.ai.describe());
        helper.succeedWhen(() -> helper.assertTrue(mob.ai.isRunning() && inPath(mob, "AI"), "AI 段で動く: " + mob.ai.describe()));
    }
}
