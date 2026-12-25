package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.common.block.ProbeBlock;
import com.nishiyu.lunex.common.block.SimpleMachineBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AbstractCauldronBlock;
import net.minecraft.world.level.block.WeatheringCopper;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 枠の中にある物を、MOD を知らずに 2 通りで数える（C3）。どちらも、それだけでは足りない。
 * <ul>
 * <li>{@code saved}: BE の NBT から、アイテムの形（{@code id} と {@code count}）を探す。外から見えない倉庫も数えられるが、
 *     表示のための写しも数えてしまう（Create のベルトは、送り出した物の写しを NBT に残す）</li>
 * <li>{@code seen}: 容器の口から数える。写しは数えないが、口のない倉庫を見落とす（口が 1 つもない BE は、NBT で数える）</li>
 * </ul>
 * 工程を決めるときは、材料は多い方、作った物は少ない方を採る。ブロックも、アイテムとして 1 個と数える（掘って減った分を、材料に入れるため）。
 * 液体も同じ。電力は、決まった保存の形がないので、口からだけ数える。
 */
public record TrialStock(Map<FlowKey, Long> saved, Map<FlowKey, Long> seen) {

    static TrialStock of(ServerLevel level, CompressRegion region) {
        Map<FlowKey, Long> saved = new HashMap<>(), seen = new HashMap<>(), both = new HashMap<>();
        Set<Object> counted = Collections.newSetFromMap(new IdentityHashMap<>()), countedTanks = Collections.newSetFromMap(new IdentityHashMap<>());
        HolderLookup.Provider reg = level.registryAccess();
        region.forEach(p -> {
            BlockState s = level.getBlockState(p);
            if (s.isAir() || s.getBlock() instanceof ProbeBlock || s.getBlock() instanceof SimpleMachineBlock) return; // 口がいくらでも出すプローブと、止まっているコンピューター
            Item item = WeatheringCopper.getFirst(s.getBlock()).asItem(); // 銅が錆びるのは、使ったのではない
            if (item != Items.AIR) FlowKey.add(both, FlowKey.of(item), 1);
            FluidState fluid = s.getFluidState();
            if (fluid.isSource() && !fluid.canConvertToSource(level, p)) FlowKey.add(both, FlowKey.of(new FluidStack(fluid.getType(), 1)), 1000); // 水は、くんでも湧く
            if (s.getBlock() instanceof AbstractCauldronBlock) tanks(level, p.immutable(), Collections.newSetFromMap(new IdentityHashMap<>()), both);
            if (!s.hasBlockEntity()) return;
            BlockEntity be = level.getBlockEntity(p);
            if (be == null) return;
            Map<FlowKey, Long> inTag = new HashMap<>(), inside = new HashMap<>();
            scan(be.saveWithoutMetadata(reg), reg, inTag);
            boolean items = container(level, p.immutable(), be, counted, inside), fluids = tanks(level, p.immutable(), countedTanks, inside);
            for (FlowKey.Kind kind : new FlowKey.Kind[]{FlowKey.Kind.ITEM, FlowKey.Kind.FLUID}) {
                Map<FlowKey, Long> tag = only(kind, inTag), open = only(kind, inside);
                (tag.isEmpty() ? open : tag).forEach((k, n) -> FlowKey.add(saved, k, n));
                ((kind == FlowKey.Kind.ITEM ? items : fluids) ? open : tag).forEach((k, n) -> FlowKey.add(seen, k, n));
            }
            FlowKey.add(both, FlowKey.POWER, power(level, p.immutable()));
        });
        for (Entity e : region.entities(level)) {
            if (e instanceof ItemEntity i) FlowKey.add(both, FlowKey.of(i.getItem()), i.getItem().getCount());
            else scan(e.saveWithoutId(new CompoundTag()), reg, both);
        }
        both.forEach((k, n) -> {
            FlowKey.add(saved, k, n);
            FlowKey.add(seen, k, n);
        });
        return new TrialStock(Map.copyOf(saved), Map.copyOf(seen));
    }

    private static Map<FlowKey, Long> only(FlowKey.Kind kind, Map<FlowKey, Long> all) {
        Map<FlowKey, Long> out = new HashMap<>(all);
        out.keySet().removeIf(k -> k.kind() != kind);
        return out;
    }

