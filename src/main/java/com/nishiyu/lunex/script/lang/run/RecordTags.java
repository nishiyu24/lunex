package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.Map;

/**
 * ホストから来た値に、宣言の型で record の名前を付ける（PC-3）。ホストは record を {@code Map} で返すので、そのままでは
 * Dictionary と区別できない。関数の戻り値・Task の結果・イベントの引数を、宣言の型にしたがって辿り、record の位置の
 * {@link ScriptMap} に名前を付ける。名前が付くと {@code ==} が項目の値で比べ、文字が {@code Pos { X = 1, … }} になる（C# と同じ）。
 */
final class RecordTags {

    private RecordTags() {
    }

    /** 型の中に record があるか（なければ辿らない）。 */
    static boolean needs(Type t) {
        return switch (t) {
            case null -> false;
            case Type.Obj o -> true;
            case Type.Array a -> needs(a.element());
            case Type.ListOf l -> needs(l.element());
            case Type.Seq q -> needs(q.element());
            case Type.MapOf m -> needs(m.value());
            case Type.Task task -> needs(task.result());
            case Type.Union u -> u.members().stream().anyMatch(RecordTags::needs);
            default -> false;
        };
    }

    /** {@code v} に型 {@code t} の record の名前を付ける（付いているものはそのまま）。{@code v} を返す。 */
    static Object tag(Object v, Type t) {
        if (v == null || !needs(t)) return v;
        switch (t) {
            case Type.Obj o -> {
                if (v instanceof ScriptMap m) {
                    if (m.record == null && o.name() != null) {
                        m.record = o.name();
                        ordered(m, o);
                    }
                    for (Map.Entry<String, Type.Field> f : o.fields().entrySet()) {
                        Object field = m.entries.get(f.getKey());
                        if (field != null) tag(field, f.getValue().type());
                    }
                }
            }
            case Type.Array a -> tagItems(v, a.element());
            case Type.ListOf l -> tagItems(v, l.element());
            case Type.Seq q -> tagItems(v, q.element());
            case Type.MapOf mt -> {
                if (v instanceof ScriptMap m) for (Object x : m.entries.values()) tag(x, mt.value());
            }
            case Type.Union u -> {
                // null になりうる型（Pos?）は中の型で付ける。record の候補が 1 つのときだけ付ける
                Type only = null;
                for (Type member : u.members()) {
                    if (member == Types.NULL || !needs(member)) continue;
                    if (only != null) return v;
                    only = member;
                }
                if (only != null) tag(v, only);
            }
            default -> {
            }
        }
        return v;
    }

    /** 項目を宣言の順に並べ直す（ホストの Map の順は決まっていない。C# の record の ToString は宣言の順）。 */
    private static void ordered(ScriptMap m, Type.Obj o) {
        java.util.LinkedHashMap<Object, Object> copy = new java.util.LinkedHashMap<>();
        for (String f : o.fields().keySet()) if (m.entries.containsKey(f)) copy.put(f, m.entries.get(f));
        for (Map.Entry<Object, Object> e : m.entries.entrySet()) copy.putIfAbsent(e.getKey(), e.getValue());
        m.entries.clear();
        m.entries.putAll(copy);
    }

    private static void tagItems(Object v, Type element) {
        if (v instanceof ScriptArray a) for (Object x : a.items) tag(x, element);
    }
}
