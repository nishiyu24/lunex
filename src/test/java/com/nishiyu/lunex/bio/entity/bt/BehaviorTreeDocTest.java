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
 * {@code docs/BEHAVIOR_TREE.md} がノード台帳と食い違っていないことを確かめる（PT）。
 * <ul>
 *   <li>Lunex 本体の全ノードが「命令セット」の章の表に載っていて、表に載っているノードはすべて登録されている</li>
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
        return root.resolve("docs/BEHAVIOR_TREE.md");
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
        Matcher m = Pattern.compile("^\\| `(bt\\.[a-z_.]+)` \\|", Pattern.MULTILINE).matcher(table);
        while (m.find()) listed.add(m.group(1));

        Set<String> registered = new TreeSet<>();
        for (BtNodeSpec n : lunexNodes()) registered.add(n.qualifiedName());

        Set<String> missing = new TreeSet<>(registered);
        missing.removeAll(listed);
        Set<String> unknown = new TreeSet<>(listed);
        unknown.removeAll(registered);
        assertTrue(missing.isEmpty() && unknown.isEmpty(),
                "docs/BEHAVIOR_TREE.md の表を作り直す（付録 B）。載っていない: " + missing + " / 登録されていない: " + unknown);
    }

    @Test
    void referenceTableMatchesTheLedger() throws IOException {
        String doc = doc();
        Matcher chapter = Pattern.compile("^## (\\d+)\\. 命令セット", Pattern.MULTILINE).matcher(doc);
        assertTrue(chapter.find(), "「## N. 命令セット」の章");
        int begin = doc.indexOf(BEGIN);
        int end = doc.indexOf(END);
        assertTrue(begin >= 0 && end > begin, "ノード一覧の目印");
        String expected = doc.substring(0, begin + BEGIN.length()) + "\n" + table(chapter.group(1)) + doc.substring(end);
        if (expected.equals(doc)) return;
        if ("true".equalsIgnoreCase(System.getenv("LUNEX_UPDATE_SNAPSHOTS")) || Boolean.getBoolean("lunex.updateSnapshots")) {
            Files.writeString(docPath(), expected, StandardCharsets.UTF_8);
            return;
        }
        fail("docs/BEHAVIOR_TREE.md のノードの表が台帳と異なる（LUNEX_UPDATE_SNAPSHOTS=true で作り直して差分を確かめる）");
    }

    /** 表（組み立て・修飾・条件・行動の 4 節）。名前の順。説明の「黒板」は文書では「記憶」と呼ぶ。 */
    static String table(String chapter) {
        String[][] sections = {{"COMPOSITE", "組み立て"}, {"DECORATOR", "修飾"}, {"CONDITION", "条件（`bt.cond.*`）"}, {"ACTION", "行動（`bt.action.*`）"}};
        List<String> out = new ArrayList<>();
        for (int i = 0; i < sections.length; i++) {
            BtNodeSpec.Kind kind = BtNodeSpec.Kind.valueOf(sections[i][0]);
            List<BtNodeSpec> nodes = lunexNodes().stream().filter(n -> n.kind() == kind).sorted(Comparator.comparing(BtNodeSpec::name)).toList();
            boolean withChildren = !kind.isLeaf();
            out.add("### " + chapter + "." + (i + 1) + " " + sections[i][1] + "（" + nodes.size() + "）");
            out.add("");
            out.add(withChildren ? "| ノード | 子 | 引数（位置引数の順） | 説明 |" : "| ノード | 引数（位置引数の順） | 説明 |");
            out.add(withChildren ? "| :--- | :--- | :--- | :--- |" : "| :--- | :--- | :--- |");
            for (BtNodeSpec n : nodes) {
                List<String> ps = new ArrayList<>();
                for (Param p : n.params().params()) ps.add(paramCell(n, p));
                String params = ps.isEmpty() ? "—" : String.join("<br>", ps);
                String desc = n.doc().ja().replace("黒板", "記憶");
                out.add(withChildren
                        ? "| `" + n.qualifiedName() + "` | " + children(n) + " | " + params + " | " + desc + " |"
                        : "| `" + n.qualifiedName() + "` | " + params + " | " + desc + " |");
            }
            out.add("");
        }
        return String.join("\n", out) + "\n";
    }

    private static String paramCell(BtNodeSpec n, Param p) {
        String s = "`" + p.name() + "`: " + p.type() + (p.isRequired() ? "（必須）" : " = `" + p.defaultLiteral() + "`");
        for (BtNodeSpec.KeyUse use : n.keys()) {
            if (use.param().equals(p.name())) s += "・" + (use.write() ? "記憶に書く" : "記憶を読む") + "（" + use.type().code() + "）";
        }
        return s;
    }

    private static String children(BtNodeSpec n) {
        if (n.maxChildren() == 0) return "—";
        if (n.maxChildren() == BtNodeSpec.UNBOUNDED) return n.minChildren() + " 個以上";
        return n.minChildren() == n.maxChildren() ? n.minChildren() + " 個" : n.minChildren() + "〜" + n.maxChildren() + " 個";
    }
}
