package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.edit.BlockCaption;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.run.Snapshot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 自作ブロック（属性 {@code [Block("…")]}。PK-2。DESIGN_PLAN.md B §4.18）。C# との照合は {@link CSharpAgreementTest}。 */
class ScriptOwnBlockTest {

    private static final ScriptLedger LEDGER = ScriptLedger.fromRegistries();
    private static final Declarations COMPUTER = LedgerDeclarations.of(HostKind.COMPUTER);

    static final String PROGRAM = """
            public class Program : ComputerScript {
                public override void Main() {
                    Greet();
                    Say("a", times: 2);
                    Console.WriteLine(Twice(3) + Plain(1));
                    Later();
                }

                // 上のコメント
                [Block("あいさつする")]
                void Greet() {
                    Console.WriteLine("hello");
                }

                [Block("{text} を {times} 回言う")]
                private void Say(string text, int times = 1) {
                    for (int i = 0; i < times; i++) {
                        Console.WriteLine(text);
                    }
                }

                [Block("{n} の 2 倍")]
                int Twice(int n) => n * 2;

                [Block("あとで数える")]
                async Task Later() {
                    int count = 0;
                    while (true) {
                        await Wait(1);
                        count++;
                        Console.WriteLine(count);
                    }
                }

                int Plain(int n) => n;
            }
            """;

    private static String program(String members) {
        return "public class Program : ComputerScript {\n" + members + "\npublic override void Main() {\n}\n}\n";
    }

    // ==========================================
    // 診断
    // ==========================================

    /** 誤り 1 つに診断 1 つ。指す文字も決めたもの。 */
    @Test
    void misuseGetsOneIntendedDiagnosticAtTheRightPlace() {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("[Obsolete] void F() { }", "unknown_attribute:Obsolete");
        cases.put("[Obsolete(\"a\", (1))] void F() { }", "unknown_attribute:Obsolete");
        cases.put("[BlockAttribute(\"a\")] void F() { }", "unknown_attribute:BlockAttribute");
        cases.put("[Lunex.Block(\"a\")] void F() { }", "unknown_attribute:Lunex.Block");
        cases.put("[method: Block(\"a\")] void F() { }", "unknown_attribute:method:");
        cases.put("[Block] void F() { }", "block_label_literal:Block");
        cases.put("[Block(\"a\" + \"b\")] void F() { }", "block_label_literal:Block");
        cases.put("const string L = \"a\"; [Block(L)] void F() { }", "block_label_literal:Block");
        cases.put("[Block(\"a\")] [Block(\"b\")] void F() { }", "attribute_repeated:Block");
        cases.put("[Block(\"a\"), Block(\"b\")] void F() { }", "attribute_repeated:Block");
        cases.put("[Block(\"a\")] int x = 0;", "attribute_place:[");
        cases.put("[Block(\"a\")] enum E { A }", "attribute_place:[");
        cases.put("void G() { [Block(\"a\")] void F() { } F(); }", "attribute_place:[Block(\"a\")]");
        cases.put("record R(int A) { [Block(\"a\")] public int F() => A; }", "attribute_place:[Block(\"a\")]");
        cases.put("[Block(\"x {n\")] void F(int n) { }", "block_label_syntax:{n");
        cases.put("[Block(\"  \")] void F() { }", "block_label_text:  ");
        cases.put("[Block(\"a\\nb\")] void F() { }", "block_label_text:\"a\\nb\"");
        cases.put("[Block(\"x {m} y\")] void F() { }", "block_label_unknown:{m}");
        cases.put("[Block(\"\\\"x {m}\")] void F() { }", "block_label_unknown:\"\\\"x {m}\"");
        cases.put("[Block(\"x {n} {n}\")] void F(int n) { }", "block_label_repeated:{n}");
        cases.put("[Block(\"x\")] void F(int n) { }", "block_label_missing:\"x\"");
        List<String> wrong = new ArrayList<>();
        cases.forEach((members, expected) -> {
            String text = program(members);
            List<String> got = new ArrayList<>();
            for (Diagnostic d : LunexScript.analyze(text, COMPUTER).diagnostics()) got.add(d.code().id() + ":" + text.substring(d.span().start(), d.span().end()));
            if (!got.equals(List.of(expected))) wrong.add(members + " -> " + got);
        });
        assertEquals(List.of(), wrong);
        // 入口には付けられない。省ける引数はラベルになくてよい
        String main = "public class Program : ComputerScript {\n[Block(\"a\")]\npublic override void Main() {\n}\n}\n";
        assertEquals(List.of("attribute_place"), LunexScript.analyze(main, COMPUTER).diagnostics().stream().map(d -> d.code().id()).toList());
        assertEquals(List.of(), LunexScript.analyze(program("[Block(\"x\")] void F(int n = 1) { }"), COMPUTER).diagnostics());
    }

