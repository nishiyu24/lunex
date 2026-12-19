package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * ホストと標準の関数の実装（宣言 {@link Declarations} の名前に Java の処理を結び付ける）。
 *
 * <p>名前は {@code Owner.member}（型か API の入れ物の項目）と {@code .name}（一番外側の関数）。
 * 登録できるのは宣言にある名前だけで、プログラムが使う名前が 1 つでも欠けていれば読み込みを拒む（未宣言の呼び出しをしない）。
 * 文字列・配列・Map・数の項目は実行器が持つ。
 *
 * <pre>{@code
 * Natives natives = Natives.standard(decls)
 *     .function("Mob", "idle", call -> ...)
 *     .property("Entity", "health", call -> ...)
 *     .global("pick", call -> ...)
 *     .build();
 * }</pre>
 *
 * <p>費用（{@code cost}）は呼び出し 1 回で数える命令数。重い処理は {@link NativeCall#charge} で量に応じて足す。
 */
public final class Natives {

    /** ホストの関数の処理。誤りは {@link ScriptError} で返す（それ以外の例外は {@link RuntimeCode#HOST_ERROR} にする）。 */
    @FunctionalInterface
    public interface Function {
        Object call(NativeCall call);
    }

    /** 登録した関数 1 つ。{@code property} なら項目の読み取り（引数なし）。 */
    public record Entry(String key, Function function, int cost, boolean property) {
    }

    private final Declarations declarations;
    private final Map<String, Entry> entries;
    /** 個体どうしで共有し、別々のスレッドから引かれうる。 */
    private final Map<String, String[]> chains = new java.util.concurrent.ConcurrentHashMap<>();

    private Natives(Declarations declarations, Map<String, Entry> entries) {
        this.declarations = declarations;
        this.entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    public Declarations declarations() {
        return declarations;
    }

    /** 登録した名前の一覧。 */
    public Set<String> keys() {
        return entries.keySet();
    }

    Entry entry(String key) {
        return entries.get(key);
    }

    /** ホストの値の項目を、その型と親の型から探す。 */
    Entry hostMember(String hostType, String member) {
        for (String t : chain(hostType)) {
            Entry e = entries.get(t + "." + member);
            if (e != null) return e;
        }
        return null;
    }

    private String[] chain(String hostType) {
        return chains.computeIfAbsent(hostType, t -> {
            List<String> out = new ArrayList<>();
            Type named = declarations.namedTypes().get(t);
            if (named instanceof Type.Opaque o) {
                for (Type.Opaque x = o; x != null; x = x.supertype()) out.add(x.name());
            } else {
                out.add(t);
            }
            return out.toArray(String[]::new);
        });
    }

    /** {@code key}（{@code Owner.member} か {@code .name}）が登録されているか。ホストの型の項目は親の型の登録でもよい。 */
    boolean has(String key) {
        if (entries.containsKey(key)) return true;
        int dot = key.indexOf('.');
        if (dot > 0) return hostMember(key.substring(0, dot), key.substring(dot + 1)) != null;
        return false;
    }

    /** プログラムが使う名前のうち、登録のないもの（空なら読み込める）。 */
    public Set<String> missing(Set<String> required) {
        Set<String> out = new TreeSet<>();
        for (String k : required) if (!has(k)) out.add(k);
        return out;
    }

    /** 宣言だけを使う（標準の関数を入れない）。 */
    public static Builder builder(Declarations declarations) {
        return new Builder(declarations);
    }

    /** 標準の関数（{@code Console}・{@code Json}・{@code Math}・{@code Random}・{@code Array}・{@code string}・{@code wait}）を入れた状態から始める。 */
    public static Builder standard(Declarations declarations) {
        Builder b = new Builder(declarations);
        StandardNatives.install(b);
        return b;
    }

    public static final class Builder {
        private final Declarations declarations;
        private final Map<String, Entry> entries = new LinkedHashMap<>();

        private Builder(Declarations declarations) {
            this.declarations = declarations;
        }

        /** 型・API の入れ物の関数。 */
        public Builder function(String owner, String member, Function fn) {
            return function(owner, member, 1, fn);
        }

        public Builder function(String owner, String member, int cost, Function fn) {
            return put(owner, member, fn, cost, false);
        }

        /** 型の関数。同じ名前の入れ物があっても型に結び付ける（標準の {@code Random.Next}）。 */
        public Builder typeFunction(String owner, String member, Function fn) {
            if (!(declarations.namedTypes().get(owner) instanceof Type.Opaque o) || o.isNamespace()) {
                throw new IllegalArgumentException("unknown type " + owner);
            }
            if (o.declaringType(member) != o) throw new IllegalArgumentException("undeclared member " + owner + "." + member);
            entries.put(owner + "." + member, new Entry(owner + "." + member, fn, 1, false));
            return this;
        }

        /** 型・API の入れ物の項目（値の読み取り）。 */
        public Builder property(String owner, String member, Function getter) {
            return put(owner, member, getter, 1, true);
        }

        /** 一番外側の名前が宣言にあるか。 */
        public boolean declaresGlobal(String name) {
            return declarations.globals().containsKey(name);
        }

        /** 一番外側の関数。 */
        public Builder global(String name, Function fn) {
            return global(name, 1, fn);
        }

        public Builder global(String name, int cost, Function fn) {
            Type t = declarations.globals().get(name);
            if (t == null) throw new IllegalArgumentException("undeclared global " + name);
            if (t instanceof Type.Opaque o && o.isNamespace()) throw new IllegalArgumentException(name + " is a namespace");
            entries.put("." + name, new Entry("." + name, fn, Math.max(1, cost), !(t instanceof Type.Function || t instanceof Type.Overloads)));
            return this;
        }

        private Builder put(String owner, String member, Function fn, int cost, boolean property) {
            Type.Opaque o = ownerOf(owner);
            if (o.declaringType(member) != o) throw new IllegalArgumentException("undeclared member " + owner + "." + member);
            Type t = o.member(member);
            boolean isFunction = t instanceof Type.Function || t instanceof Type.Overloads;
            if (isFunction == property) {
                throw new IllegalArgumentException(owner + "." + member + " is declared as " + (isFunction ? "a function" : "a property"));
            }
            entries.put(owner + "." + member, new Entry(owner + "." + member, fn, Math.max(1, cost), property));
            return this;
        }

        private Type.Opaque ownerOf(String owner) {
            Type t = declarations.globals().get(owner);
            if (t instanceof Type.Opaque o && o.isNamespace()) return o;
            t = declarations.namedTypes().get(owner);
            if (t instanceof Type.Opaque o && !o.isNamespace()) return o;
            throw new IllegalArgumentException("unknown type or namespace " + owner);
        }

        public Natives build() {
            return new Natives(declarations, entries);
        }
    }
}
