package com.nishiyu.lunex.machine.client.compress;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.compress.CompressText;
import com.nishiyu.lunex.machine.compress.ProcessEngine;
import io.github.bulixengine.web.Element;
import io.github.bulixengine.web.HTMLElement;
import io.github.bulixengine.web.HTMLInputElement;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * アドバンスドマシンの OS の頁。骨組みの HTML と、届いた内容の映し方だけを持つ（操作は {@link AdvancedMachineScreen}）。頁を触るメソッドは、
 * 頁の論理のスレッドだけで呼ぶ。
 *
 * <p>数が変わるたびに要素を作り直すと、押している途中のボタンが消えてクリックにならない。作り直すのは、材料とできる物の顔ぶれが変わった
 * ときだけにし、ほかは、変わった文字と印だけを入れ替える。
 */
final class AdvancedMachinePage {

    /** 窓の番号 → 題と絵。並びは、机の上の順。 */
    enum App {
        MACHINE(CompressText.OS_MACHINE, "minecraft:blast_furnace"), TERMINAL(CompressText.OS_TERMINAL, "lunex:simple_machine"),
        FILES(CompressText.OS_FILES, "minecraft:writable_book"), SETTINGS(CompressText.OS_SETTINGS, "minecraft:comparator");

        final CompressText title;
        final String icon;

        App(CompressText title, String icon) {
            this.title = title;
            this.icon = icon;
        }

        String id() {
            return "w-" + name();
        }
    }

    private final Function<String, Element> find;
    /** 要素に最後に入れた値。同じなら触らない。 */
    private final Map<String, String> last = new HashMap<>();

    AdvancedMachinePage(Function<String, Element> find) {
        this.find = find;
    }

    // ==========================================
    // 骨組み
    // ==========================================

