package com.nishiyu.lunex.common.block;

import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantments;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** データベースの中身（S-4。DESIGN_PLAN.md B §5.15）。古い保存を読んで数が変わらないこと、読めないものを消さないこと、番号が変わらないことを確かめる。 */
class DatabaseItemsTest {

    private static HolderLookup.Provider registries;

    @BeforeAll
    static void registries() {
        registries = VanillaRegistries.createLookup();
    }

    private static DatabaseBlockEntity database(CompoundTag tag) {
        DatabaseBlockEntity db = new DatabaseBlockEntity(BlockPos.ZERO, ModRegistries.DATABASE_BLOCK.get().defaultBlockState());
        db.loadWithComponents(tag, registries);
        return db;
    }

    private static CompoundTag saved(DatabaseItems items) {
        CompoundTag tag = new CompoundTag();
        items.save(tag, registries);
        return tag;
    }

    private static DatabaseItems loaded(CompoundTag tag) {
        DatabaseItems items = new DatabaseItems();
        items.load(tag, registries);
        return items;
    }

    private static Map<String, Long> counts(DatabaseItems items) {
        Map<String, Long> out = new TreeMap<>();
        for (int i = 0; i < items.slots(); i++) {
            if (items.count(i) > 0) out.merge(items.get(i).save(registries).toString(), items.count(i), Long::sum);
        }
        return out;
    }

    private static ItemStack relic(int count) {
        ItemStack s = new ItemStack(Items.STONE, count);
        s.set(DataComponents.CUSTOM_NAME, Component.literal("Relic"));
        return s;
    }

    // ==========================================
    // 古い保存（S-4 の前の版が書いた、実物のデータ）
    // ==========================================

