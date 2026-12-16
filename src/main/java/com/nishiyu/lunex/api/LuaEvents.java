package com.nishiyu.lunex.api;

import com.nishiyu.lunex.lua.LuaEventSpec;
import net.neoforged.neoforge.registries.DeferredHolder;

import java.util.function.Supplier;

import static com.nishiyu.lunex.common.registry.ModRegistries.LUA_EVENTS;
import static com.nishiyu.lunex.lua.LuaSchema.LuaType.*;
import static com.nishiyu.lunex.lua.VmKind.ENTITY;
import static com.nishiyu.lunex.lua.VmKind.MACHINE;

/**
 * Lunex 本体の Lua イベント宣言（レジストリ {@code lunex:lua_event}。COMPILATION_SPEC §10.5 PX）。
 * <p>
 * Java からの発火は {@code LuaEvents.HURT.get().fire(vm, amount, source)} のように宣言経由で行う（文字列の直書きは禁止）。
 * ハンドラ（{@code on_hurt} 等のグローバル関数）と、{@code addEventListener} のリスナー名（{@code "hurt"}）は宣言で分けて持つ。
 */
public final class LuaEvents {

    private LuaEvents() {
    }

    /** {@code ModRegistries#register} から呼ばれ、このクラスの宣言を DeferredRegister へ載せる。 */
    public static void bootstrap() {
    }

    private static DeferredHolder<LuaEventSpec, LuaEventSpec> register(String id, Supplier<LuaEventSpec> spec) {
        return LUA_EVENTS.register(id, spec);
    }

    // ---- 共通 ----

    /** プログラムの本体が終わった直後にスケジューラが 1 度呼ぶ。 */
    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> INIT = register("init", () -> LuaEventSpec.builder("on_init", MACHINE, ENTITY)
            .firedByScheduler()
            .describe("プログラムの開始時に 1 度呼ばれます。", "Called once when the program starts.")
            .build());

    // ---- マシン VM ----

    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> MACHINE_TICK = register("machine_tick", () -> LuaEventSpec.builder("on_tick", MACHINE)
            .describe("マシンの tick ごとに呼ばれます。", "Called every machine tick.")
            .build());

    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> NET_RECEIVE = register("net_receive", () -> LuaEventSpec.builder("net_receive", MACHINE)
            .arg("senderIp", STR).arg("port", NUM).arg("data", STR)
            .describe("LAN からメッセージを受信したときに呼ばれます。", "Called when a message is received from the LAN.")
            .build());

    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> NET_WAN_RECEIVE = register("net_wan_receive", () -> LuaEventSpec.builder("net_wan_receive", MACHINE)
            .arg("routerWanIp", STR).arg("port", NUM).arg("data", STR)
            .describe("WAN からメッセージを受信したときに呼ばれます。", "Called when a message is received from the WAN.")
            .build());

    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> NETWORK_UPDATED = register("network_updated", () -> LuaEventSpec.builder("network_updated", MACHINE)
            .describe("ネットワーク構成が変わったときに呼ばれます。", "Called when the network configuration changes.")
            .build());

    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> WEBSOCKET_MESSAGE = register("websocket_message", () -> LuaEventSpec.builder("websocket_message", MACHINE)
            .arg("url", STR).arg("message", STR)
            .describe("WebSocket からメッセージを受信したときに呼ばれます。", "Called when a WebSocket message is received.")
            .build());

    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> WEBSOCKET_CLOSED = register("websocket_closed", () -> LuaEventSpec.builder("websocket_closed", MACHINE)
            .arg("url", STR).arg("reason", STR)
            .describe("WebSocket が閉じたときに呼ばれます。", "Called when a WebSocket is closed.")
            .build());

    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> FETCH_REQUEST = register("fetch_request", () -> LuaEventSpec.builder("on_fetch_request", MACHINE)
            .arg("playerName", STR).arg("requestId", STR).arg("endpoint", STR).arg("payload", STR)
            .describe("画面スクリプトの fetch を受け取ったときに呼ばれます（応答は screen.sendFetchResponse）。",
                    "Called when a screen script sends a fetch (reply with screen.sendFetchResponse).")
            .build());

    /** API からのシステムメッセージ（ハンドラは標準の {@code print}）。補完には出さない。 */
    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> SYSTEM_MESSAGE = register("system_message", () -> LuaEventSpec.builder("print", MACHINE)
            .arg("message", STR)
            .hidden()
            .describe("API からのシステムメッセージを出力します。", "Prints a system message from an API.")
            .build());

    // ---- Entity VM ----

    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> MOB_CLICK = register("mob_click", () -> LuaEventSpec.builder("on_click", ENTITY)
            .describe("プレイヤーがモブを右クリックしたときに呼ばれます。", "Called when a player right-clicks the mob.")
            .build());

    /** リスナー名は旧来の {@code "hurt"}、ハンドラは {@code on_hurt}（PX 以前は on_hurt が呼ばれなかった）。 */
    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> HURT = register("hurt", () -> LuaEventSpec.builder("hurt", ENTITY)
            .handler("on_hurt")
            .arg("amount", NUM).arg("source", STR)
            .describe("モブがダメージを受けたときに呼ばれます。", "Called when the mob takes damage.")
            .build());
}
