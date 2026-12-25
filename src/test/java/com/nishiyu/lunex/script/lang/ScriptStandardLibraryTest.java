package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.Snapshot;
import com.nishiyu.lunex.script.lang.types.StandardLibrary;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PC-2: 標準ライブラリを C# の名前と型に移す（DESIGN_PLAN.md B §4.6）。
 *
 * <ul>
 *   <li>旧名（{@code console.log}・{@code Math.floor}・{@code xs.push}・{@code json}・{@code Map}）は新しい書き方を示す診断になる</li>
 *   <li>{@code Math} の丸めは double を返し、{@code Round} は偶数への丸め。表示は C# と同じ（{@code True}・null は空）</li>
 *   <li>{@code List<T>}・{@code Dictionary<K, V>}・{@code IEnumerable<T>} は C# と同じ結果・同じ例外（実行時の誤り）</li>
 *   <li>コレクション式は渡し先の型が要る。値の型で {@code default(T)} を返す項目は使えない</li>
 *   <li>保存と復元で、List・Dictionary の版・Keys の眺め・Random.Shared が戻る</li>
 * </ul>
 */
class ScriptStandardLibraryTest {

    private static final String HEAD = "public class Program : ComputerScript {\npublic override void Main() {\n";
    private static final String TAIL = "\n}\n}\n";

    private static ScriptRunner runProgram(String src) {
        ScriptRunner r = ScriptRunner.start(src, Limits.DEFAULT.withTaskBudget(1_000_000).withInstanceBudget(1_000_000)
                .withTickBudget(1_000_000));
        for (int i = 0; i < 50 && r.inst.liveTasks() > 0; i++) r.ticks(1);
        if (r.inst.liveTasks() == 0) r.ticks(1);
        return r;
    }

    private static List<String> run(String body) {
        ScriptRunner r = runProgram(HEAD + body + TAIL);
        assertEquals(List.of(), r.reported.stream().map(e -> e.describe(r.program.source())).toList(), "実行時の誤り");
        return r.logs;
    }

    private static String eval(String expr) {
        List<String> out = run("Console.WriteLine(" + expr + ");");
        assertEquals(1, out.size());
        return out.get(0);
    }

    private static ScriptError failing(String body) {
        ScriptRunner r = runProgram(HEAD + body + TAIL);
        assertEquals(1, r.reported.size(), "誤りの数: " + r.reported);
        return r.reported.get(0);
    }

    private static List<Diagnostic> diagnostics(String body) {
        return LunexScript.analyze(HEAD + body + TAIL, ScriptRunner.DECLS).diagnostics();
    }

    /** {@code 行:コード}（Main の本体の 1 行目を 1 とする）。 */
    private static List<String> codes(String body) {
        Source src = Source.of(HEAD + body + TAIL);
        return diagnostics(body).stream().map(d -> (src.position(d.span().start()).line() - 2) + ":" + d.code().id()).toList();
    }

    // ------------------------------------------------------------------
    // C# にない名前
    // ------------------------------------------------------------------

    /**
     * C# にない名前（JS の名前・小文字の旧名）は、C# のコンパイラと同じく、ふつうの「ない」の誤りになる。旧い書き方の案内はしない
     * （PC-3。名前の表を持たない）。
     */
    @Test
    void namesThatAreNotCSharpAreOrdinaryErrors() {
        assertEquals(List.of("1:undeclared"), codes("console.log(1);"));
        assertEquals(List.of("1:undeclared"), codes("var x = JSON.parse(\"1\");"));
        assertEquals(List.of("1:unknown_property"), codes("int x = Math.floor(1.5);"));
        assertEquals(List.of("1:unknown_property"), codes("var s = \"abc\".slice(1);"));
        assertEquals(List.of("2:unknown_property"), codes("List<int> xs = [1];\nxs.push(2);"));
        assertEquals(List.of("2:unknown_property"), codes("Dictionary<string, int> d = new();\nvar n = d.size;"));
        assertEquals(List.of("1:unknown_type"), codes("Map<string, int> m = new();"));
        assertEquals(List.of("1:unknown_type"), codes("json y = null;"));
        assertEquals(List.of("1:undeclared"), codes("var u = undefined;"));
        Diagnostic d = diagnostics("console.log(1);").get(0);
        assertEquals("console は宣言されていません", d.message(java.util.Locale.JAPANESE));
        assertEquals("console is not declared", d.message(java.util.Locale.ENGLISH));
    }