    /** アイテムか液体として読めた所より深くは探さない。シュルカーボックスの中身は、箱の成分に含まれている。 */
    private static void scan(Tag tag, HolderLookup.Provider reg, Map<FlowKey, Long> out) {
        if (tag instanceof CompoundTag c) {
            ItemStack stack = stack(c, reg);
            if (!stack.isEmpty()) {
                FlowKey.add(out, FlowKey.of(stack), stack.getCount());
                return;
            }
            FluidStack fluid = c.contains("id", Tag.TAG_STRING) && c.contains("amount", Tag.TAG_ANY_NUMERIC) ? FluidStack.OPTIONAL_CODEC.parse(reg.createSerializationContext(NbtOps.INSTANCE), c).result().orElse(FluidStack.EMPTY) : FluidStack.EMPTY;
            if (!fluid.isEmpty()) {
                FlowKey.add(out, FlowKey.of(fluid), fluid.getAmount());
                return;
            }
            for (String key : c.getAllKeys()) scan(c.get(key), reg, out);
        } else if (tag instanceof ListTag list) {
            for (Tag t : list) scan(t, reg, out);
        }
    }

    private static ItemStack stack(CompoundTag c, HolderLookup.Provider reg) {
        if (!c.contains("id", Tag.TAG_STRING) || !c.contains("count", Tag.TAG_ANY_NUMERIC)) return ItemStack.EMPTY;
        ResourceLocation id = ResourceLocation.tryParse(c.getString("id"));
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) return ItemStack.EMPTY;
        CompoundTag one = c.copy();
        int count = one.getInt("count");
        one.putInt("count", 1); // 99 個より多い入れ物でも読めるように
        return ItemStack.parse(reg, one).map(s -> s.copyWithCount(count)).orElse(ItemStack.EMPTY);
    }

    /**
     * 容器の口から数える。何ブロックかで 1 つの倉庫になる物は、同じ口を {@code counted} で 1 度だけ数える。
     *
     * @return 口があったか
     */
    private static boolean container(ServerLevel level, BlockPos p, BlockEntity be, Set<Object> counted, Map<FlowKey, Long> out) {
        if (be instanceof Container c) { // ラージチェストの口は 2 つ分の中身を見せるので、自分の分だけを数える
            for (int i = 0; i < c.getContainerSize(); i++) if (!c.getItem(i).isEmpty()) FlowKey.add(out, FlowKey.of(c.getItem(i)), c.getItem(i).getCount());
            return true;
        }
        boolean open = false;
        for (int i = -1; i < 6; i++) {
            IItemHandler h = level.getCapability(Capabilities.ItemHandler.BLOCK, p, i < 0 ? null : Direction.from3DDataValue(i));
            if (h == null) continue;
            open = true;
            if (!counted.add(h)) continue;
            Map<FlowKey, Long> seen = new HashMap<>();
            for (int slot = 0; slot < h.getSlots(); slot++) {
                ItemStack s = h.getStackInSlot(slot);
                if (!s.isEmpty()) FlowKey.add(seen, FlowKey.of(s), s.getCount());
            }
            seen.forEach((k, n) -> out.merge(k, n, Math::max)); // 面ごとに同じ中身が見えることがある
        }
        return open;
    }

    /** 液体の口から数える。 @return 口があったか */
    private static boolean tanks(ServerLevel level, BlockPos p, Set<Object> counted, Map<FlowKey, Long> out) {
        boolean open = false;
        Map<FlowKey, Long> most = new HashMap<>();
        for (int i = -1; i < 6; i++) {
            IFluidHandler h = level.getCapability(Capabilities.FluidHandler.BLOCK, p, i < 0 ? null : Direction.from3DDataValue(i));
            if (h == null) continue;
            open = true;
            if (!counted.add(h)) continue;
            Map<FlowKey, Long> seen = new HashMap<>();
            for (int tank = 0; tank < h.getTanks(); tank++) {
                FluidStack f = h.getFluidInTank(tank);
                if (!f.isEmpty()) FlowKey.add(seen, FlowKey.of(f), f.getAmount());
            }
            seen.forEach((k, n) -> most.merge(k, n, Math::max));
        }
        most.forEach((k, n) -> FlowKey.add(out, k, n));
        return open;
    }

    /** たまっている電力。電線は、つながった全体の量を 1 本ごとに答えることがあるので、増え減りの向きだけが頼りになる。 */
    private static long power(ServerLevel level, BlockPos p) {
        long most = 0;
        for (int i = -1; i < 6; i++) {
            IEnergyStorage h = level.getCapability(Capabilities.EnergyStorage.BLOCK, p, i < 0 ? null : Direction.from3DDataValue(i));
            if (h != null) most = Math.max(most, h.getEnergyStored());
        }
        return most;
    }
}
