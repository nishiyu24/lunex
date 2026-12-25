package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.edit.BlockCaption;
import com.nishiyu.lunex.script.lang.edit.BlockRoots;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.Snapshot;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.types.Declarations;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * クラスのメンバー（{@code this}・プロパティ・static のフィールド・初期値での呼び出し。PC-6i。DESIGN_PLAN.md B §4.19）。
 * C# との照合は {@link CSharpAgreementTest}、実行結果の比べ合わせは {@link CSharpRunTest}。
 */
class ScriptMemberTest {

    private static final ScriptLedger LEDGER = ScriptLedger.fromRegistries();
    private static final Declarations COMPUTER = LedgerDeclarations.of(HostKind.COMPUTER);
    private static final Declarations AI = LedgerDeclarations.of(HostKind.AI);

    private static String program(String members, String body) {
        return "public class Program : ComputerScript {\n" + members + "\npublic override void Main() {\n" + body + "\n}\n}\n";
    }

    // ==========================================
    // 診断
    // ==========================================

    /** 誤りは 1 つだけで、{@code 番号:指す文字} が意図したもの。 */
    @Test
    void misuseGetsOneIntendedDiagnosticAtTheRightPlace() {
        Map<String, String> cases = new LinkedHashMap<>();
        // this
        cases.put("@@ var me = this;", "this_value:this");
        cases.put("int n; @@ this?.n;", "this_value:this|invalid_expression_statement:this?.n");
        cases.put("const int K = 1; @@ Console.WriteLine(this.K);", "this_static_member:this.K");
        cases.put("static int n; @@ this.n = 1;", "this_static_member:this.n");
        cases.put("static int F() => 1; @@ Console.WriteLine(this.F());", "this_static_member:this.F");
        cases.put("@@ Console.WriteLine(this.Nothing);", "unknown_property:Nothing");
        cases.put("@@ this.Nothing = 1;", "unknown_property:Nothing");
        cases.put("@@ int x = 1; Console.WriteLine(this.x);", "unknown_property:x");
        cases.put("int n; static int F() => this.n; @@", "instance_from_static:this.n");
        cases.put("int a = 1; int b = this.a; @@", "field_initializer_instance:this.a");
        cases.put("readonly int n = 1; @@ this.n = 2;", "assign_to_readonly:this.n");
        cases.put("@@ base.Wait(1);", "unsupported_base:base");
        // プロパティ
        cases.put("int X { get; } @@ X = 1;", "property_read_only:X");
        cases.put("int X => 1; @@ X++;", "property_read_only:X");
        cases.put("int X { get; set; } @@ int.TryParse(\"1\", out X);", "property_out:X");
        cases.put("int X { set; } @@", "property_accessors:{ set; }");
        cases.put("int X { } @@", "property_accessors:{ }");
        cases.put("int X { get; get; } @@", "property_accessors:{ get; get; }");
        cases.put("int X { get; private set; } @@", "accessor_access:private");
        cases.put("public int X { private get; } @@", "accessor_access:private");
        cases.put("public int X { private get; private set; } @@", "accessor_access:private");
        cases.put("internal int X { get; protected set; } @@", "accessor_access:protected");
        cases.put("public int X { get; init; } @@", "property_form:init");
        cases.put("int X { get => 1; } @@", "property_form:=>");
        cases.put("int X { get { return 1; } } @@", "property_form:{");
        cases.put("readonly int X { get; } @@", "modifier_not_allowed:readonly");
        cases.put("override int X => 1; @@", "modifier_not_allowed:override");
        cases.put("string X { get; set; } @@", "field_needs_initializer:X");
        cases.put("int X { get; set; }; @@", "unexpected_token:;");
        cases.put("[Block(\"a\")] int X => 1; @@", "attribute_place:[");
        cases.put("@@ int x { get; set; }", "property_place:x");
        cases.put("record W(int X) { public int Twice => X * 2; } @@", "record_member:public");
        // static の初期値
        cases.put("static int n = Log(); static int Log() { Console.WriteLine(1); return 1; } @@", "static_initializer_effect:Log");
        cases.put("static int n = A(); static int A() => B; static int B => C(); static int C() { Console.WriteLine(1); return 1; } @@", "static_initializer_effect:A");
        cases.put("static readonly Action<int> Say = x => Console.WriteLine(x); static int n = Use(); static int Use() { Say(1); return 1; } @@",
                "static_initializer_effect:Use");
        cases.put("static List<int> l = new List<int>([1]).Select(x => { Console.WriteLine(x); return x; }).ToList(); @@",
                "static_initializer_effect:Console.WriteLine(x)");
        cases.put("static int n = b.Length; static string b = \"x\"; @@", "possibly_null:b");
        List<String> wrong = new ArrayList<>();
        cases.forEach((row, want) -> {
            String[] parts = row.split("@@", -1);
            LunexScript.Analysis a = LunexScript.analyze(program(parts[0].trim(), parts[1].trim()), COMPUTER);
            List<String> got = new ArrayList<>();
            for (Diagnostic d : a.diagnostics()) got.add(d.code().id() + ":" + a.syntax().source().slice(d.span()));
            if (!String.join("|", got).equals(want)) wrong.add(row + "\n    " + got + "（期待: " + want + "）");
        });
        assertEquals(List.of(), wrong);
    }

