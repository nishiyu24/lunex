package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.ticks.ScheduledTick;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** 枠の中の構造（ブロックの状態・BE の NBT・予約された tick）。しまう、消す、戻す（C5）。どれも、枠の全体にも、チャンクごとに分けた分にも使う。 */
public final class StructureSnapshot {

    /** 隣に知らせない・物を落とさない・動かしている扱い（Create のベルトは、動かしている間は列を壊さない）。 */
    static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_MOVE_BY_PISTON;

    private StructureSnapshot() {
    }

    // ==========================================
    // 控える
    // ==========================================

    static CompoundTag take(ServerLevel level, CompressRegion region) {
        HolderLookup.Provider reg = level.registryAccess();
        CompoundTag out = new CompoundTag();
        ListTag palette = new ListTag(), entities = new ListTag();
        Map<BlockState, Integer> ids = new HashMap<>();
        int[] cells = new int[region.cells()];
        for (int i = 0; i < cells.length; i++) {
            BlockPos p = region.at(i);
            BlockState s = level.getBlockState(p);
            cells[i] = ids.computeIfAbsent(s, x -> {
                palette.add(NbtUtils.writeBlockState(x));
                return palette.size() - 1;
            });
            BlockEntity be = s.hasBlockEntity() ? level.getBlockEntity(p) : null;
            if (be == null) continue;
            CompoundTag e = new CompoundTag();
            e.putInt("Cell", i);
            e.put("Nbt", be.saveWithFullMetadata(reg).copy()); // 使っている最中のデータを、そのまま渡す BE がある（Lunex の Probe など）
            entities.add(e);
        }
        out.putInt("Version", 1);
        out.putString("Dimension", level.dimension().location().toString());
        region.save(out);
        out.put("Palette", palette);
        out.putIntArray("Cells", cells);
        out.put("BlockEntities", entities);
        long now = level.getGameTime();
        ListTag blockTicks = new ListTag(), fluidTicks = new ListTag();
        for (ChunkPos c : region.chunks(0)) {
            ChunkAccess.TicksToSave ticks = level.getChunk(c.x, c.z).getTicksForSerialization();
            addTicks(blockTicks, ticks.blocks().save(now, (Block b) -> BuiltInRegistries.BLOCK.getKey(b).toString()), region);
            addTicks(fluidTicks, ticks.fluids().save(now, (Fluid f) -> BuiltInRegistries.FLUID.getKey(f).toString()), region);
        }
        out.put("BlockTicks", blockTicks);
        out.put("FluidTicks", fluidTicks);
        return out;
    }

    private static void addTicks(ListTag to, Tag saved, CompressRegion region) {
        for (Tag t : (ListTag) saved) {
            CompoundTag c = (CompoundTag) t;
            if (region.contains(new BlockPos(c.getInt("x"), c.getInt("y"), c.getInt("z")))) to.add(c);
        }
    }

    /** 見た目だけ（中身の NBT を含まない）。BE の描画に要る分は、いつもクライアントへ送っている {@code getUpdateTag} だけを足す。 */
    static CompoundTag look(ServerLevel level, CompressRegion region, CompoundTag snapshot) {
        CompoundTag out = new CompoundTag();
        out.putLong("Origin", region.origin().asLong()); // BE の NBT には、親の絶対の座標が入っていることがある
        out.put("Palette", snapshot.getList("Palette", Tag.TAG_COMPOUND));
        out.putIntArray("Cells", snapshot.getIntArray("Cells"));
        ListTag entities = new ListTag();
        for (Tag t : snapshot.getList("BlockEntities", Tag.TAG_COMPOUND)) {
            int cell = ((CompoundTag) t).getInt("Cell");
            BlockEntity be = level.getBlockEntity(region.at(cell));
            if (be == null || be instanceof ComputerBlockEntity) continue; // 端末の文は、見た目ではない
            CompoundTag e = new CompoundTag();
            e.putInt("Cell", cell);
            e.put("Nbt", be.getUpdateTag(level.registryAccess()).copy());
            entities.add(e);
        }
        out.put("BlockEntities", entities);
        return out;
    }

    /** 控えた構造の中のコンピューターの中身を、{@code now} に入れ替える。 */
    static void setComputer(CompoundTag saved, CompoundTag now) {
        for (Tag t : saved.getList("BlockEntities", Tag.TAG_COMPOUND)) {
            CompoundTag e = (CompoundTag) t, old = e.getCompound("Nbt");
            ResourceLocation id = ResourceLocation.tryParse(old.getString("id"));
            if (id == null || BuiltInRegistries.BLOCK_ENTITY_TYPE.get(id) != ModRegistries.COMPUTER_BE.get()) continue; // 前の版の ID でしまった物もある
            CompoundTag next = now.copy();
            for (String key : new String[]{"id", "x", "y", "z"}) next.put(key, old.get(key));
            e.put("Nbt", next);
        }
    }

    // ==========================================
    // 消す・戻す
    // ==========================================

    /** 物を落とさずに、枠の中を空にする。 */
    static void clear(ServerLevel level, CompressRegion region) {
        // 動いている構造物は、動かしている側が消えるときに、ブロックに戻ることがある
        for (int pass = 0; pass < 3; pass++) {
            List<BlockPos> cells = new ArrayList<>();
            region.forEach(p -> {
                if (!level.getBlockState(p).isAir()) cells.add(p.immutable());
            });
            if (cells.isEmpty()) break;
            // 先に BE を外す。ブロックが消えるときに、BE の中身を落とす MOD が多い
            for (BlockPos p : cells) level.removeBlockEntity(p);
            for (BlockPos p : cells) level.setBlock(p, Blocks.AIR.defaultBlockState(), QUIET);
        }
        level.getBlockTicks().clearArea(region.bounds());
        level.getFluidTicks().clearArea(region.bounds());
    }

