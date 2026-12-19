package com.nishiyu.lunex.script.mob;

import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.compile.Compiler;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.run.ScriptScheduler;
import com.nishiyu.lunex.script.lang.types.Declarations;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * モブの個別プログラム（ホスト {@code mob}。PL-6b。SCRIPT_LANGUAGE.md §5.7）。台帳から作る型の宣言と関数の表（モブには機能・権限がないので 1 組）、
 * 全モブで共有する実行の順番（{@link ScriptScheduler}）を持つ。
 *
 * <p>スクリプトはサーバーの主スレッドで、すべてのワールドの tick の後（{@link ServerTickEvent.Post}）に進める。ホストの関数はモブ・インベントリ・
 * 木をその場で読み書きする。グリッドの動作（{@code forward} など）は外部の処理として始め、モブの tick で終わったら次のスクリプトの tick に結果を返す。
 * 予算はマシンと別に持つ（全体 200,000・1 体 20,000・1 処理 5,000 命令／tick）。
 */
public final class MobScripts {

    private static volatile ScriptLedger ledger;
    private static volatile Declarations declarations;
    private static volatile Natives natives;
    private static final MobNatives BINDER = new MobNatives();
    private static final Set<MobHost> HOSTS = new LinkedHashSet<>();
    private static ScriptScheduler scheduler = new ScriptScheduler(Limits.DEFAULT);
    /** スクリプトの tick の後に行う操作（停止など）。 */
    private static final List<Runnable> LATER = new ArrayList<>();

    private MobScripts() {
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> tick());
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> reset());
    }

    static ScriptLedger ledger() {
        ScriptLedger l = ledger;
        if (l == null) {
            synchronized (MobScripts.class) {
                if (ledger == null) ledger = ScriptLedger.fromRegistries();
                l = ledger;
            }
        }
        return l;
    }

    /** 試験用: 台帳を差し替える（null で次の利用時にレジストリから作り直す）。 */
    static void useLedger(ScriptLedger l) {
        ledger = l;
        declarations = null;
        natives = null;
    }

    /** モブのホストの文脈（機能・権限はない）。 */
    public static ScriptLedger.Context context() {
        return new ScriptLedger.Context(HostKind.MOB, Set.of(), Set.of());
    }

    public static Declarations declarations() {
        Declarations d = declarations;
        if (d == null) declarations = d = ledger().declarations(context());
        return d;
    }

    public static Natives natives() {
        Natives n = natives;
        if (n == null) natives = n = ledger().natives(context(), BINDER);
        return n;
    }

    /** コンパイルの結果。{@code program} が null なら {@code errors} に誤り（{@code 行:列 文言}。最初の 5 件）。 */
    public record Compiled(CompiledProgram program, Source source, List<Diagnostic> diagnostics, List<String> errors) {
        public boolean ok() {
            return program != null;
        }
    }

    /** 検査してコンパイルする。 */
    public static Compiled compile(String text) {
        Source source = Source.of(text);
        LunexScript.Analysis a = LunexScript.analyze(source, declarations());
        List<String> errors = new ArrayList<>();
        for (Diagnostic d : a.diagnostics()) {
            if (!d.isError()) continue;
            if (errors.size() == 5) {
                errors.add("...");
                break;
            }
            errors.add(source.position(d.span().start()) + " " + d.message(MobHost.locale()));
        }
        if (a.hasErrors()) return new Compiled(null, source, a.diagnostics(), errors);
        try {
            return new Compiled(Compiler.compile(a), source, a.diagnostics(), List.of());
        } catch (Compiler.CompileException e) {
            return new Compiled(null, source, a.diagnostics(), List.of(e.getMessage()));
        }
    }

    // ==========================================
    // 実行の順番
    // ==========================================

    static void add(MobHost host, ScriptInstance inst) {
        HOSTS.add(host);
        scheduler.add(inst);
    }

    static void remove(ScriptInstance inst) {
        if (inst != null) scheduler.remove(inst);
    }

    static void forget(MobHost host) {
        HOSTS.remove(host);
    }

    /** スクリプトの tick の後に行う（ホストの関数から、実行の順番を変える操作を頼む）。 */
    static void later(Runnable r) {
        LATER.add(r);
    }

    /** 動いているモブの数（試験・コマンド用）。 */
    public static int activeHosts() {
        int n = 0;
        for (MobHost h : HOSTS) if (h.isRunning()) n++;
        return n;
    }

    /** 実行の順番に入っているか（試験用。止めた・除去したモブの個体が残っていないことを確かめる）。 */
    public static boolean isScheduled(ScriptInstance inst) {
        return scheduler.instances().contains(inst);
    }

    /** 1 tick ぶん進める（試験からも呼ぶ）。 */
    public static void tick() {
        if (!scheduler.instances().isEmpty()) {
            try {
                scheduler.tick();
            } catch (RuntimeException e) {
                com.nishiyu.lunex.Lunex.LOGGER.error("[Lunex Script] モブのスクリプトの tick に失敗しました", e);
            }
        }
        if (!LATER.isEmpty()) {
            List<Runnable> run = List.copyOf(LATER);
            LATER.clear();
            for (Runnable r : run) r.run();
        }
        for (MobHost h : List.copyOf(HOSTS)) h.afterTick();
    }

    private static void reset() {
        for (MobHost h : List.copyOf(HOSTS)) h.dispose();
        HOSTS.clear();
        LATER.clear();
        scheduler = new ScriptScheduler(Limits.DEFAULT);
    }
}
