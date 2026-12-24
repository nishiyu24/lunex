package com.nishiyu.lunex.machine.frame;

import com.nishiyu.lunex.common.block.DatabaseBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.ItemKey;
import com.nishiyu.lunex.common.util.ItemMoves;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** メインフレームの倉庫（S-4。DESIGN_PLAN.md B §5.15）。番号が変わらないこと、試した数と入る数が同じこと、どんな順に動かしても合計が合うことを確かめる。 */
class MainframeStorageTest {

    private static HolderLookup.Provider registries;

    @BeforeAll
    static void registries() {
        registries = VanillaRegistries.createLookup();
    }

    private static MainframeStorage storage(int capacity, ItemStack... stacks) {
        MainframeStorage s = new MainframeStorage();
        s.updateCapacity(capacity);
        for (ItemStack stack : stacks) assertTrue(s.insert(stack, false).isEmpty());
        return s;
    }

    private static MainframeStorage reloaded(MainframeStorage s) {
        MainframeStorage out = new MainframeStorage();
        out.deserializeNBT(registries, s.serializeNBT(registries));
        return out;
    }

    private static ItemStack named(net.minecraft.world.item.Item item, int count, String name) {
        ItemStack s = new ItemStack(item, count);
        s.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return s;
    }

    private static String show(MainframeStorage s) {
        return s.getStacks().toString();
    }

    // ==========================================
    // 番号
    // ==========================================

    @Test
    void slotsDoNotMoveUntilTidied() {
        MainframeStorage s = storage(1000, new ItemStack(Items.DIRT, 10), new ItemStack(Items.STONE, 10), new ItemStack(Items.DIAMOND, 10));
        s.extractItem(0, 64, false);
        assertTrue(s.getStackInSlot(0).isEmpty());
        assertTrue(s.getStackInSlot(2).is(Items.DIAMOND));

        MainframeStorage again = reloaded(s);
        assertEquals(show(s), show(again), "読み込みの後も同じ番号");
        assertEquals(20, again.getTotalItems());
        assertTrue(again.insert(new ItemStack(Items.GOLD_INGOT, 70), false).isEmpty());
        assertEquals("[64 minecraft:gold_ingot, 10 minecraft:stone, 10 minecraft:diamond, 6 minecraft:gold_ingot]", show(again), "空いた番号、次に新しい番号");

        again.extractItem(1, 64, false);
        again.extractItem(0, 60, false);
        again.tidy();
        assertEquals("[10 minecraft:gold_ingot, 10 minecraft:diamond]", show(again), "詰めて、まとめる");
    }

    /** 前の版のデータには番号がない。 */
    @Test
    void oldStorageKeepsItsOrder() throws Exception {
        MainframeStorage s = new MainframeStorage();
        s.deserializeNBT(registries, TagParser.parseTag("{Capacity:3000,Items:[{id:\"minecraft:dirt\",count:3},{id:\"minecraft:stone\",count:64},{id:\"minecraft:dirt\",count:1}]}"));
        assertEquals("[3 minecraft:dirt, 64 minecraft:stone, 1 minecraft:dirt]", show(s));
        assertEquals(3000, s.getCapacity());
    }

    @Test
    void unreadableItemsAreKeptAsWritten() throws Exception {
        CompoundTag tag = TagParser.parseTag("{Capacity:100,Items:[{id:\"gone_mod:gear\",count:40,Slot:0},{id:\"minecraft:dirt\",count:3,Slot:900000000},"
                + "{id:\"minecraft:stone\",count:2,Slot:5},{id:\"minecraft:stone\",count:6,Slot:5},{id:\"minecraft:diamond\",components:{\"gone_mod:charge\":1},Slot:1}]}");
        MainframeStorage s = new MainframeStorage();
        s.deserializeNBT(registries, tag);
        assertEquals(41, s.getUnreadableItems());
        assertEquals(52, s.getTotalItems());
        assertTrue(s.getSlots() < 10, "大きな番号の分の場所を作らない: " + s.getSlots());
        assertEquals(52, s.insert(new ItemStack(Items.DIRT, 100), true).getCount(), "読めない分も、場所を取る");

        s.tidy();
        MainframeStorage again = reloaded(s);
        ListTag items = again.serializeNBT(registries).getList("Items", Tag.TAG_COMPOUND);
        assertTrue(items.contains(tag.getList("Items", Tag.TAG_COMPOUND).getCompound(0)) && items.contains(tag.getList("Items", Tag.TAG_COMPOUND).getCompound(4)), "原文のまま: " + items);
        assertEquals(2, again.takeUnreadable().size());
        assertEquals(11, again.getTotalItems());
    }

