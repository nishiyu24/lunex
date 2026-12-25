package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.edit.SignatureEdit;
import com.nishiyu.lunex.script.lang.edit.SignatureEdit.Add;
import com.nishiyu.lunex.script.lang.edit.SignatureEdit.Keep;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 引数の追加・削除・並べ替えと、呼び出しの一括更新（PK-3。DESIGN_PLAN.md B §4.23）。
 * <ul>
 *   <li>変えた前後で、動かした記録（評価の順を含む）が同じ</li>
 *   <li>直せない呼び出しが 1 つでもあれば、理由と場所を示して何も変えない</li>
 * </ul>
 */
class ScriptSignatureTest {

    private static final Declarations DECLS = ScriptRunner.DECLS;

    private static Source program(String members) {
        return new Source("a.cs", LunexScript.format(Source.of("public class Program : ComputerScript {\n" + members + "\n}\n")));
    }

    private static int function(BlockTree t, String name) {
        for (int i = 0; i < t.size(); i++) if (t.node(i) instanceof Ast.FunctionDecl f && f.name.name.equals(name)) return i;
        throw new AssertionError(name);
    }

    private static Refactor.Everywhere change(Source open, String name, String label, List<Source> files, SignatureEdit.Param... params) {
        ScriptTestSupport.parseClean(open.text());
        BlockTree t = BlockTree.of(Parser.parse(open));
        return SignatureEdit.apply(t, files, p -> DECLS, function(t, name), new SignatureEdit.Change(List.of(params), label));
    }

    private static Refactor.Everywhere change(Source open, String name, SignatureEdit.Param... params) {
        return change(open, name, null, List.of(), params);
    }

    private static String changed(Source open, String name, SignatureEdit.Param... params) {
        Refactor.Everywhere r = change(open, name, params);
        assertTrue(r.ok(), () -> r.reason() + ": " + r.detail());
        assertEquals(run(open.text()), run(r.texts().get("a.cs")), () -> "結果が変わった:\n" + r.texts());
        return r.texts().get("a.cs");
    }

    private static void refused(String reason, String detail, Refactor.Everywhere r) {
        assertEquals(reason + ": " + detail, r.reason() + ": " + r.detail());
        assertEquals(Map.of(), r.texts(), "何も変えない");
    }

    private static List<String> run(String src) {
        ScriptRunner r = ScriptRunner.start(src);
        r.ticks(5);
        assertEquals(List.of(), r.errorIds(), "実行時の誤り");
        assertFalse(r.timeline.isEmpty(), src);
        return List.copyOf(r.timeline);
    }

    private static Keep keep(int i) {
        return new Keep(i);
    }

    private static Add add(String type, String name, String value) {
        return new Add(type, name, value, null);
    }

    private static void contains(String text, String... parts) {
        for (String p : parts) assertTrue(text.contains(p), () -> p + "\n----\n" + text);
    }

    // ==========================================
    // 結果が同じ
    // ==========================================

    /** 評価すると名前を書く T と、いろいろな呼び方。 */
    private static final Source TRACE = program("""
            int Log(int v) {
                Console.WriteLine($"eval {v}");
                return v;
            }

            int F(int a, int b, int c = 30) {
                Console.WriteLine($"{a} {b} {c}");
                return a * 100 + b * 10 + c;
            }

            public override void Main() {
                int x = 1;
                F(1, 2);
                F(1, 2, 3);
                F(Log(1), Log(2), Log(3));
                F(Log(1), 5, Log(3));
                F(x, Log(2));
                F(x, x = 7, x);
                F(b: Log(2), a: Log(1));
                F(Log(1), c: Log(3), b: Log(2));
                F(F(1, Log(2)), F(b: 3, a: x), F(4, 5, 6));
                Console.WriteLine($"{F(1, 2)} {F(Log(8), Log(9))}");
                Console.WriteLine(F(x++, x++));
            }
            """);

