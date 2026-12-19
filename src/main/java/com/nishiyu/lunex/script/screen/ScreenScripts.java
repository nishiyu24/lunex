package com.nishiyu.lunex.script.screen;

import com.nishiyu.lunex.script.ScriptDirections;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.compile.Compiler;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.run.HostOp;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.NativeCall;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.ScriptHost;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.run.ScriptScheduler;
import com.nishiyu.lunex.script.lang.types.Declarations;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 画面（スクリーン）のクライアント側のスクリプト（ホスト {@code screen}。PL-6c。SCRIPT_LANGUAGE.md §5.8）。旧来の Lua の
 * {@code ClientScriptManager}・{@code ClientLuaVM} に代わる。
 *
 * <ul>
 *   <li><b>単位</b>: 画面のセッション 1 つに 1 本。{@link #load} で前のプログラムを止めて入れ替える。入口は {@code void main()}</li>
 *   <li><b>名前</b>: 台帳の {@code screen} の項目（{@code fetch}・{@code Direction}・標準の関数）と、イベント {@code action}（画面の操作）・
 *       {@code server_event}（マシンの {@code screen.broadcastEvent}）</li>
 *   <li><b>fetch</b>: サーバーのマシンへ要求を送り、応答の文字列を {@code Task<string>} で返す。応答が来なければ待ち続ける（セッションを
 *       閉じると捨てる）</li>
 *   <li><b>実行</b>: 呼んだスレッド（クライアントの主スレッド）で {@link #tick} から進める。保存はしない（画面を開き直すと最初から）</li>
 * </ul>
 *
 * <p>ゲームにはつながない純粋な部分で、送信と出力は {@link Bridge} に任せる（試験はここを差し替える）。ゲームへのつなぎは
 * {@code ClientScreenScripts}。
 */
public final class ScreenScripts {

    /** ゲームとのつなぎ。 */
    public interface Bridge {
        /** サーバーへ fetch の要求を送る。 */
        void sendFetch(String sessionId, String requestId, String endpoint);

        /** {@code console.log}・誤り・システムの行。 */
        void log(String sessionId, String line);
    }

    /** fetch の外部の処理の種類。 */
    static final String FETCH_OP = "fetch";

    private final Supplier<ScriptLedger> ledgerSource;
    private final Bridge bridge;
    private ScriptLedger ledger;
    private Declarations declarations;
    private Natives natives;
    private ScriptScheduler scheduler = new ScriptScheduler(Limits.DEFAULT);
    private final Map<String, Session> sessions = new LinkedHashMap<>();
    /** 応答を待っている fetch（要求 ID → セッションと取っ手）。 */
    private final Map<String, Waiting> pending = new HashMap<>();

    private record Waiting(Session session, HostOp op) {
    }

    public ScreenScripts(Supplier<ScriptLedger> ledger, Bridge bridge) {
        this.ledgerSource = ledger;
        this.bridge = bridge;
    }

    /** 画面のホストの文脈（機能・権限はない）。 */
    public static ScriptLedger.Context context() {
        return new ScriptLedger.Context(HostKind.SCREEN, Set.of(), Set.of());
    }

    private ScriptLedger ledger() {
        if (ledger == null) ledger = ledgerSource.get();
        return ledger;
    }

    public Declarations declarations() {
        if (declarations == null) declarations = ledger().declarations(context());
        return declarations;
    }

    Natives natives() {
        if (natives == null) natives = ledger().natives(context(), ScreenScripts::bind);
        return natives;
    }

    // ==========================================
    // ホストの関数
    // ==========================================

    /** 実装した名前（試験で、台帳の画面の項目と過不足がないことを確かめる）。 */
    static Set<String> keys() {
        Set<String> out = new TreeSet<>(Set.of(".fetch", ".on"));
        for (String n : ScriptDirections.NAMES) out.add(ScriptDirections.TYPE + "." + n);
        return out;
    }

    private static Natives.Function bind(String key) {
        Natives.Function d = ScriptDirections.bind(key);
        if (d != null) return d;
        return switch (key) {
            case ".fetch" -> c -> session(c).fetch(c);
            case ".on" -> c -> {
                c.subscribe(c.stringArg(0), c.arg(1));
                return null;
            };
            default -> null;
        };
    }

    private static Session session(NativeCall c) {
        if (c.instance().host() instanceof Session s) return s;
        throw new ScriptError(RuntimeCode.HOST_ERROR, c.name(), "画面の外では使えません");
    }

    // ==========================================
    // セッション
    // ==========================================

    /**
     * セッションのプログラムを入れ替える（前のプログラムは止める）。空の内容なら止めるだけ。
     *
     * @return 動き始めたら true（誤りは {@link Bridge#log} に位置付きで出す）
     */
    public boolean load(String sessionId, String text) {
        clear(sessionId);
        if (text == null || text.isBlank()) return false;
        Source source = Source.of(text);
        LunexScript.Analysis a = LunexScript.analyze(source, declarations());
        if (a.hasErrors()) {
            List<String> errors = new ArrayList<>();
            for (Diagnostic d : a.diagnostics()) {
                if (!d.isError()) continue;
                if (errors.size() == 5) {
                    errors.add("...");
                    break;
                }
                errors.add(source.position(d.span().start()) + " " + d.message(locale()));
            }
            bridge.log(sessionId, t("[System] 画面のスクリプトに誤りがあるので動かしません:", "[System] The screen script has errors and was not started:")
                    + "\n  " + String.join("\n  ", errors));
            if (looksLikeLua(text)) bridge.log(sessionId, LUA_NOTICE.get());
            return false;
        }
        CompiledProgram program;
        try {
            program = Compiler.compile(a);
        } catch (Compiler.CompileException e) {
            bridge.log(sessionId, "[System] " + e.getMessage());
            return false;
        }
        Session s = new Session(sessionId, source);
        try {
            s.instance = ScriptInstance.create(program, natives(), s, Limits.DEFAULT);
        } catch (ScriptInstance.LinkException e) {
            bridge.log(sessionId, t("[System] 画面で使えない名前: ", "[System] Names screens do not provide: ") + e.missing());
            return false;
        } catch (ScriptError e) {
            s.reportError(e);
            return false;
        }
        sessions.put(sessionId, s);
        s.instance.start();
        scheduler.add(s.instance);
        return true;
    }

    /** セッションを閉じる（プログラムを止め、応答待ちの fetch を捨てる）。 */
    public void clear(String sessionId) {
        Session s = sessions.remove(sessionId);
        if (s == null) return;
        s.stop();
    }

    /** すべて閉じる（ワールドから出た）。 */
    public void clearAll() {
        for (String id : List.copyOf(sessions.keySet())) clear(id);
        pending.clear();
        scheduler = new ScriptScheduler(Limits.DEFAULT);
    }

    /** 画面の操作（ボタンなど）。購読していれば {@code on("action", (name, value) => …)} に渡す。 */
    public boolean action(String sessionId, String name, Object value) {
        return fire(sessionId, "action", name, value == null ? "" : String.valueOf(value));
    }

    /** マシンからのイベント（{@code screen.broadcastEvent}）。購読していれば {@code on("server_event", (name, json) => …)} に渡す。 */
    public boolean serverEvent(String sessionId, String name, String json) {
        return fire(sessionId, "server_event", name, json == null ? "" : json);
    }

    private boolean fire(String sessionId, String event, Object... args) {
        Session s = sessions.get(sessionId);
        if (s == null || s.instance == null || s.instance.isStopped() || !s.instance.isSubscribed(event)) return false;
        return s.instance.dispatch(event, args);
    }

    /** fetch の応答。待っている要求がなければ（閉じた・知らない）何もしない。 */
    public boolean fetchResponse(String requestId, String json) {
        Waiting p = pending.remove(requestId);
        if (p == null || sessions.get(p.session.id) != p.session) return false;
        p.op.complete(json == null ? "" : json);
        return true;
    }

    /** 1 tick ぶん進め、終わったプログラムを外す。 */
    public void tick() {
        if (sessions.isEmpty()) return;
        try {
            scheduler.tick();
        } catch (RuntimeException e) {
            com.nishiyu.lunex.Lunex.LOGGER.error("[Lunex Script] 画面のスクリプトの tick に失敗しました", e);
        }
        for (Session s : List.copyOf(sessions.values())) {
            ScriptInstance i = s.instance;
            if (i == null) continue;
            if (i.isStopped() || i.liveTasks() == 0 && i.subscriptionCount() == 0 && i.pendingTimers() == 0 && i.pendingHostOps() == 0 && !i.hasPendingIntake()) {
                sessions.remove(s.id);
                s.stop();
            }
        }
    }

    /** 動いているセッション（試験・表示用）。 */
    public Set<String> sessions() {
        return Set.copyOf(sessions.keySet());
    }

    /** 応答を待っている fetch の数（試験用）。 */
    int pendingFetches() {
        return pending.size();
    }

    /** 実行の順番に入っているか（試験用）。 */
    boolean isScheduled(String sessionId) {
        Session s = sessions.get(sessionId);
        return s != null && s.instance != null && scheduler.instances().contains(s.instance);
    }

    // ==========================================
    // 1 つのセッションのホスト
    // ==========================================

    private final class Session implements ScriptHost {
        final String id;
        final Source source;
        ScriptInstance instance;

        Session(String id, Source source) {
            this.id = id;
            this.source = source;
        }

        Object fetch(NativeCall c) {
            String endpoint = c.stringArg(0);
            String requestId = UUID.randomUUID().toString();
            HostOp op = c.beginHostOp(FETCH_OP, endpoint);
            pending.put(requestId, new Waiting(this, op));
            bridge.sendFetch(id, requestId, endpoint);
            return op.task();
        }

        void stop() {
            pending.values().removeIf(p -> p.session == this);
            if (instance != null) {
                scheduler.remove(instance);
                instance.stop();
                instance = null;
            }
        }

        @Override
        public void log(String text) {
            bridge.log(id, text);
        }

        @Override
        public void reportError(ScriptError error) {
            String where = error.function() == null ? "" : " (" + error.function() + ")";
            String pos = error.span() != null && error.span().start() <= source.text().length() ? source.position(error.span().start()) + " " : "";
            bridge.log(id, "[Error] " + pos + error.message(locale()) + where);
        }

        @Override
        public com.nishiyu.lunex.script.lang.run.HostValue resolve(String hostType, String hostId) {
            return ScriptDirections.resolve(hostType, hostId);
        }
    }

    // ==========================================
    // 文言
    // ==========================================

    private static final Supplier<String> LUA_NOTICE = () -> t(
            "[System] 画面のスクリプトは Lunex Script（void main() { … }）で書きます。Lua はもう動きません（docs/MACHINE_GUIDE.md）。",
            "[System] Screen scripts are written in Lunex Script (void main() { … }). Lua no longer runs (docs/MACHINE_GUIDE.md).");

    private static final java.util.regex.Pattern LUA_HINT = java.util.regex.Pattern.compile("(?m)^\\s*(--|local\\s|function\\s+\\w+\\s*\\(|end\\s*$)");

    /** Lua らしい内容か（誤りのときに書き直しを案内するだけに使う）。 */
    static boolean looksLikeLua(String text) {
        return LUA_HINT.matcher(text).find();
    }

    static Locale locale() {
        return Locale.getDefault().getLanguage().equals("ja") ? Locale.JAPANESE : Locale.ENGLISH;
    }

    private static String t(String ja, String en) {
        return locale() == Locale.JAPANESE ? ja : en;
    }
}
