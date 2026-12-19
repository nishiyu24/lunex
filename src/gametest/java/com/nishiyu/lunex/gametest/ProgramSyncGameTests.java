package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import com.nishiyu.lunex.lua.ServerProgramData;
import com.nishiyu.lunex.network.ProgramSync;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * サーバー側のプログラムの保存（PL-4。{@link ProgramSync}）。エディタの保存は版を比べ、ワークスペースの外には書かない。
 * <ul>
 *   <li>基準の版が今の版と同じなら保存し、新しい版を返す。違えば保存せず、今の版を返す（{@code conflict}）</li>
 *   <li>版を渡さない保存（旧来の Lua の編集）は従来どおり上書きする</li>
 *   <li>{@code ..}・隠しファイル・不正なワークスペース ID は読み書きしない。{@code .lx} は拡張子を保つ</li>
 * </ul>
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class ProgramSyncGameTests {

    private static final String TEMPLATE = "grid_floor";

    private static String freshWorkspace() {
        return "gt_sync_" + UUID.randomUUID().toString().substring(0, 8);
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void savingChecksTheBaseRevision(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        String ws = freshWorkspace();
        try {
            String empty = ProgramFiles.revision("");
            ProgramSync.SaveResult first = ProgramSync.save(server, ws, "a.lx", "void main() {}\n", empty);
            helper.assertTrue(first.status() == ProgramSync.Status.SAVED, "新しいファイルは空の版を基準に保存できる: " + first);
            helper.assertTrue(first.revision().equals(ProgramFiles.revision("void main() {}\n")), "新しい版");
            helper.assertTrue(ProgramSync.read(server, ws, "a.lx").equals("void main() {}\n"), "読み直せる");
            helper.assertTrue(ServerProgramData.getPrograms(ws).containsKey("a.lx"), ".lx のまま保存（a.lx.lua にならない）");
            helper.assertTrue(!ServerProgramData.getPrograms(ws).containsKey("a.lx.lua"), "a.lx.lua を作らない");

            // 別の編集が先に保存した後、古い版を基準にした保存は拒む
            ProgramSync.SaveResult stale = ProgramSync.save(server, ws, "a.lx", "void main() { }\n", empty);
            helper.assertTrue(stale.status() == ProgramSync.Status.CONFLICT, "古い版を基準にした保存: " + stale);
            helper.assertTrue(stale.revision().equals(first.revision()), "今の版を返す");
            helper.assertTrue(ProgramSync.read(server, ws, "a.lx").equals("void main() {}\n"), "上書きしない");

            ProgramSync.SaveResult next = ProgramSync.save(server, ws, "a.lx", "void main() {\n}\n", first.revision());
            helper.assertTrue(next.status() == ProgramSync.Status.SAVED, "今の版を基準にすれば保存できる: " + next);

            // 版を渡さない保存（旧来の Lua）は上書きする
            ProgramSync.SaveResult legacy = ProgramSync.save(server, ws, "boot", "void main() {\n}\n", null);
            helper.assertTrue(legacy.status() == ProgramSync.Status.SAVED, "旧来の保存");
            helper.assertTrue(ProgramSync.read(server, ws, "boot.lx").equals("void main() {\n}\n"), "拡張子のない名前は .lx（PL-6c。以前は .lua）");
            helper.assertTrue(ProgramSync.read(server, ws, "boot.lua").isEmpty(), ".lua にはしない");
            helper.succeed();
        } finally {
            cleanup(server, ws);
        }
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void namesOutsideTheWorkspaceAreRefused(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        String ws = freshWorkspace();
        Path base = WorkspaceManager.getBaseDir(server);
        try {
            for (String bad : new String[]{"../escape.lua", "a/../../escape.lua", ".hidden.lua", "a\\..\\escape.lua", "/abs.lua"}) {
                ProgramSync.SaveResult r = ProgramSync.save(server, ws, bad, "x", null);
                helper.assertTrue(r.status() == ProgramSync.Status.REJECTED && r.reason().equals("bad_name"), bad + ": " + r);
                helper.assertTrue(ProgramSync.read(server, ws, bad).isEmpty(), bad + " は読まない");
                helper.assertTrue(!ProgramSync.delete(server, ws, bad), bad + " は消さない");
            }
            helper.assertTrue(!Files.exists(base.resolve("escape.lua")), "ワークスペースの外に書いていない");
            ProgramSync.SaveResult badWs = ProgramSync.save(server, "../" + ws, "a.lx", "x", null);
            helper.assertTrue(badWs.status() == ProgramSync.Status.REJECTED, "ワークスペース ID に .. : " + badWs);
            helper.succeed();
        } finally {
            cleanup(server, ws);
        }
    }

    private static void cleanup(MinecraftServer server, String ws) {
        ServerProgramData.workspaces.remove(ws);
        WorkspaceManager.deleteWorkspace(server, ws);
        try {
            Path dir = net.neoforged.fml.loading.FMLPaths.GAMEDIR.get().resolve(com.nishiyu.lunex.common.Config.WORKSPACE_DIR.get()).resolve(ws);
            if (Files.exists(dir)) {
                try (var s = Files.walk(dir)) {
                    s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        } catch (Exception ignored) {
        }
    }
}
