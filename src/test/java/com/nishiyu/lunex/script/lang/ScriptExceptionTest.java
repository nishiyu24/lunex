package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.AstDump;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Exceptions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PC-6g: {@code try}・{@code catch}・{@code when}・{@code finally}・{@code throw}。C# と同じ意味のものは {@link CSharpAgreementTest}・
 * {@link CSharpRunTest} が本物の C# と比べる。ここでは Lunex だけが決めること（診断の種類・受けられない誤り・通知の回数・{@code Message} の文言・
 * 予算での中断・保存と復元・整形・ブロック・書き換え）を確かめる。
 */
class ScriptExceptionTest {

    private static final Limits BIG = Limits.DEFAULT.withTaskBudget(1_000_000).withInstanceBudget(1_000_000).withTickBudget(1_000_000);

    private static String program(String members, String body) {
        return "public class Program : ComputerScript {\n" + members + "\npublic override void Main() {\n" + body + "\n}\n}\n";
    }

    private static List<String> codes(String members, String body) {
        List<String> out = new ArrayList<>();
        for (Diagnostic d : LunexScript.analyze(program(members, body), ScriptRunner.DECLS).diagnostics()) out.add(d.code().id());
        return out;
    }

    /** 動かして、書き出した行と通知された誤り（{@code !番号}）を順に返す。 */
    private static List<String> run(String members, String body) {
        ScriptRunner r = ScriptRunner.start(program(members, body));
        r.ticks(20);
        List<String> out = new ArrayList<>(r.logs);
        r.errorIds().forEach(id -> out.add("!" + id));
        return out;
    }

    // ==========================================
    // 検査
    // ==========================================

    @Test
    void misuseGetsOneIntendedDiagnostic() {
        Map<String[], String> cases = new LinkedHashMap<>();
        cases.put(new String[]{"", "try { }"}, "try_without_catch");
        cases.put(new String[]{"", "Console.WriteLine(throw new Exception());"}, "throw_place");
        cases.put(new String[]{"", "bool b = true && throw new Exception();"}, "throw_place");
        cases.put(new String[]{"", "throw;"}, "rethrow_outside_catch");
        cases.put(new String[]{"", "try { } catch { Action a = () => { throw; }; }"}, "rethrow_outside_catch");
        cases.put(new String[]{"", "try { } catch { void F() { throw; } F(); }"}, "rethrow_outside_catch");
        cases.put(new String[]{"", "try { } catch { try { } finally { throw; } }"}, "rethrow_in_finally");
        cases.put(new String[]{"", "try { } finally { return; }"}, "jump_out_of_finally");
        cases.put(new String[]{"", "while (true) { try { } finally { break; } }"}, "jump_out_of_finally");
        cases.put(new String[]{"", "while (true) { try { } finally { continue; } }"}, "jump_out_of_finally");
        cases.put(new String[]{"async Task F() { try { } catch when (await G()) { } }\nasync Task<bool> G() { await Wait(1); return true; }", ""}, "await_in_filter");
        cases.put(new String[]{"", "try { } catch (int) { }"}, "not_an_exception");
        cases.put(new String[]{"", "throw \"x\";"}, "not_an_exception");
        cases.put(new String[]{"", "string? s = null; var t = s ?? throw 1;"}, "not_an_exception");
        cases.put(new String[]{"", "throw null;"}, "possibly_null");
        cases.put(new String[]{"Exception? F() => null;", "Exception? e = F(); throw e;"}, "possibly_null");
        cases.put(new String[]{"", "try { } catch (Exception) { } catch (FormatException) { }"}, "catch_unreachable");
        cases.put(new String[]{"", "try { } catch { } catch (Exception) { }"}, "general_catch_order");
        cases.put(new String[]{"", "var e = new ArgumentException(\"a\", null);"}, "no_matching_overload");
        cases.put(new String[]{"", "var e = new Exception(1);"}, "type_mismatch");
        cases.put(new String[]{"", "var f = () => throw new Exception();"}, "annotation_required");
        cases.put(new String[]{"", "try { } catch (System.Exception) { }"}, null);
        List<String> wrong = new ArrayList<>();
        for (var e : cases.entrySet()) {
            List<String> got = codes(e.getKey()[0], e.getKey()[1]);
            if (e.getValue() == null ? got.isEmpty() : !got.equals(List.of(e.getValue()))) {
                wrong.add(e.getKey()[0] + " @@ " + e.getKey()[1] + " → " + got + "（期待: " + e.getValue() + "）");
            }
        }
        assertEquals(List.of(), wrong);
    }

