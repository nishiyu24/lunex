package com.nishiyu.lunex.machine.compress;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/** 境目を通る物の種類。アイテムと液体は ID と成分で分け、電力は 1 種類。量は含まない（個・mB・FE で数える）。 */
public final class FlowKey {

    public enum Kind {
        /** @param grain まとまって動く量の目安。乱数で変わる機械の、ばらつきを見込むのに使う */
        ITEM(1, ""), FLUID(250, "mB"), POWER(250, "FE");

        final int grain;
        final String unit;

        Kind(int grain, String unit) {
            this.grain = grain;
            this.unit = unit;
        }
    }

    public static final FlowKey POWER = new FlowKey(Kind.POWER, ItemStack.EMPTY, FluidStack.EMPTY);

    private final Kind kind;
    private final ItemStack item;
    private final FluidStack fluid;

    private FlowKey(Kind kind, ItemStack item, FluidStack fluid) {
        this.kind = kind;
        this.item = item;
        this.fluid = fluid;
    }

    public static FlowKey of(ItemStack stack) {
        return new FlowKey(Kind.ITEM, stack.copyWithCount(1), FluidStack.EMPTY);
    }

    public static FlowKey of(Item item) {
        return of(new ItemStack(item));
    }

    public static FlowKey of(FluidStack fluid) {
        return new FlowKey(Kind.FLUID, ItemStack.EMPTY, fluid.copyWithAmount(1));
    }

    public Kind kind() {
        return kind;
    }

    public boolean isItem() {
        return kind == Kind.ITEM;
    }

    /** アイテムでなければ空。 */
    public ItemStack stack(int count) {
        return item.copyWithCount(count);
    }

    /** 液体でなければ空。 */
    public FluidStack fluid(int amount) {
        return fluid.copyWithAmount(amount);
    }

    public int maxStack() {
        return item.getMaxStackSize();
    }

    public boolean matches(ItemStack other) {
        return isItem() && ItemStack.isSameItemSameComponents(item, other);
    }

    public boolean matches(FluidStack other) {
        return kind == Kind.FLUID && FluidStack.isSameFluidSameComponents(fluid, other);
    }

    public Component name() {
        return switch (kind) {
            case ITEM -> item.getHoverName();
            case FLUID -> fluid.getHoverName();
            case POWER -> CompressText.POWER.with();
        };
    }

    /** 名前と量。 */
    public Component text(long n) {
        return name().copy().append(isItem() ? " ×" + n : " " + n + " " + kind.unit);
    }

    /** 画面に出す、名前と絵の元。 */
    CompoundTag shown() {
        CompoundTag t = new CompoundTag();
        t.putString("Id", toString());
        t.putString("Kind", kind().name());
        t.putString("Name", CompressText.pack(name()));
        t.putString("Unit", kind().unit);
        return t;
    }

    static void add(Map<FlowKey, Long> into, FlowKey key, long n) {
        if (n != 0) into.merge(key, n, Long::sum);
    }

    CompoundTag save(HolderLookup.Provider reg) {
        CompoundTag t = new CompoundTag();
        t.putString("Kind", kind.name());
        if (kind == Kind.ITEM) t.put("Item", item.save(reg));
        if (kind == Kind.FLUID) t.put("Fluid", fluid.save(reg));
        return t;
    }

    /** @return その物の MOD がなくなっていたら {@code null} */
    static @Nullable FlowKey load(CompoundTag t, HolderLookup.Provider reg) {
        switch (t.getString("Kind")) {
            case "POWER" -> {
                return POWER;
            }
            case "FLUID" -> {
                FluidStack f = FluidStack.parseOptional(reg, t.getCompound("Fluid"));
                return f.isEmpty() ? null : of(f);
            }
            default -> {
                ItemStack s = ItemStack.parseOptional(reg, t.getCompound("Item"));
                return s.isEmpty() ? null : of(s);
            }
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof FlowKey k && k.kind == kind && switch (kind) {
            case ITEM -> matches(k.item);
            case FLUID -> matches(k.fluid);
            case POWER -> true;
        };
    }

    @Override
    public int hashCode() {
        return switch (kind) {
            case ITEM -> ItemStack.hashItemAndComponents(item);
            case FLUID -> FluidStack.hashFluidAndComponents(fluid);
            case POWER -> 1;
        };
    }

    @Override
    public String toString() {
        return switch (kind) {
            case ITEM -> BuiltInRegistries.ITEM.getKey(item.getItem()).toString();
            case FLUID -> BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString();
            case POWER -> "power";
        };
    }
}
