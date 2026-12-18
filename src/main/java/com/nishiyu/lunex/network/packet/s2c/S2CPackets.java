package com.nishiyu.lunex.network.packet.s2c;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.menu.bioentity.BioEntitySettingsScreen;
import com.nishiyu.lunex.common.client.ClientUtil;
import com.nishiyu.lunex.lua.client.ClientScriptManager;
import com.nishiyu.lunex.network.web.LocalWebSocketServer;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * サーバー → クライアントのパケット（登録は {@link com.nishiyu.lunex.network.NetworkHandler}）。
 */
public final class S2CPackets {

    private S2CPackets() {
    }

    public record AppMessageS2CPacket(String sessionId, String action, CompoundTag payload) implements CustomPacketPayload {
        public static final Type<AppMessageS2CPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "app_msg_s2c"));

        public static final StreamCodec<RegistryFriendlyByteBuf, AppMessageS2CPacket> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, AppMessageS2CPacket::sessionId,
                ByteBufCodecs.STRING_UTF8, AppMessageS2CPacket::action,
                ByteBufCodecs.COMPOUND_TAG, AppMessageS2CPacket::payload,
                AppMessageS2CPacket::new
        );

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void handle(IPayloadContext context) {
            context.enqueueWork(() -> {
                if ("fetch_response".equals(action)) {
                    ClientScriptManager.handleFetchResponse(payload.getString("requestId"), payload.getString("json"));
                } else if ("server_event".equals(action)) {
                    ClientScriptManager.handleServerEvent(sessionId, payload.getString("eventName"), payload.getString("json"));
                } else if (("file_content".equals(action) || "save_result".equals(action))
                        && com.nishiyu.lunex.network.web.LocalWebSocketServer.handleServerReply(payload)) {
                    // Lunex Script のエディタの要求（要求 ID 付き）への応答（PL-4）
                } else if ("file_content".equals(action)) {
                    String programName = payload.getString("programName");
                    String content = payload.getString("content");

                    if (programName == null || programName.isEmpty()) {
                        programName = com.nishiyu.lunex.network.web.LocalWebSocketServer.currentLoadedProgramName;
                    }

                    com.nishiyu.lunex.network.web.LocalWebSocketServer.handleProgramResponse(programName, content);

                } else if ("file_list".equals(action)) {
                    java.util.List<String> list = new java.util.ArrayList<>();
                    net.minecraft.nbt.ListTag nbtList = payload.getList("files", net.minecraft.nbt.Tag.TAG_STRING);
                    for (int i = 0; i < nbtList.size(); i++) {
                        list.add(nbtList.getString(i));
                    }

                    if (Minecraft.getInstance().screen instanceof BioEntitySettingsScreen bioScreen) {
                        bioScreen.receiveItemFiles(list);
                    }

                } else if ("bio_info_sync".equals(action)) {
                    if (Minecraft.getInstance().screen instanceof BioEntitySettingsScreen bioScreen) {
                        bioScreen.receiveBioInfo(payload);
                    }
                }
            });
        }
    }

    public record ErrorToastS2CPacket(String errorMessage) implements CustomPacketPayload {

        public static final CustomPacketPayload.Type<ErrorToastS2CPacket> TYPE = new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("lunex", "error_toast"));

        public static final StreamCodec<FriendlyByteBuf, ErrorToastS2CPacket> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8,
                ErrorToastS2CPacket::errorMessage,
                ErrorToastS2CPacket::new
        );

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(final ErrorToastS2CPacket data, final IPayloadContext context) {
            context.enqueueWork(() -> {
                ClientUtil.showErrorToast(data.errorMessage());
            });
        }
    }

    public record FileContentS2CPacket(String content) implements CustomPacketPayload {

        public static final Type<FileContentS2CPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "file_content"));

        public static final StreamCodec<FriendlyByteBuf, FileContentS2CPacket> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, FileContentS2CPacket::content,
                FileContentS2CPacket::new
        );

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void handle(IPayloadContext context) {
            context.enqueueWork(() -> {
                String targetProgram = LocalWebSocketServer.currentLoadedProgramName;
                String fileData = this.content();

                LocalWebSocketServer.handleProgramResponse(targetProgram, fileData);

                // ★変更: 毎秒のVM状態監視パケットの場合はログを出さない
                if (targetProgram != null && !targetProgram.startsWith("[STATE]")) {
                    Lunex.LOGGER.info("[Packet] File content received and forwarded to Web Editor: " + targetProgram);
                }
            });
        }
    }
}
