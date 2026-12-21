package com.nishiyu.lunex.script.lang.run;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 実行時の値の規約。
 *
 * <ul>
 *   <li>{@code int} は {@link Integer}、{@code double} は {@link Double}、{@code bool} は {@link Boolean}、{@code string} は {@link String}、
 *       {@code null} は Java の null</li>
 *   <li>配列と {@code List<T>} は {@link ScriptArray}、オブジェクト・{@code Dictionary}・dynamic のオブジェクトは {@link ScriptMap}、
 *       辞書の {@code Keys}・{@code Values} は {@link ScriptView}、関数は {@link Closure} か {@link MethodRef}、
 *       タプルと {@code KeyValuePair} は {@link ScriptTuple}（PC-6e）、{@code char} は {@link Character}、
 *       {@code HashSet<T>}・{@code Queue<T>}・{@code Stack<T>} は {@link ScriptColl}、{@code StringBuilder} は {@link ScriptBuilder}（PC-6h）、
 *       完了を待てる処理は {@link ScriptTask}、ゲームの値は {@link HostValue}、enum の値は {@link EnumValue}（PC-6a）</li>
 * </ul>
 */
public final class Values {

    /** 渡されなかった引数・値を入れる前の格納場所。スクリプトからは見えない。 */
    static final Object UNSET = new Object() {
        @Override
        public String toString() {
            return "<unset>";
        }
    };

    private static final int MAX_JSON_DEPTH = 128;

    private Values() {
    }

    // ==================================================================
    // 比較
    // ==================================================================

    /** {@code ==}。数は値で比べ（int と double も）、ゲームの値は識別子で、配列・オブジェクト・関数は同じものかで比べる。 */
    public static boolean equal(Object a, Object b) {
        return equal(a, b, a instanceof ScriptMap || a instanceof ScriptTuple ? new long[1] : null); // 数えるのは record とタプルだけ
    }

    /** {@link #equal(Object, Object)}。{@code compared[0]} に、中まで比べた record・タプルの数を足す（予算に使う）。 */
    static boolean equal(Object a, Object b, long[] compared) {
        // タプルの == は要素ごとの ==（C# と同じ。NaN を含めば同じ値でも等しくない）。入れ子の深さは型で決まる（上限あり）
        if (a instanceof ScriptTuple x && b instanceof ScriptTuple y) {
            compared[0]++;
            if (x.items.length != y.items.length) return false;
            for (int i = 0; i < x.items.length; i++) if (!equal(x.items[i], y.items[i], compared)) return false;
            return true;
        }
        // 同じ値の箱どうしでも NaN は等しくない（C# の double の ==）
        if (a == b) return !(a instanceof Double d && d.isNaN());
        if (a == null || b == null) return false;
        // char は char どうしのほか、int・double とも値で比べる（C# は int にしてから比べる。PC-6h）
        if (a instanceof Character x) return b instanceof Character y ? x.charValue() == y.charValue() : b instanceof Number n && n.doubleValue() == x;
        if (b instanceof Character y) return a instanceof Number n && n.doubleValue() == y;
        if (a instanceof Number x && b instanceof Number y) {
            if (x instanceof Integer && y instanceof Integer) return x.intValue() == y.intValue();
            return x.doubleValue() == y.doubleValue();
        }
        if (a instanceof String || a instanceof Boolean || a instanceof Namespace || a instanceof EnumValue) return a.equals(b);
        if (a instanceof HostValue x && b instanceof HostValue y) return x.hostId().equals(y.hostId());
        if (a instanceof MethodRef x && b instanceof MethodRef y) {
            return x.name().equals(y.name()) && (x.receiver() == y.receiver() || equal(x.receiver(), y.receiver()));
        }
        // ラムダは C# のデリゲートと同じく「メソッドと対象」で比べる: 同じ所で作り、同じ変数をとらえたものは等しい
        // （C# はとらえた変数の入れ物を対象にし、何もとらえないラムダは使い回す。Tick -= で外せるかに効く）
        if (a instanceof Closure x && b instanceof Closure y) {
            if (x.proto != y.proto || x.captures.length != y.captures.length) return false;
            for (int i = 0; i < x.captures.length; i++) if (x.captures[i] != y.captures[i]) return false;
            return true;
        }
        // record は同じ名前で、項目がすべて等しければ等しい（C# の record の Equals。配列の項目は参照で比べる）
        if (a instanceof ScriptMap x && b instanceof ScriptMap y && x.record != null && x.record.equals(y.record)) {
            return Records.equal(x, y, compared);
        }
        return false;
    }

    // ==================================================================
    // 表示
    // ==================================================================