    // ------------------------------------------------------------------
    // Math と表示
    // ------------------------------------------------------------------

    @Test
    void mathFollowsCSharp() {
        // 丸めは double を返す（表示は整数なら小数点なし）。Round は偶数への丸め
        assertEquals(List.of("2", "-2", "2", "4", "-2", "-0", "-1", "3"), run("""
                double f = Math.Floor(2.7);
                Console.WriteLine(f);
                Console.WriteLine(Math.Floor(-1.5));
                Console.WriteLine(Math.Round(2.5));
                Console.WriteLine(Math.Round(3.5));
                Console.WriteLine(Math.Round(-2.5));
                Console.WriteLine(Math.Ceiling(-0.5));
                Console.WriteLine(Math.Truncate(-1.7));
                int i = (int)Math.Floor(3.9);
                Console.WriteLine(i);
                """));
        assertEquals(List.of("1:narrowing_conversion"), codes("int x = Math.Floor(1.5);"));
        assertEquals("1", eval("Math.Pow(1, 0.0 / 0.0)"));
        assertEquals("1", eval("Math.Pow(-1, 1.0 / 0.0)"));
        assertEquals("1024", eval("Math.Pow(2, 10)"));
        assertEquals("3", eval("Math.Clamp(5, 1, 3)"));
        assertEquals("1.5", eval("Math.Clamp(1.5, 1, 3)"));
        assertEquals("3", eval("Math.Log10(1000)"));
        assertEquals("True", eval("Math.E > 2.718 && Math.E < 2.719"));
        assertEquals("-1", eval("Math.Sign(-0.5)"));
        assertEquals("2147483647", eval("Math.Abs(-2147483647)"));
        assertEquals(RuntimeCode.OVERFLOW, failing("int m = -2147483647 - 1;\nConsole.WriteLine(Math.Abs(m));").code());
        assertEquals(RuntimeCode.INVALID_ARGUMENT, failing("Console.WriteLine(Math.Sign(0.0 / 0.0));").code());
        assertEquals(RuntimeCode.INVALID_ARGUMENT, failing("Console.WriteLine(Math.Clamp(1, 3, 2));").code());
    }

    @Test
    void textFollowsCSharp() {
        assertEquals(List.of("True", "x: False", "[]", "a  b", "", "flag=True", "1E+17", "10000000000000000", "0.0001", "1E-05",
                "Infinity", "-Infinity", "NaN", "-0"), run("""
                Console.WriteLine(true);
                bool b = false;
                Console.WriteLine("x: " + b);
                string? none = null;
                Console.WriteLine("[" + none + "]");
                Console.WriteLine($"a {none} b");
                Console.WriteLine();
                Console.WriteLine($"flag={true}");
                Console.WriteLine(1e17);
                Console.WriteLine(1e16);
                Console.WriteLine(0.0001);
                Console.WriteLine(0.00001);
                Console.WriteLine(1.0 / 0);
                Console.WriteLine(-1.0 / 0);
                Console.WriteLine(0.0 / 0);
                Console.WriteLine(-0.0);
                """));
        // ToString と書式（F だけ。ちょうど半分は偶数の方へ: .NET 10 と同じ。CSharpRunTest で .NET と比べる）
        assertEquals(List.of("True", "12", "2.50", "2", "2.35", "-0.00", "7.000", "1.5"), run("""
                Console.WriteLine(true.ToString());
                Console.WriteLine(12.ToString());
                Console.WriteLine(2.5.ToString("F2"));
                Console.WriteLine(2.5.ToString("F0"));
                Console.WriteLine(2.345.ToString("F2"));
                Console.WriteLine((-0.001).ToString("F2"));
                Console.WriteLine(7.ToString("F3"));
                Console.WriteLine(1.5.ToString());
                """));
        ScriptError fmt = failing("string f = \"0.00\"; Console.WriteLine(1.5.ToString(f));");
        assertEquals(RuntimeCode.FORMAT_NOT_SUPPORTED, fmt.code());
        // Json.Stringify は JSON のまま（true・null は小文字）
        assertEquals("[true,null,1.5]", eval("Json.Stringify(Json.Parse(\"[true, null, 1.5]\"))"));
    }

