package com.nishiyu.lunex.gametest.compress;

import com.nishiyu.lunex.Lunex;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerSynchronizer;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 試運転の間、枠の中のブロックの<b>元の画面</b>を、見るだけで開く（C3）。MOD の画面も、MOD を知らずに開ける。
 * <ol>
 * <li>本人の代わりに、素手の<b>身代わり</b>がブロックを右クリックする。開こうとした画面だけを受け取り、ほかの変化は、その場で元に戻す</li>
 * <li>画面は、身代わりの物として作る。身代わりは観戦者なので、罠のチェストは信号を出さず、樽も開かない。身代わりに届く物は、本人へ流す</li>
 * <li>本人の側には、クリックもボタンも受け付けない {@link View} を置く。画面から届く MOD のパケットも捨てる</li>
 * </ol>
 */
public final class CmWatch {

    /** 閉じた後に、画面が設定を送ってくることがある（Create は、画面が消えるときに送る）。 */
    private static final long LINGER = 1000;
    private static final String FILTER = "lunex_cm_watch";

    /** 右クリックすると画面を開かずに中身が変わった物（石臼は、できた粉を渡す）。二度と、身代わりに触らせない。 */
    private static final Set<Block> TOUCHY = new HashSet<>();
    /** 身代わりが触っている間のワールド。この間に落ちる物は、後で元に戻す中身と二重になるので、出さない。 */
    private static @Nullable ServerLevel touching;

    private CmWatch() {
    }

    /** この画面は見るだけだと、クライアントに知らせる。 */
    record Watching(int menu) implements CustomPacketPayload {
        static final Type<Watching> TYPE = new Type<>(CmPrototype.id("cm_watch"));
        static final StreamCodec<RegistryFriendlyByteBuf, Watching> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Watching::menu, Watching::new);

