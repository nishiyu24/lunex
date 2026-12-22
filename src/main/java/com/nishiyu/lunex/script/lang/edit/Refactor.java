package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.check.CheckResult;
import com.nishiyu.lunex.script.lang.check.Symbol;
import com.nishiyu.lunex.script.lang.decl.BlockLabel;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Ast.*;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Lexer;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 書き換え（PL-5。{@code script_refactor}）: 文の範囲を関数に切り出す・名前を変える。
 *
 * <p>どちらも、意味を保てると確かめられたときだけ結果を返し、そうでなければ理由を返して何も変えない。
 *
 * <p><b>関数への切り出し</b>（§8.1）: 同じ並びの連続した文を、一番外側の新しい関数にする。元の場所には呼び出しを置く。
 * 外側の変数・引数を読むなら引数にする（名前と型はそのまま）。次の場合は中止する。
 * <ul>
 *   <li>{@code top_level}: 一番外側の並び（関数と const しか置けない）</li>
 *   <li>{@code has_errors}: 元に誤りがある（意味を比べられない）</li>
 *   <li>{@code assigns_outer}: 外側の変数へ代入する（値を返すと意味が変わりうる）</li>
 *   <li>{@code return}・{@code jump}: 範囲の外へ抜ける {@code return}・{@code break}・{@code continue}・{@code throw;}</li>
 *   <li>{@code used_after}: 範囲で宣言した名前を後で使う</li>
 *   <li>{@code local_function}: 外側のローカル関数を使う（引数にできない）</li>
 *   <li>{@code reassigned_outer}: 後で代入される外側の変数を、範囲のラムダが捕まえる、または {@code await} の後で読む
 *       （元は新しい値を見るが、引数は呼んだときの値になる）</li>
 *   <li>{@code unnamed_type}: 引数の型が書けない（オブジェクトの形など）</li>
 *   <li>{@code name_in_use}・{@code bad_name}: 新しい名前がすでにある・識別子でない</li>
 *   <li>{@code type_changed}: 切り出した結果に型の誤りが出る</li>
 * </ul>
 * {@code await} を含めば {@code async Task} の関数にし、{@code await 名前(…);} で呼ぶ。
 *
 * <p><b>名前の変更</b>: 宣言と、それを指す参照をすべて変える。変えた後に、どの参照も同じ宣言を指し、診断が変わらないことを確かめる
 * （外側の名前を隠す・隠される名前は {@code captured}）。
 */
public final class Refactor {

    public record Result(String text, String reason, String detail) {
        public boolean ok() {
            return text != null;
        }

        static Result ok(String text) {
            return new Result(text, null, null);
        }

        static Result fail(String reason, String detail) {
            return new Result(null, reason, detail);
        }
    }

    private static final Pattern IDENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private Refactor() {
    }

    // ==========================================
    // 関数への切り出し
    // ==========================================

