package com.nishiyu.lunex.machine.client.os;

import com.nishiyu.lunex.machine.client.os.ComputerPage.Tab;
import com.nishiyu.lunex.machine.compress.CompressText;
import io.github.bulixengine.host.BulixEngine;
import io.github.bulixengine.host.View;
import io.github.bulixengine.web.DOMRect;
import io.github.bulixengine.web.Element;
import net.minecraft.locale.Language;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.StringDecomposer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** コンピューターの OS の頁を、本物のエンジンの画面なしの View に載せて、大きさ・まわりの空き・文字の大きさと、届いた内容の映し方を確かめる（C7・C12）。 */
class ComputerPageTest {

    private static Language before;
    private View view;
    private ComputerPage page;
    private long now = 1000;

    /** 日本語は、英語より長くなりやすい文も、短くなりやすい文もある。画像を見る人が読めるように、日本語で確かめる。 */
    @BeforeAll
    static void japanese() {
        before = Language.getInstance();
        Map<String, String> texts = Arrays.stream(CompressText.values()).collect(Collectors.toMap(CompressText::key, CompressText::ja));
        Language.inject(new Language() {
            @Override
            public String getOrDefault(String key, String or) {
                return texts.getOrDefault(key, or);
            }

            @Override
            public boolean has(String key) {
                return texts.containsKey(key);
            }

            @Override
            public boolean isDefaultRightToLeft() {
                return false;
            }

            @Override
            public FormattedCharSequence getVisualOrder(FormattedText text) {
                return sink -> text.visit((style, s) -> StringDecomposer.iterateFormatted(s, style, sink) ? Optional.empty() : FormattedText.STOP_ITERATION, Style.EMPTY).isPresent();
            }

            @Override
            public Map<String, String> getLanguageData() {
                return texts;
            }

            @Override
            public Component getComponent(String key) {
                return null;
            }
        });
    }

    @AfterAll
    static void back() {
        Language.inject(before);
    }

    @AfterEach
    void close() {
        if (view != null) view.close();
    }

    private void open(int w, int h) {
        view = BulixEngine.html(ComputerPage.html()).size(w, h).manualTime().build();
        page = new ComputerPage(id -> view.window().getDocument().getElementById(id));
        frame();
    }

    private void frame() {
        view.frame(now += 16, false);
    }

    private Element id(String id) {
        Element e = view.window().getDocument().getElementById(id);
        assertNotNull(e, id);
        return e;
    }

    private DOMRect box(String id) {
        return id(id).getBoundingClientRect();
    }

    private boolean visible(String id) {
        return box(id).getWidth() > 0;
    }

    // ==========================================
    // 見本
    // ==========================================

    private static CompoundTag flow(String id, String kind, String name, long n, String unit) {
        CompoundTag t = new CompoundTag();
        t.putString("Id", id);
        t.putString("Kind", kind);
        t.putString("Name", CompressText.pack(Component.literal(name)));
        t.putString("Unit", unit);
        t.putLong("N", n);
        return t;
    }

    private static ListTag list(CompoundTag... all) {
        ListTag out = new ListTag();
        out.addAll(List.of(all));
        return out;
    }

    private static CompoundTag port(String pos, boolean input, CompoundTag... samples) {
        CompoundTag t = new CompoundTag();
        t.putString("Pos", pos);
        t.putString("Where", "128, 64, -30");
        t.putString("Face", CompressText.pack(Component.literal("北")));
        t.putBoolean("Input", input);
        t.putString("Text", CompressText.pack(Component.literal("砂 12 個")));
        t.put("Samples", list(samples));
        return t;
    }

    private static CompoundTag past(String event, String text) {
        CompoundTag t = new CompoundTag();
        t.putLong("At", 1_766_000_000_000L);
        t.putString("Event", event);
        t.putString("Text", CompressText.pack(Component.literal(text)));
        return t;
    }

