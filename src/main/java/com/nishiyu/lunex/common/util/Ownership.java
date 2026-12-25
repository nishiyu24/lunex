package com.nishiyu.lunex.common.util;

import com.nishiyu.lunex.common.datagen.LunexLanguageProvider.Translatable;
import com.mojang.authlib.GameProfile;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.util.FakePlayer;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;

/**
 * コンピューターとモブの持ち主と「非公開」（S-3。DESIGN_PLAN.md B §5.8）。保存の鍵はこのクラスだけが読み書きする。{@code data} は、コンピューターなら
 * {@code MainframeCore.persistentData}、モブなら {@code getPersistentData()}。
 *
 * <ul>
 *   <li>既定は公開で、だれでも使える。非公開の間は、持ち主と管理者（権限 2 以上か、1 人用のワールドの持ち主）だけが使える</li>
 *   <li>切り替えてよいのは、持ち主と管理者。持ち主がいなければ、非公開にした人が持ち主になる</li>
 *   <li>持ち主のいない「非公開」はない（だれも使えなくなるため、公開とみなす）</li>
 * </ul>
 */
public final class Ownership {

    private static final String OWNER = "OwnerUUID";
    private static final String PRIVATE = "IsPrivateMode";

    @Translatable(en = "This is private. Its owner is %s.", ja = "非公開です。持ち主は %s です。")
    public static final String MSG_PRIVATE = "message.lunex.private";

    private Ownership() {
    }

    @Nullable
    public static UUID owner(CompoundTag data) {
        return data.hasUUID(OWNER) ? data.getUUID(OWNER) : null;
    }

    public static boolean isPrivate(CompoundTag data) {
        return data.getBoolean(PRIVATE) && data.hasUUID(OWNER);
    }

    /** 権限 2 以上か、1 人用のワールドの持ち主（LAN に公開したワールドを開いた人も）。 */
    public static boolean isAdmin(ServerPlayer player) {
        return player.hasPermissions(2) || player.getServer() != null && player.getServer().isSingleplayerOwner(player.getGameProfile());
    }

    /** 開いて使ってよいか。 */
    public static boolean mayUse(CompoundTag data, ServerPlayer player) {
        return !isPrivate(data) || player.getUUID().equals(owner(data)) || isAdmin(player);
    }

    /** 設置した人を持ち主にする（プレイヤーのふりをする装置は、持ち主にならない）。 */
    public static void placedBy(CompoundTag data, @Nullable Object placer) {
        if (placer instanceof ServerPlayer player && !(player instanceof FakePlayer)) data.putUUID(OWNER, player.getUUID());
    }

    /**
     * 公開・非公開を切り替える。
     *
     * @return 切り替えた（切り替えてよい人でなければ、何も変えずに false）
     */
    public static boolean setPrivate(CompoundTag data, ServerPlayer player, boolean on) {
        UUID owner = owner(data);
        if (owner != null && !owner.equals(player.getUUID()) && !isAdmin(player)) return false;
        if (owner == null && on) data.putUUID(OWNER, player.getUUID());
        data.putBoolean(PRIVATE, on); // 鍵は消さない（クライアントの写しは合わせるだけなので、消したことが伝わらない）
        return true;
    }

    /** 持ち主の名前（サーバーが知らなければ UUID、いなければ空文字）。 */
    public static String ownerName(CompoundTag data, @Nullable MinecraftServer server) {
        UUID owner = owner(data);
        if (owner == null) return "";
        ServerPlayer online = server == null ? null : server.getPlayerList().getPlayer(owner);
        if (online != null) return online.getGameProfile().getName();
        Optional<GameProfile> known = server == null || server.getProfileCache() == null ? Optional.empty() : server.getProfileCache().get(owner);
        return known.map(GameProfile::getName).orElse(owner.toString());
    }

    /** 使えない理由。 */
    public static MutableComponent refusal(CompoundTag data, ServerPlayer player) {
        return Component.translatable(MSG_PRIVATE, ownerName(data, player.getServer())).withStyle(ChatFormatting.RED);
    }
}