    private static final String STYLE = """
            * { box-sizing: border-box; margin: 0; padding: 0; }
            html, body { width: 100%; height: 100%; overflow: hidden; background: transparent; color: #dbe6f3; font-family: sans-serif; font-size: 14px; user-select: none; }
            #desk { position: relative; width: 100%; height: 100%; overflow: hidden; }
            #icons { position: absolute; left: 14px; top: 14px; display: flex; flex-direction: column; gap: 10px; }
            .icon { width: 84px; padding: 8px 4px; border-radius: 8px; display: flex; flex-direction: column; align-items: center; gap: 6px; cursor: pointer; font-size: 13px; }
            .icon:hover { background: rgba(120, 180, 240, 0.18); }
            .icon img { width: 40px; height: 40px; }
            #hello { position: absolute; right: 24px; bottom: 60px; text-align: right; pointer-events: none; }
            #hello .big { font-size: 26px; font-weight: bold; color: #ffffff; }
            #hello .sub { font-size: 14px; color: #9fb6d0; margin-top: 4px; }

            .win { position: absolute; left: 0; top: 0; display: none; flex-direction: column; background: #101824; border: 1px solid #35506e; border-radius: 8px; overflow: hidden; box-shadow: 0 10px 30px rgba(0, 0, 0, 0.55); }
            .win.open { display: flex; }
            .win.front { border-color: #6cb4f5; }
            .bar { height: 34px; flex-shrink: 0; display: flex; flex-direction: row; align-items: center; justify-content: space-between; padding: 0 6px 0 12px; background: #1c2c40; cursor: move; }
            .win.front .bar { background: #27486b; }
            .bar .t { font-weight: bold; pointer-events: none; }
            .close { width: 34px; height: 26px; border-radius: 4px; text-align: center; line-height: 26px; cursor: pointer; }
            .close:hover { background: #c2484f; }
            .body { flex: 1; min-height: 0; display: flex; flex-direction: column; overflow: hidden; }

            .btn { display: flex; align-items: center; justify-content: center; min-height: 30px; padding: 4px 10px; border-radius: 5px; border: 1px solid #3d5b7c; background: #233a54; color: #e8f1fb; font-size: 13px; cursor: pointer; text-align: center; white-space: nowrap; }
            .btn:hover { background: #31527a; }
            .btn.on { background: #2e7d4f; border-color: #4fbf7c; color: #ffffff; }
            .btn.go { background: #2a6bb0; border-color: #63aaf0; font-size: 15px; font-weight: bold; min-height: 38px; }
            .btn.go:hover { background: #3580cc; }
            input { height: 30px; padding: 0 8px; border-radius: 5px; border: 1px solid #3d5b7c; background: #0b1420; color: #ffffff; font-size: 14px; }
            input:focus { border-color: #6cb4f5; }
            .dim { color: #93a9c2; font-size: 12px; }
            .row { display: flex; flex-direction: row; align-items: center; gap: 6px; }

            .status { display: flex; flex-direction: row; align-items: center; gap: 10px; padding: 10px 14px; border-bottom: 1px solid #27394e; flex-shrink: 0; }
            .dot { width: 12px; height: 12px; border-radius: 6px; background: #7a8795; flex-shrink: 0; }
            .dot.RUNNING { background: #4fd083; }
            .dot.NO_MATERIAL, .dot.FULL { background: #f0b040; }
            .dot.STOPPED, .dot.REDSTONE { background: #e0606a; }
            #m-state { font-size: 16px; font-weight: bold; flex-shrink: 0; }
            #m-recipe { flex: 1; min-width: 0; }
            .flow { flex: 1; min-height: 0; display: flex; flex-direction: row; }
            .col { flex: 1; min-width: 0; display: flex; flex-direction: column; padding: 10px 12px; }
            .h { font-size: 13px; font-weight: bold; color: #8fc4f5; margin-bottom: 8px; flex-shrink: 0; }
            .cards { flex: 1; min-height: 0; overflow-y: auto; display: flex; flex-direction: column; gap: 10px; }
            .mid { width: 224px; flex-shrink: 0; display: flex; flex-direction: column; gap: 10px; padding: 10px 14px; border-left: 1px solid #27394e; border-right: 1px solid #27394e; overflow-y: auto; }
            .meter { position: relative; height: 18px; border-radius: 4px; background: #0b1420; border: 1px solid #2f4760; overflow: hidden; flex-shrink: 0; }
            .fill { position: absolute; left: 0; top: 0; height: 100%; width: 0%; background: #2f6ea8; }
            #m-prog { background: #3fb873; }
            .meter span { position: absolute; left: 0; top: 0; width: 100%; height: 16px; line-height: 16px; text-align: center; font-size: 12px; color: #ffffff; }

            .card { background: #17263a; border: 1px solid #2f4760; border-radius: 6px; padding: 8px 10px; display: flex; flex-direction: column; gap: 7px; flex-shrink: 0; }
            .ch { display: flex; flex-direction: row; align-items: center; gap: 8px; }
            .ch img, .ch .ic { width: 32px; height: 32px; flex-shrink: 0; }
            .ic { border-radius: 6px; line-height: 32px; text-align: center; font-size: 13px; font-weight: bold; }
            .ic.FLUID { background: #2c66c4; color: #ffffff; }
            .ic.POWER { background: #e2b12e; color: #30230a; }
            .cn { flex: 1; min-width: 0; }
            .nm { font-size: 14px; font-weight: bold; }
            .wrap { flex-wrap: wrap; }
            .net { display: flex; flex-direction: column; gap: 3px; flex-shrink: 0; }
            .net .row { gap: 3px; }
            .f { width: 46px; height: 22px; border-radius: 4px; border: 1px solid #33495f; background: #101a27; color: #7f93a9; font-size: 12px; line-height: 20px; text-align: center; cursor: pointer; }
            .f:hover { border-color: #6cb4f5; }
            .f.on { background: #2e7d4f; border-color: #4fbf7c; color: #ffffff; }
            .gap { width: 46px; }

            #t-log { flex: 1; min-height: 0; overflow-y: auto; padding: 10px 12px; font-family: Consolas, monospace; font-size: 13px; line-height: 1.45; background: #0a111b; color: #cfe3d4; }
            .prompt { display: flex; flex-direction: row; align-items: center; gap: 8px; padding: 8px 10px; border-top: 1px solid #27394e; flex-shrink: 0; }
            .prompt input { flex: 1; font-family: Consolas, monospace; }
            .list { flex: 1; min-height: 0; overflow-y: auto; padding: 10px 12px; display: flex; flex-direction: column; gap: 6px; }
            .file { display: flex; flex-direction: row; align-items: center; gap: 6px; padding: 6px 8px; background: #17263a; border: 1px solid #2f4760; border-radius: 6px; flex-shrink: 0; }
            .file .nm { flex: 1; min-width: 0; }
            .set { padding: 14px 16px; display: flex; flex-direction: column; gap: 14px; overflow-y: auto; }
            .set .k { width: 130px; flex-shrink: 0; color: #93a9c2; }

            #task { position: absolute; left: 0; bottom: 0; width: 100%; height: 44px; display: flex; flex-direction: row; align-items: center; gap: 6px; padding: 0 12px; background: rgba(10, 17, 27, 0.92); border-top: 1px solid #27394e; }
            #task .name { font-weight: bold; margin-right: 10px; }
            .tb { display: flex; flex-direction: row; align-items: center; gap: 6px; height: 32px; padding: 0 10px; border-radius: 5px; cursor: pointer; font-size: 13px; }
            .tb img { width: 18px; height: 18px; }
            .tb:hover { background: #233a54; }
            .tb.on { background: #1c2c40; }
            .tb.front { background: #27486b; }
            .grow { flex: 1; }
            #clock { font-size: 14px; }
            """;

