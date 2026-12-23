package com.nishiyu.lunex.network;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import com.nishiyu.lunex.network.ServerProgramData;
import com.nishiyu.lunex.script.lang.Source;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * サーバー側のワークスペースのプログラムの読み書き（エディタの {@code editor_request_program}・{@code sync_program}・
 * {@code delete_program}）。PL-4 で名前の検査と、版を比べる保存を足した。
 *
 * <ul>
 *   <li>ワークスペースの ID と名前は {@link ProgramFiles} の規則で確かめ、外を指す名前は読み書きしない（以前は {@code ../} で
 *       ワークスペースの外に書けた）</li>
 *   <li>{@code baseRevision} を渡した保存は、保存されている内容の版と同じときだけ書く。比べる処理と書く処理はサーバーのスレッドで
 *       続けて行うので、間に他の保存は入らない。版を渡さない保存（.cs 以外の文字のファイル）は従来どおり上書きする</li>
 * </ul>
 */
public final class ProgramSync {

    public enum Status { SAVED, CONFLICT, REJECTED }

    /** 保存の結果。{@code revision} は保存した版（SAVED）か今の版（CONFLICT）。 */
    public record SaveResult(Status status, String revision, String reason) {
    }

    private ProgramSync() {
    }

    /** 名前を確かめて、知っている拡張子をそろえる。規則に合わなければ null。 */
    public static String normalize(String workspace, String name) {
        if (!ProgramFiles.isValidWorkspace(workspace) || !ProgramFiles.isValidProgram(name)) return null;
        return ProgramFiles.withKnownExtension(name);
    }

    /** 内容を読む（ないファイル・規則に合わない名前は空文字）。 */
    public static String read(MinecraftServer server, String workspace, String name) {
        String n = normalize(workspace, name);
        if (n == null) return "";
        ServerProgramData.load(workspace);
        String data = ServerProgramData.getPrograms(workspace).get(n);
        if (data != null) return data;
        if (server == null) return "";
        Path file = WorkspaceManager.getBaseDir(server).resolve(workspace).resolve(n);
        try {
            data = Files.exists(file) && Files.isRegularFile(file) ? Files.readString(file) : "";
            if (!data.isEmpty()) ServerProgramData.getPrograms(workspace).put(n, data);
            return data;
        } catch (IOException e) {
            return "";
        }
    }

    /** ワークスペースの {@code .cs} のファイル（名前の順。保存されている今の内容）。補助クラスを探すのに使う（PC-7b）。 */
    public static List<Source> sources(String workspace) {
        if (!ProgramFiles.isValidWorkspace(workspace)) return List.of();
        ServerProgramData.load(workspace);
        return ServerProgramData.getPrograms(workspace).entrySet().stream()
                .filter(e -> ProgramFiles.isLunexScript(e.getKey()) && ProgramFiles.isValidProgram(e.getKey()))
                .sorted(Map.Entry.comparingByKey()).map(e -> new Source(e.getKey(), e.getValue())).toList();
    }

    /** ワークスペースのファイルの名前（{@code .cs} 以外も。フォルダーは末尾が {@code /}。名前の順。PI-1）。 */
    public static List<String> names(String workspace) {
        if (!ProgramFiles.isValidWorkspace(workspace)) return List.of();
        ServerProgramData.load(workspace);
        return ServerProgramData.getPrograms(workspace).keySet().stream().filter(ProgramFiles::isValidProgram).sorted().toList();
    }

    /** まとめて保存するファイル 1 つ。 */
    public record Change(String name, String code, String baseRevision) {
    }

    /**
     * 複数のファイルをまとめて保存する（ファイルをまたぐ名前の変更。PC-7b）。すべての版が基準と同じときだけ、すべてを書く。1 つでも違えば
     * どれも書かない（{@code conflict} の {@code reason} は {@code conflict:ファイル}）。
     */
    public static SaveResult saveAll(MinecraftServer server, String workspace, List<Change> changes) {
        for (Change c : changes) {
            String n = normalize(workspace, c.name());
            if (n == null || !n.equals(c.name()) || !ProgramFiles.isLunexScript(n)) return new SaveResult(Status.REJECTED, "", "bad_name");
        }
        Map<String, String> before = new LinkedHashMap<>();
        for (Change c : changes) {
            String now = read(server, workspace, c.name());
            String current = ProgramFiles.revision(now);
            if (!current.equals(c.baseRevision())) return new SaveResult(Status.CONFLICT, current, "conflict:" + c.name());
            before.put(c.name(), now);
        }
        List<Change> written = new ArrayList<>();
        for (Change c : changes) {
            written.add(c);
            SaveResult r = save(server, workspace, c.name(), c.code(), null);
            if (r.status() == Status.SAVED) continue;
            for (Change w : written) save(server, workspace, w.name(), before.get(w.name()), null); // 途中で書けなかった: 元に戻す
            return r;
        }
        return new SaveResult(Status.SAVED, "", "");
    }

    /** 保存する。{@code baseRevision} が null なら版を比べない。 */
    public static SaveResult save(MinecraftServer server, String workspace, String name, String code, String baseRevision) {
        String n = normalize(workspace, name);
        if (n == null) return new SaveResult(Status.REJECTED, "", "bad_name");
        if (baseRevision != null) {
            String current = ProgramFiles.revision(read(server, workspace, n));
            if (!current.equals(baseRevision)) return new SaveResult(Status.CONFLICT, current, "conflict");
        }
        ServerProgramData.load(workspace);
        ServerProgramData.getPrograms(workspace).put(n, code);
        ServerProgramData.save(workspace);
        if (server != null) {
            try {
                Path target = WorkspaceManager.getBaseDir(server).resolve(workspace).resolve(n);
                if (target.getParent() != null && !Files.exists(target.getParent())) Files.createDirectories(target.getParent());
                if (!n.endsWith("/")) Files.writeString(target, code);
            } catch (IOException e) {
                return new SaveResult(Status.REJECTED, "", "io_error");
            }
        }
        return new SaveResult(Status.SAVED, ProgramFiles.revision(code), "");
    }

    /** 消す。規則に合わない名前は消さずに false。ファイルを消せなかったときも false。 */
    public static boolean delete(MinecraftServer server, String workspace, String name) {
        String n = normalize(workspace, name);
        if (n == null) return false;
        ServerProgramData.getPrograms(workspace).remove(n);
        if (server != null) {
            try {
                Path file = WorkspaceManager.getBaseDir(server).resolve(workspace).resolve(n);
                if (Files.exists(file)) Files.delete(file);
            } catch (IOException e) {
                return false;
            }
        }
        return true;
    }
}
