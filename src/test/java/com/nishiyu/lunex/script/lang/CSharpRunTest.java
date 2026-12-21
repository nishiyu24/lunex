package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.run.Casing;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 同じプログラムを Lunex と .NET（C#）で動かし、出力が同じことを確かめる（PC-3）。C# と結果が違う所を残さないための試験で、
 * Dictionary の並び・record・文字列と数の書式・大文字と小文字などを、本物の .NET 10（InvariantGlobalization）と比べる。
 */
class CSharpRunTest {

    /**
     * {@code Main} の本体。Lunex では {@code MachineScript} の {@code void Main()}、C# でも同じ形で動かす。
     * {@code @@} の前はクラスのメンバー（{@link CSharpAgreementTest#program}）。
     */
    static final List<String> CASES = List.of(
            // Dictionary: Remove で空いた所に次の項目が入る（後から空いた所から）
            """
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
            d["d"] = 40;
            Console.WriteLine(string.Join(",", d.Keys));
            Console.WriteLine(string.Join(",", d.Values));
            Console.WriteLine(d.Count);
            foreach (var k in d.Keys) {
                if (k == "f") d.Remove("e");
                Console.WriteLine(k);
            }
            d.Clear();
            d["x"] = 1;
            Console.WriteLine(string.Join(",", d.Keys));
            Dictionary<int, string> n = new();
            for (int i = 0; i < 6; i++) n[i] = $"v{i}";
            n.Remove(1);
            n.Remove(4);
            n.Remove(2);
            n[10] = "a";
            n[11] = "b";
            n[12] = "c";
            n[13] = "d";
            Console.WriteLine(string.Join(",", n.Keys));
            """,
            // record: 値で比べ、名前 { 項目 = 値 } の文字になる
            """
            var a = new Pos(1, 2, 3);
            var b = new Pos(X: 1, Y: 2, Z: 3);
            Console.WriteLine(a == b);
            Console.WriteLine(a != new Pos(1, 2, 4));
            Console.WriteLine(a);
            Console.WriteLine($"at {a}!");
            Console.WriteLine("p=" + b);
            var r = new HttpResponse(false, 404, "nf", "");
            Console.WriteLine(r);
            Console.WriteLine(r == new HttpResponse(false, 404, "nf", ""));
            List<Pos> ps = [new Pos(0, 0, 0), new Pos(1, 2, 3)];
            Console.WriteLine(ps.Contains(b));
            Console.WriteLine(ps.IndexOf(b));
            Console.WriteLine(ps.Remove(new Pos(0, 0, 0)));
            Console.WriteLine(ps.Count);
            """,
            // 文字列
            """
            string s = "Straße İstanbul ǅ ﬁ ΣΑΣ ı ß";
            Console.WriteLine(s.ToUpper());
            Console.WriteLine(s.ToLower());
            Console.WriteLine("abc".Substring(1));
            Console.WriteLine("abcdef".Substring(1, 3));
            Console.WriteLine("a,b,,c".Split(",").Length);
            Console.WriteLine(string.Join("|", "a,b,,c".Split(",")));
            Console.WriteLine("  x  ".Trim() + "]");
            Console.WriteLine("7".PadLeft(3) + "|" + "7".PadRight(3) + "|");
            Console.WriteLine("hello".IndexOf("l"));
            Console.WriteLine("hello".Replace("l", "L"));
            Console.WriteLine("hello".Contains("ell"));
            Console.WriteLine("hello".StartsWith("he") && "hello".EndsWith("lo"));
            string? none = null;
            Console.WriteLine($"[{none}] [{true}] [{false}] [{1.5}]");
            Console.WriteLine("x" + 1 + 2.5 + true);
            List<bool> bs = [true, false];
            Console.WriteLine(string.Join(", ", bs));
            """,
            // 数
            """
            double big = 1e20;
            double nan = 0.0 / 0;
            double neg = -1.9;
            int max = 2147483647;
            Console.WriteLine(0.1 + 0.2);
            Console.WriteLine(1e21);
            Console.WriteLine(1e15);
            Console.WriteLine(1e16);
            Console.WriteLine(1e17);
            Console.WriteLine(12345678901234567.0);
            Console.WriteLine(0.00001);
            Console.WriteLine(1.5e-323);
            Console.WriteLine(2e-308);
            Console.WriteLine(2.5.ToString("F0"));
            Console.WriteLine((-0.5).ToString("F0"));
            Console.WriteLine((-0.001).ToString("F2"));
            Console.WriteLine(0.125.ToString("F2"));
            Console.WriteLine(0.375.ToString("F2"));
            Console.WriteLine(2.345.ToString("F2"));
            Console.WriteLine(1.005.ToString("F20"));
            Console.WriteLine(1e22.ToString("F1"));
            Console.WriteLine(7.ToString("F3"));
            Console.WriteLine(123456789012345.0);
            Console.WriteLine(0.00000015);
            Console.WriteLine(0.0001);
            Console.WriteLine(1 / 3.0);
            Console.WriteLine(-0.0);
            Console.WriteLine(1.0 / 0);
            Console.WriteLine(-1.0 / 0);
            Console.WriteLine(0.0 / 0);
            Console.WriteLine((int)big);
            Console.WriteLine((int)-big);
            Console.WriteLine((int)nan);
            Console.WriteLine((int)neg);
            Console.WriteLine(max + 1);
            Console.WriteLine(-7 / 2);
            Console.WriteLine(-7 % 2);
            Console.WriteLine(-7.5 % 2);
            Console.WriteLine(-1 << 3);
            Console.WriteLine(-8 >> 1);
            Console.WriteLine(Math.Round(2.5));
            Console.WriteLine(Math.Round(-2.5));
            Console.WriteLine(Math.Round(3.5));
            Console.WriteLine(Math.Floor(-1.5));
            Console.WriteLine(Math.Ceiling(-1.5));
            Console.WriteLine(Math.Truncate(-1.5));
            Console.WriteLine(2.675.ToString("F2"));
            Console.WriteLine(1234567.891.ToString("F1"));
            Console.WriteLine(0.5.ToString("F0"));
            Console.WriteLine(1.5.ToString("F0"));
            Console.WriteLine(42.ToString("F1"));
            Console.WriteLine(Math.Sqrt(2));
            Console.WriteLine(Math.Pow(2, 0.5));
            Console.WriteLine(Math.Max(1, 2.5));
            Console.WriteLine(Math.Abs(-3));
            Console.WriteLine(Math.Sign(-0.5));
            Console.WriteLine(1e300 * 1e10);
            Console.WriteLine(5e-324);
            """,
            // 列挙の途中の変更: 書き換えと Remove・Clear は止めない（止まるものは ScriptStandardLibraryTest で確かめる）
            """
            Dictionary<string, int> d = new();
            d["a"] = 1;
            d["b"] = 2;
            d["c"] = 3;
            foreach (var k in d.Keys) d[k] = d[k] * 10;
            Console.WriteLine(string.Join(",", d.Values));
            foreach (var v in d.Values) d["a"] = 7;
            Console.WriteLine(d["a"]);
            foreach (var k in d.Keys) {
                if (k == "b") d.Remove("c");
                Console.WriteLine(k);
            }
            foreach (var k in d.Keys) d.Clear();
            Console.WriteLine(d.Count);
            """,
            // List と配列
            """
            List<int> xs = [5, 3, 8, 3];
            Console.WriteLine(string.Join(",", xs.FindAll(x => x > 3)));
            Console.WriteLine(string.Join(",", xs.ConvertAll(x => x * 2)));
            Console.WriteLine(xs.IndexOf(3));
            Console.WriteLine(xs.FindIndex(x => x > 5));
            Console.WriteLine(xs.Remove(3));
            Console.WriteLine(string.Join(",", xs));
            xs.Insert(1, 9);
            xs.Reverse();
            Console.WriteLine(string.Join(",", xs));
            Console.WriteLine(string.Join(",", xs.GetRange(1, 2)));
            Console.WriteLine(xs.Exists(x => x == 9) && xs.TrueForAll(x => x > 0));
            int[] arr = [4, 2, 7];
            Console.WriteLine(Array.IndexOf(arr, 7));
            Console.WriteLine(Array.FindIndex(arr, x => x < 3));
            Console.WriteLine(string.Join(",", Array.ConvertAll(arr, x => x + 1)));
            Console.WriteLine(arr.Count());
            Console.WriteLine(arr.ToList().Count);
            """,
            // PC-6a: enum（値・文字・比べ方・辞書の鍵・既定の値・型変換）
            """
            enum State { Idle, Walking = 5, Running, Done = -2 }
            State field;
            State? maybe;
            State Next(State s) {
                switch (s) {
                    case State.Idle:
                        return State.Walking;
                    case State.Walking:
                        return State.Running;
                    default:
                        return State.Done;
                }
            }
            @@
            State s = State.Running;
            Console.WriteLine(s);
            Console.WriteLine((int)s);
            Console.WriteLine((State)5);
            Console.WriteLine((State)42);
            Console.WriteLine((State)(-2));
            Console.WriteLine($"{s}/{State.Idle}/{(State)7}");
            Console.WriteLine(s.ToString() + "!");
            Console.WriteLine(State.Idle < State.Done);
            Console.WriteLine(State.Walking <= State.Running && State.Running > State.Walking);
            Console.WriteLine(s == State.Running);
            Console.WriteLine(s != (State)6);
            Console.WriteLine((State)6 == s);
            Console.WriteLine(field);
            Console.WriteLine(maybe == null);
            maybe = State.Done;
            Console.WriteLine(maybe);
            Console.WriteLine(Next(State.Idle));
            Console.WriteLine(Next(Next(State.Idle)));
            var d = new Dictionary<State, string>();
            d[State.Done] = "d";
            d[State.Idle] = "i";
            d[(State)0] = "zero";
            Console.WriteLine(string.Join(",", d.Keys));
            Console.WriteLine(string.Join(",", d.Values));
            Console.WriteLine(d.ContainsKey(State.Running));
            List<State> l = [State.Running, State.Idle, State.Done];
            Console.WriteLine(string.Join(",", l));
            Console.WriteLine(l.Contains(State.Idle));
            Console.WriteLine(l.IndexOf(State.Done));
            Console.WriteLine(l.FindAll(x => x > State.Idle).Count);
            State[] arr2 = [State.Done, (State)9];
            Console.WriteLine(string.Join("|", arr2));
            int total = 0;
            foreach (var x in l) total += (int)x;
            Console.WriteLine(total);
            Func<State, string> name = x => x.ToString();
            Console.WriteLine(name(State.Walking));
            const State C = State.Done;
            Console.WriteLine(C);
            Console.WriteLine(Direction.North);
            Console.WriteLine((int)Direction.Right);
            Console.WriteLine((Direction)3);
            Console.WriteLine(Direction.Front == Direction.Front);
            """,
            // PC-6b: is のパターン（null・定数・関係・and/or/not・型）と null の絞り込み
            """
            enum State { Idle, Walking, Running }
            static string Size(int n) => n switch {
                < 0 => "neg",
                0 => "zero",
                > 0 and < 10 => "small",
                10 or 20 or 30 => "round",
                _ => "big"
            };
            static string Kind(double d) => d switch {
                < 0.0 => "neg",
                0 => "zero",
                >= 1.5 and <= 2.5 => "mid",
                > 0.0 => "pos",
                _ => "nan"
            };
            @@
            int x = 5;
            Console.WriteLine(x is 5);
            Console.WriteLine(x is not 5);
            Console.WriteLine(x is > 0 and < 10);
            Console.WriteLine(x is < 0 or > 4);
            Console.WriteLine(x is not (> 0 and < 3));
            Console.WriteLine(x is int);
            Console.WriteLine(x is int k && k == 5);
            string? s = null;
            Console.WriteLine(s is null);
            Console.WriteLine(s is not null);
            Console.WriteLine(s is string);
            if (s is not null) Console.WriteLine(s.Length); else Console.WriteLine("none");
            s = "abc";
            if (s is string t) Console.WriteLine(t.Length);
            Console.WriteLine(s is "abc" or "def");
            Console.WriteLine(s is not "abc");
            int? n = null;
            Console.WriteLine(n is null);
            Console.WriteLine(n is > 0);
            Console.WriteLine(n is not > 0);
            n = 3;
            Console.WriteLine(n is > 0);
            Console.WriteLine(n is int m ? m * 2 : -1);
            if (n is not int q) return;
            Console.WriteLine(q + 1);
            int[] ints = [-5, 0, 3, 9, 10, 20, 25];
            foreach (var v in ints) Console.WriteLine(Size(v));
            double zero = 0.0;
            double[] doubles = [-1.0, 0.0, -0.0, 1.0, 2.0, 2.5, 3.0, zero / zero];
            foreach (var d in doubles) Console.WriteLine(Kind(d));
            State st = State.Running;
            Console.WriteLine(st is State.Running);
            Console.WriteLine(st is > State.Idle);
            Console.WriteLine(st is State.Idle or State.Walking);
            Console.WriteLine((State)7 is > State.Running);
            bool b = true;
            Console.WriteLine(b is true);
            Console.WriteLine(b is not false);
            double dd = 2;
            Console.WriteLine(dd is 2);
            Console.WriteLine(dd is 2.0 and not 3);
            """,
            // PC-6b: switch 式（型・ガード・入れ子・腕の順・パターンの変数）
            """
            enum State { Idle, Walking, Running }
            static string Name(State s) => s switch {
                State.Idle => "idle",
                State.Walking => "walk",
                State.Running => "run",
                _ => "?"
            };
            static int Score(string? s) => s switch {
                null => -1,
                "" => 0,
                string t when t.Length > 3 => 100,
                string t => t.Length
            };
            @@
            Console.WriteLine(Name(State.Walking));
            Console.WriteLine(Name((State)9));
            Console.WriteLine(Score(null));
            Console.WriteLine(Score(""));
            Console.WriteLine(Score("ab"));
            Console.WriteLine(Score("abcdef"));
            int x = 2;
            double r = x switch { 1 => 1, 2 => 2.5, _ => 0 };
            Console.WriteLine(r);
            var u = x switch { 1 => 1, _ => 2.5 };
            Console.WriteLine(u);
            string? w = x switch { 1 => "one", _ => null };
            Console.WriteLine(w == null);
            Console.WriteLine(x switch { 2 when x > 5 => "big2", 2 => "two", _ => "other" });
            Console.WriteLine((x + 1) switch { 3 => "three", _ => "?" } + "!");
            Console.WriteLine(x switch { > 0 => x switch { 1 => "a", _ => "b" }, _ => "c" });
            Console.WriteLine(-x switch { -2 => "neg2", _ => "?" });
            int y = x switch { int _ when x > 100 => 0, _ => 7 } is 7 ? 1 : 0;
            Console.WriteLine(y);
            bool flag = false;
            Console.WriteLine(flag switch { true => "T", false => "F" });
            int? maybe = null;
            Console.WriteLine(maybe switch { null => "null", > 0 => "pos", _ => "other" });
            List<string> log = new();
            Func<int, string> f = v => v switch { 0 => "z", int k when k % 2 == 0 => $"even{k}", int k => $"odd{k}" };
            for (int i = 0; i < 4; i++) log.Add(f(i));
            Console.WriteLine(string.Join(",", log));
            """,
            // PC-6b: switch 文のパターンと when、パターンの変数の範囲（if の条件の変数は後ろでも読める）
            """
            for (int i = -2; i <= 12; i += 2) {
                switch (i) {
                    case < 0:
                        Console.WriteLine($"{i}: neg");
                        break;
                    case 0:
                    case 2:
                        Console.WriteLine($"{i}: zero-or-two");
                        break;
                    case int k when k > 8:
                        Console.WriteLine($"{i}: big {k}");
                        break;
                    case > 3 and < 7:
                        Console.WriteLine($"{i}: mid");
                        break;
                    default:
                        Console.WriteLine($"{i}: other");
                        break;
                }
            }
            string? s = "hello";
            switch (s) {
                case null:
                    Console.WriteLine("null");
                    break;
                case "x" or "y":
                    Console.WriteLine("xy");
                    break;
                case string t when t.StartsWith("h"):
                    Console.WriteLine($"h-word {t.Length}");
                    break;
                default:
                    Console.WriteLine("other");
                    break;
            }
            int? n = 4;
            if (n is not int v) {
                Console.WriteLine("no");
                return;
            }
            Console.WriteLine(v * 10);
            List<Func<int>> fs = new();
            int j = 0;
            int?[] values = [1, 2, null, 3];
            while (j < values.Length && values[j++] is int got) fs.Add(() => got);
            foreach (var g in fs) Console.WriteLine(g());
            """,
            // 自分で書く record（PC-6d）: 比較・文字・with・既定値と評価の順
            """
            enum Kind { Ore, Gem }
            record Item(string Name, int Count = 1, Kind Kind = Kind.Ore, double? Weight = null) {
                public bool IsGem() => Kind == Kind.Gem;
                public Item More(int n) {
                    Func<int> total = () => Count + n;
                    return new Item(Name, total(), Kind, Weight);
                }
                public string Describe(string prefix = "[", string suffix = "]") {
                    string Inner() => $"{Name}x{Count}";
                    return prefix + Inner() + suffix;
                }
            }
            int calls;
            int Next(string label) {
                Console.WriteLine(label);
                calls++;
                return calls;
            }
            @@
            Item a = new("iron");
            Console.WriteLine(a);
            Item b = new Item(Count: 2, Name: "ruby", Kind: Kind.Gem, Weight: 1);
            Console.WriteLine(b);
            Console.WriteLine(b.IsGem());
            Console.WriteLine(a.IsGem());
            Console.WriteLine(a.More(4).More(5));
            Console.WriteLine(a.Describe(suffix: ">"));
            Console.WriteLine(a with { Count = Next("count"), Weight = Next("weight") });
            Console.WriteLine(new Item(Weight: Next("w"), Name: $"n{Next("n")}"));
            Console.WriteLine(a == new Item("iron", 1));
            Console.WriteLine(a != b);
            Console.WriteLine(a with { } == a);
            Console.WriteLine(a.ToString().Length);
            Console.WriteLine("<" + a + ">");
            Item? none = null;
            Console.WriteLine($"{none}|{none?.Name}|{none?.Describe()}|{none == a}|{none == null}");
            """,
            // record の項目ごとの比較（NaN・-0.0・dynamic の数・配列・List・入れ子・null）
            """
            record D(double V);
            record Dy(dynamic? V);
            record A(int[] V);
            record P(D Left, D? Right);
            record E();
            record F(Func<int, int> G);
            static int Twice(int x) => x * 2;
            @@
            double nan = 0.0;
            nan = nan / nan;
            double zero = 0.0;
            Console.WriteLine(new D(nan) == new D(nan));
            Console.WriteLine(nan == nan);
            Console.WriteLine(new D(zero) == new D(-zero));
            Console.WriteLine(new D(1) == new D(1.0));
            Console.WriteLine(new Dy(1) == new Dy(1.0));
            Console.WriteLine(new Dy(1) == new Dy(1));
            Console.WriteLine(new Dy("a") == new Dy("a"));
            Console.WriteLine(new Dy(null) == new Dy(null));
            int[] xs = [1];
            Console.WriteLine(new A(xs) == new A(xs));
            Console.WriteLine(new A(xs) == new A([1]));
            Console.WriteLine(new P(new D(1), null) == new P(new D(1), null));
            Console.WriteLine(new P(new D(1), null) == new P(new D(1), new D(1)));
            Console.WriteLine(new P(new D(nan), new D(2)));
            Console.WriteLine(new E());
            Console.WriteLine(new E() == new E());
            Console.WriteLine(new F(Twice) == new F(Twice));
            Console.WriteLine(new F(Twice).G(4));
            """,
            // 自分を項目に持つ record・並びと LINQ・switch 式・補間
            """
            record Node(int V, Node? Next) {
                public int Sum() => V + (Next != null ? Next.Sum() : 0);
                public Node Push(int v) => new Node(v, new Node(V, Next));
            }
            record Point(int X, int Z) {
                public int Dist(Point o) => Math.Abs(X - o.X) + Math.Abs(Z - o.Z);
            }
            const int Far = Near * 10;
            const int Near = 3;
            int limit = Far;
            @@
            Node n = new Node(1, null).Push(2).Push(3);
            Console.WriteLine(n);
            Console.WriteLine(n.Sum());
            Console.WriteLine(n == new Node(3, new Node(2, new Node(1, null))));
            Console.WriteLine(limit);
            List<Point> ps = [new(1, 2), new(3, 4), new(1, 2), new(0, 9)];
            Point home = new(0, 0);
            Console.WriteLine(string.Join("; ", ps));
            Console.WriteLine(ps.Distinct().Count());
            Console.WriteLine(ps.IndexOf(new Point(3, 4)));
            Console.WriteLine(ps.Contains(new Point(4, 3)));
            Console.WriteLine(string.Join("; ", ps.OrderBy(p => p.Dist(home)).ThenByDescending(p => p.Z).Select(p => p with { X = p.X * 10 })));
            Console.WriteLine(ps.FirstOrDefault(p => p.X > 100) == null);
            Console.WriteLine(ps[1] with { Z = 0 } switch { Point p when p.Z == 0 => "flat", _ => "other" });
            Console.WriteLine($"{ps[0] with { X = 7 }}!");
            Dictionary<string, Point> byName = new();
            byName["a"] = ps[0];
            byName["a"] = byName["a"] with { Z = 5 };
            Console.WriteLine(byName["a"]);
            Console.WriteLine(byName.ContainsValue(new Point(1, 5)));
            int total = 0;
            foreach (var p in ps) {
                if (p is Point q && q.X > 0) total += q.Dist(home);
            }
            Console.WriteLine(total);
            Action show = () => Console.WriteLine(home);
            home = home with { X = -1 };
            show();
            """);

