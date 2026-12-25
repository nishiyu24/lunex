package com.nishiyu.lunex.machine.client.os;

import com.nishiyu.lunex.machine.compress.CompressText;
import io.github.bulixengine.web.Element;
import io.github.bulixengine.web.HTMLElement;
import io.github.bulixengine.web.HTMLInputElement;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * OS の頁の、共通の部分: 端末・プログラム・設定と、1 か所だけを変える道具。操作は {@link OsScreen}。頁を触るメソッドは、頁の論理のスレッドだけで呼ぶ。
 *
 * <p>数が変わるたびに要素を作り直すと、押している途中のボタンが消えてクリックにならない。作り直すのは、並ぶ物の顔ぶれが変わったときだけにし、
 * ほかは、変わった文字と印だけを入れ替える。
 */
public abstract class OsPage {

    private final Function<String, Element> find;
    /** 要素に最後に入れた値。同じなら触らない。 */
    private final Map<String, String> last = new HashMap<>();

    protected OsPage(Function<String, Element> find) {
        this.find = find;
    }

    // ==========================================
    // 骨組み
    // ==========================================

    protected static final String STYLE = """
            * { box-sizing: border-box; margin: 0; padding: 0; }
            html, body { width: 100%; height: 100%; overflow: hidden; background: transparent; color: #dbe6f3; font-family: sans-serif; font-size: 14px; user-select: none; }
            .btn { display: flex; align-items: center; justify-content: center; min-height: 30px; padding: 4px 10px; border-radius: 5px; border: 1px solid #3d5b7c; background: #233a54; color: #e8f1fb; font-size: 13px; cursor: pointer; text-align: center; white-space: nowrap; }
            .btn:hover { background: #31527a; }
            .btn.on { background: #2e7d4f; border-color: #4fbf7c; color: #ffffff; }
            .btn.go { background: #2a6bb0; border-color: #63aaf0; font-size: 15px; font-weight: bold; min-height: 38px; }
            .btn.go:hover { background: #3580cc; }
            input { height: 30px; padding: 0 8px; border-radius: 5px; border: 1px solid #3d5b7c; background: #0b1420; color: #ffffff; font-size: 14px; }
            input:focus { border-color: #6cb4f5; }
            .dim { color: #93a9c2; font-size: 12px; }
            .row { display: flex; flex-direction: row; align-items: center; gap: 6px; }
            .wrap { flex-wrap: wrap; }
            .grow { flex: 1; }
            .hidden { display: none !important; }
            .h { font-size: 13px; font-weight: bold; color: #8fc4f5; margin-bottom: 8px; flex-shrink: 0; }
            .status { display: flex; flex-direction: row; align-items: center; gap: 10px; padding: 10px 14px; border-bottom: 1px solid #27394e; flex-shrink: 0; }
            .dot { width: 12px; height: 12px; border-radius: 6px; background: #7a8795; flex-shrink: 0; }
            .dot.RUNNING { background: #4fd083; }
            .nm { font-size: 14px; font-weight: bold; }
            .ic { width: 32px; height: 32px; flex-shrink: 0; border-radius: 6px; line-height: 32px; text-align: center; font-size: 13px; font-weight: bold; }
            .ic.FLUID { background: #2c66c4; color: #ffffff; }
            .ic.POWER { background: #e2b12e; color: #30230a; }

            #t-log { flex: 1; min-height: 0; overflow-y: auto; padding: 10px 12px; font-family: Consolas, monospace; font-size: 13px; line-height: 1.45; background: #0a111b; color: #cfe3d4; }
            #t-log div { overflow-wrap: anywhere; }
            .prompt { display: flex; flex-direction: row; align-items: center; gap: 8px; padding: 8px 10px; border-top: 1px solid #27394e; flex-shrink: 0; }
            .prompt input { flex: 1; min-width: 0; }
            #t-in, #t-more { font-family: Consolas, monospace; }
            #t-more { padding: 4px 12px 0 12px; font-size: 13px; color: #cfe3d4; border-top: 1px solid #27394e; flex-shrink: 0; }
            .tools { display: flex; flex-direction: row; align-items: center; gap: 6px; padding: 0 10px 8px 10px; flex-shrink: 0; }
            .tools .btn { min-height: 24px; padding: 2px 8px; font-size: 12px; }
            .tools input { height: 24px; width: 130px; font-size: 12px; }
            #t-hint { flex: 1; min-width: 0; overflow: hidden; white-space: nowrap; }
            .list { flex: 1; min-height: 0; overflow-y: auto; padding: 10px 12px; display: flex; flex-direction: column; gap: 6px; }
            .file { display: flex; flex-direction: row; align-items: center; gap: 6px; padding: 6px 8px; background: #17263a; border: 1px solid #2f4760; border-radius: 6px; flex-shrink: 0; }
            .file .nm { flex: 1; min-width: 0; overflow-wrap: anywhere; }
            #p-trouble { padding: 8px 14px; background: #3a1c22; color: #ffb3b3; font-size: 13px; white-space: pre-wrap; overflow-wrap: anywhere; max-height: 120px; overflow-y: auto; flex-shrink: 0; }
            .set { padding: 14px 16px; display: flex; flex-direction: column; gap: 14px; overflow-y: auto; }
            .set .k { width: 130px; flex-shrink: 0; color: #93a9c2; }
            """;

