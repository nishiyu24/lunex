package com.nishiyu.lunex.script;

import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec;
import net.neoforged.neoforge.registries.DeferredHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static com.nishiyu.lunex.common.registry.ModRegistries.SCRIPT_MODULES;
import static com.nishiyu.lunex.script.lang.decl.HostKind.AI;
import static com.nishiyu.lunex.script.lang.decl.HostKind.MACHINE;
import static com.nishiyu.lunex.script.lang.decl.HostKind.MOB;
import static com.nishiyu.lunex.script.lang.decl.HostKind.SCREEN;
import static com.nishiyu.lunex.script.lang.decl.Permission.COMMAND;
import static com.nishiyu.lunex.script.lang.decl.Permission.FILE;
import static com.nishiyu.lunex.script.lang.decl.Permission.NETWORK;

/**
 * Lunex 本体の Lunex Script の API（レジストリ {@code lunex:script_module}。SCRIPT_LANGUAGE.md §7）。
 * 型・関数・イベントの形と、現行の Lua の項目をどこへ移すか（同等・変更・廃止）をここに書く。
 * BT の組み立て・修飾・葉は {@link ScriptLedger} がノード台帳から導くので、ここには導けないものだけを書く。
 *
 * <p>説明を省いた関数は、移行元の Lua の説明を使う。名前は Lua と同じ camelCase（決定。§11）。
 * 時間の単位は tick（Lua のミリ秒の関数は {@code wait} に変わる）。関数の実装は PL-6 でホストにつなぐ。
 */
public final class ScriptModules {

    private ScriptModules() {
    }

    /** {@code ModRegistries#register} から呼ばれ、このクラスの宣言を DeferredRegister へ載せる。 */
    public static void bootstrap() {
    }

    private static DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> register(String id, Supplier<ScriptModuleSpec> spec) {
        return SCRIPT_MODULES.register(id, spec);
    }

    /** Lua の項目のキー。{@code vms} は {@code m}（machine）・{@code e}（entity）・{@code c}（client）の組。 */
    static String[] lua(String vms, String... items) {
        List<String> out = new ArrayList<>();
        for (char v : vms.toCharArray()) {
            String vm = switch (v) {
                case 'm' -> "machine";
                case 'e' -> "entity";
                case 'c' -> "client";
                default -> throw new IllegalArgumentException("vm " + v);
            };
            for (String item : items) out.add(vm + "/" + item);
        }
        return out.toArray(String[]::new);
    }

    private static String m(String item) {
        return "machine/" + item;
    }

    private static String e(String item) {
        return "entity/" + item;
    }

    private static final String SLEEP_ALT = "async の関数の中で await wait(ticks);（1 秒 = 20 tick）";
    private static final String LOOP_ALT = "async の関数の中で while (true) { …; await wait(ticks); } と書く";

