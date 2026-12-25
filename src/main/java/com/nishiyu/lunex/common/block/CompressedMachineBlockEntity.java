package com.nishiyu.lunex.common.block;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.compress.ProcessEngine;
import com.nishiyu.lunex.machine.compress.ProcessHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** ふつうの圧縮マシン（C6）。信号で止めるほかは、設定がない。 */
public class CompressedMachineBlockEntity extends BlockEntity implements ProcessHolder {

    private final ProcessEngine engine = new ProcessEngine(this);

    public CompressedMachineBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistries.COMPRESSED_MACHINE_BE.get(), pos, state);
    }

    @Override
    public ProcessEngine engine() {
        return engine;
    }

    @Override
    public ItemStack toItem() {
        return engine.toItem(new ItemStack(ModRegistries.COMPRESSED_MACHINE_ITEM.get()), getBlockState().getBlock().getName());
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.saveAdditional(tag, reg);
        engine.save(tag, reg);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.loadAdditional(tag, reg);
        engine.load(tag, reg);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        engine.startClock();
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider reg) {
        return engine.shownTag();
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
