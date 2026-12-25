package com.nishiyu.lunex.gametest.compress;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.gametest.LunexGameTestMod;
import com.nishiyu.lunex.script.ScriptDirections;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec;
import com.nishiyu.lunex.script.lang.run.NativeCall;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.Values;
import com.nishiyu.lunex.script.machine.MachineHost;
import net.minecraft.core.Direction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/** AdvancedMachine のプログラムから、工程を細かく動かす API（{@code Process}）。拡張 MOD と同じ登録だけで足す。 */
final class CmScript {

    static final String FINISHED = "ProcessFinished";

    private static final DeferredRegister<ScriptModuleSpec> MODULES = DeferredRegister.create(ModRegistries.SCRIPT_MODULE_KEY, LunexGameTestMod.MODID);

    private CmScript() {
    }

    static void register(IEventBus modBus) {
        MODULES.register("cm_process", CmScript::spec);
        MODULES.register(modBus);
    }

    private static ScriptModuleSpec spec() {
        return ScriptModuleSpec.builder(HostKind.MACHINE)
                .describe("AdvancedMachine の工程（ほかのマシンでは誤りになります）", "The process of an AdvancedMachine (an error on other machines)")
                .namespace("Process")
                .function("Start", "void ()").doc("続けて動かします。", "Keeps the process running.")
                .block("工程を続けて動かす", "keep the process running")
                .implement(c -> {
                    engine(c).setOn(true);
                    return null;
                })
                .function("Stop", "void ()").doc("止めます。始めている分は、終わるまで進みます。", "Stops the process. What has started runs to its end.")
                .block("工程を止める", "stop the process")
                .implement(c -> {
                    engine(c).setOn(false);
                    return null;
                })
                .function("Run", "void (int times)").doc("times 回だけ動かして止めます（今進めている分も数えます）。1 回は、主な出力が 1 つできる分です。", "Runs the process the given number of times, then stops (what is in progress counts). One run makes one main output.")
                .block("工程を {times} 回動かす", "run the process {times} times")
                .implement(c -> {
                    engine(c).run(c.intArg(0));
                    return null;
                })
                .function("GetState", "string ()").doc("今の様子を返します（Running・NoMaterial・Full・Stopped・Redstone）。", "Returns the state (Running, NoMaterial, Full, Stopped or Redstone).")
                .block("工程の様子", "state of the process")
                .implement(c -> pascal(engine(c).state().name()))
                .function("GetRemaining", "int ()").doc("あと何回動くかを返します。続けて動かしているときは -1 です。", "Returns how many runs are left, or -1 when running without a limit.")
                .block("工程の残りの回数", "runs left")
                .implement(c -> number(engine(c).left()))
                .function("GetInputs", "string[] ()").doc("材料の ID を返します（電力は power）。", "Returns the ids of the materials (power for energy).")
                .block("工程の材料", "materials of the process")
                .implement(c -> ids(engine(c), true))
                .function("GetOutputs", "string[] ()").doc("できる物の ID を返します（電力は power）。", "Returns the ids of the products (power for energy).")
                .block("工程でできる物", "products of the process")
                .implement(c -> ids(engine(c), false))
                .function("GetInput", "int (string id)").doc("たまっている材料の量を返します。", "Returns how much of a material is stored.")
                .block("材料 {id} の量", "stored material {id}")
                .implement(c -> amount(engine(c), c.stringArg(0), true))
                .function("GetOutput", "int (string id)").doc("できて、まだ取り出していない量を返します。", "Returns how much of a product is waiting.")
                .block("できた {id} の量", "waiting product {id}")
                .implement(c -> amount(engine(c), c.stringArg(0), false))
                .function("SetLimit", "void (string id, int amount)").doc("できた物が amount たまったら、作るのを止めます。-1 なら、入るだけ作ります。", "Pauses when the product reaches the amount. -1 fills the storage.")
                .block("{id} が {amount} たまったら止める", "pause when {id} reaches {amount}")
                .implement(c -> {
                    each(c, engine(c), false, slot -> engine(c).setLimit(slot, c.intArg(1)));
                    return null;
                })
                .function("SetFace", "void (string id, Direction side, bool open)").doc("材料かできた物の口を、その面に開けます（閉じます）。Front などは、機械の正面から決まります。", "Opens or closes a face for a material or a product. Front and the like follow the front of the machine.")
                .block("{id} の口を {side} に開ける {open}", "open the {side} face for {id}: {open}")
                .implement(c -> {
                    CmEngine e = engine(c);
                    Direction side = side(e, c);
                    each(c, e, null, slot -> e.setFace(slot, side, c.boolArg(2)));
                    return null;
                })
                .function("SetAuto", "void (string id, bool on)").doc("開けた面の隣から、材料を自動で取ってきます。できた物なら、隣へ自動で送ります。", "Automatically pulls a material from, or pushes a product to, the blocks at its open faces.")
                .block("{id} を自動で出し入れする {on}", "move {id} automatically: {on}")
                .implement(c -> {
                    each(c, engine(c), null, slot -> engine(c).setAuto(slot, c.boolArg(1)));
                    return null;
                })
                .event(FINISHED, "int times").doc("工程が進んだときに、その回数を渡します（およそ 1 秒ごと）。", "Fires as the process advances, with the number of runs (about once a second).")
                .block("工程が {times} 回進んだとき", "when the process finished {times} runs")
                .build();
    }

