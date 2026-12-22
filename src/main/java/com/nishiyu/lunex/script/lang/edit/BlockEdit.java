package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Ast.*;
import com.nishiyu.lunex.script.lang.syntax.Comment;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Lexer;
import com.nishiyu.lunex.script.lang.syntax.Parser;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * ブロックの操作（PL-5。{@code script_apply}）: 文の追加・移動・削除と、ノードの書き換え。
 *
 * <p>操作は表示に使った文字（その版の ID）に対して行い、文字の差し替えとして当てる。当てた結果を構文解析し、
 * 構文が正しければ正規形に書式化して返す（保存の正本は書式化したソース。§8.1）。コメントは文字に残るので、
 * 付いた文と一緒に動き、消した文のコメントだけが消える。構文が壊れる操作は当てずに理由を返す（入力中の文字は変えない）。
 *
 * <p>書き込む文字は先に形を確かめる: 文を足す・置き換えるなら文だけ、式を置き換えるなら式 1 つ（演算の途中なら括弧で囲む。
 * 正規形では要らない括弧は消える）、名前の位置なら識別子 1 つ。これで、書き込んだ文字が前後の文や式とつながって
 * 別の構造になることを防ぐ。
 */
public final class BlockEdit {

    public sealed interface Op permits Insert, Delete, Move, Replace, Shift {
    }

    /** 文の並び {@code list} の {@code index} 番目の前に文（複数可）を足す。{@code index} が数と同じなら末尾。 */
    public record Insert(String list, int index, String code) implements Op {
    }

    /** 文を消す（付いたコメントも消える）。 */
    public record Delete(int node) implements Op {
    }

    /** 文を別の並びへ動かす。{@code index} は動かす前の並びでの位置（動かす文の前後なら何も変わらない）。 */
    public record Move(int node, String list, int index) implements Op {
    }

    /** ノード（式・文・型・名前）を文字で置き換える（付いたコメントは残る）。 */
    public record Replace(int node, String code) implements Op {
    }

    /**
     * 式を別の欄へ動かす（PI-0）。{@code target} の式を {@code node} の式で置き換え、{@code node} のあった所には {@code filler} を置く
     * （C# の欄は空にできない）。{@code node} が {@code target} の中にあれば、{@code target} ごと入れ替わる（{@code filler} は使わない）。
     */
    public record Shift(int node, int target, String filler) implements Op {
    }

    /** 結果。成功なら {@code text}（正規形）。失敗なら {@code reason} と、構文の誤りなら {@code diagnostics}（当てた後の文字の位置）。 */
    public record Result(String text, String reason, String detail, List<Diagnostic> diagnostics, String attempted) {
        public boolean ok() {
            return text != null;
        }

        static Result ok(String text) {
            return new Result(text, null, null, List.of(), null);
        }

        static Result fail(String reason, String detail) {
            return new Result(null, reason, detail, List.of(), null);
        }
    }

    /** 失敗の理由。 */
    public static final String UNKNOWN_NODE = "unknown_node";
    public static final String UNKNOWN_LIST = "unknown_list";
    public static final String BAD_INDEX = "bad_index";
    public static final String BAD_TARGET = "bad_target";
    public static final String NOT_STATEMENT = "not_statement";
    public static final String NOT_EDITABLE = "not_editable";
    public static final String BAD_CODE = "bad_code";
    public static final String SYNTAX = "syntax";

    private static final Pattern IDENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final String CHECK_FN = "__lunex_block_check__";

    private final BlockTree tree;
    private final String text;
    private final List<Splice> splices = new ArrayList<>();

    /** {@code placed} は書き込んだ式（型が合うかを、置いた後の文字で確かめる。PI-0）。 */
    private record Splice(int start, int end, String text, boolean placed) {
        Splice(int start, int end, String text) {
            this(start, end, text, false);
        }
    }