    @Test
    void stringMethodsFollowCSharp() {
        assertEquals(List.of("bc", "c", "a|b|c", "1", "abc", "x", "A-B", "  7", "7  |", "True", "False", "a,,b", "True", "True"), run("""
                Console.WriteLine("abc".Substring(1));
                Console.WriteLine("abc".Substring(2, 1));
                Console.WriteLine(string.Join("|", "a,b,c".Split(",")));
                Console.WriteLine("abc".Split("").Length);
                Console.WriteLine("abc".Split("x")[0]);
                Console.WriteLine("\\t x \\n".Trim());
                Console.WriteLine("a-b".ToUpper());
                Console.WriteLine("7".PadLeft(3));
                Console.WriteLine("7".PadRight(3) + "|");
                Console.WriteLine("abc".StartsWith("ab"));
                Console.WriteLine("abc".EndsWith("x"));
                Console.WriteLine(string.Join(",", "a,,b".Split(",")));
                Console.WriteLine(string.IsNullOrEmpty(""));
                string? s = null;
                Console.WriteLine(string.IsNullOrEmpty(s));
                """));
        assertEquals(RuntimeCode.ARGUMENT_OUT_OF_RANGE, failing("Console.WriteLine(\"abc\".Substring(2, 5));").code());
        assertEquals(RuntimeCode.ARGUMENT_OUT_OF_RANGE, failing("Console.WriteLine(\"abc\".Substring(4));").code());
        assertEquals(RuntimeCode.INVALID_ARGUMENT, failing("Console.WriteLine(\"abc\".Replace(\"\", \"x\"));").code());
        // 文字列の添字は C# では char。Lunex には char がないので診断にする
        assertEquals(List.of("2:string_read_only"), codes("string s = \"abc\";\ns[0] = 'x';"));
        assertEquals(List.of(), codes("var c = \"abc\"[0];"));
    }

    // ------------------------------------------------------------------
    // List・配列・IEnumerable
    // ------------------------------------------------------------------

    @Test
    void listsFollowCSharp() {
        assertEquals(List.of("0,1,9,2", "True", "False", "1,9", "2", "2,9,1,0", "4", "2,9", "1,2", "0", "2,9,1,0,2,9,1,0"), run("""
                List<int> xs = new List<int>();
                xs.Add(0);
                xs.AddRange([1, 2]);
                xs.Insert(2, 9);
                Console.WriteLine(string.Join(",", xs));
                Console.WriteLine(xs.Remove(0));
                Console.WriteLine(xs.Remove(42));
                Console.WriteLine(string.Join(",", xs.GetRange(0, 2)));
                xs.Insert(0, 0);
                Console.WriteLine(xs.IndexOf(9));
                xs.Reverse();
                Console.WriteLine(string.Join(",", xs));
                Console.WriteLine(xs.Count);
                Console.WriteLine(string.Join(",", xs.FindAll(x => x > 1)));
                List<int> copy = new List<int>([1, 2]);
                copy.Add(3);
                copy.RemoveAt(2);
                Console.WriteLine(string.Join(",", copy));
                copy.Clear();
                Console.WriteLine(copy.Count);
                xs.AddRange(xs);
                Console.WriteLine(string.Join(",", xs));
                """));
        assertEquals(RuntimeCode.ARGUMENT_OUT_OF_RANGE, failing("List<int> xs = [1];\nxs.Insert(3, 1);").code());
        assertEquals(RuntimeCode.ARGUMENT_OUT_OF_RANGE, failing("List<int> xs = [1];\nxs.RemoveAt(1);").code());
        assertEquals(RuntimeCode.ARGUMENT_OUT_OF_RANGE, failing("List<int> xs = [1];\nvar ys = xs.GetRange(1, 1);").code());
        assertEquals(RuntimeCode.INDEX_OUT_OF_RANGE, failing("List<int> xs = [1];\nConsole.WriteLine(xs[1]);").code());
        // ToArray・ToList・new List<T>(xs) は写し
        assertEquals(List.of("1", "3"), run("""
                List<int> xs = [1];
                int[] a = xs.ToArray();
                xs.Add(2);
                Console.WriteLine(a.Length);
                List<int> b = new List<int>(xs);
                b.Add(3);
                Console.WriteLine(b.Count);
                """));
    }

