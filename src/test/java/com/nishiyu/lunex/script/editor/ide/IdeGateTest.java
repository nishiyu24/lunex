package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.script.editor.EditorController;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModInfo;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** ゲーム内 IDE の構成の決まり（PI-1。DESIGN_PLAN.md B §8.8）。 */
class IdeGateTest {

    /** 頁と編集の層は、ゲームの画面なしで試せる（Minecraft の描画・入力・画面に触らない）。 */
    @Test
    void onlyTheScreenTouchesTheClient() throws IOException {
        for (Class<?> c : List.of(IdePage.class, CodeEditor.class, CodeEdits.class, Highlighter.class, IdeUi.class, BlockSurface.class, BlockHtml.class, IdeText.class, IdeTarget.class, EditorController.class)) {
            try (InputStream in = c.getResourceAsStream(c.getSimpleName() + ".class")) {
                String constants = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
                for (String banned : List.of("net/minecraft/client/", "com/nishiyu/enderframelib/", "io/github/bulixengine/common/", "io/github/bulixengine/core/")) {
                    assertFalse(constants.contains(banned), c.getSimpleName() + " が " + banned + " を使っている");
                }
            }
        }
    }

    /** Enderframe がなければ起動させない（両側）。片側だけにあると、つないだ後で壊れる。 */
    @Test
    void enderframeIsRequiredOnBothSides() {
        var dependency = ModList.get().getModContainerById("lunex").orElseThrow().getModInfo().getDependencies().stream()
                .filter(d -> d.getModId().equals("enderframelib")).findFirst().orElseThrow();
        assertEquals(IModInfo.DependencyType.REQUIRED, dependency.getType());
        assertEquals(IModInfo.DependencySide.BOTH, dependency.getSide());
        var loaded = ModList.get().getModContainerById("enderframelib").orElseThrow().getModInfo().getVersion();
        assertTrue(dependency.getVersionRange().containsVersion(loaded), loaded + " が " + dependency.getVersionRange() + " の外");
    }

    /** 頁の id は、Java が使うものがすべてあり、重ならない。スクリプトも外への参照もない。 */
    @Test
    void thePageHasEveryPartOnce() {
        String html = IdePage.html();
        Matcher m = Pattern.compile("\\sid=\"([^\"]+)\"").matcher(html);
        java.util.Set<String> ids = new java.util.HashSet<>();
        while (m.find()) assertTrue(ids.add(m.group(1)), "重なる id: " + m.group(1));
        assertTrue(ids.containsAll(List.of("save", "undo", "redo", "browser", "mode-text", "mode-both", "mode-blocks", "surface", "palette", "delete", "close", "files", "places", "code", "gutter", "scroll", "problems", "message", "caret")), ids.toString());
        assertFalse(html.contains("<script") || html.contains("http://") || html.contains("https://"));
    }
}
