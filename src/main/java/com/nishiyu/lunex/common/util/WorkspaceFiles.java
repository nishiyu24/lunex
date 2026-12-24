package com.nishiyu.lunex.common.util;

import com.nishiyu.lunex.Lunex;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * ワークスペース（{@code 置き場所/ワークスペースの ID/ファイル}）のファイルの操作（S-1。DESIGN_PLAN.md B §6.2）。正本はディスクで、中身は
 * 覚えない。どの操作も、頼まれたファイルだけに触り、結果（{@link Result}）を返す。
 *
 * <ul>
 *   <li><b>消すのは、消すよう頼まれたものだけ。</b> 文字として読めないファイル・知らない拡張子・空のフォルダーは、そのまま残る</li>
 *   <li><b>書くときは、同じフォルダーの一時ファイル（{@value #TEMP}）に書いてから置き換える。</b> 途中で落ちても失敗しても、前の内容が残る</li>
 *   <li><b>読めないファイルには書かない。</b> 「読めない」を「空」と取り違えて、上書きしない</li>
 *   <li>名前の規則は {@link ProgramFiles}。規則に合わない名前（{@code .} で始まるものなど）は、一覧に出さず、触らない</li>
 * </ul>
 */
public final class WorkspaceFiles {

    /** 読み書きするファイルの大きさの上限（スクリプトの文字列の上限 1,048,576 文字が必ず入る）。 */
    public static final int MAX_BYTES = 4 << 20;
    /** 書き終わるまでの一時ファイル。書き込みは 1 つずつなので、フォルダーに 1 つで足りる。落ちて残っても、次の保存で使い直す。 */
    static final String TEMP = ".lunex-save.tmp";
    /** 消す途中のフォルダー（後ろに番号が付く）。先に名前を変えるので、消すか残るかのどちらかになる。 */
    private static final String TRASH = ".lunex-deleted-";
    /** ワークスペースを最後に使った日時の印（{@link WorkspaceManager}）。 */
    static final String LIFESPAN = ".lifespan";
    /** ほかの処理が開いていて置き換えられないとき（Windows）に待つ回数と時間。合わせて 50 ミリ秒まで。 */
    private static final int MOVE_RETRIES = 5;
    private static final long MOVE_WAIT_MS = 10;

    private static final Object WRITES = new Object();
    /** 覚えておくファイルの数の上限（古いものから忘れる）。 */
    private static final int MAX_SEEN = 8192;
    /** 文字として読めたか（大きさと更新時刻が同じ間だけ使う。一覧を出すたびに、すべてのファイルを開かないため）。 */
    private static final Map<Path, Seen> SEEN = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Path, Seen> eldest) {
            return size() > MAX_SEEN;
        }
    });

    private record Seen(long size, FileTime modified, boolean text) {
    }

    /** 操作の結果の種類。文は、画面・端末・翻訳ファイルで同じものを使う。 */
    public enum Status {
        OK("", ""),
        MISSING("The file does not exist.", "ファイルがありません。"),
        EXISTS("A file or folder with this name already exists.", "同じ名前のファイルかフォルダーがあります。"),
        CONFLICT("The file was changed elsewhere.", "ファイルがほかで変更されています。"),
        UNREADABLE("The file is not UTF-8 text, so it was left as it is.", "UTF-8 の文字として読めないファイルなので、触っていません。"),
        TOO_LARGE("The file is too large (up to 4 MiB).", "ファイルが大きすぎます（4 MiB まで）。"),
        BAD_NAME("This name cannot be used.", "この名前は使えません。"),
        HIDDEN_FILES("The folder contains files that are not listed. Check it outside the game.", "一覧に出ないファイルが入っているフォルダーです。ゲームの外で確かめてください。"),
        IO_ERROR("The server could not access the file. Its previous content is kept. Check that no other program has it open.",
                "サーバーがファイルを操作できませんでした。前の内容は残っています。ほかのプログラムが開いていないか確かめてください。");

        private final String en;
        private final String ja;

        Status(String en, String ja) {
            this.en = en;
            this.ja = ja;
        }

        /** 応答に入れる理由（{@code io_error} など。{@link #OK} は空）。 */
        public String reason() {
            return this == OK ? "" : name().toLowerCase(Locale.ROOT);
        }

        /** {@link #reason()} から引く。知らない理由は null。 */
        @Nullable
        public static Status of(String reason) {
            for (Status s : values()) if (s != OK && s.reason().equals(reason)) return s;
            return null;
        }

        public String message(boolean japanese) {
            return japanese ? ja : en;
        }

        public String translationKey() {
            return "message.lunex.file." + reason();
        }
    }

    /**
     * 結果。{@code name} は実際に使った名前（拡張子を足したもの）。{@code text} と {@code revision} は、読んだときは今の内容、書いたときは
     * 新しい内容、{@link Status#CONFLICT} では {@code revision} だけが今の版。ないファイルは空の内容と同じ版。
     */
    public record Result(Status status, String name, String text, String revision) {
        static Result of(Status status, String name) {
            return new Result(status, name, "", "");
        }

        static Result text(Status status, String name, String text) {
            return new Result(status, name, text, ProgramFiles.revision(text));
        }

        public boolean ok() {
            return status == Status.OK;
        }

        /** 書いてよい状態（読めたか、まだない）。 */
        private boolean writable() {
            return status == Status.OK || status == Status.MISSING;
        }
    }

    /** 書くファイル 1 つ。{@code baseRevision} が null なら版を比べない。 */
    public record Change(String name, String text, @Nullable String baseRevision) {
    }

    /** 一覧の 1 行。フォルダーは末尾が {@code /}。{@code text} は、文字として読めるか（フォルダーは true）。 */
    public record Entry(String name, boolean text) {
        public boolean folder() {
            return name.endsWith("/");
        }
    }

    private final Path root;

    /** {@code root} は、ワークスペースのフォルダーが並ぶ場所。 */
    public WorkspaceFiles(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    // ==========================================
    // 一覧と読み込み
    // ==========================================

    /** ワークスペースの ID（フォルダーのあるもの。名前の順）。 */
    public List<String> workspaces() {
        if (!Files.isDirectory(root)) return List.of();
        try (Stream<Path> s = Files.list(root)) {
            return s.filter(Files::isDirectory).map(p -> p.getFileName().toString()).filter(ProgramFiles::isValidWorkspace).sorted().toList();
        } catch (IOException e) {
            Lunex.LOGGER.error("Failed to list the workspaces in {}", root, e);
            return List.of();
        }
    }

    /** ファイルとフォルダー（名前の順）。読めないファイルにも印を付けて出す。ないワークスペースは空。 */
    public List<Entry> list(String workspace) {
        Path folder = folder(workspace);
        if (folder == null) return List.of();
        List<Entry> out = new ArrayList<>();
        walk(folder, (name, path, attributes) -> out.add(new Entry(name, attributes == null || isText(path, attributes))));
        out.sort(Comparator.comparing(Entry::name));
        return out;
    }

    /** {@code wanted} に合うファイルをすべて読む（名前の順）。読めないものは、その理由の結果が入る。 */
    public List<Result> readAll(String workspace, Predicate<String> wanted) {
        Path folder = folder(workspace);
        if (folder == null) return List.of();
        List<Result> out = new ArrayList<>();
        walk(folder, (name, path, attributes) -> {
            if (attributes != null && wanted.test(name)) out.add(readPath(name, path));
        });
        out.sort(Comparator.comparing(Result::name));
        return out;
    }

    /** 読む。拡張子のない名前は {@code .cs} を足して探す（その名前のファイルがあれば、そのまま）。 */
    public Result read(String workspace, String name) {
        Path folder = folder(workspace);
        if (folder == null || !ProgramFiles.isValidProgram(name) || name.endsWith("/")) return Result.of(Status.BAD_NAME, name);
        String actual = Files.isRegularFile(folder.resolve(name)) ? name : ProgramFiles.withKnownExtension(name);
        return readPath(actual, folder.resolve(actual));
    }

    private static Result readPath(String name, Path path) {
        try {
            return Result.text(Status.OK, name, readText(path));
        } catch (IOException e) {
            Status s = status(e);
            if (s == Status.MISSING) return Result.text(Status.MISSING, name, "");
            if (s == Status.IO_ERROR) Lunex.LOGGER.error("Failed to read {}", path, e);
            return Result.of(s, name);
        }
    }

    private interface Visitor {
        /** {@code attributes} はフォルダーなら null。 */
        void visit(String name, Path path, @Nullable BasicFileAttributes attributes);
    }

    /** 名前の規則に合うものだけを回る。リンクのフォルダーは、名前だけを出して中へは入らない。 */
    private static void walk(Path folder, Visitor visitor) {
        if (!Files.isDirectory(folder)) return;
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                    if (dir.equals(folder)) return FileVisitResult.CONTINUE;
                    String name = relative(folder, dir) + "/";
                    if (!ProgramFiles.isValidProgram(name)) return FileVisitResult.SKIP_SUBTREE;
                    visitor.visit(name, dir, null);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    String name = relative(folder, file);
                    if (!ProgramFiles.isValidProgram(name)) return FileVisitResult.CONTINUE;
                    if (attributes.isRegularFile()) visitor.visit(name, file, attributes);
                    else if (Files.isDirectory(file)) visitor.visit(name + "/", file, null);
                    else if (Files.isRegularFile(file)) visitor.visit(name, file, Files.readAttributes(file, BasicFileAttributes.class));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    Lunex.LOGGER.error("Failed to look at {}", file, e);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            Lunex.LOGGER.error("Failed to list {}", folder, e);
        }
    }

    private static String relative(Path folder, Path path) {
        return folder.relativize(path).toString().replace('\\', '/');
    }

    // ==========================================
    // 書く・作る
    // ==========================================

    /** 書く。{@code baseRevision} を渡すと、今の内容の版が同じときだけ書く（違えば {@link Status#CONFLICT}）。 */
    public Result write(String workspace, String name, String text, @Nullable String baseRevision) {
        return writeAll(workspace, List.of(new Change(name, text, baseRevision)));
    }

    /** すべて書いてよいか。だめなら、初めに引っかかったファイルの理由を返す。 */
    public Result check(String workspace, List<Change> changes) {
        return check(workspace, changes, new ArrayList<>());
    }

    private Result check(String workspace, List<Change> changes, List<Result> before) {
        for (Change c : changes) {
            Result now = read(workspace, c.name());
            if (!now.writable()) return now;
            if (c.baseRevision() != null && !now.revision().equals(c.baseRevision())) return new Result(Status.CONFLICT, now.name(), "", now.revision());
            before.add(now);
        }
        return Result.of(Status.OK, "");
    }

    /** まとめて書く。1 つでも書けなければ、どれも書かれていない状態に戻し、そのファイルの理由を返す。成功なら最後のファイルの結果。 */
    public Result writeAll(String workspace, List<Change> changes) {
        synchronized (WRITES) {
            List<Result> before = new ArrayList<>();
            Result result = check(workspace, changes, before);
            if (!result.ok()) return result;
            for (int i = 0; i < changes.size(); i++) {
                String name = before.get(i).name();
                Path file = folder(workspace).resolve(name);
                try {
                    writeText(file, changes.get(i).text());
                    result = Result.text(Status.OK, name, changes.get(i).text());
                } catch (IOException e) {
                    restore(folder(workspace), before.subList(0, i));
                    return failed(file, name, e);
                }
            }
            return result;
        }
    }

    private static void restore(Path folder, List<Result> before) {
        for (int i = before.size() - 1; i >= 0; i--) {
            Result r = before.get(i);
            Path file = folder.resolve(r.name());
            try {
                if (r.status() == Status.MISSING) Files.deleteIfExists(file);
                else writeText(file, r.text());
            } catch (IOException e) {
                Lunex.LOGGER.error("Failed to restore {} after an incomplete save", file, e);
            }
        }
    }

    /** 新しいファイルを作る。末尾が {@code /} ならフォルダー。同じ名前があれば触らずに {@link Status#EXISTS}。 */
    public Result create(String workspace, String name, String text) {
        Path folder = folder(workspace);
        if (folder == null || !ProgramFiles.isValidProgram(name)) return Result.of(Status.BAD_NAME, name);
        String actual = ProgramFiles.withKnownExtension(name);
        Path path = folder.resolve(actual);
        synchronized (WRITES) {
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return Result.of(Status.EXISTS, actual);
            try {
                if (actual.endsWith("/")) Files.createDirectories(path);
                else writeText(path, text);
                return Result.text(Status.OK, actual, actual.endsWith("/") ? "" : text);
            } catch (IOException e) {
                return failed(path, actual, e);
            }
        }
    }

    // ==========================================
    // 名前を変える・消す
    // ==========================================

    /**
     * 名前を変える。{@code from} の末尾が {@code /} ならフォルダーを中身ごと。同じ名前があれば触らずに {@link Status#EXISTS}（上書きしない）。
     * ファイルの新しい名前に知っている拡張子がなければ {@code .cs} を足す（元と同じ拡張子なら足さない）。
     */
    public Result rename(String workspace, String from, String to) {
        Path folder = folder(workspace);
        if (folder == null || !ProgramFiles.isValidProgram(from) || !ProgramFiles.isValidProgram(to)) return Result.of(Status.BAD_NAME, to);
        boolean isFolder = from.endsWith("/");
        if (!isFolder && to.endsWith("/")) return Result.of(Status.BAD_NAME, to);
        String actual = isFolder ? from : existing(folder, from);
        String name = isFolder ? (to.endsWith("/") ? to : to + "/") : extension(to).equals(extension(actual)) ? to : ProgramFiles.withKnownExtension(to);
        Path source = folder.resolve(actual);
        Path target = folder.resolve(name);
        synchronized (WRITES) {
            if (isFolder ? !Files.isDirectory(source) : !Files.isRegularFile(source)) return Result.of(Status.MISSING, from);
            try {
                boolean same = Files.exists(target) && Files.isSameFile(source, target); // 大文字と小文字だけの違い（Windows）
                if (!same && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return Result.of(Status.EXISTS, name);
                Files.createDirectories(target.getParent());
                if (same) Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
                else Files.move(source, target);
                return Result.of(Status.OK, name);
            } catch (FileAlreadyExistsException e) {
                return Result.of(Status.EXISTS, name);
            } catch (IOException e) {
                return failed(source, name, e);
            }
        }
    }

    /**
     * 消す。末尾が {@code /} ならフォルダーを中身ごと。一覧に出ないファイルが入っているフォルダーは、何も消さずに {@link Status#HIDDEN_FILES}。
     * ないファイルは {@link Status#MISSING}。
     */
    public Result delete(String workspace, String name) {
        Path folder = folder(workspace);
        if (folder == null || !ProgramFiles.isValidProgram(name)) return Result.of(Status.BAD_NAME, name);
        synchronized (WRITES) {
            if (name.endsWith("/")) return deleteFolder(folder, name);
            String actual = existing(folder, name);
            Path path = folder.resolve(actual);
            if (!Files.isRegularFile(path)) return Result.of(Status.MISSING, actual);
            try {
                Files.delete(path);
                return Result.of(Status.OK, actual);
            } catch (IOException e) {
                return failed(path, actual, e);
            }
        }
    }

    private static Result deleteFolder(Path folder, String name) {
        Path path = folder.resolve(name);
        if (!Files.isDirectory(path)) return Result.of(Status.MISSING, name);
        List<Path> all;
        try (Stream<Path> s = Files.walk(path)) {
            all = new ArrayList<>(s.toList());
        } catch (IOException | java.io.UncheckedIOException e) {
            return failed(path, name, e);
        }
        for (Path p : all) {
            String r = relative(folder, p);
            if (!ProgramFiles.isValidProgram(r) && Stream.of(r.split("/")).noneMatch(WorkspaceFiles::isInternal)) return Result.of(Status.HIDDEN_FILES, name);
        }
        Path trash = path.resolveSibling(TRASH + System.nanoTime());
        try {
            for (Path p : all) if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) requireWritable(p);
            Files.move(path, trash); // 中のファイルをほかの処理が開いていれば、ここで失敗して何も消えない（Windows）
        } catch (IOException e) {
            return failed(path, name, e);
        }
        all.sort(Comparator.reverseOrder());
        for (Path p : all) {
            Path moved = trash.resolve(path.relativize(p));
            try {
                Files.delete(moved);
            } catch (IOException e) {
                Lunex.LOGGER.warn("Failed to delete {}", moved, e);
            }
        }
        return Result.of(Status.OK, name);
    }

    // ==========================================
    // 1 つのファイル（{@code Fs} も使う）
    // ==========================================

    /** Lunex が自分のために置くファイルか（一覧に出さず、スクリプトからも触らせない）。 */
    public static boolean isInternal(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        return name.startsWith(".lunex-") || name.equals(LIFESPAN);
    }

    /** 読む。UTF-8 でなければ {@link CharacterCodingException}、大きすぎれば {@link TooLargeException}。 */
    public static String readText(Path file) throws IOException {
        BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class);
        if (a.isDirectory()) throw new FileSystemException(file.toString(), null, "is a folder");
        if (a.size() > MAX_BYTES) throw new TooLargeException(file);
        byte[] bytes = Files.readAllBytes(file);
        if (bytes.length > MAX_BYTES) throw new TooLargeException(file);
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            SEEN.put(file, new Seen(a.size(), a.lastModifiedTime(), true));
            return text;
        } catch (CharacterCodingException e) {
            SEEN.put(file, new Seen(a.size(), a.lastModifiedTime(), false));
            throw e;
        }
    }

    /**
     * 書く。同じフォルダーの一時ファイルに書き、ディスクに届いてから置き換える。失敗したら前の内容が残る。今のファイルが文字として読めなければ、
     * 書かずに {@link CharacterCodingException}。フォルダーがなければ作る。
     */
    public static void writeText(Path file, String text) throws IOException {
        ByteBuffer bytes = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text)); // 片方だけのサロゲートは、書かずに断る
        if (bytes.remaining() > MAX_BYTES) throw new TooLargeException(file);
        synchronized (WRITES) {
            BasicFileAttributes now = attributes(file);
            Path target = now != null && now.isSymbolicLink() ? file.toRealPath() : file; // リンクは、リンク先を書き換える
            boolean existed = now != null;
            if (existed) {
                requireText(target, target == file ? now : Files.readAttributes(target, BasicFileAttributes.class));
                requireWritable(target); // 置き換えは、書けないファイルも替えてしまう
            } else if (!Files.isDirectory(target.getParent())) {
                Files.createDirectories(target.getParent());
            }
            Path temp = target.resolveSibling(TEMP);
            boolean done = false;
            try {
                try (FileChannel out = FileChannel.open(temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                    while (bytes.hasRemaining()) out.write(bytes);
                    out.force(true);
                }
                replace(temp, target, Files::move);
                done = true;
            } finally {
                if (!done) discard(temp, target, existed);
            }
        }
    }

    /** ないファイルは null。リンクは、リンクそのもの。 */
    @Nullable
    private static BasicFileAttributes attributes(Path file) throws IOException {
        try {
            return Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return null;
        }
    }

    /** 書けるファイルか、書き込み用に開いて確かめる（中身は変えない）。{@link Files#isWritable} は Windows で 1 回に約 1 ms かかる。 */
    private static void requireWritable(Path file) throws IOException {
        FileChannel.open(file, StandardOpenOption.WRITE).close();
    }

    /** 書きかけを消す。普通の置き換えの途中で前の内容が消えていたら、それだけが残りなので消さない。 */
    private static void discard(Path temp, Path target, boolean existed) {
        if (existed && !Files.exists(target)) {
            Lunex.LOGGER.error("{} was lost while it was replaced. The new content is in {}", target, temp);
            return;
        }
        try {
            Files.deleteIfExists(temp);
        } catch (IOException e) {
            Lunex.LOGGER.warn("Failed to delete {}", temp, e);
        }
    }

    /** {@link Files#move}（試験で差し替える）。 */
    interface Mover {
        void move(Path from, Path to, CopyOption... options) throws IOException;
    }

    /** 置き換える。一度に置き換えられないファイルシステムでは、普通の置き換えに落とす。 */
    static void replace(Path temp, Path target, Mover mover) throws IOException {
        for (int tries = 0; ; tries++) {
            try {
                mover.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (AtomicMoveNotSupportedException e) {
                Lunex.LOGGER.warn("The file system cannot replace {} in one step. A crash during the next step could lose it.", target);
                mover.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (AccessDeniedException e) {
                // Windows では、ほかの処理（ウイルス検査・同期など）が開いている間は置き換えられない
                if (tries >= MOVE_RETRIES) throw e;
                try {
                    Thread.sleep(MOVE_WAIT_MS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** 大きさが {@link #MAX_BYTES} を超える。 */
    public static final class TooLargeException extends FileSystemException {
        TooLargeException(Path file) {
            super(file.toString(), null, "larger than " + MAX_BYTES + " bytes");
        }
    }

    /** 文字として読めるファイルか確かめる（前に調べてから変わっていなければ、開かない）。 */
    private static void requireText(Path path, BasicFileAttributes a) throws IOException {
        Seen seen = SEEN.get(path);
        if (seen == null || seen.size() != a.size() || !seen.modified().equals(a.lastModifiedTime())) readText(path);
        else if (!seen.text()) throw new CharacterCodingException();
    }

    private static boolean isText(Path path, BasicFileAttributes a) {
        try {
            requireText(path, a);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    // ==========================================
    // 補助
    // ==========================================

    /** ワークスペースのフォルダー。ID が規則に合わなければ null。 */
    @Nullable
    private Path folder(String workspace) {
        if (!ProgramFiles.isValidWorkspace(workspace)) return null;
        Path folder = root.resolve(workspace);
        try {
            return Files.isSymbolicLink(folder) ? folder.toRealPath() : folder; // 回るときに、リンクの中へ入れるように
        } catch (IOException e) {
            return folder;
        }
    }

    /** その名前のファイルがあればそのまま、なければ拡張子を足した名前。 */
    private static String existing(Path folder, String name) {
        return Files.isRegularFile(folder.resolve(name)) ? name : ProgramFiles.withKnownExtension(name);
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= name.lastIndexOf('/') ? "" : name.substring(dot).toLowerCase(Locale.ROOT);
    }

    private static Result failed(Path path, String name, Exception e) {
        Status s = e instanceof IOException io ? status(io) : Status.IO_ERROR;
        if (s == Status.IO_ERROR || s == Status.MISSING) Lunex.LOGGER.error("Failed to change {}", path, e);
        return Result.of(s == Status.MISSING ? Status.IO_ERROR : s, name);
    }

    private static Status status(IOException e) {
        if (e instanceof CharacterCodingException) return Status.UNREADABLE;
        if (e instanceof TooLargeException) return Status.TOO_LARGE;
        if (e instanceof NoSuchFileException) return Status.MISSING;
        return Status.IO_ERROR;
    }
}
