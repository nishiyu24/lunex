package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.script.editor.ide.CodeEdits.Edit;
import com.nishiyu.lunex.script.editor.ide.CodeEdits.Sel;
import com.nishiyu.lunex.script.editor.ide.Highlighter.Mark;
import com.nishiyu.lunex.script.editor.ide.Highlighter.Run;
import io.github.bulixengine.web.Document;
import io.github.bulixengine.web.Element;
import io.github.bulixengine.web.Event;
import io.github.bulixengine.web.HTMLElement;
import io.github.bulixengine.web.InputEvent;
import io.github.bulixengine.web.KeyboardEvent;
import io.github.bulixengine.web.Node;
import io.github.bulixengine.web.Selection;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 色分けのある文字の編集器（PI-1。DESIGN_PLAN.md B §8.8 の C1）。{@code contenteditable="plaintext-only"} の中に、1 行を 1 つの
 * {@code <div>} で置く。
 *
 * <p><b>正はこのクラスの文字</b>: 入力（{@code beforeinput}）は DOM に入れさせず、{@link CodeEdits} で文字を直してから、変わった行だけを
 * 描き直す。IME の変換中の文字だけは DOM に直に入る（取り消せない）ので、確定したときに DOM から読み直す。
 *
 * <p>公開の DOM だけを使う。View の論理のスレッドだけから呼ぶ。
 */
final class CodeEditor {

    /** 1 行の高さ（{@code ide.html} の {@code --line} と同じ値）。 */
    static final int LINE_HEIGHT = 20;
    /** カーソルの上下に残す行。 */
    private static final int MARGIN_LINES = 2;
    /** カーソルの左右に残す幅と、左へ戻すときに手前まで見せる幅（ピクセル）。 */
    private static final int MARGIN_LEFT = 16;
    private static final int MARGIN_RIGHT = 32;
    private static final int BACK = 64;

    interface Listener {
        /** 利用者が文字を変えた。 */
        void edited(String text);

        void undo();

        void redo();

        /** クリップボードに入れる。 */
        void copy(String text);

        /** カーソルが動いた。 */
        void moved();
    }

    private final Document document;
    private final Element scroller;
    private final Element gutter;
    private final Element code;
    private final Element ruler;
    private final Listener listener;
    /** 表示している文字（改行は {@code \n}）。 */
    private String text = "";
    private boolean script;
    private boolean enabled;
    private List<Mark> marks = List.of();
    /** DOM に描いてある行。 */
    private List<List<Run>> drawn = List.of();
    private int gutterLines;
    /** 最後に分かっている選択（ほかの欄にフォーカスがある間も覚えておく）。 */
    private Sel selection = Sel.at(0);
    /** このクラスが DOM を直している間（{@code selectionchange} を無視する）。 */
    private boolean updating;
    private boolean composing;
    /** 上下の移動で保つ桁（半角の数）と、それを決めたときのカーソル（動いていれば決め直す）。 */
    private int wantedCells;
    private int wantedFor = -1;

    /** {@code ruler} は文字の幅を測る見えない要素（書体は {@code code} と同じ）。{@code on} はイベントの登録（画面の排他と生存の確認を挟む）。 */
    CodeEditor(Document document, Element scroller, Element gutter, Element code, Element ruler, Registrar on, Listener listener) {
        this.document = document;
        this.scroller = scroller;
        this.gutter = gutter;
        this.code = code;
        this.ruler = ruler;
        this.listener = listener;
        on.add(code, "beforeinput", e -> beforeInput((InputEvent) e));
        on.add(code, "input", e -> {
            if (!composing) readBack(); // 取り消せなかった入力
        });
        on.add(code, "compositionstart", e -> composing = true);
        on.add(code, "compositionend", e -> {
            composing = false;
            readBack();
        });
        on.add(code, "keydown", e -> key((KeyboardEvent) e));
        on.add(document, "selectionchange", e -> selectionChanged());
    }

    interface Registrar {
        void add(io.github.bulixengine.web.EventTarget target, String type, Consumer<Event> handler);
    }

    // ==========================================
    // 外から
    // ==========================================

    String text() {
        return text;
    }

    Sel selection() {
        return selection;
    }

    /** カーソルの行と列（1 から）。 */
    int[] position() {
        int at = selection.focus();
        int line = 1;
        int start = 0;
        for (int i = text.indexOf('\n'); i >= 0 && i < at; i = text.indexOf('\n', i + 1)) {
            line++;
            start = i + 1;
        }
        return new int[]{line, at - start + 1};
    }

