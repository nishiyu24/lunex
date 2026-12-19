package com.nishiyu.lunex.script.lang.types;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 言語の標準（PC-2 から C# の名前と型）。どのホストでも使える名前（{@code Console}・{@code Json}・{@code Math}・{@code Random}・
 * {@code Array}・{@code string}・{@code Wait}）と、文字列・数・bool・配列・{@code List<T>}・{@code IEnumerable<T>}・{@code Dictionary<K, V>} の項目。
 * {@code observe} の付いた関数は値を読むだけで、条件の中で呼べる。

 */
public final class StandardLibrary {

    private static final Type.TypeVar T = TypeResolver.freshVar("T");
    private static final Type.TypeVar K = TypeResolver.freshVar("K");
    private static final Type.TypeVar V = TypeResolver.freshVar("V");

    private static final Map<String, Type> STRING_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> INT_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> DOUBLE_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> BOOL_MEMBERS = new LinkedHashMap<>();
    /** enum の値の項目（PC-6a。{@code ToString} は項目の名前）。 */
    private static final Map<String, Type> ENUM_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> ARRAY_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> LIST_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> SEQ_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> MAP_MEMBERS = new LinkedHashMap<>();

    /** 旧名 → 新しい書き方（受け手の種類ごと）。 */
    /** {@code 入れ物.旧名} → 新しい書き方。 */
    /** 一番外側の旧名 → 新しい名前。 */

    static {
        Declarations.Builder b = Declarations.builder();
        Map<String, Type> env = Map.of("T", T, "K", K, "V", V);

        STRING_MEMBERS.put("Length", Types.INT);
        put(b, env, STRING_MEMBERS,
                "Contains", "observe bool (string value)",
                "StartsWith", "observe bool (string value)",
                "EndsWith", "observe bool (string value)",
                "IndexOf", "observe int (string value)",
                "Substring", "observe string (int startIndex)",
                "Substring", "observe string (int startIndex, int length)",
                "ToUpper", "observe string ()",
                "ToLower", "observe string ()",
                "Trim", "observe string ()",
                "Split", "observe string[] (string separator)",
                "Replace", "observe string (string oldValue, string newValue)",
                "PadLeft", "observe string (int totalWidth)",
                "PadRight", "observe string (int totalWidth)",
                "ToString", "observe string ()");

        for (Map<String, Type> m : List.of(INT_MEMBERS, DOUBLE_MEMBERS)) {
            put(b, env, m, "ToString", "observe string ()", "ToString", "observe string (string format)");
        }
        put(b, env, BOOL_MEMBERS, "ToString", "observe string ()");
        put(b, env, ENUM_MEMBERS, "ToString", "observe string ()");

        // 配列は大きさを変えられない（C# と同じ）。並べ替え・探す処理は Array の静的なメソッド
        ARRAY_MEMBERS.put("Length", Types.INT);
        put(b, env, ARRAY_MEMBERS,
                "Contains", "observe bool (T value)",
                "Count", "observe int ()",
                "ToList", "observe List<T> ()",
                "ToArray", "observe T[] ()");

        LIST_MEMBERS.put("Count", Types.INT);
        put(b, env, LIST_MEMBERS,
                "Add", "void (T item)",
                "AddRange", "void (IEnumerable<T> collection)",
                "Insert", "void (int index, T item)",
                "Remove", "bool (T item)",
                "RemoveAt", "void (int index)",
                "Clear", "void ()",
                "Contains", "observe bool (T item)",
                "IndexOf", "observe int (T item)",
                "Find", "observe T? (Predicate<T> match)",
                "FindIndex", "observe int (Predicate<T> match)",
                "FindAll", "observe List<T> (Predicate<T> match)",
                "Exists", "observe bool (Predicate<T> match)",
                "TrueForAll", "observe bool (Predicate<T> match)",
                "ConvertAll", "observe <U> List<U> (Converter<T, U> converter)",
                "ForEach", "void (Action<T> action)",
                "GetRange", "observe List<T> (int index, int count)",
                "Reverse", "void ()",
                "ToArray", "observe T[] ()",
                "ToList", "observe List<T> ()");

        put(b, env, SEQ_MEMBERS,
                "Contains", "observe bool (T value)",
                "Count", "observe int ()",
                "ToList", "observe List<T> ()",
                "ToArray", "observe T[] ()");

        MAP_MEMBERS.put("Count", Types.INT);
        MAP_MEMBERS.put("Keys", b.parse("IEnumerable<K>", env));
        MAP_MEMBERS.put("Values", b.parse("IEnumerable<V>", env));
        put(b, env, MAP_MEMBERS,
                "Add", "void (K key, V value)",
                "ContainsKey", "observe bool (K key)",
                "ContainsValue", "observe bool (V value)",
                "Remove", "bool (K key)",
                "Clear", "void ()",
                "GetValueOrDefault", "observe V? (K key)");

    }

