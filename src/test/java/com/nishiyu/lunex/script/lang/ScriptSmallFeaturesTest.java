package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.compile.Op;
import com.nishiyu.lunex.script.lang.edit.BlockEdit;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.Snapshot;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.types.Declarations;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PC-6h の小物: {@code char}・{@code ^1} と範囲・{@code default}・{@code nameof}・{@code !}・逐語的文字列と生文字列・{@code HashSet}・{@code Queue}・
 * {@code Stack}・{@code StringBuilder}・{@code Console.Write}。C# と同じ意味のものは {@link CSharpAgreementTest}・{@link CSharpRunTest} が本物の C# と
 * 比べる。ここでは Lunex だけが決めること（診断の種類・上限・記録の行・予算での中断・保存と復元・整形・ブロック・書き換え）を確かめる。
 */
class ScriptSmallFeaturesTest {

    private static final Limits BIG = Limits.DEFAULT.withTaskBudget(5_000_000).withInstanceBudget(5_000_000).withTickBudget(5_000_000);

    private static String program(String members, String body) {
        return "using System.Text;\npublic class Program : ComputerScript {\n" + members + "\npublic override void Main() {\n" + body + "\n}\n}\n";
    }

    private static List<String> codes(String members, String body) {
        List<String> out = new ArrayList<>();
        for (Diagnostic d : LunexScript.analyze(program(members, body), ScriptRunner.DECLS).diagnostics()) out.add(d.code().id());
        return out;
    }

    private static List<String> run(Limits limits, String members, String body) {
        ScriptRunner r = ScriptRunner.start(program(members, body), limits);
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
        for (String[] c : new String[][]{
                {"", "char c = '';", "char_literal"},
                {"", "char c = 'ab';", "char_literal"},
                {"", "char c = \"a\";", "type_mismatch"},
                {"", "char c = 65;", "type_mismatch"},
                {"", "string s = 'a';", "type_mismatch"},
                {"", "dynamic d = 'a';", "type_mismatch"},
                {"", "var c = (char)1.5;", "invalid_cast"},
                {"", "bool b = 'a' == \"a\";", null},
                {"", "string s = \"a\"; s[0] = 'b';", "string_read_only"},
                {"", "string s = \"a\"; s[^1] = 'b';", "string_read_only"},
                {"", "string n = \"a\"; var s = $@\"{n}\";", "unsupported_string"},
                {"", "string n = \"a\"; var s = $\"\"\"{n}\"\"\";", "unsupported_string"},
                {"", "var s = \"\"\"\n    a\n  b\n    \"\"\";", "raw_string_indent"},
                {"", "var s = \"\"\"\n    \"\"\";", "raw_string_empty"},
                {"", "var r = 1..3;", "index_range_place"},
                {"", "var i = ^1;", "index_range_place"},
                {"", "Dictionary<int, int> d = new(); var x = d[^1];", "index_range_type"},
                {"", "dynamic d = Json.Parse(\"[1]\"); var x = d[^1];", "index_range_type"},
                {"", "int[] a = [1]; int i = 0; var x = a[i..i + 1];", "range_needs_parentheses"},
                {"", "int[] a = [1]; a[0..1] = [2];", "range_assign"},
                {"", "var x = nameof(1 + 2);", "nameof_operand"},
                {"", "var x = nameof(missing);", "undeclared"},
                {"", "var x = default;", "default_needs_type"},
                {"", "Console.WriteLine(default);", "default_needs_type"},
                {"", "int n = true ? 1 : default;", "default_needs_type"},
                {"", "string s = default;", "possibly_null"},
                {"", "Console.WriteLine(null);", "null_argument"},
                {"", "new StringBuilder().Append(null!);", "null_argument"},
                {"", "string? s = null; var t = s!!;", "suppressed_twice"},
                {"", "HashSet<List<int>> h = new();", "set_element"},
                {"", "Queue<int> q = [1];", "collection_target"},
                {"", "var h = new HashSet<int>(); Console.WriteLine(h);", "type_mismatch"},
                {"", "Dictionary<Queue<int>, int> d = new();", "dictionary_key"}}) {
            cases.put(new String[]{c[0], c[1]}, c[2]);
        }
        List<String> wrong = new ArrayList<>();
        for (var e : cases.entrySet()) {
            List<String> got = codes(e.getKey()[0], e.getKey()[1]);
            if (e.getValue() == null ? got.isEmpty() : !got.equals(List.of(e.getValue()))) {
                wrong.add(e.getKey()[1] + " → " + got + "（期待: " + e.getValue() + "）");
            }
        }
        assertEquals(List.of(), wrong);
    }

