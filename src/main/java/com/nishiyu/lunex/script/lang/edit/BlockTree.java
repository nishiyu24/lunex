package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Ast.*;
import com.nishiyu.lunex.script.lang.syntax.Comment;
import com.nishiyu.lunex.script.lang.syntax.Parser;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ブロック編集の足場（PL-5。DESIGN_PLAN.md B §8.4）: 構文木のノードの ID・親・文の並び（リスト）・コメントを含む範囲。
 *
 * <p>ID は構文木を前順（{@link Node#children()} の順）にたどった通し番号で、<b>その文字の版でだけ</b>意味を持つ。
 * 同じ文字からは同じ ID になる（ブラウザは表示に使った文字と一緒に ID を送り返す）。
 *
 * <p>文の並び（{@link StmtList}）は文を足す・動かす先で、{@code 持ち主の ID:役割} で指す。
 * <ul>
 *   <li>{@code PROGRAM}: 一番外側（{@code 0:body}）。{@code BLOCK}: {@code { … }} の中（{@code ブロックの ID:body}）。
 *       {@code CASE}: {@code case …:} の後（{@code 節の ID:body}）</li>
 *   <li>{@code SINGLE}: 括弧のない本体（{@code if (x) a();} の {@code a();}）。{@code 持ち主の ID:then}・{@code :else}・{@code :body}。
 *       2 つ目の文を足すと {@code { … }} で囲む。最後の文を除くと {@code {}} にする</li>
 * </ul>
 */
public final class BlockTree {

    /** 並びの種類。{@code PROGRAM} は一番外側（using とクラス）、{@code CLASS} はクラスと record（PC-6d）のメンバー（PC-1）。 */
    public enum ListKind { PROGRAM, CLASS, BLOCK, CASE, SINGLE }

    /** 文の並び 1 つ。{@code owner} は持ち主（{@code SINGLE} なら if・ループ）、{@code items} は文。 */
    public record StmtList(String ref, ListKind kind, Node owner, String role, List<Stmt> items) {
    }

    private final Parser.Result parsed;
    private final List<Node> nodes = new ArrayList<>();
    private final Map<Node, Integer> ids = new IdentityHashMap<>();
    private final Map<Node, Node> parents = new IdentityHashMap<>();
    private final Map<String, StmtList> lists = new LinkedHashMap<>();
    /** 文 → それを並べたリスト。 */
    private final Map<Stmt, StmtList> listOf = new IdentityHashMap<>();

    private BlockTree(Parser.Result parsed) {
        this.parsed = parsed;
        index(parsed.program());
        collectLists();
    }

    /** 構文が正しい文字から作る（構文エラーがあれば ID は作らない）。 */
    public static BlockTree of(Parser.Result parsed) {
        if (parsed.hasErrors()) throw new IllegalArgumentException("syntax errors");
        return new BlockTree(parsed);
    }

    public Parser.Result parsed() {
        return parsed;
    }

    public Source source() {
        return parsed.source();
    }

    public Program program() {
        return parsed.program();
    }

    public int size() {
        return nodes.size();
    }

    public boolean contains(Node n) {
        return ids.containsKey(n);
    }

    public int id(Node n) {
        Integer i = ids.get(n);
        if (i == null) throw new IllegalArgumentException("not in tree: " + n);
        return i;
    }

    /** ID のノード（範囲外なら null）。 */
    public Node node(int id) {
        return id >= 0 && id < nodes.size() ? nodes.get(id) : null;
    }

    public Node parent(Node n) {
        return parents.get(n);
    }

    public StmtList list(String ref) {
        return lists.get(ref);
    }

    public List<StmtList> lists() {
        return List.copyOf(lists.values());
    }

    /** 文を並べたリスト（並びの中にない文なら null。{@code for (…;…;…)} の初期化など）。 */
    public StmtList listOf(Stmt s) {
        return listOf.get(s);
    }

    /** {@code inner} が {@code outer} 自身かその子孫か。 */
    public boolean within(Node inner, Node outer) {
        for (Node n = inner; n != null; n = parents.get(n)) if (n == outer) return true;
        return false;
    }

    /** 前のコメント・後ろのコメントを含めた範囲（文を消す・動かすときの範囲）。 */
    public static Span fullSpan(Node n) {
        int start = n.span().start();
        int end = n.span().end();
        for (Comment c : n.leading()) start = Math.min(start, c.span().start());
        for (Comment c : n.trailing()) end = Math.max(end, c.span().end());
        return new Span(start, end);
    }

    // ==========================================
    // 作る
    // ==========================================

    private void index(Program program) {
        // 深い木でもスタックを溢れさせない（前順を保つため、子は逆順に積む）
        Deque<Node> stack = new ArrayDeque<>();
        stack.push(program);
        while (!stack.isEmpty()) {
            Node n = stack.pop();
            ids.put(n, nodes.size());
            nodes.add(n);
            List<Node> children = n.children();
            for (int i = children.size() - 1; i >= 0; i--) {
                Node c = children.get(i);
                parents.put(c, n);
                stack.push(c);
            }
        }
    }

    private void collectLists() {
        for (Node n : nodes) {
            switch (n) {
                case Program p -> add(p, "body", ListKind.PROGRAM, p.body);
                case ClassDecl c -> add(c, "members", ListKind.CLASS, c.members);
                case RecordDecl r -> {
                    if (r.hasBody()) add(r, "members", ListKind.CLASS, r.members);
                }
                case Block b -> add(b, "body", ListKind.BLOCK, b.body);
                case SwitchCase c -> add(c, "body", ListKind.CASE, c.body);
                case If i -> {
                    single(i, "then", i.then);
                    if (i.otherwise != null) single(i, "else", i.otherwise);
                }
                case While w -> single(w, "body", w.body);
                case DoWhile d -> single(d, "body", d.body);
                case For f -> single(f, "body", f.body);
                case ForEach f -> single(f, "body", f.body);
                default -> {
                }
            }
        }
    }

    private void single(Node owner, String role, Stmt body) {
        if (body instanceof Block) return; // ブロックの中身が並び
        add(owner, role, ListKind.SINGLE, List.of(body));
    }

    private void add(Node owner, String role, ListKind kind, List<Stmt> items) {
        String ref = id(owner) + ":" + role;
        StmtList l = new StmtList(ref, kind, owner, role, items);
        lists.put(ref, l);
        for (Stmt s : items) listOf.put(s, l);
    }

    /** 文の本体（if の then など）が並びとして指すリスト（ブロックならその中身、文なら SINGLE）。 */
    public StmtList bodyList(Node owner, String role, Stmt body) {
        if (body instanceof Block b) return lists.get(id(b) + ":body");
        return lists.get(id(owner) + ":" + role);
    }

    /** 構文木のノードの種類の名前（表示・試験用）。 */
    public static String kindName(Node n) {
        return n.getClass().getSimpleName();
    }

    /** 名前だけを書く位置（宣言の名前・項目の名前・名前付き引数の名前）の識別子か。括弧で囲めず、識別子しか置けない。 */
    public boolean isNamePosition(Node n) {
        if (!(n instanceof Ident id)) return false;
        Node p = parent(n);
        return switch (p) {
            case Declarator d -> d.name == id;
            case Ast.Param prm -> prm.name == id;
            case FunctionDecl f -> f.name == id;
            case ClassDecl c -> c.name == id;
            case EnumDecl e -> e.name == id;
            case EnumMember m -> m.name == id;
            case RecordDecl r -> r.name == id;
            case WithInit i -> i.name == id;
            case UsingDirective u -> u.name == id;
            case ForEach f -> f.name == id;
            case DeclExpr d -> d.name == id;
            case TupleElement t -> t.name == id;
            case CatchClause c -> c.name == id;
            case Member m -> m.property == id;
            case NamedArg na -> na.name == id;
            case TypePattern tp -> tp.designation == id;
            case New nw -> nw.callee == id;
            case null, default -> false;
        };
    }
}
