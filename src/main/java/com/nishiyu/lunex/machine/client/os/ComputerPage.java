package com.nishiyu.lunex.machine.client.os;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.compress.CompressBench;
import com.nishiyu.lunex.machine.compress.CompressText;
import io.github.bulixengine.web.Element;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.function.Function;

/**
 * コンピューターの OS の頁（DESIGN_PLAN.md C7）。骨組みの HTML と、届いた内容の映し方だけを持つ（操作は {@link ComputerScreen}）。
 *
 * <p>頁は画面いっぱいで、背景は透明。その中の 1 つの箱がモニターになる。大きさは画面の 66 %。小さい画面では、文字が読めるように 680×400 まで広げる。
 * シミュレーションのタブの間は、細くして左の端に寄せる（枠はコンピューターの真後ろにあり、中央や 66 % の幅のままでは、動く機械が隠れる）。
 */
final class ComputerPage extends OsPage {

    enum Tab {
        TERMINAL(CompressText.OS_TERMINAL, "lunex:computer"), FILES(CompressText.OS_FILES, "minecraft:writable_book"),
        SIMULATION(CompressText.OS_SIMULATION, "lunex:probe_block"), SETTINGS(CompressText.OS_SETTINGS, "minecraft:comparator");

        final CompressText title;
        final String icon;

        Tab(CompressText title, String icon) {
            this.title = title;
            this.icon = icon;
        }
    }

    ComputerPage(Function<String, Element> find) {
        super(find);
    }

    // ==========================================
    // 骨組み
    // ==========================================

