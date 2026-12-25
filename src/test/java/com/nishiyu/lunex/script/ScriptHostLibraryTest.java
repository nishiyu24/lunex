package com.nishiyu.lunex.script;

import com.nishiyu.lunex.script.ai.AiDefinition;
import com.nishiyu.lunex.script.ai.AiLibrary;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.computer.ComputerScripts;
import com.nishiyu.lunex.script.mob.MobScripts;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 4 つのホストが、同じワークスペースの補助クラスを合わせてコンパイルすること（PC-7b）。画面で動かす試験は {@code ScreenScriptsTest}。 */
class ScriptHostLibraryTest {

    private static final Source MATH = new Source("MathX.cs", "public static class MathX {\n    public static int Twice(int n) => n * 2;\n}\n");
    private static final Source BROKEN = new Source("Broken.cs", "public static class Broken {\n    public static int F() => \"x\";\n}\n");
    private static final ScriptLedger.Context CTX = ComputerScripts.context(Set.of(), ComputerScripts.permissions(false));

    private static String computer(String body) {
        return "public class Program : ComputerScript {\n    public override void Main() {\n        " + body + "\n    }\n}\n";
    }

    private static String mob(String body) {
        return "public class Program : MobScript {\n    public override async Task Main(Mob mob) {\n        " + body + "\n    }\n}\n";
    }

    @Test
    void machineAndMobProgramsUseHelpersOfTheirWorkspace() {
        List<Source> files = List.of(BROKEN, MATH, new Source("a.cs", computer("Console.WriteLine(1);")));
        ComputerScripts.Compiled ok = ComputerScripts.compile(computer("Console.WriteLine(MathX.Twice(2));"), files, CTX);
        assertTrue(ok.ok(), "使わない補助クラスの誤りは関係ない: " + ok.errors());
        MobScripts.Compiled m = MobScripts.compile(mob("Console.WriteLine(MathX.Twice(2));"), files);
        assertTrue(m.ok(), m.errors().toString());
        assertFalse(ComputerScripts.compile(computer("Console.WriteLine(MathX.Twice(2));"), CTX).ok(), "ファイルがなければ使えない");

        ComputerScripts.Compiled bad = ComputerScripts.compile(computer("Console.WriteLine(Broken.F());"), files, CTX);
        assertFalse(bad.ok());
        assertTrue(bad.errors().get(0).startsWith("Broken.cs:2:"), "誤りの位置にファイルの名前: " + bad.errors());
        assertTrue(MobScripts.compile(mob("Console.WriteLine(Broken.F());"), files).errors().get(0).startsWith("Broken.cs:2:"));
    }

    @Test
    void theProgramIdFollowsTheHelpersItUses() {
        String text = computer("Console.WriteLine(MathX.Twice(2));");
        String id = ComputerScripts.compile(text, List.of(MATH), CTX).program().id();
        assertEquals(id, ComputerScripts.compile(text, List.of(BROKEN, new Source("MathX.cs", "// 注\n" + MATH.text())), CTX).program().id(), "コメントと使わないファイル");
        assertNotEquals(id, ComputerScripts.compile(text, List.of(new Source("MathX.cs", MATH.text().replace("n * 2", "n + n"))), CTX).program().id());
    }

    @Test
    void aHelperFileDoesNotRunByItself() {
        List<String> errors = ComputerScripts.compile(MATH.text(), List.of(MATH), CTX).errors();
        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).contains("MathX"), errors.toString());
        assertEquals(errors, MobScripts.compile(MATH.text()).errors());
    }

    @Test
    void sharedAiDefinitionsUseTheirLibraryFolder() {
        assertTrue(AiDefinition.isLibrary("mymod:lib/target_rules"));
        assertFalse(AiDefinition.isLibrary("mymod:library"));
        assertFalse(AiDefinition.isLibrary("mymod:guards/lib/x"));
        Source rules = new Source("lib/target_rules.cs", "public static class TargetRules {\n    public static bool Near(double d) => d < 8;\n}\n");
        String text = "public class Program : AiScript {\n    public override Node Main(Mob mob) {\n        bool near = TargetRules.Near(3);\n        return Bt.Run(() => mob.LookAround());\n    }\n}\n";
        AiLibrary.Compiled a = AiLibrary.get().compile("t:a", "test", text, List.of(rules), 1);
        assertTrue(a.ok(), a.problem());
        assertTrue(a.definition().key().contains("TargetRules {"), "使った補助クラスの中身も鍵に入る");
        AiLibrary.Compiled none = AiLibrary.get().compile("t:a", "test", text, 1);
        assertFalse(none.ok());
        // 補助クラスで待つ関数は使えない（共有 AI の決まりは、補助クラスの中でも同じ）
        Source waits = new Source("lib/target_rules.cs", "public static class TargetRules {\n    public static bool Near(double d) { Server.Wait(1); return true; }\n}\n");
        AiLibrary.Compiled w = AiLibrary.get().compile("t:a", "test", text, List.of(waits), 1);
        assertFalse(w.ok());
        assertTrue(w.problem().startsWith("lib/target_rules.cs:2:"), w.problem());
    }

    // ==========================================
    // 画面へ送る形
    // ==========================================

    @Test
    void screenScriptsCarryOnlyTheHelpersTheyUse() {
        String screen = "public class Program : ScreenScript {\n    public override void Main() {\n        Console.WriteLine(MathX.Twice(2));\n    }\n}\n";
        String packed = ScriptBundle.pack(screen, List.of(BROKEN, MATH));
        ScriptBundle.Unpacked u = ScriptBundle.unpack(packed);
        assertEquals(screen, u.program());
        assertEquals(List.of("MathX.cs"), u.files().stream().map(Source::name).toList());
        assertEquals(MATH.text(), u.files().get(0).text());

        String plain = screen.replace("MathX.Twice(2)", "1");
        assertSame(plain, ScriptBundle.pack(plain, List.of(BROKEN, MATH)), "使わなければプログラムの文字のまま");
        assertEquals("", ScriptBundle.pack("", List.of(MATH)));
        assertEquals(plain, ScriptBundle.unpack(plain).program());
        // 改行・日本語・見出しに似た中身
        Source odd = new Source("lib/MathX.cs", "//#lunex-files 9\r\n// 日本語 𠮷\n" + MATH.text().replace("\n", "\r\n") + "\n\n");
        ScriptBundle.Unpacked o = ScriptBundle.unpack(ScriptBundle.pack(screen, List.of(odd)));
        assertEquals(odd.text(), o.files().get(0).text());
        assertEquals(screen, o.program());
        // 壊れた形は、全体を 1 つのプログラムとして返す（例外にしない）
        for (String bad : List.of("//#lunex-files", "//#lunex-files 2\n", "//#lunex-files x\nabc", "//#lunex-files 1\na\n99\nshort", "//#lunex-files 1\na\n-5\nshort",
                packed.substring(0, 40))) {
            assertEquals(bad, ScriptBundle.unpack(bad).program(), bad);
            assertEquals(List.of(), ScriptBundle.unpack(bad).files());
        }
    }
}