    @Test
    void textOfAnExceptionIsWrittenThroughMessage() {
        // C# の ToString() は型・文・スタックの全体。Lunex は出さないので、文にするのも誤り（e.Message を書く）
        for (String use : List.of("Console.WriteLine(e);", "var s = $\"{e}\";", "var s = \"\" + e;", "var s = e.ToString();")) {
            assertEquals(1, codes("", "try { } catch (Exception e) { " + use + " }").size(), use);
        }
        assertFalse(codes("", "dynamic d = new Exception();").isEmpty());
        assertFalse(codes("", "Dictionary<Exception, int> d = new();").isEmpty());
    }

    @Test
    void conditionsForBehaviorTreesMayThrowButNotAssign() {
        Declarations decls = Declarations.standard().opaque("Node").namespace("Bt")
                .member("Bt", "Check", "Node (observe Func<bool> condition)").entry("Node ()", "AiScript").build();
        String head = "public class Program : AiScript {\npublic override Node Main() {\nstring? s = null;\nint n = 0;\n";
        for (String[] c : new String[][]{
                {"return Bt.Check(() => (s ?? throw new Exception(\"a\")).Length > 0);", ""},
                {"return Bt.Check(() => { try { return int.Parse(\"1\") > 0; } catch (FormatException) { return false; } });", ""},
                {"return Bt.Check(() => { try { n = 1; } finally { } return true; });", "observer_assign"},
                {"return Bt.Check(() => { try { return true; } finally { n = 1; } });", "observer_assign"}}) {
            LunexScript.Analysis a = LunexScript.analyze(head + c[0] + "\n}\n}\n", decls);
            assertEquals(c[1], String.join(",", a.diagnostics().stream().map(d -> d.code().id()).toList()), c[0]);
        }
    }

    // ==========================================
    // 実行
    // ==========================================

    @Test
    void everyRuntimeCodeHasAnExceptionTypeOrIsUncatchable() {
        List<String> uncatchable = new ArrayList<>();
        for (RuntimeCode c : RuntimeCode.values()) {
            if (c.exception() == null) uncatchable.add(c.id());
            else assertTrue(c.exception().equals("RuntimeBinderException") || Exceptions.names().contains(c.exception()), c.id());
        }
        assertEquals(List.of("recursion_limit", "sync_budget", "await_in_sync", "string_too_long", "collection_too_large", "too_many_tasks",
                        "event_queue_full", "missing_native", "uninitialized", "not_ready", "host_error", "stopped").stream().sorted().toList(),
                uncatchable.stream().sorted().toList());
    }