    /** 並び {@code listRef} の {@code from}〜{@code to} 番目（両端を含む）の文を関数 {@code name} に切り出す。 */
    public static Result extract(BlockTree tree, CheckResult check, Declarations decls, String listRef, int from, int to, String name) {
        BlockTree.StmtList list = tree.list(listRef);
        if (list == null) return Result.fail(BlockEdit.UNKNOWN_LIST, listRef);
        if (from < 0 || to < from || to >= list.items().size()) return Result.fail(BlockEdit.BAD_INDEX, from + ".." + to);
        if (list.kind() == BlockTree.ListKind.PROGRAM || list.kind() == BlockTree.ListKind.CLASS) return Result.fail("top_level", "");
        if (check.hasErrors()) return Result.fail("has_errors", "");
        String nameProblem = nameProblem(tree, decls, name);
        if (nameProblem != null) return Result.fail(nameProblem, name);

        List<Stmt> selected = list.items().subList(from, to + 1);
        Set<Node> inside = descendants(selected);
        String text = tree.source().text();

        // 名前の参照を分ける
        Map<Symbol, Ident> outer = new LinkedHashMap<>(); // 引数にする外側の名前（最初の参照）
        boolean[] async = {false};
        List<Ident> idents = new ArrayList<>();
        for (Node n : inside) if (n instanceof Ident id) idents.add(id);
        idents.sort(java.util.Comparator.comparingInt(id -> id.span().start())); // 引数は最初に使う順
        for (Ident id : idents) {
            Symbol sym = check.resolutions().get(id);
            if (sym == null || sym.declaration() == null || sym.topLevel()) continue;
            if (inside.contains(sym.declaration())) continue;
            if (sym.kind() == Symbol.Kind.FUNCTION) return Result.fail("local_function", sym.name());
            if (isAssignTarget(tree, id)) return Result.fail("assigns_outer", sym.name());
            outer.putIfAbsent(sym, id);
        }
        for (int i = 0; i < tree.size(); i++) {
            if (tree.node(i) instanceof Ident id && !inside.contains(id)) {
                Symbol sym = check.resolutions().get(id);
                if (sym != null && sym.declaration() != null && inside.contains(sym.declaration())) return Result.fail("used_after", sym.name());
            }
        }
        // 抜ける文と await（内側の関数・ラムダの中は数えない）
        String jump = jumps(selected, async);
        if (jump != null) return Result.fail(jump, "");
        for (Map.Entry<Symbol, Ident> e : outer.entrySet()) {
            Symbol sym = e.getKey();
            if (!sym.reassigned()) continue;
            if (async[0] || capturedInside(tree, check, selected, sym)) return Result.fail("reassigned_outer", sym.name());
        }

        // 新しい関数と呼び出し
        Node top = topLevelOf(tree, list.owner());
        Span region = new Span(BlockTree.fullSpan(selected.get(0)).start(), BlockTree.fullSpan(selected.get(selected.size() - 1)).end());
        String body = text.substring(region.start(), region.end());
        List<String> args = new ArrayList<>();
        for (Symbol sym : outer.keySet()) args.add(sym.name());
        String call = (async[0] ? "await " : "") + name + "(" + String.join(", ", args) + ");";

        Result first = null;
        for (boolean narrowed : new boolean[]{false, true}) {
            List<String> params = new ArrayList<>();
            boolean anyNullable = false;
            for (Symbol sym : outer.keySet()) {
                Type t = sym.type();
                if (t == null || t == Types.ERROR) return Result.fail("unnamed_type", sym.name());
                if (Types.isNullable(t)) {
                    anyNullable = true;
                    if (narrowed) t = Types.nonNull(t);
                }
                String shown = Types.display(t);
                if (!writable(shown)) return Result.fail("unnamed_type", sym.name() + ": " + shown);
                params.add(shown + " " + sym.name());
            }
            if (narrowed && !anyNullable) break;
            // static のメソッドから切り出したら static にする（インスタンスのメンバーを使えないのは元と同じ）
            // フィールドの初期値のラムダからなら static（初期値からインスタンスのメソッドは使えない）
            String head = top instanceof FunctionDecl tf && Ast.has(tf.modifiers, Modifier.STATIC) || top instanceof Ast.VarDecl ? "static " : "";
            String fn = head + (async[0] ? "async Task " : "void ") + name + "(" + String.join(", ", params) + ") {\n" + body + "\n}";
            Span topSpan = BlockTree.fullSpan(top);
            StringBuilder sb = new StringBuilder(text);
            sb.insert(topSpan.end(), "\n\n" + fn);
            sb.replace(region.start(), region.end(), call);
            Result r = verify(sb.toString(), tree.source().name(), decls);
            if (r.ok()) return r;
            if (first == null) first = r;
        }
        return first;
    }

    private static String nameProblem(BlockTree tree, Declarations decls, String name) {
        if (name == null || !IDENT.matcher(name).matches() || Lexer.KEYWORDS.contains(name) || Parser.TYPE_KEYWORDS.contains(name)) return "bad_name";
        if (decls.globals().containsKey(name) || decls.namedTypes().containsKey(name)) return "name_in_use";
        for (int i = 0; i < tree.size(); i++) if (tree.node(i) instanceof Ident id && id.name.equals(name)) return "name_in_use";
        return null;
    }

    private static Result verify(String attempted, String sourceName, Declarations decls) {
        Source source = new Source(sourceName, attempted);
        Parser.Result parsed = Parser.parse(source);
        if (parsed.hasErrors()) return Result.fail("syntax", parsed.diagnostics().get(0).describe(source));
        String formatted = Formatter.format(parsed.program());
        LunexScript.Analysis a = LunexScript.analyze(new Source(sourceName, formatted), decls);
        if (a.hasErrors()) {
            Diagnostic d = a.diagnostics().stream().filter(Diagnostic::isError).findFirst().orElseThrow();
            return Result.fail("type_changed", d.describe(a.syntax().source()));
        }
        return Result.ok(formatted);
    }

