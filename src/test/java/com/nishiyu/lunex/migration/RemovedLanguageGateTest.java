package com.nishiyu.lunex.migration;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PL-7 のゲート: 旧スクリプト言語（LuaJ）の依存・コード・資産・文書が残っていないこと。
 * <ul>
 *   <li>LuaJ がクラスパスにも build.gradle にもない</li>
 *   <li>コード・試験・同梱資産・退避コード・文書・README・MOD の説明に、その言語の名前・拡張子・部品名が出てこない
 *       （このファイルだけは名前を書かないと調べられないので除く）</li>
 *   <li>ブラウザのエディタ（Monaco）にその言語の色分けを登録していない</li>
 * </ul>
 */
class RemovedLanguageGateTest {

    /** 名前（{@code Lua}・{@code LuaJ}・{@code LuaBinder} など）、小文字の名前、拡張子、定数名、依存名。 */
    private static final Pattern FORBIDDEN = Pattern.compile("Lua(?![a-z])|\\blua\\b|\\.lua\\b|LUA_|luaj");

    /** 調べるファイルとフォルダ（プロジェクトのルートから）。 */
    private static final List<String> SCANNED = List.of(
            "src/main/java", "src/main/resources", "src/main/templates", "src/generated/resources",
            "src/gametest", "src/test/java", "src/test/resources", "src/test/js", "src/enderframe-parked",
            "docs", "README.md", "build.gradle", "settings.gradle", "gradle.properties");

    /** 同梱した Monaco（minify 済みの外部のコード。base64 の字形などが名前に一致しうる）。登録だけを別に調べる。 */
    private static final Path VENDORED_EDITOR = Path.of("src", "main", "resources", "web", "vs");

    private static Path root() {
        return RegistrySnapshotTest.projectRoot();
    }

    private static boolean isText(String name) {
        for (String ext : List.of(".java", ".js", ".mjs", ".html", ".css", ".json", ".md", ".toml", ".txt", ".lx", ".mcmeta", ".gradle", ".properties")) {
            if (name.endsWith(ext)) return true;
        }
        return false;
    }

    @Test
    void luajIsNotOnTheClasspath() {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("org.luaj.vm2.Globals"));
    }

    @Test
    void buildDoesNotDependOnLuaj() throws IOException {
        String gradle = Files.readString(root().resolve("build.gradle"), StandardCharsets.UTF_8);
        assertFalse(gradle.contains("luaj"), "build.gradle に LuaJ の依存が残っている");
    }

    @Test
    void nothingMentionsTheRemovedLanguage() throws IOException {
        Path self = Path.of("src", "test", "java", "com", "nishiyu", "lunex", "migration", "RemovedLanguageGateTest.java");
        List<String> offenders = new ArrayList<>();
        for (String entry : SCANNED) {
            Path start = root().resolve(entry);
            if (!Files.exists(start)) continue;
            List<Path> files;
            try (Stream<Path> s = Files.walk(start)) {
                files = s.filter(Files::isRegularFile).toList();
            }
            for (Path p : files) {
                Path rel = root().relativize(p);
                if (rel.equals(self) || rel.startsWith(VENDORED_EDITOR)) continue;
                String name = p.getFileName().toString();
                if (name.toLowerCase().endsWith(".lua")) {
                    offenders.add(rel + "（ファイル）");
                    continue;
                }
                if (!isText(name)) continue;
                List<String> lines;
                try {
                    lines = Files.readAllLines(p, StandardCharsets.UTF_8);
                } catch (MalformedInputException e) {
                    continue;
                }
                for (int i = 0; i < lines.size(); i++) {
                    Matcher m = FORBIDDEN.matcher(lines.get(i));
                    if (m.find()) offenders.add(rel + ":" + (i + 1) + " " + m.group());
                }
            }
        }
        assertEquals(List.of(), offenders, "旧スクリプト言語の名前が残っている");
    }

    @Test
    void theBrowserEditorDoesNotRegisterTheLanguage() throws IOException {
        Path vs = root().resolve(VENDORED_EDITOR);
        try (Stream<Path> s = Files.walk(vs)) {
            assertEquals(List.of(), s.filter(p -> p.getFileName().toString().startsWith("lua-")).map(p -> root().relativize(p).toString()).toList(),
                    "Monaco の色分けのファイル");
        }
        String contribution = Files.readString(vs.resolve(Path.of("basic-languages", "monaco.contribution.js")), StandardCharsets.UTF_8);
        assertFalse(contribution.contains("id:\"lua\""), "Monaco の言語の登録");
    }
}
