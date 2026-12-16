package com.nishiyu.lunex.lua;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.lua.APIRegistry.LuaFunction;
import com.nishiyu.lunex.api.bio.CustomGoalAPI;
import com.nishiyu.lunex.api.bio.EntitySystemAPI;
import com.nishiyu.lunex.api.bio.MobEntityAPI;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;

public class EntityServerLuaVM extends BaseLuaVM {

    private static final ExecutorService ENTITY_VM_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private static final Set<String> SYSTEM_GLOBALS = Set.of(
            "_G", "_VERSION", "assert", "error", "getmetatable", "next", "pcall", "print", "rawequal", "rawget", "rawlen", "rawset",
            "select", "setmetatable", "tonumber", "tostring", "type", "xpcall", "coroutine", "math", "string", "table", "io", "os",
            "package", "collectgarbage", "dofile", "load", "loadfile", "require",
            "mob", "goal",
            "on_init", "on_tick", "on_hurt", "on_reach_target", "on_click",
            "GoalAction", "GoalCondition", "Direction"
    );

    private final CustomBioMobEntity mob;
    private final Map<Class<?>, Object> apiCache = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Runnable> mainThreadTasks = new ConcurrentLinkedQueue<>();
    /**
     * Lua スレッドからメインスレッドへの通知（LastError の記録・デバッグ出力・エラートースト）。
     * Lua スレッドは Entity・NBT・プレイヤーへ直接触れず、ここへ積むだけにする（決定 LG）。上限を超えた分は捨てる。
     */
    private final ConcurrentLinkedQueue<Runnable> notices = new ConcurrentLinkedQueue<>();
    private final java.util.concurrent.atomic.AtomicInteger noticeCount = new java.util.concurrent.atomic.AtomicInteger();
    private static final int MAX_PENDING_NOTICES = 256;
    private static final int NOTICES_PER_TICK = 64;
    /** メインスレッドが毎 tick 写す {@code DebugLog} フラグ（Lua スレッドは NBT を読まない）。 */
    private volatile boolean debugLog;
    private final LinkedBlockingQueue<LuaEvent> pendingEvents = new LinkedBlockingQueue<>();
    public CompoundTag memoryBuffer;
    private Future<?> taskFuture;

    public Player currentPlayer;

    public EntityServerLuaVM(CustomBioMobEntity mob) {
        super();
        this.mob = mob;
    }

    @SuppressWarnings("unchecked")
    public <T> T getOrCreateAPI(Class<T> clazz, java.util.function.Function<EntityServerLuaVM, T> factory) {
        T instance = (T) apiCache.get(clazz);
        if (instance == null) {
            synchronized (apiCache) {
                instance = (T) apiCache.get(clazz);
                if (instance == null) {
                    instance = factory.apply(this);
                    apiCache.put(clazz, instance);
                }
            }
        }
        return instance;
    }

    protected void registerAPI(String namespace, Object apiInstance) {
        LuaValue coercedInstance = CoerceJavaToLua.coerce(apiInstance);
        LuaTable apiTable = new LuaTable();

        for (java.lang.reflect.Method m : apiInstance.getClass().getDeclaredMethods()) {
            if (m.isAnnotationPresent(LuaFunction.class)) {
                String methodName = m.getName();
                LuaValue methodVal = coercedInstance.get(methodName);

                apiTable.set(methodName, new org.luaj.vm2.lib.VarArgFunction() {
                    @Override
                    public org.luaj.vm2.Varargs invoke(org.luaj.vm2.Varargs args) {
                        int n = args.narg();
                        LuaValue[] combined = new LuaValue[n + 1];
                        combined[0] = coercedInstance;
                        for (int i = 0; i < n; i++) {
                            combined[i + 1] = args.arg(i + 1);
                        }
                        return methodVal.invoke(org.luaj.vm2.LuaValue.varargsOf(combined));
                    }
                });
            }
        }

        String[] parts = namespace.split("\\.");
        LuaValue current = globals;

        for (int i = 0; i < parts.length - 1; i++) {
            LuaValue next = current.get(parts[i]);
            if (next.isnil()) {
                next = new LuaTable();
                current.set(parts[i], next);
            }
            current = next;
        }

        LuaValue existing = current.get(parts[parts.length - 1]);
        if (existing.istable()) {
            LuaTable exTable = (LuaTable) existing;
            for (LuaValue key : apiTable.keys()) {
                exTable.set(key, apiTable.get(key));
            }
        } else {
            current.set(parts[parts.length - 1], apiTable);
        }
    }

