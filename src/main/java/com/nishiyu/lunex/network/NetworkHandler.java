package com.nishiyu.lunex.network;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.network.packet.c2s.AppMessageC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.BioPrinterAiC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.BioPrinterSelectC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.CompressC2SPackets.CompressActionC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.CompressC2SPackets.LookRequestC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.MainframeOverviewActionC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.ProbeUpdateC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.SimpleMachineActionC2SPacket;
import com.nishiyu.lunex.network.packet.s2c.CompressS2CPackets.GaugesS2CPacket;
import com.nishiyu.lunex.network.packet.s2c.CompressS2CPackets.LookS2CPacket;
import com.nishiyu.lunex.network.packet.s2c.CompressS2CPackets.StateS2CPacket;
import com.nishiyu.lunex.network.packet.s2c.CompressS2CPackets.WatchS2CPacket;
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
        registrar.playToServer(CompressActionC2SPacket.TYPE, CompressActionC2SPacket.STREAM_CODEC, CompressActionC2SPacket::handle);
        registrar.playToServer(LookRequestC2SPacket.TYPE, LookRequestC2SPacket.STREAM_CODEC, LookRequestC2SPacket::handle);

        registrar.playToClient(ErrorToastS2CPacket.TYPE, ErrorToastS2CPacket.STREAM_CODEC, ErrorToastS2CPacket::handle);
        registrar.playToClient(AppMessageS2CPacket.TYPE, AppMessageS2CPacket.STREAM_CODEC, AppMessageS2CPacket::handle);
        registrar.playToClient(FileContentS2CPacket.TYPE, FileContentS2CPacket.STREAM_CODEC, FileContentS2CPacket::handle);
        registrar.playToClient(StateS2CPacket.TYPE, StateS2CPacket.STREAM_CODEC, StateS2CPacket::handle);
        registrar.playToClient(WatchS2CPacket.TYPE, WatchS2CPacket.STREAM_CODEC, WatchS2CPacket::handle);
        registrar.playToClient(GaugesS2CPacket.TYPE, GaugesS2CPacket.STREAM_CODEC, GaugesS2CPacket::handle);
        registrar.playToClient(LookS2CPacket.TYPE, LookS2CPacket.STREAM_CODEC, LookS2CPacket::handle);
    }
}