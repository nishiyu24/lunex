package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.check.Symbol;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import static com.nishiyu.lunex.script.lang.ScriptTestSupport.DocExample;
import static com.nishiyu.lunex.script.lang.ScriptTestSupport.docExamples;
import static org.junit.jupiter.api.Assertions.*;

/**
 * PL-1: スコープ・型推論・診断・位置。C# に近い厳密な型（int と double、bool の条件、main の形）。
 * 試験用の型宣言（{@link TestDeclarations}）で文書の例と誤用例を検査する。
 */
class ScriptTypeTest {

    /** 診断を「行:ID」の並びにする（位置の順）。 */
    private static List<String> diagnose(String src, com.nishiyu.lunex.script.lang.types.Declarations decls) {
        LunexScript.Analysis a = LunexScript.analyze(src, decls);
        List<String> out = new ArrayList<>();
        for (Diagnostic d : a.diagnostics()) out.add(a.syntax().source().position(d.span().start()).line() + ":" + d.code().id());
        return out;
    }

    private static List<String> ai(String src) {
        return diagnose(src, TestDeclarations.AI);
    }

    /** 共有 AI の Main の本体として包む（{@code mob} が使える）。中身の 1 行目は 2 行目になる（クラスと Main は 1 行目に並べる）。 */
    private static List<String> inMain(String body) {
        return ai("public class T : AiScript { public override Node Main(Mob mob) {\n" + body + "\nreturn Bt.Behavior(\"x\");\n}\n}\n");
    }

    /** コンピューターの Main の本体として包む。中身の 1 行目は 3 行目になる。 */
    private static List<String> inComputer(String body) {
        return diagnose("public class Program : ComputerScript {\npublic override void Main() {\n" + body + "\n}\n}\n", ScriptRunner.DECLS);
    }

    // ------------------------------------------------------------------
    // 文書の例
    // ------------------------------------------------------------------

    @Test
    void docExamplesTypeCheckWithoutDiagnostics() throws IOException {
        List<DocExample> examples = docExamples();
        assertFalse(examples.isEmpty());
        for (DocExample ex : examples) {
            LunexScript.Analysis a = LunexScript.analyze(Source.of(ex.code()), ex.files(), LedgerDeclarations.forExample(ex.code()));
            List<String> diags = a.diagnostics().stream().map(d -> d.describe(a.source())).toList();
            assertEquals(ex.files().size(), a.libraries().size(), ex + " が使う補助クラス");
            assertEquals(List.of(), diags, ex + " の診断");
        }
    }

    @Test
    void sharedAiExampleInfersTypesFromContext() throws IOException {
        DocExample ex = docExamples().stream()
                .filter(e -> e.file().endsWith("DESIGN_PLAN.md") && e.code().contains("Mob mob")).findFirst().orElseThrow();
        LunexScript.Analysis a = LunexScript.analyze(ex.code(), LedgerDeclarations.forExample(ex.code()));
        // mob は Main の宣言から、e は sense のハンドラから、name はイベント "command" から決まる
        assertEquals("Mob", typeOfParam(a, "mob"));
        assertEquals("Entity", typeOfParam(a, "e"));
        assertEquals("string", typeOfParam(a, "name"));
        // var task = "idle" は string、var target = enemy は Entity?
        assertEquals("string", typeOfDeclared(a, "task"));
        assertEquals("Entity?", typeOfDeclared(a, "enemy"));
        assertEquals("Entity?", typeOfDeclared(a, "target"));
    }

    private static String typeOfParam(LunexScript.Analysis a, String name) {
        return a.check().resolutions().entrySet().stream()
                .filter(e -> e.getKey().name.equals(name) && e.getValue().kind() == Symbol.Kind.PARAM)
                .map(e -> Types.display(e.getValue().type())).findFirst().orElseThrow();
    }

    private static String typeOfDeclared(LunexScript.Analysis a, String name) {
        return a.check().resolutions().entrySet().stream()
                .filter(e -> e.getKey().name.equals(name))
                .map(e -> Types.display(e.getValue().type())).findFirst().orElseThrow();
    }

    @Test
    void httpExampleRecordsTheJsonBoundary() throws IOException {
        DocExample ex = docExamples().stream().filter(e -> e.file().endsWith("DESIGN_PLAN.md") && e.code().contains("Http.Get")).findFirst().orElseThrow();
        LunexScript.Analysis a = LunexScript.analyze(ex.code(), LedgerDeclarations.forExample(ex.code()));
        // int price = data.items[0].price は実行時に int を確かめる
        Map<Ast.Expr, Type> checks = a.check().runtimeChecks();
        assertEquals(1, checks.size());
        Map.Entry<Ast.Expr, Type> only = checks.entrySet().iterator().next();
        assertEquals("data.items[0].price", a.syntax().source().slice(only.getKey().span()));
        assertEquals(Types.INT, only.getValue());
        // async のラムダの引数はイベントの宣言（ハンドラーの型）から決まる
        assertEquals("Direction", typeOfParam(a, "side"));
        assertEquals("int", typeOfParam(a, "power"));
        assertEquals("HttpResponse", typeOfDeclared(a, "res"));
    }

    // ------------------------------------------------------------------
    // プログラムの形
    // ------------------------------------------------------------------

    /** 共有 AI のクラス（1 行目）。members はクラスの頭の後ろに、Main の前に入る。 */
    private static String aiClass(String members) {
        return "public class T : AiScript {" + members + " public override Node Main(Mob mob) { return Bt.Behavior(\"x\"); } }";
    }

