package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.AstDump;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static com.nishiyu.lunex.script.lang.ScriptTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * PL-0: 言語の核（字句・構文・コメント・書式化）。C# に近い文法（型を前に書く宣言・必須の ;・ラムダ・foreach）。
 * 文書の例の解析、初回の正規化後の完全一致、演算の順序、未対応の構文、深い入力を確かめる。
 */
class ScriptSyntaxTest {

    // ------------------------------------------------------------------
    // 文書の例
    // ------------------------------------------------------------------

    @Test
    void docExamplesParseAndAreAlreadyInCanonicalForm() throws IOException {
        List<DocExample> examples = docExamples();
        for (String file : List.of("DESIGN_PLAN.md", "language.html", "machines.html", "mob-programs.html", "shared-ai.html")) {
            assertTrue(examples.stream().anyMatch(ex -> ex.file().equals(file)), file + " のコード例が見つかりません");
        }
        for (DocExample ex : examples) {
            String canonical = assertRoundTrip(ex.code());
            assertEquals(ex.code(), canonical, ex + " の例が正規形と違う（文書の例は書式化した形で書く）");
        }
    }

    // ------------------------------------------------------------------
    // 演算の順序
    // ------------------------------------------------------------------

    /** 式の文 1 つを解析して S 式にする（{@code ;} は足す）。 */
    private static String expr(String src) {
        Parser.Result r = parseClean(src + ";");
        Ast.ExprStmt s = (Ast.ExprStmt) r.program().body.get(0);
        return AstDump.dump(s.expr, false);
    }

    @Test
    void precedenceAndAssociativityFollowCSharp() {
        assertEquals("(= x (+ a (* b c)))", expr("x = a + b * c"));
        assertEquals("(= x (- (- a b) c))", expr("x = a - b - c"));
        assertEquals("(= x (|| a (&& b c)))", expr("x = a || b && c"));
        assertEquals("(= x (?? a (?? b c)))", expr("x = a ?? b ?? c"));
        assertEquals("(= x (?? a (|| b c)))", expr("x = a ?? (b || c)"));
        assertEquals("(= x (== (< a b) (> c d)))", expr("x = a < b == c > d"));
        assertEquals("(= x (| (& a b) (^ c d)))", expr("x = a & b | c ^ d"));
        assertEquals("(= x (<< a (+ b c)))", expr("x = a << b + c"));
        assertEquals("(call (paren (?. a b)) [])", expr("(a?.b)()"));
        assertEquals("(= x (?: a b (?: c d e)))", expr("x = a ? b : c ? d : e"));
        assertEquals("(= a (= b c))", expr("a = b = c"));
        assertEquals("(+= a (?: b c d))", expr("a += b ? c : d"));
        assertEquals("(= x (! (call (. a b) [c])))", expr("x = !a.b(c)"));
        assertEquals("(= x (- (x++ a)))", expr("x = -a++"));
        assertEquals("(call (. (?. a b) c) [])", expr("a?.b.c()"));
        assertEquals("(= x (. (paren (?. a b)) c))", expr("x = (a?.b).c"));
        assertEquals("(= x (?[] a i))", expr("x = a?[i]"));
        assertEquals("(= x (?: a (array [1]) b))", expr("x = a ? [1] : b"));
        assertEquals("(= f (lambda [(param _ x _)] (+ x 1)))", expr("f = x => x + 1"));
        assertEquals("(= f (lambda [(param :int a _)] a))", expr("f = (int a) => a"));
        assertEquals("(= x (?: a (lambda [] b) c))", expr("x = a ? () => b : c"));
        assertEquals("(= x (?: a b c))", expr("x = a ? (b) : c"));
        assertEquals("(= m (new Dictionary [:string :int] []))", expr("m = new Dictionary<string, int>()"));
        assertEquals("(= m (new _ [] []))", expr("m = new()"));
        assertEquals("(= n (+ (cast :int x) 1))", expr("n = (int)x + 1"));
        assertEquals("(= n (cast :double (- a)))", expr("n = (double)-a"));
        assertEquals("(= n (+ x 1))", expr("n = (x) + 1"));
        assertEquals("(= n (+ 1 1.5#d))", expr("n = 1 + 1.5"));
        assertEquals("(= s (interp \"a\" b \"c\" (interp \"n\" d \"\") \"\"))", expr("s = $\"a{b}c{$\"n{d}\"}\""));
    }

