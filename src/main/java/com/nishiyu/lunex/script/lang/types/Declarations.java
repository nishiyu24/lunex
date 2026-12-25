package com.nishiyu.lunex.script.lang.types;

import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Parser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * スクリプトから見える型と名前の宣言（ホストごとの API の契約）。型は C# 風の文字列で書く。
 *
 * <pre>{@code
 * Declarations.standard()
 *     .opaque("Entity")
 *     .opaque("Mob", "Entity")
 *     .member("Mob", "Attack", "Act (Entity target, int timeout = 0)")
 *     .event("Mob", "Hurt", "Action<double>")
 *     .namespace("Bt")
 *     .member("Bt", "When", "Node (observe Func<bool> condition, Node child)")
 *     .global("Wait", "Task (int ticks)")
 *     .entry("Node (Mob mob)", "AiScript")
 *     .build();
 * }</pre>
 *
 * 関数は {@code 結果の型 (型 名前, 型 名前 = 既定値, params T[] 残り)}、型引数は前に {@code <U>} と書く。省ける引数は名前でも渡せる
 * （{@code mob.AttackMelee(target, speed: 1.2)}）。値の型（レコード）は {@code { int X; int Y; int Z; }} と書き、別名を付けて
 * {@code new Pos(1, 2, 3)} で作る。
 * 同じ名前の関数を 2 回宣言すると呼び方が増える。イベントは {@link Builder#event} で宣言する（{@code mob.Hurt += …}）。
 * {@code observe} を前に付けた関数は値を読むだけの関数で、条件（{@code Bt.When} など）の中で呼べる。
 * 引数の型に付けると（{@code observe Func<bool> condition}）「渡す関数は副作用を持てない」の意味になる。
 * {@link Builder#entry} は入口のメソッド {@code Main} の形とプログラムのクラスの基底（ホストが決める）。
 *
 * <p>ゲームの API の宣言は、PL-3 から宣言台帳（{@code ScriptLedger}）がこの形で作る。言語の試験は試験用の宣言を使う。
 */
public final class Declarations {

    /** 入口のメソッドの名前（C# の Main。ホストが形を決め、プログラムのクラスが {@code public override} で書く）。 */
    public static final String ENTRY_NAME = "Main";

    private final Map<String, Type> namedTypes;
    private final Map<String, Type> globals;
    private final Type.Function entry;
    private final String baseClass;
    private final boolean shared;

    private Declarations(Map<String, Type> namedTypes, Map<String, Type> globals, Type.Function entry, String baseClass, boolean shared) {
        this.namedTypes = Collections.unmodifiableMap(namedTypes);
        this.globals = Collections.unmodifiableMap(globals);
        this.entry = entry;
        this.baseClass = baseClass;
        this.shared = shared;
    }

    /** 入口のメソッド {@code Main} の形。null なら入口を求めない（部品だけを調べるとき）。 */
    public Type.Function entry() {
        return entry;
    }

    /**
     * プログラムのクラスが継承する基底のクラス（{@code AiScript}・{@code ComputerScript} など。PC-1）。入口があるときだけ決まる。
     * null なら基底を書かない（入口を求めない宣言）。
     */
    public String baseClass() {
        return baseClass;
    }

    /** 1 つのプログラムを多くの個体が使う（共有 AI）。C# では共有される static のフィールドを、個体ごとの値にできないので誤りにする（PC-6i）。 */
    public boolean shared() {
        return shared;
    }

    /** 入口と基底を求めない同じ宣言（メソッドだけを調べるとき）。 */
    public Declarations withoutEntry() {
        return entry == null ? this : new Declarations(namedTypes, globals, null, null, shared);
    }

    /** 型注釈で使える名前（宣言した型と別名）。 */
    public Map<String, Type> namedTypes() {
        return namedTypes;
    }

    /** スクリプトの一番外側で使える名前（関数・値・API の入れ物）。 */
    public Map<String, Type> globals() {
        return globals;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 言語の標準（{@code Console}・{@code Json}・{@code Math}・{@code Random}・{@code Array}・{@code string}・{@code Wait}）を入れた状態から始める。 */
    public static Builder standard() {
        Builder b = new Builder();
        StandardLibrary.install(b);
        return b;
    }

    public static final class Builder {
        private final Map<String, Type> namedTypes = new LinkedHashMap<>();
        private final Map<String, Type> globals = new LinkedHashMap<>();
        private Type.Function entry;
        private String baseClass;
        private boolean shared;

        private Builder() {
        }

        /**
         * 入口のメソッド {@code Main} の形（{@code "Node (Mob mob)"}・{@code "void ()"}）と、プログラムのクラスの基底
         * （{@code "AiScript"} など）。プログラムは {@code public class 名前 : 基底 { public override 形 Main(…) { … } }} と書く。
         */
        public Builder entry(String signature, String baseClass) {
            if (!(parse(signature) instanceof Type.Function f) || !f.typeParams().isEmpty()) {
                throw new IllegalArgumentException("entry must be a function signature: " + signature);
            }
            if (baseClass == null || !baseClass.matches("[A-Z][A-Za-z0-9]*")) {
                throw new IllegalArgumentException("base class must be a PascalCase name: " + baseClass);
            }
            entry = f;
            this.baseClass = baseClass;
            return this;
        }

        /** 1 つのプログラムを多くの個体が使う（{@link Declarations#shared}）。 */
        public Builder shared() {
            shared = true;
            return this;
        }

        /** 名前で区別する型。{@code supertype} を渡すと、その型の値としても使える（{@code Player} は {@code Entity}）。 */
        public Builder opaque(String name, String supertype) {
            Type.Opaque parent = null;
            if (supertype != null) {
                Type t = namedTypes.get(supertype);
                if (!(t instanceof Type.Opaque o)) throw new IllegalArgumentException("unknown supertype " + supertype);
                parent = o;
            }
            if (namedTypes.containsKey(name)) throw new IllegalArgumentException("duplicate type " + name);
            namedTypes.put(name, new Type.Opaque(name, parent, false));
            return this;
        }

        public Builder opaque(String name) {
            return opaque(name, null);
        }

        /**
         * 列挙の型（{@code enumType("Direction", List.of("Up", "Down"))}。PC-6a）。値は 0 から順。型の名前は式にも書け
         * （{@code Direction.Up}）、項目はコンパイル時の定数になる。
         */
        public Builder enumType(String name, List<String> members) {
            if (namedTypes.containsKey(name)) throw new IllegalArgumentException("duplicate type " + name);
            if (globals.containsKey(name)) throw new IllegalArgumentException("duplicate global " + name);
            Map<String, Integer> values = new LinkedHashMap<>();
            for (String m : members) {
                if (values.put(m, values.size()) != null) throw new IllegalArgumentException("duplicate enum member " + name + "." + m);
            }
            Type.EnumType t = new Type.EnumType(name, values);
            namedTypes.put(name, t);
            globals.put(name, new Type.TypeName(t));
            return this;
        }

        /** 型の別名（{@code alias("HttpResponse", "{ bool ok; string body; }")}）。 */
        public Builder alias(String name, String type) {
            if (namedTypes.containsKey(name)) throw new IllegalArgumentException("duplicate type " + name);
            Type t = parse(type);
            namedTypes.put(name, t instanceof Type.Obj o && o.name() == null ? o.named(name) : t);
            return this;
        }

        /** API の入れ物（{@code bt}・{@code http}）。項目は {@link #member} で足す。 */
        public Builder namespace(String name) {
            if (globals.containsKey(name)) throw new IllegalArgumentException("duplicate global " + name);
            globals.put(name, new Type.Opaque(name, null, true));
            return this;
        }

        /** 型（または入れ物）の項目。関数を同じ名前で重ねると呼び方が増える。 */
        public Builder member(String owner, String name, String type) {
            return member(owner, name, parse(type));
        }

        /** 組み立てた型の項目（標準の {@code Console.WriteLine(object? value)} のように、文字では書けない型）。 */
        Builder member(String owner, String name, Type type) {
            Type.Opaque o = ownerOf(owner);
            o.members.put(name, merge(o.members.get(name), type, owner + "." + name));
            return this;
        }

        /**
         * 型の項目。同じ名前の入れ物があっても型に足す（標準の {@code Random}: 入れ物 {@code Random.Shared} と型 {@code Random} の
         * {@code Next}。C# の静的なメンバーとインスタンスのメンバー）。
         */
        public Builder typeMember(String owner, String name, String type) {
            if (!(namedTypes.get(owner) instanceof Type.Opaque o)) throw new IllegalArgumentException("unknown type " + owner);
            o.members.put(name, merge(o.members.get(name), parse(type), owner + "." + name));
            return this;
        }

        /** 一番外側の名前。関数を同じ名前で重ねると呼び方が増える。 */
        public Builder global(String name, String type) {
            Type existing = globals.get(name);
            if (existing instanceof Type.Opaque o && o.isNamespace()) throw new IllegalArgumentException(name + " is a namespace");
            globals.put(name, merge(existing, parse(type), name));
            return this;
        }

        /**
         * イベント（PC-3。C# の {@code event}）。{@code owner} が null なら一番外側（{@code Tick += () => …}、ホストの基底クラスから
         * 継承したイベント）、型の名前ならその型の値のイベント（{@code mob.Hurt += …}）。{@code handler} は登録できる関数の型
         * （{@code Action<Direction, int>}）。
         */
        public Builder event(String owner, String name, String handler) {
            if (!(parse(handler) instanceof Type.Function f) || f.result() != Types.VOID) {
                throw new IllegalArgumentException("event handler must be an Action: " + handler);
            }
            Type.Event ev = new Type.Event(f);
            if (owner == null) {
                if (globals.containsKey(name)) throw new IllegalArgumentException("duplicate global " + name);
                globals.put(name, ev);
            } else {
                Type.Opaque o = ownerOf(owner);
                if (o.members.containsKey(name)) throw new IllegalArgumentException("duplicate declaration " + owner + "." + name);
                o.members.put(name, ev);
            }
            return this;
        }

        /**
         * 一番外側の名前を外す（AI のホストは {@code await} を使わないので、標準の {@code Wait} を外す。PL-3）。
         * なければ何もしない。
         */
        public Builder removeGlobal(String name) {
            globals.remove(name);
            return this;
        }

        public Declarations build() {
            return new Declarations(new LinkedHashMap<>(namedTypes), new LinkedHashMap<>(globals), entry, baseClass, shared);
        }

        Type.Opaque ownerOf(String owner) {
            Type t = globals.get(owner);
            if (t instanceof Type.Opaque o && o.isNamespace()) return o;
            t = namedTypes.get(owner);
            if (t instanceof Type.Opaque o) return o;
            throw new IllegalArgumentException("unknown type or namespace " + owner);
        }

        private static Type merge(Type existing, Type added, String what) {
            if (existing == null) return added;
            List<Type.Function> sigs = new ArrayList<>();
            for (Type t : List.of(existing, added)) {
                switch (t) {
                    case Type.Function f -> sigs.add(f);
                    case Type.Overloads o -> sigs.addAll(o.signatures());
                    default -> throw new IllegalArgumentException("duplicate declaration " + what);
                }
            }
            return new Type.Overloads(sigs);
        }

        Type parse(String type) {
            return parse(type, Map.of());
        }

        Type parse(String type, Map<String, Type> env) {
            List<Diagnostic> diags = new ArrayList<>();
            Ast.TypeNode node = Parser.parseType(type, true, diags);
            if (node == null || !diags.isEmpty()) throw new IllegalArgumentException("bad type '" + type + "': " + diags);
            Type t = new TypeResolver(namedTypes, diags::add).resolveResult(node, env);
            if (t == Types.VOID) diags.add(Diagnostic.of(com.nishiyu.lunex.script.lang.DiagCode.VOID_VALUE, node.span()));
            if (!diags.isEmpty()) throw new IllegalArgumentException("bad type '" + type + "': " + diags);
            return t;
        }
    }
}
