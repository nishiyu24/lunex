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
import com.nishiyu.lunex.script.lang.syntax.Comment;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Lexer;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.syntax.Token;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 自分のメソッドの引数を足す・消す・並べ替えると同時に、呼び出しをすべて直す（PK-3。DESIGN_PLAN.md B §4.23）。自作ブロックのラベルも一緒に
 * 変える。同じワークスペースのほかのファイルの呼び出しにも届く（補助クラスのメソッド）。
 *
 * <p>どの呼び出しも、実行の結果が変わらないと確かめられたときだけ直す。1 つでも確かめられなければ、理由（{@code reason}）とその場所
 * （{@code detail} の {@code 行:列}。ほかのファイルなら {@code ファイル:行:列}）を返して、何も変えない。
 * <ul>
 *   <li>{@code not_changeable}: 自分のメソッド・ローカル関数でない（{@code Main}・プロパティ・record の項目・台帳の API）</li>
 *   <li>{@code bad_params}・{@code bad_name}・{@code bad_type}・{@code bad_code}: 新しい引数の並び・名前・型・値が正しくない</li>
 *   <li>{@code optional_order}: 省ける引数の後に、省けない引数が来る</li>
 *   <li>{@code param_used}: 消す引数を本体で使っている</li>
 *   <li>{@code used_as_value}: 呼ばずに値として渡している（{@code Tick += F;} など。引数の形が渡し先で決まる）</li>
 *   <li>{@code bad_call}: 今の引数に合わない呼び出しがある</li>
 *   <li>{@code argument_effect}: 消す引数の値が、消すと結果が変わりうる式（呼び出し・代入・失敗しうる計算）</li>
 *   <li>{@code value_needed}・{@code value_effect}: 足す引数に渡す値がない・その値が上のような式</li>
 *   <li>{@code bad_label}・{@code block_place}: ラベルが正しくない・ブロックにできない場所のメソッド</li>
 *   <li>{@code captured}: 新しい引数の名前が、ほかの名前を隠す・隠される</li>
 *   <li>{@code type_changed}・{@code syntax}: 変えた後に新しい誤りが出る（足した値の型が違うなど）</li>
 *   <li>{@code other_file_syntax}: 使っているかもしれないファイルの構文が壊れている（{@code detail} はその名前）</li>
 * </ul>
 *
 * <p>値は書いた順に評価される（C# と同じ）。並べ替えで評価の順が変わり、それが結果に出うる呼び出しは、書いた順のまま名前付き引数にする。
 */
public final class SignatureEdit {

    /** 新しい引数の並びの 1 つ。 */
    public sealed interface Param permits Keep, Add {
    }

    /** 今の {@code index} 番目の引数。並びに出てこない引数は消す。 */
    public record Keep(int index) implements Param {
    }

    /**
     * 足す引数。
     *
     * @param value        今ある呼び出しに渡す値（null なら渡さない。{@code defaultValue} が要る）
     * @param defaultValue 省いたときの値（null なら省けない引数）
     */
    public record Add(String type, String name, String value, String defaultValue) implements Param {
    }

    /**
     * @param params 新しい引数の並び
     * @param label  自作ブロックのラベル。null なら今のラベルを引数に合わせて直す（ブロックでなければそのまま）。空ならブロックをやめる
     */
    public record Change(List<Param> params, String label) {
        public Change {
            params = List.copyOf(params);
        }
    }

    private static final Pattern IDENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private static final class Refused extends RuntimeException {
        final String reason;

        Refused(String reason, String detail) {
            super(detail, null, false, false);
            this.reason = reason;
        }
    }

    private final Change change;
    /** 変える関数の宣言（{@link Refactor.View#where}）と、そのファイル。 */
    private String declared;
    private String home;
    private FunctionDecl function;
    /** 今の引数の番号 → 新しい番号（消すなら -1）。 */
    private int[] moved;

    private SignatureEdit(Change change) {
        this.change = change;
    }

    /**
     * 名前（宣言か呼び出し）か宣言そのもの {@code nodeId} のメソッドの引数を変える。引数は {@link Refactor#renameAll} と同じ。
     */
    public static Refactor.Everywhere apply(BlockTree tree, List<Source> files, Function<Parser.Result, Declarations> decls, int nodeId, Change change) {
        try {
            return new Refactor.Everywhere(new SignatureEdit(change).run(tree, files, decls, nodeId), null, null);
        } catch (Refused r) {
            return Refactor.Everywhere.fail(r.reason, r.getMessage());
        }
    }

