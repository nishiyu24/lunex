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
 *     .member("Mob", "attack", "Act (Entity target, { int? timeout; } options = null)")
 *     .namespace("bt")
 *     .member("bt", "when", "Node (observe Func<bool> condition, Node child)")
 *     .global("wait", "Task (int ticks)")
 *     .entry("Node (Mob mob)")
 *     .build();
 * }</pre>
 *
 * 関数は {@code 結果の型 (型 名前, 型 名前 = 既定値, params T[] 残り)}、型引数は前に {@code <U>} と書く。
 * オブジェクトの形は {@code { int radius; string? filter; }}（null になりうる項目は省ける）。
 * 同じ名前の関数を 2 回宣言すると呼び方が増える（イベント名で引数が変わる {@code on} など。イベント名は {@code "command" name} と書く）。
 * {@code observe} を前に付けた関数は値を読むだけの関数で、条件（{@code bt.when} など）の中で呼べる。
 * 引数の型に付けると（{@code observe Func<bool> condition}）「渡す関数は副作用を持てない」の意味になる。
 * {@link Builder#entry} は入口の関数 {@code main} の形（ホストが決める）。
 *
 * <p>ゲームの API の宣言は、PL-3 から宣言台帳（{@code ScriptLedger}）がこの形で作る。言語の試験は試験用の宣言を使う。
 */
public final class Declarations {

    /** 入口の関数の名前（C# の Main に当たる。ホストが形を決める）。 */
    public static final String ENTRY_NAME = "main";

    private final Map<String, Type> namedTypes;
    private final Map<String, Type> globals;
    private final Type.Function entry;

    private Declarations(Map<String, Type> namedTypes, Map<String, Type> globals, Type.Function entry) {
        this.namedTypes = Collections.unmodifiableMap(namedTypes);
        this.globals = Collections.unmodifiableMap(globals);
        this.entry = entry;
    }

    /** 入口の関数 {@code main} の形。null なら入口を求めない（式や関数だけを調べるとき）。 */
    public Type.Function entry() {
        return entry;
    }

    /** 入口を求めない同じ宣言（関数や文を切り出して調べるとき）。 */
    public Declarations withoutEntry() {
        return entry == null ? this : new Declarations(namedTypes, globals, null);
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

    /** 言語の標準（{@code console}・{@code JSON}・{@code Math}・{@code wait}）を入れた状態から始める。 */
    public static Builder standard() {
        Builder b = new Builder();
        StandardLibrary.install(b);
        return b;
    }

    public static final class Builder {
        private final Map<String, Type> namedTypes = new LinkedHashMap<>();
        private final Map<String, Type> globals = new LinkedHashMap<>();
        private Type.Function entry;

        private Builder() {
        }

        /** 入口の関数 {@code main} の形（{@code "Node (Mob mob)"}・{@code "void ()"}）。 */
        public Builder entry(String signature) {
            if (!(parse(signature) instanceof Type.Function f) || !f.typeParams().isEmpty()) {
                throw new IllegalArgumentException("entry must be a function signature: " + signature);
            }
            entry = f;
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

        /** 型の別名（{@code alias("HttpResponse", "{ bool ok; string body; }")}）。 */
        public Builder alias(String name, String type) {
            if (namedTypes.containsKey(name)) throw new IllegalArgumentException("duplicate type " + name);
            namedTypes.put(name, parse(type));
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
            Type.Opaque o = ownerOf(owner);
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
         * 一番外側の名前を外す（AI のホストは {@code await} を使わないので、標準の {@code wait} を外す。PL-3）。
         * なければ何もしない。
         */
        public Builder removeGlobal(String name) {
            globals.remove(name);
            return this;
        }

        public Declarations build() {
            return new Declarations(new LinkedHashMap<>(namedTypes), new LinkedHashMap<>(globals), entry);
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
