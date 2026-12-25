package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.edit.BlockDrop;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 補助クラスのあるワークスペースでの編集（PC-7b）: ファイル 1 つの検査・補完・説明・ドラッグの判定・ファイルをまたぐ名前の変更。 */
class ScriptLibraryEditTest {

    private static final Declarations DECLS = TestDeclarations.COMPUTER;

    private static final Source STORAGE = new Source("lib/Storage.cs", """
            public static class Storage {
                public enum Kind { Ore, Food }

                public record Slot(string Name, int Count);

                public const int Max = 64;

                public static int Half(int n) {
                    return n / 2;
                }

                public static int Quarter(int n) {
                    return Half(Half(n));
                }

                private static int Hidden() {
                    return Max;
                }
            }
            """);

    private static Source program(String path, String body) {
        return new Source(path, "public class Program : ComputerScript {\n    public override void Main() {\n" + body.strip().indent(8) + "    }\n}\n");
    }

    private static LunexScript.Analysis analyze(Source file, Source... others) {
        return LunexScript.analyzeFile(Parser.parse(file), List.of(others), DECLS);
    }

    private static List<String> ids(List<Diagnostic> diags) {
        return diags.stream().map(d -> d.code().id()).toList();
    }

    // ==========================================
    // ファイル 1 つの検査
    // ==========================================

    @Test
    void helperFilesAreCheckedOnTheirOwn() {
        assertEquals(List.of(), analyze(STORAGE).diagnostics(), "基底も Main もないが誤りではない");
        LunexScript.Analysis bad = analyze(new Source("lib/Storage.cs", STORAGE.text().replace("return n / 2;", "return \"x\";")));
        assertEquals(1, bad.ownDiagnostics().size());
        assertTrue(bad.hasOwnErrors());
        assertEquals(List.of("library_name"), ids(analyze(new Source("lib/Store.cs", STORAGE.text())).diagnostics()), "ファイルの名前と違う");
        // 編集中のファイルの古い版が一覧に混ざっていても、自分と重複しない
        assertEquals(List.of(), analyze(STORAGE, new Source("lib/Storage.cs", "public static class Storage { }")).diagnostics());
        // 共有 AI の lib/ のファイルは、形が違っても補助クラスとして調べる
        Source shape = new Source("lib/storage.cs", "public class Storage { }\n");
        assertEquals(List.of("library_shape"), ids(LunexScript.analyzeFile(Parser.parse(shape), true, List.of(), DECLS).diagnostics()));
    }

    @Test
    void errorsInAHelperAreShownOnceWhereItIsUsed() {
        Source broken = new Source("lib/Storage.cs", STORAGE.text().replace("return n / 2;", "int a = \"x\";\n        return missing;"));
        Source user = program("a.cs", "int x = 1;\nConsole.WriteLine(Storage.Max);\nConsole.WriteLine(Storage.Quarter(x));");
        LunexScript.Analysis a = analyze(user, broken);
        assertTrue(a.hasErrors());
        assertFalse(a.hasOwnErrors());
        List<Diagnostic> own = a.ownDiagnostics();
        assertEquals(List.of("library_errors"), ids(own), "補助クラスの誤りが 2 つでも 1 つ");
        assertEquals("Storage", user.slice(own.get(0).span()));
        assertEquals(user.text().indexOf("Storage"), own.get(0).span().start(), "最初に書いた所");
        assertTrue(own.get(0).args().get(0).startsWith("lib/Storage.cs:9:"), own.get(0).args().toString());
        // 使っていないプログラムには関係しない
        assertEquals(List.of(), analyze(program("b.cs", "Console.WriteLine(1);"), broken).diagnostics());
        // ほかの補助クラスを通して使うなら、クラスの名前の所
        Source through = new Source("Deep.cs", "public static class Deep {\n    public static int Go() => Storage.Half(2);\n}\n");
        Source outer = program("c.cs", "Console.WriteLine(Deep.Go());");
        Diagnostic d = analyze(outer, broken, through).ownDiagnostics().get(0);
        assertEquals("Program", outer.slice(d.span()));
    }

