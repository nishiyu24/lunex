package com.nishiyu.lunex.script.lang.syntax;

import com.nishiyu.lunex.script.lang.syntax.Ast.*;

import java.util.ArrayList;
import java.util.List;

/**
 * 構文木から正規形のソースを書く（保存の正本は Java が書式化したソース）。
 *
 * <p>規則: 字下げは空白 4 つ、文末にセミコロン、文字列は二重引用符、括弧は優先順位に必要なものだけ、改行は LF。
 * 引数・配列・オブジェクトは、ソースで開き括弧の直後に改行があれば 1 項目 1 行、なければ 1 行に並べる。
 * 文が 1 つの 1 行のブロック（{@code { x = 1; }}）は 1 行のまま。文の間の空行は 1 行にまとめて残す。
 * 型のない引数 1 つのラムダは括弧を付けない（{@code x => x + 1}）。
 *
 * <p>コメントは付いたノードの近くへ戻す。文や 1 項目 1 行の項目では行コメントのまま書き、
 * 式の途中ではブロックコメントに直す（行コメントのままだと後ろのコードを消すため）。
 * 一度書式化した結果をもう一度解析・書式化すると、同じ文字列になる。
 */
public final class Formatter {

    private static final String INDENT = "    ";

    // 式の優先順位（大きいほど強い）
    private static final int P_ASSIGN = 1;
    private static final int P_COND = 2;
    private static final int P_NULLISH = 3;
    /** {@code x switch { … }}（PC-6b。{@code *} より強く、単項演算より弱い）。 */
    private static final int P_SWITCH = 14;
    private static final int P_UNARY = 15;
    private static final int P_POSTFIX = 16;
    private static final int P_CALL = 17;
    private static final int P_PRIMARY = 18;

    private final StringBuilder out = new StringBuilder();
    private int indent;
    private boolean atLineStart = true;

    private Formatter() {
    }

    public static String format(Program program) {
        Formatter f = new Formatter();
        f.program(program);
        return f.out.toString();
    }

    // ==================================================================
    // 出力
    // ==================================================================

    private void write(String s) {
        if (s.isEmpty()) return;
        if (atLineStart) {
            out.append(INDENT.repeat(indent));
            atLineStart = false;
        }
        out.append(s);
    }

    private void newline() {
        out.append('\n');
        atLineStart = true;
    }

    // ==================================================================
    // コメント
    // ==================================================================

    /** 式の途中に置けるブロックコメントの形。 */
    private static String inlineComment(Comment c) {
        if (c.kind() == Comment.Kind.BLOCK) return c.text();
        String body = c.text().substring(2).stripTrailing().replace("*/", "*\\/");
        if (!body.startsWith(" ")) body = " " + body;
        return "/*" + body + " */";
    }

    private void leadingInline(Node n) {
        for (Comment c : n.leading()) {
            write(inlineComment(c));
            write(" ");
        }
    }

    private void trailingInline(Node n) {
        for (Comment c : n.trailing()) {
            write(" ");
            write(inlineComment(c));
        }
    }

    private void danglingInline(Node n) {
        boolean first = true;
        for (Comment c : n.dangling()) {
            if (!first) write(" ");
            write(inlineComment(c));
            first = false;
        }
    }

    /** 行の頭に置くノードの前のコメント（行コメント・単独行のものは 1 行ずつ）。 */
    private void leadingLines(Node n) {
        for (Comment c : n.leading()) {
            if (c.kind() == Comment.Kind.LINE || c.placement() != Comment.Placement.REMAINING) {
                write(c.text());
                newline();
                if (c.blankLineAfter()) newline();
            } else {
                write(c.text());
                write(" ");
            }
        }
    }

    /** 行の末尾に置くノードの後ろのコメント。単独行だったものは次の行に書く。 */
    private void trailingLines(Node n) {
        for (Comment c : n.trailing()) {
            if (c.placement() == Comment.Placement.OWN_LINE) {
                newline();
                write(c.text());
            } else {
                write(" ");
                write(c.text());
            }
        }
    }

    /** 1 行に並べると壊れるコメント（行コメントか単独行）が直接付いているか。 */
    private static boolean hasBreakingComment(Node n) {
        for (List<Comment> list : List.of(n.leading(), n.trailing(), n.dangling())) {
            for (Comment c : list) {
                if (c.kind() == Comment.Kind.LINE || c.placement() == Comment.Placement.OWN_LINE) return true;
            }
        }
        return false;
    }

    private static boolean anyBreakingComment(List<? extends Node> items) {
        for (Node n : items) if (hasBreakingComment(n)) return true;
        return false;
    }

    // ==================================================================
    // 文
    // ==================================================================

    private void program(Program p) {
        for (Comment c : p.leading()) {
            write(c.text());
            newline();
        }
        statementLines(p.body);
        if (!p.body.isEmpty() && !p.dangling().isEmpty()) newline();
        for (int i = 0; i < p.dangling().size(); i++) {
            if (i > 0) newline();
            write(p.dangling().get(i).text());
        }
        if (!out.isEmpty()) newline();
    }