    /** 別の文書を表示する。{@code \r\n} は {@code \n} にして表示する。 */
    void show(String next, boolean script, int caret) {
        this.script = script;
        marks = List.of();
        text = normalize(next);
        render();
        enable(true);
        select(Sel.at(caret));
        scroller.scrollTo(0, 0);
        reveal();
    }

    /** 表示を空にして、編集できなくする。 */
    void clear() {
        show("", false, 0);
        enable(false);
    }

    private void enable(boolean on) {
        if (enabled == on) return;
        enabled = on;
        ((HTMLElement) code).setContentEditable(on ? "plaintext-only" : "false");
    }

    /** この編集器の外で変わった文字（元に戻す・保存の書式化）。カーソルは変わった所の終わりに置く。 */
    void replace(String next) {
        next = normalize(next);
        if (next.equals(text)) return;
        int from = 0;
        int max = Math.min(text.length(), next.length());
        while (from < max && text.charAt(from) == next.charAt(from)) from++;
        int tail = 0;
        while (tail < max - from && text.charAt(text.length() - 1 - tail) == next.charAt(next.length() - 1 - tail)) tail++;
        Sel old = selection;
        int oldEnd = text.length() - tail;
        int newEnd = next.length() - tail;
        // 行ごと消した・足したときの違いの取り方は 1 つに決まらない。行の終わりから始まる取り方があれば、そちらにする
        if (from == oldEnd || from == newEnd) {
            String longer = from == oldEnd ? next : text;
            int end = Math.max(oldEnd, newEnd);
            int back = 0;
            while (from - back > 0 && longer.charAt(from - back) != '\n' && longer.charAt(from - back - 1) == longer.charAt(end - back - 1)) back++;
            if (longer.charAt(from - back) == '\n') {
                from -= back;
                oldEnd -= back;
                newEnd -= back;
            }
        }
        moveMarks(from, oldEnd, newEnd - from);
        text = next;
        render();
        // 変わった範囲の外にカーソルがあれば、その文字の所に残す
        int caret = old.focus() <= from ? old.focus() : old.focus() >= oldEnd ? old.focus() + newEnd - oldEnd : newEnd;
        select(Sel.at(caret));
        reveal();
        listener.moved();
    }

    /** 誤りと警告の下線を付け直す。 */
    void setMarks(List<Mark> next) {
        if (marks.equals(next)) return;
        marks = List.copyOf(next);
        if (!composing) redraw();
    }

    /** 下線の今の位置（入力で動く。なくなっていれば -1）。 */
    int markAt(int index) {
        return index < marks.size() ? marks.get(index).from() : -1;
    }

    void goTo(int offset) {
        code.focus();
        select(Sel.at(Math.max(0, Math.min(offset, text.length()))));
        reveal();
        listener.moved();
    }

    void focus() {
        code.focus();
        select(selection);
    }

    static String normalize(String s) {
        return s.replace("\r\n", "\n").replace('\r', '\n');
    }

    // ==========================================
    // 入力
    // ==========================================

    private void beforeInput(InputEvent e) {
        if (!e.isCancelable()) return; // 変換中の文字
        e.preventDefault();
        if (!enabled || composing) return;
        String data = e.getData() == null ? "" : normalize(e.getData());
        Sel s = selection;
        Edit edit = switch (e.getInputType()) {
            case "insertText", "insertFromPaste", "insertReplacementText" -> data.isEmpty() ? null : CodeEdits.insert(text, s, data);
            case "insertLineBreak", "insertParagraph" -> CodeEdits.newline(text, s);
            case "deleteContentBackward" -> CodeEdits.backspace(text, s);
            case "deleteContentForward" -> CodeEdits.delete(text, s);
            case "deleteWordBackward" -> CodeEdits.deleteWordBack(text, s);
            case "deleteWordForward" -> CodeEdits.deleteWordForward(text, s);
            case "deleteByCut" -> s.isEmpty() ? null : CodeEdits.delete(text, s);
            default -> null; // 知らない操作（ドラッグでの移動など）は行わない
        };
        apply(edit);
    }

    private void apply(Edit edit) {
        if (edit == null) return;
        moveMarks(edit.from(), edit.to(), edit.text().length());
        text = edit.apply(text);
        render();
        select(edit.after());
        reveal();
        listener.edited(text);
        listener.moved();
    }