    @Test
    void modifyingAListDuringForeachIsAnError() {
        ScriptError e = failing("List<int> xs = [1, 2];\nforeach (var x in xs) {\n    xs.Add(x);\n}");
        assertEquals(RuntimeCode.COLLECTION_MODIFIED, e.code());
        assertEquals(RuntimeCode.COLLECTION_MODIFIED, failing("List<int> xs = [1, 2];\nforeach (var x in xs) {\n    xs[0] = 5;\n}").code());
        assertEquals(RuntimeCode.COLLECTION_MODIFIED, failing("List<int> xs = [1, 2];\nxs.ForEach(x => { xs.RemoveAt(0); });").code());
        // 最後の要素で変えても、次を読むときに誤りになる（C# の列挙子と同じ）
        assertEquals(RuntimeCode.COLLECTION_MODIFIED, failing("List<int> xs = [1, 2];\nforeach (var x in xs) {\n    if (x == 2) {\n        xs.Add(3);\n    }\n}").code());
        // 抜ければ誤りにならない。配列は大きさが変わらないので要素を書き換えてよい
        assertEquals(List.of("3", "9,2"), run("""
                List<int> xs = [1, 2];
                foreach (var x in xs) {
                    xs.Add(3);
                    break;
                }
                Console.WriteLine(xs.Count);
                int[] a = [1, 2];
                foreach (var x in a) {
                    a[0] = 9;
                }
                Console.WriteLine(string.Join(",", a));
                """));
        // ConvertAll などは C# と同じく、その時の要素数まで読む（途中で足した要素も読む）
        assertEquals(List.of("1,2,3,4", "4"), run("""
                List<int> xs = [1, 2];
                var ys = xs.ConvertAll(x => {
                    if (xs.Count < 4) {
                        xs.Add(xs.Count + 1);
                    }
                    return x;
                });
                Console.WriteLine(string.Join(",", ys));
                Console.WriteLine(xs.Count);
                """));
    }

    @Test
    void arraysHaveFixedSizeAndStaticHelpers() {
        assertEquals(List.of("3", "True", "1", "-1", "True", "False", "2", "2,3", "2,4,6", "1;2;3;", "3", "2"), run("""
                int[] xs = [1, 2, 3];
                Console.WriteLine(xs.Length);
                Console.WriteLine(xs.Contains(2));
                Console.WriteLine(Array.IndexOf(xs, 2));
                Console.WriteLine(Array.IndexOf(xs, 9));
                Console.WriteLine(Array.Exists(xs, x => x > 2));
                Console.WriteLine(Array.TrueForAll(xs, x => x > 2));
                Console.WriteLine(Array.FindIndex(xs, x => x == 3));
                Console.WriteLine(string.Join(",", Array.FindAll(xs, x => x > 1)));
                Console.WriteLine(string.Join(",", Array.ConvertAll(xs, x => x * 2)));
                string acc = "";
                Array.ForEach(xs, x => { acc += x + ";"; });
                Console.WriteLine(acc);
                Console.WriteLine(xs.Count());
                List<int> l = xs.ToList();
                l.RemoveAt(0);
                Console.WriteLine(l.Count);
                """));
        assertEquals(List.of("2:unknown_property"), codes("int[] xs = [1];\nxs.Add(2);"));
        assertEquals(List.of("2:unknown_property"), codes("int[] xs = [1];\nxs.push(2);"));
    }

    @Test
    void collectionsCompareElementsLikeCSharp() {
        assertEquals(List.of("True", "True", "False", "1"), run("""
                List<double> ds = [0.0, 0.0 / 0.0];
                Console.WriteLine(ds.Contains(-0.0));
                Console.WriteLine(ds.Contains(0.0 / 0.0));
                List<dynamic> mixed = [Json.Parse("1.0")];
                Console.WriteLine(mixed.Contains(Json.Parse("1")));
                Console.WriteLine(ds.IndexOf(0.0 / 0.0));
                """));
    }

    // ------------------------------------------------------------------
    // Dictionary
    // ------------------------------------------------------------------