    /** 文を 1 行ずつ（空行を残す）。最後の文の後ろには改行を書かない。 */
    private void statementLines(List<Stmt> body) {
        for (int i = 0; i < body.size(); i++) {
            Stmt s = body.get(i);
            if (i > 0) {
                newline();
                if (s.blankLineBefore()) newline();
            }
            statementLine(s);
        }
    }

    private void statementLine(Stmt s) {
        leadingLines(s);
        statementCore(s);
        trailingLines(s);
    }

    /** if・ループの本体: ブロックなら同じ行に、文ならその文を続けて書く。前のコメントは式の扱い。 */
    private void body(Stmt s) {
        if (s instanceof Empty && !s.hasComments()) {
            write(";");
            return;
        }
        write(" ");
        leadingInline(s);
        statementCore(s);
        trailingLines(s);
    }

    private void statementCore(Stmt s) {
        switch (s) {
            case UsingDirective u -> {
                write("using ");
                write(u.name.name);
                write(";");
            }
            case ClassDecl c -> classDecl(c);
            case EnumDecl e -> enumDecl(e);
            case RecordDecl r -> recordDecl(r);
            case VarDecl v -> {
                modifiers(v.modifiers);
                varDecl(v);
                if (!v.property() || v.declarators.get(0).init != null) write(";");
            }
            case FunctionDecl f -> {
                if (f.block != null) blockAttribute(f.block);
                modifiers(f.modifiers);
                if (f.async) write("async ");
                type(f.returnType);
                write(" ");
                expr(f.name, P_PRIMARY);
                if (!f.property) params(f, f.params);
                write(" ");
                if (f.body instanceof Block b) {
                    leadingInline(b); // 引数のない () の中のコメントもここに付く
                    block(b);
                } else {
                    write("=> ");
                    expr((Expr) f.body, P_ASSIGN);
                    write(";");
                }
            }
            case Return r -> {
                write("return");
                if (r.value != null) {
                    write(" ");
                    expr(r.value, 0);
                }
                if (!r.dangling().isEmpty()) {
                    write(" ");
                    danglingInline(r);
                }
                write(";");
            }
            case If i -> {
                write("if (");
                expr(i.test, 0);
                write(")");
                body(i.then);
                if (i.otherwise != null) {
                    if (i.then instanceof Block && i.then.trailing().isEmpty()) {
                        write(" ");
                    } else {
                        newline();
                    }
                    write("else");
                    body(i.otherwise);
                }
            }
            case Switch sw -> {
                write("switch (");
                expr(sw.discriminant, 0);
                write(") {");
                indent++;
                for (int k = 0; k < sw.cases.size(); k++) {
                    SwitchCase c = sw.cases.get(k);
                    newline();
                    if (k > 0 && c.blankLineBefore()) newline();
                    switchCase(c);
                }
                if (!sw.dangling().isEmpty()) {
                    for (Comment c : sw.dangling()) {
                        newline();
                        write(c.text());
                    }
                }
                indent--;
                newline();
                write("}");
            }
            case For f -> {
                write("for (");
                if (f.init instanceof VarDecl v) {
                    leadingInline(v);
                    varDecl(v);
                    trailingInline(v);
                } else if (f.init instanceof ExprStmt es) {
                    leadingInline(es);
                    expr(es.expr, 0);
                    trailingInline(es);
                }
                write(";");
                if (f.test != null) {
                    write(" ");
                    expr(f.test, 0);
                }
                write(";");
                if (f.update != null) {
                    write(" ");
                    expr(f.update, 0);
                }
                write(")");
                body(f.body);
            }
            case ForEach f -> {
                write("foreach (");
                if (f.target != null) {
                    expr(f.target, P_PRIMARY);
                } else {
                    if (f.type == null) write("var");
                    else type(f.type);
                    write(" ");
                    expr(f.name, P_PRIMARY);
                }
                write(" in ");
                expr(f.iterable, 0);
                write(")");
                body(f.body);
            }
            case While w -> {
                write("while (");
                expr(w.test, 0);
                write(")");
                body(w.body);
            }
            case DoWhile d -> {
                write("do");
                body(d.body);
                if (d.body instanceof Block && d.body.trailing().isEmpty()) write(" ");
                else newline();
                write("while (");
                expr(d.test, 0);
                write(");");
            }
            case Try t -> tryStmt(t);
            case Throw t -> {
                write("throw");
                if (t.value != null) {
                    write(" ");
                    expr(t.value, 0);
                }
                if (!t.dangling().isEmpty()) {
                    write(" ");
                    danglingInline(t);
                }
                write(";");
            }
            case Break b -> {
                write("break");
                if (!b.dangling().isEmpty()) {
                    write(" ");
                    danglingInline(b);
                }
                write(";");
            }
            case Continue c -> {
                write("continue");
                if (!c.dangling().isEmpty()) {
                    write(" ");
                    danglingInline(c);
                }
                write(";");
            }
            case Block b -> block(b);
            case ExprStmt e -> {
                expr(e.expr, 0);
                write(";");
            }
            case Empty e -> {
                if (!e.dangling().isEmpty()) {
                    danglingInline(e);
                    write(" ");
                }
                write(";");
            }
            case ErrorStmt e -> write(e.text);
        }
    }

