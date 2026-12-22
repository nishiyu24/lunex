package com.nishiyu.lunex.bio.entity.grid;

import com.nishiyu.lunex.bio.entity.grid.GridMath.GridInventory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** 容器との出し入れ（{@link GridTransfer}）と、隣を見るときの範囲・照合（{@link GridView}）。ワールドの中の動きは {@code MobContainerGameTests}。 */
class GridTransferTest {

    private static int total(Container inv, IItemHandler box, Item item) {
        int n = inv.countItem(item);
        for (int i = 0; i < box.getSlots(); i++) if (box.getStackInSlot(i).is(item)) n += box.getStackInSlot(i).getCount();
        return n;
    }

    @Test
    void pushFillsMatchingSlotsBeforeEmptyOnesAndKeepsTheRest() {
        SimpleContainer inv = new SimpleContainer(2);
        inv.setItem(1, new ItemStack(Items.COAL, 20));
        ItemStackHandler box = new ItemStackHandler(3);
        box.setStackInSlot(0, new ItemStack(Items.DIRT, 1));
        box.setStackInSlot(2, new ItemStack(Items.COAL, 60));

        GridTransfer.Result r = GridTransfer.push(inv, 1, box, 10);
        assertEquals(10, r.moved());
        assertEquals("", r.failure());
        assertEquals(64, box.getStackInSlot(2).getCount(), "同じアイテムのスロットが先");
        assertEquals(6, box.getStackInSlot(1).getCount(), "残りは空きスロット");
        assertEquals(10, inv.getItem(1).getCount(), "頼んだ数だけ減る");

        assertEquals(10, GridTransfer.push(inv, 1, box, 64).moved(), "持っている数まで");
        assertTrue(inv.getItem(1).isEmpty());
        assertEquals("empty_slot", GridTransfer.push(inv, 1, box, 64).failure());
        assertEquals(80, total(inv, box, Items.COAL));
    }

    @Test
    void pushIntoAFullOrRefusingContainerMovesNothing() {
        SimpleContainer inv = new SimpleContainer(1);
        inv.setItem(0, new ItemStack(Items.COAL, 5));
        ItemStackHandler full = new ItemStackHandler(1);
        full.setStackInSlot(0, new ItemStack(Items.COAL, 62));
        assertEquals(2, GridTransfer.push(inv, 0, full, 5).moved(), "一部だけ入る");
        GridTransfer.Result r = GridTransfer.push(inv, 0, full, 5);
        assertEquals(0, r.moved());
        assertEquals("container_full", r.failure());
        ItemStackHandler refusing = new ItemStackHandler(4) {
            @Override
            public boolean isItemValid(int slot, @NotNull ItemStack stack) {
                return false;
            }
        };
        assertEquals("container_full", GridTransfer.push(inv, 0, refusing, 5).failure(), "受け付けない容器も同じ理由");
        assertEquals(3, inv.getItem(0).getCount());
    }

    @Test
    void pullTakesOnlyWhatFits() {
        SimpleContainer inv = new SimpleContainer(2);
        inv.setItem(0, new ItemStack(Items.DIRT, 64));
        inv.setItem(1, new ItemStack(Items.COAL, 60));
        ItemStackHandler box = new ItemStackHandler(2);
        box.setStackInSlot(1, new ItemStack(Items.COAL, 30));

        assertEquals("empty_slot", GridTransfer.pull(box, 0, inv, 1).failure());
        assertEquals("invalid_slot", GridTransfer.pull(box, 2, inv, 1).failure());
        assertEquals("invalid_slot", GridTransfer.pull(box, -1, inv, 1).failure());
        assertEquals(4, GridTransfer.pull(box, 1, inv, 30).moved(), "入る数だけ取り出す");
        assertEquals(26, box.getStackInSlot(1).getCount());
        assertEquals("inventory_full", GridTransfer.pull(box, 1, inv, 30).failure());
        assertEquals(90, total(inv, box, Items.COAL));

        ItemStackHandler locked = new ItemStackHandler(1) {
            @Override
            public @NotNull ItemStack extractItem(int slot, int amount, boolean simulate) {
                return ItemStack.EMPTY;
            }
        };
        locked.setStackInSlot(0, new ItemStack(Items.COAL, 1));
        assertEquals("not_extractable", GridTransfer.pull(locked, 0, new SimpleContainer(1), 1).failure());
    }

