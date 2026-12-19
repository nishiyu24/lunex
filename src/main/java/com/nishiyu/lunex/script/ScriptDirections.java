package com.nishiyu.lunex.script;

import com.nishiyu.lunex.script.lang.run.HostValue;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import net.minecraft.core.Direction;

import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Lunex Script の {@code Direction}（PL-6。宣言は {@link ScriptModules#TYPES}）。値は名前で区別するホストの値で、保存では名前だけを書く。
 * 絶対方向（{@code UP}・{@code NORTH} など）と、向きのあるものから見た相対方向（{@code FRONT}・{@code BACK}・{@code LEFT}・{@code RIGHT}）がある。
 */
public final class ScriptDirections {

    /** 方向 1 つ（{@code hostId} は {@code UP} などの名前）。 */
    public record Value(String name) implements HostValue {
        @Override
        public String hostType() {
            return TYPE;
        }

        @Override
        public String hostId() {
            return name;
        }

        /** 絶対方向なら Minecraft の方向、相対方向なら null。 */
        public Direction absolute() {
            return switch (name) {
                case "UP" -> Direction.UP;
                case "DOWN" -> Direction.DOWN;
                case "NORTH" -> Direction.NORTH;
                case "SOUTH" -> Direction.SOUTH;
                case "EAST" -> Direction.EAST;
                case "WEST" -> Direction.WEST;
                default -> null;
            };
        }

        @Override
        public String toString() {
            return "Direction." + name;
        }
    }

    public static final String TYPE = "Direction";

    /** 宣言の順（{@link ScriptModules#TYPES} と同じ）。 */
    public static final java.util.List<String> NAMES = java.util.List.of("UP", "DOWN", "NORTH", "SOUTH", "EAST", "WEST", "FRONT", "BACK", "LEFT", "RIGHT");

    private static final Map<String, Value> VALUES = NAMES.stream().collect(Collectors.toUnmodifiableMap(Function.identity(), Value::new));

    private ScriptDirections() {
    }

    /** 名前の値（知らない名前なら null）。 */
    public static Value of(String name) {
        return name == null ? null : VALUES.get(name.toUpperCase(Locale.ROOT));
    }

    /** Minecraft の方向の値。 */
    public static Value of(Direction direction) {
        return VALUES.get(direction.getName().toUpperCase(Locale.ROOT));
    }

    /** 復元で使う（{@code ScriptHost#resolve}）。{@code Direction} でなければ null。 */
    public static HostValue resolve(String hostType, String hostId) {
        return TYPE.equals(hostType) ? of(hostId) : null;
    }

    /** {@code Direction.UP} などの項目の実装。{@code key} が方向の項目でなければ null。 */
    public static Natives.Function bind(String key) {
        if (!key.startsWith(TYPE + ".")) return null;
        Value v = VALUES.get(key.substring(TYPE.length() + 1));
        return v == null ? null : c -> v;
    }

    /**
     * 絶対方向を求める。相対方向は誤り（向きを持たないブロックの面など）。{@code what} は文言に入れる関数の名前。
     */
    public static Direction requireAbsolute(Object value, String what) {
        if (!(value instanceof Value v)) throw new ScriptError(RuntimeCode.NULL_REFERENCE, what);
        Direction d = v.absolute();
        if (d == null) {
            throw new ScriptError(RuntimeCode.HOST_ERROR, what, v + " は使えません（UP・DOWN・NORTH・SOUTH・EAST・WEST のどれか）");
        }
        return d;
    }

    /** すべての絶対方向の値。 */
    public static Stream<Value> absolutes() {
        return Stream.of(Direction.values()).map(ScriptDirections::of);
    }
}
