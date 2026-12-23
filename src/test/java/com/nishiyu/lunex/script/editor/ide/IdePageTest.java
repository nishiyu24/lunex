package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.editor.EditorController;
import com.nishiyu.lunex.script.editor.EditorDrafts;
import com.nishiyu.lunex.script.editor.EditorEngine;
import com.nishiyu.lunex.script.editor.EditorSession;
import com.nishiyu.lunex.script.editor.MemoryStore;
import com.nishiyu.lunex.script.editor.ScriptEditorService;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.edit.RootLayout;
import io.github.bulixengine.host.BulixEngine;
import io.github.bulixengine.platform.window.Clipboard;
import io.github.bulixengine.host.HostInput;
import io.github.bulixengine.host.KeyMods;
import io.github.bulixengine.host.MouseButton;
import io.github.bulixengine.host.View;
import io.github.bulixengine.web.DOMRect;
import io.github.bulixengine.web.Document;
import io.github.bulixengine.web.Element;
import io.github.bulixengine.web.HTMLInputElement;
import io.github.bulixengine.web.Node;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ゲーム内 IDE の頁（PI-1。DESIGN_PLAN.md B §8.8）。本物のエンジン（Enderframe が内包する Bulix）の画面なしの View に、キー・文字・
 * マウスを送って確かめる。4 つのホストで、この頁だけで書いて保存できること、途中の状態（競合・下書き・応答なし）で文字を失わないこと。
 */
class IdePageTest {

    private static final EditorEngine ENGINE = new EditorEngine(ScriptLedger::fromRegistries);
    private static final int W = 1000;
    private static final int H = 640;

    private final MemoryStore store = new MemoryStore();
    private final EditorDrafts drafts = new EditorDrafts();
    private final ArrayDeque<Runnable> work = new ArrayDeque<>();
    private final ArrayDeque<Runnable> logic = new ArrayDeque<>();
    private final ArrayDeque<Runnable> after = new ArrayDeque<>();
    private final List<String> shellCalls = new ArrayList<>();
    private Locale locale = Locale.JAPANESE;
    private long now = 1000;
    private String clipboard = "";
    private boolean browser = true;
    private View view;
    private IdeUi ui;
    private IdePage page;
    private EditorController editor;

    @AfterEach
    void closeView() {
        if (view != null) view.close();
    }

    private static IdeTarget machine(String file) {
        return new IdeTarget(EditorSession.Kind.MACHINE, "machine_ws1", "ws1", file, Set.of(), Set.of());
    }

    private static IdeTarget mob(String file) {
        return new IdeTarget(EditorSession.Kind.ENTITY, "biomob_7", "biomob_1", file, Set.of(), Set.of());
    }

    private void open(IdeTarget target) {
        if (view != null) view.close();
        view = BulixEngine.html(IdePage.html()).size(W, H).manualTime().build();
        view.input().setClipboard(new Clipboard() {
            @Override
            public String get() {
                return clipboard;
            }

            @Override
            public void set(String text) {
                clipboard = text;
            }
        });
        ui = new IdeUi(logic::add, after::add);
        editor = new EditorController(new EditorController.Services(ENGINE, store, drafts, work::add, ui, IdePage.timer(view.window(), ui),
                RootLayout.ESTIMATE, 300), target.session(), "world");
        page = new IdePage(view.window(), ui, editor, target, new IdePage.Shell() {
            @Override
            public boolean openInBrowser(String workspace, String path) {
                shellCalls.add("browser " + workspace + "/" + path);
                return browser;
            }

            @Override
            public void copy(String text) {
                clipboard = text;
            }

            @Override
            public void close() {
                shellCalls.add("close");
            }
        }, locale);
        ui.now(page::start);
        settle();
    }

    /** 作業と論理のスレッドを、することがなくなるまで動かす（時計は進めない）。 */
    private void settle() {
        while (true) {
            Runnable r = work.poll();
            if (r == null) r = logic.poll();
            if (r == null) r = after.poll();
            if (r == null) break;
            r.run();
        }
        frame(16);
    }

    private void frame(long ms) {
        now += ms;
        view.frame(now, false);
    }

