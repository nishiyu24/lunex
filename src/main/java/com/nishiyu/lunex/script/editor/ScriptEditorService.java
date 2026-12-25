package com.nishiyu.lunex.script.editor;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.ai.AiDefinition;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.decl.Doc;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.Permission;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Ranges;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.edit.SignatureEdit;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * エディタとの {@code script_*} のやり取り（PL-4。DESIGN_PLAN.md B §8.2）。通信（WebSocket）から切り離してあり、
 * 要求 1 つ（JSON）に応答 1 つ（JSON）を返す。検査・補完・書式化はすべて Java が行い、ブラウザは表示だけを受け持つ。
 *
 * <table>
 *   <caption>要求と応答</caption>
 *   <tr><th>action</th><th>要求</th><th>応答の type</th></tr>
 *   <tr><td>{@code script_catalog}</td><td>{@code host}</td><td>{@code script_catalog}（台帳の版・項目・予約語・型の名前）</td></tr>
 *   <tr><td>{@code script_open}</td><td>{@code docId}、{@code host}</td><td>{@code script_opened}（保存されている文字と版、ひな形）</td></tr>
 *   <tr><td>{@code script_analyze}</td><td>{@code docId}、{@code version}、{@code text}</td><td>{@code script_diagnostics}（古い版なら {@code stale}）</td></tr>
 *   <tr><td>{@code script_complete}</td><td>同上と {@code line}・{@code column}</td><td>{@code script_completions}</td></tr>
 *   <tr><td>{@code script_hover}</td><td>同上</td><td>{@code script_hover}</td></tr>
 *   <tr><td>{@code script_save}</td><td>{@code docId}、{@code baseRevision}、{@code text}</td><td>{@code script_saved}（書式化した文字と新しい版、影響を受けるプログラム {@code affected}）か {@code script_save_rejected}</td></tr>
 *   <tr><td>{@code script_close}</td><td>{@code docId}</td><td>{@code script_closed}</td></tr>
 *   <tr><td>{@code script_apply}</td><td>{@code docId}、{@code version}、{@code text}、{@code viewKey}、{@code op}</td>
 *       <td>{@code script_applied}（書式化した文字・診断・ブロック）か {@code script_apply_rejected}（PL-5）</td></tr>
 *   <tr><td>{@code script_refactor}</td><td>同上と {@code kind}（{@code extract}・{@code rename}・{@code signature}（PK-3））</td>
 *       <td>{@code script_refactored} か {@code script_refactor_rejected}（PL-5）</td></tr>
 * </table>
 *
 * 拒むときは {@code script_error} と理由（{@code session_closed}・{@code unknown_document}・{@code bad_name}・{@code not_lunex_script}・
 * {@code outside_workspace}・{@code locked}・{@code host_not_allowed}・{@code too_large}・{@code bad_request}・{@code load_failed}・
 * {@code permission}（PL-6c。そのワークスペースを読み書きできない））。
 * {@code script_analyze} に {@code blocks: true} を付けると、構文が正しいときにブロック表示の表示用データ（{@code blocks}）と、その文字の
 * 鍵（{@code viewKey}）を返し、診断に付け先のノード（{@code node}）を足す。ブロックの操作はその文字と鍵を送り返す（PL-5。§8.4）。
 */
public final class ScriptEditorService {

    public static final int MAX_TEXT_LENGTH = EditorEngine.MAX_TEXT_LENGTH;
    public static final long STORE_TIMEOUT_MS = 5_000;

    /** 保存先（クライアントではサーバーへのパケット、試験では手元の表）。 */
    public interface ProgramStore {
        CompletableFuture<Loaded> load(String workspace, String path);

        /**
         * 保存されている内容の版が {@code baseRevision} と同じときだけ書き込む（比較と書き込みは保存先で 1 度に行う）。
         */
        CompletableFuture<Saved> save(String workspace, String path, String text, String baseRevision);

        /** ワークスペースの {@code .cs} のファイルすべて（保存されている内容。補助クラスを探すのに使う。PC-7b）。 */
        CompletableFuture<List<Source>> sources(String workspace);

