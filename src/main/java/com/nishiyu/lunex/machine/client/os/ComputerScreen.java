package com.nishiyu.lunex.machine.client.os;

import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.common.block.PrinterBlockEntity;
import com.nishiyu.lunex.machine.client.os.ComputerPage.Tab;
import com.nishiyu.lunex.machine.os.ComputerMenu;
import com.nishiyu.lunex.network.ClientOperations.Target;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;
import java.util.List;

/**
 * コンピューターの OS の画面（DESIGN_PLAN.md C7）。頁は {@link ComputerPage}。モニター 1 台分だけを使い、まわりのワールドは、暗くもぼかしもしない。
 */
public final class ComputerScreen extends OsScreen<ComputerMenu, ComputerPage> {

    private Tab tab;
    private boolean exportable;

    public ComputerScreen(ComputerMenu menu, Inventory inventory, Component title) {
        this(menu, inventory, title, Tab.TERMINAL);
    }

    private ComputerScreen(ComputerMenu menu, Inventory inventory, Component title, Tab tab) {
        super(menu, inventory, title, ComputerPage::new);
        this.tab = tab;
    }

    @Override
    protected String buildInitialHtml() {
        return ComputerPage.html();
    }

    @Override
    protected void init() {
        super.init();
        show();
    }

    private void show() {
        Tab now = tab;
        page(p -> p.tab(now));
        if (now == Tab.TERMINAL) page(p -> p.focus("t-in"));
    }

    @Override
    protected boolean inTerminal() {
        return tab == Tab.TERMINAL;
    }

    @Override
    protected List<String> commands() {
        return List.of("/help", "/clear", "/wipe", "/edit", "/private", "/frame", "/trial", "/compress", "/undo", "/assemble", "/tidy", "/export", "/exit");
    }

    @Override
    protected Screen again() {
        return new ComputerScreen(menu, inventory, title, tab);
    }

    @Override
    protected void registerWebActions() {
        super.registerWebActions();
        onActionPrefix("tab:", s -> {
            tab = Tab.valueOf(s);
            // 開くと枠が出る。閉じても残し、しまうのはタブの中のスイッチだけ
            if (tab == Tab.SIMULATION && (shown == null || shown.getBoolean("Simulation") && !shown.getBoolean("Shown"))) act(Target.COMPRESS, "show", "");
            show();
        });
        onAction("close", this::onClose);
        onActionPrefix("sim:", s -> act(Target.COMPRESS, s, ""));
        onActionPrefix("port:", s -> act(Target.PORT, s.substring(0, s.indexOf(':')), s.substring(s.indexOf(':') + 1)));
        onAction("compress", () -> {
            if (inputs.containsKey("c-name")) act(Target.COMPRESS, "name", inputs.get("c-name"));
            act(Target.COMPRESS, "compress", "");
        });
    }

    @Override
    protected boolean submit(String id) {
        if (!id.equals("c-name")) return super.submit(id);
        act(Target.COMPRESS, "name", inputs.getOrDefault(id, ""));
        return true;
    }

    /** 端末では、欄の外を押しても、続けて打てる。 */
    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        boolean used = super.mouseReleased(mouseX, mouseY, button);
        if (inTerminal()) page(p -> p.focusUnlessEditing("t-in"));
        return used;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE && inTerminal()) { // 端末はいつも欄を編集しているので、1 度で閉じる
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        boolean can = canExport();
        if (can == exportable) return;
        exportable = can;
        page(p -> p.exportable(can));
    }

    /** 材料の入ったプリンターが、隣にあるか。 */
    private boolean canExport() {
        ComputerBlockEntity be = computer();
        if (be == null || be.getLevel() == null) return false;
        return Arrays.stream(Direction.values()).anyMatch(d -> be.getLevel().getBlockEntity(be.getBlockPos().relative(d)) instanceof PrinterBlockEntity p && p.itemHandler.getStackInSlot(3).isEmpty()
                && count(p, Items.IRON_INGOT) >= 2 && count(p, Items.REDSTONE) >= 5 && count(p, Items.GOLD_INGOT) >= 1);
    }

    private static int count(PrinterBlockEntity printer, net.minecraft.world.item.Item item) {
        int n = 0;
        for (int i = 0; i < 3; i++) {
            ItemStack s = printer.itemHandler.getStackInSlot(i);
            if (s.is(item)) n += s.getCount();
        }
        return n;
    }

    /** まわりを暗くしない。 */
    @Override
    public void renderTransparentBackground(GuiGraphics g) {
    }
}
