package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.AstDump;
import com.nishiyu.lunex.script.lang.types.Declarations;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PC-6e: タプル・分解・{@code KeyValuePair}・辞書の {@code foreach}。C# と同じ意味のものは {@link CSharpAgreementTest}・{@link CSharpRunTest} が
 * 本物の C# と比べる。ここでは Lunex だけが決めること（診断の種類・保存と復元・予算の中断・条件・深い鎖・型の大きさ・整形・補完・ブロック・ID）を確かめる。
 */
class ScriptTupleTest {

    private static final Limits BIG = Limits.DEFAULT.withTaskBudget(5_000_000).withInstanceBudget(5_000_000).withTickBudget(5_000_000);

    private static String program(String members, String body) {
        return "public class Program : MachineScript {\n" + members + "\npublic override void Main() {\n" + body + "\n}\n}\n";
    }

    private static List<String> codes(String members, String body) {
        List<String> out = new ArrayList<>();
        for (Diagnostic d : LunexScript.analyze(program(members, body), ScriptRunner.DECLS).diagnostics()) out.add(d.code().id());
        return out;
    }

    private static List<String> logs(String members, String body) {
        ScriptRunner r = ScriptRunner.start(program(members, body), BIG);
        r.ticks(3);
        assertEquals(List.of(), r.errorIds());
        return r.logs;
    }

    // ==========================================
    // 検査
    // ==========================================

    /** 誤り 1 つに診断 1 つ（種類も決めたもの）。 */
    @Test
    void misuseGetsOneIntendedDiagnostic() {
        String d = "Dictionary<string, int> d = new(); ";
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("var t = (1, 2); t.Item1 = 3;", "tuple_read_only");
        cases.put("var t = (X: 1, Y: 2); t.X += 3;", "tuple_read_only");
        cases.put("var t = (1, 2); t.Item2++;", "tuple_read_only");
        cases.put("var t = (1, 2); (t.Item1, int b) = (3, 4);", "tuple_read_only");
        cases.put(d + "foreach (var kv in d) kv.Value = 1;", "tuple_read_only");
        cases.put("var t = (A: 1, A: 2);", "tuple_element_name");
        cases.put("(int Item2, int B) t = (1, 2);", "tuple_element_name");
        cases.put("var t = (ToString: 1, B: 2);", "tuple_element_name");
        cases.put("var t = (1, 2); Console.WriteLine(t.Item3);", "unknown_property");
        cases.put("var t = (1, null);", "annotation_required");
        cases.put("var (a, b) = (1, null);", "annotation_required");
        cases.put("var (a, b) = (1, 2, 3);", "deconstruction_count");
        cases.put("var (a, b) = new Pos(1, 2, 3);", "deconstruction_count");
        cases.put(d + "foreach (var (a, b, c) in d) { }", "deconstruction_count");
        cases.put("var (a, b) = 1;", "not_deconstructible");
        cases.put("dynamic x = 1; var (a, b) = x;", "not_deconstructible");
        cases.put("foreach (var (a, b) in new List<int>()) { }", "not_deconstructible");
        cases.put("int x = 1; (x + 1, var b) = (1, 2);", "deconstruction_target");
        cases.put(d + "string k = \"\"; foreach ((k, var v) in d) { }", "deconstruction_target");
        cases.put("int a = 0; int b = 0; var t = (a, b) = (1, 2);", "deconstruction_place");
        cases.put("Console.WriteLine((int a, 1));", "deconstruction_place");
        cases.put("(int, int)? t = (1, 2); if (t != null) Console.WriteLine(t.Item1);", "nullable_tuple");
        cases.put("(int, int)? t = (1, 2); (int, int) u = t;", "nullable_tuple");
        cases.put("(int, int)? t = (1, 2); var (a, b) = t;", "nullable_tuple");
        cases.put("(int, string) t = (1, 2);", "type_mismatch");
        cases.put("(int, int) t = (1.5, 2);", "type_mismatch");
        cases.put("for (int i = 0; i < 1; (int a, int b) = (1, 2)) { }", "deconstruction_place");
        cases.put("Action f = () => (int a, int b) = (1, 2);", "deconstruction_place");
        cases.put("List<(int, int)> a = []; List<(double, double)> b = a;", "type_mismatch");
        cases.put("dynamic x = (1, 2);", "type_mismatch");
        cases.put("dynamic x = 1; (int, int) t = x;", "type_mismatch");
        cases.put(d + "Console.WriteLine(d.First() == d.First());", "no_overlap");
        cases.put("Console.WriteLine((1, 2) == (1, \"a\"));", "no_overlap");
        cases.put("Dictionary<(int, Pos), int> k = new();", "dictionary_key");
        cases.put(d + "var o = d.OrderBy(kv => kv);", "not_comparable");
        cases.put("List<(int, Pos)> l = []; var o = l.OrderBy(t => t);", "not_comparable");
        cases.put("List<(int, int)> l = []; var o = l.FirstOrDefault();", "default_of_value_type");
        List<String> wrong = new ArrayList<>();
        cases.forEach((body, code) -> {
            List<String> got = codes("", body);
            if (!got.equals(List.of(code))) wrong.add(body + " → " + got + "（期待: " + code + "）");
        });
        assertEquals(List.of(), wrong);
    }