    @Test
    void theProgramIsOneClassDerivedFromTheHostBase() {
        String cls = aiClass("");
        assertEquals(List.of(), ai("using System;\nusing System.Collections.Generic;\n" + cls));
        assertEquals(List.of(), ai("using Lunex;\n" + aiClass("\nconst string ID = \"a\";\nNode Helper() { return Bt.Behavior(ID); }\n")));
        // 外枠の外
        assertEquals(List.of("1:top_level_statement"), ai("int x = 1;\n" + cls));
        assertEquals(List.of("1:top_level_statement"), ai("tick();\n" + cls));
        assertEquals(List.of("1:top_level_statement"), ai("if (true) { tick(); }\n" + cls));
        assertEquals(List.of("2:multiple_classes"), ai(cls + "\npublic class U : AiScript {}"));
        assertEquals(List.of("2:using_after_class"), ai(cls + "\nusing System;"));
        assertEquals(List.of("1:unknown_namespace"), ai("using Foo.Bar;\n" + cls));
        assertEquals(List.of("1:unsupported_using"), ai("using static System.Math;\n" + cls));
        assertEquals(List.of("1:unsupported_using"), ai("using M = System.Math;\n" + cls));
        // クラスがない（PC-1 より前の書き方を含む）
        assertEquals(List.of("1:missing_class"), ai("Node main(Mob mob) { return Bt.Behavior(\"x\"); }"));
        assertEquals(List.of("1:missing_class"), ai(""));
        // 基底
        assertEquals(List.of("1:missing_base"), ai("public class T { public override Node Main(Mob mob) { return Bt.Behavior(\"x\"); } }"));
        assertEquals(List.of("1:wrong_base"), ai("public class T : MobScript { public override Node Main(Mob mob) { return Bt.Behavior(\"x\"); } }"));
        assertEquals(List.of("1:wrong_base"), ai("public class T : AiScript<int> { public override Node Main(Mob mob) { return Bt.Behavior(\"x\"); } }"));
        // クラスに書けるのはフィールド・const・メソッドだけ
        assertEquals(List.of("2:class_member"), ai("public class T : AiScript {\ntick();\npublic override Node Main(Mob mob) { return Bt.Behavior(\"x\"); } }"));
        // 入口を求めない宣言ではクラスなしの部品を調べられる
        assertEquals(List.of(), diagnose("int f() { return 1; }", TestDeclarations.COMPUTER_SNIPPET));
        LunexScript.Analysis a = LunexScript.analyze("Node helper() { return Bt.Behavior(\"x\"); }", TestDeclarations.AI);
        assertEquals("プログラムのクラスがありません。public class Program : AiScript { … } と書いてください",
                a.diagnostics().get(0).message(Locale.JAPANESE));
    }

    @Test
    void mainOverridesTheHostEntry() {
        assertEquals(List.of("1:missing_main"), ai("public class T : AiScript {\nNode Helper() { return Bt.Behavior(\"x\"); } }"));
        LunexScript.Analysis a = LunexScript.analyze("public class T : AiScript {}", TestDeclarations.AI);
        assertEquals("Main がありません。public override Node Main(Mob mob) を書いてください", a.diagnostics().get(0).message(Locale.JAPANESE));
        // public override が要る。static は付けない
        assertEquals(List.of("1:main_modifiers"), ai("public class T : AiScript { Node Main(Mob mob) { return Bt.Behavior(\"x\"); } }"));
        assertEquals(List.of("1:main_modifiers"), ai("public class T : AiScript { public Node Main(Mob mob) { return Bt.Behavior(\"x\"); } }"));
        assertEquals(List.of("1:main_modifiers"), ai("public class T : AiScript { public override static Node Main(Mob mob) { return Bt.Behavior(\"x\"); } }"));
        // 形はホストの入口と同じ
        assertEquals(List.of("1:main_signature"), ai("public class T : AiScript { public override Node Main() { return Bt.Behavior(\"x\"); } }"));
        assertEquals(List.of("1:main_signature"), ai("public class T : AiScript { public override void Main(Mob mob) {} }"));
        assertEquals(List.of("1:main_signature"), ai("public class T : AiScript { public override Node Main(Entity mob) { return Bt.Behavior(\"x\"); } }"));
        assertEquals(List.of(), diagnose("public class P : ComputerScript { public override void Main() {} }", TestDeclarations.COMPUTER));
        assertEquals(List.of("1:main_signature"), diagnose("public class P : ComputerScript { public override int Main() { return 0; } }", TestDeclarations.COMPUTER));
        assertEquals(List.of("1:main_signature"), diagnose("public class P : ComputerScript { public override async Task Main() {} }", TestDeclarations.COMPUTER));
        // override できるのは Main だけ
        assertEquals(List.of("1:override_nothing"), ai(aiClass(" public override Node Helper() { return Bt.Behavior(\"x\"); }")));
    }

    @Test
    void modifiersFieldsAndStaticMembers() {
        assertEquals(List.of("1:duplicate_modifier"), ai(aiClass(" public public Node Helper() { return Bt.Behavior(\"x\"); }")));
        assertEquals(List.of("1:duplicate_modifier"), ai(aiClass(" public private int n = 0;")));
        assertEquals(List.of("1:modifier_not_allowed"), ai(aiClass(" override int n = 0;")));
        assertEquals(List.of("1:modifier_not_allowed"), ai(aiClass(" readonly const int N = 0;")));
        assertEquals(List.of("1:modifier_not_allowed"), ai("private class T : AiScript { public override Node Main(Mob mob) { return Bt.Behavior(\"x\"); } }"));
        assertEquals(List.of("2:modifier_not_allowed"), inMain("public int n = 0;"));
        // フィールド: 共有 AI では static は使えない（値は個体ごと。PC-6i）。var は使えない。既定値のない型は初期値が要る
        assertEquals(List.of("1:static_field"), ai(aiClass(" static int n = 0;")));
        assertEquals(List.of("1:var_field"), ai(aiClass(" var n = 0;")));
        assertEquals(List.of("1:field_needs_initializer"), ai(aiClass(" string s;")));
        assertEquals(List.of(), ai(aiClass(" int n; double d; bool b; Entity? e; private string s = \"\"; public readonly int r = 1;")));
        // 初期値はほかのインスタンスのメンバーを読めない（const と static のメソッドは使える。PC-6i）
        assertEquals(List.of("1:field_initializer_instance"), ai(aiClass(" int a = 1; int b = a + 1;")));
        assertEquals(List.of(), ai(aiClass(" int a = One(); static int One() { return 1; }")));
        assertEquals(List.of(), ai(aiClass(" const int K = 2; int b = K * 3; int[] list = [K, 1];")));
        // readonly は初期値でだけ値を入れる
        assertEquals(List.of("1:assign_to_readonly"),
                ai("public class T : AiScript { readonly int n = 1; public override Node Main(Mob mob) { n = 2; return Bt.Behavior(\"x\"); } }"));
        // static のメソッドからはインスタンスのメンバーを使えない（static のメソッドと const は使える）
        assertEquals(List.of("1:instance_from_static"), ai(aiClass(" int n = 0; static int Get() { return n; }")));
        assertEquals(List.of("1:instance_from_static"), ai(aiClass(" int Inst() { return 1; } static int Get() { return Inst(); }")));
        assertEquals(List.of(), ai(aiClass(" const int K = 1; static int One() { return K; } static int Two() { return One() + One(); }")));
        // フィールドはローカル変数で隠してよい
        assertEquals(List.of(), ai("public class T : AiScript { int n = 1; public override Node Main(Mob mob) { int n = 2; return Bt.Behavior(\"x\"); } }"));
    }

