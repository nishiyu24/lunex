package com.nishiyu.lunex.script.lang.syntax;

import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.syntax.Ast.Node;
import com.nishiyu.lunex.script.lang.syntax.Comment.Placement;

import java.util.List;

/**
 * コメントを構文木のノードに付ける。
 *
 * <p>コメントを囲む最も内側のノードの子から、直前の子（preceding）と直後の子（following）を探し、置き方で付け先を決める。
 * <ul>
 *   <li>行にコメントだけ: 直後の子の前 → 直前の子の後ろ → 囲むノードの中</li>
 *   <li>コードの後ろで行末まで: 直前の子の後ろ → 直後の子の前 → 囲むノードの中</li>
 *   <li>前後にコード: 直前の子との間に字句がなければ直前の子の後ろ、あれば直後の子の前</li>
 * </ul>
 * 書式化はこの規則で同じ相手に戻る位置へコメントを書くので、もう一度解析しても付け先は変わらない。
 * あわせて、並んだノードの間の空行（{@link Node#blankLineBefore}）を記録する。
 */
final class CommentAttacher {

    private final Source source;
    private final String text;
    private final List<Token> tokens;

    private CommentAttacher(Source source, List<Token> tokens) {
        this.source = source;
        this.text = source.text();
        this.tokens = tokens;
    }

    static void attach(Source source, Ast.Program program, List<Comment> comments, List<Token> tokens) {
        CommentAttacher a = new CommentAttacher(source, tokens);
        for (Comment c : comments) {
            c.placement = a.placementOf(c);
            a.attachOne(program, c);
        }
        for (int i = 0; i < comments.size(); i++) {
            Comment c = comments.get(i);
            int next = a.firstTokenStart(c.span().end());
            if (i + 1 < comments.size()) next = Math.min(next, comments.get(i + 1).span().start());
            c.blankLineAfter = next < source.text().length() && source.newlinesBetween(c.span().end(), next) >= 2;
        }
        a.markBlankLines(program);
    }

    private Placement placementOf(Comment c) {
        int lineStart = c.span().start();
        while (lineStart > 0 && !Lexer.isLineTerminator(text.charAt(lineStart - 1))) lineStart--;
        boolean codeBefore = !text.substring(lineStart, c.span().start()).isBlank();
        int lineEnd = c.span().end();
        while (lineEnd < text.length() && !Lexer.isLineTerminator(text.charAt(lineEnd))) lineEnd++;
        boolean codeAfter = !text.substring(c.span().end(), lineEnd).isBlank();
        if (codeAfter) return Placement.REMAINING;
        return codeBefore ? Placement.END_OF_LINE : Placement.OWN_LINE;
    }

    private void attachOne(Node root, Comment c) {
        Node enclosing = root;
        Node preceding = null;
        Node following = null;
        descend:
        while (true) {
            preceding = null;
            following = null;
            for (Node child : enclosing.children()) {
                if (child.span().start() <= c.span().start() && c.span().end() <= child.span().end()
                        && child.span().length() > 0) {
                    enclosing = child;
                    continue descend;
                }
                if (child.span().end() <= c.span().start()) {
                    preceding = child;
                } else if (c.span().end() <= child.span().start()) {
                    following = child;
                    break;
                }
            }
            break;
        }
        switch (c.placement) {
            case OWN_LINE -> {
                // 属性とメソッドの間の行は、属性の後の行に残す（PK-2）
                if (preceding instanceof Ast.BlockAttribute) preceding.addTrailing(c);
                else if (following != null) following.addLeading(c);
                else if (preceding != null) preceding.addTrailing(c);
                else enclosing.addDangling(c);
            }
            case END_OF_LINE -> {
                if (preceding != null) preceding.addTrailing(c);
                else if (following != null) following.addLeading(c);
                else enclosing.addDangling(c);
            }
            case REMAINING -> {
                if (preceding != null && (following == null || !tokenBetween(preceding.span().end(), c.span().start()))) {
                    preceding.addTrailing(c);
                } else if (following != null) {
                    following.addLeading(c);
                } else {
                    enclosing.addDangling(c);
                }
            }
        }
    }

    /** {@code [from, to)} に字句が始まるか。 */
    private boolean tokenBetween(int from, int to) {
        return firstTokenStart(from) < to;
    }

    /** {@code from} 以降に始まる最初の字句の位置（なければソースの長さ）。 */
    private int firstTokenStart(int from) {
        int lo = 0;
        int hi = tokens.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (tokens.get(mid).start() < from) lo = mid + 1;
            else hi = mid - 1;
        }
        if (lo >= tokens.size() || tokens.get(lo).kind() == Token.Kind.EOF) return text.length();
        return tokens.get(lo).start();
    }

    /** 兄弟の間の空行を記録する（コメントを含めた範囲で比べる）。 */
    private void markBlankLines(Node node) {
        Node prev = null;
        for (Node child : node.children()) {
            if (prev != null) {
                int prevEnd = extendedEnd(prev);
                int start = extendedStart(child);
                child.blankLineBefore = prevEnd < start && source.newlinesBetween(prevEnd, start) >= 2;
            }
            markBlankLines(child);
            prev = child;
        }
    }

    private static int extendedStart(Node n) {
        return n.leading().isEmpty() ? n.span().start() : Math.min(n.span().start(), n.leading().get(0).span().start());
    }

    private static int extendedEnd(Node n) {
        int end = n.span().end();
        for (Comment c : n.trailing()) end = Math.max(end, c.span().end());
        return end;
    }
}
