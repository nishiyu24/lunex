package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.syntax.AstDump;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Parser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Lunex Script の試験の共通処理。 */
final class ScriptTestSupport {

    private ScriptTestSupport() {
    }

    static Path projectRoot() {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("settings.gradle"))) root = root.getParent();
        assertNotNull(root, "プロジェクトのルート");
        return root;
    }

    /** {@code docs/} の Markdown にある {@code ```csharp} の例。 */
    record DocExample(String file, int line, String code) {
        @Override
        public String toString() {
            return file + ":" + line;
        }
    }

    static List<DocExample> docExamples() throws IOException {
        List<DocExample> out = new ArrayList<>();
        Pattern fence = Pattern.compile("^```csharp\\R(.*?)^```", Pattern.MULTILINE | Pattern.DOTALL);
        try (Stream<Path> s = Files.list(projectRoot().resolve("docs"))) {
            for (Path p : s.filter(f -> f.toString().endsWith(".md")).sorted().toList()) {
                String text = Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
                Matcher m = fence.matcher(text);
                while (m.find()) {
                    int line = (int) text.substring(0, m.start()).chars().filter(c -> c == '\n').count() + 2;
                    out.add(new DocExample(p.getFileName().toString(), line, m.group(1)));
                }
            }
        }
        return out;
    }

    static Parser.Result parseClean(String src) {
        Parser.Result r = Parser.parse(src);
        assertEquals(List.of(), describe(r), "構文の診断: \n" + src);
        return r;
    }

    static List<String> describe(Parser.Result r) {
        return r.diagnostics().stream().map(d -> d.describe(r.source())).collect(Collectors.toList());
    }

    static List<String> codes(List<Diagnostic> diags) {
        return diags.stream().map(d -> d.code().id()).collect(Collectors.toList());
    }

    static String format(String src) {
        return Formatter.format(parseClean(src).program());
    }

    /**
     * 書式化の往復の性質を確かめて、正規形を返す。
     * <ul>
     *   <li>正規形をもう一度処理すると完全に一致する</li>
     *   <li>正規形から作った木と、それをもう一度書いて作った木が（位置を除いて）一致する</li>
     *   <li>元のソースとコメントの数・中身が変わらない</li>
     *   <li>元の木と正規形の木の評価順・構造が一致する（コメントの付け先は初回の正規化で変わりうるので除く）</li>
     * </ul>
     */
    static String assertRoundTrip(String src) {
        Parser.Result first = parseClean(src);
        String f1 = Formatter.format(first.program());
        Parser.Result second = Parser.parse(f1);
        assertEquals(List.of(), describe(second), "正規形の構文の診断:\n" + f1);
        String f2 = Formatter.format(second.program());
        assertEquals(f1, f2, "正規形がもう一度の書式化で変わった");
        Parser.Result third = Parser.parse(f2);
        assertEquals(AstDump.dump(second.program()), AstDump.dump(third.program()), "AST → 文字 → AST が一致しない");
        assertEquals(AstDump.dump(first.program(), false), AstDump.dump(second.program(), false), "初回の正規化で構造が変わった");
        List<String> before = first.comments().stream().map(c -> c.content()).toList();
        List<String> after = second.comments().stream().map(c -> c.content()).toList();
        assertEquals(before, after, "コメントが消えた・変わった");
        assertFalse(f1.contains("\r"), "改行は LF");
        return f1;
    }
}
