package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.Values;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static com.nishiyu.lunex.script.lang.ScriptTestSupport.DocExample;
import static com.nishiyu.lunex.script.lang.ScriptTestSupport.docExamples;
import static org.junit.jupiter.api.Assertions.*;

/**
 * PL-2: 命令列と実行器の意味（C# に合わせた数値・文字列・制御・クロージャ・json の境界）。
 * 時刻とホストは偽物（{@link ScriptRunner}）。
 */
class ScriptExecTest {

    /** プログラムを動かし、終わるまで tick して {@code console.log} の出力を返す。 */
    private static ScriptRunner runProgram(String src) {
        ScriptRunner r = ScriptRunner.start(src, Limits.DEFAULT.withTaskBudget(1_000_000).withInstanceBudget(1_000_000)
                .withTickBudget(1_000_000));
        for (int i = 0; i < 50 && r.inst.liveTasks() > 0; i++) r.ticks(1);
        if (r.inst.liveTasks() == 0) r.ticks(1);
        return r;
    }

    private static List<String> run(String body) {
        ScriptRunner r = runProgram("public class Program : ComputerScript {\npublic override void Main() {\n" + body + "\n}\n}\n");
        assertEquals(List.of(), r.reported.stream().map(e -> e.describe(r.program.source())).toList(), "実行時の誤り");
        return r.logs;
    }

    private static String eval(String expr) {
        List<String> out = run("Console.WriteLine(" + expr + ");");
        assertEquals(1, out.size());
        return out.get(0);
    }

    /** 誤りで止まることを確かめ、その誤りを返す。 */
    private static ScriptError failing(String body) {
        ScriptRunner r = runProgram("public class Program : ComputerScript {\npublic override void Main() {\n" + body + "\n}\n}\n");
        assertEquals(1, r.reported.size(), "誤りの数: " + r.reported);
        return r.reported.get(0);
    }

    // ------------------------------------------------------------------
    // 数値
    // ------------------------------------------------------------------

    // ==========================================
    // 名前付き引数と値の型（PC-3）
    // ==========================================

    @Test
    void namedArgumentsAreEvaluatedInSourceOrderAndPassedByName() {
        // C# と同じく、引数は書いた順に評価し、宣言の位置へ並べ替えて渡す。省いた引数は既定値
        assertEquals(List.of("c", "a", "114", "a", "c", "b", "152", "1"), run("""
                int Log(string s, int v) {
                    Console.WriteLine(s);
                    return v;
                }
                int F(int a, int b = 10, int c = 100) => a + b + c;
                Console.WriteLine(F(c: Log("c", 3), a: Log("a", 1)) + 100);
                Console.WriteLine(F(Log("a", 100), c: Log("c", 2), b: Log("b", 50)));
                Console.WriteLine(F(b: 0, c: 0, a: 1));
                """));
    }

    @Test
    void recordsAreCreatedWithNewByPositionOrByFieldName() {
        assertEquals(List.of("200 x False", "{\"Ok\":false,\"Status\":1,\"Body\":\"x\",\"Error\":\"e\"}"), run("""
                var r = new HttpResponse(true, 200, "b", "");
                var q = new HttpResponse(Status: 1, Body: "x", Error: "e", Ok: false);
                Console.WriteLine($"{r.Status} {q.Body} {q.Ok}");
                Console.WriteLine(Json.Stringify(q));
                """));
    }

    /** record は C# と同じく、== が項目の値で比べ、文字にすると「名前 { 項目 = 値, … }」になる（PC-3）。 */
    @Test
    void recordsCompareByValueAndPrintLikeCSharp() {
        assertEquals(List.of("True", "False", "True", "True", "Pos { X = 1, Y = 2, Z = 3 }",
                "HttpResponse { Ok = False, Status = 1, Body = x, Error =  }", "at Pos { X = 1, Y = 2, Z = 3 }", "True", "0"), run("""
                var a = new Pos(1, 2, 3);
                var b = new Pos(X: 1, Y: 2, Z: 3);
                Console.WriteLine(a == b);
                Console.WriteLine(a == new Pos(1, 2, 4));
                Console.WriteLine(a != new Pos(1, 2, 4));
                Pos? none = null;
                Console.WriteLine(none == null);
                Console.WriteLine(a);
                Console.WriteLine(new HttpResponse(false, 1, "x", ""));
                Console.WriteLine("at " + a);
                List<Pos> ps = [new Pos(1, 2, 3)];
                Console.WriteLine(ps.Contains(b));
                Console.WriteLine(ps.IndexOf(b));
                """));
    }