    /** 共有 AI では、値が個体ごとなので static のフィールド・自動プロパティは書けない（2026-12-20 の決定）。 */
    @Test
    void sharedAiRejectsStaticStateButKeepsInstanceMembers() {
        String ai = """
                public class Program : AiScript {
                    MEMBER
                    public override Node Main(Mob mob) => Bt.Run(() => mob.LookAround());
                }
                """;
        for (String member : List.of("static int n;", "static readonly int N = 1;", "static int P { get; set; }", "private static readonly int[] T = [1];")) {
            LunexScript.Analysis a = LunexScript.analyze(ai.replace("MEMBER", member), AI);
            assertEquals(List.of("static_field"), a.diagnostics().stream().map(d -> d.code().id()).toList(), member);
            assertEquals("static", a.syntax().source().slice(a.diagnostics().get(0).span()));
        }
        for (String member : List.of("int n;", "readonly int[] T = [1];", "int P { get; set; }", "static int P => 1;", "static int F() => 1; int n = F();", "const int K = 1;")) {
            assertEquals(List.of(), LunexScript.analyze(ai.replace("MEMBER", member), AI).diagnostics(), member);
        }
    }

    /** 条件（値を読むだけの関数）から読めるのは、値を読むだけのプロパティだけ。 */
    @Test
    void conditionsCanReadOnlyPureProperties() {
        String ai = """
                public class Program : AiScript {
                    int n;
                    int Seen { get; set; }
                    bool Ready => n > 0 && Seen < 3;
                    int Next => ++n;
                    public override Node Main(Mob mob) => Bt.When(() => COND, Bt.Run(() => mob.LookAround()));
                }
                """;
        for (String ok : List.of("Ready", "this.Ready", "Seen > 0", "!Ready && this.Seen == n")) {
            assertEquals(List.of(), LunexScript.analyze(ai.replace("COND", ok), AI).diagnostics(), ok);
        }
        for (String bad : List.of("Next > 0", "this.Next > 0", "(Seen = 1) > 0", "(this.n = 1) > 0")) {
            List<String> got = LunexScript.analyze(ai.replace("COND", bad), AI).diagnostics().stream().map(d -> d.code().id()).toList();
            assertEquals(List.of(bad.contains("Next") ? "observer_call" : "observer_assign"), got, bad);
        }
    }

    // ==========================================
    // 書式化
    // ==========================================

