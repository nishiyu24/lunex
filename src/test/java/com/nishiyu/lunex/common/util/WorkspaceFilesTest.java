package com.nishiyu.lunex.common.util;

import com.nishiyu.lunex.common.util.WorkspaceFiles.Change;
import com.nishiyu.lunex.common.util.WorkspaceFiles.Entry;
import com.nishiyu.lunex.common.util.WorkspaceFiles.Result;
import com.nishiyu.lunex.common.util.WorkspaceFiles.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** ワークスペースのファイルの操作（S-1。DESIGN_PLAN.md B §6.2）。どの操作の後も、頼んでいないファイルが変わっていないことを確かめる。 */
class WorkspaceFilesTest {

    private static final String WS = "ws1";
    private static final byte[] SHIFT_JIS = {(byte) 0x83, (byte) 0x65, (byte) 0x83, (byte) 0x58, (byte) 0x83, 0x67};

    @TempDir
    Path root;
    private WorkspaceFiles files;

    @BeforeEach
    void seed() throws IOException {
        files = new WorkspaceFiles(root);
        put("startup.cs", "main");
        put("lib/Tools.cs", "tools");
        put("notes.md", "# 覚え書き");
        put("legacy.cs", SHIFT_JIS);
        put("icon.png", new byte[]{(byte) 0x89, 'P', 'N', 'G', 0, (byte) 0xff});
        put(".secret", "hidden");
        Files.createDirectories(path("empty"));
    }

    @AfterEach
    void unlock() throws IOException {
        try (Stream<Path> s = Files.walk(root)) {
            s.forEach(p -> p.toFile().setWritable(true));
        }
    }

    private Path path(String name) {
        return root.resolve(WS).resolve(name);
    }

    private void put(String name, byte[] bytes) throws IOException {
        Files.createDirectories(path(name).getParent());
        Files.write(path(name), bytes);
        Files.setLastModifiedTime(path(name), FileTime.fromMillis(1_700_000_000_000L));
    }

    private void put(String name, String text) throws IOException {
        put(name, text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** 隠しファイルも含めた中身と更新時刻。 */
    private Map<String, String> disk() throws IOException {
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.filter(p -> !p.equals(root)).toList()) {
                String name = root.relativize(p).toString().replace('\\', '/');
                out.put(name, Files.isDirectory(p) ? "/" : HexFormat.of().formatHex(Files.readAllBytes(p)) + "@" + Files.getLastModifiedTime(p).toMillis());
            }
        }
        return out;
    }

    private void onlyChanged(Map<String, String> before, String... names) throws IOException {
        Map<String, String> a = new TreeMap<>(before);
        Map<String, String> b = disk();
        for (String n : names) {
            a.remove(WS + "/" + n);
            b.remove(WS + "/" + n);
        }
        assertEquals(a, b);
    }

    // ==========================================
    // 読む・一覧
    // ==========================================

    @Test
    void readingTellsMissingUnreadableAndTooLargeApart() throws IOException {
        assertEquals(new Result(Status.OK, "startup.cs", "main", ProgramFiles.revision("main")), files.read(WS, "startup.cs"));
        assertEquals("startup.cs", files.read(WS, "startup").name(), "拡張子のない名前は .cs");
        assertEquals("# 覚え書き", files.read(WS, "notes.md").text(), "知らない拡張子でも、あるファイルはそのまま読む");
        assertEquals(new Result(Status.MISSING, "none.cs", "", ProgramFiles.revision("")), files.read(WS, "none"));
        assertEquals(new Result(Status.UNREADABLE, "legacy.cs", "", ""), files.read(WS, "legacy.cs"), "空の内容とは違う版");
        assertEquals(Status.BAD_NAME, files.read(WS, "../x.cs").status());
        assertEquals(Status.BAD_NAME, files.read(WS, "lib/").status());
        assertEquals(Status.BAD_NAME, files.read("../" + WS, "startup.cs").status());
        assertEquals(Status.MISSING, files.read("no_such", "a.cs").status());

        Files.write(path("big.txt"), new byte[WorkspaceFiles.MAX_BYTES]);
        assertTrue(files.read(WS, "big.txt").ok(), "上限ちょうど");
        Files.write(path("big.txt"), new byte[WorkspaceFiles.MAX_BYTES + 1]);
        assertEquals(Status.TOO_LARGE, files.read(WS, "big.txt").status());
    }

