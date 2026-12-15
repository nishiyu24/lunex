package com.nishiyu.lunex.machine.menu;

import com.nishiyu.lunex.common.util.GuiRenderUtils;
import com.nishiyu.lunex.common.util.PlaceholderUi;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.jetbrains.annotations.NotNull;
import com.nishiyu.lunex.machine.menu.MachineMenus.PortableScreenMenu;

/**
 * ポータブルスクリーンの画面（仮置き）。
 * UI フレームワーク再統合までは接続先 IP と「UI準備中」の表示のみ。
 * 退避版: src/enderframe-parked/java/com/nishiyu/lunex/menu/PortableScreenScreen.java
 */
public class PortableScreenScreen extends AbstractContainerScreen<PortableScreenMenu> {

    public static final int VIRTUAL_WIDTH = 768;
    public static final int VIRTUAL_HEIGHT = 1024;

    private final String ip;

    public PortableScreenScreen(PortableScreenMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.ip = menu.getIp();
        this.imageWidth = 0;
        this.imageHeight = 0;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void renderBg(@NotNull GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY) {
    }

    @Override
    protected void renderLabels(@NotNull GuiGraphics guiGraphics, int mouseX, int mouseY) {
    }

    @Override
    public void render(@NotNull GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics, mouseX, mouseY, partialTick);
        super.render(guiGraphics, mouseX, mouseY, partialTick);

        // 縦長の仮想画面比率を保ったまま枠を描く
        float scale = Math.min((this.width * 0.95f) / VIRTUAL_WIDTH, (this.height * 0.95f) / VIRTUAL_HEIGHT);
        int w = (int) (VIRTUAL_WIDTH * scale);
        int h = (int) (VIRTUAL_HEIGHT * scale);
        int x = (this.width - w) / 2;
        int y = (this.height - h) / 2;

        guiGraphics.fill(x - 4, y - 4, x + w + 4, y + h + 4, 0xFF333333);
        guiGraphics.fill(x - 2, y - 2, x + w + 2, y + h + 2, 0xFF000000);

        int centerX = this.width / 2;
        int centerY = this.height / 2;
        guiGraphics.drawCenteredString(this.font, this.ip == null || this.ip.isEmpty() ? "-" : this.ip, centerX, centerY - 12, GuiRenderUtils.COLOR_TEXT_PRIMARY);
        PlaceholderUi.drawNotice(guiGraphics, this.font, centerX, centerY + 2);
    }
}