    /** 入力が止まった後の解析まで進める。 */
    private void analyzed() {
        frame(EditorController.ANALYZE_DELAY_MS + 10);
        settle();
    }

    private void await(BooleanSupplier done) throws InterruptedException {
        long end = System.nanoTime() + 10_000_000_000L; // 応答の期限は本物の時計
        while (!done.getAsBoolean() && System.nanoTime() < end) {
            settle();
            Thread.sleep(5);
        }
        assertTrue(done.getAsBoolean(), "待っても終わらない");
    }

    private Document dom() {
        return view.window().getDocument();
    }

    private Element id(String id) {
        return dom().getElementById(id);
    }

    private String textOf(String id) {
        return id(id).getTextContent();
    }

    private boolean isVisible(String id) {
        for (Element e = id(id); e != null; e = e.getParentElement()) if (e.getClassList().contains("hidden")) return false;
        return true;
    }

    private void click(Element e) {
        frame(16);
        DOMRect r = e.getBoundingClientRect();
        assertTrue(r.getWidth() > 0 && r.getHeight() > 0, "見えない要素は押せない: " + e.getOuterHTML());
        clickAt(r.getX() + r.getWidth() / 2, r.getY() + r.getHeight() / 2);
    }

    private void clickAt(double x, double y) {
        view.input().dispatch(HostInput.pointerMove(x, y));
        view.input().dispatch(HostInput.pointerButton(MouseButton.LEFT, true));
        view.input().dispatch(HostInput.pointerButton(MouseButton.LEFT, false));
        settle();
    }

    private void click(String id) {
        click(id(id));
    }

    private void clickFile(String path) {
        click(dom().querySelector("#files [data-path=\"" + path + "\"]"));
    }

    private void type(String text) {
        text.codePoints().forEach(c -> { // Minecraft は 1 文字ずつ渡し、改行はキーで来る
            if (c == '\n') view.input().dispatch(HostInput.keyDown("Enter", "Enter", 0));
            else view.input().dispatch(HostInput.text(Character.toString(c)));
        });
        settle();
    }

    private void key(String key, String code, int mods) {
        view.input().dispatch(HostInput.keyDown(key, code, mods));
        view.input().dispatch(HostInput.keyUp(key, code, mods));
        settle();
    }

    private void key(String key) {
        key(key, key, 0);
    }

    private void ctrl(String letter) {
        key(letter, "Key" + letter.toUpperCase(Locale.ROOT), KeyMods.CONTROL);
    }

