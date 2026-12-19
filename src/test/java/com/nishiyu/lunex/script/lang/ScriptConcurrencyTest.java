package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.run.HostOp;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.run.ScriptScheduler;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PL-2: 他のスレッド（仮想スレッド）との境界。
 *
 * <p>実行の規則: 1 個体を進めるのは所有スレッドだけ。他のスレッドから呼んでよいのは {@link ScriptInstance#dispatch} と
 * {@link HostOp} の完了（{@link ScriptInstance#completeHostOp} を含む）だけで、どちらも次の tick に受付順で反映する。
 * 個体どうしは命令列と登録した関数を共有するので、別々のスレッドが別々の個体を同時に進めてもよい。
 */
class ScriptConcurrencyTest {

    private static final String COUNTER = """
            public class Program : MachineScript {
                public override void Main() {
                    int total = 0;
                    int seen = 0;
                    on("ping", n => {
                        total += n;
                        seen++;
                        Console.WriteLine($"{seen} {total}");
                    });
                }
            }
            """;

    /** 多数の仮想スレッドから同時にイベントを送っても、受け付けたものはちょうど 1 回ずつ処理される。 */
    @RepeatedTest(5)
    void eventsFromManyVirtualThreadsAreEachHandledOnce() throws Exception {
        int producers = 32;
        int perProducer = 200;
        ScriptRunner r = ScriptRunner.start(COUNTER, Limits.DEFAULT.withMaxQueuedEvents(100_000).withMaxTasks(100_000));
        r.ticks(1);
        AtomicInteger accepted = new AtomicInteger();
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int p = 0; p < producers; p++) {
                futures.add(pool.submit(() -> {
                    go.await();
                    for (int i = 0; i < perProducer; i++) {
                        if (r.inst.dispatch("ping", 1)) accepted.incrementAndGet();
                        if (i % 16 == 0) Thread.yield();
                    }
                    return null;
                }));
            }
            go.countDown();
            // 送っている間も所有スレッドは tick を進める
            while (futures.stream().anyMatch(f -> !f.isDone())) r.ticks(1);
            for (Future<?> f : futures) f.get();
        }
        // 6400 個のハンドラーは個体の予算で数 tick に分かれて動く
        for (int i = 0; i < 1_000 && (r.inst.hasPendingIntake() || r.inst.hasReadyTasks()); i++) r.ticks(1);
        int expected = producers * perProducer;
        assertEquals(expected, accepted.get(), "受け付けた数");
        assertEquals(List.of(), r.reported);
        assertEquals(expected, r.logs.size(), "処理した数");
        // 出力の順は中断点（console.log の呼び出しの手前）で前後しうるが、各ハンドラーは 1 回ずつ動き、数え漏れもない
        java.util.Set<String> lines = new java.util.HashSet<>(r.logs);
        assertEquals(expected, lines.size(), "同じ値が 2 回出ない");
        for (int i = 1; i <= expected; i++) assertTrue(lines.contains(i + " " + i), "欠けた値: " + i);
    }

    /** 待ち行列の上限を超えた分は他のスレッドで誤りを通知せず、所有スレッドがまとめて通知する。受け付けた数は上限を超えない。 */
    @RepeatedTest(5)
    void queueLimitHoldsUnderContention() throws Exception {
        int limit = 50;
        ScriptRunner r = ScriptRunner.start(COUNTER, Limits.DEFAULT.withMaxQueuedEvents(limit));
        r.ticks(1);
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int p = 0; p < 16; p++) {
                pool.submit(() -> {
                    go.await();
                    for (int i = 0; i < 20; i++) {
                        if (r.inst.dispatch("ping", 1)) accepted.incrementAndGet();
                        else rejected.incrementAndGet();
                    }
                    return null;
                });
            }
            go.countDown();
        }
        assertTrue(accepted.get() <= limit, "受け付けた数: " + accepted.get());
        assertEquals(320, accepted.get() + rejected.get());
        assertEquals(List.of(), r.reported, "他のスレッドでは通知しない");
        r.ticks(1);
        assertEquals(accepted.get(), r.logs.size());
        assertEquals(List.of("EVENT_QUEUE_FULL"), r.reported.stream().map(e -> e.code().name()).toList(), "まとめて 1 回");
        assertEquals(String.valueOf(rejected.get()), r.reported.get(0).args().get(2));
    }

    /** HTTP の完了が仮想スレッドから（重複も含めて）届いても、各タスクはちょうど 1 回再開する。 */
    @RepeatedTest(5)
    void hostCompletionsFromVirtualThreadsResumeEachTaskOnce() throws Exception {
        int requests = 100;
        ScriptRunner r = ScriptRunner.start("""
                public class Program : MachineScript {
                    public override async Task Main() {
                        async Task<int> Fetch(int i) {
                            var res = await http.get($"https://example.com/{i}");
                            return res.status;
                        }
                        var tasks = new Dictionary<int, Task<int>>();
                        for (int i = 0; i < %d; i++) {
                            tasks[i] = Fetch(i);
                        }
                        int sum = 0;
                        foreach (var t in tasks.Values) {
                            sum += await t;
                        }
                        Console.WriteLine($"sum {sum}");
                    }
                }
                """.formatted(requests), Limits.DEFAULT.withMaxTasks(1_000));
        r.ticks(1);
        assertEquals(requests, r.httpOps.size());
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (HostOp op : r.httpOps) {
                // 同じ処理へ 2 回完了を送る（2 回目は捨てられる）
                for (int k = 0; k < 2; k++) pool.submit(() -> op.complete(ScriptRunner.response(true, 1, "", "")));
            }
            while (r.inst.pendingHostOps() > 0 || r.inst.hasPendingIntake()) r.ticks(1);
        }
        for (int i = 0; i < 5 && r.inst.liveTasks() > 0; i++) r.ticks(1);
        assertEquals(List.of(), r.reported);
        assertEquals(List.of("sum " + requests), r.logs);
        r.ticks(2);
        assertEquals(requests, r.inst.duplicateCompletions());
    }

    /** 命令列と登録した関数を共有する別々の個体を、別々の仮想スレッドで同時に進めても、1 スレッドで動かしたときと同じ結果になる。 */
    @Test
    void instancesOnSeparateVirtualThreadsDoNotInterfere() throws Exception {
        String src = """
                public class Program : MachineScript {
                    public override async Task Main() {
                        var m = new Dictionary<string, int>();
                        int x = 1;
                        for (int round = 0; round < 200; round++) {
                            for (int i = 0; i < 50; i++) {
                                x = (x * 1103515245 + 12345) % 2147483647;
                                m[$"k{i}"] = x;
                            }
                            if (round % 20 == 0) {
                                await wait(1);
                            }
                        }
                        Console.WriteLine($"{x} {m.Count} {Json.Stringify(m.Keys.ToList().GetRange(0, 2))}");
                    }
                }
                """;
        ScriptRunner base = new ScriptRunner(Limits.DEFAULT);
        CompiledProgram program = ScriptRunner.compile(src);
        String expected = runAlone(base, program);
        int n = 64;
        List<ScriptRunner> runners = new ArrayList<>();
        for (int i = 0; i < n; i++) runners.add(new ScriptRunner(Limits.DEFAULT));
        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (ScriptRunner r : runners) {
                // 各個体は自分のスレッドだけが進める（ScriptScheduler も個体ごと）
                results.add(pool.submit(() -> {
                    go.await();
                    return runAlone(r, program);
                }));
            }
            go.countDown();
            for (Future<String> f : results) assertEquals(expected, f.get());
        }
    }

    private static String runAlone(ScriptRunner r, CompiledProgram program) {
        r.program = program;
        r.inst = ScriptInstance.create(program, r.natives, r, r.limits);
        r.inst.start();
        ScriptScheduler s = new ScriptScheduler(r.limits);
        s.add(r.inst);
        for (int i = 0; i < 1_000 && r.inst.liveTasks() > 0; i++) s.tick();
        assertEquals(List.of(), r.reported);
        assertEquals(1, r.logs.size());
        return r.logs.get(0);
    }
}
