package com.nishiyu.lunex.script;

import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec;
import net.neoforged.neoforge.registries.DeferredHolder;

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
 * Lunex 本体の Lunex Script の API（レジストリ {@code lunex:script_module}。DESIGN_PLAN.md B §7）。
 * 型・関数・イベントの形と説明をここに書く。
 * BT の組み立て・修飾・葉は {@link ScriptLedger} がノード台帳から導くので、ここには導けないものだけを書く。
 *
 * <p>どの項目にも日英の説明を書く。名前は C# の命名規則（PC-3）: 型・入れ物・関数・項目・イベント・値の型の項目は PascalCase、
 * 引数は camelCase。時間の単位は tick。関数の実装は各ホスト（PL-6）。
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

    // ==========================================
    // 共通の型
    // ==========================================

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> TYPES = register("types", () ->
            ScriptModuleSpec.builder(MACHINE, MOB, AI, SCREEN)
                    .describe("方向と、位置・アイテムの形", "Directions and the shapes of positions and items")
                    .enumType("Direction", "方向（Direction.Up など）。C# の enum で、値は宣言の順に 0 から",
                            "A direction (Direction.Up etc.). A C# enum; values start at 0 in declaration order")
                    .constant("Up").doc("上（+Y）", "Up (+Y)")
                    .block("上", "up")
                    .constant("Down").doc("下（-Y）", "Down (-Y)")
                    .constant("North").doc("北（-Z）", "North (-Z)")
                    .constant("South").doc("南（+Z）", "South (+Z)")
                    .constant("East").doc("東（+X）", "East (+X)")
                    .constant("West").doc("西（-X）", "West (-X)")
                    .constant("Front").doc("前（向きのあるものから見て）", "Front (relative to the facing)")
                    .constant("Back").doc("後ろ（向きのあるものから見て）", "Back (relative to the facing)")
                    .constant("Left").doc("左（向きのあるものから見て）", "Left (relative to the facing)")
                    .constant("Right").doc("右（向きのあるものから見て）", "Right (relative to the facing)")
                    .alias("Pos", "{ int X; int Y; int Z; }", "ブロックの位置（new Pos(x, y, z) で作る）", "A block position (create one with new Pos(x, y, z))")
                    .alias("Item", "{ string Name; int Count; }", "アイテムの ID と個数", "An item ID and count")
                    .build());

    // ==========================================
    // マシン
    // ==========================================

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> SYSTEM = register("system", () ->
            ScriptModuleSpec.builder(MACHINE, MOB)
                    .describe("チャットと時刻", "Chat and time")
                    .namespace("Server")
                    .function("Chat", "void (string message)").doc("システムメッセージとしてチャットを送信します。", "Sends a chat message as a system broadcast.")
                    .block("チャットに {message} と流す", "say {message} in chat")
                    .function("GetTime", "double ()").doc("現在のシステム時刻（ミリ秒）を取得します。", "Gets the current system time in milliseconds.")
                    .function("IsJson", "observe bool (string text)").doc("文字列が有効なJSONフォーマットかどうかを判定します。", "Determines whether a string is in a valid JSON format.")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> MACHINE_EVENTS = register("machine_events", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("マシンのイベント", "Machine events")
                    .event("Tick", "").doc("毎 tick 呼ばれる", "Called every tick")
                    .event("NetReceive", "string senderIp, int port, string data").doc("LAN からメッセージを受信したときに呼ばれます。", "Called when a message is received from the LAN.")
                    .event("NetworkUpdated", "").doc("ネットワーク構成が変わったときに呼ばれます。", "Called when the network configuration changes.")
                    .event("FetchRequest", "string playerName, string requestId, string endpoint, string payload").doc("画面スクリプトの Fetch を受け取ったときに呼ばれます（応答は Screen.SendFetchResponse）。", "Called when a screen script sends a Fetch (reply with Screen.SendFetchResponse).")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> MACHINE_API = register("machine", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("マシンの操作", "Operating machines")
                    .namespace("Machine")
                    .function("Dig", "bool (string target)").doc("このデバイス（または指定方向）の先のブロックを破壊します。", "Breaks the block in front of this device (or in the given direction).")
                    .function("Place", "bool (string target, int slot)").doc("このデバイス（または指定方向）の先へブロックを設置します。", "Places a block in front of this device (or in the given direction).")
                    .function("GetBootProgram", "string ()").doc("マシンの再起動時に実行されるデフォルトのプログラム名を取得します。", "Returns the name of the default program run when the machine reboots.")
                    .function("SetBootProgram", "void (string programName)").doc("マシンの再起動時に実行されるデフォルトのプログラム名を設定します。", "Sets the name of the default program run when the machine reboots.")
                    .function("GetEnergy", "double (string target)").doc("指定したデバイス(マシン)の現在のエネルギー（電力）残量を取得します。", "Returns the remaining energy (power) of the given device (machine).")
                    .function("GetItemCount", "int (string target, int slot)").doc("インベントリスロットに入っているアイテムの個数を取得します。", "Returns the number of items in an inventory slot.")
                    .function("GetItemName", "string (string target, int slot)").doc("インベントリスロットに入っているアイテムの名前（ID）を取得します。", "Returns the name (ID) of the item in an inventory slot.")
                    .function("GetLabel", "string ()").doc("マシンに設定されているラベル(名前)を取得します。", "Returns the label (name) set on the machine.")
                    .function("SetLabel", "void (string label)").doc("マシンにラベル(名前)を設定します。", "Sets the label (name) of the machine.")
                    .function("Reboot", "bool (string target, string? programName = null)").doc("指定したマシン（省略時は自身）を再起動します。起動するプログラム名を指定可能です。", "Reboots the given machine (itself when omitted). The program to start can be given.")
                    .function("RunRemoteProgram", "bool (string target, string programName)").doc("指定したネットワーク上のマシンで、登録済みのプログラムを遠隔実行(強制起動)させます。", "Remotely runs (force-starts) a registered program on a machine on the network.")
                    .function("Shutdown", "bool (string target)").doc("指定したマシン（省略時は自身）のプログラムを終了し、電源を落とします。", "Stops the program of the given machine (itself when omitted) and powers it off.")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> INVENTORY = register("inventory", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("インベントリの操作", "Operating inventories")
                    .alias("ItemSlot", "{ string Id; int Slot; int Count; }", "インベントリのスロット 1 つの中身", "The contents of one inventory slot")
                    .namespace("Inventory")
                    .function("GetInventorySize", "int (string target)").doc("指定したインベントリの最大スロット数(サイズ)を取得します。", "Gets the maximum number of slots (size) of the specified inventory.")
                    .function("GetItemCount", "int (string target, int slot)").doc("指定したスロットに存在するアイテムの個数を取得します。", "Gets the quantity of items present in the specified slot.")
                    .function("GetItemData", "dynamic (string target, int slot)").doc("指定したスロットのアイテムのNBTデータ情報を取得します。", "Gets the NBT data information of the item in the specified slot.")
                    .function("GetItemName", "string (string target, int slot)").doc("指定したスロットに存在するアイテムのID(名前)を取得します。", "Gets the ID (name) of the item present in the specified slot.")
                    .function("GetMaxStackSize", "int (string target, int slot)").doc("指定したスロットのアイテムの1スタックあたりの最大個数を取得します。", "Gets the maximum stack size of the item in the specified slot.")
                    .function("GetTags", "string (string target, int slot)").doc("指定したスロットのアイテムに付与されているタグ一覧をカンマ区切りの文字列で取得します。", "Gets a comma-separated string of tags attached to the item in the specified slot.")
                    .function("ListItems", "Item[] (string target)").doc("ターゲットのインベントリに存在するすべてのアイテムのリスト(名前と個数)を取得します。", "Gets a list of all items (name and quantity) present in the target's inventory.")
                    .function("MoveItem", "bool (string target, int fromSlot, int toSlot, int amount)").doc("ターゲットのインベントリ内でアイテムを指定したスロット間で移動させます。", "Moves items between specified slots within the target's inventory.")
                    .function("PullItem", "bool (string target, int targetSlot, int amount)").doc("ターゲットのインベントリからマシンへアイテムを搬入(Pull)します。", "Pulls items from the target's inventory into the machine.")
                    .function("PushItem", "bool (string target, int machineSlot, int amount)").doc("マシンのスロットからターゲットのインベントリへアイテムを搬出(Push)します。", "Pushes items from the machine's slot to the target's inventory.")
                    .function("SearchItem", "ItemSlot[] (string target, string itemName)").doc("指定したアイテム名に一致するアイテムをインベントリ内から検索し、合致したスロット情報等のリストを返します。", "Searches the inventory for an item matching the specified name and returns a list of matching slot information.")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> DATABASE = register("database", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("データベースの容量とプログラム", "Database capacity and programs")
                    .alias("ResourceInfo", "{ double Amount; double Capacity; }", "リソースの量と容量", "The amount and capacity of a resource")
                    .namespace("Database")
                    .function("DownloadProgram", "string? (string target, string programName)").doc("データベースからプログラム（文字列コード）をダウンロード(取得)します。", "Downloads a program (source code as a string) from the database.")
                    .function("UploadProgram", "bool (string target, string programName, string code)").doc("プログラム（文字列コード）をデータベースにアップロード(保存)します。", "Uploads (saves) a program (source code as a string) to the database.")
                    .function("ListPrograms", "string[] (string target)").doc("データベースに保存されているプログラム名のリストを取得します。", "Returns the names of the programs stored in the database.")
                    .function("GetUsage", "string (string target)").doc("データベースのストレージ使用量を文字列形式（使用数 / 最大数）で取得します。", "Returns the database storage usage as text (used / max).")
                    .function("GetUsedCount", "int (string target)").doc("データベースの現在の使用容量（アイテム個数）を取得します。", "Returns the current usage of the database (item count).")
                    .function("GetMaxCount", "int (string target)").doc("データベースの最大容量（アイテム個数）を取得します。", "Returns the maximum capacity of the database (item count).")
                    .function("GetResourceUsage", "double (string target, string resourceType)").doc("指定した動的リソース（item, energy, gas, mana等）の現在の使用量を取得します。", "Returns the current usage of the given dynamic resource (item, energy, gas, mana, ...).")
                    .function("GetResourceCapacity", "double (string target, string resourceType)").doc("指定した動的リソース（item, energy, gas, mana等）の最大容量を取得します。", "Returns the maximum capacity of the given dynamic resource (item, energy, gas, mana, ...).")
                    .function("GetResources", "Dictionary<string, ResourceInfo> (string target)").doc("Mainframeに登録されているすべてのリソース情報をテーブルで取得します。", "Returns every resource registered on the mainframe as a table.")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> NET = register("net", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("ゲーム内のネットワーク", "The in-game network")
                    .alias("DeviceInfo", "{ string Ip; string Type; string Tag; }", "ネットワークの機器 1 つ", "One device on the network")
                    .namespace("Net")
                    .function("GetIp", "string ()").doc("現在のIPアドレスを取得します。", "Returns the current IP address.")
                    .function("GetSubnet", "string ()").doc("現在のサブネットマスクを取得します。", "Returns the current subnet mask.")
                    .function("GetGateway", "string ()").doc("現在のデフォルトゲートウェイを取得します。", "Returns the current default gateway.")
                    .function("SetConfig", "bool (string ip, string subnet, string gateway)").doc("ネットワーク設定を行います。", "Configures the network settings.")
                    .function("SetTag", "bool (string tag)").doc("このデバイスにネットワークタグを設定します。（検索用）", "Sets a network tag on this device (for lookups).")
                    .function("GetIPsByTag", "string[] (string tag)").doc("指定したネットワークタグのIP一覧を取得します。", "Returns the IPs that have the given network tag.")
                    .function("GetIPsByType", "string[] (string type)").doc("指定したブロックタイプのIP一覧を取得します。", "Returns the IPs of the given block type.")
                    .function("Resolve", "string? (string domain)").doc("ドメイン名からIPを解決します。", "Resolves a domain name to an IP.")
                    .function("Scan", "DeviceInfo[] ()").doc("ネットワークに接続されている全デバイスのリスト(Ip, Type, Tag)を返します。", "Returns every device connected to the network (Ip, Type, Tag).")
                    .function("Send", "bool (string targetIp, int port, string data)").doc("指定したIPアドレスに向けてデータを送信します。", "Sends data to the given IP address.")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> PRINTER = register("printer", () ->
            ScriptModuleSpec.builder(MACHINE)
                    .describe("印刷機", "Printers")
                    .namespace("Printer")
                    .function("PrintBook", "bool (string target, string title, string content)").doc("本を印刷します。", "Prints a book.")
                    .function("WriteDisc", "bool (string target, string scriptName, string code)").doc("ディスクにプログラムを書き込みます。", "Writes a program to a disc.")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> PROBE = register("probe", () ->
            ScriptModuleSpec.builder(MACHINE).requires(MainframeConstants.FEATURE_PROBE)
                    .describe("プローブ（隣のブロックとレッドストーン）", "Probes (neighbouring blocks and redstone)")
                    .namespace("Probe")
                    .function("GetBlockName", "string (string target, Direction face)").doc("指定した面に隣接するブロックのID(名前)を取得します。", "Returns the ID (name) of the block next to the given face.")
                    .function("GetFaceEnabled", "bool (string target, Direction face)").doc("指定した面の接続状態を取得します。", "Returns whether the given face is connected.")
                    .function("SetFaceEnabled", "bool (string target, Direction face, bool enabled)").doc("指定した面の接続状態を有効/無効に設定します。", "Enables or disables the connection of the given face.")
                    .function("GetRedstone", "int (string target, Direction face)").doc("指定した面に隣接するブロックからのレッドストーン入力信号(0~15)を取得します。", "Returns the redstone input (0-15) from the block next to the given face.")
                    .function("SetRedstone", "bool (string target, Direction face, int power)").doc("指定した面に対してレッドストーン信号(0~15)を出力します。", "Outputs a redstone signal (0-15) on the given face.")
                    .event("RedstoneChanged", "Direction side, int power")
                    .doc("プローブの面のレッドストーン信号が変わった（新設）", "The redstone signal on a probe face changed (new)")
                    .namespace("Redstone")
                    .function("GetRedstoneInput", "bool (string target)").doc("このデバイスがレッドストーン信号を受けているか（ON/OFF）を真偽値で取得します。", "Returns whether this device receives a redstone signal (on/off).")
                    .function("GetAnalogRedstoneInput", "int (string target)").doc("このデバイスが受けているレッドストーン信号の強さ（0〜15）を取得します。", "Returns the strength (0-15) of the redstone signal this device receives.")
                    .function("SetRedstoneOutput", "void (string target, int power)").doc("このデバイスから特定の面に対して、レッドストーン信号（0〜15）を出力します。", "Outputs a redstone signal (0-15) from this device.")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> ROUTER = register("router", () ->
            ScriptModuleSpec.builder(MACHINE).requires(MainframeConstants.FEATURE_ROUTER)
                    .describe("ルーター（DNS・DHCP・転送・記録）", "Routers (DNS, DHCP, forwarding, logs)")
                    .alias("PacketLog", "{ string SrcIp; string DestIp; int Port; string Data; double Time; }",
                            "ルーターが中継したパケットの記録", "A packet relayed by a router")
                    .namespace("Router")
                    .function("AddDNSRecord", "bool (string target, string domain, string ip)").doc("指定したルーターのDNSにAレコードを登録します。", "Adds an A record to the DNS of the given router.")
                    .function("StartDNSServer", "bool (string target)").doc("指定したルーターのDNSサーバーを有効化します。", "Enables the DNS server of the given router.")
                    .function("StartDHCPServer", "bool (string target, string baseIp, int startOctet, int poolSize, string subnet, string gateway)").doc("指定したルーターのDHCPサーバーを起動し、設定を適用します。", "Starts the DHCP server of the given router with the given settings.")
                    .function("StopDHCPServer", "bool (string target)").doc("指定したルーターのDHCPサーバーを停止します。", "Stops the DHCP server of the given router.")
                    .function("AddFilterRule", "bool (string target, string ip, bool isBlocked)").doc("特定の送信元IPからの通信をブロック（または許可）するフィルタを追加します。", "Adds a filter that blocks (or allows) traffic from a source IP.")
                    .function("AddReplaceRule", "bool (string target, int port, string targetStr, string replaceStr)").doc("ルーターを通過する特定のデータ文字列を置換するルールを追加します。", "Adds a rule that replaces a data string passing through the router.")
                    .function("ClearReplaceRules", "bool (string target)").doc("設定されているデータ置換ルールをすべてクリアします。", "Clears every data replacement rule.")
                    .function("SetPortForward", "bool (string target, int port, string destIp)").doc("指定したポートに届いたパケットを、指定したIPへ転送するルールを追加します。", "Adds a rule that forwards packets arriving on the given port to the given IP.")
                    .function("RemovePortForward", "bool (string target, int port)").doc("指定したポートの転送ルールを削除します。", "Removes the forwarding rule of the given port.")
                    .function("GetPacketLogs", "PacketLog[] (string target)").doc("ルーターが中継した直近のパケットのログ（送信元、送信先、ポート、データなど）を取得します。", "Returns the log of recent packets relayed by the router (source, destination, port, data, ...).")
                    .function("ClearPacketLogs", "bool (string target)").doc("ルーターに記録されているパケットログをクリアします。", "Clears the packet logs recorded by the router.")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> SCREEN_API = register("screen", () ->
            ScriptModuleSpec.builder(MACHINE).requires(MainframeConstants.FEATURE_SCREEN)
                    .describe("スクリーンへの描画", "Drawing on screens")
                    .namespace("Screen")
                    .function("GetWidth", "int (string target)").doc("このスクリーンの横幅（ピクセル数）を取得します。", "Returns the width of this screen in pixels.")
                    .function("GetHeight", "int (string target)").doc("このスクリーンの縦幅（ピクセル数）を取得します。", "Returns the height of this screen in pixels.")
                    .function("Load", "bool (string target, string source, string? css = null, string? script = null)").doc("HTML/ファイル/URL、CSS、画面のスクリプト（Lunex Script）を組み合わせてスクリーンに描画します。", "Renders HTML (or a file or URL), CSS and a script on the screen.")
                    .function("Reload", "bool (string target)").doc("直前にロードしたHTML/ファイル/URLを再読み込みして描画を更新します。", "Reloads the last loaded HTML, file or URL and redraws the screen.")
                    .function("ClearScreen", "void (string target)").doc("このスクリーンの表示内容をすべて消去します。", "Clears everything shown on this screen.")
                    .function("SetLODColor", "void (string target, int argbColor)").doc("スクリーンが遠く離れた際に表示されるフォールバックの単色を設定します。", "Sets the plain color shown when the screen is far away.")
                    .function("LinkSpeakers", "bool (string target, string[] speakers)").doc("スクリーンとスピーカーをリンクし、音声の出力先を変更します。", "Links speakers to the screen and changes where its sound plays.")
                    .function("SendFetchResponse", "void (string requestId, string responsePayload)").doc("クライアントからのfetchリクエストに対してレスポンス(JSON文字列など)を返します。", "Answers a fetch request from a client (a JSON string, for example).")
                    .function("BroadcastEvent", "void (string target, string eventName, string payload)").doc("指定したスクリーンの全クライアントへイベントをブロードキャストします。", "Broadcasts an event to every client of the given screen.")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> SPEAKER = register("speaker", () ->
            ScriptModuleSpec.builder(MACHINE).requires(MainframeConstants.FEATURE_SPEAKER)
                    .describe("スピーカー", "Speakers")
                    .namespace("Speaker")
                    .function("PlaySound", "bool (string target, string soundEventId, double pitch)").doc("このスピーカーからMinecraftのサウンドを再生します。", "Plays a Minecraft sound from this speaker.")
                    .function("SetMaxSoundDistance", "bool (string target, double maxDistance)").doc("このスピーカーの音声の減衰距離を設定します（0～30、初期値10）。", "Sets how far this speaker's sound carries (0-30, default 10).")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> COMMANDS = register("commands", () ->
            ScriptModuleSpec.builder(MACHINE).permission(COMMAND)
                    .describe("サーバーのコマンド（権限 command が要る）", "Server commands (needs the command permission)")
                    .alias("CommandResult", "{ bool Success; string[] Output; }", "コマンドの成否と出力", "Whether a command succeeded and its output")
                    .namespace("Commands")
                    .function("ExecCommand", "CommandResult (string command)").doc("OP権限レベル4でサーバーコマンドを実行し、成否と出力メッセージのリストを返します。", "Runs a server command at OP level 4 and returns whether it succeeded and the list of output messages.")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> FS = register("fs", () ->
            ScriptModuleSpec.builder(MACHINE).permission(FILE)
                    .describe("マシンのファイル（権限 file が要る）", "Machine files (needs the file permission)")
                    .namespace("Fs")
                    .function("ReadFile", "string? (string path)")
                    .doc("ファイル全体を文字列で読む（なければ null）。JSON は Json.Parse で読む", "Reads a whole file as a string (null if missing); parse JSON with Json.Parse")
                    .function("SaveFile", "bool (string path, string content)").doc("ファイルにデータを保存します。", "Saves data to a file.")
                    .function("List", "string[] (string path)").doc("指定したディレクトリ内のファイルやフォルダの一覧を取得します。", "Lists the files and folders in the given directory.")
                    .function("Exists", "bool (string path)").doc("指定したパスにファイルやフォルダが存在するか確認します。", "Checks whether a file or folder exists at the given path.")
                    .function("IsDir", "bool (string path)").doc("指定したパスがディレクトリ(フォルダ)かどうかを確認します。", "Checks whether the given path is a directory (folder).")
                    .function("MakeDir", "bool (string path)").doc("新しいディレクトリを作成します。", "Creates a new directory.")
                    .function("Delete", "bool (string path)").doc("指定したファイルまたはディレクトリを削除します。", "Deletes the given file or directory.")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> HTTP = register("http", () ->
            ScriptModuleSpec.builder(MACHINE).permission(NETWORK)
                    .describe("ゲームの外への HTTP（権限 network が要る）", "HTTP outside the game (needs the network permission)")
                    .alias("HttpResponse", "{ bool Ok; int Status; string Body; string Error; }",
                            "HTTP の応答。通信の失敗は Ok が false で Error に理由", "An HTTP response; on failure Ok is false and Error says why")
                    .namespace("Http")
                    .function("Get", "Task<HttpResponse> (string url)")
                    .doc("GET を送り、応答を待てる Task を返す", "Sends a GET request and returns a task for the response")
                    .function("Post", "Task<HttpResponse> (string url, string body)")
                    .doc("POST を送り、応答を待てる Task を返す", "Sends a POST request and returns a task for the response")
                    .function("Request", "Task<HttpResponse> (string url, string method = \"GET\", string? body = null, Dictionary<string, string>? headers = null)")
                    .doc("メソッド・本文・ヘッダーを指定して送り、応答を待てる Task を返す",
                            "Sends a request with a method, body and headers and returns a task for the response")
                    .block("{url} へ {method} で送る", "send {method} to {url}")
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
                    .member("Entity", "Type", "string").doc("エンティティの種類の ID（minecraft:zombie など）", "The entity type ID (minecraft:zombie etc.)")
                    .member("Entity", "Health", "double").doc("体力", "Health")
                    .block("体力", "health")
                    .event("Mob", "Hurt", "double amount, string source, Entity? attacker")
                    .doc("攻撃を受けた（attacker は攻撃した相手。いなければ null）", "Was hurt (attacker is who hurt it, or null)")
                    .block("攻撃を受けたとき", "when hurt")
                    .event("Mob", "Click", "Player player")
                    .doc("プレイヤーに右クリックされた", "Was right-clicked by a player")
                    .block("{player} に右クリックされたとき", "when right-clicked by {player}")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> MOB_PROGRAM = register("mob_program", () ->
            ScriptModuleSpec.builder(MOB)
                    .describe("モブの個別プログラム（グリッド動作・隣のブロックと容器・インベントリ・AI の切り替え）",
                            "Individual mob programs (grid moves, blocks and containers, inventory, switching the AI)")
                    .member("Mob", "MoveTo", "void (int x, int y, int z)").doc("指定した座標へ移動します（記憶の destination に入れ、mechanical の木が向かいます。mob.Stop() まで保持します）。", "Moves to the specified coordinates (stores it as destination in the mob's memory for the mechanical tree; kept until mob.Stop()).")
                    .member("Mob", "Stop", "void ()").doc("移動を停止します。", "Stops movement.")
                    .member("Mob", "IsMechanical", "bool ()").doc("このモブが mechanical（個別プログラムで動く）でグリッド動作 API を使えるか判定します。", "Returns whether this mob is mechanical (runs an individual program) and can use the grid API.")
                    .member("Mob", "Forward", "Task<bool> ()").doc("向いている方向へ1マス前進します（グリッドモードへ入ります）。", "Moves forward by 1 block in the facing direction (enters grid mode).")
                    .block("前へ 1 マス進む", "move forward 1 block")
                    .member("Mob", "Back", "Task<bool> ()").doc("1マス後退します（向きは変わりません）。", "Moves backward by 1 block (keeps facing).")
                    .member("Mob", "Up", "Task<bool> ()").doc("1マス上昇します。", "Moves up by 1 block.")
                    .member("Mob", "Down", "Task<bool> ()").doc("1マス下降します。", "Moves down by 1 block.")
                    .member("Mob", "TurnLeft", "Task<bool> ()").doc("左に90度旋回します。", "Turns 90 degrees to the left.")
                    .member("Mob", "TurnRight", "Task<bool> ()").doc("右に90度旋回します。", "Turns 90 degrees to the right.")
                    .member("Mob", "Dig", "Task<bool> (int toolSlot, int recoverySlot, Direction direction)").doc("指定方向のブロックをツールで採掘し、ドロップを回収スロットへ格納します。水平方向は身長分の縦1列を掘ります。toolSlot に 0 を指定すると素手で掘ります。", "Digs the block(s) in the given direction with the tool and stores drops in the recovery slot. Horizontal digs clear a column as tall as the mob. toolSlot 0 means bare hand.")
                    .member("Mob", "Place", "Task<bool> (int slot, Direction direction)").doc("指定スロットのブロックを指定方向へ設置します。", "Places the block from the given slot in the given direction.")
                    .member("Mob", "GetBlockName", "string (Direction direction, int height = 0)")
                    .doc("隣のブロックの ID を返します（空気は minecraft:air）。height は足元から何段上かで、モブの身長の範囲だけです。上下は height 0 だけです。見えない所は空気として返します。", "Returns the ID of the neighboring block (minecraft:air for air). height counts up from the feet, within the mob's own height; up and down only have height 0. Places the mob cannot see count as air.")
                    .block("{direction} のブロックの ID（高さ {height}）", "block ID at {direction} (height {height})")
                    .member("Mob", "IsBlock", "bool (Direction direction, string block, int height = 0)")
                    .doc("隣のブロックが block かどうかを返します。block は minecraft:stone のような ID か、#c:ores のようなタグです。登録のないブロックの ID は誤りです。", "Returns whether the neighboring block is block, an ID such as minecraft:stone or a tag such as #c:ores. An unknown block ID is an error.")
                    .block("{direction} のブロックが {block}（高さ {height}）", "block at {direction} is {block} (height {height})")
                    .member("Mob", "GetBlockState", "string? (Direction direction, string property, int height = 0)")
                    .doc("隣のブロックの状態（age・facing・lit など）の値を文字で返します。その状態がなければ null です。", "Returns a state value of the neighboring block (age, facing, lit etc.) as text, or null if the block has no such state.")
                    .block("{direction} のブロックの状態 {property}（高さ {height}）", "state {property} of the block at {direction} (height {height})")
                    .member("Mob", "GetContainerSize", "int (Direction direction)")
                    .doc("隣の容器（チェスト・かまどなど）の、モブに触れている面から使えるスロット数を返します。容器がなければ 0、最大 512 です。水平は足元の高さの 1 マスです。", "Returns how many slots of the neighboring container (chest, furnace etc.) are usable from the side touching the mob: 0 if there is no container, at most 512. Horizontally it looks at foot height.")
                    .block("{direction} の容器のスロット数", "slot count of the container at {direction}")
                    .member("Mob", "GetContainerItem", "Item? (Direction direction, int slot)")
                    .doc("隣の容器のスロット（1 から）のアイテム情報（Name と Count）を返します。空か、容器がなければ null です。", "Returns the item (Name and Count) in a slot (from 1) of the neighboring container, or null if it is empty or there is no container.")
                    .block("{direction} の容器のスロット {slot} のアイテム", "item in slot {slot} of the container at {direction}")
                    .member("Mob", "PushItem", "Task<int> (Direction direction, int slot, int count)")
                    .doc("モブのスロットから隣の容器へ、最大 count 個を入れ、実際に動いた数を返します。グリッドの動作 1 回で、エネルギーは使いません。0 なら理由は GetLastGridError()（no_container / container_full / empty_slot 等）です。", "Puts up to count items from the mob's slot into the neighboring container and returns how many moved. It is one grid action and uses no energy. On 0, GetLastGridError() has the reason (no_container / container_full / empty_slot ...).")
                    .block("スロット {slot} から {count} 個を {direction} の容器に入れる", "put {count} from slot {slot} into the container at {direction}")
                    .member("Mob", "PullItem", "Task<int> (Direction direction, int containerSlot, int count)")
                    .doc("隣の容器のスロット（1 から）からモブへ、最大 count 個（1 スタックまで）を取り出し、実際に動いた数を返します。グリッドの動作 1 回で、エネルギーは使いません。0 なら理由は GetLastGridError()（no_container / inventory_full / not_extractable 等）です。", "Takes up to count items (one stack at most) from a slot (from 1) of the neighboring container and returns how many moved. It is one grid action and uses no energy. On 0, GetLastGridError() has the reason (no_container / inventory_full / not_extractable ...).")
                    .block("{direction} の容器のスロット {containerSlot} から {count} 個を取り出す", "take {count} from slot {containerSlot} of the container at {direction}")
                    .member("Mob", "GetFacing", "Direction ()").doc("現在のグリッド向き（Direction.North など）を返します。", "Returns the current grid facing (Direction.North etc.).")
                    .member("Mob", "IsGridLocked", "bool ()").doc("グリッドモード（位置固定・AI停止）中かどうかを返します。", "Returns whether the mob is in grid mode (anchored, AI suspended).")
                    .member("Mob", "ReleaseGrid", "void ()").doc("グリッドモードを解除し、通常のAI・重力へ戻します。", "Leaves grid mode and returns to normal AI and gravity.")
                    .member("Mob", "GetLastGridError", "string ()").doc("直前のグリッド動作が失敗した理由（blocked / no_energy / busy / invalid_slot / nothing_to_dig / no_container / container_full / aborted 等）を返します。成功すると空になります。", "Returns the reason the last grid action failed (blocked / no_energy / busy / invalid_slot / nothing_to_dig / no_container / container_full / aborted ...), or an empty string after a success.")
                    .member("Mob", "GetEnergy", "int ()").doc("現在の稼働エネルギー(FE)を返します。", "Returns the current operating energy (FE).")
                    .member("Mob", "GetMaxEnergy", "int ()").doc("稼働エネルギーの最大容量(FE)を返します。", "Returns the maximum operating energy (FE).")
                    .member("Mob", "Refuel", "int (int slot, int? count = null)").doc("指定スロットの燃料を燃やしてエネルギーへ変換します。count 省略時は可能な限り投入します。得たエネルギー量を返します。", "Burns fuel from the given slot into energy. Omit count to use as much as fits. Returns the energy gained.")
                    .member("Mob", "GetInventorySize", "int ()").doc("インベントリのスロット数を返します。", "Returns the number of inventory slots.")
                    .member("Mob", "GetItemCount", "int (int slot)").doc("指定スロットのアイテム数を返します。", "Returns the item count in the given slot.")
                    .member("Mob", "GetItemDetail", "Item? (int slot)").doc("指定スロットのアイテム情報（Name と Count）を返します。空なら null です。", "Returns the item (Name and Count) in the given slot, or null if empty.")
                    .block("スロット {slot} のアイテム", "item in slot {slot}")
                    .member("Mob", "TransferTo", "int (int fromSlot, int toSlot, int count)").doc("スロット間でアイテムを移動し、移動した個数を返します。count 省略時はスタック全体です。", "Moves items between slots and returns the moved amount. Omit count to move the whole stack.")
                    .member("Mob", "GetRunningPath", "string ()").doc("木の実行中の枝を返します（例: \"root > COMBAT > fighter > engage > attack_melee\"。何もしていなければ空文字列）。", "Returns the running branch of the tree (e.g. \"root > COMBAT > fighter > engage > attack_melee\"; empty when idle).")
                    .member("Mob", "SetAi", "void (string id)")
                    .doc("AI（lunex_ai の ID）を載せる。ビヘイビアの木より優先する", "Runs an AI (a lunex_ai ID) above the behavior trees")
                    .member("Mob", "ClearAi", "void ()")
                    .doc("SetAi で載せた AI を外す", "Removes the AI set with SetAi")
                    .member("Mob", "SendCommand", "void (string name)")
                    .doc("AI へ命令を送る（AI は mob.Command += name => { … }; で受ける）", "Sends a command to the AI (received with mob.Command += name => { ... };)")
                    .build());

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> AI_API = register("ai", () ->
            ScriptModuleSpec.builder(AI)
                    // ノード台帳から導かず、ここ（とモブのイベント）の宣言で書き表す BT のノード
                    .coversNodes("bt.guard", "bt.cond.chance", "bt.cond.entity_near", "bt.cond.has", "bt.cond.hurt_by",
                            "bt.cond.owner_threat", "bt.action.clear", "bt.action.find_block", "bt.action.find_water")
                    .describe("BioMob の AI（ビヘイビアツリーを組み立てる）", "BioMob AI (building behavior trees)")
                    .opaque("Node", "ビヘイビアツリーのノード", "A behavior tree node")
                    .opaque("Act", "モブの行動 1 つ（Bt.Run の関数が返す）", "One mob action (returned by a Bt.Run function)")
                    .namespace("Bt")
                    .function("When", "Node (observe Func<bool> condition, Node child)")
                    .doc("毎 tick condition を調べ、偽になったら child を中断して失敗する", "Checks condition every tick and interrupts child when it becomes false")
                    .function("Check", "Node (observe Func<bool> condition)")
                    .doc("condition が真なら成功、偽なら失敗する", "Succeeds when condition is true, fails otherwise")
                    .function("Run", "Node (Func<Act> action)")
                    .doc("始めるたびに action を呼び、返した行動を実行する", "Calls action each time it starts and runs the returned action")
                    .function("Chance", "Node (double p)").doc("評価のたびに確率 p（0〜1）で成功する（当たる時刻を先に引いて予約する。毎 tick 評価したときと同じ分布）", "Succeeds with probability p (0-1) per evaluation (the hit time is drawn ahead and scheduled; same distribution as evaluating every tick)")
                    .function("Named", "Node (string label, Node child)").doc("実行中の枝の表示名を付ける", "Names a branch for the running-path display")
                    .member("Mob", "Sense", "void (string group, int? radius = null, string? filter = null, Action<Entity>? found = null, Action<Entity>? lost = null)")
                    .doc("radius 以内の group（ID か @monster など）の最も近い 1 体が変わったら found・lost を呼ぶ",
                            "Calls found and lost when the nearest entity of group (an ID or @monster etc.) within radius changes")
                    .block("近くの {group} を見つけたら {found}、見失ったら {lost}", "on finding a nearby {group} {found}, on losing it {lost}")
                    .member("Mob", "FindBlock", "Act (string block, Action<Pos> found, int? radius = null, int? interval = null)")
                    .doc("radius 以内で最も近い block を探し、見つけたら found を呼ぶ", "Finds the nearest block within radius and calls found")
                    .member("Mob", "FindWater", "Act (Action<Pos> found, int? radius = null, int? interval = null)")
                    .doc("radius 以内で最も近い水源を探し、見つけたら found を呼ぶ", "Finds the nearest water source within radius and calls found")
                    .event("Mob", "Threat", "Entity attacker")
                    .doc("近くのプレイヤーを攻撃した、またはそのプレイヤーが攻撃した相手がいる", "Someone attacked, or was attacked by, the nearest player")
                    .event("Mob", "Command", "string name")
                    .doc("命令を受けた（個別プログラムの mob.SendCommand やゲームの操作から）", "Received a command (from mob.SendCommand or the game)")
                    .build());

    // ==========================================
    // 画面（クライアント）
    // ==========================================

    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> SCREEN_CLIENT = register("screen_client", () ->
            ScriptModuleSpec.builder(SCREEN)
                    .describe("スクリーンのクライアント側", "The client side of screens")
                    .topLevel()
                    .function("Fetch", "Task<string> (string endpoint)")
                    .doc("サーバーのマシンへ要求を送り、応答の文字列を待てる Task を返す", "Sends a request to the server machine and returns a task for the response text")
                    .event("ScreenAction", "string name, string value")
                    .doc("画面の操作（ボタンなど）。name は操作の名前、value はその値を文字にしたもの",
                            "A screen action (a button etc.). name is the action, value is its value as text")
                    .event("ServerEvent", "string name, string json")
                    .doc("マシンの Screen.BroadcastEvent で届いたイベント", "An event sent by the machine with Screen.BroadcastEvent")
                    .build());
}
