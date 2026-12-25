package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.script.editor.EditorController;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.edit.BlockDrop;
import com.nishiyu.lunex.script.lang.edit.BlockIndex;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.RootLayout;
import io.github.bulixengine.host.HostInput;
import io.github.bulixengine.host.KeyMods;
import io.github.bulixengine.host.MouseButton;
import io.github.bulixengine.web.DOMRect;
import io.github.bulixengine.web.Element;
import io.github.bulixengine.web.HTMLInputElement;
import io.github.bulixengine.web.HTMLTextAreaElement;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ブロックの面（PI-2。DESIGN_PLAN.md B §8.9）。本物のエンジンの画面なしの View に、マウスとキーを送って確かめる。Web 版のブロックの操作が
 * すべてできること、離したときに起きることが {@link BlockDrop} の判定（PI-0）と同じこと。
 */
class BlockSurfaceTest extends IdePageHarness {

    private static final String DOC = "ws1/a.cs";
    private static final String PROGRAM = format("""
            public class Program : ComputerScript {
                private int count = 0;

                public override void Main() {
                    // はじめ
                    for (int i = 0; i < 10; i++) {
                        if (i > 3 && count == 0) {
                            count += i * 2;
                        }
                    }
                    Console.WriteLine("hello " + count);
                }

                private int Twice(int n) {
                    return n * 2;
                }
            }
            """);

    private static String format(String text) {
        return LunexScript.format(Source.of(text));
    }

    // ==========================================
    // 道具
    // ==========================================

    private EditorController.Document start(String text) {
        store.files.put(DOC, text);
        prefs.mode = IdePage.Mode.BLOCKS;
        open(computer("a.cs"));
        analyzed();
        assertTrue(isVisible("surface"));
        assertFalse(isVisible("code"));
        return doc();
    }

    private EditorController.Document doc() {
        return editor.document(DOC);
    }

    private static <T> T done(EditorController.Document d, CompletableFuture<T> f) {
        assertTrue(f.isDone());
        return f.join();
    }