    static String html() {
        StringBuilder icons = new StringBuilder(), tasks = new StringBuilder();
        for (App a : App.values()) {
            String img = "<img src=\"item:" + a.icon + "\">";
            icons.append("<div class=\"icon\" onclick=\"app:").append(a).append("\">").append(img).append("<div>").append(say(a.title)).append("</div></div>");
            tasks.append("<div class=\"tb\" id=\"tb-").append(a).append("\" onclick=\"app:").append(a).append("\">").append(img).append("<div>").append(say(a.title)).append("</div></div>");
        }
        return "<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><style>" + STYLE + "</style></head><body><div id=\"desk\">"
                + "<div id=\"icons\">" + icons + "</div><div id=\"hello\"><div class=\"big\" id=\"d-name\"></div><div class=\"sub\" id=\"d-sub\"></div></div>"
                + window(App.MACHINE, """
                <div class="status"><div class="dot" id="m-dot"></div><div id="m-state"></div><div class="dim" id="m-recipe"></div></div>
                <div class="flow">
                  <div class="col"><div class="h">{OS_MATERIALS}</div><div class="cards" id="m-in"></div></div>
                  <div class="mid">
                    <div class="h">{OS_CONTROL}</div>
                    <div class="meter"><div class="fill" id="m-prog"></div><span id="m-runs"></span></div>
                    <div class="btn go" id="m-on" onclick="toggle"></div>
                    <div class="row"><input id="runs" value="10" style="width: 70px"><div class="btn" style="flex: 1" onclick="runs">{OS_RUN_TIMES}</div></div>
                    <div class="dim" id="m-left"></div>
                    <div class="dim" id="m-once"></div>
                    <div class="dim">{OS_REDSTONE}</div>
                    <div class="btn" id="r-STOP" onclick="act:redstone:STOP">{OS_REDSTONE_STOP}</div>
                    <div class="btn" id="r-NEED" onclick="act:redstone:NEED">{OS_REDSTONE_NEED}</div>
                    <div class="btn" id="r-IGNORE" onclick="act:redstone:IGNORE">{OS_REDSTONE_IGNORE}</div>
                    <div class="btn" onclick="act:take:">{OS_TAKE}</div>
                  </div>
                  <div class="col"><div class="h">{OS_PRODUCTS}</div><div class="cards" id="m-out"></div></div>
                </div>
                """)
                + window(App.TERMINAL, "<div id=\"t-log\"></div><div class=\"prompt\"><div>&gt;</div><input id=\"t-in\" placeholder=\"Process.Run(10)  /help\"></div>")
                + window(App.FILES, """
                <div class="status"><div class="dot" id="p-dot"></div><div id="p-now" style="flex: 1"></div><div class="btn" onclick="act:stop:">{OS_OFF}</div></div>
                <div class="list" id="p-list"></div>
                <div class="prompt"><input id="p-new" placeholder="{OS_NEW_PROGRAM}"><div class="btn" onclick="new">{OS_CREATE}</div></div>
                """)
                + window(App.SETTINGS, """
                <div class="set">
                  <div class="row"><div class="k">{OS_NAME}</div><input id="s-name" style="flex: 1"><div class="btn" onclick="name">{OS_RENAME}</div></div>
                  <div class="row"><div class="k">{OS_ACCESS}</div><div class="btn" id="s-public" onclick="act:line:/private off">{OS_EVERYONE}</div><div class="btn" id="s-private" onclick="act:line:/private on">{OS_OWNER_ONLY}</div></div>
                  <div class="row"><div class="k">{OS_OWNER}</div><div id="s-owner"></div></div>
                  <div class="row"><div class="k">{OS_NETWORK}</div><div id="s-address"></div></div>
                  <div class="row"><div class="k">{OS_BOOT_PROGRAM}</div><div id="s-boot"></div></div>
                  <div class="dim">{OS_CARRY_HELP}</div>
                </div>
                """)
                + "<div id=\"task\"><div class=\"name\">Lunex</div>" + tasks + "<div class=\"grow\"></div><div class=\"dot\" id=\"k-dot\"></div><div class=\"dim\" id=\"k-state\"></div><div id=\"clock\" style=\"margin-left: 14px\"></div></div>"
                + "</div></body></html>";
    }

