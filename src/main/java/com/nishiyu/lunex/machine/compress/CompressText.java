package com.nishiyu.lunex.machine.compress;

import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.MutableComponent;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * 圧縮マシンの、人に見せる文（英語と日本語）。言語ファイルは、データ生成がここから作る。サーバーは、文ではなくキーと値のまま送るので、
 * 読む人の言語で出る。
 */
public enum CompressText {

    // ---- 量と一覧
    SEPARATOR(", ", "、"),
    NOTHING("nothing", "なし"),
    POWER("Energy", "電力"),
    ITEMS("%s items", "%s 個"),
    PER_HOUR_ITEMS("about %s per hour", "1 時間に約 %s 個"),
    PER_HOUR_FLUID("about %s mB per hour", "1 時間に約 %s mB"),
    PER_TICK_POWER("about %s FE per tick", "1 tick に約 %s FE"),
    MORE("and %s more", "ほか %s 件"),

    // ---- 工程
    PROCESS_EXACT("%s → %s (%s s, repeat confirmed)", "%s → %s（%s 秒。くり返しを確認）"),
    PROCESS_MEAN("%s → %s (%s s, average)", "%s → %s（%s 秒。平均）"),
    ONCE("One run takes %s s", "1 回は %s 秒"),
    ONCE_PART("One run takes %s s (1/%s of the process)", "1 回は %s 秒（工程の %s 分の 1）"),

    // ---- 測っている間
    NOTHING_OUT("Nothing has come out yet", "まだ何も出ていません"),
    INSIDE_SHRINKS("%s inside the frame is running down. Feed it through an input Probe", "枠の中の %s が減っています。入力のプローブから入れてください"),
    POWER_SHRINKS("The energy stored inside the frame keeps running down. Put an input Probe without a sample next to a machine that takes energy",
            "枠の中にためた電力が減り続けています。電力を受け取る機械の隣に、見本のない入力のプローブを置いてください"),
    COMPARING_MEANS("There is no exact repeat, so 5-minute averages are being compared (%s/%s)", "ぴったりのくり返しがないので、5 分ずつの平均を比べています（%s/%s 回）"),
    CONFIRMING_REPEAT("Confirming that the work repeats (%s/%s)", "同じ動きのくり返しを確かめています（%s/%s 回）"),
    PROGRESS("Trial: %s s", "試運転 %s 秒"),
    PROGRESS_FAST("Trial: %s s (%s× speed)", "試運転 %s 秒（%s 倍速）"),
    IN_OUT("In: %s. Out: %s", "入 %s、出 %s"),
    TRIAL_STARTED("The trial has started", "試運転を始めました"),
    REPEAT_FOUND("The same work was seen %s times: %s", "同じ動きのくり返しを %s 回確かめました: %s"),
    MEAN_FOUND("The work varies at random, so it was decided once %s averages of 5 minutes agreed (estimated on the low side; the longer it runs, the closer it gets): %s",
            "動きが乱数で変わるので、5 分ずつの平均が %s 回そろったところで決めました（少なめに見ています。続けるほど、本当の値に近づきます）: %s"),
    PRESS_COMPRESS("Press \"Compress\" on the Simple Machine to finish", "シンプルマシンの画面の「圧縮する」で、1 ブロックになります"),

