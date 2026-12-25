package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.Snapshot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * LINQ（PC-6c。B2.7・B4.11）。C# と同じ結果・呼ぶ順は {@link CSharpRunTest#LINQ_CASES} が .NET と比べる。ここでは .NET と比べられない所を確かめる。
 * <ul>
 *   <li>実行時の誤り（.NET の例外に当たるもの）と、その位置</li>
 *   <li>C# と違う結果になる書き方を拒む診断（値の型の {@code FirstOrDefault()}・大小を比べられない型・鍵にできない型）</li>
 *   <li>途中で予算が切れても、保存して復元しても、続きから同じ結果になる（並び・列挙子・読む処理の状態が保存される）</li>
 * </ul>
 */
class ScriptLinqTest {

    private static final String HEAD = "public class Program : ComputerScript {\npublic override void Main() {\n";
    private static final String TAIL = "\n}\n}\n";

    private static ScriptRunner runProgram(String src, Limits limits) {
        ScriptRunner r = ScriptRunner.start(src, limits);
        for (int i = 0; i < 2_000 && r.inst.liveTasks() > 0; i++) r.ticks(1);
        if (r.inst.liveTasks() == 0) r.ticks(1);
        return r;
    }

    private static final Limits BIG = Limits.DEFAULT.withTaskBudget(1_000_000).withInstanceBudget(1_000_000).withTickBudget(1_000_000);

    private static List<String> run(String body) {
        ScriptRunner r = runProgram(HEAD + body + TAIL, BIG);
        assertEquals(List.of(), r.reported.stream().map(e -> e.describe(r.program.source())).toList(), "実行時の誤り");
        return r.logs;
    }

    private static ScriptError failing(String body) {
        ScriptRunner r = runProgram(HEAD + body + TAIL, BIG);
        assertEquals(1, r.reported.size(), "誤りの数: " + r.reported);
        return r.reported.get(0);
    }

    /** {@code 行:コード}（Main の本体の 1 行目を 1 とする）。 */
    private static List<String> codes(String body) {
        Source src = Source.of(HEAD + body + TAIL);
        return LunexScript.analyze(HEAD + body + TAIL, ScriptRunner.DECLS).diagnostics().stream()
                .map(d -> (src.position(d.span().start()).line() - 2) + ":" + d.code().id()).toList();
    }

    // ------------------------------------------------------------------
    // 実行時の誤り
    // ------------------------------------------------------------------

    @Test
    void emptyAndAmbiguousSequencesFailLikeDotNet() {
        // .NET: InvalidOperationException（Sequence contains no elements など）
        assertEquals(RuntimeCode.NO_ELEMENTS, failing("List<int> e = [];\nConsole.WriteLine(e.First());").code());
        assertEquals(RuntimeCode.NO_ELEMENTS, failing("List<int> e = [];\nConsole.WriteLine(e.Where(x => x > 0).Last());").code());
        assertEquals(RuntimeCode.NO_MATCH, failing("int[] a = [1];\nConsole.WriteLine(a.First(x => x > 5));").code());
        assertEquals(RuntimeCode.NO_MATCH, failing("int[] a = [1];\nConsole.WriteLine(a.OrderBy(x => x).Last(x => x > 5));").code());
        assertEquals(RuntimeCode.MORE_THAN_ONE, failing("int[] a = [1, 2];\nConsole.WriteLine(a.Single());").code());
        assertEquals(RuntimeCode.MORE_THAN_ONE, failing("int[] a = [1, 2];\nConsole.WriteLine(a.Where(x => x > 0).SingleOrDefault(0));").code());
        assertEquals(RuntimeCode.MORE_THAN_ONE_MATCH, failing("int[] a = [1, 2];\nConsole.WriteLine(a.Single(x => x > 0));").code());
        assertEquals(RuntimeCode.NO_ELEMENTS, failing("List<int> e = [];\nConsole.WriteLine(e.Average());").code());
        assertEquals(RuntimeCode.NO_ELEMENTS, failing("List<int> e = [];\nConsole.WriteLine(e.Max());").code());
        assertEquals(RuntimeCode.NO_ELEMENTS, failing("List<double> e = [];\nConsole.WriteLine(e.Min());").code());
        assertEquals(RuntimeCode.NO_ELEMENTS, failing("List<bool> e = [];\nConsole.WriteLine(e.Max());").code());
        assertEquals(RuntimeCode.NO_ELEMENTS, failing("List<Pos> e = [];\nConsole.WriteLine(e.Max(p => p.X));").code());
        // 空でも誤りにならないもの（null か 0）
        assertEquals(List.of("True", "True", "0", "", "True"), run("""
                List<int?> e = [];
                Console.WriteLine(e.Max() == null);
                Console.WriteLine(e.Average() == null);
                Console.WriteLine(e.Sum());
                List<string> s = [];
                Console.WriteLine(s.Min());
                Console.WriteLine(s.FirstOrDefault() == null);"""));
    }

