package com.nishiyu.lunex.script.editor.ide;

import java.text.BreakIterator;

/**
 * 文字の編集器の操作（PI-1。DESIGN_PLAN.md B §8.8）: 今の文字と選んでいる範囲から、置き換える範囲と文字を決める。画面には依存しない。
 * 字下げは空白 4 つ（{@code Formatter} の正規形と同じ）。
 */
final class CodeEdits {

    static final int INDENT = 4;

    /** 選んでいる範囲（{@code focus} がカーソル。同じならカーソルだけ）。 */
    record Sel(int anchor, int focus) {
        static Sel at(int offset) {
            return new Sel(offset, offset);
        }

        int start() {
            return Math.min(anchor, focus);
        }

        int end() {
            return Math.max(anchor, focus);
        }

        boolean isEmpty() {
            return anchor == focus;
        }
    }

    /** {@code from}〜{@code to} を {@code text} に置き換え、{@code after} を選ぶ。 */
    record Edit(int from, int to, String text, Sel after) {
        String apply(String s) {
            return s.substring(0, from) + text + s.substring(to);
        }
    }

    private CodeEdits() {
    }

    private static Edit replace(int from, int to, String text) {
        return new Edit(from, to, text, Sel.at(from + text.length()));
    }

    private static int lineStart(String s, int at) {
        return s.lastIndexOf('\n', at - 1) + 1;
    }

    private static int lineEnd(String s, int at) {
        int i = s.indexOf('\n', at);
        return i < 0 ? s.length() : i;
    }

    /** {@code from} から続く空白（{@code to} まで）の終わり。 */
    private static int blanks(String s, int from, int to) {
        int i = from;
        while (i < to && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) i++;
        return i;
    }

    /** 文字の入力・貼り付け。行の先頭の空白の後に {@code }} だけを打ったら、1 段戻す。 */
    static Edit insert(String s, Sel sel, String text) {
        int start = sel.start();
        if (text.equals("}") && sel.isEmpty()) {
            int line = lineStart(s, start);
            if (blanks(s, line, start) == start && blanks(s, start, lineEnd(s, start)) == lineEnd(s, start) && s.substring(line, start).endsWith(" ".repeat(INDENT))) {
                return replace(start - INDENT, sel.end(), text);
            }
        }
        return replace(start, sel.end(), text);
    }

    /** Enter: 前の行の字下げを引き継ぐ。{@code {} の後なら 1 段深くし、すぐ後ろが {@code }} なら、その前に行を分ける。 */
    static Edit newline(String s, Sel sel) {
        int start = sel.start();
        int line = lineStart(s, start);
        String indent = s.substring(line, blanks(s, line, start));
        int before = start;
        while (before > line && (s.charAt(before - 1) == ' ' || s.charAt(before - 1) == '\t')) before--;
        boolean open = before > line && s.charAt(before - 1) == '{';
        int end = sel.end();
        if (!open) return replace(start, end, "\n" + indent);
        String deeper = "\n" + indent + " ".repeat(INDENT);
        int next = blanks(s, end, lineEnd(s, end));
        if (next < s.length() && s.charAt(next) == '}') return new Edit(start, next, deeper + "\n" + indent, Sel.at(start + deeper.length()));
        return replace(start, end, deeper);
    }

    /** Backspace。行の先頭の空白の中なら、前の字下げの位置まで消す。 */
    static Edit backspace(String s, Sel sel) {
        if (!sel.isEmpty()) return replace(sel.start(), sel.end(), "");
        int at = sel.focus();
        if (at == 0) return null;
        int line = lineStart(s, at);
        if (at > line && s.substring(line, at).isBlank() && s.indexOf('\t', line) != line) {
            int n = (at - line) % INDENT == 0 ? INDENT : (at - line) % INDENT;
            return replace(at - n, at, "");
        }
        return replace(characterBefore(s, at), at, "");
    }

    static Edit delete(String s, Sel sel) {
        if (!sel.isEmpty()) return replace(sel.start(), sel.end(), "");
        int at = sel.focus();
        return at == s.length() ? null : replace(at, characterAfter(s, at), "");
    }

    static Edit deleteWordBack(String s, Sel sel) {
        if (!sel.isEmpty()) return replace(sel.start(), sel.end(), "");
        int at = sel.focus();
        if (at == 0) return null;
        int i = at;
        if (s.charAt(i - 1) == '\n') return replace(i - 1, at, "");
        while (i > 0 && isBlank(s.charAt(i - 1))) i--;
        if (i > 0 && s.charAt(i - 1) != '\n') {
            int kind = kind(s.charAt(i - 1));
            while (i > 0 && kind(s.charAt(i - 1)) == kind) i--;
        }
        return replace(i, at, "");
    }

