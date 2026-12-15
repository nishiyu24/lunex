package com.nishiyu.lunex.common.jei;

import com.nishiyu.lunex.machine.menu.MachineMenus.MainframeOverviewMenu;
import com.nishiyu.lunex.machine.menu.MainframeOverviewScreen;
import com.nishiyu.lunex.machine.menu.MainframePanels.AbstractRightPanel;
import com.nishiyu.lunex.machine.menu.MainframePanels.CrafterUIExtension;
import com.nishiyu.lunex.machine.menu.MainframePanels.FurnaceUIExtension;
import com.nishiyu.lunex.machine.menu.MainframeUIRegistry;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.MainframeOverviewActionC2SPacket;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.transfer.IRecipeTransferError;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandler;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeTransferRegistration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@JeiPlugin
public class LunexJeiPlugin implements IModPlugin {

    @Override
    public @NotNull ResourceLocation getPluginUid() {
        return ResourceLocation.parse("lunex:jei_plugin");
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        registration.addGhostIngredientHandler(MainframeOverviewScreen.class, new IGhostIngredientHandler<>() {
            @Override
            public <I> @NotNull List<Target<I>> getTargetsTyped(@NotNull MainframeOverviewScreen screen, @NotNull ITypedIngredient<I> ingredient, boolean doStart) {
                List<Target<I>> targets = new ArrayList<>();
                if (ingredient.getIngredient() instanceof ItemStack stack) {

                    // ★修正: getGuiStartX() を直接 0 に設定（全画面UIのため）
                    int offsetX = 0;
                    int offsetY = 0;

                    // (既存のターゲット処理)
                    for (GuiEventListener child : screen.children()) {
                        if (child instanceof CrafterUIExtension.GhostSlotWidget ghostWidget) {
                            targets.add(new Target<>() {
                                @Override
                                public @NotNull Rect2i getArea() { return new Rect2i(offsetX + ghostWidget.getX(), offsetY + ghostWidget.getY(), ghostWidget.getWidth(), ghostWidget.getHeight()); }
                                @Override
                                public void accept(@NotNull I ing) { ghostWidget.acceptDrop(stack); }
                            });
                        } else if (child instanceof FurnaceUIExtension.TargetSlotWidget targetWidget) {
                            targets.add(new Target<>() {
                                @Override
                                public @NotNull Rect2i getArea() { return new Rect2i(offsetX + targetWidget.getX(), offsetY + targetWidget.getY(), targetWidget.getWidth(), targetWidget.getHeight()); }
                                @Override
                                public void accept(@NotNull I ing) { targetWidget.acceptDrop(stack); }
                            });
                        }
                    }
                }
                return targets;
            }
            @Override
            public void onComplete() {}
        });
    }

    @Override
    public void registerRecipeTransferHandlers(@NotNull IRecipeTransferRegistration registration) {
        registerTransfer(registration, mezz.jei.api.constants.RecipeTypes.CRAFTING, true);
        registerTransfer(registration, mezz.jei.api.constants.RecipeTypes.SMELTING, false);
    }

    private <T> void registerTransfer(IRecipeTransferRegistration reg, mezz.jei.api.recipe.RecipeType<T> type, boolean isCrafting) {
        if (isCrafting) {
            LunexJeiTransferHelper.register(reg, type, CrafterUIExtension.class, (pos, be, recipeSlots, doTransfer, helper) -> {
                if (be.getPersistentData().getBoolean("AutoCraftActive")) return helper.createUserErrorWithTooltip(Component.literal("Disable Auto-Crafting first"));
                if (doTransfer) {
                    List<IRecipeSlotView> inputs = recipeSlots.getSlotViews(RecipeIngredientRole.INPUT);
                    for (int i = 0; i < Math.min(9, inputs.size()); i++) {
                        ItemStack stack = inputs.get(i).getDisplayedItemStack().orElse(ItemStack.EMPTY);
                        String itemId = stack.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                        PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "set_crafter_recipe", i + ":" + itemId));
                    }
                    List<IRecipeSlotView> outputs = recipeSlots.getSlotViews(RecipeIngredientRole.OUTPUT);
                    if (!outputs.isEmpty()) {
                        ItemStack stack = outputs.getFirst().getDisplayedItemStack().orElse(ItemStack.EMPTY);
                        String itemId = stack.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                        PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "set_crafter_recipe", "9:" + itemId));
                    }
                    Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                }
                return null;
            });
        } else {
            LunexJeiTransferHelper.register(reg, type, FurnaceUIExtension.class, (pos, be, recipeSlots, doTransfer, helper) -> {
                if (be.getPersistentData().getBoolean("AutoSmeltActive")) return helper.createUserErrorWithTooltip(Component.literal("Disable Auto-Smelting first"));
                if (doTransfer) {
                    List<IRecipeSlotView> inputs = recipeSlots.getSlotViews(RecipeIngredientRole.INPUT);
                    if (!inputs.isEmpty()) {
                        ItemStack stack = inputs.getFirst().getDisplayedItemStack().orElse(ItemStack.EMPTY);
                        String itemId = stack.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                        PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "set_furnace_target", itemId));
                        Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                    }
                }
                return null;
            });
        }
    }

    public static class LunexJeiTransferHelper {

        public interface TransferAction {
            @Nullable
            IRecipeTransferError transfer(BlockPos pos, BlockEntity be, IRecipeSlotsView recipeSlots, boolean doTransfer, mezz.jei.api.recipe.transfer.IRecipeTransferHandlerHelper helper);
        }

        public static <T, U extends AbstractRightPanel> void register(
                IRecipeTransferRegistration reg,
                mezz.jei.api.recipe.RecipeType<T> type,
                Class<U> targetUIClass,
                TransferAction action) {

            reg.addRecipeTransferHandler(new IRecipeTransferHandler<MainframeOverviewMenu, T>() {
                @Override
                public @NotNull Class<MainframeOverviewMenu> getContainerClass() { return MainframeOverviewMenu.class; }

                @Override
                public @NotNull Optional<net.minecraft.world.inventory.MenuType<MainframeOverviewMenu>> getMenuType() { return Optional.empty(); }

                @Override
                public mezz.jei.api.recipe.@NotNull RecipeType<T> getRecipeType() { return type; }

                @SuppressWarnings("removal")
                @Override
                public @Nullable IRecipeTransferError transferRecipe(@NotNull MainframeOverviewMenu container, @NotNull T recipe, @NotNull IRecipeSlotsView recipeSlots, @NotNull Player player, boolean maxTransfer, boolean doTransfer) {
                    // ★修正: Minecraft.getInstance().screen から現在の画面インスタンスを取得し、選択位置を判定する
                    if (Minecraft.getInstance().screen instanceof MainframeOverviewScreen screen) {
                        BlockPos pos = screen.getSelectedPos();
                        if (pos == null) return reg.getTransferHelper().createUserErrorWithTooltip(Component.literal("Select a machine first"));

                        BlockEntity be = container.getLevel().getBlockEntity(pos);
                        if (be == null) return reg.getTransferHelper().createInternalError();

                        AbstractRightPanel extension = MainframeUIRegistry.createRightPanel(pos, be);
                        if (!targetUIClass.isInstance(extension)) {
                            return reg.getTransferHelper().createUserErrorWithTooltip(Component.literal("Selected machine UI does not match the recipe."));
                        }

                        return action.transfer(pos, be, recipeSlots, doTransfer, reg.getTransferHelper());
                    }
                    return reg.getTransferHelper().createInternalError();
                }
            }, type);
        }
    }
}
