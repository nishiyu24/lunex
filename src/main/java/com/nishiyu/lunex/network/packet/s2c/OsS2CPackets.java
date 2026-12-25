package com.nishiyu.lunex.network.packet.s2c;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.os.OsStates;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** コンピューターとアドバンスドマシンの OS の、サーバー → クライアントのパケット（登録は {@link com.nishiyu.lunex.network.NetworkHandler}）。 */
public final class OsS2CPackets {

    private OsS2CPackets() {
    }

    /** 開いている画面に見せる内容（{@link OsStates}）。 @param menu 画面の番号 @param whole すべての項目か、変わった項目だけか */
    public record OsStateS2CPacket(int menu, boolean whole, CompoundTag tag) implements CustomPacketPayload {
        public static final Type<OsStateS2CPacket> TYPE = new Type<>(ModRegistries.id("os_state"));
        public static final StreamCodec<RegistryFriendlyByteBuf, OsStateS2CPacket> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, OsStateS2CPacket::menu, ByteBufCodecs.BOOL, OsStateS2CPacket::whole, ByteBufCodecs.TRUSTED_COMPOUND_TAG, OsStateS2CPacket::tag, OsStateS2CPacket::new);

        @Override
        public Type<OsStateS2CPacket> type() {
            return TYPE;
        }

        public void handle(IPayloadContext context) {
            context.enqueueWork(() -> OsStates.receive(menu, whole, tag));
        }
    }
}
