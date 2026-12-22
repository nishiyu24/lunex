package com.nishiyu.lunex.script.screen;

import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.editor.ScriptEditorService;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 画面のクライアント側のスクリプト（ホスト {@code screen}。PL-6c）。ゲームを使わずに、送信と出力を差し替えて確かめる。
 * <ul>
 *   <li>台帳が画面に宣言した名前に、どれも実装があること。ひな形が通ること</li>
 *   <li>{@code fetch} の応答を {@code await} で待つ・知らない応答と閉じた後の応答を捨てる</li>
 *   <li>イベント（{@code action}・{@code server_event}）は購読したときだけ届く</li>
 *   <li>誤り（検査・実行時）は位置付きで出す。入れ替え・閉じる・終わらないループ</li>
 * </ul>
 */
class ScreenScriptsTest {

    private static final ScriptLedger LEDGER = ScriptLedger.fromRegistries();

    private record Sent(String session, String requestId, String endpoint) {
    }

    private final List<Sent> sent = new ArrayList<>();
    private final List<String> log = new ArrayList<>();
    private ScreenScripts scripts;

    @BeforeEach
    void setUp() {
        sent.clear();
        log.clear();
        scripts = new ScreenScripts(() -> LEDGER, new ScreenScripts.Bridge() {
            @Override
            public void sendFetch(String sessionId, String requestId, String endpoint) {
                sent.add(new Sent(sessionId, requestId, endpoint));
            }

            @Override
            public void log(String sessionId, String line) {
                log.add(sessionId + ": " + line);
            }
        });
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) scripts.tick();
    }

    private boolean logged(String part) {
        return log.stream().anyMatch(l -> l.contains(part));
    }

    @Test
    void everyScreenNameHasAnImplementationAndTheTemplateRuns() {
        Set<String> wanted = new TreeSet<>();
        LEDGER.natives(LEDGER.full(HostKind.SCREEN), key -> {
            wanted.add(key);
            return null;
        });
        assertEquals(wanted, ScreenScripts.keys(), "台帳の画面の名前と実装の過不足");
        assertTrue(wanted.contains(".on"), "イベントがあるので on がある");

        String template = ScriptEditorService.template(HostKind.SCREEN);
        assertTrue(scripts.load("s", template), log.toString());
        ticks(2);
        assertTrue(logged("s: Hello!"), log.toString());
        assertEquals(Set.of(), scripts.sessions(), "main が終わり、購読もないので外れる");
    }

    @Test
    void fetchWaitsForTheResponseOfItsOwnRequest() {
        String text = """
                public class Program : ScreenScript {
                    public override void Main() {
                        load();
                    }

                    async Task load() {
                        string a = await Fetch("status");
                        Console.WriteLine($"got {a}");
                    }
                }
                """;
        assertTrue(scripts.load("s", text), log.toString());
        ticks(2);
        assertEquals(1, sent.size());
        assertEquals("s", sent.get(0).session());
        assertEquals("status", sent.get(0).endpoint());
        assertFalse(scripts.fetchResponse("unknown", "{}"), "知らない要求の応答は捨てる");
        ticks(5);
        assertFalse(logged("got"), "応答が来るまで待つ");
        assertEquals(Set.of("s"), scripts.sessions());

        assertTrue(scripts.fetchResponse(sent.get(0).requestId(), "{\"ok\":true}"));
        ticks(2);
        assertTrue(logged("got {\"ok\":true}"), log.toString());
        assertEquals(Set.of(), scripts.sessions());
        assertEquals(0, scripts.pendingFetches());
    }

    @Test
    void eventsReachOnlySubscribedPrograms() {
        String text = """
                public class Program : ScreenScript {
                    public override void Main() {
                        ScreenAction += (name, value) => {
                            Console.WriteLine($"action {name}={value}");
                        };
                        ServerEvent += (name, json) => {
                            Console.WriteLine($"server {name} {json}");
                        };
                    }
                }
                """;
        assertTrue(scripts.load("s", text), log.toString());
        ticks(1);
        assertTrue(scripts.action("s", "open", 3));
        assertTrue(scripts.serverEvent("s", "door", "{\"open\":true}"));
        assertFalse(scripts.action("other", "open", 1), "ほかのセッションには届かない");
        ticks(2);
        assertTrue(logged("action open=3"), log.toString());
        assertTrue(logged("server door {\"open\":true}"), log.toString());
        assertEquals(Set.of("s"), scripts.sessions(), "購読しているので残る");

        assertTrue(scripts.load("q", "public class Program : ScreenScript {\npublic override void Main() { Console.WriteLine(\"quiet\"); }\n}\n"));
        ticks(1);
        assertFalse(scripts.action("q", "open", 1), "購読していなければ渡さない");
    }

    @Test
    void errorsAreReportedWithPositions() {
        assertFalse(scripts.load("s", "public class Program : ScreenScript {\npublic override void Main() {\n    int x = \"a\";\n}\n}\n"));
        assertTrue(logged("3:"), "位置付き: " + log);
        assertEquals(Set.of(), scripts.sessions());

        log.clear();
        assertTrue(scripts.load("s", "public class Program : ScreenScript {\npublic override void Main() {\n    int[] a = [];\n    Console.WriteLine(a[3]);\n}\n}\n"));
        ticks(2);
        assertTrue(log.stream().anyMatch(l -> l.contains("[Error] 4:")), "実行時の誤りも位置付き: " + log);
        assertEquals(Set.of(), scripts.sessions(), "止まったプログラムは外れる");
    }

    @Test
    void reloadingAndClosingDropTheOldProgramAndItsPendingFetch() {
        String text = """
                public class Program : ScreenScript {
                    public override void Main() {
                        load();
                    }

                    async Task load() {
                        string a = await Fetch("x");
                        Console.WriteLine($"late {a}");
                    }
                }
                """;
        assertTrue(scripts.load("s", text));
        ticks(1);
        String first = sent.get(0).requestId();
        assertTrue(scripts.load("s", "public class Program : ScreenScript {\npublic override void Main() { ScreenAction += (n, v) => { Console.WriteLine(\"new\"); }; }\n}\n"));
        assertFalse(scripts.fetchResponse(first, "1"), "入れ替えた前のプログラムの応答は捨てる");
        ticks(2);
        assertFalse(logged("late"));
        assertEquals(0, scripts.pendingFetches());

        scripts.clear("s");
        assertFalse(scripts.isScheduled("s"));
        assertFalse(scripts.action("s", "a", 1));
        assertEquals(Set.of(), scripts.sessions());
    }

    @Test
    void anEndlessLoopDoesNotStopOtherScreens() {
        assertTrue(scripts.load("busy", "public class Program : ScreenScript {\npublic override void Main() {\n    while (true) {\n    }\n}\n}\n"));
        assertTrue(scripts.load("ok", "public class Program : ScreenScript {\npublic override void Main() {\n    later();\n}\n\nasync Task later() {\n    await Wait(2);\n    Console.WriteLine(\"done\");\n}\n}\n"));
        long start = System.nanoTime();
        ticks(5);
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5_000, "tick が戻る");
        assertTrue(logged("ok: done"), log.toString());
        assertTrue(scripts.sessions().contains("busy"), "ループは続いている（命令の予算で区切る）");
        scripts.clearAll();
        assertEquals(Set.of(), scripts.sessions());
    }

    @Test
    void theTemplateIsCanonical() {
        String template = ScriptEditorService.template(HostKind.SCREEN);
        assertEquals(template, LunexScript.format(com.nishiyu.lunex.script.lang.Source.of(template)));
    }

    /** 補助クラスは {@code Screen.Load} が一緒に送る（PC-7b）。誤りの位置にはファイルの名前が付く。 */
    @Test
    void helperClassesArriveWithTheScript() {
        com.nishiyu.lunex.script.lang.Source helper = new com.nishiyu.lunex.script.lang.Source("lib/Text.cs",
                "public static class Text {\n    public static string Loud(string s) => s.ToUpper();\n\n    public static int At(int[] a) => a[5];\n}\n");
        String text = "public class Program : ScreenScript {\n    public override void Main() {\n        Console.WriteLine(Text.Loud(\"hi\"));\n        Console.WriteLine(Text.At([1]));\n    }\n}\n";
        assertFalse(scripts.load("s", text), "一緒に送らなければ使えない");
        log.clear();
        assertTrue(scripts.load("s", com.nishiyu.lunex.script.ScriptBundle.pack(text, List.of(helper))), log.toString());
        ticks(2);
        assertTrue(logged("s: HI"), log.toString());
        assertTrue(log.stream().anyMatch(l -> l.contains("[Error] lib/Text.cs:4:")), "実行時の誤り: " + log);

        log.clear();
        com.nishiyu.lunex.script.lang.Source bad = new com.nishiyu.lunex.script.lang.Source("lib/Text.cs", helper.text().replace("s.ToUpper()", "1"));
        assertFalse(scripts.load("s", com.nishiyu.lunex.script.ScriptBundle.pack(text, List.of(bad))));
        assertTrue(logged("lib/Text.cs:2:"), log.toString());
    }
}
