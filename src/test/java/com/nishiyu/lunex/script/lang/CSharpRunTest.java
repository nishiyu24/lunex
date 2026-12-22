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
            foreach (var (_, v) in grid) Console.WriteLine(v);
            foreach (var ((x, _), _) in grid) Console.WriteLine(x);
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

    /**
     * 例外（PC-6g）: 実行時の誤りの型・作った例外の {@code Message}・finally の順・{@code when} の 2 段階・LINQ とラムダを通る例外・
     * {@code await} をまたぐ try。実行時の誤りの {@code Message} は Lunex の文言なので比べない。
     */
    static final List<String> EXCEPTION_CASES = List.of(
            """
            string Kind(Exception e) => e switch {
                DivideByZeroException => "DivideByZero", OverflowException => "Overflow", ArithmeticException => "Arithmetic",
                ArgumentNullException => "ArgumentNull", ArgumentOutOfRangeException => "ArgumentOutOfRange", ArgumentException => "Argument",
                KeyNotFoundException => "KeyNotFound", IndexOutOfRangeException => "IndexOutOfRange", FormatException => "Format",
                NullReferenceException => "NullReference", InvalidOperationException => "InvalidOperation", NotSupportedException => "NotSupported",
                InvalidCastException => "InvalidCast", TimeoutException => "Timeout", TaskCanceledException => "TaskCanceled",
                OperationCanceledException => "OperationCanceled", NotImplementedException => "NotImplemented", SystemException => "System", _ => "Exception" };
            void Try(string name, Action a) {
                try { a(); Console.WriteLine($"{name}: ok"); }
                catch (Exception e) { Console.WriteLine($"{name}: {Kind(e)}"); }
            }
            @@
            int zero = 0; int min = int.MinValue; int minus = -1;
            List<int> l = [1, 2]; int[] a = [1, 2]; Dictionary<string, int> d = new(); d["a"] = 1;
            List<int> empty = [];
            Try("div", () => Console.WriteLine(1 / zero));
            Try("mod", () => Console.WriteLine(1 % zero));
            Try("minDiv", () => Console.WriteLine(min / minus));
            Try("minMod", () => Console.WriteLine(min % minus));
            Try("compound", () => { int x = 1; x /= zero; });
            Try("doubleDiv", () => Console.WriteLine(1.0 / zero));
            Try("array", () => Console.WriteLine(a[2]));
            Try("arrayNeg", () => Console.WriteLine(a[minus]));
            Try("arraySet", () => a[5] = 1);
            Try("arrayAdd", () => a[5] += 1);
            Try("list", () => Console.WriteLine(l[2]));
            Try("listNeg", () => Console.WriteLine(l[minus]));
            Try("listSet", () => l[5] = 1);
            Try("listAdd", () => l[5] += 1);
            Try("listInc", () => l[5]++);
            Try("key", () => Console.WriteLine(d["x"]));
            Try("keyAdd", () => d["x"] += 1);
            Try("dup", () => d.Add("a", 1));
            Try("removeAt", () => l.RemoveAt(9));
            Try("insert", () => l.Insert(9, 1));
            Try("getRange", () => l.GetRange(1, 5));
            Try("getRangeNeg", () => l.GetRange(-1, 1));
            Try("substring", () => Console.WriteLine("abc".Substring(4)));
            Try("substring2", () => Console.WriteLine("abc".Substring(1, 9)));
            Try("replace", () => Console.WriteLine("abc".Replace("", "x")));
            Try("pad", () => Console.WriteLine("abc".PadLeft(minus)));
            Try("parse", () => int.Parse("x"));
            Try("parseBig", () => int.Parse("99999999999"));
            Try("parseDouble", () => double.Parse("x"));
            Try("format", () => Console.WriteLine(string.Format("{0} {1}", 1)));
            Try("format2", () => Console.WriteLine(string.Format("{0", 1)));
            Try("spec", () => { string q = "Q"; Console.WriteLine(1.5.ToString(q)); });
            Try("abs", () => Console.WriteLine(Math.Abs(min)));
            Try("sign", () => Console.WriteLine(Math.Sign(double.NaN)));
            Try("clamp", () => Console.WriteLine(Math.Clamp(1, 3, 2)));
            Try("clampD", () => Console.WriteLine(Math.Clamp(1.0, 3.0, 2.0)));
            Try("next", () => Random.Shared.Next(minus));
            Try("next2", () => Random.Shared.Next(2, 1));
            Try("first", () => Console.WriteLine(empty.First()));
            Try("firstMatch", () => Console.WriteLine(l.First(x => x > 5)));
            Try("single", () => Console.WriteLine(l.Single()));
            Try("singleMatch", () => Console.WriteLine(l.Single(x => x > 0)));
            Try("max", () => Console.WriteLine(empty.Max()));
            Try("average", () => Console.WriteLine(empty.Average()));
            Try("sum", () => { List<int> big = [int.MaxValue, 1]; Console.WriteLine(big.Sum()); });
            Try("toDictionary", () => { List<int> same = [1, 1]; same.ToDictionary(x => x); });
            Try("modified", () => { foreach (var x in l) l.Add(x); });
            Try("forEach", () => l.ForEach(x => l.Add(x)));
            Try("modifiedLinq", () => { foreach (var x in l.Where(x => x > 0)) l.Add(x); });
            Try("own", () => throw new InvalidCastException("a"));
            Try("timeout", () => throw new TimeoutException());
            Try("cancel", () => throw new OperationCanceledException());
            Try("base", () => throw new SystemException());
            """, """
            void Show(Exception e) => Console.WriteLine($"[{e.Message}] inner=[{e.InnerException?.Message}]");
            @@
            Show(new Exception()); Show(new Exception("a")); Show(new Exception("")); Show(new Exception(null)); Show(new Exception("a", new FormatException("b")));
            Show(new SystemException()); Show(new SystemException(null)); Show(new ArithmeticException()); Show(new DivideByZeroException());
            Show(new OverflowException()); Show(new FormatException()); Show(new IndexOutOfRangeException()); Show(new InvalidCastException());
            Show(new InvalidOperationException()); Show(new InvalidOperationException(null)); Show(new KeyNotFoundException()); Show(new NullReferenceException());
            Show(new NotImplementedException()); Show(new NotSupportedException()); Show(new TimeoutException()); Show(new OperationCanceledException());
            Show(new TaskCanceledException()); Show(new TaskCanceledException("t", new Exception("u")));
            Show(new ArgumentException()); Show(new ArgumentException("a")); Show(new ArgumentException("a", "p")); Show(new ArgumentException("a", ""));
            Show(new ArgumentException(null, "p")); Show(new ArgumentException("a", "p", new Exception("i"))); Show(new ArgumentException("a", new Exception("i")));
            Show(new ArgumentNullException()); Show(new ArgumentNullException("p")); Show(new ArgumentNullException("p", "a")); Show(new ArgumentNullException("a", new Exception("i")));
            Show(new ArgumentNullException(message: "m", paramName: "q")); Show(new ArgumentNullException(null, "a"));
            Show(new ArgumentOutOfRangeException()); Show(new ArgumentOutOfRangeException("p")); Show(new ArgumentOutOfRangeException("p", "a"));
            Exception e = new("x"); Show(e);
            var f = new InvalidOperationException("same"); Exception g = f; Console.WriteLine(f == g); Console.WriteLine(new Exception("a") == new Exception("a"));
            try { throw f; } catch (Exception c) { Console.WriteLine(c == f); }
            try { try { throw f; } catch (Exception c) { throw new Exception("outer", c); } } catch (Exception c) { Show(c); Console.WriteLine(c.InnerException == f); }
            """, """
            int Log(string s, int v) { Console.WriteLine(s); return v; }
            int Ret() { try { return Log("value", 1); } finally { Console.WriteLine("finally"); } }
            int Var() { int x = 1; try { return x; } finally { x = 2; Console.WriteLine($"x={x}"); } }
            int Nest() { try { try { return Log("a", 1); } finally { Console.WriteLine("inner"); } } finally { Console.WriteLine("outer"); } }
            int Catch() { try { throw new Exception("a"); } catch (Exception e) { Console.WriteLine(e.Message); return Log("catch", 2); } finally { Console.WriteLine("f"); } }
            int Replace() { try { try { throw new Exception("first"); } finally { throw new FormatException("second"); } } catch (Exception e) { Console.WriteLine(e.Message); return 3; } }
            int Loop() {
                int n = 0;
                for (int i = 0; i < 5; i++) {
                    try { if (i == 1) continue; if (i == 3) break; n += i; } finally { Console.WriteLine($"i={i} n={n}"); n += 10; }
                }
                return n;
            }
            int Deep() {
                foreach (var a in new List<int>([1, 2, 3])) {
                    try {
                        foreach (var b in new List<int>([1, 2, 3])) {
                            try { if (b == 2) break; if (a == 3) return a * 10 + b; Console.WriteLine($"{a}{b}"); } finally { Console.WriteLine($"f{a}{b}"); }
                        }
                        if (a == 2) continue;
                        Console.WriteLine($"end {a}");
                    } finally { Console.WriteLine($"o{a}"); }
                }
                return -1;
            }
            void NoReturn() { try { return; } finally { Console.WriteLine("void"); } }
            int SwitchIn(int v) { switch (v) { case 1: try { break; } finally { Console.WriteLine("s1"); } case 2: try { return 2; } finally { Console.WriteLine("s2"); } default: try { } finally { Console.WriteLine("s0"); } break; } return 0; }
            int Swallow() { while (true) { try { try { throw new Exception("x"); } finally { try { throw new Exception("y"); } catch (Exception e) { Console.WriteLine("in " + e.Message); } } } catch (Exception e) { Console.WriteLine("out " + e.Message); return 4; } } }
            @@
            Console.WriteLine(Ret()); Console.WriteLine(Var()); Console.WriteLine(Nest()); Console.WriteLine(Catch()); Console.WriteLine(Replace());
            Console.WriteLine(Loop()); Console.WriteLine(Deep()); NoReturn(); Console.WriteLine(SwitchIn(1) + SwitchIn(2) + SwitchIn(3)); Console.WriteLine(Swallow());
            List<Func<int>> fs = [];
            for (int i = 0; i < 3; i++) { int k = i; try { fs.Add(() => k); } finally { k += 10; } }
            Console.WriteLine(string.Join(",", fs.Select(f => f())));
            """, """
            bool Log(string s, bool r) { Console.WriteLine(s); return r; }
            bool Bad() { Console.WriteLine("bad"); throw new Exception("in filter"); }
            void Inner(string m) { try { throw new InvalidOperationException(m); } finally { Console.WriteLine("inner finally"); } }
            void Run(string m) {
                try { try { Inner(m); } catch (FormatException) { Console.WriteLine("no"); } finally { Console.WriteLine("mid finally"); } }
                catch (InvalidOperationException e) when (Log("f1", e.Message == "one")) { Console.WriteLine("one"); }
                catch (Exception e) when (e.Message == "bad" && Bad()) { Console.WriteLine("never"); }
                catch (Exception e) when (e is InvalidOperationException i && i.Message.StartsWith("t")) { Console.WriteLine("i=" + i.Message); }
                catch when (Log("f4", true)) { Console.WriteLine("general"); }
                finally { Console.WriteLine("end"); }
            }
            void Rethrow(int kind) {
                try {
                    try { throw new Exception("orig"); }
                    catch (Exception e) {
                        Console.WriteLine("caught " + e.Message);
                        if (kind == 0) throw;
                        if (kind == 1) throw e;
                        e = new Exception("changed");
                        throw;
                    }
                    finally { Console.WriteLine("rf"); }
                } catch (Exception e) { Console.WriteLine("again " + e.Message); }
            }
            @@
            Run("one"); Run("two"); Run("three"); Run("bad"); Run("zzz");
            Rethrow(0); Rethrow(1); Rethrow(2);
            try { try { throw new Exception("a"); } catch (Exception e) { try { throw new Exception("b"); } catch { Console.WriteLine(e.Message); } throw; } } catch (Exception e) { Console.WriteLine(e.Message); }
            int n = 0;
            while (n < 3) { try { n++; if (n == 2) throw new Exception($"n{n}"); Console.WriteLine(n); } catch (Exception e) when (e.Message == $"n{n}") { Console.WriteLine("c" + e.Message); } }
            int depth = 0;
            void Rec(int k) { depth++; try { if (k == 0) throw new Exception("deep"); Rec(k - 1); } finally { depth--; } }
            try { Rec(20); } catch (Exception e) when (Log($"depth {depth}", true)) { Console.WriteLine($"{e.Message} {depth}"); }
            """, """
            record W(string Name, int Age) { public string Check() => Age >= 0 ? Name : throw new ArgumentOutOfRangeException("Age", "negative"); }
            int Pick(int v) => v switch { 1 => 10, 2 => throw new InvalidOperationException("two"), _ => throw new ArgumentException("bad", "v") };
            string Need(string? s) => s ?? throw new ArgumentNullException("s");
            int Half(int v) => v % 2 == 0 ? v / 2 : throw new FormatException($"odd {v}");
            @@
            List<int> xs = [4, 2, 3, 8];
            try { Console.WriteLine(string.Join(",", xs.Select(Half))); } catch (FormatException e) { Console.WriteLine(e.Message); }
            try { foreach (var x in xs.Where(x => Half(x) > 0)) Console.WriteLine(x); } catch (Exception e) { Console.WriteLine(e.Message); } finally { Console.WriteLine("done"); }
            try { xs.ForEach(x => Console.WriteLine(Half(x))); } catch (Exception e) { Console.WriteLine(e.Message); }
            Console.WriteLine(string.Join(",", xs.Select(x => { try { return Half(x); } catch (FormatException) { return -1; } finally { Console.WriteLine($"f{x}"); } })));
            Console.WriteLine(xs.OrderBy(x => { try { return Half(x); } catch { return 99; } }).Last());
            try { Console.WriteLine(xs.FindIndex(x => Half(x) == 9)); } catch (Exception e) { Console.WriteLine(e.Message); }
            foreach (var v in new List<int>([1, 2, 3])) { try { Console.WriteLine(1 + Pick(v)); } catch (ArgumentException e) { Console.WriteLine(e.Message); } catch (Exception e) { Console.WriteLine(e.Message); } }
            foreach (var s in new List<string?>(["a", null])) { try { Console.WriteLine(Need(s).Length); } catch (ArgumentNullException e) { Console.WriteLine(e.Message); } }
            foreach (var w in new List<W>([new W("a", 1), new W("b", -1)])) { try { Console.WriteLine(w.Check()); } catch (ArgumentException e) { Console.WriteLine(e.Message); } }
            Action act = () => throw new Exception("act"); try { act(); } catch (Exception e) { Console.WriteLine(e.Message); }
            Func<int, int> g = x => x > 0 ? x : throw new Exception("neg"); try { Console.WriteLine(g(1) + g(-1)); } catch (Exception e) { Console.WriteLine(e.Message); }
            List<Exception> errors = [];
            foreach (var t in new List<string>(["1", "x", "99999999999"])) { try { Console.WriteLine(int.Parse(t)); } catch (FormatException e) { errors.Add(e); } catch (OverflowException e) { errors.Add(e); } }
            Console.WriteLine(errors.Count); Console.WriteLine(errors[0] is FormatException); Console.WriteLine(errors.Count(e => e is ArithmeticException));
            Console.WriteLine(errors.Contains(errors[1])); Console.WriteLine(errors.IndexOf(errors[1]));
            int i = 0; int[] cells = [1, 2];
            try { cells[i++] = Half(3); } catch { Console.WriteLine($"{i} {cells[0]}"); }
            string text = "a"; try { text += Need(null); } catch { } Console.WriteLine(text);
            """, """
            bool Say(string s) { Console.WriteLine(s); return true; }
            async Task Step(string s, int n) { try { Console.WriteLine($"start {s}"); await Wait(n); Console.WriteLine($"end {s}"); } finally { await Wait(1); Console.WriteLine($"finally {s}"); } }
            async Task<int> Fail(int n) { await Wait(n); throw new InvalidOperationException($"fail {n}"); }
            async Task<int> Early() { throw new FormatException("early"); }
            async Task<int> Ret() { try { await Wait(1); return 5; } finally { await Wait(2); Console.WriteLine("ret finally"); } }
            async Task Run() {
                await Step("a", 2);
                try { Console.WriteLine(await Fail(2)); } catch (InvalidOperationException e) { Console.WriteLine(e.Message); await Wait(1); Console.WriteLine("after"); } finally { await Wait(1); Console.WriteLine("f"); }
                var t = Early();
                Console.WriteLine("made");
                try { await t; } catch (FormatException e) { Console.WriteLine(e.Message); }
                try { await t; } catch (Exception e) when (e.Message == "early") { Console.WriteLine("twice"); }
                Console.WriteLine(await Ret());
                for (int i = 0; i < 3; i++) { try { await Wait(1); if (i == 1) continue; if (i == 2) break; Console.WriteLine($"i{i}"); } finally { await Wait(1); Console.WriteLine($"fin{i}"); } }
                try { try { await Fail(1); } catch { await Wait(1); throw; } finally { await Wait(1); Console.WriteLine("x"); } } catch (Exception e) { Console.WriteLine("outer " + e.Message); }
                try { try { await Wait(1); throw new Exception("one"); } finally { await Wait(1); throw new Exception("two"); } } catch (Exception e) { Console.WriteLine(e.Message); }
                try { try { throw new Exception("order"); } finally { Console.WriteLine("before when"); await Wait(1); } } catch (Exception e) when (Say("when 1")) { Console.WriteLine(e.Message); }
                try { try { throw new Exception("order"); } finally { Console.WriteLine("after when"); } } catch (Exception e) when (Say("when 2")) { Console.WriteLine(e.Message); }
                Func<Task> f = async () => { await Wait(1); throw new Exception("lambda"); };
                try { await f(); } catch (Exception e) { Console.WriteLine(e.Message); }
                Console.WriteLine("last");
            }
            @@
            Run();
            """);

    /** クラスのメンバー（PC-6i）: 初期化の順・this・プロパティ・static のフィールド・初期値での呼び出し。 */
    static final List<String> MEMBER_CASES = List.of(
            // 初期化の順: static（書いた順）→ インスタンス（書いた順）→ Main。後ろの static は既定値で読める
            """
            static int Log(string s) { Console.WriteLine(s); return s.Length; }
            int a = Log("a");
            static int early = late + 1;
            static string? text = word;
            static string word = "abc";
            static int late = 5;
            static bool flag = kind == Kind.B;
            static Kind kind = Kind.B;
            static (int, bool) pair = other;
            static (int, bool) other = (3, true);
            static List<int>? list = items;
            static List<int> items = [1, 2];
            enum Kind { A, B }
            int b { get; } = Log("bb");
            int c = Log("ccc") + late;
            int d;
            @@
            Console.WriteLine($"{a} {b} {c} {d} {early} {late} {flag} {kind} {pair} {other}");
            Console.WriteLine(text ?? "null");
            Console.WriteLine(list == null);
            Console.WriteLine(items.Count);
            """,
            // 既定値で読んだ、null にならない型の static（C# も null）
            """
            static string? a = b;
            static int late = Len();
            static int Len() => b == null ? -1 : b.Length;
            static (string, int) pair = other;
            static (string, int) other = ("o", 1);
            static string b = "x";
            @@
            Console.WriteLine(a == null);
            Console.WriteLine($"[{a}]");
            Console.WriteLine("[" + a + "]");
            Console.WriteLine(b + late + pair + other);
            """,
            // 式のプロパティは読むたびに計算し、書いた順に評価する
            """
            int calls;
            int Next => ++calls;
            int Sum => Next + Next * 10;
            int Id(string s, int v) { Console.WriteLine(s); return v; }
            int L => Id("L", 1);
            int R => Id("R", 2);
            string? Name => calls > 3 ? "n" + calls : null;
            Func<int, int> Add => x => x + calls;
            @@
            Console.WriteLine(Next);
            Console.WriteLine(Sum);
            Console.WriteLine(calls);
            Console.WriteLine(L - R * L);
            Console.WriteLine(Name ?? "none");
            calls = 10;
            Console.WriteLine(Name?.Length ?? -1);
            var add = Add;
            calls = 20;
            Console.WriteLine(add(1) + Add(1));
            if (Next > 20 && Next > 22) Console.WriteLine("no");
            Console.WriteLine(calls);
            int[] xs = [1, 2, 3];
            Console.WriteLine(xs.Select(x => x + Next).Sum());
            Console.WriteLine($"{Next} {Next:D4}");
            """,
            // 自動プロパティの代入・複合代入・分解・ラムダ
            """
            int Count { get; set; } = 2;
            string? Name { get; set; }
            public double Ratio { get; private set; }
            List<int> Items { get; } = [3, 1, 2];
            (int X, int Y) At { get; set; } = (1, 2);
            Action<int>? Hook { get; set; }
            char C { get; set; }
            @@
            Console.WriteLine(Count++ + ++Count);
            Count *= 3; Count -= 1; Count <<= 2;
            Console.WriteLine(Count);
            Console.WriteLine(Name ??= "abc");
            Name = Name + "d";
            Console.WriteLine(Name.Length);
            Ratio = Count; Ratio /= 8;
            Console.WriteLine(Ratio);
            Items.Add(Count);
            Console.WriteLine(string.Join(",", Items.OrderBy(x => x)));
            At = (At.Y, At.X);
            Console.WriteLine(At);
            (Count, C) = (7, 'x');
            C++;
            Console.WriteLine(C);
            Hook = n => Count += n;
            Hook(3);
            Console.WriteLine(this.Count + nameof(Count));
            Func<int> read = () => Count;
            Count = 100;
            Console.WriteLine(read());
            """,
            // this. は同じ名前のローカル・引数を越えてメンバーを指す
            """
            int n = 1;
            int m { get; set; } = 10;
            void Set(int n) { this.n = n + this.n; m = this.n; }
            int Get(int m) => this.m * m;
            record W(int X) {
                public int Mix(int X) => this.X * 10 + X;
                public W Next() => this with { X = X + 1 };
                public W Self() => this;
                public bool Is(W o) => this == o;
                public string Text() => $"{this}/{this.X}/{this.ToString().Length}";
                public Func<int> Later() => () => this.X + X;
                public (W, W) Two() => (this, this.Next());
            }
            @@
            int n = 5;
            Set(n);
            this.Set(this.n);
            Console.WriteLine(n + " " + this.n + " " + m + " " + this.Get(2));
            Func<int> f = () => { int n = 3; return this.n - n; };
            this.n = 50;
            Console.WriteLine(f());
            var w = new W(4);
            Console.WriteLine(w.Mix(2));
            Console.WriteLine(w.Next().Self());
            Console.WriteLine(w.Is(new W(4)));
            Console.WriteLine(w.Text());
            Console.WriteLine(w.Later()());
            Console.WriteLine(w.Two());
            (this.n, this.m) = (this.m, this.n);
            Console.WriteLine(this.n + "," + this.m);
            """,
            // static のフィールド・プロパティは、メソッド・record・ラムダから同じ値
            """
            static int total;
            static readonly int[] Table = Build(5);
            static readonly Dictionary<string, int> Index = Names();
            static int[] Build(int n) { var l = new List<int>(); for (int i = 0; i < n; i++) l.Add(i * i); return l.ToArray(); }
            static Dictionary<string, int> Names() { Dictionary<string, int> d = new(); foreach (var t in Table) d["k" + t] = t; return d; }
            static int Peak { get; set; } = Table.Max();
            static int Twice => total * 2;
            static void Add(int n) { total += n; if (total > Peak) Peak = total; }
            record W(int X) { public void Put() { Add(X); total++; } public int Rest() => Peak - total; }
            int own = total + Table[2];
            @@
            Add(3);
            new W(20).Put();
            Console.WriteLine(total + " " + Peak + " " + Twice + " " + new W(0).Rest() + " " + own);
            Action a = () => total = 1;
            a();
            Console.WriteLine(Twice);
            Console.WriteLine(string.Join(",", Index.Keys));
            Console.WriteLine(Table.Length + Index["k16"]);
            """,
            // 初期値での標準の関数・record・LINQ・条件・switch 式
            """
            int a = int.Parse("12") + Math.Max(3, 4);
            string s = string.Join("|", new List<int>([3, 1, 2]).OrderBy(x => x).Select(x => $"<{x}>"));
            bool ok = int.TryParse("5", out var n) && n > 4;
            record P(int X, int Y) { public int Sum() => X + Y; }
            P p = new P(1, 2) with { Y = 5 };
            int sum = new P(3, 4).Sum();
            static string Size(int n) => n switch { < 3 => "small", _ => "big" };
            string size = Size(2) + Size(9);
            Func<int, string> f = Size;
            int? none = true ? null : 1;
            @@
            Console.WriteLine($"{a} {s} {ok} {p} {sum} {size} {f(1)} {none == null}");
            """,
            // 例外を投げるプロパティと、初期値の中の例外
            """
            int Bad => throw new InvalidOperationException("bad");
            int Div(int x) => 10 / x;
            int Zero { get; set; }
            int Quot => Div(Zero);
            static int Safe(string s) { try { return int.Parse(s); } catch (FormatException) { return -1; } finally { Console.WriteLine("f"); } }
            int a = Safe("x");
            @@
            try { Console.WriteLine(Bad); } catch (InvalidOperationException e) { Console.WriteLine(e.Message); }
            try { Zero = Quot; } catch (DivideByZeroException) { Console.WriteLine("zero"); }
            Zero = 3;
            Console.WriteLine(Quot + a);
            """);

    /** char・添字と範囲・default・nameof・{@code !}・集まり・StringBuilder・Console.Write（PC-6h）。 */
    static final List<String> SMALL_CASES = List.of(
            // char: 変換・計算・連結・比較・書式・鍵
            """
            record W(char C, char? D = null);
            int F(int n) => n * 2;
            double G(double d) => d / 2;
            string H(char a, int b = 'z') => $"{a}{b}";
            @@
            char c = 'a';
            Console.WriteLine(c);
            Console.WriteLine(c + 1);
            Console.WriteLine('a' + 'b');
            Console.WriteLine("" + 'a' + 'b' + 1);
            Console.WriteLine('a' + 'b' + "" + 'c');
            Console.WriteLine('a' + 1.5);
            Console.WriteLine(1 + 'a' + "x" + 1 + 'a');
            c++;
            Console.WriteLine(c);
            Console.WriteLine(c++);
            Console.WriteLine(++c);
            Console.WriteLine(c--);
            char z = '\\uffff';
            z++;
            Console.WriteLine((int)z);
            z--;
            Console.WriteLine((int)z);
            c = 'z';
            c += (char)1; Console.WriteLine(c);
            c -= 'A'; Console.WriteLine((int)c);
            c *= 'z'; Console.WriteLine((int)c);
            c <<= 5; Console.WriteLine((int)c);
            c ^= 'q'; Console.WriteLine((int)c);
            c |= 'q'; Console.WriteLine((int)c);
            c %= 'q'; Console.WriteLine((int)c);
            int big = 70000;
            int neg = -1;
            Console.WriteLine((int)(char)big);
            Console.WriteLine((int)(char)neg);
            Console.WriteLine(-'a');
            Console.WriteLine(~'a');
            Console.WriteLine('a' << 2);
            Console.WriteLine('a' / 2.0);
            Console.WriteLine('a' == 97);
            Console.WriteLine('a' == 97.5);
            Console.WriteLine('a' < 'b' && 'b' > 97 && 1.5 < 'a');
            int n = 'a'; n += 'b'; Console.WriteLine(n);
            double d = 'a'; d *= 'b'; Console.WriteLine(d);
            string s = "s"; s += 'b'; s += c; Console.WriteLine(s.Length);
            Console.WriteLine($"[{'a'}] [{'a',4}] [{'a',-4}] [{'a' + 1:F1}] [{(char)('a' + 1)}]");
            Console.WriteLine(F('a') + " " + G('a') + " " + H('q') + " " + H('q', 'a'));
            Console.WriteLine(new W('x'));
            Console.WriteLine(new W('x', 'y') == new W('x', 'y'));
            Console.WriteLine(new W('x') with { D = '1' });
            char? q = null;
            Console.WriteLine($"[{q}] {q == 'a'} {q != 'a'} {q ?? 'k'}");
            Console.WriteLine(true ? 'a' : 1);
            Console.WriteLine(true ? 'a' : 1.5);
            var bn = big > 1 ? 'a' : 1; Console.WriteLine(bn);
            int? qn = 'a'; Console.WriteLine(qn);
            double? qd = 'b'; Console.WriteLine(qd);
            Console.WriteLine(Math.Max('a', 'b'));
            Console.WriteLine(Math.Sqrt('a'));
            Console.WriteLine(Math.Min('a', 1.5));
            (int, double) t = ('a', 'b'); Console.WriteLine(t);
            (char, int) u = ('a', 1); Console.WriteLine(u); Console.WriteLine(u == (97, 1));
            (int, double) v = u; Console.WriteLine(v);
            Dictionary<char, int> dc = new();
            foreach (var x in "hello world") { if (!dc.ContainsKey(x)) dc[x] = 0; dc[x]++; }
            foreach (var (k, m) in dc) Console.WriteLine($"{k}={m}");
            Console.WriteLine(dc['l']);
            Dictionary<int, string> di = new(); di['a'] = "A"; Console.WriteLine(di[97] + di.ContainsKey('a') + di.ContainsKey('b'));
            List<char> lc = ['b', 'a', 'c']; Console.WriteLine(string.Join("", lc.OrderBy(x => x)) + lc.Contains('a') + lc.IndexOf('c') + lc.Contains('z'));
            List<int> li = ['a', 'b']; Console.WriteLine(li.Contains(97) + " " + string.Join(",", li));
            double[] da = ['a', 1]; Console.WriteLine(da[0] / 2 + Array.IndexOf(da, 'a'));
            int[] ia = [97, 5]; Console.WriteLine(Array.IndexOf(ia, 'a'));
            """,
            // char: パターンと switch・関数・LINQ
            """
            string Type(char c) => c switch { ' ' => "space", >= '0' and <= '9' => "digit", 'a' or 'e' or 'i' or 'o' or 'u' => "vowel", _ => "other" };
            int Code(int n) { switch (n) { case 'a': return 1; case 'b': case > 'x' and <= 'z': return 2; default: return 0; } }
            string Which(char c) { switch (c) { case 'a': return "A"; case < 'a': return "<"; case 'b' when c > 1: return "B"; default: return "?"; } }
            char Next(char c) => (char)(c + 1);
            @@
            foreach (var c in "a 1zé") Console.WriteLine(Type(c));
            foreach (var n in new List<int>([97, 98, 121, 1])) Console.WriteLine(Code(n));
            foreach (var c in "ab!c") Console.WriteLine(Which(c));
            int? q = 97; Console.WriteLine(q is 'a'); Console.WriteLine(q is > 'a'); q = null; Console.WriteLine(q is 'a');
            double d = 97; Console.WriteLine(d is 'a'); Console.WriteLine(d is >= 'b');
            char? cq = 'a'; Console.WriteLine(cq is 'a' or 'b'); Console.WriteLine(cq is not 'a');
            var cs = "The quick brown fox".ToCharArray();
            Console.WriteLine(cs.Length);
            Console.WriteLine(cs.Count(char.IsUpper));
            Console.WriteLine(string.Join("", cs.Where(char.IsLetter).Select(char.ToUpper)));
            Console.WriteLine(string.Join("", cs.Select(Next)));
            Console.WriteLine(cs.Sum(c => c));
            Console.WriteLine(cs.Average(c => c));
            Console.WriteLine(cs.Max()); Console.WriteLine((int)cs.Min()); Console.WriteLine(cs.Max(c => c - 'a'));
            Console.WriteLine(cs.Min(c => c));
            Console.WriteLine(string.Join("", cs.OrderByDescending(c => c).ThenBy(c => c).Distinct()));
            Console.WriteLine(string.Join(",", cs.Select(c => (int)c).Take(3)));
            var m = cs.Distinct().ToDictionary(c => c, c => cs.Count(x => x == c)); Console.WriteLine(m['o']);
            Func<char, int> f = c => c; Console.WriteLine(f('a'));
            Func<int> g = () => 'a'; Console.WriteLine(g());
            Func<double> h = () => { return 'a'; }; Console.WriteLine(h());
            Console.WriteLine(string.Join("", cs.Reverse()));
            Console.WriteLine(cs.First() + "" + cs.Last() + cs.FirstOrDefault(c => c == '!', '?'));
            Console.WriteLine(string.Join("|", "b,a,,c".Split(',').OrderBy(x => x)));
            """,
            // 文字列: 添字・範囲・char の多重定義・逐語的文字列と生文字列
            """
            string Kind(Action a) {
                try { a(); return "ok"; }
                catch (ArgumentNullException) { return "null"; }
                catch (ArgumentOutOfRangeException) { return "range"; }
                catch (ArgumentException) { return "argument"; }
                catch (IndexOutOfRangeException) { return "index"; }
                catch (NullReferenceException) { return "nullref"; }
                catch (KeyNotFoundException) { return "key"; }
                catch (InvalidOperationException) { return "invalid"; }
                catch (Exception) { return "other"; }
            }
            string? N() => null;
            @@
            string s = "hello, world";
            Console.WriteLine(s[0]); Console.WriteLine(s[^1]); Console.WriteLine(s[1..4]); Console.WriteLine(s[..5]); Console.WriteLine(s[^5..]); Console.WriteLine(s[..]); Console.WriteLine("[" + s[3..3] + "]"); Console.WriteLine(s[^5..^2]);
            int i = 2; Console.WriteLine(s[i..(i + 3)]); Console.WriteLine(s[(i + 1)..^i]);
            foreach (int n in "az") Console.WriteLine(n);
            foreach (var c in "") Console.WriteLine(c);
            Console.WriteLine(s.Contains('w') + " " + s.Contains('z') + " " + s.StartsWith('h') + " " + "".StartsWith('h') + " " + s.EndsWith('d') + " " + "".EndsWith('d'));
            Console.WriteLine(s.IndexOf('o') + " " + s.IndexOf('z'));
            Console.WriteLine(s.Replace('l', 'L') + s.Replace('z', 'Z'));
            Console.WriteLine("xxabxcxx".Trim('x') + "|" + "xxx".Trim('x') + "|" + "abc".Trim('x'));
            Console.WriteLine("7".PadLeft(3, '0') + "7".PadRight(3, '-') + "777".PadLeft(2, '0'));
            Console.WriteLine(string.Join("|", "a,b,,c".Split(','))); Console.WriteLine("".Split(',').Length);
            Console.WriteLine(string.Join(',', new List<string>(["a", "b"]))); Console.WriteLine(string.Join(", ", "abc".ToCharArray()));
            Console.WriteLine('a'.ToString() + 'b'.ToString().Length);
            Console.WriteLine(@"C:\\dir\\n ""q"" {x}"); Console.WriteLine(@"a
            b");
            Console.WriteLine(\"\"\"a "b" \\n {x}\"\"\"); Console.WriteLine(\"\"\"\"a \"\"\" b\"\"\"\"); Console.WriteLine(\"\"\"
                first "x"
                  second

                third\\
                \"\"\");
            Console.WriteLine(\"\"\"

                x

                \"\"\".Length);
            Console.WriteLine("\\u3042"[0]); Console.WriteLine("😀".Length); Console.WriteLine((int)"😀"[0]); Console.WriteLine("" + "😀"[0] + "😀"[1]);
            Console.WriteLine(Kind(() => Console.WriteLine(s[12]))); Console.WriteLine(Kind(() => Console.WriteLine(s[-1]))); Console.WriteLine(Kind(() => Console.WriteLine(s[^0]))); Console.WriteLine(Kind(() => Console.WriteLine(s[^13])));
            Console.WriteLine(Kind(() => Console.WriteLine(s[^-1]))); Console.WriteLine(Kind(() => Console.WriteLine(s[5..3]))); Console.WriteLine(Kind(() => Console.WriteLine(s[0..13]))); Console.WriteLine(Kind(() => Console.WriteLine(s[^13..]))); Console.WriteLine(Kind(() => Console.WriteLine(s[-1..]))); Console.WriteLine(Kind(() => Console.WriteLine(s[..^13])));
            Console.WriteLine(Kind(() => Console.WriteLine(s[..^-1]))); Console.WriteLine(Kind(() => Console.WriteLine(s[12..]))); Console.WriteLine(Kind(() => Console.WriteLine(N()![0]))); Console.WriteLine(Kind(() => Console.WriteLine(N()![^1]))); Console.WriteLine(Kind(() => Console.WriteLine(N()![1..]))); Console.WriteLine(Kind(() => { foreach (var c in N()!) { } }));
            Console.WriteLine(Kind(() => Console.WriteLine("a".PadLeft(-1, 'x'))));
            Console.WriteLine(Kind(() => "a".Contains(N()!))); Console.WriteLine(Kind(() => "a".IndexOf(N()!))); Console.WriteLine(Kind(() => "a".StartsWith(N()!))); Console.WriteLine(Kind(() => "a".EndsWith(N()!))); Console.WriteLine(Kind(() => "a".Replace(N()!, "x"))); Console.WriteLine(Kind(() => "a".Replace("", "x")));
            Console.WriteLine("a,b".Replace(",", N()!)); Console.WriteLine("a,b".Split(N()!).Length); Console.WriteLine(string.Join(N()!, "ab".ToCharArray()));
            Console.WriteLine(Kind(() => int.Parse(N()!))); Console.WriteLine(Kind(() => string.Format(N()!, 1))); Console.WriteLine(Kind(() => N()!.ToUpper()));
            """,
            // 配列・List: ^ と範囲（写し・評価の順・例外）
            """
            string Kind(Action a) {
                try { a(); return "ok"; }
                catch (ArgumentNullException) { return "null"; }
                catch (ArgumentOutOfRangeException) { return "range"; }
                catch (ArgumentException) { return "argument"; }
                catch (IndexOutOfRangeException) { return "index"; }
                catch (NullReferenceException) { return "nullref"; }
                catch (KeyNotFoundException) { return "key"; }
                catch (InvalidOperationException) { return "invalid"; }
                catch (Exception) { return "other"; }
            }
            int Log(string s, int v) { Console.WriteLine(s); return v; }
            int[]? A() => null; List<int>? L() => null; int[] Arr(int[] a) { Console.WriteLine("array"); return a; } List<int> Lst(List<int> a) { Console.WriteLine("list"); return a; }
            @@
            int[] a = [1, 2, 3, 4, 5]; List<int> l = [1, 2, 3, 4, 5];
            int[] b = a[1..3]; b[0] = 9; Console.WriteLine(string.Join(",", a) + " " + string.Join(",", b));
            List<int> m = l[1..3]; m[0] = 9; m.Add(7); Console.WriteLine(string.Join(",", l) + " " + string.Join(",", m));
            Console.WriteLine(string.Join(",", a[..]) + " " + string.Join(",", a[^2..]) + " " + string.Join(",", a[..^2]) + " " + a[2..2].Length + " " + a[5..].Length);
            Console.WriteLine(string.Join(",", l[..]) + " " + string.Join(",", l[^2..]) + " " + string.Join(",", l[..^2]) + " " + l[2..2].Count + " " + l[5..].Count);
            a[^1] = 50; a[^2] += 6; a[^3]++; ++a[^4]; a[^5] *= 7; Console.WriteLine(string.Join(",", a));
            l[^1] = 50; l[^2] += 6; l[^3]++; ++l[^4]; l[^5] *= 7; Console.WriteLine(string.Join(",", l));
            Console.WriteLine(Arr(a)[^Log("i", 1)]); Arr(a)[^Log("i", 1)] = Log("v", 2); Arr(a)[^Log("i", 1)] += Log("v", 2); Console.WriteLine(Arr(a)[Log("s", 1)..^Log("e", 1)].Length);
            Console.WriteLine(Lst(l)[^Log("i", 1)]); Lst(l)[^Log("i", 1)] = Log("v", 2); Lst(l)[^Log("i", 1)] += Log("v", 2); Console.WriteLine(Lst(l)[Log("s", 1)..^Log("e", 1)].Count);
            List<int> g = [1, 2, 3]; int Grow() { g.Add(9); return 1; }
            Console.WriteLine(g[^Grow()]); g[^1] = Grow(); Console.WriteLine(string.Join(",", g)); Console.WriteLine(g[..^Grow()].Count); Console.WriteLine(g[Grow()..].Count);
            int[][] jag = [[1, 2], [3, 4, 5]]; Console.WriteLine(jag[^1][^1] + jag[^2][^1]); jag[^1][^1] = 8; Console.WriteLine(jag[1][2]); Console.WriteLine(jag[1..][0].Length);
            string[] ss = ["a", "b"]; ss[^1] += "c"; Console.WriteLine(ss[1]); char k = '\\u0001'; Console.WriteLine(ss[k]); (ss[^1], ss[^2]) = (ss[^2], ss[^1]); Console.WriteLine(ss[0]);
            int[]? none = null; Console.WriteLine(none?[^1] == null); Console.WriteLine(none?[1..] == null); List<int>? some = l; Console.WriteLine(some?[^1]); Console.WriteLine(some?[1..].Count);
            int neg = -1; int zero = 0;
            foreach (var act in new List<Action>([() => a[^zero] = 1, () => a[^6]++, () => Console.WriteLine(a[^neg]), () => Console.WriteLine(a[5]), () => Console.WriteLine(a[neg..].Length), () => Console.WriteLine(a[^neg..].Length), () => Console.WriteLine(a[3..2].Length), () => Console.WriteLine(a[..6].Length), () => Console.WriteLine(a[..^neg].Length), () => Console.WriteLine(a[^6..].Length), () => Console.WriteLine(a[6..].Length)])) Console.WriteLine(Kind(act));
            foreach (var act in new List<Action>([() => l[^zero] = 1, () => l[^6]++, () => Console.WriteLine(l[^neg]), () => Console.WriteLine(l[5]), () => Console.WriteLine(l[neg..].Count), () => Console.WriteLine(l[^neg..].Count), () => Console.WriteLine(l[3..2].Count), () => Console.WriteLine(l[..6].Count), () => Console.WriteLine(l[..^neg].Count), () => Console.WriteLine(l[^6..].Count), () => Console.WriteLine(l[6..].Count)])) Console.WriteLine(Kind(act));
            foreach (var act in new List<Action>([() => Console.WriteLine(A()![0]), () => Console.WriteLine(A()![^1]), () => Console.WriteLine(A()![1..].Length), () => Console.WriteLine(A()![^neg..].Length), () => A()![0] = 1, () => A()![Log("x", 0)] = Log("y", 1), () => A()![0]++, () => Console.WriteLine(A()!.Length), () => { foreach (var x in A()!) { } }])) Console.WriteLine(Kind(act));
            foreach (var act in new List<Action>([() => Console.WriteLine(L()![0]), () => Console.WriteLine(L()![^1]), () => Console.WriteLine(L()![1..].Count), () => L()![0] = 1, () => L()![Log("x", 0)] = Log("y", 1), () => L()!.Add(1), () => Console.WriteLine(L()!.Count), () => Console.WriteLine(L()!.Count()), () => Console.WriteLine(L()!.Where(x => x > 1).Count()), () => { foreach (var x in L()!) { } }, () => l.AddRange(L()!), () => Console.WriteLine(new List<int>(L()!).Count)])) Console.WriteLine(Kind(act));
            """,
            // default・nameof・!
            """
            enum E { Zero, One }
            record R(int X, string? Name = default, E Kind = default, char C = default);
            int F(int n = default, bool b = default) => b ? 1 : n;
            int G() => default; string? H() => default; (int, bool) T() => default;
            string? Maybe(bool b) => b ? "yes" : null;
            void Check(int n) { if (n < 0) throw new ArgumentException("negative", nameof(n)); }
            @@
            int n = default; double d = default; bool b = default; char c = default; string? s = default; E e = default; R? r = default; int? q = default; (int A, string? B) t = default;
            Console.WriteLine($"{n} {d} {b} {(int)c} [{s}] {e} [{r}] [{q}] {t.A} [{t.B}]");
            Console.WriteLine(default(int) + default(double)); Console.WriteLine(default(E)); Console.WriteLine(default(string) == null); Console.WriteLine((int)default(char)); Console.WriteLine(default((int, bool)));
            var rr = new R(default); Console.WriteLine($"{rr.X}{rr.Name}{rr.Kind}{(int)rr.C}"); Console.WriteLine(F() + F(default, true)); Console.WriteLine(G()); Console.WriteLine(H() == null); Console.WriteLine(T());
            n = 5; n = default; Console.WriteLine(n); int[] a = [default, 1]; Console.WriteLine(a[0]);
            List<int> list = [1]; Console.WriteLine(nameof(list) + nameof(list.Count) + nameof(R) + nameof(R.X) + nameof(E.One) + nameof(Main) + nameof(string.Length) + nameof(Math.Max) + nameof(Console.WriteLine));
            const string K = nameof(n) + "!"; Console.WriteLine(K); switch ("list") { case nameof(list): Console.WriteLine("matched"); break; }
            try { Check(-1); } catch (ArgumentException x) { Console.WriteLine(x.Message); }
            Console.WriteLine(Maybe(true)!.Length); string y = Maybe(true)!; Console.WriteLine(y); string z = Maybe(false)!; Console.WriteLine(z == null); Console.WriteLine("[" + z + "]");
            try { Console.WriteLine(Maybe(false)!.Length); } catch (NullReferenceException) { Console.WriteLine("null"); }
            try { Console.WriteLine(Maybe(false)!.Trim()); } catch (NullReferenceException) { Console.WriteLine("null"); }
            r = null; try { Console.WriteLine(r!.X); } catch (NullReferenceException) { Console.WriteLine("null"); } try { var w = r! with { X = 1 }; } catch (NullReferenceException) { Console.WriteLine("null"); }
            Console.WriteLine(Maybe(false)?.ToUpper()!.Length == null); Dictionary<string, List<int>?> m = new(); m["a"] = [4]; Console.WriteLine(m["a"]![0]);
            """,
            // HashSet: 並び順（消した場所の使い回し）を乱数の操作で比べる
            """
            HashSet<int> h = new(); HashSet<string> g = new(); Dictionary<int, int> d = new();
            int seed = 12345;
            int Next(int n) { seed = seed * 1103515245 + 12345; return ((seed >> 16) & 32767) % n; }
            for (int i = 0; i < 400; i++) {
                int k = Next(12); int v = Next(30);
                if (k < 5) { h.Add(v); g.Add($"k{v}"); }
                else if (k < 9) { h.Remove(v); g.Remove($"k{v}"); }
                else if (k == 9) { List<int> other = [Next(30), Next(30), Next(30)]; h.UnionWith(other); g.UnionWith(other.Select(x => $"k{x}")); }
                else if (k == 10) { List<int> other = [Next(30), Next(30), Next(30)]; h.ExceptWith(other); g.ExceptWith(other.Select(x => $"k{x}").ToArray()); }
                else if (i % 3 == 0) { int lim = Next(30); h.IntersectWith(h.Where(x => x < lim).ToList()); g.IntersectWith(g.Where(x => x.Length < 3)); }
                if (i % 5 == 0) { Console.WriteLine($"{i}: {string.Join(",", h)} | {string.Join(",", g)}"); }
                if (i % 50 == 0) { var c = new HashSet<int>(h); c.Add(100); c.Add(101); Console.WriteLine(string.Join(",", c)); var e = new HashSet<int>(h.Where(x => x > 5)); e.Add(1); Console.WriteLine(string.Join(",", e)); h = new(h.ToList()); }
            }
            """,
            // HashSet
            """
            string Kind(Action a) {
                try { a(); return "ok"; }
                catch (ArgumentNullException) { return "null"; }
                catch (ArgumentOutOfRangeException) { return "range"; }
                catch (ArgumentException) { return "argument"; }
                catch (IndexOutOfRangeException) { return "index"; }
                catch (NullReferenceException) { return "nullref"; }
                catch (KeyNotFoundException) { return "key"; }
                catch (InvalidOperationException) { return "invalid"; }
                catch (Exception) { return "other"; }
            }
            HashSet<int>? NS() => null; IEnumerable<int>? NE() => null;
            IEnumerable<int> Loud(List<int> l) => l.Select(x => { Console.WriteLine($"read {x}"); return x; });
            @@
            HashSet<int> h = [3, 1, 3, 2]; Console.WriteLine(h.Count); Console.WriteLine(string.Join(",", h)); Console.WriteLine(h.Add(1)); Console.WriteLine(h.Add(9)); Console.WriteLine(h.Remove(3)); Console.WriteLine(h.Remove(33)); h.Add(7); h.Add(8); Console.WriteLine(string.Join(",", h)); Console.WriteLine(h.Contains(7));
            HashSet<double> hd = [0.0]; double nz = -0.0; double nan = 0.0 / 0; Console.WriteLine(hd.Add(nz)); hd.Add(nan); Console.WriteLine(hd.Add(nan)); hd.Add('a'); hd.Add(1); Console.WriteLine(string.Join(" ", hd)); HashSet<double> hn = [nz]; hn.Add(0.0); Console.WriteLine(string.Join(" ", hn));
            HashSet<(int, string)> ht = [(1, "a"), (1, "a"), (2, "b")]; Console.WriteLine(string.Join(" ", ht)); Console.WriteLine(ht.Contains((2, "b"))); HashSet<char> hc = new("mississippi".ToCharArray()); Console.WriteLine(string.Join("", hc));
            h = [1, 2, 3, 4, 5]; h.ExceptWith(Loud([2, 9])); h.UnionWith(Loud([5, 6])); h.IntersectWith(Loud([6, 1, 3, 77])); Console.WriteLine(string.Join(",", h)); h.ExceptWith(h); Console.WriteLine(h.Count); h.IntersectWith(Loud([1])); h.ExceptWith(Loud([1])); h.UnionWith(h); h = [1, 2]; h.UnionWith(h); h.IntersectWith(h); Console.WriteLine(h.Count); h.IntersectWith([]); Console.WriteLine(h.Count);
            h = [1, 2, 3, 4]; foreach (var x in h) { if (x == 2) h.Remove(3); if (x == 1) h.Add(1); Console.WriteLine(x); } foreach (var x in h) h.Clear(); Console.WriteLine(h.Count);
            h = [1, 2, 3]; Console.WriteLine(Kind(() => { foreach (var x in h) h.Add(x + 10); })); Console.WriteLine(Kind(() => { foreach (var x in h.Where(y => y > 0)) h.Add(x + 20); })); Console.WriteLine(string.Join(",", h)); Console.WriteLine(Kind(() => h.UnionWith(h.Select(x => x + 100))));
            Console.WriteLine(Kind(() => h.UnionWith(NE()!))); Console.WriteLine(Kind(() => h.ExceptWith(NE()!))); Console.WriteLine(Kind(() => h.IntersectWith(NE()!))); Console.WriteLine(Kind(() => Console.WriteLine(new HashSet<int>(NE()!).Count))); Console.WriteLine(Kind(() => NS()!.Add(1))); Console.WriteLine(Kind(() => { foreach (var x in NS()!) { } })); Console.WriteLine(Kind(() => Console.WriteLine(NS()!.Any()))); 
            HashSet<int> i = [4, 5, 6]; Console.WriteLine(i.First() + i.Last() + i.Sum() + i.Max()); Console.WriteLine(i.Any(x => x > 5)); Console.WriteLine(i.ToList().Count + i.ToArray().Length + i.Count()); Console.WriteLine(string.Join(",", i.Select(x => x * 2).Skip(1))); Console.WriteLine(string.Join(",", i.Reverse())); Console.WriteLine(string.Join(",", i.OrderByDescending(x => x)));
            List<int> l = new(i); l.AddRange(i); Console.WriteLine(string.Join(",", l)); Console.WriteLine(h == i); var same = i; Console.WriteLine(same == i); Console.WriteLine(i.ToDictionary(x => x, x => x * x)[5]);
            HashSet<int> copy = new(i); copy.Add(1); Console.WriteLine(i.Count + copy.Count); var fromQueue = new HashSet<int>(new Queue<int>([3, 3, 2])); Console.WriteLine(string.Join(",", fromQueue)); Dictionary<int, int> dd = new(); dd[4] = 1; dd[8] = 2; Console.WriteLine(string.Join(",", new HashSet<int>(dd.Keys))); i.IntersectWith(dd.Keys); Console.WriteLine(string.Join(",", i));
            """,
            // Queue と Stack
            """
            string Kind(Action a) {
                try { a(); return "ok"; }
                catch (ArgumentNullException) { return "null"; }
                catch (ArgumentOutOfRangeException) { return "range"; }
                catch (ArgumentException) { return "argument"; }
                catch (IndexOutOfRangeException) { return "index"; }
                catch (NullReferenceException) { return "nullref"; }
                catch (KeyNotFoundException) { return "key"; }
                catch (InvalidOperationException) { return "invalid"; }
                catch (Exception) { return "other"; }
            }
            Queue<int>? NQ() => null; IEnumerable<int>? NE() => null;
            @@
            Queue<int> q = new(); q.Enqueue(1); q.Enqueue(2); q.Enqueue(3); Console.WriteLine(q.Dequeue()); Console.WriteLine(q.Peek()); Console.WriteLine(q.Count); q.Enqueue(4); Console.WriteLine(string.Join(",", q)); Console.WriteLine(q.Contains(3) + " " + q.Contains(1)); int[] qa = q.ToArray(); Console.WriteLine(string.Join(",", qa));
            if (q.TryDequeue(out var a)) Console.WriteLine(a); Console.WriteLine(q.TryPeek(out var b) + " " + b); q.Clear(); Console.WriteLine(q.TryDequeue(out a) + " " + a); Console.WriteLine(q.TryPeek(out b) + " " + b);
            Stack<string> s = new(); s.Push("a"); s.Push("b"); s.Push("c"); Console.WriteLine(s.Pop() + s.Peek() + s.Count); s.Push("d"); Console.WriteLine(string.Join(",", s)); foreach (var x in s) Console.WriteLine(x); Console.WriteLine(string.Join(",", s.ToArray())); Console.WriteLine(s.TryPop(out var c) + " " + c); Console.WriteLine(s.TryPeek(out c) + " " + c); s.Clear(); Console.WriteLine(s.TryPop(out c) + " [" + c + "]");
            Stack<int> st = new([1, 2, 3]); Console.WriteLine(st.Pop()); Console.WriteLine(string.Join(",", new Stack<int>(st))); Console.WriteLine(string.Join(",", new Queue<int>(st))); Console.WriteLine(string.Join(",", new Stack<int>(new List<int>([1, 2, 3]).Where(x => x > 1)))); Console.WriteLine(string.Join(",", new Queue<int>(new HashSet<int>([5, 5, 6]))));
            Console.WriteLine(Kind(() => q.Dequeue())); Console.WriteLine(Kind(() => q.Peek())); Console.WriteLine(Kind(() => s.Pop())); Console.WriteLine(Kind(() => s.Peek())); Console.WriteLine(Kind(() => NQ()!.Enqueue(1))); Console.WriteLine(Kind(() => Console.WriteLine(new Queue<int>(NE()!).Count))); Console.WriteLine(Kind(() => Console.WriteLine(new Stack<int>(NE()!).Count)));
            q = new([1, 2, 3]); Console.WriteLine(Kind(() => { foreach (var x in q) q.Enqueue(x); })); Console.WriteLine(Kind(() => { foreach (var x in q) q.Dequeue(); })); Console.WriteLine(Kind(() => { foreach (var x in q) q.TryDequeue(out var _); })); Console.WriteLine(Kind(() => { foreach (var x in q) q.Clear(); })); Console.WriteLine(q.Count);
            st = new([1, 2, 3]); Console.WriteLine(Kind(() => { foreach (var x in st) st.Push(x); })); Console.WriteLine(Kind(() => { foreach (var x in st) st.Pop(); })); Console.WriteLine(Kind(() => { foreach (var x in st) st.TryPop(out var _); })); Console.WriteLine(Kind(() => { foreach (var x in st) { Console.WriteLine(x); break; } })); Console.WriteLine(Kind(() => { foreach (var x in st.Select(y => y)) st.Clear(); }));
            Queue<double> qd = new([1, 2]); qd.Enqueue(3); qd.Enqueue('a'); Console.WriteLine(qd.Sum()); Queue<(int X, int Y)> qt = new(); qt.Enqueue((1, 2)); var (px, py) = qt.Dequeue(); Console.WriteLine(px + py); qt.Enqueue((3, 4)); Console.WriteLine(qt.Peek().X);
            Queue<int> bfs = new([0]); HashSet<int> seen = [0]; List<int> order = []; while (bfs.TryDequeue(out var n)) { order.Add(n); foreach (var m in new List<int>([n * 2 + 1, n * 2 + 2, n / 2])) if (m < 20 && seen.Add(m)) bfs.Enqueue(m); } Console.WriteLine(string.Join(",", order));
            q = new(); for (int i = 0; i < 100; i++) { q.Enqueue(i); if (i % 3 == 0) q.Dequeue(); } Console.WriteLine(q.Count + " " + q.Peek() + " " + q.Sum() + " " + q.Last());
            """,
            // StringBuilder と Console.Write
            """
            using System.Text; ##
            string Kind(Action a) {
                try { a(); return "ok"; }
                catch (ArgumentNullException) { return "null"; }
                catch (ArgumentOutOfRangeException) { return "range"; }
                catch (ArgumentException) { return "argument"; }
                catch (IndexOutOfRangeException) { return "index"; }
                catch (NullReferenceException) { return "nullref"; }
                catch (KeyNotFoundException) { return "key"; }
                catch (InvalidOperationException) { return "invalid"; }
                catch (Exception) { return "other"; }
            }
            enum E { A, B } record R(int X);
            string? N() => null; StringBuilder? NB() => null;
            @@
            var sb = new StringBuilder(); sb.Append("a").Append(1).Append(1.5).Append('c').Append(true).Append('x', 3).Append('y', 0).Append(E.B).Append(new R(2)).Append((1, "t")); Console.WriteLine(sb); Console.WriteLine(sb.Length); Console.WriteLine(sb.ToString() == $"{sb}"); string? none = null; int? nn = null; sb.Clear().Append(none).Append(nn).Append(N()); Console.WriteLine(sb.Length);
            sb.Append("line").AppendLine("1").AppendLine().Append("2"); Console.WriteLine(sb.ToString());
            sb = new("hello"); sb.Insert(0, ">").Insert(6, 1.5).Insert(sb.Length, '!').Insert(1, true).Insert(0, 7); Console.WriteLine(sb); sb.Remove(0, 2).Remove(sb.Length - 1, 1).Remove(3, 0); Console.WriteLine(sb); sb.Replace("l", "LL").Replace('h', 'H').Replace("zz", "y").Replace("o", N()!); Console.WriteLine(sb); Console.WriteLine("" + sb + 1); string s = "x"; s += sb; Console.WriteLine(s);
            var o = sb; o.Append("same"); Console.WriteLine(sb == o); Console.WriteLine(sb.Length == o.Length); Console.WriteLine(sb == new StringBuilder(sb.ToString())); Console.WriteLine(new StringBuilder(N()).Length); Console.WriteLine(new StringBuilder("ab").Append(new StringBuilder("cd")).ToString());
            Console.WriteLine(Kind(() => sb.Insert(-1, "a"))); Console.WriteLine(Kind(() => sb.Insert(100, "a"))); Console.WriteLine(Kind(() => sb.Remove(0, 100))); Console.WriteLine(Kind(() => sb.Remove(-1, 0))); Console.WriteLine(Kind(() => sb.Remove(0, -1))); Console.WriteLine(Kind(() => sb.Replace("", "a"))); Console.WriteLine(Kind(() => sb.Replace(N()!, "a"))); Console.WriteLine(Kind(() => sb.Append('a', -1))); Console.WriteLine(Kind(() => NB()!.Append("a"))); Console.WriteLine(Kind(() => Console.WriteLine(NB()!.Length)));
            var rev = new StringBuilder(); string src = "stressed"; for (int i = src.Length - 1; i >= 0; i--) rev.Append(src[i]); Console.WriteLine(rev); foreach (var w in "a b c".Split(' ')) rev.Append(w).Append(' '); Console.WriteLine(rev.ToString().Trim());
            Console.Write("a"); Console.Write('b'); Console.Write(1); Console.Write(2.5); Console.Write(true); Console.Write(none); Console.Write(sb); Console.WriteLine(); Console.Write("x\\ny\\n"); Console.Write("z"); Console.WriteLine("!"); Console.Write("\\n"); Console.Write(""); Console.WriteLine("end\\nend2"); for (int i = 0; i < 3; i++) Console.Write($"{i} "); Console.WriteLine();
            """);

    @Test
    void exceptionsPrintTheSameAsDotNet() throws IOException {
        assertSameAsDotNet(EXCEPTION_CASES, "exception");
    }

    @Test
    void formatsPrintTheSameAsDotNet() throws IOException {
        assertSameAsDotNet(FORMAT_CASES, "format");
    }

    /** 補助クラス（PC-7a）: ファイルをまたぐ呼び出し・定数・型・再帰・待ち・例外の結果が .NET と同じ。 */
    @Test
    void helperClassesPrintTheSameAsDotNet() throws IOException {
        assertSameAsDotNet(ScriptLibraryTest.RUN_CASES, "library");
    }

    /** 引数を並べ替えた・足した後のプログラム（PK-3）。名前付き引数の評価の順が C# と同じ。 */
    @Test
    void rewrittenCallsPrintTheSameAsDotNet() throws IOException {
        assertSameAsDotNet(ScriptSignatureTest.rewritten(), "signature");
    }

    @Test
    void classMembersPrintTheSameAsDotNet() throws IOException {
        assertSameAsDotNet(MEMBER_CASES, "member");
    }

    @Test
    void charsRangesAndCollectionsPrintTheSameAsDotNet() throws IOException {
        assertSameAsDotNet(SMALL_CASES, "small");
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
            ScriptRunner r = ScriptRunner.start(CSharpAgreementTest.program(body.substring(body.lastIndexOf('¦') + 1).trim()), CSharpAgreementTest.files(body));
            r.ticks(2000);
            assertEquals(List.of(), r.reported.stream().map(e -> e.describe(r.program.source())).toList(), body);
            lunex.add(List.of(String.join("\n", r.logs).split("\n", -1))); // 改行を含む 1 件は、.NET の出力と同じく行に分ける
        }
        // .NET
        StringBuilder cs = new StringBuilder("#nullable enable\n");
        cs.append("""
                public abstract class MachineScript {
                    public abstract void Main();
                    protected Task Wait(int ticks) => Clock.Wait(ticks);
                }
                public static class Server { public static Task Wait(int ticks) => Clock.Wait(ticks); }
                public static class Clock { // Lunex の tick。待ちは受付順に終わり、続きはその場で動く
                    static int now;
                    static readonly List<(int At, TaskCompletionSource Done)> waits = new();
                    public static Task Wait(int ticks) { var s = new TaskCompletionSource(); waits.Add((now + ticks, s)); return s.Task; }
                    public static void Drain() {
                        while (waits.Count > 0) {
                            now++;
                            foreach (var w in waits.Where(w => w.At <= now).ToList()) { waits.Remove(w); w.Done.SetResult(); }
                        }
                    }
                }
                public sealed record Pos(int X, int Y, int Z);
                public sealed record HttpResponse(bool Ok, int Status, string Body, string Error);
                public enum Direction { Up, Down, North, South, East, West, Front, Back, Left, Right }
                public static class Runner {
                    public static void Main() {
                        Console.OutputEncoding = System.Text.Encoding.UTF8;
                """);
        for (int i = 0; i < cases.size(); i++) cs.append("        Console.WriteLine(\"=== ").append(i).append("\");\n        new Case").append(i).append(".Program().Main();\n        Clock.Drain();\n");
        cs.append("        Console.WriteLine(\"=== end\");\n    }\n}\n");
        for (int i = 0; i < cases.size(); i++) {
            cs.append("namespace Case").append(i).append(" {\n").append(CSharpAgreementTest.classes(cases.get(i)))
                    .append(CSharpAgreementTest.program(cases.get(i).substring(cases.get(i).lastIndexOf('¦') + 1).trim())).append("}\n");
        }
        Map<String, String> files = new LinkedHashMap<>();
        files.put("GlobalUsings.cs", "global using System;\nglobal using System.Collections.Generic;\nglobal using System.Linq;\nglobal using System.Threading.Tasks;\n");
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
