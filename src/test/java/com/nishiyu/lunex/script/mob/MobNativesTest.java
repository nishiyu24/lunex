package com.nishiyu.lunex.script.mob;

import com.nishiyu.lunex.bio.entity.grid.MobGridController;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.editor.ScriptEditorService;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.run.HostOp;
import com.nishiyu.lunex.script.lang.run.ScriptHost;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * モブの個別プログラムのホストの関数（PL-6b）。ゲームの中での動きは {@code MobScriptGameTests}。
 * <ul>
 *   <li>台帳がモブに宣言した名前に、どれも実装があること（{@code unconnected} が残らない）。実装だけあって台帳にない名前がないこと</li>
 *   <li>プログラムの名前・見本とひな形がモブの宣言で通ること・旧来の個数の引数（PE-0 の回帰）・保存の時点で待っていたグリッドの動作</li>
 * </ul>
 */
class MobNativesTest {

    private static final ScriptLedger LEDGER = ScriptLedger.fromRegistries();

    private static Set<String> requested(ScriptLedger.Context ctx) {
        Set<String> keys = new TreeSet<>();
        LEDGER.natives(ctx, key -> {
            keys.add(key);
            return null;
        });
        return keys;
    }

    @Test
    void everyMobNameHasAnImplementationAndNoImplementationIsUndeclared() {
        MobNatives natives = new MobNatives();
        Set<String> wanted = requested(LEDGER.full(HostKind.MOB));
        assertTrue(wanted.size() > 30, "モブの名前が少なすぎる: " + wanted); // PC-6a で Direction の項目（10）は結び付けから外れた
        assertEquals(requested(MobScripts.context()), wanted, "モブには機能・権限がない（全部入りと同じ）");
        List<String> missing = new ArrayList<>();
        for (String k : wanted) if (natives.bind(k) == null && LEDGER.implementation(HostKind.MOB, k) == null) missing.add(k);
        assertEquals(List.of(), missing, "実装のない名前");

        Set<String> extra = new TreeSet<>(natives.keys());
        extra.removeAll(wanted);
        assertEquals(Set.of(), extra, "台帳にない実装（書き間違い）");
    }

    @Test
    void programNamesDefaultToLunexScriptAndBlankMeansNone() {
        assertNull(MobHost.fileName(""));
        assertNull(MobHost.fileName(null));
        assertEquals("miner.cs", MobHost.fileName("miner"));
        assertEquals("dir/miner.cs", MobHost.fileName(" dir/miner.cs "));
    }

    @Test
    void theGridSampleAndTheTemplateCompileAgainstTheMobDeclarations() {
        for (String text : List.of(MobGridController.MobGridTemplates.SAMPLE_PROGRAM, MobGridController.MobGridTemplates.ORE_SAMPLE_PROGRAM, ScriptEditorService.template(HostKind.MOB))) {
            MobScripts.Compiled c = MobScripts.compile(text);
            assertTrue(c.ok(), c.errors() + "\n" + text);
            assertEquals(text, LunexScript.format(Source.of(text)), "正規形");
        }
        for (String name : MobGridController.MobGridTemplates.SAMPLES.keySet()) assertTrue(name.endsWith(LunexScript.FILE_EXTENSION), name);
    }

    @Test
    void countArgumentsCanBeOmittedOrGiven() {
        // PE-0 で直した回帰（数値の count を渡すと変換の誤りになっていた）を、言語の型で確かめる
        String ok = """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        int a = mob.Refuel(1);
                        int b = mob.Refuel(1, 1);
                        int c = mob.TransferTo(3, 4, 4);
                        Console.WriteLine(a + b + c);
                    }
                }
                """;
        assertTrue(MobScripts.compile(ok).ok(), MobScripts.compile(ok).errors().toString());
        String missing = """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        int c = mob.TransferTo(3, 4);
                    }
                }
                """;
        MobScripts.Compiled bad = MobScripts.compile(missing);
        assertFalse(bad.ok(), "transferTo の個数は省けない（移動する個数を明示する）");
        assertTrue(bad.errors().get(0).startsWith("3:"), bad.errors().get(0));
    }

    @Test
    void gridMovesMustBeAwaitedForTheirResult() {
        String text = """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        bool moved = mob.Forward();
                    }
                }
                """;
        assertFalse(MobScripts.compile(text).ok(), "Task<bool> を bool に入れられない（await を忘れると型の誤り）");
        String machineOnly = """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        Computer.GetLabel();
                    }
                }
                """;
        assertFalse(MobScripts.compile(machineOnly).ok(), "コンピューターの API はモブにない");
    }