    @Test
    void fileNamesMayDifferInCaseAndUnderscores() {
        Source rules = new Source("lib/target_rules.cs", "public static class TargetRules {\n    public static int Max() => 3;\n}\n");
        Source user = program("a.cs", "Console.WriteLine(TargetRules.Max());");
        assertEquals(List.of(), analyze(user, rules).diagnostics());
        assertEquals(List.of(), analyze(rules).diagnostics());
        // 変数の名前が合うだけでは、クラスとして読まない
        Source variable = program("b.cs", "string storage = \"a\";\nConsole.WriteLine(storage.Length);");
        assertEquals(List.of(), LunexScript.usedFiles(Parser.parse(variable), List.of(STORAGE)));
        // 違う名前のクラスは見つからない
        assertTrue(analyze(program("c.cs", "Console.WriteLine(Targetrules.Max());"), rules).hasErrors());
    }

    @Test
    void twoFilesWithTheSameHelperAreAnError() {
        Source second = new Source("old/Storage.cs", "public static class Storage {\n    public const int Max = 1;\n}\n");
        Source user = program("a.cs", "Console.WriteLine(Storage.Max);");
        LunexScript.Analysis a = analyze(user, STORAGE, second);
        assertEquals(List.of("library_duplicate"), ids(a.diagnostics()));
        assertEquals(List.of("Storage", "lib/Storage.cs", "old/Storage.cs"), a.diagnostics().get(0).args());
        assertEquals(List.of("library_duplicate"), ids(analyze(STORAGE, second).diagnostics()), "補助クラスのファイルを開いたときも");
        assertEquals(2, LunexScript.usedFiles(Parser.parse(user), List.of(STORAGE, second)).size(), "2 つ目も結果に関係する");
        assertEquals(List.of(), analyze(program("b.cs", "Console.WriteLine(1);"), STORAGE, second).diagnostics(), "使わなければ関係ない");
        // 同じ名前のプログラムは補助クラスではない
        assertEquals(List.of(), analyze(user, STORAGE, new Source("Storage2/Storage.cs", program("x", "").text())).diagnostics());
    }

    // ==========================================
    // 補完・説明
    // ==========================================

    private static List<String> complete(String text, Source... files) {
        int at = text.indexOf('|');
        return Completion.complete(new Source(text.contains("static class") ? "lib/Storage.cs" : "a.cs", text.replace("|", "")), at, List.of(files), DECLS).items().stream()
                .map(i -> i.label() + ":" + i.kind()).toList();
    }

    @Test
    void completionOffersHelperClassesAndTheirMembers() {
        String head = program("a.cs", "$").text();
        List<String> names = complete(head.replace("$", "int x = St|;"), STORAGE);
        assertTrue(names.contains("Storage:TYPE"), names.toString());
        assertFalse(complete(head.replace("$", "int x = St|;")).contains("Storage:TYPE"));
        List<String> members = complete(head.replace("$", "int x = Storage.|;"), STORAGE);
        assertEquals(List.of("Half:FUNCTION", "Kind:TYPE", "Max:CONSTANT", "Quarter:FUNCTION", "Slot:TYPE"), members, "private は出ない");
        assertEquals(List.of("Food:CONSTANT", "Ore:CONSTANT"), complete(head.replace("$", "var x = Storage.Kind.|;"), STORAGE).stream().sorted().toList());
        assertEquals(List.of("Kind:TYPE", "Slot:TYPE"), complete(head.replace("$", "var s = new Storage.|"), STORAGE), "new の後は型だけ");
        assertEquals(List.of(), complete(head.replace("$", "var s = new Other.|"), STORAGE));
        // 補助クラスの中では、自分の private も見える
        List<String> inside = complete(STORAGE.text().replace("return Max;", "return Storage.|;"));
        assertTrue(inside.contains("Hidden:FUNCTION"), inside.toString());
    }