    /**
     * Dictionary の並びは .NET と同じ: Remove で空いた置き場所に、次に足す項目が入る（後から空いたものから）。
     * 入れた順ではない（a・b・c から b を消して d を足すと a・d・c）。
     */
    @Test
    void dictionaryOrderFollowsDotNetAfterRemove() {
        assertEquals(List.of("a,d,c", "f,d,e,g", "x,y"), run("""
                Dictionary<string, int> d = new();
                d["a"] = 1;
                d["b"] = 2;
                d["c"] = 3;
                d.Remove("b");
                d["d"] = 4;
                Console.WriteLine(string.Join(",", d.Keys));
                d.Remove("a");
                d.Remove("c");
                d.Add("e", 5);
                d["f"] = 6;
                d["g"] = 7;
                Console.WriteLine(string.Join(",", d.Keys));
                d.Clear();
                d["x"] = 1;
                d["y"] = 2;
                Console.WriteLine(string.Join(",", d.Keys));
                """));
    }

    @Test
    void intAndDoubleFollowCSharp() {
        assertEquals("2", eval("5 / 2"));
        assertEquals("-3", eval("-7 / 2"));
        assertEquals("-1", eval("-7 % 2"));
        assertEquals("2.5", eval("5 / 2.0"));
        // 定数の計算のあふれはコンパイル時の誤り（C# と同じ）。変数の計算は unchecked で回り込む
        assertEquals(List.of("-2147483648"), run("int m = 2147483647;\nConsole.WriteLine(m + 1);"));
        assertEquals("-2147483648", eval("-2147483648"));
        assertEquals("1", eval("(int)1.9"));
        assertEquals("-1", eval("(int)-1.9"));
        // 範囲外の double → int は .NET 9 から飽和する（定数ならコンパイル時の誤り）
        assertEquals(List.of("2147483647", "-2147483648", "0"), run("double big = 1e20;\ndouble nan = 0.0 / 0;\n"
                + "Console.WriteLine((int)big);\nConsole.WriteLine((int)-big);\nConsole.WriteLine((int)nan);"));
        assertEquals("0.30000000000000004", eval("0.1 + 0.2"));
        assertEquals("1E+21", eval("1e21"));
        assertEquals("1.5E-07", eval("0.00000015"));
        assertEquals("-8", eval("-1 << 3"));
        assertEquals("-1", eval("-8 >> 3"));
        assertEquals("6", eval("~-7"));
        assertEquals("True", eval("1 == 1.0"));
        assertEquals("2", eval("(int)Math.Round(2.5)"));
        assertEquals("-2", eval("(int)Math.Floor(-1.5)"));
        assertEquals("3", eval("Math.Abs(-3)"));
        assertEquals("2.5", eval("Math.Max(1, 2.5)"));
        assertEquals("3", eval("Math.Max(1, 3)"));
    }

    @Test
    void intStoredIntoDoubleBecomesDouble() {
        assertEquals(List.of("2.5", "3.5", "1.5", "1.5", "0.5,1", "10", "5.5", "2.00"), run("""
                double d = 5;
                Console.WriteLine(d / 2);
                int i = 7;
                double x = i;
                Console.WriteLine(x / 2);
                double Half(double v) => v / 2;
                Console.WriteLine(Half(3));
                double Three() { return 3; }
                Console.WriteLine(Three() / 2);
                double[] ds = [1, 2];
                Console.WriteLine(string.Join(",", Array.ConvertAll(ds, v => v / 2)));
                double z = 10;
                Console.WriteLine(z);
                z += 0.5;
                z -= 5;
                Console.WriteLine(z);
                double two = 2;
                Console.WriteLine(two.ToString("F2"));
                """));
    }

