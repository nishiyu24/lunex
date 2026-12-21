package com.nishiyu.lunex.script.lang.run;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code Dictionary<K, V>} の {@code Keys}・{@code Values} と、辞書そのものを並びとして読む形（{@code KeyValuePair<K, V>} の並び。PC-6e）。
 * C# と同じく元の辞書を見るだけの値で、読むたびに今の中身を返す（写しではない）。
 */
public final class ScriptView {

    /** 読むもの。 */
    enum Kind { KEYS, VALUES, PAIRS }

    final ScriptMap source;
    final Kind kind;

    ScriptView(ScriptMap source, Kind kind) {
        this.source = source;
        this.kind = kind;
    }

    /** 辞書そのものを並びとして読む形。 */
    static ScriptView pairs(ScriptMap source) {
        return new ScriptView(source, Kind.PAIRS);
    }

    /** 鍵 {@code key} の所の要素（鍵は辞書にあること）。 */
    Object at(Object key) {
        return switch (kind) {
            case KEYS -> key;
            case VALUES -> source.entries.get(key);
            case PAIRS -> ScriptTuple.pair(key, source.entries.get(key));
        };
    }

    /** 今の中身の写し。 */
    List<Object> items() {
        return switch (kind) {
            case KEYS -> new ArrayList<>(source.entries.keySet());
            case VALUES -> new ArrayList<>(source.entries.values());
            case PAIRS -> {
                List<Object> out = new ArrayList<>(source.entries.size());
                source.entries.forEach((k, v) -> out.add(ScriptTuple.pair(k, v)));
                yield out;
            }
        };
    }

    @Override
    public String toString() {
        return Values.toJsonText(this);
    }
}
