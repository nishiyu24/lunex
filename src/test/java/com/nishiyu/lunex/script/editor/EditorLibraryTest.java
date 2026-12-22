package com.nishiyu.lunex.script.editor;

import com.google.gson.JsonObject;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.edit.BlockDrop;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.SignatureEdit;
import com.nishiyu.lunex.script.lang.edit.RootLayout;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** 補助クラスのあるワークスペースのエディタ（PC-7b）: 開く・検査・保存と影響の一覧・ファイルをまたぐ名前の変更。ブラウザとゲーム内の両方。 */
class EditorLibraryTest {

    private static final ScriptLedger LEDGER = ScriptLedger.fromRegistries();
    private static final EditorEngine ENGINE = new EditorEngine(() -> LEDGER);

    private static final String STORAGE = """
            public static class Storage {
                public const int Max = 64;

                public static int Half(int n) {
                    return n / 2;
                }
            }
            """;

    private static String program(String host, String body) {
        String main = host.equals("MobScript") ? "async Task Main(Mob mob)" : "void Main()";
        return LunexScript.format(Source.of("public class Program : " + host + " {\n public override " + main + " {\n" + body + "\n}\n}\n"));
    }

    private static final String USER = program("MachineScript", "Console.WriteLine(Storage.Half(Storage.Max));");
    private static final String PANEL = program("ScreenScript", "Console.WriteLine(Storage.Max);");
    private static final String OTHER = program("MachineScript", "Console.WriteLine(1);");

    private final ScriptEditorServiceTest.MemoryStore store = new ScriptEditorServiceTest.MemoryStore();
    private final ArrayDeque<Runnable> work = new ArrayDeque<>();
    private final EditorDrafts drafts = new EditorDrafts();
    private EditorController editor;

    @BeforeEach
    void setUp() {
        store.files.putAll(Map.of("ws1/a.cs", USER, "ws1/panel.cs", PANEL, "ws1/other.cs", OTHER, "ws1/lib/Storage.cs", STORAGE));
        editor = new EditorController(new EditorController.Services(ENGINE, store, new EditorFiles(new EditorFiles.Backend() {
            @Override
            public Map<String, List<String>> workspaces() {
                return Map.of();
            }

            @Override
            public String load(String fullName) {
                return "";
            }

            @Override
            public void save(String fullName, String text) {
            }

            @Override
            public void delete(String fullName) {
                store.files.remove(fullName);
            }
        }), drafts, work::add, work::add, (task, delay) -> {
            work.add(task);
            return () -> work.remove(task);
        }, RootLayout.ESTIMATE, 200), new EditorSession(EditorSession.Kind.MACHINE, "ws1", ""), "world");
    }

    private <T> T done(CompletableFuture<T> f) {
        settle();
        assertTrue(f.isDone(), "終わっていない");
        return f.join();
    }

    private void settle() {
        while (!work.isEmpty()) work.poll().run();
    }

    private EditorController.Document open(String id) {
        EditorController.Opened o = done(editor.open(id, ""));
        assertTrue(o.ok(), o.reason());
        return o.doc();
    }

    private static int ident(String text, String name, int n) {
        BlockTree t = EditorEngine.tree("x.cs", text);
        for (int i = 0; i < t.size(); i++) if (t.node(i) instanceof Ast.Ident id && id.name.equals(name) && n-- == 0) return i;
        throw new AssertionError(name);
    }

    private static List<String> names(List<EditorEngine.Affected> list) {
        return list.stream().map(EditorEngine.Affected::path).toList();
    }

    // ==========================================
    // 影響の一覧
    // ==========================================

    private static EditorEngine.Target target(String workspace, HostKind host, String path, Source... files) {
        ScriptLedger.Context ctx = new ScriptLedger.Context(host, LEDGER.knownFeatures(), java.util.EnumSet.allOf(com.nishiyu.lunex.script.lang.decl.Permission.class));
        return new EditorEngine.Target(ctx, workspace, path, EditorEngine.usable(workspace, List.of(files)));
    }

