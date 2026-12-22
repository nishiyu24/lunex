package com.nishiyu.lunex.script.editor;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.Permission;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * エディタとの {@code script_*} のやり取り（PL-4。DESIGN_PLAN.md B §8.2・§10）。
 * <ul>
 *   <li>位置・診断: Monaco と同じ行・列で返し、日本語の文言も選べる</li>
 *   <li>応答の逆転: 古い版の解析・補完は {@code stale} で捨てる</li>
 *   <li>競合: 他の保存の後に古い版を基準に保存すると拒み、今の版を返す（上書きしない）</li>
 *   <li>切断・置き換え・対象の切替: 閉じたセッションと切り替えの前に開いた文書を拒む。別のセッションの文書は使えない</li>
 *   <li>保存: 誤りのある版は保存せず、保存する文字は Java が書式化した正規形</li>
 *   <li>名前・ホスト・大きさ: ワークスペースの外・.lx でない・固定のファイル以外・ページに合わないホスト・大きすぎる文字を拒む</li>
 *   <li>台帳: 補完の説明と一覧が台帳（{@link ScriptLedger#catalog}）と同じ。ホストのひな形は診断 0 件</li>
 * </ul>
 */
class ScriptEditorServiceTest {

    private static final ScriptLedger LEDGER = ScriptLedger.fromRegistries();

    /** サーバーの {@code ProgramSync} と同じく、版の比較と書き込みを 1 度に行う保存先。 */
    static final class MemoryStore implements ScriptEditorService.ProgramStore {
        final Map<String, String> files = new ConcurrentHashMap<>();
        final List<String> saves = new ArrayList<>();
        volatile boolean hang;

        @Override
        public CompletableFuture<ScriptEditorService.Loaded> load(String workspace, String path) {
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
        public CompletableFuture<List<com.nishiyu.lunex.script.lang.Source>> sources(String workspace) {
            return CompletableFuture.completedFuture(files.entrySet().stream().filter(e -> e.getKey().startsWith(workspace + "/")).sorted(Map.Entry.comparingByKey())
                    .map(e -> new com.nishiyu.lunex.script.lang.Source(e.getKey().substring(workspace.length() + 1), e.getValue())).toList());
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
    }

    private final MemoryStore store = new MemoryStore();
    private final ScriptEditorService service = new ScriptEditorService(() -> LEDGER, store, 300);

    private static JsonObject req(String action, Object... kv) {
        JsonObject o = new JsonObject();
        o.addProperty("action", action);
        for (int i = 0; i < kv.length; i += 2) {
            Object v = kv[i + 1];
            if (v instanceof Number n) o.addProperty((String) kv[i], n);
            else if (v instanceof Boolean b) o.addProperty((String) kv[i], b);
            else o.addProperty((String) kv[i], String.valueOf(v));
        }
        return o;
    }

    private JsonObject open(EditorSession s, String docId) {
        JsonObject r = service.handle(s, req("script_open", "docId", docId));
        assertEquals("script_opened", r.get("type").getAsString(), r.toString());
        return r;
    }

    private JsonObject analyze(EditorSession s, String docId, long version, String text) {
        return service.handle(s, req("script_analyze", "docId", docId, "version", version, "text", text, "lang", "en_us"));
    }

    private static String reason(JsonObject r) {
        return r.has("reason") ? r.get("reason").getAsString() : "";
    }

    private static EditorSession machine() {
        return new EditorSession(EditorSession.Kind.MACHINE, "ws1", "");
    }

    // ==========================================
    // 位置と診断
    // ==========================================

    @Test
    void diagnosticsCarryMonacoPositionsAndLocalizedMessages() {
        EditorSession s = machine();
        open(s, "ws1/a.cs");
        String text = "public class Program : MachineScript {\npublic override void Main() {\r\n    var 名前 = \"😀😀\"; undeclaredName = 1;\r\n}\r\n}\n";
        JsonObject en = analyze(s, "ws1/a.cs", 1, text);
        assertEquals("script_diagnostics", en.get("type").getAsString());
        assertFalse(en.get("stale").getAsBoolean());
        assertTrue(en.get("syntaxOk").getAsBoolean());
        JsonObject d = en.getAsJsonArray("diagnostics").get(0).getAsJsonObject();
        assertEquals("assign_to_undeclared", d.get("code").getAsString());
        assertEquals("error", d.get("severity").getAsString());
        JsonObject start = d.getAsJsonObject("range").getAsJsonObject("start");
        JsonObject end = d.getAsJsonObject("range").getAsJsonObject("end");
        assertEquals(3, start.get("line").getAsInt());
        assertEquals(22, start.get("column").getAsInt(), "絵文字は 2 列ずつ（UTF-16）");
        assertEquals(36, end.get("column").getAsInt());
        assertTrue(d.get("message").getAsString().contains("undeclaredName"));

        JsonObject ja = service.handle(s, req("script_analyze", "docId", "ws1/a.cs", "version", 1, "text", text, "lang", "ja_jp"));
        String jaMessage = ja.getAsJsonArray("diagnostics").get(0).getAsJsonObject().get("message").getAsString();
        assertTrue(jaMessage.contains("宣言していない"), jaMessage);

        JsonObject broken = analyze(s, "ws1/a.cs", 2, "public class Program : MachineScript {\npublic override void Main() {\n    int x = 1\n}\n}\n");
        assertFalse(broken.get("syntaxOk").getAsBoolean());
        JsonObject semicolon = broken.getAsJsonArray("diagnostics").get(0).getAsJsonObject();
        assertEquals("expected", semicolon.get("code").getAsString());
        assertEquals(3, semicolon.getAsJsonObject("range").getAsJsonObject("start").get("line").getAsInt());
        assertEquals(13, semicolon.getAsJsonObject("range").getAsJsonObject("start").get("column").getAsInt(), "行末の 1 文字に広げる");
    }

    // ==========================================
    // 応答の逆転
    // ==========================================

    @Test
    void olderVersionsAreAnsweredAsStale() {
        EditorSession s = machine();
        open(s, "ws1/a.cs");
        assertFalse(analyze(s, "ws1/a.cs", 5, "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n").get("stale").getAsBoolean());
        JsonObject old = analyze(s, "ws1/a.cs", 4, "public class Program : MachineScript {\npublic override void Main() {\n    oldText = 1;\n}\n}\n");
        assertTrue(old.get("stale").getAsBoolean(), "版 5 の後に届いた版 4");
        assertFalse(old.has("diagnostics"), "古い版の診断は返さない");
        assertEquals(4, old.get("version").getAsLong());
        // 同じ版は何度でも（解析と補完が同じ版で並ぶ）
        assertFalse(analyze(s, "ws1/a.cs", 5, "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n").get("stale").getAsBoolean());
        JsonObject completeOld = service.handle(s, req("script_complete", "docId", "ws1/a.cs", "version", 3,
                "text", "public class Program : MachineScript {\npublic override void Main() {\n    \n}\n}\n", "line", 2, "column", 5));
        assertTrue(completeOld.get("stale").getAsBoolean());
        JsonObject hoverOld = service.handle(s, req("script_hover", "docId", "ws1/a.cs", "version", 2,
                "text", "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n", "line", 1, "column", 6));
        assertTrue(hoverOld.get("stale").getAsBoolean());
    }

    @Test
    void concurrentRequestsNeverAcceptAnOlderVersionAfterANewerOne() throws Exception {
        EditorSession s = machine();
        open(s, "ws1/a.cs");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<JsonObject>> results = new ArrayList<>();
            for (int v = 1; v <= 200; v++) {
                final int ver = v;
                results.add(pool.submit(() -> analyze(s, "ws1/a.cs", ver, "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n")));
            }
            Map<Long, Boolean> accepted = new HashMap<>();
            for (Future<JsonObject> f : results) {
                JsonObject r = f.get();
                accepted.put(r.get("version").getAsLong(), !r.get("stale").getAsBoolean());
            }
            assertEquals(200, accepted.size());
            assertTrue(accepted.get(200L), "最新の版はどの順で届いても受ける");
            assertTrue(analyze(s, "ws1/a.cs", 199, "x").get("stale").getAsBoolean(), "200 を受けた後の 199");
            assertFalse(analyze(s, "ws1/a.cs", 200, "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n").get("stale").getAsBoolean());
        } finally {
            pool.shutdownNow();
        }
    }

    // ==========================================
    // 保存と競合
    // ==========================================

    @Test
    void saveFormatsAndReturnsTheNewRevision() {
        EditorSession s = machine();
        JsonObject opened = open(s, "ws1/a.cs");
        assertEquals("", opened.get("text").getAsString());
        assertEquals(ProgramFiles.revision(""), opened.get("revision").getAsString());
        String messy = "public class Program : MachineScript {\npublic override void Main()   {\r\n  Console.WriteLine( \"hi\" ) ;\r\n}\n}";
        JsonObject saved = service.handle(s, req("script_save", "docId", "ws1/a.cs", "baseRevision", opened.get("revision").getAsString(), "text", messy));
        assertEquals("script_saved", saved.get("type").getAsString(), saved.toString());
        String formatted = "public class Program : MachineScript {\n    public override void Main() {\n        Console.WriteLine(\"hi\");\n    }\n}\n";
        assertEquals(formatted, saved.get("text").getAsString());
        assertEquals(formatted, store.files.get("ws1/a.cs"), "保存するのは正規形");
        assertEquals(ProgramFiles.revision(formatted), saved.get("revision").getAsString());
    }

    @Test
    void savingOnTopOfAnotherSaveIsRejectedAsAConflict() {
        EditorSession tabA = machine();
        String base = open(tabA, "ws1/a.cs").get("revision").getAsString();
        // 別の編集（ゲーム内のファイル管理・別のエディタ）が先に保存した
        store.files.put("ws1/a.cs", "public class Program : MachineScript {\npublic override void Main() {\n    Console.WriteLine(\"other\");\n}\n}\n");
        JsonObject r = service.handle(tabA, req("script_save", "docId", "ws1/a.cs", "baseRevision", base, "text", "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n"));
        assertEquals("script_save_rejected", r.get("type").getAsString());
        assertEquals("conflict", reason(r));
        assertEquals(ProgramFiles.revision(store.files.get("ws1/a.cs")), r.get("currentRevision").getAsString());
        assertTrue(store.files.get("ws1/a.cs").contains("other"), "上書きしない");
        // 開き直して今の版を基準にすれば保存できる
        String now = open(tabA, "ws1/a.cs").get("revision").getAsString();
        JsonObject ok = service.handle(tabA, req("script_save", "docId", "ws1/a.cs", "baseRevision", now, "text", "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n"));
        assertEquals("script_saved", ok.get("type").getAsString());
    }

    @Test
    void erroneousProgramsAreNotSaved() {
        EditorSession s = machine();
        String base = open(s, "ws1/a.cs").get("revision").getAsString();
        JsonObject syntax = service.handle(s, req("script_save", "docId", "ws1/a.cs", "baseRevision", base, "text", "public class Program : MachineScript {\npublic override void Main() {\n    int x = 1\n}\n}\n"));
        assertEquals("syntax", reason(syntax));
        assertTrue(syntax.getAsJsonArray("diagnostics").size() > 0);
        JsonObject types = service.handle(s, req("script_save", "docId", "ws1/a.cs", "baseRevision", base, "text", "public class Program : MachineScript {\npublic override void Main() {\n    int x = \"a\";\n}\n}\n"));
        assertEquals("errors", reason(types));
        JsonObject noMain = service.handle(s, req("script_save", "docId", "ws1/a.cs", "baseRevision", base, "text", "int f() => 1;\n"));
        assertEquals("errors", reason(noMain));
        assertEquals(List.of(), store.saves, "保存先に届いていない");
        JsonObject noBase = service.handle(s, req("script_save", "docId", "ws1/a.cs", "text", "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n"));
        assertEquals("bad_request", reason(noBase));
    }

    @Test
    void anUnansweredSaveIsReportedAsUnknownAndNotRetried() {
        EditorSession s = machine();
        String base = open(s, "ws1/a.cs").get("revision").getAsString();
        store.hang = true;
        JsonObject r = service.handle(s, req("script_save", "docId", "ws1/a.cs", "baseRevision", base, "text", "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n"));
        assertEquals("script_save_rejected", r.get("type").getAsString());
        assertEquals("unknown", reason(r));
        assertEquals(List.of(), store.saves);
    }

    // ==========================================
    // セッション・切断・対象の切替
    // ==========================================

    @Test
    void closedSessionsAndOtherSessionsDocumentsAreRejected() {
        EditorSession old = machine();
        open(old, "ws1/a.cs");
        EditorSession newer = machine();
        // 別のセッションで開いた文書は使えない
        assertEquals("unknown_document", reason(analyze(newer, "ws1/a.cs", 1, "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n")));
        // 新しい接続に置き換えられた・切断したセッションは何も受けない
        old.close("replaced");
        JsonObject r = analyze(old, "ws1/a.cs", 1, "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n");
        assertEquals("script_error", r.get("type").getAsString());
        assertEquals("session_closed", reason(r));
        assertEquals("replaced", r.get("detail").getAsString());
        assertEquals("session_closed", reason(service.handle(old, req("script_open", "docId", "ws1/a.cs"))));
        assertEquals("session_closed", reason(service.handle(old, req("script_save", "docId", "ws1/a.cs", "baseRevision", "x", "text", ""))));
        assertEquals(Set.of(), old.openDocuments());
    }

    @Test
    void retargetingInvalidatesOpenDocuments() {
        EditorSession s = machine();
        open(s, "ws1/a.cs");
        int epoch = s.epoch();
        s.retarget("ws2", "");
        assertEquals(epoch + 1, s.epoch());
        assertEquals("unknown_document", reason(analyze(s, "ws1/a.cs", 1, "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n")), "切り替え前の文書");
        assertEquals("outside_workspace", reason(service.handle(s, req("script_open", "docId", "ws1/a.cs"))), "前のワークスペース");
        JsonObject reopened = open(s, "ws2/a.cs");
        assertEquals(epoch + 1, reopened.get("epoch").getAsInt());
        // 同じ対象への切り替えでも開き直す
        s.retarget("ws2", "");
        assertEquals("unknown_document", reason(analyze(s, "ws2/a.cs", 1, "")));
    }

    @Test
    void namesHostsAndSizesAreValidated() {
        EditorSession s = machine();
        for (String bad : List.of("ws1/../x.cs", "ws1/a/../../x.cs", "ws1//x.cs", "ws1/.hidden.cs", "ws1/a\\b.cs", "/ws1/x.cs",
                "ws1/C:x.cs", "../ws1/x.cs", "ws1/", "ws1", "")) {
            assertEquals("bad_name", reason(service.handle(s, req("script_open", "docId", bad))), bad);
        }
        assertEquals("not_lunex_script", reason(service.handle(s, req("script_open", "docId", "ws1/a.txt"))));
        assertEquals("outside_workspace", reason(service.handle(s, req("script_open", "docId", "other/a.cs"))));
        assertEquals("host_not_allowed", reason(service.handle(s, req("script_open", "docId", "ws1/a.cs", "host", "ai"))), "マシンのページで AI");
        assertEquals("host_not_allowed", reason(service.handle(s, req("script_open", "docId", "ws1/a.cs", "host", "nope"))));
        EditorSession locked = new EditorSession(EditorSession.Kind.MACHINE, "ws1", "boot.cs");
        assertEquals("locked", reason(service.handle(locked, req("script_open", "docId", "ws1/other.cs"))));
        open(locked, "ws1/boot.cs");

        open(s, "ws1/a.cs");
        String huge = "x".repeat(ScriptEditorService.MAX_TEXT_LENGTH + 1);
        assertEquals("too_large", reason(analyze(s, "ws1/a.cs", 1, huge)));
        assertEquals("bad_request", reason(service.handle(s, req("script_analyze", "docId", "ws1/a.cs", "text", "x"))), "版がない");
        assertEquals("bad_request", reason(service.handle(s, req("script_complete", "docId", "ws1/a.cs", "version", 9,
                "text", "x", "line", 5, "column", 1))), "範囲外の行");
        assertEquals("bad_request", reason(service.handle(s, req("script_nope"))));

        EditorSession entity = new EditorSession(EditorSession.Kind.ENTITY, "biomob_1", "");
        assertEquals("mob", open(entity, "biomob_1/p.cs").get("host").getAsString(), "エンティティのページの既定は個別プログラム");
        JsonObject ai = service.handle(entity, req("script_open", "docId", "biomob_1/ai.cs", "host", "ai"));
        assertEquals("ai", ai.get("host").getAsString());
    }

    // ==========================================
    // 補完・説明・台帳
    // ==========================================

    @Test
    void completionsAndHoverUseTheLedger() {
        EditorSession s = machine();
        open(s, "ws1/a.cs");
        String text = "public class Program : MachineScript {\npublic override void Main() {\n    var n = 1;\n    Http.\n}\n}\n";
        JsonObject c = service.handle(s, req("script_complete", "docId", "ws1/a.cs", "version", 1, "text", text,
                "line", 4, "column", 10, "lang", "ja_jp"));
        assertEquals("script_completions", c.get("type").getAsString(), c.toString());
        assertTrue(c.get("member").getAsBoolean());
        JsonObject get = find(c.getAsJsonArray("items"), "Get");
        assertEquals("method", get.get("kind").getAsString());
        assertTrue(get.get("detail").getAsString().contains("Task<"), get.toString());
        assertTrue(get.has("documentation"), "台帳の説明");
        JsonObject range = c.getAsJsonObject("range");
        assertEquals(10, range.getAsJsonObject("start").get("column").getAsInt());

        JsonObject names = service.handle(s, req("script_complete", "docId", "ws1/a.cs", "version", 2,
                "text", "public class Program : MachineScript {\npublic override void Main() {\n    var n = 1;\n    \n}\n}\n", "line", 4, "column", 5));
        JsonArray items = names.getAsJsonArray("items");
        assertNotNull(find(items, "n"));
        assertNotNull(find(items, "Inventory"), "マシンの API");
        JsonObject tick = find(items, "Tick");
        assertEquals("event", tick.get("kind").getAsString(), "イベントは Monaco の Event の候補");
        // 並びは Java が決めた順（sortText）
        List<String> sort = new ArrayList<>();
        for (JsonElement e : items) sort.add(e.getAsJsonObject().get("sortText").getAsString());
        assertEquals(sort.stream().sorted().toList(), sort);

        JsonObject h = service.handle(s, req("script_hover", "docId", "ws1/a.cs", "version", 3,
                "text", "public class Program : MachineScript {\npublic override void Main() {\n    Http.Get(\"u\");\n}\n}\n", "line", 3, "column", 10, "lang", "en_us"));
        assertTrue(h.get("found").getAsBoolean(), h.toString());
        assertEquals("Get", h.get("name").getAsString());
        assertEquals("Http.Get", h.get("qualified").getAsString());
        assertTrue(h.get("documentation").getAsString().contains("GET"), h.toString());
        // 標準の名前（Console など）は台帳の外なので型だけ
        JsonObject std = service.handle(s, req("script_hover", "docId", "ws1/a.cs", "version", 3,
                "text", "public class Program : MachineScript {\npublic override void Main() {\n    Console.WriteLine(\"a\");\n}\n}\n", "line", 3, "column", 14));
        assertEquals("Console.WriteLine", std.get("qualified").getAsString());
        assertEquals("Action (+1)", std.get("typeText").getAsString()); // WriteLine() と WriteLine(object? value)
        JsonObject nothing = service.handle(s, req("script_hover", "docId", "ws1/a.cs", "version", 3,
                "text", "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n", "line", 3, "column", 2));
        assertFalse(nothing.get("found").getAsBoolean());
    }

    @Test
    void catalogMatchesTheLedgerForTheSessionCapabilities() {
        EditorSession s = machine();
        JsonObject cat = service.handle(s, req("script_catalog"));
        assertEquals("script_catalog", cat.get("type").getAsString());
        assertEquals("machine", cat.get("host").getAsString());
        assertTrue(cat.get("provisional").getAsBoolean(), "PL-6 まではすべての機能・権限を仮に持つ");
        ScriptLedger.Context full = LEDGER.full(HostKind.MACHINE);
        assertEquals(LEDGER.catalog(full).size(), cat.getAsJsonArray("entries").size());
        assertTrue(names(cat).contains("Http.Get"));
        assertFalse(cat.get("version").getAsString().isEmpty());
        assertEquals(cat.get("version"), service.handle(s, req("script_catalog")).get("version"), "同じ台帳なら同じ版");

        // 権限のないマシンでは http が候補にも型の宣言にも出ない
        EditorSession limited = machine();
        limited.setCapabilities(Set.of(), EnumSet.noneOf(Permission.class));
        JsonObject lc = service.handle(limited, req("script_catalog"));
        assertFalse(lc.get("provisional").getAsBoolean());
        assertFalse(names(lc).contains("Http.Get"));
        assertNotEquals(cat.get("version"), lc.get("version"));
        open(limited, "ws1/a.cs");
        JsonObject diag = analyze(limited, "ws1/a.cs", 1, "public class Program : MachineScript {\npublic override void Main() {\n    Http.Get(\"u\");\n}\n}\n");
        assertEquals("undeclared", diag.getAsJsonArray("diagnostics").get(0).getAsJsonObject().get("code").getAsString());
    }

    @Test
    void hostTemplatesTypeCheckWithTheLedger() {
        for (HostKind h : HostKind.values()) {
            String t = ScriptEditorService.template(h);
            LunexScript.Analysis a = LunexScript.analyze(t, LEDGER.declarations(LEDGER.full(h)));
            assertEquals(List.of(), a.diagnostics(), h + ":\n" + t);
            assertEquals(t, LunexScript.format(com.nishiyu.lunex.script.lang.Source.of(t)), "ひな形は正規形");
        }
    }

    // ==========================================
    // ブロック（PL-5）
    // ==========================================

    private JsonObject analyzeBlocks(EditorSession s, String docId, long version, String text) {
        JsonObject r = req("script_analyze", "docId", docId, "version", version, "text", text, "lang", "en_us", "blocks", true);
        return service.handle(s, r);
    }

    private static JsonObject op(Object... kv) {
        JsonObject o = new JsonObject();
        for (int i = 0; i < kv.length; i += 2) {
            Object v = kv[i + 1];
            if (v instanceof Number n) o.addProperty((String) kv[i], n);
            else o.addProperty((String) kv[i], String.valueOf(v));
        }
        return o;
    }

    private JsonObject apply(EditorSession s, String docId, long version, JsonObject analyzed, String text, JsonObject op) {
        JsonObject r = req("script_apply", "docId", docId, "version", version, "text", text, "viewKey", analyzed.get("viewKey").getAsString());
        r.add("op", op);
        return service.handle(s, r);
    }

    /** {@code main} の本体の並びの ref（ブロックの JSON から探す）。 */
    /** ブロックの表示から Main の本体のリストを探す（プログラム → クラスのメンバー → Main）。 */
    private static String mainBody(JsonObject analyzed) {
        String found = mainBodyIn(analyzed.getAsJsonObject("blocks"));
        if (found == null) throw new AssertionError("no Main body");
        return found;
    }

    private static String mainBodyIn(JsonObject view) {
        boolean isMain = false;
        for (JsonElement row : view.getAsJsonArray("rows")) {
            for (JsonElement pe : row.getAsJsonArray()) {
                JsonObject p = pe.getAsJsonObject();
                String t = p.get("t").getAsString();
                if (t.equals("var") && p.get("v").getAsString().equals("Main")) isMain = true;
                if (!t.equals("body")) continue;
                if (isMain) return p.get("list").getAsString();
                for (JsonElement item : p.getAsJsonArray("items")) {
                    String inner = mainBodyIn(item.getAsJsonObject());
                    if (inner != null) return inner;
                }
            }
        }
        return null;
    }

    @Test
    void blocksAreReturnedWithTheAnalysisAndOperationsRoundTrip() {
        EditorSession s = machine();
        open(s, "ws1/a.cs");
        String text = "public class Program : MachineScript {\npublic override void Main() {\n    int x = \"a\";\n}\n}\n";
        JsonObject a = analyzeBlocks(s, "ws1/a.cs", 1, text);
        assertEquals(ScriptEditorService.viewKey(text), a.get("viewKey").getAsString());
        assertEquals("Program", a.getAsJsonObject("blocks").get("k").getAsString());
        assertTrue(a.get("blocks").toString().contains("\"k\":\"FunctionDecl\",\"c\":\"function\",\"sh\":\"hat\""), "形の分類（PI-0）");
        JsonObject d = a.getAsJsonArray("diagnostics").get(0).getAsJsonObject();
        assertTrue(d.has("node"), "診断にブロックの ID");
        // 文字だけの解析（PL-4 のまま）にはブロックを付けない
        assertFalse(analyze(s, "ws1/a.cs", 1, text).has("blocks"));
        // 構文エラーならブロックなし
        assertFalse(analyzeBlocks(s, "ws1/a.cs", 1, "public class Program : MachineScript {\npublic override void Main() {\n    int x = 1\n}\n}\n").has("blocks"));

        JsonObject res = apply(s, "ws1/a.cs", 2, a, text, op("kind", "insert", "list", mainBody(a), "index", 1, "code", "Console.WriteLine(x);"));
        assertEquals("script_applied", res.get("type").getAsString(), res.toString());
        assertEquals("public class Program : MachineScript {\n    public override void Main() {\n        int x = \"a\";\n        Console.WriteLine(x);\n    }\n}\n", res.get("text").getAsString());
        assertEquals(ScriptEditorService.viewKey(res.get("text").getAsString()), res.get("viewKey").getAsString());
        assertTrue(res.has("blocks") && res.getAsJsonArray("diagnostics").size() == 1);

        // 表示に使った文字と違う文字・古い版・構文エラーの文字
        JsonObject other = req("script_apply", "docId", "ws1/a.cs", "version", 3, "text", text + "\n", "viewKey", a.get("viewKey").getAsString());
        other.add("op", op("kind", "delete", "node", 3));
        assertEquals("stale_view", reason(service.handle(s, other)));
        assertTrue(apply(s, "ws1/a.cs", 1, a, text, op("kind", "delete", "node", 3)).get("stale").getAsBoolean());
        JsonObject broken = req("script_apply", "docId", "ws1/a.cs", "version", 4, "text", "void main() {", "viewKey", "");
        broken.add("op", op("kind", "delete", "node", 3));
        assertEquals("syntax", reason(service.handle(s, broken)));
        // 形の合わない文字は当てずに理由を返す
        JsonObject bad = apply(s, "ws1/a.cs", 5, a, text, op("kind", "insert", "list", mainBody(a), "index", 0, "code", "}"));
        assertEquals("script_apply_rejected", bad.get("type").getAsString());
        assertEquals("bad_code", reason(bad));
        // 置いた先で構文が成り立たない（ループの外の break）
        JsonObject brk = apply(s, "ws1/a.cs", 6, a, text, op("kind", "insert", "list", mainBody(a), "index", 0, "code", "break;"));
        assertEquals("syntax", reason(brk));
        assertTrue(brk.getAsJsonArray("diagnostics").size() > 0);
        JsonObject noKind = apply(s, "ws1/a.cs", 7, a, text, op("kind", "explode"));
        assertEquals("bad_request", reason(noKind));
    }

    @Test
    void refactorRequestsExtractAndRename() {
        EditorSession s = machine();
        open(s, "ws1/a.cs");
        String text = "public class Program : MachineScript {\npublic override void Main() {\n    int total = 2;\n    Console.WriteLine(total);\n    Console.WriteLine(total * 2);\n}\n}\n";
        JsonObject a = analyzeBlocks(s, "ws1/a.cs", 1, text);
        JsonObject ex = req("script_refactor", "docId", "ws1/a.cs", "version", 2, "text", text, "viewKey", a.get("viewKey").getAsString(),
                "kind", "extract", "list", mainBody(a), "from", 1, "to", 2, "name", "report");
        JsonObject r = service.handle(s, ex);
        assertEquals("script_refactored", r.get("type").getAsString(), r.toString());
        assertTrue(r.get("text").getAsString().contains("    report(total);\n"));
        assertEquals(0, r.getAsJsonArray("diagnostics").size());
        JsonObject bad = req("script_refactor", "docId", "ws1/a.cs", "version", 3, "text", text, "viewKey", a.get("viewKey").getAsString(),
                "kind", "extract", "list", mainBody(a), "from", 0, "to", 0, "name", "f");
        JsonObject rej = service.handle(s, bad);
        assertEquals("script_refactor_rejected", rej.get("type").getAsString());
        assertEquals("used_after", reason(rej));
        // 名前の変更（宣言の札の ID）
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{\"t\":\"var\",\"v\":\"total\",\"node\":(\\d+)").matcher(a.toString());
        assertTrue(m.find());
        int declId = Integer.parseInt(m.group(1));
        JsonObject rn = service.handle(s, req("script_refactor", "docId", "ws1/a.cs", "version", 4, "text", text,
                "viewKey", a.get("viewKey").getAsString(), "kind", "rename", "node", declId, "name", "sum"));
        assertEquals("script_refactored", rn.get("type").getAsString(), rn.toString());
        assertFalse(rn.get("text").getAsString().contains("total"));
        assertEquals("bad_request", reason(service.handle(s, req("script_refactor", "docId", "ws1/a.cs", "version", 5, "text", text,
                "viewKey", "", "kind", "inline"))));
    }

    @Test
    void everyPaletteItemFitsIntoTheHostTemplate() {
        Set<String> mayFailToParse = Set.of("break", "continue");
        Set<String> groupsWithoutErrors = Set.of("control", "variable", "function", "event", "console", "value", "operator");
        int inserted = 0;
        for (HostKind host : HostKind.values()) {
            EditorSession s = host == HostKind.MOB || host == HostKind.AI ? new EditorSession(EditorSession.Kind.ENTITY, "biomob_1", "") : machine();
            String ws = s.workspace();
            String docId = ws + "/p.cs";
            JsonObject opened = service.handle(s, req("script_open", "docId", docId, "host", host.id()));
            assertEquals("script_opened", opened.get("type").getAsString(), opened.toString());
            JsonObject cat = service.handle(s, req("script_catalog", "host", host.id()));
            JsonArray palette = cat.getAsJsonArray("palette");
            assertTrue(palette.size() > 20, host + " のパレット " + palette.size());
            String text = ScriptEditorService.template(host);
            JsonObject a = analyzeBlocks(s, docId, 1, text);
            String body = mainBody(a);
            java.util.regex.Matcher members = java.util.regex.Pattern.compile("\"list\":\"(\\d+:members)\"").matcher(a.toString());
            assertTrue(members.find(), host.toString());
            long version = 2;
            Set<String> labels = new java.util.HashSet<>();
            for (JsonElement e : palette) {
                JsonObject item = e.getAsJsonObject();
                String label = item.get("label").getAsString();
                assertTrue(labels.add(item.get("group").getAsString() + "/" + label), "重複 " + label);
                assertTrue(item.has("stmt") || item.has("expr"), label);
                if (!item.has("stmt")) continue;
                if (host == HostKind.AI && label.equals("return")) continue; // Node を返す main では値が要る
                String list = body;
                if (label.equals("record") || label.startsWith("property")) {
                    // 型の宣言とプロパティはクラスの中だけ。Main の中に置こうとすると理由を返して断る
                    JsonObject inMain = apply(s, docId, version++, a, text, op("kind", "insert", "list", body, "index", 0, "code", item.get("stmt").getAsString()));
                    assertEquals("bad_code", reason(inMain), label);
                    assertTrue(inMain.toString().contains(label.equals("record") ? "record_place" : "property_place"), inMain.toString());
                    list = members.group(1);
                }
                JsonObject res = apply(s, docId, version++, a, text, op("kind", "insert", "list", list, "index", 0, "code", item.get("stmt").getAsString()));
                if (mayFailToParse.contains(label)) {
                    assertEquals("syntax", reason(res), label);
                    continue;
                }
                assertEquals("script_applied", res.get("type").getAsString(), host + " " + label + ": " + res);
                inserted++;
                if (groupsWithoutErrors.contains(item.get("group").getAsString())) {
                    List<String> errors = new ArrayList<>();
                    for (JsonElement d : res.getAsJsonArray("diagnostics")) {
                        if (d.getAsJsonObject().get("severity").getAsString().equals("error")) errors.add(d.getAsJsonObject().get("message").getAsString());
                    }
                    assertEquals(List.of(), errors, host + " " + label + ":\n" + res.get("text").getAsString());
                }
            }
            // 式の項目は式の欄に置ける（構文が成り立つ）
            int lit = -1;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{\"t\":\"name\",\"v\":\"[^\"]*\",\"node\":(\\d+),\"role\":\"(lit|callee)\"").matcher(a.toString());
            if (m.find()) lit = Integer.parseInt(m.group(1));
            assertTrue(lit >= 0, host.toString());
            for (JsonElement e : palette) {
                JsonObject item = e.getAsJsonObject();
                if (!item.has("expr")) continue;
                JsonObject res = apply(s, docId, version++, a, text, op("kind", "replace", "node", lit, "code", item.get("expr").getAsString()));
                assertEquals("script_applied", res.get("type").getAsString(), host + " " + item.get("label") + ": " + res);
                inserted++;
            }
        }
        assertTrue(inserted > 200, "置いた項目の数 " + inserted);
    }

    /** 自作ブロック（PK-2）は解析の応答に付く。モブの引数には、入口の {@code mob} が入る。 */
    @Test
    void ownBlocksComeWithTheAnalysis() {
        EditorSession s = new EditorSession(EditorSession.Kind.ENTITY, "biomob_1", "");
        String docId = s.workspace() + "/t.cs";
        service.handle(s, req("script_open", "docId", docId, "host", "mob"));
        String text = "public class Program : MobScript {\n    [Block(\"{target} を {times} 回攻撃する\")]\n    async Task<bool> Hit(Mob target, int times) {\n        await Wait(times);\n"
                + "        return true;\n    }\n\n    public override async Task Main(Mob mob) {\n    }\n}\n";
        JsonObject a = analyzeBlocks(s, docId, 1, text);
        JsonArray own = a.getAsJsonArray("own");
        assertEquals(1, own.size());
        JsonObject hit = own.get(0).getAsJsonObject();
        assertEquals("Hit(mob, 0);", hit.get("stmt").getAsString());
        assertEquals("own", hit.get("group").getAsString());
        assertTrue(hit.get("task").getAsBoolean());
        assertEquals("[target] を [times] 回攻撃する", hit.getAsJsonObject("title").get("ja").getAsString());
        assertEquals(hit.getAsJsonObject("title").get("ja"), hit.getAsJsonObject("title").get("en"));
        java.util.regex.Matcher body = java.util.regex.Pattern.compile("\"list\":\"(\\d+:body)\"").matcher(a.toString());
        String list = null;
        while (body.find()) list = body.group(1);
        JsonObject op = op("kind", "insert", "list", list, "index", 0, "code", hit.get("stmt").getAsString());
        op.addProperty("task", true);
        JsonObject placed = apply(s, docId, 2, a, text, op);
        assertTrue(placed.get("text").getAsString().contains("        await Hit(mob, 0);"), placed.toString());
        assertEquals(1, placed.getAsJsonArray("own").size());
    }

    /** パレットの見出しは面に置いたときの言葉と同じで、日英がそろう（PK-1）。{@code Task} の API は、置く所に合わせて await が付く。 */
    @Test
    void paletteItemsAreNamedLikeTheirBlocks() {
        for (HostKind host : HostKind.values()) {
            EditorSession s = host == HostKind.MOB || host == HostKind.AI ? new EditorSession(EditorSession.Kind.ENTITY, "biomob_1", "") : machine();
            JsonArray palette = service.handle(s, req("script_catalog", "host", host.id())).getAsJsonArray("palette");
            Set<String> api = Set.of("control", "variable", "function", "console", "value", "operator", "list", "map");
            Set<String> titles = new java.util.HashSet<>();
            for (JsonElement e : palette) {
                JsonObject item = e.getAsJsonObject();
                String label = item.get("label").getAsString();
                if (!item.has("title")) {
                    assertTrue(api.contains(item.get("group").getAsString()) || item.get("group").getAsString().equals("Math"), host + " の API に見出しがない: " + label);
                    continue;
                }
                JsonObject t = item.getAsJsonObject("title");
                assertFalse(t.get("ja").getAsString().isBlank() || t.get("en").getAsString().isBlank(), label);
                assertTrue(titles.add(item.get("group") + t.get("ja").getAsString()), host + " の見出しが重なる: " + label + " " + t);
                assertFalse(t.toString().contains("待たずに"), t.toString());
                assertFalse(t.get("en").getAsString().matches(".*[ぁ-んァ-ヶ一-龠、。（）].*"), t.toString());
            }
            assertEquals("もし true なら … でなければ", find(palette, "if … else").getAsJsonObject("title").get("ja").getAsString());
            assertEquals("もし true なら", find(palette, "if").getAsJsonObject("title").get("ja").getAsString());
            // メソッドの中に置けないひな形も言葉で見せる（PC-6i）
            assertEquals("プロパティ Count（int）を作る", find(palette, "property").getAsJsonObject("title").get("ja").getAsString());
            assertEquals("property Total (int) is 0", find(palette, "property => …").getAsJsonObject("title").get("en").getAsString());
        }
        EditorSession s = new EditorSession(EditorSession.Kind.ENTITY, "biomob_1", "");
        JsonArray palette = service.handle(s, req("script_catalog", "host", "mob")).getAsJsonArray("palette");
        JsonObject forward = find(palette, "mob.Forward");
        assertEquals("前へ 1 マス進む", forward.getAsJsonObject("title").get("ja").getAsString());
        assertTrue(forward.get("task").getAsBoolean());
        assertFalse(find(palette, "mob.GetEnergy").has("task"));
        String docId = s.workspace() + "/t.cs";
        service.handle(s, req("script_open", "docId", docId, "host", "mob"));
        long version = 1;
        for (boolean async : new boolean[]{true, false}) {
            String text = "public class Program : MobScript {\n    " + (async ? "async Task" : "void") + " Main2(Mob mob) {\n    }\n\n    public override "
                    + "async Task Main(Mob mob) {\n    }\n}\n";
            JsonObject a = analyzeBlocks(s, docId, version++, text);
            java.util.regex.Matcher body = java.util.regex.Pattern.compile("\"list\":\"(\\d+:body)\"").matcher(a.toString());
            assertTrue(body.find() && body.find(), a.toString()); // 1 つ目はクラスの外の並び
            JsonObject op = op("kind", "insert", "list", body.group(1), "index", 0, "code", forward.get("stmt").getAsString());
            op.addProperty("task", true);
            String out = apply(s, docId, version++, a, text, op).get("text").getAsString();
            assertEquals(async, out.contains("await mob.Forward();"), out);
            assertTrue(out.contains("mob.Forward();"), out);
        }
    }

    /** ラベルの JSON: 部品は rows の位置で指し、中身を二重に送らない。 */
    @Test
    void captionsPointIntoTheRows() {
        EditorSession s = machine();
        service.handle(s, req("script_open", "docId", "ws1/a.cs", "host", "machine"));
        String text = "public class Program : MachineScript {\npublic override void Main() {\n    Http.Request(\"u\", body: \"unique\");\n}\n}\n";
        String json = analyzeBlocks(s, "ws1/a.cs", 1, text).toString();
        assertTrue(json.contains("{\"n\":\"method\",\"ty\":\"string\",\"v\":\"\\\"GET\\\"\"}"), json);
        assertTrue(json.contains("\"dt\":[{\"n\":\"headers\""), json);
        String part = "\"v\":\"\\\"unique\\\"\"";
        assertTrue(json.contains(part) && json.indexOf(part) == json.lastIndexOf(part), json);
    }

    private static JsonObject find(JsonArray items, String label) {
        for (JsonElement e : items) if (e.getAsJsonObject().get("label").getAsString().equals(label)) return e.getAsJsonObject();
        return null;
    }

    private static List<String> names(JsonObject catalog) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : catalog.getAsJsonArray("entries")) out.add(e.getAsJsonObject().get("name").getAsString());
        return out;
    }
}
