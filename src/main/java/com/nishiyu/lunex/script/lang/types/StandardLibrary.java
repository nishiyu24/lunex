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

    /** C# で定数（const）の静的な項目。int は Long、double は Double（検査器の定数の計算と同じ形。PC-6f）。 */
    private static final Map<String, Object> CONSTANTS = constants();

    private static Map<String, Object> constants() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Math.PI", Math.PI);
        m.put("Math.E", Math.E);
        m.put("int.MaxValue", (long) Integer.MAX_VALUE);
        m.put("int.MinValue", (long) Integer.MIN_VALUE);
        m.put("double.MaxValue", Double.MAX_VALUE);
        m.put("double.MinValue", -Double.MAX_VALUE);
        m.put("double.NaN", Double.NaN);
        m.put("double.PositiveInfinity", Double.POSITIVE_INFINITY);
        m.put("double.NegativeInfinity", Double.NEGATIVE_INFINITY);
        return m;
    }

    private static final Map<String, Type> STRING_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> INT_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> DOUBLE_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> BOOL_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> CHAR_MEMBERS = new LinkedHashMap<>();
    /** {@code HashSet<T>}・{@code Queue<T>}・{@code Stack<T>}・{@code StringBuilder}（PC-6h）。 */
    private static final Map<String, Type> SET_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> QUEUE_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> STACK_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> BUILDER_MEMBERS = new LinkedHashMap<>();
    /** enum の値の項目（PC-6a。{@code ToString} は項目の名前）。 */
    private static final Map<String, Type> ENUM_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> ARRAY_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> LIST_MEMBERS = new LinkedHashMap<>();
    /** LINQ（{@code System.Linq.Enumerable} の拡張メソッド。配列・List・並びに共通。PC-6c）。 */
    private static final Map<String, Type> LINQ_MEMBERS = new LinkedHashMap<>();
    /** {@code IOrderedEnumerable<T>} だけの項目（ThenBy・ThenByDescending）。 */
    private static final Map<String, Type> ORDERED_MEMBERS = new LinkedHashMap<>();
    private static final Map<String, Type> AGGREGATE_SIGNATURES = new LinkedHashMap<>();
    /** 要素の型で形の変わる LINQ の集計（{@link #aggregate}）。 */
    public static final Set<String> AGGREGATES = Set.of("Sum", "Average", "Min", "Max");
    /** 既定値を渡す呼び方のある LINQ の項目。 */
    public static final Set<String> OR_DEFAULTS = Set.of("FirstOrDefault", "LastOrDefault", "SingleOrDefault");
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
                "Contains", "observe bool (char value)",
                "StartsWith", "observe bool (string value)",
                "StartsWith", "observe bool (char value)",
                "EndsWith", "observe bool (string value)",
                "EndsWith", "observe bool (char value)",
                "IndexOf", "observe int (string value)",
                "IndexOf", "observe int (char value)",
                "Substring", "observe string (int startIndex)",
                "Substring", "observe string (int startIndex, int length)",
                "ToUpper", "observe string ()",
                "ToLower", "observe string ()",
                "Trim", "observe string ()",
                "Trim", "observe string (char trimChar)",
                "Split", "observe string[] (string? separator)",
                "Split", "observe string[] (char separator)",
                "Replace", "observe string (string oldValue, string? newValue)",
                "Replace", "observe string (char oldChar, char newChar)",
                "PadLeft", "observe string (int totalWidth)",
                "PadLeft", "observe string (int totalWidth, char paddingChar)",
                "PadRight", "observe string (int totalWidth)",
                "PadRight", "observe string (int totalWidth, char paddingChar)",
                "ToCharArray", "observe char[] ()",
                "ToString", "observe string ()");

        for (Map<String, Type> m : List.of(INT_MEMBERS, DOUBLE_MEMBERS)) {
            put(b, env, m, "ToString", "observe string ()", "ToString", "observe string (string format)");
        }
        put(b, env, BOOL_MEMBERS, "ToString", "observe string ()");
        put(b, env, ENUM_MEMBERS, "ToString", "observe string ()");
        put(b, env, CHAR_MEMBERS, "ToString", "observe string ()");

        SET_MEMBERS.put("Count", Types.INT);
        put(b, env, SET_MEMBERS,
                "Add", "bool (T item)",
                "Remove", "bool (T item)",
                "Contains", "observe bool (T item)",
                "Clear", "void ()",
                "UnionWith", "void (IEnumerable<T> other)",
                "ExceptWith", "void (IEnumerable<T> other)",
                "IntersectWith", "void (IEnumerable<T> other)");
        QUEUE_MEMBERS.put("Count", Types.INT);
        put(b, env, QUEUE_MEMBERS,
                "Enqueue", "void (T item)",
                "Dequeue", "T ()",
                "Peek", "observe T ()",
                "Contains", "observe bool (T item)",
                "Clear", "void ()",
                "ToArray", "observe T[] ()");
        STACK_MEMBERS.put("Count", Types.INT);
        put(b, env, STACK_MEMBERS,
                "Push", "void (T item)",
                "Pop", "T ()",
                "Peek", "observe T ()",
                "Contains", "observe bool (T item)",
                "Clear", "void ()",
                "ToArray", "observe T[] ()");

        BUILDER_MEMBERS.put("Length", Types.INT);
        BUILDER_MEMBERS.put("Append", new Type.Overloads(List.of(
                new Type.Function(List.of(), List.of(new Type.Param("value", Types.PRINTABLE, false, false)), Types.BUILDER, false),
                (Type.Function) b.parse("StringBuilder (char value, int repeatCount)", env))));
        put(b, env, BUILDER_MEMBERS,
                "AppendLine", "StringBuilder ()",
                "AppendLine", "StringBuilder (string? value)",
                "Replace", "StringBuilder (string oldValue, string? newValue)",
                "Replace", "StringBuilder (char oldChar, char newChar)",
                "Remove", "StringBuilder (int startIndex, int length)",
                "Clear", "StringBuilder ()",
                "ToString", "observe string ()");
        BUILDER_MEMBERS.put("Insert", new Type.Function(List.of(), List.of(new Type.Param("index", Types.INT, false, false),
                new Type.Param("value", Types.PRINTABLE, false, false)), Types.BUILDER, false));

        // 配列は大きさを変えられない（C# と同じ）。並べ替え・探す処理は Array の静的なメソッドと LINQ
        ARRAY_MEMBERS.put("Length", Types.INT);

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

        // LINQ（C# と同じく遅延評価。並びを作るメソッドは読むまで関数を呼ばない）。集計は aggregate で要素の型ごとに作る
        put(b, env, LINQ_MEMBERS,
                "Where", "observe IEnumerable<T> (Func<T, bool> predicate)",
                "Select", "observe <TResult> IEnumerable<TResult> (Func<T, TResult> selector)",
                "OrderBy", "observe <TKey> IOrderedEnumerable<T> (Func<T, TKey> keySelector)",
                "OrderByDescending", "observe <TKey> IOrderedEnumerable<T> (Func<T, TKey> keySelector)",
                "Take", "observe IEnumerable<T> (int count)",
                "Skip", "observe IEnumerable<T> (int count)",
                "Distinct", "observe IEnumerable<T> ()",
                "Reverse", "observe IEnumerable<T> ()",
                "Any", "observe bool ()",
                "Any", "observe bool (Func<T, bool> predicate)",
                "All", "observe bool (Func<T, bool> predicate)",
                "Count", "observe int ()",
                "Count", "observe int (Func<T, bool> predicate)",
                "Contains", "observe bool (T value)",
                "First", "observe T ()",
                "First", "observe T (Func<T, bool> predicate)",
                "Last", "observe T ()",
                "Last", "observe T (Func<T, bool> predicate)",
                "Single", "observe T ()",
                "Single", "observe T (Func<T, bool> predicate)");
        for (String name : new String[]{"FirstOrDefault", "LastOrDefault", "SingleOrDefault"}) {
            put(b, env, LINQ_MEMBERS,
                    name, "observe T? ()",
                    name, "observe T? (Func<T, bool> predicate)",
                    name, "observe T (T defaultValue)",
                    name, "observe T (Func<T, bool> predicate, T defaultValue)");
        }
        put(b, env, LINQ_MEMBERS,
                "ToList", "observe List<T> ()",
                "ToArray", "observe T[] ()",
                "ToDictionary", "observe <TKey> Dictionary<TKey, T> (Func<T, TKey> keySelector)",
                "ToDictionary", "observe <TKey, TElement> Dictionary<TKey, TElement> (Func<T, TKey> keySelector, Func<T, TElement> elementSelector)");
        put(b, env, ORDERED_MEMBERS,
                "ThenBy", "observe <TKey> IOrderedEnumerable<T> (Func<T, TKey> keySelector)",
                "ThenByDescending", "observe <TKey> IOrderedEnumerable<T> (Func<T, TKey> keySelector)");
        for (String name : AGGREGATES) {
            for (String e : new String[]{"int", "double", "int?", "double?"}) {
                AGGREGATE_SIGNATURES.put(name + " " + e, b.parse("observe " + aggregateResult(name, e) + " ()", env));
                AGGREGATE_SIGNATURES.put(name + " (" + e, b.parse("observe " + aggregateResult(name, e) + " (Func<T, " + e + "> selector)", env));
            }
        }
        AGGREGATE_SIGNATURES.put("generic", b.parse("observe T ()", env));
        AGGREGATE_SIGNATURES.put("generic?", b.parse("observe T? ()", env));
        AGGREGATE_SIGNATURES.put("generic (", b.parse("observe <TResult> TResult? (Func<T, TResult> selector)", env));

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

    /** C# の Sum・Average・Min・Max の戻り値の型（{@code e} は要素か選ぶ関数の結果の型）。 */
    private static String aggregateResult(String name, String e) {
        if (!name.equals("Average")) return e;
        return e.endsWith("?") ? "double?" : "double";
    }

    /**
     * Sum・Average・Min・Max の呼び方（要素の型 {@code element} で決まる。C# の Enumerable の多重定義のうち、
     * Lunex の型（int・double とその {@code T?}）に当たるものと、Min・Max の総称の呼び方）。
     */
    private static Type aggregate(String name, Type element) {
        List<Type.Function> sigs = new java.util.ArrayList<>();
        String e = numericName(element);
        if (e != null) {
            sigs.add((Type.Function) AGGREGATE_SIGNATURES.get(name + " " + e));
        } else if (name.equals("Min") || name.equals("Max")) {
            // 総称の Min<T>()（値の型なら T、ほかは T?。大小を比べられない型は検査器が拒む）
            boolean value = Types.isValueType(element);
            sigs.add((Type.Function) AGGREGATE_SIGNATURES.get(value ? "generic" : "generic?"));
        }
        // 選ぶ関数の結果の型で選ぶ（int → double → int? → double? の順に試す。C# の多重定義の選び方と同じ結果になる）
        for (String r : new String[]{"int", "double", "int?", "double?"}) sigs.add((Type.Function) AGGREGATE_SIGNATURES.get(name + " (" + r));
        if (name.equals("Min") || name.equals("Max")) sigs.add((Type.Function) AGGREGATE_SIGNATURES.get("generic ("));
        return sigs.size() == 1 ? sigs.get(0) : new Type.Overloads(sigs);
    }

    /** int・double・int?・double? の名前（ほかは null）。 */
    public static String numericName(Type t) {
        if (t == Types.INT) return "int";
        if (t == Types.DOUBLE) return "double";
        if (Types.isNullable(t) && t != Types.NULL) {
            Type n = Types.nonNull(t);
            if (n == Types.INT) return "int?";
            if (n == Types.DOUBLE) return "double?";
        }
        return null;
    }

    /** LINQ の項目（受け手の要素の型 {@code element}。なければ null）。 */
    private static Type linq(String name, Type element, boolean ordered) {
        Type t;
        if (AGGREGATES.contains(name)) {
            t = aggregate(name, element);
        } else {
            t = LINQ_MEMBERS.get(name);
            if (t == null && ordered) t = ORDERED_MEMBERS.get(name);
        }
        return element(t, element);
    }

    /**
     * {@code List<T>}・{@code Dictionary<K, V>} の {@code Count} を呼んだとき（{@code xs.Count()}・{@code xs.Count(x => …)}）の型。C# と同じく List の
     * 項目 Count（数）ではなく LINQ の Count になる。
     */
    public static Type invokedMember(Type receiver, String name) {
        if (receiver instanceof Type.ListOf l && name.equals("Count")) return linq(name, l.element(), false);
        if (receiver instanceof Type.MapOf m && name.equals("Count")) return linq(name, Types.elementOf(m), false); // PC-6e
        if (receiver instanceof Type.Coll c && name.equals("Count")) return linq(name, c.element(), false);
        return member(receiver, name);
    }

    private static Map<String, Type> members(Type.Coll.Kind kind) {
        return switch (kind) {
            case SET -> SET_MEMBERS;
            case QUEUE -> QUEUE_MEMBERS;
            case STACK -> STACK_MEMBERS;
        };
    }

    /** {@code out} で取り出すメソッド（{@code q.TryDequeue(out var x)}。PC-6h）の名前と、条件の中で呼べるか（取り除かないもの）。 */
    private static Map<String, Boolean> takers(Type.Coll.Kind kind) {
        return switch (kind) {
            case SET -> Map.of();
            case QUEUE -> Map.of("TryDequeue", false, "TryPeek", true);
            case STACK -> Map.of("TryPop", false, "TryPeek", true);
        };
    }

    private static Type coll(Type.Coll c, String name) {
        Type t = members(c.kind()).get(name);
        if (t != null) return element(t, c.element());
        Boolean observer = takers(c.kind()).get(name);
        if (observer == null) return linq(name, c.element(), false);
        // C# の [MaybeNullWhen(false)] out T。空なら値の型は 0・false、ほかは null
        Type result = Types.isValueType(c.element()) ? c.element() : Types.nullable(c.element());
        return new Type.Function(List.of(), List.of(new Type.Param("result", result, false, false, true)), Types.BOOL, observer);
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
        b.member("Console", "Write", printer());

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
        for (String separator : new String[]{"string?", "char"}) {
            for (String e : new String[]{"string", "string?", "int", "double", "bool", "char", "dynamic"}) {
                b.member("string", "Join", "observe string (" + separator + " separator, IEnumerable<" + e + "> values)");
            }
            // enum の並び（C# の Join<T>。enum はプログラムごとに違うので、要素の型を「文字にできる enum」とだけ書く。PC-6a）
            b.member("string", "Join", new Type.Function(List.of(), List.of(
                    new Type.Param("separator", separator.equals("char") ? Types.CHAR : Types.nullable(Types.STRING), false, false),
                    new Type.Param("values", new Type.Seq(Types.PRINTABLE), false, false)), Types.STRING, true));
        }
        b.member("string", "IsNullOrEmpty", "observe bool (string? value)");

        // string.Format（C# の params object?[]。書式の番号と実引数の数は実行時に確かめる。PC-6f）
        b.member("string", "Format", new Type.Function(List.of(), List.of(new Type.Param("format", Types.STRING, false, false),
                new Type.Param("args", new Type.Array(Types.PRINTABLE), false, true)), Types.STRING, true));

        // int・double の静的なメンバー（C# の int は System.Int32、double は System.Double の別名。PC-6f）
        for (String n : new String[]{"int", "double"}) {
            Type value = n.equals("int") ? Types.INT : Types.DOUBLE;
            b.namespace(n);
            // C# の Parse は多重定義なので、var f = int.Parse; は書けない（Func<string, int> の変数や Select には渡せる）
            b.member(n, "Parse", new Type.Overloads(List.of((Type.Function) b.parse("observe " + n + " (string s)", Map.of()))));
            b.member(n, "TryParse", new Type.Function(List.of(), List.of(new Type.Param("s", Types.nullable(Types.STRING), false, false),
                    new Type.Param("result", value, false, false, true)), Types.BOOL, true));
        }
        for (Map.Entry<String, Object> e : CONSTANTS.entrySet()) {
            int dot = e.getKey().indexOf('.');
            if (!e.getKey().startsWith("Math.")) b.member(e.getKey().substring(0, dot), e.getKey().substring(dot + 1), e.getValue() instanceof Long ? "int" : "double");
        }
        for (String f : new String[]{"IsNaN", "IsInfinity", "IsFinite"}) b.member("double", f, "observe bool (double d)");

        // char の静的なメソッド（C# の char は System.Char の別名。C# では (string, int) の呼び方もあるので多重定義。PC-6h）
        b.namespace("char");
        for (String f : new String[]{"IsDigit", "IsLetter", "IsLetterOrDigit", "IsWhiteSpace", "IsUpper", "IsLower"}) {
            b.member("char", f, new Type.Overloads(List.of((Type.Function) b.parse("observe bool (char c)", Map.of()))));
        }
        for (String f : new String[]{"ToUpper", "ToLower"}) {
            b.member("char", f, new Type.Overloads(List.of((Type.Function) b.parse("observe char (char c)", Map.of()))));
        }

        Exceptions.install(b); // PC-6g

        b.global("Wait", "Task (int ticks)");
    }

    /** {@code int.MaxValue} などの定数の値（int は Long、double は Double）。定数でなければ null。 */
    public static Object constant(String owner, String member) {
        return CONSTANTS.get(owner + "." + member);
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
            case Type.Prim p when p == Types.CHAR -> CHAR_MEMBERS.get(name);
            case Type.Special s when s == Types.BUILDER -> BUILDER_MEMBERS.get(name);
            case Type.Coll c -> coll(c, name);
            case Type.EnumType e -> ENUM_MEMBERS.get(name);
            // 型の名前の項目は列挙の項目（State.Idle の型は State）
            case Type.TypeName n -> n.enumType() != null && n.enumType().members().containsKey(name) ? n.type() : null;
            // record の ToString()（文字にできる項目だけの record。PC-6d）
            case Type.Obj o -> Types.isPrintable(o) ? ENUM_MEMBERS.get(name) : null;
            case Type.Array a -> ARRAY_MEMBERS.containsKey(name) ? element(ARRAY_MEMBERS.get(name), a.element()) : linq(name, a.element(), false);
            // List の項目が先（List.Reverse() は並びを返さず List を逆にする。C# と同じ）
            case Type.ListOf l -> LIST_MEMBERS.containsKey(name) ? element(LIST_MEMBERS.get(name), l.element()) : linq(name, l.element(), false);
            case Type.Seq q -> linq(name, q.element(), q.ordered());
            case Type.MapOf m -> {
                Type t = MAP_MEMBERS.get(name);
                // 辞書は IEnumerable<KeyValuePair<K, V>> でもある（LINQ。PC-6e）
                yield t == null ? linq(name, Types.elementOf(m), false) : Types.substitute(t, Map.of(K, m.key(), V, m.value()));
            }
            case Type.Tuple x -> {
                int i = x.indexOf(name);
                yield i >= 0 ? x.elements().get(i) : Types.isPrintable(x) ? ENUM_MEMBERS.get(name) : null;
            }
            case Type.PairOf p -> switch (name) {
                case "Key" -> p.key();
                case "Value" -> p.value();
                default -> Types.isPrintable(p) ? ENUM_MEMBERS.get(name) : null;
            };
            default -> null;
        };
    }

    /** {@code nameof(xs.Count)} に書ける、その型自身の項目か（C# の拡張メソッドは書けない。CS8093。PC-6h）。 */
    public static boolean declares(Type receiver, String name) {
        return switch (receiver) {
            case Type.Array a -> ARRAY_MEMBERS.containsKey(name);
            case Type.ListOf l -> LIST_MEMBERS.containsKey(name) && !name.equals("ToList");
            case Type.MapOf m -> MAP_MEMBERS.containsKey(name) && !name.equals("GetValueOrDefault");
            case Type.Coll c -> members(c.kind()).containsKey(name) || takers(c.kind()).containsKey(name);
            case Type.Seq q -> false;
            default -> member(receiver, name) != null;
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
            case Type.Prim p when p == Types.CHAR -> CHAR_MEMBERS.keySet();
            case Type.Special s when s == Types.BUILDER -> BUILDER_MEMBERS.keySet();
            case Type.Coll c -> union(members(c.kind()).keySet(), takers(c.kind()).keySet(), LINQ_MEMBERS.keySet(), AGGREGATES);
            case Type.EnumType e -> ENUM_MEMBERS.keySet();
            case Type.TypeName n -> n.enumType() != null ? n.enumType().members().keySet() : Set.of();
            case Type.Obj o -> Types.isPrintable(o) ? ENUM_MEMBERS.keySet() : Set.of();
            case Type.Array a -> union(ARRAY_MEMBERS.keySet(), LINQ_MEMBERS.keySet(), AGGREGATES);
            case Type.ListOf l -> union(LIST_MEMBERS.keySet(), LINQ_MEMBERS.keySet(), AGGREGATES);
            case Type.Seq q -> q.ordered() ? union(LINQ_MEMBERS.keySet(), AGGREGATES, ORDERED_MEMBERS.keySet()) : union(LINQ_MEMBERS.keySet(), AGGREGATES);
            case Type.MapOf m -> union(MAP_MEMBERS.keySet(), LINQ_MEMBERS.keySet(), AGGREGATES);
            case Type.Tuple x -> {
                Set<String> out = new java.util.LinkedHashSet<>();
                for (int i = 0; i < x.elements().size(); i++) out.add(x.nameAt(i));
                if (Types.isPrintable(x)) out.addAll(ENUM_MEMBERS.keySet());
                yield out;
            }
            case Type.PairOf p -> Types.isPrintable(p) ? union(Set.of("Key", "Value"), ENUM_MEMBERS.keySet()) : Set.of("Key", "Value");
            default -> Set.of();
        };
    }

    @SafeVarargs
    private static Set<String> union(Set<String>... sets) {
        Set<String> out = new java.util.LinkedHashSet<>();
        for (Set<String> x : sets) out.addAll(x);
        return out;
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
