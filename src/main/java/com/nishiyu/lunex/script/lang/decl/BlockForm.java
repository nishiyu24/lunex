package com.nishiyu.lunex.script.lang.decl;

import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Parser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * ラベルの付いた API 1 つの見せ方（PK-0。DESIGN_PLAN.md B §8.5）。日英のラベル（{@link BlockLabel}）と、宣言の型から決まる形・引数を持つ。
 * 形も引数の型も宣言から取り、ラベルには書かない（同じことを 2 度書かない）。
 *
 * @param ja        日本語のラベル
 * @param en        英語のラベル（差し込む引数は日本語と同じ。順は違ってよい）
 * @param shape     ブロックの形
 * @param result    結果の型（{@code Task<T>} なら {@code T}。文とイベントは空）
 * @param awaitable {@code Task} を返す（{@code await} できる）
 * @param args      引数（宣言の順）
 */
public record BlockForm(BlockLabel ja, BlockLabel en, Shape shape, String result, boolean awaitable, List<Arg> args) {

    public BlockForm {
        args = List.copyOf(args);
    }

    /** ブロックの形。値と真偽のブロックは、結果を使わない文としても置ける（C# の式の文）。 */
    public enum Shape {
        /** {@code void}・{@code Task}。 */
        STATEMENT,
        /** {@code bool}・{@code Task<bool>}。 */
        CONDITION,
        /** ほかの型の値。 */
        VALUE,
        /** {@code Tick += () => { … };}。 */
        EVENT
    }

    /** 引数の見せ方。 */
    public enum ArgKind {
        /** 必須。ラベルに必ず書く。 */
        REQUIRED,
        /** 省ける。ラベルになければ「詳しい設定」に出す。 */
        OPTIONAL,
        /** {@code params T[]}。ラベルに必ず書く（差し込みの所に、渡した数だけ欄が並ぶ）。 */
        REST,
        /** イベントで受け取る値（埋める欄ではなく、中で使える変数）。ラベルになければ、ラベルの後ろに出す。 */
        RECEIVED;

        boolean mustAppear() {
            return this == REQUIRED || this == REST;
        }
    }

    /**
     * 引数 1 つ。
     *
     * @param type         宣言の型（{@code double}・{@code Entity?}。はめられる値の型）
     * @param defaultValue 省いたときの値の書き方（{@code 1.2}。省けなければ null）
     * @param declared     この呼び方にあるか。偽なら、引数の多い呼び方にだけある（{@code Bt.Retry(child)} の {@code times}）
     */
    public record Arg(String name, String type, ArgKind kind, String defaultValue, boolean declared) {
    }

    // ==========================================
    // 宣言から作る
    // ==========================================

    /**
     * 関数・項目の形（呼び方が 1 つのもの）。
     *
     * @param label     日英のラベル
     * @param signature 宣言の型（{@code Act (Entity target, double speed = 1.2)}・{@code double}）
     * @param problems  ラベルの誤りの文を足す先
     * @return ラベルに誤りがあれば null。型が読めないときも null（型の誤りは宣言の検証が出すので、ここでは足さない）
     */
    public static BlockForm ofMember(Doc label, String signature, List<String> problems) {
        return ofOverload(label, signature, signature, Map.of(), problems);
    }

    /**
     * 引数を後ろから省いた多重定義の 1 つ（{@code Bt.Retry(child)} と {@code Bt.Retry(3, child)}）。どの呼び方も同じラベルを使い、
     * ラベルは {@code fullest} の引数で書く。省いた呼び方のブロックでも、既定値の欄を見せられる。
     *
     * @param signature この呼び方の宣言の型（{@code Node (Node child)}）
     * @param fullest   すべての引数を持つ呼び方（{@code Node (int times, Node child)}）
     * @param defaults  呼び方によって省ける引数の既定値の書き方（{@code times → 3}）
     */
    public static BlockForm ofOverload(Doc label, String signature, String fullest, Map<String, String> defaults, List<String> problems) {
        Ast.TypeNode own = parse(signature);
        Ast.TypeNode full = parse(fullest);
        if (own == null || full == null) return null;
        Set<String> declared = new HashSet<>();
        if (own instanceof Ast.FunctionSig f) for (Ast.TypeMember m : f.params) declared.add(m.name);
        List<Arg> args = new ArrayList<>();
        Ast.TypeNode result = full;
        if (full instanceof Ast.FunctionSig f) {
            result = f.result;
            for (Ast.TypeMember m : f.params) {
                String defaultValue = defaults.get(m.name);
                if (m.optional) {
                    String rest = fullest.substring(m.type.span().end(), m.span().end()); // 「 speed = 1.2」
                    defaultValue = rest.substring(rest.indexOf('=') + 1).trim();
                }
                ArgKind kind = m.rest ? ArgKind.REST : defaultValue != null ? ArgKind.OPTIONAL : ArgKind.REQUIRED;
                args.add(new Arg(m.name, slice(fullest, m.type.span()), kind, defaultValue, declared.contains(m.name)));
            }
        }
        return typed(result, fullest, (shape, type, task) -> build(label, shape, type, task, args, problems));
    }