    // ------------------------------------------------------------------
    // 名前と範囲
    // ------------------------------------------------------------------

    @Test
    void namesAreBlockScoped() {
        assertEquals(List.of("3:undeclared"), inMain("for (int i = 0; i < 3; i++) {}\nuse(i);"));
        assertEquals(List.of("2:undeclared"), inMain("foo();"));
        assertEquals(List.of("2:undeclared"), inMain("var u = undefined;"));
        assertEquals(List.of("2:undeclared"), inMain("eval(\"1\");"));
        assertEquals(List.of("2:use_before_declaration"), inMain("int a = b + 1;\nint b = 1;"));
        assertEquals(List.of("2:use_before_declaration"), inMain("int c = c + 1;"));
        assertEquals(List.of("3:duplicate_declaration"), inMain("int d = 1;\nint d = 2;"));
        assertEquals(List.of("3:assign_to_const"), inMain("const int k = 1;\nk = 2;"));
        assertEquals(List.of("3:assign_to_const"), inMain("const int k = 1;\nk++;"));
        assertEquals(List.of("2:assign_to_undeclared"), inMain("zz = 3;"));
        assertEquals(List.of("2:assign_to_const"), inMain("Math = 1;"));
        // ローカル関数はブロックの先頭に持ち上がる。後ろで宣言した変数も、呼ぶ前に初期化されていれば使える
        assertEquals(List.of(), inMain("int r = twice(2);\nint twice(int x) { return x * 2; }"));
        assertEquals(List.of(), inMain("int later2() { return late; }\nint late = 1;\nint z = later2();"));
        // 引数と同じ名前のローカルは重複
        assertEquals(List.of("2:duplicate_declaration"), inMain("void f(int a) { int a = 1; }"));
    }

    @Test
    void shadowingAnEnclosingLocalIsAnErrorButTopLevelAndHostNamesMayBeHidden() {
        // ラムダ・ローカル関数の中は、外側のローカル・引数を隠してよい（C# 8 から）
        assertEquals(List.of(), inMain("int s = 1;\nlater(() => { int s = 2; });"));
        assertEquals(List.of("3:shadowed"), inMain("int s = 1;\nif (s > 0) { var s2 = 1; foreach (var s in new List<int>()) {} }"));
        assertEquals(List.of(), inMain("later(() => { var mob = 1; });"));
        // 一番外側の関数・const（クラスのメンバーに当たる）と、ホストの名前は隠してよい
        assertEquals(List.of(), ai("public class T : AiScript { const int n = 1;\npublic override Node Main(Mob mob) { int n = 2; return Bt.Behavior(\"x\"); } }"));
        assertEquals(List.of(), inMain("int wait = 1;\nint tick = wait + 1;"));
        // 兄弟のラムダは同じ名前を使える
        assertEquals(List.of(), inMain("later(() => { int a = 1; });\nlater(() => { int a = 2; });"));
    }

    // ------------------------------------------------------------------
    // 型
    // ------------------------------------------------------------------

    @Test
    void typesAreInferredAndMismatchesAreReported() {
        assertEquals(List.of("2:collection_target"), inMain("var xs = [];"));
        assertEquals(List.of("2:annotation_required"), inMain("var n = null;"));
        assertEquals(List.of("2:annotation_required"), inMain("var g = x => x;"));
        assertEquals(List.of(), inMain("List<int> xs = [];\nxs.Add(1);\nEntity? n = null;"));
        assertEquals(List.of(), inMain("string s = \"a\" + 1;\nstring t = 1.5 + \"b\" + true;\nstring u = $\"a{1}{true}\";"));
        assertEquals(List.of("2:operator_type"), inMain("string s = \"a\" + mob;"));
        assertEquals(List.of("2:type_mismatch"), inMain("int n = \"1\";"));
        assertEquals(List.of("2:condition_not_boolean"), inMain("if (1) {}"));
        assertEquals(List.of("3:condition_not_boolean"), inMain("Entity? e = pick();\nif (e) {}"));
        assertEquals(List.of("2:condition_not_boolean"), inMain("while (\"x\") {}"));
        assertEquals(List.of("2:no_overlap"), inMain("bool b = 1 == \"1\";"));
        assertEquals(List.of(), inMain("bool b = 1 == 2.0;\nvar task = \"go\";\nbool c = task == \"harvest\";"));
        assertEquals(List.of(), inMain("var d = Json.Parse(\"1\");\nbool b = d == 1 || d == null;\nbool c = d.ok;"));
        assertEquals(List.of("2:void_value"), inMain("var v = Console.WriteLine(\"x\");"));
        assertEquals(List.of("2:not_callable"), inMain("int n = 1; n();"));
        assertEquals(List.of("2:index_type"), inMain("int n = 1; var m = n[0];"));
        assertEquals(List.of("2:not_iterable"), inMain("foreach (var x in 3) {}"));
        assertEquals(List.of("3:type_mismatch"), inMain("string[] xs = [\"a\"];\nforeach (int x in xs) {}"));
        assertEquals(List.of("2:not_constructible"), inMain("var m = new Foo();"));
        assertEquals(List.of("2:argument_count"), inMain("use();"));
        assertEquals(List.of("2:unknown_property"), inMain("var h = mob.Speed;"));
        assertEquals(List.of("2:unknown_type"), inMain("Thing q = null;"));
        assertEquals(List.of("2:void_value"), inMain("void v = tick();"));
        assertEquals(List.of("2:type_mismatch"), inMain("int[] ys = [1, \"a\"];"));
        assertEquals(List.of("2:type_mismatch"), inMain("var z = true ? 1 : \"a\";"));
    }

