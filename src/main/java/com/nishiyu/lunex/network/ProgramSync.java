package com.nishiyu.lunex.network;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.common.util.WorkspaceFiles.Change;
import com.nishiyu.lunex.common.util.WorkspaceFiles.Status;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import com.nishiyu.lunex.script.lang.Source;

import java.util.List;

/**
 * コンピューターとモブのワークスペースのプログラムの読み書き（エディタ・プログラムディスク・モブの設定画面・実行）。置き場所を決めて
 * {@link WorkspaceFiles} を呼ぶだけで、内容は覚えない（S-1。DESIGN_PLAN.md B §6.2）。
 *
 * <p>{@code baseRevision} を渡した保存は、保存されている内容の版と同じときだけ書く。比べる処理と書く処理は続けて行うので、間に他の保存は
 * 入らない。版を渡さない保存（ブラウザの .cs 以外のファイル・ディスク）は上書きする。どちらも、文字として読めないファイルには書かない。
 */
public final class ProgramSync {

    public enum Outcome { SAVED, CONFLICT, REJECTED }

    /** 保存・消去の結果。{@code revision} は保存した版（SAVED）か今の版（CONFLICT）。 */
    public record SaveResult(Outcome status, String revision, String reason) {
        static SaveResult of(WorkspaceFiles.Result r) {
            return switch (r.status()) {
                case OK -> new SaveResult(Outcome.SAVED, r.revision(), "");
                case CONFLICT -> new SaveResult(Outcome.CONFLICT, r.revision(), r.status().reason());
                default -> new SaveResult(Outcome.REJECTED, "", r.status().reason());
            };
        }

        public boolean saved() {
            return status == Outcome.SAVED;
        }
    }

    private ProgramSync() {
    }

    /** ゲームのワークスペースのファイル。 */
    public static WorkspaceFiles files() {
        return new WorkspaceFiles(WorkspaceManager.getBaseDir());
    }

    /** 読む（ないファイルは {@link Status#MISSING}）。 */
    public static WorkspaceFiles.Result read(String workspace, String name) {
        return files().read(workspace, name);
    }

    /** ワークスペースの {@code .cs} のファイル（名前の順。保存されている今の内容。読めないものは除く）。補助クラスを探すのに使う（PC-7b）。 */
    public static List<Source> sources(String workspace) {
        return files().readAll(workspace, ProgramFiles::isLunexScript).stream().filter(WorkspaceFiles.Result::ok).map(r -> new Source(r.name(), r.text())).toList();
    }

    /** 保存する。{@code baseRevision} が null なら版を比べない。 */
    public static SaveResult save(String workspace, String name, String code, String baseRevision) {
        return SaveResult.of(files().write(workspace, name, code, baseRevision));
    }

    /**
     * 複数の {@code .cs} をまとめて保存する（ファイルをまたぐ名前の変更。PC-7b）。すべての版が基準と同じときだけ、すべてを書く。1 つでも違えば
     * どれも書かない（{@code conflict} の {@code reason} は {@code conflict:ファイル}）。
     */
    public static SaveResult saveAll(String workspace, List<Change> changes) {
        for (Change c : changes) {
            if (!ProgramFiles.isLunexScript(c.name()) || c.baseRevision() == null) return new SaveResult(Outcome.REJECTED, "", Status.BAD_NAME.reason());
        }
        WorkspaceFiles.Result r = files().writeAll(workspace, changes);
        if (r.ok()) return new SaveResult(Outcome.SAVED, "", "");
        return r.status() == Status.CONFLICT ? new SaveResult(Outcome.CONFLICT, r.revision(), "conflict:" + r.name()) : SaveResult.of(r);
    }

    /** ファイルを 1 つ消す（ないファイルでも成功）。フォルダーは消さない。 */
    public static SaveResult delete(String workspace, String name) {
        if (name.endsWith("/")) return new SaveResult(Outcome.REJECTED, "", Status.BAD_NAME.reason());
        WorkspaceFiles.Result r = files().delete(workspace, name);
        return r.status() == Status.MISSING ? new SaveResult(Outcome.SAVED, "", "") : SaveResult.of(r);
    }
}