    /**
     * 操作を当てた途中の結果。{@code parsed} は書式化する前の文字の構文木（変わらないか、拒んだなら null）、{@code placed} はその文字での
     * 書き込んだ式の範囲（式を書き込む操作でなければ null）。
     */
    record Attempt(Result result, Parser.Result parsed, Span placed) {
    }

    private static final class Failed extends RuntimeException {
        final String reason;

        Failed(String reason, String detail) {
            super(detail, null, false, false);
            this.reason = reason;
        }
    }

    /**
     * {@code Task} を返す API を置く操作（PK-1）。待てる所（{@code async} の関数の中）なら {@code await} を付ける。待てない所では付けず、
     * ブロックのラベルに「待たずに始める」と出る。文の追加と式の置き換えのほかは、そのまま返す。
     */
    public static Op awaiting(BlockTree tree, Op op) {
        return switch (op) {
            case Insert i when i.code() != null && tree.list(i.list()) != null && canAwait(tree, tree.list(i.list()).owner()) ->
                    new Insert(i.list(), i.index(), "await " + i.code());
            case Replace r when r.code() != null && tree.node(r.node()) != null && !(tree.parent(tree.node(r.node())) instanceof Await)
                    && canAwait(tree, tree.parent(tree.node(r.node()))) -> new Replace(r.node(), "await " + r.code());
            default -> op;
        };
    }

    private static boolean canAwait(BlockTree tree, Node at) {
        for (Node p = at; p != null; p = tree.parent(p)) {
            if (p instanceof Lambda l) return l.async;
            if (p instanceof FunctionDecl f) return f.async;
        }
        return false;
    }

    private BlockEdit(BlockTree tree) {
        this.tree = tree;
        this.text = tree.source().text();
    }

    /** 操作を当てる。 */
    public static Result apply(BlockTree tree, Op op) {
        return attempt(tree, op).result();
    }

    static Attempt attempt(BlockTree tree, Op op) {
        BlockEdit e = new BlockEdit(tree);
        try {
            switch (op) {
                case Insert ins -> e.insert(ins);
                case Delete del -> e.delete(del);
                case Move mv -> e.move(mv);
                case Replace rep -> e.replace(rep);
                case Shift sh -> e.shift(sh);
            }
        } catch (Failed f) {
            return new Attempt(Result.fail(f.reason, f.getMessage()), null, null);
        }
        return e.finish();
    }

    // ==========================================
    // 操作
    // ==========================================

    private void insert(Insert ins) {
        BlockTree.StmtList list = list(ins.list());
        if (ins.index() < 0 || ins.index() > list.items().size()) throw new Failed(BAD_INDEX, String.valueOf(ins.index()));
        String code = statements(ins.code(), list.kind(), false);
        insertAt(list, ins.index(), code, null);
    }

    private void delete(Delete del) {
        Stmt s = statement(del.node());
        BlockTree.StmtList list = tree.listOf(s);
        splices.add(removal(s, list));
    }

    private void move(Move mv) {
        Stmt s = statement(mv.node());
        BlockTree.StmtList from = tree.listOf(s);
        BlockTree.StmtList to = list(mv.list());
        if (mv.index() < 0 || mv.index() > to.items().size()) throw new Failed(BAD_INDEX, String.valueOf(mv.index()));
        if (tree.within(to.owner(), s)) throw new Failed(BAD_TARGET, "into itself");
        int at = from.items().indexOf(s);
        if (from == to && (mv.index() == at || mv.index() == at + 1)) return; // 同じ位置
        Span full = BlockTree.fullSpan(s);
        String moved = text.substring(full.start(), full.end());
        Splice removal = removal(s, from);
        insertAt(to, mv.index(), moved, removal);
    }

