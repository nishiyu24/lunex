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
        ScriptRunner r = runProgram("public class Program : MachineScript {\npublic override void Main() {\n" + body + "\n}\n}\n");
        assertEquals(List.of(), r.reported.stream().map(e -> e.describe(r.program.source())).toList(), "実行時の誤り");
        return r.logs;
    }

    private static String eval(String expr) {
        List<String> out = run("console.log(" + expr + ");");
        assertEquals(1, out.size());
        return out.get(0);
    }

    /** 誤りで止まることを確かめ、その誤りを返す。 */
    private static ScriptError failing(String body) {
        ScriptRunner r = runProgram("public class Program : MachineScript {\npublic override void Main() {\n" + body + "\n}\n}\n");
        assertEquals(1, r.reported.size(), "誤りの数: " + r.reported);
        return r.reported.get(0);
    }

    // ------------------------------------------------------------------
    // 数値
    // ------------------------------------------------------------------

    @Test
    void intAndDoubleFollowCSharp() {
        assertEquals("2", eval("5 / 2"));
        assertEquals("-3", eval("-7 / 2"));
        assertEquals("-1", eval("-7 % 2"));
        assertEquals("2.5", eval("5 / 2.0"));
        assertEquals("-2147483648", eval("2147483647 + 1"));
        assertEquals("-2147483648", eval("-2147483648"));
        assertEquals("1", eval("(int)1.9"));
        assertEquals("-1", eval("(int)-1.9"));
        assertEquals("2147483647", eval("(int)1e20"));
        assertEquals("0.30000000000000004", eval("0.1 + 0.2"));
        assertEquals("1E+21", eval("1e21"));
        assertEquals("1.5E-07", eval("0.00000015"));
        assertEquals("-8", eval("-1 << 3"));
        assertEquals("-1", eval("-8 >> 3"));
        assertEquals("6", eval("~-7"));
        assertEquals("true", eval("1 == 1.0"));
        assertEquals("2", eval("Math.round(2.5)"));
        assertEquals("-2", eval("Math.floor(-1.5)"));
        assertEquals("3", eval("Math.abs(-3)"));
        assertEquals("2.5", eval("Math.max(1, 2.5)"));
        assertEquals("3", eval("Math.max(1, 3)"));
    }

    @Test
    void intStoredIntoDoubleBecomesDouble() {
        assertEquals(List.of("2.5", "3.5", "1.5", "1.5", "0.5,1", "10", "5.5", "2.00"), run("""
                double d = 5;
                console.log(d / 2);
                int i = 7;
                double x = i;
                console.log(x / 2);
                double Half(double v) => v / 2;
                console.log(Half(3));
                double Three() { return 3; }
                console.log(Three() / 2);
                double[] ds = [1, 2];
                console.log(ds.map(v => v / 2).join(","));
                double z = 10;
                console.log(z);
                z += 0.5;
                z -= 5;
                console.log(z);
                double two = 2;
                console.log(two.toFixed(2));
                """));
    }

    @Test
    void randomIntExpressionsMatchJavaSemantics() {
        Random rnd = new Random(7);
        StringBuilder src = new StringBuilder("public class Program : MachineScript {\npublic override void Main() {\n");
        List<String> expected = new ArrayList<>();
        while (expected.size() < 400) {
            String[] e = intExpr(rnd, 4);
            try {
                int v = evalJava(e[1]);
                expected.add(Integer.toString(v));
                src.append("console.log(").append(e[0]).append(");\n");
            } catch (ArithmeticException ignored) {
                // 0 除算・桁あふれの除算は別の試験
            }
        }
        src.append("}\n}\n");
        ScriptRunner r = runProgram(src.toString());
        assertEquals(List.of(), r.reported);
        assertEquals(expected, r.logs);
    }

    /** 乱数の式: [Lunex のソース, 前置記法]。 */
    private static String[] intExpr(Random rnd, int depth) {
        if (depth == 0 || rnd.nextInt(4) == 0) {
            int[] pool = {0, 1, 2, 3, 7, -5, 31, 100, 2147483647, -2147483647, 65536, 46341};
            int v = pool[rnd.nextInt(pool.length)];
            String lit = v < 0 ? "(" + v + ")" : Integer.toString(v);
            return new String[]{lit, Integer.toString(v)};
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
        StringBuilder src = new StringBuilder("public class Program : MachineScript {\npublic override void Main() {\n");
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
            src.append("console.log((").append(Values.formatDouble(a).contains(".") ? Values.formatDouble(a) : Values.formatDouble(a) + ".0")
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
        ScriptError e = failing("int zero = 0;\nconsole.log(1 / zero);");
        assertEquals(RuntimeCode.DIVIDE_BY_ZERO, e.code());
        ScriptError m = failing("int min = -2147483648;\nint minus = -1;\nconsole.log(min / minus);");
        assertEquals(RuntimeCode.OVERFLOW, m.code());
        ScriptError w = failing("console.log(\"x\");\nawait0();\nvoid await0() { int[] xs = [1];\nconsole.log(xs[3]); }");
        assertEquals(RuntimeCode.INDEX_OUT_OF_RANGE, w.code());
        assertEquals(List.of("3", "1"), w.args());
    }

    @Test
    void errorPositionsPointAtTheFailingExpression() {
        ScriptRunner r = runProgram("public class Program : MachineScript {\npublic override void Main() {\n    int zero = 0;\n    console.log(10 / zero);\n}\n}\n");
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
        assertEquals(List.of("a12", "3a", "flag: true", "{x} = 1.5", "価格: 120", "BC", "b|c|", "x", "005", "ABC", "4", "b",
                "true", "2", "a-b"), run("""
                console.log("a" + 1 + 2);
                console.log(1 + 2 + "a");
                bool flag = true;
                console.log("flag: " + flag);
                double x = 1.5;
                console.log($"{{x}} = {x}");
                int price = 120;
                console.log($"価格: {price}");
                console.log("abcd".slice(1, 3).toUpperCase());
                console.log("a,b|c|".slice(2));
                console.log("  x ".trim());
                console.log("5".padStart(3, "0"));
                console.log("abc".toUpperCase());
                console.log("ab😀".length);
                console.log("abc"[1]);
                console.log("abc".includes("bc"));
                console.log("a,b,c".split(",").length - 1);
                console.log("a b".replaceAll(" ", "-"));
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
                        console.log(i);
                    }
                }
                int n = 0;
                while (true) {
                    n++;
                    if (n > 3) {
                        break;
                    }
                }
                console.log($"while {n}");
                int d = 0;
                do {
                    d++;
                } while (d < 1);
                console.log($"do {d}");
                for (int i = 0; i < 4; i += 2) {
                    console.log($"i={i}");
                }
                foreach (var k in [2, 1, 5, 9]) {
                    switch (k) {
                        case 2:
                            console.log("two");
                            break;
                        case 1:
                        case 3:
                            console.log("small");
                            break;
                        case 9:
                            console.log("big");
                            break;
                        default:
                            console.log("other");
                            break;
                    }
                }
                string s = "x";
                switch (s) {
                    case "x":
                        console.log("x:" + (s.length == 1 ? "yes" : "no"));
                        break;
                }
                int total = 0;
                foreach (var v in [1, 2, 3]) {
                    total += v;
                }
                console.log(total);
                """));
    }

    @Test
    void nullOperatorsShortCircuit() {
        assertEquals(List.of("fallback", "null", "3", "set", "kept", "null", "rhs", "false", "true"), run("""
                string? s = null;
                console.log(s ?? "fallback");
                int[]? xs = null;
                int? len = xs?.length;
                console.log(len == null ? "null" : "x");
                xs = [1, 2, 3];
                console.log(xs?.length ?? 0);
                string? t = null;
                t ??= "set";
                console.log(t);
                t ??= "other";
                console.log(t == "set" ? "kept" : "changed");
                int[]? none = null;
                int? first = none?[0];
                console.log(first == null ? "null" : "x");
                bool Rhs() {
                    console.log("rhs");
                    return true;
                }
                bool a = false && Rhs();
                bool b = true || Rhs();
                bool c = true && Rhs();
                console.log(a);
                console.log(b && c);
                """));
    }

    // ------------------------------------------------------------------
    // 関数とクロージャ
    // ------------------------------------------------------------------

    @Test
    void closuresCaptureStorageLocationsLikeCSharp() {
        assertEquals(List.of("3,3,3", "0,1,2", "0,1,2", "2", "5"), run("""
                Func<int>[] fs = [];
                for (int i = 0; i < 3; i++) {
                    fs.push(() => i);
                }
                console.log(fs.map(f => f()).join(","));
                Func<int>[] gs = [];
                foreach (var x in [0, 1, 2]) {
                    gs.push(() => x);
                }
                console.log(gs.map(g => g()).join(","));
                Func<int>[] hs = [];
                for (int i = 0; i < 3; i++) {
                    int j = i;
                    hs.push(() => j);
                }
                console.log(hs.map(h => h()).join(","));
                int count = 0;
                Action inc = () => { count++; };
                Func<int> get = () => count;
                inc();
                inc();
                console.log(get());
                count = 5;
                console.log(get());
                """));
    }

    @Test
    void localFunctionsAreHoistedAndRecursive() {
        assertEquals(List.of("55", "true", "7", "12", "10"), run("""
                console.log(Fib(10));
                int Fib(int n) => n < 2 ? n : Fib(n - 1) + Fib(n - 2);
                bool IsEven(int n) => n == 0 ? true : IsOdd(n - 1);
                bool IsOdd(int n) => n == 0 ? false : IsEven(n - 1);
                console.log(IsEven(10));
                int Add(int a, int b = 5) => a + b;
                console.log(Add(2));
                console.log(Add(2, 10));
                int Total(int[] xs) {
                    int sum = 0;
                    foreach (var x in xs) {
                        sum += x;
                    }
                    return sum;
                }
                console.log(Total([1, 2, 3, 4]));
                """));
    }

    @Test
    void topLevelFunctionsAndConstants() {
        ScriptRunner r = runProgram("""
                public class Program : MachineScript {
                    const int LIMIT = 3;
                    const string NAME = "lx";
                    int Twice(int x) => x * 2;

                    public override void Main() {
                        console.log($"{NAME}:{Twice(LIMIT)}");
                    }
                }
                """);
        assertEquals(List.of("lx:6"), r.logs);
    }

    @Test
    void deepRecursionHitsTheFrameLimit() {
        ScriptError e = failing("int Down(int n) => Down(n + 1);\nconsole.log(Down(0));");
        assertEquals(RuntimeCode.RECURSION_LIMIT, e.code());
        assertEquals(List.of(String.valueOf(Limits.DEFAULT.maxFrames())), e.args());
    }

    // ------------------------------------------------------------------
    // 配列・Map・オブジェクト
    // ------------------------------------------------------------------

    @Test
    void arrayMapAndObjectOperations() {
        assertEquals(List.of("1,2,3,4", "4", "2,4", "3", "true", "false", "-1", "2", "2,3", "[1,2,3]", "a=1", "2", "true",
                "false", "b", "1", "7", "11", "3", "[10,21]"), run("""
                int[] xs = [1, 2, 3];
                xs.push(4);
                console.log(xs.join(","));
                console.log(xs.pop() ?? 0);
                console.log(xs.filter(x => x % 2 == 1).map(x => x + 1).join(","));
                console.log(xs.find(x => x > 2) ?? -1);
                console.log(xs.some(x => x == 2));
                console.log(xs.every(x => x > 1));
                console.log(xs.indexOf(9));
                console.log(xs.indexOf(3));
                console.log(xs.slice(1).join(","));
                console.log(JSON.stringify(xs));
                var m = new Map<string, int>();
                m.set("a", 1);
                m.set("b", 2);
                xs.forEach(x => { m.set("c", x); });
                console.log($"a={m.get("a") ?? 0}");
                console.log(m.keys().length - 1);
                console.log(m.has("b"));
                console.log(m.delete("zz"));
                console.log(m.keys()[1]);
                var o = { count: 1, label: "x" };
                console.log(o.count);
                o.count += 6;
                console.log(o.count);
                xs[0] = 10;
                xs[0]++;
                console.log(xs[0]);
                o.count = xs.length;
                console.log(o.count);
                int[] ys = [10, 20];
                ys[1] += 1;
                console.log(JSON.stringify(ys));
                """));
    }

    // ------------------------------------------------------------------
    // json の境界
    // ------------------------------------------------------------------

    @Test
    void jsonBoundaryChecksTypesWithAPath() {
        assertEquals(List.of("価格: 120", "1.5", "a,b"), run("""
                var data = JSON.parse("{\\"items\\":[{\\"price\\":120}],\\"rate\\":1.5,\\"tags\\":[\\"a\\",\\"b\\"]}");
                int price = data.items[0].price;
                console.log($"価格: {price}");
                double rate = data.rate;
                console.log(rate);
                string[] tags = data.tags;
                console.log(tags.join(","));
                """));
        ScriptError e = failing("""
                var data = JSON.parse("{\\"items\\":[{\\"price\\":\\"120\\"}]}");
                int price = data.items[0].price;
                """);
        assertEquals(RuntimeCode.JSON_TYPE, e.code());
        assertEquals(List.of("data.items[0].price", "int", "string \"120\""), e.args());
        assertEquals("data.items[0].price は int のはずですが string \"120\" でした", e.message(Locale.JAPANESE));
        ScriptError missing = failing("""
                var data = JSON.parse("{}");
                int price = data.price;
                """);
        assertEquals(List.of("data.price", "int", "null"), missing.args());
        ScriptError notArray = failing("""
                var data = JSON.parse("{\\"items\\":5}");
                foreach (var item in data.items) {
                    console.log(item);
                }
                """);
        assertEquals(RuntimeCode.JSON_TYPE, notArray.code());
        ScriptError syntax = failing("var data = JSON.parse(\"{oops}\");");
        assertEquals(RuntimeCode.JSON_SYNTAX, syntax.code());
        ScriptError cond = failing("var data = JSON.parse(\"1\");\nif (data) {\nconsole.log(1);\n}");
        assertEquals(List.of("data", "bool", "int 1"), cond.args());
    }

    @Test
    void jsonRoundTripsThroughStringify() {
        assertEquals(List.of("{\"a\":[1,2.5,\"x\",true,null],\"b\":{\"c\":\"\\n\"}}"), run("""
                var data = JSON.parse("{ \\"a\\": [1, 2.5, \\"x\\", true, null], \\"b\\": { \\"c\\": \\"\\\\n\\" } }");
                console.log(JSON.stringify(data));
                """));
    }

    // ------------------------------------------------------------------
    // 文書の例とプログラムの ID
    // ------------------------------------------------------------------

    @Test
    void docExamplesCompile() throws IOException {
        for (DocExample ex : docExamples()) {
            CompiledProgram p = LunexScript.compile(ex.code(), LedgerDeclarations.forExample(ex.code()));
            assertFalse(p.functions().isEmpty(), ex.toString());
            assertTrue(p.entrySlot() >= 0, ex + " の Main");
        }
    }

    @Test
    void programIdIgnoresCommentsFormattingAndLocalNames() {
        String a = "public class Program : MachineScript {\npublic override void Main() {\n    int count = 1;\n    console.log(count + 1);\n}\n}\n";
        String b = "// コメント\npublic class Program:MachineScript{public override void Main(){int   n=1; /* x */ console.log(n+1);}}";
        String c = "public class Program : MachineScript {\npublic override void Main() {\n    int count = 1;\n    console.log(count + 2);\n}\n}\n";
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