    /** 文書（B4.13・付録の PC-6e）に書いた、名前と変換の規則と書き直し方。 */
    @Test
    void namesAndValueConversionsFollowTheDocs() {
        assertEquals(List.of("type_name_taken"), codes("enum KeyValuePair { A }", ""));
        assertEquals(List.of("type_name_taken"), codes("record KeyValuePair(int A);", ""));
        assertEquals(List.of("type_mismatch"), codes("int F() => 1;", "Func<double> f = F;"));
        assertEquals(List.of("type_mismatch"), codes("async Task<int> F() { await Wait(1); return 1; }", "Task<double> t = F();"));
        assertEquals(List.of("type_mismatch"), codes("", "dynamic d = new Dictionary<string, int>().First();"));
        assertEquals(List.of("0.5"), logs("int F() => 1;", "Func<double> f = () => F(); Console.WriteLine(f() / 2);"));
        // 変数と項目の名前を要素の名前にする。書いた名前と重なれば推論した方を落とす
        assertEquals(List.of("3", "9"), logs("", "var p = new Pos(1, 2, 3); int n = 9; var t = (p.Z, n); Console.WriteLine(t.Z); Console.WriteLine(t.n);"));
        assertEquals(List.of("unknown_property"), codes("", "int a = 1; var t = (a, b: 2, 3); Console.WriteLine(t.c);"));
        assertEquals(List.of("(0, 0)"), logs("(int, int) p;", "Console.WriteLine(p);"));
    }

