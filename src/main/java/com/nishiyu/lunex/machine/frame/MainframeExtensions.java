package com.nishiyu.lunex.machine.frame;

import com.nishiyu.lunex.common.block.MainframeAdapterBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.util.ItemMoves;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CrafterBlock;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 外部ブロック（バニラのクラフター・かまど）をメインフレームへ組み込む拡張（{@link com.nishiyu.lunex.machine.frame.MainframeExtensions.IMainframeExtension} の実装）。
 */
public final class MainframeExtensions {

    private MainframeExtensions() {
    }

    public static class CrafterExtension implements IMainframeExtension {

        private int tickCounter = 0;

        public CrafterExtension() { }

        @Override
        public void onAssembled(SimpleMachineBlockEntity master) {

        }

        @Override
        public void onDisassembled(SimpleMachineBlockEntity master) {

        }

        @Override
        public CompoundTag serializeNBT(HolderLookup.Provider provider) { return new CompoundTag(); }

        @Override
        public void deserializeNBT(CompoundTag tag, HolderLookup.Provider provider) { }

        @Override
        public Object getCapabilityInstance() { return this; }

        @Override
        public void tick(Level level, SimpleMachineBlockEntity master) {
            if (level.isClientSide) return;

            tickCounter++;
            // ★修正: 毎tickのフラグ監視を撤廃。純粋に1秒に1回のオートクラフトのみを処理する
            if (tickCounter >= 20) {
                tickCounter = 0;

                List<BlockPos> crafters = master.componentPositions.get("minecraft:crafter");
                if (crafters == null || crafters.isEmpty()) return;

                for (BlockPos pos : crafters) {
                    if (level.getBlockEntity(pos) instanceof MainframeAdapterBlockEntity adapter) {
                        if (adapter.getPersistentData().getBoolean("AutoCraftActive")) {
                            tryAutoCraft(master, adapter, level);
                        }
                    }
                }
            }
        }

        // ★追加: イベント駆動で外部(ActionProvider)から即時実行するためのパブリックメソッド
        public void forceCraft(SimpleMachineBlockEntity master, MainframeAdapterBlockEntity crafterAdapter, Level level) {
            tryAutoCraft(master, crafterAdapter, level);
        }

        /**
         * 覚えたレシピで 1 回作る。素材がそろわないとき・画面に出した物と違う物ができるとき・できた物の置き場所がないときは、何も変えない。
         * 素材は番号ではなく「何をいくつ」で選び、取り出しと置くのを {@link MainframeStorage#exchange} で一度に行う（S-4）。
         */
        private void tryAutoCraft(SimpleMachineBlockEntity master, MainframeAdapterBlockEntity crafterAdapter, Level level) {
            CompoundTag saved = crafterAdapter.getPersistentData().getCompound("CrafterRecipe");
            Item expected = item(saved.getString("Slot_9"));
            if (expected == Items.AIR) return;

            List<Item> grid = new ArrayList<>();
            Map<Item, Integer> needs = new LinkedHashMap<>();
            for (int i = 0; i < 9; i++) {
                Item item = item(saved.getString("Slot_" + i));
                grid.add(item);
                if (item != Items.AIR) needs.merge(item, 1, Integer::sum);
            }

            Map<Item, Iterator<ItemStack>> picked = new HashMap<>();
            for (Map.Entry<Item, Integer> need : needs.entrySet()) {
                List<ItemStack> found = master.mainframeStorage.find(need.getKey(), need.getValue());
                if (found == null) return;
                picked.put(need.getKey(), found.iterator());
            }
            List<ItemStack> cells = grid.stream().map(i -> i == Items.AIR ? ItemStack.EMPTY : picked.get(i).next()).toList();

            CraftingInput input = CraftingInput.of(3, 3, cells);
            CraftingRecipe recipe = CrafterBlock.getPotentialResults(level, input).map(RecipeHolder::value).orElse(null);
            if (recipe == null) return;
            ItemStack result = recipe.assemble(input, level.registryAccess());
            if (!result.is(expected)) return;

            List<ItemStack> give = new ArrayList<>(List.of(result));
            for (ItemStack left : recipe.getRemainingItems(input)) if (!left.isEmpty()) give.add(left);
            master.mainframeStorage.exchange(cells.stream().filter(s -> !s.isEmpty()).toList(), give);
        }
    }

    private static Item item(String id) {
        ResourceLocation key = id.isEmpty() ? null : ResourceLocation.tryParse(id);
        return key == null ? Items.AIR : BuiltInRegistries.ITEM.get(key);
    }

    public static class FurnaceExtension implements IMainframeExtension {

        // 1秒(20tick)ごとにまとめてエネルギーを消費する (10/tick * 20 = 200)
        private static final int ENERGY_PER_SECOND = 200;
        /** 「焼いている間も、素材が倉庫にある」しるし（S-4）。ないのに焼いている途中なら、素材は前の版が取り出してある。 */
        private static final String INPUT_IN_STORAGE = "SmeltInputInStorage";
        private int tickCounter = 19; // 読み込みの後の最初の tick で、前の版の素材を返す

        public FurnaceExtension() { }

        @Override
        public void onAssembled(SimpleMachineBlockEntity master) { }

        @Override
        public void onDisassembled(SimpleMachineBlockEntity master) { }

        @Override
        public CompoundTag serializeNBT(HolderLookup.Provider provider) { return new CompoundTag(); }

        @Override
        public void deserializeNBT(CompoundTag tag, HolderLookup.Provider provider) { }

        @Override
        public Object getCapabilityInstance() { return this; }