    @Test
    void mobProgramsReadTimeWeatherAndNearbyPlayers() {
        String ok = """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        int time = Server.GetDayTime();
                        bool wet = Server.IsRaining() || Server.IsThundering();
                        string[] names = Server.GetNearbyPlayers(8);
                        Console.WriteLine($"{time} {wet} {string.Join(",", names)}");
                    }
                }
                """;
        assertTrue(MobScripts.compile(ok).ok(), MobScripts.compile(ok).errors().toString());
        assertFalse(MobScripts.compile(ok.replace("GetNearbyPlayers(8)", "GetNearbyPlayers()")).ok(), "半径は省けない");
    }

    /** 補助クラス（PC-7a）は、使うプログラムのホストで検査する。待つには {@code Server.Wait}（コンピューターとモブにある）。 */
    @Test
    void helperClassesAreCheckedAgainstTheHostOfTheProgram() {
        List<Source> files = List.of(
                new Source("Steps.cs", "public static class Steps {\n    public static async Task Twice(Mob mob) {\n        await mob.Forward();\n        await Server.Wait(5);\n        await mob.Forward();\n    }\n}\n"),
                new Source("Pause.cs", "public static class Pause {\n    public static async Task Long() {\n        await Server.Wait(20);\n    }\n}\n"),
                new Source("Labels.cs", "public static class Labels {\n    public static string Mine() => Computer.GetLabel();\n}\n"));
        String mob = "public class Program : MobScript {\n    public override async Task Main(Mob mob) {\n        LINE\n    }\n}\n";
        String computer = "public class Program : ComputerScript {\n    public override void Main() {\n        LINE\n    }\n}\n";
        var computerDecls = com.nishiyu.lunex.script.computer.ComputerScripts.declarations(
                com.nishiyu.lunex.script.computer.ComputerScripts.context(Set.of(), Set.of()));
        java.util.function.BiFunction<String, com.nishiyu.lunex.script.lang.types.Declarations, List<String>> check = (text, decls) -> {
            LunexScript.Analysis a = LunexScript.analyze(Source.of(text), files, decls);
            if (!a.hasErrors()) assertNotNull(com.nishiyu.lunex.script.lang.compile.Compiler.compile(a));
            return a.diagnostics().stream().filter(d -> d.isError()).map(d -> a.source().locate(d.span().start()) + " " + d.code().id()).toList();
        };
        assertEquals(List.of(), check.apply(mob.replace("LINE", "await Steps.Twice(mob); await Pause.Long();"), MobScripts.declarations()));
        assertEquals(List.of(), check.apply(computer.replace("LINE", "Pause.Long(); Console.WriteLine(Labels.Mine());"), computerDecls));
        List<String> onMob = check.apply(mob.replace("LINE", "Console.WriteLine(Labels.Mine());"), MobScripts.declarations());
        assertEquals(1, onMob.size(), onMob.toString());
        assertTrue(onMob.get(0).startsWith("Labels.cs:2:36 "), onMob.toString());
        assertFalse(check.apply(computer.replace("LINE", "Steps.Twice(null);"), computerDecls).isEmpty(), "Mob の型はコンピューターにない");
    }

    @Test
    void radioLooksTheSameInMobProgramsAndMachines() {
        String body = """
                        Radio.Listen("a");
                        RadioReceived += (channel, data) => { Console.WriteLine(channel + data); };
                        bool sent = Radio.Send(channel: "a", data: "x");
                        Radio.StopListening("a");
                """;
        String mob = "public class Program : MobScript {\n    public override async Task Main(Mob mob) {\n" + body + "    }\n}\n";
        String computer = "public class Program : ComputerScript {\n    public override void Main() {\n" + body + "    }\n}\n";
        assertTrue(MobScripts.compile(mob).ok(), MobScripts.compile(mob).errors().toString());
        var ctx = com.nishiyu.lunex.script.computer.ComputerScripts.context(java.util.Set.of(), java.util.Set.of());
        assertTrue(com.nishiyu.lunex.script.computer.ComputerScripts.compile(computer, ctx).ok(), "部品も権限も要らない");
        assertFalse(MobScripts.compile(mob.replace("RadioReceived +=", "mob.RadioReceived +=")).ok(), "基底クラスのイベント");
    }

