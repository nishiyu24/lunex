package com.nishiyu.lunex.script.editor;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.decl.Doc;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.Permission;
import com.nishiyu.lunex.script.lang.check.Checker;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Ranges;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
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
 *   <tr><td>{@code script_save}</td><td>{@code docId}、{@code baseRevision}、{@code text}</td><td>{@code script_saved}（書式化した文字と新しい版）か {@code script_save_rejected}</td></tr>
 *   <tr><td>{@code script_close}</td><td>{@code docId}</td><td>{@code script_closed}</td></tr>
 *   <tr><td>{@code script_apply}</td><td>{@code docId}、{@code version}、{@code text}、{@code viewKey}、{@code op}</td>
 *       <td>{@code script_applied}（書式化した文字・診断・ブロック）か {@code script_apply_rejected}（PL-5）</td></tr>
 *   <tr><td>{@code script_refactor}</td><td>同上と {@code kind}（{@code extract}・{@code rename}）</td>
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

    /** 受け付ける文字の長さ（構文解析の上限と同じ）。 */
    public static final int MAX_TEXT_LENGTH = 512 * 1024;
    public static final long STORE_TIMEOUT_MS = 5_000;

    /** 保存先（クライアントではサーバーへのパケット、試験では手元の表）。 */
    public interface ProgramStore {
        CompletableFuture<Loaded> load(String workspace, String path);

        /**
         * 保存されている内容の版が {@code baseRevision} と同じときだけ書き込む（比較と書き込みは保存先で 1 度に行う）。
         */
        CompletableFuture<Saved> save(String workspace, String path, String text, String baseRevision);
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

    private final Supplier<ScriptLedger> ledgerSupplier;
    private volatile ScriptLedger ledger;
    private final ProgramStore store;
    private final long timeoutMs;
    private final Map<ScriptLedger.Context, Declarations> declarations = new ConcurrentHashMap<>();
    private final Map<ScriptLedger.Context, Map<String, Doc>> docs = new ConcurrentHashMap<>();
    private final Map<ScriptLedger.Context, JsonObject> catalogs = new ConcurrentHashMap<>();

    public ScriptEditorService(Supplier<ScriptLedger> ledger, ProgramStore store) {
        this(ledger, store, STORE_TIMEOUT_MS);
    }

    public ScriptEditorService(Supplier<ScriptLedger> ledger, ProgramStore store, long timeoutMs) {
        this.ledgerSupplier = ledger;
        this.store = store;
        this.timeoutMs = timeoutMs;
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
        } catch (Rejected r) {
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
        String[] target = target(session, docId);
        HostKind host = hostOf(session, req, docId);
        Loaded loaded;
        try {
            loaded = store.load(target[0], target[1]).get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            loaded = null;
        } catch (java.util.concurrent.ExecutionException e) {
            // サーバーが読ませなかった（PL-6c: ゲームの中でそのマシン・モブを開いていない）
            if (e.getCause() != null && "permission".equals(e.getCause().getMessage())) throw new Rejected(docId, "permission", target[0]);
            loaded = null;
        } catch (Exception e) {
            loaded = null;
        }
        if (loaded == null) throw new Rejected(docId, "load_failed", "no content");
        EditorSession.Doc doc = new EditorSession.Doc(docId, target[0], target[1], host);
        synchronized (session) {
            if (session.isClosed()) throw new Rejected(docId, "session_closed", session.closeReason());
            session.docs.put(docId, doc);
        }
        JsonObject res = response("script_opened", docId);
        res.addProperty("host", host.id());
        res.addProperty("text", loaded.text());
        res.addProperty("revision", loaded.revision());
        res.addProperty("template", template(host));
        res.addProperty("epoch", session.epoch());
        return res;
    }

    private JsonObject analyze(EditorSession session, JsonObject req) {
        EditorSession.Doc doc = doc(session, req);
        long version = version(req, doc);
        JsonObject res = response("script_diagnostics", doc.docId);
        res.addProperty("version", version);
        if (!accept(doc, version)) return stale(res);
        Source source = new Source(doc.path, text(req, doc.docId));
        LunexScript.Analysis a = LunexScript.analyze(source, declarations(session, doc.host));
        res.addProperty("stale", false);
        res.addProperty("syntaxOk", !a.syntax().hasErrors());
        boolean blocks = req.has("blocks") && req.get("blocks").isJsonPrimitive() && req.get("blocks").getAsBoolean();
        BlockTree tree = blocks && !a.syntax().hasErrors() ? BlockTree.of(a.syntax()) : null;
        res.add("diagnostics", diagnostics(source, a.diagnostics(), locale(req), tree));
        if (tree != null) addBlocks(res, tree, a);
        return res;
    }

    // ==========================================
    // ブロック（PL-5）
    // ==========================================

    /** 表示に使った文字の鍵（ブロックの操作で送り返す。ID はこの文字でだけ意味を持つ）。 */
    public static String viewKey(String text) {
        return ProgramFiles.revision(text).substring(0, 16);
    }

    private static void addBlocks(JsonObject res, BlockTree tree, LunexScript.Analysis a) {
        res.addProperty("viewKey", viewKey(tree.source().text()));
        res.add("blocks", BlockJson.view(BlockView.build(tree, a.check())));
    }

    /** 操作の対象の文字（版と鍵を確かめる）。古い版なら null。 */
    private BlockTree target(EditorSession.Doc doc, JsonObject req, JsonObject res) {
        long version = version(req, doc);
        res.addProperty("version", version);
        if (!accept(doc, version)) return null;
        String text = text(req, doc.docId);
        String key = str(req, "viewKey");
        if (!key.isEmpty() && !key.equals(viewKey(text))) throw new Rejected(doc.docId, "stale_view", "viewKey");
        Parser.Result parsed = Parser.parse(new Source(doc.path, text));
        if (parsed.hasErrors()) throw new Rejected(doc.docId, "syntax", "the text has syntax errors");
        return BlockTree.of(parsed);
    }

    private JsonObject apply(EditorSession session, JsonObject req) {
        EditorSession.Doc doc = doc(session, req);
        JsonObject res = response("script_applied", doc.docId);
        BlockTree tree = target(doc, req, res);
        if (tree == null) return stale(res);
        BlockEdit.Op op = op(doc.docId, req.get("op"));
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
        Declarations decls = declarations(session, doc.host);
        // 名前解決は表示に使った構文木そのものに対して行う（ID と参照の対応を保つ）
        LunexScript.Analysis a = new LunexScript.Analysis(tree.parsed(), Checker.check(tree.parsed(), decls));
        Refactor.Result r = switch (str(req, "kind")) {
            case "extract" -> Refactor.extract(tree, a.check(), decls, str(req, "list"), integer(req, "from", doc.docId),
                    integer(req, "to", doc.docId), str(req, "name"));
            case "rename" -> Refactor.rename(tree, a.check(), decls, integer(req, "node", doc.docId), str(req, "name"));
            default -> throw new Rejected(doc.docId, "bad_request", "kind");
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

    /** 書き換えた文字の診断とブロックを返す。 */
    private JsonObject edited(EditorSession session, EditorSession.Doc doc, JsonObject req, JsonObject res, String text) {
        Source source = new Source(doc.path, text);
        LunexScript.Analysis a = LunexScript.analyze(source, declarations(session, doc.host));
        BlockTree tree = BlockTree.of(a.syntax());
        res.addProperty("stale", false);
        res.addProperty("text", text);
        res.addProperty("syntaxOk", true);
        res.add("diagnostics", diagnostics(source, a.diagnostics(), locale(req), tree));
        addBlocks(res, tree, a);
        return res;
    }

    private static BlockEdit.Op op(String docId, JsonElement e) {
        if (!(e instanceof JsonObject o)) throw new Rejected(docId, "bad_request", "op");
        return switch (str(o, "kind")) {
            case "insert" -> new BlockEdit.Insert(str(o, "list"), integer(o, "index", docId), code(o, docId));
            case "delete" -> new BlockEdit.Delete(integer(o, "node", docId));
            case "move" -> new BlockEdit.Move(integer(o, "node", docId), str(o, "list"), integer(o, "index", docId));
            case "replace" -> new BlockEdit.Replace(integer(o, "node", docId), code(o, docId));
            default -> throw new Rejected(docId, "bad_request", "op.kind");
        };
    }

    private static String code(JsonObject o, String docId) {
        JsonElement c = o.get("code");
        if (c == null || !c.isJsonPrimitive()) throw new Rejected(docId, "bad_request", "code");
        String s = c.getAsString();
        if (s.length() > MAX_TEXT_LENGTH) throw new Rejected(docId, "too_large", String.valueOf(s.length()));
        return s;
    }

    private static int integer(JsonObject o, String key, String docId) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) throw new Rejected(docId, "bad_request", key);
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
        Completion.Result r = Completion.complete(source, offset, declarations(ctx));
        Map<String, Doc> docsByName = docs(ctx);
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
        Hover.Info info = offset < source.text().length() ? Hover.at(source, offset, declarations(ctx)) : null;
        res.addProperty("stale", false);
        res.addProperty("found", info != null);
        if (info != null) {
            res.add("range", range(Ranges.of(source, info.span())));
            res.addProperty("name", info.name());
            res.addProperty("kind", info.kind().toLowerCase(Locale.ROOT));
            res.addProperty("typeText", info.type());
            Doc d = info.qualified() == null ? null : docs(ctx).get(info.qualified());
            if (info.qualified() != null) res.addProperty("qualified", info.qualified());
            if (d != null && !d.isEmpty()) res.addProperty("documentation", text(d, locale(req)));
        }
        return res;
    }

    private JsonObject save(EditorSession session, JsonObject req) {
        EditorSession.Doc doc = doc(session, req);
        String base = str(req, "baseRevision");
        if (base.isEmpty()) throw new Rejected(doc.docId, "bad_request", "baseRevision is required");
        Source source = new Source(doc.path, text(req, doc.docId));
        LunexScript.Analysis a = LunexScript.analyze(source, declarations(session, doc.host));
        if (a.hasErrors()) {
            // 誤りのある版は保存しない（保存先は実行する版。下書きはブラウザが持つ。§8.1）
            JsonObject res = response("script_save_rejected", doc.docId);
            res.addProperty("reason", a.syntax().hasErrors() ? "syntax" : "errors");
            res.add("diagnostics", diagnostics(source, a.diagnostics(), locale(req), null));
            return res;
        }
        String formatted = LunexScript.format(source);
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

    private static String[] target(EditorSession session, String docId) {
        String[] parts = ProgramFiles.split(docId);
        if (parts == null || parts[1].endsWith("/")) throw new Rejected(docId, "bad_name", docId);
        if (!ProgramFiles.isLunexScript(parts[1])) throw new Rejected(docId, "not_lunex_script", docId);
        if (!parts[0].equals(session.workspace())) throw new Rejected(docId, "outside_workspace", session.workspace());
        if (!session.lockedFile().isEmpty() && !parts[1].equals(session.lockedFile())) throw new Rejected(docId, "locked", session.lockedFile());
        return parts;
    }

    private static EditorSession.Doc doc(EditorSession session, JsonObject req) {
        String docId = str(req, "docId");
        EditorSession.Doc doc = session.docs.get(docId);
        if (doc == null) throw new Rejected(docId, "unknown_document", "open the document first");
        return doc;
    }

    private static HostKind hostOf(EditorSession session, JsonObject req, String docId) {
        String name = str(req, "host");
        if (name.isEmpty()) return session.kind().hosts().get(0);
        for (HostKind h : session.kind().hosts()) if (h.id().equals(name)) return h;
        throw new Rejected(docId, "host_not_allowed", name);
    }

    private static long version(JsonObject req, EditorSession.Doc doc) {
        JsonElement v = req.get("version");
        if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber()) throw new Rejected(doc.docId, "bad_request", "version");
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
        if (t == null || !t.isJsonPrimitive()) throw new Rejected(docId, "bad_request", "text");
        String s = t.getAsString();
        if (s.length() > MAX_TEXT_LENGTH) throw new Rejected(docId, "too_large", String.valueOf(s.length()));
        return s;
    }

    private static int offset(Source source, JsonObject req, String docId) {
        JsonElement l = req.get("line");
        JsonElement c = req.get("column");
        if (l == null || c == null || !l.isJsonPrimitive() || !c.isJsonPrimitive()) throw new Rejected(docId, "bad_request", "line/column");
        int line = l.getAsInt();
        int column = c.getAsInt();
        if (line < 1 || line > source.lineCount() || column < 1) throw new Rejected(docId, "bad_request", "position " + line + ":" + column);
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

    private ScriptLedger ledger() {
        ScriptLedger l = ledger;
        if (l == null) {
            synchronized (this) {
                if (ledger == null) ledger = ledgerSupplier.get();
                l = ledger;
            }
        }
        return l;
    }

    ScriptLedger.Context context(EditorSession session, HostKind host) {
        Set<String> features = session.features() == null ? ledger().knownFeatures() : session.features();
        Set<Permission> permissions = session.permissions();
        return new ScriptLedger.Context(host, features, permissions);
    }

    private Declarations declarations(EditorSession session, HostKind host) {
        return declarations(context(session, host));
    }

    private Declarations declarations(ScriptLedger.Context ctx) {
        return declarations.computeIfAbsent(ctx, c -> ledger().declarations(c));
    }

    /** 台帳の項目名 → 説明。 */
    private Map<String, Doc> docs(ScriptLedger.Context ctx) {
        return docs.computeIfAbsent(ctx, c -> {
            Map<String, Doc> out = new HashMap<>();
            for (ScriptLedger.CatalogEntry e : ledger().catalog(c)) out.putIfAbsent(e.qualified(), e.doc());
            return out;
        });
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
        for (ScriptLedger.CatalogEntry e : ledger().catalog(ctx)) {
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
        Completion.complete(Source.of(""), 0, declarations(ctx)).items().stream()
                .filter(i -> i.kind() == Completion.ItemKind.KEYWORD).map(Completion.Item::label).forEach(keywords::add);
        o.add("keywords", keywords);
        JsonArray typeNames = new JsonArray();
        declarations(ctx).namedTypes().keySet().forEach(typeNames::add);
        o.add("types", typeNames);
        o.addProperty("version", ProgramFiles.revision(fingerprint.toString()).substring(0, 16));
        o.add("palette", BlockJson.palette(BlockPalette.build(ctx.host(), ledger().catalog(ctx), declarations(ctx))));
        return o;
    }

    /** 新しいファイルのひな形（ホストのクラスと入口の形。台帳の宣言で診断 0 件・正規形になることを試験で確かめる）。 */
    public static String template(HostKind host) {
        String head = "public class Program : " + host.baseClass() + " {\n";
        return head + switch (host) {
            case MACHINE, SCREEN -> "    public override void Main() {\n        Console.WriteLine(\"Hello!\");\n    }\n";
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

    /** 拒む理由付きの中断。 */
    private static final class Rejected extends RuntimeException {
        final String docId;
        final String reason;

        Rejected(String docId, String reason, String detail) {
            super(detail, null, false, false);
            this.docId = docId;
            this.reason = reason;
        }
    }
}