    @Test
    void theListMarksWhatCannotBeReadAndTouchesNothing() throws IOException {
        Map<String, String> before = disk();
        List<Entry> list = files.list(WS);
        assertEquals(List.of(new Entry("empty/", true), new Entry("icon.png", false), new Entry("legacy.cs", false), new Entry("lib/", true),
                new Entry("lib/Tools.cs", true), new Entry("notes.md", true), new Entry("startup.cs", true)), list);
        assertEquals(before, disk());
        assertEquals(List.of(), files.list("no_such"));
        assertEquals(List.of(), files.list(".."));
        assertFalse(Files.exists(root.resolve("no_such")), "見るだけでフォルダーを作らない");
        assertEquals(List.of(WS), files.workspaces());

        put("legacy.cs", "converted"); // 外のエディタで UTF-8 に直した
        assertTrue(files.list(WS).contains(new Entry("legacy.cs", true)));
        put("legacy.cs", SHIFT_JIS);
        assertTrue(files.list(WS).contains(new Entry("legacy.cs", false)));
        assertEquals(List.of("legacy.cs", "lib/Tools.cs", "startup.cs"), files.readAll(WS, ProgramFiles::isLunexScript).stream().map(Result::name).toList());
    }

    // ==========================================
    // 書く
    // ==========================================

    @Test
    void savingWritesOnlyThatFile() throws IOException {
        Map<String, String> before = disk();
        Result r = files.write(WS, "startup", "new", ProgramFiles.revision("main"));
        assertEquals(new Result(Status.OK, "startup.cs", "new", ProgramFiles.revision("new")), r);
        assertEquals("new", Files.readString(path("startup.cs")));
        onlyChanged(before, "startup.cs");
        assertTrue(files.write(WS, "deep/er/a.txt", "x", null).ok(), "フォルダーがなければ作る");
        onlyChanged(before, "startup.cs", "deep", "deep/er", "deep/er/a.txt");
    }

    @Test
    void anOldRevisionOrAnUnreadableFileIsNotOverwritten() throws IOException {
        Map<String, String> before = disk();
        assertEquals(new Result(Status.CONFLICT, "startup.cs", "", ProgramFiles.revision("main")), files.write(WS, "startup.cs", "x", ProgramFiles.revision("")));
        for (String base : new String[]{null, "", ProgramFiles.revision("")}) {
            assertEquals(Status.UNREADABLE, files.write(WS, "legacy.cs", "x", base).status(), "読めないファイルを空と取り違えない");
        }
        assertEquals(Status.BAD_NAME, files.write(WS, "../x.cs", "x", null).status());
        assertEquals(Status.BAD_NAME, files.write(WS, ".lifespan", "x", null).status());
        assertEquals(Status.TOO_LARGE, files.write(WS, "a.txt", "x".repeat(WorkspaceFiles.MAX_BYTES + 1), null).status());
        assertEquals(Status.UNREADABLE, files.write(WS, "a.txt", "\ud800", null).status(), "UTF-8 で書けない文字");
        assertEquals(before, disk());
        assertThrows(CharacterCodingException.class, () -> WorkspaceFiles.writeText(path("legacy.cs"), "x"));
        assertEquals(before, disk());
    }

    @Test
    void aFailedWriteKeepsThePreviousContent() throws IOException {
        assertTrue(path("startup.cs").toFile().setWritable(false));
        Map<String, String> before = disk();
        Result r = files.write(WS, "startup.cs", "x", null);
        assertEquals(Status.IO_ERROR, r.status());
        assertEquals("io_error", r.status().reason());
        assertEquals(before, disk(), "前の内容が残り、書きかけも残らない");
        assertEquals(Status.IO_ERROR, files.write(WS, "startup.cs/a.txt", "x", null).status(), "ファイルの下には作れない");
        assertEquals(before, disk());
    }

    @Test
    void aFileLeftByACrashIsIgnoredAndReused() throws IOException {
        put(WorkspaceFiles.TEMP, "half wri");
        assertEquals("main", files.read(WS, "startup.cs").text());
        assertTrue(files.list(WS).stream().noneMatch(e -> e.name().contains("lunex-save")));
        assertTrue(files.write(WS, "startup.cs", "new", ProgramFiles.revision("main")).ok());
        assertEquals("new", Files.readString(path("startup.cs")), "書きかけの続きにならない");
        assertFalse(Files.exists(path(WorkspaceFiles.TEMP)));
    }

