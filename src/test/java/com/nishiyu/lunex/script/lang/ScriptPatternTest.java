package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Refactor;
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
 * PC-6b: パターンと {@code switch} 式。C# と同じ意味のものは {@link CSharpAgreementTest}・{@link CSharpRunTest} が本物の C# と比べる。
 * ここでは Lunex だけが決めること（診断の種類・ホストの型の判定・dynamic・保存と復元・整形・ブロック・名前の変更）を確かめる。
 */
class ScriptPatternTest {

    /** Entity・Player・Mob（Player と Mob は Entity の派生）と、Entity を渡すイベント。 */
    private static final Declarations ENTITIES = Declarations.standard()
            .opaque("Entity")
            .opaque("Player", "Entity")
            .opaque("Mob", "Entity")
            .event(null, "Seen", "Action<Entity?>")
            .entry("void ()", "ComputerScript")
            .build();

    private static String program(String members, String body) {
        return "public class Program : ComputerScript {\n" + members + "\npublic override void Main() {\n" + body + "\n}\n}\n";
    }

    private static List<String> codes(String members, String body) {
        List<String> out = new ArrayList<>();
        for (Diagnostic d : LunexScript.analyze(program(members, body), ScriptRunner.DECLS).diagnostics()) out.add(d.code().id());
        return out;
    }

    private static List<String> run(String members, String body) {
        ScriptRunner r = ScriptRunner.start(program(members, body));
        r.ticks(1);
        assertEquals(List.of(), r.reported);
        return r.logs;
    }

    // ==========================================
    // 検査
    // ==========================================