    private static CmEngine engine(NativeCall c) {
        if (c.instance().host() instanceof MachineHost h && h.machine() instanceof CmAdvancedBlockEntity be && be.engine().process() != null) return be.engine();
        throw new ScriptError(RuntimeCode.HOST_ERROR, c.name(), "AdvancedMachine でだけ使えます（SimpleMachine を枠の中に入れて圧縮すると作れます）");
    }

    private static int number(long n) {
        return (int) Math.clamp(n, Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    private static Object ids(CmEngine e, boolean input) {
        List<String> out = new ArrayList<>();
        for (int slot : e.slots()) if (slot >= 0 == input) out.add(e.entry(slot).key().toString());
        return Values.fromJava(out);
    }

    private static int amount(CmEngine e, String id, boolean input) {
        long n = 0;
        for (int slot : e.slots()) if (slot >= 0 == input && e.entry(slot).key().toString().equals(id)) n += e.amount(slot);
        return number(n);
    }

    /** @param input 材料だけか、できる物だけか。両方なら {@code null} */
    private static void each(NativeCall c, CmEngine e, Boolean input, IntConsumer action) {
        List<Integer> found = e.slots().stream().filter(s -> (input == null || s >= 0 == input) && e.entry(s).key().toString().equals(c.stringArg(0))).toList();
        if (found.isEmpty()) throw new ScriptError(RuntimeCode.HOST_ERROR, c.name(), "この工程にない物です: " + c.stringArg(0));
        found.forEach(action::accept);
    }

    private static Direction side(CmEngine e, NativeCall c) {
        String name = ScriptDirections.nameOf(c.arg(1), c.name());
        Direction d = ScriptDirections.absolute(name), front = e.front();
        if (d != null) return d;
        return switch (String.valueOf(name)) {
            case "Front" -> front;
            case "Back" -> front.getOpposite();
            case "Left" -> front.getCounterClockWise();
            case "Right" -> front.getClockWise();
            default -> throw new ScriptError(RuntimeCode.HOST_ERROR, c.name(), "面が分かりません");
        };
    }

    /** {@code NO_MATERIAL} → {@code NoMaterial}。 */
    private static String pascal(String name) {
        StringBuilder out = new StringBuilder();
        Arrays.stream(name.split("_")).forEach(w -> out.append(w.charAt(0)).append(w.substring(1).toLowerCase(Locale.ROOT)));
        return out.toString();
    }
}
