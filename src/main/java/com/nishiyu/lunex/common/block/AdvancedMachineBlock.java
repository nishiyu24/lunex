package com.nishiyu.lunex.common.block;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.machine.compress.AdvancedMachineMenu;
import com.nishiyu.lunex.machine.compress.ProcessHolder;
import com.nishiyu.lunex.network.mcnet.IMCNetDevice.IMCNetBlock;
import com.nishiyu.lunex.script.machine.MachineConsole;
import net.minecraft.core.BlockPos;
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
public class AdvancedMachineBlock extends CompressedMachineBlock implements IMCNetBlock {

    public AdvancedMachineBlock(Properties p) {
        super(p);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new AdvancedMachineBlockEntity(pos, state);
    }

    @Override
    @SuppressWarnings("unchecked")
    public @Nullable <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide || type != ModRegistries.ADVANCED_MACHINE_BE.get() ? null : (BlockEntityTicker<T>) (BlockEntityTicker<AdvancedMachineBlockEntity>) AdvancedMachineBlockEntity::tick;
    }

    /** 置いた人が持ち主になる（SimpleMachine と同じ）。 */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide || !(level.getBlockEntity(pos) instanceof AdvancedMachineBlockEntity be)) return;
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
    protected void open(ServerPlayer player, BlockPos pos, ProcessHolder h) {
        if (h.engine().process() == null) { // 工程を読めない間は、理由だけを出す
            player.sendSystemMessage(h.engine().status());
            return;
        }
        MachineConsole.grantOnOpen((AdvancedMachineBlockEntity) h, player); // 画面を開いた人は、プログラムをエディタから読み書きできる
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new AdvancedMachineMenu(id, inventory, pos), getName()), pos);
    }
}
