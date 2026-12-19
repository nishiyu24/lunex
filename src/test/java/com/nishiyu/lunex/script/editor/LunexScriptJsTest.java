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
 * ブラウザ側の文書の状態（{@code web/js/lunex-script.js}・PL-4）とブロック表示の状態（{@code lunex-blocks-model.js}・PL-5）を Node で試す。
 * 中身は {@code src/test/js/lunex_script_check.mjs}。Node がなければ飛ばす（CI に Node がない環境のため）。
 * ブロックの試験には、Java（{@link ScriptEditorService}）が実際に返す解析とパレットを渡す（Java とブラウザで形がずれないように）。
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
            ProcessBuilder pb = new ProcessBuilder("node", script.toString()).directory(root.toFile()).redirectErrorStream(true);
            pb.environment().put("LUNEX_BLOCKS_FIXTURE", blocksFixture().toString());
            p = pb.start();
        } catch (IOException e) {
            Assumptions.abort("node が見つからない: " + e.getMessage());
            return;
        }
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(60, TimeUnit.SECONDS), "node が終わらない");
        assertEquals(0, p.exitValue(), out);
        assertTrue(out.contains("passed"), out);
    }

    /** 試験の文字を Java で解析した応答と、マシンのパレット。 */
    private static Path blocksFixture() throws IOException {
        com.nishiyu.lunex.script.ScriptLedger ledger = com.nishiyu.lunex.script.ScriptLedger.fromRegistries();
        ScriptEditorServiceTest.MemoryStore store = new ScriptEditorServiceTest.MemoryStore();
        ScriptEditorService service = new ScriptEditorService(() -> ledger, store);
        EditorSession s = new EditorSession(EditorSession.Kind.MACHINE, "ws", "");
        com.google.gson.JsonObject open = new com.google.gson.JsonObject();
        open.addProperty("action", "script_open");
        open.addProperty("docId", "ws/a.cs");
        service.handle(s, open);
        com.google.gson.JsonObject analyze = new com.google.gson.JsonObject();
        analyze.addProperty("action", "script_analyze");
        analyze.addProperty("docId", "ws/a.cs");
        analyze.addProperty("version", 1);
        analyze.addProperty("text", "public class Program : MachineScript {\n    public override void Main() {\n        int total = 0;\n"
                + "        for (int i = 0; i < 3; i++) {\n            total += i;\n        }\n        Console.WriteLine(total + undefinedName);\n    }\n}\n");
        analyze.addProperty("blocks", true);
        com.google.gson.JsonObject catalog = new com.google.gson.JsonObject();
        catalog.addProperty("action", "script_catalog");
        com.google.gson.JsonObject fixture = new com.google.gson.JsonObject();
        fixture.add("analyzed", service.handle(s, analyze));
        fixture.add("catalog", service.handle(s, catalog));
        Path file = Path.of("build", "tmp", "lunex-blocks-fixture.json").toAbsolutePath(); // 手で描画を確かめるときにも使う
        Files.createDirectories(file.getParent());
        Files.writeString(file, fixture.toString(), StandardCharsets.UTF_8);
        return file;
    }
}
