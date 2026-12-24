package com.nishiyu.lunex.machine.frame;

import com.nishiyu.lunex.common.block.MainframeAdapterBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.items.ItemHandlerHelper;

import java.util.HashMap;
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

        private void tryAutoCraft(SimpleMachineBlockEntity master, MainframeAdapterBlockEntity crafterAdapter, Level level) {
            CompoundTag recipeTag = crafterAdapter.getPersistentData().getCompound("CrafterRecipe");

            String outputId = recipeTag.getString("Slot_9");
            if (outputId.isEmpty()) return;

            Item outputItem = BuiltInRegistries.ITEM.get(ResourceLocation.parse(outputId));
            if (outputItem == Items.AIR) return;

            int count = recipeTag.contains("ResultCount") ? recipeTag.getInt("ResultCount") : 1;
            ItemStack recipeOutput = new ItemStack(outputItem, count);

            Map<Item, Integer> consolidatedReqs = new HashMap<>();

            for (int i = 0; i < 9; i++) {
                String ingredientId = recipeTag.getString("Slot_" + i);
                if (!ingredientId.isEmpty()) {
                    Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(ingredientId));
                    if (item != Items.AIR) {
                        consolidatedReqs.put(item, consolidatedReqs.getOrDefault(item, 0) + 1);
                    }
                }
            }

            if (consolidatedReqs.isEmpty()) return;

            if (consumeIngredients(master, consolidatedReqs, true)) {
                consumeIngredients(master, consolidatedReqs, false);

                ItemStack remain = ItemHandlerHelper.insertItemStacked(master.mainframeStorage, recipeOutput, false);

                if (!remain.isEmpty()) {
                    Block.popResource(level, master.getBlockPos().above(), remain);
                }

                master.updateResourceUsages();
                master.setChanged();
            }
        }

        private boolean consumeIngredients(SimpleMachineBlockEntity master, Map<Item, Integer> requirements, boolean simulate) {
            Map<Integer, Integer> extractionPlan = new HashMap<>();

            for (Map.Entry<Item, Integer> entry : requirements.entrySet()) {
                Item reqItem = entry.getKey();
                int needed = entry.getValue();

                for (int i = 0; i < master.mainframeStorage.getSlots() && needed > 0; i++) {
                    ItemStack inSlot = master.mainframeStorage.getStackInSlot(i);
                    int alreadyPlanned = extractionPlan.getOrDefault(i, 0);
                    int available = inSlot.getCount() - alreadyPlanned;

                    if (available > 0 && inSlot.is(reqItem)) {
                        int extract = Math.min(needed, available);
                        extractionPlan.put(i, alreadyPlanned + extract);
                        needed -= extract;
                    }
                }

                if (needed > 0) return false;
            }

            if (!simulate) {
                for (Map.Entry<Integer, Integer> entry : extractionPlan.entrySet()) {
                    master.mainframeStorage.extractItem(entry.getKey(), entry.getValue(), false);
                }
            }
            return true;
        }
    }

    public static class FurnaceExtension implements IMainframeExtension {

        // 1秒(20tick)ごとにまとめてエネルギーを消費する (10/tick * 20 = 200)
        private static final int ENERGY_PER_SECOND = 200;
        private int tickCounter = 0;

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

            for (BlockPos pos : furnaces) {
                if (level.getBlockEntity(pos) instanceof MainframeAdapterBlockEntity adapter) {
                    CompoundTag data = adapter.getPersistentData();

                    // ターゲットアイテムが設定されていない間は処理を完全にスキップ
                    if (data.getString("SmeltTarget").isEmpty()) continue;

                    if (data.getBoolean("AutoSmeltActive")) {
                        processSmelting(master, adapter, level);
                    }
                }
            }
        }

        private void processSmelting(SimpleMachineBlockEntity master, MainframeAdapterBlockEntity adapter, Level level) {
            CompoundTag data = adapter.getPersistentData();
            String targetId = data.getString("SmeltTarget");
            String resultId = data.getString("SmeltResult");

            if (targetId.isEmpty()) {
                resetProgress(adapter, level);
                return;
            }

            int cookTime = data.getInt("CookTime");
            int cookTimeTotal = data.getInt("CookTimeTotal");
            if (cookTimeTotal <= 0) cookTimeTotal = 200;

            if (cookTime == 0) {
                Item targetItem = BuiltInRegistries.ITEM.get(ResourceLocation.parse(targetId));
                if (targetItem == Items.AIR) return;

                boolean extracted = false;
                for (int i = 0; i < master.mainframeStorage.getSlots(); i++) {
                    ItemStack stackInSlot = master.mainframeStorage.getStackInSlot(i);
                    if (!stackInSlot.isEmpty() && stackInSlot.is(targetItem)) {
                        ItemStack extractedStack = master.mainframeStorage.extractItem(i, 1, false);
                        if (!extractedStack.isEmpty()) {
                            extracted = true;
                            break;
                        }
                    }
                }

                if (!extracted) return; // 素材がない時は静かに待機する

                cookTime = 1; // タイマースタート
                data.putInt("CookTime", cookTime);
            }

            // ★エネルギーを1秒分まとめて消費する
            // 毎tick消費すると SimpleMachineBlockEntity 内で毎tick sync() が呼ばれ、UIが猛烈にチカチカするため。
            boolean hasEnergy = master.consumeActionEnergy(ENERGY_PER_SECOND);
            if (!hasEnergy) return;

            // 1秒分(20tick)進める
            cookTime += 20;

            if (cookTime >= cookTimeTotal) {
                Item resultItem = BuiltInRegistries.ITEM.get(ResourceLocation.parse(resultId));
                int resultCount = data.contains("SmeltResultCount") ? data.getInt("SmeltResultCount") : 1;

                if (resultItem != Items.AIR) {
                    ItemStack resultStack = new ItemStack(resultItem, resultCount);
                    ItemStack remain = ItemHandlerHelper.insertItemStacked(master.mainframeStorage, resultStack, false);
                    if (!remain.isEmpty()) {
                        Block.popResource(level, master.getBlockPos().above(), remain);
                    }
                }

                data.putInt("CookTime", 0);
                master.updateResourceUsages();
                master.setChanged();

                adapter.setChanged();
                level.sendBlockUpdated(adapter.getBlockPos(), adapter.getBlockState(), adapter.getBlockState(), 3);
            } else {
                data.putInt("CookTime", cookTime);

                // プログレスバー更新 (1秒に1回のみフラグ2で安全に部分更新する)
                adapter.setChanged();
                level.sendBlockUpdated(adapter.getBlockPos(), adapter.getBlockState(), adapter.getBlockState(), 2);
            }
        }

        private void resetProgress(MainframeAdapterBlockEntity adapter, Level level) {
            if (adapter.getPersistentData().getInt("CookTime") != 0) {
                adapter.getPersistentData().putInt("CookTime", 0);
                adapter.setChanged();
                level.sendBlockUpdated(adapter.getBlockPos(), adapter.getBlockState(), adapter.getBlockState(), 3);
            }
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
