package com.nishiyu.lunex.script.lang.run;

import java.util.List;
import java.util.Locale;

/** 実行時の誤りの種類と日英の文言（{@code {0}}・{@code {1}}… を {@link ScriptError#args()} で埋める）。 */
public enum RuntimeCode {
    NULL_REFERENCE("{0} は null です", "{0} is null"),
    DIVIDE_BY_ZERO("0 で割りました", "Division by zero"),
    OVERFLOW("int の範囲を超えました（{0}）", "Arithmetic overflow ({0})"),
    INDEX_OUT_OF_RANGE("添字 {0} は範囲外です（長さ {1}）", "Index {0} is out of range (length {1})"),
    JSON_TYPE("{0} は {1} のはずですが {2} でした", "{0} was expected to be {1} but was {2}"),
    JSON_NOT_CONTAINER("{0} は {1} なので、項目や添字をたどれません", "{0} is {1}, so it has no members or elements"),
    JSON_SYNTAX("JSON を読めません（{0} 文字目: {1}）", "Invalid JSON at character {0}: {1}"),
    JSON_UNSUPPORTED("{0} は JSON にできません", "{0} cannot be converted to JSON"),
    RECURSION_LIMIT("呼び出しが深すぎます（上限 {0} 段）", "Call depth limit exceeded ({0} frames)"),
    SYNC_BUDGET("同期の処理が命令数の上限 {0} を超えました", "Synchronous call exceeded the instruction limit {0}"),
    AWAIT_IN_SYNC("同期の呼び出しの中では、完了していない処理を待てません", "Cannot await an unfinished task inside a synchronous call"),
    WAIT_NOT_POSITIVE("wait の tick 数は 1 以上にしてください（{0}）", "wait needs a positive number of ticks ({0})"),
    STRING_TOO_LONG("文字列が長すぎます（上限 {0} 文字）", "String is too long (limit {0} characters)"),
    COLLECTION_TOO_LARGE("配列・List・Dictionary などが大きすぎます（上限 {0} 個）", "The array or collection is too large (limit {0} elements)"),
    TOO_MANY_TASKS("同時に動く処理が多すぎます（上限 {0}）", "Too many running tasks (limit {0})"),
    EVENT_QUEUE_FULL("イベント {0} などを受け取れませんでした（待ち行列の上限 {1}、{2} 件）", "Event {0} and others were rejected (queue limit {1}, {2} in total)"),
    UNINITIALIZED("値を入れる前の変数を使いました", "A variable was used before it was assigned"),
    TASK_INTERRUPTED("待っていた処理 {0} は再開できないため中断しました", "The awaited operation {0} could not be resumed and was interrupted"),
    HOST_ERROR("{0} が失敗しました: {1}", "{0} failed: {1}"),
    MISSING_NATIVE("{0} はこのホストで使えません", "{0} is not available on this host"),
    NOT_READY("{0} の値はまだありません（ホストが用意してからやり直します）", "{0} has no value yet (retried once the host provides it)"),
    // ---- PC-2: C# の標準ライブラリの例外に当たるもの ----
    ARGUMENT_OUT_OF_RANGE("{0} の引数が範囲外です（{1}）", "Argument out of range in {0} ({1})"),
    KEY_NOT_FOUND("鍵 {0} は Dictionary にありません", "The key {0} was not present in the dictionary"),
    DUPLICATE_KEY("鍵 {0} は Dictionary にもうあります", "An item with the key {0} has already been added"),
    COLLECTION_MODIFIED("foreach・ForEach・LINQ の途中で List・Dictionary などが変わりました", "The collection was modified during foreach, ForEach or a LINQ method"),
    /** 空の Queue・Stack から取り出した（PC-6h）。 */
    EMPTY_COLLECTION("{0} は空です", "The {0} is empty"),
    // ---- PC-6c: LINQ（.NET の InvalidOperationException の文言） ----
    NO_ELEMENTS("並びに要素がありません", "Sequence contains no elements"),
    NO_MATCH("条件に合う要素がありません", "Sequence contains no matching element"),
    MORE_THAN_ONE("並びに要素が 2 つ以上あります", "Sequence contains more than one element"),
    MORE_THAN_ONE_MATCH("条件に合う要素が 2 つ以上あります", "Sequence contains more than one matching element"),
    SWITCH_NO_MATCH("switch 式のどの腕にも合いませんでした（{0}）", "No arm of the switch expression matched ({0})"),
    FORMAT_NOT_SUPPORTED("書式 \"{0}\" は使えません（使えるのは F・N・P・E・D・X（桁数 0〜99）と G）",
            "Format \"{0}\" is not supported (use F, N, P, E, D or X, optionally with 0 to 99 digits, or G)"),
    // ---- PC-6f: 書式と数の読み取り（.NET の FormatException） ----
    INVALID_FORMAT("書式 \"{0}\" は {1} の値に使えません", "The format \"{0}\" is not valid for {1}"),
    COMPOSITE_FORMAT("string.Format の書式を読めません（{0} 文字目）", "The format string of string.Format is not valid (at offset {0})"),
    FORMAT_INDEX("string.Format の書式の番号 {0} に当たる値がありません（渡した値は {1} 個）",
            "string.Format has no value for the index {0} ({1} given)"),
    INVALID_NUMBER("\"{0}\" は {1} として読めません", "\"{0}\" cannot be read as {1}"),
    // ---- PC-6d: dynamic に入れた record（C# の RuntimeBinderException） ----
    RECORD_NO_PROPERTY("record {0} に {1} という項目はありません", "The record {0} has no property {1}"),
    RECORD_INIT_ONLY("record {0} の項目 {1} は変更できません", "The property {1} of the record {0} cannot be changed"),
    // ---- PC-6g: 例外 ----
    INVALID_ARGUMENT("{0} の引数が正しくありません（{1}）", "Invalid argument in {0} ({1})"),
    /** スクリプトが投げた例外（{0} は型の名前、{1} は {@code Message}）。 */
    EXCEPTION("{0}: {1}", "{0}: {1}"),
    STOPPED("プログラムを停止しました", "The program was stopped");