    @Test
    void overflowAndDuplicateKeysFail() {
        // .NET: OverflowException（Sum は checked）・ArgumentException（同じ鍵）
        assertEquals(RuntimeCode.OVERFLOW, failing("int[] a = [2147483647, 1];\nConsole.WriteLine(a.Sum());").code());
        assertEquals(RuntimeCode.OVERFLOW, failing("List<Pos> a = [new Pos(2147483647, 0, 0), new Pos(1, 0, 0)];\nConsole.WriteLine(a.Sum(p => p.X));").code());
        // Average は long で足す（int の和があふれても平均は出る）
        assertEquals(List.of("2147483647"), run("int[] a = [2147483647, 2147483647];\nConsole.WriteLine(a.Average());"));
        ScriptError dup = failing("int[] a = [1, 1];\nvar d = a.ToDictionary(x => x);");
        assertEquals(RuntimeCode.DUPLICATE_KEY, dup.code());
        assertEquals(List.of("1"), dup.args());
    }

    @Test
    void changingTheListWhileReadingFails() {
        // .NET: InvalidOperationException（Collection was modified）
        assertEquals(RuntimeCode.COLLECTION_MODIFIED, failing("List<int> l = [1, 2];\nl.AddRange(l.Where(x => true));").code());
        assertEquals(RuntimeCode.COLLECTION_MODIFIED, failing("List<int> l = [1, 2];\nl.AddRange(l.Select(x => x));").code());
        assertEquals(RuntimeCode.COLLECTION_MODIFIED,
                failing("List<int> l = [1, 2];\nforeach (var x in l.Where(x => true)) {\n    l.Add(3);\n}").code());
        assertEquals(RuntimeCode.COLLECTION_MODIFIED,
                failing("Dictionary<int, int> d = new();\nd[1] = 1;\nd[2] = 2;\nforeach (var k in d.Keys.Where(k => k > 0)) {\n    d[5] = 5;\n}").code());
        // .NET は List の中身を直に読む所（span）で変えても誤りにしないが、Lunex は誤りにする（部分集合を保つ。B4.11）
        assertEquals(RuntimeCode.COLLECTION_MODIFIED,
                failing("List<int> l = [1, 2, 3];\nvar r = l.Where(x => {\n    l[2] = 7;\n    return true;\n}).ToList();").code());
        assertEquals(RuntimeCode.COLLECTION_MODIFIED,
                failing("List<int> l = [1, 2, 3];\nConsole.WriteLine(l.Count(x => {\n    l.Add(x);\n    return true;\n}));").code());
        // AddRange(自分の Skip) は .NET と同じく写してから足す（ICollection）
        assertEquals(List.of("1,2,3,2,3"), run("List<int> l = [1, 2, 3];\nl.AddRange(l.Skip(1));\nConsole.WriteLine(string.Join(\",\", l));"));
    }

    @Test
    void jsonNeedsAMaterializedList() {
        // 読む前の並びは関数を呼ばないと中身が決まらないので、JSON にできない（ToList() で List にする）
        assertEquals(RuntimeCode.JSON_UNSUPPORTED,
                failing("List<int> xs = [1, 2];\nIEnumerable<int> q = xs.Where(x => x > 1);\nConsole.WriteLine(Json.Stringify(q));").code());
        assertEquals(List.of("[2]"), run("List<int> xs = [1, 2];\nConsole.WriteLine(Json.Stringify(xs.Where(x => x > 1).ToList()));"));
    }

    @Test
    void errorsPointAtTheCallOrTheLoop() {
        ScriptRunner r = runProgram(HEAD + "List<int> e = [];\nvar q = e.Where(x => x > 0);\nint n = q.First();\n" + TAIL, BIG);
        assertEquals(1, r.reported.size());
        assertEquals(5, r.program.source().position(r.reported.get(0).span().start()).line(), "First の行");
        ScriptRunner loop = runProgram(HEAD + "List<int> l = [1, 2];\nforeach (var x in l.Where(x => x > 0)) {\n    l.Add(3);\n}\n" + TAIL, BIG);
        assertEquals(1, loop.reported.size());
        assertEquals(4, loop.program.source().position(loop.reported.get(0).span().start()).line(), "foreach の行");
    }

    // ------------------------------------------------------------------
    // 診断
    // ------------------------------------------------------------------