    @Test
    void dictionariesFollowCSharp() {
        assertEquals(List.of("2", "1", "True", "False", "True", "a,b", "1,2", "True", "False", "0", "x", "null"), run("""
                var d = new Dictionary<string, int>();
                d["a"] = 1;
                d.Add("b", 2);
                Console.WriteLine(d.Count);
                Console.WriteLine(d["a"]);
                Console.WriteLine(d.ContainsKey("b"));
                Console.WriteLine(d.ContainsKey("z"));
                Console.WriteLine(d.ContainsValue(2));
                Console.WriteLine(string.Join(",", d.Keys));
                Console.WriteLine(string.Join(",", d.Values));
                Console.WriteLine(d.Remove("a"));
                Console.WriteLine(d.Remove("a"));
                d.Clear();
                Console.WriteLine(d.Count);
                Dictionary<string, string> names = new();
                names["k"] = "x";
                Console.WriteLine(names.GetValueOrDefault("k"));
                string? missing = names.GetValueOrDefault("z");
                Console.WriteLine(missing ?? "null");
                """));
        ScriptError notFound = failing("var d = new Dictionary<string, int>();\nConsole.WriteLine(d[\"x\"]);");
        assertEquals(RuntimeCode.KEY_NOT_FOUND, notFound.code());
        assertEquals("鍵 x は Dictionary にありません", notFound.message(java.util.Locale.JAPANESE));
        assertEquals(RuntimeCode.DUPLICATE_KEY, failing("var d = new Dictionary<string, int>();\nd.Add(\"a\", 1);\nd.Add(\"a\", 2);").code());
        assertEquals(RuntimeCode.KEY_NOT_FOUND, failing("var d = new Dictionary<string, int>();\nd[\"x\"] += 1;").code());
        // double の鍵: int の添字は double にし、-0.0 と 0.0 は同じ鍵
        assertEquals(List.of("one", "zero", "1"), run("""
                Dictionary<double, string> d = new();
                d[1] = "one";
                Console.WriteLine(d[1.0]);
                d[0.0] = "zero";
                Console.WriteLine(d[-0.0]);
                Dictionary<int, int> counts = new();
                counts[3] = 0;
                counts[3]++;
                Console.WriteLine(counts[3]);
                """));
    }

    @Test
    void dictionaryViewsAreLiveAndIterationFollowsDotNetCore() {
        // Keys・Values は辞書を見るだけ（写しではない）
        assertEquals(List.of("1", "2", "a,b"), run("""
                var d = new Dictionary<string, int>();
                d["a"] = 1;
                var keys = d.Keys;
                Console.WriteLine(keys.Count());
                d["b"] = 2;
                Console.WriteLine(keys.Count());
                Console.WriteLine(string.Join(",", keys.ToList()));
                """));
        // foreach の途中で Remove・Clear してよい（.NET Core 3.0 以降）。消した鍵は読まない
        assertEquals(List.of("a", "c", "1,3", "1"), run("""
                var d = new Dictionary<string, int>();
                d["a"] = 1;
                d["b"] = 2;
                d["c"] = 3;
                foreach (var k in d.Keys) {
                    Console.WriteLine(k);
                    if (k == "a") {
                        d.Remove("b");
                    }
                }
                Console.WriteLine(string.Join(",", d.Values));
                foreach (var v in d.Values) {
                    Console.WriteLine(v);
                    d.Clear();
                }
                """));
        // 新しい鍵を足すと誤り。既存の鍵の書き換えは列挙を止めない（.NET 10 と同じ。CSharpRunTest で .NET と比べる）
        assertEquals(RuntimeCode.COLLECTION_MODIFIED,
                failing("var d = new Dictionary<string, int>();\nd[\"a\"] = 1;\nforeach (var k in d.Keys) {\n    d[k + \"x\"] = 1;\n}").code());
        assertEquals(List.of("5,5"),
                run("var d = new Dictionary<string, int>();\nd[\"a\"] = 1;\nd[\"b\"] = 2;\nforeach (var k in d.Keys) {\n    d[k] = 5;\n}\nConsole.WriteLine(string.Join(\",\", d.Values));"));
        // 辞書そのものも回せる（KeyValuePair。PC-6e）
        assertEquals(List.of("[a, 1]"), run("var d = new Dictionary<string, int>();\nd[\"a\"] = 1;\nforeach (var e in d) {\n    Console.WriteLine(e);\n}"));
        assertEquals(List.of("1:not_iterable"), codes("foreach (var e in 1) {}"));
    }

    // ------------------------------------------------------------------
    // 型の規則
    // ------------------------------------------------------------------

    @Test
    void collectionExpressionsNeedATargetType() {
        assertEquals(List.of("1:collection_target"), codes("var xs = [1, 2];"));
        assertEquals(List.of("1:collection_target"), codes("foreach (var x in [1, 2]) {}"));
        assertEquals(List.of("1:collection_target"), codes("dynamic d = [1];"));
        assertEquals(List.of(), codes("int[] a = [1];\nList<int> b = [];\nIEnumerable<int> c = [1, 2];\nList<string>? d = null;\nd = [\"x\"];"));
        assertEquals(List.of("2.5"), run("List<double> ds = [1, 2.5];\nConsole.WriteLine(ds[0] + ds[1] - 1);"));
        // IEnumerable<T> は配列・List・Keys を受ける。要素の型は同じでなければならない（共変ではない）
        assertEquals(List.of(), codes("IEnumerable<int> s = new List<int>();\nint[] arr = [1];\ns = arr;\nvar d = new Dictionary<string, int>();\nIEnumerable<string> ks = d.Keys;"));
        assertEquals(List.of("2:type_mismatch"), codes("List<int> xs = [];\nList<double> ys = xs;"));
    }

