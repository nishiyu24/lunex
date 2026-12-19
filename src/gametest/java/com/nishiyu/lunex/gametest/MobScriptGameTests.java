package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.bt.BehaviorTree;
import com.nishiyu.lunex.bio.entity.bt.BtActions;
import com.nishiyu.lunex.bio.entity.bt.TreeSpec;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridActionCost;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.mob.MobHost;
import com.nishiyu.lunex.script.mob.MobScripts;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;

/**
 * モブの個別プログラム（Lunex Script。PL-6b。SCRIPT_LANGUAGE.md §5.7）のワールド上の試験。Lua の版の試験（グリッド・個数の引数・moveTo・除去・
 * 誤り・読み込み・SCRIPT 段の再起動・拡張のイベント）を新しいホストで書き直し、移行で決めた規則（{@code .lua} を動かさない、続きから動かす、
 * {@code setAi}・{@code command}）を足した。
 * <p>
 * スクリプトは主スレッドでサーバーの tick の終わりに進む（Lua の版のような実時間のスレッドはない）ので、tick 数の余裕は小さくてよい。
 * テンプレート {@code lunex:grid_floor}（7×6×7 の石床。床は相対 y=1）。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class MobScriptGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos START = new BlockPos(3, 2, 3);

    // ==========================================
    // ヘルパー
    // ==========================================

    private static CustomBioMobEntity spawn(GameTestHelper helper, BlockPos at, Direction facing, int energy, boolean mechanical) {
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), new Vec3(at.getX() + 0.5, at.getY(), at.getZ() + 0.5));
        List<ResourceLocation> behaviors = mechanical ? List.of(ModBehaviors.MECHANICAL.getId()) : List.of();
        mob.initializeMob(List.of(), List.of(), behaviors, 0, BioMobGenerator.calculateStatus(Map.of(), List.of()));
        float yaw = GridDirection.toYaw(facing);
        mob.setYRot(yaw);
        mob.setYBodyRot(yaw);
        mob.setYHeadRot(yaw);
        mob.energy.setStored(energy);
        return mob;
    }

    /** ワークスペース（試験ごとに別）にプログラムを書き、モブに設定する。 */
    private static void program(GameTestHelper helper, CustomBioMobEntity mob, String file, String code) {
        mob.workspaceId = "lunex_gametest_mob_" + mob.getUUID().toString().substring(0, 8);
        mob.programName = file;
        ProgramSync.save(helper.getLevel().getServer(), mob.workspaceId, file, code, null);
    }

    private static MobHost start(GameTestHelper helper, CustomBioMobEntity mob, String code) {
        program(helper, mob, "test.lx", code);
        MobHost host = mob.script();
        helper.assertTrue(host != null, "サーバーのモブには個別プログラムのホストがある");
        helper.assertTrue(host.start(""), "起動する: " + mob.getPersistentData().getString("LastError"));
        return host;
    }

    private static boolean logged(MobHost host, String text) {
        return host.log().stream().anyMatch(l -> l.contains(text));
    }

    private static long count(MobHost host, String prefix) {
        return host.log().stream().filter(l -> l.startsWith(prefix)).count();
    }

    private static void noError(GameTestHelper helper, CustomBioMobEntity mob) {
        String err = mob.getPersistentData().getString("LastError");
        if (!err.isEmpty()) helper.fail("誤り: " + err);
    }

    private static BlockPos cellOf(GameTestHelper helper, CustomBioMobEntity mob) {
        return mob.blockPosition().subtract(helper.absolutePos(BlockPos.ZERO));
    }

    // ==========================================
    // グリッドの動作
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void gridMovesAreAwaitedInOrder(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START, Direction.NORTH, 10_000, true);
        mob.inventory.setItem(0, new ItemStack(Items.COAL, 1));
        MobHost host = start(helper, mob, """
                async Task main(Mob mob) {
                    if (mob.isMechanical() && mob.getItemCount(1) == 1) {
                        console.log("refuel:" + mob.refuel(1));
                    }
                    bool f1 = await mob.forward();
                    bool t = await mob.turnRight();
                    if (mob.getFacing() == Direction.EAST) {
                        console.log("east");
                    }
                    bool f2 = await mob.forward();
                    console.log("moved:" + f1 + "," + t + "," + f2);
                    if (mob.getItemDetail(1) == null) {
                        console.log("coal used");
                    }
                    if (!await mob.dig(1, 2, Direction.UP)) {
                        console.log("dig:" + mob.getLastGridError());
                    }
                    console.log("done");
                }
                """);
        helper.succeedWhen(() -> {
            noError(helper, mob);
            helper.assertTrue(logged(host, "done"), "最後まで動く: " + host.log());
            helper.assertTrue(logged(host, "refuel:16000"), "refuel: " + host.log());
            helper.assertTrue(logged(host, "moved:true,true,true"), "await で 1 つずつ終わりを待つ: " + host.log());
            helper.assertTrue(logged(host, "east") && logged(host, "coal used"), "向きと消費: " + host.log());
            helper.assertTrue(logged(host, "dig:nothing_to_dig"), "掘るものがなければ false と理由: " + host.log());
            helper.assertTrue(cellOf(helper, mob).equals(START.north().east()), "北→東へ 1 マスずつ: " + cellOf(helper, mob));
            helper.assertTrue(mob.grid.getFacing() == Direction.EAST && !mob.grid.isBusy(), "東向きで止まっている");
            helper.assertTrue(mob.energy.getEnergyStored() == 10_000 + 16_000 - 2 * GridActionCost.MOVE.cost() - GridActionCost.TURN.cost(), "コスト集計");
            helper.assertTrue(host.state() == MobHost.State.STOPPED, "main が終わり、待ちも購読もなければ止まる");
            helper.assertTrue(mob.isGridLocked(), "終わってもグリッドのロックは残す（Lua の版と同じ）");
            mob.discard();
        });
    }

    /** PE-0 の回帰（{@code refuel}・{@code transferTo} の個数）を新しい言語で確かめる。負の個数は位置付きの誤り。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void countArgumentsCanBeOmittedOrGiven(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START, Direction.NORTH, 0, true);
        mob.inventory.setItem(0, new ItemStack(Items.COAL, 3));
        mob.inventory.setItem(2, new ItemStack(Items.COBBLESTONE, 10));
        MobHost host = start(helper, mob, """
                async Task main(Mob mob) {
                    console.log("refuelExplicit:" + mob.refuel(1, 1));
                    console.log("refuelOmitted:" + mob.refuel(1));
                    console.log("transfer:" + mob.transferTo(3, 4, 4));
                    console.log("transferRest:" + mob.transferTo(3, 5, 64));
                    mob.transferTo(3, 6, -1);
                    console.log("not reached");
                }
                """);
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(host, "refuelExplicit:16000"), "refuel(1, 1) は石炭 1 個分: " + host.log());
            helper.assertTrue(logged(host, "refuelOmitted:32000"), "refuel(1) は残り 2 個分: " + host.log());
            helper.assertTrue(logged(host, "transfer:4") && logged(host, "transferRest:6"), "transferTo: " + host.log());
            String err = mob.getPersistentData().getString("LastError");
            helper.assertTrue(err.contains("count") && err.contains("6:"), "負の個数は位置付きの誤り: " + err);
            helper.assertTrue(!logged(host, "not reached"), "誤りで main は止まる");
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void moveToLeavesGridModeForTheTree(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START, Direction.NORTH, 10_000, true);
        BlockPos target = helper.absolutePos(START.north());
        MobHost host = start(helper, mob, """
                async Task main(Mob mob) {
                    await mob.forward();
                    mob.moveTo(%d, %d, %d);
                    console.log("done");
                }
                """.formatted(target.getX(), target.getY(), target.getZ()));
        helper.succeedWhen(() -> {
            noError(helper, mob);
            helper.assertTrue(logged(host, "done"), "最後まで動く");
            helper.assertTrue(target.equals(mob.brain.blackboard().block(BehaviorTree.DESTINATION)), "moveTo が記憶の destination に入る");
            helper.assertTrue(!mob.isGridLocked() && !mob.isNoGravity(), "moveTo でグリッドモードを抜け、重力が戻る");
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void mechanicalWalksToTheDestination(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, new BlockPos(1, 2, 1), Direction.NORTH, 10_000, true);
        BlockPos target = helper.absolutePos(new BlockPos(5, 2, 5));
        start(helper, mob, """
                async Task main(Mob mob) {
                    mob.moveTo(%d, %d, %d);
                }
                """.formatted(target.getX(), target.getY(), target.getZ()));
        helper.succeedWhen(() -> {
            noError(helper, mob);
            helper.assertTrue(mob.position().distanceTo(Vec3.atBottomCenterOf(target)) < 1.6, "目的地へ着く: " + mob.position());
            mob.discard();
        });
    }

    // ==========================================
    // 寿命（除去・予算・誤り）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void discardReleasesTheProgramAndItsWaitingMove(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START, Direction.NORTH, 100_000, true);
        MobHost host = start(helper, mob, """
                async Task main(Mob mob) {
                    mob.on("click", p => { console.log("click"); });
                    while (true) {
                        await mob.turnLeft();
                    }
                }
                """);
        helper.runAfterDelay(10, () -> {
            ScriptInstance inst = host.instance();
            helper.assertTrue(host.isRunning() && inst != null, "動いている: " + mob.getPersistentData().getString("LastError"));
            helper.assertTrue(inst.pendingHostOps() + (inst.hasPendingIntake() ? 1 : 0) >= 1 || mob.grid.isBusy(), "旋回を待っている");
            mob.discard();
            helper.assertTrue(host.isDisposed() && !host.isRunning(), "除去で止まる");
            helper.assertTrue(inst.isStopped() && !MobScripts.isScheduled(inst), "実行の順番から外れる（スレッドはない）");
            helper.assertTrue(!mob.grid.isBusy(), "グリッドの動作も解放する");
            helper.succeed();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void anEndlessLoopDoesNotStopOtherMobsAndCanBeStopped(GameTestHelper helper) {
        CustomBioMobEntity busy = spawn(helper, new BlockPos(1, 2, 1), Direction.NORTH, 10_000, true);
        MobHost loop = start(helper, busy, """
                async Task main(Mob mob) {
                    int n = 0;
                    while (true) {
                        n = n + mob.getItemCount(1);
                    }
                }
                """);
        CustomBioMobEntity walker = spawn(helper, START, Direction.NORTH, 10_000, true);
        MobHost other = start(helper, walker, """
                async Task main(Mob mob) {
                    await mob.forward();
                    await mob.turnLeft();
                    console.log("done");
                }
                """);
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(other, "done"), "ほかのモブのプログラムは進む: " + other.log());
            ScriptInstance inst = loop.instance();
            helper.assertTrue(loop.isRunning() && inst != null && inst.instructions() > 50_000, "ループは予算ごとに区切られて動き続ける");
            loop.stop();
            helper.assertTrue(inst.isStopped() && !MobScripts.isScheduled(inst) && !loop.isRunning(), "止められる");
            busy.discard();
            walker.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void runtimeErrorsGoToLastErrorWithAPosition(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START, Direction.NORTH, 10_000, true);
        MobHost host = start(helper, mob, """
                async Task main(Mob mob) {
                    console.log("before");
                    mob.setAi("lunex:no_such_ai");
                }
                """);
        helper.succeedWhen(() -> {
            String err = mob.getPersistentData().getString("LastError");
            helper.assertTrue(err.contains("no_such_ai") && err.contains("3:") && err.contains("test.lx"), "LastError に位置と理由: " + err);
            helper.assertTrue(logged(host, "before") && host.state() == MobHost.State.STOPPED, "誤りの後に止まる: " + host.log());
            helper.assertTrue(mob.ai.id() == null, "知らない AI は載せない");
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void luaProgramsAndBrokenProgramsDoNotStart(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START, Direction.NORTH, 10_000, true);
        program(helper, mob, "old.lua", "mob.forward()\n");
        MobHost host = mob.script();
        helper.assertTrue(!host.start("old.lua"), ".lua は動かさない");
        String err = mob.getPersistentData().getString("LastError");
        helper.assertTrue(err.contains("Lua") && err.contains("MOB_PROGRAM_GUIDE"), "書き直しを案内する: " + err);
        helper.assertTrue(ProgramSync.read(helper.getLevel().getServer(), mob.workspaceId, "old.lua").equals("mob.forward()\n"), "原文は残す");
        helper.assertTrue(!host.start("old"), "拡張子がなく .lx がなければ、同じ名前の .lua を案内する");
        helper.assertTrue(mob.getPersistentData().getString("LastError").contains("old.lua"), mob.getPersistentData().getString("LastError"));

        ProgramSync.save(helper.getLevel().getServer(), mob.workspaceId, "bad.lx", "async Task main(Mob mob) {\n    machine.getLabel();\n}\n", null);
        helper.assertTrue(!host.start("bad.lx"), "型の誤りがあれば動かさない");
        err = mob.getPersistentData().getString("LastError");
        helper.assertTrue(err.contains("bad.lx") && err.contains("2:"), "位置付きの誤り: " + err);
        helper.assertTrue(!host.isRunning() && cellOf(helper, mob).equals(START), "何もしない");

        CustomBioMobEntity plain = spawn(helper, START.east(2), Direction.NORTH, 10_000, false);
        program(helper, plain, "ok.lx", "async Task main(Mob mob) {\n    console.log(\"hi\");\n}\n");
        helper.assertTrue(!plain.script().start(""), "mechanical でないモブは動かせない");
        helper.assertTrue(plain.getPersistentData().getString("LastError").contains("mechanical"), plain.getPersistentData().getString("LastError"));
        mob.discard();
        plain.discard();
        helper.succeed();
    }

    // ==========================================
    // 保存と復元
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void reloadResumesWithoutRerunningMain(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START, Direction.NORTH, 10_000, true);
        mob.inventory.setItem(0, new ItemStack(Items.COAL, 3));
        MobHost host = start(helper, mob, """
                async Task main(Mob mob) {
                    console.log("main");
                    mob.refuel(1, 1);
                    while (true) {
                        if (!await mob.turnLeft()) {
                            console.log("turn failed");
                        }
                    }
                }
                """);
        boolean[] saved = new boolean[1];
        helper.succeedWhen(() -> {
            if (!saved[0]) {
                ScriptInstance inst = host.instance();
                helper.assertTrue(inst != null && inst.pendingHostOps() == 1 && !inst.hasPendingIntake(), "旋回を待っている時点で保存する");
                saved[0] = true;
                CompoundTag tag = mob.saveWithoutId(new CompoundTag());
                helper.assertTrue(tag.getCompound(MobHost.TAG).getBoolean("Running"), "実行状態を保存する");
                mob.discard();
                helper.assertTrue(inst.isStopped(), "元のモブは止まる");

                CustomBioMobEntity copy = ModRegistries.CUSTOM_BIO_MOB.get().create(helper.getLevel());
                helper.assertTrue(copy != null, "エンティティ生成");
                copy.load(tag);
                helper.assertTrue(copy.script() != null && !copy.script().isRunning(), "読み込み処理中には動かさない");
                helper.assertTrue(helper.getLevel().addFreshEntity(copy), "ワールドへ追加");
                copy.addTag("mob_script_copy");
                helper.fail("復元を待つ"); // 次の succeedWhen の回で確かめる
            }
            CustomBioMobEntity copy = helper.getLevel().getEntitiesOfClass(CustomBioMobEntity.class, mob.getBoundingBox().inflate(4),
                    e -> e.getTags().contains("mob_script_copy")).stream().findFirst().orElse(null);
            helper.assertTrue(copy != null, "コピーがいる");
            MobHost h = copy.script();
            helper.assertTrue(h.isRunning(), "続きから動く: " + copy.getPersistentData().getString("LastError"));
            helper.assertTrue(logged(h, "turn failed"), "保存の時点で待っていた旋回は false で返る: " + h.log());
            helper.assertTrue(!logged(h, "main"), "main はやり直さない: " + h.log());
            helper.assertTrue(copy.inventory.getItem(0).getCount() == 2, "main の副作用（石炭の消費）は 1 度だけ");
            CompoundTag again = copy.saveWithoutId(new CompoundTag());
            h.stop();
            helper.assertTrue(again.getCompound(MobHost.TAG).getBoolean("Running"), "復元後も実行中として保存");
            helper.assertTrue(!copy.saveWithoutId(new CompoundTag()).getCompound(MobHost.TAG).getBoolean("Running"), "停止後は再開しない");
            copy.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void anOldWorldWithALuaProgramShowsTheNoticeOnce(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START, Direction.NORTH, 10_000, true);
        program(helper, mob, "auto.lua", "while true do system.sleep(1000) end\n");
        CompoundTag tag = mob.saveWithoutId(new CompoundTag());
        tag.remove(MobHost.TAG);
        tag.putBoolean("WasRunning", true); // Lua の版が書いた形
        mob.discard();
        CustomBioMobEntity copy = ModRegistries.CUSTOM_BIO_MOB.get().create(helper.getLevel());
        helper.assertTrue(copy != null, "エンティティ生成");
        copy.load(tag);
        helper.assertTrue(helper.getLevel().addFreshEntity(copy), "ワールドへ追加");
        helper.succeedWhen(() -> {
            String err = copy.getPersistentData().getString("LastError");
            helper.assertTrue(err.contains("auto.lua") && err.contains("Lua"), "最初の tick に案内を出す: " + err);
            helper.assertTrue(!copy.script().isRunning(), "動かさない");
            CompoundTag again = copy.saveWithoutId(new CompoundTag());
            helper.assertTrue(!again.getCompound(MobHost.TAG).getBoolean("Running") && !again.getCompound(MobHost.TAG).getBoolean("Start"),
                    "次の読み込みでは案内を繰り返さない");
            helper.assertTrue(!again.contains("WasRunning"), "旧来の印は書かない");
            copy.discard();
        });
    }

    // ==========================================
    // イベント・共有 AI・木
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    @SuppressWarnings("removal")
    public static void eventsAndAddonsReachTheProgram(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START, Direction.NORTH, 10_000, true);
        MobHost host = start(helper, mob, """
                async Task main(Mob mob) {
                    console.log("gt:" + gtaddon.ping("x"));
                    int hurts = 0;
                    mob.on("hurt", (amount, source, attacker) => {
                        hurts = hurts + 1;
                        console.log("hurt:" + hurts + ":" + source + ":" + (attacker == null));
                    });
                    mob.on("gt_ping", v => { console.log("gt_ping:" + v); });
                    mob.on("click", p => { console.log("click:" + p.type); });
                }
                """);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        boolean[] fired = new boolean[1];
        helper.succeedWhen(() -> {
            noError(helper, mob);
            if (!fired[0]) {
                helper.assertTrue(host.isSubscribed("click"), "main が購読を終える");
                fired[0] = true;
                mob.hurt(helper.getLevel().damageSources().generic(), 1.0F);
                // 同じ tick の 2 回目は無敵時間で弾かれる（ダメージが入らない）ので、イベントも出ない
                mob.hurt(helper.getLevel().damageSources().generic(), 1.0F);
                host.fire("gt_ping", 7.0);
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                helper.assertTrue(mob.interact(player, InteractionHand.MAIN_HAND).consumesAction(), "購読していれば素手の右クリックを使う");
            }
            helper.assertTrue(logged(host, "gt:pong:x"), "拡張モジュールの実装: " + host.log());
            helper.assertTrue(count(host, "hurt:") == 1 && logged(host, "hurt:1:generic:true"), "hurt はダメージが入ったときだけ: " + host.log());
            helper.assertTrue(logged(host, "gt_ping:7"), "拡張イベント: " + host.log());
            helper.assertTrue(logged(host, "click:minecraft:player"), "click: " + host.log());
            helper.assertTrue(host.isRunning(), "購読があるあいだは動き続ける");
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void setAiAndCommandReachTheSharedAi(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START, Direction.NORTH, 10_000, true);
        MobHost host = start(helper, mob, """
                async Task main(Mob mob) {
                    await mob.turnLeft();
                    mob.setAi("lunex_gametest:guard");
                    await wait(20);
                    mob.command("stay");
                    await wait(20);
                    console.log("path:" + mob.getRunningPath());
                    mob.clearAi();
                    console.log("done");
                }
                """);
        helper.succeedWhen(() -> {
            noError(helper, mob);
            helper.assertTrue(logged(host, "done"), "最後まで動く: " + host.log());
            String path = host.log().stream().filter(l -> l.startsWith("path:")).findFirst().orElse("");
            helper.assertTrue(path.contains("stay"), "mob.command が AI の mob.on(\"command\") に届く: " + path);
            helper.assertTrue(mob.ai.id() == null && !mob.ai.isRunning(), "clearAi で外れる");
            helper.assertTrue(!mob.isGridLocked(), "setAi でグリッドモードを抜ける");
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void startingAProgramDropsTheScriptStageButKeepsBehaviorTrees(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START, Direction.NORTH, 10_000, true);
        TreeSpec behaviors = mob.brain.rootSpec();
        mob.brain.setScriptTree(BtActions.WAIT.with("ticks", 0), false);
        helper.assertTrue(mob.brain.hasScriptTree(), "SCRIPT 段に載る");
        MobHost host = start(helper, mob, "async Task main(Mob mob) {\n    console.log(\"started\");\n}\n");
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(host, "started"), "動く");
            helper.assertTrue(!mob.brain.hasScriptTree(), "前の木は外れる");
            helper.assertTrue(behaviors != null && java.util.Objects.equals(mob.brain.rootSpec(), behaviors), "mechanical の木（目的地への移動）は残る");
            BioMobBehaviorGameTests.assertOnlyTreeGoals(helper, mob);
            mob.discard();
        });
    }
}
