package com.nishiyu.lunex.machine.client.os;

import com.nishiyu.enderframelib.client.ClientWebManager;
import com.nishiyu.enderframelib.client.SessionContext;
import com.nishiyu.enderframelib.client.gui.AbstractEnderContainerScreen;
import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.machine.compress.CompressText;
import com.nishiyu.lunex.machine.os.ComputerMenu;
import com.nishiyu.lunex.machine.os.OsStates;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.packet.c2s.OsC2SPackets.OsActionC2SPacket;
import com.nishiyu.lunex.script.editor.ide.IdeScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * OS の画面の、共通の部分: 頁とのやり取り・端末・プログラム・設定。内容は {@link OsStates} が送ってくる物だけを見せ、押したことはサーバーへ送るだけで、
 * ここでは何も決めない。
 */
public abstract class OsScreen<M extends ComputerMenu, P extends OsPage> extends AbstractEnderContainerScreen<M> implements IdeScreen.Opener {

    protected final Inventory inventory;
    private final P page;
    private final OsTerminal terminal;
    /** 入力欄に、今入っている文字。 */
    protected final Map<String, String> inputs = new HashMap<>();
    protected @Nullable CompoundTag shown;
    private List<String> log = List.of();
    private String clock = "";
    private boolean closed;

    protected OsScreen(M menu, Inventory inventory, Component title, Function<Function<String, io.github.bulixengine.web.Element>, P> page) {
        super(menu, inventory, title, "lunex_os_" + UUID.randomUUID());
        this.inventory = inventory;
        this.viewportMarginRatio = 1;
        this.page = page.apply(id -> {
            SessionContext s = ClientWebManager.getSession(sessionId);
            return s == null ? null : s.element(id);
        });
        this.terminal = new OsTerminal(commands());
    }

    /** 頁を触る。論理のスレッドで、頼んだ順に動く。 */
    protected final void page(Consumer<P> action) {
        SessionContext s = ClientWebManager.getSession(sessionId);
        if (s != null) s.post(() -> action.accept(page));
    }

    protected final @Nullable ComputerBlockEntity computer() {
        return minecraft != null && minecraft.level != null && minecraft.level.getBlockEntity(menu.blockPos) instanceof ComputerBlockEntity be ? be : null;
    }

    /** 端末が、いちばん前に出ているか。 */
    protected abstract boolean inTerminal();

    /** 端末で使える命令（補う候補）。 */
    protected abstract List<String> commands();

    // ==========================================
    // 操作
    // ==========================================

    protected final void act(Target target, String action, String value) {
        PacketDistributor.sendToServer(new OsActionC2SPacket(menu.containerId, target, action, value));
    }

    @Override
    protected void registerWebActions() {
        onActionPrefix("os:", s -> act(Target.OS, s.substring(0, s.indexOf(':')), s.substring(s.indexOf(':') + 1)));
        onActionPrefix("command:", this::run);
        onAction("name", () -> submit("s-name"));
        onAction("new", () -> submit("p-new"));
        onAction("enter", () -> submit("t-in"));
        onAction("export", () -> submit("t-export"));
        onAction("focus", () -> page(p -> p.focus("t-in")));
        onAction("copy", () -> {
            if (minecraft != null) minecraft.keyboardHandler.setClipboard(String.join("\n", log.stream().map(CompressText::readLine).map(l -> l.replaceAll("§.", "")).toList()));
        });
    }

    @Override
    protected void onWebInputChanged(String id, String text) {
        inputs.put(id, text);
        if (id.equals("t-in")) hint(text);
    }

    @Override
    protected void onWebInputSubmitted(String id, String text) {
        inputs.put(id, text);
        submit(id);
    }

    /** 欄で Enter を押したか、横のボタンを押したとき。 @return ここで済んだか */
    protected boolean submit(String id) {
        String text = inputs.getOrDefault(id, "");
        switch (id) {
            case "t-in" -> {
                String line = terminal.enter(text);
                if (line == null) return true;
                run(line);
                type("");
                page(p -> p.more(List.of()));
            }
            case "s-name" -> act(Target.OS, "name", text.strip());
            case "p-new" -> {
                if (text.isBlank()) return true;
                act(Target.OS, "edit", text.strip());
                clear(id);
            }
            case "t-export" -> {
                if (text.isBlank()) return true;
                run("/export " + text.strip());
                clear(id);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void run(String line) {
        if (line.strip().equalsIgnoreCase("/wipe")) terminal.forget();
        act(Target.OS, "line", line);
    }

    protected final void clear(String id) {
        inputs.remove(id);
        page(p -> p.clearInput(id));
    }

    /** 端末の欄の文字を替える。 */
    private void type(String text) {
        inputs.put("t-in", text);
        hint(text);
        page(p -> {
            p.set("t-in", text);
            p.focus("t-in");
        });
    }

    private void hint(String text) {
        ComputerBlockEntity be = computer();
        String candidate = terminal.suggest(text, be == null || be.getCore() == null ? List.of() : be.getCore().clientSuggestions);
        page(p -> p.hint(candidate));
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_F5) return true; // 頁を読み直すと、打った文字が消える
        if (!inTerminal() || inputs.getOrDefault("t-export", "").length() > 0) return super.keyPressed(key, scan, modifiers);
        String text = inputs.getOrDefault("t-in", "");
        switch (key) {
            case GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN -> {
                String line = terminal.recall(key == GLFW.GLFW_KEY_UP);
                if (line == null) return true;
                type(line);
                more();
                return true;
            }
            case GLFW.GLFW_KEY_TAB -> {
                type(terminal.complete(text));
                return true;
            }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                if (!hasShiftDown()) return super.keyPressed(key, scan, modifiers);
                terminal.more(text);
                type("");
                more();
                return true;
            }
            default -> {
                return super.keyPressed(key, scan, modifiers);
            }
        }
    }

    private void more() {
        List<String> lines = terminal.pending();
        page(p -> p.more(lines));
    }

    // ==========================================
    // 見せる
    // ==========================================

    @Override
    protected void containerTick() {
        super.containerTick();
        CompoundTag now = OsStates.shown(menu.containerId);
        if (now != null && now != shown) {
            shown = now;
            page(p -> p.update(now));
        }
        ComputerBlockEntity be = computer();
        if (be == null || be.getCore() == null || minecraft == null || minecraft.level == null) return;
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

    // ==========================================
    // 閉じる
    // ==========================================

    /** エディタを開いている間も、メニューは開いたままにする。閉じたら、同じ所へ戻る。 */
    @Override
    public @Nullable Screen back() {
        return inventory.player.containerMenu == menu ? again() : null;
    }

    /** 同じメニューの、新しい画面。頁は、画面が替わったときに片付けてある。 */
    protected abstract Screen again();

    @Override
    public void onClose() {
        closed = true;
        super.onClose();
    }

    /** 閉じずに別の画面へ替わったとき（エディタなど）も、頁を片付ける。 */
    @Override
    public void removed() {
        if (!closed) uiSupport.closeScreen(true);
        closed = true;
        super.removed();
    }
}
