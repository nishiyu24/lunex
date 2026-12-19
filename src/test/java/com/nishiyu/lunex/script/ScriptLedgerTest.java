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
        assertEquals(List.of("Node (params Node[] children)"), ai.get("bt.sequence"));
        assertEquals(List.of("Node (Node child)", "Node (int times, Node child)"), ai.get("bt.loop"));
        assertEquals(List.of("Node (params Node[] children)", "Node (string policy, params Node[] children)"), ai.get("bt.parallel"));
        assertEquals(List.of("Node (int ticks, Node child)"), ai.get("bt.timeout"));
        assertEquals(List.of("Node (string id)"), ai.get("bt.behavior"));
        assertNull(ai.get("bt.guard"), "2 つの子を取る guard は bt.when に変わる");
        assertEquals(List.of("Act (Entity target, { double? distance; double? speed; }? options = null)",
                "Act (Pos target, { double? distance; double? speed; }? options = null)"), ai.get("Mob.moveTo"));
        assertEquals(List.of("observe bool ()"), ai.get("Mob.burning"));
        assertEquals(List.of("observe bool (double percent)"), ai.get("Mob.healthBelow"));
        assertEquals(List.of("Act (string id, { Entity? target; }? options = null)"), ai.get("Mob.skill"));
        assertEquals(List.of("Act (string result, string ingredients, { int? count; }? options = null)"), ai.get("Mob.craft"));
        // 個別プログラムの Mob.moveTo は別の形（ホストごとに宣言が分かれる）
        assertEquals(List.of("void (int x, int y, int z)"), signatures(HostKind.MOB).get("Mob.moveTo"));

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
        assertTrue(covered.contains("bt.cond.entity_near"), "記憶へ書く葉は宣言で書き表す（mob.sense）");
        assertTrue(ai.containsKey("Mob.sense"));
    }

    @Test
    void aiProgramsUseDerivedLeavesInsideConditionsAndActions() {
        String ok = """
                public class Program : AiScript {
                    public override Node Main(Mob mob) {
                        Pos? water = null;
                        return bt.priority(
                            bt.when(() => mob.burning() || mob.healthBelow(30.0), bt.run(() => mob.panic())),
                            bt.sequence(
                                bt.run(() => mob.findWater(p => { water = p; })),
                                bt.run(() => {
                                    var w = water;
                                    if (w == null) {
                                        return mob.lookAround();
                                    }
                                    return mob.moveTo(w, { speed: 1.2 });
                                })
                            ),
                            bt.loop(3, bt.chance(0.5))
                        );
                    }
                }
                """;
        assertEquals(List.of(), diagnose(ok, HostKind.AI));
        // 行動（Act を返す関数）は値を読むだけの関数ではないので、条件に書けない
        String bad = "public class Program : AiScript {\npublic override Node Main(Mob mob) {\n    return bt.when(() => mob.panic() != null, bt.behavior(\"x\"));\n}\n}\n";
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
                    default -> {
                        String key = nativeKey(c);
                        catalogKeys.add(key);
                        String name = key.startsWith(".") ? key.substring(1) : key;
                        assertTrue(ScriptLedger.exists(decls, name), host + " の宣言に " + name);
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
                } else {
                    declared.add("." + g.getKey());
                }
            }
            for (var t : decls.namedTypes().entrySet()) {
                if (std.namedTypes().containsKey(t.getKey())) continue; // 標準の型（Random）
                if (t.getValue() instanceof Type.Opaque o) for (String m : o.memberNames()) if (o.declaringType(m) == o) declared.add(t.getKey() + "." + m);
            }
            assertEquals(declared, catalogKeys, host + " の宣言と補完");
        }
    }

    @Test
    void unconnectedFunctionsFailWithAMissingNativeErrorAndBindersReplaceThem() {
        String src = "public class Program : MachineScript {\npublic override void Main() {\n    system.chat(\"hi\");\n}\n}\n";
        Context ctx = LEDGER.full(HostKind.MACHINE);
        CompiledProgram program = LunexScript.compile(src, LEDGER.declarations(ctx));
        ScriptInstance stub = ScriptInstance.create(program, LEDGER.natives(ctx, null), new ScriptHost() {
        }, Limits.DEFAULT);
        ScriptInstance.InvokeResult r = stub.invokeMain();
        assertFalse(r.ok());
        assertEquals(RuntimeCode.MISSING_NATIVE, r.error().code());
        assertEquals("system.chat はこのホストで使えません", r.error().message(Locale.JAPANESE));

        List<String> said = new ArrayList<>();
        Natives bound = LEDGER.natives(ctx, key -> key.equals("system.chat") ? c -> {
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
            public class Program : MachineScript {
                public override void Main() {
                    on("redstone", async (side, power) => {
                        var res = await http.get("https://example.com");
                        Console.WriteLine(res.body);
                    });
                }
            }
            """;

    @Test
    void permissionsAndFeaturesHideNamesFromTheChecker() {
        String probe = "lunex:probe";
        assertEquals(List.of(), diagnose(HTTP_EXAMPLE, new Context(HostKind.MACHINE, Set.of(probe), Set.of(Permission.NETWORK))));
        // 権限 network がなければ http がない
        assertTrue(diagnose(HTTP_EXAMPLE, new Context(HostKind.MACHINE, Set.of(probe), Set.of())).contains("undeclared"));
        // 機能 probe がなければ redstone のイベントがない
        assertTrue(diagnose(HTTP_EXAMPLE, new Context(HostKind.MACHINE, Set.of(), Set.of(Permission.NETWORK))).contains("unknown_event"));
        Declarations bare = LEDGER.declarations(Context.bare(HostKind.MACHINE));
        for (String g : List.of("http", "fs", "commands", "probe", "rs", "router", "screen", "speaker")) {
            assertFalse(bare.globals().containsKey(g), g + " は権限か機能が要る");
        }
        for (String g : List.of("inventory", "net", "machine", "database", "printer", "system", "on", "Direction", "Console", "Math", "Random", "Array", "wait")) {
            assertTrue(bare.globals().containsKey(g), g);
        }
        // ホストが違えば名前も違う
        assertFalse(LEDGER.fullDeclarations(HostKind.SCREEN).globals().containsKey("inventory"));
        assertTrue(LEDGER.fullDeclarations(HostKind.SCREEN).globals().containsKey("fetch"));
        assertFalse(LEDGER.fullDeclarations(HostKind.MACHINE).namedTypes().containsKey("Mob"));
    }

    @Test
    void programsCompiledWithMorePermissionsFailToLink() {
        Context full = LEDGER.full(HostKind.MACHINE);
        CompiledProgram program = LunexScript.compile(HTTP_EXAMPLE, LEDGER.declarations(full));
        // 権限を外したホストの関数では読み込めない（候補に出ないだけでなく、実行もできない。§7.3）
        Context noNetwork = new Context(HostKind.MACHINE, full.features(), EnumSet.of(Permission.FILE, Permission.COMMAND));
        ScriptInstance.LinkException e = assertThrows(ScriptInstance.LinkException.class,
                () -> ScriptInstance.create(program, LEDGER.natives(noNetwork, null), new ScriptHost() {
                }, Limits.DEFAULT));
        assertEquals(Set.of("http.get"), e.missing());
        assertDoesNotThrow(() -> ScriptInstance.create(program, LEDGER.natives(full, null), new ScriptHost() {
        }, Limits.DEFAULT));
    }

    @Test
    void aiHostCannotAwait() {
        Declarations ai = LEDGER.fullDeclarations(HostKind.AI);
        assertFalse(ai.globals().containsKey("wait"), "AI の宣言に wait はない");
        List<String> tasks = new ArrayList<>();
        for (var g : ai.globals().entrySet()) collectTasks(g.getKey(), g.getValue(), tasks);
        for (var t : ai.namedTypes().entrySet()) collectTasks(t.getKey(), t.getValue(), tasks);
        assertEquals(List.of(), tasks, "AI の API は Task を返さない");
        String src = "public class Program : AiScript {\npublic override Node Main(Mob mob) {\n    wait(1);\n    return bt.behavior(\"x\");\n}\n}\n";
        assertTrue(diagnose(src, HostKind.AI).contains("undeclared"));
        assertTrue(LEDGER.fullDeclarations(HostKind.MOB).globals().containsKey("wait"));
        // AI のホストの関数の結び付けにも wait はない
        assertFalse(LEDGER.natives(LEDGER.full(HostKind.AI), null).keys().contains(".wait"));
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
                .member("Mob", "pet", "Act (Entity target)").doc("なでる", "Pets the target")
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
        assertEquals(List.of("Act (Entity target)"), ai.get("Mob.pet"));
        assertEquals(List.of("Act (Entity target, { int? ticks; }? options = null)"), ai.get("Mob.groom"));

        // 宣言で書き表して coversNodes に載せれば警告は消える
        modules.add(new ScriptLedger.Module(id("petmod:memory"), ScriptModuleSpec.builder(HostKind.AI)
                .describe("覚える", "Remembering")
                .coversNodes("bt.action.remember")
                .member("Mob", "remember", "Act (Action<Entity> found)").doc("覚える", "Remembers")
                .build()));
        ScriptLedger covered = ScriptLedger.of(modules, nodes);
        assertEquals(List.of(), covered.validate());
        assertEquals(List.of(), covered.warnings());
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
        ScriptModuleSpec broken = ScriptModuleSpec.builder(HostKind.MACHINE).describe("壊れた宣言", "Broken")
                .coversNodes("bt.action.no_such_node")
                .namespace("broken")
                .function("nodoc", "void ()")
                .build();
        List<ScriptLedger.Module> withBroken = registryModules();
        withBroken.add(new ScriptLedger.Module(id("lunex:broken"), broken));
        List<String> p2 = ScriptLedger.of(withBroken, registryNodes()).validate();
        assertTrue(has(p2, "broken.nodoc の説明（日英）がそろっていない"), p2.toString());
        assertTrue(has(p2, "が書き表すノード bt.action.no_such_node がない"), p2.toString());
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

    private static String nativeKey(CatalogEntry c) {
        String q = c.qualified();
        if (c.kind() == Kind.EVENT) {
            int dot = q.indexOf(".on(\"");
            return dot < 0 ? ".on" : q.substring(0, dot) + ".on";
        }
        return q.contains(".") ? q : "." + q;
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
