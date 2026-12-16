package com.nishiyu.lunex.bio.entity.goals;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * 複数 tick に分割して進めるブロック探索（PB-4）。
 * <p>
 * 探索範囲をチャンクセクション単位に分け、対象ブロックを含まないセクションはパレットの判定（{@link LevelChunkSection#maybeHas}）で
 * 中身を見ずに飛ばす。1 回の {@link #step} で調べるブロック数は {@code budget} までで、読み込まれていないチャンクには触れない
 * （探索でチャンクを読み込ませない）。結果は距離の近い順で返し、視線判定は呼び出し側が候補を決めたあとに行う。
 */
public final class BlockSearch {

    /** 探索半径の上限（旧実装は 32 で、最大約 27 万ブロックを 1 tick で走査していた）。 */
    public static final int MAX_RADIUS = 16;
    /** 1 回の {@link #step} で走査するブロック数の上限。 */
    public static final int BLOCKS_PER_STEP = 4096;
    /** 保持する一致位置の上限（近い順に残す）。 */
    private static final int MAX_RESULTS = 64;

    private final BlockPos center;
    private final int minX, minY, minZ, maxX, maxY, maxZ;
    private final Predicate<BlockState> match;
    private final List<SectionPos> sections = new ArrayList<>();
    private final List<BlockPos> found = new ArrayList<>();
    private int nextSection = 0;
    private int scannedBlocks = 0;
    private int skippedSections = 0;

    private BlockSearch(BlockPos center, int radius, int verticalRadius, Predicate<BlockState> match) {
        int r = Math.max(0, Math.min(radius, MAX_RADIUS));
        int v = Math.max(0, Math.min(verticalRadius, MAX_RADIUS));
        this.center = center.immutable();
        this.match = match;
        this.minX = center.getX() - r;
        this.maxX = center.getX() + r;
        this.minY = center.getY() - v;
        this.maxY = center.getY() + v;
        this.minZ = center.getZ() - r;
        this.maxZ = center.getZ() + r;
        for (int sx = SectionPos.blockToSectionCoord(minX); sx <= SectionPos.blockToSectionCoord(maxX); sx++) {
            for (int sz = SectionPos.blockToSectionCoord(minZ); sz <= SectionPos.blockToSectionCoord(maxZ); sz++) {
                for (int sy = SectionPos.blockToSectionCoord(minY); sy <= SectionPos.blockToSectionCoord(maxY); sy++) {
                    sections.add(SectionPos.of(sx, sy, sz));
                }
            }
        }
        // 中心に近いセクションから調べる（早期に見つかった候補が近いものになるように）
        SectionPos c = SectionPos.of(center);
        sections.sort(Comparator.comparingInt(s -> Math.abs(s.x() - c.x()) + Math.abs(s.y() - c.y()) + Math.abs(s.z() - c.z())));
    }

    public static BlockSearch forBlock(BlockPos center, int radius, int verticalRadius, Block block) {
        return new BlockSearch(center, radius, verticalRadius, s -> s.is(block));
    }

    public static BlockSearch matching(BlockPos center, int radius, int verticalRadius, Predicate<BlockState> match) {
        return new BlockSearch(center, radius, verticalRadius, match);
    }

    public BlockPos center() {
        return center;
    }

    public boolean isDone() {
        return nextSection >= sections.size();
    }

    /** 探索を進める。終わったら true。 */
    public boolean step(Level level, int budget) {
        int spent = 0;
        while (!isDone() && spent < budget) {
            spent += scanSection(level, sections.get(nextSection++));
        }
        return isDone();
    }

    /** 最後まで探索する（テスト・単発用途）。 */
    public BlockSearch runToCompletion(Level level) {
        while (!step(level, Integer.MAX_VALUE)) {
        }
        return this;
    }

    /** 見つかった位置（中心から近い順）。 */
    public List<BlockPos> results() {
        return List.copyOf(found);
    }

    public boolean foundAny() {
        return !found.isEmpty();
    }

    public int scannedBlocks() {
        return scannedBlocks;
    }

    public int skippedSections() {
        return skippedSections;
    }

    private int scanSection(Level level, SectionPos sp) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(sp.x(), sp.z());
        if (chunk == null) {
            skippedSections++;
            return 1;
        }
        int index = level.getSectionIndexFromSectionY(sp.y());
        if (index < 0 || index >= chunk.getSectionsCount()) {
            skippedSections++;
            return 1;
        }
        LevelChunkSection section = chunk.getSection(index);
        if (section.hasOnlyAir() || !section.maybeHas(match)) {
            skippedSections++;
            return 1;
        }
        int x0 = Math.max(minX, sp.minBlockX()), x1 = Math.min(maxX, sp.maxBlockX());
        int y0 = Math.max(minY, sp.minBlockY()), y1 = Math.min(maxY, sp.maxBlockY());
        int z0 = Math.max(minZ, sp.minBlockZ()), z1 = Math.min(maxZ, sp.maxBlockZ());
        int count = 0;
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    count++;
                    if (match.test(section.getBlockState(x & 15, y & 15, z & 15))) addFound(new BlockPos(x, y, z));
                }
            }
        }
        scannedBlocks += count;
        return Math.max(count, 1);
    }

    private void addFound(BlockPos pos) {
        double d = pos.distSqr(center);
        int i = found.size();
        while (i > 0 && found.get(i - 1).distSqr(center) > d) i--;
        if (i >= MAX_RESULTS) return;
        found.add(i, pos);
        if (found.size() > MAX_RESULTS) found.remove(found.size() - 1);
    }
}