    /** 文書のすべてを {@code text} に打ち直す（自動の字下げが入らないように、行ごとに空白を消してから打つ）。 */
    private void retype(String text) {
        ctrl("a");
        key("Backspace");
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                key("Enter");
                key("Home");
                key("End", "End", KeyMods.SHIFT);
                key("Delete");
            }
            type(lines[i]);
        }
    }

    /** DOM に見えている文字（行の {@code <div>} をつないだもの）。 */
    private String visible() {
        StringBuilder sb = new StringBuilder();
        for (Node n = id("code").getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n != id("code").getFirstChild()) sb.append('\n');
            sb.append(n.getTextContent());
        }
        return sb.toString();
    }

    /** 見えている文字と文書の文字が同じことを確かめて、返す。 */
    private String text() {
        String docId = docId();
        assertEquals(CodeEditor.normalize(editor.document(docId).text()), visible(), "見えている文字と文書が違う");
        int lines = visible().split("\n", -1).length;
        assertEquals(lines, textOf("gutter").split("\n").length, "行番号");
        return editor.document(docId).text();
    }

    private String docId() {
        Element on = dom().querySelector("#files .on");
        String ws = dom().querySelector("#places .on") == null ? "ws1" : dom().querySelector("#places .on").getAttribute("data-workspace");
        return ws + "/" + on.getAttribute("data-path");
    }

    private static String program(String body) {
        return LunexScript.format(Source.of("public class Program : MachineScript {\npublic override void Main() {\n" + body + "\n}\n}\n"));
    }

    private static final String HELLO = program("Console.WriteLine(\"hello\");");

    // ==========================================
    // 4 つのホストで、この頁だけで書いて保存する（PI-1 の終了条件）
    // ==========================================

    private void create(String name, HostKind host) {
        click("new");
        assertTrue(isVisible("new-form"));
        type(name);
        if (host != null) click(dom().querySelector("#new-kinds [data-host=" + host.name() + "]"));
        click("create");
        if (id("message").getClassName().isEmpty()) assertEquals(textOf("name").startsWith("● "), dom().querySelector("#files .on").getTextContent().startsWith("● "), "一覧の印と上の印");
    }

    private void writeAndSave(String path, String template, String find, String write) {
        assertEquals(template, text(), "ひな形から始まる");
        assertFalse(store.files.containsKey(path));
        retype(template.replace(find, write));
        analyzed();
        assertEquals(List.of(), editor.document(path).diagnostics());
        assertEquals("問題はありません。", textOf("problems"));
        assertTrue(textOf("name").startsWith("● "), "未保存の印");
        ctrl("s");
        assertEquals(LunexScript.format(Source.of(template.replace(find, write))), store.files.get(path));
        assertFalse(textOf("name").startsWith("● "), textOf("message"));
        assertTrue(textOf("message").contains("保存しました"), textOf("message"));
    }

    @Test
    void aMachineProgramIsWrittenAndSaved() {
        open(machine(""));
        assertTrue(isVisible("empty"));
        assertFalse(isVisible("places"), "マシンの置き場所は 1 つ");
        create("door", null);
        assertEquals("マシンのプログラム", textOf("host"));
        writeAndSave("ws1/door.cs", ScriptEditorService.template(HostKind.MACHINE), "\"Hello!\"", "\"こんにちは \" + (1 + 2)");
    }

    @Test
    void aScreenIsWrittenAndSaved() {
        open(machine(""));
        create("panel", HostKind.SCREEN);
        assertEquals("画面", textOf("host"));
        writeAndSave("ws1/panel.cs", ScriptEditorService.template(HostKind.SCREEN), "\"Hello!\"", "\"画面\"");
        open(machine("panel.cs"));
        assertEquals("画面", textOf("host"), "開き直しても、基底のクラスで画面になる");
    }

    @Test
    void aMobProgramAndASharedAiAreWrittenAndSaved() {
        open(mob(""));
        create("pet", null);
        assertEquals("モブのプログラム", textOf("host"));
        writeAndSave("biomob_1/pet.cs", ScriptEditorService.template(HostKind.MOB), "\"Hello!\"", "\"わん\"");

        click(dom().querySelector("#places [data-workspace=lunex_ai]"));
        assertTrue(isVisible("empty"));
        create("Guard", null);
        assertTrue(textOf("message").contains("小文字"), "AI の名前は小文字だけ: " + textOf("message"));
        ((HTMLInputElement) id("new-name")).setValue("");
        click("new-name");
        type("guard");
        click("create");
        assertEquals("AI の定義", textOf("host"));
        writeAndSave("lunex_ai/guard.cs", ScriptEditorService.template(HostKind.AI), "mob.LookAround()", "mob.LookAround()");
        assertEquals(Set.of("biomob_1/pet.cs", "lunex_ai/guard.cs"), store.files.keySet());
    }

    @Test
    void otherTextFilesAndHelperClassesAreSavedToo() {
        open(machine(""));
        create("page.html", null);
        assertEquals("文字", textOf("host"));
        type("<p>あ</p>  ");
        ctrl("s");
        assertEquals("<p>あ</p>  ", store.files.get("ws1/page.html"), "書式化しない");
        create("lib/door_tools.cs", null);
        assertEquals("補助クラス", textOf("host"));
        assertTrue(text().startsWith("public static class DoorTools"), text());
        ctrl("s");
        assertTrue(store.files.containsKey("ws1/lib/door_tools.cs"), textOf("message"));
    }

    // ==========================================
    // 文字の編集
    // ==========================================

    @Test
    void theCodeIsColoredAndTheCaretFollowsClicksAndKeys() {
        store.files.put("ws1/a.cs", HELLO);
        open(machine("a.cs"));
        assertEquals(HELLO, text());
        assertEquals("public", dom().querySelector("#code .k").getTextContent());
        assertEquals("\"hello\"", dom().querySelector("#code .s").getTextContent());
        assertEquals("1 行 1 列", textOf("caret"));
        key("ArrowDown");
        key("End");
        assertEquals("2 行 34 列", textOf("caret"));
        DOMRect line = ((Element) id("code").getChildNodes().item(2)).getBoundingClientRect();
        assertEquals(CodeEditor.LINE_HEIGHT, line.getHeight(), 0.01, "行の高さは CodeEditor と同じ");
        clickAt(line.getX() + 2, line.getY() + 10);
        assertEquals("3 行 1 列", textOf("caret"));
        type("//");
        assertEquals(HELLO.replace("        Console", "//        Console"), text());
        assertEquals("//        Console.WriteLine(\"hello\");", dom().querySelector("#code .c").getTextContent());
        assertEquals("3 行 3 列", textOf("caret"));
    }

    @Test
    void everyKeyboardEditKeepsTheTextAndTheViewTogether() {
        store.files.put("ws1/a.txt", "one\ntwo\n\nfour");
        open(machine("a.txt"));
        key("End");
        key("Enter");
        type("新しい行");
        assertEquals("one\n新しい行\ntwo\n\nfour", text());
        key("Tab");
        assertEquals("one\n新しい行    \ntwo\n\nfour", text());
        assertEquals("code", dom().getActiveElement().getId(), "Tab でフォーカスは移らない");
        key("Backspace");
        key("Home");
        key("Backspace");
        assertEquals("one新しい行   \ntwo\n\nfour", text());
        key("Backspace", "Backspace", KeyMods.CONTROL);
        assertEquals("新しい行   \ntwo\n\nfour", text());
        key("Delete");
        key("Delete", "Delete", KeyMods.CONTROL);
        assertEquals("\ntwo\n\nfour", text());
        key("ArrowDown", "ArrowDown", KeyMods.SHIFT);
        key("ArrowDown", "ArrowDown", KeyMods.SHIFT);
        assertEquals(new CodeEdits.Sel(0, 5), selection());
        key("Tab");
        assertEquals("\n    two\n\nfour", text());
        key("Tab", "Tab", KeyMods.SHIFT);
        assertEquals("\ntwo\n\nfour", text());
        ctrl("a");
        type("x");
        assertEquals("x", text());
        ctrl("a");
        key("Delete");
        assertEquals("", text(), "空にできる");
        type("y");
        assertEquals("y", text());
    }

    private CodeEdits.Sel selection() {
        try {
            var f = IdePage.class.getDeclaredField("code");
            f.setAccessible(true);
            return ((CodeEditor) f.get(page)).selection();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** 実機で見つけた不具合（PI-1）: 矢印でフォーカスが道具の並びのボタンへ移った。描画の間にいくつも届くこともある。 */
    @Test
    void arrowKeysNeverLeaveTheEditor() {
        store.files.put("ws1/a.cs", HELLO);
        for (boolean settled : new boolean[]{true, false}) {
            open(machine("a.cs"));
            int length = editor.document("ws1/a.cs").text().length();
            for (String way : List.of("ArrowRight", "ArrowLeft")) {
                for (int i = 1; i <= length + 2; i++) { // 端を越えても
                    if (settled) key(way);
                    else view.input().dispatch(HostInput.keyDown(way, way, 0));
                    int at = Math.min(i, length);
                    assertEquals(CodeEdits.Sel.at(way.equals("ArrowRight") ? at : length - at), selection(), way + " " + i + " settled=" + settled);
                    assertEquals("code", dom().getActiveElement().getId(), way + " " + i);
                }
            }
        }
        for (String way : List.of("ArrowUp", "ArrowDown", "PageUp", "PageDown", "Home", "End")) {
            for (int i = 0; i < 10; i++) key(way);
            assertEquals("code", dom().getActiveElement().getId(), way);
        }
    }

    @Test
    void movingUpAndDownKeepsTheColumnAcrossShortLines() {
        store.files.put("ws1/a.txt", "abcdef\n\nあいう\nxy\nabcdef");
        open(machine("a.txt"));
        for (int i = 0; i < 4; i++) key("ArrowRight");
        List<String> seen = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            key("ArrowDown");
            seen.add(textOf("caret"));
        }
        assertEquals(List.of("2 行 1 列", "3 行 3 列", "4 行 3 列", "5 行 5 列", "5 行 7 列"), seen, "全角は 2 桁。最後の行の下は行の終わり");
        key("ArrowUp");
        assertEquals("4 行 3 列", textOf("caret"));
        key("Home", "Home", KeyMods.CONTROL);
        key("ArrowRight");
        key("ArrowUp");
        assertEquals("1 行 1 列", textOf("caret"));
    }

    @Test
    void cutCopyAndPasteUseTheClipboard() {
        store.files.put("ws1/a.txt", "one\n\n<b>&three\nfour");
        open(machine("a.txt"));
        key("ArrowDown", "ArrowDown", KeyMods.SHIFT);
        key("ArrowDown", "ArrowDown", KeyMods.SHIFT);
        key("End", "End", KeyMods.SHIFT);
        ctrl("x");
        assertEquals("one\n\n<b>&three", clipboard);
        assertEquals("\nfour", text());
        analyzed(); // 間を置くと、元に戻す操作の別の段になる
        key("End", "End", KeyMods.CONTROL);
        ctrl("v");
        assertEquals("\nfourone\n\n<b>&three", text(), "空行も < も、そのまま戻る");
        analyzed();
        ctrl("a");
        ctrl("c");
        key("End", "End", KeyMods.CONTROL);
        ctrl("v");
        assertEquals("\nfourone\n\n<b>&three\nfourone\n\n<b>&three", text());
        analyzed();
        ctrl("z");
        ctrl("z");
        ctrl("z");
        assertEquals("one\n\n<b>&three\nfour", text());
        ctrl("y");
        assertEquals("\nfour", text());
        key("z", "KeyZ", KeyMods.CONTROL | KeyMods.SHIFT);
        assertNotEquals("\nfour", text(), "Ctrl+Shift+Z もやり直す");
    }

    @Test
    void undoIsAvailableFromTheButtonsAndKeepsTheCaretNearTheChange() {
        store.files.put("ws1/a.cs", HELLO);
        open(machine("a.cs"));
        assertTrue(id("undo").hasAttribute("disabled"));
        key("ArrowDown");
        key("ArrowDown");
        key("End");
        key("Enter");
        type("var x = 1;");
        analyzed();
        click("undo");
        assertEquals(HELLO, text());
        assertEquals("3 行 36 列", textOf("caret"));
        assertFalse(textOf("name").startsWith("● "));
        click("redo");
        assertTrue(text().contains("        var x = 1;"), text());
        assertEquals("code", dom().getActiveElement().getId());
    }

    @Test
    void compositionTextIsTakenFromTheDocumentWhenItEnds() {
        store.files.put("ws1/a.cs", HELLO);
        open(machine("a.cs"));
        key("End");
        view.input().dispatch(new HostInput.CompositionStart());
        view.input().dispatch(new HostInput.CompositionUpdate("にほん", 3));
        settle();
        assertEquals(HELLO, editor.document("ws1/a.cs").text(), "変換中は文書に入れない");
        view.input().dispatch(new HostInput.CompositionEnd("日本"));
        settle();
        assertEquals(HELLO.replaceFirst("\\{", "{日本"), text(), "確定した文字が 1 回だけ入る");
        type("語");
        assertEquals(HELLO.replaceFirst("\\{", "{日本語"), text());

        view.input().dispatch(new HostInput.CompositionStart());
        view.input().dispatch(new HostInput.CompositionUpdate("ごみ", 2));
        view.input().dispatch(new HostInput.CompositionEnd(""));
        settle();
        assertEquals(HELLO.replaceFirst("\\{", "{日本語"), text(), "取り消した変換は残らない");
    }

    @Test
    void theCaretStaysVisibleInALongFile() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 300; i++) sb.append("line ").append(i).append('\n');
        store.files.put("ws1/a.txt", sb + "x".repeat(400));
        open(machine("a.txt"));
        key("End", "End", KeyMods.CONTROL);
        assertCaretVisible();
        key("Home");
        assertCaretVisible();
        assertEquals(0, id("scroll").getScrollLeft(), 0.01);
        key("PageUp");
        assertCaretVisible();
        int up = Integer.parseInt(textOf("caret").split(" ")[0]);
        assertTrue(up < 290 && up > 200, "1 画面ぶん戻る: " + up);
        key("PageDown");
        key("Home", "Home", KeyMods.CONTROL);
        assertEquals("1 行 1 列", textOf("caret"));
        assertEquals(0, id("scroll").getScrollTop(), 0.01);
        for (int i = 0; i < 40; i++) key("ArrowDown");
        assertCaretVisible();
    }

    private void assertCaretVisible() {
        settle();
        var rect = view.input().edit().orElseThrow().caret();
        DOMRect area = id("scroll").getBoundingClientRect();
        String at = rect + " in " + area.getX() + "," + area.getY() + " " + area.getWidth() + "x" + area.getHeight();
        assertTrue(rect.getY() >= area.getY() && rect.getY() + rect.getHeight() <= area.getY() + area.getHeight(), at);
        assertTrue(rect.getX() >= area.getX() && rect.getX() <= area.getX() + area.getWidth(), at);
    }

    @Test
    void windowsLineEndingsAreShownAndMarkedAtTheRightPlace() {
        store.files.put("ws1/a.cs", HELLO.replace("\"hello\"", "nope").replace("\n", "\r\n"));
        open(machine("a.cs"));
        assertEquals("nope", dom().querySelector("#code .err").getTextContent());
        key("ArrowDown");
        type(" ");
        assertFalse(editor.document("ws1/a.cs").text().contains("\r"), "直すと改行がそろう");
        assertEquals("nope", dom().querySelector("#code .err").getTextContent());
    }

    // ==========================================
    // 診断
    // ==========================================

    @Test
    void problemsAreListedAndClickingOneGoesThere() throws Exception {
        store.files.put("ws1/a.cs", program("Console.WriteLine(1);\nint n = \"x\";\nConsole.WriteLine(nope);"));
        open(machine("a.cs"));
        assertEquals(2, dom().querySelectorAll("#problems .row").getLength());
        assertTrue(textOf("problems-head").contains("(2)"));
        Element second = (Element) dom().querySelectorAll("#problems .row").item(1);
        assertTrue(second.getTextContent().contains("5:27"), second.getTextContent());
        click(second);
        assertEquals("5 行 27 列", textOf("caret"));
        assertEquals("code", dom().getActiveElement().getId());

        key("Home", "Home", KeyMods.CONTROL);
        key("Enter"); // 解析の前でも、下線は文字と一緒に動く
        assertEquals("nope", dom().querySelectorAll("#code .err").item(1).getTextContent());
        click((Element) dom().querySelectorAll("#problems .row").item(1));
        assertEquals("6 行 27 列", textOf("caret"));
        key("Delete", "Delete", KeyMods.CONTROL);
        type("n");
        analyzed();
        assertEquals(1, dom().querySelectorAll("#problems .row").getLength(), textOf("problems"));
        screenshot("problems");
    }

    @Test
    void aFileWithErrorsIsNotSavedAndTheCaretGoesToTheFirstOne() {
        store.files.put("ws1/a.cs", HELLO);
        open(machine("a.cs"));
        key("End", "End", KeyMods.CONTROL);
        type("}");
        ctrl("s");
        assertEquals(HELLO, store.files.get("ws1/a.cs"));
        assertTrue(textOf("message").contains("構文の誤り"), textOf("message"));
        assertEquals("bad", id("message").getClassName());
        assertTrue(textOf("name").startsWith("● "));
    }

    // ==========================================
    // 保存先とのずれ・下書き
    // ==========================================

    @Test
    void aConflictAsksBeforeReplacingTheOtherSave() {
        store.files.put("ws1/a.cs", HELLO);
        String theirs = HELLO.replace("hello", "theirs");
        open(machine("a.cs"));
        String mine = HELLO + "// mine\n";
        key("End", "End", KeyMods.CONTROL);
        type("// mine");
        store.files.put("ws1/a.cs", theirs);
        ctrl("s");
        assertTrue(isVisible("banner"));
        assertEquals(theirs, store.files.get("ws1/a.cs"), "確かめるまで上書きしない");
        click("banner-yes");
        assertEquals(mine, store.files.get("ws1/a.cs"));
        assertFalse(isVisible("banner"));

        type("!");
        store.files.put("ws1/a.cs", theirs);
        ctrl("s");
        click("banner-no");
        assertEquals(theirs, text(), "保存されている内容を読む");
        assertFalse(textOf("name").startsWith("● "));
    }

    @Test
    void unsavedTextComesBackAsADraftAndCanBeDiscarded() {
        store.files.put("ws1/a.cs", HELLO);
        store.files.put("ws1/b.cs", HELLO.replace("hello", "b"));
        open(machine("a.cs"));
        type("// draft ");
        String mine = text();
        clickFile("b.cs");
        assertEquals("b.cs", textOf("name"));
        assertTrue(textOf("files").contains("● a.cs"), textOf("files"));
        clickFile("a.cs");
        assertEquals(mine, text(), "開いたままの文書に戻る");
        assertEquals("1 行 10 列", textOf("caret"), "カーソルも戻る");
        assertFalse(isVisible("banner"));

        assertTrue(page.hasUnsaved());
        ui.detach(page::stop); // 画面を閉じる
        settle();
        open(machine("a.cs"));
        assertEquals(mine, text());
        assertTrue(isVisible("banner"));
        click("banner-yes");
        assertEquals(HELLO, text());
        assertFalse(textOf("files").contains("●"));
        assertEquals(HELLO, store.files.get("ws1/a.cs"));
    }

    @Test
    void aSaveThatEndsAfterTheScreenClosedStillCounts() {
        store.files.put("ws1/a.cs", HELLO);
        open(machine("a.cs"));
        type("   // one\n"); // 保存で書式が変わるので、応答を落とすと下書きが残る
        ctrlWithoutSettling("s");
        ui.detach(page::stop);
        while (!after.isEmpty()) after.poll().run(); // 閉じる処理が済んでから、保存の応答が来る
        settle();
        String saved = store.files.get("ws1/a.cs");
        assertTrue(saved.startsWith("// one"), saved);
        open(machine("a.cs"));
        assertFalse(isVisible("banner"), "保存した文字の下書きは残らない");
        assertEquals(saved, text());
        type("// two\n");
        ctrl("s");
        assertFalse(isVisible("banner"), "自分の保存とは競合しない");
        assertTrue(store.files.get("ws1/a.cs").startsWith("// two"));
    }

    private void ctrlWithoutSettling(String letter) {
        view.input().dispatch(HostInput.keyDown(letter, "Key" + letter.toUpperCase(Locale.ROOT), KeyMods.CONTROL));
    }

    @Test
    void anUnansweredSaveIsReportedAndNothingIsLost() throws Exception {
        store.files.put("ws1/a.cs", HELLO);
        open(machine("a.cs"));
        type("// x\n");
        String mine = text();
        store.hang = true;
        ctrl("s");
        await(() -> id("message").getClassName().equals("bad"));
        assertTrue(textOf("message").contains("応答がありません"), textOf("message"));
        assertEquals(mine, text());
        assertTrue(textOf("name").startsWith("● "));
    }

    @Test
    void savingAHelperClassTellsWhichProgramsAreAffected() {
        store.files.put("ws1/lib/Tools.cs", "public static class Tools {\n    public static int Twice(int n) {\n        return n * 2;\n    }\n}\n");
        store.files.put("ws1/a.cs", program("Console.WriteLine(Tools.Twice(2));"));
        open(machine("lib/Tools.cs"));
        for (int i = 0; i < 2; i++) key("ArrowDown");
        key("End");
        key("Backspace");
        key("Backspace");
        type("3;");
        ctrl("s");
        assertTrue(isVisible("banner"), textOf("message"));
        assertTrue(textOf("banner-text").contains("a.cs"), textOf("banner-text"));
        assertFalse(isVisible("banner-no"));
        click("banner-yes");
        assertFalse(isVisible("banner"));
    }

    // ==========================================
    // ファイル
    // ==========================================

    @Test
    void filesAreGroupedAndDeletingAsksFirst() {
        store.files.putAll(java.util.Map.of("ws1/b.cs", HELLO, "ws1/lib/T.cs", "public static class T {\n}\n", "ws1/a.html", "<p>", "ws2/other.cs", HELLO));
        open(machine("b.cs"));
        List<String> rows = new ArrayList<>();
        for (Node n = id("files").getFirstChild(); n != null; n = n.getNextSibling()) rows.add(n.getTextContent());
        assertEquals(List.of("a.html", "b.cs", "lib/", "T.cs"), rows);
        click("delete");
        assertTrue(textOf("banner-text").contains("b.cs"));
        click("banner-no");
        assertTrue(store.files.containsKey("ws1/b.cs"));
        click("delete");
        click("banner-yes");
        assertFalse(store.files.containsKey("ws1/b.cs"));
        assertTrue(isVisible("empty"));
        assertFalse(textOf("files").contains("b.cs"));
    }

    @Test
    void badNamesAreRefusedAndExistingFilesAreOpened() {
        store.files.put("ws1/a.cs", HELLO);
        open(machine(""));
        for (String bad : List.of("../x", "a//b", ".hidden", "")) {
            create(bad, null);
            assertTrue(textOf("message").contains("この名前は使えません"), bad + ": " + textOf("message"));
            click("new-cancel");
        }
        create("a.cs", HostKind.SCREEN);
        assertEquals(HELLO, text(), "ある名前なら、ひな形で上書きしない");
        assertEquals("マシンのプログラム", textOf("host"));
        assertTrue(textOf("message").contains("もうあります"));
    }

    @Test
    void theBrowserOpensOnlySavedFilesAndCloseIsPassedOn() {
        store.files.put("ws1/a.cs", HELLO);
        open(machine("a.cs"));
        type("//\n");
        click("blocks");
        assertEquals(List.of(), shellCalls);
        assertTrue(textOf("message").contains("先に保存"));
        ctrl("s");
        click("blocks");
        click("close");
        assertEquals(List.of("browser ws1/a.cs", "close"), shellCalls);
        assertEquals("", id("message").getClassName());
        browser = false;
        click("blocks");
        assertTrue(textOf("message").contains("enableWebServer"), "設定で止めてあれば、そう伝える");
    }

    @Test
    void theTextsFollowTheLanguage() {
        locale = Locale.ENGLISH;
        store.files.put("ws1/a.cs", program("int n = \"x\";"));
        open(machine("a.cs"));
        assertEquals("Save", textOf("save"));
        assertEquals("Ln 1, Col 1", textOf("caret"));
        for (IdeText t : IdeText.values()) {
            Object[] args = {"A", "B"};
            assertFalse(t.get(Locale.ENGLISH, args).isBlank());
            assertEquals(t.get(Locale.ENGLISH, args).contains("A"), t.get(Locale.JAPANESE, args).contains("A") , t + " の値の数が日英で違う");
        }
    }

    // ==========================================
    // 大きいファイルと見た目
    // ==========================================

    @Test
    void typingInAThousandLinesStaysResponsive() {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < 990; i++) body.append("Console.WriteLine(\"行 ").append(i).append("\");\n");
        store.files.put("ws1/big.cs", program(body.toString()));
        open(machine("big.cs"));
        for (int i = 0; i < 500; i++) view.input().dispatch(HostInput.keyDown("ArrowDown", "ArrowDown", 0));
        key("End");
        long[] times = new long[60];
        for (int i = 0; i < times.length; i++) {
            long t = System.nanoTime();
            view.input().dispatch(HostInput.text(i % 2 == 0 ? "あ" : "a"));
            frame(16);
            times[i] = System.nanoTime() - t;
        }
        text();
        Arrays.sort(times);
        System.out.printf("[IDE] 1000 行で 1 文字: 中央値 %.1f ms・最大 %.1f ms%n", times[30] / 1e6, times[59] / 1e6);
        assertTrue(times[30] < 100_000_000, "1 文字の入力が 0.1 秒を超える"); // 遅い機械でも落ちない緩い上限
    }

    private void screenshot(String name) throws Exception {
        Path dir = Path.of("ide-screens");
        Files.createDirectories(dir);
        view.frame(now += 16, true);
        view.writePng(dir.resolve(name + ".png"));
        assertTrue(Files.size(dir.resolve(name + ".png")) > 1000);
        System.out.println("[IDE] " + dir.resolve(name + ".png").toAbsolutePath() + " " + ProgramFiles.revision(name).substring(0, 4));
    }
}
