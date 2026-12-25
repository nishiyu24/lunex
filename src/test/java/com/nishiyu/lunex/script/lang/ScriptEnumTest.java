package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.run.EnumValue;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.run.Snapshot;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.AstDump;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PC-6a: {@code enum}。C# と同じ意味のものは {@link CSharpAgreementTest}・{@link CSharpRunTest} が本物の C# と比べる。
 * ここでは Lunex だけが決めること（診断の種類・整形・補完・説明・ブロック・保存・プログラムの ID）を確かめる。
 */
class ScriptEnumTest {

    /** クラスのメンバーと Main の本体からプログラムを作る。 */
    private static String program(String members, String body) {
        return "public class Program : ComputerScript {\n" + members + "\npublic override void Main() {\n" + body + "\n}\n}\n";
    }

    private static List<String> codes(String src) {
        List<String> out = new ArrayList<>();
        for (Diagnostic d : LunexScript.analyze(src, ScriptRunner.DECLS).diagnostics()) out.add(d.code().id());
        return out;
    }

    private static List<String> codes(String members, String body) {
        return codes(program(members, body));
    }

    // ==========================================
    // 検査
    // ==========================================

    @Test
    void misuseGetsTheIntendedDiagnostic() {
        Map<String[], String> cases = new LinkedHashMap<>();
        cases.put(new String[]{"", "enum E { A }"}, "enum_place");
        cases.put(new String[]{"enum E : int { A }", ""}, "enum_base");
        cases.put(new String[]{"enum E { A = 1.5 }", ""}, "enum_value");
        cases.put(new String[]{"const int K = 1; enum E { A = K }", ""}, "enum_value");
        cases.put(new String[]{"enum E { A, B = A }", ""}, "enum_value");
        cases.put(new String[]{"enum E { A = 1, B = 0, C }", ""}, "enum_duplicate_value");
        cases.put(new String[]{"enum E { A, A }", ""}, "duplicate_declaration");
        cases.put(new String[]{"enum E { A = 2147483647, B }", ""}, "constant_overflow");
        cases.put(new String[]{"enum E { A = 2147483647 + 1 }", ""}, "constant_overflow");
        cases.put(new String[]{"enum E { A = 1 / 0 }", ""}, "constant_division_by_zero");
        cases.put(new String[]{"enum Direction { A }", ""}, "type_name_taken");
        cases.put(new String[]{"enum List { A }", ""}, "type_name_taken");
        cases.put(new String[]{"enum Console { A }", ""}, "type_name_taken");
        cases.put(new String[]{"enum Program { A }", ""}, "type_name_taken");
        cases.put(new String[]{"enum E { A }", "var x = E;"}, "type_as_value");
        cases.put(new String[]{"", "Console.WriteLine(Direction);"}, "type_as_value");
        cases.put(new String[]{"enum E { A }", "E e = E.B;"}, "unknown_property");
        cases.put(new String[]{"enum E { A }", "E e = 0;"}, "type_mismatch");
        cases.put(new String[]{"enum E { A }", "int i = E.A;"}, "type_mismatch");
        cases.put(new String[]{"enum E { A } enum F { A }", "E e = F.A;"}, "type_mismatch");
        cases.put(new String[]{"enum E { A }", "E e = (E)1.5;"}, "invalid_cast");
        cases.put(new String[]{"enum E { A } enum F { A }", "F f = (F)E.A;"}, "invalid_cast");
        cases.put(new String[]{"enum E { A }", "Console.WriteLine(E.A + 1);"}, "operator_type");
        cases.put(new String[]{"enum E { A }", "Console.WriteLine(E.A == 0);"}, "no_overlap");
        cases.put(new String[]{"enum E { A }", "E e = E.A; e++;"}, "unary_operator_type");
        cases.put(new String[]{"enum E { A } public E Get() { return E.A; }", ""}, "inconsistent_accessibility");
        cases.put(new String[]{"protected enum E { A } internal E Get() { return E.A; }", ""}, "inconsistent_accessibility");
        cases.put(new String[]{"private enum E { A } public E Field;", ""}, "inconsistent_accessibility");
        cases.put(new String[]{"enum E { A } public void F(Dictionary<string, E> d) { }", ""}, "inconsistent_accessibility");
        cases.put(new String[]{"static enum E { A }", ""}, "modifier_not_allowed");
        List<String> wrong = new ArrayList<>();
        for (var e : cases.entrySet()) {
            List<String> got = codes(e.getKey()[0], e.getKey()[1]);
            if (!got.contains(e.getValue())) wrong.add(e.getKey()[0] + " @@ " + e.getKey()[1] + " → " + got + "（期待: " + e.getValue() + "）");
        }
        assertEquals(List.of(), wrong);
    }