    @Test
    void misuseGetsTheIntendedDiagnostic() {
        Map<String[], String> cases = new LinkedHashMap<>();
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x is > 5 and < 3);"}, "pattern_never_matches");
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x is 1 and 2);"}, "pattern_never_matches");
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x switch { > 0 => 1, 1 => 2, _ => 3 });"}, "subsumed_pattern");
        cases.put(new String[]{"", "int x = 1; switch (x) { case > 0: break; case 1: break; }"}, "subsumed_pattern");
        cases.put(new String[]{"", "int x = 1; switch (x) { case 1: break; case 1: break; }"}, "duplicate_case");
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x is _);"}, "discard_place");
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x is 1 or _);"}, "discard_place");
        cases.put(new String[]{"", "int x = 1; switch (x) { case _: break; }"}, "discard_place");
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x switch { 1 => 1 });"}, "switch_not_exhaustive");
        cases.put(new String[]{"", "double d = 1; Console.WriteLine(d switch { < 0 => 1, >= 0 => 2 });"}, "switch_not_exhaustive");
        cases.put(new String[]{"enum E { A, B }", "E e = E.A; Console.WriteLine(e switch { E.A => 1, E.B => 2 });"}, "switch_not_exhaustive");
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x switch { _ when x > 0 => 1 });"}, "switch_not_exhaustive");
        cases.put(new String[]{"", "int? n = null; Console.WriteLine(n switch { int k => k });"}, "switch_not_exhaustive");
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x is null);"}, "pattern_type");
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x is 1.5);"}, "pattern_type");
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x is double);"}, "pattern_type");
        cases.put(new String[]{"enum E { A }", "E e = E.A; Console.WriteLine(e is 0);"}, "pattern_type");
        cases.put(new String[]{"", "string s = \"a\"; Console.WriteLine(s is > \"a\");"}, "relational_pattern_type");
        cases.put(new String[]{"", "int x = 1; int y = 2; Console.WriteLine(x is y);"}, "pattern_not_constant");
        cases.put(new String[]{"", "dynamic d = 1; Console.WriteLine(d is 1);"}, "pattern_on_dynamic");
        cases.put(new String[]{"", "double d = 1; Console.WriteLine(d is 0.0 / 0.0);"}, "pattern_nan");
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x is 1 or int k);"}, "pattern_variable_place");
        cases.put(new String[]{"", "string? s = null; Console.WriteLine(s switch { not string t => 1, _ => 2 });"}, "pattern_variable_place");
        cases.put(new String[]{"", "int? n = 1; if (n is int k) { } Console.WriteLine(k);"}, "unassigned");
        cases.put(new String[]{"", "int x = 1; switch (x) { case int k when k > 0: case 5: Console.WriteLine(k); break; }"}, "unassigned");
        cases.put(new String[]{"", "int? n = 1; if (n is int k) { } int k = 2;"}, "duplicate_declaration");
        cases.put(new String[]{"", "int? n = 1; if (n is int k) { int G() => k; Console.WriteLine(G()); }"}, "pattern_variable_capture");
        cases.put(new String[]{"", "int x = 1; var r = x switch { 1 => \"a\", 2 => 3, _ => \"c\" };"}, "switch_expression_type");
        cases.put(new String[]{"", "int x = 1; var r = x switch { 1 => 1, _ => null };"}, "switch_expression_type");
        cases.put(new String[]{"", "int x = 1; Console.WriteLine(x is var y);"}, "unsupported_pattern");
        cases.put(new String[]{"", "string s = \"a\"; Console.WriteLine(s is { Length: 1 });"}, "unsupported_pattern");
        List<String> wrong = new ArrayList<>();
        for (var e : cases.entrySet()) {
            List<String> got = codes(e.getKey()[0], e.getKey()[1]);
            if (!got.contains(e.getValue())) wrong.add(e.getKey()[0] + " @@ " + e.getKey()[1] + " → " + got + "（期待: " + e.getValue() + "）");
        }
        assertEquals(List.of(), wrong);
    }

    @Test
    void notExhaustiveNamesAMissingValue() {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("int x = 1; Console.WriteLine(x switch { < 0 => 1, > 0 => 2 });", "0");
        cases.put("bool b = true; Console.WriteLine(b switch { true => 1 });", "false");
        cases.put("E e = E.A; Console.WriteLine(e switch { E.A => 1 });", "E.B");
        cases.put("E e = E.A; Console.WriteLine(e switch { E.A => 1, E.B => 2 });", "(E)");
        cases.put("int? n = 1; n = null; Console.WriteLine(n switch { int k => k });", "null");
        cases.put("string s = \"a\"; Console.WriteLine(s switch { \"a\" => 1 });", "\"");
        List<String> wrong = new ArrayList<>();
        for (var e : cases.entrySet()) {
            String src = program("enum E { A, B }", e.getKey());
            List<String> messages = new ArrayList<>();
            for (Diagnostic d : LunexScript.analyze(src, ScriptRunner.DECLS).diagnostics()) {
                if (d.code() == DiagCode.SWITCH_NOT_EXHAUSTIVE) messages.add(d.message(java.util.Locale.ENGLISH));
            }
            if (messages.size() != 1 || !messages.get(0).contains(e.getValue())) wrong.add(e.getKey() + " → " + messages);
        }
        assertEquals(List.of(), wrong);
    }

    @Test
    void narrowingFollowsTheMatchedValues() {
        // パターンに合った側・合わなかった側で null かどうかが分かる（C# の null 許容の解析と同じ）
        assertEquals(List.of(), codes("", """
                string? s = null;
                if (s is not null) Console.WriteLine(s.Length);
                if (s is "a" or "b") Console.WriteLine(s.Length);
                if (s is not string) return;
                Console.WriteLine(s.Length);
                int? n = null;
                int m = n switch { null => 0, int k => k };
                int? q = n;
                if (q is null) return;
                Console.WriteLine(q + 1);
                int? r = null;
                if (r is int) Console.WriteLine(r + 1);
                Console.WriteLine(q + 1);
                """));
        assertEquals(List.of("possibly_null"), codes("", "string? s = null; if (s is not \"a\") Console.WriteLine(s.Length);"));
    }

    // ==========================================
    // 実行
    // ==========================================

    @Test
    void hostTypesAreTestedByTheirRuntimeType() {
        ScriptRunner r = ScriptRunner.start(program("", """
                Seen += e => {
                    string what = e switch {
                        null => "nobody",
                        Player p => "player",
                        Mob m => "mob",
                        _ => "entity"
                    };
                    Console.WriteLine(what);
                    Console.WriteLine(e is Mob);
                    switch (e) {
                        case Player:
                            Console.WriteLine("case player");
                            break;
                        case Entity x when x is not Mob:
                            Console.WriteLine("case other");
                            break;
                        default:
                            Console.WriteLine("case default");
                            break;
                    }
                };
                """), ENTITIES);
        r.ticks(1);
        r.dispatch("Seen", new ScriptRunner.Thing("Player", "p"));
        r.dispatch("Seen", new ScriptRunner.Thing("Mob", "m"));
        r.dispatch("Seen", new ScriptRunner.Thing("Entity", "z"));
        r.dispatch("Seen", (Object) null);
        r.ticks(2);
        assertEquals(List.of(
                "player", "False", "case player",
                "mob", "True", "case default",
                "entity", "False", "case other",
                "nobody", "False", "case default"), r.logs);
        assertEquals(List.of(), r.reported);
    }

    @Test
    void dynamicValuesAreTestedByTheirRuntimeType() {
        assertEquals(List.of("int 2", "double 1.5", "string a", "bool", "other", "null", "True", "False"), run("""
                static string What(dynamic d) => d switch {
                    int n => $"int {n + 1}",
                    double x => $"double {x}",
                    string s => $"string {s}",
                    bool => "bool",
                    null => "null",
                    _ => "other"
                };
                """, """
                Console.WriteLine(What(1));
                Console.WriteLine(What(1.5));
                Console.WriteLine(What("a"));
                Console.WriteLine(What(true));
                Console.WriteLine(What(Json.Parse("[1]")));
                Console.WriteLine(What(null));
                dynamic d = Json.Parse("3");
                Console.WriteLine(d is int);
                Console.WriteLine(d is double);
                """));
    }

    @Test
    void patternVariablesInLoopsAreFreshEachIteration() {
        // while・for の条件のパターンの変数は反復ごとに別の変数（ラムダが捕まえても前の値を書き換えない。C# と同じ）
        assertEquals(List.of("0,1,2", "1,2,3"), run("", """
                List<Func<int>> a = new();
                for (int i = 0; i < 3 && i is int k; i++) a.Add(() => k);
                Console.WriteLine(string.Join(",", a.ConvertAll(f => f())));
                List<Func<int>> b = new();
                int?[] xs = [1, 2, 3, null];
                int j = 0;
                while (xs[j++] is int v) b.Add(() => v);
                Console.WriteLine(string.Join(",", b.ConvertAll(f => f())));
                """));
    }

    @Test
    void switchesSurviveSaveAndRestoreAcrossAwait() {
        String src = """
                public class Program : ComputerScript {
                    async Task<int> Twice(int v) {
                        await Wait(1);
                        return v * 2;
                    }
                    public override async Task Main() {
                        int? n = 3;
                        for (int i = 0; i < 4; i++) {
                            string label = i switch { 0 => "zero", int k when k > 1 => $"big{k}", _ => "one" };
                            int w = i switch { 0 => 0, > 2 => -1, _ => await Twice(i) };
                            if (n is int m && m > i) {
                                await Wait(1);
                                Console.WriteLine($"{label} {w} {m - i}");
                            }
                        }
                    }
                }
                """;
        ScriptRunner plain = ScriptRunner.start(src);
        plain.ticks(20);
        assertEquals(List.of("zero 0 3", "one 2 2", "big2 4 1"), plain.logs);
        ScriptRunner saved = ScriptRunner.start(src);
        for (int t = 0; t < 20; t++) {
            saved.ticks(1);
            saved.saveAndRestore();
        }
        assertEquals(plain.logs, saved.logs);
        assertEquals(List.of(), saved.reported);
    }

    @Test
    void theProgramIdFollowsPatterns() {
        CompiledProgram a = ScriptRunner.compile(program("", "int x = 1; Console.WriteLine(x is > 0);"));
        CompiledProgram b = ScriptRunner.compile(program("", "int x = 1; Console.WriteLine(x is > 0);"));
        CompiledProgram c = ScriptRunner.compile(program("", "int x = 1; Console.WriteLine(x is >= 0);"));
        assertEquals(a.id(), b.id());
        assertNotEquals(a.id(), c.id());
    }

    // ==========================================
    // 整形・編集
    // ==========================================

    @Test
    void formatterWritesPatternsAndSwitchExpressions() {
        String src = program("""
                static string Size(int n) => n switch {
                    < 0 => "neg",   // 負
                    0 => "zero",

                    > 0 and (< 10 or 20) => "small",
                    _ => "big",
                };
                """, """
                int x = 1;
                var s = x switch {1=>"a",_=>"b"};
                bool b = x is not(1 or 2) && x is>0;
                switch (x) {
                    case int k when k > 0:
                        break;
                    case 1 or 2:
                        break;
                }
                Console.WriteLine((x switch { 1 => 2, _ => 3 }) + 1);
                Console.WriteLine(-x switch { -1 => 1, _ => 2 });
                Console.WriteLine((x is 1) == true);
                """);
        String out = ScriptTestSupport.format(src);
        assertTrue(out.contains("""
                    static string Size(int n) => n switch {
                        < 0 => "neg", // 負
                        0 => "zero",

                        > 0 and (< 10 or 20) => "small",
                        _ => "big"
                    };
                """), out);
        assertTrue(out.contains("var s = x switch { 1 => \"a\", _ => \"b\" };"), out);
        assertTrue(out.contains("bool b = x is not (1 or 2) && x is > 0;"), out);
        assertTrue(out.contains("case int k when k > 0:"), out);
        assertTrue(out.contains("case 1 or 2:"), out);
        assertTrue(out.contains("Console.WriteLine(x switch { 1 => 2, _ => 3 } + 1);"), out);
        assertTrue(out.contains("Console.WriteLine(-x switch { -1 => 1, _ => 2 });"), out);
        assertTrue(out.contains("Console.WriteLine(x is 1 == true);"), out); // is は == より強い（C# と同じ）
        assertEquals(out, ScriptTestSupport.format(out), "整形は 2 回目で変わらない");
        String dump = AstDump.dump(ScriptTestSupport.parseClean(src).program());
        assertTrue(dump.contains("(switch-expr n [{(arm (rel< 0) \"neg\") #後\"負\"}"), dump);
        assertTrue(dump.contains("(switch-expr (- x) [(arm (const (- 1)) 1)"), dump); // -x switch は (-x) switch（C# と同じ）
        assertTrue(dump.contains("(is x (not (or (const 1) (const 2))))"), dump);
    }

    @Test
    void blocksShowPatternsAndSwitchArms() {
        String src = program("", """
                int x = 1;
                var s = x switch { 1 => "a", int k when k > 5 => "b", _ => "c" };
                if (x is > 0 and not 3) {
                }
                switch (x) {
                    case int k when k > 0:
                        Console.WriteLine(k);
                        break;
                }
                """);
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        assertEquals(List.of(), a.diagnostics());
        String text = flatten(BlockView.build(BlockTree.of(a.syntax()), a.check()));
        assertTrue(text.contains("x switch { 1 => \"a\" , int k when k > 5 => \"b\" , _ => \"c\" }"), text);
        assertTrue(text.contains("x is > 0 and not 3"), text);
        assertTrue(text.contains("case int k when k > 0"), text);
    }

    @Test
    void aPatternCanBeReplacedAsABlock() {
        String src = program("", "int x = 1;\nConsole.WriteLine(x is > 0 and < 5);");
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        BlockTree tree = BlockTree.of(a.syntax());
        int target = -1;
        for (int i = 0; i < tree.size(); i++) if (tree.node(i) instanceof Ast.RelationalPattern rp && rp.op.equals("<")) target = i;
        assertTrue(target >= 0);
        BlockEdit.Result r = BlockEdit.apply(tree, new BlockEdit.Replace(target, "1 or 2"));
        assertNull(r.reason(), r.toString());
        assertTrue(r.text().contains("x is > 0 and (1 or 2)"), r.text());
        BlockEdit.Result bad = BlockEdit.apply(tree, new BlockEdit.Replace(target, "1 +"));
        assertNotNull(bad.reason());
    }

    @Test
    void patternVariablesCanBeRenamedAndHovered() {
        String src = program("", "int? n = 1;\nif (n is int k && k > 0) {\nConsole.WriteLine(k);\n}");
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        BlockTree tree = BlockTree.of(a.syntax());
        int decl = -1;
        for (int i = 0; i < tree.size(); i++) {
            if (tree.node(i) instanceof Ast.TypePattern tp) decl = tree.id(tp.designation);
        }
        Refactor.Result r = Refactor.rename(tree, a.check(), ScriptRunner.DECLS, decl, "value");
        assertTrue(r.ok(), r.toString());
        assertTrue(r.text().contains("n is int value && value > 0"), r.text());
        assertTrue(r.text().contains("Console.WriteLine(value);"), r.text());
        Hover.Info h = Hover.at(Source.of(src), src.indexOf("k);"), ScriptRunner.DECLS);
        assertEquals("int", h.type());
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
                    case BlockView.Var var -> sb.append(" ").append(var.name());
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