    protected static final String TERMINAL = """
            <div id="t-log" onclick="focus"></div>
            <div id="t-more" class="hidden"></div>
            <div class="prompt"><div>&gt;</div><input id="t-in"><div class="btn" onclick="enter">{OS_ENTER}</div></div>
            <div class="tools"><div class="dim" id="t-hint">{OS_LINE_HELP}</div>
              <div class="row hidden" id="t-export-row"><input id="t-export" placeholder="{OS_EXPORT_NAME}"><div class="btn" onclick="export">{OS_EXPORT}</div></div>
              <div class="btn" onclick="copy">{OS_COPY}</div><div class="btn" onclick="command:/clear">{OS_CLEAR}</div><div class="btn" onclick="command:/wipe">{OS_WIPE}</div></div>
            """;

    protected static final String FILES = """
            <div class="status"><div class="dot" id="p-dot"></div><div id="p-now" class="grow"></div><div class="btn" onclick="os:stop:">{OS_OFF}</div></div>
            <div id="p-trouble" class="hidden"></div>
            <div class="list" id="p-list"></div>
            <div class="prompt"><input id="p-new" placeholder="{OS_NEW_PROGRAM}"><div class="btn" onclick="new">{OS_CREATE}</div></div>
            """;

    protected static final String SETTINGS = """
            <div class="set">
              <div class="row"><div class="k">{OS_NAME}</div><input id="s-name" class="grow"><div class="btn" onclick="name">{OS_RENAME}</div></div>
              <div class="row"><div class="k">{OS_ACCESS}</div><div class="btn" id="s-public" onclick="command:/private off">{OS_EVERYONE}</div><div class="btn" id="s-private" onclick="command:/private on">{OS_OWNER_ONLY}</div></div>
              <div class="row"><div class="k">{OS_OWNER}</div><div id="s-owner"></div></div>
              <div class="row"><div class="k">{OS_NETWORK}</div><div id="s-address"></div></div>
              <div class="row"><div class="k">{OS_BOOT_PROGRAM}</div><div id="s-boot"></div></div>
            """;

    /** 今の言語の文（HTML に入れてよい形）。 */
    protected static String say(CompressText text, Object... args) {
        return escape(text.with(args).getString());
    }

    private static final Pattern NAME = Pattern.compile("\\{((?:OS|SIM)_[A-Z_]+)}");

    /** 骨組みの <code>{OS_…}</code> と <code>{SIM_…}</code> を、今の言語の文にする。 */
    protected static String translated(String html) {
        return NAME.matcher(html).replaceAll(m -> Matcher.quoteReplacement(say(CompressText.valueOf(m.group(1)))));
    }

