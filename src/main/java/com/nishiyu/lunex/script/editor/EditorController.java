package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.edit.BlockDrop;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockRoots;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.edit.RootLayout;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * ゲーム内 IDE の編集の層（PI-0。DESIGN_PLAN.md B §8.6）。開いている文書・下書き・解析の予定・元に戻す・ファイルの操作・根の座標を
 * 持ち、描画には依存しない。画面（PI-1 から）は、この層の状態を描き、操作をここへ渡すだけにする。
 *
 * <p><b>スレッド</b>: 公開のメソッドはすべて描画のスレッドから呼ぶ。解析・型検査は {@link Services#worker} で行い、結果は
 * {@link Services#ui} で受け取って状態に当てる。返す {@link CompletableFuture} も描画のスレッドで完了する。待つ間に文字が変わった
 * 結果は捨てる（B8.3 の版の規則）。
 *
 * <p>ブロックの操作は、表示している文字（{@link Document#isCurrent}）に対してだけ行う。文字を入力した後は、次の解析まで拒む
 * （{@code stale_view}）。
 */
public final class EditorController {

    /** 入力が止まってから解析するまで。 */
    public static final long ANALYZE_DELAY_MS = 150;

    /** 描画のスレッドで後から動かす。戻り値を呼ぶと取り消す。 */
    public interface Timer {
        Runnable later(Runnable task, long delayMs);
    }

    /**
     * つなぐ先。
     *
     * @param worker  解析のスレッド
     * @param ui      描画のスレッド
     * @param metrics 根の高さ（描く前なら {@link RootLayout#ESTIMATE}）
     */
    public record Services(EditorEngine engine, ScriptEditorService.ProgramStore store, EditorFiles files, EditorDrafts drafts,
                           Executor worker, Executor ui, Timer timer, RootLayout.Metrics metrics, long storeTimeoutMs) {
    }

    /** 何が変わったか。 */
    public enum Change {
        /** この層が文字を置き換えた（操作・元に戻す・保存の書式化）。画面は文字の欄を入れ替える。 */
        TEXT,
        /** 診断・ブロックが新しくなった。 */
        ANALYSIS,
        /** 根の座標だけが変わった。 */
        LAYOUT,
        /** 保存した（未保存の印が変わる）。 */
        SAVED,
        CLOSED
    }

    public interface Listener {
        void changed(Document doc, Change change);
    }

    /** 開いた結果。失敗なら {@code doc} は null で {@code reason}（{@code locked}・{@code permission}・{@code load_failed}・{@code stale} など）。 */
    public record Opened(Document doc, boolean restoredDraft, boolean isNew, boolean staleBase, String reason) {
        static Opened failed(String reason) {
            return new Opened(null, false, false, false, reason);
        }

        public boolean ok() {
            return doc != null;
        }
    }

    /**
     * 操作の結果。{@code changed} は文字が変わったか。拒んだなら {@code reason}・{@code detail} と、構文が壊れるときは
     * {@code diagnostics}（当てた後の文字 {@code attempted} での位置）。
     */
    public record Edited(boolean ok, boolean changed, String reason, String detail, List<Diagnostic> diagnostics, String attempted) {
        static Edited done(boolean changed) {
            return new Edited(true, changed, "", "", List.of(), null);
        }

        static Edited refused(String reason, String detail) {
            return new Edited(false, false, reason, detail == null ? "" : detail, List.of(), null);
        }
    }

    /**
     * 保存の結果。拒んだなら {@code reason}（{@code syntax}・{@code errors}・{@code conflict}・{@code unknown}・{@code permission} など）。
     * {@code revision} は保存した版か、{@code conflict} なら保存先の今の版。
     */
    public record SaveResult(boolean ok, String reason, String revision, List<Diagnostic> diagnostics) {
        static SaveResult refused(String reason) {
            return new SaveResult(false, reason, "", List.of());
        }
    }

    /** 開いている文書 1 つ。描画のスレッドで読む。 */
    public static final class Document {
        private final String id;
        private final String path;
        private final String workspace;
        private final HostKind host;
        private final EditHistory history = new EditHistory();
        private volatile String text;
        /** 文字が変わるたびに増える。 */
        private volatile long version;
        private String savedText;
        private String baseRevision;
        /** 最後に受け取った解析と、その版。 */
        private EditorEngine.Analyzed analyzed;
        private long analyzedVersion = -1;
        /** 最後に構文が正しかった解析（ブロックの表示に使う）と、その版。 */
        private EditorEngine.Analyzed shown;
        private long shownVersion = -1;
        private volatile Drops drops;
        /** {@code shown} の根の座標。 */
        private RootLayout layout;
        /** 次の解析で使う座標（元に戻した直後など、まだ表示していない文字のもの。なければ null）。 */
        private RootLayout nextLayout;
        private Runnable cancelTimer;
        private boolean busy;
        private boolean saving;
        private volatile long previews;
        private String internalError;

        private Document(String id, String[] target, HostKind host, String text, String savedText, String baseRevision, RootLayout layout) {
            this.id = id;
            this.workspace = target[0];
            this.path = target[1];
            this.host = host;
            this.text = text;
            this.savedText = savedText;
            this.baseRevision = baseRevision;
            this.layout = RootLayout.EMPTY;
            this.nextLayout = layout;
        }

        public String id() {
            return id;
        }

        public HostKind host() {
            return host;
        }

        public String text() {
            return text;
        }

        /** 保存されている文字と違うか。 */
        public boolean isDirty() {
            return !text.equals(savedText);
        }

        /** 保存の基準の版。 */
        public String baseRevision() {
            return baseRevision;
        }

        /** 最後の解析の診断（まだなければ空）。位置は {@link #diagnosedText} の文字でのもの。 */
        public List<Diagnostic> diagnostics() {
            return analyzed == null ? List.of() : analyzed.analysis().diagnostics();
        }

        public String diagnosedText() {
            return analyzed == null ? "" : analyzed.source().text();
        }

        /** 診断が今の文字のものか。 */
        public boolean isDiagnosed() {
            return analyzedVersion == version;
        }

        /** ブロックの表示用データ（最後に構文が正しかった文字のもの。まだなければ null）。 */
        public BlockView.View blocks() {
            return shown == null ? null : shown.view();
        }

        /** パレットに足す自作ブロック（{@link #blocks} の文字のもの。PK-2）。 */
        public List<BlockPalette.Item> ownBlocks() {
            return shown == null ? List.of() : shown.own();
        }

        /** {@link #blocks} が今の文字のものか。違えばブロックの操作はできない。 */
        public boolean isCurrent() {
            return shown != null && shownVersion == version;
        }

        /** 根（{@link #blocks} の文字のもの）。 */
        public List<BlockRoots.Root> roots() {
            return shown == null ? List.of() : BlockRoots.of(shown.tree());
        }

        /** 根の座標（{@link #roots} のすべてにある）。 */
        public RootLayout layout() {
            return layout;
        }

        public boolean canUndo() {
            return history.canUndo();
        }

        public boolean canRedo() {
            return history.canRedo();
        }

        /** 解析の途中の予期しない例外（この版の文字では解析できない。なければ null）。 */
        public String internalError() {
            return internalError;
        }

        private RootLayout latestLayout() {
            return nextLayout != null ? nextLayout : layout;
        }
    }

    /** 表示 1 つ分の、離したときの判定。 */
    private record Drops(EditorEngine.Analyzed of, BlockDrop judge) {
    }

    /** 操作の計画（作業のスレッドで作る）。{@code text} が null なら文字は変わらない。 */
    private record Plan(Edited refusal, String text, Function<BlockTree, BlockRoots.Change> change, String placeKey, RootLayout.Point at) {
        static Plan refuse(String reason, String detail) {
            return new Plan(Edited.refused(reason, detail), null, null, null, null);
        }

        static Plan edit(String text, Function<BlockTree, BlockRoots.Change> change, RootLayout.Point at) {
            return new Plan(null, text, change, null, at);
        }

        static Plan place(String key, RootLayout.Point at) {
            return new Plan(null, null, null, key, at);
        }
    }

    private final Services services;
    private final EditorSession session;
    private final String scope;
    private final Map<String, Document> documents = new HashMap<>();
    /** 開いている途中の要求の番号（後の要求が来たら、前の応答を捨てる）。 */
    private final Map<String, Long> opening = new HashMap<>();
    private long tickets;
    private Listener listener = (doc, change) -> {
    };

    /** {@code scope} はつないでいる先（ワールド・サーバー）。下書きを分けるのに使う。 */
    public EditorController(Services services, EditorSession session, String scope) {
        this.services = services;
        this.session = session;
        this.scope = scope;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** 開いている文書（なければ null）。 */
    public Document document(String docId) {
        return documents.get(docId);
    }

    public EditorDrafts.Draft draft(String docId) {
        return services.drafts.get(scope, docId);
    }

    // ==========================================
    // 開く・閉じる・ファイル
    // ==========================================

    /**
     * サーバーから読んで開く（開いていれば読み直す）。下書きがあれば下書きの文字と座標で開き、{@code restoredDraft} を返す
     * （捨てるなら {@link #reload}）。なければ、根は自動で並べる。ないファイルはホストのひな形から始める。
     *
     * @param host ホストの名前（空なら既定）
     */
    public CompletableFuture<Opened> open(String docId, String host) {
        return load(docId, host, true);
    }

    /** 下書きを捨てて、保存されている内容を読み直す。読めなければ、下書きも今の文字もそのまま。 */
    public CompletableFuture<Opened> reload(String docId) {
        Document doc = documents.get(docId);
        return load(docId, doc == null ? "" : doc.host.id(), false);
    }

    private CompletableFuture<Opened> load(String docId, String hostName, boolean keepDraft) {
        String[] target;
        HostKind host;
        try {
            if (session.isClosed()) return CompletableFuture.completedFuture(Opened.failed("session_closed"));
            target = session.resolve(docId);
            host = session.hostNamed(hostName, docId);
        } catch (EditorRefusal r) {
            return CompletableFuture.completedFuture(Opened.failed(r.reason));
        }
        int epoch = session.epoch();
        long ticket = ++tickets;
        opening.put(docId, ticket);
        return bounded(() -> services.store.load(target[0], target[1])).handleAsync((loaded, error) -> {
            if (session.isClosed() || session.epoch() != epoch || opening.getOrDefault(docId, 0L) != ticket) return Opened.failed("stale");
            opening.remove(docId);
            if (error != null || loaded == null) return Opened.failed(isPermission(error) ? "permission" : "load_failed");
            return opened(docId, target, host, loaded, keepDraft);
        }, services.ui);
    }

    private Opened opened(String docId, String[] target, HostKind host, ScriptEditorService.Loaded loaded, boolean keepDraft) {
        drop(docId);
        EditorDrafts.Draft draft = keepDraft ? services.drafts.get(scope, docId) : null;
        boolean restored = draft != null && !draft.text().equals(loaded.text());
        if (!restored) services.drafts.remove(scope, docId);
        boolean isNew = !restored && loaded.text().isEmpty();
        String text = restored ? draft.text() : isNew ? ScriptEditorService.template(host) : loaded.text();
        String base = restored ? draft.baseRevision() : loaded.revision();
        Document doc = new Document(docId, target, host, text, loaded.text(), base, restored ? draft.layout() : RootLayout.EMPTY);
        documents.put(docId, doc);
        analyze(doc);
        return new Opened(doc, restored, isNew, !base.equals(loaded.revision()), "");
    }

    /** 閉じる。未保存の文字は下書きに残る。 */
    public void close(String docId) {
        opening.remove(docId);
        drop(docId);
    }

    /** すべて閉じる（画面を閉じた・接続が切れた）。未保存の文字は下書きに残る。 */
    public void closeAll() {
        opening.clear();
        for (String id : List.copyOf(documents.keySet())) drop(id);
    }

    /** 編集対象を切り替える。開いている文書はすべて閉じる（下書きは残る）。 */
    public void retarget(String workspace, String lockedFile) {
        closeAll();
        session.retarget(workspace, lockedFile);
    }

    private void drop(String docId) {
        Document doc = documents.remove(docId);
        if (doc == null) return;
        cancelTimer(doc);
        listener.changed(doc, Change.CLOSED);
    }

    public Map<String, List<String>> files() {
        return services.files.workspaces();
    }

    /** ファイルを消すように頼み、文書と下書きも捨てる。名前が規則に合わなければ何もせず false。 */
    public boolean delete(String docId) {
        if (!services.files.delete(docId)) return false;
        close(docId);
        services.drafts.remove(scope, docId);
        return true;
    }

    // ==========================================
    // 文字と解析
    // ==========================================

    /** 文字の欄の入力。解析は入力が止まってから行う。 */
    public void edit(String docId, String text) {
        Document doc = documents.get(docId);
        if (doc == null || doc.text.equals(text)) return;
        doc.history.typed(doc.text, text, doc.latestLayout());
        setText(doc, text);
        cancelTimer(doc);
        doc.cancelTimer = services.timer.later(() -> {
            doc.cancelTimer = null;
            doc.history.endTyping();
            analyze(doc);
        }, ANALYZE_DELAY_MS);
    }

    private void setText(Document doc, String text) {
        doc.text = text;
        doc.version++;
        remember(doc);
    }

    /** 下書きを今の文字と座標にする（保存した内容と同じなら消す）。 */
    private void remember(Document doc) {
        if (doc.isDirty()) services.drafts.put(scope, doc.id, new EditorDrafts.Draft(doc.text, doc.baseRevision, doc.latestLayout()));
        else services.drafts.remove(scope, doc.id);
    }

    private static void cancelTimer(Document doc) {
        if (doc.cancelTimer != null) doc.cancelTimer.run();
        doc.cancelTimer = null;
    }

    private boolean isOpen(Document doc) {
        return documents.get(doc.id) == doc;
    }

    private void analyze(Document doc) {
        cancelTimer(doc);
        long version = doc.version;
        String text = doc.text;
        services.worker.execute(() -> {
            if (doc.version != version) return; // もう古い
            EditorEngine.Analyzed a = null;
            String error = null;
            try {
                a = services.engine.analyze(context(doc), doc.path, text, true);
            } catch (RuntimeException e) {
                error = e.toString();
            }
            EditorEngine.Analyzed result = a;
            String failure = error;
            services.ui.execute(() -> {
                if (!isOpen(doc) || doc.version != version) return;
                doc.internalError = failure;
                if (result != null) accept(doc, result);
                listener.changed(doc, Change.ANALYSIS);
            });
        });
    }

    /** 今の文字の解析を受け取り、根の座標を合わせる。 */
    private void accept(Document doc, EditorEngine.Analyzed a) {
        doc.analyzed = a;
        doc.analyzedVersion = doc.version;
        if (a.tree() == null) return; // 構文が壊れている間は、最後に正しかったブロックと座標を残す
        doc.shown = a;
        doc.shownVersion = doc.version;
        doc.layout = doc.latestLayout().settle(items(a));
        doc.nextLayout = null;
        if (services.drafts.get(scope, doc.id) != null) remember(doc);
    }

    private List<RootLayout.Item> items(EditorEngine.Analyzed a) {
        return RootLayout.items(BlockRoots.of(a.tree()), a.view(), services.metrics);
    }

    private ScriptLedger.Context context(Document doc) {
        return services.engine.context(session, doc.host);
    }

    /** パレット（はじめの 1 回は台帳を読む）。 */
    public CompletableFuture<List<BlockPalette.Item>> palette(HostKind host) {
        return CompletableFuture.supplyAsync(() -> services.engine.palette(services.engine.context(session, host)), services.worker)
                .thenApplyAsync(p -> p, services.ui);
    }

    /** 補完（待つ間に文字が変わったか、閉じたなら null）。 */
    public CompletableFuture<Completion.Result> complete(String docId, int offset) {
        return query(docId, (doc, source) -> services.engine.complete(context(doc), source, offset));
    }

    /** 説明（名前の上でないか、待つ間に文字が変わったなら null）。 */
    public CompletableFuture<Hover.Info> hover(String docId, int offset) {
        return query(docId, (doc, source) -> services.engine.hover(context(doc), source, offset));
    }

    private <T> CompletableFuture<T> query(String docId, java.util.function.BiFunction<Document, Source, T> ask) {
        Document doc = documents.get(docId);
        if (doc == null) return CompletableFuture.completedFuture(null);
        long version = doc.version;
        Source source = new Source(doc.path, doc.text);
        return CompletableFuture.supplyAsync(() -> ask.apply(doc, source), services.worker)
                .thenApplyAsync(r -> isOpen(doc) && doc.version == version ? r : null, services.ui);
    }

    // ==========================================
    // ブロックの操作
    // ==========================================

    /** ブロックの操作（B8.4）。 */
    public CompletableFuture<Edited> apply(String docId, BlockEdit.Op op) {
        return run(docId, (doc, a) -> {
            BlockEdit.Result r = BlockEdit.apply(a.tree(), op);
            if (r.ok()) return Plan.edit(r.text(), after -> BlockRoots.change(a.tree(), after, op), null);
            return new Plan(new Edited(false, false, r.reason(), r.detail() == null ? "" : r.detail(), r.diagnostics(), r.attempted()),
                    null, null, null, null);
        });
    }

    /** 名前の変更。根の名前なら、座標を新しい鍵へ引き継ぐ。 */
    public CompletableFuture<Edited> rename(String docId, int node, String name) {
        return run(docId, (doc, a) -> refactored(services.engine.rename(context(doc), a.tree(), node, name),
                after -> BlockRoots.renamed(a.tree(), after)));
    }

    /** 関数への切り出し（並び {@code list} の {@code from}〜{@code to} 番目）。 */
    public CompletableFuture<Edited> extract(String docId, String list, int from, int to, String name) {
        return run(docId, (doc, a) -> refactored(services.engine.extract(context(doc), a.tree(), list, from, to, name),
                after -> BlockRoots.extracted(a.tree(), after, list)));
    }

    private static Plan refactored(Refactor.Result r, Function<BlockTree, BlockRoots.Change> change) {
        return r.ok() ? Plan.edit(r.text(), change, null) : Plan.refuse(r.reason(), r.detail());
    }

    /** 運んでいるブロックを離したときに起きること。ドラッグの途中の見せ方に使う（文字は変えない。後の問い合わせがあれば null）。 */
    public CompletableFuture<BlockDrop.Outcome> preview(String docId, BlockDrop.Dragged what, BlockDrop.Target where) {
        Document doc = documents.get(docId);
        if (doc == null || !doc.isCurrent()) return CompletableFuture.completedFuture(new BlockDrop.Refuse("stale_view", ""));
        long version = doc.version;
        long number = ++doc.previews;
        EditorEngine.Analyzed a = doc.shown;
        CompletableFuture<BlockDrop.Outcome> out = new CompletableFuture<>();
        services.worker.execute(() -> {
            if (doc.previews != number) { // 運ぶのが先に進んだ
                services.ui.execute(() -> out.complete(null));
                return;
            }
            BlockDrop.Outcome judged;
            try {
                judged = judge(doc, a).judge(what, where);
            } catch (RuntimeException e) {
                judged = new BlockDrop.Refuse("internal", e.toString());
            }
            BlockDrop.Outcome result = judged;
            services.ui.execute(() -> out.complete(isOpen(doc) && doc.version == version && doc.previews == number ? result : null));
        });
        return out;
    }

    /** 離した。{@link #preview} と同じ判定で、移動・追加・消す・位置の変更・新しい根を行う。 */
    public CompletableFuture<Edited> drop(String docId, BlockDrop.Dragged what, BlockDrop.Target where) {
        return run(docId, (doc, a) -> switch (judge(doc, a).judge(what, where)) {
            case BlockDrop.Edit e -> Plan.edit(e.text(), after -> BlockRoots.change(a.tree(), after, e.op()), null);
            case BlockDrop.Vanish v when v.text() == null -> new Plan(Edited.done(false), null, null, null, null);
            case BlockDrop.Vanish v -> Plan.edit(v.text(), after -> BlockRoots.change(a.tree(), after, v.op()), null);
            case BlockDrop.NewRoot n -> Plan.edit(n.text(), after -> BlockRoots.change(a.tree(), after, n.op()), n.at());
            case BlockDrop.Place p -> Plan.place(p.key(), p.at());
            case BlockDrop.Refuse r -> Plan.refuse(r.reason(), r.detail());
        });
    }

    private BlockDrop judge(Document doc, EditorEngine.Analyzed a) {
        Drops d = doc.drops;
        if (d == null || d.of() != a) {
            d = new Drops(a, new BlockDrop(a.tree(), a.analysis().check(), a.view(), services.engine.declarations(context(doc))));
            doc.drops = d;
        }
        return d.judge();
    }

    /** 根を自動の並べ方に戻す（「整頓」）。 */
    public void tidy(String docId) {
        Document doc = documents.get(docId);
        if (doc == null || !doc.isCurrent()) return;
        moved(doc, RootLayout.arrange(items(doc.shown)));
    }

    private void moved(Document doc, RootLayout layout) {
        doc.layout = layout;
        if (services.drafts.get(scope, doc.id) != null) remember(doc);
        listener.changed(doc, Change.LAYOUT);
    }

    private CompletableFuture<Edited> run(String docId, java.util.function.BiFunction<Document, EditorEngine.Analyzed, Plan> work) {
        Document doc = documents.get(docId);
        if (doc == null) return CompletableFuture.completedFuture(Edited.refused("unknown_document", docId));
        if (!doc.isCurrent()) return CompletableFuture.completedFuture(Edited.refused("stale_view", ""));
        if (doc.busy) return CompletableFuture.completedFuture(Edited.refused("busy", ""));
        doc.busy = true;
        long version = doc.version;
        EditorEngine.Analyzed before = doc.shown;
        CompletableFuture<Edited> out = new CompletableFuture<>();
        services.worker.execute(() -> {
            Plan planned;
            EditorEngine.Analyzed analyzed = null;
            BlockRoots.Change change = null;
            try {
                planned = work.apply(doc, before);
                if (planned.text() != null) {
                    analyzed = services.engine.analyze(context(doc), doc.path, planned.text(), true);
                    change = planned.change().apply(analyzed.tree());
                }
            } catch (RuntimeException e) {
                planned = Plan.refuse("internal", e.toString());
            }
            Plan plan = planned;
            EditorEngine.Analyzed after = analyzed;
            BlockRoots.Change roots = change;
            services.ui.execute(() -> {
                doc.busy = false;
                out.complete(finish(doc, version, plan, after, roots));
            });
        });
        return out;
    }

    private Edited finish(Document doc, long version, Plan plan, EditorEngine.Analyzed after, BlockRoots.Change roots) {
        if (!isOpen(doc) || doc.version != version) return Edited.refused("stale", ""); // 待つ間の入力を上書きしない
        if (plan.refusal() != null) return plan.refusal();
        if (plan.text() == null) {
            moved(doc, doc.layout.with(plan.placeKey(), plan.at()));
            return Edited.done(false);
        }
        if (plan.text().equals(doc.text)) return Edited.done(false);
        doc.history.operation(doc.text, plan.text(), doc.layout, roots.match());
        RootLayout layout = doc.layout.rekey(roots.match());
        if (plan.at() != null && !roots.added().isEmpty()) layout = layout.with(roots.added().get(0), plan.at());
        doc.nextLayout = layout;
        setText(doc, plan.text());
        accept(doc, after);
        listener.changed(doc, Change.TEXT);
        return Edited.done(true);
    }

    // ==========================================
    // 元に戻す
    // ==========================================

    /** 1 段戻す（戻せなければ false）。消したブロックも、消した根の位置も戻る。 */
    public boolean undo(String docId) {
        return step(docId, doc -> doc.history.undo(doc.latestLayout()));
    }

    public boolean redo(String docId) {
        return step(docId, doc -> doc.history.redo(doc.latestLayout()));
    }

    private boolean step(String docId, Function<Document, EditHistory.State> move) {
        Document doc = documents.get(docId);
        EditHistory.State s = doc == null ? null : move.apply(doc);
        if (s == null) return false;
        doc.nextLayout = s.layout();
        setText(doc, s.text());
        listener.changed(doc, Change.TEXT);
        analyze(doc);
        return true;
    }

    // ==========================================
    // 保存
    // ==========================================

    /**
     * 保存する。誤りのある版は保存しない。保存した文字は正規形で、待つ間に入力がなければ今の文字も正規形に置き換える
     * （根の座標は鍵で引き継ぐ）。応答がなければ {@code unknown}（送り直さない）。
     */
    public CompletableFuture<SaveResult> save(String docId) {
        Document doc = documents.get(docId);
        if (doc == null) return CompletableFuture.completedFuture(SaveResult.refused("unknown_document"));
        if (doc.saving) return CompletableFuture.completedFuture(SaveResult.refused("busy"));
        doc.saving = true;
        doc.history.endTyping();
        String text = doc.text;
        String base = doc.baseRevision;
        CompletableFuture<SaveResult> out = new CompletableFuture<>();
        Consumer<Supplier<SaveResult>> reply = r -> services.ui.execute(() -> {
            doc.saving = false;
            out.complete(r.get());
        });
        services.worker.execute(() -> {
            EditorEngine.Checked checked;
            try {
                checked = services.engine.check(context(doc), doc.path, text);
            } catch (RuntimeException e) {
                reply.accept(() -> SaveResult.refused("internal"));
                return;
            }
            if (checked.formatted() == null) {
                reply.accept(() -> new SaveResult(false, checked.reason(), "", checked.analysis().diagnostics()));
                return;
            }
            bounded(() -> services.store.save(doc.workspace, doc.path, checked.formatted(), base)).whenComplete((saved, error) -> reply.accept(() -> {
                if (error != null || saved == null) return SaveResult.refused("unknown");
                if (!saved.saved()) return new SaveResult(false, saved.reason(), saved.revision(), List.of());
                saved(doc, text, checked.formatted(), base, saved.revision());
                return new SaveResult(true, "", saved.revision(), List.of());
            }));
        });
        return out;
    }

    private void saved(Document doc, String sent, String formatted, String base, String revision) {
        if (!isOpen(doc)) {
            services.drafts.saved(scope, doc.id, sent, base, revision);
            // 待つ間に開き直していれば、その文書の基準も進める（自分の保存と競合しないように）
            Document reopened = documents.get(doc.id);
            if (reopened != null && reopened.baseRevision.equals(base)) {
                reopened.baseRevision = revision;
                reopened.savedText = formatted;
                listener.changed(reopened, Change.SAVED);
            }
            return;
        }
        doc.savedText = formatted;
        doc.baseRevision = revision;
        boolean replace = doc.text.equals(sent) && !sent.equals(formatted);
        if (replace) {
            doc.history.operation(sent, formatted, doc.latestLayout(), null);
            setText(doc, formatted);
        } else {
            remember(doc);
        }
        listener.changed(doc, Change.SAVED);
        if (replace) {
            listener.changed(doc, Change.TEXT);
            analyze(doc);
        }
    }

    /** 競合したとき、相手の保存を上書きすると利用者が決めた（次の {@link #save} の基準を今の版にする）。 */
    public void acceptRevision(String docId, String revision) {
        Document doc = documents.get(docId);
        if (doc == null) return;
        doc.baseRevision = revision;
        if (services.drafts.get(scope, docId) != null) remember(doc);
    }

    /** 保存先の応答を期限付きで待つ（元の future には触らない）。 */
    private <T> CompletableFuture<T> bounded(Supplier<CompletableFuture<T>> request) {
        CompletableFuture<T> f;
        try {
            f = request.get().copy();
        } catch (RuntimeException e) {
            f = CompletableFuture.failedFuture(e);
        }
        return f.orTimeout(services.storeTimeoutMs, TimeUnit.MILLISECONDS);
    }

    private static boolean isPermission(Throwable e) {
        Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
        return cause != null && "permission".equals(cause.getMessage());
    }
}
