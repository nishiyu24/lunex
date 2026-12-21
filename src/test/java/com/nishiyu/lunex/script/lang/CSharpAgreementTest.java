package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.CSharpStubs;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lunex の検査器と C# のコンパイラが、同じプログラムを同じく通す・止めることを確かめる（PC-3）。
 * C# の設定は {@link DotNet}（.NET 10、Nullable=enable、null 許容の警告を誤りにする）。
 *
 * <ul>
 *   <li>{@link #BOTH_ACCEPT}: どちらも通す</li>
 *   <li>{@link #BOTH_REJECT}: どちらも誤り（Lunex だけが通すと、C# でないプログラムが動いてしまう）</li>
 *   <li>{@link #SUBSET}: C# では書けるが Lunex にはない書き方（部分集合の外。Lunex は誤りにする）。ここに足すのは、
 *       意図して入れていない機能だけ</li>
 * </ul>
 *
 * <p>行は {@code void Main()} の本体。{@code @@} があれば、その前はクラスのメンバー（{@code enum}・フィールド・メソッド。PC-6a）、
 * さらに {@code ##} があれば、その前はクラスの外に書く。{@code mob:} で始まる行はモブの個別プログラム
 * （{@code MobScript} の {@code Task Main(Mob mob)}。{@code Entity}・{@code Player}・{@code Mob} の型のパターン。PC-6b）。
 */
class CSharpAgreementTest {

    /** マシンの {@code void Main()} の本体。 */
    static final List<String> BOTH_ACCEPT = List.of(
            "int z = 1; Func<int, int> h = z => z; Console.WriteLine(h(z));",
            "Console.WriteLine(Sq(2)); int Sq(int v) => v * v;",
            "var e = Direction.Up; Console.WriteLine(e == null);",
            "dynamic d = 1; Console.WriteLine(d.Foo);",
            "while (true) { } Console.WriteLine(1);",
            "Console.WriteLine(1 + 2 + \"a\" + 1 + 2);",
            "Console.WriteLine(10 / 4);",
            "Console.WriteLine(\"a\" == null);",
            "string s = $\"{{}}\"; Console.WriteLine(s);",
            "int x = 0; x++; ++x; x--; Console.WriteLine(x);",
            "int x = 08;",
            "double d = 1_000.5; Console.WriteLine(d);",
            "int h = 0xFF; Console.WriteLine(h);",
            "Console.WriteLine(\"a\\u0041\");",
            "string s = \"x\"; s += 1;",
            "int x = 1; x <<= 33; Console.WriteLine(x);",
            "int x = 1; switch (x) { case 1: case 2: Console.WriteLine(1); break; default: break; }",
            "int x = 1; Console.WriteLine(x == 1 ? \"a\" : 2);",
            "Console.WriteLine(true ? 1 : 2.5);",
            "int? n = 1; Console.WriteLine(n ?? 2);",
            "string? s = null; Console.WriteLine(s?.Length);",
            "Console.WriteLine(Math.PI);",
            "Console.WriteLine(Random.Shared.Next(3));",
            "const double D = 1; double x = D / 0; Console.WriteLine(x);",
            "int x = (int)1e9; Console.WriteLine(x);",
            "int x = -2147483648 % -1;",
            "int x = 1 << 40; Console.WriteLine(x);",
            "List<int> l = [1]; foreach (var v in l) { Action a = () => { int w = v; }; }",
            "int z = 1; Func<int, int> h = x => { int z = x; return z; };",
            "int z = 1; void L() { int z = 2; } L();",
            "int z = 1; void L(int z) { } L(2);",
            "Func<int, int> h = z => z; int z = 1;",
            "int z = 1; Action a = () => { for (int z = 0; z < 1; z++) { } };",
            "Console.WriteLine(1e308 * 10);",
            "double d = 1e308; Console.WriteLine(d);",
            // PC-6a: enum
            "enum State { Idle, Walking, Done } @@ State s = State.Walking; Console.WriteLine(s); Console.WriteLine((int)s);",
            "enum E { A = 1, B, C = 10, D, } @@ Console.WriteLine((int)E.D);",
            "enum E { A, B }; @@ E e = E.A; if (e == E.A) Console.WriteLine(\"a\");",
            "enum E { A = -1, B = 1 << 3, C = ~0 + 5, D = (2 + 3) * 4 } @@ Console.WriteLine((int)E.C);",
            "enum E { A, B } E field; @@ Console.WriteLine(field);",
            "enum E { A, B } @@ E e = (E)1; Console.WriteLine(e == E.B);",
            "enum E { A, B } @@ E e = (E)7; Console.WriteLine(e);",
            "enum E { A, B } @@ E e = E.B; switch (e) { case E.A: Console.WriteLine(1); break; case E.B: Console.WriteLine(2); break; }",
            "enum E { A, B } @@ Console.WriteLine(E.A < E.B); Console.WriteLine(E.B >= E.A);",
            "enum E { A, B } @@ var d = new Dictionary<E, int>(); d[E.A] = 1; Console.WriteLine(d[E.A]);",
            "enum E { A, B } const E X = E.B; @@ Console.WriteLine(X);",
            "enum E { A } @@ const E x = E.A; Console.WriteLine(x);",
            "enum E { A } @@ Console.WriteLine(E.A.ToString());",
            "enum E { A, B } @@ List<E> l = [E.A, E.B]; foreach (E x in l) Console.WriteLine(x);",
            "enum E { A, B } @@ E e = E.A; e = E.B; Console.WriteLine(e != E.A);",
            "private enum E { A } @@ E e = E.A;",
            "public enum E { A } public E Get() { return E.A; } @@ Get();",
            "internal enum E { A } internal E Get() { return E.A; } @@ Get();",
            "enum E { A } void F(E e) { Console.WriteLine(e); } @@ F(E.A);",
            "enum E { A } E[] all = [E.A]; @@ Console.WriteLine(all.Length);",
            "enum E { A, B } @@ string s = $\"{E.B}\"; Console.WriteLine(s);",
            "enum E { A, B } @@ Func<E, int> f = x => (int)x; Console.WriteLine(f(E.B));",
            "enum E { A, B } @@ E? n = null; Console.WriteLine(n == null); n = E.B; Console.WriteLine(n);",
            "@@ Direction d = Direction.North; Console.WriteLine(d); Console.WriteLine((int)d);",
            "@@ Direction d = (Direction)2; Console.WriteLine(d == Direction.North);",
            "enum E { A, B } @@ int a = 3; Console.WriteLine((a)-1); Console.WriteLine((a) + 1);",
            "enum E { A, B } @@ int i = 1; E e = (E)i; E f = (E)(-1); Console.WriteLine(e); Console.WriteLine(f);",
            "@@ Console.WriteLine(Probe.GetRedstone(\"p\", Direction.Up));",
            // PC-6b: パターンと switch 式
            "int x = 1; Console.WriteLine(x is int);",
            "int x = 5; x = x switch { 1 => 2, _ => 3 };",
            "int x = 5; Console.WriteLine(x is > 0 and < 10 or 20);",
            "int x = 5; Console.WriteLine(x is not (1 or 2));",
            "int x = 5; Console.WriteLine(x is (1));",
            "int x = 5; Console.WriteLine(x is -1 or +2);",
            "int x = 3; Console.WriteLine(x is 1 + 2);",
            "const int K = 3; @@ int x = 3; Console.WriteLine(x is K);",
            "@@ const int K = 3; int x = 3; Console.WriteLine(x is K or > K);",
            "string? s = null; if (s is not null) Console.WriteLine(s.Length);",
            "string? s = null; if (s is string t) Console.WriteLine(t.Length); else Console.WriteLine(0);",
            "string? s = null; if (s is null) return; Console.WriteLine(s.Length);",
            "string? s = null; if (s is not string t) return; Console.WriteLine(t.Length);",
            "string? s = null; Console.WriteLine(s is \"a\" or \"b\");",
            "int? n = 1; if (n is int k) Console.WriteLine(k + 1);",
            "int? n = 1; if (n is not int k) return; Console.WriteLine(k);",
            "int? n = 1; if (!(n is int k)) return; Console.WriteLine(k);",
            "int? n = null; Console.WriteLine(n is > 0);",
            "int? n = 3; Console.WriteLine(n is null);",
            "int x = 1; var r = x is int k; Console.WriteLine(k);",
            "int x = 1; if (x is int k) { } Console.WriteLine(k);",
            "int x = 1; if (x is int k && k > 0) Console.WriteLine(k);",
            "int x = 1; Console.WriteLine(x is int k ? k : 0);",
            "int x = 1; Console.WriteLine(x switch { < 0 => -1, 0 => 0, > 0 => 1 });",
            "bool b = true; Console.WriteLine(b switch { true => 1, false => 0 });",
            "enum E { A, B } @@ E e = E.A; Console.WriteLine(e switch { E.A => 1, E.B => 2, _ => 3 });",
            "enum E { A, B } @@ E e = E.A; Console.WriteLine(e is E.A or E.B); Console.WriteLine(e is > E.A);",
            "double d = 1; Console.WriteLine(d is 1); Console.WriteLine(d is > 0.5 and < 1.5);",
            "double d = 1; Console.WriteLine(d switch { < 0 => 1, >= 0 => 2, _ => 3 });",
            "int x = 2; switch (x) { case 1 or 2: Console.WriteLine(1); break; case > 5 when x < 10: break; case int k: Console.WriteLine(k); break; }",
            "int x = 2; switch (x) { case 1: case 2: break; default: break; case > 2: break; }",
            "int x = 1; var s = x switch { 1 => \"a\", _ => null }; Console.WriteLine(s);",
            "int x = 1; double d = x switch { 1 => 1, _ => 2.5 }; Console.WriteLine(d);",
            "int x = 1; var d = x switch { 1 => 1, _ => 2.5 }; Console.WriteLine(d);",
            "int x = 1; int? n = x switch { 1 => 1, _ => null }; Console.WriteLine(n);",
            "string? s = \"a\"; Console.WriteLine(s switch { null => 0, \"a\" => 1, _ => 2 });",
            "string? s = \"a\"; if (s != null) Console.WriteLine(s switch { \"a\" => 1, string t => t.Length });",
            "string s = \"a\"; Console.WriteLine(s switch { \"a\" => 1, _ => 2 });",
            "string s = \"a\"; Console.WriteLine(s switch { \"a\" => 1, string t when t.Length > 3 => 2, string t => t.Length });",
            "int x = 1; while (x is > 0 and < 5) x++; Console.WriteLine(x);",
            "int x = 1; Func<int, bool> f = v => v is > 0; Console.WriteLine(f(x));",
            "int? n = 1; Func<int> f = () => n is int k ? k : 0; Console.WriteLine(f());",
            "int? n = 1; if (n is int k) { Func<int> f = () => k; Console.WriteLine(f()); }",
            "int x = 1; Console.WriteLine(x switch { 1 => x switch { 1 => \"a\", _ => \"b\" }, _ => \"c\" });",
            "int x = 1; Console.WriteLine(-x switch { -1 => 1, _ => 2 });",
            "int x = 1; Console.WriteLine(x switch { 1 => 2, _ => 3 } + 1);",
            "int x = 1; switch (x) { case int k when k > 0: Console.WriteLine(k); break; case int k: Console.WriteLine(-k); break; }",
            "dynamic d = 1; if (d is int n) Console.WriteLine(n + 1);",
            "dynamic d = \"a\"; Console.WriteLine(d is string); Console.WriteLine(d is null);",
            "mob: void F(Entity? e) { if (e is Mob m) Console.WriteLine(m.Health); } @@ F(mob);",
            "mob: void F(Entity e) { Console.WriteLine(e switch { Player p => 1, Mob m => 2, _ => 3 }); } @@ F(mob);",
            "mob: void F(Entity? e) { Console.WriteLine(e switch { null => 0, Player => 1, Entity => 2 }); } @@ F(mob);",
            "mob: void F(Entity e) { if (e is Player p) Console.WriteLine(p.Type); } @@ F(mob);",
            "mob: void F(Entity e) { switch (e) { case Mob m: Console.WriteLine(m.Health); break; case Player: break; default: break; } } @@ F(mob);",
            "mob: @@ Console.WriteLine(mob is Entity);",
            "mob: @@ Console.WriteLine(mob is not null);",
            // PC-6c: LINQ（B4.11）
            "List<int> xs = [1]; Console.WriteLine(xs.Count());",
            "List<int> xs = [1]; Console.WriteLine(xs.Count(x => x > 0) + xs.Count);",
            "int[] a = [3, 1]; foreach (var x in a.Where(x => x > 1).OrderBy(x => x)) Console.WriteLine(x);",
            "List<string> s = [\"a\"]; string? f = s.FirstOrDefault(); Console.WriteLine(f);",
            "List<string> s = [\"a\"]; string f = s.FirstOrDefault(\"none\"); Console.WriteLine(f);",
            "int[] a = [1]; Console.WriteLine(a.FirstOrDefault(x => x > 5, -1) + a.LastOrDefault(0) + a.SingleOrDefault(x => x > 0, 0));",
            "List<int?> n = [1, null]; int? m = n.Max(); double? v = n.Average(); int? s = n.Sum(); Console.WriteLine(m); Console.WriteLine(s);",
            "List<Pos> ps = []; int s = ps.Sum(p => p.X); double a = ps.Average(p => p.Y * 1.0); int? m = ps.Min(p => p.X > 0 ? p.Z : null); Console.WriteLine(s + a);",
            "IOrderedEnumerable<int> o = new List<int>().OrderBy(x => x).ThenByDescending(x => -x); Console.WriteLine(o.Count());",
            "Dictionary<string, int> d = new(); List<string> top = d.Keys.OrderBy(k => d[k]).Take(3).ToList(); Console.WriteLine(d.Values.Sum());",
            "List<int> xs = []; xs.AddRange(xs.Where(x => x > 0).Select(x => x * 2)); var c = new List<int>(xs.Skip(1)); Console.WriteLine(c.Count);",
            "Direction[] ds = [Direction.Up]; Direction m = ds.Max(); bool b = new List<bool>().Min(); Console.WriteLine(m);",
            "string[] s = [\"a\"]; Dictionary<string, int> d = s.ToDictionary(x => x, x => x.Length); Dictionary<int, string> e = s.ToDictionary(x => x.Length);",
            "List<Pos> ps = []; IEnumerable<int> xs = ps.Select(p => p.X).Distinct().Reverse(); Console.WriteLine(string.Join(\",\", xs));",
            "string[] s = [\"b\", \"a\"]; string? m = s.Min(); string? n = s.Max(x => x + \"!\"); Console.WriteLine(m + n);",
            "int[] a = [1, 2]; int[] b = a.Reverse().ToArray(); List<int> l = [1]; l.Reverse(); Console.WriteLine(b.Length);",
            "int[] a = [1, 2]; bool x = a.Any() && a.All(v => v > 0) && a.Contains(2); Console.WriteLine(x);",
            "int[] a = [1, 2]; Console.WriteLine(a.First() + a.Last(x => x < 2) + a.Single(x => x > 1) + a.Skip(1).First());",
            "List<int> a = [2, 1]; Func<Func<int, bool>, IEnumerable<int>> f = a.Where; Console.WriteLine(f(x => x > 1).Count());",
            "mob: @@ List<Entity> es = [mob]; Console.WriteLine(es.Count(e => e is Mob) + es.Where(e => e is Mob).Count());",
            // PC-6d: 自分で書く record と with
            "record W(int X, int Y); @@ W w = new W(1, 2); Console.WriteLine(w); Console.WriteLine(w.X + w.Y);",
            "Pos p = new Pos(1, 2, 3); var q = p with { X = 5 }; Console.WriteLine(q == p);",
            "record W(int X, int Y); @@ W w = new(1, 2); W v = w with { X = 3, }; W u = w with { }; Console.WriteLine(v == u);",
            "record W(int X, int Y = 2); @@ W w = new(1); W v = new W(Y: 5, X: 1); W u = new(X: 1); Console.WriteLine(w != v || u == w);",
            "record W(int X) { public int Twice() => X * 2; public W Next() { return this_(); } W this_() => new W(X + 1); } @@ Console.WriteLine(new W(1).Next().Twice());",
            "record W(int X) { public bool Same(W o) => o.X == X && o.Hidden() == Hidden(); int Hidden() => X; } @@ Console.WriteLine(new W(1).Same(new W(1)));",
            "record N(int V, N? Next) { public int Sum() => V + (Next != null ? Next.Sum() : 0); } @@ Console.WriteLine(new N(1, new N(2, null)).Sum());",
            "record N(int V, N? Next) { public int Sum() { if (Next == null) return V; return V + Next.Sum(); } } @@ Console.WriteLine(new N(1, null).Sum());",
            "record N(int V, N? Next) { public Func<int> F() { if (Next != null) return () => Next.V; return () => V; } } @@ Console.WriteLine(new N(1, null).F()());",
            "record A(B? Other); record B(A? Other); @@ A a = new A(new B(null)); Console.WriteLine(a.Other?.Other == null);",
            "enum State { Idle, Busy } record Order(State State, string Item) { public bool Waiting() => State == State.Idle; public string S() => State.ToString(); } @@ Console.WriteLine(new Order(State.Idle, \"a\").Waiting());",
            "enum State { Idle, Busy } record Order(State State) { public State Next() => State switch { State.Idle => State.Busy, _ => State.Idle }; } @@ Console.WriteLine(new Order(State.Idle).Next());",
            "enum State { Idle } record Order(State State = State.Idle); @@ Console.WriteLine(new Order());",
            "record W(int X) { public int F(int X) => X; public int G() { int y = X; { int z = X; y += z; } return y; } } @@ Console.WriteLine(new W(1).F(2) + new W(1).G());",
            "int n = 1; record W(int n) { public int Get() => n; } @@ Console.WriteLine(new W(5).Get() + n);",
            "const int K = 3; static int Sq(int v) => v * v; record W(int X = K) { public int Get() => Sq(X) + K + Math.Abs(X); public void Show() { Console.WriteLine(X); } } @@ new W().Show(); Console.WriteLine(new W(2).Get());",
            "record W(int X); W? last; W first = new W(1); @@ last = first; Console.WriteLine(last?.X); if (last != null) Console.WriteLine(last.X);",
            "public record W(int X); internal record V(W Inner); internal record U(V Inner, W Outer); record T(U Inner); public W Get(W w) => w; @@ Console.WriteLine(Get(new W(1)));",
            "record W(int X); @@ W w = new W(1); string s = \"a\" + w + w.ToString(); Console.WriteLine($\"{w}{s}{w with { X = 2 }}\");",
            "record W(int X); @@ List<W> l = [new W(1), new(2)]; Console.WriteLine(l.Contains(new W(1))); Console.WriteLine(l.Where(w => w.X > 1).Select(w => w with { X = 0 }).Distinct().Count());",
            "record W(int X); @@ List<W> l = [new W(1)]; W[] a = [new W(2)]; Console.WriteLine(string.Join(\", \", l)); Console.WriteLine(string.Join(\", \", a));",
            "record W(int X); @@ W? w = null; if (w is W v) Console.WriteLine(v.X); Console.WriteLine(w switch { null => 0, W k => k.X });",
            "record W(int X); @@ W w = new W(1); Console.WriteLine(w with { X = 3 } == new W(3)); Console.WriteLine((w with { X = 2 }).X); int r = w with { X = 1 } switch { W v when v.X > 0 => 1, _ => 2 };",
            "record W(double A, double? B, string? C, int[] D, List<int> E, Dictionary<string, int> F, Func<int, int> G); @@ W w = new W(1, null, null, [1], [], new(), x => x + 1); Console.WriteLine(w.G(1) + w.D[0]); W v = w with { A = 2, B = 1, D = [2, 3] };",
            "record E(); @@ Console.WriteLine(new E() == new E()); Console.WriteLine(new E() with { });",
            "record W(int X) { } @@ Console.WriteLine(new W(1));",
            "record W(int X) { }; @@ Console.WriteLine(new W(1));",
            "record W(int X) { public void Set(List<int> l) { l.Add(X); Action a = () => l.Add(X); a(); } } @@ List<int> l = []; new W(1).Set(l); Console.WriteLine(l.Count);",
            "record W(int X) { public int Add(int a, int b = 2) => X + a - b; } @@ W? w = new W(1); Console.WriteLine(w.Add(b: 1, a: 5) + w.Add(1)); Console.WriteLine(w?.Add(1));",
            "record W(int X); W Make(int x = 1) => new(x); W field = new(3); @@ Console.WriteLine(Make().X + Make(x: 2).X + field.X);",
            "record W(int with) { public W F() => new W(1) with { with = 2 }; } @@ int with = 1; Console.WriteLine(new W(with).F());",
            "record W(int X); @@ W w = new W(1); var o = w; o = o with { X = o.X + 1 }; Console.WriteLine(o != w);",
            "record Task2(string Name, int Pri); @@ List<Task2> ts = [new(\"a\", 2), new(\"b\", 1)]; foreach (var t in ts.OrderBy(t => t.Pri)) Console.WriteLine(t.Name); Console.WriteLine(ts.FirstOrDefault(t => t.Pri > 5)?.Name);",
            "record W(int X); @@ Console.WriteLine(null == new W(1)); W? a = null; Console.WriteLine(a == new W(1));",
            "record W(int X) { public int Dist(W o) { int D(int a, int b) => a > b ? a - b : b - a; return D(X, o.X); } } @@ Func<W, int> f = w => w.Dist(new W(3)); Console.WriteLine(f(new W(1)));",
            "record W(int X); @@ dynamic d = new W(1); Console.WriteLine(d.X);",
            "const int X = 1; record W(int X, int Y = X); @@ Console.WriteLine(new W(5));",
            "double z = 0.0; double n = z / z; Console.WriteLine(n == n);",
            "record W(int X); async Task<W> Get() { await Wait(1); return new W(1); } async Task Run() { W w = await Get() with { X = 2 }; Console.WriteLine(w); } @@ Run();",
            "record W(int X) { public async Task<int> Late(Task<int> t) { int v = await t; return v + X; } } async Task<int> One() { await Wait(1); return 1; } async Task Run() { Console.WriteLine(await new W(1).Late(One())); } @@ Run();",
            "int a = K; const int K = L + 1; const int L = 2; @@ Console.WriteLine(a);");

    static final List<String> BOTH_REJECT = List.of(
            "int x = 2147483647 + 1;",
            "int x = 1 / 0;",
            "int x; Console.WriteLine(x);",
            "int x = 1; int x = 2;",
            "return 1;",
            "switch (1) { case 1: Console.WriteLine(1); case 2: break; }",
            "if (true) int y = 1;",
            "Console.WriteLine(1 == \"a\");",
            "int i = 1.5;",
            "bool b = 1;",
            "{ int a = 1; } int a = 2;",
            "for (int i = 0; i < 3; i++) { } Console.WriteLine(i);",
            "const int c = 1; c = 2;",
            "List<int> l = [1]; foreach (var v in l) v = 2;",
            "int F(bool b) { if (b) return 1; } Console.WriteLine(F(true));",
            "int x = 1; x;",
            "await Wait(1);",
            "int? n = null; int m = n;",
            "double d = 1; int k = d;",
            "int[] arr = [1, 2]; arr.Length = 3;",
            "var q = new Pos(1, 2);",
            "int x = 0; x += 1.5;",
            "int x = 0; x = x + 1.5;",
            "int x = 1; if (x = 2) { }",
            "string s = null; Console.WriteLine(s.Length);",
            "Console.WriteLine(-2147483648 / -1);",
            "var xs = new List<int>(); xs.Add(\"a\");",
            "Func<int> f = () => { };",
            "Action a = () => 1;",
            "void G() { return 1; }",
            "Console.WriteLine(1e400);",
            "int x = 3000000000;",
            "int x = 1; switch (x) { case 1: break; case 1: break; }",
            "if (1) { }",
            "const int A = 2147483647; int x = A + 1;",
            "const int A = 1; const int B = A - 1; int x = 5 / B;",
            "int x = (int)1e20;",
            "int x = (int)(0.0 / 0);",
            "int x = 65536 * 65536;",
            "int x = -(-2147483648);",
            "const int A = 1; int x = 1; switch (x) { case A: break; case 1: break; }",
            "string s = \"a\"; switch (s) { case \"a\": break; case \"a\": break; }",
            "double d = 1; switch (d) { case 1: break; case 1.0: break; }",
            "string? s = null; switch (s) { case null: break; case null: break; }",
            "while (true) int y = 1;",
            "for (;;) var y = 1;",
            "if (true) { } else int y = 1;",
            "if (true) void L() { }",
            "List<int> l = [1]; foreach (var v in l) v++;",
            "List<int> l = [1]; foreach (int v in l) { v += 1; }",
            "Action a = () => { int q = 1; { int q = 2; } };",
            // PC-6a: enum
            "enum E { A, B } @@ E e = 1;",
            "enum E { A, B } @@ int i = E.A;",
            "enum E { A, B } @@ E e = E.C;",
            "enum E { A, B } enum F { A } @@ E e = F.A;",
            "enum E { A, B } @@ Console.WriteLine(E.A == 1);",
            "enum E { A, B } enum F { A } @@ Console.WriteLine(E.A == F.A);",
            "enum E { A, A } @@",
            "enum E { A } @@ var x = E;",
            "enum E { A } @@ Console.WriteLine(E);",
            "enum E { A } @@ E.A = E.A;",
            "enum E { A } @@ enum F { B }",
            "enum E { A } public E Get() { return E.A; } @@ Get();",
            "enum E { A } public E Field; @@",
            "enum E { A } public void F(E e) { } @@",
            "internal enum E { A } public List<E> Get() { return []; } @@ Get();",
            "enum E { A = 1.5 } @@",
            "enum E { A = \"x\" } @@",
            "enum E { A = 2147483647, B } @@",
            "enum E { A } @@ E e = E.A; Console.WriteLine(e.Length);",
            "enum E { A } @@ E e = (E)\"A\";",
            "enum E { A } @@ Console.WriteLine(E.A < 1);",
            "enum E { A } @@ Direction d = E.A;",
            "@@ Direction d = 0 + 1;",
            "Func<int, int> f = x => x; Console.WriteLine((f)(1));",
            "enum E { A } @@ E e = (E)-1;",
            "@@ Console.WriteLine(Direction.up);",
            // PC-6b: パターンと switch 式
            "int x = 1; Console.WriteLine(x is > 5 and < 3);",
            "int x = 1; Console.WriteLine(x switch { > 0 => 1, 1 => 2, _ => 3 });",
            "int x = 1; Console.WriteLine(x switch { _ => 1, 2 => 2 });",
            "int x = 1; switch (x) { case > 0: break; case 1: break; }",
            "int x = 1; switch (x) { case 1: break; case 1: break; }",
            "int x = 1; Console.WriteLine(x is _);",
            "int x = 1; switch (x) { case _: break; }",
            "int? n = null; Console.WriteLine(n switch { 1 => 1, int => 2 });",
            "int? n = 1; n = null; Console.WriteLine(n switch { 1 => 1, int => 2 });",
            "string? s = null; Console.WriteLine(s switch { \"a\" => 1, string t => 2 });",
            "int x = 1; Console.WriteLine(x is null);",
            "int x = 1; Console.WriteLine(x is 1.5);",
            "int x = 1; Console.WriteLine(x is \"a\");",
            "string s = \"a\"; Console.WriteLine(s is > \"a\");",
            "bool b = true; Console.WriteLine(b is > false);",
            "int x = 1; int y = 2; Console.WriteLine(x is y);",
            "int x = 1; Console.WriteLine(x is 1 or int k);",
            "string? s = null; Console.WriteLine(s switch { not string t => 1, _ => 2 });",
            "int? n = 1; if (n is int k) { } Console.WriteLine(k);",
            "int? n = 1; if (n is int k) { } int k = 2;",
            "int? n = 1; while (n is int k) { n = null; } Console.WriteLine(k);",
            "int x = 1; switch (x) { case int k when k > 0: case 5: Console.WriteLine(k); break; }",
            "int x = 1; var r = x switch { 1 => \"a\", 2 => 3, _ => \"c\" };",
            "int x = 1; var r = x switch { 1 => 1, _ => null };",
            "int x = 1; switch (x) { case 1 when 5: break; }",
            "enum E { A } enum F { B } @@ E e = E.A; Console.WriteLine(e is F.B);",
            "mob: void F(Entity? e) { Console.WriteLine(e switch { Player => 1, Entity => 2 }); } @@ F(mob);",
            "mob: void F(Entity e) { Console.WriteLine(e switch { Entity => 1, Mob => 2 }); } @@ F(mob);",
            "mob: void F(Player p) { Console.WriteLine(p is Mob m); } @@",
            // PC-6c: LINQ
            "int[] a = [1]; var o = a.ThenBy(x => x);",
            "int[] a = [1]; IOrderedEnumerable<int> o = a.Where(x => x > 0);",
            "int[] a = [1]; int[] b = a.Where(x => x > 0);",
            "List<int> xs = []; Console.WriteLine(xs.Count(x => x));",
            "string[] s = []; Console.WriteLine(s.Sum());",
            "int[] a = []; int m = a.Average();",
            "List<string> s = []; string f = s.FirstOrDefault();",
            "string[] s = []; string m = s.Min();",
            "int[] a = []; var q = a.Select(x => x).Reverse(); q.Add(1);",
            "List<int> l = [1]; var r = l.Reverse();",
            "int[] a = []; Console.WriteLine(a.Sum(x => x.Length));",
            "List<int> xs = [1]; Console.WriteLine(xs.Where(x => x > 0).Count);",
            // PC-6d: 自分で書く record と with
            "record W(int X, int Y); @@ W w = new W(1);",
            "record W(int X, int Y); @@ W w = new W(1, 2, 3);",
            "record W(int X, int Y); @@ W w = new W(X: 1, Z: 2);",
            "record W(int X); @@ W w = new W(\"a\");",
            "record W(int X); @@ W w = new W(1); w.X = 2;",
            "record W(int X); @@ W w = new W(1); w.X++;",
            "record W(int X) { public void F() { X = 1; } } @@",
            "record W(int X); @@ W w = new W(1) with { Z = 1 };",
            "record W(int X); @@ W w = new W(1) with { X = \"a\" };",
            "record W(int X); @@ W w = new W(1) with { X = 1, X = 2 };",
            "record W(int X); @@ W? w = null; W v = w with { X = 1 };",
            "int x = 1; var y = x with { X = 1 };",
            "string s = \"a\"; var y = s with { Length = 1 };",
            "record W(int X); record V(int X); @@ W w = new V(1);",
            "record W(int X); record V(int X); @@ Console.WriteLine(new W(1) == new V(1));",
            "record W(int X) { int F() => X; } @@ Console.WriteLine(new W(1).F());",
            "record W(int X) { protected int F() => X; } @@ Console.WriteLine(new W(1).F());",
            "int n = 1; record W(int X) { public int F() => n; } @@",
            "int G() => 1; record W(int X) { public int F() => G(); } @@",
            "record W(int X) { public int F() => Y; } @@",
            "record W(int X); @@ Console.WriteLine(W);",
            "record W(int X); @@ var w = W;",
            "record W(int X); @@ Console.WriteLine(W.X);",
            "record W(int X) { public int X() => 1; } @@",
            "record W(int X) { public int W() => 1; } @@",
            "record W(int W); @@",
            "record W(int X, int X); @@",
            "record W(int X = 1, int Y); @@",
            "int n = 1; record W(int X = n); @@",
            "record W(int X, int Y = X); @@",
            "record W(int X = \"a\"); @@",
            "record W(int X); record W(int Y); @@",
            "enum W { A } record W(int Y); @@",
            "record W(int X); int W() => 1; @@",
            "record W(Nope X); @@",
            "record W(void X); @@",
            "record W(int X); public W Get() => new W(1); @@",
            "record W(int X); public void F(W w) { } @@",
            "record W(int X); public List<W> Field = []; @@",
            "enum E { A } public record W(E X); @@",
            "internal record W(int X); public record V(W? Inner); @@",
            "@@ record W(int X);",
            "record W(int X) { public int F() { } } @@",
            "record W(int X) { public int F() => 1; public int F() => 2; } @@",
            "record W(int X); @@ W w = null;",
            "record W(int X); W w; @@",
            "record W(int X); @@ W? w = null; Console.WriteLine(w.X);",
            "record N(int V, N? Next) { public int Sum() => V + Next.Sum(); } @@",
            "record W(int X); @@ Console.WriteLine(new W(1).Y);",
            "record W(int X); @@ Console.WriteLine(new W(1).Go());",
            "record W(int X); @@ W w = new W(1); Console.WriteLine(w[\"X\"]);",
            "Pos p = new Pos(1, 2, 3); Console.WriteLine(p[\"X\"]);",
            "record W(int X); @@ W w = new W(1); w with { X = 1 };",
            "record W(int X); @@ const W K = new W(1);",
            "record W(int X); @@ W w = new W(1); int i = w;",
            "record W(int X); @@ Console.WriteLine(new W(1) < new W(2));",
            "record W(int X); @@ Console.WriteLine(new W(1) + 1);",
            "record W(int X); @@ foreach (var x in new W(1)) { }",
            "record W(int X); @@ W w = new();",
            "record W(int X); @@ var w = new(1);",
            "record W(int X); @@ W w = new W(1) with { X };",
            "record W(int X); @@ W w = new W { X = 1 };",
            "record W; @@ W w = new W(1);",
            "record W(int X) { public override int F() => 1; } @@",
            "record W(int X); @@ W w = new W(1); w.ToString() = \"a\";",
            "enum State { Idle } record Order(State State) { public bool F() => State.Idle == State.Nope; } @@",
            "const int A = B; const int B = A; @@",
            "const int A = A + 1; @@",
            "record W(int X) { public async Task Late() { await Wait(1); } } @@",
            "const int A = 1 / B; const int B = 0; @@",
            "protected record W(V X); internal record V(int Y); @@",
            "record W(int X) { if (X > 0) { } } @@");

    static final List<String> SUBSET = List.of(
            "long l = 1; Console.WriteLine(l);",
            "Pos p = new Pos(1, 2, 3) { X = 5 };",
            "Console.WriteLine($\"{1.5:F2}\");",
            "byte b = 1;",
            "char c = 'a';",
            "string s = \"a\"; Console.WriteLine(s[0]);",
            "object o = 1; Console.WriteLine(o);",
            "var t = (1, 2);",
            "int x = int.MaxValue;",
            "uint u = 1;",
            "float f = 1.5f;",
            "Console.WriteLine(1.5m);",
            "Console.WriteLine(@\"a\\b\");",
            "Console.WriteLine(\"\"\"raw\"\"\");",
            "List<int> l = [1, 2]; Console.WriteLine(l[^1]);",
            "List<int> l = [1, 2]; Console.WriteLine(l[0..1]);",
            "label: Console.WriteLine(1);",
            "try { } catch { }",
            "throw new Exception(\"x\");",
            "int x = default;",
            "var x = default(int);",
            "Console.WriteLine(nameof(Console));",
            "int? n = 1; Console.WriteLine(n.Value);",
            "string? s = null; Console.WriteLine(s!.Length);",
            "Console.WriteLine(int.Parse(\"1\"));",
            // PC-6a: enum の範囲の外（C# では書ける。B4.9）
            "enum E { A } ## @@ E e = E.A;",
            "enum E : byte { A } @@",
            "enum E { A } @@ E e = 0;",
            "enum E { A } @@ Console.WriteLine(E.A == 0);",
            "enum E { A, B } @@ E e = E.A; e++;",
            "enum E { A, B } @@ Console.WriteLine(E.A + 1);",
            "enum E { A, B } @@ Console.WriteLine(E.B - E.A);",
            "enum E { A } @@ E e = (E)1.5;",
            "enum E { A } enum F { B } @@ F f = (F)E.A;",
            "enum E { A = 1, B = 1 } @@",
            "enum E { A, B = A } @@",
            "const int K = 1; enum E { A = K } @@",
            "enum Direction { A } @@",
            "[Flags] enum E { A = 1, B = 2 } @@ Console.WriteLine(E.A | E.B);",
            "enum E { A } @@ Console.WriteLine(Enum.GetValues<E>().Length);",
            "enum E { A } @@ Console.WriteLine(E.A.HasFlag(E.A));",
            "enum E { A } @@ dynamic d = E.A;",
            "@@ Console.WriteLine(Json.Stringify(Direction.Up));",
            // PC-6b: パターンの範囲の外（B2.7）
            "string? s = null; Console.WriteLine(s is { Length: 1 });",
            "int x = 1; Console.WriteLine(x is var y);",
            "List<int> l = [1]; Console.WriteLine(l is [1]);",
            "int x = 1; Console.WriteLine(x is 1 or _);",
            "enum E { A } @@ E e = E.A; Console.WriteLine(e is 0);",
            "double d = 1; Console.WriteLine(d is 0.0 / 0.0);",
            "int? n = 1; if (n is int k) { int G() => k; Console.WriteLine(G()); }",
            "dynamic d = 1; Console.WriteLine(d is 1);",
            // PC-6b: C# は警告（と実行時の例外）で済ませるが、Lunex は警告を持たないので誤りにする（B4.10）
            "int x = 1; Console.WriteLine(x switch { 1 => 1 });",
            "double d = 1; Console.WriteLine(d switch { < 0 => 1, >= 0 => 2 });",
            "enum E { A, B } @@ E e = E.A; Console.WriteLine(e switch { E.A => 1, E.B => 2 });",
            "int x = 1; Console.WriteLine(x switch { _ when x > 0 => 1 });",
            "string s = \"a\"; Console.WriteLine(s is int);",
            "int x = 1; Console.WriteLine(x is double);",
            "mob: void F(Entity e) { Console.WriteLine(e is int); } @@ F(mob);",
            "mob: void F(Player p) { Console.WriteLine(p is Mob); } @@",
            // PC-6c: 値の型の …OrDefault()（C# は 0・false を返す。Lunex は既定値を渡す形だけ）、大小を比べられない型（C# は実行時の例外）、
            // 鍵にできない型の ToDictionary、範囲の外の LINQ（GroupBy・Join・SelectMany・Aggregate・問い合わせの書き方など。B2.7）
            "int[] a = [1]; Console.WriteLine(a.FirstOrDefault());",
            "List<int> a = [1]; Console.WriteLine(a.LastOrDefault(x => x > 0));",
            "bool[] a = [true]; Console.WriteLine(a.SingleOrDefault());",
            "List<Pos> ps = []; Console.WriteLine(ps.OrderBy(p => p).Count());",
            "List<Pos> ps = [new Pos(1, 2, 3)]; Console.WriteLine(ps.Max());",
            "List<Pos> ps = []; Console.WriteLine(ps.Min(p => p));",
            "List<int> xs = []; Console.WriteLine(xs.OrderBy(x => new List<int>()).Count());",
            "List<Pos> ps = []; var d = ps.ToDictionary(p => p);",
            "int[] a = [1]; Console.WriteLine(a.Aggregate((x, y) => x + y));",
            "int[] a = [1]; Console.WriteLine(a.GroupBy(x => x).Count());",
            "int[] a = [1]; Console.WriteLine(a.SelectMany(x => new List<int>()).Count());",
            "int[] a = [1]; Console.WriteLine(a.ElementAt(0));",
            "int[] a = [1]; Console.WriteLine(a.Select((x, i) => x + i).Sum());",
            "int[] a = [1]; var q = from x in a select x;",
            "int[] a = [1]; Console.WriteLine(a.MaxBy(x => x));",
            "int[] a = [1]; Console.WriteLine(a.Sum(x => (long)x));",
            "double[] a = [1.5]; Func<double> f = a.Sum; Console.WriteLine(f());",
            "int[] a = [2, 1]; Func<IEnumerable<int>> f = a.Reverse; Console.WriteLine(f().Count());",
            // PC-6d: record の範囲の外（B2.7・B4.12）
            "Pos p = new Pos(1, 2, 3) with { X = 1 }; Console.WriteLine(p is { X: 1 });",
            "record W(int X); ## @@ W w = new W(1);",
            "record struct W(int X); @@ W w = new W(1);",
            "readonly record struct W(int X); @@ W w = new W(1);",
            "record class W(int X); @@ W w = new W(1);",
            "sealed record W(int X); @@ W w = new W(1);",
            "abstract record W(int X); @@",
            "record W(int X); record V(int X, int Y) : W(X); @@ W w = new V(1, 2);",
            "record W<T>(T X); @@ W<int> w = new W<int>(1);",
            "record W { public int X { get; init; } } @@ W w = new W();",
            "record W; @@ W w = new W();",
            "record W(int X) { public int Y { get; init; } } @@",
            "record W(int X) { public int Y => X; } @@",
            "record W(int X) { public int Y = 1; } @@",
            "record W(int X) { const int K = 1; public int F() => K; } @@",
            "record W(int X) { enum E { A } } @@",
            "record W(int X) { record V(int Y); } @@",
            "record W(int X) { public static W Zero() => new W(0); } @@ Console.WriteLine(W.Zero());",
            "record W(int X) { public override string ToString() => \"w\"; } @@",
            "record W(int X) { public int F(int a) => a; public int F(string a) => 1; } @@",
            "record W(int X) { public int F() => this.X; } @@",
            "record W(int X) { public W F() => this with { X = 2 }; } @@",
            "record W(int X, int Y); @@ var (x, y) = new W(1, 2);",
            "record W(int X, int Y); @@ Console.WriteLine(new W(1, 2) is { X: 1 });",
            "record W(int X, int Y); @@ Console.WriteLine(new W(1, 2) is (1, 2));",
            "record W(int X); @@ Dictionary<W, int> d = new(); d[new W(1)] = 1;",
            "record W(int X); @@ List<W> l = []; var o = l.OrderBy(w => w).Count();",
            "record W(int X); @@ Console.WriteLine(new W(1).Equals(new W(1)));",
            "record W(int X); @@ Console.WriteLine(new W(1).GetHashCode());",
            "record W(int X); @@ Console.WriteLine(new W(1) { X = 2 });",
            "record W(int X) { public int F() => X; } @@ Func<int> f = new W(1).F; Console.WriteLine(f());",
            "record W(int X) { public int F() => X; public Func<int> G() => F; } @@",
            "record W(int[] X); @@ Console.WriteLine(new W([1]));",
            "record W(int X); @@ object o = new W(1);",
            "record Pos(int A); @@ Pos p = new Pos(1);",
            "record HttpResponse(int A); @@",
            "record W(int X) { public string F() => ToString(); } @@",
            "record List(int A); @@",
            "[Serializable] record W(int X); @@",
            "record W(params int[] X); @@",
            "enum E { A } record W(E X); @@ dynamic d = new W(E.A);",
            "record W(int X); W? cached; @@ if (cached != null && cached.X > 0) { } W w = new W(1); dynamic d = w; W v = d; string s = $\"{v,5}\";",
            "record W(int X, W? N); @@ W w = new W(1, null); if (w.N != null) Console.WriteLine(w.N.X);",
            "record W(int X); private protected record V(int X); @@");

    @Test
    void lunexAndCSharpAgree() throws IOException {
        Assumptions.assumeTrue(DotNet.available(), "dotnet (.NET 10 SDK) がない");
        ScriptLedger ledger = ScriptLedger.fromRegistries();
        Declarations decls = ledger.declarations(ledger.full(HostKind.MACHINE));
        Declarations mobDecls = ledger.declarations(ledger.full(HostKind.MOB));
        Map<String, String> common = new LinkedHashMap<>();
        common.put("GlobalUsings.cs", "global using System;\nglobal using System.Collections.Generic;\nglobal using System.Linq;\n"
                + "global using System.Threading.Tasks;\n");
        common.put("LunexApi.cs", CSharpStubs.generate(ledger, ""));
        List<String> all = new ArrayList<>();
        all.addAll(BOTH_ACCEPT);
        all.addAll(BOTH_REJECT);
        all.addAll(SUBSET);
        Map<String, String> each = new LinkedHashMap<>();
        List<List<String>> lunex = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            String program = program(all.get(i));
            boolean mob = all.get(i).startsWith("mob:");
            HostKind host = mob ? HostKind.MOB : HostKind.MACHINE;
            each.put("S" + i + ".cs", "#nullable enable\nnamespace S" + i + "\n{\nusing " + CSharpStubs.namespaceOf(host) + ";\n"
                    + program + "}\n");
            List<String> codes = new ArrayList<>();
            for (Diagnostic d : LunexScript.analyze(program, mob ? mobDecls : decls).diagnostics()) if (d.isError()) codes.add(d.code().id());
            lunex.add(codes);
        }
        Map<String, Set<String>> csharp = DotNet.errorsPerFile(DotNet.workDir("agreement"), common, each);
        List<String> wrong = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            boolean lunexOk = lunex.get(i).isEmpty();
            boolean csOk = csharp.get("S" + i + ".cs").isEmpty();
            boolean expectLunex = i < BOTH_ACCEPT.size();
            boolean expectCs = i < BOTH_ACCEPT.size() || i >= BOTH_ACCEPT.size() + BOTH_REJECT.size();
            if (lunexOk != expectLunex || csOk != expectCs) {
                wrong.add(all.get(i) + "\n    Lunex: " + (lunexOk ? "通す" : lunex.get(i)) + "  C#: " + (csOk ? "通す" : csharp.get("S" + i + ".cs")));
            }
        }
        assertEquals(List.of(), wrong, "Lunex と C# の判断が表と違う");
    }

    /** 行をプログラムにする（{@code 外 ## メンバー @@ 本体}。印がなければ本体だけ）。 */
    static String program(String row) {
        boolean mob = row.startsWith("mob:");
        if (mob) row = row.substring(4).trim();
        String outer = "";
        String members = "";
        String body = row;
        int at = body.indexOf("@@");
        if (at >= 0) {
            members = body.substring(0, at).trim();
            body = body.substring(at + 2).trim();
            int hash = members.indexOf("##");
            if (hash >= 0) {
                outer = members.substring(0, hash).trim() + "\n";
                members = members.substring(hash + 2).trim();
            }
        }
        if (mob) {
            return outer + "public class Program : MobScript {\n" + (members.isEmpty() ? "" : members + "\n")
                    + "public override async Task Main(Mob mob) {\n" + body + "\n}\n}\n";
        }
        return outer + "public class Program : MachineScript {\n" + (members.isEmpty() ? "" : members + "\n")
                + "public override void Main() {\n" + body + "\n}\n}\n";
    }
}