    private Map<String, String> run(BlockTree tree, List<Source> files, Function<Parser.Result, Declarations> decls, int nodeId) {
        String path = tree.source().name();
        List<Source> others = files.stream().filter(f -> !f.name().equals(path)).toList();
        Node node = tree.node(nodeId);
        Ident target = node instanceof FunctionDecl f ? f.name : node instanceof Ident id ? id : null;
        if (target == null) throw new Refused(BlockEdit.UNKNOWN_NODE, String.valueOf(nodeId));
        Refactor.View first = Refactor.View.of(tree.parsed(), others, decls.apply(tree.parsed()));
        Symbol sym = first.analysis().check().resolutions().get(target);
        if (sym == null || !(sym.declaration() instanceof FunctionDecl) || sym.computed()
                || sym.name().equals(Declarations.ENTRY_NAME) && sym.topLevel()) {
            throw new Refused("not_changeable", target.name);
        }
        declared = first.where(sym);
        home = declared.substring(0, declared.lastIndexOf('#'));

        // 名前の出てくるファイルだけが関係する。プログラムの中のメソッドは、ほかのファイルから使えない
        Map<String, Refactor.View> before = new LinkedHashMap<>();
        before.put(path, first);
        boolean shared = !home.equals(path) || LunexScript.isLibrary(tree.parsed());
        Pattern word = Pattern.compile("\\b" + Pattern.quote(target.name) + "\\b");
        for (Source f : others) {
            if (!shared || !word.matcher(f.text()).find()) continue;
            Parser.Result parsed = Parser.parse(f);
            if (parsed.hasErrors()) throw new Refused("other_file_syntax", f.name());
            List<Source> rest = new ArrayList<>(others);
            rest.remove(f);
            rest.add(tree.source());
            before.put(f.name(), Refactor.View.of(parsed, rest, decls.apply(parsed)));
        }
        function = (FunctionDecl) before.get(home).own().node(Integer.parseInt(declared.substring(declared.lastIndexOf('#') + 1)));
        checkParams();

        Map<String, Rewriter> rewritten = new LinkedHashMap<>();
        for (Map.Entry<String, Refactor.View> e : before.entrySet()) {
            Rewriter w = new Rewriter(e.getValue().own());
            if (e.getKey().equals(home)) declaration(w);
            calls(e.getKey(), path, e.getValue(), w);
            if (!w.edits.isEmpty()) {
                w.run();
                rewritten.put(e.getKey(), w);
            }
        }
        List<Source> after = new ArrayList<>();
        after.add(rewritten.containsKey(path) ? new Source(path, rewritten.get(path).text()) : tree.source());
        for (Source f : others) after.add(rewritten.containsKey(f.name()) ? new Source(f.name(), rewritten.get(f.name()).text()) : f);
        for (Source f : after) {
            if (before.containsKey(f.name())) verify(f, path, before.get(f.name()), rewritten, after, decls);
        }

        Map<String, String> out = new LinkedHashMap<>();
        rewritten.forEach((name, w) -> out.put(name, name.equals(path) ? LunexScript.format(new Source(path, w.text())) : w.text()));
        if (out.isEmpty()) out.put(path, Formatter.format(tree.program()));
        return out;
    }

    // ==========================================
    // 新しい引数の並び
    // ==========================================

    private void checkParams() {
        List<Ast.Param> old = function.params;
        moved = new int[old.size()];
        java.util.Arrays.fill(moved, -1);
        Set<String> names = new HashSet<>();
        boolean optional = false;
        for (int i = 0; i < change.params().size(); i++) {
            String name;
            boolean omittable;
            switch (change.params().get(i)) {
                case Keep k -> {
                    if (k.index() < 0 || k.index() >= old.size() || moved[k.index()] >= 0) throw new Refused("bad_params", String.valueOf(k.index()));
                    moved[k.index()] = i;
                    name = old.get(k.index()).name.name;
                    omittable = old.get(k.index()).defaultValue != null;
                }
                case Add a -> {
                    name = a.name();
                    if (name == null || !IDENT.matcher(name).matches() || Lexer.KEYWORDS.contains(name) || Parser.TYPE_KEYWORDS.contains(name)) {
                        throw new Refused("bad_name", String.valueOf(name));
                    }
                    List<Diagnostic> diags = new ArrayList<>();
                    if (a.type() == null || Parser.parseType(a.type().strip(), false, diags) == null || !diags.isEmpty()) {
                        throw new Refused("bad_type", String.valueOf(a.type()));
                    }
                    for (String code : new String[]{a.value(), a.defaultValue()}) {
                        String problem = code == null ? null : BlockEdit.expressionProblem(code);
                        if (problem != null) throw new Refused(BlockEdit.BAD_CODE, name + ": " + problem);
                    }
                    omittable = a.defaultValue() != null;
                }
            }
            if (!names.add(name)) throw new Refused("bad_params", name);
            if (optional && !omittable) throw new Refused("optional_order", name);
            optional |= omittable;
        }
    }