    /** 名前もファイルも長めの、よくある内容。 */
    private static CompoundTag state(String phase) {
        CompoundTag s = new CompoundTag();
        s.putString("Name", "粘土の工場 2 号（北の倉庫のとなり）");
        s.putString("Program", "startup.cs");
        s.putString("Boot", "startup.cs");
        s.putString("Trouble", "");
        s.putString("Owner", "Builder");
        s.putString("Address", "192.168.10.24");
        ListTag files = new ListTag();
        for (String f : List.of("startup.cs", "factory/a_rather_long_name_for_the_production_line.cs", "util.cs")) files.add(StringTag.valueOf(f));
        s.put("Files", files);
        s.putBoolean("Simulation", true);
        s.putBoolean("Shown", true);
        s.putString("Phase", phase);
        s.putInt("Speed", 10);
        s.putInt("Fast", 10);
        s.putString("MachineName", "製粉機");
        s.put("Text", CompressText.pack(List.<Component>of(CompressText.PROGRESS_FAST.with(42, 10), CompressText.PRESS_COMPRESS.with())));
        s.putString("Result", phase.equals("READY") ? CompressText.pack(Component.literal("12 秒ごとに、砂 4 個・水 400 mB・8,000 FE から、粘土玉 4 個")) : "");
        s.put("In", list(flow("minecraft:sand", "ITEM", "砂", 1234, "個"), flow("minecraft:water", "FLUID", "水", 123400, "mB"), flow("fe", "POWER", "電力", 9_876_543, "FE")));
        s.put("Out", list(flow("minecraft:clay_ball", "ITEM", "粘土玉", 1234, "個")));
        s.put("Ports", list(port("11", true, flow("minecraft:sand", "ITEM", "砂", 2, "個"), flow("minecraft:water", "FLUID", "水", 1, "mB")), port("12", true), port("13", false)));
        s.put("History", list(past("EXACT", "同じ動きを 3 回見つけました: 12 秒ごとに、砂 4 個から粘土玉 4 個"), past("FAILED", "枠の中のブロックが壊れたので、やめました")));
        return s;
    }

    // ==========================================
    // 大きさと、読みやすさ
    // ==========================================

    @ParameterizedTest
    @CsvSource({"854,480", "1920,1080", "640,360"})
    void theMonitorLeavesTheWorldVisibleAndItsTextFits(int w, int h) throws Exception {
        open(w, h);
        page.update(state("READY"));
        page.log(List.of("§eLunex OS", "> /help", CompressText.line("  ", CompressText.CMD_TRIAL.with("/trial [stop|fast|slow]")), "§c[Error] startup.cs:12 " + "とても長い誤りの文".repeat(12)));
        for (Tab tab : Tab.values()) {
            page.tab(tab);
            frame();
            DOMRect m = box("monitor");
            String where = w + "x" + h + " " + tab + ": " + m.getX() + "," + m.getY() + " " + m.getWidth() + "x" + m.getHeight();
            assertTrue(m.getX() >= 11.5 && m.getY() >= 11.5 && m.getX() + m.getWidth() <= w - 11.5 && m.getY() + m.getHeight() <= h - 11.5, "まわりが空いている " + where);
            if (w >= 1200 && tab != Tab.SIMULATION) assertTrue(Math.abs(m.getWidth() / w - 0.66) < 0.02 && Math.abs(m.getHeight() / h - 0.66) < 0.02, "6〜7 割 " + where);
            if (w == 854) assertTrue(m.getWidth() * m.getHeight() < 0.7 * w * h, "小さい画面でも、3 割は空ける " + where);
            if (tab == Tab.SIMULATION && w >= 854) assertTrue(m.getX() < 20 && m.getX() + m.getWidth() < w * 0.56, "端に寄り、右の半分近くが見える " + where);
            // 見えている文字は、はみ出さず、12 px より小さくない
            List<String> bad = new ArrayList<>();
            for (var node : view.window().getDocument().querySelectorAll("#monitor div, #monitor input")) {
                Element e = (Element) node;
                DOMRect r = e.getBoundingClientRect();
                if (r.getWidth() <= 0 || r.getHeight() <= 0 || e.getChildElementCount() > 0 || e.getTextContent().isBlank()) continue;
                String size = view.window().getComputedStyle(e).getPropertyValue("font-size");
                if (Double.parseDouble(size.replace("px", "")) < 12 && !e.getClassList().contains("ic")) bad.add("小さい " + size + " " + e.getOuterHTML());
                if (r.getX() < m.getX() - 0.5 || r.getX() + r.getWidth() > m.getX() + m.getWidth() + 0.5) bad.add("はみ出す " + r.getX() + "+" + r.getWidth() + " " + e.getOuterHTML());
            }
            assertTrue(bad.isEmpty(), where + "\n" + String.join("\n", bad));
            Path dir = Path.of("os-screens");
            Files.createDirectories(dir);
            view.frame(now += 16, true);
            view.writePng(dir.resolve(tab + "_" + w + "x" + h + ".png"));
        }
        System.out.println("[OS] " + Path.of("os-screens").toAbsolutePath());
    }

