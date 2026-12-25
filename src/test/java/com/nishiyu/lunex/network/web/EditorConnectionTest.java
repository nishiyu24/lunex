package com.nishiyu.lunex.network.web;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.network.web.VmKind;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.editor.EditorSession;
import com.nishiyu.lunex.script.editor.ScriptEditorService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/**
 * エディタとの接続（PL-4。DESIGN_PLAN.md B §8.2）。
 * <ul>
 *   <li>フレーム: マスク必須、分割と ping、16/64 ビットの長さ、大きすぎるメッセージと制御フレームの拒否</li>
 *   <li>名前: ワークスペースの外を指す名前を拒み、{@code .lx} を保つ</li>
 *   <li>ファイルの編集の要求（get_files・load_file・save_file・delete_file。回帰）: 応答の形が変わらず、外を指す名前だけを拒む</li>
 *   <li>実際のソケット: 接続元の検査、新しい接続による置き換え、応答が要求した接続にだけ届くこと、ping、大きすぎるメッセージ</li>
 * </ul>
 */
class EditorConnectionTest {

    private static final byte[] MASK = {0x11, 0x22, 0x33, 0x44};

    // ==========================================
    // フレーム
    // ==========================================

    @Test
    void framesOfAllLengthEncodingsRoundTrip() throws IOException {
        for (int n : new int[]{0, 1, 125, 126, 65535, 65536, 200_000}) {
            byte[] payload = new byte[n];
            for (int i = 0; i < n; i++) payload[i] = (byte) ('a' + i % 26);
            byte[] wire = WebSocketFrames.clientFrame(true, WebSocketFrames.OP_TEXT, payload, MASK);
            String msg = WebSocketFrames.readMessage(new ByteArrayInputStream(wire), WebSocketFrames.MAX_MESSAGE, p -> fail("ping"));
            assertEquals(new String(payload, StandardCharsets.UTF_8), msg, "長さ " + n);
            // サーバーのフレーム（マスクなし）の長さの欄も同じ形
            byte[] server = WebSocketFrames.text(msg);
            assertEquals(n + (n <= 125 ? 2 : n <= 65535 ? 4 : 10), server.length);
        }
    }

