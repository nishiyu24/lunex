package com.nishiyu.lunex.network;

import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.network.packet.c2s.AppMessageC2SPacket;
import com.nishiyu.lunex.script.editor.ScriptEditorService;
import com.nishiyu.lunex.script.lang.Source;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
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
public final class PacketProgramStore implements ScriptEditorService.ProgramStore {

    private static final Map<String, CompletableFuture<CompoundTag>> PENDING = new ConcurrentHashMap<>();

    /** サーバーからの応答を渡す。要求 ID が待っているものなら true。 */
    public static boolean complete(CompoundTag payload) {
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

    /** サーバーが断った応答なら、その理由で失敗にする。 */
    private static void refused(CompoundTag reply) {
        if (reply.contains("error")) throw new ScriptEditorService.StoreRefusal(reply.getString("error"));
    }

    @Override
    public CompletableFuture<ScriptEditorService.Loaded> load(String workspace, String path) {
        CompoundTag tag = new CompoundTag();
        tag.putString("programName", workspace + "/" + path);
        return send("editor_request_program", tag).thenApply(reply -> {
            refused(reply);
            return new ScriptEditorService.Loaded(ProgramPackets.text(reply, "content"), reply.getString("revision"));
        });
    }

    @Override
    public CompletableFuture<ScriptEditorService.Saved> save(String workspace, String path, String text, String baseRevision) {
        CompoundTag tag = new CompoundTag();
        tag.putString("programName", workspace + "/" + path);
        if (!ProgramPackets.fits(text)) return CompletableFuture.completedFuture(ScriptEditorService.Saved.rejected("too_large"));
        ProgramPackets.putText(tag, "code", text);
        tag.putString("baseRevision", baseRevision);
        return send("sync_program", tag).thenApply(reply -> switch (reply.getString("status")) {
            case "saved" -> ScriptEditorService.Saved.ok(reply.getString("revision"));
            case "conflict" -> ScriptEditorService.Saved.conflict(reply.getString("revision"));
            default -> ScriptEditorService.Saved.rejected(reply.getString("reason"));
        });
    }

    /** ファイルが多ければ、サーバーが何回かに分けて返す（{@code next} が次の番号）。 */
    @Override
    public CompletableFuture<List<Source>> sources(String workspace) {
        return sources(workspace, 0, new ArrayList<>());
    }

    private static CompletableFuture<List<Source>> sources(String workspace, int from, List<Source> found) {
        CompoundTag tag = new CompoundTag();
        tag.putString("workspace", workspace);
        tag.putInt("from", from);
        return send("editor_request_sources", tag).thenCompose(reply -> {
            refused(reply);
            found.addAll(ProgramPackets.readSources(reply));
            int next = reply.getInt("next");
            return next > from ? sources(workspace, next, found) : CompletableFuture.completedFuture(List.copyOf(found));
        });
    }

    @Override
    public CompletableFuture<List<WorkspaceFiles.Entry>> files(String workspace) {
        CompoundTag tag = new CompoundTag();
        tag.putString("workspace", workspace);
        return send("editor_request_files", tag).thenApply(reply -> {
            refused(reply);
            return ProgramPackets.readNames(reply);
        });
    }

    @Override
    public CompletableFuture<ScriptEditorService.Saved> delete(String workspace, String path) {
        CompoundTag tag = new CompoundTag();
        tag.putString("programName", workspace + "/" + path);
        return send("delete_program", tag).thenApply(reply -> reply.getString("status").equals("saved") ? ScriptEditorService.Saved.ok("")
                : ScriptEditorService.Saved.rejected(reply.getString("reason")));
    }

    @Override
    public CompletableFuture<ScriptEditorService.Saved> saveAll(String workspace, List<ScriptEditorService.FileChange> changes) {
        CompoundTag tag = ProgramPackets.changes(workspace, changes.stream().map(c -> new WorkspaceFiles.Change(c.path(), c.text(), c.baseRevision())).toList());
        if (tag == null) return CompletableFuture.completedFuture(ScriptEditorService.Saved.rejected("too_large"));
        return send("sync_programs", tag).thenApply(reply -> reply.getString("status").equals("saved") ? ScriptEditorService.Saved.ok(reply.getString("revision"))
                : ScriptEditorService.Saved.rejected(reply.getString("reason")));
    }
}