    /** 宣言の引数の並びとラベル。 */
    private void declaration(Rewriter w) {
        List<Ast.Param> old = function.params;
        boolean same = change.params().size() == old.size();
        for (int i = 0; same && i < old.size(); i++) same = moved[i] == i;
        if (!same) {
            List<Piece> pieces = new ArrayList<>();
            for (Param p : change.params()) {
                switch (p) {
                    case Keep k -> pieces.add(Piece.old(k.index(), null));
                    case Add a -> pieces.add(Piece.fresh(a.type().strip() + " " + a.name() + (a.defaultValue() == null ? "" : " = " + a.defaultValue().strip()), false));
                }
            }
            w.list(function.name.span().end(), old, pieces);
        }
        BlockAttribute block = function.block;
        String text = w.tree.source().text();
        if (change.label() == null) {
            if (block == null) return;
            String label = adjusted(block.label.value);
            if (!label.equals(block.label.value)) w.replace(block.label.span(), Formatter.quote(label));
            return;
        }
        if (change.label().isEmpty()) {
            if (block == null) return;
            int end = block.span().end();
            while (end < text.length() && Character.isWhitespace(text.charAt(end))) end++;
            w.replace(new Span(block.span().start(), end), "");
            return;
        }
        if (!(w.tree.parent(function) instanceof ClassDecl) || function.name.name.equals(Declarations.ENTRY_NAME)) {
            throw new Refused("block_place", function.name.name);
        }
        List<String> all = new ArrayList<>();
        List<String> required = new ArrayList<>();
        for (Param p : change.params()) {
            String name = p instanceof Keep k ? old.get(k.index()).name.name : ((Add) p).name();
            all.add(name);
            if (p instanceof Keep k ? old.get(k.index()).defaultValue == null : ((Add) p).defaultValue() == null) required.add(name);
        }
        String quoted = Formatter.quote(completed(change.label(), all, required));
        if (block != null) {
            w.replace(block.label.span(), quoted);
            return;
        }
        int start = function.span().start();
        int line = start;
        while (line > 0 && (text.charAt(line - 1) == ' ' || text.charAt(line - 1) == '\t')) line--;
        w.replace(new Span(start, start), "[Block(" + quoted + ")]\n" + text.substring(line, start));
    }

    /** 今のラベルから消す引数の差し込みを除き、足す必須の引数を後ろに付ける。ラベルがもともと正しくなければ変えない。 */
    private String adjusted(String label) {
        BlockLabel parsed = BlockLabel.parse(label, new ArrayList<>());
        if (parsed == null) return label;
        StringBuilder sb = new StringBuilder(label);
        List<BlockLabel.Slot> slots = parsed.slots();
        for (int i = slots.size() - 1; i >= 0; i--) {
            BlockLabel.Slot s = slots.get(i);
            int index = -1;
            for (int p = 0; p < moved.length; p++) if (function.params.get(p).name.name.equals(s.name())) index = p;
            if (index < 0 || moved[index] >= 0) continue;
            int end = s.end();
            boolean gap = s.start() == 0 || sb.charAt(s.start() - 1) == ' ';
            if (gap && end < sb.length() && sb.charAt(end) == ' ') end++; // 空白が 2 つ続かないように
            sb.delete(s.start(), end);
        }
        StringBuilder out = new StringBuilder(sb.toString().strip());
        if (sb.length() == label.length()) out = sb;
        for (Param p : change.params()) if (p instanceof Add a && a.defaultValue() == null) out.append(" {").append(a.name()).append('}');
        return out.toString();
    }

