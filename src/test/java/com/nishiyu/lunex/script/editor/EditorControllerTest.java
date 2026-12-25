package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.edit.BlockDrop;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockRoots;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.RootLayout;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ゲーム内 IDE の編集の層（PI-0。DESIGN_PLAN.md B §8.6）。作業・描画のスレッドと時計を手で進めて、解析の予定・古い結果の破棄・
 * 下書き・元に戻す・保存・根の座標の引き継ぎを確かめる。最後に本物のスレッドでも動かす。
 */
class EditorControllerTest {

    private static final EditorEngine ENGINE = new EditorEngine(ScriptLedger::fromRegistries);
    private static final String DOC = "ws1/a.cs";

    /** 手で進めるスレッドと時計。 */
    private static final class Desk {
        final ArrayDeque<Runnable> worker = new ArrayDeque<>();
        final LinkedBlockingQueue<Runnable> ui = new LinkedBlockingQueue<>();
        final List<Object[]> timers = new ArrayList<>(); // {期限, 処理}
        long now;

        Runnable later(Runnable task, long delay) {
            Object[] t = {now + delay, task};
            timers.add(t);
            return () -> timers.remove(t);
        }

        /** 作業と描画のスレッドを、することがなくなるまで動かす。 */
        void settle() {
            while (true) {
                Runnable r = worker.poll();
                if (r == null) r = ui.poll();
                if (r == null) return;
                r.run();
            }
        }

        void advance(long ms) {
            now += ms;
            for (Object[] t : List.copyOf(timers)) {
                if ((long) t[0] <= now && timers.remove(t)) ((Runnable) t[1]).run();
            }
        }
    }

    private final Desk desk = new Desk();
    private final MemoryStore store = new MemoryStore();
    private final EditorDrafts drafts = new EditorDrafts();
    private final List<String> events = new ArrayList<>();
    private EditorController editor = controller("world");

    private EditorController controller(String scope) {
        EditorController c = new EditorController(new EditorController.Services(ENGINE, store, drafts, desk.worker::add,
                desk.ui::add, desk::later, RootLayout.ESTIMATE, 200), new EditorSession(EditorSession.Kind.COMPUTER, "ws1", ""), scope);
        c.setListener((doc, change) -> events.add(change.name()));
        return c;
    }

    private <T> T done(CompletableFuture<T> f) {
        desk.settle();
        assertTrue(f.isDone(), "終わっていない");
        return f.join();
    }

    private EditorController.Document open() {
        EditorController.Opened o = done(editor.open(DOC, ""));
        assertTrue(o.ok(), o.reason());
        assertTrue(o.doc().isCurrent());
        return o.doc();
    }

    private static String program(String members) {
        return com.nishiyu.lunex.script.lang.LunexScript.format(com.nishiyu.lunex.script.lang.Source.of("public class Program : ComputerScript {\n" + members + "\n}\n"));
    }

    private static final String TWO = program("""
            int count = 0;

            public override void Main() {
                Console.WriteLine("a");
                Helper(1);
            }

            void Helper(int n) {
                Console.WriteLine(n);
            }""");

    private static BlockTree tree(EditorController.Document d) {
        assertTrue(d.isCurrent());
        return EditorEngine.tree("a.cs", d.text()); // 同じ文字からは同じ ID
    }

    private static int root(EditorController.Document d, String key) {
        return d.roots().stream().filter(r -> r.key().equals(key)).findFirst().orElseThrow(() -> new AssertionError(key + " in " + d.roots())).node();
    }

    /** ちょうど {@code fragment} と書いたノード。 */
    private static int node(EditorController.Document d, String fragment) {
        BlockTree t = tree(d);
        for (int i = 0; i < t.size(); i++) if (d.text().substring(t.node(i).span().start(), t.node(i).span().end()).equals(fragment)) return i;
        throw new AssertionError(fragment);
    }

    private void place(EditorController.Document d, String key, int x, int y) {
        EditorController.Edited e = done(editor.drop(DOC, new BlockDrop.Existing(root(d, key)), new BlockDrop.Canvas(x, y)));
        assertTrue(e.ok(), e.reason());
        assertFalse(e.changed());
        assertEquals(new RootLayout.Point(x, y), d.layout().at(key));
    }

    private static List<String> keys(EditorController.Document d) {
        return d.roots().stream().map(BlockRoots.Root::key).toList();
    }

    private static void assertPlaced(EditorController.Document d) {
        assertEquals(new java.util.HashSet<>(keys(d)), new java.util.HashSet<>(d.layout().keys()), "座標はすべての根に、根にだけある");
    }

    // ==========================================
    // 解析の予定
    // ==========================================

    @Test
    void typingIsAnalyzedOnceAfterItStopsAndOldResultsAreDropped() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        assertEquals(List.of("ANALYSIS"), events);
        editor.edit(DOC, TWO.replace("\"a\"", "\"ab\""));
        desk.advance(EditorController.ANALYZE_DELAY_MS - 1);
        editor.edit(DOC, TWO.replace("\"a\"", "\"abc\""));
        desk.advance(EditorController.ANALYZE_DELAY_MS - 1);
        assertTrue(desk.worker.isEmpty(), "入力が続く間は解析しない");
        assertFalse(d.isCurrent());
        assertFalse(d.isDiagnosed());
        desk.advance(1);
        assertEquals(1, desk.worker.size(), "まとめて 1 回");
        desk.settle();
        assertTrue(d.isCurrent());

