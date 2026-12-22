package com.nishiyu.lunex.script.lang.syntax;

import com.nishiyu.lunex.script.lang.Span;

import java.util.ArrayList;
import java.util.List;

/**
 * Lunex Script の構文木。文字表示とブロック表示の共通の正本（決定 LO-2）。
 *
 * <p>各ノードは範囲（{@link Span}）とコメントを持つ。括弧は木に残さない（書式化で優先順位から決め直す）。
 * ただし意味が変わる {@code (a?.b).c} のために {@link Expr#parenthesized} を記録する。
 * {@link Node#children()} は子をソース順に返す（コメントの付け先探し・走査・深さの計算に使う）。
 */
public final class Ast {

    private Ast() {
    }

    // ==================================================================
    // 基底
    // ==================================================================

    public abstract static sealed class Node
            permits Program, Stmt, Expr, TypeNode, Declarator, BlockAttribute, Param, SwitchCase, TypeMember, TypeParam, EnumMember, Pattern, SwitchArm, WithInit,
            TupleElement, CatchClause {

        private Span span;
        private List<Comment> leading = List.of();
        private List<Comment> trailing = List.of();
        private List<Comment> dangling = List.of();
        /** 直前の兄弟との間に空行がある（文・項目の並びで書き戻す）。 */
        boolean blankLineBefore;
        /** 木の高さ（葉は 1）。構文解析で数え、上限を超える入力を拒む。 */
        int depth = 1;

        Node(Span span) {
            this.span = span;
        }

        public Span span() {
            return span;
        }

        void setSpan(Span span) {
            this.span = span;
        }

        public List<Comment> leading() {
            return leading;
        }

        public List<Comment> trailing() {
            return trailing;
        }

        /** 子がないノードの内側のコメント（空のブロック・空の引数など）。 */
        public List<Comment> dangling() {
            return dangling;
        }

        public boolean blankLineBefore() {
            return blankLineBefore;
        }

        void addLeading(Comment c) {
            if (leading.isEmpty()) leading = new ArrayList<>(2);
            leading.add(c);
        }

        void addTrailing(Comment c) {
            if (trailing.isEmpty()) trailing = new ArrayList<>(2);
            trailing.add(c);
        }

        void addDangling(Comment c) {
            if (dangling.isEmpty()) dangling = new ArrayList<>(2);
            dangling.add(c);
        }

        public boolean hasComments() {
            return !leading.isEmpty() || !trailing.isEmpty() || !dangling.isEmpty();
        }

        /** 子ノード（ソース順）。 */
        public abstract List<Node> children();

        static List<Node> list(Object... parts) {
            List<Node> out = new ArrayList<>();
            for (Object p : parts) {
                if (p == null) continue;
                if (p instanceof Node n) out.add(n);
                else if (p instanceof List<?> l) for (Object o : l) if (o != null) out.add((Node) o);
            }
            return out;
        }
    }

    /**
     * ファイル全体。C# の部分集合として、正しいプログラムは {@code using} の並びとクラス 1 つ（PC-1）。
     * 構文解析は一番外側の文も受け付け（入力中の文字や部品の検査のため）、並びの誤りは検査で出す。
     */
    public static final class Program extends Node {
        public final List<Stmt> body;

        public Program(Span span, List<Stmt> body) {
            super(span);
            this.body = body;
        }

        /** 一番外側の最初のクラス（なければ null）。 */
        public ClassDecl classDecl() {
            for (Stmt s : body) if (s instanceof ClassDecl c) return c;
            return null;
        }

        /** クラスのメンバー（クラスがなければ一番外側の文。部品だけを解析したとき）。 */
        public List<Stmt> members() {
            ClassDecl c = classDecl();
            return c != null ? c.members : body;
        }

        @Override
        public List<Node> children() {
            return list(body);
        }
    }

    // ==================================================================
    // 文
    // ==================================================================

    public abstract static sealed class Stmt extends Node
            permits UsingDirective, ClassDecl, EnumDecl, RecordDecl, VarDecl, FunctionDecl, Return, If, Switch, For, ForEach, While, DoWhile, Break,
            Continue, Block, Try, Throw, ExprStmt, Empty, ErrorStmt {
        Stmt(Span span) {
            super(span);
        }
    }

    /** 宣言の修飾子。並びは書式化の正規の順（アクセス → static → override → readonly）。 */
    public enum Modifier {
        PUBLIC, PROTECTED, INTERNAL, PRIVATE, STATIC, OVERRIDE, READONLY;

        /** ソースでの書き方（{@code public} など）。 */
        public String text() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        /** アクセスの修飾子か（1 つの宣言に 1 つまで）。 */
        public boolean isAccess() {
            return ordinal() <= PRIVATE.ordinal();
        }

        public static Modifier of(String text) {
            for (Modifier m : values()) if (m.text().equals(text)) return m;
            return null;
        }
    }

    /** 書いた修飾子 1 つ（診断の位置のために範囲を持つ。構文木の子ではない）。 */
    public record Mod(Modifier kind, Span span) {
    }

    /** 修飾子の並びに {@code kind} があるか。 */
    public static boolean has(List<Mod> mods, Modifier kind) {
        for (Mod m : mods) if (m.kind == kind) return true;
        return false;
    }

    /** 式の中で宣言する変数（C# の expression variable）。{@code declaration} は {@link TypePattern} か、{@code out} の {@link DeclExpr}。 */
    public record ExpressionVariable(Ident name, Node declaration) {
    }

