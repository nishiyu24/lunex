package com.nishiyu.lunex.machine.frame;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.util.ItemKey;
import com.nishiyu.lunex.common.util.ItemMoves;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * メインフレームの倉庫（S-4。DESIGN_PLAN.md B §5.15）。容量は、種類によらずアイテムの合計で決まる。
 *
 * <p>スロットの番号（0 始まり）は、空になっても詰めない。空いた番号は、次に入るものが使う。詰めるのは {@link #tidy}（端末の {@code /tidy}）と、
 * 組み立て直したときだけ。外（プローブ）からは {@link #port} の形で見える。
 *
 * <p>読めないアイテム（なくなった MOD のものなど）は、保存してあった原文のまま持ち続ける。合計には数える。
 */
public class MainframeStorage {

    /** 保存した番号の上限。超えるものは、空いた番号に入れる。 */
    private static final int MAX_SLOT = 1 << 16;

    /** 番号 → スタック。空いた番号は {@link ItemStack#EMPTY}。 */
    private final List<ItemStack> stacks = new ArrayList<>();
    private final List<CompoundTag> unreadable = new ArrayList<>();
    private final IItemHandler port = new Port();
    private int capacity;

    public void updateCapacity(int capacity) {
        this.capacity = capacity;
    }

    public int getCapacity() {
        return capacity;
    }

    /** 番号の順の中身（空いた番号は空のスタック）。書き換えない。 */
    public List<ItemStack> getStacks() {
        return Collections.unmodifiableList(stacks);
    }

    public int getSlots() {
        return stacks.size();
    }

    public ItemStack getStackInSlot(int slot) {
        return slot >= 0 && slot < stacks.size() ? stacks.get(slot) : ItemStack.EMPTY;
    }

    public int getUnreadableItems() {
        return unreadable.stream().mapToInt(ItemMoves::savedCount).sum();
    }

    /** アイテムの合計（読めないものを含む）。 */
    public int getTotalItems() {
        return stacks.stream().mapToInt(ItemStack::getCount).sum() + getUnreadableItems();
    }

    // ==========================================
    // 出し入れ
    // ==========================================

    /** 容量に収まる分を入れる。同じアイテムのスタック、空いた番号、新しい番号の順に使う。 */
    public ItemStack insert(ItemStack stack, boolean simulate) {
        int n = Math.min(stack.getCount(), capacity - getTotalItems());
        if (stack.isEmpty() || n <= 0) return stack.copy();
        if (!simulate) {
            put(stack.copyWithCount(n));
            onContentsChanged();
        }
        return stack.copyWithCount(stack.getCount() - n);
    }

    private void put(ItemStack stack) {
        int max = stack.getMaxStackSize();
        for (int i = 0; i < stacks.size() && !stack.isEmpty(); i++) {
            ItemStack s = stacks.get(i);
            int n = Math.min(max - s.getCount(), stack.getCount());
            if (n <= 0 || !ItemStack.isSameItemSameComponents(s, stack)) continue;
            s.grow(n);
            stack.shrink(n);
        }
        for (int i = 0; !stack.isEmpty(); i++) {
            if (i == stacks.size()) stacks.add(stack.split(max));
            else if (stacks.get(i).isEmpty()) stacks.set(i, stack.split(max));
        }
    }

    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        ItemStack s = getStackInSlot(slot);
        if (amount <= 0 || s.isEmpty()) return ItemStack.EMPTY;
        ItemStack out = s.copyWithCount(Math.min(amount, s.getCount()));
        if (!simulate) {
            shrink(slot, out.getCount());
            onContentsChanged();
        }
        return out;
    }

    private void shrink(int slot, int n) {
        ItemStack s = stacks.get(slot);
        s.shrink(n);
        if (s.isEmpty()) stacks.set(slot, ItemStack.EMPTY);
    }

    /**
     * {@code item} を {@code count} 個選んで、1 個ずつの写しで返す（取り出さない）。名前や耐久などの付いていないものを先に選ぶ。足りなければ null。
     */
    @Nullable
    public List<ItemStack> find(Item item, int count) {
        List<ItemStack> out = new ArrayList<>();
        for (boolean plain : new boolean[]{true, false}) {
            for (ItemStack s : stacks) {
                if (!s.is(item) || s.getComponentsPatch().isEmpty() != plain) continue;
                for (int i = 0; i < s.getCount() && out.size() < count; i++) out.add(s.copyWithCount(1));
            }
        }
        return out.size() == count ? out : null;
    }

    /** {@code take} をすべて取り出し、{@code give} をすべて入れる。足りないか、入りきらなければ、何も変えずに false。 */
    public boolean exchange(List<ItemStack> take, List<ItemStack> give) {
        Map<ItemKey, Integer> need = new LinkedHashMap<>();
        for (ItemStack s : take) need.merge(ItemKey.of(s), s.getCount(), Integer::sum);
        int out = take.stream().mapToInt(ItemStack::getCount).sum(), in = give.stream().mapToInt(ItemStack::getCount).sum();
        if (in > out && getTotalItems() - out + in > capacity) return false;
        for (var e : need.entrySet()) {
            if (stacks.stream().filter(e.getKey()::matches).mapToInt(ItemStack::getCount).sum() < e.getValue()) return false;
        }
        need.forEach((key, n) -> {
            for (int i = 0; i < stacks.size() && n > 0; i++) {
                if (!key.matches(stacks.get(i))) continue;
                int k = Math.min(n, stacks.get(i).getCount());
                shrink(i, k);
                n -= k;
            }
        });
        for (ItemStack s : give) put(s.copy());
        onContentsChanged();
        return true;
    }

    /** 読めるものを、すべて取り出す（解体）。 */
    public List<ItemStack> takeAll() {
        List<ItemStack> out = stacks.stream().filter(s -> !s.isEmpty()).toList();
        stacks.clear();
        onContentsChanged();
        return out;
    }

    /** 読めないものを、すべて手放す（解体。データベースが引き取る）。 */
    public List<CompoundTag> takeUnreadable() {
        List<CompoundTag> out = List.copyOf(unreadable);
        unreadable.clear();
        onContentsChanged();
        return out;
    }

    /** 整頓する。空いた番号を詰め、同じアイテムをまとめる。番号が変わる。 */
    public void tidy() {
        List<ItemStack> all = List.copyOf(stacks);
        stacks.clear();
        for (ItemStack s : all) put(s);
        onContentsChanged();
    }

    protected void onContentsChanged() {
    }

    // ==========================================
    // 外から見た形
    // ==========================================

    /**
     * 外の MOD とプローブに見せる形。スロット 0 は、いつも空の「入口」で、入れられるのはここだけ。中身は、番号 + 1 のスロットに見える。
     *
     * <p>容量は全体で 1 つなので、どのスロットにも入れられると、スロットごとに試した数の合計が、本当に入る数より多くなる。
     */
    public IItemHandler port() {
        return port;
    }

    private final class Port implements IItemHandler {
        @Override
        public int getSlots() {
            return stacks.size() + 1;
        }

        @Override
        public @NotNull ItemStack getStackInSlot(int slot) {
            return MainframeStorage.this.getStackInSlot(slot - 1);
        }

        @Override
        public @NotNull ItemStack insertItem(int slot, @NotNull ItemStack stack, boolean simulate) {
            return slot == 0 ? insert(stack, simulate) : stack;
        }

        @Override
        public @NotNull ItemStack extractItem(int slot, int amount, boolean simulate) {
            return MainframeStorage.this.extractItem(slot - 1, amount, simulate);
        }

        @Override
        public int getSlotLimit(int slot) {
            return Item.ABSOLUTE_MAX_STACK_SIZE;
        }

        @Override
        public boolean isItemValid(int slot, @NotNull ItemStack stack) {
            return slot == 0;
        }
    }

    // ==========================================
    // 保存
    // ==========================================

    public CompoundTag serializeNBT(HolderLookup.Provider provider) {
        CompoundTag nbt = new CompoundTag();
        ListTag list = new ListTag();
        for (int i = 0; i < stacks.size(); i++) {
            if (stacks.get(i).isEmpty()) continue;
            CompoundTag t = (CompoundTag) stacks.get(i).save(provider);
            t.putInt("Slot", i);
            list.add(t);
        }
        for (CompoundTag t : unreadable) list.add(t.copy());
        nbt.put("Items", list);
        nbt.putInt("Capacity", capacity);
        return nbt;
    }

    /** S-4 より前のデータには番号がないので、書いてある順に入れる。 */
    public void deserializeNBT(HolderLookup.Provider provider, CompoundTag nbt) {
        int before = unreadable.size();
        stacks.clear();
        unreadable.clear();
        ListTag list = nbt.getList("Items", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            if (t.isEmpty() || ItemMoves.savedCount(t) <= 0) continue;
            ItemStack stack = ItemMoves.readExact(provider, t);
            if (stack == null) unreadable.add(t.copy());
            else load(t.contains("Slot") ? t.getInt("Slot") : stacks.size(), stack);
        }
        if (nbt.contains("Capacity")) capacity = nbt.getInt("Capacity");
        if (unreadable.size() > before) {
            Lunex.LOGGER.warn("倉庫に読めないアイテムが {} 件あります。原文のまま残します: {}", unreadable.size(),
                    unreadable.stream().map(t -> t.getString("id")).distinct().limit(10).toList());
        }
    }

    private void load(int slot, ItemStack stack) {
        if (slot < 0 || slot >= MAX_SLOT || !getStackInSlot(slot).isEmpty()) {
            slot = 0;
            while (slot < stacks.size() && !stacks.get(slot).isEmpty()) slot++;
        }
        while (stacks.size() <= slot) stacks.add(ItemStack.EMPTY);
        stacks.set(slot, stack);
    }
}