    @Test
    void reorderingKeepsTheEvaluationOrderOfEveryCall() {
        // c は省けるので最後のまま。a と b を入れ替える
        String out = changed(TRACE, "F", keep(1), keep(0), keep(2));
        contains(out, "int F(int b, int a, int c = 30) {", "        F(2, 1);\n", "        F(2, 1, 3);\n",
                "        F(a: Log(1), b: Log(2), c: Log(3));\n", // 書いた順に評価する
                "        F(5, Log(1), Log(3));\n", // 定数は順に関係しない
                "        F(a: x, b: Log(2));\n", // x は、Log が変えるかもしれない
                "        F(b: Log(2), a: Log(1));\n", // 名前で渡しているものはそのまま
                "        F(a: Log(1), c: Log(3), b: Log(2));\n");
        // 元に戻すと、位置で渡せるものは位置に戻る（名前を付けたものは残る）
        contains(changed(new Source("a.cs", out), "F", keep(1), keep(0), keep(2)), "int F(int a, int b, int c = 30) {", "        F(1, 2, 3);\n", "        F(Log(1), 5, Log(3));\n");
    }

    /** 引数 4 つの関数を、評価の順の分かるいろいろな形で呼ぶ。 */
    private static final Source FOUR = program("""
            int L(int v) {
                Console.WriteLine(v);
                return v;
            }

            void G(int a, string b, bool c, double d) {
                Console.WriteLine($"{a} {b} {c} {d}");
            }

            public override void Main() {
                int x = 1;
                string s = "s";
                G(1, "b", true, 2.5);
                G(L(1), s, L(2) == 2, L(3) * 1.5);
                G(x, s + x, x < 3, x * 2);
                G(L(1), d: L(4), c: false, b: s);
                G(x, $"{x}{L(6)}", d: x++, c: x > 1);
            }
            """);

    /** 書き換えた後のプログラム（{@code メンバー@@Main の本体}）。{@link CSharpRunTest} が本物の C# でも動かして比べる。 */
    static List<String> rewritten() {
        List<String> out = new ArrayList<>();
        for (Source p : List.of(TRACE, FOUR)) out.add(p.text());
        out.add(change(TRACE, "F", keep(1), keep(0), keep(2)).texts().get("a.cs"));
        out.add(change(TRACE, "F", keep(0), add("string", "why", "$\"{x}\""), keep(1), keep(2)).texts().get("a.cs"));
        out.add(change(FOUR, "G", keep(3), keep(2), keep(1), keep(0)).texts().get("a.cs"));
        out.add(change(FOUR, "G", keep(2), keep(0), new Add("int", "extra", "9", null), keep(3), keep(1)).texts().get("a.cs"));
        String main = "    public override void Main() {\n";
        return out.stream().map(t -> t.substring(t.indexOf('\n') + 1, t.indexOf(main)) + "@@" + t.substring(t.indexOf(main) + main.length(), t.lastIndexOf("    }\n"))).toList();
    }

    @Test
    void everyOrderOfFourParametersGivesTheSameResult() {
        int count = 0;
        for (int a = 0; a < 4; a++) for (int b = 0; b < 4; b++) for (int c = 0; c < 4; c++) for (int d = 0; d < 4; d++) {
            if (a == b || a == c || a == d || b == c || b == d || c == d) continue;
            changed(FOUR, "G", keep(a), keep(b), keep(c), keep(d));
            // 真ん中に 1 つ足しても同じ
            changed(FOUR, "G", keep(a), keep(b), add("int", "extra", "9"), keep(c), keep(d));
            count++;
        }
        assertEquals(24, count);
    }

