package com.nishiyu.lunex.lua;

import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.lua.EditorCatalog.SuggestionDef;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PX-0 の基準線: VM 種別ごとのエディタカタログ（{@code get_api_data} の応答）と予約グローバル名を
 * {@code src/test/resources/snapshots/editor_catalog.txt} と比較する。
 * <p>
 * カタログ・予約名は Lua モジュール／イベント台帳から派生する（{@link EditorCatalog}・{@link LuaBinder}）。
 * PX-0（旧 APIRegistry）からの差分は、COMPILATION_SPEC §10.5 PX に挙げた意図的な修正だけであること。
 * 意図的に変更したときは環境変数 {@code LUNEX_UPDATE_SNAPSHOTS=true} で再生成し、差分をレビューする。
 * 説明文は含めない（公開面＝名前・引数・戻り値・実行ピンだけを固定する）。
 */
class EditorCatalogSnapshotTest {

    private static final Path SNAPSHOT = Path.of("src", "test", "resources", "snapshots", "editor_catalog.txt");

    @Test
    void catalogMatchesSnapshot() throws IOException {
        StringBuilder sb = new StringBuilder();
        section(sb, "machine", lunexOnly(EditorCatalog.suggestions(VmKind.MACHINE), VmKind.MACHINE));
        section(sb, "entity", lunexOnly(EditorCatalog.suggestions(VmKind.ENTITY), VmKind.ENTITY));
        section(sb, "client", lunexOnly(EditorCatalog.suggestions(VmKind.CLIENT), VmKind.CLIENT));

        sb.append("[goal_components]\n");
        Set<String> comps = new TreeSet<>();
        for (GoalComponentSpec.Kind kind : GoalComponentSpec.Kind.values()) {
            for (GoalComponentSpec<?> spec : GoalComponentSpec.all(kind)) {
                if (!GoalComponentSpec.idOf(spec).getNamespace().equals("lunex")) continue;
                comps.add(kind.name().toLowerCase() + " " + spec.name() + "(" + String.join(", ", spec.params().legacy()) + ")");
            }
        }
        comps.forEach(c -> sb.append(c).append('\n'));

        reserved(sb, "machine", lunexOnlyNames(LuaBinder.reservedGlobals(VmKind.MACHINE), VmKind.MACHINE));
        reserved(sb, "entity", lunexOnlyNames(LuaBinder.reservedGlobals(VmKind.ENTITY), VmKind.ENTITY));

        compare(sb.toString());
    }

    // 同じクラスパスの拡張 MOD（lunex_gametest）の宣言は、Lunex 本体の公開面のスナップショットから除く

    private static Set<String> addonNames(VmKind kind) {
        Set<String> out = new HashSet<>();
        for (LuaModuleSpec m : LuaBinder.modulesFor(kind)) {
            if (!ModRegistries.LUA_MODULE_REGISTRY.getKey(m).getNamespace().equals("lunex")) out.addAll(m.globals());
        }
        for (LuaEventSpec e : LuaBinder.eventsFor(kind)) {
            if (!ModRegistries.LUA_EVENT_REGISTRY.getKey(e).getNamespace().equals("lunex")) out.add(e.handlerName());
        }
        return out;
    }

    private static List<SuggestionDef> lunexOnly(List<SuggestionDef> defs, VmKind kind) {
        Set<String> addon = addonNames(kind);
        return defs.stream().filter(d -> !addon.contains(d.module) && !("event".equals(d.type) && addon.contains(d.name))).toList();
    }

    private static Set<String> lunexOnlyNames(Set<String> names, VmKind kind) {
        Set<String> out = new TreeSet<>(names);
        out.removeAll(addonNames(kind));
        return out;
    }

    static void section(StringBuilder sb, String kind, List<SuggestionDef> defs) {
        sb.append("[").append(kind).append("]\n");
        Set<String> lines = new TreeSet<>();
        for (SuggestionDef d : defs) lines.add(line(d));
        lines.forEach(l -> sb.append(l).append('\n'));
    }

    static String line(SuggestionDef d) {
        String qualified = d.module == null || d.module.isEmpty() ? d.name : d.module + "." + d.name;
        return d.type + " " + qualified
                + "(" + String.join(", ", nn(d.args)) + ")"
                + " -> (" + String.join(", ", nn(d.rets)) + ")"
                + (d.isAsync ? " async" : "")
                + (d.hasExecIn ? "" : " noExecIn")
                + " outs=" + nn(d.execOuts);
    }

    static void reserved(StringBuilder sb, String kind, Set<String> names) {
        sb.append("[reserved:").append(kind).append("]\n");
        new TreeSet<>(names).forEach(n -> sb.append(n).append('\n'));
    }

    private static List<String> nn(List<String> l) {
        return l == null ? List.of() : new ArrayList<>(l);
    }

    static void compare(String actual) throws IOException {
        Path file = projectRoot().resolve(SNAPSHOT);
        boolean update = Boolean.getBoolean("lunex.updateSnapshots") || "true".equalsIgnoreCase(System.getenv("LUNEX_UPDATE_SNAPSHOTS"));
        if (update || !Files.exists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, actual, StandardCharsets.UTF_8);
            if (!update) fail("スナップショットが無かったため生成した: " + file + "（内容を確認して再実行）");
            return;
        }
        String expected = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertEquals(expected, actual, "エディタカタログ・予約名がスナップショットと異なる（意図した変更なら再生成して差分をレビュー）");
    }

    static Path projectRoot() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("settings.gradle"))) dir = dir.getParent();
        assertNotNull(dir, "プロジェクトルートが見つからない");
        return dir;
    }
}