    /**
     * {@code roots} の式の中で宣言する変数: パターンの変数（{@code Mob m} の {@code m}。PC-6b）と {@code out var n} の {@code n}（PC-6f）。
     * 破棄 {@code _} を除く。どちらも C# と同じ範囲の規則に従う。
     * ラムダ・ローカル関数・{@code switch} 式の腕は別の範囲なので中を見ない（腕の前の調べる式は見る）。
     * 検査器とコンパイラーが同じ規則で範囲の頭に変数を置くのに使う。
     */
    public static List<ExpressionVariable> expressionVariables(Node... roots) {
        List<ExpressionVariable> out = new ArrayList<>();
        java.util.ArrayDeque<Node> stack = new java.util.ArrayDeque<>();
        for (int i = roots.length - 1; i >= 0; i--) if (roots[i] != null) stack.push(roots[i]);
        while (!stack.isEmpty()) {
            Node n = stack.pop();
            if (n instanceof Lambda || n instanceof FunctionDecl || n instanceof SwitchArm) continue;
            if (n instanceof TypePattern tp && tp.designation != null && !tp.designation.name.equals("_")) {
                out.add(new ExpressionVariable(tp.designation, tp));
            }
            if (n instanceof OutArg o && o.target instanceof DeclExpr d && !d.isDiscard()) out.add(new ExpressionVariable(d.name, d));
            List<Node> children = n.children();
            for (int i = children.size() - 1; i >= 0; i--) stack.push(children.get(i));
        }
        return out;
    }

    /**
     * 文に書いた分解（{@code var (a, b) = t;}・{@code (a, b) = (b, a);}。PC-6e）なら、その代入。違えば null。分解は文として
     * （と {@code for} の初期化・更新、値を返さない関数の {@code =>} の後に）だけ書ける。
     */
    public static Assign deconstruction(Expr e) {
        return e instanceof Assign a && !a.parenthesized && a.op.equals("=") && a.target instanceof TupleExpr ? a : null;
    }

    /** 分解の対象の中で宣言する変数（{@code var (a, (b, _))} の a と b。書いた順。破棄 {@code _} を除く。PC-6e）。 */
    public static List<DeclExpr> declaredVariables(Expr target) {
        List<DeclExpr> out = new ArrayList<>();
        collectDeclared(target, out);
        return out;
    }

    private static void collectDeclared(Expr target, List<DeclExpr> out) {
        if (target instanceof DeclExpr d && !d.isDiscard()) out.add(d);
        if (target instanceof TupleExpr t) for (Expr e : t.elements) collectDeclared(e, out);
    }

    /** {@code using System.Linq;}（PC-1）。名前は点でつないだ 1 つの名前として持つ。 */
    public static final class UsingDirective extends Stmt {
        public final Ident name;

        public UsingDirective(Span span, Ident name) {
            super(span);
            this.name = name;
        }

        @Override
        public List<Node> children() {
            return list(name);
        }
    }

    /**
     * {@code public class Maid : AiScript { … }}（PC-1）。プログラムの外枠で、メンバーはフィールド（{@link VarDecl}）と
     * メソッド（{@link FunctionDecl}）。
     */
    public static final class ClassDecl extends Stmt {
        public final List<Mod> modifiers;
        public final Ident name;
        /** 基底のクラス（なければ null）。 */
        public final TypeNode base;
        public final List<Stmt> members;

        public ClassDecl(Span span, List<Mod> modifiers, Ident name, TypeNode base, List<Stmt> members) {
            super(span);
            this.modifiers = modifiers;
            this.name = name;
            this.base = base;
            this.members = members;
        }

        @Override
        public List<Node> children() {
            return list(name, base, members);
        }
    }

    /**
     * {@code public enum State { Idle, Walking = 5, Running }}（PC-6a）。プログラムのクラスの中にだけ書ける（C# の入れ子の型）。
     * 値の型は int。{@code singleLine} は中括弧の中を 1 行に書いた（書式化で 1 行のまま書き戻す）。
     */
    public static final class EnumDecl extends Stmt {
        public final List<Mod> modifiers;
        public final Ident name;
        public final List<EnumMember> members;
        public final boolean singleLine;

        public EnumDecl(Span span, List<Mod> modifiers, Ident name, List<EnumMember> members, boolean singleLine) {
            super(span);
            this.modifiers = modifiers;
            this.name = name;
            this.members = members;
            this.singleLine = singleLine;
        }

        @Override
        public List<Node> children() {
            return list(name, members);
        }
    }

    /** 列挙の項目 1 つ（{@code Walking = 5}。値を省けば前の項目の値 + 1、先頭なら 0）。 */
    public static final class EnumMember extends Node {
        public final Ident name;
        /** 書いた値（省いたら null）。 */
        public final Expr value;

        public EnumMember(Span span, Ident name, Expr value) {
            super(span);
            this.name = name;
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return list(name, value);
        }
    }

    /**
     * {@code record Waypoint(int X, int Z);}・{@code record Waypoint(int X, int Z) { メソッド }}（PC-6d）。プログラムのクラスの中にだけ書ける
     * （C# の入れ子の型）。{@code params} は位置指定の項目、{@code members} は本体（メソッドだけ。それ以外は検査で誤りにする）。
     * {@code bodyStart} は本体の {@code {} の位置（本体がなく {@code ;} で終わるなら -1）。
     */
    public static final class RecordDecl extends Stmt {
        public final List<Mod> modifiers;
        public final Ident name;
        public final List<Param> params;
        public final List<Stmt> members;
        public final int bodyStart;

        public RecordDecl(Span span, List<Mod> modifiers, Ident name, List<Param> params, List<Stmt> members, int bodyStart) {
            super(span);
            this.modifiers = modifiers;
            this.name = name;
            this.params = params;
            this.members = members;
            this.bodyStart = bodyStart;
        }

        public boolean hasBody() {
            return bodyStart >= 0;
        }

        @Override
        public List<Node> children() {
            return list(name, params, members);
        }
    }

    public enum VarKind {
        /** {@code var x = …;}（型は初期値から決める）。 */
        VAR,
        /** {@code int x = …;}（型を書いた変数）。 */
        TYPED,
        /** {@code const int x = …;}（定数）。 */
        CONST
    }

    /** {@code int a = 1, b = 2;}・{@code var a = 1;}・{@code const int A = 1;}。型は全部の名前で共通。 */
    public static final class VarDecl extends Stmt {
        /** 修飾子（クラスのフィールドの {@code private}・{@code readonly} など。ローカル変数では空）。 */
        public final List<Mod> modifiers;
        public final VarKind kind;
        /** 書いた型（{@code var} なら null）。 */
        public final TypeNode type;
        public final List<Declarator> declarators;

        public VarDecl(Span span, VarKind kind, TypeNode type, List<Declarator> declarators) {
            this(span, List.of(), kind, type, declarators);
        }