    @Test
    void intAndDoubleFollowCSharp() {
        assertEquals(List.of(), inMain("int a = 5 / 2;\ndouble b = a;\ndouble c = a / 2;\nint d = a % 2;"));
        assertEquals(List.of("2:narrowing_conversion"), inMain("int a = 1.5;"));
        assertEquals(List.of("3:narrowing_conversion"), inMain("double d = 1;\nint a = d;"));
        assertEquals(List.of(), inMain("double d = 1.5;\nint a = (int)d;\ndouble e = (double)a / 2;"));
        assertEquals(List.of("3:narrowing_conversion"), inMain("int a = 1;\na += 1.5;"));
        assertEquals(List.of(), inMain("int a = 1;\na /= 2;\na++;\ndouble d = 0;\nd += a;\nd--;"));
        assertEquals(List.of("2:invalid_cast"), inMain("string s = (string)1;"));
        assertEquals(List.of("2:invalid_cast"), inMain("int a = (int)\"1\";"));
        assertEquals(List.of(), inMain("int a = 2147483647;\nint b = -2147483648;\nint h = 0x7FFFFFFF;"));
        assertEquals(List.of("2:int_out_of_range"), inMain("int a = 2147483648;"));
        assertEquals(List.of("2:int_out_of_range"), inMain("double a = 3000000000;"));
        assertEquals(List.of(), inMain("double a = 3000000000.0;"));
        assertEquals(List.of(), inMain("int a = 0xFF & 3 | 1 << 2 ^ ~0;\nbool b = true & false | true;"));
        assertEquals(List.of("2:operator_type"), inMain("double d = 1.5 & 1;"));
        assertEquals(List.of(), inMain("bool b = 1 < 2.5;"));
        assertEquals(List.of("2:operator_type"), inMain("bool b = \"a\" < \"b\";"));
        assertEquals(List.of("3:unary_operator_type"), inMain("string s = \"a\";\ns++;"));
        assertEquals(List.of("3:narrowing_conversion"), inMain("int[] xs = [1];\nint v = xs[1.5];"));
        assertEquals(List.of(), inMain("double[] xs = [1, 2.5];\ndouble d = xs[0];\nint[] ys = [1, 2];\nint i = ys[0];"));
        // Math は int と double の両方の呼び方を持つ。丸め（Floor など）は C# と同じく double を返す
        assertEquals(List.of(), inMain("int x = (int)Math.Floor(1.5);\ndouble y = Math.Sqrt(2);\nint z = Math.Abs(-3);\n"
                + "double w = Math.Abs(-3.5);\nint m = Math.Max(1, 2);\ndouble n = Math.Max(1, 2.5);"));
        assertEquals(List.of("2:narrowing_conversion"), inMain("int z = Math.Abs(-3.5);"));
        assertEquals(List.of("2:narrowing_conversion"), inMain("int r = Random.Shared.NextDouble();"));
    }

    @Test
    void constantsMustBeCompileTimeValues() {
        assertEquals(List.of(), inMain("const int A = 1 + 2;\nconst string S = \"a\" + \"b\";\nconst bool B = A > 2 && true;"));
        assertEquals(List.of("2:not_constant"), inMain("const int B = Math.Abs(1);"));
        // 文字列と数の連結・数を埋め込んだ補間は、C# と同じく定数ではない（CS0133。PC-6f）
        assertEquals(List.of("3:not_constant"), inMain("const int A = 1;\nconst string S = \"a\" + A;"));
        assertEquals(List.of("3:not_constant"), inMain("const int A = 1;\nconst string S = $\"a{A}\";"));
        assertEquals(List.of(), inMain("const string A = \"a\";\nconst string S = $\"{A}b\";\nconst int M = int.MaxValue - 1;"));
        assertEquals(List.of("2:const_type"), inMain("const Entity E = null;"));
        assertEquals(List.of("3:not_constant"), inMain("int count = 1;\nint f(int a = count) { return a; }"));
        assertEquals(List.of(), inMain("const int D = 3;\nint f(int a = D, string s = \"x\") { return a; }\nint g = f() + f(1) + f(1, \"y\");"));
    }

    @Test
    void namedArgumentsBindByParameterName() {
        // 省ける引数は名前で渡す（C# の名前付き引数。PC-3）。途中を飛ばしてもよい
        assertEquals(List.of(), inMain("mob.Sense(\"@m\", radius: 12, found: e => { use(e); });"));
        assertEquals(List.of(), inMain("mob.Sense(\"@m\", lost: e => { use(e); }, radius: 3);"));
        assertEquals(List.of(), inMain("mob.Sense(\"@m\", 12, \"attackable\");"));
        assertEquals(List.of(), inMain("Entity? e = pick();\nif (e != null) { Bt.Run(() => mob.MoveTo(e, distance: 3.0)); }"));
        // 必須の引数も名前で渡せる（宣言の名前）
        assertEquals(List.of(), inMain("mob.Sense(group: \"@m\");"));
        // 宣言にない名前・同じ引数を 2 回・名前の後の位置の引数・必須の引数がない
        assertEquals(List.of("2:unknown_parameter"), inMain("mob.Sense(\"@m\", range: 3);"));
        assertEquals(List.of("2:duplicate_argument"), inMain("mob.Sense(\"@m\", radius: 1, radius: 2);"));
        assertEquals(List.of("2:duplicate_argument"), inMain("mob.Sense(\"@m\", 1, radius: 2);"));
        assertEquals(List.of("2:named_argument_order"), inMain("mob.Sense(\"@m\", radius: 1, \"attackable\");"));
        assertEquals(List.of("2:missing_argument"), inMain("mob.Sense(radius: 1);"));
        // 型は宣言の引数の型で確かめる
        assertEquals(List.of("2:type_mismatch"), inMain("mob.Sense(\"@m\", radius: \"12\");"));
        assertEquals(List.of("2:narrowing_conversion"), inMain("mob.Sense(\"@m\", radius: 12.5);"));
        // ラムダの引数の型も名前付き引数の宣言から決まる
        assertEquals(List.of("2:possibly_null"), inMain("mob.Sense(\"@m\", found: e => { Entity? x = pick(); use(x); });"));
        // 多重定義は名前付き引数も含めて選ぶ
        assertEquals(List.of(), inMain("Bt.Run(() => mob.MoveTo(new Pos(1, 2, 3), speed: 2.0));"));
        // 名前で合う呼び方が 1 つなら、その呼び方の型で確かめる（Pos の呼び方に distance はない）
        assertEquals(List.of("2:type_mismatch"), inMain("Bt.Run(() => mob.MoveTo(new Pos(1, 2, 3), distance: 2.0));"));
        // 自分の関数にも名前付き引数で渡せる
        assertEquals(List.of(), inMain("int f(int a, int b = 2, int c = 3) { return a + b + c; }\nint n = f(1, c: 5) + f(c: 1, a: 2);"));
        assertEquals(List.of("3:unknown_parameter"), inMain("int f(int a) { return a; }\nint n = f(b: 1);"));
        // 名前付き引数は呼び出しの中だけ
        assertEquals(List.of("2:named_argument_place"), inMain("var p = new List<int>(capacity: 3);"));
    }