    // ==========================================
    // Lua の実行環境（Lua 標準・前処理の関数・スケジューラ）
    // ==========================================

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> LUA_RUNTIME = register("lua_runtime", () ->
            ScriptModuleSpec.builder(MACHINE, MOB, AI, SCREEN)
                    .describe("Lua の実行環境の名前の移行先（宣言は持たない）", "Where the names of the Lua runtime go (declares nothing)")
                    .changedTo("console.log", "言語の標準の出力にした", null,
                            lua("mec", "global:print", "fn:global.print"))
                    .changedTo("console.log", "言語の標準の出力にした", null, lua("me", "fn:system.print"))
                    .changedTo("Math", "言語の標準の Math にした（名前は JS と同じ）", null, lua("mec", "global:math"))
                    .changedTo(null, "文字列は型の項目で扱う", "s.length・s.slice・s.split・s.indexOf など文字列の項目", lua("mec", "global:string"))
                    .changedTo(null, "配列と Map で扱う", "配列（push・pop・join・slice）と Map<K, V>", lua("mec", "global:table"))
                    .changedTo(null, "配列の項目にした", "list.push(value)", lua("mec", "fn:table.insert"))
                    .changedTo(null, "配列の項目にした", "list.pop()（途中を消すときは slice で作り直す）", lua("mec", "fn:table.remove"))
                    .changedTo(null, "文字列への変換は書式で書く", "$\"{value}\" か value.toString()", lua("mec", "global:tostring", "fn:global.tostring"))
                    .changedTo(null, "数への変換は JSON の境界で行う", "JSON.parse(text) を int・double の変数に入れる（違えば位置付きの誤り）",
                            lua("mec", "global:tonumber", "fn:global.tonumber"))
                    .changedTo(null, "表の反復は foreach にした", "foreach (var item in list) { … }", lua("mec", "global:ipairs", "global:pairs"))
                    .changedTo(null, "ビット演算は int の演算子にした", "& | ^ ~ << >>", lua("mec", "global:bit32"))
                    .changedTo(null, "コルーチンは async と await にした", "async の関数と await", lua("mec", "global:coroutine"))
                    .removed("型は宣言と検査で決まる", "json の値は期待する型の変数に入れて確かめる", lua("mec", "global:type", "fn:global.type"))
                    .removed("例外の捕捉は v1 にない（実行時の誤りは位置付きでプログラムを止める）", "失敗を戻り値で返す API（bool・null・HttpResponse.ok）で分岐する",
                            lua("mec", "global:pcall", "global:xpcall", "global:error", "global:assert"))
                    .removed("多値は配列やオブジェクトで返す", "配列の添字", lua("mec", "global:unpack", "global:select", "global:next"))
                    .removed("Lua の実行環境に固有（隔離のため提供しない）", null,
                            lua("mec", "global:_G", "global:_VERSION", "global:collectgarbage", "global:debug", "global:dofile",
                                    "global:getmetatable", "global:setmetatable", "global:io", "global:load", "global:loadfile",
                                    "global:loadstring", "global:luajava", "global:os", "global:rawequal", "global:rawget",
                                    "global:rawlen", "global:rawset"))
                    .removed("Lua の実行環境に固有（隔離のため提供しない）", null, lua("me", "global:package"))
                    .removed("1 ファイルが 1 つのプログラム（ほかのファイルの読み込みは v1 にない）", null,
                            lua("me", "global:require", "fn:global.require"))
                    .removed("スケジューラの内部の名前", null, lua("me", "global:sys_isRunning", "global:sys_pollEvent", "global:sys_runScheduler"))
                    .changedTo("on", "イベントは on(\"名前\", 型付きの関数) で受ける", null,
                            m("global:addEventListener"), m("fn:system.addEventListener"))
                    .changedTo("Mob.on", "イベントは mob.on(\"名前\", 型付きの関数) で受ける", null,
                            e("global:addEventListener"), e("fn:system.addEventListener"))
                    .removed("購読の解除は v1 にない（プログラムを止めると解除される）", "受けた関数の中で状態の変数を見て何もしない",
                            lua("me", "global:removeEventListener", "fn:system.removeEventListener"))
                    .removed("並びの待ち合わせは await で書く", "Task を順に await する（同時に始めてから待つ）",
                            lua("me", "global:parallel", "fn:parallel.waitForAll", "fn:parallel.waitForAny"))
                    .removed("イベントは購読で受ける", "on で受けて状態の変数を変える", lua("me", "fn:system.awaitEvent"))
                    .removed("時間の単位を tick にし、繰り返しはループで書く", LOOP_ALT,
                            lua("me", "fn:system.setInterval", "fn:system.clearInterval", "fn:system.setTimeout", "fn:system.clearTimeout",
                                    "fn:system.startTimer", "fn:system.startTimeout", "fn:system.stopTimer"))
                    .changedTo("wait", "ミリ秒から tick にした", SLEEP_ALT, lua("me", "fn:system.sleep"))
                    .removed("待ち合わせはループで書く", "while (!条件) { await wait(1); }", lua("me", "fn:system.waitForChange", "fn:system.waitUntil"))
                    .removed("状態は変数とオブジェクトをそのまま共有する", "var state = { count: 0 }; のように書く", lua("me", "fn:system.createState"))
                    .removed("実行中にソースを読み込む機能は提供しない（隔離のため）", null, lua("me", "fn:system.compile", "fn:system.loadProgram"))
                    .changedTo("JSON.parse", "言語の標準の JSON にした", null, lua("me", "fn:system.parseJson"))
                    .changedTo("JSON.stringify", "言語の標準の JSON にした", null, lua("me", "fn:system.toJson"))
                    .build());

