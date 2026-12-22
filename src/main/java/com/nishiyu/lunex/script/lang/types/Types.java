package com.nishiyu.lunex.script.lang.types;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 型の組み立て・表示・代入可能性の判定。 */
public final class Types {

    public static final Type INT = Type.Prim.INT;
    public static final Type DOUBLE = Type.Prim.DOUBLE;
    public static final Type BOOL = Type.Prim.BOOL;
    public static final Type STRING = Type.Prim.STRING;
    public static final Type CHAR = Type.Prim.CHAR;
    public static final Type NULL = Type.Special.NULL;
    public static final Type VOID = Type.Special.VOID;
    public static final Type JSON = Type.Special.JSON;
    public static final Type ERROR = Type.Special.ERROR;
    public static final Type NEVER = Type.Special.NEVER;
    /** 文字にできる値（{@code Console.WriteLine} の引数。表示は {@code object?}）。標準の宣言だけに使う。 */
    public static final Type PRINTABLE = Type.Special.PRINTABLE;
    /** {@code StringBuilder}（PC-6h）。 */
    public static final Type BUILDER = Type.Special.BUILDER;

    private Types() {
    }

    // ==================================================================
    // 組み立て
    // ==================================================================

    /**
     * 和の型。入れ子を平らにし、重複・{@code NEVER} を除く。1 つなら そのもの。
     * int と double が並ぶと double に、char と int なら int にまとめる（C# の共通の型: char は int に、int は double に暗黙に変わる）。
     */
    public static Type union(Iterable<Type> types) {
        Set<Type> members = new LinkedHashSet<>();
        for (Type t : types) addFlattened(members, t);
        if (members.contains(ERROR)) return ERROR;
        // 文字列リテラルは string に含まれる
        if (members.contains(STRING)) members.removeIf(t -> t instanceof Type.StringLiteral);
        if (members.contains(DOUBLE)) members.remove(INT);
        if (members.contains(DOUBLE) || members.contains(INT)) members.remove(CHAR);
        if (members.size() > 1) members.remove(NEVER);
        if (members.isEmpty()) return NEVER;
        if (members.size() == 1) return members.iterator().next();
        return new Type.Union(members);
    }

    public static Type union(Type... types) {
        return union(List.of(types));
    }

    private static void addFlattened(Set<Type> out, Type t) {
        if (t instanceof Type.Union u) out.addAll(u.members());
        else out.add(t);
    }

    public static Type nullable(Type t) {
        return union(t, NULL);
    }

    public static boolean isNullable(Type t) {
        return t == NULL || (t instanceof Type.Union u && u.members().contains(NULL));
    }

    public static boolean isNumeric(Type t) {
        return t == INT || t == DOUBLE;
    }

    /** 数として計算できる型（char は int になる。PC-6h）。 */
    public static boolean isArithmetic(Type t) {
        return isNumeric(t) || t == CHAR;
    }

    /** null を除いた型。 */
    public static Type nonNull(Type t) {
        if (t instanceof Type.Union u) {
            List<Type> rest = new ArrayList<>();
            for (Type m : u.members()) if (m != NULL) rest.add(m);
            return union(rest);
        }
        return t == NULL ? NEVER : t;
    }

    /** 変数に入れるときの型（文字列リテラルを string に広げる）。 */
    public static Type widen(Type t) {
        return switch (t) {
            case Type.StringLiteral s -> STRING;
            case Type.Union u -> {
                List<Type> out = new ArrayList<>();
                for (Type m : u.members()) out.add(widen(m));
                yield union(out);
            }
            case Type.Array a -> new Type.Array(widen(a.element()));
            case Type.ListOf l -> new Type.ListOf(widen(l.element()));
            case Type.Seq q -> new Type.Seq(widen(q.element()), q.ordered());
            case Type.Coll c -> new Type.Coll(c.kind(), widen(c.element()));
            // 名前のある record の項目は宣言の型そのもの（広げる所がない。自分を項目に持つ record を辿らない）
            case Type.Obj o when o.name() == null -> {
                java.util.LinkedHashMap<String, Type.Field> fields = new java.util.LinkedHashMap<>();
                o.fields().forEach((k, f) -> fields.put(k, new Type.Field(widen(f.type()), f.optional())));
                yield new Type.Obj(fields);
            }
            default -> t;
        };
    }

