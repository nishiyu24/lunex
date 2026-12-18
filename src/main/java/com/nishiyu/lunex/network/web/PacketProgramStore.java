package com.nishiyu.lunex.network.web;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.network.packet.c2s.AppMessageC2SPacket;
import com.nishiyu.lunex.script.editor.ScriptEditorService;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * クライアントから見た保存先（PL-4）。サーバーへ {@code editor_request_program}・{@code sync_program} を送り、
 * 要求 ID の付いた応答（{@code file_content}・{@code save_result}）で完了する。版の比較はサーバーが行う（{@code ProgramSync}）。
 * 応答が来なければ期限で失敗にし、送り直さない（結果が分からない保存を重ねない）。
 */
final class PacketProgramStore implements ScriptEditorService.ProgramStore {

    private static final Map<String, CompletableFuture<CompoundTag>> PENDING = new ConcurrentHashMap<>();

    /** サーバーからの応答を渡す。要求 ID が待っているものなら true。 */
    static boolean complete(CompoundTag payload) {
        if (!payload.contains("requestId")) return false;
        CompletableFuture<CompoundTag> f = PENDING.remove(payload.getString("requestId"));
        if (f == null) return false;
        f.complete(payload);
        return true;
    }

    private static CompletableFuture<CompoundTag> send(String action, CompoundTag tag) {
        String id = UUID.randomUUID().toString();
        tag.putString("requestId", id);
        CompletableFuture<CompoundTag> f = new CompletableFuture<>();
        PENDING.put(id, f);
        f.orTimeout(ScriptEditorService.STORE_TIMEOUT_MS, TimeUnit.MILLISECONDS).whenComplete((v, e) -> PENDING.remove(id));
        try {
            PacketDistributor.sendToServer(new AppMessageC2SPacket("global", action, tag));
        } catch (RuntimeException e) {
            PENDING.remove(id);
            f.completeExceptionally(e);
        }
        return f;
    }

    @Override
    public CompletableFuture<ScriptEditorService.Loaded> load(String workspace, String path) {
        CompoundTag tag = new CompoundTag();
        tag.putString("programName", workspace + "/" + path);
        return send("editor_request_program", tag).thenApply(reply -> {
            if (reply.contains("error")) throw new IllegalStateException(reply.getString("error"));
            String content = reply.getString("content");
            String revision = reply.contains("revision") ? reply.getString("revision") : ProgramFiles.revision(content);
            return new ScriptEditorService.Loaded(content, revision);
        });
    }

    @Override
    public CompletableFuture<ScriptEditorService.Saved> save(String workspace, String path, String text, String baseRevision) {
        CompoundTag tag = new CompoundTag();
        tag.putString("programName", workspace + "/" + path);
        tag.putString("code", text);
        tag.putString("baseRevision", baseRevision);
        return send("sync_program", tag).thenApply(reply -> switch (reply.getString("status")) {
            case "saved" -> ScriptEditorService.Saved.ok(reply.getString("revision"));
            case "conflict" -> ScriptEditorService.Saved.conflict(reply.getString("revision"));
            default -> ScriptEditorService.Saved.rejected(reply.getString("reason"));
        });
    }
}
