package com.nishiyu.lunex.machine.client.compress;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.nishiyu.enderframelib.client.ClientWebManager;
import com.nishiyu.enderframelib.client.SessionContext;
import com.nishiyu.enderframelib.client.gui.AbstractEnderContainerScreen;
import com.nishiyu.lunex.common.block.AdvancedMachineBlockEntity;
import com.nishiyu.lunex.machine.client.compress.AdvancedMachinePage.App;
import com.nishiyu.lunex.machine.compress.AdvancedMachineMenu;
import com.nishiyu.lunex.machine.compress.CompressStates;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.packet.c2s.CompressC2SPackets.CompressActionC2SPacket;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * アドバンスドマシンの OS の画面。頁は {@link AdvancedMachinePage}。机の後ろには、圧縮した機械そのものを描く。
 * 内容は {@link CompressStates} が送ってくる物だけを見せ、押したことはサーバーへ送るだけで、ここでは何も決めない。
 */
final class AdvancedMachineScreen extends AbstractEnderContainerScreen<AdvancedMachineMenu> {

    private static final int BAR = 34, TASK = 44, ICONS = 104;

    private static final class Window {
        int x, y, w, h, z;
        boolean open;
    }

    private final Map<App, Window> windows = new EnumMap<>(App.class);
    private final AdvancedMachinePage page;
    /** 入力欄に、今入っている文字。 */
    private final Map<String, String> inputs = new HashMap<>(Map.of("runs", "10"));
    private final List<String> typed = new ArrayList<>();
    private int back, top;
    private boolean placed;

    private @Nullable App dragged;
    private double grabX, grabY;

    private @Nullable CompoundTag shown;
    private List<String> log = List.of();
    private String clock = "";

    AdvancedMachineScreen(AdvancedMachineMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, "lunex_advanced_machine_" + UUID.randomUUID());
        viewportMarginRatio = 1;
        page = new AdvancedMachinePage(id -> {
            SessionContext s = ClientWebManager.getSession(sessionId);
            return s == null ? null : s.element(id);
        });
        for (App a : App.values()) windows.put(a, new Window());
        open(App.MACHINE);
    }

    @Override
    protected String buildInitialHtml() {
        return AdvancedMachinePage.html();
    }

    /** 頁を触る。論理のスレッドで、頼んだ順に動く。 */
    private void page(Consumer<AdvancedMachinePage> action) {
        SessionContext s = ClientWebManager.getSession(sessionId);
        if (s != null) s.post(() -> action.accept(page));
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

    private void act(String action, String value) {
        PacketDistributor.sendToServer(new CompressActionC2SPacket(menu.containerId, Target.ADVANCED, action, value));
    }

    @Override
    protected void registerWebActions() {
        onActionPrefix("app:", id -> press(App.valueOf(id)));
        onActionPrefix("close:", id -> {
            windows.get(App.valueOf(id)).open = false;
            windows();
        });
        onActionPrefix("act:", s -> act(s.substring(0, s.indexOf(':')), s.substring(s.indexOf(':') + 1)));
        onAction("toggle", () -> act(shown != null && shown.getBoolean("On") ? "off" : "on", ""));
        onAction("runs", () -> act("run", inputs.get("runs")));
        onAction("name", () -> submit("s-name"));
        onAction("new", () -> submit("p-new"));
        onActionPrefix("limit:", s -> submit("limit" + s.substring(0, s.indexOf(' '))));
    }

    @Override
    protected void onWebInputChanged(String id, String text) {
        inputs.put(id, text);
    }

    @Override
    protected void onWebInputSubmitted(String id, String text) {
        inputs.put(id, text);
        submit(id);
    }

    /** 欄で Enter を押したか、横のボタンを押したとき。 */
    private void submit(String id) {
        String text = inputs.getOrDefault(id, "").strip();
        if (text.isEmpty()) return;
        switch (id) {
            case "runs" -> act("run", text);
            case "s-name" -> act("name", text);
            case "p-new" -> {
                act("edit", text);
                clear(id);
            }
            case "t-in" -> {
                if (typed.isEmpty() || !typed.getLast().equals(text)) typed.add(text);
                back = typed.size();
                act("line", text);
                clear(id);
            }
            default -> {
                if (id.startsWith("limit") && shown != null) act("limit", shown.getList("Slots", 10).getCompound(Integer.parseInt(id.substring(5))).getInt("Slot") + " " + text);
            }
        }
    }

    private void clear(String id) {
        inputs.remove(id);
        page(p -> p.clearInput(id));
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_F5) return true; // 頁を読み直すと、窓と打った文字が消える
        if ((key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) && front() == App.TERMINAL && !typed.isEmpty()) {
            back = Math.clamp(back + (key == GLFW.GLFW_KEY_UP ? -1 : 1), 0, typed.size());
            String line = back < typed.size() ? typed.get(back) : "";
            inputs.put("t-in", line);
            page(p -> {
                p.clearInput("t-in");
                p.input("t-in", line);
                p.focus("t-in");
            });
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    // ==========================================
    // 見せる
    // ==========================================

    @Override
    protected void containerTick() {
        super.containerTick();
        CompoundTag now = CompressStates.shown(menu.containerId);
        if (now != null && now != shown) {
            shown = now;
            page(p -> p.update(now));
        }
        AdvancedMachineBlockEntity be = machine();
        if (be == null || minecraft == null || minecraft.level == null) return;
        List<String> lines = List.copyOf(be.getCore().clientTerminalLog);
        if (!lines.equals(log)) {
            log = lines;
            page(p -> p.log(lines));
        }
        long time = minecraft.level.getDayTime() + 6000;
        String text = String.format(Locale.ROOT, "%02d:%02d", time / 1000 % 24, time % 1000 * 60 / 1000);
        if (!text.equals(clock)) {
            clock = text;
            page(p -> p.clock(text));
        }
    }

    private @Nullable AdvancedMachineBlockEntity machine() {
        return minecraft != null && minecraft.level != null && minecraft.level.getBlockEntity(menu.blockPos) instanceof AdvancedMachineBlockEntity be ? be : null;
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