    // ==========================================
    // 外から見た形
    // ==========================================

    /** スロットごとに試した数を足しても、本当に入る数を超えない。 */
    @Test
    void thePortPromisesOnlyWhatFits() {
        MainframeStorage s = storage(100, new ItemStack(Items.DIRT, 30), new ItemStack(Items.STONE, 40));
        s.extractItem(0, 30, false);
        IItemHandler port = s.port();
        int promised = 0;
        for (int i = 0; i < port.getSlots(); i++) promised += 64 - port.insertItem(i, new ItemStack(Items.DIAMOND, 64), true).getCount();
        assertEquals(60, promised);
        assertEquals(4, ItemHandlerHelper.insertItemStacked(port, new ItemStack(Items.DIAMOND, 64), true).getCount());
        assertEquals(4, ItemHandlerHelper.insertItem(port, new ItemStack(Items.DIAMOND, 64), false).getCount());
        assertEquals(100, s.getTotalItems());

        assertTrue(port.getStackInSlot(0).isEmpty() && port.extractItem(0, 64, false).isEmpty(), "入口は空");
        for (int i = 0; i < s.getSlots(); i++) assertSame(s.getStackInSlot(i), port.getStackInSlot(i + 1));
        assertTrue(port.getStackInSlot(99).isEmpty() && port.extractItem(99, 1, false).isEmpty());
    }

    // ==========================================
    // 一度に入れ替える
    // ==========================================

    @Test
    void exchangeIsAllOrNothing() {
        MainframeStorage s = storage(20, new ItemStack(Items.OAK_LOG, 2), named(Items.OAK_LOG, 3, "Relic"), new ItemStack(Items.STICK, 15));
        String before = show(s);
        assertFalse(s.exchange(List.of(new ItemStack(Items.OAK_LOG, 2), new ItemStack(Items.OAK_LOG)), List.of()), "名前の付いたものは、別の物");
        assertFalse(s.exchange(List.of(new ItemStack(Items.OAK_LOG)), List.of(new ItemStack(Items.OAK_PLANKS, 4))), "置き場所がない");
        assertEquals(before, show(s), "できないときは、何も変えない");
        assertTrue(s.exchange(List.of(new ItemStack(Items.OAK_LOG), new ItemStack(Items.STICK, 3)), List.of(new ItemStack(Items.OAK_PLANKS, 4))));
        assertEquals(20, s.getTotalItems());
        assertEquals(1, s.getStackInSlot(0).getCount());
        assertEquals(3, s.getStackInSlot(1).getCount());
    }

    @Test
    void plainItemsAreChosenFirst() {
        MainframeStorage s = storage(100, named(Items.OAK_LOG, 3, "Relic"), new ItemStack(Items.STONE, 5), new ItemStack(Items.OAK_LOG, 2));
        List<ItemStack> found = s.find(Items.OAK_LOG, 3);
        assertNotNull(found);
        assertEquals(List.of(false, false, true), found.stream().map(f -> f.has(DataComponents.CUSTOM_NAME)).toList());
        assertNull(s.find(Items.OAK_LOG, 6), "足りない");
        assertEquals(10, s.getTotalItems(), "選ぶだけでは減らない");
    }

    // ==========================================
    // 動かす
    // ==========================================