    @Test
    void stringBuilderNeedsItsNamespace() {
        String src = program("", "var sb = new StringBuilder();").replace("using System.Text;\n", "");
        assertEquals(List.of("namespace_required"), LunexScript.analyze(src, ScriptRunner.DECLS).diagnostics().stream().map(d -> d.code().id()).toList());
        assertEquals(List.of(), codes("", "var sb = new StringBuilder();"));
    }

    @Test
    void conditionsForBehaviorTreesMayReadButNotChangeCollections() {
        Declarations decls = Declarations.standard().opaque("Node").namespace("Bt")
                .member("Bt", "Check", "Node (observe Func<bool> condition)").entry("Node ()", "AiScript").build();
        String head = "using System.Text;\npublic class Program : AiScript {\npublic override Node Main() {\nHashSet<int> h = [1]; Queue<int> q = new(); StringBuilder sb = new(); char c = 'a'; int[] a = [1];\n";
        for (String ok : List.of("h.Contains(1) && h.Count > 0", "q.Count == 0 && !q.Contains(1)", "sb.Length == 0", "c == 'a' && char.IsLetter(c)", "a[^1] == 1 && a[..1].Length == 1",
                "nameof(h) == \"h\" && default(int) == 0", "h.Any(x => x > 0)")) {
            assertEquals(List.of(), LunexScript.analyze(head + "return Bt.Check(() => " + ok + ");\n}\n}\n", decls).diagnostics().stream().map(d -> d.code().id()).toList(), ok);
        }
        for (String bad : List.of("h.Add(1)", "h.Remove(1)", "q.Dequeue() == 1", "q.TryDequeue(out var x)", "sb.Append(1).Length > 0", "c++ == 'a'")) {
            assertFalse(LunexScript.analyze(head + "return Bt.Check(() => " + bad + ");\n}\n}\n", decls).diagnostics().isEmpty(), bad);
        }
    }

    // ==========================================
    // 実行
    // ==========================================

    @Test
    void consoleWriteIsLoggedOneLineAtATime() {
        assertEquals(List.of("ab", "cd", "tail"), run(BIG, "", "Console.Write(\"a\"); Console.Write(\"b\\nc\"); Console.WriteLine(\"d\"); Console.Write(\"tail\");"));
        // 誤りの前に、書きかけの行を渡す
        assertEquals(List.of("x", "!null_reference"), run(BIG, "", "Console.Write(\"x\"); string? s = null; Console.WriteLine(s!.Length);"));
        // 待つと、そこまでを 1 行にする（C# は同じ行に続く）
        ScriptRunner r = ScriptRunner.start(program("async Task F() { Console.Write(\"a\"); await Wait(2); Console.WriteLine(\"b\"); }", "F(); Console.Write(\"c\");"));
        r.ticks(5);
        assertEquals(List.of("ac", "b"), r.logs);
        // 長すぎる行は、上限の手前で分ける
        List<String> lines = run(BIG, "", "for (int i = 0; i < 300; i++) Console.Write(\"0123456789\".PadLeft(10000, '-'));");
        assertTrue(lines.size() > 1 && lines.stream().allMatch(l -> l.length() <= Limits.DEFAULT.maxStringLength()));
        assertEquals(3_000_000, lines.stream().mapToInt(String::length).sum());
    }

    @Test
    void anUnfinishedLineSurvivesBudgetsAndSaves() {
        String src = program("", "for (int i = 0; i < 20; i++) Console.Write($\"{i} \"); Console.WriteLine(\"end\"); Console.Write(\"last\");");
        for (boolean save : new boolean[]{false, true}) {
            ScriptRunner r = ScriptRunner.start(src, Limits.DEFAULT.withTaskBudget(7).withInstanceBudget(7));
            for (int i = 0; i < 200; i++) {
                r.ticks(1);
                if (save) r.saveAndRestore();
            }
            assertEquals(List.of("0 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 end", "last"), r.logs);
        }
    }

