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
 * PC-6d: 自分で書く {@code record} と {@code with}。C# と同じ意味のものは {@link CSharpAgreementTest}・{@link CSharpRunTest} が
 * 本物の C# と比べる。ここでは Lunex だけが決めること（診断の種類・保存と復元・予算の中断・条件・深い鎖・整形・補完・ブロック・ID）を確かめる。
 */
class ScriptRecordTest {

    private static final Limits BIG = Limits.DEFAULT.withTaskBudget(5_000_000).withInstanceBudget(5_000_000).withTickBudget(5_000_000);

    /** クラスのメンバーと Main の本体からプログラムを作る。 */
    private static String program(String members, String body) {
        return "public class Program : ComputerScript {\n" + members + "\npublic override void Main() {\n" + body + "\n}\n}\n";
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

    @Test
    void misuseGetsTheIntendedDiagnostic() {
        String w = "record W(int X, int Y); ";
        String m = "record W(int X) { int Priv() => X; public int Pub() => X; } ";
        Map<String[], String> cases = new LinkedHashMap<>();
        cases.put(new String[]{"", "record W(int X);"}, "record_place");
        cases.put(new String[]{"record struct W(int X);", ""}, "record_form");
        cases.put(new String[]{"record class W(int X);", ""}, "record_form");
        cases.put(new String[]{"record W<T>(T X);", ""}, "record_form");
        cases.put(new String[]{w + "record V(int Z) : W(1, 2);", ""}, "record_form");
        cases.put(new String[]{"record W;", ""}, "expected");
        cases.put(new String[]{"record W { }", ""}, "expected");
        cases.put(new String[]{"record W(int X) { int y = 1; }", ""}, "record_member");
        cases.put(new String[]{"record W(int X) { const int K = 1; }", ""}, "record_member");
        cases.put(new String[]{"record W(int X) { class C { } }", ""}, "record_member");
        cases.put(new String[]{"record W(int X) { record V(int Y); }", ""}, "record_place");
        cases.put(new String[]{"record W(int X) { static int F() => 1; }", ""}, "modifier_not_allowed");
        cases.put(new String[]{"static record W(int X);", ""}, "modifier_not_allowed");
        cases.put(new String[]{"record W(int ToString);", ""}, "record_member_name");
        cases.put(new String[]{"record W(int W);", ""}, "record_member_name");
        cases.put(new String[]{"record W(int X) { public bool Equals(W o) => true; }", ""}, "record_member_name");
        cases.put(new String[]{"record W(int X) { public int F() => 1; public int F(int a) => 1; }", ""}, "duplicate_declaration");
        cases.put(new String[]{"record W(int X) { public int X() => 1; }", ""}, "duplicate_declaration");
        cases.put(new String[]{"record Pos(int X);", ""}, "type_name_taken");
        cases.put(new String[]{"record Console(int X);", ""}, "type_name_taken");
        cases.put(new String[]{"record List(int X);", ""}, "type_name_taken");
        cases.put(new String[]{"record Program(int X);", ""}, "type_name_taken");
        cases.put(new String[]{w, "W a = new W(1);"}, "argument_count");
        cases.put(new String[]{w, "W a = new W(1, Z: 2);"}, "unknown_parameter");
        cases.put(new String[]{w, "W a = new W(1, 2); a.X = 3;"}, "record_init_only");
        cases.put(new String[]{"record W(int X) { public void F() { X = 1; } }", ""}, "record_init_only");
        cases.put(new String[]{w, "W a = new W(1, 2) with { Z = 3 };"}, "unknown_property");
        cases.put(new String[]{w, "W a = new W(1, 2) with { X = 3, X = 4 };"}, "duplicate_initializer");
        cases.put(new String[]{w, "W a = new W(1, 2) with { X = \"a\" };"}, "type_mismatch");
        cases.put(new String[]{w, "W? a = null; W b = a with { X = 1 };"}, "possibly_null");
        cases.put(new String[]{"", "int x = 1; var y = x with { A = 1 };"}, "with_not_record");
        cases.put(new String[]{"", "dynamic d = 1; var y = d with { A = 1 };"}, "with_not_record");
        cases.put(new String[]{w, "W a = new W(1, 2); a with { X = 1 };"}, "invalid_expression_statement");
        cases.put(new String[]{w, "var a = W;"}, "type_as_value");
        cases.put(new String[]{w, "Console.WriteLine(new W(1, 2)[\"X\"]);"}, "index_type");
        cases.put(new String[]{m, "Console.WriteLine(new W(1).Priv());"}, "inaccessible_member");
        cases.put(new String[]{m, "Func<int> f = new W(1).Pub;"}, "record_method_group");
        cases.put(new String[]{"record W(int X) { int A() => X; public Func<int> B() => A; }", ""}, "record_method_group");
        cases.put(new String[]{"int n = 1; record W(int X) { public int F() => n; }", ""}, "instance_from_record");
        cases.put(new String[]{"int G() => 1; record W(int X) { public int F() => G(); }", ""}, "instance_from_record");
        cases.put(new String[]{"record W(int X) { public void F() { echo(\"a\"); } }", ""}, "instance_from_record");
        cases.put(new String[]{"int n = 1; record W(int X) { public void F() { n = 2; } }", ""}, "instance_from_record");
        cases.put(new String[]{"record W(int X) { public int F() => this.Y; }", ""}, "unknown_property");
        cases.put(new String[]{"record W(int X) { public int Twice => X * 2; }", ""}, "record_member");
        cases.put(new String[]{w + "public W Get() => new W(1, 2);", ""}, "inconsistent_accessibility");
        cases.put(new String[]{"enum E { A } public record W(E X);", ""}, "inconsistent_accessibility");
        cases.put(new String[]{"record V(int X); public record W(int X) { public V? F() => null; }", ""}, "inconsistent_accessibility");
        cases.put(new String[]{"record W(int X, int Y = 1 + Math.Abs(2));", ""}, "not_constant");
        cases.put(new String[]{"record W(int X = 1, int Y);", ""}, "required_after_optional");
        cases.put(new String[]{w, "Dictionary<W, int> d = new();"}, "dictionary_key");
        cases.put(new String[]{"record W(int[] X);", "Console.WriteLine(new W([1]));"}, "type_mismatch");
        cases.put(new String[]{"const int A = B; const int B = A;", ""}, "constant_cycle");
        List<String> wrong = new ArrayList<>();
        for (var e : cases.entrySet()) {
            List<String> got = codes(e.getKey()[0], e.getKey()[1]);
            if (!got.contains(e.getValue())) wrong.add(e.getKey()[0] + " @@ " + e.getKey()[1] + " → " + got + "（期待: " + e.getValue() + "）");
        }
        assertEquals(List.of(), wrong);
    }

    @Test
    void oneMistakeGivesOneDiagnostic() {
        assertEquals(List.of("record_init_only"), codes("record W(int X);", "W a = new W(1); a.X = 3;"));
        assertEquals(List.of("inaccessible_member"), codes("record W(int X) { int F() => X; }", "Console.WriteLine(new W(1).F());"));
        assertEquals(List.of("unknown_property"), codes("record W(int X);", "Console.WriteLine(new W(1).Y);"));
        assertEquals(List.of("type_mismatch"), codes("record W(int X) { public int F() => \"a\"; }", "new W(1).F(); new W(2).F();"));
        assertEquals(List.of("with_not_record"), codes("", "var y = 1 with { A = 1 };"));
        assertEquals(List.of("constant_cycle"), codes("const int A = A;", ""));
    }

    @Test
    void recordMethodsFollowTheObserverRules() {
        Declarations decls = Declarations.standard().namespace("Bt").opaque("Node")
                .member("Bt", "Check", "Node (observe Func<bool> condition)").entry("Node ()", "AiScript").build();
        String head = "public class P : AiScript {\nList<int> log = [];\nrecord W(int X) {\n"
                + "public bool Near(int d) => X < d;\npublic bool Loud() { Console.WriteLine(X); return true; }\n}\n"
                + "public override Node Main() {\nW w = new W(1);\n";
        // 項目を読む・new・with・値を読むだけのメソッドは条件の中で使える
        assertEquals(List.of(), ids(head + "return Bt.Check(() => (w with { X = 2 }).Near(3) && new W(5) != w);\n}\n}\n", decls));
        assertEquals(List.of("observer_call"), ids(head + "return Bt.Check(() => w.Loud());\n}\n}\n", decls));
    }

    private static List<String> ids(String src, Declarations decls) {
        return LunexScript.analyze(src, decls).diagnostics().stream().map(d -> d.code().id()).toList();
    }

    // ==========================================
    // 実行
    // ==========================================

    @Test
    void jsonAndDynamicRoundTrip() {
        assertEquals(List.of(
                "{\"Name\":\"a\",\"At\":{\"X\":1,\"Y\":2,\"Z\":3},\"Next\":null}",
                "Stop { Name = b, At = Pos { X = 4, Y = 5, Z = 6 }, Next =  }",
                "True", "1", "True"),
                logs("record Stop(string Name, Pos At, Stop? Next = null);", """
                        Stop s = new Stop("a", new Pos(1, 2, 3));
                        Console.WriteLine(Json.Stringify(s));
                        dynamic d = Json.Parse("{\\"Name\\":\\"b\\",\\"At\\":{\\"X\\":4,\\"Y\\":5,\\"Z\\":6}}");
                        Stop t = d;
                        Console.WriteLine(t);
                        d.Name = "changed";
                        Console.WriteLine(t.Name == "b");
                        dynamic boxed = s;
                        Console.WriteLine(boxed.At.X);
                        Stop back = boxed;
                        Console.WriteLine(back == s);
                        """));
    }

    @Test
    void recordsInsideDynamicCannotBeChangedOrMisread() {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("d.X = 5;", "record_init_only");
        cases.put("d.Q = 5;", "record_no_property");
        cases.put("Console.WriteLine(d.Q);", "record_no_property");
        cases.put("Console.WriteLine(d[\"X\"]);", "json_not_container");
        cases.put("d[\"X\"] = 1;", "json_not_container");
        cases.put("V v = d;", "json_type");
        for (var e : cases.entrySet()) {
            ScriptRunner r = ScriptRunner.start(program("record W(int X); record V(int X);",
                    "W w = new W(1); Message += s => Console.WriteLine(w); dynamic d = w; " + e.getKey()));
            r.ticks(1);
            assertEquals(List.of(e.getValue()), r.errorIds(), e.getKey());
        }
    }

    @Test
    void aMissingJsonPropertyIsAnErrorEvenWithADefault() {
        // 既定値は new で省いたときだけ（dynamic からの変換では使わない）
        ScriptRunner r = ScriptRunner.start(program("record W(int X, int Y = 2);", "W w = Json.Parse(\"{\\\"X\\\":1}\");"));
        r.ticks(1);
        assertEquals(List.of("json_type"), r.errorIds());
    }

    @Test
    void errorsInsideRecordMethodsNameTheRecord() {
        ScriptRunner r = ScriptRunner.start(program("record W(int X) { public int Div(int d) => X / d; }", "Console.WriteLine(new W(1).Div(0));"));
        r.ticks(1);
        assertEquals(List.of("divide_by_zero"), r.errorIds());
        assertTrue(r.reported.get(0).toString().contains("W.Div") || String.valueOf(r.reported.get(0).getMessage()).contains("W.Div")
                || r.program.functions().stream().anyMatch(f -> f.name.equals("W.Div")));
    }

    @Test
    void deepChainsAndSharedValuesStaySafe() {
        // 深い鎖（Java のスタックを使わない）と、同じ値を何度も共有する形（比べる数が 2 の 40 乗にならない）
        List<String> out = logs("""
                record Node(int V, Node? Next);
                record Pair(Pair? A, Pair? B, int V);
                Node Chain(int n) {
                    Node c = new Node(0, null);
                    for (int i = 1; i < n; i++) c = new Node(i, c);
                    return c;
                }
                Pair Tree(int n, int leaf) {
                    Pair p = new Pair(null, null, leaf);
                    for (int i = 0; i < n; i++) p = new Pair(p, p, 0);
                    return p;
                }
                """, """
                Node a = Chain(30000);
                Node b = Chain(30000);
                Console.WriteLine(a == b);
                Console.WriteLine(a == b with { V = 1 });
                Console.WriteLine(a.ToString().Length > 30000);
                dynamic d = a;
                Node again = d;
                Console.WriteLine(again == a);
                Console.WriteLine(Tree(40, 1) == Tree(40, 1));
                Console.WriteLine(Tree(40, 1) == Tree(40, 2));
                """);
        assertEquals(List.of("True", "False", "True", "True", "True", "False"), out);
        // 文字にすると指数に長くなる形は、文字列の長さの上限で止まる
        ScriptRunner r = ScriptRunner.start(program("record Pair(Pair? A, Pair? B);",
                "Pair p = new Pair(null, null); for (int i = 0; i < 40; i++) p = new Pair(p, p); string s = p.ToString();"));
        r.ticks(2);
        assertEquals(List.of("string_too_long"), r.errorIds());
    }

    @Test
    void cyclesThroughDynamicValuesTerminate() {
        String make = "dynamic o = Json.Parse(\"{}\"); D d = new D(o); o.Self = d; dynamic p = Json.Parse(\"{}\"); D e = new D(p); p.Self = e; ";
        assertEquals(List.of("True", "False", "2"), logs("record D(dynamic? V);", make + """
                Console.WriteLine(d == d);
                Console.WriteLine(d == e);
                List<D> l = [d, e, d];
                Console.WriteLine(l.Distinct().Count());
                """));
        for (String use : List.of("Console.WriteLine(d);", "Console.WriteLine(Json.Stringify(d));")) {
            ScriptRunner r = ScriptRunner.start(program("record D(dynamic? V);", make + use), BIG);
            r.ticks(2);
            assertTrue(r.errorIds().size() == 1 || r.logs.size() == 1, use + r.errorIds() + r.logs);
        }
        ScriptRunner r = ScriptRunner.start(program("record D(dynamic? V); D? keep;", make + "keep = d; Ping += n => Console.WriteLine(keep == keep);"), BIG);
        r.ticks(1);
        r.saveAndRestore();
        r.dispatch("Ping", 1);
        r.ticks(1);
        assertEquals(List.of("True"), r.logs);
    }

    @Test
    void crlfRecordsFormatTheSame() {
        String src = program("record   A( int X ) {\npublic int F()=>X;\n}", "A a = new(1) ;\nA b = a with {\nX = 2 };");
        assertEquals(ScriptTestSupport.format(src), ScriptTestSupport.format(src.replace("\n", "\r\n")).replace("\r\n", "\n"));
    }

    @Test
    void runawayRecordRecursionIsStopped() {
        ScriptRunner r = ScriptRunner.start(program("record W(int X) { public int F() => F() + 1; }", "Console.WriteLine(new W(1).F());"));
        r.ticks(2);
        assertEquals(List.of("recursion_limit"), r.errorIds());
    }

    private static final String HEAVY = program("""
            enum Kind { Ore, Gem }
            record Item(string Name, int Count = 1, Kind Kind = Kind.Gem, Item? Next = null) {
                public int Total() {
                    int sum = 0;
                    for (int i = 0; i < Count; i++) sum += Step(i);
                    Func<int> rest = () => Next != null ? Next.Total() : 0;
                    return sum + rest();
                }
                int Step(int i) => i % 2 + (Kind == Kind.Gem ? 1 : 0);
            }
            """, """
            Item item = new("a", 40, Next: new Item("b", Count: 25));
            for (int round = 0; round < 3; round++) {
                item = item with { Count = item.Count + 1 };
                Console.WriteLine(item.Total());
            }
            Console.WriteLine(item);
            RedstoneChanged += (side, power) => Console.WriteLine(item with { Count = power });
            """);

    @Test
    void budgetInterruptionsGiveTheSameResult() {
        ScriptRunner whole = ScriptRunner.start(HEAVY, BIG);
        whole.ticks(1);
        assertEquals(4, whole.logs.size(), whole.errorIds().toString());
        ScriptRunner sliced = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(100).withInstanceBudget(100));
        sliced.ticks(1);
        assertTrue(sliced.logs.isEmpty(), "途中で止まるはず");
        sliced.ticks(300);
        assertEquals(whole.logs, sliced.logs);
    }