        // 解析の途中で文字が変わった: 結果を捨てる
        editor.edit(DOC, TWO.replace("int count = 0;", "int count = \"x\";"));
        desk.advance(EditorController.ANALYZE_DELAY_MS);
        desk.worker.poll().run(); // 解析は終わったが、描画のスレッドにはまだ届いていない
        editor.edit(DOC, TWO);
        events.clear();
        desk.settle();
        assertEquals(List.of(), events, "古い結果は知らせない");
        assertEquals(List.of(), d.diagnostics());
        desk.advance(EditorController.ANALYZE_DELAY_MS);
        desk.settle();
        assertEquals(List.of("ANALYSIS"), events);
        assertTrue(d.isCurrent());

        // 構文が壊れている間は、最後に正しかったブロックと座標を残し、操作は拒む
        RootLayout before = d.layout();
        editor.edit(DOC, TWO.replace("int count = 0;", "int count = ;"));
        assertEquals("stale_view", done(editor.apply(DOC, new BlockEdit.Delete(root(d, "field:count")))).reason());
        desk.advance(EditorController.ANALYZE_DELAY_MS);
        desk.settle();
        assertTrue(d.isDiagnosed());
        assertFalse(d.diagnostics().isEmpty());
        assertFalse(d.isCurrent());
        assertEquals(List.of("field:count", "method:Main()", "method:Helper(int)"), keys(d));
        assertEquals(before, d.layout());
        assertEquals("stale_view", done(editor.apply(DOC, new BlockEdit.Delete(root(d, "field:count")))).reason());
        assertEquals("stale_view", ((BlockDrop.Refuse) done(editor.preview(DOC, new BlockDrop.Existing(1), new BlockDrop.Canvas(0, 0)))).reason());

