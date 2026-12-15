package com.nishiyu.lunex.machine.menu;

import com.nishiyu.lunex.common.block.DatabaseBlockEntity;
import com.nishiyu.lunex.common.block.ScreenBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.MainframeOverviewActionC2SPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * メインフレーム画面の右パネル（{@link AbstractRightPanel} の実装）。
 */
public final class MainframePanels {

    private MainframePanels() {
    }

    public static class MachineUIExtension extends AbstractRightPanel {

        private final SimpleMachineBlockEntity machineEntity;
        private Button toggleButton;

        public MachineUIExtension(BlockPos pos, BlockEntity be) {
            super(pos, be);
            this.machineEntity = (SimpleMachineBlockEntity) be;
            this.maxScroll = 120; // 描画コンテンツに合わせたスクロール幅

            this.initWidgets();
        }

        @Override
        protected String getTitle() {
            return "Machine Overview";
        }

        private void initWidgets() {
            this.toggleButton = Button.builder(Component.literal("Loading..."), btn -> {
                        boolean currentlyRunning = machineEntity.getCore() != null &&
                                machineEntity.getCore().vm != null &&
                                machineEntity.getCore().vm.isRunning;

                        String action = currentlyRunning ? "stop_vm" : "start_vm";

                        // DatabaseUIExtensionに倣い、汎用Actionパケットを送信
                        PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, action, ""));

                        // クライアント側での即時反映
                        if (machineEntity.getCore() != null && machineEntity.getCore().vm != null) {
                            machineEntity.getCore().vm.isRunning = !currentlyRunning;
                            updateButtonState();
                        }
                    })
                    .bounds(0, 0, 130, 20)
                    .build();

