package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.run.HostOp;
import com.nishiyu.lunex.script.lang.run.HostValue;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.ScriptHost;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.run.ScriptScheduler;
import com.nishiyu.lunex.script.lang.run.Snapshot;
import com.nishiyu.lunex.script.lang.types.Declarations;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * PL-2 の試験用の偽のホスト。時刻は {@link ScriptScheduler} の tick だけで進み、HTTP は試験が手で完了させる。
 *
 * <p>宣言: §3.2 の例の {@code http.get} と {@code on("redstone", …)} に加えて、試験用のイベント {@code "ping"}（int）・
 * {@code "message"}（string）と、イベントを通知し直す {@code echo(string)}。
 */
final class ScriptRunner implements ScriptHost {

    /** ゲームの値の偽物。 */
    record Thing(String hostType, String hostId) implements HostValue {
    }

    static final Declarations DECLS = declarations("void ()");
    /** 入口が {@code async Task Main()} の宣言（試験で Main の中から待つため。§3.2 のマシンの入口は {@code void Main()}）。 */
    static final Declarations ASYNC_DECLS = declarations("Task ()");

    private static Declarations declarations(String entry) {
        return Declarations.standard()
            .opaque("Direction")
            .alias("HttpResponse", "{ bool ok; int status; string body; string error; }")
            .namespace("http")
            .member("http", "get", "Task<HttpResponse> (string url)")
            .global("on", "void (\"redstone\" event, Action<Direction, int> handler)")
            .global("on", "void (\"ping\" event, Action<int> handler)")
            .global("on", "void (\"message\" event, Action<string> handler)")
            .global("echo", "void (string text)")
            .entry(entry, "MachineScript")
            .build();
    }

    final List<String> logs = new ArrayList<>();
    /** {@code 時刻:文字} の並び。 */
    final List<String> timeline = new ArrayList<>();
    final List<ScriptError> reported = new ArrayList<>();
    final List<HostOp> httpOps = new ArrayList<>();
    final Map<String, HostValue> world = new HashMap<>();
    Function<RestoredOp, Pending> restorePolicy = op -> new Interrupt();
    final List<RestoredOp> restoredOps = new ArrayList<>();

    final Limits limits;
    final Natives natives;
    final ScriptScheduler scheduler;
    CompiledProgram program;
    ScriptInstance inst;

    ScriptRunner(Limits limits) {
        this.limits = limits;
        this.natives = Natives.standard(DECLS)
                .function("http", "get", c -> {
                    HostOp op = c.beginHostOp("http", c.stringArg(0));
                    httpOps.add(op);
                    return op.task();
                })
                .global("on", c -> {
                    c.subscribe(c.stringArg(0), c.arg(1));
                    return null;
                })
                .global("echo", c -> {
                    c.instance().dispatch("message", c.stringArg(0));
                    return null;
                })
                .build();
        this.scheduler = new ScriptScheduler(limits);
        world.put("north", new Thing("Direction", "north"));
    }

    static ScriptRunner start(String src) {
        return start(src, Limits.DEFAULT);
    }

    /** コンパイルして {@code main} をタスクとして始める（まだ tick しない）。 */
    static ScriptRunner start(String src, Limits limits) {
        ScriptRunner r = new ScriptRunner(limits);
        r.program = compile(src);
        r.inst = ScriptInstance.create(r.program, r.natives, r, limits);
        r.inst.start();
        r.scheduler.add(r.inst);
        return r;
    }

    static CompiledProgram compile(String src) {
        Declarations decls = src.contains("async Task Main(") ? ASYNC_DECLS : DECLS;
        LunexScript.Analysis a = LunexScript.analyze(src, decls);
        List<String> diags = a.diagnostics().stream().map(d -> d.describe(a.syntax().source())).toList();
        assertEquals(List.of(), diags, "診断:\n" + src);
        return LunexScript.compile(src, decls);
    }

    void ticks(int n) {
        for (int i = 0; i < n; i++) scheduler.tick();
    }

    void dispatch(String event, Object... args) {
        inst.dispatch(event, args);
    }

    /** 保存して止め、同じホストで復元する（{@code program} を渡せば別のプログラムで）。 */
    Snapshot.Result saveAndRestore(CompiledProgram restoreWith) {
        byte[] data = inst.save();
        scheduler.remove(inst);
        inst.stop();
        Snapshot.Result r = ScriptInstance.restore(restoreWith, natives, this, limits, data);
        if (r instanceof Snapshot.Restored ok) {
            inst = ok.instance();
            program = restoreWith;
            scheduler.add(inst);
        }
        return r;
    }

    void saveAndRestore() {
        assertInstanceOf(Snapshot.Restored.class, saveAndRestore(program));
    }

    List<String> errorIds() {
        return reported.stream().map(e -> e.code().id()).toList();
    }

    // ---- ScriptHost ----

    @Override
    public void log(String text) {
        logs.add(text);
        timeline.add((inst == null ? 0 : inst.clock()) + ":" + text);
    }

    @Override
    public void reportError(ScriptError error) {
        reported.add(error);
    }

    @Override
    public HostValue resolve(String hostType, String hostId) {
        HostValue v = world.get(hostId);
        return v != null && v.hostType().equals(hostType) ? v : null;
    }

    @Override
    public Pending restorePending(RestoredOp op) {
        restoredOps.add(op);
        return restorePolicy.apply(op);
    }

    /** HTTP の応答（{@code HttpResponse}）。 */
    static Map<String, Object> response(boolean ok, int status, String body, String error) {
        Map<String, Object> m = new HashMap<>();
        m.put("ok", ok);
        m.put("status", status);
        m.put("body", body);
        m.put("error", error);
        return m;
    }
}
