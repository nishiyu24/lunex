package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.check.CheckResult;
import com.nishiyu.lunex.script.lang.check.Symbol;
import com.nishiyu.lunex.script.lang.decl.BlockForm;
import com.nishiyu.lunex.script.lang.decl.StandardBlocks;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Ast.*;
import com.nishiyu.lunex.script.lang.syntax.Comment;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * ブロック表示の表示用データ（PL-5。DESIGN_PLAN.md B §8.4）。ブロックの形・引数欄・変数の札・診断の付け先は Java が決め、
 * ブラウザは描くだけにする（Java と別の型判定やコード生成をブラウザに置かない）。
 *
 * <p>1 つのブロック（{@link View}）は行の並びで、行は部品（{@link Part}）の並び。部品は
 * 文字（{@link Text}）、書き換えられる名前（{@link Name}）、式の欄（{@link Slot}）、文の並び（{@link Body}）、
 * 変数の札（{@link Var}。宣言した名前と、それを参照できる範囲）。
 * 範囲（{@code start}・{@code end}）は表示に使った文字の添字（UTF-16）で、ブラウザは同じ文字から欄の文字を切り出す。
 * 構文の全部を表せる（専用の形がない書き方はない）。コメントは付いたブロックに残す。
 */
public final class BlockView {

    /**
     * ブロック 1 つ。{@code rows} はコードの形、{@code caption} はラベルの形（PK-1。なければ null で、コードの形だけ）。{@code shape} は形、
     * {@code type} は式の型の表示（文なら null）。
     */
    public record View(int id, String kind, String category, BlockShape shape, int start, int end, boolean statement, List<List<Part>> rows,
                       List<String> leading, List<String> trailing, List<String> dangling, String type, BlockCaption caption) {
    }

    public sealed interface Part permits Text, Name, Slot, Body, Var {
    }

    /** 文字。{@code style} は {@code kw}（予約語）・{@code op}（演算子）・{@code punct}・{@code lit}（値）。 */
    public record Text(String text, String style) implements Part {
    }

    /**
     * 書き換えられる名前・型・値（{@code node} のノードを文字で置き換える）。{@code role} は {@code ref}（名前の参照）・
     * {@code callee}（呼ぶ関数）・{@code member}・{@code type}・{@code key}・{@code lit}。
     */
    public record Name(String text, int node, String role) implements Part {
    }

    /** 式（または for の初期化の文）を置く欄。{@code child} が null なら空（{@code return;} の値など）。 */
    public record Slot(String role, View child) implements Part {
    }

    /** 文の並び（{@link BlockTree.StmtList} の {@code ref}）。 */
    public record Body(String role, String list, List<View> items) implements Part {
    }

    /**
     * 変数の札（宣言した名前）。{@code from}〜{@code to} が参照できる範囲（宣言の後からブロックの終わりまで、引数なら本体）。
     * ブラウザは札を欄へ運ぶとき、範囲の外の欄には置かせない（置いた後の誤りは型検査が出す）。
     */
    public record Var(String name, int node, String kind, String type, int from, int to) implements Part {
    }

    private final BlockTree tree;
    private final CheckResult check;
    private final String text;
    private final BlockCaptions captions;
    /** 受け手だけのブロック（{@code rows} には出ない）を作っている間は、ブロックにしたノードに数えない。 */
    private int detached;
    /** ブロックにしたノードの ID（1 回目に集める）。 */
    private final java.util.Set<Integer> viewIds = new java.util.HashSet<>();
    /** ブロックにならないノード（型・宣言の名前・名前だけの式の途中など）のコメント → 最も近い外側のブロックの ID。 */
    private final java.util.Map<Integer, List<String>> forwarded = new java.util.HashMap<>();

    private BlockView(BlockTree tree, CheckResult check, Map<String, List<BlockForm>> forms, String all) {
        this.tree = tree;
        this.check = check;
        this.text = tree.source().text();
        this.captions = new BlockCaptions(tree, check, forms, all, e -> {
            detached++;
            try {
                return expr(e);
            } finally {
                detached--;
            }
        });
    }

    /**
     * 一番外側（{@code Program}）のブロック。{@code check} は型の表示と名前の種類に使う（null なら付けない）。
     * ブロックにならないノードに付いたコメントは、最も近い外側のブロックの「中のコメント」に足す（表示から消さない）。
     */
    public static View build(BlockTree tree, CheckResult check) {
        return build(tree, check, StandardBlocks.FORMS);
    }

