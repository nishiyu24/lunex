package com.nishiyu.lunex.script.lang.decl;

import java.util.Objects;
import java.util.Set;

/**
 * 引数 1 つの宣言（PL-3 で {@code LuaSchema.Param} から分けた）。型は Lunex Script の書き方（{@code int}・{@code double}・
 * {@code string}・{@code bool}・{@code Entity?} など）で持ち、Lua の型名（{@code num} など）は Lua の側で導く。
 *
 * <p>{@code defaultValue} が null なら必須。既定値は型に合わせて {@code int} なら Integer、{@code double} なら Double、
 * {@code bool} なら Boolean、{@code string} なら String にそろえる（{@code int} に小数は渡せない）。
 */
public record Param(String name, String type, Object defaultValue) {

    /** よく使う型の名前（書き間違いを防ぐ）。 */
    public static final String STRING = "string";
    public static final String INT = "int";
    public static final String DOUBLE = "double";
    public static final String BOOL = "bool";

    /** 値を表す基本の型（BT のノードの引数に使える型）。 */
    public static final Set<String> PRIMITIVES = Set.of(STRING, INT, DOUBLE, BOOL);

    public Param {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        if (name.isBlank()) throw new IllegalArgumentException("引数名が空");
        if (type.isBlank()) throw new IllegalArgumentException(name + ": 型が空");
        if (defaultValue != null) defaultValue = normalize(name, type, defaultValue);
    }

    public static Param required(String name, String type) {
        return new Param(name, type, null);
    }

    public static Param optional(String name, String type, Object defaultValue) {
        return new Param(name, type, Objects.requireNonNull(defaultValue, "defaultValue"));
    }

    public boolean isRequired() {
        return defaultValue == null;
    }

    /** 基本の型（{@link #PRIMITIVES}）か。 */
    public boolean isPrimitive() {
        return PRIMITIVES.contains(type);
    }

    /**
     * 値がこの型として受け付けられるか（BT のノードの引数の検証。値は Lua や Java の木から複製した String / Number / Boolean）。
     * Lua の自動変換にそろえ、文字列の型は数を、数の型は数として読める文字列を受け付ける。int と double は区別しない
     * （Lua の数は 1 種類なので、小数を渡すと int の引数では切り捨てる。これまでと同じ）。基本の型でなければ何でも受け付ける。
     */
    public boolean accepts(Object value) {
        if (value == null) return false;
        return switch (type) {
            case STRING -> value instanceof String || value instanceof Number;
            case INT, DOUBLE -> value instanceof Number || (value instanceof String s && isNumeric(s));
            case BOOL -> value instanceof Boolean;
            default -> true;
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

    private static Object normalize(String name, String type, Object v) {
        return switch (type) {
            case INT -> {
                if (!(v instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue()) || Double.isInfinite(n.doubleValue())
                        || n.doubleValue() > Integer.MAX_VALUE || n.doubleValue() < Integer.MIN_VALUE) {
                    throw new IllegalArgumentException(name + ": int の既定値に " + v + " は使えない");
                }
                yield n.intValue();
            }
            case DOUBLE -> {
                if (!(v instanceof Number n)) throw new IllegalArgumentException(name + ": double の既定値に " + v + " は使えない");
                yield n.doubleValue();
            }
            case BOOL -> {
                if (!(v instanceof Boolean)) throw new IllegalArgumentException(name + ": bool の既定値に " + v + " は使えない");
                yield v;
            }
            case STRING -> {
                if (!(v instanceof String)) throw new IllegalArgumentException(name + ": string の既定値に " + v + " は使えない");
                yield v;
            }
            default -> v;
        };
    }

    /** Lunex Script の宣言で書く既定値（{@code 16}・{@code 1.5}・{@code "all"}・{@code true}）。 */
    public String defaultLiteral() {
        if (defaultValue == null) return null;
        return switch (defaultValue) {
            case String s -> com.nishiyu.lunex.script.lang.syntax.Formatter.quote(s);
            case Double d -> Double.toString(d);
            default -> String.valueOf(defaultValue);
        };
    }
}