    private static final String OWN = """
            #room { width: 100%; height: 100%; display: flex; flex-direction: row; align-items: center; justify-content: center; }
            #monitor { width: max(66%, min(calc(100% - 24px), 680px)); height: max(66%, min(calc(100% - 24px), 400px)); display: flex; flex-direction: column; overflow: hidden; background: #101824; border: 6px solid #05080d; border-radius: 12px; box-shadow: 0 0 0 1px #35506e, 0 10px 30px rgba(0, 0, 0, 0.5); }
            #room.side { justify-content: flex-start; }
            #room.side #monitor { width: max(40%, min(calc(100% - 24px), 430px)); margin-left: 12px; }

            #tabs { height: 38px; display: flex; flex-direction: row; align-items: stretch; gap: 2px; padding: 4px 6px 0 6px; background: #0a111b; flex-shrink: 0; }
            .tab { display: flex; flex-direction: row; align-items: center; gap: 6px; padding: 0 12px; border-radius: 6px 6px 0 0; color: #93a9c2; font-size: 13px; cursor: pointer; white-space: nowrap; }
            .tab img { width: 16px; height: 16px; }
            .tab:hover { background: #1c2c40; }
            .tab.on { background: #101824; color: #ffffff; font-weight: bold; }
            #right { flex: 1; min-width: 0; display: flex; flex-direction: row; align-items: center; justify-content: flex-end; gap: 10px; overflow: hidden; }
            #who { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; font-weight: bold; font-size: 13px; }
            #clock { font-size: 13px; color: #93a9c2; }
            .close { width: 30px; height: 26px; border-radius: 4px; text-align: center; line-height: 26px; cursor: pointer; flex-shrink: 0; }
            .close:hover { background: #c2484f; }
            #room.side .tab { padding: 0 9px; }
            #room.side .tab.off div, #room.side #who, #room.side #clock { display: none; }
            .pane { flex: 1; min-height: 0; display: none; flex-direction: column; overflow: hidden; }
            .pane.open { display: flex; }

            .dot.IDLE { background: #59b3ff; }
            .dot.READY { background: #ffcc33; }
            .dot.FAILED { background: #ff4d4d; }
            #c-phase { font-size: 16px; font-weight: bold; }
            #c-none { padding: 20px; color: #93a9c2; }
            #c-all { flex: 1; min-height: 0; display: flex; flex-direction: column; }
            .scroll { flex: 1; min-height: 0; overflow-y: auto; padding: 12px 14px; display: flex; flex-direction: column; gap: 12px; }
            .scroll > div { flex-shrink: 0; }
            #c-text { display: flex; flex-direction: column; gap: 4px; line-height: 1.4; overflow-wrap: anywhere; }
            #c-text.IDLE { color: #ffd866; }
            #c-text.FAILED { color: #ffb3b3; }
            #c-result { color: #ffdf80; font-weight: bold; line-height: 1.4; overflow-wrap: anywhere; }
            .two { display: flex; flex-direction: row; gap: 10px; }
            .two > div { flex: 1; min-width: 0; }
            .amount { display: flex; flex-direction: row; align-items: center; gap: 8px; padding: 3px 0; font-size: 13px; }
            .amount img, .amount .ic { width: 22px; height: 22px; line-height: 22px; font-size: 10px; flex-shrink: 0; }
            .box { background: #17263a; border: 1px solid #2f4760; border-radius: 6px; padding: 10px; display: flex; flex-direction: column; gap: 8px; }
            .box input { width: 100%; }
            .btn.off { background: #1b2735; border-color: #2c3e52; color: #71859b; }
            #c-compress.ready { background: #b07d12; border-color: #ffcc33; color: #ffffff; }
            .port { background: #17263a; border: 1px solid #2f4760; border-radius: 6px; padding: 8px 10px; margin-bottom: 8px; display: flex; flex-direction: column; gap: 6px; font-size: 13px; }
            .btn.small { min-height: 24px; padding: 2px 9px; }
            .btn.in { background: #1f5a7a; border-color: #4dd9ff; }
            .btn.out { background: #7a4a12; border-color: #ff9926; }
            .past { display: flex; flex-direction: row; gap: 8px; padding: 5px 0; border-top: 1px solid #22334a; font-size: 13px; line-height: 1.4; }
            .past .dim { flex-shrink: 0; width: 82px; padding-top: 1px; }
            .past div { overflow-wrap: anywhere; min-width: 0; }
            .past.FAILED { color: #ffb3b3; }
            .past.EXACT, .past.MEAN { color: #ffdf80; }
            .past.COMPRESSED, .past.RESTORED { color: #9be8b4; }

            @media (min-height: 900px) {
              html, body, input, .nm { font-size: 16px; }
              .btn, .tab, .h, .port, .past, .amount, #who, #clock, #t-log, #t-more, #p-trouble { font-size: 15px; }
              .dim, .tools .btn, .tools input { font-size: 13px; }
              #tabs { height: 44px; }
              .past .dim { width: 96px; }
            }
            """;

    private static final String SIMULATION = """
            <div id="c-none" class="hidden">{OS_NO_SIMULATION}</div>
            <div id="c-all">
              <div class="status"><div class="dot" id="c-dot"></div><div id="c-phase" class="grow"></div><div class="dim">{SIM_FRAME}</div>
                <div class="btn small" id="c-on" onclick="sim:show">{SIM_ON}</div><div class="btn small" id="c-off" onclick="sim:hide">{SIM_OFF}</div></div>
              <div class="scroll">
                <div id="c-text"></div>
                <div class="row"><div class="btn go grow" id="c-start" onclick="sim:start">{SIM_START}</div><div class="btn go grow" id="c-stop" onclick="sim:stop">{SIM_STOP}</div>
                  <div class="dim">{SIM_SPEED}</div><div class="btn" id="c-slow" onclick="sim:slow">{SIM_NORMAL}</div><div class="btn" id="c-fast" onclick="sim:fast"></div></div>
                <div class="two" id="c-flow"><div><div class="h">{SIM_IN}</div><div id="c-in"></div></div><div><div class="h">{SIM_OUT}</div><div id="c-out"></div></div></div>
                <div class="box"><div id="c-result"></div>
                  <input id="c-name" placeholder="{SIM_NAME}">
                  <div class="row"><div class="btn go grow" id="c-compress" onclick="compress">{SIM_COMPRESS}</div><div class="btn" id="c-undo" onclick="sim:undo">{SIM_UNDO}</div></div>
                  <div class="dim">{SIM_UNDO_HELP}</div></div>
                <div><div class="h">{SIM_PORTS}</div><div id="c-ports"></div></div>
                <div><div class="h">{SIM_HISTORY}</div><div id="c-history"></div></div>
              </div>
            </div>
            """;

