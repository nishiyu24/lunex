package com.nishiyu.lunex.script;

import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.script.ScriptLedger.CatalogEntry;
import com.nishiyu.lunex.script.ScriptLedger.Entry;
import com.nishiyu.lunex.script.ScriptLedger.Kind;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.Permission;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * {@code docs/guide/api.html} の API の一覧が宣言台帳と同じことを確かめる。{@code LUNEX_UPDATE_SNAPSHOTS=true} で書き換える。
 * 説明は宣言の英語（{@code .doc(ja, en)}）をそのまま使う。アドオンの宣言は載せない。
 */
class ApiReferenceDocTest {

    private static final String BEGIN = "<!-- API:BEGIN -->";
    private static final String END = "<!-- API:END -->";
    private static final String SOURCE = "lunex:";

    private static Path docPath() {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (!Files.exists(root.resolve("settings.gradle"))) root = root.getParent();
        return root.resolve("docs/guide/api.html");
    }

    @Test
    void referenceMatchesTheLedger() throws IOException {
        String doc = Files.readString(docPath(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        int begin = doc.indexOf(BEGIN);
        int end = doc.indexOf(END);
        assertTrue(begin >= 0 && end > begin, "API の一覧の目印");
        String expected = doc.substring(0, begin + BEGIN.length()) + "\n" + reference(ScriptLedger.fromRegistries()) + doc.substring(end);
        if (expected.equals(doc)) return;
        if ("true".equalsIgnoreCase(System.getenv("LUNEX_UPDATE_SNAPSHOTS"))) {
            Files.writeString(docPath(), expected, StandardCharsets.UTF_8);
            return;
        }
        fail("docs/guide/api.html が台帳と異なる（LUNEX_UPDATE_SNAPSHOTS=true で作り直して差分を確かめる）");
    }

    /** 手で書く目次と、生成した見出しがずれていない。 */
    @Test
    void everySectionIsInTheMenu() throws IOException {
        String doc = Files.readString(docPath(), StandardCharsets.UTF_8);
        Set<String> headings = new TreeSet<>();
        Matcher h = Pattern.compile("<h[23] id=\"([^\"]+)\"").matcher(doc);
        while (h.find()) headings.add(h.group(1));
        Set<String> links = new TreeSet<>();
        Matcher a = Pattern.compile("<a href=\"#([^\"]+)\"").matcher(doc.substring(doc.indexOf("<nav"), doc.indexOf("</nav>")));
        while (a.find()) links.add(a.group(1));
        assertEquals(headings, links);
    }

    static String reference(ScriptLedger ledger) {
        Map<HostKind, List<CatalogEntry>> catalogs = new LinkedHashMap<>();
        for (HostKind host : HostKind.values()) {
            catalogs.put(host, ledger.catalog(ledger.full(host)).stream().filter(e -> e.source().startsWith(SOURCE)).toList());
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<HostKind, List<CatalogEntry>> e : catalogs.entrySet()) host(sb, ledger, e.getKey(), e.getValue());
        values(sb, catalogs);
        return sb.toString();
    }

    private static void host(StringBuilder sb, ScriptLedger ledger, HostKind host, List<CatalogEntry> catalog) {
        String page = switch (host) {
            case COMPUTER -> "machines.html";
            case MOB -> "mob-programs.html";
            case AI -> "shared-ai.html";
            case SCREEN -> "machines.html#screens";
        };
        String title = switch (host) {
            case COMPUTER -> "Computer programs";
            case MOB -> "Mob programs";
            case AI -> "Shared AI";
            case SCREEN -> "Screen scripts";
        };
        sb.append("<h2 id=\"").append(host.id()).append("\">").append(title).append("</h2>\n");
        sb.append("<p>Base class <code>").append(host.baseClass()).append("</code>. See <a href=\"").append(page).append("\">the guide</a>.</p>\n");

        Map<String, List<CatalogEntry>> byOwner = new LinkedHashMap<>();
        for (CatalogEntry c : catalog) {
            if (c.kind() != Kind.FUNCTION && c.kind() != Kind.PROPERTY && c.kind() != Kind.EVENT) continue;
            int dot = c.qualified().lastIndexOf('.');
            byOwner.computeIfAbsent(dot < 0 ? "" : c.qualified().substring(0, dot), k -> new ArrayList<>()).add(c);
        }
        for (Map.Entry<String, List<CatalogEntry>> group : byOwner.entrySet()) {
            String owner = group.getKey();
            boolean instance = catalog.stream().anyMatch(c -> c.kind() == Kind.TYPE && c.qualified().equals(owner));
            sb.append("<h3 id=\"").append(host.id()).append('-').append(owner.isEmpty() ? "events" : owner.toLowerCase(Locale.ROOT)).append("\">")
                    .append(owner.isEmpty() ? "Members of the program" : owner).append("</h3>\n");
            if (owner.equals("Mob")) sb.append("<p>Call these on the <code>mob</code> argument of <code>Main</code>.</p>\n");
            if (owner.equals("Mob") && host == HostKind.AI) {
                sb.append("<p>Where a description mentions “key”, it means the <code>target</code> argument.</p>\n"); // 説明は BT のノードと共用
            }
            if (instance && !owner.equals("Mob")) sb.append("<p>Read these from a value of type <code>").append(owner).append("</code>.</p>\n");
            Set<String> needs = new TreeSet<>();
            for (CatalogEntry c : group.getValue()) needs.add(requirement(ledger, host, c));
            String all = needs.size() == 1 ? needs.iterator().next() : "";
            if (!all.isEmpty()) sb.append("<p>").append(all).append("</p>\n");
            sb.append("<div class=\"scroll\"><table class=\"api\">\n<thead><tr><th>Member</th><th>Description</th></tr></thead>\n<tbody>\n");
            for (CatalogEntry c : group.getValue()) {
                String need = all.isEmpty() ? requirement(ledger, host, c) : "";
                boolean condition = host == HostKind.AI && c.signature().startsWith("observe ");
                sb.append("<tr><th scope=\"row\"><code>").append(html(member(c))).append("</code></th><td>").append(html(c.doc().en()))
                        .append(condition ? " <span class=\"tag\">Condition</span>" : "")
                        .append(need.isEmpty() ? "" : " " + need).append("</td></tr>\n");
            }
            sb.append("</tbody></table></div>\n");
        }
    }

    /** 値の型と enum。どのホストでも同じものを 1 度だけ載せる。 */
    private static void values(StringBuilder sb, Map<HostKind, List<CatalogEntry>> catalogs) {
        Map<String, CatalogEntry> types = new LinkedHashMap<>();
        Map<String, Set<String>> hosts = new LinkedHashMap<>();
        Map<String, List<String>> constants = new LinkedHashMap<>();
        catalogs.forEach((host, catalog) -> {
            for (CatalogEntry c : catalog) {
                if (c.kind() == Kind.CONSTANT) {
                    String owner = c.qualified().substring(0, c.qualified().lastIndexOf('.'));
                    List<String> names = constants.computeIfAbsent(owner, k -> new ArrayList<>());
                    String name = c.qualified().substring(owner.length() + 1);
                    if (!names.contains(name)) names.add(name);
                }
                if (c.kind() != Kind.TYPE && c.kind() != Kind.ENUM) continue;
                types.putIfAbsent(c.qualified(), c);
                hosts.computeIfAbsent(c.qualified(), k -> new java.util.LinkedHashSet<>()).add(label(host));
            }
        });
        sb.append("<h2 id=\"values\">Types</h2>\n");
        sb.append("<p>Records can be created with <code>new</code>. Lunex supplies the values of the other types.</p>\n");
        sb.append("<div class=\"scroll\"><table class=\"api\">\n<thead><tr><th>Type</th><th>Description</th><th>Available in</th></tr></thead>\n<tbody>\n");
        types.forEach((name, c) -> {
            String shown = c.kind() == Kind.ENUM ? "enum " + name + " { " + String.join(", ", constants.getOrDefault(name, List.of())) + " }"
                    : c.signature().startsWith("{") ? "record " + name + "(" + fields(c.signature()) + ")"
                    : (name + " " + c.signature()).trim(); // 親の型は「: Entity」
            sb.append("<tr><th scope=\"row\"><code>").append(html(shown)).append("</code></th><td>").append(html(c.doc().en())).append("</td><td>")
                    .append(hosts.get(name).size() == HostKind.values().length ? "All hosts" : String.join(", ", hosts.get(name))).append("</td></tr>\n");
        });
        sb.append("</tbody></table></div>\n");
    }

    private static String label(HostKind host) {
        return switch (host) {
            case COMPUTER -> "Computer";
            case MOB -> "Mob";
            case AI -> "Shared AI";
            case SCREEN -> "Screen";
        };
    }

    /** {@code { int X; int Y }} → {@code int X, int Y}。 */
    private static String fields(String shape) {
        String body = shape.substring(1, shape.lastIndexOf('}')).trim();
        if (body.endsWith(";")) body = body.substring(0, body.length() - 1);
        return body.replaceAll("\\s*;\\s*", ", ");
    }

    /** C# の書き方（{@code int GetItemCount(string target, int slot)}・{@code event Hurt(double amount, …)}）。 */
    private static String member(CatalogEntry c) {
        String name = c.qualified().substring(c.qualified().lastIndexOf('.') + 1);
        String sig = c.signature().startsWith("observe ") ? c.signature().substring("observe ".length()) : c.signature();
        if (c.kind() == Kind.EVENT) {
            int open = sig.indexOf('<');
            List<String> types = open < 0 ? List.of() : split(sig.substring(open + 1, sig.lastIndexOf('>')));
            List<String> params = new ArrayList<>();
            for (int i = 0; i < types.size(); i++) params.add(types.get(i) + " " + c.paramNames().get(i));
            return "event " + name + "(" + String.join(", ", params) + ")";
        }
        if (c.kind() == Kind.PROPERTY || !sig.endsWith(")")) return sig + " " + name;
        int depth = 0;
        int at = sig.length() - 1;
        for (; at >= 0; at--) {
            if (sig.charAt(at) == ')') depth++;
            else if (sig.charAt(at) == '(' && --depth == 0) break;
        }
        return sig.substring(0, at).trim() + " " + name + sig.substring(at);
    }

    private static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '<' || ch == '(') depth++;
            else if (ch == '>' || ch == ')') depth--;
            else if (ch == ',' && depth == 0) {
                out.add(text.substring(start, i).trim());
                start = i + 1;
            }
        }
        out.add(text.substring(start).trim());
        return out;
    }

    private static String requirement(ScriptLedger ledger, HostKind host, CatalogEntry c) {
        for (Entry e : ledger.entries()) {
            if (!e.hosts().contains(host) || e.kind() != c.kind() || !e.source().equals(c.source()) || !e.qualified().equals(c.qualified())) continue;
            if (e.permission() == Permission.FILE) return "Works only inside the computer’s own <a href=\"machines.html#apis\">workspace</a>."; // 常に与える
            if (e.permission() != null) {
                return "Requires the <a href=\"machines.html#apis\"><code>" + e.permission().name().toLowerCase(Locale.ROOT) + "</code> permission</a>.";
            }
            if (e.feature().isEmpty()) return "";
            String part = switch (e.feature()) {
                case MainframeConstants.FEATURE_PROBE -> "Probe";
                case MainframeConstants.FEATURE_ROUTER -> "Router";
                case MainframeConstants.FEATURE_SCREEN -> "Screen";
                case MainframeConstants.FEATURE_SPEAKER -> "Speaker";
                default -> e.feature();
            };
            return "Requires a <a href=\"machines.html#apis\">" + part + " part</a>.";
        }
        return "";
    }

    private static String html(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
