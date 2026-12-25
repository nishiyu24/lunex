package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CollectionTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** 保存と同期に渡すデータ（S-6。DESIGN_PLAN.md A §4.1）。 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class SavedDataGameTests {

    /** 読み込んだタグを、そのまま持ち続ける所。中に入れ子がないと、写し忘れても見つからない。 */
    private static final List<String> KEPT = List.of("PersistentData", "NetworkData", "OriginalNbt");

    /**
     * チャンクの保存も、同期のパケットも、別のスレッドが後で書く。使っている最中のタグを渡すと、書いている間に変わって例外になり、チャンクごと保存に失敗する。
     * 2 回続けて書き出して、同じ物が両方に入っていれば、中で使っている物を渡している。
     */
    @GameTest(template = "grid_floor", timeoutTicks = 100)
    public static void savedDataIsNeverTheLiveData(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        HolderLookup.Provider reg = level.registryAccess();
        BlockPos p = helper.absolutePos(new BlockPos(3, 2, 3));
        List<String> live = new ArrayList<>();
        int types = 0;
        for (BlockEntityType<?> type : BuiltInRegistries.BLOCK_ENTITY_TYPE) {
            String id = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type).toString();
            if (!id.startsWith(Lunex.MODID + ":")) continue;
            Block block = BuiltInRegistries.BLOCK.stream().filter(b -> type.isValid(b.defaultBlockState())).findFirst().orElseThrow();
            level.setBlock(p, block.defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockEntity be = level.getBlockEntity(p);
            helper.assertTrue(be != null, "置ける: " + id);
            CompoundTag full = be.saveWithoutMetadata(reg).copy();
            for (String key : KEPT) full.put(key, nested());
            be.loadWithComponents(full, reg);
            be.getPersistentData().put("Test", nested());
            twice(id + " 保存: ", () -> be.saveWithFullMetadata(reg), live);
            twice(id + " 同期: ", () -> be.getUpdateTag(reg), live);
            level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            types++;
        }
        helper.assertTrue(types > 10, "すべての種類を調べる: " + types);
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), new BlockPos(3, 2, 3));
        mob.getPersistentData().put("Test", nested());
        twice("モブ: ", () -> mob.saveWithoutId(new CompoundTag()), live);
        helper.assertTrue(live.isEmpty(), "使っている最中のタグを渡している:\n" + live.stream().sorted().collect(Collectors.joining("\n")));
        helper.succeed();
    }

    private static void twice(String name, Supplier<CompoundTag> save, List<String> live) {
        Set<Tag> first = Collections.newSetFromMap(new IdentityHashMap<>());
        collect(save.get(), "", first, null);
        collect(save.get(), name, first, live);
    }

    private static CompoundTag nested() {
        CompoundTag in = new CompoundTag(), out = new CompoundTag();
        in.putString("Name", "x");
        out.put("Inner", in);
        return out;
    }

    /** 変えられるタグを集める。{@code found} があれば、{@code seen} にもある物の場所を足す（中までは調べない）。 */
    private static void collect(Tag tag, String path, Set<Tag> seen, List<String> found) {
        if (!(tag instanceof CompoundTag) && !(tag instanceof CollectionTag<?>)) return;
        if (found == null) seen.add(tag);
        else if (seen.contains(tag)) {
            found.add(path);
            return;
        }
        if (tag instanceof CompoundTag c) for (String key : c.getAllKeys()) collect(c.get(key), path + "/" + key, seen, found);
        else for (Tag t : (CollectionTag<?>) tag) collect(t, path + "[]", seen, found);
    }
}
