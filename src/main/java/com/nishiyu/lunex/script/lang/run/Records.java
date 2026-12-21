package com.nishiyu.lunex.script.lang.run;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * record の値の比較・文字・hash（PC-6d）。C# のコンパイラが record に作る {@code Equals}・{@code ToString}・{@code GetHashCode} に当たる。
 *
 * <p>プログラムの record は自分を項目に持てる（{@code record Node(int V, Node? Next)}）ので、深い鎖でも Java のスタックを使わないように
 * 反復で辿る。同じ値を何度も共有する形（{@code new Pair(p, p)} の繰り返し）で比べる数が指数にならないように、比べた組を覚える。
 */
final class Records {

    /**
     * 文字にする長さの上限。共有の多い形は短いプログラムで文字だけが指数に長くなるので、作っている途中で止める
     * （文字列の上限 {@link Limits#maxStringLength} より大きくしておく。普通の長さの超過は、作った後に実行器が調べる）。
     */
    static final int MAX_TEXT = 1 << 21;

    private Records() {
    }

    /** 比べている組。項目は宣言の順に {@code fields} で進める。 */
    private record Pair(ScriptMap a, ScriptMap b, Iterator<Map.Entry<Object, Object>> fields) {
        Pair(ScriptMap a, ScriptMap b) {
            this(a, b, a.entries.entrySet().iterator());
        }
    }

    /**
     * record の {@code ==}。同じ名前で、項目がすべて等しければ等しい。項目は .NET の {@code EqualityComparer<T>.Default} で比べる
     * （NaN どうしは等しい、dynamic の 1 と 1.0 は違う、配列・List は同じものかで比べる）。{@code compared[0]} に比べた record の数を足す。
     */
    static boolean equal(ScriptMap a, ScriptMap b, long[] compared) {
        Deque<Pair> stack = new ArrayDeque<>();
        IdentityHashMap<ScriptMap, ScriptMap> same = null;
        if (a == b) return true;
        if (!comparable(a, b)) return false;
        stack.push(new Pair(a, b));
        while (!stack.isEmpty()) {
            Pair p = stack.peek();
            if (!p.fields.hasNext()) {
                stack.pop();
                compared[0]++;
                continue;
            }
            Map.Entry<Object, Object> e = p.fields.next();
            Object x = e.getValue();
            Object y = p.b.entries.get(e.getKey());
            if (y == null && !p.b.entries.containsKey(e.getKey())) return false;
            if (!(x instanceof ScriptMap m && m.record != null && y instanceof ScriptMap n && n.record != null)) {
                if (!ScriptSeqs.itemEquals(x, y)) return false;
                continue;
            }
            if (m == n) continue;
            if (!comparable(m, n)) return false;
            // 違いが 1 つでもあれば全体が false なので、一度比べ始めた組は等しいとみなしてよい（同じ組の集まりにまとめる）
            if (same == null) same = new IdentityHashMap<>();
            ScriptMap rm = root(same, m);
            ScriptMap rn = root(same, n);
            if (rm == rn) continue;
            same.put(rm, rn);
            stack.push(new Pair(m, n));
        }
        return true;
    }

    private static boolean comparable(ScriptMap a, ScriptMap b) {
        return a.record.equals(b.record) && a.entries.size() == b.entries.size();
    }

    private static ScriptMap root(IdentityHashMap<ScriptMap, ScriptMap> same, ScriptMap m) {
        ScriptMap r = m;
        for (ScriptMap p = same.get(r); p != null; p = same.get(r)) r = p;
        // 道を縮める
        for (ScriptMap p = m; p != r; ) {
            ScriptMap next = same.put(p, r);
            p = next;
        }
        return r;
    }

    /**
     * record の文字（{@code Pos { X = 1, Y = 2, Z = 3 }}。項目の値は {@link Values#text} で、null は空の文字。項目がなければ {@code Pos { }}）。
     */
    static String text(ScriptMap m) {
        StringBuilder sb = new StringBuilder();
        Deque<Iterator<Map.Entry<Object, Object>>> stack = new ArrayDeque<>();
        open(sb, m, stack);
        boolean first = true;
        while (!stack.isEmpty()) {
            Iterator<Map.Entry<Object, Object>> fields = stack.peek();
            if (!fields.hasNext()) {
                stack.pop();
                sb.append(first ? "}" : " }");
                first = false;
                continue;
            }
            Map.Entry<Object, Object> e = fields.next();
            if (!first) sb.append(", ");
            sb.append(e.getKey()).append(" = ");
            if (e.getValue() instanceof ScriptMap r && r.record != null) {
                open(sb, r, stack);
                first = true;
            } else {
                sb.append(Values.text(e.getValue()));
                first = false;
            }
            if (sb.length() > MAX_TEXT) throw new ScriptError(RuntimeCode.STRING_TOO_LONG, MAX_TEXT);
        }
        return sb.toString();
    }

    private static void open(StringBuilder sb, ScriptMap m, Deque<Iterator<Map.Entry<Object, Object>>> stack) {
        sb.append(m.record).append(" { ");
        stack.push(m.entries.entrySet().iterator());
    }

    /** {@link #equal} と合う hash。項目に入った record は名前だけを使う（深い鎖を辿らない）。 */
    static int hash(ScriptMap m) {
        int h = m.record.hashCode();
        for (Object v : m.entries.values()) {
            h = h * 31 + (v instanceof ScriptMap r && r.record != null ? r.record.hashCode() : Linq.hash(v));
        }
        return h;
    }
}
