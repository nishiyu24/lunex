package com.nishiyu.lunex.network.packet.c2s;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.compress.CompressStates;
import com.nishiyu.lunex.machine.compress.LookStore;
import com.nishiyu.lunex.network.ClientOperations;
import com.nishiyu.lunex.network.ClientOperations.Target;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.codec.NeoForgeStreamCodecs;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** 機械の圧縮の、クライアント → サーバーのパケット（登録は {@link com.nishiyu.lunex.network.NetworkHandler}）。受ける操作は {@link ClientOperations}。 */
public final class CompressC2SPackets {

    private CompressC2SPackets() {
    }

    /**
     * シンプルマシンとプローブの画面の横の欄と、アドバンスドマシンの OS の操作。
     *
     * @param menu 送った人が開いている画面の番号。ほかの画面の物には効かない
     */
    public record CompressActionC2SPacket(int menu, Target target, String action, String value) implements CustomPacketPayload {
        public static final Type<CompressActionC2SPacket> TYPE = new Type<>(ModRegistries.id("compress_action"));
        public static final StreamCodec<FriendlyByteBuf, CompressActionC2SPacket> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CompressActionC2SPacket::menu,
                NeoForgeStreamCodecs.enumCodec(Target.class), CompressActionC2SPacket::target,
                ByteBufCodecs.STRING_UTF8, CompressActionC2SPacket::action,
                ByteBufCodecs.STRING_UTF8, CompressActionC2SPacket::value,
                CompressActionC2SPacket::new
        );

        @Override
        public Type<CompressActionC2SPacket> type() {
            return TYPE;
        }

        public static void handle(CompressActionC2SPacket packet, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (context.player() instanceof ServerPlayer player && ClientOperations.accepts(packet.target(), packet.action(), packet.value()))
                    CompressStates.act(player, packet.menu(), packet.target(), packet.action(), packet.value());
            });
        }
    }

    /** 持っていない見た目を頼む（{@link LookStore}）。 */
    public record LookRequestC2SPacket(String id) implements CustomPacketPayload {
        public static final Type<LookRequestC2SPacket> TYPE = new Type<>(ModRegistries.id("compress_look_request"));
        public static final StreamCodec<FriendlyByteBuf, LookRequestC2SPacket> STREAM_CODEC = StreamCodec.composite(ByteBufCodecs.STRING_UTF8, LookRequestC2SPacket::id, LookRequestC2SPacket::new);

        @Override
        public Type<LookRequestC2SPacket> type() {
            return TYPE;
        }

        public static void handle(LookRequestC2SPacket packet, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (context.player() instanceof ServerPlayer player && ClientOperations.accepts(Target.LOOK, "request", packet.id())) LookStore.send(player, packet.id());
            });
        }
    }
}
