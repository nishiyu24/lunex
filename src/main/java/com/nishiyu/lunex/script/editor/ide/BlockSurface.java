package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.script.editor.BlockPalette;
import com.nishiyu.lunex.script.editor.EditorController;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.edit.BlockDrop;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockIndex;
import com.nishiyu.lunex.script.lang.edit.BlockRoots;
import com.nishiyu.lunex.script.lang.edit.BlockShape;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.RootLayout;
import io.github.bulixengine.web.DOMRect;
import io.github.bulixengine.web.Document;
import io.github.bulixengine.web.Element;
import io.github.bulixengine.web.Event;
import io.github.bulixengine.web.HTMLElement;
import io.github.bulixengine.web.HTMLInputElement;
import io.github.bulixengine.web.HTMLTextAreaElement;
import io.github.bulixengine.web.KeyboardEvent;
import io.github.bulixengine.web.MouseEvent;
import io.github.bulixengine.web.Node;
import io.github.bulixengine.web.WheelEvent;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * ブロックの面（PI-2。DESIGN_PLAN.md B §8.9）: 根を座標の所に描き、運ぶ・選ぶ・書き換える操作を {@link EditorController} に渡す。
 *
 * <p>離したときに何が起きるかは、ここでは決めない。離した所を {@link BlockDrop.Target} に直して {@link EditorController#drop} に渡し、途中の
 * 見せ方も同じ判定（{@link EditorController#preview}）を使う。ノードの ID は表示した文字の版だけで有効なので、描き直したら運ぶのをやめる。
 *
 * <p>エンジンのポインタとホイールのイベントには修飾キーが入らない（rc.9）ので、キーの上げ下げで覚える（{@link #modifiers}）。
 */
final class BlockSurface {

    /** 面の外へ頼むこと。 */
    interface Host {
        void message(String text, boolean bad);

        /** 拒まれた理由の文。 */
        String reason(String reason);

        /** 確かめてから {@code yes} をする。 */
        void confirm(String text, Runnable yes);
    }

    /** 画面を閉じても残す見せ方。 */
    static final class Prefs {
        /** 言葉（ラベル）で見せるか、コードの形で見せるか。 */
        boolean labels = true;
    }

    /** 描いてある根。{@code base} は今の文字での、根のノードの ID。 */
    private static final class Piece {
        final Element el;
        String html = "";
        Set<Integer> drawn = Set.of();
        int base;
        RootLayout.Point at;

        Piece(Element el) {
            this.el = el;
        }
    }

    /** 面の見ている所（{@code x}・{@code y} は面の左上から見た原点の位置）。 */
    private static final class Eye {
        double x;
        double y;
        double zoom = 1;
    }

    /** 選んでいる文の範囲か、式 1 つ（{@code list} が null）。 */
    private record Picked(String list, int from, int to, int node) {
    }

    /** 押している間の操作。 */
    private static final class Press {
        final double x;
        final double y;
        /** 運ぶもの（null なら面を動かす）。 */
        final BlockDrop.Dragged what;
        /** 押したブロックの要素（{@code what} の元）。 */
        final Element source;
        final boolean statement;
        final boolean expression;
        /** 運ぶ根（根でなければ null）。 */
        final Piece root;
        boolean moving;
        double grabX;
        double grabY;
        double eyeX;
        double eyeY;
        Where over;

        Press(double x, double y, BlockDrop.Dragged what, Element source, boolean statement, boolean expression, Piece root) {
            this.x = x;
            this.y = y;
            this.what = what;
            this.source = source;
            this.statement = statement;
            this.expression = expression;
            this.root = root;
        }
    }

    /** 運んでいる先。{@code target} が null で {@code trash} でもなければ、離しても何も起きない。 */
    private record Where(BlockDrop.Target target, boolean trash, Element mark) {
        static final Where NOWHERE = new Where(null, false, null);
        static final Where TRASH = new Where(null, true, null);

        /** 判定をやり直さなくてよい（何もない所の中で動いただけ）。 */
        boolean same(Where o) {
            return trash == o.trash && (target instanceof BlockDrop.Canvas && o.target instanceof BlockDrop.Canvas || Objects.equals(target, o.target));
        }
    }

    /** 小さい窓で選ぶもの 1 つ。 */
    private record Choice(String heading, String category, String help, Runnable action) {
    }

    /** これより動いたら運び始める（px）。 */
    private static final double SLOP = 5;
    private static final double MIN_ZOOM = 0.4;
    private static final double MAX_ZOOM = 2;
    private static final int MAX_CHOICES = 120;
    private static final int POP_WIDTH = 300;
    private static final int POP_HEIGHT = 300;

    private final Document dom;
    private final EditorController editor;
    private final Host host;
    private final Prefs prefs;
    private final Locale locale;
    private final Element world;
    private final Element surface;

    private EditorController.Document doc;
    private boolean visible;
    /** 描いてある表示用データ（これが変わったら描き直す）。 */
    private BlockView.View drawnView;
    private BlockIndex index;
    private final Map<String, Piece> pieces = new LinkedHashMap<>();
    /** 根のノードの ID → 根（ID から描いた要素を探す）。 */
    private final TreeMap<Integer, Piece> byBase = new TreeMap<>();
    private final List<Element> marked = new ArrayList<>();
    private final Map<String, Set<String>> folds = new HashMap<>();
    private final Map<String, Eye> eyes = new HashMap<>();
    private Picked picked;
    private Press press;
    /** 運んだ後に、エンジンが作るクリックを無視する。 */
    private boolean swallowClick;
    private boolean shift;
    private boolean ctrl;

    private final Map<HostKind, List<BlockPalette.Item>> catalog = new EnumMap<>(HostKind.class);
    private List<BlockPalette.Item> items = List.of();
    private String paletteHtml = "";

    private List<Choice> choices = List.of();
    private Consumer<String> choiceQuery;
    private Consumer<String> commit;
    private String initial = "";
    private boolean area;
    /** 書き換えていなくても当てる（はじめの文字が案なだけのとき）。 */
    private boolean always;
    /** Esc を先に受けたい（別のスレッドから読む）。 */
    private volatile boolean busy;

    BlockSurface(Document dom, CodeEditor.Registrar on, EditorController editor, Host host, Prefs prefs, Locale locale) {
        this.dom = dom;
        this.editor = editor;
        this.host = host;
        this.prefs = prefs;
        this.locale = locale;
        this.surface = id("surface");
        this.world = id("world");
        text("tidy", t(IdeText.B_TIDY));
        text("extract", t(IdeText.B_EXTRACT));
        text("hint", t(IdeText.B_HINT));
        text("pop-ok", "OK");
        text("pop-cancel", t(IdeText.CANCEL));
        id("find").setAttribute("placeholder", t(IdeText.B_FIND));
        id("pop-find").setAttribute("placeholder", t(IdeText.B_FIND));
        on.add(dom, "pointerdown", e -> down((MouseEvent) e));
        on.add(dom, "pointermove", e -> move((MouseEvent) e));
        on.add(dom, "pointerup", e -> up((MouseEvent) e));
        on.add(surface, "click", e -> click((MouseEvent) e));
        on.add(surface, "dblclick", e -> doubleClick(e));
        on.add(surface, "wheel", e -> wheel((WheelEvent) e));
        on.add(id("items"), "pointerover", e -> help(e));
        on.add(id("find"), "input", e -> palette());
        on.add(id("pop-find"), "input", e -> {
            if (choiceQuery != null) choiceQuery.accept(find().getValue());
        });
        on.add(id("pop"), "keydown", e -> popKey((KeyboardEvent) e));
        on.add(id("pop-list"), "click", e -> {
            Element row = closest(e, "[data-c]");
            if (row != null) choose(Integer.parseInt(row.getAttribute("data-c")));
        });
        on.add(id("pop-ok"), "click", e -> commit());
        on.add(id("pop-cancel"), "click", e -> closePop());
        on.add(id("labels"), "click", e -> {
            prefs.labels = !prefs.labels;
            redraw();
            palette();
        });
        on.add(id("tidy"), "click", e -> tidy());
        on.add(id("zoom-in"), "click", e -> zoom(eye().zoom * 1.25, surface.getClientWidth() / 2.0, surface.getClientHeight() / 2.0));
        on.add(id("zoom-out"), "click", e -> zoom(eye().zoom / 1.25, surface.getClientWidth() / 2.0, surface.getClientHeight() / 2.0));
        on.add(id("zoom"), "click", e -> zoom(1, surface.getClientWidth() / 2.0, surface.getClientHeight() / 2.0));
        on.add(id("extract"), "click", e -> extract());
    }

    // ==========================================
    // 外から
    // ==========================================

    /** 表示する文書（なければ null）と、面が見えているか。 */
    void show(EditorController.Document next, boolean visible) {
        boolean other = next != doc;
        this.doc = next;
        this.visible = visible && next != null;
        if (other || !this.visible) {
            endPress();
            closePop();
        }
        if (other) clear();
        if (!this.visible) return;
        if (!catalog.containsKey(next.host())) {
            HostKind h = next.host();
            editor.palette(h).thenAccept(p -> {
                catalog.put(h, p);
                if (doc != null && doc.host() == h) palette();
            });
        }
        refresh();
        palette();
    }

    /** 文書が変わった（文字・解析・座標）。 */
    void refresh() {
        if (!visible) return;
        BlockView.View v = doc.blocks();
        if (v != drawnView) redraw();
        else place();
        note();
    }

    /** キー（文字の欄にフォーカスがないとき）。使ったら true。 */
    boolean key(String key) {
        if (!visible) return false;
        if ((key.equals("Delete") || key.equals("Backspace")) && picked != null) {
            deletePicked();
            return true;
        }
        return false;
    }

    void modifiers(KeyboardEvent e, boolean down) {
        shift = e.getKey().equals("Shift") ? down : e.isShiftKey();
        boolean c = e.getKey().equals("Control") || e.getKey().equals("Meta");
        ctrl = c ? down : e.isCtrlKey() || e.isMetaKey();
    }

    /** Esc で、画面を閉じる前にやめるものがあるか（どのスレッドからでも読める）。 */
    boolean isBusy() {
        return busy;
    }

    /** 運ぶのをやめる・小さい窓を閉じる。 */
    boolean escape() {
        boolean was = busy;
        endPress();
        closePop();
        return was;
    }

    /** 診断のブロックを見せて選ぶ（描いていなければ false）。 */
    boolean reveal(Diagnostic d) {
        if (!visible || !doc.isCurrent()) return false;
        int node = doc.blockOf(d, this::isDrawn);
        Element el = node < 0 ? null : element(node);
        if (el == null) return false;
        Element block = el.closest(".b");
        pick(absolute(block, "data-n"), false);
        DOMRect r = block.getBoundingClientRect();
        DOMRect s = surface.getBoundingClientRect();
        Eye eye = eye();
        eye.x += r.getX() < s.getX() + 8 ? s.getX() + 24 - r.getX() : Math.min(0, s.getX() + s.getWidth() - 24 - Math.min(r.getX() + r.getWidth(), r.getX() + s.getWidth() - 48));
        eye.y += r.getY() < s.getY() + 8 ? s.getY() + 24 - r.getY() : Math.min(0, s.getY() + s.getHeight() - 24 - Math.min(r.getY() + r.getHeight(), r.getY() + s.getHeight() - 48));
        look();
        return true;
    }

    // ==========================================
    // 描く
    // ==========================================

    private void clear() {
        pieces.values().forEach(p -> world.removeChild(p.el));
        pieces.clear();
        byBase.clear();
        marked.clear();
        drawnView = null;
        index = null;
        picked = null;
    }

    /** 変わった根だけを描き直し、描いた高さに座標を合わせる。 */
    private void redraw() {
        if (!visible) return;
        endPress();
        BlockView.View v = doc.blocks();
        if (v == null) {
            clear();
            return;
        }
        if (v != drawnView) closePop();
        unmark();
        picked = null;
        index = new BlockIndex(v);
        drawnView = v;
        Map<String, Piece> old = new HashMap<>(pieces);
        pieces.clear();
        byBase.clear();
        Set<String> folded = folds.getOrDefault(doc.id(), Set.of());
        for (BlockRoots.Root r : doc.roots()) {
            Piece p = old.remove(r.key());
            if (p == null) {
                Element el = dom.createElement("div");
                el.setClassName("root");
                world.appendChild(el);
                p = new Piece(el);
            }
            BlockHtml.Drawn d = BlockHtml.root(r, index.view(r.node()), prefs.labels, japanese(), folded);
            if (!d.html().equals(p.html)) {
                p.el.setInnerHTML(d.html());
                p.html = d.html();
                p.drawn = d.drawn();
            }
            p.base = r.node();
            pieces.put(r.key(), p);
            byBase.put(p.base, p);
        }
        old.values().forEach(p -> world.removeChild(p.el));
        text("labels", t(prefs.labels ? IdeText.B_AS_CODE : IdeText.B_AS_WORDS));
        fit();
        place();
        mark();
        look();
        showPicked();
        palette();
    }

    private void fit() {
        Map<String, Integer> heights = new HashMap<>();
        pieces.forEach((key, p) -> heights.put(key, ((HTMLElement) p.el).getOffsetHeight()));
        editor.fit(doc.id(), heights);
    }

    /** 根を座標の所に置く。 */
    private void place() {
        pieces.forEach((key, p) -> {
            RootLayout.Point at = doc.layout().at(key);
            if (at == null || at.equals(p.at) || press != null && press.moving && press.root == p) return;
            p.at = at;
            position(p.el, at.x(), at.y());
        });
    }

    private static void position(Element el, double x, double y) {
        el.getStyle().setProperty("left", Math.round(x) + "px");
        el.getStyle().setProperty("top", Math.round(y) + "px");
    }

    private void unmark() {
        for (Element e : marked) {
            e.getClassList().remove("err", "warn");
            Element m = e.querySelector(".dg");
            if (m != null && m.getParentElement() == e) e.removeChild(m);
        }
        marked.clear();
    }

    /** 診断をブロックに付ける。 */
    private void mark() {
        doc.blockProblems(this::isDrawn).forEach((node, list) -> {
            Element el = element(node);
            if (el == null) return;
            boolean error = list.stream().anyMatch(Diagnostic::isError);
            el.getClassList().add(error ? "err" : "warn");
            marked.add(el);
            Element block = el.closest(".b");
            if (block != el) {
                block.getClassList().add(error ? "err" : "warn");
                marked.add(block);
            }
            Element had = block.querySelector(".dg");
            String messages = String.join("\n", list.stream().map(d -> d.message(locale)).toList());
            if (had != null && had.getParentElement() == block) {
                had.setAttribute("title", had.getAttribute("title") + "\n" + messages);
                return;
            }
            Element sign = dom.createElement("span");
            sign.setClassName("dg");
            sign.setTextContent("!");
            sign.setAttribute("title", messages);
            block.appendChild(sign);
        });
    }

    /** 文字が変わった後・構文が壊れている間は、操作できないことを示す。 */
    private void note() {
        boolean current = doc.isCurrent();
        surface.getClassList().toggle("stale", !current);
        boolean broken = !current && doc.isDiagnosed();
        id("note").getClassList().toggle("hidden", !broken);
        if (broken) text("note", t(IdeText.B_BROKEN));
    }

    private boolean isDrawn(int node) {
        Map.Entry<Integer, Piece> p = byBase.floorEntry(node);
        return p != null && p.getValue().drawn.contains(node - p.getKey());
    }

    /** ノードを描いた要素（なければ null）。式と、それを書く名前が同じノードなら、外側の式。 */
    private Element element(int node) {
        Map.Entry<Integer, Piece> p = byBase.floorEntry(node);
        return p == null ? null : p.getValue().el.querySelector("[data-n=\"" + (node - p.getKey()) + "\"]");
    }

    private Piece piece(Element inside) {
        Element root = inside.closest(".root");
        for (Piece p : pieces.values()) if (p.el == root) return p;
        return null;
    }

    /** 要素に書いた、根からの差 → 今の文字でのノードの ID。 */
    private int absolute(Element el, String attribute) {
        return piece(el).base + Integer.parseInt(el.getAttribute(attribute));
    }

    private String list(Element body) {
        String ref = body.getAttribute("data-l");
        int colon = ref.indexOf(':');
        return piece(body).base + Integer.parseInt(ref.substring(0, colon)) + ref.substring(colon);
    }

    // ==========================================
    // 見ている所
    // ==========================================

    private Eye eye() {
        return eyes.computeIfAbsent(doc == null ? "" : doc.id(), k -> new Eye());
    }

    private void look() {
        Eye e = eye();
        world.getStyle().setProperty("transform", String.format(Locale.ROOT, "translate(%.1fpx, %.1fpx) scale(%.3f)", e.x, e.y, e.zoom));
        text("zoom", Math.round(e.zoom * 100) + "%");
    }

    /** {@code (x, y)}（面の左上から）の所を動かさずに、拡大率を変える。 */
    private void zoom(double next, double x, double y) {
        if (!visible) return;
        endPress();
        closePop();
        Eye e = eye();
        next = Math.clamp(next, MIN_ZOOM, MAX_ZOOM);
        if (Math.abs(next - 1) < 0.03) next = 1;
        e.x = x - (x - e.x) * next / e.zoom;
        e.y = y - (y - e.y) * next / e.zoom;
        e.zoom = next;
        look();
    }

    private void wheel(WheelEvent e) {
        if (!visible) return;
        e.preventDefault();
        if (ctrl) {
            DOMRect s = surface.getBoundingClientRect();
            zoom(eye().zoom * Math.pow(1.1, -Math.signum(e.getDeltaY())), e.getClientX() - s.getX(), e.getClientY() - s.getY());
            return;
        }
        closePop();
        Eye eye = eye();
        eye.x -= shift ? e.getDeltaY() : e.getDeltaX();
        if (!shift) eye.y -= e.getDeltaY();
        look();
    }

    private void tidy() {
        if (!visible) return;
        editor.tidy(doc.id());
        fit();
        Eye e = eye();
        e.x = 0;
        e.y = 0;
        look();
    }

    // ==========================================
    // 運ぶ
    // ==========================================

    private void down(MouseEvent e) {
        swallowClick = false;
        if (!visible) return;
        Element at = element(e);
        if (at == null) return;
        if (at.closest("#pop") != null) return;
        if (commit != null && !written().equals(initial)) {
            commit.accept(written()); // 窓の外を押したら、書いた文字を当てる
            return;
        }
        closePop();
        if (press != null) endPress();
        if (e.getButton() == 1 && at.closest("#surface") != null) {
            pan(e);
            return;
        }
        if (e.getButton() != 0) return;
        Element item = at.closest("[data-p]");
        if (item != null) {
            BlockPalette.Item i = items.get(Integer.parseInt(item.getAttribute("data-p")));
            press = new Press(e.getClientX(), e.getClientY(), new BlockDrop.Code(i.statement(), i.expression(), i.task()), item,
                    i.statement() != null, i.expression() != null, null);
            return;
        }
        if (at.closest("#surface") == null) return;
        ((HTMLElement) surface).focus(); // 文字の編集器から離れる（Delete などのキーを面で受ける）
        if (at.closest(".b") == null) {
            pan(e);
            return;
        }
        if (at.closest(".fold, .del, .more, .gap") != null || !doc.isCurrent()) return;
        press = grab(at, e.getClientX(), e.getClientY());
    }

    private void pan(MouseEvent e) {
        press = new Press(e.getClientX(), e.getClientY(), null, surface, false, false, null);
        press.eyeX = eye().x;
        press.eyeY = eye().y;
    }

    /** 押した所から、運ぶものを決める。 */
    private Press grab(Element at, double x, double y) {
        Element badge = at.closest(".v");
        if (badge != null && !badge.getClassList().contains("k-function")) { // 関数の名前は、関数のブロックを運ぶ
            return new Press(x, y, new BlockDrop.Badge(absolute(badge, "data-n")), badge, false, true, null);
        }
        Element block = at.closest(".b");
        if (ctrl) { // 写す
            BlockView.View v = index.view(absolute(block, "data-n"));
            String code = source(v);
            if (v.shape() == BlockShape.PATTERN) return null;
            return new Press(x, y, new BlockDrop.Code(v.statement() ? code : null, v.statement() ? null : code), block, v.statement(), !v.statement(), null);
        }
        // 値とパターンは、それを持つブロックごと運ぶ
        while (block.getClassList().contains("lone") || block.getClassList().contains("sh-pattern")) block = block.getParentElement().closest(".b");
        int node = absolute(block, "data-n");
        Piece root = byBase.get(node);
        boolean statement = index.view(node).statement();
        return new Press(x, y, new BlockDrop.Existing(node), block, statement, !statement, root);
    }

    private void move(MouseEvent e) {
        Press p = press;
        if (p == null) return;
        double x = e.getClientX();
        double y = e.getClientY();
        if (!p.moving) {
            if (Math.hypot(x - p.x, y - p.y) < SLOP) return;
            p.moving = true;
            busy = true;
            swallowClick = true;
            if (p.what != null) lift(p);
        }
        if (p.what == null) {
            Eye eye = eye();
            eye.x = p.eyeX + x - p.x;
            eye.y = p.eyeY + y - p.y;
            look();
            return;
        }
        Where next = where(p, element(e), x, y);
        follow(p, x, y);
        if (p.over != null && p.over.same(next)) return;
        unhover(p);
        p.over = next;
        hover(p, next);
    }

    /** 運び始める。根はそのまま動かし、ほかは写しを運ぶ。 */
    private void lift(Press p) {
        DOMRect r = p.source.getBoundingClientRect();
        p.grabX = p.x - r.getX();
        p.grabY = p.y - r.getY();
        if (p.root != null) {
            p.root.el.getClassList().add("lift");
            return;
        }
        Element ghost = id("ghost-block");
        ghost.setInnerHTML(p.source.getOuterHTML());
        boolean scaled = p.source.closest("#surface") != null;
        ghost.getStyle().setProperty("transform", "scale(" + (scaled ? eye().zoom : 1) + ")");
        if (p.what instanceof BlockDrop.Existing) p.source.getClassList().add("away");
        id("ghost").getClassList().remove("hidden");
    }

    private void follow(Press p, double x, double y) {
        if (p.root != null) {
            RootLayout.Point at = canvas(p, x, y);
            position(p.root.el, at.x(), at.y());
        }
        // left・top を変えると頁全体を組み直すので、transform で動かす
        id("ghost").getStyle().setProperty("transform", String.format(Locale.ROOT, "translate(%.1fpx, %.1fpx)", x - (p.root != null ? 0 : p.grabX), y - (p.root != null ? 0 : p.grabY)));
    }

    /** 面の座標（つかんだ所を除いた、左上の位置）。 */
    private RootLayout.Point canvas(Press p, double x, double y) {
        DOMRect s = surface.getBoundingClientRect();
        Eye e = eye();
        return new RootLayout.Point((int) Math.round((x - p.grabX - s.getX() - e.x) / e.zoom), (int) Math.round((y - p.grabY - s.getY() - e.y) / e.zoom));
    }

    /** 今離すと、どこに置くことになるか。 */
    private Where where(Press p, Element at, double x, double y) {
        if (at == null) return Where.NOWHERE;
        if (at.closest("#palette") != null) return p.what instanceof BlockDrop.Existing ? Where.TRASH : Where.NOWHERE;
        if (at.closest("#surface") == null || !doc.isCurrent()) return Where.NOWHERE;
        if (p.expression) {
            Element slot = at.closest(".slot");
            if (slot != null && slot.hasAttribute("data-s")) return new Where(new BlockDrop.Slot(absolute(slot, "data-s")), false, slot);
        }
        if (p.statement) {
            Element gap = at.closest(".gap");
            // 根は、文の間にちょうど重ねたときだけ中に入れる（ほかの根の上を通っても、ローカル関数にしない）
            if (gap == null && p.root == null) gap = nearest(at, y);
            if (gap != null) return new Where(new BlockDrop.Gap(list(gap.getParentElement()), Integer.parseInt(gap.getAttribute("data-i"))), false, gap);
        }
        if (at.closest(".root") != null && p.root == null) return Where.NOWHERE; // ブロックの上だが、つながる所ではない
        RootLayout.Point c = canvas(p, x, y);
        return new Where(new BlockDrop.Canvas(c.x(), c.y()), false, null);
    }

    /** ブロックの上なら、上下でいちばん近い文の間（つながる所がなければ null）。 */
    private static Element nearest(Element at, double y) {
        Element near = at.closest(".st, .body");
        if (near == null) return null;
        List<Element> gaps = new ArrayList<>();
        if (near.getClassList().contains("body")) {
            for (Element c = near.getFirstElementChild(); c != null; c = c.getNextElementSibling()) if (c.getClassList().contains("gap")) gaps.add(c);
        } else {
            Element before = near.getPreviousElementSibling();
            Element after = near.getNextElementSibling();
            if (before != null && before.getClassList().contains("gap")) gaps.add(before);
            if (after != null && after.getClassList().contains("gap")) gaps.add(after);
            var bodies = near.querySelectorAll(".body");
            for (int i = 0; i < bodies.getLength(); i++) {
                Element b = (Element) bodies.item(i);
                if (b.getParentElement().closest(".st") != near) continue;
                gaps.add(b.getFirstElementChild());
                gaps.add(b.getLastElementChild());
            }
        }
        Element best = null;
        double distance = Double.MAX_VALUE;
        for (Element g : gaps) {
            DOMRect r = g.getBoundingClientRect();
            double d = Math.abs(r.getY() + r.getHeight() / 2 - y);
            if (d < distance) {
                distance = d;
                best = g;
            }
        }
        return best;
    }

    private void hover(Press p, Where w) {
        Element mark = w.mark();
        if (mark != null) mark.getClassList().add("on");
        if (w.trash()) {
            id("palette").getClassList().add("trash");
            tip(t(IdeText.B_DELETES), false);
            return;
        }
        if (w.target() == null) {
            tip("", false);
            return;
        }
        editor.preview(doc.id(), p.what, w.target()).thenAccept(o -> {
            if (o == null || press != p || p.over != w) return;
            switch (o) {
                case BlockDrop.Vanish v -> tip(t(p.what instanceof BlockDrop.Existing ? IdeText.B_VANISHES : IdeText.B_NOTHING), false);
                case BlockDrop.NewRoot n -> tip(t(IdeText.B_NEW_ROOT), false);
                case BlockDrop.Refuse r -> {
                    if (mark != null) mark.getClassList().add("no");
                    tip(host.reason(r.reason()), true);
                }
                case BlockDrop.Edit x -> tip("", false);
                case BlockDrop.Place x -> tip("", false);
            }
        });
    }

    private void tip(String text, boolean bad) {
        text("ghost-tip", text);
        id("ghost-tip").setClassName(text.isEmpty() ? "hidden" : bad ? "bad" : "");
        id("ghost").getClassList().toggle("hidden", press == null || press.root != null && text.isEmpty());
    }

    private void unhover(Press p) {
        id("palette").getClassList().remove("trash");
        if (p.over != null && p.over.mark() != null) p.over.mark().getClassList().remove("on", "no");
    }

    private void up(MouseEvent e) {
        Press p = press;
        if (p == null) return;
        if (!p.moving || p.what == null) {
            endPress();
            return;
        }
        Where w = where(p, element(e), e.getClientX(), e.getClientY());
        boolean ask = w.target() != null && doc.isCurrent();
        endPress(ask); // 根は、結果が分かるまで離した所に見せておく
        if (w.trash()) delete(((BlockDrop.Existing) p.what).node());
        else if (w.target() != null) after(editor.drop(doc.id(), p.what, w.target()), w.target() instanceof BlockDrop.Canvas && p.what instanceof BlockDrop.Existing && p.root == null ? IdeText.B_REMOVED : null);
    }

    private void endPress() {
        endPress(false);
    }

    private void endPress(boolean keep) {
        Press p = press;
        press = null;
        busy = isPopOpen();
        if (p == null || !p.moving || p.what == null) return;
        unhover(p);
        p.source.getClassList().remove("away");
        if (p.root != null) {
            p.root.el.getClassList().remove("lift");
            p.root.at = null;
        }
        id("ghost").getClassList().add("hidden");
        id("ghost-block").setInnerHTML("");
        tipOff();
        if (visible && !keep) place();
    }

    private void tipOff() {
        text("ghost-tip", "");
        id("ghost-tip").setClassName("hidden");
    }

    /** 操作の結果を出す。 */
    private void after(CompletableFuture<EditorController.Edited> result, IdeText done) {
        result.thenAccept(r -> {
            if (!r.ok()) refused(r);
            else if (r.changed()) {
                host.message(done == null ? "" : t(done), false);
            }
            if (visible) place();
        });
    }

    private void refused(EditorController.Edited r) {
        String detail = r.detail();
        if (!r.diagnostics().isEmpty()) detail = r.diagnostics().get(0).message(locale);
        refused(r.reason(), detail);
    }

    private void refused(String reason, String detail) {
        host.message(host.reason(reason) + (detail == null || detail.isBlank() ? "" : "（" + detail.strip().replace('\n', ' ') + "）"), true);
    }

    // ==========================================
    // 押す・選ぶ
    // ==========================================

    private void click(MouseEvent e) {
        if (swallowClick || !visible) return;
        Element at = element(e);
        if (at == null) return;
        Element fold = at.closest(".fold");
        if (fold != null) {
            Set<String> f = folds.computeIfAbsent(doc.id(), k -> new HashSet<>());
            String path = fold.getAttribute("data-f");
            if (!f.remove(path)) f.add(path);
            redraw();
            return;
        }
        Element block = at.closest(".b");
        if (block == null) {
            picked = null;
            showPicked();
            return;
        }
        if (!doc.isCurrent()) {
            refused("stale_view", "");
            return;
        }
        if (at.closest(".del") != null) {
            delete(absolute(block, "data-n"));
        } else if (at.closest(".more") != null) {
            Element slot = at.closest(".slot");
            chooseValue(slot, absolute(slot, "data-s"));
        } else if (at.closest(".gap") != null) {
            Element gap = at.closest(".gap");
            chooseStatement(gap, new BlockDrop.Gap(list(gap.getParentElement()), Integer.parseInt(gap.getAttribute("data-i"))));
        } else {
            pick(absolute(block, "data-n"), shift || ctrl);
            Element sign = block.querySelector(".dg");
            if (sign != null && sign.getParentElement() == block) host.message(sign.getAttribute("title").replace('\n', ' '), true);
        }
    }

    /**
     * ブロックを選ぶ。{@code extend} なら、選んだ文との間を範囲にする（押したものを含む、同じ並びの文まで）。同じ並びになければ、押したものを
     * 持つ文を選び直す。
     */
    private void pick(int node, boolean extend) {
        BlockIndex.Spot spot = index.spot(node);
        if (extend) {
            spot = null;
            for (Element el = element(node); el != null; el = el.getParentElement().closest(".b")) {
                BlockIndex.Spot s = index.spot(absolute(el, "data-n"));
                if (s == null) continue;
                if (spot == null) spot = s;
                if (picked != null && s.list().equals(picked.list())) {
                    spot = s;
                    break;
                }
            }
        }
        if (spot == null) {
            picked = new Picked(null, 0, 0, node);
        } else if (extend && picked != null && spot.list().equals(picked.list())) {
            picked = new Picked(spot.list(), Math.min(picked.from(), spot.index()), Math.max(picked.to(), spot.index()), -1);
        } else {
            picked = new Picked(spot.list(), spot.index(), spot.index(), node);
        }
        showPicked();
    }

    private void showPicked() {
        var old = world.querySelectorAll(".sel");
        for (int i = 0; i < old.getLength(); i++) ((Element) old.item(i)).getClassList().remove("sel");
        if (picked != null) {
            if (picked.list() == null) {
                Element el = element(picked.node());
                if (el != null) el.getClassList().add("sel");
            } else {
                for (Element el : pickedElements()) el.getClassList().add("sel");
            }
        }
        buttons();
    }

    private List<Element> pickedElements() {
        List<Element> out = new ArrayList<>();
        for (Piece p : pieces.values()) {
            var all = p.el.querySelectorAll(".st");
            for (int i = 0; i < all.getLength(); i++) {
                Element el = (Element) all.item(i);
                BlockIndex.Spot s = index.spot(p.base + Integer.parseInt(el.getAttribute("data-n")));
                if (s != null && s.list().equals(picked.list()) && s.index() >= picked.from() && s.index() <= picked.to()) out.add(el);
            }
        }
        return out;
    }

    private void buttons() {
        boolean inside = picked != null && picked.list() != null && pickedElements().stream().noneMatch(e -> e.getParentElement().getClassList().contains("root"));
        if (id("extract").hasAttribute("disabled") == inside) id("extract").toggleAttribute("disabled", !inside);
    }

    private void deletePicked() {
        if (picked.list() != null && picked.from() != picked.to()) {
            host.message(t(IdeText.B_ONE_AT_A_TIME), true);
            return;
        }
        delete(picked.node() >= 0 ? picked.node() : absolute(pickedElements().get(0), "data-n"));
    }

    /** 消す。文は付いたコメントごと、式は簡単な値を残して（何もない所で離したときと同じ）。 */
    private void delete(int node) {
        if (index.view(node).statement() && index.spot(node) != null) after(editor.apply(doc.id(), new BlockEdit.Delete(node)), IdeText.B_REMOVED);
        else after(editor.drop(doc.id(), new BlockDrop.Existing(node), new BlockDrop.Canvas(0, 0)), IdeText.B_REMOVED);
    }

    // ==========================================
    // 文字で書き換える・名前の変更・切り出し
    // ==========================================

    private void doubleClick(Event e) {
        if (swallowClick || !visible) return;
        Element at = element(e);
        if (at == null || at.closest(".b") == null || at.closest(".fold, .del, .more, .gap") != null) return;
        if (!doc.isCurrent()) {
            refused("stale_view", "");
            return;
        }
        Element badge = at.closest(".v");
        if (badge != null) {
            int node = absolute(badge, "data-n");
            String now = index.var(node).name();
            write(badge, t(IdeText.B_RENAME), now, false, name -> {
                if (name.equals(now)) closePop();
                else rename(node, name.strip());
            });
            return;
        }
        Element name = at.closest(".nm");
        Element block = at.closest(".b");
        if (name != null) {
            int node = absolute(name, "data-n");
            replace(name, node, index.name(node).text());
        } else {
            int node = absolute(block, "data-n");
            replace(block, node, source(index.view(node)));
        }
    }

    private String source(BlockView.View v) {
        return doc.text().substring(v.start(), v.end());
    }

    private void replace(Element anchor, int node, String code) {
        BlockView.View v = index.view(node);
        write(anchor, t(IdeText.B_EDIT), code, v != null && v.statement() || code.contains("\n"), next -> {
            if (next.equals(code)) closePop();
            else apply(editor.apply(doc.id(), new BlockEdit.Replace(node, next)));
        });
    }

    private void rename(int node, String name) {
        String id = doc.id();
        String text = doc.text();
        editor.rename(id, node, name).thenAccept(r -> {
            if (!r.reason().equals("other_files")) {
                finish(r);
                return;
            }
            closePop();
            host.confirm(t(IdeText.B_RENAME_OTHERS, r.detail()), () -> {
                // 確かめている間に文字が変わると、同じ ID が別の名前を指す
                if (doc == null || !doc.id().equals(id) || !doc.text().equals(text)) refused("stale_view", "");
                else after(editor.renameEverywhere(id, node, name), null);
            });
        });
    }

    private void extract() {
        if (picked == null || picked.list() == null || id("extract").hasAttribute("disabled")) return;
        Picked p = picked;
        write(id("extract"), t(IdeText.B_EXTRACT_NAME), "Extracted", false, name -> apply(editor.extract(doc.id(), p.list(), p.from(), p.to(), name.strip())));
        always = true;
    }

    private void apply(CompletableFuture<EditorController.Edited> result) {
        result.thenAccept(this::finish);
    }

    /** 文字を書いた窓の結果。拒まれたら、書いた文字を残して窓を開いたままにする。 */
    private void finish(EditorController.Edited r) {
        if (r.ok()) {
            closePop();
            if (r.changed()) host.message("", false);
        } else {
            refused(r);
        }
    }

    // ==========================================
    // 小さい窓（選ぶ・書く）
    // ==========================================

    private void chooseStatement(Element anchor, BlockDrop.Gap at) {
        List<BlockPalette.Item> all = items();
        open(anchor, t(IdeText.B_ADD_HERE), query -> {
            List<Choice> out = new ArrayList<>();
            for (BlockPalette.Item i : BlockPalette.find(all, query, BlockPalette.Place.STATEMENT, japanese())) {
                out.add(choice(i, () -> after(editor.drop(doc.id(), new BlockDrop.Code(i.statement(), null, i.task()), at), null)));
            }
            return out;
        });
    }

    private void chooseValue(Element anchor, int node) {
        List<BlockPalette.Item> all = items();
        BlockDrop.Slot slot = new BlockDrop.Slot(node);
        List<BlockView.Var> vars = index.varsFor(index.view(node));
        open(anchor, t(IdeText.B_CHOOSE), query -> {
            List<Choice> out = new ArrayList<>();
            for (BlockView.Var v : vars) {
                if (!v.name().toLowerCase(Locale.ROOT).contains(query.strip().toLowerCase(Locale.ROOT))) continue;
                out.add(new Choice(v.name() + (v.type() == null ? "" : " : " + v.type()), "variable", "",
                        () -> after(editor.drop(doc.id(), new BlockDrop.Badge(v.node()), slot), null)));
            }
            for (BlockPalette.Item i : BlockPalette.find(all, query, BlockPalette.Place.EXPRESSION, japanese())) {
                out.add(choice(i, () -> after(editor.drop(doc.id(), new BlockDrop.Code(null, i.expression(), i.task()), slot), null)));
            }
            return out;
        });
    }

    private Choice choice(BlockPalette.Item i, Runnable action) {
        return new Choice(heading(i), i.category(), describe(i), action);
    }

    private void open(Element anchor, String title, java.util.function.Function<String, List<Choice>> search) {
        commit = null;
        choiceQuery = query -> {
            choices = search.apply(query);
            StringBuilder sb = new StringBuilder();
            for (int n = 0; n < Math.min(MAX_CHOICES, choices.size()); n++) {
                Choice c = choices.get(n);
                sb.append("<div class=\"pi c-").append(c.category()).append("\" data-c=\"").append(n).append("\" title=\"").append(BlockHtml.escape(c.help())).append("\">")
                        .append(BlockHtml.escape(c.heading())).append("</div>");
            }
            if (choices.isEmpty()) sb.append("<div class=\"none\">").append(BlockHtml.escape(t(IdeText.B_NO_MATCH))).append("</div>");
            id("pop-list").setInnerHTML(sb.toString());
        };
        find().setValue("");
        choiceQuery.accept("");
        openPop(anchor, title, find(), "pop-find", "pop-list");
    }

    private void choose(int n) {
        if (n >= choices.size()) return;
        Runnable action = choices.get(n).action();
        closePop();
        action.run();
    }

    private void write(Element anchor, String title, String now, boolean lines, Consumer<String> done) {
        choiceQuery = null;
        area = lines;
        always = false;
        initial = now;
        commit = done;
        if (lines) ((HTMLTextAreaElement) id("pop-area")).setValue(now);
        else ((HTMLInputElement) id("pop-line")).setValue(now);
        openPop(anchor, title, id(lines ? "pop-area" : "pop-line"), lines ? "pop-area" : "pop-line", "pop-buttons");
    }

    private void openPop(Element anchor, String title, Element focus, String... parts) {
        text("pop-title", title);
        for (String part : List.of("pop-find", "pop-list", "pop-line", "pop-area", "pop-buttons")) id(part).getClassList().toggle("hidden", !List.of(parts).contains(part));
        DOMRect a = anchor.getBoundingClientRect();
        DOMRect p = id("pane").getBoundingClientRect();
        double x = Math.max(4, Math.min(a.getX() - p.getX(), p.getWidth() - POP_WIDTH - 4));
        double y = a.getY() + a.getHeight() - p.getY() + 4;
        if (y + POP_HEIGHT > p.getHeight()) y = Math.max(4, p.getHeight() - POP_HEIGHT - 4);
        position(id("pop"), x, y);
        id("pop").getClassList().remove("hidden");
        busy = true;
        focus.focus();
    }

    private boolean isPopOpen() {
        return !id("pop").getClassList().contains("hidden");
    }

    private void closePop() {
        if (!isPopOpen()) return;
        commit = null;
        choiceQuery = null;
        choices = List.of();
        for (String f : List.of("pop-find", "pop-line", "pop-area")) id(f).blur();
        id("pop").getClassList().add("hidden");
        busy = press != null && press.moving;
    }

    private void commit() {
        if (commit == null) return;
        if (written().equals(initial) && !always) closePop();
        else commit.accept(written());
    }

    private String written() {
        return area ? ((HTMLTextAreaElement) id("pop-area")).getValue() : ((HTMLInputElement) id("pop-line")).getValue();
    }

    private void popKey(KeyboardEvent e) {
        if (e.isComposing()) return;
        if (e.getKey().equals("Escape")) {
            e.preventDefault();
            closePop();
        } else if (e.getKey().equals("Enter") && (!area || commit == null || e.isCtrlKey() || e.isMetaKey())) {
            e.preventDefault();
            if (commit != null) commit();
            else choose(0);
        }
    }

    private HTMLInputElement find() {
        return (HTMLInputElement) id("pop-find");
    }

    // ==========================================
    // パレット
    // ==========================================

    /** 自作ブロックが先。 */
    private List<BlockPalette.Item> items() {
        List<BlockPalette.Item> out = new ArrayList<>(doc.ownBlocks());
        out.addAll(catalog.getOrDefault(doc.host(), List.of()));
        return out;
    }

    private void palette() {
        if (!visible) return;
        items = BlockPalette.find(items(), ((HTMLInputElement) id("find")).getValue(), BlockPalette.Place.ANY, japanese());
        StringBuilder sb = new StringBuilder();
        String group = null;
        for (int n = 0; n < items.size(); n++) {
            BlockPalette.Item i = items.get(n);
            if (!i.group().equals(group)) {
                group = i.group();
                sb.append("<div class=\"group\">").append(BlockHtml.escape(BlockPalette.groupTitle(group, japanese()))).append("</div>");
            }
            sb.append("<div class=\"pi c-").append(i.category()).append(i.statement() == null ? " value" : "").append("\" data-p=\"").append(n).append("\">")
                    .append(BlockHtml.escape(heading(i))).append("</div>");
        }
        if (items.isEmpty()) sb.append("<div class=\"none\">").append(BlockHtml.escape(t(IdeText.B_NO_MATCH))).append("</div>");
        if (sb.toString().equals(paletteHtml)) return;
        paletteHtml = sb.toString();
        id("items").setInnerHTML(paletteHtml);
        text("help", t(IdeText.B_PALETTE_HELP));
    }

    private void help(Event e) {
        Element item = closest(e, "[data-p]");
        if (item == null) return;
        int n = Integer.parseInt(item.getAttribute("data-p"));
        if (n < items.size()) text("help", describe(items.get(n)));
    }

    private String heading(BlockPalette.Item i) {
        return prefs.labels ? i.heading(japanese()) : i.label();
    }

    private String describe(BlockPalette.Item i) {
        String doc = japanese() ? i.doc().ja() : i.doc().en();
        return i.label() + (i.signature().isEmpty() ? "" : "\n" + i.signature()) + (doc.isEmpty() ? "" : "\n" + doc);
    }

    // ==========================================
    // DOM
    // ==========================================

    private boolean japanese() {
        return locale.getLanguage().equals("ja");
    }

    private String t(IdeText text, Object... args) {
        return text.get(locale, args);
    }

    private static Element element(Event e) {
        Object n = e.getTarget();
        return n instanceof Element x ? x : n instanceof Node y ? y.getParentElement() : null;
    }

    private static Element closest(Event e, String selector) {
        Element el = element(e);
        return el == null ? null : el.closest(selector);
    }

    private Element id(String id) {
        Element e = dom.getElementById(id);
        if (e == null) throw new IllegalStateException("ide.html has no #" + id);
        return e;
    }

    private void text(String id, String text) {
        Element e = id(id);
        if (!text.equals(e.getTextContent())) e.setTextContent(text);
    }
}