    @Test
    void randomIntExpressionsMatchJavaSemantics() {
        Random rnd = new Random(7);
        StringBuilder src = new StringBuilder("public class Program : ComputerScript {\npublic override void Main() {\n");
        // 定数の式ではなく変数の式にする（定数の計算のあふれは C# と同じくコンパイル時の誤り）
        for (int i = 0; i < INT_POOL.length; i++) src.append("int v").append(i).append(" = ").append(INT_POOL[i]).append(";\n");
        List<String> expected = new ArrayList<>();
        while (expected.size() < 400) {
            String[] e = intExpr(rnd, 4);
            try {
                int v = evalJava(e[1]);
                expected.add(Integer.toString(v));
                src.append("Console.WriteLine(").append(e[0]).append(");\n");
            } catch (ArithmeticException ignored) {
                // 0 除算・桁あふれの除算は別の試験
            }
        }
        src.append("}\n}\n");
        ScriptRunner r = runProgram(src.toString());
        assertEquals(List.of(), r.reported);
        assertEquals(expected, r.logs);
    }

    private static final int[] INT_POOL = {0, 1, 2, 3, 7, -5, 31, 100, 2147483647, -2147483647, 65536, 46341};

    /** 乱数の式: [Lunex のソース, 前置記法]。 */
    private static String[] intExpr(Random rnd, int depth) {
        if (depth == 0 || rnd.nextInt(4) == 0) {
            int i = rnd.nextInt(INT_POOL.length);
            return new String[]{"v" + i, Integer.toString(INT_POOL[i])};
        }
        String[] ops = {"+", "-", "*", "/", "%", "&", "|", "^", "<<", ">>"};
        if (rnd.nextInt(6) == 0) {
            String[] a = intExpr(rnd, depth - 1);
            String op = rnd.nextBoolean() ? "-" : "~";
            return new String[]{op + "(" + a[0] + ")", "(" + op + "u " + a[1] + ")"};
        }
        String op = ops[rnd.nextInt(ops.length)];
        String[] a = intExpr(rnd, depth - 1);
        String[] b = intExpr(rnd, depth - 1);
        return new String[]{"(" + a[0] + " " + op + " " + b[0] + ")", "(" + op + " " + a[1] + " " + b[1] + ")"};
    }

    /** 前置記法の式を Java の int で計算する（C# と同じく、0 除算と MIN / -1 は ArithmeticException）。 */
    private static int evalJava(String prefix) {
        int[] pos = {0};
        String[] tokens = prefix.replace("(", " ( ").replace(")", " ) ").trim().split("\\s+");
        return evalTokens(tokens, pos);
    }

    private static int evalTokens(String[] t, int[] pos) {
        String tok = t[pos[0]++];
        if (!tok.equals("(")) return Integer.parseInt(tok);
        String op = t[pos[0]++];
        int result;
        if (op.equals("-u") || op.equals("~u")) {
            int a = evalTokens(t, pos);
            result = op.equals("-u") ? -a : ~a;
        } else {
            int a = evalTokens(t, pos);
            int b = evalTokens(t, pos);
            result = switch (op) {
                case "+" -> a + b;
                case "-" -> a - b;
                case "*" -> a * b;
                case "/" -> {
                    if (b == 0 || (a == Integer.MIN_VALUE && b == -1)) throw new ArithmeticException();
                    yield a / b;
                }
                case "%" -> {
                    if (b == 0 || (a == Integer.MIN_VALUE && b == -1)) throw new ArithmeticException();
                    yield a % b;
                }
                case "&" -> a & b;
                case "|" -> a | b;
                case "^" -> a ^ b;
                case "<<" -> a << b;
                default -> a >> b;
            };
        }
        pos[0]++; // ")"
        return result;
    }