    @Test
    void hoverExplainsHelperMembers() {
        Source user = program("a.cs", "Console.WriteLine(Storage.Half(Storage.Max));");
        Hover.Info half = Hover.at(user, user.text().indexOf("Half"), List.of(STORAGE), DECLS);
        assertNotNull(half);
        assertTrue(half.type().contains("int"), half.toString());
        assertNull(half.qualified(), "台帳の説明は付かない");
        assertEquals("int", Hover.at(user, user.text().indexOf("Max"), List.of(STORAGE), DECLS).type());
        assertNotNull(Hover.at(STORAGE, STORAGE.text().indexOf("Quarter"), List.of(), DECLS), "補助クラスのファイルの中");
    }

    // ==========================================
    // ブロック・切り出し
    // ==========================================

    private static int find(BlockTree t, String text, int n) {
        for (int i = 0; i < t.size(); i++) {
            if (t.node(i) instanceof Ast.Ident id && id.name.equals(text) && n-- == 0) return i;
        }
        throw new AssertionError(text);
    }

    @Test
    void droppingAnExpressionThatUsesAHelperIsJudgedWithTheHelper() {
        Source user = program("a.cs", "int x = 1;\nConsole.WriteLine(x);");
        LunexScript.Analysis a = analyze(user, STORAGE);
        BlockTree t = BlockTree.of(a.syntax());
        BlockDrop drop = new BlockDrop(t, a.check(), BlockView.build(t, a.check()), List.of(STORAGE), DECLS);
        int slot = -1;
        for (int i = 0; i < t.size(); i++) if (t.node(i) instanceof Ast.Expr e && user.slice(e.span()).equals("1")) slot = i;
        assertInstanceOf(BlockDrop.Edit.class, drop.judge(new BlockDrop.Code(null, "Storage.Half(4)"), new BlockDrop.Slot(slot)));
        assertInstanceOf(BlockDrop.Refuse.class, drop.judge(new BlockDrop.Code(null, "Storage.Kind.Ore"), new BlockDrop.Slot(slot)), "型が違う");
    }

    @Test
    void extractingInsideAHelperMakesAStaticMethod() {
        BlockTree t = BlockTree.of(Parser.parse(new Source("Log.cs", """
                public static class Log {
                    public static void Two(int n) {
                        Console.WriteLine(n);
                        Console.WriteLine(Storage.Half(n));
                    }
                }
                """)));
        String list = t.lists().stream().filter(l -> l.items().size() == 2).findFirst().orElseThrow().ref();
        Refactor.Result r = Refactor.extract(t, LunexScript.analyzeFile(t.parsed(), List.of(STORAGE), DECLS).check(), List.of(STORAGE), DECLS, list, 1, 1, "Show");
        assertTrue(r.ok(), r.reason() + " " + r.detail());
        assertTrue(r.text().contains("static void Show(int n)"), r.text());
        assertEquals(List.of(), analyze(new Source("Log.cs", r.text()), STORAGE).diagnostics());
    }

    // ==========================================
    // ファイルをまたぐ名前の変更
    // ==========================================

    private static Refactor.Everywhere rename(Source open, String from, int n, String to, Source... files) {
        BlockTree t = BlockTree.of(Parser.parse(open));
        return Refactor.renameAll(t, List.of(files), p -> DECLS, find(t, from, n), to);
    }

    @Test
    void renamingAHelperMemberChangesEveryFileThatUsesIt() {
        Source a = program("a.cs", "int Half = 3; // Half\nConsole.WriteLine(Storage.Half(Half));");
        Source b = program("b.cs", "Console.WriteLine($\"Half {Storage.Half(2)}\");");
        Source other = program("c.cs", "int Half = 1;\nConsole.WriteLine(Half);");
        Refactor.Everywhere r = rename(STORAGE, "Half", 0, "HalfOf", a, b, other);
        assertTrue(r.ok(), r.reason() + " " + r.detail());
        assertEquals(List.of("a.cs", "b.cs"), r.others("lib/Storage.cs"));
        assertEquals(STORAGE.text().replace("Half(", "HalfOf("), r.texts().get("lib/Storage.cs"));
        assertEquals(a.text().replace("Storage.Half(", "Storage.HalfOf("), r.texts().get("a.cs"), "同じ名前の変数とコメントは変えない");
        assertEquals(b.text().replace("Storage.Half(", "Storage.HalfOf("), r.texts().get("b.cs"), "文字列の中は変えない");

        // 使う側のファイルから始めても同じ
        Refactor.Everywhere from = rename(a, "Half", 1, "HalfOf", STORAGE, b, other);
        assertEquals(r.texts(), from.ok() ? from.texts() : Map.of(from.reason(), from.detail()));
    }