        // 閉じた後に届いた結果は捨てる
        editor.edit(DOC, TWO);
        desk.advance(EditorController.ANALYZE_DELAY_MS);
        editor.close(DOC);
        events.clear();
        desk.settle();
        assertEquals(List.of(), events);
        assertNull(editor.document(DOC));
    }

    /** 自作ブロック（PK-2）は、文書の文字と一緒にパレットに出入りし、置くとその呼び出しになる。 */
    @Test
    void ownBlocksFollowTheTextAndCanBePlaced() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        assertEquals(List.of(), d.ownBlocks(), "ラベルがなければ出ない");
        editor.edit(DOC, program("""
                enum Side { Left, Right }

                public override void Main() {
                    Console.WriteLine("a");
                }

                [Block("{side} へ {n} 回曲がる")]
                bool Turn(Side side, int n, string why = "x") => n > 0;

                [Block("待つ")]
                async Task Rest() {
                    await Wait(1);
                }

                [Block("誤り {m}")]
                void Wrong() {
                }"""));
        desk.advance(EditorController.ANALYZE_DELAY_MS);
        desk.settle();
        assertEquals(List.of("Turn", "Rest"), d.ownBlocks().stream().map(BlockPalette.Item::label).toList());
        BlockPalette.Item turn = d.ownBlocks().get(0);
        assertEquals("Turn(Side.Left, 0);", turn.statement());
        assertEquals("Turn(Side.Left, 0)", turn.expression());
        assertEquals("[side] へ [n] 回曲がる", turn.heading(true));
        assertEquals("bool (Side side, int n, string why = \"x\")", turn.signature());
        BlockPalette.Item rest = d.ownBlocks().get(1);
        assertTrue(rest.task());
        assertNull(rest.expression());

        BlockTree t = tree(d);
        BlockTree.StmtList main = t.listOf((Ast.Stmt) t.node(node(d, "Console.WriteLine(\"a\");")));
        assertTrue(done(editor.drop(DOC, new BlockDrop.Code(turn.statement(), turn.expression(), turn.task()), new BlockDrop.Gap(main.ref(), 0))).changed());
        assertTrue(d.text().contains("Turn(Side.Left, 0);\n        Console"), d.text());
        assertEquals(2, d.ownBlocks().size());
    }

    @Test
    void anOperationNeverOverwritesTextTypedWhileItRan() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        CompletableFuture<EditorController.Edited> first = editor.apply(DOC, new BlockEdit.Delete(root(d, "field:count")));
        assertEquals("busy", editor.apply(DOC, new BlockEdit.Delete(root(d, "field:count"))).join().reason());
        String typed = TWO.replace("\"a\"", "\"typed\"");
        editor.edit(DOC, typed);
        assertEquals("stale", done(first).reason());
        assertEquals(typed, d.text());
        desk.advance(EditorController.ANALYZE_DELAY_MS);
        desk.settle();
        assertTrue(done(editor.apply(DOC, new BlockEdit.Delete(root(d, "field:count")))).ok(), "次の操作はできる");

        // 補完・説明も、待つ間に文字が変わったら捨てる
        int at = d.text().indexOf("WriteLine");
        assertNotNull(done(editor.hover(DOC, at)));
        assertNotNull(done(editor.complete(DOC, at)));
        CompletableFuture<?> old = editor.complete(DOC, at);
        editor.edit(DOC, TWO);
        assertNull(done(old));
        assertFalse(done(editor.palette(d.host())).isEmpty());
    }

    // ==========================================
    // 離したときの 4 通り
    // ==========================================

    @Test
    void theFourWaysOfDroppingChangeTextAndPositionsAsJudged() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        place(d, "method:Helper(int)", 700, 80);
        assertFalse(d.isDirty(), "位置だけなら未保存にならない");
        assertFalse(d.canUndo());

        // ① 接続点
        BlockTree t = tree(d);
        BlockTree.StmtList main = t.listOf((Ast.Stmt) t.node(node(d, "Helper(1);")));
        BlockDrop.Gap top = new BlockDrop.Gap(main.ref(), 0);
        BlockDrop.Outcome shown = done(editor.preview(DOC, new BlockDrop.Existing(node(d, "Helper(1);")), top));
        assertEquals(TWO, d.text(), "見せるだけでは変わらない");
        assertTrue(done(editor.drop(DOC, new BlockDrop.Existing(node(d, "Helper(1);")), top)).changed());
        assertEquals(((BlockDrop.Edit) shown).text(), d.text(), "見せたとおりになる");
        assertTrue(d.text().indexOf("Helper(1);") < d.text().indexOf("\"a\""));
        // ② 文・式を何もない所
        assertInstanceOf(BlockDrop.Vanish.class, done(editor.preview(DOC, new BlockDrop.Existing(node(d, "Helper(1);")), new BlockDrop.Canvas(9, 9))));
        assertTrue(done(editor.drop(DOC, new BlockDrop.Existing(node(d, "Helper(1);")), new BlockDrop.Canvas(9, 9))).changed());
        assertFalse(d.text().contains("Helper(1);"));
        String text = d.text();
        EditorController.Edited nothing = done(editor.drop(DOC, new BlockDrop.Code("Console.WriteLine(\"\");", null), new BlockDrop.Canvas(9, 9)));
        assertTrue(nothing.ok());
        assertFalse(nothing.changed());
        assertEquals(text, d.text());
        // ③ 根を何もない所
        place(d, "field:count", -50, 600);
        // ④ メソッド・フィールドを何もない所
        assertTrue(done(editor.drop(DOC, new BlockDrop.Code("void Helper() {\n}", null), new BlockDrop.Canvas(321, 45))).changed());
        assertEquals(List.of("field:count", "method:Main()", "method:Helper(int)", "method:Helper2()"), keys(d));
        assertEquals(new RootLayout.Point(321, 45), d.layout().at("method:Helper2()"));
        assertEquals(new RootLayout.Point(700, 80), d.layout().at("method:Helper(int)"), "ほかの根は動かない");
        assertEquals(new RootLayout.Point(-50, 600), d.layout().at("field:count"));
        assertPlaced(d);
        // 型の合わない欄は拒み、何も変えない
        text = d.text();
        int steps = events.size();
        assertEquals(BlockDrop.TYPE_MISMATCH, done(editor.drop(DOC, new BlockDrop.Code(null, "\"s\""), new BlockDrop.Slot(node(d, "0")))).reason());
        assertEquals(text, d.text());
        assertEquals(steps, events.size());
    }

    @Test
    void onlyTheLatestPreviewIsAnswered() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        CompletableFuture<BlockDrop.Outcome> a = editor.preview(DOC, new BlockDrop.Existing(root(d, "field:count")), new BlockDrop.Canvas(1, 1));
        CompletableFuture<BlockDrop.Outcome> b = editor.preview(DOC, new BlockDrop.Existing(root(d, "field:count")), new BlockDrop.Canvas(2, 2));
        assertNull(done(a));
        assertEquals(new BlockDrop.Place("field:count", new RootLayout.Point(2, 2)), done(b));
    }

    // ==========================================
    // 元に戻す
    // ==========================================

    @Test
    void removedBlocksAndRootsComeBackWhereTheyWere() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        place(d, "method:Helper(int)", 700, 80);
        // 消したブロック
        done(editor.drop(DOC, new BlockDrop.Existing(node(d, "Console.WriteLine(\"a\");")), new BlockDrop.Canvas(0, 0)));
        assertFalse(d.text().contains("\"a\""));
        // 消した根
        done(editor.apply(DOC, new BlockEdit.Delete(root(d, "method:Helper(int)"))));
        assertEquals(List.of("field:count", "method:Main()"), keys(d));
        assertPlaced(d);
        place(d, "field:count", 10, 20); // 消した後に動かした根は、戻しても動かない
        assertTrue(editor.undo(DOC));
        desk.settle();
        assertEquals(new RootLayout.Point(700, 80), d.layout().at("method:Helper(int)"), "元の場所");
        assertEquals(new RootLayout.Point(10, 20), d.layout().at("field:count"));
        assertPlaced(d);
        assertTrue(editor.undo(DOC));
        desk.settle();
        assertEquals(TWO, d.text());
        assertFalse(d.isDirty());
        assertFalse(editor.undo(DOC), "もう戻せない");
        // やり直す
        place(d, "method:Helper(int)", 5, 6);
        assertTrue(editor.redo(DOC));
        assertTrue(editor.redo(DOC)); // 解析を待たずに続けて押す
        assertFalse(editor.redo(DOC));
        desk.settle();
        assertEquals(List.of("field:count", "method:Main()"), keys(d));
        assertPlaced(d);
        assertTrue(editor.undo(DOC));
        desk.settle();
        assertEquals(new RootLayout.Point(5, 6), d.layout().at("method:Helper(int)"));
        // 戻した後に操作すると、やり直せない
        done(editor.apply(DOC, new BlockEdit.Delete(root(d, "field:count"))));
        assertFalse(d.canRedo());
    }

    @Test
    void typingIsOneStepUntilItStopsAndTheHistoryIsBounded() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        String ab = TWO.replace("\"a\"", "\"ab\"");
        String abc = TWO.replace("\"a\"", "\"abc\"");
        editor.edit(DOC, ab);
        editor.edit(DOC, abc);
        desk.advance(EditorController.ANALYZE_DELAY_MS);
        desk.settle();
        editor.edit(DOC, TWO.replace("\"a\"", "\"abcd\""));
        assertTrue(editor.undo(DOC), "入力の途中でも戻せる");
        assertEquals(abc, d.text());
        assertTrue(editor.undo(DOC));
        assertEquals(TWO, d.text());
        assertTrue(editor.redo(DOC));
        assertEquals(abc, d.text());
        // 打ち直して元に戻った入力は、段にならない
        desk.settle();
        editor.edit(DOC, ab);
        editor.edit(DOC, abc);
        desk.advance(EditorController.ANALYZE_DELAY_MS);
        desk.settle();
        assertTrue(editor.undo(DOC));
        assertEquals(TWO, d.text());

        EditHistory h = new EditHistory();
        for (int i = 0; i < EditHistory.MAX_STEPS + 50; i++) h.operation("t" + i, "t" + (i + 1), RootLayout.EMPTY, Map.of());
        int n = 0;
        EditHistory.State last = null;
        while (h.canUndo()) {
            last = h.undo(RootLayout.EMPTY);
            n++;
        }
        assertEquals(EditHistory.MAX_STEPS, n);
        assertEquals("t50", last.text());
        EditHistory big = new EditHistory();
        String huge = "x".repeat(EditHistory.MAX_CHARS / 2);
        for (int i = 0; i < 4; i++) big.operation(huge + i, huge + (i + 1), RootLayout.EMPTY, Map.of());
        big.undo(RootLayout.EMPTY);
        assertFalse(big.canUndo(), "大きい文字は古い段から捨てる（最後の 1 段は残す）");
    }

    // ==========================================
    // 根の座標の引き継ぎ
    // ==========================================

    @Test
    void positionsSurviveSavingFormattingAndRenaming() {
        String messy = "public class Program : ComputerScript {\n  int count=0;\n public override void Main()   {\n Helper( 1 ) ;\n}\n void Helper( int   n ) { Console.WriteLine(n); }\n}";
        store.files.put(DOC, messy);
        EditorController.Document d = open();
        place(d, "method:Helper(int)", 700, 80);
        place(d, "method:Main()", 300, 10);
        editor.edit(DOC, messy.replace("count=0", "count=1"));
        EditorController.SaveResult r = done(editor.save(DOC));
        assertTrue(r.ok(), r.reason());
        assertEquals(store.files.get(DOC), d.text(), "正規形に置き換わる");
        assertNotEquals(messy, d.text());
        assertFalse(d.isDirty());
        assertEquals(ProgramFiles.revision(d.text()), d.baseRevision());
        assertNull(editor.draft(DOC));
        assertEquals(new RootLayout.Point(700, 80), d.layout().at("method:Helper(int)"));
        assertEquals(new RootLayout.Point(300, 10), d.layout().at("method:Main()"));
        // 保存の書式化も元に戻せる
        assertTrue(editor.undo(DOC));
        assertTrue(d.text().contains("count=1"));
        assertTrue(editor.redo(DOC));
        desk.settle();

        // 名前の変更
        BlockTree t = tree(d);
        int name = t.id(((Ast.FunctionDecl) t.node(root(d, "method:Helper(int)"))).name);
        assertTrue(done(editor.rename(DOC, name, "Show")).changed());
        assertEquals(new RootLayout.Point(700, 80), d.layout().at("method:Show(int)"));
        assertPlaced(d);
        // 引数の型の変更（ブロックの操作）
        t = tree(d);
        int type = t.id(((Ast.FunctionDecl) t.node(root(d, "method:Show(int)"))).params.get(0).type);
        assertTrue(done(editor.apply(DOC, new BlockEdit.Replace(type, "double"))).changed());
        assertEquals(new RootLayout.Point(700, 80), d.layout().at("method:Show(double)"));
        place(d, "method:Show(double)", 701, 81);
        editor.undo(DOC);
        editor.undo(DOC);
        desk.settle();
        assertEquals(new RootLayout.Point(701, 81), d.layout().at("method:Helper(int)"), "名前を戻しても、今の場所のまま");
        assertPlaced(d);
        // 関数への切り出し: 新しい根は下に置く
        t = tree(d);
        String list = t.listOf((Ast.Stmt) t.node(node(d, "Helper(1);"))).ref();
        assertTrue(done(editor.extract(DOC, list, 0, 0, "Part")).changed());
        assertEquals(new RootLayout.Point(300, 10), d.layout().at("method:Main()"));
        RootLayout.Point part = d.layout().at("method:Part()");
        assertEquals(RootLayout.LEFT, part.x());
        assertTrue(part.y() > 81, part.toString());
        assertPlaced(d);
        t = tree(d);
        int entry = t.id(((Ast.FunctionDecl) t.node(root(d, "method:Main()"))).name);
        assertEquals("not_renamable", done(editor.rename(DOC, entry, "Start")).reason());
    }

    @Test
    void rootsRenamedByTypingGoToTheBottomAndTidyRestoresTheAutomaticLayout() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        RootLayout automatic = d.layout();
        place(d, "method:Main()", 300, 2000);
        editor.edit(DOC, TWO.replace("Helper", "Other"));
        desk.advance(EditorController.ANALYZE_DELAY_MS);
        desk.settle();
        assertNull(d.layout().at("method:Helper(int)"));
        assertTrue(d.layout().at("method:Other(int)").y() > 2000, d.layout().toString());
        assertPlaced(d);
        editor.tidy(DOC);
        assertEquals(automatic.at("method:Main()"), d.layout().at("method:Main()"));
        assertEquals(automatic.at("method:Helper(int)"), d.layout().at("method:Other(int)"), "同じ形なら同じ配置");
        assertEquals("LAYOUT", events.get(events.size() - 1));
    }

    /** 描いた高さに合わせる（PI-2）。利用者が置くまでは並べ直し、置いた後は重なった左の列だけを下へずらす。 */
    @Test
    void rootsAreFittedToTheirDrawnHeights() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        editor.fit(DOC, Map.of("field:count", 100, "method:Main()", 50, "method:Helper(int)", 10));
        assertEquals(new RootLayout.Point(RootLayout.LEFT, RootLayout.TOP), d.layout().at("field:count"));
        assertEquals(RootLayout.TOP + 100 + RootLayout.GAP, d.layout().at("method:Main()").y());
        assertEquals(RootLayout.TOP + 150 + RootLayout.GAP * 2, d.layout().at("method:Helper(int)").y());
        int n = events.size();
        editor.fit(DOC, Map.of("field:count", 100, "method:Main()", 50, "method:Helper(int)", 10));
        assertEquals(n, events.size(), "変わらなければ知らせない");
        assertFalse(d.isDirty());
        editor.fit(DOC, Map.of("field:count", 20, "method:Main()", 50));
        assertEquals(RootLayout.TOP + 20 + RootLayout.GAP, d.layout().at("method:Main()").y(), "縮めば詰める");
        // 利用者が置いた後
        place(d, "method:Main()", 400, 30);
        RootLayout.Point helper = d.layout().at("method:Helper(int)");
        editor.fit(DOC, Map.of("field:count", 20, "method:Main()", 5000));
        assertEquals(new RootLayout.Point(400, 30), d.layout().at("method:Main()"));
        assertEquals(helper, d.layout().at("method:Helper(int)"), "重ならなければ動かさない");
        editor.fit(DOC, Map.of("field:count", 700));
        assertEquals(RootLayout.TOP + 700 + RootLayout.GAP, d.layout().at("method:Helper(int)").y());
        editor.tidy(DOC);
        editor.fit(DOC, Map.of("field:count", 20));
        assertEquals(RootLayout.LEFT, d.layout().at("method:Main()").x(), "整頓すれば、また並べ直す");
        editor.fit("ws1/none.cs", Map.of());
    }

    @Test
    void textFetchedFromTheServerIsLaidOutAutomatically() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        RootLayout automatic = d.layout();
        place(d, "method:Main()", 300, 2000);
        // 開き直し（未保存の文字がない）
        assertEquals(automatic, open().layout());
        // 再接続
        place(editor.document(DOC), "method:Main()", 300, 2000);
        editor.retarget("ws1", "");
        assertNull(editor.document(DOC));
        assertEquals(automatic, open().layout());
        // 競合での取り直し
        d = editor.document(DOC);
        place(d, "method:Main()", 300, 2000);
        editor.edit(DOC, TWO.replace("\"a\"", "\"mine\""));
        String other = TWO.replace("\"a\"", "\"other\"");
        store.files.put(DOC, other);
        EditorController.SaveResult conflict = done(editor.save(DOC));
        assertEquals("conflict", conflict.reason());
        assertEquals(ProgramFiles.revision(other), conflict.revision());
        EditorController.Opened again = done(editor.reload(DOC));
        assertEquals(other, again.doc().text());
        assertFalse(again.restoredDraft());
        assertEquals(automatic, again.doc().layout());
        assertNull(editor.draft(DOC));
    }

    // ==========================================
    // 下書き・保存
    // ==========================================

    @Test
    void draftsOutliveTheScreenWithTheirPositions() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        String mine = TWO.replace("\"a\"", "\"mine\"");
        editor.edit(DOC, mine);
        desk.advance(EditorController.ANALYZE_DELAY_MS);
        desk.settle();
        place(d, "method:Main()", 300, 2000);
        editor.closeAll();
        editor = controller("world"); // 画面を開き直した
        EditorController.Opened o = done(editor.open(DOC, ""));
        assertTrue(o.restoredDraft());
        assertFalse(o.staleBase());
        assertEquals(mine, o.doc().text());
        assertEquals(new RootLayout.Point(300, 2000), o.doc().layout().at("method:Main()"));
        // 別のサーバーの同じ名前には出ない
        EditorController elsewhere = controller("other");
        EditorController.Opened e = done(elsewhere.open(DOC, ""));
        assertFalse(e.restoredDraft());
        assertEquals(TWO, e.doc().text());
        assertNotNull(editor.draft(DOC), "ほかの接続先で開いても残る");
        // 下書きの後に別の保存があれば、保存で競合になる。上書きすると決めたら通る
        store.files.put(DOC, TWO.replace("\"a\"", "\"other\""));
        editor.closeAll();
        o = done(editor.open(DOC, ""));
        assertTrue(o.staleBase());
        EditorController.SaveResult c = done(editor.save(DOC));
        assertEquals("conflict", c.reason());
        assertEquals(mine, o.doc().text());
        editor.acceptRevision(DOC, c.revision());
        assertTrue(done(editor.save(DOC)).ok());
        assertEquals(mine, store.files.get(DOC));
        assertNull(editor.draft(DOC));
        // 元の文字に戻せば下書きは消える
        editor.edit(DOC, TWO);
        assertNotNull(editor.draft(DOC));
        editor.edit(DOC, mine);
        assertNull(editor.draft(DOC));
    }

    @Test
    void newFilesStartFromTheTemplateAndLeaveNoDraftUntilEdited() {
        EditorController.Opened o = done(editor.open("ws1/new.cs", "screen"));
        assertTrue(o.isNew());
        assertTrue(o.doc().isDirty(), "まだ保存していない");
        assertEquals(List.of("method:Main()"), keys(o.doc()));
        assertTrue(o.doc().roots().get(0).entry());
        assertNull(editor.draft("ws1/new.cs"));
        assertTrue(done(editor.save("ws1/new.cs")).ok());
        assertFalse(o.doc().isDirty());
        assertFalse(done(editor.open("ws1/new.cs", "screen")).isNew());
    }

    @Test
    void openingFollowsTheSessionRulesAndTheLatestRequest() {
        assertEquals("bad_name", done(editor.open("ws1/../x.cs", "")).reason());
        assertEquals("outside_workspace", done(editor.open("ws2/x.cs", "")).reason());
        assertEquals("host_not_allowed", done(editor.open(DOC, "mob")).reason());
        store.files.put(DOC, TWO);
        CompletableFuture<EditorController.Opened> old = editor.open(DOC, "");
        CompletableFuture<EditorController.Opened> now = editor.open(DOC, "");
        assertEquals("stale", done(old).reason());
        assertTrue(done(now).ok());
        old = editor.open(DOC, "");
        editor.retarget("ws1", "b.cs");
        assertEquals("stale", done(old).reason(), "開く途中で対象が変わった");
        assertEquals("locked", done(editor.open(DOC, "")).reason());
        assertEquals("unknown_document", done(editor.apply(DOC, new BlockEdit.Delete(1))).reason());
        assertEquals("unknown_document", done(editor.save(DOC)).reason());
    }

    @Test
    void filesAreListedAndDeletedWithAnAnswer() {
        store.files.putAll(Map.of(DOC, TWO, "ws1/page.html", "<p>", "ws2/x.cs", TWO));
        assertEquals(new EditorController.Listed(List.of("a.cs", "page.html"), java.util.Set.of(), ""), done(editor.files()), "このワークスペースだけ");
        assertEquals("bad_name", done(editor.delete("ws1/../x.cs")));
        assertEquals("outside_workspace", done(editor.delete("ws2/x.cs")));

        open();
        editor.edit(DOC, TWO + "\n");
        assertEquals(java.util.Set.of(DOC), editor.drafts());
        store.hang = true;
        CompletableFuture<String> lost = editor.delete(DOC);
        CompletableFuture<EditorController.Listed> unlisted = editor.files();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while ((!lost.isDone() || !unlisted.isDone()) && System.nanoTime() < end) desk.settle();
        assertEquals("unknown", lost.join());
        assertEquals("load_failed", unlisted.join().reason());
        assertNotNull(editor.document(DOC), "消せたか分からない間は、文書も下書きも残す");
        assertEquals(java.util.Set.of(DOC), editor.drafts());
        store.hang = false;
        store.refuseDelete = "permission";
        assertEquals("permission", done(editor.delete(DOC)));
        assertNotNull(editor.document(DOC), "断られたら、文書も下書きも残す");
        assertEquals(java.util.Set.of(DOC), editor.drafts());
        store.refuseDelete = "";

        assertEquals("", done(editor.delete(DOC)));
        assertNull(editor.document(DOC));
        assertEquals(java.util.Set.of(), editor.drafts());
        assertEquals(List.of("page.html"), done(editor.files()).names());

        CompletableFuture<EditorController.Listed> old = editor.files();
        editor.retarget("ws2", "");
        assertEquals("stale", done(old).reason(), "一覧を待つ間に対象が変わった");
        assertEquals(List.of("x.cs"), done(editor.files()).names());
    }

    @Test
    void anUnreadableFileIsMarkedAndItsReasonIsShown() {
        store.files.putAll(Map.of(DOC, TWO, "ws1/old.txt", "?"));
        store.refuseLoad.put("ws1/old.txt", "unreadable");
        EditorController.Listed listed = done(editor.files());
        assertEquals(List.of("a.cs", "old.txt"), listed.names());
        assertEquals(java.util.Set.of("old.txt"), listed.unreadable());
        EditorController.Opened refused = done(editor.open("ws1/old.txt", ""));
        assertFalse(refused.ok());
        assertEquals("unreadable", refused.reason(), "空の文書として開かない（S-1）");
        assertNull(editor.document("ws1/old.txt"));
        store.refuseLoad.put(DOC, "permission");
        assertEquals("permission", done(editor.open(DOC, "")).reason());
    }

    @Test
    void plainTextFilesAreSavedWithTheSameRevisionRule() {
        store.files.put("ws1/page.html", "<p>one</p>");
        EditorController.Document d = done(editor.open("ws1/page.html", "")).doc();
        assertTrue(d.isPlain());
        assertNull(d.host());
        assertEquals(List.of(), events, "解析しない");
        editor.edit("ws1/page.html", "<p>two</p>  ");
        desk.advance(EditorController.ANALYZE_DELAY_MS);
        assertTrue(desk.worker.isEmpty());
        assertTrue(done(editor.save("ws1/page.html")).ok());
        assertEquals("<p>two</p>  ", store.files.get("ws1/page.html"), "書式化しない");
        assertFalse(d.isDirty());

        editor.edit("ws1/page.html", "mine");
        store.files.put("ws1/page.html", "theirs");
        EditorController.SaveResult r = done(editor.save("ws1/page.html"));
        assertEquals("conflict", r.reason());
        assertEquals("theirs", store.files.get("ws1/page.html"), "ほかの人の保存を黙って消さない");
        editor.acceptRevision("ws1/page.html", r.revision());
        assertTrue(done(editor.save("ws1/page.html")).ok());
        assertEquals("mine", store.files.get("ws1/page.html"));
        assertTrue(editor.undo("ws1/page.html"));
        assertEquals("<p>two</p>  ", d.text());

        EditorController.Opened fresh = done(editor.open("ws1/new.json", ""));
        assertTrue(fresh.isNew());
        assertEquals("", fresh.doc().text());
    }

    @Test
    void theHostComesFromTheBaseClassUnlessNamed() {
        store.files.put("ws1/panel.cs", ScriptEditorService.template(com.nishiyu.lunex.script.lang.decl.HostKind.SCREEN));
        store.files.put(DOC, TWO);
        assertEquals("screen", done(editor.open("ws1/panel.cs", "")).doc().host().id());
        assertEquals(List.of(), editor.document("ws1/panel.cs").diagnostics());
        assertEquals("computer", done(editor.open(DOC, "")).doc().host().id());
        assertEquals("computer", done(editor.open("ws1/panel.cs", "computer")).doc().host().id(), "指定があればそのとおり");

        store.files.put("lunex_ai/guard.cs", ScriptEditorService.template(com.nishiyu.lunex.script.lang.decl.HostKind.AI));
        store.files.put("mob1/a.cs", ScriptEditorService.template(com.nishiyu.lunex.script.lang.decl.HostKind.MOB));
        EditorController mob = new EditorController(new EditorController.Services(ENGINE, store, drafts, desk.worker::add, desk.ui::add, desk::later,
                RootLayout.ESTIMATE, 200), new EditorSession(EditorSession.Kind.ENTITY, "mob1", ""), "world");
        assertEquals("mob", done(mob.open("mob1/a.cs", "")).doc().host().id());
        assertEquals("outside_workspace", done(mob.open("lunex_ai/guard.cs", "")).reason(), "対象を切り替えてから開く");
        mob.retarget("lunex_ai", "");
        EditorController.Document guard = done(mob.open("lunex_ai/guard.cs", "")).doc();
        assertEquals("ai", guard.host().id());
        assertEquals(List.of(), guard.diagnostics());
        assertEquals("ai", done(mob.open("lunex_ai/new.cs", "")).doc().host().id());
    }

    @Test
    void erroneousTextIsNotSavedAndUnansweredSavesAreNotRepeated() throws Exception {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        editor.edit(DOC, TWO.replace("= 0;", "= ;"));
        EditorController.SaveResult r = done(editor.save(DOC));
        assertEquals("syntax", r.reason());
        assertFalse(r.diagnostics().isEmpty());
        editor.edit(DOC, TWO.replace("= 0;", "= \"x\";"));
        assertEquals("errors", done(editor.save(DOC)).reason());
        editor.edit(DOC, "x".repeat(EditorEngine.MAX_TEXT_LENGTH + 1));
        assertEquals("syntax", done(editor.save(DOC)).reason(), "大きすぎる文字");
        assertEquals(List.of(), store.saves);

        String mine = TWO.replace("\"a\"", "\"mine\"");
        editor.edit(DOC, mine);
        store.hang = true;
        CompletableFuture<EditorController.SaveResult> hung = editor.save(DOC);
        assertEquals("busy", editor.save(DOC).join().reason());
        desk.worker.poll().run();
        Runnable timeout = desk.ui.poll(10, TimeUnit.SECONDS); // 期限は本物の時計
        assertNotNull(timeout);
        timeout.run();
        assertEquals("unknown", hung.join().reason());
        assertEquals(mine, d.text());
        assertTrue(d.isDirty());
        assertNotNull(editor.draft(DOC));
        assertTrue(desk.worker.isEmpty(), "送り直さない");
        store.hang = false;
        assertTrue(done(editor.save(DOC)).ok());
    }

    @Test
    void typingAndClosingDuringASaveKeepTheNewerText() {
        store.files.put(DOC, TWO);
        EditorController.Document d = open();
        String first = TWO.replace("\"a\"", "\"first\"");
        String second = TWO.replace("\"a\"", "\"second\"");
        editor.edit(DOC, first);
        CompletableFuture<EditorController.SaveResult> f = editor.save(DOC);
        editor.edit(DOC, second);
        assertTrue(done(f).ok());
        assertEquals(second, d.text(), "待つ間の入力を上書きしない");
        assertTrue(d.isDirty());
        assertEquals(ProgramFiles.revision(first), d.baseRevision());
        assertEquals(ProgramFiles.revision(first), editor.draft(DOC).baseRevision());
        // 保存の応答より先に閉じた
        f = editor.save(DOC);
        editor.close(DOC);
        assertTrue(done(f).ok());
        assertNull(editor.draft(DOC), "保存できた下書きは残さない");
        assertEquals(second, store.files.get(DOC));
        // 保存の応答より先に開き直した
        d = open();
        editor.edit(DOC, first);
        f = editor.save(DOC);
        desk.worker.poll().run();
        editor.close(DOC);
        store.files.put(DOC, second); // まだ書き込まれる前の内容を読んだことにする
        CompletableFuture<EditorController.Opened> o = editor.open(DOC, "");
        store.files.put(DOC, first);
        Runnable saved = desk.ui.poll(); // 保存の応答を後にする
        desk.settle();
        saved.run();
        desk.settle();
        assertTrue(f.join().ok());
        assertTrue(o.join().ok());
        assertEquals(first, editor.document(DOC).text());
        assertEquals(ProgramFiles.revision(first), editor.document(DOC).baseRevision(), "自分の保存とは競合しない");
        assertFalse(editor.document(DOC).isDirty());
    }

    // ==========================================
    // 本物のスレッド
    // ==========================================

    @Test
    void realThreadsConvergeToTheLastText() throws Exception {
        store.files.put(DOC, TWO);
        ExecutorService worker = Executors.newFixedThreadPool(3);
        LinkedBlockingQueue<Runnable> ui = new LinkedBlockingQueue<>();
        try {
            EditorController c = new EditorController(new EditorController.Services(ENGINE, store, drafts, worker, ui::add,
                    (task, delay) -> {
                        boolean[] cancelled = {false}; // 描画のスレッドだけが触る
                        CompletableFuture.delayedExecutor(delay / 30, TimeUnit.MILLISECONDS).execute(() -> ui.add(() -> {
                            if (!cancelled[0]) task.run();
                        }));
                        return () -> cancelled[0] = true;
                    }, RootLayout.ESTIMATE, 5_000), new EditorSession(EditorSession.Kind.COMPUTER, "ws1", ""), "threads");
            CompletableFuture<EditorController.Opened> opened = c.open(DOC, "");
            pump(ui, opened::isDone);
            EditorController.Document d = opened.join().doc();
            String last = TWO;
            for (int i = 0; i < 200; i++) {
                last = TWO.replace("\"a\"", "\"" + i + "\"");
                c.edit(DOC, last);
                if (i % 7 == 0) c.undo(DOC);
                if (i % 5 == 0) pump(ui, d::isCurrent);
                if (d.isCurrent() && i % 3 == 0) {
                    c.drop(DOC, new BlockDrop.Existing(root(d, "field:count")), new BlockDrop.Canvas(i, i));
                }
            }
            c.edit(DOC, last);
            pump(ui, d::isCurrent);
            assertEquals(last, d.text());
            assertPlaced(d);
            CompletableFuture<EditorController.SaveResult> save = c.save(DOC);
            pump(ui, save::isDone);
            assertTrue(save.join().ok() || save.join().reason().equals("busy"), save.join().reason());
            assertEquals(last, store.files.get(DOC));
        } finally {
            worker.shutdownNow();
        }
    }

    private static void pump(LinkedBlockingQueue<Runnable> ui, java.util.function.BooleanSupplier until) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!until.getAsBoolean()) {
            assertTrue(System.nanoTime() < end, "終わらない");
            Runnable r = ui.poll(50, TimeUnit.MILLISECONDS);
            if (r != null) r.run();
        }
    }
}
