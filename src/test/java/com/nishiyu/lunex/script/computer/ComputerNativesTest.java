package com.nishiyu.lunex.script.computer;

import com.nishiyu.lunex.script.ScriptDirections;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.Permission;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptHost;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * コンピューターのホストの関数（PL-6）。ゲームの中での動きは {@code ComputerScriptGameTests}。
 * <ul>
 *   <li>台帳がコンピューターに宣言した名前（機能・権限をすべて持つとき）に、どれも実装があること（{@code unconnected} が残らない）。
 *       逆に、実装だけあって台帳にない名前（書き間違い）がないこと</li>
 *   <li>権限の決め方・起動プログラムの名前・ワークスペースの外を指す名前・HTTP のローカル宛ての拒否・NBT から JSON の値への変換</li>
 * </ul>
 */
class ComputerNativesTest {

    private static final ScriptLedger LEDGER = ScriptLedger.fromRegistries();

    private static Set<String> requested(ScriptLedger.Context ctx) {
        Set<String> keys = new TreeSet<>();
        LEDGER.natives(ctx, key -> {
            keys.add(key);
            return null;
        });
        return keys;
    }

    @Test
    void everyMachineNameHasAnImplementationAndNoImplementationIsUndeclared() {
        ComputerNatives natives = new ComputerNatives();
        Set<String> wanted = requested(LEDGER.full(HostKind.COMPUTER));
        assertTrue(wanted.size() > 90, "コンピューターの名前が少なすぎる: " + wanted.size());
        List<String> missing = new ArrayList<>();
        for (String k : wanted) if (natives.bind(k) == null && LEDGER.implementation(HostKind.COMPUTER, k) == null) missing.add(k);
        assertEquals(List.of(), missing, "実装のない名前");

        Set<String> extra = new TreeSet<>(natives.keys());
        extra.removeAll(wanted);
        assertEquals(Set.of(), extra, "台帳にない実装（書き間違い）");
    }

    @Test
    void bareContextOmitsFeatureAndPermissionNames() {
        Set<String> bare = requested(ComputerScripts.context(Set.of(), Set.of()));
        assertTrue(bare.contains("Computer.GetLabel"));
        assertTrue(bare.contains(".on"), "イベント（Tick += …）の登録");
        assertFalse(bare.contains("Fs.ReadFile"), "file の権限がなければ Fs はない");
        assertFalse(bare.contains("Http.Get"));
        assertFalse(bare.contains("Commands.ExecCommand"));
        assertFalse(bare.contains("Router.AddDNSRecord"), "ルーターの部品がなければ Router はない");
        assertFalse(bare.contains("Screen.Load"));
    }

    @Test
    void screensListLunexScriptNamespaces() {
        // コンピューターの全体画面の「Script APIs」
        java.util.List<String> bare = ComputerScripts.namespaces(Set.of(), Set.of());
        assertTrue(bare.contains("Computer") && bare.contains("Net"), bare.toString());
        assertFalse(bare.contains("Fs") || bare.contains("Http"), "権限がなければ出さない: " + bare);
        assertTrue(ComputerScripts.namespaces(Set.of(), Set.of(Permission.FILE)).contains("Fs"));
        String router = com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants.FEATURE_ROUTER;
        assertEquals(java.util.List.of("Router"), ComputerScripts.namespacesUnlockedBy(Set.of(router)), "部品の機能で使えるようになる名前空間");
    }

    @Test
    void machinesAlwaysGetFileAndCommandOnlyWithTheUpgrade() {
        Set<Permission> plain = ComputerScripts.permissions(false);
        assertTrue(plain.contains(Permission.FILE));
        assertFalse(plain.contains(Permission.COMMAND));
        assertTrue(plain.contains(Permission.NETWORK), "設定を読む前は enableHttpApi の既定値（真）");
        assertTrue(ComputerScripts.permissions(true).contains(Permission.COMMAND));
    }

