package com.nishiyu.lunex.gametest.compress;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;

/**
 * 電気と水のポートを試すための、ほかの MOD の代わりの機械。圧縮の側は、この機械を特別に扱わない。
 * <ul>
 * <li>洗浄機: 砂 1 個・水 {@link #WATER} mB・{@link #USE} FE/t × {@link #TIME} tick から、粘土玉 1 個</li>
 * <li>発電機: 石炭 1 個で {@link #BURN} tick の間、{@link #MAKE} FE/t を作り、隣へ送る</li>
 * </ul>
 */
public class DemoMachineBlock extends Block implements EntityBlock {

    public static final int WATER = 100, USE = 40, TIME = 50, BURN = 1600, MAKE = 60;
    private static final int FULL = 10_000;

    private final boolean generator;

    public DemoMachineBlock(Properties p, boolean generator) {
        super(p);
        this.generator = generator;
    }

    static void registerCapabilities(RegisterCapabilitiesEvent e) {
        e.registerBlockEntity(Capabilities.ItemHandler.BLOCK, CompressDemo.DEMO_BE.get(), (be, side) -> be.items);
        e.registerBlockEntity(Capabilities.FluidHandler.BLOCK, CompressDemo.DEMO_BE.get(), (be, side) -> be.generator() ? null : be.tank);
        e.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, CompressDemo.DEMO_BE.get(), (be, side) -> be.battery);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty() || !(level.getBlockEntity(pos) instanceof Entity be)) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (!be.items.isItemValid(0, stack) && (generator || FluidUtil.getFluidContained(stack).isEmpty())) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (!level.isClientSide) {
            if (be.items.isItemValid(0, stack)) player.setItemInHand(hand, be.items.insertItem(0, stack, false));
            else FluidUtil.interactWithFluidHandler(player, hand, be.tank);
            player.displayClientMessage(Component.literal(be.status()), true);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof Entity be) player.displayClientMessage(Component.literal(be.status()), true);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState now, boolean moving) {
        if (!state.is(now.getBlock()) && level.getBlockEntity(pos) instanceof Entity be) for (int i = 0; i < 2; i++) popResource(level, pos, be.items.getStackInSlot(i));
        super.onRemove(state, level, pos, now, moving);
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new Entity(pos, state);
    }

    @Override
    public @Nullable <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null : (l, p, s, be) -> ((Entity) be).serverTick();
    }

    public static class Entity extends BlockEntity {

        /** 0 は材料、1 はできた物。 */
        final ItemStackHandler items = new ItemStackHandler(2) {
            @Override
            public boolean isItemValid(int slot, ItemStack s) {
                return slot == 0 && s.is(generator() ? Items.COAL : Items.SAND);
            }

            @Override
            public ItemStack extractItem(int slot, int amount, boolean simulate) {
                return slot == 0 ? ItemStack.EMPTY : super.extractItem(slot, amount, simulate);
            }

            @Override
            protected void onContentsChanged(int slot) {
                setChanged();
            }
        };
        final FluidTank tank = new FluidTank(4000, f -> f.is(Fluids.WATER));
        private int energy, progress;

        final IEnergyStorage battery = new IEnergyStorage() {
            @Override
            public int receiveEnergy(int n, boolean simulate) {
                n = canReceive() ? Math.min(n, FULL - energy) : 0;
                if (!simulate) energy += n;
                return n;
            }

            @Override
            public int extractEnergy(int n, boolean simulate) {
                n = canExtract() ? Math.min(n, energy) : 0;
                if (!simulate) energy -= n;
                return n;
            }

            @Override
            public int getEnergyStored() {
                return energy;
            }

            @Override
            public int getMaxEnergyStored() {
                return FULL;
            }

            @Override
            public boolean canExtract() {
                return generator();
            }

            @Override
            public boolean canReceive() {
                return !generator();
            }
        };

        public Entity(BlockPos pos, BlockState state) {
            super(CompressDemo.DEMO_BE.get(), pos, state);
        }

        boolean generator() {
            return ((DemoMachineBlock) getBlockState().getBlock()).generator;
        }

        private void serverTick() {
            if (generator()) generate();
            else wash();
        }

        private void generate() {
            if (energy + MAKE <= FULL) {
                if (progress == 0 && !items.getStackInSlot(0).isEmpty()) {
                    items.getStackInSlot(0).shrink(1);
                    progress = BURN;
                }
                if (progress > 0) {
                    progress--;
                    energy += MAKE;
                }
            }
            for (Direction d : Direction.values()) {
                IEnergyStorage to = energy == 0 ? null : level.getCapability(Capabilities.EnergyStorage.BLOCK, worldPosition.relative(d), d.getOpposite());
                if (to != null && to.canReceive()) energy -= to.receiveEnergy(energy, false);
            }
            setChanged();
        }

        private void wash() {
            ItemStack made = items.getStackInSlot(1);
            if (items.getStackInSlot(0).isEmpty() || tank.getFluidAmount() < WATER || energy < USE || made.getCount() >= 64) return;
            energy -= USE;
            if (++progress >= TIME) {
                progress = 0;
                items.getStackInSlot(0).shrink(1);
                tank.drain(WATER, IFluidHandler.FluidAction.EXECUTE);
                items.setStackInSlot(1, new ItemStack(Items.CLAY_BALL, made.getCount() + 1));
            }
            setChanged();
        }

        private String status() {
            return generator() ? "発電機: 石炭 " + items.getStackInSlot(0).getCount() + " 個、残り " + progress / 20 + " 秒、電力 " + energy + " FE"
                    : "洗浄機: 砂 " + items.getStackInSlot(0).getCount() + " 個、水 " + tank.getFluidAmount() + " mB、電力 " + energy + " FE、粘土玉 " + items.getStackInSlot(1).getCount() + " 個";
        }

        @Override
        protected void saveAdditional(CompoundTag tag, HolderLookup.Provider reg) {
            super.saveAdditional(tag, reg);
            tag.put("Items", items.serializeNBT(reg));
            tag.put("Tank", tank.writeToNBT(reg, new CompoundTag()));
            tag.putInt("Energy", energy);
            tag.putInt("Progress", progress);
        }

        @Override
        protected void loadAdditional(CompoundTag tag, HolderLookup.Provider reg) {
            super.loadAdditional(tag, reg);
            items.deserializeNBT(reg, tag.getCompound("Items"));
            tank.readFromNBT(reg, tag.getCompound("Tank"));
            energy = tag.getInt("Energy");
            progress = tag.getInt("Progress");
        }
    }
}