    /** {@code forms} は API のラベル（{@code 入れ物.名前} → 呼び方ごとの形）。 */
    public static View build(BlockTree tree, CheckResult check, Map<String, List<BlockForm>> forms) {
        return build(tree, check, forms, tree.source().text());
    }

    /** {@code all} は、使う補助クラスのファイルもつないだ文字（補助クラスの自作ブロックのラベルを読む。PC-7c）。 */
    public static View build(BlockTree tree, CheckResult check, Map<String, List<BlockForm>> forms, String all) {
        BlockView first = new BlockView(tree, check, forms, all);
        first.program(tree.program());
        BlockView second = new BlockView(tree, check, forms, all);
        for (int i = 0; i < tree.size(); i++) {
            Node n = tree.node(i);
            if (!n.hasComments() || first.viewIds.contains(i)) continue;
            Node owner = tree.parent(n);
            while (owner != null && !first.viewIds.contains(tree.id(owner))) owner = tree.parent(owner);
            int ownerId = owner == null ? 0 : tree.id(owner);
            List<String> list = second.forwarded.computeIfAbsent(ownerId, k -> new ArrayList<>());
            list.addAll(comments(n.leading()));
            list.addAll(comments(n.trailing()));
            list.addAll(comments(n.dangling()));
        }
        return second.program(tree.program());
    }

    /** 診断の付け先: 範囲を含む最も内側のノードの ID（どれにも含まれなければ 0 = プログラム）。 */
    public static int nodeOf(BlockTree tree, Diagnostic d) {
        Span s = d.span();
        int best = 0;
        int bestLen = Integer.MAX_VALUE;
        for (int i = 0; i < tree.size(); i++) {
            Span n = tree.node(i).span();
            boolean contains = s.length() == 0 ? n.start() <= s.start() && s.start() < Math.max(n.end(), n.start() + 1) : n.contains(s);
            if (contains && n.length() <= bestLen) {
                best = i;
                bestLen = n.length();
            }
        }
        return best;
    }

    // ==========================================
    // 共通
    // ==========================================

    private static final class Rows {
        final List<List<Part>> rows = new ArrayList<>();
        List<Part> row = new ArrayList<>();

        Rows add(Part p) {
            row.add(p);
            return this;
        }

        Rows kw(String s) {
            return add(new Text(s, "kw"));
        }

        Rows op(String s) {
            return add(new Text(s, "op"));
        }

        Rows punct(String s) {
            return add(new Text(s, "punct"));
        }

        /** 文の並びは 1 行を占める。 */
        Rows body(Body b) {
            newRow();
            row.add(b);
            newRow();
            return this;
        }

        void newRow() {
            if (!row.isEmpty()) rows.add(row);
            row = new ArrayList<>();
        }

        List<List<Part>> done() {
            newRow();
            return rows;
        }
    }

    private View view(Node n, String category, boolean statement, Rows r) {
        String type = null;
        Type t = !statement && n instanceof Expr && check != null ? check.typeOf(n) : null;
        if (t != null && t != Types.ERROR) type = Types.display(t);
        List<List<Part>> rows = r.done();
        BlockShape shape = switch (n) {
            case Stmt s -> BlockShape.ofStatement(tree, s, rows);
            case Expr e -> BlockShape.ofExpression(e, t);
            case Pattern p -> BlockShape.PATTERN;
            default -> BlockShape.C; // 一番外側
        };
        int id = tree.id(n);
        if (detached == 0) viewIds.add(id);
        List<String> dangling = comments(n.dangling());
        List<String> extra = forwarded.get(id);
        if (extra != null) {
            dangling = new ArrayList<>(dangling);
            dangling.addAll(extra);
        }
        return new View(id, BlockTree.kindName(n), category, shape, n.span().start(), n.span().end(), statement, rows,
                comments(n.leading()), comments(n.trailing()), dangling, type, captions.of(n, rows));
    }

    private static List<String> comments(List<Comment> cs) {
        if (cs.isEmpty()) return List.of();
        List<String> out = new ArrayList<>(cs.size());
        for (Comment c : cs) out.add(c.content());
        return out;
    }

    private String slice(Node n) {
        return text.substring(n.span().start(), n.span().end());
    }

