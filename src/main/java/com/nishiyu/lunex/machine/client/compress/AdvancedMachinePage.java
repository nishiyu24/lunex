package com.nishiyu.lunex.machine.client.compress;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.client.os.OsPage;
import com.nishiyu.lunex.machine.compress.CompressText;
import com.nishiyu.lunex.machine.compress.ProcessEngine;
import io.github.bulixengine.web.Element;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;

import java.util.function.Function;

/** アドバンスドマシンの OS の頁。骨組みの HTML と、届いた内容の映し方だけを持つ（操作は {@link AdvancedMachineScreen}）。 */
final class AdvancedMachinePage extends OsPage {

    /** 窓の番号 → 題と絵。並びは、机の上の順。 */
    enum App {
        MACHINE(CompressText.OS_MACHINE, "minecraft:blast_furnace"), TERMINAL(CompressText.OS_TERMINAL, "lunex:computer"),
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

    AdvancedMachinePage(Function<String, Element> find) {
        super(find);
    }

    // ==========================================
    // 骨組み
    // ==========================================

    private static final String OWN = """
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

            .dot.NO_MATERIAL, .dot.FULL { background: #f0b040; }
            .dot.STOPPED, .dot.REDSTONE { background: #e0606a; }
            #m-state { font-size: 16px; font-weight: bold; flex-shrink: 0; }
            #m-recipe { flex: 1; min-width: 0; }
            .flow { flex: 1; min-height: 0; display: flex; flex-direction: row; }
            .col { flex: 1; min-width: 0; display: flex; flex-direction: column; padding: 10px 12px; }
            .cards { flex: 1; min-height: 0; overflow-y: auto; display: flex; flex-direction: column; gap: 10px; }
            .mid { width: 224px; flex-shrink: 0; display: flex; flex-direction: column; gap: 10px; padding: 10px 14px; border-left: 1px solid #27394e; border-right: 1px solid #27394e; overflow-y: auto; }
            .meter { position: relative; height: 18px; border-radius: 4px; background: #0b1420; border: 1px solid #2f4760; overflow: hidden; flex-shrink: 0; }
            .fill { position: absolute; left: 0; top: 0; height: 100%; width: 0%; background: #2f6ea8; }
            #m-prog { background: #3fb873; }
            .meter span { position: absolute; left: 0; top: 0; width: 100%; height: 16px; line-height: 16px; text-align: center; font-size: 12px; color: #ffffff; }

            .card { background: #17263a; border: 1px solid #2f4760; border-radius: 6px; padding: 8px 10px; display: flex; flex-direction: column; gap: 7px; flex-shrink: 0; }
            .ch { display: flex; flex-direction: row; align-items: center; gap: 8px; }
            .ch img, .ch .ic { width: 32px; height: 32px; flex-shrink: 0; }
            .cn { flex: 1; min-width: 0; }
            .net { display: flex; flex-direction: column; gap: 3px; flex-shrink: 0; }
            .net .row { gap: 3px; }
            .f { width: 46px; height: 22px; border-radius: 4px; border: 1px solid #33495f; background: #101a27; color: #7f93a9; font-size: 12px; line-height: 20px; text-align: center; cursor: pointer; }
            .f:hover { border-color: #6cb4f5; }
            .f.on { background: #2e7d4f; border-color: #4fbf7c; color: #ffffff; }
            .gap { width: 46px; }

            #task { position: absolute; left: 0; bottom: 0; width: 100%; height: 44px; display: flex; flex-direction: row; align-items: center; gap: 6px; padding: 0 12px; background: rgba(10, 17, 27, 0.92); border-top: 1px solid #27394e; }
            #task .name { font-weight: bold; margin-right: 10px; }
            .tb { display: flex; flex-direction: row; align-items: center; gap: 6px; height: 32px; padding: 0 10px; border-radius: 5px; cursor: pointer; font-size: 13px; }
            .tb img { width: 18px; height: 18px; }
            .tb:hover { background: #233a54; }
            .tb.on { background: #1c2c40; }
            .tb.front { background: #27486b; }
            #clock { font-size: 14px; }
            """;

    static String html() {
        StringBuilder icons = new StringBuilder(), tasks = new StringBuilder();
        for (App a : App.values()) {
            String img = "<img src=\"item:" + a.icon + "\">";
            icons.append("<div class=\"icon\" onclick=\"app:").append(a).append("\">").append(img).append("<div>").append(say(a.title)).append("</div></div>");
            tasks.append("<div class=\"tb\" id=\"tb-").append(a).append("\" onclick=\"app:").append(a).append("\">").append(img).append("<div>").append(say(a.title)).append("</div></div>");
        }
        return "<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><style>" + STYLE + OWN + "</style></head><body><div id=\"desk\">"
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
                + window(App.TERMINAL, TERMINAL)
                + window(App.FILES, FILES)
                + window(App.SETTINGS, SETTINGS + "<div class=\"dim\">{OS_CARRY_HELP}</div></div>")
                + "<div id=\"task\"><div class=\"name\">Lunex</div>" + tasks + "<div class=\"grow\"></div><div class=\"dot\" id=\"k-dot\"></div><div class=\"dim\" id=\"k-state\"></div><div id=\"clock\" style=\"margin-left: 14px\"></div></div>"
                + "</div></body></html>";
    }

    private static String window(App a, String body) {
        return "<div class=\"win\" id=\"" + a.id() + "\"><div class=\"bar\"><div class=\"t\">" + say(a.title) + "</div><div class=\"close\" onclick=\"close:" + a + "\">×</div></div><div class=\"body\">" + translated(body) + "</div></div>";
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

    @Override
    public void update(CompoundTag s) {
        boolean on = s.getBoolean("On");
        String state = s.getString("State"), name = title(s, ModRegistries.ADVANCED_MACHINE.get().getName().getString()), program = s.getString("Program");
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

        common(s);

        classes("k-dot", "dot " + state);
        text("k-state", stateText + (program.isEmpty() ? "" : "  " + CompressText.OS_PROGRAM.with(program).getString()));
    }

    private void slots(CompoundTag s) {
        ListTag slots = s.getList("Slots", Tag.TAG_COMPOUND);
        Direction front = Direction.byName(s.getString("Front"));
        StringBuilder in = new StringBuilder(), out = new StringBuilder();
        for (int i = 0; i < slots.size(); i++) (slots.getCompound(i).getInt("Slot") >= 0 ? in : out).append(card(slots.getCompound(i), i, front));
        html("m-in", in.isEmpty() ? "<div class=\"dim\">" + say(CompressText.OS_NO_MATERIALS) + "</div>" : in.toString(), "c");
        html("m-out", out.toString(), "c");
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
}
