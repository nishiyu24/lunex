package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.script.lang.run.Limits;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * AI のスクリプトを並列に動かす区間（PE-5。決定 LN の改訂。SCRIPT_LANGUAGE.md §5.5）。
 * <p>
 * 主スレッドが {@link #run} を呼ぶと、仕事のある個体（{@link AiAgent#work}）を固定数のワーカーと主スレッドで分けて動かし、
 * 全部終わるまで待つ。区間の間はワールドを触らない（スクリプトの関数はワールドを読まない）ので、主スレッドもワーカーとして働く。
 * 個体ごとのスレッドは持たない（スレッド数は個体数によらない）。個体どうしは命令列と関数の結び付けしか共有しないので、
 * どのワーカーがどの個体を動かしても結果は同じ（全体の予算を使い切らない限り）。
 * <p>
 * <b>予算</b>: 全体の予算（{@link Limits#tickBudget()}）から、個体を動かす前に個体の上限（{@link Limits#instanceBudget()}）を確保し、
 * 使わなかった分を返す。確保できなかった個体は動かさず、次の tick に先に回す（{@link Result#deferred()}）。
 */
public final class AiRunner implements AutoCloseable {

    /** これより少ない個体は主スレッドだけで動かす（受け渡しの費用の方が大きい）。 */
    public static final int MIN_PARALLEL = 8;

    /** 区間の結果。{@code deferred} は予算が足りず動かさなかった個体（次の区間で先に動かす）。 */
    public record Result(int ran, List<AiAgent> deferred, long instructions, long nanos, int threads) {
    }

    private final int threads;
    private final ForkJoinPool pool;

    /** @param threads 主スレッドを含めた同時に動かす数（1 なら主スレッドだけ） */
    public AiRunner(int threads) {
        this.threads = Math.max(1, threads);
        this.pool = this.threads <= 1 ? null : new ForkJoinPool(this.threads - 1, p -> {
            ForkJoinWorkerThread t = ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(p);
            t.setName("Lunex-AI-" + t.getPoolIndex());
            t.setDaemon(true);
            return t;
        }, null, false);
    }

    /** 既定のスレッド数（主スレッドを含めて、使えるコア数 − 1 で 1〜4）。 */
    public static int defaultThreads() {
        return Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1));
    }

    public int threads() {
        return threads;
    }

    /** 仕事のある個体を動かす（並び順に確保する。前回動かせなかった個体を先頭に置くこと）。 */
    public Result run(List<AiAgent> agents, Limits limits) {
        long t0 = System.nanoTime();
        int n = agents.size();
        if (n == 0) return new Result(0, List.of(), 0, 0, 0);
        AtomicLong remaining = new AtomicLong(limits.tickBudget());
        AtomicLong instructions = new AtomicLong();
        AtomicInteger ran = new AtomicInteger();
        boolean[] skipped = new boolean[n];
        AtomicInteger next = new AtomicInteger();
        Runnable worker = () -> {
            for (int i = next.getAndIncrement(); i < n; i = next.getAndIncrement()) {
                AiAgent a = agents.get(i);
                long reserve = limits.instanceBudget();
                if (remaining.addAndGet(-reserve) < 0) {
                    remaining.addAndGet(reserve);
                    skipped[i] = true;
                    continue;
                }
                long used;
                try {
                    used = a.work(reserve);
                } catch (Throwable t) {
                    a.crash(t);
                    used = 0;
                }
                remaining.addAndGet(reserve - used);
                instructions.addAndGet(used);
                ran.incrementAndGet();
            }
        };
        int used = 1;
        if (pool == null || n < MIN_PARALLEL) {
            worker.run();
        } else {
            used = Math.min(threads, n);
            List<Future<?>> futures = new ArrayList<>(used - 1);
            for (int k = 1; k < used; k++) futures.add(pool.submit(worker));
            worker.run();
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                } catch (java.util.concurrent.ExecutionException e) {
                    throw new IllegalStateException(e.getCause());
                }
            }
        }
        List<AiAgent> deferred = new ArrayList<>();
        for (int i = 0; i < n; i++) if (skipped[i]) deferred.add(agents.get(i));
        return new Result(ran.get(), deferred, instructions.get(), System.nanoTime() - t0, used);
    }

    @Override
    public void close() {
        if (pool != null) pool.shutdownNow();
    }
}
