package com.nishiyu.lunex.gametest;

import com.mojang.authlib.GameProfile;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.network.packet.s2c.S2CPackets.AppMessageS2CPacket;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.UsernameCache;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * MOD のパケットを、本物と同じ経路でやり取りする偽のプレイヤー（S-3）。{@link #send} は、登録したハンドラーまで接続の入口から通る。
 * サーバーが送ったものは {@link #received} で調べられる。バニラの偽のプレイヤーは、MOD のパケットを受け取れず、観戦者にもなれない。
 * 試験が終わったら（失敗しても）サーバーから抜ける。
 */
final class TestPlayer {

    final ServerPlayer player;
    /** 権限（OP は 2 以上）。サーバーの OP の一覧は使わない（足すと、開発用の {@code run/ops.json} を書き換えてしまう）。 */
    int permissions;
    private final EmbeddedChannel channel;
    private final boolean[] arrived;

    private TestPlayer(MinecraftServer server, ServerLevel level, CommonListenerCookie cookie, EmbeddedChannel channel, boolean[] arrived) {
        this.player = new ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation()) {
            @Override
            protected int getPermissionLevel() {
                return permissions;
            }
        };
        this.channel = channel;
        this.arrived = arrived;
    }

    /** サバイバルの、OP ではないプレイヤーを {@code pos}（ワールドの座標）に立たせる。 */
    static TestPlayer join(GameTestHelper helper, Vec3 pos) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "gt_" + UUID.randomUUID().toString().substring(0, 8)), false);
        boolean[] arrived = new boolean[1];
        Connection connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            protected void channelRead0(ChannelHandlerContext context, Packet<?> packet) {
                arrived[0] = true;
                super.channelRead0(context, packet);
            }
        };
        EmbeddedChannel channel = new EmbeddedChannel();
        TestPlayer out = new TestPlayer(server, level, cookie, channel, arrived);
        ServerPlayer p = out.player;
        channel.pipeline().addLast("packet_handler", connection);
        channel.pipeline().fireChannelActive();
        NetworkRegistry.configureMockConnection(connection);
        server.getPlayerList().placeNewPlayer(connection, p, cookie);
        p.setGameMode(GameType.SURVIVAL);
        p.setNoGravity(true);
        p.setInvulnerable(true);
        p.teleportTo(level, pos.x, pos.y, pos.z, 0, 0);
        // 本物のクライアントは、チャンクを受け取るたびに返事をする。返事をしないと、サーバーは次のチャンクを送らない
        p.connection.chunkSender.onChunkBatchReceivedByClient(64);
        out.received();
        helper.testInfo.addListener(new GameTestListener() {
            @Override
            public void testStructureLoaded(GameTestInfo info) {
            }

            @Override
            public void testPassed(GameTestInfo info, GameTestRunner runner) {
                out.leave();
            }

            @Override
            public void testFailed(GameTestInfo info, GameTestRunner runner) {
                out.leave();
            }

            @Override
            public void testAddedForRerun(GameTestInfo old, GameTestInfo next, GameTestRunner runner) {
            }
        });
        return out;
    }

    void leave() {
        if (!player.hasDisconnected()) player.getServer().getPlayerList().remove(player);
        player.disconnect();
        forgetName(player.getUUID());
    }

    /** NeoForge は、入った人の名前を {@code run/usernamecache.json} に覚え続ける。試験の人の分は残さない。 */
    private static void forgetName(UUID id) {
        try {
            var remove = UsernameCache.class.getDeclaredMethod("removeUsername", UUID.class);
            remove.setAccessible(true);
            remove.invoke(null, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** クライアントが送ったのと同じように、サーバーの受け口へ渡す。 */
    void send(CustomPacketPayload payload) {
        player.connection.handleCustomPayload(new ServerboundCustomPayloadPacket(payload));
    }

    /**
     * 接続の入口から流す。{@link #send} と違い、間に挟まった仕組みも通る。
     *
     * @return サーバーの受け口まで届いたか
     */
    boolean wire(CustomPacketPayload payload) {
        arrived[0] = false;
        channel.writeInbound(new ServerboundCustomPayloadPacket(payload));
        return arrived[0];
    }

    private final List<CustomPacketPayload> packets = new ArrayList<>();
    private final List<String> notices = new ArrayList<>();
    private final List<Object> all = new ArrayList<>();

    private void drain() {
        channel.runPendingTasks();
        for (Object o; (o = channel.readOutbound()) != null; ) {
            all.add(o);
            if (o instanceof ClientboundCustomPayloadPacket p && p.payload().type().id().getNamespace().equals(Lunex.MODID)) packets.add(p.payload());
            if (o instanceof ClientboundSystemChatPacket chat && chat.overlay()) notices.add(chat.content().getString());
        }
    }

    private static <T> List<T> take(List<T> from) {
        List<T> out = List.copyOf(from);
        from.clear();
        return out;
    }

    /** 前に見た後に届いた、この MOD のパケット。 */
    List<CustomPacketPayload> received() {
        drain();
        return take(packets);
    }

    /** 前に見た後に届いた、{@code type} のパケット（バニラと NeoForge の物も）。 */
    <T> List<T> received(Class<T> type) {
        drain();
        List<T> out = all.stream().filter(type::isInstance).map(type::cast).toList();
        all.clear();
        return out;
    }

    /** 前に見た後に、画面の下に出た文。 */
    List<String> notices() {
        drain();
        return take(notices);
    }

    /** 前に見た後に届いた、{@code action} の {@link AppMessageS2CPacket}。 */
    List<AppMessageS2CPacket> received(String action) {
        return received().stream().filter(p -> p instanceof AppMessageS2CPacket m && m.action().equals(action)).map(AppMessageS2CPacket.class::cast).toList();
    }

    /** 手に持っているもので、上の面を右クリックする（素手なら、ブロックの画面が開く）。観戦中の扱いもバニラと同じ。 */
    void use(BlockPos pos) {
        player.gameMode.useItemOn(player, player.serverLevel(), player.getMainHandItem(), InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
    }

    void moveTo(ServerLevel level, Vec3 pos) {
        player.teleportTo(level, pos.x, pos.y, pos.z, 0, 0);
    }
}
