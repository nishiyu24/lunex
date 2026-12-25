package com.nishiyu.lunex.gametest.compress.client;

import com.nishiyu.lunex.gametest.compress.CmNet;
import com.nishiyu.lunex.machine.menu.MachineMenus.ProbeMenu;
import com.nishiyu.lunex.machine.menu.MachineMenus.SimpleMachineMenu;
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
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

/** SimpleMachine と Probe の、元の画面の横に出す欄（元の画面には手を入れない）。内容は {@link CmNet} が送ってくる。 */
final class CmPanel extends AbstractWidget {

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

    private CmPanel(AbstractContainerScreen<?> screen, boolean probe) {
        super(0, 0, WIDTH, 20, Component.literal("圧縮"));
        this.screen = screen;
        this.probe = probe;
    }

    static void register(IEventBus bus) {
        bus.addListener((ScreenEvent.Init.Post e) -> {
            if (!(e.getScreen() instanceof AbstractContainerScreen<?> s)) return;
            if (s.getMenu() instanceof ProbeMenu) e.addListener(new CmPanel(s, true));
            else if (s.getMenu().getClass() == SimpleMachineMenu.class) e.addListener(new CmPanel(s, false));
        });
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mx, int my, float partial) {
        buttons.clear();
        CompoundTag state = CmNet.shown(screen.getMenu().containerId);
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
        text(g, Component.literal("圧縮").withStyle(ChatFormatting.AQUA));
        if (!shown) {
            button(g, "枠を出す", "show", "", true, mx, my);
            text(g, Component.literal(s.getString("Text")).withStyle(ChatFormatting.YELLOW));
            return;
        }
        if (running) {
            button(g, "圧縮する", "compress", "", s.getBoolean("Ready"), mx, my);
            boolean fast = s.getInt("Speed") > 1;
            button(g, fast ? "等速にする" : "倍速にする", fast ? "slow" : "fast", "", true, mx, my);
            button(g, "やめる", "stop", "", true, mx, my);
        } else {
            button(g, "試運転する", "start", "", true, mx, my);
            button(g, "元に戻す", "undo", "", true, mx, my);
            button(g, "枠をしまう", "hide", "", true, mx, my);
        }
        for (String part : s.getString("Text").split(" [｜／] ")) text(g, Component.literal(part).withStyle(running ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        if (!running) samples(g, mx, my);
    }

    /** 試作だけの、見本を建てるボタン。 */
    private void samples(GuiGraphics g, int mx, int my) {
        text(g, Component.literal("見本を建てる").withStyle(ChatFormatting.GRAY));
        half(g, "かまど", "furnace", 0, mx, my);
        half(g, "ホッパー", "hoppers", 1, mx, my);
        line += 17;
        half(g, "電気と水", "power", 0, mx, my);
        if (ModList.get().isLoaded("create")) half(g, "Create", "create", 1, mx, my);
        line += 17;
    }

    private void half(GuiGraphics g, String label, String sample, int column, int mx, int my) {
        int w = (WIDTH - PAD * 2 - 2) / 2;
        draw(g, new Button(getX() + PAD + column * (w + 2), line, w, 14, "sample " + sample, "", true), label, mx, my);
    }

    private void port(GuiGraphics g, CompoundTag s, int mx, int my) {
        boolean input = s.getBoolean("Input"), running = s.getBoolean("Running");
        text(g, Component.literal("圧縮の出入口").withStyle(ChatFormatting.AQUA));
        button(g, input ? "入力" : "出力", "mode", "", !running, mx, my);
        if (running) {
            text(g, Component.literal(s.getString("Text")).withStyle(ChatFormatting.GREEN));
            return;
        }
        if (!input) {
            text(g, Component.literal("できた物を、ここに集めてください").withStyle(ChatFormatting.GRAY));
            return;
        }
        for (Tag t : s.getList("Samples", Tag.TAG_COMPOUND)) sample(g, (CompoundTag) t, mx, my);
        String help = s.getList("Samples", Tag.TAG_COMPOUND).isEmpty() ? "見本がないので、電力を出します。材料やバケツを手に持って Probe を右クリックすると、見本になります" : "数は、出す割合です";
        text(g, Component.literal(help).withStyle(ChatFormatting.GRAY));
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
            g.drawString(font, font.plainSubstrByWidth(s.getString("Name"), 58), x, line + 4, 0x80C0FF, false);
        }
        small(g, "x", "remove", id, x + 63, mx, my);
        line += 18;
    }

    private void small(GuiGraphics g, String label, String action, String value, int x, int mx, int my) {
        draw(g, new Button(x, line + 2, 10, 12, action, value, true), label, mx, my);
    }

    private void button(GuiGraphics g, String label, String action, String value, boolean enabled, int mx, int my) {
        draw(g, new Button(getX() + PAD, line, WIDTH - PAD * 2, 14, action, value, enabled), label, mx, my);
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
        for (Button b : buttons) if (b.enabled && b.at(mx, my)) PacketDistributor.sendToServer(new CmNet.Act(screen.getMenu().containerId, b.action, b.value));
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