    @Test
    void membersFormatToOneStyleAndKeepComments() {
        String messy = program("""
                public  int A{get;private  set;}=1 ; // 横
                // 上
                static   readonly int[]  T=[1,2];
                int B{set;get;}
                int  C=>this . A+B ; /* 後 */
                /* 前 */ string? S { /* 中 */ get; }
                static readonly int R = 1;
                int D {
                    get; // 読む
                    set;
                } = 3;
                record W(int X) { public W F() => this with { X = this . X } ; }
                """, "this.B = this.C ; (this.B, _) = (1, 2);\nConsole.WriteLine(this\n    .A);\nConsole.WriteLine(this /* 間 */ .B);");
        String once = ScriptTestSupport.assertRoundTrip(messy);
        for (String line : List.of("    public int A { get; private set; } = 1; // 横\n", "    // 上\n    static readonly int[] T = [1, 2];\n", "    int B { set; get; }\n",
                "    int C => this.A + B; /* 後 */", "    int D /* 読む */ { get; set; } = 3;\n", " with { X = this.X };", "        this.B = this.C;\n",
                "        Console.WriteLine(this.A);\n")) {
            assertTrue(once.contains(line), line + "\n--\n" + once);
        }
    }

    /** 修飾子は並べ直す（アクセス → static → readonly）。 */
    @Test
    void modifiersAreSorted() {
        assertTrue(ScriptTestSupport.format(program("readonly static private int R = 1;\nstatic public int P { get; }", ""))
                .contains("    private static readonly int R = 1;\n    public static int P { get; }\n"));
    }

    /** 途中まで書いた文字でも、解析・書式化・補完は落ちない。 */
    @Test
    void everyPrefixIsReadWithoutFailing() {
        String text = program("public int A { get; private set; } = 1;\nstatic int B => 2;\nrecord W(int X) { public W F() => this; }", "this.A = B; Console.WriteLine(this.A);");
        for (int i = 0; i <= text.length(); i++) {
            String part = text.substring(0, i);
            assertDoesNotThrow(() -> LunexScript.analyze(part, COMPUTER), part);
            assertDoesNotThrow(() -> Completion.complete(new Source("p", part), part.length(), COMPUTER), part);
        }
    }

    // ==========================================
    // 実行・保存・予算
    // ==========================================

    private static final String COUNTER = """
            public class Program : ComputerScript {
                static int total = Start();
                static int Start() => 100;
                static readonly List<string> Names = ["a"];
                int Count { get; set; } = 1;
                int Twice => Count * 2;
                Func<int> read;

                public override void Main() {
                    read = () => this.Count + Twice + total;
                    Ping += n => {
                        this.Count += n;
                        total++;
                        Names.Add($"n{n}");
                        Console.WriteLine($"{Count} {Twice} {total} {Names.Count} {read()}");
                    };
                }
            }
            """.replace("Func<int> read;", "Func<int> read { get; set; } = () => 0;");

    /** フィールド・プロパティ・static の値と、それを捕まえたラムダは保存・復元される。初期値は 2 度動かない。 */
    @Test
    void memberValuesSurviveSaveAndRestore() {
        ScriptRunner r = ScriptRunner.start(COUNTER);
        r.ticks(1);
        r.dispatch("Ping", 2);
        r.ticks(1);
        r.saveAndRestore();
        r.dispatch("Ping", 3);
        r.ticks(1);
        assertEquals(List.of("3 6 101 2 110", "6 12 102 3 120"), r.logs);
        assertEquals(List.of(), r.errorIds());
        // プロパティの本体だけの変更でも別のプログラム（保存した状態は使わない）
        CompiledProgram changed = ScriptRunner.compile(COUNTER.replace("Count * 2", "Count * 3"));
        assertNotEquals(r.program.id(), changed.id());
        assertInstanceOf(Snapshot.Rejected.class, r.saveAndRestore(changed));
    }