    private StandardLibrary() {
    }

    private static void put(Declarations.Builder b, Map<String, Type> env, Map<String, Type> table, String... pairs) {
        for (int i = 0; i < pairs.length; i += 2) {
            Type t = b.parse(pairs[i + 1], env);
            Type existing = table.get(pairs[i]);
            table.put(pairs[i], existing == null ? t : overloads(existing, t));
        }
    }

    private static Type overloads(Type a, Type b) {
        List<Type.Function> sigs = new java.util.ArrayList<>();
        for (Type t : List.of(a, b)) {
            if (t instanceof Type.Overloads o) sigs.addAll(o.signatures());
            else sigs.add((Type.Function) t);
        }
        return new Type.Overloads(sigs);
    }

    /** 標準の名前を宣言に入れる。 */
    static void install(Declarations.Builder b) {
        b.namespace("Console");
        b.member("Console", "WriteLine", "void ()");
        b.member("Console", "WriteLine", printer());

        b.namespace("Json");
        b.member("Json", "Parse", "observe dynamic (string json)");
        b.member("Json", "Stringify", "observe string (dynamic value)");

        b.namespace("Math");
        b.member("Math", "PI", "double");
        b.member("Math", "E", "double");
        // C# と同じく int と double の両方の呼び方（int の呼び方が先）
        for (String f : new String[]{"Abs", "Sign"}) {
            b.member("Math", f, "observe int (int value)");
            b.member("Math", f, f.equals("Sign") ? "observe int (double value)" : "observe double (double value)");
        }
        for (String f : new String[]{"Min", "Max"}) {
            b.member("Math", f, "observe int (int val1, int val2)");
            b.member("Math", f, "observe double (double val1, double val2)");
        }
        b.member("Math", "Clamp", "observe int (int value, int min, int max)");
        b.member("Math", "Clamp", "observe double (double value, double min, double max)");
        // 丸めは C# と同じく double を返す。Round は偶数への丸め（Math.Round(2.5) は 2）。int が要るなら (int)Math.Floor(x)
        for (String f : new String[]{"Floor", "Ceiling", "Round", "Truncate"}) b.member("Math", f, "observe double (double d)");
        for (String f : new String[]{"Sqrt", "Sin", "Cos", "Tan", "Asin", "Acos", "Atan", "Exp", "Log", "Log10"}) {
            b.member("Math", f, "observe double (double d)");
        }
        b.member("Math", "Atan2", "observe double (double y, double x)");
        b.member("Math", "Pow", "observe double (double x, double y)");

        // 乱数は条件の中で使えない（決定 §5.3: 条件は観測した値だけを読む）。Random.Shared は個体ごとの乱数（保存される）
        b.opaque("Random");
        b.namespace("Random");
        b.member("Random", "Shared", "Random");
        b.typeMember("Random", "Next", "int ()");
        b.typeMember("Random", "Next", "int (int maxValue)");
        b.typeMember("Random", "Next", "int (int minValue, int maxValue)");
        b.typeMember("Random", "NextDouble", "double ()");

        // C# の Array の静的なメソッド（配列は大きさを変えられないので、探す・変換する処理はここにある）
        b.namespace("Array");
        b.member("Array", "IndexOf", "observe <T> int (T[] array, T value)");
        b.member("Array", "Exists", "observe <T> bool (T[] array, Predicate<T> match)");
        b.member("Array", "TrueForAll", "observe <T> bool (T[] array, Predicate<T> match)");
        b.member("Array", "FindIndex", "observe <T> int (T[] array, Predicate<T> match)");
        b.member("Array", "FindAll", "observe <T> T[] (T[] array, Predicate<T> match)");
        b.member("Array", "ConvertAll", "observe <T, U> U[] (T[] array, Converter<T, U> converter)");
        b.member("Array", "ForEach", "<T> void (T[] array, Action<T> action)");

        // string.Join・string.IsNullOrEmpty（C# の string は System.String の別名）
        b.namespace("string");
        for (String e : new String[]{"string", "string?", "int", "double", "bool", "dynamic"}) {
            b.member("string", "Join", "observe string (string separator, IEnumerable<" + e + "> values)");
        }
        // enum の並び（C# の Join<T>。enum はプログラムごとに違うので、要素の型を「文字にできる enum」とだけ書く。PC-6a）
        b.member("string", "Join", new Type.Function(List.of(), List.of(new Type.Param("separator", Types.STRING, false, false),
                new Type.Param("values", new Type.Seq(Types.PRINTABLE), false, false)), Types.STRING, true));
        b.member("string", "IsNullOrEmpty", "observe bool (string? value)");

        b.global("Wait", "Task (int ticks)");
    }