    private static final String CHAT_PROGRAM = """
            public class Program : ComputerScript {
                public override void Main() {
                    ChatReceived += (player, message) => { Console.WriteLine(player + message); };
                }
            }
            """;

    @Test
    void chatNeedsThePermissionWhichIsOffByDefault() {
        assertFalse(ComputerScripts.permissions(false).contains(Permission.CHAT));
        assertFalse(ComputerScripts.permissions(true).contains(Permission.CHAT), "コマンドのアップグレードでも付かない");
        ComputerScripts.Compiled off = ComputerScripts.compile(CHAT_PROGRAM, ComputerScripts.context(Set.of(), ComputerScripts.permissions(false)));
        assertFalse(off.ok());
        assertTrue(off.errors().get(0).contains("ChatReceived"), off.errors().toString());
        ComputerScripts.Compiled on = ComputerScripts.compile(CHAT_PROGRAM, ComputerScripts.context(Set.of(), Set.of(Permission.CHAT)));
        assertTrue(on.ok(), on.errors().toString());
        String mob = CHAT_PROGRAM.replace("ComputerScript", "MobScript").replace("void Main()", "async Task Main(Mob mob)");
        assertFalse(com.nishiyu.lunex.script.mob.MobScripts.compile(mob).ok(), "モブにはない");
    }

    @Test
    void chatPrefixesAreRequiredAndRemoved() {
        assertEquals("open", ComputerChat.strip("!", "!open"));
        assertEquals("open the door", ComputerChat.strip("!", "  ! open the door "));
        assertEquals("!open", ComputerChat.strip("!", "!!open"), "除くのは 1 度だけ");
        assertEquals("open", ComputerChat.strip("lx:", "lx:open"));
        assertNull(ComputerChat.strip("!", "open!"));
        assertNull(ComputerChat.strip("!", "!"));
        assertNull(ComputerChat.strip("!", "!   "));
        assertNull(ComputerChat.strip("!", ""));
        assertNull(ComputerChat.strip("", "secret"), "空の記号で全部の発言を渡さない");
        for (Object bad : new Object[]{null, "", " ", "a b", "/", "/lx", "123456789", 1}) assertFalse(ComputerChat.validPrefix(bad), String.valueOf(bad));
        for (Object good : new Object[]{"!", "lx:", "\u3000x".strip(), "12345678"}) assertTrue(ComputerChat.validPrefix(good), String.valueOf(good));
    }

    @Test
    void dayTimeStaysWithinOneDay() {
        assertEquals(0, com.nishiyu.lunex.script.ServerViews.dayTime(0));
        assertEquals(23999, com.nishiyu.lunex.script.ServerViews.dayTime(23999));
        assertEquals(0, com.nishiyu.lunex.script.ServerViews.dayTime(24000));
        assertEquals(18000, com.nishiyu.lunex.script.ServerViews.dayTime(24000L * 200_000 + 18000), "int に収まらない日数");
        assertEquals(23999, com.nishiyu.lunex.script.ServerViews.dayTime(-1));
    }

    @Test
    void worldSamplesInTheGuideAreTheOnesTheGameTestsRun() throws java.io.IOException {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (!java.nio.file.Files.exists(root.resolve("settings.gradle"))) root = root.getParent();
        // 実際のブロックが動くことは GameTest（ServerWorldGameTests）で確かめる。ガイドの例と同じ文であることをここで確かめる
        assertGuideSamples(root, "ServerWorldGameTests", "machines", List.of("night-light", "door", "chat"));
        assertGuideSamples(root, "RadioGameTests", "machines", List.of("radio"));
        assertGuideSamples(root, "RadioGameTests", "mob-programs", List.of("radio"));
    }

