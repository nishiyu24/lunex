package com.nishiyu.lunex.bio.menu.bioprinter;

import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.network.packet.c2s.BioPrinterSelectC2SPacket;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.nishiyu.lunex.bio.menu.bioprinter.BioPrinterScreen.AbstractPrinterTab;

public class AITab extends AbstractPrinterTab {
    private int scrollIndex = 0;
    private boolean isDraggingScrollbar = false;

    public AITab(BioPrinterScreen screen, BioPrinterMenu menu) {
        super(screen, menu);
    }

    /** 解放済みのビヘイビア（排他ビヘイビアを先頭に、他はレジストリ順）。解放判定は同期済みの素材から台帳で行う。 */
    private List<BehaviorSpec.Entry> getVisibleBehaviors() {
        List<BehaviorSpec.Entry> exclusive = new ArrayList<>();
        List<BehaviorSpec.Entry> list = new ArrayList<>();
        Map<String, Integer> mats = this.menu.blockEntity.getMaterialCounts();
        for (BehaviorSpec.Entry e : BehaviorSpec.all()) {
            if (!e.spec().isUnlocked(mats)) continue;
            (e.spec().exclusive() ? exclusive : list).add(e);
        }
        exclusive.addAll(list);
        return exclusive;
    }

    /** 選んでよいか（{@link BehaviorSpec#toggled} と同じ規則）。 */
    private boolean canToggle(BehaviorSpec.Entry def, List<ResourceLocation> selected) {
        return BehaviorSpec.toggled(selected, def.id(), this.menu.blockEntity.getMaterialCounts()) != null;
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, int leftPos, int topPos) {
        guiGraphics.fill(leftPos + 10, topPos + 30, leftPos + 265, topPos + 213, 0xFF11111B);
        guiGraphics.renderOutline(leftPos + 10, topPos + 30, 255, 183, 0xFF45475A);

        int startX = leftPos + 15;
        int startY = topPos + 75;
        int scrollBarX = leftPos + 252;
        int scrollBarH = visibleRows * rowHeight;

        List<BehaviorSpec.Entry> list = getVisibleBehaviors();
        List<ResourceLocation> selectedBehaviors = this.menu.blockEntity.getSelectedBehaviors();

        // ★ ハードコードを取り除き、Translatableのキーを使用
        guiGraphics.drawString(screen.getFont(), Component.translatable(BioPrinterTranslations.AI_BEHAVIORS).getString(), leftPos + 15, topPos + 40, 0xFFF38BA8, false);
        guiGraphics.drawString(screen.getFont(), Component.translatable(BioPrinterTranslations.AI_SELECTED_COUNT, selectedBehaviors.size()).getString(), leftPos + 15, topPos + 55, 0xFFA6ADC8, false);

        int maxScroll = Math.max(0, list.size() - visibleRows);
        if (maxScroll > 0) {
            guiGraphics.fill(scrollBarX, startY, scrollBarX + 6, startY + scrollBarH, 0xFF313244);
            int thumbH = Math.max(10, scrollBarH * visibleRows / list.size());
            int thumbY = startY + (int) ((scrollBarH - thumbH) * ((float) this.scrollIndex / maxScroll));
            guiGraphics.fill(scrollBarX, thumbY, scrollBarX + 6, thumbY + thumbH, 0xFFA6ADC8);
        }

        BehaviorSpec.Entry hoveredDef = null;

        for (int j = 0; j < list.size(); j++) {
            if (j >= this.scrollIndex && j < this.scrollIndex + visibleRows) {
                BehaviorSpec.Entry def = list.get(j);
                boolean isSpecial = def.spec().exclusive();
                boolean isOn = selectedBehaviors.contains(def.id());
                int order = isOn ? selectedBehaviors.indexOf(def.id()) + 1 : 0;
                boolean canToggle = canToggle(def, selectedBehaviors);

                int displayRow = j - this.scrollIndex;
                int rowY = startY + displayRow * rowHeight;

                String displayName = Component.translatable(BehaviorSpec.nameKey(def.id())).getString();
                drawAiRow(guiGraphics, mouseX, mouseY, startX, rowY, listWidth, rowHeight, displayName, order, isOn, canToggle, isSpecial);

                if (screen.isHovered(mouseX, mouseY, startX, rowY, listWidth, rowHeight)) {
                    hoveredDef = def;
                }
            }
        }

        if (hoveredDef != null) {
            List<Component> tooltip = new ArrayList<>();
            tooltip.add(Component.translatable(BehaviorSpec.nameKey(hoveredDef.id())).withStyle(net.minecraft.ChatFormatting.GOLD));
            tooltip.add(Component.translatable(BehaviorSpec.descKey(hoveredDef.id())).withStyle(net.minecraft.ChatFormatting.GRAY));
            guiGraphics.renderComponentTooltip(screen.getFont(), tooltip, mouseX, mouseY);
        }
    }