    /** {@code ??} は {@code ||}・{@code &&} より弱い（C# の優先順位。括弧がなくても誤りにしない）。 */
    @Test
    void nullCoalescingBindsLooserThanLogicalOperators() {
        Parser.Result r = Parser.parse("x = a ?? b || c;");
        assertEquals(List.of(), codes(r.diagnostics()));
        assertEquals("(= x (?? a (|| b c)))", AstDump.dump(((Ast.ExprStmt) r.program().body.get(0)).expr, false));
        r = Parser.parse("x = a && b ?? c;");
        assertEquals(List.of(), codes(r.diagnostics()));
        assertEquals("(= x (?? (&& a b) c))", AstDump.dump(((Ast.ExprStmt) r.program().body.get(0)).expr, false));
    }

    /** C# にない演算子（JS の === や **）は、C# のコンパイラと同じく式の誤りになる。代わりの書き方は案内しない。 */
    @Test
    void operatorsThatAreNotCSharpAreSyntaxErrors() {
        assertEquals(List.of("expected"), codes(Parser.parse("x = a === b;").diagnostics()));
        assertEquals(List.of("expected"), codes(Parser.parse("x = a ** b;").diagnostics()));
        assertEquals(List.of("expected"), codes(Parser.parse("x = a !== b;").diagnostics()));
        // C# の演算子で Lunex にないものは理由を示す
        assertEquals(List.of("unsupported_operator"), codes(Parser.parse("x = a >>> b;").diagnostics()));
    }

    /**
     * 括弧を全部付けた乱数の式を解析し、決めた構造になることと、
     * 書式化（必要な括弧だけ残す）をはさんでも同じ構造に戻ることを確かめる。
     */
    @Test
    void randomExpressionsKeepEvaluationOrderThroughFormatting() {
        Random rnd = new Random(20261218L);
        for (int i = 0; i < 3000; i++) {
            StringBuilder src = new StringBuilder();
            StringBuilder expected = new StringBuilder();
            genExpr(rnd, 4, src, expected);
            String code = "f = " + src + ";";
            Parser.Result r = Parser.parse(code);
            assertEquals(List.of(), describe(r), code);
            String dump = AstDump.dump(((Ast.ExprStmt) r.program().body.get(0)).expr, false);
            assertEquals("(= f " + expected + ")", dump, code);
            String formatted = Formatter.format(r.program());
            Parser.Result again = Parser.parse(formatted);
            assertEquals(List.of(), describe(again), formatted);
            assertEquals(dump, AstDump.dump(((Ast.ExprStmt) again.program().body.get(0)).expr, false),
                    code + " → " + formatted);
            assertEquals(formatted, Formatter.format(again.program()));
        }
    }

    private static final String[] BINARY = {"??", "||", "&&", "|", "^", "&", "==", "!=", "<", ">", "<=",
            ">=", "<<", ">>", "+", "-", "*", "/", "%"};
    private static final String[] UNARY = {"!", "-", "+", "~"};

