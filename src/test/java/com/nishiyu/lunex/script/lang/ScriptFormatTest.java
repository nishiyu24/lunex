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
 * PC-6f: 書式（補間の {@code {x,8:F1}}・{@code ToString}・{@code string.Format}）と、数の読み取り（{@code Parse}・{@code TryParse(s, out var n)}）。
 * C# と同じ意味のものは {@link CSharpAgreementTest}・{@link CSharpRunTest}・{@code NumbersMatchDotNetTest} が本物の C# と比べる。
 * ここでは Lunex だけが決めること（診断の種類・実行時の誤り・保存と復元・予算の中断・条件・整形・補完・ブロック・ID）を確かめる。
 */
class ScriptFormatTest {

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

    private static List<String> errors(String body) {
        ScriptRunner r = ScriptRunner.start(program("", body), BIG);
        r.ticks(2);
        return r.errorIds();
    }

    // ==========================================
    // 検査
    // ==========================================

    /** 誤り 1 つに診断 1 つ（種類も決めたもの）。 */
    @Test
    void misuseGetsOneIntendedDiagnostic() {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("bool b = true; Console.WriteLine($\"{b ? 1 : 2}\");", "interpolation_conditional");
        cases.put("Console.WriteLine($\"{1:}\");", "invalid_format");
        cases.put("Console.WriteLine($\"{1.5:D3}\");", "invalid_format");
        cases.put("Console.WriteLine($\"{1.5:Q}\");", "invalid_format");
        cases.put("Console.WriteLine($\"{true:F1}\");", "invalid_format");
        cases.put("Console.WriteLine($\"{Direction.Up:D}\");", "invalid_format");
        cases.put("Console.WriteLine(1.5.ToString(\"X\"));", "invalid_format");
        cases.put("double? d = 1.5; Console.WriteLine(d?.ToString(\"X\"));", "invalid_format");
        cases.put("Console.WriteLine($\"{1.5:0.00}\");", "unsupported_format");
        cases.put("Console.WriteLine($\"{1.5:F1 }\");", "unsupported_format");
        cases.put("Console.WriteLine($\"{1.5:F100}\");", "unsupported_format");
        cases.put("Console.WriteLine(1.5.ToString(\"0.0\"));", "unsupported_format");
        cases.put("dynamic d = 1; Console.WriteLine($\"{d:0.0}\");", "unsupported_format");
        cases.put("int w = 5; Console.WriteLine($\"{1,w}\");", "invalid_width");
        cases.put("Console.WriteLine($\"{1,2.5}\");", "invalid_width");
        cases.put("Console.WriteLine($\"{1,-32768}\");", "invalid_width");
        cases.put("Console.WriteLine(out var n);", "out_argument");
        cases.put("Math.Abs(out var n); Console.WriteLine(n);", "no_matching_overload,out_argument");
        cases.put("int n = 1; int.TryParse(\"5\", n);", "out_required");
        cases.put("Pos p = new Pos(1, 2, 3); int.TryParse(\"5\", out p.X);", "out_target");
        cases.put("int[] a = [0]; int.TryParse(\"5\", out a[0]);", "out_target");
        cases.put("int.TryParse(\"5\", out double d);", "type_mismatch");
        cases.put("double d = 0; int.TryParse(\"5\", out d);", "type_mismatch");
        cases.put("int.TryParse(\"5\", out n);", "assign_to_undeclared");
        cases.put("foreach (var i in new List<int>()) int.TryParse(\"5\", out i);", "assign_to_iteration_variable");
        cases.put("bool a = true; if (a && int.TryParse(\"5\", out var n)) { } Console.WriteLine(n);", "unassigned");
        cases.put("int.TryParse(n.ToString(), out var n);", "use_before_declaration");
        cases.put("int.TryParse(\"5\", out var n); int G() => n; Console.WriteLine(G());", "pattern_variable_capture");
        cases.put("Func<string, bool> f = int.TryParse;", "not_a_method_group");
        cases.put("var f = string.Format;", "not_a_method_group");
        cases.put("var f = int.Parse;", "annotation_required");
        cases.put("dynamic d = 1; Console.WriteLine(string.Format(\"{0}\", d));", "format_argument");
        cases.put("Console.WriteLine(string.Format(\"{0}\", null));", "format_argument");
        cases.put("Console.WriteLine(int.Nope);", "unknown_property");
        cases.put("int x = int.MaxValue + 1;", "constant_overflow");
        cases.put("int x = 1; Console.WriteLine(x is double.NaN);", "pattern_nan");
        cases.put("string? s = null; int n = int.Parse(s);", "type_mismatch");
        List<String> wrong = new ArrayList<>();
        cases.forEach((body, code) -> {
            String got = String.join(",", codes("", body));
            if (!got.equals(code)) wrong.add(body + " → " + got + "（期待: " + code + "）");
        });
        assertEquals(List.of(), wrong);
    }