        /** まとめて保存する。すべての版が基準と同じときだけ、すべてを書く（ファイルをまたぐ名前の変更。PC-7b）。 */
        CompletableFuture<Saved> saveAll(String workspace, List<FileChange> changes);

        /** ワークスペースのファイルとフォルダー（{@code .cs} 以外も。文字として読めないものには印が付く。PI-1・S-1）。 */
        CompletableFuture<List<WorkspaceFiles.Entry>> files(String workspace);

        /** 消す（ないファイルでも成功。PI-1）。 */
        CompletableFuture<Saved> delete(String workspace, String path);
    }

    /** 保存先が、理由を付けて断った（{@code permission}・{@code unreadable} など）。{@link ProgramStore} の future をこれで失敗にする。 */
    public static final class StoreRefusal extends RuntimeException {
        public StoreRefusal(String reason) {
            super(reason, null, false, false);
        }
    }

    /** 保存先の失敗から、利用者に示す理由。保存先が理由を付けていなければ（応答がないなど）{@code load_failed}。 */
    static String reasonOf(@Nullable Throwable error) {
        for (Throwable e = error; e != null; e = e.getCause()) if (e instanceof StoreRefusal) return e.getMessage();
        return "load_failed";
    }

    /** まとめて保存するファイル 1 つ。 */
    public record FileChange(String path, String text, String baseRevision) {
    }

    public record Loaded(String text, String revision) {
    }

    /**
     * 保存の結果。{@code saved} なら {@code revision} は新しい版。そうでなければ {@code reason}（{@code conflict} なら
     * {@code revision} は保存先の今の版）。
     */
    public record Saved(boolean saved, String revision, String reason) {
        public static Saved ok(String revision) {
            return new Saved(true, revision, "");
        }

        public static Saved conflict(String current) {
            return new Saved(false, current, "conflict");
        }

        public static Saved rejected(String reason) {
            return new Saved(false, "", reason);
        }
    }

    private final EditorEngine engine;
    private final ProgramStore store;
    private final long timeoutMs;
    private final Map<ScriptLedger.Context, JsonObject> catalogs = new ConcurrentHashMap<>();

    public ScriptEditorService(Supplier<ScriptLedger> ledger, ProgramStore store) {
        this(ledger, store, STORE_TIMEOUT_MS);
    }

    public ScriptEditorService(Supplier<ScriptLedger> ledger, ProgramStore store, long timeoutMs) {
        this.engine = new EditorEngine(ledger);
        this.store = store;
        this.timeoutMs = timeoutMs;
    }

    /** 言語の処理（ゲーム内の編集の層と共有する。PI-0）。 */
    public EditorEngine engine() {
        return engine;
    }

    /** {@code script_} で始まる要求か。 */
    public static boolean handles(String action) {
        return action != null && action.startsWith("script_");
    }

    /** 要求 1 つを処理して応答を返す（例外は投げない）。 */
    public JsonObject handle(EditorSession session, JsonObject req) {
        String action = str(req, "action");
        try {
            if (session.isClosed()) return error(action, null, "session_closed", session.closeReason());
            return switch (action) {
                case "script_catalog" -> catalog(session, req);
                case "script_open" -> open(session, req);
                case "script_analyze" -> analyze(session, req);
                case "script_complete" -> complete(session, req);
                case "script_hover" -> hover(session, req);
                case "script_save" -> save(session, req);
                case "script_close" -> close(session, req);
                case "script_apply" -> apply(session, req);
                case "script_refactor" -> refactor(session, req);
                default -> error(action, null, "bad_request", "unknown action");
            };
        } catch (EditorRefusal r) {
            return error(action, r.docId, r.reason, r.getMessage());
        } catch (RuntimeException e) {
            return error(action, str(req, "docId"), "internal", e.toString());
        }
    }

    // ==========================================
    // 要求
    // ==========================================

    private JsonObject catalog(EditorSession session, JsonObject req) {
        HostKind host = hostOf(session, req, null);
        ScriptLedger.Context ctx = context(session, host);
        JsonObject body = catalogs.computeIfAbsent(ctx, this::buildCatalog);
        JsonObject res = body.deepCopy();
        res.addProperty("type", "script_catalog");
        res.addProperty("provisional", session.provisional());
        return res;
    }