    @Test
    void renamingTypesMembersAndParametersReachesNamedArguments() {
        Source a = program("a.cs", "var s = new Storage.Slot(Name: \"a\", Count: 1);\nConsole.WriteLine(s.Count + Storage.Half(n: 4));\nConsole.WriteLine(Storage.Kind.Ore);");
        assertEquals(a.text().replace("Count", "Amount"), rename(STORAGE, "Count", 0, "Amount", a).texts().get("a.cs"));
        assertEquals(a.text().replace("(n:", "(value:"), rename(STORAGE, "n", 0, "value", a).texts().get("a.cs"));
        // enum の項目・型・補助クラスの名前は変えられない（クラスはファイルの名前と一緒に変える必要がある）
        assertEquals("not_renamable", rename(STORAGE, "Ore", 0, "Metal", a).reason());
        assertEquals("not_renamable", rename(STORAGE, "Slot", 0, "Box", a).reason());
        assertEquals("not_renamable", rename(a, "Storage", 0, "Store", STORAGE).reason());
    }

    /** 自作ブロックの引数（PC-7c）: ラベルの差し込みと、ほかのファイルの名前付き引数が一緒に変わる。 */
    @Test
    void renamingABlockParameterAlsoChangesItsLabel() {
        Source lib = new Source("Log.cs", """
                public static class Log {
                    [Block("{text} を {times} 回書く")]
                    public static void Say(string text, int times = 1) {
                        for (int i = 0; i < times; i++) Console.WriteLine(text);
                    }

                    [Block("{times} 回休む")]
                    public static void Rest(int times) {
                    }
                }
                """);
        Source a = program("a.cs", "Log.Say(\"times\", times: 2);\nLog.Rest(times: 3);");
        String wanted = LunexScript.format(new Source("Log.cs", lib.text().replace("{times} 回書く", "{count} 回書く").replace("int times = 1", "int count = 1").replace("i < times", "i < count")));
        Refactor.Everywhere r = rename(lib, "times", 0, "count", a);
        assertTrue(r.ok(), r.reason() + " " + r.detail());
        assertEquals(wanted, r.texts().get("Log.cs"), "もう 1 つのブロックの同じ名前は変えない");
        assertEquals(a.text().replace("Say(\"times\", times:", "Say(\"times\", count:"), r.texts().get("a.cs"));
        // 使う側の名前付き引数から始めても、本体の中の参照から始めても同じ
        Refactor.Everywhere from = rename(a, "times", 0, "count", lib);
        assertTrue(from.ok(), from.reason() + " " + from.detail());
        assertEquals(r.texts().get("a.cs"), from.texts().get("a.cs"));
        assertEquals(wanted, LunexScript.format(new Source("Log.cs", from.texts().get("Log.cs"))));
        assertEquals(wanted, rename(lib, "times", 1, "count", a).texts().get("Log.cs"));
    }

