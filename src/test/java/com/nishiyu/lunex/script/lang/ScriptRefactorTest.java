package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.types.Declarations;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 関数への切り出しと名前の変更（PL-5。DESIGN_PLAN.md B §8.1）。
 * <ul>
 *   <li>切り出した結果は診断 0 件で、偽のホストで動かすと元と同じ記録・同じ時刻になる（{@code await} を含む）</li>
 *   <li>意味を保てない範囲（外側への代入、範囲の外へ抜ける文、後で使う宣言、ローカル関数、後で変わる変数の捕捉、書けない型）は理由を示して中止する</li>
 *   <li>null の絞り込みの中から切り出すと、絞り込んだ型の引数にする</li>
 *   <li>名前の変更は宣言と参照をすべて変え、別の名前を隠す・隠される変更は中止する</li>
 * </ul>
 */
class ScriptRefactorTest {

    private record Target(BlockTree tree, LunexScript.Analysis analysis) {
    }

    private static Target target(String src, Declarations decls) {
        ScriptTestSupport.parseClean(src);
        LunexScript.Analysis a = LunexScript.analyze(src, decls);
        return new Target(BlockTree.of(a.syntax()), a);
    }

    private static Declarations decls(String src) {
        return src.contains("async Task Main(") ? ScriptRunner.ASYNC_DECLS : ScriptRunner.DECLS;
    }

    /** {@code main} の本体（または {@code n} 番目に見つかったブロック）の並び。 */
    private static String block(BlockTree t, int n) {
        int seen = 0;
        for (int i = 0; i < t.size(); i++) {
            if (t.node(i) instanceof Ast.Block && seen++ == n) return i + ":body";
        }
        throw new AssertionError("no block " + n);
    }

    private static Refactor.Result extract(String src, int blockIndex, int from, int to, String name) {
        Target t = target(src, decls(src));
        return Refactor.extract(t.tree(), t.analysis().check(), decls(src), block(t.tree(), blockIndex), from, to, name);
    }

    /** 動かした記録（時刻:文字）。 */
    private static List<String> run(String src, Consumer<ScriptRunner> drive) {
        ScriptRunner r = ScriptRunner.start(src);
        drive.accept(r);
        assertEquals(List.of(), r.errorIds(), "実行時の誤り");
        return new ArrayList<>(r.timeline);
    }

    private static String extractAndCompare(String src, int blockIndex, int from, int to, String name, Consumer<ScriptRunner> drive) {
        List<String> before = run(src, drive);
        Refactor.Result r = extract(src, blockIndex, from, to, name);
        assertTrue(r.ok(), () -> r.reason() + ": " + r.detail());
        assertEquals(before, run(r.text(), drive), () -> "結果が変わった:\n" + r.text());
        assertFalse(before.isEmpty());
        return r.text();
    }

    // ==========================================
    // 切り出し
    // ==========================================

    @Test
    void extractedStatementsTakeOuterVariablesAsParametersAndBehaveTheSame() {
        String src = """
                public class Program : MachineScript {
                    public override void Main() {
                        int total = 0;
                        var label = "sum";
                        for (int i = 0; i < 4; i++) {
                            total += i;
                        }
                        // 結果を出す
                        Console.WriteLine($"{label}: {total}");
                        for (int k = 0; k < 2; k++) {
                            if (k == 1) break;
                            Console.WriteLine(total * k);
                        }
                    }
                }
                """;
        String out = extractAndCompare(src, 0, 3, 4, "report", r -> r.ticks(3));
        assertTrue(out.contains("        report(label, total);\n"), out);
        assertTrue(out.contains("    void report(string label, int total) {\n        // 結果を出す\n        Console.WriteLine($\"{label}: {total}\");\n"), out);
        // ループの中の break はループごと切り出せば保てる
        assertTrue(out.contains("\n            if (k == 1) break;\n"), out);
    }

    @Test
    void awaitMakesAnAsyncFunctionThatIsAwaited() {
        String src = """
                public class Program : MachineScript {
                    public override async Task Main() {
                        int n = 3;
                        Console.WriteLine("start");
                        await wait(2);
                        Console.WriteLine(n);
                        await wait(1);
                        Console.WriteLine("end");
                    }
                }
                """;
        String out = extractAndCompare(src, 0, 2, 4, "middle", r -> r.ticks(10));
        assertTrue(out.contains("        await middle(n);\n"), out);
        assertTrue(out.contains("    async Task middle(int n) {\n        await wait(2);\n"), out);
    }

