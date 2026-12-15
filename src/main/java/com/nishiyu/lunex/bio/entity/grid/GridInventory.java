package com.nishiyu.lunex.bio.entity.grid;

import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/**
 * BioMob インベントリ（{@link Container}）のスロット指定操作。
 * スロット番号はすべて 0 始まり（Lua からの 1 始まり変換は呼び出し側で行う）。
 */
public final class GridInventory {

    private GridInventory() {
    }

    /**
     * 指定スロットを優先してアイテムを格納し、入りきらない分は他スロットへ詰める。
     *
     * @return 格納できなかった残り（空なら全量格納）
     */
    public static ItemStack insert(Container container, int preferredSlot, ItemStack stack) {
        ItemStack remaining = stack.copy();
        if (remaining.isEmpty()) return ItemStack.EMPTY;

        if (preferredSlot >= 0 && preferredSlot < container.getContainerSize()) {
            remaining = mergeInto(container, preferredSlot, remaining, true);
        }
        // 既存スタックへの合流 → 空きスロットの順で詰める
        for (int i = 0; i < container.getContainerSize() && !remaining.isEmpty(); i++) {
            if (!container.getItem(i).isEmpty()) remaining = mergeInto(container, i, remaining, false);
        }
        for (int i = 0; i < container.getContainerSize() && !remaining.isEmpty(); i++) {
            if (container.getItem(i).isEmpty()) remaining = mergeInto(container, i, remaining, true);
        }
        return remaining;
    }

    /**
     * スロット間でアイテムを移動する。
     *
     * @return 実際に移動した個数
     */
    public static int transfer(Container container, int fromSlot, int toSlot, int count) {
        int size = container.getContainerSize();
        if (fromSlot < 0 || fromSlot >= size || toSlot < 0 || toSlot >= size || fromSlot == toSlot || count <= 0) return 0;

        ItemStack source = container.getItem(fromSlot);
        if (source.isEmpty()) return 0;

        int moving = Math.min(count, source.getCount());
        ItemStack request = source.copyWithCount(moving);
        ItemStack rest = mergeInto(container, toSlot, request, true);
        int moved = moving - rest.getCount();
        if (moved > 0) {
            source.shrink(moved);
            if (source.isEmpty()) container.setItem(fromSlot, ItemStack.EMPTY);
            container.setChanged();
        }
        return moved;
    }

    private static ItemStack mergeInto(Container container, int slot, ItemStack stack, boolean allowEmpty) {
        ItemStack existing = container.getItem(slot);
        int limit = Math.min(stack.getMaxStackSize(), container.getMaxStackSize());

        if (existing.isEmpty()) {
            if (!allowEmpty || !container.canPlaceItem(slot, stack)) return stack;
            int put = Math.min(limit, stack.getCount());
            container.setItem(slot, stack.copyWithCount(put));
            container.setChanged();
            return stack.copyWithCount(stack.getCount() - put);
        }

        if (!ItemStack.isSameItemSameComponents(existing, stack)) return stack;
        int put = Math.min(limit - existing.getCount(), stack.getCount());
        if (put <= 0) return stack;
        existing.grow(put);
        container.setChanged();
        return stack.copyWithCount(stack.getCount() - put);
    }
}
