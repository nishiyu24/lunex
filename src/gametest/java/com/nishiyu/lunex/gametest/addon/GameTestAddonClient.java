package com.nishiyu.lunex.gametest.addon;

import com.nishiyu.lunex.bio.ModAppearances;
import com.nishiyu.lunex.bio.client.AppearanceRenderers;

/** 拡張 MOD のクライアント側: 外観の描画を登録する 1 行（クライアントでだけ読み込む）。 */
public final class GameTestAddonClient {

    private GameTestAddonClient() {
    }

    public static void register() {
        AppearanceRenderers.register(GameTestAddon.ROBOT.getId(), AppearanceRenderers.sameAs(ModAppearances.TURTLE.getId()));
    }
}
