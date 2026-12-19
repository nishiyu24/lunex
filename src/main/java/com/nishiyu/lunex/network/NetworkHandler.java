package com.nishiyu.lunex.network;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.network.packet.c2s.AppMessageC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.BioPrinterAiC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.BioPrinterSelectC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.MainframeOverviewActionC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.ProbeUpdateC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.SimpleMachineActionC2SPacket;
import com.nishiyu.lunex.network.packet.s2c.S2CPackets.AppMessageS2CPacket;
import com.nishiyu.lunex.network.packet.s2c.S2CPackets.ErrorToastS2CPacket;
import com.nishiyu.lunex.network.packet.s2c.S2CPackets.FileContentS2CPacket;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public class NetworkHandler {

    public static void register(final RegisterPayloadHandlersEvent event) {
        // registrarの引数にMODIDを渡し、バージョンを指定
        final PayloadRegistrar registrar = event.registrar(Lunex.MODID).versioned("1.0");

        registrar.playToServer(AppMessageC2SPacket.TYPE, AppMessageC2SPacket.STREAM_CODEC, AppMessageC2SPacket::handle);
        registrar.playToServer(ProbeUpdateC2SPacket.TYPE, ProbeUpdateC2SPacket.STREAM_CODEC, ProbeUpdateC2SPacket::handle);
        registrar.playToServer(SimpleMachineActionC2SPacket.TYPE, SimpleMachineActionC2SPacket.STREAM_CODEC, SimpleMachineActionC2SPacket::handle);
        registrar.playToServer(BioPrinterSelectC2SPacket.TYPE, BioPrinterSelectC2SPacket.STREAM_CODEC, BioPrinterSelectC2SPacket::handle);
        registrar.playToServer(BioPrinterAiC2SPacket.TYPE, BioPrinterAiC2SPacket.STREAM_CODEC, BioPrinterAiC2SPacket::handle);
        registrar.playToServer(MainframeOverviewActionC2SPacket.TYPE, MainframeOverviewActionC2SPacket.STREAM_CODEC, MainframeOverviewActionC2SPacket::handle);

        registrar.playToClient(ErrorToastS2CPacket.TYPE, ErrorToastS2CPacket.STREAM_CODEC, ErrorToastS2CPacket::handle);
        registrar.playToClient(AppMessageS2CPacket.TYPE, AppMessageS2CPacket.STREAM_CODEC, AppMessageS2CPacket::handle);
        registrar.playToClient(FileContentS2CPacket.TYPE, FileContentS2CPacket.STREAM_CODEC, FileContentS2CPacket::handle);
    }
}