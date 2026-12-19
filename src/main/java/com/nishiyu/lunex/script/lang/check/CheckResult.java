package com.nishiyu.lunex.script.lang.check;

import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.types.Type;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 名前解決と型検査の結果。
 *
 * @param types         式ごとの型（補完・表示・命令列の生成に使う）
 * @param resolutions   名前の参照ごとの宣言
 * @param runtimeChecks json の値を型の決まった場所へ渡す式と、その型（実行時に検査する境界）
 * @param patternTypes  型を調べるパターン（{@code Mob m}、型の名前 1 つの {@code e is Mob}）と、調べる型（PC-6b）
 */
public record CheckResult(List<Diagnostic> diagnostics, Map<Ast.Node, Type> types, Map<Ast.Ident, Symbol> resolutions,
                          Map<Ast.Expr, Type> runtimeChecks, Map<Ast.Pattern, Type> patternTypes) {

    public CheckResult {
        diagnostics = List.copyOf(diagnostics);
        types = Collections.unmodifiableMap(types);
        resolutions = Collections.unmodifiableMap(resolutions);
        runtimeChecks = Collections.unmodifiableMap(runtimeChecks);
        patternTypes = Collections.unmodifiableMap(patternTypes);
    }

    /** パターンのない結果（PC-6b より前の形）。 */
    public CheckResult(List<Diagnostic> diagnostics, Map<Ast.Node, Type> types, Map<Ast.Ident, Symbol> resolutions,
                       Map<Ast.Expr, Type> runtimeChecks) {
        this(diagnostics, types, resolutions, runtimeChecks, Map.of());
    }

    public boolean hasErrors() {
        return diagnostics.stream().anyMatch(Diagnostic::isError);
    }

    public Type typeOf(Ast.Node node) {
        return types.get(node);
    }
}
