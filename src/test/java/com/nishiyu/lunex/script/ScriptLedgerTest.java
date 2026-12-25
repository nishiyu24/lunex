package com.nishiyu.lunex.script;

import com.nishiyu.lunex.bio.entity.bt.Blackboard;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.script.ScriptLedger.CatalogEntry;
import com.nishiyu.lunex.script.ScriptLedger.Context;
import com.nishiyu.lunex.script.ScriptLedger.Kind;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.decl.BlockForm;
import com.nishiyu.lunex.script.lang.decl.Doc;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.Param;
import com.nishiyu.lunex.script.lang.decl.Permission;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptHost;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 型付き台帳（PL-3。DESIGN_PLAN.md B §7・§10）。
 * <ul>
 *   <li>台帳の検証が通ること（説明がそろう、本体の BT のノードはすべて導くか書き表す。アドオンの導けないノードは警告）</li>
 *   <li>BT のノードから導いた呼び方</li>
 *   <li>補完（{@link ScriptLedger#catalog}）・型の宣言・関数の結び付け・説明が同じ宣言から作られて食い違わないこと</li>
 *   <li>権限・機能のない名前が、型検査でも読み込み（リンク）でも拒まれること。AI のホストが await を使えないこと</li>
 *   <li>アドオンの宣言とノードが同じ規則で加わること</li>
 *   <li>ブロックのラベル（PK-0）が宣言の引数と合い、プログラムの ID に入らないこと</li>
 *   <li>台帳のスナップショット</li>
 * </ul>
 * 文書の {@code lunex} の例を台帳の宣言で型検査するのは {@code ScriptTypeTest#docExamplesTypeCheckWithoutDiagnostics}。
 */
class ScriptLedgerTest {

    private static final ScriptLedger LEDGER = ScriptLedger.fromRegistries();
    private static final Path SNAPSHOT = Path.of("src", "test", "resources", "snapshots", "script_ledger.txt");

    // ==========================================
    // 検証
    // ==========================================

    @Test
    void ledgerIsValid() {
        assertEquals(List.of(), LEDGER.validate());
    }

    // ==========================================
    // BT のノードから導く
    // ==========================================

    @Test
    void btNodesAreDerived() {
        Map<String, List<String>> ai = signatures(HostKind.AI);
        // 組み立て・修飾は Bt.<PascalCase>。子は既定値を持てないので、省ける引数は後ろから省いた多重定義になる
        assertEquals(List.of("Node (params Node[] children)"), ai.get("Bt.Sequence"));
        assertEquals(List.of("Node (Node child)", "Node (int times, Node child)"), ai.get("Bt.Loop"));
        assertEquals(List.of("Node (params Node[] children)", "Node (string policy, params Node[] children)"), ai.get("Bt.Parallel"));
        assertEquals(List.of("Node (int ticks, Node child)"), ai.get("Bt.Timeout"));
        assertEquals(List.of("Node (string id)"), ai.get("Bt.Behavior"));
        assertNull(ai.get("Bt.Guard"), "2 つの子を取る guard は Bt.When に変わる");
        // 葉は Mob.<PascalCase>。省ける引数はノードの既定値を持つ C# の省略可能な引数（名前付き引数で渡す。PC-3）
        assertEquals(List.of("Act (Entity target, double distance = 0.0, double speed = 1.0)",
                "Act (Pos target, double distance = 0.0, double speed = 1.0)"), ai.get("Mob.MoveTo"));
        assertEquals(List.of("observe bool ()"), ai.get("Mob.Burning"));
        assertEquals(List.of("observe bool (double percent)"), ai.get("Mob.HealthBelow"));
        // 省ける記憶のキーの引数は null を既定値にする（省けば記憶から読む）
        assertEquals(List.of("Act (string id, Entity? target = null)"), ai.get("Mob.Skill"));
        assertEquals(List.of("Act (string result, string ingredients, int count = 1)"), ai.get("Mob.Craft"));
        assertEquals(List.of("Act (Pos target, string item, int count = 1, string slot = \"input\")"), ai.get("Mob.FurnacePut"));
        // 個別プログラムの Mob.MoveTo は別の形（ホストごとに宣言が分かれる）
        assertEquals(List.of("void (int x, int y, int z)"), signatures(HostKind.MOB).get("Mob.MoveTo"));

        // Lunex の BT のノードはすべて、導いた呼び方があるか、宣言で書き表している（coversNodes）
        Set<String> covered = new java.util.HashSet<>();
        for (var m : registryModules()) covered.addAll(m.spec().coveredNodes());
        Set<String> derivedFrom = LEDGER.entries().stream().filter(ScriptLedger.Entry::derived).map(ScriptLedger.Entry::source).collect(Collectors.toSet());
        for (var e : ModRegistries.BT_NODE_REGISTRY.entrySet()) {
            if (!e.getKey().location().getNamespace().equals("lunex")) continue;
            BtNodeSpec spec = e.getValue();
            boolean derived = derivedFrom.contains(e.getKey().location().toString());
            assertTrue(derived ^ covered.contains(spec.qualifiedName()), spec.qualifiedName() + " は導くか書き表すかのどちらか一方");
        }
        assertTrue(covered.contains("bt.cond.entity_near"), "記憶へ書く葉は宣言で書き表す（mob.Sense）");
        assertTrue(ai.containsKey("Mob.Sense"));
    }

    @Test
    void aiProgramsUseDerivedLeavesInsideConditionsAndActions() {
        String ok = """
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        Pos? water = null;
                        return Bt.Priority(
                            Bt.When(() => mob.Burning() || mob.HealthBelow(30.0), Bt.Run(() => mob.Panic())),
                            Bt.Sequence(
                                Bt.Run(() => mob.FindWater(p => { water = p; })),
                                Bt.Run(() => {
                                    var w = water;
                                    if (w == null) {
                                        return mob.LookAround();
                                    }
                                    return mob.MoveTo(w, speed: 1.2);
                                })
                            ),
                            Bt.Loop(3, Bt.Chance(0.5))
                        );
                    }
                }
                """;
        assertEquals(List.of(), diagnose(ok, HostKind.AI));
        // 行動（Act を返す関数）は値を読むだけの関数ではないので、条件に書けない
        String bad = "public class Program : AiScript {\npublic override Node Main(Mob mob) {\n    return Bt.When(() => mob.Panic() != null, Bt.Behavior(\"x\"));\n}\n}\n";
        assertTrue(diagnose(bad, HostKind.AI).contains("observer_call"), diagnose(bad, HostKind.AI).toString());
    }

    // ==========================================
    // 補完・宣言・結び付け・説明の一致
    // ==========================================

    @Test
    void catalogCallsAndDocsAgree() {
        for (HostKind host : HostKind.values()) {
            Context ctx = LEDGER.full(host);
            Declarations decls = LEDGER.declarations(ctx);
            List<CatalogEntry> catalog = LEDGER.catalog(ctx);
            Natives natives = LEDGER.natives(ctx, null);
            Natives standard = Natives.standard(decls).build();
            Set<String> catalogKeys = new TreeSet<>();
            for (CatalogEntry c : catalog) {
                assertTrue(c.doc().isComplete(), host + " " + c.qualified() + " の説明");
                switch (c.kind()) {
                    case TYPE -> assertTrue(decls.namedTypes().containsKey(c.qualified()), c.qualified());
                    case NAMESPACE -> assertTrue(decls.globals().get(c.qualified()) instanceof Type.Opaque o && o.isNamespace(), c.qualified());
                    // enum（PC-6a）は型と、型の名前の値（Direction.Up の Direction）。項目は定数で、関数を結び付けない
                    case ENUM -> {
                        assertTrue(decls.namedTypes().get(c.qualified()) instanceof Type.EnumType, c.qualified());
                        assertTrue(decls.globals().get(c.qualified()) instanceof Type.TypeName, c.qualified());
                    }
                    case CONSTANT -> assertTrue(ScriptLedger.exists(decls, c.qualified()), host + " の enum の項目 " + c.qualified());
                    default -> {
                        catalogKeys.add(nativeKey(c));
                        // イベントは += の on と -= の off
                        if (c.kind() == Kind.EVENT) catalogKeys.add(nativeKey(c).replace(".on", ".off"));
                        assertTrue(ScriptLedger.exists(decls, c.qualified()), host + " の宣言に " + c.qualified());
                        if (c.kind() == Kind.EVENT) assertTrue(eventOf(decls, c.qualified()) != null, host + " のイベント " + c.qualified());
                    }
                }
            }
            // 結び付けた関数 = 標準の関数 + 補完に出す項目（過不足がない）
            Set<String> bound = new TreeSet<>(natives.keys());
            bound.removeAll(standard.keys());
            assertEquals(catalogKeys, bound, host + " の結び付け");
            // 宣言にある（標準でない）名前はすべて補完に出る
            Set<String> declared = new TreeSet<>();
            Declarations std = Declarations.standard().build();
            for (var g : decls.globals().entrySet()) {
                if (std.globals().containsKey(g.getKey())) continue;
                if (g.getValue() instanceof Type.Opaque o && o.isNamespace()) {
                    for (String m : o.memberNames()) declared.add(g.getKey() + "." + m);
                } else if (g.getValue() instanceof Type.TypeName) {
                    // enum の型の名前（項目は値なので結び付けない）
                } else {
                    if (g.getValue() instanceof Type.Event) {
                        declared.add(".on");
                        declared.add(".off");
                    } else {
                        declared.add("." + g.getKey());
                    }
                }
            }
            for (var t : decls.namedTypes().entrySet()) {
                if (std.namedTypes().containsKey(t.getKey())) continue; // 標準の型（Random）
                if (t.getValue() instanceof Type.Opaque o) {
                    for (String m : o.memberNames()) {
                        if (o.declaringType(m) != o) continue;
                        if (o.member(m) instanceof Type.Event) {
                            declared.add(t.getKey() + ".on");
                            declared.add(t.getKey() + ".off");
                        } else {
                            declared.add(t.getKey() + "." + m);
                        }
                    }
                }
            }
            assertEquals(declared, catalogKeys, host + " の宣言と補完");
        }
    }

    @Test
    void unconnectedFunctionsFailWithAMissingNativeErrorAndBindersReplaceThem() {
        String src = "public class Program : ComputerScript {\npublic override void Main() {\n    Server.Chat(\"hi\");\n}\n}\n";
        Context ctx = LEDGER.full(HostKind.COMPUTER);
        CompiledProgram program = LunexScript.compile(src, LEDGER.declarations(ctx));
        ScriptInstance stub = ScriptInstance.create(program, LEDGER.natives(ctx, null), new ScriptHost() {
        }, Limits.DEFAULT);
        ScriptInstance.InvokeResult r = stub.invokeMain();
        assertFalse(r.ok());
        assertEquals(RuntimeCode.MISSING_NATIVE, r.error().code());
        assertEquals("Server.Chat はこのホストで使えません", r.error().message(Locale.JAPANESE));

        List<String> said = new ArrayList<>();
        Natives bound = LEDGER.natives(ctx, key -> key.equals("Server.Chat") ? c -> {
            said.add(c.stringArg(0));
            return null;
        } : null);
        ScriptInstance real = ScriptInstance.create(program, bound, new ScriptHost() {
        }, Limits.DEFAULT);
        assertTrue(real.invokeMain().ok());
        assertEquals(List.of("hi"), said);
    }

    // ==========================================
    // 権限・機能・ホスト
    // ==========================================

    private static final String HTTP_EXAMPLE = """
            public class Program : ComputerScript {
                public override void Main() {
                    RedstoneChanged += async (side, power) => {
                        var res = await Http.Get("https://example.com");
                        Console.WriteLine(res.Body);
                    };
                }
            }
            """;

    @Test
    void permissionsAndFeaturesHideNamesFromTheChecker() {
        String probe = "lunex:probe";
        assertEquals(List.of(), diagnose(HTTP_EXAMPLE, new Context(HostKind.COMPUTER, Set.of(probe), Set.of(Permission.NETWORK))));
        // 権限 network がなければ Http がない
        assertTrue(diagnose(HTTP_EXAMPLE, new Context(HostKind.COMPUTER, Set.of(probe), Set.of())).contains("undeclared"));
        // 機能 probe がなければ RedstoneChanged のイベントがない（宣言していない名前への代入）
        assertTrue(diagnose(HTTP_EXAMPLE, new Context(HostKind.COMPUTER, Set.of(), Set.of(Permission.NETWORK))).contains("assign_to_undeclared"));
        Declarations bare = LEDGER.declarations(Context.bare(HostKind.COMPUTER));
        for (String g : List.of("Http", "Fs", "Commands", "Probe", "Redstone", "Router", "Screen", "Speaker", "RedstoneChanged")) {
            assertFalse(bare.globals().containsKey(g), g + " は権限か機能が要る");
        }
        for (String g : List.of("Inventory", "Net", "Computer", "Database", "Printer", "Server", "Tick", "NetReceive", "Direction", "Console", "Math",
                "Random", "Array", "Wait")) {
            assertTrue(bare.globals().containsKey(g), g);
        }
        // ホストが違えば名前も違う
        assertFalse(LEDGER.fullDeclarations(HostKind.SCREEN).globals().containsKey("Inventory"));
        assertTrue(LEDGER.fullDeclarations(HostKind.SCREEN).globals().containsKey("Fetch"));
        assertFalse(LEDGER.fullDeclarations(HostKind.COMPUTER).namedTypes().containsKey("Mob"));
    }

    @Test
    void programsCompiledWithMorePermissionsFailToLink() {
        Context full = LEDGER.full(HostKind.COMPUTER);
        CompiledProgram program = LunexScript.compile(HTTP_EXAMPLE, LEDGER.declarations(full));
        // 権限を外したホストの関数では読み込めない（候補に出ないだけでなく、実行もできない。§7.3）
        Context noNetwork = new Context(HostKind.COMPUTER, full.features(), EnumSet.of(Permission.FILE, Permission.COMMAND));
        ScriptInstance.LinkException e = assertThrows(ScriptInstance.LinkException.class,
                () -> ScriptInstance.create(program, LEDGER.natives(noNetwork, null), new ScriptHost() {
                }, Limits.DEFAULT));
        assertEquals(Set.of("Http.Get"), e.missing());
        assertDoesNotThrow(() -> ScriptInstance.create(program, LEDGER.natives(full, null), new ScriptHost() {
        }, Limits.DEFAULT));
    }

    @Test
    void aiHostCannotAwait() {
        Declarations ai = LEDGER.fullDeclarations(HostKind.AI);
        assertFalse(ai.globals().containsKey("Wait"), "AI の宣言に Wait はない");
        List<String> tasks = new ArrayList<>();
        for (var g : ai.globals().entrySet()) collectTasks(g.getKey(), g.getValue(), tasks);
        for (var t : ai.namedTypes().entrySet()) collectTasks(t.getKey(), t.getValue(), tasks);
        assertEquals(List.of(), tasks, "AI の API は Task を返さない");
        String src = "public class Program : AiScript {\npublic override Node Main(Mob mob) {\n    Wait(1);\n    return Bt.Behavior(\"x\");\n}\n}\n";
        assertTrue(diagnose(src, HostKind.AI).contains("undeclared"));
        assertTrue(LEDGER.fullDeclarations(HostKind.MOB).globals().containsKey("Wait"));
        // AI のホストの関数の結び付けにも Wait はない
        assertFalse(LEDGER.natives(LEDGER.full(HostKind.AI), null).keys().contains(".Wait"));
    }

    private static void collectTasks(String owner, Type t, List<String> out) {
        switch (t) {
            case Type.Opaque o -> {
                for (String m : o.memberNames()) {
                    if (o.declaringType(m) == o) collectTasks(owner + "." + m, o.member(m), out);
                }
            }
            case Type.Overloads o -> o.signatures().forEach(f -> collectTasks(owner, f, out));
            case Type.Function f -> {
                if (f.result() instanceof Type.Task) out.add(owner);
            }
            default -> {
            }
        }
    }

    // ==========================================
    // アドオン
    // ==========================================

    @Test
    void addonDeclarationsAndNodesJoinTheLedger() {
        List<ScriptLedger.Module> modules = registryModules();
        List<ScriptLedger.Node> nodes = registryNodes();
        modules.add(new ScriptLedger.Module(id("petmod:pets"), ScriptModuleSpec.builder(HostKind.AI)
                .describe("ペット", "Pets")
                .member("Mob", "Pet", "Act (Entity target)").doc("なでる", "Pets the target")
                .build()));
        nodes.add(new ScriptLedger.Node(id("petmod:groom"), BtNodeSpec.action("groom")
                .reads("key", Blackboard.Type.ENTITY).param("ticks", Param.INT, 20)
                .describe("毛づくろいする", "Grooms").create((p, c) -> null).build()));
        nodes.add(new ScriptLedger.Node(id("petmod:remember"), BtNodeSpec.action("remember")
                .writes("store", Blackboard.Type.ENTITY)
                .describe("覚える", "Remembers").create((p, c) -> null).build()));
        ScriptLedger ledger = ScriptLedger.of(modules, nodes);

        // アドオンの導けないノードは誤りにせず警告する（理由を添える）
        assertEquals(List.of(), ledger.validate());
        List<String> warnings = ledger.warnings();
        assertTrue(has(warnings, "petmod の BT のノード bt.action.remember を導けない（記憶へ書くキー store を持つ"), warnings.toString());
        // アドオンの宣言と、ノードから導いた呼び方
        Map<String, List<String>> ai = signatures(ledger, HostKind.AI);
        assertEquals(List.of("Act (Entity target)"), ai.get("Mob.Pet"));
        assertEquals(List.of("Act (Entity target, int ticks = 20)"), ai.get("Mob.Groom"));

        // 宣言で書き表して coversNodes に載せれば警告は消える
        modules.add(new ScriptLedger.Module(id("petmod:memory"), ScriptModuleSpec.builder(HostKind.AI)
                .describe("覚える", "Remembering")
                .coversNodes("bt.action.remember")
                .member("Mob", "Remember", "Act (Action<Entity> found)").doc("覚える", "Remembers")
                .build()));
        ScriptLedger covered = ScriptLedger.of(modules, nodes);
        assertEquals(List.of(), covered.validate());
        assertEquals(List.of(), covered.warnings());
    }

    // ==========================================
    // C# の名前（PC-3）
    // ==========================================

    @Test
    void ledgerNamesFollowCSharpConventions() {
        // 本体の台帳は規則どおり（ledgerIsValid）。旧い名前の宣言は検証の誤りになる（アドオンも同じ）
        List<ScriptLedger.Module> modules = registryModules();
        modules.add(new ScriptLedger.Module(id("oldmod:api"), ScriptModuleSpec.builder(HostKind.COMPUTER)
                .describe("旧い名前の API", "An API with old names")
                .alias("Spot", "{ int x; int Y; }", "場所", "A spot")
                .alias("Found", "{ string Name; { int A; } Inner; }", "見つけたもの", "A found thing")
                .namespace("oldApi")
                .function("doThing", "void (int Count)").doc("する", "Does it")
                .function("Find", "{ int A; } (string query)").doc("探す", "Finds")
                .event("old_event", "int value").doc("旧いイベント", "An old event")
                .build()));
        List<String> problems = ScriptLedger.of(modules, registryNodes()).validate();
        assertTrue(has(problems, "oldmod:api oldApi の名前は PascalCase で書く"), problems.toString());
        assertTrue(has(problems, "oldmod:api oldApi.doThing の名前は PascalCase で書く（C# の命名規則。例: DoThing）"), problems.toString());
        assertTrue(has(problems, "oldmod:api oldApi.doThing の入れ物・型の名前は PascalCase で書く"), problems.toString());
        assertTrue(has(problems, "oldmod:api oldApi.doThing の引数 Count は camelCase で書く"), problems.toString());
        assertTrue(has(problems, "oldmod:api oldApi.Find の形に無名の形 { … } がある"), problems.toString());
        assertTrue(has(problems, "oldmod:api Spot の項目 x は PascalCase で書く（例: X）"), problems.toString());
        assertTrue(has(problems, "oldmod:api Found の中に無名の形 { … } がある"), problems.toString());
        assertTrue(has(problems, "oldmod:api old_event の名前は PascalCase で書く（C# の命名規則。例: OldEvent）"), problems.toString());
    }

    /**
     * PC-2 までの名前（小文字の入れ物・camelCase の関数・on("tick", …)）は、C# のコンパイラと同じく、ふつうの「ない」の誤りに
     * なる。旧名の表は持たず、新しい書き方の案内もしない（誤り 1 つだけで、続きの誤りを出さない）。
     */
    @Test
    void oldNamesAreOrdinaryCSharpErrors() {
        Map<String, String> cases = new java.util.LinkedHashMap<>();
        cases.put("system.chat(\"hi\");", "undeclared");
        cases.put("rs.getRedstoneInput(\"self\");", "undeclared");
        cases.put("http.get(\"u\");", "undeclared");
        cases.put("wait(1);", "undeclared");
        cases.put("on(\"tick\", () => { });", "undeclared");
        cases.put("on(\"net_receive\", (ip, port, data) => { });", "undeclared");
        cases.put("var d = Direction.EAST;", "unknown_property");
        cases.put("Computer.getLabel();", "unknown_property");
        cases.put("Machine.GetLabel();", "undeclared"); // CM-6 で Computer になった
        Context ctx = LEDGER.full(HostKind.COMPUTER);
        for (var c : cases.entrySet()) {
            String src = "public class Program : ComputerScript {\npublic override void Main() {\n    " + c.getKey() + "\n}\n}\n";
            List<Diagnostic> diags = LunexScript.analyze(src, LEDGER.declarations(ctx)).diagnostics();
            assertEquals(List.of(c.getValue()), diags.stream().map(d -> d.code().id()).toList(), c.getKey());
        }
        Map<String, String> mob = new java.util.LinkedHashMap<>();
        mob.put("mob.command(\"stay\");", "unknown_property");
        mob.put("mob.on(\"click\", p => { });", "unknown_property");
        mob.put("mob.on(\"hurt\", (a, s, e) => { });", "unknown_property");
        mob.put("await mob.turnLeft();", "unknown_property");
        for (var c : mob.entrySet()) {
            String src = "public class Program : MobScript {\npublic override async Task Main(Mob mob) {\n    " + c.getKey() + "\n}\n}\n";
            List<Diagnostic> diags = LunexScript.analyze(src, LEDGER.fullDeclarations(HostKind.MOB)).diagnostics();
            assertEquals(List.of(c.getValue()), diags.stream().map(d -> d.code().id()).toList(), c.getKey());
        }
        String ai = "public class Program : AiScript {\npublic override Node Main(Mob mob) {\n    return bt.run(() => mob.lookAround());\n}\n}\n";
        List<Diagnostic> diags = LunexScript.analyze(ai, LEDGER.fullDeclarations(HostKind.AI)).diagnostics();
        // bt はない。ラムダの中の mob は型が決まっているので、mob.lookAround も C# と同じく誤りになる
        assertEquals(List.of("undeclared", "unknown_property"), diags.stream().map(d -> d.code().id()).toList());
    }

    @Test
    void missingLunexDeclarationsAreErrors() {
        // 本体の導けないノード（記憶へ書く葉）を書き表す宣言がなければ誤り（アドオンなら警告）
        List<ScriptLedger.Node> nodes = registryNodes();
        nodes.add(new ScriptLedger.Node(id("lunex:action/test_remember"), BtNodeSpec.action("test_remember")
                .writes("store", Blackboard.Type.ENTITY)
                .describe("覚える", "Remembers").create((p, c) -> null).build()));
        List<String> problems = ScriptLedger.of(registryModules(), nodes).validate();
        assertTrue(has(problems, "BT のノード bt.action.test_remember を導けない（記憶へ書くキー store を持つ"), problems.toString());
        // 説明のない関数・ないノードを書き表す宣言も誤り
        ScriptModuleSpec broken = ScriptModuleSpec.builder(HostKind.COMPUTER).describe("壊れた宣言", "Broken")
                .coversNodes("bt.action.no_such_node")
                .namespace("Broken")
                .function("NoDoc", "void ()")
                .build();
        List<ScriptLedger.Module> withBroken = registryModules();
        withBroken.add(new ScriptLedger.Module(id("lunex:broken"), broken));
        List<String> p2 = ScriptLedger.of(withBroken, registryNodes()).validate();
        assertTrue(has(p2, "Broken.NoDoc の説明（日英）がそろっていない"), p2.toString());
        assertTrue(has(p2, "が書き表すノード bt.action.no_such_node がない"), p2.toString());
    }

    // ==========================================
    // ブロックのラベル（PK-0）
    // ==========================================

    /** ラベルの付いた項目では、どの呼び方・言語・渡し方でも、引数がちょうど 1 度だけ「見える所」か「詳しい設定」に出る。 */
    @Test
    void labeledBlocksShowEveryArgumentExactlyOnce() {
        int labeled = 0;
        for (HostKind host : HostKind.values()) {
            for (CatalogEntry c : LEDGER.catalog(LEDGER.full(host))) {
                BlockForm f = c.block();
                if (f == null) continue;
                labeled++;
                List<String> names = f.args().stream().map(BlockForm.Arg::name).sorted().toList();
                Set<String> declared = f.args().stream().filter(a -> a.declared() && a.kind() != BlockForm.ArgKind.RECEIVED)
                        .map(BlockForm.Arg::name).collect(Collectors.toSet());
                Set<String> required = f.args().stream().filter(a -> a.kind() == BlockForm.ArgKind.REQUIRED).map(BlockForm.Arg::name).collect(Collectors.toSet());
                for (boolean ja : new boolean[]{true, false}) {
                    for (Set<String> given : List.of(required, declared)) {
                        BlockForm.Layout l = f.layout(ja, false, given);
                        List<String> seen = new ArrayList<>(l.details().stream().map(BlockForm.Arg::name).toList());
                        assertTrue(seen.stream().noneMatch(given::contains), c.qualified() + ": 渡した値が隠れている " + seen);
                        for (BlockForm.Piece p : l.shown()) if (p instanceof BlockForm.Field field) seen.add(field.arg().name());
                        assertEquals(names, seen.stream().sorted().toList(), c.qualified());
                    }
                }
                // 書き方の約束: 文末に句点を付けない
                assertFalse(f.ja().text().endsWith("。") || f.en().text().endsWith("."), c.qualified());
            }
        }
        assertTrue(labeled > 0);
    }

    @Test
    void derivedCallsUseTheLabelOfTheirNode() {
        List<BlockForm> retry = forms(HostKind.AI, "Bt.Retry");
        assertEquals(2, retry.size(), "Bt.Retry(child) と Bt.Retry(times, child)");
        assertEquals(retry.get(0).ja(), retry.get(1).ja());
        assertEquals(new BlockForm.Arg("times", "int", BlockForm.ArgKind.OPTIONAL, "3", false), retry.get(0).args().get(0));
        assertEquals(new BlockForm.Arg("times", "int", BlockForm.ArgKind.OPTIONAL, "3", true), retry.get(1).args().get(0));
        // 記憶のキーは target。相手の型ごとに形がある
        assertEquals(List.of("Entity", "Pos"), forms(HostKind.AI, "Mob.MoveTo").stream().map(f -> f.args().get(0).type()).toList());
        assertEquals(List.of("target"), forms(HostKind.AI, "Mob.MoveTo").get(0).ja().slots().stream().map(s -> s.name()).toList());
        assertEquals(BlockForm.Shape.CONDITION, forms(HostKind.AI, "Mob.HealthBelow").get(0).shape());
        assertEquals(List.of("x", "y", "z"), forms(HostKind.MOB, "Mob.MoveTo").get(0).ja().slots().stream().map(s -> s.name()).toList(),
                "個別プログラムの Mob.MoveTo は別の宣言で、ラベルも別");
    }

    /** Lunex 本体の API はすべてラベルを持つ（PK-1）。アドオンには求めない。 */
    @Test
    void everyApiOfLunexItselfNeedsALabel() {
        for (HostKind host : HostKind.values()) {
            for (CatalogEntry e : LEDGER.catalog(LEDGER.full(host))) {
                if (e.kind() == ScriptLedger.Kind.TYPE || e.kind() == ScriptLedger.Kind.ENUM || e.kind() == ScriptLedger.Kind.NAMESPACE) continue;
                assertNotNull(e.block(), host + " " + e.qualified() + " " + e.signature());
            }
        }
        for (String owner : List.of("lunex", "petmod")) {
            List<ScriptLedger.Module> modules = registryModules();
            modules.add(new ScriptLedger.Module(id(owner + ":pets"), ScriptModuleSpec.builder(HostKind.COMPUTER).describe("ペット", "Pets")
                    .enumType("Mood", "気分", "A mood").constant("Happy").doc("うれしい", "Happy")
                    .namespace("Pets").function("Call", "void (string name)").doc("呼ぶ", "Calls").property("Size", "int").doc("数", "Count")
                    .event("PetFed", "string name").doc("食べた", "Fed").build()));
            List<String> expected = owner.equals("petmod") ? List.of() : java.util.stream.Stream.of("Mood.Happy", "Pets.Call", "Pets.Size", "PetFed")
                    .map(n -> "script: lunex:pets " + n + " にブロックのラベル（日英）がない").toList();
            assertEquals(expected, ScriptLedger.of(modules, registryNodes()).validate(), owner);
        }
    }

    @Test
    void wrongLabelsAreLedgerErrorsButMissingLabelsOfAddonsAreNot() {
        List<ScriptLedger.Module> modules = registryModules();
        List<ScriptLedger.Node> nodes = registryNodes();
        modules.add(new ScriptLedger.Module(id("petmod:pets"), ScriptModuleSpec.builder(HostKind.COMPUTER)
                .describe("ペット", "Pets")
                .enumType("Mood", "気分", "A mood").constant("Happy").doc("うれしい", "Happy").block("うれしい {x}", "happy")
                .namespace("Pets")
                .function("Plain", "void (string name)").doc("ラベルなし", "No label")
                .function("Call", "void (string name, int times = 1)").doc("呼ぶ", "Calls").block("{nam} を呼ぶ", "call {name}")
                .property("Size", "int").doc("数", "Count").block("数", "")
                .event("PetFed", "string name").doc("食べた", "Fed").block("{name} が食べたとき", "when a pet eats")
                .build()));
        nodes.add(new ScriptLedger.Node(id("petmod:again"), BtNodeSpec.decorator("again").param("max_times", Param.INT, -1)
                .describe("くり返す", "Repeats").block("{max_times} 回くり返す {child}", "repeat {maxTimes} times {child}").create((p, c) -> null).build()));
        nodes.add(new ScriptLedger.Node(id("petmod:remember"), BtNodeSpec.action("remember").writes("store", Blackboard.Type.ENTITY)
                .describe("覚える", "Remembers").block("覚える", "remember").create((p, c) -> null).build()));
        modules.add(new ScriptLedger.Module(id("petmod:memory"), ScriptModuleSpec.builder(HostKind.AI).describe("覚える", "Remembering")
                .coversNodes("bt.action.remember").build()));
        ScriptLedger ledger = ScriptLedger.of(modules, nodes);
        // ラベルのない Pets.Plain は誤りにならない。多重定義（Bt.Again の 2 つ）の同じ誤りは 1 度だけ
        assertEquals(List.of(
                "script: petmod:pets Mood.Happy のラベル（日本語）の {x} は引数にない（引数: []）",
                "script: petmod:pets Pets.Call のラベル（日本語）の {nam} は引数にない（引数: [name, times]）",
                "script: petmod:pets Pets.Call のラベル（日本語）に必須の引数 {name} がない",
                "script: petmod:pets Pets.Size のラベル（日英）がそろっていない",
                "script: petmod:pets PetFed のラベルは日英で差し込みが違う（日本語 [name]、英語 []）",
                "script: petmod:remember のラベルは使われない（coversNodes に載っている。ラベルは書き表した宣言に書く）",
                "script: petmod:again Bt.Again のラベル（日本語）の {max_times} は引数にない（引数: [maxTimes, child]）"), ledger.validate());
        // 誤りのあるラベルは使わない（呼び方と説明はそのまま使える）
        CatalogEntry call = ledger.catalog(ledger.full(HostKind.COMPUTER)).stream().filter(c -> c.qualified().equals("Pets.Call")).findFirst().orElseThrow();
        assertNull(call.block());
        assertThrows(IllegalStateException.class, () -> ScriptModuleSpec.builder(HostKind.COMPUTER).namespace("X").block("a", "a"));
    }

    /** 台帳のラベルだけを変えても、プログラムの ID は変わらない（保存した実行状態を復元できる）。 */
    @Test
    void labelsDoNotChangeProgramIdentity() {
        String src = "public class Program : ComputerScript {\npublic override void Main() {\n    Pets.Call(\"a\", times: 2);\n}\n}\n";
        Set<String> ids = new java.util.HashSet<>();
        for (String[] label : new String[][]{null, {"{name} を呼ぶ", "call {name}"}, {"{name} を {times} 回呼ぶ", "call {name} {times} times"}}) {
            List<ScriptLedger.Module> modules = registryModules();
            var b = ScriptModuleSpec.builder(HostKind.COMPUTER).describe("ペット", "Pets").namespace("Pets")
                    .function("Call", "void (string name, int times = 1)").doc("呼ぶ", "Calls");
            if (label != null) b.block(label[0], label[1]);
            modules.add(new ScriptLedger.Module(id("petmod:pets"), b.build()));
            ScriptLedger ledger = ScriptLedger.of(modules, registryNodes());
            assertEquals(List.of(), ledger.validate());
            ids.add(LunexScript.compile(src, ledger.fullDeclarations(HostKind.COMPUTER)).id());
        }
        assertEquals(1, ids.size());
    }

    private static List<BlockForm> forms(HostKind host, String qualified) {
        return LEDGER.catalog(LEDGER.full(host)).stream().filter(c -> c.qualified().equals(qualified) && c.block() != null).map(CatalogEntry::block).toList();
    }

    // ==========================================
    // スナップショットと生成した文書
    // ==========================================

    @Test
    void ledgerMatchesSnapshot() throws IOException {
        StringBuilder sb = new StringBuilder();
        for (HostKind host : HostKind.values()) {
            Context ctx = LEDGER.full(host);
            sb.append("# ").append(host.id()).append(" (").append(host.entry()).append(")\n");
            for (CatalogEntry c : LEDGER.catalog(ctx)) {
                sb.append(c.kind().name().toLowerCase(Locale.ROOT)).append(' ').append(c.qualified());
                if (c.signature().startsWith(":")) sb.append(' ').append(c.signature()); // 親の型（Player : Entity）
                else if (!c.signature().isEmpty()) sb.append(" : ").append(c.signature());
                sb.append("  [").append(c.source()).append("]\n");
                if (c.block() != null) {
                    BlockForm f = c.block();
                    sb.append("    block ").append(f.shape().name().toLowerCase(Locale.ROOT)).append(f.awaitable() ? " await" : "")
                            .append(" | ").append(f.ja().text()).append(" | ").append(f.en().text()).append('\n');
                }
            }
            sb.append('\n');
        }
        compare(SNAPSHOT, sb.toString(), "台帳がスナップショットと異なる（意図した変更なら再生成して差分をレビュー）");
    }


    // ==========================================
    // 補助
    // ==========================================

    private static void compare(Path relative, String actual, String message) throws IOException {
        Path file = projectRoot().resolve(relative);
        boolean update = Boolean.getBoolean("lunex.updateSnapshots") || "true".equalsIgnoreCase(System.getenv("LUNEX_UPDATE_SNAPSHOTS"));
        if (update || !Files.exists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, actual, StandardCharsets.UTF_8);
            if (!update) fail("生成した: " + file + "（内容を確かめて再実行）");
            return;
        }
        assertEquals(Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n"), actual, message);
    }

    private static Path projectRoot() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("settings.gradle"))) dir = dir.getParent();
        assertNotNull(dir);
        return dir;
    }


    private static HostKind host(String target) {
        String id = target.substring(0, target.indexOf(':'));
        for (HostKind h : HostKind.values()) if (h.id().equals(id)) return h;
        throw new AssertionError(target);
    }

    private static boolean has(List<String> lines, String part) {
        return lines.stream().anyMatch(l -> l.contains(part));
    }

    private static ResourceLocation id(String text) {
        return ResourceLocation.parse(text);
    }

    /** 関数の結び付けのキー。イベントは登録の関数 {@code on}（一番外側は {@code .on}、型なら {@code Mob.on}）。 */
    private static String nativeKey(CatalogEntry c) {
        String q = c.qualified();
        if (c.kind() == Kind.EVENT) {
            int dot = q.lastIndexOf('.');
            return dot < 0 ? ".on" : q.substring(0, dot) + ".on";
        }
        return q.contains(".") ? q : "." + q;
    }

    private static Type.Event eventOf(Declarations d, String qualified) {
        int dot = qualified.indexOf('.');
        if (dot < 0) return d.globals().get(qualified) instanceof Type.Event e ? e : null;
        Type t = d.namedTypes().get(qualified.substring(0, dot));
        return t instanceof Type.Opaque o && o.member(qualified.substring(dot + 1)) instanceof Type.Event e ? e : null;
    }

    private static Map<String, List<String>> signatures(HostKind host) {
        return signatures(LEDGER, host);
    }

    private static Map<String, List<String>> signatures(ScriptLedger ledger, HostKind host) {
        Map<String, List<String>> out = new java.util.LinkedHashMap<>();
        for (CatalogEntry c : ledger.catalog(ledger.full(host))) {
            if (c.kind() == Kind.FUNCTION || c.kind() == Kind.PROPERTY) out.computeIfAbsent(c.qualified(), k -> new ArrayList<>()).add(c.signature());
        }
        return out;
    }

    private static List<String> diagnose(String src, HostKind host) {
        return diagnose(src, LEDGER.full(host));
    }

    private static List<String> diagnose(String src, Context ctx) {
        LunexScript.Analysis a = LunexScript.analyze(src, LEDGER.declarations(ctx));
        return a.diagnostics().stream().map(Diagnostic::code).map(c -> c.id()).toList();
    }

    private static List<ScriptLedger.Module> registryModules() {
        List<ScriptLedger.Module> out = new ArrayList<>();
        for (var e : ModRegistries.SCRIPT_MODULE_REGISTRY.entrySet()) out.add(new ScriptLedger.Module(e.getKey().location(), e.getValue()));
        out.sort(java.util.Comparator.comparing(m -> m.id().toString()));
        return out;
    }

    private static List<ScriptLedger.Node> registryNodes() {
        List<ScriptLedger.Node> out = new ArrayList<>();
        for (var e : ModRegistries.BT_NODE_REGISTRY.entrySet()) out.add(new ScriptLedger.Node(e.getKey().location(), e.getValue()));
        return out;
    }
}