    @Test
    void sizesAreLimited() {
        String guard = "try { while (true) %s } catch (Exception) { Console.WriteLine(\"caught\"); }";
        assertEquals(List.of("!string_too_long"), run(BIG, "StringBuilder sb = new(\"aaaaaaaa\");", guard.formatted("sb.Append(sb);")));
        assertEquals(List.of("!string_too_long"), run(BIG, "StringBuilder sb = new();", guard.formatted("sb.Append('a', 100000);")));
        assertEquals(List.of("!string_too_long"), run(BIG, "StringBuilder sb = new(\"aaaaaaaa\");", guard.formatted("sb.Replace(\"a\", \"aaaaaaaa\");")));
        assertEquals(List.of("!string_too_long"), run(BIG, "StringBuilder sb = new(\"aaaaaaaa\");", guard.formatted("sb.Insert(0, sb.ToString());")));
        Limits small = BIG.withMaxCollectionSize(1000);
        assertEquals(List.of("!collection_too_large"), run(small, "Queue<int> q = new();", guard.formatted("q.Enqueue(1);")));
        assertEquals(List.of("!collection_too_large"), run(small, "Stack<int> q = new();", guard.formatted("q.Push(1);")));
        assertEquals(List.of("!collection_too_large"), run(small, "HashSet<int> h = new(); int i = 0;", guard.formatted("h.Add(i++);")));
        assertEquals(List.of("!collection_too_large"), run(small, "HashSet<int> h = new([1]);", guard.formatted("h.UnionWith(h.Select(x => x + h.Count).ToList());")));
        assertEquals(List.of("!collection_too_large"), run(small, "HashSet<int> h = new(); int i = 0; IEnumerable<int> L; ".replace(" IEnumerable<int> L;", "")
                + "List<int> l = [1];", guard.formatted("{ h.UnionWith(l.Select(x => x + i)); i++; }")));
    }

    @Test
    void theGuideExamplePrintsWhatTheGuideSays() throws java.io.IOException {
        String src = ScriptTestSupport.docExamples().stream().map(ScriptTestSupport.DocExample::code).filter(c -> c.contains("class Route")).findFirst().orElseThrow();
        ScriptRunner r = ScriptRunner.start(src);
        r.ticks(5);
        assertEquals(List.of("down, right, down, then R"), r.logs);
    }

    @Test
    void emptyCollectionsNameThemselves() {
        ScriptRunner r = ScriptRunner.start(program("", "Stack<int> s = new(); s.Pop();"));
        r.ticks(1);
        assertTrue(r.reported.get(0).describe(r.program.source()).contains("Stack"), r.reported.get(0).describe(r.program.source()));
        assertEquals("InvalidOperationException", r.reported.get(0).code().exception());
    }

    // ==========================================
    // 中断・保存
    // ==========================================

    private static final String HEAVY = program("""
            HashSet<string> names = [];
            HashSet<int> shared = [5, 6, 7, 8, 9];
            Queue<(int N, char C)> work = new();
            Stack<List<int>> undo = new();
            StringBuilder text = new();
            char last;
            int Slow(int x) { int n = 0; for (int i = 0; i < 4; i++) n += i; last = (char)('a' + x % 26); return x + n - 6; }
            async Task Fill() {
                for (char c = 'a'; c <= 'f'; c++) { work.Enqueue((c - 'a', c)); await Wait(1); }
            }
            async Task Run() {
                await Fill();
                while (work.TryDequeue(out var item)) {
                    names.Add($"{item.C}{item.N}");
                    text.Append(item.C).Append('-', item.N);
                    if (item.N % 2 == 0) { undo.Push([item.N, item.N * 2]); await Wait(1); }
                }
                foreach (var n in names) { Console.Write(n[^1]); Console.Write(n[..1]); await Wait(1); if (n == "c2") names.Remove("d3"); }
                Console.WriteLine($"|{text}|{text.Length}|{last}");
                HashSet<int> a = new(new List<int>([9, 1, 2, 3, 4, 5, 6]).Select(Slow));
                a.Remove(2); a.ExceptWith(new List<int>([1, 1, 77]).Select(Slow)); a.UnionWith(new List<int>([30, 31, 9]).Where(x => Slow(x) > 0));
                Console.WriteLine(string.Join(",", a));
                a.IntersectWith(new List<int>([31, 3, 9, 100, 9]).Select(Slow)); a.Add(12);
                Console.WriteLine(string.Join(",", a) + " " + last);
                var same = a; same.Add(50); Console.WriteLine(a.Count == same.Count && a == same);
                var q = new Queue<int>(a.Select(Slow)); var s = new Stack<int>(q.Where(x => Slow(x) != 9)); q.Dequeue();
                Console.WriteLine(string.Join(" ", q) + " / " + string.Join(" ", s) + " / " + string.Join(" ", undo.Select(l => l[^1])));
                while (undo.Count > 0) { var l = undo.Pop(); l.Add(Slow(l[^1])); int[] part = l.ToArray()[1..]; Console.WriteLine(string.Join(",", part) + "abcdef"[(part[^1] % 6)..^0]); }
                var lone = "\\ud83d\\ude00"; char hi = lone[0]; string half = "" + hi; await Wait(1); Console.WriteLine($"{(int)half[0]} {(half + lone[1]) == lone}");
                foreach (var c in lone + "xy") { await Wait(1); Console.Write((int)c); Console.Write(' '); }
                Console.WriteLine();
                try { foreach (var x in shared) { await Wait(1); shared.Add(x + 100); } } catch (InvalidOperationException) { Console.WriteLine("changed"); }
                foreach (var x in shared.OrderByDescending(Slow).Take(3)) Console.WriteLine(x);
            }
            """.replace("\\\\u", "\\u"), "Run();");