    /** 試しに取り出したときより多く出す、行儀の悪い容器でも、アイテムを失わない。 */
    @Test
    void whatAMisbehavingContainerReturnsIsNotLost() {
        ItemStackHandler box = new ItemStackHandler(1) {
            @Override
            public @NotNull ItemStack extractItem(int slot, int amount, boolean simulate) {
                return super.extractItem(slot, simulate ? 1 : 64, simulate);
            }

            @Override
            public boolean isItemValid(int slot, @NotNull ItemStack stack) {
                return false;
            }
        };
        box.setStackInSlot(0, new ItemStack(Items.COAL, 10));
        SimpleContainer inv = new SimpleContainer(1);
        inv.setItem(0, new ItemStack(Items.COAL, 60));
        GridTransfer.Result r = GridTransfer.pull(box, 0, inv, 64);
        assertEquals(4, r.moved());
        assertEquals(6, r.spilled().getCount(), "戻せない分は、呼び出し側が落とす");
        assertEquals(70, total(inv, box, Items.COAL) + r.spilled().getCount());
    }

    @Test
    void randomTransfersNeverChangeTheTotal() {
        Random random = new Random(42);
        Item[] kinds = {Items.COAL, Items.ENDER_PEARL, Items.IRON_PICKAXE}; // 最大 64・16・1
        for (int round = 0; round < 300; round++) {
            SimpleContainer inv = new SimpleContainer(4);
            ItemStackHandler box = new ItemStackHandler(5);
            for (Item kind : kinds) {
                int most = new ItemStack(kind).getMaxStackSize();
                inv.setItem(random.nextInt(4), new ItemStack(kind, 1 + random.nextInt(most)));
                box.setStackInSlot(random.nextInt(5), new ItemStack(kind, 1 + random.nextInt(most)));
            }
            int[] before = new int[kinds.length];
            for (int k = 0; k < kinds.length; k++) before[k] = total(inv, box, kinds[k]);
            for (int step = 0; step < 30; step++) {
                int count = 1 + random.nextInt(64);
                GridTransfer.Result r = random.nextBoolean()
                        ? GridTransfer.push(inv, random.nextInt(4), box, count)
                        : GridTransfer.pull(box, random.nextInt(5), inv, count);
                assertTrue(r.moved() >= 0 && r.moved() <= count && r.spilled().isEmpty());
                assertEquals(r.moved() == 0, !r.failure().isEmpty(), "動かなければ理由がある: " + r);
                for (int k = 0; k < kinds.length; k++) assertEquals(before[k], total(inv, box, kinds[k]), kinds[k] + " の総数");
            }
        }
    }

    @Test
    void spaceMatchesWhatInsertStores() {
        SimpleContainer inv = new SimpleContainer(3);
        inv.setItem(0, new ItemStack(Items.COAL, 60));
        inv.setItem(1, new ItemStack(Items.DIRT, 1));
        assertEquals(68, GridInventory.space(inv, new ItemStack(Items.COAL)));
        assertEquals(1, GridInventory.space(inv, new ItemStack(Items.IRON_PICKAXE)));
        assertEquals(0, GridInventory.space(inv, ItemStack.EMPTY));
        assertEquals(12, GridInventory.insert(inv, -1, new ItemStack(Items.COAL, 80)).getCount());
    }

    @Test
    void onlyTheCellsNextToTheBodyAreVisible() {
        BlockPos feet = new BlockPos(10, 64, 10);
        assertEquals(feet.north(), GridView.cell(feet, 2, Direction.NORTH, 0));
        assertEquals(feet.north().above(), GridView.cell(feet, 2, Direction.NORTH, 1));
        assertNull(GridView.cell(feet, 2, Direction.NORTH, 2), "身長より上");
        assertNull(GridView.cell(feet, 1, Direction.NORTH, 1), "小さいモブ");
        assertNull(GridView.cell(feet, 2, Direction.NORTH, -1));
        assertEquals(feet.above(2), GridView.cell(feet, 2, Direction.UP, 0), "頭上");
        assertEquals(feet.below(), GridView.cell(feet, 2, Direction.DOWN, 0));
        assertNull(GridView.cell(feet, 2, Direction.UP, 1), "上下は height 0 だけ");
    }

    @Test
    void blockNamesAndStatesAreRead() {
        var stone = Blocks.STONE.defaultBlockState();
        assertEquals("minecraft:stone", GridView.name(stone));
        assertTrue(GridView.matches(stone, "minecraft:stone"));
        assertTrue(GridView.matches(stone, "stone"), "名前空間は省ける");
        assertFalse(GridView.matches(stone, "minecraft:dirt"));
        assertFalse(GridView.matches(stone, "#example:nothing"), "登録のないタグは合わないだけ");
        for (String bad : new String[]{"", "#", "Stone Block", "minecraft:ston", "example:missing"}) {
            assertThrows(IllegalArgumentException.class, () -> GridView.matches(stone, bad), bad);
        }
        var wheat = Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7);
        assertEquals("7", GridView.property(wheat, "age"));
        assertNull(GridView.property(wheat, "facing"));
        assertEquals("north", GridView.property(Blocks.FURNACE.defaultBlockState(), "facing"));
        assertEquals("false", GridView.property(Blocks.FURNACE.defaultBlockState(), "lit"));
    }
}