    private void key(KeyboardEvent e) {
        if (!enabled || e.isComposing() || composing) return;
        boolean ctrl = e.isCtrlKey() || e.isMetaKey();
        String key = e.getKey();
        // エンジンの左右の移動は、行をまたぐと次の行の先頭を飛ばす（rc.9）ので、自分で動かす
        Sel moved = e.isAltKey() ? null : CodeEdits.move(text, selection, key, ctrl, e.isShiftKey());
        if (moved != null) {
            e.preventDefault();
            select(moved);
            reveal();
            listener.moved();
            return;
        }
        if (ctrl && !e.isAltKey()) {
            String letter = key.toLowerCase(java.util.Locale.ROOT);
            if (letter.equals("z") || letter.equals("y")) {
                e.preventDefault();
                if (letter.equals("y") || e.isShiftKey()) listener.redo();
                else listener.undo();
            } else if (letter.equals("c") || letter.equals("x")) {
                // エンジンのコピーは、空行を含む範囲の文字が欠ける（rc.9）ので、自分の文字から取る。貼り付けは beforeinput で受ける
                e.preventDefault();
                if (selection.isEmpty()) return;
                listener.copy(text.substring(selection.start(), selection.end()));
                if (letter.equals("x")) apply(CodeEdits.delete(text, selection));
            }
            return;
        }
        switch (key) {
            case "Tab" -> {
                e.preventDefault(); // フォーカスを移さない
                apply(e.isShiftKey() ? CodeEdits.outdent(text, selection) : CodeEdits.indent(text, selection));
            }
            // エンジンの上下の移動は空行を飛ばす（rc.9）ので、自分で動かす
            case "ArrowUp", "ArrowDown" -> {
                e.preventDefault();
                vertical(key.equals("ArrowUp") ? -1 : 1, e.isShiftKey());
            }
            case "PageUp", "PageDown" -> {
                e.preventDefault();
                int rows = Math.max(1, scroller.getClientHeight() / LINE_HEIGHT - 1);
                vertical(key.equals("PageUp") ? -rows : rows, e.isShiftKey());
            }
            default -> {
            }
        }
    }

    /** {@code rows} 行動かす。短い行を通っても、はじめの桁に戻る。最初の行の上は行の先頭、最後の行の下は行の終わり。 */
    private void vertical(int rows, boolean extend) {
        int[] at = lineColumn(selection.focus());
        if (wantedFor != selection.focus()) wantedCells = cells(at[0], at[1]);
        int line = at[0] + rows;
        int focus;
        if (line < 0 && at[0] == 0) focus = 0;
        else if (line >= drawn.size() && at[0] == drawn.size() - 1) focus = text.length();
        else focus = atCells(Math.max(0, Math.min(drawn.size() - 1, line)), wantedCells);
        select(new Sel(extend ? selection.anchor() : focus, focus));
        wantedFor = focus;
        reveal();
        listener.moved();
    }