    @Test
    void addedParametersPassTheValueAtEveryCall() {
        String out = changed(TRACE, "F", keep(0), keep(1), add("string", "why", "\"test\""), keep(2));
        contains(out, "int F(int a, int b, string why, int c = 30) {", "        F(1, 2, \"test\");\n", "        F(1, 2, \"test\", 3);\n",
                "        F(Log(1), Log(2), \"test\", Log(3));\n", "        F(b: Log(2), a: Log(1), why: \"test\");\n",
                "$\"{F(1, 2, \"test\")} {F(Log(8), Log(9), \"test\")}\"", "F(F(1, Log(2), \"test\"), F(b: 3, a: x, why: \"test\"), \"test\", F(4, 5, \"test\", 6));");
        String first = changed(TRACE, "F", add("int", "zero", "0"), keep(0), keep(1), keep(2));
        contains(first, "        F(0, 1, 2);\n", "        F(0, b: Log(2), a: Log(1));\n");
        // 省ける引数は、値を渡さなくてもよい
        String optional = changed(TRACE, "F", keep(0), keep(1), new Add("int", "more", null, "4"), keep(2));
        contains(optional, "int F(int a, int b, int more = 4, int c = 30) {", "        F(1, 2);\n", "        F(1, 2, c: 3);\n");
        contains(changed(TRACE, "F", keep(0), keep(1), keep(2), new Add("int", "more", "5", "4")), "        F(1, 2, more: 5);\n", "        F(1, 2, 3, 5);\n");
    }

    @Test
    void removedParametersDisappearFromEveryCall() {
        Source p = program("""
                int F(int a, int unused, int c = 3) {
                    if (a <= 0) return c;
                    return F(a - 1, unused, c + 1);
                }

                public override void Main() {
                    int x = 2;
                    double half = 1;
                    Console.WriteLine(F(1, 2));
                    Console.WriteLine(F(1, x * 3 - 1, 4));
                    Console.WriteLine(F(unused: x, a: 2));
                    Console.WriteLine(F(1, half > 2.0 / x ? 1 : 0, c: 5));
                }
                """);
        // 自分を呼ぶ所で渡しているだけの引数は、本体で使っているので消せない
        refused("param_used", "unused 4:25", change(p, "F", keep(0), keep(2)));
        Source q = new Source("a.cs", p.text().replace("F(a - 1, unused, c + 1)", "F(a - 1, 0, c + 1)"));
        String out = changed(q, "F", keep(0), keep(2));
        contains(out, "int F(int a, int c = 3) {", "return F(a - 1, c + 1);", "F(1)", "F(1, 4)", "F(a: 2)", "F(1, c: 5)");
    }

    @Test
    void localFunctionsRecordMethodsAndInterpolatedCallsAreFollowed() {
        Source p = program("""
                record Point(int X, int Z) {
                    public int Far(int scale, int offset) => (X + Z) * scale + offset;
                }

                public override void Main() {
                    int Twice(int n, bool loud) {
                        if (loud) Console.WriteLine("loud");
                        return n * 2;
                    }
                    var p = new Point(1, 2);
                    Point? q = p;
                    Console.WriteLine($"{p.Far(2, 1)}/{q?.Far(offset: 3, scale: 4)}/{Twice(Twice(3, true), false)}");
                    Console.WriteLine(nameof(Twice));
                }
                """);
        contains(changed(p, "Far", keep(1), keep(0)), "Far(int offset, int scale)", "{p.Far(1, 2)}/{q?.Far(offset: 3, scale: 4)}");
        contains(changed(p, "Twice", keep(1), keep(0)), "Twice(bool loud, int n)", "{Twice(false, Twice(true, 3))}");
        refused("not_changeable", "Main", change(p, "Main"));
        BlockTree t = BlockTree.of(Parser.parse(p));
        for (int i = 0; i < t.size(); i++) {
            if (!(t.node(i) instanceof Ast.Ident id)) continue;
            if (Set.of("Point", "Console", "WriteLine", "q", "X").contains(id.name)) {
                assertEquals("not_changeable", SignatureEdit.apply(t, List.of(), d -> DECLS, i, new SignatureEdit.Change(List.of(), null)).reason(), id.name);
            }
        }
        assertEquals("unknown_node", SignatureEdit.apply(t, List.of(), d -> DECLS, 0, new SignatureEdit.Change(List.of(), null)).reason());
        // 呼び出しの名前から始めても同じ
        int call = -1;
        for (int i = 0; i < t.size(); i++) if (t.node(i) instanceof Ast.Ident id && id.name.equals("Far")) call = i;
        assertTrue(SignatureEdit.apply(t, List.of(), d -> DECLS, call, new SignatureEdit.Change(List.of(keep(1), keep(0)), null)).ok());
    }

