package com.nishiyu.lunex.script.computer;

import com.nishiyu.lunex.common.Config;
import com.nishiyu.lunex.script.ScriptErrors;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.compile.Compiler;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.Permission;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.run.ScriptScheduler;
import com.nishiyu.lunex.script.lang.types.Declarations;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * コンピューターの Lunex Script（PL-6。DESIGN_PLAN.md B §5.6）。台帳から作る型の宣言と関数の表（コンピューターの機能・権限ごとに 1 組）、
 * 全コンピューターで共有する実行の順番（{@link ScriptScheduler}）を持つ。
 *
 * <p>スクリプトはサーバーの主スレッドで、すべてのワールドの tick の後（{@link ServerTickEvent.Post}）に進める。ホストの関数はワールドを
 * その場で読み書きする（別のスレッドから主スレッドへ頼まない）。全体の予算（既定 200,000 命令／tick）を使い切ったら、
 * 進めていないコンピューターを次の tick の先頭に回す。
 */
public final class ComputerScripts {

    private static volatile ScriptLedger ledger;
    private static final Map<ScriptLedger.Context, Declarations> DECLARATIONS = new ConcurrentHashMap<>();
    private static final Map<ScriptLedger.Context, Natives> NATIVES = new ConcurrentHashMap<>();
    private static final Map<ScriptLedger.Context, List<String>> SUGGESTIONS = new ConcurrentHashMap<>();
    private static final ComputerNatives BINDER = new ComputerNatives();
    private static final Set<ComputerHost> HOSTS = new LinkedHashSet<>();
    private static ScriptScheduler scheduler = new ScriptScheduler(Limits.DEFAULT);
    /** スクリプトの tick の後に行う操作（停止・再起動など）。 */
    private static final List<Runnable> LATER = new ArrayList<>();