    /** 書式の誤りは、書式だけに印が付く。 */
    @Test
    void formatDiagnosticsPointAtTheFormat() {
        String src = program("", "Console.WriteLine($\"a{1.5,8:0.00}b\");");
        Diagnostic d = LunexScript.analyze(src, ScriptRunner.DECLS).diagnostics().get(0);
        assertEquals(":0.00", src.substring(d.span().start(), d.span().end()));
    }

    @Test
    void parsingInsideConditionsFollowsTheObserverRules() {
        Declarations decls = Declarations.standard().namespace("Bt").opaque("Node")
                .member("Bt", "Check", "Node (observe Func<bool> condition)").entry("Node ()", "AiScript").build();
        String head = "public class P : AiScript {\nint n = 0;\nstring s = \"5\";\npublic override Node Main() {\n";
        assertEquals(List.of(), ids(head + "return Bt.Check(() => int.TryParse(s, out var v) && v > n && $\"{v,3:D2}\" != s && double.Parse(s) > 1);\n}\n}\n", decls));
        assertEquals(List.of(), ids(head + "return Bt.Check(() => int.TryParse(s, out _));\n}\n}\n", decls));
        // 外の変数への out は代入と同じ
        assertEquals(List.of("observer_assign"), ids(head + "return Bt.Check(() => int.TryParse(s, out n));\n}\n}\n", decls));
    }

    private static List<String> ids(String src, Declarations decls) {
        return LunexScript.analyze(src, decls).diagnostics().stream().map(d -> d.code().id()).toList();
    }

    // ==========================================
    // 実行
    // ==========================================

    @Test
    void failuresAreRuntimeErrors() {
        assertEquals(List.of("invalid_number"), errors("Console.WriteLine(int.Parse(\"x\"));"));
        assertEquals(List.of("invalid_number"), errors("Console.WriteLine(double.Parse(\"\"));"));
        assertEquals(List.of("overflow"), errors("Console.WriteLine(int.Parse(\"2147483648\"));"));
        assertEquals(List.of("invalid_format"), errors("string f = \"D\"; Console.WriteLine(1.5.ToString(f));"));
        assertEquals(List.of("invalid_format"), errors("dynamic d = 1.5; Console.WriteLine($\"{d:X}\");"));
        assertEquals(List.of("format_not_supported"), errors("string f = \"0.00\"; Console.WriteLine(1.5.ToString(f));"));
        assertEquals(List.of("format_not_supported"), errors("Console.WriteLine(string.Format(\"{0:X}\", Direction.Up));"));
        assertEquals(List.of("composite_format"), errors("Console.WriteLine(string.Format(\"{0\", 1));"));
        assertEquals(List.of("format_index"), errors("Console.WriteLine(string.Format(\"{1}\", 1));"));
        // 長い幅は、文字を作る前に長さの上限で止まる
        assertEquals(List.of("string_too_long"), errors("Console.WriteLine(string.Format(\"{0,999999}{0,999999}{0,999999}{0,999999}{0,999999}\", 1));"));
        // dynamic の数でない値の書式は、C# と同じく読み飛ばす
        assertEquals(List.of("x|True|", "1.50"), logs("", "dynamic a = \"x\"; dynamic b = true; dynamic? c = null; Console.WriteLine($\"{a:F2}|{b:F2}|{c:F2}\"); dynamic d = 1.5; Console.WriteLine($\"{d:F2}\");"));
        // 失敗しても、それまでの出力と変数は残る
        ScriptRunner r = ScriptRunner.start(program("", "Console.WriteLine(\"a\"); int n = int.Parse(\"1x\"); Console.WriteLine(n);"));
        r.ticks(1);
        assertEquals(List.of("a"), r.logs);
        assertTrue(r.reported.get(0).describe(r.program.source()).contains("1x"));
    }

