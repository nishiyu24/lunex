package com.nishiyu.lunex.api;

import com.nishiyu.lunex.api.bio.CustomGoalAPI;
import com.nishiyu.lunex.api.bio.EntitySystemAPI;
import com.nishiyu.lunex.api.bio.MobEntityAPI;
import com.nishiyu.lunex.api.client.ClientFetchAPI;
import com.nishiyu.lunex.api.machine.*;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection;
import com.nishiyu.lunex.lua.LuaModuleSpec;
import com.nishiyu.lunex.lua.LuaModuleSpec.FunctionDoc;
import com.nishiyu.lunex.lua.LuaSchema.LuaDoc;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.network.mcnet.DeviceAPIRegistry;
import net.neoforged.neoforge.registries.DeferredHolder;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import static com.nishiyu.lunex.common.registry.ModRegistries.LUA_MODULES;
import static com.nishiyu.lunex.lua.VmKind.*;

/**
 * Lunex 本体の Lua モジュール宣言（レジストリ {@code lunex:lua_module}。COMPILATION_SPEC §10.5 PX）。
 * <p>
 * 1 モジュール = 1 宣言。VM への注入・予約グローバル名・エディタ補完はここから派生する。
 * 新しい API を足すときは、API クラス（{@code @LuaFunction}）を書き、ここへ宣言を 1 つ足す。
 */
public final class LuaModules {

    private LuaModules() {
    }

    /** {@code ModRegistries#register} から呼ばれ、このクラスの宣言を DeferredRegister へ載せる。 */
    public static void bootstrap() {
    }

    private static DeferredHolder<LuaModuleSpec, LuaModuleSpec> register(String id, Supplier<LuaModuleSpec> spec) {
        return LUA_MODULES.register(id, spec);
    }