    /** {@code try { … } catch (E e) when (…) { … } finally { … }}（PC-6g）。{@code catch}・{@code finally} は前の {@code }} と同じ行。 */
    private void tryStmt(Try t) {
        write("try ");
        leadingInline(t.body);
        block(t.body);
        trailingLines(t.body);
        Node before = t.body;
        for (CatchClause c : t.catches) {
            clauseStart(before, c);
            write("catch");
            if (c.type != null) {
                write(" (");
                type(c.type);
                if (c.name != null) {
                    write(" ");
                    expr(c.name, P_PRIMARY);
                }
                write(")");
            }
            if (c.guard != null) {
                write(" when (");
                expr(c.guard, 0);
                write(")");
            }
            write(" ");
            leadingInline(c.body);
            block(c.body);
            trailingLines(c.body);
            for (Comment k : c.dangling()) {
                newline();
                write(k.text());
            }
            trailingLines(c);
            before = c;
        }
        if (t.finallyBody != null) {
            clauseStart(before, t.finallyBody);
            write("finally ");
            block(t.finallyBody);
            trailingLines(t.finallyBody);
        }
    }

    /** {@code catch}・{@code finally} の前: 前の節の後ろか自分の前にコメントがあれば行を改める。 */
    private void clauseStart(Node before, Node clause) {
        boolean commented = !before.trailing().isEmpty() || before instanceof CatchClause c && (!c.body.trailing().isEmpty() || !c.dangling().isEmpty());
        if (!commented && clause.leading().isEmpty()) {
            write(" ");
            return;
        }
        newline();
        for (Comment c : clause.leading()) {
            write(c.text());
            newline();
        }
    }

    /** {@code [Block("…")]} をメソッドの上の 1 行に（PK-2）。 */
    private void blockAttribute(Ast.BlockAttribute a) {
        leadingLines(a);
        write("[Block(");
        expr(a.label, P_ASSIGN);
        write(")]");
        for (Comment c : a.trailing()) {
            // 同じ行の終わりのものだけ横に。ほかは 1 行ずつ（行コメントの後ろに続けると、1 つのコメントになってしまう）
            if (c.placement() == Comment.Placement.END_OF_LINE) write(" ");
            else newline();
            write(c.text());
        }
        newline();
    }

    /** 修飾子を正規の順（アクセス → static → override → readonly）で。 */
    private void modifiers(List<Mod> mods) {
        if (mods.isEmpty()) return;
        List<Mod> sorted = new ArrayList<>(mods);
        sorted.sort(java.util.Comparator.comparingInt(m -> m.kind().ordinal()));
        for (Mod m : sorted) {
            write(m.kind().text());
            write(" ");
        }
    }

    /** {@code public class Maid : AiScript { … }}。メンバーは 1 行に 1 つ（空行は残す）。 */
    private void classDecl(ClassDecl c) {
        modifiers(c.modifiers);
        write("class ");
        expr(c.name, P_PRIMARY);
        if (c.base != null) {
            write(" : ");
            type(c.base);
        }
        write(" ");
        if (c.members.isEmpty() && c.dangling().isEmpty()) {
            write("{}");
            return;
        }
        write("{");
        indent++;
        newline();
        statementLines(c.members);
        for (int i = 0; i < c.dangling().size(); i++) {
            if (i > 0 || !c.members.isEmpty()) newline();
            write(c.dangling().get(i).text());
        }
        indent--;
        newline();
        write("}");
    }

    /**
     * {@code enum State { Idle, Walking = 5 }}（PC-6a）。中括弧の中を 1 行に書いたものは 1 行のまま、そうでなければ項目を 1 行に 1 つ。
     * 最後の項目の後のカンマと、閉じ括弧の後の {@code ;} は書かない。
     */
    private void enumDecl(EnumDecl e) {
        modifiers(e.modifiers);
        write("enum ");
        expr(e.name, P_PRIMARY);
        write(" ");
        if (e.members.isEmpty() && e.dangling().isEmpty()) {
            write("{}");
            return;
        }
        boolean single = e.singleLine && e.dangling().isEmpty() && e.members.stream().noneMatch(Formatter::hasBreakingComment);
        if (single) {
            write("{ ");
            for (int i = 0; i < e.members.size(); i++) {
                if (i > 0) write(", ");
                EnumMember m = e.members.get(i);
                leadingInline(m);
                enumMember(m);
                trailingInline(m);
            }
            write(" }");
            return;
        }
        write("{");
        indent++;
        for (int i = 0; i < e.members.size(); i++) {
            EnumMember m = e.members.get(i);
            newline();
            if (i > 0 && m.blankLineBefore()) newline();
            leadingLines(m);
            enumMember(m);
            if (i < e.members.size() - 1) write(",");
            trailingLines(m);
        }
        for (int i = 0; i < e.dangling().size(); i++) {
            newline();
            write(e.dangling().get(i).text());
        }
        indent--;
        newline();
        write("}");
    }

