package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.script.ai.AiDefinition;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import com.nishiyu.lunex.script.editor.EditorController;
import com.nishiyu.lunex.script.editor.EditorEngine;
import com.nishiyu.lunex.script.editor.EditorSession;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import io.github.bulixengine.web.Document;
import io.github.bulixengine.web.Element;
import io.github.bulixengine.web.Event;
import io.github.bulixengine.web.EventTarget;
import io.github.bulixengine.web.HTMLInputElement;
import io.github.bulixengine.web.KeyboardEvent;
import io.github.bulixengine.web.Node;
import io.github.bulixengine.web.Window;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * ゲーム内 IDE の頁（PI-1。DESIGN_PLAN.md B §8.8）: ファイルの一覧・文字の編集・保存・診断。状態は {@link EditorController} が持ち、ここは
 * それを {@code ide.html} の DOM に描いて、操作を渡すだけにする。
 *
 * <p>Minecraft にも Enderframe にも依存しない（公開の DOM だけを使う）ので、画面なしの View で試験できる。ゲームの画面は {@link IdeScreen}。
 * {@link IdeUi} の上だけで動く。
 */
final class IdePage {

    /** 頁の外へ頼むこと。 */
    interface Shell {
        /** ブロックの編集（PI-2 まではブラウザ）で開く。ブラウザのエディタが止めてあれば false。 */
        boolean openInBrowser(String workspace, String path);

        /** クリップボードに入れる（公開の DOM にはまだ口がない）。 */
        void copy(String text);

        void close();
    }

    private static final int MAX_PROBLEMS = 200;

    private final Window window;
    private final Document dom;
    private final IdeUi ui;
    private final EditorController editor;
    private final IdeTarget target;
    private final Shell shell;
    private final Locale locale;
    private final CodeEditor code;

    private boolean alive = true;
    /** 表示している置き場所。 */
    private String workspace;
    /** 表示している文書（なければ null）。 */
    private EditorController.Document shown;
    /** 最後に頼んだ「開く」の番号（後の要求が来たら、前の結果を表示しない）。 */
    private long opening;
    private List<String> names = List.of();
    private final Map<String, Integer> carets = new HashMap<>();
    /** 新しいファイルのホスト。 */
    private HostKind newHost;
    private Runnable bannerYes;
    private Runnable bannerNo;

    IdePage(Window window, IdeUi ui, EditorController editor, IdeTarget target, Shell shell, Locale locale) {
        this.window = window;
        this.dom = window.getDocument();
        this.ui = ui;
        this.editor = editor;
        this.target = target;
        this.shell = shell;
        this.locale = locale;
        this.workspace = target.workspace();
        this.code = new CodeEditor(dom, id("scroll"), id("gutter"), id("code"), this::on, new CodeEditor.Listener() {
            @Override
            public void edited(String text) {
                if (shown == null) return;
                editor.edit(shown.id(), text);
                header();
                fileList();
                problems();
            }

            @Override
            public void undo() {
                step(true);
            }

            @Override
            public void redo() {
                step(false);
            }

            @Override
            public void copy(String text) {
                shell.copy(text);
            }

            @Override
            public void moved() {
                caret();
            }
        });
    }