    @Test
    void randomDoubleExpressionsMatchJava() {
        Random rnd = new Random(11);
        double[] pool = {0.5, 1.25, -3.0, 1e-3, 7.0, 100.125, 3.0};
        StringBuilder src = new StringBuilder("public class Program : ComputerScript {\npublic override void Main() {\n");
        List<String> expected = new ArrayList<>();
        String[] ops = {"+", "-", "*", "/", "%"};
        for (int i = 0; i < 300; i++) {
            double a = pool[rnd.nextInt(pool.length)];
            int b = rnd.nextInt(9) - 4;
            double c = pool[rnd.nextInt(pool.length)];
            String o1 = ops[rnd.nextInt(ops.length)];
            String o2 = ops[rnd.nextInt(ops.length)];
            double ab = apply(o1, a, b);
            double v = apply(o2, ab, c);
            expected.add(Values.formatDouble(v));
            src.append("Console.WriteLine((").append(Values.formatDouble(a).contains(".") ? Values.formatDouble(a) : Values.formatDouble(a) + ".0")
                    .append(" ").append(o1).append(" (").append(b).append(")) ").append(o2).append(" ")
                    .append(Double.toString(c)).append(");\n");
        }
        src.append("}\n}\n");
        ScriptRunner r = runProgram(src.toString());
        assertEquals(List.of(), r.reported);
        assertEquals(expected, r.logs);
    }

    private static double apply(String op, double a, double b) {
        return switch (op) {
            case "+" -> a + b;
            case "-" -> a - b;
            case "*" -> a * b;
            case "/" -> a / b;
            default -> a % b;
        };
    }

    @Test
    void arithmeticErrorsStopTheTaskWithAPosition() {
        ScriptError e = failing("int zero = 0;\nConsole.WriteLine(1 / zero);");
        assertEquals(RuntimeCode.DIVIDE_BY_ZERO, e.code());
        ScriptError m = failing("int min = -2147483648;\nint minus = -1;\nConsole.WriteLine(min / minus);");
        assertEquals(RuntimeCode.OVERFLOW, m.code());
        ScriptError w = failing("Console.WriteLine(\"x\");\nawait0();\nvoid await0() { int[] xs = [1];\nConsole.WriteLine(xs[3]); }");
        assertEquals(RuntimeCode.INDEX_OUT_OF_RANGE, w.code());
        assertEquals(List.of("3", "1"), w.args());
    }

    @Test
    void errorPositionsPointAtTheFailingExpression() {
        ScriptRunner r = runProgram("public class Program : ComputerScript {\npublic override void Main() {\n    int zero = 0;\n    Console.WriteLine(10 / zero);\n}\n}\n");
        ScriptError e = r.reported.get(0);
        assertEquals(4, r.program.source().position(e.span().start()).line());
        assertEquals("Main", e.function());
        assertEquals("0 で割りました", e.message(Locale.JAPANESE));
        assertTrue(e.describe(r.program.source()).startsWith("4:"), e.describe(r.program.source()));
    }

    // ------------------------------------------------------------------
    // 文字列
    // ------------------------------------------------------------------

    @Test
    void stringsConcatenateAndFormatLikeCSharp() {
        assertEquals(List.of("a12", "3a", "flag: True", "{x} = 1.5", "価格: 120", "BC", "b|c|", "x", "  5", "ABC", "4", "b",
                "True", "2", "a-b"), run("""
                Console.WriteLine("a" + 1 + 2);
                Console.WriteLine(1 + 2 + "a");
                bool flag = true;
                Console.WriteLine("flag: " + flag);
                double x = 1.5;
                Console.WriteLine($"{{x}} = {x}");
                int price = 120;
                Console.WriteLine($"価格: {price}");
                Console.WriteLine("abcd".Substring(1, 2).ToUpper());
                Console.WriteLine("a,b|c|".Substring(2));
                Console.WriteLine("  x ".Trim());
                Console.WriteLine("5".PadLeft(3));
                Console.WriteLine("abc".ToUpper());
                Console.WriteLine("ab😀".Length);
                Console.WriteLine("abc".Substring(1, 1));
                Console.WriteLine("abc".Contains("bc"));
                Console.WriteLine("a,b,c".Split(",").Length - 1);
                Console.WriteLine("a b".Replace(" ", "-"));
                """));
    }

