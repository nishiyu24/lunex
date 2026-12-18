package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;

import java.util.List;
import java.util.Locale;

/**
 * 実行時の誤り。位置（{@link #span()}）は誤りが起きた命令のソースの範囲。
 * 誤りは起きた処理で 1 度だけホストへ通知し（{@link ScriptHost#reportError}）、await で待っていた側へは通知せずに伝える。
 */
public final class ScriptError extends RuntimeException {

    private final RuntimeCode code;
    private final List<String> args;
    private Span span;
    private String function;
    /** ホストへ通知した（待っていた側へ伝えるときに重ねて通知しない）。 */
    boolean reported;

    public ScriptError(RuntimeCode code, Object... args) {
        super(null, null, false, false);
        this.code = code;
        String[] strings = new String[args.length];
        for (int i = 0; i < args.length; i++) strings[i] = String.valueOf(args[i]);
        this.args = List.of(strings);
    }

    public RuntimeCode code() {
        return code;
    }

    public List<String> args() {
        return args;
    }

    /** 誤りが起きたソースの範囲（ホストの処理の誤りなど、位置がなければ null）。 */
    public Span span() {
        return span;
    }

    /** 誤りが起きた関数の名前（診断用）。 */
    public String function() {
        return function;
    }

    ScriptError at(Span span, String function) {
        if (this.span == null) {
            this.span = span;
            this.function = function;
        }
        return this;
    }

    /** 復元: 保存した位置を戻す。 */
    void restoreLocation(Span span, String function) {
        this.span = span;
        this.function = function;
    }

    public String message(Locale locale) {
        return code.format(locale, args);
    }

    @Override
    public String getMessage() {
        return code.id() + ": " + message(Locale.ENGLISH);
    }

    /** 試験・ログ用: {@code 行:列 code: 英語の文言}。 */
    public String describe(Source source) {
        String pos = span == null || source == null || span.start() > source.text().length() ? "?" : source.position(span.start()).toString();
        return pos + " " + getMessage();
    }
}