            // 描画位置を DatabaseUIExtension に合わせて調整 (startX/startY を加味して render される)
            this.addWidget(this.toggleButton, 10, 80);
            this.updateButtonState();
        }

        private void updateButtonState() {
            if (machineEntity.getCore() == null || machineEntity.getCore().vm == null) {
                this.toggleButton.active = false;
                this.toggleButton.setMessage(Component.literal("VM Unavailable"));
                return;
            }

            this.toggleButton.active = true;
            if (machineEntity.getCore().vm.isRunning) {
                this.toggleButton.setMessage(Component.literal("Stop VM"));
            } else {
                this.toggleButton.setMessage(Component.literal("Start VM"));
            }
        }

        @Override
        protected void renderContent(GuiGraphics graphics, int startX, int startY, int width, int height, int mouseX, int mouseY, float partialTick) {
            // ボタン状態の更新を毎フレーム行う
            this.updateButtonState();

            var font = Minecraft.getInstance().font;

            graphics.drawString(font, "Target: Mainframe Core", startX + 10, startY + 10, 0xFFD4D4D4);
            graphics.drawString(font, "Pos: " + pos.toShortString(), startX + 10, startY + 22, 0xFF4EC9B0);

            String label = machineEntity.getMachineLabel();
            if (label == null || label.isEmpty()) label = "Unnamed Machine";
            graphics.drawString(font, "Label: " + label, startX + 10, startY + 40, 0xFFFFFFFF);

            String programName = machineEntity.getProgramName();
            if (programName == null || programName.isEmpty()) programName = "None";
            graphics.drawString(font, "Program: " + programName, startX + 10, startY + 55, 0xFFFFFFFF);

            boolean isRunning = machineEntity.getCore() != null &&
                    machineEntity.getCore().vm != null &&
                    machineEntity.getCore().vm.isRunning;
            graphics.drawString(font, "Status: " + (isRunning ? "§aRUNNING" : "§cSTOPPED"), startX + 10, startY + 70, 0xFFFFFF);
        }
    }

    public static class MachineOverviewUIExtension extends AbstractRightPanel {

        public MachineOverviewUIExtension(BlockPos pos, BlockEntity be) {
            super(pos, be);
            this.maxScroll = 120;
        }

        @Override
        protected String getTitle() {
            return "System Overview";
        }

        @Override
        protected void renderContent(GuiGraphics graphics, int startX, int startY, int width, int height, int mouseX, int mouseY, float partialTick) {
            var font = Minecraft.getInstance().font;

            if (!(be instanceof SimpleMachineBlockEntity master)) return;

            // ★修正: getCore() 経由で NBT データを取得
            String tag = master.getCore().persistentData.getString("MainframeNetworkTag");
            String networkName = tag.isEmpty() ? "Unnamed Network" : tag;

            graphics.drawString(font, "Network: " + networkName, startX + 10, startY + 10, 0xFFD4D4D4);
            graphics.drawString(font, "Core Pos: " + pos.toShortString(), startX + 10, startY + 22, 0xFF4EC9B0);

            int currentY = startY + 50;
            graphics.drawString(font, "System Status:", startX + 5, currentY, 0x00E5FF);

            currentY += 23;
            graphics.drawString(font, "Structure", startX + 5, currentY, 0xFFAAAAAA);
            // パーツ構成データはそのまま
            graphics.drawString(font, "Nodes: " + master.mainframeParts.size(), startX + 5, currentY + 12, 0xFFD4D4D4);
            graphics.drawString(font, "CPUs:  " + master.mainframeMachines, startX + 5, currentY + 24, 0xFFD4D4D4);

            currentY += 35;
            // ★修正: getCore() 経由でリソース情報を取得
            long maxItem = master.getCore().resourceCapacities.getOrDefault("item", 0L);
            long usedItem = master.getCore().resourceUsages.getOrDefault("item", 0L);
            graphics.drawString(font, "Storage", startX + 5, currentY, 0xFFAAAAAA);
            graphics.drawString(font, usedItem + " / " + maxItem, startX + 5, currentY + 12, 0xFFD4D4D4);

            currentY += 23;
            // ★修正: getCore() 経由でエネルギー情報を取得
            long maxEnergy = master.getCore().resourceCapacities.getOrDefault("energy", 0L);
            long usedEnergy = master.getCore().resourceUsages.getOrDefault("energy", 0L);
            graphics.drawString(font, "Energy", startX + 5, currentY, 0xFFAAAAAA);
            graphics.drawString(font, usedEnergy + " / " + maxEnergy, startX + 5, currentY + 12, 0xFF4EC9B0);
        }
    }

    public static class DatabaseUIExtension extends AbstractRightPanel {

        public DatabaseUIExtension(BlockPos pos, BlockEntity be) {
            super(pos, be);
            this.maxScroll = 80;

            int currentPriority = be.getPersistentData().getInt("Priority");
            if (currentPriority < 1 || currentPriority > 10) currentPriority = 1;

            Button priorityBtn = Button.builder(Component.literal("Priority: " + currentPriority), btn -> {
                int current = be.getPersistentData().getInt("Priority");
                int next = (current < 1 || current >= 10) ? 1 : current + 1;
                be.getPersistentData().putInt("Priority", next);
                btn.setMessage(Component.literal("Priority: " + next));
                PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "set_priority", String.valueOf(next)));
            }).bounds(0, 0, 130, 20).build();

            addWidget(priorityBtn, 5, 120);
        }

        @Override
        protected void renderContent(GuiGraphics graphics, int startX, int startY, int width, int height, int mouseX, int mouseY, float partialTick) {
            var font = Minecraft.getInstance().font;
            Component displayName = MainframeUIRegistry.getDisplayBlockName(be);

            graphics.drawString(font, "Target: " + displayName.getString(), startX + 10, startY + 10, 0xFFD4D4D4);
            graphics.drawString(font, "Pos: " + pos.toShortString(), startX + 10, startY + 22, 0xFF4EC9B0);

            if (be instanceof DatabaseBlockEntity db && db.getLevel() != null && db.getMasterPos() != null) {
                Level level = db.getLevel();
                BlockEntity masterBe = level.getBlockEntity(db.getMasterPos());
                if (masterBe instanceof SimpleMachineBlockEntity master) {
                    // ★修正: getCore() 経由でリソース情報にアクセス
                    long maxItem = master.getCore().resourceCapacities.getOrDefault("item", 0L);
                    long usedItem = master.getCore().resourceUsages.getOrDefault("item", 0L);
                    graphics.drawString(font, "Items: " + usedItem, startX + 5, startY + 50, 0x00E5FF);
                    graphics.drawString(font, "Max:   " + maxItem, startX + 5, startY + 65, 0x00E5FF);
                }
            }
        }
    }

    public static class ScreenUIExtension extends AbstractRightPanel {

        private final EditBox filterBox;

        public ScreenUIExtension(BlockPos pos, BlockEntity be) {
            super(pos, be);
            this.maxScroll = 160;

            String mode = be.getPersistentData().getString("DisplayMode");
            if (mode.isEmpty()) mode = "CAPACITY";

            String filter = be.getPersistentData().getString("ScreenFilter");
            this.filterBox = new EditBox(Minecraft.getInstance().font, 0, 0, 130, 16, Component.literal("Item/NBT Filter"));
            this.filterBox.setValue(filter);
            this.filterBox.setResponder(val -> {
                PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "set_screen_filter", val));
            });
            this.filterBox.visible = "ITEM".equals(mode);
            this.filterBox.active = "ITEM".equals(mode);
            addWidget(this.filterBox, 5, 105);

            Button modeBtn = Button.builder(Component.literal("Mode: " + mode), btn -> {
                String current = be.getPersistentData().getString("DisplayMode");
                if (current.isEmpty()) current = "CAPACITY";
                String next = "CAPACITY".equals(current) ? "ITEM" : "CAPACITY";
                be.getPersistentData().putString("DisplayMode", next);
                btn.setMessage(Component.literal("Mode: " + next));
                PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "set_screen_mode", next));

                this.filterBox.visible = "ITEM".equals(next);
                this.filterBox.active = "ITEM".equals(next);
            }).bounds(0, 0, 130, 20).build();
            addWidget(modeBtn, 5, 65);
        }

        @Override
        protected void renderContent(GuiGraphics graphics, int startX, int startY, int width, int height, int mouseX, int mouseY, float partialTick) {
            if (!(be instanceof ScreenBlockEntity screen)) return;
            Level level = screen.getLevel();
            if (level == null) return;

            var font = Minecraft.getInstance().font;
            Component displayName = MainframeUIRegistry.getDisplayBlockName(be);

            graphics.drawString(font, "Target: " + displayName.getString(), startX + 10, startY + 10, 0xFFD4D4D4);
            graphics.drawString(font, "Pos: " + pos.toShortString(), startX + 10, startY + 22, 0xFF4EC9B0);

            graphics.drawString(font, "Display Settings:", startX + 5, startY + 50, 0x00E5FF);

            String mode = screen.getPersistentData().getString("DisplayMode");
            if (mode.isEmpty()) mode = "CAPACITY";

            if ("ITEM".equals(mode)) {
                graphics.drawString(font, "Filter:", startX + 5, startY + 92, 0xFFFFFF);
                String filter = screen.getPersistentData().getString("ScreenFilter");
                int count = 0;

                if (screen.mainframeMasterPos != null && level.getBlockEntity(screen.mainframeMasterPos) instanceof SimpleMachineBlockEntity master) {
                    boolean isNbtFilter = filter.startsWith("{") && filter.endsWith("}");
                    String searchStr = isNbtFilter ? filter.substring(1, filter.length() - 1) : filter;
                    IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK, master.getBlockPos(), null);

                    if (handler != null) {
                        for (int i = 0; i < handler.getSlots(); i++) {
                            ItemStack stack = handler.getStackInSlot(i);
                            if (!stack.isEmpty()) {
                                if (filter.isEmpty()) count += stack.getCount();
                                else if (isNbtFilter) {
                                    net.minecraft.world.item.component.CustomData customData = stack.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY);
                                    if (customData.copyTag().toString().contains(searchStr)) count += stack.getCount();
                                } else {
                                    String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                                    if (id.contains(searchStr) || stack.getHoverName().getString().contains(searchStr)) count += stack.getCount();
                                }
                            }
                        }
                    }
                }
                graphics.drawString(font, "Found: " + count, startX + 5, startY + 125, 0x00E5FF);
            } else {
                if (screen.mainframeMasterPos != null && level.getBlockEntity(screen.mainframeMasterPos) instanceof SimpleMachineBlockEntity master) {
                    // ★修正: getCore() 経由でリソース情報を取得
                    long maxItem = master.getCore().resourceCapacities.getOrDefault("item", 0L);
                    long usedItem = master.getCore().resourceUsages.getOrDefault("item", 0L);
                    graphics.drawString(font, "Items: " + usedItem + " / " + maxItem, startX + 5, startY + 95, 0x00E5FF);
                } else {
                    graphics.drawString(font, "Items: 0 / 0", startX + 5, startY + 95, 0x00E5FF);
                }
            }
        }
    }

    public static class ProbeUIExtension extends AbstractRightPanel {

        public ProbeUIExtension(BlockPos pos, BlockEntity be) {
            super(pos, be);
            this.maxScroll = 170;

            boolean isDetected = be.getPersistentData().getBoolean("IsDetected");
            Button activeBtn = Button.builder(Component.literal("Active: " + isDetected), btn -> {
                boolean next = !be.getPersistentData().getBoolean("IsDetected");
                be.getPersistentData().putBoolean("IsDetected", next);
                btn.setMessage(Component.literal("Active: " + next));
                PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "toggle_active", ""));
            }).bounds(0, 0, 130, 20).build();
            addWidget(activeBtn, 5, 65);

            String mode = be.getPersistentData().getString("IOMode");
            if (mode.isEmpty()) mode = "IN";
            Button ioBtn = Button.builder(Component.literal("Mode: " + mode), btn -> {
                String current = be.getPersistentData().getString("IOMode");
                if (current.isEmpty()) current = "IN";
                String next = "OUT".equals(current) ? "IN" : "OUT";
                be.getPersistentData().putString("IOMode", next);
                btn.setMessage(Component.literal("Mode: " + next));
                PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "toggle_mode", next));
            }).bounds(0, 0, 130, 20).build();
            addWidget(ioBtn, 5, 90);

            String target = be.getPersistentData().getString("TargetType");
            if (target.isEmpty()) target = "ALL";
            Button targetBtn = Button.builder(Component.literal("Target: " + target), btn -> {
                String current = be.getPersistentData().getString("TargetType");
                String next = ("ALL".equals(current) || current.isEmpty()) ? "ITEM" : ("ITEM".equals(current) ? "ENERGY" : "ALL");
                be.getPersistentData().putString("TargetType", next);
                btn.setMessage(Component.literal("Target: " + next));
                PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "toggle_target", next));
            }).bounds(0, 0, 130, 20).build();
            addWidget(targetBtn, 5, 115);

            String filter = be.getPersistentData().getString("NBTFilter");
            EditBox nbtBox = new EditBox(Minecraft.getInstance().font, 0, 0, 130, 16, Component.literal("NBT Filter"));
            nbtBox.setValue(filter);
            nbtBox.setMaxLength(256);
            nbtBox.setResponder(val -> {
                if (!val.equals(be.getPersistentData().getString("NBTFilter"))) {
                    be.getPersistentData().putString("NBTFilter", val);
                    PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "set_nbt_filter", val));
                }
            });
            addWidget(nbtBox, 5, 150);
        }

        @Override
        protected void renderContent(GuiGraphics graphics, int startX, int startY, int width, int height, int mouseX, int mouseY, float partialTick) {
            var font = Minecraft.getInstance().font;
            Component displayName = MainframeUIRegistry.getDisplayBlockName(be);

            graphics.drawString(font, "Target: " + displayName.getString(), startX + 10, startY + 10, 0xFFD4D4D4);
            graphics.drawString(font, "Pos: " + pos.toShortString(), startX + 10, startY + 22, 0xFF4EC9B0);

            graphics.drawString(font, "Probe Configuration:", startX + 5, startY + 50, 0x00E5FF);
            graphics.drawString(font, "Filter (Items Only):", startX + 5, startY + 140, 0xFFFFFF);
        }
    }

    public static class CrafterUIExtension extends AbstractRightPanel {

        public CrafterUIExtension(BlockPos pos, BlockEntity be) {
            super(pos, be);
            this.maxScroll = 190;

            CompoundTag recipeTag = be.getPersistentData().getCompound("CrafterRecipe");
            boolean hasResult = !recipeTag.getString("Slot_9").isEmpty();
            boolean isActive = be.getPersistentData().getBoolean("AutoCraftActive");

            Button activeBtn = Button.builder(Component.literal("Auto: " + (isActive ? "ON" : "OFF")), btn -> {
                boolean next = !be.getPersistentData().getBoolean("AutoCraftActive");
                be.getPersistentData().putBoolean("AutoCraftActive", next);
                btn.setMessage(Component.literal("Auto: " + (next ? "ON" : "OFF")));
                PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "toggle_autocraft", ""));
            }).bounds(0, 0, 65, 20).build();
            activeBtn.active = hasResult;
            addWidget(activeBtn, 5, 65);

            Button craftBtn = Button.builder(Component.literal("Craft"), btn -> {
                PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "force_craft", ""));
            }).bounds(0, 0, 60, 20).build();
            craftBtn.active = hasResult;
            addWidget(craftBtn, 75, 65);

            int gridX = 15;
            int gridY = 115;
            for (int row = 0; row < 3; row++) {
                for (int col = 0; col < 3; col++) {
                    int index = row * 3 + col;
                    addWidget(new GhostSlotWidget(0, 0, index, pos, be, true, activeBtn, craftBtn), gridX + col * 18, gridY + row * 18);
                }
            }
            addWidget(new GhostSlotWidget(0, 0, 9, pos, be, false, activeBtn, craftBtn), gridX + 80, gridY + 18);
        }

        @Override
        protected void renderContent(GuiGraphics graphics, int startX, int startY, int width, int height, int mouseX, int mouseY, float partialTick) {
            var font = Minecraft.getInstance().font;
            Component displayName = MainframeUIRegistry.getDisplayBlockName(be);

            graphics.drawString(font, "Target: " + displayName.getString(), startX + 10, startY + 10, 0xFFD4D4D4);
            graphics.drawString(font, "Pos: " + pos.toShortString(), startX + 10, startY + 22, 0xFF4EC9B0);

            graphics.drawString(font, "Crafter Settings:", startX + 5, startY + 50, 0x00E5FF);
            graphics.drawString(font, "Recipe (Ghost):", startX + 5, startY + 103, 0xFFFFFF);
            graphics.drawString(font, "->", startX + 70, startY + 135, 0xAAAAAA);
        }

        public static class GhostSlotWidget extends AbstractWidget {
            private final int slotIndex;
            private final BlockPos blockPos;
            private final BlockEntity be;
            private final boolean isEditable;
            private final Button activeBtn;
            private final Button craftBtn;

            private ItemStack displayStack = ItemStack.EMPTY;
            private String lastItemId = "";
            private boolean lastActiveState;
            private boolean lastHasResult;

            public GhostSlotWidget(int x, int y, int slotIndex, BlockPos pos, BlockEntity be, boolean isEditable, Button activeBtn, Button craftBtn) {
                super(x, y, 16, 16, Component.empty());
                this.slotIndex = slotIndex;
                this.blockPos = pos;
                this.be = be;
                this.isEditable = isEditable;
                this.activeBtn = activeBtn;
                this.craftBtn = craftBtn;
                this.lastActiveState = be.getPersistentData().getBoolean("AutoCraftActive");
                this.lastHasResult = !be.getPersistentData().getCompound("CrafterRecipe").getString("Slot_9").isEmpty();
                updateDisplayStack();
            }

            private void updateDisplayStack() {
                CompoundTag recipeTag = be.getPersistentData().getCompound("CrafterRecipe");
                String itemId = recipeTag.getString("Slot_" + slotIndex);
                int count = (this.slotIndex == 9 && recipeTag.contains("ResultCount")) ? recipeTag.getInt("ResultCount") : 1;
                this.lastItemId = itemId;
                if (!itemId.isEmpty()) {
                    Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(itemId));
                    if (item != Items.AIR) {
                        this.displayStack = new ItemStack(item, count);
                    }
                } else {
                    this.displayStack = ItemStack.EMPTY;
                }
            }

            @Override
            public void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
                CompoundTag recipeTag = be.getPersistentData().getCompound("CrafterRecipe");
                if (!recipeTag.getString("Slot_" + slotIndex).equals(this.lastItemId)) {
                    updateDisplayStack();
                }

                boolean currentActive = be.getPersistentData().getBoolean("AutoCraftActive");
                boolean hasResult = !recipeTag.getString("Slot_9").isEmpty();

                if (this.activeBtn != null && this.slotIndex == 9) {
                    if (currentActive != this.lastActiveState) {
                        this.activeBtn.setMessage(Component.literal("Auto: " + (currentActive ? "ON" : "OFF")));
                        this.lastActiveState = currentActive;
                    }
                    if (hasResult != this.lastHasResult) {
                        this.activeBtn.active = hasResult;
                        if (this.craftBtn != null) this.craftBtn.active = hasResult;
                        this.lastHasResult = hasResult;
                    }
                }

                boolean canEdit = isEditable && !currentActive;

                guiGraphics.fill(getX(), getY(), getX() + width, getY() + height, 0x88333333);
                guiGraphics.renderOutline(getX() - 1, getY() - 1, width + 2, height + 2, (isHovered() && canEdit) ? 0xFF00E5FF : 0xFF555555);

                if (!displayStack.isEmpty()) {
                    guiGraphics.renderItem(displayStack, getX(), getY());
                    if (displayStack.getCount() > 1) {
                        guiGraphics.renderItemDecorations(Minecraft.getInstance().font, displayStack, getX(), getY());
                    }
                    guiGraphics.fill(getX(), getY(), getX() + 16, getY() + 16, 0x40000000);
                }

                if (isHovered() && canEdit) {
                    guiGraphics.fill(getX(), getY(), getX() + 16, getY() + 16, 0x80FFFFFF);
                }
            }

            public void acceptDrop(ItemStack stack) {
                if (!isEditable || be.getPersistentData().getBoolean("AutoCraftActive")) return;
                String itemId = "";
                if (!stack.isEmpty()) {
                    ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
                    itemId = id.toString();
                }
                CompoundTag recipeTag = be.getPersistentData().getCompound("CrafterRecipe");
                if (itemId.isEmpty()) {
                    recipeTag.remove("Slot_" + slotIndex);
                } else {
                    recipeTag.putString("Slot_" + slotIndex, itemId);
                }
                be.getPersistentData().put("CrafterRecipe", recipeTag);

                String payload = slotIndex + ":" + itemId;
                PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(blockPos, "set_crafter_recipe", payload));
                Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
            }

            @Override
            public boolean mouseClicked(double mouseX, double mouseY, int button) {
                if (!isEditable || !isHovered() || be.getPersistentData().getBoolean("AutoCraftActive")) return false;
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) {
                    ItemStack carried = mc.player.containerMenu.getCarried();
                    if (button == 1) {
                        acceptDrop(ItemStack.EMPTY);
                    } else if (!carried.isEmpty()) {
                        acceptDrop(carried);
                    } else {
                        return true;
                    }
                }
                return true;
            }

            @Override
            protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {}
        }
    }

    public static class FurnaceUIExtension extends AbstractRightPanel {

        public FurnaceUIExtension(BlockPos pos, BlockEntity be) {
            super(pos, be);
            this.maxScroll = 130;

            CompoundTag data = be.getPersistentData();
            boolean isActive = data.getBoolean("AutoSmeltActive");

            addWidget(new AutoToggleButton(0, 0, 65, 20, isActive, be, pos), 5, 65);

            int gridX = 15;
            int gridY = 118;
            addWidget(new TargetSlotWidget(0, 0, pos, be, true, "SmeltTarget"), gridX, gridY);
            addWidget(new TargetSlotWidget(0, 0, pos, be, false, "SmeltResult"), gridX + 50, gridY);
        }

        @Override
        protected void renderContent(GuiGraphics graphics, int startX, int startY, int width, int height, int mouseX, int mouseY, float partialTick) {
            var font = Minecraft.getInstance().font;
            Component displayName = MainframeUIRegistry.getDisplayBlockName(be);

            graphics.drawString(font, "Target: " + displayName.getString(), startX + 10, startY + 10, 0xFFD4D4D4);
            graphics.drawString(font, "Pos: " + pos.toShortString(), startX + 10, startY + 22, 0xFF4EC9B0);

            graphics.drawString(font, "Furnace Settings:", startX + 5, startY + 50, 0x00E5FF);
            graphics.drawString(font, "Target Item:", startX + 5, startY + 103, 0xFFFFFF);

            CompoundTag data = be.getPersistentData();
            int progress = data.getInt("CookTime");
            int total = data.getInt("CookTimeTotal");
            if (total <= 0) total = 200;

            int barX = startX + 15 + 22;
            int barY = startY + 118 + 3;
            int maxWidth = 22;
            int currentWidth = progress > 0 ? (progress * maxWidth / total) : 0;

            graphics.fill(barX, barY, barX + maxWidth, barY + 10, 0xFF555555);
            graphics.fill(barX, barY, barX + currentWidth, barY + 10, 0xFF00FF00);
        }

        private static class AutoToggleButton extends Button {
            private final BlockEntity be;
            private final BlockPos pos;
            private long lastClickedTime = 0;
            private boolean localState;

            public AutoToggleButton(int x, int y, int width, int height, boolean initialState, BlockEntity be, BlockPos pos) {
                super(x, y, width, height, Component.literal("Auto: " + (initialState ? "ON" : "OFF")), btn -> {}, DEFAULT_NARRATION);
                this.be = be;
                this.pos = pos;
                this.localState = initialState;
            }

            @Override
            public void onPress() {
                if (be.getPersistentData().getString("SmeltTarget").isEmpty()) return;
                this.localState = !this.localState;
                this.lastClickedTime = System.currentTimeMillis();
                this.setMessage(Component.literal("Auto: " + (this.localState ? "ON" : "OFF")));
                be.getPersistentData().putBoolean("AutoSmeltActive", this.localState);
                PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(pos, "toggle_autosmelt", ""));
            }

            @Override
            public void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
                String currentTargetId = be.getPersistentData().getString("SmeltTarget");
                boolean hasTarget = !currentTargetId.isEmpty();

                if (!hasTarget) {
                    this.active = false;
                    this.localState = false;
                    this.setMessage(Component.literal("Auto: OFF"));
                } else {
                    this.active = true;
                    boolean serverState = be.getPersistentData().getBoolean("AutoSmeltActive");
                    if (System.currentTimeMillis() - lastClickedTime > 2000) {
                        if (this.localState != serverState) {
                            this.localState = serverState;
                            this.setMessage(Component.literal("Auto: " + (this.localState ? "ON" : "OFF")));
                        }
                    } else {
                        be.getPersistentData().putBoolean("AutoSmeltActive", this.localState);
                    }
                }
                super.renderWidget(guiGraphics, mouseX, mouseY, partialTick);
            }
        }

        public static class TargetSlotWidget extends AbstractWidget {
            private final BlockPos blockPos;
            private final BlockEntity be;
            private final boolean isEditable;
            private final String tagKey;
            private ItemStack displayStack = ItemStack.EMPTY;
            private String lastTargetId = "";

            public TargetSlotWidget(int x, int y, BlockPos pos, BlockEntity be, boolean isEditable, String tagKey) {
                super(x, y, 16, 16, Component.empty());
                this.blockPos = pos;
                this.be = be;
                this.isEditable = isEditable;
                this.tagKey = tagKey;
                updateDisplayStack();
            }

            private void updateDisplayStack() {
                String targetId = be.getPersistentData().getString("SmeltTarget");
                this.lastTargetId = targetId;

                if (tagKey.equals("SmeltTarget")) {
                    if (!targetId.isEmpty()) {
                        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(targetId));
                        this.displayStack = (item != Items.AIR) ? new ItemStack(item) : ItemStack.EMPTY;
                    } else {
                        this.displayStack = ItemStack.EMPTY;
                    }
                } else if (tagKey.equals("SmeltResult")) {
                    String resultId = be.getPersistentData().getString("SmeltResult");
                    if (!resultId.isEmpty()) {
                        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(resultId));
                        int count = be.getPersistentData().contains("SmeltResultCount") ? be.getPersistentData().getInt("SmeltResultCount") : 1;
                        this.displayStack = (item != Items.AIR) ? new ItemStack(item, count) : ItemStack.EMPTY;
                    } else if (!targetId.isEmpty()) {
                        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(targetId));
                        if (item != Items.AIR && Minecraft.getInstance().level != null) {
                            SingleRecipeInput input = new SingleRecipeInput(new ItemStack(item));
                            Optional<RecipeHolder<SmeltingRecipe>> recipe = Minecraft.getInstance().level.getRecipeManager().getRecipeFor(RecipeType.SMELTING, input, Minecraft.getInstance().level);
                            if (recipe.isPresent()) {
                                this.displayStack = recipe.get().value().assemble(input, Minecraft.getInstance().level.registryAccess());
                                return;
                            }
                        }
                        this.displayStack = ItemStack.EMPTY;
                    } else {
                        this.displayStack = ItemStack.EMPTY;
                    }
                }
            }

            @Override
            public void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
                CompoundTag data = be.getPersistentData();
                String currentTargetId = data.getString("SmeltTarget");
                if (!currentTargetId.equals(this.lastTargetId)) {
                    updateDisplayStack();
                }

                boolean currentActive = data.getBoolean("AutoSmeltActive");
                boolean canEdit = isEditable && !currentActive;

                guiGraphics.fill(getX(), getY(), getX() + width, getY() + height, 0x88333333);
                guiGraphics.renderOutline(getX() - 1, getY() - 1, width + 2, height + 2, (isHovered() && canEdit) ? 0xFF00E5FF : 0xFF555555);

                if (!displayStack.isEmpty()) {
                    guiGraphics.renderItem(displayStack, getX(), getY());
                    if (displayStack.getCount() > 1) {
                        guiGraphics.renderItemDecorations(Minecraft.getInstance().font, displayStack, getX(), getY());
                    }
                    guiGraphics.fill(getX(), getY(), getX() + 16, getY() + 16, 0x40000000);
                }

                if (isHovered() && canEdit) {
                    guiGraphics.fill(getX(), getY(), getX() + 16, getY() + 16, 0x80FFFFFF);
                }
            }

            public void acceptDrop(ItemStack stack) {
                if (!isEditable || be.getPersistentData().getBoolean("AutoSmeltActive")) return;
                String itemId = "";
                if (!stack.isEmpty()) {
                    ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
                    itemId = id.toString();
                }
                PacketDistributor.sendToServer(new MainframeOverviewActionC2SPacket(blockPos, "set_furnace_target", itemId));
                Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
            }

            @Override
            public boolean mouseClicked(double mouseX, double mouseY, int button) {
                if (!isEditable || !isHovered() || be.getPersistentData().getBoolean("AutoSmeltActive")) return false;
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) {
                    ItemStack carried = mc.player.containerMenu.getCarried();
                    if (button == 1) {
                        acceptDrop(ItemStack.EMPTY);
                    } else if (!carried.isEmpty()) {
                        acceptDrop(carried);
                    } else {
                        return true;
                    }
                }
                return true;
            }
            @Override
            protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {}
        }
    }

    public static abstract class AbstractRightPanel implements IdeScreenFramework.IRightPanel {
        protected final BlockPos pos;
        protected final BlockEntity be;

        protected static class WidgetEntry {
            public final AbstractWidget widget;
            public int relX, relY;
            public WidgetEntry(AbstractWidget widget, int relX, int relY) {
                this.widget = widget;
                this.relX = relX;
                this.relY = relY;
            }
        }
        protected final List<WidgetEntry> widgets = new ArrayList<>();

        protected int scrollY = 0;
        protected int maxScroll = 200;

        public AbstractRightPanel(BlockPos pos, BlockEntity be) {
            this.pos = pos;
            this.be = be;
        }

        protected void addWidget(AbstractWidget widget, int relX, int relY) {
            this.widgets.add(new WidgetEntry(widget, relX, relY));
        }

        @Override
        public int getScrollY() { return this.scrollY; }

        @Override
        public final void render(GuiGraphics graphics, int x, int y, int width, int height, int mouseX, int mouseY, float partialTick) {
            renderBackgroundAndHeader(graphics, x, y, width, height);

            int headerHeight = getHeaderHeight();
            int contentY = y + headerHeight;
            int contentHeight = height - headerHeight;
            int scrolledY = contentY - this.scrollY;

            int absX = x + IdeScreenFramework.guiOffsetX;
            int absContentY = contentY + IdeScreenFramework.guiOffsetY;
            int absBottomY = y + height + IdeScreenFramework.guiOffsetY;

            graphics.enableScissor(absX, absContentY, absX + width, absBottomY);

            renderContent(graphics, x, scrolledY, width, contentHeight, mouseX, mouseY, partialTick);

            for (WidgetEntry entry : widgets) {
                AbstractWidget w = entry.widget;
                w.setX(x + entry.relX);
                w.setY(scrolledY + entry.relY);

                boolean inBounds = (w.getY() + w.getHeight() >= contentY) && (w.getY() <= y + height);
                w.visible = inBounds;

                if (inBounds) {
                    w.render(graphics, mouseX, mouseY, partialTick);
                }
            }

            graphics.flush(); // ★追加: シザー解除前に確定させる
            graphics.disableScissor();
        }

        @Override
        public final boolean mouseClicked(int x, int y, int width, int height, double mouseX, double mouseY, int button) {
            int contentY = y + getHeaderHeight();
            if (mouseX >= x && mouseX <= x + width && mouseY >= contentY && mouseY <= y + height) {
                for (WidgetEntry entry : widgets) {
                    if (entry.widget.visible && entry.widget.mouseClicked(mouseX, mouseY, button)) return true;
                }
                int scrolledY = contentY - this.scrollY;
                return contentMouseClicked(x, scrolledY, mouseX, mouseY, button);
            }
            return false;
        }

        @Override
        public boolean mouseScrolled(int x, int y, int width, int height, double mouseX, double mouseY, double scrollX, double scrollY) {
            this.scrollY = Mth.clamp(this.scrollY - (int)(scrollY * 15), 0, this.maxScroll);
            return true;
        }

        protected void renderBackgroundAndHeader(GuiGraphics graphics, int x, int y, int width, int height) {
            IdeScreenFramework.drawEditorPanelBackground(graphics, x, y, width, height, getTitle(), false);
        }

        protected int getHeaderHeight() { return 21; }

        protected String getTitle() { return "Configurator"; }

        protected abstract void renderContent(GuiGraphics graphics, int startX, int startY, int width, int height, int mouseX, int mouseY, float partialTick);

        protected boolean contentMouseClicked(int startX, int startY, double mouseX, double mouseY, int button) { return false; }

        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            for (WidgetEntry entry : widgets) {
                if (entry.widget.visible && entry.widget.keyPressed(keyCode, scanCode, modifiers)) return true;
            }
            return false;
        }

        public boolean charTyped(char codePoint, int modifiers) {
            for (WidgetEntry entry : widgets) {
                if (entry.widget.visible && entry.widget.charTyped(codePoint, modifiers)) return true;
            }
            return false;
        }
    }
}