    private ComputerScripts() {
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> tick());
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> reset());
        ComputerChat.register();
    }

    /** レジストリから作った台帳（初回に作る。レジストリは起動時に固まる）。 */
    public static ScriptLedger ledger() {
        ScriptLedger l = ledger;
        if (l == null) {
            synchronized (ComputerScripts.class) {
                if (ledger == null) ledger = ScriptLedger.fromRegistries();
                l = ledger;
            }
        }
        return l;
    }

    /** 試験用: 台帳を差し替える（null で次の利用時にレジストリから作り直す）。 */
    static void useLedger(ScriptLedger l) {
        ledger = l;
        DECLARATIONS.clear();
        NATIVES.clear();
        SUGGESTIONS.clear();
    }

    /**
     * コンピューターに与える権限（決定。PL-6）。{@code file} は自分のワークスペースの中だけなので常に与える。{@code network}（ゲームの外への HTTP）は
     * 設定 {@code enableHttpApi} が真のとき。{@code command} はコマンドのアップグレード（{@code HasCommandUpgrade}。クリエイティブ専用）を
     * 載せたコンピューターだけ（名前を読み込みの時点で絞る）。{@code chat}（近くの人のチャット）は設定 {@code enableChatEvent} が真のとき（PH-3）。
     */
    public static Set<Permission> permissions(boolean commandUpgrade) {
        EnumSet<Permission> out = EnumSet.of(Permission.FILE);
        if (httpEnabled()) out.add(Permission.NETWORK);
        if (commandUpgrade) out.add(Permission.COMMAND);
        if (ComputerChat.enabled()) out.add(Permission.CHAT);
        return out;
    }

    static boolean httpEnabled() {
        try {
            return Config.ENABLE_HTTP_API.get();
        } catch (IllegalStateException e) {
            return true; // 設定を読む前（単体試験）は既定値
        }
    }

    public static ScriptLedger.Context context(Set<String> features, Set<Permission> permissions) {
        return new ScriptLedger.Context(HostKind.COMPUTER, features, permissions);
    }

    public static Declarations declarations(ScriptLedger.Context ctx) {
        return DECLARATIONS.computeIfAbsent(ctx, c -> ledger().declarations(c));
    }

    public static Natives natives(ScriptLedger.Context ctx) {
        return NATIVES.computeIfAbsent(ctx, c -> ledger().natives(c, BINDER));
    }

    /** 端末の補完の候補（このコンピューターで使える関数。台帳から作り、機能・権限の組ごとに覚える）。 */
    public static List<String> suggestions(ScriptLedger.Context ctx) {
        return SUGGESTIONS.computeIfAbsent(ctx, c -> {
            List<String> out = new ArrayList<>();
            for (ScriptLedger.CatalogEntry e : ledger().catalog(c)) {
                if (e.kind() == ScriptLedger.Kind.FUNCTION) out.add(e.qualified() + "()");
            }
            out.add("Console.WriteLine()");
            return List.copyOf(out);
        });
    }

    /** 名前空間（{@code Computer}・{@code Inventory}・{@code Http} など。画面の表示用）。 */
    public static List<String> namespaces(Set<String> features) {
        return namespaces(features, EnumSet.allOf(Permission.class));
    }

    /** 機能と権限で使える名前空間。 */
    public static List<String> namespaces(Set<String> features, Set<Permission> permissions) {
        java.util.TreeSet<String> out = new java.util.TreeSet<>();
        for (ScriptLedger.CatalogEntry e : ledger().catalog(context(features, permissions))) {
            if (e.kind() == ScriptLedger.Kind.NAMESPACE) out.add(e.qualified());
        }
        return List.copyOf(out);
    }

    /** {@code features} で新しく使えるようになる名前空間（機能のないコンピューターにはないもの）。 */
    public static List<String> namespacesUnlockedBy(Set<String> features) {
        List<String> out = new ArrayList<>(namespaces(features));
        out.removeAll(namespaces(Set.of()));
        return List.copyOf(out);
    }

    /** コンパイルの結果。{@code program} が null なら {@code errors} に誤り（{@code 行:列 文言}。最初の 5 件）。 */
    public record Compiled(CompiledProgram program, Source source, List<Diagnostic> diagnostics, List<String> errors) {
        public boolean ok() {
            return program != null;
        }
    }

    /** 検査してコンパイルする。 */
    public static Compiled compile(String text, ScriptLedger.Context ctx) {
        return compile(text, List.of(), ctx);
    }

    /** {@code files} は同じワークスペースのファイル。使う補助クラスだけを合わせてコンパイルする（PC-7b）。 */
    public static Compiled compile(String text, List<Source> files, ScriptLedger.Context ctx) {
        LunexScript.Analysis a = LunexScript.analyze(Source.of(text), files, declarations(ctx));
        Source source = a.source();
        if (a.hasErrors()) return new Compiled(null, source, a.diagnostics(), ScriptErrors.of(a, ComputerHost.locale()));
        try {
            return new Compiled(Compiler.compile(a), source, a.diagnostics(), List.of());
        } catch (Compiler.CompileException e) {
            return new Compiled(null, source, a.diagnostics(), List.of(e.getMessage()));
        }
    }

    // ==========================================
    // 実行の順番
    // ==========================================

    /** サーバーのコンピューターのホストを覚える（tick の後の片付けと端末の同期のため。除去・アンロードで {@link #forget}）。 */
    static void track(ComputerHost host) {
        HOSTS.add(host);
    }

    static void add(ComputerHost host, ScriptInstance inst) {
        HOSTS.add(host);
        scheduler.add(inst);
    }

    static void remove(ScriptInstance inst) {
        if (inst != null) scheduler.remove(inst);
    }

    static void forget(ComputerHost host) {
        HOSTS.remove(host);
    }

    /** 今あるホストの写し（知らせている間に増減してもよいように）。 */
    static List<ComputerHost> hosts() {
        return List.copyOf(HOSTS);
    }

    /** 動いているコンピューターの数（試験・コマンド用）。 */
    public static int activeHosts() {
        int n = 0;
        for (ComputerHost h : HOSTS) if (h.isRunning()) n++;
        return n;
    }

    /** 直前の tick で使った命令数。 */
    public static long lastUsed() {
        return scheduler.lastUsed();
    }

    /** スクリプトの tick の後に行う（ホストの関数から、実行の順番を変える操作を頼む）。 */
    static void later(Runnable r) {
        LATER.add(r);
    }

    /** 1 tick ぶん進める（試験からも呼ぶ）。 */
    public static void tick() {
        if (!scheduler.instances().isEmpty()) {
            try {
                scheduler.tick();
            } catch (RuntimeException e) {
                // 実行器の不具合でサーバーを止めない。どのコンピューターかは分からないので記録だけ残す
                com.nishiyu.lunex.Lunex.LOGGER.error("[Lunex Script] コンピューターのスクリプトの tick に失敗しました", e);
            }
        }
        if (!LATER.isEmpty()) {
            List<Runnable> run = List.copyOf(LATER);
            LATER.clear();
            for (Runnable r : run) r.run();
        }
        for (ComputerHost h : List.copyOf(HOSTS)) h.afterTick();
    }

    private static void reset() {
        for (ComputerHost h : List.copyOf(HOSTS)) h.dispose();
        HOSTS.clear();
        LATER.clear();
        scheduler = new ScriptScheduler(Limits.DEFAULT);
    }
}