    /** LINQ の例（PC-6c）。関数の中で書き出し、呼ぶ順と回数も比べる。 */
    static final List<String> LINQ_CASES = List.of(
            // 遅延評価: 並びを作るだけでは呼ばない。読むたびに初めから。Where・Select の Last は List を後ろから
            """
            static bool Log(string tag, int x, bool r) { Console.WriteLine($"{tag} {x}"); return r; }
            static int Twice(int x) { Console.WriteLine($"twice {x}"); return x * 2; }
            @@
            List<int> xs = [5, 3, 8, 1, 9, 2];
            var q = xs.Where(x => Log("odd", x, x % 2 == 1)).Select(x => Twice(x));
            Console.WriteLine("built");
            foreach (var v in q) Console.WriteLine($"got {v}");
            xs.Add(7);
            Console.WriteLine(string.Join(",", q));
            Console.WriteLine(q.Count());
            Console.WriteLine(q.First());
            Console.WriteLine(q.Last());
            Console.WriteLine(q.Any());
            Console.WriteLine(q.Contains(14));
            Console.WriteLine(q.ToArray().Length);
            Console.WriteLine(xs.Where(x => Log("odd", x, x % 2 == 1)).Last(x => Log("small", x, x < 5)));
            Console.WriteLine(xs.Last(x => Log("big", x, x > 7)));
            Console.WriteLine(xs.Where(x => Log("a", x, x > 1)).Where(x => Log("b", x, x < 9)).Select(x => Twice(x)).Select(x => x + 1).ToList().Count);
            Console.WriteLine(xs.Count());
            Console.WriteLine(xs.Count(x => Log("c", x, x > 4)));
            """,
            // 配列の Select・Skip・Take・Reverse（数・最初・最後は要る要素だけ選ぶ関数を呼ぶ）
            """
            static int Twice(int x) { Console.WriteLine($"twice {x}"); return x * 2; }
            @@
            int[] a = [10, 20, 30, 40, 50];
            var s = a.Select(x => Twice(x));
            Console.WriteLine(s.Count());
            Console.WriteLine(s.First());
            Console.WriteLine(s.Last());
            Console.WriteLine(string.Join(",", s.Skip(1).Take(2)));
            Console.WriteLine(s.Skip(2).Count());
            Console.WriteLine(s.Take(2).Last());
            Console.WriteLine(a.Skip(1).Take(3).Last());
            Console.WriteLine(a.Take(-1).Count());
            Console.WriteLine(a.Skip(-1).Count());
            Console.WriteLine(a.Skip(10).Any());
            Console.WriteLine(string.Join(",", a.Skip(1).Skip(1).Take(5).Take(2)));
            var rev = a.Reverse();
            Console.WriteLine(string.Join(",", rev));
            Console.WriteLine(rev.First());
            Console.WriteLine(string.Join(",", s.Reverse().Take(2)));
            Console.WriteLine(a.Contains(30));
            Console.WriteLine(a.Select(x => x / 10).Contains(4));
            List<int> l = [1, 2, 3, 4];
            var w = l.Where(x => x > 1);
            Console.WriteLine(string.Join(",", w.Skip(1)));
            Console.WriteLine(w.Skip(1).First());
            Console.WriteLine(w.Take(1).Last());
            """,
            // 集計: int は桁あふれを調べる、double の NaN、int? は null を飛ばす、文字列は序数、bool・enum は総称
            """
            static int? Opt(Pos p) => p.X > 1 ? null : p.Y;
            @@
            int[] a = [4, -2, 7, 0];
            Console.WriteLine(a.Sum());
            Console.WriteLine(a.Min());
            Console.WriteLine(a.Max());
            Console.WriteLine(a.Average());
            double zero = 0;
            double[] d = [1.5, zero / zero, -0.0, 2];
            Console.WriteLine(d.Max());
            Console.WriteLine(d.Min());
            Console.WriteLine(d.Sum());
            Console.WriteLine(d.Average());
            double[] d2 = [zero / zero, 3, 1];
            Console.WriteLine(d2.Max());
            int?[] n = [3, null, 1];
            Console.WriteLine(n.Sum());
            Console.WriteLine(n.Min());
            Console.WriteLine(n.Max());
            Console.WriteLine(n.Average());
            int?[] none = [null];
            Console.WriteLine(none.Max() == null);
            Console.WriteLine(none.Sum());
            Console.WriteLine(none.Average() == null);
            string[] s = ["b", "B", "a"];
            Console.WriteLine(s.Min());
            Console.WriteLine(s.Max());
            Console.WriteLine(s.Max(x => x.Length));
            List<string> empty = [];
            Console.WriteLine(empty.Max() == null);
            List<Pos> ps = [new Pos(1, 2, 3), new Pos(4, 0, 1)];
            Console.WriteLine(ps.Sum(p => p.X));
            Console.WriteLine(ps.Average(p => p.Y * 0.5));
            Console.WriteLine(ps.Max(p => p.Z));
            Console.WriteLine(ps.Min(p => p.X > 1));
            Console.WriteLine(ps.Max(p => Opt(p)));
            Console.WriteLine(ps.Sum(p => p.X * 1.5));
            Direction[] ds = [Direction.North, Direction.Up];
            Console.WriteLine(ds.Max());
            Console.WriteLine(ds.Min());
            Console.WriteLine(ps.Min(p => p.X > 1 ? "x" : "y"));
            """,
            // 並べ替え: 鍵は段ごとに全部求めてから並べる（安定）。First・Last は鍵を比べるたびに求める
            """
            static int Key(string tag, int k, Pos p) { Console.WriteLine($"{tag}{p.Z}"); return k; }
            static int Key1(int x) { Console.WriteLine($"key {x}"); return x; }
            @@
            List<Pos> ps = [new Pos(2, 1, 0), new Pos(1, 5, 1), new Pos(2, 3, 2), new Pos(1, 5, 3)];
            var o = ps.OrderBy(p => Key("x", p.X, p)).ThenByDescending(p => Key("y", p.Y, p));
            Console.WriteLine("ordered");
            foreach (var p in o) Console.WriteLine(p.Z);
            Console.WriteLine(o.First().Z);
            Console.WriteLine(o.Last().Z);
            Console.WriteLine(o.Skip(1).First().Z);
            Console.WriteLine(o.Take(2).Last().Z);
            Console.WriteLine(string.Join(",", o.Skip(1).Take(2).Select(p => p.Z)));
            Console.WriteLine(o.Count());
            Console.WriteLine(o.Last(p => p.Y < 5).Z);
            Console.WriteLine(o.Skip(3).Count());
            Console.WriteLine(o.Skip(1).Take(2).ToList().Count);
            string[] w = ["b", "a", "B", "_", "10", "9", "ä"];
            Console.WriteLine(string.Join(",", w.OrderBy(x => x)));
            Console.WriteLine(string.Join(",", w.OrderByDescending(x => x.Length).ThenBy(x => x)));
            double zero = 0;
            double[] d = [1, -1, zero / zero, -0.0, 0, 2.5];
            Console.WriteLine(string.Join(",", d.OrderBy(x => x)));
            bool[] bs = [true, false, true];
            Console.WriteLine(string.Join(",", bs.OrderByDescending(x => x)));
            Direction[] ds = [Direction.West, Direction.Up, Direction.North];
            Console.WriteLine(string.Join(",", ds.OrderBy(x => x)));
            List<int> one = [7];
            Console.WriteLine(one.OrderBy(x => Key1(x)).ToList().Count);
            Console.WriteLine(new List<int>(one.OrderBy(x => Key1(x))).Count);
            List<int> many = [3, 1, 2];
            var om = many.OrderBy(x => Key1(x));
            Console.WriteLine(om.First());
            Console.WriteLine(om.Last());
            Console.WriteLine(om.Skip(1).First());
            Console.WriteLine(om.Contains(2));
            """,
            // List を変える: AddRange・new List<T>(並び)。並びは読むたびに今の中身
            """
            List<int> l = [1, 2, 3];
            l.AddRange(l.Skip(1));
            Console.WriteLine(string.Join(",", l));
            List<int> m = [1, 2, 3];
            var copy = new List<int>(m.Where(x => x > 1));
            m.Add(9);
            Console.WriteLine(string.Join(",", copy));
            var live = m.Where(x => x > 1);
            m.Add(10);
            Console.WriteLine(string.Join(",", live));
            List<int> e = [];
            e.AddRange(e.Where(x => x > 0));
            int[] none = [];
            e.AddRange(none);
            Console.WriteLine(e.Count);
            List<int> k = [1, 2];
            foreach (var x in k) k.AddRange(none);
            foreach (var x in k) k.AddRange(k.Where(v => v > 5));
            Console.WriteLine(k.Count);
            List<int> t = [4, 5];
            t.AddRange(m.Select(x => x * 10).Take(2));
            Console.WriteLine(string.Join(",", t));
            int limit = 2;
            List<int> xs = [1, 2, 3, 4];
            var q = xs.Where(x => x > limit);
            limit = 3;
            Console.WriteLine(string.Join(",", q));
            """,
            // First・Last・Single・…OrDefault・ToDictionary・Distinct・All・Any
            """
            List<string> names = ["ann", "bob", "cy"];
            Console.WriteLine(names.First(x => x.Length == 3));
            Console.WriteLine(names.FirstOrDefault(x => x.Length > 5) ?? "none");
            Console.WriteLine(names.LastOrDefault(x => x.StartsWith("b"), "zz"));
            Console.WriteLine(names.LastOrDefault(x => x.StartsWith("q"), "zz"));
            Console.WriteLine(names.SingleOrDefault(x => x == "cy"));
            Console.WriteLine(names.Single(x => x.Length == 2));
            Console.WriteLine(names.Last());
            int[] nums = [4, 6, 8];
            Console.WriteLine(nums.FirstOrDefault(x => x > 10, -1));
            Console.WriteLine(nums.LastOrDefault(-1));
            Console.WriteLine(nums.Skip(5).SingleOrDefault(-2));
            Console.WriteLine(nums.All(x => x % 2 == 0));
            Console.WriteLine(nums.Any(x => x > 7));
            Console.WriteLine(nums.Any());
            Console.WriteLine(nums.Count(x => x > 4));
            Console.WriteLine(nums.Contains(6));
            var byLen = names.ToDictionary(x => x, x => x.Length);
            Console.WriteLine(byLen["bob"]);
            Console.WriteLine(string.Join(",", byLen.Keys));
            var byFirst = names.ToDictionary(x => x.Substring(0, 1));
            Console.WriteLine(byFirst["c"]);
            Console.WriteLine(names.Distinct().Count());
            string?[] maybe = ["a", null, "a", "b", null];
            Console.WriteLine(maybe.Distinct().Count());
            Console.WriteLine(string.Join("|", maybe.Distinct()));
            Console.WriteLine(names.Select(x => x.Length).Sum());
            double zero = 0;
            double[] ds = [0.0, -0.0, zero / zero, zero / zero, 1];
            Console.WriteLine(string.Join(",", ds.Distinct()));
            List<Pos> ps = [new Pos(1, 1, 1), new Pos(1, 1, 1), new Pos(2, 1, 1)];
            Console.WriteLine(ps.Distinct().Count());
            Console.WriteLine(ps.Contains(new Pos(2, 1, 1)));
            """,
            // Dictionary の Keys・Values
            """
            Dictionary<string, int> d = new();
            d["x"] = 3;
            d["y"] = 1;
            d["z"] = 2;
            Console.WriteLine(string.Join(",", d.Keys.OrderBy(k => d[k])));
            Console.WriteLine(d.Values.Sum());
            Console.WriteLine(d.Values.Max());
            Console.WriteLine(d.Keys.Where(k => k != "y").Count());
            Console.WriteLine(d.Keys.Count());
            Console.WriteLine(d.Keys.Contains("y"));
            Console.WriteLine(d.Values.Contains(5));
            Console.WriteLine(d.Keys.First());
            Console.WriteLine(d.Values.Last());
            var top = d.Keys.Select(k => k + d[k]).ToList();
            Console.WriteLine(string.Join(",", top));
            foreach (var k in d.Keys.Where(k => d[k] > 1).ToList()) d.Remove(k);
            Console.WriteLine(d.Count);
            Console.WriteLine(string.Join(",", d.Keys.Reverse()));
            """,
            // Reverse・Distinct・入れ子の問い合わせ
            """
            static int Twice(int x) { Console.WriteLine($"twice {x}"); return x * 2; }
            @@
            List<int> xs = [1, 2, 3, 4];
            var r = xs.Select(x => Twice(x)).Reverse();
            Console.WriteLine(r.First());
            Console.WriteLine(r.Last());
            Console.WriteLine(string.Join(",", r));
            var dd = xs.Select(x => Twice(x) % 3).Distinct();
            Console.WriteLine(string.Join(",", dd));
            Console.WriteLine(dd.First());
            Console.WriteLine(dd.Count());
            var nested = xs.Where(x => xs.Any(y => y > x)).Select(x => xs.Count(y => y < x));
            Console.WriteLine(string.Join(",", nested));
            IEnumerable<int> seq = xs;
            Console.WriteLine(string.Join(",", seq.Reverse()));
            Console.WriteLine(string.Join(",", xs));
            xs.Reverse();
            Console.WriteLine(string.Join(",", xs));
            """);