    /** 書いたラベルを確かめ、足りない必須の引数を後ろに付ける（「ブロックにする」でも使う）。 */
    static String completed(String label, List<String> all, List<String> required) {
        List<BlockLabel.Problem> problems = new ArrayList<>();
        BlockLabel parsed = BlockLabel.parse(label, problems);
        if (parsed == null) throw new Refused("bad_label", problems.get(0).fault().name().toLowerCase(java.util.Locale.ROOT) + ": " + problems.get(0).name());
        Set<String> seen = new HashSet<>();
        for (BlockLabel.Slot s : parsed.slots()) {
            if (!all.contains(s.name())) throw new Refused("bad_label", "unknown: " + s.name());
            if (!seen.add(s.name())) throw new Refused("bad_label", "repeated: " + s.name());
        }
        StringBuilder sb = new StringBuilder(label);
        for (String name : required) if (!seen.contains(name)) sb.append(" {").append(name).append('}');
        return sb.toString();
    }

    /** {@link #completed} の結果か、失敗の理由（{@link Refactor#extract} 用）。 */
    static Refactor.Result label(String label, List<String> params) {
        try {
            return Refactor.Result.ok(completed(label, params, params));
        } catch (Refused r) {
            return Refactor.Result.fail(r.reason, r.getMessage());
        }
    }

    // ==========================================
    // 呼び出し
    // ==========================================

    /** 1 つのファイルの中の、この関数の名前の出てくる所をすべて直す。 */
    private void calls(String file, String open, Refactor.View view, Rewriter w) {
        BlockTree tree = view.own();
        CheckResult check = view.analysis().check();
        Set<String> removed = new HashSet<>();
        if (file.equals(home)) for (int i = 0; i < moved.length; i++) if (moved[i] < 0) removed.add(home + "#" + tree.id(function.params.get(i)));
        for (int i = 0; i < tree.size(); i++) {
            if (!(tree.node(i) instanceof Ident id)) continue;
            Symbol s = check.resolutions().get(id);
            if (s == null || s.declaration() == null) continue;
            Node parent = tree.parent(id);
            if (s.kind() == Symbol.Kind.PARAM && !removed.isEmpty() && removed.contains(view.where(s))) {
                boolean name = parent instanceof Ast.Param p && p.name == id || parent instanceof NamedArg n && n.name == id;
                if (!name) throw new Refused("param_used", id.name + " " + place(file, open, tree, id));
            }
            if (s.kind() != Symbol.Kind.FUNCTION || !view.where(s).equals(declared) || parent instanceof FunctionDecl f && f.name == id) continue;
            Node callee = parent instanceof Member m && m.property == id ? m : id;
            Node user = tree.parent(callee);
            if (user instanceof Call c && c.callee == callee) call(file, open, view, w, c);
            else if (!(user instanceof NameOf)) throw new Refused("used_as_value", place(file, open, tree, id));
        }
    }

    private static String place(String file, String open, BlockTree tree, Node n) {
        return (file.equals(open) ? "" : file + ":") + tree.source().locate(n.span().start());
    }

