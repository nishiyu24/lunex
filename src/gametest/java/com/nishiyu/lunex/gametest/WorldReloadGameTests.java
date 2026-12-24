package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.common.block.BioPrinterBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.machine.MachineHost;
import com.nishiyu.lunex.script.mob.MobHost;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 読み込みの後も続くマシン（S-2。DESIGN_PLAN.md A §10.5）。
 *
 * <p>保存した NBT を直接入れ直すのではなく、離れたチャンクで組み立て、強制読み込みを外してチャンクを本当にアンロードし、読み直す。
 * 「変更あり」の印が付いていなければチャンクは書かれないので、印の漏れ（D-4）もここで見つかる。
 * <ul>
 *   <li>組み立てで得た機能が残り、それを使うプログラムが続きから動く（D-3）</li>
 *   <li>進んだ実行状態・止めたことが保存される。待っているだけのプログラムは、チャンクを書かせない（D-4）</li>
 *   <li>部品がそろうまで待ち、チャンクを読み込まない。機能のない古いデータも続きから動く。部品が変わっていれば、実際のほうに合わせる</li>
 *   <li>BioPrinter のエネルギー（D-5）、モブの個別プログラム</li>
 * </ul>
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class WorldReloadGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final int Y = 0;

    /** 中央がルーターの 3×3×3（ルーターは内側にだけ置ける）。親機は手前の面の中央。 */
    private static final BlockPos CUBE_MIN = new BlockPos(-1, -1, 0);
    private static final BlockPos CUBE_MAX = new BlockPos(1, 1, 2);
    private static final BlockPos CENTER = new BlockPos(0, 0, 1);

    // ==========================================
    // 準備
    // ==========================================

    private static BlockPos at(ChunkPos chunk, int x, int z) {
        return new BlockPos(chunk.getMinBlockX() + x, Y, chunk.getMinBlockZ() + z);
    }

    private static void force(GameTestHelper helper, ChunkPos chunk, boolean on) {
        helper.getLevel().setChunkForced(chunk.x, chunk.z, on);
    }

    private static SimpleMachineBlockEntity placeMachine(GameTestHelper helper, BlockPos pos, String code) {
        ServerLevel level = helper.getLevel();
        level.setBlockAndUpdate(pos, ModRegistries.SIMPLE_MACHINE.get().defaultBlockState());
        SimpleMachineBlockEntity m = (SimpleMachineBlockEntity) level.getBlockEntity(pos);
        String ws = GameTestArena.workspace(helper, "gt_reload_");
        m.getCore().setWorkspaceId(ws);
        m.getCore().setProgramName("startup.cs");
        ProgramSync.save(ws, "startup.cs", code, null);
        return m;
    }

    private static MachineHost run(GameTestHelper helper, SimpleMachineBlockEntity m) {
        MachineHost h = m.getCore().script();
        helper.assertTrue(h.start(""), "起動した: " + h.log());
        return h;
    }

    private static SimpleMachineBlockEntity machineAt(GameTestHelper helper, BlockPos pos) {
        BlockEntity be = helper.getLevel().getBlockEntity(pos);
        helper.assertTrue(be instanceof SimpleMachineBlockEntity, "マシンがある: " + be);
        return (SimpleMachineBlockEntity) be;
    }

    private static boolean logged(MachineHost h, String text) {
        return h.log().stream().anyMatch(l -> l.contains(text));
    }

    /** {@code "n 40"} の形の行の数。なければ {@code none}。 */
    private static int number(List<String> log, boolean first, int none) {
        int out = none;
        for (String l : log) {
            if (!l.startsWith("n ")) continue;
            out = Integer.parseInt(l.split(" ")[1]);
            if (first) return out;
        }
        return out;
    }

    /** 毎 tick 数えて、10 ごとに出す。 */
    private static final String COUNTER = """
            public class Program : MachineScript {
                int n;

                public override void Main() {
                    Console.WriteLine("main");
                    Tick += () => {
                        n = n + 1;
                        if (n % 10 == 0) Console.WriteLine($"n {n}");
                    };
                }
            }
            """;

    /** ルーターの機能を使いながら数える。 */
    private static final String ROUTER_COUNTER = """
            public class Program : MachineScript {
                int n;

                public override void Main() {
                    Console.WriteLine("main " + Router.StartDNSServer("self"));
                    Tick += () => {
                        n = n + 1;
                        if (n % 10 == 0) Console.WriteLine($"n {n} {Router.AddDNSRecord("self", $"host{n}", "10.0.0.9")}");
                    };
                }
            }
            """;

    private static void assertUnloaded(GameTestHelper helper, BlockEntity old) {
        ServerLevel level = helper.getLevel();
        if (!old.isRemoved()) helper.fail("アンロードされた: " + level.getChunkSource().getChunkDebugData(new ChunkPos(old.getBlockPos())));
    }

    /** 続きの数から動いている（{@code Main} をやり直さず、アンロードの前に出した最後の行の次から出る）。 */
    private static void assertContinues(GameTestHelper helper, List<String> before, List<String> after) {
        int last = number(before, false, 0);
        int next = number(after, true, -1);
        helper.assertTrue(next >= 0, "動き続ける: " + after);
        helper.assertTrue(next == last + 10, "アンロードの前の続きから数える（" + last + " の次が " + next + "）: " + after);
        helper.assertTrue(after.stream().noneMatch(l -> l.startsWith("main")), "Main をやり直さない: " + after);
    }

    // ==========================================
    // 機能（D-3）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 2000)
    public static void theRouterStillWorksAfterTheChunkIsReloaded(GameTestHelper helper) {
        ChunkPos chunk = GameTestArena.farChunk(helper);
        BlockPos pos = at(chunk, 6, 6);
        force(helper, chunk, true);
        placeMachine(helper, pos, ROUTER_COUNTER);
        SimpleMachineBlockEntity m = GameTestArena.assemble(helper, pos, CUBE_MIN, CUBE_MAX, Map.of(CENTER, ModRegistries.ROUTER_BLOCK.get()));
        MachineHost first = run(helper, m);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(number(first.log(), false, 0) >= 30, "数えている: " + first.log()))
                .thenExecute(() -> {
                    helper.assertTrue(logged(first, "main True") && logged(first, "n 30 True"), "ルーターを使える: " + first.log());
                    force(helper, chunk, false);
                })
                .thenWaitUntil(() -> assertUnloaded(helper, m))
                .thenExecute(() -> force(helper, chunk, true))
                .thenWaitUntil(() -> {
                    MachineHost second = machineAt(helper, pos).getCore().script();
                    helper.assertTrue(second.rejectedReason().isEmpty(), "止めない: " + second.log());
                    assertContinues(helper, first.log(), second.log());
                    helper.assertTrue(second.log().stream().filter(l -> l.startsWith("n ")).allMatch(l -> l.endsWith("True")), "読み込みの後もルーターを使える: " + second.log());
                    helper.assertTrue(second.features().contains(MainframeConstants.FEATURE_ROUTER), "機能が残る: " + second.features());
                    helper.assertFalse(logged(second, "変わっていた") || logged(second, "changed since"), "同じ構成なら、何も知らせない: " + second.log());
                })
                .thenExecute(() -> force(helper, chunk, false))
                .thenSucceed();
    }

    // ==========================================
    // 保存の印（D-4）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 2000)
    public static void progressIsSavedWithoutAnyOtherChange(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos chunk = GameTestArena.farChunk(helper);
        BlockPos pos = at(chunk, 6, 6);
        force(helper, chunk, true);
        SimpleMachineBlockEntity m = placeMachine(helper, pos, COUNTER);
        MachineHost first = run(helper, m);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(number(first.log(), false, 0) >= 10, "数えている: " + first.log()))
                .thenExecute(() -> {
                    GameTestArena.saveChunks(level);
                    helper.assertFalse(GameTestArena.loaded(level, chunk).isUnsaved(), "保存した直後は、印がない");
                })
                .thenIdle(80)
                .thenExecute(() -> {
                    helper.assertTrue(GameTestArena.loaded(level, chunk).isUnsaved(), "進んだら、保存が要る");
                    force(helper, chunk, false);
                })
                .thenWaitUntil(() -> assertUnloaded(helper, m))
                .thenExecute(() -> force(helper, chunk, true))
                .thenWaitUntil(() -> assertContinues(helper, first.log(), machineAt(helper, pos).getCore().script().log()))
                .thenExecute(() -> force(helper, chunk, false))
                .thenSucceed();
    }

    /** 時間待ちは進んだ分が残り、何も待っていない（イベントを待つだけの）プログラムは、チャンクを書かせない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 2000)
    public static void waitingIsProgressButListeningIsNot(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos waiting = GameTestArena.farChunk(helper);
        ChunkPos listening = GameTestArena.farChunk(helper);
        force(helper, waiting, true);
        force(helper, listening, true);
        MachineHost waits = run(helper, placeMachine(helper, at(waiting, 6, 6), """
                public class Program : MachineScript {
                    public override void Main() {
                        Later();
                    }

                    async Task Later() {
                        await Wait(100000);
                    }
                }
                """));
        MachineHost listens = run(helper, placeMachine(helper, at(listening, 6, 6), """
                public class Program : MachineScript {
                    public override void Main() {
                        NetReceive += (ip, port, data) => Console.WriteLine("got " + data);
                    }
                }
                """));
        // 印の付いたチャンクだけが書かれる。同じ組のほかの試験もワールド全体を保存するので、印が消えていても、書かれていれば付いていた
        AtomicBoolean written = new AtomicBoolean();
        Consumer<ChunkDataEvent.Save> onSave = e -> {
            if (e.getLevel() == level && e.getChunk().getPos().equals(listening)) written.set(true);
        };
        helper.startSequence()
                .thenIdle(10)
                .thenExecute(() -> GameTestArena.saveChunks(level))
                .thenIdle(10)
                .thenExecute(() -> {
                    helper.assertTrue(waits.isRunning() && listens.isRunning(), "どちらも動いている");
                    helper.assertTrue(GameTestArena.loaded(level, waiting).isUnsaved(), "残りの待ち時間が減ったので、保存が要る");
                    helper.assertFalse(GameTestArena.loaded(level, listening).isUnsaved(), "何も変わっていないので、保存しない");
                    NeoForge.EVENT_BUS.addListener(onSave);
                    listens.fire("NetReceive", "10.0.0.1", 1, "x");
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    NeoForge.EVENT_BUS.unregister(onSave);
                    helper.assertTrue(logged(listens, "got x"), "届いた: " + listens.log());
                    helper.assertTrue(written.get() || GameTestArena.loaded(level, listening).isUnsaved(), "イベントの関数が動いたら、保存が要る");
                    force(helper, waiting, false);
                    force(helper, listening, false);
                })
                .thenSucceed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 2000)
    public static void aStoppedProgramStaysStopped(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos chunk = GameTestArena.farChunk(helper);
        BlockPos pos = at(chunk, 6, 6);
        force(helper, chunk, true);
        SimpleMachineBlockEntity m = placeMachine(helper, pos, COUNTER);
        MachineHost first = run(helper, m);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(number(first.log(), false, 0) >= 10, "数えている: " + first.log()))
                .thenExecute(() -> {
                    GameTestArena.saveChunks(level);
                    first.wipe(); // 端末の /wipe
                    force(helper, chunk, false);
                })
                .thenWaitUntil(() -> assertUnloaded(helper, m))
                .thenExecute(() -> force(helper, chunk, true))
                // BE が tick できるようになる前に見ると、動き出す前なので必ず合格してしまう
                .thenWaitUntil(() -> helper.assertTrue(level.shouldTickBlocksAt(chunk.toLong()) && level.areEntitiesLoaded(chunk.toLong()), "BE が tick できる"))
                .thenIdle(10)
                .thenExecute(() -> {
                    MachineHost second = machineAt(helper, pos).getCore().script();
                    helper.assertFalse(second.isRunning(), "止めたプログラムが、読み込みで動き出さない: " + second.log());
                    force(helper, chunk, false);
                })
                .thenSucceed();
    }

    /**
     * 近くに読み込み中のチャンクがあると、読み込みの外れたチャンクは、使えないままメモリに残る。その間はプログラムも止まる。
     * 動き続けると、進んだ分が保存されず、ブロックに触れるたびにチャンクを読み込み直す。
     */
    @GameTest(template = TEMPLATE, timeoutTicks = 2000)
    public static void aProgramPausesWhileItsChunkIsOutOfReach(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos chunk = GameTestArena.farChunk(helper);
        ChunkPos nearby = new ChunkPos(chunk.x + 8, chunk.z);
        BlockPos pos = at(chunk, 6, 6);
        force(helper, chunk, true);
        force(helper, nearby, true);
        SimpleMachineBlockEntity m = placeMachine(helper, pos, """
                public class Program : MachineScript {
                    int n;

                    public override void Main() {
                        Console.WriteLine("main");
                        Count();
                    }

                    async Task Count() {
                        while (true) {
                            await Wait(1);
                            n = n + 1;
                            Inventory.GetInventorySize("self:east");
                            if (n % 10 == 0) Console.WriteLine($"n {n}");
                        }
                    }
                }
                """);
        MachineHost first = run(helper, m);
        long[] paused = new long[1];
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(number(first.log(), false, 0) >= 10, "数えている: " + first.log()))
                .thenExecute(() -> force(helper, chunk, false))
                .thenIdle(5)
                .thenExecute(() -> paused[0] = first.instance().instructions())
                .thenIdle(40)
                .thenExecute(() -> {
                    helper.assertTrue(GameTestArena.loaded(level, chunk) == null, "プログラムが、自分のチャンクを読み込み直さない");
                    helper.assertFalse(m.isRemoved(), "メモリには残っている");
                    helper.assertTrue(first.isRunning() && first.instance().instructions() == paused[0], "使えない間は進まない");
                    force(helper, chunk, true);
                })
                .thenWaitUntil(() -> helper.assertTrue(first.instance().instructions() > paused[0], "戻ったら、続きから動く"))
                .thenExecute(() -> {
                    helper.assertTrue(machineAt(helper, pos) == m, "同じ BE のまま");
                    force(helper, chunk, false);
                })
                .thenIdle(5)
                .thenExecute(() -> GameTestArena.saveChunks(level)) // 使えない間に自動保存が来ても、続きを失わない
                .thenIdle(20)
                .thenExecute(() -> force(helper, nearby, false))
                .thenWaitUntil(() -> assertUnloaded(helper, m))
                .thenExecute(() -> force(helper, chunk, true))
                .thenWaitUntil(() -> assertContinues(helper, first.log(), machineAt(helper, pos).getCore().script().log()))
                .thenExecute(() -> force(helper, chunk, false))
                .thenSucceed();
    }

    // ==========================================
    // 部品がそろわない・古いデータ・部品が変わった
    // ==========================================

    /** チャンクの境目をまたぐ平らな形。親機は西のチャンクの東の端、プローブとクラフターは東のチャンク。 */
    private static final BlockPos PLATE_MIN = new BlockPos(0, 0, -1);
    private static final BlockPos PLATE_MAX = new BlockPos(2, 0, 1);
    private static final Map<BlockPos, Block> PLATE = Map.of(new BlockPos(1, 0, 0), Blocks.CRAFTER, new BlockPos(2, 0, 0), ModRegistries.PROBE_BLOCK.get());

    private static final String PROBE_COUNTER = """
            public class Program : MachineScript {
                int n;

                public override void Main() {
                    Console.WriteLine("main");
                    RedstoneChanged += (side, power) => Console.WriteLine($"{side} {power}");
                    Tick += () => {
                        n = n + 1;
                        if (n % 10 == 0) Console.WriteLine($"n {n}");
                    };
                }
            }
            """;

    @GameTest(template = TEMPLATE, timeoutTicks = 2000)
    public static void itWaitsForItsPartsWithoutLoadingTheirChunk(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos west = GameTestArena.farChunk(helper);
        ChunkPos east = new ChunkPos(west.x + 1, west.z);
        BlockPos pos = at(west, 15, 6);
        force(helper, west, true);
        force(helper, east, true);
        placeMachine(helper, pos, PROBE_COUNTER);
        SimpleMachineBlockEntity m = GameTestArena.assemble(helper, pos, PLATE_MIN, PLATE_MAX, PLATE);
        MachineHost first = run(helper, m);
        AtomicReference<SimpleMachineBlockEntity> alone = new AtomicReference<>();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(number(first.log(), false, 0) >= 20, "数えている: " + first.log()))
                .thenExecute(() -> {
                    force(helper, west, false);
                    force(helper, east, false);
                })
                .thenWaitUntil(() -> {
                    assertUnloaded(helper, m);
                    helper.assertTrue(GameTestArena.loaded(level, east) == null, "東のチャンクもアンロードされた");
                })
                .thenExecute(() -> {
                    // 親機のチャンクだけを読み込む（となりは読み込まない段階）。この段階では BE の tick が来ないので、代わりに呼ぶ
                    level.getChunkSource().addRegionTicket(TicketType.FORCED, west, 0, west);
                    level.getChunk(west.x, west.z);
                    SimpleMachineBlockEntity be = machineAt(helper, pos);
                    alone.set(be);
                    for (int i = 0; i < 30; i++) SimpleMachineBlockEntity.tick(level, pos, be.getBlockState(), be);
                    MachineHost h = be.getCore().script();
                    helper.assertTrue(GameTestArena.loaded(level, east) == null, "部品のチャンクを読み込まない");
                    helper.assertTrue(h.features().contains(MainframeConstants.FEATURE_PROBE), "機能を失わない: " + h.features());
                    helper.assertTrue(!h.isRunning() && !h.hasRejectedState(), "部品を待つ間は、動かさず、捨てない: " + h.log());
                    helper.assertTrue(h.log().stream().filter(l -> l.contains("部品の読み込みを待っています") || l.contains("Waiting for the parts")).count() == 1, "待っていることを 1 度だけ出す: " + h.log());
                    helper.assertFalse(h.start(""), "待つ間は、起動もしない");
                    helper.assertFalse(h.hasRejectedState(), "起動を断っても、続きの状態を捨てない");
                    CompoundTag again = be.saveWithFullMetadata(level.registryAccess()).getCompound("LunexScript");
                    helper.assertTrue(again.getBoolean("Running") && again.contains("State"), "待つ間に保存しても、続きの状態が残る");
                    force(helper, west, true);
                    force(helper, east, true);
                    level.getChunkSource().removeRegionTicket(TicketType.FORCED, west, 0, west);
                })
                .thenWaitUntil(() -> {
                    helper.assertTrue(machineAt(helper, pos) == alone.get(), "同じ BE のまま");
                    assertContinues(helper, first.log(), alone.get().getCore().script().log());
                })
                .thenExecute(() -> {
                    force(helper, west, false);
                    force(helper, east, false);
                })
                .thenSucceed();
    }

    /** 親機の BE だけを、{@code saved} から作り直す（ブロックは壊さない）。 */
    private static SimpleMachineBlockEntity reloadMaster(GameTestHelper helper, BlockPos pos, CompoundTag saved) {
        ServerLevel level = helper.getLevel();
        BlockState state = level.getBlockState(pos);
        level.removeBlockEntity(pos);
        BlockEntity fresh = BlockEntity.loadStatic(pos, state, saved, level.registryAccess());
        level.setBlockEntity(fresh);
        return machineAt(helper, pos);
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void dataWithoutFeaturesIsRebuiltFromTheParts(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(3, 3, 2));
        placeMachine(helper, pos, ROUTER_COUNTER);
        SimpleMachineBlockEntity m = GameTestArena.assemble(helper, pos, CUBE_MIN, CUBE_MAX, Map.of(CENTER, ModRegistries.ROUTER_BLOCK.get()));
        MachineHost first = run(helper, m);
        helper.runAfterDelay(25, () -> {
            CompoundTag saved = m.saveWithFullMetadata(helper.getLevel().registryAccess());
            saved.remove("ActiveFeatures"); // S-2 より前の保存の形
            MachineHost second = reloadMaster(helper, pos, saved).getCore().script();
            helper.succeedWhen(() -> {
                assertContinues(helper, first.log(), second.log());
                helper.assertTrue(second.features().contains(MainframeConstants.FEATURE_ROUTER), "部品から機能を作り直す: " + second.features());
                helper.assertFalse(logged(second, "変わっていた") || logged(second, "changed since"), "古い形を読んだだけでは、構成が変わったと言わない: " + second.log());
            });
        });
    }

    /** MOD の更新で部品の容量の決まりが変わったとき。部品は同じなので、値だけを直して続ける。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void savedCapacitiesFollowThePartsSilently(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(3, 3, 2));
        placeMachine(helper, pos, ROUTER_COUNTER);
        SimpleMachineBlockEntity m = GameTestArena.assemble(helper, pos, CUBE_MIN, CUBE_MAX, Map.of(CENTER, ModRegistries.ROUTER_BLOCK.get()));
        int capacity = m.energyStorage.getMaxEnergyStored();
        MachineHost first = run(helper, m);
        helper.runAfterDelay(25, () -> {
            CompoundTag saved = m.saveWithFullMetadata(helper.getLevel().registryAccess());
            saved.getCompound("ResourceCapacities").putLong("energy", 5L);
            SimpleMachineBlockEntity fresh = reloadMaster(helper, pos, saved);
            MachineHost second = fresh.getCore().script();
            helper.succeedWhen(() -> {
                assertContinues(helper, first.log(), second.log());
                helper.assertTrue(fresh.energyStorage.getMaxEnergyStored() == capacity, "容量は、実際の部品から: " + fresh.energyStorage.getMaxEnergyStored());
                helper.assertFalse(logged(second, "変わっていた") || logged(second, "changed since"), "部品は同じなので、変わったと言わない: " + second.log());
            });
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void missingPartsAreNoticedAfterLoading(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(3, 3, 2));
        placeMachine(helper, pos, ROUTER_COUNTER);
        SimpleMachineBlockEntity m = GameTestArena.assemble(helper, pos, CUBE_MIN, CUBE_MAX, Map.of(CENTER, ModRegistries.ROUTER_BLOCK.get()));
        int parts = m.mainframeParts.size();
        run(helper, m);
        helper.runAfterDelay(15, () -> {
            CompoundTag saved = m.saveWithFullMetadata(level.registryAccess());
            // 親機のいない間に、ルーターがふつうの石に変わった（外の道具でワールドを書き換えたとき）
            level.removeBlockEntity(pos.offset(CENTER));
            level.setBlock(pos.offset(CENTER), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            SimpleMachineBlockEntity fresh = reloadMaster(helper, pos, saved);
            MachineHost second = fresh.getCore().script();
            helper.succeedWhen(() -> {
                helper.assertFalse(second.features().contains(MainframeConstants.FEATURE_ROUTER), "ない部品の機能は使えない: " + second.features());
                helper.assertTrue(fresh.mainframeParts.size() == parts - 1, "ない部品を数えない: " + fresh.mainframeParts.size());
                helper.assertTrue(second.log().stream().anyMatch(l -> (l.contains("変わっていた") || l.contains("changed since")) && l.contains(MainframeConstants.FEATURE_ROUTER)),
                        "なくなった機能を端末に出す: " + second.log());
                helper.assertTrue(second.rejectedReason().equals("PROGRAM_CHANGED"), "使えない名前のあるプログラムは止めて、状態を残す: " + second.rejectedReason());
            });
        });
    }

    // ==========================================
    // BioPrinter（D-5）と個別プログラム
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 2000)
    public static void theBioPrinterKeepsItsEnergy(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos chunk = GameTestArena.farChunk(helper);
        BlockPos pos = at(chunk, 6, 6);
        force(helper, chunk, true);
        level.setBlockAndUpdate(pos, ModRegistries.BIO_PRINTER_BLOCK.get().defaultBlockState());
        BioPrinterBlockEntity printer = (BioPrinterBlockEntity) level.getBlockEntity(pos);
        helper.startSequence()
                .thenIdle(2)
                .thenExecute(() -> {
                    GameTestArena.saveChunks(level); // 置いたことは保存した。この後の変更はエネルギーだけ
                    for (int i = 0; i < 100; i++) printer.energyStorage.receiveEnergy(1000, false);
                    helper.assertTrue(printer.energyStorage.getEnergyStored() == 100000, "ためた: " + printer.energyStorage.getEnergyStored());
                    force(helper, chunk, false);
                })
                .thenWaitUntil(() -> assertUnloaded(helper, printer))
                .thenExecute(() -> {
                    force(helper, chunk, true);
                    BioPrinterBlockEntity again = (BioPrinterBlockEntity) level.getBlockEntity(pos);
                    helper.assertTrue(again.energyStorage.getEnergyStored() == 100000, "同じ値で戻る: " + again.energyStorage.getEnergyStored());
                    force(helper, chunk, false);
                })
                .thenSucceed();
    }

    /** モブは保存の印を持たず、アンロードのたびに書かれる。マシンと同じ場面で、続きから動くことを確かめる。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 2000)
    public static void aMobProgramContinuesAfterTheChunkIsReloaded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos chunk = GameTestArena.farChunk(helper);
        BlockPos pos = at(chunk, 8, 8);
        force(helper, chunk, true);
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        CustomBioMobEntity mob = ModRegistries.CUSTOM_BIO_MOB.get().create(level);
        mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        mob.initializeMob(List.of(), List.of(), List.of(ModBehaviors.MECHANICAL.getId()), 0, BioMobGenerator.calculateStatus(Map.of(), List.of()));
        mob.workspaceId = GameTestArena.workspace(helper, "gt_reload_mob_");
        mob.programName = "test.cs";
        ProgramSync.save(mob.workspaceId, "test.cs", """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        Console.WriteLine("main");
                        int n = 0;
                        while (true) {
                            await Wait(1);
                            n++;
                            if (n % 10 == 0) Console.WriteLine($"n {n}");
                        }
                    }
                }
                """, null);
        UUID id = mob.getUUID();
        helper.assertTrue(level.addFreshEntity(mob), "置けた");
        MobHost first = mob.script();
        helper.assertTrue(first.start(""), "起動した: " + first.log());
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(number(first.log(), false, 0) >= 10, "数えている: " + first.log()))
                .thenExecute(() -> GameTestArena.saveChunks(level))
                .thenIdle(80)
                .thenExecute(() -> force(helper, chunk, false))
                .thenWaitUntil(() -> helper.assertTrue(mob.isRemoved() && level.getEntity(id) == null, "アンロードされた"))
                .thenExecute(() -> force(helper, chunk, true))
                .thenWaitUntil(() -> {
                    helper.assertTrue(level.getEntity(id) instanceof CustomBioMobEntity, "読み込まれた");
                    assertContinues(helper, first.log(), ((CustomBioMobEntity) level.getEntity(id)).script().log());
                })
                .thenExecute(() -> force(helper, chunk, false))
                .thenSucceed();
    }
}
