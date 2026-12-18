package com.nishiyu.lunex.lua;

import org.jetbrains.annotations.Nullable;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Lua の側だけで使う型の名前（{@link LuaType}）と、Lua へ公開する Java メソッドの印（{@link LuaFunction}）。
 * <p>
 * PL-3 で、説明・引数の宣言（旧 {@code LuaDoc}・{@code Param}・{@code ParamSchema}）を Lua に依存しない
 * {@code script.lang.decl}（{@code Doc}・{@code Param}・{@code ParamList}）へ移した。引数の型の正本は Lunex Script の型で、
 * エディタカタログの {@code "型:名前"} の型名は {@link LuaType#ofScript} で導く。PL-7 で Lua と一緒に撤去する。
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
         * Lunex Script の型（{@code int}・{@code string}・{@code Entity?} など）から、エディタカタログ・旧形式で使う Lua の型名を導く
         * （PL-3。型の正本は Lunex Script の側に置き、Lua の名前はここで作る）。
         */
        public static LuaType ofScript(String type) {
            String t = type.trim();
            if (t.endsWith("?")) t = t.substring(0, t.length() - 1).trim();
            return switch (t) {
                case "int", "double" -> NUM;
                case "string" -> STR;
                case "bool" -> BOOL;
                case "json" -> ANY;
                default -> t.endsWith("[]") || t.startsWith("{") || t.startsWith("Map<") ? TABLE : VAL;
            };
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
