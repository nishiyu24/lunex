package com.nishiyu.lunex.machine.menu;

import com.nishiyu.lunex.machine.menu.MainframePanels.AbstractRightPanel;
import com.nishiyu.lunex.common.block.MainframeAdapterBlockEntity; // ★追加
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState; // ★追加

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

/**
 * メインフレーム画面の UI 登録: ブロックごとの右パネルと、下部タブ（全体共通／ブロック別）。
 */
public class MainframeUIRegistry {

    public interface PanelFactory {
        AbstractRightPanel create(BlockPos pos, BlockEntity be);
    }

    private static final Map<Block, PanelFactory> REGISTRY = new HashMap<>();

    public static void register(Block block, PanelFactory factory) {
        REGISTRY.put(block, factory);
    }

    public static AbstractRightPanel createRightPanel(BlockPos pos, BlockEntity be) {
        if (be == null) return null;

        Block block = be.getBlockState().getBlock();

        // ★修正: Adapterの場合は包まれている本来のブロックを取得する
        if (be instanceof MainframeAdapterBlockEntity adapter) {
            BlockState original = adapter.getOriginalState();
            if (original != null) {
                block = original.getBlock();
            }
        }

        PanelFactory factory = REGISTRY.get(block);
        if (factory != null) {
            return factory.create(pos, be);
        }
        return null;
    }

    public static Component getDisplayBlockName(BlockEntity be) {
        if (be == null) return Component.empty();

        // ★名前の表示もAdapterの中身を反映させる
        if (be instanceof MainframeAdapterBlockEntity adapter && adapter.getOriginalState() != null) {
            return adapter.getOriginalState().getBlock().getName();
        }

        return be.getBlockState().getBlock().getName();
    }

    // ------------------------------------------------------------------
    // 下部タブ（旧 MainframeBottomTabRegistry）
    // ------------------------------------------------------------------

    private static final List<BottomTabEntry> GLOBAL_TABS = new ArrayList<>();
    private static final Map<Block, List<Supplier<IdeScreenFramework.IBottomTab>>> BLOCK_TABS = new HashMap<>();

    public static void registerGlobal(Supplier<IdeScreenFramework.IBottomTab> tabSupplier, BiPredicate<SimpleMachineBlockEntity, Level> condition) {
        GLOBAL_TABS.add(new BottomTabEntry(tabSupplier, condition));
    }

    public static void registerBlockTab(Block block, Supplier<IdeScreenFramework.IBottomTab> tabSupplier) {
        BLOCK_TABS.computeIfAbsent(block, k -> new ArrayList<>()).add(tabSupplier);
    }

    public static List<IdeScreenFramework.IBottomTab> getTabsFor(SimpleMachineBlockEntity master, Level level) {
        List<IdeScreenFramework.IBottomTab> tabs = new ArrayList<>();

        for (BottomTabEntry entry : GLOBAL_TABS) {
            if (entry.condition.test(master, level)) {
                tabs.add(entry.tabSupplier.get());
            }
        }

        Set<Class<?>> addedClasses = new HashSet<>();
        for (BlockPos p : master.mainframeParts) {
            BlockState state = level.getBlockState(p);
            Block block = state.getBlock();

            if (BLOCK_TABS.containsKey(block)) {
                for (Supplier<IdeScreenFramework.IBottomTab> supplier : BLOCK_TABS.get(block)) {
                    IdeScreenFramework.IBottomTab tabInstance = supplier.get();
                    if (tabInstance != null && addedClasses.add(tabInstance.getClass())) {
                        tabs.add(tabInstance);
                    }
                }
            }
        }
        return tabs;
    }

    private record BottomTabEntry(Supplier<IdeScreenFramework.IBottomTab> tabSupplier, BiPredicate<SimpleMachineBlockEntity, Level> condition) {}
}