    protected void initSandboxAndAPIs() {
        initBaseSandbox();

        final int currentExecId = this.executionId.get();

        registerAPI("system", getOrCreateAPI(EntitySystemAPI.class, vm -> new EntitySystemAPI(vm, this.mob)));
        registerAPI("mob", new MobEntityAPI(this.mob, this));
        registerAPI("goal", new CustomGoalAPI());

        globals.set("GoalCondition", CustomGoalAPI.buildComponentFactories(com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry.getConditionKeys(), com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry::getConditionArgs));
        globals.set("GoalAction", CustomGoalAPI.buildComponentFactories(com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry.getActionKeys(), com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry::getActionArgs));

        // グリッド動作（mob.dig / mob.place）用の方向定数
        globals.load(com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection.luaEnumDefinition(), "Direction").call();

        globals.set("print", new org.luaj.vm2.lib.VarArgFunction() {
            @Override
            public org.luaj.vm2.Varargs invoke(org.luaj.vm2.Varargs args) {
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i <= args.narg(); i++) {
                    sb.append(args.arg(i).tojstring());
                    if (i < args.narg()) sb.append("  ");
                }
                String messageStr = sb.toString();
                Lunex.LOGGER.info("[EntityVM Print] " + messageStr);

                if (messageStr.toLowerCase().contains("error:")) {
                    reportError(parseLuaErrorString(messageStr));
                } else if (debugLog) {
                    postNotice(() -> broadcastNearby(List.of(Component.literal("§b[EntityLua] " + messageStr))));
                }
                return LuaValue.NIL;
            }
        });

        globals.set("sys_pollEvent", new OneArgFunction() {
            @Override
            public LuaValue call(LuaValue timeoutVal) {
                if (!isValidRun(currentExecId)) throw new org.luaj.vm2.LuaError("VM Stopped");
                try {
                    LuaEvent ev;
                    long timeout = timeoutVal.isnil() ? 0 : timeoutVal.tolong();

                    if (timeout < 0) {
                        ev = pendingEvents.take();
                    } else if (timeout == 0) {
                        ev = pendingEvents.poll();
                    } else {
                        ev = pendingEvents.poll(timeout, TimeUnit.MILLISECONDS);
                    }

                    if (ev == null) {
                        if (!isValidRun(currentExecId)) throw new org.luaj.vm2.LuaError("VM Stopped");
                        return LuaValue.NIL;
                    }

                    LuaTable t = new LuaTable();
                    t.set("name", LuaValue.valueOf(ev.name()));
                    LuaTable args = new LuaTable();
                    if (ev.args() != null) {
                        for (int i = 0; i < ev.args().length; i++) {
                            args.set(i + 1, CoerceJavaToLua.coerce(ev.args()[i]));
                        }
                    }
                    t.set("args", args);

                    if (ev.name().equals("dispatchEvent")) {
                        LuaValue mobApi = globals.get("mob");
                        if (mobApi.istable()) {
                            LuaValue dispatch = mobApi.get("dispatchEvent");
                            if (dispatch.isfunction()) {
                                dispatch.call(t.get("name"), t.get("args"));
                            }
                        }
                    }

                    return t;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new org.luaj.vm2.LuaError("VM Stopped");
                }
            }
        });