    private void replace(Replace rep) {
        Node n = tree.node(rep.node());
        if (n == null) throw new Failed(UNKNOWN_NODE, String.valueOf(rep.node()));
        Span span = n.span();
        String code;
        switch (n) {
            case Stmt s -> {
                if (s instanceof ErrorStmt) throw new Failed(NOT_EDITABLE, "error");
                code = statements(rep.code(), tree.listOf(s) != null ? tree.listOf(s).kind() : BlockTree.ListKind.BLOCK, true);
            }
            case Expr e -> {
                if (tree.isNamePosition(e)) code = name(rep.code());
                else code = expressionAt(e, rep.code());
            }
            case Ast.Pattern p -> code = pattern(rep.code(), tree.parent(p) instanceof Ast.Pattern);
            case TypeNode t -> code = type(rep.code());
            default -> throw new Failed(NOT_EDITABLE, BlockTree.kindName(n));
        }
        splices.add(new Splice(span.start(), span.end(), closed(code, span.end()), n instanceof Expr));
    }

    private void shift(Shift sh) {
        Expr from = slotted(sh.node());
        Expr to = slotted(sh.target());
        if (tree.within(to, from)) throw new Failed(BAD_TARGET, "into itself");
        String moved = text.substring(from.span().start(), from.span().end());
        splices.add(new Splice(to.span().start(), to.span().end(), expressionAt(to, moved), true));
        if (!tree.within(from, to)) splices.add(new Splice(from.span().start(), from.span().end(), expressionAt(from, sh.filler())));
    }

    /** 欄にある式（名前だけを書く位置は除く）。 */
    private Expr slotted(int id) {
        Node n = tree.node(id);
        if (n == null) throw new Failed(UNKNOWN_NODE, String.valueOf(id));
        if (!(n instanceof Expr e) || tree.isNamePosition(e)) throw new Failed(NOT_EDITABLE, BlockTree.kindName(n));
        return e;
    }

    // ==========================================
    // 位置
    // ==========================================

    private BlockTree.StmtList list(String ref) {
        BlockTree.StmtList l = ref == null ? null : tree.list(ref);
        if (l == null) throw new Failed(UNKNOWN_LIST, String.valueOf(ref));
        return l;
    }

    private Stmt statement(int id) {
        Node n = tree.node(id);
        if (n == null) throw new Failed(UNKNOWN_NODE, String.valueOf(id));
        if (!(n instanceof Stmt s) || tree.listOf(s) == null) throw new Failed(NOT_STATEMENT, BlockTree.kindName(n));
        return s;
    }

    /** 文を除く差し替え。括弧のない本体の唯一の文なら {@code {}} にする（本体を空にはできない）。 */
    private Splice removal(Stmt s, BlockTree.StmtList list) {
        Span full = BlockTree.fullSpan(s);
        return new Splice(full.start(), full.end(), list.kind() == BlockTree.ListKind.SINGLE ? "{}" : "");
    }

    /**
     * 並びの {@code index} 番目の前に {@code code} を足す。{@code removal} は同じ操作で除く文（移動のとき）。
     * 括弧のない本体へ足すときは、本体を {@code { … }} で囲む（除く文がその中にあれば、除いた後の文字で囲む）。
     */
    private void insertAt(BlockTree.StmtList list, int index, String code, Splice removal) {
        List<Stmt> items = list.items();
        if (list.kind() == BlockTree.ListKind.SINGLE) {
            Stmt only = items.get(0);
            Span w = BlockTree.fullSpan(only);
            String inner;
            if (removal != null && removal.start() >= w.start() && removal.end() <= w.end()) {
                inner = text.substring(w.start(), removal.start()) + removal.text() + text.substring(removal.end(), w.end());
                removal = null;
            } else {
                inner = text.substring(w.start(), w.end());
            }
            String body = index == 0 ? code + "\n" + inner : inner + "\n" + code;
            splices.add(new Splice(w.start(), w.end(), "{\n" + body + "\n}"));
        } else if (!items.isEmpty()) {
            if (index < items.size()) {
                int p = BlockTree.fullSpan(items.get(index)).start();
                splices.add(new Splice(p, p, code + "\n"));
            } else {
                int p = endOf(list);
                splices.add(new Splice(p, p, "\n" + closed(code, p)));
            }
        } else {
            int p = emptyListPoint(list);
            String prefix = list.kind() == BlockTree.ListKind.PROGRAM && p == 0 ? "" : "\n";
            splices.add(new Splice(p, p, prefix + code + "\n"));
        }
        if (removal != null) splices.add(removal);
    }