    private View program(Program p) {
        Rows r = new Rows();
        r.body(body("body", tree.list(tree.id(p) + ":body")));
        return view(p, "program", true, r);
    }

    private Body body(String role, BlockTree.StmtList list) {
        List<View> items = new ArrayList<>();
        for (Stmt s : list.items()) items.add(stmt(s));
        return new Body(role, list.ref(), items);
    }

    private Body body(Node owner, String role, Stmt s) {
        return body(role, tree.bodyList(owner, role, s));
    }

    private Slot slot(String role, Expr e) {
        return new Slot(role, e == null ? null : expr(e));
    }

    private Name type(TypeNode t) {
        return new Name(slice(t), tree.id(t), "type");
    }

    // ==========================================
    // 文
    // ==========================================

    private View stmt(Stmt s) {
        Rows r = new Rows();
        String cat = "control";
        switch (s) {
            case UsingDirective u -> {
                cat = "module";
                r.kw("using").add(new Text(u.name.name, "lit"));
            }
            case ClassDecl c -> {
                cat = "class";
                modifiers(r, c.modifiers);
                r.kw("class").add(new Text(c.name.name, "lit"));
                if (c.base != null) r.punct(":").add(type(c.base));
                r.body(body("members", tree.list(tree.id(c) + ":members")));
            }
            case EnumDecl e -> {
                // enum（PC-6a）: 項目の名前は文字、値は式の欄
                cat = "class";
                modifiers(r, e.modifiers);
                r.kw("enum").add(new Text(e.name.name, "lit")).punct("{");
                for (int i = 0; i < e.members.size(); i++) {
                    EnumMember m = e.members.get(i);
                    if (!e.singleLine) r.newRow();
                    r.add(new Text(m.name.name, "lit"));
                    if (m.value != null) r.op("=").add(slot("value", m.value));
                    if (i < e.members.size() - 1) r.punct(",");
                }
                if (!e.singleLine) r.newRow();
                r.punct("}");
            }
            case RecordDecl d -> {
                // record（PC-6d）: 項目は引数と同じ形。本体があればクラスと同じ並び
                cat = "class";
                modifiers(r, d.modifiers);
                r.kw("record").add(new Text(d.name.name, "lit"));
                params(r, d.params, "field", d.hasBody() ? d.bodyStart : d.span().end(), d.span().end());
                if (d.hasBody()) r.body(body("members", tree.list(tree.id(d) + ":members")));
            }
            case VarDecl v -> {
                cat = "variable";
                modifiers(r, v.modifiers);
                varDecl(v, r);
            }
            case FunctionDecl f when f.property -> {
                // 式のプロパティ（PC-6i）: 値を読む名前なので、変数の仲間として見せる
                cat = "variable";
                modifiers(r, f.modifiers);
                r.add(type(f.returnType));
                r.add(new Var(f.name.name, tree.id(f.name), "field", typeOf(f.name), scopeOfFunction(f)[0], scopeOfFunction(f)[1]));
                r.op("=>").add(slot("body", (Expr) f.body));
            }
            case FunctionDecl f -> {
                cat = "function";
                if (f.block != null) {
                    r.punct("[").kw("Block").punct("(").add(new Name(slice(f.block.label), tree.id(f.block.label), "lit")).punct(")]");
                    r.newRow();
                }
                modifiers(r, f.modifiers);
                if (f.async) r.kw("async");
                r.add(type(f.returnType));
                r.add(new Var(f.name.name, tree.id(f.name), "function", typeOf(f.name), scopeOfFunction(f)[0], scopeOfFunction(f)[1]));
                params(r, f.params, f.body);
                if (f.body instanceof Block b) {
                    r.body(body("body", tree.list(tree.id(b) + ":body")));
                } else {
                    r.op("=>").add(slot("body", (Expr) f.body));
                }
            }
            case Return ret -> {
                r.kw("return");
                if (ret.value != null) r.add(slot("value", ret.value));
            }
            case If i -> {
                r.kw("if").add(slot("test", i.test));
                r.body(body(i, "then", i.then));
                if (i.otherwise != null) {
                    r.kw("else");
                    r.body(body(i, "else", i.otherwise));
                }
            }
            case Switch sw -> {
                r.kw("switch").add(slot("value", sw.discriminant));
                for (SwitchCase c : sw.cases) {
                    r.newRow();
                    if (c.pattern == null) {
                        r.kw("default");
                    } else {
                        r.kw("case").add(patternSlot("case", c.pattern));
                        if (c.guard != null) r.kw("when").add(slot("guard", c.guard));
                    }
                    r.body(body("body", tree.list(tree.id(c) + ":body")));
                }
            }
            case For f -> {
                r.kw("for");
                r.add(new Slot("init", f.init == null ? null : stmt(f.init)));
                r.punct(";").add(slot("test", f.test)).punct(";").add(slot("update", f.update));
                r.body(body(f, "body", f.body));
            }
            case ForEach f -> {
                r.kw("foreach");
                if (f.target != null) {
                    r.add(slot("target", f.target)); // foreach (var (k, v) in …)（PC-6e）
                } else {
                    if (f.type == null) r.kw("var");
                    else r.add(type(f.type));
                    r.add(new Var(f.name.name, tree.id(f.name), "local", typeOf(f.name), f.body.span().start(), f.body.span().end()));
                }
                r.kw("in").add(slot("items", f.iterable));
                r.body(body(f, "body", f.body));
            }
            case While w -> {
                r.kw("while").add(slot("test", w.test));
                r.body(body(w, "body", w.body));
            }
            case DoWhile d -> {
                r.kw("do");
                r.body(body(d, "body", d.body));
                r.kw("while").add(slot("test", d.test));
            }
            case Try t -> {
                // try・catch・finally（PC-6g）。catch の変数は札
                r.kw("try");
                r.body(body(t, "body", t.body));
                for (CatchClause c : t.catches) {
                    r.newRow();
                    r.kw("catch");
                    if (c.type != null) r.add(type(c.type));
                    if (c.name != null) {
                        r.add(new Var(c.name.name, tree.id(c.name), "local", typeOf(c.name), c.name.span().end(), c.span().end()));
                    }
                    if (c.guard != null) r.kw("when").add(slot("guard", c.guard));
                    r.body(body(c, "body", c.body));
                }
                if (t.finallyBody != null) {
                    r.newRow();
                    r.kw("finally");
                    r.body(body(t, "finally", t.finallyBody));
                }
            }
            case Throw t -> {
                r.kw("throw");
                if (t.value != null) r.add(slot("value", t.value));
            }
            case Break b -> r.kw("break");
            case Continue c -> r.kw("continue");
            case Block b -> r.body(body("body", tree.list(tree.id(b) + ":body")));
            case ExprStmt e -> {
                View inner = expr(e.expr);
                if (detached == 0) viewIds.remove(inner.id()); // 式のブロックは出さない（そのコメントは文のブロックへ回す）
                cat = inner.category();
                // 文のブロックとして式の行をそのまま見せる（呼び出しなら関数名と引数）
                for (List<Part> row : inner.rows()) {
                    r.newRow();
                    row.forEach(r::add);
                }
            }
            case Empty e -> r.punct(";");
            case ErrorStmt e -> {
                cat = "error";
                r.add(new Text(e.text, "lit"));
            }
        }
        return view(s, cat, true, r);
    }