    @Test
    void messagesOfRuntimeErrorsAreLunexText() {
        assertEquals(List.of("Key not found: x", "true"), run("", """
                Dictionary<string, int> d = new();
                try { Console.WriteLine(d["x"]); } catch (KeyNotFoundException e) { Console.WriteLine(e.Message); Console.WriteLine(e.InnerException == null ? "true" : "false"); }
                """).stream().map(s -> s.replaceAll("^.*\\bx\\b.*$", "Key not found: x")).toList());
        // dynamic の使い方の誤り（C# の RuntimeBinderException）は Exception としてだけ受けられる
        assertEquals(List.of("exception", "exception", "exception"), run("", """
                dynamic d = Json.Parse("{\\"a\\":1,\\"n\\":null}");
                Action[] acts = [() => { int x = d.a.b; }, () => { string s = d.a; }, () => { int y = d.n.z; }];
                foreach (var a in acts) {
                    try { a(); }
                    catch (SystemException) { Console.WriteLine("system"); }
                    catch (Exception) { Console.WriteLine("exception"); }
                }
                """));
        assertEquals(List.of("format"), run("", "try { Json.Parse(\"{\"); } catch (FormatException) { Console.WriteLine(\"format\"); }"));
        assertEquals(List.of("range"), run("async Task F() { try { await Wait(0); } catch (ArgumentOutOfRangeException) { Console.WriteLine(\"range\"); } }", "F();"));
    }

    @Test
    void limitsAndHostFailuresAreNotCaught() {
        String guard = "try { try { %s } catch (Exception) { Console.WriteLine(\"caught\"); } } catch { Console.WriteLine(\"caught\"); } finally { Console.WriteLine(\"finally\"); }";
        assertEquals(List.of("!recursion_limit"), run("int R(int n) => R(n + 1) + 1;", guard.formatted("R(0);")));
        assertEquals(List.of("!string_too_long"), run("", guard.formatted("string s = \"aaaaaaaa\"; while (true) s += s;")));
        assertEquals(List.of("!collection_too_large"), run("", guard.formatted("List<int> l = [1, 2, 3, 4]; while (true) l.AddRange(l);")));
        // ホストの処理の失敗
        ScriptRunner r = ScriptRunner.start(program("async Task F() { try { await Http.Get(\"u\"); } catch { Console.WriteLine(\"caught\"); } finally { Console.WriteLine(\"finally\"); } }", "F();"));
        r.ticks(1);
        r.httpOps.get(0).fail("broken");
        r.ticks(2);
        assertEquals(List.of("host_error"), r.errorIds());
        assertEquals(List.of(), r.logs);
    }

    @Test
    void interruptedHostCallsAreTaskCanceled() {
        ScriptRunner r = ScriptRunner.start(program(
                "async Task F() { try { await Http.Get(\"u\"); } catch (TaskCanceledException) { Console.WriteLine(\"canceled\"); } finally { Console.WriteLine(\"finally\"); } }", "F();"));
        r.ticks(1);
        r.saveAndRestore(); // 応答を待っていた HTTP は復元で中断される
        r.ticks(2);
        assertEquals(List.of("canceled", "finally"), r.logs);
        assertEquals(List.of(), r.errorIds());
    }

    @Test
    void anUnhandledFailureIsReportedOnce() {
        String fail = "async Task<int> Fail(int n) { if (n > 0) await Wait(n); throw new InvalidOperationException($\"f{n}\"); }\n";
        assertEquals(List.of("!exception"), run("", "throw new Exception(\"a\");"));
        assertEquals(List.of("!exception"), run(fail, "Fail(0);"));
        assertEquals(List.of("!exception"), run(fail, "Fail(3);"));
        // 失敗した後でも、同じ tick のうちに await して受ければ通知しない
        assertEquals(List.of("f0"), run(fail + "async Task F() { var t = Fail(0); try { await t; } catch (Exception e) { Console.WriteLine(e.Message); } }", "F();"));
        assertEquals(List.of("f2"), run(fail + "async Task F() { try { await Fail(2); } catch (Exception e) { Console.WriteLine(e.Message); } }", "F();"));
        // 待っている側も受けなければ、1 度だけ
        assertEquals(List.of("!exception"), run(fail + "async Task F() { await Fail(2); }\nasync Task G() { await F(); }", "G();"));
        assertEquals(List.of("!exception"), run(fail + "async Task F() { await Fail(0); }\nasync Task G() { await F(); }", "G();"));
        // tick をまたいで後から受けても、通知は取り消せない（増えもしない）
        assertEquals(List.of("f0", "!exception"), run(fail + "async Task F() { var t = Fail(0); await Wait(2); try { await t; } catch (Exception e) { Console.WriteLine(e.Message); } }", "F();"));
        assertEquals(List.of("!exception"), run(fail + "async Task F() { var t = Fail(0); await Wait(2); await t; }", "F();"));
        // 使い回した例外は、投げるたびに知らせる
        assertEquals(List.of("!exception", "!exception"), run("async Task F(Exception e) { throw e; }", "var e = new Exception(\"a\"); F(e); F(e);"));
        // 1 つの失敗を 2 つのタスクが待っていても 1 度
        assertEquals(List.of("!exception"), run(fail + "async Task F(Task<int> t) { await t; }", "var t = Fail(2); F(t); F(t);"));
        assertEquals(List.of("ok"), run("", "try { throw new Exception(\"a\"); } catch { } Console.WriteLine(\"ok\");"));
    }

