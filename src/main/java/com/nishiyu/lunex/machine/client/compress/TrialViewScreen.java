package com.nishiyu.lunex.machine.client.compress;

import com.nishiyu.lunex.machine.compress.TrialViewMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

/** 元の画面を持たない物の、見るだけの画面。チェストの画面から、持ち物の欄を外し、代わりに量の棒を並べる。 */
final class TrialViewScreen extends AbstractContainerScreen<TrialViewMenu> {

    private static final ResourceLocation WINDOW = ResourceLocation.withDefaultNamespace("textures/gui/container/generic_54.png");
    private static final int TOP = 17, ROW = 18, LINE = 13, BOTTOM = 7;

    private int lines;

    TrialViewScreen(TrialViewMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override
    protected void init() {
        lines = menu.gauges().size();
        imageHeight = TOP + menu.rows() * ROW + lines * LINE + BOTTOM;
        super.init();
    }

    @Override
    protected void containerTick() {
        if (lines != menu.gauges().size()) rebuildWidgets();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        super.render(g, mouseX, mouseY, partial);
        renderTooltip(g, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mouseX, int mouseY) {
        int y = topPos;
        g.blit(WINDOW, leftPos, y, 0, 0, imageWidth, TOP + menu.rows() * ROW);
        y += TOP + menu.rows() * ROW;
        for (int i = 0; i < lines; i++, y += LINE) g.blit(WINDOW, leftPos, y, 0, 126, imageWidth, LINE); // 持ち物の見出しの、無地の所
        g.blit(WINDOW, leftPos, y, 0, 222 - BOTTOM, imageWidth, BOTTOM);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, titleLabelX, titleLabelY, 0x404040, false);
        int y = TOP + menu.rows() * ROW + 1, width = imageWidth - 16;
        for (TrialViewMenu.Gauge gauge : menu.gauges()) {
            g.fill(8, y, 8 + width, y + LINE - 2, 0xFF373737);
            int part = gauge.max() <= 0 ? 0 : (int) ((long) width * Math.clamp(gauge.now(), 0, gauge.max()) / gauge.max());
            g.fill(8, y, 8 + part, y + LINE - 2, gauge.kind() == TrialViewMenu.Kind.FLUID ? 0xFF3A6FB0 : 0xFFA83232);
            g.drawString(font, gauge.text(), 11, y + 2, 0xFFFFFF, true);
            y += LINE;
        }
    }
}