    @Test
    void commentsAndLineBreaksStayWithTheirArguments() {
        Source p = new Source("a.cs", """
                public class Program : ComputerScript {
                void F(
                    int a, // 1 つ目
                    /* 2 つ目 */ int b,
                    int c
                ) {
                    Console.WriteLine($"{a} {b} {c}");
                }

                void None(/* なし */) {
                    Console.WriteLine(0);
                }

                public override void Main() {
                    F(
                        1, // one
                        /* two */ 2,
                        // three
                        3
                    );
                    F(1 /* x */, 2, 3 /* z */);
                    None(/* none */);
                }
                }
                """);
        String out = changed(p, "F", keep(2), keep(0), keep(1));
        for (String c : List.of("1 つ目", "2 つ目", "// one", "/* two */", "// three", "/* x */", "/* z */")) contains(out, c);
        contains(out, "/* two */ 2", "1 /* x */", "3 /* z */");
        // 消した引数のコメントは一緒に消える
        Source r = new Source("a.cs", p.text().replace("{b} ", ""));
        String less = changed(r, "F", keep(0), keep(2));
        assertFalse(less.contains("two") || less.contains("2 つ目"), less);
        contains(less, "// one", "// three", "1 つ目");
        contains(changed(p, "None", add("int", "n", "1")), "/* なし */", "/* none */");
    }

    // ==========================================
    // 直せない
    // ==========================================

    private static final String HEAD = "    public override void Main() {\n        ";

    private static Source calls(String declaration, String body) {
        return program(HEAD.replaceFirst("^ +", "") + body.replace("\n", "\n        ") + "\n}\n" + declaration);
    }

    @Test
    void callsThatCannotBeFixedAreReportedWithTheirPlace() {
        String f = "int F(int a, int b) {\nreturn a;\n}\nint N() => 1;\nint P => N();\nint[] xs = [1];\nint? maybe = null;\nrecord R(int V);\nR? r = null;\n";
        // 消すと結果が変わりうる値
        for (String effect : List.of("N()", "x = 2", "x++", "xs[0]", "1 / x", "x % 2", "P", "r!.V", "maybe!.Value", "N() + 1", "x > 1 ? N() : 0", "int.Parse(\"1\")")) {
            Source p = calls(f, "int x = 1;\nF(1, " + effect + ");\nConsole.WriteLine(x);");
            if (LunexScript.analyze(p.text(), DECLS).hasErrors()) {
                assertEquals("maybe!.Value", effect, () -> LunexScript.analyze(p.text(), DECLS).diagnostics().toString());
                continue;
            }
            refused("argument_effect", "b 4:14", change(p, "F", keep(0)));
        }
        for (String fine : List.of("1", "-x", "x * 2 + 1", "x > 1 ? x : 0", "(int)(2.5 / x)", "maybe ?? 3", "xs.Length", "\"ab\".Length", "default", "r?.V ?? 1")) {
            contains(changed(calls(f, "int x = 1;\nF(1, " + fine + ");\nConsole.WriteLine(x);"), "F", keep(0)), "F(1);");
        }
        // 値として渡している（引数の型が同じなら、並べ替えに気付けない）
        Source value = calls(f, "Func<int, int, int> g = F;\nConsole.WriteLine(g(1, 2));");
        refused("used_as_value", "3:33", change(value, "F", keep(1), keep(0)));
        refused("used_as_value", "3:17", change(calls("void On(int v) {\n}", "Ping += On;"), "On"));
        // 足す値
        Source two = calls(f, "int x = 1;\nF(1, 2);\nF(x, 3);");
        refused("value_needed", "c 4:9", change(two, "F", keep(0), keep(1), new Add("int", "c", null, null)));
        refused("value_effect", "N()", change(two, "F", keep(0), keep(1), add("int", "c", "N()")));
        assertEquals("type_changed", change(two, "F", keep(0), keep(1), add("int", "c", "\"a\"")).reason());
        assertTrue(change(two, "F", keep(0), keep(1), add("int", "c", "\"a\"")).detail().startsWith("4:17 type_mismatch"), change(two, "F", keep(0), keep(1), add("int", "c", "\"a\"")).detail());
        assertEquals("type_changed", change(two, "F", keep(0), keep(1), add("int", "c", "missing")).reason());
        assertTrue(change(two, "F", keep(0), keep(1), add("int", "c", "x + 1")).ok());
        // 呼び出しがなければ、値は要らない
        assertTrue(change(calls(f, "Console.WriteLine(1);"), "F", keep(0), keep(1), new Add("int", "c", null, null)).ok());
        // 今の引数に合わない呼び出し
        for (String bad : List.of("F(1);", "F(1, 2, 3);", "F(1, c: 2);", "F(1, a: 2);")) {
            refused("bad_call", "3:9", change(calls(f, bad), "F", keep(1), keep(0)));
        }
    }