    private void call(String file, String open, Refactor.View view, Rewriter w, Call c) {
        BlockTree tree = view.own();
        List<Ast.Param> old = function.params;
        // 渡した値の行き先（今の番号）
        int[] slots = new int[c.args.size()];
        boolean[] filled = new boolean[old.size()];
        boolean named = false;
        for (int i = 0; i < slots.length; i++) {
            slots[i] = -1;
            if (c.args.get(i) instanceof NamedArg n) {
                named = true;
                for (int p = 0; p < old.size(); p++) if (old.get(p).name.name.equals(n.name.name)) slots[i] = p;
            } else if (!named && i < old.size()) {
                slots[i] = i;
            }
            if (slots[i] < 0 || filled[slots[i]]) throw new Refused("bad_call", place(file, open, tree, c));
            filled[slots[i]] = true;
        }
        for (int p = 0; p < filled.length; p++) if (!filled[p] && old.get(p).defaultValue == null) throw new Refused("bad_call", place(file, open, tree, c));

        List<Given> positional = new ArrayList<>();
        List<Given> byName = new ArrayList<>();
        CheckResult check = view.analysis().check();
        for (int i = 0; i < slots.length; i++) {
            Weight weight = weigh(c.args.get(i), check);
            int to = moved[slots[i]];
            if (to < 0) {
                if (weight == Weight.EFFECT) throw new Refused("argument_effect", old.get(slots[i]).name.name + " " + place(file, open, tree, c.args.get(i)));
                continue;
            }
            (c.args.get(i) instanceof NamedArg ? byName : positional).add(new Given(i, to, weight, null));
        }
        List<Given> added = new ArrayList<>();
        for (int i = 0; i < change.params().size(); i++) {
            if (!(change.params().get(i) instanceof Add a)) continue;
            if (a.value() != null) added.add(new Given(-1, i, Weight.CONST, a.value().strip()));
            else if (a.defaultValue() == null) throw new Refused("value_needed", a.name() + " " + place(file, open, tree, c));
        }

        // 位置で渡すものを新しい順に並べる。評価の順が変わって結果に出うるなら、書いた順のまま名前で渡す
        List<Given> sorted = new ArrayList<>(positional);
        sorted.addAll(added);
        sorted.sort(Comparator.comparingInt(Given::to));
        if (!keepsOrder(sorted)) {
            sorted = new ArrayList<>(positional);
            sorted.addAll(added);
        }
        // 前から続くものは位置で渡し、残りの足す値は、前から名前で渡しているものの後ろに置く
        int front = 0;
        while (front < sorted.size() && sorted.get(front).to() == front) front++;
        List<Given> order = new ArrayList<>(sorted.subList(0, front));
        List<Given> rest = sorted.subList(front, sorted.size());
        rest.stream().filter(g -> g.arg() >= 0).forEach(order::add);
        order.addAll(byName);
        rest.stream().filter(g -> g.arg() < 0).forEach(order::add);
        List<Piece> pieces = new ArrayList<>();
        boolean changed = order.size() != slots.length;
        boolean names = false;
        for (int i = 0; i < order.size(); i++) {
            Given g = order.get(i);
            boolean already = g.arg() >= 0 && c.args.get(g.arg()) instanceof NamedArg;
            names |= already || g.to() != i;
            String prefix = names && !already ? name(g.to()) + ": " : null;
            changed |= g.arg() != i || prefix != null;
            pieces.add(g.arg() >= 0 ? Piece.old(g.arg(), prefix) : new Piece(-1, prefix, g.code(), true));
        }
        if (changed) w.list(c.callee.span().end(), c.args, pieces);
    }

    private String name(int index) {
        return change.params().get(index) instanceof Keep k ? function.params.get(k.index()).name.name : ((Add) change.params().get(index)).name();
    }

    /** 渡す値 1 つ。{@code arg} は今の実引数の番号（足すものは -1）、{@code to} は新しい引数の番号。 */
    private record Given(int arg, int to, Weight weight, String code) {
    }

    /** 並べ替えた後の評価の順でも、結果が変わらないか。 */
    private static boolean keepsOrder(List<Given> sorted) {
        for (int i = 0; i < sorted.size(); i++) {
            for (int j = i + 1; j < sorted.size(); j++) {
                Given a = sorted.get(i);
                Given b = sorted.get(j);
                if (a.arg() < 0 || b.arg() < 0 || a.arg() < b.arg()) continue;
                boolean reads = a.weight() != Weight.EFFECT && b.weight() != Weight.EFFECT;
                if (!reads && a.weight() != Weight.CONST && b.weight() != Weight.CONST) return false;
            }
        }
        return true;
    }

    // ==========================================
    // 式の重さ
    // ==========================================

    /** 式を評価すること自体の影響。 */
    enum Weight {
        /** いつ評価しても同じ値（リテラル・const・列挙の項目）。 */
        CONST,
        /** 値を読むだけ（変数・項目）。失敗せず、ほかに影響しない。 */
        READ,
        /** 何かを変える・待つ・失敗しうる（呼び出し・代入・{@code await}・配列の要素・整数の割り算など）。分からないものもこれ。 */
        EFFECT;

        Weight max(Weight other) {
            return compareTo(other) >= 0 ? this : other;
        }
    }

