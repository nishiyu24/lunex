package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.script.lang.Source;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** 試験の保存先（手元の表。鍵は {@code ワークスペース/名前}）。 */
public final class MemoryStore implements ScriptEditorService.ProgramStore {
    public final Map<String, String> files = new ConcurrentHashMap<>();
    public final List<String> saves = new ArrayList<>();
    /** 応答しない。 */
    public volatile boolean hang;
    /** 空でなければ、この理由で消すのを断る。 */
    public volatile String refuseDelete = "";

    /** 空でなければ、この理由で読むのを断る（一覧では「読めない」と出す）。 */
    public final Map<String, String> refuseLoad = new ConcurrentHashMap<>();

    @Override
    public CompletableFuture<ScriptEditorService.Loaded> load(String workspace, String path) {
        String refused = refuseLoad.get(workspace + "/" + path);
        if (refused != null) return CompletableFuture.failedFuture(new ScriptEditorService.StoreRefusal(refused));
        String text = files.getOrDefault(workspace + "/" + path, "");
        return CompletableFuture.completedFuture(new ScriptEditorService.Loaded(text, ProgramFiles.revision(text)));
    }

    @Override
    public synchronized CompletableFuture<ScriptEditorService.Saved> save(String workspace, String path, String text, String baseRevision) {
        if (hang) return new CompletableFuture<>();
        String key = workspace + "/" + path;
        String current = ProgramFiles.revision(files.getOrDefault(key, ""));
        if (!current.equals(baseRevision)) return CompletableFuture.completedFuture(ScriptEditorService.Saved.conflict(current));
        files.put(key, text);
        saves.add(key);
        return CompletableFuture.completedFuture(ScriptEditorService.Saved.ok(ProgramFiles.revision(text)));
    }

    @Override
    public CompletableFuture<List<Source>> sources(String workspace) {
        return CompletableFuture.completedFuture(files.entrySet().stream().filter(e -> e.getKey().startsWith(workspace + "/")).sorted(Map.Entry.comparingByKey())
                .map(e -> new Source(e.getKey().substring(workspace.length() + 1), e.getValue())).toList());
    }

    @Override
    public synchronized CompletableFuture<ScriptEditorService.Saved> saveAll(String workspace, List<ScriptEditorService.FileChange> changes) {
        if (hang) return new CompletableFuture<>();
        for (ScriptEditorService.FileChange c : changes) {
            if (!ProgramFiles.revision(files.getOrDefault(workspace + "/" + c.path(), "")).equals(c.baseRevision())) {
                return CompletableFuture.completedFuture(ScriptEditorService.Saved.rejected("conflict:" + c.path()));
            }
        }
        for (ScriptEditorService.FileChange c : changes) {
            files.put(workspace + "/" + c.path(), c.text());
            saves.add(workspace + "/" + c.path());
        }
        return CompletableFuture.completedFuture(ScriptEditorService.Saved.ok(""));
    }

    @Override
    public CompletableFuture<List<WorkspaceFiles.Entry>> files(String workspace) {
        return hang ? new CompletableFuture<>() : CompletableFuture.completedFuture(files.keySet().stream().filter(k -> k.startsWith(workspace + "/"))
                .map(k -> new WorkspaceFiles.Entry(k.substring(workspace.length() + 1), !refuseLoad.containsKey(k))).toList());
    }

    @Override
    public CompletableFuture<ScriptEditorService.Saved> delete(String workspace, String path) {
        if (hang) return new CompletableFuture<>();
        if (!refuseDelete.isEmpty()) return CompletableFuture.completedFuture(new ScriptEditorService.Saved(false, "", refuseDelete));
        files.remove(workspace + "/" + path);
        return CompletableFuture.completedFuture(ScriptEditorService.Saved.ok(""));
    }
}
