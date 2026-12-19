package com.nishiyu.lunex.bio.menu.bioprinter;

import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.network.packet.c2s.BioPrinterAiC2SPacket;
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

    // 共有 AI の選択欄（PE-6）。左クリックで次、右クリックで前の定義へ
    private static final int AI_X = 120, AI_Y = 50, AI_W = 130, AI_H = 14;

    /** 共有 AI の選択肢（先頭は「なし」の空文字）。 */
    private List<String> aiOptions() {
        List<String> out = new ArrayList<>();
        out.add("");
        out.addAll(this.menu.blockEntity.getAiChoices());
        String current = this.menu.blockEntity.getAiId();
        if (!current.isEmpty() && !out.contains(current)) out.add(current); // 一覧が古くても今の選択を出す
        return out;
    }

    private void renderAiSelector(GuiGraphics guiGraphics, int mouseX, int mouseY, int leftPos, int topPos) {
        int x = leftPos + AI_X, y = topPos + AI_Y;
        boolean hover = screen.isHovered(mouseX, mouseY, x, y, AI_W, AI_H);
        guiGraphics.fill(x, y, x + AI_W, y + AI_H, hover ? 0xFF313244 : 0xFF181825);
        guiGraphics.renderOutline(x, y, AI_W, AI_H, 0xFF89B4FA);
        String id = this.menu.blockEntity.getAiId();
        String name = id.isEmpty() ? Component.translatable(BioPrinterTranslations.AI_SHARED_NONE).getString() : id;
        String text = screen.getFont().plainSubstrByWidth(Component.translatable(BioPrinterTranslations.AI_SHARED, name).getString(), AI_W - 8);
        guiGraphics.drawString(screen.getFont(), text, x + 4, y + 3, id.isEmpty() ? 0xFFA6ADC8 : 0xFF89B4FA, false);
        if (hover) {
            guiGraphics.renderComponentTooltip(screen.getFont(),
                    List.of(Component.translatable(BioPrinterTranslations.AI_SHARED_HINT).withStyle(net.minecraft.ChatFormatting.GRAY)), mouseX, mouseY);
        }
    }

    private boolean clickAiSelector(double mouseX, double mouseY, int button, int leftPos, int topPos) {
        if (button != 0 && button != 1) return false;
        if (!screen.isHovered(mouseX, mouseY, leftPos + AI_X, topPos + AI_Y, AI_W, AI_H)) return false;
        List<String> options = aiOptions();
        int at = Math.max(0, options.indexOf(this.menu.blockEntity.getAiId()));
        int next = Math.floorMod(at + (button == 0 ? 1 : -1), options.size());
        PacketDistributor.sendToServer(new BioPrinterAiC2SPacket(this.menu.containerId, options.get(next)));
        return true;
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

        renderAiSelector(guiGraphics, mouseX, mouseY, leftPos, topPos);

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
        if (clickAiSelector(mouseX, mouseY, button, leftPos, topPos)) return true;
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