    // ---- 試運転・圧縮・元に戻す
    CHAT("[Compress] %s", "[圧縮] %s"),
    SHOW_FIRST("Press \"Show the frame\" first", "先に「枠を出す」を押してください"),
    FRAME_SHOWN("The blue lines are the frame. Build your machine inside and put Probes on its faces", "青い線の中が枠です。その中に機械を建て、枠の面にプローブを置いてください"),
    TWO_FRAMES("This frame overlaps the frame of another Simple Machine. Hide one of them or move it", "ほかのシンプルマシンの枠と重なっています。どちらかの枠をしまうか、離してください"),
    NOT_LOADED("The surroundings of the frame are not loaded yet. Try again in a moment", "枠のまわりが、まだ読み込まれていません。少し待って、もう一度押してください"),
    SAVING_IS_OFF("Saving is turned off on this world (it may be being backed up). Try again later", "このワールドは、保存が止められています（バックアップ中かもしれません）。後で、もう一度押してください"),
    NOT_DURING_TRIAL("This cannot be done during a trial", "試運転の間はできません"),
    ONLY_DURING_TRIAL("The speed can only be changed during a trial", "速さは、試運転の間だけ変えられます"),
    ALREADY_TRYING("Another trial is running in the same place", "同じ所で、もう試運転しています"),
    NO_WALL("Another mod interferes, so the inside of the frame cannot be separated from the outside. Trials are disabled because items could be duplicated",
            "ほかの MOD とぶつかっていて、枠の中と外を仕切れません。物が増えるおそれがあるので、試運転は使えません"),
    JOINT_ONLY_NORMAL("Something inside the frame (such as cables or pipes) runs together with the world, so it can only be measured at normal speed",
            "枠の中に、ワールドと一緒に動く MOD の仕組み（電線や配管など）があるので、等速でしか測れません"),
    JOINT_SLOWED("Something inside the frame (such as cables or pipes) runs together with the world, so the trial starts over at normal speed",
            "枠の中に、ワールドと一緒に動く MOD の仕組み（電線や配管など）があるので、等速に切り替えて、初めから測り直します"),
    TRY_FIRST("Run a trial first", "先に試運転をしてください"),
    NOT_MEASURED("Not measured yet: %s", "まだ測れていません: %s"),
    CANNOT_SAVE("The original build could not be written to a file: %s", "元の構造をファイルに書けませんでした: %s"),
    COMPRESSED("Compressed. Sneak and right-click it with empty hands to carry it", "圧縮しました。スニークして、素手で右クリックすると持ち運べます"),
    COMPRESSED_ADVANCED("Compressed. It has a computer inside, so it became an Advanced Machine", "圧縮しました。コンピューターが入っているので、アドバンスドマシンになりました"),
    PUT_ONE_BACK("Put the one compressed machine you want to undo inside the frame", "戻したい圧縮マシンを、枠の中に 1 つだけ置いてください"),
    NO_ORIGINAL("The original build cannot be read (it was already undone, or it belongs to another world)", "元の構造を読めません（もう戻した物か、別のワールドの物です）"),
    OTHER_PLACE("It can only be undone where it was compressed. Put this Simple Machine at %s (%s), facing the same way, so that the frame matches",
            "圧縮したのと同じ場所でだけ戻せます。このシンプルマシンを、同じ向きで %s（%s）に置くと、枠がそろいます"),
    UNKNOWN_BLOCKS("The original build has unknown blocks (was a mod removed?)", "知らないブロックがあります（MOD を抜いていませんか）"),
    CLEAR_FRAME("Clear everything but the compressed machine from the frame", "枠の中を、圧縮マシンのほかは空けてください"),
    CANNOT_USE_ORIGINAL("The file of the original build cannot be used: %s", "元の構造のファイルを使えません: %s"),
    RESTORED("The original build is back", "元に戻しました"),
    LOST("Fluids and energy left in the machine cannot be carried by hand and were discarded: %s", "圧縮マシンに残っていた液体と電力は、手に持てないので捨てました: %s"),

