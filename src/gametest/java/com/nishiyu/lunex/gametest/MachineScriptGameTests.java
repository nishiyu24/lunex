package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import com.nishiyu.lunex.network.ServerProgramData;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.machine.MachineHost;
import com.nishiyu.lunex.script.machine.MachineScripts;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * マシンの Lunex Script（PL-6a）。マシンは {@code .cs} のプログラムを {@link MachineHost} で動かす。
 * <ul>
 *   <li>起動・{@code console.log} が端末に出る・{@code tick} のイベント・自分への {@code net.send}（{@code net_receive}）</li>
 *   <li>チェストの中身を読む・動かす（{@code "self:east"} の対象）、赤石の入力と、プローブからの {@code redstone} のイベント</li>
 *   <li>実行時の誤りは起きた処理だけを止めて端末に出す。検査の誤り・ないプログラム・権限のない名前では動かさない</li>
 *   <li>BE の保存と読み込みで続きから動く（{@code main} をやり直さない）。除去で止まる。{@code shutdown}・{@code reboot}</li>
 *   <li>終わらないループがあっても他のマシンが進む。端末の 1 行の実行と書き出し。拡張 MOD のモジュールの実装</li>
 * </ul>
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class MachineScriptGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos POS = new BlockPos(3, 2, 3);

    // ==========================================
    // 準備
    // ==========================================

    private static String freshWorkspace() {
        return "gt_mach_" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** マシンを置き、ワークスペースに {@code file} を書いて起動プログラムにする（まだ起動しない）。 */
    private static SimpleMachineBlockEntity place(GameTestHelper helper, BlockPos pos, String ws, String file, String code) {
        helper.setBlock(pos, ModRegistries.SIMPLE_MACHINE.get());
        SimpleMachineBlockEntity m = (SimpleMachineBlockEntity) helper.getBlockEntity(pos);
        m.getCore().setWorkspaceId(ws);
        m.getCore().setProgramName(file);
        ProgramSync.save(helper.getLevel().getServer(), ws, file, code, null);
        return m;
    }

    private static MachineHost start(GameTestHelper helper, String ws, String code) {
        SimpleMachineBlockEntity m = place(helper, POS, ws, "startup.cs", code);
        MachineHost h = m.getCore().script();
        helper.assertTrue(h != null, "サーバーのマシンにはスクリプトのホストがある");
        h.start("");
        return h;
    }

    private static boolean logged(MachineHost h, String text) {
        for (String line : h.log()) if (line.contains(text)) return true;
        return false;
    }

    private static int count(MachineHost h, String text) {
        int n = 0;
        for (String line : h.log()) if (line.contains(text)) n++;
        return n;
    }

    private static void cleanup(MinecraftServer server, String ws) {
        ServerProgramData.workspaces.remove(ws);
        WorkspaceManager.deleteWorkspace(server, ws);
        try {
            Path dir = WorkspaceManager.getBaseDir(server).resolve(ws);
            if (Files.exists(dir)) {
                try (var s = Files.walk(dir)) {
                    s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        } catch (Exception ignored) {
        }
    }

    // ==========================================
    // 起動・イベント
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void mainRunsAndLogsToTheTerminal(GameTestHelper helper) {
        String ws = freshWorkspace();
        MachineHost h = start(helper, ws, """
                public class Program : MachineScript {
                    public override void Main() {
                        Machine.SetLabel("gt");
                        Console.WriteLine("hello " + Machine.GetLabel());
                    }
                }
                """);
        helper.assertTrue(h.isRunning(), "起動した: " + h.log());
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(h, "hello gt"), "console.log が端末に出る: " + h.log());
            helper.assertTrue(h.machine().getCore().getMachineLabel().equals("gt"), "ホストの関数がワールドを変える");
            helper.assertTrue(!h.isRunning(), "main が終わり購読もなければ止まる（終わったことを端末に出す）");
            cleanup(helper.getLevel().getServer(), ws);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 80)
    public static void tickAndNetReceiveEventsReachSubscribers(GameTestHelper helper) {
        String ws = freshWorkspace();
        MachineHost h = start(helper, ws, """
                public class Program : MachineScript {
                    public override void Main() {
                        int n = 0;
                        Tick += () => {
                            n = n + 1;
                            if (n == 5) {
                                Console.WriteLine("five");
                                Net.Send("127.0.0.1", 7, "ping");
                            }
                        };
                        NetReceive += (ip, port, data) => {
                            Console.WriteLine("got " + ip + " " + port + " " + data);
                        };
                        Net.SetConfig("10.0.0.2", "255.255.255.0", "10.0.0.1");
                    }
                }
                """);
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(h, "five"), "tick が届く: " + h.log());
            helper.assertTrue(logged(h, "got 127.0.0.1 7 ping"), "自分への net.send が net_receive に届く: " + h.log());
            helper.assertTrue(count(h, "five") == 1, "tick の関数は 1 回ずつ");
            cleanup(helper.getLevel().getServer(), ws);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void inventoryReadsAndMovesItemsInAChest(GameTestHelper helper) {
        String ws = freshWorkspace();
        helper.setBlock(POS.east(), Blocks.CHEST);
        ChestBlockEntity chest = (ChestBlockEntity) helper.getBlockEntity(POS.east());
        chest.setItem(0, new ItemStack(Items.COBBLESTONE, 10));
        MachineHost h = start(helper, ws, """
                public class Program : MachineScript {
                    public override void Main() {
                        Console.WriteLine("size " + Inventory.GetInventorySize("self:east"));
                        Console.WriteLine("count " + Inventory.GetItemCount("self:east", 1));
                        Console.WriteLine("name " + Inventory.GetItemName("self:east", 1));
                        Console.WriteLine("moved " + Inventory.MoveItem("self:east", 1, 2, 4));
                        var found = Inventory.SearchItem("self:east", "minecraft:cobblestone");
                        Console.WriteLine("found " + found.Length + " " + found[0].Slot + " " + found[0].Count);
                        Console.WriteLine("missing " + Inventory.GetItemCount("nowhere", 1));
                    }
                }
                """);
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(h, "size 27"), "大きさ: " + h.log());
            helper.assertTrue(logged(h, "count 10"), "数");
            helper.assertTrue(logged(h, "name minecraft:cobblestone"), "名前");
            helper.assertTrue(logged(h, "moved True"), "動かした");
            helper.assertTrue(chest.getItem(0).getCount() == 6 && chest.getItem(1).getCount() == 4, "チェストの中身が変わる: " + chest.getItem(0) + " " + chest.getItem(1));
            helper.assertTrue(logged(h, "found 2 1 6"), "検索（{id, slot, count}[]）: " + h.log());
            helper.assertTrue(logged(h, "missing 0"), "見つからない対象は 0（誤りにしない）");
            cleanup(helper.getLevel().getServer(), ws);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void probeReportsRedstoneChangesToItsMainframe(GameTestHelper helper) {
        String ws = freshWorkspace();
        SimpleMachineBlockEntity m = place(helper, POS, ws, "startup.cs", """
                public class Program : MachineScript {
                    public override void Main() {
                        RedstoneChanged += (side, power) => {
                            if (side == Direction.East) Console.WriteLine($"east {power} {side} {(int)side}");
                        };
                        Console.WriteLine("input " + Redstone.GetAnalogRedstoneInput("self:west"));
                    }
                }
                """);
        // メインフレームの組み立ての代わりに、プローブの機能を持つ親機にする
        m.isMainframeMaster = true;
        m.getCore().activeFeatures.add(MainframeConstants.FEATURE_PROBE);
        helper.setBlock(POS.west(), Blocks.REDSTONE_BLOCK);
        BlockPos probePos = POS.north(2);
        helper.setBlock(probePos, ModRegistries.PROBE_BLOCK.get());
        ProbeBlockEntity probe = (ProbeBlockEntity) helper.getBlockEntity(probePos);
        probe.setMasterPos(helper.absolutePos(POS));
        MachineHost h = m.getCore().script();
        helper.assertTrue(h.start(""), "起動した: " + h.log());
        // プローブが入力の基準を取ってから、東の面に赤石を置く
        helper.runAfterDelay(5, () -> helper.setBlock(probePos.east(), Blocks.REDSTONE_BLOCK));
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(h, "input 15"), "赤石の入力: " + h.log());
            // Direction は enum（PC-6a）: 文字は項目の名前、int にすると宣言の順の番号
            helper.assertTrue(logged(h, "east 15 East 4"), "プローブの面の変化が redstone のイベントになる: " + h.log());
            cleanup(helper.getLevel().getServer(), ws);
        });
    }

    // ==========================================
    // 誤り・動かさない場合
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 80)
    public static void aRuntimeErrorStopsOnlyThatTaskAndIsReported(GameTestHelper helper) {
        String ws = freshWorkspace();
        MachineHost h = start(helper, ws, """
                public class Program : MachineScript {
                    public override void Main() {
                        int n = 0;
                        Tick += () => {
                            n = n + 1;
                            if (n == 10) Console.WriteLine("still alive");
                        };
                        var broken = Json.Parse("{");
                        Console.WriteLine("unreachable");
                    }
                }
                """);
        helper.succeedWhen(() -> {
            helper.assertTrue(h.instance() != null && h.instance().errorCount() >= 1, "誤りを数える");
            helper.assertTrue(h.log().stream().anyMatch(l -> l.startsWith("§c") && l.contains("8:")), "位置付きの誤りが端末に出る: " + h.log());
            helper.assertTrue(!logged(h, "unreachable"), "誤りの後は動かない");
            helper.assertTrue(logged(h, "still alive"), "購読した関数は動き続ける: " + h.log());
            helper.assertTrue(h.isRunning(), "プログラムは止まらない");
            cleanup(helper.getLevel().getServer(), ws);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void programsWithTypeErrorsDoNotStart(GameTestHelper helper) {
        String ws = freshWorkspace();
        MachineHost h = start(helper, ws, """
                public class Program : MachineScript {
                    public override void Main() {
                        int x = "text";
                    }
                }
                """);
        helper.assertTrue(!h.isRunning(), "誤りのあるプログラムは動かさない");
        helper.assertTrue(h.log().stream().anyMatch(l -> l.contains("3:")), "位置付きの誤り: " + h.log());
        cleanup(helper.getLevel().getServer(), ws);
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void commandsNeedTheUpgradeAndFilesStayInTheWorkspace(GameTestHelper helper) {
        String ws = freshWorkspace();
        String code = """
                public class Program : MachineScript {
                    public override void Main() {
                        var r = Commands.ExecCommand("time query daytime");
                        Console.WriteLine("cmd " + r.Success);
                        Fs.SaveFile("notes/a.txt", "saved");
                        string? text = Fs.ReadFile("notes/a.txt");
                        if (text != null) Console.WriteLine("read " + text);
                        Console.WriteLine("escape " + Fs.SaveFile("../escape.txt", "x"));
                    }
                }
                """;
        MachineHost h = start(helper, ws, code);
        helper.assertTrue(!h.isRunning(), "コマンドのアップグレードがなければ Commands がない: " + h.log());
        helper.assertTrue(logged(h, "Commands"), "使えない名前を示す: " + h.log());

        h.machine().getCore().persistentData.putBoolean("HasCommandUpgrade", true);
        helper.assertTrue(h.start(""), "アップグレードがあれば動く: " + h.log());
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(h, "cmd True"), "コマンドを実行した: " + h.log());
            helper.assertTrue(logged(h, "read saved"), "ワークスペースの中に書いて読む");
            helper.assertTrue(logged(h, "escape False"), "外へは書かない");
            helper.assertTrue(!Files.exists(WorkspaceManager.getBaseDir(helper.getLevel().getServer()).resolve("escape.txt")), "外のファイルがない");
            cleanup(helper.getLevel().getServer(), ws);
        });
    }

    // ==========================================
    // 保存・除去・停止
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void savedStateResumesWithoutRerunningMain(GameTestHelper helper) {
        String ws = freshWorkspace();
        MachineHost first = start(helper, ws, """
                public class Program : MachineScript {
                    enum Phase { Counting, Done }
                    // PC-6i: プロパティ・static・初期値での呼び出し
                    static readonly int Goal = Forty();
                    static int Forty() => 40;
                    static int n;
                    int boot = Boot();
                    Phase phase { get; set; } = Phase.Counting;
                    bool Reached => n == Goal && this.boot == 1;

                    static int Boot() {
                        Console.WriteLine("boot");
                        return 1;
                    }

                    public override void Main() {
                        Console.WriteLine("started");
                        Direction facing = Direction.West;
                        Tick += () => {
                            n = n + 1;
                            if (Reached) {
                                this.phase = Phase.Done;
                                Console.WriteLine($"forty {phase} {facing}");
                            }
                        };
                    }
                }
                """);
        var registries = helper.getLevel().registryAccess();
        helper.runAfterDelay(15, () -> {
            helper.assertTrue(first.isRunning() && logged(first, "started") && logged(first, "boot"), "動いている: " + first.log());
            SimpleMachineBlockEntity old = first.machine();
            CompoundTag saved = old.saveWithFullMetadata(registries);
            helper.assertTrue(saved.contains("LunexScript"), "実行状態を NBT に書く");
            helper.setBlock(POS, Blocks.AIR);
            helper.assertTrue(first.isDisposed(), "除去でホストを片付ける");
            helper.setBlock(POS, ModRegistries.SIMPLE_MACHINE.get());
            SimpleMachineBlockEntity fresh = (SimpleMachineBlockEntity) helper.getBlockEntity(POS);
            fresh.loadWithComponents(saved, registries);
            MachineHost second = fresh.getCore().script();
            helper.assertTrue(second != first, "新しいホスト");
            helper.succeedWhen(() -> {
                helper.assertTrue(second.isRunning(), "続きから動く: " + second.log());
                helper.assertTrue(logged(second, "forty Done West"), "static の n が続きから数え、プロパティの enum の値も戻る（PC-6a・PC-6i）: " + second.log());
                helper.assertTrue(!logged(second, "started") && !logged(second, "boot"), "初期値と main をやり直さない: " + second.log());
                cleanup(helper.getLevel().getServer(), ws);
            });
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void changedProgramsAreNotResumed(GameTestHelper helper) {
        String ws = freshWorkspace();
        MachineHost first = start(helper, ws, """
                public class Program : MachineScript {
                    public override void Main() {
                        Tick += () => { };
                    }
                }
                """);
        var registries = helper.getLevel().registryAccess();
        helper.runAfterDelay(3, () -> {
            CompoundTag saved = first.machine().saveWithFullMetadata(registries);
            helper.setBlock(POS, Blocks.AIR);
            ProgramSync.save(helper.getLevel().getServer(), ws, "startup.cs", "public class Program : MachineScript {\npublic override void Main() {\n    Console.WriteLine(\"v2\");\n}\n}\n", null);
            helper.setBlock(POS, ModRegistries.SIMPLE_MACHINE.get());
            SimpleMachineBlockEntity fresh = (SimpleMachineBlockEntity) helper.getBlockEntity(POS);
            fresh.loadWithComponents(saved, registries);
            MachineHost second = fresh.getCore().script();
            helper.succeedWhen(() -> {
                helper.assertTrue(second.hasRejectedState(), "戻せなかった状態を残す: " + second.log());
                helper.assertTrue(!second.isRunning(), "勝手に main からやり直さない");
                helper.assertTrue(!logged(second, "v2"), "新しい main を動かさない");
                CompoundTag again = fresh.saveWithFullMetadata(registries);
                helper.assertTrue(again.getCompound("LunexScript").contains("Rejected"), "次の保存にも元のデータを残す");
                cleanup(helper.getLevel().getServer(), ws);
            });
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void shutdownAndRebootFromTheScript(GameTestHelper helper) {
        String ws = freshWorkspace();
        MachineHost h = start(helper, ws, """
                public class Program : MachineScript {
                    public override void Main() {
                        Console.WriteLine("boot");
                        if (!Fs.Exists("rebooted")) {
                            Fs.SaveFile("rebooted", "1");
                            Machine.Reboot("self");
                        } else {
                            Machine.Shutdown("self");
                        }
                    }
                }
                """);
        helper.succeedWhen(() -> {
            helper.assertTrue(count(h, "boot") == 2, "reboot で main を 1 回やり直す: " + h.log());
            helper.assertTrue(!h.isRunning(), "shutdown で止まる");
            cleanup(helper.getLevel().getServer(), ws);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void anEndlessLoopDoesNotStopOtherMachines(GameTestHelper helper) {
        String ws = freshWorkspace();
        String ws2 = freshWorkspace();
        MachineHost busy = start(helper, ws, """
                public class Program : MachineScript {
                    public override void Main() {
                        int i = 0;
                        while (true) { i = i + 1; }
                    }
                }
                """);
        SimpleMachineBlockEntity other = place(helper, POS.east(2), ws2, "startup.cs", """
                public class Program : MachineScript {
                    public override void Main() {
                        int n = 0;
                        Tick += () => {
                            n = n + 1;
                            if (n == 20) Console.WriteLine("twenty");
                        };
                    }
                }
                """);
        MachineHost calm = other.getCore().script();
        calm.start("");
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(calm, "twenty"), "他のマシンが進む: " + calm.log());
            helper.assertTrue(busy.isRunning(), "ループのマシンも止めずに分けて進める");
            helper.assertTrue(MachineScripts.activeHosts() >= 2, "動いているマシン");
            busy.stop();
            cleanup(helper.getLevel().getServer(), ws);
            cleanup(helper.getLevel().getServer(), ws2);
        });
    }

    // ==========================================
    // 端末・拡張
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void consoleLinesRunAndExport(GameTestHelper helper) {
        String ws = freshWorkspace();
        SimpleMachineBlockEntity m = place(helper, POS, ws, "startup.cs", "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n");
        MachineHost h = m.getCore().script();
        helper.assertTrue(h.execute("1 + 2"), "式の行: " + h.log());
        helper.assertTrue(h.execute("Machine.SetLabel(\"from-console\")"), "文の行: " + h.log());
        helper.assertTrue(!h.execute("int x = ;"), "誤りのある行は動かさない");
        helper.assertTrue(h.execute("int a = 1;"), "変数の宣言");
        helper.assertTrue(!h.execute("a"), "変数は次の行に残らない");
        helper.assertTrue(h.execute("Console.WriteLine(GtAddon.Ping(\"x\"))"), "拡張 MOD の関数: " + h.log());
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(h, "3"), "式の値を出す: " + h.log());
            helper.assertTrue(m.getCore().getMachineLabel().equals("from-console"), "文を動かす");
            helper.assertTrue(logged(h, "pong:x"), "拡張 MOD のモジュールが持つ実装: " + h.log());
            helper.assertTrue(h.consoleCount() == 0, "終わった行は片付ける");
            String exported = h.exportProgram();
            helper.assertTrue(exported.startsWith("public class Program : MachineScript {\n    public override void Main() {") && exported.contains("Machine.SetLabel(\"from-console\");"), "書き出し: " + exported);
            cleanup(helper.getLevel().getServer(), ws);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void removingTheMachineStopsItsProgram(GameTestHelper helper) {
        String ws = freshWorkspace();
        MachineHost h = start(helper, ws, """
                public class Program : MachineScript {
                    public override void Main() {
                        Tick += () => { };
                    }
                }
                """);
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(h.isRunning(), "動いている");
            helper.setBlock(POS, Blocks.AIR);
            helper.assertTrue(h.isDisposed() && !h.isRunning(), "除去で止まる");
            helper.assertTrue(h.instance() == null, "実行状態を放す");
            cleanup(helper.getLevel().getServer(), ws);
            helper.succeed();
        });
    }
}