    @Test
    void savingSeveralFilesIsAllOrNothing() throws IOException {
        put("other.txt", "other");
        Map<String, String> before = disk();
        Change main = new Change("startup.cs", "new", ProgramFiles.revision("main"));
        assertEquals("lib/Tools.cs", files.writeAll(WS, List.of(main, new Change("lib/Tools.cs", "x", "old"))).name());
        assertEquals(before, disk(), "書く前に、すべての版を比べる");

        assertTrue(path("lib/Tools.cs").toFile().setWritable(false));
        Result r = files.writeAll(WS, List.of(main, new Change("fresh.cs", "fresh", ""), new Change("lib/Tools.cs", "x", null)));
        assertEquals(Status.CONFLICT, r.status(), "\"\" は、ないファイルの版ではない");
        r = files.writeAll(WS, List.of(main, new Change("fresh.cs", "fresh", ProgramFiles.revision("")), new Change("lib/Tools.cs", "x", null)));
        assertEquals(Status.IO_ERROR, r.status());
        assertEquals("lib/Tools.cs", r.name());
        assertEquals("main", Files.readString(path("startup.cs")), "書いた分は元の内容に戻す");
        assertFalse(Files.exists(path("fresh.cs")), "なかったファイルは消す（空のファイルを残さない）");
        onlyChanged(before, "startup.cs");

        assertTrue(path("lib/Tools.cs").toFile().setWritable(true));
        assertTrue(files.writeAll(WS, List.of(main, new Change("lib/Tools.cs", "x", null))).ok());
        onlyChanged(before, "startup.cs", "lib/Tools.cs");
    }

    // ==========================================
    // 置き換え
    // ==========================================

    @Test
    void replacingFallsBackOnlyWhenOneStepIsNotSupported() throws IOException {
        Path temp = path("temp.txt");
        Path target = path("startup.cs");
        List<List<CopyOption>> calls = new ArrayList<>();
        put("temp.txt", "new");
        WorkspaceFiles.replace(temp, target, (a, b, options) -> {
            calls.add(Arrays.asList(options));
            if (options[0] == StandardCopyOption.ATOMIC_MOVE) throw new AtomicMoveNotSupportedException(a.toString(), b.toString(), "test");
            Files.move(a, b, options);
        });
        assertEquals(List.of(List.of(StandardCopyOption.ATOMIC_MOVE), List.of(StandardCopyOption.REPLACE_EXISTING)), calls);
        assertEquals("new", Files.readString(target));

        // ほかの処理が開いている間は、少し待ってやり直す（Windows）
        put("temp.txt", "newer");
        int[] tries = {0};
        WorkspaceFiles.replace(temp, target, (a, b, options) -> {
            if (++tries[0] < 3) throw new AccessDeniedException(b.toString());
            Files.move(a, b, options);
        });
        assertEquals("newer", Files.readString(target));

        put("temp.txt", "never");
        assertThrows(AccessDeniedException.class, () -> WorkspaceFiles.replace(temp, target, (a, b, options) -> {
            throw new AccessDeniedException(b.toString());
        }), "いつまでも待たない");
        assertEquals("newer", Files.readString(target));
    }

    // ==========================================
    // 作る・名前を変える・消す
    // ==========================================

    @Test
    void creatingNeverOverwrites() throws IOException {
        Map<String, String> before = disk();
        assertEquals(Status.EXISTS, files.create(WS, "startup", "x").status());
        assertEquals(Status.EXISTS, files.create(WS, "legacy.cs", "x").status());
        assertEquals(Status.EXISTS, files.create(WS, "empty/", "").status());
        assertEquals(before, disk());
        assertEquals("a b.cs", files.create(WS, "a b", "x").name());
        assertTrue(files.create(WS, "new/", "").ok());
        assertTrue(Files.isDirectory(path("new")));
        onlyChanged(before, "a b.cs", "new");
    }