    @Test
    void theGuideExamplePrintsWhatTheGuideSays() throws java.io.IOException {
        String src = ScriptTestSupport.docExamples().stream().map(ScriptTestSupport.DocExample::code).filter(c -> c.contains("class Intake")).findFirst().orElseThrow();
        ScriptRunner r = ScriptRunner.start(src);
        r.ticks(1);
        assertEquals(List.of("Total 12", "iron is not a number", "Total 12", "Amounts cannot be negative. (Parameter 'line')", "Total 12", "Total 42"), r.logs);
    }

    @Test
    void theLocationIsWhereItWasThrown() {
        String src = program("void F() {\nthrow new Exception(\"a\");\n}", "try {\nF();\n} catch (Exception e) {\nthrow;\n}");
        ScriptRunner r = ScriptRunner.start(src);
        r.ticks(1);
        assertEquals("F", r.reported.get(0).function());
        assertEquals(src.indexOf("throw new"), r.reported.get(0).span().start());
        src = src.replace("throw;", "throw e;");
        r = ScriptRunner.start(src);
        r.ticks(1);
        assertEquals("Main", r.reported.get(0).function());
        assertEquals(src.indexOf("throw e"), r.reported.get(0).span().start());
        String text = r.reported.get(0).describe(r.program.source());
        assertTrue(text.contains("Exception: a"), text);
    }

    @Test
    void eventsKeepRunningAfterAFailure() {
        ScriptRunner r = ScriptRunner.start(program("int n;", """
                Ping += v => {
                    try { n += 10 / v; } catch (DivideByZeroException) { n += 100; } finally { n++; }
                    if (v == 7) throw new Exception("seven");
                    Console.WriteLine(n);
                };
                """));
        r.ticks(1);
        for (int v : new int[]{5, 0, 7, 1}) r.dispatch("Ping", v);
        r.ticks(2);
        assertEquals(List.of("3", "104", "117"), r.logs);
        assertEquals(List.of("exception"), r.errorIds());
    }

    // ==========================================
    // 中断・保存
    // ==========================================