    /**
     * 自作ブロック（属性 {@code [Block("…")]} の付いたメソッド。PK-2）の形。ラベルは書いた人の 1 つの言語で、日英とも同じものを使う。
     *
     * @param text     メソッドを書いたソースの文字
     * @param problems ラベルの誤りを足す先（位置はラベルの文字の中）
     * @return ラベルに誤りがあれば null
     */
    public static BlockForm ofMethod(Ast.FunctionDecl f, String text, List<BlockLabel.Problem> problems) {
        List<Arg> args = new ArrayList<>();
        for (Ast.Param p : f.params) {
            String defaultValue = p.defaultValue == null ? null : slice(text, p.defaultValue.span());
            args.add(new Arg(p.name.name, slice(text, p.type.span()), defaultValue == null ? ArgKind.REQUIRED : ArgKind.OPTIONAL, defaultValue, true));
        }
        int before = problems.size();
        BlockLabel label = BlockLabel.parse(f.block.label.value, problems);
        if (label != null) problems.addAll(label.check(args));
        if (problems.size() > before) return null;
        return typed(f.returnType, text, (shape, type, task) -> new BlockForm(label, label, shape, type, task, args));
    }

    private interface Typed {
        BlockForm make(Shape shape, String result, boolean awaitable);
    }

    /** 結果の型から決まる形。 */
    private static BlockForm typed(Ast.TypeNode result, String text, Typed out) {
        boolean task = false;
        String type = slice(text, result.span());
        if (result instanceof Ast.NamedType n && n.name.equals("Task")) {
            task = true;
            type = n.args.isEmpty() ? "void" : slice(text, n.args.get(0).span());
        }
        Shape shape = switch (type) {
            case "void" -> Shape.STATEMENT;
            case "bool" -> Shape.CONDITION;
            default -> Shape.VALUE;
        };
        return out.make(shape, shape == Shape.STATEMENT ? "" : type, task);
    }

    /** イベントの形。受け取る値は、ラベルに書いても書かなくてもよい。 */
    public static BlockForm ofEvent(Doc label, List<String> paramTypes, List<String> paramNames, List<String> problems) {
        List<Arg> args = new ArrayList<>();
        for (int i = 0; i < paramNames.size(); i++) args.add(new Arg(paramNames.get(i), paramTypes.get(i), ArgKind.RECEIVED, null, true));
        return build(label, Shape.EVENT, "", false, args, problems);
    }

    /** 宣言の型（関数なら条件の印 {@code observe} を外す）。読めなければ null。 */
    private static Ast.TypeNode parse(String signature) {
        List<Diagnostic> diags = new ArrayList<>();
        Ast.TypeNode t = Parser.parseType(signature, true, diags);
        if (!diags.isEmpty()) return null;
        return t instanceof Ast.ObservedType o ? o.inner : t;
    }

    private static String slice(String text, Span span) {
        return text.substring(span.start(), span.end());
    }

    private static BlockForm build(Doc label, Shape shape, String result, boolean awaitable, List<Arg> args, List<String> problems) {
        if (!label.isComplete()) {
            problems.add("（日英）がそろっていない");
            return null;
        }
        int before = problems.size();
        BlockLabel ja = read("（日本語）", label.ja(), args, problems);
        BlockLabel en = read("（英語）", label.en(), args, problems);
        if (problems.size() > before) return null;
        // 言語で見える引数が変わると、同じプログラムの値が片方では「詳しい設定」に隠れる
        Set<String> inJa = names(ja);
        Set<String> inEn = names(en);
        if (!inJa.equals(inEn)) {
            problems.add("は日英で差し込みが違う（日本語 " + sorted(inJa) + "、英語 " + sorted(inEn) + "）");
            return null;
        }
        return new BlockForm(ja, en, shape, result, awaitable, args);
    }

