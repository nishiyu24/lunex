package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.common.Config;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.common.util.WorkspaceFiles.Status;
import com.nishiyu.lunex.network.ProgramPackets;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.network.WorkspaceAccess;
import com.nishiyu.lunex.network.packet.c2s.AppMessageC2SPacket;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import com.nishiyu.lunex.script.editor.ScriptEditorService;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.machine.MachineConsole;
import com.nishiyu.lunex.script.machine.MachineHost;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * プログラムのファイルを失わない（S-1。DESIGN_PLAN.md B §6.2）。ファイルはディスクに直接置き、サーバーがまだ一度も読んでいない状態
 * （起動し直した直後と同じ）から、利用者と同じ入口（組み立てたマシンへのディスク、エディタとモブの設定画面のパケット）で操作する。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class ProgramStorageGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos POS = new BlockPos(3, 2, 3);
    private static final byte[] SHIFT_JIS = {(byte) 0x83, (byte) 0x65, (byte) 0x83, (byte) 0x58, (byte) 0x83, 0x67};
    private static final String PROGRAM = "public class Program : MachineScript {\n    public override void Main() {\n    }\n}\n";

    // ==========================================
    // 用意
    // ==========================================

    private static String workspace(String prefix) {
        return "gt_store_" + prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
    }

    static Path folder(String ws) {
        return FMLPaths.GAMEDIR.get().resolve(Config.WORKSPACE_DIR.get()).resolve(ws);
    }

    private static void put(String ws, String name, byte[] bytes) {
        try {
            Path p = folder(ws).resolve(name);
            Files.createDirectories(p.getParent());
            Files.write(p, bytes);
            Files.setLastModifiedTime(p, FileTime.fromMillis(1_700_000_000_000L)); // 書き直したら分かるように
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void put(String ws, String name, String text) {
        put(ws, name, text.getBytes(StandardCharsets.UTF_8));
    }

    /** 起動し直した直後のワークスペース: プログラム、データ、読めない文字、知らない拡張子、空のフォルダー。 */
    private static Map<String, String> seed(String ws) {
        put(ws, "startup.cs", PROGRAM);
        put(ws, "lib/Storage.cs", "public static class Storage {\n}\n");
        put(ws, "data.json", "{\"n\": 1}");
        put(ws, "old_notes.txt", SHIFT_JIS);
        put(ws, "legacy.cs", SHIFT_JIS);
        put(ws, "README.md", "# notes");
        put(ws, "icon.png", new byte[]{(byte) 0x89, 'P', 'N', 'G', 0, 1, 2, (byte) 0xff});
        try {
            Files.createDirectories(folder(ws).resolve("empty"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return contents(ws);
    }

    /** ワークスペースの中身すべて（名前 → 中身と更新時刻）。隠しファイルは除く。 */
    private static Map<String, String> contents(String ws) {
        Map<String, String> out = new TreeMap<>();
        Path root = folder(ws);
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.filter(x -> !x.equals(root)).toList()) {
                String name = root.relativize(p).toString().replace('\\', '/');
                if (p.getFileName().toString().startsWith(".")) continue;
                out.put(Files.isDirectory(p) ? name + "/" : name, Files.isDirectory(p) ? ""
                        : HexFormat.of().formatHex(Files.readAllBytes(p)) + "@" + Files.getLastModifiedTime(p).toMillis());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    private static String text(String ws, String name) {
        try {
            return Files.readString(folder(ws).resolve(name));
        } catch (IOException e) {
            return "(" + e.getClass().getSimpleName() + ")";
        }
    }

    /** {@code changed} のほかは、増えも減りも書き直されもしていない。 */
    private static void onlyChanged(GameTestHelper helper, String ws, Map<String, String> before, String... changed) {
        Map<String, String> a = new TreeMap<>(before);
        Map<String, String> b = contents(ws);
        for (String c : changed) {
            a.remove(c);
            b.remove(c);
        }
        helper.assertTrue(a.equals(b), "ほかのファイルが変わった。前 " + a.keySet() + "、後 " + b.keySet());
    }

    private static void quietly(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            // 試験の偽のプレイヤーには MOD のパケットを送れない（処理の本体は済んでいる）
            if (e.getMessage() == null || !e.getMessage().contains("may not be sent to the client")) throw e;
        }
    }

    private static void send(ServerPlayer player, String action, CompoundTag tag) {
        quietly(() -> new AppMessageC2SPacket("global", action, tag).handleFor(player));
    }

    private static void cleanup(String... workspaces) {
        for (String ws : workspaces) {
            if (!Files.exists(folder(ws))) continue;
            try (Stream<Path> s = Files.walk(folder(ws))) {
                s.sorted(Comparator.reverseOrder()).forEach(p -> {
                    p.toFile().setWritable(true);
                    p.toFile().delete();
                });
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** 単純なマシンと機械の枠を並べ、端末の {@code /assemble} で組み立てる。 */
    private static SimpleMachineBlockEntity assemble(GameTestHelper helper, ServerPlayer player, String ws) {
        helper.setBlock(POS, ModRegistries.SIMPLE_MACHINE.get());
        helper.setBlock(POS.east(), ModRegistries.MACHINE_FRAME.get());
        SimpleMachineBlockEntity m = (SimpleMachineBlockEntity) helper.getBlockEntity(POS);
        m.getCore().setWorkspaceId(ws);
        quietly(() -> MachineConsole.handle(m, player, "assemble", "", ""));
        helper.assertTrue(m.isMainframeMaster, "組み立てた: " + m.getCore().script().log());
        return m;
    }

    private static ItemStack disk(String name, String code) {
        ItemStack stack = new ItemStack(ModRegistries.PROGRAM_DISK.get());
        CompoundTag tag = new CompoundTag();
        tag.putString("ProgramName", name);
        tag.putString("ProgramCode", code);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    private static InteractionResult useDisk(GameTestHelper helper, Player player, ItemStack stack) {
        player.setShiftKeyDown(true);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockPos abs = helper.absolutePos(POS);
        InteractionResult[] out = {InteractionResult.PASS};
        quietly(() -> out[0] = stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(abs), Direction.UP, abs, false))));
        return out[0];
    }

    private static CustomBioMobEntity mob(GameTestHelper helper, String ws) {
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), new Vec3(3.5, 2, 3.5));
        mob.initializeMob(List.of(), List.of(), List.of(ModBehaviors.MECHANICAL.getId()), 0, BioMobGenerator.calculateStatus(Map.of(), List.of()));
        mob.workspaceId = ws;
        return mob;
    }

    private static CompoundTag program(String fullName, String code) {
        CompoundTag tag = new CompoundTag();
        tag.putString("programName", fullName);
        if (code != null) ProgramPackets.putText(tag, "code", code);
        return tag;
    }

    /** タブレットで設定画面を開いた人（ファイルも読み書きできる）。 */
    private static ServerPlayer openWithTablet(GameTestHelper helper, CustomBioMobEntity mob) {
        ServerPlayer player = TestPlayer.join(helper, mob.position().add(0, 0, 1.5)).player;
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModRegistries.PROGRAMMER_TABLET.get()));
        player.interactOn(mob, InteractionHand.MAIN_HAND);
        return player;
    }

    private static void mobCommand(ServerPlayer player, CustomBioMobEntity mob, String command, String arg) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("entityId", mob.getId());
        tag.putString("command", command);
        tag.putString("arg", arg);
        send(player, "bio_mob_command", tag);
    }

    // ==========================================
    // 起動し直した直後の操作（D-1）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void aDiskChangesOnlyItsOwnFile(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        String ws = workspace("disk");
        try {
            SimpleMachineBlockEntity m = assemble(helper, player, ws);
            Map<String, String> before = seed(ws);
            helper.assertTrue(useDisk(helper, player, disk("miner", "// miner")) == InteractionResult.SUCCESS, "入れた");
            helper.assertTrue(m.getCore().getWorkspaceId().equals(ws), "ワークスペースは変わらない");
            helper.assertTrue(text(ws, "miner.cs").equals("// miner"), "ディスクのプログラム");
            onlyChanged(helper, ws, before, "miner.cs");
            helper.succeed();
        } finally {
            cleanup(ws);
        }
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void theEditorChangesOnlyTheSavedFile(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        String ws = workspace("edit");
        try {
            Map<String, String> before = seed(ws);
            WorkspaceAccess.grant(player, ws);
            send(player, "sync_program", program(ws + "/startup.cs", "// new"));
            helper.assertTrue(text(ws, "startup.cs").equals("// new"), "保存した");
            onlyChanged(helper, ws, before, "startup.cs");
            send(player, "delete_program", program(ws + "/data.json", null));
            onlyChanged(helper, ws, before, "startup.cs", "data.json");
            helper.assertTrue(!Files.exists(folder(ws).resolve("data.json")), "頼まれたファイルは消す");
            helper.succeed();
        } finally {
            cleanup(ws);
        }
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void theMobFileManagerChangesOnlyTheChosenFile(GameTestHelper helper) {
        String ws = workspace("mob");
        try {
            CustomBioMobEntity mob = mob(helper, ws);
            ServerPlayer player = openWithTablet(helper, mob);
            Map<String, String> before = seed(ws);
            mobCommand(player, mob, "touch", "first");
            helper.assertTrue(Files.exists(folder(ws).resolve("first.cs")), "作った");
            onlyChanged(helper, ws, before, "first.cs");
            helper.succeed();
        } finally {
            cleanup(ws);
        }
    }

    // ==========================================
    // 書けないとき・読めないファイル（D-2・D-23）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void aDiskIsUsedUpOnlyWhenItsProgramWasWritten(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL); // サーバーの偽のプレイヤーは、いつもクリエイティブ（減らない）
        String ws = workspace("used");
        try {
            assemble(helper, helper.makeMockServerPlayerInLevel(), ws);
            Map<String, String> before = seed(ws);
            helper.assertTrue(folder(ws).resolve("startup.cs").toFile().setWritable(false), "書けないファイル");
            for (String name : new String[]{"legacy.cs", "startup", "../escape", ".hidden"}) {
                ItemStack stack = disk(name, "// new");
                helper.assertTrue(useDisk(helper, player, stack) == InteractionResult.FAIL, name + " は断る");
                helper.assertTrue(stack.getCount() == 1, name + ": ディスクは減らない");
                onlyChanged(helper, ws, before);
            }
            helper.assertTrue(!Files.exists(folder(ws).resolveSibling("escape.cs")), "外へ書かない");
            ItemStack stack = disk("miner", "// miner");
            helper.assertTrue(useDisk(helper, player, stack) == InteractionResult.SUCCESS && stack.isEmpty(), "書けたら使い切る");
            onlyChanged(helper, ws, before, "miner.cs");
            helper.succeed();
        } finally {
            cleanup(ws);
        }
    }

    private static CompoundTag ask(String key, String value) {
        CompoundTag tag = new CompoundTag();
        tag.putString(key, value);
        tag.putString("requestId", "r1");
        return tag;
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void theEditorIsToldWhyAFileCannotBeOpened(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        String ws = workspace("why");
        try {
            Map<String, String> before = seed(ws);
            CompoundTag closed = AppMessageC2SPacket.contentReply(player, ask("programName", ws + "/startup.cs"));
            helper.assertTrue(closed.getString("error").equals("permission") && !closed.contains("content"), "開いていない人には読ませない");
            WorkspaceAccess.grant(player, ws);

            CompoundTag bad = AppMessageC2SPacket.contentReply(player, ask("programName", ws + "/legacy.cs"));
            helper.assertTrue(bad.getString("error").equals("unreadable") && !bad.contains("content"), "空の内容として開かせない: " + bad);
            CompoundTag markdown = AppMessageC2SPacket.contentReply(player, ask("programName", ws + "/README.md"));
            helper.assertTrue(ProgramPackets.text(markdown, "content").equals("# notes"), "知らない拡張子: " + markdown);
            CompoundTag fresh = AppMessageC2SPacket.contentReply(player, ask("programName", ws + "/fresh.cs"));
            helper.assertTrue(!fresh.contains("error") && fresh.getString("revision").equals(ProgramFiles.revision("")), "ないファイルは新しいファイル");

            List<WorkspaceFiles.Entry> list = ProgramPackets.readNames(AppMessageC2SPacket.filesReply(player, ask("workspace", ws)));
            helper.assertTrue(list.stream().filter(e -> !e.text()).map(WorkspaceFiles.Entry::name).toList().equals(List.of("icon.png", "legacy.cs", "old_notes.txt")), "一覧の印: " + list);
            helper.assertTrue(list.contains(new WorkspaceFiles.Entry("empty/", true)), "空のフォルダー");

            CompoundTag blind = program(ws + "/legacy.cs", "// new");
            blind.putString("baseRevision", ProgramFiles.revision(""));
            send(player, "sync_program", blind);
            CompoundTag none = program(ws + "/startup.cs", null); // 中身のない要求
            send(player, "sync_program", none);
            onlyChanged(helper, ws, before);
            helper.succeed();
        } finally {
            cleanup(ws);
        }
    }

    /** パケットを送って受け取ったのと同じ（専用サーバーでは、この形で届く）。 */
    private static AppMessageC2SPacket overTheNetwork(GameTestHelper helper, AppMessageC2SPacket packet) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        AppMessageC2SPacket.STREAM_CODEC.encode(buf, packet);
        return AppMessageC2SPacket.STREAM_CODEC.decode(buf);
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void aFileOver64KiBSurvivesTheNetwork(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        String ws = workspace("big");
        try {
            WorkspaceAccess.grant(player, ws);
            String big = "// " + "棚".repeat(60_000);
            quietly(() -> overTheNetwork(helper, new AppMessageC2SPacket("global", "sync_program", program(ws + "/big.cs", big))).handleFor(player));
            helper.assertTrue(text(ws, "big.cs").equals(big), "保存した");
            CompoundTag reply = AppMessageC2SPacket.contentReply(player, ask("programName", ws + "/big.cs"));
            CompoundTag received = overTheNetwork(helper, new AppMessageC2SPacket("global", "x", reply)).payload();
            helper.assertTrue(ProgramPackets.text(received, "content").equals(big), "読み直した");

            put(ws, "huge.txt", "x".repeat(2_000_000));
            helper.assertTrue(AppMessageC2SPacket.contentReply(player, ask("programName", ws + "/huge.txt")).getString("error").equals("too_large"), "送れない大きさ");
            helper.succeed();
        } finally {
            cleanup(ws);
        }
    }

    // ==========================================
    // モブの設定画面
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void theMobFileManagerRenamesDeletesAndExplains(GameTestHelper helper) {
        String ws = workspace("tab");
        try {
            CustomBioMobEntity mob = mob(helper, ws);
            ServerPlayer player = openWithTablet(helper, mob);
            Map<String, String> before = seed(ws);
            CompoundTag rename = new CompoundTag();
            rename.putInt("entityId", mob.getId());
            rename.putString("command", "rename");
            rename.putString("arg", "data.json");
            rename.putString("to", "my data.json");
            send(player, "bio_mob_command", rename);
            helper.assertTrue(text(ws, "my data.json").equals("{\"n\": 1}"), "空白のある名前へ変える");
            onlyChanged(helper, ws, before, "data.json", "my data.json");
            mobCommand(player, mob, "rm", "lib/");
            helper.assertTrue(!Files.exists(folder(ws).resolve("lib")), "フォルダーを消す");
            onlyChanged(helper, ws, before, "data.json", "my data.json", "lib/", "lib/Storage.cs");
            before = contents(ws);

            refused(helper, ws, "rename", "startup.cs", "legacy.cs", Status.EXISTS);
            refused(helper, ws, "rename", "startup.cs", "../x.cs", Status.BAD_NAME);
            refused(helper, ws, "touch", "startup", "", Status.EXISTS);
            refused(helper, ws, "touch", ".x", "", Status.BAD_NAME);
            refused(helper, ws, "rm", "none.cs", "", Status.MISSING);
            refused(helper, ws, "rm", "", "", Status.BAD_NAME);
            onlyChanged(helper, ws, before);
            helper.assertTrue(AppMessageC2SPacket.fileCommand(ws, "create_grid_sample", "", "") == null, "見本を置く");
            helper.assertTrue(AppMessageC2SPacket.fileCommand(ws, "create_grid_sample", "", "") == null, "もうある見本はそのまま");
            Map<String, String> after = contents(ws);
            helper.assertTrue(after.size() > before.size() && after.entrySet().containsAll(before.entrySet()), "ほかは変わらない");
            helper.succeed();
        } finally {
            cleanup(ws);
        }
    }

    private static void refused(GameTestHelper helper, String ws, String command, String name, String to, Status expected) {
        WorkspaceFiles.Result r = AppMessageC2SPacket.fileCommand(ws, command, name, to);
        helper.assertTrue(r != null && r.status() == expected, command + " " + name + " → " + to + ": " + r);
    }

    // ==========================================
    // 実行・スクリプト・AI の定義
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void scriptsUseTheSameRulesForFiles(GameTestHelper helper) {
        String ws = workspace("fs");
        helper.setBlock(POS, ModRegistries.SIMPLE_MACHINE.get());
        MachineHost h = ((SimpleMachineBlockEntity) helper.getBlockEntity(POS)).getCore().script();
        h.machine().getCore().setWorkspaceId(ws);
        Map<String, String> before = seed(ws);
        put(ws, ".lunex-save.tmp", "half");
        ProgramSync.save(ws, "startup.cs", """
                public class Program : MachineScript {
                    public override void Main() {
                        Console.WriteLine("data " + Fs.ReadFile("data.json"));
                        Console.WriteLine("legacy " + (Fs.ReadFile("legacy.cs") == null) + " " + Fs.SaveFile("legacy.cs", "x"));
                        Console.WriteLine("temp " + (Fs.ReadFile(".lunex-save.tmp") == null) + " " + Fs.SaveFile("lib/.lunex-save.tmp", "x"));
                        Console.WriteLine("root " + Fs.SaveFile("", "x") + " " + Fs.SaveFile("lib", "x") + " " + Fs.SaveFile("../out.txt", "x"));
                        Console.WriteLine("save " + Fs.SaveFile("data.json", "2") + " " + Fs.ReadFile("data.json"));
                        foreach (var n in Fs.List("")) Console.WriteLine("- " + n);
                    }
                }
                """, null);
        helper.assertTrue(h.start(""), "始まる: " + h.log());
        helper.succeedWhen(() -> {
            String log = String.join("\n", h.log());
            helper.assertTrue(log.contains("- startup.cs"), "一覧まで進む: " + log);
            helper.assertTrue(log.contains("data {\"n\": 1}"), "読む: " + log);
            helper.assertTrue(log.contains("legacy True False"), "読めないファイルは null で、上書きしない: " + log);
            helper.assertTrue(log.contains("temp True False"), "書きかけのファイルは見せない: " + log);
            helper.assertTrue(log.contains("root False False False"), "フォルダーと外には書かない: " + log);
            helper.assertTrue(log.contains("save True 2"), "書く: " + log);
            helper.assertTrue(!log.contains(".lunex-save"), "一覧にも出さない: " + log);
            onlyChanged(helper, ws, before, "startup.cs", "data.json");
            cleanup(ws);
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void startingAnUnreadableProgramSaysSo(GameTestHelper helper) {
        String ws = workspace("run");
        try {
            helper.setBlock(POS, ModRegistries.SIMPLE_MACHINE.get());
            MachineHost h = ((SimpleMachineBlockEntity) helper.getBlockEntity(POS)).getCore().script();
            h.machine().getCore().setWorkspaceId(ws);
            seed(ws);
            helper.assertTrue(!h.start("legacy.cs"), "始まらない");
            helper.assertTrue(h.log().stream().anyMatch(l -> l.contains("UTF-8")), "「ない」ではなく、読めない理由を示す: " + h.log());
            helper.assertTrue(!h.start("none.cs") && h.log().stream().anyMatch(l -> l.contains("none.cs")), "ないプログラム: " + h.log());
            helper.succeed();
        } finally {
            cleanup(ws);
        }
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void anUnreadableAiDefinitionIsNotOverwritten(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        String name = "gt_store_" + UUID.randomUUID().toString().substring(0, 8) + ".cs";
        Path file = AiDefinitions.worldFolder(server).resolve(name);
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, SHIFT_JIS);
            String template = ScriptEditorService.template(HostKind.AI);
            for (String base : new String[]{null, ProgramFiles.revision("")}) {
                AiDefinitions.SaveResult r = AiDefinitions.saveWorldFile(server, name, template, base);
                helper.assertTrue(r.reason().equals("unreadable"), "断る: " + r);
            }
            helper.assertTrue(java.util.Arrays.equals(Files.readAllBytes(file), SHIFT_JIS), "中身はそのまま");
            helper.assertTrue(AiDefinitions.worldEntries(server).contains(new WorkspaceFiles.Entry(name, false)), "一覧に印を付けて出す");
            helper.succeed();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            AiDefinitions.deleteWorldFile(server, name);
        }
    }
}
