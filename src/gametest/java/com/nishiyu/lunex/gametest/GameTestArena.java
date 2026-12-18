package com.nishiyu.lunex.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;

import java.util.HashSet;
import java.util.Set;

/**
 * テンプレート（7×7）より広い床が要るテスト用の場所。GameTest はテンプレートのチャンクしか読み込み続けないため、
 * 外側のチャンクも強制読み込みする（しないと外側のモブは tick しない）。専用のバッチで単独に走らせるテストだけが使う。
 */
final class GameTestArena {

    private GameTestArena() {
    }

    /** {@code size}×{@code size} の石の床（相対 y=1）と高さ {@code wall} のバリアの壁。 */
    static void build(GameTestHelper helper, int size, int wall) {
        for (int x = -1; x <= size; x++) {
            for (int z = -1; z <= size; z++) {
                boolean edge = x < 0 || z < 0 || x == size || z == size;
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
                for (int y = 2; y < 2 + wall; y++) helper.setBlock(new BlockPos(x, y, z), edge ? Blocks.BARRIER : Blocks.AIR);
            }
        }
        for (ChunkPos c : chunks(helper, size)) helper.getLevel().setChunkForced(c.x, c.z, true);
    }

    /** 床と壁を空気に戻し、強制読み込みを外す（テンプレートの中は GameTest が片付ける）。 */
    static void clear(GameTestHelper helper, int size, int wall) {
        for (int x = -1; x <= size; x++) {
            for (int z = -1; z <= size; z++) {
                if (x >= 0 && x < 7 && z >= 0 && z < 7) continue;
                for (int y = 1; y < 2 + wall; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
        }
        ServerLevel level = helper.getLevel();
        ChunkPos inside = new ChunkPos(helper.absolutePos(new BlockPos(3, 1, 3)));
        for (ChunkPos c : chunks(helper, size)) {
            if (!c.equals(inside)) level.setChunkForced(c.x, c.z, false);
        }
    }

    private static Set<ChunkPos> chunks(GameTestHelper helper, int size) {
        Set<ChunkPos> out = new HashSet<>();
        for (int x = -1; x <= size + 16; x += 16) {
            for (int z = -1; z <= size + 16; z += 16) {
                out.add(new ChunkPos(helper.absolutePos(new BlockPos(Math.min(x, size), 1, Math.min(z, size)))));
            }
        }
        return out;
    }
}
