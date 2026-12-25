package com.nishiyu.lunex.script;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * プログラムのいるワールドの時刻・天気・近くのプレイヤー（PH-3。DESIGN_PLAN.md B5.12）。コンピューターと個別プログラムの {@code Server} で
 * 同じ値になるよう、ここだけで決める。チャンクは読み込まない。
 */
public final class ServerViews {

    /** {@code GetNearbyPlayers} の半径の上限（ブロック）。 */
    public static final int MAX_PLAYER_RADIUS = 64;
    private static final int DAY_TICKS = 24000;

    private ServerViews() {
    }

    /** 1 日の時刻（0〜23999。0 は朝 6 時）。{@code TimeBetween} と同じ数え方。 */
    public static int dayTime(long levelDayTime) {
        return (int) Math.floorMod(levelDayTime, (long) DAY_TICKS);
    }

    /** プレイヤーを数えてよいか（生きていて、観戦中でなく、{@code level} にいて、{@code center} からの距離が {@code radius} 以下）。 */
    public static boolean inRange(ServerPlayer p, Level level, Vec3 center, double radius) {
        return p.level() == level && p.isAlive() && !p.isRemoved() && !p.isSpectator() && p.position().distanceToSqr(center) <= radius * radius;
    }

    /**
     * 近くのプレイヤーの名前。近い順（同じ距離なら名前の順）。
     *
     * @throws IllegalArgumentException 半径が 0〜{@link #MAX_PLAYER_RADIUS} でない
     */
    public static List<String> nearbyPlayers(Level level, Vec3 center, int radius) {
        if (radius < 0 || radius > MAX_PLAYER_RADIUS) {
            throw new IllegalArgumentException("radius は 0 以上 " + MAX_PLAYER_RADIUS + " 以下（" + radius + "）");
        }
        List<ServerPlayer> found = new ArrayList<>();
        for (var p : level.players()) if (p instanceof ServerPlayer sp && inRange(sp, level, center, radius)) found.add(sp);
        found.sort(Comparator.comparingDouble((ServerPlayer p) -> p.position().distanceToSqr(center)).thenComparing(p -> p.getGameProfile().getName()));
        List<String> names = new ArrayList<>();
        for (ServerPlayer p : found) names.add(p.getGameProfile().getName());
        return names;
    }
}
