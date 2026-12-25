package com.nishiyu.lunex.machine.client.compress;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.nishiyu.lunex.common.block.AdvancedMachineBlockEntity;
import com.nishiyu.lunex.machine.client.compress.AdvancedMachinePage.App;
import com.nishiyu.lunex.machine.client.os.OsScreen;
import com.nishiyu.lunex.machine.compress.AdvancedMachineMenu;
import com.nishiyu.lunex.network.ClientOperations.Target;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * アドバンスドマシンの OS の画面。頁は {@link AdvancedMachinePage}。机の後ろには、圧縮した機械そのものを描く。
 * 端末・プログラム・設定は {@link OsScreen}。
 */
final class AdvancedMachineScreen extends OsScreen<AdvancedMachineMenu, AdvancedMachinePage> {

    private static final int BAR = 34, TASK = 44, ICONS = 104;

    private static final class Window {
        int x, y, w, h, z;
        boolean open;
    }

    private final Map<App, Window> windows = new EnumMap<>(App.class);
    private int top;
    private boolean placed;

    private @Nullable App dragged;
    private double grabX, grabY;

    AdvancedMachineScreen(AdvancedMachineMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, AdvancedMachinePage::new);
        inputs.put("runs", "10");
        for (App a : App.values()) windows.put(a, new Window());
        open(App.MACHINE);
    }

    @Override
    protected String buildInitialHtml() {
        return AdvancedMachinePage.html();
    }

    @Override
    protected void init() {
        super.init();
        if (!placed) arrange();
        else for (Window w : windows.values()) keep(w);
        windows();
    }

    // ==========================================
    // 窓
    // ==========================================

    private void arrange() {
        placed = true;
        int room = virtualWidth - ICONS, tall = virtualHeight - TASK;
        for (App a : App.values()) {
            Window w = windows.get(a);
            w.w = Math.min(room - 10, switch (a) {
                case MACHINE -> 960;
                case TERMINAL -> 720;
                case FILES -> 620;
                case SETTINGS -> 560;
            });
            w.h = Math.min(tall - 16, switch (a) {
                case MACHINE -> 600;
                case TERMINAL -> 420;
                case FILES -> 420;
                case SETTINGS -> 330;
            });
            int step = a.ordinal() * 28;
            w.x = ICONS + Math.min(step, Math.max(0, room - w.w - 8));
            w.y = 8 + Math.min(step, Math.max(0, tall - w.h - 16));
        }
    }

    /** 題の棒が、画面の外へ出ないようにする。 */
    private void keep(Window w) {
        w.x = Math.clamp(w.x, 80 - w.w, Math.max(80 - w.w, virtualWidth - 80));
        w.y = Math.clamp(w.y, 0, Math.max(0, virtualHeight - TASK - BAR));
    }

    private void windows() {
        App front = front();
        windows.forEach((a, w) -> {
            boolean open = w.open, first = a == front;
            int x = w.x, y = w.y, wide = w.w, high = w.h, z = w.z;
            page(p -> p.window(a, open, first, z, x, y, wide, high));
        });
    }

    private @Nullable App front() {
        App best = null;
        for (App a : App.values()) if (windows.get(a).open && (best == null || windows.get(a).z > windows.get(best).z)) best = a;
        return best;
    }

    private void open(App a) {
        windows.get(a).open = true;
        windows.get(a).z = ++top;
    }

    /** 絵や棒を押したとき。いちばん前の窓なら、しまう。 */
    private void press(App a) {
        if (front() == a) windows.get(a).open = false;
        else open(a);
        windows();
        if (a == App.TERMINAL && windows.get(a).open) page(p -> p.focus("t-in"));
    }

    private @Nullable App at(double x, double y) {
        App best = null;
        for (App a : App.values()) {
            Window w = windows.get(a);
            if (w.open && x >= w.x && y >= w.y && x < w.x + w.w && y < w.y + w.h && (best == null || w.z > windows.get(best).z)) best = a;
        }
        return y >= virtualHeight - TASK ? null : best;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        double x = toWebX(mouseX), y = toWebY(mouseY);
        App a = at(x, y);
        dragged = null;
        if (a != null) {
            Window w = windows.get(a);
            if (a != front()) {
                open(a);
                windows();
            }
            if (button == 0 && y < w.y + BAR && x < w.x + w.w - 44) {
                dragged = a;
                grabX = x - w.x;
                grabY = y - w.y;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragged == null) return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        App a = dragged;
        Window w = windows.get(a);
        w.x = (int) Math.round(toWebX(mouseX) - grabX);
        w.y = (int) Math.round(toWebY(mouseY) - grabY);
        keep(w);
        int x = w.x, y = w.y;
        page(p -> p.place(a, x, y));
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        dragged = null;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    // ==========================================
    // 操作
    // ==========================================

    @Override
    protected boolean inTerminal() {
        return front() == App.TERMINAL;
    }

    @Override
    protected List<String> commands() {
        return List.of("/help", "/clear", "/wipe", "/edit", "/private", "/exit");
    }

    @Override
    protected Screen again() {
        return new AdvancedMachineScreen(menu, inventory, title);
    }

    private void act(String action, String value) {
        act(Target.ADVANCED, action, value);
    }

    @Override
    protected void registerWebActions() {
        super.registerWebActions();
        onActionPrefix("app:", id -> press(App.valueOf(id)));
        onActionPrefix("close:", id -> {
            windows.get(App.valueOf(id)).open = false;
            windows();
        });
        onActionPrefix("act:", s -> act(s.substring(0, s.indexOf(':')), s.substring(s.indexOf(':') + 1)));
        onAction("toggle", () -> act(shown != null && shown.getBoolean("On") ? "off" : "on", ""));
        onAction("runs", () -> act("run", inputs.get("runs")));
        onActionPrefix("limit:", s -> submit("limit" + s.substring(0, s.indexOf(' '))));
    }

    @Override
    protected boolean submit(String id) {
        if (super.submit(id)) return true;
        String text = inputs.getOrDefault(id, "").strip();
        if (text.isEmpty()) return true;
        if (id.equals("runs")) act("run", text);
        else if (id.startsWith("limit") && shown != null) act("limit", shown.getList("Slots", 10).getCompound(Integer.parseInt(id.substring(5))).getInt("Slot") + " " + text);
        return true;
    }

    // ==========================================
    // 見せる
    // ==========================================

    private @Nullable AdvancedMachineBlockEntity machine() {
        return computer() instanceof AdvancedMachineBlockEntity be ? be : null;
    }

    /** 机の後ろに、圧縮した機械をゆっくり回して描く。 */
    @Override
    protected void renderBg(GuiGraphics g, float partial, int mouseX, int mouseY) {
        g.fillGradient(0, 0, width, height, 0xFF0C1626, 0xFF1B3047);
        AdvancedMachineBlockEntity be = machine();
        MiniMesh mesh = be == null ? null : MiniMesh.of(be.engine().look());
        if (mesh != null) {
            g.flush();
            float size = Math.min(width, height) * 0.5f;
            PoseStack pose = g.pose();
            pose.pushPose();
            pose.translate(width * 0.56f, height * 0.5f, 100);
            pose.scale(size, -size, size * 0.2f); // 奥行きは、画面の手前と奥の面にかからないように縮める
            pose.mulPose(Axis.XP.rotationDegrees(28));
            pose.mulPose(Axis.YP.rotationDegrees(Util.getMillis() % 36000 / 100f));
            pose.translate(-0.5f, -0.5f, -0.5f);
            mesh.draw(pose, 1);
            pose.popPose();
            RenderSystem.clear(256, Minecraft.ON_OSX); // この後に描く窓が、機械の後ろに隠れないように
        }
        super.renderBg(g, partial, mouseX, mouseY);
    }
}