    private JsonObject open(EditorSession session, JsonObject req) {
        String docId = str(req, "docId");
        String[] target = session.resolve(docId);
        HostKind host = hostOf(session, req, docId);
        Loaded loaded;
        String reason = "load_failed";
        try {
            loaded = store.load(target[0], target[1]).get(timeoutMs, TimeUnit.MILLISECONDS);
            List<Source> files = store.sources(target[0]).get(timeoutMs, TimeUnit.MILLISECONDS);
            session.files = EditorEngine.usable(target[0], files);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            loaded = null;
        } catch (Exception e) {
            loaded = null;
            reason = reasonOf(e); // 権限がない（PL-6c）・文字として読めない（S-1）など
        }
        if (loaded == null) throw new EditorRefusal(docId, reason, target[0]);
        EditorSession.Doc doc = new EditorSession.Doc(docId, target[0], target[1], host);
        synchronized (session) {
            if (session.isClosed()) throw new EditorRefusal(docId, "session_closed", session.closeReason());
            session.docs.put(docId, doc);
        }
        JsonObject res = response("script_opened", docId);
        res.addProperty("host", host.id());
        res.addProperty("text", loaded.text());
        res.addProperty("revision", loaded.revision());
        res.addProperty("template", template(host, target[1]));
        res.addProperty("epoch", session.epoch());
        return res;
    }

    private JsonObject analyze(EditorSession session, JsonObject req) {
        EditorSession.Doc doc = doc(session, req);
        long version = version(req, doc);
        JsonObject res = response("script_diagnostics", doc.docId);
        res.addProperty("version", version);
        if (!accept(doc, version)) return stale(res);
        boolean blocks = req.has("blocks") && req.get("blocks").isJsonPrimitive() && req.get("blocks").getAsBoolean();
        EditorEngine.Analyzed a = engine.analyze(target(session, doc), text(req, doc.docId), blocks);
        res.addProperty("stale", false);
        addAnalysis(res, a, locale(req));
        return res;
    }

    // ==========================================
    // ブロック（PL-5）
    // ==========================================

    public static String viewKey(String text) {
        return EditorEngine.viewKey(text);
    }

    private static void addAnalysis(JsonObject res, EditorEngine.Analyzed a, Locale locale) {
        res.addProperty("syntaxOk", !a.analysis().syntax().hasErrors());
        res.add("diagnostics", diagnostics(a.source(), a.diagnostics(), locale, a.tree()));
        if (a.view() == null) return;
        res.addProperty("viewKey", a.viewKey());
        res.add("blocks", BlockJson.view(a.view()));
        res.add("own", BlockJson.palette(a.own()));
    }

    /** 操作の対象の文字（版と鍵を確かめる）。古い版なら null。 */
    private BlockTree target(EditorSession.Doc doc, JsonObject req, JsonObject res) {
        long version = version(req, doc);
        res.addProperty("version", version);
        if (!accept(doc, version)) return null;
        String text = text(req, doc.docId);
        String key = str(req, "viewKey");
        if (!key.isEmpty() && !key.equals(viewKey(text))) throw new EditorRefusal(doc.docId, "stale_view", "viewKey");
        BlockTree tree = EditorEngine.tree(doc.path, text);
        if (tree == null) throw new EditorRefusal(doc.docId, "syntax", "the text has syntax errors");
        return tree;
    }