    @Test
    void validUsesHaveNoDiagnostics() {
        assertEquals(List.of(), codes("""
                public enum Pub { A }
                internal enum Inn { A }
                protected enum Pro { A }
                enum Priv { A }
                public Pub P1() { return Pub.A; }
                internal Inn I1() { return Inn.A; }
                protected Pro R1() { return Pro.A; }
                Priv V1() { return Priv.A; }
                internal Pub P2() { return Pub.A; }
                const Pub K = Pub.A;
                Priv field;
                """, """
                Pub p = K;
                switch (V1()) {
                    case Priv.A:
                        break;
                }
                """));
    }

    @Test
    void anInternalClassAllowsPublicMembersOfInternalEnums() {
        // クラスが internal なら、public のメンバーも組み立ての外からは見えない（C# と同じ。CS0050 にならない）
        String src = "internal class Program : ComputerScript {\ninternal enum E { A }\npublic E Get() { return E.A; }\n"
                + "public override void Main() {\n}\n}\n";
        assertEquals(List.of(), codes(src));
    }

    @Test
    void enumTypesDisplayAndConstantsFold() {
        LunexScript.Analysis a = LunexScript.analyze(program("enum State { Idle, Walking = 5, Running }", """
                const State s = (State)6;
                var t = State.Idle;
                """), ScriptRunner.DECLS);
        assertEquals(List.of(), a.diagnostics());
        Type.EnumType state = null;
        for (var n : a.syntax().program().children()) {
            if (n instanceof Ast.ClassDecl c) {
                for (Ast.Stmt m : c.members) if (m instanceof Ast.EnumDecl e) state = (Type.EnumType) a.check().typeOf(e);
            }
        }
        assertNotNull(state);
        assertEquals("enum State { Idle = 0, Walking = 5, Running = 6 }", state.describe());
        assertEquals("Running", state.nameOf(6));
        assertNull(state.nameOf(7));
    }

    // ==========================================
    // 実行と保存
    // ==========================================

    @Test
    void programsRunWithEnumValues() {
        ScriptRunner r = ScriptRunner.start(program("enum E { A = 3, B }", """
                E e = (E)4;
                Console.WriteLine(e);
                Console.WriteLine((int)e + 1);
                Console.WriteLine(e > E.A);
                Console.WriteLine((E)100);
                Console.WriteLine(Direction.Back);
                """));
        r.ticks(1);
        assertEquals(List.of("B", "5", "True", "100", "Back"), r.logs);
    }

    @Test
    void theProgramIdFollowsEnumMembersAndValues() {
        // 値を変えれば別のプログラム（保存した値の意味が変わる。PROGRAM_CHANGED で拒む）
        CompiledProgram a = ScriptRunner.compile(program("enum E { A, B }", "E e = E.B;"));
        CompiledProgram b = ScriptRunner.compile(program("enum E { A, B }", "E e = E.B;"));
        CompiledProgram c = ScriptRunner.compile(program("enum E { A, B = 5 }", "E e = E.B;"));
        CompiledProgram d = ScriptRunner.compile(program("enum E { A, B, C }", "E e = E.B;"));
        assertEquals(a.id(), b.id());
        assertNotEquals(a.id(), c.id());
        assertNotEquals(a.id(), d.id());
        assertEquals(1, a.enums().size());
        // 台帳の enum を使うプログラムは、その項目と値を API の契約に入れる
        CompiledProgram dir = ScriptRunner.compile(program("", "Direction d = Direction.Up;"));
        assertTrue(dir.contract().stream().anyMatch(s -> s.startsWith("enum Direction: enum Direction { Up = 0,")), dir.contract().toString());
    }

    @Test
    void restoreRejectsAnUnknownEnumType() {
        ScriptRunner r = ScriptRunner.start(program("enum E { A, B }", """
                Tick += () => { };
                """).replace("Tick += () => { };", "RedstoneChanged += (side, power) => { };"));
        r.ticks(1);
        // 値を待たせたまま保存し、Direction のない宣言で復元すると、名前で引けずに拒む
        r.dispatch("RedstoneChanged", ScriptRunner.direction("Up"), 1);
        byte[] data = r.inst.save();
        Declarations noDirection = Declarations.standard()
                .opaque("Entity")
                .alias("HttpResponse", "{ bool Ok; int Status; string Body; string Error; }")
                .alias("Pos", "{ int X; int Y; int Z; }")
                .namespace("Http")
                .member("Http", "Get", "Task<HttpResponse> (string url)")
                .event(null, "RedstoneChanged", "Action<int, int>")
                .event(null, "Seen", "Action<Entity, int>")
                .event(null, "Ping", "Action<int>")
                .event(null, "Message", "Action<string>")
                .global("echo", "void (string text)")
                .entry("void ()", "ComputerScript")
                .build();
        var natives = com.nishiyu.lunex.script.lang.run.Natives.standard(noDirection)
                .subscription(null, c -> null).global("echo", c -> null)
                .function("Http", "Get", c -> null).build();
        Snapshot.Result res = ScriptInstance.restore(r.program, natives, r, r.limits, data);
        Snapshot.Rejected rejected = assertInstanceOf(Snapshot.Rejected.class, res);
        assertEquals(Snapshot.Reason.UNRESOLVED_REFERENCE, rejected.reason(), rejected.toString());
    }

