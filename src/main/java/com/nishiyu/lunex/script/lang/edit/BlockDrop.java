package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.check.CheckResult;
import com.nishiyu.lunex.script.lang.syntax.Ast.*;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ブロックを離したときに何が起きるかの判定（PI-0。DESIGN_PLAN.md B §8.6）。文字は変えない。ドラッグの途中の見せ方
 * （はまる所・消える所）と、離したときの操作に、同じ判定を使う。
 *
 * <table>
 *   <caption>4 通り</caption>
 *   <tr><th>離したもの</th><th>離した場所</th><th>結果</th></tr>
 *   <tr><td>ブロック</td><td>接続点（文の並び・式の欄）</td><td>{@link Edit}（移動か追加）</td></tr>
 *   <tr><td>文・式</td><td>何もない所</td><td>{@link Vanish}（消える。パレットからなら何も作らない）</td></tr>
 *   <tr><td>根</td><td>何もない所</td><td>{@link Place}（位置だけが変わる）</td></tr>
 *   <tr><td>メソッド・フィールド</td><td>何もない所</td><td>{@link NewRoot}（その位置に新しい根。ソースではクラスの末尾）</td></tr>
 * </table>
 *
 * <p>式の欄に<b>型が合うか</b>は、置いた後の文字を型検査して決める（欄の期待型を別に計算しない。判定が型検査と食い違わない）。
 * 置いた式そのものへの誤りが出るか、その文に新しい誤りが増えれば、はまらない。置いた式の<b>中</b>の誤り（パレットの
 * {@code value} など、後で埋める名前）と、ほかの文に出る誤りでは拒まない（診断として見せる）。
 */
public final class BlockDrop {

    /** 運んでいるもの。 */
    public sealed interface Dragged permits Code, Existing, Badge {
    }

    /**
     * パレットの項目か、写したブロック。{@code statement} は文の並びに、{@code expression} は式の欄に置く文字（置けなければ null）。
     * {@code task} なら、待てる所に置くと {@code await} を付ける（{@link BlockEdit#awaiting}）。
     */
    public record Code(String statement, String expression, boolean task) implements Dragged {
        public Code(String statement, String expression) {
            this(statement, expression, false);
        }

        BlockEdit.Op placed(BlockTree tree, BlockEdit.Op op) {
            return task ? BlockEdit.awaiting(tree, op) : op;
        }
    }

    /** 面にあるブロック（文・式・根）。 */
    public record Existing(int node) implements Dragged {
    }

    /** 変数の札（宣言の名前のノード）。欄に置くと、その名前を参照する。 */
    public record Badge(int node) implements Dragged {
    }

    /** 離した場所。 */
    public sealed interface Target permits Gap, Slot, Canvas {
    }

    /** 文の並びの {@code index} 番目の前。 */
    public record Gap(String list, int index) implements Target {
    }

    /** 式の欄（今そこにある式のノード）。 */
    public record Slot(int node) implements Target {
    }

    /** 何もない所。 */
    public record Canvas(int x, int y) implements Target {
    }

    /** 判定。 */
    public sealed interface Outcome permits Edit, Vanish, Place, NewRoot, Refuse {
    }

    /** 移動か追加。{@code text} は当てた後の文字（正規形）。 */
    public record Edit(BlockEdit.Op op, String text) implements Outcome {
    }

    /** 消える。{@code op}・{@code text} が null なら、もともと面になく、何も変わらない。 */
    public record Vanish(BlockEdit.Op op, String text) implements Outcome {
        static final Vanish NOTHING = new Vanish(null, null);
    }

    /** 根の位置だけが変わる（文字は変わらない）。 */
    public record Place(String key, RootLayout.Point at) implements Outcome {
    }

    /** その位置に新しい根ができる。 */
    public record NewRoot(BlockEdit.Op op, String text, RootLayout.Point at) implements Outcome {
    }

    /** 置けない（離しても何も変わらない）。 */
    public record Refuse(String reason, String detail) implements Outcome {
    }

    /** 型が合わない。{@code detail} は型検査の文。 */
    public static final String TYPE_MISMATCH = "type_mismatch";
    /** 札の変数を参照できる範囲の外。 */
    public static final String OUT_OF_SCOPE = "out_of_scope";
    /** 同じ名前の内側の変数があり、別の変数を指してしまう。 */
    public static final String SHADOWED = "shadowed";
    /** その欄は空にできず、代わりに置ける値もない。 */
    public static final String NEEDED = "needed";
    /** 運べないもの（一番外側・クラス・using・パターンなど）。 */
    public static final String NOT_MOVABLE = "not_movable";
    /** 式は文の並びに、文は式の欄に置けない。 */
    public static final String WRONG_PLACE = "wrong_place";