    // ==========================================
    // 共通の型
    // ==========================================

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> TYPES = register("types", () ->
            ScriptModuleSpec.builder(MACHINE, MOB, AI, SCREEN)
                    .describe("方向と、位置・アイテムの形", "Directions and the shapes of positions and items")
                    .opaque("Direction", "方向（Direction.UP など）。文字列ではない", "A direction (Direction.UP etc.), not a string")
                    .alias("Pos", "{ int x; int y; int z; }", "ブロックの位置", "A block position")
                    .alias("Item", "{ string name; int count; }", "アイテムの ID と個数", "An item ID and count")
                    .namespace("Direction")
                    .property("UP", "Direction").changed("文字列から Direction 型にした（取り違えを型で防ぐ）", lua("me", "const:Direction.UP"))
                    .property("DOWN", "Direction").changed("文字列から Direction 型にした（取り違えを型で防ぐ）", lua("me", "const:Direction.DOWN"))
                    .property("NORTH", "Direction").changed("文字列から Direction 型にした（取り違えを型で防ぐ）", lua("me", "const:Direction.NORTH"))
                    .property("SOUTH", "Direction").changed("文字列から Direction 型にした（取り違えを型で防ぐ）", lua("me", "const:Direction.SOUTH"))
                    .property("EAST", "Direction").changed("文字列から Direction 型にした（取り違えを型で防ぐ）", lua("me", "const:Direction.EAST"))
                    .property("WEST", "Direction").changed("文字列から Direction 型にした（取り違えを型で防ぐ）", lua("me", "const:Direction.WEST"))
                    .property("FRONT", "Direction").changed("文字列から Direction 型にした（取り違えを型で防ぐ）", lua("me", "const:Direction.FRONT"))
                    .property("BACK", "Direction").changed("文字列から Direction 型にした（取り違えを型で防ぐ）", lua("me", "const:Direction.BACK"))
                    .property("LEFT", "Direction").changed("文字列から Direction 型にした（取り違えを型で防ぐ）", lua("me", "const:Direction.LEFT"))
                    .property("RIGHT", "Direction").changed("文字列から Direction 型にした（取り違えを型で防ぐ）", lua("me", "const:Direction.RIGHT"))
                    .build());