    /** 書いた量に対して指数で大きくなる型は、大きさの上限で止まる（検査器が固まらない）。 */
    @Test
    void explodingTupleTypesAreRejectedQuickly() {
        StringBuilder sb = new StringBuilder("var t0 = (1, 2);\n");
        for (int i = 1; i <= 60; i++) sb.append("var t").append(i).append(" = (t").append(i - 1).append(", t").append(i - 1).append(");\n");
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> assertEquals(List.of("tuple_too_large"), codes("", sb.toString())));
        String wide = "(" + "int, ".repeat(300) + "int)";
        assertTrue(codes(wide + " F() => F();", "").contains("tuple_too_large"));
        // 深い入れ子は構文解析の上限で止まる
        String deep = "(".repeat(5000) + "1" + ", 1)".repeat(5000);
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> assertFalse(codes("", "var t = " + deep + ";").isEmpty()));
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> assertFalse(codes("(".repeat(5000) + "int x;", "").isEmpty()));
    }

    @Test
    void tuplesFollowTheObserverRules() {
        Declarations decls = Declarations.standard().namespace("Bt").opaque("Node")
                .member("Bt", "Check", "Node (observe Func<bool> condition)").entry("Node ()", "AiScript").build();
        String head = "public class P : AiScript {\nint n = 0;\nint m = 0;\nDictionary<string, int> d = new();\npublic override Node Main() {\n";
        // 作る・比べる・要素を読む・自分の変数への分解・辞書を読むのは、条件の中で使える
        assertEquals(List.of(), ids(head + "return Bt.Check(() => (n, 1) == (2, m) && (X: n, 2).X > 0);\n}\n}\n", decls));
        assertEquals(List.of(), ids(head + "return Bt.Check(() => { var (a, b) = (n, m); (a, b) = (b, a); foreach (var (k, v) in d) a += v; return a > b; });\n}\n}\n", decls));
        // 外の変数への分解は、代入と同じ誤り
        List<String> plain = ids(head + "return Bt.Check(() => { n = 1; return true; });\n}\n}\n", decls);
        assertEquals(1, plain.size());
        assertEquals(plain, ids(head + "return Bt.Check(() => { (n, var x) = (1, 2); return true; });\n}\n}\n", decls));
    }

    private static List<String> ids(String src, Declarations decls) {
        return LunexScript.analyze(src, decls).diagnostics().stream().map(d -> d.code().id()).toList();
    }

    // ==========================================
    // 実行
    // ==========================================

    @Test
    void dynamicElementsAreCheckedAfterTheOthersAreRead() {
        String log = "int Say(string s, int v) { Console.WriteLine(s); return v; }";
        ScriptRunner r = ScriptRunner.start(program(log, "dynamic d = \"x\"; (int a, int b) = (d, Say(\"second\", 2));"));
        r.ticks(1);
        assertEquals(List.of("second"), r.logs); // C# も変換はすべての要素を読んだ後
        assertEquals(List.of("json_type"), r.errorIds());
        // 要素が dynamic のタプルを分解すると、変数の型に合うかを確かめる
        ScriptRunner t = ScriptRunner.start(program("", "dynamic d = \"x\"; (dynamic, int) t = (d, 1); (string s, int n) = t; Console.WriteLine(s + n); (int a, int b) = t;"));
        t.ticks(1);
        assertEquals(List.of("x1"), t.logs);
        assertEquals(List.of("json_type"), t.errorIds());
        assertEquals(List.of("1.5"), logs("", "dynamic d = 1; (dynamic, int) t = (d, 1); (double x, var y) = t; Console.WriteLine((x + 2) / 2);"));
    }

    @Test
    void addingToADictionaryWhileLoopingIsAnError() {
        for (String body : List.of("foreach (var kv in d) d[kv.Key + \"x\"] = 1;", "foreach (var (k, v) in d) d.Add(k + \"x\", v);",
                "var q = d.Where(kv => { d[kv.Key + \"x\"] = 1; return true; }); Console.WriteLine(q.Count());")) {
            ScriptRunner r = ScriptRunner.start(program("Dictionary<string, int> d = new();", "d[\"a\"] = 1; " + body));
            r.ticks(1);
            assertEquals(List.of("collection_modified"), r.errorIds(), body);
        }
    }

    @Test
    void jsonOfRecordsWithTuples() {
        // タプルを含む record は dynamic にできない（C# の JSON ではタプルが {} になり中身が消える）
        assertEquals(List.of("type_mismatch"), codes("record W((int, int) P);", "Console.WriteLine(Json.Stringify(new W((1, 2))));"));
        assertEquals(List.of("type_mismatch"), codes("record W((int, int) P);", "W w = Json.Parse(\"{}\");"));
    }

    @Test
    void deepAndSharedValuesInsideTuplesStaySafe() {
        assertEquals(List.of("True", "False", "True", "1", "True", "False"), logs("""
                record Node(int V, (int, Node?) Next);
                record Pair((Pair?, Pair?) C, int V);
                Node Chain(int n) {
                    Node c = new Node(0, (0, null));
                    for (int i = 1; i < n; i++) c = new Node(i, (i, c));
                    return c;
                }
                Pair Tree(int n, int leaf) {
                    Pair p = new Pair((null, null), leaf);
                    for (int i = 0; i < n; i++) p = new Pair((p, p), 0);
                    return p;
                }
                """, """
                Node a = Chain(20000);
                Node b = Chain(20000);
                Console.WriteLine(a == b);
                Console.WriteLine((a, 1) == (b with { V = 1 }, 1));
                Console.WriteLine((a, 1).ToString().Length > 20000);
                List<(Node, int)> l = [(a, 1), (b, 1)];
                Console.WriteLine(l.Distinct().Count());
                Console.WriteLine((Tree(40, 1), 1) == (Tree(40, 1), 1));
                Console.WriteLine(Tree(40, 1) == Tree(40, 2));
                """));
        ScriptRunner r = ScriptRunner.start(program("record Pair((Pair?, Pair?) C);",
                "Pair p = new Pair((null, null)); for (int i = 0; i < 40; i++) p = new Pair((p, p)); string s = $\"{(p, 1)}\";"));
        r.ticks(2);
        assertEquals(List.of("string_too_long"), r.errorIds());
    }

    private static final String HEAVY = program("""
            record Item(string Name, (int Count, double Weight) Stock);
            (int Sum, int Max) Stats(List<int> xs) {
                var (sum, max) = (0, 0);
                foreach (var x in xs) (sum, max) = (sum + x, x > max ? x : max);
                return (sum, max);
            }
            """, """
            Dictionary<(int X, int Z), Item> grid = new();
            for (var (i, j) = (0, 6); i < 6; (i, j) = (i + 1, j - 1)) grid[(i, j)] = new Item($"i{i}", (i * j, i / 2.0));
            var pairs = grid.Where(kv => kv.Key.X % 2 == 0).OrderByDescending(kv => (kv.Value.Stock.Count, kv.Key.Z)).Select(kv => (kv.Key, kv.Value.Name));
            foreach (var ((x, z), item) in grid) {
                var (name, (count, weight)) = item;
                Console.WriteLine($"{x},{z} {name} {count} {weight}");
            }
            foreach (var (key, name) in pairs) Console.WriteLine($"{key} {name}");
            foreach (var kv in grid.Skip(4)) Console.WriteLine(kv);
            (int, int)? last = Stats([3, 9, 4]);
            Console.WriteLine(last);
            (int a, int b) = (1, 2);
            Func<(int, int)> late = () => (a, b);
            (a, b) = (b, a);
            Console.WriteLine(late());
            RedstoneChanged += (side, power) => { (a, b) = (power, a); Console.WriteLine($"{late()} {last} {grid[(2, 4)]} {string.Join(";", pairs)}"); };
            """);

    @Test
    void budgetInterruptionsGiveTheSameResult() {
        ScriptRunner whole = ScriptRunner.start(HEAVY, BIG);
        whole.ticks(1);
        assertEquals(13, whole.logs.size(), whole.errorIds() + " " + whole.logs);
        ScriptRunner sliced = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(50).withInstanceBudget(50));
        sliced.ticks(1);
        assertTrue(sliced.logs.isEmpty(), "途中で止まるはず");
        sliced.ticks(300);
        assertEquals(whole.logs, sliced.logs);
    }

    @Test
    void savingAnywhereKeepsGoing() {
        ScriptRunner whole = ScriptRunner.start(HEAVY, BIG);
        whole.ticks(1);
        ScriptRunner r = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(17).withInstanceBudget(17));
        for (int i = 0; i < 400; i++) {
            r.ticks(1);
            r.saveAndRestore(); // 分解の途中・辞書の foreach の中・LINQ の並べ替えの途中など
        }
        assertEquals(List.of(), r.errorIds());
        assertEquals(whole.logs, r.logs);
        for (ScriptRunner x : List.of(whole, r)) {
            x.dispatch("RedstoneChanged", ScriptRunner.direction("Up"), 7);
            x.ticks(30);
        }
        assertEquals("(7, 2) (16, 9) Item { Name = i2, Stock = (8, 1) } ((2, 4), i2);((4, 2), i4);((0, 6), i0)", whole.logs.get(13));
        assertEquals(whole.logs, r.logs);
    }

    @Test
    void theProgramIdFollowsTheTupleShape() {
        CompiledProgram a = ScriptRunner.compile(program("", "var (a, b) = (1, 2); Console.WriteLine(a + b);"));
        assertEquals(a.id(), ScriptRunner.compile(program("", "var (x,   y) = (1, 2); // 名前だけ違う\nConsole.WriteLine(x + y);")).id());
        assertNotEquals(a.id(), ScriptRunner.compile(program("", "var (a, b) = (2, 1); Console.WriteLine(a + b);")).id());
        assertEquals(8, CompiledProgram.LANGUAGE_VERSION);
        assertEquals(8, CompiledProgram.BYTECODE_VERSION);
        assertEquals(7, com.nishiyu.lunex.script.lang.run.Snapshot.FORMAT_VERSION);
    }

    // ==========================================
    // 整形・編集
    // ==========================================

    @Test
    void formatterWritesTuples() {
        String src = program("""
                (  int X,int   Z )  p ;
                static ( int,string ) [ ] F( ( int , int )? t )=>[ ( 1,"a" ) ];
                """, """
                var( a,b )=( 1,2 );
                ( a,b )=( b,a );
                (int c,var( d,_ ))=(1,(2,3));
                var t=(X:1,Name :"n");
                foreach(var( k,v )in new Dictionary<string,(int,int)>( )) { }
                foreach(( int q,var r )in new List<(int,int)>()) { }
                for(var( i,j )=(0,1);i<j;(i,j)=(i+1,j)) { }
                var u=((a<b),c>d,a<b);
                var w=(a<b,c>d);
                List<(int A,List<(int,int)> B)> n=[];
                Action s = ()=>( a,b )=( b,a );
                """);
        String out = ScriptTestSupport.format(src);
        for (String line : List.of("(int X, int Z) p;", "static (int, string)[] F((int, int)? t) => [(1, \"a\")];", "var (a, b) = (1, 2);", "(a, b) = (b, a);",
                "(int c, var (d, _)) = (1, (2, 3));", "var t = (X: 1, Name: \"n\");", "foreach (var (k, v) in new Dictionary<string, (int, int)>()) {}",
                "foreach ((int q, var r) in new List<(int, int)>()) {}", "for (var (i, j) = (0, 1); i < j; (i, j) = (i + 1, j)) {}",
                "var u = ((a < b), c > d, a < b);", "var w = (a < b, c > d);", "List<(int A, List<(int, int)> B)> n = [];", "Action s = () => (a, b) = (b, a);")) {
            assertTrue(out.contains(line + "\n"), line + "\n" + out);
        }
        assertEquals(out, ScriptTestSupport.format(out), "整形は 2 回目で変わらない");
        assertEquals(AstDump.dump(ScriptTestSupport.parseClean(src).program()).replaceAll("\\s+", " "),
                AstDump.dump(ScriptTestSupport.parseClean(out).program()).replaceAll("\\s+", " "));
    }

    private static List<String> complete(String src) {
        int at = src.indexOf('|');
        return Completion.complete(Source.of(src.substring(0, at) + src.substring(at + 1)), at, ScriptRunner.DECLS).items().stream()
                .map(Completion.Item::label).toList();
    }

    @Test
    void completionAndHoverKnowTuples() {
        assertEquals(List.of("Item2", "ToString", "X"), complete(program("", "var t = (X: 1, 2); var a = t.|;")));
        List<String> kv = complete(program("", "foreach (var kv in new Dictionary<string, int>()) { var a = kv.|; }"));
        assertEquals(List.of("Key", "ToString", "Value"), kv);
        assertTrue(complete(program("", "Dictionary<string, int> d = new(); var a = d.|;")).containsAll(List.of("Keys", "Where", "First", "Sum")));
        assertTrue(complete(program("", "var (first, second) = (1, 2); var a = |;")).containsAll(List.of("first", "second")));
        assertTrue(complete(program("", "foreach (var (k, v) in new Dictionary<string, int>()) { var a = |; }")).containsAll(List.of("k", "v")));
        assertTrue(complete(program("", "|")).contains("KeyValuePair"));
        String src = program("", "var t = (X: 1, \"a\"); foreach (var (k, v) in new Dictionary<string, int>()) Console.WriteLine(k + v + t.X);");
        Source s = Source.of(src);
        assertEquals("(int X, string)", Hover.at(s, src.indexOf("t = ("), ScriptRunner.DECLS).type());
        assertEquals("string", Hover.at(s, src.indexOf("k, v"), ScriptRunner.DECLS).type());
        assertEquals("int", Hover.at(s, src.indexOf("v + t"), ScriptRunner.DECLS).type());
        assertEquals("int", Hover.at(s, src.indexOf("X);"), ScriptRunner.DECLS).type());
    }

    private static Refactor.Result rename(String src, String from, String to) {
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        assertEquals(List.of(), a.diagnostics());
        BlockTree tree = BlockTree.of(a.syntax());
        for (int i = 0; i < tree.size(); i++) {
            if (tree.node(i) instanceof Ast.Ident id && id.name.equals(from)) return Refactor.rename(tree, a.check(), ScriptRunner.DECLS, i, to);
        }
        throw new AssertionError(from);
    }

    @Test
    void renamingDeconstructedVariables() {
        String src = program("", "var (a, b) = (1, 2); (a, b) = (b, a); foreach (var (k, v) in new Dictionary<string, int>()) Console.WriteLine(k + v + a);");
        assertTrue(rename(src, "a", "first").text().contains("(first, b) = (b, first);"));
        assertTrue(rename(src, "k", "key").text().contains("foreach (var (key, v) in new Dictionary<string, int>()) Console.WriteLine(key + v + a);"));
        assertFalse(rename(src, "a", "b").ok());
        // 変数の名前から決まった要素の名前（t.a）を使っていれば、変えると意味が変わるので止める
        assertFalse(rename(program("", "int a = 1; var t = (a, 2); Console.WriteLine(t.a);"), "a", "z").ok());
    }

    @Test
    void extractingStatementsWithTuples() {
        String src = program("", "(int X, string S) t = (1, \"a\");\nint n = 1;\nConsole.WriteLine(t.X);\n(n, _) = (2, 3);\nConsole.WriteLine(n);");
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        assertEquals(List.of(), a.diagnostics());
        BlockTree tree = BlockTree.of(a.syntax());
        BlockTree.StmtList body = tree.lists().stream().filter(l -> l.items().size() == 5).findFirst().orElseThrow();
        Refactor.Result r = Refactor.extract(tree, a.check(), ScriptRunner.DECLS, body.ref(), 2, 2, "Show");
        assertTrue(r.ok() && r.text().contains("void Show((int X, string S) t)"), r.reason() + " " + r.detail() + r.text());
        assertEquals("assigns_outer", Refactor.extract(tree, a.check(), ScriptRunner.DECLS, body.ref(), 3, 3, "Show").reason());
    }

    @Test
    void blocksShowAndEditTuples() {
        String src = program("", "var (a, _) = (1, 2);\n(a, int b) = (b: 3, 4);\nforeach (var (k, v) in new Dictionary<string, int>()) {\nConsole.WriteLine(k);\n}");
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        assertEquals(List.of(), a.diagnostics());
        BlockTree tree = BlockTree.of(a.syntax());
        List<BlockView.Var> vars = new ArrayList<>();
        String text = flatten(BlockView.build(tree, a.check()), vars);
        assertTrue(text.contains("var ( a , _ ) = ( 1 , 2 )"), text);
        assertTrue(text.contains("( a , int b ) = ( b : 3 , 4 )"), text);
        assertTrue(text.contains("foreach var ( k , v ) in new Dictionary<string, int> ( )"), text);
        Map<String, String> types = new LinkedHashMap<>();
        for (BlockView.Var v : vars) {
            types.put(v.name(), v.type());
            assertTrue(v.from() < v.to(), v.toString());
        }
        assertEquals("int", types.get("a"));
        assertEquals("string", types.get("k"));
        BlockView.Var k = vars.stream().filter(v -> v.name().equals("k")).findFirst().orElseThrow();
        assertTrue(k.from() <= src.indexOf("k);") && src.indexOf("k);") < k.to());
        for (int i = 0; i < tree.size(); i++) {
            if (tree.node(i) instanceof Ast.DeclExpr d && d.name.name.equals("a")) {
                assertFalse(BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(d.name), "1 + 1")).ok(), "名前の所に式は置けない");
            }
            if (tree.node(i) instanceof Ast.NumberLit n && n.raw.equals("2")) {
                BlockEdit.Result r = BlockEdit.apply(tree, new BlockEdit.Replace(i, "a > 1 ? 5 : 6"));
                assertTrue(r.ok(), r.reason() + r.detail());
            }
            if (tree.node(i) instanceof Ast.TupleExpr t && t.form == Ast.TupleExpr.Form.PLAIN && t.elements.get(0) instanceof Ast.NumberLit) {
                assertTrue(BlockEdit.apply(tree, new BlockEdit.Replace(i, "true ? (1, 2) : (3, 4)")).ok());
            }
        }
    }

    private static String flatten(BlockView.View v, List<BlockView.Var> vars) {
        StringBuilder sb = new StringBuilder();
        flatten(v, sb, vars);
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    private static void flatten(BlockView.View v, StringBuilder sb, List<BlockView.Var> vars) {
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                switch (p) {
                    case BlockView.Text t -> sb.append(' ').append(t.text());
                    case BlockView.Name n -> sb.append(' ').append(n.text());
                    case BlockView.Var var -> {
                        vars.add(var);
                        sb.append(' ').append(var.name());
                    }
                    case BlockView.Slot s -> {
                        if (s.child() != null) flatten(s.child(), sb, vars);
                    }
                    case BlockView.Body b -> {
                        for (BlockView.View item : b.items()) flatten(item, sb, vars);
                    }
                }
            }
        }
    }
}
