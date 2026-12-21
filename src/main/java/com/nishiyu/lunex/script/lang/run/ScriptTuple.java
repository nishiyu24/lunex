package com.nishiyu.lunex.script.lang.run;

import java.util.Arrays;

/**
 * タプル {@code (1, "a")} と {@code KeyValuePair<K, V>} の値（PC-6e）。作った後は変わらない（C# は値の型で、写しを書き換えられる。
 * Lunex Script は要素への代入を検査で誤りにするので、同じ値を共有しても違いは見えない）。
 *
 * <p>{@link #equals} は辞書の鍵・{@code Distinct} の比べ方（.NET の {@code EqualityComparer<T>.Default}。{@link ScriptSeqs#itemEquals}）で、
 * {@code ==} の比べ方は {@link Values#equal}（NaN の扱いが違う）。
 */
public final class ScriptTuple {
    final Object[] items;
    /** {@code KeyValuePair<K, V>} か（文字の形だけが違う）。 */
    final boolean pair;

    ScriptTuple(Object[] items, boolean pair) {
        this.items = items;
        this.pair = pair;
    }

    static ScriptTuple pair(Object key, Object value) {
        return new ScriptTuple(new Object[]{key, value}, true);
    }

    public int size() {
        return items.length;
    }

    public Object get(int i) {
        return items[i];
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ScriptTuple t && ScriptSeqs.itemEquals(this, t);
    }

    @Override
    public int hashCode() {
        int h = items.length;
        for (Object v : items) h = h * 31 + Linq.hash(v);
        return h;
    }

    /** {@link #hashCode} の、record の項目の中で使う形（record は名前だけを使い、深い鎖を辿らない）。 */
    int shallowHash() {
        int h = items.length;
        for (Object v : items) h = h * 31 + Records.fieldHash(v);
        return h;
    }

    /** 辞書の鍵にできる値だけでできているか（保存したデータの検査）。 */
    static boolean isKey(Object v) {
        if (v instanceof ScriptTuple t && !t.pair) return Arrays.stream(t.items).allMatch(x -> x == null || isKey(x));
        return v instanceof Integer || v instanceof Double || v instanceof Boolean || v instanceof String || v instanceof Character || v instanceof EnumValue;
    }

    @Override
    public String toString() {
        return Records.text(this);
    }
}