    /** タプル・分解・KeyValuePair・辞書の foreach（PC-6e）。 */
    static final List<String> TUPLE_CASES = List.of(
            // 文字・比較（== は NaN を等しくしない、Equals を使うところは等しくする）・要素数の多いタプル
            """
            record W(int X, double? D);
            @@
            Console.WriteLine((1, "a", true, 1.5));
            (int, string?, W?) n = (1, null, null);
            Console.WriteLine(n);
            Console.WriteLine($"[{n}] " + (1, (2, 3)) + new W(1, null));
            Console.WriteLine((1, 2, 3, 4, 5, 6, 7, 8, 9, 10));
            Console.WriteLine((new W(1, 2), new W(3, null)));
            double z = 0.0;
            double nan = z / z;
            var a = (nan, 1);
            var b = (nan, 1);
            Console.WriteLine(a == b);
            Console.WriteLine(a != b);
            Console.WriteLine(a == a);
            List<(double, int)> l = [a, (0.0, 2), (-0.0, 2)];
            Console.WriteLine(l.Contains(b));
            Console.WriteLine(l.IndexOf((-0.0, 2)));
            Console.WriteLine(l.Distinct().Count());
            Console.WriteLine((0.0, 1) == (-0.0, 1));
            Console.WriteLine((1, 2.0) == (1.0, 2));
            Console.WriteLine((1, (2, "a")) == (1.0, (2, "a")));
            Console.WriteLine((new W(1, nan), 1) == (new W(1, nan), 1));
            Console.WriteLine((1, "a") == (1, null));
            int[] xs = [1];
            Console.WriteLine((xs, 1) == (xs, 1));
            Console.WriteLine(new W(1, 2) == new W(1, 2) && (1, 2).ToString() == "(1, 2)");
            (int, int)? q = null;
            Console.WriteLine($"{q}|{q == null}|{q?.Item1}|{q ?? (7, 8)}");
            q = (5, 6);
            Console.WriteLine($"{q}|{q == (5, 6)}|{q?.Item2}");
            """,
            // 分解: 評価の順（左の受け手と添字 → 右の要素 → 代入）、入れ替え、入れ子、破棄、record
            """
            static int L(string s, int v) { Console.WriteLine(s); return v; }
            static int[] A(string s, int[] v) { Console.WriteLine(s); return v; }
            record W(int X, (int A, string B) P);
            int f; int g = 9;
            void Swap() => (f, g) = (g, f);
            @@
            int[] xs = [0, 0, 0];
            Dictionary<string, int> d = new();
            (A("a0", xs)[L("i0", 0)], A("a1", xs)[L("i1", 1)], d["k" + L("k", 1)]) = (L("v0", 5), L("v1", 6), L("v2", 7));
            Console.WriteLine(string.Join(",", xs) + d["k1"]);
            (xs[0], xs[1]) = (xs[1], xs[0]);
            Console.WriteLine(string.Join(",", xs));
            int i = 0;
            (i, xs[i]) = (2, 100);
            Console.WriteLine(i + " " + string.Join(",", xs));
            int a = 1; int b = 2; int c = 3;
            (a, b, c) = (c, a, b);
            Console.WriteLine($"{a}{b}{c}");
            Swap();
            Console.WriteLine($"{f}{g}");
            var (x, (p, q)) = new W(1, (2, "b"));
            Console.WriteLine($"{x}{p}{q}");
            ((a, b), var e) = ((b, a), $"{a}{b}");
            Console.WriteLine($"{a}{b}{e}");
            (_, var last) = (L("discard", 1), L("last", 2));
            Console.WriteLine(last);
            (double m, double n) = (1, 2);
            Console.WriteLine(m / n);
            (int, int) ii = (3, 4);
            (double, double) dd = ii;
            Console.WriteLine(dd.Item1 / dd.Item2);
            var (r, s, t) = new Pos(7, 8, 9);
            Console.WriteLine(r + s + t);
            var same = (g: 1, h: 2);
            var copy = same;
            same = (same.h, same.g);
            Console.WriteLine($"{same} {copy}");
            int k = 3;
            var w = (k, k: 4);
            Console.WriteLine(w.k);
            """,
            // 辞書の foreach と KeyValuePair。途中の書き換え・削除、並びとしての辞書
            """
            static bool Log(string s, bool r) { Console.WriteLine(s); return r; }
            @@
            Dictionary<string, int> d = new();
            d["a"] = 1; d["b"] = 2; d["c"] = 3; d["d"] = 4;
            d.Remove("b");
            d["e"] = 5;
            foreach (var kv in d) Console.WriteLine($"{kv} {kv.Key} {kv.Value}");
            foreach (var (k, v) in d) {
                if (k == "a") { d["c"] = 30; d.Remove("d"); }
                Console.WriteLine(k + v);
            }
            IEnumerable<KeyValuePair<string, int>> q = d;
            d["z"] = 0;
            Console.WriteLine(q.Count());
            Console.WriteLine(string.Join(", ", d));
            Console.WriteLine(string.Join(", ", d.OrderBy(kv => kv.Value).Select(kv => kv.Key + kv.Value)));
            Console.WriteLine(string.Join(", ", d.Where(kv => Log("w" + kv.Key, kv.Value > 1)).Skip(1).Take(2)));
            Console.WriteLine(d.First());
            Console.WriteLine(d.Last(kv => Log("l" + kv.Key, kv.Value == 5)));
            Console.WriteLine(d.Contains(d.First()));
            var list = d.ToList();
            d["a"] = 100;
            Console.WriteLine(list[0]);
            Console.WriteLine(d.Contains(list[0]));
            Console.WriteLine(list.Contains(d.Skip(1).First()));
            list.AddRange(d);
            Console.WriteLine(list.Count + " " + list.Distinct().Count());
            Console.WriteLine(new List<KeyValuePair<string, int>>(d).Count);
            Console.WriteLine(d.Reverse().First());
            var inv = d.ToDictionary(kv => kv.Value, kv => kv.Key);
            Console.WriteLine(inv[100]);
            Console.WriteLine(d.Sum(kv => kv.Value) + " " + d.Max(kv => kv.Value) + " " + d.All(kv => kv.Value >= 0) + " " + d.Any(kv => kv.Key == "q"));
            Dictionary<string, string?> ns = new();
            ns["x"] = null;
            foreach (var kv in ns) Console.WriteLine(kv);
            foreach (var kv in d) { d.Clear(); Console.WriteLine(kv.Key); }
            Console.WriteLine(d.Count());
            """,
            // 辞書の鍵・Distinct・並べ替え
            """
            enum E { B, A }
            record R(string N, (int, int) P);
            @@
            Dictionary<(int X, int Z), string> grid = new();
            grid[(1, 2)] = "a";
            grid[(1, 2)] = "b";
            grid.Add((3, 4), "c");
            Console.WriteLine(grid.Count + grid[(1, 2)] + grid.ContainsKey((3, 5)) + grid.ContainsKey((3, 4)));
            foreach (var ((x, z), v) in grid) Console.WriteLine($"{x},{z}={v}");
            foreach (var k in grid.Keys) Console.WriteLine(k.X + k.Z);
            Dictionary<(string?, E, bool), int> mixed = new();
            mixed[(null, E.A, true)] = 1;
            mixed[(null, E.A, false)] = 2;
            mixed[("", E.A, true)] = 3;
            Console.WriteLine(mixed.Count + " " + mixed[(null, E.A, true)]);
            Dictionary<(double, int), int> dbl = new();
            dbl[(0.0, 1)] = 1;
            dbl[(-0.0, 1)] = 2;
            Console.WriteLine(dbl.Count + " " + dbl[(0.0, 1)]);
            foreach (var kv in dbl) Console.WriteLine(kv);
            double zero = 0.0;
            dbl[(zero / zero, 1)] = 5;
            Console.WriteLine(dbl[(zero / zero, 1)]);
            List<(int, string?)> l = [(2, "a"), (1, "b"), (1, null), (2, "B"), (1, "a")];
            Console.WriteLine(string.Join(" ", l.OrderBy(t => t)));
            Console.WriteLine(string.Join(" ", l.OrderByDescending(t => t)));
            Console.WriteLine(string.Join(" ", l.OrderBy(t => (t.Item2, -t.Item1))));
            Console.WriteLine(l.Max());
            Console.WriteLine(l.Min());
            Console.WriteLine(l.Min(t => (t.Item1, E.A, t.Item1 > 1)));
            List<R> rs = [new R("a", (1, 2)), new R("a", (1, 2)), new R("a", (1, 3))];
            Console.WriteLine(rs.Distinct().Count() + " " + (rs[0] == rs[1]) + " " + (rs[0] == rs[2]) + " " + rs[2]);
            Console.WriteLine(string.Join(" ", l.Select(t => (Len: t.Item2?.Length, t.Item1)).Distinct()));
            """,
            // foreach の変数は反復ごと、for の変数は全体で 1 つ、既定値、条件式、関数の戻り値
            """
            (int, bool) field; (int A, double B) named; static (int Q, int R) DivMod(int a, int b) => (a / b, a % b);
            @@
            Console.WriteLine(field);
            Console.WriteLine(named);
            List<Func<int>> fs = [];
            foreach (var (a, b) in new List<(int, int)>([(1, 2), (3, 4)])) fs.Add(() => a * 10 + b);
            foreach (var f in fs) Console.WriteLine(f());
            fs.Clear();
            for (var (i, j) = (0, 3); i < j; (i, j) = (i + 1, j - 1)) fs.Add(() => i * 10 + j);
            foreach (var f in fs) Console.WriteLine(f());
            int k = 0;
            while (k < 2) { var (c, _) = (k, 0); fs.Add(() => c); k++; }
            Console.WriteLine(fs[2]() + fs[3]());
            var (q, r) = DivMod(17, 5);
            Console.WriteLine($"{q} {r} {DivMod(9, 4).R}");
            var mix = q > 3 ? (1, 2.5) : (2, 3.5);
            (double, string?) t = q > 5 ? (1, "a") : (2, null);
            Console.WriteLine($"{mix} {t} {t.Item1 / 4}");
            var sw = q switch { 3 => ("three", 3), _ => ("other", 0) };
            Console.WriteLine(sw);
            (int n, int m) p = (1, 2);
            Func<int> late = () => p.n + p.m;
            p = (10, 20);
            Console.WriteLine(late());
            List<(string Name, int Pri)> jobs = [("x", 3), ("y", 1)];
            jobs[0] = (jobs[0].Name, 0);
            foreach (var job in jobs.OrderBy(j => j.Pri)) Console.WriteLine(job.Name);
            if (k > 0) (k, q) = (q, k);
            Console.WriteLine(k + " " + q);
            """,
            // 辞書を IEnumerable として渡す・null になりうるタプル・深い変換
            """
            static int Total(IEnumerable<KeyValuePair<string, int>> q) { int s = 0; foreach (var (k, v) in q) s += v; foreach (var kv in q) s += kv.Value; return s + q.Count(); }
            @@
            Dictionary<string, int> d = new();
            d["a"] = 1; d["b"] = 2;
            Console.WriteLine(Total(d) + " " + Total(d.ToList()) + " " + Total(d.Where(kv => kv.Value > 1)));
            IEnumerable<KeyValuePair<string, int>> q = d;
            Console.WriteLine(q.First() + " " + q.Last().Key + " " + q.Contains(q.First()) + " " + q.Any(kv => kv.Key == "b"));
            Console.WriteLine(string.Join("|", q.Reverse()) + string.Join("|", q.Distinct()) + string.Join("|", q.Skip(1)) + string.Join("|", q.Take(1)));
            Console.WriteLine(q.Single(kv => kv.Value == 2));
            List<(int, int)?> l = [(1, 2), null, (0, 9)];
            Console.WriteLine($"{l.Max()} {l.Min()} {l.Contains(null)} {l.IndexOf((0, 9))} {l.Distinct().Count()}");
            Console.WriteLine(string.Join(" ", l.OrderBy(t => t).Select(t => t?.Item2 ?? -1)));
            (int, int)? t = null;
            var u = t ?? (7, 0.5);
            Console.WriteLine(u);
            t ??= (1, 2);
            Console.WriteLine($"{t} {t == (1, 2)} {t != null}");
            ((int, int), int?) deep = ((1, 2), 3);
            ((double, double), double?) wide = deep;
            Console.WriteLine(wide.Item1.Item1 / 2 + " " + ((wide.Item2 ?? 0) / 2) + " " + (wide == deep) + " " + wide);
            ((double a, double b), double? c) = deep;
            Console.WriteLine(a / 4 + b + (c ?? 0) / 2);
            (double, int)? up = t;
            Console.WriteLine((up?.Item1 ?? 0) / 4);
            List<(double, string)> made = [];
            foreach (var (n, s) in new List<(int, string)>([(1, "x"), (3, "y")])) made.Add((n, s));
            Console.WriteLine(made.Sum(m => m.Item1 / 2) + " " + made.Max(m => m.Item1 / 2));
            double z = 0.0;
            List<(double, int)> odd = [(1, 1), (z / z, 1), (-1, 1), (z / z, 0)];
            Console.WriteLine(string.Join(" ", odd.OrderBy(o => o)) + " " + odd.Max() + " " + odd.Min());
            """);

