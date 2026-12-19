package com.nishiyu.lunex.script.lang.decl;

/**
 * 日本語・英語の説明（宣言台帳の共通の型）。
 * ゲームに依存しない。BT のノード・センサー・技・Lunex Script の台帳が同じ型を使う。
 */
public record Doc(String ja, String en) {

    public static final Doc EMPTY = new Doc("", "");

    public Doc {
        ja = ja == null ? "" : ja;
        en = en == null ? "" : en;
    }

    public static Doc of(String ja, String en) {
        return new Doc(ja, en);
    }

    public boolean isEmpty() {
        return ja.isEmpty() && en.isEmpty();
    }

    /** 両方の言語がそろっているか。 */
    public boolean isComplete() {
        return !ja.isBlank() && !en.isBlank();
    }
}