    // ------------------------------------------------------------------
    // 制御
    // ------------------------------------------------------------------

    @Test
    void controlFlowStatementsRunInOrder() {
        assertEquals(List.of("1", "3", "while 4", "do 1", "i=0", "i=2", "two", "small", "other", "big", "x:yes", "6"), run("""
                for (int i = 0; i < 5; i++) {
                    if (i == 2) {
                        continue;
                    }
                    if (i % 2 == 1) {
                        Console.WriteLine(i);
                    }
                }
                int n = 0;
                while (true) {
                    n++;
                    if (n > 3) {
                        break;
                    }
                }
                Console.WriteLine($"while {n}");
                int d = 0;
                do {
                    d++;
                } while (d < 1);
                Console.WriteLine($"do {d}");
                for (int i = 0; i < 4; i += 2) {
                    Console.WriteLine($"i={i}");
                }
                int[] ks = [2, 1, 5, 9];
                foreach (var k in ks) {
                    switch (k) {
                        case 2:
                            Console.WriteLine("two");
                            break;
                        case 1:
                        case 3:
                            Console.WriteLine("small");
                            break;
                        case 9:
                            Console.WriteLine("big");
                            break;
                        default:
                            Console.WriteLine("other");
                            break;
                    }
                }
                string s = "x";
                switch (s) {
                    case "x":
                        Console.WriteLine("x:" + (s.Length == 1 ? "yes" : "no"));
                        break;
                }
                int total = 0;
                int[] vs = [1, 2, 3];
                foreach (var v in vs) {
                    total += v;
                }
                Console.WriteLine(total);
                """));
    }

    @Test
    void nullOperatorsShortCircuit() {
        assertEquals(List.of("fallback", "null", "3", "set", "kept", "null", "rhs", "False", "True"), run("""
                string? s = null;
                Console.WriteLine(s ?? "fallback");
                int[]? xs = null;
                int? len = xs?.Length;
                Console.WriteLine(len == null ? "null" : "x");
                xs = [1, 2, 3];
                Console.WriteLine(xs?.Length ?? 0);
                string? t = null;
                t ??= "set";
                Console.WriteLine(t);
                t ??= "other";
                Console.WriteLine(t == "set" ? "kept" : "changed");
                int[]? none = null;
                int? first = none?[0];
                Console.WriteLine(first == null ? "null" : "x");
                bool Rhs() {
                    Console.WriteLine("rhs");
                    return true;
                }
                bool a = false && Rhs();
                bool b = true || Rhs();
                bool c = true && Rhs();
                Console.WriteLine(a);
                Console.WriteLine(b && c);
                """));
    }

    // ------------------------------------------------------------------
    // 関数とクロージャ
    // ------------------------------------------------------------------

    @Test
    void closuresCaptureStorageLocationsLikeCSharp() {
        assertEquals(List.of("3,3,3", "0,1,2", "0,1,2", "2", "5"), run("""
                List<Func<int>> fs = [];
                for (int i = 0; i < 3; i++) {
                    fs.Add(() => i);
                }
                Console.WriteLine(string.Join(",", fs.ConvertAll(f => f())));
                List<Func<int>> gs = [];
                int[] zs = [0, 1, 2];
                foreach (var x in zs) {
                    gs.Add(() => x);
                }
                Console.WriteLine(string.Join(",", gs.ConvertAll(g => g())));
                List<Func<int>> hs = [];
                for (int i = 0; i < 3; i++) {
                    int j = i;
                    hs.Add(() => j);
                }
                Console.WriteLine(string.Join(",", hs.ConvertAll(h => h())));
                int count = 0;
                Action inc = () => { count++; };
                Func<int> get = () => count;
                inc();
                inc();
                Console.WriteLine(get());
                count = 5;
                Console.WriteLine(get());
                """));
    }