    @Test
    void blocksAndContainersHaveTheDeclaredTypes() {
        String ok = """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        string name = mob.GetBlockName(Direction.Front) + mob.GetBlockName(Direction.Front, 1);
                        bool ore = mob.IsBlock(Direction.Front, "#c:ores") || mob.IsBlock(Direction.Front, "#c:ores", height: 1);
                        string age = mob.GetBlockState(Direction.Down, "age") ?? "none";
                        int size = mob.GetContainerSize(Direction.Back);
                        Item? item = mob.GetContainerItem(Direction.Back, 1);
                        int put = await mob.PushItem(Direction.Back, 3, 64);
                        int got = await mob.PullItem(Direction.Back, 1, 16);
                        Console.WriteLine($"{name} {ore} {age} {size} {item?.Name} {put} {got}");
                    }
                }
                """;
        assertTrue(MobScripts.compile(ok).ok(), MobScripts.compile(ok).errors().toString());
        for (String line : List.of(
                "int put = mob.PushItem(Direction.Back, 3, 64);", // await を忘れた
                "int put = await mob.PushItem(Direction.Back, 3);", // 個数は省けない
                "string age = mob.GetBlockState(Direction.Down, \"age\");", // null になりうる
                "string name = mob.GetContainerItem(Direction.Back, 1).Name;")) {
            String text = "public class Program : MobScript {\n    public override async Task Main(Mob mob) {\n        " + line + "\n    }\n}\n";
            MobScripts.Compiled c = MobScripts.compile(text);
            assertFalse(c.ok(), line);
            assertTrue(c.errors().get(0).startsWith("3:"), c.errors().get(0));
        }
    }

    /** {@code Position} は {@code Pos?}（PH-2）。個別プログラムと共有 AI で同じ名前・同じ型。 */
    @Test
    void positionsAndNamesHaveTheSameTypesInMobProgramsAndSharedAi() {
        String mob = "public class Program : MobScript {\n    void F(Mob mob, Player p, Entity? e) {\n        LINE\n    }\n    public override async Task Main(Mob mob) { await Wait(1); }\n}\n";
        String ai = "public class Program : AiScript {\n    void F(Mob mob, Player p, Entity? e) {\n        LINE\n    }\n    public override Node Main(Mob mob) => Bt.Run(() => mob.LookAround());\n}\n";
        for (String ok : List.of(
                "Pos? at = mob.Position; if (at != null) Console.WriteLine(at.X);",
                "if (p.Position is Pos at) Console.WriteLine($\"{p.Name} {at.X} {at.Y} {at.Z}\");",
                "Console.WriteLine(mob.Position!.X + (e?.Position?.Y ?? 0));",
                "Console.WriteLine(p.Position == mob.Position);",
                "string name = p.Name; if (e is Player q) name = q.Name; Console.WriteLine(name);")) {
            for (String[] t : new String[][]{{mob, "MOB"}, {ai, "AI"}}) {
                LunexScript.Analysis a = LunexScript.analyze(t[0].replace("LINE", ok), LEDGER.declarations(LEDGER.full(HostKind.valueOf(t[1]))));
                assertEquals(List.of(), a.diagnostics().stream().map(d -> d.code().id()).toList(), t[1] + " " + ok);
            }
        }
        for (String[] bad : new String[][]{
                {"Pos at = mob.Position;", "possibly_null"}, // null になりうる
                {"Console.WriteLine(mob.Position.X);", "possibly_null"},
                {"Console.WriteLine(e!.Name);", "unknown_property"}, // 名前はプレイヤーだけ
                {"Console.WriteLine(mob.Name);", "unknown_property"}}) {
            for (String[] t : new String[][]{{mob, "MOB"}, {ai, "AI"}}) {
                LunexScript.Analysis a = LunexScript.analyze(t[0].replace("LINE", bad[0]), LEDGER.declarations(LEDGER.full(HostKind.valueOf(t[1]))));
                assertEquals(List.of(bad[1]), a.diagnostics().stream().map(d -> d.code().id()).toList(), t[1] + " " + bad[0]);
            }
        }
    }

    @Test
    void aGridMoveThatWasWaitingWhenSavedResumesAsFalse() {
        MobHost host = new MobHost(null);
        HostOp op = null;
        ScriptHost.Pending grid = host.restorePending(new ScriptHost.RestoredOp(MobHost.GRID_OP, "Mob.forward", op));
        assertEquals(new ScriptHost.Complete(false), grid, "中断した動作は失敗（false）として返す。誤りにしない");
        ScriptHost.Pending transfer = host.restorePending(new ScriptHost.RestoredOp(MobHost.TRANSFER_OP, "Mob.PushItem", op));
        assertEquals(new ScriptHost.Complete(0), transfer, "中断した出し入れは 0 個（Task<int> の値）");
        assertInstanceOf(ScriptHost.Interrupt.class, host.restorePending(new ScriptHost.RestoredOp("other", "", op)));
    }
}
