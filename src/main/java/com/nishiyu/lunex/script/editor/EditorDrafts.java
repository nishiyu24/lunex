package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.script.lang.edit.RootLayout;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 保存していない下書き（PI-0。DESIGN_PLAN.md B §8.6）。クライアントのメモリに置き、画面を閉じても、サーバーとの接続が切れても残す
 * （ゲームを終えると消える）。別のワールド・サーバーの同じ名前のファイルと混ざらないように、{@code scope}（つないでいる先）で分ける。
 *
 * <p>画面ごとに論理のスレッドが違い、閉じた画面の保存の結果は後から届くので、どのスレッドから使ってもよい（PI-1）。
 */
public final class EditorDrafts {

    /** 下書き 1 つ。{@code baseRevision} は書き始めたときの保存先の版、{@code layout} は根の座標。 */
    public record Draft(String text, String baseRevision, RootLayout layout) {
    }

    private record Key(String scope, String docId) {
    }

    private final Map<Key, Draft> drafts = new HashMap<>();

    /** 下書き（なければ null）。 */
    public synchronized Draft get(String scope, String docId) {
        return drafts.get(new Key(scope, docId));
    }

    /** 下書きのある文書の ID（{@code prefix} で始まるもの）。 */
    public synchronized Set<String> ids(String scope, String prefix) {
        Set<String> out = new TreeSet<>();
        for (Key k : drafts.keySet()) if (k.scope().equals(scope) && k.docId().startsWith(prefix)) out.add(k.docId());
        return out;
    }

    synchronized void put(String scope, String docId, Draft draft) {
        drafts.put(new Key(scope, docId), draft);
    }

    synchronized void remove(String scope, String docId) {
        drafts.remove(new Key(scope, docId));
    }

    /** 閉じた後に届いた保存の結果: 送った文字のままの下書きは消し、その後に書き足した下書きは基準の版だけを進める。 */
    synchronized void saved(String scope, String docId, String sent, String base, String revision) {
        Draft d = get(scope, docId);
        if (d == null || !d.baseRevision().equals(base)) return;
        if (d.text().equals(sent)) remove(scope, docId);
        else put(scope, docId, new Draft(d.text(), revision, d.layout()));
    }
}