    @Test
    void affectedProgramsAreThoseWhoseCompiledContentChanges() {
        Source deep = new Source("Deep.cs", "public static class Deep {\n    public static int Go() => Storage.Half(9);\n}\n");
        EditorEngine.Target t = target("ws1", HostKind.MACHINE, "lib/Storage.cs", new Source("a.cs", USER), new Source("panel.cs", PANEL), new Source("other.cs", OTHER),
                new Source("lib/Storage.cs", STORAGE), deep, new Source("deep_user.cs", program("MachineScript", "Console.WriteLine(Deep.Go());")),
                new Source("bot.cs", program("MobScript", "Console.WriteLine(Storage.Max);")),
                new Source("wrong.cs", program("MachineScript", "Console.WriteLine(Storage.Missing);")));
        List<EditorEngine.Affected> all = ENGINE.affected(t, STORAGE.replace("n / 2", "n / 2 + 1"));
        // 使う補助クラスの中身は、使っていないメソッドも含めてプログラムの ID に入る（B2.12）
        assertEquals(List.of("a.cs", "bot.cs", "deep_user.cs", "panel.cs"), names(all), "ほかの補助クラスを通して使うもの・ホストの違うものも。前から動かないものは出さない");
        assertTrue(all.stream().allMatch(a -> a.error() == null));
        assertEquals(List.of(), ENGINE.affected(t, "// 注\n" + STORAGE), "コメントだけの変更");
        assertEquals(List.of(), ENGINE.affected(t, STORAGE), "同じ内容");

        List<EditorEngine.Affected> gone = ENGINE.affected(t, STORAGE.replace("Half", "HalfOf"));
        assertEquals(List.of("a.cs", "deep_user.cs"), names(gone), "使っていないメソッドの名前だけなら、画面とモブの状態は戻せる");
        assertTrue(gone.get(0).at().startsWith("3:"), gone.get(0).at());
        assertTrue(gone.get(1).at().startsWith("Deep.cs:2:"), "補助クラスの中で誤りになる: " + gone.get(1).at());
        assertEquals(4, ENGINE.affected(t, null).size(), "消したとき");
    }

    @Test
    void sharedAiLibrariesLiveInTheirFolder() {
        Source rules = new Source("lib/target_rules.cs", "public static class TargetRules {\n    public static bool Near(double d) => d < 8;\n}\n");
        Source guard = new Source("guard.cs", "public class Program : AiScript {\n    public override Node Main(Mob mob) {\n        bool near = TargetRules.Near(3);\n        return Bt.Run(() => mob.LookAround());\n    }\n}\n");
        EditorEngine.Target lib = target("lunex_ai", HostKind.AI, "lib/target_rules.cs", rules, guard);
        assertEquals("", ENGINE.check(lib, rules.text()).reason());
        assertEquals(List.of("guard.cs"), names(ENGINE.affected(lib, rules.text().replace("< 8", "< 9"))));
        assertEquals("", ENGINE.check(target("lunex_ai", HostKind.AI, "guard.cs", rules, guard), guard.text()).reason());
        // lib/ の外の補助クラスは、AI の定義として読まれるので保存できない。使う側からも見えない
        assertEquals("errors", ENGINE.check(target("lunex_ai", HostKind.AI, "target_rules.cs", guard), rules.text()).reason());
        assertEquals("errors", ENGINE.check(target("lunex_ai", HostKind.AI, "guard.cs", new Source("target_rules.cs", rules.text())), guard.text()).reason());
        // lib/ の中のプログラムは保存できない
        assertEquals("errors", ENGINE.check(target("lunex_ai", HostKind.AI, "lib/guard.cs", rules), guard.text()).reason());
    }

    @Test
    void helpersThatUseEachOtherCanBeFixedOneAtATime() {
        String even = "public static class Even {\n    public static bool Is(int n) => n == 0 || Odd.Is(n - 1);\n}\n";
        String odd = "public static class Odd {\n    public static bool Is(int n) => n != 0 && Even.Is(n - 1);\n}\n";
        String next = even.replace("Is(int n)", "Is(int n, bool strict)");
        EditorEngine.Target t = target("ws1", HostKind.MACHINE, "Even.cs", new Source("Even.cs", even), new Source("Odd.cs", odd));
        assertEquals("", ENGINE.check(t, next).reason(), "Odd の誤りは、Even の保存を止めない");
        assertEquals(List.of("library_errors"), ENGINE.analyze(t, next, false).diagnostics().stream().map(d -> d.code().id()).toList(), "知らせはする");
        assertEquals("errors", ENGINE.check(t, next.replace("n == 0", "n == \"\"")).reason());
        // プログラムは、使う補助クラスに誤りがあれば動かないので保存しない
        EditorEngine.Target user = target("ws1", HostKind.MACHINE, "a.cs", new Source("Even.cs", next), new Source("Odd.cs", odd));
        assertEquals("errors", ENGINE.check(user, program("MachineScript", "Console.WriteLine(Odd.Is(3));")).reason());
    }