    private static String window(App a, String body) {
        return "<div class=\"win\" id=\"" + a.id() + "\"><div class=\"bar\"><div class=\"t\">" + say(a.title) + "</div><div class=\"close\" onclick=\"close:" + a + "\">×</div></div><div class=\"body\">" + translated(body) + "</div></div>";
    }

    /** 今の言語の文（HTML に入れてよい形）。 */
    private static String say(CompressText text, Object... args) {
        return escape(text.with(args).getString());
    }

    private static final Pattern NAME = Pattern.compile("\\{(OS_[A-Z_]+)}");

    /** 骨組みの <code>{OS_…}</code> を、今の言語の文にする。 */
    private static String translated(String html) {
        return NAME.matcher(html).replaceAll(m -> Matcher.quoteReplacement(say(CompressText.valueOf(m.group(1)))));
    }

    // ==========================================
    // 1 か所を変える
    // ==========================================

    private boolean changed(String id, String what, String value) {
        return !value.equals(last.put(id + "|" + what, value));
    }

    private void text(String id, String value) {
        if (changed(id, "text", value) && find.apply(id) instanceof HTMLElement e) e.setInnerText(value);
    }

    private void text(String id, Component value) {
        text(id, value.getString());
    }

    /** サーバーが送った文を、今の言語で読む。 */
    private static String read(CompoundTag t, String key) {
        return CompressText.unpack(t.getString(key)).getString();
    }

    private void html(String id, String value) {
        if (changed(id, "html", value) && find.apply(id) instanceof Element e) e.setInnerHTML(value);
    }

    private void style(String id, String name, String value) {
        if (changed(id, name, value) && find.apply(id) instanceof HTMLElement e) e.getStyle().setProperty(name, value);
    }

    private void mark(String id, String name, boolean on) {
        if (changed(id, "." + name, String.valueOf(on)) && find.apply(id) instanceof Element e) e.getClassList().toggle(name, on);
    }

    private void classes(String id, String value) {
        if (changed(id, "class", value) && find.apply(id) instanceof Element e) e.setAttribute("class", value);
    }

    /** 入力欄に入れる。同じ値を、打っている途中の文字に上書きしない。 */
    void input(String id, String value) {
        if (changed(id, "value", value) && find.apply(id) instanceof HTMLInputElement e) e.setValue(value);
    }

    void clearInput(String id) {
        if (find.apply(id) instanceof HTMLInputElement e) e.setValue("");
    }

    void focus(String id) {
        if (find.apply(id) instanceof HTMLElement e) e.focus();
    }

    // ==========================================
    // 窓
    // ==========================================

    void window(App a, boolean open, boolean front, int z, int x, int y, int w, int h) {
        mark(a.id(), "open", open);
        mark(a.id(), "front", open && front);
        mark("tb-" + a, "on", open);
        mark("tb-" + a, "front", open && front);
        style(a.id(), "z-index", String.valueOf(10 + z));
        style(a.id(), "width", w + "px");
        style(a.id(), "height", h + "px");
        place(a, x, y);
    }

    /** 動かすだけなら、中の配置は変わらない。 */
    void place(App a, int x, int y) {
        style(a.id(), "transform", "translate(" + x + "px, " + y + "px)");
    }

    // ==========================================
    // 届いた内容
    // ==========================================