    private static BlockLabel read(String language, String text, List<Arg> args, List<String> problems) {
        List<BlockLabel.Problem> found = new ArrayList<>();
        BlockLabel label = BlockLabel.parse(text, found);
        if (label != null) found.addAll(label.check(args));
        for (BlockLabel.Problem p : found) problems.add(language + message(p, args));
        return label;
    }

    private static String message(BlockLabel.Problem p, List<Arg> args) {
        return switch (p.fault()) {
            case SYNTAX -> "の " + (p.start() + 1) + " 文字目の " + p.name() + " を読めない（差し込みは {引数の名前}、波括弧そのものは {{ と }}）";
            case CONTROL -> "の " + (p.start() + 1) + " 文字目に改行などの制御文字がある";
            case BLANK -> "に見せる文字がない";
            case UNKNOWN -> "の {" + p.name() + "} は引数にない（引数: " + args.stream().map(Arg::name).toList() + "）";
            case REPEATED -> "に {" + p.name() + "} が 2 度ある";
            case MISSING -> "に必須の引数 {" + p.name() + "} がない";
        };
    }

    private static Set<String> names(BlockLabel label) {
        return label.slots().stream().map(BlockLabel.Slot::name).collect(Collectors.toSet());
    }

    private static List<String> sorted(Set<String> names) {
        return names.stream().sorted().toList();
    }

    // ==========================================
    // 並べる
    // ==========================================

    /** ブロックに見せる部品。 */
    public sealed interface Piece permits Receiver, Words, Field {
    }

    /** 受け手の式の欄（{@code other.Health} の {@code other}）。 */
    public record Receiver() implements Piece {
    }

    /** ラベルの文字。 */
    public record Words(String text) implements Piece {
    }

    /**
     * 引数の欄。
     *
     * @param given   コードに値が書いてある（偽なら既定値を薄く見せる）
     * @param labeled ラベルの中にある（偽ならラベルの後ろに、引数の名前を付けて見せる）
     */
    public record Field(Arg arg, boolean given, boolean labeled) implements Piece {
    }

    /** ブロックに見せるもの {@code shown} と、「詳しい設定」に回すもの {@code details}（コードに値のない、省ける引数だけ）。 */
    public record Layout(List<Piece> shown, List<Arg> details) {
    }

    /**
     * 呼び出し 1 つの見せ方。コードで渡している値は、ラベルになくても必ず {@code shown} に出す。
     *
     * @param japanese 日本語のラベルを使う
     * @param receiver 受け手を見せる（入口の引数 {@code mob} と、{@code Server} などの入れ物なら見せない）
     * @param given    コードで値を渡している引数の名前
     */
    public Layout layout(boolean japanese, boolean receiver, Set<String> given) {
        for (String g : given) {
            if (args.stream().noneMatch(a -> a.name().equals(g))) throw new IllegalArgumentException("引数にない: " + g);
        }
        List<Piece> shown = new ArrayList<>();
        List<Arg> details = new ArrayList<>();
        if (receiver) shown.add(new Receiver());
        BlockLabel label = japanese ? ja : en;
        for (BlockLabel.Part part : label.parts()) {
            switch (part) {
                case BlockLabel.Words w -> shown.add(new Words(w.text()));
                case BlockLabel.Slot s -> shown.add(new Field(arg(s.name()), given.contains(s.name()), true));
            }
        }
        Set<String> labeled = names(label);
        for (Arg a : args) {
            if (labeled.contains(a.name())) continue;
            if (a.kind() == ArgKind.RECEIVED || given.contains(a.name())) shown.add(new Field(a, given.contains(a.name()), false));
            else details.add(a);
        }
        return new Layout(List.copyOf(shown), List.copyOf(details));
    }

    private Arg arg(String name) {
        for (Arg a : args) if (a.name().equals(name)) return a;
        throw new IllegalStateException(name);
    }
}
