package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.network.ProgramPackets;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.network.WorkspaceAccess;
import com.nishiyu.lunex.network.packet.c2s.AppMessageC2SPacket;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import com.nishiyu.lunex.script.editor.ScriptEditorService;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.machine.MachineConsole;
import com.nishiyu.lunex.script.machine.MachineHost;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * ワークスペースを読み書きしてよいか（PL-6c。{@link WorkspaceAccess}）のワールド上の試験。エディタの読み書き・消去（{@code sync_program}・
 * {@code editor_request_program}・{@code delete_program}）とモブのファイル管理は、OP・1 人用のワールドの持ち主・ゲームの中でそのマシンか
 * モブを開いた人だけ。試験の偽のプレイヤーは OP ではない。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class WorkspaceAccessGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos POS = new BlockPos(3, 2, 3);

    private static String workspace(String prefix) {
        return "lunex_gametest_" + prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static void send(ServerPlayer player, String action, CompoundTag tag) {
        quietly(() -> new AppMessageC2SPacket("global", action, tag).handleFor(player));
    }

    /**
     * 試験の偽のプレイヤーには MOD のパケット（画面を開く・応答）を送れない（送ると例外）。処理の本体は送る前に終わっているので、
     * その例外だけを無視して、その後の状態を確かめる。
     */
    private static void quietly(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            if (e.getMessage() == null || !e.getMessage().contains("may not be sent to the client")) throw e;
        }
    }

    private static CompoundTag program(String fullName, String code) {
        CompoundTag tag = new CompoundTag();
        tag.putString("programName", fullName);
        if (code != null) ProgramPackets.putText(tag, "code", code);
        return tag;
    }

    private static CompoundTag mobCommand(CustomBioMobEntity mob, String command, String arg) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("entityId", mob.getId());
        tag.putString("command", command);
        tag.putString("arg", arg);
        return tag;
    }

    @GameTest(template = TEMPLATE)
    public static void editorWritesNeedAccess(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        String ws = workspace("acc");
        ProgramSync.save(ws, "a.cs", "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n", null);
        helper.assertTrue(!WorkspaceAccess.canEdit(player, ws), "試験のプレイヤーは OP ではなく、まだ開いていない");

        send(player, "sync_program", program(ws + "/a.cs", "changed"));
        send(player, "delete_program", program(ws + "/a.cs", null));
        helper.assertTrue(ProgramSync.read(ws, "a.cs").text().equals("public class Program : MachineScript {\npublic override void Main() {\n}\n}\n"), "読み書きできない人の保存・消去は行わない");

        WorkspaceAccess.grant(player, ws);
        helper.assertTrue(WorkspaceAccess.canEdit(player, ws), "開いた人は読み書きできる");
        helper.assertTrue(!WorkspaceAccess.canEdit(player, ws + "_other"), "開いたワークスペースだけ");
        send(player, "sync_program", program(ws + "/a.cs", "changed"));
        helper.assertTrue(ProgramSync.read(ws, "a.cs").text().equals("changed"), "保存する");
        send(player, "sync_program", program(ws + "/b", "b"));
        helper.assertTrue(ProgramSync.read(ws, "b.cs").text().equals("b"), "拡張子のない名前は .lx（PL-6c）");
        send(player, "delete_program", program(ws + "/a.cs", null));
        helper.assertTrue(ProgramSync.read(ws, "a.cs").text().isEmpty(), "消す");
        helper.succeed();
    }

    private static List<String> names(ServerPlayer player, String workspace) {
        CompoundTag ask = new CompoundTag();
        ask.putString("workspace", workspace);
        ask.putString("requestId", "r1");
        CompoundTag reply = AppMessageC2SPacket.filesReply(player, ask);
        if (!reply.getString("requestId").equals("r1")) throw new IllegalStateException("要求 ID がない");
        return reply.contains("error") ? List.of("error:" + reply.getString("error")) : ProgramPackets.readNames(reply).stream().map(WorkspaceFiles.Entry::name).toList();
    }

    private static String delete(ServerPlayer player, String fullName) {
        CompoundTag reply = AppMessageC2SPacket.deleteReply(player, program(fullName, null));
        return reply.getString("status").equals("saved") ? "ok" : reply.getString("reason");
    }

    /** ゲーム内 IDE（PI-1）の一覧と消去。読み書きと同じ人だけで、結果を返す。 */
    @GameTest(template = TEMPLATE)
    public static void theIdeListsAndDeletesFilesWithTheSameRules(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        String ws = workspace("ide");
        ProgramSync.save(ws, "b.cs", "b", null);
        ProgramSync.save(ws, "page.html", "<p>", null);
        ProgramSync.save(ws, "lib/T.cs", "t", null);
        helper.assertTrue(names(player, ws).equals(List.of("error:permission")), "開いていない人には見せない");
        helper.assertTrue(delete(player, ws + "/b.cs").equals("permission"), "開いていない人は消せない");
        helper.assertTrue(ProgramSync.read(ws, "b.cs").text().equals("b"), "残っている");

        WorkspaceAccess.grant(player, ws);
        helper.assertTrue(names(player, ws).equals(List.of("b.cs", "lib/", "lib/T.cs", "page.html")), "すべての種類のファイルと、フォルダー: " + names(player, ws));
        helper.assertTrue(delete(player, ws + "/../x.cs").equals("bad_name"), "外を指す名前");
        helper.assertTrue(delete(player, ws + "/b.cs").equals("ok"), "消す");
        helper.assertTrue(delete(player, ws + "/b.cs").equals("ok"), "もうないファイルも成功");
        helper.assertTrue(!names(player, ws).contains("b.cs"), "一覧から消える");

        // 共有 AI: 見るのは誰でも、消すのは OP だけ
        String ai = "gametest_ide_" + UUID.randomUUID().toString().substring(0, 8) + ".cs";
        helper.assertTrue(AiDefinitions.saveWorldFile(server, ai, ScriptEditorService.template(HostKind.AI), null).status().equals("saved"), "AI の定義を置く");
        helper.assertTrue(names(player, AiDefinitions.FOLDER).contains(ai), "AI の一覧");
        helper.assertTrue(delete(player, AiDefinitions.FOLDER + "/" + ai).equals("permission"), "OP でなければ消せない");
        helper.assertTrue(names(player, AiDefinitions.FOLDER).contains(ai), "残っている");
        AiDefinitions.deleteWorldFile(server, ai);
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void openingAMobWithATabletAllowsItsFiles(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), new Vec3(3.5, 2, 3.5));
        mob.initializeMob(List.of(), List.of(), List.of(ModBehaviors.MECHANICAL.getId()), 0, BioMobGenerator.calculateStatus(Map.of(), List.of()));
        mob.workspaceId = workspace("mob");
        TestPlayer p = TestPlayer.join(helper, Vec3.atBottomCenterOf(helper.absolutePos(POS.south(2))));
        ServerPlayer player = p.player;

        p.send(new AppMessageC2SPacket("global", "bio_mob_command", mobCommand(mob, "touch", "first")));
        helper.assertTrue(ProgramSync.read(mob.workspaceId, "first.cs").text().isEmpty(), "開く前はファイルを作れない");

        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModRegistries.PROGRAMMER_TABLET.get()));
        player.interactOn(mob, InteractionHand.MAIN_HAND);
        helper.assertTrue(WorkspaceAccess.canEdit(player, mob.workspaceId), "タブレットで設定画面を開くと読み書きできる");

        p.send(new AppMessageC2SPacket("global", "bio_mob_command", mobCommand(mob, "touch", "first")));
        helper.assertTrue(ProgramSync.read(mob.workspaceId, "first.cs").text().equals(ScriptEditorService.template(HostKind.MOB)),
                "拡張子のない新しいファイルは .cs で、モブのひな形が入る");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void openingAMachineAllowsItsWorkspaceUnlessItIsSomeoneElsesPrivateMachine(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();

        helper.setBlock(POS, ModRegistries.SIMPLE_MACHINE.get());
        SimpleMachineBlockEntity open = (SimpleMachineBlockEntity) helper.getBlockEntity(POS);
        helper.assertTrue(open.getCore().getWorkspaceId().isEmpty(), "新しいマシンにはまだワークスペースがない");
        BlockPos abs = helper.absolutePos(POS);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(abs), Direction.UP, abs, false);
        quietly(() -> helper.getLevel().getBlockState(abs).useWithoutItem(helper.getLevel(), player, hit));
        String ws = open.getCore().getWorkspaceId();
        helper.assertTrue(!ws.isEmpty(), "画面を開くとワークスペースを決める");
        helper.assertTrue(WorkspaceAccess.canEdit(player, ws), "開いた人は読み書きできる");

        BlockPos other = POS.east(2);
        helper.setBlock(other, ModRegistries.SIMPLE_MACHINE.get());
        SimpleMachineBlockEntity priv = (SimpleMachineBlockEntity) helper.getBlockEntity(other);
        Ownership.setPrivate(priv.getCore().persistentData, helper.makeMockServerPlayerInLevel(), true);
        BlockPos abs2 = helper.absolutePos(other);
        quietly(() -> helper.getLevel().getBlockState(abs2).useWithoutItem(helper.getLevel(), player, new BlockHitResult(Vec3.atCenterOf(abs2), Direction.UP, abs2, false)));
        helper.assertTrue(!WorkspaceAccess.canEdit(player, MachineConsole.ensureWorkspace(priv)), "他人の個人用のマシンは開いても読み書きできない");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE)
    public static void theEditCommandLinksTheEditorToTheMachine(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        helper.setBlock(POS, ModRegistries.SIMPLE_MACHINE.get());
        SimpleMachineBlockEntity m = (SimpleMachineBlockEntity) helper.getBlockEntity(POS);
        MachineHost host = m.getCore().script();
        quietly(() -> MachineConsole.handle(m, player, "edit", "", ""));
        String ws = m.getCore().getWorkspaceId();
        helper.assertTrue(!ws.isEmpty() && WorkspaceAccess.canEdit(player, ws), "/edit でワークスペースを決めて読み書きできるようにする");
        helper.assertTrue(host.log().stream().anyMatch(l -> l.contains("Opening the editor")), "端末に知らせる: " + host.log());

        MachineConsole.handle(m, player, "help", "", "");
        helper.assertTrue(host.log().stream().anyMatch(l -> l.contains("/edit")), "/help に /edit が出る");
        helper.succeed();
    }
}