        public VarDecl(Span span, List<Mod> modifiers, VarKind kind, TypeNode type, List<Declarator> declarators) {
            super(span);
            this.modifiers = modifiers;
            this.kind = kind;
            this.type = type;
            this.declarators = declarators;
        }

        /** 自動プロパティ（{@code int X { get; set; }}）の宣言か（PC-6i）。 */
        public boolean property() {
            return declarators.size() == 1 && declarators.get(0).accessors != null;
        }

        @Override
        public List<Node> children() {
            return list(type, declarators);
        }
    }

    /** 自動プロパティのアクセサー 1 つ（{@code get;}・{@code private set;}。PC-6i。構文木の子ではない）。 */
    public record Accessor(boolean set, List<Mod> modifiers, Span span) {
    }

    public static final class Declarator extends Node {
        public final Ident name;
        /** 自動プロパティ {@code int X { get; set; }} のアクセサー（書いた順。フィールド・変数なら null。PC-6i）。 */
        public final List<Accessor> accessors;
        public final Expr init;

        public Declarator(Span span, Ident name, Expr init) {
            this(span, name, null, init);
        }

        public Declarator(Span span, Ident name, List<Accessor> accessors, Expr init) {
            super(span);
            this.name = name;
            this.accessors = accessors;
            this.init = init;
        }

        @Override
        public List<Node> children() {
            return list(name, init);
        }
    }

    /** 関数の宣言とラムダに共通の形。 */
    public interface FunctionLike {
        /** 名前（ラムダなら null）。 */
        Ident name();

        List<Param> params();

        /** 戻り値の型（ラムダなら null）。 */
        TypeNode returnType();

        /** {@link Block} か、{@code =>} の後の式。 */
        Node body();

        boolean isAsync();

        Span span();
    }

    /** {@code int add(int a, int b) { … }}・{@code async Task<int> f() { … }}・{@code int twice(int x) => x * 2;}。 */
    public static final class FunctionDecl extends Stmt implements FunctionLike {
        /** 自作ブロックのラベル {@code [Block("…")]}（PK-2。なければ null）。実行には影響しない。 */
        public final BlockAttribute block;
        /** 修飾子（クラスのメソッドの {@code public}・{@code static}・{@code override} など。ローカル関数では空）。 */
        public final List<Mod> modifiers;
        public final boolean async;
        public final TypeNode returnType;
        public final Ident name;
        public final List<Param> params;
        /** {@link Block} か、{@code =>} の後の式。 */
        public final Node body;
        /** 式のプロパティ {@code int Total => a + b;}（PC-6i）。引数がなく、名前を読むと本体の式を計算する。 */
        public final boolean property;

        public FunctionDecl(Span span, boolean async, TypeNode returnType, Ident name, List<Param> params, Node body) {
            this(span, List.of(), async, returnType, name, params, body);
        }

        public FunctionDecl(Span span, List<Mod> modifiers, boolean async, TypeNode returnType, Ident name, List<Param> params,
                            Node body) {
            this(span, null, modifiers, async, returnType, name, params, body);
        }

        public FunctionDecl(Span span, BlockAttribute block, List<Mod> modifiers, boolean async, TypeNode returnType, Ident name,
                            List<Param> params, Node body) {
            this(span, block, modifiers, async, returnType, name, params, body, false);
        }

        private FunctionDecl(Span span, BlockAttribute block, List<Mod> modifiers, boolean async, TypeNode returnType, Ident name,
                             List<Param> params, Node body, boolean property) {
            super(span);
            this.property = property;
            this.block = block;
            this.modifiers = modifiers;
            this.async = async;
            this.returnType = returnType;
            this.name = name;
            this.params = params;
            this.body = body;
        }

        /** {@code public int Total => a + b;}（PC-6i）。 */
        public static FunctionDecl property(Span span, List<Mod> modifiers, TypeNode type, Ident name, Expr body) {
            return new FunctionDecl(span, null, modifiers, false, type, name, List.of(), body, true);
        }

        @Override public Ident name() { return name; }
        @Override public List<Param> params() { return params; }
        @Override public TypeNode returnType() { return returnType; }
        @Override public Node body() { return body; }
        @Override public boolean isAsync() { return async; }

        @Override
        public List<Node> children() {
            return list(block, returnType, name, params, body);
        }
    }

    /** 属性 {@code [Block("{target} を攻撃する")]}（PK-2）。ほかの属性は構文解析が拒む。 */
    public static final class BlockAttribute extends Node {
        public final StringLit label;

        public BlockAttribute(Span span, StringLit label) {
            super(span);
            this.label = label;
        }

        @Override
        public List<Node> children() {
            return list(label);
        }
    }

    /** 引数。ラムダでは型を省ける（{@code type} が null）。 */
    public static final class Param extends Node {
        public final TypeNode type;
        public final Ident name;
        public final Expr defaultValue;

        public Param(Span span, TypeNode type, Ident name, Expr defaultValue) {
            super(span);
            this.type = type;
            this.name = name;
            this.defaultValue = defaultValue;
        }

        @Override
        public List<Node> children() {
            return list(type, name, defaultValue);
        }
    }

    public static final class Return extends Stmt {
        public final Expr value;

        public Return(Span span, Expr value) {
            super(span);
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return list(value);
        }
    }

    public static final class If extends Stmt {
        public final Expr test;
        public final Stmt then;
        public final Stmt otherwise;

        public If(Span span, Expr test, Stmt then, Stmt otherwise) {
            super(span);
            this.test = test;
            this.then = then;
            this.otherwise = otherwise;
        }

        @Override
        public List<Node> children() {
            return list(test, then, otherwise);
        }
    }

    public static final class Switch extends Stmt {
        public final Expr discriminant;
        public final List<SwitchCase> cases;

        public Switch(Span span, Expr discriminant, List<SwitchCase> cases) {
            super(span);
            this.discriminant = discriminant;
            this.cases = cases;
        }

        @Override
        public List<Node> children() {
            return list(discriminant, cases);
        }
    }

