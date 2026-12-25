package com.nishiyu.lunex.script.computer;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@code Http} の転送と宛先の確認（S-3。D-13）。サーバーはこのコンピューターの中だけで動かす。入口の宛先（127.0.0.1）だけを「外の宛先」とみなし、
 * ほかのローカルの宛先（127.0.0.2）は、本番と同じ判定で拒ませる。
 */
class HttpRequestsTest {

    /** 届いた要求: {@code 方法 道 本文 | Authorization | Content-Type}。 */
    private final List<String> entry = Collections.synchronizedList(new ArrayList<>());
    private final List<String> inside = Collections.synchronizedList(new ArrayList<>());
    private HttpServer entryServer, insideServer;

    private static HttpServer server(String host, List<String> log) throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getByName(host), 0), 0);
        s.createContext("/", ex -> {
            byte[] body = ex.getRequestBody().readAllBytes();
            log.add(ex.getRequestMethod() + " " + ex.getRequestURI().getPath() + " " + new String(body, StandardCharsets.UTF_8)
                    + "|" + ex.getRequestHeaders().getFirst("Authorization") + "|" + ex.getRequestHeaders().getFirst("Content-Type"));
            answer(ex);
        });
        s.start();
        return s;
    }

    /** {@code /r/302/<行き先>} は転送、{@code /loop} は自分へ、{@code /rel/a} は隣の {@code b} へ転送、ほかは 200 と道を返す。 */
    private static void answer(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String[] p = path.split("/", 4);
        if (p.length == 4 && p[1].equals("r")) {
            ex.getResponseHeaders().add("Location", p[3]);
            ex.sendResponseHeaders(Integer.parseInt(p[2]), -1);
        } else if (path.equals("/loop") || path.equals("/rel/a")) {
            ex.getResponseHeaders().add("Location", path.equals("/loop") ? "/loop" : "b");
            ex.sendResponseHeaders(302, -1);
        } else {
            byte[] text = ("at " + path).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(path.equals("/missing") ? 404 : 200, text.length);
            ex.getResponseBody().write(text);
        }
        ex.close();
    }

    @BeforeEach
    void start() throws IOException {
        entryServer = server("127.0.0.1", entry);
        insideServer = server("127.0.0.2", inside);
    }

    @AfterEach
    void stop() {
        entryServer.stop(0);
        insideServer.stop(0);
    }

    private static final Predicate<InetAddress> ENTRY_ONLY = a -> a.getHostAddress().equals("127.0.0.1");

    private String entryUrl(String path) {
        return "http://127.0.0.1:" + entryServer.getAddress().getPort() + path;
    }

    private String insideUrl(String path) {
        return "http://127.0.0.2:" + insideServer.getAddress().getPort() + path;
    }

    private Map<String, Object> send(String path, String method, String body, Map<String, String> headers) {
        return HttpRequests.send(entryUrl(path), method, body, headers, ENTRY_ONLY);
    }

    @Test
    void redirectsToLocalAddressesAreBlockedBeforeAnythingIsSent() {
        assertEquals("at /ok", send("/ok", "GET", null, Map.of()).get("Body"), "入口には届く");
        for (int code : new int[]{301, 302, 303, 307, 308}) {
            Map<String, Object> r = send("/r/" + code + "/" + insideUrl("/secret"), "GET", null, Map.of());
            assertEquals(List.of(), inside, code + " の転送先に何も送らない");
            assertEquals(false, r.get("Ok"), code + ": " + r);
            assertEquals("", r.get("Body"));
            assertTrue(((String) r.get("Error")).contains("blocked"), code + ": " + r);
        }
    }

    @Test
    void redirectsAreFollowedUpToALimit() {
        assertEquals("at /ok", send("/r/302/" + entryUrl("/ok"), "GET", null, Map.of()).get("Body"), "絶対の行き先");
        assertEquals("at /ok", send("/r/302//ok", "GET", null, Map.of()).get("Body"), "道だけの行き先");
        assertEquals("at /rel/b", send("/rel/a", "GET", null, Map.of()).get("Body"), "相対の行き先");
        entry.clear();
        Map<String, Object> r = send("/loop", "GET", null, Map.of());
        assertEquals("too many redirects", r.get("Error"));
        assertEquals(HttpRequests.MAX_REDIRECTS + 1, entry.size(), "回数に上限がある");
    }

    @Test
    void theMethodAndBodyFollowTheRulesOfTheRedirect() {
        Map<String, String> json = Map.of("Content-Type", "application/json");
        for (int code : new int[]{301, 302, 303}) {
            entry.clear();
            send("/r/" + code + "/" + entryUrl("/ok"), "POST", "{}", json);
            assertEquals("GET /ok |null|null", entry.getLast(), code + " の後は GET で、本文と本文の見出しを送らない");
        }
        for (int code : new int[]{307, 308}) {
            entry.clear();
            send("/r/" + code + "/" + entryUrl("/ok"), "POST", "{}", json);
            assertEquals("POST /ok {}|null|application/json", entry.getLast(), code + " の後も同じ方法と本文");
        }
    }

    @Test
    void secretsStayWithTheFirstHost() {
        Map<String, String> auth = Map.of("Authorization", "token");
        send("/r/302/" + entryUrl("/ok"), "GET", null, auth);
        assertEquals("GET /ok |token|null", entry.getLast(), "同じ宛先には送る");
        HttpRequests.send(entryUrl("/r/302/" + insideUrl("/other")), "GET", null, auth, a -> true);
        assertEquals(List.of("GET /other |null|null"), inside, "別の宛先には送らない");
    }

    @Test
    void errorsAndSchemes() {
        Map<String, Object> r = send("/missing", "GET", null, Map.of());
        assertEquals(List.of(false, 404, "at /missing", "HTTP 404"), List.of(r.get("Ok"), r.get("Status"), r.get("Body"), r.get("Error")));
        for (String url : List.of("file:///C:/x", "ftp://example.com/", "jar:http://example.com/!/x")) {
            assertTrue(((String) HttpRequests.send(url, "GET", null, Map.of(), a -> true).get("Error")).startsWith("unsupported protocol"), url);
        }
        assertTrue(((String) send("/r/302/file:///C:/x", "GET", null, Map.of()).get("Error")).startsWith("unsupported protocol"), "転送先も同じ");
    }

    @Test
    void localAddressesAreRecognizedInEveryForm() throws UnknownHostException {
        for (String a : List.of("127.0.0.1", "127.9.9.9", "0.0.0.0", "0.1.2.3", "10.0.0.1", "172.16.0.1", "172.31.255.255", "192.168.1.1", "169.254.169.254", "100.64.0.1",
                "198.18.0.1", "224.0.0.1", "240.0.0.1", "255.255.255.255", "::1", "::", "fe80::1", "fec0::1", "fc00::1", "fd12:3456::1", "ff02::1",
                "::ffff:127.0.0.1", "::ffff:10.0.0.1", "::127.0.0.1", "64:ff9b::7f00:1", "64:ff9b::a00:1", "2002:7f00:1::", "2002:c0a8:101::")) {
            assertTrue(HttpRequests.isLocal(InetAddress.getByName(a)), a);
        }
        for (String a : List.of("8.8.8.8", "1.1.1.1", "100.63.0.1", "100.128.0.1", "172.32.0.1", "198.20.0.1", "2606:4700:4700::1111", "64:ff9b::808:808", "2002:808:808::")) {
            assertFalse(HttpRequests.isLocal(InetAddress.getByName(a)), a);
        }
    }
}
