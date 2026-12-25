package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.edit.BlockDrop;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockRoots;
import com.nishiyu.lunex.script.lang.edit.BlockShape;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.RootLayout;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.types.Declarations;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ブロックの面の規則（PI-0。DESIGN_PLAN.md B §8.6）: 形の分類、根の鍵、自動の並べ方、離したときの判定。
 */
class ScriptBlockSurfaceTest {

    /** 解析した 1 つの版。 */
    private record Page(String text, BlockTree tree, LunexScript.Analysis analysis, BlockView.View view, BlockDrop drop) {
        static Page of(String src, Declarations decls) {
            LunexScript.Analysis a = LunexScript.analyze(src, decls);
            assertFalse(a.syntax().hasErrors(), () -> a.diagnostics().toString());
            BlockTree t = BlockTree.of(a.syntax());
            BlockView.View v = BlockView.build(t, a.check());
            return new Page(src, t, a, v, new BlockDrop(t, a.check(), v, decls));
        }

        /** ちょうど {@code fragment} と書いた式・文の ID（{@code n} 番目。範囲が同じなら外側のもの）。 */
        int node(String fragment, int n) {
            int seen = 0;
            Span last = null;
            for (int i = 0; i < tree.size(); i++) {
                Span s = tree.node(i).span();
                if (!text.substring(s.start(), s.end()).equals(fragment) || s.equals(last)) continue;
                last = s;
                if (seen++ == n) return i;
            }
            throw new AssertionError("ノードがない: " + fragment + " #" + n);
        }

        int node(String fragment) {
            return node(fragment, 0);
        }

        /** 文 {@code statement} を並べたリスト。 */
        String gap(String statement) {
            return tree.listOf((Ast.Stmt) tree.node(node(statement))).ref();
        }
    }

    private static final Declarations COMPUTER = LedgerDeclarations.of(HostKind.COMPUTER);
    private static final String HEAD = "public class Program : ComputerScript {\n    public override void Main() {\n";

    private static Page main(String body) {
        return Page.of(HEAD + body.indent(8) + "    }\n}\n", COMPUTER);
    }

    // ==========================================
    // 形
    // ==========================================

    @Test
    void shapesFollowTheSyntaxAndTheCheckedType() {
        Page p = Page.of("""
                public class Program : ComputerScript {
                    int count = 0;

                    record Spot(int X, int Z) {
                        public int Sum() => X + Z;
                    }

                    enum State { Idle, Busy }

                    bool Ready(int x) => x > 0;

                    public override void Main() {
                        Tick += () => {
                            count++;
                        };
                        if (Ready(count) && true) {
                            Console.WriteLine(count);
                        }
                        void Inner() {
                        }
                        bool? maybe = null;
                        var ok = maybe ?? false;
                        object? any = count;
                        if (any is int n) Inner();
                    }
                }
                """.replace("object? any = count;\n        if (any is int n) Inner();", "if (count is > 0) Inner();"), COMPUTER);
        assertFalse(p.analysis().hasErrors(), () -> p.analysis().diagnostics().toString());
        Map<Integer, BlockView.View> views = new HashMap<>();
        index(p.view(), views);
        assertEquals(BlockShape.C, p.view().shape(), "一番外側");
        assertEquals(BlockShape.HAT, views.get(find(p, Ast.FunctionDecl.class, "Main")).shape(), "入口");
        assertEquals(BlockShape.HAT, views.get(find(p, Ast.FunctionDecl.class, "Ready")).shape(), "式の本体のメソッドも根はハット");
        assertEquals(BlockShape.C, views.get(find(p, Ast.FunctionDecl.class, "Inner")).shape(), "中の関数");
        assertEquals(BlockShape.STATEMENT, views.get(find(p, Ast.FunctionDecl.class, "Sum")).shape(), "record のメソッドは根でない");
        assertEquals(BlockShape.STATEMENT, views.get(p.node("int count = 0;")).shape());
        assertEquals(BlockShape.STATEMENT, views.get(p.node("enum State { Idle, Busy }")).shape());
        assertEquals(BlockShape.C, views.get(find(p, Ast.RecordDecl.class, "Spot")).shape(), "本体のある record");
        int event = p.tree().id(first(p, Ast.ExprStmt.class));
        assertEquals("event", views.get(event).category());
        assertEquals(BlockShape.C, views.get(event).shape(), "イベントの登録は C 字");
        assertEquals(BlockShape.C, views.get(p.tree().id(first(p, Ast.If.class))).shape());
        assertEquals(BlockShape.STATEMENT, views.get(p.node("Console.WriteLine(count);")).shape());
        assertEquals(BlockShape.BOOLEAN, views.get(p.node("Ready(count)")).shape());
        assertEquals(BlockShape.BOOLEAN, views.get(p.node("Ready(count) && true")).shape());
        assertEquals(BlockShape.VALUE, views.get(p.node("maybe", 1)).shape(), "bool? は値");
        assertEquals(BlockShape.BOOLEAN, views.get(p.node("maybe ?? false")).shape());
        assertEquals(BlockShape.PATTERN, views.get(p.node("> 0")).shape());
        // 型検査をしなければ、文字で分かるものだけ
        Map<Integer, BlockView.View> unchecked = new HashMap<>();
        index(BlockView.build(p.tree(), null), unchecked);
        assertEquals(BlockShape.BOOLEAN, unchecked.get(p.node("true")).shape());
        assertEquals(BlockShape.VALUE, unchecked.get(p.node("Ready(count)")).shape());
    }