    /**
     * {@code record Waypoint(int X, int Z);}（PC-6d）。本体があれば、クラスと同じくメソッドを 1 行に 1 つ（空の本体は {@code {}}）。
     */
    private void recordDecl(RecordDecl r) {
        modifiers(r.modifiers);
        write("record ");
        expr(r.name, P_PRIMARY);
        params(r, r.params);
        if (!r.hasBody()) {
            if (!r.dangling().isEmpty()) {
                write(" ");
                danglingInline(r);
            }
            write(";");
            return;
        }
        write(" ");
        if (r.members.isEmpty() && r.dangling().isEmpty()) {
            write("{}");
            return;
        }
        write("{");
        indent++;
        newline();
        statementLines(r.members);
        for (int i = 0; i < r.dangling().size(); i++) {
            if (i > 0 || !r.members.isEmpty()) newline();
            write(r.dangling().get(i).text());
        }
        indent--;
        newline();
        write("}");
    }

    private void enumMember(EnumMember m) {
        expr(m.name, P_PRIMARY);
        if (m.value != null) {
            write(" = ");
            expr(m.value, P_ASSIGN);
        }
    }

    private void varDecl(VarDecl v) {
        switch (v.kind) {
            case VAR -> write("var");
            case TYPED -> type(v.type);
            case CONST -> {
                write("const ");
                type(v.type);
            }
        }
        write(" ");
        for (int i = 0; i < v.declarators.size(); i++) {
            if (i > 0) write(", ");
            Declarator d = v.declarators.get(i);
            leadingInline(d);
            expr(d.name, P_PRIMARY);
            if (d.accessors != null) accessors(d.accessors);
            if (d.init != null) {
                write(" = ");
                expr(d.init, P_ASSIGN);
            }
            trailingInline(d);
        }
    }

    /** {@code  { get; private set; }}（書いた順のまま。PC-6i）。 */
    private void accessors(List<Ast.Accessor> accessors) {
        write(" { ");
        for (Ast.Accessor a : accessors) {
            modifiers(a.modifiers());
            write(a.set() ? "set; " : "get; ");
        }
        write("}");
    }

    private void switchCase(SwitchCase c) {
        leadingLines(c);
        if (c.pattern == null) {
            write("default:");
        } else {
            write("case ");
            pattern(c.pattern, PP_OR);
            if (c.guard != null) {
                write(" when ");
                expr(c.guard, P_NULLISH);
            }
            write(":");
        }
        if (c.body.size() == 1 && c.body.get(0) instanceof Block b && !b.hasComments()) {
            write(" ");
            block(b);
        } else if (!c.body.isEmpty()) {
            indent++;
            newline();
            statementLines(c.body);
            indent--;
        }
        if (!c.dangling().isEmpty()) {
            indent++;
            for (Comment k : c.dangling()) {
                newline();
                write(k.text());
            }
            indent--;
        }
        trailingLines(c);
    }

    private static boolean isSimpleStatement(Stmt s) {
        return s instanceof ExprStmt || s instanceof Return || s instanceof Break || s instanceof Continue || s instanceof Throw
                || s instanceof VarDecl || s instanceof Empty;
    }

    private void block(Block b) {
        if (b.body.isEmpty() && b.dangling().isEmpty()) {
            write("{}");
            return;
        }
        if (b.singleLine && b.dangling().isEmpty() && b.body.size() == 1) {
            Stmt only = b.body.get(0);
            if (isSimpleStatement(only) && !only.hasComments()) {
                write("{ ");
                statementCore(only);
                write(" }");
                return;
            }
        }
        write("{");
        indent++;
        newline();
        statementLines(b.body);
        for (int i = 0; i < b.dangling().size(); i++) {
            if (i > 0 || !b.body.isEmpty()) newline();
            write(b.dangling().get(i).text());
        }
        indent--;
        newline();
        write("}");
    }

    // ==================================================================
    // 式
    // ==================================================================

    private static int precedence(Expr e) {
        return switch (e) {
            case Assign a -> P_ASSIGN;
            case Lambda l -> P_ASSIGN;
            case Conditional c -> P_COND;
            case Binary b -> binaryPrecedence(b.op);
            case Unary u -> P_UNARY;
            case Cast c -> P_UNARY;
            case Await a -> P_UNARY;
            case IsPattern p -> 10;
            case SwitchExpr s -> P_SWITCH;
            case WithExpr w -> P_SWITCH;
            case ThrowExpr t -> P_NULLISH; // 書ける所（?? の右・?: の枝・=> の後）では括弧で囲まない
            case Update u -> u.prefix ? P_UNARY : P_POSTFIX;
            case Call c -> P_CALL;
            case Member m -> P_CALL;
            case Index i -> P_CALL;
            case New n -> P_CALL;
            case NotNull n -> P_CALL;
            default -> P_PRIMARY;
        };
    }

