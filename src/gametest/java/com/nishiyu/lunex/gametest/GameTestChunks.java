package com.nishiyu.lunex.gametest;

import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * 強制読み込みを頼まれたチャンクが使えるようになるまで、GameTest のサーバーを次の tick に進めない（S-5）。
 *
 * <p>GameTest のサーバーは tick の間に休まないので、900 tick が 0.25 秒ほどで過ぎる。チャンクの読み込みは裏のスレッドで実時間をかけて進む。
 * 待たずに進めると、混んだ機械では、試験の制限の tick 数が、モブやコンピューターが動き出す前に尽きる（裏の処理を遅くすると、6 件が失敗した）。
 *
 * <p>読み込みを頼んでいないチャンクは待たない。読み込まれていない所の動きを確かめる試験には影響しない。
 */
final class GameTestChunks {

    /** これだけ待っても使えないなら、待ち続けずに止める。 */
    private static final long LIMIT_NANOS = TimeUnit.SECONDS.toNanos(60);

    private GameTestChunks() {
    }

    static void install() {
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Pre e) -> {
            if (e.getServer() instanceof GameTestServer) waitForForcedChunks(e.getServer());
        });
    }

    private static void waitForForcedChunks(MinecraftServer server) {
        boolean entitiesPending = false;
        for (ServerLevel level : server.getAllLevels()) {
            for (long c : level.getForcedChunks().toLongArray()) {
                ChunkPos chunk = new ChunkPos(c);
                waitFor(level, chunk);
                entitiesPending |= !level.areEntitiesLoaded(c);
            }
        }
        // エンティティの読み込みは、tick の中でしか終わらない。止めずに、1 tick をゆっくり進める
        if (entitiesPending) LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
    }

    private static void waitFor(ServerLevel level, ChunkPos chunk) {
        long start = System.nanoTime();
        while (!level.isPositionEntityTicking(chunk.getWorldPosition())) {
            if (level.getChunkSource().pollTask()) continue;
            if (System.nanoTime() - start > LIMIT_NANOS) {
                throw new IllegalStateException("強制読み込みのチャンクが使えるようにならない: " + level.dimension().location() + " " + chunk);
            }
            LockSupport.parkNanos(TimeUnit.MICROSECONDS.toNanos(100));
        }
    }
}