    /** 型の名前（実行時の誤りの文言に使う）。 */
    public static String typeName(Object v) {
        return switch (v) {
            case null -> "null";
            case Integer i -> "int";
            case Double d -> "double";
            case Boolean b -> "bool";
            case String s -> "string";
            case Character c -> "char";
            case ScriptColl c -> c.kind.text();
            case ScriptBuilder b -> "StringBuilder";
            case ScriptArray a -> "array";
            case ScriptMap m -> m.record != null ? m.record : "object";
            case ScriptView w -> "IEnumerable";
            case Linq.Seq q -> "IEnumerable";
            case ScriptTuple t -> t.pair ? "KeyValuePair" : "tuple";
            case Closure c -> "function";
            case MethodRef m -> "function";
            case ScriptTask t -> "Task";
            case ScriptError e -> e.exceptionType();
            case HostValue h -> h.hostType();
            case Namespace n -> n.name();
            case EnumValue e -> e.type().name();
            default -> v.getClass().getSimpleName();
        };
    }

    /**
     * C# の文字への変換（文字列の連結・{@code $"…"}・{@code Console.WriteLine}・{@code ToString}・{@code string.Join}）。
     * PC-2 から C# と同じく、{@code bool} は {@code True}・{@code False}、{@code null} は空の文字。数は {@link #formatDouble}。
     * dynamic の配列・オブジェクトは JSON の文字（C# の型の名前ではない。静的な型の配列・List は文字にできない）。
     */
    public static String text(Object v) {
        return switch (v) {
            case null -> "";
            case Boolean b -> b ? "True" : "False";
            case ScriptMap m when m.record != null -> Records.text(m);
            case ScriptTuple t -> Records.text(t);
            default -> display(v);
        };
    }

    /** 誤りの文言とホストの表示に使う値の文字（{@code null} は {@code null}、bool は小文字）。 */
    public static String display(Object v) {
        return switch (v) {
            case null -> "null";
            case String s -> s;
            case Integer i -> i.toString();
            case Double d -> formatDouble(d);
            case Boolean b -> b ? "true" : "false";
            case EnumValue e -> e.text();
            case ScriptArray a -> displayContainer(a);
            case ScriptMap m when m.record != null -> Records.text(m);
            case ScriptTuple t -> Records.text(t);
            case ScriptMap m -> displayContainer(m);
            case ScriptView w -> displayContainer(w);
            case ScriptColl c -> displayContainer(c);
            case HostValue h -> h.hostType() + "(" + h.hostId() + ")";
            case Closure c -> c.toString();
            case MethodRef m -> "<function " + m.name() + ">";
            case ScriptTask t -> "<Task>";
            case ScriptError e -> e.exceptionType();
            case Namespace n -> n.name();
            default -> String.valueOf(v);
        };
    }

    private static String displayContainer(Object v) {
        try {
            return toJsonText(v);
        } catch (ScriptError e) {
            return v instanceof ScriptArray || v instanceof ScriptColl ? "[…]" : "{…}";
        }
    }

    /**
     * double の表示（.NET Core 3.0 以降の {@code double.ToString()} を InvariantCulture で書いたときと同じ: 往復できる最短の桁。
     * 整数なら小数点を付けない）。10^17 以上と 10^-4 未満は {@code 1E+17}・{@code 1E-05} の形（指数は 2 桁以上）。
     * 試験 {@code CSharpRunTest} で .NET 10 と比べる。
     * NaN と無限大は {@code NaN}・{@code Infinity}・{@code -Infinity}。
     */
    public static String formatDouble(double d) {
        if (Double.isNaN(d)) return "NaN";
        if (Double.isInfinite(d)) return d > 0 ? "Infinity" : "-Infinity";
        if (d == 0) return 1 / d < 0 ? "-0" : "0";
        String sign = d < 0 ? "-" : "";
        double abs = Math.abs(d);
        // Java の Double.toString は往復できる最短の桁だが、1 桁で足りるときも 2 桁にする（4.9E-324）。.NET は 1 桁（5E-324）
        BigDecimal bd = new BigDecimal(Double.toString(abs)).stripTrailingZeros();
        if (bd.precision() == 2) {
            BigDecimal one = new BigDecimal(abs).round(new java.math.MathContext(1, java.math.RoundingMode.HALF_EVEN));
            if (Double.parseDouble(one.toString()) == abs) bd = one.stripTrailingZeros();
        }
        int exp = bd.precision() - bd.scale() - 1;
        if (exp >= 17 || exp < -4) {
            String digits = bd.unscaledValue().toString();
            String mantissa = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
            int e = Math.abs(exp);
            return sign + mantissa + "E" + (exp < 0 ? "-" : "+") + (e < 10 ? "0" : "") + e;
        }
        return sign + bd.toPlainString();
    }

    // ==================================================================
    // JSON の文字
    // ==================================================================

    /** JSON の文字にする（{@code Json.Stringify}）。JSON にできない値・循環は {@link RuntimeCode#JSON_UNSUPPORTED}。 */
    public static String toJsonText(Object v) {
        StringBuilder sb = new StringBuilder();
        writeJson(sb, v, 0);
        return sb.toString();
    }

