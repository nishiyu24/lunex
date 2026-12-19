package com.nishiyu.lunex.network.web;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.lua.EditorCatalog;
import com.nishiyu.lunex.lua.ServerProgramData;
import com.nishiyu.lunex.lua.VmKind;
import com.nishiyu.lunex.network.packet.c2s.AppMessageC2SPacket;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.editor.EditorSession;
import com.nishiyu.lunex.script.editor.ScriptEditorService;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.network.PacketDistributor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * ブラウザのエディタとの WebSocket（ポート 14321、ループバックだけ）。
 *
 * <p>PL-4 で変えたこと（SCRIPT_LANGUAGE.md §8.2）:
 * <ul>
 *   <li>接続元: {@code Origin} がエディタのページでない接続は 403 で拒む（{@link WebSocketFrames#isAllowedOrigin}）。
 *       以前はほかのサイトのページからも接続でき、ファイルを書けた</li>
 *   <li>接続ごとのセッション: エディタの種類（マシン・エンティティ）ごとに有効な接続は 1 つ。新しい接続が来ると古い接続に
 *       {@code session_closed}（{@code replaced}）を送って閉じる。以前は古いタブへの応答が新しいタブに届いていた。
 *       応答は要求した接続にだけ返し、書き込みは接続ごとに 1 つずつ行う</li>
 *   <li>編集対象の切り替え（{@link #setActiveVm}）で、開いている Lunex Script の文書を無効にする（ブラウザは開き直す）</li>
 *   <li>フレーム: 1 メッセージ 8 MiB まで、分割・ping に対応（{@link WebSocketFrames}）</li>
 *   <li>要求の振り分けは {@link EditorProtocol}（旧来の Lua の要求と {@code script_*}）</li>
 * </ul>
 */
public class LocalWebSocketServer {
    private static final Gson GSON = new Gson();
    private static final int PORT = 14321;
    private static final Map<String, CompletableFuture<String>> pendingRequests = new ConcurrentHashMap<>();

    // 他のパケットクラスとの互換性（フォールバック用）
    public static volatile String currentLoadedProgramName = "";

    /** エディタの種類ごとの、つないでいる VM と編集対象（接続が変わっても残る）。 */
    private static final Map<VmKind, EditorProtocol.Link> LINKS = new ConcurrentHashMap<>();
    /** 結び付けたホストの機能と権限（補完と検査に使う。PL-6c）。ないうちは仮にすべて持つ。 */
    private static final Map<VmKind, Capabilities> CAPABILITIES = new ConcurrentHashMap<>();

    /** 結び付けたホストの機能と権限。 */
    public record Capabilities(java.util.Set<String> features, java.util.Set<com.nishiyu.lunex.script.lang.decl.Permission> permissions) {
        public static final Capabilities NONE = new Capabilities(java.util.Set.of(), java.util.Set.of());
    }
    /** エディタの種類ごとの、有効な接続。 */
    private static final Map<VmKind, Connection> ACTIVE = new ConcurrentHashMap<>();

    private static volatile EditorProtocol protocol;
    private static ServerSocket serverSocket;

    /** 接続 1 つ。書き込みは 1 つずつ（応答と、ゲームのスレッドからの通知が混ざらないように）。 */
    static final class Connection {
        final Socket socket;
        final OutputStream out;
        final VmKind kind;
        final EditorSession session;

        Connection(Socket socket, OutputStream out, VmKind kind, EditorSession session) {
            this.socket = socket;
            this.out = out;
            this.kind = kind;
            this.session = session;
        }

        synchronized void sendRaw(byte[] bytes) {
            try {
                out.write(bytes);
                out.flush();
            } catch (IOException e) {
                Lunex.LOGGER.debug("Failed to send to the editor ({})", kind.id(), e);
            }
        }

        void send(JsonObject json) {
            sendRaw(WebSocketFrames.text(json.toString()));
        }

        void close(int code, String reason) {
            sendRaw(WebSocketFrames.close(code, reason));
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static EditorProtocol protocol() {
        EditorProtocol p = protocol;
        if (p == null) {
            synchronized (LocalWebSocketServer.class) {
                if (protocol == null) {
                    protocol = new EditorProtocol(new GameBackend(), new ScriptEditorService(ScriptLedger::fromRegistries, new PacketProgramStore()));
                }
                p = protocol;
            }
        }
        return p;
    }

    private static EditorProtocol.Link link(VmKind kind) {
        return LINKS.getOrDefault(kind, EditorProtocol.Link.NONE);
    }

    public static void handleProgramResponse(String name, String data) {
        CompletableFuture<String> future = pendingRequests.remove(name);
        if (future != null) future.complete(data);
    }

    /**
     * サーバーからの応答（{@code file_content}・{@code save_result}）のうち、Lunex Script の要求（要求 ID 付き）への応答を受け取る。
     * 受け取ったら true（旧来の名前で待つ経路には渡さない）。
     */
    public static boolean handleServerReply(CompoundTag payload) {
        return PacketProgramStore.complete(payload);
    }

    public static void setActiveVm(VmKind kind, String vmId, String workspaceId, String lockedFile, String defaultFile) {
        setActiveVm(kind, vmId, workspaceId, lockedFile, defaultFile, null);
    }

    /**
     * 編集の対象を結び付ける。{@code capabilities} はそのホストの機能と権限（補完と検査をそのホストで使える名前に絞る）。null なら
     * 前の値のまま（はじめは仮にすべて持つ）。
     */
    public static void setActiveVm(VmKind kind, String vmId, String workspaceId, String lockedFile, String defaultFile, Capabilities capabilities) {
        if (capabilities != null) CAPABILITIES.put(kind, capabilities);
        EditorProtocol.Link link = new EditorProtocol.Link(vmId, workspaceId != null ? workspaceId : "default",
                lockedFile != null ? lockedFile : "", defaultFile != null ? defaultFile : "");
        LINKS.put(kind, link);
        Connection c = ACTIVE.get(kind);
        if (c != null) {
            c.session.retarget(link.workspaceId(), link.lockedFile());
            applyCapabilities(kind, c.session);
            c.send(EditorProtocol.linked(kind, link));
        }
    }

    private static void applyCapabilities(VmKind kind, EditorSession session) {
        Capabilities caps = CAPABILITIES.get(kind);
        if (caps != null) session.setCapabilities(caps.features(), caps.permissions());
    }

    public static void sendVmError(VmKind kind, String vmId, String errorMessage) {
        Connection c = ACTIVE.get(kind);
        if (c != null) {
            JsonObject json = new JsonObject();
            json.addProperty("type", "vm_error");
            json.addProperty("vmId", vmId);
            json.addProperty("error", errorMessage);
            c.send(json);
        }
    }

    public static void start(boolean isEnabled) {
        if (!isEnabled) {
            Lunex.LOGGER.info("Local WebSocket server is disabled.");
            return;
        }
        try {
            start(PORT);
        } catch (IOException e) {
            Lunex.LOGGER.error("WebSocket Server error", e);
        }
    }

    /** ループバックの {@code port}（0 なら空いている番号）で待ち受け、実際の番号を返す（試験はこちらを使う）。 */
    static int start(int port) throws IOException {
        ServerSocket socket = new ServerSocket(port, 50, InetAddress.getLoopbackAddress());
        serverSocket = socket;
        Lunex.LOGGER.info("MineFlow WebSocket Server started on port " + socket.getLocalPort());
        Thread serverThread = new Thread(() -> {
            try {
                while (!socket.isClosed()) {
                    Socket clientSocket = socket.accept();
                    handleClient(clientSocket);
                }
            } catch (IOException e) {
                if (!socket.isClosed()) Lunex.LOGGER.error("WebSocket Server error", e);
            }
        });
        serverThread.setName("MineFlow-WSServer");
        serverThread.setDaemon(true);
        serverThread.start();
        return socket.getLocalPort();
    }

    public static void stop() {
        try {
            if (serverSocket != null && !serverSocket.isClosed()) serverSocket.close();
        } catch (IOException e) {
            Lunex.LOGGER.error("Failed to stop WebSocket server", e);
        }
        for (Connection c : ACTIVE.values()) {
            c.session.close("disconnected");
            c.close(1001, "server stopping");
        }
        ACTIVE.clear();
    }

    private static void handleClient(Socket socket) {
        Thread t = new Thread(() -> {
            Connection conn = null;
            try {
                InputStream in = socket.getInputStream();
                OutputStream out = socket.getOutputStream();
                WebSocketFrames.Handshake hs = WebSocketFrames.readHandshake(in);
                if (hs == null) return;
                String key = hs.header("sec-websocket-key");
                if (key == null) return;
                if (!WebSocketFrames.isAllowedOrigin(hs.header("origin"))) {
                    Lunex.LOGGER.warn("Rejected an editor connection from origin {}", hs.header("origin"));
                    out.write(WebSocketFrames.forbidden("origin not allowed"));
                    out.flush();
                    return;
                }
                VmKind kind = hs.path().contains("entity") ? VmKind.ENTITY : VmKind.MACHINE;
                EditorProtocol.Link link = link(kind);
                EditorSession session = new EditorSession(EditorProtocol.sessionKind(kind), link.workspaceId(), link.lockedFile());
                applyCapabilities(kind, session);
                conn = new Connection(socket, out, kind, session);
                conn.sendRaw(WebSocketFrames.switchingProtocols(key));

                Connection old = ACTIVE.put(kind, conn);
                if (old != null) {
                    old.session.close("replaced");
                    JsonObject bye = new JsonObject();
                    bye.addProperty("type", "session_closed");
                    bye.addProperty("reason", "replaced");
                    old.send(bye);
                    old.close(1000, "replaced by a newer editor");
                }
                Lunex.LOGGER.info("MineFlow Editor connected via WebSocket! Type: " + kind.id());
                conn.send(EditorProtocol.linked(kind, link));

                final Connection c = conn;
                while (true) {
                    String payload = WebSocketFrames.readMessage(in, WebSocketFrames.MAX_MESSAGE,
                            ping -> c.sendRaw(WebSocketFrames.frame(WebSocketFrames.OP_PONG, ping)));
                    if (payload == null) break;
                    if (c.session.isClosed()) break;
                    process(c, payload);
                }
            } catch (WebSocketFrames.FrameException e) {
                Lunex.LOGGER.warn("Closing the editor connection: {}", e.getMessage());
                if (conn != null) conn.close(e.closeCode, e.getMessage());
            } catch (IOException e) {
                Lunex.LOGGER.debug("Editor connection ended", e);
            } catch (Exception e) {
                Lunex.LOGGER.error("Error in WebSocket connection", e);
            } finally {
                // 閉じるフレームを送ってからソケットを閉じる（try-with-resources だと catch の前に閉じてしまう）
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
                if (conn != null) {
                    ACTIVE.remove(conn.kind, conn);
                    if (!conn.session.isClosed()) conn.session.close("disconnected");
                    Lunex.LOGGER.info("Editor disconnected: " + conn.kind.id());
                }
            }
        });
        t.setName("MineFlow-WSClient");
        t.setDaemon(true);
        t.start();
    }

    private static void process(Connection c, String payload) {
        JsonObject req;
        try {
            req = GSON.fromJson(payload, JsonObject.class);
        } catch (JsonParseException e) {
            req = null;
        }
        if (req == null) {
            JsonObject err = new JsonObject();
            err.addProperty("type", "error");
            err.addProperty("reason", "bad_json");
            c.send(err);
            return;
        }
        try {
            c.send(protocol().handle(c.session, c.kind, link(c.kind), req));
        } catch (Exception e) {
            Lunex.LOGGER.error("Error processing message for " + c.kind.id(), e);
        }
    }

    /** ゲーム側の処理（旧来の Lua 編集の要求）。 */
    private static final class GameBackend implements EditorProtocol.Backend {
        @Override
        public JsonObject apiData(VmKind kind) {
            JsonObject res = new JsonObject();
            // 補完・ツリーエディタのノードはセッションの VM 種別に応じて台帳から生成する
            EditorCatalog.toJson(kind).entrySet().forEach(e -> res.add(e.getKey(), e.getValue()));
            String mcLang = "en_us";
            try {
                mcLang = net.minecraft.client.Minecraft.getInstance().options.languageCode;
            } catch (Throwable ignored) {
            }
            res.addProperty("mcLang", mcLang);
            JsonObject registries = new JsonObject();
            JsonArray entities = new JsonArray();
            net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.keySet().forEach(rl -> entities.add(rl.toString()));
            registries.add("entities", entities);
            JsonArray blocks = new JsonArray();
            net.minecraft.core.registries.BuiltInRegistries.BLOCK.keySet().forEach(rl -> blocks.add(rl.toString()));
            registries.add("blocks", blocks);
            JsonArray items = new JsonArray();
            net.minecraft.core.registries.BuiltInRegistries.ITEM.keySet().forEach(rl -> items.add(rl.toString()));
            registries.add("items", items);
            res.add("registries", registries);
            return res;
        }

        @Override
        public JsonObject workspaces() {
            JsonObject workspacesJson = new JsonObject();
            for (String ws : ServerProgramData.getAvailableWorkspaces()) {
                ServerProgramData.load(ws);
                JsonArray filesArray = new JsonArray();
                for (String file : ServerProgramData.getPrograms(ws).keySet()) filesArray.add(file);
                workspacesJson.add(ws, filesArray);
            }
            return workspacesJson;
        }

        @Override
        public String load(String fullName) {
            String progName = fullName.contains("/") ? fullName.substring(fullName.indexOf("/") + 1) : fullName;
            currentLoadedProgramName = progName;
            CompletableFuture<String> future = new CompletableFuture<>();
            pendingRequests.put(progName, future);
            CompoundTag tag = new CompoundTag();
            tag.putString("programName", fullName);
            PacketDistributor.sendToServer(new AppMessageC2SPacket("global", "editor_request_program", tag));
            try {
                return future.get(3, TimeUnit.SECONDS);
            } catch (Exception e) {
                pendingRequests.remove(progName);
                return "";
            }
        }

        @Override
        public void save(String fullName, String code) {
            String progName = fullName.contains("/") ? fullName.substring(fullName.indexOf("/") + 1) : fullName;
            currentLoadedProgramName = progName;
            CompoundTag tag = new CompoundTag();
            tag.putString("programName", fullName);
            tag.putString("code", code);
            PacketDistributor.sendToServer(new AppMessageC2SPacket("global", "sync_program", tag));
        }

        @Override
        public void delete(String fullName) {
            CompoundTag tag = new CompoundTag();
            tag.putString("programName", fullName);
            PacketDistributor.sendToServer(new AppMessageC2SPacket("global", "delete_program", tag));
        }
    }
}
