package com.nishiyu.lunex.bio.entity.grid;

import com.nishiyu.lunex.bio.entity.grid.GridMath.GridInventory;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * モブのインベントリと隣の容器のあいだでアイテムを動かす（PH-1。ワールド非依存・単体テスト対象）。スロット番号は 0 始まり。
 * どの結果でも、アイテムの総数は変わらない（入らなかった分は元の場所に残す）。
 */
public final class GridTransfer {

    /**
     * 結果。
     *
     * @param moved   実際に動いた数
     * @param failure 1 つも動かなかった理由（動いたら空）
     * @param spilled 容器が自分で返した分を受け取らず、モブにも入らなかった残り（ふつうは空。呼び出し側がワールドに落とす）
     */
    public record Result(int moved, String failure, ItemStack spilled) {

        static Result moved(int n) {
            return new Result(n, "", ItemStack.EMPTY);
        }

        static Result failed(String reason) {
            return new Result(0, reason, ItemStack.EMPTY);
        }
    }

    private GridTransfer() {
    }

    /** モブの {@code slot} から容器へ、最大 {@code count} 個を入れる（同じアイテムのスロット、空きスロットの順）。 */
    public static Result push(Container inv, int slot, IItemHandler to, int count) {
        ItemStack source = inv.getItem(slot);
        if (source.isEmpty()) return Result.failed("empty_slot");
        int offered = Math.min(count, source.getCount());
        ItemStack rest = source.copyWithCount(offered);
        int slots = GridView.slots(to);
        for (int i = 0; i < slots && !rest.isEmpty(); i++) {
            if (ItemStack.isSameItemSameComponents(to.getStackInSlot(i), rest)) rest = to.insertItem(i, rest, false);
        }
        for (int i = 0; i < slots && !rest.isEmpty(); i++) {
            if (to.getStackInSlot(i).isEmpty()) rest = to.insertItem(i, rest, false);
        }
        int moved = offered - rest.getCount();
        if (moved <= 0) return Result.failed("container_full");
        source.shrink(moved);
        if (source.isEmpty()) inv.setItem(slot, ItemStack.EMPTY);
        inv.setChanged();
        return Result.moved(moved);
    }

    /** 容器の {@code slot} からモブへ、最大 {@code count} 個を取る（モブに入る数だけ取り出す）。1 回に動くのは最大 1 スタック。 */
    public static Result pull(IItemHandler from, int slot, Container inv, int count) {
        if (slot < 0 || slot >= GridView.slots(from)) return Result.failed("invalid_slot");
        if (from.getStackInSlot(slot).isEmpty()) return Result.failed("empty_slot");
        ItemStack offered = from.extractItem(slot, count, true);
        if (offered.isEmpty()) return Result.failed("not_extractable");
        int n = Math.min(offered.getCount(), GridInventory.space(inv, offered));
        if (n <= 0) return Result.failed("inventory_full");
        ItemStack taken = from.extractItem(slot, n, false);
        int got = taken.getCount();
        ItemStack rest = GridInventory.insert(inv, -1, taken);
        // 試しに取り出したときと違うものが出てきた容器だけ、ここに残りが来る。容器へ戻し、戻せない分は呼び出し側が落とす
        if (!rest.isEmpty()) {
            got -= rest.getCount();
            rest = from.insertItem(slot, rest, false);
        }
        return new Result(got, got > 0 ? "" : "not_extractable", rest);
    }
}