    /**
     * {@code at} の前に置く文字。行末のコメント（{@code //}）で終わり、同じ行に続きがあれば（{@code => { a(); }} の閉じ括弧など）、
     * 続きがコメントに飲み込まれないように改行を足す。
     */
    private String closed(String code, int at) {
        if (code.indexOf("//", code.lastIndexOf('\n') + 1) < 0) return code;
        int eol = text.indexOf('\n', at);
        return text.substring(at, eol < 0 ? text.length() : eol).isBlank() ? code : code + "\n";
    }

    /**
     * 空でない並びの末尾に足す位置。{@code case} の最後の文の行末のコメントは、文でなく {@code case} に付く（範囲の終わりが同じなので、外側に付く）。
     * その手前に足すと、足した文の行末のコメントとつながって 1 つになるので、同じ行のコメントの後ろに足す。
     */
    private int endOf(BlockTree.StmtList list) {
        int end = BlockTree.fullSpan(list.items().get(list.items().size() - 1)).end();
        if (list.kind() != BlockTree.ListKind.CASE) return end;
        for (Comment c : list.owner().trailing()) {
            if (c.span().start() < end) continue;
            if (tree.source().newlinesBetween(end, c.span().start()) > 0) break;
            end = c.span().end();
        }
        return end;
    }

    /** 空の並びに足す位置（ブロックなら {@code {} の直後、節なら {@code :} の直後、一番外側なら末尾）。 */
    private int emptyListPoint(BlockTree.StmtList list) {
        return switch (list.kind()) {
            case PROGRAM -> text.length();
            case CLASS -> {
                if (list.owner() instanceof RecordDecl r) yield r.bodyStart + 1;
                ClassDecl c = (ClassDecl) list.owner();
                int from = c.base != null ? c.base.span().end() : c.name.span().end();
                int open = text.indexOf('{', from);
                if (open < 0 || open >= c.span().end()) throw new Failed(BAD_TARGET, "class");
                yield open + 1;
            }
            case BLOCK -> list.owner().span().start() + 1;
            case CASE -> {
                SwitchCase c = (SwitchCase) list.owner();
                int from = c.guard != null ? c.guard.span().end()
                        : c.pattern != null ? c.pattern.span().end() : c.span().start() + "default".length();
                int colon = text.indexOf(':', from);
                if (colon < 0 || colon >= c.span().end() + 1) throw new Failed(BAD_TARGET, "case");
                yield colon + 1;
            }
            case SINGLE -> throw new IllegalStateException();
        };
    }

    // ==========================================
    // 書き込む文字の形
    // ==========================================

    /**
     * 置く先の並びに合う文だけからなる文字か（一番外側なら using とクラス、クラスならメンバー、ほかは文）。
     * {@code exactlyOne} なら文 1 つ。
     */
    private static String statements(String code, BlockTree.ListKind kind, boolean exactlyOne) {
        if (code == null) throw new Failed(BAD_CODE, "empty");
        boolean topLevel = kind == BlockTree.ListKind.PROGRAM;
        boolean member = kind == BlockTree.ListKind.CLASS;
        // break・continue・await は置く先で確かめる（形を見るときは async の関数のループの中に置く）
        String wrapped = topLevel ? code
                : member ? "class " + CHECK_FN + " {\n" + code + "\n}"
                : "async Task " + CHECK_FN + "() {\nwhile (true) {\n" + code + "\n}\n}";
        Parser.Result r = Parser.parse(wrapped);
        if (r.hasErrors()) throw new Failed(BAD_CODE, firstMessage(r));
        List<Stmt> body = r.program().body;
        if (member) {
            if (body.size() != 1 || !(body.get(0) instanceof ClassDecl c)) throw new Failed(BAD_CODE, "not members");
            body = c.members;
        } else if (!topLevel) {
            if (body.size() != 1 || !(body.get(0) instanceof FunctionDecl f) || !(f.body instanceof Block b) || b.body.size() != 1
                    || !(b.body.get(0) instanceof While w) || !(w.body instanceof Block wb)) {
                throw new Failed(BAD_CODE, "not statements");
            }
            body = wb.body;
        }
        if (body.isEmpty()) throw new Failed(BAD_CODE, "no statement");
        if (exactlyOne && body.size() != 1) throw new Failed(BAD_CODE, "one statement expected");
        return code.strip();
    }

