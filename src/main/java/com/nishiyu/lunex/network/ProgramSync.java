package com.nishiyu.lunex.network;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import com.nishiyu.lunex.network.ServerProgramData;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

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

    /** 消す。規則に合わない名前は消さずに false。 */
    public static boolean delete(MinecraftServer server, String workspace, String name) {
        String n = normalize(workspace, name);
        if (n == null) return false;
        ServerProgramData.getPrograms(workspace).remove(n);
        if (server != null) {
            try {
                Path file = WorkspaceManager.getBaseDir(server).resolve(workspace).resolve(n);
                if (Files.exists(file)) Files.delete(file);
            } catch (IOException ignored) {
            }
        }
        return true;
    }
}
