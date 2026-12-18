package com.nishiyu.lunex.script.lang.check;

import com.nishiyu.lunex.script.lang.types.Type;

import java.util.List;

/**
 * 検査の途中で 1 つの名前（補完の位置に置いた仮の名前）に届いたときの様子（PL-4。エディタの補完に使う）。
 *
 * @param reached  検査がその名前に届いた（届かなければ、読めない文の中など。他の値は空）
 * @param visible  その位置で見える名前（内側が先。宣言前の変数は含めない。絞り込んだ型で持つ）
 * @param expected その位置に渡す先の型（引数・型を書いた変数の初期値・戻り値など。なければ null）
 * @param receiver {@code a.名前} の {@code a} の型（null を外した型。項目の補完に使う。項目でなければ null）
 */
public record Probe(boolean reached, List<Visible> visible, Type expected, Type receiver) {

    public static final Probe NONE = new Probe(false, List.of(), null, null);

    public Probe {
        visible = List.copyOf(visible);
    }

    /** 見える名前 1 つ。{@code global} は一番外側の範囲（ホストの名前・一番外側の関数と const）。 */
    public record Visible(String name, Symbol.Kind kind, Type type, boolean global) {
    }
}