    /** {@code NEVER} を含む（空の配列から型が決まらない）か。 */
    public static boolean containsNever(Type t) {
        return switch (t) {
            case Type.Special s -> s == NEVER;
            case Type.Array a -> containsNever(a.element());
            case Type.ListOf l -> containsNever(l.element());
            case Type.Seq q -> containsNever(q.element());
            case Type.Coll c -> containsNever(c.element());
            case Type.MapOf m -> containsNever(m.key()) || containsNever(m.value());
            case Type.PairOf p -> containsNever(p.key()) || containsNever(p.value());
            case Type.Tuple x -> x.elements().stream().anyMatch(Types::containsNever);
            case Type.Union u -> u.members().stream().anyMatch(Types::containsNever);
            case Type.Obj o -> o.name() == null && o.fields().values().stream().anyMatch(f -> containsNever(f.type()));
            default -> false;
        };
    }

    // ==================================================================
    // 表示
    // ==================================================================

    /** C# の書き方で表示する（{@code int?}・{@code Entity[]}・{@code Func<Entity, bool>}・{@code Task<int>}）。 */
    /** record の項目（{@code { int X; int Y; int Z; }}。台帳の目録と文書に使う）。 */
    public static String displayFields(Type.Obj o) {
        if (o.fields().isEmpty()) return "{ }";
        StringBuilder sb = new StringBuilder("{ ");
        for (Map.Entry<String, Type.Field> e : o.fields().entrySet()) {
            sb.append(display(e.getValue().type())).append(' ').append(e.getKey()).append("; ");
        }
        return sb.append('}').toString();
    }