    /** 頁の HTML。 */
    static String html() {
        try (InputStream in = IdePage.class.getResourceAsStream("/assets/lunex/ide/ide.html")) {
            if (in == null) throw new IllegalStateException("ide.html is missing");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 編集の層の「後から動かす」（{@code setTimeout}）。 */
    static EditorController.Timer timer(Window window, IdeUi ui) {
        return (task, delay) -> {
            int id = window.setTimeout(() -> ui.now(task), delay);
            return () -> window.clearTimeout(id);
        };
    }

    // ==========================================
    // 始まりと終わり
    // ==========================================

    void start() {
        dom.setTitle(t(IdeText.TITLE));
        label("save", IdeText.SAVE);
        label("undo", IdeText.UNDO);
        label("redo", IdeText.REDO);
        label("blocks", IdeText.BLOCKS);
        label("delete", IdeText.DELETE);
        label("close", IdeText.CLOSE);
        label("new", IdeText.NEW);
        label("refresh", IdeText.REFRESH);
        label("create", IdeText.CREATE);
        label("new-cancel", IdeText.CANCEL);
        label("new-label", IdeText.NEW_NAME);
        label("new-kind-label", IdeText.NEW_KIND);
        label("empty", IdeText.NO_FILE);
        click("save", this::save);
        click("undo", () -> step(true));
        click("redo", () -> step(false));
        click("blocks", this::openInBrowser);
        click("delete", this::askDelete);
        click("close", shell::close);
        click("new", () -> newForm(true));
        click("refresh", this::refresh);
        click("create", this::create);
        click("new-cancel", () -> newForm(false));
        click("banner-yes", () -> banner(bannerYes));
        click("banner-no", () -> banner(bannerNo));
        on(id("places"), "click", e -> choose(e, "data-workspace", this::openPlace));
        on(id("new-kinds"), "click", e -> choose(e, "data-host", h -> {
            newHost = HostKind.valueOf(h);
            newKinds();
        }));
        on(id("files"), "click", e -> choose(e, "data-path", p -> open(p, "", null)));
        on(id("problems"), "click", e -> choose(e, "data-mark", m -> code.goTo(Math.max(0, code.markAt(Integer.parseInt(m))))));
        on(id("new-name"), "keydown", e -> {
            String key = ((KeyboardEvent) e).getKey();
            if (key.equals("Enter")) create();
        });
        on(dom, "keydown", e -> {
            KeyboardEvent k = (KeyboardEvent) e;
            if ((k.isCtrlKey() || k.isMetaKey()) && !k.isAltKey() && k.getKey().equalsIgnoreCase("s")) {
                e.preventDefault();
                save();
            }
        });
        editor.setListener(this::changed);
        code.clear();
        places();
        show(null);
        refresh();
        if (!target.file().isEmpty() && ProgramFiles.isValidProgram(target.file())) open(target.file(), "", null);
    }

    /** 画面を閉じた。未保存の文字は下書きに残る。DOM には触らない。 */
    void stop() {
        if (!alive) return;
        alive = false;
        editor.closeAll();
    }

    /** 未保存の変更があるか（{@link #stop} の前に調べる）。 */
    boolean hasUnsaved() {
        return !editor.drafts().isEmpty();
    }

    private void on(EventTarget at, String type, Consumer<Event> handler) {
        at.addEventListener(type, e -> ui.now(() -> {
            if (alive) handler.accept(e);
        }));
    }

    private void click(String id, Runnable action) {
        on(id(id), "click", e -> {
            if (!id(id).hasAttribute("disabled")) action.run();
        });
    }

    /** 押した行（{@code attribute} を持つ要素）の値を渡す。 */
    private static void choose(Event e, String attribute, Consumer<String> action) {
        Node n = (Node) e.getTarget();
        Element el = n instanceof Element x ? x : n.getParentElement();
        Element row = el == null ? null : el.closest("[" + attribute + "]");
        if (row != null) action.accept(row.getAttribute(attribute));
    }

    // ==========================================
    // 置き場所とファイルの一覧
    // ==========================================

    private boolean isAi() {
        return workspace.equals(AiDefinitions.FOLDER);
    }

    private void openPlace(String next) {
        if (next.equals(workspace)) return;
        remember();
        editor.retarget(next, "");
        workspace = next;
        names = List.of();
        opening++;
        newForm(false);
        banner(null);
        show(null);
        places();
        refresh();
    }

    private void places() {
        StringBuilder sb = new StringBuilder();
        if (target.workspaces().size() > 1) {
            for (String w : target.workspaces()) {
                IdeText name = w.equals(AiDefinitions.FOLDER) ? IdeText.PLACE_AI
                        : target.kind() == EditorSession.Kind.ENTITY ? IdeText.PLACE_MOB : IdeText.PLACE_MACHINE;
                sb.append("<button data-workspace=\"").append(escape(w)).append("\"").append(w.equals(workspace) ? " class=\"on\"" : "").append(">")
                        .append(escape(t(name))).append("</button>");
            }
        }
        id("places").setInnerHTML(sb.toString());
        visible("places", !sb.isEmpty());
    }

    private void refresh() {
        editor.files().thenAccept(r -> {
            if (!alive || r.reason().equals("stale")) return;
            if (!r.reason().isEmpty()) {
                message(IdeText.reason(locale, r.reason(), isAi()), true);
                return;
            }
            names = r.names();
            fileList();
        });
    }

    private void fileList() {
        String prefix = workspace + "/";
        TreeSet<String> dirty = new TreeSet<>();
        for (String id : editor.drafts()) dirty.add(id.substring(prefix.length()));
        if (shown != null && shown.isDirty()) dirty.add(shown.path()); // 作ったばかりで、まだ下書きのない文書
        TreeSet<String> all = new TreeSet<>(java.util.Comparator.comparing((String n) -> n.contains("/") ? n.substring(0, n.lastIndexOf('/') + 1) : "")
                .thenComparing(java.util.Comparator.naturalOrder()));
        for (String n : names) if (!n.endsWith("/")) all.add(n);
        all.addAll(dirty); // まだ保存していない新しいファイル
        if (shown != null) all.add(shown.path());
        StringBuilder sb = new StringBuilder();
        String dir = "";
        for (String n : all) {
            int slash = n.lastIndexOf('/') + 1;
            if (!n.substring(0, slash).equals(dir)) {
                dir = n.substring(0, slash);
                sb.append("<div class=\"dir\">").append(escape(dir)).append("</div>");
            }
            sb.append("<div class=\"file").append(slash > 0 ? " in" : "").append(shown != null && shown.path().equals(n) ? " on" : "").append("\" data-path=\"")
                    .append(escape(n)).append("\">").append(dirty.contains(n) ? "● " : "").append(escape(n.substring(slash))).append("</div>");
        }
        if (all.isEmpty()) sb.append("<div class=\"none\">").append(escape(t(IdeText.NO_FILES))).append("</div>");
        set("files", sb.toString());
    }

    // ==========================================
    // 開く・新しいファイル・消す
    // ==========================================

    /** 開く。保存していない変更があって開いたままの文書なら、読み直さずに表示する（元に戻す操作も続けられる）。 */
    private void open(String path, String host, String note) {
        String docId = workspace + "/" + path;
        long ticket = ++opening;
        remember();
        EditorController.Document known = editor.document(docId);
        if (known != null && known.isDirty()) {
            banner(null);
            show(known);
            message(note != null ? note : t(IdeText.OPENED, path), false);
            return;
        }
        message(t(IdeText.LOADING, path), false);
        editor.open(docId, host).thenAccept(o -> {
            if (!alive || ticket != opening || o.reason().equals("stale")) return;
            if (!o.ok()) {
                message(IdeText.reason(locale, o.reason(), isAi()), true);
                return;
            }
            banner(null);
            show(o.doc());
            if (o.restoredDraft()) {
                ask(t(o.staleBase() ? IdeText.DRAFT_STALE : IdeText.DRAFT, path), IdeText.DISCARD, () -> reload(docId), IdeText.KEEP, null);
                message(t(IdeText.OPENED, path), false);
            } else {
                message(note != null ? note : t(o.isNew() ? IdeText.NEW_FILE : IdeText.OPENED, path), false);
            }
        });
    }

    /** 下書きを捨てて、保存されている内容を読み直す。 */
    private void reload(String docId) {
        long ticket = ++opening;
        editor.reload(docId).thenAccept(o -> {
            if (!alive || ticket != opening || o.reason().equals("stale")) return;
            if (o.ok()) show(o.doc());
            message(o.ok() ? t(IdeText.OPENED, o.doc().path()) : IdeText.reason(locale, o.reason(), isAi()), !o.ok());
        });
    }

    private void remember() {
        if (shown != null) carets.put(shown.id(), code.selection().focus());
    }

    private void newForm(boolean on) {
        visible("new-form", on);
        if (!on) return;
        newHost = isAi() ? HostKind.AI : target.kind().hosts().get(0);
        newKinds();
        input("new-name").setValue("");
        input("new-name").focus();
    }

    private List<HostKind> newHosts() {
        return target.kind().hosts().stream().filter(h -> (h == HostKind.AI) == isAi()).toList();
    }

    private void newKinds() {
        StringBuilder sb = new StringBuilder();
        for (HostKind h : newHosts()) {
            sb.append("<button data-host=\"").append(h.name()).append("\"").append(h == newHost ? " class=\"on\"" : "").append(">")
                    .append(escape(t(hostName(h)))).append("</button>");
        }
        set("new-kinds", sb.toString());
        visible("new-kind-area", newHosts().size() > 1);
    }

    private void create() {
        String name = ProgramFiles.withKnownExtension(input("new-name").getValue().trim());
        if (!ProgramFiles.isValidProgram(name) || name.endsWith("/")) {
            message(IdeText.reason(locale, "bad_name", isAi()), true);
            return;
        }
        if (isAi() && AiDefinitions.idOfWorldFile(name) == null) {
            message(t(IdeText.R_BAD_AI_NAME), true);
            return;
        }
        newForm(false);
        if (names.contains(name)) open(name, "", t(IdeText.EXISTS, name)); // ホストは書いてある内容で決まる
        else open(name, ProgramFiles.isLunexScript(name) ? newHost.id() : "", null);
    }

    private void askDelete() {
        if (shown == null) return;
        String docId = shown.id();
        String path = shown.path();
        ask(t(IdeText.CONFIRM_DELETE, path), IdeText.DELETE, () -> editor.delete(docId).thenAccept(reason -> {
            if (!alive) return;
            if (!reason.isEmpty()) {
                message(IdeText.reason(locale, reason, isAi()), true);
                return;
            }
            carets.remove(docId);
            names = names.stream().filter(n -> !n.equals(path)).toList();
            if (shown != null && shown.id().equals(docId)) show(null);
            message(t(IdeText.DELETED, path), false);
            refresh();
        }), IdeText.CANCEL, null);
    }

    private void openInBrowser() {
        if (shown == null) return;
        if (shown.isDirty()) {
            message(t(IdeText.SAVE_FIRST), true);
            return;
        }
        boolean opened = shell.openInBrowser(workspace, shown.path());
        message(t(opened ? IdeText.IN_BROWSER : IdeText.NO_BROWSER), !opened);
    }

    // ==========================================
    // 保存・元に戻す
    // ==========================================

    private void save() {
        if (shown == null) return;
        EditorController.Document doc = shown;
        banner(null);
        message(t(IdeText.SAVING), false);
        editor.save(doc.id()).thenAccept(r -> {
            if (!alive) return;
            boolean front = shown == doc;
            if (r.ok()) {
                message(t(IdeText.SAVED, doc.path()), false);
                if (!r.affected().isEmpty()) {
                    StringBuilder sb = new StringBuilder(t(IdeText.AFFECTED));
                    for (EditorEngine.Affected a : r.affected()) {
                        sb.append("\n• ").append(a.path());
                        if (a.error() != null) sb.append(" ").append(a.at()).append(" ").append(a.error().message(locale));
                    }
                    ask(sb.toString(), IdeText.KEEP, null, null, null);
                    text("banner-yes", "OK");
                }
                if (!names.contains(doc.path())) refresh();
                return;
            }
            if (r.reason().equals("conflict") && front) {
                message(t(IdeText.CONFLICT, doc.path()), true);
                ask(t(IdeText.CONFLICT, doc.path()), IdeText.OVERWRITE, () -> {
                    editor.acceptRevision(doc.id(), r.revision());
                    save();
                }, IdeText.LOAD_THEIRS, () -> reload(doc.id()));
                return;
            }
            message(IdeText.reason(locale, r.reason(), isAi()), true);
            if (front && !r.diagnostics().isEmpty()) {
                r.diagnostics().stream().filter(Diagnostic::isError).findFirst().ifPresent(d -> code.goTo(shownOffset(doc.text(), d.span().start())));
            }
        });
    }

    private void step(boolean undo) {
        if (shown == null) return;
        if (undo) editor.undo(shown.id());
        else editor.redo(shown.id());
        code.focus();
    }

    // ==========================================
    // 表示
    // ==========================================

    private void changed(EditorController.Document doc, EditorController.Change change) {
        if (!alive || doc != shown) {
            if (alive && change == EditorController.Change.SAVED) fileList();
            return;
        }
        switch (change) {
            case TEXT -> {
                code.replace(doc.text());
                fileList();
                problems();
            }
            case ANALYSIS -> {
                marks();
                problems();
            }
            case SAVED -> fileList();
            case LAYOUT, CLOSED -> {
            }
        }
        header();
    }

    private void show(EditorController.Document doc) {
        shown = doc;
        visible("scroll", doc != null);
        visible("empty", doc == null);
        if (doc == null) {
            code.clear();
        } else {
            code.show(doc.text(), !doc.isPlain(), carets.getOrDefault(doc.id(), 0));
            if (doc.isDiagnosed()) marks();
            code.focus();
        }
        header();
        fileList();
        problems();
        caret();
    }

    private void header() {
        text("name", shown == null ? t(IdeText.TITLE) : (shown.isDirty() ? "● " : "") + shown.path());
        text("host", shown == null ? "" : t(hostLabel(shown)));
        enable("save", shown != null);
        enable("undo", shown != null && shown.canUndo());
        enable("redo", shown != null && shown.canRedo());
        enable("delete", shown != null);
        enable("blocks", shown != null && !shown.isPlain());
    }

    private static IdeText hostLabel(EditorController.Document doc) {
        if (doc.isPlain()) return IdeText.HOST_TEXT;
        return doc.path().startsWith(AiDefinition.LIBRARY_FOLDER) ? IdeText.HOST_LIBRARY : hostName(doc.host());
    }

    private static IdeText hostName(HostKind h) {
        return switch (h) {
            case MACHINE -> IdeText.HOST_MACHINE;
            case SCREEN -> IdeText.HOST_SCREEN;
            case MOB -> IdeText.HOST_MOB;
            case AI -> IdeText.HOST_AI;
        };
    }

    private void caret() {
        int[] at = code.position();
        text("caret", shown == null ? "" : t(IdeText.POSITION, at[0], at[1]));
    }

    /** 文書の文字での位置 → 編集器の文字での位置（編集器は {@code \r\n} を {@code \n} にしている）。 */
    private static int shownOffset(String text, int offset) {
        int out = Math.min(offset, text.length());
        for (int i = text.indexOf("\r\n"); i >= 0 && i < offset; i = text.indexOf("\r\n", i + 2)) out--;
        return out;
    }

    private void marks() {
        List<Highlighter.Mark> marks = new ArrayList<>();
        String text = shown.diagnosedText();
        for (Diagnostic d : shown.diagnostics()) {
            int from = shownOffset(text, d.span().start());
            int to = shownOffset(text, d.span().end());
            if (to <= from) to = from + 1; // 幅のない範囲（足りない文字）は隣の 1 文字
            if (to > CodeEditor.normalize(text).length() && from > 0) from--;
            marks.add(new Highlighter.Mark(from, to, d.isError()));
        }
        code.setMarks(marks);
    }

    private void problems() {
        if (shown == null) {
            text("problems-head", t(IdeText.PROBLEMS));
            set("problems", "");
            return;
        }
        List<Diagnostic> all = shown.diagnostics();
        text("problems-head", t(IdeText.PROBLEMS) + (all.isEmpty() ? "" : " (" + all.size() + ")"));
        StringBuilder sb = new StringBuilder();
        if (shown.internalError() != null) none(sb, shown.internalError());
        else if (shown.isPlain()) none(sb, t(IdeText.NOT_CHECKED));
        else if (all.isEmpty()) none(sb, t(shown.isDiagnosed() ? IdeText.NO_PROBLEMS : IdeText.CHECKING));
        Source source = new Source(shown.path(), shown.diagnosedText());
        for (int i = 0; i < Math.min(MAX_PROBLEMS, all.size()); i++) {
            Diagnostic d = all.get(i);
            sb.append("<div class=\"row ").append(d.isError() ? "error" : "warning").append("\" data-mark=\"").append(i).append("\"><span class=\"mark\">")
                    .append(d.isError() ? "✖ " : "▲ ").append("</span><span class=\"at\">").append(source.locate(d.span().start())).append("</span>")
                    .append(escape(d.message(locale))).append("</div>");
        }
        set("problems", sb.toString());
    }

    private static void none(StringBuilder sb, String text) {
        sb.append("<div class=\"none\">").append(escape(text)).append("</div>");
    }

    private void message(String text, boolean bad) {
        text("message", text);
        id("message").setClassName(bad ? "bad" : "");
    }

    /** 上の帯で尋ねる。{@code no} が null なら選べるのは 1 つ。 */
    private void ask(String text, IdeText yes, Runnable onYes, IdeText no, Runnable onNo) {
        text("banner-text", text);
        text("banner-yes", t(yes));
        if (no != null) text("banner-no", t(no));
        visible("banner-no", no != null);
        bannerYes = onYes;
        bannerNo = onNo;
        visible("banner", true);
    }

    /** 帯を閉じて、選んだ操作をする。 */
    private void banner(Runnable action) {
        visible("banner", false);
        bannerYes = null;
        bannerNo = null;
        if (action != null) action.run();
    }

    // ==========================================
    // DOM
    // ==========================================

    private final Map<String, String> lastHtml = new HashMap<>();

    /** 中身が変わったときだけ入れ替える（1 文字ごとに一覧を作り直さない）。 */
    /** 同じ文字なら触らない（1 文字打つたびに呼ばれるので、組み直しを避ける）。 */
    private void text(String id, String text) {
        Element e = id(id);
        if (!text.equals(e.getTextContent())) e.setTextContent(text);
    }

    private void set(String id, String html) {
        if (html.equals(lastHtml.put(id, html))) return;
        id(id).setInnerHTML(html);
    }

    private Element id(String id) {
        Element e = dom.getElementById(id);
        if (e == null) throw new IllegalStateException("ide.html has no #" + id);
        return e;
    }

    private HTMLInputElement input(String id) {
        return (HTMLInputElement) id(id);
    }

    private void label(String id, IdeText text) {
        text(id, t(text));
    }

    private void visible(String id, boolean on) {
        id(id).getClassList().toggle("hidden", !on);
    }

    private void enable(String id, boolean on) {
        if (id(id).hasAttribute("disabled") == on) id(id).toggleAttribute("disabled", !on);
    }

    private String t(IdeText text, Object... args) {
        return text.get(locale, args);
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;");
    }
}
