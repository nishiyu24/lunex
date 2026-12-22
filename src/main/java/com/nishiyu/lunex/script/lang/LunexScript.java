package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.check.CheckResult;
import com.nishiyu.lunex.script.lang.check.Checker;
import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.compile.Compiler;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        Parser.Result syntax = Parser.parse(source);
        Libraries.Resolved used = Libraries.resolve(syntax, files);
        Map<String, Parser.Result> libraries = new LinkedHashMap<>();
        for (Libraries.Library l : used.libraries()) libraries.put(l.name(), l.syntax());
        return new Analysis(syntax, List.copyOf(libraries.values()), used.source(), Checker.check(syntax, libraries, used.source(), declarations));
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