    private static void modifiers(Rows r, List<Mod> mods) {
        List<Mod> sorted = new ArrayList<>(mods);
        sorted.sort(java.util.Comparator.comparingInt(m -> m.kind().ordinal()));
        for (Mod m : sorted) r.kw(m.kind().text());
    }

    private void varDecl(VarDecl v, Rows r) {
        if (v.kind == VarKind.CONST) r.kw("const");
        if (v.type == null) r.kw("var");
        else r.add(type(v.type));
        int[] scope = scopeOfDeclaration(v);
        boolean field = tree.listOf(v) != null && tree.listOf(v).kind() == BlockTree.ListKind.CLASS;
        for (int i = 0; i < v.declarators.size(); i++) {
            Declarator d = v.declarators.get(i);
            if (i > 0) r.punct(",");
            String kind = v.kind == VarKind.CONST ? "const" : field ? "field" : "local";
            r.add(new Var(d.name.name, tree.id(d.name), kind, typeOf(d.name), scope[0], scope[1]));
            if (d.accessors != null) {
                // 自動プロパティ（PC-6i）
                r.punct("{");
                for (Ast.Accessor a : d.accessors) {
                    modifiers(r, a.modifiers());
                    r.kw(a.set() ? "set" : "get").punct(";");
                }
                r.punct("}");
            }
            if (d.init != null) r.op("=").add(slot("init", d.init));
        }
    }