    static Weight weigh(Expr e, CheckResult check) {
        return switch (e) {
            case NumberLit n -> Weight.CONST;
            case StringLit s -> Weight.CONST;
            case CharLit c -> Weight.CONST;
            case BoolLit b -> Weight.CONST;
            case NullLit n -> Weight.CONST;
            case DefaultExpr d -> Weight.CONST;
            case NameOf n -> Weight.CONST;
            case ThisExpr t -> Weight.READ;
            case Lambda l -> Weight.READ; // 作るだけ（中の変数は、呼ばれたときの値を見る）
            case Ident id -> weigh(check.resolutions().get(id));
            case NamedArg n -> weigh(n.value, check);
            case NotNull n -> weigh(n.operand, check);
            case Unary u -> weigh(u.operand, check);
            case Binary b -> {
                boolean fails = (b.op.equals("/") || b.op.equals("%")) && Types.nonNull(typeOf(check, b)) != Types.DOUBLE;
                yield fails ? Weight.EFFECT : weigh(b.left, check).max(weigh(b.right, check));
            }
            case Conditional c -> weigh(c.test, check).max(weigh(c.then, check)).max(weigh(c.otherwise, check));
            case TupleExpr t when t.form == TupleExpr.Form.PLAIN -> all(t.elements, check);
            case ArrayLit a -> all(a.elements, check);
            case InterpolatedString s -> all(s.exprs, check);
            case Cast c -> numeric(typeOf(check, c)) && numeric(typeOf(check, c.operand)) ? weigh(c.operand, check) : Weight.EFFECT;
            case Member m -> member(m, check);
            default -> Weight.EFFECT;
        };
    }

    private static Weight all(List<Expr> parts, CheckResult check) {
        Weight w = Weight.READ;
        for (Expr e : parts) w = w.max(weigh(e, check));
        return w;
    }

    private static Weight weigh(Symbol s) {
        if (s == null || s.computed()) return Weight.EFFECT; // 式のプロパティは、自分のプログラムを動かす
        return s.kind() == Symbol.Kind.CONST || s.kind() == Symbol.Kind.TYPE ? Weight.CONST : Weight.READ;
    }

    /** {@code a.B}。{@code a} が null になりうるなら、読むだけで失敗しうる（{@code a!.B} も同じ）。 */
    private static Weight member(Member m, CheckResult check) {
        Symbol s = check.resolutions().get(m.property);
        if (s != null && s.computed()) return Weight.EFFECT;
        Type owner = typeOf(check, m.object);
        if (owner instanceof Type.TypeName t) return t.enumType() != null || s != null && s.kind() == Symbol.Kind.CONST ? Weight.CONST : Weight.READ;
        if (owner == Types.ERROR || owner == Types.JSON || m.object instanceof NotNull || Types.isNullable(owner) && !m.optional) return Weight.EFFECT;
        return Weight.READ.max(weigh(m.object, check));
    }

    private static Type typeOf(CheckResult check, Node n) {
        Type t = check.typeOf(n);
        return t == null ? Types.ERROR : t;
    }

    private static boolean numeric(Type t) {
        return t == Types.INT || t == Types.DOUBLE || t instanceof Type.EnumType;
    }

    // ==========================================
    // 書き換え
    // ==========================================

    /**
     * 並びの 1 つ。{@code index} は今の番号（足すものは -1 で、{@code code} がその文字）、{@code prefix} は前に付ける {@code 名前: }。
     * {@code value} は呼び出しに足した値か。
     */
    private record Piece(int index, String prefix, String code, boolean value) {
        static Piece old(int index, String prefix) {
            return new Piece(index, prefix, null, false);
        }

        static Piece fresh(String code, boolean value) {
            return new Piece(-1, null, code, value);
        }
    }

    /** 1 つのファイルの書き換え。写した文字の、前と後の位置の対応を覚える（名前が同じものを指すかを確かめるため）。 */
    private static final class Rewriter {
        final BlockTree tree;
        /** 始まりの位置 → 書き換え（入れ子になる。引数の中の呼び出しなど）。 */
        final TreeMap<Integer, Edit> edits = new TreeMap<>();
        /** 呼び出しに足した値の、後の文字での範囲。 */
        final List<Span> values = new ArrayList<>();
        private final String text;
        private final List<Token> tokens;
        private final StringBuilder out = new StringBuilder();
        /** {前の位置, 後の位置, 長さ}（前の位置の順ではない）。 */
        private final TreeMap<Integer, int[]> copies = new TreeMap<>();

        /** {@code parts} は {@link Span}（写す。中の書き換えも当てる）・文字・{@link Piece}（足した値）。 */
        private record Edit(Span span, List<Object> parts) {
        }

        Rewriter(BlockTree tree) {
            this.tree = tree;
            this.text = tree.source().text();
            this.tokens = Lexer.lex(tree.source(), new ArrayList<>()).tokens();
        }

        void replace(Span span, String with) {
            edits.put(span.start(), new Edit(span, List.of(with)));
        }