    /** 書式・Parse・TryParse・string.Format（PC-6f）。値ごとの網羅は {@code NumbersMatchDotNetTest}。ここでは言語の中での形を比べる。 */
    private static final List<String> FORMAT_CASES = List.of("""
            double x = 1234.5678; int n = -42; int? none = null; double? some = 2.5; string? s = null; bool b = true;
            Console.WriteLine($"{x:F1}|{x:N}|{x:N0}|{x:P1}|{x:E3}|{x:e0}|{x:G}|{x:g}");
            Console.WriteLine($"{n:D5}|{n:X}|{n:x4}|{n:N1}|{n:P0}|{n:F0}|{n:E1}|{255:X4}");
            Console.WriteLine($"[{n,8}|{n,-8}|{x,12:F2}|{x,-12:N1}|{x,3:F2}|{n,0}|{b,6}|{b,-6}|{Direction.Up,4}|{"ab",-4}|{(1, 2.5),12}]");
            Console.WriteLine($"[{none:D3}|{none,4}|{none,4:D3}|{some:F2}|{s,3}|{null,2}|{null:F1}]");
            Console.WriteLine($"{{{x:F1}}}{x:F0}{{}}{(n < 0 ? "minus" : "plus"),7}{(n < 0 ? 1 : 2):D2}");
            const int W = 6;
            Console.WriteLine($"[{n,W}|{n,-W}|{n,W * 2}|{n,-(3)}]");
            double z = 0.0;
            Console.WriteLine($"{z / z:F1}|{1 / z:N2}|{-1 / z:P}");
            """, """
            foreach (var f in new List<string>(["", "F", "f3", "N1", "P", "E2", "e2", "G"])) {
                Console.WriteLine(1234.5.ToString(f) + " " + (-7).ToString(f) + " " + $"{0.000123}");
            }
            foreach (var f in new List<string>(["D", "D4", "X", "x8"])) Console.WriteLine((-300).ToString(f) + " " + 300.ToString(f));
            int? q = 5; int? r = null;
            Console.WriteLine(q?.ToString("D3") + "[" + r?.ToString("D3") + "]");
            """, """
            List<string> inputs = ["5", " -7 ", "+3", "", "x", "1.5", "2147483647", "2147483648", "-2147483649", "1,000", "1e3", "NaN", "-Infinity", ".5", "0x1F", "00012"];
            foreach (var s in inputs) {
                bool i = int.TryParse(s, out var n);
                bool d = double.TryParse(s, out double x);
                Console.WriteLine($"[{s}] {i} {n} {d} {x}");
            }
            Console.WriteLine(int.Parse(" 12 ") + 1);
            Console.WriteLine(double.Parse("3") / 2);
            Console.WriteLine(string.Join(",", inputs.Where(s => int.TryParse(s, out _)).Select(int.Parse).OrderBy(v => v)));
            Console.WriteLine(new List<string>(["1.5", "2"]).Sum(double.Parse));
            """, """
            int kept = 9;
            Console.WriteLine(int.TryParse("bad", out kept) + " " + kept);
            kept = 3;
            Console.WriteLine(int.TryParse(kept.ToString() + "1", out kept) + " " + kept);
            string? nothing = null;
            Console.WriteLine($"{int.TryParse(nothing, out var n)} {n}");
            Console.WriteLine(int.TryParse(s: "8", result: out var m) ? m : -1);
            if (!int.TryParse("12", out var a) || a < 10) return;
            Console.WriteLine(a);
            List<Func<int>> later = [];
            foreach (var s in new List<string>(["1", "2", "x"])) {
                if (int.TryParse(s, out var v)) later.Add(() => v);
                later.Add(() => v * 10);
            }
            int k = 0;
            while (int.TryParse(k < 3 ? k.ToString() : "end", out var w)) { later.Add(() => w + 100); k++; }
            Console.WriteLine(string.Join(" ", later.Select(f => f())));
            int total = 0;
            Action<string> add = s => { if (int.TryParse(s, out var p)) total += p; int.TryParse(s, out kept); };
            add("4"); Console.WriteLine($"{total} {kept}"); add("z"); Console.WriteLine($"{total} {kept}");
            Console.WriteLine("7" switch { "x" => 0, _ when int.TryParse("70", out var u) => u, _ => 1 });
            """, """
            int count = 0;
            int Next() { count++; return count; }
            Console.WriteLine(string.Format("{0} {1} {0}", Next(), Next()));
            Console.WriteLine(string.Format("[{0,6:F1}|{0,-8:N0}|{1,5}|{1,-5}|{2}|{3}]", 1234.56, "ab", true, Direction.North));
            Console.WriteLine(string.Format("{{{0}}} {1} {2}", new Pos(1, 2, 3), (1, "x"), null));
            Console.WriteLine(string.Format("{0:D3}{1:X}", 7, 255) + string.Format("none") + string.Format("{0}{1:F2}", "", 1));
            """, """
            Console.WriteLine($"{int.MaxValue} {int.MinValue} {double.MaxValue} {double.MinValue} {double.NaN} {double.PositiveInfinity} {double.NegativeInfinity}");
            const int Limit = int.MaxValue - 1;
            const double Turn = Math.PI * 2;
            Console.WriteLine(Limit + " " + Turn);
            foreach (var x in new List<int>([int.MaxValue, int.MinValue, 0])) {
                Console.WriteLine(x switch { int.MaxValue => "max", int.MinValue => "min", _ => "other" });
            }
            foreach (var d in new List<double>([double.NaN, double.PositiveInfinity, double.NegativeInfinity, double.MaxValue, 0])) {
                Console.WriteLine($"{double.IsNaN(d)} {double.IsInfinity(d)} {double.IsFinite(d)} {d is double.PositiveInfinity} {d is >= double.MaxValue}");
            }
            int top = int.MaxValue; top++; Console.WriteLine(top);
            Console.WriteLine(double.NaN == double.NaN);
            """, """
            List<string> xs = ["1", "x", "3"];
            Console.WriteLine(xs.Sum(s => int.TryParse(s, out var n) ? n : 0));
            Console.WriteLine(xs.Sum(s => double.TryParse(s, out var n) ? n / 2 : 0.25));
            Console.WriteLine(xs.Max(s => { if (int.TryParse(s, out var n)) return n; return -1; }));
            Console.WriteLine(string.Join(",", xs.Select(s => (int.TryParse(s, out var n), n)).OrderBy(t => t)));
            for (int i = int.TryParse("2", out var k) ? k : 0; i > 0; i -= int.TryParse("1", out var step) ? step : 9) Console.WriteLine($"{i} {k}");
            foreach (var c in (int.TryParse("2", out var size) ? xs.Take(size) : xs)) Console.WriteLine(c + size);
            switch (int.TryParse("5", out var v) ? v : 0) { case 5 when int.TryParse("6", out var w): Console.WriteLine(v + w); break; default: break; }
            Console.WriteLine(v * 2);
            bool on = true; double y = 1.25;
            Console.WriteLine($"{(on ? $"{y:F1}[{xs[0],3}]" : "")}{new Dictionary<string, int>().Count(kv => kv.Value > 0):D2}{(on ? (y, 1) : (2, 3)),10}");
            string Show(double a, int digits) => a.ToString("F" + digits) + a.ToString($"N{digits}");
            Console.WriteLine(Show(12345.675, 2));
            int Read(string s, int fallback) { return int.TryParse(s, out var n) ? n : fallback; }
            Console.WriteLine(Read("12", 1) + Read("", 100));
            """);

