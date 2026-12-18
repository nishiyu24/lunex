package com.nishiyu.lunex.script.lang.types;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 言語の標準: どのホストでも使える名前（{@code console}・{@code JSON}・{@code Math}・{@code wait}）と、
 * 文字列・int・double・配列・{@code Map} の項目。名前は JS に合わせた camelCase（{@code length}・{@code push}・{@code map}）。{@code observe} の付いた関数は値を読むだけで、条件の中で呼べる。
 */
public final class StandardLibrary {

    private static final Type.TypeVar T = TypeResolver.freshVar("T");
    private static final Type.TypeVar K = TypeResolver.freshVar("K");
    private static final Type.TypeVar V = TypeResolver.freshVar("V");

    private static final Map<String, Type> STRING_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> INT_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> DOUBLE_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> ARRAY_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> MAP_MEMBERS = new LinkedHashMap<>();

    static {
        Declarations.Builder b = Declarations.builder();
        Map<String, Type> env = Map.of("T", T, "K", K, "V", V);

        STRING_MEMBERS.put("length", Types.INT);
        for (String[] m : new String[][]{
                {"includes", "observe bool (string search)"},
                {"startsWith", "observe bool (string search)"},
                {"endsWith", "observe bool (string search)"},
                {"indexOf", "observe int (string search)"},
                {"slice", "observe string (int start, int? end = null)"},
                {"toUpperCase", "observe string ()"},
                {"toLowerCase", "observe string ()"},
                {"trim", "observe string ()"},
                {"split", "observe string[] (string separator)"},
                {"replaceAll", "observe string (string search, string replacement)"},
                {"padStart", "observe string (int length, string fill = \" \")"},
        }) STRING_MEMBERS.put(m[0], b.parse(m[1], env));

        INT_MEMBERS.put("toString", b.parse("observe string ()", env));
        DOUBLE_MEMBERS.put("toFixed", b.parse("observe string (int digits)", env));
        DOUBLE_MEMBERS.put("toString", b.parse("observe string ()", env));

        ARRAY_MEMBERS.put("length", Types.INT);
        for (String[] m : new String[][]{
                {"push", "void (T item)"},
                {"pop", "T? ()"},
                {"map", "observe <U> U[] (Func<T, U> selector)"},
                {"filter", "observe T[] (Func<T, bool> predicate)"},
                {"find", "observe T? (Func<T, bool> predicate)"},
                {"some", "observe bool (Func<T, bool> predicate)"},
                {"every", "observe bool (Func<T, bool> predicate)"},
                {"forEach", "void (Action<T> action)"},
                {"indexOf", "observe int (T value)"},
                {"includes", "observe bool (T value)"},
                {"join", "observe string (string separator = \",\")"},
                {"slice", "observe T[] (int start = 0, int? end = null)"},
        }) ARRAY_MEMBERS.put(m[0], b.parse(m[1], env));

        MAP_MEMBERS.put("size", Types.INT);
        for (String[] m : new String[][]{
                {"get", "observe V? (K key)"},
                {"has", "observe bool (K key)"},
                {"set", "void (K key, V value)"},
                {"delete", "bool (K key)"},
                {"clear", "void ()"},
                {"keys", "observe K[] ()"},
                {"values", "observe V[] ()"},
        }) MAP_MEMBERS.put(m[0], b.parse(m[1], env));
    }

    private StandardLibrary() {
    }

    /** 標準の名前を宣言に入れる。 */
    static void install(Declarations.Builder b) {
        b.namespace("console");
        b.member("console", "log", "void (json value)");
        b.namespace("JSON");
        b.member("JSON", "parse", "observe json (string text)");
        b.member("JSON", "stringify", "observe string (json value)");
        b.namespace("Math");
        b.member("Math", "PI", "double");
        // int のまま計算するもの（C# の Math.Abs などと同じく int と double の両方）
        for (String f : new String[]{"abs", "sign"}) {
            b.member("Math", f, "observe int (int x)");
            b.member("Math", f, f.equals("sign") ? "observe int (double x)" : "observe double (double x)");
        }
        for (String f : new String[]{"min", "max"}) {
            b.member("Math", f, "observe int (int a, int b)");
            b.member("Math", f, "observe double (double a, double b)");
        }
        // 丸めは int を返す（JS の Math.floor に近い使い方。C# なら (int)Math.Floor(x)）
        for (String f : new String[]{"floor", "ceil", "round", "trunc"}) b.member("Math", f, "observe int (double x)");
        for (String f : new String[]{"sqrt", "sin", "cos", "tan"}) b.member("Math", f, "observe double (double x)");
        b.member("Math", "atan2", "observe double (double y, double x)");
        b.member("Math", "pow", "observe double (double x, double y)");
        // 乱数は条件の中で使えない（決定 §5.3: 条件は観測した値だけを読む）
        b.member("Math", "random", "double ()");
        b.member("Math", "randomInt", "int (int min, int max)");
        b.global("wait", "Task (int ticks)");
    }

    /** 組み込みの型の項目。なければ null。 */
    public static Type member(Type receiver, String name) {
        return switch (receiver) {
            case Type.Prim p when p == Types.STRING -> STRING_MEMBERS.get(name);
            case Type.StringLiteral s -> STRING_MEMBERS.get(name);
            case Type.Prim p when p == Types.INT -> INT_MEMBERS.get(name);
            case Type.Prim p when p == Types.DOUBLE -> DOUBLE_MEMBERS.get(name);
            case Type.Array a -> {
                Type t = ARRAY_MEMBERS.get(name);
                yield t == null ? null : Types.substitute(t, Map.of(T, a.element()));
            }
            case Type.MapOf m -> {
                Type t = MAP_MEMBERS.get(name);
                yield t == null ? null : Types.substitute(t, Map.of(K, m.key(), V, m.value()));
            }
            default -> null;
        };
    }

    /** 補完の候補に使う、組み込みの型の項目名。 */
    public static Set<String> memberNames(Type receiver) {
        return switch (receiver) {
            case Type.Prim p when p == Types.STRING -> STRING_MEMBERS.keySet();
            case Type.StringLiteral s -> STRING_MEMBERS.keySet();
            case Type.Prim p when p == Types.INT -> INT_MEMBERS.keySet();
            case Type.Prim p when p == Types.DOUBLE -> DOUBLE_MEMBERS.keySet();
            case Type.Array a -> ARRAY_MEMBERS.keySet();
            case Type.MapOf m -> MAP_MEMBERS.keySet();
            default -> Set.of();
        };
    }
}
