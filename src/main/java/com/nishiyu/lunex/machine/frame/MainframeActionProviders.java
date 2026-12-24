package com.nishiyu.lunex.machine.frame;

import com.nishiyu.lunex.common.block.DatabaseBlockEntity;
import com.nishiyu.lunex.common.block.MainframeAdapterBlockEntity;
import com.nishiyu.lunex.common.block.ScreenBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.util.LoadedChunks;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * メインフレーム部品ごとの UI アクション処理（{@link com.nishiyu.lunex.machine.frame.MainframeActionProviders.IMainframeActionProvider} の実装）。
 */
public final class MainframeActionProviders {

    private MainframeActionProviders() {
    }

    public static class MachineActionProvider implements IMainframeActionProvider<SimpleMachineBlockEntity> {
        @Override
        public Set<String> actions() {
            return Set.of("start_vm", "stop_vm");
        }

        @Override
        public boolean handleAction(String action, String payload, SimpleMachineBlockEntity be, Level level, ServerPlayer player) {
            if (be.getCore() == null) return false;

            if ("start_vm".equals(action)) {
                be.getCore().setRunning(true);
                return true;
            } else if ("stop_vm".equals(action)) {
                be.getCore().setRunning(false);
                return true;
            }

            return false;
        }
    }

    public static class SimpleMachineActionProvider implements IMainframeActionProvider<SimpleMachineBlockEntity> {
        @Override
        public Set<String> actions() {
            return Set.of("storage_click", "storage_insert", "set_mainframe_tag");
        }

        @Override
        public boolean handleAction(String action, String payload, SimpleMachineBlockEntity machine, Level level, ServerPlayer player) {

            // 既存アイテムへのクリック操作（出庫・追加）
            if ("storage_click".equals(action)) {
                String[] parts = payload.split(":");
                if (parts.length == 2) {
                    try {
                        int index = Integer.parseInt(parts[0]);
                        int button = Integer.parseInt(parts[1]);
                        ItemStack carried = player.containerMenu.getCarried();
                        MainframeItemHandler handler = machine.mainframeStorage;

                        if (index >= 0 && index < handler.getStacks().size()) {
                            ItemStack target = handler.getStacks().get(index);
                            if (carried.isEmpty()) {
                                int extractAmount = (button == 0) ? target.getMaxStackSize() : (target.getCount() + 1) / 2;
                                ItemStack extracted = handler.extractItem(index, extractAmount, false);
                                player.containerMenu.setCarried(extracted);
                            } else {
                                if (ItemStack.isSameItemSameComponents(carried, target)) {
                                    int insertAmount = (button == 0) ? carried.getCount() : 1;
                                    ItemStack toInsert = carried.copyWithCount(insertAmount);
                                    ItemStack remainder = handler.insertItem(0, toInsert, false);
                                    carried.shrink(insertAmount - remainder.getCount());
                                    player.containerMenu.setCarried(carried.isEmpty() ? ItemStack.EMPTY : carried);
                                }
                            }
                        }
                        player.containerMenu.broadcastChanges();
                        machine.setChanged();
                    } catch (Exception ignored) {}
                }
                return true;
            }

            // 空き領域へのクリック操作（新規入庫）
            if ("storage_insert".equals(action)) {
                try {
                    int button = Integer.parseInt(payload);
                    ItemStack carried = player.containerMenu.getCarried();
                    MainframeItemHandler handler = machine.mainframeStorage;

                    if (!carried.isEmpty()) {
                        int insertAmount = (button == 0) ? carried.getCount() : 1;
                        ItemStack toInsert = carried.copyWithCount(insertAmount);
                        ItemStack remainder = handler.insertItem(0, toInsert, false);
                        carried.shrink(insertAmount - remainder.getCount());
                        player.containerMenu.setCarried(carried.isEmpty() ? ItemStack.EMPTY : carried);
                        player.containerMenu.broadcastChanges();
                        machine.setChanged();
                    }
                } catch (Exception ignored) {}
                return true;
            }

            // タグ名の変更
            if ("set_mainframe_tag".equals(action)) {
                // ★修正: getCore() 経由に変更
                machine.getCore().persistentData.putString("MainframeNetworkTag", payload);
                machine.setChanged();
                level.sendBlockUpdated(machine.getBlockPos(), machine.getBlockState(), machine.getBlockState(), 3);
                com.nishiyu.lunex.network.mcnet.MCNetUtil.triggerNetworkUpdate(level, machine.getBlockPos());
                return true;
            }

            return false;
        }
    }

