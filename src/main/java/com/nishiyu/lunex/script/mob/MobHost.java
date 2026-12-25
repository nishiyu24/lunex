package com.nishiyu.lunex.script.mob;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.ScriptErrors;
import com.nishiyu.lunex.script.ai.EntityRef;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.run.HostOp;
import com.nishiyu.lunex.script.lang.run.HostValue;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.ScriptHost;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.run.Snapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * モブ 1 体の個別プログラム（ホスト {@code mob}。PL-6b。DESIGN_PLAN.md B §5.7）。
 *
 * <ul>
 *   <li><b>起動</b>: モブのワークスペースのプログラム（{@code .cs}）を検査・コンパイルし、{@code async Task Main(Mob mob)} をタスクとして始める。
 *       {@code mechanical} のモブだけが動かせる。誤りがあれば動かさず、位置付きの誤りを {@code LastError} に書く</li>
 *   <li><b>実行</b>: スクリプトはサーバーの tick の終わりに主スレッドで進む（{@link MobScripts}）。ホストの関数はその場でモブを読み書きする。
 *       グリッドの動作は {@code Task<bool>} を返し、モブの tick で動作が終わると結果が届く</li>
 *   <li><b>保存</b>: ワールドの保存で実行状態をエンティティの NBT に書き、読み込み後に続きから動かす（{@code Main} をやり直さない）。戻せないときは
 *       止めたままにし、理由を {@code LastError} に書く。途中だったグリッドの動作は {@code false}（出し入れは 0）で返す</li>
 *   <li><b>除去</b>: 除去・アンロードで実行状態を解放する（スレッドはない。待っているグリッドの動作の結果は捨てる）</li>
 * </ul>
 */
public final class MobHost implements ScriptHost, com.nishiyu.lunex.script.Radio.Station {

    public enum State {
        STOPPED,
        RUNNING
    }

    /** 覚えておく {@code Console.WriteLine} とシステムの行の数（試験・診断用。保存しない）。 */
    public static final int MAX_LOG = 50;
    public static final String TAG = "LunexScript";
    /** グリッドの動作の外部の処理の種類。 */
    static final String GRID_OP = "grid";
    /** 容器との出し入れの外部の処理の種類（結果は動いた数。PH-1）。 */
    static final String TRANSFER_OP = "grid_transfer";

    private final CustomBioMobEntity mob;
    private State state = State.STOPPED;
    private ScriptInstance instance;
    private Source source;
    private String program = "";
    private final Deque<String> log = new ArrayDeque<>();
    private UUID operator;
    private EntityRef self;
    /** 読み込んだが、まだ戻していない実行状態（ワールドに参加した最初の tick に戻す）。 */
    private CompoundTag pendingRestore;
    /** 戻せなかった実行状態（次に起動するまで NBT に残す）。 */
    private CompoundTag rejected;
    private boolean disposed;
    /** 終わったが、まだスクリプトに届いていない動作の結果。保存に含め、「動いたのに失敗」と返さない。 */
    private final Map<HostOp, Object> finished = new LinkedHashMap<>();
    /** 復元している間だけ、保存の時点で終わっていた動作の結果（外部の処理の ID → 値）。 */
    private Map<Long, Integer> restoredResults = Map.of();

    public MobHost(CustomBioMobEntity mob) {
        this.mob = mob;
    }

