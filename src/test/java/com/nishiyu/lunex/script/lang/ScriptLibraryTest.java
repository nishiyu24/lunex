package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.run.Snapshot;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** 補助クラス（ほかのファイルの {@code public static class}。PC-7a）: 選び方・診断のファイル名・同一性・保存。C# との一致は照合の試験で確かめる。 */
class ScriptLibraryTest {

    /** .NET と出力を比べる例（{@link CSharpRunTest}。{@code ¦} の前が補助クラスのファイル）。 */
    static final List<String> RUN_CASES = List.of(
            // 計画書の終了条件: 2 ファイルの例（型・定数・既定値・名前付き引数・record・LINQ に渡すメソッド）
            """
            public static class Storage {
                public enum Kind { Ore, Food, Other }
                public record Slot(string Name, int Count, Kind Kind = Kind.Other) {
                    public bool Full() => Count >= Max;
                    public string Label() => $"{Name} x{Count}" + (Full() ? "!" : "");
                }
                public const int Max = 64;
                public const string Title = "棚";
                public static Kind Classify(string name) {
                    if (name.EndsWith("_ore")) return Kind.Ore;
                    return name switch { "bread" or "apple" => Kind.Food, _ => Kind.Other };
                }
                public static List<Slot> Sort(IEnumerable<Slot> slots, bool byCount = false) =>
                    byCount ? slots.OrderByDescending(s => s.Count).ToList() : slots.OrderBy(s => s.Name).ToList();
                public static bool IsOre(Slot s) => s.Kind == Kind.Ore;
            }
            ¦
            const int Limit = Storage.Max * 2;
            Storage.Kind last = Storage.Kind.Food;
            Storage.Slot Make(string name, int count) => new(name, count, Storage.Classify(name));
            @@
            List<Storage.Slot> all = [Make("iron_ore", 64), Make("bread", 3), new Storage.Slot("stone", 70), new Storage.Slot(Count: 1, Name: "coal_ore", Kind: Storage.Kind.Ore)];
            foreach (var s in Storage.Sort(all)) Console.WriteLine(s.Label() + " " + s);
            foreach (Storage.Slot s in Storage.Sort(byCount: true, slots: all)) Console.WriteLine($"{s.Name} {s.Kind} {(int)s.Kind}");
            Console.WriteLine(all.Count(Storage.IsOre));
            Console.WriteLine($"{Storage.Title} {Limit} {last} {last == Storage.Kind.Food}");
            Storage.Slot? found = all.FirstOrDefault(s => s.Kind is Storage.Kind.Food);
            if (found is Storage.Slot f) Console.WriteLine(f with { Count = Storage.Max });
            Console.WriteLine(all[2] == new Storage.Slot("stone", 70));
            Dictionary<Storage.Kind, int> sum = new();
            foreach (var s in all) sum[s.Kind] = (sum.ContainsKey(s.Kind) ? sum[s.Kind] : 0) + s.Count;
            foreach (var (k, n) in sum) Console.WriteLine($"{k}={n}");
            switch (Storage.Classify("apple")) { case Storage.Kind.Food: Console.WriteLine("food"); break; default: Console.WriteLine("?"); break; }
            Console.WriteLine(70 switch { Storage.Max => "=", > Storage.Max => ">", _ => "<" });
            """,
            // 互いに呼ぶ・互いの定数と型を使う 2 つの補助クラスと、同じ名前の型
            """
            public static class Even {
                public static bool Is(int n) => n == 0 || Odd.Is(n - 1);
                public const int A = Odd.B + 1;
                public record Node(int V, Odd.Node? Next) { public int Sum() => V + (Next == null ? 0 : Next.Sum()); }
            }
            ¦
            public static class Odd {
                public static bool Is(int n) => n != 0 && Even.Is(n - 1);
                public const int B = 10;
                public const int C = Even.A * 2;
                public record Node(int V, Even.Node? Next) { public int Sum() => V + (Next?.Sum() ?? 0); }
            }
            ¦
            record Node(int V); @@
            Console.WriteLine(Even.Is(41));
            Console.WriteLine(Odd.Is(41));
            Console.WriteLine($"{Even.A} {Odd.B} {Odd.C}");
            var n = new Even.Node(1, new Odd.Node(2, new Even.Node(3, null)));
            Console.WriteLine(n.Sum());
            Console.WriteLine(n);
            Console.WriteLine(new Node(1));
            """,
            // 待ち（Server.Wait）・例外・渡した関数・捕捉
            """
            public static class Steps {
                public static async Task<int> Count(int times, Func<int, Task> each) {
                    int done = 0;
                    try {
                        for (int i = 0; i < times; i++) {
                            await Server.Wait(2);
                            await each(i);
                            done++;
                        }
                    } catch (InvalidOperationException e) {
                        Console.WriteLine("止めた: " + e.Message);
                    } finally {
                        Console.WriteLine("片付け");
                    }
                    return done;
                }
                public static Func<int> Counter(int start) { int n = start; return () => n++; }
                public static void Fail(string why) { throw new InvalidOperationException(why); }
            }
            ¦
            async Task Go() {
                var next = Steps.Counter(5);
                int n = await Steps.Count(5, async i => {
                    await Wait(1);
                    Console.WriteLine($"{i} {next()}");
                    if (i == 2) Steps.Fail("3 回目");
                });
                Console.WriteLine(n);
                try { Steps.Fail("外"); } catch (Exception e) { Console.WriteLine(e.Message); }
            }
            @@
            Go();
            Console.WriteLine("先");
            """);

