package com.nishiyu.lunex.common.util;

import net.minecraft.world.item.ItemStack;

/** アイテムの種類と追加の情報（名前・耐久・エンチャントなど）。個数を含まない。倉庫とデータベースの鍵（S-4）。 */
public final class ItemKey {

    private final ItemStack sample;
    private final int hash;

    private ItemKey(ItemStack sample) {
        this.sample = sample;
        this.hash = ItemStack.hashItemAndComponents(sample);
    }

    public static ItemKey of(ItemStack stack) {
        return new ItemKey(stack.copyWithCount(1));
    }

    /** これを {@code count} 個。 */
    public ItemStack stack(int count) {
        return sample.copyWithCount(count);
    }

    public boolean matches(ItemStack stack) {
        return ItemStack.isSameItemSameComponents(sample, stack);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ItemKey k && k.hash == hash && matches(k.sample);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public String toString() {
        return sample.toString();
    }
}