    // ---- 始める前に断る理由
    NO_OUTPUT("There is no output Probe. Put a Probe on a face of the frame, then sneak and right-click it with empty hands to make it an output",
            "出力のプローブがありません。枠の面にプローブを置き、スニークして素手で右クリックすると、出力に変わります"),
    NO_SAMPLE("The input Probe at %s has no sample. Right-click it with a material or a filled bucket (for energy, put it next to a machine that takes energy)",
            "入力のプローブに見本がありません。材料か、液体の入ったバケツを手に持って右クリックしてください（電力を入れるなら、電力を受け取る機械の隣に置きます）: %s"),
    ONE_COMPUTER("Only one Simple Machine can be compressed together", "一緒に圧縮できるシンプルマシンは、1 つだけです"),
    DENIED("%s at %s cannot be compressed", "圧縮できないブロック（%s）があります: %s"),
    MAINFRAME_PROBE("The Probe at %s belongs to a mainframe and cannot be used", "メインフレームの部品のプローブは使えません: %s"),
    PROBE_INSIDE("The Probe at %s is not on a face of the frame. Put it in the outermost layer", "プローブが枠の面にありません。いちばん外側のマスに置いてください: %s"),
    MAINFRAME("The mainframe at %s cannot be compressed. Take it apart first", "メインフレームは圧縮できません。解体してください: %s"),
    OURS("Put %s at %s outside the frame", "%s は枠の外に置いてください: %s"),
    LINK("%s at %s is right outside the frame and could link the outside to the inside. Keep it one block away", "枠の外と中をつなぐ物（%s）が、すぐ外にあります。1 マス離してください: %s"),
    MOVER_NEAR("A moving structure (%s) is right outside the frame. Move it away, or stop it and turn it back into blocks",
            "枠のすぐ外に、動く構造物（%s）があります。離すか、止めてブロックに戻してください"),
    ITEM_INSIDE("There is an item on the ground inside the frame: %s", "枠の中に、アイテムが落ちています: %s"),
    ENTITY_INSIDE("%s is inside the frame (stop moving structures and turn them back into blocks)", "枠の中に %s がいます（動く構造物は、止めてブロックに戻してください）"),

    // ---- 途中でやめた理由
    UNLOADED("The trial was stopped because the inside of the frame was unloaded", "枠の中が読み込まれなくなったので、試運転をやめました"),
    CHANGED_OUTSIDE("The trial was stopped because the machine tried to change %s at %s outside the frame (only Probes lead outside)",
            "枠の中の機械が、枠の外の %s（%s）を変えようとしたので、試運転をやめました（出口はプローブだけです）"),
    REACHED_OUTSIDE("The trial was stopped because the machine is linked to %s at %s outside the frame (only Probes lead outside)",
            "枠の中の機械が、枠の外の %s（%s）とつながっているので、試運転をやめました（出口はプローブだけです）"),
    FLEW_OUT("The trial was stopped because %s flew out of the frame (only Probes lead outside)", "枠の外へ %s が飛び出したので、試運転をやめました（出口はプローブだけです）"),
    MOVER_CAME("The trial was stopped because a moving structure (%s) came close to the frame", "動く構造物（%s）が枠に近づいたので、試運転をやめました"),
    CRASHED("The trial was stopped because a machine inside the frame failed (%s)", "枠の中の機械が例外を出したので、試運転をやめました（%s）"),

    // ---- 触る・見る
    LOCKED("Nothing in or next to the frame can be changed during a trial", "試運転の間は、枠の中とすぐ隣を変えられません"),
    COMPUTER_PAUSED("The built-in computer is paused during a trial", "組み込むコンピューターは、試運転の間は止めてあります"),
    VIEW_ONLY("View only (trial running)", "見るだけ（試運転中）"),
    VIEW_ONLY_OF("View only: %s", "見るだけ: %s"),
    NO_FLUID("No fluid", "液体なし"),
    TOO_MANY_SAMPLES("A Probe can have up to %s kinds of samples", "1 つのプローブに付けられる見本は、%s 種類までです"),
    PORT_OUTPUT("Output Probe (it needs no sample)", "出力のプローブ（見本は要りません）"),
    PORT_POWER("Input Probe: energy (add a sample to supply that instead)", "入力のプローブ: 電力（見本を付けると、その物を出します）"),
    PORT_INPUT("Input Probe: %s (endless during a trial)", "入力のプローブ: %s（試運転の間は、いくらでも出ます）"),
    FLOW_IN("Supplied (endless): %s", "入れた量（いくらでも出ます）: %s"),
    FLOW_OUT("Received (this is a trial, so it cannot be taken): %s", "出た量（試運転なので、受け取れません）: %s"),