    private static final String MAIN = "public class Program : ComputerScript {\n    public override void Main() {\n        %s\n    }\n}\n";

    private static Source file(String name, String text) {
        return new Source(name, text);
    }

    private static LunexScript.Analysis analyze(String body, Source... files) {
        return LunexScript.analyze(file("startup.cs", MAIN.formatted(body)), List.of(files), ScriptRunner.DECLS);
    }

    private static List<String> where(LunexScript.Analysis a) {
        List<String> out = new ArrayList<>();
        for (Diagnostic d : a.diagnostics()) out.add(a.source().locate(d.span().start()) + " " + d.code().id());
        return out;
    }

    /** 診断と実行時の誤りは、どのファイルの何行目かを示す。 */
    @Test
    void errorsNameTheFile() {
        Source lib = file("Storage.cs", "using System;\n\npublic static class Storage {\n    public static int F() => \"x\";\n    public static int G() => 1;\n}\n");
        LunexScript.Analysis a = analyze("int n = Storage.F();\n        string s = Storage.G();", lib);
        assertEquals(List.of("4:20 type_mismatch", "Storage.cs:4:30 type_mismatch"), where(a));
        Diagnostic d = a.diagnostics().get(1);
        assertEquals("Storage.cs", a.source().fileAt(d.span().start()).name());
        assertEquals("startup.cs", a.source().fileAt(0).name());
        assertEquals("\"x\"", a.source().slice(d.span()));
        assertTrue(d.describe(a.source()).startsWith("Storage.cs:4:30 type_mismatch: "), d.describe(a.source()));

        Source broken = file("Storage.cs", "public static class Storage {\r\n    public static int F() { return 1 }\r\n}\r\n");
        assertEquals(List.of("Storage.cs:2:37 expected"), where(analyze("Storage.F();", broken)));

        Source div = file("Storage.cs", "public static class Storage {\n    public static int Div(int a, int b) {\n        return a / b;\n    }\n}\n");
        ScriptRunner r = ScriptRunner.start(MAIN.formatted("Console.WriteLine(Storage.Div(1, 0));"), List.of(div));
        r.ticks(2);
        assertEquals(1, r.reported.size());
        assertTrue(r.reported.get(0).describe(r.program.source()).startsWith("Storage.cs:3:"), r.reported.get(0).describe(r.program.source()));
        assertEquals("Storage.Div", r.reported.get(0).function());
    }

