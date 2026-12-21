package com.nishiyu.lunex.script.lang.run;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * .NET の {@code Dictionary<TKey, TValue>} と同じ順に並ぶ表（PC-3）。項目は置き場所（slot）の順に並び、
 * {@code Remove} で空いた置き場所は、次に足す項目が後から空いたものから順に使う（.NET Core 3.0 以降の空きの連結と同じ。後入れ先出し）。
 * 空きがなければ末尾に足す。{@code Clear} で置き場所も空きも無くなる。
 *
 * <p>例: a・b・c を足して b を消し、d を足すと a・d・c の順になる（入れた順の a・c・d ではない）。
 */
public final class SlotMap extends AbstractMap<Object, Object> {

    private static final Object FREE = new Object();

    private final List<Object> keys = new ArrayList<>();
    private final List<Object> values = new ArrayList<>();
    private final Map<Object, Integer> index = new HashMap<>();
    /** 空いた置き場所（末尾が次に使うもの）。 */
    private final List<Integer> free = new ArrayList<>();

    public SlotMap() {
    }

    @Override
    public int size() {
        return index.size();
    }

    @Override
    public boolean containsKey(Object key) {
        return index.containsKey(key);
    }

    @Override
    public Object get(Object key) {
        Integer i = index.get(key);
        return i == null ? null : values.get(i);
    }

    @Override
    public Object put(Object key, Object value) {
        Integer i = index.get(key);
        if (i != null) return values.set(i, value);
        int slot;
        if (!free.isEmpty()) {
            slot = free.remove(free.size() - 1);
            keys.set(slot, key);
            values.set(slot, value);
        } else {
            slot = keys.size();
            keys.add(key);
            values.add(value);
        }
        index.put(key, slot);
        return null;
    }

    @Override
    public Object remove(Object key) {
        Integer i = index.remove(key);
        if (i == null) return null;
        Object old = values.get(i);
        keys.set(i, FREE);
        values.set(i, null);
        free.add(i);
        return old;
    }

    @Override
    public void clear() {
        keys.clear();
        values.clear();
        index.clear();
        free.clear();
    }

    @Override
    public Set<Entry<Object, Object>> entrySet() {
        return new AbstractSet<>() {
            @Override
            public Iterator<Entry<Object, Object>> iterator() {
                return new Iterator<>() {
                    private int next = advance(0);
                    private Object last = FREE;

                    private int advance(int from) {
                        int i = from;
                        while (i < keys.size() && keys.get(i) == FREE) i++;
                        return i;
                    }

                    @Override
                    public boolean hasNext() {
                        return next < keys.size();
                    }

                    @Override
                    public Entry<Object, Object> next() {
                        if (!hasNext()) throw new NoSuchElementException();
                        int i = next;
                        next = advance(i + 1);
                        last = keys.get(i);
                        return new SimpleEntry<>(keys.get(i), values.get(i)) {
                            @Override
                            public Object setValue(Object v) {
                                super.setValue(v);
                                return values.set(i, v);
                            }
                        };
                    }

                    @Override
                    public void remove() {
                        if (last == FREE) throw new IllegalStateException();
                        SlotMap.this.remove(last);
                        last = FREE;
                    }
                };
            }

            @Override
            public int size() {
                return index.size();
            }
        };
    }

    // ---- 保存（Snapshot） ----

    /** 置き場所の数（空きを含む）。 */
    int slotCount() {
        return keys.size();
    }

    /** {@code key} の置き場所（なければ -1）。 */
    int slotOf(Object key) {
        Integer i = index.get(key);
        return i == null ? -1 : i;
    }

    /** 次に使う空きがあるか。 */
    boolean hasFree() {
        return !free.isEmpty();
    }

    /** 置き場所 {@code i} が空いているか。 */
    boolean isFree(int i) {
        return keys.get(i) == FREE;
    }

    Object slotKey(int i) {
        return keys.get(i);
    }

    Object slotValue(int i) {
        return values.get(i);
    }

    /** 空きの置き場所（先頭から、末尾が次に使うもの）。 */
    List<Integer> freeSlots() {
        return List.copyOf(free);
    }

    /** 保存したものから作り直す: 置き場所を順に足す（空きは null の鍵）。最後に空きの順を決める。 */
    void restoreSlot(Object key, Object value) {
        if (key == null) {
            keys.add(FREE);
            values.add(null);
        } else {
            index.put(key, keys.size());
            keys.add(key);
            values.add(value);
        }
    }

    /** 値をその場で置き換える（置き場所の順は変えない）。 */
    void replaceValues(java.util.function.UnaryOperator<Object> f) {
        for (int i = 0; i < keys.size(); i++) if (keys.get(i) != FREE) values.set(i, f.apply(values.get(i)));
    }

    void restoreFree(List<Integer> order) {
        free.clear();
        free.addAll(order);
    }
}
