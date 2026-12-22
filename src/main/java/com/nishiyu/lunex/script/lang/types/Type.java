package com.nishiyu.lunex.script.lang.types;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Lunex Script の型。比較は構造で行う（{@link Opaque} だけは名前で区別する）。
 * 作るときは {@link Types} の補助（和の正規化など）を通す。
 */
public sealed interface Type {

    /** {@code int}（32 ビット整数）・{@code double}・{@code bool}・{@code string}・{@code char}（UTF-16 の 1 単位。int・double に暗黙に変わる。PC-6h）。 */
    enum Prim implements Type {
        INT("int"), DOUBLE("double"), BOOL("bool"), STRING("string"), CHAR("char");

        private final String display;

        Prim(String display) {
            this.display = display;
        }

        public String display() {
            return display;
        }
    }

    /**
     * 特別な型。{@code NULL} は値 null、{@code VOID} は値を持たない結果、{@code JSON} は C# の {@code dynamic}（外から来た値。境界で検査する。PC-2 で
     * {@code json} から改名）、{@code ERROR} は既に診断した誤りの型（続く誤りを出さない）、{@code NEVER} は空の配列などの要素（どの型にもなれる）。
     * {@code PRINTABLE} は標準の宣言だけに使う引数の型（{@code Console.WriteLine(object? value)}）で、文字にできる値（数・bool・文字列・
     * {@code dynamic}・null）を受ける。ソースには書けない。{@code BUILDER} は {@code System.Text.StringBuilder}（PC-6h）。
     */
    enum Special implements Type {
        NULL("null"), VOID("void"), JSON("dynamic"), ERROR("?"), NEVER("never"), PRINTABLE("object?"), BUILDER("StringBuilder");

        private final String display;

        Special(String display) {
            this.display = display;
        }

        public String display() {
            return display;
        }
    }

    /** 文字列リテラルの型（{@code "command"}）。宣言のイベント名だけに使う。 */
    record StringLiteral(String value) implements Type {
    }

    /** 配列 {@code T[]}（大きさは変えられない。PC-2）。 */
    record Array(Type element) implements Type {
    }

    /** {@code List<T>}（PC-2）。 */
    record ListOf(Type element) implements Type {
    }

    /**
     * {@code IEnumerable<T>}（{@code foreach} で読むだけの並び。配列・{@code List<T>}・{@code Dictionary} の {@code Keys}・{@code Values}・LINQ の結果。PC-2）。
     * {@code ordered} は {@code IOrderedEnumerable<T>}（OrderBy の結果。ThenBy を呼べる。PC-6c）。
     */
    record Seq(Type element, boolean ordered) implements Type {
        public Seq(Type element) {
            this(element, false);
        }
    }

    /**
     * {@code HashSet<T>}・{@code Queue<T>}・{@code Stack<T>}（PC-6h）。どれも {@code foreach} と LINQ で読める並び（{@code Stack} は上から）。
     * HashSet の要素は {@code Dictionary} の鍵と同じ、値で比べられる型だけ。
     */
    record Coll(Kind kind, Type element) implements Type {
        public enum Kind {
            SET("HashSet"), QUEUE("Queue"), STACK("Stack");

            private final String text;

            Kind(String text) {
                this.text = text;
            }

            /** C# の型の名前。 */
            public String text() {
                return text;
            }

            /** 型の名前の種類（違えば null）。 */
            public static Kind of(String name) {
                for (Kind k : values()) if (k.text.equals(name)) return k;
                return null;
            }
        }
    }

    /** {@code Dictionary<K, V>}（PC-2 で {@code Map<K, V>} から改名）。 */
    record MapOf(Type key, Type value) implements Type {
    }

    /**
     * タプル {@code (int, string)}・{@code (int X, int Z)}（PC-6e）。{@code names} は要素の名前（書かなければ null）で、C# と同じく型の区別には
     * 使わない（{@link Types#sameType}・{@link Types#isAssignable}）。C# と違って値を書き換えられない（要素への代入は検査で誤り）。
     */
    record Tuple(List<Type> elements, List<String> names) implements Type {
        public Tuple {
            elements = List.copyOf(elements);
            names = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(names));
            if (elements.size() < 2 || names.size() != elements.size()) throw new IllegalArgumentException("tuple");
        }

