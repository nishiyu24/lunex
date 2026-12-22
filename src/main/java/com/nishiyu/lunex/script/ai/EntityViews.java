package com.nishiyu.lunex.script.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * スクリプトに見せるエンティティの値の決め方（PH-2）。個別プログラム（{@code MobNatives}）と共有 AI（{@link MobAi}）で同じにする。
 * 主スレッドから呼ぶ。
 */
public final class EntityViews {

    private EntityViews() {
    }

    /** {@code level} にいて生きている。別のディメンション・未読込・消えた・死んだものは「いない」。 */
    public static boolean present(@Nullable Entity e, Level level) {
        return e != null && e.level() == level && e.isAlive() && !e.isRemoved();
    }

    /** 足元のブロックの位置。いなければ null（最後の位置は返さない）。 */
    @Nullable
    public static BlockPos position(@Nullable Entity e, Level level) {
        return present(e, level) ? e.blockPosition() : null;
    }

    /** プレイヤーの名前。ログアウトした人・別のディメンションの人も、サーバーが知っていれば返す。分からなければ空。 */
    public static String playerName(@Nullable MinecraftServer server, String uuid, @Nullable Entity live) {
        if (live instanceof Player p) return p.getGameProfile().getName();
        if (server == null) return "";
        UUID id;
        try {
            id = UUID.fromString(uuid);
        } catch (IllegalArgumentException e) {
            return "";
        }
        ServerPlayer online = server.getPlayerList().getPlayer(id);
        if (online != null) return online.getGameProfile().getName();
        GameProfileCache known = server.getProfileCache(); // UUID で引くのは手元の表だけ（通信しない）
        return known == null ? "" : known.get(id).map(com.mojang.authlib.GameProfile::getName).orElse("");
    }
}