    @Test
    void newFilesInTheLibraryFolderStartAsHelperClasses() {
        for (String path : List.of("lib/target_rules.cs", "lib/Storage.cs", "lib/a/x-y.cs", "lib/9.cs", "lib/日本.cs")) {
            String text = ScriptEditorService.template(HostKind.MACHINE, path);
            if (path.contains("9") || path.contains("日本")) continue; // 名前にできないファイルは、診断で知らせる
            EditorEngine.Checked c = ENGINE.check(target("ws1", HostKind.MACHINE, path), text);
            assertEquals("", c.reason(), path + ": " + c.analysis().diagnostics());
            assertEquals(text, c.formatted());
        }
        assertTrue(ScriptEditorService.template(HostKind.AI, "lib/target_rules.cs").contains("class TargetRules "));
        assertEquals(ScriptEditorService.template(HostKind.MACHINE), ScriptEditorService.template(HostKind.MACHINE, "library.cs"));
    }

    // ==========================================
    // ゲーム内の層
    // ==========================================

    @Test
    void savingAHelperReportsProgramsAndRechecksOpenOnes() {
        EditorController.Document user = open("ws1/a.cs");
        assertEquals(List.of(), user.diagnostics());
        EditorController.Document lib = open("ws1/lib/Storage.cs");
        assertEquals(List.of(), lib.diagnostics());
        editor.edit("ws1/lib/Storage.cs", STORAGE.replace("Half", "HalfOf").replace("64", "32"));
        settle();
        assertEquals(List.of("a.cs", "panel.cs"), names(done(editor.affected("ws1/lib/Storage.cs"))), "保存の前に分かる");
        assertEquals(List.of(), user.diagnostics(), "まだ保存していない");
        EditorController.SaveResult r = done(editor.save("ws1/lib/Storage.cs"));
        assertTrue(r.ok(), r.reason());
        assertEquals(List.of("a.cs", "panel.cs"), names(r.affected()));
        assertNotNull(r.affected().get(0).error());
        assertNull(r.affected().get(1).error(), "Max だけを使う画面は動く");
        assertEquals(1, user.diagnostics().size(), "開いているプログラムを調べ直す");
        assertEquals(List.of(), done(editor.save("ws1/lib/Storage.cs")).affected(), "変わらなければ影響もない");

        // 別の人が補助クラスを直した後の保存は、新しい内容で検査する
        store.files.put("ws1/lib/Storage.cs", STORAGE);
        editor.edit("ws1/a.cs", USER.replace("Storage.Max", "8"));
        settle();
        assertTrue(done(editor.save("ws1/a.cs")).ok());
        assertEquals(List.of(), user.diagnostics());

        editor.delete("ws1/lib/Storage.cs");
        settle();
        assertFalse(user.diagnostics().isEmpty(), "消すと、使っているプログラムは誤りになる");
    }

