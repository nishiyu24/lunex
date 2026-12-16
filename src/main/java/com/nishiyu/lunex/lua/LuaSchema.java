package com.nishiyu.lunex.lua;

import org.jetbrains.annotations.Nullable;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.*;

/**
 * 宣言台帳（COMPILATION_SPEC §10.5 PX・決定 LJ / LL）で共通に使う、説明・型・引数スキーマのモデル。
 * <p>
 * Lua 公開関数（{@link LuaFunction}）、Lua イベント（{@link LuaEventSpec}）、ビヘイビアツリーのノード（{@code BtNodeSpec}）の
 * 引数・説明はすべてこのモデルで表し、エディタカタログ（{@link EditorCatalog}）と構築時検証はここから派生させる。
 * 旧来の {@code "型:名前"} 形式の文字列は {@link Param#parse} で読み取り、出力（エディタ向け JSON）でだけ使う。
 */
public final class LuaSchema {

    private LuaSchema() {
    }

    /** Lua 側の値の型。{@link #code()} はエディタカタログ・旧 {@code "型:名前"} 形式の型名。 */
    public enum LuaType {
        STR("str"), NUM("num"), BOOL("bool"), TABLE("table"), ANY("any"),
        /** 関数・可変長など、上記に分類しない値（旧形式の {@code val}）。 */
        VAL("val");

        private final String code;

        LuaType(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }

        /** 旧形式の型名を読む。未知の型名は {@code null}。 */
        @Nullable
        public static LuaType parse(String code) {
            for (LuaType t : values()) if (t.code.equals(code)) return t;
            return null;
        }

        /** Java の引数・戻り値の型からの推定（{@link LuaFunction} の宣言が無い引数に使う）。 */
        public static LuaType ofJava(Class<?> c) {
            if (c == int.class || c == double.class || c == float.class || c == long.class
                    || c == Integer.class || c == Double.class || c == Float.class || c == Long.class) return NUM;
            if (c == boolean.class || c == Boolean.class) return BOOL;
            if (c == String.class) return STR;
            return VAL;
        }

        /**
         * 値がこの型として受け付けられるか（ビヘイビアツリーのノードの引数検証用。値は Java 側へ複製済みの String / Double / Boolean）。
         * Lua の自動変換にそろえ、文字列型は数値を、数値型は数値として読める文字列を受け付ける。
         */
        public boolean accepts(@Nullable Object value) {
            if (value == null) return false;
            return switch (this) {
                case STR -> value instanceof String || value instanceof Number;
                case NUM -> value instanceof Number || (value instanceof String s && isNumeric(s));
                case BOOL -> value instanceof Boolean;
                case TABLE, ANY, VAL -> true;
            };
        }

        private static boolean isNumeric(String s) {
            try {
                Double.parseDouble(s.trim());
                return true;
            } catch (NumberFormatException e) {
                return false;
            }
        }
    }

    /** 日本語・英語の説明。 */
    public record LuaDoc(String ja, String en) {
        public static final LuaDoc EMPTY = new LuaDoc("", "");

        public LuaDoc {
            ja = ja == null ? "" : ja;
            en = en == null ? "" : en;
        }

        public static LuaDoc of(String ja, String en) {
            return new LuaDoc(ja, en);
        }

        public boolean isEmpty() {
            return ja.isEmpty() && en.isEmpty();
        }
    }

    /**
     * 引数 1 つの宣言。{@code defaultValue} が null なら必須。
     * 既定値は {@link LuaType#NUM} なら Double、{@link LuaType#BOOL} なら Boolean、それ以外は String。
     */
    public record Param(String name, LuaType type, @Nullable Object defaultValue) {
        public Param {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(type, "type");
            if (defaultValue instanceof Number n) defaultValue = n.doubleValue();
        }

        public static Param required(String name, LuaType type) {
            return new Param(name, type, null);
        }

        public static Param optional(String name, LuaType type, Object defaultValue) {
            return new Param(name, type, Objects.requireNonNull(defaultValue, "defaultValue"));
        }

        public boolean isRequired() {
            return defaultValue == null;
        }

        /** 旧形式（エディタカタログ）の表記 {@code "型:名前"}。 */
        public String legacy() {
            return type.code() + ":" + name;
        }