    /** 書いて読み直せる型の表示か（オブジェクトの形・和・名前付き引数の関数は書けない）。 */
    private static boolean writable(String shown) {
        return !shown.contains("{") && !shown.contains("|") && !shown.contains("observe") && !shown.contains("…")
                && !shown.contains("\"") && !shown.equals("null") && !shown.equals("never") && parses(shown);
    }

    /** 型として読めるか（タプル {@code (int, string)} は書ける。関数の形 {@code int (int x)} は書けない）。 */
    private static boolean parses(String shown) {
        List<Diagnostic> diags = new ArrayList<>();
        return Parser.parseType(shown, false, diags) != null && diags.isEmpty();
    }

    private static Set<Node> descendants(List<? extends Node> roots) {
        Set<Node> out = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Node> stack = new ArrayDeque<>(roots);
        while (!stack.isEmpty()) {
            Node n = stack.pop();
            out.add(n);
            n.children().forEach(stack::push);
        }
        return out;
    }

    private static boolean isAssignTarget(BlockTree tree, Ident id) {
        Node at = id;
        Node p = tree.parent(id);
        // 分解の左の (a, b)（PC-6e）
        while (p instanceof TupleExpr) {
            at = p;
            p = tree.parent(p);
        }
        if (at != id) return p instanceof Assign a && a.target == at;
        if (p instanceof OutArg) return true; // out n（PC-6f）
        return (p instanceof Assign a && a.target == id) || (p instanceof Update u && u.target == id);
    }

    /** {@code n} を含むクラス・record のメンバー（クラスがなければ一番外側の文）。新しいメソッドはその後ろに置く。 */
    private static Node topLevelOf(BlockTree tree, Node n) {
        Node cur = n;
        while (tree.parent(cur) != null && !(tree.parent(cur) instanceof Program) && !(tree.parent(cur) instanceof ClassDecl)
                && !(tree.parent(cur) instanceof RecordDecl)) {
            cur = tree.parent(cur);
        }
        return cur;
    }

    /** 範囲の中の内側の関数・ラムダが {@code sym} を参照するか。 */
    private static boolean capturedInside(BlockTree tree, CheckResult check, List<Stmt> selected, Symbol sym) {
        for (Node n : descendants(selected)) {
            if (!(n instanceof Ident id) || check.resolutions().get(id) != sym) continue;
            for (Node p = tree.parent(id); p != null && !selected.contains(p); p = tree.parent(p)) {
                if (p instanceof Lambda || p instanceof FunctionDecl) return true;
            }
        }
        return false;
    }

    /** 範囲から抜ける文があれば理由。{@code await} があれば {@code async[0]} を立てる。 */
    private static String jumps(List<Stmt> selected, boolean[] async) {
        Deque<Object[]> stack = new ArrayDeque<>(); // {ノード, ループの深さ, switch の深さ, catch の深さ}
        for (int i = selected.size() - 1; i >= 0; i--) stack.push(new Object[]{selected.get(i), 0, 0, 0});
        while (!stack.isEmpty()) {
            Object[] top = stack.pop();
            Node n = (Node) top[0];
            int loops = (int) top[1];
            int switches = (int) top[2];
            int catches = (int) top[3];
            if (n instanceof Lambda || n instanceof FunctionDecl) continue;
            if (n instanceof Return) return "return";
            if (n instanceof Break && loops == 0 && switches == 0) return "jump";
            if (n instanceof Continue && loops == 0) return "jump";
            if (n instanceof Throw t && t.value == null && catches == 0) return "jump"; // 外の catch の例外を投げ直す（PC-6g）
            if (n instanceof Await) async[0] = true;
            boolean loop = n instanceof While || n instanceof DoWhile || n instanceof For || n instanceof ForEach;
            int childLoops = loops + (loop ? 1 : 0);
            int childSwitches = switches + (n instanceof Switch ? 1 : 0);
            int childCatches = catches + (n instanceof CatchClause ? 1 : 0);
            List<Node> children = n.children();
            for (int i = children.size() - 1; i >= 0; i--) {
                stack.push(new Object[]{children.get(i), childLoops, childSwitches, childCatches});
            }
        }
        return null;
    }

    // ==========================================
    // 名前の変更
    // ==========================================

