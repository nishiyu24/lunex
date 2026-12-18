package com.nishiyu.lunex.network.web;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * エディタの WebSocket（RFC 6455）の読み書き（PL-4）。JDK だけで動き、ソケットなしで試験できる。
 *
 * <ul>
 *   <li>ハンドシェイク: ヘッダーは 16 KiB まで。{@code Origin} はエディタのページ（{@code http://localhost:14320} など）か、
 *       ない（ブラウザ以外の道具）ときだけ受ける。ほかのサイトのページから開かれた接続は 403 で拒む</li>
 *   <li>フレーム: クライアントからのフレームはマスク必須。分割（継続フレーム）をつなぎ、ping に pong を返す。
 *       1 メッセージは {@link #MAX_MESSAGE} バイトまで。超えたら 1009 で閉じる</li>
 * </ul>
 */
public final class WebSocketFrames {

    public static final int OP_CONTINUATION = 0x0;
    public static final int OP_TEXT = 0x1;
    public static final int OP_BINARY = 0x2;
    public static final int OP_CLOSE = 0x8;
    public static final int OP_PING = 0x9;
    public static final int OP_PONG = 0xA;

    /** 1 メッセージの上限（Lunex Script の上限 512K 文字が UTF-8・JSON でも収まる大きさ）。 */
    public static final int MAX_MESSAGE = 8 * 1024 * 1024;
    public static final int MAX_HEADER = 16 * 1024;
    /** エディタのページ（{@code LocalWebServer} のポート）。 */
    public static final Set<String> ALLOWED_ORIGINS = Set.of(
            "http://localhost:14320", "http://127.0.0.1:14320", "http://[::1]:14320");

    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    private WebSocketFrames() {
    }

    /** 読み取りの誤り。{@code closeCode} は閉じるときに返す番号（1002: 規約違反、1009: 大きすぎる）。 */
    public static final class FrameException extends IOException {
        public final int closeCode;

        public FrameException(int closeCode, String message) {
            super(message);
            this.closeCode = closeCode;
        }
    }

    // ==========================================
    // ハンドシェイク
    // ==========================================

    /** 要求行とヘッダー（名前は小文字）。 */
    public record Handshake(String method, String path, Map<String, String> headers) {
        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }

    /** ヘッダーを {@code \r\n\r\n} まで読む。EOF なら null。大きすぎれば {@link FrameException}。 */
    public static Handshake readHandshake(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int last4 = 0;
        while (true) {
            int b = in.read();
            if (b == -1) return null;
            buf.write(b);
            if (buf.size() > MAX_HEADER) throw new FrameException(1009, "header too large");
            last4 = (last4 << 8) | b;
            if (last4 == 0x0D0A0D0A) break;
        }
        String[] lines = buf.toString(StandardCharsets.ISO_8859_1).split("\r\n");
        String[] first = lines.length > 0 ? lines[0].split(" ") : new String[0];
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) continue;
            headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT), lines[i].substring(colon + 1).trim());
        }
        return new Handshake(first.length > 0 ? first[0] : "", first.length > 1 ? first[1] : "", headers);
    }

    /** 接続元を受けるか。{@code Origin} がない（ブラウザ以外）か、エディタのページのとき。{@code null}（file: など）は拒む。 */
    public static boolean isAllowedOrigin(String origin) {
        return origin == null || ALLOWED_ORIGINS.contains(origin.toLowerCase(Locale.ROOT));
    }

    public static String acceptKey(String key) {
        try {
            byte[] sha = MessageDigest.getInstance("SHA-1").digest((key + GUID).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sha);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] switchingProtocols(String key) {
        return ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "
                + acceptKey(key) + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] forbidden(String reason) {
        byte[] body = reason.getBytes(StandardCharsets.UTF_8);
        return ("HTTP/1.1 403 Forbidden\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n" + reason).getBytes(StandardCharsets.UTF_8);
    }

    // ==========================================
    // フレーム
    // ==========================================

    public record Frame(boolean fin, int opcode, byte[] payload) {
    }

    /** フレームを 1 つ読む。EOF なら null。 */
    public static Frame readFrame(InputStream in, int maxPayload) throws IOException {
        int b0 = in.read();
        if (b0 == -1) return null;
        int b1 = readByte(in);
        if ((b0 & 0x70) != 0) throw new FrameException(1002, "reserved bits");
        boolean fin = (b0 & 0x80) != 0;
        int opcode = b0 & 0x0F;
        boolean masked = (b1 & 0x80) != 0;
        long len = b1 & 0x7F;
        if (len == 126) {
            len = ((long) readByte(in) << 8) | readByte(in);
        } else if (len == 127) {
            len = 0;
            for (int i = 0; i < 8; i++) len = (len << 8) | readByte(in);
            if (len < 0) throw new FrameException(1009, "length");
        }
        if (!masked) throw new FrameException(1002, "client frames must be masked");
        boolean control = opcode >= 0x8;
        if (control && (len > 125 || !fin)) throw new FrameException(1002, "bad control frame");
        if (len > maxPayload) throw new FrameException(1009, "frame too large: " + len);
        byte[] mask = new byte[4];
        readFully(in, mask);
        byte[] payload = new byte[(int) len];
        readFully(in, payload);
        for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
        return new Frame(fin, opcode, payload);
    }

    /** 制御フレーム（ping・pong）を受けたときの処理。 */
    @FunctionalInterface
    public interface ControlHandler {
        void onPing(byte[] payload) throws IOException;
    }

    /**
     * 文字のメッセージを 1 つ読む（分割をつなぐ。ping には {@code onPing}、pong は無視）。閉じる要求か EOF なら null。
     */
    public static String readMessage(InputStream in, int maxMessage, ControlHandler onPing) throws IOException {
        ByteArrayOutputStream message = null;
        int messageOp = -1;
        while (true) {
            Frame f = readFrame(in, maxMessage);
            if (f == null || f.opcode() == OP_CLOSE) return null;
            switch (f.opcode()) {
                case OP_PING -> onPing.onPing(f.payload());
                case OP_PONG -> {
                }
                case OP_TEXT, OP_BINARY -> {
                    if (message != null) throw new FrameException(1002, "new message before the previous one ended");
                    if (f.fin()) {
                        if (f.opcode() == OP_BINARY) throw new FrameException(1003, "binary messages are not accepted");
                        return new String(f.payload(), StandardCharsets.UTF_8);
                    }
                    message = new ByteArrayOutputStream();
                    message.write(f.payload());
                    messageOp = f.opcode();
                }
                case OP_CONTINUATION -> {
                    if (message == null) throw new FrameException(1002, "continuation without a message");
                    if (message.size() + (long) f.payload().length > maxMessage) throw new FrameException(1009, "message too large");
                    message.write(f.payload());
                    if (f.fin()) {
                        if (messageOp == OP_BINARY) throw new FrameException(1003, "binary messages are not accepted");
                        return message.toString(StandardCharsets.UTF_8);
                    }
                }
                default -> throw new FrameException(1002, "unknown opcode " + f.opcode());
            }
        }
    }

    /** サーバーからのフレーム（マスクなし）を 1 度の書き込みにまとめて作る。 */
    public static byte[] frame(int opcode, byte[] payload) {
        int n = payload.length;
        int headerLength = n <= 125 ? 2 : n <= 0xFFFF ? 4 : 10;
        byte[] out = new byte[headerLength + n];
        out[0] = (byte) (0x80 | opcode);
        if (n <= 125) {
            out[1] = (byte) n;
        } else if (n <= 0xFFFF) {
            out[1] = 126;
            out[2] = (byte) (n >> 8);
            out[3] = (byte) n;
        } else {
            out[1] = 127;
            for (int i = 0; i < 8; i++) out[2 + i] = (byte) ((long) n >> (56 - 8 * i));
        }
        System.arraycopy(payload, 0, out, headerLength, n);
        return out;
    }

    public static byte[] text(String message) {
        return frame(OP_TEXT, message.getBytes(StandardCharsets.UTF_8));
    }

    public static byte[] close(int code, String reason) {
        byte[] r = reason.getBytes(StandardCharsets.UTF_8);
        byte[] p = new byte[2 + Math.min(r.length, 123)];
        p[0] = (byte) (code >> 8);
        p[1] = (byte) code;
        System.arraycopy(r, 0, p, 2, p.length - 2);
        return frame(OP_CLOSE, p);
    }

    private static int readByte(InputStream in) throws IOException {
        int b = in.read();
        if (b == -1) throw new EOFException();
        return b;
    }

    private static void readFully(InputStream in, byte[] buf) throws IOException {
        int read = 0;
        while (read < buf.length) {
            int r = in.read(buf, read, buf.length - read);
            if (r == -1) throw new EOFException();
            read += r;
        }
    }

    /** 試験用: クライアントのフレーム（マスク付き）。 */
    static byte[] clientFrame(boolean fin, int opcode, byte[] payload, byte[] mask) {
        byte[] server = frame(opcode, payload);
        int headerLength = server.length - payload.length;
        byte[] out = new byte[headerLength + 4 + payload.length];
        System.arraycopy(server, 0, out, 0, headerLength);
        if (!fin) out[0] &= 0x7F;
        out[1] |= (byte) 0x80;
        System.arraycopy(mask, 0, out, headerLength, 4);
        for (int i = 0; i < payload.length; i++) out[headerLength + 4 + i] = (byte) (payload[i] ^ mask[i & 3]);
        return out;
    }
}