    @Test
    void badParameterListsAreRefused() {
        Source p = calls("void F(int a, int b = 2) {\nConsole.WriteLine(a + b);\n}", "int size = 1;\nF(size);");
        refused("bad_params", "2", change(p, "F", keep(2)));
        refused("bad_params", "0", change(p, "F", keep(0), keep(0)));
        refused("bad_params", "b", change(p, "F", keep(0), keep(1), new Add("int", "b", null, "1")));
        refused("bad_name", "for", change(p, "F", keep(0), keep(1), new Add("int", "for", null, "1")));
        refused("bad_name", "1x", change(p, "F", keep(0), keep(1), new Add("int", "1x", null, "1")));
        refused("bad_type", "List<", change(p, "F", keep(0), keep(1), new Add("List<", "x", null, "1")));
        refused("optional_order", "a", change(p, "F", keep(1), keep(0)));
        refused("param_used", "a 7:27", change(p, "F", keep(1)));
        for (String code : List.of("", "1, 2", "1); F(2", "1 +", "x: 1")) {
            assertEquals("bad_code", change(p, "F", keep(0), add("int", "x", code), keep(1)).reason(), code);
        }
        assertEquals("type_changed", change(p, "F", keep(0), keep(1), new Add("Missing", "x", null, "1")).reason());
        assertEquals("type_changed", change(p, "F", keep(0), keep(1), new Add("int", "x", null, "Now()")).reason(), "既定値は定数だけ");
        // もともと誤りがあっても、増えなければ変えられる
        Source wrong = calls("void F(int a, int b) {\n}", "int x = \"a\";\nF(1, 2);");
        assertTrue(change(wrong, "F", keep(1), keep(0)).ok());
        // 何も変えなければ、正規形になるだけ
        assertEquals(p.text(), change(p, "F", keep(0), keep(1)).texts().get("a.cs"));
    }

    @Test
    void namesHiddenByANewParameterAreRefused() {
        Source p = program("""
                int count = 5;

                void F(int a) {
                    Console.WriteLine(a + count);
                    void Inner() {
                        int late = 1;
                        Console.WriteLine(late);
                    }
                    Inner();
                }

                public override void Main() {
                    F(1);
                }
                """);
        refused("captured", "count 5:31", change(p, "F", keep(0), add("int", "count", "2")));
        contains(changed(p, "F", keep(0), add("int", "other", "2")), "F(1, 2);");
        // 足す値は、呼び出しの所で見える名前
        contains(changed(p, "F", keep(0), add("int", "from", "count")), "F(1, count);");
    }

    // ==========================================
    // ラベル
    // ==========================================

    private static final Source BLOCK = program("""
            // 言う
            [Block("{who} が {text} を {times} 回言う")]
            void Say(string who, string text, int times = 1) {
                for (int i = 0; i < times; i++) Console.WriteLine(text);
            }

            void Plain(int n) {
                Console.WriteLine(n);
            }

            public override void Main() {
                Say("a", "b");
                Say("a", "c", 2);
                Plain(1);
            }
            """);