    /** 試したときと違う結果を返す相手でも、余りは元へ戻る。 */
    @Test
    void aLyingTargetLosesNothing() {
        ItemStackHandler from = new ItemStackHandler(3);
        from.setStackInSlot(1, new ItemStack(Items.DIAMOND, 40));
        ItemStackHandler liar = new ItemStackHandler(1) {
            @Override
            public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
                if (simulate) return ItemStack.EMPTY;
                return super.insertItem(slot, stack.copyWithCount(5), false).isEmpty() ? stack.copyWithCount(stack.getCount() - 5) : stack;
            }
        };
        List<ItemStack> spilled = new ArrayList<>();
        assertEquals(5, ItemMoves.move(from, 1, 30, liar, ItemMoves.ANY, spilled::add));
        assertEquals(5, liar.getStackInSlot(0).getCount());
        assertEquals(35, from.getStackInSlot(0).getCount() + from.getStackInSlot(1).getCount() + from.getStackInSlot(2).getCount());
        assertTrue(spilled.isEmpty());
        assertEquals(0, ItemMoves.move(from, 2, 30, liar, ItemMoves.ANY, spilled::add), "空のスロット");
    }

    // ==========================================
    // 乱数の列
    // ==========================================

    private static final class Ledger {
        final Map<ItemKey, Long> counts = new HashMap<>();

        void add(ItemStack s, long n) {
            if (!s.isEmpty() && n != 0) counts.merge(ItemKey.of(s), n, (a, b) -> a + b == 0 ? null : a + b);
        }
    }

    /** 倉庫・データベース・外の箱の間を、いろいろな順で動かし、作り替え、保存して読み直す。種類ごとの合計は、作り替えた分だけ変わる。 */
    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8})
    void randomMovesKeepEveryTotal(long seed) {
        Random random = new Random(seed);
        List<ItemStack> kinds = List.of(new ItemStack(Items.OAK_LOG), new ItemStack(Items.OAK_PLANKS), named(Items.OAK_LOG, 1, "Relic"), new ItemStack(Items.EGG),
                new ItemStack(Items.DIAMOND_SWORD), named(Items.DIAMOND_SWORD, 1, "Excalibur"), new ItemStack(Items.ENDER_PEARL), new ItemStack(Items.DIRT));
        MainframeStorage storage = storage(400);
        DatabaseBlockEntity db = new DatabaseBlockEntity(BlockPos.ZERO, ModRegistries.DATABASE_BLOCK.get().defaultBlockState());
        ItemStackHandler box = new ItemStackHandler(9);
        List<ItemStack> spilled = new ArrayList<>();
        Ledger want = new Ledger();
        int crafted = 0, moved = 0;

        for (int step = 0; step < 6000; step++) {
            int n = 1 + random.nextInt(80);
            switch (random.nextInt(10)) {
                case 0, 1 -> { // 外から持ち込む
                    ItemStack in = kinds.get(random.nextInt(kinds.size())).copyWithCount(n);
                    ItemStack rest = ItemHandlerHelper.insertItem(box, in.copy(), false);
                    want.add(in, n - rest.getCount());
                }
                case 2, 3 -> moved += ItemMoves.move(box, random.nextInt(9), n, storage.port(), ItemMoves.ANY, spilled::add);
                case 4 -> moved += ItemMoves.move(storage.port(), random.nextInt(storage.getSlots() + 2), n, box, random.nextInt(9), spilled::add);
                case 5 -> {
                    int slot = random.nextInt(storage.getSlots() + 1);
                    ItemStack offered = storage.extractItem(slot, n, true);
                    int fits = offered.getCount() - db.insertItem(offered, true).getCount();
                    if (fits > 0) assertTrue(db.insertItem(storage.extractItem(slot, fits, false), false).isEmpty());
                }
                case 6 -> {
                    int slot = random.nextInt(db.items().slots() + 1);
                    ItemStack offered = db.extractItem(slot, n, true);
                    int fits = offered.getCount() - storage.insert(offered, true).getCount();
                    if (fits > 0) assertTrue(storage.insert(db.extractItem(slot, fits, false), false).isEmpty());
                }
                case 7 -> { // 原木 1 → 板 4
                    List<ItemStack> logs = storage.find(Items.OAK_LOG, 1);
                    List<ItemStack> planks = List.of(new ItemStack(Items.OAK_PLANKS, 4));
                    if (logs == null || !storage.exchange(logs, planks)) break;
                    want.add(logs.getFirst(), -1);
                    want.add(planks.getFirst(), 4);
                    crafted++;
                }
                case 8 -> { // 外へ持ち出す
                    ItemStack out = box.extractItem(random.nextInt(9), n, false);
                    want.add(out, -out.getCount());
                }
                default -> {
                    if (random.nextInt(4) == 0) storage.tidy();
                    storage = reloaded(storage);
                    DatabaseBlockEntity next = new DatabaseBlockEntity(BlockPos.ZERO, ModRegistries.DATABASE_BLOCK.get().defaultBlockState());
                    next.loadWithComponents(db.saveWithoutMetadata(registries), registries);
                    db = next;
                }
            }
            if (step % 50 == 0 || step == 5999) {
                Ledger now = new Ledger();
                for (ItemStack s : storage.getStacks()) now.add(s, s.getCount());
                for (int i = 0; i < db.items().slots(); i++) now.add(db.items().get(i), db.items().count(i));
                for (int i = 0; i < 9; i++) now.add(box.getStackInSlot(i), box.getStackInSlot(i).getCount());
                assertEquals(want.counts, now.counts, "seed " + seed + " step " + step);
                assertTrue(storage.getTotalItems() <= storage.getCapacity() && db.getUsedCount() <= db.getMaxCapacity());
                assertTrue(storage.getStacks().stream().allMatch(s -> s.getCount() <= s.getMaxStackSize()));
            }
        }
        assertTrue(spilled.isEmpty());
        assertTrue(crafted > 20 && moved > 1000, "空回りしていない: " + crafted + " " + moved);
    }
}