    private static List<String> expected() {
        ScriptRunner whole = ScriptRunner.start(HEAVY, BIG);
        whole.ticks(60);
        assertEquals(List.of(), whole.errorIds());
        assertEquals("55357 True", whole.logs.stream().filter(l -> l.startsWith("55357")).findFirst().orElse(null), whole.logs.toString());
        assertEquals(List.of("changed", "105", "9", "8"), whole.logs.subList(whole.logs.size() - 4, whole.logs.size()));
        return whole.logs;
    }

    /** 待ちをまたぐ書きかけの行の切れ目は、予算によらず同じ（続きを動かすタスクがある間は切らない）。 */
    @Test
    void budgetInterruptionsGiveTheSameResult() {
        List<String> whole = expected();
        for (int budget : new int[]{1, 3, 7, 20}) {
            ScriptRunner r = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(budget).withInstanceBudget(budget));
            r.ticks(9000);
            assertEquals(List.of(), r.errorIds(), "予算 " + budget);
            assertEquals(whole, r.logs, "予算 " + budget);
        }
    }

    @Test
    void savingAnywhereKeepsGoing() {
        List<String> whole = expected();
        for (int budget : new int[]{1, 5}) {
            ScriptRunner r = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(budget).withInstanceBudget(budget));
            for (int i = 0; i < 7000 && r.logs.size() < whole.size(); i++) {
                r.ticks(1);
                r.saveAndRestore(); // 1 命令ごと。集まりの列挙・LINQ を渡した UnionWith などの途中・書きかけの行
            }
            assertEquals(List.of(), r.errorIds(), "予算 " + budget);
            assertEquals(whole, r.logs, "予算 " + budget);
        }
    }

    @Test
    void theOrderOfASetSurvivesARestore() {
        ScriptRunner r = ScriptRunner.start(program("HashSet<int> h = new(); StringBuilder a = new(\"x\"); StringBuilder b = new();", """
                for (int i = 0; i < 10; i++) h.Add(i);
                h.Remove(3); h.Remove(7); h.Remove(5); b = a;
                Ping += v => { h.Add(v); a.Append(v); Console.WriteLine(string.Join(",", h) + " " + b); };
                """));
        r.ticks(1);
        r.saveAndRestore();
        r.dispatch("Ping", 20);
        r.dispatch("Ping", 21);
        r.ticks(1);
        assertEquals(List.of("0,1,2,3".replace("3", "4") + ",20,6,8,9 x20", "0,1,2,4,20,6,21,8,9 x2021"), r.logs);
    }

    @Test
    void corruptedSnapshotsAreRejectedOrStillSafe() {
        ScriptRunner r = ScriptRunner.start(HEAVY, Limits.DEFAULT.withTaskBudget(9).withInstanceBudget(9));
        r.ticks(120);
        byte[] data = r.inst.save();
        Random rnd = new Random(7);
        for (int i = 0; i < 1500; i++) {
            byte[] broken = data.clone();
            for (int k = 0; k <= rnd.nextInt(3); k++) broken[rnd.nextInt(broken.length)] = (byte) rnd.nextInt(256);
            Snapshot.Result res = com.nishiyu.lunex.script.lang.run.ScriptInstance.restore(r.program, r.natives, r, r.limits, broken);
            assertNotNull(res); // 例外を投げず、拒むか復元する
        }
    }

    @Test
    void theProgramIdFollowsTheMeaning() {
        String id = ScriptRunner.compile(program("", "int[] a = [1, 2]; Console.WriteLine(a[^1]);")).id();
        assertEquals(id, ScriptRunner.compile(program("", "int[] a = [1, 2]; Console.WriteLine( a[ ^1 ] ); // 同じ")).id());
        assertNotEquals(id, ScriptRunner.compile(program("", "int[] a = [1, 2]; Console.WriteLine(a[^2]);")).id());
        assertNotEquals(ScriptRunner.compile(program("", "Console.WriteLine('a');")).id(), ScriptRunner.compile(program("", "Console.WriteLine(\"a\");")).id());
        assertEquals(102, Op.COUNT);
        assertEquals(11, CompiledProgram.LANGUAGE_VERSION);
    }

    // ==========================================
    // 整形・編集
    // ==========================================

    @Test
    void formatterWritesTheNewSyntax() {
        String out = ScriptTestSupport.assertRoundTrip(program("", """
                char c='\\'';char q='"';char n='\\n';
                int[] a=[1,2,3];
                var b=a[ ^ 1 ];var d=a[ 1 .. ];var e=a[ (b+1) .. ^ 1 ];var f=a[..];var g=a[(1)..(2)];
                int x=default ( int );string? s=default;
                Console.WriteLine( nameof ( a.Length ) );
                Console.WriteLine(s ! .Length);
                Console.WriteLine(@"a\\""b");
                Console.WriteLine(\"""a "b" \\n\""");
                var t = \"""
                      raw
                        text
                      \""";
                """.replace("\\\\", "\\")));
        for (String line : List.of("char c = '\\'';", "char q = '\"';", "char n = '\\n';", "var b = a[^1];", "var d = a[1..];", "var e = a[(b + 1)..^1];", "var f = a[..];",
                "var g = a[1..2];", "int x = default(int);", "string? s = default;", "nameof(a.Length)", "s!.Length", "@\"a\\\"\"b\"", "\"\"\"a \"b\" \\n\"\"\"")) {
            assertTrue(out.contains(line), line + "\n" + out);
        }
        assertTrue(ScriptRunner.start(out.replace("Console.WriteLine(s!.Length);", "").replace("t = \"\"\"", "t = \"\"\"")).program != null);
    }

    private static List<String> complete(String src) {
        int at = src.indexOf('|');
        return Completion.complete(Source.of(src.substring(0, at) + src.substring(at + 1)), at, ScriptRunner.DECLS).items().stream().map(Completion.Item::label).toList();
    }

    @Test
    void completionAndHoverKnowTheNewTypes() {
        assertTrue(complete(program("", "HashSet<int> h = new(); h.|")).containsAll(List.of("Add", "Remove", "Contains", "UnionWith", "Count", "Where")));
        assertTrue(complete(program("", "Queue<int> q = new(); q.|")).containsAll(List.of("Enqueue", "Dequeue", "TryDequeue", "Peek")));
        assertFalse(complete(program("", "Queue<int> q = new(); q.|")).contains("Push"));
        assertTrue(complete(program("", "Stack<int> q = new(); q.|")).containsAll(List.of("Push", "Pop", "TryPop")));
        assertTrue(complete(program("", "var sb = new StringBuilder(); sb.|")).containsAll(List.of("Append", "AppendLine", "Length", "ToString")));
        assertTrue(complete(program("", "char.|")).containsAll(List.of("IsDigit", "ToUpper")));
        assertTrue(complete(program("", "Console.|")).contains("Write"));
        assertTrue(complete(program("", "|")).containsAll(List.of("char", "nameof", "default", "HashSet", "Queue", "Stack", "StringBuilder")));
        assertTrue(complete(program("", "int[] a = [1]; int i = 0; var x = a[^|];")).contains("i"));
        assertEquals(List.of(), complete(program("", "char c = '|';")));
        assertEquals(List.of(), complete(program("", "var s = @\"a |\";")));
        String src = program("", "char letter = 'a'; HashSet<char> set = [letter]; Console.WriteLine(nameof(set) + letter);");
        assertEquals("char", Hover.at(Source.of(src), src.indexOf("letter ="), ScriptRunner.DECLS).type());
        assertEquals("HashSet<char>", Hover.at(Source.of(src), src.indexOf("set)"), ScriptRunner.DECLS).type());
    }

    private static BlockTree tree(String src, LunexScript.Analysis[] out) {
        out[0] = LunexScript.analyze(src, ScriptRunner.DECLS);
        assertEquals(List.of(), out[0].diagnostics());
        return BlockTree.of(out[0].syntax());
    }

    @Test
    void renamingAndExtracting() {
        LunexScript.Analysis[] a = new LunexScript.Analysis[1];
        String src = program("", "char c = 'a';\nHashSet<char> seen = [c];\nseen.Add(c);\nConsole.WriteLine(nameof(seen) + seen.Count);");
        BlockTree tree = tree(src, a);
        int seen = -1;
        for (int i = 0; i < tree.size() && seen < 0; i++) if (tree.node(i) instanceof Ast.Ident id && id.name.equals("seen")) seen = i;
        String renamed = Refactor.rename(tree, a[0].check(), ScriptRunner.DECLS, seen, "found").text();
        assertTrue(renamed.contains("nameof(found) + found.Count"), renamed); // nameof の中も変わる
        BlockTree.StmtList body = tree.lists().stream().filter(l -> l.items().size() == 4).findFirst().orElseThrow();
        Refactor.Result r = Refactor.extract(tree, a[0].check(), ScriptRunner.DECLS, body.ref(), 2, 3, "Show");
        assertTrue(r.ok() && r.text().contains("void Show(HashSet<char> seen, char c)"), r.reason() + " " + r.detail() + r.text());
    }

    private static int nodeOf(BlockTree tree, Class<? extends Ast.Node> kind, int nth) {
        for (int i = 0; i < tree.size(); i++) if (kind.isInstance(tree.node(i)) && nth-- == 0) return i;
        throw new AssertionError(kind);
    }

    @Test
    void blocksShowAndEditTheNewSyntax() {
        LunexScript.Analysis[] a = new LunexScript.Analysis[1];
        String src = program("", "int[] xs = [1, 2, 3];\nchar c = 'a';\nstring? s = null;\nConsole.WriteLine(xs[^1]);\nConsole.WriteLine(xs[1..^1].Length);\nConsole.WriteLine(nameof(xs.Length) + default(int) + s!.Length + @\"\\x\");");
        BlockTree tree = tree(src, a);
        String text = flatten(BlockView.build(tree, a[0].check()), new ArrayList<>());
        for (String part : List.of("char c = 'a'", "xs [ ^ 1 ]", "xs [ 1 .. ^ 1 ]", "nameof ( xs.Length )", "default ( int )", "s ! . Length", "@\"\\x\"")) assertTrue(text.contains(part), part + "\n" + text);
        int index = tree.id(((Ast.Index) tree.node(nodeOf(tree, Ast.Index.class, 0))).index);
        assertTrue(BlockEdit.apply(tree, new BlockEdit.Replace(index, "^2")).text().contains("xs[^2]"));
        assertTrue(BlockEdit.apply(tree, new BlockEdit.Replace(index, "0")).text().contains("xs[0]"));
        assertTrue(BlockEdit.apply(tree, new BlockEdit.Replace(index, "..2")).text().contains("xs[..2]"));
        Ast.RangeExpr range = (Ast.RangeExpr) tree.node(nodeOf(tree, Ast.RangeExpr.class, 0));
        assertTrue(BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(range.start), "0 + 1")).text().contains("xs[(0 + 1)..^1]"));
        assertTrue(BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(range.end), "^2")).text().contains("xs[1..^2]"));
        assertTrue(BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(range.end), "2")).text().contains("xs[1..2]"));
        assertFalse(BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(range.end), "^2..^1")).ok());
        assertFalse(BlockEdit.apply(tree, new BlockEdit.Replace(index, "1], xs[2")).ok());
        Ast.NameOf name = (Ast.NameOf) tree.node(nodeOf(tree, Ast.NameOf.class, 0));
        assertTrue(BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(name.target), "c")).text().contains("nameof(c)"));
        assertFalse(BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(name.target), "1 + 1")).ok());
        assertFalse(BlockEdit.apply(tree, new BlockEdit.Replace(tree.id(range), "^1")).text() == null);
        assertFalse(BlockEdit.apply(tree, new BlockEdit.Replace(nodeOf(tree, Ast.CharLit.class, 0), "^1")).ok());
        assertTrue(BlockEdit.apply(tree, new BlockEdit.Replace(nodeOf(tree, Ast.CharLit.class, 0), "'z'")).text().contains("char c = 'z';"));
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
