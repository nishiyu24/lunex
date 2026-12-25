package com.nishiyu.lunex.machine.client.compress;

import com.nishiyu.lunex.machine.compress.CompressStates;
import com.nishiyu.lunex.machine.compress.CompressText;
import com.nishiyu.lunex.machine.menu.MachineMenus.ProbeMenu;
import com.nishiyu.lunex.machine.menu.MachineMenus.SimpleMachineMenu;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.packet.c2s.CompressC2SPackets.CompressActionC2SPacket;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

/** シンプルマシンとプローブの、元の画面の横に出す欄（元の画面には手を入れない）。内容は {@link CompressStates} が送ってくる。 */
final class CompressPanel extends AbstractWidget {

    private static final int WIDTH = 82, PAD = 4;

    private record Button(int x, int y, int w, int h, String action, String value, boolean enabled) {
        boolean at(double mx, double my) {
            return mx >= x && my >= y && mx < x + w && my < y + h;
        }
    }

    private final AbstractContainerScreen<?> screen;
    private final Font font = Minecraft.getInstance().font;
    private final boolean probe;
    /** 描くたびに作り直す。押すときは、最後に描いた物を使う。 */
    private final List<Button> buttons = new ArrayList<>();
    private int line;

    private CompressPanel(AbstractContainerScreen<?> screen, boolean probe) {
        super(0, 0, WIDTH, 20, CompressText.PANEL.with());
        this.screen = screen;
        this.probe = probe;
    }

    static void register(IEventBus bus) {
        bus.addListener((ScreenEvent.Init.Post e) -> {
            if (!(e.getScreen() instanceof AbstractContainerScreen<?> s)) return;
            if (s.getMenu() instanceof ProbeMenu) e.addListener(new CompressPanel(s, true));
            else if (s.getMenu().getClass() == SimpleMachineMenu.class) e.addListener(new CompressPanel(s, false));
        });
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mx, int my, float partial) {
        buttons.clear();
        CompoundTag state = CompressStates.shown(screen.getMenu().containerId);
        if (state == null) {
            setHeight(0);
            return;
        }
        setX(Math.max(2, screen.getGuiLeft() - WIDTH - 4)); // 画面が狭いときは、元の画面に重なる
        setY(Math.max(2, screen.getGuiTop()));
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        g.fill(getX() - 1, getY() - 1, getX() + WIDTH + 1, getY() + getHeight() + 1, 0xFF3A4A60);
        g.fill(getX(), getY(), getX() + WIDTH, getY() + getHeight(), 0xF0101820);
        line = getY() + PAD;
        if (probe) port(g, state, mx, my);
        else bench(g, state, mx, my);
        setHeight(line - getY() + PAD);
        g.pose().popPose();
    }

    private void bench(GuiGraphics g, CompoundTag s, int mx, int my) {
        boolean shown = s.getBoolean("Shown"), running = s.getBoolean("Running");
        text(g, CompressText.PANEL.with().withStyle(ChatFormatting.AQUA));
        if (!shown) {
            button(g, CompressText.PANEL_SHOW, "show", true, mx, my);
        } else if (running) {
            button(g, CompressText.PANEL_COMPRESS, "compress", s.getBoolean("Ready"), mx, my);
            boolean fast = s.getInt("Speed") > 1;
            button(g, fast ? CompressText.PANEL_SLOW : CompressText.PANEL_FAST, fast ? "slow" : "fast", true, mx, my);
            button(g, CompressText.PANEL_STOP, "stop", true, mx, my);
        } else {
            button(g, CompressText.PANEL_START, "start", true, mx, my);
            button(g, CompressText.PANEL_UNDO, "undo", true, mx, my);
            button(g, CompressText.PANEL_HIDE, "hide", true, mx, my);
        }
        for (Tag t : s.getList("Text", Tag.TAG_STRING)) text(g, CompressText.unpack(t.getAsString()).copy().withStyle(running ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
    }

    private void port(GuiGraphics g, CompoundTag s, int mx, int my) {
        boolean input = s.getBoolean("Input"), running = s.getBoolean("Running");
        text(g, CompressText.PANEL_PORT.with().withStyle(ChatFormatting.AQUA));
        button(g, input ? CompressText.PANEL_INPUT : CompressText.PANEL_OUTPUT, "mode", !running, mx, my);
        if (running) {
            text(g, CompressText.unpack(s.getString("Text")).copy().withStyle(ChatFormatting.GREEN));
            return;
        }
        if (!input) {
            text(g, CompressText.PANEL_OUTPUT_HELP.with().withStyle(ChatFormatting.GRAY));
            return;
        }
        for (Tag t : s.getList("Samples", Tag.TAG_COMPOUND)) sample(g, (CompoundTag) t, mx, my);
        text(g, (s.getList("Samples", Tag.TAG_COMPOUND).isEmpty() ? CompressText.PANEL_POWER_HELP : CompressText.PANEL_WEIGHT_HELP).with().withStyle(ChatFormatting.GRAY));
    }

    private void sample(GuiGraphics g, CompoundTag s, int mx, int my) {
        boolean item = s.getString("Kind").equals("ITEM");
        String id = s.getString("Id");
        int x = getX() + PAD;
        if (item) {
            ResourceLocation key = ResourceLocation.tryParse(id);
            if (key != null) g.renderItem(new ItemStack(BuiltInRegistries.ITEM.get(key)), x, line);
            g.drawString(font, "×" + s.getInt("N"), x + 18, line + 4, 0xFFFFFF, false);
            small(g, "-", "less", id, x + 40, mx, my);
            small(g, "+", "add", id, x + 51, mx, my);
        } else {
            g.drawString(font, font.plainSubstrByWidth(CompressText.unpack(s.getString("Name")).getString(), 58), x, line + 4, 0x80C0FF, false);
        }
        small(g, "x", "remove", id, x + 63, mx, my);
        line += 18;
    }

    private void small(GuiGraphics g, String label, String action, String value, int x, int mx, int my) {
        draw(g, new Button(x, line + 2, 10, 12, action, value, true), label, mx, my);
    }

    private void button(GuiGraphics g, CompressText label, String action, boolean enabled, int mx, int my) {
        draw(g, new Button(getX() + PAD, line, WIDTH - PAD * 2, 14, action, "", enabled), label.with().getString(), mx, my);
        line += 17;
    }

    private void draw(GuiGraphics g, Button b, String label, int mx, int my) {
        buttons.add(b);
        g.fill(b.x, b.y, b.x + b.w, b.y + b.h, !b.enabled ? 0xFF20262E : b.at(mx, my) ? 0xFF3F6FA0 : 0xFF2A4058);
        g.drawCenteredString(font, label, b.x + b.w / 2, b.y + (b.h - 8) / 2, b.enabled ? 0xFFFFFF : 0x707070);
    }

    private void text(GuiGraphics g, Component c) {
        if (c.getString().isEmpty()) return;
        for (FormattedCharSequence s : font.split(c, WIDTH - PAD * 2)) {
            if (line + 9 > screen.height - 4) break;
            g.drawString(font, s, getX() + PAD, line, 0xFFFFFF, false);
            line += 10;
        }
        line += 2;
    }

    @Override
    public void onClick(double mx, double my) {
        for (Button b : buttons) if (b.enabled && b.at(mx, my)) PacketDistributor.sendToServer(new CompressActionC2SPacket(screen.getMenu().containerId, probe ? Target.PORT : Target.COMPRESS, b.action, b.value));
    }

    /** 元の画面の入力欄から、文字の入力を奪わない。 */
    @Override
    public boolean isFocused() {
        return false;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        defaultButtonNarrationText(out);
    }
}