        /** 項目の名前（{@code Item2}・{@code X}）の要素の番号。なければ -1。 */
        public int indexOf(String key) {
            int i = names.indexOf(key);
            if (i >= 0) return i;
            int n = itemNumber(key);
            return n >= 1 && n <= elements.size() ? n - 1 : -1;
        }

        /** {@code i} 番目の要素の読み方（名前がなければ {@code Item1}…）。 */
        public String nameAt(int i) {
            return names.get(i) != null ? names.get(i) : "Item" + (i + 1);
        }

        /** {@code Item3} なら 3。この形でなければ 0。 */
        public static int itemNumber(String key) {
            if (!key.matches("Item[1-9][0-9]{0,6}")) return 0;
            return Integer.parseInt(key.substring(4));
        }
    }

    /** {@code KeyValuePair<K, V>}（{@code Dictionary<K, V>} を {@code foreach} や LINQ で読んだ要素。PC-6e）。 */
    record PairOf(Type key, Type value) implements Type {
    }

    /** 完了すると {@code result} を返す処理（{@code async} 関数の戻り値、{@code await} の対象）。値がなければ {@code Task}（結果は void）。 */
    record Task(Type result) implements Type {
    }

    /**
     * 値の型（C# の位置指定の record。宣言の {@code type Pos : { int X; int Y; int Z; }} と、プログラムの
     * {@code record Waypoint(int X, int Z);}。PC-3・PC-6d）。名前で区別し（C# と同じく、項目が同じでも別の名前の record には
     * 入れられない）、項目は作るときにだけ決まる（init だけ）。{@code ==} は項目の値で比べる。
     * {@code name} が null のものは宣言の文字列の中の無名の形（台帳の検証が使わせない。項目の形で比べる）。
     *
     * <p>プログラムの record は自分や互いを項目に持てる（{@code record Node(int V, Node? Next)}）ので、名前だけで作り
     * （{@link #declared}）、項目の型が決まってから {@link #define} で 1 回だけ入れる。項目をたどる処理は循環に気を付ける。
     */
    final class Obj implements Type {
        private final String name;
        private Map<String, Field> fields;
        /** 既定値のある項目（{@code record P(int X, int Y = 0)} の Y。作るときに省ける）。 */
        private Set<String> optional = Set.of();

        public Obj(String name, Map<String, Field> fields) {
            this.name = name;
            this.fields = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        }

        public Obj(Map<String, Field> fields) {
            this(null, fields);
        }

        private Obj(String name) {
            this.name = Objects.requireNonNull(name);
        }

        /** 名前だけの record（項目は {@link #define} で入れる）。 */
        public static Obj declared(String name) {
            return new Obj(name);
        }

        public void define(Map<String, Field> fields, Set<String> optional) {
            if (this.fields != null) throw new IllegalStateException("already defined: " + name);
            this.fields = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(fields));
            this.optional = Set.copyOf(optional);
        }

        public String name() {
            return name;
        }

        /** 項目（宣言の順）。 */
        public Map<String, Field> fields() {
            return fields == null ? Map.of() : fields;
        }

        /** 作るときに省ける項目か（既定値がある）。 */
        public boolean hasDefault(String field) {
            return optional.contains(field);
        }

        /** 同じ項目で名前を付けたもの。 */
        public Obj named(String n) {
            return new Obj(n, fields());
        }

        /** 項目の型まで含めた書き方（{@code record Waypoint { int X; int Z; }}。命令列の ID に使う）。 */
        public String describe() {
            return "record " + name + " " + Types.displayFields(this);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Obj other) || !Objects.equals(name, other.name)) return false;
            return name != null || fields().equals(other.fields());
        }

        @Override
        public int hashCode() {
            return name != null ? name.hashCode() : fields().hashCode();
        }

        @Override
        public String toString() {
            return name != null ? name : fields().toString();
        }
    }

    record Field(Type type, boolean optional) {
    }

    /**
     * 関数型の引数。{@code rest} は {@code params T[] xs}（宣言だけ）、{@code out} は {@code out int result}（標準の {@code TryParse} だけ。
     * PC-6f。C# と同じく、渡す側も {@code out} を付け、変数の型は引数の型と同じでなければならない）。
     */
    record Param(String name, Type type, boolean optional, boolean rest, boolean out) {
        public Param(String name, Type type, boolean optional, boolean rest) {
            this(name, type, optional, rest, false);
        }
    }

    /**
     * 関数型。{@code observer} は値を読むだけの関数（条件）で、
     * 引数の型としては「渡す関数は副作用を持てない」、関数の型としては「条件の中で呼べる」を表す。
     * {@code delegate} は C# のデリゲートの型の名前（{@code Func}・{@code Action}・{@code Predicate}・{@code Converter}。PC-3）。
     * C# と同じく、名前のあるデリゲートどうしは名前が同じときだけ入れられる（{@code Func<int, bool>} の変数は
     * {@code Predicate<int>} に渡せない）。ラムダ・メソッド（名前が null）はどのデリゲートにもなれる。
     */
    record Function(List<TypeVar> typeParams, List<Param> params, Type result, boolean observer, String delegate) implements Type {
        public Function {
            typeParams = List.copyOf(typeParams);
            params = List.copyOf(params);
        }

        public Function(List<TypeVar> typeParams, List<Param> params, Type result, boolean observer) {
            this(typeParams, params, result, observer, null);
        }

        /** 同じ形で、デリゲートの名前を変えたもの。 */
        public Function withDelegate(String name) {
            return new Function(typeParams, params, result, observer, name);
        }

        public int requiredCount() {
            int n = 0;
            for (Param p : params) if (!p.optional && !p.rest) n++;
            return n;
        }

        public boolean hasRest() {
            return !params.isEmpty() && params.get(params.size() - 1).rest;
        }

        /** {@code out} の引数を持つか（PC-6f）。 */
        public boolean hasOut() {
            for (Param p : params) if (p.out) return true;
            return false;
        }

        /** {@code i} 番目の実引数に対応する引数の型（残りの引数なら要素の型）。範囲外なら null。 */
        public Type paramTypeAt(int i) {
            if (i < params.size() && !params.get(i).rest) return params.get(i).type;
            if (hasRest()) {
                Type rest = params.get(params.size() - 1).type;
                return rest instanceof Array a ? a.element : rest;
            }
            return null;
        }
    }

    /** 同じ名前で呼び方が複数ある関数（イベント名で引数が変わる {@code on} など）。 */
    record Overloads(List<Function> signatures) implements Type {
        public Overloads {
            signatures = List.copyOf(signatures);
        }
    }

    /**
     * イベント（PC-3。C# の {@code event Action<…>}）。ホストの名前と型の項目だけが持ち、{@code mob.Hurt += (…) => { … };} で
     * ハンドラーを登録するときだけ使える。値として読んだり渡したりはできない。{@code handler} は登録できる関数の型。
     */
    record Event(Function handler) implements Type {
    }

    /**
     * 列挙の型（C# の {@code enum}。PC-6a）。項目は名前と int の値で、宣言の順に持つ（値は項目ごとに違う）。名前で区別する
     * （同じ名前の列挙は 1 つだけ。プログラムの列挙が台帳の型の名前を使うことは検査で禁じる）。値は C# と同じく、定義にない数も持てる
     * （{@code (State)7}）。既定値は 0（{@code default(State)}。0 の項目がなくても 0）。
     */
    final class EnumType implements Type {
        private final String name;
        private final Map<String, Integer> members;

        public EnumType(String name, Map<String, Integer> members) {
            this.name = Objects.requireNonNull(name);
            this.members = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(members));
        }

        public String name() {
            return name;
        }

        /** 項目の名前と値（宣言の順）。 */
        public Map<String, Integer> members() {
            return members;
        }

        /** 値の項目の名前（なければ null。C# の {@code ToString} はそのとき数を書く）。 */
        public String nameOf(int value) {
            for (Map.Entry<String, Integer> e : members.entrySet()) if (e.getValue() == value) return e.getKey();
            return null;
        }

        /** 項目と値まで含めた書き方（{@code enum State { Idle = 0, Walking = 1 }}。命令列の ID と API の契約に使う）。 */
        public String describe() {
            StringBuilder sb = new StringBuilder("enum ").append(name).append(" {");
            boolean first = true;
            for (Map.Entry<String, Integer> e : members.entrySet()) {
                sb.append(first ? " " : ", ").append(e.getKey()).append(" = ").append(e.getValue());
                first = false;
            }
            return sb.append(first ? "}" : " }").toString();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof EnumType other && other.name.equals(name);
        }

        @Override
        public int hashCode() {
            return name.hashCode();
        }

        @Override
        public String toString() {
            return describe();
        }
    }

    /**
     * 型の名前を式に書いたもの（{@code State.Idle} の {@code State}。PC-6a）。項目を読むことだけに使え、値としては渡せない
     * （C# の CS0119）。列挙の型（{@code type} が {@link EnumType}）、プログラムの record（{@link Obj}。読める項目はない。PC-6d）、
     * 補助クラス（{@link Library}。項目は検査器がそのファイルから探す。PC-7）。
     */
    record TypeName(Type type) implements Type {
        /** 列挙の型なら、その型（record なら null）。 */
        public EnumType enumType() {
            return type instanceof EnumType e ? e : null;
        }
    }

    /** 補助クラス（{@code public static class Storage}。PC-7）。値の型にはならず、{@link TypeName} の中だけに現れる。 */
    record Library(String name) implements Type {
    }

    /**
     * 画面と文字に出す型の短い名前。補助クラスの中の enum・record は {@code Storage.Kind} を名前にして区別するが、C# の
     * {@code ToString()} と同じく record の文字には最後の名前だけを出す（PC-7）。
     */
    static String simpleName(String name) {
        return name.substring(name.lastIndexOf('.') + 1);
    }

    /** 和の型。ソースでは {@code T?}（{@code T | null}）としてだけ書ける。 */
    record Union(Set<Type> members) implements Type {
        public Union {
            members = java.util.Collections.unmodifiableSet(new LinkedHashSet<>(members));
        }
    }

    /** 宣言の型引数（{@code <U> U[] (Func<T, U> f)} の {@code U}）。 */
    record TypeVar(String name, int id) implements Type {
    }

    /**
     * ホストが宣言する名前で区別する型（{@code Entity}・{@code Mob} など）と、API の入れ物（{@code bt}・{@code Math}）。
     * 項目は {@link Declarations} の構築中に足し、構築後は変えない。
     */
    final class Opaque implements Type {
        private final String name;
        private final Opaque supertype;
        private final boolean namespace;
        final Map<String, Type> members = new LinkedHashMap<>();

        Opaque(String name, Opaque supertype, boolean namespace) {
            this.name = name;
            this.supertype = supertype;
            this.namespace = namespace;
        }

        public String name() {
            return name;
        }

        public Opaque supertype() {
            return supertype;
        }

        /** API の入れ物（値として渡すものではない）。 */
        public boolean isNamespace() {
            return namespace;
        }

        /** 項目（親の型の項目を含む）。なければ null。 */
        public Type member(String key) {
            for (Opaque t = this; t != null; t = t.supertype) {
                Type m = t.members.get(key);
                if (m != null) return m;
            }
            return null;
        }

        /** 項目を宣言した型（自分か親の型）。なければ null。実行時にホストの関数を探す名前（{@code Entity.health}）に使う。 */
        public Opaque declaringType(String key) {
            for (Opaque t = this; t != null; t = t.supertype) {
                if (t.members.containsKey(key)) return t;
            }
            return null;
        }

        public Set<String> memberNames() {
            Set<String> out = new LinkedHashSet<>();
            for (Opaque t = this; t != null; t = t.supertype) out.addAll(t.members.keySet());
            return out;
        }

        public boolean isSubtypeOf(Opaque other) {
            for (Opaque t = this; t != null; t = t.supertype) if (t == other) return true;
            return false;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Opaque other && other.name.equals(name) && other.namespace == namespace;
        }

        @Override
        public int hashCode() {
            return Objects.hash(name, namespace);
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
