package com.nishiyu.lunex.script.lang.syntax;

import com.nishiyu.lunex.script.lang.Span;

/**
 * 字句 1 つ。{@code text} はソースの原文。{@code value} は文字列・補間文字列の部分の中身（エスケープを解いたもの）か、
 * 数値（整数は {@link Long}、小数は {@link Double}）。
 *
 * @param newlineBefore 直前（前の字句との間）に改行があるか。書式化で元の改行を残すのに使う
 */
public record Token(Kind kind, String text, Object value, Span span, boolean newlineBefore) {

    public enum Kind {
        EOF,
        IDENT,
        /** 予約語（{@link Lexer#KEYWORDS}）。{@code text} が語そのもの。 */
        KEYWORD,
        NUMBER,
        STRING,
        /** 文字 {@code 'a'}（{@code value} は {@link Character}。PC-6h）。 */
        CHAR,
        /** 置換のない補間文字列（{@code $"…"}）。 */
        INTERP_FULL,
        /** 補間文字列の先頭（{@code $"} と {@code {} の間）。 */
        INTERP_HEAD,
        /** 補間文字列の途中（{@code }} と {@code {} の間）。 */
        INTERP_MIDDLE,
        /** 補間文字列の末尾（{@code }} と {@code "} の間）。 */
        INTERP_TAIL,
        /** 置換の書式（{@code {x:F1}} の {@code :F1}。{@code value} は {@code :} の後の文字。PC-6f）。 */
        INTERP_FORMAT,
        PUNCT
    }

    public boolean is(String punctOrKeyword) {
        return (kind == Kind.PUNCT || kind == Kind.KEYWORD) && text.equals(punctOrKeyword);
    }

    public boolean isIdent(String name) {
        return kind == Kind.IDENT && text.equals(name);
    }

    /** プロパティ名として使える語（識別子か予約語）。 */
    public boolean isIdentifierName() {
        return kind == Kind.IDENT || kind == Kind.KEYWORD;
    }

    public boolean isInterpolation() {
        return kind == Kind.INTERP_FULL || kind == Kind.INTERP_HEAD || kind == Kind.INTERP_MIDDLE || kind == Kind.INTERP_TAIL
                || kind == Kind.INTERP_FORMAT;
    }

    public int start() {
        return span.start();
    }

    public int end() {
        return span.end();
    }

    /** 診断に出す表記。 */
    public String display() {
        return switch (kind) {
            case EOF -> "end of input";
            case STRING -> "string";
            case CHAR -> "character " + text;
            case NUMBER -> "number " + text;
            case INTERP_FULL, INTERP_HEAD, INTERP_MIDDLE, INTERP_TAIL -> "interpolated string";
            case INTERP_FORMAT -> "':'";
            default -> "'" + text + "'";
        };
    }
}
