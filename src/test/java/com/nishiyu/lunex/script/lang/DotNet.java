package com.nishiyu.lunex.script.lang;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 試験で .NET（{@code dotnet}）の C# コンパイラと実行を使う（PC-3。Lunex Script が C# の部分集合であることを、本物の C# で確かめる）。
 * {@code dotnet} がなければ、手元では試験を飛ばし、CI では失敗させる（{@link ExternalTool}）。基準は .NET 10（{@code net10.0}）で、
 * {@code InvariantGlobalization}（文化に依らない文字列の比較・数の書式。Lunex の実行器と同じ前提）。
 */
public final class DotNet {

    public record Result(int exit, String output) {
        public boolean ok() {
            return exit == 0;
        }

        /** コンパイラの誤りの行（{@code error CS…}）だけ。同じ行の重複は除く。 */
        public List<String> errors() {
            List<String> out = new ArrayList<>();
            for (String line : output.split("\\R")) {
                if (line.contains(": error ") && !out.contains(line.trim())) out.add(line.trim());
            }
            return out;
        }
    }

    private static Boolean available;

    private DotNet() {
    }

    /** {@code dotnet} の SDK がなければ、試験を飛ばす（CI では失敗させる）。 */
    public static void require() {
        if (!available()) ExternalTool.missing("dotnet（.NET 10 SDK）");
    }

    /** {@code dotnet} の SDK が使えるか。 */
    private static synchronized boolean available() {
        if (available == null) {
            try {
                Result r = exec(Path.of("."), 60, "dotnet", "--list-sdks");
                available = r.ok() && r.output().matches("(?s).*\\b(10|[1-9]\\d)\\.\\d+\\.\\d+.*");
            } catch (IOException e) {
                available = false;
            }
        }
        return available;
    }

    /** プロジェクトのファイル（.csproj を除く）を {@code dir} に書き、組み立てる。 */
    public static Result build(Path dir, String assemblyKind, Map<String, String> files) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("Check.csproj"), project(assemblyKind), StandardCharsets.UTF_8);
        for (var f : files.entrySet()) Files.writeString(dir.resolve(f.getKey()), f.getValue(), StandardCharsets.UTF_8);
        return exec(dir, 300, "dotnet", "build", "-nologo", "-v", "q", "-clp:NoSummary", "-p:UseSharedCompilation=false");
    }

    /**
     * 別々のファイルのそれぞれについて、C# のコンパイラの誤りの番号（{@code CS0128} など）を返す（誤りがなければ空）。
     * C# のコンパイラは字句・構文の誤りがあると本体の検査まで進まないので、誤りのあったファイルを除いて組み立て直し、通るまで繰り返す。
     */
    public static Map<String, java.util.Set<String>> errorsPerFile(Path dir, Map<String, String> common, Map<String, String> each) throws IOException {
        Map<String, java.util.Set<String>> out = new java.util.LinkedHashMap<>();
        for (String name : each.keySet()) out.put(name, new java.util.TreeSet<>());
        Map<String, String> remaining = new java.util.LinkedHashMap<>(each);
        java.util.regex.Pattern at = java.util.regex.Pattern.compile("([^\\\\/]+\\.cs)\\(\\d+,\\d+\\): error (CS\\d+)");
        for (int round = 0; round < 10 && !remaining.isEmpty(); round++) {
            if (Files.isDirectory(dir)) {
                try (var files = Files.list(dir)) {
                    for (Path f : files.filter(f -> f.toString().endsWith(".cs")).toList()) Files.delete(f);
                }
            }
            Map<String, String> files = new java.util.LinkedHashMap<>(common);
            files.putAll(remaining);
            Result r = build(dir, "Library", files);
            if (r.ok()) return out;
            boolean any = false;
            for (String e : r.errors()) {
                java.util.regex.Matcher m = at.matcher(e);
                if (!m.find()) continue;
                if (!remaining.containsKey(m.group(1))) throw new IllegalStateException("共通のファイルの誤り: " + e);
                out.get(m.group(1)).add(m.group(2));
                any = true;
            }
            if (!any) throw new IllegalStateException("組み立てられない:\n" + r.output());
            for (var e : out.entrySet()) if (!e.getValue().isEmpty()) remaining.remove(e.getKey());
        }
        return out;
    }

    /** {@link #build} した実行ファイルを動かす。 */
    public static Result run(Path dir) throws IOException {
        return exec(dir, 120, "dotnet", "bin/Debug/net10.0/Check.dll");
    }

    private static String project(String outputType) {
        return """
                <Project Sdk="Microsoft.NET.Sdk">
                  <PropertyGroup>
                    <TargetFramework>net10.0</TargetFramework>
                    <OutputType>%s</OutputType>
                    <AssemblyName>Check</AssemblyName>
                    <Nullable>enable</Nullable>
                    <ImplicitUsings>disable</ImplicitUsings>
                    <InvariantGlobalization>true</InvariantGlobalization>
                    <LangVersion>latest</LangVersion>
                    <!-- Lunex の null の検査は、C# の null 許容の警告を誤りにしたものと同じ -->
                    <WarningsAsErrors>nullable</WarningsAsErrors>
                    <!-- 使わないイベント・待たない async・使わない変数とローカル関数は警告だけ（誤りにしない） -->
                    <NoWarn>$(NoWarn);CS0067;CS1998;CS8321;CS0168;CS0219</NoWarn>
                    <GenerateDocumentationFile>false</GenerateDocumentationFile>
                  </PropertyGroup>
                </Project>
                """.formatted(outputType);
    }

    private static Result exec(Path dir, int timeoutSeconds, String... command) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true);
        pb.environment().put("DOTNET_CLI_TELEMETRY_OPTOUT", "1");
        pb.environment().put("DOTNET_NOLOGO", "1");
        pb.environment().put("DOTNET_SKIP_FIRST_TIME_EXPERIENCE", "1");
        Process p = pb.start();
        byte[] out;
        try {
            out = p.getInputStream().readAllBytes();
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return new Result(-1, "timeout: " + String.join(" ", command));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
            return new Result(-1, "interrupted");
        }
        return new Result(p.exitValue(), new String(out, StandardCharsets.UTF_8));
    }

    /** 試験のための作業場所（{@code build/csharp/名前}）。 */
    public static Path workDir(String name) {
        return ScriptTestSupport.projectRoot().resolve("build").resolve("csharp").resolve(name);
    }
}