    void update(CompoundTag s) {
        boolean on = s.getBoolean("On");
        String state = s.getString("State"), name = s.getString("Name").isBlank() ? ModRegistries.ADVANCED_MACHINE.get().getName().getString() : s.getString("Name"), program = s.getString("Program");
        String recipe = read(s, "Recipe"), stateText = read(s, "StateText");
        text("d-name", name);
        text("d-sub", recipe);
        text("m-state", stateText);
        classes("m-dot", "dot " + state);
        text("m-recipe", recipe);
        style("m-prog", "width", s.getInt("Progress") + "%");
        text("m-runs", CompressText.OS_RUNS.with(number(s.getLong("Runs"))));
        text("m-on", (on ? CompressText.OS_OFF : CompressText.OS_ON).with());
        mark("m-on", "on", on);
        text("m-left", !on ? (state.equals("RUNNING") ? CompressText.OS_ENDING.with() : Component.empty()) : s.getLong("Left") < 0 ? CompressText.OS_ENDLESS.with() : CompressText.OS_LEFT.with(number(s.getLong("Left"))));
        text("m-once", read(s, "Once"));
        for (ProcessEngine.Redstone r : ProcessEngine.Redstone.values()) mark("r-" + r, "on", r.name().equals(s.getString("Redstone")));
        slots(s);

        classes("p-dot", "dot " + (program.isEmpty() ? "" : "RUNNING"));
        text("p-now", program.isEmpty() ? CompressText.OS_NO_PROGRAM.with() : CompressText.OS_PROGRAM_RUNS.with(program));
        files(s);

        input("s-name", s.getString("Name"));
        mark("s-public", "on", !s.getBoolean("Private"));
        mark("s-private", "on", s.getBoolean("Private"));
        text("s-owner", s.getString("Owner").isEmpty() ? CompressText.OS_NO_OWNER.with() : Component.literal(s.getString("Owner")));
        text("s-address", s.getString("Address").isEmpty() ? CompressText.OS_OFFLINE.with() : Component.literal(s.getString("Address")));
        text("s-boot", s.getString("Boot").isEmpty() ? "startup.cs" : s.getString("Boot"));

        classes("k-dot", "dot " + state);
        text("k-state", stateText + (program.isEmpty() ? "" : "  " + CompressText.OS_PROGRAM.with(program).getString()));
    }

    void clock(String now) {
        text("clock", now);
    }

    private void slots(CompoundTag s) {
        ListTag slots = s.getList("Slots", Tag.TAG_COMPOUND);
        Direction front = Direction.byName(s.getString("Front"));
        StringBuilder in = new StringBuilder(), out = new StringBuilder();
        for (int i = 0; i < slots.size(); i++) (slots.getCompound(i).getInt("Slot") >= 0 ? in : out).append(card(slots.getCompound(i), i, front));
        html("m-in", in.isEmpty() ? "<div class=\"dim\">" + say(CompressText.OS_NO_MATERIALS) + "</div>" : in.toString());
        html("m-out", out.toString());
        for (int i = 0; i < slots.size(); i++) {
            CompoundTag t = slots.getCompound(i);
            String unit = " " + t.getString("Unit");
            long n = t.getLong("Amount"), most = t.getLong("Capacity"), limit = t.getLong("Limit");
            style("c" + i + "-fill", "width", Math.min(100, Math.round(n * 100.0 / Math.max(1, limit >= 0 ? Math.max(1, limit) : most))) + "%");
            text("c" + i + "-n", number(n) + " / " + number(limit >= 0 ? limit : most) + unit);
            text("c" + i + "-total", (t.getInt("Slot") >= 0 ? CompressText.OS_USED : CompressText.OS_MADE).with(number(t.getLong("Total")) + unit));
            mark("c" + i + "-auto", "on", t.getBoolean("Auto"));
            for (Direction d : Direction.values()) mark("c" + i + "-" + d.getSerializedName(), "on", (t.getInt("Faces") & 1 << d.get3DDataValue()) != 0);
        }
    }

