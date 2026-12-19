package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.script.lang.decl.Param;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@code docs/guide/behavior-tree.html} がノード台帳と食い違っていないことを確かめる（PT）。
 * <ul>
 *   <li>Lunex 本体の全ノードが「Node reference」の章の表に載っていて、表に載っているノードはすべて登録されている</li>
 *   <li>表の中身が台帳から作ったものと同じ（{@code LUNEX_UPDATE_SNAPSHOTS=true} で書き換える）</li>
 * </ul>
 */
class BehaviorTreeDocTest {

    private static final String BEGIN = "<!-- BT_NODES:BEGIN -->";
    private static final String END = "<!-- BT_NODES:END -->";

    private static Path docPath() {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("settings.gradle"))) root = root.getParent();
        assertNotNull(root, "プロジェクトのルート");
        return root.resolve("docs/guide/behavior-tree.html");
    }

    private static String doc() throws IOException {
        // autocrlf の取り出しでも同じに読めるよう、改行をそろえる
        return Files.readString(docPath(), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static List<BtNodeSpec> lunexNodes() {
        return BtNodeSpec.all().stream()
                .filter(n -> Lunex.MODID.equals(BtNodeSpec.idOf(n).getNamespace()))
                .toList();
    }

    @Test
    void everyNodeIsInTheReferenceTable() throws IOException {
        String doc = doc();
        int begin = doc.indexOf(BEGIN);
        int end = doc.indexOf(END);
        assertTrue(begin >= 0 && end > begin, "ノード一覧の目印");
        String table = doc.substring(begin, end);

        Set<String> listed = new TreeSet<>();
        Matcher m = Pattern.compile("<tr><th scope=\"row\"><code>(bt\\.[a-z_.]+)</code>").matcher(table);
        while (m.find()) listed.add(m.group(1));

        Set<String> registered = new TreeSet<>();
        for (BtNodeSpec n : lunexNodes()) registered.add(n.qualifiedName());

        Set<String> missing = new TreeSet<>(registered);
        missing.removeAll(listed);
        Set<String> unknown = new TreeSet<>(listed);
        unknown.removeAll(registered);
        assertTrue(missing.isEmpty() && unknown.isEmpty(),
                "docs/guide/behavior-tree.html の表を作り直す。載っていない: " + missing + " / 登録されていない: " + unknown);
    }

    @Test
    void referenceTableMatchesTheLedger() throws IOException {
        String doc = doc();
        int begin = doc.indexOf(BEGIN);
        int end = doc.indexOf(END);
        assertTrue(begin >= 0 && end > begin, "ノード一覧の目印");
        String expected = doc.substring(0, begin + BEGIN.length()) + "\n" + table() + doc.substring(end);
        if (expected.equals(doc)) return;
        if ("true".equalsIgnoreCase(System.getenv("LUNEX_UPDATE_SNAPSHOTS")) || Boolean.getBoolean("lunex.updateSnapshots")) {
            Files.writeString(docPath(), expected, StandardCharsets.UTF_8);
            return;
        }
        fail("docs/guide/behavior-tree.html のノードの表が台帳と異なる（LUNEX_UPDATE_SNAPSHOTS=true で作り直して差分を確かめる）");
    }

    /** Generate the reference directly from the English node declarations. */
    static String table() {
        String[][] sections = {{"COMPOSITE", "Composites"}, {"DECORATOR", "Decorators"},
                {"CONDITION", "Conditions"}, {"ACTION", "Actions"}};
        List<String> out = new ArrayList<>();
        for (String[] section : sections) {
            BtNodeSpec.Kind kind = BtNodeSpec.Kind.valueOf(section[0]);
            List<BtNodeSpec> nodes = lunexNodes().stream().filter(n -> n.kind() == kind)
                    .sorted(Comparator.comparing(BtNodeSpec::name)).toList();
            out.add("<h3 id=\"" + section[1].toLowerCase(java.util.Locale.ROOT) + "\">"
                    + section[1] + " (" + nodes.size() + ")</h3>");
            out.add("<div class=\"scroll\"><table>");
            out.add("<thead><tr><th>Node</th>" + (kind.isLeaf() ? "" : "<th>Children</th>")
                    + "<th>Parameters in order</th><th>Description</th></tr></thead>");
            out.add("<tbody>");
            for (BtNodeSpec n : nodes) {
                List<String> ps = new ArrayList<>();
                for (Param p : n.params().params()) ps.add(paramCell(n, p));
                String params = ps.isEmpty() ? "—" : String.join("<br>", ps);
                out.add("<tr><th scope=\"row\"><code>" + html(n.qualifiedName()) + "</code></th>"
                        + (kind.isLeaf() ? "" : "<td>" + children(n) + "</td>")
                        + "<td>" + params + "</td><td>" + html(n.doc().en()) + "</td></tr>");
            }
            out.add("</tbody></table></div>");
        }
        return String.join("\n", out) + "\n";
    }

    private static String html(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String paramCell(BtNodeSpec n, Param p) {
        String s = "<code>" + html(p.name()) + "</code> " + html(p.type().toString())
                + (p.isRequired() ? " (required)" : " = <code>" + html(p.defaultLiteral()) + "</code>");
        for (BtNodeSpec.KeyUse use : n.keys()) {
            if (use.param().equals(p.name())) s += (use.write() ? " · writes " : " · reads ") + html(use.type().code());
        }
        return s;
    }

    private static String children(BtNodeSpec n) {
        if (n.maxChildren() == BtNodeSpec.UNBOUNDED) return n.minChildren() + "+";
        return n.minChildren() == n.maxChildren() ? String.valueOf(n.minChildren()) : n.minChildren() + "–" + n.maxChildren();
    }
}
