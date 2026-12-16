package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.lua.BaseLuaVM;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.luaj.vm2.LuaValue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * PX-0 の基準線: 実際にワールド上で起動した VM のグローバル名（1 階層下のキーまで）を
 * {@code src/gametest/resources/snapshots/lua_globals.txt} と比較する。
 * <p>
 * エディタカタログ（{@code EditorCatalogSnapshotTest}）は「補完に出る名前」、このテストは「実行時に存在する名前」を固定し、
 * 両者のずれ（補完に出るのに存在しない API 等）を差分として見えるようにする。
 * 意図的に変更したときは環境変数 {@code LUNEX_UPDATE_SNAPSHOTS=true} で再生成し、差分をレビューすること。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class LuaGlobalsSnapshotGameTests {

    private static final Path SNAPSHOT = Path.of("src", "gametest", "resources", "snapshots", "lua_globals.txt");
    private static final BlockPos CENTER = new BlockPos(3, 2, 3);

    /** グローバル名と型、テーブルは 1 階層下のキーを列挙して 1 つの文字列にまとめる Lua。 */
    static final String INTROSPECT = """
            local out = {}
            for k, v in pairs(_G) do
              local line = tostring(k) .. ":" .. type(v)
              if type(v) == "table" and k ~= "_G" then
                local keys = {}
                for k2 in pairs(v) do keys[#keys + 1] = tostring(k2) end
                local mt = getmetatable(v)
                if mt and type(mt.__index) == "table" then
                  for k2 in pairs(mt.__index) do keys[#keys + 1] = tostring(k2) end
                end
                table.sort(keys)
                local uniq, last = {}, nil
                for _, x in ipairs(keys) do if x ~= last then uniq[#uniq + 1] = x end last = x end
                line = line .. " {" .. table.concat(uniq, ",") .. "}"
              end
              out[#out + 1] = line
            end
            table.sort(out)
            lunex_snapshot = table.concat(out, "\\n")
            system.sleep(600000)
            """;

    @GameTest(template = "grid_floor", timeoutTicks = 200)
    public static void runningVmGlobalsMatchSnapshot(GameTestHelper helper) {
        // マシン VM（シンプルマシン単体＝メインフレーム未構成でのプログラム実行）。VM は BE の onLoad（次 tick）で作られる
        helper.setBlock(CENTER, ModRegistries.SIMPLE_MACHINE.get());
        // Entity VM（Lua 制御 BioMob）
        CustomBioMobEntity mob = BioMobBehaviorGameTests.spawn(helper, CENTER.east(2), List.of(), List.of("mechanical"), 0);
        mob.vm.startCode(INTROSPECT, "globals_snapshot.lua");

        BaseLuaVM[] machineVm = new BaseLuaVM[1];
        helper.runAfterDelay(2, () -> {
            SimpleMachineBlockEntity machine = (SimpleMachineBlockEntity) helper.getBlockEntity(CENTER);
            machineVm[0] = machine.getCore().vm;
            helper.assertTrue(machineVm[0] != null, "シンプルマシンの VM が作られていない");
            machineVm[0].startCode(INTROSPECT, "globals_snapshot.lua");

            helper.succeedWhen(() -> {
                String m = withoutAddons(snapshotOf(machineVm[0]), com.nishiyu.lunex.lua.VmKind.MACHINE);
                String e = withoutAddons(snapshotOf(mob.vm), com.nishiyu.lunex.lua.VmKind.ENTITY);
                helper.assertTrue(m != null, "マシン VM の列挙が終わっていない");
                helper.assertTrue(e != null, "Entity VM の列挙が終わっていない: " + mob.getPersistentData().getString("LastError"));
                String actual = "[machine]\n" + m + "\n[entity]\n" + e + "\n";
                machineVm[0].stopProgram();
                mob.vm.stopProgram();
                String problem = compare(actual);
                if (problem != null) helper.fail(problem);
            });
        });
    }

    /** 拡張 MOD（lunex 以外の名前空間）のモジュールが定義するグローバルを除く（拡張経路は LedgerAddonGameTests で検証する）。 */
    private static String withoutAddons(String snapshot, com.nishiyu.lunex.lua.VmKind kind) {
        if (snapshot == null) return null;
        java.util.Set<String> addon = new java.util.HashSet<>();
        for (var spec : com.nishiyu.lunex.lua.LuaBinder.modulesFor(kind)) {
            if (!ModRegistries.LUA_MODULE_REGISTRY.getKey(spec).getNamespace().equals(com.nishiyu.lunex.Lunex.MODID)) addon.addAll(spec.globals());
        }
        // Goal の DSL（GoalCondition / GoalAction）に拡張部品が足した分類も除く
        java.util.Set<String> lunexCategories = new java.util.HashSet<>();
        java.util.Set<String> addonCategories = new java.util.HashSet<>();
        for (var spec : ModRegistries.GOAL_COMPONENT_REGISTRY) {
            String category = spec.name().split("\\.")[0];
            if (ModRegistries.GOAL_COMPONENT_REGISTRY.getKey(spec).getNamespace().equals(com.nishiyu.lunex.Lunex.MODID)) lunexCategories.add(category);
            else addonCategories.add(category);
        }
        addonCategories.removeAll(lunexCategories);
        return java.util.Arrays.stream(snapshot.split("\n"))
                .filter(line -> !addon.contains(line.substring(0, Math.max(0, line.indexOf(':')))))
                .map(line -> line.startsWith("GoalAction:") || line.startsWith("GoalCondition:") ? withoutKeys(line, addonCategories) : line)
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    private static String withoutKeys(String line, java.util.Set<String> keys) {
        int open = line.indexOf('{');
        if (open < 0 || keys.isEmpty()) return line;
        String inner = line.substring(open + 1, line.length() - 1);
        String kept = java.util.Arrays.stream(inner.split(",")).filter(k -> !keys.contains(k)).collect(java.util.stream.Collectors.joining(","));
        return line.substring(0, open + 1) + kept + "}";
    }

    private static String snapshotOf(BaseLuaVM vm) {
        if (vm == null || vm.globals == null) return null;
        LuaValue v = vm.globals.get("lunex_snapshot");
        return v.isstring() ? v.tojstring() : null;
    }

    /** 一致すれば null、異なれば失敗理由。 */
    static String compare(String actual) {
        try {
            Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
            while (dir != null && !Files.exists(dir.resolve("settings.gradle"))) dir = dir.getParent();
            if (dir == null) return "プロジェクトルートが見つからない";
            Path file = dir.resolve(SNAPSHOT);
            boolean update = "true".equalsIgnoreCase(System.getenv("LUNEX_UPDATE_SNAPSHOTS"));
            if (update || !Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, actual, StandardCharsets.UTF_8);
                return update ? null : "スナップショットが無かったため生成した: " + file;
            }
            String expected = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
            return expected.equals(actual) ? null
                    : "VM のグローバル名がスナップショットと異なる:\n--- expected\n" + expected + "\n--- actual\n" + actual;
        } catch (IOException ex) {
            return "スナップショット入出力に失敗: " + ex;
        }
    }
}