    @Test
    void membersThatReturnDefaultOfAValueTypeAreRejected() {
        assertEquals(List.of("2:default_of_value_type"), codes("List<int> xs = [1];\nvar f = xs.Find(x => x > 0);"));
        assertEquals(List.of("2:default_of_value_type"), codes("Dictionary<string, int> d = new();\nvar v = d.GetValueOrDefault(\"a\");"));
        assertEquals(List.of(), codes("List<string> xs = [\"a\"];\nstring? f = xs.Find(x => x != \"\");\nDictionary<string, string> d = new();\nstring? v = d.GetValueOrDefault(\"a\");"));
        Diagnostic d = diagnostics("List<int> xs = [1];\nvar f = xs.Find(x => x > 0);").get(0);
        assertEquals(List.of("Find", "int", "FindIndex"), d.args());
    }

    @Test
    void newMakesListsAndDictionaries() {
        assertEquals(List.of(), codes("var a = new List<int>();\nList<string> b = new();\nvar c = new Dictionary<string, List<int>>();\nList<int> d = new(a);"));
        assertEquals(List.of("1:not_constructible"), codes("var a = new IEnumerable<int>();"));
        assertEquals(List.of("1:type_argument_count"), codes("var a = new List<int, int>();"));
        assertEquals(List.of("1:type_mismatch"), codes("var a = new List<int>(5);"));
        // 鍵は値で比べられる型だけ（C# より狭い。ゲームの値・配列・dynamic は鍵にできない。enum はできる）
        assertEquals(List.of("1:dictionary_key"), codes("Dictionary<Entity, int> d = new();"));
        assertEquals(List.of(), codes("Dictionary<Direction, int> d = new();")); // enum は値で比べる（PC-6a）
        assertEquals(List.of("1:dictionary_key"), codes("var d = new Dictionary<int[], int>();"));
        assertEquals(List.of("1:dictionary_key"), codes("Dictionary<dynamic, int>? d = null;"));
        assertEquals(List.of(), codes("Dictionary<bool, double> a = new();\nDictionary<int, List<string>> b = new();"));
        assertEquals(List.of("1:unknown_type"), codes("json y = null;"));
    }

    // ------------------------------------------------------------------
    // Random
    // ------------------------------------------------------------------

    @Test
    void randomSharedFollowsCSharpRanges() {
        List<String> out = run("""
                bool ok = true;
                for (int i = 0; i < 200; i++) {
                    int a = Random.Shared.Next(3);
                    int b = Random.Shared.Next(-2, 2);
                    double c = Random.Shared.NextDouble();
                    int d = Random.Shared.Next();
                    ok = ok && a >= 0 && a < 3 && b >= -2 && b < 2 && c >= 0 && c < 1 && d >= 0;
                }
                Console.WriteLine(ok);
                Console.WriteLine(Random.Shared.Next(5, 5));
                Console.WriteLine(Random.Shared.Next(0));
                """);
        assertEquals(List.of("True", "5", "0"), out);
        assertEquals(RuntimeCode.ARGUMENT_OUT_OF_RANGE, failing("Console.WriteLine(Random.Shared.Next(2, 1));").code());
        assertEquals(RuntimeCode.ARGUMENT_OUT_OF_RANGE, failing("Console.WriteLine(Random.Shared.Next(-1));").code());
        assertEquals(List.of("2:unknown_property"), codes("double x = 0;\nx = Math.random();"));
    }

    // ------------------------------------------------------------------
    // 保存と復元
    // ------------------------------------------------------------------

