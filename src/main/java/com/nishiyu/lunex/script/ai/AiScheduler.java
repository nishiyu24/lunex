package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.Config;
import com.nishiyu.lunex.script.lang.run.Limits;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * サーバーの tick ごとの共有 AI の 3 区間（PE-5。主スレッドだけが触る）。
 * <ol>
 *   <li>前（主スレッド）: 全個体の {@link MobAi#gather}（ワールドを読んで個体に渡す）</li>
 *   <li>並列（{@link AiRunner}）: 仕事のある個体のスクリプトを、固定数のワーカーと主スレッドで動かす。ワールドは触らない</li>
 *   <li>後（主スレッド）: 全個体の {@link MobAi#publish}（木・条件・行動を BT へ渡す）</li>
 * </ol>
 * すべてのワールドの tick（{@link ServerTickEvent.Post}）の後に行うので、結果は次の tick の木の評価で使う（約 1 tick 遅れる）。
 * 予算が足りずに動かせなかった個体は、次の tick に先頭から動かす。
 */
public final class AiScheduler {

    private static final Set<MobAi> ACTIVE = new LinkedHashSet<>();
    private static final List<AiAgent> DEFERRED = new ArrayList<>();
    @Nullable
    private static AiRunner runner;
    private static long tick;
    @Nullable
    private static volatile AiRunner.Result last;
    private static long passes;

    private AiScheduler() {
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent e) -> start());
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> stop());
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> tick());
    }

    static void register(MobAi ai) {
        ACTIVE.add(ai);
    }

    static void unregister(MobAi ai) {
        ACTIVE.remove(ai);
        if (ai.agent() != null) DEFERRED.remove(ai.agent());
    }

    /** 直前の並列の区間の結果（計測・テスト用。まだなければ null）。 */
    @Nullable
    public static AiRunner.Result lastResult() {
        return last;
    }

    /** AI を載せて区間に加わっている個体の数。 */
    public static int activeCount() {
        return ACTIVE.size();
    }

    /** 並列の区間を動かした回数（仕事がなかった tick は数えない）。 */
    public static long passes() {
        return passes;
    }

    /** 同時に動かす数（主スレッドを含む）。 */
    public static int threads() {
        return runner == null ? 0 : runner.threads();
    }

    private static int configuredThreads() {
        try {
            int n = Config.AI_WORKER_THREADS.get();
            return n <= 0 ? AiRunner.defaultThreads() : n;
        } catch (IllegalStateException e) {
            return AiRunner.defaultThreads();
        }
    }

    private static void start() {
        stop();
        runner = new AiRunner(configuredThreads());
        Lunex.LOGGER.info("[BioMob AI] 共有 AI を {} スレッド（主スレッドを含む）で動かします", runner.threads());
    }

    private static void stop() {
        if (runner != null) runner.close();
        runner = null;
        ACTIVE.clear();
        DEFERRED.clear();
        last = null;
    }

    private static void tick() {
        if (ACTIVE.isEmpty()) return;
        if (runner == null) runner = new AiRunner(configuredThreads());
        tick++;
        boolean metrics = com.nishiyu.lunex.bio.entity.bt.BrainMetrics.on;
        long t0 = metrics ? System.nanoTime() : 0;
        List<MobAi> all = List.copyOf(ACTIVE);
        List<AiAgent> work = new ArrayList<>();
        Set<AiAgent> seen = new java.util.HashSet<>();
        List<AiAgent> gathered = new ArrayList<>();
        for (MobAi ai : all) {
            AiAgent a = ai.gather(tick);
            if (a != null) gathered.add(a);
        }
        // 前回動かせなかった個体を先に
        Set<AiAgent> busy = new java.util.HashSet<>(gathered);
        for (AiAgent a : DEFERRED) if (busy.contains(a) && seen.add(a)) work.add(a);
        for (AiAgent a : gathered) if (seen.add(a)) work.add(a);
        DEFERRED.clear();
        long t1 = metrics ? System.nanoTime() : 0;
        AiRunner.Result r = null;
        if (!work.isEmpty()) {
            r = runner.run(work, Limits.DEFAULT);
            DEFERRED.addAll(r.deferred());
            last = r;
            passes++;
        }
        long t2 = metrics ? System.nanoTime() : 0;
        for (MobAi ai : all) ai.publish();
        if (metrics) {
            long t3 = System.nanoTime();
            com.nishiyu.lunex.bio.entity.bt.BrainMetrics.script((t1 - t0) + (t3 - t2), t2 - t1, r == null ? 0 : r.ran(), r == null ? 0 : r.instructions());
        }
    }
}