    /** {@code case パターン when 条件:}（PC-6b）か {@code default:}。 */
    public static final class SwitchCase extends Node {
        /** {@code default} なら null。{@code case 1:} は定数のパターン。 */
        public final Pattern pattern;
        /** {@code when} の条件（なければ null）。 */
        public final Expr guard;
        public final List<Stmt> body;

        public SwitchCase(Span span, Pattern pattern, Expr guard, List<Stmt> body) {
            super(span);
            this.pattern = pattern;
            this.guard = guard;
            this.body = body;
        }

        @Override
        public List<Node> children() {
            return list(pattern, guard, body);
        }
    }

    public static final class For extends Stmt {
        /** {@link VarDecl}、{@link ExprStmt}、または null。 */
        public final Stmt init;
        public final Expr test;
        public final Expr update;
        public final Stmt body;

        public For(Span span, Stmt init, Expr test, Expr update, Stmt body) {
            super(span);
            this.init = init;
            this.test = test;
            this.update = update;
            this.body = body;
        }

        @Override
        public List<Node> children() {
            return list(init, test, update, body);
        }
    }

    /** {@code foreach (var x in xs)}・{@code foreach (Entity e in list)}・{@code foreach (var (k, v) in dict)}（PC-6e）。 */
    public static final class ForEach extends Stmt {
        /** 書いた型（{@code var} なら null）。 */
        public final TypeNode type;
        /** 反復の変数（分解なら null）。 */
        public final Ident name;
        /** 要素を分解して受ける変数（{@code var (k, v)}。変数 1 つなら null。PC-6e）。 */
        public final TupleExpr target;
        public final Expr iterable;
        public final Stmt body;

        public ForEach(Span span, TypeNode type, Ident name, TupleExpr target, Expr iterable, Stmt body) {
            super(span);
            this.type = type;
            this.name = name;
            this.target = target;
            this.iterable = iterable;
            this.body = body;
        }

        @Override
        public List<Node> children() {
            return list(type, name, target, iterable, body);
        }
    }

    public static final class While extends Stmt {
        public final Expr test;
        public final Stmt body;

        public While(Span span, Expr test, Stmt body) {
            super(span);
            this.test = test;
            this.body = body;
        }

        @Override
        public List<Node> children() {
            return list(test, body);
        }
    }

    public static final class DoWhile extends Stmt {
        public final Stmt body;
        public final Expr test;

        public DoWhile(Span span, Stmt body, Expr test) {
            super(span);
            this.body = body;
            this.test = test;
        }

        @Override
        public List<Node> children() {
            return list(body, test);
        }
    }