        /**
         * {@code from} の後の最初の括弧の中の並び {@code old} を {@code pieces} にする。コメントは付いている引数と一緒に動き、消す引数のものは
         * 消える。改行して並べていれば、そのまま改行して並べる。
         */
        void list(int from, List<? extends Node> old, List<Piece> pieces) {
            Span inside = parentheses(from);
            int n = old.size();
            List<List<Comment>> before = new ArrayList<>();
            List<List<Comment>> behind = new ArrayList<>();
            for (int i = 0; i <= n; i++) {
                before.add(new ArrayList<>());
                behind.add(new ArrayList<>());
            }
            for (Comment c : tree.parsed().comments()) {
                if (!inside.contains(c.span()) || old.stream().anyMatch(a -> a.span().contains(c.span()))) continue;
                int next = 0;
                while (next < n && old.get(next).span().start() < c.span().start()) next++;
                boolean sameLine = next > 0 && text.substring(old.get(next - 1).span().end(), c.span().start()).indexOf('\n') < 0;
                if (sameLine || next == n && n > 0) behind.get(next - 1).add(c);
                else before.get(next).add(c); // 引数がなければ、先頭に残す
            }
            String head = n == 0 ? "" : blank(inside.start(), before.get(0).isEmpty() ? old.get(0).span().start() : before.get(0).get(0).span().start());
            int last = n == 0 ? 0 : old.get(n - 1).span().end();
            if (n > 0) for (Comment c : behind.get(n - 1)) last = Math.max(last, c.span().end());
            String tail = n == 0 ? "" : blank(last, inside.end());
            String gap = head.indexOf('\n') >= 0 ? head : " ";
            if (n > 1 && text.substring(old.get(0).span().end(), old.get(1).span().start()).matches(",\\s+")) {
                gap = text.substring(old.get(0).span().end() + 1, old.get(1).span().start());
            }

            List<Object> parts = new ArrayList<>();
            if (n == 0) for (Comment c : before.get(0)) parts.add(c.text() + (c.kind() == Comment.Kind.LINE ? "\n" : pieces.isEmpty() ? "" : " "));
            if (!pieces.isEmpty()) parts.add(head);
            for (int i = 0; i < pieces.size(); i++) {
                Piece p = pieces.get(i);
                List<Comment> after = p.index() < 0 ? List.of() : behind.get(p.index());
                if (p.index() >= 0) for (Comment c : before.get(p.index())) parts.add(c.text() + (c.kind() == Comment.Kind.LINE ? "\n" : " "));
                if (p.prefix() != null) parts.add(p.prefix());
                parts.add(p.index() < 0 ? p : old.get(p.index()).span());
                for (Comment c : after) if (c.kind() == Comment.Kind.BLOCK) parts.add(" " + c.text());
                if (i < pieces.size() - 1) parts.add(",");
                for (Comment c : after) if (c.kind() == Comment.Kind.LINE) parts.add(" " + c.text() + "\n");
                if (i < pieces.size() - 1) parts.add(gap);
            }
            if (!pieces.isEmpty()) parts.add(tail);
            edits.put(inside.start(), new Edit(inside, parts));
        }

        private String blank(int from, int to) {
            String s = text.substring(from, Math.max(from, to));
            return s.isBlank() ? s : "";
        }

        /** {@code from} の後の最初の {@code (} と、対応する {@code )} の間。 */
        private Span parentheses(int from) {
            int i = Collections.binarySearch(tokens.stream().map(t -> t.span().start()).toList(), from);
            if (i < 0) i = -i - 1;
            while (!tokens.get(i).is("(")) i++;
            int start = tokens.get(i).span().end();
            int depth = 0;
            for (; ; i++) {
                Token t = tokens.get(i);
                if (t.is("(") || t.is("[") || t.is("{") || t.kind() == Token.Kind.INTERP_HEAD) depth++;
                else if ((t.is(")") || t.is("]") || t.is("}") || t.kind() == Token.Kind.INTERP_TAIL) && --depth == 0) return new Span(start, t.span().start());
            }
        }

        void run() {
            emit(new Span(0, text.length()), -1);
        }

        String text() {
            return out.toString();
        }

