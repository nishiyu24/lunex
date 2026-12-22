package com.nishiyu.lunex.script.lang.types;

import com.nishiyu.lunex.script.lang.DiagCode;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.syntax.Ast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 型（{@link Ast.TypeNode}）を {@link Type} にする。名前は組み込みの型・宣言の型・型引数の順に探す。
 * {@code Func<A, R>}・{@code Action<A>} は関数型、{@code Task} は {@code Task<void>}、{@code T?} は {@code T | null}。
 * {@code List<T>}・{@code IEnumerable<T>}・{@code Dictionary<K, V>}・{@code dynamic} は PC-2 の標準の型。
 * 旧名（{@code Map<K, V>}・{@code json}）は新しい名前を示して誤りにし、新しい型として読み続ける。
 * {@code void} は戻り値（{@code Func} の最後の型引数は除く）にだけ書ける。
 */
public final class TypeResolver {

    private static int nextVarId;

    private final Map<String, Type> named;
    private final Consumer<Diagnostic> report;

    public TypeResolver(Map<String, Type> named, Consumer<Diagnostic> report) {
        this.named = named;
        this.report = report;
    }

    static synchronized Type.TypeVar freshVar(String name) {
        return new Type.TypeVar(name, ++nextVarId);
    }

    public Type resolve(Ast.TypeNode node) {
        return resolve(node, Map.of());
    }

    public Type resolve(Ast.TypeNode node, Map<String, Type> env) {
        Type t = resolveInner(node, env);
        if (t == Types.VOID && !allowVoid) {
            report.accept(Diagnostic.of(DiagCode.VOID_VALUE, node.span()));
            return Types.ERROR;
        }
        return t;
    }

    private boolean allowVoid;

    /** 戻り値の型（{@code void} を許す）。 */
    public Type resolveResult(Ast.TypeNode node, Map<String, Type> env) {
        boolean saved = allowVoid;
        allowVoid = true;
        try {
            return resolveInner(node, env);
        } finally {
            allowVoid = saved;
        }
    }

    /** {@code using System.Text;} がないか（{@code StringBuilder} に要る。C# の暗黙の using にない。PC-6h）。 */
    private java.util.function.BooleanSupplier textNamespaceMissing = () -> false;

    public TypeResolver requireTextNamespace(java.util.function.BooleanSupplier missing) {
        this.textNamespaceMissing = missing;
        return this;
    }

    /** 補助クラスの中の型（{@code Storage.Kind}）の探し方。見つからなければ診断して {@code ERROR}（PC-7）。 */
    private java.util.function.Function<Ast.NamedType, Type> qualified = n -> null;

    public TypeResolver qualified(java.util.function.Function<Ast.NamedType, Type> lookup) {
        this.qualified = lookup;
        return this;
    }

    public Type resolveResult(Ast.TypeNode node) {
        return resolveResult(node, Map.of());
    }

    private Type resolveInner(Ast.TypeNode node, Map<String, Type> env) {
        boolean saved = allowVoid;
        // 型の中の型（配列の要素・型引数など）は void にならない。Func の最後と Task の引数は別に扱う
        if (!(node instanceof Ast.FunctionSig)) allowVoid = false;
        try {
            return switch (node) {
                case Ast.NamedType n -> named(n, env, saved);
                case Ast.ArrayType a -> new Type.Array(resolve(a.element, env));
                case Ast.NullableType n -> {
                    Type inner = resolve(n.inner, env);
                    if (Types.isNullable(inner) && inner != Types.ERROR) {
                        report.accept(Diagnostic.of(DiagCode.UNSUPPORTED_TYPE_SYNTAX, n.span(), "T??"));
                    }
                    yield inner == Types.ERROR ? inner : Types.nullable(inner);
                }
                case Ast.TupleType t -> tuple(t, env);
                case Ast.LiteralType l -> new Type.StringLiteral(l.value);
                case Ast.ObjectType o -> {
                    Map<String, Type.Field> fields = new LinkedHashMap<>();
                    for (Ast.TypeMember m : o.members) {
                        if (fields.containsKey(m.name)) report.accept(Diagnostic.of(DiagCode.DUPLICATE_DECLARATION, m.span(), m.name));
                        Type ft = resolve(m.type, env);
                        fields.put(m.name, new Type.Field(ft, Types.isNullable(ft)));
                    }
                    yield new Type.Obj(fields);
                }
                case Ast.ObservedType o -> {
                    allowVoid = saved;
                    Type inner = resolveInner(o.inner, env);
                    if (inner instanceof Type.Function f) {
                        yield new Type.Function(f.typeParams(), f.params(), f.result(), true, f.delegate());
                    }
                    report.accept(Diagnostic.of(DiagCode.UNSUPPORTED_TYPE_SYNTAX, o.span(), "observe " + Types.display(inner)));
                    yield Types.ERROR;
                }
                case Ast.FunctionSig f -> {
                    Map<String, Type> inner = env;
                    List<Type.TypeVar> vars = new ArrayList<>();
                    if (!f.typeParams.isEmpty()) {
                        inner = new HashMap<>(env);
                        for (Ast.TypeParam p : f.typeParams) {
                            Type.TypeVar v = freshVar(p.name);
                            vars.add(v);
                            inner.put(p.name, v);
                        }
                    }
                    List<Type.Param> params = new ArrayList<>();
                    for (Ast.TypeMember m : f.params) {
                        Type pt = resolve(m.type, inner);
                        if (m.rest && !(pt instanceof Type.Array) && pt != Types.ERROR) {
                            report.accept(Diagnostic.of(DiagCode.TYPE_MISMATCH, m.type.span(), Types.display(pt), "T[]"));
                        }
                        params.add(new Type.Param(m.name, pt, m.optional, m.rest));
                    }
                    yield new Type.Function(vars, params, resolveResult(f.result, inner), false);
                }
            };
        } finally {
            allowVoid = saved;
        }
    }

