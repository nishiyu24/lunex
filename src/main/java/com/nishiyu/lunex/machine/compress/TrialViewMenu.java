package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.network.packet.s2c.CompressS2CPackets.GaugesS2CPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * 元の画面を持たない物（石臼やタンク）の中身を、試運転の間に見る画面（C3）。アイテム・液体・電力の写しを見せる。
 * 画面を持つ物は、元の画面を開く（{@link TrialWatch}）。
 */
public final class TrialViewMenu extends AbstractContainerMenu {

    /** ラージチェストと同じ数。これより大きい倉庫は、入っている物だけを詰めて見せる。 */
    private static final int MAX = 54, MAX_GAUGES = 8;

    /** 棒で見せる量。 */
    public record Gauge(Kind kind, Component label, int now, int max) {
        public static final StreamCodec<RegistryFriendlyByteBuf, List<Gauge>> LIST = StreamCodec.composite(
                ByteBufCodecs.VAR_INT.map(i -> Kind.values()[i], Kind::ordinal), Gauge::kind, ComponentSerialization.STREAM_CODEC, Gauge::label,
                ByteBufCodecs.VAR_INT, Gauge::now, ByteBufCodecs.VAR_INT, Gauge::max, Gauge::new).apply(ByteBufCodecs.list(MAX_GAUGES));

        public Component text() {
            return label.copy().append(String.format(" %,d / %,d %s", now, max, kind == Kind.FLUID ? "mB" : "FE"));
        }
    }

    public enum Kind {FLUID, ENERGY}

    private final @Nullable BlockEntity from;
    private final @Nullable ServerPlayer viewer;
    private final Container items;
    private final int rows;
    private List<Gauge> gauges;

    private TrialViewMenu(int id, int rows, List<Gauge> gauges, @Nullable BlockEntity from, @Nullable ServerPlayer viewer) {
        super(ModRegistries.TRIAL_VIEW_MENU.get(), id);
        this.rows = rows;
        this.gauges = gauges;
        this.from = from;
        this.viewer = viewer;
        this.items = new Copies(rows * 9);
        for (int i = 0; i < rows * 9; i++) addSlot(new Slot(items, i, 8 + i % 9 * 18, 18 + i / 9 * 18));
        copyItems();
    }

    /** クライアントの側。 */
    public static TrialViewMenu receive(int id, RegistryFriendlyByteBuf buf) {
        return new TrialViewMenu(id, buf.readVarInt(), Gauge.LIST.decode(buf), null, null);
    }

    public void receive(List<Gauge> now) {
        gauges = now;
    }

    /** @return 見せる中身のあるブロックだったか */
    static boolean open(ServerPlayer player, BlockPos pos) {
        BlockEntity be = player.level().getBlockEntity(pos);
        if (be == null) return false;
        int rows = Math.ceilDiv(Math.min(items(be).size(), MAX), 9);
        List<Gauge> gauges = gauges(be);
        if (rows == 0 && gauges.isEmpty()) return false;
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new TrialViewMenu(id, rows, gauges, be, player), CompressText.VIEW_ONLY_OF.with(be.getBlockState().getBlock().getName())), buf -> {
            buf.writeVarInt(rows);
            Gauge.LIST.encode(buf, gauges);
        });
        return true;
    }

    public int rows() {
        return rows;
    }

    public List<Gauge> gauges() {
        return gauges;
    }

    // ==========================================
    // 写す
    // ==========================================

    /** 口を 1 つ選ぶ。面によって見える物が違うときは、いちばん多く見える面。 */
    private static <T> @Nullable T best(BlockEntity be, BlockCapability<T, @Nullable Direction> cap, ToIntFunction<T> size) {
        T best = null;
        for (int i = -1; i < 6; i++) {
            T h = be.getLevel().getCapability(cap, be.getBlockPos(), be.getBlockState(), be, i < 0 ? null : Direction.from3DDataValue(i));
            if (h != null && (best == null || size.applyAsInt(h) > size.applyAsInt(best))) best = h;
        }
        return best;
    }

    private static List<ItemStack> items(BlockEntity be) {
        IItemHandler h = best(be, Capabilities.ItemHandler.BLOCK, IItemHandler::getSlots);
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; h != null && i < h.getSlots(); i++) {
            ItemStack s = h.getStackInSlot(i);
            if (h.getSlots() <= MAX || !s.isEmpty() && out.size() < MAX) out.add(s.copy());
        }
        return out.isEmpty() && h != null && h.getSlots() > 0 ? List.of(ItemStack.EMPTY) : out;
    }

    private static List<Gauge> gauges(BlockEntity be) {
        List<Gauge> out = new ArrayList<>();
        IFluidHandler tanks = best(be, Capabilities.FluidHandler.BLOCK, IFluidHandler::getTanks);
        for (int i = 0; tanks != null && i < tanks.getTanks() && out.size() < MAX_GAUGES; i++) {
            FluidStack f = tanks.getFluidInTank(i);
            out.add(new Gauge(Kind.FLUID, f.isEmpty() ? CompressText.NO_FLUID.with() : f.getHoverName(), f.getAmount(), tanks.getTankCapacity(i)));
        }
        IEnergyStorage energy = best(be, Capabilities.EnergyStorage.BLOCK, IEnergyStorage::getMaxEnergyStored);
        if (energy != null && out.size() < MAX_GAUGES) out.add(new Gauge(Kind.ENERGY, CompressText.POWER.with(), energy.getEnergyStored(), energy.getMaxEnergyStored()));
        return List.copyOf(out);
    }

    private void copyItems() {
        if (from == null) return;
        List<ItemStack> now = items(from);
        for (int i = 0; i < items.getContainerSize(); i++) items.setItem(i, i < now.size() ? now.get(i) : ItemStack.EMPTY);
    }

    @Override
    public void broadcastChanges() {
        if (from != null && !from.isRemoved()) {
            List<Gauge> now = TrialBubble.inside(viewer.level(), from.getBlockPos(), () -> {
                copyItems();
                return gauges(from);
            });
            if (!now.equals(gauges)) {
                gauges = now;
                PacketDistributor.sendToPlayer(viewer, new GaugesS2CPacket(containerId, now));
            }
        }
        super.broadcastChanges();
    }

    // ==========================================
    // 触らせない
    // ==========================================

    @Override
    public boolean stillValid(Player player) {
        return from == null || !from.isRemoved() && TrialBubble.inside(player.level(), from.getBlockPos(), () -> Container.stillValidBlockEntity(from, player));
    }

    /** 何も動かさない。クライアントでも同じなので、動いたように見えることもない。 */
    @Override
    public void clicked(int slot, int button, ClickType type, Player player) {
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        return ItemStack.EMPTY;
    }

    private static final class Copies extends SimpleContainer {
        Copies(int size) {
            super(size);
        }

        @Override
        public int getMaxStackSize(ItemStack stack) {
            return Integer.MAX_VALUE; // 1 枠に多く入る倉庫の数も、そのまま見せる
        }
    }
}
