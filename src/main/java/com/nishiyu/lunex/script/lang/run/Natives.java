package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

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

    /** 関数の宣言の戻り値の型（record の名前を付けるのに使う。宣言がなければ空）。 */
    private final Map<String, java.util.Optional<Type>> resultTypes = new java.util.concurrent.ConcurrentHashMap<>();
    /** イベントの受け取る値の型。 */
    private final Map<String, java.util.Optional<List<Type>>> eventTypes = new java.util.concurrent.ConcurrentHashMap<>();

    /** 関数 {@code key}（{@code Owner.member}・{@code .name}）の戻り値に、宣言の型で record の名前を付ける。 */
    Object tagResult(String key, Object value) {
        if (value == null) return null;
        Type t = resultTypes.computeIfAbsent(key, this::declaredResult).orElse(null);
        return t == null ? value : RecordTags.tag(value, t);
    }

    /** ホストの処理を始めた関数 {@code key} の {@code Task<T>} の結果に、{@code T} で record の名前を付ける。 */
    Object tagTaskResult(String key, Object value) {
        if (value == null || key == null) return value;
        Type t = resultTypes.computeIfAbsent(key, this::declaredResult).orElse(null);
        return t instanceof Type.Task task ? RecordTags.tag(value, task.result()) : value;
    }

    /** イベント {@code event} の引数に、宣言の型で record の名前を付ける。 */
    void tagEventArgs(String event, Object[] args) {
        List<Type> types = eventTypes.computeIfAbsent(event, this::declaredEvent).orElse(null);
        if (types == null) return;
        for (int i = 0; i < args.length && i < types.size(); i++) RecordTags.tag(args[i], types.get(i));
    }

    /** 関数 {@code key} の宣言の型（宣言がなければ null）。 */
    private Type declared(String key) {
        int dot = key.indexOf('.');
        if (dot < 0) return null;
        String owner = key.substring(0, dot);
        String member = key.substring(dot + 1);
        Type t;
        if (owner.isEmpty()) {
            t = declarations.globals().get(member);
        } else {
            Type o = declarations.namedTypes().get(owner);
            if (o == null) o = declarations.globals().get(owner);
            t = o instanceof Type.Opaque op ? op.member(member) : null;
        }
        return t;
    }

    /** 関数 {@code key} の {@code index} 番目の引数に null を渡せるか（{@code null!} の実行時の検査。PC-6h）。宣言から分からなければ渡せる。 */
    boolean acceptsNull(String key, int index) {
        boolean[] rejects = nullChecks.computeIfAbsent(key, this::nullChecks);
        return index >= rejects.length || !rejects[index];
    }

    private final Map<String, boolean[]> nullChecks = new java.util.concurrent.ConcurrentHashMap<>();

    private boolean[] nullChecks(String key) {
        List<Type.Function> signatures = switch (declared(key)) {
            case Type.Function f -> List.of(f);
            case Type.Overloads o -> o.signatures();
            case null, default -> List.of();
        };
        int n = signatures.stream().mapToInt(f -> f.params().size()).max().orElse(0);
        boolean[] out = new boolean[n];
        for (int i = 0; i < n; i++) {
            int at = i;
            out[i] = signatures.stream().filter(f -> f.paramTypeAt(at) != null).allMatch(f -> rejectsNull(f.paramTypeAt(at)));
        }
        return out;
    }

    private static boolean rejectsNull(Type t) {
        return !(Types.isNullable(t) || t == Types.JSON || t == Types.PRINTABLE || Types.containsTypeVar(t) && t instanceof Type.TypeVar);
    }

    private java.util.Optional<Type> declaredResult(String key) {
        Type t = declared(key);
        Type result = switch (t) {
            case null -> null;
            case Type.Function f -> f.result();
            case Type.Overloads ov -> ov.signatures().stream().map(Type.Function::result).filter(RecordTags::needs).findFirst().orElse(null);
            case Type.Event e -> null;
            default -> t; // 値の項目
        };
        return RecordTags.needs(result) ? java.util.Optional.of(result) : java.util.Optional.empty();
    }

    private java.util.Optional<List<Type>> declaredEvent(String event) {
        Type t = declarations.globals().get(event);
        if (!(t instanceof Type.Event)) {
            t = null;
            for (Type named : declarations.namedTypes().values()) {
                if (named instanceof Type.Opaque o && o.member(event) instanceof Type.Event e) {
                    t = e;
                    break;
                }
            }
        }
        if (!(t instanceof Type.Event e)) return java.util.Optional.empty();
        List<Type> types = e.handler().params().stream().map(Type.Param::type).toList();
        return types.stream().anyMatch(RecordTags::needs) ? java.util.Optional.of(types) : java.util.Optional.empty();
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

    /** ホストの型 {@code hostType} の値が型 {@code name} の値か（同じ型か親の型。PC-6b の型のパターン）。 */
    boolean isA(String hostType, String name) {
        for (String t : chain(hostType)) if (t.equals(name)) return true;
        return false;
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

        /**
         * イベントの登録（PC-3）。{@code Tick += h} は {@code on("Tick", h)}、{@code mob.Hurt += h} は {@code mob.on("Hurt", h)} として
         * この関数を呼ぶ（{@code on} はスクリプトからは名前で呼べない内部の関数）。{@code owner} が null ならホストの基底クラスの
         * イベント、型の名前ならその型が宣言したイベント。宣言にイベントがなければ誤り。
         *
         * <p>{@code -=} で呼ぶ外す関数 {@code off} も入れる。既定は {@link NativeCall#unsubscribe}（{@link NativeCall#subscribe} で
         * 購読するホスト向け）。別の仕組みで購読するホストは {@link #unsubscription} で替える。
         */
        public Builder subscription(String owner, Function fn) {
            String prefix = owner == null ? "" : owner;
            if (owner == null) {
                boolean any = declarations.globals().values().stream().anyMatch(t -> t instanceof Type.Event);
                if (!any) throw new IllegalArgumentException("no events declared");
            } else {
                Type.Opaque o = ownerOf(owner);
                boolean any = o.memberNames().stream().anyMatch(m -> o.declaringType(m) == o && o.member(m) instanceof Type.Event);
                if (!any) throw new IllegalArgumentException("no events declared on " + owner);
            }
            entries.put(prefix + ".on", new Entry(prefix + ".on", fn, 1, false));
            entries.putIfAbsent(prefix + ".off", new Entry(prefix + ".off", c -> {
                c.unsubscribe(c.stringArg(0), c.arg(1));
                return null;
            }, 1, false));
            return this;
        }

        /**
         * {@code Tick -= h}・{@code mob.Hurt -= h} の処理を替える（{@link #subscription} の後で呼ぶ）。C# と同じく、同じハンドラー
         * （{@link Values#equal}）の最後の 1 つを外し、なければ何もしない。
         */
        public Builder unsubscription(String owner, Function fn) {
            String key = (owner == null ? "" : owner) + ".off";
            if (!entries.containsKey((owner == null ? "" : owner) + ".on")) throw new IllegalArgumentException("no subscription for " + key);
            entries.put(key, new Entry(key, fn, 1, false));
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