    /** タプルの型（PC-6e）。要素の名前は {@link #tupleNameProblem} の規則で、重なりは誤り。 */
    private Type tuple(Ast.TupleType t, Map<String, Type> env) {
        List<Type> elements = new ArrayList<>();
        List<String> names = new ArrayList<>();
        boolean bad = false;
        for (Ast.TupleElement e : t.elements) {
            Type et = resolve(e.type, env);
            bad |= et == Types.ERROR;
            elements.add(et);
            String name = e.name == null ? null : e.name.name;
            if (name != null && (!validTupleName(name, names.size()) || names.contains(name))) {
                report.accept(Diagnostic.of(DiagCode.TUPLE_ELEMENT_NAME, e.name.span(), name));
                name = null;
            }
            names.add(name);
        }
        if (bad) return Types.ERROR;
        Type.Tuple type = new Type.Tuple(elements, names);
        if (Types.size(type) > Types.MAX_TUPLE_SIZE) {
            report.accept(Diagnostic.of(DiagCode.TUPLE_TOO_LARGE, t.span(), Types.MAX_TUPLE_SIZE));
            return Types.ERROR;
        }
        return type;
    }

    /**
     * タプルの {@code index} 番目（0 から）の要素の名前に使えるか。C# と同じく {@code ItemN} は N 番目だけ（CS8125）、
     * {@code Rest} とタプルが持つメソッドの名前は使えない（CS8126）。
     */
    public static boolean validTupleName(String name, int index) {
        int item = Type.Tuple.itemNumber(name);
        return item > 0 ? item == index + 1 : !TUPLE_RESERVED.contains(name);
    }

    private static final java.util.Set<String> TUPLE_RESERVED = java.util.Set.of("Rest", "ToString", "Equals", "GetHashCode", "CompareTo", "Deconstruct");