    private void params(Rows r, List<Ast.Param> params, Node body) {
        params(r, params, "param", body.span().start(), body.span().end());
    }

    /** 引数の並び。{@code from}〜{@code to} は引数（record なら項目）を参照できる範囲。 */
    private void params(Rows r, List<Ast.Param> params, String kind, int from, int to) {
        r.punct("(");
        for (int i = 0; i < params.size(); i++) {
            Ast.Param p = params.get(i);
            if (i > 0) r.punct(",");
            if (p.type != null) r.add(type(p.type));
            r.add(new Var(p.name.name, tree.id(p.name), kind, typeOf(p.name), from, to));
            if (p.defaultValue != null) r.op("=").add(slot("default", p.defaultValue));
        }
        r.punct(")");
    }

    private String typeOf(Ident name) {
        if (check == null) return null;
        Symbol sym = check.resolutions().get(name);
        if (sym == null || sym.valueType() == null || sym.valueType() == Types.ERROR) return null;
        return Types.display(sym.valueType());
    }

    /** 変数の宣言を参照できる範囲: 宣言の文の後から、並びの終わり（ブロックの閉じ括弧の前）まで。 */
    private int[] scopeOfDeclaration(VarDecl v) {
        Node parent = tree.parent(v);
        if (parent instanceof For f && f.init == v) return new int[]{v.span().end(), f.span().end()};
        BlockTree.StmtList list = tree.listOf(v);
        if (list == null) return new int[]{v.span().end(), v.span().end()};
        // クラスのメンバー（フィールド・const）はクラス全体から参照できる（宣言の順によらない）
        if (list.kind() == BlockTree.ListKind.PROGRAM) return new int[]{0, text.length()};
        if (list.kind() == BlockTree.ListKind.CLASS) return new int[]{list.owner().span().start(), list.owner().span().end()};
        return new int[]{v.span().end(), containerEnd(list)};
    }

    /** 関数の名前を参照できる範囲（持ち上げるので並びの全体。クラスのメソッドならクラス全体）。 */
    private int[] scopeOfFunction(FunctionDecl f) {
        BlockTree.StmtList list = tree.listOf(f);
        if (list == null || list.kind() == BlockTree.ListKind.PROGRAM) return new int[]{0, text.length()};
        if (list.kind() == BlockTree.ListKind.CLASS) return new int[]{list.owner().span().start(), list.owner().span().end()};
        return new int[]{containerStart(list), containerEnd(list)};
    }

    private int containerStart(BlockTree.StmtList list) {
        Node owner = list.owner();
        if (list.kind() == BlockTree.ListKind.CASE) owner = tree.parent(owner);
        return owner.span().start();
    }

    private int containerEnd(BlockTree.StmtList list) {
        Node owner = list.owner();
        // switch の節で宣言した変数は switch 全体（C# と同じ）
        if (list.kind() == BlockTree.ListKind.CASE) owner = tree.parent(owner);
        int end = owner.span().end();
        return list.kind() == BlockTree.ListKind.SINGLE ? end : Math.max(owner.span().start(), end - 1);
    }

    // ==========================================
    // 式
    // ==========================================

    /** {@code a.b.c} のように名前だけでできた式の文字（そうでなければ null）。 */
    static String dotted(Expr e) {
        if (e.parenthesized) return null;
        if (e instanceof Ident id) return id.text();
        if (e instanceof Ast.ThisExpr) return "this";
        if (e instanceof Member m && !m.optional) {
            String left = dotted(m.object);
            return left == null ? null : left + "." + m.property.name;
        }
        return null;
    }