    // ---- 圧縮マシン
    RUNNING("Running", "稼働中"),
    NO_MATERIAL("Waiting for materials", "材料を待っています"),
    FULL("The output is full", "出力がいっぱいです"),
    STOPPED("Stopped", "止めてあります"),
    REDSTONE("Stopped by redstone", "信号で止まっています"),
    EMPTY_MACHINE("Empty compressed machine", "空の圧縮マシン"),
    UNREADABLE("Stopped: this machine uses something that no longer exists (was a mod removed?). Its data is kept", "止めてあります: 今はない物を使う工程です（MOD を抜いていませんか）。データは残してあります"),
    STATUS("%s | Materials: %s | Finished: %s", "%s ｜ 材料 %s ｜ 完成 %s"),
    TITLE("--- Compressed Machine ---", "―― 圧縮マシン ――"),
    MAKES("Makes %s: %s (out: %s)", "できる %s: %s（出る面 %s）"),
    NEEDS("Needs %s: %s (in: %s)", "要る %s: %s（入れる面 %s）"),
    CARRY("Sneak and right-click with empty hands to carry it", "スニークして、素手で右クリックすると持ち運べます"),
    UP("Up", "上"),
    DOWN("Down", "下"),
    NORTH("North", "北"),
    SOUTH("South", "南"),
    WEST("West", "西"),
    EAST("East", "東"),

    // ---- 画面の横の欄
    PANEL("Compress", "圧縮"),
    PANEL_SHOW("Show the frame", "枠を出す"),
    PANEL_HIDE("Hide the frame", "枠をしまう"),
    PANEL_START("Start a trial", "試運転する"),
    PANEL_STOP("Stop", "やめる"),
    PANEL_FAST("Speed up", "倍速にする"),
    PANEL_SLOW("Normal speed", "等速にする"),
    PANEL_COMPRESS("Compress", "圧縮する"),
    PANEL_UNDO("Undo", "元に戻す"),
    PANEL_PORT("Compress port", "圧縮の出入口"),
    PANEL_INPUT("Input", "入力"),
    PANEL_OUTPUT("Output", "出力"),
    PANEL_OUTPUT_HELP("Collect the products here", "できた物を、ここに集めてください"),
    PANEL_POWER_HELP("Without a sample it supplies energy. Right-click the Probe with a material or a bucket to add a sample",
            "見本がないので、電力を出します。材料やバケツを手に持ってプローブを右クリックすると、見本になります"),
    PANEL_WEIGHT_HELP("The numbers are the mixing ratio", "数は、出す割合です"),