    /** 使わないファイル・プログラムのファイルは読まない。補助クラスが使う補助クラスは読む。 */
    @Test
    void onlyUsedFilesAreRead() {
        Source broken = file("Broken.cs", "public static class Broken { oops");
        Source program = file("Mine.cs", "public class Program : ComputerScript { public override void Main() { } }");
        Source a = file("lib/A.cs", "public static class A { public static int F() => B.G(); }");
        Source b = file("lib/B.cs", "public static class B { public static int G() => 1; }");
        assertEquals(List.of(), where(analyze("Console.WriteLine(1);", broken, program)));
        LunexScript.Analysis used = analyze("Console.WriteLine(A.F());", broken, program, b, a);
        assertEquals(List.of(), where(used));
        assertEquals(2, used.libraries().size());
        assertEquals(List.of("3:9 undeclared"), where(analyze("Mine.F();", program)), "プログラムは補助クラスにならない");
        assertEquals(List.of("3:27 undeclared"), where(analyze("Console.WriteLine(A.F());", b)), "ない補助クラス");
        assertFalse(where(analyze("Broken.F();", broken)).isEmpty(), "使えば誤りになる");
        assertTrue(where(analyze("Broken.F();", broken)).stream().allMatch(s -> s.startsWith("Broken.cs:")), "呼ぶ側に続きの誤りを出さない");
    }

    /** private の項目と型は、ほかのファイルから使えない（理由もそう出る）。 */
    @Test
    void privateMembersStayInside() {
        Source lib = file("Lib.cs", "public static class Lib { enum Q { A } static int G() => 1; const int Z = 1; public static int F() => (int)Q.A + G() + Z; }");
        for (String line : List.of("List<Lib.Q> q = new(); Console.WriteLine(q.Count);", "Console.WriteLine(Lib.G());", "Console.WriteLine(Lib.Z);", "Console.WriteLine(nameof(Lib.G));")) {
            assertEquals(List.of("inaccessible_member"), analyze(line, lib).diagnostics().stream().map(d -> d.code().id()).toList(), line);
        }
        assertEquals(List.of(), where(analyze("Console.WriteLine(Lib.F());", lib)));
    }

    /** 形の誤り（補助クラスだけの診断）。 */
    @Test
    void shapeErrors() {
        String[][] cases = {
                {"public class Lib { public static int F() => 1; }", "library_shape"},
                {"public static class Lib : ComputerScript { public static int F() => 1; }", "library_shape"},
                {"public static class Lab { public static int F() => 1; }", "library_name"},
                {"public static class Lib { public int F() => 1; }", "library_member"},
                {"public static class Lib { public static int N = 1; public static int F() => N; }", "library_member"},
                {"public static class Lib { public static readonly int N = 1; public static int F() => N; }", "library_member"},
                {"public static class Lib { public static int P => 1; public static int F() => P; }", "library_member"},
                {"public static class Lib { public static void Main() { } public static int F() => 1; }", "library_member"},
                {"public static class Lib { [Block(\"a\")] public static void Main() { } public static int F() => 1; }", "library_member"},
                {"public static class Lib { [Block(\"a\")] public const int N = 1; public static int F() => N; }", "attribute_place"},
                {"public static class Lib { public record R(int A) { [Block(\"a\")] public int G() => A; } public static int F() => 1; }", "attribute_place"},
                {"public static class Lib { [Block(\"a {m}\")] public static int F() => 1; }", "block_label_unknown"},
                {"public static class Lib { protected static int G() => 1; public static int F() => 1; }", "modifier_not_allowed"},
                {"public static class Lib { public static int F() { Wait(1); return 1; } }", "library_wait"},
                {"public static class Lib { static void H(int n) { } public static int F() { Ping += H; return 1; } }", "library_inherited"},
                {"public static class Lib { public static int F() { echo(\"a\"); return 1; } }", "library_inherited"},
                {"public static class Lib { public static int F() => 1; } public static class Lib2 { }", "multiple_classes"},
        };
        for (String[] c : cases) {
            LunexScript.Analysis a = analyze("Console.WriteLine(Lib.F());", file("Lib.cs", c[0]));
            assertEquals(List.of(c[1]), a.diagnostics().stream().map(d -> d.code().id()).toList(), c[0]);
            assertTrue(where(a).get(0).startsWith("Lib.cs:"), c[0]);
        }
        assertEquals(List.of("type_name_taken"), analyze("Http.F();", file("Http.cs", "public static class Http { public static void F() { } }"))
                .diagnostics().stream().map(d -> d.code().id()).filter(s -> !s.equals("unknown_property")).toList(), "API と同じ名前");
    }

