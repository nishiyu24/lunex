package com.nishiyu.lunex.network.packet.c2s;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.os.OsStates;
import com.nishiyu.lunex.network.ClientOperations;
import com.nishiyu.lunex.network.ClientOperations.Target;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.codec.NeoForgeStreamCodecs;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** コンピューターとアドバンスドマシンの OS の、クライアント → サーバーのパケット（登録は {@link com.nishiyu.lunex.network.NetworkHandler}）。 */
public final class OsC2SPackets {

    private OsC2SPackets() {
    }

    /**
     * OS の画面で押したこと。受ける操作は {@link ClientOperations}。
     *
     * @param menu 送った人が開いている画面の番号。ほかの画面の物には効かない
     */
    public record OsActionC2SPacket(int menu, Target target, String action, String value) implements CustomPacketPayload {
        public static final Type<OsActionC2SPacket> TYPE = new Type<>(ModRegistries.id("os_action"));
        public static final StreamCodec<FriendlyByteBuf, OsActionC2SPacket> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, OsActionC2SPacket::menu,
                NeoForgeStreamCodecs.enumCodec(Target.class), OsActionC2SPacket::target,
                ByteBufCodecs.STRING_UTF8, OsActionC2SPacket::action,
                ByteBufCodecs.STRING_UTF8, OsActionC2SPacket::value,
                OsActionC2SPacket::new
        );

        @Override
        public Type<OsActionC2SPacket> type() {
            return TYPE;
        }

        public static void handle(OsActionC2SPacket packet, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (context.player() instanceof ServerPlayer player && ClientOperations.accepts(packet.target(), packet.action(), packet.value()))
                    OsStates.act(player, packet.menu(), packet.target(), packet.action(), packet.value());
            });
        }
    }
}
