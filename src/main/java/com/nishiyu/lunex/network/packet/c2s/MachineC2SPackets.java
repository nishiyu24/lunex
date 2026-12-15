package com.nishiyu.lunex.network.packet.c2s;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeComponentData;
import com.nishiyu.lunex.machine.frame.MainframeActionProviders.IMainframeActionProvider;
import com.nishiyu.lunex.machine.frame.MainframeExtensions.IMainframeExtension;
import com.nishiyu.lunex.lua.CoreMachineServerLuaVM;
import com.nishiyu.lunex.common.block.MainframeAdapterBlockEntity;
import com.nishiyu.lunex.common.block.PrinterBlockEntity;
import com.nishiyu.lunex.common.block.ProbeBlock;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.machine.frame.MainframeCore;
import com.nishiyu.lunex.machine.frame.MainframeScanner;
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

import java.util.ArrayList;
import java.util.List;

/**
 * マシン画面（シンプルマシン・プローブ・メインフレーム概要）からサーバーへの操作パケット（登録は {@link com.nishiyu.lunex.network.NetworkHandler}）。
 */
public final class MachineC2SPackets {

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
                if (context.player() instanceof ServerPlayer player) {
                    Level level = player.level();
                    BlockEntity be = level.getBlockEntity(packet.pos());

                    if (be instanceof SimpleMachineBlockEntity machineEntity) {
                        switch (packet.action()) {
                            case "execute":
                                if (machineEntity.getCore().vm instanceof CoreMachineServerLuaVM simpleVm) {
                                    simpleVm.executeString(packet.payload());
                                }
                                break;
                            case "clear":
                                if (machineEntity.getCore().vm instanceof CoreMachineServerLuaVM simpleVm) {
                                    simpleVm.terminalLog.clear();
                                    simpleVm.syncClient();
                                }
                                break;
                            case "wipe":
                                if (machineEntity.getCore().machineId != null) {
                                    MainframeCore.removeVM(machineEntity.getCore().machineId);
                                    machineEntity.getCore().vm = MainframeCore.getOrCreateVM(machineEntity.getCore().machineId, machineEntity);
                                    if (machineEntity.getCore().vm instanceof CoreMachineServerLuaVM newVm) {
                                        newVm.syncClient();
                                    }
                                }
                                break;
                            case "help":
                                if (machineEntity.getCore().vm instanceof CoreMachineServerLuaVM simpleVm) {
                                    simpleVm.terminalLog.add("§e--- Available Commands ---§r");
                                    simpleVm.terminalLog.add("  /help     - Show this help message");
                                    simpleVm.terminalLog.add("  /clear    - Clear the screen");
                                    simpleVm.terminalLog.add("  /wipe     - Wipe memory and reboot VM");
                                    simpleVm.terminalLog.add("  /assemble - Attempt to assemble the mainframe");
                                    simpleVm.terminalLog.add("  /exit     - Close the terminal");
                                    simpleVm.syncClient();
                                }
                                break;
                            case "assemble":
                                if (machineEntity.getCore().vm instanceof CoreMachineServerLuaVM simpleVm) {
                                    if (machineEntity.isMainframeMaster) {
                                        simpleVm.terminalLog.add("§cMainframe is already assembled.§r");
                                    } else {
                                        boolean success = MainframeScanner.attemptFormMainframe(level, packet.pos(), context.player());
                                        if (!success) {
                                            simpleVm.terminalLog.add("§cFailed to assemble mainframe. Invalid structure.§r");
                                        }
                                    }
                                    simpleVm.syncClient();
                                }
                                break;
                            case "unknown_cmd":
                                if (machineEntity.getCore().vm instanceof CoreMachineServerLuaVM simpleVm) {
                                    simpleVm.terminalLog.add("§cUnknown command: " + packet.payload() + "§r");
                                    simpleVm.syncClient();
                                }
                                break;
                            case "export":
                                if (machineEntity.getCore().vm instanceof CoreMachineServerLuaVM simpleVm) {
                                    List<String> toExport = new ArrayList<>(simpleVm.successfulPrograms);
                                    String finalCode = String.join("\n", toExport);

                                    if (finalCode.isEmpty()) {
                                        simpleVm.terminalLog.add("§cNo valid program to export.§r");
                                        simpleVm.syncClient();
                                        break;
                                    }

                                    for (Direction dir : Direction.values()) {
                                        BlockEntity neighbor = level.getBlockEntity(packet.pos().relative(dir));
                                        if (neighbor instanceof PrinterBlockEntity printer) {
                                            if (printer.createDisc(packet.name(), finalCode)) {
                                                simpleVm.terminalLog.add("§a[Success] Program '" + packet.name() + "' exported to disk.§r");
                                                simpleVm.syncClient();
                                                break;
                                            }
                                        }
                                    }
                                }
                                break;
                        }
                    }
                }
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
                if (context.player() instanceof ServerPlayer player) {
                    Level level = player.level();
                    BlockPos pos = packet.pos();

                    // すべての処理に対してプレイヤーの近くにあるブロックか確認（セキュリティ対策）
                    if (!level.isLoaded(pos) || player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 64) {
                        return;
                    }

                    BlockEntity be = level.getBlockEntity(pos);
                    switch (packet.action()) {
                        case TOGGLE_VISIBLE -> {
                            if (be instanceof ProbeBlockEntity probe) {
                                probe.isDetected = !probe.isDetected;
                                probe.setChanged();

                                // ★追加・修正: ACTIVEプロパティを更新し、ブロックの同期を行う
                                BlockState state = level.getBlockState(pos);
                                if (state.hasProperty(ProbeBlock.ACTIVE)) {
                                    state = state.setValue(ProbeBlock.ACTIVE, probe.isDetected);
                                    level.setBlock(pos, state, 3);
                                }
                                level.sendBlockUpdated(pos, state, state, 3);
                            }
                        }
                        case TOGGLE_FACE -> {
                            BlockState state = level.getBlockState(pos);
                            if (state.getBlock() instanceof ProbeBlock) {
                                BooleanProperty prop = ProbeBlock.getPropertyByDirection(packet.direction());
                                level.setBlockAndUpdate(pos, state.setValue(prop, !state.getValue(prop)));
                            }
                        }
                        case SET_NAME -> {
                            if (be instanceof ProbeBlockEntity probe) {
                                probe.setNetworkTag(packet.name());
                                probe.setChanged();

                                // ★修正: probe.sync(); の代わりにブロック更新処理を送信
                                BlockState state = level.getBlockState(pos);
                                level.sendBlockUpdated(pos, state, state, 3);
                            }
                        }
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
                if (context.player() instanceof ServerPlayer player) {
                    Level level = player.level();
                    BlockEntity be = level.getBlockEntity(packet.pos());
                    if (be == null) return;

                    Block targetBlock = be.getBlockState().getBlock();
                    if (be instanceof MainframeAdapterBlockEntity adapter && adapter.getOriginalState() != null) {
                        targetBlock = adapter.getOriginalState().getBlock();
                    }

                    // 各種プロバイダによる処理の移譲
                    MainframeComponentData data = MainframeComponentRegistry.get(targetBlock);
                    if (data != null && data.getActionProvider() != null) {
                        @SuppressWarnings("unchecked")
                        IMainframeActionProvider<BlockEntity> provider = (IMainframeActionProvider<BlockEntity>) data.getActionProvider();
                        // 引数に player を渡す
                        if (provider.handleAction(packet.action(), packet.payload(), be, level, player)) {
                            return; // ハンドラで処理が完了した場合はスキップ
                        }
                    }

                    // 拡張機能(Extension)へのブロードキャスト処理
                    if (be instanceof SimpleMachineBlockEntity machine && machine.isMainframeMaster) {
                        for (IMainframeExtension ext : machine.extensions.values()) {
                            ext.onActionReceived(packet.action(), packet.payload(), machine);
                        }
                    }
                }
            });
        }
    }
}