    private static CompoundTag before() throws Exception {
        try (InputStream in = DatabaseItemsTest.class.getResourceAsStream("/fixtures/database_before_s4.snbt")) {
            return TagParser.parseTag(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void anOldDatabaseKeepsEveryItem() throws Exception {
        CompoundTag old = before();
        long total = 0;
        for (Tag t : old.getList("DatabaseItems", Tag.TAG_COMPOUND)) total += ((CompoundTag) t).getLong("Count");
        assertEquals(112, total, "元のデータ");

        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.set(DataComponents.CUSTOM_NAME, Component.literal("Excalibur"));
        sword.setDamageValue(123);
        sword.enchant(registries.lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS), 4);
        ItemStack box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.NETHERITE_INGOT, 7))));
        Map<String, Long> want = new TreeMap<>();
        want.put(sword.save(registries).toString(), 1L);
        want.put(relic(1).save(registries).toString(), 6L); // 1 個・2 個・3 個の 3 項目だった
        want.put(new ItemStack(Items.DIRT).save(registries).toString(), 104L);
        want.put(box.save(registries).toString(), 1L);

        DatabaseBlockEntity db = database(old);
        assertEquals(want, counts(db.items()));
        assertEquals(total, db.items().total());
        assertEquals(0, db.getUnreadableCount());
        assertEquals(25L, db.fluidCounts.get("minecraft:water"));
        assertEquals("// a", db.storedPrograms.get("a.cs"));

        CompoundTag now = db.saveWithoutMetadata(registries);
        assertFalse(now.contains("DatabaseItems"), "新しい形だけを書く");
        assertEquals(want, counts(database(now).items()), "もう一度読んでも同じ");
    }

    // ==========================================
    // 読めない項目
    // ==========================================

    private static CompoundTag oldEntry(String id, String snbt, long count) {
        CompoundTag t = new CompoundTag();
        t.putString("Key", id + "|" + snbt);
        t.putString("Id", id);
        t.putString("NbtStr", snbt);
        t.putLong("Count", count);
        return t;
    }

    private static CompoundTag entry(int slot, long count, String item) throws Exception {
        CompoundTag t = new CompoundTag();
        t.putInt("Slot", slot);
        t.putLong("Count", count);
        t.put("Item", TagParser.parseTag(item));
        return t;
    }

    private static ListTag list(CompoundTag... tags) {
        ListTag out = new ListTag();
        out.addAll(List.of(tags));
        return out;
    }

    @Test
    void unreadableEntriesAreKeptAsWritten() throws Exception {
        CompoundTag tag = new CompoundTag();
        ListTag old = list(
                oldEntry("gone_mod:gizmo", "", 30),
                oldEntry("minecraft:stone", "{components:{\"gone_mod:charge\":5},count:2,id:\"minecraft:stone\"}", 7),
                oldEntry("minecraft:stone", "{broken", 1));
        ListTag now = list(entry(0, 500, "{id:\"gone_mod:gear\",count:1}"), entry(4, 9, "{id:\"minecraft:dirt\",count:1}"));
        tag.put("DatabaseItems", old);
        tag.put("DatabaseStacks", now);

        DatabaseBlockEntity db = database(tag);
        assertEquals(538, db.getUnreadableCount());
        assertEquals(9, db.items().total());
        assertEquals(547, db.getUsedCount(), "読めない分も、場所を取る");
        assertTrue(db.hasContents());

        for (int round = 0; round < 3; round++) {
            CompoundTag again = db.saveWithoutMetadata(registries);
            assertEquals(old, again.getList("DatabaseItems", Tag.TAG_COMPOUND), "原文のまま");
            assertTrue(again.getList("DatabaseStacks", Tag.TAG_COMPOUND).contains(now.getCompound(0)), "原文のまま");
            db = database(again);
            assertEquals(538, db.getUnreadableCount());
        }
    }

    /** MOD を入れ直したときのように、読めるようになれば、数がそのまま戻る。 */
    @Test
    void anEntryThatBecomesReadableComesBack() throws Exception {
        CompoundTag tag = new CompoundTag();
        tag.put("DatabaseStacks", list(entry(0, 500, "{id:\"gone_mod:gear\",count:1}"), entry(1, 9, "{id:\"minecraft:dirt\",count:1}")));
        CompoundTag kept = saved(loaded(tag));
        for (Tag t : kept.getList("DatabaseStacks", Tag.TAG_COMPOUND)) {
            CompoundTag item = ((CompoundTag) t).getCompound("Item");
            if (item.getString("id").equals("gone_mod:gear")) item.putString("id", "minecraft:dirt");
        }
        DatabaseItems back = loaded(kept);
        assertEquals(0, back.unreadable());
        assertEquals(509, back.total());
        assertEquals(1, counts(back).size());
    }

    // ==========================================
    // 番号
    // ==========================================

    @Test
    void slotsDoNotMoveWhenAnotherOneIsEmptied() {
        DatabaseItems items = new DatabaseItems();
        items.add(new ItemStack(Items.DIRT, 10));
        items.add(relic(5));
        items.add(new ItemStack(Items.DIAMOND, 3));
        assertEquals(10, items.take(0, 99, false).getCount());
        assertTrue(items.get(0).isEmpty());
        assertTrue(items.get(2).is(Items.DIAMOND));

        DatabaseItems again = loaded(saved(items));
        assertTrue(again.get(0).isEmpty(), "空きも残る");
        assertEquals(5, again.count(1));
        assertEquals(3, again.count(2));
        again.add(new ItemStack(Items.GOLD_INGOT));
        assertTrue(again.get(0).is(Items.GOLD_INGOT), "空いた番号を使う");
        assertEquals(3, again.slots());
    }

    @Test
    void takingTheLastOneReturnsTheSameItem() {
        DatabaseItems items = new DatabaseItems();
        items.add(relic(2));
        items.add(relic(1));
        assertEquals(1, items.slots());
        assertTrue(ItemStack.matches(relic(3), items.take(0, 64, true)), "試すだけ");
        assertTrue(ItemStack.matches(relic(2), items.take(0, 2, false)));
        assertTrue(ItemStack.matches(relic(1), items.take(0, 64, false)));
        assertEquals(0, items.total());
        assertTrue(items.take(0, 1, false).isEmpty());
        assertTrue(items.take(-1, 1, false).isEmpty() && items.take(99, 1, false).isEmpty());
    }

    @Test
    void oddSlotNumbersLoseNothing() throws Exception {
        CompoundTag tag = new CompoundTag();
        tag.put("DatabaseStacks", list(
                entry(Integer.MAX_VALUE, 1, "{id:\"minecraft:dirt\",count:1}"), entry(-5, 2, "{id:\"minecraft:stone\",count:1}"),
                entry(1, 3, "{id:\"minecraft:diamond\",count:1}"), entry(1, 4, "{id:\"minecraft:gold_ingot\",count:1}"), entry(7, 5, "{id:\"minecraft:dirt\",count:1}")));
        DatabaseItems items = loaded(tag);
        assertEquals(15, items.total());
        assertTrue(items.slots() < 10, "大きな番号の分の場所を作らない: " + items.slots());
        Map<String, Long> byId = new TreeMap<>();
        for (int i = 0; i < items.slots(); i++) if (items.count(i) > 0) byId.put(BuiltInRegistries.ITEM.getKey(items.get(i).getItem()).getPath(), items.count(i));
        assertEquals(Map.of("dirt", 6L, "stone", 2L, "diamond", 3L, "gold_ingot", 4L), byId);
    }

    /** 渡した物と受け取った物を後で書き換えても、中の見本は変わらない。 */
    @Test
    void theSampleIsNotShared() {
        DatabaseItems items = new DatabaseItems();
        ItemStack in = relic(3);
        items.add(in);
        in.remove(DataComponents.CUSTOM_NAME);
        items.get(0).set(DataComponents.CUSTOM_NAME, Component.literal("x"));
        items.take(0, 1, false).set(DataComponents.CUSTOM_NAME, Component.literal("y"));
        assertTrue(ItemStack.matches(relic(2), items.take(0, 64, false)));
    }
}
