package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.common.util.ProgramFiles;

import java.util.List;
import java.util.Map;

/**
 * エディタのファイルの操作（PI-0）: 一覧・削除と、{@code .cs} 以外の文字のファイルの読み書き。名前はここで {@link ProgramFiles} の
 * 規則で確かめ、ワークスペースの外を指す名前を保存先へ渡さない。{@code .cs} の読み書きは版を比べる
 * {@link ScriptEditorService.ProgramStore} を使う。
 */
public final class EditorFiles {

    /** ゲーム側の処理（サーバーへのパケット。結果は返らない）。 */
    public interface Backend {
        /** ワークスペース → ファイル名の一覧。 */
        Map<String, List<String>> workspaces();

        /** 内容を読む（読めない・待ち切れないなら null）。 */
        String load(String fullName);

        void save(String fullName, String text);

        void delete(String fullName);
    }

    private final Backend backend;

    public EditorFiles(Backend backend) {
        this.backend = backend;
    }

    public Map<String, List<String>> workspaces() {
        return backend.workspaces();
    }

    /** 内容。名前が規則に合わないか、読めなければ null。 */
    public String load(String fullName) {
        return ProgramFiles.split(fullName) == null ? null : backend.load(fullName);
    }

    /** 上書きする（版は比べない）。名前が規則に合わなければ何もせず false。 */
    public boolean save(String fullName, String text) {
        if (ProgramFiles.split(fullName) == null) return false;
        backend.save(fullName, text);
        return true;
    }

    /** 消すように頼む。名前が規則に合わなければ何もせず false。 */
    public boolean delete(String fullName) {
        if (ProgramFiles.split(fullName) == null) return false;
        backend.delete(fullName);
        return true;
    }
}
