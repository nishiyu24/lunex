package com.nishiyu.lunex.common.util;

import com.nishiyu.lunex.common.datagen.LunexLanguageProvider.Translatable;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * UI フレームワーク（Enderframe）再統合までの仮置き UI 用の共通部品。
 */
public final class PlaceholderUi {

    @Translatable(en = "UI under construction", ja = "UI準備中")
    public static final String KEY_NOTICE = "gui.lunex.placeholder.notice";

    private PlaceholderUi() {}

    public static Component notice() {
        return Component.translatableWithFallback(KEY_NOTICE, "UI under construction");
    }

    /** 枠付きのパネルを描画する。 */
    public static void drawPanel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, GuiRenderUtils.COLOR_BORDER);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, GuiRenderUtils.COLOR_BG_MAIN);
    }

    /** 中央揃えで「UI準備中」を描画する。 */
    public static void drawNotice(GuiGraphics g, Font font, int centerX, int y) {
        g.drawCenteredString(font, notice(), centerX, y, GuiRenderUtils.COLOR_TEXT_MUTED);
    }
}