    private static void index(BlockView.View v, Map<Integer, BlockView.View> out) {
        out.put(v.id(), v);
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                if (p instanceof BlockView.Slot s && s.child() != null) index(s.child(), out);
                else if (p instanceof BlockView.Body b) b.items().forEach(i -> index(i, out));
            }
        }
    }

    private static <T extends Ast.Node> T first(Page p, Class<T> type) {
        for (int i = 0; i < p.tree().size(); i++) if (type.isInstance(p.tree().node(i))) return type.cast(p.tree().node(i));
        throw new AssertionError(type.getSimpleName());
    }

    private static int find(Page p, Class<? extends Ast.Node> type, String name) {
        for (int i = 0; i < p.tree().size(); i++) {
            Ast.Node n = p.tree().node(i);
            Ast.Ident id = n instanceof Ast.FunctionDecl f ? f.name : n instanceof Ast.RecordDecl r ? r.name : null;
            if (type.isInstance(n) && id != null && id.name.equals(name)) return i;
        }
        throw new AssertionError(name);
    }

    // ==========================================
    // 根の鍵
    // ==========================================

    private static List<String> keys(String src) {
        return BlockRoots.of(Page.of(src, COMPUTER).tree()).stream().map(BlockRoots.Root::key).toList();
    }

    @Test
    void rootKeysNameTheMembersAndIgnoreFormatting() {
        String src = """
                using System;
                public class Program : ComputerScript {
                    int a = 1, b = 2;
                    enum State { Idle }
                    record Spot(int X);
                    void Put(Dictionary<string,int>   map, int[] xs) { }
                    public override void Main() { }
                    int Twice(int x) => x * 2;
                    int Twice(int x) => x;
                }
                """;
        List<String> expected = List.of("field:a,b", "enum:State", "record:Spot", "method:Put(Dictionary<string,int>,int[])", "method:Main()",
                "method:Twice(int)", "method:Twice(int)#2");
        assertEquals(expected, keys(src));
        assertEquals(expected, keys(ScriptTestSupport.format(src)), "書式化しても同じ鍵");
        List<BlockRoots.Root> roots = BlockRoots.of(Page.of(src, COMPUTER).tree());
        assertEquals(List.of("method:Main()"), roots.stream().filter(BlockRoots.Root::entry).map(BlockRoots.Root::key).toList());
        // クラスの外の誤った宣言も、面から消えない
        assertEquals(List.of("method:Main()", "class:Other"),
                keys("public class Program : ComputerScript {\n    public override void Main() {\n    }\n}\nclass Other {\n    int x = 0;\n}\n"));
        assertEquals(List.of("method:Lone()"), keys("void Lone() {\n}\n"), "クラスのない文字");
    }

    /** 乱数の操作で、根の対応がいつも同じ中身の根を結ぶこと（中身に印を書いて、鍵とは別に確かめる）。 */
    @Test
    void operationsMapEveryRootToTheSameContent() {
        Random rnd = new Random(20261222);
        int moved = 0;
        for (int round = 0; round < 60; round++) {
            StringBuilder sb = new StringBuilder("public class Program : ComputerScript {\n");
            int n = 2 + rnd.nextInt(5);
            for (int i = 0; i < n; i++) {
                String name = "f" + rnd.nextInt(3); // 同じ名前（同じ鍵）が重なる
                sb.append("    void ").append(name).append("() {\n        Console.WriteLine(\"mark").append(i).append("\");\n    }\n\n");
            }
            sb.append("    public override void Main() {\n        Console.WriteLine(\"main\");\n    }\n}\n");
            String src = sb.toString();
            for (int step = 0; step < 6; step++) {
                BlockTree before = Page.of(src, COMPUTER).tree();
                BlockTree.StmtList members = BlockRoots.members(before);
                int size = members.items().size();
                int pick = rnd.nextInt(size);
                BlockEdit.Op op = switch (rnd.nextInt(4)) {
                    case 0 -> new BlockEdit.Insert(members.ref(), rnd.nextInt(size + 1), "void f" + rnd.nextInt(3) + "() {\n    Console.WriteLine(\"new" + round + "_" + step + "\");\n}");
                    case 1 -> new BlockEdit.Delete(before.id(members.items().get(pick)));
                    case 2 -> new BlockEdit.Move(before.id(members.items().get(pick)), members.ref(), rnd.nextInt(size + 1));
                    default -> new BlockEdit.Replace(before.id(((Ast.FunctionDecl) members.items().get(pick)).name), "f" + rnd.nextInt(3));
                };
                BlockEdit.Result r = BlockEdit.apply(before, op);
                assertTrue(r.ok(), r.reason());
                BlockTree after = Page.of(r.text(), COMPUTER).tree();
                BlockRoots.Change c = BlockRoots.change(before, after, op);
                Map<String, String> marksBefore = marks(before);
                Map<String, String> marksAfter = marks(after);
                for (Map.Entry<String, String> e : marksBefore.entrySet()) {
                    String now = c.match().get(e.getKey());
                    String expected = marksAfter.entrySet().stream().filter(x -> x.getValue().equals(e.getValue())).map(Map.Entry::getKey).findFirst().orElse(null);
                    assertEquals(expected, now, () -> op + "\n" + r.text());
                    if (now != null && !now.equals(e.getKey())) moved++;
                }
                assertEquals(op instanceof BlockEdit.Insert ? 1 : 0, c.added().size(), op.toString());
                src = r.text();
                if (BlockRoots.of(after).isEmpty()) break;
            }
        }
        assertTrue(moved > 20, "鍵が変わった根の数 " + moved);
    }

    private static Map<String, String> marks(BlockTree t) {
        Map<String, String> out = new TreeMap<>();
        for (BlockRoots.Root r : BlockRoots.of(t)) {
            Span s = t.node(r.node()).span();
            String text = t.source().text().substring(s.start(), s.end());
            out.put(r.key(), text.substring(text.indexOf('{')));
        }
        return out;
    }

    // ==========================================
    // 並べ方
    // ==========================================

    private static List<RootLayout.Item> items(Page p) {
        return RootLayout.items(BlockRoots.of(p.tree()), p.view(), RootLayout.ESTIMATE);
    }

    @Test
    void automaticLayoutIsOneLeftAlignedColumnDecidedByTheText() throws Exception {
        for (ScriptTestSupport.DocExample ex : ScriptTestSupport.docExamples()) {
            Page p = Page.of(ex.code(), LedgerDeclarations.forExample(ex.code()));
            List<RootLayout.Item> items = items(p);
            RootLayout layout = RootLayout.arrange(items);
            int y = RootLayout.TOP;
            for (RootLayout.Item i : items) {
                assertEquals(new RootLayout.Point(RootLayout.LEFT, y), layout.at(i.key()), i.key());
                assertTrue(i.height() >= RootLayout.ROW, i.key());
                y += i.height() + RootLayout.GAP;
            }
            assertEquals(items.size(), layout.keys().size());
            assertEquals(layout, RootLayout.arrange(items(Page.of(ex.code(), LedgerDeclarations.forExample(ex.code())))), "同じ文字なら同じ配置");
        }
    }

    @Test
    void newRootsGoBelowTheLowestRootAndGoneRootsAreForgotten() {
        List<RootLayout.Item> two = List.of(new RootLayout.Item("a", 10), new RootLayout.Item("b", 20));
        RootLayout moved = RootLayout.arrange(two).with("a", new RootLayout.Point(500, 900)).with("b", new RootLayout.Point(-300, -50));
        RootLayout next = moved.settle(List.of(new RootLayout.Item("c", 30), new RootLayout.Item("a", 10), new RootLayout.Item("d", 5)));
        assertEquals(new RootLayout.Point(500, 900), next.at("a"), "ある根は動かない");
        assertNull(next.at("b"));
        assertEquals(new RootLayout.Point(RootLayout.LEFT, 910 + RootLayout.GAP), next.at("c"));
        assertEquals(new RootLayout.Point(RootLayout.LEFT, 940 + 2 * RootLayout.GAP), next.at("d"), "ソースの順");
        assertEquals(new RootLayout.Point(RootLayout.LIMIT, -RootLayout.LIMIT), new RootLayout.Point(Integer.MAX_VALUE, Integer.MIN_VALUE));
    }

    // ==========================================
    // 離したときの判定
    // ==========================================

    private static final BlockDrop.Canvas CANVAS = new BlockDrop.Canvas(300, 40);

    private static String edited(BlockDrop.Outcome o) {
        return assertInstanceOf(BlockDrop.Edit.class, o, o.toString()).text();
    }

    private static String refused(BlockDrop.Outcome o) {
        return assertInstanceOf(BlockDrop.Refuse.class, o, o.toString()).reason();
    }

    @Test
    void blocksDroppedOnAConnectionAreMovedOrInserted() {
        Page p = main("Console.WriteLine(\"a\");\nif (true) {\n    Console.WriteLine(\"b\");\n}");
        String body = p.gap("Console.WriteLine(\"a\");");
        String then = p.gap("Console.WriteLine(\"b\");");
        String moved = edited(p.drop().judge(new BlockDrop.Existing(p.node("Console.WriteLine(\"a\");")), new BlockDrop.Gap(then, 1)));
        assertEquals(main("if (true) {\n    Console.WriteLine(\"b\");\n    Console.WriteLine(\"a\");\n}").text(), moved);
        String added = edited(p.drop().judge(new BlockDrop.Code("int x = 0;", null), new BlockDrop.Gap(body, 0)));
        assertTrue(added.contains("    int x = 0;\n        Console.WriteLine(\"a\");"), added);
        int ifNode = p.tree().id(first(p, Ast.If.class));
        assertEquals(BlockEdit.BAD_TARGET, refused(p.drop().judge(new BlockDrop.Existing(ifNode), new BlockDrop.Gap(then, 0))), "自分の中");
        assertEquals(BlockEdit.SYNTAX, refused(p.drop().judge(new BlockDrop.Code("break;", null), new BlockDrop.Gap(body, 0))), "ループの外の break");
        assertEquals(BlockDrop.WRONG_PLACE, refused(p.drop().judge(new BlockDrop.Code(null, "0"), new BlockDrop.Gap(body, 0))));
        // Task の API は、待てない所（ここの Main は async でない）では await を付けない（PK-1。付く所は ScriptBlockCaptionTest）
        assertFalse(edited(p.drop().judge(new BlockDrop.Code("Http.Get(\"u\");", null, true), new BlockDrop.Gap(body, 0))).contains("await"));
        assertEquals(BlockDrop.WRONG_PLACE, refused(p.drop().judge(new BlockDrop.Existing(p.node("\"a\"")), new BlockDrop.Gap(body, 0))));
        assertEquals(BlockDrop.WRONG_PLACE, refused(p.drop().judge(new BlockDrop.Existing(ifNode), new BlockDrop.Slot(p.node("\"a\"")))));
        assertEquals(BlockEdit.UNKNOWN_LIST, refused(p.drop().judge(new BlockDrop.Code("int x = 0;", null), new BlockDrop.Gap("99:body", 0))));
        assertEquals(BlockEdit.UNKNOWN_NODE, refused(p.drop().judge(new BlockDrop.Existing(9999), CANVAS)));
    }

    @Test
    void statementsAndExpressionsDroppedOnNothingVanish() {
        Page p = main("int n = 5 + 2;\nstring s = \"x\";\nif (n > 3) {\n    Console.WriteLine(s);\n}\nreturn;");
        BlockDrop.Vanish stmt = assertInstanceOf(BlockDrop.Vanish.class, p.drop().judge(new BlockDrop.Existing(p.node("Console.WriteLine(s);")), CANVAS));
        assertEquals(main("int n = 5 + 2;\nstring s = \"x\";\nif (n > 3) {}\nreturn;").text(), stmt.text());
        // C# の欄は空にできないので、取り去った式の型の簡単な値が残る
        for (String[] c : new String[][]{{"5 + 2", "int n = 0;"}, {"5", "int n = 0 + 2;"}, {"\"x\"", "string s = \"\";"}, {"n > 3", "if (false) {"}}) {
            BlockDrop.Vanish v = assertInstanceOf(BlockDrop.Vanish.class, p.drop().judge(new BlockDrop.Existing(p.node(c[0])), CANVAS), c[0]);
            assertTrue(v.text().contains(c[1]), v.text());
        }
        // パレットからは何も作らない
        for (BlockDrop.Dragged d : List.of(new BlockDrop.Code("Console.WriteLine(\"\");", null), new BlockDrop.Code(null, "0"),
                new BlockDrop.Code("var data = 0;", null), new BlockDrop.Code("if (true) {\n}", null), new BlockDrop.Code("break;", null))) {
            BlockDrop.Vanish v = assertInstanceOf(BlockDrop.Vanish.class, p.drop().judge(d, CANVAS), d.toString());
            assertNull(v.text());
        }
        // 札を何もない所で離しても、宣言は消えない
        int badge = p.tree().id(((Ast.VarDecl) p.tree().node(p.node("int n = 5 + 2;"))).declarators.get(0).name);
        assertNull(assertInstanceOf(BlockDrop.Vanish.class, p.drop().judge(new BlockDrop.Badge(badge), CANVAS)).text());
        // もう簡単な値なら、取り去れない
        Page zero = main("int n = 0;");
        assertEquals(BlockDrop.NEEDED, refused(zero.drop().judge(new BlockDrop.Existing(zero.node("0")), CANVAS)));
        // 代わりの値がない欄
        Page inferred = main("int[] xs = [1];\nforeach (var x in xs) {\n}\nxs[0] = 2;");
        assertEquals(BlockDrop.NEEDED, refused(inferred.drop().judge(new BlockDrop.Existing(inferred.node("xs[0]")), CANVAS)));
    }

    @Test
    void rootsDroppedOnNothingOnlyMove() {
        Page p = Page.of("using System;\npublic class Program : ComputerScript {\n    int count = 0;\n\n    public override void Main() {\n    }\n}\n", COMPUTER);
        for (BlockRoots.Root r : BlockRoots.of(p.tree())) {
            BlockDrop.Place place = assertInstanceOf(BlockDrop.Place.class, p.drop().judge(new BlockDrop.Existing(r.node()), CANVAS));
            assertEquals(new BlockDrop.Place(r.key(), new RootLayout.Point(300, 40)), place);
        }
        assertEquals(BlockDrop.NOT_MOVABLE, refused(p.drop().judge(new BlockDrop.Existing(0), CANVAS)));
        assertEquals(BlockDrop.NOT_MOVABLE, refused(p.drop().judge(new BlockDrop.Existing(p.tree().id(p.tree().program().classDecl())), CANVAS)));
        assertEquals(BlockDrop.NOT_MOVABLE, refused(p.drop().judge(new BlockDrop.Existing(p.node("using System;")), CANVAS)));
    }

    @Test
    void methodsAndFieldsDroppedOnNothingBecomeNewRootsAtTheEnd() {
        Page p = Page.of("""
                public class Program : ComputerScript {
                    void helper() {
                    }

                    public override void Main() {
                        int Inner(int x) {
                            return x;
                        }
                        Console.WriteLine(Inner(1));
                    }
                }
                """, COMPUTER);
        Map<String, String> made = new TreeMap<>();
        for (String code : List.of("void helper() {\n}", "int count = 0;", "const int LIMIT = 10;", "record Point(int X, int Y);")) {
            BlockDrop.NewRoot n = assertInstanceOf(BlockDrop.NewRoot.class, p.drop().judge(new BlockDrop.Code(code, null), CANVAS), code);
            assertEquals(new RootLayout.Point(300, 40), n.at());
            Page after = Page.of(n.text(), COMPUTER);
            assertFalse(after.analysis().hasErrors(), () -> n.text() + after.analysis().diagnostics());
            List<BlockRoots.Root> roots = BlockRoots.of(after.tree());
            made.put(code, roots.get(roots.size() - 1).key());
            assertEquals(List.of(roots.get(roots.size() - 1).key()), BlockRoots.change(p.tree(), after.tree(), n.op()).added());
        }
        assertEquals("method:helper2()", made.get("void helper() {\n}"), "使われている名前には番号を付ける");
        assertEquals("field:count", made.get("int count = 0;"));
        assertEquals("field:LIMIT", made.get("const int LIMIT = 10;"));
        assertEquals("record:Point", made.get("record Point(int X, int Y);"));
        // メソッドの中の関数は、クラスのメソッドになる（中の変数の宣言は文なので消える）
        BlockDrop.NewRoot out = assertInstanceOf(BlockDrop.NewRoot.class, p.drop().judge(new BlockDrop.Existing(find(p, Ast.FunctionDecl.class, "Inner")), CANVAS));
        assertFalse(Page.of(out.text(), COMPUTER).analysis().hasErrors(), out.text());
        assertEquals(List.of("method:helper()", "method:Main()", "method:Inner(int)"), keys(out.text()));
    }

    @Test
    void slotsRefuseValuesWhoseTypeDoesNotFit() {
        Page p = main("""
                int n = 1;
                double d = 2.0;
                bool b = n > 0;
                if (b) {
                    Console.WriteLine(Math.Floor(d));
                }
                var any = 3;
                for (int i = 0; i < 3; i++) {
                    n = n + i;
                }
                for (int i = 0; i < 4; i++) {
                    d = n - 7;
                }
                """);
        assertFalse(p.analysis().hasErrors(), () -> p.analysis().diagnostics().toString());
        int intSlot = p.node("1");
        assertTrue(edited(p.drop().judge(new BlockDrop.Code(null, "42"), new BlockDrop.Slot(intSlot))).contains("int n = 42;"));
        for (String bad : List.of("\"a\"", "1.5", "true", "null")) {
            assertEquals(BlockDrop.TYPE_MISMATCH, refused(p.drop().judge(new BlockDrop.Code(null, bad), new BlockDrop.Slot(intSlot))), bad);
        }
        assertTrue(edited(p.drop().judge(new BlockDrop.Code(null, "7"), new BlockDrop.Slot(p.node("2.0")))).contains("double d = 7;"), "int は double にはまる");
        assertEquals(BlockDrop.TYPE_MISMATCH, refused(p.drop().judge(new BlockDrop.Code(null, "0"), new BlockDrop.Slot(p.node("b", 1)))), "if に数");
        assertEquals(BlockDrop.TYPE_MISMATCH, refused(p.drop().judge(new BlockDrop.Code(null, "\"a\""), new BlockDrop.Slot(p.node("d", 1)))), "引数");
        assertEquals(BlockDrop.TYPE_MISMATCH, refused(p.drop().judge(new BlockDrop.Code(null, "true"), new BlockDrop.Slot(p.node("i", 3)))), "演算の途中");
        // 型を決めない欄には何でもはまる。ほかの文への影響は診断で見せる
        assertTrue(edited(p.drop().judge(new BlockDrop.Code(null, "\"s\""), new BlockDrop.Slot(p.node("3")))).contains("var any = \"s\";"));
        // 後で埋める名前を含むパレットの式は置ける
        assertTrue(edited(p.drop().judge(new BlockDrop.Code(null, "0 is > 0"), new BlockDrop.Slot(p.node("n > 0")))).contains("bool b = 0 is > 0;"));
        assertTrue(edited(p.drop().judge(new BlockDrop.Code(null, "value[^1]"), new BlockDrop.Slot(intSlot))).contains("int n = value[^1];"));
        // 名前の位置・パターンには置けない
        int name = p.tree().id(((Ast.VarDecl) p.tree().node(p.node("int n = 1;"))).declarators.get(0).name);
        assertEquals(BlockEdit.NOT_EDITABLE, refused(p.drop().judge(new BlockDrop.Code(null, "0"), new BlockDrop.Slot(name))));
    }

    @Test
    void badgesOnlyFitWhereTheVariableIsVisible() {
        Page p = main("""
                int n = 1;
                for (int i = 0; i < 3; i++) {
                    n = n + 5;
                }
                for (int i = 0; i < 4; i++) {
                    n = n - 7;
                }
                Console.WriteLine(9);
                int later = 2;
                string s = "a";
                """);
        List<Integer> loops = new ArrayList<>();
        Map<String, Integer> badge = new HashMap<>();
        for (int k = 0; k < p.tree().size(); k++) {
            if (p.tree().node(k) instanceof Ast.Declarator d) {
                if (d.name.name.equals("i")) loops.add(p.tree().id(d.name));
                else badge.put(d.name.name, p.tree().id(d.name));
            }
        }
        BlockDrop.Slot five = new BlockDrop.Slot(p.node("5"));
        BlockDrop.Slot seven = new BlockDrop.Slot(p.node("7"));
        assertTrue(edited(p.drop().judge(new BlockDrop.Badge(loops.get(0)), five)).contains("n = n + i;"));
        assertEquals(BlockDrop.OUT_OF_SCOPE, refused(p.drop().judge(new BlockDrop.Badge(loops.get(0)), seven)), "別のループの i");
        assertEquals(BlockDrop.OUT_OF_SCOPE, refused(p.drop().judge(new BlockDrop.Badge(loops.get(0)), new BlockDrop.Slot(p.node("9")))));
        assertEquals(BlockDrop.OUT_OF_SCOPE, refused(p.drop().judge(new BlockDrop.Badge(badge.get("later")), five)), "宣言より前");
        assertTrue(edited(p.drop().judge(new BlockDrop.Badge(badge.get("n")), seven)).contains("n = n - n;"));
        // クラスのフィールドを、同じ名前のローカル変数がある所に置くと、別の変数になってしまう
        Page f = Page.of("public class Program : ComputerScript {\n    int n = 1;\n\n    public override void Main() {\n        int n = 2;\n        Console.WriteLine(3);\n    }\n}\n", COMPUTER);
        int field = f.tree().id(((Ast.VarDecl) f.tree().node(f.node("int n = 1;"))).declarators.get(0).name);
        assertEquals(BlockDrop.SHADOWED, refused(f.drop().judge(new BlockDrop.Badge(field), new BlockDrop.Slot(f.node("3")))));
    }

    @Test
    void expressionsMoveBetweenSlotsAndLeaveASimpleValue() {
        Page p = main("int a = 1 + 2;\nint b = 7;\nbool c = a > b;\nstring s = \"x\";");
        assertEquals(main("int a = 0;\nint b = 1 + 2;\nbool c = a > b;\nstring s = \"x\";").text(),
                edited(p.drop().judge(new BlockDrop.Existing(p.node("1 + 2")), new BlockDrop.Slot(p.node("7")))));
        // 外側の欄へ運ぶと、外側ごと入れ替わる
        assertTrue(edited(p.drop().judge(new BlockDrop.Existing(p.node("2")), new BlockDrop.Slot(p.node("1 + 2")))).contains("int a = 2;"));
        assertEquals(BlockEdit.BAD_TARGET, refused(p.drop().judge(new BlockDrop.Existing(p.node("1 + 2")), new BlockDrop.Slot(p.node("2")))));
        assertEquals(p.text(), edited(p.drop().judge(new BlockDrop.Existing(p.node("7")), new BlockDrop.Slot(p.node("7")))), "元の場所");
        assertEquals(BlockDrop.TYPE_MISMATCH, refused(p.drop().judge(new BlockDrop.Existing(p.node("\"x\"")), new BlockDrop.Slot(p.node("7")))));
        // 演算の途中へ入れても、式の構造は変わらない
        Page q = main("int a = 1 + 2;\nint b = 3 * 4;");
        assertEquals(main("int a = 0;\nint b = (1 + 2) * 4;").text(),
                edited(q.drop().judge(new BlockDrop.Existing(q.node("1 + 2")), new BlockDrop.Slot(q.node("3")))));
    }

    @Test
    void errorsAlreadyInTheTextDoNotBlockADropThatFits() {
        // 前からある誤り（別の引数・別の文）があっても、合う値は置ける。前からの不一致を別の不一致に替えるのは拒む
        Page p = main("int x = \"a\";\nint y = Math.Max(1, \"b\");\nint z = 3;");
        assertTrue(p.analysis().hasErrors());
        assertTrue(edited(p.drop().judge(new BlockDrop.Code(null, "5"), new BlockDrop.Slot(p.node("1")))).contains("Math.Max(5, \"b\")"));
        assertTrue(edited(p.drop().judge(new BlockDrop.Code(null, "5"), new BlockDrop.Slot(p.node("\"a\"")))).contains("int x = 5;"));
        assertTrue(edited(p.drop().judge(new BlockDrop.Code(null, "5"), new BlockDrop.Slot(p.node("3")))).contains("int z = 5;"));
        assertEquals(BlockDrop.TYPE_MISMATCH, refused(p.drop().judge(new BlockDrop.Code(null, "true"), new BlockDrop.Slot(p.node("\"a\"")))));
    }

    /** 文書の例のすべての欄で、判定が型検査と一致する: 誤りのない例に値を置いて、はまるなら置いた文に誤りがなく、はまらないなら誤りが出る。 */
    @Test
    void theJudgementAgreesWithTheCheckerForEverySlotOfTheDocExamples() throws Exception {
        int fits = 0;
        int misfits = 0;
        for (ScriptTestSupport.DocExample ex : ScriptTestSupport.docExamples()) {
            Declarations decls = LedgerDeclarations.forExample(ex.code());
            Page p = Page.of(ex.code(), decls);
            if (p.analysis().hasErrors()) continue;
            Map<Integer, BlockView.View> views = new TreeMap<>();
            index(p.view(), views);
            for (BlockView.View v : views.values()) {
                if (v.statement() || v.shape() == BlockShape.PATTERN) continue;
                for (String code : List.of("0", "\"t\"", "true")) {
                    BlockDrop.Outcome o = p.drop().judge(new BlockDrop.Code(null, code), new BlockDrop.Slot(v.id()));
                    BlockEdit.Result r = BlockEdit.apply(p.tree(), new BlockEdit.Replace(v.id(), code));
                    if (!r.ok()) {
                        assertEquals(r.reason(), refused(o));
                        continue;
                    }
                    boolean clean = !LunexScript.analyze(r.text(), decls).hasErrors();
                    if (o instanceof BlockDrop.Edit e) {
                        assertEquals(r.text(), e.text());
                        fits++;
                    } else {
                        assertEquals(BlockDrop.TYPE_MISMATCH, refused(o));
                        assertFalse(clean, () -> "誤りがないのに拒んだ: " + code + " → " + p.text().substring(v.start(), v.end()) + "\n" + o);
                        misfits++;
                    }
                    if (clean) assertInstanceOf(BlockDrop.Edit.class, o);
                }
            }
        }
        assertTrue(fits > 100 && misfits > 100, fits + " / " + misfits);
    }
}
