package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.types.Type;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code HashSet<T>}・{@code Queue<T>}・{@code Stack<T>} の値（PC-6h）。並ぶ順と、変更で版（{@link #version}）の進む所は .NET 10 と同じ
 * （HashSet は追加だけ、Queue・Stack は出し入れと Clear）。
 *
 * <p>HashSet は {@link SlotMap}（.NET の Dictionary と同じ置き場所の規則。HashSet も同じ）に要素だけを入れる。{@link #capacity} は .NET の
 * 置き場所の大きさで、{@code new HashSet<T>(別の HashSet)} が空きの順ごと写すか詰め直すかを決めるためだけに持つ。
 */
public final class ScriptColl {

    /** .NET の HashHelpers の素数の表。 */
    private static final int[] PRIMES = {3, 7, 11, 17, 23, 29, 37, 47, 59, 71, 89, 107, 131, 163, 197, 239, 293, 353, 431, 521, 631, 761, 919,
            1103, 1327, 1597, 1931, 2333, 2801, 3371, 4049, 4861, 5839, 7013, 8419, 10103, 12143, 14591, 17519, 21023, 25229, 30293, 36353,
            43627, 52361, 62851, 75431, 90523, 108631, 130363, 156437, 187751, 225307, 270371, 324449, 389357, 467237, 560689, 672827, 807403,
            968897, 1162687, 1395263, 1674319, 2009191, 2411033, 2893249, 3471899, 4166287, 4999559, 5999471, 7199369};

    final Type.Coll.Kind kind;
    /** HashSet の要素（鍵は比べる値 {@link #toKey}、値は入れた要素そのもの）。ほかは null。 */
    final SlotMap set;
    /** Queue・Stack の要素（入れた順）。HashSet は null。Queue は {@link #head} から後ろだけが今の中身。 */
    final ArrayList<Object> items;
    int head;
    int capacity;
    int version;

    ScriptColl(Type.Coll.Kind kind) {
        this.kind = kind;
        this.set = kind == Type.Coll.Kind.SET ? new SlotMap() : null;
        this.items = set == null ? new ArrayList<>() : null;
    }

    int size() {
        return set != null ? set.size() : items.size() - head;
    }

    /** {@code foreach} の順の中身の写し。 */
    List<Object> toList() {
        List<Object> out = new ArrayList<>(size());
        for (int i = 0; i < places(); i++) {
            Object v = at(i);
            if (v != Values.UNSET) out.add(v);
        }
        return out;
    }

    /** 列挙で見る場所の数（HashSet は空きも数える）。 */
    int places() {
        return set != null ? set.slotCount() : size();
    }

    /** 列挙の {@code i} 番目の場所の要素（HashSet の空きは {@link Values#UNSET}）。Stack は上から。 */
    Object at(int i) {
        if (set != null) return set.isFree(i) ? Values.UNSET : set.slotValue(i);
        return items.get(kind == Type.Coll.Kind.QUEUE ? head + i : items.size() - 1 - i);
    }

    boolean contains(Object v) {
        if (set != null) return set.containsKey(toKey(v));
        for (int i = head; i < items.size(); i++) if (ScriptSeqs.itemEquals(items.get(i), v)) return true;
        return false;
    }

    // ---- HashSet ----

    /** 要素を比べる鍵。{@code null!} で入った null は {@link Values#UNSET}（{@link SlotMap} の鍵は null にできない）、-0.0 は 0.0 と同じ。 */
    static Object toKey(Object v) {
        return v == null ? Values.UNSET : ScriptSeqs.key(v);
    }

    boolean add(Object v) {
        Object k = toKey(v);
        if (set.containsKey(k)) return false;
        if (!set.hasFree() && set.slotCount() == capacity) capacity = capacity == 0 ? prime(0) : prime(2 * capacity);
        set.put(k, v);
        version++;
        return true;
    }

    boolean remove(Object v) {
        Object k = toKey(v);
        boolean had = set.containsKey(k);
        set.remove(k);
        return had;
    }

    /** 残す要素（{@code keep} に印のある場所）だけにする。{@code places} より後ろの場所は見ない（.NET の IntersectWith）。 */
    void retain(int[] keep, int places) {
        for (int i = 0; i < Math.min(places, set.slotCount()); i++) {
            if (!set.isFree(i) && !marked(keep, i)) set.remove(set.slotKey(i));
        }
    }

    static boolean marked(int[] marks, int i) {
        return (marks[i >> 5] & 1 << (i & 31)) != 0;
    }

    /** {@code v} の場所に印を付ける。 */
    void mark(int[] marks, Object v) {
        int i = set.slotOf(toKey(v));
        if (i >= 0 && i >> 5 < marks.length) marks[i >> 5] |= 1 << (i & 31);
    }

    /** {@code new HashSet<T>(xs)} の初めの大きさ（数の分かる並び）。 */
    void reserve(int count) {
        if (count > 0) capacity = prime(count);
    }

    /** {@code new HashSet<T>(xs)} の終わり（重なりが多くて大きさが余ったら詰める）。 */
    void trim() {
        if (size() > 0 && capacity / size() > 3) capacity = prime(size());
    }

    /** {@code new HashSet<T>(別の HashSet)}。 */
    static ScriptColl copyOf(ScriptColl source) {
        ScriptColl out = new ScriptColl(Type.Coll.Kind.SET);
        if (source.size() == 0) return out;
        if (prime(2 * (source.size() + 1)) >= source.capacity) {
            for (int i = 0; i < source.set.slotCount(); i++) {
                boolean free = source.set.isFree(i);
                out.set.restoreSlot(free ? null : source.set.slotKey(i), free ? null : source.set.slotValue(i));
            }
            out.set.restoreFree(source.set.freeSlots());
            out.capacity = source.capacity;
        } else {
            out.reserve(source.size());
            for (Object v : source.toList()) out.add(v);
        }
        return out;
    }

    /** .NET の {@code HashHelpers.GetPrime}（{@code min} 以上の、表の一番小さい素数）。 */
    static int prime(int min) {
        for (int p : PRIMES) if (p >= min) return p;
        for (int i = min | 1; i < Integer.MAX_VALUE; i += 2) {
            if (java.math.BigInteger.valueOf(i).isProbablePrime(30) && (i - 1) % 101 != 0) return i;
        }
        return min;
    }

    // ---- Queue・Stack ----

    /** Enqueue・Push。 */
    void push(Object v) {
        items.add(v);
        version++;
    }

    /** Dequeue・Pop（空でないこと）。 */
    Object take() {
        version++;
        if (kind == Type.Coll.Kind.STACK) return items.remove(items.size() - 1);
        Object v = items.set(head++, null);
        if (head == items.size()) {
            items.clear();
            head = 0;
        } else if (head >= 32 && head * 2 >= items.size()) {
            items.subList(0, head).clear(); // 平均すると 1 回の Dequeue は一定の手間
            head = 0;
        }
        return v;
    }

    /** Peek（空でないこと）。 */
    Object peek() {
        return at(0);
    }

    void clear() {
        if (set != null) {
            set.clear(); // 版も大きさもそのまま（.NET と同じ）
            return;
        }
        items.clear();
        head = 0;
        version++;
    }

    @Override
    public String toString() {
        return Values.toJsonText(this);
    }
}
