package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PL-2 の単価の計測（{@code LUNEX_BENCH=true} のときだけ動く。CI の合否には使わない）。
 * 1 命令あたりの時間と、保存データの大きさを出力する。
 */
@EnabledIfEnvironmentVariable(named = "LUNEX_BENCH", matches = "true")
class ScriptBenchTest {

    private static final String LOOP = """
            public class Program : ComputerScript {
                public override void Main() {
                    int sum = 0;
                    for (int i = 0; i < 2000000; i++) {
                        sum = (sum + i * 3) % 1000003;
                    }
                    Console.WriteLine(sum);
                }
            }
            """;

    private static final String CLOSURES = """
            public class Program : ComputerScript {
                public override void Main() {
                    int[] xs = [];
                    for (int i = 0; i < 2000; i++) {
                        xs.Add(i);
                    }
                    int total = 0;
                    for (int round = 0; round < 100; round++) {
                        total += xs.ConvertAll(x => x * 2).FindAll(x => x % 3 == 0).Length;
                    }
                    Console.WriteLine(total);
                }
            }
            """;

    @Test
    void instructionCost() {
        measure("loop", LOOP);
        measure("closures", CLOSURES);
    }

    private static void measure(String name, String src) {
        for (int warm = 0; warm < 3; warm++) run(src);
        long best = Long.MAX_VALUE;
        long instructions = 0;
        for (int i = 0; i < 5; i++) {
            long[] r = run(src);
            best = Math.min(best, r[0]);
            instructions = r[1];
        }
        System.out.printf("[bench] %s: %d instructions, %.1f ms, %.1f ns/instruction%n",
                name, instructions, best / 1e6, (double) best / instructions);
    }

    /** [経過 ns, 命令数]。 */
    private static long[] run(String src) {
        Limits limits = Limits.DEFAULT;
        ScriptRunner r = ScriptRunner.start(src, limits);
        long used = 0;
        long t0 = System.nanoTime();
        while (r.inst.liveTasks() > 0) {
            r.scheduler.tick();
            used += r.scheduler.lastUsed();
        }
        long t1 = System.nanoTime();
        assertEquals(1, r.logs.size());
        assertEquals(List.of(), r.reported);
        return new long[]{t1 - t0, used};
    }

    @Test
    void snapshotSize() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override async Task Main() {
                        var m = new Dictionary<string, int>();
                        for (int i = 0; i < 1000; i++) {
                            m.set($"key{i}", i);
                        }
                        async Task Sleep(int n) {
                            await Wait(n);
                        }
                        for (int i = 0; i < 50; i++) {
                            Sleep(100 + i);
                        }
                        await Wait(1000);
                    }
                }
                """, Limits.DEFAULT);
        r.ticks(10);
        assertEquals(List.of(), r.reported);
        assertEquals(51, r.inst.liveTasks());
        long t0 = System.nanoTime();
        byte[] data = r.inst.save();
        long t1 = System.nanoTime();
        ScriptInstance.restore(r.program, r.natives, r, r.limits, data);
        long t2 = System.nanoTime();
        System.out.printf("[bench] snapshot: %d bytes, %d tasks, save %.2f ms, restore %.2f ms%n",
                data.length, r.inst.liveTasks(), (t1 - t0) / 1e6, (t2 - t1) / 1e6);
    }
}