    private void drawAiRow(GuiGraphics guiGraphics, int mouseX, int mouseY, int x, int y, int w, int h, String text, int order, boolean isChecked, boolean canToggle, boolean isSpecial) {
        boolean hover = canToggle && screen.isHovered(mouseX, mouseY, x, y, w, h);
        int bgColor = hover ? 0xFF313244 : (isSpecial ? 0xFF181825 : 0xFF1E1E2E);
        guiGraphics.fill(x, y, x + w, y + h, bgColor);

        int outlineColor = isSpecial ? 0xFF89B4FA : 0xFF45475A;
        guiGraphics.renderOutline(x, y, w, h, outlineColor);

        int textColor = canToggle ? (isSpecial ? 0xFF89B4FA : 0xFFCDD6F4) : 0xFF585B70;
        guiGraphics.drawString(screen.getFont(), text, x + 10, y + (h - 8) / 2, textColor, false);

        int boxSize = 10;
        int boxX = x + w - 18;
        int boxY = y + (h - boxSize) / 2;
        guiGraphics.renderOutline(boxX, boxY, boxSize, boxSize, outlineColor);

        if (isChecked) {
            if (isSpecial) {
                guiGraphics.fill(boxX + 2, boxY + 2, boxX + boxSize - 2, boxY + boxSize - 2, 0xFF89B4FA);
            } else {
                guiGraphics.fill(boxX + 1, boxY + 1, boxX + boxSize - 1, boxY + boxSize - 1, 0xFF313244);
                guiGraphics.drawString(screen.getFont(), String.valueOf(order), boxX + 2, boxY + 1, 0xFFA6E3A1, false);
            }
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int leftPos, int topPos) {
        if (button == 0) {
            int scrollBarX = leftPos + 252;
            int scrollBarY = topPos + 75;
            int scrollBarH = visibleRows * rowHeight;
            int startX = leftPos + 15;
            int startY = topPos + 75;

            List<BehaviorSpec.Entry> list = getVisibleBehaviors();
            int maxScroll = Math.max(0, list.size() - visibleRows);

            if (maxScroll > 0 && screen.isHovered(mouseX, mouseY, scrollBarX, scrollBarY, 6, scrollBarH)) {
                this.isDraggingScrollbar = true;
                updateScrollIndexFromMouse(mouseY, topPos);
                return true;
            }

            List<ResourceLocation> selectedBehaviors = this.menu.blockEntity.getSelectedBehaviors();

            for (int j = 0; j < list.size(); j++) {
                if (j >= this.scrollIndex && j < this.scrollIndex + visibleRows) {
                    BehaviorSpec.Entry def = list.get(j);
                    boolean canToggle = canToggle(def, selectedBehaviors);

                    int displayRow = j - this.scrollIndex;
                    int bx = startX;
                    int by = startY + displayRow * rowHeight;

                    if (canToggle && screen.isHovered(mouseX, mouseY, bx, by, listWidth, rowHeight)) {
                        PacketDistributor.sendToServer(new BioPrinterSelectC2SPacket(this.menu.containerId, false, def.id()));
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        List<BehaviorSpec.Entry> list = getVisibleBehaviors();
        int maxScroll = Math.max(0, list.size() - visibleRows);
        if (maxScroll > 0) {
            if (scrollY > 0) this.scrollIndex = Math.max(0, this.scrollIndex - 1);
            else if (scrollY < 0) this.scrollIndex = Math.min(maxScroll, this.scrollIndex + 1);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY, int leftPos, int topPos) {
        if (this.isDraggingScrollbar) {
            updateScrollIndexFromMouse(mouseY, topPos);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) this.isDraggingScrollbar = false;
        return false;
    }

    private void updateScrollIndexFromMouse(double mouseY, int topPos) {
        int scrollBarY = topPos + 75;
        int scrollBarH = visibleRows * rowHeight;
        float ratio = (float) (mouseY - scrollBarY) / scrollBarH;
        ratio = Math.clamp(ratio, 0.0f, 1.0f);
        int maxScroll = Math.max(0, getVisibleBehaviors().size() - visibleRows);
        if (maxScroll > 0) this.scrollIndex = Math.round(ratio * maxScroll);
    }
}