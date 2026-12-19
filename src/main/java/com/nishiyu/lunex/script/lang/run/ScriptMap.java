package com.nishiyu.lunex.script.lang.run;

import java.util.LinkedHashMap;
import java.util.Map;

/** オブジェクト {@code { a: 1 }}・{@code Dictionary<K, V>}・dynamic のオブジェクト。項目は入れた順に並ぶ。 */
public final class ScriptMap {
    final LinkedHashMap<Object, Object> entries;
    /**
     * 変更の版（C# の {@code Dictionary} の {@code _version}）。添字への代入（追加・書き換え）と {@code Add} で進む。
     * .NET Core 3.0 以降の文書と同じく、{@code Remove} と {@code Clear} では進まない（{@code foreach} の途中でも消せる）。
     */
    int version;

    public ScriptMap() {
        this.entries = new LinkedHashMap<>();
    }

    public int size() {
        return entries.size();
    }

    public Object get(Object key) {
        return entries.get(key);
    }

    public boolean has(Object key) {
        return entries.containsKey(key);
    }

    /** 中身の写し（ホストに渡す）。 */
    public Map<Object, Object> toMap() {
        return new LinkedHashMap<>(entries);
    }

    @Override
    public String toString() {
        return Values.toJsonText(this);
    }
}