    static String html() {
        StringBuilder tabs = new StringBuilder(), panes = new StringBuilder();
        for (Tab t : Tab.values()) {
            tabs.append("<div class=\"tab\" id=\"tab-").append(t).append("\" onclick=\"tab:").append(t).append("\"><img src=\"item:").append(t.icon).append("\"><div>").append(say(t.title)).append("</div></div>");
            panes.append("<div class=\"pane\" id=\"pane-").append(t).append("\">").append(translated(switch (t) {
                case TERMINAL -> TERMINAL;
                case FILES -> FILES;
                case SIMULATION -> SIMULATION;
                case SETTINGS -> SETTINGS + "</div>";
            })).append("</div>");
        }
        return "<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><style>" + STYLE + OWN + "</style></head><body><div id=\"room\"><div id=\"monitor\">"
                + "<div id=\"tabs\">" + tabs + "<div id=\"right\"><div id=\"who\"></div><div id=\"clock\"></div><div class=\"close\" onclick=\"close\">×</div></div></div>"
                + panes + "</div></div></body></html>";
    }

    void tab(Tab now) {
        for (Tab t : Tab.values()) {
            mark("tab-" + t, "on", t == now);
            mark("tab-" + t, "off", t != now);
            mark("pane-" + t, "open", t == now);
        }
        mark("room", "side", now == Tab.SIMULATION);
    }

    // ==========================================
    // 届いた内容
    // ==========================================

    @Override
    public void update(CompoundTag s) {
        text("who", title(s, ModRegistries.COMPUTER.get().getName().getString()));
        common(s);
        boolean can = s.getBoolean("Simulation");
        mark("c-none", "hidden", can);
        mark("c-all", "hidden", !can);
        if (can) simulation(s);
    }

    private void simulation(CompoundTag s) {
        CompressBench.Phase phase = CompressBench.Phase.valueOf(s.getString("Phase"));
        boolean shown = s.getBoolean("Shown"), running = phase == CompressBench.Phase.RUNNING || phase == CompressBench.Phase.READY;
        classes("c-dot", "dot " + (shown ? phase : ""));
        text("c-phase", (!shown ? CompressText.SIM_HIDDEN : switch (phase) {
            case IDLE -> CompressText.SIM_IDLE;
            case RUNNING -> CompressText.SIM_RUNNING;
            case READY -> CompressText.SIM_READY;
            case FAILED -> CompressText.SIM_FAILED;
        }).with());
        mark("c-on", "on", shown);
        mark("c-off", "on", !shown);
        StringBuilder text = new StringBuilder();
        for (Tag t : s.getList("Text", Tag.TAG_STRING)) text.append("<div>").append(escape(CompressText.unpack(t.getAsString()).getString())).append("</div>");
        html("c-text", text.toString());
        classes("c-text", phase.name());
        mark("c-text", "hidden", text.isEmpty());
        mark("c-start", "hidden", running);
        mark("c-stop", "hidden", !running);
        int speed = s.getInt("Speed");
        text("c-fast", CompressText.SIM_FAST.with(s.getInt("Fast")));
        mark("c-slow", "on", speed <= 1);
        mark("c-fast", "on", speed > 1);
        mark("c-flow", "hidden", !running);
        for (String side : new String[]{"In", "Out"}) {
            ListTag list = s.getList(side, Tag.TAG_COMPOUND);
            html(side.equals("In") ? "c-in" : "c-out", amounts(list, "c-" + side), "c-" + side);
            for (int i = 0; i < list.size(); i++) text("c-" + side + i, number(list.getCompound(i).getLong("N")) + " " + list.getCompound(i).getString("Unit"));
        }
        text("c-result", read(s, "Result"));
        mark("c-result", "hidden", s.getString("Result").isEmpty());
        input("c-name", s.getString("MachineName"));
        mark("c-compress", "off", phase != CompressBench.Phase.READY);
        mark("c-compress", "ready", phase == CompressBench.Phase.READY);
        mark("c-undo", "off", running);
        ports(s.getList("Ports", Tag.TAG_COMPOUND), running);
        history(s.getList("History", Tag.TAG_COMPOUND));
    }

