package com.nishiyu.lunex.gametest.compress;

import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.network.mcnet.IMCNetDevice.IMCNetBlock;
import com.nishiyu.lunex.script.machine.MachineConsole;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/** AdvancedMachine のブロック。持ち運び・出し入れ・向きは、ふつうの圧縮マシンと同じ。素手で右クリックすると、OS の画面が開く。 */
public class CmAdvancedBlock extends CmMachineBlock implements IMCNetBlock {

    public CmAdvancedBlock(Properties p) {
        super(p);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CmAdvancedBlockEntity(pos, state);
    }

    @Override
    @SuppressWarnings("unchecked")
    public @Nullable <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide || type != CmPrototype.ADVANCED_BE.get() ? null : (BlockEntityTicker<T>) (BlockEntityTicker<CmAdvancedBlockEntity>) CmAdvancedBlockEntity::tick;
    }

    /** 置いた人が持ち主になる（SimpleMachine と同じ）。 */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide || !(level.getBlockEntity(pos) instanceof CmAdvancedBlockEntity be)) return;
        Ownership.placedBy(be.getPersistentData(), placer);
        be.setChanged();
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moving) {
        super.onPlace(state, level, pos, old, moving);
        updateNetworkOnPlace(state, level, pos, old);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        updateNetworkOnRemove(state, level, pos, next);
        super.onRemove(state, level, pos, next, moving);
    }

    @Override
    protected void open(ServerPlayer player, BlockPos pos, CmHolder h) {
        MachineConsole.grantOnOpen((CmAdvancedBlockEntity) h, player); // 画面を開いた人は、プログラムをエディタから読み書きできる
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new CmOsMenu(id, inventory, pos), Component.literal("AdvancedMachine")), pos);
    }
}