    @Test
    void objectLiteralsAreReplacedByRecordsAndNamedArguments() {
        // オブジェクト { … } は書けない（C# と同じく式の誤り）
        assertEquals(List.of("2:expected"), inMain("mob.Sense(\"@m\", { radius: 12 });"));
        // 値の型は new で作る（位置か項目の名前）
        assertEquals(List.of(), inMain("Pos p = new Pos(1, 2, 3);\nvar q = new Pos(X: 1, Z: 3, Y: 2);\nint x = p.X + q.Z;"));
        assertEquals(List.of("2:argument_count"), inMain("var p = new Pos(1, 2);"));
        assertEquals(List.of("2:missing_argument"), inMain("var p = new Pos(X: 1, Y: 2);"));
        assertEquals(List.of("2:type_mismatch"), inMain("var p = new Pos(1, 2, \"3\");"));
        // record の項目は作るときだけ決まる（C# の init）。変えた値は新しく作る
        assertEquals(List.of("3:record_init_only"), inMain("var p = new Pos(1, 2, 3);\np.X = 5;"));
        assertEquals(List.of("3:record_init_only"), inMain("var p = new Pos(1, 2, 3);\np.X++;"));
        assertEquals(List.of("3:record_init_only"), inMain("var p = new Pos(1, 2, 3);\np.X += 1;"));
        // record は文字にできる（Pos { X = 1, Y = 2, Z = 3 }）
        assertEquals(List.of(), inMain("Pos p = new Pos(1, 2, 3);\nstring s = $\"{p}\" + p;"));
        // record は名前で区別する（項目が同じでも別の record には入れられない。C# と同じ）
        var twins = com.nishiyu.lunex.script.lang.types.Declarations.standard()
                .alias("Pos", "{ int X; int Y; int Z; }")
                .alias("Spot", "{ int X; int Y; int Z; }")
                .entry("void ()", "ComputerScript").build();
        String main = "public class T : ComputerScript { public override void Main() {\n%s\n}\n}\n";
        assertEquals(List.of("2:type_mismatch"), diagnose(String.format(main, "Spot s = new Pos(1, 2, 3);"), twins));
        assertEquals(List.of("2:no_overlap"), diagnose(String.format(main, "bool same = new Pos(1, 2, 3) == new Spot(1, 2, 3);"), twins));
        assertEquals(List.of(), diagnose(String.format(main, "Spot s = new Spot(1, 2, 3);\nbool same = s == new Spot(X: 1, Y: 2, Z: 3);"), twins));
    }

    /**
     * デリゲートの型は名前で区別する（C# と同じ。PC-3）。FindAll などは {@code Predicate<T>}、ConvertAll は {@code Converter<T, U>} を取り、
     * {@code Func<T, bool>} の変数は渡せない。ラムダとメソッドはどちらにもなれる。var に入れたラムダは Func・Action になる（C# 10 の自然な型）。
     */
    @Test
    void constantsFollowCSharp() {
        // C# と同じく、定数の計算のあふれ・0 での割り算・範囲外の変換はコンパイル時の誤り（実行時は unchecked で回り込む）
        assertEquals(List.of("3:constant_overflow"), inComputer("int x = 2147483647 + 1;"));
        assertEquals(List.of("4:constant_overflow"), inComputer("const int A = 2147483647;\nint x = A + 1;"));
        assertEquals(List.of("3:constant_overflow"), inComputer("int x = -2147483648 / -1;"));
        assertEquals(List.of("3:constant_overflow"), inComputer("int x = -(-2147483648);"));
        assertEquals(List.of(), inComputer("int x = -2147483648;\nint y = 1 << 40;\nint m = 2147483647;\nint z = m + 1;"));
        assertEquals(List.of("3:constant_division_by_zero"), inComputer("int x = 1 / 0;"));
        assertEquals(List.of("4:constant_division_by_zero"), inComputer("const int B = 1 - 1;\nint x = 5 % B;"));
        assertEquals(List.of(), inComputer("double x = 1.0 / 0;\nconst double D = 1;\ndouble y = D / 0;"));
        assertEquals(List.of("3:constant_conversion"), inComputer("int x = (int)1e20;"));
        assertEquals(List.of("3:constant_conversion"), inComputer("int x = (int)(0.0 / 0);"));
        assertEquals(List.of(), inComputer("int x = (int)1e9;\nint y = (int)-2.9;"));
        assertEquals(List.of("3:double_out_of_range"), inComputer("double x = 1e400;"));
        // case のラベルの重なり（const も値で比べる）
        assertEquals(List.of("5:duplicate_case"), inComputer("const int A = 1;\nint x = 1;\nswitch (x) { case A: break; case 1: break; }"));
        assertEquals(List.of("4:duplicate_case"), inComputer("string s = \"a\";\nswitch (s) { case \"a\": break; case \"a\": break; }"));
        assertEquals(List.of(), inComputer("int x = 1;\nswitch (x) { case 1: break; case 2: break; }"));
    }

