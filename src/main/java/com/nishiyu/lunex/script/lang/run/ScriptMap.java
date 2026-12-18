package com.nishiyu.lunex.script.lang.run;

import java.util.LinkedHashMap;
import java.util.Map;

/** オブジェクト {@code { a: 1 }}・{@code Map<K, V>}・json のオブジェクト。項目は入れた順に並ぶ。 */
public final class ScriptMap {
    final LinkedHashMap<Object, Object> entries;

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
