package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import com.nishiyu.lunex.machine.frame.MainframeScanner;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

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

    // ==========================================
    // メインフレームの組み立てと、本物のアンロード（S-2）
    // ==========================================

    /**
     * 親機を {@code master} に置き、{@code parts}（親機からの位置 → ブロック）と、残りを埋めるフレームで直方体を作って組み立てる。
     * 端末の {@code /assemble} と同じ入口を通る。機能を直接入れない。
     *
     * @param min 直方体の小さい角（親機からの位置）
     * @param max 直方体の大きい角（親機からの位置）
     */
    static SimpleMachineBlockEntity assemble(GameTestHelper helper, BlockPos master, BlockPos min, BlockPos max, Map<BlockPos, Block> parts) {
        ServerLevel level = helper.getLevel();
        for (BlockPos p : BlockPos.betweenClosed(min, max)) {
            Block block = p.equals(BlockPos.ZERO) ? ModRegistries.SIMPLE_MACHINE.get() : parts.getOrDefault(p.immutable(), ModRegistries.MACHINE_FRAME.get());
            // 後から組み立ての入口で設定を入れられるよう、親機は先に置いてあればそのまま使う
            if (!level.getBlockState(master.offset(p)).is(block)) level.setBlockAndUpdate(master.offset(p), block.defaultBlockState());
        }
        SimpleMachineBlockEntity m = (SimpleMachineBlockEntity) level.getBlockEntity(master);
        helper.assertTrue(MainframeScanner.attemptFormMainframe(level, master, null), "組み立てられる: " + m.getCore().script().log());
        return m;
    }

    private static ChunkPos far;
    private static int farUsed;

    /**
     * ほかの試験から離れた、アンロードできるチャンク。試験の場所のチャンクは GameTest が読み込み続けるので、保存と読み込みを本物で確かめるときに使う。
     * 読み込み中のチャンクから 13 以内にあると、使えなくなってもメモリに残り続ける（{@code ChunkLevel.MAX_LEVEL}）。間隔を空けて、互いに影響させない。
     */
    static ChunkPos farChunk(GameTestHelper helper) {
        if (far == null) {
            ChunkPos here = new ChunkPos(helper.absolutePos(BlockPos.ZERO));
            far = new ChunkPos(here.x + 200, here.z);
        }
        return new ChunkPos(far.x + 40 * farUsed++, far.z);
    }

    static LevelChunk loaded(ServerLevel level, ChunkPos pos) {
        return level.getChunkSource().getChunkNow(pos.x, pos.z);
    }

    /** ワールドの自動保存と同じように、変更の印のあるチャンクを書いて印を消す（{@code /save-all} と同じ）。 */
    static void saveChunks(ServerLevel level) {
        level.getChunkSource().save(true);
    }

    /**
     * この試験だけのワークスペースの名前。試験が終わったら（失敗しても）フォルダーごと消す。ワークスペースは、いつもここで作る
     * （残ったものがあれば、{@code gradle/test-counts.gradle} が失敗にする）。
     */
    static String workspace(GameTestHelper helper, String prefix) {
        String ws = prefix + UUID.randomUUID().toString().substring(0, 8);
        helper.testInfo.addListener(new GameTestListener() {
            @Override
            public void testStructureLoaded(GameTestInfo info) {
            }

            @Override
            public void testPassed(GameTestInfo info, GameTestRunner runner) {
                delete(ws);
            }

            @Override
            public void testFailed(GameTestInfo info, GameTestRunner runner) {
                delete(ws);
            }

            @Override
            public void testAddedForRerun(GameTestInfo old, GameTestInfo next, GameTestRunner runner) {
            }
        });
        return ws;
    }

    private static void delete(String ws) {
        Path dir = WorkspaceManager.getBaseDir().resolve(ws);
        if (!Files.isDirectory(dir)) return;
        try (var files = Files.walk(dir)) {
            files.sorted(Comparator.reverseOrder()).forEach(f -> {
                f.toFile().setWritable(true); // 書けないファイルを試す試験がある。Windows では、そのままでは消せない
                f.toFile().delete();
            });
        } catch (IOException e) {
            Lunex.LOGGER.warn("試験のワークスペース {} を消せませんでした", ws, e);
        }
    }
}
