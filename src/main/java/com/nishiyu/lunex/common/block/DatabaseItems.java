package com.nishiyu.lunex.common.block;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.nishiyu.lunex.common.util.ItemKey;
import com.nishiyu.lunex.common.util.ItemMoves;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * データベースの中のアイテム（S-4。DESIGN_PLAN.md B §5.15）。種類と追加の情報ごとに、見本 1 個と数を持つ。書くのは {@link DatabaseBlockEntity} だけ。
 *
 * <p>番号（0 始まり）は、ほかの項目が空になっても変わらない。空いた番号は、次に入った新しい種類が使う。
 *
 * <p>読めない項目（なくなった MOD のアイテムなど）は、保存してあった原文のまま持ち続け、読み込むたびに読み直す。数は {@link #unreadable} に出る。
 */
public final class DatabaseItems {

    private static final String TAG = "DatabaseStacks";
    /** S-4 より前の形。鍵に個数が入っていたので、同じアイテムが別の項目になっていることがある。 */
    private static final String OLD_TAG = "DatabaseItems";
    /** 保存した番号の上限。超えるものは、空いた番号に入れる。 */
    private static final int MAX_SLOT = 1 << 16;

    private static final class Entry {
        final ItemKey key;
        long count;

        Entry(ItemKey key) {
            this.key = key;
        }
    }

    /** 読めない項目。{@code list} は、書いてあった一覧の名前。 */
    private record Unreadable(String list, CompoundTag raw, long count) {
    }

    /** 番号 → 項目。空いた番号は null。 */
    private final List<Entry> slots = new ArrayList<>();
    private final Map<ItemKey, Entry> index = new HashMap<>();
    private final List<Unreadable> unreadable = new ArrayList<>();
    private long total;

    /** 番号の数（空いたものも数える）。 */
    public int slots() {
        return slots.size();
    }

    @Nullable
    private Entry entry(int slot) {
        return slot >= 0 && slot < slots.size() ? slots.get(slot) : null;
    }

    /** その番号のアイテムの見本 1 個。空なら {@link ItemStack#EMPTY}。 */
    public ItemStack get(int slot) {
        Entry e = entry(slot);
        return e == null ? ItemStack.EMPTY : e.key.stack(1);
    }

    public long count(int slot) {
        Entry e = entry(slot);
        return e == null ? 0 : e.count;
    }

    /** 読めるアイテムの合計。 */
    public long total() {
        return total;
    }

    /** 読めない項目に入っている、アイテムの合計。 */
    public long unreadable() {
        return unreadable.stream().mapToLong(Unreadable::count).sum();
    }

    void add(ItemStack stack) {
        put(-1, ItemKey.of(stack), stack.getCount());
    }

    /** {@code wanted} の番号が空いていれば、そこに入れる。 */
    private void put(int wanted, ItemKey key, long count) {
        Entry e = index.get(key);
        if (e == null) {
            e = new Entry(key);
            index.put(key, e);
            int slot = wanted;
            if (slot < 0 || slot >= MAX_SLOT || entry(slot) != null) slot = slots.indexOf(null);
            if (slot < 0) slot = slots.size();
            while (slots.size() <= slot) slots.add(null);
            slots.set(slot, e);
        }
        e.count += count;
        total += count;
    }

    /** その番号から、最大 {@code amount} 個を取り出す。取り出す物を作ってから、数を減らす。 */
    ItemStack take(int slot, int amount, boolean simulate) {
        Entry e = entry(slot);
        if (e == null || amount <= 0) return ItemStack.EMPTY;
        ItemStack out = e.key.stack((int) Math.min(amount, e.count));
        if (!simulate) {
            e.count -= out.getCount();
            total -= out.getCount();
            if (e.count == 0) {
                index.remove(e.key);
                slots.set(slot, null);
            }
        }
        return out;
    }

    /** 読めないアイテムの原文を引き取る（倉庫から）。 */
    void keepUnreadable(CompoundTag item) {
        CompoundTag t = new CompoundTag();
        t.putLong("Count", ItemMoves.savedCount(item));
        t.put("Item", item);
        unreadable.add(new Unreadable(TAG, t, t.getLong("Count")));
    }

    void save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag(), old = new ListTag();
        for (int i = 0; i < slots.size(); i++) {
            Entry e = slots.get(i);
            if (e == null) continue;
            CompoundTag t = new CompoundTag();
            t.putInt("Slot", i);
            t.putLong("Count", e.count);
            t.put("Item", e.key.stack(1).save(registries));
            list.add(t);
        }
        for (Unreadable u : unreadable) (u.list.equals(TAG) ? list : old).add(u.raw.copy());
        tag.put(TAG, list);
        if (!old.isEmpty()) tag.put(OLD_TAG, old);
    }

    void load(CompoundTag tag, HolderLookup.Provider registries) {
        slots.clear();
        index.clear();
        unreadable.clear();
        total = 0;
        read(tag, TAG, registries);
        read(tag, OLD_TAG, registries);
    }

    private void read(CompoundTag tag, String name, HolderLookup.Provider registries) {
        ListTag list = tag.getList(name, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            long count = t.getLong("Count");
            if (count <= 0) continue;
            boolean old = name.equals(OLD_TAG);
            CompoundTag item = old ? oldItem(t) : t.getCompound("Item");
            ItemStack stack = item == null ? null : ItemMoves.readExact(registries, item);
            if (stack == null) unreadable.add(new Unreadable(name, t.copy(), count));
            else put(old || !t.contains("Slot") ? -1 : t.getInt("Slot"), ItemKey.of(stack), count);
        }
    }

    /** 古い項目のアイテム。追加の情報がなければ ID だけ、あれば、入れたときの個数を含む SNBT の文字列で書いてある。 */
    @Nullable
    private static CompoundTag oldItem(CompoundTag t) {
        String snbt = t.getString("NbtStr");
        if (snbt.isEmpty()) {
            CompoundTag out = new CompoundTag();
            out.putString("id", t.getString("Id"));
            return out;
        }
        try {
            return TagParser.parseTag(snbt);
        } catch (CommandSyntaxException e) {
            return null;
        }
    }
}
