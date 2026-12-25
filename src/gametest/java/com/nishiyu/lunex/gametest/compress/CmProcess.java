package com.nishiyu.lunex.gametest.compress;

import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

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
public record CmProcess(List<Entry> needs, List<Entry> gives, long cycles, long ticks, boolean exact) {

    /** @param count 区間全体での量（個・mB・FE）。@param faces 通ったポートの面（枠の向きのまま） */
    public record Entry(CmKey key, long count, Set<Direction> faces) {
    }

    /** 1 時間あたりの量。 */
    public double perHour(Entry e) {
        return e.count() * 72000.0 / ticks;
    }

    /** 速さ。電力は 1 tick あたりで表すのが、どの MOD でもふつう。 */
    String rate(Entry e) {
        return e.key().kind() == CmKey.Kind.POWER ? String.format(Locale.ROOT, "1 tick に約 %.1f FE", (double) e.count() / ticks)
                : String.format(Locale.ROOT, "1 時間に約 %.0f %s", perHour(e), e.key().kind().unit);
    }

    public String describe() {
        return line(needs) + " → " + line(gives) + String.format(Locale.ROOT, "（%.1f 秒。%s）", ticks / 20.0, exact ? "くり返しを確認" : "平均");
    }

    /** 1 回が、測った工程のどれだけに当たるか。 */
    String once() {
        String time = String.format(Locale.ROOT, "1 回は %.2f 秒", ticks / 20.0 / cycles);
        return cycles == 1 ? time : time + "（工程の " + cycles + " 分の 1）";
    }

    private static String line(List<Entry> list) {
        if (list.isEmpty()) return "なし";
        List<String> out = new ArrayList<>();
        for (Entry e : list) out.add(e.key().text(e.count()));
        return String.join(" + ", out);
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

    static CmProcess load(CompoundTag t, HolderLookup.Provider reg) {
        return new CmProcess(load(t.getList("Needs", Tag.TAG_COMPOUND), reg), load(t.getList("Gives", Tag.TAG_COMPOUND), reg),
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

    private static List<Entry> load(ListTag list, HolderLookup.Provider reg) {
        List<Entry> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            CmKey key = CmKey.load(c, reg);
            if (key == null) continue;
            Set<Direction> faces = EnumSet.noneOf(Direction.class);
            for (Direction d : Direction.values()) if ((c.getInt("Faces") & 1 << d.get3DDataValue()) != 0) faces.add(d);
            out.add(new Entry(key, c.getLong("Count"), faces));
        }
        return out;
    }
}