    /** 式 {@code at} の場所に置ける式か（{@code [ ]} の中・範囲の端・{@code nameof} の中には、ほかの場所と違う形を書ける。PC-6h）。 */
    private String expressionAt(Expr at, String code) {
        Node parent = tree.parent(at);
        for (Node p = parent; p instanceof Member || p instanceof NameOf; p = tree.parent(p)) {
            if (p instanceof NameOf) return shaped("nameof(", code, ")", NameOf.class);
        }
        if (parent instanceof Index i && i.index == at) return shaped(CHECK_FN + "[", code, "]", Index.class);
        if (parent instanceof RangeExpr && code != null && code.strip().startsWith("^")) {
            String s = shaped(CHECK_FN + "[", code, "]", Index.class);
            // ^1 だけ（^1..^2 の範囲や、^1 で始まる別の式は端に置けない）
            if (!(indexOf(s) instanceof FromEnd)) throw new Failed(BAD_CODE, "one end of a range expected");
            return s;
        }
        return expression(code, parent instanceof Expr || parent instanceof Ast.Pattern);
    }

    /** {@code before code after} が {@code shape} の式 1 つになるか（括弧で囲まずに置く）。 */
    private static String shaped(String before, String code, String after, Class<? extends Expr> shape) {
        if (code == null || code.isBlank()) throw new Failed(BAD_CODE, "empty");
        if (!shape.isInstance(argument(before + "\n" + code + "\n" + after))) throw new Failed(BAD_CODE, "one expression expected");
        return code.strip();
    }

    private static Expr indexOf(String code) {
        return argument(CHECK_FN + "[\n" + code + "\n]") instanceof Index i ? i.index : null;
    }

    /** 式 1 つとして読む（1 つでなければ null）。 */
    private static Expr argument(String code) {
        Parser.Result r = Parser.parse("async Task " + CHECK_FN + "() {\n" + CHECK_FN + "(\n" + code + "\n);\n}");
        if (r.hasErrors()) throw new Failed(BAD_CODE, firstMessage(r));
        List<Stmt> body = r.program().body;
        return body.size() == 1 && body.get(0) instanceof FunctionDecl f && f.body instanceof Block b && b.body.size() == 1
                && b.body.get(0) instanceof ExprStmt es && es.expr instanceof Call c && c.args.size() == 1 ? c.args.get(0) : null;
    }

    /** 式 1 つか。{@code inOperator} なら括弧で囲む（前後の演算子と結び付かないように）。 */
    private static String expression(String code, boolean inOperator) {
        if (code == null || code.isBlank()) throw new Failed(BAD_CODE, "empty");
        Parser.Result r = Parser.parse("async Task " + CHECK_FN + "() {\n" + CHECK_FN + "(\n" + code + "\n);\n}");
        if (r.hasErrors()) throw new Failed(BAD_CODE, firstMessage(r));
        List<Stmt> body = r.program().body;
        boolean single = body.size() == 1 && body.get(0) instanceof FunctionDecl f && f.body instanceof Block b
                && b.body.size() == 1 && b.body.get(0) instanceof ExprStmt es && es.expr instanceof Call c && c.args.size() == 1;
        if (!single) throw new Failed(BAD_CODE, "one expression expected");
        String s = code.strip();
        // 点でつないだ名前は囲まない（どこでも 1 つの値で、(a.b)(c) は C# と同じく型変換と読まれる。PC-7）
        return inOperator && !s.matches("\\w+(\\.\\w+)*") ? "(" + s + ")" : s;
    }

