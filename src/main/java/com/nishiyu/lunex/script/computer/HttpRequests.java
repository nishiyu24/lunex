package com.nishiyu.lunex.script.computer;

import com.nishiyu.lunex.common.Config;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * {@code Http} の 1 つの要求（S-3。DESIGN_PLAN.md B §5.6）。転送は標準の動作に任せずに自分でたどり、行き先ごとに宛先を調べる。
 *
 * <ul>
 *   <li>http・https だけ。https から http への転送はたどらない</li>
 *   <li>名前の指すアドレスのどれか 1 つでも許されなければ、つながない</li>
 *   <li>転送は {@link #MAX_REDIRECTS} 回まで。別の宛先へは、認証の見出し（{@link #SECRET_HEADERS}）を送らない</li>
 * </ul>
 * 調べてからつなぐまでに名前の指す先が変わることは、防ぎ切れない。
 */
final class HttpRequests {

    static final int MAX_REDIRECTS = 5;
    private static final int TIMEOUT_MS = 5000;
    private static final int MAX_BODY = 1 << 20;
    private static final Set<String> SECRET_HEADERS = Set.of("authorization", "proxy-authorization", "cookie");

    private HttpRequests() {
    }

    /** 設定（{@code httpAllowLocalIp}）に従って送る。 */
    static Map<String, Object> send(String url, String method, String body, Map<String, String> headers) {
        boolean allowLocal;
        try {
            allowLocal = Config.HTTP_ALLOW_LOCAL_IP.get();
        } catch (IllegalStateException e) { // 設定を読む前
            allowLocal = false;
        }
        return send(url, method, body, headers, allowLocal ? a -> true : a -> !isLocal(a));
    }

    /** {@code allowed} が、つないでよい宛先を決める。 */
    static Map<String, Object> send(String url, String method, String body, Map<String, String> headers, Predicate<InetAddress> allowed) {
        try {
            URI uri = URI.create(url);
            String verb = method == null || method.isEmpty() ? "GET" : method.toUpperCase(Locale.ROOT);
            Map<String, String> sent = new LinkedHashMap<>(headers);
            for (int redirects = 0; ; redirects++) {
                String refused = refused(uri, allowed);
                if (refused != null) return failed(refused);
                HttpURLConnection conn = open(uri, verb, body, sent);
                int code = conn.getResponseCode();
                String location = isRedirect(code) ? conn.getHeaderField("Location") : null;
                if (location == null) return read(conn, code);
                conn.disconnect();
                if (redirects == MAX_REDIRECTS) return failed("too many redirects");

                URI next = uri.resolve(encoded(location));
                if ("https".equalsIgnoreCase(uri.getScheme()) && "http".equalsIgnoreCase(next.getScheme())) return failed("redirect from https to http is blocked");
                if (!origin(uri.toURL()).equals(origin(next.toURL()))) sent.keySet().removeIf(k -> SECRET_HEADERS.contains(k.toLowerCase(Locale.ROOT)));
                if (becomesGet(code, verb)) {
                    verb = "GET";
                    body = null;
                    sent.keySet().removeIf(k -> k.toLowerCase(Locale.ROOT).startsWith("content-"));
                }
                uri = next;
            }
        } catch (IOException | RuntimeException e) {
            return failed(String.valueOf(e.getMessage()));
        }
    }

    private static Map<String, Object> failed(String error) {
        return ComputerNatives.response(false, 0, "", error);
    }

    /** つながない理由。つないでよければ null。 */
    private static String refused(URI uri, Predicate<InetAddress> allowed) throws IOException {
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return "unsupported protocol: " + scheme;
        String host = uri.toURL().getHost(); // つなぐときに使われるのと同じ読み方
        if (host.isEmpty()) return "no host in the URL";
        for (InetAddress a : InetAddress.getAllByName(host)) {
            if (!allowed.test(a)) return "access to local/private addresses is blocked";
        }
        return null;
    }

    private static HttpURLConnection open(URI uri, String method, String body, Map<String, String> headers) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod(method);
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        for (Map.Entry<String, String> e : headers.entrySet()) conn.setRequestProperty(e.getKey(), e.getValue());
        if (body != null && !body.isEmpty() && (method.equals("POST") || method.equals("PUT"))) {
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        return conn;
    }

    private static Map<String, Object> read(HttpURLConnection conn, int code) throws IOException {
        String text = "";
        try (InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
            if (is != null) text = new String(is.readNBytes(MAX_BODY), StandardCharsets.UTF_8);
        }
        return ComputerNatives.response(code < 400, code, text, code < 400 ? "" : "HTTP " + code);
    }

    private static boolean isRedirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    /** 303 と、POST の 301・302 は GET になる（ブラウザと同じ）。307・308 は方法と本文を保つ。 */
    private static boolean becomesGet(int code, String method) {
        return code == 303 && !method.equals("HEAD") || (code == 301 || code == 302) && method.equals("POST");
    }

    private static String origin(URL url) {
        int port = url.getPort() >= 0 ? url.getPort() : url.getDefaultPort();
        return (url.getProtocol() + "://" + url.getHost() + ":" + port).toLowerCase(Locale.ROOT);
    }

    /** URI に書けない文字を %XX にする（見出しは 1 バイトを 1 文字として読まれている）。 */
    private static String encoded(String location) {
        StringBuilder sb = new StringBuilder();
        for (byte b : location.trim().getBytes(StandardCharsets.ISO_8859_1)) {
            int c = b & 0xFF;
            if (c <= 0x20 || c >= 0x7F || "\"<>\\^`{|}".indexOf(c) >= 0) sb.append(String.format("%%%02X", c));
            else sb.append((char) c);
        }
        return sb.toString();
    }

    /** このコンピューター・LAN・割り当てのない範囲のアドレスか。 */
    static boolean isLocal(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) return true;
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int first = b[0] & 0xFF, second = b[1] & 0xFF;
            return first == 0 || first >= 240 || first == 100 && second >= 64 && second < 128 || first == 198 && (second == 18 || second == 19);
        }
        if (!(a instanceof Inet6Address)) return true;
        if ((b[0] & 0xFE) == 0xFC) return true; // fc00::/7
        byte[] inner = embeddedV4(b);
        try {
            return inner != null && isLocal(InetAddress.getByAddress(inner));
        } catch (UnknownHostException e) {
            return true;
        }
    }

    /** IPv4 を中に持つ IPv6（64:ff9b::/96・6to4・IPv4 互換）の IPv4。なければ null。 */
    private static byte[] embeddedV4(byte[] b) {
        if (b[0] == 0x20 && b[1] == 0x02) return Arrays.copyOfRange(b, 2, 6);
        boolean nat64 = b[0] == 0 && b[1] == 0x64 && b[2] == (byte) 0xFF && b[3] == (byte) 0x9B;
        for (int i = nat64 ? 4 : 0; i < 12; i++) if (b[i] != 0) return null;
        return Arrays.copyOfRange(b, 12, 16);
    }
}