    private static String labeled(String name, String label, SignatureEdit.Param... params) {
        Refactor.Everywhere r = change(BLOCK, name, label, List.of(), params);
        assertTrue(r.ok(), () -> r.reason() + ": " + r.detail());
        assertEquals(run(BLOCK.text()), run(r.texts().get("a.cs")));
        return r.texts().get("a.cs");
    }

    @Test
    void theLabelFollowsTheParameters() {
        contains(labeled("Say", null, keep(1), keep(2)), "    // 言う\n    [Block(\"が {text} を {times} 回言う\")]\n    void Say(string text, int times = 1) {", "Say(\"c\", 2);");
        contains(labeled("Say", null, keep(0), keep(1), add("int", "volume", "3"), keep(2)), "[Block(\"{who} が {text} を {times} 回言う {volume}\")]");
        contains(labeled("Say", null, keep(0), keep(1), new Add("int", "volume", null, "3"), keep(2)), "[Block(\"{who} が {text} を {times} 回言う\")]");
        contains(labeled("Say", null, keep(1), keep(0), keep(2)), "[Block(\"{who} が {text} を {times} 回言う\")]");
        // ラベルを渡せば、一緒に変えられる（足りない引数は後ろに付く）
        contains(labeled("Say", "{text} と言う", keep(1), keep(2)), "[Block(\"{text} と言う\")]");
        contains(labeled("Say", "\"話す\"", keep(1), keep(2)), "[Block(\"\\\"話す\\\" {text}\")]");
        // 前からあるメソッドをブロックにする・やめる
        contains(labeled("Plain", "{n} を出す", keep(0)), "    [Block(\"{n} を出す\")]\n    void Plain(int n) {", "        Plain(1);\n");
        String none = labeled("Say", "", keep(0), keep(1), keep(2));
        contains(none, "    // 言う\n    void Say(");
        assertFalse(none.contains("[Block"), none);
        refused("bad_label", "unknown: x", change(BLOCK, "Plain", "{x} を出す", List.of(), keep(0)));
        refused("bad_label", "repeated: n", change(BLOCK, "Plain", "{n} と {n}", List.of(), keep(0)));
        refused("bad_label", "syntax: {", change(BLOCK, "Plain", "出す {", List.of(), keep(0)));
        refused("bad_label", "blank: ", change(BLOCK, "Plain", "{n}", List.of(), keep(0)));
        Source local = calls("record R(int V) {\npublic int Up(int n) => V + n;\n}", "void In(int n) {\n}\nIn(1);");
        refused("block_place", "In", change(local, "In", "{n}を", List.of(), keep(0)));
        refused("block_place", "Up", change(local, "Up", "{n}を", List.of(), keep(0)));
    }

    // ==========================================
    // ほかのファイル
    // ==========================================

