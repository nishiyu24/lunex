package com.nishiyu.lunex.script.computer;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.common.util.LoadedChunks;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.ScriptBundle;
import com.nishiyu.lunex.script.ScriptErrors;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.decl.Permission;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.ScriptHost;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.run.Snapshot;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * コンピューター 1 台の Lunex Script（PL-6。DESIGN_PLAN.md B §5.6）。
 *
 * <ul>
 *   <li><b>起動</b>: ワークスペースの起動プログラム（{@code .cs}）を検査・コンパイルし、{@code public override void Main()} をタスクとして始める。誤りがあれば
 *       動かさず、位置付きの誤りを端末に出す</li>
 *   <li><b>実行</b>: スクリプトはサーバーの tick の終わりに主スレッドで進む（{@link ComputerScripts}）。ホストの関数はその場でワールドを読み書きする。
 *       実行時の誤りは起きた処理（{@code Main} かイベントの関数）だけを止め、端末と、起動した人へ通知する</li>
 *   <li><b>止まる所</b>: 親機が tick しない所にあるか、部品のチャンクが使えない間は進まない（{@link #paused}。S-2）</li>
 *   <li><b>保存</b>: ワールドの保存で実行状態を BE の NBT に書き、読み込み後に続きから動かす（{@code Main} をやり直さない）。戻せないとき
 *       （プログラムが変わった・壊れた・形式が違う）は動かさず、理由を端末に出し、元のデータを次に起動するまで残す（副作用のある {@code Main}
 *       を勝手にやり直さない）</li>
 *   <li><b>端末</b>: 1 行を Lunex Script の文（または式）として動かす。行ごとに別のプログラムで、変数は次の行に残らない</li>
 * </ul>
 */
public final class ComputerHost implements ScriptHost, com.nishiyu.lunex.script.Radio.Station {

    public enum State {
        /** 動いていない。 */
        STOPPED,
        /** プログラムが動いている（{@code Main} が終わっても、購読や待ちがあれば動き続ける）。 */
        RUNNING
    }

    /** 端末の行の上限。 */
    public static final int MAX_LOG = 200;
    /** 同時に動かせる端末の行（購読して残るもの）の上限。 */
    public static final int MAX_CONSOLE = 4;
    static final String TAG = "LunexScript";

    private final ComputerBlockEntity computer;
    private State state = State.STOPPED;
    private ScriptInstance instance;
    private Source source;
    /** 起動・復元・端末の行で最後に読んだワークスペースのファイル。 */
    private List<Source> files = List.of();
    private String program = "";
    private ScriptLedger.Context context;
    private final List<ScriptInstance> console = new ArrayList<>();
    private final Deque<String> log = new ArrayDeque<>();
    private final List<String> history = new ArrayList<>();
    private boolean logDirty;
    private UUID operator;
    /** 読み込んだが、まだ戻していない実行状態（ワールドを読めるようになってから戻す）。 */
    private CompoundTag pendingRestore;
    /** 最後に起動できなかった理由。起動できたら空に戻る。 */
    private final StringBuilder trouble = new StringBuilder();
    private boolean starting;
    /** 部品を待っていることを、もう端末に出した。 */
    private boolean waitingShown;
    /** 戻せなかった実行状態（次に起動するまで NBT に残す）。 */
    private CompoundTag rejected;
    private boolean disposed;
    private com.nishiyu.lunex.network.mcnet.ScreenSessionManager screens;
    /** スピーカーを結び付けた画面（止めたときに外す）。 */
    private final Set<net.minecraft.core.BlockPos> linkedScreens = new java.util.HashSet<>();

    public ComputerHost(ComputerBlockEntity computer) {
        this.computer = computer;
        log.add("Lunex Script");
        ComputerScripts.track(this);
    }

    public ComputerBlockEntity computer() {
        return computer;
    }

    public State state() {
        return state;
    }

    public boolean isRunning() {
        return state == State.RUNNING;
    }

    /** 動いているプログラムのファイル名（止まっていれば最後に動かしたもの）。 */
    public String program() {
        return program;
    }

    /** 動いているプログラムの実行状態（試験用。止まっていれば null）。 */
    public ScriptInstance instance() {
        return instance;
    }

    /** 動いている端末の行の数。 */
    public int consoleCount() {
        return console.size();
    }

    /** 戻せなかった実行状態があるか。 */
    public boolean hasRejectedState() {
        return rejected != null;
    }

    public List<String> log() {
        return List.copyOf(log);
    }

    /** 端末で動かせた行（書き出しに使う）。 */
    public List<String> history() {
        return List.copyOf(history);
    }

    /** 誤りを知らせる相手（最後に起動・操作したプレイヤー）。 */
    public void setOperator(UUID player) {
        this.operator = player;
    }

    static Locale locale() {
        return Locale.getDefault().getLanguage().equals("ja") ? Locale.JAPANESE : Locale.ENGLISH;
    }

    private static String t(String ja, String en) {
        return locale() == Locale.JAPANESE ? ja : en;
    }

    // ==========================================
    // 機能と権限
    // ==========================================

    /** このコンピューターの今の機能（メインフレームの部品）。 */
    public Set<String> features() {
        if (computer.getCore() == null || !computer.isMainframeMaster) return Set.of();
        return computer.getCore().features();
    }

    /** このコンピューターの今の権限（{@link ComputerScripts#permissions}）。 */
    public Set<Permission> permissions() {
        boolean upgrade = computer.getCore() != null && computer.getCore().persistentData.getBoolean("HasCommandUpgrade");
        return ComputerScripts.permissions(upgrade);
    }

    public ScriptLedger.Context currentContext() {
        return ComputerScripts.context(features(), permissions());
    }

    // ==========================================
    // 起動と停止
    // ==========================================

    /** 起動プログラムの名前を、読むファイルの名前にする（拡張子がなければ {@code .cs}）。 */
    public static String fileName(String name) {
        if (name == null || name.isBlank()) return "startup" + LunexScript.FILE_EXTENSION;
        String n = name.trim();
        String lower = n.toLowerCase(Locale.ROOT);
        if (lower.endsWith(LunexScript.FILE_EXTENSION)) return n;
        return n + LunexScript.FILE_EXTENSION;
    }

    private String workspace() {
        return computer.getCore() == null ? "" : computer.getCore().getWorkspaceId();
    }

    private MinecraftServer server() {
        return computer.getLevel() == null ? null : computer.getLevel().getServer();
    }

    private WorkspaceFiles.Result read(String file) {
        return ProgramSync.read(workspace(), file);
    }

    /** ワークスペースのファイルを読み直す（補助クラス。PC-7b）。画面のスクリプトの補助クラスも、ここで読んだものを送る。 */
    private List<Source> readFiles() {
        String ws = workspace();
        files = ws == null || ws.isEmpty() ? List.of() : ProgramSync.sources(ws);
        return files;
    }

    /** 画面のスクリプトに、使う補助クラスを付ける（{@code Screen.Load}。起動したときに読んだ内容を使う）。 */
    public String withHelpers(String screenScript) {
        return ScriptBundle.pack(screenScript, files);
    }

    /**
     * プログラムを始める（動いていれば止めてから）。{@code name} が空なら設定した起動プログラム（なければ {@code startup}）。
     *
     * @return 動き始めたら true
     */
    public boolean start(String name) {
        trouble.setLength(0);
        starting = true;
        try {
            return begin(name);
        } finally {
            starting = false;
        }
    }

    /** 最後に起動できなかった理由。なければ空。 */
    public String trouble() {
        return trouble.toString();
    }

    private boolean begin(String name) {
        if (!partsReady()) return false; // 使える名前が決まらない。待っている続きも捨てない
        stop();
        rejected = null;
        pendingRestore = null;
        markUnsaved();
        String file = fileName(name == null || name.isBlank() ? computer.getCore().getProgramName() : name);
        program = file;
        WorkspaceFiles.Result read = read(file);
        if (!read.ok()) {
            error(notRead(read, file, display(workspace())));
            return false;
        }
        String text = read.text();
        context = currentContext();
        ComputerScripts.Compiled c = ComputerScripts.compile(text, readFiles(), context);
        if (!c.ok()) {
            error(t(file + " に誤りがあるので起動しません:", file + " has errors and was not started:"));
            for (String e : c.errors()) error("  " + e);
            return false;
        }
        source = c.source();
        try {
            instance = ScriptInstance.create(c.program(), ComputerScripts.natives(context), this, Limits.DEFAULT);
        } catch (ScriptInstance.LinkException e) {
            error(t(file + " はこのコンピューターで使えない名前を使っています: ", file + " uses names this computer does not provide: ") + e.missing());
            return false;
        } catch (ScriptError e) {
            reportError(e);
            return false;
        }
        instance.start();
        ComputerScripts.add(this, instance);
        state = State.RUNNING;
        openScreens();
        info(t("[System] " + file + " を起動しました", "[System] Started " + file));
        changed();
        return true;
    }

    /** プログラムを読めなかった理由（端末と、モブの LastError）。「ない」と「読めない」を分けて示す。 */
    public static String notRead(WorkspaceFiles.Result read, String file, String workspace) {
        return isAbsent(read)
                ? t("プログラム " + file + " がありません（ワークスペース " + workspace + "）", "Program " + file + " not found (workspace " + workspace + ")")
                : t("プログラム " + file + " を読めません: ", "Program " + file + " could not be read: ") + read.status().message(locale() == Locale.JAPANESE);
    }

    private static boolean isAbsent(WorkspaceFiles.Result read) {
        return read.status() == WorkspaceFiles.Status.MISSING || read.status() == WorkspaceFiles.Status.BAD_NAME;
    }

    /** 続きから動かせない理由（プログラムを読めなかったとき）。 */
    public static String rejectCode(WorkspaceFiles.Result read) {
        return isAbsent(read) ? "PROGRAM_MISSING" : "PROGRAM_UNREADABLE";
    }

    private static String display(String ws) {
        return ws == null || ws.isEmpty() ? "-" : ws;
    }

    /** 止める（購読・待ち・端末の行も止める）。 */
    public void stop() {
        boolean was = state == State.RUNNING;
        if (instance != null) {
            ComputerScripts.remove(instance);
            instance.stop();
            instance = null;
        }
        for (ScriptInstance c : console) {
            ComputerScripts.remove(c);
            c.stop();
        }
        console.clear();
        state = State.STOPPED;
        releaseScreens();
        if (was) {
            markUnsaved(); // 印がないと、読み込みで止める前に戻って動き出す
            info(t("[System] 停止しました", "[System] Stopped"));
            changed();
        }
    }

    /** 止めてから起動し直す（{@code name} が空なら起動プログラム）。 */
    public boolean reboot(String name) {
        return start(name);
    }

    /** BE が消えた・アンロードされた（実行状態は先に NBT へ書いてある）。 */
    public void dispose() {
        if (disposed) return;
        disposed = true;
        // アンロードの後に保存されても続きから動かせるよう、止める前の状態を残す
        if (state == State.RUNNING && instance != null && !instance.isStopped()) {
            CompoundTag out = new CompoundTag();
            save(out);
            pendingRestore = out.getCompound(TAG);
        }
        if (instance != null) {
            ComputerScripts.remove(instance);
            instance.stop();
            instance = null;
        }
        for (ScriptInstance c : console) {
            ComputerScripts.remove(c);
            c.stop();
        }
        console.clear();
        state = State.STOPPED;
        if (screens != null) screens.onShutdown();
        screens = null;
        ComputerScripts.forget(this);
    }

    public boolean isDisposed() {
        return disposed;
    }

    // ==========================================
    // イベント
    // ==========================================

    /** 購読していればイベントを渡す（次のスクリプトの tick に動く）。 */
    public boolean fire(String event, Object... args) {
        if (paused()) return false; // 止まっている間のイベントは、溜めずに捨てる
        boolean any = false;
        if (instance != null && !instance.isStopped() && instance.isSubscribed(event)) any |= instance.dispatch(event, args);
        for (ScriptInstance c : console) if (!c.isStopped() && c.isSubscribed(event)) any |= c.dispatch(event, args);
        return any;
    }

    /**
     * 親機が tick しない所にあるか、部品のチャンクが使えない間は止まる（S-2）。BE がメモリに残っていても、動けば進んだ分が保存されない。
     * チャンクが使えるかだけでは決めない。プログラムがブロックに触れるとチャンクが 1 tick 引き留められるので、動くこと自体が動き続ける理由になってしまう。
     */
    @Override
    public boolean paused() {
        Level level = computer.getLevel();
        return level == null || !level.shouldTickBlocksAt(computer.getBlockPos()) || !computer.partsLoaded();
    }

    /** 部品を確かめ終えたか。まだなら、待っていることを端末に出す。 */
    private boolean partsReady() {
        if (computer.isStructureReady()) return true;
        info(t("[System] 部品の読み込みを待っています。そろってからやり直してください", "[System] Waiting for the parts to load. Try again when they are loaded"));
        changed();
        return false;
    }

    /** BE の tick（{@code tick} のイベント）。読み込んだ実行状態があれば、部品がそろってから、ここで戻す。 */
    public void tick() {
        if (pendingRestore != null && computer.getLevel() != null) {
            if (computer.isStructureReady()) {
                restore();
            } else if (!waitingShown) {
                waitingShown = true;
                info(t("[System] 部品の読み込みを待っています", "[System] Waiting for the parts to load"));
                changed();
            }
        }
        if (state == State.RUNNING) fire("Tick");
    }

    /** スクリプトの tick の後（{@link ComputerScripts#tick}）。終わったプログラム・端末の行を外し、端末をクライアントへ送る。 */
    void afterTick() {
        if (instance != null && instance.takeChanged()) markUnsaved();
        if (state == State.RUNNING && instance != null && (instance.isStopped() || idle(instance))) {
            // main が終わり、購読・待ちも残っていない
            ComputerScripts.remove(instance);
            instance.stop();
            instance = null;
            state = State.STOPPED;
            releaseScreens();
            info(t("[System] " + program + " が終わりました", "[System] " + program + " finished"));
            changed();
        }
        for (var it = console.iterator(); it.hasNext(); ) {
            ScriptInstance c = it.next();
            if (c.isStopped() || idle(c)) {
                ComputerScripts.remove(c);
                c.stop();
                it.remove();
            }
        }
        if (logDirty) {
            logDirty = false;
            computer.sync();
        }
    }

    private static boolean idle(ScriptInstance i) {
        return i.liveTasks() == 0 && i.subscriptionCount() == 0 && i.pendingTimers() == 0 && i.pendingHostOps() == 0 && !i.hasPendingIntake();
    }

    // ==========================================
    // 端末
    // ==========================================

    /**
     * 端末の 1 行を動かす。式なら値を表示し（{@code Console.WriteLine(式)}。配列・List・Dictionary などは
     * {@code Console.WriteLine(Json.Stringify(式))}）、文ならそのまま動かす（文末の {@code ;} は省ける）。
     * 行は別のプログラムとして動かすので、変数は次の行に残らない。
     *
     * @return 検査を通って動き始めたら true
     */
    public boolean execute(String line) {
        info("> " + line);
        String body = line.strip();
        if (body.isEmpty() || !partsReady()) return false;
        if (console.size() >= MAX_CONSOLE) {
            error(t("端末で動いている行が多すぎます（上限 " + MAX_CONSOLE + "）。/wipe で止められます", "Too many console lines are running (limit " + MAX_CONSOLE + "). /wipe stops them"));
            return false;
        }
        ScriptLedger.Context ctx = currentContext();
        List<Source> helpers = readFiles();
        String expr = body.endsWith(";") ? body.substring(0, body.length() - 1) : body;
        String kept = "Console.WriteLine(" + expr + ");";
        ComputerScripts.Compiled c = ComputerScripts.compile(wrapLine(kept), helpers, ctx);
        String statement = body.endsWith(";") || body.endsWith("}") ? body : body + ";";
        if (!c.ok()) {
            String json = "Console.WriteLine(Json.Stringify(" + expr + "));";
            ComputerScripts.Compiled j = ComputerScripts.compile(wrapLine(json), helpers, ctx);
            if (j.ok()) {
                c = j;
                kept = json;
            }
        }
        if (!c.ok()) {
            c = ComputerScripts.compile(wrapLine(statement), helpers, ctx);
            kept = statement;
        }
        if (!c.ok()) {
            // 位置はひな形の中の位置なので出さない
            for (String e : c.errors()) error(e.replaceFirst("^\\d+:\\d+ ", ""));
            return false;
        }
        ScriptInstance inst;
        try {
            inst = ScriptInstance.create(c.program(), ComputerScripts.natives(ctx), this, Limits.DEFAULT);
        } catch (ScriptInstance.LinkException e) {
            error(t("このコンピューターで使えない名前: ", "Not available on this computer: ") + e.missing());
            return false;
        } catch (ScriptError e) {
            reportError(e);
            return false;
        }
        inst.start();
        console.add(inst);
        ComputerScripts.add(this, inst);
        history.add(kept);
        return true;
    }

    /** 端末の 1 行を 1 つのプログラムにする（{@code Main} の中の 2 行目に置く。誤りの位置は PC-1 より前と同じく 2 行目になる）。 */
    private static String wrapLine(String statement) {
        return "public class Terminal : " + HostKind.COMPUTER.baseClass() + " { public override void Main() {\n"
                + statement + "\n} }\n";
    }

    /** 端末で動かせた行を {@code Main} にまとめた書き出し用のプログラム（なければ空）。 */
    public String exportProgram() {
        if (history.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("public class Program : ").append(HostKind.COMPUTER.baseClass())
                .append(" {\n    public override void Main() {\n");
        for (String l : history) sb.append("        ").append(l).append('\n');
        sb.append("    }\n}\n");
        try {
            return LunexScript.format(Source.of(sb.toString()));
        } catch (RuntimeException e) {
            return sb.toString();
        }
    }

    public void clearLog() {
        log.clear();
        changed();
    }

    /** 端末を消して、動いている行とプログラムを止める（{@code /wipe}）。 */
    public void wipe() {
        stop();
        history.clear();
        rejected = null;
        pendingRestore = null;
        markUnsaved();
        log.clear();
        info(t("[System] 止めて消去しました", "[System] Stopped and wiped"));
        changed();
    }

    /** メインフレームの構成が変わった（機能の増減）。動いているプログラムは続ける。 */
    public void reconfigured() {
        if (state == State.RUNNING && context != null && !context.equals(currentContext())) {
            info(t("[System] 構成が変わりました。新しい部品の API は再起動すると使えます", "[System] Configuration changed; reboot to use the APIs of new parts"));
        }
        changed();
    }

    /** 読み込みの後の確認で、部品が保存したときと違っていた。構成は、もう実際の部品に合わせてある（S-2）。 */
    public void structureChanged(Set<String> before, Set<String> after) {
        Set<String> lost = new TreeSet<>(before);
        lost.removeAll(after);
        Set<String> gained = new TreeSet<>(after);
        gained.removeAll(before);
        String detail = (lost.isEmpty() ? "" : t("。なくなった機能: ", "; lost: ") + String.join(", ", lost))
                + (gained.isEmpty() ? "" : t("。増えた機能: ", "; gained: ") + String.join(", ", gained));
        error(t("[System] 部品が、保存したときから変わっていたので、今ある部品に合わせました", "[System] The parts have changed since the last save; using the parts that are there now") + detail);
    }

    // ==========================================
    // 無線（PH-4）
    // ==========================================

    @Override
    public Object radioWorld() {
        return computer.isRemoved() || paused() ? null : computer.getLevel();
    }

    @Override
    public net.minecraft.world.phys.Vec3 radioPosition() {
        return net.minecraft.world.phys.Vec3.atCenterOf(computer.getBlockPos());
    }

    @Override
    public void radioDropped(String channel, int count) {
        info(t("[System] 無線 " + channel + " の受信が多すぎるので " + count + " 件を捨てました（続く間は 1 分ごとに知らせます）",
                "[System] Too many radio messages on " + channel + "; dropped " + count + " (repeated once a minute while it continues)"));
        changed();
    }

    // ==========================================
    // ScriptHost
    // ==========================================

    @Override
    public void log(String text) {
        for (String line : text.split("\n", -1)) append(line);
        changed();
    }

    @Override
    public void reportError(ScriptError error) {
        String where = error.function() == null ? "" : " (" + error.function() + ")";
        String pos = ScriptErrors.position(error, source);
        String msg = pos + error.message(locale()) + where;
        error(msg);
        Lunex.LOGGER.debug("[Lunex Script] {} {}: {}", computer.getBlockPos(), program, msg);
        // /edit で結び付けたコンピューターのページに行の印を出す（vmId は ComputerConsole の open_editor と同じ。1 人用のワールドだけ届く。PL-7）
        String ws = computer.getWorkspaceId();
        if (ws != null && !ws.isEmpty()) {
            com.nishiyu.lunex.network.web.LocalWebSocketServer.sendVmError(com.nishiyu.lunex.network.web.VmKind.COMPUTER, "computer_" + ws, program + " " + msg);
        }
        if (operator != null && server() != null) {
            ServerPlayer p = server().getPlayerList().getPlayer(operator);
            if (p != null) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(p,
                        new com.nishiyu.lunex.network.packet.s2c.S2CPackets.ErrorToastS2CPacket("File: " + program + "\nLine: " + pos.trim() + "\nError: " + error.message(locale())));
            }
        }
    }

    /** システムの行を端末に出す（メインフレームの組み立てなど）。 */
    public void system(String text) {
        append(text);
        changed();
    }

    /** 画面のセッション（最初に使うときに作る）。 */
    public com.nishiyu.lunex.network.mcnet.ScreenSessionManager screens() {
        if (screens == null) {
            screens = new com.nishiyu.lunex.network.mcnet.ScreenSessionManager(this, () -> computer,
                    (player, requestId, endpoint, payload) -> fire("FetchRequest", player, requestId, endpoint, payload));
        }
        return screens;
    }

    /** 画面の部品があれば、起動したときにセッションを開く（画面からの fetch を受け取れるように）。 */
    private void openScreens() {
        if (context != null && context.features().contains(com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants.FEATURE_SCREEN)) screens();
    }

    void linkedScreen(net.minecraft.core.BlockPos pos) {
        linkedScreens.add(pos);
    }

    private void releaseScreens() {
        if (screens != null) {
            screens.onShutdown();
            screens = null;
        }
        if (!linkedScreens.isEmpty() && computer.getLevel() != null) {
            for (var pos : linkedScreens) {
                if (com.nishiyu.lunex.common.util.LoadedChunks.blockEntity(computer.getLevel(), pos) instanceof com.nishiyu.lunex.common.block.ScreenBlockEntity sbe) sbe.setLinkedSpeakers(new ArrayList<>());
            }
        }
        linkedScreens.clear();
    }

    private void info(String text) {
        append(text);
    }

    private void error(String text) {
        if (starting && trouble.length() < 1000) trouble.append(trouble.isEmpty() ? "" : "\n").append(text);
        append("§c" + text + "§r");
        changed();
    }

    private void append(String line) {
        log.addLast(line);
        while (log.size() > MAX_LOG) log.removeFirst();
    }

    private void changed() {
        logDirty = true;
    }

    // ==========================================
    // 保存と復元
    // ==========================================

    /** 実行状態が変わったので、チャンクの保存が要る。毎 tick 呼ぶので、隣のブロックへは知らせない（{@code setChanged} は知らせる）。 */
    private void markUnsaved() {
        if (computer.getLevel() != null && !computer.isRemoved()) LoadedChunks.markUnsaved(computer.getLevel(), computer.getBlockPos());
    }

    /** BE の保存。動いていれば実行状態を書く。 */
    public void save(CompoundTag out) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Program", program);
        if (state == State.RUNNING && instance != null && !instance.isStopped()) {
            try {
                tag.putByteArray("State", instance.save());
                com.nishiyu.lunex.script.Radio.server().save(instance, tag);
                tag.putBoolean("Running", true);
            } catch (RuntimeException e) {
                // 保存できない値（大きすぎるなど）。読み込み後は動かさず、理由を出す
                tag.putBoolean("Running", true);
                tag.putString("SaveError", String.valueOf(e.getMessage()));
            }
        } else if (pendingRestore != null) {
            tag = pendingRestore.copy(); // まだ戻していない（ワールドを読む前に保存された）
        }
        if (rejected != null) tag.put("Rejected", rejected.copy());
        out.put(TAG, tag);
    }

    /** BE の読み込み。実行状態は、ワールドを読めるようになった最初の tick で戻す。 */
    public void load(CompoundTag in) {
        if (!in.contains(TAG, Tag.TAG_COMPOUND)) return;
        CompoundTag tag = in.getCompound(TAG);
        program = tag.getString("Program");
        rejected = tag.contains("Rejected", Tag.TAG_COMPOUND) ? tag.getCompound("Rejected").copy() : null;
        pendingRestore = tag.getBoolean("Running") ? tag.copy() : null;
        waitingShown = false;
    }

    private void restore() {
        CompoundTag tag = pendingRestore;
        pendingRestore = null;
        if (state == State.RUNNING) return;
        String file = tag.getString("Program");
        program = file;
        if (tag.contains("SaveError")) {
            reject(tag, "SAVE_FAILED", tag.getString("SaveError"));
            return;
        }
        WorkspaceFiles.Result read = read(file);
        if (!read.ok()) {
            reject(tag, rejectCode(read), file);
            return;
        }
        String text = read.text();
        context = currentContext();
        ComputerScripts.Compiled c = ComputerScripts.compile(text, readFiles(), context);
        if (!c.ok()) {
            reject(tag, "PROGRAM_CHANGED", String.join("; ", c.errors()));
            return;
        }
        Snapshot.Result r;
        try {
            r = ScriptInstance.restore(c.program(), ComputerScripts.natives(context), this, Limits.DEFAULT, tag.getByteArray("State"));
        } catch (ScriptInstance.LinkException e) {
            reject(tag, "LINK", String.valueOf(e.missing()));
            return;
        }
        if (r instanceof Snapshot.Rejected rej) {
            reject(tag, rej.reason().name(), rej.detail());
            return;
        }
        source = c.source();
        instance = ((Snapshot.Restored) r).instance();
        com.nishiyu.lunex.script.Radio.server().restore(this, instance, tag);
        ComputerScripts.add(this, instance);
        state = State.RUNNING;
        openScreens();
        info(t("[System] " + file + " を続きから動かします", "[System] Resumed " + file));
        changed();
    }

    private void reject(CompoundTag tag, String reason, String detail) {
        CompoundTag kept = new CompoundTag();
        kept.putString("Program", tag.getString("Program"));
        if (tag.contains("State")) kept.putByteArray("State", tag.getByteArray("State"));
        kept.putString("Reason", reason);
        kept.putString("Detail", detail == null ? "" : detail);
        rejected = kept;
        state = State.STOPPED;
        error(t("[System] " + tag.getString("Program") + " を続きから動かせません（" + reason + (detail == null || detail.isEmpty() ? "" : ": " + detail)
                        + "）。止めたままにします。起動し直すと Main から始まります",
                "[System] Could not resume " + tag.getString("Program") + " (" + reason + (detail == null || detail.isEmpty() ? "" : ": " + detail)
                        + "). It stays stopped; starting it again runs Main from the beginning"));
        markUnsaved();
    }

    /** 戻せなかった理由（なければ空）。 */
    public String rejectedReason() {
        return rejected == null ? "" : rejected.getString("Reason");
    }

    // ==========================================
    // クライアントへの同期
    // ==========================================

    /** 端末の行・補完・権限を BE の更新の NBT に書く（クライアントの画面とエディタが使う。機能は構成と一緒に送る）。 */
    public void writeClientData(CompoundTag tag) {
        ListTag logTag = new ListTag();
        for (String line : log) logTag.add(StringTag.valueOf(line));
        tag.put("TerminalLog", logTag);
        ListTag suggest = new ListTag();
        for (String s : suggestions()) suggest.add(StringTag.valueOf(s));
        tag.put("Suggestions", suggest);
        ListTag perms = new ListTag();
        for (Permission p : permissions()) perms.add(StringTag.valueOf(p.name()));
        tag.put("ScriptPermissions", perms);
        tag.putBoolean("ScriptRunning", isRunning());
    }

    /** 端末の補完の候補（台帳から。このコンピューターで使える関数）。 */
    public List<String> suggestions() {
        return ComputerScripts.suggestions(currentContext());
    }
}