    private JsonObject apply(EditorSession session, JsonObject req) {
        EditorSession.Doc doc = doc(session, req);
        JsonObject res = response("script_applied", doc.docId);
        BlockTree tree = target(doc, req, res);
        if (tree == null) return stale(res);
        BlockEdit.Op op = op(doc.docId, req.get("op"));
        // Task を返す API（パレットの task）は、待てる所なら await を付けて置く（PK-1）
        if (req.get("op") instanceof JsonObject o && o.get("task") instanceof JsonPrimitive t && t.isBoolean() && t.getAsBoolean()) {
            op = BlockEdit.awaiting(tree, op);
        }
        BlockEdit.Result r = BlockEdit.apply(tree, op);
        if (!r.ok()) {
            JsonObject rej = response("script_apply_rejected", doc.docId);
            rej.add("version", res.get("version"));
            rej.addProperty("reason", r.reason());
            if (r.detail() != null) rej.addProperty("detail", r.detail());
            if (r.attempted() != null) {
                rej.add("diagnostics", diagnostics(new Source(doc.path, r.attempted()), r.diagnostics(), locale(req), null));
            }
            return rej;
        }
        return edited(session, doc, req, res, r.text());
    }

    private JsonObject refactor(EditorSession session, JsonObject req) {
        EditorSession.Doc doc = doc(session, req);
        JsonObject res = response("script_refactored", doc.docId);
        BlockTree tree = target(doc, req, res);
        if (tree == null) return stale(res);
        Refactor.Result r = switch (str(req, "kind")) {
            case "extract" -> engine.extract(target(session, doc), tree, str(req, "list"), integer(req, "from", doc.docId),
                    integer(req, "to", doc.docId), str(req, "name"), req.has("label") ? str(req, "label") : null);
            case "rename" -> {
                int node = integer(req, "node", doc.docId);
                yield everywhere(session, doc, tree, t -> engine.rename(t, tree, node, str(req, "name")), str(req, "everywhere").equals("true"), res);
            }
            case "signature" -> {
                int node = integer(req, "node", doc.docId);
                SignatureEdit.Change change = change(doc.docId, req);
                yield everywhere(session, doc, tree, t -> engine.reshape(t, tree, node, change), str(req, "everywhere").equals("true"), res);
            }
            default -> throw new EditorRefusal(doc.docId, "bad_request", "kind");
        };
        if (!r.ok()) {
            JsonObject rej = response("script_refactor_rejected", doc.docId);
            rej.add("version", res.get("version"));
            rej.addProperty("reason", r.reason());
            if (r.detail() != null && !r.detail().isEmpty()) rej.addProperty("detail", r.detail());
            return rej;
        }
        return edited(session, doc, req, res, r.text());
    }

    /**
     * 引数の変更（PK-3）。{@code params} は新しい並びで、{@code {keep: 番号}} か {@code {type, name, value?, default?}}。{@code label} は
     * 新しいラベル（なければ今のものを引数に合わせる。空ならブロックをやめる）。
     */
    private static SignatureEdit.Change change(String docId, JsonObject req) {
        if (!(req.get("params") instanceof JsonArray params)) throw new EditorRefusal(docId, "bad_request", "params");
        List<SignatureEdit.Param> out = new ArrayList<>();
        for (JsonElement e : params) {
            if (!(e instanceof JsonObject o)) throw new EditorRefusal(docId, "bad_request", "params");
            out.add(o.has("keep") ? new SignatureEdit.Keep(integer(o, "keep", docId))
                    : new SignatureEdit.Add(str(o, "type"), str(o, "name"), o.has("value") ? str(o, "value") : null, o.has("default") ? str(o, "default") : null));
        }
        return new SignatureEdit.Change(out, req.has("label") ? str(req, "label") : null);
    }