    static Edit deleteWordForward(String s, Sel sel) {
        if (!sel.isEmpty()) return replace(sel.start(), sel.end(), "");
        int at = sel.focus();
        if (at == s.length()) return null;
        int i = at;
        if (s.charAt(i) == '\n') return replace(at, i + 1, "");
        if (!isBlank(s.charAt(i))) {
            int kind = kind(s.charAt(i));
            while (i < s.length() && kind(s.charAt(i)) == kind) i++;
        }
        while (i < s.length() && isBlank(s.charAt(i))) i++;
        return replace(at, i, "");
    }

    /** Tab: カーソルだけなら次の字下げの位置まで空白を入れ、範囲なら、かかっている行をすべて下げる。 */
    static Edit indent(String s, Sel sel) {
        if (sel.isEmpty()) {
            int column = sel.focus() - lineStart(s, sel.focus());
            return replace(sel.focus(), sel.focus(), " ".repeat(INDENT - column % INDENT));
        }
        return lines(s, sel, line -> line.isEmpty() ? line : " ".repeat(INDENT) + line);
    }

    /** Shift+Tab: かかっている行の字下げを 1 段戻す（戻すものがなければ null）。 */
    static Edit outdent(String s, Sel sel) {
        Edit e = lines(s, sel, line -> {
            if (line.startsWith("\t")) return line.substring(1);
            int n = 0;
            while (n < INDENT && n < line.length() && line.charAt(n) == ' ') n++;
            return line.substring(n);
        });
        return s.substring(e.from(), e.to()).equals(e.text()) ? null : e;
    }

    private static Edit lines(String s, Sel sel, java.util.function.UnaryOperator<String> change) {
        int from = lineStart(s, sel.start());
        // 範囲の終わりが行の先頭なら、その行は含めない
        int last = !sel.isEmpty() && sel.end() > from && s.charAt(sel.end() - 1) == '\n' ? sel.end() - 1 : sel.end();
        int to = lineEnd(s, last);
        String[] old = s.substring(from, to).split("\n", -1);
        StringBuilder out = new StringBuilder();
        int at = from;
        int anchor = sel.anchor();
        int focus = sel.focus();
        int movedAnchor = anchor;
        int movedFocus = focus;
        for (int i = 0; i < old.length; i++) {
            String now = change.apply(old[i]);
            int d = now.length() - old[i].length();
            if (i > 0) out.append('\n');
            out.append(now);
            movedAnchor += shift(anchor, at, d);
            movedFocus += shift(focus, at, d);
            at += old[i].length() + 1;
        }
        return new Edit(from, to, out.toString(), new Sel(movedAnchor, movedFocus));
    }

    /** 行の先頭が {@code d} 文字伸びたとき、{@code offset} の動く量（行の先頭にあれば動かさず、縮むときは行の先頭より前に出さない）。 */
    private static int shift(int offset, int line, int d) {
        return offset <= line ? 0 : Math.max(d, line - offset);
    }

    /**
     * カーソルを動かすキー（{@code ArrowLeft}・{@code ArrowRight}・{@code Home}・{@code End}）の後の選択。ほかのキーは null。
     * {@code word} は単語・文書の単位（Ctrl）、{@code extend} は選択を伸ばす（Shift）。
     */
    static Sel move(String s, Sel sel, String key, boolean word, boolean extend) {
        int at = sel.focus();
        boolean collapse = !extend && !sel.isEmpty() && !word;
        int to = switch (key) {
            case "ArrowLeft" -> {
                if (collapse) yield sel.start();
                if (at == 0) yield 0;
                yield word ? deleteWordBack(s, Sel.at(at)).from() : characterBefore(s, at);
            }
            case "ArrowRight" -> {
                if (collapse) yield sel.end();
                if (at == s.length()) yield at;
                yield word ? deleteWordForward(s, Sel.at(at)).to() : characterAfter(s, at);
            }
            case "Home" -> word ? 0 : lineStart(s, at);
            case "End" -> word ? s.length() : lineEnd(s, at);
            default -> -1;
        };
        return to < 0 ? null : new Sel(extend ? sel.anchor() : to, to);
    }

    private static int characterBefore(String s, int at) {
        if (s.charAt(at - 1) == '\n') return at - 1;
        int line = lineStart(s, at);
        BreakIterator it = BreakIterator.getCharacterInstance(java.util.Locale.ROOT);
        it.setText(s.substring(line, lineEnd(s, at)));
        return line + it.preceding(at - line);
    }

    private static int characterAfter(String s, int at) {
        if (s.charAt(at) == '\n') return at + 1;
        int line = lineStart(s, at);
        BreakIterator it = BreakIterator.getCharacterInstance(java.util.Locale.ROOT);
        it.setText(s.substring(line, lineEnd(s, at)));
        return line + it.following(at - line);
    }

    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t';
    }

    /** 語の区切り: 0 改行・1 空白・2 名前・3 記号。 */
    private static int kind(char c) {
        return c == '\n' ? 0 : isBlank(c) ? 1 : Character.isLetterOrDigit(c) || c == '_' || Character.isSurrogate(c) ? 2 : 3;
    }
}
