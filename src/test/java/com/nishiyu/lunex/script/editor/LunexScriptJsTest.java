package com.nishiyu.lunex.script.editor;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ブラウザ側の文書の状態（{@code web/js/lunex-script.js}）を Node で試す（PL-4）。
 * 中身は {@code src/test/js/lunex_script_check.mjs}。Node がなければ飛ばす（CI に Node がない環境のため）。
 */
class LunexScriptJsTest {

    @Test
    void browserDocumentStateBehaves() throws Exception {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("settings.gradle"))) root = root.getParent();
        assertTrue(root != null, "プロジェクトのルート");
        Path script = root.resolve(Path.of("src", "test", "js", "lunex_script_check.mjs"));
        assertTrue(Files.exists(script), script.toAbsolutePath().toString());
        Process p;
        try {
            p = new ProcessBuilder("node", script.toString()).directory(root.toFile()).redirectErrorStream(true).start();
        } catch (IOException e) {
            Assumptions.abort("node が見つからない: " + e.getMessage());
            return;
        }
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(60, TimeUnit.SECONDS), "node が終わらない");
        assertEquals(0, p.exitValue(), out);
        assertTrue(out.contains("passed"), out);
    }
}