    private View expr(Expr e) {
        Rows r = new Rows();
        String cat = "operator";
        switch (e) {
            case Ident id -> {
                Symbol sym = check == null ? null : check.resolutions().get(id);
                cat = sym != null && (sym.kind() == Symbol.Kind.FUNCTION && !sym.computed() || sym.kind() == Symbol.Kind.GLOBAL) ? "call" : "variable";
                r.add(new Name(id.text(), tree.id(id), "ref"));
            }
            case Ast.ThisExpr t -> {
                cat = "variable";
                r.add(new Name("this", tree.id(t), "ref"));
            }
            case NumberLit n -> {
                cat = "value";
                r.add(new Name(n.raw, tree.id(n), "lit"));
            }
            case StringLit s -> {
                cat = "value";
                r.add(new Name(s.raw != null ? s.raw : Formatter.quote(s.value), tree.id(s), "lit"));
            }
            case CharLit c -> {
                cat = "value";
                r.add(new Name(Formatter.quote(c.value), tree.id(c), "lit"));
            }
            case DefaultExpr d -> {
                cat = "value";
                r.kw("default");
                if (d.type != null) r.punct("(").add(type(d.type)).punct(")");
            }
            case NameOf n -> {
                cat = "value";
                r.kw("nameof").punct("(").add(slot("target", n.target)).punct(")");
            }
            case NotNull n -> r.add(slot("operand", n.operand)).op("!");
            // xs[^1]・xs[1..^1]（PC-6h）。省いた端には欄を出さない（範囲そのものを書き換えて足す）
            case FromEnd f -> r.op("^").add(slot("operand", f.operand));
            case RangeExpr x -> {
                if (x.start != null) r.add(slot("start", x.start));
                r.op("..");
                if (x.end != null) r.add(slot("end", x.end));
            }
            case InterpolatedString s -> {
                // 文字の部分はそのまま、置換 {x} は式の欄（PK-1）。文字はブロックごと書き換えて直す
                cat = "value";
                r.add(new Text("$\"", "punct"));
                for (int i = 0; i < s.raws.size(); i++) {
                    if (!s.raws.get(i).isEmpty()) r.add(new Text(s.raws.get(i), "lit"));
                    if (i == s.exprs.size()) break;
                    r.add(slot("hole", s.exprs.get(i)));
                    InterpolatedString.HoleFormat h = s.formats.get(i);
                    if (h != null && h.width() != null) r.punct(",").add(slot("width", h.width()));
                    if (h != null && h.format() != null) r.punct(":" + h.format());
                }
                r.punct("\"");
            }
            case BoolLit b -> {
                cat = "value";
                r.add(new Name(String.valueOf(b.value), tree.id(b), "lit"));
            }
            case NullLit n -> {
                cat = "value";
                r.add(new Name("null", tree.id(n), "lit"));
            }
            case ArrayLit a -> {
                cat = "value";
                r.punct("[");
                list(r, a.elements, a.multiline, "item");
                r.punct("]");
            }
            case TupleExpr t -> {
                // (1, "a")・分解の左 var (a, b)・(int a, xs[0])（PC-6e）。宣言する変数は札、ほかは式の欄
                cat = t.form == TupleExpr.Form.PLAIN && t.elements.stream().noneMatch(DeclExpr.class::isInstance) ? "value" : "variable";
                tuple(r, t);
            }
            case DeclExpr d -> {
                cat = "variable";
                declared(r, d);
            }
            case OutArg o -> {
                // out var n・out n（PC-6f）。宣言する変数は札
                cat = "variable";
                r.kw("out");
                if (o.target instanceof DeclExpr d) declared(r, d);
                else r.add(slot("target", o.target));
            }
            case NamedArg n -> {
                // speed: 1.2（呼び出しの引数の中だけ。名前と値の 2 つの欄）
                cat = "value";
                r.add(new Name(n.name.name, tree.id(n.name), "key")).punct(":").add(slot("value", n.value));
            }
            case Lambda l -> {
                cat = "function";
                if (l.async) r.kw("async");
                params(r, l.params, l.body);
                r.op("=>");
                if (l.body instanceof Block b) r.body(body("body", tree.list(tree.id(b) + ":body")));
                else r.add(slot("body", (Expr) l.body));
            }
            case Unary u -> r.op(u.op).add(slot("operand", u.operand));
            case Update u -> {
                cat = "variable";
                if (u.prefix) r.op(u.op).add(slot("target", u.target));
                else r.add(slot("target", u.target)).op(u.op);
            }
            case Binary b -> r.add(slot("left", b.left)).op(b.op).add(slot("right", b.right));
            case Assign a -> {
                // mob.Hurt += (…) => { … }; はイベントのブロック（PC-3）
                cat = check != null && check.typeOf(a.target) instanceof Type.Event ? "event" : "variable";
                r.add(slot("target", a.target)).op(a.op).add(slot("value", a.value));
            }
            case Conditional c -> r.add(slot("test", c.test)).op("?").add(slot("then", c.then)).op(":").add(slot("else", c.otherwise));
            case Call c -> {
                String name = dotted(c.callee);
                cat = "call";
                if (name != null) r.add(new Name(name, tree.id(c.callee), "callee"));
                else r.add(slot("callee", c.callee));
                r.punct(c.optional ? "?.(" : "(");
                list(r, c.args, c.multiline, "arg");
                r.punct(")");
            }
            case Member m -> {
                String name = dotted(m);
                if (name != null) {
                    cat = "variable";
                    r.add(new Name(name, tree.id(m), "ref"));
                } else {
                    r.add(slot("object", m.object)).punct(m.optional ? "?." : ".").add(new Name(m.property.name, tree.id(m.property), "member"));
                }
            }
            case Index i -> r.add(slot("object", i.object)).punct(i.optional ? "?[" : "[").add(slot("index", i.index)).punct("]");
            case New n -> {
                cat = "call";
                r.kw("new");
                if (n.callee != null) {
                    StringBuilder t = new StringBuilder(n.callee.name);
                    if (!n.typeArgs.isEmpty()) {
                        t.append('<');
                        for (int k = 0; k < n.typeArgs.size(); k++) {
                            if (k > 0) t.append(", ");
                            t.append(slice(n.typeArgs.get(k)));
                        }
                        t.append('>');
                    }
                    r.add(new Name(t.toString(), tree.id(n.callee), "type"));
                }
                r.punct("(");
                list(r, n.args, false, "arg");
                r.punct(")");
            }
            case Cast c -> r.punct("(").add(type(c.type)).punct(")").add(slot("operand", c.operand));
            case Await a -> r.kw("await").add(slot("operand", a.operand));
            case ThrowExpr t -> {
                cat = "control";
                r.kw("throw").add(slot("value", t.value));
            }
            case IsPattern ip -> r.add(slot("subject", ip.subject)).kw("is").add(patternSlot("pattern", ip.pattern));
            case SwitchExpr sx -> {
                // x switch { パターン when 条件 => 値, … }（PC-6b）。腕は 1 行に 1 つ（1 行で書いたものは 1 行）
                r.add(slot("subject", sx.subject)).kw("switch").punct("{");
                for (int i = 0; i < sx.arms.size(); i++) {
                    SwitchArm arm = sx.arms.get(i);
                    if (sx.multiline) r.newRow();
                    r.add(patternSlot("pattern", arm.pattern));
                    if (arm.guard != null) r.kw("when").add(slot("guard", arm.guard));
                    r.op("=>").add(slot("value", arm.value));
                    if (i < sx.arms.size() - 1) r.punct(",");
                }
                if (sx.multiline) r.newRow();
                r.punct("}");
            }
            case WithExpr w -> {
                // w with { X = 1, … }（PC-6d）
                r.add(slot("subject", w.operand)).kw("with").punct("{");
                for (int i = 0; i < w.inits.size(); i++) {
                    WithInit init = w.inits.get(i);
                    if (w.multiline) r.newRow();
                    r.add(new Name(init.name.name, tree.id(init.name), "key")).op("=").add(slot("value", init.value));
                    if (i < w.inits.size() - 1) r.punct(",");
                }
                if (w.multiline && !w.inits.isEmpty()) r.newRow();
                r.punct("}");
            }
            case ErrorExpr x -> {
                cat = "error";
                r.add(new Text(slice(x), "lit"));
            }
        }
        return view(e, cat, false, r);
    }

