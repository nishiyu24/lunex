package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.bio.entity.grid.MobGridController;
import com.nishiyu.lunex.script.CSharpStubs;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.editor.ScriptEditorService;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lunex Script のプログラムが、そのまま C# として通ることを本物の C# コンパイラで確かめる（PC-3。DESIGN_PLAN の PC-5 を前倒し）。
 * API は宣言台帳から作った C# のクラス（{@link CSharpStubs}。{@code docs/csharp/LunexApi.cs}）で、文書の例・ひな形・同梱の AI を
 * ホストごとの名前空間に入れて組み立てる。標準の名前空間（System など）は global using で入れる（Lunex は using を省ける）。
 */
class CSharpCompileTest {

    private static final Path STUBS = Path.of("docs", "csharp", "LunexApi.cs");
    private static final Pattern TEMPLATE = Pattern.compile("code:\\s*`([^`]*)`");

    record Program(String origin, HostKind host, String code) {
    }

    /** 台帳から作った C# のクラスは、文書のものと同じ（台帳を変えたら再生成して差分を見る）。 */
    @Test
    void stubsMatchTheDocument() throws IOException {
        String actual = CSharpStubs.generate(ScriptLedger.fromRegistries());
        Path file = ScriptTestSupport.projectRoot().resolve(STUBS);
        boolean update = "true".equalsIgnoreCase(System.getenv("LUNEX_UPDATE_SNAPSHOTS"));
        if (update || !Files.exists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, actual, StandardCharsets.UTF_8);
        }
        assertEquals(Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n"), actual,
                "docs/csharp/LunexApi.cs が台帳と異なる（LUNEX_UPDATE_SNAPSHOTS=true で再生成）");
    }

    /** 文書の例・ひな形・同梱の AI が、API の C# のクラスに対して C# のコンパイラを通る。 */
    @Test
    void everyProgramCompilesAsCSharp() throws IOException {
        Assumptions.assumeTrue(DotNet.available(), "dotnet (.NET 10 SDK) がない");
        List<Program> programs = programs();
        assertTrue(programs.size() > 30, "プログラムが少なすぎる: " + programs.size());
        StringBuilder examples = new StringBuilder("#nullable enable\n");
        List<int[]> lines = new ArrayList<>(); // 各プログラムの始まりの行
        int line = 2;
        for (int i = 0; i < programs.size(); i++) {
            Program p = programs.get(i);
            String head = "namespace LunexProgram" + i + "\n{\nusing " + CSharpStubs.namespaceOf(p.host()) + ";\n";
            examples.append(head);
            line += 3;
            lines.add(new int[]{line, i});
            String code = p.code().endsWith("\n") ? p.code() : p.code() + "\n";
            examples.append(code).append("}\n");
            line += (int) code.chars().filter(c -> c == '\n').count() + 1;
        }
        Map<String, String> files = new LinkedHashMap<>();
        files.put("GlobalUsings.cs", """
                global using System;
                global using System.Collections.Generic;
                global using System.Linq;
                global using System.Threading.Tasks;
                global using Lunex;
                """);
        // 試験の環境ではゲームテストのアドオン（GtAddon）も台帳にあるので、アドオンも含めて組み立てる
        files.put("LunexApi.cs", CSharpStubs.generate(ScriptLedger.fromRegistries(), ""));
        files.put("Programs.cs", examples.toString());
        DotNet.Result r = DotNet.build(DotNet.workDir("compile"), "Library", files);
        if (!r.ok()) {
            List<String> described = new ArrayList<>();
            Pattern at = Pattern.compile("Programs\\.cs\\((\\d+),(\\d+)\\)");
            for (String e : r.errors()) {
                Matcher m = at.matcher(e);
                String where = "";
                if (m.find()) {
                    int l = Integer.parseInt(m.group(1));
                    int[] start = null;
                    for (int[] s : lines) if (s[0] <= l) start = s;
                    if (start != null) where = programs.get(start[1]).origin() + " 行 " + (l - start[0] + 1) + ": ";
                }
                described.add(where + e.replaceAll("^.*?: error ", "").replaceAll("\\s*\\[[^\\]]*\\.csproj\\]$", ""));
            }
            fail("C# のコンパイラの誤り（" + described.size() + " 件）:\n" + String.join("\n", described)
                    + (described.isEmpty() ? "\n" + r.output() : ""));
        }
    }

    /** 確かめるプログラム: 文書の例、同梱の AI、エディタのひな形、モブの見本。 */
    static List<Program> programs() throws IOException {
        List<Program> out = new ArrayList<>();
        for (ScriptTestSupport.DocExample ex : ScriptTestSupport.docExamples()) {
            out.add(new Program(ex.toString(), LedgerDeclarations.hostOf(ex.code()),
                    ex.code() + ex.files().stream().map(Source::text).collect(java.util.stream.Collectors.joining())));
        }
        Path root = ScriptTestSupport.projectRoot();
        for (Path dir : List.of(root.resolve("src/main/resources/data"), root.resolve("src/gametest/resources/data"))) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> s = Files.walk(dir)) {
                // 共有 AI の補助クラス（lib/。PC-7b）は、どのホストの API を使うかが単体では決まらないので、使うプログラムと一緒に渡す
                List<Source> helpers = new ArrayList<>();
                List<Source> programs = new ArrayList<>();
                for (Path p : s.filter(f -> f.toString().endsWith(".cs")).sorted().toList()) {
                    String name = root.relativize(p).toString().replace('\\', '/');
                    (name.contains("/lunex_ai/lib/") ? helpers : programs).add(new Source(name, Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n")));
                }
                java.util.Set<String> used = new java.util.HashSet<>();
                for (Source p : programs) {
                    String lib = p.name().substring(0, p.name().indexOf("/lunex_ai/")) + "/lunex_ai/lib/";
                    StringBuilder code = new StringBuilder(p.text());
                    for (Source f : LunexScript.usedFiles(Parser.parse(p), helpers.stream().filter(f -> f.name().startsWith(lib)).toList())) {
                        code.append('\n').append(f.text());
                        used.add(f.name());
                    }
                    out.add(new Program(p.name(), LedgerDeclarations.hostOf(p.text()), code.toString()));
                }
                for (Source f : helpers) assertTrue(used.contains(f.name()), "使うプログラムのない補助クラスは C# で確かめられない: " + f.name());
            }
        }
        String js = Files.readString(root.resolve("src/main/resources/web/js/templates.js"), StandardCharsets.UTF_8).replace("\r\n", "\n");
        Matcher m = TEMPLATE.matcher(js);
        int n = 0;
        while (m.find()) out.add(new Program("templates.js #" + (++n), HostKind.MACHINE, m.group(1)));
        for (HostKind h : HostKind.values()) out.add(new Program("template " + h.id(), h, ScriptEditorService.template(h)));
        out.add(new Program("MobGridController.SAMPLE_PROGRAM", HostKind.MOB, MobGridController.MobGridTemplates.SAMPLE_PROGRAM));
        out.add(new Program("MobGridController.ORE_SAMPLE_PROGRAM", HostKind.MOB, MobGridController.MobGridTemplates.ORE_SAMPLE_PROGRAM));
        return out;
    }
}
