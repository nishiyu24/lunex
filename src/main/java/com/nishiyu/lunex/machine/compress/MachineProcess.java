package com.nishiyu.lunex.machine.compress;

import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 工程: 試運転で決まった「入力 → 出力・時間」（C3）。測った区間の数をそのまま整数で持ち、割り算で丸めない。
 *
 * @param cycles 区間を何回分に分けるか（主な出力の個数。1 回分が 1 tick より短くはならない）
 * @param ticks  区間の長さ。1 回分は {@code ticks / cycles}
 * @param exact  同じ動きのくり返しを見つけたか。{@code false} なら、区間の平均
 */
public record MachineProcess(List<Entry> needs, List<Entry> gives, long cycles, long ticks, boolean exact) {

    /** @param count 区間全体での量（個・mB・FE）。@param faces 通ったポートの面（枠の向きのまま） */
    public record Entry(FlowKey key, long count, Set<Direction> faces) {
    }

    /** 1 時間あたりの量。 */
    public double perHour(Entry e) {
        return e.count() * 72000.0 / ticks;
    }

    /** 速さ。電力は 1 tick あたりで表すのが、どの MOD でもふつう。 */
    Component rate(Entry e) {
        return switch (e.key().kind()) {
            case ITEM -> CompressText.PER_HOUR_ITEMS.with(Math.round(perHour(e)));
            case FLUID -> CompressText.PER_HOUR_FLUID.with(Math.round(perHour(e)));
            case POWER -> CompressText.PER_TICK_POWER.with(String.format(Locale.ROOT, "%.1f", (double) e.count() / ticks));
        };
    }

    public Component describe() {
        return (exact ? CompressText.PROCESS_EXACT : CompressText.PROCESS_MEAN).with(line(needs), line(gives), String.format(Locale.ROOT, "%.1f", ticks / 20.0));
    }

    /** 1 回が、測った工程のどれだけに当たるか。 */
    Component once() {
        String time = String.format(Locale.ROOT, "%.2f", ticks / 20.0 / cycles);
        return cycles == 1 ? CompressText.ONCE.with(time) : CompressText.ONCE_PART.with(time, cycles);
    }

    private static Component line(List<Entry> list) {
        return list.isEmpty() ? CompressText.NOTHING.with() : ComponentUtils.formatList(list, Component.literal(" + "), e -> e.key().text(e.count()));
    }

    CompoundTag save(HolderLookup.Provider reg) {
        CompoundTag t = new CompoundTag();
        t.put("Needs", save(needs, reg));
        t.put("Gives", save(gives, reg));
        t.putLong("Cycles", cycles);
        t.putLong("Ticks", ticks);
        t.putBoolean("Exact", exact);
        return t;
    }

    /** @return 知らない物（MOD を抜いたとき）が 1 つでもあれば {@code null}。その物を飛ばすと、材料なしで作れてしまう */
    static @Nullable MachineProcess load(CompoundTag t, HolderLookup.Provider reg) {
        List<Entry> needs = load(t.getList("Needs", Tag.TAG_COMPOUND), reg), gives = load(t.getList("Gives", Tag.TAG_COMPOUND), reg);
        return needs == null || gives == null ? null : new MachineProcess(needs, gives,
                Math.max(1, t.getLong("Cycles")), Math.max(1, t.getLong("Ticks")), t.getBoolean("Exact"));
    }

    private static ListTag save(List<Entry> list, HolderLookup.Provider reg) {
        ListTag out = new ListTag();
        for (Entry e : list) {
            CompoundTag c = e.key().save(reg);
            c.putLong("Count", e.count());
            int faces = 0;
            for (Direction d : e.faces()) faces |= 1 << d.get3DDataValue();
            c.putInt("Faces", faces);
            out.add(c);
        }
        return out;
    }

    private static @Nullable List<Entry> load(ListTag list, HolderLookup.Provider reg) {
        List<Entry> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            FlowKey key = FlowKey.load(c, reg);
            if (key == null) return null;
            Set<Direction> faces = EnumSet.noneOf(Direction.class);
            for (Direction d : Direction.values()) if ((c.getInt("Faces") & 1 << d.get3DDataValue()) != 0) faces.add(d);
            out.add(new Entry(key, c.getLong("Count"), faces));
        }
        return out;
    }
}