    // ---- OS
    OS_MACHINE("Machine", "機械"),
    OS_TERMINAL("Terminal", "端末"),
    OS_FILES("Programs", "プログラム"),
    OS_SETTINGS("Settings", "設定"),
    OS_MATERIALS("Materials", "材料"),
    OS_NO_MATERIALS("It needs no materials", "材料は要りません"),
    OS_PRODUCTS("Products", "できる物"),
    OS_CONTROL("Control", "動かし方"),
    OS_ON("Run", "動かす"),
    OS_OFF("Stop", "止める"),
    OS_RUN_TIMES("runs, then stop", "回だけ動かす"),
    OS_RUNS("%s runs done", "%s 回動いた"),
    OS_ENDING("Stops when the current run ends", "今の回が終わると止まります"),
    OS_ENDLESS("Runs until you stop it", "止めるまで動きます"),
    OS_LEFT("Stops after %s more runs", "あと %s 回で止まります"),
    OS_REDSTONE("Redstone signal", "レッドストーンの信号"),
    OS_REDSTONE_STOP("Stop while powered", "信号があれば止まる"),
    OS_REDSTONE_NEED("Run while powered", "信号があれば動く"),
    OS_REDSTONE_IGNORE("Ignore the signal", "信号を見ない"),
    OS_TAKE("Take the products", "できた物を受け取る"),
    OS_USED("Used: %s", "使った量 %s"),
    OS_MADE("Made: %s", "作った量 %s"),
    OS_FRONT("Front", "正面"),
    OS_BACK("Back", "背面"),
    OS_PULL("Pull automatically", "自動で取る"),
    OS_PUSH("Push automatically", "自動で送る"),
    OS_LIMIT("Keep up to", "ためる量"),
    OS_LIMIT_SET("Set", "決める"),
    OS_LIMIT_NONE("No limit", "入るだけ"),
    OS_NO_PROGRAM("No program is running", "動いているプログラムはありません"),
    OS_PROGRAM_RUNS("%s is running", "%s が動いています"),
    OS_NEW_PROGRAM("Name of a new program", "新しいプログラムの名前"),
    OS_CREATE("Create and open in the editor", "作って、エディタで開く"),
    OS_NO_FILES("There are no programs yet. Create one below.", "まだプログラムがありません。下の欄で作れます。"),
    OS_START("Run", "動かす"),
    OS_EDIT("Edit", "編集"),
    OS_BOOT("Run at startup", "起動に使う"),
    OS_NAME("Name", "名前"),
    OS_RENAME("Change", "変える"),
    OS_ACCESS("Who can use it", "使える人"),
    OS_EVERYONE("Everyone", "だれでも"),
    OS_OWNER_ONLY("Only the owner", "持ち主だけ"),
    OS_OWNER("Owner", "持ち主"),
    OS_NO_OWNER("Nobody yet", "まだいません"),
    OS_NETWORK("Network", "ネットワーク"),
    OS_OFFLINE("Not connected", "つながっていません"),
    OS_BOOT_PROGRAM("Startup program", "起動するプログラム"),
    OS_PROGRAM("Program: %s", "プログラム %s"),
    OS_CARRY_HELP("To carry it, close this screen, then sneak and right-click with empty hands. Its contents, settings and programs stay inside.",
            "運ぶときは、画面を閉じ、スニークして素手で右クリックします。中身・設定・プログラムは、そのまま残ります。");

    private final String en, ja;

    CompressText(String en, String ja) {
        this.en = en;
        this.ja = ja;
    }

    public String key() {
        return "compress.lunex." + name().toLowerCase(Locale.ROOT);
    }

    public String en() {
        return en;
    }

    public String ja() {
        return ja;
    }

    /** @param args {@link Component} か、文字か数 */
    public MutableComponent with(Object... args) {
        return Component.translatable(key(), args);
    }

    /** 「、」で並べる。空なら「なし」。 */
    static Component list(Collection<? extends Component> parts) {
        return parts.isEmpty() ? NOTHING.with() : ComponentUtils.formatList(List.copyOf(parts), SEPARATOR.with(), c -> c);
    }

    // ---- 画面へ送る（NBT には、文でなくキーのまま入れる）

    public static String pack(Component c) {
        try {
            return Component.Serializer.toJson(c, RegistryAccess.EMPTY);
        } catch (RuntimeException e) { // 名前に、送れない物が付いている
            return Component.Serializer.toJson(Component.literal(c.getString()), RegistryAccess.EMPTY);
        }
    }

    public static ListTag pack(List<Component> all) {
        ListTag out = new ListTag();
        for (Component c : all) out.add(StringTag.valueOf(pack(c)));
        return out;
    }

    public static Component unpack(String json) {
        Component c = json.isEmpty() ? null : Component.Serializer.fromJson(json, RegistryAccess.EMPTY);
        return c == null ? Component.empty() : c;
    }
}
