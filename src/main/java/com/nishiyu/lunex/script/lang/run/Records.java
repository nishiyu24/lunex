package com.nishiyu.lunex.script.lang.run;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;

/**
 * record の値の比較・文字・hash（PC-6d）。C# のコンパイラが record に作る {@code Equals}・{@code ToString}・{@code GetHashCode} に当たる。
 *
 * <p>プログラムの record は自分を項目に持てる（{@code record Node(int V, Node? Next)}）ので、深い鎖でも Java のスタックを使わないように
 * 反復で辿る。項目に入ったタプル（{@link ScriptTuple}。PC-6e）も同じ反復で辿る。同じ値を何度も共有する形（{@code new Pair(p, p)} の繰り返し）で比べる数が指数にならないように、比べた組を覚える。
 */
final class Records {

    /**
     * 文字にする長さの上限。共有の多い形は短いプログラムで文字だけが指数に長くなるので、作っている途中で止める
     * （文字列の上限 {@link Limits#maxStringLength} より大きくしておく。普通の長さの超過は、作った後に実行器が調べる）。
     */
    static final int MAX_TEXT = 1 << 21;

    private Records() {
    }

    /** 中を辿る値（record とタプル）か。 */
    private static boolean isNode(Object v) {
        return v instanceof ScriptTuple || (v instanceof ScriptMap m && m.record != null);
    }

    /** 値を順に読む（record は項目の宣言の順、タプルは要素の順）。 */
    private static Iterator<Object> values(Object node) {
        return node instanceof ScriptMap m ? m.entries.values().iterator() : java.util.Arrays.asList(((ScriptTuple) node).items).iterator();
    }

    /** 比べている組。 */
    private record Pair(Iterator<Object> a, Iterator<Object> b) {
        Pair(Object a, Object b) {
            this(values(a), values(b));
        }
    }

    /**
     * record の {@code ==} と、タプルの {@code Equals}（.NET の {@code ValueTuple<…>.Equals}）。同じ名前（同じ数の要素）で、項目がすべて等しければ
     * 等しい。項目は .NET の {@code EqualityComparer<T>.Default} で比べる（NaN どうしは等しい、dynamic の 1 と 1.0 は違う、配列・List は
     * 同じものかで比べる）。{@code compared[0]} に比べた組の数を足す。
     */
    static boolean equal(Object a, Object b, long[] compared) {
        if (a == b) return true;
        if (!comparable(a, b)) return false;
        Deque<Pair> stack = new ArrayDeque<>();
        IdentityHashMap<Object, Object> same = null;
        stack.push(new Pair(a, b));
        while (!stack.isEmpty()) {
            Pair p = stack.peek();
            if (!p.a.hasNext()) {
                stack.pop();
                compared[0]++;
                continue;
            }
            Object x = p.a.next();
            Object y = p.b.next();
            if (!isNode(x) || !isNode(y)) {
                if (!ScriptSeqs.itemEquals(x, y)) return false;
                continue;
            }
            if (x == y) continue;
            if (!comparable(x, y)) return false;
            // 違いが 1 つでもあれば全体が false なので、一度比べ始めた組は等しいとみなしてよい（同じ組の集まりにまとめる）
            if (same == null) same = new IdentityHashMap<>();
            Object rx = root(same, x);
            Object ry = root(same, y);
            if (rx == ry) continue;
            same.put(rx, ry);
            stack.push(new Pair(x, y));
        }
        return true;
    }

    private static boolean comparable(Object a, Object b) {
        if (a instanceof ScriptTuple x && b instanceof ScriptTuple y) return x.items.length == y.items.length && x.pair == y.pair;
        // record の項目は、同じ名前なら同じ順（宣言の順）に並ぶ
        return a instanceof ScriptMap x && b instanceof ScriptMap y && x.record.equals(y.record) && x.entries.size() == y.entries.size();
    }

    private static Object root(IdentityHashMap<Object, Object> same, Object m) {
        Object r = m;
        for (Object p = same.get(r); p != null; p = same.get(r)) r = p;
        // 道を縮める
        for (Object p = m; p != r; ) {
            Object next = same.put(p, r);
            p = next;
        }
        return r;
    }

    /** 文字にしている途中の値。{@code names} は record の項目の名前（タプルは null）。 */
    private static final class Open {
        final Iterator<?> names;
        final Iterator<Object> values;
        final String close;
        boolean first = true;

        Open(Object node) {
            names = node instanceof ScriptMap m ? m.entries.keySet().iterator() : null;
            values = Records.values(node);
            close = node instanceof ScriptTuple t ? (t.pair ? "]" : ")") : null;
        }
    }

    /**
     * record の文字（{@code Pos { X = 1, Y = 2, Z = 3 }}。項目の値は {@link Values#text} で、null は空の文字。項目がなければ {@code Pos { }}）、
     * タプルの文字（{@code (1, a)}）、{@code KeyValuePair} の文字（{@code [k, v]}）。
     */
    static String text(Object node) {
        StringBuilder sb = new StringBuilder();
        Deque<Open> stack = new ArrayDeque<>();
        open(sb, node, stack);
        while (!stack.isEmpty()) {
            Open o = stack.peek();
            if (!o.values.hasNext()) {
                stack.pop();
                sb.append(o.close != null ? o.close : o.first ? "}" : " }");
                continue;
            }
            Object v = o.values.next();
            if (!o.first) sb.append(", ");
            o.first = false;
            if (o.names != null) sb.append(o.names.next()).append(" = ");
            if (isNode(v)) open(sb, v, stack);
            else sb.append(Values.text(v));
            if (sb.length() > MAX_TEXT) throw new ScriptError(RuntimeCode.STRING_TOO_LONG, MAX_TEXT);
        }
        return sb.toString();
    }

    private static void open(StringBuilder sb, Object node, Deque<Open> stack) {
        if (node instanceof ScriptMap m) sb.append(com.nishiyu.lunex.script.lang.types.Type.simpleName(m.record)).append(" { ");
        else sb.append(((ScriptTuple) node).pair ? '[' : '(');
        stack.push(new Open(node));
    }

    /** {@link #equal} と合う hash。項目に入った record は名前だけを使う（深い鎖を辿らない）。 */
    static int hash(ScriptMap m) {
        int h = m.record.hashCode();
        for (Object v : m.entries.values()) h = h * 31 + fieldHash(v);
        return h;
    }

    static int fieldHash(Object v) {
        if (v instanceof ScriptMap r && r.record != null) return r.record.hashCode();
        return v instanceof ScriptTuple t ? t.shallowHash() : Linq.hash(v);
    }
}
