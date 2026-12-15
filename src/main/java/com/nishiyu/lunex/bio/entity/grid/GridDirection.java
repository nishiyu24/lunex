package com.nishiyu.lunex.bio.entity.grid;

import net.minecraft.core.Direction;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * BioMob のグリッド動作（旧タートル API 互換）で使う方向指定の解決ロジック。
 * <p>
 * Lua からは {@code Direction.FRONT} などの文字列定数で方向を受け取り、
 * モブの現在のグリッド向き（水平 4 方向）を基準にワールド上の {@link Direction} へ変換する。
 */
public final class GridDirection {

    /** Lua 側へ公開する {@code Direction} テーブルのキー（値は小文字化した文字列）。 */
    public static final List<String> LUA_CONSTANTS = List.of(
            "UP", "DOWN", "LEFT", "RIGHT", "FRONT", "BACK", "NORTH", "SOUTH", "EAST", "WEST");

    private GridDirection() {
    }

    /**
     * 方向文字列をワールド方向へ解決する。
     *
     * @param facing 現在のグリッド向き（水平方向のみ）
     * @param name   {@code front/forward/back/backward/left/right/up/down/north/south/east/west}（大文字小文字は不問）
     * @return 解決した方向。未知の文字列・null の場合は null
     */
    @Nullable
    public static Direction resolve(Direction facing, @Nullable String name) {
        if (name == null) return null;
        Direction horizontal = facing.getAxis().isHorizontal() ? facing : Direction.NORTH;
        return switch (name.trim().toLowerCase(Locale.ROOT)) {
            case "up" -> Direction.UP;
            case "down" -> Direction.DOWN;
            case "front", "forward" -> horizontal;
            case "back", "backward" -> horizontal.getOpposite();
            case "left" -> horizontal.getCounterClockWise();
            case "right" -> horizontal.getClockWise();
            case "north" -> Direction.NORTH;
            case "south" -> Direction.SOUTH;
            case "east" -> Direction.EAST;
            case "west" -> Direction.WEST;
            default -> null;
        };
    }

    /** 90 度旋回後の向き。 */
    public static Direction turn(Direction facing, boolean left) {
        Direction horizontal = facing.getAxis().isHorizontal() ? facing : Direction.NORTH;
        return left ? horizontal.getCounterClockWise() : horizontal.getClockWise();
    }

    /** エンティティの Y 回転角から最も近い水平方向を求める。 */
    public static Direction fromYaw(float yaw) {
        return Direction.fromYRot(yaw);
    }

    /** 水平方向をエンティティの Y 回転角へ変換する。 */
    public static float toYaw(Direction facing) {
        return facing.toYRot();
    }

    /** Lua グローバル {@code Direction} を定義するチャンク。 */
    public static String luaEnumDefinition() {
        StringBuilder sb = new StringBuilder("Direction = { ");
        for (int i = 0; i < LUA_CONSTANTS.size(); i++) {
            String key = LUA_CONSTANTS.get(i);
            if (i > 0) sb.append(", ");
            sb.append(key).append("='").append(key.toLowerCase(Locale.ROOT)).append('\'');
        }
        return sb.append(" }").toString();
    }
}