        globals.set("sys_isRunning", new org.luaj.vm2.lib.ZeroArgFunction() {
            @Override
            public LuaValue call() {
                return LuaValue.valueOf(isValidRun(currentExecId));
            }
        });
    }

    @Override
    public void startCode(String rawCode, String processName) {
        stopProgram();

        isRunning = true;
        mainThreadTasks.clear();
        pendingEvents.clear();

        if (this.mob != null) {
            this.mob.resetForProgram();
            this.mob.getPersistentData().remove("LastError");
        }

        final int currentExecId = this.executionId.get();

        taskFuture = ENTITY_VM_EXECUTOR.submit(() -> {
            Thread thisThread = Thread.currentThread();
            this.currentExecutingThread = thisThread;
            thisThread.setName("Lunex-Entity-VM-" + mob.getUUID().toString().substring(0, 8) + "-" + processName);

            try {
                initSandboxAndAPIs();

                try (java.io.InputStream is = Lunex.class.getResourceAsStream("/assets/lunex/lua/scheduler.lua")) {
                    if (is != null) {
                        String schedulerScript = new String(is.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        globals.load(schedulerScript, "scheduler.lua").call();
                    }
                } catch (Exception e) {
                    Lunex.LOGGER.error("[EntityVM] scheduler.lua の読み込みに失敗: ", e);
                }

                if (memoryBuffer != null) {
                    loadMemoryFromTag(memoryBuffer);
                }

                String loadName = (processName != null && !processName.isEmpty()) ? processName : "entity_program.lua";
                LuaValue chunk = globals.load(rawCode, loadName);

                LuaValue runScheduler = globals.get("sys_runScheduler");
                if (!runScheduler.isnil()) {
                    runScheduler.call(chunk);
                }

            } catch (Exception e) {
                boolean isInterrupted = !isValidRun(currentExecId);
                Throwable cause = e;
                while (cause != null) {
                    if (cause instanceof InterruptedException || (cause.getMessage() != null && cause.getMessage().contains("VM Stopped"))) {
                        isInterrupted = true;
                        break;
                    }
                    cause = cause.getCause();
                }

                if (!isInterrupted) {
                    String cleanError = formatLuaError(e);
                    Lunex.LOGGER.error("[EntityVM] Lua実行エラー: \n" + cleanError);
                    reportError(cleanError);

                    String vmId = "biomob_" + mob.getId();
                    com.nishiyu.lunex.network.web.LocalWebSocketServer.sendVmError(vmId, cleanError);
                }
            } finally {
                if (this.executionId.get() == currentExecId) {
                    saveMemoryToNBT();
                    isRunning = false;
                    cleanupAPIs();
                }
                // 停止後に新しい実行が始まっていても、自分のスレッド参照だけは必ず外す
                if (this.currentExecutingThread == thisThread) this.currentExecutingThread = null;
            }
        });
    }

    @Override
    public void stopProgram() {
        shutdown();
        if (this.mob != null) {
            this.mob.resetForProgram();
        }
    }

    /**
     * VM スレッド・タイマーを止め、待機中のメインスレッド呼び出しを解放する。ワールド（モブ）には触れないため、
     * ホストの除去・アンロード中にも呼べる（決定 LI）。
     */
    public void shutdown() {
        this.executionId.incrementAndGet();
        isRunning = false;

        cleanupAPIs();

        Future<?> f = taskFuture;
        if (f != null && !f.isDone()) f.cancel(true);

        // ローカル変数に一時退避してスレッド競合による NPE を回避
        Thread execThread = this.currentExecutingThread;
        if (execThread != null && execThread.isAlive()) {
            execThread.interrupt();
        }

        mainThreadTasks.clear();
        pendingEvents.clear();
    }

    /** VM スレッドが動いている（停止処理中を含む）。 */
    public boolean hasActiveThread() {
        Future<?> f = taskFuture;
        return isRunning || (f != null && !f.isDone()) || this.currentExecutingThread != null;
    }

    /** 実行中の {@code system} API（テスト・診断用）。未起動なら null。 */
    @org.jetbrains.annotations.Nullable
    public EntitySystemAPI systemApi() {
        return (EntitySystemAPI) apiCache.get(EntitySystemAPI.class);
    }

    protected void cleanupAPIs() {
        for (Object apiObj : apiCache.values()) {
            if (apiObj instanceof AutoCloseable closeableApi) {
                try {
                    closeableApi.close();
                } catch (Exception ignored) {
                }
            }
        }
        apiCache.clear();
    }

    public void triggerEvent(String eventName, Object... args) {
        if (isRunning) pendingEvents.add(new LuaEvent(eventName, args));
    }

    public void forceTriggerEvent(String eventName, Object... args) {
        pendingEvents.add(new LuaEvent(eventName, args));
    }

    public void tick() {
        if (this.mob != null) this.debugLog = this.mob.getPersistentData().getBoolean("DebugLog");

        int processed = 0;
        Runnable task;
        while (processed < 10 && (task = mainThreadTasks.poll()) != null) {
            try {
                task.run();
            } catch (Exception e) {
                Lunex.LOGGER.error("[EntityVM] メインスレッド処理の失敗", e);
            }
            processed++;
        }

        int shown = 0;
        Runnable notice;
        while (shown < NOTICES_PER_TICK && (notice = notices.poll()) != null) {
            noticeCount.decrementAndGet();
            try {
                notice.run();
            } catch (Exception e) {
                Lunex.LOGGER.error("[EntityVM] 通知の反映に失敗", e);
            }
            shown++;
        }
    }

    /** Lua スレッドからメインスレッドへ通知を積む（モブの tick で反映）。溢れた分は捨てる。 */
    private void postNotice(Runnable r) {
        if (noticeCount.incrementAndGet() > MAX_PENDING_NOTICES) {
            noticeCount.decrementAndGet();
            return;
        }
        notices.add(r);
    }

    /** エラーを LastError・トースト・（DebugLog 時）近くのプレイヤーへのチャットへ反映する。どのスレッドからでも呼べる。 */
    private void reportError(String cleanError) {
        Player toastTarget = currentPlayer;
        postNotice(() -> {
            if (mob == null) return;
            mob.getPersistentData().putString("LastError", cleanError);
            if (toastTarget instanceof net.minecraft.server.level.ServerPlayer serverPlayer && !serverPlayer.hasDisconnected()) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(serverPlayer,
                        new com.nishiyu.lunex.network.packet.s2c.S2CPackets.ErrorToastS2CPacket(cleanError));
            }
            if (mob.getPersistentData().getBoolean("DebugLog")) {
                List<Component> lines = new java.util.ArrayList<>();
                lines.add(Component.literal("§c=== Lua Error ==="));
                for (String line : cleanError.split("\n")) lines.add(Component.literal("§c" + line));
                lines.add(Component.literal("§c================="));
                broadcastNearby(lines);
            }
        });
    }

    /** メインスレッド専用: モブの 10 ブロック以内のプレイヤーへ送る。 */
    private void broadcastNearby(List<Component> lines) {
        if (mob == null || mob.isRemoved()) return;
        for (Player player : mob.level().players()) {
            if (player.distanceToSqr(mob) < 100) {
                for (Component c : lines) player.sendSystemMessage(c);
            }
        }
    }

    /**
     * メインスレッドで処理を実行し、結果を待つ（Lua スレッドから呼ぶ）。
     * 待機は短い周期で区切り、VM の停止・再起動・モブの除去・割り込みで {@code VM Stopped} として中断する
     * （ホストが tick しなくなっても永久に待たない。決定 LI）。
     */
    public <T> T executeInMainThreadSync(Callable<T> task) {
        if (!isRunning) throw new org.luaj.vm2.LuaError("VM Stopped");

        if (mob.level().getServer() != null && mob.level().getServer().isSameThread()) {
            try {
                return task.call();
            } catch (Exception e) {
                throw new RuntimeException("EntityVM: Main thread task failed", e);
            }
        }

        final int execId = this.executionId.get();
        CompletableFuture<T> future = new CompletableFuture<>();
        mainThreadTasks.add(() -> {
            if (future.isDone()) return;
            try {
                future.complete(task.call());
            } catch (Exception e) {
                future.completeExceptionally(e);
            }
        });

        while (true) {
            try {
                return future.get(MAIN_THREAD_POLL_MS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                if (!isValidRun(execId) || mob.isRemoved()) {
                    future.cancel(false);
                    throw new org.luaj.vm2.LuaError("VM Stopped");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                future.cancel(false);
                throw new org.luaj.vm2.LuaError("VM Stopped");
            } catch (ExecutionException e) {
                throw new RuntimeException("EntityVM: Main thread task failed", e.getCause());
            }
        }
    }

    /** {@link #executeInMainThreadSync} が停止・除去を確かめる周期（ミリ秒）。 */
    private static final long MAIN_THREAD_POLL_MS = 50;

    public <T> T executeInMainThreadSync(Callable<T> task, int baseDelayMs, boolean isRender) {
        return executeInMainThreadSync(task);
    }

    public void loadMemoryFromTag(CompoundTag memTag) {
        for (String key : memTag.getAllKeys()) {
            LuaValue loadedVal = loadFromNBT(memTag.get(key));
            if (loadedVal != LuaValue.NIL) globals.set(key, loadedVal);
        }
    }

    public CompoundTag extractMemoryToTag() {
        CompoundTag memTag = new CompoundTag();
        if (globals != null) {
            for (LuaValue key : globals.keys()) {
                if (key.isstring()) {
                    String k = key.checkjstring();
                    if (SYSTEM_GLOBALS.contains(k)) continue;
                    Tag tag = saveToNBT(globals.get(key), 0);
                    if (tag != null) memTag.put(k, tag);
                }
            }
        }
        return memTag;
    }

    public void saveMemoryToNBT() {
        this.memoryBuffer = extractMemoryToTag();
    }

    protected record LuaEvent(String name, Object[] args) {
    }
}