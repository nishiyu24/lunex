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
 * @param receivers     record のメソッドの受け手（本体の中の {@code X} は {@code this.X}。PC-6d）
 * @param methodNames   実行器へ渡すメソッドの名前が書いた名前と違う呼び出し（LINQ の多重定義の区別。{@code Sum$int}・{@code $Reverse} など。PC-6c）
 * @param constructors  例外の {@code new} で選んだ呼び方（PC-6g）
 */
public record CheckResult(List<Diagnostic> diagnostics, Map<Ast.Node, Type> types, Map<Ast.Ident, Symbol> resolutions,
                          Map<Ast.Expr, Type> runtimeChecks, Map<Ast.Pattern, Type> patternTypes, Map<Ast.Call, String> methodNames,
                          Map<Ast.FunctionDecl, Symbol> receivers, Map<Ast.New, Type.Function> constructors) {

    public CheckResult {
        diagnostics = List.copyOf(diagnostics);
        types = Collections.unmodifiableMap(types);
        resolutions = Collections.unmodifiableMap(resolutions);
        runtimeChecks = Collections.unmodifiableMap(runtimeChecks);
        patternTypes = Collections.unmodifiableMap(patternTypes);
        methodNames = Collections.unmodifiableMap(methodNames);
        receivers = Collections.unmodifiableMap(receivers);
        constructors = Collections.unmodifiableMap(constructors);
    }

    public CheckResult(List<Diagnostic> diagnostics, Map<Ast.Node, Type> types, Map<Ast.Ident, Symbol> resolutions,
                       Map<Ast.Expr, Type> runtimeChecks, Map<Ast.Pattern, Type> patternTypes) {
        this(diagnostics, types, resolutions, runtimeChecks, patternTypes, Map.of(), Map.of(), Map.of());
    }

    /** パターンのない結果（PC-6b より前の形）。 */
    public CheckResult(List<Diagnostic> diagnostics, Map<Ast.Node, Type> types, Map<Ast.Ident, Symbol> resolutions,
                       Map<Ast.Expr, Type> runtimeChecks) {
        this(diagnostics, types, resolutions, runtimeChecks, Map.of(), Map.of(), Map.of(), Map.of());
    }

    public boolean hasErrors() {
        return diagnostics.stream().anyMatch(Diagnostic::isError);
    }

    public Type typeOf(Ast.Node node) {
        return types.get(node);
    }
}
