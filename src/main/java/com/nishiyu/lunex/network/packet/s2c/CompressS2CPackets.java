package com.nishiyu.lunex.network.packet.s2c;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.client.compress.LookCache;
import com.nishiyu.lunex.machine.compress.CompressStates;
import com.nishiyu.lunex.machine.compress.TrialViewMenu;
import com.nishiyu.lunex.machine.compress.TrialViewMenu.Gauge;
import com.nishiyu.lunex.machine.compress.TrialWatch;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.List;

/** 機械の圧縮の、サーバー → クライアントのパケット（登録は {@link com.nishiyu.lunex.network.NetworkHandler}）。 */
public final class CompressS2CPackets {

    private CompressS2CPackets() {
    }

    /** 開いている画面に見せる内容（{@link CompressStates}）。 @param menu 画面の番号 */
    public record StateS2CPacket(int menu, CompoundTag tag) implements CustomPacketPayload {
        public static final Type<StateS2CPacket> TYPE = new Type<>(ModRegistries.id("compress_state"));
        public static final StreamCodec<RegistryFriendlyByteBuf, StateS2CPacket> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, StateS2CPacket::menu, ByteBufCodecs.TRUSTED_COMPOUND_TAG, StateS2CPacket::tag, StateS2CPacket::new);

        @Override
        public Type<StateS2CPacket> type() {
            return TYPE;
        }

        public void handle(IPayloadContext context) {
            context.enqueueWork(() -> CompressStates.receive(menu, tag));
        }
    }

    /** 開いた画面は、見るだけ（{@link TrialWatch}）。 */
    public record WatchS2CPacket(int menu) implements CustomPacketPayload {
        public static final Type<WatchS2CPacket> TYPE = new Type<>(ModRegistries.id("compress_watch"));
        public static final StreamCodec<RegistryFriendlyByteBuf, WatchS2CPacket> STREAM_CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, WatchS2CPacket::menu, WatchS2CPacket::new);

        @Override
        public Type<WatchS2CPacket> type() {
            return TYPE;
        }

        public void handle(IPayloadContext context) {
            context.enqueueWork(() -> TrialWatch.receive(menu));
        }
    }

    /** 見るだけの画面の、棒の量（{@link TrialViewMenu}）。アイテムは、いつもの容器と同じ同期で届く。 */
    public record GaugesS2CPacket(int menu, List<Gauge> gauges) implements CustomPacketPayload {
        public static final Type<GaugesS2CPacket> TYPE = new Type<>(ModRegistries.id("compress_gauges"));
        public static final StreamCodec<RegistryFriendlyByteBuf, GaugesS2CPacket> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, GaugesS2CPacket::menu, Gauge.LIST, GaugesS2CPacket::gauges, GaugesS2CPacket::new);

        @Override
        public Type<GaugesS2CPacket> type() {
            return TYPE;
        }

        public void handle(IPayloadContext context) {
            context.enqueueWork(() -> {
                if (context.player().containerMenu instanceof TrialViewMenu m && m.containerId == menu) m.receive(gauges);
            });
        }
    }

    /** 圧縮マシンの見た目。 @param data 圧縮した NBT。空なら、サーバーにもない */
    public record LookS2CPacket(String id, byte[] data) implements CustomPacketPayload {
        public static final Type<LookS2CPacket> TYPE = new Type<>(ModRegistries.id("compress_look"));
        public static final StreamCodec<RegistryFriendlyByteBuf, LookS2CPacket> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, LookS2CPacket::id, ByteBufCodecs.BYTE_ARRAY, LookS2CPacket::data, LookS2CPacket::new);

        @Override
        public Type<LookS2CPacket> type() {
            return TYPE;
        }

        public void handle(IPayloadContext context) {
            context.enqueueWork(() -> LookCache.receive(id, data));
        }
    }
}
