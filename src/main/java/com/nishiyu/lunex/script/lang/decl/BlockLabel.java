package com.nishiyu.lunex.script.lang.decl;

import com.nishiyu.lunex.script.lang.syntax.Lexer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * ブロックのラベル 1 つ（1 つの言語。PK-0。DESIGN_PLAN.md B §8.5）。{@code "{target} を速さ {speed} で攻撃する"} のように、
 * 文字と、引数を差し込む所（{@code {引数の名前}}）を並べる。{@code {{}・{@code }}} は波括弧そのもの（C# の補間文字列と同じ）。
 *
 * <p>台帳の API（{@link ScriptModuleSpec.Builder#block}・BT のノード）と、自作のメソッドの属性 {@code [Block]}（PK-2）が同じ書式を使う。
 * どの引数がどの形で見えるかは {@link BlockForm}。
 *
 * @param text  書いたままの文字
 * @param parts 文字と差し込みの並び（隣り合う文字は 1 つにまとめ、空の文字は入れない）
 */
public record BlockLabel(String text, List<Part> parts) {

    public BlockLabel {
        parts = List.copyOf(parts);
    }

    /** ラベルの部品。 */
    public sealed interface Part permits Words, Slot {
    }

    /** そのまま見せる文字（{@code {{} は {@code {} に直してある）。 */
    public record Words(String text) implements Part {
    }

    /** 引数の差し込み。{@code start}〜{@code end} は {@link BlockLabel#text} の中の位置（波括弧を含む）。 */
    public record Slot(String name, int start, int end) implements Part {
    }

    /** 誤りの種類。 */
    public enum Fault {
        /** 閉じていない・開いていない波括弧、名前でない差し込み（{@code {}}・{@code { a }}・{@code {a:F1}}）。 */
        SYNTAX,
        /** 改行などの制御文字。 */
        CONTROL,
        /** 見せる文字がない（差し込みだけ、または空）。 */
        BLANK,
        /** 引数にない名前。 */
        UNKNOWN,
        /** 同じ引数が 2 度ある。 */
        REPEATED,
        /** 必ず見せる引数がない。 */
        MISSING
    }

    /** 誤り 1 つ。{@code name} は引数の名前（{@code SYNTAX} なら誤りの文字、ほかは空）。位置はラベルの文字の中。 */
    public record Problem(Fault fault, String name, int start, int end) {
    }

    /** 書式を読む。{@code SYNTAX}・{@code CONTROL}・{@code BLANK} を {@code problems} に足し、1 つでもあれば null を返す。 */
    public static BlockLabel parse(String text, List<Problem> problems) {
        int before = problems.size();
        List<Part> parts = new ArrayList<>();
        StringBuilder words = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if ((c == '{' || c == '}') && i + 1 < text.length() && text.charAt(i + 1) == c) {
                words.append(c);
                i += 2;
            } else if (c == '{') {
                int close = text.indexOf('}', i);
                int end = close < 0 ? text.length() : close + 1;
                String name = close < 0 ? "" : text.substring(i + 1, close);
                if (Lexer.isIdentifier(name)) {
                    flush(words, parts);
                    parts.add(new Slot(name, i, end));
                } else {
                    problems.add(new Problem(Fault.SYNTAX, text.substring(i, end), i, end));
                }
                i = end;
            } else {
                if (c == '}') problems.add(new Problem(Fault.SYNTAX, "}", i, i + 1));
                else if (Character.isISOControl(c) || c == '\u2028' || c == '\u2029') problems.add(new Problem(Fault.CONTROL, "", i, i + 1));
                words.append(c);
                i++;
            }
        }
        flush(words, parts);
        if (problems.size() == before && parts.stream().noneMatch(p -> p instanceof Words w && !w.text().isBlank())) {
            problems.add(new Problem(Fault.BLANK, "", 0, text.length()));
        }
        return problems.size() == before ? new BlockLabel(text, parts) : null;
    }

    private static void flush(StringBuilder words, List<Part> parts) {
        if (words.isEmpty()) return;
        parts.add(new Words(words.toString()));
        words.setLength(0);
    }

    /** 差し込みと引数の過不足（{@code UNKNOWN}・{@code REPEATED} を書いた順に、続けて {@code MISSING} を引数の順に）。 */
    public List<Problem> check(List<BlockForm.Arg> args) {
        List<Problem> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Slot s : slots()) {
            if (args.stream().noneMatch(a -> a.name().equals(s.name()))) out.add(new Problem(Fault.UNKNOWN, s.name(), s.start(), s.end()));
            else if (!seen.add(s.name())) out.add(new Problem(Fault.REPEATED, s.name(), s.start(), s.end()));
        }
        for (BlockForm.Arg a : args) {
            if (a.kind().mustAppear() && !seen.contains(a.name())) out.add(new Problem(Fault.MISSING, a.name(), 0, text.length()));
        }
        return out;
    }

    /** 差し込み（書いた順）。 */
    public List<Slot> slots() {
        return parts.stream().filter(Slot.class::isInstance).map(Slot.class::cast).toList();
    }
}