    /** 個体ごとに別の値（同じプログラムの static も、個体の間では共有しない）。 */
    @Test
    void eachInstanceHasItsOwnStaticFields() {
        ScriptRunner a = ScriptRunner.start(COUNTER);
        ScriptRunner b = ScriptRunner.start(COUNTER);
        for (ScriptRunner r : List.of(a, b)) r.ticks(1);
        for (int i = 0; i < 2; i++) a.dispatch("Ping", 1);
        b.dispatch("Ping", 1);
        for (ScriptRunner r : List.of(a, b)) r.ticks(1);
        assertEquals(List.of("2 4 101 2 107", "3 6 102 3 111"), a.logs);
        assertEquals(List.of("2 4 101 2 107"), b.logs);
    }

    /** 重い式のプロパティは予算で中断し、次の tick で続きから動く（中断したまま保存もできる）。 */
    @Test
    void aHeavyPropertyIsSuspendedByTheBudgetAndResumes() {
        Limits small = Limits.DEFAULT.withTaskBudget(500).withInstanceBudget(2_000).withTickBudget(10_000);
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    int steps;
                    int Slow => Spin(3000) + 1;
                    int Spin(int n) { for (int i = 0; i < n; i++) this.steps++; return steps; }
                    public override void Main() {
                        Console.WriteLine("start");
                        Console.WriteLine(Slow + this.steps);
                    }
                }
                """, small);
        r.ticks(2);
        assertEquals(List.of("start"), r.logs, "まだ途中");
        r.saveAndRestore();
        r.ticks(200);
        assertEquals(List.of("start", "6001"), r.logs);
        assertEquals(List.of(), r.errorIds());
    }

    /** 初期値の計算が長すぎる・失敗するなら、Main を始めずに誤りになる（ホストの起動の誤りになる）。 */
    @Test
    void initializersThatFailOrRunTooLongStopTheStart() {
        String endless = "public class Program : ComputerScript {\nint n = Loop();\nstatic int Loop() { while (true) { } }\npublic override void Main() { }\n}\n";
        ScriptErrorCheck.fails("sync_budget", endless);
        ScriptErrorCheck.fails("invalid_number", program("int n = int.Parse(\"x\");", ""));
        ScriptErrorCheck.fails("exception", program("int n = Bad();\nstatic int Bad() => throw new InvalidOperationException(\"no\");", ""));
        // 誤りの位置は初期値の中
        assertEquals(2, ScriptErrorCheck.line(program("int n = int.Parse(\"x\");", "")));
    }

    private static final class ScriptErrorCheck {
        static com.nishiyu.lunex.script.lang.run.ScriptError error(String text) {
            return assertThrows(com.nishiyu.lunex.script.lang.run.ScriptError.class, () -> ScriptRunner.start(text), text);
        }

        static void fails(String id, String text) {
            assertEquals(id, error(text).code().id(), text);
        }

        static int line(String text) {
            String d = error(text).describe(new Source("p", text));
            return Integer.parseInt(d.substring(0, d.indexOf(':')));
        }
    }

    // ==========================================
    // エディタ
    // ==========================================

    private static List<String> labels(String marked, Declarations decls) {
        int at = marked.indexOf('|');
        String text = marked.substring(0, at) + marked.substring(at + 1);
        return Completion.complete(new Source("p", text), at, decls).items().stream().map(Completion.Item::label).toList();
    }

    @Test
    void completionAfterThisOffersInstanceMembersOnly() {
        String members = "int count; const int K = 1; static int S; int P { get; } int Q => 1; static int T => 1; void Go() { } static void St() { }\n"
                + "record W(int X) { public int F() => this.|; }";
        List<String> inMain = labels(program(members.replace("|", "X"), "int local = 1;\nthis.|"), COMPUTER);
        for (String s : List.of("count", "P", "Q", "Go", "Wait")) assertTrue(inMain.contains(s), s + " " + inMain);
        for (String s : List.of("K", "S", "T", "St", "local", "W", "Console", "if", "int", "this")) assertFalse(inMain.contains(s), s + " " + inMain);
        assertEquals(List.of("F", "X"), labels(program(members, ""), COMPUTER).stream().filter(s -> s.length() == 1).sorted().toList(), "record の中は record の項目");
        assertEquals(List.of(), labels(program("int n; static void F() { this.| }", ""), COMPUTER), "static の中では何も出さない");
        assertEquals(List.of(), labels(program("int n; int m = this.|;", ""), COMPUTER), "初期値の中では何も出さない");
        // 名前だけの補完では、式のプロパティを値の型で見せる
        String text = program("int Total => 1;", "Tot");
        Completion.Item item = Completion.complete(new Source("p", text), text.indexOf("Tot\n") + 3, COMPUTER).items().stream()
                .filter(i -> i.label().equals("Total")).findFirst().orElseThrow();
        assertEquals("int", item.detail());
        assertEquals(Completion.ItemKind.PROPERTY, item.kind());
    }

    @Test
    void hoverShowsTheValueType() {
        String text = program("int Total => 1;\nstring Name { get; set; } = \"\";", "Console.WriteLine(this.Total + Name);");
        for (String[] c : new String[][]{{"Total + ", "int", "Total"}, {"Name)", "string", "Name"}, {"Total =>", "int", "Total"}}) {
            Hover.Info i = Hover.at(new Source("p", text), text.indexOf(c[0]), COMPUTER);
            assertNotNull(i, c[0]);
            assertEquals(c[1], i.type(), c[0]);
            assertEquals("PROPERTY", i.kind());
            assertEquals(c[2], text.substring(i.span().start(), i.span().end()));
        }
        assertNull(Hover.at(new Source("p", text), text.indexOf("this.Total"), COMPUTER), "this の上には出さない");
    }

    private static final String SHOP = """
            public class Program : ComputerScript {
                int Stock { get; set; } = 3;
                int Half => this.Stock / 2;