    @Test
    void eventHandlersAndClosuresStillSeeTheSameValues() {
        String src = """
                public class Program : MachineScript {
                    public override void Main() {
                        int[] seen = [0];
                        int offset = 10;
                        on("ping", v => {
                            seen[0] = v + offset;
                            Console.WriteLine(seen[0]);
                        });
                        echo("x");
                    }
                }
                """;
        String out = extractAndCompare(src, 0, 2, 2, "listen", r -> {
            r.ticks(1);
            r.dispatch("ping", 5);
            r.ticks(2);
            r.dispatch("ping", 7);
            r.ticks(2);
        });
        assertTrue(out.contains("listen(seen, offset);"), out);
    }

    @Test
    void narrowedNullableVariablesBecomeNonNullParameters() {
        String src = """
                public class Program : MachineScript {
                    string? pick(int n) {
                        return n > 0 ? "abc" : null;
                    }

                    public override void Main() {
                        string? s = pick(1);
                        if (s != null) {
                            Console.WriteLine(s.Length);
                            Console.WriteLine(s);
                        }
                    }
                }
                """;
        String out = extractAndCompare(src, 2, 0, 1, "show", r -> r.ticks(2));
        assertTrue(out.contains("void show(string s) {"), out);
        // 絞り込みが中にあるなら null を許す型のまま
        String out2 = extractAndCompare(src, 1, 1, 1, "maybeShow", r -> r.ticks(2));
        assertTrue(out2.contains("void maybeShow(string? s) {"), out2);
    }

    @Test
    void extractionThatWouldChangeTheMeaningIsRefused() {
        String assigns = "public class Program : MachineScript {\npublic override void Main() {\n    int total = 0;\n    total += 1;\n    Console.WriteLine(total);\n}\n}\n";
        assertEquals("assigns_outer", extract(assigns, 0, 1, 1, "f").reason());
        String usedAfter = "public class Program : MachineScript {\npublic override void Main() {\n    int a = 1;\n    Console.WriteLine(a);\n}\n}\n";
        assertEquals("used_after", extract(usedAfter, 0, 0, 0, "f").reason());
        String returns = "public class Program : MachineScript {\n    int g() {\n        Console.WriteLine(1);\n        return 2;\n    }\n\n    public override void Main() {\n        Console.WriteLine(g());\n    }\n}\n";
        assertEquals("return", extract(returns, 0, 0, 1, "f").reason());
        String breaks = "public class Program : MachineScript {\npublic override void Main() {\n    for (int i = 0; i < 3; i++) {\n        Console.WriteLine(i);\n        break;\n    }\n}\n}\n";
        assertEquals("jump", extract(breaks, 1, 0, 1, "f").reason());
        String continues = "public class Program : MachineScript {\npublic override void Main() {\n    for (int i = 0; i < 3; i++) {\n        continue;\n    }\n}\n}\n";
        assertEquals("jump", extract(continues, 1, 0, 0, "f").reason());
        String localFn = "public class Program : MachineScript {\npublic override void Main() {\n    void hello() {\n        Console.WriteLine(1);\n    }\n    hello();\n}\n}\n";
        assertEquals("local_function", extract(localFn, 0, 1, 1, "f").reason());
        // ラムダが捕まえる変数が後で変わる（元は新しい値を見る）
        String captured = """
                public class Program : MachineScript {
                    public override void Main() {
                        int n = 1;
                        on("ping", v => {
                            Console.WriteLine(n + v);
                        });
                        n = 2;
                    }
                }
                """;
        assertEquals("reassigned_outer", extract(captured, 0, 1, 1, "f").reason());
        // await の後で読む変数が他のタスクで変わりうる
        String waits = """
                public class Program : MachineScript {
                    public override async Task Main() {
                        int n = 1;
                        on("ping", v => {
                            n = v;
                        });
                        await wait(5);
                        Console.WriteLine(n);
                    }
                }
                """;
        assertEquals("reassigned_outer", extract(waits, 0, 2, 3, "f").reason());
        // 書けない型（オブジェクトの形）
        String shaped = "public class Program : MachineScript {\npublic override void Main() {\n    var o = { radius: 1 };\n    Console.WriteLine(o.radius);\n}\n}\n";
        assertEquals("unnamed_type", extract(shaped, 0, 1, 1, "f").reason());
        // 名前と場所
        String ok = "public class Program : MachineScript {\npublic override void Main() {\n    Console.WriteLine(1);\n}\n}\n";
        assertEquals("name_in_use", extract(ok, 0, 0, 0, "Main").reason());
        assertEquals("name_in_use", extract(ok, 0, 0, 0, "Console").reason());
        assertEquals("bad_name", extract(ok, 0, 0, 0, "1x").reason());
        assertEquals("bad_name", extract(ok, 0, 0, 0, "while").reason());
        assertEquals("top_level", Refactor.extract(target(ok, ScriptRunner.DECLS).tree(), target(ok, ScriptRunner.DECLS).analysis().check(),
                ScriptRunner.DECLS, "0:body", 0, 0, "f").reason());
        String broken = "public class Program : MachineScript {\npublic override void Main() {\n    Console.WriteLine(undefinedName);\n}\n}\n";
        assertEquals("has_errors", extract(broken, 0, 0, 0, "f").reason());
        assertEquals("bad_index", extract(ok, 0, 0, 3, "f").reason());
    }