    private static void assertGuideSamples(Path root, String testClass, String page, List<String> ids) throws java.io.IOException {
        String tests = java.nio.file.Files.readString(root
                .resolve("src/gametest/java/com/nishiyu/lunex/gametest/" + testClass + ".java")).replaceAll("\\s+", " ");
        String guide = java.nio.file.Files.readString(root
                .resolve("docs/guide/" + page + ".html")).replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
        for (String id : ids) {
            int at = guide.indexOf("id=\"" + id + "\"");
            assertTrue(at >= 0, id);
            int from = guide.indexOf("language-csharp\">", at) + "language-csharp\">".length();
            String code = guide.substring(from, guide.indexOf("</code>", from)).replaceAll("\\s+", " ").trim();
            assertTrue(tests.contains(code), id + " の例: " + code);
        }
    }

    @Test
    void bootProgramNamesDefaultToLunexScript() {
        assertEquals("startup.cs", ComputerHost.fileName(""));
        assertEquals("startup.cs", ComputerHost.fileName(null));
        assertEquals("miner.cs", ComputerHost.fileName("miner"));
        assertEquals("miner.cs", ComputerHost.fileName(" miner.cs "));
        assertEquals("dir/x.cs", ComputerHost.fileName("dir/x"));
    }

    @Test
    void filePathsStayInsideTheWorkspace(@TempDir Path dir) {
        Path base = dir.toAbsolutePath().normalize();
        assertEquals(base.resolve("a.txt"), ComputerNatives.safePath(base, "a.txt"));
        assertEquals(base.resolve("sub").resolve("b.json"), ComputerNatives.safePath(base, "/sub/b.json"));
        assertNull(ComputerNatives.safePath(base, "../x"));
        assertNull(ComputerNatives.safePath(base, "C:/Windows/x"));
        assertNull(ComputerNatives.safePath(base, ".lifespan"));
        assertNull(ComputerNatives.safePath(base, "sub/.lifespan"));
        assertNull(ComputerNatives.safePath(base, "sub/.Lunex-save.tmp"), "Lunex の書きかけ（Windows では大文字でも同じファイル）");
        assertNull(ComputerNatives.safePath(base, null));
    }

    @Test
    void httpRejectsLocalAddressesAndOtherSchemes() {
        Map<String, Object> local = HttpRequests.send("http://127.0.0.1:1/", "GET", null, Map.of());
        assertEquals(false, local.get("Ok"));
        assertEquals(0, local.get("Status"));
        assertTrue(((String) local.get("Error")).contains("blocked"), String.valueOf(local.get("Error")));
        Map<String, Object> lan = HttpRequests.send("http://192.168.0.1/", "GET", null, Map.of());
        assertTrue(((String) lan.get("Error")).contains("blocked"));
        Map<String, Object> file = HttpRequests.send("file:///etc/passwd", "GET", null, Map.of());
        assertEquals(false, file.get("Ok"));
        assertTrue(((String) file.get("Error")).contains("unsupported"), String.valueOf(file.get("Error")));
        assertEquals(Set.of("Ok", "Status", "Body", "Error"), local.keySet(), "HttpResponse の形（項目は PascalCase）");
    }

    @Test
    void nbtBecomesJsonShapedValues() {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", "minecraft:stone");
        tag.putInt("count", 3);
        tag.putDouble("f", 0.5);
        ListTag list = new ListTag();
        list.add(StringTag.valueOf("a"));
        tag.put("list", list);
        tag.put("ints", new IntArrayTag(new int[]{1, 2}));
        Object v = ComputerNatives.tagToJava(tag, 0);
        assertEquals(Map.of("id", "minecraft:stone", "count", 3, "f", 0.5, "list", List.of("a"), "ints", List.of(1, 2)), v);
    }

