package com.nishiyu.lunex.script.lang.types;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 言語の標準（PC-2 から C# の名前と型）。どのホストでも使える名前（{@code Console}・{@code Json}・{@code Math}・{@code Random}・
 * {@code Array}・{@code string}・{@code wait}）と、文字列・数・bool・配列・{@code List<T>}・{@code IEnumerable<T>}・{@code Dictionary<K, V>} の項目。
 * {@code observe} の付いた関数は値を読むだけで、条件の中で呼べる。
 *
 * <p>旧名（PC-1 までの JS 風の名前）は {@link #renamed}・{@link #renamedMember}・{@link #renamedGlobal} が新しい書き方を返し、
 * 検査器が {@code renamed} の診断にする。対応表は文書（DESIGN_PLAN の B4.6）と試験で同じものを使う。
 */
public final class StandardLibrary {

    private static final Type.TypeVar T = TypeResolver.freshVar("T");
    private static final Type.TypeVar K = TypeResolver.freshVar("K");
    private static final Type.TypeVar V = TypeResolver.freshVar("V");

    private static final Map<String, Type> STRING_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> INT_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> DOUBLE_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> BOOL_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> ARRAY_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> LIST_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> SEQ_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> MAP_MEMBERS = new LinkedHashMap<>();

    /** 旧名 → 新しい書き方（受け手の種類ごと）。 */
    private static final Map<String, String> RENAMED_STRING = new LinkedHashMap<>();
    private static final Map<String, String> RENAMED_NUMBER = new LinkedHashMap<>();
    private static final Map<String, String> RENAMED_ARRAY = new LinkedHashMap<>();
    private static final Map<String, String> RENAMED_LIST = new LinkedHashMap<>();
    private static final Map<String, String> RENAMED_MAP = new LinkedHashMap<>();
    /** {@code 入れ物.旧名} → 新しい書き方。 */
    private static final Map<String, String> RENAMED_MEMBERS = new LinkedHashMap<>();
    /** 一番外側の旧名 → 新しい名前。 */
    private static final Map<String, String> RENAMED_GLOBALS = new LinkedHashMap<>();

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
                "Find", "observe T? (Func<T, bool> match)",
                "FindIndex", "observe int (Func<T, bool> match)",
                "FindAll", "observe List<T> (Func<T, bool> match)",
                "Exists", "observe bool (Func<T, bool> match)",
                "TrueForAll", "observe bool (Func<T, bool> match)",
                "ConvertAll", "observe <U> List<U> (Func<T, U> converter)",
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

        renamed(RENAMED_STRING,
                "length", "Length", "includes", "Contains(…)", "startsWith", "StartsWith(…)", "endsWith", "EndsWith(…)",
                "indexOf", "IndexOf(…)", "slice", "Substring(start, length)", "toUpperCase", "ToUpper()", "toLowerCase", "ToLower()",
                "trim", "Trim()", "split", "Split(…)", "replaceAll", "Replace(…)", "padStart", "PadLeft(width)", "toString", "ToString()");
        renamed(RENAMED_NUMBER, "toString", "ToString()", "toFixed", "ToString(\"F2\")");
        renamed(RENAMED_ARRAY,
                "length", "Length", "push", "List<T>.Add(…)", "pop", "List<T>.RemoveAt(…)", "map", "Array.ConvertAll(xs, f)",
                "filter", "Array.FindAll(xs, f)", "find", "Array.FindIndex(xs, f)", "some", "Array.Exists(xs, f)",
                "every", "Array.TrueForAll(xs, f)", "forEach", "foreach (var x in xs)", "indexOf", "Array.IndexOf(xs, x)",
                "includes", "Contains(…)", "join", "string.Join(\", \", xs)", "slice", "List<T>.GetRange(index, count)");
        renamed(RENAMED_LIST,
                "length", "Count", "push", "Add(…)", "pop", "RemoveAt(Count - 1)", "map", "ConvertAll(f)", "filter", "FindAll(f)",
                "find", "Find(f)", "some", "Exists(f)", "every", "TrueForAll(f)", "forEach", "ForEach(f)", "indexOf", "IndexOf(…)",
                "includes", "Contains(…)", "join", "string.Join(\", \", xs)", "slice", "GetRange(index, count)");
        renamed(RENAMED_MAP,
                "size", "Count", "get", "d[key]", "has", "ContainsKey(…)", "set", "d[key] = value", "delete", "Remove(…)",
                "clear", "Clear()", "keys", "Keys", "values", "Values");
        renamed(RENAMED_MEMBERS,
                "console.log", "Console.WriteLine(…)", "JSON.parse", "Json.Parse(…)", "JSON.stringify", "Json.Stringify(…)",
                "Math.abs", "Math.Abs(…)", "Math.sign", "Math.Sign(…)", "Math.min", "Math.Min(…)", "Math.max", "Math.Max(…)",
                "Math.floor", "(int)Math.Floor(x)", "Math.ceil", "(int)Math.Ceiling(x)", "Math.round", "(int)Math.Round(x)",
                "Math.trunc", "(int)Math.Truncate(x)", "Math.sqrt", "Math.Sqrt(…)", "Math.sin", "Math.Sin(…)", "Math.cos", "Math.Cos(…)",
                "Math.tan", "Math.Tan(…)", "Math.atan2", "Math.Atan2(…)", "Math.pow", "Math.Pow(…)",
                "Math.random", "Random.Shared.NextDouble()", "Math.randomInt", "Random.Shared.Next(min, max)");
        renamed(RENAMED_GLOBALS, "console", "Console", "JSON", "Json");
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

    private static void renamed(Map<String, String> table, String... pairs) {
        for (int i = 0; i < pairs.length; i += 2) table.put(pairs[i], pairs[i + 1]);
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
        b.member("Array", "Exists", "observe <T> bool (T[] array, Func<T, bool> match)");
        b.member("Array", "TrueForAll", "observe <T> bool (T[] array, Func<T, bool> match)");
        b.member("Array", "FindIndex", "observe <T> int (T[] array, Func<T, bool> match)");
        b.member("Array", "FindAll", "observe <T> T[] (T[] array, Func<T, bool> match)");
        b.member("Array", "ConvertAll", "observe <T, U> U[] (T[] array, Func<T, U> converter)");
        b.member("Array", "ForEach", "<T> void (T[] array, Action<T> action)");

        // string.Join・string.IsNullOrEmpty（C# の string は System.String の別名）
        b.namespace("string");
        for (String e : new String[]{"string", "string?", "int", "double", "bool", "dynamic"}) {
            b.member("string", "Join", "observe string (string separator, IEnumerable<" + e + "> values)");
        }
        b.member("string", "IsNullOrEmpty", "observe bool (string? value)");

        b.global("wait", "Task (int ticks)");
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

    /** 組み込みの型の旧名の新しい書き方。旧名でなければ null。 */
    public static String renamed(Type receiver, String name) {
        return switch (receiver) {
            case Type.Prim p when p == Types.STRING -> RENAMED_STRING.get(name);
            case Type.StringLiteral s -> RENAMED_STRING.get(name);
            case Type.Prim p when p == Types.INT || p == Types.DOUBLE -> RENAMED_NUMBER.get(name);
            case Type.Array a -> RENAMED_ARRAY.get(name);
            case Type.ListOf l -> RENAMED_LIST.get(name);
            case Type.MapOf m -> RENAMED_MAP.get(name);
            default -> null;
        };
    }

    /** API の入れ物の旧名（{@code Math.floor}）の新しい書き方。旧名でなければ null。 */
    public static String renamedMember(String owner, String name) {
        return RENAMED_MEMBERS.get(owner + "." + name);
    }

    /** 一番外側の旧名（{@code console}・{@code JSON}）の新しい名前。旧名でなければ null。 */
    public static String renamedGlobal(String name) {
        return RENAMED_GLOBALS.get(name);
    }

    /** 旧名と新しい書き方の全体（{@code 受け手.旧名} → 新しい書き方。受け手は string・int・T[]・List・Map・入れ物の名前）。文書と試験で使う。 */
    public static Map<String, String> renamedTable() {
        Map<String, String> out = new LinkedHashMap<>();
        RENAMED_GLOBALS.forEach((k, v) -> out.put(k, v));
        RENAMED_MEMBERS.forEach(out::put);
        RENAMED_STRING.forEach((k, v) -> out.put("string." + k, v));
        RENAMED_NUMBER.forEach((k, v) -> out.put("int." + k, v));
        RENAMED_ARRAY.forEach((k, v) -> out.put("T[]." + k, v));
        RENAMED_LIST.forEach((k, v) -> out.put("List." + k, v));
        RENAMED_MAP.forEach((k, v) -> out.put("Map." + k, v));
        out.put("json", "dynamic");
        out.put("Map<K, V>", "Dictionary<K, V>");
        return out;
    }
}