    @Test
    void savingInTheMiddleOfARecordMethodKeepsGoing() {
        ScriptRunner whole = ScriptRunner.start(HEAVY, BIG);
        whole.ticks(1);
        ScriptRunner r = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(60).withInstanceBudget(60));
        for (int i = 0; i < 400; i++) {
            r.ticks(1);
            if (i < 60) r.saveAndRestore(); // メソッドの途中・ラムダの中・with の間など、いろいろな位置で保存する
        }
        assertEquals(List.of(), r.errorIds());
        assertEquals(whole.logs, r.logs);
        r.dispatch("RedstoneChanged", ScriptRunner.direction("Up"), 7);
        r.ticks(3);
        assertTrue(r.logs.get(r.logs.size() - 1).startsWith("Item { Name = a, Count = 7, Kind = Gem, Next = Item { Name = b,"), r.logs.toString());
    }

    @Test
    void theProgramIdFollowsTheShapeOfRecords() {
        String body = "Console.WriteLine(1);";
        CompiledProgram a = ScriptRunner.compile(program("record W(int X, int Y);", body));
        assertEquals(a.id(), ScriptRunner.compile(program("record W(int X,\n  int Y) ;", body)).id());
        assertNotEquals(a.id(), ScriptRunner.compile(program("record W(int Y, int X);", body)).id());
        assertNotEquals(a.id(), ScriptRunner.compile(program("record W(int X, double Y);", body)).id());
        assertNotEquals(a.id(), ScriptRunner.compile(program("record V(int X, int Y);", body)).id());
        assertEquals(List.of("record W { int X; int Y; }"), a.records().stream().map(t -> t.describe()).toList());
    }

    // ==========================================
    // 整形・編集
    // ==========================================

    @Test
    void formatterWritesRecordsAndWith() {
        String src = program("""
                record   A( int X,int Y=2 ) ;
                public record B(A? Next) {
                    // 数える
                    public int Count()=>Next==null?0:1;


                    int Twice() { return 2; }
                };
                record E() { }
                """, """
                A a = new(1); A b = a with{X=2,Y=3,}; A c = a with { };
                A d = a with {
                    X = 1, // 横
                    Y = 2
                };
                int x = (a with { X = 1 }).X;
                bool e = (a with { X = 1 }) == b;
                """);
        String out = ScriptTestSupport.format(src);
        assertTrue(out.contains("    record A(int X, int Y = 2);\n"), out);
        assertTrue(out.contains("    public record B(A? Next) {\n        // 数える\n        public int Count() => Next == null ? 0 : 1;\n\n"
                + "        int Twice() { return 2; }\n    }\n"), out);
        assertTrue(out.contains("    record E() {}\n"), out);
        assertTrue(out.contains("A b = a with { X = 2, Y = 3 };\n"), out);
        assertTrue(out.contains("A c = a with { };\n"), out);
        assertTrue(out.contains("A d = a with {\n            X = 1, // 横\n            Y = 2\n        };\n"), out);
        assertTrue(out.contains("int x = (a with { X = 1 }).X;\n"), out);
        assertTrue(out.contains("bool e = a with { X = 1 } == b;\n"), out);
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
    void completionKnowsRecords() {
        String w = "record Way(int X, int Z) { public int Dist() => 1; int Hidden() => 2; }";
        assertEquals(List.of("Dist", "ToString", "X", "Z"), complete(program(w, "Way w = new(1, 2); var a = w.|")));
        assertEquals(List.of("X", "Z"), complete(program(w, "Way w = new(1, 2); var a = w with { | };")));
        assertEquals(List.of("X", "Z"), complete(program(w, "Way w = new(1, 2); var a = w with { X = 1, | };")));
        assertEquals(List.of("X", "Y", "Z"), complete(program("", "Pos p = new(1, 2, 3); var a = p with { | };")));
        assertTrue(complete(program(w, "W|")).contains("Way"));
        assertTrue(complete(program(w + " List<|> xs = [];", "")).contains("Way"));
        // メソッドの中では項目と自分のメソッドが見え、クラスのインスタンスのメンバーは見えない
        List<String> inside = complete(program("int field; const int K = 1; static int S() => 1; int Inst() => 1;\n"
                + "record Way(int X) { public int Dist() { var a = |; return 1; } int Hidden() => 2; }", ""));
        assertTrue(inside.containsAll(List.of("X", "Dist", "Hidden", "K", "S", "Console")), inside.toString());
        assertFalse(inside.contains("field"), inside.toString());
        assertFalse(inside.contains("Inst"), inside.toString());
        List<String> hidden = complete(program("record Way(int X) { public int F(Way o) => o.|; int Hidden() => 2; }", ""));
        assertTrue(hidden.contains("Hidden"), hidden.toString());
    }

    @Test
    void hoverShowsPropertiesMethodsAndTheShape() {
        String src = program("record Way(int X, int Z) { public int Dist(int k) => X * k; }", "Way w = new Way(X: 1, 2); int d = w.Dist(3); int z = w.Z;");
        Source s = Source.of(src);
        assertEquals("Way { int X; int Z; }", Hover.at(s, src.indexOf("Way("), ScriptRunner.DECLS).type());
        assertEquals("Way { int X; int Z; }", Hover.at(s, src.indexOf("Way(X:"), ScriptRunner.DECLS).type());
        assertEquals("PROPERTY", Hover.at(s, src.indexOf("X * k"), ScriptRunner.DECLS).kind());
        assertEquals("int", Hover.at(s, src.indexOf("Z;"), ScriptRunner.DECLS).type());
        assertEquals("observe Func<int, int>", Hover.at(s, src.indexOf("Dist(3)"), ScriptRunner.DECLS).type());
    }

    private static BlockTree tree(LunexScript.Analysis a) {
        return BlockTree.of(a.syntax());
    }

    private static Refactor.Result rename(String src, String from, String to) {
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        assertEquals(List.of(), a.diagnostics());
        BlockTree tree = tree(a);
        for (int i = 0; i < tree.size(); i++) {
            if (tree.node(i) instanceof Ast.Ident id && id.name.equals(from)) return Refactor.rename(tree, a.check(), ScriptRunner.DECLS, i, to);
        }
        throw new AssertionError(from);
    }

    @Test
    void renamingAPropertyOrMethodChangesEveryUse() {
        String src = program("record Way(int X, int Z = 0) { public int Dist(int k) => X * k; public int Two() => Dist(k: 2); }",
                "Way w = new Way(X: 1); w = w with { X = 2 }; Console.WriteLine(w.X + w.Dist(k: 3));");
        Refactor.Result p = rename(src, "X", "East");
        assertTrue(p.ok(), p.reason() + " " + p.detail());
        assertFalse(p.text().matches("(?s).*\\bX\\b.*"), p.text());
        Refactor.Result m = rename(src, "Dist", "Scaled");
        assertTrue(m.ok(), m.reason() + " " + m.detail());
        assertFalse(m.text().contains("Dist"), m.text());
        assertTrue(rename(src, "k", "times").text().contains("w.Dist(times: 3)"));
        assertFalse(rename(src, "X", "Z").ok(), "ほかの項目と同じ名前にはできない");
        assertFalse(rename(src, "X", "ToString").ok());
        assertFalse(rename(src, "Way", "Path").ok(), "型の名前の変更はまだない");
    }

    @Test
    void blocksShowAndEditRecords() {
        String src = program("record Way(int X, int Z = 0) {\npublic int Dist() {\nint a = X;\nreturn a;\n}\n}\nrecord Empty() { }\nrecord Bare(int A);",
                "Way w = new Way(1);\nw = w with { X = 2, Z = 3 };");
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        BlockTree tree = tree(a);
        String text = flatten(BlockView.build(tree, a.check()));
        assertTrue(text.contains("record Way ( int X , int Z = 0 ) public int Dist ( ) int a = X"), text);
        assertTrue(text.contains("w with { X = 2 , Z = 3 }"), text);
        List<BlockTree.StmtList> records = tree.lists().stream().filter(l -> l.owner() instanceof Ast.RecordDecl).toList();
        assertEquals(2, records.size(), "本体のある record だけが並びを持つ");
        // 空の本体にも、ある本体にもメソッドを足せる
        for (BlockTree.StmtList l : records) {
            BlockEdit.Result r = BlockEdit.apply(tree, new BlockEdit.Insert(l.ref(), l.items().size(), "public int More() => 1;"));
            assertTrue(r.ok(), r.reason() + " " + r.detail());
            assertEquals(List.of(), LunexScript.analyze(r.text(), ScriptRunner.DECLS).diagnostics(), r.text());
        }
        // record の中のメソッドから切り出すと、record のメソッドになる
        BlockTree.StmtList body = tree.lists().stream().filter(l -> l.kind() == BlockTree.ListKind.BLOCK
                && tree.parent(l.owner()) instanceof Ast.FunctionDecl f && f.name.name.equals("Dist")).findFirst().orElseThrow();
        assertEquals(2, body.items().size());
        // with の値・受け手を置き換える
        for (int i = 0; i < tree.size(); i++) {
            if (tree.node(i) instanceof Ast.WithExpr with) {
                BlockEdit.Result r = BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(with.operand), "true ? w : w"));
                assertTrue(r.ok() && r.text().contains("(true ? w : w) with { X = 2, Z = 3 }"), r.text());
                BlockEdit.Result v = BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(with.inits.get(0).value), "1 + 1"));
                assertTrue(v.ok() && v.text().contains("with { X = 1 + 1, Z = 3 }"), v.text());
                assertFalse(BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(with.inits.get(0).name), "1 + 1")).ok());
            }
        }
    }

    @Test
    void extractingFromARecordMethodMakesARecordMethod() {
        String src = program("record Way(int X) {\npublic void Show() {\nConsole.WriteLine(X);\nConsole.WriteLine(1);\n}\n}", "new Way(1).Show();");
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        BlockTree tree = tree(a);
        BlockTree.StmtList body = tree.lists().stream().filter(l -> l.kind() == BlockTree.ListKind.BLOCK && l.items().size() == 2).findFirst().orElseThrow();
        Refactor.Result r = Refactor.extract(tree, a.check(), ScriptRunner.DECLS, body.ref(), 0, 0, "ShowX");
        assertTrue(r.ok(), r.reason() + " " + r.detail());
        ScriptRunner run = ScriptRunner.start(r.text());
        run.ticks(1);
        assertEquals(List.of("1", "1"), run.logs);
        assertTrue(r.text().indexOf("void ShowX()") < r.text().indexOf("Main()"), r.text());
    }

    private static String flatten(BlockView.View v) {
        StringBuilder sb = new StringBuilder();
        flatten(v, sb);
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    private static void flatten(BlockView.View v, StringBuilder sb) {
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                switch (p) {
                    case BlockView.Text t -> sb.append(' ').append(t.text());
                    case BlockView.Name n -> sb.append(' ').append(n.text());
                    case BlockView.Var var -> sb.append(' ').append(var.name());
                    case BlockView.Slot s -> {
                        if (s.child() != null) flatten(s.child(), sb);
                    }
                    case BlockView.Body b -> {
                        for (BlockView.View item : b.items()) flatten(item, sb);
                    }
                }
            }
        }
    }
}
