package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.check.CheckResult;
import com.nishiyu.lunex.script.lang.check.Checker;
import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.compile.Compiler;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;

import java.util.List;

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

    /** 構文と型の検査の結果。 */
    public record Analysis(Parser.Result syntax, CheckResult check) {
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