    /** プログラムの ID: 使う補助クラスの中身で変わり、渡す順・コメント・使わないファイルでは変わらない。補助クラスのないプログラムの ID は前と同じ。 */
    @Test
    void identityFollowsTheUsedFiles() {
        String main = MAIN.formatted("Console.WriteLine(A.F() + B.G());");
        Source a = file("A.cs", "public static class A { public static int F() => 1; }");
        Source b = file("B.cs", "public static class B { public static int G() => 2; }");
        String id = ScriptRunner.compile(main, List.of(a, b)).id();
        assertEquals(id, ScriptRunner.compile(main, List.of(b, a)).id());
        assertEquals(id, ScriptRunner.compile(main, List.of(file("C.cs", "public static class C { }"), b, a)).id());
        assertEquals(id, ScriptRunner.compile(main, List.of(file("A.cs", "// コメント\npublic static class A {\n    public static int F() => 1;\n}\n"), b)).id());
        assertNotEquals(id, ScriptRunner.compile(main, List.of(file("A.cs", "public static class A { public static int F() => 3; }"), b)).id());
        String alone = MAIN.formatted("Console.WriteLine(1);");
        assertEquals(ScriptRunner.compile(alone).id(), ScriptRunner.compile(alone, List.of(a, b)).id());
    }

    /** 補助クラスの中で待っている途中・補助クラスの型の値を持ったまま保存し、続きから動く。中身が変われば戻さない。 */
    @Test
    void savingInsideAHelper() {
        String text = "public static class Work { public enum Kind { A, B } public record Job(string Name, Kind Kind); "
                + "public static async Task Run(Job job) { Console.WriteLine($\"始 {job}\"); await Server.Wait(3); Console.WriteLine($\"終 {job.Kind} {job is Job}\"); } }";
        String main = "public class Program : ComputerScript {\n    Work.Kind last = Work.Kind.B;\n    enum Kind { X }\n"
                + "    public override async Task Main() { await Work.Run(new Work.Job(\"掘る\", last)); Console.WriteLine(last == Work.Kind.B); Console.WriteLine(Kind.X); }\n}\n";
        ScriptRunner r = ScriptRunner.start(main, List.of(file("Work.cs", text)));
        r.ticks(2);
        assertEquals(List.of("始 Job { Name = 掘る, Kind = B }"), r.logs);
        byte[] saved = r.inst.save();
        r.saveAndRestore();
        r.ticks(5);
        assertEquals(List.of("始 Job { Name = 掘る, Kind = B }", "終 B True", "True", "X"), r.logs);
        assertEquals(List.of(), r.errorIds());
        CompiledProgram changed = ScriptRunner.compile(main, List.of(file("Work.cs", text.replace("Server.Wait(3)", "Server.Wait(4)"))));
        assertInstanceOf(Snapshot.Rejected.class, com.nishiyu.lunex.script.lang.run.ScriptInstance.restore(changed, r.natives, r, r.limits, saved));
    }

    /** 終わらない相互の呼び出しは、.NET ならスタックがあふれる所で実行時の誤りになり、検査もコンパイルも止まる。 */
    @Test
    void endlessMutualCallsStop() {
        Source a = file("A.cs", "public static class A { public static int F(int n) => B.G(n + 1); }");
        Source b = file("B.cs", "public static class B { public static int G(int n) => A.F(n + 1); }");
        ScriptRunner r = ScriptRunner.start(MAIN.formatted("Console.WriteLine(A.F(0));"), List.of(a, b));
        r.ticks(200);
        assertEquals(1, r.reported.size(), r.errorIds().toString());
        assertEquals(List.of(), r.logs);
    }

