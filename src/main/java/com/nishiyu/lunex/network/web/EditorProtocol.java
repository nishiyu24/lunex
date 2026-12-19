package com.nishiyu.lunex.network.web;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.network.web.VmKind;
import com.nishiyu.lunex.script.editor.EditorSession;
import com.nishiyu.lunex.script.editor.ScriptEditorService;

/**
 * ブラウザのエディタからの要求を振り分ける（PL-4）。ファイルの要求（{@code get_api_data}・{@code get_files}・{@code load_file}・
 * {@code save_file}・{@code delete_file}・{@code get_link_info}）と、Lunex Script の {@code script_*}（{@link ScriptEditorService}）。
 * ゲームへの依存は {@link Backend} に分けたので、通信なしで試験できる。
 *
 * <p>PL-4 で変えたこと: プログラムの名前は {@link ProgramFiles} の規則で確かめ、{@code ..} などワークスペースの外を指す名前は
 * {@code save_rejected}・{@code delete_rejected}・{@code file_data} の {@code error} で拒む。知らない要求にも応答を返す。
 */
public final class EditorProtocol {

    /** ゲーム側の処理（台帳・レジストリ・サーバーへのパケット）。 */
    public interface Backend {
        /** {@code get_api_data} の中身（補完の候補・レジストリ・言語）。 */
        JsonObject apiData(VmKind kind);

        /** ワークスペース → ファイル名の一覧。 */
        JsonObject workspaces();

        /** 内容を読む（待ち切れなければ空文字）。 */
        String load(String fullName);

        void save(String fullName, String code);

        void delete(String fullName);
    }

    /** エディタの種類ごとの、つないでいる VM と編集対象。 */
    public record Link(String vmId, String workspaceId, String lockedFile, String defaultFile) {
        public static final Link NONE = new Link("none", "default", "", "");
    }

    private final Backend backend;
    private final ScriptEditorService scripts;

    public EditorProtocol(Backend backend, ScriptEditorService scripts) {
        this.backend = backend;
        this.scripts = scripts;
    }

    public static EditorSession.Kind sessionKind(VmKind kind) {
        return kind == VmKind.ENTITY ? EditorSession.Kind.ENTITY : EditorSession.Kind.MACHINE;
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
                res.add("workspaces", backend.workspaces());
            }
            case "load_file" -> {
                String fullName = str(req, "programName");
                res.addProperty("type", "file_data");
                res.addProperty("programName", fullName);
                if (ProgramFiles.split(fullName) == null) {
                    res.addProperty("content", "");
                    res.addProperty("error", "bad_name");
                } else {
                    res.addProperty("content", backend.load(fullName));
                }
            }
            case "save_file" -> {
                String fullName = str(req, "programName");
                res.addProperty("programName", fullName);
                if (ProgramFiles.split(fullName) == null) {
                    res.addProperty("type", "save_rejected");
                    res.addProperty("reason", "bad_name");
                } else {
                    backend.save(fullName, str(req, "content"));
                    res.addProperty("type", "saved");
                }
            }
            case "delete_file" -> {
                String fullName = str(req, "programName");
                res.addProperty("programName", fullName);
                if (ProgramFiles.split(fullName) == null) {
                    res.addProperty("type", "delete_rejected");
                    res.addProperty("reason", "bad_name");
                } else {
                    backend.delete(fullName);
                    res.addProperty("type", "deleted");
                }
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
