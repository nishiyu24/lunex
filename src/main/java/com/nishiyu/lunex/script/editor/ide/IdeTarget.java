package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.script.ai.AiDefinitions;
import com.nishiyu.lunex.script.editor.EditorSession;
import com.nishiyu.lunex.script.lang.decl.Permission;

import java.util.List;
import java.util.Set;

/**
 * IDE で編集する相手（PI-1）。
 *
 * @param vmId        コンピューター・モブを指す名前（ブラウザのエディタと同じもの）
 * @param workspace   ワークスペース
 * @param file        はじめに開くファイル（空なら開かない）
 * @param features    使える機能（補完と検査を絞る）
 * @param permissions 使える権限
 */
public record IdeTarget(EditorSession.Kind kind, String vmId, String workspace, String file, Set<String> features, Set<Permission> permissions) {

    public IdeTarget {
        features = Set.copyOf(features);
        permissions = Set.copyOf(permissions);
        file = file == null ? "" : file;
    }

    /** 編集できる置き場所（先頭が相手のワークスペース。エンティティなら共有 AI の定義も）。 */
    public List<String> workspaces() {
        return kind == EditorSession.Kind.ENTITY ? List.of(workspace, AiDefinitions.FOLDER) : List.of(workspace);
    }

    public EditorSession session() {
        EditorSession s = new EditorSession(kind, workspace, "");
        s.setCapabilities(features, permissions);
        return s;
    }
}