    private static final String HEAVY = program("""
            Exception? kept;
            List<Exception> all = [];
            bool Slow(string s, Exception e) { int n = 0; for (int i = 0; i < 5; i++) n += i; Console.WriteLine($"{s} {e.Message} {n}"); return n == 10; }
            int Half(int v) => v % 2 == 0 ? v / 2 : throw new FormatException($"odd {v}");
            int Deep(int k) { try { return k == 0 ? Half(3) : Deep(k - 1) + 1; } finally { Console.WriteLine($"d{k}"); } }
            async Task<int> Work(int n) {
                for (int i = 0; ; i++) {
                    try {
                        await Wait(1);
                        if (i == 1) continue;
                        if (i == 3) return Log("return", i);
                        if (i == 2) throw new InvalidOperationException($"w{n}", kept);
                        Console.WriteLine($"i{i}");
                    }
                    catch (InvalidOperationException e) when (e.InnerException == kept && Slow("filter", e)) { await Wait(1); all.Add(e); Console.WriteLine("handled"); }
                    finally { await Wait(1); Console.WriteLine($"fin{i}"); }
                }
            }
            int Log(string s, int v) { Console.WriteLine(s); return v; }
            async Task Run() {
                try { Deep(3); } catch (FormatException e) when (Slow("deep", e)) { kept = e; all.Add(e); }
                Console.WriteLine(await Work(1));
                try { try { await Fail(); } catch (Exception e) { await Wait(2); Console.WriteLine(e == all[^1] ? "?" : "other"); throw; } finally { await Wait(1); Console.WriteLine("f1"); } }
                catch (Exception e) when (e.Message == "no") { Console.WriteLine("no"); }
                catch (Exception e) when (Slow("last", e)) { Console.WriteLine(e.Message); }
                try { Console.WriteLine(string.Join(",", new List<int>([2, 4, 5, 6]).Select(Half))); } catch (FormatException e) { Console.WriteLine(e.Message); }
                try { foreach (var x in new List<int>([2, 5]).Where(v => Half(v) > 0)) Console.WriteLine(x); } finally { Console.WriteLine($"{all.Count} {all[0] == kept} {all[1].InnerException == kept}"); }
            }
            async Task Fail() { await Wait(1); throw new TimeoutException(); }
            """.replace("all[^1]", "all[0]"), "Run();");

