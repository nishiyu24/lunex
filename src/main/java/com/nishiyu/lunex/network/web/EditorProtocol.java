package com.nishiyu.lunex.network.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.network.web.VmKind;
import com.nishiyu.lunex.script.editor.EditorFiles;
import com.nishiyu.lunex.script.editor.EditorSession;
import com.nishiyu.lunex.script.editor.ScriptEditorService;

/**
 * ブラウザのエディタからの要求を振り分ける（PL-4）。ファイルの要求（{@code get_api_data}・{@code get_files}・{@code load_file}・
 * {@code save_file}・{@code delete_file}・{@code get_link_info}）と、Lunex Script の {@code script_*}（{@link ScriptEditorService}）。
 * ゲームへの依存は {@link Backend} に分けたので、通信なしで試験できる。言語とファイルの処理は、ゲーム内の編集の層
 * （{@code script/editor/}）と同じものを呼び、ここは JSON との変換だけにする（PI-0）。
 *
 * <p>PL-4 で変えたこと: プログラムの名前は {@link ProgramFiles} の規則で確かめ、{@code ..} などワークスペースの外を指す名前は
 * {@code save_rejected}・{@code delete_rejected}・{@code file_data} の {@code error} で拒む。知らない要求にも応答を返す。
 */
public final class EditorProtocol {

    /** ゲーム側の処理（言語の設定と、ファイルの操作）。 */
    public interface Backend extends EditorFiles.Backend {
        /** {@code get_api_data} の中身（補完の候補・レジストリ・言語）。 */
        JsonObject apiData(VmKind kind);
    }

    /** エディタの種類ごとの、つないでいる VM と編集対象。 */
    public record Link(String vmId, String workspaceId, String lockedFile, String defaultFile) {
        public static final Link NONE = new Link("none", "default", "", "");
    }

    private final Backend backend;
    private final EditorFiles files;
    private final ScriptEditorService scripts;

    public EditorProtocol(Backend backend, ScriptEditorService scripts) {
        this.backend = backend;
        this.files = new EditorFiles(backend);
        this.scripts = scripts;
    }

    public static EditorSession.Kind sessionKind(VmKind kind) {
        return kind == VmKind.ENTITY ? EditorSession.Kind.ENTITY : EditorSession.Kind.COMPUTER;
    }

    /** {@code linked_vm} の通知。 */
    public static JsonObject linked(VmKind kind, Link link) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "linked_vm");
        json.addProperty("vmId", link.vmId());
        json.addProperty("workspaceId", link.workspaceId());
        json.addProperty("lockedFile", link.lockedFile());
        json.addProperty("defaultFile", link.defaultFile());
        json.addProperty("isEntity", kind == VmKind.ENTITY);
        return json;
    }

    /** 要求 1 つの応答（{@code msgId} があれば付ける）。 */
    public JsonObject handle(EditorSession session, VmKind kind, Link link, JsonObject req) {
        String action = str(req, "action");
        JsonObject res;
        if (ScriptEditorService.handles(action)) {
            res = scripts.handle(session, req);
        } else {
            res = legacy(kind, link, action, req);
        }
        JsonElement msgId = req.get("msgId");
        if (msgId != null && msgId.isJsonPrimitive()) res.add("msgId", msgId);
        return res;
    }

    private JsonObject legacy(VmKind kind, Link link, String action, JsonObject req) {
        JsonObject res = new JsonObject();
        switch (action) {
            case "get_api_data" -> {
                res.addProperty("type", "api_data");
                backend.apiData(kind).entrySet().forEach(e -> res.add(e.getKey(), e.getValue()));
            }
            case "get_files" -> {
                res.addProperty("type", "file_list");
                JsonObject workspaces = new JsonObject();
                files.workspaces().forEach((ws, names) -> {
                    JsonArray list = new JsonArray();
                    names.forEach(list::add);
                    workspaces.add(ws, list);
                });
                res.add("workspaces", workspaces);
            }
            case "load_file" -> {
                String fullName = str(req, "programName");
                res.addProperty("type", "file_data");
                res.addProperty("programName", fullName);
                String content = files.load(fullName);
                if (content != null) res.addProperty("content", content);
                else res.addProperty("error", com.nishiyu.lunex.common.util.ProgramFiles.split(fullName) == null ? "bad_name" : "load_failed");
            }
            case "save_file" -> {
                String fullName = str(req, "programName");
                res.addProperty("programName", fullName);
                boolean ok = files.save(fullName, str(req, "content"));
                res.addProperty("type", ok ? "saved" : "save_rejected");
                if (!ok) res.addProperty("reason", "bad_name");
            }
            case "delete_file" -> {
                String fullName = str(req, "programName");
                res.addProperty("programName", fullName);
                boolean ok = files.delete(fullName);
                res.addProperty("type", ok ? "deleted" : "delete_rejected");
                if (!ok) res.addProperty("reason", "bad_name");
            }
            case "get_link_info" -> linked(kind, link).entrySet().forEach(e -> res.add(e.getKey(), e.getValue()));
            default -> {
                res.addProperty("type", "error");
                res.addProperty("reason", "unknown_action");
                res.addProperty("action", action);
            }
        }
        return res;
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e instanceof JsonPrimitive p ? p.getAsString() : "";
    }
}