    /** 書いた範囲が {@code code} の、{@code nth} 番目のブロック（外側が先）。 */
    private BlockView.View view(String code, int nth) {
        String text = doc().text();
        BlockIndex index = new BlockIndex(doc().blocks());
        List<BlockView.View> all = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            BlockView.View v = index.view(i);
            if (v != null && text.substring(v.start(), v.end()).equals(code)) all.add(v);
        }
        assertTrue(all.size() > nth, "ブロックがない: " + code);
        return all.get(nth);
    }

    private Element el(int node) {
        TreeMap<Integer, Element> roots = new TreeMap<>();
        var els = dom().querySelectorAll("#world > .root");
        assertEquals(doc().roots().size(), els.getLength());
        for (var r : doc().roots()) {
            RootLayout.Point at = doc().layout().at(r.key());
            for (int i = 0; i < els.getLength(); i++) {
                Element e = (Element) els.item(i);
                if (e.getStyle().getPropertyValue("left").equals(at.x() + "px") && e.getStyle().getPropertyValue("top").equals(at.y() + "px")) roots.put(r.node(), e);
            }
        }
        assertEquals(doc().roots().size(), roots.size(), "根が文書の座標にない");
        var root = roots.floorEntry(node);
        Element out = root.getValue().querySelector("[data-n=\"" + (node - root.getKey()) + "\"]");
        assertNotNull(out, "描いていない: " + node);
        return out;
    }

    private Element el(String code) {
        return el(view(code, 0).id());
    }

    private Element in(String code, String selector) {
        Element e = el(code).querySelector(selector);
        assertNotNull(e, selector);
        return e;
    }

    /** 札。 */
    private Element badge(String name) {
        var all = dom().querySelectorAll("#world .v");
        for (int i = 0; i < all.getLength(); i++) if (((Element) all.item(i)).getTextContent().equals(name)) return (Element) all.item(i);
        throw new AssertionError("札がない: " + name);
    }

    private Element palette(String find) {
        ((HTMLInputElement) id("find")).setValue("");
        click("find");
        type(find);
        Element item = dom().querySelector("#items [data-p]");
        assertNotNull(item, "パレットにない: " + find);
        return item;
    }

    private static double[] center(Element e) {
        DOMRect r = e.getBoundingClientRect();
        return new double[]{r.getX() + r.getWidth() / 2, r.getY() + r.getHeight() / 2};
    }

    /** つかむ所: ブロックの左の縁。 */
    private static double[] grip(Element e) {
        DOMRect r = e.getBoundingClientRect();
        return e.getClassList().contains("st") ? new double[]{r.getX() + 2, r.getY() + r.getHeight() / 2} : new double[]{r.getX() + 3, r.getY() + r.getHeight() / 2};
    }

    private void press(double[] at) {
        view.input().dispatch(HostInput.pointerMove(at[0], at[1]));
        view.input().dispatch(HostInput.pointerButton(MouseButton.LEFT, true));
        settle();
    }

    private void moveTo(double[] at) {
        frame(60);
        view.input().dispatch(HostInput.pointerMove(at[0], at[1]));
        settle();
    }

    private void release() {
        view.input().dispatch(HostInput.pointerButton(MouseButton.LEFT, false));
        settle();
    }

    private void drag(double[] from, double[] to) {
        press(from);
        moveTo(new double[]{from[0] + 8, from[1] + 3});
        moveTo(to);
        release();
    }

    private void hold(String key, String code, boolean down) {
        int mods = !down ? 0 : key.equals("Shift") ? KeyMods.SHIFT : KeyMods.CONTROL;
        view.input().dispatch(down ? HostInput.keyDown(key, code, mods) : HostInput.keyUp(key, code, mods));
        settle();
    }

    private void doubleClick(double[] at) {
        clickAt(at[0], at[1]);
        clickAt(at[0], at[1]);
    }

    private double[] empty() {
        DOMRect s = id("surface").getBoundingClientRect();
        double[] at = {s.getX() + s.getWidth() - 12, s.getY() + s.getHeight() - 12};
        return at;
    }

    private String message() {
        return textOf("message");
    }

    private void undo() {
        click("undo");
        assertEquals(PROGRAM, doc().text());
    }

    // ==========================================
    // 離したときの動き（PI-2 の終了条件）
    // ==========================================

    /** 面にあるすべてのブロックと札を、すべての接続点・欄へ運び、結果が {@link BlockDrop} の判定と同じことを確かめる。 */
    @Test
    void everyBlockDroppedOnEveryPlaceDoesWhatIsJudged() {
        start(PROGRAM);
        click("labels"); // コードの表示なら、すべての部品が見える
        // 面の全体が見えるように縮める（座標の変換も一緒に確かめる）
        click("zoom-out");
        assertEquals("80%", textOf("zoom"));
        BlockIndex index = new BlockIndex(doc().blocks());
        record Move(String name, double[] from, BlockDrop.Dragged what, boolean statement, int node) {
        }
        record Place(double[] at, BlockDrop.Target target, boolean gap) {
        }
        List<Move> moves = new ArrayList<>();
        List<Place> places = new ArrayList<>();
        for (int i = doc().roots().get(0).node(); i < 400; i++) {
            BlockView.View v = index.view(i);
            if (v != null) {
                Element e = el(i);
                boolean root = e.getParentElement().getClassList().contains("root");
                if (!e.getClassList().contains("lone") && !root) moves.add(new Move(doc().text().substring(v.start(), v.end()), grip(e), new BlockDrop.Existing(i), v.statement(), i));
                for (var row : v.rows()) {
                    for (var part : row) {
                        if (part instanceof BlockView.Slot s && s.child() != null && !s.child().statement() && dom().querySelector("#world") != null) {
                            var root2 = doc().roots().stream().filter(r -> r.node() <= s.child().id()).reduce((a, b) -> b).orElseThrow();
                            Element drawn = el(root2.node()).querySelector("[data-s=\"" + (s.child().id() - root2.node()) + "\"]");
                            if (drawn != null) places.add(new Place(center(drawn.getLastElementChild()), new BlockDrop.Slot(s.child().id()), false));
                        }
                        if (part instanceof BlockView.Body b) {
                            for (int g = 0; g <= b.items().size(); g++) {
                                int owner = Integer.parseInt(b.list().substring(0, b.list().indexOf(':')));
                                var root2 = doc().roots().stream().filter(r -> r.node() <= owner).reduce((x, y) -> y).orElseThrow();
                                Element body = el(root2.node()).querySelector("[data-l=\"" + (owner - root2.node()) + b.list().substring(b.list().indexOf(':')) + "\"]");
                                places.add(new Place(center((Element) body.getChildNodes().item(g * 2)), new BlockDrop.Gap(b.list(), g), true));
                            }
                        }
                    }
                }
            }
            BlockView.Var var = index.var(i);
            if (var != null && !var.kind().equals("function")) moves.add(new Move("札 " + var.name(), center(el(i)), new BlockDrop.Badge(i), false, i));
        }
        assertTrue(moves.size() >= 14 && places.size() >= 18, moves.size() + " x " + places.size());
        int edits = 0;
        int refused = 0;
        for (Move m : moves) {
            for (Place p : places) {
                if (p.gap() != m.statement()) continue; // 式を文の間へ・文を式の欄へは、つながる所として選ばれない（下の試験）
                CompletableFuture<BlockDrop.Outcome> judged = editor.preview(DOC, m.what(), p.target());
                settle();
                BlockDrop.Outcome expected = judged.join();
                drag(m.from(), p.at());
                String what = m.name() + " → " + p.target();
                switch (expected) {
                    case BlockDrop.Edit e -> {
                        assertEquals(e.text(), doc().text(), what);
                        if (!e.text().equals(PROGRAM)) {
                            edits++;
                            undo();
                        }
                    }
                    case BlockDrop.Refuse r -> {
                        assertEquals(PROGRAM, doc().text(), what);
                        assertTrue(message().startsWith(IdeText.blockReason(locale, r.reason(), false)), what + ": " + message());
                        refused++;
                    }
                    default -> fail(what + ": " + expected);
                }
            }
        }
        System.out.println("[IDE] 運んだ組み合わせ: 変わった " + edits + "・拒んだ " + refused);
        assertTrue(edits > 40 && refused > 40, edits + " / " + refused);
    }

    @Test
    void blocksDroppedOnNothingVanishAndRootsMove() {
        EditorController.Document d = start(PROGRAM);
        // 文は消える
        drag(grip(el("Console.WriteLine(\"hello \" + count);")), empty());
        assertFalse(d.text().contains("WriteLine"), d.text());
        assertTrue(message().contains("消しました"), message());
        undo();
        // 式は簡単な値を残して消える
        drag(grip(el("i * 2")), empty());
        assertTrue(d.text().contains("count += 0;"), d.text());
        undo();
        // 根は位置だけが変わる
        RootLayout.Point main = d.layout().at("method:Main()");
        RootLayout.Point before = d.layout().at("method:Twice(int)");
        double[] from = grip(el(d.roots().get(2).node()));
        drag(from, new double[]{from[0] + 300, from[1] - 60});
        assertEquals(new RootLayout.Point(before.x() + 300, before.y() - 60), d.layout().at("method:Twice(int)"));
        assertEquals(main, d.layout().at("method:Main()"));
        assertEquals(PROGRAM, d.text());
        assertFalse(d.isDirty());
        el(d.roots().get(2).node()); // 面もその座標にある
        // ブロックの上でも、文の間でなければ置けるだけ（ローカル関数にしない）
        from = grip(el(d.roots().get(0).node()));
        double[] over = grip(el("Console.WriteLine(\"hello \" + count);"));
        drag(from, new double[]{over[0] + 60, over[1]});
        assertEquals(PROGRAM, d.text());
        // つながらない所で離しても消えない: 式を文の縁へ
        drag(grip(el("n * 2")), new double[]{over[0], over[1]});
        assertEquals(PROGRAM, d.text());
    }

    @Test
    void thePreviewShowsWhatWillHappenAndEscapeCancels() throws Exception {
        EditorController.Document d = start(PROGRAM);
        Element statement = el("Console.WriteLine(\"hello \" + count);");
        press(grip(statement));
        assertFalse(page.wantsEscape(), "押しただけでは運んでいない");
        double[] at = center(in("return n * 2;", ".del"));
        moveTo(new double[]{at[0], at[1] - 8});
        assertTrue(isVisible("ghost"));
        assertTrue(statement.getClassList().contains("away"));
        Element on = dom().querySelector("#world .gap.on");
        assertEquals("0", on.getAttribute("data-i"), "ブロックの上半分なら、その前");
        assertFalse(on.getClassList().contains("no"));
        screenshot("blocks-drag");
        moveTo(new double[]{at[0], at[1] + 9});
        assertEquals("1", dom().querySelector("#world .gap.on").getAttribute("data-i"), "下半分なら、その後");
        moveTo(empty());
        assertEquals("ここで離すと消えます", textOf("ghost-tip"));
        assertNull(dom().querySelector("#world .gap.on"));
        moveTo(center(id("items")));
        assertTrue(id("palette").getClassList().contains("trash"));
        assertTrue(page.wantsEscape());
        key("Escape");
        assertFalse(page.wantsEscape());
        assertFalse(isVisible("ghost"));
        assertFalse(id("palette").getClassList().contains("trash"));
        release();
        assertEquals(PROGRAM, d.text());
        // 型が合わない欄
        press(grip(el("\"hello \" + count")));
        moveTo(center(in("i * 2", ".more")));
        assertTrue(dom().querySelector("#world .slot.on").getClassList().contains("no"));
        assertTrue(textOf("ghost-tip").contains("型が合いません"), textOf("ghost-tip"));
        release();
        assertEquals(PROGRAM, d.text());
        assertTrue(message().contains("型が合いません"), message());
        // 運んでいる間に文字が変わったら、やめる
        press(grip(el("Console.WriteLine(\"hello \" + count);")));
        moveTo(empty());
        editor.edit(DOC, PROGRAM.replace("hello", "bye"));
        analyzed();
        release();
        assertEquals(PROGRAM.replace("hello", "bye"), d.text());
        assertFalse(isVisible("ghost"));
    }

    // ==========================================
    // パレット
    // ==========================================

    @Test
    void paletteBlocksAreAddedToStatementsSlotsAndTheSurface() {
        EditorController.Document d = start(PROGRAM);
        drag(center(palette("くり返しを抜ける")), center(in("if (i > 3 && count == 0) {\n                count += i * 2;\n            }", ".gap")));
        assertTrue(d.text().contains("{\n                break;\n                count += i * 2;"), d.text() + message());
        undo();
        // 何もない所: 文は足さず、メソッドは新しい根になる
        drag(center(palette("くり返しを抜ける")), empty());
        assertEquals(PROGRAM, d.text());
        double[] to = empty();
        double[] from = center(palette("関数を作る"));
        DOMRect item = dom().querySelector("#items [data-p]").getBoundingClientRect();
        DOMRect s = id("surface").getBoundingClientRect();
        drag(from, to);
        assertEquals(4, d.roots().size(), d.text() + message());
        String added = d.roots().stream().map(r -> r.key()).filter(k -> !List.of("field:count", "method:Main()", "method:Twice(int)").contains(k)).findFirst().orElseThrow();
        assertEquals(to[0] - s.getX() - (from[0] - item.getX()), d.layout().at(added).x(), 1.01);
        assertEquals(to[1] - s.getY() - (from[1] - item.getY()), d.layout().at(added).y(), 1.01);
        undo();
        // コードの名前でも探せる
        assertTrue(palette("console.writeline").getTextContent().contains("記録に"));
        // 式の欄。自作ブロック（[Block] を付けた関数）も並ぶ
        String own = PROGRAM.replace("    private int Twice", "    [Block(\"{n} の 2 倍\")]\n    private int Twice");
        d = start(own);
        assertTrue(palette("Twice").getTextContent().contains("2 倍"));
        drag(center(palette("Twice")), center(in("i * 2", ".more")));
        assertTrue(d.text().matches("(?s).*count \\+= Twice\\(.*\\) \\* 2;.*"), d.text() + message());
    }

    @Test
    void droppingOnThePaletteAndTheCrossAndTheDeleteKeyDelete() {
        EditorController.Document d = start(PROGRAM);
        String without = PROGRAM.replace("        Console.WriteLine(\"hello \" + count);\n", "");
        drag(grip(el("Console.WriteLine(\"hello \" + count);")), center(id("items")));
        assertEquals(without, d.text());
        undo();
        click(in("Console.WriteLine(\"hello \" + count);", ".del"));
        assertEquals(without, d.text());
        undo();
        double[] at = grip(el("Console.WriteLine(\"hello \" + count);"));
        clickAt(at[0], at[1]);
        assertTrue(el("Console.WriteLine(\"hello \" + count);").getClassList().contains("sel"));
        key("Delete");
        assertEquals(without, d.text());
        ctrl("z");
        assertEquals(PROGRAM, d.text(), "面でも Ctrl+Z で戻せる");
        ctrl("y");
        assertEquals(without, d.text());
        undo();
        // 根も消せる
        click(el(d.roots().get(2).node()).querySelector(".del"));
        assertFalse(d.text().contains("Twice"));
    }

    // ==========================================
    // 写す・札
    // ==========================================

    @Test
    void draggingWithControlCopiesAndBadgesAreReferences() {
        EditorController.Document d = start(PROGRAM);
        hold("Control", "ControlLeft", true);
        drag(grip(el("Console.WriteLine(\"hello \" + count);")), center(in("return n * 2;", ".del")));
        assertEquals(2, d.text().split("WriteLine", -1).length - 1, d.text() + message());
        undo();
        hold("Control", "ControlLeft", true);
        drag(grip(el("i * 2")), center(in("i > 3", ".slot:last-child > .more")));
        assertTrue(d.text().contains("i > i * 2 && count == 0") && d.text().contains("count += i * 2;"), d.text() + message());
        hold("Control", "ControlLeft", false);
        undo();
        // 札は名前の参照になる
        drag(center(badge("i")), center(in("i * 2", ".slot:last-child > .more")));
        assertTrue(d.text().contains("count += i * i;"), d.text() + message());
        undo();
        // 範囲の外の欄には置けない
        drag(center(badge("i")), center(in("n * 2", ".more")));
        assertEquals(PROGRAM, d.text());
        assertTrue(message().contains("使えません"), message());
    }

    // ==========================================
    // 小さい窓
    // ==========================================

    @Test
    void choosingFromTheGapAndTheSlotAddsBlocksAndVariables() {
        EditorController.Document d = start(PROGRAM);
        click(in("for (int i = 0; i < 10; i++) {\n            if (i > 3 && count == 0) {\n                count += i * 2;\n            }\n        }", ".gap"));
        assertTrue(isVisible("pop-find"));
        assertEquals("pop-find", dom().getActiveElement().getId());
        type("くり返しの次");
        key("Enter");
        assertFalse(isVisible("pop"));
        assertTrue(d.text().contains("{\n            continue;\n            if"), d.text() + message());
        undo();
        // 欄: その位置で使える変数が先に出る
        click(in("i * 2", ".slot:last-child > .more"));
        List<String> names = new ArrayList<>();
        var rows = dom().querySelectorAll("#pop-list [data-c]");
        for (int i = 0; i < 3; i++) names.add(((Element) rows.item(i)).getTextContent());
        assertTrue(names.get(0).startsWith("Twice : "), names.toString());
        assertEquals(List.of("count : int", "i : int"), names.subList(1, 3));
        type("count");
        click(dom().querySelector("#pop-list [data-c]"));
        assertTrue(d.text().contains("count += i * count;"), d.text() + message());
        undo();
        // 何も当てはまらない・Esc・外を押す
        click(in("i * 2", ".more"));
        type("こんな名前はない");
        assertTrue(textOf("pop-list").contains("当てはまるものがありません"));
        assertTrue(page.wantsEscape());
        key("Escape");
        assertFalse(isVisible("pop"));
        click(in("i * 2", ".more"));
        double[] out = empty();
        clickAt(out[0], out[1]);
        assertFalse(isVisible("pop"));
        assertEquals(PROGRAM, d.text());
    }

    @Test
    void namesValuesAndStatementsAreEditedAsText() throws Exception {
        EditorController.Document d = start(PROGRAM);
        // 値
        doubleClick(center(el("10").querySelector(".nm")));
        assertTrue(isVisible("pop-line"), message());
        screenshot("blocks-edit");
        ctrl("a");
        type("20");
        key("Enter");
        assertTrue(d.text().contains("i < 20;"), d.text() + message());
        assertFalse(isVisible("pop"));
        undo();
        // 式（外を押しても当たる）
        doubleClick(grip(el("i * 2")));
        ctrl("a");
        type("i + 1");
        double[] out = empty();
        clickAt(out[0], out[1]);
        assertTrue(d.text().contains("count += i + 1;"), d.text() + message());
        undo();
        // 文（複数行。Enter は改行、Ctrl+Enter で当てる）
        doubleClick(grip(el("Console.WriteLine(\"hello \" + count);")));
        assertTrue(isVisible("pop-area"));
        ((HTMLTextAreaElement) id("pop-area")).setValue("count = 1;");
        key("Enter", "Enter", KeyMods.CONTROL);
        assertTrue(d.text().contains("        count = 1;\n"), d.text() + message());
        undo();
        // 構文が壊れる文字は拒み、書いた文字は残す。Esc で捨てる
        doubleClick(center(el("10").querySelector(".nm")));
        ctrl("a");
        type("1 +");
        key("Enter");
        assertEquals(PROGRAM, d.text());
        assertTrue(isVisible("pop-line"));
        assertEquals("1 +", ((HTMLInputElement) id("pop-line")).getValue());
        assertEquals("bad", id("message").getClassName(), message());
        page.escape();
        settle();
        assertFalse(isVisible("pop"));
        assertEquals(PROGRAM, d.text());
    }

    @Test
    void doubleClickingABadgeRenamesItEverywhere() {
        EditorController.Document d = start(PROGRAM);
        doubleClick(center(badge("count")));
        ctrl("a");
        type("total");
        key("Enter");
        assertEquals(PROGRAM.replace("count", "total"), d.text(), message());
        undo();
        doubleClick(center(badge("count")));
        ctrl("a");
        type("Twice");
        key("Enter");
        assertEquals(PROGRAM, d.text());
        assertTrue(message().contains("変えられません"), message());
        page.escape();
        settle();
    }

    @Test
    void renamingANameUsedByOtherFilesAsksFirst() {
        store.files.put("ws1/lib/tools.cs", format("public static class Tools {\n    public static int Twice(int n) {\n        return n * 2;\n    }\n}\n"));
        store.files.put(DOC, PROGRAM.replace("Twice(int n)", "Other(int n)").replace("hello \" + count", "hello \" + Tools.Twice(count)"));
        prefs.mode = IdePage.Mode.BLOCKS;
        open(computer("lib/tools.cs"));
        analyzed();
        assertTrue(isVisible("surface"));
        doubleClick(center(badge("Twice")));
        ctrl("a");
        type("Double");
        key("Enter");
        assertTrue(isVisible("banner"), message());
        assertTrue(textOf("banner-text").contains("a.cs"), textOf("banner-text"));
        assertTrue(store.files.get(DOC).contains("Tools.Twice"));
        // 確かめている間に文字が変わったら、行わない（ブロックの番号が別の名前を指す）
        String lib = store.files.get("ws1/lib/tools.cs");
        editor.edit("ws1/lib/tools.cs", lib.replace("public static int Twice", "public static int Other(int m) {\n        return m;\n    }\n\n    public static int Twice"));
        analyzed();
        click("banner-yes");
        assertTrue(message().contains("文字が変わりました"), message());
        assertEquals(lib, store.files.get("ws1/lib/tools.cs"));
        editor.edit("ws1/lib/tools.cs", lib);
        analyzed();
        doubleClick(center(badge("Twice")));
        ctrl("a");
        type("Double");
        key("Enter");
        click("banner-yes");
        assertTrue(store.files.get(DOC).contains("Tools.Double(count)"), store.files.get(DOC) + message());
        assertTrue(store.files.get("ws1/lib/tools.cs").contains("int Double("));
    }

    @Test
    void aRangeOfStatementsBecomesAFunction() {
        EditorController.Document d = start(format("""
                public class Program : ComputerScript {
                    public override void Main() {
                        Console.WriteLine("1");
                        Console.WriteLine("2");
                        Console.WriteLine("3");
                        Console.WriteLine("4");
                    }
                }
                """));
        String text = d.text();
        assertTrue(id("extract").hasAttribute("disabled"));
        double[] at = grip(el("Console.WriteLine(\"2\");"));
        clickAt(at[0], at[1]);
        assertFalse(id("extract").hasAttribute("disabled"));
        hold("Shift", "ShiftLeft", true);
        at = grip(el("Console.WriteLine(\"3\");"));
        clickAt(at[0], at[1]);
        hold("Shift", "ShiftLeft", false);
        assertEquals(2, dom().querySelectorAll("#world .sel").getLength());
        key("Delete");
        assertEquals(text, d.text());
        assertTrue(message().contains("1 つずつ"), message());
        click("extract");
        assertTrue(isVisible("pop-line"));
        ctrl("a");
        type("Middle");
        key("Enter");
        assertTrue(d.text().contains("Console.WriteLine(\"1\");\n        Middle();\n        Console.WriteLine(\"4\");"), d.text() + message());
        assertEquals(2, d.roots().size());
        // はじめの案の名前のままでも切り出せる
        click("undo");
        at = grip(el("Console.WriteLine(\"2\");"));
        clickAt(at[0], at[1]);
        click("extract");
        click("pop-ok");
        assertTrue(d.text().contains("Extracted();"), d.text() + message());
    }

    /** 中のブロックを押しても、それを含む同じ並びの文までが範囲になる。 */
    @Test
    void theRangeReachesTheStatementAroundTheClickedBlock() {
        EditorController.Document d = start(PROGRAM);
        double[] at = grip(el("Console.WriteLine(\"hello \" + count);"));
        clickAt(at[0], at[1]);
        hold("Shift", "ShiftLeft", true);
        at = grip(el("count += i * 2;"));
        clickAt(at[0], at[1]);
        hold("Shift", "ShiftLeft", false);
        var selected = dom().querySelectorAll("#world .sel");
        assertEquals(2, selected.getLength());
        assertTrue(((Element) selected.item(0)).getTextContent().contains("くり返す"));
        assertEquals(PROGRAM, d.text());
    }

    // ==========================================
    // 見せ方
    // ==========================================

    @Test
    void foldingWordsAndCodeAndEnglish() throws Exception {
        EditorController.Document d = start(PROGRAM);
        RootLayout.Point low = d.layout().at("method:Twice(int)");
        click(el(d.roots().get(1).node()).querySelector(".fold"));
        assertTrue(el(d.roots().get(1).node()).getTextContent().contains("ブロック 2 個"));
        assertTrue(d.layout().at("method:Twice(int)").y() < low.y() - 100, "自動の並びなら、畳んだ分だけ詰める");
        click(el(d.roots().get(1).node()).querySelector(".fold"));
        assertEquals(low, d.layout().at("method:Twice(int)"));
        assertTrue(textOf("world").contains("プログラムを始めたとき"));
        click("labels");
        assertTrue(textOf("world").contains("override"), textOf("world"));
        assertFalse(textOf("world").contains("プログラムを始めたとき"));
        assertTrue(palette("console.writeline").getTextContent().startsWith("Console.WriteLine"));
        screenshot("blocks-code");
        // コードの表示でも同じ操作ができる
        drag(grip(el("Console.WriteLine(\"hello \" + count);")), empty());
        assertFalse(d.text().contains("WriteLine"));
        locale = Locale.ENGLISH;
        prefs.blocks.labels = true;
        open(computer("a.cs"));
        analyzed();
        assertEquals("Show as code", textOf("labels"));
        for (int i = 0; i < textOf("world").length(); i++) assertTrue(textOf("world").replace("はじめ", "").chars().noneMatch(c -> c >= 0x3000), textOf("world"));
    }

    @Test
    void theSurfaceIsPannedAndZoomedWithoutChangingPositions() {
        EditorController.Document d = start(PROGRAM);
        RootLayout layout = d.layout();
        DOMRect before = el(d.roots().get(0).node()).getBoundingClientRect();
        double[] from = empty();
        from[0] -= 150;
        drag(from, new double[]{from[0] + 100, from[1] - 40});
        DOMRect after = el(d.roots().get(0).node()).getBoundingClientRect();
        assertEquals(before.getX() + 100, after.getX(), 0.6);
        assertEquals(before.getY() - 40, after.getY(), 0.6);
        view.input().dispatch(HostInput.wheel(0, -1));
        settle();
        double wheeled = el(d.roots().get(0).node()).getBoundingClientRect().getY();
        assertNotEquals(after.getY(), wheeled, 1);
        // Ctrl+ホイールは、ポインタの下を動かさずに拡大する
        double[] at = center(el("n * 2"));
        view.input().dispatch(HostInput.pointerMove(at[0], at[1]));
        hold("Control", "ControlLeft", true);
        view.input().dispatch(HostInput.wheel(0, 1));
        settle();
        view.input().dispatch(HostInput.wheel(0, 1));
        settle();
        hold("Control", "ControlLeft", false);
        assertNotEquals("100%", textOf("zoom"));
        double[] zoomed = center(el("n * 2"));
        assertEquals(at[0], zoomed[0], 2);
        assertEquals(at[1], zoomed[1], 2);
        assertEquals(layout, d.layout());
        // 拡大した面でも、根はポインタについて動く
        double scale = Double.parseDouble(textOf("zoom").replace("%", "")) / 100;
        double[] grip = grip(el(d.roots().get(2).node()));
        RootLayout.Point old = d.layout().at("method:Twice(int)");
        drag(grip, new double[]{grip[0] + 60, grip[1] - 30});
        assertEquals(old.x() + 60 / scale, d.layout().at("method:Twice(int)").x(), 1.5);
        assertEquals(old.y() - 30 / scale, d.layout().at("method:Twice(int)").y(), 1.5);
        click("zoom");
        assertEquals("100%", textOf("zoom"));
        click("tidy");
        assertEquals(layout, d.layout());
    }

    /** 描いた高さで並べるので、根は重ならない。 */
    @Test
    void rootsDoNotOverlap() {
        StringBuilder sb = new StringBuilder("public class Program : ComputerScript {\n");
        for (int i = 0; i < 6; i++) sb.append("    // 説明 ").append(i).append("\n    void M").append(i).append("(int a) {\n").append("        // あ\n        Console.WriteLine(a);\n".repeat(i * 3 + 1)).append("    }\n");
        EditorController.Document d = start(format(sb + "    public override void Main() {\n    }\n}\n"));
        assertApart(d);
        // 利用者が置いた後は、置いた根を動かさず、左の列だけをずらす
        double[] grip = grip(el(d.roots().get(0).node()));
        drag(grip, new double[]{grip[0] + 330, grip[1] + 20});
        RootLayout.Point placed = d.layout().at("method:M0(int)");
        assertEquals(new RootLayout.Point(RootLayout.LEFT + 330, RootLayout.TOP + 20), placed);
        editor.edit(DOC, d.text().replaceFirst("void M1\\(int a\\) \\{\n", "void M1(int a) {\n" + "        Console.WriteLine(1);\n".repeat(12)));
        analyzed();
        assertEquals(placed, d.layout().at("method:M0(int)"));
        assertApart(d);
    }

    private void assertApart(EditorController.Document d) {
        frame(16);
        for (var a : d.roots()) {
            for (var b : d.roots()) {
                if (a.node() >= b.node()) continue;
                DOMRect x = el(a.node()).getBoundingClientRect();
                DOMRect y = el(b.node()).getBoundingClientRect();
                assertFalse(x.getX() < y.getX() + y.getWidth() && y.getX() < x.getX() + x.getWidth() && x.getY() < y.getY() + y.getHeight() && y.getY() < x.getY() + x.getHeight(),
                        a.key() + " と " + b.key() + " が重なる");
            }
        }
    }

    // ==========================================
    // 文字と並べる
    // ==========================================

    @Test
    void theTextAndTheBlocksFollowEachOther() throws Exception {
        EditorController.Document d = start(PROGRAM);
        click("mode-both");
        assertTrue(isVisible("code") && isVisible("surface"));
        assertEquals("code", dom().getActiveElement().getId());
        // 文字 → ブロック
        key("End", "End", KeyMods.CONTROL);
        for (int i = 0; i < 3; i++) key("ArrowUp");
        key("End");
        key("ArrowLeft");
        key("Backspace");
        type("3");
        assertEquals(PROGRAM.replace("return n * 2;", "return n * 3;"), text());
        analyzed();
        assertTrue(el("n * 3").getTextContent().contains("3"));
        // 打っている間は操作できず、解析が終わると戻る
        key("End", "End", KeyMods.CONTROL);
        type("//x");
        clickAt(center(el("n * 3"))[0], center(el("n * 3"))[1]);
        assertTrue(message().contains("文字が変わりました"), message());
        analyzed();
        // 構文が壊れたら、最後の正しい内容を見せて操作を止める
        click("code");
        key("End", "End", KeyMods.CONTROL);
        type("\n}");
        analyzed();
        assertTrue(isVisible("note"));
        assertTrue(id("surface").getClassList().contains("stale"));
        String broken = d.text();
        screenshot("blocks-broken");
        drag(center(palette("くり返しを抜ける")), center(in("return n * 3;", ".del")));
        assertEquals(broken, d.text());
        key("z", "KeyZ", KeyMods.CONTROL);
        click("undo");
        click("undo");
        click("undo");
        settle();
        // ブロック → 文字
        click("mode-text");
        click("mode-both");
        assertFalse(isVisible("note"));
        double[] at = grip(el("Console.WriteLine(\"hello \" + count);"));
        clickAt(at[0], at[1]);
        key("Delete");
        assertFalse(d.text().contains("WriteLine"), message());
        assertEquals(CodeEditor.normalize(d.text()), visible());
        ctrl("s");
        assertEquals(d.text(), store.files.get(DOC));
    }

    @Test
    void problemsAreShownOnTheBlocks() throws Exception {
        EditorController.Document d = start(PROGRAM.replace("return n * 2;", "return n * nothing;").replace("override void Main", "override void Main").replace("private int count = 0;", "private int count = \"x\";"));
        assertEquals(2, d.diagnostics().size());
        Element bad = el("nothing");
        assertTrue(bad.getClassList().contains("err"), bad.getOuterHTML());
        screenshot("blocks-problems");
        click(bad);
        assertEquals("bad", id("message").getClassName());
        assertTrue(message().contains("nothing"), message());
        // 一覧から、そのブロックへ動く
        double[] from = empty();
        drag(from, new double[]{from[0], from[1] - 380});
        click(dom().querySelector("#problems [data-mark=\"1\"]"));
        assertTrue(el("nothing").getClassList().contains("sel"));
        DOMRect r = el("nothing").getBoundingClientRect();
        DOMRect s = id("surface").getBoundingClientRect();
        assertTrue(r.getY() >= s.getY() && r.getY() + r.getHeight() <= s.getY() + s.getHeight() && r.getX() >= s.getX(), r.getY() + "");
        // ブロックに出せない誤りは、文字を並べて見せる
        editor.edit(DOC, d.text() + "}");
        analyzed();
        click(dom().querySelector("#problems [data-mark=\"0\"]"));
        assertTrue(isVisible("code") && isVisible("surface"));
        assertEquals("code", dom().getActiveElement().getId());
        // 直れば消える
        editor.edit(DOC, PROGRAM);
        analyzed();
        assertNull(dom().querySelector("#world .err"));
        assertNull(dom().querySelector("#world .dg"));
    }

    /** 言葉の表示で見えない部品の誤りは、それを含む見えているブロックに付ける。 */
    @Test
    void problemsOfHiddenPartsGoToTheBlockAroundThem() {
        EditorController.Document d = start(PROGRAM.replace("public override void Main()", "private override void Main()"));
        assertFalse(d.diagnostics().isEmpty());
        Element main = el(d.roots().get(1).node());
        assertTrue(main.getTextContent().contains("プログラムを始めたとき"), main.getTextContent());
        assertTrue(main.getClassList().contains("err"), d.diagnostics().toString());
        click(dom().querySelector("#problems [data-mark=\"0\"]"));
        assertTrue(main.getClassList().contains("sel"));
        assertFalse(isVisible("code"));
    }

    @Test
    void otherFilesAreTextAndTheChoiceIsKept() {
        store.files.put("ws1/note.txt", "あ");
        EditorController.Document d = start(PROGRAM);
        clickFile("note.txt");
        assertTrue(isVisible("code"));
        assertFalse(isVisible("surface"));
        assertFalse(isVisible("modes"));
        clickFile("a.cs");
        assertTrue(isVisible("surface"), "見せ方は残る");
        assertNotNull(dom().querySelector("#world .root"));
        open(computer("a.cs"));
        assertTrue(isVisible("surface"), "画面を開き直しても残る");
        assertNotSame(d, doc());
    }

    // ==========================================
    // 大きいファイル
    // ==========================================

    @Test
    void aBigProgramStaysResponsive() {
        StringBuilder sb = new StringBuilder("public class Program : ComputerScript {\n    int count = 0;\n    public override void Main() {\n    }\n");
        for (int i = 0; i < 60; i++) sb.append("    void M").append(i).append("(int a) {\n").append("        count += a * 2;\n        Console.WriteLine(\"n\" + count);\n".repeat(6)).append("    }\n");
        EditorController.Document d = start(format(sb + "}\n"));
        System.gc();
        List<Double> drops = new ArrayList<>();
        List<Double> moves = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            double[] from = grip(el(d.roots().get(2).node()).querySelector(".st .slot") != null ? el(d.roots().get(2).node()).querySelector(".body > .st") : null);
            press(from);
            for (int k = 1; k <= 10; k++) {
                long t = System.nanoTime();
                moveTo(new double[]{from[0] + 200 + k * 3, from[1] + (k % 2 == 0 ? 30 : 60)});
                moves.add((System.nanoTime() - t) / 1e6);
            }
            moveTo(empty());
            long t = System.nanoTime();
            release();
            drops.add((System.nanoTime() - t) / 1e6);
        }
        moves.sort(null);
        drops.sort(null);
        System.out.printf(Locale.ROOT, "[IDE] %d 行・根 %d: 運んでいる間 中央値 %.1f ms・最大 %.1f ms、離してから 中央値 %.1f ms・最大 %.1f ms%n", d.text().split("\n").length, d.roots().size(),
                moves.get(moves.size() / 2), moves.get(moves.size() - 1), drops.get(drops.size() / 2), drops.get(drops.size() - 1));
        assertTrue(moves.get(moves.size() / 2) < 60, "運んでいる間 " + moves);
        assertTrue(drops.get(drops.size() / 2) < 1000, "離した後 " + drops);
        assertEquals(Set.of(DOC), Set.copyOf(store.files.keySet()));
    }
}
