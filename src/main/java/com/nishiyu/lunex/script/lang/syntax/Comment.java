package com.nishiyu.lunex.script.lang.syntax;

import com.nishiyu.lunex.script.lang.Span;

/**
 * ソースのコメント 1 つ。構文木のノードに前・後ろ・中（空のブロックなど）のいずれかとして付き、書式化で同じ相手の近くに戻す。
 *
 * <p>置き方（{@link Placement}）は付け先の決め方と書き戻し方を左右する。
 */
public final class Comment {

    public enum Kind { LINE, BLOCK }

    /** コメントの置かれ方。 */
    public enum Placement {
        /** 行にコメントしかない。 */
        OWN_LINE,
        /** コードの後ろで、行末まで続く。 */
        END_OF_LINE,
        /** 前後にコードがある（{@code a /* x *}{@code / + b} など）。 */
        REMAINING
    }

    private final Kind kind;
    private final String text;
    private final Span span;
    Placement placement = Placement.REMAINING;
    /** このコメントの後に空行がある（ノードの前に付いたときに書き戻す）。 */
    boolean blankLineAfter;

    public Comment(Kind kind, String text, Span span) {
        this.kind = kind;
        this.text = text;
        this.span = span;
    }

    public Kind kind() {
        return kind;
    }

    /** 区切り（{@code //}・{@code /* *}{@code /}）を含む原文。 */
    public String text() {
        return text;
    }

    /** 区切りを除き、前後の空白を落とした中身。構造の比較に使う（行コメントをブロックに直しても変わらない）。 */
    public String content() {
        String body = kind == Kind.LINE ? text.substring(2) : text.substring(2, text.length() - 2);
        return body.strip();
    }

    public Span span() {
        return span;
    }

    public Placement placement() {
        return placement;
    }

    public boolean blankLineAfter() {
        return blankLineAfter;
    }
}