    // ==========================================
    // 1 か所を変える
    // ==========================================

    protected boolean changed(String id, String what, String value) {
        return !value.equals(last.put(id + "|" + what, value));
    }

    protected void text(String id, String value) {
        if (changed(id, "text", value) && find.apply(id) instanceof HTMLElement e) e.setInnerText(value);
    }

    protected void text(String id, Component value) {
        text(id, value.getString());
    }

    /** サーバーが送った文を、今の言語で読む。 */
    protected static String read(CompoundTag t, String key) {
        return CompressText.unpack(t.getString(key)).getString();
    }

    /** @param inside 中の要素の ID の頭。作り直すと中が空に戻るので、入れた値も忘れる */
    protected void html(String id, String value, String inside) {
        if (!changed(id, "html", value) || !(find.apply(id) instanceof Element e)) return;
        e.setInnerHTML(value);
        last.keySet().removeIf(k -> k.startsWith(inside));
    }

    protected void html(String id, String value) {
        if (changed(id, "html", value) && find.apply(id) instanceof Element e) e.setInnerHTML(value);
    }

    protected void style(String id, String name, String value) {
        if (changed(id, name, value) && find.apply(id) instanceof HTMLElement e) e.getStyle().setProperty(name, value);
    }

    protected void mark(String id, String name, boolean on) {
        if (changed(id, "." + name, String.valueOf(on)) && find.apply(id) instanceof Element e) e.getClassList().toggle(name, on);
    }

    protected void classes(String id, String value) {
        if (changed(id, "class", value) && find.apply(id) instanceof Element e) e.setAttribute("class", value);
    }

    /** 入力欄に入れる。同じ値を、打っている途中の文字に上書きしない。 */
    protected void input(String id, String value) {
        if (changed(id, "value", value) && find.apply(id) instanceof HTMLInputElement e) e.setValue(value);
    }

    /** 入力欄の文字を替える。打っている途中でも上書きする。 */
    void set(String id, String value) {
        if (find.apply(id) instanceof HTMLInputElement e) e.setValue(value);
    }

    protected void clearInput(String id) {
        set(id, "");
    }

    public void focus(String id) {
        if (find.apply(id) instanceof HTMLElement e) e.focus();
    }

    /** 欄を編集していなければ、{@code id} の欄に移る。 */
    void focusUnlessEditing(String id) {
        if (find.apply(id) instanceof HTMLElement e && !(e.getOwnerDocument().getActiveElement() instanceof HTMLInputElement)) e.focus();
    }

    // ==========================================
    // 届いた内容
    // ==========================================

    public abstract void update(CompoundTag s);

    /** 今の時刻。 */
    public void clock(String now) {
        text("clock", now);
    }

    /** プログラムと設定。 */
    protected void common(CompoundTag s) {
        String program = s.getString("Program"), trouble = s.getString("Trouble");
        classes("p-dot", "dot " + (program.isEmpty() ? "" : "RUNNING"));
        text("p-now", program.isEmpty() ? CompressText.OS_NO_PROGRAM.with() : CompressText.OS_PROGRAM_RUNS.with(program));
        mark("p-trouble", "hidden", trouble.isEmpty());
        text("p-trouble", trouble);
        files(s);
        input("s-name", s.getString("Name"));
        mark("s-public", "on", !s.getBoolean("Private"));
        mark("s-private", "on", s.getBoolean("Private"));
        text("s-owner", s.getString("Owner").isEmpty() ? CompressText.OS_NO_OWNER.with() : Component.literal(s.getString("Owner")));
        text("s-address", s.getString("Address").isEmpty() ? CompressText.OS_OFFLINE.with() : Component.literal(s.getString("Address")));
        text("s-boot", s.getString("Boot").isEmpty() ? "startup.cs" : s.getString("Boot"));
    }