    /** 式 1 つでなければ、その理由（正しければ null。PK-3）。 */
    static String expressionProblem(String code) {
        try {
            expression(code, false);
            Expr e = argument(code);
            return e instanceof NamedArg || e instanceof OutArg || e instanceof DeclExpr ? "one expression expected" : null;
        } catch (Failed f) {
            return f.getMessage();
        }
    }

    /** パターン 1 つか（PC-6b）。{@code inPattern} なら括弧で囲む（前後の and・or と結び付かないように）。 */
    private static String pattern(String code, boolean inPattern) {
        if (code == null || code.isBlank()) throw new Failed(BAD_CODE, "empty");
        Parser.Result r = Parser.parse("async Task " + CHECK_FN + "() {\n" + CHECK_FN + "(\nnull is " + code + "\n);\n}");
        if (r.hasErrors()) throw new Failed(BAD_CODE, firstMessage(r));
        List<Stmt> body = r.program().body;
        boolean single = body.size() == 1 && body.get(0) instanceof FunctionDecl f && f.body instanceof Block b
                && b.body.size() == 1 && b.body.get(0) instanceof ExprStmt es && es.expr instanceof Call c && c.args.size() == 1
                && c.args.get(0) instanceof IsPattern ip && !ip.parenthesized;
        if (!single) throw new Failed(BAD_CODE, "one pattern expected");
        String s = code.strip();
        return inPattern ? "(" + s + ")" : s;
    }

    /** 識別子 1 つ（オブジェクトの鍵なら文字列も可）。 */
    private static String name(String code) {
        String s = code == null ? "" : code.strip();
        if (IDENT.matcher(s).matches() && !Lexer.KEYWORDS.contains(s)) return s;
        throw new Failed(BAD_CODE, "name expected");
    }

    private static String type(String code) {
        String s = code == null ? "" : code.strip();
        List<Diagnostic> diags = new ArrayList<>();
        Ast.TypeNode t = Parser.parseType(s, false, diags);
        if (t == null || !diags.isEmpty()) throw new Failed(BAD_CODE, diags.isEmpty() ? "type expected" : diags.get(0).toString());
        return s;
    }

    private static String firstMessage(Parser.Result r) {
        return r.diagnostics().stream().filter(Diagnostic::isError).findFirst().map(d -> d.describe(r.source())).orElse("");
    }

    // ==========================================
    // 仕上げ
    // ==========================================

    private Attempt finish() {
        if (splices.isEmpty()) {
            return new Attempt(Result.ok(Formatter.format(tree.program())), null, null);
        }
        List<Splice> sorted = new ArrayList<>(splices);
        sorted.sort(Comparator.comparingInt(Splice::start).thenComparingInt(Splice::end));
        for (int i = 1; i < sorted.size(); i++) {
            Splice a = sorted.get(i - 1);
            Splice b = sorted.get(i);
            if (b.start() < a.end() || (b.start() == a.start() && a.end() > a.start() && b.end() > b.start())) {
                throw new IllegalStateException("overlapping splices " + a + " " + b);
            }
        }
        StringBuilder sb = new StringBuilder(text);
        for (int i = sorted.size() - 1; i >= 0; i--) {
            Splice s = sorted.get(i);
            sb.replace(s.start(), s.end(), s.text());
        }
        String attempted = sb.toString();
        Span placed = null;
        int delta = 0;
        for (Splice s : sorted) {
            if (s.placed()) placed = new Span(s.start() + delta, s.start() + delta + s.text().length());
            delta += s.text().length() - (s.end() - s.start());
        }
        Parser.Result r = Parser.parse(new Source(tree.source().name(), attempted));
        if (r.hasErrors()) {
            List<Diagnostic> errors = r.diagnostics().stream().filter(Diagnostic::isError).toList();
            return new Attempt(new Result(null, SYNTAX, firstMessage(r), errors, attempted), null, null);
        }
        return new Attempt(Result.ok(Formatter.format(r.program())), r, placed);
    }
}