    private final BlockTree tree;
    private final CheckResult check;
    private final Declarations decls;
    private final List<Source> files;
    private final Map<Integer, String> roots = new HashMap<>();
    private final Map<Integer, BlockView.Var> badges = new HashMap<>();

    /** {@code view} は {@code tree} の表示用データ、{@code check} は {@code tree} の型検査の結果。 */
    public BlockDrop(BlockTree tree, CheckResult check, BlockView.View view, Declarations decls) {
        this(tree, check, view, List.of(), decls);
    }

    /** {@code files} は同じワークスペースのファイル（補助クラスを使う式も調べる。PC-7b）。 */
    public BlockDrop(BlockTree tree, CheckResult check, BlockView.View view, List<Source> files, Declarations decls) {
        this.files = files;
        this.tree = tree;
        this.check = check;
        this.decls = decls;
        for (BlockRoots.Root r : BlockRoots.of(tree)) roots.put(r.node(), r.key());
        gather(view);
    }

    private void gather(BlockView.View v) {
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                switch (p) {
                    case BlockView.Var var -> badges.put(var.node(), var);
                    case BlockView.Slot s when s.child() != null -> gather(s.child());
                    case BlockView.Body b -> b.items().forEach(this::gather);
                    default -> {
                    }
                }
            }
        }
    }

    public Outcome judge(Dragged what, Target where) {
        if (what instanceof Existing e) {
            Node n = tree.node(e.node());
            if (n == null) return new Refuse(BlockEdit.UNKNOWN_NODE, String.valueOf(e.node()));
            if (!movable(n)) return new Refuse(NOT_MOVABLE, BlockTree.kindName(n));
        }
        return switch (where) {
            case Gap g -> gap(what, g);
            case Slot s -> slot(what, s);
            case Canvas c -> canvas(what, new RootLayout.Point(c.x(), c.y()));
        };
    }

    private boolean movable(Node n) {
        if (n instanceof Stmt s) return tree.listOf(s) != null && !(s instanceof UsingDirective) && s != tree.program().classDecl();
        return n instanceof Expr e && !tree.isNamePosition(e);
    }

    // ==========================================
    // 文の並び
    // ==========================================

    private Outcome gap(Dragged what, Gap g) {
        return switch (what) {
            case Code c when c.statement() != null -> edit(c.placed(tree, new BlockEdit.Insert(g.list(), g.index(), c.statement())));
            case Existing e when tree.node(e.node()) instanceof Stmt -> edit(new BlockEdit.Move(e.node(), g.list(), g.index()));
            default -> new Refuse(WRONG_PLACE, "statement expected");
        };
    }

    private Outcome edit(BlockEdit.Op op) {
        BlockEdit.Result r = BlockEdit.apply(tree, op);
        return r.ok() ? new Edit(op, r.text()) : new Refuse(r.reason(), r.detail());
    }

    // ==========================================
    // 式の欄
    // ==========================================

    private Outcome slot(Dragged what, Slot s) {
        if (!(tree.node(s.node()) instanceof Expr target) || tree.isNamePosition(target)) {
            return new Refuse(BlockEdit.NOT_EDITABLE, String.valueOf(s.node()));
        }
        switch (what) {
            case Code c -> {
                if (c.expression() == null) return new Refuse(WRONG_PLACE, "expression expected");
                return fitted(c.placed(tree, new BlockEdit.Replace(s.node(), c.expression())), target);
            }
            case Badge b -> {
                BlockView.Var v = badges.get(b.node());
                if (v == null) return new Refuse(BlockEdit.UNKNOWN_NODE, String.valueOf(b.node()));
                if (!covers(v, target)) return new Refuse(OUT_OF_SCOPE, v.name());
                for (BlockView.Var o : badges.values()) {
                    boolean inner = o != v && o.name().equals(v.name()) && covers(o, target) && o.to() - o.from() < v.to() - v.from();
                    if (inner) return new Refuse(SHADOWED, v.name());
                }
                return fitted(new BlockEdit.Replace(s.node(), v.name()), target);
            }
            case Existing e -> {
                if (!(tree.node(e.node()) instanceof Expr from)) return new Refuse(WRONG_PLACE, "expression expected");
                if (from == target) return new Edit(new BlockEdit.Shift(e.node(), s.node(), null), BlockEdit.apply(tree, unchanged()).text());
                if (tree.within(target, from)) return new Refuse(BlockEdit.BAD_TARGET, "into itself");
                String filler = tree.within(from, target) ? null : filler(from);
                if (filler == null && !tree.within(from, target)) return new Refuse(NEEDED, BlockTree.kindName(from));
                return fitted(new BlockEdit.Shift(e.node(), s.node(), filler), target);
            }
        }
    }

    private static boolean covers(BlockView.Var v, Expr target) {
        return v.from() <= target.span().start() && target.span().end() <= v.to();
    }

    /** 何も変えない操作（元の場所に戻した）。 */
    private BlockEdit.Op unchanged() {
        BlockTree.StmtList l = tree.lists().stream().filter(x -> !x.items().isEmpty()).findFirst().orElseThrow();
        return new BlockEdit.Move(tree.id(l.items().get(0)), l.ref(), 0);
    }

    private Outcome fitted(BlockEdit.Op op, Expr target) {
        BlockEdit.Attempt a = BlockEdit.attempt(tree, op);
        if (!a.result().ok()) return new Refuse(a.result().reason(), a.result().detail());
        Diagnostic misfit = misfit(a, target);
        if (misfit != null) return new Refuse(TYPE_MISMATCH, misfit.describe(a.parsed().source()));
        return new Edit(op, a.result().text());
    }

    /** 置いた後の文字で、置いた式が欄に合わないことを示す誤り（合えば null）。 */
    private Diagnostic misfit(BlockEdit.Attempt a, Expr target) {
        Span placed = a.placed();
        String text = a.parsed().source().text();
        // 演算の途中に置いた式は括弧で囲んである。誤りの範囲は括弧の中でも外でも、置いた式そのもの
        Span inner = trim(text, placed);
        BlockTree after = BlockTree.of(a.parsed());
        LunexScript.Analysis now = LunexScript.analyzeFile(a.parsed(), files, decls);
        List<Diagnostic> found = now.diagnostics().stream().filter(now::isOwn).toList();
        for (Diagnostic d : found) if (d.isError() && placed.contains(d.span()) && d.span().contains(inner)) return d;

        // 同じ文に前からある誤り（置き換える式の中の誤りは除く）と比べて、増えた誤りを探す。中の文の誤りは数えない
        Node statement = statement(tree, target);
        Map<String, Integer> allowed = new HashMap<>();
        for (Diagnostic d : check.diagnostics()) {
            if (d.isError() && d.span().start() <= tree.source().text().length() && !target.span().contains(d.span()) && statement(tree, tree.node(BlockView.nodeOf(tree, d))) == statement) {
                allowed.merge(d.code().id(), 1, Integer::sum);
            }
        }
        Node at = statement(after, after.node(nodeAt(after, inner)));
        for (Diagnostic d : found) {
            if (!d.isError() || placed.contains(d.span()) || statement(after, after.node(BlockView.nodeOf(after, d))) != at) continue;
            if (allowed.merge(d.code().id(), -1, Integer::sum) < 0) return d;
        }
        return null;
    }

    private static Span trim(String text, Span s) {
        int from = s.start();
        int to = s.end();
        while (from < to && (text.charAt(from) == '(' && text.charAt(to - 1) == ')' && balanced(text, from + 1, to - 1))) {
            from++;
            to--;
        }
        while (from < to && Character.isWhitespace(text.charAt(from))) from++;
        while (to > from && Character.isWhitespace(text.charAt(to - 1))) to--;
        return new Span(from, to);
    }

    /** 外側の括弧を外しても、中の括弧が釣り合うか（{@code (a) + (b)} の外側は外さない。文字列の中の括弧は数え違えても安全な側）。 */
    private static boolean balanced(String text, int from, int to) {
        int depth = 0;
        for (int i = from; i < to; i++) {
            if (text.charAt(i) == '(') depth++;
            else if (text.charAt(i) == ')' && --depth < 0) return false;
        }
        return depth == 0;
    }

    private static int nodeAt(BlockTree t, Span s) {
        int best = 0;
        for (int i = 0; i < t.size(); i++) {
            if (t.node(i).span().contains(s) && t.node(i).span().length() <= t.node(best).span().length()) best = i;
        }
        return best;
    }

    /** {@code n} を含む最も内側の文。 */
    private static Node statement(BlockTree t, Node n) {
        Node p = n;
        while (p != null && !(p instanceof Stmt)) p = t.parent(p);
        return p;
    }

    // ==========================================
    // 何もない所
    // ==========================================

    private Outcome canvas(Dragged what, RootLayout.Point at) {
        switch (what) {
            case Badge b -> {
                return Vanish.NOTHING;
            }
            case Code c -> {
                String code = c.statement() == null ? null : member(c.statement());
                if (code == null) return Vanish.NOTHING;
                BlockTree.StmtList list = BlockRoots.members(tree);
                BlockEdit.Op op = new BlockEdit.Insert(list.ref(), list.items().size(), code);
                BlockEdit.Result r = BlockEdit.apply(tree, op);
                return r.ok() ? new NewRoot(op, r.text(), at) : new Refuse(r.reason(), r.detail());
            }
            case Existing e -> {
                if (roots.containsKey(e.node())) return new Place(roots.get(e.node()), at);
                Node n = tree.node(e.node());
                BlockEdit.Op op;
                if (n instanceof FunctionDecl) {
                    // 中の関数・record のメソッドは、クラスのメソッドになる
                    BlockTree.StmtList list = BlockRoots.members(tree);
                    op = new BlockEdit.Move(e.node(), list.ref(), list.items().size());
                    BlockEdit.Result r = BlockEdit.apply(tree, op);
                    return r.ok() ? new NewRoot(op, r.text(), at) : new Refuse(r.reason(), r.detail());
                }
                if (n instanceof Expr x) {
                    String filler = filler(x);
                    if (filler == null) return new Refuse(NEEDED, BlockTree.kindName(x));
                    op = new BlockEdit.Replace(e.node(), filler);
                } else {
                    op = new BlockEdit.Delete(e.node());
                }
                BlockEdit.Result r = BlockEdit.apply(tree, op);
                return r.ok() ? new Vanish(op, r.text()) : new Refuse(r.reason(), r.detail());
            }
        }
    }

    /**
     * 式を取り去った欄に置く値。取り去る式の型の、いちばん簡単な値から順に試し、欄に合う最初のもの（なければ null）。
     * 取り去る式がもうその値なら、変わらないので null。
     */
    private String filler(Expr e) {
        String source = tree.source().text().substring(e.span().start(), e.span().end());
        Set<String> candidates = new LinkedHashSet<>();
        Type t = check.typeOf(e);
        if (t != null && t != Types.ERROR) {
            Type w = Types.widen(t);
            if (w == Types.INT) candidates.add("0");
            else if (w == Types.DOUBLE) candidates.add("0.0");
            else if (w == Types.STRING) candidates.add("\"\"");
            else if (w == Types.CHAR) candidates.add("'a'");
            else if (w == Types.BOOL) candidates.add("false");
            else if (Types.isNullable(w)) candidates.add("null");
            else if (w instanceof Type.Array) candidates.add("[]");
            else if (w instanceof Type.ListOf || w instanceof Type.Coll || w instanceof Type.MapOf) candidates.add("new()");
        }
        candidates.add("default");
        candidates.add("null");
        for (String c : candidates) {
            if (c.equals(source)) return null;
            BlockEdit.Attempt a = BlockEdit.attempt(tree, new BlockEdit.Replace(tree.id(e), c));
            if (a.result().ok() && misfit(a, e) == null) return c;
        }
        return null;
    }

    /** クラスのメンバーとして置ける文字（置けない文なら null）。名前が使われていれば、後ろに番号を付ける。 */
    private String member(String code) {
        String open = "class __lunex_member__ {\n";
        Parser.Result r = Parser.parse(open + code + "\n}");
        if (r.hasErrors() || r.program().body.size() != 1 || !(r.program().body.get(0) instanceof ClassDecl c) || c.members.size() != 1) return null;
        Ident name = switch (c.members.get(0)) {
            case FunctionDecl f -> f.name;
            case RecordDecl d -> d.name;
            case EnumDecl d -> d.name;
            case VarDecl v when v.type != null && v.declarators.size() == 1 -> v.declarators.get(0).name; // var のフィールドは書けない
            default -> null;
        };
        if (name == null) return null;
        Set<String> taken = new HashSet<>(decls.globals().keySet());
        taken.addAll(decls.namedTypes().keySet());
        for (int i = 0; i < tree.size(); i++) if (tree.node(i) instanceof Ident id) taken.add(id.name);
        String free = name.name;
        for (int n = 2; taken.contains(free); n++) free = name.name + n;
        int at = name.span().start() - open.length();
        return code.substring(0, at) + free + code.substring(at + name.name.length());
    }
}