    private static int binaryPrecedence(String op) {
        return switch (op) {
            case "??" -> P_NULLISH;
            case "||" -> 4;
            case "&&" -> 5;
            case "|" -> 6;
            case "^" -> 7;
            case "&" -> 8;
            case "==", "!=" -> 9;
            case "<", ">", "<=", ">=" -> 10;
            case "<<", ">>" -> 11;
            case "+", "-" -> 12;
            case "*", "/", "%" -> 13;
            default -> throw new IllegalArgumentException(op);
        };
    }

    private void expr(Expr e, int minPrec) {
        boolean parens = precedence(e) < minPrec;
        leadingInline(e);
        if (parens) write("(");
        exprCore(e);
        if (!e.dangling().isEmpty() && !handlesDangling(e)) {
            write(" ");
            danglingInline(e);
        }
        if (parens) write(")");
        trailingInline(e);
    }

    private static boolean handlesDangling(Expr e) {
        return e instanceof ArrayLit || e instanceof Call || e instanceof New || e instanceof Lambda || e instanceof SwitchExpr
                || e instanceof WithExpr;
    }

    private void exprCore(Expr e) {
        switch (e) {
            case Ident id -> write(id.text());
            case Ast.ThisExpr t -> write("this");
            case NumberLit n -> write(n.raw);
            case StringLit s -> write(s.raw != null ? s.raw : quote(s.value));
            case CharLit c -> write(quote(c.value));
            case NotNull n -> {
                object(n.operand, false);
                write("!");
            }
            case DefaultExpr d -> {
                write("default");
                if (d.type != null) {
                    write("(");
                    type(d.type);
                    write(")");
                }
            }
            case NameOf n -> {
                write("nameof(");
                expr(n.target, P_CALL);
                write(")");
            }
            case FromEnd f -> {
                write("^");
                expr(f.operand, P_UNARY);
            }
            case RangeExpr r -> {
                if (r.start != null) expr(r.start, P_UNARY);
                write("..");
                if (r.end != null) expr(r.end, P_UNARY);
            }
            case BoolLit b -> write(b.value ? "true" : "false");
            case NullLit n -> write("null");
            case ErrorExpr x -> write("/*error*/");
            case InterpolatedString t -> {
                write("$\"");
                for (int i = 0; i < t.raws.size(); i++) {
                    write(t.raws.get(i));
                    if (i < t.exprs.size()) {
                        write("{");
                        // ?: は書式指定の : と紛れるので括弧で囲む（C# と同じ）
                        expr(t.exprs.get(i), P_NULLISH);
                        InterpolatedString.HoleFormat h = t.formats.get(i);
                        if (h != null && h.width() != null) {
                            write(",");
                            expr(h.width(), P_NULLISH);
                        }
                        if (h != null && h.format() != null) write(":" + h.format());
                        write("}");
                    }
                }
                write("\"");
            }
            case ArrayLit a -> list("[", "]", a.elements, a.multiline, a);
            case NamedArg n -> {
                expr(n.name, P_PRIMARY);
                write(": ");
                expr(n.value, P_ASSIGN);
            }
            case OutArg o -> {
                write("out ");
                expr(o.target, P_PRIMARY);
            }
            case TupleExpr t -> {
                if (t.form == TupleExpr.Form.VAR) write("var ");
                write("(");
                for (int i = 0; i < t.elements.size(); i++) {
                    if (i > 0) write(", ");
                    Expr el = t.elements.get(i);
                    // (a < b, c > d, e) は型 a<b, c> の変数 d の宣言と読まれるので、< の項を括弧で囲む
                    boolean angle = el instanceof Binary b && b.op.equals("<") && closesAngle(t.elements, i);
                    expr(el, angle ? P_PRIMARY : P_ASSIGN);
                }
                write(")");
            }
            case DeclExpr d -> {
                if (!d.bare) {
                    if (d.type == null) write("var");
                    else type(d.type);
                    write(" ");
                }
                expr(d.name, P_PRIMARY);
            }
            case Lambda l -> lambda(l);
            case Unary u -> {
                write(u.op);
                if ((u.op.equals("-") || u.op.equals("+")) && startsWithSign(u.operand, u.op)) write(" ");
                expr(u.operand, P_UNARY);
            }
            case Cast c -> {
                write("(");
                type(c.type);
                write(")");
                expr(c.operand, P_UNARY);
            }
            case Update u -> {
                if (u.prefix) {
                    write(u.op);
                    expr(u.target, P_CALL);
                } else {
                    expr(u.target, P_CALL);
                    write(u.op);
                }
            }
            case Binary b -> {
                int p = binaryPrecedence(b.op);
                boolean rightAssoc = b.op.equals("??");
                binaryOperand(b.left, rightAssoc ? p + 1 : p, b.op);
                write(" ");
                write(b.op);
                write(" ");
                binaryOperand(b.right, rightAssoc ? p : p + 1, b.op);
            }
            case Assign a -> {
                expr(a.target, P_CALL);
                write(" ");
                write(a.op);
                write(" ");
                expr(a.value, P_ASSIGN);
            }
            case Conditional c -> {
                expr(c.test, P_NULLISH);
                write(" ? ");
                expr(c.then, P_ASSIGN);
                write(" : ");
                expr(c.otherwise, P_ASSIGN);
            }
            case Call c -> {
                object(c.callee, false);
                list("(", ")", c.args, c.multiline, c);
            }
            case Member m -> {
                object(m.object, true);
                write(m.optional ? "?." : ".");
                expr(m.property, P_PRIMARY);
            }
            case Index i -> {
                object(i.object, false);
                write(i.optional ? "?[" : "[");
                expr(i.index, 0);
                write("]");
            }
            case New n -> {
                write("new");
                if (n.callee != null) {
                    write(" ");
                    expr(n.callee, P_PRIMARY);
                }
                if (!n.typeArgs.isEmpty()) {
                    write("<");
                    for (int i = 0; i < n.typeArgs.size(); i++) {
                        if (i > 0) write(", ");
                        type(n.typeArgs.get(i));
                    }
                    write(">");
                }
                list("(", ")", n.args, false, n);
            }
            case Await a -> {
                write("await ");
                expr(a.operand, P_UNARY);
            }
            case IsPattern p -> {
                expr(p.subject, 10);
                write(" is ");
                pattern(p.pattern, PP_OR);
            }
            case SwitchExpr sx -> switchExpr(sx);
            case WithExpr w -> withExpr(w);
            case ThrowExpr t -> {
                write("throw ");
                expr(t.value, P_NULLISH);
            }
        }
    }