    @Test
    void renamingAcrossFilesAsksFirstAndSavesTogether() {
        EditorController.Document user = open("ws1/a.cs");
        EditorController.Document lib = open("ws1/lib/Storage.cs");
        int half = ident(STORAGE, "Half", 0);
        EditorController.Edited ask = done(editor.rename("ws1/lib/Storage.cs", half, "HalfOf"));
        assertEquals("other_files", ask.reason());
        assertEquals("a.cs", ask.detail());
        assertEquals(List.of(), store.saves);

        RootLayout.Point at = new RootLayout.Point(700, 300);
        int method = lib.roots().stream().filter(x -> x.key().contains("Half")).findFirst().orElseThrow().node();
        assertTrue(done(editor.drop("ws1/lib/Storage.cs", new com.nishiyu.lunex.script.lang.edit.BlockDrop.Existing(method),
                new com.nishiyu.lunex.script.lang.edit.BlockDrop.Canvas(at.x(), at.y()))).ok());

        EditorController.Edited r = done(editor.renameEverywhere("ws1/lib/Storage.cs", half, "HalfOf"));
        assertTrue(r.ok(), r.reason() + r.detail());
        assertEquals(Set.of("ws1/a.cs", "ws1/lib/Storage.cs"), Set.copyOf(store.saves));
        assertEquals(USER.replace("Half", "HalfOf"), store.files.get("ws1/a.cs"));
        assertEquals(STORAGE.replace("Half", "HalfOf"), store.files.get("ws1/lib/Storage.cs"));
        for (EditorController.Document d : List.of(user, lib)) {
            assertFalse(d.isDirty(), "保存した内容と同じ");
            assertEquals(store.files.get(d.id()), d.text());
            assertEquals(ProgramFiles.revision(d.text()), d.baseRevision());
            assertEquals(List.of(), d.diagnostics());
        }
        String key = lib.roots().stream().filter(x -> x.key().contains("HalfOf")).findFirst().orElseThrow().key();
        assertEquals(at, lib.layout().at(key), "根の座標を引き継ぐ");
        // 続けて保存できる（版が合っている）
        assertTrue(done(editor.save("ws1/a.cs")).ok());
    }

    @Test
    void renamingAcrossFilesChangesNothingWhenItCannotBeCertain() {
        EditorController.Document user = open("ws1/a.cs");
        open("ws1/lib/Storage.cs");
        int half = ident(STORAGE, "Half", 0);
        editor.edit("ws1/a.cs", USER.replace("Console.WriteLine(", "Console.WriteLine(1 + "));
        settle();
        EditorController.Edited unsaved = done(editor.renameEverywhere("ws1/lib/Storage.cs", half, "HalfOf"));
        assertEquals("unsaved", unsaved.reason());
        assertEquals("a.cs", unsaved.detail());
        assertEquals(List.of(), store.saves);
        assertTrue(user.isDirty(), "入力は残る");

        assertTrue(done(editor.save("ws1/a.cs")).ok());
        store.saves.clear();
        store.hang = true;
        CompletableFuture<EditorController.Edited> f = editor.renameEverywhere("ws1/lib/Storage.cs", half, "HalfOf");
        settle();
        assertFalse(f.isDone());
        assertEquals("busy", done(editor.save("ws1/a.cs")).reason(), "まとめて保存している間は、ほかの保存をしない");
        long limit = System.currentTimeMillis() + 5000;
        while (!f.isDone() && System.currentTimeMillis() < limit) {
            settle();
            Thread.onSpinWait();
        }
        assertEquals("unknown", f.join().reason());
        store.hang = false;
        assertEquals(List.of(), store.saves);
        assertEquals("captured", done(editor.renameEverywhere("ws1/lib/Storage.cs", half, "Max")).reason());
        assertTrue(done(editor.renameEverywhere("ws1/lib/Storage.cs", half, "HalfOf")).ok(), "やり直せる");
    }

    // ==========================================
    // 補助クラスの自作ブロック（PC-7c）
    // ==========================================

    private static final String WALK = """
            public static class Walk {
                public enum Side { Left, Right }

                [Block("{who} が {times} 歩進む")]
                public static async Task<bool> Go(Mob who, int times) {
                    for (int i = 0; i < times; i++) {
                        await who.Forward();
                    }
                    return true;
                }

                [Block("{side} を向く")]
                internal static void Face(Side side) {
                }

                [Block("内側")]
                private static void Inner() {
                }

                public static void NoLabel() {
                }
            }
            """;

    private static List<String> labels(List<BlockPalette.Item> items) {
        return items.stream().map(i -> i.group() + ":" + i.label()).toList();
    }

    private static List<String> shared(HostKind host, String path, String text, Source... files) {
        return labels(ENGINE.analyze(target("ws1", host, path, files), text, true).own());
    }

