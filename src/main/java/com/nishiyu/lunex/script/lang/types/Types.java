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
    public static final Type NULL = Type.Special.NULL;
    public static final Type VOID = Type.Special.VOID;
    public static final Type JSON = Type.Special.JSON;
    public static final Type ERROR = Type.Special.ERROR;
    public static final Type NEVER = Type.Special.NEVER;
    /** 文字にできる値（{@code Console.WriteLine} の引数。表示は {@code object?}）。標準の宣言だけに使う。 */
    public static final Type PRINTABLE = Type.Special.PRINTABLE;

    private Types() {
    }

    // ==================================================================
    // 組み立て
    // ==================================================================

    /**
     * 和の型。入れ子を平らにし、重複・{@code NEVER} を除く。1 つなら そのもの。
     * int と double が並ぶと double にまとめる（C# の共通の型: int は暗黙に double になる）。
     */
    public static Type union(Iterable<Type> types) {
        Set<Type> members = new LinkedHashSet<>();
        for (Type t : types) addFlattened(members, t);
        if (members.contains(ERROR)) return ERROR;
        // 文字列リテラルは string に含まれる
        if (members.contains(STRING)) members.removeIf(t -> t instanceof Type.StringLiteral);
        if (members.contains(DOUBLE)) members.remove(INT);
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
            case Type.MapOf m -> containsNever(m.key()) || containsNever(m.value());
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
            case Type.MapOf m -> "Dictionary<" + display(m.key()) + ", " + display(m.value()) + ">";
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
        };
    }

    /** 引数に名前の要らない関数は {@code Func<…>}・{@code Action<…>}、省ける引数などがあれば {@code 結果 (型 名前, …)}。 */
    private static String displayFunction(Type.Function f) {
        boolean simple = f.typeParams().isEmpty() && f.params().stream().noneMatch(p -> p.optional() || p.rest());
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
     * 数値は int → double だけ暗黙に変わる（逆は {@code (int)x} と書く）。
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
            case Type.Prim p -> (p == STRING && from instanceof Type.StringLiteral) || (p == DOUBLE && from == INT);
            case Type.Array a -> from instanceof Type.Array fa && invariant(fa.element(), a.element());
            case Type.ListOf l -> from instanceof Type.ListOf fl && invariant(fl.element(), l.element());
            // IEnumerable<T> は配列・List<T>・並びを読むだけ（要素の型は同じものに限る。C# の共変性は扱わない）
            // IOrderedEnumerable<T> には OrderBy の結果だけを渡せる
            case Type.Seq q -> switch (from) {
                case Type.Array fa -> !q.ordered() && invariant(fa.element(), q.element());
                case Type.ListOf fl -> !q.ordered() && invariant(fl.element(), q.element());
                case Type.Seq fq -> (fq.ordered() || !q.ordered()) && invariant(fq.element(), q.element());
                default -> false;
            };
            case Type.MapOf m -> from instanceof Type.MapOf fm && invariant(fm.key(), m.key()) && invariant(fm.value(), m.value());
            case Type.Task t -> from instanceof Type.Task ft && isAssignable(ft.result(), t.result());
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

    /** 配列・Map の要素は書き換えられるので、両方向に代入できるときだけ同じとみなす。 */
    private static boolean invariant(Type a, Type b) {
        // string.Join の enum・record の並び（IEnumerable<object?> の要素はこの 2 つだけ。数・文字列は専用の形がある。PC-6a・PC-6d）
        if (b == PRINTABLE) return a instanceof Type.EnumType || (a instanceof Type.Obj && isPrintable(a));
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
            if (!isAssignable(theirs, mine)) return false;
        }
        // 値を返す関数を Action に渡すのは、値を捨てられる式のラムダだけ（検査器が文脈で決める）
        return isAssignable(from.result(), to.result());
    }

    /** 文字にできる値の型（数・bool・文字列・{@code dynamic}・null と、それらの {@code T?}）。{@code Console.WriteLine} と文字列の連結・埋め込み。 */
    /** {@code Dictionary} の鍵にできる型（値で比べられる int・double・bool・string。総称の型の変数も）。 */
    public static boolean isDictionaryKey(Type t) {
        return t == INT || t == DOUBLE || t == BOOL || t == STRING || t == ERROR || t instanceof Type.TypeVar || t instanceof Type.EnumType;
    }

    public static boolean isPrintable(Type t) {
        return isPrintable(t, Set.of());
    }

    /** {@code visiting} は調べている途中の record の名前（自分を項目に持つ record は、ほかの項目で決まる）。 */
    private static boolean isPrintable(Type t, Set<String> visiting) {
        return switch (t) {
            case Type.Prim p -> true;
            case Type.StringLiteral s -> true;
            case Type.Special s -> s == NULL || s == JSON || s == ERROR || s == NEVER || s == PRINTABLE;
            case Type.Union u -> u.members().stream().allMatch(m -> isPrintable(m, visiting));
            // enum は C# と同じく項目の名前（定義にない値なら数）の文字になる
            case Type.EnumType e -> true;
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
            case Type.Prim p -> true;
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
        if (a == ERROR || b == ERROR || a == JSON || b == JSON || a == NEVER || b == NEVER) return true;
        if (a instanceof Type.Union u) return u.members().stream().anyMatch(m -> overlaps(m, b));
        if (b instanceof Type.Union u) return u.members().stream().anyMatch(m -> overlaps(a, m));
        if (a instanceof Type.Opaque oa && b instanceof Type.Opaque ob) return oa.isSubtypeOf(ob) || ob.isSubtypeOf(oa);
        return isAssignable(a, b) || isAssignable(b, a);
    }

    // ==================================================================
    // 型引数
    // ==================================================================

    /** {@code foreach} で読める並び（配列・{@code List<T>}・{@code IEnumerable<T>}）の要素の型。並びでなければ null。 */
    public static Type elementOf(Type t) {
        return switch (t) {
            case Type.Array a -> a.element();
            case Type.ListOf l -> l.element();
            case Type.Seq q -> q.element();
            default -> null;
        };
    }

    /** 値の型（{@code default} が 0・0.0・false・値 0 の enum で、null にならない）か。C# の {@code default(T)} を返す関数を値の型に使わないために見る。 */
    public static boolean isValueType(Type t) {
        return t == INT || t == DOUBLE || t == BOOL || t instanceof Type.EnumType;
    }

    public static boolean containsTypeVar(Type t) {
        return switch (t) {
            case Type.TypeVar v -> true;
            case Type.Array a -> containsTypeVar(a.element());
            case Type.ListOf l -> containsTypeVar(l.element());
            case Type.Seq q -> containsTypeVar(q.element());
            case Type.MapOf m -> containsTypeVar(m.key()) || containsTypeVar(m.value());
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
            case Type.MapOf m -> new Type.MapOf(substitute(m.key(), bindings), substitute(m.value(), bindings));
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
                for (Type.Param p : f.params()) params.add(new Type.Param(p.name(), substitute(p.type(), bindings), p.optional(), p.rest()));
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