    // ==========================================
    // 映し方
    // ==========================================

    @Test
    void onlyTheOpenTabIsShown() {
        open(854, 480);
        for (Tab tab : Tab.values()) {
            page.tab(tab);
            frame();
            for (Tab t : Tab.values()) assertEquals(t == tab, visible("pane-" + t), tab + " のときの " + t);
        }
    }

    @Test
    void thePhaseDecidesWhatCanBePressed() {
        open(854, 480);
        page.tab(Tab.SIMULATION);
        for (String phase : List.of("IDLE", "RUNNING", "READY", "FAILED")) {
            page.update(state(phase));
            frame();
            boolean running = phase.equals("RUNNING") || phase.equals("READY");
            assertTrue(id("c-dot").getClassList().contains(phase), phase);
            assertEquals(running, visible("c-stop"), phase);
            assertEquals(!running, visible("c-start"), phase);
            assertEquals(phase.equals("READY"), id("c-compress").getClassList().contains("ready"), phase);
            assertEquals(running, visible("c-flow"), phase);
            // 試運転の間は、出入口を変えるボタンを出さない
            assertEquals(!running, id("c-ports").getInnerHTML().contains("port:add:11 minecraft:sand"), phase);
        }
        CompoundTag mainframe = state("IDLE");
        mainframe.putBoolean("Simulation", false);
        page.update(mainframe);
        frame();
        assertTrue(visible("c-none") && !visible("c-all"), "組み立てた物では、使えないと出す");
    }

    /** 数が変わるたびに作り直すと、押している途中のボタンが消える。 */
    @Test
    void numbersChangeWithoutRebuildingTheList() {
        open(854, 480);
        page.tab(Tab.SIMULATION);
        CompoundTag s = state("RUNNING");
        page.update(s);
        Element amount = id("c-In0"), text = id("c-port-0");
        assertEquals("1,234 個", amount.getTextContent());
        assertEquals("砂 12 個", text.getTextContent());
        CompoundTag more = s.copy();
        more.getList("In", 10).getCompound(0).putLong("N", 5678);
        page.update(more);
        assertSame(amount, id("c-In0"));
        assertEquals("5,678 個", amount.getTextContent());
        // 並びが変わって作り直しても、前と同じ量が空にならない
        CompoundTag other = more.copy();
        other.getList("In", 10).remove(2);
        page.update(other);
        assertEquals("5,678 個", id("c-In0").getTextContent());
        page.update(state("IDLE"));
        page.update(other);
        assertEquals("砂 12 個", id("c-port-0").getTextContent());
    }

    @Test
    void theTerminalShowsTranslatedLinesAndColorsWithoutRunningMarkup() {
        open(854, 480);
        page.log(List.of("§cError: <img src=x> & \"more\"§r done", CompressText.line("§a", CompressText.FRAME_HIDDEN.with()), "\uE000{broken"));
        Element log = id("t-log");
        assertEquals(3, log.getChildElementCount());
        assertEquals("Error: <img src=x> & \"more\" done", log.getChildren().item(0).getTextContent());
        assertNull(log.querySelector("img"));
        assertEquals(CompressText.FRAME_HIDDEN.ja(), log.getChildren().item(1).getTextContent());
        assertTrue(log.getChildren().item(1).getInnerHTML().contains("#7be08f"));
        assertTrue(log.getChildren().item(2).getTextContent().endsWith("{broken"));
    }
}
