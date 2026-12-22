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
    private static final Declarations MACHINE = LedgerDeclarations.of(HostKind.MACHINE);

    static final String PROGRAM = """
            public class Program : MachineScript {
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
        return "public class Program : MachineScript {\n" + members + "\npublic override void Main() {\n}\n}\n";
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
            for (Diagnostic d : LunexScript.analyze(text, MACHINE).diagnostics()) got.add(d.code().id() + ":" + text.substring(d.span().start(), d.span().end()));
            if (!got.equals(List.of(expected))) wrong.add(members + " -> " + got);
        });
        assertEquals(List.of(), wrong);
        // 入口には付けられない。省ける引数はラベルになくてよい
        String main = "public class Program : MachineScript {\n[Block(\"a\")]\npublic override void Main() {\n}\n}\n";
        assertEquals(List.of("attribute_place"), LunexScript.analyze(main, MACHINE).diagnostics().stream().map(d -> d.code().id()).toList());
        assertEquals(List.of(), LunexScript.analyze(program("[Block(\"x\")] void F(int n = 1) { }"), MACHINE).diagnostics());
    }

    /** 入力の途中で落ちない。文の頭の {@code [a, b] = …} は今までどおり式として読む。 */
    @Test
    void everyPrefixAndBracketStatementIsReadWithoutFailing() {
        String line = "[Block(\"a {n}\")] private int F(int n) => n;";
        for (int i = 1; i <= line.length(); i++) {
            LunexScript.analyze("public class Program : MachineScript {\n" + line.substring(0, i), MACHINE);
            LunexScript.analyze(program(line.substring(0, i)), MACHINE);
        }
        String body = "public class Program : MachineScript {\npublic override void Main() {\nint a = 1;\nint b = 2;\n[a, b] = [b, a];\n}\n}\n";
        assertTrue(LunexScript.analyze(body, MACHINE).diagnostics().stream().noneMatch(d -> d.code().id().contains("attribute")));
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
        assertFalse(LunexScript.analyze(once, MACHINE).hasErrors());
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
            LunexScript.Analysis a = LunexScript.analyze(text, MACHINE);
            BlockTree t = BlockTree.of(a.syntax());
            return new Page(text, t, a, BlockView.build(t, a.check(), LEDGER.blockForms(LEDGER.full(HostKind.MACHINE))));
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
                Refactor.Result r = Refactor.rename(p.tree(), p.analysis().check(), MACHINE, i, "message");
                assertTrue(r.ok(), r.reason() + r.detail());
                assertEquals(PROGRAM.replace("{text} を", "{message} を").replace("string text", "string message").replace("WriteLine(text)", "WriteLine(message)"), r.text());
            }
            assertEquals(2, seen);
        }
        // 別の関数の同じ名前の引数は、ラベルも変えない
        for (int i = 0; i < p.tree().size(); i++) {
            if (p.tree().node(i) instanceof Ast.Param a && a.name.name.equals("n") && p.tree().parent(a) instanceof Ast.FunctionDecl f && f.name.name.equals("Plain")) {
                assertTrue(Refactor.rename(p.tree(), p.analysis().check(), MACHINE, p.tree().id(a.name), "m").text().contains("[Block(\"{n} の 2 倍\")]"));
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
            List<String> labels = Completion.complete(Source.of(a.text().replace("|", "")), at, MACHINE).items().stream().map(Completion.Item::label).toList();
            assertEquals(a.attribute(), labels.equals(List.of("Block")), a.text() + labels);
        }
    }
}