    @Test
    void statementsAndNamesFollowCSharp() {
        // if・ループの本体に宣言だけは書けない
        assertEquals(List.of("3:embedded_declaration"), inComputer("if (true) int y = 1;"));
        assertEquals(List.of("3:embedded_declaration"), inComputer("while (true) var y = 1;"));
        // foreach の変数には代入できない
        assertEquals(List.of("4:assign_to_iteration_variable"), inComputer("List<int> l = [1];\nforeach (var v in l) v = 2;"));
        assertEquals(List.of("4:assign_to_iteration_variable"), inComputer("List<int> l = [1];\nforeach (var v in l) { v++; }"));
        // ラムダ・ローカル関数の中は外側のローカルを隠してよい（C# 8 から）。同じ関数の中で隠すのは誤り
        assertEquals(List.of(), inComputer("int z = 1;\nFunc<int, int> h = z => z;\nConsole.WriteLine(h(z));"));
        assertEquals(List.of(), inComputer("int z = 1;\nvoid L() { int z = 2; }\nL();"));
        assertEquals(List.of("3:shadowed"), inComputer("Action a = () => { int q = 1; { int q = 2; } };"));
        assertEquals(List.of("3:shadowed"), inComputer("{ int a = 1; }\nint a = 2;"));
        // null との比較はどの型でも書ける
        assertEquals(List.of(), inComputer("string s = \"a\";\nbool b = s == null;\nvar p = new Pos(1, 2, 3);\nbool c = p != null;"));
    }

    @Test
    void delegateTypesAreNominal() {
        String list = "List<int> xs = [1, 2];\n";
        assertEquals(List.of(), inMain(list + "var a = xs.FindAll(x => x > 1);"));
        assertEquals(List.of(), inMain(list + "bool Big(int x) => x > 1;\nvar a = xs.FindAll(Big);"));
        assertEquals(List.of(), inMain(list + "Predicate<int> big = x => x > 1;\nvar a = xs.FindAll(big);\nbool b = xs.Exists(big);"));
        assertEquals(List.of(), inMain(list + "Converter<int, string> s = x => x.ToString();\nList<string> a = xs.ConvertAll(s);"));
        assertEquals(List.of("4:type_mismatch"), inMain(list + "Func<int, bool> big = x => x > 1;\nvar a = xs.FindAll(big);"));
        assertEquals(List.of("4:type_mismatch"), inMain(list + "var big = (int x) => x > 1;\nvar a = xs.FindAll(big);"));
        assertEquals(List.of("4:type_mismatch"), inMain(list + "Func<int, string> s = x => x.ToString();\nvar a = xs.ConvertAll(s);"));
        assertEquals(List.of("3:type_mismatch"), inMain("Predicate<int> p = x => x > 1;\nFunc<int, bool> f = p;"));
        assertEquals(List.of(), inMain("var f = (int x) => x > 1;\nFunc<int, bool> g = f;\nvar h = () => { };\nAction a = h;"));
    }

    @Test
    void eventsAreSubscribedWithPlusEquals() {
        assertEquals(List.of(), inMain("mob.Command += name => { string s = name; };"));
        // イベントごとにハンドラーの引数の型が変わる
        assertEquals(List.of(), inMain("mob.Hurt += (attacker, amount) => { if (attacker != null) { use(attacker); } double d = amount * 2; };"));
        assertEquals(List.of("2:possibly_null"), inMain("mob.Hurt += (attacker, amount) => { use(attacker); };"));
        // ラムダの引数の型と数は宣言に合わせる（C# と同じ）
        assertEquals(List.of("2:type_mismatch"), inMain("mob.Command += (int n) => {};"));
        assertEquals(List.of("2:type_mismatch"), inMain("mob.Command += () => {};"));
        // 名前を付けた関数も登録できる
        assertEquals(List.of(), inMain("void OnCommand(string name) { }\nmob.Command += OnCommand;"));
        // -= で外せる（C# と同じ）。+= と -= 以外の使い方は誤り
        assertEquals(List.of(), inMain("mob.Command -= name => { };"));
        assertEquals(List.of(), inMain("void OnCommand(string name) { }\nmob.Command += OnCommand;\nmob.Command -= OnCommand;"));
        assertEquals(List.of("2:type_mismatch"), inMain("mob.Command -= (int n) => { };"));
        assertEquals(List.of("2:event_usage"), inMain("var h = mob.Command;"));
        assertEquals(List.of("2:event_usage"), inMain("mob.Command = name => { };"));
        // C# にない名前は、ふつうの「ない」の誤りだけ（続きのラムダの型の誤りは出さない）
        assertEquals(List.of("2:unknown_property"), inMain("mob.on(\"command\", name => { });"));
        assertEquals(List.of("2:undeclared"), inMain("bt.Run(() => mob.Idle());"));
        assertEquals(List.of("2:unknown_property"), inMain("mob.command(\"stay\");"));
    }

    @Test
    void returnValuesAreCheckedOnEveryPath() {
        assertEquals(List.of("2:missing_return"), inMain("int f(int x) { if (x > 0) { return 1; } }"));
        assertEquals(List.of(), inMain("int f(int x) { if (x > 0) { return 1; } else { return 2; } }"));
        assertEquals(List.of(), inMain("int f(int x) { while (true) { if (x > 0) { return 1; } } }"));
        assertEquals(List.of("2:void_returns_value"), inMain("void f() { return 1; }"));
        assertEquals(List.of(), inMain("int r(int x) { if (x <= 0) { return 0; } return r(x - 1); }"));
        assertEquals(List.of("2:type_mismatch"), inMain("int f() { return \"a\"; }"));
        assertEquals(List.of("2:await_not_task"), inMain("async Task f() { await 1; }"));
        assertEquals(List.of(), inMain("async Task<int> f() { await Wait(1); return 1; }\nasync Task g() { int n = await f(); }"));
        assertEquals(List.of("2:async_return_type"), inMain("async int f() { return 1; }"));
        assertEquals(List.of("2:void_returns_value"), inMain("async Task f() { return 1; }"));
        assertEquals(List.of(), inMain("int twice(int x) => x * 2;\nvoid log() => Console.WriteLine(\"x\");"));
        assertEquals(List.of("2:void_returns_value"), inMain("void bad() => 1;"));
        // Action に渡すラムダは、文にできる式なら値を捨てられる。ただの値は返せない
        assertEquals(List.of(), inMain("later(() => tick());\nlater(() => mob.Idle());"));
        assertEquals(List.of("2:void_returns_value"), inMain("later(() => 1);"));
        assertEquals(List.of("2:missing_return"), inMain("Func<int> f = () => { };"));
        assertEquals(List.of(), inMain("var f = (int x) => x * 2;\nint y = f(3);\nFunc<int, bool> p = x => x > 0;\nbool q = p(1);"));
    }

