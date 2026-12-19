package com.nishiyu.lunex.script.mob;

import com.nishiyu.lunex.bio.entity.grid.MobGridController;
import com.nishiyu.lunex.script.ScriptDirections;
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
        assertTrue(wanted.size() > 35, "モブの名前が少なすぎる: " + wanted);
        assertEquals(requested(MobScripts.context()), wanted, "モブには機能・権限がない（全部入りと同じ）");
        List<String> missing = new ArrayList<>();
        for (String k : wanted) if (natives.bind(k) == null && LEDGER.implementation(HostKind.MOB, k) == null) missing.add(k);
        assertEquals(List.of(), missing, "実装のない名前");

        Set<String> extra = new TreeSet<>(natives.keys());
        extra.removeAll(wanted);
        extra.removeIf(k -> k.startsWith(ScriptDirections.TYPE + "."));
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
        for (String text : List.of(MobGridController.MobGridTemplates.SAMPLE_PROGRAM, ScriptEditorService.template(HostKind.MOB))) {
            MobScripts.Compiled c = MobScripts.compile(text);
            assertTrue(c.ok(), c.errors() + "\n" + text);
            assertEquals(text, LunexScript.format(Source.of(text)), "正規形");
        }
        assertTrue(MobGridController.MobGridTemplates.SAMPLE_FILE_NAME.endsWith(LunexScript.FILE_EXTENSION));
    }

    @Test
    void countArgumentsCanBeOmittedOrGiven() {
        // PE-0 で直した回帰（数値の count を渡すと変換の誤りになっていた）を、言語の型で確かめる
        String ok = """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        int a = mob.refuel(1);
                        int b = mob.refuel(1, 1);
                        int c = mob.transferTo(3, 4, 4);
                        Console.WriteLine(a + b + c);
                    }
                }
                """;
        assertTrue(MobScripts.compile(ok).ok(), MobScripts.compile(ok).errors().toString());
        String missing = """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        int c = mob.transferTo(3, 4);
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
                        bool moved = mob.forward();
                    }
                }
                """;
        assertFalse(MobScripts.compile(text).ok(), "Task<bool> を bool に入れられない（await を忘れると型の誤り）");
        String machineOnly = """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        machine.getLabel();
                    }
                }
                """;
        assertFalse(MobScripts.compile(machineOnly).ok(), "マシンの API はモブにない");
    }

    @Test
    void aGridMoveThatWasWaitingWhenSavedResumesAsFalse() {
        MobHost host = new MobHost(null);
        HostOp op = null;
        ScriptHost.Pending grid = host.restorePending(new ScriptHost.RestoredOp(MobHost.GRID_OP, "Mob.forward", op));
        assertEquals(new ScriptHost.Complete(false), grid, "中断した動作は失敗（false）として返す。誤りにしない");
        assertInstanceOf(ScriptHost.Interrupt.class, host.restorePending(new ScriptHost.RestoredOp("other", "", op)));
    }
}
