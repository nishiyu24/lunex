package com.nishiyu.lunex.common.block;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.compress.ProcessEngine;
import com.nishiyu.lunex.machine.compress.ProcessHolder;
import com.nishiyu.lunex.machine.os.OsStates;
import com.nishiyu.lunex.script.computer.ProcessNatives;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * AdvancedMachine: Computer を組み込んで圧縮した機械。工程を進める {@link ProcessEngine} と、組み込んだコンピューターそのもの（名前・持ち主・
 * プログラム・動いている続き）の両方を持つ。端末・エディタ・ネットワークは、コンピューターの仕組みをそのまま使う。
 */
public class AdvancedMachineBlockEntity extends ComputerBlockEntity implements ProcessHolder {

    private final ProcessEngine engine = new ProcessEngine(this);
    /** クライアントへの更新を作っている間。工程の数は、画面を開いた人にだけ送る（{@link OsStates}）。 */
    private boolean updating;

    public AdvancedMachineBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistries.ADVANCED_MACHINE_BE.get(), pos, state);
        // プログラムの ProcessFinished
        engine.onFinish(n -> {
            var script = getCore().script();
            if (script != null && script.isRunning()) script.fire(ProcessNatives.FINISHED, n);
        });
    }

    @Override
    public ProcessEngine engine() {
        return engine;
    }

    @Override
    public String name() {
        return getComputerLabel() == null ? "" : getComputerLabel();
    }

    /** 組み込んだコンピューターの名前にする。 */
    @Override
    public void setName(String name) {
        setComputerLabel(name);
    }

    /** 枠の中のコンピューターの続きにする。 */
    public void install(CompoundTag computer) {
        if (level != null) loadWithComponents(computer, level.registryAccess());
    }

    /** 元のコンピューターに戻す中身。 */
    public CompoundTag computer(HolderLookup.Provider reg) {
        CompoundTag t = saveWithoutMetadata(reg).copy();
        t.remove(ProcessEngine.TAG);
        return t;
    }

    @Override
    public ItemStack toItem() {
        String label = getComputerLabel();
        return engine.toItem(new ItemStack(ModRegistries.ADVANCED_MACHINE_ITEM.get()), label == null || label.isBlank() ? getBlockState().getBlock().getName() : Component.literal(label));
    }

    /** メインフレームにはならない。組み立ててから、すぐに戻す（部品にした物も、元に戻る）。 */
    @Override
    public void assembleMainframe(List<BlockPos> parts) {
        super.assembleMainframe(parts);
        disassembleMainframe();
        if (getCore().script() != null) getCore().script().system("§cAn Advanced Machine cannot be assembled into a mainframe.§r");
    }

    static void tick(Level level, BlockPos pos, BlockState state, AdvancedMachineBlockEntity be) {
        ComputerBlockEntity.tick(level, pos, state, be);
        be.engine.serverTick();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.saveAdditional(tag, reg);
        if (updating) return;
        CompoundTag t = new CompoundTag();
        engine.save(t, reg);
        tag.put(ProcessEngine.TAG, t);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.loadAdditional(tag, reg);
        if (tag.contains(ProcessEngine.TAG)) engine.load(tag.getCompound(ProcessEngine.TAG), reg); // 組み込む前のコンピューターには、ない
    }

    @Override
    public void onLoad() {
        super.onLoad();
        engine.startClock();
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider reg) {
        updating = true;
        try {
            CompoundTag t = super.getUpdateTag(reg);
            t.put(ProcessEngine.TAG, engine.shownTag());
            return t;
        } finally {
            updating = false;
        }
    }
}