    private static Map<String, String> directions() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : GridDirection.LUA_CONSTANTS) out.put(key, key.toLowerCase(Locale.ROOT));
        return out;
    }

    private static Map<String, String> deviceTypes() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String type : DeviceAPIRegistry.getRegisteredTypes()) out.put(type.toUpperCase(Locale.ROOT), type);
        return out;
    }

    private static final LuaDoc DIRECTION_DOC = LuaDoc.of("方向を指定する定数", "Constant for specifying direction");

    // ==========================================
    // 共通（Lua 標準・スケジューラ）
    // ==========================================

    /** Lua 標準ライブラリ（{@code JsePlatform} が入れる名前の予約と、よく使う関数の補完）。 */
    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> STDLIB = register("stdlib", () -> LuaModuleSpec.builder(MACHINE, ENTITY, CLIENT)
            .describe("Lua 標準ライブラリ", "Lua standard library")
            .reserve("_G", "_VERSION", "assert", "error", "getmetatable", "next", "pcall", "print", "rawequal", "rawget", "rawlen", "rawset",
                    "select", "setmetatable", "tonumber", "tostring", "type", "xpcall", "coroutine", "math", "string", "table", "bit32",
                    "ipairs", "pairs", "unpack", "io", "os", "load", "loadstring", "loadfile", "dofile", "collectgarbage", "debug", "luajava")
            .doc(FunctionDoc.of("global", "print", new String[]{"any:message"}, new String[]{},
                    "コンソールにメッセージを出力します。", "Outputs a message to the console.", false))
            .doc(FunctionDoc.of("global", "tostring", new String[]{"any:value"}, new String[]{"str:result"},
                    "値を文字列に変換します。", "Converts a value to a string.", false))
            .doc(FunctionDoc.of("global", "tonumber", new String[]{"any:value"}, new String[]{"num:result"},
                    "値を数値に変換します。", "Converts a value to a number.", false))
            .doc(FunctionDoc.of("global", "type", new String[]{"any:value"}, new String[]{"str:type"},
                    "値の型を文字列で返します。", "Returns the type of a value as a string.", false))
            .doc(FunctionDoc.of("table", "insert", new String[]{"table:tbl", "any:value"}, new String[]{},
                    "テーブルの末尾に値を追加します。", "Appends a value to the end of a table.", false))
            .doc(FunctionDoc.of("table", "remove", new String[]{"table:tbl", "num:index"}, new String[]{"any:removedValue"},
                    "テーブルから値を削除して返します。", "Removes and returns a value from a table.", false))
            .build());

    /**
     * 中核スケジューラ（{@code scheduler.lua}）。イベント配送・コルーチン・{@code system} の Lua 側の関数・{@code parallel}・{@code require}。
     * {@code system} の Java 側（{@link #SYSTEM} / {@link #ENTITY_SYSTEM}）の後に実行される。
     */
    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> SCHEDULER = register("scheduler", () -> LuaModuleSpec.builder(MACHINE, ENTITY)
            .describe("イベント配送とコルーチンのスケジューラ", "Event dispatcher and coroutine scheduler")
            .prelude("/assets/lunex/lua/scheduler.lua", 0,
                    "addEventListener", "removeEventListener", "parallel", "package", "require", "sys_runScheduler")
            // VM が直接置く内部関数（スケジューラが使う）
            .reserve("sys_pollEvent", "sys_isRunning")
            .doc(FunctionDoc.of("global", "require", new String[]{"str:module_path"}, new String[]{"any:module"},
                    "指定したモジュール(Luaファイル)を読み込みます。", "Loads the specified module (Lua file).", false))
            .doc(FunctionDoc.of("system", "addEventListener", new String[]{"str:eventName", "str:callbackName"}, new String[]{},
                    "イベントリスナー(関数名)を登録します。", "Registers an event listener (function name).", true, "Out", "OnEvent"))
            .doc(FunctionDoc.of("system", "removeEventListener", new String[]{"str:eventName", "str:callbackName"}, new String[]{},
                    "登録済みのイベントリスナーを解除します。", "Removes a registered event listener.", true))
            .doc(FunctionDoc.of("system", "awaitEvent", new String[]{"str:targetEvent", "num:timeout"}, new String[]{"any:eventData"},
                    "指定したイベントが発生するまで待機します。", "Waits for the specified event to occur.", true))
            .doc(FunctionDoc.of("system", "waitForChange", new String[]{"val:getter", "num:timeout"}, new String[]{"any:newValue"},
                    "getter関数が返す値が変化するまで待機します。", "Waits until the getter function's return value changes.", true))
            .doc(FunctionDoc.of("system", "waitUntil", new String[]{"val:condition", "num:timeout"}, new String[]{"bool:success"},
                    "condition関数が true を返すまで待機します。", "Waits until the condition function returns true.", true))
            .doc(FunctionDoc.of("system", "sleep", new String[]{"num:millis"}, new String[]{},
                    "指定した時間（ミリ秒）だけ一時停止します。", "Pauses execution for the specified milliseconds.", true))
            .doc(FunctionDoc.of("system", "setInterval", new String[]{"str:callbackName", "num:interval"}, new String[]{"table:timerObj"},
                    "指定間隔ごとにコールバック関数を実行します。", "Executes a callback function at specified intervals.", true, "Out", "OnInterval"))
            .doc(FunctionDoc.of("system", "clearInterval", new String[]{"table:timerObj"}, new String[]{},
                    "setIntervalの定期実行を解除します。", "Clears a periodic execution set by setInterval.", true))
            .doc(FunctionDoc.of("system", "setTimeout", new String[]{"str:callbackName", "num:delay"}, new String[]{"table:timerObj"},
                    "指定時間後にコールバック関数を一度だけ実行します。", "Executes a callback function once after a delay.", true, "Out", "OnTimeout"))
            .doc(FunctionDoc.of("system", "clearTimeout", new String[]{"table:timerObj"}, new String[]{},
                    "setTimeoutの遅延実行を解除します。", "Clears a delayed execution set by setTimeout.", true))
            .doc(FunctionDoc.of("system", "createState", new String[]{"table:initial_table"}, new String[]{"table:state"},
                    "変更を検知可能な状態テーブルを作成します。", "Creates a state table that can detect changes.", false))
            .doc(FunctionDoc.of("parallel", "waitForAll", new String[]{"val:..."}, new String[]{},
                    "複数の関数を並行実行し、すべて完了するまで待機します。", "Executes multiple functions in parallel and waits for all to finish.", true))
            .doc(FunctionDoc.of("parallel", "waitForAny", new String[]{"val:..."}, new String[]{"num:finishedIndex"},
                    "複数の関数を並行実行し、どれか1つが完了するまで待機します。", "Executes multiple functions in parallel and waits for one to finish.", true))
            .build());

    // ==========================================
    // マシン VM
    // ==========================================

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> SYSTEM = register("system", () -> LuaModuleSpec.builder(MACHINE)
            .api("system", SystemAPI.class, LuaModuleSpec.machine(SystemAPI.class, SystemAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> DIRECTION = register("direction", () -> LuaModuleSpec.builder(MACHINE, ENTITY)
            .constants("Direction", LuaModules::directions, DIRECTION_DOC).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> DEVICE = register("device_types", () -> LuaModuleSpec.builder(MACHINE)
            .constants("DEVICE", LuaModules::deviceTypes, LuaDoc.of("デバイスの種類を指定する定数", "Constant for specifying device type")).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> MACHINE_API = register("machine", () -> LuaModuleSpec.builder(MACHINE)
            .api("machine", MachineAPI.class, LuaModuleSpec.machine(MachineAPI.class, MachineAPI::new)).build());

    /** プリンターは隣接・ネットワーク上の印刷機ブロックを対象に取るため、マシン機能を要求しない（旧宣言の FEATURE_PRINTER は提供元がなく常に無効だった）。 */
    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> PRINTER = register("printer", () -> LuaModuleSpec.builder(MACHINE)
            .api("printer", PrinterAPI.class, LuaModuleSpec.machine(PrinterAPI.class, PrinterAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> DATABASE = register("database", () -> LuaModuleSpec.builder(MACHINE)
            .api("database", DatabaseAPI.class, LuaModuleSpec.machine(DatabaseAPI.class, DatabaseAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> HTTP = register("http", () -> LuaModuleSpec.builder(MACHINE)
            .api("http", HttpAPI.class, LuaModuleSpec.machine(HttpAPI.class, HttpAPI::new))
            .prelude("/assets/lunex/lua/modules/http.lua", 100)
            .doc(FunctionDoc.of("http", "request", new String[]{"str:url", "str:method", "str:body", "table:headers"}, new String[]{"table:response"},
                    "HTTPリクエストを送信し、結果を待機します。", "Sends an HTTP request and waits for the result.", true, "Out", "OnResponse"))
            .doc(FunctionDoc.of("http", "websocket", new String[]{"str:url", "table:headers"}, new String[]{"table:wsObj", "str:error"},
                    "WebSocketに接続し、操作オブジェクトを返します。", "Connects to a WebSocket and returns a control object.", true, "Out", "OnMessage", "OnClose"))
            .build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> FS = register("fs", () -> LuaModuleSpec.builder(MACHINE)
            .api("fs", FileAPI.class, LuaModuleSpec.machine(FileAPI.class, FileAPI::new))
            .prelude("/assets/lunex/lua/modules/fs.lua", 100)
            .doc(FunctionDoc.of("fs", "readAsync", new String[]{"str:path"}, new String[]{"str:data", "str:error"},
                    "ファイルを非同期で読み込みます。", "Reads a file asynchronously.", true, "Out", "OnRead"))
            .build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> DEVICE_API = register("device", () -> LuaModuleSpec.builder(MACHINE)
            .api("device", DeviceAPI.class, LuaModuleSpec.machine(DeviceAPI.class, DeviceAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> REDSTONE = register("rs", () -> LuaModuleSpec.builder(MACHINE)
            .requires(MainframeConstants.FEATURE_PROBE)
            .api("rs", RedPowerAPI.class, LuaModuleSpec.machine(RedPowerAPI.class, RedPowerAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> PROBE = register("probe", () -> LuaModuleSpec.builder(MACHINE)
            .requires(MainframeConstants.FEATURE_PROBE)
            .api("probe", ProbeAPI.class, LuaModuleSpec.machine(ProbeAPI.class, ProbeAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> SPEAKER = register("speaker", () -> LuaModuleSpec.builder(MACHINE)
            .requires(MainframeConstants.FEATURE_SPEAKER)
            .api("speaker", SpeakerAPI.class, LuaModuleSpec.machine(SpeakerAPI.class, SpeakerAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> COMMANDS = register("commands", () -> LuaModuleSpec.builder(MACHINE)
            .api("commands", CommandAPI.class, LuaModuleSpec.machine(CommandAPI.class, CommandAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> SCREEN = register("screen", () -> LuaModuleSpec.builder(MACHINE)
            .requires(MainframeConstants.FEATURE_SCREEN)
            .api("screen", ScreenAPI.class, LuaModuleSpec.machine(ScreenAPI.class, ScreenAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> NET = register("net", () -> LuaModuleSpec.builder(MACHINE)
            .api("net", NetAPI.class, LuaModuleSpec.machine(NetAPI.class, NetAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> STORAGE = register("storage", () -> LuaModuleSpec.builder(MACHINE)
            .requires(MainframeConstants.FEATURE_ROUTER)
            .api("storage", StorageAPI.class, LuaModuleSpec.machine(StorageAPI.class, StorageAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> INVENTORY = register("inventory", () -> LuaModuleSpec.builder(MACHINE)
            .api("inventory", InventoryAPI.class, LuaModuleSpec.machine(InventoryAPI.class, InventoryAPI::new)).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> ROUTER = register("router", () -> LuaModuleSpec.builder(MACHINE)
            .requires(MainframeConstants.FEATURE_ROUTER)
            .api("router", RouterAPI.class, LuaModuleSpec.machine(RouterAPI.class, RouterAPI::new)).build());

    // ==========================================
    // Entity VM（Lua 制御 BioMob）
    // ==========================================

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> ENTITY_SYSTEM = register("entity_system", () -> LuaModuleSpec.builder(ENTITY)
            .api("system", EntitySystemAPI.class, LuaModuleSpec.entity(EntitySystemAPI.class, vm -> new EntitySystemAPI(vm, vm.mob()))).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> MOB = register("mob", () -> LuaModuleSpec.builder(ENTITY)
            .api("mob", MobEntityAPI.class, LuaModuleSpec.entity(MobEntityAPI.class, vm -> new MobEntityAPI(vm.mob(), vm))).build());

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> GOAL = register("goal", () -> LuaModuleSpec.builder(ENTITY)
            .api("goal", CustomGoalAPI.class, ctx -> new CustomGoalAPI()).build());

    /** Goal 部品の Lua DSL（{@code GoalCondition.System.IsDaytime()} など）。部品の一覧は Goal 部品台帳から作る。 */
    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> GOAL_DSL = register("goal_dsl", () -> LuaModuleSpec.builder(ENTITY)
            .custom(GoalComponentSpec.Kind.CONDITION.luaGlobal(), ctx -> CustomGoalAPI.buildComponentFactories(GoalComponentSpec.Kind.CONDITION))
            .custom(GoalComponentSpec.Kind.ACTION.luaGlobal(), ctx -> CustomGoalAPI.buildComponentFactories(GoalComponentSpec.Kind.ACTION))
            .build());

    // ==========================================
    // クライアント画面スクリプト
    // ==========================================

    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> CLIENT_FETCH = register("client_fetch", () -> LuaModuleSpec.builder(CLIENT)
            .api("", ClientFetchAPI.class, LuaModuleSpec.client(ClientFetchAPI::new)).build());

}