    /**
     * 名前と引数の変更。ほかのファイルも変わるなら {@code other_files}（{@code detail} はその名前）で拒み、{@code everywhere: true} を付けた要求で、
     * すべてのファイルをまとめて保存する（PC-7b）。このファイルに未保存の変更があれば {@code unsaved}。応答には、このファイルの新しい版
     * （{@code revision}）と変えたファイル（{@code files}）が付く。
     */
    private Refactor.Result everywhere(EditorSession session, EditorSession.Doc doc, BlockTree tree, Function<EditorEngine.Target, Refactor.Everywhere> work,
                                       boolean everywhere, JsonObject res) {
        refresh(session, doc);
        Refactor.Everywhere e = work.apply(target(session, doc));
        if (!e.ok()) return Refactor.Result.fail(e.reason(), e.detail());
        List<String> others = e.others(doc.path);
        if (others.isEmpty()) return Refactor.Result.ok(e.texts().get(doc.path));
        if (!everywhere) return Refactor.Result.fail("other_files", String.join(", ", others));
        if (!session.lockedFile().isEmpty()) return Refactor.Result.fail("locked", session.lockedFile());
        if (session.files.stream().noneMatch(f -> f.name().equals(doc.path) && f.text().equals(tree.source().text()))) return Refactor.Result.fail("unsaved", doc.path);
        List<FileChange> changes = changes(e, session.files);
        Saved saved = await(store.saveAll(doc.workspace, changes));
        if (saved == null || !saved.saved()) return Refactor.Result.fail(saved == null ? "unknown" : saved.reason(), "");
        for (FileChange c : changes) session.files = EditorEngine.with(session.files, c.path(), c.text());
        String text = e.texts().getOrDefault(doc.path, tree.source().text());
        res.addProperty("revision", ProgramFiles.revision(text));
        JsonArray files = new JsonArray();
        changes.forEach(c -> files.add(c.path()));
        res.add("files", files);
        return Refactor.Result.ok(text);
    }

    /** 書き換えるファイルと、その基準の版（{@code files} は読んだときの内容）。 */
    static List<FileChange> changes(Refactor.Everywhere e, List<Source> files) {
        return files.stream().filter(f -> e.texts().containsKey(f.name()))
                .map(f -> new FileChange(f.name(), e.texts().get(f.name()), ProgramFiles.revision(f.text()))).toList();
    }

    /** ワークスペースのファイルを読み直す（読めなければ {@code load_failed}）。 */
    private void refresh(EditorSession session, EditorSession.Doc doc) {
        List<Source> files = await(store.sources(doc.workspace));
        if (files == null) throw new EditorRefusal(doc.docId, "load_failed", "files");
        session.files = EditorEngine.usable(doc.workspace, files);
    }

    private EditorEngine.Target target(EditorSession session, EditorSession.Doc doc) {
        return new EditorEngine.Target(context(session, doc.host), doc.workspace, doc.path, session.files);
    }

    /** 書き換えた文字の診断とブロックを返す。 */
    private JsonObject edited(EditorSession session, EditorSession.Doc doc, JsonObject req, JsonObject res, String text) {
        res.addProperty("stale", false);
        res.addProperty("text", text);
        addAnalysis(res, engine.analyze(target(session, doc), text, true), locale(req));
        return res;
    }

    private static BlockEdit.Op op(String docId, JsonElement e) {
        if (!(e instanceof JsonObject o)) throw new EditorRefusal(docId, "bad_request", "op");
        return switch (str(o, "kind")) {
            case "insert" -> new BlockEdit.Insert(str(o, "list"), integer(o, "index", docId), code(o, docId));
            case "delete" -> new BlockEdit.Delete(integer(o, "node", docId));
            case "move" -> new BlockEdit.Move(integer(o, "node", docId), str(o, "list"), integer(o, "index", docId));
            case "replace" -> new BlockEdit.Replace(integer(o, "node", docId), code(o, docId));
            default -> throw new EditorRefusal(docId, "bad_request", "op.kind");
        };
    }

    private static String code(JsonObject o, String docId) {
        JsonElement c = o.get("code");
        if (c == null || !c.isJsonPrimitive()) throw new EditorRefusal(docId, "bad_request", "code");
        String s = c.getAsString();
        if (s.length() > MAX_TEXT_LENGTH) throw new EditorRefusal(docId, "too_large", String.valueOf(s.length()));
        return s;
    }