    @Test
    void resultsThatWouldDifferFromCSharpAreRejected() {
        // 値の型の …OrDefault()（C# は 0・false を返す）。既定値を渡す形は使える
        assertEquals(List.of("2:default_of_value_type"), codes("int[] a = [1];\nConsole.WriteLine(a.FirstOrDefault());"));
        assertEquals(List.of("2:default_of_value_type"), codes("List<bool> a = [true];\nConsole.WriteLine(a.LastOrDefault(x => x));"));
        assertEquals(List.of("2:default_of_value_type"), codes("List<Direction> a = [];\nConsole.WriteLine(a.SingleOrDefault());"));
        assertEquals(List.of(), codes("int[] a = [1];\nConsole.WriteLine(a.FirstOrDefault(-1) + a.LastOrDefault(x => x > 0, 0));"));
        assertEquals(List.of(), codes("List<int?> a = [1];\nConsole.WriteLine(a.FirstOrDefault());"));
        // 大小を比べられない型（C# は実行時の例外）
        assertEquals(List.of("2:not_comparable"), codes("List<Pos> ps = [];\nConsole.WriteLine(ps.OrderBy(p => p).Count());"));
        assertEquals(List.of("2:not_comparable"), codes("List<Pos> ps = [];\nConsole.WriteLine(ps.Max());"));
        assertEquals(List.of("2:not_comparable"), codes("List<Pos> ps = [];\nConsole.WriteLine(ps.Min(p => p) == null);"));
        assertEquals(List.of("2:not_comparable"), codes("List<int> xs = [];\nvar o = xs.OrderBy(x => x).ThenBy(x => new List<int>());"));
        assertEquals(List.of(), codes("List<Pos> ps = [];\nvar o = ps.OrderBy(p => p.X).ThenByDescending(p => p.X > 0).ThenBy(p => \"a\");"));
        // 鍵にできない型
        assertEquals(List.of("2:dictionary_key"), codes("List<Pos> ps = [];\nvar d = ps.ToDictionary(p => p);"));
        // 範囲の外（B2.7）
        assertEquals(List.of("2:unknown_property"), codes("int[] a = [1];\nConsole.WriteLine(a.Aggregate((x, y) => x + y));"));
        assertEquals(List.of("2:unknown_property"), codes("int[] a = [1];\nConsole.WriteLine(a.GroupBy(x => x).Count());"));
        // 呼び方を名前で分ける項目はメソッドのまま渡せない（ラムダで包む）
        assertEquals(List.of("2:linq_method_group"), codes("double[] a = [1.5];\nFunc<double> f = a.Sum;"));
        assertEquals(List.of("2:linq_method_group"), codes("int[] a = [1];\nFunc<int, int> f = a.FirstOrDefault;"));
        assertEquals(List.of(), codes("double[] a = [1.5];\nFunc<double> f = () => a.Sum();\nFunc<Func<double, bool>, IEnumerable<double>> g = a.Where;"));
        // IOrderedEnumerable<T> にだけ ThenBy がある
        assertEquals(List.of("2:unknown_property"), codes("int[] a = [1];\nvar o = a.Where(x => x > 0).ThenBy(x => x);"));
    }

    @Test
    void typesFollowCSharp() {
        assertEquals(List.of("int", "double", "double?", "int?", "string?", "bool", "Direction", "IOrderedEnumerable<int>", "Dictionary<string, int>",
                "List<int>", "int[]", "IEnumerable<string>", "int?", "bool"), typesOf("""
                int[] a = [1];
                int?[] n = [1];
                string[] s = ["a"];
                bool[] b = [true];
                Direction[] d = [Direction.Up];
                var t1 = a.Sum();
                var t2 = a.Average();
                var t3 = n.Average();
                var t4 = n.Max();
                var t5 = s.Max();
                var t6 = b.Max();
                var t7 = d.Min();
                var t8 = a.OrderBy(x => x);
                var t9 = s.ToDictionary(x => x, x => x.Length);
                var t10 = a.Select(x => x).ToList();
                var t11 = a.Reverse().ToArray();
                var t12 = a.Select(x => x.ToString());
                var t13 = s.Max(x => x.Length > 1 ? x.Length : null);
                var t14 = s.Min(x => x.Length > 1);
                Console.WriteLine($"{t1}{t2}{t3}{t4}{t5}{t6}{t7}{t13}{t14}");
                Console.WriteLine(t8.Count() + t9.Count + t10.Count + t11.Length + t12.Count());
                """));
    }

    /** {@code var t1 = …} の型を順に。 */
    private static List<String> typesOf(String body) {
        LunexScript.Analysis a = LunexScript.analyze(HEAD + body + TAIL, ScriptRunner.DECLS);
        assertEquals(List.of(), a.diagnostics().stream().map(d -> d.describe(a.syntax().source())).toList());
        List<String> out = new ArrayList<>();
        java.util.Map<String, String> byName = new java.util.HashMap<>();
        for (var sym : a.check().resolutions().values()) {
            if (sym.name().matches("t\\d+")) byName.put(sym.name(), com.nishiyu.lunex.script.lang.types.Types.display(sym.type()));
        }
        for (int i = 1; byName.containsKey("t" + i); i++) out.add(byName.get("t" + i));
        return out;
    }

