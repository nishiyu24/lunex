package com.nishiyu.lunex.machine.menu;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.block.PrinterBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.SlotItemHandler;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * マシン系ブロック・アイテムの Menu（対応する Screen は同じパッケージ）。
 */
public final class MachineMenus {

    private MachineMenus() {
    }

    public static class SimpleMachineMenu extends AbstractContainerMenu {

        public final BlockPos blockPos;

        public SimpleMachineMenu(int containerId, Inventory playerInventory, BlockPos pos) {
            super(ModRegistries.SIMPLE_MACHINE_MENU.get(), containerId); // レジストリに合わせて変更してください
            this.blockPos = pos;
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) {
            return ItemStack.EMPTY; // インベントリを持たないため処理なし
        }

        @Override
        public boolean stillValid(Player player) {
            // プレイヤーがブロックから離れすぎていないかチェック
            return player.distanceToSqr(this.blockPos.getX() + 0.5, this.blockPos.getY() + 0.5, this.blockPos.getZ() + 0.5) <= 64.0;
        }
    }

    public static class MainframeOverviewMenu extends AbstractContainerMenu {

        private final BlockPos masterPos;
        private final Level level;

        public MainframeOverviewMenu(int containerId, Inventory playerInventory, BlockPos masterPos) {
            super(ModRegistries.MAINFRAME_OVERVIEW_MENU.get(), containerId);
            this.masterPos = masterPos;
            this.level = playerInventory.player.level();

            // 1. プレイヤーインベントリのみ登録 (ストレージスロットはデジタル描画するため不要)
            // ※描画枠に合わせて+1ピクセルずらし、アイテムを枠の中央に配置します
            for (int i = 0; i < 3; ++i) {
                for (int j = 0; j < 9; ++j) {
                    this.addSlot(new Slot(playerInventory, j + i * 9 + 9, j * 18 + 1, i * 18 + 1));
                }
            }
            // 2. ホットバー
            for (int k = 0; k < 9; ++k) {
                this.addSlot(new Slot(playerInventory, k, k * 18 + 1, 3 * 18 + 4 + 1));
            }
        }

        public BlockPos getMasterPos() { return masterPos; }
        public Level getLevel() { return level; }

        @Override
        public @NotNull ItemStack quickMoveStack(@NotNull Player player, int index) {
            ItemStack itemstack = ItemStack.EMPTY;
            Slot slot = this.slots.get(index);

            if (slot != null && slot.hasItem()) {
                ItemStack itemstack1 = slot.getItem();
                itemstack = itemstack1.copy();

                // ★ 修正: Shift+クリックでプレイヤーの手持ちから直接メインフレームストレージへ挿入できるようにする
                if (index < 36) {
                    if (!level.isClientSide) {
                        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(masterPos);
                        if (be instanceof com.nishiyu.lunex.common.block.SimpleMachineBlockEntity master) {
                            ItemStack remainder = net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(master.mainframeStorage, itemstack1, false);

                            if (remainder.getCount() != itemstack1.getCount()) {
                                itemstack1.setCount(remainder.getCount());
                                slot.setChanged();
                                master.setChanged();
                            }
                        }
                    }

                    // ストレージの容量がいっぱいで余った場合等は、通常のインベントリ移動へフォールバック
                    if (!itemstack1.isEmpty()) {
                        if (index < 27) {
                            if (!this.moveItemStackTo(itemstack1, 27, 36, false)) return ItemStack.EMPTY;
                        } else if (index >= 27 && index < 36) {
                            if (!this.moveItemStackTo(itemstack1, 0, 27, false)) return ItemStack.EMPTY;
                        }
                    }
                }

                if (itemstack1.isEmpty()) slot.set(ItemStack.EMPTY);
                else slot.setChanged();

                if (itemstack1.getCount() == itemstack.getCount()) return ItemStack.EMPTY;
                slot.onTake(player, itemstack1);
            }
            return itemstack;
        }

        @Override
        public boolean stillValid(@NotNull Player player) {
            return stillValid(net.minecraft.world.inventory.ContainerLevelAccess.create(level, masterPos), player, ModRegistries.SIMPLE_MACHINE.get());
        }
    }

    public static class ProbeMenu extends AbstractContainerMenu {

        private final BlockPos pos;
        private final Level level;

        public ProbeMenu(int containerId, Inventory playerInventory, BlockPos pos) {
            super(ModRegistries.PROBE_MENU.get(), containerId);
            this.pos = pos;
            this.level = playerInventory.player.level();
        }

