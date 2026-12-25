package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Completion.Item;
import com.nishiyu.lunex.script.lang.edit.Completion.ItemKind;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Ranges;
import com.nishiyu.lunex.script.lang.types.Declarations;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 文字編集の補完・説明・位置（PL-4。DESIGN_PLAN.md B §8.2）。{@code |} はカーソルの位置。
 * <ul>
 *   <li>見える名前は型検査の範囲と同じ（ブロックの外・宣言より前の変数は出ない、関数は持ち上げる、ラムダは外側を捕捉する）</li>
 *   <li>期待する型に合う候補を先に並べ、null の絞り込みも反映する</li>
 *   <li>{@code a.} の後は a の型の項目。文字列・コメント・数の中では出さない</li>
 *   <li>位置は Monaco と同じ規約（行・列は 1 から、列は UTF-16、改行は CRLF・CR・LF のどれも 1 つ）</li>
 *   <li>文書の例のどの位置でも例外にならない</li>
 * </ul>
 */
class ScriptEditTest {

    private static Completion.Result complete(String withCursor, Declarations decls) {
        int at = withCursor.indexOf('|');
        assertTrue(at >= 0, "カーソルがない");
        String text = withCursor.substring(0, at) + withCursor.substring(at + 1);
        return Completion.complete(Source.of(text), at, decls);
    }

    private static List<String> labels(Completion.Result r) {
        return r.items().stream().map(Item::label).collect(Collectors.toList());
    }

    private static Item item(Completion.Result r, String label) {
        return r.items().stream().filter(i -> i.label().equals(label)).findFirst()
                .orElseThrow(() -> new AssertionError(label + " がない: " + labels(r)));
    }

    // ==========================================
    // 見える名前
    // ==========================================