    @Test
    void helperBlocksAreOfferedWhereTheyWork() {
        String bot = program("MobScript", "Console.WriteLine(1);");
        Source walk = new Source("lib/Walk.cs", WALK);
        Source tools = new Source("Tools.cs", "public static class Tools {\n    [Block(\"鳴らす\")]\n    public static void Ring() {\n        Console.WriteLine(\"a\");\n    }\n}\n");
        assertEquals(List.of("Tools:Tools.Ring", "Walk:Walk.Go", "Walk:Walk.Face"), shared(HostKind.MOB, "bot.cs", bot, walk, tools), "まだ使っていない補助クラスも。private とラベルのないものは出さない");
        assertEquals(List.of("Tools:Tools.Ring"), shared(HostKind.MACHINE, "m.cs", OTHER, walk, tools), "モブの API を使う補助クラスは、マシンでは動かない");
        assertEquals(List.of("Tools:Tools.Ring"), shared(HostKind.MOB, "bot.cs", bot, new Source("lib/Walk.cs", WALK.replace("return true", "return 1")), tools), "誤りのある補助クラス");
        assertEquals(List.of("Tools:Tools.Ring"), shared(HostKind.MOB, "bot.cs", bot, walk, tools, new Source("Walk.cs", WALK)), "2 つある補助クラス");
        assertEquals(List.of("own:Go", "own:Face", "own:Inner", "Tools:Tools.Ring"), shared(HostKind.MOB, "lib/Walk.cs", WALK, walk, tools), "補助クラスを開いたとき、自分のものは 1 度だけ");
        // 使う補助クラスが壊れていれば、それを使うブロックも出さない
        Source via = new Source("Via.cs", "public static class Via {\n    [Block(\"a\")]\n    public static int F() => Bad.G();\n}\n");
        assertEquals(List.of("Via:Via.F"), shared(HostKind.MACHINE, "m.cs", OTHER, via, new Source("Bad.cs", "public static class Bad {\n    public static int G() => 1;\n}\n")));
        assertEquals(List.of(), shared(HostKind.MACHINE, "m.cs", OTHER, via, new Source("Bad.cs", "public static class Bad {\n    public static int G() => \"\";\n}\n")));

        List<BlockPalette.Item> own = ENGINE.analyze(target("ws1", HostKind.MOB, "bot.cs", walk), bot, true).own();
        assertEquals("Walk.Go(mob, 0);", own.get(0).statement(), "入口の引数を入れる");
        assertEquals("[who] が [times] 歩進む", own.get(0).heading(true));
        assertTrue(own.get(0).task());
        assertTrue(own.get(0).doc().ja().contains("lib/Walk.cs"), "どのファイルのものか");
        assertEquals("Walk.Face(Walk.Side.Left);", own.get(1).statement());
        assertNull(own.get(1).expression());
    }

    @Test
    void sharedAiBlocksComeFromTheLibraryFolder() {
        String rules = "public static class TargetRules {\n    [Block(\"{d} は近い\")]\n    public static bool Near(double d) => d < 8;\n}\n";
        String guard = "public class Program : AiScript {\n    public override Node Main(Mob mob) {\n        return Bt.Run(() => mob.LookAround());\n    }\n}\n";
        assertEquals(List.of("TargetRules:TargetRules.Near"), labels(ENGINE.analyze(target("lunex_ai", HostKind.AI, "guard.cs", new Source("lib/target_rules.cs", rules)), guard, true).own()));
        assertEquals(List.of(), labels(ENGINE.analyze(target("lunex_ai", HostKind.AI, "guard.cs", new Source("target_rules.cs", rules)), guard, true).own()), "lib/ の外");
    }