    // ---- パターン（PC-6b） ----

    private static final int PP_OR = 1;
    private static final int PP_AND = 2;
    private static final int PP_NOT = 3;
    private static final int PP_PRIMARY = 4;

    private static int patternPrecedence(Pattern p) {
        return switch (p) {
            case BinaryPattern b -> b.op.equals("or") ? PP_OR : PP_AND;
            case NotPattern n -> PP_NOT;
            default -> PP_PRIMARY;
        };
    }

    /** パターン。括弧は優先順位に必要なものだけ（式と同じ）。定数と比べる値は {@code <<} の強さで書く（C# の文法）。 */
    private void pattern(Pattern p, int minPrec) {
        boolean parens = patternPrecedence(p) < minPrec;
        leadingInline(p);
        if (parens) write("(");
        switch (p) {
            case ConstantPattern c -> expr(c.value, 11);
            case TypePattern t -> {
                type(t.type);
                if (t.designation != null) {
                    write(" ");
                    expr(t.designation, P_PRIMARY);
                }
            }
            case RelationalPattern r -> {
                write(r.op);
                write(" ");
                expr(r.value, 11);
            }
            case NotPattern n -> {
                write("not ");
                pattern(n.operand, PP_NOT);
            }
            case BinaryPattern b -> {
                int prec = patternPrecedence(b);
                pattern(b.left, prec);
                write(" ");
                write(b.op);
                write(" ");
                pattern(b.right, prec + 1);
            }
            case DiscardPattern d -> write("_");
        }
        if (!p.dangling().isEmpty()) {
            write(" ");
            danglingInline(p);
        }
        if (parens) write(")");
        trailingInline(p);
    }

    /**
     * {@code x switch { 1 => "a", _ => "b" }}。ソースで {@code {} の直後に改行があれば 1 腕 1 行（最後の腕の後のカンマは書かない。
     * enum の項目と同じ）、なければ 1 行。
     */
    private void switchExpr(SwitchExpr sx) {
        expr(sx.subject, P_UNARY);
        write(" switch ");
        if (sx.arms.isEmpty()) {
            write("{");
            danglingInline(sx);
            write("}");
            return;
        }
        if (!sx.multiline && !anyBreakingComment(sx.arms)) {
            write("{ ");
            for (int i = 0; i < sx.arms.size(); i++) {
                if (i > 0) write(", ");
                SwitchArm arm = sx.arms.get(i);
                leadingInline(arm);
                switchArm(arm);
                trailingInline(arm);
            }
            write(" }");
            return;
        }
        write("{");
        indent++;
        for (int i = 0; i < sx.arms.size(); i++) {
            SwitchArm arm = sx.arms.get(i);
            newline();
            if (i > 0 && arm.blankLineBefore()) newline();
            leadingLines(arm);
            switchArm(arm);
            if (i < sx.arms.size() - 1) write(",");
            trailingLines(arm);
        }
        indent--;
        newline();
        write("}");
    }

