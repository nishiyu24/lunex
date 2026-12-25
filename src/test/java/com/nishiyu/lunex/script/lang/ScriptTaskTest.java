package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.run.HostOp;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptHost;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.run.ScriptScheduler;
import com.nishiyu.lunex.script.lang.run.Snapshot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PL-2: タスク・予算・公平さ・保存と復元（DESIGN_PLAN.md B §5・§6、§10 の PL-2 の試験）。時刻とホストは偽物。
 */
class ScriptTaskTest {

    private static final Limits SMALL = Limits.DEFAULT.withTaskBudget(500).withInstanceBudget(2_000).withTickBudget(10_000);

    // ------------------------------------------------------------------
    // 予算と公平さ
    // ------------------------------------------------------------------

    @Test
    void infiniteLoopIsSuspendedAndOtherTasksStillRun() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override void Main() {
                        Ping += n => {
                            Console.WriteLine($"ping {n}");
                        };
                        while (true) {
                        }
                    }
                }
                """, SMALL);
        r.ticks(3);
        r.dispatch("Ping", 1);
        r.ticks(1);
        assertEquals(List.of("ping 1"), r.logs, "無限ループ中でもイベントのタスクは動く");
        assertEquals(List.of(), r.reported, "予算切れは誤りではない");
        assertTrue(r.scheduler.lastUsed() <= SMALL.instanceBudget());
        r.inst.stop();
        r.ticks(1);
        assertEquals(0, r.inst.liveTasks());
    }

    @Test
    void aNativeThatStopsItsOwnInstanceEndsTheRunSafely() {
        // コンピューターの machine.shutdown("self") のように、ホストの関数が自分の実行状態を止める（PL-6）
        ScriptRunner r = new ScriptRunner(SMALL);
        r.program = ScriptRunner.compile("""
                public class Program : ComputerScript {
                    public override void Main() {
                        Ping += n => {
                            echo("stop");
                            Console.WriteLine("after in handler");
                        };
                        for (int i = 0; i < 3; i++) {
                            Console.WriteLine($"loop {i}");
                        }
                    }
                }
                """);
        var natives = com.nishiyu.lunex.script.lang.run.Natives.standard(ScriptRunner.DECLS)
                .subscription(null, c -> {
                    c.subscribe(c.stringArg(0), c.arg(1));
                    return null;
                })
                .global("echo", c -> {
                    c.instance().stop();
                    return null;
                })
                .build();
        r.inst = ScriptInstance.create(r.program, natives, r, SMALL);
        r.inst.start();
        r.scheduler.add(r.inst);
        r.ticks(1);
        r.dispatch("Ping", 1);
        assertDoesNotThrow(() -> r.ticks(2));
        assertEquals(List.of("loop 0", "loop 1", "loop 2"), r.logs, "止めた後の文は動かない");
        assertTrue(r.inst.isStopped());
        assertEquals(0, r.inst.liveTasks());
        assertEquals(List.of(), r.reported, "止めるのは誤りではない");
    }

    @Test
    void oneInstanceCannotStarveAnother() {
        Limits limits = SMALL.withTickBudget(1_000).withInstanceBudget(800);
        ScriptRunner busy = ScriptRunner.start("public class Program : ComputerScript {\npublic override void Main() {\n    while (true) {\n    }\n}\n}\n", limits);
        ScriptRunner other = new ScriptRunner(limits);
        other.program = ScriptRunner.compile("""
                public class Program : ComputerScript {
                    public override async Task Main() {
                        for (int i = 0; i < 3; i++) {
                            Console.WriteLine($"tick {i}");
                            await Wait(1);
                        }
                    }
                }
                """);
        other.inst = ScriptInstance.create(other.program, other.natives, other, limits);
        other.inst.start();
        ScriptScheduler s = new ScriptScheduler(limits);
        s.add(busy.inst);
        s.add(other.inst);
        for (int i = 0; i < 8; i++) s.tick();
        assertEquals(List.of("tick 0", "tick 1", "tick 2"), other.logs, "全体の予算を使い切っても次の tick に回る");
        assertTrue(s.lastUsed() <= limits.tickBudget());
    }

    @Test
    void sharedVariablesInterleaveAtBudgetBoundaries() {
        // 2 つのタスクが同じ変数を数える。予算切れで交互に止まるが、1 命令の中では割り込まれない
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override async Task Main() {
                        int counter = 0;
                        async Task Count(string name) {
                            for (int i = 0; i < 300; i++) {
                                counter++;
                            }
                            Console.WriteLine($"{name} done");
                        }
                        var a = Count("a");
                        var b = Count("b");
                        await a;
                        await b;
                        Console.WriteLine($"counter {counter}");
                    }
                }
                """, Limits.DEFAULT.withTaskBudget(400));
        r.ticks(20);
        assertEquals(List.of(), r.reported);
        assertEquals("counter 600", r.logs.get(r.logs.size() - 1));
        assertEquals(List.of("a done", "b done", "counter 600"), r.logs);
    }

    @Test
    void asyncCallsRunSynchronouslyUntilTheFirstAwait() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override async Task Main() {
                        async Task<int> Work() {
                            Console.WriteLine("work start");
                            await Wait(2);
                            Console.WriteLine("work end");
                            return 7;
                        }
                        var t = Work();
                        Console.WriteLine("after call");
                        int v = await t;
                        Console.WriteLine($"got {v}");
                    }
                }
                """);
        r.ticks(1);
        assertEquals(List.of("1:work start", "1:after call"), r.timeline);
        r.ticks(2);
        assertEquals(List.of("1:work start", "1:after call", "3:work end", "3:got 7"), r.timeline);
    }

    @Test
    void waitResumesAfterExactlyNTicksAndRejectsZero() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override async Task Main() {
                        Console.WriteLine("a");
                        await Wait(1);
                        Console.WriteLine("b");
                        await Wait(5);
                        Console.WriteLine("c");
                        await Wait(0);
                        Console.WriteLine("unreachable");
                    }
                }
                """);
        r.ticks(10);
        assertEquals(List.of("1:a", "2:b", "7:c"), r.timeline);
        assertEquals(List.of("WAIT_NOT_POSITIVE"), r.reported.stream().map(e -> e.code().name()).toList());
    }

    @Test
    void failuresPropagateToAwaitersButAreReportedOnce() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override async Task Main() {
                        async Task<int> Bad() {
                            await Wait(1);
                            int zero = 0;
                            return 1 / zero;
                        }
                        var t = Bad();
                        int v = await t;
                        Console.WriteLine("unreachable");
                    }
                }
                """);
        r.ticks(5);
        assertEquals(List.of(RuntimeCode.DIVIDE_BY_ZERO), r.reported.stream().map(e -> e.code()).toList());
        assertEquals(List.of(), r.logs);
        assertEquals(0, r.inst.liveTasks());
    }

    @Test
    void eventsAreDeliveredInAcceptanceOrderAtTheNextTick() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override void Main() {
                        Message += s => {
                            Console.WriteLine(s);
                            if (s == "first") {
                                echo("from handler");
                            }
                        };
                        Ping += n => {
                            Console.WriteLine($"ping {n}");
                        };
                    }
                }
                """);
        r.ticks(1);
        r.dispatch("Message", "first");
        r.dispatch("Ping", 1);
        r.dispatch("Ping", 2);
        r.ticks(1);
        assertEquals(List.of("2:first", "2:ping 1", "2:ping 2"), r.timeline, "処理中に届いた通知は次の tick");
        r.ticks(1);
        assertEquals("3:from handler", r.timeline.get(3));
    }

    @Test
    void eventQueueOverflowIsReportedNotDropped() {
        ScriptRunner r = ScriptRunner.start("public class Program : ComputerScript {\npublic override void Main() {\n    Ping += n => {\n    };\n}\n}\n",
                Limits.DEFAULT.withMaxQueuedEvents(2));
        r.ticks(1);
        assertTrue(r.inst.dispatch("Ping", 1));
        assertTrue(r.inst.dispatch("Ping", 2));
        assertFalse(r.inst.dispatch("Ping", 3));
        assertFalse(r.inst.dispatch("Ping", 4));
        assertEquals(List.of(), r.reported, "通知は所有スレッドの次の tick で");
        r.ticks(1);
        assertEquals(List.of("EVENT_QUEUE_FULL"), r.reported.stream().map(e -> e.code().name()).toList());
        assertEquals(List.of("Ping", "2", "2"), r.reported.get(0).args());
    }

    @Test
    void tooManyTasksIsAnError() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override void Main() {
                        async Task Sleep() {
                            await Wait(100);
                        }
                        for (int i = 0; i < 10; i++) {
                            Sleep();
                        }
                    }
                }
                """, Limits.DEFAULT.withMaxTasks(4));
        r.ticks(2);
        assertEquals(List.of("TOO_MANY_TASKS"), r.reported.stream().map(e -> e.code().name()).toList());
    }

    // ------------------------------------------------------------------
    // 同期の呼び出し（AI の条件・判断）
    // ------------------------------------------------------------------

    @Test
    void syncInvokeHasItsOwnBudgetAndCannotAwait() {
        ScriptRunner r = new ScriptRunner(Limits.DEFAULT.withSyncBudget(1_000));
        r.program = ScriptRunner.compile("""
                public class Program : ComputerScript {
                    int Square(int x) => x * x;
                    int Spin() {
                        while (true) {
                        }
                    }
                    async Task<int> Later() {
                        await Wait(1);
                        return 1;
                    }
                    int Blocks() {
                        var t = Later();
                        return 0;
                    }
                    public override void Main() {
                    }
                }
                """);
        r.inst = ScriptInstance.create(r.program, r.natives, r, r.limits);
        // 一番外側の関数は main と同じく module の値として取り出せる（ここでは名前からではなく、試験用に invokeMain の代わりに直接）
        ScriptInstance.InvokeResult main = r.inst.invokeMain();
        assertTrue(main.ok());
        assertEquals(List.of(), r.reported);
        ScriptRunner spin = new ScriptRunner(Limits.DEFAULT.withSyncBudget(1_000));
        spin.program = ScriptRunner.compile("public class Program : ComputerScript {\npublic override void Main() {\n    while (true) {\n    }\n}\n}\n");
        spin.inst = ScriptInstance.create(spin.program, spin.natives, spin, spin.limits);
        ScriptInstance.InvokeResult res = spin.inst.invokeMain();
        assertFalse(res.ok());
        assertEquals(RuntimeCode.SYNC_BUDGET, res.error().code());
        ScriptRunner await = new ScriptRunner(Limits.DEFAULT);
        await.program = ScriptRunner.compile("public class Program : ComputerScript {\npublic override async Task Main() {\n    await Wait(1);\n}\n}\n");
        await.inst = ScriptInstance.create(await.program, await.natives, await, await.limits);
        ScriptInstance.InvokeResult res2 = await.inst.invokeMain();
        assertFalse(res2.ok());
        assertEquals(RuntimeCode.AWAIT_IN_SYNC, res2.error().code());
    }

    // ------------------------------------------------------------------
    // 外部の処理（HTTP）の完了
    // ------------------------------------------------------------------

    private static final String HTTP_PROGRAM = """
            public class Program : ComputerScript {
                public override async Task Main() {
                    Console.WriteLine("request");
                    var res = await Http.Get("https://example.com/a");
                    Console.WriteLine($"status {res.Status}");
                }
            }
            """;

    @Test
    void hostCompletionsArriveAtTheNextTickAndOnlyOnce() {
        ScriptRunner r = ScriptRunner.start(HTTP_PROGRAM);
        r.ticks(2);
        assertEquals(1, r.httpOps.size());
        HostOp op = r.httpOps.get(0);
        assertEquals("http", op.kind());
        assertEquals("https://example.com/a", op.payload());
        op.complete(ScriptRunner.response(true, 200, "ok", ""));
        op.complete(ScriptRunner.response(true, 500, "again", ""));
        assertEquals(List.of("1:request"), r.timeline, "完了は次の tick まで反映しない");
        r.ticks(1);
        assertEquals(List.of("1:request", "3:status 200"), r.timeline);
        assertEquals(1, r.inst.duplicateCompletions(), "2 度目の完了は捨てる");
    }

    @Test
    void completionsFromAStoppedGenerationAreDiscarded() {
        ScriptRunner r = ScriptRunner.start(HTTP_PROGRAM);
        r.ticks(1);
        HostOp op = r.httpOps.get(0);
        ScriptInstance old = r.inst;
        int before = r.inst.generation();
        r.restorePolicy = x -> new ScriptHost.Reattach();
        r.saveAndRestore();
        assertNotEquals(before, r.inst.generation());
        op.complete(ScriptRunner.response(true, 200, "late", ""));
        assertEquals(1, old.staleCompletions(), "止めた個体へ届いた完了は捨てる");
        r.inst.completeHostOp(op.opId(), before, ScriptRunner.response(true, 200, "late", ""));
        r.ticks(2);
        assertEquals(1, r.inst.staleCompletions(), "復元前の世代の完了は捨てる");
        assertEquals(List.of("request"), r.logs, "古い完了で再開しない");
        assertEquals(1, r.inst.pendingHostOps(), "まだ再接続した処理の完了を待っている");
    }

    @Test
    void pendingHttpBecomesAFailureOnRestoreByDefault() {
        ScriptRunner r = ScriptRunner.start(HTTP_PROGRAM);
        r.ticks(1);
        r.saveAndRestore();
        assertEquals(1, r.restoredOps.size());
        assertEquals("https://example.com/a", r.restoredOps.get(0).payload());
        r.ticks(1);
        assertEquals(List.of("TASK_INTERRUPTED"), r.reported.stream().map(e -> e.code().name()).toList(),
                "結果の分からない要求は再送しない");
        assertEquals(List.of("request"), r.logs);
    }

    @Test
    void restoredHttpCanBeReattachedByTheHost() {
        ScriptRunner r = ScriptRunner.start(HTTP_PROGRAM);
        r.ticks(1);
        List<HostOp> reattached = new ArrayList<>();
        r.restorePolicy = op -> {
            reattached.add(op.op());
            return new ScriptHost.Reattach();
        };
        r.saveAndRestore();
        reattached.get(0).complete(ScriptRunner.response(true, 204, "", ""));
        r.ticks(1);
        assertEquals(List.of("request", "status 204"), r.logs);
        assertEquals(List.of(), r.reported);
    }

    // ------------------------------------------------------------------
    // 保存と復元
    // ------------------------------------------------------------------

    @Test
    void restoreContinuesMidLoopWithoutRerunningMain() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    const int STEPS = 4;
                    public override async Task Main() {
                        Console.WriteLine("init");
                        for (int i = 0; i < STEPS; i++) {
                            Console.WriteLine($"step {i}");
                            await Wait(2);
                        }
                        Console.WriteLine("done");
                    }
                }
                """);
        r.ticks(3);
        assertEquals(List.of("init", "step 0", "step 1"), r.logs);
        r.saveAndRestore();
        r.ticks(10);
        assertEquals(List.of("init", "step 0", "step 1", "step 2", "step 3", "done"), r.logs, "init を 2 度しない");
        assertEquals(List.of("1:init", "1:step 0", "3:step 1", "5:step 2", "7:step 3", "9:done"), r.timeline, "時間待ちの残りを保つ");
    }

    @Test
    void restoreKeepsSharedCapturesAndCycles() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override async Task Main() {
                        int count = 0;
                        Action inc = () => { count++; };
                        Func<int> get = () => count;
                        int Loop(int n) => n == 0 ? get() : Loop(n - 1);
                        var child = new Dictionary<string, int>();
                        child["value"] = 1;
                        var self = new Dictionary<string, dynamic>();
                        self["name"] = "self";
                        self["child"] = child;
                        self["self"] = self;
                        List<dynamic> list = [self["child"], self["self"]["child"]];
                        while (true) {
                            inc();
                            await Wait(1);
                            int v = list[0]["value"];
                            list[0]["value"] = v + 1;
                            Console.WriteLine($"{Loop(3)} {list[1]["value"]}");
                        }
                    }
                }
                """);
        r.ticks(2);
        assertEquals(List.of("1 2"), r.logs);
        r.saveAndRestore();
        r.ticks(2);
        assertEquals(List.of("1 2", "2 3", "3 4"), r.logs, "同じ変数を捕捉した 2 つの関数と、同じオブジェクトへの 2 つの参照が共有のまま");
    }

    @Test
    void namedArgumentsWaitingInTheMiddleSurviveARestore() {
        // c: の値を読み終え、a: の await で止まった所で保存する（並べ替える前の値がスタックに残る）
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override async Task Main() {
                        async Task<int> Later(int v) {
                            await Wait(1);
                            return v;
                        }
                        int F(int a, int b = 5, int c = 9) => a * 100 + b * 10 + c;
                        Console.WriteLine(F(c: await Later(3), a: await Later(1)));
                    }
                }
                """);
        r.ticks(2);
        assertEquals(List.of(), r.logs);
        r.saveAndRestore();
        r.ticks(3);
        assertEquals(List.of("153"), r.logs);
        assertEquals(List.of(), r.reported);
    }

    /** 保存と復元で、辞書の空いた置き場所の順（.NET の並び）と record の名前（値で比べる・文字の形）が残る。 */
    @Test
    void dictionarySlotsAndRecordsSurviveARestore() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override async Task Main() {
                        Dictionary<string, int> d = new();
                        d["a"] = 1;
                        d["b"] = 2;
                        d["c"] = 3;
                        d.Remove("a");
                        d.Remove("c");
                        Pos p = new Pos(1, 2, 3);
                        await Wait(1);
                        d["x"] = 4;
                        d["y"] = 5;
                        d["z"] = 6;
                        Console.WriteLine(string.Join(",", d.Keys));
                        Console.WriteLine(p);
                        Console.WriteLine(p == new Pos(1, 2, 3));
                    }
                }
                """);
        r.ticks(1);
        assertEquals(List.of(), r.logs);
        r.saveAndRestore();
        r.ticks(2);
        assertEquals(List.of("y,b,x,z", "Pos { X = 1, Y = 2, Z = 3 }", "True"), r.logs);
        assertEquals(List.of(), r.reported);
    }

    @Test
    void eventsTakeLambdasAndNamedFunctionsWithPlusEquals() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    int total = 0;

                    void OnPing(int n) {
                        total += n;
                        Console.WriteLine($"named {total}");
                    }

                    public override void Main() {
                        Ping += OnPing;
                        Ping += n => Console.WriteLine($"lambda {n}");
                        Message += text => Console.WriteLine($"message {text}");
                    }
                }
                """);
        r.ticks(1);
        assertTrue(r.inst.isSubscribed("Ping") && r.inst.isSubscribed("Message"));
        assertFalse(r.inst.isSubscribed("RedstoneChanged"));
        r.dispatch("Ping", 2);
        r.ticks(1);
        r.dispatch("Message", "hi");
        r.ticks(1);
        assertEquals(List.of("named 2", "lambda 2", "message hi"), r.logs, "登録した順に、どれも呼ぶ");
        assertEquals(List.of(), r.reported);
    }

    /**
     * {@code -=} は C# のデリゲートと同じ: 同じハンドラーの最後の 1 つを外す。メソッドは同じメソッドなら同じ、ラムダは同じ所で作り
     * 同じ変数をとらえたものが同じ（何もとらえないラムダは C# が使い回すので、同じ所で作れば同じ）。別の所に書いたラムダは外れない。
     */
    @Test
    void eventsRemoveHandlersWithMinusEqualsLikeCSharp() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    void OnPing(int n) {
                        Console.WriteLine($"named {n}");
                    }

                    Action<int> MakeQuiet() => n => Console.WriteLine($"quiet {n}");

                    public override void Main() {
                        Ping += OnPing;
                        Ping += OnPing;
                        Action<int> loud = n => Console.WriteLine($"loud {n}");
                        Ping += loud;
                        Ping += MakeQuiet();
                        Ping -= OnPing;
                        Ping -= n => Console.WriteLine($"loud {n}");
                        Ping -= MakeQuiet();
                        Message += text => {
                            Ping -= loud;
                            Ping -= loud;
                            Console.WriteLine($"removed {text}");
                        };
                    }
                }
                """);
        r.ticks(1);
        r.dispatch("Ping", 1);
        r.ticks(1);
        r.dispatch("Message", "x");
        r.ticks(1);
        r.dispatch("Ping", 2);
        r.ticks(1);
        assertEquals(List.of("named 1", "loud 1", "removed x", "named 2"), r.logs);
        assertEquals(List.of(), r.reported);
        assertEquals(2, r.inst.subscriptionCount());
    }

    @Test
    void restoreKeepsSubscriptionsWithoutDuplicating() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override void Main() {
                        int seen = 0;
                        Ping += n => {
                            seen += n;
                            Console.WriteLine($"seen {seen}");
                        };
                    }
                }
                """);
        r.ticks(1);
        r.dispatch("Ping", 1);
        r.ticks(1);
        r.dispatch("Ping", 10); // 受け付け待ちのまま保存する
        r.saveAndRestore();
        assertEquals(1, r.inst.subscriptionCount());
        r.ticks(1);
        r.dispatch("Ping", 100);
        r.ticks(1);
        assertEquals(List.of("seen 1", "seen 11", "seen 111"), r.logs);
    }

    @Test
    void restoreInsideArrayCallbacksAndNestedAsync() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override async Task Main() {
                        async Task<int> Slow(int x) {
                            await Wait(1);
                            return x * 10;
                        }
                        int[] xs = [1, 2, 3];
                        var tasks = Array.ConvertAll(xs, x => Slow(x));
                        int total = 0;
                        foreach (var t in tasks) {
                            total += await t;
                        }
                        Console.WriteLine($"total {total}");
                        List<int> big = [];
                        for (int i = 0; i < 600; i++) {
                            big.Add(i);
                        }
                        Console.WriteLine($"sum {big.FindAll(v => v % 2 == 0).ConvertAll(v => v / 2).Count}");
                    }
                }
                """, Limits.DEFAULT.withTaskBudget(300).withInstanceBudget(300));
        r.ticks(3);
        r.saveAndRestore();
        int restores = 0;
        for (int i = 0; i < 3_000 && r.inst.liveTasks() > 0; i++) {
            r.ticks(1);
            if (i % 3 == 0) {
                r.saveAndRestore();
                restores++;
            }
        }
        assertTrue(restores > 10, "何度も途中で保存した: " + restores);
        assertEquals(List.of(), r.reported);
        assertEquals(List.of("total 60", "sum 300"), r.logs, "配列の関数の途中で止めて保存しても続きから動く");
    }

    @Test
    void restoreRejectsChangedProgramsButIgnoresComments() {
        String src = """
                public class Program : ComputerScript {
                    public override async Task Main() {
                        while (true) {
                            Console.WriteLine("x");
                            await Wait(1);
                        }
                    }
                }
                """;
        ScriptRunner r = ScriptRunner.start(src);
        r.ticks(1);
        byte[] data = r.inst.save();
        CompiledProgram commented = ScriptRunner.compile("// 説明を足した\n" + src.replace("while (true)", "while (true) /* ずっと */"));
        assertInstanceOf(Snapshot.Restored.class, ScriptInstance.restore(commented, r.natives, r, r.limits, data));
        CompiledProgram changed = ScriptRunner.compile(src.replace("\"x\"", "\"y\""));
        Snapshot.Result res = ScriptInstance.restore(changed, r.natives, r, r.limits, data);
        Snapshot.Rejected rejected = assertInstanceOf(Snapshot.Rejected.class, res);
        assertEquals(Snapshot.Reason.PROGRAM_CHANGED, rejected.reason());
        assertArrayEquals(data, rejected.data(), "拒んでも原データを残す");
    }

    @Test
    void pinsSurviveSaveAndOtherFormatVersionsAreRejected() throws java.io.IOException {
        String src = "public class Program : ComputerScript {\npublic override async Task Main() {\n    await Wait(100);\n}\n}\n";
        ScriptRunner r = ScriptRunner.start(src);
        r.ticks(1);
        r.inst.pin("tree", List.of("priority", 2.0));
        byte[] pinned = r.inst.save();
        Snapshot.Restored back = assertInstanceOf(Snapshot.Restored.class, ScriptInstance.restore(r.program, r.natives, r, r.limits, pinned));
        assertEquals(1, back.instance().pins().size(), "ホストが留めた値も保存する（PE-5。形式 2）");
        assertEquals("tree", back.instance().pins().get(0).tag());
        assertNotNull(back.instance().pinned("tree"));

        // 形式 2 以外は読まない（形式 1 は留めた値の欄がないだけでも拒む）
        ScriptRunner plain = ScriptRunner.start(src);
        plain.ticks(1);
        java.io.DataInputStream in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(plain.inst.save()));
        int magic = in.readInt();
        assertEquals(Snapshot.FORMAT_VERSION, in.readInt());
        String id = in.readUTF();
        byte[] payload = new byte[in.readInt()];
        in.readFully(payload);
        byte[] v1 = java.util.Arrays.copyOf(payload, payload.length - 4); // 末尾の留めた値の数（0）を除く
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream out = new java.io.DataOutputStream(bytes);
        out.writeInt(magic);
        out.writeInt(1);
        out.writeUTF(id);
        out.writeInt(v1.length);
        out.write(v1);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(v1);
        out.writeLong(crc.getValue());
        Snapshot.Rejected old = assertInstanceOf(Snapshot.Rejected.class,
                ScriptInstance.restore(plain.program, plain.natives, plain, plain.limits, bytes.toByteArray()));
        assertEquals(Snapshot.Reason.FORMAT_VERSION, old.reason());
    }

    @Test
    void restoreRejectsCorruptOrForeignData() {
        ScriptRunner r = ScriptRunner.start("public class Program : ComputerScript {\npublic override async Task Main() {\n    await Wait(5);\n}\n}\n");
        r.ticks(1);
        byte[] data = r.inst.save();
        byte[] flipped = data.clone();
        flipped[data.length / 2] ^= 0x5A;
        Snapshot.Rejected bad = assertInstanceOf(Snapshot.Rejected.class, ScriptInstance.restore(r.program, r.natives, r, r.limits, flipped));
        assertTrue(bad.reason() == Snapshot.Reason.CORRUPT || bad.reason() == Snapshot.Reason.PROGRAM_CHANGED, bad.toString());
        Snapshot.Rejected foreign = assertInstanceOf(Snapshot.Rejected.class,
                ScriptInstance.restore(r.program, r.natives, r, r.limits, new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9}));
        assertEquals(Snapshot.Reason.NOT_A_SNAPSHOT, foreign.reason());
        byte[] truncated = java.util.Arrays.copyOf(data, data.length - 3);
        assertEquals(Snapshot.Reason.CORRUPT,
                assertInstanceOf(Snapshot.Rejected.class, ScriptInstance.restore(r.program, r.natives, r, r.limits, truncated)).reason());
        // どの 1 バイトを壊しても、例外ではなく拒否か復元になる
        for (int i = 0; i < data.length; i++) {
            byte[] copy = data.clone();
            copy[i] ^= (byte) 0xFF;
            Snapshot.Result res = ScriptInstance.restore(r.program, r.natives, r, r.limits, copy);
            assertNotNull(res);
        }
    }

    @Test
    void restoreResolvesHostValuesAgain() {
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override void Main() {
                        Seen += (who, power) => {
                            Console.WriteLine($"power {power}");
                        };
                    }
                }
                """);
        r.ticks(1);
        r.dispatch("Seen", r.world.get("zombie"), 15);
        r.saveAndRestore();
        r.ticks(1);
        assertEquals(List.of("power 15"), r.logs);
        r.dispatch("Seen", r.world.get("zombie"), 3);
        byte[] data = r.inst.save();
        r.world.clear();
        Snapshot.Rejected gone = assertInstanceOf(Snapshot.Rejected.class, ScriptInstance.restore(r.program, r.natives, r, r.limits, data));
        assertEquals(Snapshot.Reason.UNRESOLVED_REFERENCE, gone.reason());
    }

    @Test
    void enumValuesSurviveSaveAndRestore() {
        // PC-6a: enum の値は型の名前と番号で保存する（ホストに解決を頼まない）。プログラムの enum・台帳の enum・辞書の鍵・待っている間の変数
        ScriptRunner r = ScriptRunner.start("""
                public class Program : ComputerScript {
                    enum State { Idle, Walking = 5, Done }
                    State state = State.Walking;
                    Dictionary<State, Direction> seen = new();
                    public override async Task Main() {
                        RedstoneChanged += (side, power) => {
                            seen[(State)power] = side;
                            Console.WriteLine($"{side} {power}");
                        };
                        State local = (State)42;
                        Direction d = Direction.Left;
                        await Wait(2);
                        Console.WriteLine($"{state} {local} {d} {(int)d}");
                        state = State.Done;
                        await Wait(2);
                        Console.WriteLine(state);
                        foreach (var k in seen.Keys) Console.WriteLine($"{k}={seen[k]}");
                        Console.WriteLine(seen.ContainsKey(State.Idle) && seen[State.Idle] == Direction.North);
                    }
                }
                """);
        r.ticks(1);
        r.dispatch("RedstoneChanged", ScriptRunner.direction("North"), 0);
        r.saveAndRestore();
        r.ticks(2);
        r.saveAndRestore();
        r.dispatch("RedstoneChanged", ScriptRunner.direction("Up"), 6);
        r.ticks(3);
        assertEquals(List.of("North 0", "Walking 42 Left 8", "Up 6", "Done", "Idle=North", "Done=Up", "True"), r.logs);
    }

    @Test
    void savedStateIsDeterministic() {
        ScriptRunner a = ScriptRunner.start("""
                public class Program : ComputerScript {
                    public override async Task Main() {
                        var m = new Dictionary<string, int>();
                        m["a"] = 1;
                        m.Add("b", 2);
                        await Wait(3);
                        Console.WriteLine(m.Count);
                    }
                }
                """);
        a.ticks(1);
        byte[] first = a.inst.save();
        byte[] second = a.inst.save();
        assertArrayEquals(first, second);
    }

    // ---- 止まる・保存が要る（S-2） ----

    private static final String TWO_WAITS = """
            public class Program : ComputerScript {
                public override async Task Main() {
                    Ping += n => Console.WriteLine($"ping {n}");
                    await Wait(5);
                    Console.WriteLine("five");
                    await Wait(5);
                    Console.WriteLine("ten");
                }
            }
            """;

    @Test
    void aPausedInstanceKeepsItsRemainingWait() {
        ScriptRunner plain = ScriptRunner.start(TWO_WAITS);
        plain.ticks(20);
        ScriptRunner r = ScriptRunner.start(TWO_WAITS);
        r.ticks(3);
        long clock = r.inst.clock();
        long used = r.inst.instructions();
        r.away = true;
        r.ticks(100);
        assertEquals(clock, r.inst.clock(), "止まっている間は時刻も進まない");
        assertEquals(used, r.inst.instructions());
        assertEquals(List.of(), r.logs);
        r.away = false;
        r.ticks(20);
        assertEquals(plain.timeline, r.timeline, "止まらなかったときと同じ時刻に、同じことをする");
        assertEquals(List.of("five", "ten"), r.logs);
    }

    @Test
    void aPausedInstanceDoesNotHoldBackTheOthers() {
        ScriptRunner stuck = ScriptRunner.start("public class Program : ComputerScript {\npublic override void Main() {\n    while (true) {\n    }\n}\n}\n", SMALL);
        ScriptRunner other = new ScriptRunner(SMALL);
        other.program = ScriptRunner.compile(TWO_WAITS);
        other.inst = ScriptInstance.create(other.program, other.natives, other, SMALL);
        other.inst.start();
        ScriptScheduler s = new ScriptScheduler(SMALL);
        s.add(stuck.inst);
        s.add(other.inst);
        stuck.away = true;
        long before = stuck.inst.instructions();
        for (int i = 0; i < 40; i++) s.tick();
        assertEquals(before, stuck.inst.instructions(), "止まっている個体は、予算を使わない");
        assertEquals(List.of("five", "ten"), other.logs);
    }

    @Test
    void onlyProgressNeedsSaving() {
        ScriptRunner r = ScriptRunner.start(TWO_WAITS);
        r.ticks(1);
        assertTrue(r.inst.takeChanged(), "Main が動いた");
        assertFalse(r.inst.takeChanged(), "読んだら戻る");
        r.ticks(1);
        assertTrue(r.inst.takeChanged(), "待ち時間が減った");
        r.away = true;
        r.ticks(5);
        assertFalse(r.inst.takeChanged(), "止まっている間は変わらない");
        r.away = false;
        r.ticks(20);
        assertEquals(List.of("five", "ten"), r.logs);
        r.inst.takeChanged();
        r.ticks(10);
        assertFalse(r.inst.takeChanged(), "イベントを待つだけなら変わらない");
        r.dispatch("Ping", 1);
        assertTrue(r.inst.takeChanged(), "届いたものは、まだ動いていなくても保存する");
        r.ticks(1);
        assertTrue(r.inst.takeChanged(), "イベントの関数が動いた");
        r.ticks(1);
        assertFalse(r.inst.takeChanged());
        assertEquals(List.of("five", "ten", "ping 1"), r.logs);
    }
}
