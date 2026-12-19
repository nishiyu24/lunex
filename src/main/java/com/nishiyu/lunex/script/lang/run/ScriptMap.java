package com.nishiyu.lunex.script.lang.run;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code Dictionary<K, V>}・dynamic のオブジェクト・record（{@code Pos} など）の値。項目は入れた順に並ぶ。
 * {@link #record} が null でなければ record で、{@code ==} は項目の値で比べ、文字にすると {@code Pos { X = 1, Y = 2, Z = 3 }}（C# と同じ）。
 */
public final class ScriptMap {
    /** 項目（.NET の Dictionary と同じ順。{@link SlotMap}）。 */
    final SlotMap entries;
    /** record の名前（{@code Pos}）。Dictionary・dynamic なら null。作ってから一度だけ決まる（ホストの値は宣言の型で付ける）。 */
    String record;
    /**
     * 変更の版（C# の {@code Dictionary} の {@code _version}）。添字への代入（追加・書き換え）と {@code Add} で進む。
     * .NET Core 3.0 以降の文書と同じく、{@code Remove} と {@code Clear} では進まない（{@code foreach} の途中でも消せる）。
     */
    int version;

    public ScriptMap() {
        this.entries = new SlotMap();
    }

    /** record の名前。Dictionary・dynamic なら null。 */
    public String record() {
        return record;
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
