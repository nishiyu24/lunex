package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.enderframelib.client.gui.AbstractEnderScreen;
import com.nishiyu.lunex.common.Config;
import com.nishiyu.lunex.common.client.ClientUtil;
import com.nishiyu.lunex.network.PacketProgramStore;
import com.nishiyu.lunex.network.web.LocalWebSocketServer;
import com.nishiyu.lunex.network.web.VmKind;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.editor.EditorController;
import com.nishiyu.lunex.script.editor.EditorDrafts;
import com.nishiyu.lunex.script.editor.EditorEngine;
import com.nishiyu.lunex.script.editor.EditorSession;
import com.nishiyu.lunex.script.editor.ScriptEditorService;
import com.nishiyu.lunex.script.lang.edit.RootLayout;
import io.github.bulixengine.web.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * ゲーム内 IDE の画面（PI-1。DESIGN_PLAN.md B §8.8）: Enderframe の画面に {@link IdePage} を載せる。クライアントだけで使う。
 *
 * <p>{@link IdePage} は View の論理のスレッドで動く。Minecraft に触る処理は {@link Minecraft#execute} へ渡す。
 */
public final class IdeScreen extends AbstractEnderScreen {

    /** 解析と、画面を閉じた後の処理。 */
    private static final Executor WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "lunex-ide");
        t.setDaemon(true);
        return t;
    });
    private static final EditorEngine ENGINE = new EditorEngine(ScriptLedger::fromRegistries);
    /** 保存していない下書き（ゲームを終えるまで残る）。 */
    private static final EditorDrafts DRAFTS = new EditorDrafts();
    private static final PacketProgramStore STORE = new PacketProgramStore();

    /** 見せ方（文字・ブロック、言葉・コード）。論理のスレッドだけが触る。 */
    private static final IdePage.Prefs PREFS = new IdePage.Prefs();

    /** エディタを開いた画面。閉じると、そこへ戻る。 */
    public interface Opener {
        /** 戻る画面。もう戻れなければ {@code null}。 */
        @Nullable Screen back();
    }

    /** 広げていないときの大きさ（画面に対する割合）と、小さい画面でも保つ大きさ（CSS px）。コンピューターの OS のモニターと同じ。 */
    private static final float NARROW = 0.66f;
    private static final int MIN_WIDTH = 680, MIN_HEIGHT = 400;

    private final IdeTarget target;
    private final @Nullable Opener opener;
    private boolean wide;
    private final String scope;
    private final Locale locale;
    private final IdeUi ui = new IdeUi(task -> onView(w -> task.run()), WORKER);
    private boolean stopped;
    /** 論理のスレッドだけが操作する（{@link IdePage#wantsEscape} だけは、ほかからも読む）。 */
    private volatile IdePage page;

    private IdeScreen(IdeTarget target, @Nullable Opener opener, String scope, Locale locale) {
        super(Component.literal(IdeText.TITLE.get(locale)), "lunex_ide_" + UUID.randomUUID(), 0, 0);
        this.target = target;
        this.opener = opener;
        this.wide = target.kind() == EditorSession.Kind.ENTITY; // コンピューターでは、広げるのは利用者が押したときだけ
        this.scope = scope;
        this.locale = locale;
    }

    /** 開く（クライアントのスレッドから）。戻れる画面から開いたときは、そのメニューを開いたままにする。ほかの入れ物の画面は閉じる。 */
    public static void open(IdeTarget target) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Opener opener = mc.screen instanceof Opener o ? o : null;
        if (opener == null && mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
        mc.setScreen(new IdeScreen(target, opener, scope(mc), mc.options.languageCode.startsWith("ja") ? Locale.JAPANESE : Locale.ENGLISH));
    }

    /** つないでいる先（下書きを分ける）。 */
    private static String scope(Minecraft mc) {
        if (mc.getSingleplayerServer() != null) return "world:" + mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        return "server:" + (mc.getCurrentServer() == null ? "" : mc.getCurrentServer().ip);
    }

    @Override
    protected String buildInitialHtml() {
        return IdePage.html();
    }

    @Override
    protected void init() {
        super.init();
        onView(w -> ui.now(() -> attach(w)));
    }

    private void attach(Window window) {
        if (page != null) return; // 大きさが変わったときも init が呼ばれる
        EditorController editor = new EditorController(new EditorController.Services(ENGINE, STORE, DRAFTS, WORKER, ui, IdePage.timer(window, ui),
                RootLayout.ESTIMATE, ScriptEditorService.STORE_TIMEOUT_MS), target.session(), scope);
        page = new IdePage(window, ui, editor, target, new Shell(), PREFS, wide, locale);
        page.start();
    }

    private final class Shell implements IdePage.Shell {
        @Override
        public boolean openInBrowser(String workspace, String path) {
            if (!Config.ENABLE_WEB_SERVER.get()) return false;
            boolean entity = target.kind() == EditorSession.Kind.ENTITY;
            Minecraft.getInstance().execute(() -> {
                LocalWebSocketServer.setActiveVm(entity ? VmKind.ENTITY : VmKind.COMPUTER, target.vmId(), workspace, "", path,
                        new LocalWebSocketServer.Capabilities(target.features(), target.permissions()));
                ClientUtil.launchEditor(entity ? "entity.html" : "machine.html");
            });
            return true;
        }

        @Override
        public void copy(String text) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> mc.keyboardHandler.setClipboard(text));
        }

        @Override
        public void setWide(boolean on) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                wide = on;
                if (mc.screen == IdeScreen.this) resize(mc, width, height);
            });
        }

        @Override
        public void close() {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (mc.screen == IdeScreen.this) onClose();
            });
        }
    }

    /** 頁の大きさ。縦横の比は変えずに、広げていなければモニター 1 台分にする。 */
    @Override
    protected void updateViewportTransform() {
        super.updateViewportTransform();
        // 1 度目で、画面の全体が CSS px でいくつかが分かる
        float whole = guiScaleFactor <= 0 ? 1 : guiScaleFactor, w = width / whole, h = height / whole;
        float want = wide ? 1 : Math.clamp(Math.max(NARROW, Math.max(MIN_WIDTH / w, MIN_HEIGHT / h)), NARROW, 0.94f);
        if (Math.abs(want - viewportMarginRatio) < 0.001f) return;
        viewportMarginRatio = want;
        super.updateViewportTransform();
    }

    /** まわりのワールドを、暗くもぼかしもしない。 */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partial) {
    }

    /**
     * F5（頁の読み直し）は、書いている途中の画面を消すので使わない。文字の欄を編集している間の Esc は頁に届かないので、ブロックを運んでいる間と
     * 小さい窓が開いている間は、ここで受けてそれだけをやめる（PI-2）。
     */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_F5) return true;
        IdePage p = page;
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && p != null && p.wantsEscape()) {
            onView(w -> ui.now(p::escape));
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        stop();
        super.onClose();
        Screen back = opener == null ? null : opener.back();
        if (back != null) Minecraft.getInstance().setScreen(back);
    }

    /** 閉じずに別の画面へ替わったとき（切断など）も、下書きを残してセッションを片付ける。 */
    @Override
    public void removed() {
        boolean replaced = !stopped;
        stop();
        if (replaced) uiSupport.closeScreen(true);
        super.removed();
    }

    private void stop() {
        if (stopped) return;
        stopped = true;
        ui.detach(() -> {
            if (page == null) return;
            boolean unsaved = page.hasUnsaved();
            page.stop();
            Minecraft mc = Minecraft.getInstance();
            if (unsaved) mc.execute(() -> {
                if (mc.player != null) mc.player.displayClientMessage(Component.literal(IdeText.DRAFTS_KEPT.get(locale)), true);
            });
        });
    }
}