    private final String ja;
    private final String en;

    RuntimeCode(String ja, String en) {
        this.ja = ja;
        this.en = en;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** dynamic の使い方の誤りの型（C# の RuntimeBinderException。名前では書けず、{@code Exception} としてだけ受けられる。PC-6g）。 */
    static final String BINDER = "RuntimeBinderException";

    /**
     * catch で受けるときの例外の型の名前（PC-6g。{@code types/Exceptions}）。.NET の例外に当たらない誤り（上限の超過・ホストの内部の失敗・停止など）は
     * null で、catch でも finally でも受けられない。{@link #EXCEPTION} の型は {@link ScriptError#args()} にある。
     */
    public String exception() {
        return switch (this) {
            case NULL_REFERENCE -> "NullReferenceException";
            case DIVIDE_BY_ZERO -> "DivideByZeroException";
            case OVERFLOW -> "OverflowException";
            case INDEX_OUT_OF_RANGE -> "IndexOutOfRangeException";
            case JSON_TYPE, JSON_NOT_CONTAINER, RECORD_NO_PROPERTY, RECORD_INIT_ONLY -> BINDER;
            case JSON_SYNTAX, INVALID_FORMAT, COMPOSITE_FORMAT, FORMAT_INDEX, INVALID_NUMBER -> "FormatException";
            case JSON_UNSUPPORTED, FORMAT_NOT_SUPPORTED -> "NotSupportedException";
            case WAIT_NOT_POSITIVE, ARGUMENT_OUT_OF_RANGE -> "ArgumentOutOfRangeException";
            case KEY_NOT_FOUND -> "KeyNotFoundException";
            case DUPLICATE_KEY, INVALID_ARGUMENT -> "ArgumentException";
            case COLLECTION_MODIFIED, EMPTY_COLLECTION, NO_ELEMENTS, NO_MATCH, MORE_THAN_ONE, MORE_THAN_ONE_MATCH, SWITCH_NO_MATCH -> "InvalidOperationException";
            case TASK_INTERRUPTED -> "TaskCanceledException";
            case EXCEPTION -> "Exception";
            case RECURSION_LIMIT, SYNC_BUDGET, AWAIT_IN_SYNC, STRING_TOO_LONG, COLLECTION_TOO_LARGE, TOO_MANY_TASKS, EVENT_QUEUE_FULL,
                 UNINITIALIZED, HOST_ERROR, MISSING_NATIVE, NOT_READY, STOPPED -> null;
        };
    }

    public String template(Locale locale) {
        return "ja".equals(locale.getLanguage()) ? ja : en;
    }

    /** 引数の数（文言中の {@code {n}} の最大値 + 1）。日英で一致することを試験で確かめる。 */
    public int arity(Locale locale) {
        String t = template(locale);
        int max = -1;
        for (int i = 0; i < 10; i++) if (t.contains("{" + i + "}")) max = i;
        return max + 1;
    }

    public String format(Locale locale, List<String> args) {
        String t = template(locale);
        StringBuilder sb = new StringBuilder(t.length() + 16);
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '{' && i + 2 < t.length() && Character.isDigit(t.charAt(i + 1)) && t.charAt(i + 2) == '}') {
                int n = t.charAt(i + 1) - '0';
                sb.append(n < args.size() ? args.get(n) : "?");
                i += 2;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
