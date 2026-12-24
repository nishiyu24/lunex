package com.nishiyu.lunex.network;

import com.nishiyu.lunex.common.util.WorkspaceFiles.Change;
import com.nishiyu.lunex.common.util.WorkspaceFiles.Entry;
import com.nishiyu.lunex.script.lang.Source;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * プログラムをパケットに入れる形（PC-7b）。中身は UTF-8 のバイトの並びで持つ（NBT の文字列は 64 KiB までで、超えると送るときに接続が切れる）。
 * 1 つのパケットの NBT は 2 MiB までなので、それより少ない {@link #MAX_BYTES} で分け、{@link #LIMIT_BYTES} を超えるファイルは送らない。
 */
public final class ProgramPackets {

    /** 1 つのパケットに入れる中身の合計（最後の 1 つは超えてよい）。 */
    static final int MAX_BYTES = 400_000;
    /** 1 つのパケットで送れる中身の合計。 */
    static final int LIMIT_BYTES = 1_900_000;

    private ProgramPackets() {
    }

    /** 1 つのパケットで送れる大きさか。 */
    public static boolean fits(String text) {
        return text.length() <= LIMIT_BYTES && text.getBytes(StandardCharsets.UTF_8).length <= LIMIT_BYTES;
    }

    public static void putText(CompoundTag tag, String key, String text) {
        tag.putByteArray(key, text.getBytes(StandardCharsets.UTF_8));
    }

    public static String text(CompoundTag tag, String key) {
        return new String(tag.getByteArray(key), StandardCharsets.UTF_8);
    }

    /** {@code from} 番目からの応答。続きがあれば {@code next} に次の番号を入れる。 */
    public static CompoundTag sources(List<Source> all, int from) {
        CompoundTag out = new CompoundTag();
        ListTag list = new ListTag();
        int bytes = 0;
        int i = Math.max(0, from);
        for (; i < all.size() && bytes < MAX_BYTES; i++) {
            byte[] text = all.get(i).text().getBytes(StandardCharsets.UTF_8);
            if (text.length > LIMIT_BYTES - MAX_BYTES) continue; // ほかのファイルと合わせて送れる大きさを超える（エディタでも開けない）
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
            out.add(new Source(f.getString("name"), text(f, "text")));
        }
        return out;
    }

    /** ファイルの一覧（PI-1）。文字として読めないものは {@code unreadable} に入れる。 */
    public static CompoundTag names(List<Entry> entries) {
        CompoundTag out = new CompoundTag();
        ListTag names = new ListTag();
        ListTag unreadable = new ListTag();
        for (Entry e : entries) (e.text() ? names : unreadable).add(StringTag.valueOf(e.name()));
        out.put("names", names);
        out.put("unreadable", unreadable);
        return out;
    }

    public static List<Entry> readNames(CompoundTag tag) {
        List<Entry> out = new ArrayList<>();
        for (Tag t : tag.getList("names", Tag.TAG_STRING)) out.add(new Entry(t.getAsString(), true));
        for (Tag t : tag.getList("unreadable", Tag.TAG_STRING)) out.add(new Entry(t.getAsString(), false));
        return out;
    }

    /** まとめて保存する要求（大きすぎて送れなければ null）。 */
    @Nullable
    public static CompoundTag changes(String workspace, List<Change> changes) {
        CompoundTag out = new CompoundTag();
        out.putString("workspace", workspace);
        ListTag list = new ListTag();
        int bytes = 0;
        for (Change c : changes) {
            byte[] text = c.text().getBytes(StandardCharsets.UTF_8);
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

    public static List<Change> readChanges(CompoundTag tag) {
        List<Change> out = new ArrayList<>();
        for (Tag t : tag.getList("files", Tag.TAG_COMPOUND)) {
            CompoundTag f = (CompoundTag) t;
            out.add(new Change(f.getString("name"), text(f, "text"), f.getString("baseRevision")));
        }
        return out;
    }
}