    @Test
    void renamingMovesOnlyThatFileOrFolder() throws IOException {
        Map<String, String> before = disk();
        assertEquals("my main.cs", files.rename(WS, "startup.cs", "my main").name());
        assertEquals("main", Files.readString(path("my main.cs")));
        assertEquals("sub/memo.md", files.rename(WS, "notes.md", "sub/memo.md").name(), "知らない拡張子でも、同じなら .cs を足さない");
        assertEquals("old.cs", files.rename(WS, "legacy.cs", "old.cs").name(), "読めないファイルも、中身はそのまま動く");
        assertArrayEquals(SHIFT_JIS, Files.readAllBytes(path("old.cs")));
        assertEquals("shared lib/", files.rename(WS, "lib/", "shared lib").name());
        assertEquals("tools", Files.readString(path("shared lib/Tools.cs")));
        onlyChanged(before, "startup.cs", "my main.cs", "notes.md", "sub", "sub/memo.md", "legacy.cs", "old.cs", "lib", "lib/Tools.cs", "shared lib", "shared lib/Tools.cs");
    }

    @Test
    void renamingNeverReplacesAnotherFile() throws IOException {
        Map<String, String> before = disk();
        assertEquals(Status.EXISTS, files.rename(WS, "startup.cs", "legacy.cs").status());
        assertEquals(Status.EXISTS, files.rename(WS, "lib/", "empty").status());
        assertEquals(Status.MISSING, files.rename(WS, "none.cs", "x.cs").status());
        assertEquals(Status.MISSING, files.rename(WS, "startup.cs/", "x").status());
        assertEquals(Status.BAD_NAME, files.rename(WS, "startup.cs", "../x.cs").status());
        assertEquals(Status.BAD_NAME, files.rename(WS, "startup.cs", "").status());
        assertEquals(Status.BAD_NAME, files.rename(WS, "startup.cs", "folder/").status());
        assertEquals(before, disk());
        assertEquals("Startup.cs", files.rename(WS, "startup.cs", "Startup.cs").name());
        assertTrue(files.list(WS).contains(new Entry("Startup.cs", true)), "大文字と小文字だけを変える");
    }

    @Test
    void deletingTouchesOnlyWhatWasAsked() throws IOException {
        Map<String, String> before = disk();
        assertTrue(files.delete(WS, "startup").ok());
        assertEquals(Status.MISSING, files.delete(WS, "startup.cs").status());
        assertTrue(files.delete(WS, "legacy.cs").ok(), "読めないファイルも、頼まれれば消す");
        assertTrue(files.delete(WS, "lib/").ok());
        assertTrue(files.delete(WS, "empty/").ok());
        assertEquals(Status.MISSING, files.delete(WS, "empty/").status());
        assertEquals(Status.MISSING, files.delete(WS, "icon").status());
        assertEquals(Status.BAD_NAME, files.delete(WS, "../" + WS + "/").status());
        assertEquals(Status.BAD_NAME, files.delete(WS, "").status());
        onlyChanged(before, "startup.cs", "legacy.cs", "lib", "lib/Tools.cs", "empty");
    }

    @Test
    void aFolderWithFilesThatAreNotListedIsKeptWhole() throws IOException {
        put("lib/.git/config", "x");
        Map<String, String> before = disk();
        assertEquals(Status.HIDDEN_FILES, files.delete(WS, "lib/").status());
        assertEquals(before, disk(), "一部だけを消さない");
        Files.delete(path("lib/.git/config"));
        Files.delete(path("lib/.git"));
        put("lib/" + WorkspaceFiles.TEMP, "half");
        put("lib/.lunex-deleted-1/a.cs", "消し残り");
        assertTrue(files.delete(WS, "lib/").ok(), "自分の書きかけと消し残りは数えない");

        put("lib/Tools.cs", "tools");
        put("lib/Locked.cs", "locked");
        assertTrue(path("lib/Locked.cs").toFile().setWritable(false));
        before = disk();
        assertEquals(Status.IO_ERROR, files.delete(WS, "lib/").status());
        assertEquals(before, disk(), "消せないファイルがあれば、どれも消さない");
    }

    @Test
    void everyReasonHasAText() {
        for (Status s : Status.values()) {
            if (s == Status.OK) continue;
            assertSame(s, Status.of(s.reason()));
            assertFalse(s.message(false).isBlank());
            assertFalse(s.message(true).isBlank());
        }
        assertNull(Status.of(""));
        assertNull(Status.of("permission"));
    }
}
