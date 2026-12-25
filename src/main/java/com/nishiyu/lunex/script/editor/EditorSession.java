package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.Permission;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ブラウザのエディタとの接続 1 つ（PL-4。DESIGN_PLAN.md B §8.2）。接続ごとに作り、編集対象（ワークスペース・固定のファイル）と、
 * 開いた文書を持つ。
 *
 * <ul>
 *   <li>文書は開いたセッションでだけ使える。別のセッションの文書 ID は {@code unknown_document} で拒む</li>
 *   <li>編集対象を切り替える（{@link #retarget}）と、開いた文書をすべて忘れる。ブラウザは開き直す（未保存の入力はブラウザが持つ）</li>
 *   <li>閉じた（切断・新しい接続に置き換えられた）セッションの要求は {@code session_closed} で拒む</li>
 * </ul>
 */
public final class EditorSession {

    /** エディタの種類（ページ）。コンピューターのページは machine・screen、エンティティのページは mob・ai のホストを開ける。 */
    public enum Kind {
        COMPUTER(HostKind.COMPUTER, HostKind.SCREEN),
        ENTITY(HostKind.MOB, HostKind.AI);

        private final List<HostKind> hosts;

        Kind(HostKind... hosts) {
            this.hosts = List.of(hosts);
        }

        /** 開けるホスト。先頭が既定。 */
        public List<HostKind> hosts() {
            return hosts;
        }
    }

    /** 開いた文書。{@code lastVersion} は受け取った入力の版の最大（古い版の要求を捨てる）。 */
    static final class Doc {
        final String docId;
        final String workspace;
        final String path;
        final HostKind host;
        long lastVersion = Long.MIN_VALUE;

        Doc(String docId, String workspace, String path, HostKind host) {
            this.docId = docId;
            this.workspace = workspace;
            this.path = path;
            this.host = host;
        }
    }

    private final String id = UUID.randomUUID().toString();
    private final Kind kind;
    private volatile boolean closed;
    private volatile String closeReason = "";
    private volatile String workspace;
    private volatile String lockedFile;
    private volatile int epoch;
    /** 補完・型の宣言に使う機能と権限（PL-6 でつないだホストの値にする。それまではすべて持つ仮の値）。 */
    private volatile Set<String> features;
    private volatile Set<Permission> permissions = EnumSet.allOf(Permission.class);
    private volatile boolean provisional = true;
    final Map<String, Doc> docs = new ConcurrentHashMap<>();
    /** ワークスペースのファイル（文書を開いたとき・保存するときに読んだ内容。PC-7b）。 */
    volatile List<Source> files = List.of();

    public EditorSession(Kind kind, String workspace, String lockedFile) {
        this.kind = kind;
        this.workspace = workspace == null || workspace.isEmpty() ? "default" : workspace;
        this.lockedFile = lockedFile == null ? "" : lockedFile;
    }

    public String id() {
        return id;
    }

    public Kind kind() {
        return kind;
    }

    public String workspace() {
        return workspace;
    }

    public String lockedFile() {
        return lockedFile;
    }

    /**
     * 文書の ID（{@code ワークスペース/名前.cs}）を分ける。このセッションで開けなければ {@link EditorRefusal}（{@code bad_name}・
     * {@code not_lunex_script}・{@code outside_workspace}・{@code locked}）。
     */
    String[] resolve(String docId) {
        String[] parts = ProgramFiles.split(docId);
        if (parts == null || parts[1].endsWith("/")) throw new EditorRefusal(docId, "bad_name", docId);
        if (!ProgramFiles.isLunexScript(parts[1])) throw new EditorRefusal(docId, "not_lunex_script", docId);
        return inside(docId, parts);
    }

    /** {@link #resolve} と同じで、{@code .cs} 以外の文字のファイルも開ける（ゲーム内 IDE。PI-1）。 */
    String[] resolveFile(String docId) {
        String[] parts = ProgramFiles.split(docId);
        if (parts == null || parts[1].endsWith("/")) throw new EditorRefusal(docId, "bad_name", docId);
        return inside(docId, parts);
    }

    private String[] inside(String docId, String[] parts) {
        // 共有 AI の定義は個体のワークスペースに置かないので、エンティティのページからはいつでも開ける（読み書きの可否はサーバーが決める）
        boolean ai = kind == Kind.ENTITY && lockedFile.isEmpty() && parts[0].equals(AiDefinitions.FOLDER);
        if (!ai && !parts[0].equals(workspace)) throw new EditorRefusal(docId, "outside_workspace", workspace);
        if (!lockedFile.isEmpty() && !parts[1].equals(lockedFile)) throw new EditorRefusal(docId, "locked", lockedFile);
        return parts;
    }

    /** 名前のホスト（空なら既定）。このセッションで開けないホストなら {@code host_not_allowed}。 */
    HostKind hostNamed(String name, String docId) {
        if (name.isEmpty()) return kind.hosts().get(0);
        for (HostKind h : kind.hosts()) if (h.id().equals(name)) return h;
        throw new EditorRefusal(docId, "host_not_allowed", name);
    }

    /** ホストを指定せずに開いたときのホスト: 共有 AI の置き場所なら ai、ほかは基底のクラス（このセッションで開けるもの）、なければ既定（PI-1）。 */
    HostKind hostFor(String workspace, String text) {
        if (workspace.equals(AiDefinitions.FOLDER) && kind.hosts().contains(HostKind.AI)) return HostKind.AI;
        HostKind written = EditorEngine.hostOf(text);
        return written != null && written != HostKind.AI && kind.hosts().contains(written) ? written : kind.hosts().get(0);
    }

    /** 編集対象を切り替えた回数。 */
    public int epoch() {
        return epoch;
    }

    public boolean isClosed() {
        return closed;
    }

    public String closeReason() {
        return closeReason;
    }

    /** 開いている文書の ID。 */
    public Set<String> openDocuments() {
        return Set.copyOf(docs.keySet());
    }

    /** 編集対象を切り替える。開いた文書はすべて無効にする（同じ対象でも開き直す）。 */
    public synchronized void retarget(String workspace, String lockedFile) {
        this.workspace = workspace == null || workspace.isEmpty() ? "default" : workspace;
        this.lockedFile = lockedFile == null ? "" : lockedFile;
        epoch++;
        docs.clear();
        files = List.of();
    }

    /** 閉じる（{@code replaced}: 新しい接続に置き換えられた、{@code disconnected}: 切断）。以後の要求は拒む。 */
    public synchronized void close(String reason) {
        closed = true;
        closeReason = reason;
        docs.clear();
    }

    /**
     * 補完と検査に使う機能と権限を決める（PL-6 でホストにつないだとき、そのコンピューターの値を渡す）。null の機能は台帳が知っているすべて。
     */
    public void setCapabilities(Set<String> features, Set<Permission> permissions) {
        this.features = features == null ? null : Set.copyOf(features);
        this.permissions = permissions.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(permissions));
        this.provisional = false;
    }

    Set<String> features() {
        return features;
    }

    Set<Permission> permissions() {
        return permissions;
    }

    boolean provisional() {
        return provisional;
    }
}