    /** 入力の途中で落ちない。文の頭の {@code [a, b] = …} は今までどおり式として読む。 */
    @Test
    void everyPrefixAndBracketStatementIsReadWithoutFailing() {
        String line = "[Block(\"a {n}\")] private int F(int n) => n;";
        for (int i = 1; i <= line.length(); i++) {
            LunexScript.analyze("public class Program : ComputerScript {\n" + line.substring(0, i), COMPUTER);
            LunexScript.analyze(program(line.substring(0, i)), COMPUTER);
        }
        String body = "public class Program : ComputerScript {\npublic override void Main() {\nint a = 1;\nint b = 2;\n[a, b] = [b, a];\n}\n}\n";
        assertTrue(LunexScript.analyze(body, COMPUTER).diagnostics().stream().noneMatch(d -> d.code().id().contains("attribute")));
    }

    // ==========================================
    // 書式
    // ==========================================

    @Test
    void theAttributeGetsItsOwnLineAndCommentsStay() {
        assertEquals(PROGRAM, ScriptTestSupport.format(PROGRAM));
        String messy = program("// 前\n[ Block( \"a\" ) , ] // 横\n// 間\n/* 中 */ private void F() { }\n[Block(@\"b\\\")] void G() { }\n[Block(/* 字 */ \"c\")] void H() { }");
        String once = ScriptTestSupport.format(messy);
        assertTrue(once.contains("    // 前\n    [Block(\"a\")] // 横\n    // 間\n    /* 中 */\n    private void F()"), once);
        assertTrue(once.contains("    [Block(@\"b\\\")]\n    void G()"), once);
        for (String c : List.of("// 前", "// 横", "// 間", "/* 中 */", "/* 字 */")) assertEquals(once.indexOf(c), once.lastIndexOf(c), c);
        for (String c : List.of("// 前", "// 横", "// 間", "/* 中 */", "/* 字 */")) assertTrue(once.contains(c), c + "\n" + once);
        assertEquals(once, ScriptTestSupport.format(once), "もう一度書式化しても同じ");
        assertFalse(LunexScript.analyze(once, COMPUTER).hasErrors());
    }

    // ==========================================
    // 実行に影響しない
    // ==========================================

    @Test
    void changingOnlyTheLabelKeepsTheProgramAndItsSavedState() {
        CompiledProgram before = ScriptRunner.compile(PROGRAM);
        String changed = PROGRAM.replace("[Block(\"あとで数える\")]", "[Block(\"count up later\")]");
        String removed = PROGRAM.replaceAll("(?m)^ *\\[Block\\(.*\\)]\n", "");
        String added = PROGRAM.replace("    int Plain", "    [Block(\"{n} のまま\")]\n    int Plain");
        assertFalse(removed.contains("Block"));
        for (String next : List.of(changed, removed, added)) {
            assertNotEquals(PROGRAM, next);
            ScriptRunner r = ScriptRunner.start(PROGRAM);
            r.ticks(3);
            int seen = r.logs.size();
            CompiledProgram after = ScriptRunner.compile(next);
            assertEquals(before.id(), after.id());
            assertInstanceOf(Snapshot.Restored.class, r.saveAndRestore(after));
            r.ticks(2);
            int last = Integer.parseInt(r.logs.get(seen - 1));
            assertTrue(last > 0, r.logs.toString());
            assertEquals(List.of(String.valueOf(last + 1), String.valueOf(last + 2)), r.logs.subList(seen, r.logs.size()), "続きから数える");
            assertEquals(List.of(), r.errorIds());
        }
        assertNotEquals(before.id(), ScriptRunner.compile(PROGRAM.replace("n * 2", "n * 3")).id());
    }

