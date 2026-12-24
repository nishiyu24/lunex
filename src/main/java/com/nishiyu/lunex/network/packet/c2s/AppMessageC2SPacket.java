package com.nishiyu.lunex.network.packet.c2s;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.network.mcnet.ScreenSessionManager;
import com.nishiyu.lunex.network.packet.s2c.S2CPackets.AppMessageS2CPacket;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.network.ClientOperations;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.OperationAccess;
import com.nishiyu.lunex.network.ProgramPackets;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.network.packet.s2c.S2CPackets.ErrorToastS2CPacket;
import net.minecraft.nbt.CompoundTag;
import com.nishiyu.lunex.network.ProgramSync;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.NotNull;

import java.util.List;

public record AppMessageC2SPacket(String sessionId, String action, CompoundTag payload) implements CustomPacketPayload {
    public static final Type<AppMessageC2SPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "app_msg_c2s"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AppMessageC2SPacket> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, AppMessageC2SPacket::sessionId,
            ByteBufCodecs.STRING_UTF8, AppMessageC2SPacket::action,
            ByteBufCodecs.COMPOUND_TAG, AppMessageC2SPacket::payload,
            AppMessageC2SPacket::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) handleFor(player);
        });
    }

    /** サーバーの主スレッドで、送ったプレイヤーとして処理する（GameTest からも呼ぶ）。受ける操作は {@link ClientOperations} にあるものだけ。 */
    public void handleFor(ServerPlayer player) {
        if (action.equals("bio_mob_command")) { // 操作の名前は、値の中の command
            handleBioMobCommand(player, payload);
            return;
        }
        if (ClientOperations.accepts(Target.SCREEN, action, payload.getString("requestId"), payload.getString("endpoint"), payload.getString("json"))) {
            ScreenSessionManager.handleFetchRequest(player, sessionId, payload.getString("requestId"), payload.getString("endpoint"), payload.getString("json"));
            return;
        }
        if (!ClientOperations.accepts(Target.WORKSPACE, action)) return;
        switch (action) {
            case "editor_request_program":
                handleEditorRequest(player, payload, "file_content");
                break;
            case "sync_program":
                handleSyncProgram(player, payload);
                break;
            case "editor_request_sources":
                PacketDistributor.sendToPlayer(player, new AppMessageS2CPacket("global", "file_sources", sourcesReply(player, payload)));
                break;
            case "editor_request_files":
                PacketDistributor.sendToPlayer(player, new AppMessageS2CPacket("global", "file_names", filesReply(player, payload)));
                break;
            case "sync_programs":
                PacketDistributor.sendToPlayer(player, new AppMessageS2CPacket("global", "save_result", saveAllReply(player, payload)));
                break;
            case "delete_program":
                handleDeleteProgram(player, payload);
                break;
        }
    }

    /** モブの設定画面に出す値。 */
    private static void sendMobInfo(ServerPlayer player, CustomBioMobEntity mob) {
        CompoundTag data = mob.getPersistentData();
        CompoundTag info = new CompoundTag();
        info.putString("programName", mob.programName != null ? mob.programName : "");
        if (data.contains("LastError")) info.putString("lastError", data.getString("LastError"));
        info.putBoolean("private", Ownership.isPrivate(data));
        info.putString("owner", Ownership.ownerName(data, player.getServer()));
        info.putBoolean("DebugLog", data.getBoolean("DebugLog"));
        PacketDistributor.sendToPlayer(player, new AppMessageS2CPacket("global", "bio_info_sync", info));
    }

    /** 開いている画面に隠れないように、通知で知らせる。 */
    private static void toast(ServerPlayer player, String en, String ja) {
        PacketDistributor.sendToPlayer(player, new ErrorToastS2CPacket(player.clientInformation().language().equals("ja_jp") ? ja : en));
    }

    /** モブのワークスペースのファイルを読み書きする操作。 */
    private static final java.util.Set<String> FILE_COMMANDS = java.util.Set.of("sync_files", "touch", "rm", "rename", "create_grid_sample");

    private void handleBioMobCommand(ServerPlayer player, CompoundTag tag) {
        String act = tag.getString("command");
        String dat = tag.getString("arg");
        if (!ClientOperations.accepts(Target.MOB, act, dat, tag.getString("to"))) return;

        CustomBioMobEntity bioMob = OperationAccess.mob(player, tag.getInt("entityId"));
        if (bioMob != null) {
            String wsId = bioMob.workspaceId != null && !bioMob.workspaceId.isEmpty() ? bioMob.workspaceId : "biomob_" + bioMob.getUUID().toString().substring(0, 8);
            // ファイルの操作は、読み書きできる人だけ（PL-6c。設定画面をタブレットで開くと読み書きできる）
            if (FILE_COMMANDS.contains(act) && !com.nishiyu.lunex.network.WorkspaceAccess.canEdit(player, wsId)) {
                player.displayClientMessage(net.minecraft.network.chat.Component.literal("§c[Error] You cannot edit this mob's files. Open its settings with a tablet first.§r"), true);
                return;
            }

            switch (act) {
                case "request_bio_info":
                    sendMobInfo(player, bioMob);
                    break;

                case "set_private": {
                    boolean on = Boolean.parseBoolean(dat);
                    if (!Ownership.setPrivate(bioMob.getPersistentData(), player, on)) {
                        toast(player, "Only the owner (" + Ownership.ownerName(bioMob.getPersistentData(), player.getServer()) + ") or an operator can change this.",
                                "変えられるのは、持ち主（" + Ownership.ownerName(bioMob.getPersistentData(), player.getServer()) + "）と OP だけです。");
                    } else if (on) {
                        com.nishiyu.lunex.network.WorkspaceAccess.revokeOthers(wsId, Ownership.owner(bioMob.getPersistentData()));
                    }
                    sendMobInfo(player, bioMob); // 画面の表示は、サーバーの値に合わせる
                    break;
                }
                case "toggle_debug":
                    boolean curDebug = bioMob.getPersistentData().getBoolean("DebugLog");
                    bioMob.getPersistentData().putBoolean("DebugLog", !curDebug);
                    break;
                case "clear_error":
                    bioMob.getPersistentData().remove("LastError");
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal("§e[System] Error history cleared.§r"), true);
                    break;

                case "label":
                    if (dat.startsWith("set ")) {
                        bioMob.setCustomName(net.minecraft.network.chat.Component.literal(dat.substring(4).trim()));
                        bioMob.setCustomNameVisible(true);
                    } else if (dat.equals("clear")) {
                        bioMob.setCustomName(null);
                        bioMob.setCustomNameVisible(false);
                    }
                    break;
                case "appearance":
                    String safeAppearance = com.nishiyu.lunex.bio.AppearanceSpec.normalize(dat);
                    if (!com.nishiyu.lunex.bio.AppearanceSpec.isAllowed(safeAppearance, bioMob.isShapeshifter(), bioMob.isMechanical())) {
                        player.displayClientMessage(net.minecraft.network.chat.Component.literal("§c[Error] This mob cannot use appearance: " + safeAppearance + "§r"), true);
                        break;
                    }
                    bioMob.setAppearance(safeAppearance);
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal("§a[System] Appearance updated to: " + safeAppearance + "§r"), true);
                    break;
                case "open_inventory":
                    if (bioMob.isMechanical() && bioMob.inventorySize > 0) {
                        com.nishiyu.lunex.bio.entity.MobInteractHandler.openInventory(bioMob, player);
                    }
                    break;
                case "release_grid":
                    bioMob.grid.release();
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal("§e[System] Grid mode released.§r"), true);
                    break;
                case "wipe_memory":
                    if (bioMob.script() != null) bioMob.script().wipe();
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal("§e[System] Mob memory wiped successfully.§r"), true);
                    break;
                case "boot":
                case "reboot": {
                    // Lunex Script の個別プログラム（PL-6b）。誤りは LastError に書く
                    com.nishiyu.lunex.script.mob.MobHost host = bioMob.script();
                    String progName = dat.isEmpty() ? bioMob.programName : dat;
                    if (host != null && progName != null && !progName.isEmpty()) {
                        bioMob.programName = progName;
                        host.setOperator(player.getUUID());
                        host.start(progName);
                    }
                    break;
                }
                case "stop":
                    if (bioMob.script() != null) bioMob.script().stop();
                    break;
            }

            if (FILE_COMMANDS.contains(act)) {
                boolean samples = act.equals("create_grid_sample");
                WorkspaceFiles.Result refused = samples && !bioMob.isMechanical() ? null : fileCommand(wsId, act, dat, tag.getString("to"));
                if (refused != null) refused(player, refused);
                PacketDistributor.sendToPlayer(player, new AppMessageS2CPacket("global", "file_list", ProgramPackets.names(ProgramSync.files().list(wsId))));
            }
        }
    }

    /**
     * モブのファイル管理の操作（{@link #FILE_COMMANDS}）。{@code name} の末尾が {@code /} ならフォルダー、{@code to} は新しい名前。
     *
     * @return できなかった理由。できたら null
     */
    @org.jetbrains.annotations.Nullable
    public static WorkspaceFiles.Result fileCommand(String workspace, String command, String name, String to) {
        WorkspaceFiles files = ProgramSync.files();
        switch (command) {
            case "touch" -> { // モブのプログラムには雛形を入れる
                String text = ProgramFiles.isLunexScript(ProgramFiles.withKnownExtension(name))
                        ? com.nishiyu.lunex.script.editor.ScriptEditorService.template(com.nishiyu.lunex.script.lang.decl.HostKind.MOB) : "";
                WorkspaceFiles.Result r = files.create(workspace, name, text);
                return r.ok() ? null : r;
            }
            case "rm" -> {
                WorkspaceFiles.Result r = files.delete(workspace, name);
                return r.ok() ? null : r;
            }
            case "rename" -> {
                WorkspaceFiles.Result r = files.rename(workspace, name, to);
                return r.ok() ? null : r;
            }
            case "create_grid_sample" -> { // {@code name} は置くフォルダー。もうある見本には触らない
                for (var sample : com.nishiyu.lunex.bio.entity.grid.MobGridController.MobGridTemplates.SAMPLES.entrySet()) {
                    WorkspaceFiles.Result r = files.create(workspace, name + sample.getKey(), sample.getValue());
                    if (!r.ok() && r.status() != WorkspaceFiles.Status.EXISTS) return r;
                }
                return null;
            }
            default -> {
                return null;
            }
        }
    }

    /** ファイルの操作ができなかったら、画面の上に理由を出す（開いている画面に隠れないように、通知で出す）。 */
    private static void refused(ServerPlayer player, WorkspaceFiles.Result r) {
        PacketDistributor.sendToPlayer(player, new ErrorToastS2CPacket(r.name() + "\n" + message(player, r.status().reason())));
    }

    /** 断った理由を、そのプレイヤーの言語の文にする。 */
    private static String message(ServerPlayer player, String reason) {
        WorkspaceFiles.Status status = WorkspaceFiles.Status.of(reason);
        return status == null ? reason : status.message(player.clientInformation().language().equals("ja_jp"));
    }

    /** {@code programName} の {@code ワークスペース/名前} を分ける。区切りがなければ、ワークスペースは空（どこも指さない）。 */
    private static String[] resolveProgram(CompoundTag tag) {
        String name = tag.getString("programName");
        int slash = name.indexOf('/');
        return slash < 0 ? new String[]{"", name} : new String[]{name.substring(0, slash), name.substring(slash + 1)};
    }

    /** 共有 AI の定義（PE-5）のワークスペース。ワールドのフォルダ {@code lunex_ai} に読み書きし、保存・削除は権限 2 だけ。 */
    private static boolean isAiWorkspace(String[] target) {
        return com.nishiyu.lunex.script.ai.AiDefinitions.FOLDER.equals(target[0]);
    }

    private void handleEditorRequest(ServerPlayer player, CompoundTag tag, String responseAction) {
        PacketDistributor.sendToPlayer(player, new AppMessageS2CPacket("global", responseAction, contentReply(player, tag)));
    }

    /** 1 つのファイルの内容と版。読ませない・読めないときは、理由を {@code error} に入れる（空の内容にしない。S-1）。 */
    public static CompoundTag contentReply(ServerPlayer player, CompoundTag tag) {
        String[] target = resolveProgram(tag);
        boolean ai = isAiWorkspace(target);
        CompoundTag reply = new CompoundTag();
        reply.putString("programName", target[1]);
        if (tag.contains("requestId")) reply.putString("requestId", tag.getString("requestId"));
        if (!ai && !com.nishiyu.lunex.network.WorkspaceAccess.canEdit(player, target[0])) {
            reply.putString("error", "permission");
            return reply;
        }
        WorkspaceFiles.Result r = ai ? com.nishiyu.lunex.script.ai.AiDefinitions.readWorldFile(player.getServer(), target[1]) : ProgramSync.read(target[0], target[1]);
        if (!r.ok() && r.status() != WorkspaceFiles.Status.MISSING) { // ないファイルは、新しいファイルとして開く
            reply.putString("error", r.status().reason());
        } else if (!ProgramPackets.fits(r.text())) {
            reply.putString("error", WorkspaceFiles.Status.TOO_LARGE.reason());
        } else {
            ProgramPackets.putText(reply, "content", r.text());
            reply.putString("revision", r.revision());
        }
        return reply;
    }

    /** ワークスペースの {@code .cs} のファイル（エディタが補助クラスを探す。PC-7b）。読んでよい人は 1 つのファイルを読むときと同じ。 */
    public static CompoundTag sourcesReply(ServerPlayer player, CompoundTag tag) {
        String ws = tag.getString("workspace");
        boolean ai = com.nishiyu.lunex.script.ai.AiDefinitions.FOLDER.equals(ws);
        CompoundTag reply;
        if (!ai && !com.nishiyu.lunex.network.WorkspaceAccess.canEdit(player, ws)) {
            reply = new CompoundTag();
            reply.putString("error", "permission");
        } else {
            reply = ProgramPackets.sources(ai ? com.nishiyu.lunex.script.ai.AiDefinitions.worldSources(player.getServer()) : ProgramSync.sources(ws), tag.getInt("from"));
        }
        reply.putString("requestId", tag.getString("requestId"));
        return reply;
    }

    /** まとめて保存する（ファイルをまたぐ名前の変更。PC-7b）。書いてよい人は 1 つのファイルを保存するときと同じ。 */
    public static CompoundTag saveAllReply(ServerPlayer player, CompoundTag tag) {
        String ws = tag.getString("workspace");
        List<WorkspaceFiles.Change> changes = ProgramPackets.readChanges(tag);
        String status = "rejected";
        String revision = "";
        String reason = "permission";
        boolean allowed = com.nishiyu.lunex.network.WorkspaceAccess.canWrite(player, ws);
        if (allowed && com.nishiyu.lunex.script.ai.AiDefinitions.FOLDER.equals(ws)) {
            com.nishiyu.lunex.script.ai.AiDefinitions.SaveResult r = com.nishiyu.lunex.script.ai.AiDefinitions.saveWorldFiles(player.getServer(), changes);
            status = r.status();
            revision = r.revision();
            reason = r.reason();
        } else if (allowed) {
            ProgramSync.SaveResult r = ProgramSync.saveAll(ws, changes);
            status = r.status().name().toLowerCase(java.util.Locale.ROOT);
            revision = r.revision();
            reason = r.reason();
        }
        CompoundTag reply = new CompoundTag();
        reply.putString("requestId", tag.getString("requestId"));
        reply.putString("status", status);
        reply.putString("revision", revision);
        reply.putString("reason", reason);
        return reply;
    }

    private void handleSyncProgram(ServerPlayer player, CompoundTag tag) {
        String[] target = resolveProgram(tag);
        String base = tag.contains("baseRevision") ? tag.getString("baseRevision") : null;
        String status, revision, reason;
        String code = ProgramPackets.text(tag, "code");
        if (!tag.contains("code", net.minecraft.nbt.Tag.TAG_BYTE_ARRAY)) { // 中身のない要求で、ファイルを空にしない
            status = "rejected";
            revision = "";
            reason = "bad_request";
        } else if (!com.nishiyu.lunex.network.WorkspaceAccess.canWrite(player, target[0])) {
            status = "rejected";
            revision = "";
            reason = "permission";
        } else if (isAiWorkspace(target)) {
            com.nishiyu.lunex.script.ai.AiDefinitions.SaveResult r = com.nishiyu.lunex.script.ai.AiDefinitions.saveWorldFile(player.getServer(), target[1], code, base);
            status = r.status();
            revision = r.revision();
            reason = r.reason();
        } else {
            ProgramSync.SaveResult result = ProgramSync.save(target[0], target[1], code, base);
            status = result.status().name().toLowerCase(java.util.Locale.ROOT);
            revision = result.revision();
            reason = result.reason();
        }
        if (tag.contains("requestId")) {
            CompoundTag reply = new CompoundTag();
            reply.putString("requestId", tag.getString("requestId"));
            reply.putString("status", status);
            reply.putString("revision", revision);
            reply.putString("reason", reason);
            PacketDistributor.sendToPlayer(player, new AppMessageS2CPacket("global", "save_result", reply));
        } else if (!status.equals("saved")) {
            // 版を渡さない保存（.cs 以外の文字のファイル）はブラウザに結果が届かないので、保存しなかったことをチャットで知らせる（PL-7）
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal("§c[Lunex] " + target[0] + "/" + target[1]
                    + " was not saved: " + message(player, reason.isEmpty() ? status : reason)));
        }
    }

    private void handleDeleteProgram(ServerPlayer player, CompoundTag tag) {
        CompoundTag reply = deleteReply(player, tag);
        if (tag.contains("requestId")) PacketDistributor.sendToPlayer(player, new AppMessageS2CPacket("global", "save_result", reply));
    }

    /** 消して、結果を返す（PI-1。形は保存の結果と同じ）。消してよい人は保存するときと同じ。 */
    public static CompoundTag deleteReply(ServerPlayer player, CompoundTag tag) {
        String[] target = resolveProgram(tag);
        boolean ai = isAiWorkspace(target);
        String reason = "";
        if (!com.nishiyu.lunex.network.WorkspaceAccess.canWrite(player, target[0])) {
            reason = "permission";
        } else if (ai) {
            WorkspaceFiles.Result r = com.nishiyu.lunex.script.ai.AiDefinitions.deleteWorldFile(player.getServer(), target[1]);
            if (r.status() != WorkspaceFiles.Status.MISSING) reason = r.status().reason();
        } else {
            reason = ProgramSync.delete(target[0], target[1]).reason();
        }
        CompoundTag reply = new CompoundTag();
        reply.putString("requestId", tag.getString("requestId"));
        reply.putString("status", reason.isEmpty() ? "saved" : "rejected");
        reply.putString("reason", reason);
        return reply;
    }

    /** ワークスペースのファイルの名前（ゲーム内 IDE の一覧。PI-1）。読んでよい人は 1 つのファイルを読むときと同じ。 */
    public static CompoundTag filesReply(ServerPlayer player, CompoundTag tag) {
        String ws = tag.getString("workspace");
        boolean ai = com.nishiyu.lunex.script.ai.AiDefinitions.FOLDER.equals(ws);
        CompoundTag reply;
        if (!ai && !com.nishiyu.lunex.network.WorkspaceAccess.canEdit(player, ws)) {
            reply = new CompoundTag();
            reply.putString("error", "permission");
        } else {
            reply = ProgramPackets.names(ai ? com.nishiyu.lunex.script.ai.AiDefinitions.worldEntries(player.getServer()) : ProgramSync.files().list(ws));
        }
        reply.putString("requestId", tag.getString("requestId"));
        return reply;
    }
}
