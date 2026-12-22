package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;

import java.util.List;
import java.util.Locale;

/**
 * 実行時の誤り。位置（{@link #span()}）は誤りが起きた命令のソースの範囲。
 * 受ける所のない誤りは 1 度だけホストへ通知する（{@link ScriptHost#reportError}）。await で待っている側があれば、通知せずにそちらへ伝える。
 *
 * <p>.NET の例外に当たる誤り（{@link RuntimeCode#exception()}）はスクリプトの catch で受けられ、この値がそのまま例外の値になる（PC-6g。
 * 投げ直しても同じ値）。スクリプトが作る例外は {@link RuntimeCode#EXCEPTION} で、型の名前と {@code Message} を {@link #args()} に持つ。
 */
public final class ScriptError extends RuntimeException {

    private final RuntimeCode code;
    private final List<String> args;
    private Span span;
    private String function;
    /** ホストへ通知した（待っていた側へ伝えるときに重ねて通知しない）。 */
    boolean reported;
    /** 投げた回数（{@code throw e;}）。使い回した例外を、投げるたびに 1 度ずつ知らせるため。 */
    int thrown;
    /** 例外の型の名前（null なら {@link RuntimeCode#exception()}）。同じ誤りでも起きた所で .NET の型が違うときに付ける。 */
    String type;
    /** {@code InnerException}（スクリプトが作った例外だけが持つ）。 */
    ScriptError inner;

    public ScriptError(RuntimeCode code, Object... args) {
        super(null, null, false, false);
        this.code = code;
        String[] strings = new String[args.length];
        for (int i = 0; i < args.length; i++) strings[i] = String.valueOf(args[i]);
        this.args = List.of(strings);
    }

    /** スクリプトの {@code new 型(…)}（PC-6g）。 */
    static ScriptError created(String type, String message, ScriptError inner) {
        ScriptError e = new ScriptError(RuntimeCode.EXCEPTION, type, message);
        e.inner = inner;
        return e;
    }

    /** null を渡せない引数（.NET の ArgumentNullException）。 */
    static ScriptError argumentNull(Object what) {
        return new ScriptError(RuntimeCode.NULL_REFERENCE, what).as("ArgumentNullException");
    }

    /** dynamic の値の null の項目・添字を使った（C# の RuntimeBinderException）。 */
    static ScriptError nullDynamic(Object what) {
        return new ScriptError(RuntimeCode.NULL_REFERENCE, what).as(RuntimeCode.BINDER);
    }

    /** catch で受けるときの型を決める。 */
    ScriptError as(String type) {
        this.type = type;
        return this;
    }

    /** 例外の型の名前。catch・finally で受けられない誤りなら null（PC-6g）。 */
    public String exceptionType() {
        return type != null ? type : code == RuntimeCode.EXCEPTION ? args.get(0) : code.exception();
    }

    /** スクリプトから見た {@code Message}（スクリプトが作った例外はその文、実行時の誤りは Lunex の英語の文言）。 */
    public String exceptionMessage() {
        return code == RuntimeCode.EXCEPTION ? args.get(1) : message(Locale.ENGLISH);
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

    /** 位置を決め直す（{@code throw e;} は投げた所を誤りの位置にする。C# のスタックトレースと同じ）。復元でも使う。 */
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

    /** 試験・ログ用: {@code 行:列 code: 英語の文言}（補助クラスの中なら前にファイルの名前が付く）。 */
    public String describe(Source source) {
        String pos = span == null || source == null || span.start() > source.text().length() ? "?" : source.locate(span.start());
        return pos + " " + getMessage();
    }
}
