package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.editor.EditorController;
import com.nishiyu.lunex.script.editor.EditorDrafts;
import com.nishiyu.lunex.script.editor.EditorEngine;
import com.nishiyu.lunex.script.editor.EditorSession;
import com.nishiyu.lunex.script.editor.MemoryStore;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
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
import io.github.bulixengine.web.Node;
import org.junit.jupiter.api.AfterEach;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/** 本物のエンジンの画面なしの View に IDE の頁を載せ、キー・文字・マウスを送る（{@link IdePageTest}・{@link BlockSurfaceTest}）。 */
abstract class IdePageHarness {

    static final EditorEngine ENGINE = new EditorEngine(ScriptLedger::fromRegistries);
    static final int W = 1000;
    static final int H = 640;

    final MemoryStore store = new MemoryStore();
    final EditorDrafts drafts = new EditorDrafts();
    final ArrayDeque<Runnable> work = new ArrayDeque<>();
    final ArrayDeque<Runnable> logic = new ArrayDeque<>();
    final ArrayDeque<Runnable> after = new ArrayDeque<>();
    final List<String> shellCalls = new ArrayList<>();
    Locale locale = Locale.JAPANESE;
    final IdePage.Prefs prefs = new IdePage.Prefs();
    long now = 1000;
    String clipboard = "";
    boolean browser = true;
    /** 頁の終わりに足す CSS（{@link #open} の前に決める）。 */
    String css = "";
    View view;
    IdeUi ui;
    IdePage page;
    EditorController editor;

    @AfterEach
    void closeView() {
        if (view != null) view.close();
    }

    static IdeTarget computer(String file) {
        return new IdeTarget(EditorSession.Kind.COMPUTER, "computer_ws1", "ws1", file, Set.of(), Set.of());
    }

    static IdeTarget mob(String file) {
        return new IdeTarget(EditorSession.Kind.ENTITY, "biomob_7", "biomob_1", file, Set.of(), Set.of());
    }

    void open(IdeTarget target) {
        if (view != null) view.close();
        view = BulixEngine.html(IdePage.html().replace("</style>", css + "</style>")).size(W, H).manualTime().build();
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
            public void setWide(boolean on) {
                shellCalls.add("wide " + on);
            }

            @Override
            public void close() {
                shellCalls.add("close");
            }
        }, prefs, false, locale);
        ui.now(page::start);
        settle();
    }

    /** 作業と論理のスレッドを、することがなくなるまで動かす（時計は進めない）。 */
    void settle() {
        while (true) {
            Runnable r = work.poll();
            if (r == null) r = logic.poll();
            if (r == null) r = after.poll();
            if (r == null) break;
            r.run();
        }
        frame(16);
    }

    void frame(long ms) {
        now += ms;
        view.frame(now, false);
    }

    /** 入力が止まった後の解析まで進める。 */
    void analyzed() {
        frame(EditorController.ANALYZE_DELAY_MS + 10);
        settle();
    }

    void await(BooleanSupplier done) throws InterruptedException {
        long end = System.nanoTime() + 10_000_000_000L; // 応答の期限は本物の時計
        while (!done.getAsBoolean() && System.nanoTime() < end) {
            settle();
            Thread.sleep(5);
        }
        assertTrue(done.getAsBoolean(), "待っても終わらない");
    }

    Document dom() {
        return view.window().getDocument();
    }

    Element id(String id) {
        return dom().getElementById(id);
    }

    String textOf(String id) {
        return id(id).getTextContent();
    }

    boolean isVisible(String id) {
        for (Element e = id(id); e != null; e = e.getParentElement()) if (e.getClassList().contains("hidden")) return false;
        return true;
    }

    void click(Element e) {
        frame(16);
        DOMRect r = e.getBoundingClientRect();
        assertTrue(r.getWidth() > 0 && r.getHeight() > 0, "見えない要素は押せない: " + e.getOuterHTML());
        clickAt(r.getX() + r.getWidth() / 2, r.getY() + r.getHeight() / 2);
    }

    void clickAt(double x, double y) {
        view.input().dispatch(HostInput.pointerMove(x, y));
        view.input().dispatch(HostInput.pointerButton(MouseButton.LEFT, true));
        view.input().dispatch(HostInput.pointerButton(MouseButton.LEFT, false));
        settle();
    }

    void click(String id) {
        click(id(id));
    }

    void clickFile(String path) {
        click(dom().querySelector("#files [data-path=\"" + path + "\"]"));
    }

    void type(String text) {
        text.codePoints().forEach(c -> { // Minecraft は 1 文字ずつ渡し、改行はキーで来る
            if (c == '\n') view.input().dispatch(HostInput.keyDown("Enter", "Enter", 0));
            else view.input().dispatch(HostInput.text(Character.toString(c)));
        });
        settle();
    }

    void key(String key, String code, int mods) {
        view.input().dispatch(HostInput.keyDown(key, code, mods));
        view.input().dispatch(HostInput.keyUp(key, code, mods));
        settle();
    }

    void key(String key) {
        key(key, key, 0);
    }

    void ctrl(String letter) {
        key(letter, "Key" + letter.toUpperCase(Locale.ROOT), KeyMods.CONTROL);
    }

    /** 文書のすべてを {@code text} に打ち直す（自動の字下げが入らないように、行ごとに空白を消してから打つ）。 */
    void retype(String text) {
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
    String visible() {
        StringBuilder sb = new StringBuilder();
        for (Node n = id("code").getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n != id("code").getFirstChild()) sb.append('\n');
            sb.append(n.getTextContent());
        }
        return sb.toString();
    }

    /** 見えている文字と文書の文字が同じことを確かめて、返す。 */
    String text() {
        String docId = docId();
        assertEquals(CodeEditor.normalize(editor.document(docId).text()), visible(), "見えている文字と文書が違う");
        int lines = visible().split("\n", -1).length;
        assertEquals(lines, textOf("gutter").split("\n").length, "行番号");
        return editor.document(docId).text();
    }

    String docId() {
        Element on = dom().querySelector("#files .on");
        String ws = dom().querySelector("#places .on") == null ? "ws1" : dom().querySelector("#places .on").getAttribute("data-workspace");
        return ws + "/" + on.getAttribute("data-path");
    }

    static String program(String body) {
        return LunexScript.format(Source.of("public class Program : ComputerScript {\npublic override void Main() {\n" + body + "\n}\n}\n"));
    }

    static final String HELLO = program("Console.WriteLine(\"hello\");");

    void screenshot(String name) throws Exception {
        Path dir = Path.of("ide-screens");
        Files.createDirectories(dir);
        view.frame(now += 16, true);
        view.writePng(dir.resolve(name + ".png"));
        assertTrue(Files.size(dir.resolve(name + ".png")) > 1000);
        System.out.println("[IDE] " + dir.resolve(name + ".png").toAbsolutePath() + " " + ProgramFiles.revision(name).substring(0, 4));
    }
}