    public static final class Break extends Stmt {
        public Break(Span span) {
            super(span);
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    public static final class Continue extends Stmt {
        public Continue(Span span) {
            super(span);
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    public static final class Block extends Stmt {
        public final List<Stmt> body;
        /** ソースで 1 行に書かれていた（{@code { x = 1; }}）。文が 1 つまでなら 1 行のまま書き戻す。 */
        public final boolean singleLine;

        public Block(Span span, List<Stmt> body, boolean singleLine) {
            super(span);
            this.body = body;
            this.singleLine = singleLine;
        }

        @Override
        public List<Node> children() {
            return list(body);
        }
    }

    /** {@code try { … } catch (型 名前) when (条件) { … } finally { … }}（PC-6g）。{@code catch} か {@code finally} の少なくとも一方がある。 */
    public static final class Try extends Stmt {
        public final Block body;
        public final List<CatchClause> catches;
        /** なければ null。 */
        public final Block finallyBody;

        public Try(Span span, Block body, List<CatchClause> catches, Block finallyBody) {
            super(span);
            this.body = body;
            this.catches = catches;
            this.finallyBody = finallyBody;
        }

        @Override
        public List<Node> children() {
            return list(body, catches, finallyBody);
        }
    }

    /** {@code catch}・{@code catch (型)}・{@code catch (型 名前)} と、続く {@code when (条件)}（PC-6g）。 */
    public static final class CatchClause extends Node {
        /** 型のない {@code catch} なら null。 */
        public final TypeNode type;
        /** 例外の変数（なければ null）。 */
        public final Ident name;
        /** {@code when} の条件（なければ null）。 */
        public final Expr guard;
        public final Block body;

        public CatchClause(Span span, TypeNode type, Ident name, Expr guard, Block body) {
            super(span);
            this.type = type;
            this.name = name;
            this.guard = guard;
            this.body = body;
        }

        @Override
        public List<Node> children() {
            return list(type, name, guard, body);
        }
    }

    /** {@code throw 例外;} と、{@code catch} の中の {@code throw;}（{@code value} が null。PC-6g）。 */
    public static final class Throw extends Stmt {
        public final Expr value;

        public Throw(Span span, Expr value) {
            super(span);
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return list(value);
        }
    }

    public static final class ExprStmt extends Stmt {
        public final Expr expr;

        public ExprStmt(Span span, Expr expr) {
            super(span);
            this.expr = expr;
        }

        @Override
        public List<Node> children() {
            return list(expr);
        }
    }

    public static final class Empty extends Stmt {
        public Empty(Span span) {
            super(span);
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    /** 構文エラーで読み飛ばした文。原文をそのまま持ち、書式化でも消さない。 */
    public static final class ErrorStmt extends Stmt {
        public final String text;

        public ErrorStmt(Span span, String text) {
            super(span);
            this.text = text;
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    // ==================================================================
    // 式
    // ==================================================================

    public abstract static sealed class Expr extends Node
            permits Ident, ThisExpr, NumberLit, StringLit, CharLit, InterpolatedString, BoolLit, NullLit, ArrayLit, NamedArg, OutArg, Lambda,
            Unary, Update, Binary, Assign, Conditional, Call, Member, Index, New, Cast, Await, IsPattern, SwitchExpr, WithExpr,
            TupleExpr, DeclExpr, ThrowExpr, NotNull, DefaultExpr, NameOf, FromEnd, RangeExpr, ErrorExpr {
        /** ソースで括弧に囲まれていた。 */
        public boolean parenthesized;

        Expr(Span span) {
            super(span);
        }
    }

    public static final class Ident extends Expr {
        public final String name;
        /**
         * {@code this.name} と書いた（PC-6i）。クラスのメンバーとホストから継承した名前だけを指し、同じ名前のローカル変数に隠されない。
         * 範囲は {@code this.} を含む（名前だけの範囲は {@link #nameSpan}）。
         */
        public final boolean viaThis;

        public Ident(Span span, String name) {
            this(span, name, false);
        }

        public Ident(Span span, String name, boolean viaThis) {
            super(span);
            this.name = name;
            this.viaThis = viaThis;
        }

        /** 名前の字句の範囲（{@code this.x} の x）。 */
        public Span nameSpan() {
            return viaThis ? new Span(span().end() - name.length(), span().end()) : span();
        }

        /** 書いたとおりの形（{@code x}・{@code this.x}）。 */
        public String text() {
            return viaThis ? "this." + name : name;
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    /**
     * 値としての {@code this}（PC-6i）。record のメソッドの受け手（{@code this with { … }}・{@code this.X}）。クラスのメンバーの
     * {@code this.x} は 1 つの {@link Ident}（{@link Ident#viaThis}）で、クラス自身の値としては使えない。
     */
    public static final class ThisExpr extends Expr {
        public ThisExpr(Span span) {
            super(span);
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    /** 数値。小数点・指数・末尾の {@code d} がなければ int。 */
    public static final class NumberLit extends Expr {
        /** 原文（{@code 0xFF}・{@code 1_000} などの書き方を残す）。 */
        public final String raw;
        public final boolean integer;
        /** 整数の値（{@code integer} のとき）。int の範囲は検査器が確かめる。 */
        public final long intValue;
        public final double value;

        public NumberLit(Span span, String raw, boolean integer, long intValue, double value) {
            super(span);
            this.raw = raw;
            this.integer = integer;
            this.intValue = intValue;
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    public static final class StringLit extends Expr {
        public final String value;
        /** 逐語的 {@code @"…"}・生文字列 {@code """…"""} の原文（書式化でそのまま残す。改行は LF。PC-6h）。普通の文字列なら null。 */
        public final String raw;

        public StringLit(Span span, String value) {
            this(span, value, null);
        }

        public StringLit(Span span, String value, String raw) {
            super(span);
            this.value = value;
            this.raw = raw;
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    /** {@code 'a'}（PC-6h。UTF-16 の 1 単位）。 */
    public static final class CharLit extends Expr {
        public final char value;

        public CharLit(Span span, char value) {
            super(span);
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    /** {@code x!}（PC-6h。null でないとみなす。実行時には何もしない）。 */
    public static final class NotNull extends Expr {
        public final Expr operand;

        public NotNull(Span span, Expr operand) {
            super(span);
            this.operand = operand;
        }

        @Override
        public List<Node> children() {
            return list(operand);
        }
    }

    /** {@code default(T)}・{@code default}（{@code type} が null。型は渡す先から決める。PC-6h）。 */
    public static final class DefaultExpr extends Expr {
        public final TypeNode type;

        public DefaultExpr(Span span, TypeNode type) {
            super(span);
            this.type = type;
        }

        @Override
        public List<Node> children() {
            return list(type);
        }
    }

    /** {@code nameof(x)}・{@code nameof(a.b)}（PC-6h。最後の名前の文字列の定数）。中は {@link Ident} と {@link Member} だけ。 */
    public static final class NameOf extends Expr {
        public final Expr target;

        public NameOf(Span span, Expr target) {
            super(span);
            this.target = target;
        }

        /** 文字列になる名前。 */
        public String name() {
            return target instanceof Member m ? m.property.name : target instanceof Ident i ? i.name : "";
        }

        @Override
        public List<Node> children() {
            return list(target);
        }
    }

    /** {@code xs[^1]} の {@code ^1}（後ろから数えた位置。{@link Index} の添字と {@link RangeExpr} の端にだけ書ける。PC-6h）。 */
    public static final class FromEnd extends Expr {
        public final Expr operand;

        public FromEnd(Span span, Expr operand) {
            super(span);
            this.operand = operand;
        }

        @Override
        public List<Node> children() {
            return list(operand);
        }
    }

    /** {@code xs[1..3]} の {@code 1..3}（端は省ける。{@link Index} の添字にだけ書ける。PC-6h）。 */
    public static final class RangeExpr extends Expr {
        public final Expr start;
        public final Expr end;

        public RangeExpr(Span span, Expr start, Expr end) {
            super(span);
            this.start = start;
            this.end = end;
        }

        @Override
        public List<Node> children() {
            return list(start, end);
        }
    }

    /** {@code $"価格: {price}"}。 */
    public static final class InterpolatedString extends Expr {
        /** 文字の部分の原文（エスケープ・{@code {{}}} を含む）。{@code exprs.size() + 1} 個。 */
        public final List<String> raws;
        /** 文字の部分の中身。 */
        public final List<String> cooked;
        public final List<Expr> exprs;
        /** 置換ごとの幅と書式（どちらもなければ null。{@code exprs} と同じ数。PC-6f）。 */
        public final List<HoleFormat> formats;

        /**
         * 置換の幅と書式 {@code {x,5:F1}}（PC-6f）。
         *
         * @param width  幅の式（なければ null。定数だけ。負なら左寄せ）
         * @param format 書式の文字（なければ null）
         * @param at     書式の位置（なければ null）
         */
        public record HoleFormat(Expr width, String format, Span at) {
        }

        public InterpolatedString(Span span, List<String> raws, List<String> cooked, List<Expr> exprs, List<HoleFormat> formats) {
            super(span);
            this.raws = raws;
            this.cooked = cooked;
            this.exprs = exprs;
            this.formats = formats;
        }

        @Override
        public List<Node> children() {
            List<Node> out = new ArrayList<>();
            for (int i = 0; i < exprs.size(); i++) {
                out.add(exprs.get(i));
                if (formats.get(i) != null && formats.get(i).width() != null) out.add(formats.get(i).width());
            }
            return out;
        }
    }

    public static final class BoolLit extends Expr {
        public final boolean value;

        public BoolLit(Span span, boolean value) {
            super(span);
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    public static final class NullLit extends Expr {
        public NullLit(Span span) {
            super(span);
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    /** {@code [1, 2, 3]}（C# のコレクション式）。 */
    public static final class ArrayLit extends Expr {
        public final List<Expr> elements;
        /** ソースで {@code [} の直後に改行があった（1 要素 1 行で書き戻す）。 */
        public final boolean multiline;

        public ArrayLit(Span span, List<Expr> elements, boolean multiline) {
            super(span);
            this.elements = elements;
            this.multiline = multiline;
        }

        @Override
        public List<Node> children() {
            return list(elements);
        }
    }

    /**
     * 名前付き引数 {@code speed: 1.2}（PC-3。呼び出しの引数にだけ書ける）。C# と同じく位置の引数の後に置き、
     * 引数の名前で渡し先を決める。値は書いた順に評価する。
     */
    public static final class NamedArg extends Expr {
        public final Ident name;
        public final Expr value;

        public NamedArg(Span span, Ident name, Expr value) {
            super(span);
            this.name = name;
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return list(name, value);
        }
    }

    /**
     * {@code out} の引数（PC-6f）: {@code out var n}・{@code out int n}（{@link DeclExpr}）・{@code out n}・{@code out _}（{@link Ident}）。
     * 呼び出しの引数にだけ書ける（名前付き引数 {@code result: out var n} の値にもなる）。
     */
    public static final class OutArg extends Expr {
        public final Expr target;

        public OutArg(Span span, Expr target) {
            super(span);
            this.target = target;
        }

        @Override
        public List<Node> children() {
            return list(target);
        }
    }

    /** {@code x => x + 1}・{@code (int a, int b) => { … }}・{@code async () => …}。 */
    public static final class Lambda extends Expr implements FunctionLike {
        public final List<Param> params;
        /** {@link Block} か、{@code =>} の後の式。 */
        public final Node body;
        public final boolean async;

        public Lambda(Span span, List<Param> params, Node body, boolean async) {
            super(span);
            this.params = params;
            this.body = body;
            this.async = async;
        }

        @Override public Ident name() { return null; }
        @Override public List<Param> params() { return params; }
        @Override public TypeNode returnType() { return null; }
        @Override public Node body() { return body; }
        @Override public boolean isAsync() { return async; }

        @Override
        public List<Node> children() {
            return list(params, body);
        }
    }

    public static final class Unary extends Expr {
        /** {@code ! - + ~} */
        public final String op;
        public final Expr operand;

        public Unary(Span span, String op, Expr operand) {
            super(span);
            this.op = op;
            this.operand = operand;
        }

        @Override
        public List<Node> children() {
            return list(operand);
        }
    }

    public static final class Update extends Expr {
        /** {@code ++} か {@code --} */
        public final String op;
        public final boolean prefix;
        public final Expr target;

        public Update(Span span, String op, boolean prefix, Expr target) {
            super(span);
            this.op = op;
            this.prefix = prefix;
            this.target = target;
        }

        @Override
        public List<Node> children() {
            return list(target);
        }
    }

    /** 二項演算（論理演算 {@code && || ??} を含む）。 */
    public static final class Binary extends Expr {
        public final String op;
        public final Expr left;
        public final Expr right;

        public Binary(Span span, String op, Expr left, Expr right) {
            super(span);
            this.op = op;
            this.left = left;
            this.right = right;
        }

        @Override
        public List<Node> children() {
            return list(left, right);
        }
    }

    public static final class Assign extends Expr {
        /** {@code =}、{@code +=} など。 */
        public final String op;
        public final Expr target;
        public final Expr value;

        public Assign(Span span, String op, Expr target, Expr value) {
            super(span);
            this.op = op;
            this.target = target;
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return list(target, value);
        }
    }

    public static final class Conditional extends Expr {
        public final Expr test;
        public final Expr then;
        public final Expr otherwise;

        public Conditional(Span span, Expr test, Expr then, Expr otherwise) {
            super(span);
            this.test = test;
            this.then = then;
            this.otherwise = otherwise;
        }

        @Override
        public List<Node> children() {
            return list(test, then, otherwise);
        }
    }

    public static final class Call extends Expr {
        public final Expr callee;
        public final List<Expr> args;
        /** {@code f?.(…)}（{@code a?.b()} の {@code ?.} は {@link Member#optional}） */
        public final boolean optional;
        /** ソースで {@code (} の直後に改行があった（1 引数 1 行で書き戻す）。 */
        public final boolean multiline;

        public Call(Span span, Expr callee, List<Expr> args, boolean optional, boolean multiline) {
            super(span);
            this.callee = callee;
            this.args = args;
            this.optional = optional;
            this.multiline = multiline;
        }

        @Override
        public List<Node> children() {
            return list(callee, args);
        }
    }

    public static final class Member extends Expr {
        public final Expr object;
        public final Ident property;
        /** {@code a?.b} */
        public final boolean optional;

        public Member(Span span, Expr object, Ident property, boolean optional) {
            super(span);
            this.object = object;
            this.property = property;
            this.optional = optional;
        }

        @Override
        public List<Node> children() {
            return list(object, property);
        }
    }

    public static final class Index extends Expr {
        public final Expr object;
        public final Expr index;
        /** {@code a?[i]} */
        public final boolean optional;

        public Index(Span span, Expr object, Expr index, boolean optional) {
            super(span);
            this.object = object;
            this.index = index;
            this.optional = optional;
        }

        @Override
        public List<Node> children() {
            return list(object, index);
        }
    }

    /** {@code new Map<string, int>()}、型を文脈から決める {@code new()}（{@code callee} が null）。 */
    public static final class New extends Expr {
        public final Ident callee;
        public final List<TypeNode> typeArgs;
        public final List<Expr> args;

        public New(Span span, Ident callee, List<TypeNode> typeArgs, List<Expr> args) {
            super(span);
            this.callee = callee;
            this.typeArgs = typeArgs;
            this.args = args;
        }

        @Override
        public List<Node> children() {
            return list(callee, typeArgs, args);
        }
    }

    /**
     * 式の中の {@code throw 例外}（PC-6g）。C# と同じく、{@code ??} の右・{@code ?:} の 2 つの枝・{@code =>} の後（関数の本体・
     * {@code switch} 式の腕）だけに書ける。
     */
    public static final class ThrowExpr extends Expr {
        public final Expr value;

        public ThrowExpr(Span span, Expr value) {
            super(span);
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return list(value);
        }
    }

    /** {@code (int)x}・{@code (double)n}。 */
    public static final class Cast extends Expr {
        public final TypeNode type;
        public final Expr operand;

        public Cast(Span span, TypeNode type, Expr operand) {
            super(span);
            this.type = type;
            this.operand = operand;
        }

        @Override
        public List<Node> children() {
            return list(type, operand);
        }
    }

    public static final class Await extends Expr {
        public final Expr operand;

        public Await(Span span, Expr operand) {
            super(span);
            this.operand = operand;
        }

        @Override
        public List<Node> children() {
            return list(operand);
        }
    }

    /** {@code x is パターン}（PC-6b）。 */
    public static final class IsPattern extends Expr {
        public final Expr subject;
        public final Pattern pattern;

        public IsPattern(Span span, Expr subject, Pattern pattern) {
            super(span);
            this.subject = subject;
            this.pattern = pattern;
        }

        @Override
        public List<Node> children() {
            return list(subject, pattern);
        }
    }

    /** {@code x switch { パターン when 条件 => 値, … }}（PC-6b）。 */
    public static final class SwitchExpr extends Expr {
        public final Expr subject;
        public final List<SwitchArm> arms;
        /** ソースで {@code {} の直後に改行があった（1 腕 1 行で書き戻す）。 */
        public final boolean multiline;

        public SwitchExpr(Span span, Expr subject, List<SwitchArm> arms, boolean multiline) {
            super(span);
            this.subject = subject;
            this.arms = arms;
            this.multiline = multiline;
        }

        @Override
        public List<Node> children() {
            return list(subject, arms);
        }
    }

    /** {@code switch} 式の腕 1 つ。 */
    public static final class SwitchArm extends Node {
        public final Pattern pattern;
        /** {@code when} の条件（なければ null）。 */
        public final Expr guard;
        public final Expr value;

        public SwitchArm(Span span, Pattern pattern, Expr guard, Expr value) {
            super(span);
            this.pattern = pattern;
            this.guard = guard;
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return list(pattern, guard, value);
        }
    }

    /** {@code w with { X = 1, Z = 2 }}（PC-6d。record の写しを作り、書いた項目だけを変える）。 */
    public static final class WithExpr extends Expr {
        public final Expr operand;
        public final List<WithInit> inits;
        /** ソースで {@code {} の直後に改行があった（1 項目 1 行で書き戻す）。 */
        public final boolean multiline;

        public WithExpr(Span span, Expr operand, List<WithInit> inits, boolean multiline) {
            super(span);
            this.operand = operand;
            this.inits = inits;
            this.multiline = multiline;
        }

        @Override
        public List<Node> children() {
            return list(operand, inits);
        }
    }

    /** {@code with { … }} の項目 1 つ（{@code X = 1}）。 */
    public static final class WithInit extends Node {
        public final Ident name;
        public final Expr value;

        public WithInit(Span span, Ident name, Expr value) {
            super(span);
            this.name = name;
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return list(name, value);
        }
    }

    /**
     * タプル {@code (1, "a")}・{@code (X: 1, Z: 2)}（PC-6e）。代入の左辺と {@code foreach} では分解の対象
     * （{@code (a, b) = …}・{@code var (a, b) = …}）。要素は式・{@link NamedArg}（要素の名前）・{@link DeclExpr}（分解で宣言する変数）。
     */
    public static final class TupleExpr extends Expr {
        /** 書き方: {@code (…)}、{@code var (…)}、{@code var (…)} の中の入れ子の {@code (…)}。 */
        public enum Form { PLAIN, VAR, INNER }

        public final Form form;
        public final List<Expr> elements;

        public TupleExpr(Span span, Form form, List<Expr> elements) {
            super(span);
            this.form = form;
            this.elements = elements;
        }

        @Override
        public List<Node> children() {
            return list(elements);
        }
    }

    /**
     * 分解か {@code out} の引数（{@link OutArg}。PC-6f）で宣言する変数 1 つ（PC-6e）: {@code (int a, var b) = …} の {@code int a}・{@code var b} と、{@code var (a, b)} の中の名前だけの
     * {@code a}（{@code bare}）。名前が {@code _} なら値を捨てる。
     */
    public static final class DeclExpr extends Expr {
        /** 書いた型（{@code var} なら null）。 */
        public final TypeNode type;
        public final Ident name;
        public final boolean bare;

        public DeclExpr(Span span, TypeNode type, Ident name, boolean bare) {
            super(span);
            this.type = type;
            this.name = name;
            this.bare = bare;
        }

        public boolean isDiscard() {
            return name.name.equals("_");
        }

        @Override
        public List<Node> children() {
            return list(type, name);
        }
    }

    /** 構文エラーの位置に置く式。 */
    public static final class ErrorExpr extends Expr {
        public ErrorExpr(Span span) {
            super(span);
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    // ==================================================================
    // パターン（PC-6b）
    // ==================================================================

    /**
     * {@code is}・{@code switch} のパターン。C# の部分集合: 定数・型（と変数）・関係・{@code not}・{@code and}・{@code or}・破棄 {@code _}。
     * 名前 1 つ（{@code e is Mob}）は構文だけでは型か定数か分からないので {@link ConstantPattern} にし、検査器が型の名前なら型のパターンとして扱う。
     */
    public abstract static sealed class Pattern extends Node
            permits ConstantPattern, TypePattern, RelationalPattern, NotPattern, BinaryPattern, DiscardPattern {
        /** ソースで括弧に囲まれていた。 */
        public boolean parenthesized;

        Pattern(Span span) {
            super(span);
        }
    }

    /** {@code 1}・{@code null}・{@code "a"}・{@code State.Idle}（と、型の名前かもしれない名前 1 つ）。 */
    public static final class ConstantPattern extends Pattern {
        public final Expr value;

        public ConstantPattern(Span span, Expr value) {
            super(span);
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return list(value);
        }
    }

    /** {@code int}・{@code Mob m}・{@code string _}。{@code designation} は変数の名前（なければ null、{@code _} は破棄）。 */
    public static final class TypePattern extends Pattern {
        public final TypeNode type;
        public final Ident designation;

        public TypePattern(Span span, TypeNode type, Ident designation) {
            super(span);
            this.type = type;
            this.designation = designation;
        }

        @Override
        public List<Node> children() {
            return list(type, designation);
        }
    }

    /** {@code > 0}・{@code <= 10}。 */
    public static final class RelationalPattern extends Pattern {
        public final String op;
        public final Expr value;

        public RelationalPattern(Span span, String op, Expr value) {
            super(span);
            this.op = op;
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return list(value);
        }
    }

    public static final class NotPattern extends Pattern {
        public final Pattern operand;

        public NotPattern(Span span, Pattern operand) {
            super(span);
            this.operand = operand;
        }

        @Override
        public List<Node> children() {
            return list(operand);
        }
    }

    /** {@code and}・{@code or}。 */
    public static final class BinaryPattern extends Pattern {
        public final String op;
        public final Pattern left;
        public final Pattern right;

        public BinaryPattern(Span span, String op, Pattern left, Pattern right) {
            super(span);
            this.op = op;
            this.left = left;
            this.right = right;
        }

        @Override
        public List<Node> children() {
            return list(left, right);
        }
    }

    /** {@code _}（{@code switch} 式の腕だけ）。 */
    public static final class DiscardPattern extends Pattern {
        public DiscardPattern(Span span) {
            super(span);
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    // ==================================================================
    // 型
    // ==================================================================

    public abstract static sealed class TypeNode extends Node
            permits NamedType, ArrayType, NullableType, FunctionSig, ObjectType, LiteralType, ObservedType,
            TupleType {
        TypeNode(Span span) {
            super(span);
        }
    }

    /** {@code int}・{@code Entity}・{@code Map<string, int>}・{@code Func<Entity, bool>}・{@code void} など。 */
    public static final class NamedType extends TypeNode {
        /** 型の名前。補助クラスの中の型は {@code Storage.Kind}（PC-7）。 */
        public final String name;
        public final List<TypeNode> args;

        public NamedType(Span span, String name, List<TypeNode> args) {
            super(span);
            this.name = name;
            this.args = args;
        }

        @Override
        public List<Node> children() {
            return list(args);
        }
    }

    /** タプルの型 {@code (int, string)}・{@code (int X, int Z)}（PC-6e）。 */
    public static final class TupleType extends TypeNode {
        public final List<TupleElement> elements;

        public TupleType(Span span, List<TupleElement> elements) {
            super(span);
            this.elements = elements;
        }

        @Override
        public List<Node> children() {
            return list(elements);
        }
    }

    /** タプルの型の要素 1 つ（{@code int X}。名前を書かなければ null）。 */
    public static final class TupleElement extends Node {
        public final TypeNode type;
        public final Ident name;

        public TupleElement(Span span, TypeNode type, Ident name) {
            super(span);
            this.type = type;
            this.name = name;
        }

        @Override
        public List<Node> children() {
            return list(type, name);
        }
    }

    /** {@code T[]}。 */
    public static final class ArrayType extends TypeNode {
        public final TypeNode element;

        public ArrayType(Span span, TypeNode element) {
            super(span);
            this.element = element;
        }

        @Override
        public List<Node> children() {
            return list(element);
        }
    }

    /** {@code T?}（null になりうる）。 */
    public static final class NullableType extends TypeNode {
        public final TypeNode inner;

        public NullableType(Span span, TypeNode inner) {
            super(span);
            this.inner = inner;
        }

        @Override
        public List<Node> children() {
            return list(inner);
        }
    }

    /** 文字列リテラルの型（{@code "command"}）。宣言のイベント名だけに使う。 */
    public static final class LiteralType extends TypeNode {
        public final String value;

        public LiteralType(Span span, String value) {
            super(span);
            this.value = value;
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }

    /** 宣言だけの関数の形 {@code <U> U[] (Func<T, U> f, int? n = null)}（結果の型、引数の並び）。 */
    public static final class FunctionSig extends TypeNode {
        public final List<TypeParam> typeParams;
        public final TypeNode result;
        public final List<TypeMember> params;

        public FunctionSig(Span span, List<TypeParam> typeParams, TypeNode result, List<TypeMember> params) {
            super(span);
            this.typeParams = typeParams;
            this.result = result;
            this.params = params;
        }

        @Override
        public List<Node> children() {
            return list(typeParams, result, params);
        }
    }

    /** 宣言だけの印 {@code observe}: 値を読むだけの関数（条件）。 */
    public static final class ObservedType extends TypeNode {
        public final TypeNode inner;

        public ObservedType(Span span, TypeNode inner) {
            super(span);
            this.inner = inner;
        }

        @Override
        public List<Node> children() {
            return list(inner);
        }
    }

    /** 宣言だけのオブジェクトの形 {@code { int radius; string? filter; }}（{@code T?} の項目は省ける）。 */
    public static final class ObjectType extends TypeNode {
        public final List<TypeMember> members;

        public ObjectType(Span span, List<TypeMember> members) {
            super(span);
            this.members = members;
        }

        @Override
        public List<Node> children() {
            return list(members);
        }
    }

    /** オブジェクトの項目、または関数の形の引数（{@code T name}、{@code T name = null}、{@code params T[] rest}）。 */
    public static final class TypeMember extends Node {
        public final TypeNode type;
        public final String name;
        public final boolean optional;
        public final boolean rest;

        public TypeMember(Span span, TypeNode type, String name, boolean optional, boolean rest) {
            super(span);
            this.type = type;
            this.name = name;
            this.optional = optional;
            this.rest = rest;
        }

        @Override
        public List<Node> children() {
            return list(type);
        }
    }

    public static final class TypeParam extends Node {
        public final String name;

        public TypeParam(Span span, String name) {
            super(span);
            this.name = name;
        }

        @Override
        public List<Node> children() {
            return List.of();
        }
    }
}
