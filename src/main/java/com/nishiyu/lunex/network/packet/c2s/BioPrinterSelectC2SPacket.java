package com.nishiyu.lunex.network.packet.c2s;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.BioPrinterBlockEntity;
import com.nishiyu.lunex.network.ClientOperations;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.OperationAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * BioPrinter の特性・ビヘイビアの選択切り替え（COMPILATION_SPEC §10.5 PX-3）。
 * 旧 {@code clickMenuButton(100 + id / 200 + 添字)} の数値 ID を、ID 文字列（ResourceLocation）に置き換える。
 */
public record BioPrinterSelectC2SPacket(int containerId, boolean trait, ResourceLocation id) implements CustomPacketPayload {

    public static final Type<BioPrinterSelectC2SPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "bio_printer_select"));

    public static final StreamCodec<FriendlyByteBuf, BioPrinterSelectC2SPacket> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, BioPrinterSelectC2SPacket::containerId,
            ByteBufCodecs.BOOL, BioPrinterSelectC2SPacket::trait,
            ResourceLocation.STREAM_CODEC, BioPrinterSelectC2SPacket::id,
            BioPrinterSelectC2SPacket::new
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(BioPrinterSelectC2SPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)
                    || !ClientOperations.accepts(Target.BIO_PRINTER, packet.trait() ? "toggle_trait" : "toggle_behavior", packet.id().toString())) return;
            BioPrinterBlockEntity printer = OperationAccess.bioPrinter(player, packet.containerId());
            if (printer == null) return;
            if (packet.trait()) printer.toggleTrait(packet.id());
            else printer.toggleBehavior(packet.id());
        });
    }
}
