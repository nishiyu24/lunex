package com.nishiyu.lunex.network.packet.c2s;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeComponentData;
import com.nishiyu.lunex.machine.frame.MainframeActionProviders.IMainframeActionProvider;
import com.nishiyu.lunex.machine.frame.MainframeExtensions.IMainframeExtension;
import com.nishiyu.lunex.network.ClientOperations;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.OperationAccess;
import com.nishiyu.lunex.script.machine.MachineConsole;
import com.nishiyu.lunex.common.block.MainframeAdapterBlockEntity;
import com.nishiyu.lunex.common.block.ProbeBlock;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.Locale;

/**
 * マシン画面（シンプルマシン・プローブ・メインフレーム概要）からサーバーへの操作パケット（登録は {@link com.nishiyu.lunex.network.NetworkHandler}）。
 * 受ける操作は {@link ClientOperations}、対象の確認は {@link OperationAccess}。
 */
public final class MachineC2SPackets {

    /** ファイルの名前の長さの上限。 */
    private static final int MAX_NAME = 128;

    private MachineC2SPackets() {
    }

    public record SimpleMachineActionC2SPacket(BlockPos pos, String action, String name, String payload) implements CustomPacketPayload {

        public static final Type<SimpleMachineActionC2SPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "simple_machine_action"));

        public static final StreamCodec<FriendlyByteBuf, SimpleMachineActionC2SPacket> STREAM_CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, SimpleMachineActionC2SPacket::pos,
                ByteBufCodecs.STRING_UTF8, SimpleMachineActionC2SPacket::action,
                ByteBufCodecs.STRING_UTF8, SimpleMachineActionC2SPacket::name,
                ByteBufCodecs.STRING_UTF8, SimpleMachineActionC2SPacket::payload,
                SimpleMachineActionC2SPacket::new
        );

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(SimpleMachineActionC2SPacket packet, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (!(context.player() instanceof ServerPlayer player)
                        || !ClientOperations.accepts(Target.TERMINAL, packet.action(), packet.payload()) || packet.name().length() > MAX_NAME) return;
                SimpleMachineBlockEntity machine = OperationAccess.terminal(player, packet.pos());
                if (machine != null) MachineConsole.handle(machine, player, packet.action(), packet.name(), packet.payload());
            });
        }
    }

    public record ProbeUpdateC2SPacket(BlockPos pos, Action action, Direction direction, String name) implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<ProbeUpdateC2SPacket> TYPE =
                new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "probe_update"));

        public enum Action {
            TOGGLE_VISIBLE,
            TOGGLE_FACE,
            SET_NAME
        }

        public static final StreamCodec<FriendlyByteBuf, ProbeUpdateC2SPacket> STREAM_CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeBlockPos(packet.pos);
                    buf.writeEnum(packet.action);
                    switch (packet.action) {
                        case TOGGLE_FACE -> buf.writeEnum(packet.direction);
                        case SET_NAME -> buf.writeUtf(packet.name);
                        case TOGGLE_VISIBLE -> {} // 追加データなし
                    }
                },
                buf -> {
                    BlockPos pos = buf.readBlockPos();
                    Action action = buf.readEnum(Action.class);
                    Direction dir = action == Action.TOGGLE_FACE ? buf.readEnum(Direction.class) : null;
                    String name = action == Action.SET_NAME ? buf.readUtf() : "";
                    return new ProbeUpdateC2SPacket(pos, action, dir, name);
                }
        );

        public static void handle(ProbeUpdateC2SPacket packet, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (!(context.player() instanceof ServerPlayer player)
                        || !ClientOperations.accepts(Target.PROBE, packet.action().name().toLowerCase(Locale.ROOT), packet.name())) return;
                ProbeBlockEntity probe = OperationAccess.probe(player, packet.pos());
                if (probe == null) return;
                Level level = player.level();
                BlockState state = probe.getBlockState();
                switch (packet.action()) {
                    case TOGGLE_VISIBLE -> {
                        probe.isDetected = !probe.isDetected;
                        probe.setChanged();
                        if (state.hasProperty(ProbeBlock.ACTIVE)) {
                            state = state.setValue(ProbeBlock.ACTIVE, probe.isDetected);
                            level.setBlock(probe.getBlockPos(), state, 3);
                        }
                        level.sendBlockUpdated(probe.getBlockPos(), state, state, 3);
                    }
                    case TOGGLE_FACE -> {
                        BooleanProperty prop = ProbeBlock.getPropertyByDirection(packet.direction());
                        level.setBlockAndUpdate(probe.getBlockPos(), state.setValue(prop, !state.getValue(prop)));
                    }
                    case SET_NAME -> {
                        probe.setNetworkTag(packet.name());
                        probe.setChanged();
                        level.sendBlockUpdated(probe.getBlockPos(), state, state, 3);
                    }
                }
            });
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record MainframeOverviewActionC2SPacket(BlockPos pos, String action, String payload) implements CustomPacketPayload {

        public static final Type<MainframeOverviewActionC2SPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "mainframe_overview_action"));

        public static final StreamCodec<FriendlyByteBuf, MainframeOverviewActionC2SPacket> STREAM_CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, MainframeOverviewActionC2SPacket::pos,
                ByteBufCodecs.STRING_UTF8, MainframeOverviewActionC2SPacket::action,
                ByteBufCodecs.STRING_UTF8, MainframeOverviewActionC2SPacket::payload,
                MainframeOverviewActionC2SPacket::new
        );

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }

        public static void handle(MainframeOverviewActionC2SPacket packet, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (!(context.player() instanceof ServerPlayer player)) return;
                BlockEntity be = OperationAccess.overviewPart(player, packet.pos());
                if (be == null) return;

                Block targetBlock = be.getBlockState().getBlock();
                if (be instanceof MainframeAdapterBlockEntity adapter && adapter.getOriginalState() != null) {
                    targetBlock = adapter.getOriginalState().getBlock();
                }

                // 部品の処理。受ける操作は、部品が宣言したものだけ
                MainframeComponentData data = MainframeComponentRegistry.get(targetBlock);
                if (data != null && data.getActionProvider() != null
                        && ClientOperations.acceptsOverview(data.getActionProvider().actions(), packet.action(), packet.payload())) {
                    @SuppressWarnings("unchecked")
                    IMainframeActionProvider<BlockEntity> provider = (IMainframeActionProvider<BlockEntity>) data.getActionProvider();
                    if (provider.handleAction(packet.action(), packet.payload(), be, player.level(), player)) return;
                }

                // 部品の処理で済まなければ、親機の拡張へ
                if (be instanceof SimpleMachineBlockEntity machine && machine.isMainframeMaster) {
                    for (IMainframeExtension ext : machine.extensions.values()) {
                        if (ClientOperations.acceptsOverview(ext.actions(), packet.action(), packet.payload())) {
                            ext.onActionReceived(packet.action(), packet.payload(), machine);
                        }
                    }
                }
            });
        }
    }
}
