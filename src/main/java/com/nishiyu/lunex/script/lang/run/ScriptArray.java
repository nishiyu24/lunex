package com.nishiyu.lunex.script.lang.run;

import java.util.ArrayList;
import java.util.List;

/** 配列 {@code T[]}（json の配列も同じ）。 */
public final class ScriptArray {
    final ArrayList<Object> items;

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

    /** 中身の写し（ホストに渡す）。 */
    public List<Object> toList() {
        return java.util.Collections.unmodifiableList(new ArrayList<>(items));
    }

    @Override
    public String toString() {
        return Values.toJsonText(this);
    }
}
