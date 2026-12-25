package com.nishiyu.lunex.network.packet.c2s;

import com.nishiyu.lunex.common.registry.ModRegistries;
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