        public BlockPos getPos() {
            return pos;
        }

        public Level getLevel() {
            return level;
        }

        @Override
        public @NotNull ItemStack quickMoveStack(@NotNull Player player, int index) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(@NotNull Player player) {
            return stillValid(net.minecraft.world.inventory.ContainerLevelAccess.create(level, pos), player, ModRegistries.PROBE_BLOCK.get());
        }
    }

    public static class PrinterMenu extends AbstractContainerMenu {
        public final PrinterBlockEntity blockEntity;
        private final ContainerData dataAccess;

        public PrinterMenu(int windowId, Inventory playerInventory, BlockPos pos) {
            super(ModRegistries.PRINTER_MENU.get(), windowId);
            BlockEntity be = playerInventory.player.level().getBlockEntity(pos);
            if (be instanceof PrinterBlockEntity printer) {
                this.blockEntity = printer;
                this.dataAccess = printer.dataAccess;
            } else {
                throw new IllegalStateException("Incorrect block entity class");
            }

            // 入力スロット群
            this.addSlot(new SlotItemHandler(blockEntity.itemHandler, 0, 35, 48));
            this.addSlot(new SlotItemHandler(blockEntity.itemHandler, 1, 53, 48));
            this.addSlot(new SlotItemHandler(blockEntity.itemHandler, 2, 71, 48));

            // 出力スロット
            this.addSlot(new SlotItemHandler(blockEntity.itemHandler, 3, 125, 48) {
                @Override
                public boolean mayPlace(@NotNull ItemStack stack) {
                    return false;
                }
            });

            // プレイヤーインベントリ
            for (int i = 0; i < 3; ++i) {
                for (int j = 0; j < 9; ++j) {
                    this.addSlot(new Slot(playerInventory, j + i * 9 + 9, 8 + j * 18, 84 + i * 18));
                }
            }
            for (int k = 0; k < 9; ++k) {
                this.addSlot(new Slot(playerInventory, k, 8 + k * 18, 142));
            }

            // データの同期を登録
            this.addDataSlots(this.dataAccess);
        }

        // --- GUI描画用にデータを取得するメソッド ---
        public int getEnergy() {
            return this.dataAccess.get(0);
        }

        public int getMaxEnergy() {
            return this.dataAccess.get(1);
        }

        public int getProgress() {
            return this.dataAccess.get(2);
        }

        public int getMaxProgress() {
            return this.dataAccess.get(3);
        }

        @Override
        public @NotNull ItemStack quickMoveStack(@NotNull Player playerIn, int index) {
            ItemStack itemstack = ItemStack.EMPTY;
            Slot slot = this.slots.get(index);
            if (slot.hasItem()) {
                ItemStack itemstack1 = slot.getItem();
                itemstack = itemstack1.copy();
                if (index < 4) {
                    if (!this.moveItemStackTo(itemstack1, 4, this.slots.size(), true)) {
                        return ItemStack.EMPTY;
                    }
                } else if (!this.moveItemStackTo(itemstack1, 0, 3, false)) {
                    return ItemStack.EMPTY;
                }
                if (itemstack1.isEmpty()) {
                    slot.set(ItemStack.EMPTY);
                } else {
                    slot.setChanged();
                }
            }
            return itemstack;
        }

        @Override
        public boolean stillValid(@NotNull Player player) {
            return stillValid(net.minecraft.world.inventory.ContainerLevelAccess.create(Objects.requireNonNull(blockEntity.getLevel()), blockEntity.getBlockPos()), player, ModRegistries.PRINTER.get());
        }
    }

    public static class PortableScreenMenu extends AbstractContainerMenu {
        private final String ip;

        public PortableScreenMenu(int containerId, Inventory playerInventory, String ip) {
            super(ModRegistries.PORTABLE_SCREEN_MENU.get(), containerId);
            this.ip = ip;
        }

        public String getIp() {
            return ip;
        }

        @Override
        public @NotNull ItemStack quickMoveStack(@NotNull Player player, int index) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(Player player) {
            // アイテムを手に持っている間だけGUIを開き続ける
            return player.getMainHandItem().getItem() == ModRegistries.PORTABLE_SCREEN.get() ||
                    player.getOffhandItem().getItem() == ModRegistries.PORTABLE_SCREEN.get();
        }
    }
}
