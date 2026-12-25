package com.nishiyu.lunex.machine.compress;

import net.minecraft.world.item.ItemStack;

/** 圧縮してできた 1 ブロック（ふつうのマシンと、AdvancedMachine）。 */
public interface ProcessHolder {

    ProcessEngine engine();

    /** 圧縮したときに付けた名前。なければ空。 */
    String name();

    void setName(String name);

    /** 壊したときに渡す、中身を持ったアイテム。 */
    ItemStack toItem();
}
