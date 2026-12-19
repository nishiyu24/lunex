package com.nishiyu.lunex.script.lang.run;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code Dictionary<K, V>} の {@code Keys}・{@code Values}（{@code IEnumerable<T>}）。C# と同じく元の辞書を見るだけの値で、
 * 読むたびに今の中身を返す（写しではない）。
 */
public final class ScriptView {
    final ScriptMap source;
    final boolean keys;

    ScriptView(ScriptMap source, boolean keys) {
        this.source = source;
        this.keys = keys;
    }

    /** 今の中身の写し。 */
    List<Object> items() {
        return new ArrayList<>(keys ? source.entries.keySet() : source.entries.values());
    }

    @Override
    public String toString() {
        return Values.toJsonText(this);
    }
}