    /** DOM に直に入った文字（IME の確定など）を読み直す。 */
    private void readBack() {
        StringBuilder sb = new StringBuilder();
        for (Node n = code.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n != code.getFirstChild()) sb.append('\n');
            String t = n.getTextContent();
            sb.append(t == null ? "" : normalize(t));
        }
        String now = sb.toString();
        if (now.equals(text)) {
            redraw(); // 変換を取り消した: 途中の文字で崩れた行を元に戻す
            return;
        }
        Sel s = readSelection(now);
        int from = 0;
        int max = Math.min(text.length(), now.length());
        while (from < max && text.charAt(from) == now.charAt(from)) from++;
        int tail = 0;
        while (tail < max - from && text.charAt(text.length() - 1 - tail) == now.charAt(now.length() - 1 - tail)) tail++;
        moveMarks(from, text.length() - tail, now.length() - tail - from);
        text = now;
        drawn = List.of(); // DOM の中身は分からなくなっているので、すべて描き直す
        render();
        select(s != null ? s : Sel.at(now.length() - tail));
        reveal();
        listener.edited(text);
        listener.moved();
    }

    /** 置き換えに合わせて下線を動かす。置き換えた範囲にかかる下線は、次の解析まで消す。 */
    private void moveMarks(int from, int to, int length) {
        if (marks.isEmpty()) return;
        List<Mark> out = new ArrayList<>();
        int d = length - (to - from);
        for (Mark m : marks) {
            if (m.to() <= from) out.add(m);
            else if (m.from() >= to) out.add(new Mark(m.from() + d, m.to() + d, m.error()));
            else out.add(new Mark(Math.min(m.from(), from), Math.min(m.from(), from), m.error())); // 位置だけ残す（一覧から飛べる）
        }
        marks = out;
    }

    // ==========================================
    // 描く
    // ==========================================

    /** 選択を保って描き直す（文字は変わらない）。 */
    private void redraw() {
        boolean inside = isInside(document.getSelection().getFocusNode());
        render();
        if (inside) select(selection);
    }

    /** 変わった行だけを DOM に反映する。 */
    private void render() {
        List<List<Run>> next = Highlighter.lines(text, script, marks);
        updating = true;
        try {
            int n = drawn.size();
            int m = next.size();
            int head = 0;
            while (head < n && head < m && drawn.get(head).equals(next.get(head))) head++;
            int tail = 0;
            while (tail < n - head && tail < m - head && drawn.get(n - 1 - tail).equals(next.get(m - 1 - tail))) tail++;
            if (n == 0 || n - head - tail > 400 || m - head - tail > 400) {
                StringBuilder sb = new StringBuilder();
                for (List<Run> line : next) sb.append("<div>").append(html(line)).append("</div>");
                code.setInnerHTML(sb.toString());
            } else if (n == m) {
                Node row = child(head);
                for (int i = head; i < m - tail; i++, row = row.getNextSibling()) {
                    if (!drawn.get(i).equals(next.get(i))) ((Element) row).setInnerHTML(html(next.get(i)));
                }
            } else {
                Node row = child(head);
                for (int i = head; i < n - tail; i++) {
                    Node after = row.getNextSibling();
                    code.removeChild(row);
                    row = after;
                }
                for (int i = head; i < m - tail; i++) {
                    Element div = document.createElement("div");
                    div.setInnerHTML(html(next.get(i)));
                    code.insertBefore(div, row);
                }
            }
            drawn = next;
            if (gutterLines != m) {
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i <= m; i++) sb.append(i).append('\n');
                gutter.setTextContent(sb.toString());
                gutterLines = m;
            }
        } finally {
            updating = false;
        }
    }

    private static String html(List<Run> runs) {
        if (runs.isEmpty()) return "<br>";
        StringBuilder sb = new StringBuilder();
        for (Run r : runs) {
            String t = r.text().replace("&", "&amp;").replace("<", "&lt;").replace('\0', '\uFFFD');
            if (r.style().isEmpty()) sb.append(t);
            else sb.append("<span class=\"").append(r.style()).append("\">").append(t).append("</span>");
        }
        return sb.toString();
    }

    private Node child(int index) {
        Node n = index * 2 > drawn.size() ? code.getLastChild() : code.getFirstChild();
        if (index * 2 > drawn.size()) {
            if (index == drawn.size()) return null;
            for (int i = drawn.size() - 1; i > index; i--) n = n.getPreviousSibling();
        } else {
            for (int i = 0; i < index; i++) n = n.getNextSibling();
        }
        return n;
    }

    // ==========================================
    // 選択とスクロール
    // ==========================================

    private boolean isInside(Node n) {
        return n != null && code.contains(n);
    }

    private void selectionChanged() {
        if (updating || composing) return;
        Sel s = readSelection(text);
        if (s == null || s.equals(selection)) return;
        selection = s;
        reveal();
        listener.moved();
    }

    /** DOM の選択（編集器の外なら null）。 */
    private Sel readSelection(String of) {
        Selection s = document.getSelection();
        if (!isInside(s.getFocusNode()) || !isInside(s.getAnchorNode())) return null;
        int focus = offset(s.getFocusNode(), s.getFocusOffset());
        int anchor = s.isCollapsed() ? focus : offset(s.getAnchorNode(), s.getAnchorOffset());
        return new Sel(Math.min(anchor, of.length()), Math.min(focus, of.length()));
    }

    /** DOM の位置 → 文字の位置。 */
    private int offset(Node node, int at) {
        int out = 0;
        Node row = node;
        if (node == code) { // 行の間
            Node r = code.getFirstChild();
            for (int i = 0; i < at && r != null; i++, r = r.getNextSibling()) out += length(r) + 1;
            return r == null ? Math.max(0, out - 1) : out;
        }
        if (node.getNodeType() == Node.TEXT_NODE) {
            out = at;
        } else {
            Node c = node.getFirstChild();
            for (int i = 0; i < at && c != null; i++, c = c.getNextSibling()) out += length(c);
        }
        while (row.getParentNode() != code) {
            for (Node p = row.getPreviousSibling(); p != null; p = p.getPreviousSibling()) out += length(p);
            row = row.getParentNode();
        }
        for (Node p = row.getPreviousSibling(); p != null; p = p.getPreviousSibling()) out += length(p) + 1;
        return out;
    }

    private static int length(Node n) {
        String t = n.getTextContent();
        return t == null ? 0 : t.length();
    }

    /** 0 からの行と列。 */
    private int[] lineColumn(int offset) {
        int line = 0;
        int start = 0;
        for (int i = text.indexOf('\n'); i >= 0 && i < offset; i = text.indexOf('\n', i + 1)) {
            line++;
            start = i + 1;
        }
        return new int[]{line, offset - start};
    }

    private int offset(int line, int column) {
        int start = 0;
        for (int i = 0; i < line; i++) start = text.indexOf('\n', start) + 1;
        int end = text.indexOf('\n', start);
        return Math.min(start + column, end < 0 ? text.length() : end);
    }

    /** 文字の位置 → DOM の位置。 */
    private Object[] point(int offset) {
        int[] at = lineColumn(offset);
        Node row = child(at[0]);
        int left = at[1];
        Node last = null;
        for (Node n = row.getFirstChild(); n != null; n = n.getNextSibling()) {
            Node t = n.getNodeType() == Node.TEXT_NODE ? n : n.getFirstChild();
            if (t == null || t.getNodeType() != Node.TEXT_NODE) continue;
            int length = length(t);
            if (left <= length) return new Object[]{t, left};
            left -= length;
            last = t;
        }
        return last == null ? new Object[]{row, 0} : new Object[]{last, length(last)};
    }

    private void select(Sel s) {
        selection = new Sel(Math.min(s.anchor(), text.length()), Math.min(s.focus(), text.length()));
        Object[] focus = point(selection.focus());
        updating = true;
        try {
            if (selection.isEmpty()) {
                document.getSelection().collapse((Node) focus[0], (int) focus[1]);
            } else {
                Object[] anchor = point(selection.anchor());
                document.getSelection().setBaseAndExtent((Node) anchor[0], (int) anchor[1], (Node) focus[0], (int) focus[1]);
            }
        } finally {
            updating = false;
        }
    }

    /** カーソルが見えるようにスクロールする。 */
    private void reveal() {
        int[] at = lineColumn(selection.focus());
        double top = scroller.getScrollTop();
        double left = scroller.getScrollLeft();
        int height = scroller.getClientHeight();
        int margin = height > LINE_HEIGHT * (MARGIN_LINES * 2 + 2) ? LINE_HEIGHT * MARGIN_LINES : 0;
        double y = at[0] * LINE_HEIGHT;
        double nextTop = Math.max(0, y - margin < top ? y - margin : y + LINE_HEIGHT + margin > top + height ? y + LINE_HEIGHT + margin - height : top);
        double nextLeft = scroller.getScrollWidth() > scroller.getClientWidth() ? nextLeft(at, left) : 0; // はみ出していなければ測らない
        if (nextTop != top || nextLeft != left) scroller.scrollTo(nextLeft, nextTop);
    }

    private double nextLeft(int[] at, double left) {
        double x = width(at[0], at[1]);
        int width = scroller.getClientWidth() - gutter.getClientWidth();
        return x < left + MARGIN_LEFT ? Math.max(0, x - BACK) : x + MARGIN_RIGHT > left + width ? x + MARGIN_RIGHT - width : left;
    }

    /**
     * 行の先頭から {@code column} 文字までの、描いたときの幅（ピクセル）。等幅フォントの幅は OS で違い、全角の幅も半角の 2 倍とは限らないので、
     * 桁の数からは求めずに測る（エンジンの {@code Range} は、まだ位置を返さない）。
     */
    private double width(int line, int column) {
        if (column == 0) return 0;
        int start = offset(line, 0);
        ruler.setTextContent(text.substring(start, start + column));
        return ruler.getBoundingClientRect().getWidth();
    }

    private static int cell(char c) {
        return c == '\t' ? 4 : Character.isLowSurrogate(c) ? 0 : c >= 0x1100 ? 2 : 1;
    }

    /** 行の先頭からの桁（半角の数。全角は 2）。上下の移動で桁を保つために使う。 */
    private int cells(int line, int column) {
        int start = offset(line, 0);
        int out = 0;
        for (int i = start; i < start + column; i++) out += cell(text.charAt(i));
        return out;
    }

    /** 行の中で、幅が {@code cells} に近い位置。 */
    private int atCells(int line, int cells) {
        int i = offset(line, 0);
        int width = 0;
        while (i < text.length() && text.charAt(i) != '\n') {
            int w = cell(text.charAt(i));
            if (width + w > cells && (cells - width) * 2 < w) break;
            if (width >= cells && w > 0) break;
            width += w;
            i++;
        }
        return i;
    }
}