    protected void files(CompoundTag s) {
        String boot = s.getString("Boot").isEmpty() ? "startup.cs" : s.getString("Boot"), program = s.getString("Program");
        StringBuilder out = new StringBuilder();
        for (Tag t : s.getList("Files", Tag.TAG_STRING)) {
            String f = escape(t.getAsString());
            out.append("<div class=\"file\"><div class=\"nm\">").append(f).append("</div>")
                    .append("<div class=\"btn").append(f.equals(escape(program)) ? " on" : "").append("\" onclick=\"os:start:").append(f).append("\">").append(say(CompressText.OS_START)).append("</div>")
                    .append("<div class=\"btn\" onclick=\"os:edit:").append(f).append("\">").append(say(CompressText.OS_EDIT)).append("</div>")
                    .append("<div class=\"btn").append(f.equals(escape(boot)) ? " on" : "").append("\" onclick=\"os:boot:").append(f).append("\">").append(say(CompressText.OS_BOOT)).append("</div></div>");
        }
        html("p-list", out.isEmpty() ? "<div class=\"dim\">" + say(CompressText.OS_NO_FILES) + "</div>" : out.toString());
    }

    protected static String picture(CompoundTag t) {
        String kind = t.getString("Kind"), id = t.getString("Id");
        if (kind.equals("FLUID")) {
            ResourceLocation key = ResourceLocation.tryParse(id);
            Item bucket = key == null ? Items.AIR : BuiltInRegistries.FLUID.get(key).getBucket();
            id = bucket == Items.AIR ? "" : BuiltInRegistries.ITEM.getKey(bucket).toString();
        }
        if (kind.equals("POWER") || id.isEmpty()) return "<div class=\"ic " + kind + "\">" + (kind.equals("POWER") ? "FE" : "mB") + "</div>";
        return "<img src=\"item:" + escape(id) + "\">";
    }

    // ---- 端末

    /** 続けて打っている行（Shift+Enter）。 */
    void more(List<String> lines) {
        mark("t-more", "hidden", lines.isEmpty());
        html("t-more", String.join("<br>", lines.stream().map(OsPage::escape).toList()));
    }

    /** Tab で補う候補。なければ、使えるキーの案内。 */
    void hint(String candidate) {
        text("t-hint", candidate.isEmpty() ? CompressText.OS_LINE_HELP.with().getString() : "Tab: " + candidate);
    }

    /** ディスクに書けるプリンターが隣にあるか。 */
    void exportable(boolean can) {
        mark("t-export-row", "hidden", !can);
    }

    /** 題と、動いているプログラムの名前。 */
    protected static String title(CompoundTag s, String or) {
        return s.getString("Name").isBlank() ? or : s.getString("Name");
    }

    public void log(List<String> lines) {
        StringBuilder out = new StringBuilder();
        for (String l : lines) for (String one : l.split("\n", -1)) out.append("<div>").append(colored(CompressText.readLine(one))).append("</div>");
        if (!changed("t-log", "html", out.toString()) || !(find.apply("t-log") instanceof HTMLElement e)) return;
        e.setInnerHTML(out.toString());
        e.setScrollTop(e.getScrollHeight());
    }

    /** {@code §} の色を、CSS の色にする。 */
    protected static String colored(String line) {
        if (line.isEmpty()) return "&nbsp;";
        List<String> parts = new ArrayList<>();
        int from = 0;
        String color = null;
        for (int i = line.indexOf('§'); ; i = line.indexOf('§', i + 2)) {
            boolean end = i < 0 || i + 1 >= line.length();
            String piece = escape(line.substring(from, end ? line.length() : i));
            if (!piece.isEmpty()) parts.add(color == null ? piece : "<span style=\"color: " + color + "\">" + piece + "</span>");
            if (end) return String.join("", parts);
            color = switch (line.charAt(i + 1)) {
                case 'a', '2' -> "#7be08f";
                case 'c', '4' -> "#ff7f7f";
                case 'e', '6' -> "#ffd866";
                case 'b', '3', '9', '1' -> "#7fc8ff";
                case 'd', '5' -> "#e6a0ff";
                case '7', '8' -> "#8fa0b0";
                default -> null;
            };
            from = i + 2;
        }
    }

    public static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    protected static String number(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }
}
