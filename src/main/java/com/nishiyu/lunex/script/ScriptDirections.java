package com.nishiyu.lunex.script;

import com.nishiyu.lunex.script.lang.run.EnumValue;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.types.Type;
import net.minecraft.core.Direction;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Lunex Script の {@code Direction}（宣言は {@link ScriptModules#TYPES}）。PC-6a から C# の {@code enum} で、値は
 * {@link EnumValue}（型 {@link #TYPE} と、宣言の順の番号）。保存では型の名前と番号を書く。
 * 絶対方向（{@code Up}・{@code North} など）と、向きのあるものから見た相対方向（{@code Front}・{@code Back}・{@code Left}・{@code Right}）がある。
 */
public final class ScriptDirections {

    public static final String NAME = "Direction";

    /** 宣言の順（{@link ScriptModules#TYPES} と同じ。値は 0 から）。 */
    public static final List<String> NAMES = List.of("Up", "Down", "North", "South", "East", "West", "Front", "Back", "Left", "Right");

    /** {@code Direction} の型（台帳の宣言と同じ項目と値。試験が一致を確かめる）。 */
    public static final Type.EnumType TYPE;

    static {
        Map<String, Integer> values = new LinkedHashMap<>();
        for (String n : NAMES) values.put(n, values.size());
        TYPE = new Type.EnumType(NAME, values);
    }

    private ScriptDirections() {
    }

    /** 名前の値（{@code Up} など。大文字・小文字も同じ名前だけ。知らない名前なら null）。 */
    public static EnumValue of(String name) {
        Integer v = name == null ? null : TYPE.members().get(name);
        return v == null ? null : new EnumValue(TYPE, v);
    }

    /** Minecraft の方向の値。 */
    public static EnumValue of(Direction direction) {
        String n = direction.getName();
        return of(n.substring(0, 1).toUpperCase(Locale.ROOT) + n.substring(1));
    }

    /** {@code Direction} の値の項目の名前（{@code Direction} の値でなければ誤り。定義にない番号 {@code (Direction)42} は null）。 */
    public static String nameOf(Object value, String what) {
        if (!(value instanceof EnumValue e) || !e.type().name().equals(NAME)) throw new ScriptError(RuntimeCode.NULL_REFERENCE, what);
        return e.name();
    }

    /** 絶対方向なら Minecraft の方向、相対方向・定義にない番号なら null。 */
    public static Direction absolute(String name) {
        if (name == null) return null;
        return switch (name) {
            case "Up" -> Direction.UP;
            case "Down" -> Direction.DOWN;
            case "North" -> Direction.NORTH;
            case "South" -> Direction.SOUTH;
            case "East" -> Direction.EAST;
            case "West" -> Direction.WEST;
            default -> null;
        };
    }

    /**
     * 絶対方向を求める。相対方向・定義にない番号は誤り（向きを持たないブロックの面など）。{@code what} は文言に入れる関数の名前。
     */
    public static Direction requireAbsolute(Object value, String what) {
        String name = nameOf(value, what);
        Direction d = absolute(name);
        if (d == null) {
            String shown = name != null ? NAME + "." + name : "(" + NAME + ")" + ((EnumValue) value).value();
            throw new ScriptError(RuntimeCode.HOST_ERROR, what, shown + " は使えません（Up・Down・North・South・East・West のどれか）");
        }
        return d;
    }

    /** すべての絶対方向の値。 */
    public static Stream<EnumValue> absolutes() {
        return Stream.of(Direction.values()).map(ScriptDirections::of);
    }
}