    private static final String HEAVY = program("""
            int seen = 0;
            string Row(string name, double value) => $"{name,-6}|{value,10:N2}|{value:E1}";
            """, """
            List<string> lines = ["a=1", "b=x", "c=30", "d=", "e=2147483648", "f=-7"];
            List<Func<string>> later = [];
            foreach (var line in lines) {
                var parts = line.Split("=");
                if (int.TryParse(parts[1], out var n) && n != 0) later.Add(() => $"{parts[0]}:{n:D4}");
                else later.Add(() => $"{parts[0]} failed {n}");
                Console.WriteLine(Row(parts[0], double.TryParse(parts[1], out var d) ? d * 1.5 : -1));
            }
            foreach (var f in later) Console.WriteLine(f());
            Console.WriteLine(string.Format("{0,5}{1,-5:X}{2}", seen, 255, lines.Where(l => int.TryParse(l.Substring(2), out _)).Count()));
            RedstoneChanged += (side, power) => {
                if (int.TryParse($"{power}{power}", out seen)) Console.WriteLine($"{later[0]()} {seen:N0} {side,8}");
            };
            """);

    @Test
    void budgetInterruptionsGiveTheSameResult() {
        ScriptRunner whole = ScriptRunner.start(HEAVY, BIG);
        whole.ticks(1);
        assertEquals(13, whole.logs.size(), whole.errorIds() + " " + whole.logs);
        ScriptRunner sliced = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(20).withInstanceBudget(20));
        sliced.ticks(1);
        assertTrue(sliced.logs.isEmpty(), "途中で止まるはず");
        sliced.ticks(300);
        assertEquals(whole.logs, sliced.logs);
    }

    @Test
    void savingAnywhereKeepsGoing() {
        ScriptRunner whole = ScriptRunner.start(HEAVY, BIG);
        whole.ticks(1);
        ScriptRunner r = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(7).withInstanceBudget(7));
        for (int i = 0; i < 400; i++) {
            r.ticks(1);
            r.saveAndRestore(); // TryParse の結果を変数へ入れる途中・書式を付ける途中など
        }
        assertEquals(List.of(), r.errorIds());
        assertEquals(whole.logs, r.logs);
        for (ScriptRunner x : List.of(whole, r)) {
            x.dispatch("RedstoneChanged", ScriptRunner.direction("Up"), 15);
            x.ticks(30);
        }
        assertEquals("a:0001 1,515       Up", whole.logs.get(13));
        assertEquals(whole.logs, r.logs);
    }

    @Test
    void theProgramIdFollowsTheFormat() {
        CompiledProgram a = ScriptRunner.compile(program("", "int.TryParse(\"1\", out var n); Console.WriteLine($\"{n,5:F1}\");"));
        assertEquals(a.id(), ScriptRunner.compile(program("", "int.TryParse(\"1\",  out  int m); // 名前だけ違う\nConsole.WriteLine($\"{ m , 5 :F1}\");")).id());
        assertNotEquals(a.id(), ScriptRunner.compile(program("", "int.TryParse(\"1\", out var n); Console.WriteLine($\"{n,5:F2}\");")).id());
        assertNotEquals(a.id(), ScriptRunner.compile(program("", "int.TryParse(\"1\", out var n); Console.WriteLine($\"{n,6:F1}\");")).id());
        assertEquals(9, CompiledProgram.LANGUAGE_VERSION);
        assertEquals(9, CompiledProgram.BYTECODE_VERSION);
        assertEquals(7, com.nishiyu.lunex.script.lang.run.Snapshot.FORMAT_VERSION); // 値の形は変わらない
    }

    // ==========================================
    // 整形・編集
    // ==========================================

    @Test
    void formatterWritesFormatsAndOutArguments() {
        String src = program("", """
                string s=$"{ 1.5 , 8 :F1}{ (true?1:2) :D2}{ 3 ,- 4 }{{:F1}}";
                int.TryParse( "5",out  var n );
                int.TryParse( "5" ,out int m);
                int.TryParse(s:"5",result:out _);
                int x=int . MaxValue;
                """);
        String out = ScriptTestSupport.format(src);
        for (String line : List.of("string s = $\"{1.5,8:F1}{(true ? 1 : 2):D2}{3,-4}{{:F1}}\";", "int.TryParse(\"5\", out var n);", "int.TryParse(\"5\", out int m);",
                "int.TryParse(s: \"5\", result: out _);", "int x = int.MaxValue;")) {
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
    void completionAndHoverKnowParsing() {
        assertEquals(List.of("MaxValue", "MinValue", "Parse", "TryParse"), complete(program("", "var a = int.|;")));
        assertTrue(complete(program("", "var a = double.|;")).containsAll(List.of("IsNaN", "NaN", "Parse", "PositiveInfinity", "TryParse")));
        assertTrue(complete(program("", "var a = string.|;")).contains("Format"));
        assertTrue(complete(program("", "if (int.TryParse(\"1\", out var value)) Console.WriteLine(|);")).contains("value"));
        assertTrue(complete(program("", "int.TryParse(\"1\", |)")).contains("out"));
        // 書式の中では出さない。幅の後・置換の中では出す
        assertEquals(List.of(), complete(program("", "int value = 1; Console.WriteLine($\"{value:F|}\");")));
        assertTrue(complete(program("", "int value = 1; Console.WriteLine($\"{va|:F1}\");")).contains("value"));
        String src = program("", "int.TryParse(\"1\", out var n); Console.WriteLine($\"{n:D2}\");");
        Source s = Source.of(src);
        assertEquals("int", Hover.at(s, src.indexOf("n);"), ScriptRunner.DECLS).type());
        assertEquals("int", Hover.at(s, src.indexOf("n:D2"), ScriptRunner.DECLS).type());
        assertTrue(Hover.at(s, src.indexOf("TryParse"), ScriptRunner.DECLS).type().contains("bool (string? s, out int result)"));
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
    void renamingOutVariables() {
        String src = program("", "if (int.TryParse(\"1\", out var n)) Console.WriteLine($\"{n:D2}\"); int.TryParse(\"2\", out n); int k = n;");
        String text = rename(src, "n", "level").text();
        assertTrue(text.contains("out var level)") && text.contains("{level:D2}") && text.contains("out level);") && text.contains("k = level;"), text);
        assertFalse(rename(src, "n", "k").ok());
    }

    @Test
    void extractingStatementsWithOutArguments() {
        String src = program("", "int n = 1;\nint.TryParse(\"5\", out n);\nif (int.TryParse(\"6\", out var m)) Console.WriteLine(m + n);");
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        assertEquals(List.of(), a.diagnostics());
        BlockTree tree = BlockTree.of(a.syntax());
        BlockTree.StmtList body = tree.lists().stream().filter(l -> l.items().size() == 3).findFirst().orElseThrow();
        assertEquals("assigns_outer", Refactor.extract(tree, a.check(), ScriptRunner.DECLS, body.ref(), 1, 1, "Show").reason());
        Refactor.Result r = Refactor.extract(tree, a.check(), ScriptRunner.DECLS, body.ref(), 2, 2, "Show");
        assertTrue(r.ok() && r.text().contains("void Show(int n)"), r.reason() + " " + r.detail() + r.text());
    }

    @Test
    void blocksShowAndEditOutArguments() {
        String src = program("", "int k = 0;\nif (int.TryParse(\"1\", out var n)) {\nConsole.WriteLine($\"{n,4:D2}\");\n}\nint.TryParse(\"2\", out k);\nint.TryParse(\"3\", out _);");
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        assertEquals(List.of(), a.diagnostics());
        BlockTree tree = BlockTree.of(a.syntax());
        List<BlockView.Var> vars = new ArrayList<>();
        String text = flatten(BlockView.build(tree, a.check()), vars);
        assertTrue(text.contains("int.TryParse ( \"1\" , out var n )"), text);
        assertTrue(text.contains("int.TryParse ( \"2\" , out k )"), text);
        assertTrue(text.contains("$\"{n,4:D2}\""), text);
        BlockView.Var n = vars.stream().filter(v -> v.name().equals("n")).findFirst().orElseThrow();
        assertEquals("int", n.type());
        assertTrue(n.from() <= src.indexOf("n,4") && src.lastIndexOf("out _") < n.to(), "if の条件の out var は、囲むブロックの終わりまで: " + n);
        for (int i = 0; i < tree.size(); i++) {
            if (tree.node(i) instanceof Ast.StringLit s && s.value.equals("1")) {
                BlockEdit.Result r = BlockEdit.apply(tree, new BlockEdit.Replace(i, "k.ToString()"));
                assertTrue(r.ok() && r.text().contains("int.TryParse(k.ToString(), out var n)"), r.reason() + r.detail());
            }
            if (tree.node(i) instanceof Ast.DeclExpr d) assertFalse(BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(d.name), "1 + 1")).ok());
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