        @Override
        public Type<Watching> type() {
            return TYPE;
        }
    }

    private static int shown = -1;

    /** クライアントで、見るだけの画面か。 */
    public static boolean shown(AbstractContainerMenu menu) {
        return menu.containerId != 0 && menu.containerId == shown;
    }

    public static void forget() {
        shown = -1;
    }

    static void register(IEventBus modBus, IEventBus bus) {
        modBus.addListener((RegisterPayloadHandlersEvent e) -> e.registrar("1").playToClient(Watching.TYPE, Watching.CODEC, (w, c) -> shown = w.menu()));
        bus.addListener((EntityJoinLevelEvent e) -> {
            if (touching != null && e.getLevel() == touching) e.setCanceled(true);
        });
    }

    static boolean isStandIn(Player player) {
        return player instanceof StandIn;
    }

    static boolean watching(Player player) {
        return player.containerMenu instanceof View || player.containerMenu instanceof CmViewMenu;
    }

    /** @return 元の画面を開いたか。画面を持たない物なら {@code false} */
    static boolean open(ServerPlayer player, BlockHitResult hit) {
        CmBubble bubble = CmBubble.at(player.level(), hit.getBlockPos());
        StandIn who = click(player, hit, bubble.region());
        if (who == null || who.asked == null) return false;
        MenuProvider asked = who.asked;
        who.spectator = true;
        AbstractContainerMenu[] made = new AbstractContainerMenu[1];
        OptionalInt id = player.openMenu(new MenuProvider() {
            @Override
            public Component getDisplayName() {
                return asked.getDisplayName();
            }

            @Override
            public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player p) {
                who.follow();
                made[0] = asked.createMenu(id, who.getInventory(), who);
                if (made[0] == null) return null;
                who.containerMenu = made[0];
                return new View(id, made[0], who, bubble);
            }

            @Override
            public void writeClientSideData(AbstractContainerMenu menu, RegistryFriendlyByteBuf buf) {
                asked.writeClientSideData(made[0], buf);
            }

            @Override
            public boolean shouldTriggerClientSideContainerClosingOnOpen() {
                return asked.shouldTriggerClientSideContainerClosingOnOpen();
            }
        }, who.data);
        if (id.isEmpty()) return false;
        filter(player, Long.MAX_VALUE);
        PacketDistributor.sendToPlayer(player, new Watching(id.getAsInt()));
        return true;
    }

    // ==========================================
    // 身代わりが触る
    // ==========================================

    /** @return 触った身代わり。触らせなかったか、途中で例外が出たら {@code null} */
    private static @Nullable StandIn click(ServerPlayer player, BlockHitResult hit, CmRegion region) {
        ServerLevel level = player.serverLevel();
        BlockState state = level.getBlockState(hit.getBlockPos());
        if (TOUCHY.contains(state.getBlock()) || level.captureBlockSnapshots) return null;
        Map<BlockPos, CompoundTag> before = new HashMap<>();
        region.forEach(p -> {
            BlockEntity be = level.getBlockState(p).hasBlockEntity() ? level.getBlockEntity(p) : null;
            if (be != null) before.put(p.immutable(), be.saveWithoutMetadata(level.registryAccess()).copy());
        });
        StandIn who = new StandIn(player);
        boolean failed = false;
        touching = level;
        level.captureBlockSnapshots = true; // 変わったブロックを控え、隣にもクライアントにも知らせない
        try {
            who.gameMode.useItemOn(who, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
        } catch (RuntimeException e) {
            Lunex.LOGGER.warn("[CM-0] {} の画面を開けませんでした", state, e);
            failed = true;
        }
        level.captureBlockSnapshots = false;
        List<BlockSnapshot> changed = List.copyOf(level.capturedBlockSnapshots);
        level.capturedBlockSnapshots.clear();
        boolean touched = undo(level, changed, before);
        touching = null;
        if (failed || touched && who.asked == null) TOUCHY.add(state.getBlock());
        return failed ? null : who;
    }

    /** @return 元に戻す物があったか */
    private static boolean undo(ServerLevel level, List<BlockSnapshot> changed, Map<BlockPos, CompoundTag> before) {
        level.restoringBlockSnapshots = true;
        for (BlockSnapshot s : changed.reversed()) s.restore(CmSnapshot.QUIET);
        level.restoringBlockSnapshots = false;
        boolean touched = !changed.isEmpty();
        for (Map.Entry<BlockPos, CompoundTag> e : before.entrySet()) {
            BlockEntity be = level.getBlockEntity(e.getKey());
            if (be == null || be.saveWithoutMetadata(level.registryAccess()).equals(e.getValue())) continue;
            be.loadWithComponents(e.getValue(), level.registryAccess());
            be.setChanged();
            level.sendBlockUpdated(e.getKey(), be.getBlockState(), be.getBlockState(), Block.UPDATE_CLIENTS);
            touched = true;
        }
        return touched;
    }

    /** 本人と同じ名前・位置で、手には何も持たない。名前が同じなので、持ち主を調べる MOD も通る。 */
    private static final class StandIn extends FakePlayer {

        private final ServerPlayer real;
        private @Nullable MenuProvider asked;
        private @Nullable Consumer<RegistryFriendlyByteBuf> data;
        private boolean spectator;

        StandIn(ServerPlayer real) {
            super(real.serverLevel(), real.getGameProfile());
            this.real = real;
            connection = new ServerGamePacketListenerImpl(real.server, new Connection(PacketFlow.SERVERBOUND), this, CommonListenerCookie.createInitial(real.getGameProfile(), false)) {
                @Override
                public void send(Packet<?> packet) {
                    send(packet, null);
                }

                /** 独自の同期をする画面は、自分の持ち主（身代わり）へ送る。 */
                @Override
                public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
                    if (spectator) real.connection.send(packet, listener);
                }
            };
            follow();
        }

        /** 位置と持ち物を、本人に合わせる。画面には、本人の持ち物の欄もある。 */
        void follow() {
            if (spectator) {
                Inventory from = real.getInventory(), to = getInventory();
                for (int i = 0; i < from.getContainerSize(); i++) to.setItem(i, from.getItem(i));
                to.selected = from.selected;
            }
            absMoveTo(real.getX(), real.getY(), real.getZ(), real.getYRot(), real.getXRot());
        }

        @Override
        public boolean isSpectator() {
            return spectator;
        }

        @Override
        public OptionalInt openMenu(@Nullable MenuProvider menu, @Nullable Consumer<RegistryFriendlyByteBuf> writer) {
            if (!spectator) {
                asked = menu;
                data = writer;
            }
            return OptionalInt.empty();
        }

        @Override
        public void closeContainer() {
            if (real.containerMenu instanceof View v && v.who == this) real.closeContainer();
        }
    }

    // ==========================================
    // 見るだけにする
    // ==========================================

    /** 本人が開いている画面の、サーバーの側。中身を送るだけで、何も受け付けない。 */
    private static final class View extends AbstractContainerMenu {

        private final AbstractContainerMenu inner;
        private final StandIn who;
        private final CmBubble bubble;

        View(int id, AbstractContainerMenu inner, StandIn who, CmBubble bubble) {
            super(null, id);
            this.inner = inner;
            this.who = who;
            this.bubble = bubble;
        }

        @Override
        public void clicked(int slot, int button, ClickType type, Player player) {
        }

        @Override
        public boolean clickMenuButton(Player player, int id) {
            return false;
        }

        @Override
        public ItemStack quickMoveStack(Player player, int slot) {
            return ItemStack.EMPTY;
        }

        /** 試運転が終わったら閉じる。もう一度開けば、触れる画面になる。 */
        @Override
        public boolean stillValid(Player player) {
            return bubble.running() && bubble.call(() -> inner.stillValid(who));
        }

        @Override
        public void removed(Player player) {
            bubble.run(() -> inner.removed(who));
            filter(who.real, Util.getMillis() + LINGER);
        }

        @Override
        public void broadcastChanges() {
            who.follow();
            bubble.run(inner::broadcastChanges);
        }

        // ここから下は、中の画面にそのまま渡す

        @Override
        public MenuType<?> getType() {
            return inner.getType();
        }

        @Override
        public boolean isValidSlotIndex(int slot) {
            return inner.isValidSlotIndex(slot);
        }

        @Override
        public Slot getSlot(int slot) {
            return inner.getSlot(slot);
        }

        @Override
        public net.minecraft.core.NonNullList<ItemStack> getItems() {
            return inner.getItems();
        }

        @Override
        public OptionalInt findSlot(Container container, int slot) {
            return inner.findSlot(container, slot);
        }

        @Override
        public void setSynchronizer(ContainerSynchronizer synchronizer) {
            inner.setSynchronizer(synchronizer);
        }

        @Override
        public void sendAllDataToRemote() {
            inner.sendAllDataToRemote();
        }

        @Override
        public void broadcastFullState() {
            inner.broadcastFullState();
        }

        /** クライアントが「動かしたつもり」の枠。中の画面が、違いに気付いて送り直す。 */
        @Override
        public void setRemoteSlot(int slot, ItemStack stack) {
            inner.setRemoteSlot(slot, stack);
        }

        @Override
        public void setRemoteSlotNoCopy(int slot, ItemStack stack) {
            inner.setRemoteSlotNoCopy(slot, stack);
        }

        @Override
        public void setRemoteCarried(ItemStack stack) {
            inner.setRemoteCarried(stack);
        }

        @Override
        public ItemStack getCarried() {
            return inner.getCarried();
        }

        @Override
        public void suppressRemoteUpdates() {
            inner.suppressRemoteUpdates();
        }

        @Override
        public void resumeRemoteUpdates() {
            inner.resumeRemoteUpdates();
        }

        @Override
        public int getStateId() {
            return inner.getStateId();
        }

        @Override
        public int incrementStateId() {
            return inner.incrementStateId();
        }
    }

    /**
     * {@code until} まで、本人から届く MOD のパケットを捨てる。画面の種類を確かめる物は {@link View} が相手なので効かないが、
     * ブロックの位置を書いて送る設定（Create や Mekanism）は、画面と関係なく届く。
     */
    private static void filter(ServerPlayer player, long until) {
        Channel channel = player.connection.getConnection().channel();
        if (channel == null || channel.pipeline().get("packet_handler") == null) return;
        if (channel.pipeline().get(FILTER) instanceof Filter f) f.until = until;
        else if (until == Long.MAX_VALUE) channel.pipeline().addBefore("packet_handler", FILTER, new Filter());
    }

    private static final class Filter extends ChannelInboundHandlerAdapter {

        private volatile long until = Long.MAX_VALUE;

        @Override
        public void channelRead(ChannelHandlerContext context, Object packet) {
            if (packet instanceof ServerboundCustomPayloadPacket p && Util.getMillis() < until) {
                String from = p.payload().type().id().getNamespace();
                if (!from.equals("minecraft") && !from.equals("neoforge") && !from.equals("c")) return;
            }
            context.fireChannelRead(packet);
        }
    }
}