    // ------------------------------------------------------------------
    // 予算・保存と復元
    // ------------------------------------------------------------------

    /** LINQ を一通り使う重いプログラム（関数の中でも命令を使い、途中で予算が切れる）。 */
    private static final String HEAVY = """
            public class Program : ComputerScript {
                static int Slow(int v) {
                    int s = 0;
                    for (int i = 0; i < 6; i++) s += i;
                    return v + s - 15;
                }
                public override async Task Main() {
                    List<int> xs = [];
                    for (int i = 0; i < 300; i++) xs.Add((i * 37) % 101);
                    var q = xs.Where(v => Slow(v) % 3 != 0).Select(v => Slow(v) * 2);
                    Console.WriteLine($"count {q.Count()}");
                    Console.WriteLine($"sum {q.Sum()} max {q.Max(v => Slow(v))} avg {xs.Average(v => Slow(v) * 0.5)}");
                    var o = xs.OrderByDescending(v => Slow(v) % 10).ThenBy(v => Slow(v));
                    Console.WriteLine($"first {o.First()} last {o.Last()} third {o.Skip(2).First()}");
                    Console.WriteLine($"take {string.Join(",", o.Take(5))}");
                    Console.WriteLine($"distinct {xs.Select(v => Slow(v) % 13).Distinct().Count()}");
                    var d = xs.Distinct().ToDictionary(v => v, v => Slow(v) * 3);
                    Console.WriteLine($"dict {d.Count} {d[36]}");
                    int n = 0;
                    foreach (var v in xs.Where(v => Slow(v) > 50).OrderBy(v => -Slow(v)).Select(v => Slow(v) + 1)) {
                        n += v;
                        if (n % 7 == 0) await Wait(1);
                    }
                    Console.WriteLine($"loop {n}");
                    List<int> copy = new List<int>(xs.Where(v => Slow(v) < 20).Reverse());
                    copy.AddRange(xs.Skip(290).Select(v => Slow(v)));
                    Console.WriteLine($"copy {copy.Count} {copy.Last()} any {xs.Any(v => Slow(v) > 99)} all {xs.All(v => Slow(v) >= 0)}");
                }
            }
            """;

    @Test
    void heavyQueriesGiveTheSameResultWhenPreemptedAndRestored() {
        ScriptRunner plain = runProgram(HEAVY, BIG);
        assertEquals(List.of(), plain.reported);
        assertEquals(8, plain.logs.size(), plain.logs.toString());

        // 小さな予算: 関数の途中・並べ替えの鍵の途中・foreach の MoveNext の途中で何度も止まる
        ScriptRunner r = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(300).withInstanceBudget(300));
        int restores = 0;
        for (int i = 0; i < 20_000 && r.inst.liveTasks() > 0; i++) {
            r.ticks(1);
            if (i % 2 == 0) {
                r.saveAndRestore();
                restores++;
            }
        }
        assertTrue(restores > 50, "何度も途中で保存した: " + restores);
        assertEquals(List.of(), r.reported);
        assertEquals(plain.logs, r.logs, "途中で止めて保存しても同じ結果");
    }

    @Test
    void queriesAndEnumeratorsSurviveSaveAndRestore() {
        String src = """
                public class Program : ComputerScript {
                    IEnumerable<int> saved = [];
                    public override async Task Main() {
                        List<int> xs = [5, 3, 8, 1, 9, 2];
                        saved = xs.Where(v => v > 2).OrderByDescending(v => v).Select(v => v * 10);
                        foreach (var x in saved) {
                            Console.WriteLine(x);
                            await Wait(1);
                        }
                        xs.Add(7);
                        await Wait(1);
                        Console.WriteLine(string.Join(",", saved));
                        var e = xs.Select(v => v + 1).Distinct().Reverse();
                        await Wait(1);
                        Console.WriteLine(e.First());
                    }
                }
                """;
        ScriptRunner r = ScriptRunner.start(src, Limits.DEFAULT);
        for (int i = 0; i < 50 && r.inst.liveTasks() > 0; i++) {
            r.ticks(1);
            r.saveAndRestore();
        }
        assertEquals(List.of(), r.reported);
        assertEquals(List.of("90", "80", "50", "30", "90,80,70,50,30", "8"), r.logs);
    }

    @Test
    void oldSnapshotsAreRejected() {
        assertEquals(9, Snapshot.FORMAT_VERSION);
    }
}