    @Test
    void relativeDirectionsAreRejectedWhereAWorldFaceIsNeeded() {
        assertEquals(Direction.NORTH, ScriptDirections.requireAbsolute(ScriptDirections.of("North"), "Probe.GetRedstone"));
        var e = assertThrows(com.nishiyu.lunex.script.lang.run.ScriptError.class,
                () -> ScriptDirections.requireAbsolute(ScriptDirections.of("Front"), "Probe.GetRedstone"));
        assertEquals(RuntimeCode.HOST_ERROR, e.code());
        assertTrue(e.message(Locale.JAPANESE).contains("Direction.Front"), e.message(Locale.JAPANESE));
        // 定義にない番号（(Direction)42）も絶対方向ではない（PC-6a）
        var odd = assertThrows(com.nishiyu.lunex.script.lang.run.ScriptError.class,
                () -> ScriptDirections.requireAbsolute(new com.nishiyu.lunex.script.lang.run.EnumValue(ScriptDirections.TYPE, 42), "Probe.GetRedstone"));
        assertTrue(odd.message(Locale.JAPANESE).contains("(Direction)42"), odd.message(Locale.JAPANESE));
        // Direction 以外の値は受け取らない
        assertThrows(com.nishiyu.lunex.script.lang.run.ScriptError.class, () -> ScriptDirections.requireAbsolute("North", "Probe.GetRedstone"));
    }

    @Test
    void directionValuesMatchTheLedgerEnum() {
        // ホストが作る Direction の値（ScriptDirections）と台帳の enum は、項目と番号まで同じ（PC-6a）
        for (com.nishiyu.lunex.script.lang.decl.HostKind h : com.nishiyu.lunex.script.lang.decl.HostKind.values()) {
            var t = LEDGER.fullDeclarations(h).namedTypes().get("Direction");
            assertEquals(ScriptDirections.TYPE.describe(), ((com.nishiyu.lunex.script.lang.types.Type.EnumType) t).describe(), h.toString());
        }
        assertEquals(2, ScriptDirections.of(Direction.NORTH).value());
        assertEquals("Up", ScriptDirections.of(Direction.UP).name());
        assertEquals(6, ScriptDirections.absolutes().count());
    }

    @Test
    void consoleLinesAndBootProgramsCompileAgainstTheMachineDeclarations() {
        ScriptLedger.Context ctx = ComputerScripts.context(Set.of(), ComputerScripts.permissions(false));
        assertTrue(ComputerScripts.compile("public class Program : ComputerScript {\npublic override void Main() {\n    Console.WriteLine(Computer.GetLabel());\n}\n}\n", ctx).ok());
        ComputerScripts.Compiled bad = ComputerScripts.compile("public class Program : ComputerScript {\npublic override void Main() {\n    Commands.ExecCommand(\"say hi\");\n}\n}\n", ctx);
        assertFalse(bad.ok(), "command の権限がないコンピューターでは commands がない");
        assertFalse(bad.errors().isEmpty());
        assertTrue(bad.errors().get(0).startsWith("3:"), bad.errors().get(0));
        // 機能・権限の組ごとに 1 組を共有する
        assertSame(ComputerScripts.natives(ctx), ComputerScripts.natives(ComputerScripts.context(Set.of(), EnumSet.copyOf(ComputerScripts.permissions(false)))));
    }

    @Test
    void anEventDispatchesOnlyToSubscribers() {
        ScriptLedger.Context ctx = LEDGER.full(HostKind.COMPUTER);
        String src = """
                public class Program : ComputerScript {
                    public override void Main() {
                        int ticks = 0;
                        Tick += () => { ticks = ticks + 1; };
                    }
                }
                """;
        ComputerScripts.Compiled c = ComputerScripts.compile(src, ctx);
        assertTrue(c.ok(), c.errors().toString());
        ScriptInstance inst = ScriptInstance.create(c.program(), ComputerScripts.natives(ctx), new ScriptHost() {
        }, Limits.DEFAULT);
        assertTrue(inst.invokeMain().ok());
        assertTrue(inst.isSubscribed("Tick"));
        assertFalse(inst.isSubscribed("NetReceive"));
    }
}
