package com.nishiyu.lunex.common.block;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.compress.ProcessEngine;
import com.nishiyu.lunex.machine.compress.ProcessHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** ふつうのマシン（C6）。信号で止めるほかは、設定がない。 */
public class MachineBlockEntity extends BlockEntity implements ProcessHolder {

    private final ProcessEngine engine = new ProcessEngine(this);
    private String name = "";

    public MachineBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistries.MACHINE_BE.get(), pos, state);
    }

    @Override
    public ProcessEngine engine() {
        return engine;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public void setName(String name) {
        this.name = name;
        setChanged();
    }

    /** 人に見せる名前。付けていなければ「マシン」。 */
    static Component title(String name) {
        return name.isBlank() ? ModRegistries.MACHINE.get().getName() : Component.literal(name);
    }

    @Override
    public ItemStack toItem() {
        return engine.toItem(new ItemStack(ModRegistries.MACHINE_ITEM.get()), title(name));
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.saveAdditional(tag, reg);
        engine.save(tag, reg);
        if (!name.isEmpty()) tag.putString("Name", name);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.loadAdditional(tag, reg);
        engine.load(tag, reg);
        name = tag.getString("Name");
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