    // ==========================================
    // ブロック
    // ==========================================

    private record Page(String text, BlockTree tree, LunexScript.Analysis analysis, BlockView.View view) {
        static Page of(String text) {
            return of(new Source("startup.cs", text));
        }

        static Page of(Source file, Source... helpers) {
            LunexScript.Analysis a = LunexScript.analyzeFile(Parser.parse(file), List.of(helpers), COMPUTER);
            BlockTree t = BlockTree.of(a.syntax());
            return new Page(file.text(), t, a, BlockView.build(t, a.check(), LEDGER.blockForms(LEDGER.full(HostKind.COMPUTER)), a.source().text()));
        }

        /** {@code fragment} と書いたブロックの見出しの行（部品はコードの文字、欄は [ ]）。 */
        List<String> lines(String fragment, boolean ja) {
            List<String> out = new ArrayList<>();
            find(view, v -> {
                if (!text.substring(v.start(), v.end()).startsWith(fragment) || v.caption() == null || !out.isEmpty()) return;
                for (List<BlockCaption.Piece> row : v.caption().lines(ja)) {
                    StringBuilder sb = new StringBuilder();
                    for (BlockCaption.Piece p : row) {
                        switch (p) {
                            case BlockCaption.Words w -> sb.append(w.text());
                            case BlockCaption.Default d -> sb.append('(').append(d.value()).append(')');
                            case BlockCaption.Receiver r -> sb.append("RECEIVER");
                            case BlockCaption.Ref r -> {
                                switch (BlockCaption.resolve(v, r)) {
                                    case BlockView.Name n -> sb.append(n.text());
                                    case BlockView.Var x -> sb.append(x.name());
                                    case BlockView.Slot s -> sb.append('[').append(text, s.child().start(), s.child().end()).append(']');
                                    default -> sb.append("BODY");
                                }
                            }
                        }
                    }
                    out.add(sb.toString());
                }
            });
            return out;
        }

        private static void find(BlockView.View v, java.util.function.Consumer<BlockView.View> f) {
            f.accept(v);
            for (List<BlockView.Part> row : v.rows()) {
                for (BlockView.Part p : row) {
                    if (p instanceof BlockView.Slot s && s.child() != null) find(s.child(), f);
                    else if (p instanceof BlockView.Body b) b.items().forEach(i -> find(i, f));
                }
            }
        }
    }

    @Test
    void callsAndDefinitionsShowTheLabel() {
        Page p = Page.of(PROGRAM);
        assertEquals(List.of(), p.analysis().diagnostics());
        assertEquals(List.of("あいさつする"), p.lines("Greet()", true));
        assertEquals(List.of("あいさつする"), p.lines("Greet()", false), "書いた人の 1 つの言語");
        assertEquals(List.of("[\"a\"] を [2] 回言う"), p.lines("Say(\"a\"", true));
        assertEquals(List.of("[3] の 2 倍"), p.lines("Twice(3)", true));
        assertEquals(List.of(), p.lines("Plain(1)", true), "ラベルがなければコードの形");
        List<String> definition = p.lines("[Block(\"{n} の 2 倍", true);
        assertEquals("ブロック \"{n} の 2 倍\"", definition.get(0));
        assertTrue(definition.get(1).startsWith("関数 Twice"), definition.toString());
        assertEquals("block \"{n} の 2 倍\"", p.lines("[Block(\"{n} の 2 倍", false).get(0));
        // ラベルに誤りがあれば、呼び出しはコードの形
        assertEquals(List.of(), Page.of(PROGRAM.replace("{n} の 2 倍", "2 倍")).lines("Twice(3)", true));
    }

    // ==========================================
    // 補助クラス（PC-7c）
    // ==========================================