    @Test
    void renamesThatWouldChangeMeaningAreRefusedAsAWhole() {
        Source a = program("a.cs", "Console.WriteLine(Storage.Half(2));");
        assertEquals("captured", rename(STORAGE, "Half", 0, "Quarter", a).reason(), "同じ名前がもうある");
        assertEquals("bad_name", rename(STORAGE, "Half", 0, "class", a).reason());
        Source broken = new Source("b.cs", a.text().replace(");", ""));
        Refactor.Everywhere r = rename(STORAGE, "Half", 0, "HalfOf", a, broken);
        assertEquals("other_file_syntax", r.reason(), "使っているかもしれないファイルが読めない");
        assertEquals("b.cs", r.detail());
        assertEquals(Map.of(), r.texts());
        assertTrue(rename(STORAGE, "Max", 0, "Limit", a, broken).ok(), "名前の出てこないファイルは関係ない");
        // 型の誤りが前からあるファイルでも、増えなければ変えられる
        Source typo = program("d.cs", "int x = \"a\";\nConsole.WriteLine(Storage.Half(2));");
        assertTrue(rename(STORAGE, "Half", 0, "HalfOf", typo).ok());
        // 新しい名前をすでに（誤って）使っているファイルでは、意味が変わる
        Source early = program("e.cs", "Console.WriteLine(Storage.HalfOf(2));");
        assertEquals("captured", rename(STORAGE, "Half", 0, "HalfOf", early).reason());
        // 誤りにはならないが、ローカルの名前に隠されて別のものを呼ぶようになる
        Source hidden = new Source("Mix.cs", """
                public static class Mix {
                    public static int Half(int n) => n / 2;

                    public static int Both(int n) {
                        Func<int, int> same = x => x;
                        return Half(n) + same(n);
                    }
                }
                """);
        assertEquals(List.of(), analyze(hidden).diagnostics());
        assertEquals("captured", rename(hidden, "Half", 0, "same").reason());
    }

    @Test
    void renamingALocalNameStaysInTheFile() {
        Source a = program("a.cs", "int count = Storage.Max;\nConsole.WriteLine(count);");
        Refactor.Everywhere r = rename(a, "count", 0, "total", STORAGE, program("b.cs", "int count = 1;\nConsole.WriteLine(count);"));
        assertTrue(r.ok(), r.reason());
        assertEquals(List.of(), r.others("a.cs"));
        assertEquals(a.text().replace("count", "total"), r.texts().get("a.cs"));
        // 1 ファイルだけの入口は、ほかのファイルの宣言を変えない
        BlockTree t = BlockTree.of(Parser.parse(a));
        assertEquals("other_files", Refactor.rename(t, LunexScript.analyzeFile(t.parsed(), List.of(STORAGE), DECLS).check(), List.of(STORAGE), DECLS, find(t, "Max", 0), "Limit").reason());
    }

    /** どの名前を変えても、失敗するか、すべてのファイルの診断が変わらないかのどちらか。 */
    @Test
    void everyRenameKeepsEveryFileValid() {
        Source even = new Source("Even.cs", "public static class Even {\n    public const int A = Odd.B + 1;\n\n    public static bool Is(int n) => n == 0 || Odd.Is(n - 1);\n}\n");
        Source odd = new Source("Odd.cs", "public static class Odd {\n    public const int B = 1;\n\n    public static bool Is(int n) => n != 0 && Even.Is(n - 1);\n}\n");
        Source user = program("a.cs", "int n = Even.A;\nConsole.WriteLine(Even.Is(n: n) || Odd.Is(Odd.B));");
        List<Source> all = List.of(even, odd, user);
        int done = 0;
        for (Source open : all) {
            BlockTree t = BlockTree.of(Parser.parse(open));
            for (int i = 0; i < t.size(); i++) {
                if (!(t.node(i) instanceof Ast.Ident)) continue;
                Refactor.Everywhere r = Refactor.renameAll(t, all, p -> DECLS, i, "Fresh");
                if (!r.ok()) continue;
                done++;
                List<Source> after = new ArrayList<>();
                for (Source f : all) after.add(new Source(f.name(), r.texts().getOrDefault(f.name(), f.text())));
                for (Source f : after) assertEquals(List.of(), LunexScript.analyzeFile(Parser.parse(f), after, DECLS).diagnostics(), f.text());
            }
        }
        assertTrue(done >= 20, "変えられた名前 " + done);
    }
}