    @Test
    void enumValuesCompareByTypeAndValue() {
        Type.EnumType e1 = new Type.EnumType("E", Map.of("A", 0));
        Type.EnumType e2 = new Type.EnumType("E", Map.of("A", 0));
        Type.EnumType f = new Type.EnumType("F", Map.of("A", 0));
        assertEquals(new EnumValue(e1, 0), new EnumValue(e2, 0));
        assertNotEquals(new EnumValue(e1, 0), new EnumValue(f, 0));
        assertEquals("A", new EnumValue(e1, 0).text());
        assertEquals("7", new EnumValue(e1, 7).text());
    }

    // ==========================================
    // 整形・編集
    // ==========================================

    @Test
    void formatterKeepsShortEnumsOnOneLineAndBreaksLongOnes() {
        String src = program("""
                enum A { X, Y = 2, }
                public enum B {
                    // 最初
                    P = 1 << 2,

                    Q,
                    R
                };
                """, "");
        String out = ScriptTestSupport.format(src);
        assertTrue(out.contains("    enum A { X, Y = 2 }\n"), out);
        assertTrue(out.contains("    public enum B {\n        // 最初\n        P = 1 << 2,\n\n        Q,\n        R\n    }\n"), out);
        assertFalse(out.contains("};"), out);
        assertEquals(out, ScriptTestSupport.format(out), "整形は 2 回目で変わらない");
        String dump = AstDump.dump(ScriptTestSupport.parseClean(src).program());
        assertTrue(dump.contains("(enum public B [{ #前\"最初\" (member P (<< 1 2))} (member Q _) (member R _)])"), dump);
    }

    @Test
    void completionListsEnumMembersInDeclarationOrder() {
        String src = program("enum State { Walking, Idle }", "State s = State.|");
        int at = src.indexOf('|');
        Completion.Result r = Completion.complete(Source.of(src.replace("|", "")), at, ScriptRunner.DECLS);
        assertEquals(List.of("Walking", "Idle"), r.items().stream().map(Completion.Item::label).toList());
        assertTrue(r.items().stream().allMatch(i -> i.kind() == Completion.ItemKind.CONSTANT));

        String dir = program("", "var d = Direction.|");
        Completion.Result rd = Completion.complete(Source.of(dir.replace("|", "")), dir.indexOf('|'), ScriptRunner.DECLS);
        assertEquals("Up", rd.items().get(0).label());
        assertEquals("Direction.Up", rd.items().get(0).qualified());

        String top = program("enum State { A }", "St|");
        Completion.Result rt = Completion.complete(Source.of(top.replace("|", "")), top.indexOf('|'), ScriptRunner.DECLS);
        assertTrue(rt.items().stream().anyMatch(i -> i.label().equals("State") && i.kind() == Completion.ItemKind.TYPE),
                rt.items().toString());
    }

    @Test
    void hoverNamesEnumMembersAndTypes() {
        String src = program("enum State { Idle }", "var d = Direction.Up; var s = State.Idle;");
        Source s = Source.of(src);
        Hover.Info up = Hover.at(s, src.indexOf("Up;"), ScriptRunner.DECLS);
        assertEquals("Direction.Up", up.qualified());
        assertEquals("Direction", up.type());
        Hover.Info state = Hover.at(s, src.indexOf("State.Idle"), ScriptRunner.DECLS);
        assertEquals("TYPE", state.kind());
        assertEquals("State", state.type());
    }

    @Test
    void blocksShowEnumsAndRenamingATypeIsRefused() {
        String src = program("enum State { Idle, Walking = 1 + 1 }", "State s = State.Idle;");
        LunexScript.Analysis a = LunexScript.analyze(src, ScriptRunner.DECLS);
        BlockTree tree = BlockTree.of(a.syntax());
        BlockView.View view = BlockView.build(tree, a.check());
        String text = flatten(view);
        assertTrue(text.contains("enum State { Idle , Walking = 1 + 1 }"), text);
        // 型の名前の変更はまだない（型を書いた所も変える必要がある）
        for (int i = 0; i < tree.size(); i++) {
            if (tree.node(i) instanceof Ast.Ident id && id.name.equals("State")) {
                Refactor.Result r = Refactor.rename(tree, a.check(), ScriptRunner.DECLS, i, "Mode");
                assertFalse(r.ok());
                break;
            }
        }
    }

    private static String flatten(BlockView.View v) {
        StringBuilder sb = new StringBuilder();
        flatten(v, sb);
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    private static void flatten(BlockView.View v, StringBuilder sb) {
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                switch (p) {
                    case BlockView.Text t -> sb.append(' ').append(t.text());
                    case BlockView.Name n -> sb.append(' ').append(n.text());
                    case BlockView.Var var -> sb.append(" ").append(var.name());
                    case BlockView.Slot s -> {
                        if (s.child() != null) flatten(s.child(), sb);
                    }
                    case BlockView.Body b -> {
                        for (BlockView.View item : b.items()) flatten(item, sb);
                    }
                }
            }
        }
    }
}
