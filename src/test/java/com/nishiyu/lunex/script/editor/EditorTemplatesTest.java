package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.types.Declarations;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ブラウザのエディタのひな形（PL-6c）。コンピューターのページのひな形（{@code web/js/templates.js}）は Lunex Script で、機能・権限のない
 * コンピューターの宣言で診断 0 件・正規形であること。ホストごとの既定のひな形（{@link ScriptEditorService#template}）も同じ。
 */
class EditorTemplatesTest {

    private static final ScriptLedger LEDGER = ScriptLedger.fromRegistries();
    private static final Pattern CODE = Pattern.compile("code:\\s*`([^`]*)`");

    private static List<String> webTemplates() throws IOException {
        String js;
        try (var in = EditorTemplatesTest.class.getResourceAsStream("/web/js/templates.js")) {
            assertNotNull(in, "web/js/templates.js");
            js = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        List<String> out = new ArrayList<>();
        Matcher m = CODE.matcher(js);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    private static void assertClean(String text, Declarations decls) {
        LunexScript.Analysis a = LunexScript.analyze(Source.of(text), decls);
        List<String> found = new ArrayList<>();
        for (Diagnostic d : a.diagnostics()) found.add(d.code().id() + " " + d.message(java.util.Locale.JAPANESE));
        assertEquals(List.of(), found, text);
        assertEquals(text, LunexScript.format(Source.of(text)), "正規形");
    }

    @Test
    void webTemplatesAreLunexScriptForAMachineWithoutFeatures() throws IOException {
        List<String> templates = webTemplates();
        assertTrue(templates.size() >= 3, "ひな形が読めない: " + templates.size());
        Declarations decls = LEDGER.declarations(new ScriptLedger.Context(HostKind.COMPUTER, java.util.Set.of(), java.util.Set.of()));
        for (String t : templates) {
            assertFalse(t.contains("${") || t.contains("\\"), "試験が文字のまま読めない書き方: " + t);
            assertClean(t, decls);
        }
    }

    @Test
    void hostTemplatesCheckAgainstTheirHosts() {
        for (HostKind host : HostKind.values()) {
            assertClean(ScriptEditorService.template(host), LEDGER.declarations(new ScriptLedger.Context(host, java.util.Set.of(), java.util.Set.of())));
        }
    }
}
