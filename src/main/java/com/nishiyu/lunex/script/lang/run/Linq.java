package com.nishiyu.lunex.script.lang.run;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * C# の LINQ（System.Linq。PC-6c）。.NET 10 の実装（release/10.0 の {@code Where.cs}・{@code Select.SpeedOpt.cs}・
 * {@code SkipTake.SpeedOpt.cs}・{@code OrderedEnumerable*.cs} など）を、渡した関数を呼ぶ順と回数まで同じになるよう写した。
 * <p>
 * C# と同じく遅延評価で、{@code Where}・{@code Select} などは並びの値（{@link Seq}）を作るだけ。読む処理（{@code ToList}・
 * {@code First}・{@code foreach} など）は {@link Co}（途中で止めて続きから動かせる処理）になり、渡した関数を呼ぶたびに
 * 実行器へ戻る（{@link #PENDING}）。状態はすべてこのクラスの値の項目にあり、そのまま保存・復元できる（{@link Snapshot}）。
 * <p>
 * 配列と {@code List<T>} はどちらも {@link ScriptArray}。配列は版が変わらないので、.NET の配列の経路（span・添字）と
 * List の列挙子の経路は同じ結果になる。.NET が List の中身を span で読む所（{@code Count(pred)}・{@code Where(...).ToList()} など）で
 * 渡した関数が List を変えたら、Lunex は誤り（{@link RuntimeCode#COLLECTION_MODIFIED}）にする（C# は古い中身を読み続ける。部分集合を保つ）。
 */
final class Linq {

    private Linq() {
    }

    /** 関数の呼び出しを待つ（実行器が呼んで、結果を渡してからもう一度 {@link Co#run} する）。 */
    static final Object PENDING = new Marker("PENDING");
    /** TryGetFirst などの「見つからない」。 */
    static final Object NONE = new Marker("NONE");
    private static final Object CONTINUE = new Marker("CONTINUE");
    static final int MAX = Integer.MAX_VALUE;
    static final Object[] NO_FNS = new Object[0];

    private record Marker(String name) {
    }

    /** 実行器との境。関数は 1 つの引数で呼ぶ（LINQ に渡す関数はすべて要素 1 つを受ける）。 */
    interface Ctx {
        void request(Object fn, Object arg);

        Object take();

        void charge(long units);

        void checkSize(int n);

        int maxStringLength();
    }

    // ==================================================================
    // 保存する値
    // ==================================================================

    /**
     * 保存する LINQ の値の根。項目（static・transient でないもの）を {@link Snapshot} が名前の順に書く。
     * 項目の型は int・boolean・double・{@code Object[]}・{@code int[]}・スクリプトの値・この型の値だけ。
     */
    abstract static class State {
    }

    /** 保存する型（番号は保存形式の一部。変えたら {@link Snapshot#FORMAT_VERSION} を上げる）。 */
    static final List<Class<? extends State>> CLASSES = List.of(
            Run.class, ItemSet.class,
            WhereSeq.class, WhereSelectSeq.class, SelectSeq.class, ListSkipTakeSeq.class, ListSkipTakeSelectSeq.class,
            SkipTakeSeq.class, OrderedSeq.class, SkipTakeOrderedSeq.class, DistinctSeq.class, ReverseSeq.class,
            ListEn.class, ViewEn.class, RangeEn.class, IdxEn.class, PipeEn.class, SkipTakeEn.class, OrderedEn.class,
            DistinctEn.class, ReverseEn.class, ArrEn.class,
            Const.class, Scan.class, Backward.class, ApplyCo.class, Post.class, SingleCo.class, CachingScan.class,
            KeysCo.class, OrderedOp.class,
            CollEn.class);

    private static final Map<Class<?>, List<Field>> FIELDS = new ConcurrentHashMap<>();

    /** 保存する項目（親の型から順に、型ごとに名前の順）。 */
    static List<Field> fields(Class<?> c) {
        return FIELDS.computeIfAbsent(c, k -> {
            List<Class<?>> chain = new ArrayList<>();
            for (Class<?> x = k; x != null && x != Object.class; x = x.getSuperclass()) chain.add(0, x);
            List<Field> out = new ArrayList<>();
            for (Class<?> x : chain) {
                List<Field> own = new ArrayList<>();
                for (Field f : x.getDeclaredFields()) {
                    int m = f.getModifiers();
                    if (Modifier.isStatic(m) || Modifier.isTransient(m)) continue;
                    f.setAccessible(true);
                    own.add(f);
                }
                own.sort(Comparator.comparing(Field::getName));
                out.addAll(own);
            }
            return List.copyOf(out);
        });
    }

    /** {@code Linq.method} から実行器が動かす処理の入れ物（{@link Fiber.LinqFrame} が持つ）。 */
    static final class Run extends State {
        Co co;
        /** foreach の次の要素を読んでいる列挙子（null なら結果を呼び出し元へ渡す）。 */
        En target;
        Object fn;
        Object arg;
        boolean pending;
        Object result;
        boolean hasResult;

        Run() {
        }

        Run(Co co, En target) {
            this.co = co;
            this.target = target;
        }
    }

    /** 途中で止めて続きから動かせる処理。結果か {@link #PENDING} を返す。 */
    abstract static class Co extends State {
        /** 自分が頼んだ関数の呼び出しの結果を待っている。 */
        boolean awaiting;

        abstract Object run(Ctx c);

        /** 関数を呼ぶ。初めは頼んで {@link #PENDING}、やり直しのときは結果を返す。 */
        final Object call(Ctx c, Object fn, Object arg) {
            if (awaiting) {
                awaiting = false;
                return c.take();
            }
            c.request(fn, arg);
            awaiting = true;
            return PENDING;
        }
    }

    /** 列挙子（.NET の {@code IEnumerator<T>}）。{@link #run} は MoveNext で、{@code Boolean} か {@link #PENDING}。 */
    abstract static class En extends Co {
        Object current;
        /** foreach の次の要素: 0 = まだ、1 = ある、2 = 終わった。 */
        int ready;
    }

    // ==================================================================
    // 並び（.NET の Iterator<T>）。値は変えない（列挙の状態は En が持つ）
    // ==================================================================

    abstract static class Seq extends State {
        abstract En enumerator();

        Co toList() {
            return new Scan(enumerator(), NO_FNS, NO_FNS, Scan.COLLECT);
        }

        /** {@code GetCount(onlyIfCheap: true)}（関数を呼ばずに分からなければ -1）。 */
        int cheapCount() {
            return -1;
        }

        /** {@code GetCount(onlyIfCheap: false)}。 */
        Co count() {
            return new Scan(enumerator(), NO_FNS, NO_FNS, Scan.COUNT);
        }

        /** {@code TryGetFirst}（なければ {@link #NONE}）。.NET の既定は自分を列挙する。 */
        Co first() {
            return new Scan(enumerator(), NO_FNS, NO_FNS, Scan.FIRST);
        }

        Co last() {
            return new Scan(enumerator(), NO_FNS, NO_FNS, Scan.LAST);
        }

        Co elementAt(int index) {
            if (index == 0) return first();
            return index < 0 ? none() : Scan.elementAt(enumerator(), NO_FNS, NO_FNS, index);
        }

        Co contains(Object value) {
            return Scan.contains(enumerator(), NO_FNS, NO_FNS, value);
        }

        /** {@code Iterator.Skip}（count > 0。null は空）。 */
        Seq skip(int count) {
            return new SkipTakeSeq(this, count, -1);
        }

        Seq take(int count) {
            return new SkipTakeSeq(this, 0, count - 1);
        }

        Seq select(Object selector) {
            return new SelectSeq(this, new Object[]{selector});
        }

        Seq where(Object predicate) {
            return new WhereSeq(this, new Object[]{predicate});
        }

        @Override
        public String toString() {
            return "IEnumerable";
        }
    }

    /** {@code ArrayWhereIterator}・{@code ListWhereIterator}・{@code IEnumerableWhereIterator}。 */
    static final class WhereSeq extends Seq {
        Object src;
        Object[] preds;

        WhereSeq() {
        }

        WhereSeq(Object src, Object[] preds) {
            this.src = src;
            this.preds = preds;
        }

        En enumerator() {
            return new PipeEn(enumOf(src), preds, NO_FNS);
        }

        Co toList() {
            return new Scan(enumOf(src), preds, NO_FNS, Scan.COLLECT);
        }

        Co count() {
            return new Scan(enumOf(src), preds, NO_FNS, Scan.COUNT);
        }

        Co first() {
            return new Scan(enumOf(src), preds, NO_FNS, Scan.FIRST);
        }

        Co last() {
            // 配列・List は後ろから（span）。ほかは前から読んで最後に合ったもの
            if (src instanceof ScriptArray a) return new Backward(a, preds, NO_FNS, true);
            return new Scan(enumOf(src), preds, NO_FNS, Scan.LAST);
        }

        Co elementAt(int index) {
            return index < 0 ? none() : Scan.elementAt(enumOf(src), preds, NO_FNS, index);
        }

        Co contains(Object value) {
            return Scan.contains(enumOf(src), preds, NO_FNS, value);
        }

        Seq select(Object selector) {
            return new WhereSelectSeq(src, preds, new Object[]{selector});
        }

        Seq where(Object predicate) {
            return new WhereSeq(src, plus(preds, predicate));
        }
    }

    /** {@code ArrayWhereSelectIterator}・{@code ListWhereSelectIterator}・{@code IEnumerableWhereSelectIterator}。 */
    static final class WhereSelectSeq extends Seq {
        Object src;
        Object[] preds;
        Object[] sels;

        WhereSelectSeq() {
        }

        WhereSelectSeq(Object src, Object[] preds, Object[] sels) {
            this.src = src;
            this.preds = preds;
            this.sels = sels;
        }

        En enumerator() {
            return new PipeEn(enumOf(src), preds, sels);
        }

        Co toList() {
            return new Scan(enumOf(src), preds, sels, Scan.COLLECT);
        }

        Co count() {
            // 選ぶ関数も呼ぶ（.NET の GetCount と同じ）
            return new Scan(enumOf(src), preds, sels, Scan.COUNT);
        }

        Co first() {
            return new Scan(enumOf(src), preds, sels, Scan.FIRST);
        }

        Co last() {
            if (src instanceof ScriptArray a) return new Backward(a, preds, sels, true);
            return new Scan(enumOf(src), preds, sels, Scan.LAST);
        }

        Co elementAt(int index) {
            return index < 0 ? none() : Scan.elementAt(enumOf(src), preds, sels, index);
        }

        Co contains(Object value) {
            return Scan.contains(enumOf(src), preds, sels, value);
        }

        Seq select(Object selector) {
            return new WhereSelectSeq(src, preds, plus(sels, selector));
        }
    }

    /**
     * {@code ArraySelectIterator}・{@code ListSelectIterator}（元が配列・List）、{@code IEnumerableSelectIterator}（辞書の Keys・Values）、
     * {@code IteratorSelectIterator}（元が並び）。
     */
    static final class SelectSeq extends Seq {
        Object src;
        Object[] sels;

        SelectSeq() {
        }

        SelectSeq(Object src, Object[] sels) {
            this.src = src;
            this.sels = sels;
        }

        En enumerator() {
            return new PipeEn(enumOf(src), NO_FNS, sels);
        }

        Co toList() {
            if (src instanceof Seq q) {
                int n = q.cheapCount();
                if (n == 0) return new Const(new ScriptArray());
                Scan s = new Scan(q.enumerator(), NO_FNS, sels, Scan.COLLECT);
                s.expect = n;
                return s;
            }
            return new Scan(enumOf(src), NO_FNS, sels, Scan.COLLECT);
        }

        int cheapCount() {
            if (src instanceof ScriptArray a) return a.items.size();
            if (src instanceof Seq q) return q.cheapCount();
            return -1;
        }

        Co count() {
            // List は数を先に読み、添字で読む（途中で短くなれば範囲外）
            if (src instanceof ScriptArray a) return new Scan(new RangeEn(a, 0, a.items.size()), NO_FNS, sels, Scan.COUNT);
            return new Scan(enumOf(src), NO_FNS, sels, Scan.COUNT);
        }

        Co first() {
            if (src instanceof ScriptArray a) return a.items.isEmpty() ? none() : new ApplyCo(a.items.get(0), sels);
            if (src instanceof Seq q) return new ApplyCo(q.first(), sels);
            return new Scan(enumOf(src), NO_FNS, sels, Scan.FIRST);
        }

        Co last() {
            if (src instanceof ScriptArray a) return a.items.isEmpty() ? none() : new ApplyCo(a.items.get(a.items.size() - 1), sels);
            if (src instanceof Seq q) return new ApplyCo(q.last(), sels);
            return new Scan(enumOf(src), NO_FNS, sels, Scan.LAST);
        }

        Co elementAt(int index) {
            if (src instanceof ScriptArray a) {
                return Integer.compareUnsigned(index, a.items.size()) < 0 ? new ApplyCo(a.items.get(index), sels) : none();
            }
            if (src instanceof Seq q) return new ApplyCo(q.elementAt(index), sels);
            return index < 0 ? none() : Scan.elementAt(enumOf(src), NO_FNS, sels, index);
        }

        Co contains(Object value) {
            if (src instanceof ScriptArray a) return Scan.contains(new RangeEn(a, 0, a.items.size()), NO_FNS, sels, value);
            return Scan.contains(enumOf(src), NO_FNS, sels, value);
        }

        Seq skip(int count) {
            if (src instanceof ScriptArray a) return new ListSkipTakeSelectSeq(a, sels, count, MAX);
            if (src instanceof Seq q) {
                Seq s = q.skip(count);
                return s == null ? null : new SelectSeq(s, sels);
            }
            return super.skip(count);
        }

        Seq take(int count) {
            if (src instanceof ScriptArray a) return new ListSkipTakeSelectSeq(a, sels, 0, count - 1);
            if (src instanceof Seq q) {
                Seq s = q.take(count);
                return s == null ? null : new SelectSeq(s, sels);
            }
            return super.take(count);
        }

        Seq select(Object selector) {
            return new SelectSeq(src, plus(sels, selector));
        }
    }

    /** {@code IListSkipTakeIterator}（配列・List の Skip・Take。IList として数と添字も持つ）。 */
    static final class ListSkipTakeSeq extends Seq {
        ScriptArray list;
        int min;
        int max;

        ListSkipTakeSeq() {
        }

        ListSkipTakeSeq(ScriptArray list, int min, int max) {
            this.list = list;
            this.min = min;
            this.max = max;
        }

        int listCount() {
            return adjustedCount(min, max, list.items.size());
        }

        /** IList の添字（範囲外は誤り）。 */
        Object listGet(int index) {
            int n = listCount();
            if (Integer.compareUnsigned(index, n) >= 0) throw outOfRange(index, n);
            return list.items.get(min + index);
        }

        List<Object> slice() {
            int n = listCount();
            return n == 0 ? List.of() : new ArrayList<>(list.items.subList(min, min + n));
        }

        En enumerator() {
            return new IdxEn(list, min, max);
        }

        Co toList() {
            return new Const(new ScriptArray(slice()));
        }

        int cheapCount() {
            return listCount();
        }

        Co count() {
            return new Const(listCount());
        }

        Co first() {
            return list.items.size() > min ? new Const(list.items.get(min)) : none();
        }

        Co last() {
            int lastIndex = list.items.size() - 1;
            return lastIndex >= min ? new Const(list.items.get(Math.min(lastIndex, max))) : none();
        }

        Co elementAt(int index) {
            if (Integer.compareUnsigned(index, max - min) <= 0 && index < list.items.size() - min) {
                return new Const(list.items.get(min + index));
            }
            return none();
        }

        Co contains(Object value) {
            for (Object x : slice()) if (ScriptSeqs.itemEquals(x, value)) return new Const(true);
            return new Const(false);
        }

        Seq skip(int count) {
            int m = min + count;
            return Integer.compareUnsigned(m, max) > 0 ? null : new ListSkipTakeSeq(list, m, max);
        }

        Seq take(int count) {
            int m = min + count - 1;
            return Integer.compareUnsigned(m, max) >= 0 ? this : new ListSkipTakeSeq(list, min, m);
        }

        Seq select(Object selector) {
            return new ListSkipTakeSelectSeq(list, new Object[]{selector}, min, max);
        }
    }

    /** {@code IListSkipTakeSelectIterator}。 */
    static final class ListSkipTakeSelectSeq extends Seq {
        ScriptArray list;
        Object[] sels;
        int min;
        int max;

        ListSkipTakeSelectSeq() {
        }

        ListSkipTakeSelectSeq(ScriptArray list, Object[] sels, int min, int max) {
            this.list = list;
            this.sels = sels;
            this.min = min;
            this.max = max;
        }

        int adjusted() {
            return adjustedCount(min, max, list.items.size());
        }

        En enumerator() {
            return new PipeEn(new IdxEn(list, min, max), NO_FNS, sels);
        }

        Co toList() {
            int n = adjusted();
            if (n == 0) return new Const(new ScriptArray());
            return new Scan(new RangeEn(list, min, min + n), NO_FNS, sels, Scan.COLLECT);
        }

        int cheapCount() {
            return adjusted();
        }

        Co count() {
            int n = adjusted();
            return new Scan(new RangeEn(list, min, min + n), NO_FNS, sels, Scan.COUNT);
        }

        Co first() {
            return list.items.size() > min ? new ApplyCo(list.items.get(min), sels) : none();
        }

        Co last() {
            int lastIndex = list.items.size() - 1;
            return lastIndex >= min ? new ApplyCo(list.items.get(Math.min(lastIndex, max)), sels) : none();
        }

        Co elementAt(int index) {
            if (Integer.compareUnsigned(index, max - min) <= 0 && index < list.items.size() - min) {
                return new ApplyCo(list.items.get(min + index), sels);
            }
            return none();
        }

        Co contains(Object value) {
            int n = adjusted();
            return Scan.contains(new RangeEn(list, min, min + n), NO_FNS, sels, value);
        }

        Seq skip(int count) {
            int m = min + count;
            return Integer.compareUnsigned(m, max) > 0 ? null : new ListSkipTakeSelectSeq(list, sels, m, max);
        }

        Seq take(int count) {
            int m = min + count - 1;
            return Integer.compareUnsigned(m, max) >= 0 ? this : new ListSkipTakeSelectSeq(list, sels, min, m);
        }

        Seq select(Object selector) {
            return new ListSkipTakeSelectSeq(list, plus(sels, selector), min, max);
        }
    }

    /** {@code IEnumerableSkipTakeIterator}（max が -1 なら上限なし）。 */
    static final class SkipTakeSeq extends Seq {
        Object src;
        int min;
        int max;

        SkipTakeSeq() {
        }

        SkipTakeSeq(Object src, int min, int max) {
            this.src = src;
            this.min = min;
            this.max = max;
        }

        boolean hasLimit() {
            return max != -1;
        }

        int limit() {
            return max + 1 - min;
        }

        En enumerator() {
            return new SkipTakeEn(enumOf(src), min, max);
        }

        Co count() {
            if (!hasLimit()) return new Post(countOf(src), Post.SUB_MIN, min, 0);
            return new Post(new Scan(new SkipTakeEn(enumOf(src), 0, max), NO_FNS, NO_FNS, Scan.COUNT), Post.SUB_MIN, min, 0);
        }

        Co first() {
            if (src instanceof Seq q) return q.elementAt(min);
            return new Scan(enumerator(), NO_FNS, NO_FNS, Scan.FIRST);
        }

        Co last() {
            if (src instanceof Seq q) {
                int n = q.cheapCount();
                if (n > min) return Integer.compareUnsigned(n, max) <= 0 ? q.last() : q.elementAt(max);
            }
            return new Scan(enumerator(), NO_FNS, NO_FNS, Scan.LAST);
        }

        Co elementAt(int index) {
            if (index >= 0 && (!hasLimit() || index < limit())) {
                if (src instanceof Seq q) return q.elementAt(min + index);
                return Scan.elementAt(enumOf(src), NO_FNS, NO_FNS, min + index);
            }
            return none();
        }

        Seq skip(int count) {
            int m = min + count;
            if (!hasLimit()) {
                if (m < 0) return new SkipTakeSeq(this, count, -1);
            } else if (Integer.compareUnsigned(m, max) > 0) {
                return null;
            }
            return new SkipTakeSeq(src, m, max);
        }

        Seq take(int count) {
            int m = min + count - 1;
            if (!hasLimit()) {
                if (m < 0) return new SkipTakeSeq(this, 0, count - 1);
            } else if (Integer.compareUnsigned(m, max) >= 0) {
                return this;
            }
            return new SkipTakeSeq(src, min, m);
        }
    }

    /** {@code OrderedIterator<TElement, TKey>}（ThenBy は鍵を後ろに足す。親をたどる代わりに鍵の関数を並べて持つ）。 */
    static final class OrderedSeq extends Seq {
        Object source;
        Object[] keys;
        int[] desc;

        OrderedSeq() {
        }

        OrderedSeq(Object source, Object[] keys, int[] desc) {
            this.source = source;
            this.keys = keys;
            this.desc = desc;
        }

        OrderedSeq thenBy(Object key, boolean descending) {
            int[] d = Arrays.copyOf(desc, desc.length + 1);
            d[desc.length] = descending ? 1 : 0;
            return new OrderedSeq(source, plus(keys, key), d);
        }

        En enumerator() {
            return new OrderedEn(this, 0, MAX);
        }

        Co toList() {
            return new OrderedOp(this, OrderedOp.TO_LIST, 0, 0);
        }

        int cheapCount() {
            return source instanceof Seq q ? q.cheapCount() : sizeOf(source);
        }

        Co count() {
            return source instanceof Seq q ? q.count() : new Const(sizeOf(source));
        }

        Co first() {
            return new CachingScan(enumOf(source), keys, desc, CachingScan.FIRST, null);
        }

        Co last() {
            return new CachingScan(enumOf(source), keys, desc, CachingScan.LAST, null);
        }

        Co elementAt(int index) {
            if (index == 0) return first();
            return index > 0 ? new OrderedOp(this, OrderedOp.ELEMENT_AT, index, 0) : none();
        }

        Co contains(Object value) {
            return containsOf(source, value);
        }

        Seq skip(int count) {
            return new SkipTakeOrderedSeq(this, count, MAX);
        }

        Seq take(int count) {
            return new SkipTakeOrderedSeq(this, 0, count - 1);
        }
    }

    /** {@code SkipTakeOrderedIterator}。 */
    static final class SkipTakeOrderedSeq extends Seq {
        OrderedSeq ordered;
        int min;
        int max;

        SkipTakeOrderedSeq() {
        }

        SkipTakeOrderedSeq(OrderedSeq ordered, int min, int max) {
            this.ordered = ordered;
            this.min = min;
            this.max = max;
        }

        En enumerator() {
            return new OrderedEn(ordered, min, max);
        }

        Co toList() {
            return new OrderedOp(ordered, OrderedOp.TO_LIST_RANGE, min, max);
        }

        int cheapCount() {
            return rangeCount(ordered.cheapCount(), min, max);
        }

        Co count() {
            return new Post(ordered.count(), Post.RANGE_COUNT, min, max);
        }

        Co first() {
            return ordered.elementAt(min);
        }

        Co last() {
            return new OrderedOp(ordered, OrderedOp.LAST_RANGE, min, max);
        }

        Co elementAt(int index) {
            return Integer.compareUnsigned(index, max - min) <= 0 ? ordered.elementAt(index + min) : none();
        }

        Seq skip(int count) {
            int m = min + count;
            return Integer.compareUnsigned(m, max) > 0 ? null : new SkipTakeOrderedSeq(ordered, m, max);
        }

        Seq take(int count) {
            int m = min + count - 1;
            return Integer.compareUnsigned(m, max) >= 0 ? this : new SkipTakeOrderedSeq(ordered, min, m);
        }
    }

    /** {@code DistinctIterator}。 */
    static final class DistinctSeq extends Seq {
        Object src;

        DistinctSeq() {
        }

        DistinctSeq(Object src) {
            this.src = src;
        }

        En enumerator() {
            return new DistinctEn(enumOf(src));
        }

        Co toList() {
            return new Scan(enumOf(src), NO_FNS, NO_FNS, Scan.DISTINCT_LIST);
        }

        Co count() {
            return new Scan(enumOf(src), NO_FNS, NO_FNS, Scan.DISTINCT_COUNT);
        }

        Co first() {
            return firstOf(src);
        }

        Co contains(Object value) {
            return containsOf(src, value);
        }
    }

    /** {@code ReverseIterator}。 */
    static final class ReverseSeq extends Seq {
        Object src;

        ReverseSeq() {
        }

        ReverseSeq(Object src) {
            this.src = src;
        }

        En enumerator() {
            return new ReverseEn(src);
        }

        Co toList() {
            return new Post(toListOf(src), Post.REVERSE, 0, 0);
        }

        int cheapCount() {
            return nonEnumeratedCount(src);
        }

        Co count() {
            return countOf(src);
        }

        Co first() {
            if (src instanceof Seq q) return q.last();
            if (src instanceof ScriptArray a) return a.items.isEmpty() ? none() : new Const(a.items.get(a.items.size() - 1));
            return new Scan(enumOf(src), NO_FNS, NO_FNS, Scan.LAST);
        }

        Co last() {
            if (src instanceof Seq q) return q.first();
            if (src instanceof ScriptArray a) return a.items.isEmpty() ? none() : new Const(a.items.get(0));
            return new Scan(enumOf(src), NO_FNS, NO_FNS, Scan.FIRST);
        }

        Co elementAt(int index) {
            if (src instanceof ScriptArray a) {
                int n = a.items.size();
                return Integer.compareUnsigned(index, n) < 0 ? new Const(a.items.get(n - index - 1)) : none();
            }
            if (src instanceof ListSkipTakeSeq l) {
                int n = l.listCount();
                return Integer.compareUnsigned(index, n) < 0 ? new Const(l.listGet(n - index - 1)) : none();
            }
            return index >= 0 ? new Post(toListOf(src), Post.PICK_REVERSED, index, 0) : none();
        }

        Co contains(Object value) {
            return containsOf(src, value);
        }
    }

    // ==================================================================
    // 列挙子
    // ==================================================================

    /** {@code List<T>.Enumerator}（配列の列挙子も同じ。配列は版が変わらない）。 */
    static final class ListEn extends En {
        ScriptArray list;
        int version;
        int index;

        ListEn() {
        }

        ListEn(ScriptArray list) {
            this.list = list;
            this.version = list.version;
        }

        Object run(Ctx c) {
            if (version == list.version && index < list.items.size()) {
                current = list.items.get(index++);
                return Boolean.TRUE;
            }
            if (version != list.version) throw modified();
            index = list.items.size() + 1;
            current = null;
            return Boolean.FALSE;
        }
    }

    /** 辞書の Keys・Values の列挙子（foreach と同じ: 始めた時の鍵を読み、途中で消した鍵は飛ばす）。 */
    static final class ViewEn extends En {
        ScriptView view;
        int version;
        Object[] keys;
        int index;

        ViewEn() {
        }

        ViewEn(ScriptView view) {
            this.view = view;
            this.version = view.source.version;
        }

        Object run(Ctx c) {
            if (keys == null) {
                keys = view.source.entries.keySet().toArray();
                c.charge(keys.length / 16);
            }
            if (view.source.version != version) throw modified();
            while (index < keys.length) {
                Object k = keys[index++];
                if (!view.source.entries.containsKey(k)) continue;
                current = view.at(k);
                return Boolean.TRUE;
            }
            current = null;
            return Boolean.FALSE;
        }
    }

    /** {@code HashSet<T>}・{@code Queue<T>}・{@code Stack<T>} の列挙子（PC-6h）。 */
    static final class CollEn extends En {
        ScriptColl coll;
        int version;
        int index;

        CollEn() {
        }

        CollEn(ScriptColl coll) {
            this.coll = coll;
            this.version = coll.version;
        }

        Object run(Ctx c) {
            if (coll.version != version) throw modified();
            while (index < coll.places()) {
                Object v = coll.at(index++);
                if (v == Values.UNSET) continue; // 消した要素の場所
                current = v;
                return Boolean.TRUE;
            }
            current = null;
            return Boolean.FALSE;
        }
    }

    /** 添字で読む（{@code IList<T>} の添字。数は始めに決め、範囲外は誤り）。 */
    static final class RangeEn extends En {
        ScriptArray list;
        int index;
        int end;

        RangeEn() {
        }

        RangeEn(ScriptArray list, int from, int end) {
            this.list = list;
            this.index = from;
            this.end = end;
        }

        Object run(Ctx c) {
            if (index >= end) return Boolean.FALSE;
            if (index >= list.items.size()) throw outOfRange(index, list.items.size());
            current = list.items.get(index++);
            return Boolean.TRUE;
        }
    }

    /** {@code IListSkipTakeIterator.MoveNext}（毎回その時の数と比べる）。 */
    static final class IdxEn extends En {
        ScriptArray list;
        int min;
        int max;
        int index;
        boolean done;

        IdxEn() {
        }

        IdxEn(ScriptArray list, int min, int max) {
            this.list = list;
            this.min = min;
            this.max = max;
        }

        Object run(Ctx c) {
            if (!done && Integer.compareUnsigned(index, max - min) <= 0 && index < list.items.size() - min) {
                current = list.items.get(min + index);
                index++;
                return Boolean.TRUE;
            }
            done = true;
            current = null;
            return Boolean.FALSE;
        }
    }

    /** Where・Select・WhereSelect の MoveNext（条件を順に、全部通れば選ぶ関数を順に）。 */
    static final class PipeEn extends En {
        En src;
        Object[] preds;
        Object[] sels;
        int phase;
        int stage;
        Object item;
        boolean done;

        PipeEn() {
        }

        PipeEn(En src, Object[] preds, Object[] sels) {
            this.src = src;
            this.preds = preds;
            this.sels = sels;
        }

        Object run(Ctx c) {
            if (done) return Boolean.FALSE;
            while (true) {
                if (phase == 0) {
                    Object r = src.run(c);
                    if (r == PENDING) return PENDING;
                    if (r != Boolean.TRUE) {
                        done = true;
                        current = null;
                        return Boolean.FALSE;
                    }
                    item = src.current;
                    stage = 0;
                    phase = 1;
                }
                if (phase == 1) {
                    boolean rejected = false;
                    while (stage < preds.length) {
                        Object r = call(c, preds[stage], item);
                        if (r == PENDING) return PENDING;
                        if (!Boolean.TRUE.equals(r)) {
                            rejected = true;
                            break;
                        }
                        stage++;
                    }
                    if (rejected) {
                        phase = 0;
                        item = null;
                        continue;
                    }
                    stage = 0;
                    phase = 2;
                }
                while (stage < sels.length) {
                    Object r = call(c, sels[stage], item);
                    if (r == PENDING) return PENDING;
                    item = r;
                    stage++;
                }
                current = item;
                item = null;
                phase = 0;
                return Boolean.TRUE;
            }
        }
    }

    /** {@code IEnumerableSkipTakeIterator.MoveNext}。 */
    static final class SkipTakeEn extends En {
        En src;
        int min;
        int max;
        int skipped;
        int taken;
        int phase;

        SkipTakeEn() {
        }

        SkipTakeEn(En src, int min, int max) {
            this.src = src;
            this.min = min;
            this.max = max;
        }

        Object run(Ctx c) {
            if (phase == 0) {
                while (skipped < min) {
                    Object r = src.run(c);
                    if (r == PENDING) return PENDING;
                    if (r != Boolean.TRUE) {
                        phase = 2;
                        current = null;
                        return Boolean.FALSE;
                    }
                    skipped++;
                }
                phase = 1;
            }
            if (phase == 1) {
                boolean hasLimit = max != -1;
                if (!hasLimit || taken < max + 1 - min) {
                    Object r = src.run(c);
                    if (r == PENDING) return PENDING;
                    if (r == Boolean.TRUE) {
                        if (hasLimit) taken++;
                        current = src.current;
                        return Boolean.TRUE;
                    }
                }
                phase = 2;
            }
            current = null;
            return Boolean.FALSE;
        }
    }

    /**
     * {@code OrderedIterator.MoveNext}（min 0・max {@link #MAX}）と {@code SkipTakeOrderedIterator.MoveNext}。
     * 元を配列にし、鍵を段ごとに全部求めてから並べる（並べる中では関数を呼ばない）。
     */
    static final class OrderedEn extends En {
        OrderedSeq q;
        int min;
        int max;
        int phase;
        Co sub;
        Object[] buffer;
        int[] map;
        int index;
        int maxIdx;

        OrderedEn() {
        }

        OrderedEn(OrderedSeq q, int min, int max) {
            this.q = q;
            this.min = min;
            this.max = max;
        }

        Object run(Ctx c) {
            while (true) {
                switch (phase) {
                    case 0 -> {
                        if (sub == null) sub = toListOf(q.source);
                        Object r = sub.run(c);
                        if (r == PENDING) return PENDING;
                        buffer = ((ScriptArray) r).items.toArray();
                        sub = null;
                        int count = buffer.length;
                        boolean ranged = min != 0 || max != MAX;
                        if (!ranged) {
                            if (count == 0) {
                                phase = 4;
                                continue;
                            }
                            maxIdx = count - 1;
                            phase = 1;
                        } else {
                            if (count <= min) {
                                phase = 4;
                                continue;
                            }
                            maxIdx = max;
                            if (count <= maxIdx) maxIdx = count - 1;
                            phase = min == maxIdx ? 2 : 1;
                        }
                        sub = new KeysCo(q.keys, buffer);
                    }
                    case 1, 2 -> {
                        Object r = sub.run(c);
                        if (r == PENDING) return PENDING;
                        sub = null;
                        map = sortedMap((Object[]) r, q.desc, buffer.length, c);
                        if (phase == 2) {
                            // ElementAt（要素 1 つだけ）
                            current = buffer[map[min]];
                            buffer = null;
                            map = null;
                            phase = 4;
                            return Boolean.TRUE;
                        }
                        index = min;
                        phase = 3;
                    }
                    case 3 -> {
                        if (index <= maxIdx) {
                            current = buffer[map[index++]];
                            return Boolean.TRUE;
                        }
                        buffer = null;
                        map = null;
                        phase = 4;
                    }
                    default -> {
                        current = null;
                        return Boolean.FALSE;
                    }
                }
            }
        }
    }

    /** {@code DistinctIterator.MoveNext}。 */
    static final class DistinctEn extends En {
        En src;
        ItemSet set;

        DistinctEn() {
        }

        DistinctEn(En src) {
            this.src = src;
        }

        Object run(Ctx c) {
            if (src == null) return Boolean.FALSE;
            while (true) {
                Object r = src.run(c);
                if (r == PENDING) return PENDING;
                if (r != Boolean.TRUE) {
                    src = null;
                    set = null;
                    current = null;
                    return Boolean.FALSE;
                }
                if (set == null) set = new ItemSet();
                Object x = src.current;
                if (set.add(x, c)) {
                    current = x;
                    return Boolean.TRUE;
                }
            }
        }
    }

    /** {@code ReverseIterator.MoveNext}（初めに元を配列にする）。 */
    static final class ReverseEn extends En {
        Object src;
        Co sub;
        Object[] buffer;
        int index;
        boolean done;

        ReverseEn() {
        }

        ReverseEn(Object src) {
            this.src = src;
        }

        Object run(Ctx c) {
            if (done) return Boolean.FALSE;
            if (buffer == null) {
                if (sub == null) sub = toListOf(src);
                Object r = sub.run(c);
                if (r == PENDING) return PENDING;
                sub = null;
                buffer = ((ScriptArray) r).items.toArray();
                index = buffer.length - 1;
            }
            if (index >= 0) {
                current = buffer[index--];
                return Boolean.TRUE;
            }
            done = true;
            buffer = null;
            current = null;
            return Boolean.FALSE;
        }
    }

    /** 内部の配列を前から読む。 */
    static final class ArrEn extends En {
        Object[] items;
        int index;

        ArrEn() {
        }

        ArrEn(Object[] items) {
            this.items = items;
        }

        Object run(Ctx c) {
            if (index < items.length) {
                current = items[index++];
                return Boolean.TRUE;
            }
            current = null;
            return Boolean.FALSE;
        }
    }

    /** 重なりを除く集まり（.NET の {@code HashSet<T>}・{@code EqualityComparer<T>.Default}。入れた順を保つ）。 */
    static final class ItemSet extends State {
        ScriptArray items = new ScriptArray();
        transient Map<Integer, List<Object>> index;

        boolean add(Object v, Ctx c) {
            if (index == null) {
                index = new HashMap<>();
                for (Object x : items.items) index.computeIfAbsent(hash(x), k -> new ArrayList<>(1)).add(x);
            }
            List<Object> bucket = index.computeIfAbsent(hash(v), k -> new ArrayList<>(1));
            for (Object x : bucket) if (ScriptSeqs.itemEquals(x, v)) return false;
            c.checkSize(items.items.size() + 1);
            bucket.add(v);
            items.items.add(v);
            return true;
        }

        int size() {
            return items.items.size();
        }
    }

    // ==================================================================
    // 読む処理
    // ==================================================================

    /** 決まった値。 */
    static final class Const extends Co {
        Object value;

        Const() {
        }

        Const(Object value) {
            this.value = value;
        }

        Object run(Ctx c) {
            return value;
        }
    }

    static Co none() {
        return new Const(NONE);
    }

    /**
     * 前から読む処理。要素ごとに条件（preds）を順に呼び、全部通れば選ぶ関数（sels）を順に呼んで結果を集める。
     * 種類（mode）ごとに .NET の対応する所の、関数を呼ぶ順・止める所を写す。
     */
    static final class Scan extends Co {
        static final int COLLECT = 0, COUNT = 1, FIRST = 2, LAST = 3, ELEMENT_AT = 4, CONTAINS = 5, ANY = 6, ALL = 7,
                SINGLE = 8, TO_DICT = 9, DISTINCT_LIST = 10, DISTINCT_COUNT = 11, JOIN = 12, ADD_TO = 13, AGG = 14,
                REMOVE_FROM = 15, MARK_IN = 16;
        private static final int P_NEXT = 0, P_PRED = 1, P_SEL = 2, P_FINAL = 3, P_KEY = 4, P_ELEM = 5;

        En src;
        Object[] preds;
        Object[] sels;
        int mode;
        /** CONTAINS の値・TO_DICT の鍵の関数・JOIN の区切り・ADD_TO の List か HashSet・REMOVE_FROM と MARK_IN の HashSet。 */
        Object arg;
        /** TO_DICT の値の関数（null なら要素）。 */
        Object arg2;
        int index;
        /** COLLECT: この数と違えば誤り（-1 なら見ない）。 */
        int expect = -1;
        int agg;

        int phase;
        int stage;
        Object item;
        Object value;
        boolean found;
        Object last;
        int count;
        int steps;
        ScriptArray out;
        ScriptMap dict;
        ItemSet set;
        Object key;
        long textLength;
        /** MARK_IN（IntersectWith）で見つけた要素の場所の印。場所の数は {@link #index}。 */
        int[] marks;
        // 集計
        boolean has;
        boolean sawNaN;
        Object best;
        long lsum;
        double dsum;
        long n;

        Scan() {
        }

        Scan(En src, Object[] preds, Object[] sels, int mode) {
            this.src = src;
            this.preds = preds;
            this.sels = sels;
            this.mode = mode;
            if (mode == COLLECT || mode == JOIN) out = new ScriptArray();
            if (mode == DISTINCT_LIST || mode == DISTINCT_COUNT) set = new ItemSet();
            if (mode == TO_DICT) dict = new ScriptMap();
        }

        static Scan elementAt(En src, Object[] preds, Object[] sels, int index) {
            Scan s = new Scan(src, preds, sels, ELEMENT_AT);
            s.index = index;
            return s;
        }

        static Scan contains(En src, Object[] preds, Object[] sels, Object value) {
            Scan s = new Scan(src, preds, sels, CONTAINS);
            s.arg = value;
            return s;
        }

        static Scan aggregate(En src, Object selector, int kind) {
            Scan s = new Scan(src, NO_FNS, selector == null ? NO_FNS : new Object[]{selector}, AGG);
            s.agg = kind;
            return s;
        }

        Object run(Ctx c) {
            while (true) {
                if (phase == P_NEXT) {
                    Object r = src.run(c);
                    if (r == PENDING) return PENDING;
                    if (r != Boolean.TRUE) {
                        Object f = finish(c);
                        if (f != CONTINUE) return f;
                        continue;
                    }
                    if ((++steps & 15) == 0) c.charge(1);
                    item = src.current;
                    stage = 0;
                    phase = P_PRED;
                }
                if (phase == P_PRED) {
                    boolean rejected = false;
                    while (stage < preds.length) {
                        Object r = call(c, preds[stage], item);
                        if (r == PENDING) return PENDING;
                        if (!Boolean.TRUE.equals(r)) {
                            rejected = true;
                            break;
                        }
                        stage++;
                    }
                    if (rejected) {
                        if (mode == ALL) return Boolean.FALSE;
                        phase = P_NEXT;
                        item = null;
                        continue;
                    }
                    Object d = onPass(c);
                    if (d != CONTINUE) return d;
                    continue;
                }
                if (phase == P_SEL || phase == P_FINAL) {
                    while (stage < sels.length) {
                        Object r = call(c, sels[stage], value);
                        if (r == PENDING) return PENDING;
                        value = r;
                        stage++;
                    }
                    if (phase == P_FINAL) return value;
                    Object d = onValue(c);
                    if (d != CONTINUE) return d;
                    phase = P_NEXT;
                    item = null;
                    value = null;
                    continue;
                }
                if (phase == P_KEY) {
                    Object r = call(c, arg, item);
                    if (r == PENDING) return PENDING;
                    key = r;
                    phase = P_ELEM;
                }
                if (phase == P_ELEM) {
                    Object e = item;
                    if (arg2 != null) {
                        Object r = call(c, arg2, item);
                        if (r == PENDING) return PENDING;
                        e = r;
                    }
                    if (key == null) throw ScriptError.argumentNull("ToDictionary key");
                    Object k = ScriptSeqs.key(key);
                    if (dict.entries.containsKey(k)) throw new ScriptError(RuntimeCode.DUPLICATE_KEY, Values.display(k));
                    c.checkSize(dict.entries.size() + 1);
                    dict.entries.put(k, e);
                    key = null;
                    item = null;
                    phase = P_NEXT;
                }
            }
        }

        /** 条件を全部通った。 */
        private Object onPass(Ctx c) {
            switch (mode) {
                case LAST -> {
                    last = item;
                    found = true;
                    phase = P_NEXT;
                }
                case ANY -> {
                    return Boolean.TRUE;
                }
                case ALL -> phase = P_NEXT;
                case SINGLE -> {
                    if (found) throw new ScriptError(RuntimeCode.MORE_THAN_ONE_MATCH);
                    found = true;
                    last = item;
                    phase = P_NEXT;
                }
                case ELEMENT_AT -> {
                    if (index == 0) {
                        value = item;
                        stage = 0;
                        phase = P_FINAL;
                    } else {
                        index--;
                        phase = P_NEXT;
                    }
                }
                case FIRST -> {
                    value = item;
                    stage = 0;
                    phase = P_FINAL;
                }
                case TO_DICT -> phase = P_KEY;
                default -> {
                    value = item;
                    stage = 0;
                    phase = P_SEL;
                }
            }
            if (phase == P_NEXT) item = null;
            return CONTINUE;
        }

        /** 選ぶ関数まで通した値。 */
        private Object onValue(Ctx c) {
            switch (mode) {
                case COLLECT -> {
                    if (expect >= 0 && out.items.size() >= expect) throw modified();
                    c.checkSize(out.items.size() + 1);
                    out.items.add(value);
                }
                case COUNT -> count++;
                case CONTAINS -> {
                    if (ScriptSeqs.itemEquals(value, arg)) return Boolean.TRUE;
                }
                case DISTINCT_LIST, DISTINCT_COUNT -> set.add(value, c);
                case JOIN -> {
                    String t = Values.text(value);
                    textLength += t.length() + (out.items.isEmpty() ? 0 : ((String) arg).length());
                    if (textLength > c.maxStringLength()) throw new ScriptError(RuntimeCode.STRING_TOO_LONG, c.maxStringLength());
                    out.items.add(t);
                }
                case ADD_TO -> {
                    if (arg instanceof ScriptColl coll) {
                        if (coll.add(value)) c.checkSize(coll.size());
                        return CONTINUE;
                    }
                    ScriptArray target = (ScriptArray) arg;
                    c.checkSize(target.items.size() + 1);
                    target.items.add(value);
                    target.version++;
                }
                case REMOVE_FROM -> ((ScriptColl) arg).remove(value);
                case MARK_IN -> ((ScriptColl) arg).mark(marks, value);
                case AGG -> {
                    return aggregate(value);
                }
                default -> throw new IllegalStateException("mode " + mode);
            }
            return CONTINUE;
        }

        /** 元を読み終えた。 */
        private Object finish(Ctx c) {
            switch (mode) {
                case COLLECT -> {
                    if (expect >= 0 && out.items.size() != expect) throw modified();
                    return out;
                }
                case COUNT -> {
                    return count;
                }
                case FIRST, ELEMENT_AT -> {
                    return NONE;
                }
                case LAST -> {
                    if (!found) return NONE;
                    value = last;
                    last = null;
                    stage = 0;
                    phase = P_FINAL;
                    return CONTINUE;
                }
                case CONTAINS, ANY -> {
                    return Boolean.FALSE;
                }
                case ALL -> {
                    return Boolean.TRUE;
                }
                case SINGLE -> {
                    return found ? last : NONE;
                }
                case TO_DICT -> {
                    return dict;
                }
                case DISTINCT_LIST -> {
                    c.charge(set.size() / 16);
                    return new ScriptArray(set.items.items);
                }
                case DISTINCT_COUNT -> {
                    return set.size();
                }
                case JOIN -> {
                    StringBuilder sb = new StringBuilder((int) textLength);
                    for (int i = 0; i < out.items.size(); i++) {
                        if (i > 0) sb.append((String) arg);
                        sb.append((String) out.items.get(i));
                    }
                    return sb.toString();
                }
                case ADD_TO -> {
                    return index == 1 ? arg : null;
                }
                case REMOVE_FROM -> {
                    return null;
                }
                case MARK_IN -> {
                    ((ScriptColl) arg).retain(marks, index);
                    return null;
                }
                case AGG -> {
                    return aggregateResult();
                }
                default -> throw new IllegalStateException("mode " + mode);
            }
        }

        // ---- Sum・Average・Min・Max（.NET の Sum.cs・Average.cs・Min.cs・Max.cs） ----

        static final int SUM_INT = 0, SUM_INTN = 1, SUM_DOUBLE = 2, SUM_DOUBLEN = 3,
                AVG_INT = 4, AVG_INTN = 5, AVG_DOUBLE = 6, AVG_DOUBLEN = 7,
                MIN_INT = 8, MIN_INTN = 9, MIN_DOUBLE = 10, MIN_DOUBLEN = 11, MIN_REF = 12, MIN_VAL = 13,
                MAX_INT = 14, MAX_INTN = 15, MAX_DOUBLE = 16, MAX_DOUBLEN = 17, MAX_REF = 18, MAX_VAL = 19;

        /** 1 つ足す。途中で結果が決まれば（NaN の Min）その値、続けるなら {@link #CONTINUE}。 */
        private Object aggregate(Object v) {
            switch (agg) {
                case SUM_INT, SUM_INTN -> {
                    if (v == null) return CONTINUE;
                    try {
                        lsum = Math.addExact((int) lsum, (Integer) v);
                    } catch (ArithmeticException e) {
                        throw new ScriptError(RuntimeCode.OVERFLOW, "Sum");
                    }
                }
                case SUM_DOUBLE, SUM_DOUBLEN -> {
                    if (v != null) dsum += ((Number) v).doubleValue();
                }
                case AVG_INT, AVG_INTN -> {
                    if (v == null) return CONTINUE;
                    try {
                        lsum = Math.addExact(lsum, (long) (Integer) v);
                    } catch (ArithmeticException e) {
                        throw new ScriptError(RuntimeCode.OVERFLOW, "Average");
                    }
                    n++;
                }
                case AVG_DOUBLE, AVG_DOUBLEN -> {
                    if (v == null) return CONTINUE;
                    dsum += ((Number) v).doubleValue();
                    n++;
                }
                case MIN_INT, MIN_INTN, MAX_INT, MAX_INTN -> {
                    if (v == null) return CONTINUE;
                    int x = (Integer) v;
                    boolean min = agg == MIN_INT || agg == MIN_INTN;
                    if (!has || (min ? x < (Integer) best : x > (Integer) best)) best = x;
                    has = true;
                }
                case MIN_DOUBLE, MIN_DOUBLEN -> {
                    if (v == null) return CONTINUE;
                    double x = ((Number) v).doubleValue();
                    if (!has) {
                        has = true;
                        best = x;
                        if (Double.isNaN(x)) return x;
                    } else if (x < (Double) best) {
                        best = x;
                    } else if (Double.isNaN(x)) {
                        return x;
                    }
                }
                case MAX_DOUBLE, MAX_DOUBLEN -> {
                    // 先頭の NaN は飛ばす（全部 NaN なら最後の NaN）
                    if (v == null) return CONTINUE;
                    double x = ((Number) v).doubleValue();
                    if (!has) {
                        best = x;
                        if (Double.isNaN(x)) sawNaN = true;
                        else has = true;
                    } else if (x > (Double) best) {
                        best = x;
                    }
                }
                case MIN_REF, MAX_REF -> {
                    if (v == null) return CONTINUE;
                    int cmp = has ? compareKeys(v, best) : 0;
                    if (!has || (agg == MIN_REF ? cmp < 0 : cmp > 0)) best = v;
                    has = true;
                }
                case MIN_VAL, MAX_VAL -> {
                    int cmp = has ? compareKeys(v, best) : 0;
                    if (!has || (agg == MIN_VAL ? cmp < 0 : cmp > 0)) best = v;
                    has = true;
                }
                default -> throw new IllegalStateException("aggregate " + agg);
            }
            return CONTINUE;
        }

        private Object aggregateResult() {
            return switch (agg) {
                case SUM_INT, SUM_INTN -> (int) lsum;
                case SUM_DOUBLE, SUM_DOUBLEN -> dsum;
                case AVG_INT -> {
                    if (n == 0) throw new ScriptError(RuntimeCode.NO_ELEMENTS);
                    yield (double) lsum / n;
                }
                case AVG_INTN -> n == 0 ? null : (Object) ((double) lsum / n);
                case AVG_DOUBLE -> {
                    if (n == 0) throw new ScriptError(RuntimeCode.NO_ELEMENTS);
                    yield dsum / n;
                }
                case AVG_DOUBLEN -> n == 0 ? null : (Object) (dsum / n);
                case MIN_INT, MAX_INT, MIN_DOUBLE, MIN_VAL, MAX_VAL -> {
                    if (!has) throw new ScriptError(RuntimeCode.NO_ELEMENTS);
                    yield best;
                }
                case MAX_DOUBLE -> {
                    if (!has && !sawNaN) throw new ScriptError(RuntimeCode.NO_ELEMENTS);
                    yield best;
                }
                case MAX_DOUBLEN -> has || sawNaN ? best : null;
                default -> has ? best : null;
            };
        }
    }

    /**
     * 後ろから読む。span（配列・List の {@code TryGetLast}）は版が変われば誤り、条件が通った後で要素を読み直す。
     * 添字（{@code IList<T>} の {@code Last(pred)}）は版を見ず、範囲外は誤り、読んだ要素を返す。
     */
    static final class Backward extends Co {
        Object list;
        Object[] preds;
        Object[] sels;
        boolean span;
        int version;
        int i;
        boolean started;
        int phase;
        int stage;
        Object item;

        Backward() {
        }

        Backward(Object list, Object[] preds, Object[] sels, boolean span) {
            this.list = list;
            this.preds = preds;
            this.sels = sels;
            this.span = span;
        }

        private Object read(int at) {
            if (list instanceof ScriptArray a) {
                if (span) {
                    if (a.version != version) throw modified();
                    return a.items.get(at);
                }
                if (at >= a.items.size()) throw outOfRange(at, a.items.size());
                return a.items.get(at);
            }
            return ((ListSkipTakeSeq) list).listGet(at);
        }

        Object run(Ctx c) {
            if (!started) {
                started = true;
                if (list instanceof ScriptArray a) {
                    version = a.version;
                    i = a.items.size() - 1;
                } else {
                    i = ((ListSkipTakeSeq) list).listCount() - 1;
                }
            }
            while (true) {
                if (phase == 0) {
                    if (i < 0) return NONE;
                    item = read(i);
                    stage = 0;
                    phase = 1;
                }
                if (phase == 1) {
                    boolean rejected = false;
                    while (stage < preds.length) {
                        Object r = call(c, preds[stage], item);
                        if (r == PENDING) return PENDING;
                        if (!Boolean.TRUE.equals(r)) {
                            rejected = true;
                            break;
                        }
                        stage++;
                    }
                    if (rejected) {
                        i--;
                        phase = 0;
                        item = null;
                        continue;
                    }
                    if (span) item = read(i);
                    stage = 0;
                    phase = 2;
                }
                while (stage < sels.length) {
                    Object r = call(c, sels[stage], item);
                    if (r == PENDING) return PENDING;
                    item = r;
                    stage++;
                }
                return item;
            }
        }
    }

    /** 値（または処理の結果）に選ぶ関数を順に呼ぶ。見つからない（{@link #NONE}）ならそのまま。 */
    static final class ApplyCo extends Co {
        Co inner;
        Object value;
        Object[] sels;
        int stage;
        boolean ready;

        ApplyCo() {
        }

        ApplyCo(Object value, Object[] sels) {
            this.value = value;
            this.sels = sels;
            this.ready = true;
        }

        ApplyCo(Co inner, Object[] sels) {
            this.inner = inner;
            this.sels = sels;
        }

        Object run(Ctx c) {
            if (!ready) {
                Object r = inner.run(c);
                if (r == PENDING) return PENDING;
                if (r == NONE) return NONE;
                inner = null;
                value = r;
                ready = true;
            }
            while (stage < sels.length) {
                Object r = call(c, sels[stage], value);
                if (r == PENDING) return PENDING;
                value = r;
                stage++;
            }
            return value;
        }
    }

    /** 結果の後始末（見つからないときの誤り・既定値、数の調整、並びの逆転など）。 */
    static final class Post extends Co {
        static final int OR_THROW = 0, OR_THROW_MATCH = 1, OR_DEFAULT = 2, FOUND = 3, REVERSE = 4, SUB_MIN = 5,
                RANGE_COUNT = 6, PICK_REVERSED = 7, OR_THROW_SINGLE = 8, TO_QUEUE = 9, TO_STACK = 10;

        Co inner;
        int kind;
        int a;
        int b;
        Object arg;

        Post() {
        }

        Post(Co inner, int kind, int a, int b) {
            this.inner = inner;
            this.kind = kind;
            this.a = a;
            this.b = b;
        }

        static Post orDefault(Co inner, Object value) {
            Post p = new Post(inner, OR_DEFAULT, 0, 0);
            p.arg = value;
            return p;
        }

        Object run(Ctx c) {
            Object r = inner.run(c);
            if (r == PENDING) return PENDING;
            return switch (kind) {
                case OR_THROW -> {
                    if (r == NONE) throw new ScriptError(RuntimeCode.NO_ELEMENTS);
                    yield r;
                }
                case OR_THROW_MATCH -> {
                    if (r == NONE) throw new ScriptError(RuntimeCode.NO_MATCH);
                    yield r;
                }
                case OR_DEFAULT -> r == NONE ? arg : r;
                case FOUND -> r != NONE;
                case REVERSE -> {
                    ScriptArray list = (ScriptArray) r;
                    java.util.Collections.reverse(list.items);
                    yield list;
                }
                case SUB_MIN -> Math.max((Integer) r - a, 0);
                case RANGE_COUNT -> rangeCount((Integer) r, a, b);
                case PICK_REVERSED -> {
                    List<Object> items = ((ScriptArray) r).items;
                    yield a < items.size() ? items.get(items.size() - a - 1) : NONE;
                }
                case TO_QUEUE, TO_STACK -> {
                    ScriptColl coll = new ScriptColl(kind == TO_QUEUE ? com.nishiyu.lunex.script.lang.types.Type.Coll.Kind.QUEUE
                            : com.nishiyu.lunex.script.lang.types.Type.Coll.Kind.STACK);
                    coll.items.addAll(((ScriptArray) r).items);
                    yield coll;
                }
                default -> throw new IllegalStateException("post " + kind);
            };
        }
    }

    /** {@code TryGetSingle}（列挙子で 2 つ目があるかを見る）。 */
    static final class SingleCo extends Co {
        En src;
        int phase;
        Object first;

        SingleCo() {
        }

        SingleCo(En src) {
            this.src = src;
        }

        Object run(Ctx c) {
            if (phase == 0) {
                Object r = src.run(c);
                if (r == PENDING) return PENDING;
                if (r != Boolean.TRUE) return NONE;
                first = src.current;
                phase = 1;
            }
            Object r = src.run(c);
            if (r == PENDING) return PENDING;
            if (r != Boolean.TRUE) return first;
            throw new ScriptError(RuntimeCode.MORE_THAN_ONE);
        }
    }

    /**
     * {@code CachingComparer}（ThenBy があれば {@code CachingComparerWithChild} をつないだもの）で最小・最大を探す。
     * OrderBy の First・Last・{@code Last(pred)} と SkipTake の Last。鍵は比べるたびに求め、同じなら次の段へ進む。
     */
    static final class CachingScan extends Co {
        static final int FIRST = 0, LAST = 1, LAST_PRED = 2;
        private static final int S_START = 0, S_PRED0 = 1, S_SET = 2, S_NEXT = 3, S_PRED = 4, S_CMP = 5, S_CHILD = 6;

        En src;
        Object[] keys;
        int[] desc;
        int mode;
        Object pred;
        Object[] lastKeys;
        Object value;
        int phase;
        Object x;
        int level;
        int cmp;

        CachingScan() {
        }

        CachingScan(En src, Object[] keys, int[] desc, int mode, Object pred) {
            this.src = src;
            this.keys = keys;
            this.desc = desc;
            this.mode = mode;
            this.pred = pred;
            this.lastKeys = new Object[keys.length];
        }

        Object run(Ctx c) {
            while (true) {
                switch (phase) {
                    case S_START -> {
                        Object r = src.run(c);
                        if (r == PENDING) return PENDING;
                        if (r != Boolean.TRUE) return NONE;
                        value = src.current;
                        if (mode == LAST_PRED) {
                            phase = S_PRED0;
                        } else {
                            level = 0;
                            phase = S_SET;
                        }
                    }
                    case S_PRED0 -> {
                        // do { value = 次 } while (!pred(value))
                        Object r = call(c, pred, value);
                        if (r == PENDING) return PENDING;
                        if (Boolean.TRUE.equals(r)) {
                            level = 0;
                            phase = S_SET;
                        } else {
                            phase = S_START;
                        }
                    }
                    case S_SET -> {
                        // SetElement(value): 段ごとに鍵を求める
                        while (level < keys.length) {
                            Object r = call(c, keys[level], value);
                            if (r == PENDING) return PENDING;
                            lastKeys[level++] = r;
                        }
                        phase = S_NEXT;
                    }
                    case S_NEXT -> {
                        Object r = src.run(c);
                        if (r == PENDING) return PENDING;
                        if (r != Boolean.TRUE) return value;
                        x = src.current;
                        level = 0;
                        phase = mode == LAST_PRED ? S_PRED : S_CMP;
                    }
                    case S_PRED -> {
                        Object r = call(c, pred, x);
                        if (r == PENDING) return PENDING;
                        if (Boolean.TRUE.equals(r)) {
                            level = 0;
                            phase = S_CMP;
                        } else {
                            x = null;
                            phase = S_NEXT;
                        }
                    }
                    case S_CMP -> {
                        // Compare(x, cacheLower)
                        Object r = call(c, keys[level], x);
                        if (r == PENDING) return PENDING;
                        int k = desc[level] != 0 ? compareKeys(lastKeys[level], r) : compareKeys(r, lastKeys[level]);
                        if (k == 0 && level < keys.length - 1) {
                            level++;
                            continue;
                        }
                        cmp = k;
                        boolean cacheLower = mode == FIRST;
                        if (cacheLower == (k < 0)) {
                            lastKeys[level] = r;
                            level++;
                            phase = S_CHILD;
                        } else {
                            phase = -1;
                        }
                    }
                    case S_CHILD -> {
                        // 子の SetElement（下の段の鍵を求め直す）
                        while (level < keys.length) {
                            Object r = call(c, keys[level], x);
                            if (r == PENDING) return PENDING;
                            lastKeys[level++] = r;
                        }
                        phase = -1;
                    }
                    default -> {
                        boolean take = mode == FIRST ? cmp < 0 : cmp >= 0;
                        if (take) value = x;
                        x = null;
                        phase = S_NEXT;
                    }
                }
            }
        }
    }

    /** {@code EnumerableSorter.ComputeKeys}（段ごとに全部の要素の鍵を求める。結果は段 × 要素の並び）。 */
    static final class KeysCo extends Co {
        Object[] fns;
        Object[] buffer;
        Object[] keys;
        int level;
        int i;

        KeysCo() {
        }

        KeysCo(Object[] fns, Object[] buffer) {
            this.fns = fns;
            this.buffer = buffer;
            this.keys = new Object[fns.length * buffer.length];
        }

        Object run(Ctx c) {
            int n = buffer.length;
            while (level < fns.length) {
                while (i < n) {
                    Object r = call(c, fns[level], buffer[i]);
                    if (r == PENDING) return PENDING;
                    keys[level * n + i] = r;
                    i++;
                }
                i = 0;
                level++;
            }
            return keys;
        }
    }

    /** OrderBy の ToList・{@code ToList(min, max)}・{@code ElementAt}・{@code TryGetLast(min, max)}。 */
    static final class OrderedOp extends Co {
        static final int TO_LIST = 0, TO_LIST_RANGE = 1, ELEMENT_AT = 2, LAST_RANGE = 3;

        OrderedSeq q;
        int kind;
        int min;
        int max;
        int phase;
        Co sub;
        Object[] buffer;
        int maxIdx;

        OrderedOp() {
        }

        OrderedOp(OrderedSeq q, int kind, int min, int max) {
            this.q = q;
            this.kind = kind;
            this.min = min;
            this.max = max;
        }

        Object run(Ctx c) {
            while (true) {
                if (phase == 0) {
                    if (sub == null) sub = toListOf(q.source);
                    Object r = sub.run(c);
                    if (r == PENDING) return PENDING;
                    buffer = ((ScriptArray) r).items.toArray();
                    sub = null;
                    int len = buffer.length;
                    switch (kind) {
                        case TO_LIST -> {
                            if (len <= 1) return new ScriptArray(Arrays.asList(buffer));
                            maxIdx = len - 1;
                            min = 0;
                        }
                        case TO_LIST_RANGE -> {
                            if (len <= min) return new ScriptArray();
                            maxIdx = len <= max ? len - 1 : max;
                        }
                        case ELEMENT_AT -> {
                            if (min >= len) return NONE;
                            maxIdx = min;
                        }
                        default -> {
                            // TryGetLast(min, max)
                            if (min >= len) return NONE;
                            if (max < len - 1) {
                                maxIdx = max;
                                min = max;
                            } else {
                                sub = new CachingScan(new ArrEn(buffer), q.keys, q.desc, CachingScan.LAST, null);
                                phase = 2;
                                continue;
                            }
                        }
                    }
                    sub = new KeysCo(q.keys, buffer);
                    phase = 1;
                }
                if (phase == 1) {
                    Object r = sub.run(c);
                    if (r == PENDING) return PENDING;
                    sub = null;
                    int[] map = sortedMap((Object[]) r, q.desc, buffer.length, c);
                    if (kind == ELEMENT_AT || kind == LAST_RANGE || min == maxIdx && kind == TO_LIST_RANGE) {
                        Object e = buffer[map[min]];
                        return kind == TO_LIST_RANGE ? new ScriptArray(List.of(e)) : e;
                    }
                    List<Object> out = new ArrayList<>(maxIdx - min + 1);
                    for (int i = min; i <= maxIdx; i++) out.add(buffer[map[i]]);
                    return new ScriptArray(out);
                }
                Object r = sub.run(c);
                if (r == PENDING) return PENDING;
                return r;
            }
        }
    }

    // ==================================================================
    // Enumerable の静的なメソッド（受け手の種類で分ける。.NET の型の判定と同じ順）
    // ==================================================================

    static En enumOf(Object src) {
        return switch (src) {
            case ScriptArray a -> new ListEn(a);
            case ScriptView w -> new ViewEn(w);
            case ScriptColl c -> new CollEn(c);
            case Seq q -> q.enumerator();
            case null -> throw ScriptError.argumentNull("source");
            default -> throw new ScriptError(RuntimeCode.JSON_TYPE, "IEnumerable", "IEnumerable", Interpreter.describe(src));
        };
    }

    /** {@code ToArray}・{@code ToList}（配列・List・Keys は写し、並びは並びの ToList）。 */
    static Co toListOf(Object src) {
        return switch (src) {
            case ScriptArray a -> new Const(new ScriptArray(a.items));
            case ScriptView w -> new Const(new ScriptArray(w.items()));
            case ScriptColl c -> new Const(new ScriptArray(c.toList()));
            case Seq q -> q.toList();
            default -> throw notSequence(src);
        };
    }

    /** {@code Count()}（ICollection は数、並びは GetCount）。 */
    static Co countOf(Object src) {
        return switch (src) {
            case ScriptArray a -> new Const(a.items.size());
            case ScriptView w -> new Const(w.source.entries.size());
            case ScriptColl c -> new Const(c.size());
            case Seq q -> q.count();
            default -> throw notSequence(src);
        };
    }

    /** {@code TryGetNonEnumeratedCount}（分からなければ -1）。 */
    static int nonEnumeratedCount(Object src) {
        return switch (src) {
            case ScriptArray a -> a.items.size();
            case ScriptView w -> w.source.entries.size();
            case ScriptColl c -> c.size();
            case Seq q -> q.cheapCount();
            default -> throw notSequence(src);
        };
    }

    static int sizeOf(Object collection) {
        return sizeOfSequence(collection);
    }

    static Co firstOf(Object src) {
        return switch (src) {
            case Seq q -> q.first();
            case ScriptArray a -> a.items.isEmpty() ? none() : new Const(a.items.get(0));
            default -> new Scan(enumOf(src), NO_FNS, NO_FNS, Scan.FIRST);
        };
    }

    static Co lastOf(Object src) {
        return switch (src) {
            case Seq q -> q.last();
            case ScriptArray a -> a.items.isEmpty() ? none() : new Const(a.items.get(a.items.size() - 1));
            default -> new Scan(enumOf(src), NO_FNS, NO_FNS, Scan.LAST);
        };
    }

    /** {@code Contains}（ICollection は自分の Contains、並びは並びの Contains）。 */
    static Co containsOf(Object src, Object value) {
        return switch (src) {
            case ScriptArray a -> new Const(a.indexOf(value) >= 0);
            case ScriptView w -> {
                if (w.kind == ScriptView.Kind.PAIRS) {
                    // Dictionary の ICollection<KeyValuePair<K, V>>.Contains は、鍵で引いて値を比べる
                    ScriptTuple p = (ScriptTuple) value;
                    Object k = p.items[0];
                    if (k == null) throw ScriptError.argumentNull("key");
                    k = ScriptSeqs.key(k);
                    yield new Const(w.source.entries.containsKey(k) && ScriptSeqs.itemEquals(w.source.entries.get(k), p.items[1]));
                }
                if (w.kind == ScriptView.Kind.KEYS) {
                    if (value == null) throw ScriptError.argumentNull("key");
                    yield new Const(w.source.entries.containsKey(ScriptSeqs.key(value)));
                }
                for (Object x : w.source.entries.values()) if (ScriptSeqs.itemEquals(x, value)) yield new Const(true);
                yield new Const(false);
            }
            case ScriptColl c -> new Const(c.contains(value));
            case Seq q -> q.contains(value);
            default -> throw notSequence(src);
        };
    }

    static Object where(Object src, Object predicate) {
        requireFunction(predicate, "predicate");
        if (src instanceof Seq q) return q.where(predicate);
        requireSequence(src);
        return new WhereSeq(src, new Object[]{predicate});
    }

    static Object select(Object src, Object selector) {
        requireFunction(selector, "selector");
        if (src instanceof Seq q) return q.select(selector);
        requireSequence(src);
        return new SelectSeq(src, new Object[]{selector});
    }

    static Object skip(Object src, int count) {
        requireSequence(src);
        if (count <= 0) {
            if (src instanceof Seq) return src;
            count = 0;
        } else if (src instanceof Seq q) {
            Seq s = q.skip(count);
            return s == null ? new ScriptArray() : s;
        }
        if (src instanceof ScriptArray a) return new ListSkipTakeSeq(a, count, MAX);
        return new SkipTakeSeq(src, count, -1);
    }

    static Object take(Object src, int count) {
        requireSequence(src);
        if (count <= 0) return new ScriptArray();
        if (src instanceof Seq q) {
            Seq s = q.take(count);
            return s == null ? new ScriptArray() : s;
        }
        if (src instanceof ScriptArray a) return new ListSkipTakeSeq(a, 0, count - 1);
        return new SkipTakeSeq(src, 0, count - 1);
    }

    /** {@code Any()}。 */
    static Co anyOf(Object src) {
        if (src instanceof ListSkipTakeSeq l) return new Const(l.listCount() != 0);
        if (src instanceof Seq q) {
            int n = q.cheapCount();
            if (n >= 0) return new Const(n != 0);
            return new Post(q.first(), Post.FOUND, 0, 0);
        }
        return new Const(sizeOfSequence(src) != 0);
    }

    private static int sizeOfSequence(Object src) {
        return switch (src) {
            case ScriptArray a -> a.items.size();
            case ScriptView w -> w.source.entries.size();
            case ScriptColl c -> c.size();
            default -> throw notSequence(src);
        };
    }

    /** {@code Last(pred)}（OrderBy は鍵で、IList は後ろから添字で、ほかは前から）。 */
    static Co lastWhere(Object src, Object predicate) {
        requireFunction(predicate, "predicate");
        if (src instanceof OrderedSeq o) return new CachingScan(enumOf(o.source), o.keys, o.desc, CachingScan.LAST_PRED, predicate);
        if (src instanceof ScriptArray || src instanceof ListSkipTakeSeq) return new Backward(src, new Object[]{predicate}, NO_FNS, false);
        return new Scan(enumOf(src), new Object[]{predicate}, NO_FNS, Scan.LAST);
    }

    /** {@code TryGetSingle()}。 */
    static Co singleOf(Object src) {
        if (src instanceof ScriptArray a) return singleOfList(a.items.size(), a.items.isEmpty() ? null : a.items.get(0));
        if (src instanceof ListSkipTakeSeq l) {
            int n = l.listCount();
            return singleOfList(n, n == 1 ? l.listGet(0) : null);
        }
        return new SingleCo(enumOf(src));
    }

    private static Co singleOfList(int count, Object first) {
        if (count == 0) return none();
        if (count == 1) return new Const(first);
        throw new ScriptError(RuntimeCode.MORE_THAN_ONE);
    }

    /** {@code ToDictionary}（数が 0 と分かれば読まない）。 */
    static Co toDictionary(Object src, Object keySelector, Object elementSelector) {
        requireFunction(keySelector, "keySelector");
        if (nonEnumeratedCount(src) == 0) return new Const(new ScriptMap());
        Scan s = new Scan(enumOf(src), NO_FNS, NO_FNS, Scan.TO_DICT);
        s.arg = keySelector;
        s.arg2 = elementSelector;
        return s;
    }

    /** {@code string.Join(separator, 並び)}（並びは列挙して要素ごとに文字にする）。 */
    static Co join(String separator, Seq values) {
        Scan s = new Scan(values.enumerator(), NO_FNS, NO_FNS, Scan.JOIN);
        s.arg = separator == null ? "" : separator;
        return s;
    }

    /** 並びを List に足す（{@code List<T>.AddRange}・{@code new List<T>(並び)}。ICollection でない並びは 1 つずつ Add）。 */
    static Co addAll(Object target, Seq values, boolean returnTarget) {
        Scan s = new Scan(values.enumerator(), NO_FNS, NO_FNS, Scan.ADD_TO);
        s.arg = target;
        s.index = returnTarget ? 1 : 0;
        return s;
    }

    /** {@code s.ExceptWith(並び)}: 読んだ要素を 1 つずつ消す。 */
    static Co removeAll(ScriptColl target, Seq values) {
        Scan s = new Scan(values.enumerator(), NO_FNS, NO_FNS, Scan.REMOVE_FROM);
        s.arg = target;
        return s;
    }

    /** {@code s.IntersectWith(並び)}: 読んだ要素の場所に印を付け、最後に印のない場所を消す。 */
    static Co intersect(ScriptColl target, Seq values) {
        Scan s = new Scan(values.enumerator(), NO_FNS, NO_FNS, Scan.MARK_IN);
        s.arg = target;
        s.index = target.places();
        s.marks = new int[(s.index >> 5) + 1];
        return s;
    }

    /** {@code new Queue<T>(並び)}・{@code new Stack<T>(並び)}（.NET は列挙子で読み終えてから入れる）。 */
    static Co newColl(Seq values, boolean queue) {
        return new Post(new Scan(values.enumerator(), NO_FNS, NO_FNS, Scan.COLLECT), queue ? Post.TO_QUEUE : Post.TO_STACK, 0, 0);
    }

    /** 集計の種類（コンパイラーが名前の後ろに付けた型の印から）。 */
    static int aggregateKind(String method, String type) {
        int base = switch (method) {
            case "Sum" -> 0;
            case "Average" -> 4;
            case "Min" -> 8;
            case "Max" -> 14;
            default -> throw new IllegalArgumentException(method);
        };
        int offset = switch (type) {
            case "int" -> 0;
            case "int?" -> 1;
            case "double" -> 2;
            case "double?" -> 3;
            case "ref" -> 4;
            case "val" -> 5;
            default -> throw new ScriptError(RuntimeCode.MISSING_NATIVE, method + "$" + type);
        };
        if (offset > 3 && base < 8) throw new ScriptError(RuntimeCode.MISSING_NATIVE, method + "$" + type);
        return base + offset;
    }

    // ==================================================================
    // 補助
    // ==================================================================

    static boolean isSequence(Object v) {
        return v instanceof ScriptArray || v instanceof ScriptView || v instanceof ScriptColl || v instanceof Seq;
    }

    private static void requireSequence(Object src) {
        if (!isSequence(src)) throw notSequence(src);
    }

    static void requireFunction(Object fn, String what) {
        if (fn == null) throw ScriptError.argumentNull(what);
    }

    private static ScriptError notSequence(Object src) {
        if (src == null) return ScriptError.argumentNull("source");
        return new ScriptError(RuntimeCode.JSON_TYPE, "IEnumerable", "IEnumerable", Interpreter.describe(src));
    }

    static ScriptError modified() {
        return new ScriptError(RuntimeCode.COLLECTION_MODIFIED);
    }

    static ScriptError outOfRange(int index, int length) {
        return new ScriptError(RuntimeCode.INDEX_OUT_OF_RANGE, index, length).as("ArgumentOutOfRangeException"); // List の添字と同じ
    }

    static Object[] plus(Object[] a, Object x) {
        Object[] r = Arrays.copyOf(a, a.length + 1);
        r[a.length] = x;
        return r;
    }

    static int adjustedCount(int min, int max, int sourceCount) {
        if (sourceCount <= min) return 0;
        return Math.min(sourceCount - 1, max) - min + 1;
    }

    /** {@code OrderedIterator.GetCount(minIdx, maxIdx, onlyIfCheap)} の調整。 */
    static int rangeCount(int count, int min, int max) {
        if (count <= 0) return count;
        if (count <= min) return 0;
        return (count <= max ? count : max + 1) - min;
    }

    /** 並べた順（段ごとに鍵を比べ、全部同じなら元の順。C# の OrderBy は安定）。 */
    static int[] sortedMap(Object[] keys, int[] desc, int n, Ctx c) {
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        int levels = desc.length;
        Arrays.sort(idx, (x, y) -> {
            for (int l = 0; l < levels; l++) {
                int k = compareKeys(keys[l * n + x], keys[l * n + y]);
                if (k != 0) return (desc[l] != 0) != (k > 0) ? 1 : -1;
            }
            return x - y;
        });
        c.charge((long) n * Math.max(1, 32 - Integer.numberOfLeadingZeros(n)) / 16);
        int[] map = new int[n];
        for (int i = 0; i < n; i++) map[i] = idx[i];
        return map;
    }

    /**
     * 鍵の比較（.NET の {@code Comparer<T>.Default}）。null は一番小さい。double は {@code CompareTo}（NaN が一番小さく、
     * -0.0 と 0.0 は同じ）。文字列は序数（.NET の InvariantGlobalization と同じ UTF-16 の順）。bool は false が先、enum は値の順。
     */
    static int compareKeys(Object a, Object b) {
        if (a == b) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        if (a instanceof Integer x && b instanceof Integer y) return Integer.compare(x, y);
        if (a instanceof Number x && b instanceof Number y) {
            double p = x.doubleValue();
            double q = y.doubleValue();
            if (p < q) return -1;
            if (p > q) return 1;
            if (p == q) return 0;
            if (Double.isNaN(p)) return Double.isNaN(q) ? 0 : -1;
            return 1;
        }
        if (a instanceof Character x && b instanceof Character y) return Character.compare(x, y);
        if (a instanceof String x && b instanceof String y) return Integer.signum(x.compareTo(y));
        if (a instanceof Boolean x && b instanceof Boolean y) return Boolean.compare(x, y);
        if (a instanceof EnumValue x && b instanceof EnumValue y) return Integer.compare(x.value(), y.value());
        // タプルは要素を前から順に比べる（.NET の ValueTuple の CompareTo。PC-6e）
        if (a instanceof ScriptTuple x && b instanceof ScriptTuple y && !x.pair && !y.pair && x.items.length == y.items.length) {
            for (int i = 0; i < x.items.length; i++) {
                int c = compareKeys(x.items[i], y.items[i]);
                if (c != 0) return c;
            }
            return 0;
        }
        throw new ScriptError(RuntimeCode.HOST_ERROR, "Comparer", Values.typeName(a) + " and " + Values.typeName(b) + " cannot be compared");
    }

    /** {@link ScriptSeqs#itemEquals} と合う hash。 */
    static int hash(Object v) {
        return switch (v) {
            case null -> 0;
            case Integer i -> i;
            case Character c -> c;
            case Double d -> d == 0.0 ? 0 : d.isNaN() ? 1 : Double.hashCode(d);
            case String s -> s.hashCode();
            case Boolean b -> b ? 1231 : 1237;
            case EnumValue e -> e.type().name().hashCode() * 31 + e.value();
            case HostValue h -> h.hostId().hashCode();
            case ScriptMap m when m.record != null -> Records.hash(m);
            case ScriptTuple t -> t.hashCode();
            case Closure c -> System.identityHashCode(c.proto);
            case MethodRef m -> m.name().hashCode();
            case Namespace n -> n.name().hashCode();
            default -> System.identityHashCode(v);
        };
    }
}