    /** {@code w with { X = 1, Z = 2 }}（PC-6d）。改行の規則は switch 式と同じ。 */
    private void withExpr(WithExpr w) {
        expr(w.operand, P_SWITCH);
        write(" with ");
        if (w.inits.isEmpty()) {
            if (hasBreakingComment(w) && !w.dangling().isEmpty()) {
                danglingLines("{", "}", w);
                return;
            }
            write("{");
            write(" ");
            danglingInline(w);
            if (!w.dangling().isEmpty()) write(" ");
            write("}");
            return;
        }
        if (!w.multiline && !anyBreakingComment(w.inits)) {
            write("{ ");
            for (int i = 0; i < w.inits.size(); i++) {
                if (i > 0) write(", ");
                WithInit init = w.inits.get(i);
                leadingInline(init);
                withInit(init);
                trailingInline(init);
            }
            write(" }");
            return;
        }
        write("{");
        indent++;
        for (int i = 0; i < w.inits.size(); i++) {
            WithInit init = w.inits.get(i);
            newline();
            if (i > 0 && init.blankLineBefore()) newline();
            leadingLines(init);
            withInit(init);
            if (i < w.inits.size() - 1) write(",");
            trailingLines(init);
        }
        indent--;
        newline();
        write("}");
    }

    private void withInit(WithInit i) {
        expr(i.name, P_PRIMARY);
        write(" = ");
        expr(i.value, P_ASSIGN);
    }

    private void switchArm(SwitchArm arm) {
        pattern(arm.pattern, PP_OR);
        if (arm.guard != null) {
            write(" when ");
            expr(arm.guard, P_NULLISH);
        }
        write(" => ");
        expr(arm.value, P_ASSIGN);
    }

    private static boolean startsWithSign(Expr operand, String op) {
        // 単項演算の中身に括弧は付かない（優先順位が同じ）ので、そのまま続くと -- や ++ になる
        if (operand instanceof Unary inner) return inner.op.equals(op);
        if (operand instanceof Update up && up.prefix) return up.op.startsWith(op);
        if (operand instanceof NumberLit n) return n.raw.startsWith(op);
        return false;
    }

    /** {@code ??} と {@code || &&} は並べるときに括弧が要る。 */
    private void binaryOperand(Expr operand, int minPrec, String op) {
        if (operand instanceof Binary inner && (precedence(inner) >= minPrec)) {
            boolean mix = (op.equals("??") && (inner.op.equals("||") || inner.op.equals("&&")))
                    || ((op.equals("||") || op.equals("&&")) && inner.op.equals("??"));
            if (mix) {
                leadingInline(inner);
                write("(");
                exprCore(inner);
                write(")");
                trailingInline(inner);
                return;
            }
        }
        expr(operand, minPrec);
    }

    /** {@code a.b} の {@code a}。括弧で閉じた {@code ?.} の鎖と数値は括弧を残す。 */
    private void object(Expr object, boolean member) {
        boolean keep = (object.parenthesized && Parser.containsOptionalLink(object))
                || (member && object instanceof NumberLit);
        if (keep) {
            leadingInline(object);
            write("(");
            exprCore(object);
            write(")");
            trailingInline(object);
        } else {
            expr(object, P_CALL);
        }
    }