    /** 終了条件: 1 つのワークスペースで作ったブロックを、別のプログラムで組み立てて保存する。 */
    @Test
    void aBlockMadeInOneFileBuildsAnotherProgram() {
        EditorController.Document user = open("ws1/a.cs");
        assertEquals(List.of(), user.ownBlocks());
        EditorController.Document lib = open("ws1/lib/Storage.cs");
        editor.edit("ws1/lib/Storage.cs", STORAGE.replace("    public static int Half", "    [Block(\"{n} の半分\")]\n    public static int Half"));
        settle();
        assertEquals(List.of("own:Half"), labels(lib.ownBlocks()));
        assertEquals(List.of(), user.ownBlocks(), "保存するまでは出ない");
        EditorController.SaveResult r = done(editor.save("ws1/lib/Storage.cs"));
        assertTrue(r.ok(), r.reason());
        assertEquals(List.of(), r.affected(), "ラベルだけなら実行状態は戻せる");
        assertEquals(List.of("Storage:Storage.Half"), labels(user.ownBlocks()), "開いているプログラムのパレットに出る");

        EditorController.Document other = open("ws1/other.cs");
        BlockPalette.Item half = other.ownBlocks().get(0);
        BlockTree t = EditorEngine.tree("other.cs", other.text());
        int one = -1;
        for (int i = 0; i < t.size(); i++) if (t.node(i) instanceof Ast.NumberLit) one = i;
        EditorController.Edited e = done(editor.drop("ws1/other.cs", new BlockDrop.Code(half.statement(), half.expression(), half.task()), new BlockDrop.Slot(one)));
        assertTrue(e.changed(), e.reason() + e.detail());
        assertTrue(other.text().contains("Console.WriteLine(Storage.Half(0));"), other.text());
        assertEquals(List.of(), other.diagnostics());
        assertTrue(done(editor.save("ws1/other.cs")).ok());
        LunexScript.Analysis a = ENGINE.analyze(target("ws1", HostKind.MACHINE, "other.cs", new Source("lib/Storage.cs", store.files.get("ws1/lib/Storage.cs"))), store.files.get("ws1/other.cs"), false).analysis();
        assertFalse(a.hasErrors());

        editor.delete("ws1/lib/Storage.cs");
        settle();
        assertEquals(List.of(), user.ownBlocks(), "消すとパレットからも消える");
    }

    // ==========================================
    // ブロックにする・引数の変更（PK-3）
    // ==========================================

    private static SignatureEdit.Change signature(String label, SignatureEdit.Param... params) {
        return new SignatureEdit.Change(List.of(params), label);
    }

    private static final SignatureEdit.Param N = new SignatureEdit.Keep(0);

    /** 終了条件: 引数を変えると、使っているほかのプログラムも一緒に直り、どれもそのまま動く。直せなければ何も変えない。 */
    @Test
    void changingAHelperSignatureFixesEveryProgramAndSavesTogether() {
        EditorController.Document user = open("ws1/a.cs");
        EditorController.Document lib = open("ws1/lib/Storage.cs");
        int half = ident(STORAGE, "Half", 0);
        var add = signature("{n} を {by} で割る", N, new SignatureEdit.Add("int", "by", "2", null));
        EditorController.Edited ask = done(editor.reshape("ws1/lib/Storage.cs", half, add));
        assertEquals("other_files", ask.reason());
        assertEquals("a.cs", ask.detail());
        assertEquals(List.of(), store.saves);
        assertFalse(lib.isDirty());

        store.files.put("ws1/b.cs", program("MachineScript", "Func<int, int> f = Storage.Half;\nConsole.WriteLine(f(1));"));
        EditorController.Edited value = done(editor.reshapeEverywhere("ws1/lib/Storage.cs", half, add));
        assertEquals("used_as_value", value.reason());
        assertTrue(value.detail().startsWith("b.cs:3:"), value.detail());
        assertEquals(List.of(), store.saves, "1 つでも直せなければ、どのファイルも変えない");
        store.files.remove("ws1/b.cs");

        EditorController.Edited r = done(editor.reshapeEverywhere("ws1/lib/Storage.cs", half, add));
        assertTrue(r.ok(), r.reason() + r.detail());
        assertEquals(Set.of("ws1/a.cs", "ws1/lib/Storage.cs"), Set.copyOf(store.saves));
        assertEquals(USER.replace("Half(Storage.Max)", "Half(Storage.Max, 2)"), user.text());
        assertTrue(lib.text().contains("    [Block(\"{n} を {by} で割る\")]\n    public static int Half(int n, int by)"), lib.text());
        for (EditorController.Document d : List.of(user, lib)) {
            assertFalse(d.isDirty());
            assertEquals(store.files.get(d.id()), d.text());
            assertEquals(List.of(), d.diagnostics());
        }
        assertEquals(List.of("Storage:Storage.Half"), labels(user.ownBlocks()), "パレットにも出る");
        assertEquals("[n] を [by] で割る", user.ownBlocks().get(0).heading(true));

        // ラベルだけなら、ほかのファイルは変わらないので、確かめずにできる
        EditorController.Edited label = done(editor.reshape("ws1/lib/Storage.cs", ident(lib.text(), "Half", 0),
                signature("", N, new SignatureEdit.Keep(1))));
        assertTrue(label.changed(), label.reason() + label.detail());
        assertFalse(lib.text().contains("[Block"));
        assertTrue(editor.undo("ws1/lib/Storage.cs"));
        assertTrue(lib.text().contains("[Block"));
    }

