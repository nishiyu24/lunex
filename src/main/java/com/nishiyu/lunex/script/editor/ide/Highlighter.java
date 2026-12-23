package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.syntax.Comment;
import com.nishiyu.lunex.script.lang.syntax.Lexer;
import com.nishiyu.lunex.script.lang.syntax.Token;

import java.util.ArrayList;
import java.util.List;

/**
 * 行ごとの色分け（PI-1）。色は本物の字句解析（{@link Lexer}）の結果で決めるので、複数行の文字列とコメントも正しく色が付く。
 */
final class Highlighter {

    /** 誤り・警告の範囲（編集器の文字での位置）。 */
    record Mark(int from, int to, boolean error) {
    }

    /** 同じ見た目の文字の並び。{@code style} は CSS のクラス（なければ空）。 */
    record Run(String text, String style) {
    }

    private Highlighter() {
    }

    /** {@code text} の行ごとの表示（{@code script} が false なら色を付けない）。 */
    static List<List<Run>> lines(String text, boolean script, List<Mark> marks) {
        String[] style = new String[text.length()];
        if (script) paint(text, style);
        for (Mark m : marks) {
            for (int i = Math.max(0, m.from()); i < Math.min(text.length(), m.to()); i++) {
                String s = style[i] == null ? "" : style[i];
                if (s.contains("err")) continue;
                style[i] = m.error() ? (s.replace(" warn", "") + " err") : s.contains("warn") ? s : s + " warn";
            }
        }
        List<List<Run>> out = new ArrayList<>();
        int line = 0;
        while (true) {
            int end = text.indexOf('\n', line);
            if (end < 0) end = text.length();
            List<Run> runs = new ArrayList<>();
            for (int i = line; i < end; ) {
                String s = style[i] == null ? "" : style[i];
                int j = i + 1;
                while (j < end && s.equals(style[j] == null ? "" : style[j])) j++;
                runs.add(new Run(text.substring(i, j), s.trim()));
                i = j;
            }
            out.add(runs);
            if (end == text.length()) return out;
            line = end + 1;
        }
    }

    private static void paint(String text, String[] style) {
        Lexer.Result r;
        try {
            r = Lexer.lex(Source.of(text), new ArrayList<>());
        } catch (RuntimeException e) {
            return; // 色が付かないだけにする
        }
        List<Token> tokens = r.tokens();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            String s = switch (t.kind()) {
                case KEYWORD -> "k";
                case NUMBER -> "n";
                case STRING, CHAR, INTERP_FULL, INTERP_HEAD, INTERP_MIDDLE, INTERP_TAIL, INTERP_FORMAT -> "s";
                case IDENT -> i + 1 < tokens.size() && tokens.get(i + 1).is("(") ? "f" : Character.isUpperCase(t.text().charAt(0)) ? "t" : null;
                default -> null;
            };
            if (s != null) fill(style, t.span(), s);
        }
        for (Comment c : r.comments()) fill(style, c.span(), "c");
    }

    private static void fill(String[] style, Span span, String s) {
        for (int i = span.start(); i < Math.min(style.length, span.end()); i++) style[i] = s;
    }
}