    @Test
    void everySingleStatementOfTheDocExamplesEitherExtractsCleanlyOrGivesAReason() throws Exception {
        Set<String> reasons = Set.of("assigns_outer", "used_after", "return", "jump", "local_function", "reassigned_outer", "unnamed_type",
                "type_changed", "top_level");
        int extracted = 0;
        java.util.Map<String, Integer> why = new java.util.TreeMap<>();
        for (ScriptTestSupport.DocExample ex : ScriptTestSupport.docExamples()) {
            Declarations d = LedgerDeclarations.forExample(ex.code());
            Target t = target(ex.code(), d);
            if (t.analysis().hasErrors()) continue;
            for (BlockTree.StmtList list : t.tree().lists()) {
                for (int i = 0; i < list.items().size(); i++) {
                    Refactor.Result r = Refactor.extract(t.tree(), t.analysis().check(), d, list.ref(), i, i, "extractedPart");
                    if (r.ok()) {
                        LunexScript.Analysis again = LunexScript.analyze(r.text(), d);
                        assertFalse(again.hasErrors(), () -> again.diagnostics() + "\n" + r.text());
                        extracted++;
                    } else {
                        assertTrue(reasons.contains(r.reason()), () -> ex + " " + list.ref() + "[" + "]: " + r.reason() + " " + r.detail());
                        why.merge(r.reason(), 1, Integer::sum);
                    }
                }
            }
        }
        assertTrue(extracted >= 2, "切り出せた文の数 " + extracted + " " + why);
    }

    // ==========================================
    // 名前の変更
    // ==========================================

    private static Refactor.Result rename(String src, String oldName, int occurrence, String newName) {
        Target t = target(src, decls(src));
        int seen = 0;
        for (int i = 0; i < t.tree().size(); i++) {
            if (t.tree().node(i) instanceof Ast.Ident id && id.name.equals(oldName) && seen++ == occurrence) {
                return Refactor.rename(t.tree(), t.analysis().check(), decls(src), i, newName);
            }
        }
        throw new AssertionError("no " + oldName);
    }

    @Test
    void renameChangesTheDeclarationAndEveryReferenceOnly() {
        String src = """
                public class Program : MachineScript {
                    int helper(int x) => x + 1;

                    public override void Main() {
                        int total = 0;
                        int[] ns = [1, 2];
                        foreach (var item in ns) {
                            total += helper(item);
                        }
                        var o = { total: 1 };
                        Console.WriteLine(total + o.total);
                    }
                }
                """;
        Refactor.Result r = rename(src, "total", 1, "sum"); // 参照から
        assertTrue(r.ok(), r::reason);
        assertTrue(r.text().contains("int sum = 0;") && r.text().contains("sum += helper(item);") && r.text().contains("Console.WriteLine(sum + o.total);"), r.text());
        assertTrue(r.text().contains("{ total: 1 }"), "オブジェクトの鍵は変えない");
        assertEquals(run(src, x -> x.ticks(1)), run(r.text(), x -> x.ticks(1)));
        assertTrue(rename(src, "item", 0, "value").text().contains("helper(value)"));
        assertTrue(rename(src, "helper", 0, "plusOne").text().contains("total += plusOne(item);"));
        assertTrue(rename(src, "x", 0, "n").text().contains("int helper(int n) => n + 1;"));
        // 別の名前を隠す・隠される
        assertEquals("captured", rename(src, "item", 0, "total").reason(), "外側の total を隠す");
        assertEquals("captured", rename(src, "total", 0, "helper").reason(), "一番外側の helper を隠す");
        assertEquals("not_renamable", rename(src, "Main", 0, "Start").reason());
        assertEquals("not_renamable", rename(src, "Console", 0, "Out").reason());
        assertEquals("bad_name", rename(src, "total", 0, "for").reason());
        assertEquals(src.replace("\n\n\n", "\n\n"), rename(src, "total", 0, "total").text());
    }
}