    @Test
    void localFunctionsAreHoistedAndRecursive() {
        assertEquals(List.of("55", "True", "7", "12", "10"), run("""
                Console.WriteLine(Fib(10));
                int Fib(int n) => n < 2 ? n : Fib(n - 1) + Fib(n - 2);
                bool IsEven(int n) => n == 0 ? true : IsOdd(n - 1);
                bool IsOdd(int n) => n == 0 ? false : IsEven(n - 1);
                Console.WriteLine(IsEven(10));
                int Add(int a, int b = 5) => a + b;
                Console.WriteLine(Add(2));
                Console.WriteLine(Add(2, 10));
                int Total(int[] xs) {
                    int sum = 0;
                    foreach (var x in xs) {
                        sum += x;
                    }
                    return sum;
                }
                Console.WriteLine(Total([1, 2, 3, 4]));
                """));
    }

    @Test
    void topLevelFunctionsAndConstants() {
        ScriptRunner r = runProgram("""
                public class Program : ComputerScript {
                    const int LIMIT = 3;
                    const string NAME = "lx";
                    int Twice(int x) => x * 2;

                    public override void Main() {
                        Console.WriteLine($"{NAME}:{Twice(LIMIT)}");
                    }
                }
                """);
        assertEquals(List.of("lx:6"), r.logs);
    }

    @Test
    void deepRecursionHitsTheFrameLimit() {
        ScriptError e = failing("int Down(int n) => Down(n + 1);\nConsole.WriteLine(Down(0));");
        assertEquals(RuntimeCode.RECURSION_LIMIT, e.code());
        assertEquals(List.of(String.valueOf(Limits.DEFAULT.maxFrames())), e.args());
    }

    // ------------------------------------------------------------------
    // 配列・Map・オブジェクト
    // ------------------------------------------------------------------

    @Test
    void arrayMapAndObjectOperations() {
        assertEquals(List.of("1,2,3,4", "3", "2,4", "2", "True", "False", "-1", "2", "2,3", "[1,2,3]", "a=1", "2", "True",
                "False", "a,b,c", "3", "1", "7", "11", "3", "[10,21]"), run("""
                List<int> xs = [1, 2, 3];
                xs.Add(4);
                Console.WriteLine(string.Join(",", xs));
                xs.RemoveAt(xs.Count - 1);
                Console.WriteLine(xs.Count);
                Console.WriteLine(string.Join(",", xs.FindAll(x => x % 2 == 1).ConvertAll(x => x + 1)));
                Console.WriteLine(xs.FindIndex(x => x > 2));
                Console.WriteLine(xs.Exists(x => x == 2));
                Console.WriteLine(xs.TrueForAll(x => x > 1));
                Console.WriteLine(xs.IndexOf(9));
                Console.WriteLine(xs.IndexOf(3));
                Console.WriteLine(string.Join(",", xs.GetRange(1, 2)));
                Console.WriteLine(Json.Stringify(xs));
                var m = new Dictionary<string, int>();
                m["a"] = 1;
                m.Add("b", 2);
                xs.ForEach(x => { m["c"] = x; });
                int a = m["a"];
                Console.WriteLine($"a={a}");
                Console.WriteLine(m.Count - 1);
                Console.WriteLine(m.ContainsKey("b"));
                Console.WriteLine(m.Remove("zz"));
                Console.WriteLine(string.Join(",", m.Keys));
                Console.WriteLine(m["c"]);
                var o = new Dictionary<string, int>();
                o["count"] = 1;
                Console.WriteLine(o["count"]);
                o["count"] += 6;
                Console.WriteLine(o["count"]);
                xs[0] = 10;
                xs[0]++;
                Console.WriteLine(xs[0]);
                o["count"] = xs.Count;
                Console.WriteLine(o["count"]);
                int[] ys = [10, 20];
                ys[1] += 1;
                Console.WriteLine(Json.Stringify(ys));
                """));
    }

