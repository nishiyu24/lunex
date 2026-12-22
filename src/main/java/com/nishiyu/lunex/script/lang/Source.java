package com.nishiyu.lunex.script.lang;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * スクリプトのソース文字列と行の索引。
 *
 * <p>位置の規約（エディタの Monaco と同じ）: 行と列は 1 始まり。列は UTF-16 の単位で数える
 * （絵文字などのサロゲートペアは 2 列）。改行は {@code \n}、{@code \r\n}、{@code \r} のどれも 1 つの改行として扱い、
 * {@code \r\n} の 2 文字はどちらも前の行に属する。
 *
 * <p>補助クラスのファイル（PC-7）は {@link #append} で後ろにつなぐ。{@link Span} の添字は全体で通しになり、行と列はファイルごとに数える
 * （{@link #position}）。最初のファイルの添字は 1 つだけのときと同じ。
 */
public final class Source {

    /** 1 行・1 列から数えた位置。{@code offset} はそのファイルの {@link String} の添字。 */
    public record Position(int line, int column, int offset) {
        @Override
        public String toString() {
            return line + ":" + column;
        }
    }

    private final String name;
    private final String text;
    /** 各行の先頭の添字（昇順）。 */
    private final int[] lineStarts;
    /** つないだファイル（1 つだけなら空）。 */
    private final List<Part> parts;

    private record Part(int start, Source file) {
    }

    public Source(String name, String text) {
        this(name, text, List.of());
    }

    private Source(String name, String text, List<Part> parts) {
        this.name = name;
        this.text = text;
        this.parts = parts;
        int[] starts = new int[16];
        int count = 0;
        starts[count++] = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') continue;
            if (c == '\n' || c == '\r') {
                if (count == starts.length) starts = Arrays.copyOf(starts, count * 2);
                starts[count++] = i + 1;
            }
        }
        this.lineStarts = Arrays.copyOf(starts, count);
    }

    public static Source of(String text) {
        return new Source("<input>", text);
    }

    /** {@code next} を後ろにつないだもの。{@code next} の始まりは {@link #lastStart}。 */
    public Source append(Source next) {
        List<Part> all = new ArrayList<>(parts.isEmpty() ? List.of(new Part(0, this)) : parts);
        all.add(new Part(text.length() + 1, next));
        return new Source(name, text + "\n" + next.text, List.copyOf(all));
    }

    /** 最後につないだファイルの始まりの添字（1 つだけなら 0）。 */
    public int lastStart() {
        return parts.isEmpty() ? 0 : parts.get(parts.size() - 1).start;
    }

    private Part partAt(int offset) {
        Part found = parts.get(0);
        for (Part p : parts) if (p.start <= offset) found = p;
        return found;
    }

    /** {@code offset} を含むファイル（1 つだけなら自分）。 */
    public Source fileAt(int offset) {
        return parts.isEmpty() ? this : partAt(offset).file;
    }

    /** 診断・ログに出す位置: 最初のファイルなら {@code 行:列}、つないだファイルなら {@code 名前:行:列}。 */
    public String locate(int offset) {
        String at = position(offset).toString();
        return parts.isEmpty() || partAt(offset).start == 0 ? at : fileAt(offset).name + ":" + at;
    }

    /** 最初のファイルの名前。 */
    public String name() {
        return name;
    }

    public String text() {
        return text;
    }

    /** 行の数（つないだものなら全体の）。 */
    public int lineCount() {
        return lineStarts.length;
    }

    public Position position(int offset) {
        if (offset < 0 || offset > text.length()) throw new IndexOutOfBoundsException(offset);
        if (!parts.isEmpty()) {
            Part p = partAt(offset);
            return p.file.position(Math.min(offset - p.start, p.file.text.length()));
        }
        int idx = Arrays.binarySearch(lineStarts, offset);
        int line = idx >= 0 ? idx : -idx - 2;
        return new Position(line + 1, offset - lineStarts[line] + 1, offset);
    }

    /** 1 始まりの行・列から添字を求める（つないだものなら最初のファイルの）。範囲外の列は行末に丸める。 */
    public int offset(int line, int column) {
        if (!parts.isEmpty()) return parts.get(0).file.offset(line, column);
        if (line < 1 || line > lineStarts.length) throw new IndexOutOfBoundsException("line " + line);
        int start = lineStarts[line - 1];
        int end = line < lineStarts.length ? lineStarts[line] : text.length();
        // 行末の改行文字は行の内容に含めない
        int contentEnd = end;
        while (contentEnd > start && (text.charAt(contentEnd - 1) == '\n' || text.charAt(contentEnd - 1) == '\r')) contentEnd--;
        return Math.min(start + Math.max(column, 1) - 1, contentEnd);
    }

    public String slice(Span span) {
        return text.substring(span.start(), span.end());
    }

    /** {@code from} から {@code to} までに改行がいくつあるか。 */
    public int newlinesBetween(int from, int to) {
        if (from >= to) return 0;
        return position(to).line() - position(from).line();
    }
}