    @Test
    void makingABlockPutsItInThePalette() {
        EditorController.Document other = open("ws1/other.cs");
        BlockTree t = EditorEngine.tree("other.cs", other.text());
        String list = t.lists().stream().filter(l -> l.kind() == BlockTree.ListKind.BLOCK).findFirst().orElseThrow().ref();
        assertEquals("bad_label", done(editor.makeBlock("ws1/other.cs", list, 0, 0, "Show", "{x}")).reason());
        assertFalse(other.isDirty());
        assertTrue(done(editor.makeBlock("ws1/other.cs", list, 0, 0, "Show", "1 を出す")).changed());
        assertTrue(other.text().contains("[Block(\"1 を出す\")]\n    void Show()"), other.text());
        assertEquals(List.of("own:Show"), labels(other.ownBlocks()));
        assertTrue(editor.undo("ws1/other.cs"));
        assertEquals(OTHER, other.text());
    }

    @Test
    void theBrowserProtocolChangesSignatures() {
        ScriptEditorService service = new ScriptEditorService(() -> LEDGER, store, 300);
        EditorSession s = new EditorSession(EditorSession.Kind.MACHINE, "ws1", "");
        String lib = "ws1/lib/Storage.cs";
        ask(service, s, "script_open", "docId", lib);
        ask(service, s, "script_open", "docId", "ws1/other.cs");
        JsonObject req = com.google.gson.JsonParser.parseString("""
                {"action": "script_refactor", "docId": "ws1/lib/Storage.cs", "version": 1, "kind": "signature",
                 "params": [{"type": "int", "name": "by", "value": "2"}, {"keep": 0}, {"type": "bool", "name": "loud", "default": "false"}]}
                """).getAsJsonObject();
        req.addProperty("text", STORAGE);
        req.addProperty("node", ident(STORAGE, "Half", 0));
        JsonObject refused = service.handle(s, req);
        assertEquals("other_files", refused.get("reason").getAsString(), refused.toString());
        req.addProperty("everywhere", true);
        JsonObject ok = service.handle(s, req);
        assertEquals("script_refactored", ok.get("type").getAsString(), ok.toString());
        assertEquals("[\"a.cs\",\"lib/Storage.cs\"]", ok.get("files").toString());
        assertTrue(store.files.get(lib).contains("Half(int by, int n, bool loud = false)"), store.files.get(lib));
        assertEquals(USER.replace("Half(Storage.Max)", "Half(2, Storage.Max)"), store.files.get("ws1/a.cs"));
        req.remove("params");
        assertEquals("script_error", service.handle(s, req).get("type").getAsString());

        BlockTree t = EditorEngine.tree("other.cs", OTHER);
        String list = t.lists().stream().filter(l -> l.kind() == BlockTree.ListKind.BLOCK).findFirst().orElseThrow().ref();
        JsonObject block = ask(service, s, "script_refactor", "docId", "ws1/other.cs", "version", 1, "text", OTHER, "kind", "extract", "list", list, "from", 0, "to", 0,
                "name", "Show", "label", "出す");
        assertTrue(block.get("text").getAsString().contains("[Block(\"出す\")]"), block.toString());
    }

    // ==========================================
    // ブラウザとのやり取り
    // ==========================================

    private JsonObject ask(ScriptEditorService service, EditorSession s, String action, Object... kv) {
        JsonObject o = new JsonObject();
        o.addProperty("action", action);
        for (int i = 0; i < kv.length; i += 2) {
            if (kv[i + 1] instanceof Number n) o.addProperty((String) kv[i], n);
            else if (kv[i + 1] instanceof Boolean b) o.addProperty((String) kv[i], b);
            else o.addProperty((String) kv[i], String.valueOf(kv[i + 1]));
        }
        return service.handle(s, o);
    }

