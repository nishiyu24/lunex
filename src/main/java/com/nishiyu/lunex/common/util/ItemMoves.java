package com.nishiyu.lunex.common.util;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.Containers;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

/** アイテムの数と中身を変えずに、動かす・読む・落とす・置く（S-4。DESIGN_PLAN.md A §4.1 の 4 と 6）。 */
public final class ItemMoves {

    /** {@link #move} の入れ先: どのスロットでもよい。 */
    public static final int ANY = -1;

    private ItemMoves() {
    }

    /**
     * {@code from} の {@code slot} から {@code to} へ、最大 {@code amount} 個を動かす。先に両方を試して、入る数だけを取り出す。
     * 試したときと違う結果になった分は {@code from} へ戻し、それもできない分だけを {@code spill} に渡す。
     *
     * @param toSlot 入れるスロット。{@link #ANY} なら、入る所に入れる
     * @return 動いた数
     */
    public static int move(IItemHandler from, int slot, int amount, IItemHandler to, int toSlot, Consumer<ItemStack> spill) {
        ItemStack offered = from.extractItem(slot, amount, true);
        if (offered.isEmpty()) return 0;
        int fits = offered.getCount() - insert(to, toSlot, offered.copy(), true).getCount();
        if (fits <= 0) return 0;
        ItemStack taken = from.extractItem(slot, fits, false);
        int moved = taken.getCount();
        ItemStack rest = insert(to, toSlot, taken, false);
        moved -= rest.getCount();
        if (!rest.isEmpty()) rest = ItemHandlerHelper.insertItemStacked(from, rest, false);
        if (!rest.isEmpty()) spill.accept(rest);
        return moved;
    }

    private static ItemStack insert(IItemHandler to, int slot, ItemStack stack, boolean simulate) {
        return slot == ANY ? ItemHandlerHelper.insertItemStacked(to, stack, simulate) : to.insertItem(slot, stack, simulate);
    }

    /** ワールドに落とす。1 つのアイテムに、重ねられる数より多くは入れない。 */
    public static void drop(Level level, BlockPos pos, ItemStack stack) {
        ItemStack rest = stack.copy();
        while (!rest.isEmpty()) Containers.dropItemStack(level, pos.getX(), pos.getY(), pos.getZ(), rest.split(rest.getMaxStackSize()));
    }

    /** 保存したアイテムの個数（書いてなければ 1）。 */
    public static int savedCount(CompoundTag tag) {
        return tag.contains("count") ? tag.getInt("count") : 1;
    }

    /**
     * 保存したアイテムを読む。少しでも読めない所があれば null。{@link ItemStack#parse} は、読めない情報を落とした残りを返すので、使わない。
     */
    @Nullable
    public static ItemStack readExact(HolderLookup.Provider registries, CompoundTag tag) {
        return ItemStack.CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), tag).result()
                .filter(s -> s.getCount() == savedCount(tag)).orElse(null);
    }

    /** 置いたばかりのブロックに、アイテムの持っていた中身・名前・状態を移す（プレイヤーが置いたときと同じ）。 */
    public static void copyToPlaced(Level level, BlockPos pos, ItemStack stack) {
        BlockState state = level.getBlockState(pos);
        BlockState wanted = stack.getOrDefault(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY).apply(state);
        if (wanted != state) level.setBlock(pos, wanted, Block.UPDATE_CLIENTS);
        BlockItem.updateCustomBlockEntityTag(level, null, pos, stack);
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) return;
        be.applyComponentsFromItemStack(stack);
        be.setChanged();
        level.sendBlockUpdated(pos, wanted, wanted, Block.UPDATE_ALL);
    }
}