    /** {@code Console.WriteLine(object? value)}。文字にできる値（数・bool・文字列・dynamic・null）を受ける。 */
    private static Type printer() {
        return new Type.Function(List.of(), List.of(new Type.Param("value", Types.PRINTABLE, false, false)), Types.VOID, false);
    }

    /** 組み込みの型の項目。なければ null。 */
    public static Type member(Type receiver, String name) {
        return switch (receiver) {
            case Type.Prim p when p == Types.STRING -> STRING_MEMBERS.get(name);
            case Type.StringLiteral s -> STRING_MEMBERS.get(name);
            case Type.Prim p when p == Types.INT -> INT_MEMBERS.get(name);
            case Type.Prim p when p == Types.DOUBLE -> DOUBLE_MEMBERS.get(name);
            case Type.Prim p when p == Types.BOOL -> BOOL_MEMBERS.get(name);
            case Type.EnumType e -> ENUM_MEMBERS.get(name);
            // 型の名前の項目は列挙の項目（State.Idle の型は State）
            case Type.TypeName n -> n.type().members().containsKey(name) ? n.type() : null;
            case Type.Array a -> element(ARRAY_MEMBERS.get(name), a.element());
            case Type.ListOf l -> element(LIST_MEMBERS.get(name), l.element());
            case Type.Seq q -> element(SEQ_MEMBERS.get(name), q.element());
            case Type.MapOf m -> {
                Type t = MAP_MEMBERS.get(name);
                yield t == null ? null : Types.substitute(t, Map.of(K, m.key(), V, m.value()));
            }
            default -> null;
        };
    }

    private static Type element(Type t, Type element) {
        return t == null ? null : Types.substitute(t, Map.of(T, element));
    }

    /** 補完の候補に使う、組み込みの型の項目名。 */
    public static Set<String> memberNames(Type receiver) {
        return switch (receiver) {
            case Type.Prim p when p == Types.STRING -> STRING_MEMBERS.keySet();
            case Type.StringLiteral s -> STRING_MEMBERS.keySet();
            case Type.Prim p when p == Types.INT -> INT_MEMBERS.keySet();
            case Type.Prim p when p == Types.DOUBLE -> DOUBLE_MEMBERS.keySet();
            case Type.Prim p when p == Types.BOOL -> BOOL_MEMBERS.keySet();
            case Type.EnumType e -> ENUM_MEMBERS.keySet();
            case Type.TypeName n -> n.type().members().keySet();
            case Type.Array a -> ARRAY_MEMBERS.keySet();
            case Type.ListOf l -> LIST_MEMBERS.keySet();
            case Type.Seq q -> SEQ_MEMBERS.keySet();
            case Type.MapOf m -> MAP_MEMBERS.keySet();
            default -> Set.of();
        };
    }

    /**
     * C# が見つからないときに {@code default(T)}（値の型なら 0・false）を返す項目を、値の型に使ったときの代わりの書き方。
     * 使えるなら null。Lunex は見つからないときに null を返すので、値の型では C# と結果が変わる（部分集合を保つために拒む）。
     */
    public static String valueTypeRestriction(Type receiver, String name) {
        if (receiver instanceof Type.ListOf l && name.equals("Find") && Types.isValueType(l.element())) return "FindIndex";
        if (receiver instanceof Type.MapOf m && name.equals("GetValueOrDefault") && Types.isValueType(m.value())) {
            return "ContainsKey(key) ? d[key] : …";
        }
        return null;
    }

}
