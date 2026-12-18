package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;

/**
 * エディタ（Monaco）へ渡す位置（PL-4）。行・列は 1 から、列は UTF-16 の単位、改行は {@code \r\n}・{@code \r}・{@code \n} の
 * どれも 1 つ（{@link Source} と Monaco の規約は同じ）。
 */
public final class Ranges {

    /** 始まりと終わり（終わりは範囲の直後）。 */
    public record Range(Source.Position start, Source.Position end) {
    }

    private Ranges() {
    }

    public static Range of(Source source, Span span) {
        return new Range(source.position(span.start()), source.position(span.end()));
    }

    /**
     * 診断の表示範囲。長さ 0 の範囲（{@code ;} の抜けなど）は、エディタで見えるよう隣の 1 文字に広げる。
     * 右に同じ行の文字があればそれを、なければ（行末・ファイルの末尾）左の 1 文字を含める。改行文字は含めない。
     */
    public static Range display(Source source, Span span) {
        if (span.length() > 0) return of(source, span);
        String text = source.text();
        int at = span.start();
        if (at < text.length() && !isNewline(text.charAt(at))) {
            int end = at + (Character.isHighSurrogate(text.charAt(at)) && at + 1 < text.length() ? 2 : 1);
            return of(source, new Span(at, end));
        }
        if (at > 0 && !isNewline(text.charAt(at - 1))) {
            int start = at - (Character.isLowSurrogate(text.charAt(at - 1)) && at >= 2 ? 2 : 1);
            return of(source, new Span(start, at));
        }
        return of(source, span);
    }

    private static boolean isNewline(char c) {
        return c == '\n' || c == '\r';
    }
}