    private static final Source TOOLS = new Source("lib/Tools.cs", """
            public static class Tools {
                public enum Side { Left, Right }

                [Block("{side} へ {n} 回鳴らす")]
                public static void Ring(Side side, int n = 1) {
                    Beep(n);
                }

                [Block("内側 {n}")]
                private static void Beep(int n) {
                    Console.WriteLine(n);
                }

                [Block("少し待つ")]
                public static async Task Pause() {
                    await Server.Wait(1);
                }

                [Block("{n} は多い")]
                public static bool Many(int n) => n > 9;

                public static int Plain(int n) => n;
            }
            """);

    private static Source user(String body) {
        return new Source("startup.cs", "public class Program : ComputerScript {\n    public override void Main() {\n" + body.indent(8) + "    }\n}\n");
    }

    @Test
    void callsToHelperClassesShowTheLabelToo() {
        // 前のファイルが長くても短くても、ラベルと引数の文字は補助クラスのファイルから読む
        for (String pad : List.of("", "// " + "長い".repeat(500) + "\n")) {
            Source file = user(pad + "Tools.Ring(Tools.Side.Left, n: 3);\nTools.Ring(Tools.Side.Right);\nTools.Pause();\nbool b = Tools.Many(2);\nint p = Tools.Plain(1);\nFunc<int, bool> f = Tools.Many;");
            Page p = Page.of(file, new Source("lib/A.cs", "public static class A { }"), TOOLS);
            assertEquals(List.of(), p.analysis().diagnostics());
            for (boolean ja : new boolean[]{true, false}) {
                assertEquals(List.of("[Tools.Side.Left] へ [3] 回鳴らす"), p.lines("Tools.Ring(Tools.Side.Left", ja), "クラスの名前は見せない");
                assertEquals(List.of("[2] は多い"), p.lines("Tools.Many(2)", ja));
            }
            assertEquals(List.of("[Tools.Side.Right] へ (1) 回鳴らす"), p.lines("Tools.Ring(Tools.Side.Right", true));
            assertEquals(List.of("少し待つ（待たずに始める）"), p.lines("Tools.Pause()", true));
            assertEquals(List.of("少し待つ"), Page.of(user("async Task F() {\n    await Tools.Pause();\n}\nF();"), TOOLS).lines("Tools.Pause()", true));
            assertEquals(List.of(), p.lines("Tools.Plain(1)", true), "ラベルがなければコードの形");
            assertEquals(List.of(), p.lines("Tools.Many;", true), "呼び出さずに渡すときはコードの形");
        }
        // 補助クラスを開いたとき
        Page own = Page.of(TOOLS);
        assertEquals(List.of(), own.analysis().diagnostics());
        assertEquals(List.of("内側 [n]"), own.lines("Beep(n)", true));
        assertEquals("ブロック \"内側 {n}\"", own.lines("[Block(\"内側", true).get(0));
        // ラベルに誤りがあれば、使う側はコードの形で、使っている所に誤りが付く
        Page broken = Page.of(user("Tools.Ring(Tools.Side.Left);"), new Source("lib/Tools.cs", TOOLS.text().replace("{side} へ", "へ")));
        assertEquals(List.of(), broken.lines("Tools.Ring(", true));
        assertEquals(List.of("library_errors"), broken.analysis().ownDiagnostics().stream().map(d -> d.code().id()).toList());
    }

    /** ラベルの誤りの位置は、補助クラスのファイルの行と列。 */
    @Test
    void labelMistakesInAHelperPointIntoTheHelper() {
        Source bad = new Source("lib/Tools.cs", "public static class Tools {\n    [Block(\"a {m} b\")]\n    public static void F() { }\n}\n");
        LunexScript.Analysis own = LunexScript.analyzeFile(Parser.parse(bad), List.of(), COMPUTER);
        assertEquals(List.of("block_label_unknown"), own.diagnostics().stream().map(d -> d.code().id()).toList());
        assertEquals("{m}", own.source().slice(own.diagnostics().get(0).span()));
        LunexScript.Analysis used = LunexScript.analyze(user("Tools.F();"), List.of(bad), COMPUTER);
        assertEquals(List.of("lib/Tools.cs:2:15"), used.diagnostics().stream().map(d -> used.source().locate(d.span().start())).toList());
        assertEquals("{m}", used.source().slice(used.diagnostics().get(0).span()));
    }