    /** 名前（宣言か参照）{@code nodeId} の宣言と参照をすべて {@code name} に変える。 */
    public static Result rename(BlockTree tree, CheckResult check, Declarations decls, int nodeId, String name) {
        if (!(tree.node(nodeId) instanceof Ident target)) return Result.fail(BlockEdit.UNKNOWN_NODE, String.valueOf(nodeId));
        Symbol sym = check.resolutions().get(target);
        if (sym == null || sym.declaration() == null) return Result.fail("not_renamable", target.name);
        // 型の名前（enum・record。PC-6a・PC-6d）は型を書いた所（State s）も変える必要があり、まだ扱わない
        if (sym.kind() == Symbol.Kind.TYPE) return Result.fail("not_renamable", target.name);
        if (name == null || !IDENT.matcher(name).matches() || Lexer.KEYWORDS.contains(name) || Parser.TYPE_KEYWORDS.contains(name)) {
            return Result.fail("bad_name", String.valueOf(name));
        }
        if (name.equals(target.name)) return Result.ok(Formatter.format(tree.program()));
        if (sym.declaration() instanceof FunctionDecl f && f.name.name.equals(Declarations.ENTRY_NAME) && sym.topLevel()) {
            return Result.fail("not_renamable", Declarations.ENTRY_NAME);
        }
        String text = tree.source().text();
        List<Ident> occurrences = new ArrayList<>();
        for (int i = 0; i < tree.size(); i++) {
            if (tree.node(i) instanceof Ident id && check.resolutions().get(id) == sym) occurrences.add(id);
        }
        StringBuilder sb = new StringBuilder(text);
        for (int i = occurrences.size() - 1; i >= 0; i--) {
            Span s = occurrences.get(i).nameSpan(); // this.x なら x だけ（PC-6i）
            sb.replace(s.start(), s.end(), name);
        }
        // 自作ブロックの引数なら、ラベルの差し込みも変える（PK-2。属性は、引数のどの参照よりも前にある）
        if (sym.declaration() instanceof Ast.Param p && tree.parent(p) instanceof FunctionDecl f && f.block != null) {
            Span s = f.block.label.span();
            sb.replace(s.start(), s.end(), relabel(f.block.label, target.name, name));
        }
        Source source = new Source(tree.source().name(), sb.toString());
        LunexScript.Analysis after = LunexScript.analyze(source, decls);
        if (after.syntax().hasErrors()) return Result.fail("syntax", "");
        BlockTree newTree = BlockTree.of(after.syntax());
        if (newTree.size() != tree.size()) return Result.fail("captured", name);
        // どの参照も同じ宣言を指す（前順の位置で比べる）
        for (int i = 0; i < tree.size(); i++) {
            if (!(tree.node(i) instanceof Ident before)) continue;
            Ident now = (Ident) newTree.node(i);
            Symbol a = check.resolutions().get(before);
            Symbol b = after.check().resolutions().get(now);
            if (!sameDeclaration(tree, a, newTree, b)) return Result.fail("captured", name);
        }
        if (!codes(check.diagnostics()).equals(codes(after.diagnostics()))) return Result.fail("captured", name);
        return Result.ok(Formatter.format(after.syntax().program()));
    }

    private static String relabel(Ast.StringLit label, String from, String to) {
        BlockLabel parsed = BlockLabel.parse(label.value, new ArrayList<>());
        if (parsed == null) return label.raw != null ? label.raw : Formatter.quote(label.value);
        StringBuilder sb = new StringBuilder(label.value);
        List<BlockLabel.Slot> slots = parsed.slots();
        for (int i = slots.size() - 1; i >= 0; i--) {
            BlockLabel.Slot s = slots.get(i);
            if (s.name().equals(from)) sb.replace(s.start(), s.end(), "{" + to + "}");
        }
        return Formatter.quote(sb.toString());
    }

    private static boolean sameDeclaration(BlockTree t1, Symbol a, BlockTree t2, Symbol b) {
        if (a == null || b == null) return a == b;
        if (a.declaration() == null || b.declaration() == null) {
            return a.declaration() == null && b.declaration() == null && a.name().equals(b.name());
        }
        return t1.id(a.declaration()) == t2.id(b.declaration());
    }

    private static List<String> codes(List<Diagnostic> diags) {
        List<String> out = new ArrayList<>();
        for (Diagnostic d : diags) out.add(d.code().id());
        return out;
    }

    /** 試験用: 名前の集まり。 */
    static Set<String> names(BlockTree tree) {
        Set<String> out = new HashSet<>();
        for (int i = 0; i < tree.size(); i++) if (tree.node(i) instanceof Ident id) out.add(id.name);
        return out;
    }
}
