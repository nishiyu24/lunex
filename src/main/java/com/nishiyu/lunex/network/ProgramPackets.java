package com.nishiyu.lunex.network;

import com.nishiyu.lunex.script.lang.Source;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 複数のプログラムを 1 つのパケットに入れる形（PC-7b）。中身は UTF-8 のバイトの並びで持つ（NBT の文字列は 64 KiB まで）。1 つのパケットの
 * NBT は 2 MiB までなので、それより少ない {@link #MAX_BYTES} で分ける。
 */
public final class ProgramPackets {

    /** 1 つのパケットに入れる中身の合計（最後の 1 つは超えてよい）。 */
    static final int MAX_BYTES = 400_000;
    /** 1 つのパケットで送れる中身の合計。 */
    static final int LIMIT_BYTES = 1_900_000;

    private ProgramPackets() {
    }

    /** {@code from} 番目からの応答。続きがあれば {@code next} に次の番号を入れる。 */
    public static CompoundTag sources(List<Source> all, int from) {
        CompoundTag out = new CompoundTag();
        ListTag list = new ListTag();
        int bytes = 0;
        int i = Math.max(0, from);
        for (; i < all.size() && bytes < MAX_BYTES; i++) {
            byte[] text = all.get(i).text().getBytes(StandardCharsets.UTF_8);
            bytes += text.length;
            CompoundTag f = new CompoundTag();
            f.putString("name", all.get(i).name());
            f.putByteArray("text", text);
            list.add(f);
        }
        out.put("files", list);
        if (i < all.size()) out.putInt("next", i);
        return out;
    }

    public static List<Source> readSources(CompoundTag tag) {
        List<Source> out = new ArrayList<>();
        for (Tag t : tag.getList("files", Tag.TAG_COMPOUND)) {
            CompoundTag f = (CompoundTag) t;
            out.add(new Source(f.getString("name"), new String(f.getByteArray("text"), StandardCharsets.UTF_8)));
        }
        return out;
    }

    /** ファイルの名前の一覧（PI-1）。 */
    public static CompoundTag names(List<String> names) {
        CompoundTag out = new CompoundTag();
        ListTag list = new ListTag();
        for (String n : names) list.add(net.minecraft.nbt.StringTag.valueOf(n));
        out.put("names", list);
        return out;
    }

    public static List<String> readNames(CompoundTag tag) {
        return tag.getList("names", Tag.TAG_STRING).stream().map(Tag::getAsString).toList();
    }

    /** まとめて保存する要求（大きすぎて送れなければ null）。 */
    @Nullable
    public static CompoundTag changes(String workspace, List<ProgramSync.Change> changes) {
        CompoundTag out = new CompoundTag();
        out.putString("workspace", workspace);
        ListTag list = new ListTag();
        int bytes = 0;
        for (ProgramSync.Change c : changes) {
            byte[] text = c.code().getBytes(StandardCharsets.UTF_8);
            bytes += text.length;
            CompoundTag f = new CompoundTag();
            f.putString("name", c.name());
            f.putByteArray("text", text);
            f.putString("baseRevision", c.baseRevision());
            list.add(f);
        }
        if (bytes > LIMIT_BYTES) return null;
        out.put("files", list);
        return out;
    }

    public static List<ProgramSync.Change> readChanges(CompoundTag tag) {
        List<ProgramSync.Change> out = new ArrayList<>();
        for (Tag t : tag.getList("files", Tag.TAG_COMPOUND)) {
            CompoundTag f = (CompoundTag) t;
            out.add(new ProgramSync.Change(f.getString("name"), new String(f.getByteArray("text"), StandardCharsets.UTF_8), f.getString("baseRevision")));
        }
        return out;
    }
}