    @Test
    void changingOnlyALabelOfAHelperKeepsTheSavedState() {
        String main = "public class Program : ComputerScript {\n    public override async Task Main() {\n        int n = 0;\n        while (true) {\n            await Tools.Pause();\n            n++;\n            Console.WriteLine(n);\n        }\n    }\n}\n";
        CompiledProgram before = LunexScript.compile(Source.of(main), List.of(TOOLS), ScriptRunner.ASYNC_DECLS);
        for (String next : List.of(TOOLS.text().replace("少し待つ", "a moment"), TOOLS.text().replaceAll("(?m)^ *\\[Block\\(.*\\)]\n", ""))) {
            assertNotEquals(TOOLS.text(), next);
            assertEquals(before.id(), LunexScript.compile(Source.of(main), List.of(new Source("lib/Tools.cs", next)), ScriptRunner.ASYNC_DECLS).id());
        }
    }

    @Test
    void theLabelCanBeEditedFromTheBlock() {
        Page p = Page.of(PROGRAM);
        int label = -1;
        for (int i = 0; i < p.tree().size(); i++) if (p.tree().node(i) instanceof Ast.StringLit s && s.value.equals("あいさつする")) label = i;
        BlockEdit.Result r = BlockEdit.apply(p.tree(), new BlockEdit.Replace(label, "\"手を振る\""));
        assertTrue(r.ok(), r.reason() + r.detail());
        assertEquals(PROGRAM.replace("あいさつする", "手を振る"), ScriptTestSupport.format(r.text()));
        assertFalse(BlockEdit.apply(p.tree(), new BlockEdit.Replace(label, "1 + 2")).ok(), "文字列でなければ置けない");
    }

    // ==========================================
    // 名前の変更・補完
    // ==========================================

    @Test
    void renamingAParameterFollowsIntoTheLabel() {
        Page p = Page.of(PROGRAM);
        for (int occurrence : new int[]{0, 1}) {
            int seen = 0;
            for (int i = 0; i < p.tree().size(); i++) {
                if (!(p.tree().node(i) instanceof Ast.Ident id) || !id.name.equals("text") || seen++ != occurrence) continue;
                Refactor.Result r = Refactor.rename(p.tree(), p.analysis().check(), COMPUTER, i, "message");
                assertTrue(r.ok(), r.reason() + r.detail());
                assertEquals(PROGRAM.replace("{text} を", "{message} を").replace("string text", "string message").replace("WriteLine(text)", "WriteLine(message)"), r.text());
            }
            assertEquals(2, seen);
        }
        // 別の関数の同じ名前の引数は、ラベルも変えない
        for (int i = 0; i < p.tree().size(); i++) {
            if (p.tree().node(i) instanceof Ast.Param a && a.name.name.equals("n") && p.tree().parent(a) instanceof Ast.FunctionDecl f && f.name.name.equals("Plain")) {
                assertTrue(Refactor.rename(p.tree(), p.analysis().check(), COMPUTER, p.tree().id(a.name), "m").text().contains("[Block(\"{n} の 2 倍\")]"));
            }
        }
    }

    @Test
    void completionOffersOnlyTheAttributeAtAMemberBracket() {
        record At(String text, boolean attribute) {
        }
        for (At a : List.of(new At(program("[|"), true), new At(program("[Bl|\nvoid F() { }"), true), new At(program("int x = 0;\n[|"), true),
                new At(program("void F() { [| }"), false), new At(program("int[] x = [|"), false))) {
            int at = a.text().indexOf('|');
            List<String> labels = Completion.complete(Source.of(a.text().replace("|", "")), at, COMPUTER).items().stream().map(Completion.Item::label).toList();
            assertEquals(a.attribute(), labels.equals(List.of("Block")), a.text() + labels);
        }
    }
}
