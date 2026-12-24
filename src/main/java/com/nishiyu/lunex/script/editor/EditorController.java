package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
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
import com.nishiyu.lunex.script.lang.edit.SignatureEdit;
import com.nishiyu.lunex.script.lang.edit.RootLayout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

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
    public record Services(EditorEngine engine, ScriptEditorService.ProgramStore store, EditorDrafts drafts,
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
     * {@code revision} は保存した版か、{@code conflict} なら保存先の今の版。{@code affected} は、保存した補助クラスを使っていて、保存した
     * 実行状態を戻せなくなるプログラム（PC-7b）。
     */
    public record SaveResult(boolean ok, String reason, String revision, List<Diagnostic> diagnostics, List<EditorEngine.Affected> affected) {
        static SaveResult refused(String reason) {
            return new SaveResult(false, reason, "", List.of(), List.of());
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
        /** 利用者がまだ根を置いていない（すべて自動の並べ方のまま。{@link EditorController#fit} で並べ直してよい）。 */
        private boolean arranged;
        /** 高さの見積もりで置いた根（描いた高さが分かったら置き直す）。 */
        private final java.util.Set<String> estimated = new java.util.HashSet<>();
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
            this.arranged = layout.keys().isEmpty();
        }

        public String id() {
            return id;
        }

        /** ホスト（{@code .cs} 以外の文字のファイルなら null）。 */
        public HostKind host() {
            return host;
        }

        /** {@code .cs} 以外の文字のファイルか（解析・ブロック・書式化をしない。PI-1）。 */
        public boolean isPlain() {
            return host == null;
        }

        public String path() {
            return path;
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
            return analyzed == null ? List.of() : analyzed.diagnostics();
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

        /**
         * ブロックに出す診断（{@link #blocks} の文字のもの）を、付け先のノードごとに分ける（PI-2）。描いていない部品（ラベルで見えない名前など）の
         * 診断は、最も近い外側の、描いてあるノードに付ける。どこにもなければ入らない（問題の一覧には出る）。
         *
         * @param drawn 画面に描いたノードか
         */
        public Map<Integer, List<Diagnostic>> blockProblems(java.util.function.IntPredicate drawn) {
            Map<Integer, List<Diagnostic>> out = new HashMap<>();
            if (shown == null) return out;
            for (Diagnostic d : shown.diagnostics()) {
                int node = blockOf(d, drawn);
                if (node >= 0) out.computeIfAbsent(node, k -> new ArrayList<>()).add(d);
            }
            return out;
        }

        /** 診断の付け先（{@link #blockProblems} と同じ規則。なければ負）。 */
        public int blockOf(Diagnostic d, java.util.function.IntPredicate drawn) {
            if (shown == null) return -1;
            BlockTree tree = shown.tree();
            com.nishiyu.lunex.script.lang.syntax.Ast.Node n = tree.node(BlockView.nodeOf(tree, d));
            while (n != null && !drawn.test(tree.id(n))) n = tree.parent(n);
            return n == null ? -1 : tree.id(n);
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
    /** ワークスペースのファイル（保存されている内容。開いたとき・保存するときに読み直す。PC-7b）。 */
    private volatile List<Source> files = List.of();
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
     * <p>{@code .cs} 以外の文字のファイル（{@code .html} など）も同じように開ける。下書き・元に戻す・版を比べる保存は同じで、解析と書式化を
     * しない（PI-1）。
     *
     * @param host ホストの名前（空なら、書いてある基底のクラスか、置き場所で決める。{@link EditorSession#hostFor}）
     */
    public CompletableFuture<Opened> open(String docId, String host) {
        return load(docId, host, true);
    }

    /** 下書きを捨てて、保存されている内容を読み直す。読めなければ、下書きも今の文字もそのまま。 */
    public CompletableFuture<Opened> reload(String docId) {
        Document doc = documents.get(docId);
        return load(docId, doc == null || doc.host == null ? "" : doc.host.id(), false);
    }

    private CompletableFuture<Opened> load(String docId, String hostName, boolean keepDraft) {
        String[] target;
        HostKind named;
        try {
            if (session.isClosed()) return CompletableFuture.completedFuture(Opened.failed("session_closed"));
            target = session.resolveFile(docId);
            if (!target[0].equals(session.workspace())) return CompletableFuture.completedFuture(Opened.failed("outside_workspace")); // 補助クラスは 1 つの置き場所で探す
            named = hostName.isEmpty() ? null : session.hostNamed(hostName, docId);
        } catch (EditorRefusal r) {
            return CompletableFuture.completedFuture(Opened.failed(r.reason));
        }
        int epoch = session.epoch();
        long ticket = ++tickets;
        opening.put(docId, ticket);
        CompletableFuture<List<Source>> sources = bounded(() -> services.store.sources(target[0]));
        return bounded(() -> services.store.load(target[0], target[1])).thenCombine(sources, Map::entry).handleAsync((both, error) -> {
            ScriptEditorService.Loaded loaded = both == null ? null : both.getKey();
            if (session.isClosed() || session.epoch() != epoch || opening.getOrDefault(docId, 0L) != ticket) return Opened.failed("stale");
            opening.remove(docId);
            if (error != null || loaded == null) return Opened.failed(ScriptEditorService.reasonOf(error));
            setFiles(EditorEngine.usable(target[0], both.getValue()), docId);
            return opened(docId, target, named, loaded, keepDraft);
        }, services.ui);
    }

    private Opened opened(String docId, String[] target, HostKind named, ScriptEditorService.Loaded loaded, boolean keepDraft) {
        drop(docId);
        EditorDrafts.Draft draft = keepDraft ? services.drafts.get(scope, docId) : null;
        boolean restored = draft != null && !draft.text().equals(loaded.text());
        if (!restored) services.drafts.remove(scope, docId);
        boolean isNew = !restored && loaded.text().isEmpty();
        HostKind host = !ProgramFiles.isLunexScript(target[1]) ? null
                : named != null ? named : session.hostFor(target[0], restored ? draft.text() : loaded.text());
        String text = restored ? draft.text() : !isNew ? loaded.text() : host == null ? "" : ScriptEditorService.template(host, target[1]);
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
        files = List.of();
        session.retarget(workspace, lockedFile);
    }

    private void drop(String docId) {
        Document doc = documents.remove(docId);
        if (doc == null) return;
        cancelTimer(doc);
        listener.changed(doc, Change.CLOSED);
    }

    /**
     * ファイルの一覧。{@code unreadable} は、そのうち文字として読めないもの。一覧を読めなければ {@code reason}（{@code permission}・
     * {@code load_failed}・{@code stale}）。
     */
    public record Listed(List<String> names, Set<String> unreadable, String reason) {
        static Listed failed(String reason) {
            return new Listed(List.of(), Set.of(), reason);
        }
    }

    /** 編集対象のワークスペースのファイルの名前（名前の順。フォルダーは末尾が {@code /}）。 */
    public CompletableFuture<Listed> files() {
        int epoch = session.epoch();
        String workspace = session.workspace();
        return bounded(() -> services.store.files(workspace)).handleAsync((entries, error) -> {
            if (session.isClosed() || session.epoch() != epoch) return Listed.failed("stale");
            if (error != null || entries == null) return Listed.failed(ScriptEditorService.reasonOf(error));
            return new Listed(entries.stream().map(WorkspaceFiles.Entry::name).sorted().toList(),
                    entries.stream().filter(e -> !e.text()).map(WorkspaceFiles.Entry::name).collect(Collectors.toSet()), "");
        }, services.ui);
    }

    /** 未保存の下書きがある文書の ID（編集対象のワークスペースのもの）。 */
    public java.util.Set<String> drafts() {
        return services.drafts.ids(scope, session.workspace() + "/");
    }

    /**
     * ファイルを消し、文書と下書きも捨てる。消せなかった・応答がなければ、文書も下書きもそのままで、その理由（{@code bad_name}・
     * {@code permission}・{@code unknown} など）を返す。消せたら空。
     */
    public CompletableFuture<String> delete(String docId) {
        String[] target;
        try {
            target = session.resolveFile(docId);
        } catch (EditorRefusal r) {
            return CompletableFuture.completedFuture(r.reason);
        }
        if (!target[0].equals(session.workspace())) return CompletableFuture.completedFuture("outside_workspace");
        int epoch = session.epoch();
        return bounded(() -> services.store.delete(target[0], target[1])).handleAsync((r, error) -> {
            if (error != null || r == null) return "unknown";
            if (!r.saved()) return r.reason();
            services.drafts.remove(scope, docId);
            if (session.epoch() != epoch) return "";
            close(docId);
            setFiles(EditorEngine.with(files, target[1], null), docId);
            return "";
        }, services.ui);
    }

    /** ワークスペースの内容を入れ替え、変わっていれば、開いているほかの文書（{@code except} 以外）を調べ直す。 */
    private void setFiles(List<Source> next, String except) {
        boolean same = files.size() == next.size();
        for (int i = 0; same && i < next.size(); i++) {
            same = files.get(i).name().equals(next.get(i).name()) && files.get(i).text().equals(next.get(i).text());
        }
        files = next;
        if (same) return;
        for (Document d : List.copyOf(documents.values())) if (!d.id.equals(except)) analyze(d);
    }

    private EditorEngine.Target target(Document doc) {
        return new EditorEngine.Target(context(doc), doc.workspace, doc.path, files);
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
        if (doc.isPlain()) return;
        long version = doc.version;
        String text = doc.text;
        services.worker.execute(() -> {
            if (doc.version != version) return; // もう古い
            EditorEngine.Analyzed a = null;
            String error = null;
            try {
                a = services.engine.analyze(target(doc), text, true);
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
        RootLayout before = doc.latestLayout();
        doc.layout = before.settle(items(a));
        for (String key : doc.layout.keys()) if (before.at(key) == null) doc.estimated.add(key);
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
        return query(docId, (doc, source) -> services.engine.complete(target(doc), source, offset));
    }

    /** 説明（名前の上でないか、待つ間に文字が変わったなら null）。 */
    public CompletableFuture<Hover.Info> hover(String docId, int offset) {
        return query(docId, (doc, source) -> services.engine.hover(target(doc), source, offset));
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

    /**
     * 名前の変更。根の名前なら、座標を新しい鍵へ引き継ぐ。補助クラスの名前で、ほかのファイルも変わるなら {@code other_files}
     * （{@code detail} はその名前）で拒む。利用者に確かめてから {@link #renameEverywhere} を呼ぶ。
     */
    public CompletableFuture<Edited> rename(String docId, int node, String name) {
        return here(docId, (t, tree) -> services.engine.rename(t, tree, node, name));
    }

    /**
     * メソッドの引数を足す・消す・並べ替え、ラベルを変える（PK-3）。{@code node} は宣言か、メソッドの名前。呼び出しもすべて直す。ほかのファイルも
     * 変わるなら、{@link #rename} と同じく {@code other_files} で拒む。確かめてから {@link #reshapeEverywhere} を呼ぶ。
     */
    public CompletableFuture<Edited> reshape(String docId, int node, SignatureEdit.Change change) {
        return here(docId, (t, tree) -> services.engine.reshape(t, tree, node, change));
    }

    private CompletableFuture<Edited> here(String docId, BiFunction<EditorEngine.Target, BlockTree, Refactor.Everywhere> work) {
        return run(docId, (doc, a) -> {
            Refactor.Everywhere e = work.apply(target(doc), a.tree());
            if (!e.ok()) return Plan.refuse(e.reason(), e.detail());
            List<String> others = e.others(doc.path);
            if (!others.isEmpty()) return Plan.refuse("other_files", String.join(", ", others));
            return Plan.edit(e.texts().get(doc.path), after -> BlockRoots.renamed(a.tree(), after), null);
        });
    }

    /** 名前を変えて保存した文書の、新しい文字と根の対応（作業のスレッドで作る）。 */
    private record Renamed(Document doc, String text, Map<String, String> roots) {
    }

    /**
     * 補助クラスの名前を、使っているすべてのファイルで変えて、まとめて保存する（PC-7b）。変えるファイルに未保存の変更があれば {@code unsaved}
     * （{@code detail} はその名前）で拒む。版が 1 つでも違えば（{@code conflict:ファイル}）、どのファイルも変わらない。元に戻す操作は、
     * 開いている文書の文字だけを戻す。
     */
    public CompletableFuture<Edited> renameEverywhere(String docId, int node, String name) {
        return everywhere(docId, (t, tree) -> services.engine.rename(t, tree, node, name));
    }

    /** {@link #reshape} をすべてのファイルに行い、まとめて保存する（PK-3）。約束は {@link #renameEverywhere} と同じ。 */
    public CompletableFuture<Edited> reshapeEverywhere(String docId, int node, SignatureEdit.Change change) {
        return everywhere(docId, (t, tree) -> services.engine.reshape(t, tree, node, change));
    }

    private CompletableFuture<Edited> everywhere(String docId, BiFunction<EditorEngine.Target, BlockTree, Refactor.Everywhere> work) {
        Document doc = documents.get(docId);
        if (doc == null) return CompletableFuture.completedFuture(Edited.refused("unknown_document", docId));
        if (!doc.isCurrent()) return CompletableFuture.completedFuture(Edited.refused("stale_view", ""));
        if (!session.lockedFile().isEmpty()) return CompletableFuture.completedFuture(Edited.refused("locked", session.lockedFile()));
        for (Document d : documents.values()) if (d.busy || d.saving) return CompletableFuture.completedFuture(Edited.refused("busy", d.path));
        BlockTree tree = doc.shown.tree();
        List<Document> open = List.copyOf(documents.values());
        Map<Document, String> texts = new HashMap<>();
        for (Document d : open) {
            texts.put(d, d.text);
            d.saving = true;
        }
        CompletableFuture<Edited> out = new CompletableFuture<>();
        Consumer<Supplier<Edited>> reply = r -> services.ui.execute(() -> {
            open.forEach(d -> d.saving = false);
            out.complete(r.get());
        });
        bounded(() -> services.store.sources(doc.workspace)).whenCompleteAsync((sources, error) -> {
            if (error != null) {
                reply.accept(() -> Edited.refused("load_failed", ""));
                return;
            }
            try {
                List<Source> now = EditorEngine.usable(doc.workspace, sources);
                Refactor.Everywhere e = work.apply(new EditorEngine.Target(context(doc), doc.workspace, doc.path, now), tree);
                if (!e.ok()) {
                    reply.accept(() -> Edited.refused(e.reason(), e.detail()));
                    return;
                }
                List<Renamed> renamed = new ArrayList<>();
                for (Document d : open) {
                    String text = e.texts().get(d.path);
                    if (text == null) continue;
                    if (now.stream().noneMatch(f -> f.name().equals(d.path) && f.text().equals(texts.get(d)))) {
                        reply.accept(() -> Edited.refused("unsaved", d.path));
                        return;
                    }
                    BlockTree before = EditorEngine.tree(d.path, texts.get(d));
                    renamed.add(new Renamed(d, text, BlockRoots.renamed(before, EditorEngine.tree(d.path, text)).match()));
                }
                List<ScriptEditorService.FileChange> changes = ScriptEditorService.changes(e, now);
                bounded(() -> services.store.saveAll(doc.workspace, changes)).whenComplete((saved, failure) -> reply.accept(() -> {
                    if (failure != null || saved == null) return Edited.refused("unknown", "");
                    if (!saved.saved()) return Edited.refused(saved.reason(), "");
                    List<Source> next = now;
                    for (ScriptEditorService.FileChange c : changes) next = EditorEngine.with(next, c.path(), c.text());
                    setFiles(next, "");
                    for (Renamed r : renamed) renamed(r, texts.get(r.doc()));
                    return Edited.done(true);
                }));
            } catch (RuntimeException e) {
                reply.accept(() -> Edited.refused("internal", e.toString()));
            }
        }, services.worker);
        return out;
    }

    private void renamed(Renamed r, String sent) {
        Document doc = r.doc();
        String base = doc.baseRevision;
        String revision = ProgramFiles.revision(r.text());
        if (!isOpen(doc)) {
            services.drafts.saved(scope, doc.id, sent, base, revision);
            return;
        }
        doc.savedText = r.text();
        doc.baseRevision = revision;
        if (doc.text.equals(sent)) {
            RootLayout layout = doc.latestLayout();
            doc.history.operation(sent, r.text(), layout, r.roots());
            doc.nextLayout = layout.rekey(r.roots());
            setText(doc, r.text());
            listener.changed(doc, Change.TEXT);
            analyze(doc);
        } else {
            remember(doc); // 待つ間に入力があった: 入力を残す（未保存のまま）
        }
        listener.changed(doc, Change.SAVED);
    }

    /** 関数への切り出し（並び {@code list} の {@code from}〜{@code to} 番目）。 */
    public CompletableFuture<Edited> extract(String docId, String list, int from, int to, String name) {
        return makeBlock(docId, list, from, to, name, null);
    }

    /**
     * 「ブロックにする」（PK-3）: 切り出した関数にラベルを付ける。ラベルにない引数は後ろに足す。{@code label} が null なら、ラベルのない
     * ただの関数。
     */
    public CompletableFuture<Edited> makeBlock(String docId, String list, int from, int to, String name, String label) {
        return run(docId, (doc, a) -> refactored(services.engine.extract(target(doc), a.tree(), list, from, to, name, label),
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
            d = new Drops(a, new BlockDrop(a.tree(), a.analysis().check(), a.view(), files, services.engine.declarations(context(doc))));
            doc.drops = d;
        }
        return d.judge();
    }

    /** 根を自動の並べ方に戻す（「整頓」）。 */
    public void tidy(String docId) {
        Document doc = documents.get(docId);
        if (doc == null || !doc.isCurrent()) return;
        doc.arranged = true;
        moved(doc, RootLayout.arrange(items(doc.shown)));
    }

    /**
     * 描いた根の高さ（鍵 → px）に座標を合わせる（PI-2。描き直した後と、ラベルの表示・折りたたみを切り替えた後に画面が呼ぶ）。
     *
     * <p>利用者がまだ根を 1 つも置いていなければ、すべてを自動で並べ直す。置いていれば、見積もりの高さで置いた根を置き直し、左端の列で
     * 重なった根を下へずらすだけにする。高さの分からない根は見積もりで数える。
     */
    public void fit(String docId, Map<String, Integer> heights) {
        Document doc = documents.get(docId);
        if (doc == null || doc.shown == null || doc.nextLayout != null) return;
        List<RootLayout.Item> items = items(doc.shown).stream().map(i -> new RootLayout.Item(i.key(), heights.getOrDefault(i.key(), i.height()))).toList();
        RootLayout next = doc.arranged ? RootLayout.arrange(items) : doc.layout.without(doc.estimated).spread(items).settle(items);
        doc.estimated.clear();
        if (!next.equals(doc.layout)) moved(doc, next);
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
                    analyzed = services.engine.analyze(target(doc), planned.text(), true);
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
            doc.arranged = false;
            doc.estimated.remove(plan.placeKey());
            moved(doc, doc.layout.with(plan.placeKey(), plan.at()));
            return Edited.done(false);
        }
        if (plan.text().equals(doc.text)) return Edited.done(false);
        doc.history.operation(doc.text, plan.text(), doc.layout, roots.match());
        RootLayout layout = doc.layout.rekey(roots.match());
        if (plan.at() != null && !roots.added().isEmpty()) {
            layout = layout.with(roots.added().get(0), plan.at());
            doc.arranged = false;
        }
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
        if (doc.isPlain() && text.length() > EditorEngine.MAX_TEXT_LENGTH) {
            doc.saving = false;
            return CompletableFuture.completedFuture(SaveResult.refused("too_large"));
        }
        CompletableFuture<SaveResult> out = new CompletableFuture<>();
        Consumer<Supplier<SaveResult>> reply = r -> services.ui.execute(() -> {
            doc.saving = false;
            out.complete(r.get());
        });
        if (doc.isPlain()) { // 検査も書式化もしない
            bounded(() -> services.store.save(doc.workspace, doc.path, text, base)).whenComplete((saved, error) -> reply.accept(() -> {
                if (error != null || saved == null) return SaveResult.refused("unknown");
                if (!saved.saved()) return new SaveResult(false, saved.reason(), saved.revision(), List.of(), List.of());
                saved(doc, text, text, base, saved.revision());
                return new SaveResult(true, "", saved.revision(), List.of(), List.of());
            }));
            return out;
        }
        bounded(() -> services.store.sources(doc.workspace)).whenCompleteAsync((sources, failed) -> {
            if (failed != null) {
                reply.accept(() -> SaveResult.refused("load_failed"));
                return;
            }
            EditorEngine.Checked checked;
            List<EditorEngine.Affected> affected;
            List<Source> now;
            try {
                now = EditorEngine.usable(doc.workspace, sources);
                EditorEngine.Target target = new EditorEngine.Target(context(doc), doc.workspace, doc.path, now);
                checked = services.engine.check(target, text);
                affected = checked.formatted() == null ? List.of() : services.engine.affected(target, checked.formatted());
            } catch (RuntimeException e) {
                reply.accept(() -> SaveResult.refused("internal"));
                return;
            }
            if (checked.formatted() == null) {
                reply.accept(() -> new SaveResult(false, checked.reason(), "", checked.analysis().ownDiagnostics(), List.of()));
                return;
            }
            bounded(() -> services.store.save(doc.workspace, doc.path, checked.formatted(), base)).whenComplete((saved, error) -> reply.accept(() -> {
                if (error != null || saved == null) return SaveResult.refused("unknown");
                if (!saved.saved()) return new SaveResult(false, saved.reason(), saved.revision(), List.of(), List.of());
                setFiles(EditorEngine.with(now, doc.path, checked.formatted()), ""); // この文書も、読み直した補助クラスで調べ直す
                saved(doc, text, checked.formatted(), base, saved.revision());
                return new SaveResult(true, "", saved.revision(), List.of(), affected);
            }));
        }, services.worker);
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

    /**
     * 今の文字を保存すると影響を受けるプログラム（保存の画面に出す。PC-7b）。補助クラスでないか、保存できない誤りがあれば空。待つ間に
     * 文字が変わったなら null。
     */
    public CompletableFuture<List<EditorEngine.Affected>> affected(String docId) {
        return query(docId, (doc, source) -> {
            EditorEngine.Checked checked = services.engine.check(target(doc), source.text());
            return checked.formatted() == null ? List.of() : services.engine.affected(target(doc), checked.formatted());
        });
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
}
