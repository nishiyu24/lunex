package com.nishiyu.lunex.network;

import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ワークスペースのプログラムを、エディタ（ブラウザ）とゲーム内のファイル管理から読み書きしてよいか（PL-6c。DESIGN_PLAN.md A 移行台帳）。
 *
 * <p>規則: 次のどれかなら読み書きできる。
 * <ol>
 *   <li>権限 2 以上（OP）</li>
 *   <li>1 人用のワールドの持ち主（LAN に公開したワールドを開いた人も）</li>
 *   <li>ゲームの中で、そのワークスペースを使うコンピューターかモブを開いた人（モブの設定画面をタブレットで開いた・コンピューターの画面を開いた）。サーバーが
 *       動いている間だけ覚える（再起動したら開き直す）。非公開のものは持ち主と管理者しか開けず、非公開にすると、ほかの人の分を取り消す</li>
 * </ol>
 *
 * <p>以前（PL-5 まで）は、ワークスペースの名前さえ分かれば誰でも読み書きできた（マルチプレイで他人のプログラムを書き換えられた）。
 * 共有 AI の定義（{@code lunex_ai}）は別の規則（読むのは誰でも、書くのは OP だけ。PE-5）。
 */
public final class WorkspaceAccess {

    private static final Map<UUID, Set<String>> GRANTS = new ConcurrentHashMap<>();

    private WorkspaceAccess() {
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> GRANTS.clear());
    }

    /** ゲームの中でワークスペースの持ち主を開いた。 */
    public static void grant(ServerPlayer player, String workspace) {
        if (player == null || workspace == null || workspace.isEmpty()) return;
        GRANTS.computeIfAbsent(player.getUUID(), k -> ConcurrentHashMap.newKeySet()).add(workspace);
    }

    /** 非公開にした: {@code owner} のほかの人が、前に開いて得た許可を取り消す。 */
    public static void revokeOthers(String workspace, @Nullable UUID owner) {
        GRANTS.forEach((player, granted) -> {
            if (!player.equals(owner)) granted.remove(workspace);
        });
    }

    /** 読み書きしてよいか。 */
    public static boolean canEdit(ServerPlayer player, String workspace) {
        if (player == null) return false;
        return decide(Ownership.isAdmin(player), GRANTS.getOrDefault(player.getUUID(), Set.of()), workspace);
    }

    /** 保存・消去してよいか。共有 AI の定義は OP だけ（PE-5）。観戦中は、読めても書けない（S-3）。 */
    public static boolean canWrite(ServerPlayer player, String workspace) {
        if (player == null || player.isSpectator()) return false;
        return AiDefinitions.FOLDER.equals(workspace) ? player.hasPermissions(2) : canEdit(player, workspace);
    }

    /** 規則そのもの（試験用）。{@code admin} は権限 2 以上か、1 人用のワールドの持ち主。 */
    static boolean decide(boolean admin, Set<String> granted, String workspace) {
        if (admin) return true;
        return workspace != null && !workspace.isEmpty() && granted.contains(workspace);
    }

    /** 試験用: 覚えたものを消す。 */
    public static void reset() {
        GRANTS.clear();
    }
}