    @Test
    void everyFileThatCallsAHelperIsChangedTogether() {
        Source lib = new Source("lib/Walk.cs", """
                public static class Walk {
                    public const int Far = 9;

                    [Block("{steps} 歩 {turn}")]
                    public static int Go(int steps, bool turn) => steps + 1;

                    public static int Twice(int n) => Go(n, false) + Go(turn: true, steps: n);
                }
                """);
        Source a = new Source("a.cs", program("// Go(1, 2)\npublic override void Main() {\nConsole.WriteLine(Walk.Go(3,   true)+Walk.Twice(1));\n}").text().replace("Go(3, true) +", "Go(3,   true)  +"));
        Source b = new Source("b.cs", program("int Go(int v) => v;\npublic override void Main() {\nConsole.WriteLine(Go(1));\n}").text());
        Source text = new Source("notes.cs", program("public override void Main() {\nConsole.WriteLine(\"Go\");\n}").text());
        List<Source> all = List.of(lib, a, b, text);
        Refactor.Everywhere r = change(lib, "Go", null, all, keep(1), keep(0), add("int", "speed", "Walk.Far"));
        assertTrue(r.ok(), r.reason() + r.detail());
        assertEquals(List.of("a.cs"), r.others("lib/Walk.cs"), "同じ名前の別のメソッドは変えない");
        contains(r.texts().get("lib/Walk.cs"), "[Block(\"{steps} 歩 {turn} {speed}\")]", "Go(bool turn, int steps, int speed)", "Go(false, n, Walk.Far) + Go(turn: true, steps: n, speed: Walk.Far)");
        assertEquals(a.text().replace("(3,   true)", "(true,   3,   Walk.Far)"), r.texts().get("a.cs"), "ほかのファイルは呼び出しだけを変える");
        assertEquals(run(a, List.of(lib)), run(new Source("a.cs", r.texts().get("a.cs")), List.of(new Source("lib/Walk.cs", r.texts().get("lib/Walk.cs")))));
        // 使う側のファイルから始めても同じ
        BlockTree t = BlockTree.of(Parser.parse(a));
        int call = -1;
        for (int i = 0; i < t.size(); i++) if (t.node(i) instanceof Ast.Ident id && id.name.equals("Go")) call = i;
        Refactor.Everywhere from = SignatureEdit.apply(t, all, p -> DECLS, call, new SignatureEdit.Change(List.of(keep(1), keep(0), add("int", "speed", "Walk.Far")), null));
        assertTrue(from.ok(), from.reason() + from.detail());
        assertEquals(r.texts().get("lib/Walk.cs"), LunexScript.format(new Source("lib/Walk.cs", from.texts().get("lib/Walk.cs"))));

        // 1 つのファイルでも直せなければ、全部やめる
        Source value = new Source("v.cs", program("public override void Main() {\nFunc<int, bool, int> g = Walk.Go;\n}").text());
        refused("used_as_value", "v.cs:3:39", change(lib, "Go", null, List.of(lib, a, value), keep(1), keep(0)));
        refused("argument_effect", "turn e.cs:4:20", change(lib, "Go", null, List.of(lib, a, new Source("e.cs",
                program("public override void Main() {\nbool x = false;\nWalk.Go(1, x = true);\n}").text())), keep(0)));
        refused("other_file_syntax", "c.cs", change(lib, "Go", null, List.of(lib, a, new Source("c.cs", "Walk.Go(")), keep(1), keep(0)));
        Refactor.Everywhere scope = change(lib, "Go", null, all, keep(0), keep(1), add("int", "speed", "Far"));
        assertEquals("type_changed", scope.reason(), "補助クラスの中の名前は、ほかのファイルから見えない");
        assertTrue(scope.detail().startsWith("a.cs:4:"), scope.detail());
    }

    private static List<String> run(Source program, List<Source> files) {
        ScriptRunner r = ScriptRunner.start(program.text(), files);
        r.ticks(5);
        return List.copyOf(r.timeline);
    }

    // ==========================================
    // 文書の例
    // ==========================================