        /** {@code range} を、中の書き換えを当てて写す。{@code outer} は囲む書き換えの始まり（引数 1 つ目の始まりと同じことがある）。 */
        private void emit(Span range, int outer) {
            int at = range.start();
            for (Map.Entry<Integer, Edit> e = at == outer ? edits.higherEntry(at) : edits.ceilingEntry(at); e != null && e.getValue().span().end() <= range.end() && e.getKey() < range.end();
                 e = e.getValue().span().length() == 0 ? edits.higherEntry(at) : edits.ceilingEntry(at)) {
                Edit edit = e.getValue();
                copy(at, edit.span().start());
                for (Object part : edit.parts()) {
                    switch (part) {
                        case Span s -> emit(s, edit.span().start());
                        case Piece p -> {
                            if (p.value()) values.add(new Span(out.length(), out.length() + p.code().length()));
                            out.append(p.code());
                        }
                        default -> out.append((String) part);
                    }
                }
                at = edit.span().end();
            }
            copy(at, range.end());
        }

        private void copy(int from, int to) {
            if (to <= from) return;
            copies.put(from, new int[]{from, out.length(), to - from});
            out.append(text, from, to);
        }

        /** 前の位置の文字の、後の位置（消えたなら -1）。 */
        int map(int offset) {
            Map.Entry<Integer, int[]> e = copies.floorEntry(offset);
            return e == null || offset >= e.getValue()[0] + e.getValue()[2] ? -1 : e.getValue()[1] + offset - e.getValue()[0];
        }
    }

    // ==========================================
    // 確かめる
    // ==========================================

    /** 変えた後のファイルで、残った名前がどれも前と同じものを指し、診断が増えも減りもせず、足した値が読むだけのものか。 */
    private void verify(Source file, String open, Refactor.View old, Map<String, Rewriter> rewritten, List<Source> after, Function<Parser.Result, Declarations> decls) {
        Parser.Result parsed = Parser.parse(file);
        String prefix = file.name().equals(open) ? "" : file.name() + ":";
        if (parsed.hasErrors()) throw new Refused("syntax", prefix + parsed.diagnostics().get(0).describe(file));
        Refactor.View now = Refactor.View.of(parsed, after, decls.apply(parsed));
        List<Diagnostic> fresh = new ArrayList<>(now.analysis().diagnostics());
        List<String> known = new ArrayList<>(Refactor.codes(old.analysis().diagnostics()));
        fresh.removeIf(d -> known.remove(d.code().id()));
        if (!fresh.isEmpty()) {
            Diagnostic d = fresh.get(0);
            throw new Refused("type_changed", (now.analysis().isOwn(d) ? prefix : "") + d.describe(now.analysis().source()));
        }
        if (!known.isEmpty()) throw new Refused("type_changed", prefix + known.get(0));

        Rewriter own = rewritten.get(file.name());
        Map<Integer, Ident> idents = new HashMap<>();
        for (int i = 0; i < now.own().size(); i++) if (now.own().node(i) instanceof Ident id) idents.put(id.nameSpan().start(), id);
        for (int i = 0; i < old.own().size(); i++) {
            if (!(old.own().node(i) instanceof Ident id)) continue;
            int at = own == null ? id.nameSpan().start() : own.map(id.nameSpan().start());
            if (at < 0) continue; // 消した引数の中
            Ident same = idents.get(at);
            Symbol a = old.analysis().check().resolutions().get(id);
            Symbol b = same == null ? null : now.analysis().check().resolutions().get(same);
            if (same == null || !identity(old, a, rewritten).equals(identity(now, b, Map.of()))) {
                throw new Refused("captured", id.name + " " + place(file.name(), open, old.own(), id));
            }
        }
        if (own == null) return;
        for (Span value : own.values) {
            Expr found = null;
            for (int i = 0; i < now.own().size() && found == null; i++) if (now.own().node(i) instanceof Expr e && e.span().equals(value)) found = e;
            if (found == null || weigh(found, now.analysis().check()) == Weight.EFFECT) throw new Refused("value_effect", file.text().substring(value.start(), value.end()));
        }
    }

    /** 記号の宣言（ファイルと、変えた後の文字での宣言の終わりの位置と、名前）。 */
    private static String identity(Refactor.View view, Symbol s, Map<String, Rewriter> rewritten) {
        if (s == null) return "";
        if (s.declaration() == null) return "#" + s.name();
        Source source = view.analysis().source();
        int offset = s.declaration().span().end() - 1;
        String file = source.fileAt(offset).name();
        int local = source.position(offset).offset();
        Rewriter w = rewritten.get(file);
        return file + "#" + (w == null ? local : w.map(local)) + "#" + s.name();
    }
}