    public static class DatabaseActionProvider implements IMainframeActionProvider<DatabaseBlockEntity> {
        @Override
        public Set<String> actions() {
            return Set.of("set_priority");
        }

        @Override
        public boolean handleAction(String action, String payload, DatabaseBlockEntity be, Level level, ServerPlayer player) {
            if ("set_priority".equals(action)) {
                try {
                    int priority = Integer.parseInt(payload);
                    if (priority < 1 || priority > 10) priority = 1;
                    be.getPersistentData().putInt("Priority", priority);
                    be.setChanged();
                    level.sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 3);
                    return true;
                } catch (NumberFormatException ignored) {}
            }
            return false;
        }
    }

    public static class ScreenActionProvider implements IMainframeActionProvider<ScreenBlockEntity> {
        @Override
        public Set<String> actions() {
            return Set.of("set_screen_mode", "set_screen_filter");
        }

        @Override
        public boolean handleAction(String action, String payload, ScreenBlockEntity be, Level level, ServerPlayer player) {
            if ("set_screen_mode".equals(action)) {
                be.getPersistentData().putString("DisplayMode", payload);
                be.setChanged();
                level.sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 3);
                return true;
            } else if ("set_screen_filter".equals(action)) {
                be.getPersistentData().putString("ScreenFilter", payload);
                be.setChanged();
                level.sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 3);
                return true;
            }
            return false;
        }
    }

    public static class ProbeActionProvider implements IMainframeActionProvider<BlockEntity> {
        @Override
        public Set<String> actions() {
            return Set.of("toggle_active", "toggle_mode", "toggle_target", "set_nbt_filter");
        }

        @Override
        public boolean handleAction(String action, String payload, BlockEntity be, Level level, ServerPlayer player) {
            switch (action) {
                case "toggle_active":
                    if (be instanceof com.nishiyu.lunex.common.block.ProbeBlockEntity probe) {
                        probe.isDetected = !probe.isDetected;
                        probe.getPersistentData().putBoolean("IsDetected", probe.isDetected);

                        BlockState state = probe.getBlockState();
                        if (state.hasProperty(com.nishiyu.lunex.common.block.ProbeBlock.ACTIVE)) {
                            state = state.setValue(com.nishiyu.lunex.common.block.ProbeBlock.ACTIVE, probe.isDetected);
                            level.setBlock(probe.getBlockPos(), state, 3);
                        }
                    } else {
                        boolean isActive = be.getPersistentData().getBoolean("IsDetected");
                        be.getPersistentData().putBoolean("IsDetected", !isActive);
                    }
                    be.setChanged();
                    level.sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 3);
                    return true;

                case "toggle_mode":
                    if (payload != null && !payload.isEmpty()) {
                        be.getPersistentData().putString("IOMode", payload);
                    } else {
                        String currentMode = be.getPersistentData().getString("IOMode");
                        be.getPersistentData().putString("IOMode", "OUT".equals(currentMode) ? "IN" : "OUT");
                    }
                    be.setChanged();
                    level.sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 3);
                    return true;

                case "toggle_target":
                    be.getPersistentData().putString("TargetType", payload);
                    be.setChanged();
                    level.sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 3);
                    return true;

                case "set_nbt_filter":
                    be.getPersistentData().putString("NBTFilter", payload);
                    be.setChanged();
                    level.sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 3);
                    return true;
            }
            return false;
        }
    }

    public static class CrafterActionProvider implements IMainframeActionProvider<BlockEntity> {
        @Override
        public Set<String> actions() {
            return Set.of("toggle_autocraft", "force_craft", "set_crafter_recipe", "clear_crafter_recipe");
        }

        @Override
        public boolean handleAction(String action, String payload, BlockEntity be, Level level, ServerPlayer player) {
            switch (action) {
                case "toggle_autocraft":
                    CompoundTag recipeCheck = be.getPersistentData().getCompound("CrafterRecipe");
                    if (!recipeCheck.getString("Slot_9").isEmpty()) {
                        boolean current = be.getPersistentData().getBoolean("AutoCraftActive");
                        be.getPersistentData().putBoolean("AutoCraftActive", !current);
                        be.setChanged();
                        level.sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 3);
                        notifyMaster(be, level);
                    }
                    return true;

                case "force_craft":
                    if (be instanceof MainframeAdapterBlockEntity adapter && adapter.getMasterPos() != null) {
                        BlockEntity masterBe = LoadedChunks.blockEntity(level, adapter.getMasterPos());
                        if (masterBe instanceof com.nishiyu.lunex.common.block.SimpleMachineBlockEntity master) {
                            com.nishiyu.lunex.machine.frame.MainframeExtensions.IMainframeExtension ext = master.getExtension(ResourceLocation.parse("lunex:crafter"));
                            if (ext instanceof com.nishiyu.lunex.machine.frame.MainframeExtensions.CrafterExtension crafterExt) {
                                crafterExt.forceCraft(master, adapter, level);
                            }
                        }
                    }
                    return true;

                case "set_crafter_recipe":
                    int colonIndex = payload.indexOf(':');
                    if (colonIndex >= 0) {
                        try {
                            int slot = Integer.parseInt(payload.substring(0, colonIndex));
                            String itemId = payload.substring(colonIndex + 1);
                            if (slot < 0 || slot > 9 || ResourceLocation.tryParse(itemId) == null) return true;

                            CompoundTag recipeTag = be.getPersistentData().getCompound("CrafterRecipe");
                            if (itemId.isEmpty()) {
                                recipeTag.remove("Slot_" + slot);
                            } else {
                                recipeTag.putString("Slot_" + slot, itemId);
                            }

                            updateRecipeResult(recipeTag, level);

                            be.getPersistentData().putBoolean("AutoCraftActive", false);

                            be.getPersistentData().put("CrafterRecipe", recipeTag);
                            be.setChanged();
                            level.sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 3);
                            notifyMaster(be, level);
                        } catch (NumberFormatException ignored) {}
                    }
                    return true;

                case "clear_crafter_recipe":
                    if (be instanceof MainframeAdapterBlockEntity adapter) {
                        CompoundTag clearOrig = adapter.getOriginalNbt();
                        if (clearOrig != null) {
                            clearOrig.remove("Items");
                            adapter.setOriginalBlock(adapter.getOriginalState(), clearOrig);
                            adapter.setChanged();
                            notifyMaster(adapter, level);
                        }
                    }
                    return true;
            }
            return false;
        }

        private void updateRecipeResult(CompoundTag recipeTag, Level level) {
            List<ItemStack> inputItems = new ArrayList<>();
            boolean isEmpty = true;

            for (int i = 0; i < 9; i++) {
                String itemId = recipeTag.getString("Slot_" + i);
                if (!itemId.isEmpty()) {
                    Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(itemId));
                    if (item != Items.AIR) {
                        inputItems.add(new ItemStack(item));
                        isEmpty = false;
                        continue;
                    }
                }
                inputItems.add(ItemStack.EMPTY);
            }

            if (isEmpty) {
                recipeTag.remove("Slot_9");
                recipeTag.remove("ResultCount");
                return;
            }

            CraftingInput input = CraftingInput.of(3, 3, inputItems);
            Optional<RecipeHolder<CraftingRecipe>> recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level);

            if (recipe.isPresent()) {
                ItemStack result = recipe.get().value().assemble(input, level.registryAccess());
                if (!result.isEmpty()) {
                    String resultId = BuiltInRegistries.ITEM.getKey(result.getItem()).toString();
                    recipeTag.putString("Slot_9", resultId);
                    recipeTag.putInt("ResultCount", result.getCount());
                    return;
                }
            }
            recipeTag.remove("Slot_9");
            recipeTag.remove("ResultCount");
        }

        private void notifyMaster(BlockEntity be, Level level) {
            if (be instanceof IMainframePart part && part.getMasterPos() != null) {
                BlockEntity master = LoadedChunks.blockEntity(level, part.getMasterPos());
                if (master != null) {
                    master.setChanged();
                }
            }
        }
    }

    public static class FurnaceActionProvider implements IMainframeActionProvider<BlockEntity> {
        @Override
        public Set<String> actions() {
            return Set.of("toggle_autosmelt", "set_furnace_target");
        }

        @Override
        public boolean handleAction(String action, String payload, BlockEntity be, Level level, ServerPlayer player) {
            switch (action) {
                case "toggle_autosmelt":
                    CompoundTag dataCheck = be.getPersistentData();
                    if (!dataCheck.getString("SmeltTarget").isEmpty()) {
                        boolean current = dataCheck.getBoolean("AutoSmeltActive");
                        dataCheck.putBoolean("AutoSmeltActive", !current);
                        be.setChanged();
                        level.sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 3);
                    }
                    return true;

                case "set_furnace_target":
                    String itemId = payload;
                    if (ResourceLocation.tryParse(itemId) == null) return true;
                    CompoundTag data = be.getPersistentData();

                    data.remove("SmeltTarget");
                    data.remove("CookTimeTotal");
                    data.remove("SmeltResult");
                    data.remove("SmeltResultCount");
                    data.putInt("CookTime", 0);

                    if (!itemId.isEmpty()) {
                        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(itemId));
                        if (item != Items.AIR) {
                            SingleRecipeInput input = new SingleRecipeInput(new ItemStack(item));
                            Optional<RecipeHolder<SmeltingRecipe>> recipe = level.getRecipeManager().getRecipeFor(RecipeType.SMELTING, input, level);

                            if (recipe.isPresent()) {
                                data.putString("SmeltTarget", itemId);
                                data.putInt("CookTimeTotal", recipe.get().value().getCookingTime());
                                ItemStack resultStack = recipe.get().value().assemble(input, level.registryAccess());
                                data.putString("SmeltResult", BuiltInRegistries.ITEM.getKey(resultStack.getItem()).toString());
                                data.putInt("SmeltResultCount", resultStack.getCount());
                            }
                        }
                    }

                    data.putBoolean("AutoSmeltActive", false);
                    be.setChanged();
                    level.sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 3);
                    notifyMaster(be, level);
                    return true;
            }
            return false;
        }

        private void notifyMaster(BlockEntity be, Level level) {
            if (be instanceof IMainframePart part && part.getMasterPos() != null) {
                BlockEntity master = LoadedChunks.blockEntity(level, part.getMasterPos());
                if (master != null) {
                    master.setChanged();
                }
            }
        }
    }

    public interface IMainframeActionProvider<T extends BlockEntity> {
        /** クライアントから受ける操作の名前。ここにない名前は {@link #handleAction} に届かない（S-3）。 */
        Set<String> actions();

        /**
         * 操作を行う。呼ばれるのは、このメインフレームの画面を開いていて、使ってよい人の操作だけ。値の中身は、ここで確かめる。
         *
         * @param action {@link #actions} のどれか
         * @param payload ペイロードデータ
         * @param be 対象のBlockEntity
         * @param level ワールド
         * @param player 操作したプレイヤー (追加)
         * @return 処理が完了し、以後の汎用処理をスキップする場合は true
         */
        boolean handleAction(String action, String payload, T be, Level level, ServerPlayer player);
    }
}