                record Goods(int Price) {
                    public Goods Twice() => this with { Price = this.Price * 2 };
                }

                public override void Main() {
                    int Stock = 1;
                    this.Stock = Stock + Half;
                    Console.WriteLine(this.Half);
                    Console.WriteLine(new Goods(this.Stock).Twice());
                }
            }
            """;

    private static int find(BlockTree tree, String name, int occurrence) {
        int seen = 0;
        for (int i = 0; i < tree.size(); i++) if (tree.node(i) instanceof Ast.Ident id && id.name.equals(name) && seen++ == occurrence) return i;
        throw new AssertionError(name);
    }

    @Test
    void renamingAMemberKeepsThisAndLeavesLocalsAlone() {
        LunexScript.Analysis a = LunexScript.analyze(SHOP, COMPUTER);
        assertEquals(List.of(), a.diagnostics());
        BlockTree tree = BlockTree.of(a.syntax());
        String want = SHOP.replace("int Stock {", "int Left {").replace("this.Stock", "this.Left");
        for (int occurrence : new int[]{0, 1, 3}) { // 宣言・式のプロパティの中・Main の中の this.Stock
            Refactor.Result r = Refactor.rename(tree, a.check(), COMPUTER, find(tree, "Stock", occurrence), "Left");
            assertTrue(r.ok(), r.reason() + r.detail());
            assertEquals(want, r.text(), "" + occurrence);
        }
        assertEquals(SHOP.replace("Half", "Part"), Refactor.rename(tree, a.check(), COMPUTER, find(tree, "Half", 0), "Part").text());
        assertEquals(SHOP.replace("int Price)", "int Cost)").replace("Price = this.Price", "Cost = this.Cost"),
                Refactor.rename(tree, a.check(), COMPUTER, find(tree, "Price", 0), "Cost").text());
    }

    @Test
    void statementsUsingThisCanBeExtracted() {
        LunexScript.Analysis a = LunexScript.analyze(SHOP, COMPUTER);
        BlockTree tree = BlockTree.of(a.syntax());
        BlockTree.StmtList main = null;
        for (int i = 0; i < tree.size(); i++) {
            if (tree.node(i) instanceof Ast.FunctionDecl f && f.name.name.equals("Main")) main = tree.list(tree.id(f.body) + ":body");
        }
        Refactor.Result r = Refactor.extract(tree, a.check(), COMPUTER, main.ref(), 1, 2, "Restock");
        assertTrue(r.ok(), r.reason() + r.detail());
        assertTrue(r.text().contains("void Restock(int Stock) {\n        this.Stock = Stock + Half;\n        Console.WriteLine(this.Half);\n    }"), r.text());
        // 初期値のラムダからは static のメソッドにする
        String lambda = program("Action hook = () => { Console.WriteLine(1); Console.WriteLine(2); };", "hook();");
        LunexScript.Analysis b = LunexScript.analyze(lambda, COMPUTER);
        BlockTree t = BlockTree.of(b.syntax());
        String list = null;
        for (int i = 0; i < t.size(); i++) if (t.node(i) instanceof Ast.Lambda l) list = t.id(l.body) + ":body";
        Refactor.Result s = Refactor.extract(t, b.check(), COMPUTER, list, 0, 0, "Say");
        assertTrue(s.ok(), s.reason() + s.detail());
        assertTrue(s.text().contains("static void Say()"), s.text());
    }

    @Test
    void blocksShowPropertiesAsNamedValues() {
        String text = program("""
                int Count { get; } = 5;
                public int Open { get; private set; }
                static int Half => 2;
                string? Name { get; set; }""", "this.Open = this.Count;");
        LunexScript.Analysis a = LunexScript.analyze(text, COMPUTER);
        assertEquals(List.of(), a.diagnostics());
        BlockTree tree = BlockTree.of(a.syntax());
        Map<String, String> ja = new LinkedHashMap<>();
        Map<String, String> en = new LinkedHashMap<>();
        collect(BlockView.build(tree, a.check(), LEDGER.blockForms(LEDGER.full(HostKind.COMPUTER))), text, ja, en);
        assertEquals("プロパティ Count（int）（読むだけ）を [5] で作る", ja.get("int Count { get; } = 5;"));
        assertEquals("property Count (int) (read only) starting at [5]", en.get("int Count { get; } = 5;"));
        assertEquals("public プロパティ Open（int）（set は private）を作る", ja.get("public int Open { get; private set; }"));
        assertEquals("static プロパティ Half（int）は [2]", ja.get("static int Half => 2;"));
        assertEquals("static property Half (int) is [2]", en.get("static int Half => 2;"));
        assertEquals("プロパティ Name（string?）を作る", ja.get("string? Name { get; set; }"));
        assertEquals("[this.Open] を [this.Count] にする", ja.get("this.Open = this.Count;"));
        List<String> keys = BlockRoots.of(tree).stream().map(BlockRoots.Root::key).toList();
        assertEquals(List.of("property:Count", "property:Open", "property:Half", "property:Name", "method:Main()"), keys);
    }

    private static void collect(BlockView.View v, String text, Map<String, String> ja, Map<String, String> en) {
        if (v.caption() != null) {
            ja.putIfAbsent(text.substring(v.start(), v.end()), words(v, text, true));
            en.putIfAbsent(text.substring(v.start(), v.end()), words(v, text, false));
        }
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                if (p instanceof BlockView.Slot s && s.child() != null) collect(s.child(), text, ja, en);
                else if (p instanceof BlockView.Body b) b.items().forEach(i -> collect(i, text, ja, en));
            }
        }
    }

    private static String words(BlockView.View v, String text, boolean ja) {
        StringBuilder sb = new StringBuilder();
        for (List<BlockCaption.Piece> row : v.caption().lines(ja)) {
            for (BlockCaption.Piece p : row) {
                if (p instanceof BlockCaption.Words w) sb.append(w.text());
                if (!(p instanceof BlockCaption.Ref r)) continue;
                switch (BlockCaption.resolve(v, r)) {
                    case BlockView.Name n -> sb.append(n.text());
                    case BlockView.Var x -> sb.append(x.name());
                    case BlockView.Slot s -> sb.append('[').append(text, s.child().start(), s.child().end()).append(']');
                    default -> sb.append("BODY");
                }
            }
        }
        return sb.toString();
    }
}