    @Test
    void genericsAndBuiltInMembers() {
        assertEquals(List.of(), inMain("List<int> xs = [1, 2, 3];\nvar names = xs.ConvertAll(x => $\"{x}\");\nstring first = names[0];"));
        assertEquals(List.of("4:type_mismatch"), inMain("List<int> xs = [1, 2, 3];\nvar names = xs.ConvertAll(x => $\"{x}\");\nint first = names[0];"));
        assertEquals(List.of("4:possibly_null"), inMain("List<string> xs = [\"a\"];\nvar f = xs.Find(x => x != \"\");\nvar g = f.Length;"));
        assertEquals(List.of(), inMain("var m = new Dictionary<string, int>();\nm[\"a\"] = 1;\nint v = m.ContainsKey(\"a\") ? m[\"a\"] : 0;\nint w = v + 1;"));
        assertEquals(List.of("2:annotation_required"), inMain("var m = new();"));
        assertEquals(List.of(), inMain("Dictionary<string, Entity> m = new();\nint n = \"abc\".Length + \"a,b\".Split(\",\").Length;"));
        assertEquals(List.of("3:type_mismatch"), inMain("List<int> ys = [1, 2];\nvar ok = ys.FindAll(x => x);"));
        assertEquals(List.of(), inMain("double h = 1.5;\nstring s = h.ToString(\"F1\") + 3.ToString();"));
    }

    // ------------------------------------------------------------------
    // null の絞り込み
    // ------------------------------------------------------------------

    @Test
    void nullChecksNarrowWithinTheSameFunction() {
        assertEquals(List.of("3:possibly_null"), inMain("Entity? e = pick();\nvar h = e.Health;"));
        assertEquals(List.of(), inMain("Entity? e = pick();\nif (e != null) { var h = e.Health; }"));
        assertEquals(List.of(), inMain("Entity? e = pick();\nbool h = e != null && e.Health > 1;"));
        assertEquals(List.of(), inMain("Entity? e = pick();\ndouble h = e == null ? 0 : e.Health;"));
        assertEquals(List.of(), inMain("Entity? e = pick();\ndouble h = e?.Health ?? 0;"));
        // 早期の return の後は絞り込まれたまま
        assertEquals(List.of(), inMain("void f() {\nvar e = pick();\nif (e == null) { return; }\nuse(e);\n}"));
        // 代入で型が変わる
        assertEquals(List.of("5:type_mismatch"), inMain("Entity? e = pick();\nif (e != null) { use(e); }\ne = null;\nuse(e);"));
        assertEquals(List.of("4:possibly_null"), inMain("Entity? e = pick();\nif (e != null) { use(e); }\nuse(e);"));
    }

    @Test
    void narrowingOfReassignedCapturedVariablesDoesNotCrossFunctionsCallsOrAwait() {
        // 後で代入しない変数（実質的に final）なら、絞り込みをラムダへ持ち込める
        assertEquals(List.of(), inMain("""
                void f() {
                    var e = pick();
                    if (e == null) { return; }
                    later(() => use(e));
                }"""));
        // 後で代入する変数は持ち込まない
        assertEquals(List.of("6:possibly_null"), inMain("""
                void f() {
                    var e = pick();
                    if (e == null) { return; }
                    use(e);
                    later(() => use(e));
                    e = pick();
                }"""));
        // 内側の関数が書き換える変数は、呼び出しの後で確かめ直す
        assertEquals(List.of("8:possibly_null"), inMain("""
                void g() {
                    var e = pick();
                    later(() => { e = null; });
                    if (e != null) {
                        use(e);
                        tick();
                        use(e);
                    }
                }"""));
        // await の後も同じ
        assertEquals(List.of("8:possibly_null"), inMain("""
                async Task h() {
                    var e = pick();
                    later(() => { e = null; });
                    if (e != null) {
                        use(e);
                        await Wait(1);
                        use(e);
                    }
                }"""));
        // この関数の中だけで書き換える変数は、呼び出しの後も絞り込まれたまま
        assertEquals(List.of(), inMain("""
                void k() {
                    var e = pick();
                    if (e != null) {
                        tick();
                        use(e);
                    }
                    e = null;
                }"""));
    }

    // ------------------------------------------------------------------
    // 条件の副作用
    // ------------------------------------------------------------------

    @Test
    void conditionsMayOnlyReadValues() {
        String head = "var task = \"idle\";\nint count = 0;\nList<int> xs = [1, 2];\n";
        assertEquals(List.of("5:observer_assign"), inMain(head + "Bt.When(() => { task = \"x\"; return true; }, Bt.Behavior(\"a\"));"));
        assertEquals(List.of("5:observer_call"), inMain(head + "Bt.When(() => Random.Shared.NextDouble() < 0.5, Bt.Behavior(\"a\"));"));
        assertEquals(List.of("5:observer_call"), inMain(head + "Bt.When(() => { Console.WriteLine(\"x\"); return true; }, Bt.Behavior(\"a\"));"));
        assertEquals(List.of("5:observer_call"), inMain(head + "Bt.Check(() => { var a = mob.Idle(); return true; });"));
        assertEquals(List.of("5:observer_assign"), inMain(head + "Bt.When(() => xs.Exists(x => { count = x; return true; }), Bt.Behavior(\"a\"));"));
        assertEquals(List.of("5:observer_call"), inMain(head + "Bt.When(() => { xs.Add(1); return true; }, Bt.Behavior(\"a\"));"));
        // 読むだけの関数は呼べる（自分で書いた関数も、副作用がなければ）
        assertEquals(List.of(), inMain(head + "bool ready() { return task == \"go\" && count > 0; }\n"
                + "Bt.When(() => ready() && xs.Exists(x => x > Math.Abs(count)) && \"ab\".Contains(task), Bt.Behavior(\"a\"));"));
        assertEquals(List.of("6:observer_call"), inMain(head + "bool bump() { count++; return true; }\n"
                + "Bt.When(() => bump(), Bt.Behavior(\"a\"));"));
        // 関数をそのまま渡すときも同じ
        assertEquals(List.of("6:not_observer"), inMain(head + "bool bump() { count++; return true; }\n"
                + "Bt.When(bump, Bt.Behavior(\"a\"));"));
        assertEquals(List.of(), inMain(head + "bool ready() { return count > 0; }\nBt.When(ready, Bt.Behavior(\"a\"));"));
        // 条件の中で作った変数は書き換えてよい
        assertEquals(List.of(), inMain(head + "Bt.When(() => { int n = 0; foreach (var x in xs) { n += x; } return n > 1; }, Bt.Behavior(\"a\"));"));
        // LINQ は読むだけ（PC-6c）。渡した関数の副作用は List.Exists と同じく調べる
        assertEquals(List.of(), inMain(head + "Bt.When(() => xs.Where(x => x > count).Any() && xs.OrderBy(x => -x).First() > xs.Sum(), Bt.Behavior(\"a\"));"));
        assertEquals(List.of("5:observer_assign"), inMain(head + "Bt.When(() => xs.Select(x => { count = x; return x; }).Any(), Bt.Behavior(\"a\"));"));
        assertEquals(List.of("5:observer_call"), inMain(head + "Bt.When(() => xs.Count(x => { xs.Add(x); return true; }) > 0, Bt.Behavior(\"a\"));"));
        // 行動（bt.run）の中では副作用を書ける
        assertEquals(List.of(), inMain(head + "Bt.Run(() => { count++; return mob.Idle(); });"));
    }