        @Override
        public void tick(Level level, SimpleMachineBlockEntity master) {
            if (level.isClientSide) return;

            // ★真の解決策: 毎tickの処理を廃止し、Crafterと同様に1秒(20tick)に1回のバッチ処理にする
            tickCounter++;
            if (tickCounter < 20) return;
            tickCounter = 0;

            List<BlockPos> furnaces = master.componentPositions.get("minecraft:furnace");
            if (furnaces == null || furnaces.isEmpty()) return;

            // 焼いている素材は、できあがるまで倉庫に置いたままなので、2 台が同じ 1 個を焼かないように数えておく
            Map<Item, Integer> claimed = new HashMap<>();
            for (BlockPos pos : furnaces) {
                if (!(level.getBlockEntity(pos) instanceof MainframeAdapterBlockEntity adapter)) continue;
                CompoundTag data = adapter.getPersistentData();
                returnOldInput(master, adapter);

                Item target = item(data.getString("SmeltTarget"));
                if (target != Items.AIR && data.getBoolean("AutoSmeltActive")) processSmelting(master, adapter, level, target, claimed);
            }
        }

        /** 前の版は、焼き始めに素材を取り出していた。その 1 個を倉庫へ返して、今の版の形にする。 */
        private void returnOldInput(SimpleMachineBlockEntity master, MainframeAdapterBlockEntity adapter) {
            CompoundTag data = adapter.getPersistentData();
            if (data.getBoolean(INPUT_IN_STORAGE)) return;
            Item target = item(data.getString("SmeltTarget"));
            if (data.getInt("CookTime") > 0 && target != Items.AIR) {
                ItemMoves.drop(master.getLevel(), master.getBlockPos().above(), master.mainframeStorage.insert(new ItemStack(target), false));
            }
            data.putBoolean(INPUT_IN_STORAGE, true);
            adapter.setChanged();
        }

        /** 1 秒分だけ焼く。素材は、できあがったときに、結果と一度に入れ替える。途中で素材がなくなったら、はじめからになる。 */
        private void processSmelting(SimpleMachineBlockEntity master, MainframeAdapterBlockEntity adapter, Level level, Item target, Map<Item, Integer> claimed) {
            CompoundTag data = adapter.getPersistentData();
            List<ItemStack> inputs = master.mainframeStorage.find(target, claimed.getOrDefault(target, 0) + 1);
            if (inputs == null) {
                setProgress(adapter, level, 0);
                return;
            }

            int total = data.getInt("CookTimeTotal") > 0 ? data.getInt("CookTimeTotal") : 200;
            int cookTime = data.getInt("CookTime");
            if (cookTime < total) {
                if (!master.consumeActionEnergy(ENERGY_PER_SECOND)) {
                    claimed.merge(target, 1, Integer::sum);
                    return;
                }
                cookTime = Math.min(total, cookTime + 20);
            }

            // 結果の置き場所がなければ、焼けたまま待つ
            if (cookTime >= total && finish(master, level, inputs.getLast(), item(data.getString("SmeltResult")))) cookTime = 0;
            else claimed.merge(target, 1, Integer::sum);
            setProgress(adapter, level, cookTime);
        }

        private static boolean finish(SimpleMachineBlockEntity master, Level level, ItemStack in, Item expected) {
            SingleRecipeInput input = new SingleRecipeInput(in);
            ItemStack result = level.getRecipeManager().getRecipeFor(RecipeType.SMELTING, input, level)
                    .map(r -> r.value().assemble(input, level.registryAccess())).orElse(ItemStack.EMPTY);
            return !result.isEmpty() && result.is(expected) && master.mainframeStorage.exchange(List.of(in), List.of(result));
        }

        private static void setProgress(MainframeAdapterBlockEntity adapter, Level level, int cookTime) {
            CompoundTag data = adapter.getPersistentData();
            if (data.getInt("CookTime") == cookTime) return;
            data.putInt("CookTime", cookTime);
            adapter.setChanged();
            level.sendBlockUpdated(adapter.getBlockPos(), adapter.getBlockState(), adapter.getBlockState(), 2);
        }
    }

    /**
     * アドオンがメインフレームの「サーバーサイドのバックエンド機能」
     * （自動クラフト、リソース管理、外部ストレージ連携など）を動的に追加するためのインターフェース。
     */
    public interface IMainframeExtension {
        /** メインフレームが合体・再構築された際に呼ばれます。 */
        void onAssembled(SimpleMachineBlockEntity master);

        /** メインフレームが解体された際に呼ばれます。 */
        void onDisassembled(SimpleMachineBlockEntity master);

        /** 保存処理 */
        CompoundTag serializeNBT(HolderLookup.Provider provider);

        /** 読み込み処理 */
        void deserializeNBT(CompoundTag tag, HolderLookup.Provider provider);

        /**
         * ポート等から要求された際に提供するインスタンス（Capabilityの中身等）を返します。
         */
        Object getCapabilityInstance();

        /**
         * 毎Tick処理（自動クラフトや定期搬出入など）。
         */
        default void tick(Level level, SimpleMachineBlockEntity master) {}

        /** クライアントから受ける操作の名前。ここにない名前は {@link #onActionReceived} に届かない（S-3）。 */
        default java.util.Set<String> actions() {
            return java.util.Set.of();
        }

        /**
         * 拡張機能専用のカスタムパケットを受け取った際の処理。
         * （※ブロック単位の処理は ActionProvider で行い、こちらは「マシン全体」の処理用です）
         */
        default void onActionReceived(String action, String value, SimpleMachineBlockEntity master) {}

        /**
         * 独自リソース（ガス、マナなど）の現在使用量を報告します。
         */
        default void updateResourceUsages(Map<String, Long> usages) {}
    }
}