    private static void writeJson(StringBuilder sb, Object v, int depth) {
        if (depth > MAX_JSON_DEPTH) throw new ScriptError(RuntimeCode.JSON_UNSUPPORTED, "nesting deeper than " + MAX_JSON_DEPTH);
        switch (v) {
            case null -> sb.append("null");
            case Boolean b -> sb.append(b);
            case Integer i -> sb.append(i);
            case Double d -> {
                if (d.isNaN() || d.isInfinite()) throw new ScriptError(RuntimeCode.JSON_UNSUPPORTED, formatDouble(d));
                sb.append(formatDouble(d));
            }
            case String s -> quote(sb, s);
            case Character c -> quote(sb, c.toString()); // 1 文字の文字列（C# の JsonSerializer と同じ）
            case ScriptColl c -> writeJsonArray(sb, c.toList(), depth);
            case ScriptArray a -> writeJsonArray(sb, a.items, depth);
            case ScriptView w -> writeJsonArray(sb, w.items(), depth);
            // 読む前の LINQ の並びは関数を呼ばないと中身が決まらない（ToList() で List にする）
            case Linq.Seq q -> throw new ScriptError(RuntimeCode.JSON_UNSUPPORTED, "IEnumerable (LINQ; call ToList() first)");
            case ScriptMap m -> {
                sb.append('{');
                boolean first = true;
                for (Map.Entry<Object, Object> e : m.entries.entrySet()) {
                    if (!first) sb.append(',');
                    first = false;
                    quote(sb, display(e.getKey()));
                    sb.append(':');
                    writeJson(sb, e.getValue(), depth + 1);
                }
                sb.append('}');
            }
            // KeyValuePair は {"Key":…,"Value":…}（C# の JsonSerializer と同じ）。タプルは C# では {} になって中身が消えるので、誤りにする
            case ScriptTuple t when t.pair -> {
                sb.append("{\"Key\":");
                writeJson(sb, t.items[0], depth + 1);
                sb.append(",\"Value\":");
                writeJson(sb, t.items[1], depth + 1);
                sb.append('}');
            }
            default -> throw new ScriptError(RuntimeCode.JSON_UNSUPPORTED, typeName(v));
        }
    }

    private static void writeJsonArray(StringBuilder sb, List<Object> items, int depth) {
        sb.append('[');
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            writeJson(sb, items.get(i), depth + 1);
        }
        sb.append(']');
    }

    static void quote(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    // ==================================================================
    // Java の値との変換
    // ==================================================================

    /**
     * ホストが渡す不変の Java の値を、スクリプトの値にする（中身は写す）。
     * null・Boolean・Integer・Long（int の範囲外は double）・Double・Float・String・Map・List・{@link HostValue} と、既にスクリプトの値のもの。
     */
    public static Object fromJava(Object v) {
        return switch (v) {
            case null -> null;
            case Boolean b -> b;
            case Integer i -> i;
            case Long l -> l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE ? (Object) (int) (long) l : (Object) (double) l;
            case Short s -> (int) s;
            case Byte b -> (int) b;
            case Double d -> d;
            case Float f -> (double) f;
            case String s -> s;
            case Character c -> c;
            case ScriptColl c -> c;
            case ScriptBuilder b -> b;
            case HostValue h -> h;
            case EnumValue e -> e;
            case ScriptArray a -> a;
            case ScriptMap m -> m;
            case ScriptView w -> w;
            case ScriptTuple t -> t;
            case Closure c -> c;
            case MethodRef m -> m;
            case ScriptTask t -> t;
            case ScriptError e -> e;
            case Map<?, ?> map -> {
                ScriptMap out = new ScriptMap();
                for (Map.Entry<?, ?> e : map.entrySet()) out.entries.put(String.valueOf(e.getKey()), fromJava(e.getValue()));
                yield out;
            }
            case List<?> list -> {
                List<Object> items = new ArrayList<>(list.size());
                for (Object o : list) items.add(fromJava(o));
                yield new ScriptArray(items);
            }
            default -> throw new IllegalArgumentException("cannot pass " + v.getClass().getName() + " to a script");
        };
    }

    /**
     * record の値を作る（{@code record("Pos", Map.of("X", 1, "Y", 2, "Z", 3))}。項目は宣言の順に渡す）。ホストの関数の戻り値・
     * Task の結果・イベントの引数は宣言の型で名前が付くので、Map のまま返してもよい。宣言の型を通らない値（記憶に入れる値など）はこれで作る。
     */
    public static ScriptMap record(String name, Map<String, ?> fields) {
        ScriptMap m = (ScriptMap) fromJava(fields);
        m.record = name;
        return m;
    }

    /** 数を double として読む。 */
    static double toDouble(Object v) {
        return ((Number) v).doubleValue();
    }
}