    // ------------------------------------------------------------------
    // 文
    // ------------------------------------------------------------------

    @Test
    void switchSectionsCannotFallThrough() {
        assertEquals(List.of("4:switch_fallthrough"),
                inMain("int k = 1;\nswitch (k) {\ncase 1:\nk = 2;\ncase 2:\ncase 3:\nk = 3;\nbreak;\ndefault:\nk = 4;\nbreak;\n}"));
        // 最後の節も同じ（C# と同じ）
        assertEquals(List.of("6:switch_fallthrough"), inMain("int k = 1;\nswitch (k) {\ncase 1:\nbreak;\ndefault:\nk = 4;\n}"));
        assertEquals(List.of(), inMain("int k = 1;\nswitch (k) {\ncase 1:\ncase 2:\nk = 2;\nbreak;\ndefault: {\nk = 4;\nbreak;\n}\n}"));
        assertEquals(List.of("4:pattern_type"), inMain("int k = 1;\nswitch (k) {\ncase \"a\":\nbreak;\n}"));
        assertEquals(List.of("5:pattern_not_constant"), inMain("int k = 1;\nint j = 2;\nswitch (k) {\ncase j:\nbreak;\n}"));
        assertEquals(List.of(), inMain("const int A = 1;\nint k = 1;\nswitch (k) {\ncase A:\nbreak;\n}"));
        // switch の後に続くのは、break があるか default がないとき
        assertEquals(List.of("2:missing_return"), inMain("int f(int k) {\nswitch (k) {\ncase 1:\nreturn 1;\n}\n}"));
        assertEquals(List.of(), inMain("int f(int k) {\nswitch (k) {\ncase 1:\nreturn 1;\ndefault:\nreturn 2;\n}\n}"));
    }

    // ------------------------------------------------------------------
    // 診断の位置と文言
    // ------------------------------------------------------------------

    @Test
    void diagnosticsCarryPositionsAndBilingualMessages() {
        String src = "public class Program : AiScript {\npublic override Node Main(Mob mob) {\n    int 名前 = \"😀\";\n    return Bt.Behavior(\"x\");\n}\n}\n";
        LunexScript.Analysis a = LunexScript.analyze(src, TestDeclarations.AI);
        assertEquals(1, a.diagnostics().size());
        Diagnostic d = a.diagnostics().get(0);
        assertEquals(DiagCode.TYPE_MISMATCH, d.code());
        Source.Position p = a.syntax().source().position(d.span().start());
        assertEquals(3, p.line());
        assertEquals(14, p.column()); // "    int 名前 = " は 13 単位
        assertEquals("\"😀\"", src.substring(d.span().start(), d.span().end()));
        assertEquals("string 型の値は int 型にできません", d.message(Locale.JAPANESE));
        assertEquals("Type string is not assignable to type int", d.message(Locale.ENGLISH));
    }

    @Test
    void syntaxErrorsAreReportedTogetherWithTypes() {
        LunexScript.Analysis a = LunexScript.analyze(
                "public class Program : AiScript {\npublic override Node Main(Mob mob) {\nvar a = ;\nint b = \"x\";\nreturn Bt.Behavior(\"x\");\n}\n}\n", TestDeclarations.AI);
        assertEquals(List.of("expected", "type_mismatch"), a.diagnostics().stream().map(d -> d.code().id()).toList());
        assertNull(LunexScript.format(Source.of("var a = ;")));
        assertEquals("var a = 1;\n", LunexScript.format(Source.of("var a=1;")));
    }

    // ------------------------------------------------------------------
    // 壊れた入力
    // ------------------------------------------------------------------

    /** 文書の例を切り貼りした壊れた入力でも、検査は例外を投げずに診断を返す（入力中のエディタで毎回走るため）。 */
    @Test
    void checkerNeverThrowsOnMutatedSources() throws IOException {
        Random random = new Random(20261218L);
        List<DocExample> examples = docExamples();
        for (int n = 0; n < 1500; n++) {
            String code = examples.get(random.nextInt(examples.size())).code();
            StringBuilder b = new StringBuilder(code);
            int edits = 1 + random.nextInt(4);
            for (int k = 0; k < edits && b.length() > 0; k++) {
                int from = random.nextInt(b.length());
                int to = Math.min(b.length(), from + random.nextInt(12));
                switch (random.nextInt(3)) {
                    case 0 -> b.delete(from, to);
                    case 1 -> {
                        int start = random.nextInt(code.length());
                        b.insert(from, code, start, Math.min(code.length(), start + 1 + random.nextInt(20)));
                    }
                    default -> b.replace(from, to, List.of("null", "}", "(", "=>", "await ", ";", "x", "\"", "?.", "(int)", "$\"{", "var ")
                            .get(random.nextInt(12)));
                }
            }
            String mutated = b.toString();
            LunexScript.Analysis a = assertDoesNotThrow(() -> LunexScript.analyze(mutated, LedgerDeclarations.forExample(code)), mutated);
            for (Diagnostic d : a.diagnostics()) {
                assertTrue(d.span().start() >= 0 && d.span().end() <= mutated.length(), mutated);
                assertDoesNotThrow(() -> d.message(Locale.JAPANESE));
            }
        }
    }
}
