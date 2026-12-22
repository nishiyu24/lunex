package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.check.CheckResult;
import com.nishiyu.lunex.script.lang.check.Checker;
import com.nishiyu.lunex.script.lang.check.Probe;
import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.compile.Compiler;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lunex Script（拡張子 {@code .cs}）の入口。構文解析・書式化・名前解決と型検査をまとめる。
 *
 * <p>{@code script/lang/} は Minecraft・NeoForge・MOD の他の領域に依存しない（{@code PackageLayoutTest} で検査する）。
 * ゲームへの接続と保存形式の変換は {@code script/} の側に置く（PL-6 以降）。
 *
 * <p>段の対応: 構文解析・書式化（PL-0、{@code syntax/}）、名前解決・型検査（PL-1、{@code check/}・{@code types/}）、
 * 命令列（PL-2、{@code compile/}）、実行器・タスク・保存と復元（PL-2、{@code run/}）。
 */
public final class LunexScript {

    public static final String FILE_EXTENSION = ".cs";

    private LunexScript() {
    }

    /**
     * 構文と型の検査の結果。
     *
     * @param syntax    プログラムのファイル
     * @param libraries 使う補助クラス（名前の順。PC-7）
     * @param source    プログラムと補助クラスをつないだソース（診断・実行時の誤りの位置。補助クラスがなければプログラムのソース）
     */
    public record Analysis(Parser.Result syntax, List<Parser.Result> libraries, Source source, CheckResult check) {
        /** 調べたファイル自身の中の診断か（使う補助クラスの中ではない）。 */
        public boolean isOwn(Diagnostic d) {
            return d.span().start() <= syntax.source().text().length();
        }

        /**
         * 調べたファイル 1 つの診断（エディタに出すもの。PC-7b）。位置はどれもこのファイルの中。使う補助クラスに誤りがあれば、その名前を
         * 書いた所に 1 つだけ {@code library_errors} を出す（ほかの補助クラスを通して使うものは、クラスの名前の所）。
         */
        public List<Diagnostic> ownDiagnostics() {
            if (libraries.isEmpty()) return diagnostics();
            List<Diagnostic> out = new ArrayList<>();
            Map<String, Diagnostic> broken = new LinkedHashMap<>();
            for (Diagnostic d : diagnostics()) {
                if (isOwn(d)) out.add(d);
                else if (d.isError()) broken.putIfAbsent(source.fileAt(d.span().start()).name(), d);
            }
            broken.forEach((file, d) -> out.add(Diagnostic.of(DiagCode.LIBRARY_ERRORS, Libraries.firstUse(syntax.program(), file), source.locate(d.span().start()))));
            out.sort(Comparator.comparingInt((Diagnostic d) -> d.span().start()).thenComparingInt(d -> d.span().end()));
            return out;
        }

        /** 調べたファイル自身に誤りがあるか（使う補助クラスの誤りは数えない）。 */
        public boolean hasOwnErrors() {
            return diagnostics().stream().anyMatch(d -> d.isError() && isOwn(d));
        }
        public Analysis(Parser.Result syntax, CheckResult check) {
            this(syntax, List.of(), syntax.source(), check);
        }

        /** 構文と型の診断（位置の順）。 */
        public List<Diagnostic> diagnostics() {
            return check.diagnostics();
        }

        public boolean hasErrors() {
            return check.hasErrors();
        }
    }

    public static Analysis analyze(Source source, Declarations declarations) {
        Parser.Result syntax = Parser.parse(source);
        return new Analysis(syntax, Checker.check(syntax, declarations));
    }

    /**
     * 補助クラス（ほかのファイルの {@code public static class}）も使えるように検査する（PC-7）。{@code files} は同じワークスペースの
     * ファイルで、名前（{@code Storage.cs}）でプログラムが使うものだけを選ぶ。使う補助クラスの誤りも診断に入る
     * （どのファイルかは {@link Source#fileAt}）。
     */
    public static Analysis analyze(Source source, List<Source> files, Declarations declarations) {
        return analyze(Parser.parse(source), null, files, declarations);
    }

