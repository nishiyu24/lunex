package com.nishiyu.lunex.script.lang;

import java.util.List;
import java.util.Locale;

/**
 * 字句・構文・型の診断 1 件。文言は {@link DiagCode} が日英で持ち、{@code args} を {@code {0}}・{@code {1}}… に埋める。
 * 同じ診断をエディタの文字表示とブロック表示の両方で指せるよう、位置は {@link Span}（UTF-16 の添字）で持つ。
 */
public record Diagnostic(DiagCode code, Span span, List<String> args) {

    public enum Severity { ERROR, WARNING }

    public Diagnostic {
        args = List.copyOf(args);
    }

    public static Diagnostic of(DiagCode code, Span span, Object... args) {
        String[] strings = new String[args.length];
        for (int i = 0; i < args.length; i++) strings[i] = String.valueOf(args[i]);
        return new Diagnostic(code, span, List.of(strings));
    }

    public Severity severity() {
        return code.severity();
    }

    public boolean isError() {
        return code.severity() == Severity.ERROR;
    }

    /** 日本語（{@code ja}）か英語（それ以外）の文言。 */
    public String message(Locale locale) {
        return code.format(locale, args);
    }

    /** 試験・ログ用: {@code 行:列 code: 英語の文言}（補助クラスの中なら前にファイルの名前が付く）。 */
    public String describe(Source source) {
        return source.locate(span.start()) + " " + code.id() + ": " + message(Locale.ENGLISH);
    }

    @Override
    public String toString() {
        return code.id() + "@" + span.start() + ".." + span.end() + args;
    }
}