    /** 変わらない部分（名前・絵・面の並び）だけを書く。 */
    private static String card(CompoundTag t, int i, Direction front) {
        int slot = t.getInt("Slot");
        String c = "c" + i;
        Direction left = front.getClockWise(), right = front.getCounterClockWise(); // 正面から見た左と右
        String limit = slot >= 0 ? "" : "<div class=\"row wrap\"><div class=\"dim\">" + say(CompressText.OS_LIMIT) + "</div><input id=\"limit" + i + "\" style=\"width: 64px\"><div class=\"btn\" onclick=\"limit:" + i + " " + slot + "\">" + say(CompressText.OS_LIMIT_SET) + "</div><div class=\"btn\" onclick=\"act:limit:" + slot + " -1\">" + say(CompressText.OS_LIMIT_NONE) + "</div></div>";
        return "<div class=\"card\"><div class=\"ch\">" + picture(t) + "<div class=\"cn\"><div class=\"nm\">" + escape(read(t, "Name")) + "</div><div class=\"dim\">" + escape(read(t, "Rate")) + "</div></div></div>"
                + "<div class=\"meter\"><div class=\"fill\" id=\"" + c + "-fill\"></div><span id=\"" + c + "-n\"></span></div>"
                + "<div class=\"row wrap\" style=\"align-items: flex-start; gap: 10px\"><div class=\"net\">"
                + "<div class=\"row\"><div class=\"gap\"></div>" + face(c, slot, Direction.UP, ProcessEngine.name(Direction.UP)) + "</div>"
                + "<div class=\"row\">" + face(c, slot, left, ProcessEngine.name(left)) + face(c, slot, front, CompressText.OS_FRONT.with())
                + face(c, slot, right, ProcessEngine.name(right)) + face(c, slot, front.getOpposite(), CompressText.OS_BACK.with()) + "</div>"
                + "<div class=\"row\"><div class=\"gap\"></div>" + face(c, slot, Direction.DOWN, ProcessEngine.name(Direction.DOWN)) + "</div></div>"
                + "<div class=\"btn\" id=\"" + c + "-auto\" style=\"flex: 1 1 90px\" onclick=\"act:auto:" + slot + "\">" + say(slot >= 0 ? CompressText.OS_PULL : CompressText.OS_PUSH) + "</div></div>"
                + limit + "<div class=\"dim\" id=\"" + c + "-total\"></div></div>";
    }

    private static String face(String card, int slot, Direction d, Component label) {
        return "<div class=\"f\" id=\"" + card + "-" + d.getSerializedName() + "\" onclick=\"act:face:" + slot + " " + d.getSerializedName() + "\">" + escape(label.getString()) + "</div>";
    }

    private static String picture(CompoundTag t) {
        String kind = t.getString("Kind"), id = t.getString("Id");
        if (kind.equals("FLUID")) {
            ResourceLocation key = ResourceLocation.tryParse(id);
            Item bucket = key == null ? Items.AIR : BuiltInRegistries.FLUID.get(key).getBucket();
            id = bucket == Items.AIR ? "" : BuiltInRegistries.ITEM.getKey(bucket).toString();
        }
        if (kind.equals("POWER") || id.isEmpty()) return "<div class=\"ic " + kind + "\">" + (kind.equals("POWER") ? "FE" : "mB") + "</div>";
        return "<img src=\"item:" + escape(id) + "\">";
    }

    private void files(CompoundTag s) {
        String boot = s.getString("Boot").isEmpty() ? "startup.cs" : s.getString("Boot"), program = s.getString("Program");
        StringBuilder out = new StringBuilder();
        for (Tag t : s.getList("Files", Tag.TAG_STRING)) {
            String f = escape(t.getAsString());
            out.append("<div class=\"file\"><div class=\"nm\">").append(f).append("</div>")
                    .append("<div class=\"btn").append(f.equals(escape(program)) ? " on" : "").append("\" onclick=\"act:start:").append(f).append("\">").append(say(CompressText.OS_START)).append("</div>")
                    .append("<div class=\"btn\" onclick=\"act:edit:").append(f).append("\">").append(say(CompressText.OS_EDIT)).append("</div>")
                    .append("<div class=\"btn").append(f.equals(escape(boot)) ? " on" : "").append("\" onclick=\"act:boot:").append(f).append("\">").append(say(CompressText.OS_BOOT)).append("</div></div>");
        }
        html("p-list", out.isEmpty() ? "<div class=\"dim\">" + say(CompressText.OS_NO_FILES) + "</div>" : out.toString());
    }

    // ---- 端末

    void log(List<String> lines) {
        StringBuilder out = new StringBuilder();
        for (String l : lines) for (String one : l.split("\n", -1)) out.append("<div>").append(colored(one)).append("</div>");
        if (!changed("t-log", "html", out.toString()) || !(find.apply("t-log") instanceof HTMLElement e)) return;
        e.setInnerHTML(out.toString());
        e.setScrollTop(e.getScrollHeight());
    }

    /** {@code §} の色を、CSS の色にする。 */
    static String colored(String line) {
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

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String number(long n) {
        return String.format(java.util.Locale.ROOT, "%,d", n);
    }
}
