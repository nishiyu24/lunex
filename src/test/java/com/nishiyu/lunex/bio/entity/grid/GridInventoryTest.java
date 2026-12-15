package com.nishiyu.lunex.bio.entity.grid;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridInventory;

class GridInventoryTest {

    @Test
    void insertPrefersRecoverySlot() {
        SimpleContainer inv = new SimpleContainer(4);
        ItemStack rest = GridInventory.insert(inv, 2, new ItemStack(Items.COBBLESTONE, 5));
        assertTrue(rest.isEmpty());
        assertEquals(5, inv.getItem(2).getCount());
        assertTrue(inv.getItem(0).isEmpty());
    }

    @Test
    void insertOverflowsIntoMatchingThenEmptySlots() {
        SimpleContainer inv = new SimpleContainer(3);
        inv.setItem(0, new ItemStack(Items.DIRT, 10));
        inv.setItem(1, new ItemStack(Items.COBBLESTONE, 60));
        // 60 + 70 = 130 → 優先スロット 64、空きスロット 64、溢れ 2
        ItemStack rest = GridInventory.insert(inv, 1, new ItemStack(Items.COBBLESTONE, 70));
        assertEquals(64, inv.getItem(1).getCount(), "優先スロットを満杯まで");
        assertEquals(Items.COBBLESTONE, inv.getItem(2).getItem(), "残りは空きスロットへ");
        assertEquals(64, inv.getItem(2).getCount());
        assertEquals(2, rest.getCount(), "入りきらない分は残りとして返す");
        assertEquals(10, inv.getItem(0).getCount(), "別アイテムのスロットは変更しない");
    }

    @Test
    void insertReturnsRemainderWhenFull() {
        SimpleContainer inv = new SimpleContainer(1);
        inv.setItem(0, new ItemStack(Items.DIRT, 64));
        ItemStack rest = GridInventory.insert(inv, 0, new ItemStack(Items.COBBLESTONE, 3));
        assertEquals(3, rest.getCount());
        assertEquals(Items.COBBLESTONE, rest.getItem());
    }

    @Test
    void insertWithInvalidPreferredSlotStillStores() {
        SimpleContainer inv = new SimpleContainer(2);
        ItemStack rest = GridInventory.insert(inv, 99, new ItemStack(Items.STONE, 1));
        assertTrue(rest.isEmpty());
        assertEquals(1, inv.getItem(0).getCount());
    }

    @Test
    void insertDoesNotMutateTheInputStack() {
        SimpleContainer inv = new SimpleContainer(2);
        ItemStack in = new ItemStack(Items.STONE, 8);
        GridInventory.insert(inv, 0, in);
        assertEquals(8, in.getCount());
    }

    @Test
    void transferMovesPartialAndWholeStacks() {
        SimpleContainer inv = new SimpleContainer(3);
        inv.setItem(0, new ItemStack(Items.COAL, 10));
        assertEquals(4, GridInventory.transfer(inv, 0, 1, 4));
        assertEquals(6, inv.getItem(0).getCount());
        assertEquals(4, inv.getItem(1).getCount());
        assertEquals(6, GridInventory.transfer(inv, 0, 1, Integer.MAX_VALUE));
        assertTrue(inv.getItem(0).isEmpty());
        assertEquals(10, inv.getItem(1).getCount());
    }

    @Test
    void transferRejectsIncompatibleOrInvalidSlots() {
        SimpleContainer inv = new SimpleContainer(2);
        inv.setItem(0, new ItemStack(Items.COAL, 10));
        inv.setItem(1, new ItemStack(Items.DIRT, 1));
        assertEquals(0, GridInventory.transfer(inv, 0, 1, 5), "別アイテムには重ねない");
        assertEquals(0, GridInventory.transfer(inv, 0, 0, 5), "同一スロット");
        assertEquals(0, GridInventory.transfer(inv, -1, 1, 5));
        assertEquals(0, GridInventory.transfer(inv, 0, 7, 5));
        assertEquals(0, GridInventory.transfer(inv, 0, 1, 0));
        assertEquals(10, inv.getItem(0).getCount());
    }
}