    /** 量は、並びが変わらない限り、文字だけを入れ替える。 */
    private static String amounts(ListTag list, String id) {
        if (list.isEmpty()) return "<div class=\"dim\">" + say(CompressText.SIM_NONE) + "</div>";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            out.append("<div class=\"amount\">").append(picture(t)).append("<div class=\"grow\">").append(escape(read(t, "Name"))).append("</div><div id=\"").append(id).append(i).append("\"></div></div>");
        }
        return out.toString();
    }

    private void ports(ListTag list, boolean running) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < list.size(); i++) out.append(port(list.getCompound(i), i, running));
        html("c-ports", out.isEmpty() ? "<div class=\"dim\">" + say(CompressText.SIM_NO_PORTS) + "</div>" : out.toString(), "c-port-");
        for (int i = 0; i < list.size(); i++) if (running) text("c-port-" + i, read(list.getCompound(i), "Text"));
    }

    /** 出入口の 1 行。試運転の間は、見本の代わりに、通った量を出す。 */
    private static String port(CompoundTag t, int i, boolean running) {
        boolean input = t.getBoolean("Input");
        String pos = t.getString("Pos"), side = "<div class=\"btn small " + (input ? "in" : "out") + (running ? " off" : "") + "\" onclick=\"port:mode:" + pos + "\">" + say(input ? CompressText.SIM_INPUT : CompressText.SIM_OUTPUT) + "</div>";
        StringBuilder out = new StringBuilder("<div class=\"port\"><div class=\"row\">" + side + "<div class=\"grow\">" + escape(read(t, "Face")) + "</div><div class=\"dim\">" + escape(t.getString("Where")) + "</div></div>");
        if (running) return out.append("<div id=\"c-port-").append(i).append("\"></div></div>").toString();
        if (!input) return out.append("<div class=\"dim\">").append(say(CompressText.SIM_COLLECTS)).append("</div></div>").toString();
        ListTag samples = t.getList("Samples", Tag.TAG_COMPOUND);
        if (samples.isEmpty()) out.append("<div class=\"dim\">").append(say(CompressText.SIM_SUPPLIES_POWER)).append("</div>");
        for (int j = 0; j < samples.size(); j++) {
            CompoundTag s = samples.getCompound(j);
            String key = pos + " " + escape(s.getString("Id"));
            out.append("<div class=\"amount\">").append(picture(s)).append("<div class=\"grow\">").append(escape(read(s, "Name"))).append("</div>");
            if (s.getString("Kind").equals("ITEM")) out.append("<div>×").append(s.getInt("N")).append("</div>").append(button("less", key, "−")).append(button("add", key, "+"));
            out.append(button("remove", key, "×")).append("</div>");
        }
        return out.append("</div>").toString();
    }

    private static String button(String action, String key, String label) {
        return "<div class=\"btn small\" onclick=\"port:" + action + ":" + key + "\">" + label + "</div>";
    }

    private static final DateTimeFormatter AT = DateTimeFormatter.ofPattern("MM/dd HH:mm").withZone(ZoneId.systemDefault());

    private void history(ListTag list) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            out.append("<div class=\"past ").append(escape(t.getString("Event"))).append("\"><div class=\"dim\">").append(AT.format(Instant.ofEpochMilli(t.getLong("At")))).append("</div><div>").append(escape(read(t, "Text"))).append("</div></div>");
        }
        html("c-history", out.isEmpty() ? "<div class=\"dim\">" + say(CompressText.SIM_NONE) + "</div>" : out.toString());
    }
}
