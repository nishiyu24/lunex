package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.check.Symbol;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.AstDump;
import com.nishiyu.lunex.script.lang.syntax.Comment;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ブロック表示と操作（PL-5。DESIGN_PLAN.md B §8.1・§8.4）。
 * <ul>
 *   <li>表示: 文書の例のすべての文・式・コメントがブロックに現れ、黙って消えない。変数の札の範囲が型検査の名前解決と一致する</li>
 *   <li>往復: 文字 → ブロック → 文字で正規形が変わらない。操作の後の文字をもう一度処理しても変わらない（構造・コメントが一致）</li>
 *   <li>操作: 追加・削除・移動・置き換えが、コメントと一緒に、意図した位置に入る。構造を壊す文字は当てずに理由を返す</li>
 *   <li>乱数の操作列でも例外を出さず、結果はいつも構文が正しい正規形で、移動ではコメントが減らない</li>
 * </ul>
 */
class ScriptBlockTest {

    private static Parser.Result parse(String src) {
        return ScriptTestSupport.parseClean(src);
    }

    private static BlockTree tree(String src) {
        return BlockTree.of(parse(src));
    }

    private static BlockView.View view(String src, Declarations decls) {
        LunexScript.Analysis a = LunexScript.analyze(src, decls);
        return BlockView.build(BlockTree.of(a.syntax()), a.check());
    }

    /** ID → 種類の名前で探す（{@code n} 番目）。 */
    private static Ast.Node find(BlockTree t, Class<?> type, int n) {
        int seen = 0;
        for (int i = 0; i < t.size(); i++) {
            if (type.isInstance(t.node(i)) && seen++ == n) return t.node(i);
        }
        throw new AssertionError("no " + type.getSimpleName() + " #" + n);
    }

    private static String applyOk(String src, java.util.function.Function<BlockTree, BlockEdit.Op> op) {
        BlockTree t = tree(src);
        BlockEdit.Result r = BlockEdit.apply(t, op.apply(t));
        assertTrue(r.ok(), () -> r.reason() + ": " + r.detail());
        assertEquals(r.text(), ScriptTestSupport.format(r.text()), "結果は正規形");
        return r.text();
    }

    private static String reject(String src, java.util.function.Function<BlockTree, BlockEdit.Op> op) {
        BlockTree t = tree(src);
        BlockEdit.Result r = BlockEdit.apply(t, op.apply(t));
        assertFalse(r.ok(), () -> "当たってしまった:\n" + r.text());
        return r.reason();
    }

    private static String listOf(BlockTree t, Ast.Node owner, String role) {
        return t.id(owner) + ":" + role;
    }

    private static List<String> commentContents(Parser.Result r) {
        return r.comments().stream().map(Comment::content).sorted().collect(Collectors.toList());
    }

    // ==========================================
    // 表示
    // ==========================================