    /** 引数・配列の並び。 */
    private void list(String open, String close, List<Expr> items, boolean multiline, Expr owner) {
        if (items.isEmpty()) {
            if (hasBreakingComment(owner) && !owner.dangling().isEmpty()) {
                danglingLines(open, close, owner);
                return;
            }
            write(open);
            danglingInline(owner);
            write(close);
            return;
        }
        if (multiline || anyBreakingComment(items)) {
            multilineItems(open, close, items);
            return;
        }
        write(open);
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) write(", ");
            expr(items.get(i), P_ASSIGN);
        }
        write(close);
    }

    /** 中身のない括弧の中のコメントを 1 行ずつ書く。 */
    private void danglingLines(String open, String close, Node owner) {
        write(open);
        indent++;
        for (Comment c : owner.dangling()) {
            newline();
            write(c.text());
        }
        indent--;
        newline();
        write(close);
    }

    private void multilineItems(String open, String close, List<? extends Node> items) {
        write(open);
        indent++;
        for (int i = 0; i < items.size(); i++) {
            Node item = items.get(i);
            newline();
            if (i > 0 && item.blankLineBefore()) newline();
            leadingLines(item);
            Expr e = (Expr) item;
            // 前後のコメントはここで行として書く（expr に二重に書かせない）
            boolean parens = precedence(e) < P_ASSIGN;
            if (parens) write("(");
            exprCore(e);
            if (!e.dangling().isEmpty() && !handlesDangling(e)) {
                write(" ");
                danglingInline(e);
            }
            if (parens) write(")");
            if (i < items.size() - 1) write(",");
            trailingLines(item);
        }
        indent--;
        newline();
        write(close);
    }

    /** {@code i} 番目の {@code a < b} の後に、型の引数の終わりと読める {@code c > d} があるか（最初の要素では、その後に続きがあるときだけ）。 */
    private static boolean closesAngle(List<Expr> elements, int i) {
        for (int j = i + 1; j < elements.size(); j++) {
            boolean closes = elements.get(j) instanceof Binary b && (b.op.equals(">") || b.op.equals(">>"));
            if (closes && !(i == 0 && j == elements.size() - 1)) return true;
        }
        return false;
    }

    private void lambda(Lambda l) {
        if (l.async) write("async ");
        boolean bare = l.params.size() == 1 && l.params.get(0).type == null && l.params.get(0).defaultValue == null
                && !l.params.get(0).hasComments();
        if (bare) expr(l.params.get(0).name, P_PRIMARY);
        else params(l, l.params);
        write(" => ");
        if (l.body instanceof Block b) {
            leadingInline(b);
            block(b);
            trailingInline(b);
        } else {
            expr((Expr) l.body, P_ASSIGN);
        }
    }

    private void params(Node owner, List<Param> params) {
        write("(");
        if (params.isEmpty() && owner instanceof Lambda) danglingInline(owner);
        for (int i = 0; i < params.size(); i++) {
            if (i > 0) write(", ");
            Param p = params.get(i);
            leadingInline(p);
            if (p.type != null) {
                type(p.type);
                write(" ");
            }
            expr(p.name, P_PRIMARY);
            if (p.defaultValue != null) {
                write(" = ");
                expr(p.defaultValue, P_ASSIGN);
            }
            trailingInline(p);
        }
        write(")");
    }

    // ==================================================================
    // 型
    // ==================================================================

    private void type(TypeNode t) {
        leadingInline(t);
        switch (t) {
            case NamedType n -> {
                write(n.name);
                if (!n.args.isEmpty()) {
                    write("<");
                    for (int i = 0; i < n.args.size(); i++) {
                        if (i > 0) write(", ");
                        type(n.args.get(i));
                    }
                    write(">");
                }
            }
            case TupleType t2 -> {
                write("(");
                for (int i = 0; i < t2.elements.size(); i++) {
                    if (i > 0) write(", ");
                    TupleElement el = t2.elements.get(i);
                    leadingInline(el);
                    type(el.type);
                    if (el.name != null) {
                        write(" ");
                        expr(el.name, P_PRIMARY);
                    }
                    trailingInline(el);
                }
                write(")");
            }
            case ArrayType a -> {
                type(a.element);
                write("[]");
            }
            case NullableType n -> {
                type(n.inner);
                write("?");
            }
            case LiteralType l -> write(quote(l.value));
            case ObservedType o -> {
                write("observe ");
                type(o.inner);
            }
            case FunctionSig f -> {
                if (!f.typeParams.isEmpty()) {
                    write("<");
                    for (int i = 0; i < f.typeParams.size(); i++) {
                        if (i > 0) write(", ");
                        write(f.typeParams.get(i).name);
                    }
                    write("> ");
                }
                type(f.result);
                write(" (");
                for (int i = 0; i < f.params.size(); i++) {
                    if (i > 0) write(", ");
                    typeMember(f.params.get(i));
                }
                write(")");
            }
            case ObjectType o -> {
                write("{ ");
                for (TypeMember m : o.members) {
                    typeMember(m);
                    write("; ");
                }
                write("}");
            }
        }
        if (!t.dangling().isEmpty()) {
            write(" ");
            danglingInline(t);
        }
        trailingInline(t);
    }

    private void typeMember(TypeMember m) {
        leadingInline(m);
        if (m.rest) write("params ");
        type(m.type);
        write(" ");
        write(m.name);
        if (m.optional) write(" = null");
        trailingInline(m);
    }

    /** 二重引用符の文字列リテラル（C# のエスケープ）。 */
    public static String quote(String value) {
        return quote(value, '"');
    }

    /** 文字のリテラル（{@code 'a'}・{@code '\n'}。PC-6h）。組にならないサロゲートは {@code \}{@code uXXXX} で書く。 */
    public static String quote(char value) {
        return Character.isSurrogate(value) ? String.format("'\\u%04X'", (int) value) : quote(String.valueOf(value), '\'');
    }

    private static String quote(String value, char mark) {
        StringBuilder sb = new StringBuilder(value.length() + 2).append(mark);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == mark) {
                sb.append('\\').append(c);
                continue;
            }
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\0' -> sb.append("\\0");
                case '\u0007' -> sb.append("\\a");
                case '\u000B' -> sb.append("\\v");
                case '\u2028', '\u2029', '\u0085' -> sb.append(String.format("\\u%04X", (int) c));
                default -> {
                    if (c < 0x20 || c == 0x7F) sb.append(String.format("\\u%04X", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append(mark).toString();
    }
}