    /** 控えた構造を、同じ場所に戻す。枠は空けておく。分けて控えた物は、まとめて渡す（ブロックがすべて並んでから、中身を入れる）。 */
    static void restore(ServerLevel level, List<CompoundTag> parts) {
        for (CompoundTag saved : parts) placeBlocks(level, CompressRegion.load(saved), saved);
        for (CompoundTag saved : parts) fill(level, CompressRegion.load(saved), saved);
    }

    private static void placeBlocks(ServerLevel level, CompressRegion region, CompoundTag saved) {
        HolderGetter<Block> blocks = level.holderLookup(Registries.BLOCK);
        List<BlockState> palette = palette(saved, blocks);
        int[] cells = saved.getIntArray("Cells");
        for (int i = 0; i < cells.length; i++) {
            BlockState s = palette.get(cells[i]);
            if (!s.isAir()) level.setBlock(region.at(i), s, QUIET);
        }
    }

    private static void fill(ServerLevel level, CompressRegion region, CompoundTag saved) {
        for (Tag t : saved.getList("BlockEntities", Tag.TAG_COMPOUND)) {
            CompoundTag e = (CompoundTag) t;
            BlockPos p = region.at(e.getInt("Cell"));
            BlockEntity be = level.getBlockEntity(p);
            if (be == null) continue;
            be.loadWithComponents(e.getCompound("Nbt"), level.registryAccess());
            be.setChanged();
            BlockState s = level.getBlockState(p);
            level.sendBlockUpdated(p, s, s, Block.UPDATE_CLIENTS);
        }
        long now = level.getGameTime();
        schedule(saved.getList("BlockTicks", Tag.TAG_COMPOUND), id -> BuiltInRegistries.BLOCK.getOptional(ResourceLocation.tryParse(id)),
                now, level, t -> level.getBlockTicks().schedule(t));
        schedule(saved.getList("FluidTicks", Tag.TAG_COMPOUND), id -> BuiltInRegistries.FLUID.getOptional(ResourceLocation.tryParse(id)),
                now, level, t -> level.getFluidTicks().schedule(t));
    }

    private static <T> void schedule(ListTag list, Function<String, java.util.Optional<T>> parser, long now, ServerLevel level, java.util.function.Consumer<ScheduledTick<T>> to) {
        for (Tag t : list) {
            net.minecraft.world.ticks.SavedTick.loadTick((CompoundTag) t, parser).ifPresent(s -> to.accept(s.unpack(now, level.nextSubTickCount())));
        }
    }

    public static List<BlockState> palette(CompoundTag saved, HolderGetter<Block> blocks) {
        List<BlockState> out = new ArrayList<>();
        for (Tag t : saved.getList("Palette", Tag.TAG_COMPOUND)) out.add(NbtUtils.readBlockState(blocks, (CompoundTag) t));
        return out;
    }

    /** 知らない ID があるか（MOD を抜いたとき）。戻すと、そのブロックが消える。 */
    static boolean unknown(CompoundTag saved) {
        for (Tag t : saved.getList("Palette", Tag.TAG_COMPOUND)) {
            if (BuiltInRegistries.BLOCK.getOptional(ResourceLocation.tryParse(((CompoundTag) t).getString("Name"))).isEmpty()) return true;
        }
        return false;
    }

    // ==========================================
    // ファイル
    // ==========================================

    /** ワールドの、圧縮のデータのフォルダー（元の構造は {@code structures}、見た目は {@code looks}）。 */
    static Path folder(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("lunex_compress");
    }

    private static Path file(ServerLevel level, UUID id, String suffix) {
        return folder(level.getServer()).resolve("structures").resolve(id + suffix);
    }

    /** 別の名前で書いてから、置き換える。途中で落ちても、半端なファイルが残らない。 */
    static void replace(Path to, byte[] bytes) throws IOException {
        Path temp = to.resolveSibling(to.getFileName() + ".tmp");
        Files.createDirectories(to.getParent());
        Files.write(temp, bytes);
        try {
            Files.move(temp, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** 書いて、読み直して、同じ内容かを確かめる。違えば例外（まだ何も消していない）。 */
    static void write(ServerLevel level, UUID id, CompoundTag snapshot) throws IOException {
        Path to = file(level, id, ".nbt");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(snapshot, bytes);
        replace(to, bytes.toByteArray());
        if (!snapshot.equals(NbtIo.readCompressed(to, NbtAccounter.unlimitedHeap()))) throw new IOException("read back different contents: " + to);
    }

    static CompoundTag read(ServerLevel level, UUID id) throws IOException {
        return NbtIo.readCompressed(file(level, id, ".nbt"), NbtAccounter.unlimitedHeap());
    }

    static boolean exists(ServerLevel level, UUID id) {
        return Files.exists(file(level, id, ".nbt"));
    }

    /** 二度戻せないようにする。中身は、管理者が見つけられるように残しておく。 */
    static void markUsed(ServerLevel level, UUID id) throws IOException {
        Files.move(file(level, id, ".nbt"), file(level, id, ".used.nbt"), StandardCopyOption.REPLACE_EXISTING);
    }
}
