package com.nishiyu.lunex.common.util;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jetbrains.annotations.Nullable;

/**
 * 今すぐ使えるチャンクだけを見る（DESIGN_PLAN.md A §4.2 の 4）。読み込みを始めず、読み込みの途中なら終わるのを待たない。
 *
 * <p>{@code Level.isLoaded}・{@code hasChunkAt} は、読み込みの途中でも true を返す。その後の {@code getBlockEntity} は、主スレッドで読み込みを待つ。
 */
public final class LoadedChunks {

    private LoadedChunks() {
    }

    public static boolean isLoaded(Level level, int chunkX, int chunkZ) {
        return level.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
    }

    public static boolean isLoaded(Level level, BlockPos pos) {
        return isLoaded(level, pos.getX() >> 4, pos.getZ() >> 4);
    }

    /**
     * チャンクに「保存が要る」印を付ける。使えないチャンクには付けない。隣のブロックへは知らせない。
     *
     * <p>{@code Level.blockEntityChanged} は、呼ぶたびにチャンクを 1 tick 引き留める（{@code getChunk} がチケットを足す）。毎 tick 呼ぶと、いつまでもアンロードされない。
     */
    public static void markUnsaved(Level level, BlockPos pos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk != null) chunk.setUnsaved(true);
    }

    /** そこの BlockEntity。チャンクが使えなければ、ないときと同じ null。 */
    @Nullable
    public static BlockEntity blockEntity(Level level, BlockPos pos) {
        return isLoaded(level, pos) ? level.getBlockEntity(pos) : null;
    }
}