    @Test
    void theBrowserProtocolCoversHelperClasses() {
        ScriptEditorService service = new ScriptEditorService(() -> LEDGER, store, 300);
        EditorSession s = new EditorSession(EditorSession.Kind.MACHINE, "ws1", "");
        String lib = "ws1/lib/Storage.cs";
        JsonObject opened = ask(service, s, "script_open", "docId", lib);
        assertEquals("script_opened", opened.get("type").getAsString(), opened.toString());
        ask(service, s, "script_open", "docId", "ws1/a.cs");
        JsonObject d = ask(service, s, "script_analyze", "docId", "ws1/a.cs", "version", 1, "text", USER);
        assertEquals(0, d.getAsJsonArray("diagnostics").size(), d.toString());
        int line = 3;
        int column = USER.split("\n")[2].indexOf("Storage.") + 9;
        JsonObject c = ask(service, s, "script_complete", "docId", "ws1/a.cs", "version", 1, "text", USER, "line", line, "column", column);
        assertTrue(c.toString().contains("\"Half\""), c.toString());
        assertTrue(ask(service, s, "script_hover", "docId", "ws1/a.cs", "version", 1, "text", USER, "line", line, "column", column).get("found").getAsBoolean());

        String next = STORAGE.replace("n / 2", "n / 4");
        JsonObject saved = ask(service, s, "script_save", "docId", lib, "baseRevision", ProgramFiles.revision(STORAGE), "text", next);
        assertEquals("script_saved", saved.get("type").getAsString(), saved.toString());
        assertEquals("[{\"name\":\"a.cs\"},{\"name\":\"panel.cs\"}]", saved.get("affected").toString(), "使うプログラムの名前");

        // 補助クラスの自作ブロックは、解析の応答の own に、クラスの名前の分類で付く（PC-7c）
        String labeled = next.replace("    public static int Half", "    [Block(\"{n} の半分\")]\n    public static int Half");
        JsonObject block = ask(service, s, "script_save", "docId", lib, "baseRevision", ProgramFiles.revision(next), "text", labeled);
        assertFalse(block.has("affected") && !block.getAsJsonArray("affected").isEmpty(), block.toString());
        JsonObject own = ask(service, s, "script_analyze", "docId", "ws1/a.cs", "version", 2, "text", USER, "blocks", true).getAsJsonArray("own").get(0).getAsJsonObject();
        assertEquals("Storage", own.get("group").getAsString());
        assertEquals("Storage.Half(0)", own.get("expr").getAsString());
        assertEquals("script_saved", ask(service, s, "script_save", "docId", lib, "baseRevision", ProgramFiles.revision(labeled), "text", next).get("type").getAsString());

        int half = ident(next, "Half", 0);
        JsonObject refused = ask(service, s, "script_refactor", "docId", lib, "version", 1, "text", next, "kind", "rename", "node", half, "name", "HalfOf");
        assertEquals("other_files", refused.get("reason").getAsString());
        assertEquals("a.cs", refused.get("detail").getAsString());
        JsonObject dirty = ask(service, s, "script_refactor", "docId", lib, "version", 1, "text", next.replace("64", "65"), "kind", "rename", "node", half, "name", "HalfOf", "everywhere", true);
        assertEquals("unsaved", dirty.get("reason").getAsString());
        JsonObject ok = ask(service, s, "script_refactor", "docId", lib, "version", 1, "text", next, "kind", "rename", "node", half, "name", "HalfOf", "everywhere", true);
        assertEquals("script_refactored", ok.get("type").getAsString(), ok.toString());
        assertEquals(ProgramFiles.revision(store.files.get(lib)), ok.get("revision").getAsString());
        assertEquals("[\"a.cs\",\"lib/Storage.cs\"]", ok.get("files").toString());
        assertTrue(store.files.get("ws1/a.cs").contains("Storage.HalfOf("));

        // 使っているプログラムが誤りになる保存も、名前と誤りを返す
        JsonObject broken = ask(service, s, "script_save", "docId", lib, "baseRevision", ok.get("revision").getAsString(), "text", STORAGE);
        assertTrue(broken.getAsJsonArray("affected").get(0).getAsJsonObject().get("error").getAsString().startsWith("3:"), broken.toString());
    }
}