    @Test
    void namesFollowTheCheckerScope() {
        Completion.Result r = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        int a = 1;
                        {
                            int inner = 2;
                        }
                        |
                        int later = 3;
                        int helper2() => later;
                    }
                    int helper() => 1;
                    const int LIMIT = 5;
                }
                """, TestDeclarations.COMPUTER);
        List<String> names = labels(r);
        assertTrue(names.contains("a"), names.toString());
        assertFalse(names.contains("inner"), "ブロックの外");
        assertFalse(names.contains("later"), "宣言より前");
        assertTrue(names.contains("helper"), "一番外側の関数は持ち上げる");
        assertTrue(names.contains("helper2"), "ローカル関数も持ち上げる");
        assertTrue(names.contains("LIMIT"));
        assertTrue(names.contains("Http") && names.contains("Console") && names.contains("Math"), "ホストと標準の名前");
        assertTrue(names.contains("foreach") && names.contains("return"), "予約語");
        assertTrue(names.contains("HttpResponse") && names.contains("int"), "型の名前");
        assertFalse(names.contains(Completion.PROBE));
        assertEquals(ItemKind.LOCAL, item(r, "a").kind());
        assertEquals("int", item(r, "a").detail());
        assertEquals(ItemKind.FUNCTION, item(r, "helper").kind());
        assertEquals(ItemKind.CONSTANT, item(r, "LIMIT").kind());
        assertEquals(ItemKind.NAMESPACE, item(r, "Http").kind());
        assertEquals(ItemKind.EVENT, item(r, "RedstoneChanged").kind(), "イベント（+= で登録する）");
        assertEquals("event Action<Direction, int>", item(r, "RedstoneChanged").detail());
        // 手元の名前が先、予約語が後
        assertTrue(names.indexOf("a") < names.indexOf("Http") && names.indexOf("Http") < names.indexOf("return"), names.toString());
    }

    @Test
    void lambdasSeeCapturedNamesAndTheirParameters() {
        Completion.Result r = complete("""
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        var task = "idle";
                        mob.Command += name => { | };
                        return Bt.Check(() => true);
                    }
                }
                """, TestDeclarations.AI);
        assertEquals("string", item(r, "name").detail());
        assertEquals(ItemKind.PARAMETER, item(r, "name").kind());
        assertEquals("string", item(r, "task").detail());
        assertEquals("Mob", item(r, "mob").detail());
    }

    @Test
    void variableBeingDeclaredIsNotOffered() {
        Completion.Result r = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        int count = |;
                    }
                }
                """, TestDeclarations.COMPUTER);
        assertFalse(labels(r).contains("count"));
    }

    // ==========================================
    // 期待する型
    // ==========================================

    @Test
    void candidatesMatchingTheExpectedTypeComeFirst() {
        Completion.Result r = complete("""
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        Entity? maybe = pick();
                        int n = 3;
                        string s = "a";
                        use(|);
                        return Bt.Check(() => true);
                    }
                }
                """, TestDeclarations.AI);
        assertTrue(item(r, "mob").expected(), "Mob は Entity");
        assertFalse(item(r, "maybe").expected(), "Entity? は Entity に渡せない");
        assertFalse(item(r, "n").expected());
        assertFalse(item(r, "pick").expected(), "pick() は Entity? を返す");
        assertEquals("mob", r.items().get(0).label(), labels(r).toString());

        Completion.Result typed = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        int n = 3;
                        double d = 1.5;
                        string s = "a";
                        int m = |;
                    }
                }
                """, TestDeclarations.COMPUTER);
        assertTrue(item(typed, "n").expected());
        assertFalse(item(typed, "d").expected(), "double は int に渡せない");
        assertFalse(item(typed, "s").expected());
        assertEquals("n", typed.items().get(0).label());

        Completion.Result bool = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        bool ok = |;
                    }
                }
                """, TestDeclarations.COMPUTER);
        assertTrue(item(bool, "true").expected() && item(bool, "false").expected());
        assertFalse(item(bool, "null").expected());
    }

    @Test
    void narrowingIsReflected() {
        Completion.Result r = complete("""
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        Entity? e = pick();
                        if (e != null) {
                            use(|);
                        }
                        return Bt.Check(() => true);
                    }
                }
                """, TestDeclarations.AI);
        assertEquals("Entity", item(r, "e").detail());
        assertTrue(item(r, "e").expected());
    }

    // ==========================================
    // 項目
    // ==========================================

    @Test
    void membersOfGameTypesNamespacesAndBuiltins() {
        Completion.Result mob = complete("""
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        mob.|
                        return Bt.Check(() => true);
                    }
                }
                """, TestDeclarations.AI);
        assertTrue(mob.member());
        List<String> names = labels(mob);
        assertTrue(names.containsAll(List.of("Attack", "Health", "Idle", "Command", "Hurt", "Sense")), names.toString());
        assertFalse(names.contains("on"), "イベントは名前で出る（on の関数はない）");
        assertFalse(names.contains("Main") || names.contains("if"), "項目だけ");
        assertEquals("Entity", item(mob, "Health").owner(), "親の型の項目は宣言した型の名前で引く");
        assertEquals("Mob.Attack", item(mob, "Attack").qualified());
        assertEquals(ItemKind.METHOD, item(mob, "Attack").kind());
        assertEquals(ItemKind.PROPERTY, item(mob, "Health").kind());
        assertEquals(ItemKind.EVENT, item(mob, "Command").kind());
        assertEquals("Mob.Command", item(mob, "Command").qualified());

        Completion.Result ns = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        Http.G|
                    }
                }
                """, TestDeclarations.COMPUTER);
        assertEquals(List.of("Get"), labels(ns));
        assertEquals("Http.Get", ns.items().get(0).qualified());
        assertEquals(new Span(87, 88), ns.replace(), "置き換えるのは入力中の語");

        Completion.Result str = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        var s = "x";
                        var n = s.|;
                    }
                }
                """, TestDeclarations.COMPUTER);
        assertTrue(labels(str).containsAll(List.of("Length", "Contains", "Split", "Trim")), labels(str).toString());

        Completion.Result arr = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        int[] xs = [1, 2];
                        xs.|
                    }
                }
                """, TestDeclarations.COMPUTER);
        assertTrue(labels(arr).containsAll(List.of("Length", "Contains", "ToList")), labels(arr).toString());
        assertFalse(labels(arr).contains("Add"), "配列は大きさを変えられない");

        Completion.Result list = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        List<int> xs = [1, 2];
                        xs.|
                    }
                }
                """, TestDeclarations.COMPUTER);
        assertTrue(labels(list).containsAll(List.of("Count", "Add", "ConvertAll", "FindAll", "RemoveAt")), labels(list).toString());
        // LINQ（PC-6c）: 配列・List・並びに出る。ThenBy は OrderBy の結果だけ
        assertTrue(labels(list).containsAll(List.of("Where", "Select", "OrderBy", "Sum", "FirstOrDefault", "ToDictionary")), labels(list).toString());
        assertTrue(labels(arr).containsAll(List.of("Where", "Select", "Max", "Reverse")), labels(arr).toString());
        assertFalse(labels(list).contains("ThenBy"));
        Completion.Result ordered = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        List<int> xs = [1, 2];
                        var o = xs.OrderBy(x => x);
                        o.|
                    }
                }
                """, TestDeclarations.COMPUTER);
        assertTrue(labels(ordered).containsAll(List.of("ThenBy", "ThenByDescending", "Where", "First")), labels(ordered).toString());
        assertEquals("observe Func<Func<int, bool>, IEnumerable<int>>", item(ordered, "Where").detail());

        Completion.Result dict = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        Dictionary<string, int> d = new();
                        d.|
                    }
                }
                """, TestDeclarations.COMPUTER);
        assertTrue(labels(dict).containsAll(List.of("Count", "ContainsKey", "Keys", "Values", "Remove")), labels(dict).toString());

        Completion.Result obj = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        RedstoneChanged += async (side, power) => {
                            var res = await Http.Get("u");
                            Console.WriteLine(res.|);
                        };
                    }
                }
                """, TestDeclarations.COMPUTER);
        assertEquals(List.of("Body", "Error", "Ok", "Status", "ToString"), labels(obj)); // record は ToString() を持つ（PC-6d）
        assertEquals("int", item(obj, "Status").detail());

        Completion.Result optional = complete("""
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        Entity? e = pick();
                        var h = e?.|;
                        return Bt.Check(() => true);
                    }
                }
                """, TestDeclarations.AI);
        assertEquals(List.of("Health"), labels(optional), "?. の後は null を外した型の項目");
    }

    // ==========================================
    // 候補を出さない位置
    // ==========================================

    @Test
    void noCandidatesInsideStringsCommentsAndNumbers() {
        for (String src : List.of(
                "public class Program : ComputerScript {\npublic override void Main() {\n    Console.WriteLine(\"ab|c\");\n}\n}\n",
                "public class Program : ComputerScript {\npublic override void Main() {\n    // co|mment\n}\n}\n",
                "public class Program : ComputerScript {\npublic override void Main() {\n    /* blo|ck */\n}\n}\n",
                "public class Program : ComputerScript {\npublic override void Main() {\n    var x = 1.|\n}\n}\n",
                "public class Program : ComputerScript {\npublic override void Main() {\n    var x = 12|3;\n}\n}\n",
                "public class Program : ComputerScript {\npublic override void Main() {\n    var s = $\"a{1}b|c\";\n}\n}\n")) {
            assertEquals(List.of(), labels(complete(src, TestDeclarations.COMPUTER)), src);
        }
        // 補間の {…} の中は式
        Completion.Result interp = complete("public class Program : ComputerScript {\npublic override void Main() {\n    int n = 1;\n    var s = $\"a{|}\";\n}\n}\n", TestDeclarations.COMPUTER);
        assertTrue(labels(interp).contains("n"), labels(interp).toString());
    }

    @Test
    void outsideCheckedCodeFallsBackToTopLevelNames() {
        // 型を書く位置（検査が名前の式として届かない）
        Completion.Result r = complete("""
                public class Program : ComputerScript {
                    public override void Main() {
                        Ht| x = null;
                    }
                }
                """, TestDeclarations.COMPUTER);
        assertTrue(labels(r).contains("HttpResponse"), labels(r).toString());
        assertTrue(labels(r).contains("Http"));
    }

    // ==========================================
    // 説明
    // ==========================================

    @Test
    void hoverShowsTypesAndLedgerNames() {
        String src = """
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        Entity? e = pick();
                        var h = mob.Health;
                        Console.WriteLine("x");
                        return Bt.Run(() => mob.Attack(mob));
                    }
                }
                """;
        Source s = Source.of(src);
        Hover.Info health = Hover.at(s, src.indexOf("Health") + 2, TestDeclarations.AI);
        assertEquals("Entity.Health", health.qualified());
        assertEquals("double", health.type());
        Hover.Info attack = Hover.at(s, src.indexOf("Attack"), TestDeclarations.AI);
        assertEquals("Mob.Attack", attack.qualified());
        assertTrue(attack.type().startsWith("Act ("), attack.type());
        Hover.Info local = Hover.at(s, src.indexOf("e = ") , TestDeclarations.AI);
        assertEquals("LOCAL", local.kind());
        assertEquals("Entity?", local.type());
        assertNull(local.qualified());
        Hover.Info console = Hover.at(s, src.indexOf("Console"), TestDeclarations.AI);
        assertEquals("Console", console.qualified());
        assertEquals("GLOBAL", console.kind());
        assertNull(Hover.at(s, src.indexOf("\"x\""), TestDeclarations.AI), "名前でなければ null");

        // LINQ（PC-6c）: 選んだ型で示す
        String linq = """
                public class Program : ComputerScript {
                    public override void Main() {
                        List<int> xs = [1, 2];
                        var q = xs.Where(x => x > 1).OrderBy(x => -x);
                        var m = q.Max();
                    }
                }
                """;
        Source ls = Source.of(linq);
        assertEquals("IOrderedEnumerable<int>", Hover.at(ls, linq.indexOf("q ="), TestDeclarations.COMPUTER).type());
        assertEquals("int", Hover.at(ls, linq.indexOf("m ="), TestDeclarations.COMPUTER).type());
        assertEquals("observe Func<Func<int, bool>, IEnumerable<int>>", Hover.at(ls, linq.indexOf("Where"), TestDeclarations.COMPUTER).type());
    }

    // ==========================================
    // 位置（Monaco と同じ規約）
    // ==========================================

    /** 試験の側で別に書いた位置の計算（改行は CRLF・CR・LF のどれも 1 つ、列は UTF-16）。 */
    private static int[] oracle(String text, int offset) {
        int line = 1;
        int lineStart = 0;
        for (int i = 0; i < offset; i++) {
            char c = text.charAt(i);
            if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                if (i + 1 < offset) {
                    i++;
                    line++;
                    lineStart = i + 1;
                }
                continue;
            }
            if (c == '\n' || c == '\r') {
                line++;
                lineStart = i + 1;
            }
        }
        return new int[]{line, offset - lineStart + 1};
    }

    @Test
    void diagnosticPositionsUseMonacoConventions() {
        String src = "public class Program : ComputerScript {\npublic override void Main() {\r\n    var 名前 = \"😀😀\"; undeclaredName = 1;\r    int y = 2\n    Console.WriteLine(名前 + y);\n}\n}\n";
        LunexScript.Analysis a = LunexScript.analyze(src, TestDeclarations.COMPUTER);
        Source s = a.syntax().source();
        Map<String, Ranges.Range> byCode = a.diagnostics().stream()
                .collect(Collectors.toMap(d -> d.code().id(), d -> Ranges.display(s, d.span()), (x, y) -> x));
        // 3 行目: "    var 名前 = \"😀😀\"; " は 4+4+2+3+6+2 = 21 単位（絵文字は 2 単位ずつ）なので、名前は 22 列目から
        Ranges.Range undeclared = byCode.get("assign_to_undeclared");
        assertNotNull(undeclared, byCode.toString());
        assertEquals(3, undeclared.start().line());
        assertEquals(22, undeclared.start().column());
        assertEquals(22 + "undeclaredName".length(), undeclared.end().column());
        // CR だけの改行の後の 4 行目。; の抜けは行末の 1 文字（2）に広げる
        Ranges.Range semicolon = byCode.get("expected");
        assertNotNull(semicolon, byCode.toString());
        assertEquals(4, semicolon.start().line());
        assertEquals(13, semicolon.start().column());
        assertEquals(14, semicolon.end().column());
        for (Diagnostic d : a.diagnostics()) {
            for (int off : new int[]{d.span().start(), d.span().end()}) {
                Source.Position p = s.position(off);
                assertArrayEquals(oracle(src, off), new int[]{p.line(), p.column()}, d.toString());
                assertEquals(off, s.offset(p.line(), p.column()), "行・列 → 添字の往復");
            }
        }
    }

    @Test
    void zeroLengthRangesWidenToAVisibleCharacter() {
        Source s = Source.of("ab\n😀\nc");
        assertRange(Ranges.display(s, new Span(0, 0)), 1, 1, 1, 2);   // 右の文字
        assertRange(Ranges.display(s, new Span(2, 2)), 1, 2, 1, 3);   // 行末は左の文字
        assertRange(Ranges.display(s, new Span(3, 3)), 2, 1, 2, 3);   // 絵文字は 2 単位まとめて
        assertRange(Ranges.display(s, new Span(5, 5)), 2, 1, 2, 3);
        assertRange(Ranges.display(s, new Span(7, 7)), 3, 1, 3, 2);   // ファイルの末尾
        Source empty = Source.of("");
        assertRange(Ranges.display(empty, new Span(0, 0)), 1, 1, 1, 1);
    }

    private static void assertRange(Ranges.Range r, int sl, int sc, int el, int ec) {
        assertArrayEquals(new int[]{sl, sc, el, ec}, new int[]{r.start().line(), r.start().column(), r.end().line(), r.end().column()}, r.toString());
    }

    // ==========================================
    // 壊れた入力
    // ==========================================

    @Test
    void everyPositionOfTheDocExamplesIsSafe() throws IOException {
        int checked = 0;
        for (ScriptTestSupport.DocExample ex : ScriptTestSupport.docExamples()) {
            Declarations decls = LedgerDeclarations.forExample(ex.code());
            Source s = Source.of(ex.code());
            for (int off = 0; off <= ex.code().length(); off++) {
                Completion.Result r = Completion.complete(s, off, decls);
                assertTrue(r.replace().start() <= off && off <= r.replace().end(), ex + "@" + off);
                Hover.at(s, Math.min(off, Math.max(0, ex.code().length() - 1)), decls);
                checked++;
            }
        }
        assertTrue(checked > 500, "位置の数 " + checked);
    }

    @Test
    void truncatedAndMutatedInputsAreSafe() throws IOException {
        Random random = new Random(4);
        List<String> inputs = new ArrayList<>();
        for (ScriptTestSupport.DocExample ex : ScriptTestSupport.docExamples()) {
            String code = ex.code();
            for (int i = 0; i < 60; i++) {
                int cut = random.nextInt(code.length() + 1);
                inputs.add(code.substring(0, cut));
                StringBuilder sb = new StringBuilder(code);
                int at = random.nextInt(sb.length());
                sb.insert(at, "{}()\".;=>?[]$".charAt(random.nextInt(13)));
                inputs.add(sb.toString());
            }
        }
        for (String in : inputs) {
            Source s = Source.of(in);
            Declarations decls = LedgerDeclarations.forExample(in);
            for (int k = 0; k < 5; k++) {
                int off = random.nextInt(in.length() + 1);
                Completion.complete(s, off, decls);
                if (!in.isEmpty()) Hover.at(s, Math.min(off, in.length() - 1), decls);
            }
        }
    }
}