    // ==========================================
    // マシン
    // ==========================================

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> SYSTEM = register("system", () ->
            ScriptModuleSpec.builder(MACHINE, MOB)
                    .describe("チャットと時刻", "Chat and time")
                    .namespace("system")
                    .function("chat", "void (string message)").same(lua("me", "fn:system.chat"))
                    .function("getTime", "double ()").same(lua("me", "fn:system.getTime"))
                    .function("isJson", "observe bool (string text)").same(lua("me", "fn:system.isJson"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> MACHINE_EVENTS = register("machine_events", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("マシンのイベント", "Machine events")
                    .event("tick", "").doc("毎 tick 呼ばれる", "Called every tick").changed("on_ で始まる関数名から on(\"tick\") にした", m("event:on_tick"))
                    .event("net_receive", "string senderIp, int port, string data").same(m("event:net_receive"))
                    .removed("WAN（グローバルの IP）はない。Lua の版でも WAN の IP を割り当てる処理と届け先の登録がなく、届いたことがない（PL-6c で外した）", "同じルーターの中の機器へは net.send と on(\"net_receive\")", m("event:net_wan_receive"))
                    .event("network_updated", "").same(m("event:network_updated"))
                    .event("fetch_request", "string playerName, string requestId, string endpoint, string payload")
                    .changed("on_ で始まる関数名から on(\"fetch_request\") にした", m("event:on_fetch_request"))
                    .removed("入口の関数 main を読み込み時に 1 回呼ぶ", "void main() { … }", lua("me", "event:on_init"))
                    .removed("出力は console.log に一本化した（内部のイベント）", "console.log", m("event:print"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> MACHINE_API = register("machine", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("マシンの操作", "Operating machines")
                    .namespace("machine")
                    .function("dig", "bool (string target)").same(m("fn:machine.dig"))
                    .function("place", "bool (string target, int slot)").same(m("fn:machine.place"))
                    .function("getBootProgram", "string ()").same(m("fn:machine.getBootProgram"))
                    .function("setBootProgram", "void (string programName)").same(m("fn:machine.setBootProgram"))
                    .function("getEnergy", "double (string target)").same(m("fn:machine.getEnergy"))
                    .function("getItemCount", "int (string target, int slot)").same(m("fn:machine.getItemCount"))
                    .function("getItemName", "string (string target, int slot)").same(m("fn:machine.getItemName"))
                    .function("getLabel", "string ()").same(m("fn:machine.getLabel"))
                    .function("setLabel", "void (string label)").same(m("fn:machine.setLabel"))
                    .function("reboot", "bool (string target, string? programName = null)").same(m("fn:machine.reboot"))
                    .function("runRemoteProgram", "bool (string target, string programName)").same(m("fn:machine.runRemoteProgram"))
                    .function("shutdown", "bool (string target)").same(m("fn:machine.shutdown"))
                    .removed("任意のソースを遠隔で実行させない（隔離のため）", "machine.runRemoteProgram で登録済みのプログラムを動かす", m("fn:machine.execRemoteCode"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> INVENTORY = register("inventory", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("インベントリの操作", "Operating inventories")
                    .namespace("inventory")
                    .function("getInventorySize", "int (string target)").same(m("fn:inventory.getInventorySize"))
                    .function("getItemCount", "int (string target, int slot)").same(m("fn:inventory.getItemCount"))
                    .function("getItemData", "json (string target, int slot)").same(m("fn:inventory.getItemData"))
                    .function("getItemName", "string (string target, int slot)").same(m("fn:inventory.getItemName"))
                    .function("getMaxStackSize", "int (string target, int slot)").same(m("fn:inventory.getMaxStackSize"))
                    .function("getTags", "string (string target, int slot)").same(m("fn:inventory.getTags"))
                    .function("listItems", "Item[] (string target)").same(m("fn:inventory.listItems"))
                    .function("moveItem", "bool (string target, int fromSlot, int toSlot, int amount)").same(m("fn:inventory.moveItem"))
                    .function("pullItem", "bool (string target, int targetSlot, int amount)").same(m("fn:inventory.pullItem"))
                    .function("pushItem", "bool (string target, int machineSlot, int amount)").same(m("fn:inventory.pushItem"))
                    .function("searchItem", "{ string id; int slot; int count; }[] (string target, string itemName)")
                    .changed("対象は 1 つの文字列だけにした（表で複数を渡す形をやめた）", m("fn:inventory.searchItem"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> DATABASE = register("database", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("データベースの容量とプログラム", "Database capacity and programs")
                    .namespace("database")
                    .function("downloadProgram", "string? (string target, string programName)").same(m("fn:database.downloadProgram"))
                    .function("uploadProgram", "bool (string target, string programName, string code)").same(m("fn:database.uploadProgram"))
                    .function("listPrograms", "string[] (string target)").same(m("fn:database.listPrograms"))
                    .function("getUsage", "string (string target)").same(m("fn:database.getUsage"))
                    .function("getUsedCount", "int (string target)").same(m("fn:database.getUsedCount"))
                    .function("getMaxCount", "int (string target)").same(m("fn:database.getMaxCount"))
                    .function("getResourceUsage", "double (string target, string resourceType)").same(m("fn:database.getResourceUsage"))
                    .function("getResourceCapacity", "double (string target, string resourceType)").same(m("fn:database.getResourceCapacity"))
                    .function("getResources", "Map<string, { double amount; double capacity; }> (string target)").same(m("fn:database.getResources"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> NET = register("net", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("ゲーム内のネットワーク", "The in-game network")
                    .namespace("net")
                    .function("getIp", "string ()").same(m("fn:net.getIp"))
                    .function("getSubnet", "string ()").same(m("fn:net.getSubnet"))
                    .function("getGateway", "string ()").same(m("fn:net.getGateway"))
                    .function("setConfig", "bool (string ip, string subnet, string gateway)").same(m("fn:net.setConfig"))
                    .function("setTag", "bool (string tag)").same(m("fn:net.setTag"))
                    .function("getIPsByTag", "string[] (string tag)").same(m("fn:net.getIPsByTag"))
                    .function("getIPsByType", "string[] (string type)").same(m("fn:net.getIPsByType"))
                    .function("resolve", "string? (string domain)").same(m("fn:net.resolve"))
                    .function("scan", "{ string ip; string type; string tag; }[] ()").same(m("fn:net.scan"))
                    .function("send", "bool (string targetIp, int port, string data)").same(m("fn:net.send"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> PRINTER = register("printer", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("印刷機", "Printers")
                    .namespace("printer")
                    .function("printBook", "bool (string target, string title, string content)").same(m("fn:printer.printBook"))
                    .function("writeDisc", "bool (string target, string scriptName, string code)").same(m("fn:printer.writeDisc"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> PROBE = register("probe", () ->
            ScriptModuleSpec.builder(MACHINE).requires(MainframeConstants.FEATURE_PROBE)
                    .describe("プローブ（隣のブロックとレッドストーン）", "Probes (neighbouring blocks and redstone)")
                    .namespace("probe")
                    .function("getBlockName", "string (string target, Direction face)").changed("面を Direction 型で渡す", m("fn:probe.getBlockName"))
                    .function("getFaceEnabled", "bool (string target, Direction face)").changed("面を Direction 型で渡す", m("fn:probe.getFaceEnabled"))
                    .function("setFaceEnabled", "bool (string target, Direction face, bool enabled)").changed("面を Direction 型で渡す", m("fn:probe.setFaceEnabled"))
                    .function("getRedstone", "int (string target, Direction face)").changed("面を Direction 型で渡す", m("fn:probe.getRedstone"))
                    .function("setRedstone", "bool (string target, Direction face, int power)").changed("面を Direction 型で渡す", m("fn:probe.setRedstone"))
                    .event("redstone", "Direction side, int power")
                    .doc("プローブの面のレッドストーン信号が変わった（新設）", "The redstone signal on a probe face changed (new)")
                    .namespace("rs")
                    .function("getRedstoneInput", "bool (string target)").same(m("fn:rs.getRedstoneInput"))
                    .function("getAnalogRedstoneInput", "int (string target)").same(m("fn:rs.getAnalogRedstoneInput"))
                    .function("setRedstoneOutput", "void (string target, int power)").same(m("fn:rs.setRedstoneOutput"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> ROUTER = register("router", () ->
            ScriptModuleSpec.builder(MACHINE).requires(MainframeConstants.FEATURE_ROUTER)
                    .describe("ルーター（DNS・DHCP・転送・記録）", "Routers (DNS, DHCP, forwarding, logs)")
                    .alias("PacketLog", "{ string srcIp; string destIp; int port; string data; double time; }",
                            "ルーターが中継したパケットの記録", "A packet relayed by a router")
                    .namespace("router")
                    .removed("WAN（グローバルの IP）はない。Lua の版でも WAN の IP を割り当てる処理と届け先の登録がなく、届いたことがない（PL-6c で外した）", "ルーターの中の IP は net.getIp", m("fn:router.getWanIp"))
                    .function("addDNSRecord", "bool (string target, string domain, string ip)").same(m("fn:router.addDNSRecord"))
                    .function("startDNSServer", "bool (string target)").same(m("fn:router.startDNSServer"))
                    .function("startDHCPServer", "bool (string target, string baseIp, int startOctet, int poolSize, string subnet, string gateway)")
                    .same(m("fn:router.startDHCPServer"))
                    .function("stopDHCPServer", "bool (string target)").same(m("fn:router.stopDHCPServer"))
                    .function("addFilterRule", "bool (string target, string ip, bool isBlocked)").same(m("fn:router.addFilterRule"))
                    .function("addReplaceRule", "bool (string target, int port, string targetStr, string replaceStr)").same(m("fn:router.addReplaceRule"))
                    .function("clearReplaceRules", "bool (string target)").same(m("fn:router.clearReplaceRules"))
                    .function("setPortForward", "bool (string target, int port, string destIp)").same(m("fn:router.setPortForward"))
                    .function("removePortForward", "bool (string target, int port)").same(m("fn:router.removePortForward"))
                    .function("getPacketLogs", "PacketLog[] (string target)").same(m("fn:router.getPacketLogs"))
                    .function("clearPacketLogs", "bool (string target)").same(m("fn:router.clearPacketLogs"))
                    .removed("操作用の表を返す形をやめた（PL-6 で型付きの API として作り直す）", "inventory の関数に target を渡す",
                            m("global:storage"), m("fn:storage.build"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> SCREEN_API = register("screen", () ->
            ScriptModuleSpec.builder(MACHINE).requires(MainframeConstants.FEATURE_SCREEN)
                    .describe("スクリーンへの描画", "Drawing on screens")
                    .namespace("screen")
                    .function("getWidth", "int (string target)").same(m("fn:screen.getWidth"))
                    .function("getHeight", "int (string target)").same(m("fn:screen.getHeight"))
                    .function("load", "bool (string target, string source, string? css = null, string? script = null)").same(m("fn:screen.load"))
                    .function("reload", "bool (string target)").same(m("fn:screen.reload"))
                    .function("clearScreen", "void (string target)").same(m("fn:screen.clearScreen"))
                    .function("setLODColor", "void (string target, int argbColor)").same(m("fn:screen.setLODColor"))
                    .function("linkSpeakers", "bool (string target, string[] speakers)").same(m("fn:screen.linkSpeakers"))
                    .function("sendFetchResponse", "void (string requestId, string responsePayload)").same(m("fn:screen.sendFetchResponse"))
                    .function("broadcastEvent", "void (string target, string eventName, string payload)").same(m("fn:screen.broadcastEvent"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> SPEAKER = register("speaker", () ->
            ScriptModuleSpec.builder(MACHINE).requires(MainframeConstants.FEATURE_SPEAKER)
                    .describe("スピーカー", "Speakers")
                    .namespace("speaker")
                    .function("playSound", "bool (string target, string soundEventId, double pitch)").same(m("fn:speaker.playSound"))
                    .function("setMaxSoundDistance", "bool (string target, double maxDistance)").same(m("fn:speaker.setMaxSoundDistance"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> COMMANDS = register("commands", () ->
            ScriptModuleSpec.builder(MACHINE).permission(COMMAND)
                    .describe("サーバーのコマンド（権限 command が要る）", "Server commands (needs the command permission)")
                    .namespace("commands")
                    .function("execCommand", "{ bool success; string[] output; } (string command)").same(m("fn:commands.execCommand"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> FS = register("fs", () ->
            ScriptModuleSpec.builder(MACHINE).permission(FILE)
                    .describe("マシンのファイル（権限 file が要る）", "Machine files (needs the file permission)")
                    .namespace("fs")
                    .function("readFile", "string? (string path)")
                    .doc("ファイル全体を文字列で読む（なければ null）。JSON は JSON.parse で読む", "Reads a whole file as a string (null if missing); parse JSON with JSON.parse")
                    .changed("JSON の自動変換をやめ、文字列で返す", m("fn:fs.readFile"))
                    .function("saveFile", "bool (string path, string content)").same(m("fn:fs.saveFile"))
                    .function("list", "string[] (string path)").same(m("fn:fs.list"))
                    .function("exists", "bool (string path)").same(m("fn:fs.exists"))
                    .function("isDir", "bool (string path)").same(m("fn:fs.isDir"))
                    .function("makeDir", "bool (string path)").same(m("fn:fs.makeDir"))
                    .function("delete", "bool (string path)").same(m("fn:fs.delete"))
                    .removed("ハンドルとコールバックの形をやめた", "fs.readFile と fs.saveFile",
                            m("fn:fs.open"), m("fn:fs.readAsync"), m("fn:fs.readFileAsync"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> HTTP = register("http", () ->
            ScriptModuleSpec.builder(MACHINE).permission(NETWORK)
                    .describe("ゲームの外への HTTP（権限 network が要る）", "HTTP outside the game (needs the network permission)")
                    .alias("HttpResponse", "{ bool ok; int status; string body; string error; }",
                            "HTTP の応答。通信の失敗は ok が false で error に理由", "An HTTP response; on failure ok is false and error says why")
                    .namespace("http")
                    .function("get", "Task<HttpResponse> (string url)")
                    .doc("GET を送り、応答を待てる Task を返す", "Sends a GET request and returns a task for the response")
                    .changed("完了を await で待つ（tick を止めない）", m("fn:http.get"))
                    .function("post", "Task<HttpResponse> (string url, string body)")
                    .doc("POST を送り、応答を待てる Task を返す", "Sends a POST request and returns a task for the response")
                    .changed("完了を await で待つ（tick を止めない）", m("fn:http.post"))
                    .function("request", "Task<HttpResponse> (string url, string method = \"GET\", string? body = null, Map<string, string>? headers = null)")
                    .doc("メソッド・本文・ヘッダーを指定して送り、応答を待てる Task を返す",
                            "Sends a request with a method, body and headers and returns a task for the response")
                    .changed("同期と非同期の 2 つを、await で待つ 1 つにまとめた", m("fn:http.request"), m("fn:http.requestSync"))
                    .removed("コールバックの名前で結果を受ける形をやめた", "await http.request(…)", m("fn:http.requestAsync"))
                    .removed("常時接続は v1 にない（PL-6 以降で型付きの購読として設計する）", null,
                            m("fn:http.websocket"), m("fn:http.websocketAsync"), m("event:websocket_message"), m("event:websocket_closed"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> DEVICE = register("device", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("旧デバイス表の移行先（宣言は持たない）", "Where the old device tables go (declares nothing)")
                    .removed("型の決まらない操作用の表を返す形をやめた", "inventory・screen・speaker など各 API の関数に target を渡す",
                            m("global:device"), m("fn:device.get"), m("global:DEVICE"),
                            m("const:DEVICE.AR_GLASSES"), m("const:DEVICE.CAMERA"), m("const:DEVICE.DATABASE"), m("const:DEVICE.DEFAULT"),
                            m("const:DEVICE.PORTABLE_SCREEN"), m("const:DEVICE.PRINTER"), m("const:DEVICE.PROBE"), m("const:DEVICE.SCREEN"),
                            m("const:DEVICE.SELF"), m("const:DEVICE.SPEAKER"))
                    .build());

    // ==========================================
    // BioMob（個別プログラムと AI）
    // ==========================================

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> ENTITIES = register("entities", () ->
            ScriptModuleSpec.builder(MOB, AI)
                    .describe("エンティティとモブ", "Entities and mobs")
                    .opaque("Entity", "ワールドのエンティティ（消えたものは null として扱う）", "An entity in the world (removed ones count as null)")
                    .opaque("Player", "Entity", "プレイヤー", "A player")
                    .opaque("Mob", "Entity", "このプログラムが動かすモブ", "The mob this program runs")
                    .member("Entity", "type", "string").doc("エンティティの種類の ID（minecraft:zombie など）", "The entity type ID (minecraft:zombie etc.)")
                    .member("Entity", "health", "double").doc("体力", "Health")
                    .event("Mob", "hurt", "double amount, string source, Entity? attacker")
                    .doc("攻撃を受けた（attacker は攻撃した相手。いなければ null）", "Was hurt (attacker is who hurt it, or null)")
                    .changed("攻撃した相手も受け取る。mob.on(\"hurt\", …) で受ける", e("event:hurt"))
                    .changed("条件のノードから、受けた相手を変数に入れるイベントにした", e("fn:bt.cond.hurt_by"))
                    .event("Mob", "click", "Player player")
                    .doc("プレイヤーに右クリックされた", "Was right-clicked by a player")
                    .changed("on_ で始まる関数名から mob.on(\"click\") にし、押した人を受け取る", e("event:on_click"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> MOB_PROGRAM = register("mob_program", () ->
            ScriptModuleSpec.builder(MOB)
                    .describe("モブの個別プログラム（グリッド動作・インベントリ・AI の切り替え）",
                            "Individual mob programs (grid moves, inventory, switching the AI)")
                    .member("Mob", "moveTo", "void (int x, int y, int z)").same(e("fn:mob.moveTo"))
                    .member("Mob", "stop", "void ()").same(e("fn:mob.stop"))
                    .member("Mob", "isMechanical", "bool ()").same(e("fn:mob.isMechanical"))
                    .member("Mob", "forward", "Task<bool> ()").changed("動き終わるまで await で待つ", e("fn:mob.forward"))
                    .member("Mob", "back", "Task<bool> ()").changed("動き終わるまで await で待つ", e("fn:mob.back"))
                    .member("Mob", "up", "Task<bool> ()").changed("動き終わるまで await で待つ", e("fn:mob.up"))
                    .member("Mob", "down", "Task<bool> ()").changed("動き終わるまで await で待つ", e("fn:mob.down"))
                    .member("Mob", "turnLeft", "Task<bool> ()").changed("動き終わるまで await で待つ", e("fn:mob.turnLeft"))
                    .member("Mob", "turnRight", "Task<bool> ()").changed("動き終わるまで await で待つ", e("fn:mob.turnRight"))
                    .member("Mob", "dig", "Task<bool> (int toolSlot, int recoverySlot, Direction direction)")
                    .changed("動き終わるまで await で待ち、方向を Direction 型で渡す", e("fn:mob.dig"))
                    .member("Mob", "place", "Task<bool> (int slot, Direction direction)")
                    .changed("動き終わるまで await で待ち、方向を Direction 型で渡す", e("fn:mob.place"))
                    .member("Mob", "getFacing", "Direction ()").changed("文字列から Direction 型にした", e("fn:mob.getFacing"))
                    .member("Mob", "isGridLocked", "bool ()").same(e("fn:mob.isGridLocked"))
                    .member("Mob", "releaseGrid", "void ()").same(e("fn:mob.releaseGrid"))
                    .member("Mob", "getLastGridError", "string ()").same(e("fn:mob.getLastGridError"))
                    .member("Mob", "getEnergy", "int ()").same(e("fn:mob.getEnergy"))
                    .member("Mob", "getMaxEnergy", "int ()").same(e("fn:mob.getMaxEnergy"))
                    .member("Mob", "refuel", "int (int slot, int? count = null)").same(e("fn:mob.refuel"))
                    .member("Mob", "getInventorySize", "int ()").same(e("fn:mob.getInventorySize"))
                    .member("Mob", "getItemCount", "int (int slot)").same(e("fn:mob.getItemCount"))
                    .member("Mob", "getItemDetail", "Item? (int slot)").same(e("fn:mob.getItemDetail"))
                    .member("Mob", "transferTo", "int (int fromSlot, int toSlot, int count)").same(e("fn:mob.transferTo"))
                    .member("Mob", "getRunningPath", "string ()").same(e("fn:mob.getRunningPath"))
                    .member("Mob", "setAi", "void (string id)")
                    .doc("AI（lunex_ai の ID）を載せる。ビヘイビアの木より優先する", "Runs an AI (a lunex_ai ID) above the behavior trees")
                    .changed("Lua の木の値ではなく、AI のプログラムの ID を渡す（PE-5 で確定）", e("fn:mob.setTree"))
                    .member("Mob", "clearAi", "void ()")
                    .doc("setAi で載せた AI を外す", "Removes the AI set with setAi")
                    .changed("setAi に合わせて名前を変えた", e("fn:mob.clearTree"))
                    .member("Mob", "command", "void (string name)")
                    .doc("AI へ命令を送る（AI は mob.on(\"command\", …) で受ける）", "Sends a command to the AI (received with mob.on(\"command\", ...))")
                    .changedTo("Mob.on", "イベントは mob.on(\"名前\", 型付きの関数) で受ける", null,
                            e("fn:mob.on"), e("fn:mob.addEventListener"))
                    .changedTo(null, "記憶へ直接書かず、AI へ命令を送る", "mob.command(name)", e("fn:mob.setBlackboard"))
                    .removed("AI の状態は AI のプログラムの変数に持つ", "AI の中で変数を使う", e("fn:mob.getBlackboard"))
                    .removed("イベントはゲームだけが送る", "mob.command(name)", e("fn:mob.dispatchEvent"))
                    .changedTo(null, "モブは入口の引数で受け取る", "Task main(Mob mob) の mob", e("global:mob"))
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> AI_API = register("ai", () ->
            ScriptModuleSpec.builder(AI)
                    .describe("BioMob の AI（ビヘイビアツリーを組み立てる）", "BioMob AI (building behavior trees)")
                    .opaque("Node", "ビヘイビアツリーのノード", "A behavior tree node")
                    .opaque("Act", "モブの行動 1 つ（bt.run の関数が返す）", "One mob action (returned by a bt.run function)")
                    .namespace("bt")
                    .function("when", "Node (observe Func<bool> condition, Node child)")
                    .doc("毎 tick condition を調べ、偽になったら child を中断して失敗する", "Checks condition every tick and interrupts child when it becomes false")
                    .changed("条件をノードではなく値を読むだけの関数で書く", e("fn:bt.guard"))
                    .function("check", "Node (observe Func<bool> condition)")
                    .doc("condition が真なら成功、偽なら失敗する", "Succeeds when condition is true, fails otherwise")
                    .function("run", "Node (Func<Act> action)")
                    .doc("始めるたびに action を呼び、返した行動を実行する", "Calls action each time it starts and runs the returned action")
                    .function("chance", "Node (double p)")
                    .changed("確率は値の観測ではないので、条件の関数ではなくノードにした", e("fn:bt.cond.chance"))
                    .function("named", "Node (string label, Node child)").same(e("fn:bt.named"))
                    .member("Mob", "sense", "void (string group, { int? radius; string? filter; } options, { Action<Entity>? found; Action<Entity>? lost; } handlers)")
                    .doc("radius 以内の group（ID か @monster など）の最も近い 1 体が変わったら found・lost を呼ぶ",
                            "Calls found and lost when the nearest entity of group (an ID or @monster etc.) within radius changes")
                    .changed("見つけた相手を記憶へ書かず、関数で受けて変数に入れる", e("fn:bt.cond.entity_near"))
                    .member("Mob", "findBlock", "Act (string block, Action<Pos> found, { int? radius; int? interval; }? options = null)")
                    .doc("radius 以内で最も近い block を探し、見つけたら found を呼ぶ", "Finds the nearest block within radius and calls found")
                    .changed("見つけた位置を記憶へ書かず、関数で受ける", e("fn:bt.action.find_block"))
                    .member("Mob", "findWater", "Act (Action<Pos> found, { int? radius; int? interval; }? options = null)")
                    .doc("radius 以内で最も近い水源を探し、見つけたら found を呼ぶ", "Finds the nearest water source within radius and calls found")
                    .changed("見つけた位置を記憶へ書かず、関数で受ける", e("fn:bt.action.find_water"))
                    .event("Mob", "threat", "Entity attacker")
                    .doc("近くのプレイヤーを攻撃した、またはそのプレイヤーが攻撃した相手がいる", "Someone attacked, or was attacked by, the nearest player")
                    .changed("条件のノードから、相手を受け取るイベントにした", e("fn:bt.cond.owner_threat"))
                    .event("Mob", "command", "string name")
                    .doc("命令を受けた（個別プログラムの mob.command やゲームの操作から）", "Received a command (from mob.command or the game)")
                    .removed("記憶は AI のプログラムの変数にした", "変数が null かを比べる", e("fn:bt.cond.has"))
                    .removed("記憶は AI のプログラムの変数にした", "変数に null を入れる", e("fn:bt.action.clear"))
                    .build());

    // ==========================================
    // 画面（クライアント）
    // ==========================================

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> SCREEN_CLIENT = register("screen_client", () ->
            ScriptModuleSpec.builder(SCREEN)
                    .describe("スクリーンのクライアント側", "The client side of screens")
                    .topLevel()
                    .function("fetch", "Task<string> (string endpoint)")
                    .doc("サーバーのマシンへ要求を送り、応答の文字列を待てる Task を返す", "Sends a request to the server machine and returns a task for the response text")
                    .changed("コールバックではなく await で応答を待つ", "client/fn:fetch")
                    .event("action", "string name, string value")
                    .doc("画面の操作（ボタンなど）。name は操作の名前、value はその値を文字にしたもの（新設。Lua は操作の名前の関数を呼んだ）",
                            "A screen action (a button etc.). name is the action, value is its value as text (new; Lua called the function named after the action)")
                    .event("server_event", "string name, string json")
                    .doc("マシンの screen.broadcastEvent で届いたイベント（新設）", "An event sent by the machine with screen.broadcastEvent (new)")
                    .build());
}
