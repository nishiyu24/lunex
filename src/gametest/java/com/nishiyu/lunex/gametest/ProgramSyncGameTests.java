package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import com.nishiyu.lunex.network.ProgramSync;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * サーバー側のプログラムの保存（PL-4。{@link ProgramSync}）。エディタの保存は版を比べ、ワークスペースの外には書かない。
 * <ul>
 *   <li>基準の版が今の版と同じなら保存し、新しい版を返す。違えば保存せず、今の版を返す（{@code conflict}）</li>
 *   <li>版を渡さない保存（.cs 以外のファイルの編集）は上書きする</li>
 *   <li>{@code ..}・隠しファイル・不正なワークスペース ID は読み書きしない。{@code .cs} は拡張子を保つ</li>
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
        String ws = freshWorkspace();
        try {
            String empty = ProgramFiles.revision("");
            ProgramSync.SaveResult first = ProgramSync.save(ws, "a.cs", "public class Program : MachineScript {\npublic override void Main() {}\n}\n", empty);
            helper.assertTrue(first.status() == ProgramSync.Outcome.SAVED, "新しいファイルは空の版を基準に保存できる: " + first);
            helper.assertTrue(first.revision().equals(ProgramFiles.revision("public class Program : MachineScript {\npublic override void Main() {}\n}\n")), "新しい版");
            helper.assertTrue(ProgramSync.read(ws, "a.cs").text().equals("public class Program : MachineScript {\npublic override void Main() {}\n}\n"), "読み直せる");
            helper.assertTrue(Files.exists(WorkspaceManager.getBaseDir().resolve(ws).resolve("a.cs")), ".cs のまま保存");

            // 別の編集が先に保存した後、古い版を基準にした保存は拒む
            ProgramSync.SaveResult stale = ProgramSync.save(ws, "a.cs", "public class Program : MachineScript {\npublic override void Main() { }\n}\n", empty);
            helper.assertTrue(stale.status() == ProgramSync.Outcome.CONFLICT, "古い版を基準にした保存: " + stale);
            helper.assertTrue(stale.revision().equals(first.revision()), "今の版を返す");
            helper.assertTrue(ProgramSync.read(ws, "a.cs").text().equals("public class Program : MachineScript {\npublic override void Main() {}\n}\n"), "上書きしない");

            ProgramSync.SaveResult next = ProgramSync.save(ws, "a.cs", "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n", first.revision());
            helper.assertTrue(next.status() == ProgramSync.Outcome.SAVED, "今の版を基準にすれば保存できる: " + next);

            // 版を渡さない保存は上書きする
            ProgramSync.SaveResult plain = ProgramSync.save(ws, "boot", "public class Program : MachineScript {\npublic override void Main() {\n}\n}\n", null);
            helper.assertTrue(plain.status() == ProgramSync.Outcome.SAVED, "版を渡さない保存");
            helper.assertTrue(ProgramSync.read(ws, "boot.cs").text().equals("public class Program : MachineScript {\npublic override void Main() {\n}\n}\n"), "拡張子のない名前は .cs");
            helper.succeed();
        } finally {
            cleanup(ws);
        }
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void namesOutsideTheWorkspaceAreRefused(GameTestHelper helper) {
        String ws = freshWorkspace();
        Path base = WorkspaceManager.getBaseDir();
        try {
            for (String bad : new String[]{"../escape.txt", "a/../../escape.txt", ".hidden.txt", "a\\..\\escape.txt", "/abs.txt"}) {
                ProgramSync.SaveResult r = ProgramSync.save(ws, bad, "x", null);
                helper.assertTrue(r.status() == ProgramSync.Outcome.REJECTED && r.reason().equals("bad_name"), bad + ": " + r);
                helper.assertTrue(ProgramSync.read(ws, bad).text().isEmpty(), bad + " は読まない");
                helper.assertTrue(!ProgramSync.delete(ws, bad).saved(), bad + " は消さない");
            }
            helper.assertTrue(!Files.exists(base.resolve("escape.txt")), "ワークスペースの外に書いていない");
            ProgramSync.SaveResult badWs = ProgramSync.save("../" + ws, "a.cs", "x", null);
            helper.assertTrue(badWs.status() == ProgramSync.Outcome.REJECTED, "ワークスペース ID に .. : " + badWs);
            helper.succeed();
        } finally {
            cleanup(ws);
        }
    }

    private static void cleanup(String ws) {
        try {
            Path dir = WorkspaceManager.getBaseDir().resolve(ws);
            if (Files.exists(dir)) {
                try (var s = Files.walk(dir)) {
                    s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        } catch (Exception ignored) {
        }
    }
}