    /**
     * 括弧を全部付けたソースと、期待する S 式を同時に作る。
     * 戻り値は「{@code ?.} で終わる鎖か」（括弧で閉じた鎖に続けると意味が変わるので S 式に印が付く）。
     */
    private static boolean genExpr(Random rnd, int depth, StringBuilder src, StringBuilder exp) {
        int kind = depth <= 0 ? rnd.nextInt(3) : rnd.nextInt(13);
        switch (kind) {
            case 0 -> {
                String id = String.valueOf((char) ('a' + rnd.nextInt(5)));
                src.append(id);
                exp.append(id);
            }
            case 1 -> {
                String n = String.valueOf(rnd.nextInt(100));
                src.append(n);
                exp.append(n);
            }
            case 2 -> {
                src.append("\"s\"");
                exp.append("\"s\"");
            }
            case 3, 4, 5 -> {
                String op = BINARY[rnd.nextInt(BINARY.length)];
                exp.append('(').append(op).append(' ');
                src.append('(');
                genExpr(rnd, depth - 1, src, exp);
                src.append(' ').append(op).append(' ');
                exp.append(' ');
                genExpr(rnd, depth - 1, src, exp);
                src.append(')');
                exp.append(')');
            }
            case 6 -> {
                String op = UNARY[rnd.nextInt(UNARY.length)];
                src.append('(').append(op);
                exp.append('(').append(op).append(' ');
                genExpr(rnd, depth - 1, src, exp);
                src.append(')');
                exp.append(')');
            }
            case 7 -> {
                src.append('(');
                exp.append("(?: ");
                genExpr(rnd, depth - 1, src, exp);
                src.append(" ? ");
                exp.append(' ');
                genExpr(rnd, depth - 1, src, exp);
                src.append(" : ");
                exp.append(' ');
                genExpr(rnd, depth - 1, src, exp);
                src.append(')');
                exp.append(')');
            }
            case 8 -> {
                boolean opt = rnd.nextBoolean();
                StringBuilder innerSrc = new StringBuilder();
                StringBuilder innerExp = new StringBuilder();
                boolean innerChain = genExpr(rnd, depth - 1, innerSrc, innerExp);
                src.append('(').append(innerSrc).append(opt ? ")?.p" : ").p");
                exp.append(opt ? "(?. " : "(. ");
                if (innerChain) exp.append("(paren ").append(innerExp).append(')');
                else exp.append(innerExp);
                exp.append(" p)");
                return opt;
            }
            case 9 -> {
                src.append("g(");
                exp.append("(call g [");
                genExpr(rnd, depth - 1, src, exp);
                src.append(", ");
                exp.append(' ');
                genExpr(rnd, depth - 1, src, exp);
                src.append(')');
                exp.append("])");
            }
            case 10 -> {
                boolean typed = rnd.nextBoolean();
                src.append(typed ? "((int x) => " : "((x) => ");
                exp.append(typed ? "(lambda [(param :int x _)] " : "(lambda [(param _ x _)] ");
                genExpr(rnd, depth - 1, src, exp);
                src.append(')');
                exp.append(')');
            }
            case 11 -> {
                String type = rnd.nextBoolean() ? "int" : "double";
                src.append("((").append(type).append(')');
                exp.append("(cast :").append(type).append(' ');
                genExpr(rnd, depth - 1, src, exp);
                src.append(')');
                exp.append(')');
            }
            default -> {
                src.append("(h = ");
                exp.append("(= h ");
                genExpr(rnd, depth - 1, src, exp);
                src.append(')');
                exp.append(')');
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // 文の終わりと宣言（C# と同じ）
    // ------------------------------------------------------------------

    @Test
    void semicolonsAreRequired() {
        // 行末で抜けていたら、前の字句の直後を指して読み続ける
        Parser.Result r = Parser.parse("int a = 1\nint b = a;\n");
        assertEquals(List.of("expected"), codes(r.diagnostics()));
        Diagnostic d = r.diagnostics().get(0);
        assertEquals(new Span(9, 9), d.span());
        assertEquals(2, r.program().body.size());
        assertInstanceOf(Ast.VarDecl.class, r.program().body.get(1));
        // 同じ行で続いていたら、その文を読み飛ばす
        assertEquals(List.of("expected"), codes(Parser.parse("a = 1 b = 2;").diagnostics()));
        // do-while の後も ; が要る
        assertEquals(List.of("expected"), codes(Parser.parse("do { a(); } while (b)").diagnostics()));
        assertEquals(List.of(), codes(Parser.parse("do { a(); } while (b);").diagnostics()));
    }

    @Test
    void onlyStatementExpressionsCanStandAlone() {
        assertEquals(List.of(), codes(Parser.parse("a = 1; f(); i++; --i; x += 2; new Dictionary<string, int>();").diagnostics()));
        for (String bad : new String[]{"a + 1;", "a;", "(f());", "x == 1;", "\"s\";", "a ? b() : c();"}) {
            assertEquals(List.of("invalid_expression_statement"), codes(Parser.parse(bad).diagnostics()), bad);
        }
    }

    @Test
    void typeFirstDeclarationsAreToldApartFromExpressions() {
        assertEquals("(program [(typed (:nullable :Entity) [(decl e null)])])", AstDump.dump(parseClean("Entity? e = null;").program()));
        assertEquals("(program [(typed (:array :int) [(decl xs (array [1 2]))])])", AstDump.dump(parseClean("int[] xs = [1, 2];").program()));
        assertEquals("(program [(typed (:Dictionary [:string (:array :int)]) [(decl m (new _ [] []))])])",
                AstDump.dump(parseClean("Dictionary<string, int[]> m = new();").program()));
        assertEquals("(program [(typed (:Dictionary [:string (:Dictionary [:string :int])]) [(decl m (new Dictionary [:string (:Dictionary [:string :int])] []))])])",
                AstDump.dump(parseClean("Dictionary<string, Dictionary<string, int>> m = new Dictionary<string, Dictionary<string, int>>();").program()));
        assertEquals("(program [(var _ [(decl a 1) (decl b 2.5#d)])])", AstDump.dump(parseClean("var a = 1, b = 2.5;").program()));
        assertEquals("(program [(const :int [(decl MAX 10)])])", AstDump.dump(parseClean("const int MAX = 10;").program()));
        assertEquals("(program [(typed (:Func [:Entity :bool]) [(decl p (lambda [(param _ e _)] true))])])",
                AstDump.dump(parseClean("Func<Entity, bool> p = e => true;").program()));
        assertEquals("(program [(function (:nullable :Entity) find [] (block [(return null)]))])",
                AstDump.dump(parseClean("Entity? find() { return null; }").program()));
        assertEquals("(program [(typed (:nullable :int) [(decl n null)])])", AstDump.dump(parseClean("int? n = null;").program()));
        // 型に見えても式
        assertEquals("(program [(expr (= x (?: a b c)))])", AstDump.dump(parseClean("x = a ? b : c;").program()));
        assertEquals("(program [(expr (= x (?: a (call b []) (call c []))))])", AstDump.dump(parseClean("x = a ? b() : c();").program()));
        assertEquals("(program [(expr (call f [(< a b) (> c d)]))])", AstDump.dump(parseClean("f(a < b, c > d);").program()));
        assertEquals("(program [(expr (= x (< a b)))])", AstDump.dump(parseClean("x = a < b;").program()));
    }

    @Test
    void functionsAndLambdas() {
        assertEquals("(program [(function :int add [(param :int a _) (param :int b 1)] (block [(return (+ a b))]))])",
                AstDump.dump(parseClean("int add(int a, int b = 1) { return a + b; }").program()));
        assertEquals("(program [(function :int twice [(param :int x _)] (* x 2))])",
                AstDump.dump(parseClean("int twice(int x) => x * 2;").program()));
        assertEquals("(program [(async-function (:Task [:int]) f [] (block [(return (await (call g [])))]))])",
                AstDump.dump(parseClean("async Task<int> f() { return await g(); }").program()));
        assertEquals("(program [(class public Program :MobScript [(function public override :void Main [(param :Mob mob _)] (block []))])])",
                AstDump.dump(parseClean("public class Program : MobScript { public override void Main(Mob mob) {} }").program()));
        assertEquals("(program [(expr (= f (async-lambda [(param _ x _)] (await x))))])",
                AstDump.dump(parseClean("f = async x => await x;").program()));
        assertEquals("(program [(expr (= x (?: a (lambda [(param :int b _)] c) d)))])",
                AstDump.dump(parseClean("x = a ? (int b) => c : d;").program()));
        // 型引数の >> を分けて読む（ラムダの引数の先読みで壊れない）
        assertEquals("(program [(expr (= x (lambda [(param (:Dictionary [:string (:List [:int])]) m _)] m)))])",
                AstDump.dump(parseClean("x = (Dictionary<string, List<int>> m) => m;").program()));
        assertEquals("x = a => a;\nx = (int a, int b) => a;\nx = async () => { await g(); };\n",
                format("x = (a) => a; x = (int a, int b) => a; x = async () => { await g(); };"));
        // ローカル関数・foreach・型を書いた foreach
        assertEquals("(program [(foreach _ e es (block [(expr (call use [e]))]))])",
                AstDump.dump(parseClean("foreach (var e in es) { use(e); }").program()));
        assertEquals("(program [(foreach :Entity e es (expr (call use [e])))])",
                AstDump.dump(parseClean("foreach (Entity e in es) use(e);").program()));
    }

    @Test
    void classUsingsAndModifiers() {
        assertEquals("(program [(using System.Collections.Generic) (class public P :AiScript [(typed public readonly :int [(decl n 1)])"
                        + " (typed (:nullable :Entity) [(decl e _)]) (function private static :int F [] 1)])])",
                AstDump.dump(parseClean("using System.Collections.Generic;\npublic class P : AiScript { public readonly int n = 1; Entity? e; private static int F() => 1; }").program()));
        // 修飾子は C# の慣例の順（アクセス → static → override → readonly）に並べる。メンバーの字下げは 4 字。空行は書いたとおり
        String messy = "using System;\nusing Lunex;\npublic class P:ComputerScript{static private int F(){return 1;}\nreadonly public int n=1;const int K=2;public override void Main(){Console.WriteLine(F());}}";
        assertEquals("using System;\nusing Lunex;\npublic class P : ComputerScript {\n    private static int F() { return 1; }\n    public readonly int n = 1;\n"
                + "    const int K = 2;\n    public override void Main() { Console.WriteLine(F()); }\n}\n", ScriptTestSupport.format(messy));
        assertEquals("public class P : ComputerScript {}\n", ScriptTestSupport.format("public class P : ComputerScript { }"));
    }

    // ------------------------------------------------------------------
    // 未対応の構文を黙って読み飛ばさない
    // ------------------------------------------------------------------

    @Test
    void unsupportedSyntaxIsReportedWithAReason() {
        String[][] cases = {
                {"class A<T> {}", "unsupported_class"},
                {"class A : B, C {}", "unsupported_class"},
                {"void f() { class A {} }", "unsupported_class"},
                {"class A { class B {} }", "unsupported_class"},
                {"interface I {}", "unsupported_class"},
                {"struct P {}", "unsupported_class"},
                {"enum E { A }", "enum_place"},
                {"f(base);", "unsupported_base"},
                {"void f() { int x { get; } }", "property_place"},
                {"void f() { int x => 1; }", "property_place"},
                {"try { a(); }", "try_without_catch"},
                {"throw;", "rethrow_outside_catch"},
                {"var x = 1 + throw e;", "throw_place"},
                {"namespace N {}", "unsupported_module"},
                {"using static System.Math;", "unsupported_using"},
                {"using M = System.Math;", "unsupported_using"},
                {"void f() { using System; }", "unsupported_module"},
                {"var xs = [..ys];", "unsupported_spread"},
                {"[a, b] = c;", "invalid_assignment_target"},
                {"int (a, b) = t;", "deconstruction_place"},
                {"f(var (a, b));", "deconstruction_place"},
                {"yield return 1;", "unsupported_generator"},
                {"outer: for (;;) {}", "unsupported_label"},
                {"goto end;", "unsupported_label"},
                {"for (int i = 0, j = 0; i < 1; i++, j++) {}", "unsupported_comma"},
                {"var y = x as string;", "unsupported_operator"},
                {"if (x is { Length: 1 }) {}", "unsupported_pattern"},
                {"if (x is [1, 2]) {}", "unsupported_pattern"},
                {"if (x is (1, 2)) {}", "unsupported_pattern"},
                {"if (x is var y) {}", "unsupported_pattern"},
                {"var r = x switch { var y => 1 };", "unsupported_pattern"},
                {"x = typeof(y);", "unsupported_operator"},
                {"x = a >>> b;", "unsupported_operator"},
                {"var o = { [k]: 1 };", "expected"},
                {"var o = { a: 1 };", "expected"},
                {"f(1, { speed: 1.2 });", "expected"},
                {"var a = [1, , 2];", "expected"},
                {"long n = 1;", "unsupported_numeric_type"},
                {"var n = 1L;", "unsupported_numeric_type"},
                {"var n = 1.5f;", "unsupported_numeric_type"},
                {"var n = 1.5m;", "unsupported_numeric_type"},
                {"abstract void f() {}", "unsupported_keyword"},
                {"virtual void f() {}", "unsupported_keyword"},
                {"sealed class A {}", "unsupported_keyword"},
                {"x = $\"{a ? b : c}\";", "interpolation_conditional"},
                {"var x = new Foo { A = 1 };", "unsupported_keyword"},
                {"x = 'ab';", "char_literal"},
                {"x = `a${b}`;", "unexpected_char"},
                {"for (var x of xs) {}", "expected"},
                {"foreach (var x of xs) {}", "expected"},
                {"var x = new int[3];", "unsupported_array_creation"},
                {"var x = new int[] { 1 };", "unsupported_array_creation"},
                {"x = $\"a}b\";", "interpolation_brace"},
                {"var o = { a = 1 };", "expected"},
                {"int event = 1;", "reserved_word"},
                {"var f = (int a, b) => a;", "mixed_lambda_parameters"},
                {"int x;", "missing_initializer"},
                {"var x;", "missing_initializer"},
                {"break;", "break_outside_loop"},
                {"while (a) { void f() { continue; } }", "continue_outside_loop"},
                {"return 1;", "return_outside_function"},
                {"void f() { await g(); }", "await_outside_async"},
                {"switch (a) { default: break; default: break; }", "duplicate_default"},
                {"void f(int a, int a) {}", "duplicate_parameter"},
                {"void f(int a = 1, int b) {}", "required_after_optional"},
                {"void f(a) {}", "expected"},
                {"int class = 1;", "reserved_word"},
                {"1 = 2;", "invalid_assignment_target"},
                {"a + 1;", "invalid_expression_statement"},
                {"var s = \"abc", "unterminated_string"},
                {"var s = $\"abc{x}", "unterminated_string"},
                {"/* abc", "unterminated_comment"},
                {"var s = \"\\q\";", "invalid_escape"},
                {"var x = 1; }", "unexpected_token"},
                {"case 1: x();", "unexpected_token"},
                {"var x = 1 # 2;", "unexpected_char"},
        };
        for (String[] c : cases) {
            Parser.Result r = Parser.parse(c[0]);
            assertTrue(codes(r.diagnostics()).contains(c[1]), c[0] + " → " + describe(r) + "（期待: " + c[1] + "）");
            assertTrue(r.hasErrors(), c[0]);
        }
    }

    @Test
    void unreadableStatementsAreKeptVerbatimAndParsingContinues() {
        Parser.Result r = Parser.parse("int a = 1;\nstruct A { void x() {} }\nint b = 2;\n");
        assertEquals(List.of("unsupported_class"), codes(r.diagnostics()));
        assertEquals(3, r.program().body.size());
        assertInstanceOf(Ast.ErrorStmt.class, r.program().body.get(1));
        assertEquals("struct A { void x() {} }", ((Ast.ErrorStmt) r.program().body.get(1)).text);
        assertInstanceOf(Ast.VarDecl.class, r.program().body.get(2));
    }

    // ------------------------------------------------------------------
    // 上限
    // ------------------------------------------------------------------

    @Test
    void deeplyNestedInputIsRejectedWithoutExhaustingTheStack() {
        String parens = "x = " + "(".repeat(50_000) + "1" + ")".repeat(50_000) + ";";
        assertEquals(List.of("too_deep"), codes(Parser.parse(parens).diagnostics()));
        String blocks = "{".repeat(50_000) + "}".repeat(50_000);
        assertEquals(List.of("too_deep"), codes(Parser.parse(blocks).diagnostics()));
        String unary = "x = " + "!".repeat(50_000) + "a;";
        assertEquals(List.of("too_deep"), codes(Parser.parse(unary).diagnostics()));
        String chain = "x = a" + " + a".repeat(5_000) + ";";
        assertEquals(List.of("too_deep"), codes(Parser.parse(chain).diagnostics()));
        String calls = "a" + ".b()".repeat(5_000) + ";";
        assertEquals(List.of("too_deep"), codes(Parser.parse(calls).diagnostics()));
        String lambdas = "f = " + "x => ".repeat(50_000) + "x;";
        assertEquals(List.of("too_deep"), codes(Parser.parse(lambdas).diagnostics()));
        // 上限の内側は通る
        String ok = "x = " + "(".repeat(40) + "1" + ")".repeat(40) + ";";
        assertEquals(List.of(), codes(Parser.parse(ok).diagnostics()));
        assertEquals(List.of("source_too_large"),
                codes(Parser.parse("a;".repeat(Parser.MAX_SOURCE_CHARS)).diagnostics()));
    }

    // ------------------------------------------------------------------
    // 位置（Monaco と同じ: 1 始まり、UTF-16 の列）
    // ------------------------------------------------------------------

    @Test
    void positionsCountUtf16UnitsWithJapaneseAndEmoji() {
        String src = "var 名前 = \"😀\"; var x = ;\r\nvar y = 1;\rvar z = @;\n";
        Parser.Result r = Parser.parse(src);
        List<Diagnostic> d = r.diagnostics();
        assertFalse(d.isEmpty());
        // "var 名前 = \"😀\"; var x = " は 23 UTF-16 単位（絵文字は 2）→ ; は 24 列
        assertEquals(new Source.Position(1, 24, 23), r.source().position(d.get(0).span().start()));
        assertEquals(";", src.substring(d.get(0).span().start(), d.get(0).span().end()));
        // \r\n と \r はどちらも 1 つの改行
        Diagnostic at = d.stream().filter(x -> x.code() == DiagCode.UNEXPECTED_CHAR).findFirst().orElseThrow();
        assertEquals(3, r.source().position(at.span().start()).line());
        assertEquals(9, r.source().position(at.span().start()).column());
        assertEquals(at.span().start(), r.source().offset(3, 9));
        // 名前の範囲
        Ast.VarDecl v = (Ast.VarDecl) r.program().body.get(0);
        assertEquals("名前", src.substring(v.declarators.get(0).name.span().start(), v.declarators.get(0).name.span().end()));
    }

    @Test
    void literalsAreDecoded() {
        Parser.Result r = parseClean("var a = \"\\u00E9\\U0001F600\\n\\\"\\0\";\nvar b = 0xFF + 0b101 + 1_000;\nvar c = 1.5e3 + .5 + 2d;\n");
        Ast.Declarator a = ((Ast.VarDecl) r.program().body.get(0)).declarators.get(0);
        assertEquals("é😀\n\"\0", ((Ast.StringLit) a.init).value);
        assertEquals("var a = \"é😀\\n\\\"\\0\";\nvar b = 0xFF + 0b101 + 1_000;\nvar c = 1.5e3 + .5 + 2d;\n",
                Formatter.format(r.program()));
        assertEquals(255 + 5 + 1000, sumOf(r, 1));
        assertEquals(1500 + 0.5 + 2, sumOf(r, 2));
        Ast.Binary b = (Ast.Binary) ((Ast.VarDecl) r.program().body.get(1)).declarators.get(0).init;
        assertTrue(((Ast.NumberLit) b.right).integer);
        Ast.Binary c = (Ast.Binary) ((Ast.VarDecl) r.program().body.get(2)).declarators.get(0).init;
        assertFalse(((Ast.NumberLit) c.right).integer, "2d は double");
        // 補間文字列の {{ }} は原文のまま残す
        assertEquals("s = $\"a{{b}}{c}\";\n", format("s = $\"a{{b}}{c}\";"));
        Ast.InterpolatedString t = (Ast.InterpolatedString) ((Ast.Assign) ((Ast.ExprStmt) parseClean("s = $\"a{{b}}{c}\";")
                .program().body.get(0)).expr).value;
        assertEquals(List.of("a{b}", ""), t.cooked);
    }

    private static double sumOf(Parser.Result r, int index) {
        Ast.Expr e = ((Ast.VarDecl) r.program().body.get(index)).declarators.get(0).init;
        double total = 0;
        while (e instanceof Ast.Binary b) {
            total += ((Ast.NumberLit) b.right).value;
            e = b.left;
        }
        return total + ((Ast.NumberLit) e).value;
    }

    // ------------------------------------------------------------------
    // 書式化とコメント
    // ------------------------------------------------------------------

    @Test
    void formatterNormalizesOnceAndKeepsComments() {
        String src = """
                // header

                /* block */
                int a = 1 + 2 * 3;   // after a
                string s = "x";
                f(a, // after first
                  b);
                g(
                  1,
                  // before 2
                  2
                );
                if (a) { x = 1; } // after then
                else x = 2;
                x = a /* mid */ + b;
                x = a +
                  // own line inside an expression
                  b;
                int f() {
                    // only a comment before return
                    return /* why */ 1;
                }
                if (b) {
                  // nothing yet
                }
                g(a,speed:1.2,
                  // why
                  distance:(3));
                switch (k) {
                  case 1:
                  case 2:
                    x = 1;
                    break;
                  default: {
                    x = 3;
                    break;
                  }
                }
                /* end of file */
                """;
        String out = assertRoundTrip(src);
        assertEquals("""
                // header

                /* block */
                int a = 1 + 2 * 3; // after a
                string s = "x";
                f(
                    a, // after first
                    b
                );
                g(
                    1,
                    // before 2
                    2
                );
                if (a) { x = 1; } // after then
                else x = 2;
                x = a /* mid */ + b;
                x = a + /* own line inside an expression */ b;
                int f() {
                    // only a comment before return
                    return /* why */ 1;
                }
                if (b) {
                    // nothing yet
                }
                g(
                    a,
                    speed: 1.2,
                    // why
                    distance: 3
                );
                switch (k) {
                    case 1:
                    case 2:
                        x = 1;
                        break;
                    default: {
                        x = 3;
                        break;
                    }
                }
                /* end of file */
                """, out);
    }

    @Test
    void formatterKeepsMeaningfulParenthesesOnly() {
        assertEquals("x = (a + b) * c;\n", format("x = ((a + b)) * (c);"));
        assertEquals("x = a - (b - c);\n", format("x = a - (b - c);"));
        assertEquals("x = a - b - c;\n", format("x = (a - b) - c;"));
        assertEquals("x = (a?.b)();\n", format("x = (a?.b)();"));
        assertEquals("x = (a ?? b) || c;\n", format("x = (a ?? b) || c;"));
        assertEquals("x = a ?? (b && c);\n", format("x = a ?? (b && c);"));
        assertEquals("x = (a?.b).c;\n", format("x = (a?.b).c;"));
        assertEquals("x = a?.b.c;\n", format("x = (a?.b.c);"));
        assertEquals("x = new Pos(1, 2, 3).X;\n", format("x = (new Pos(1,2,3)).X;"));
        assertEquals("f(a, speed: 1.2, distance: a + b);\n", format("f(a,speed:(1.2),distance:(a+b));"));
        assertEquals("f(a: b = 1);\n", format("f(a: (b = 1));"));
        assertEquals("x = - -a;\n", format("x = -(-a);"));
        assertEquals("x = (1).ToString();\n", format("x = (1).ToString();"));
        assertEquals("x = (a = b) + 1;\n", format("x = (a = b) + 1;"));
        assertEquals("x = (int)(a + b);\n", format("x = (int)(a + b);"));
        assertEquals("x = -(int)a.b;\n", format("x = -((int)a.b);"));
        assertEquals("x = $\"{(a ? b : c)}\";\n", format("x = $\"{(a ? b : c)}\";"));
        assertEquals("Func<int, bool>? p = null;\n", format("Func<int,bool>? p = null;"));
        assertEquals("Dictionary<string, Dictionary<string, int>> m = new();\n", format("Dictionary<string,Dictionary<string,int>> m = new();"));
        assertEquals("async Task<int> f() => 1;\n", format("async Task<int> f() => 1;"));
    }

    @Test
    void diagnosticMessagesExistInJapaneseAndEnglishWithTheSameArguments() {
        for (DiagCode c : DiagCode.values()) {
            String ja = c.template(Locale.JAPANESE);
            String en = c.template(Locale.ENGLISH);
            assertFalse(ja.isBlank(), c.id());
            assertFalse(en.isBlank(), c.id());
            assertNotEquals(ja, en, c.id() + " の日英が同じ");
            assertEquals(c.arity(Locale.JAPANESE), c.arity(Locale.ENGLISH), c.id() + " の引数の数");
        }
        Diagnostic d = Diagnostic.of(DiagCode.UNDECLARED, new Span(0, 1), "foo");
        assertEquals("foo は宣言されていません", d.message(Locale.JAPANESE));
        assertEquals("foo is not declared", d.message(Locale.ENGLISH));
    }

    /** 引数のない () の中と、本体の前のコメントも残る（PK-3 で直した）。 */
    @Test
    void commentsBeforeAMethodBodyAreKept() {
        assertEquals("void f() /* a */ {\n    g();\n}\n", assertRoundTrip("void f(/* a */) {\n    g();\n}\n"));
        assertEquals("void f(int x) /* b */ {\n    g();\n}\n", assertRoundTrip("void f(int x) /* b */ {\n    g();\n}\n"));
    }

    @Test
    void emptyAndCommentOnlyPrograms() {
        assertEquals("", Formatter.format(parseClean("").program()));
        assertEquals("", Formatter.format(parseClean("  \n\n").program()));
        assertEquals("// only\n", assertRoundTrip("// only"));
        assertEquals("/* a */\n// b\n", assertRoundTrip("/* a */\n\n// b\n"));
    }
}