    @Test
    void formatsPrintTheSameAsDotNet() throws IOException {
        assertSameAsDotNet(FORMAT_CASES, "format");
    }

    @Test
    void programsPrintTheSameAsDotNet() throws IOException {
        assertSameAsDotNet(CASES, "run");
    }

    /** タプルと辞書の foreach（PC-6e）: 評価の順・比較・文字・鍵・並べ替えが .NET と同じ。 */
    @Test
    void tuplesPrintTheSameAsDotNet() throws IOException {
        assertSameAsDotNet(TUPLE_CASES, "tuple");
    }

    /** LINQ（PC-6c）: 結果だけでなく、渡した関数を呼ぶ順と回数（関数の中で書き出す）も .NET と同じ。 */
    @Test
    void linqPrintsTheSameAsDotNet() throws IOException {
        assertSameAsDotNet(LINQ_CASES, "linq");
    }

    /** 例を Lunex と .NET で動かし、出力を比べる（例ごとに名前空間を分けて 1 つの C# のプログラムにする）。 */
    static void assertSameAsDotNet(List<String> cases, String name) throws IOException {
        Assumptions.assumeTrue(DotNet.available(), "dotnet (.NET 10 SDK) がない");
        // Lunex
        List<List<String>> lunex = new ArrayList<>();
        for (String body : cases) {
            ScriptRunner r = ScriptRunner.start(CSharpAgreementTest.program(body));
            r.ticks(2);
            assertEquals(List.of(), r.reported.stream().map(e -> e.describe(r.program.source())).toList(), body);
            lunex.add(r.logs);
        }
        // .NET
        StringBuilder cs = new StringBuilder("#nullable enable\n");
        cs.append("""
                public abstract class MachineScript { public abstract void Main(); }
                public sealed record Pos(int X, int Y, int Z);
                public sealed record HttpResponse(bool Ok, int Status, string Body, string Error);
                public enum Direction { Up, Down, North, South, East, West, Front, Back, Left, Right }
                public static class Runner {
                    public static void Main() {
                        Console.OutputEncoding = System.Text.Encoding.UTF8;
                """);
        for (int i = 0; i < cases.size(); i++) cs.append("        Console.WriteLine(\"=== ").append(i).append("\");\n        new Case").append(i).append(".Program().Main();\n");
        cs.append("        Console.WriteLine(\"=== end\");\n    }\n}\n");
        for (int i = 0; i < cases.size(); i++) {
            cs.append("namespace Case").append(i).append(" {\n").append(CSharpAgreementTest.program(cases.get(i))).append("}\n");
        }
        Map<String, String> files = new LinkedHashMap<>();
        files.put("GlobalUsings.cs", "global using System;\nglobal using System.Collections.Generic;\nglobal using System.Linq;\n");
        files.put("Program.cs", cs.toString());
        var dir = DotNet.workDir(name);
        DotNet.Result built = DotNet.build(dir, "Exe", files);
        assertTrue(built.ok(), () -> "C# のコンパイラの誤り:\n" + String.join("\n", built.errors()));
        DotNet.Result ran = DotNet.run(dir);
        assertTrue(ran.ok(), ran.output());
        List<List<String>> dotnet = new ArrayList<>();
        List<String> current = null;
        for (String line : ran.output().replace("\r\n", "\n").split("\n", -1)) {
            if (line.startsWith("=== ")) {
                if (line.equals("=== end")) break;
                current = new ArrayList<>();
                dotnet.add(current);
            } else if (current != null) {
                current.add(line);
            }
        }
        assertEquals(cases.size(), dotnet.size(), ran.output());
        for (int i = 0; i < cases.size(); i++) {
            assertEquals(dotnet.get(i), lunex.get(i), "例 " + i + " の出力が .NET と違う:\n" + cases.get(i));
        }
    }