        /**
         * 旧形式 {@code "型:名前"} を読む（型を省略した {@code "名前"} は {@code str}）。
         * 未知の型名は {@link IllegalArgumentException}（宣言の誤りは起動時に止める。決定 LH）。
         */
        public static Param parse(String def, @Nullable Object defaultValue) {
            int colon = def.indexOf(':');
            String typeCode = colon < 0 ? "str" : def.substring(0, colon);
            String name = colon < 0 ? def : def.substring(colon + 1);
            LuaType type = LuaType.parse(typeCode);
            if (type == null) throw new IllegalArgumentException("未知の型名: " + def);
            return new Param(name, type, defaultValue);
        }
    }

    /** 引数の並び（順序つき・名前は一意）。 */
    public record ParamSchema(List<Param> params) {
        public static final ParamSchema EMPTY = new ParamSchema(List.of());

        public ParamSchema {
            params = List.copyOf(params);
            Set<String> seen = new HashSet<>();
            for (Param p : params) {
                if (!seen.add(p.name())) throw new IllegalArgumentException("引数名の重複: " + p.name());
            }
        }

        public static ParamSchema of(Param... params) {
            return new ParamSchema(Arrays.asList(params));
        }

        /** 旧形式の引数定義（{@code "型:名前"}）と既定値（{@code "名前=値"}）から作る。 */
        public static ParamSchema parseLegacy(String[] defs, String[] defaults) {
            Map<String, String> defaultText = new LinkedHashMap<>();
            for (String d : defaults) {
                int eq = d.indexOf('=');
                if (eq <= 0) throw new IllegalArgumentException("既定値の書式が不正: " + d);
                defaultText.put(d.substring(0, eq), d.substring(eq + 1));
            }
            List<Param> out = new ArrayList<>();
            for (String def : defs) {
                Param bare = Param.parse(def, null);
                String text = defaultText.remove(bare.name());
                Object value = text == null ? null : switch (bare.type()) {
                    case NUM -> Double.parseDouble(text);
                    case BOOL -> Boolean.parseBoolean(text);
                    default -> text;
                };
                out.add(new Param(bare.name(), bare.type(), value));
            }
            if (!defaultText.isEmpty()) throw new IllegalArgumentException("宣言されていない引数の既定値: " + defaultText.keySet());
            return new ParamSchema(out);
        }

        public Optional<Param> get(String name) {
            for (Param p : params) if (p.name().equals(name)) return Optional.of(p);
            return Optional.empty();
        }

        public List<String> names() {
            return params.stream().map(Param::name).toList();
        }

        /** 旧形式（エディタカタログ）の表記の並び。 */
        public List<String> legacy() {
            return params.stream().map(Param::legacy).toList();
        }

        /**
         * 引数の値を検証する（決定 LH）。未知の引数・型違い・必須引数の欠落を、{@code owner}（部品名など）と引数名を含む文で列挙する。
         *
         * @param values 名前 → 値（String / Double / Boolean）
         */
        public List<String> check(String owner, Map<String, ?> values) {
            List<String> problems = new ArrayList<>();
            for (Map.Entry<String, ?> e : values.entrySet()) {
                Optional<Param> p = get(e.getKey());
                if (p.isEmpty()) {
                    problems.add(owner + ": 未知の引数 " + e.getKey() + "（引数: " + names() + "）");
                } else if (!p.get().type().accepts(e.getValue())) {
                    problems.add(owner + ": 引数 " + e.getKey() + " は " + p.get().type().code() + " 型（渡された値: " + e.getValue() + "）");
                }
            }
            for (Param p : params) {
                if (p.isRequired() && !values.containsKey(p.name())) problems.add(owner + ": 必須引数 " + p.name() + " がない");
            }
            return problems;
        }
    }

    /**
     * Lua へ公開する Java メソッドの印（{@link LuaBinder} が注入し、{@link EditorCatalog} が補完を生成する）。
     * 名前空間は {@link LuaModuleSpec} の宣言で決まる。
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    public @interface LuaFunction {
        /** 説明（日本語）。 */
        String value() default "";

        /** 説明（英語）。 */
        String en() default "";

        /** 引数の定義（{@code "型:名前"}。例: {@code "str:target"}）。 */
        String[] args() default {};

        /** 戻り値の定義（{@code "型:名前"}）。 */
        String[] rets() default {};

        /** 非同期（フローノード）か、同期・純粋関数（ブロックノード）か。 */
        boolean isAsync() default false;

        /** 実行入力ピン（In）を持つか（false なら開始イベントブロック）。 */
        boolean hasExecIn() default true;

        /** 実行出力ピン（既定は {@code "Out"}。コールバックがある場合は複数）。 */
        String[] execOuts() default {"Out"};
    }
}