    /** 文書の例のどのメソッドも、逆順・1 つ消す・1 つ足すが、診断を増やさずにできるか、理由を返すかのどちらか。 */
    @Test
    void everyMethodOfTheDocExamplesChangesCleanlyOrGivesAReason() throws Exception {
        Set<String> reasons = Set.of("param_used", "used_as_value", "argument_effect", "optional_order", "not_changeable");
        Map<String, Integer> why = new TreeMap<>();
        for (ScriptTestSupport.DocExample ex : ScriptTestSupport.docExamples()) {
            Declarations d = LedgerDeclarations.forExample(ex.code());
            BlockTree t = BlockTree.of(Parser.parse(new Source("x.cs", ex.code())));
            List<String> before = codes(ex.code(), d);
            for (int i = 0; i < t.size(); i++) {
                if (!(t.node(i) instanceof Ast.FunctionDecl f)) continue;
                List<List<SignatureEdit.Param>> wanted = new ArrayList<>();
                List<SignatureEdit.Param> same = new ArrayList<>();
                for (int p = 0; p < f.params.size(); p++) same.add(keep(p));
                wanted.add(new ArrayList<>(same).reversed());
                for (int p = 0; p < same.size(); p++) {
                    List<SignatureEdit.Param> less = new ArrayList<>(same);
                    less.remove(p);
                    wanted.add(less);
                }
                for (int p = 0; p <= same.size(); p++) {
                    List<SignatureEdit.Param> more = new ArrayList<>(same);
                    more.add(p, add("int", "addedValue", "1"));
                    wanted.add(more);
                }
                for (List<SignatureEdit.Param> params : wanted) {
                    Refactor.Everywhere r = SignatureEdit.apply(t, List.of(), x -> d, i, new SignatureEdit.Change(params, null));
                    why.merge(r.ok() ? "ok" : r.reason(), 1, Integer::sum);
                    if (!r.ok()) assertTrue(reasons.contains(r.reason()), () -> ex + " " + f.name.name + " " + params + ": " + r.reason() + " " + r.detail());
                    else assertEquals(before, codes(r.texts().get("x.cs"), d), () -> r.texts().toString());
                }
            }
        }
        assertTrue(why.get("ok") >= 40, why.toString());
    }

    private static List<String> codes(String text, Declarations d) {
        return LunexScript.analyze(text, d).diagnostics().stream().map(x -> x.code().id()).sorted().toList();
    }

    // ==========================================
    // 「ブロックにする」
    // ==========================================

    private static Refactor.Result makeBlock(Source p, String label, String name, int from, int to) {
        BlockTree t = BlockTree.of(Parser.parse(p));
        Ast.FunctionDecl owner = (Ast.FunctionDecl) t.node(function(t, name));
        return Refactor.extract(t, LunexScript.analyzeFile(t.parsed(), List.of(), DECLS).check(), List.of(), DECLS, t.id(owner.body) + ":body", from, to, "Part", label);
    }

    @Test
    void makingABlockAddsALabelToTheExtractedMethod() {
        Source p = calls("", "int n = 2;\nstring who = \"a\";\nConsole.WriteLine(who);\nConsole.WriteLine(n * 2);");
        Refactor.Result r = makeBlock(p, "{who} を {n} 倍で出す", "Main", 2, 3);
        assertTrue(r.ok(), r.reason() + r.detail());
        contains(r.text(), "    [Block(\"{who} を {n} 倍で出す\")]\n    void Part(string who, int n) {", "        Part(who, n);\n");
        assertEquals(run(p.text()), run(r.text()));
        // 引数の名前を書かなければ、使う順に後ろに付く
        contains(makeBlock(p, "まとめて出す", "Main", 2, 3).text(), "[Block(\"まとめて出す {who} {n}\")]");
        assertFalse(makeBlock(p, null, "Main", 2, 3).text().contains("[Block"));
        assertEquals("bad_label", makeBlock(p, "{x} を出す", "Main", 2, 3).reason());
        assertEquals("bad_label", makeBlock(p, " ", "Main", 2, 3).reason());
        Source inRecord = calls("record R(int V) {\npublic void Show(int n) {\nConsole.WriteLine(n);\n}\n}", "new R(1).Show(2);");
        assertEquals("block_place", makeBlock(inRecord, "出す", "Show", 0, 0).reason());
        assertTrue(makeBlock(inRecord, null, "Show", 0, 0).ok());
        // 補助クラスでは、ほかのプログラムでも使えるように public にする
        Source lib = new Source("Log.cs", "public static class Log {\n    static void Two(int n) {\n        Console.WriteLine(n);\n    }\n}\n");
        BlockTree t = BlockTree.of(Parser.parse(lib));
        String list = t.id(((Ast.FunctionDecl) t.node(function(t, "Two"))).body) + ":body";
        contains(Refactor.extract(t, LunexScript.analyzeFile(t.parsed(), List.of(), DECLS).check(), List.of(), DECLS, list, 0, 0, "Part", "{n} を書く").text(),
                "    [Block(\"{n} を書く\")]\n    public static void Part(int n) {");
    }
}