    /** ToUpper・ToLower は .NET と同じ（すべての文字で、1 文字ずつの対応。InvariantGlobalization）。 */
    @Test
    void casingMatchesDotNetForEveryCharacter() throws IOException {
        Assumptions.assumeTrue(DotNet.available(), "dotnet (.NET 10 SDK) がない");
        String cs = """
                using System.Text;
                public static class Runner {
                    public static void Main() {
                        var sb = new StringBuilder();
                        for (int cp = 0; cp <= 0x10FFFF; cp++) {
                            if (cp >= 0xD800 && cp <= 0xDFFF) continue;
                            string s = char.ConvertFromUtf32(cp);
                            string u = s.ToUpper();
                            string l = s.ToLower();
                            if (u != s) sb.Append("U ").Append(cp.ToString("X")).Append(' ').Append(Hex(u)).Append('\\n');
                            if (l != s) sb.Append("L ").Append(cp.ToString("X")).Append(' ').Append(Hex(l)).Append('\\n');
                        }
                        System.Console.Out.Write(sb.ToString());
                    }
                    static string Hex(string s) {
                        var parts = new System.Collections.Generic.List<string>();
                        for (int i = 0; i < s.Length; i += char.IsSurrogatePair(s, i) ? 2 : 1) parts.Add(char.ConvertToUtf32(s, i).ToString("X"));
                        return string.Join("+", parts);
                    }
                }
                """;
        var dir = DotNet.workDir("casing");
        DotNet.Result built = DotNet.build(dir, "Exe", Map.of("Program.cs", cs));
        assertTrue(built.ok(), () -> String.join("\n", built.errors()));
        DotNet.Result ran = DotNet.run(dir);
        assertTrue(ran.ok(), ran.output());
        List<String> expected = new ArrayList<>();
        for (String line : ran.output().replace("\r\n", "\n").split("\n")) if (!line.isBlank()) expected.add(line);
        List<String> actual = new ArrayList<>();
        for (int cp = 0; cp <= 0x10FFFF; cp++) {
            if (cp >= 0xD800 && cp <= 0xDFFF) continue;
            String s = new String(Character.toChars(cp));
            String u = Casing.upper(s);
            String l = Casing.lower(s);
            if (!u.equals(s)) actual.add("U " + Integer.toHexString(cp).toUpperCase() + " " + hex(u));
            if (!l.equals(s)) actual.add("L " + Integer.toHexString(cp).toUpperCase() + " " + hex(l));
        }
        List<String> onlyDotNet = new ArrayList<>(expected);
        onlyDotNet.removeAll(actual);
        List<String> onlyLunex = new ArrayList<>(actual);
        onlyLunex.removeAll(expected);
        java.nio.file.Files.writeString(dir.resolve("diff.txt"), "only .NET:\n" + String.join("\n", onlyDotNet) + "\nonly Lunex:\n" + String.join("\n", onlyLunex) + "\n");
        assertEquals(List.of(), onlyDotNet.stream().limit(40).toList(), ".NET だけが変える文字（全 " + onlyDotNet.size() + "。" + dir.resolve("diff.txt") + "）");
        assertEquals(List.of(), onlyLunex.stream().limit(40).toList(), "Lunex だけが変える文字（全 " + onlyLunex.size() + "）");
    }

    private static String hex(String s) {
        List<String> parts = new ArrayList<>();
        s.codePoints().forEach(cp -> parts.add(Integer.toHexString(cp).toUpperCase()));
        return String.join("+", parts);
    }
}
