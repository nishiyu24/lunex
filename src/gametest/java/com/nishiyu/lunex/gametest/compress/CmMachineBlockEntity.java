package com.nishiyu.lunex.gametest.compress;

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
public class CmMachineBlockEntity extends BlockEntity implements CmHolder {

    private final CmEngine engine = new CmEngine(this);

    public CmMachineBlockEntity(BlockPos pos, BlockState state) {
        super(CmPrototype.MACHINE_BE.get(), pos, state);
    }

    @Override
    public CmEngine engine() {
        return engine;
    }

    @Override
    public ItemStack toItem() {
        return engine.toItem(new ItemStack(CmPrototype.MACHINE_ITEM.get()), "圧縮マシン");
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
        CompoundTag t = new CompoundTag();
        t.put("Look", engine.look());
        return t;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