    /** List の版・辞書の Keys の眺め・foreach の途中・Random.Shared を保存し、復元後も同じ結果になる。 */
    @Test
    void savedStateKeepsVersionsViewsAndRandom() {
        String src = """
                public class Program : ComputerScript {
                    public override async Task Main() {
                        List<int> xs = [1, 2, 3];
                        var d = new Dictionary<string, int>();
                        d["a"] = 1;
                        var keys = d.Keys;
                        var r = Random.Shared;
                        int sum = 0;
                        foreach (var x in xs) {
                            await Wait(1);
                            sum += x;
                        }
                        d["b"] = 2;
                        Console.WriteLine($"{sum} {keys.Count()} {r.Next(1, 2)}");
                        foreach (var x in xs) {
                            await Wait(1);
                            Console.WriteLine(x);
                        }
                    }
                }
                """;
        ScriptRunner a = ScriptRunner.start(src);
        a.ticks(2);
        a.saveAndRestore();
        for (int i = 0; i < 4; i++) a.ticks(1);
        assertEquals(List.of(), a.reported);
        assertEquals("6 2 1", a.logs.get(0));

        // 2 つ目の foreach の途中で保存し、復元してから List を変えると、版を覚えているので誤りになる
        String modify = """
                public class Program : ComputerScript {
                    public override async Task Main() {
                        List<int> xs = [1, 2, 3];
                        Ping += n => { xs.Add(n); };
                        foreach (var x in xs) {
                            await Wait(1);
                            Console.WriteLine(x);
                        }
                    }
                }
                """;
        ScriptRunner b = ScriptRunner.start(modify);
        b.ticks(1);
        b.saveAndRestore();
        b.dispatch("Ping", 9);
        for (int i = 0; i < 4; i++) b.ticks(1);
        assertEquals(List.of("collection_modified"), b.errorIds());
    }

    @Test
    void olderSnapshotFormatsAreRejected() {
        assertEquals(9, Snapshot.FORMAT_VERSION); // PC-6h: char・HashSet などの集まり・StringBuilder・書きかけの行
        assertEquals(11, com.nishiyu.lunex.script.lang.compile.CompiledProgram.LANGUAGE_VERSION); // PC-6h: char・^1・範囲・default・nameof・!・集まり
        assertEquals(11, com.nishiyu.lunex.script.lang.compile.CompiledProgram.BYTECODE_VERSION); // PC-6h: C2I〜SET_ELEMENT
    }

    // ------------------------------------------------------------------
    // 標準の宣言の表
    // ------------------------------------------------------------------

