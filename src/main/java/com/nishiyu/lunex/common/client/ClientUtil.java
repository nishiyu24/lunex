package com.nishiyu.lunex.common.client;

import com.nishiyu.lunex.Lunex;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;

import java.net.URI;

/**
 * クライアント側の小さなユーティリティ（エラートースト表示・Web エディタ起動）。
 */
public final class ClientUtil {

    // ★ Javaで立てた LocalWebServer のベースURL
    private static final String EDITOR_BASE_URL = "http://localhost:14320/";

    private ClientUtil() {
    }

    public static void showErrorToast(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getToasts() != null) {
            String[] lines = message.split("\n");

            Component title = Component.literal("§c[Lunex] " + (lines.length > 0 ? lines[0] : "Error"));

            // ★変更: トーストの枠は2行分しか入らないため、LineとErrorを繋げて1行にする
            String descText = message;
            if (lines.length >= 3) {
                descText = lines[1] + " | " + lines[2];
            } else if (lines.length == 2) {
                descText = lines[1];
            }

            Component desc = Component.literal(descText);

            mc.getToasts().addToast(new SystemToast(
                    SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                    title,
                    desc
            ));
        }
    }

    // 引数としてページ名（"machine.html" や "entity.html"）を受け取る
    public static void launchEditor(String pageName) {
        String targetUrl = EDITOR_BASE_URL + pageName;
        try {
            Lunex.LOGGER.info("Opening Web Editor at: " + targetUrl);
            Util.getPlatform().openUri(new URI(targetUrl));
        } catch (Exception e) {
            Lunex.LOGGER.error("[ClientUtil] エラー: Webエディタの起動に失敗しました", e);
        }
    }
}