    public CustomBioMobEntity mob() {
        return mob;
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

    public List<String> log() {
        return List.copyOf(log);
    }

    public boolean hasRejectedState() {
        return rejected != null;
    }

    /** 戻せなかった理由（なければ空）。 */
    public String rejectedReason() {
        return rejected == null ? "" : rejected.getString("Reason");
    }

    public boolean isDisposed() {
        return disposed;
    }

    /** 誤りを知らせる相手（最後に起動したプレイヤー）。 */
    public void setOperator(@Nullable UUID player) {
        this.operator = player;
    }

    static Locale locale() {
        return Locale.getDefault().getLanguage().equals("ja") ? Locale.JAPANESE : Locale.ENGLISH;
    }

    private static String t(String ja, String en) {
        return locale() == Locale.JAPANESE ? ja : en;
    }

    /** スクリプトに渡すこのモブの取っ手。 */
    EntityRef self() {
        if (self == null) self = new EntityRef("Mob", mob.getStringUUID());
        return self;
    }

    // ==========================================
    // 起動と停止
    // ==========================================

    /** プログラムの名前を、読むファイルの名前にする（拡張子がなければ {@code .cs}。空なら null）。 */
    @Nullable
    public static String fileName(@Nullable String name) {
        if (name == null || name.isBlank()) return null;
        String n = name.trim();
        String lower = n.toLowerCase(Locale.ROOT);
        if (lower.endsWith(LunexScript.FILE_EXTENSION)) return n;
        return n + LunexScript.FILE_EXTENSION;
    }

    /** モブのワークスペース（未設定なら UUID から決まる既定）。 */
    public String workspace() {
        return mob.workspaceId != null && !mob.workspaceId.isEmpty() ? mob.workspaceId : "biomob_" + mob.getUUID().toString().substring(0, 8);
    }

    private MinecraftServer server() {
        return mob.level().getServer();
    }

    private WorkspaceFiles.Result read(String file) {
        return ProgramSync.read(workspace(), file);
    }

    /**
     * プログラムを始める（動いていれば止めてから）。{@code name} が空ならモブに設定したプログラム。
     *
     * @return 動き始めたら true
     */
    public boolean start(@Nullable String name) {
        stop();
        rejected = null;
        pendingRestore = null;
        String file = fileName(name == null || name.isBlank() ? mob.programName : name);
        if (file == null) {
            error(t("動かすプログラムが選ばれていません", "No program is selected"));
            return false;
        }
        program = file;
        if (!mob.isMechanical()) {
            error(t("個別プログラムは mechanical のモブだけが動かせます", "Only mechanical mobs can run programs"));
            return false;
        }
        WorkspaceFiles.Result read = read(file);
        if (!read.ok()) {
            error(com.nishiyu.lunex.script.computer.ComputerHost.notRead(read, file, workspace()));
            return false;
        }
        String text = read.text();
        MobScripts.Compiled c = MobScripts.compile(text, ProgramSync.sources(workspace()));
        if (!c.ok()) {
            error(t(file + " に誤りがあるので起動しません:", file + " has errors and was not started:") + "\n  " + String.join("\n  ", c.errors()));
            return false;
        }
        try {
            instance = ScriptInstance.create(c.program(), MobScripts.natives(), this, Limits.DEFAULT);
        } catch (ScriptInstance.LinkException e) {
            error(t(file + " はモブで使えない名前を使っています: ", file + " uses names mobs do not provide: ") + e.missing());
            return false;
        } catch (ScriptError e) {
            reportError(e);
            return false;
        }
        source = c.source();
        // 前のプログラムの動作（グリッドの動作・目的地・木）を消す。グリッドのロックは残す
        mob.resetForProgram();
        mob.grid.clearFailure();
        mob.getPersistentData().remove("LastError");
        instance.start(self());
        MobScripts.add(this, instance);
        state = State.RUNNING;
        info(t("[System] " + file + " を起動しました", "[System] Started " + file));
        return true;
    }

    /** 止める（購読・待ちも止め、進行中のグリッドの動作・目的地を消す）。 */
    public void stop() {
        boolean was = state == State.RUNNING;
        if (instance != null) {
            MobScripts.remove(instance);
            instance.stop();
            instance = null;
            finished.clear();
        }
        state = State.STOPPED;
        if (was) {
            mob.resetForProgram();
            info(t("[System] 停止しました", "[System] Stopped"));
        }
    }

    /** 止めて、戻せなかった実行状態も捨てる（設定画面の「記憶の消去」）。 */
    public void wipe() {
        stop();
        rejected = null;
        pendingRestore = null;
        mob.resetForProgram();
    }

    /** モブがワールドから外れた（除去・アンロード）。実行状態を解放する（保存は先に済んでいる）。 */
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
            MobScripts.remove(instance);
            instance.stop();
            instance = null;
            finished.clear();
        }
        state = State.STOPPED;
        MobScripts.forget(this);
    }

    // ==========================================
    // 無線（PH-4）
    // ==========================================

    @Override
    public Object radioWorld() {
        return mob.isRemoved() ? null : mob.level();
    }

    @Override
    public net.minecraft.world.phys.Vec3 radioPosition() {
        return mob.position();
    }

    @Override
    public void radioDropped(String channel, int count) {
        log(t("[System] 無線 " + channel + " の受信が多すぎるので " + count + " 件を捨てました（続く間は 1 分ごとに知らせます）",
                "[System] Too many radio messages on " + channel + "; dropped " + count + " (repeated once a minute while it continues)"));
    }

    // ==========================================
    // tick とイベント
    // ==========================================

    /** モブのサーバーの tick。読み込んだ実行状態があれば、ここで戻す（ワールドに参加した後の最初の tick）。 */
    public void tick() {
        if (disposed) return;
        if (pendingRestore != null) restore();
    }

    /** グリッドの動作が終わった。結果は次のスクリプトの tick に届く。 */
    void finish(HostOp op, Object value) {
        if (instance != null) finished.put(op, value); // 止めたときの中断は、誰も受け取らない
        op.complete(value);
    }

    /** スクリプトの tick の後（{@link MobScripts#tick}）。終わったプログラムを外す。 */
    void afterTick() {
        finished.keySet().removeIf(op -> op.task().isDone());
        if (state == State.RUNNING && instance != null && (instance.isStopped() || idle(instance))) {
            // main が終わり、購読・待ちも残っていない（グリッドのロックと目的地は残す）
            MobScripts.remove(instance);
            instance.stop();
            instance = null;
            finished.clear();
            state = State.STOPPED;
            info(t("[System] " + program + " が終わりました", "[System] " + program + " finished"));
        }
    }

    private static boolean idle(ScriptInstance i) {
        return i.liveTasks() == 0 && i.subscriptionCount() == 0 && i.pendingTimers() == 0 && i.pendingHostOps() == 0 && !i.hasPendingIntake();
    }

    /** 購読していればイベントを渡す（次のスクリプトの tick に動く）。エンティティは取っ手に、{@code float} は {@code double} にする。 */
    public boolean fire(String event, Object... args) {
        if (instance == null || instance.isStopped() || !instance.isSubscribed(event)) return false;
        Object[] a = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            Object v = args[i];
            if (v instanceof Entity e) v = ref(e);
            else if (v instanceof Float f) v = (double) f;
            else if (v instanceof BlockPos p) v = com.nishiyu.lunex.script.ai.AiValues.pos(p.getX(), p.getY(), p.getZ());
            a[i] = v;
        }
        return instance.dispatch(event, a);
    }

    public boolean isSubscribed(String event) {
        return instance != null && !instance.isStopped() && instance.isSubscribed(event);
    }

    /** 攻撃を受けた（{@code mob.Hurt += …}。{@code source} は損傷の種類の ID。共有 AI と同じ）。 */
    public void onHurt(float amount, DamageSource source) {
        fire("Hurt", (double) amount, source.getMsgId(), source.getEntity());
    }

    /** 右クリックされた。購読していれば渡して true（クリックを使ったことにする）。 */
    public boolean onClick(Player player) {
        return fire("Click", player);
    }

    EntityRef ref(Entity e) {
        if (e == mob) return self();
        EntityRef r = new EntityRef(e instanceof Player ? "Player" : "Entity", e.getStringUUID());
        if (e instanceof Player p) r.name(p.getGameProfile().getName()); // ログアウトした後も名前を読める
        return r;
    }

    /** 取っ手のエンティティ（このモブのワールドで探す。いなければ null）。 */
    @Nullable
    Entity live(EntityRef r) {
        if (r.hostId().equals(mob.getStringUUID())) return mob;
        if (!(mob.level() instanceof ServerLevel sl)) return null;
        try {
            return sl.getEntity(UUID.fromString(r.hostId()));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ==========================================
    // ScriptHost
    // ==========================================

    @Override
    public void log(String text) {
        for (String line : text.split("\n", -1)) append(line);
        Lunex.LOGGER.info("[BioMob {}] {}", mob.getStringUUID().substring(0, 8), text);
        if (mob.getPersistentData().getBoolean("DebugLog")) {
            broadcastNearby(List.of(Component.literal("§b[Mob] " + text)));
        }
    }

    @Override
    public void reportError(ScriptError error) {
        String where = error.function() == null ? "" : " (" + error.function() + ")";
        String pos = ScriptErrors.position(error, source);
        error(program + " " + pos + error.message(locale()) + where);
    }

    @Override
    public HostValue resolve(String hostType, String hostId) {
        if (hostType.equals("Mob") || hostType.equals("Entity") || hostType.equals("Player")) {
            if (hostId.equals(mob.getStringUUID())) return self();
            return new EntityRef(hostType, hostId);
        }
        return null;
    }

    /**
     * 保存の時点で待っていたグリッドの動作。終わっていたものはその結果で、途中のものは中断として {@code false}（出し入れは 0）で返す。
     * ほかは中断（既定）。
     */
    @Override
    public Pending restorePending(RestoredOp op) {
        boolean transfer = TRANSFER_OP.equals(op.kind());
        if (!transfer && !GRID_OP.equals(op.kind())) return new Interrupt();
        Integer done = op.op() == null ? null : restoredResults.get(op.op().opId());
        if (done == null && mob != null) mob.grid.noteInterrupted();
        int value = done == null ? 0 : done;
        return new Complete(transfer ? (Object) value : (Object) (value != 0));
    }

    private void info(String text) {
        append(text);
    }

    /** 誤りを {@code LastError}・起動した人へのトースト・（DebugLog のとき）近くのプレイヤーへ出す。 */
    private void error(String text) {
        append("§c" + text + "§r");
        Lunex.LOGGER.debug("[BioMob {}] {}", mob.getStringUUID().substring(0, 8), text);
        mob.getPersistentData().putString("LastError", text);
        MinecraftServer server = server();
        if (operator != null && server != null) {
            ServerPlayer p = server.getPlayerList().getPlayer(operator);
            if (p != null && !p.hasDisconnected()) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(p,
                        new com.nishiyu.lunex.network.packet.s2c.S2CPackets.ErrorToastS2CPacket(text));
            }
        }
        if (mob.getPersistentData().getBoolean("DebugLog")) {
            List<Component> lines = new java.util.ArrayList<>();
            for (String line : text.split("\n")) lines.add(Component.literal("§c" + line));
            broadcastNearby(lines);
        }
        com.nishiyu.lunex.network.web.LocalWebSocketServer.sendVmError(com.nishiyu.lunex.network.web.VmKind.ENTITY, "biomob_" + mob.getId(), text);
    }

    private void broadcastNearby(List<Component> lines) {
        if (mob.isRemoved()) return;
        for (Player player : mob.level().players()) {
            if (player.distanceToSqr(mob) < 100) {
                for (Component c : lines) player.sendSystemMessage(c);
            }
        }
    }

    private void append(String line) {
        log.addLast(line);
        while (log.size() > MAX_LOG) log.removeFirst();
    }

    // ==========================================
    // 保存と復元
    // ==========================================

    /** エンティティの保存。動いていれば実行状態を書く。 */
    public void save(CompoundTag out) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Program", program);
        if (state == State.RUNNING && instance != null && !instance.isStopped()) {
            try {
                tag.putByteArray("State", instance.save());
                com.nishiyu.lunex.script.Radio.server().save(instance, tag);
                tag.putBoolean("Running", true);
                saveFinished(tag);
            } catch (RuntimeException e) {
                tag.putBoolean("Running", true);
                tag.putString("SaveError", String.valueOf(e.getMessage()));
            }
        } else if (pendingRestore != null) {
            tag = pendingRestore.copy();
        }
        if (rejected != null) tag.put("Rejected", rejected.copy());
        out.put(TAG, tag);
    }

    /** 終わったが届いていない動作の結果（{@code State} の中では、待っている途中として書かれる）。 */
    private void saveFinished(CompoundTag tag) {
        long[] ops = new long[finished.size()];
        int[] values = new int[finished.size()];
        int n = 0;
        for (Map.Entry<HostOp, Object> e : finished.entrySet()) {
            if (e.getKey().task().isDone()) continue;
            ops[n] = e.getKey().opId();
            values[n++] = e.getValue() instanceof Integer i ? i : Boolean.TRUE.equals(e.getValue()) ? 1 : 0;
        }
        if (n == 0) return;
        tag.putLongArray("FinishedOps", Arrays.copyOf(ops, n));
        tag.putIntArray("FinishedValues", Arrays.copyOf(values, n));
    }

    private static Map<Long, Integer> loadFinished(CompoundTag tag) {
        long[] ops = tag.getLongArray("FinishedOps");
        int[] values = tag.getIntArray("FinishedValues");
        Map<Long, Integer> out = new HashMap<>();
        for (int i = 0; i < Math.min(ops.length, values.length); i++) out.put(ops[i], values[i]);
        return out;
    }

    /**
     * エンティティの読み込み。実行状態は、ワールドに参加した最初の tick で戻す。
     */
    public void load(CompoundTag in) {
        pendingRestore = null;
        rejected = null;
        if (in.contains(TAG, Tag.TAG_COMPOUND)) {
            CompoundTag tag = in.getCompound(TAG);
            program = tag.getString("Program");
            rejected = tag.contains("Rejected", Tag.TAG_COMPOUND) ? tag.getCompound("Rejected").copy() : null;
            if (tag.getBoolean("Running")) pendingRestore = tag.copy();
        }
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
        if (!mob.isMechanical()) {
            reject(tag, "NOT_MECHANICAL", "");
            return;
        }
        WorkspaceFiles.Result read = read(file);
        if (!read.ok()) {
            reject(tag, com.nishiyu.lunex.script.computer.ComputerHost.rejectCode(read), file);
            return;
        }
        String text = read.text();
        MobScripts.Compiled c = MobScripts.compile(text, ProgramSync.sources(workspace()));
        if (!c.ok()) {
            reject(tag, "PROGRAM_CHANGED", String.join("; ", c.errors()));
            return;
        }
        Snapshot.Result r;
        restoredResults = loadFinished(tag);
        try {
            r = ScriptInstance.restore(c.program(), MobScripts.natives(), this, Limits.DEFAULT, tag.getByteArray("State"));
        } catch (ScriptInstance.LinkException e) {
            reject(tag, "LINK", String.valueOf(e.missing()));
            return;
        } finally {
            restoredResults = Map.of();
        }
        if (r instanceof Snapshot.Rejected rej) {
            reject(tag, rej.reason().name(), rej.detail());
            return;
        }
        source = c.source();
        instance = ((Snapshot.Restored) r).instance();
        com.nishiyu.lunex.script.Radio.server().restore(this, instance, tag);
        MobScripts.add(this, instance);
        state = State.RUNNING;
        info(t("[System] " + file + " を続きから動かします", "[System] Resumed " + file));
    }

    private void reject(CompoundTag tag, String reason, String detail) {
        CompoundTag kept = new CompoundTag();
        kept.putString("Program", tag.getString("Program"));
        if (tag.contains("State")) kept.putByteArray("State", tag.getByteArray("State"));
        kept.putString("Reason", reason);
        kept.putString("Detail", detail == null ? "" : detail);
        rejected = kept;
        state = State.STOPPED;
        String d = detail == null || detail.isEmpty() ? "" : ": " + detail;
        error(t("[System] " + tag.getString("Program") + " を続きから動かせません（" + reason + d + "）。止めたままにします。起動し直すと Main から始まります",
                "[System] Could not resume " + tag.getString("Program") + " (" + reason + d + "). It stays stopped; starting it again runs Main from the beginning"));
    }
}