    /** 共有 AI: 条件の中では、値を読むだけの補助クラスのメソッドだけを呼べる（書き込むかは本体から決まる）。 */
    @Test
    void conditionsLookIntoHelpers() {
        String main = "public class Program : AiScript {\n    public override Node Main(Mob mob) => Bt.When(() => Lib.%s(mob), Bt.Behavior(\"a\"));\n}\n";
        Source lib = file("Lib.cs", "public static class Lib { public static bool Weak(Mob mob) => Deep(mob) < 5; private static double Deep(Mob mob) => mob.Health; "
                + "public static bool Loud(Mob mob) { Console.WriteLine(\"a\"); return true; } }");
        LunexScript.Analysis ok = LunexScript.analyze(Source.of(main.formatted("Weak")), List.of(lib), TestDeclarations.AI);
        assertEquals(List.of(), where(ok));
        LunexScript.Analysis bad = LunexScript.analyze(Source.of(main.formatted("Loud")), List.of(lib), TestDeclarations.AI);
        assertEquals(List.of("observer_call"), bad.diagnostics().stream().map(d -> d.code().id()).toList());
        // static の初期値からも、補助クラスを通した書き出しを見つける
        String init = "public class Program : ComputerScript {\n    static int n = Lib.F();\n    public override void Main() { Console.WriteLine(n); }\n}\n";
        LunexScript.Analysis effect = LunexScript.analyze(Source.of(init),
                List.of(file("Lib.cs", "public static class Lib { public static int F() { Console.WriteLine(1); return 1; } }")), ScriptRunner.DECLS);
        assertEquals(List.of("static_initializer_effect"), effect.diagnostics().stream().map(d -> d.code().id()).toList());
    }

    /** 書式化しても、補助クラスの型・呼び出しの書き方は変わらない（字句の間の空白だけがそろう）。 */
    @Test
    void formattingKeepsQualifiedNames() {
        String text = MAIN.formatted("Storage . Kind k=(Storage.Kind)1; List<Storage.Kind>? xs=null; Storage.P[] ps=[new Storage.P(1)]; "
                + "if (ps[0] is Storage.P p&&k is Storage.Kind.A or Storage.Kind.B) Storage.F(p); foreach (Storage.P? q in ps) { } a.b++;");
        String formatted = LunexScript.format(Source.of(text));
        assertEquals(MAIN.formatted(String.join("\n        ",
                "Storage.Kind k = (Storage.Kind)1;",
                "List<Storage.Kind>? xs = null;",
                "Storage.P[] ps = [new Storage.P(1)];",
                "if (ps[0] is Storage.P p && k is Storage.Kind.A or Storage.Kind.B) Storage.F(p);",
                "foreach (Storage.P? q in ps) {}",
                "a.b++;")), formatted);
        assertEquals(formatted, LunexScript.format(Source.of(formatted)));
    }

    /** つないだソースの位置: 行と列はファイルごと。改行の種類・最後の改行の有無によらない。 */
    @Test
    void joinedPositions() {
        Source a = file("a.cs", "x\r\ny");
        Source all = a.append(file("b.cs", "1\n22\r")).append(file("c.cs", "z"));
        assertEquals("2:1", all.locate(3));
        assertEquals("2:2", all.locate(4));
        assertEquals("b.cs:1:1", all.locate(5));
        assertEquals("b.cs:2:2", all.locate(8));
        assertEquals("c.cs:1:1", all.locate(all.lastStart()));
        assertEquals(all.lastStart() + 1, all.text().length());
        assertEquals(1, all.newlinesBetween(5, 7));
        assertEquals(3, all.offset(2, 1));
        Source big = file("Big.cs", "// " + "x".repeat(Parser.MAX_SOURCE_CHARS));
        LunexScript.Analysis tooLarge = analyze("Big.F();", big);
        assertEquals("Big.cs:1:1 source_too_large", where(tooLarge).get(0));
        assertTrue(tooLarge.diagnostics().get(0).message(Locale.JAPANESE).contains("大きすぎます"));
    }
}
