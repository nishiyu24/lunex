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
 * BioPrinter で、作るモブに載せる共有 AI を選ぶ（PE-6）。{@code aiId} が空ならなし。サーバーは読み込んだ定義にない ID を拒む
 * （{@code BioPrinterBlockEntity#selectAi}）。
 */
public record BioPrinterAiC2SPacket(int containerId, String aiId) implements CustomPacketPayload {

    public static final Type<BioPrinterAiC2SPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "bio_printer_ai"));

    /** ID の長さの上限（ResourceLocation として十分な長さ）。 */
    public static final int MAX_LENGTH = 256;

    public static final StreamCodec<FriendlyByteBuf, BioPrinterAiC2SPacket> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, BioPrinterAiC2SPacket::containerId,
            ByteBufCodecs.stringUtf8(MAX_LENGTH), BioPrinterAiC2SPacket::aiId,
            BioPrinterAiC2SPacket::new
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(BioPrinterAiC2SPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !ClientOperations.accepts(Target.BIO_PRINTER, "select_ai", packet.aiId())) return;
            BioPrinterBlockEntity printer = OperationAccess.bioPrinter(player, packet.containerId());
            if (printer != null) printer.selectAi(packet.aiId());
        });
    }
}
