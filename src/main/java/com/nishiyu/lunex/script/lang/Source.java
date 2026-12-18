package com.nishiyu.lunex.script.lang;

import java.util.Arrays;

/**
 * スクリプトのソース文字列と行の索引。
 *
 * <p>位置の規約（エディタの Monaco と同じ）: 行と列は 1 始まり。列は UTF-16 の単位で数える
 * （絵文字などのサロゲートペアは 2 列）。改行は {@code \n}、{@code \r\n}、{@code \r} のどれも 1 つの改行として扱い、
 * {@code \r\n} の 2 文字はどちらも前の行に属する。
 */
public final class Source {

    /** 1 行・1 列から数えた位置。{@code offset} は {@link String} の添字。 */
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

    public Source(String name, String text) {
        this.name = name;
        this.text = text;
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

    public String name() {
        return name;
    }

    public String text() {
        return text;
    }

    public int lineCount() {
        return lineStarts.length;
    }

    public Position position(int offset) {
        if (offset < 0 || offset > text.length()) throw new IndexOutOfBoundsException(offset);
        int idx = Arrays.binarySearch(lineStarts, offset);
        int line = idx >= 0 ? idx : -idx - 2;
        return new Position(line + 1, offset - lineStarts[line] + 1, offset);
    }

    /** 1 始まりの行・列から添字を求める。範囲外の列は行末に丸める。 */
    public int offset(int line, int column) {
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
