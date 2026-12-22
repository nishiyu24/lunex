package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import com.nishiyu.lunex.network.ProgramPackets;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.network.ServerProgramData;
import com.nishiyu.lunex.network.WorkspaceAccess;
import com.nishiyu.lunex.network.packet.c2s.AppMessageC2SPacket;
import com.nishiyu.lunex.script.ScriptBundle;
import com.nishiyu.lunex.script.ai.AiDefinition;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.machine.MachineHost;
import com.nishiyu.lunex.script.mob.MobHost;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 補助クラス（ほかのファイルの {@code public static class}。PC-7b）を 4 つのホストで使う。
 * <ul>
 *   <li>マシン・モブ: 同じワークスペースのファイル。使わない補助クラスの誤りでは止まらない。実行時の誤りにはファイルの名前が付く</li>
 *   <li>続きから動かす: 補助クラスを直した後は戻せない（{@code PROGRAM_CHANGED}）。コメントだけなら戻せる</li>
 *   <li>画面: {@code Screen.Load} が、使う補助クラスだけを一緒に送る</li>
 *   <li>共有 AI: 同じ名前空間の {@code lunex_ai/lib/}。定義の一覧には出ず、直すと使っている定義だけを作り直す</li>
 *   <li>エディタ: ワークスペースのファイルの一覧と、まとめた保存。読み書きの権限は 1 つのファイルと同じ</li>
 * </ul>
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class HelperClassGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos POS = new BlockPos(3, 2, 3);

    private static final String TEXT = """
            public static class Text {
                public static string Loud(string s) => s.ToUpper() + "!";

                public static int At(List<int> a, int i) {
                    return a[i];
                }
            }
            """;
    private static final String BROKEN = "public static class Broken {\n    public static int F() => \"x\";\n}\n";

    private static String machine(String body) {
        return "public class Program : MachineScript {\n    public override void Main() {\n" + body.indent(8) + "    }\n}\n";
    }

    private static void save(GameTestHelper helper, String ws, String file, String code) {
        ProgramSync.SaveResult r = ProgramSync.save(helper.getLevel().getServer(), ws, file, code, null);
        helper.assertTrue(r.status() == ProgramSync.Status.SAVED, file + ": " + r);
    }

    private static MachineHost machineHost(GameTestHelper helper, String ws, String code) {
        helper.setBlock(POS, ModRegistries.SIMPLE_MACHINE.get());
        SimpleMachineBlockEntity m = (SimpleMachineBlockEntity) helper.getBlockEntity(POS);
        m.getCore().setWorkspaceId(ws);
        m.getCore().setProgramName("startup.cs");
        save(helper, ws, "startup.cs", code);
        return m.getCore().script();
    }

    private static String workspace() {
        return "gt_help_" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static boolean logged(List<String> log, String text) {
        return log.stream().anyMatch(l -> l.contains(text));
    }

    private static void cleanup(GameTestHelper helper, String ws) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerProgramData.workspaces.remove(ws);
        try {
            var dir = WorkspaceManager.getBaseDir(server).resolve(ws);
            if (Files.exists(dir)) {
                try (var s = Files.walk(dir)) {
                    s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        } catch (Exception ignored) {
        }
    }

    // ==========================================
    // マシン
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void machinesUseHelpersAndIgnoreUnusedBrokenOnes(GameTestHelper helper) {
        String ws = workspace();
        save(helper, ws, "lib/Text.cs", TEXT);
        save(helper, ws, "Broken.cs", BROKEN);
        MachineHost h = machineHost(helper, ws, machine("Console.WriteLine(Text.Loud(\"hi\"));\nConsole.WriteLine(Text.At([1], 4));"));
        helper.assertTrue(h.start(""), "使わない Broken の誤りでは止まらない: " + h.log());
        helper.assertTrue(h.execute("Text.Loud(\"line\")"), "端末の 1 行からも使える: " + h.log());
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(h.log(), "HI!"), h.log().toString());
            helper.assertTrue(logged(h.log(), "LINE!"), h.log().toString());
            helper.assertTrue(logged(h.log(), "lib/Text.cs:5:"), "実行時の誤りの位置にファイルの名前: " + h.log());
            cleanup(helper, ws);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void aBrokenHelperStopsOnlyTheProgramsThatUseIt(GameTestHelper helper) {
        String ws = workspace();
        save(helper, ws, "Broken.cs", BROKEN);
        MachineHost h = machineHost(helper, ws, machine("Console.WriteLine(Broken.F());"));
        helper.assertTrue(!h.start(""), "使っていれば起動しない");
        helper.assertTrue(logged(h.log(), "Broken.cs:2:"), h.log().toString());
        helper.assertTrue(!h.start("Broken.cs"), "補助クラスのファイルは起動できない");
        cleanup(helper, ws);
        helper.succeed();
    }

    /** 続きから動かす: 保存と読み込みの間に補助クラスを変える。 */
    private static void restoreAfter(GameTestHelper helper, String nextHelper, boolean resumes) {
        String ws = workspace();
        save(helper, ws, "lib/Text.cs", TEXT);
        MachineHost h = machineHost(helper, ws, machine("int n = 0;\nTick += () => {\n    n = n + 1;\n    Console.WriteLine(Text.Loud(\"t\" + n));\n};"));
        helper.assertTrue(h.start(""), h.log().toString());
        CompoundTag[] saved = {null};
        MachineHost[] next = {null};
        helper.runAfterDelay(10, () -> {
            helper.assertTrue(logged(h.log(), "T3!"), h.log().toString());
            SimpleMachineBlockEntity old = (SimpleMachineBlockEntity) helper.getBlockEntity(POS);
            saved[0] = old.saveWithoutMetadata(helper.getLevel().registryAccess());
            helper.setBlock(POS, net.minecraft.world.level.block.Blocks.AIR);
            save(helper, ws, "lib/Text.cs", nextHelper);
            helper.setBlock(POS, ModRegistries.SIMPLE_MACHINE.get());
            SimpleMachineBlockEntity m = (SimpleMachineBlockEntity) helper.getBlockEntity(POS);
            m.loadWithComponents(saved[0], helper.getLevel().registryAccess());
            next[0] = m.getCore().script();
        });
        helper.runAfterDelay(25, () -> {
            if (resumes) {
                helper.assertTrue(next[0].isRunning() && next[0].rejectedReason().isEmpty(), next[0].rejectedReason() + " " + next[0].log());
                helper.assertTrue(logged(next[0].log(), "T15!"), "続きから数える: " + next[0].log());
            } else {
                helper.assertTrue(!next[0].isRunning(), "止めたまま: " + next[0].log());
                helper.assertTrue(next[0].rejectedReason().equals("PROGRAM_CHANGED"), next[0].rejectedReason());
                helper.assertTrue(next[0].start(""), "起動し直せば Main から動く: " + next[0].log());
            }
            cleanup(helper, ws);
            helper.succeed();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void aChangedHelperRejectsTheSavedState(GameTestHelper helper) {
        restoreAfter(helper, TEXT.replace("\"!\"", "\"?\""), false);
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void commentsInAHelperKeepTheSavedState(GameTestHelper helper) {
        restoreAfter(helper, "// 注\n" + TEXT.replace("return a[i];", "return a[i]; // 注"), true);
    }

    /** 自作ブロックのラベル（PC-7c）は実行に影響しないので、付けても続きから動く。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void aBlockLabelInAHelperKeepsTheSavedState(GameTestHelper helper) {
        restoreAfter(helper, TEXT.replace("    public static string Loud", "    [Block(\"{s} を叫ぶ\")]\n    public static string Loud"), true);
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void screenScriptsAreSentWithTheirHelpers(GameTestHelper helper) {
        String ws = workspace();
        save(helper, ws, "lib/Text.cs", TEXT);
        save(helper, ws, "Broken.cs", BROKEN);
        String screen = "public class Program : ScreenScript { public override void Main() { Console.WriteLine(Text.Loud(\"s\")); } }";
        MachineHost h = machineHost(helper, ws, machine("Console.WriteLine(Text.Loud(\"m\"));"));
        helper.assertTrue(h.start(""), h.log().toString());
        ScriptBundle.Unpacked u = ScriptBundle.unpack(h.withHelpers(screen));
        helper.assertTrue(u.program().equals(screen) && u.files().stream().map(Source::name).toList().equals(List.of("lib/Text.cs")), u.toString());
        cleanup(helper, ws);
        helper.succeed();
    }

    // ==========================================
    // モブ
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void mobsUseHelpersOfTheirWorkspace(GameTestHelper helper) {
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), new Vec3(3.5, 2, 3.5));
        mob.initializeMob(List.of(), List.of(), List.of(ModBehaviors.MECHANICAL.getId()), 0, BioMobGenerator.calculateStatus(Map.of(), List.of()));
        mob.energy.setStored(10_000);
        String ws = workspace();
        mob.workspaceId = ws;
        mob.programName = "test.cs";
        save(helper, ws, "lib/Text.cs", TEXT + "\n");
        save(helper, ws, "Walk.cs", "public static class Walk {\n    public static async Task<string> Turn(Mob m) {\n        bool ok = await m.TurnRight();\n        return Text.Loud(\"turned \" + ok);\n    }\n}\n");
        save(helper, ws, "Broken.cs", BROKEN);
        save(helper, ws, "test.cs", """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        Console.WriteLine(await Walk.Turn(mob));
                        Console.WriteLine(Text.At([1], 9));
                    }
                }
                """);
        MobHost host = mob.script();
        helper.assertTrue(host.start(""), mob.getPersistentData().getString("LastError"));
        helper.succeedWhen(() -> {
            helper.assertTrue(logged(host.log(), "TURNED TRUE!"), "補助クラスの中で待ち、ほかの補助クラスも使う: " + host.log());
            helper.assertTrue(mob.getPersistentData().getString("LastError").contains("lib/Text.cs:5:"), mob.getPersistentData().getString("LastError"));
            cleanup(helper, ws);
        });
    }

    // ==========================================
    // 共有 AI
    // ==========================================

    private static String ai(String range) {
        return "public class Program : AiScript {\n    public override Node Main(Mob mob) {\n        bool near = " + range + ";\n        return Bt.Run(() => mob.LookAround());\n    }\n}\n";
    }

    private static final String RULES = "public static class TargetRules {\n    public static bool Near(double d) => d < 8;\n}\n";

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void sharedAiUsesTheLibFolderOfItsNamespace(GameTestHelper helper) {
        String user = "gt_help:user";
        String plain = "gt_help:plain";
        String far = "gt_help2:far";
        String lib = "gt_help:lib/target_rules";
        AiDefinitions.putForTest(lib, RULES);
        AiDefinitions.putForTest("gt_help:lib/broken", BROKEN);
        AiDefinitions.putForTest(user, ai("TargetRules.Near(3)"));
        AiDefinitions.putForTest(plain, ai("true"));
        AiDefinitions.putForTest(far, ai("TargetRules.Near(3)"));
        List<String> ids = List.of(user, plain, far, lib, "gt_help:lib/broken");
        try {
            helper.assertTrue(AiDefinitions.get(user) != null, "lib/ の補助クラスを使える: " + AiDefinitions.problem(user));
            helper.assertTrue(AiDefinitions.get(plain) != null, "使わない補助クラスの誤りは関係ない");
            helper.assertTrue(AiDefinitions.get(far) == null, "ほかの名前空間からは使えない");
            helper.assertTrue(AiDefinitions.all().keySet().stream().noneMatch(AiDefinition::isLibrary), "一覧に補助クラスは出ない");
            helper.assertTrue(AiDefinitions.problems().keySet().stream().noneMatch(AiDefinition::isLibrary), "補助クラスは AI として検査しない");

            CustomBioMobEntity mob = BioMobBehaviorGameTests.spawn(helper, POS, List.of(), List.of("wander"), 0);
            mob.ai.assign(user);
            long first = AiDefinitions.get(user).version();
            long same = AiDefinitions.get(plain).version();
            helper.runAfterDelay(5, () -> {
                helper.assertTrue(mob.ai.isRunning(), mob.ai.describe());
                AiDefinitions.putForTest(lib, RULES.replace("8", "9"));
                helper.assertTrue(AiDefinitions.get(user).version() != first, "使っている定義だけを作り直す");
                helper.assertTrue(AiDefinitions.get(plain).version() == same, "使っていない定義はそのまま");
                long good = AiDefinitions.get(user).version();
                AiDefinitions.putForTest(lib, RULES.replace("Near", "Close"));
                helper.assertTrue(AiDefinitions.get(user).version() == good, "補助クラスのせいで誤りになったら、今の版を使い続ける");
                helper.assertTrue(AiDefinitions.problem(user) != null, "誤りを記録する");
                AiDefinitions.putForTest(lib, RULES.replace("8", "9"));
                helper.assertTrue(AiDefinitions.get(user).version() == good && AiDefinitions.problem(user) == null, "元に戻せば誤りも消える");
            });
            helper.runAfterDelay(10, () -> {
                helper.assertTrue(mob.ai.isRunning() && mob.ai.agent().definition() == AiDefinitions.get(user), "世代交代: " + mob.ai.describe());
                ids.forEach(id -> AiDefinitions.putForTest(id, null));
                helper.succeed();
            });
        } catch (RuntimeException e) {
            ids.forEach(id -> AiDefinitions.putForTest(id, null));
            throw e;
        }
    }

    /** 本物のデータパック（{@code src/gametest/resources}）の {@code lunex_ai/lib/} を読む。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void dataPackLibrariesAreLoaded(GameTestHelper helper) {
        helper.assertTrue(AiDefinitions.get("lunex_gametest:library_user") != null, "補助クラスを使う定義: " + AiDefinitions.problem("lunex_gametest:library_user"));
        helper.assertTrue(AiDefinitions.get("lunex_gametest:lib/guard_rules") == null, "lib/ は定義にならない");
        helper.assertTrue(AiDefinitions.problem("lunex_gametest:lib/guard_rules") == null, "誤りとしても出ない");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void worldAiFilesAreSavedTogether(GameTestHelper helper) {
        MinecraftServer s = helper.getLevel().getServer();
        String dir = "gt" + UUID.randomUUID().toString().substring(0, 6);
        String lib = "lib/" + dir + "/target_rules.cs";
        String def = dir + "/guard.cs";
        String none = ProgramFiles.revision("");
        try {
            helper.assertTrue(AiDefinitions.saveWorldFile(s, lib, BROKEN, none).reason().equals("errors"), "誤りのある補助クラスは保存しない");
            helper.assertTrue(AiDefinitions.saveWorldFile(s, lib, RULES, none).status().equals("saved"), "補助クラスは AI の定義としては検査しない");
            helper.assertTrue(AiDefinitions.saveWorldFile(s, def, ai("TargetRules.Near(3)"), none).status().equals("saved"), "使う定義");
            helper.assertTrue(AiDefinitions.get("world:" + def.replace(".cs", "")) != null, "読み込んだ");
            helper.assertTrue(AiDefinitions.worldSources(s).stream().map(Source::name).toList().containsAll(List.of(lib, def)), "エディタに渡す一覧");

            String rules = RULES.replace("Near", "Close");
            String guard = ai("TargetRules.Close(3)");
            ProgramSync.Change a = new ProgramSync.Change(lib, rules, ProgramFiles.revision(RULES));
            ProgramSync.Change stale = new ProgramSync.Change(def, guard, none);
            helper.assertTrue(AiDefinitions.saveWorldFiles(s, List.of(a, stale)).reason().equals("conflict:" + def), "版が 1 つ違う");
            helper.assertTrue(AiDefinitions.readWorldFile(s, lib).equals(RULES), "どれも書かない");
            ProgramSync.Change b = new ProgramSync.Change(def, guard, ProgramFiles.revision(ai("TargetRules.Near(3)")));
            helper.assertTrue(AiDefinitions.saveWorldFiles(s, List.of(b)).reason().equals("errors"), "定義だけでは誤りになる");
            helper.assertTrue(AiDefinitions.saveWorldFiles(s, List.of(b, a)).status().equals("saved"), "まとめてなら保存できる");
            helper.assertTrue(AiDefinitions.get("world:" + def.replace(".cs", "")).source().equals(guard), "新しい定義");
            helper.succeed();
        } finally {
            AiDefinitions.deleteWorldFile(s, def);
            AiDefinitions.deleteWorldFile(s, lib);
            AiDefinitions.worldFolder(s).resolve(dir).toFile().delete();
            AiDefinitions.worldFolder(s).resolve("lib/" + dir).toFile().delete();
        }
    }

    // ==========================================
    // エディタとのやり取り
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void savingSeveralFilesIsAllOrNothing(GameTestHelper helper) {
        MinecraftServer s = helper.getLevel().getServer();
        String ws = workspace();
        try {
            save(helper, ws, "lib/Text.cs", TEXT);
            save(helper, ws, "a.cs", "A");
            save(helper, ws, "page.html", "<p>");
            helper.assertTrue(ProgramSync.sources(ws).stream().map(Source::name).toList().equals(List.of("a.cs", "lib/Text.cs")), ProgramSync.sources(ws).toString());
            ProgramSync.Change ok = new ProgramSync.Change("a.cs", "A2", ProgramFiles.revision("A"));
            helper.assertTrue(ProgramSync.saveAll(s, ws, List.of(ok, new ProgramSync.Change("lib/Text.cs", "T2", "old"))).reason().equals("conflict:lib/Text.cs"), "版が違う");
            helper.assertTrue(ProgramSync.saveAll(s, ws, List.of(ok, new ProgramSync.Change("../x.cs", "x", ""))).reason().equals("bad_name"), "名前");
            helper.assertTrue(ProgramSync.saveAll(s, ws, List.of(ok, new ProgramSync.Change("page.html", "x", ProgramFiles.revision("<p>")))).reason().equals("bad_name"), ".cs だけ");
            helper.assertTrue(ProgramSync.read(s, ws, "a.cs").equals("A"), "どれも書かない");
            helper.assertTrue(ProgramSync.saveAll(s, ws, List.of(ok, new ProgramSync.Change("lib/Text.cs", "T2", ProgramFiles.revision(TEXT)))).status() == ProgramSync.Status.SAVED, "すべて合えば書く");
            helper.assertTrue(ProgramSync.read(s, ws, "a.cs").equals("A2") && ProgramSync.read(s, ws, "lib/Text.cs").equals("T2"), "書いた");
            helper.assertTrue(ProgramSync.sources("../" + ws).isEmpty(), "外は読まない");
            helper.succeed();
        } finally {
            cleanup(helper, ws);
        }
    }

    /** 大きいワークスペースは何回かに分けて届く。64 KiB を超える文字と日本語も欠けない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void theFileListIsSentInPartsToThoseWhoMayEdit(GameTestHelper helper) {
        String ws = workspace();
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        try {
            for (int i = 0; i < 6; i++) save(helper, ws, "f" + i + ".cs", "// " + "棚".repeat(50_000) + i);
            CompoundTag ask = new CompoundTag();
            ask.putString("workspace", ws);
            ask.putString("requestId", "r");
            boolean free = WorkspaceAccess.canEdit(player, ws);
            if (!free) {
                CompoundTag no = AppMessageC2SPacket.sourcesReply(player, ask);
                helper.assertTrue(no.getString("error").equals("permission") && !no.contains("files"), "開いていないワークスペースは読めない");
                CompoundTag change = ProgramPackets.changes(ws, List.of(new ProgramSync.Change("f0.cs", "x", ProgramFiles.revision(ProgramSync.read(player.getServer(), ws, "f0.cs")))));
                helper.assertTrue(AppMessageC2SPacket.saveAllReply(player, change).getString("reason").equals("permission"), "書けない");
            }
            WorkspaceAccess.grant(player, ws);
            List<Source> all = new ArrayList<>();
            int parts = 0;
            int from = 0;
            do {
                ask.putInt("from", from);
                CompoundTag reply = AppMessageC2SPacket.sourcesReply(player, ask);
                helper.assertTrue(reply.getString("requestId").equals("r"), "要求 ID");
                helper.assertTrue(reply.sizeInBytes() < 2_000_000, "1 つのパケットに入る: " + reply.sizeInBytes());
                all.addAll(ProgramPackets.readSources(reply));
                from = reply.getInt("next");
                parts++;
            } while (from > 0);
            helper.assertTrue(parts > 1 && all.size() == 6, parts + " 回、" + all.size() + " 個");
            helper.assertTrue(all.get(5).text().equals("// " + "棚".repeat(50_000) + 5), "中身が欠けない");
            CompoundTag change = ProgramPackets.changes(ws, List.of(new ProgramSync.Change("f0.cs", "x", ProgramFiles.revision(all.get(0).text()))));
            helper.assertTrue(AppMessageC2SPacket.saveAllReply(player, change).getString("status").equals("saved"), "開いた人は保存できる");
            helper.assertTrue(!free, "権限のない人の確認をした");
            // 共有 AI の定義は誰でも読めるが、書けるのは権限 2 だけ
            ask.putString("workspace", AiDefinitions.FOLDER);
            ask.putInt("from", 0);
            helper.assertTrue(!AppMessageC2SPacket.sourcesReply(player, ask).contains("error"), "共有 AI は読める");
            helper.assertTrue(AppMessageC2SPacket.saveAllReply(player, ProgramPackets.changes(AiDefinitions.FOLDER, List.of())).getString("reason").equals("permission"), "共有 AI は書けない");
            helper.succeed();
        } finally {
            player.discard();
            cleanup(helper, ws);
        }
    }
}