    private static int integer(JsonObject o, String key, String docId) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) throw new EditorRefusal(docId, "bad_request", key);
        return e.getAsInt();
    }

    private JsonObject complete(EditorSession session, JsonObject req) {
        EditorSession.Doc doc = doc(session, req);
        long version = version(req, doc);
        JsonObject res = response("script_completions", doc.docId);
        res.addProperty("version", version);
        if (!accept(doc, version)) return stale(res);
        Source source = new Source(doc.path, text(req, doc.docId));
        int offset = offset(source, req, doc.docId);
        ScriptLedger.Context ctx = context(session, doc.host);
        Completion.Result r = engine.complete(target(session, doc), source, offset);
        Map<String, Doc> docsByName = engine.docs(ctx);
        Locale locale = locale(req);
        res.addProperty("stale", false);
        res.addProperty("member", r.member());
        res.add("range", range(Ranges.of(source, r.replace())));
        JsonArray items = new JsonArray();
        int i = 0;
        for (Completion.Item item : r.items()) {
            JsonObject o = new JsonObject();
            o.addProperty("label", item.label());
            o.addProperty("kind", item.kind().name().toLowerCase(Locale.ROOT));
            o.addProperty("detail", item.detail());
            o.addProperty("expected", item.expected());
            o.addProperty("sortText", String.format(Locale.ROOT, "%05d", i++));
            Doc d = docsByName.get(item.qualified());
            if (d != null && !d.isEmpty()) o.addProperty("documentation", text(d, locale));
            items.add(o);
        }
        res.add("items", items);
        return res;
    }

    private JsonObject hover(EditorSession session, JsonObject req) {
        EditorSession.Doc doc = doc(session, req);
        long version = version(req, doc);
        JsonObject res = response("script_hover", doc.docId);
        res.addProperty("version", version);
        if (!accept(doc, version)) return stale(res);
        Source source = new Source(doc.path, text(req, doc.docId));
        int offset = offset(source, req, doc.docId);
        ScriptLedger.Context ctx = context(session, doc.host);
        Hover.Info info = engine.hover(target(session, doc), source, offset);
        res.addProperty("stale", false);
        res.addProperty("found", info != null);
        if (info != null) {
            res.add("range", range(Ranges.of(source, info.span())));
            res.addProperty("name", info.name());
            res.addProperty("kind", info.kind().toLowerCase(Locale.ROOT));
            res.addProperty("typeText", info.type());
            Doc d = info.qualified() == null ? null : engine.docs(ctx).get(info.qualified());
            if (info.qualified() != null) res.addProperty("qualified", info.qualified());
            if (d != null && !d.isEmpty()) res.addProperty("documentation", text(d, locale(req)));
        }
        return res;
    }

    private JsonObject save(EditorSession session, JsonObject req) {
        EditorSession.Doc doc = doc(session, req);
        String base = str(req, "baseRevision");
        if (base.isEmpty()) throw new EditorRefusal(doc.docId, "bad_request", "baseRevision is required");
        refresh(session, doc);
        EditorEngine.Checked checked = engine.check(target(session, doc), text(req, doc.docId));
        if (checked.formatted() == null) {
            // 誤りのある版は保存しない（保存先は実行する版。下書きはブラウザが持つ。§8.1）
            JsonObject res = response("script_save_rejected", doc.docId);
            res.addProperty("reason", checked.reason());
            res.add("diagnostics", diagnostics(checked.analysis().syntax().source(), checked.analysis().ownDiagnostics(), locale(req), null));
            return res;
        }
        String formatted = checked.formatted();
        List<EditorEngine.Affected> affected = engine.affected(target(session, doc), formatted);
        Saved saved = await(store.save(doc.workspace, doc.path, formatted, base));
        if (saved == null || !saved.saved()) {
            JsonObject res = response("script_save_rejected", doc.docId);
            res.addProperty("reason", saved == null ? "unknown" : saved.reason());
            if (saved != null && !saved.revision().isEmpty()) res.addProperty("currentRevision", saved.revision());
            return res;
        }
        JsonObject res = response("script_saved", doc.docId);
        res.addProperty("revision", saved.revision());
        res.addProperty("text", formatted);
        session.files = EditorEngine.with(session.files, doc.path, formatted);
        JsonArray list = new JsonArray();
        for (EditorEngine.Affected a : affected) {
            JsonObject o = new JsonObject();
            o.addProperty("name", a.path());
            if (a.error() != null) o.addProperty("error", a.at() + " " + a.error().message(locale(req)));
            list.add(o);
        }
        res.add("affected", list);
        return res;
    }

    private JsonObject close(EditorSession session, JsonObject req) {
        String docId = str(req, "docId");
        session.docs.remove(docId);
        return response("script_closed", docId);
    }

    // ==========================================
    // 文書・版・範囲
    // ==========================================

    private static EditorSession.Doc doc(EditorSession session, JsonObject req) {
        String docId = str(req, "docId");
        EditorSession.Doc doc = session.docs.get(docId);
        if (doc == null) throw new EditorRefusal(docId, "unknown_document", "open the document first");
        return doc;
    }

    private static HostKind hostOf(EditorSession session, JsonObject req, String docId) {
        return session.hostNamed(str(req, "host"), docId);
    }

    private static long version(JsonObject req, EditorSession.Doc doc) {
        JsonElement v = req.get("version");
        if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber()) throw new EditorRefusal(doc.docId, "bad_request", "version");
        return v.getAsLong();
    }

    /** 受け取った版より古い要求は捨てる（応答の逆転と、古い入力での上書きを防ぐ）。同じ版は何度でも受ける。 */
    private static boolean accept(EditorSession.Doc doc, long version) {
        synchronized (doc) {
            if (version < doc.lastVersion) return false;
            doc.lastVersion = version;
            return true;
        }
    }

    private static JsonObject stale(JsonObject res) {
        res.addProperty("stale", true);
        return res;
    }

    private static String text(JsonObject req, String docId) {
        JsonElement t = req.get("text");
        if (t == null || !t.isJsonPrimitive()) throw new EditorRefusal(docId, "bad_request", "text");
        String s = t.getAsString();
        if (s.length() > MAX_TEXT_LENGTH) throw new EditorRefusal(docId, "too_large", String.valueOf(s.length()));
        return s;
    }

    private static int offset(Source source, JsonObject req, String docId) {
        JsonElement l = req.get("line");
        JsonElement c = req.get("column");
        if (l == null || c == null || !l.isJsonPrimitive() || !c.isJsonPrimitive()) throw new EditorRefusal(docId, "bad_request", "line/column");
        int line = l.getAsInt();
        int column = c.getAsInt();
        if (line < 1 || line > source.lineCount() || column < 1) throw new EditorRefusal(docId, "bad_request", "position " + line + ":" + column);
        return source.offset(line, column);
    }

    /** 保存先の応答を待つ。期限切れ・失敗は null（結果が分からない要求を自動では送り直さない）。 */
    private <T> T await(CompletableFuture<T> future) {
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    // ==========================================
    // 台帳
    // ==========================================

    ScriptLedger.Context context(EditorSession session, HostKind host) {
        return engine.context(session, host);
    }

    private JsonObject buildCatalog(ScriptLedger.Context ctx) {
        JsonObject o = new JsonObject();
        o.addProperty("host", ctx.host().id());
        JsonArray features = new JsonArray();
        new TreeSet<>(ctx.features()).forEach(features::add);
        o.add("features", features);
        JsonArray perms = new JsonArray();
        ctx.permissions().stream().map(p -> p.name().toLowerCase(Locale.ROOT)).sorted().forEach(perms::add);
        o.add("permissions", perms);
        JsonArray entries = new JsonArray();
        StringBuilder fingerprint = new StringBuilder();
        for (ScriptLedger.CatalogEntry e : engine.ledger().catalog(ctx)) {
            JsonObject j = new JsonObject();
            j.addProperty("kind", e.kind().name().toLowerCase(Locale.ROOT));
            j.addProperty("name", e.qualified());
            j.addProperty("signature", e.signature());
            JsonObject d = new JsonObject();
            d.addProperty("ja", e.doc().ja());
            d.addProperty("en", e.doc().en());
            j.add("doc", d);
            entries.add(j);
            fingerprint.append(e.qualified()).append('\u0000').append(e.signature()).append('\u0000')
                    .append(e.doc().ja()).append('\u0000').append(e.doc().en()).append('\n');
        }
        o.add("entries", entries);
        JsonArray keywords = new JsonArray();
        Completion.complete(Source.of(""), 0, engine.declarations(ctx)).items().stream()
                .filter(i -> i.kind() == Completion.ItemKind.KEYWORD).map(Completion.Item::label).forEach(keywords::add);
        o.add("keywords", keywords);
        JsonArray typeNames = new JsonArray();
        engine.declarations(ctx).namedTypes().keySet().forEach(typeNames::add);
        o.add("types", typeNames);
        o.addProperty("version", ProgramFiles.revision(fingerprint.toString()).substring(0, 16));
        o.add("palette", BlockJson.palette(engine.palette(ctx)));
        return o;
    }

    /** 新しいファイルのひな形。{@code lib/} の中なら補助クラス（PC-7b。名前はファイルの名前から決める）。 */
    public static String template(HostKind host, String path) {
        if (!path.startsWith(AiDefinition.LIBRARY_FOLDER)) return template(host);
        String file = path.substring(path.lastIndexOf('/') + 1);
        StringBuilder name = new StringBuilder();
        for (String word : file.substring(0, file.length() - ProgramFiles.DEFAULT_EXTENSION.length()).split("[^A-Za-z0-9]+")) {
            if (!word.isEmpty()) name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        if (name.isEmpty() || Character.isDigit(name.charAt(0))) name.insert(0, "Helper");
        return "public static class " + name + " {\n    public static int Twice(int n) {\n        return n * 2;\n    }\n}\n";
    }

    /** 新しいファイルのひな形（ホストのクラスと入口の形。台帳の宣言で診断 0 件・正規形になることを試験で確かめる）。 */
    public static String template(HostKind host) {
        String head = "public class Program : " + host.baseClass() + " {\n";
        return head + switch (host) {
            case COMPUTER, SCREEN -> "    public override void Main() {\n        Console.WriteLine(\"Hello!\");\n    }\n";
            case MOB -> "    public override async Task Main(Mob mob) {\n        Console.WriteLine(\"Hello!\");\n    }\n";
            case AI -> "    public override Node Main(Mob mob) {\n        return Bt.Run(() => mob.LookAround());\n    }\n";
        } + "}\n";
    }

    // ==========================================
    // JSON
    // ==========================================

    /** 診断。{@code tree} があれば付け先のノードの ID（{@code node}）を足す（ブロック表示で同じ診断を指す）。 */
    static JsonArray diagnostics(Source source, List<Diagnostic> diags, Locale locale, BlockTree tree) {
        JsonArray out = new JsonArray();
        for (Diagnostic d : diags) {
            JsonObject o = new JsonObject();
            o.addProperty("code", d.code().id());
            o.addProperty("severity", d.isError() ? "error" : "warning");
            o.addProperty("message", d.message(locale));
            o.add("range", range(Ranges.display(source, d.span())));
            if (tree != null) o.addProperty("node", BlockView.nodeOf(tree, d));
            out.add(o);
        }
        return out;
    }

    static JsonObject range(Ranges.Range r) {
        JsonObject o = new JsonObject();
        o.add("start", position(r.start()));
        o.add("end", position(r.end()));
        return o;
    }

    private static JsonObject position(Source.Position p) {
        JsonObject o = new JsonObject();
        o.addProperty("line", p.line());
        o.addProperty("column", p.column());
        return o;
    }

    private static Locale locale(JsonObject req) {
        return str(req, "lang").toLowerCase(Locale.ROOT).startsWith("ja") ? Locale.JAPANESE : Locale.ENGLISH;
    }

    private static String text(Doc d, Locale locale) {
        if (locale.getLanguage().equals("ja")) return d.ja().isEmpty() ? d.en() : d.ja();
        return d.en().isEmpty() ? d.ja() : d.en();
    }

    private static JsonObject response(String type, String docId) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        if (docId != null) o.addProperty("docId", docId);
        return o;
    }

    private static JsonObject error(String action, String docId, String reason, String detail) {
        JsonObject o = response("script_error", docId);
        o.addProperty("action", action);
        o.addProperty("reason", reason);
        if (detail != null && !detail.isEmpty()) o.addProperty("detail", detail);
        return o;
    }

    static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e instanceof JsonPrimitive p ? p.getAsString() : "";
    }
}