    private void tuple(Rows r, TupleExpr t) {
        if (t.form == TupleExpr.Form.VAR) r.kw("var");
        r.punct("(");
        for (int i = 0; i < t.elements.size(); i++) {
            if (i > 0) r.punct(",");
            switch (t.elements.get(i)) {
                case DeclExpr d -> declared(r, d);
                case TupleExpr inner when inner.form != TupleExpr.Form.PLAIN -> tuple(r, inner);
                case Expr e -> r.add(slot("item", e));
            }
        }
        r.punct(")");
    }

    /** 分解で宣言する変数（破棄 {@code _} は札にしない）。 */
    private void declared(Rows r, DeclExpr d) {
        if (!d.bare) {
            if (d.type == null) r.kw("var");
            else r.add(type(d.type));
        }
        if (d.isDiscard()) {
            r.add(new Text("_", "kw"));
            return;
        }
        int[] scope = tree.parent(d) instanceof OutArg ? scopeOfExpressionVariable(d, d.name) : scopeOfDeconstructed(d);
        r.add(new Var(d.name.name, tree.id(d.name), "local", typeOf(d.name), scope[0], scope[1]));
    }

    /** 分解で宣言した変数を参照できる範囲（foreach なら本体、for の頭なら for の終わりまで、文ならその後から並びの終わりまで）。 */
    private int[] scopeOfDeconstructed(DeclExpr d) {
        Node child = d;
        for (Node p = tree.parent(d); p != null; child = p, p = tree.parent(p)) {
            if (p instanceof ForEach f) return new int[]{f.body.span().start(), f.body.span().end()};
            if (p instanceof For f) return new int[]{child.span().end(), f.span().end()};
            if (p instanceof Stmt s && tree.listOf(s) != null) return new int[]{s.span().end(), containerEnd(tree.listOf(s))};
            if (p instanceof Lambda || p instanceof FunctionDecl) return new int[]{child.span().end(), p.span().end()};
        }
        return new int[]{d.span().end(), d.span().end()};
    }

