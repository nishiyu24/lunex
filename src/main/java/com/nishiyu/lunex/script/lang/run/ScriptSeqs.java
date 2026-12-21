package com.nishiyu.lunex.script.lang.run;

import java.util.List;

/** 並び（配列・{@code List<T>}・{@code IEnumerable<T>}）の値を読む補助。 */
final class ScriptSeqs {

    private ScriptSeqs() {
    }

    /** 並びの今の中身（配列・List はそのもの、辞書の Keys・Values は写し）。 */
    static List<Object> items(Object seq) {
        return switch (seq) {
            case ScriptArray a -> a.items;
            case ScriptView v -> v.items();
            case ScriptColl c -> c.toList();
            case ScriptMap m when m.record == null -> ScriptView.pairs(m).items(); // Dictionary は KeyValuePair の並び（PC-6e）
            // 読む前の LINQ の並びは、関数を呼ばないと中身が決まらない（ここでは呼べない）。ToList() で List にしてから渡す
            case Linq.Seq q -> throw new ScriptError(RuntimeCode.JSON_TYPE, "IEnumerable", "List<T>", "IEnumerable (LINQ; call ToList() first)");
            case null -> throw ScriptError.argumentNull("IEnumerable");
            default -> throw new ScriptError(RuntimeCode.JSON_TYPE, "IEnumerable", "IEnumerable", Interpreter.describe(seq));
        };
    }

    /**
     * 要素の比較（C# の {@code EqualityComparer<T>.Default}）。数は同じ型どうしだけ等しくなりうる（{@code List<dynamic>} の 1 と 1.0 は違う）。
     * double は {@code Equals} と同じく NaN どうしを等しく、0.0 と -0.0 を等しくする。タプル・record は中を同じ規則で比べる。ほかは {@code ==} と同じ。
     */
    static boolean itemEquals(Object a, Object b) {
        if (a instanceof Double x && b instanceof Double y) return x.doubleValue() == y.doubleValue() || (x.isNaN() && y.isNaN());
        if (a instanceof Number && b instanceof Number) return a instanceof Integer && b instanceof Integer && a.equals(b);
        if (a instanceof Character != b instanceof Character) return false; // char と int は、変換しない限り別の型の値
        if (a instanceof ScriptTuple x && b instanceof ScriptTuple y) return Records.equal(x, y, new long[1]);
        return Values.equal(a, b);
    }

    /** 辞書の鍵（-0.0 は 0.0 にそろえる。C# の double の鍵は 0.0 と -0.0 を同じに扱う）。 */
    static Object key(Object k) {
        if (k instanceof Double d && d == 0.0) return 0.0;
        return k;
    }
}
