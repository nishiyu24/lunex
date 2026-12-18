package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.script.lang.run.ScriptArray;
import com.nishiyu.lunex.script.lang.run.ScriptMap;
import com.nishiyu.lunex.script.lang.run.Values;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI の {@code Node}・{@code Act} のスクリプトの値での形（PE-5）。
 * <p>
 * どちらもスクリプトの配列（{@link ScriptArray}）にする。個体ごとの値なので、ゲームの値（Java のオブジェクト）にはせず、
 * スクリプトの値にしておけば保存・復元（{@code Snapshot}）で条件・行動の関数ごとそのまま残る。型は {@code Node}・{@code Act} で
 * 隠してあるので、スクリプトから中身は見えない。メモリを小さくするため、項目名の付いたオブジェクトではなく位置で並べる。
 *
 * <pre>
 * Node: [種類, 引数（名前, 値, …）か null, 子の配列か null, 関数か null, 表示名か null]
 * Act : ["act", BT の行動の ID, 引数（名前, 値, …）, 対象（Entity・Pos・null）, 見つけたときの関数か null, 書き込みのキーの引数名か null]
 * </pre>
 */
public final class AiValues {

    private AiValues() {
    }

    static final int N_KIND = 0, N_PARAMS = 1, N_CHILDREN = 2, N_FN = 3, N_LABEL = 4;
    static final int A_SPEC = 1, A_PARAMS = 2, A_TARGET = 3, A_FOUND = 4, A_STORE = 5;
    private static final String ACT = "act";

    // ==========================================
    // 作る
    // ==========================================

    static ScriptArray node(String kind, Map<String, Object> params, List<Object> children, Object fn, String label) {
        List<Object> items = new ArrayList<>(5);
        items.add(kind);
        items.add(params.isEmpty() ? null : flatten(params));
        items.add(children.isEmpty() ? null : children);
        items.add(fn);
        items.add(label);
        return (ScriptArray) Values.fromJava(items);
    }

    /** 表示名を付けた写し（元の値は書き換えない。同じ Node を 2 か所で使ってもよい）。 */
    static ScriptArray withLabel(ScriptArray node, String label) {
        return node(kind(node), params(node), children(node), node.get(N_FN), label);
    }

    static ScriptArray act(String spec, Map<String, Object> params, Object target, Object found, String store) {
        return (ScriptArray) Values.fromJava(Arrays.asList(ACT, spec, flatten(params), target, found, store));
    }

    private static List<Object> flatten(Map<String, Object> params) {
        List<Object> out = new ArrayList<>(params.size() * 2);
        params.forEach((k, v) -> {
            out.add(k);
            out.add(v);
        });
        return out;
    }

    // ==========================================
    // 読む
    // ==========================================

    static boolean isNode(Object v) {
        return v instanceof ScriptArray a && a.size() == 5 && a.get(N_KIND) instanceof String;
    }

    static boolean isAct(Object v) {
        return v instanceof ScriptArray a && a.size() == 6 && ACT.equals(a.get(0));
    }

    static String kind(ScriptArray node) {
        return (String) node.get(N_KIND);
    }

    static Map<String, Object> params(ScriptArray v) {
        Object p = v.get(isAct(v) ? A_PARAMS : N_PARAMS);
        Map<String, Object> out = new LinkedHashMap<>();
        if (p instanceof ScriptArray a) for (int i = 0; i + 1 < a.size(); i += 2) out.put((String) a.get(i), a.get(i + 1));
        return out;
    }

    static List<Object> children(ScriptArray node) {
        Object c = node.get(N_CHILDREN);
        return c instanceof ScriptArray a ? a.toList() : List.of();
    }

    static Object fn(ScriptArray node) {
        return node.get(N_FN);
    }

    static String label(ScriptArray node) {
        Object l = node.get(N_LABEL);
        return l instanceof String s ? s : "";
    }

    // ==========================================
    // 位置（Pos = { int x; int y; int z; }）
    // ==========================================

    /** スクリプトの {@code Pos} を作る。 */
    public static ScriptMap pos(int x, int y, int z) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("x", x);
        m.put("y", y);
        m.put("z", z);
        return (ScriptMap) Values.fromJava(m);
    }

    /** {@code Pos} を {@code [x, y, z]} に読む（形が違えば null）。 */
    public static int[] posOf(Object v) {
        if (!(v instanceof ScriptMap m)) return null;
        if (!(m.get("x") instanceof Number x) || !(m.get("y") instanceof Number y) || !(m.get("z") instanceof Number z)) return null;
        return new int[]{x.intValue(), y.intValue(), z.intValue()};
    }

    /** 観測のキーに使う、値の安定した書き方。 */
    static String keyOf(Object v) {
        if (v instanceof EntityRef r) return "E" + r.hostId();
        int[] p = posOf(v);
        if (p != null) return "P" + p[0] + "," + p[1] + "," + p[2];
        if (v instanceof Double d) return "D" + Double.doubleToLongBits(d);
        return v == null ? "_" : v.getClass().getSimpleName().charAt(0) + String.valueOf(v);
    }
}