    private static Analysis analyze(Parser.Result syntax, String self, List<Source> files, Declarations declarations) {
        Libraries.Resolved used = Libraries.resolve(syntax, self, files);
        return new Analysis(syntax, used.libraries().stream().map(Libraries.Library::syntax).toList(), used.source(),
                Checker.check(syntax, self, byName(used), used.source(), used.problems(), declarations));
    }

    private static Map<String, Parser.Result> byName(Libraries.Resolved used) {
        Map<String, Parser.Result> out = new LinkedHashMap<>();
        for (Libraries.Library l : used.libraries()) out.put(l.name(), l.syntax());
        return out;
    }

    /** 補助クラスのファイルか（{@code static class}）。 */
    public static boolean isLibrary(Parser.Result syntax) {
        Ast.ClassDecl c = syntax.program().classDecl();
        return c != null && Ast.has(c.modifiers, Ast.Modifier.STATIC);
    }

    /**
     * 編集中のファイル 1 つを検査する（PC-7b）。{@link #isLibrary 補助クラスのファイル}なら補助クラスとして、ほかはプログラムとして調べる。
     * {@code files} はほかのファイル（同じ名前のファイルは、保存されている古い版なので除く）。
     */
    public static Analysis analyzeFile(Parser.Result syntax, List<Source> files, Declarations declarations) {
        return analyzeFile(syntax, isLibrary(syntax), files, declarations);
    }

    /** {@code library} なら、形が違っても補助クラスとして調べる（共有 AI の {@code lib/} のファイル）。 */
    public static Analysis analyzeFile(Parser.Result syntax, boolean library, List<Source> files, Declarations declarations) {
        return analyze(syntax, library ? Libraries.ownName(syntax) : null, others(syntax.source(), files), declarations);
    }

    private static List<Source> others(Source source, List<Source> files) {
        return files.stream().filter(f -> !f.name().equals(source.name())).toList();
    }

    /** 補完のための検査（{@link Checker#probe}）。 */
    public static Probe probe(Parser.Result syntax, List<Source> files, Declarations declarations, Ast.Ident target) {
        String self = isLibrary(syntax) ? Libraries.ownName(syntax) : null;
        Libraries.Resolved used = Libraries.resolve(syntax, self, others(syntax.source(), files));
        return Checker.probe(syntax, self, byName(used), used.source(), declarations, target);
    }

    /** {@code files} にある補助クラスの名前。 */
    public static Set<String> libraryNames(List<Source> files) {
        return Libraries.declared(files);
    }

    /** {@code syntax} のファイルが使う補助クラスのファイル（{@code files} の中のもの。補助クラスが使うものと、同じ名前の 2 つ目も）。 */
    public static List<Source> usedFiles(Parser.Result syntax, List<Source> files) {
        return Libraries.resolve(syntax, isLibrary(syntax) ? Libraries.ownName(syntax) : null, others(syntax.source(), files)).files();
    }

    /** 補助クラスも使ってコンパイルする（{@link #analyze(Source, List, Declarations)}）。 */
    public static CompiledProgram compile(Source source, List<Source> files, Declarations declarations) {
        return Compiler.compile(analyze(source, files, declarations));
    }

    public static Analysis analyze(String text, Declarations declarations) {
        return analyze(Source.of(text), declarations);
    }

    /**
     * 検査してコンパイルする（PL-2）。誤りがあれば {@link Compiler.CompileException}（診断は {@link #analyze} で得る）。
     * 実行は {@code script.lang.run.ScriptInstance}。
     */
    public static CompiledProgram compile(Source source, Declarations declarations) {
        return Compiler.compile(analyze(source, declarations));
    }

    public static CompiledProgram compile(String text, Declarations declarations) {
        return compile(Source.of(text), declarations);
    }

    /** 正規形のソース。構文エラーがあれば null（入力中の文字を書き換えない）。 */
    public static String format(Source source) {
        Parser.Result r = Parser.parse(source);
        return r.hasErrors() ? null : Formatter.format(r.program());
    }
}