    /** 補完と説明に出る標準の型の項目は、宣言と実行器の両方にある（宣言だけで動かない項目がない）。 */
    @Test
    void everyBuiltInMemberRuns() {
        List<String> calls = new ArrayList<>();
        calls.add("string s = \"a,b\"; var r0 = s.Length; var r1 = s.Contains(\"a\"); var r2 = s.StartsWith(\"a\"); var r3 = s.EndsWith(\"b\"); "
                + "var r4 = s.IndexOf(\"b\"); var r5 = s.Substring(1); var r6 = s.Substring(0, 1); var r7 = s.ToUpper(); var r8 = s.ToLower(); "
                + "var r9 = s.Trim(); var r10 = s.Split(\",\"); var r11 = s.Replace(\"a\", \"b\"); var r12 = s.PadLeft(4); var r13 = s.PadRight(4); "
                + "var r14 = s.ToString();");
        calls.add("int i = 1; var a = i.ToString(); var b = i.ToString(\"F1\"); double x = 1; var c = x.ToString(); var e = x.ToString(\"F1\"); "
                + "bool t = true; var f = t.ToString();");
        calls.add("int[] xs = [1]; var a = xs.Length; var b = xs.Contains(1); var c = xs.Count(); var e = xs.ToList(); var f = xs.ToArray();");
        calls.add("List<int> l = [1, 2]; var a = l.Count; l.Add(3); l.AddRange([4]); l.Insert(0, 0); var b = l.Remove(4); l.RemoveAt(0); "
                + "var c = l.Contains(1); var e = l.IndexOf(1); var f = l.FindIndex(x => x > 1); var g = l.FindAll(x => x > 1); "
                + "var h = l.Exists(x => x > 1); var i = l.TrueForAll(x => x > 0); var j = l.ConvertAll(x => x * 2); l.ForEach(x => {}); "
                + "var k = l.GetRange(0, 1); l.Reverse(); var m = l.ToArray(); var n = l.ToList(); l.Clear(); "
                + "List<string> ss = [\"a\"]; var o = ss.Find(x => x == \"a\");");
        calls.add("IEnumerable<int> q = [1]; var a = q.Contains(1); var b = q.Count(); var c = q.ToList(); var e = q.ToArray();");
        calls.add("Dictionary<string, string> d = new(); var a = d.Count; d.Add(\"k\", \"v\"); var b = d.ContainsKey(\"k\"); "
                + "var c = d.ContainsValue(\"v\"); var e = d.Keys; var f = d.Values; var g = d.GetValueOrDefault(\"k\"); var h = d.Remove(\"k\"); d.Clear();");
        // LINQ（PC-6c）: 配列・List・並び・Keys のそれぞれで全部の項目
        String linq = "var a1 = R.Where(x => x > 0); var a2 = R.Select(x => x * 2); var a3 = R.OrderBy(x => x).ThenBy(x => -x).ThenByDescending(x => x); "
                + "var a4 = R.OrderByDescending(x => x); var a5 = R.Take(1); var a6 = R.Skip(1); var a7 = R.Distinct(); var a8 = R.Skip(0).Reverse(); var a9 = R.Where(x => x > 0).Reverse(); "
                + "var b1 = R.Any(); var b2 = R.Any(x => x > 0); var b3 = R.All(x => x > 0); var b4 = R.Count(); var b5 = R.Count(x => x > 0); "
                + "var b6 = R.Contains(1); var c1 = R.First(); var c2 = R.First(x => x > 0); var c3 = R.Last(); var c4 = R.Last(x => x > 0); "
                + "var c5 = R.Where(x => x == 1).Single(); var c6 = R.Single(x => x == 1); var d1 = R.FirstOrDefault(0); var d2 = R.FirstOrDefault(x => x > 0, 0); "
                + "var d3 = R.LastOrDefault(0); var d4 = R.LastOrDefault(x => x > 0, 0); var d5 = R.Take(1).SingleOrDefault(0); var d6 = R.SingleOrDefault(x => x == 1, 0); "
                + "var e1 = R.ToList(); var e2 = R.ToArray(); var e3 = R.Distinct().ToDictionary(x => x); var e4 = R.Distinct().ToDictionary(x => x, x => x * 2); "
                + "var f1 = R.Sum(); var f2 = R.Sum(x => x * 0.5); var f3 = R.Average(); var f4 = R.Average(x => x > 1 ? x : null); var f5 = R.Min(); "
                + "var f6 = R.Min(x => x > 1); var f7 = R.Max(); var f8 = R.Max(x => x.ToString()); "
                + "string?[] s = [\"a\", null]; var g1 = s.FirstOrDefault(); var g2 = s.LastOrDefault(); var g3 = s.SingleOrDefault(x => x == \"a\"); "
                + "var g4 = s.FirstOrDefault(x => x == \"b\"); var g5 = s.LastOrDefault(x => x == null); var g6 = s.Take(1).SingleOrDefault();";
        calls.add("int[] R = [1, 2];" + linq);
        calls.add("List<int> R = [1, 2];" + linq);
        calls.add("IEnumerable<int> R = [1, 2];" + linq);
        calls.add("Dictionary<int, int> d = new(); d[1] = 1; d[2] = 2; var R = d.Keys;" + linq);
        calls.add("Dictionary<int, int> d = new(); d[1] = 1; d[2] = 2; var R = d.Values.Select(x => x).Where(x => x > 0);" + linq);
        for (String c : calls) run(c);
        // 標準の型の項目名は宣言の表と同じ（宣言に足して実行器に足し忘れると上の呼び出しで誤りになる）
        java.util.Set<String> linqNames = java.util.Set.of("Where", "Select", "OrderBy", "OrderByDescending", "Take", "Skip", "Distinct", "Reverse",
                "Any", "All", "Count", "Contains", "First", "Last", "Single", "FirstOrDefault", "LastOrDefault", "SingleOrDefault",
                "ToList", "ToArray", "ToDictionary", "Sum", "Average", "Min", "Max");
        java.util.Set<String> arrayNames = new java.util.HashSet<>(linqNames);
        arrayNames.add("Length");
        assertEquals(arrayNames,
                StandardLibrary.memberNames(new com.nishiyu.lunex.script.lang.types.Type.Array(com.nishiyu.lunex.script.lang.types.Types.INT)));
        assertEquals(linqNames,
                StandardLibrary.memberNames(new com.nishiyu.lunex.script.lang.types.Type.Seq(com.nishiyu.lunex.script.lang.types.Types.INT)));
        java.util.Set<String> ordered = new java.util.HashSet<>(linqNames);
        ordered.addAll(List.of("ThenBy", "ThenByDescending"));
        assertEquals(ordered,
                StandardLibrary.memberNames(new com.nishiyu.lunex.script.lang.types.Type.Seq(com.nishiyu.lunex.script.lang.types.Types.INT, true)));
    }
}
