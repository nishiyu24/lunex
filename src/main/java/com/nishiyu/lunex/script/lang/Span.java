package com.nishiyu.lunex.script.lang;

/**
 * ソース上の範囲。{@code start} と {@code end} は Java の {@link String} の添字（UTF-16 の単位）で、
 * {@code end} は範囲の直後を指す。行・列への変換は {@link Source#position(int)}。
 */
public record Span(int start, int end) {

    public static final Span NONE = new Span(0, 0);

    public Span {
        if (start < 0 || end < start) throw new IllegalArgumentException("bad span " + start + ".." + end);
    }

    public static Span of(Span from, Span to) {
        return new Span(from.start, Math.max(from.start, to.end));
    }

    public int length() {
        return end - start;
    }

    public boolean contains(Span other) {
        return start <= other.start && other.end <= end;
    }
}
