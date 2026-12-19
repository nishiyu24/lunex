package com.nishiyu.lunex.network;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ワークスペースのプログラムを、エディタ（ブラウザ）とゲーム内のファイル管理から読み書きしてよいか（PL-6c。COMPILATION_SPEC.md 移行台帳）。
 *
 * <p>規則: 次のどれかなら読み書きできる。
 * <ol>
 *   <li>権限 2 以上（OP）</li>
 *   <li>1 人用のワールドの持ち主（LAN に公開したワールドを開いた人も）</li>
 *   <li>ゲームの中でそのワークスペースの持ち主を開いた人（モブの設定画面をタブレットで開いた・マシンの画面を開いた）。サーバーが動いている
 *       間だけ覚える（再起動したら開き直す）</li>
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

    /** 読み書きしてよいか。 */
    public static boolean canEdit(ServerPlayer player, String workspace) {
        if (player == null) return false;
        boolean owner = player.getServer() != null && player.getServer().isSingleplayerOwner(player.getGameProfile());
        return decide(player.hasPermissions(2), owner, GRANTS.getOrDefault(player.getUUID(), Set.of()), workspace);
    }

    /** 規則そのもの（試験用）。 */
    static boolean decide(boolean operator, boolean singleplayerOwner, Set<String> granted, String workspace) {
        if (operator || singleplayerOwner) return true;
        return workspace != null && !workspace.isEmpty() && granted.contains(workspace);
    }

    /** 試験用: 覚えたものを消す。 */
    public static void reset() {
        GRANTS.clear();
    }
}