    public static String display(Type t) {
        return switch (t) {
            case Type.Prim p -> p.display();
            case Type.Special s -> s.display();
            case Type.StringLiteral s -> com.nishiyu.lunex.script.lang.syntax.Formatter.quote(s.value());
            case Type.Array a -> display(a.element()) + "[]";
            case Type.ListOf l -> "List<" + display(l.element()) + ">";
            case Type.Seq q -> (q.ordered() ? "IOrderedEnumerable<" : "IEnumerable<") + display(q.element()) + ">";
            case Type.Coll c -> c.kind().text() + "<" + display(c.element()) + ">";
            case Type.MapOf m -> "Dictionary<" + display(m.key()) + ", " + display(m.value()) + ">";
            case Type.PairOf p -> "KeyValuePair<" + display(p.key()) + ", " + display(p.value()) + ">";
            case Type.Tuple x -> {
                StringBuilder sb = new StringBuilder("(");
                for (int i = 0; i < x.elements().size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(display(x.elements().get(i)));
                    if (x.names().get(i) != null) sb.append(' ').append(x.names().get(i));
                }
                yield sb.append(')').toString();
            }
            case Type.Task task -> task.result() == VOID ? "Task" : "Task<" + display(task.result()) + ">";
            case Type.Obj o when o.name() != null -> o.name();
            case Type.Obj o -> displayFields(o);
            case Type.Function f -> displayFunction(f);
            case Type.Event e -> "event " + displayFunction(e.handler());
            case Type.Overloads o -> display(o.signatures().get(0)) + (o.signatures().size() > 1 ? " (+" + (o.signatures().size() - 1) + ")" : "");
            case Type.Union u -> {
                List<Type> rest = new ArrayList<>(u.members());
                boolean nullable = rest.remove(NULL);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < rest.size(); i++) {
                    if (i > 0) sb.append(" | ");
                    sb.append(display(rest.get(i)));
                }
                if (!nullable) yield sb.toString();
                yield rest.size() > 1 ? "(" + sb + ")?" : sb + "?";
            }
            case Type.TypeVar v -> v.name();
            case Type.Opaque o -> o.name();
            case Type.EnumType e -> e.name();
            case Type.TypeName n -> display(n.type());
            case Type.Library l -> l.name();
        };
    }

    /** 引数に名前の要らない関数は {@code Func<…>}・{@code Action<…>}、省ける引数などがあれば {@code 結果 (型 名前, …)}。 */
    private static String displayFunction(Type.Function f) {
        boolean simple = f.typeParams().isEmpty() && f.params().stream().noneMatch(p -> p.optional() || p.rest() || p.out());
        StringBuilder sb = new StringBuilder();
        if (f.observer()) sb.append("observe ");
        if (simple) {
            boolean action = f.result() == VOID;
            sb.append(f.delegate() != null ? f.delegate() : action ? "Action" : "Func");
            List<String> parts = new ArrayList<>();
            for (Type.Param p : f.params()) parts.add(display(p.type()));
            if (!action) parts.add(display(f.result()));
            if (!parts.isEmpty()) sb.append('<').append(String.join(", ", parts)).append('>');
            return sb.toString();
        }
        if (!f.typeParams().isEmpty()) {
            sb.append('<');
            for (int i = 0; i < f.typeParams().size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(f.typeParams().get(i).name());
            }
            sb.append("> ");
        }
        sb.append(display(f.result())).append(" (");
        for (int i = 0; i < f.params().size(); i++) {
            Type.Param p = f.params().get(i);
            if (i > 0) sb.append(", ");
            if (p.rest()) sb.append("params ");
            if (p.out()) sb.append("out ");
            sb.append(display(p.type())).append(' ').append(p.name());
            if (p.optional()) sb.append(" = …");
        }
        return sb.append(')').toString();
    }

    // ==================================================================
    // 代入可能性
    // ==================================================================

    /**
     * {@code from} の値を {@code to} の場所に入れられるか。{@code json} は境界の検査付きでどの値の型にもなれる。
     * 数値は char → int → double だけ暗黙に変わる（逆は {@code (int)x} と書く）。
     */
    public static boolean isAssignable(Type from, Type to) {
        if (from.equals(to) || from == ERROR || to == ERROR || from == NEVER) return true;
        if (from instanceof Type.Union u) {
            for (Type m : u.members()) if (!isAssignable(m, to)) return false;
            return true;
        }
        if (to instanceof Type.Union u) {
            for (Type m : u.members()) if (isAssignable(from, m)) return true;
            return false;
        }
        if (from == JSON) return isJsonTarget(to);
        if (to == JSON) return isJsonCompatible(from);
        if (to == PRINTABLE) return isPrintable(from);
        return switch (to) {
            case Type.Prim p -> (p == STRING && from instanceof Type.StringLiteral) || (p == DOUBLE && (from == INT || from == CHAR))
                    || (p == INT && from == CHAR);
            case Type.Array a -> from instanceof Type.Array fa && invariant(fa.element(), a.element());
            case Type.ListOf l -> from instanceof Type.ListOf fl && invariant(fl.element(), l.element());
            case Type.Coll c -> from instanceof Type.Coll fc && fc.kind() == c.kind() && invariant(fc.element(), c.element());
            // IEnumerable<T> は配列・List<T>・並びを読むだけ（要素の型は同じものに限る。C# の共変性は扱わない）
            // IOrderedEnumerable<T> には OrderBy の結果だけを渡せる
            case Type.Seq q -> switch (from) {
                case Type.Array fa -> !q.ordered() && invariant(fa.element(), q.element());
                case Type.ListOf fl -> !q.ordered() && invariant(fl.element(), q.element());
                case Type.Coll fc -> !q.ordered() && invariant(fc.element(), q.element());
                case Type.Seq fq -> (fq.ordered() || !q.ordered()) && invariant(fq.element(), q.element());
                // Dictionary<K, V> は IEnumerable<KeyValuePair<K, V>>（PC-6e）
                case Type.MapOf fm -> !q.ordered() && invariant(new Type.PairOf(fm.key(), fm.value()), q.element());
                default -> false;
            };
            case Type.MapOf m -> from instanceof Type.MapOf fm && invariant(fm.key(), m.key()) && invariant(fm.value(), m.value());
            case Type.PairOf p -> from instanceof Type.PairOf fp && sameType(fp, p);
            case Type.Tuple x -> from instanceof Type.Tuple fx && tupleAssignable(fx, x);
            case Type.Task t -> from instanceof Type.Task ft && (t.result() == VOID || ft.result() == VOID
                    ? isAssignable(ft.result(), t.result()) : invariant(ft.result(), t.result()));
            // record は名前で区別する（C# と同じ）。無名の形だけ構造で比べる
            case Type.Obj o when o.name() != null -> from instanceof Type.Obj fo && o.name().equals(fo.name());
            case Type.Obj o -> from instanceof Type.Obj fo && objectAssignable(fo, o);
            case Type.Opaque o -> from instanceof Type.Opaque fo && !o.isNamespace() && fo.isSubtypeOf(o);
            case Type.Function f -> switch (from) {
                case Type.Function ff -> functionAssignable(ff, f);
                case Type.Overloads ov -> ov.signatures().stream().anyMatch(s -> functionAssignable(s, f));
                default -> false;
            };
            default -> false;
        };
    }

    /**
     * タプルは要素ごとに入れられるとき（名前は問わない。int → double の変換を含む。C# と同じ）。要素の中に dynamic があるときは、
     * 要素ごとの検査を実行時にしないので、同じ型だけ（C# は dynamic の要素を変えられる。Lunex の方が狭い）。
     */
    private static boolean tupleAssignable(Type.Tuple from, Type.Tuple to) {
        if (from.elements().size() != to.elements().size()) return false;
        if (sameType(from, to)) return true;
        for (int i = 0; i < from.elements().size(); i++) {
            Type a = from.elements().get(i);
            Type b = to.elements().get(i);
            if (sameType(a, b)) continue;
            if (containsDynamic(a) || containsDynamic(b) || !isAssignable(a, b)) return false;
        }
        return true;
    }

    /** タプルの要素の名前を除いて同じ型か（C# の恒等変換）。 */
    public static boolean sameType(Type a, Type b) {
        return a.equals(b) || withoutNames(a).equals(withoutNames(b));
    }

    /** 型の中のタプルの要素の名前をすべて除いた型。 */
    public static Type withoutNames(Type t) {
        return mapNames(t, null);
    }

    /**
     * 名前を除いて同じ 2 つの型の共通の型（C# の最適な共通の型と同じく、両方で同じ名前だけを残す。
     * {@code c ? (X: 1, Z: 2) : (0, 0)} は {@code (int, int)}）。
     */
    public static Type mergeNames(Type a, Type b) {
        return a.equals(b) || !sameType(a, b) ? a : mapNames(a, b);
    }

    /** {@code other} が null なら名前をすべて除き、そうでなければ（同じ形の型）名前の違う所だけを除く。 */
    private static Type mapNames(Type t, Type other) {
        return switch (t) {
            case Type.Array a -> new Type.Array(mapNames(a.element(), other instanceof Type.Array o ? o.element() : null));
            case Type.ListOf l -> new Type.ListOf(mapNames(l.element(), other instanceof Type.ListOf o ? o.element() : null));
            case Type.Seq q -> new Type.Seq(mapNames(q.element(), other instanceof Type.Seq o ? o.element() : null), q.ordered());
            case Type.Coll c -> new Type.Coll(c.kind(), mapNames(c.element(), other instanceof Type.Coll o ? o.element() : null));
            case Type.MapOf m -> {
                Type.MapOf o = other instanceof Type.MapOf x ? x : null;
                yield new Type.MapOf(mapNames(m.key(), o == null ? null : o.key()), mapNames(m.value(), o == null ? null : o.value()));
            }
            case Type.PairOf p -> {
                Type.PairOf o = other instanceof Type.PairOf x ? x : null;
                yield new Type.PairOf(mapNames(p.key(), o == null ? null : o.key()), mapNames(p.value(), o == null ? null : o.value()));
            }
            case Type.Task task -> new Type.Task(mapNames(task.result(), other instanceof Type.Task o ? o.result() : null));
            case Type.Tuple x -> {
                Type.Tuple o = other instanceof Type.Tuple y && y.elements().size() == x.elements().size() ? y : null;
                List<Type> elements = new ArrayList<>();
                List<String> names = new ArrayList<>();
                for (int i = 0; i < x.elements().size(); i++) {
                    elements.add(mapNames(x.elements().get(i), o == null ? null : o.elements().get(i)));
                    String n = x.names().get(i);
                    names.add(o != null && n != null && n.equals(o.names().get(i)) ? n : null);
                }
                yield new Type.Tuple(elements, names);
            }
            case Type.Union u -> {
                Type o = other instanceof Type.Union ? nonNull(other) : null;
                List<Type> out = new ArrayList<>();
                for (Type m : u.members()) out.add(m == NULL ? m : mapNames(m, u.members().size() == 2 ? o : null));
                yield union(out);
            }
            case Type.Function f -> {
                Type.Function o = other instanceof Type.Function g && g.params().size() == f.params().size() ? g : null;
                List<Type.Param> params = new ArrayList<>();
                for (int i = 0; i < f.params().size(); i++) {
                    Type.Param p = f.params().get(i);
                    params.add(new Type.Param(p.name(), mapNames(p.type(), o == null ? null : o.params().get(i).type()), p.optional(), p.rest(), p.out()));
                }
                yield new Type.Function(f.typeParams(), params, mapNames(f.result(), o == null ? null : o.result()), f.observer(), f.delegate());
            }
            default -> t;
        };
    }

    /** 型の中に dynamic があるか（名前のある record の項目は見ない）。 */
    public static boolean containsDynamic(Type t) {
        return switch (t) {
            case Type.Special s -> s == JSON;
            case Type.Array a -> containsDynamic(a.element());
            case Type.ListOf l -> containsDynamic(l.element());
            case Type.Seq q -> containsDynamic(q.element());
            case Type.Coll c -> containsDynamic(c.element());
            case Type.MapOf m -> containsDynamic(m.key()) || containsDynamic(m.value());
            case Type.PairOf p -> containsDynamic(p.key()) || containsDynamic(p.value());
            case Type.Tuple x -> x.elements().stream().anyMatch(Types::containsDynamic);
            case Type.Task task -> containsDynamic(task.result());
            case Type.Union u -> u.members().stream().anyMatch(Types::containsDynamic);
            case Type.Function f -> containsDynamic(f.result()) || f.params().stream().anyMatch(p -> containsDynamic(p.type()));
            default -> false;
        };
    }

    /**
     * タプルを含む型の大きさの上限（{@link #size}）。{@code var b = (a, a); var c = (b, b); …} のように書いた量に対して指数で膨らむ型を、
     * 検査器が扱いきれなくなる前に止める。
     */
    public static final int MAX_TUPLE_SIZE = 256;

    /** 型の中の葉の数（{@link #MAX_TUPLE_SIZE} を超えたらそこで数えるのをやめる）。 */
    public static int size(Type t) {
        return switch (t) {
            case Type.Array a -> size(a.element());
            case Type.ListOf l -> size(l.element());
            case Type.Seq q -> size(q.element());
            case Type.Coll c -> size(c.element());
            case Type.Task task -> size(task.result());
            case Type.MapOf m -> size(m.key()) + size(m.value());
            case Type.PairOf p -> size(p.key()) + size(p.value());
            case Type.Union u -> u.members().stream().mapToInt(m -> m == NULL ? 0 : size(m)).sum();
            case Type.Function f -> size(f.result()) + f.params().stream().mapToInt(p -> size(p.type())).sum();
            case Type.Tuple x -> {
                int n = 0;
                for (Type e : x.elements()) {
                    n += size(e);
                    if (n > MAX_TUPLE_SIZE) break;
                }
                yield n;
            }
            default -> 1;
        };
    }

    /** null になりうるタプル・KeyValuePair（C# の {@code Nullable<T>}。null でないと確かめても T にはならない）か。 */
    public static boolean isNullableStruct(Type t) {
        return t != null && isNullable(t) && isStruct(nonNull(t));
    }

    public static boolean isStruct(Type t) {
        return t instanceof Type.Tuple || t instanceof Type.PairOf;
    }

    /** int の値を double に、char の値を int・double にする所があるか（タプルの要素を含む。{@code (int, int)} を {@code (double, double)} に入れるとき）。 */
    public static boolean needsConversion(Type from, Type to) {
        Type f = nonNull(widen(from));
        Type t = nonNull(to);
        if ((f == INT || f == CHAR) && t == DOUBLE || f == CHAR && t == INT) return true;
        if (!(f instanceof Type.Tuple a) || !(t instanceof Type.Tuple b) || a.elements().size() != b.elements().size()) return false;
        for (int i = 0; i < a.elements().size(); i++) if (needsConversion(a.elements().get(i), b.elements().get(i))) return true;
        return false;
    }

    /** 配列・Map の要素は書き換えられるので、両方向に代入できるときだけ同じとみなす。 */
    private static boolean invariant(Type a, Type b) {
        // string.Join の enum・record の並び（IEnumerable<object?> の要素はこの 2 つだけ。数・文字列は専用の形がある。PC-6a・PC-6d）
        if (b == PRINTABLE) return a instanceof Type.EnumType || ((a instanceof Type.Obj || isStruct(a)) && isPrintable(a));
        return a == NEVER || b == NEVER || (isAssignable(a, b) && isAssignable(b, a));
    }

    private static boolean objectAssignable(Type.Obj from, Type.Obj to) {
        for (Map.Entry<String, Type.Field> e : to.fields().entrySet()) {
            Type.Field have = from.fields().get(e.getKey());
            if (have == null) {
                if (!e.getValue().optional()) return false;
                continue;
            }
            if (have.optional() && !e.getValue().optional()) return false;
            if (!isAssignable(have.type(), e.getValue().type())) return false;
        }
        return true;
    }

    private static boolean functionAssignable(Type.Function from, Type.Function to) {
        if (to.observer() && !from.observer()) return false;
        // デリゲートの型は名前で区別する（C# と同じ。ラムダとメソッドは名前を持たず、どれにもなれる）
        if (from.delegate() != null && to.delegate() != null && !from.delegate().equals(to.delegate())) return false;
        // 引数の数は合わせる（C# と同じ。省ける引数は足りなくてよい）
        if (!to.hasRest() && !from.hasRest()) {
            if (from.requiredCount() > to.params().size() || from.params().size() < to.params().size()) return false;
        }
        int n = Math.max(from.params().size(), to.params().size());
        for (int i = 0; i < n; i++) {
            Type mine = from.paramTypeAt(i);
            Type theirs = to.paramTypeAt(i);
            if (mine == null || theirs == null) continue;
            if (!variant(theirs, mine)) return false;
        }
        // 値を返す関数を Action に渡すのは、値を捨てられる式のラムダだけ（検査器が文脈で決める）
        return variant(from.result(), to.result());
    }

    /**
     * デリゲートの引数・戻り値の変換。C# と同じく値の型は同じ型だけ（{@code int} を返すメソッドを {@code Func<double>} に入れると、呼んだ側が
     * 変換しないまま double として読む）。
     */
    private static boolean variant(Type from, Type to) {
        if (from == ERROR || to == ERROR || from == JSON || to == JSON || containsTypeVar(from) || containsTypeVar(to)) return isAssignable(from, to);
        if (isValueType(nonNull(widen(from))) || isValueType(nonNull(to))) return sameType(widen(from), to);
        return isAssignable(from, to);
    }

    /** 文字にできる値の型（数・bool・文字列・{@code dynamic}・null と、それらの {@code T?}）。{@code Console.WriteLine} と文字列の連結・埋め込み。 */
    /** {@code Dictionary} の鍵にできる型（値で比べられる int・double・bool・string・char・enum と、それらのタプル。総称の型の変数も）。 */
    public static boolean isDictionaryKey(Type t) {
        // タプルは要素がすべて鍵にできる型（null になりうる型も可）なら値で比べられる（PC-6e）
        if (t instanceof Type.Tuple x) return x.elements().stream().allMatch(e -> isDictionaryKey(nonNull(e)));
        return t == INT || t == DOUBLE || t == BOOL || t == STRING || t == CHAR || t == ERROR || t instanceof Type.TypeVar || t instanceof Type.EnumType;
    }

    public static boolean isPrintable(Type t) {
        return isPrintable(t, Set.of());
    }

    /** {@code visiting} は調べている途中の record の名前（自分を項目に持つ record は、ほかの項目で決まる）。 */
    private static boolean isPrintable(Type t, Set<String> visiting) {
        return switch (t) {
            case Type.Prim p -> true;
            case Type.StringLiteral s -> true;
            case Type.Special s -> s == NULL || s == JSON || s == ERROR || s == NEVER || s == PRINTABLE || s == BUILDER;
            case Type.Union u -> u.members().stream().allMatch(m -> isPrintable(m, visiting));
            // enum は C# と同じく項目の名前（定義にない値なら数）の文字になる
            case Type.EnumType e -> true;
            // タプルは (1, a)、KeyValuePair は [k, v] の形（PC-6e）
            case Type.Tuple x -> x.elements().stream().allMatch(e -> isPrintable(e, visiting));
            case Type.PairOf p -> isPrintable(p.key(), visiting) && isPrintable(p.value(), visiting);
            // record は C# と同じく Pos { X = 1, Y = 2, Z = 3 } の形の文字になる（項目がすべて文字にできるときだけ。
            // 配列の項目は C# では System.String[] のような型の名前になり、Lunex の実行時にはその名前がないため）
            case Type.Obj o -> {
                if (o.name() == null) yield false;
                if (visiting.contains(o.name())) yield true;
                Set<String> inner = with(visiting, o.name());
                yield o.fields().values().stream().allMatch(f -> isPrintable(f.type(), inner));
            }
            default -> false;
        };
    }

    /** dynamic の値を検査して入れられる型（ゲームの値・関数・Task は外から来ない）。 */
    public static boolean isJsonTarget(Type to) {
        return isJsonTarget(to, Set.of());
    }

    private static Set<String> with(Set<String> names, String name) {
        Set<String> out = new java.util.HashSet<>(names);
        out.add(name);
        return out;
    }

    private static boolean isJsonTarget(Type to, Set<String> visiting) {
        return switch (to) {
            case Type.Prim p -> p != CHAR; // JSON に文字の型はない（PC-6h）
            case Type.Special s -> s == NULL || s == JSON || s == ERROR || s == PRINTABLE;
            case Type.StringLiteral s -> true;
            case Type.Array a -> isJsonTarget(a.element(), visiting);
            case Type.ListOf l -> isJsonTarget(l.element(), visiting);
            case Type.Seq q -> isJsonTarget(q.element(), visiting);
            case Type.MapOf m -> m.key() == STRING && isJsonTarget(m.value(), visiting);
            case Type.Obj o -> {
                if (o.name() != null && visiting.contains(o.name())) yield true; // 自分を項目に持つ record
                Set<String> inner = o.name() == null ? visiting : with(visiting, o.name());
                yield o.fields().values().stream().allMatch(f -> isJsonTarget(f.type(), inner));
            }
            case Type.Union u -> u.members().stream().allMatch(m -> isJsonTarget(m, visiting));
            default -> false;
        };
    }

    /** JSON に書ける値の型（{@code dynamic} に入れられる型）。 */
    public static boolean isJsonCompatible(Type from) {
        return from != PRINTABLE && isJsonTarget(from);
    }

    /** {@code ==} で比べて等しくなりうるか（重なりがあるか）。 */
    public static boolean overlaps(Type a, Type b) {
        if (a == JSON && nonNull(b) == CHAR || b == JSON && nonNull(a) == CHAR) return false; // dynamic に char は入らない（PC-6h）
        if (a == ERROR || b == ERROR || a == JSON || b == JSON || a == NEVER || b == NEVER) return true;
        if (a instanceof Type.Union u) return u.members().stream().anyMatch(m -> overlaps(m, b));
        if (b instanceof Type.Union u) return u.members().stream().anyMatch(m -> overlaps(a, m));
        // KeyValuePair に == はない。タプルは要素の数が同じで、要素ごとに比べられるとき（C# と同じ。名前は問わない。PC-6e）
        if (a instanceof Type.PairOf || b instanceof Type.PairOf) return false;
        if (a instanceof Type.Tuple x && b instanceof Type.Tuple y) {
            if (x.elements().size() != y.elements().size()) return false;
            for (int i = 0; i < x.elements().size(); i++) if (!comparable(x.elements().get(i), y.elements().get(i))) return false;
            return true;
        }
        if (a instanceof Type.Opaque oa && b instanceof Type.Opaque ob) return oa.isSubtypeOf(ob) || ob.isSubtypeOf(oa);
        return isAssignable(a, b) || isAssignable(b, a);
    }

    /** {@code ==} で比べられるか。null とは、タプル・KeyValuePair のほかはどの型でも比べられる（C# と同じ）。 */
    public static boolean comparable(Type a, Type b) {
        if (a == NULL || b == NULL) return !isStruct(a) && !isStruct(b);
        return overlaps(a, b);
    }

    // ==================================================================
    // 型引数
    // ==================================================================

    /** {@code foreach} で読める並び（配列・{@code List<T>}・{@code IEnumerable<T>}・{@code Dictionary<K, V>}・{@code HashSet<T>} など）の要素の型。並びでなければ null（文字列は LINQ に渡せないので含めない）。 */
    public static Type elementOf(Type t) {
        return switch (t) {
            case Type.Array a -> a.element();
            case Type.ListOf l -> l.element();
            case Type.Seq q -> q.element();
            case Type.Coll c -> c.element();
            case Type.MapOf m -> new Type.PairOf(m.key(), m.value());
            default -> null;
        };
    }

    /** 値の型（{@code default} が 0・0.0・false・値 0 の enum で、null にならない）か。C# の {@code default(T)} を返す関数を値の型に使わないために見る。 */
    public static boolean isValueType(Type t) {
        return t == INT || t == DOUBLE || t == BOOL || t == CHAR || t instanceof Type.EnumType || isStruct(t);
    }

    public static boolean containsTypeVar(Type t) {
        return switch (t) {
            case Type.TypeVar v -> true;
            case Type.Array a -> containsTypeVar(a.element());
            case Type.ListOf l -> containsTypeVar(l.element());
            case Type.Seq q -> containsTypeVar(q.element());
            case Type.Coll c -> containsTypeVar(c.element());
            case Type.MapOf m -> containsTypeVar(m.key()) || containsTypeVar(m.value());
            case Type.PairOf p -> containsTypeVar(p.key()) || containsTypeVar(p.value());
            case Type.Tuple x -> x.elements().stream().anyMatch(Types::containsTypeVar);
            case Type.Task task -> containsTypeVar(task.result());
            case Type.Union u -> u.members().stream().anyMatch(Types::containsTypeVar);
            case Type.Obj o -> o.name() == null && o.fields().values().stream().anyMatch(f -> containsTypeVar(f.type()));
            case Type.Function f -> containsTypeVar(f.result()) || f.params().stream().anyMatch(p -> containsTypeVar(p.type()));
            default -> false;
        };
    }

    /** 型引数を置き換える（決まっていない型引数はそのまま）。 */
    public static Type substitute(Type t, Map<Type.TypeVar, Type> bindings) {
        if (bindings.isEmpty()) return t;
        return switch (t) {
            case Type.TypeVar v -> bindings.getOrDefault(v, v);
            case Type.Array a -> new Type.Array(substitute(a.element(), bindings));
            case Type.ListOf l -> new Type.ListOf(substitute(l.element(), bindings));
            case Type.Seq q -> new Type.Seq(substitute(q.element(), bindings), q.ordered());
            case Type.Coll c -> new Type.Coll(c.kind(), substitute(c.element(), bindings));
            case Type.MapOf m -> new Type.MapOf(substitute(m.key(), bindings), substitute(m.value(), bindings));
            case Type.PairOf p -> new Type.PairOf(substitute(p.key(), bindings), substitute(p.value(), bindings));
            case Type.Tuple x -> new Type.Tuple(x.elements().stream().map(e -> substitute(e, bindings)).toList(), x.names());
            case Type.Task task -> new Type.Task(substitute(task.result(), bindings));
            case Type.Union u -> {
                List<Type> out = new ArrayList<>();
                for (Type m : u.members()) out.add(substitute(m, bindings));
                yield union(out);
            }
            case Type.Obj o when o.name() == null -> {
                java.util.LinkedHashMap<String, Type.Field> fields = new java.util.LinkedHashMap<>();
                o.fields().forEach((k, f) -> fields.put(k, new Type.Field(substitute(f.type(), bindings), f.optional())));
                yield new Type.Obj(fields);
            }
            case Type.Function f -> {
                List<Type.Param> params = new ArrayList<>();
                for (Type.Param p : f.params()) params.add(new Type.Param(p.name(), substitute(p.type(), bindings), p.optional(), p.rest(), p.out()));
                List<Type.TypeVar> remaining = new ArrayList<>(f.typeParams());
                remaining.removeIf(bindings::containsKey);
                yield new Type.Function(remaining, params, substitute(f.result(), bindings), f.observer(), f.delegate());
            }
            case Type.Overloads o -> {
                List<Type.Function> sigs = new ArrayList<>();
                for (Type.Function f : o.signatures()) sigs.add((Type.Function) substitute(f, bindings));
                yield new Type.Overloads(sigs);
            }
            default -> t;
        };
    }

    /**
     * {@code pattern}（型引数を含む宣言の型）と実際の型を照らして、型引数を決める。
     * 既に決まった型引数は変えない（食い違いは後の代入検査で見つける）。
     */
    public static void unify(Type pattern, Type actual, Map<Type.TypeVar, Type> bindings) {
        if (actual == ERROR || actual == NEVER) return;
        switch (pattern) {
            case Type.TypeVar v -> {
                if (!bindings.containsKey(v)) bindings.put(v, widen(actual));
            }
            case Type.Array a -> {
                if (actual instanceof Type.Array b) unify(a.element(), b.element(), bindings);
            }
            case Type.ListOf l -> {
                if (actual instanceof Type.ListOf b) unify(l.element(), b.element(), bindings);
            }
            case Type.Coll c -> {
                if (actual instanceof Type.Coll b) unify(c.element(), b.element(), bindings);
            }
            case Type.Seq q -> {
                Type e = elementOf(actual);
                if (e != null) unify(q.element(), e, bindings);
            }
            case Type.MapOf m -> {
                if (actual instanceof Type.MapOf b) {
                    unify(m.key(), b.key(), bindings);
                    unify(m.value(), b.value(), bindings);
                }
            }
            case Type.PairOf p -> {
                if (actual instanceof Type.PairOf b) {
                    unify(p.key(), b.key(), bindings);
                    unify(p.value(), b.value(), bindings);
                }
            }
            case Type.Tuple x -> {
                if (actual instanceof Type.Tuple b && b.elements().size() == x.elements().size()) {
                    for (int i = 0; i < x.elements().size(); i++) unify(x.elements().get(i), b.elements().get(i), bindings);
                }
            }
            case Type.Task task -> {
                if (actual instanceof Type.Task b) unify(task.result(), b.result(), bindings);
            }
            case Type.Function f -> {
                if (actual instanceof Type.Function g) {
                    for (int i = 0; i < Math.min(f.params().size(), g.params().size()); i++) {
                        unify(f.params().get(i).type(), g.params().get(i).type(), bindings);
                    }
                    unify(f.result(), g.result(), bindings);
                }
            }
            case Type.Union u -> {
                // T | null に X | null を照らすと T = X
                List<Type.TypeVar> vars = new ArrayList<>();
                List<Type> concrete = new ArrayList<>();
                for (Type m : u.members()) {
                    if (m instanceof Type.TypeVar v) vars.add(v);
                    else concrete.add(m);
                }
                if (vars.size() == 1) {
                    List<Type> rest = new ArrayList<>();
                    Iterable<Type> actualMembers = actual instanceof Type.Union au ? au.members() : List.of(actual);
                    for (Type m : actualMembers) if (!concrete.contains(m)) rest.add(m);
                    if (!rest.isEmpty()) unify(vars.get(0), union(rest), bindings);
                }
            }
            default -> {
            }
        }
    }
}