    /** 表示に現れる ID（ブロック・名前・札）。 */
    private static void collect(BlockView.View v, Set<Integer> ids, List<String> comments, Set<String> lists) {
        ids.add(v.id());
        comments.addAll(v.leading());
        comments.addAll(v.trailing());
        comments.addAll(v.dangling());
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                switch (p) {
                    case BlockView.Name n -> ids.add(n.node());
                    case BlockView.Var var -> ids.add(var.node());
                    case BlockView.Slot s -> {
                        if (s.child() != null) collect(s.child(), ids, comments, lists);
                    }
                    case BlockView.Body b -> {
                        lists.add(b.list());
                        for (BlockView.View item : b.items()) collect(item, ids, comments, lists);
                    }
                    case BlockView.Text t -> {
                    }
                }
            }
        }
    }

    @Test
    void everyStatementExpressionAndCommentOfTheDocExamplesAppearsInBlocks() throws Exception {
        String extra = """
                public class Program : ComputerScript {
                    // 先頭のコメント
                    const int LIMIT = /* 上限 */ 3;

                    int twice(int x) => x * 2;

                    public override void Main() {
                        int[] xs = [1, 2, 3]; // 並び
                        var m = new Dictionary<string, int>();
                        for (int i = 0; i < LIMIT; i++) {
                            if (i % 2 == 0) Console.WriteLine(i);
                            else if (i > 1) continue;
                            else break;
                        }
                        foreach (var x in xs) {
                            m[$"k{x}"] = twice(x);
                        }
                        var k = 0;
                        do {
                            k++;
                        } while (k < 2);
                        switch (k) {
                            case 1:
                            case 2:
                                Console.WriteLine("a");
                                break;
                            default:
                                // 何もしない
                                break;
                        }
                        int[]? deep = k > 0 ? xs : null;
                        Func<int, int> f = (int y) => y + (int)(int)Math.Floor(1.5);
                        Console.WriteLine(deep?.Length ?? -1 > 0 ? "p" : "n");
                        Console.WriteLine(twice(x: f(1)));
                        { k = k << 1; }
                        ;
                    }
                }
                """;
        List<String> sources = new ArrayList<>();
        for (ScriptTestSupport.DocExample ex : ScriptTestSupport.docExamples()) sources.add(ex.code());
        sources.add(extra);
        for (String src : sources) {
            Declarations decls = src == extra ? ScriptRunner.DECLS : LedgerDeclarations.forExample(src);
            Parser.Result parsed = parse(src);
            LunexScript.Analysis a = LunexScript.analyze(src, decls);
            BlockTree t = BlockTree.of(a.syntax());
            BlockView.View root = BlockView.build(t, a.check());
            Set<Integer> ids = new HashSet<>();
            List<String> comments = new ArrayList<>();
            Set<String> lists = new HashSet<>();
            collect(root, ids, comments, lists);
            // すべての文・式は、自分か外側の名前（a.b.c・値・型の文字）として現れる
            for (int i = 0; i < t.size(); i++) {
                Ast.Node n = t.node(i);
                if (!(n instanceof Ast.Stmt) && !(n instanceof Ast.Expr) && !(n instanceof Ast.TypeNode)) continue;
                boolean shown = false;
                for (Ast.Node p = n; p != null && !shown; p = t.parent(p)) shown = ids.contains(t.id(p));
                int id = i;
                assertTrue(shown, () -> "表示されない " + BlockTree.kindName(n) + " #" + id + " in\n" + src);
                boolean bodyBlock = n instanceof Ast.Block b && lists.contains(t.id(b) + ":body") && !(t.parent(n) instanceof Ast.Block) && !(t.parent(n) instanceof Ast.Program) && !(t.parent(n) instanceof Ast.SwitchCase);
                if (n instanceof Ast.Stmt && !bodyBlock) assertTrue(ids.contains(i), () -> "文はブロック: " + BlockTree.kindName(n));
            }
            // 文の並びはすべて表示に現れる
            for (BlockTree.StmtList l : t.lists()) assertTrue(lists.contains(l.ref()), l.ref());
            // コメントは消えない
            assertEquals(commentContents(parsed), comments.stream().sorted().toList(), src);
            // 文字 → ブロック → 文字（何もしない移動）で正規形が変わらない
            String canonical = Formatter.format(parsed.program());
            Ast.Stmt first = t.lists().stream().filter(l -> !l.items().isEmpty()).findFirst().orElseThrow().items().get(0);
            BlockEdit.Result same = BlockEdit.apply(t, new BlockEdit.Move(t.id(first), t.listOf(first).ref(), 0));
            assertEquals(canonical, same.text());
        }
    }

    @Test
    void variableBadgeRangesMatchTheCheckersNameResolution() throws Exception {
        List<String> sources = new ArrayList<>();
        // 補助クラスを使う例は、ほかのファイルの名前も解決の表に入るので除く（ブロックは 1 ファイルずつ）
        for (ScriptTestSupport.DocExample ex : ScriptTestSupport.docExamples()) if (ex.files().isEmpty()) sources.add(ex.code());
        sources.add("""
                public class Program : ComputerScript {
                    public override void Main() {
                        for (int i = 0; i < 3; i++) {
                            int sq = i * i;
                            Console.WriteLine(sq);
                        }
                        string[] words = ["a"];
                        foreach (var s in words) Console.WriteLine(s);
                        int after = 1;
                        void local(int p) {
                            Console.WriteLine(p + after);
                        }
                        local(after);
                        Console.WriteLine((new Span(1, 2) with { From = 0 }).Size() + new Span(1, 2).To);
                        switch (after) {
                            case 1:
                                int inCase = 2;
                                Console.WriteLine(inCase);
                                break;
                        }
                    }
                    record Span(int From, int To) {
                        public int Size() => To - From;
                        public bool Empty() { return Size() == 0; }
                    }
                }
                """);
        int checked = 0;
        for (String src : sources) {
            Declarations decls = src.startsWith("public class Program : ComputerScript {\npublic override void Main() {\n    for") ? ScriptRunner.DECLS : LedgerDeclarations.forExample(src);
            LunexScript.Analysis a = LunexScript.analyze(src, decls);
            assertFalse(a.hasErrors(), () -> a.diagnostics().toString());
            BlockTree t = BlockTree.of(a.syntax());
            Map<Integer, BlockView.Var> badges = new HashMap<>();
            gatherVars(BlockView.build(t, a.check()), badges);
            // 名前付き引数の名前（Area(height: 3)）は引数の名前を指すが、変数の参照ではない（呼び出し側に書く）。
            // record の項目の w.X と with { X = … } も同じ（札の範囲は、名前だけで書ける本体の中。PC-6d）
            java.util.Set<Ast.Ident> argNames = new java.util.HashSet<>();
            java.util.ArrayDeque<Ast.Node> todo = new java.util.ArrayDeque<>(List.of(a.syntax().program()));
            while (!todo.isEmpty()) {
                Ast.Node n = todo.pop();
                if (n instanceof Ast.NamedArg na) argNames.add(na.name);
                if (n instanceof Ast.Member m) argNames.add(m.property);
                if (n instanceof Ast.WithInit w) argNames.add(w.name);
                todo.addAll(n.children());
            }
            for (Map.Entry<Ast.Ident, Symbol> e : a.check().resolutions().entrySet()) {
                if (argNames.contains(e.getKey())) continue;
                Symbol sym = e.getValue();
                if (sym.declaration() == null || sym.kind() == Symbol.Kind.GLOBAL) continue;
                Ast.Ident declName = switch (sym.declaration()) {
                    case Ast.Declarator d -> d.name;
                    case Ast.Param p -> p.name;
                    case Ast.FunctionDecl f -> f.name;
                    case Ast.ForEach f -> f.name;
                    default -> null;
                };
                if (declName == null || declName == e.getKey()) continue;
                BlockView.Var badge = badges.get(t.id(declName));
                assertNotNull(badge, "札がない: " + sym);
                int at = e.getKey().span().start();
                assertTrue(badge.from() <= at && at < badge.to(), () -> sym + " の参照 " + at + " が札の範囲 " + badge.from() + ".." + badge.to() + " の外");
                checked++;
            }
        }
        assertTrue(checked > 30, "確かめた参照の数 " + checked);

        // 範囲の外: for の変数はループの後で使えない、宣言より前も使えない
        String src = "public class Program : ComputerScript {\npublic override void Main() {\n    Console.WriteLine(1);\n    for (int i = 0; i < 3; i++) {\n    }\n    int later = 2;\n    Console.WriteLine(later);\n}\n}\n";
        BlockTree t = tree(src);
        Map<Integer, BlockView.Var> badges = new HashMap<>();
        gatherVars(BlockView.build(t, null), badges);
        BlockView.Var i = badges.values().stream().filter(v -> v.name().equals("i")).findFirst().orElseThrow();
        BlockView.Var later = badges.values().stream().filter(v -> v.name().equals("later")).findFirst().orElseThrow();
        int afterLoop = src.indexOf("int later");
        int firstLog = src.indexOf("Console.WriteLine(1)");
        assertTrue(afterLoop >= i.to(), "ループの後は範囲外");
        assertTrue(firstLog < later.from(), "宣言より前は範囲外");
        assertEquals(src.lastIndexOf("}\n}"), later.to(), "ブロックの閉じ括弧まで");
    }

    private static void gatherVars(BlockView.View v, Map<Integer, BlockView.Var> out) {
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                if (p instanceof BlockView.Var var) out.put(var.node(), var);
                else if (p instanceof BlockView.Slot s && s.child() != null) gatherVars(s.child(), out);
                else if (p instanceof BlockView.Body b) b.items().forEach(item -> gatherVars(item, out));
            }
        }
    }

    @Test
    void diagnosticsPointAtTheSameBlockAsInTheText() {
        String src = "public class Program : ComputerScript {\npublic override void Main() {\n    int x = \"a\";\n    Console.WriteLine(undefinedName);\n}\n}\n";
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        BlockTree t = BlockTree.of(a.syntax());
        List<String> kinds = a.diagnostics().stream().map(d -> BlockTree.kindName(t.node(BlockView.nodeOf(t, d)))).toList();
        assertEquals(List.of("StringLit", "Ident"), kinds);
        Set<Integer> ids = new HashSet<>();
        collect(BlockView.build(t, a.check()), ids, new ArrayList<>(), new HashSet<>());
        for (Diagnostic d : a.diagnostics()) assertTrue(ids.contains(BlockView.nodeOf(t, d)), "付け先はブロックか名前");
    }

    @Test
    void viewCarriesTypesCategoriesAndEventBlocks() {
        BlockView.View root = view("""
                public class Program : ComputerScript {
                    public override void Main() {
                        RedstoneChanged += (side, power) => {
                            Console.WriteLine(power + 1);
                        };
                    }
                }
                """, ScriptRunner.DECLS);
        BlockView.View cls = ((BlockView.Body) root.rows().get(0).get(0)).items().get(0);
        assertEquals("class", cls.category());
        BlockView.View main = ((BlockView.Body) cls.rows().get(1).get(0)).items().get(0);
        BlockView.Body mainBody = (BlockView.Body) main.rows().get(1).get(0);
        // RedstoneChanged += (…) => { … }; はイベントのブロック（PC-3。登録先・+=・ハンドラーの 3 つの欄）
        BlockView.View on = mainBody.items().get(0);
        assertEquals("event", on.category());
        assertEquals("ExprStmt", on.kind());
        BlockView.View target = ((BlockView.Slot) on.rows().get(0).get(0)).child();
        assertEquals("RedstoneChanged", ((BlockView.Name) target.rows().get(0).get(0)).text());
        BlockView.View lambda = ((BlockView.Slot) on.rows().get(0).get(2)).child();
        List<String> params = lambda.rows().get(0).stream().filter(p -> p instanceof BlockView.Var).map(p -> ((BlockView.Var) p).name() + ":" + ((BlockView.Var) p).type()).toList();
        assertEquals(List.of("side:Direction", "power:int"), params);
        BlockView.View log = ((BlockView.Body) lambda.rows().get(1).get(0)).items().get(0);
        BlockView.View sum = ((BlockView.Slot) log.rows().get(0).get(2)).child();
        assertEquals("int", sum.type());
        assertEquals("operator", sum.category());
    }

    // ==========================================
    // 操作
    // ==========================================

    private static final String SAMPLE = """
            public class Program : ComputerScript {
                public override void Main() {
                    // 数える
                    int a = 1; // 最初
                    int b = 2;
                    if (a < b) Console.WriteLine(a);
                    while (a < 3) {
                        a++;
                    }
                    switch (a) {
                        case 1:
                            break;
                        case 2:
                    }
                    {}
                }
            }
            """;

    @Test
    void insertGoesToTheRequestedPlaceInEveryKindOfList() {
        BlockTree t = tree(SAMPLE);
        Ast.Block mainBody = (Ast.Block) ((Ast.FunctionDecl) t.program().members().get(0)).body;
        String main = listOf(t, mainBody, "body");
        String first = applyOk(SAMPLE, x -> new BlockEdit.Insert(main, 0, "Console.WriteLine(0);"));
        assertTrue(first.startsWith("public class Program : ComputerScript {\n    public override void Main() {\n        Console.WriteLine(0);\n        // 数える\n        int a = 1; // 最初\n"), first);
        String middle = applyOk(SAMPLE, x -> new BlockEdit.Insert(main, 1, "Console.WriteLine(0);"));
        assertTrue(middle.contains("int a = 1; // 最初\n        Console.WriteLine(0);\n        int b = 2;"), middle);
        String last = applyOk(SAMPLE, x -> new BlockEdit.Insert(main, mainBody.body.size(), "Console.WriteLine(9);"));
        assertTrue(last.endsWith("        {}\n        Console.WriteLine(9);\n    }\n}\n"), last);
        // 空のブロック・空の節・括弧のない本体（括弧で囲む）・一番外側
        Ast.Block empty = (Ast.Block) mainBody.body.get(mainBody.body.size() - 1);
        String inEmpty = applyOk(SAMPLE, x -> new BlockEdit.Insert(listOf(t, empty, "body"), 0, "a = 0;"));
        assertTrue(inEmpty.contains("        {\n            a = 0;\n        }\n"), inEmpty);
        Ast.SwitchCase emptyCase = ((Ast.Switch) find(t, Ast.Switch.class, 0)).cases.get(1);
        String inCase = applyOk(SAMPLE, x -> new BlockEdit.Insert(listOf(t, emptyCase, "body"), 0, "break;"));
        assertTrue(inCase.contains("            case 2:\n                break;\n"), inCase);
        Ast.If iff = (Ast.If) find(t, Ast.If.class, 0);
        String wrapped = applyOk(SAMPLE, x -> new BlockEdit.Insert(listOf(t, iff, "then"), 1, "b = 0;"));
        assertTrue(wrapped.contains("if (a < b) {\n            Console.WriteLine(a);\n            b = 0;\n        }"), wrapped);
        String before = applyOk(SAMPLE, x -> new BlockEdit.Insert(listOf(t, iff, "then"), 0, "b = 0;"));
        assertTrue(before.contains("if (a < b) {\n            b = 0;\n            Console.WriteLine(a);\n        }"), before);
        // クラスのメンバー（PC-1）と一番外側
        String members = listOf(t, t.program().classDecl(), "members");
        String top = applyOk(SAMPLE, x -> new BlockEdit.Insert(members, 1, "int helper() {\n    return 1;\n}"));
        assertTrue(top.endsWith("    }\n\n    int helper() {\n        return 1;\n    }\n}\n") || top.endsWith("    }\n    int helper() {\n        return 1;\n    }\n}\n"), top);
        assertEquals("public class Program : ComputerScript {\n    public override void Main() {}\n}\n",
                applyOk("", x -> new BlockEdit.Insert("0:body", 0, "public class Program : ComputerScript {\npublic override void Main() {\n}\n}")));
        // 複数の文
        String two = applyOk(SAMPLE, x -> new BlockEdit.Insert(main, 0, "a = 0;\nb = 0;"));
        assertTrue(two.startsWith("public class Program : ComputerScript {\n    public override void Main() {\n        a = 0;\n        b = 0;\n"), two);
    }

    @Test
    void deleteAndMoveCarryTheirComments() {
        BlockTree t = tree(SAMPLE);
        Ast.VarDecl a = (Ast.VarDecl) find(t, Ast.VarDecl.class, 0);
        Ast.Block mainBody = (Ast.Block) ((Ast.FunctionDecl) t.program().members().get(0)).body;
        Ast.If iff = (Ast.If) find(t, Ast.If.class, 0);
        String deleted = applyOk(SAMPLE, x -> new BlockEdit.Delete(x.id(find(x, Ast.VarDecl.class, 0))));
        assertFalse(deleted.contains("数える") || deleted.contains("最初") || deleted.contains("int a"), deleted);
        // 括弧のない本体の唯一の文を消すと {} になる
        String emptied = applyOk(SAMPLE, x -> new BlockEdit.Delete(t.id(iff.then)));
        assertTrue(emptied.contains("if (a < b) {}"), emptied);
        // 下へ動かす: コメントも一緒
        String moved = applyOk(SAMPLE, x -> new BlockEdit.Move(x.id(find(x, Ast.VarDecl.class, 0)), listOf(t, mainBody, "body"), 2));
        assertTrue(moved.contains("        int b = 2;\n        // 数える\n        int a = 1; // 最初\n        if"), moved);
        assertEquals(commentContents(parse(SAMPLE)), commentContents(parse(moved)));
        // while の中へ、括弧のない本体の外へ
        Ast.While w = (Ast.While) find(t, Ast.While.class, 0);
        Ast.Block wBody = (Ast.Block) w.body;
        String intoLoop = applyOk(SAMPLE, x -> new BlockEdit.Move(x.id(find(x, Ast.VarDecl.class, 1)), listOf(t, wBody, "body"), 1));
        assertTrue(intoLoop.contains("while (a < 3) {\n            a++;\n            int b = 2;\n        }"), intoLoop);
        String outOfIf = applyOk(SAMPLE, x -> new BlockEdit.Move(t.id(iff.then), listOf(t, mainBody, "body"), 0));
        assertTrue(outOfIf.startsWith("public class Program : ComputerScript {\n    public override void Main() {\n        Console.WriteLine(a);\n") && outOfIf.contains("if (a < b) {}"), outOfIf);
        // 同じ位置は何も変えない
        assertEquals(ScriptTestSupport.format(SAMPLE), applyOk(SAMPLE, x -> new BlockEdit.Move(t.id(a), listOf(t, mainBody, "body"), 1)));
        // 自分の中へは動かせない
        assertEquals(BlockEdit.BAD_TARGET, reject(SAMPLE, x -> new BlockEdit.Move(t.id(w), listOf(t, wBody, "body"), 0)));
        // 括弧のない本体の中の文を、同じ本体の外側の if の本体へ（除いた後の文字で囲む）
        String nested = "public class Program : ComputerScript {\npublic override void Main() {\n    if (true) while (false) Console.WriteLine(1);\n}\n}\n";
        BlockTree nt = tree(nested);
        Ast.If outer = (Ast.If) find(nt, Ast.If.class, 0);
        Ast.While inner = (Ast.While) outer.then;
        String r = applyOk(nested, x -> new BlockEdit.Move(nt.id(inner.body), listOf(nt, outer, "then"), 0));
        assertTrue(r.contains("if (true) {\n            Console.WriteLine(1);\n            while (false) {}\n        }"), r);
    }

    @Test
    void replaceKeepsTheStructureAndRejectsCodeThatWouldBreakIt() {
        String src = "public class Program : ComputerScript {\npublic override void Main() {\n    int x = 2 * 3;\n    Console.WriteLine(x);\n}\n}\n";
        BlockTree t = tree(src);
        Ast.Binary mul = (Ast.Binary) find(t, Ast.Binary.class, 0);
        // 演算の途中は括弧で囲む（2 * (1 + 2)）
        String r = applyOk(src, x -> new BlockEdit.Replace(t.id(mul.right), "1 + 2"));
        assertTrue(r.contains("int x = 2 * (1 + 2);"), r);
        // 要らない括弧は正規形で消える
        String r2 = applyOk(src, x -> new BlockEdit.Replace(t.id(mul), "7"));
        assertTrue(r2.contains("int x = 7;"), r2);
        // 名前の位置は識別子だけ
        Ast.Declarator d = (Ast.Declarator) find(t, Ast.Declarator.class, 0);
        assertTrue(applyOk(src, x -> new BlockEdit.Replace(t.id(d.name), "y")).contains("int y = 2 * 3;"));
        assertEquals(BlockEdit.BAD_CODE, reject(src, x -> new BlockEdit.Replace(t.id(d.name), "y, z")));
        assertEquals(BlockEdit.BAD_CODE, reject(src, x -> new BlockEdit.Replace(t.id(d.name), "if")));
        // 式 1 つ（文や 2 つの式をつなげない）
        assertEquals(BlockEdit.BAD_CODE, reject(src, x -> new BlockEdit.Replace(t.id(mul.right), "1); evil(")));
        assertEquals(BlockEdit.BAD_CODE, reject(src, x -> new BlockEdit.Replace(t.id(mul.right), "1, 2")));
        assertEquals(BlockEdit.BAD_CODE, reject(src, x -> new BlockEdit.Replace(t.id(mul.right), "")));
        // 文は文 1 つ、型は型
        Ast.Stmt log = ((Ast.Block) ((Ast.FunctionDecl) t.program().members().get(0)).body).body.get(1);
        assertTrue(applyOk(src, x -> new BlockEdit.Replace(t.id(log), "x++;")).contains("    x++;\n"));
        assertEquals(BlockEdit.BAD_CODE, reject(src, x -> new BlockEdit.Replace(t.id(log), "x++; x++;")));
        assertEquals(BlockEdit.BAD_CODE, reject(src, x -> new BlockEdit.Replace(t.id(log), "} void f() {")));
        Ast.TypeNode intType = ((Ast.VarDecl) find(t, Ast.VarDecl.class, 0)).type;
        assertTrue(applyOk(src, x -> new BlockEdit.Replace(t.id(intType), "double")).contains("double x = 2 * 3;"));
        assertEquals(BlockEdit.BAD_CODE, reject(src, x -> new BlockEdit.Replace(t.id(intType), "int x")));
        // 追加する文の形
        String body = t.id(((Ast.FunctionDecl) t.program().members().get(0)).body) + ":body";
        assertEquals(BlockEdit.BAD_CODE, reject(src, x -> new BlockEdit.Insert(body, 0, "x +")));
        assertEquals(BlockEdit.BAD_CODE, reject(src, x -> new BlockEdit.Insert(body, 0, "// only a comment")));
        assertEquals(BlockEdit.BAD_CODE, reject(src, x -> new BlockEdit.Insert(body, 0, "}\nvoid g() {")));
        // 知らない ID・並び・位置
        assertEquals(BlockEdit.UNKNOWN_NODE, reject(src, x -> new BlockEdit.Delete(9999)));
        assertEquals(BlockEdit.UNKNOWN_LIST, reject(src, x -> new BlockEdit.Insert("9999:body", 0, "x++;")));
        assertEquals(BlockEdit.BAD_INDEX, reject(src, x -> new BlockEdit.Insert(body, 5, "x++;")));
        assertEquals(BlockEdit.NOT_STATEMENT, reject(src, x -> new BlockEdit.Delete(t.id(mul))));
        // コメントは置き換えても残る
        String withComment = "public class Program : ComputerScript {\npublic override void Main() {\n    // 前\n    Console.WriteLine(1); // 後\n}\n}\n";
        BlockTree ct = tree(withComment);
        Ast.Stmt only = ((Ast.Block) ((Ast.FunctionDecl) ct.program().members().get(0)).body).body.get(0);
        String replaced = applyOk(withComment, x -> new BlockEdit.Replace(ct.id(only), "Console.WriteLine(2);"));
        assertEquals("public class Program : ComputerScript {\n    public override void Main() {\n        // 前\n        Console.WriteLine(2); // 後\n    }\n}\n", replaced);
    }

    /** {@code case} の最後に足しても、行末のコメントはそれぞれの文に残る（つながって 1 つにならない）。 */
    @Test
    void appendingToACaseKeepsTheTrailingCommentsApart() {
        String src = "public class Program : ComputerScript {\npublic override void Main() {\nint a = 1;\nConsole.WriteLine(4); // c4\nswitch (a) {\ncase 1:\nConsole.WriteLine(23); // c23\n"
                + "case 2:\nConsole.WriteLine(5); /* a */ // b\n// 単独\n}\n}\n}\n";
        BlockTree t = tree(src);
        Ast.Stmt moved = (Ast.Stmt) find(t, Ast.ExprStmt.class, 0);
        String first = applyOk(src, x -> new BlockEdit.Move(t.id(moved), listOf(t, find(t, Ast.SwitchCase.class, 0), "body"), 1));
        assertTrue(first.contains("Console.WriteLine(23); // c23\n                Console.WriteLine(4); // c4\n"), first);
        String second = applyOk(src, x -> new BlockEdit.Move(t.id(moved), listOf(t, find(t, Ast.SwitchCase.class, 1), "body"), 1));
        assertTrue(second.contains("Console.WriteLine(5); /* a */ // b\n                Console.WriteLine(4); // c4\n"), second);
        assertEquals(1, second.split("// 単独", -1).length - 1, second);
    }

    @Test
    void randomOperationSequencesAlwaysYieldCanonicalTextAndKeepComments() throws Exception {
        Random rnd = new Random(20261219);
        List<String> sources = new ArrayList<>();
        for (ScriptTestSupport.DocExample ex : ScriptTestSupport.docExamples()) sources.add(ex.code());
        sources.add(SAMPLE);
        int applied = 0;
        Map<String, Integer> rejected = new java.util.TreeMap<>();
        for (String start : sources) {
            String text = ScriptTestSupport.format(start);
            for (int step = 0; step < 120; step++) {
                BlockTree t = tree(text);
                List<Ast.Stmt> stmts = new ArrayList<>();
                for (int i = 0; i < t.size(); i++) if (t.node(i) instanceof Ast.Stmt s && t.listOf(s) != null) stmts.add(s);
                List<BlockTree.StmtList> lists = t.lists();
                BlockTree.StmtList target = lists.get(rnd.nextInt(lists.size()));
                int index = rnd.nextInt(target.items().size() + 1);
                BlockEdit.Op op;
                int kind = rnd.nextInt(10);
                boolean isMove = false;
                if (kind < 6 && !stmts.isEmpty()) {
                    op = new BlockEdit.Move(t.id(stmts.get(rnd.nextInt(stmts.size()))), target.ref(), index);
                    isMove = true;
                } else if (kind < 8) {
                    op = new BlockEdit.Insert(target.ref(), index, target.kind() == BlockTree.ListKind.PROGRAM ? "const int C" + step + " = 1;" : "Console.WriteLine(" + step + "); // c" + step);
                } else if (!stmts.isEmpty() && stmts.size() > 3) {
                    op = new BlockEdit.Delete(t.id(stmts.get(rnd.nextInt(stmts.size()))));
                } else {
                    continue;
                }
                List<String> commentsBefore = commentContents(t.parsed());
                BlockEdit.Result r = BlockEdit.apply(t, op);
                if (!r.ok()) {
                    assertTrue(Set.of(BlockEdit.BAD_TARGET, BlockEdit.SYNTAX).contains(r.reason()), () -> r.reason() + " " + r.detail() + " " + op);
                    rejected.merge(r.reason() + " " + (r.detail() == null ? "" : r.detail().replaceAll("^[0-9:]+ ", "")), 1, Integer::sum);
                    continue;
                }
                Parser.Result again = parse(r.text());
                assertEquals(r.text(), Formatter.format(again.program()), "正規形");
                if (isMove) assertEquals(commentsBefore, commentContents(again), () -> "移動でコメントが変わった: " + op + "\n" + r.text());
                text = r.text();
                applied++;
            }
        }
        assertTrue(applied > 250, "当てた操作の数 " + applied + " 拒んだ理由 " + rejected);
    }

    @Test
    void lineCommentsDoNotSwallowTheRestOfTheLine() {
        // 閉じ括弧が同じ行にある並びの末尾へ、行末のコメントの付いた文を足す・動かす・差し替える
        String src = """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        Console.WriteLine(1); // one
                        Run(() => { Console.WriteLine(2); }, 3);
                    }

                    void Run(Action a, int n) {
                        a();
                    }
                }
                """;
        BlockTree t = tree(src);
        List<String> comments = commentContents(t.parsed());

        String moved = applyOk(src, x -> new BlockEdit.Move(x.id(find(x, Ast.ExprStmt.class, 0)), listOf(x, ((Ast.Lambda) find(x, Ast.Lambda.class, 0)).body, "body"), 1));
        assertEquals(comments, commentContents(parse(moved)), moved);
        assertTrue(moved.contains("}, 3);"), moved);

        String inserted = applyOk(src, x -> new BlockEdit.Insert(listOf(x, ((Ast.Lambda) find(x, Ast.Lambda.class, 0)).body, "body"), 1, "Console.WriteLine(4); // four"));
        assertEquals(List.of("four", "one"), commentContents(parse(inserted)), inserted);
        assertTrue(inserted.contains("}, 3);"), inserted);

        String replaced = applyOk(src, x -> new BlockEdit.Replace(x.id(((Ast.Block) ((Ast.Lambda) find(x, Ast.Lambda.class, 0)).body).body.get(0)), "Console.WriteLine(5); // five"));
        assertEquals(List.of("five", "one"), commentContents(parse(replaced)), replaced);
        assertTrue(replaced.contains("}, 3);"), replaced);
    }

    @Test
    void movingAStatementIntoAnotherListPreservesItsStructure() {
        String src = """
                public class Program : ComputerScript {
                    public override void Main() {
                        int total = 0;
                        for (int i = 0; i < 3; i++) {
                            // 足す
                            total += i * (i + 1);
                        }
                        Console.WriteLine(total);
                    }
                }
                """;
        BlockTree t = tree(src);
        Ast.ExprStmt add = (Ast.ExprStmt) find(t, Ast.ExprStmt.class, 0);
        String dumpBefore = AstDump.dump(add);
        Ast.Block main = (Ast.Block) ((Ast.FunctionDecl) t.program().members().get(0)).body;
        String moved = applyOk(src, x -> new BlockEdit.Move(t.id(add), listOf(t, main, "body"), 3));
        BlockTree after = tree(moved);
        Ast.Block main2 = (Ast.Block) ((Ast.FunctionDecl) after.program().members().get(0)).body;
        assertEquals(dumpBefore, AstDump.dump(main2.body.get(3)), "文の構造とコメントは同じ");
    }
}
