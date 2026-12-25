package com.nishiyu.lunex.gametest.compress;

import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * AdvancedMachine: SimpleMachine を組み込んで圧縮した機械。工程を進める {@link CmEngine} と、組み込んだコンピューターそのもの（名前・持ち主・
 * プログラム・動いている続き）の両方を持つ。端末・エディタ・ネットワークは、SimpleMachine の仕組みをそのまま使う。
 */
public class CmAdvancedBlockEntity extends SimpleMachineBlockEntity implements CmHolder {

    private final CmEngine engine = new CmEngine(this);
    /** クライアントに、見た目をまだ送っていないか。 */
    private boolean fresh = true;
    /** クライアントへの更新を作っている間。工程の数は、画面を開いた人にだけ送る（{@link CmNet}）。 */
    private boolean updating;

    public CmAdvancedBlockEntity(BlockPos pos, BlockState state) {
        super(CmPrototype.ADVANCED_BE.get(), pos, state);
        // プログラムの ProcessFinished
        engine.onFinish = n -> {
            var script = getCore().script();
            if (script != null && script.isRunning()) script.fire(CmScript.FINISHED, n);
        };
    }

    @Override
    public CmEngine engine() {
        return engine;
    }

    /** 枠の中の SimpleMachine の続きにする。 */
    void install(CompoundTag computer) {
        if (level != null) loadWithComponents(computer, level.registryAccess());
    }

    /** 元の SimpleMachine に戻す中身。 */
    CompoundTag computer(HolderLookup.Provider reg) {
        CompoundTag t = saveWithoutMetadata(reg).copy();
        t.remove(CmEngine.TAG);
        return t;
    }

    @Override
    public ItemStack toItem() {
        String label = getMachineLabel();
        return engine.toItem(new ItemStack(CmPrototype.ADVANCED_ITEM.get()), label == null || label.isBlank() ? "AdvancedMachine" : label);
    }

    /** メインフレームにはならない。組み立ててから、すぐに戻す（部品にした物も、元に戻る）。 */
    @Override
    public void assembleMainframe(List<BlockPos> parts) {
        super.assembleMainframe(parts);
        disassembleMainframe();
        if (getCore().script() != null) getCore().script().system("§cAdvancedMachine は、メインフレームにできません§r");
    }

    static void tick(Level level, BlockPos pos, BlockState state, CmAdvancedBlockEntity be) {
        SimpleMachineBlockEntity.tick(level, pos, state, be);
        be.engine.serverTick();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.saveAdditional(tag, reg);
        if (updating) return;
        CompoundTag t = new CompoundTag();
        engine.save(t, reg);
        tag.put(CmEngine.TAG, t);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.loadAdditional(tag, reg);
        if (!tag.contains(CmEngine.TAG)) return; // コンピューターの表示だけの更新
        engine.load(tag.getCompound(CmEngine.TAG), reg);
        fresh = true;
    }

    @Override
    public void onLoad() {
        super.onLoad();
        engine.startClock();
    }

    /** チャンクと一緒に送る分。見た目も入れる。 */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider reg) {
        CompoundTag t = light(reg), e = new CompoundTag();
        e.put("Look", engine.look());
        t.put(CmEngine.TAG, e);
        return t;
    }

    private CompoundTag light(HolderLookup.Provider reg) {
        updating = true;
        try {
            return super.getUpdateTag(reg);
        } finally {
            updating = false;
        }
    }

    /** 端末に 1 行出るたびに届くので、見た目（数十 KB になることがある）は、変わった後の 1 回だけ付ける。 */
    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        boolean all = fresh;
        fresh = false;
        return ClientboundBlockEntityDataPacket.create(this, (be, reg) -> all ? getUpdateTag(reg) : light(reg));
    }
}