    // ------------------------------------------------------------------
    // json の境界
    // ------------------------------------------------------------------

    @Test
    void jsonBoundaryChecksTypesWithAPath() {
        assertEquals(List.of("価格: 120", "1.5", "a,b"), run("""
                var data = Json.Parse("{\\"items\\":[{\\"price\\":120}],\\"rate\\":1.5,\\"tags\\":[\\"a\\",\\"b\\"]}");
                int price = data.items[0].price;
                Console.WriteLine($"価格: {price}");
                double rate = data.rate;
                Console.WriteLine(rate);
                string[] tags = data.tags;
                Console.WriteLine(string.Join(",", tags));
                """));
        ScriptError e = failing("""
                var data = Json.Parse("{\\"items\\":[{\\"price\\":\\"120\\"}]}");
                int price = data.items[0].price;
                """);
        assertEquals(RuntimeCode.JSON_TYPE, e.code());
        assertEquals(List.of("data.items[0].price", "int", "string \"120\""), e.args());
        assertEquals("data.items[0].price は int のはずですが string \"120\" でした", e.message(Locale.JAPANESE));
        ScriptError missing = failing("""
                var data = Json.Parse("{}");
                int price = data.price;
                """);
        assertEquals(List.of("data.price", "int", "null"), missing.args());
        ScriptError notArray = failing("""
                var data = Json.Parse("{\\"items\\":5}");
                foreach (var item in data.items) {
                    Console.WriteLine(item);
                }
                """);
        assertEquals(RuntimeCode.JSON_TYPE, notArray.code());
        ScriptError syntax = failing("var data = Json.Parse(\"{oops}\");");
        assertEquals(RuntimeCode.JSON_SYNTAX, syntax.code());
        ScriptError cond = failing("var data = Json.Parse(\"1\");\nif (data) {\nConsole.WriteLine(1);\n}");
        assertEquals(List.of("data", "bool", "int 1"), cond.args());
    }

    @Test
    void jsonRoundTripsThroughStringify() {
        assertEquals(List.of("{\"a\":[1,2.5,\"x\",true,null],\"b\":{\"c\":\"\\n\"}}"), run("""
                var data = Json.Parse("{ \\"a\\": [1, 2.5, \\"x\\", true, null], \\"b\\": { \\"c\\": \\"\\\\n\\" } }");
                Console.WriteLine(Json.Stringify(data));
                """));
    }

    // ------------------------------------------------------------------
    // 文書の例とプログラムの ID
    // ------------------------------------------------------------------

    @Test
    void docExamplesCompile() throws IOException {
        for (DocExample ex : docExamples()) {
            CompiledProgram p = LunexScript.compile(Source.of(ex.code()), ex.files(), LedgerDeclarations.forExample(ex.code()));
            assertFalse(p.functions().isEmpty(), ex.toString());
            assertTrue(p.entrySlot() >= 0, ex + " の Main");
        }
    }

    @Test
    void programIdIgnoresCommentsFormattingAndLocalNames() {
        String a = "public class Program : ComputerScript {\npublic override void Main() {\n    int count = 1;\n    Console.WriteLine(count + 1);\n}\n}\n";
        String b = "// コメント\npublic class Program:ComputerScript{public override void Main(){int   n=1; /* x */ Console.WriteLine(n+1);}}";
        String c = "public class Program : ComputerScript {\npublic override void Main() {\n    int count = 1;\n    Console.WriteLine(count + 2);\n}\n}\n";
        String idA = ScriptRunner.compile(a).id();
        assertEquals(idA, ScriptRunner.compile(b).id(), "書式・コメント・ローカル変数の名前だけの違い");
        assertNotEquals(idA, ScriptRunner.compile(c).id(), "実行内容の違い");
        assertEquals(64, idA.length());
    }

    @Test
    void runtimeMessagesHaveMatchingArity() {
        for (RuntimeCode c : RuntimeCode.values()) {
            assertEquals(c.arity(Locale.JAPANESE), c.arity(Locale.ENGLISH), c.id());
        }
    }
}