    @Test
    void budgetInterruptionsGiveTheSameResult() {
        ScriptRunner whole = ScriptRunner.start(HEAVY, BIG);
        whole.ticks(40);
        assertEquals(List.of("exception"), whole.errorIds()); // 最後の foreach の例外はどこも受けない
        assertEquals("2 True True", whole.logs.get(whole.logs.size() - 1), whole.logs.toString());
        for (int budget : new int[]{1, 3, 7, 20}) {
            ScriptRunner sliced = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(budget).withInstanceBudget(budget));
            sliced.ticks(4000);
            assertEquals(whole.logs, sliced.logs, "予算 " + budget);
            assertEquals(whole.errorIds(), sliced.errorIds());
        }
    }

    @Test
    void savingAnywhereKeepsGoing() {
        ScriptRunner whole = ScriptRunner.start(HEAVY, BIG);
        whole.ticks(40);
        for (int budget : new int[]{1, 5}) {
            ScriptRunner r = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(budget).withInstanceBudget(budget));
            for (int i = 0; i < 2500; i++) {
                r.ticks(1);
                r.saveAndRestore(); // when の条件の中・finally の途中（巻き戻しの状態）・catch の待ち・LINQ の途中など
            }
            assertEquals(whole.logs, r.logs, "予算 " + budget);
            assertEquals(whole.errorIds(), r.errorIds());
        }
    }

    @Test
    void savedExceptionsKeepTheirIdentityTextAndPlace() {
        ScriptRunner r = ScriptRunner.start(program("List<Exception> l = []; Exception? k;", """
                try { Dictionary<string, int> d = new(); Console.WriteLine(d["x"]); } catch (Exception e) { l.Add(e); }
                string s = "a"; while (s.Length < 100000) s += s;
                k = new ArgumentNullException("p", s);
                l.Add(k); l.Add(new Exception("outer", l[0]));
                Ping += v => {
                    if (v == 0) throw l[0];
                    Console.WriteLine($"{l[0] is KeyNotFoundException} {l[1] == k} {l[2].InnerException == l[0]} {l[1].Message.Length}");
                };
                """));
        r.ticks(5);
        r.dispatch("Ping", 1);
        r.ticks(1);
        r.saveAndRestore(); // 64 KB を超える文も保存できる
        r.dispatch("Ping", 1);
        r.dispatch("Ping", 0);
        r.ticks(1);
        assertEquals(List.of("True True True " + (131072 + " (Parameter 'p')".length()), "True True True " + (131072 + " (Parameter 'p')".length())), r.logs);
        assertEquals(List.of("key_not_found"), r.errorIds());
    }

    @Test
    void theProgramIdFollowsTheHandlers() {
        CompiledProgram a = ScriptRunner.compile(program("", "try { Console.WriteLine(1); } catch (FormatException e) { Console.WriteLine(e.Message); }"));
        assertEquals(a.id(), ScriptRunner.compile(program("", "try { Console.WriteLine(1); } catch (FormatException x) { Console.WriteLine(x.Message); } // 名前だけ違う")).id());
        assertNotEquals(a.id(), ScriptRunner.compile(program("", "try { Console.WriteLine(1); } catch (OverflowException e) { Console.WriteLine(e.Message); }")).id());
    }

    // ==========================================
    // 整形・編集
    // ==========================================

    @Test
    void formatterWritesTry() {
        String src = program("int F( int? n )=>n??throw new Exception( );", """
                try{F(1);}catch(FormatException){}catch( Exception e )when( e.Message=="a"&&true ){throw;}catch{throw new Exception( "a",null );}finally{F(2);}
                try { } // 前
                // 間
                catch { /* 中 */ }
                var x=true?1:throw new Exception();
                """);
        String out = ScriptTestSupport.format(src);
        for (String line : List.of("int F(int? n) => n ?? throw new Exception();", "} catch (FormatException) {", "} catch (Exception e) when (e.Message == \"a\" && true) {",
                "} catch {", "} finally {", "throw;", "throw new Exception(\"a\", null);", "var x = true ? 1 : throw new Exception();")) {
            assertTrue(out.contains(line), line + "\n" + out);
        }
        for (String comment : List.of("// 前", "// 間", "/* 中 */")) assertTrue(out.contains(comment), out);
        assertEquals(out, ScriptTestSupport.format(out), "整形は 2 回目で変わらない");
        assertEquals(AstDump.dump(ScriptTestSupport.parseClean(src).program()).replaceAll("\\s+", " "),
                AstDump.dump(ScriptTestSupport.parseClean(out).program()).replaceAll("\\s+", " "));
    }

    private static List<String> complete(String src) {
        int at = src.indexOf('|');
        return Completion.complete(Source.of(src.substring(0, at) + src.substring(at + 1)), at, ScriptRunner.DECLS).items().stream()
                .map(Completion.Item::label).toList();
    }

    @Test
    void completionAndHoverKnowExceptions() {
        assertEquals(List.of("InnerException", "Message"), complete(program("", "try { } catch (Exception e) { var a = e.|; }")));
        assertTrue(complete(program("", "try { } catch (FormatException err) when (|) { }")).contains("err"));
        assertTrue(complete(program("", "try { } catch (FormatException err) { var a = |; }")).contains("err"));
        assertFalse(complete(program("", "try { } catch (FormatException err) { } var a = |;")).contains("err"));
        assertTrue(complete(program("", "|")).containsAll(List.of("try", "catch", "finally", "throw", "when")));
        assertTrue(complete(program("", "throw new |")).containsAll(List.of("InvalidOperationException", "Exception")));
        String src = program("", "try { } catch (FormatException err) { Console.WriteLine(err.Message); }");
        Source s = Source.of(src);
        assertEquals("FormatException", Hover.at(s, src.indexOf("err)"), ScriptRunner.DECLS).type());
        assertEquals("FormatException", Hover.at(s, src.indexOf("err.M"), ScriptRunner.DECLS).type());
        assertEquals("string", Hover.at(s, src.indexOf("Message"), ScriptRunner.DECLS).type());
    }

    private static BlockTree tree(String src, LunexScript.Analysis[] out) {
        out[0] = LunexScript.analyze(src, ScriptRunner.DECLS);
        assertEquals(List.of(), out[0].diagnostics());
        return BlockTree.of(out[0].syntax());
    }

    @Test
    void renamingAndExtractingInsideCatch() {
        LunexScript.Analysis[] a = new LunexScript.Analysis[1];
        String src = program("", "int n = 1;\ntry { n = 2; } catch (Exception e) when (e.Message != \"\") { Console.WriteLine(e.Message); Console.WriteLine(1); throw; }");
        BlockTree tree = tree(src, a);
        int e = -1;
        for (int i = 0; i < tree.size() && e < 0; i++) if (tree.node(i) instanceof Ast.Ident id && id.name.equals("e")) e = i;
        assertTrue(tree.isNamePosition(tree.node(e)));
        assertFalse(BlockEdit.apply(tree, new BlockEdit.Replace(e, "1 + 1")).ok());
        assertTrue(Refactor.rename(tree, a[0].check(), ScriptRunner.DECLS, e, "err").text().contains("catch (Exception err) when (err.Message != \"\") {"));
        assertFalse(Refactor.rename(tree, a[0].check(), ScriptRunner.DECLS, e, "n").ok());
        BlockTree.StmtList body = tree.lists().stream().filter(l -> l.items().size() == 3).findFirst().orElseThrow();
        Refactor.Result r = Refactor.extract(tree, a[0].check(), ScriptRunner.DECLS, body.ref(), 0, 1, "Show");
        assertTrue(r.ok() && r.text().contains("void Show(Exception e)"), r.reason() + " " + r.detail() + r.text());
        assertEquals("jump", Refactor.extract(tree, a[0].check(), ScriptRunner.DECLS, body.ref(), 1, 2, "Show").reason());
    }

    @Test
    void blocksShowAndEditTry() {
        LunexScript.Analysis[] a = new LunexScript.Analysis[1];
        String src = program("", "string? s = null;\ntry { var t = s ?? throw new Exception(\"a\"); } catch (FormatException) { } catch (Exception e) when (e.Message != \"\") { throw; } finally { Console.WriteLine(1); }\nthrow new Exception();");
        BlockTree tree = tree(src, a);
        List<BlockView.Var> vars = new ArrayList<>();
        String text = flatten(BlockView.build(tree, a[0].check()), vars);
        assertTrue(text.contains("try var t = s ?? throw new Exception ( \"a\" ) catch FormatException catch Exception e when e.Message != \"\" throw finally Console.WriteLine ( 1 )"), text);
        BlockView.Var e = vars.stream().filter(v -> v.name().equals("e")).findFirst().orElseThrow();
        assertEquals("Exception", e.type());
        assertTrue(e.from() <= src.indexOf("e.Message") && src.indexOf("throw;") < e.to() && e.to() <= src.indexOf("finally"));
        // try・catch・finally の中身は、それぞれ文の並びとして足せる
        int inserted = 0;
        for (BlockTree.StmtList l : tree.lists()) {
            if (!(l.owner() instanceof Ast.Block)) continue;
            BlockEdit.Result r = BlockEdit.apply(tree, new BlockEdit.Insert(l.ref(), 0, "Console.WriteLine(0);"));
            assertTrue(r.ok(), l.ref() + " " + r.reason() + " " + r.detail());
            inserted++;
        }
        assertEquals(5, inserted);
    }

    private static String flatten(BlockView.View v, List<BlockView.Var> vars) {
        StringBuilder sb = new StringBuilder();
        flatten(v, sb, vars);
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    private static void flatten(BlockView.View v, StringBuilder sb, List<BlockView.Var> vars) {
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                switch (p) {
                    case BlockView.Text t -> sb.append(' ').append(t.text());
                    case BlockView.Name n -> sb.append(' ').append(n.text());
                    case BlockView.Var var -> {
                        vars.add(var);
                        sb.append(' ').append(var.name());
                    }
                    case BlockView.Slot s -> {
                        if (s.child() != null) flatten(s.child(), sb, vars);
                    }
                    case BlockView.Body b -> {
                        for (BlockView.View item : b.items()) flatten(item, sb, vars);
                    }
                }
            }
        }
    }
}
