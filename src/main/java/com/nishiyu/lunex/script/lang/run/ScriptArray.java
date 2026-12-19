package com.nishiyu.lunex.script.lang.run;

import java.util.ArrayList;
import java.util.List;

/** 配列 {@code T[]}・{@code List<T>}（dynamic の配列も同じ）。 */
public final class ScriptArray {
    final ArrayList<Object> items;
    /**
     * 変更の版（C# の {@code List<T>} の {@code _version}）。要素の追加・削除・書き換えで進む。
     * {@code foreach} と {@code ForEach} は始めたときの版と比べ、変わっていれば誤りにする（C# の InvalidOperationException）。
     */
    int version;

    public ScriptArray() {
        this.items = new ArrayList<>();
    }

    ScriptArray(List<Object> items) {
        this.items = new ArrayList<>(items);
    }

    public int size() {
        return items.size();
    }

    public Object get(int i) {
        return items.get(i);
    }

    /** 等しい要素の最初の位置（なければ -1。比較は {@link ScriptSeqs#itemEquals}）。 */
    int indexOf(Object value) {
        for (int i = 0; i < items.size(); i++) if (ScriptSeqs.itemEquals(items.get(i), value)) return i;
        return -1;
    }

    /** 中身の写し（ホストに渡す）。 */
    public List<Object> toList() {
        return java.util.Collections.unmodifiableList(new ArrayList<>(items));
    }

    @Override
    public String toString() {
        return Values.toJsonText(this);
    }
}