    private Type named(Ast.NamedType n, Map<String, Type> env, boolean voidAllowed) {
        switch (n.name) {
            case "Func" -> {
                if (n.args.isEmpty()) {
                    report.accept(Diagnostic.of(DiagCode.TYPE_ARGUMENT_COUNT, n.span(), n.name, "1+"));
                    return Types.ERROR;
                }
                List<Type.Param> params = new ArrayList<>();
                // 引数の名前は .NET の Invoke と同じ（1 つなら arg、2 つ以上なら arg1・arg2…。名前付き引数で使う）
                int count = n.args.size() - 1;
                for (int i = 0; i < count; i++) params.add(new Type.Param(count == 1 ? "arg" : "arg" + (i + 1), resolve(n.args.get(i), env), false, false));
                Type result = resolve(n.args.get(n.args.size() - 1), env);
                return new Type.Function(List.of(), params, result, false, "Func");
            }
            case "Predicate" -> {
                // .NET の Predicate<T>.Invoke(T obj)（List<T>.FindAll などの引数）
                List<Type> args = resolveArgs(n, env);
                if (!arity(n, args, 1)) return Types.ERROR;
                return new Type.Function(List.of(), List.of(new Type.Param("obj", args.get(0), false, false)), Types.BOOL, false, "Predicate");
            }
            case "Converter" -> {
                // .NET の Converter<TInput, TOutput>.Invoke(TInput input)（ConvertAll の引数）
                List<Type> args = resolveArgs(n, env);
                if (!arity(n, args, 2)) return Types.ERROR;
                return new Type.Function(List.of(), List.of(new Type.Param("input", args.get(0), false, false)), args.get(1), false, "Converter");
            }
            case "Action" -> {
                List<Type.Param> params = new ArrayList<>();
                // .NET の Action<T>.Invoke(T obj)・Action<T1, T2>.Invoke(T1 arg1, T2 arg2)
                for (int i = 0; i < n.args.size(); i++) {
                    params.add(new Type.Param(n.args.size() == 1 ? "obj" : "arg" + (i + 1), resolve(n.args.get(i), env), false, false));
                }
                return new Type.Function(List.of(), params, Types.VOID, false, "Action");
            }
            case "Task" -> {
                if (n.args.isEmpty()) return new Type.Task(Types.VOID);
                List<Type> args = resolveArgs(n, env);
                return arity(n, args, 1) ? new Type.Task(args.get(0)) : Types.ERROR;
            }
            case "Dictionary" -> {
                List<Type> args = resolveArgs(n, env);
                if (!arity(n, args, 2)) return Types.ERROR;
                Type key = args.get(0);
                // 鍵は値で比べられる型だけ（ゲームの値・配列などは同じものでも別の鍵になりうる）。C# より狭い
                if (!Types.isDictionaryKey(key)) {
                    report.accept(Diagnostic.of(DiagCode.DICTIONARY_KEY, n.args.get(0).span(), Types.display(key)));
                    return Types.ERROR;
                }
                return new Type.MapOf(key, args.get(1));
            }
            case "KeyValuePair" -> {
                // 辞書の要素（foreach・LINQ。PC-6e）。鍵の型の制限は辞書の側だけ（C# と同じ）
                List<Type> args = resolveArgs(n, env);
                if (!arity(n, args, 2)) return Types.ERROR;
                return args.contains(Types.ERROR) ? Types.ERROR : new Type.PairOf(args.get(0), args.get(1));
            }
            case "List" -> {
                List<Type> args = resolveArgs(n, env);
                return arity(n, args, 1) ? new Type.ListOf(args.get(0)) : Types.ERROR;
            }
            case "HashSet", "Queue", "Stack" -> {
                List<Type> args = resolveArgs(n, env);
                if (!arity(n, args, 1)) return Types.ERROR;
                Type.Coll.Kind kind = Type.Coll.Kind.of(n.name);
                // HashSet の要素は Dictionary の鍵と同じ型だけ（PC-6h。C# より狭い）
                if (kind == Type.Coll.Kind.SET && !Types.isDictionaryKey(args.get(0))) {
                    report.accept(Diagnostic.of(DiagCode.SET_ELEMENT, n.args.get(0).span(), Types.display(args.get(0))));
                    return Types.ERROR;
                }
                return new Type.Coll(kind, args.get(0));
            }
            case "IEnumerable" -> {
                List<Type> args = resolveArgs(n, env);
                return arity(n, args, 1) ? new Type.Seq(args.get(0)) : Types.ERROR;
            }
            case "IOrderedEnumerable" -> {
                // OrderBy・OrderByDescending の結果（PC-6c）
                List<Type> args = resolveArgs(n, env);
                return arity(n, args, 1) ? new Type.Seq(args.get(0), true) : Types.ERROR;
            }
            default -> {
            }
        }
        Type builtin = switch (n.name) {
            case "int" -> Types.INT;
            case "double" -> Types.DOUBLE;
            case "bool" -> Types.BOOL;
            case "string" -> Types.STRING;
            case "char" -> Types.CHAR;
            case "StringBuilder" -> {
                if (textNamespaceMissing.getAsBoolean()) report.accept(Diagnostic.of(DiagCode.NAMESPACE_REQUIRED, n.span(), n.name, "System.Text"));
                yield Types.BUILDER;
            }
            case "void" -> Types.VOID;
            case "dynamic" -> Types.JSON;
            default -> null;
        };
        if (builtin != null) {
            if (!n.args.isEmpty()) report.accept(Diagnostic.of(DiagCode.TYPE_ARGUMENT_COUNT, n.span(), n.name, 0));
            if (builtin == Types.VOID && !voidAllowed) {
                report.accept(Diagnostic.of(DiagCode.VOID_VALUE, n.span()));
                return Types.ERROR;
            }
            return builtin;
        }
        if (n.name.indexOf('.') >= 0) {
            Type t = qualified.apply(n);
            if (t != null) return t;
            report.accept(Diagnostic.of(DiagCode.UNSUPPORTED_TYPE_SYNTAX, n.span(), n.name));
            return Types.ERROR;
        }
        Type t = env.get(n.name);
        if (t == null) t = named.get(n.name);
        if (t == null || (t instanceof Type.Opaque o && o.isNamespace())) {
            report.accept(Diagnostic.of(DiagCode.UNKNOWN_TYPE, n.span(), n.name));
            return Types.ERROR;
        }
        if (!n.args.isEmpty()) {
            report.accept(Diagnostic.of(DiagCode.TYPE_ARGUMENT_COUNT, n.span(), n.name, 0));
        }
        return t;
    }

    private List<Type> resolveArgs(Ast.NamedType n, Map<String, Type> env) {
        List<Type> args = new ArrayList<>();
        for (Ast.TypeNode a : n.args) args.add(resolve(a, env));
        return args;
    }

    private boolean arity(Ast.NamedType n, List<Type> args, int expected) {
        if (args.size() == expected) return true;
        report.accept(Diagnostic.of(DiagCode.TYPE_ARGUMENT_COUNT, n.span(), n.name, expected));
        return false;
    }
}
