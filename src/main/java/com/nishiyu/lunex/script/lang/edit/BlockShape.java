package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.syntax.Ast.*;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.List;
import java.util.Locale;

/**
 * ブロックの形（PI-0。DESIGN_PLAN.md B §8.6）。構文木の種類と、型検査が決めた型から決める（画面の側では推測しない）。
 */
public enum BlockShape {
    /** 帽子。根のメソッド（{@code Main} は「開始したとき」）。上には何もつながらない。 */
    HAT,
    /** 中に文の並びを持つ文（{@code if}・ループ・イベントの登録・クラス・中の関数）。 */
    C,
    /** 文。 */
    STATEMENT,
    /** 値の式。 */
    VALUE,
    /** 真偽の式（型が {@code bool}。{@code bool?} と {@code Task<bool>} は値）。 */
    BOOLEAN,
    /** {@code is} と {@code switch} のパターン。式ではないので、式の欄にははまらない。 */
    PATTERN;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    static BlockShape ofStatement(BlockTree tree, Stmt s, List<List<BlockView.Part>> rows) {
        if (s instanceof FunctionDecl && (tree.parent(s) instanceof ClassDecl || tree.parent(s) instanceof Program)) return HAT;
        // mob.Hurt += (…) => { … };（中の文の並びはラムダの側にある）
        if (s instanceof ExprStmt e && e.expr instanceof Assign a && a.op.equals("+=") && a.value instanceof Lambda) return C;
        for (List<BlockView.Part> row : rows) for (BlockView.Part p : row) if (p instanceof BlockView.Body) return C;
        return STATEMENT;
    }

    /** {@code type} は型検査の結果（検査していなければ null）。 */
    static BlockShape ofExpression(Expr e, Type type) {
        return type == Types.BOOL || type == null && e instanceof BoolLit ? BOOLEAN : VALUE;
    }
}