    @Test
    void fragmentsAreJoinedAndPingsAnsweredInBetween() throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        wire.write(WebSocketFrames.clientFrame(false, WebSocketFrames.OP_TEXT, "日本".getBytes(StandardCharsets.UTF_8), MASK));
        wire.write(WebSocketFrames.clientFrame(true, WebSocketFrames.OP_PING, "p1".getBytes(StandardCharsets.UTF_8), MASK));
        wire.write(WebSocketFrames.clientFrame(true, WebSocketFrames.OP_PONG, new byte[0], MASK));
        wire.write(WebSocketFrames.clientFrame(true, WebSocketFrames.OP_CONTINUATION, "語😀".getBytes(StandardCharsets.UTF_8), MASK));
        wire.write(WebSocketFrames.clientFrame(true, WebSocketFrames.OP_CLOSE, new byte[]{3, (byte) 0xE8}, MASK));
        InputStream in = new ByteArrayInputStream(wire.toByteArray());
        List<String> pings = new ArrayList<>();
        assertEquals("日本語😀", WebSocketFrames.readMessage(in, 1024, p -> pings.add(new String(p, StandardCharsets.UTF_8))));
        assertEquals(List.of("p1"), pings);
        assertNull(WebSocketFrames.readMessage(in, 1024, p -> fail()), "閉じる要求");
        assertNull(WebSocketFrames.readMessage(new ByteArrayInputStream(new byte[0]), 1024, p -> fail()), "EOF");
    }

    @Test
    void malformedOrOversizedFramesAreRejected() {
        assertClose(1002, WebSocketFrames.frame(WebSocketFrames.OP_TEXT, "x".getBytes(StandardCharsets.UTF_8)), 1024, "マスクのないフレーム");
        assertClose(1009, WebSocketFrames.clientFrame(true, WebSocketFrames.OP_TEXT, new byte[2000], MASK), 1024, "大きすぎる");
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        joined.writeBytes(WebSocketFrames.clientFrame(false, WebSocketFrames.OP_TEXT, new byte[800], MASK));
        joined.writeBytes(WebSocketFrames.clientFrame(true, WebSocketFrames.OP_CONTINUATION, new byte[800], MASK));
        assertClose(1009, joined.toByteArray(), 1024, "分割して合計が大きすぎる");
        assertClose(1002, WebSocketFrames.clientFrame(true, WebSocketFrames.OP_CONTINUATION, new byte[1], MASK), 1024, "始まりのない継続");
        assertClose(1002, WebSocketFrames.clientFrame(false, WebSocketFrames.OP_PING, new byte[1], MASK), 1024, "分割した制御フレーム");
        assertClose(1003, WebSocketFrames.clientFrame(true, WebSocketFrames.OP_BINARY, new byte[1], MASK), 1024, "バイナリ");
        // 64 ビットの長さの最上位を立てる（負の長さ）
        byte[] lengthField = new byte[]{(byte) (0x80 | WebSocketFrames.OP_TEXT), (byte) (0x80 | 127), (byte) 0x80, 0, 0, 0, 0, 0, 0, 1};
        assertClose(1009, lengthField, 1024, "負の長さ");
        // 途中で切れたフレーム
        byte[] full = WebSocketFrames.clientFrame(true, WebSocketFrames.OP_TEXT, new byte[300], MASK);
        byte[] cut = java.util.Arrays.copyOf(full, 100);
        assertThrows(EOFException.class, () -> WebSocketFrames.readMessage(new ByteArrayInputStream(cut), 1024, p -> {
        }));
    }

    private static void assertClose(int code, byte[] wire, int max, String what) {
        WebSocketFrames.FrameException e = assertThrows(WebSocketFrames.FrameException.class,
                () -> WebSocketFrames.readMessage(new ByteArrayInputStream(wire), max, p -> {
                }), what);
        assertEquals(code, e.closeCode, what);
    }

    @Test
    void handshakeLimitsAndOrigins() throws IOException {
        String req = "GET /machine HTTP/1.1\r\nHost: localhost:14321\r\nOrigin: http://localhost:14320\r\n"
                + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n";
        WebSocketFrames.Handshake hs = WebSocketFrames.readHandshake(new ByteArrayInputStream(req.getBytes(StandardCharsets.ISO_8859_1)));
        assertEquals("/machine", hs.path());
        assertEquals("http://localhost:14320", hs.header("ORIGIN"));
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", WebSocketFrames.acceptKey(hs.header("sec-websocket-key")), "RFC 6455 の例");
        assertTrue(WebSocketFrames.isAllowedOrigin("http://localhost:14320"));
        assertTrue(WebSocketFrames.isAllowedOrigin("http://127.0.0.1:14320"));
        assertTrue(WebSocketFrames.isAllowedOrigin(null), "ブラウザ以外の道具");
        for (String bad : List.of("http://evil.example", "http://localhost:8080", "https://localhost:14320", "null", "http://localhost:14320.evil.example")) {
            assertFalse(WebSocketFrames.isAllowedOrigin(bad), bad);
        }
        String big = "GET / HTTP/1.1\r\nX: " + "a".repeat(WebSocketFrames.MAX_HEADER) + "\r\n\r\n";
        assertThrows(WebSocketFrames.FrameException.class,
                () -> WebSocketFrames.readHandshake(new ByteArrayInputStream(big.getBytes(StandardCharsets.ISO_8859_1))));
    }

    // ==========================================
    // 名前
    // ==========================================

    @Test
    void programNamesStayInsideTheWorkspace() {
        for (String ok : List.of("boot.txt", "a/b/c.cs", "日本語.cs", "folder/", "x y.txt")) assertTrue(ProgramFiles.isValidProgram(ok), ok);
        for (String bad : List.of("", "/abs.txt", "../x.txt", "a/../../x.txt", "a//b.txt", "./x.txt", ".hidden", "a/.git/x",
                "a\\b.txt", "C:x.txt", "x.txt.", "x ", "a\u0000b", "a/..", "/")) {
            assertFalse(ProgramFiles.isValidProgram(bad), bad);
        }
        for (String ok : List.of("default", "biomob_1a2b3c4d", "0f8e6a5c-1111-2222-3333-444455556666")) assertTrue(ProgramFiles.isValidWorkspace(ok), ok);
        for (String bad : List.of("", "..", ".x", "a/b", "a\\b", "a b", "C:")) assertFalse(ProgramFiles.isValidWorkspace(bad), bad);
        assertEquals("a.cs", ProgramFiles.withKnownExtension("a.cs"), ".cs を保つ");
        assertEquals("a.CS", ProgramFiles.withKnownExtension("a.CS"));
        assertEquals("a.lx.cs", ProgramFiles.withKnownExtension("a.lx"), "PC-1 より前の .lx は知らない拡張子");
        assertEquals("boot.cs", ProgramFiles.withKnownExtension("boot"), "拡張子のない名前には .cs を足す");
        assertEquals("page.html", ProgramFiles.withKnownExtension("page.html"));
        assertEquals("old.bin.cs", ProgramFiles.withKnownExtension("old.bin"), "知らない拡張子には .cs を足す");
        assertEquals("dir/", ProgramFiles.withKnownExtension("dir/"));
        assertArrayEquals(new String[]{"ws", "a/b.cs"}, ProgramFiles.split("ws/a/b.cs"));
        assertNull(ProgramFiles.split("ws/../b.cs"));
        assertNull(ProgramFiles.split("../ws/b.cs"));
        assertEquals(ProgramFiles.revision(""), ProgramFiles.revision(null), "ないファイルは空の内容と同じ版");
        assertNotEquals(ProgramFiles.revision("a"), ProgramFiles.revision("a\n"));
    }

    // ==========================================
    // ファイルの編集の要求（旧来の形。回帰）
    // ==========================================

    /** ゲームの代わり。呼ばれた操作を記録する。 */
    static final class FakeBackend implements EditorProtocol.Backend {
        final List<String> calls = new ArrayList<>();

        @Override
        public JsonObject apiData(VmKind kind) {
            JsonObject o = new JsonObject();
            o.addProperty("mcLang", "ja_jp");
            o.addProperty("kind", kind.id());
            return o;
        }

        @Override
        public java.util.Map<String, List<String>> workspaces() {
            return java.util.Map.of("ws1", List.of("page.html"));
        }

        @Override
        public String load(String fullName) {
            calls.add("load " + fullName);
            return fullName.endsWith("legacy.txt") ? null : "<p>hi</p>";
        }

        @Override
        public void save(String fullName, String code) {
            calls.add("save " + fullName + " " + code);
        }

        @Override
        public void delete(String fullName) {
            calls.add("delete " + fullName);
        }
    }

    private static JsonObject json(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    @Test
    void fileRequestsKeepTheirShape() {
        FakeBackend backend = new FakeBackend();
        EditorProtocol p = new EditorProtocol(backend, new ScriptEditorService(ScriptLedger::fromRegistries, null));
        EditorSession s = new EditorSession(EditorSession.Kind.COMPUTER, "ws1", "");
        EditorProtocol.Link link = new EditorProtocol.Link("vm_ws1", "ws1", "", "page.html");

        JsonObject api = p.handle(s, VmKind.COMPUTER, link, json("{\"action\":\"get_api_data\",\"msgId\":1}"));
        assertEquals("api_data", api.get("type").getAsString());
        assertEquals(1, api.get("msgId").getAsInt());
        assertEquals("ja_jp", api.get("mcLang").getAsString());

        JsonObject files = p.handle(s, VmKind.COMPUTER, link, json("{\"action\":\"get_files\",\"msgId\":2}"));
        assertEquals("file_list", files.get("type").getAsString());
        assertEquals("page.html", files.getAsJsonObject("workspaces").getAsJsonArray("ws1").get(0).getAsString());

        JsonObject load = p.handle(s, VmKind.COMPUTER, link, json("{\"action\":\"load_file\",\"msgId\":3,\"programName\":\"ws1/page.html\"}"));
        assertEquals("file_data", load.get("type").getAsString());
        assertEquals("ws1/page.html", load.get("programName").getAsString());
        assertEquals("<p>hi</p>", load.get("content").getAsString());
        assertFalse(load.has("error"));
        JsonObject failed = p.handle(s, VmKind.COMPUTER, link, json("{\"action\":\"load_file\",\"msgId\":3,\"programName\":\"ws1/legacy.txt\"}"));
        assertEquals("load_failed", failed.get("error").getAsString());
        assertFalse(failed.has("content"), "空の内容として開かせない（S-1）");
        backend.calls.removeLast();

        JsonObject save = p.handle(s, VmKind.COMPUTER, link, json("{\"action\":\"save_file\",\"msgId\":4,\"programName\":\"ws1/page.html\",\"content\":\"x = 1\"}"));
        assertEquals("saved", save.get("type").getAsString());
        JsonObject del = p.handle(s, VmKind.COMPUTER, link, json("{\"action\":\"delete_file\",\"msgId\":5,\"programName\":\"ws1/old.txt\"}"));
        assertEquals("deleted", del.get("type").getAsString());

        JsonObject info = p.handle(s, VmKind.ENTITY, link, json("{\"action\":\"get_link_info\",\"msgId\":6}"));
        assertEquals("linked_vm", info.get("type").getAsString());
        assertEquals("vm_ws1", info.get("vmId").getAsString());
        assertEquals("page.html", info.get("defaultFile").getAsString());
        assertTrue(info.get("isEntity").getAsBoolean());
        assertEquals(List.of("load ws1/page.html", "save ws1/page.html x = 1", "delete ws1/old.txt"), backend.calls);
    }

    @Test
    void fileRequestsRejectNamesOutsideTheWorkspace() {
        FakeBackend backend = new FakeBackend();
        EditorProtocol p = new EditorProtocol(backend, new ScriptEditorService(ScriptLedger::fromRegistries, null));
        EditorSession s = new EditorSession(EditorSession.Kind.COMPUTER, "ws1", "");
        for (String bad : List.of("ws1/../../mods/evil.jar", "../x/a.txt", "ws1/a\\\\..\\\\b.txt", "ws1/.hidden")) {
            JsonObject save = p.handle(s, VmKind.COMPUTER, EditorProtocol.Link.NONE,
                    json("{\"action\":\"save_file\",\"programName\":\"" + bad + "\",\"content\":\"x\"}"));
            assertEquals("save_rejected", save.get("type").getAsString(), bad);
            assertEquals("bad_name", save.get("reason").getAsString());
            JsonObject del = p.handle(s, VmKind.COMPUTER, EditorProtocol.Link.NONE, json("{\"action\":\"delete_file\",\"programName\":\"" + bad + "\"}"));
            assertEquals("delete_rejected", del.get("type").getAsString(), bad);
            JsonObject load = p.handle(s, VmKind.COMPUTER, EditorProtocol.Link.NONE, json("{\"action\":\"load_file\",\"programName\":\"" + bad + "\"}"));
            assertEquals("bad_name", load.get("error").getAsString(), bad);
            assertFalse(load.has("content"));
        }
        assertEquals(List.of(), backend.calls, "ゲームへは送らない");
        JsonObject unknown = p.handle(s, VmKind.COMPUTER, EditorProtocol.Link.NONE, json("{\"action\":\"nope\",\"msgId\":9}"));
        assertEquals("error", unknown.get("type").getAsString());
        assertEquals(9, unknown.get("msgId").getAsInt(), "知らない要求にも応答する（ブラウザが待ち続けない）");
    }

    // ==========================================
    // 実際のソケット
    // ==========================================

    private static int port;

    @BeforeAll
    static void startServer() throws IOException {
        port = LocalWebSocketServer.start(0);
    }

    @AfterAll
    static void stopServer() {
        LocalWebSocketServer.stop();
    }

    /** 試験用のクライアント（マスク付きのフレームを送る）。 */
    static final class Client implements AutoCloseable {
        final Socket socket;
        final InputStream in;
        final OutputStream out;
        final String status;

        Client(String path, String origin) throws IOException {
            socket = new Socket(InetAddress.getLoopbackAddress(), port);
            socket.setSoTimeout(5000);
            in = socket.getInputStream();
            out = socket.getOutputStream();
            String req = "GET " + path + " HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + (origin == null ? "" : "Origin: " + origin + "\r\n") + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                int b = in.read();
                if (b == -1) break;
                head.append((char) b);
            }
            status = head.toString().split("\r\n")[0];
        }

        void send(String text) throws IOException {
            out.write(WebSocketFrames.clientFrame(true, WebSocketFrames.OP_TEXT, text.getBytes(StandardCharsets.UTF_8), MASK));
            out.flush();
        }

        void sendRaw(byte[] frame) throws IOException {
            out.write(frame);
            out.flush();
        }

        /** サーバーのフレーム（マスクなし）を 1 つ読む。 */
        int[] lastClose;

        String read() throws IOException {
            while (true) {
                int b0 = in.read();
                if (b0 == -1) return null;
                int b1 = in.read();
                long len = b1 & 0x7F;
                if (len == 126) len = (in.read() << 8) | in.read();
                else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | in.read();
                }
                byte[] p = in.readNBytes((int) len);
                int op = b0 & 0x0F;
                if (op == WebSocketFrames.OP_CLOSE) {
                    lastClose = new int[]{p.length >= 2 ? ((p[0] & 0xFF) << 8) | (p[1] & 0xFF) : 0};
                    return null;
                }
                if (op == WebSocketFrames.OP_PONG) return "PONG:" + new String(p, StandardCharsets.UTF_8);
                return new String(p, StandardCharsets.UTF_8);
            }
        }

        JsonObject readJson() throws IOException {
            String s = read();
            assertNotNull(s, "接続が閉じた");
            return JsonParser.parseString(s).getAsJsonObject();
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    @Test
    void foreignOriginsAreRefused() throws IOException {
        try (Client c = new Client("/machine", "http://evil.example")) {
            assertTrue(c.status.contains("403"), c.status);
            assertEquals("origin not allowed", new String(c.in.readAllBytes(), StandardCharsets.UTF_8), "本文を返して閉じる");
        }
        try (Client ok = new Client("/machine", "http://localhost:14320")) {
            assertTrue(ok.status.contains("101"), ok.status);
            assertEquals("linked_vm", ok.readJson().get("type").getAsString());
        }
    }

    @Test
    void aNewerEditorReplacesTheOlderOneAndRepliesGoToTheRequester() throws Exception {
        try (Client first = new Client("/entity", "http://localhost:14320")) {
            assertEquals("linked_vm", first.readJson().get("type").getAsString());
            first.send("{\"action\":\"script_catalog\",\"msgId\":1}");
            JsonObject cat = first.readJson();
            assertEquals("script_catalog", cat.get("type").getAsString());
            assertEquals("mob", cat.get("host").getAsString(), "エンティティのページ");
            assertEquals(1, cat.get("msgId").getAsInt());
            try (Client second = new Client("/entity", null)) {
                assertEquals("linked_vm", second.readJson().get("type").getAsString());
                JsonObject bye = first.readJson();
                assertEquals("session_closed", bye.get("type").getAsString());
                assertEquals("replaced", bye.get("reason").getAsString());
                assertNull(first.read(), "古い接続は閉じる");
                assertEquals(1000, first.lastClose[0]);
                // 新しい接続の要求の応答は新しい接続にだけ届く
                second.send("{\"action\":\"script_catalog\",\"msgId\":7,\"host\":\"ai\"}");
                JsonObject mine = second.readJson();
                assertEquals(7, mine.get("msgId").getAsInt());
                assertEquals("ai", mine.get("host").getAsString());
                // 開いていない文書は拒む
                second.send("{\"action\":\"script_analyze\",\"msgId\":8,\"docId\":\"default/a.cs\",\"version\":1,\"text\":\"\"}");
                assertEquals("unknown_document", second.readJson().get("reason").getAsString());
                // ping には同じ中身の pong
                second.sendRaw(WebSocketFrames.clientFrame(true, WebSocketFrames.OP_PING, "hb".getBytes(StandardCharsets.UTF_8), MASK));
                assertEquals("PONG:hb", second.read());
                // 編集対象の切り替えは通知され、開き直しを求める
                LocalWebSocketServer.setActiveVm(VmKind.ENTITY, "biomob_7", "biomob_7", "", "main.cs");
                JsonObject linked = second.readJson();
                assertEquals("biomob_7", linked.get("workspaceId").getAsString());
                // 壊れた JSON にも応答する
                second.send("{not json");
                assertEquals("bad_json", second.readJson().get("reason").getAsString());
            }
        }
    }

    @Test
    void oversizedMessagesCloseTheConnection() throws IOException {
        try (Client c = new Client("/machine", "http://127.0.0.1:14320")) {
            c.readJson();
            byte[] header = {(byte) (0x80 | WebSocketFrames.OP_TEXT), (byte) (0x80 | 127), 0, 0, 0, 0, 0x7F, 0, 0, 0};
            c.sendRaw(header);
            assertNull(c.read());
            assertEquals(1009, c.lastClose[0]);
        }
    }

    @Test
    void unansweredLoadsBecomeLoadFailedInsteadOfHanging() {
        // ゲームにつないでいない試験では保存先が応答しない（期限で失敗にする）
        ScriptEditorService svc = new ScriptEditorService(ScriptLedger::fromRegistries, new ScriptEditorService.ProgramStore() {
            @Override
            public CompletableFuture<ScriptEditorService.Loaded> load(String workspace, String path) {
                return new CompletableFuture<>();
            }

            @Override
            public CompletableFuture<ScriptEditorService.Saved> save(String w, String p, String t, String b) {
                return new CompletableFuture<>();
            }

            @Override
            public CompletableFuture<java.util.List<com.nishiyu.lunex.script.lang.Source>> sources(String w) {
                return new CompletableFuture<>();
            }

            @Override
            public CompletableFuture<ScriptEditorService.Saved> saveAll(String w, java.util.List<ScriptEditorService.FileChange> c) {
                return new CompletableFuture<>();
            }

            @Override
            public CompletableFuture<java.util.List<com.nishiyu.lunex.common.util.WorkspaceFiles.Entry>> files(String w) {
                return new CompletableFuture<>();
            }

            @Override
            public CompletableFuture<ScriptEditorService.Saved> delete(String w, String p) {
                return new CompletableFuture<>();
            }
        }, 100);
        EditorSession s = new EditorSession(EditorSession.Kind.COMPUTER, "ws1", "");
        JsonObject r = svc.handle(s, json("{\"action\":\"script_open\",\"docId\":\"ws1/a.cs\"}"));
        assertEquals("load_failed", r.get("reason").getAsString());
        assertEquals(java.util.Set.of(), s.openDocuments());
    }
}