    // ==========================================
    // パターン（PC-6b）
    // ==========================================

    private Slot patternSlot(String role, Pattern p) {
        return new Slot(role, pattern(p));
    }

    /** パターンのブロック。型のパターンの変数は札（参照できるのは、変数の範囲のうちパターンより後）。 */
    private View pattern(Pattern p) {
        Rows r = new Rows();
        switch (p) {
            case ConstantPattern c -> r.add(slot("value", c.value));
            case TypePattern t -> {
                r.add(type(t.type));
                if (t.designation != null) {
                    if (t.designation.name.equals("_")) {
                        r.add(new Text("_", "kw"));
                    } else {
                        int[] scope = scopeOfExpressionVariable(t, t.designation);
                        r.add(new Var(t.designation.name, tree.id(t.designation), "local", typeOf(t.designation), scope[0], scope[1]));
                    }
                }
            }
            case RelationalPattern rp -> r.op(rp.op).add(slot("value", rp.value));
            case NotPattern n -> r.kw("not").add(patternSlot("operand", n.operand));
            case BinaryPattern b -> r.add(patternSlot("left", b.left)).kw(b.op).add(patternSlot("right", b.right));
            case DiscardPattern d -> r.add(new Text("_", "kw"));
        }
        return view(p, "operator", false, r);
    }

    /**
     * 式の中で宣言する変数（パターンの変数・{@code out var n}）を参照できる範囲（C# と同じ: 式の文・return・if の条件なら囲むブロックの終わりまで、while・for・foreach・
     * switch の腕・case の節・ラムダの式の本体ならその中）。
     */
    private int[] scopeOfExpressionVariable(Node declaration, Ident name) {
        int from = name.span().end();
        for (Node p = tree.parent(declaration); p != null; p = tree.parent(p)) {
            switch (p) {
                case SwitchArm arm -> {
                    return new int[]{from, arm.span().end()};
                }
                case SwitchCase c -> {
                    return new int[]{from, c.span().end()};
                }
                case CatchClause c -> {
                    return new int[]{from, c.span().end()};
                }
                case While w -> {
                    return new int[]{from, w.span().end()};
                }
                case DoWhile d -> {
                    return new int[]{from, d.span().end()};
                }
                case For f -> {
                    return new int[]{from, f.span().end()};
                }
                case ForEach f -> {
                    return new int[]{from, f.span().end()};
                }
                case Lambda l -> {
                    return new int[]{from, l.span().end()};
                }
                case Stmt s when tree.listOf(s) != null -> {
                    BlockTree.StmtList list = tree.listOf(s);
                    if (list.kind() == BlockTree.ListKind.PROGRAM || list.kind() == BlockTree.ListKind.CLASS) {
                        return new int[]{from, s.span().end()};
                    }
                    return new int[]{from, containerEnd(list)};
                }
                default -> {
                }
            }
        }
        return new int[]{from, from};
    }

    private void list(Rows r, List<Expr> items, boolean multiline, String role) {
        for (int i = 0; i < items.size(); i++) {
            if (multiline) r.newRow();
            else if (i > 0) r.punct(",");
            r.add(slot(role, items.get(i)));
        }
        if (multiline && !items.isEmpty()) r.newRow();
    }

}
