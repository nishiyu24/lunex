package com.nishiyu.lunex.script.lang.check;

import com.nishiyu.lunex.script.lang.DiagCode;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Ast.*;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.decl.BlockForm;
import com.nishiyu.lunex.script.lang.decl.BlockLabel;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.NumberFormat;
import com.nishiyu.lunex.script.lang.types.Exceptions;
import com.nishiyu.lunex.script.lang.types.StandardLibrary;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.TypeResolver;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 名前解決と型検査（PL-1）。C# に近い規則で、型は厳密に確かめる。
 *
 * <ul>
 *   <li>プログラム: {@code using} の並びとクラス 1 つ（PC-1。C# の部分集合）。クラスはホストの基底を継承し、
 *       ホストが決めた形の {@code public override … Main(…)} を書く。メンバーはフィールド（個体ごとの値）とメソッド</li>
 *   <li>補助クラス（PC-7）: ほかのファイルの {@code public static class}。ファイルごとに検査器を 1 つ作り、結果の表（{@link Shared}）を
 *       共有する。型の名前・メンバーの型・定数を全部のファイルで決めてから、本体を調べる（ファイルが互いに使ってよい）</li>
 *   <li>メンバー: フィールドの初期値は関数を呼べず、インスタンスのメンバーを使えない（C# の CS0236）。static のメソッドは
 *       インスタンスのメンバーを使えない。static のフィールドは持てない。readonly のフィールドは初期値でしか値を入れられない</li>
 *   <li>名前: ローカル変数はブロックの範囲。宣言より前の参照、同じ範囲の重複、外側のローカルと同じ名前（C# と同じく誤り）、
 *       宣言していない名前への代入、const・関数・API への代入は誤り。関数はブロックの先頭へ持ち上げる</li>
 *   <li>型: {@code var} は初期値から決める。決まらないもの（{@code null} だけ、空の配列、型のないラムダ）は型を求める。
 *       int → double だけ暗黙に変わり、逆は {@code (int)x}。条件は bool だけ</li>
 *   <li>null: 同じ関数の中の {@code != null} などの確認で絞り込む。宣言の後で代入されない変数（実質的に final）の絞り込みは
 *       内側の関数へ持ち込む。代入されうる捕捉変数の絞り込みは、関数呼び出し・{@code await} の後へ持ち越さない</li>
 *   <li>条件（引数の型に {@code observe} が付いた関数）では、外側の変数への代入と、値を読むだけでない関数の呼び出しを禁じる</li>
 * </ul>
 */
public final class Checker {

    /** 関数 1 つ分の検査の文脈。 */
    static final class FnCtx {
        final FnCtx parent;
        final boolean async;
        /** 値を読むだけの関数（条件）。外側の内側に作った関数も同じ制約を受ける。 */
        final boolean observer;
        final boolean isFunction;
        /** 期待する戻り値の型（null なら本体から推論する。値を返さない関数なら VOID）。 */
        Type expectedReturn;
        final List<Type> returnTypes = new ArrayList<>();
        final List<Node> returnNodes = new ArrayList<>();
        boolean bareReturn;
        /** 副作用（外側への代入・値を読むだけでない呼び出し・await）があった。 */
        boolean effects;
        /** 内側の関数が代入する名前（絞り込みを呼び出しの後へ持ち越さない）。 */
        final Set<String> assignedInClosures;
        /** 本体（内側の関数を含む）で代入される名前（宣言の後で代入されるか）。 */
        final Set<String> assignedInBody;
        final Deque<boolean[]> breakTargets = new ArrayDeque<>();
        /** この関数を含むクラスのメソッド（ラムダ・ローカル関数ならそれを含むメソッド。クラスの外・初期値の中なら null）。 */
        FunctionDecl member;
        /** この関数を含む record（メソッドと、その中のラムダ・ローカル関数。PC-6d）。クラスのメソッドなら null。 */
        RecordDecl record;
        /** メソッドの中のローカル関数（外側のパターンの変数を使えない。PC-6b）。 */
        boolean localFunction;

        FnCtx(FnCtx parent, boolean async, boolean observer, boolean isFunction, Object body) {
            this.parent = parent;
            this.async = async;
            this.observer = observer;
            this.isFunction = isFunction;
            this.assignedInClosures = new HashSet<>();
            this.assignedInBody = new HashSet<>();
            collect(body, false, assignedInClosures);
            collect(body, true, assignedInBody);
        }

        private static void collect(Object body, boolean inClosure, Set<String> out) {
            if (body instanceof Node n) collectAssigned(n, inClosure, out);
            else if (body instanceof List<?> list) for (Object o : list) collectAssigned((Node) o, inClosure, out);
        }
    }

    /** {@code ?.} の鎖の途中の結果: その項目の型と、手前の {@code ?.} で打ち切られうるか。 */
    private record Link(Type own, boolean shorted) {
        Type value() {
            return shorted ? Types.nullable(own) : own;
        }
    }

    /** 条件が真・偽のときの絞り込みの状態。 */
    private record Facts(Map<Symbol, Type> whenTrue, Map<Symbol, Type> whenFalse) {
    }

    /** {@code using} に書ける名前空間（PC-1。API は using なしでも使える）。 */
    public static final List<String> KNOWN_NAMESPACES = List.of(
            "System", "System.Collections.Generic", "System.Linq", "System.Text", "System.Threading.Tasks", "Lunex");

    private static final Set<Modifier> METHOD_MODIFIERS = java.util.EnumSet.of(
            Modifier.PUBLIC, Modifier.PROTECTED, Modifier.INTERNAL, Modifier.PRIVATE, Modifier.STATIC, Modifier.OVERRIDE);
    private static final Set<Modifier> FIELD_MODIFIERS = java.util.EnumSet.of(
            Modifier.PUBLIC, Modifier.PROTECTED, Modifier.INTERNAL, Modifier.PRIVATE, Modifier.STATIC, Modifier.READONLY);
    private static final Set<Modifier> PROPERTY_MODIFIERS = java.util.EnumSet.of(
            Modifier.PUBLIC, Modifier.PROTECTED, Modifier.INTERNAL, Modifier.PRIVATE, Modifier.STATIC);
    private static final Set<Modifier> CONST_MODIFIERS = java.util.EnumSet.of(
            Modifier.PUBLIC, Modifier.PROTECTED, Modifier.INTERNAL, Modifier.PRIVATE);
    private static final Set<Modifier> CLASS_MODIFIERS = java.util.EnumSet.of(Modifier.PUBLIC, Modifier.INTERNAL);
    /** 補助クラス（C# の静的クラス。protected のメンバーは持てない。CS1057。PC-7）。 */
    private static final Set<Modifier> LIBRARY_MODIFIERS = java.util.EnumSet.of(Modifier.PUBLIC, Modifier.INTERNAL, Modifier.STATIC);
    private static final Set<Modifier> LIBRARY_METHOD_MODIFIERS = java.util.EnumSet.of(
            Modifier.PUBLIC, Modifier.INTERNAL, Modifier.PRIVATE, Modifier.STATIC);
    private static final Set<Modifier> LIBRARY_TYPE_MODIFIERS = java.util.EnumSet.of(Modifier.PUBLIC, Modifier.INTERNAL, Modifier.PRIVATE);
    /** record のメソッド（static は書けない。C# より狭い）。 */
    private static final Set<Modifier> RECORD_METHOD_MODIFIERS = CONST_MODIFIERS;
    private static final Set<Modifier> TYPE_MODIFIERS = java.util.EnumSet.of(
            Modifier.PUBLIC, Modifier.PROTECTED, Modifier.INTERNAL, Modifier.PRIVATE);
    /** 型の名前として書ける組み込みの名前（自分の型の名前に使えない。PC-6a）。 */
    private static final Set<String> BUILTIN_TYPE_NAMES = Set.of("Task", "Func", "Action", "Predicate", "Converter", "List",
            "Dictionary", "IEnumerable", "IOrderedEnumerable", "KeyValuePair", "Program", "HashSet", "Queue", "Stack", "StringBuilder");
    /**
     * record の項目・メソッドに使えない名前（PC-6d）: C# の object と、コンパイラが record に作るメンバー。C# では書き換えになるもの
     * （ToString など）もあるが、Lunex では作られるものだけを使う。
     */
    private static final Set<String> RECORD_RESERVED_NAMES = Set.of("Equals", "GetHashCode", "ToString", "GetType", "MemberwiseClone",
            "ReferenceEquals", "Finalize", "EqualityContract", "PrintMembers", "Deconstruct", "Clone");

    /** 全部のファイルの検査器が使う表（PC-7）。 */
    private static final class Shared {
        final List<Diagnostic> diags = new ArrayList<>();
        final Map<Node, Type> types = new IdentityHashMap<>();
        final Map<Ident, Symbol> resolutions = new IdentityHashMap<>();
        final Map<Expr, Type> runtimeChecks = new IdentityHashMap<>();
        final Map<Pattern, Type> patternTypes = new IdentityHashMap<>();
        final Map<Call, String> methodNames = new IdentityHashMap<>();
        final Map<New, Type.Function> constructors = new IdentityHashMap<>();
        final Map<FunctionDecl, Symbol> receivers = new IdentityHashMap<>();
        final Map<Type, Access> userTypes = new LinkedHashMap<>();
        final Map<String, RecordInfo> records = new LinkedHashMap<>();
        final Map<Symbol, Reach> reaches = new IdentityHashMap<>();
        final List<Map.Entry<Ident, List<Param>>> namedToParams = new ArrayList<>();
        final Map<Expr, Object> constants = new HashMap<>();
        /** クラスの const と、調べたか（false: 途中、true: 済み）。 */
        final Map<Symbol, VarDecl> consts = new LinkedHashMap<>();
        final Map<Symbol, Boolean> constState = new HashMap<>();
        /** 補助クラスの検査器（ファイルの名前 → 検査器）。 */
        final Map<String, Checker> libraries = new LinkedHashMap<>();
        /** プログラムの検査器。 */
        Checker main;
    }

    /** 型の修飾子と、それを宣言したクラスの修飾子（{@link #accessMask}）。 */
    private record Access(List<Mod> own, List<Mod> outer) {
    }

    private final Shared shared;
    /** 補助クラスならファイルの名前。プログラムなら null（PC-7）。 */
    private final String library;
    private final Program program;
    /** 構文の誤りのある補助クラス（ないメンバーを、使う側の誤りにしない）。 */
    private boolean broken;
    /** クラス（なければ null）と、そのメンバーの範囲。 */
    private ClassDecl cls;
    private List<Stmt> members = List.of();
    private Scope classScope;
    /** このファイルの record（宣言の順）。 */
    private final List<RecordInfo> ownRecords = new ArrayList<>();
    private final List<Symbol> functions = new ArrayList<>();

    /** 誤りの呼び先の引数を検査している深さ（型のないラムダの引数を続きの誤りにしない）。 */
    private int unknownCallee;
    /** 渡す先の型が決まっている、型のない {@code default}（{@link #checkAssignable}。PC-6h）。 */
    private DefaultExpr targetedDefault;
    /** 呼び出しの引数として、すでに診断した {@code default}（同じ所を 2 度知らせない）。 */
    private final Set<DefaultExpr> rejectedDefaults = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** {@code out} の結果が、呼び出しが true のときだけ null でない変数（{@code q.TryDequeue(out var s)} の s。PC-6h）。 */
    private final Map<Call, Symbol> maybeNullOuts = new IdentityHashMap<>();
    /** {@code using System.Text;} があるか（{@code StringBuilder} に要る。クラスのない部品の検査では求めない。PC-6h）。 */
    private boolean textNamespace = true;

    private final Source source;
    private final Declarations decls;
    /** 型の名前（宣言の型と、プログラムのクラスの中で宣言した enum・record。PC-6a・PC-6d）。 */
    private final Map<String, Type> namedTypes;
    private TypeResolver resolver;
    /** プログラムで宣言した enum・record と、その見える範囲（{@link #checkAccessibility}）。 */
    private final Map<Type, Access> userTypes;
    /** 宣言した record（型の名前 → 宣言とメンバーの範囲。PC-6d）。 */
    private final Map<String, RecordInfo> records;
    /** record のメソッド → 受け手（{@link CheckResult#receivers}）。 */
    private final Map<FunctionDecl, Symbol> receivers;
    /** プログラムのクラスの修飾子（クラスがなければ空）。 */
    private List<Mod> classModifiers = List.of();
    /** 項目を読むために書いた型の名前（{@code State.Idle} の {@code State}。ここ以外で型の名前を値にすると誤り）。 */
    private Ident typeNameAllowed;
    /** {@link #typeNameAllowed} に続く項目の名前（{@code State.Idle} の Idle。PC-6d の {@link #colorColor}）。 */
    private String typeNameMember;
    private final List<Diagnostic> diags;
    private final Map<Node, Type> types;
    private final Map<Ident, Symbol> resolutions;
    private final Map<Expr, Type> runtimeChecks;
    /** 型を調べるパターンと、その型（PC-6b）。 */
    private final Map<Pattern, Type> patternTypes;
    /** 実行器へ渡す名前が書いた名前と違う呼び出し（LINQ。{@link CheckResult#methodNames}）。 */
    private final Map<Call, String> methodNames;
    /** 例外の {@code new} で選んだ呼び方（{@link CheckResult#constructors}。PC-6g）。 */
    private final Map<New, Type.Function> constructors;
    /** 呼び出しの呼び先の項目の名前（{@code xs.Count()} の Count。List の Count を LINQ の Count にする）。 */
    private Ident calleeProperty;
    /** 呼び出しの呼び先の名前（{@code Dist()} の Dist。record のメソッドを呼ばずに値にしていないかを見る。PC-6d）。 */
    private Ident calleeName;
    /** {@link #calleeProperty} の受け手の型。 */
    private Type calleeOwner;
    /** 最後に引数を検査した呼び方（多重定義から選んだもの）。 */
    private Type.Function lastCalled;
    /** 範囲の頭で先に宣言したパターンの変数（パターンを検査するときに結ぶ）。 */
    private final Map<Ident, Symbol> predeclared = new IdentityHashMap<>();
    /**
     * 絞り込みの印: パターンの変数に、値が入っていない経路（{@code if (!(o is int k)) …} の中）。C# の確実な代入の解析に当たり、
     * 読むと {@link DiagCode#UNASSIGNED}。合流ではどちらかの経路で値がなければ残る。
     */
    private static final Type UNASSIGNED = new Type.StringLiteral("\u0000unassigned");

    private Scope scope;
    private FnCtx fn;
    /** フィールドの初期値を検査している深さ（中ではインスタンスのメンバーを使えない）。 */
    private int fieldInit;
    /** プログラムの外に働く処理の記録（static の初期値から届くかを {@link #checkStaticInitializers} で調べる。PC-6i）。 */
    private final Map<Symbol, Reach> reaches;
    /** 今の本体・初期値の記録（const の値などでは null）。 */
    private Reach reach;
    /** まだ初期化していない static のフィールド（書いた順の、今の初期値の分から後ろ）。null にならない参照の型だけ（PC-6i）。 */
    private final Deque<Symbol> pendingStatics = new ArrayDeque<>();
    /** 初期値の中で、呼び出しの引数を検査している深さ（引数のラムダは呼び先が動かしうる）。 */
    private int callDepth;
    private Map<Symbol, Type> narrow = new HashMap<>();
    /** 呼び方の候補を試す間は診断を出さない。 */
    private int quiet;
    /** 黙っている間に出るはずだった誤りの数（呼び方の候補の判定に使う）。 */
    private int suppressedErrors;
    /** 補完の位置に置いた仮の名前（{@link #probe}。なければ null）と、そこへ届いたときの様子。 */
    private Ident probeTarget;
    private Probe probeResult = Probe.NONE;
    /**
     * 自分の関数・record へ渡した名前付き引数の名前と、その引数の並び（検査の終わりに引数の宣言へ結ぶ。名前の変更が呼び出しにも届く）。
     */
    private final List<Map.Entry<Ident, List<Param>>> namedToParams;

    private Checker(Source source, Declarations decls, Program program, String library, Shared shared) {
        this.source = source;
        this.decls = decls;
        this.program = program;
        this.library = library;
        this.shared = shared;
        this.diags = shared.diags;
        this.types = shared.types;
        this.resolutions = shared.resolutions;
        this.runtimeChecks = shared.runtimeChecks;
        this.patternTypes = shared.patternTypes;
        this.methodNames = shared.methodNames;
        this.constructors = shared.constructors;
        this.receivers = shared.receivers;
        this.userTypes = shared.userTypes;
        this.records = shared.records;
        this.reaches = shared.reaches;
        this.namedToParams = shared.namedToParams;
        this.constants = shared.constants;
        this.namedTypes = new LinkedHashMap<>(decls.namedTypes());
        this.resolver = newResolver();
    }

    private TypeResolver newResolver() {
        return new TypeResolver(namedTypes, this::addDiagnostic).requireTextNamespace(() -> !textNamespace)
                .qualified(n -> qualifiedType(n.name, n));
    }

    /** 構文解析の結果を検査する。構文の診断も合わせて返す。 */
    public static CheckResult check(Parser.Result parsed, Declarations decls) {
        return check(parsed, null, Map.of(), parsed.source(), List.of(), decls);
    }

    /**
     * 補助クラス（ファイルの名前 → 構文解析の結果）も合わせて検査する（PC-7）。{@code source} は全部をつないだソースで、
     * どの構文木の位置もその添字。{@code self} は、{@code parsed} 自身が補助クラスのときの名前（プログラムなら null）。{@code found} は、
     * ファイルを集めたときの診断。
     */
    public static CheckResult check(Parser.Result parsed, String self, Map<String, Parser.Result> libraries, Source source,
                                    List<Diagnostic> found, Declarations decls) {
        Checker c = create(parsed, self, libraries, source, decls);
        c.diags.addAll(found);
        c.checkProgram();
        c.linkNamedArguments();
        List<Diagnostic> sorted = new ArrayList<>(c.diags);
        sorted.sort(Comparator.comparingInt((Diagnostic d) -> d.span().start()).thenComparingInt(d -> d.span().end()));
        return new CheckResult(sorted, c.types, c.resolutions, c.runtimeChecks, c.patternTypes, c.methodNames, c.receivers, c.constructors);
    }

    /**
     * 検査して、{@code target}（構文木の中の名前 1 つ）に届いたときの様子を返す（PL-4。エディタの補完）。
     * 見える名前は、検査がその名前の式に届いた時点の範囲から集める。{@code a.target} なら {@code a} の型を返す。
     */
    public static Probe probe(Parser.Result parsed, String self, Map<String, Parser.Result> libraries, Source source, Declarations decls, Ident target) {
        Checker c = create(parsed, self, libraries, source, decls);
        c.probeTarget = target;
        c.checkProgram();
        return c.probeResult;
    }

    private static Checker create(Parser.Result parsed, String self, Map<String, Parser.Result> libraries, Source source, Declarations decls) {
        Shared shared = new Shared();
        Checker c = new Checker(source, decls, parsed.program(), self, shared);
        c.broken = parsed.hasErrors();
        if (self != null) shared.libraries.put(self, c);
        c.diags.addAll(parsed.diagnostics());
        for (Map.Entry<String, Parser.Result> l : libraries.entrySet()) {
            Checker lib = new Checker(source, decls, l.getValue().program(), l.getKey(), shared);
            lib.broken = l.getValue().hasErrors();
            shared.libraries.put(l.getKey(), lib);
            c.diags.addAll(l.getValue().diagnostics());
        }
        return c;
    }

    /** {@code Storage.} の後に書ける名前（補完。PC-7b）。 */
    private List<Probe.Visible> libraryMembers(Checker c) {
        List<Probe.Visible> out = new ArrayList<>();
        for (Symbol s : c.classScope.names.values()) {
            if (s.type == null || c != this && !visible(s.modifiers)) continue;
            out.add(new Probe.Visible(s.name, s.kind, s.valueType(), false));
        }
        return out;
    }

    private void captureProbe(Type expected) {
        Map<String, Probe.Visible> out = new LinkedHashMap<>();
        boolean viaThis = probeTarget.viaThis;
        // this. の後はインスタンスのメンバーだけ。this を使えない所（初期値・static）では何も出さない（PC-6i）
        boolean noThis = fieldInit > 0 || fn.record != null || fn.member != null && Ast.has(fn.member.modifiers, Modifier.STATIC);
        for (Scope s = scope; s != null; s = s.parent) {
            for (Symbol sym : s.names.values()) {
                if (viaThis && (noThis || !s.global || !sym.instanceMember())) continue;
                if (out.containsKey(sym.name) || sym.type == null) continue;
                if (sym.kind != Symbol.Kind.FUNCTION && !sym.initialized) continue; // 宣言より前・初期化中
                if (fn != null && fn.record != null && sym.instanceMember()) continue; // record からクラスのインスタンスは見えない
                Type narrowed = narrow.get(sym);
                if (narrowed == UNASSIGNED) narrowed = null;
                // プロパティは、読んだときの値の型で見せる（PC-6i）
                Symbol.Kind kind = sym.property() ? Symbol.Kind.PROPERTY : sym.kind;
                out.put(sym.name, new Probe.Visible(sym.name, kind, narrowed != null ? narrowed : sym.valueType(), s.global));
            }
        }
        probeResult = new Probe(true, List.copyOf(out.values()), expected, null);
    }

    // ==================================================================
    // 診断
    // ==================================================================

    private void addDiagnostic(Diagnostic d) {
        if (quiet == 0) diags.add(d);
        else if (d.isError()) suppressedErrors++;
    }

    private void report(DiagCode code, Span span, Object... args) {
        addDiagnostic(Diagnostic.of(code, span, args));
    }

    private void report(DiagCode code, Node at, Object... args) {
        report(code, at.span(), args);
    }

    /** 診断に出すソースの抜粋。 */
    private String text(Node n) {
        String s = source.slice(n.span()).replaceAll("\\s+", " ");
        return s.length() > 40 ? s.substring(0, 37) + "..." : s;
    }

    private static String show(Type t) {
        return Types.display(t);
    }

    /** 文の頭の範囲（診断の位置）。 */
    private static Span head(Node n, int length) {
        return new Span(n.span().start(), Math.min(n.span().end(), n.span().start() + length));
    }

    // ==================================================================
    // プログラム
    // ==================================================================

    /** 補助クラスの名前（プログラムなら null。PC-7）。 */
    String library() {
        return library;
    }

    /** すべてのファイルを、宣言・定数・本体の順に調べる（どのファイルも、互いの型・メソッド・定数を使える）。 */
    private void checkProgram() {
        List<Checker> all = new ArrayList<>();
        shared.main = this;
        all.add(this);
        for (Checker l : shared.libraries.values()) if (l != this) all.add(l);
        for (Checker c : all) c.declareTypes();
        for (Checker c : all) c.declareRecordFields();
        for (Checker c : all) for (Stmt s : c.members) c.hoistMember(s, c.functions);
        for (Checker c : all) c.collectConstants();
        for (Symbol s : shared.consts.keySet()) if (!shared.constState.containsKey(s)) checkConstant(s);
        for (Checker c : all) {
            c.checkMembers(c.members);
            c.checkAccessibility(c.members);
        }
        if (cls != null && library == null) checkEntry(cls);
    }

    /** ホストの名前と補助クラス、クラスの外枠、クラスの中の型の名前。 */
    private void declareTypes() {
        Scope global = new Scope(null, true);
        for (Map.Entry<String, Type> e : decls.globals().entrySet()) {
            Symbol s = new Symbol(e.getKey(), Symbol.Kind.GLOBAL, null, null);
            s.type = e.getValue();
            s.initialized = true;
            // 基底クラスから継承したメンバー（Wait・Tick など）は、補助クラスからは見えない（C# と同じ。PC-7）
            if (library == null || !s.instanceMember()) global.names.put(e.getKey(), s);
        }
        for (Map.Entry<String, Checker> l : shared.libraries.entrySet()) {
            if (global.names.containsKey(l.getKey())) continue; // 台帳の名前と同じ（補助クラスの側で診断する）
            Symbol s = new Symbol(l.getKey(), Symbol.Kind.TYPE, l.getValue().program.classDecl(), null);
            s.type = new Type.TypeName(new Type.Library(l.getKey()));
            s.initialized = true;
            s.home = l.getValue();
            global.names.put(l.getKey(), s);
        }
        textNamespace = program.classDecl() == null
                || program.body.stream().anyMatch(s -> s instanceof UsingDirective u && u.name.name.equals("System.Text"));
        for (Stmt s : program.body) {
            switch (s) {
                case UsingDirective u -> {
                    if (cls != null) report(DiagCode.USING_AFTER_CLASS, u);
                    else if (!KNOWN_NAMESPACES.contains(u.name.name)) {
                        report(DiagCode.UNKNOWN_NAMESPACE, u.name, u.name.name, String.join(", ", KNOWN_NAMESPACES));
                    }
                }
                case ClassDecl c -> {
                    if (cls == null) cls = c;
                    else report(DiagCode.MULTIPLE_CLASSES, c.name);
                }
                case Empty e -> {
                }
                case ErrorStmt e -> {
                }
                default -> {
                    // クラスがなければ一番外側の宣言をクラスのメンバーとして調べる（下）。それ以外の文は外枠の誤り
                    if (!(s instanceof FunctionDecl || s instanceof VarDecl) || program.classDecl() != null) {
                        report(DiagCode.TOP_LEVEL_STATEMENT, head(s, 1 + firstWordLength(s)));
                    }
                }
            }
        }
        // クラスのメンバー（C# のクラスのメンバーと同じく、ローカル変数で隠してよい）
        scope = classScope = new Scope(global, true);
        if (cls != null) {
            members = cls.members;
            classModifiers = cls.modifiers;
            if (library == null) checkClassHeader(cls);
            else checkLibraryHeader(cls);
        } else if (library == null) {
            // クラスのない文字（入口を求めない部品の検査。入口があれば外枠の誤り）
            if (decls.baseClass() != null) {
                int end = program.span().end();
                report(DiagCode.MISSING_CLASS, new Span(end, end), "public class Program : " + decls.baseClass() + " { … }");
            }
            members = new ArrayList<>();
            for (Stmt s : program.body) if (s instanceof FunctionDecl || s instanceof VarDecl) members.add(s);
        }
        fn = new FnCtx(null, false, false, false, members);
        declareEnums(members, cls);
        declareRecords(members, cls);
    }

    // ---- 補助クラス（PC-7） ----

    /** 補助クラスの外枠: {@code public static class ファイルの名前}（internal も可。C# と同じく、省けば internal）。 */
    private void checkLibraryHeader(ClassDecl c) {
        checkModifiers(c.modifiers, LIBRARY_MODIFIERS);
        if (!Ast.has(c.modifiers, Modifier.STATIC)) report(DiagCode.LIBRARY_SHAPE, c.name, library);
        else if (c.base != null) report(DiagCode.LIBRARY_SHAPE, c.base, library);
        String name = c.name.name;
        if (!name.equals(library)) report(DiagCode.LIBRARY_NAME, c.name, name, library);
        ClassDecl main = shared.main.library == null ? shared.main.cls : null;
        if (decls.namedTypes().containsKey(library) || decls.globals().containsKey(library) || BUILTIN_TYPE_NAMES.contains(library)
                || library.equals(decls.baseClass()) || main != null && main.name.name.equals(library)) {
            report(DiagCode.TYPE_NAME_TAKEN, c.name, library);
        }
    }

    /** 補助クラスに書けるメンバーか。書けないものも、続きの誤りを出さないように宣言だけはする。 */
    private void checkLibraryMember(Stmt s) {
        switch (s) {
            case FunctionDecl f -> {
                checkModifiers(f.modifiers, LIBRARY_METHOD_MODIFIERS);
                if (f.block != null && !f.name.name.equals(Declarations.ENTRY_NAME)) checkBlockLabel(f); // PC-7c（Main は下で 1 つだけ知らせる）
                if (f.property || !Ast.has(f.modifiers, Modifier.STATIC) || f.name.name.equals(Declarations.ENTRY_NAME)) {
                    report(DiagCode.LIBRARY_MEMBER, f.name, f.name.name);
                }
            }
            case VarDecl v when v.kind == VarKind.CONST -> checkModifiers(v.modifiers, LIBRARY_TYPE_MODIFIERS);
            case VarDecl v -> report(DiagCode.LIBRARY_MEMBER, v.declarators.get(0).name, v.declarators.get(0).name.name);
            default -> {
            }
        }
    }

    /** {@code Storage.Max} の {@code Storage} が補助クラスなら、その検査器。違えば null（診断しない）。 */
    private Checker libraryOf(Expr e) {
        if (!(e instanceof Ident id) || id.viaThis || id.parenthesized || shared.libraries.isEmpty()) return null;
        return lookup(id) instanceof Symbol s && s.type instanceof Type.TypeName tn && tn.type() instanceof Type.Library l
                ? shared.libraries.get(l.name()) : null;
    }

    /** {@code Storage.Max} が指すメンバー。違えば null（診断しない）。 */
    private Symbol libraryMember(Expr e) {
        if (!(e instanceof Member m) || m.optional) return null;
        Checker c = libraryOf(m.object);
        return c == null ? null : c.classScope.names.get(m.property.name);
    }

    /** 補助クラスのメンバーの記号を、見える範囲を確かめて返す。なければ診断して null（構文の誤りのあるファイルなら、続きの誤りを出さずに null）。 */
    private Symbol resolveLibraryMember(Type.Library owner, Ident name) {
        Checker c = shared.libraries.get(owner.name());
        if (name == probeTarget) probeResult = new Probe(true, libraryMembers(c), null, new Type.TypeName(owner));
        Symbol sym = c.classScope.names.get(name.name);
        if (sym == null) {
            if (!c.broken) report(DiagCode.UNKNOWN_PROPERTY, name, name.name, owner.name());
            return null;
        }
        resolutions.put(name, sym);
        if (c != this && !visible(sym.modifiers)) report(DiagCode.INACCESSIBLE_MEMBER, name, name.name, owner.name());
        return sym;
    }

    /** ほかのクラスから見えるか（C# と同じく、省けば private。どのファイルも同じ組み立てなので internal も見える）。 */
    private static boolean visible(List<Mod> mods) {
        return Ast.has(mods, Modifier.PUBLIC) || Ast.has(mods, Modifier.INTERNAL);
    }

    /** {@code Storage.Sort} の型。 */
    private Type libraryMemberType(Type.Library owner, Ident name) {
        Symbol sym = resolveLibraryMember(owner, name);
        if (sym == null) return Types.ERROR;
        Type t = sym.type;
        if (sym.kind == Symbol.Kind.FUNCTION) {
            use(sym, name);
            t = ensureFunction(sym);
            if (sym.computed()) t = sym.valueType(); // 補助クラスの側で診断済み
        }
        if (t == null) t = Types.ERROR;
        types.put(name, t);
        return t;
    }

    /** 型の場所に書いた {@code Storage.Kind}。{@code Storage} が補助クラスでなければ null（呼び出し側で診断する）。 */
    private Type qualifiedType(String name, Node at) {
        int dot = name.indexOf('.');
        String first = name.substring(0, dot);
        String rest = name.substring(dot + 1);
        if (classScope.names.get(first) instanceof Symbol own && own.kind == Symbol.Kind.TYPE) {
            report(DiagCode.UNKNOWN_TYPE, at, name); // 自分の型が補助クラスを隠す（C# の CS0426）
            return Types.ERROR;
        }
        Checker c = shared.libraries.get(first);
        if (c == null) return null;
        Symbol sym = c.classScope.names.get(rest);
        if (sym == null || !(sym.type instanceof Type.TypeName tn)) {
            if (!c.broken) report(DiagCode.UNKNOWN_TYPE, at, name);
            return Types.ERROR;
        }
        if (c != this && !visible(sym.modifiers)) report(DiagCode.INACCESSIBLE_MEMBER, at, rest, first);
        return tn.type();
    }

    /** 型の名前（補助クラスの中なら {@code Storage.Kind}）。 */
    private String typeName(String name) {
        return library == null ? name : library + "." + name;
    }

    // ---- enum（PC-6a） ----

    /** 列挙の定数の値（検査器の定数の計算。{@code State.Idle}・{@code (State)1}）。 */
    private record EnumConst(Type.EnumType type, long value) {
        @Override
        public String toString() {
            String n = type.nameOf((int) value);
            return n != null ? type.name() + "." + n : "(" + type.name() + ")" + value;
        }
    }

    /**
     * クラスの中の enum を先に宣言する（フィールドとメソッドの型に書けるように）。値は int の定数で、省けば前の値 + 1（先頭は 0）。
     * 同じ値の項目・台帳の型と同じ名前は誤り（C# は許すが、Lunex は狭くする。B4.9）。
     */
    private void declareEnums(List<Stmt> members, ClassDecl cls) {
        boolean any = false;
        for (Stmt s : members) {
            if (!(s instanceof EnumDecl e)) continue;
            any = true;
            checkModifiers(e.modifiers, library == null ? TYPE_MODIFIERS : LIBRARY_TYPE_MODIFIERS);
            String name = e.name.name;
            checkTypeName(e.name, cls);
            Map<String, Integer> values = new LinkedHashMap<>();
            Map<Integer, String> byValue = new HashMap<>();
            long next = 0;
            for (EnumMember m : e.members) {
                long v = next;
                boolean valid = true;
                if (m.value != null) {
                    Long c = enumValue(m.value);
                    valid = c != null;
                    if (valid) v = c;
                } else if (next > Integer.MAX_VALUE) {
                    report(DiagCode.CONSTANT_OVERFLOW, m.name); // C# の CS0543（前の項目が int の最大値）
                    valid = false;
                    v = 0;
                }
                next = v + 1;
                if (values.containsKey(m.name.name)) {
                    report(DiagCode.DUPLICATE_DECLARATION, m.name, m.name.name);
                    continue;
                }
                if (valid) {
                    String same = byValue.putIfAbsent((int) v, m.name.name);
                    if (same != null) report(DiagCode.ENUM_DUPLICATE_VALUE, m.name, m.name.name, v, same);
                }
                values.put(m.name.name, (int) v);
            }
            Type.EnumType type = new Type.EnumType(typeName(name), values);
            types.put(e, type);
            Symbol sym = declare(e.name, Symbol.Kind.TYPE, e);
            sym.member = true;
            sym.type = new Type.TypeName(type);
            sym.initialized = true;
            sym.modifiers = e.modifiers;
            if (!namedTypes.containsKey(name)) namedTypes.put(name, type);
            userTypes.put(type, new Access(e.modifiers, classModifiers));
        }
        if (any) resolver = newResolver();
    }

    /** 台帳の型・ホストの名前・組み込みの型・クラスと同じ名前を、プログラムの型に使っていないか。 */
    private void checkTypeName(Ident at, ClassDecl cls) {
        String name = at.name;
        if (decls.namedTypes().containsKey(name) || decls.globals().containsKey(name) || BUILTIN_TYPE_NAMES.contains(name)
                || name.equals(Declarations.ENTRY_NAME) || (cls != null && name.equals(cls.name.name))) {
            report(DiagCode.TYPE_NAME_TAKEN, at, name);
        }
    }

    // ---- record（PC-6d） ----

    /** プログラムの record 1 つ。{@code scope} は項目とメソッドの範囲（クラスのメンバーの範囲の内側。C# と同じくローカル変数で隠してよい）。 */
    private record RecordInfo(RecordDecl decl, Type.Obj type, Scope scope, List<Symbol> methods) {
    }

    /**
     * クラスの中の record の名前を先に宣言する。名前をすべて宣言してから項目とメソッドの型を決める（{@link #declareRecordFields}）ので、
     * 自分・ほかの record・enum をどの順でも書ける（{@code record Node(int V, Node? Next)}）。既定値とメソッドの本体は
     * {@link #checkMembers} の終わりに調べる。
     */
    private void declareRecords(List<Stmt> members, ClassDecl cls) {
        for (Stmt s : members) {
            if (!(s instanceof RecordDecl r)) continue;
            checkModifiers(r.modifiers, library == null ? TYPE_MODIFIERS : LIBRARY_TYPE_MODIFIERS);
            checkTypeName(r.name, cls);
            String name = r.name.name;
            Type.Obj type = Type.Obj.declared(typeName(name));
            types.put(r, type);
            Symbol sym = declare(r.name, Symbol.Kind.TYPE, r);
            sym.member = true;
            sym.type = new Type.TypeName(type);
            sym.initialized = true;
            sym.modifiers = r.modifiers;
            RecordInfo info = new RecordInfo(r, type, new Scope(scope, true), new ArrayList<>());
            ownRecords.add(info);
            if (!namedTypes.containsKey(name)) {
                namedTypes.put(name, type);
                records.put(type.name(), info);
                userTypes.put(type, new Access(r.modifiers, classModifiers));
            }
        }
        if (!ownRecords.isEmpty()) resolver = newResolver();
    }

    private void declareRecordFields() {
        Scope saved = scope;
        try {
            for (RecordInfo info : ownRecords) {
                scope = info.scope;
                declareRecordMembers(info);
            }
        } finally {
            scope = saved;
        }
    }

    private void declareRecordMembers(RecordInfo info) {
        RecordDecl r = info.decl;
        Map<String, Type.Field> fields = new LinkedHashMap<>();
        Set<String> optional = new HashSet<>();
        for (Param p : r.params) {
            Type t = resolver.resolve(p.type);
            types.put(p.type, t);
            types.put(p.name, t);
            checkRecordMemberName(p.name, r);
            if (fields.containsKey(p.name.name)) continue; // 構文で診断済み
            Symbol sym = declare(p.name, Symbol.Kind.PROPERTY, p);
            sym.type = t;
            sym.initialized = true;
            sym.record = r;
            fields.put(p.name.name, new Type.Field(t, Types.isNullable(t)));
            if (p.defaultValue != null) optional.add(p.name.name);
        }
        info.type.define(fields, optional);
        for (Stmt s : r.members) {
            switch (s) {
                // C# では record のプロパティが ToString() と JSON に出る。Lunex の record の項目は括弧の中だけ（PC-6i）
                case FunctionDecl f when f.property -> report(DiagCode.RECORD_MEMBER, head(s, 1 + firstWordLength(s)));
                case FunctionDecl f -> {
                    checkModifiers(f.modifiers, RECORD_METHOD_MODIFIERS);
                    if (f.block != null) report(DiagCode.ATTRIBUTE_PLACE, f.block);
                    checkRecordMemberName(f.name, r);
                    Symbol sym = declare(f.name, Symbol.Kind.FUNCTION, f);
                    sym.record = r;
                    sym.functionScope = scope;
                    sym.initialized = true;
                    sym.type = signature(f);
                    info.methods.add(sym);
                }
                case Empty e -> {
                }
                case ErrorStmt e -> {
                }
                default -> report(DiagCode.RECORD_MEMBER, head(s, 1 + firstWordLength(s)));
            }
        }
    }

    private void checkRecordMemberName(Ident name, RecordDecl r) {
        if (RECORD_RESERVED_NAMES.contains(name.name) || name.name.equals(r.name.name)) {
            report(DiagCode.RECORD_MEMBER_NAME, name, name.name, r.name.name);
        }
    }

    /** 項目の既定値（コンパイル時の定数）とメソッドの本体。 */
    private void checkRecordBodies() {
        Scope saved = scope;
        for (RecordInfo info : ownRecords) {
            if (records.get(info.type.name()) != info) continue; // 同じ名前の 2 つ目（診断済み）
            // 既定値からは、クラスの const は見えるが、record の項目は見えない（C# と同じ）
            scope = saved;
            for (Param p : info.decl.params) {
                if (p.defaultValue == null) continue;
                if (!isConstant(p.defaultValue)) report(DiagCode.NOT_CONSTANT, p.defaultValue);
                checkAssignable(p.defaultValue, types.get(p.type));
            }
            scope = info.scope;
            for (Symbol m : info.methods) ensureFunction(m);
        }
        scope = saved;
    }

    /** {@code e with { X = 1 }}: 受け手と同じ record の新しい値。書いた項目だけを変える。 */
    private Type checkWith(WithExpr w) {
        Type t = operand(w.operand);
        Type.Obj record = t instanceof Type.Obj o && o.name() != null ? o : null;
        if (record == null && t != Types.ERROR) report(DiagCode.WITH_NOT_RECORD, w.operand, show(t));
        RecordInfo info = record == null ? null : records.get(record.name());
        Set<String> seen = new HashSet<>();
        for (WithInit init : w.inits) {
            String name = init.name.name;
            if (init.name == probeTarget) probeResult = new Probe(true, List.of(), null, record);
            Type.Field f = record == null ? null : record.fields().get(name);
            if (f == null) {
                if (record != null) report(DiagCode.UNKNOWN_PROPERTY, init.name, name, show(record));
                check(init.value, null);
                continue;
            }
            if (!seen.add(name)) report(DiagCode.DUPLICATE_INITIALIZER, init.name, name);
            types.put(init.name, f.type());
            if (info != null) resolutions.put(init.name, info.scope.names.get(name));
            checkAssignable(init.value, f.type());
        }
        return record == null ? Types.ERROR : record;
    }

    /** 列挙の項目の値（int の定数。数・単項の +・-・~ と二項の計算だけ。名前は使えない）。定数でなければ診断して null。 */
    private Long enumValue(Expr e) {
        Object v = switch (e) {
            case NumberLit n -> {
                if (!n.integer) yield null;
                if (n.intValue > Integer.MAX_VALUE) {
                    report(DiagCode.INT_OUT_OF_RANGE, n, n.raw);
                    yield Boolean.FALSE;
                }
                yield n.intValue;
            }
            case Unary u -> {
                if (u.op.equals("-") && u.operand instanceof NumberLit n && n.integer && n.intValue == 2147483648L && !n.parenthesized) {
                    yield (long) Integer.MIN_VALUE;
                }
                Long x = u.op.equals("!") ? null : enumValue(u.operand);
                if (x == null) yield Boolean.FALSE;
                yield switch (u.op) {
                    case "-" -> {
                        if (!inInt(-x)) {
                            report(DiagCode.CONSTANT_OVERFLOW, u);
                            yield Boolean.FALSE;
                        }
                        yield -x;
                    }
                    case "~" -> ~x;
                    default -> x;
                };
            }
            case Binary b -> {
                Long x = enumValue(b.left);
                if (x == null) yield Boolean.FALSE;
                Long y = enumValue(b.right);
                if (y == null) yield Boolean.FALSE;
                long r;
                switch (b.op) {
                    case "+" -> r = x + y;
                    case "-" -> r = x - y;
                    case "*" -> r = x * y;
                    case "/", "%" -> {
                        if (y == 0) {
                            report(DiagCode.CONSTANT_DIVISION_BY_ZERO, b);
                            yield Boolean.FALSE;
                        }
                        r = b.op.equals("/") ? x / y : x % y;
                    }
                    case "<<" -> r = x.intValue() << (y & 31);
                    case ">>" -> r = x.intValue() >> (y & 31);
                    case "&" -> r = x & y;
                    case "|" -> r = x | y;
                    case "^" -> r = x ^ y;
                    default -> {
                        yield null;
                    }
                }
                if (!inInt(r)) {
                    report(DiagCode.CONSTANT_OVERFLOW, b);
                    yield Boolean.FALSE;
                }
                yield r;
            }
            default -> null;
        };
        if (v instanceof Long l) return l;
        if (v == null) report(DiagCode.ENUM_VALUE, e);
        return null;
    }

    /** 見える範囲（C# の accessibility domain を、自分・派生（同じ／別の組み立て）・組み立て・外の 5 つの印で表す）。 */
    private static int accessMask(List<Mod> mods, List<Mod> classModifiers) {
        int own = 1;
        for (Mod m : mods) {
            own = switch (m.kind()) {
                case PUBLIC -> 31;
                case INTERNAL -> 1 | 2 | 4;
                case PROTECTED -> 1 | 2 | 8;
                default -> own;
            };
        }
        int cls = Ast.has(classModifiers, Modifier.PUBLIC) ? 31 : 1 | 2 | 4;
        return own & cls;
    }

    /**
     * メンバーの型に、メンバーより見える範囲の狭い enum・record を使っていないか（C# の CS0050・CS0051・CS0052。PC-6a・PC-6d）。
     * record の項目は record 自身と同じ範囲から見える。private でないメソッドも、狭く record と同じ範囲として調べる。
     * 例: {@code enum State { … }}（private）を {@code public State Get()} の戻り値に使う。
     */
    private void checkAccessibility(List<Stmt> members) {
        if (userTypes.isEmpty()) return;
        for (Stmt s : members) {
            switch (s) {
                case VarDecl v -> {
                    if (v.type != null) accessible(v.modifiers, types.get(v.type), v.declarators.get(0).name);
                }
                case FunctionDecl f -> {
                    Symbol sym = resolutions.get(f.name);
                    if (sym != null && sym.type instanceof Type.Function t) {
                        if (accessible(f.modifiers, t.result(), f.name)) {
                            for (Type.Param p : t.params()) if (!accessible(f.modifiers, p.type(), f.name)) break;
                        }
                    }
                }
                case RecordDecl r -> {
                    for (Param p : r.params) if (!accessible(r.modifiers, types.get(p.type), p.name)) break;
                    for (Stmt m : r.members) {
                        if (!(m instanceof FunctionDecl f) || accessMask(f.modifiers, classModifiers) == 1) continue;
                        Symbol sym = resolutions.get(f.name);
                        if (sym == null || !(sym.type instanceof Type.Function t) || !accessible(r.modifiers, t.result(), f.name)) continue;
                        for (Type.Param p : t.params()) if (!accessible(r.modifiers, p.type(), f.name)) break;
                    }
                }
                default -> {
                }
            }
        }
    }

    private boolean accessible(List<Mod> memberMods, Type t, Ident at) {
        if (t == null) return true;
        int member = accessMask(memberMods, classModifiers);
        for (Type e : declaredTypesIn(t, new ArrayList<>())) {
            Access type = userTypes.get(e);
            if (type == null) continue;
            if ((member & ~accessMask(type.own, type.outer)) != 0) {
                report(DiagCode.INCONSISTENT_ACCESSIBILITY, at, at.name, accessText(memberMods), show(e));
                return false;
            }
        }
        return true;
    }

    private static String accessText(List<Mod> mods) {
        for (Mod m : mods) if (m.kind().isAccess()) return m.kind().text();
        return "private";
    }

    /** 型の中に書いた enum と record（record の項目の中は見ない）。 */
    private static List<Type> declaredTypesIn(Type t, List<Type> out) {
        switch (t) {
            case Type.EnumType e -> out.add(e);
            case Type.Obj o when o.name() != null -> out.add(o);
            case Type.Array a -> declaredTypesIn(a.element(), out);
            case Type.ListOf l -> declaredTypesIn(l.element(), out);
            case Type.Seq q -> declaredTypesIn(q.element(), out);
            case Type.Coll c -> declaredTypesIn(c.element(), out);
            case Type.MapOf m -> {
                declaredTypesIn(m.key(), out);
                declaredTypesIn(m.value(), out);
            }
            case Type.PairOf p -> {
                declaredTypesIn(p.key(), out);
                declaredTypesIn(p.value(), out);
            }
            case Type.Tuple x -> x.elements().forEach(e -> declaredTypesIn(e, out));
            case Type.Task task -> declaredTypesIn(task.result(), out);
            case Type.Union u -> u.members().forEach(m -> declaredTypesIn(m, out));
            case Type.Function f -> {
                declaredTypesIn(f.result(), out);
                for (Type.Param p : f.params()) declaredTypesIn(p.type(), out);
            }
            default -> {
            }
        }
        return out;
    }

    private int firstWordLength(Stmt s) {
        String t = source.slice(s.span());
        int i = 0;
        while (i < t.length() && Character.isJavaIdentifierPart(t.charAt(i))) i++;
        return Math.max(0, i - 1);
    }

    private void checkClassHeader(ClassDecl cls) {
        checkModifiers(cls.modifiers, CLASS_MODIFIERS);
        String wanted = decls.baseClass();
        if (cls.base == null) {
            if (wanted != null) report(DiagCode.MISSING_BASE, cls.name, wanted);
        } else if (wanted == null || !(cls.base instanceof NamedType n && n.name.equals(wanted) && n.args.isEmpty())) {
            report(DiagCode.WRONG_BASE, cls.base, wanted == null ? "(none)" : wanted, source.slice(cls.base.span()));
        }
    }

    /** 修飾子の重なりと、その場所で使えるかを確かめる。 */
    private void checkModifiers(List<Mod> mods, Set<Modifier> allowed) {
        Set<Modifier> seen = java.util.EnumSet.noneOf(Modifier.class);
        boolean access = false;
        for (Mod m : mods) {
            if (!seen.add(m.kind()) || (m.kind().isAccess() && access)) {
                report(DiagCode.DUPLICATE_MODIFIER, m.span(), m.kind().text());
                continue;
            }
            access |= m.kind().isAccess();
            if (allowed.contains(m.kind())) continue;
            report(DiagCode.MODIFIER_NOT_ALLOWED, m.span(), m.kind().text());
        }
    }

    /**
     * クラスのメンバー（宣言と const は済んでいる）。フィールドの初期値を書いた順に、メソッドの本体を最後に（参照されたらその場で）検査する。
     */
    private void checkMembers(List<Stmt> members) {
        for (Stmt s : members) {
            if (!(s instanceof VarDecl v) || v.kind == VarKind.CONST) continue;
            for (Declarator d : v.declarators) {
                Symbol sym = resolutions.get(d.name);
                if (d.init != null && sym != null && sym.isStatic && sym.type != null && sym.type != Types.ERROR
                        && !Types.isValueType(sym.type) && !Types.isNullable(sym.type)) pendingStatics.add(sym);
            }
        }
        for (Stmt s : members) {
            switch (s) {
                case VarDecl v -> {
                    if (v.kind != VarKind.CONST) for (Declarator d : v.declarators) checkMemberInitializer(v, d);
                }
                case FunctionDecl f -> {
                }
                case Empty e -> {
                }
                case ErrorStmt e -> {
                }
                case UsingDirective u -> {
                }
                case ClassDecl c -> {
                }
                case EnumDecl e -> {
                }
                case RecordDecl r -> {
                }
                default -> {
                    report(DiagCode.CLASS_MEMBER, head(s, 1 + firstWordLength(s)));
                    checkStmt(s);
                }
            }
        }
        for (Symbol f : functions) ensureFunction(f);
        checkRecordBodies();
        checkStaticInitializers(members);
    }

    // ---- static の初期値（PC-6i） ----

    /**
     * 本体・初期値 1 つが、プログラムの外に働く処理（{@code Console.WriteLine} など）へ届くか。
     *
     * @param host     直接呼ぶ処理（最初の 1 つ。なければ null）
     * @param uses     参照したメソッド・static のフィールドと、最初に参照した所
     * @param deferred static のフィールドの初期値のうち、作るだけのラムダの本体（フィールドを使う側が動かす）
     */
    private static final class Reach {
        Node host;
        String what;
        final Map<Symbol, Node> uses = new LinkedHashMap<>();
        Reach deferred;
    }

    private void hostEffect(Node at, String what) {
        if (reach == null || reach.host != null) return;
        reach.host = at;
        reach.what = what;
    }

    /** メソッド・式のプロパティ・static のフィールドを参照した。 */
    private void use(Symbol sym, Node at) {
        if (reach != null && (sym.kind == Symbol.Kind.FUNCTION || sym.isStatic)) reach.uses.putIfAbsent(sym, at);
    }

    /** 呼び先がプログラムの外に働きうるか。自分のメソッドは {@link #use} でたどり、コレクションなどプログラムの中の値の変更は数えない。 */
    private static boolean actsOutside(Expr callee, Type owner) {
        if (callee instanceof Ident || owner == null) return false;
        return owner instanceof Type.Opaque o && !o.name().equals("Array") && !o.name().equals("Random");
    }

    /**
     * static の初期値から、プログラムの外に働く処理へ届かないか。.NET では static の初期値は最初に static のフィールドへ触れるまでの
     * どこかで動く（触れなければ動かないこともある）ので、外から見える処理の順序が C# の仕様では決まらない。
     */
    private void checkStaticInitializers(List<Stmt> members) {
        for (Stmt s : members) {
            if (!(s instanceof VarDecl v) || v.kind == VarKind.CONST || !Ast.has(v.modifiers, Modifier.STATIC)) continue;
            for (Declarator d : v.declarators) {
                Symbol sym = resolutions.get(d.name);
                Reach start = sym == null ? null : reaches.get(sym);
                if (start == null) continue;
                if (start.host != null) {
                    report(DiagCode.STATIC_INITIALIZER_EFFECT, start.host, start.what);
                    continue;
                }
                for (Map.Entry<Symbol, Node> u : start.uses.entrySet()) {
                    String what = reachedHost(u.getKey());
                    if (what == null) continue;
                    report(DiagCode.STATIC_INITIALIZER_EFFECT, u.getValue(), what);
                    break;
                }
            }
        }
    }

    private String reachedHost(Symbol from) {
        Set<Symbol> seen = new HashSet<>(Set.of(from));
        Deque<Symbol> todo = new ArrayDeque<>(seen);
        while (!todo.isEmpty()) {
            Symbol sym = todo.pop();
            Reach r = reaches.get(sym);
            if (r != null && sym.kind != Symbol.Kind.FUNCTION) r = r.deferred; // 初期値そのものは、そのフィールドで調べる
            if (r == null) continue;
            if (r.host != null) return r.what;
            for (Symbol next : r.uses.keySet()) if (seen.add(next)) todo.push(next);
        }
        return null;
    }

    private void checkMemberInitializer(VarDecl v, Declarator d) {
        fieldInit++;
        Scope saved = scope;
        Reach savedReach = reach;
        reach = null;
        if (resolutions.get(d.name) instanceof Symbol sym && sym.isStatic) {
            reach = new Reach();
            reach.deferred = new Reach();
            reaches.put(sym, reach);
            // 後ろの static は、まだ null（C# も同じ順に調べ、null にならない型でも null の可能性として扱う）
            for (Symbol later : pendingStatics) narrow.put(later, Types.nullable(later.type));
        }
        scope = new Scope(saved, false); // 初期値のパターンの変数はその初期値だけ
        try {
            predeclareVariables(d.init);
            checkField(v, d);
        } finally {
            fieldInit--;
            scope = saved;
            reach = savedReach;
            pendingStatics.forEach(narrow::remove);
            pendingStatics.remove(resolutions.get(d.name));
        }
    }

    private void collectConstants() {
        for (Stmt s : members) {
            if (s instanceof VarDecl v && v.kind == VarKind.CONST) for (Declarator d : v.declarators) shared.consts.put(resolutions.get(d.name), v);
        }
    }

    /**
     * クラスの const を、値の計算に使うほかの const の後になる順に調べる（C# と同じく、書いた順によらない）。自分に戻る計算は誤り
     * （C# の CS0110）。
     */
    private void checkConstant(Symbol c) {
        if (c.home != this) {
            c.home.checkConstant(c); // ほかのファイルの const（PC-7）
            return;
        }
        Map<Symbol, Boolean> state = shared.constState;
        state.put(c, false);
        Declarator d = (Declarator) c.declaration;
        if (d.init != null) {
            Deque<Node> stack = new ArrayDeque<>(List.of(d.init));
            while (!stack.isEmpty()) {
                Node n = stack.pop();
                if (n instanceof NameOf) continue; // 名前だけで、値は使わない（const string A = nameof(A);）
                Symbol used = null;
                if (n instanceof Member m) {
                    stack.push(m.object); // 項目の名前は、この範囲の名前ではない（const State Idle = State.Idle;）
                    used = libraryMember(m);
                } else {
                    n.children().forEach(stack::push);
                    if (n instanceof Ident id) used = lookup(id);
                }
                if (used == null || !shared.consts.containsKey(used)) continue;
                Boolean done = state.get(used);
                if (done == null) checkConstant(used);
                else if (!done) report(DiagCode.CONSTANT_CYCLE, n, text(n));
            }
        }
        checkMemberInitializer(shared.consts.get(c), d);
        state.put(c, true);
    }

    /** 自作ブロックのラベル（PK-2）。引数との過不足は台帳のラベルと同じ規則（{@link BlockLabel}）。 */
    private void checkBlockLabel(FunctionDecl f) {
        if (f.name.name.equals(Declarations.ENTRY_NAME)) {
            report(DiagCode.ATTRIBUTE_PLACE, f.block);
            return;
        }
        List<BlockLabel.Problem> problems = new ArrayList<>();
        BlockForm.ofMethod(f, source.text(), problems);
        for (BlockLabel.Problem p : problems) {
            Span at = labelSpan(f.block.label, p);
            String name = "{" + p.name() + "}";
            switch (p.fault()) {
                case SYNTAX -> report(DiagCode.BLOCK_LABEL_SYNTAX, at, p.name());
                case CONTROL, BLANK -> report(DiagCode.BLOCK_LABEL_TEXT, at);
                case UNKNOWN -> report(DiagCode.BLOCK_LABEL_UNKNOWN, at, name,
                        f.params.isEmpty() ? "-" : String.join(", ", f.params.stream().map(a -> a.name.name).toList()));
                case REPEATED -> report(DiagCode.BLOCK_LABEL_REPEATED, at, name);
                case MISSING -> report(DiagCode.BLOCK_LABEL_MISSING, at, name);
            }
        }
    }

    /** ラベルの中の位置をソースの位置に直す。{@code \\} などのエスケープがあれば、文字列全体を指す。 */
    private Span labelSpan(StringLit label, BlockLabel.Problem p) {
        Span whole = label.span();
        if (label.raw != null || whole.length() != label.value.length() + 2 || p.fault() == BlockLabel.Fault.MISSING) return whole;
        return new Span(whole.start() + 1 + p.start(), whole.start() + 1 + p.end());
    }

    private void hoistMember(Stmt s, List<Symbol> functions) {
        if (library != null) checkLibraryMember(s);
        if (s instanceof FunctionDecl f) {
            if (library == null) {
                checkModifiers(f.modifiers, f.property ? PROPERTY_MODIFIERS : METHOD_MODIFIERS);
                if (f.block != null) checkBlockLabel(f);
            }
            Symbol sym = declare(f.name, Symbol.Kind.FUNCTION, f);
            sym.member = true;
            sym.modifiers = f.modifiers;
            sym.isStatic = library != null || Ast.has(f.modifiers, Modifier.STATIC);
            sym.functionScope = scope;
            sym.initialized = true;
            sym.type = signature(f);
            functions.add(sym);
        } else if (s instanceof VarDecl v) {
            boolean isConst = v.kind == VarKind.CONST;
            boolean isStatic = !isConst && (library != null || Ast.has(v.modifiers, Modifier.STATIC));
            if (library == null) checkModifiers(v.modifiers, isConst ? CONST_MODIFIERS : v.property() ? PROPERTY_MODIFIERS : FIELD_MODIFIERS);
            if (isStatic && decls.shared() && library == null) {
                for (Mod m : v.modifiers) if (m.kind() == Modifier.STATIC) report(DiagCode.STATIC_FIELD, m.span());
            }
            if (v.property()) checkAccessors(v);
            if (v.kind == VarKind.VAR) report(DiagCode.VAR_FIELD, head(v, 3));
            Type declared = null;
            if (v.type != null) {
                declared = resolver.resolve(v.type);
                types.put(v.type, declared);
            }
            for (Declarator d : v.declarators) {
                Symbol sym = declare(d.name, isConst ? Symbol.Kind.CONST : Symbol.Kind.LOCAL, d);
                sym.member = true;
                sym.isStatic = isStatic;
                sym.modifiers = v.modifiers;
                sym.autoProperty = d.accessors != null;
                sym.readonlyField = !isConst && (Ast.has(v.modifiers, Modifier.READONLY)
                        || d.accessors != null && d.accessors.stream().noneMatch(Ast.Accessor::set));
                if (sym.readonlyField) sym.reassigned = false;
                if (declared != null) {
                    // 型を書いたフィールドと const は、宣言の順によらず参照できる
                    sym.type = declared;
                    sym.initialized = true;
                }
            }
        }
    }

    /** アクセサーの修飾子（C# の CS0273・CS0274・CS0276）: get と set の両方があるときに片方だけ、プロパティより狭く。 */
    private void checkAccessors(VarDecl v) {
        List<Ast.Accessor> accessors = v.declarators.get(0).accessors;
        boolean seen = false;
        for (Ast.Accessor a : accessors) {
            if (a.modifiers().isEmpty()) continue;
            checkModifiers(a.modifiers(), CONST_MODIFIERS);
            boolean ok = accessors.size() > 1 && !seen && accessRank(a.modifiers()) < accessRank(v.modifiers);
            if (!ok) report(DiagCode.ACCESSOR_ACCESS, a.modifiers().get(0).span(), a.set() ? "set" : "get");
            seen = true;
        }
    }

    /** 見える範囲の広さ（protected と internal は、どちらがどちらより狭いともいえない）。 */
    private static int accessRank(List<Mod> mods) {
        for (Mod m : mods) {
            if (m.kind().isAccess()) return m.kind() == Modifier.PUBLIC ? 2 : m.kind() == Modifier.PRIVATE ? 0 : 1;
        }
        return 0;
    }

    /** フィールド 1 つの初期値。省けるのは既定値のある型（int・double・bool・char・enum と null になりうる型）だけ。 */
    private void checkField(VarDecl v, Declarator d) {
        if (v.kind == VarKind.TYPED && d.init == null) {
            Symbol sym = resolutions.get(d.name);
            Type t = sym == null ? null : sym.type;
            if (t != null && t != Types.ERROR && !hasDefault(t)) {
                report(DiagCode.FIELD_NEEDS_INITIALIZER, d.name, d.name.name, show(t));
            }
            return;
        }
        checkDeclarator(v, d);
        Symbol sym = resolutions.get(d.name);
        if (sym != null) narrow.remove(sym);
    }

    private static boolean hasDefault(Type t) {
        // タプルはすべての要素に既定値があるときだけ（(int, int) p; は (0, 0)。C# は null でない string も null のまま通すが、Lunex は誤り）
        if (t instanceof Type.Tuple x) return x.elements().stream().allMatch(Checker::hasDefault);
        if (t instanceof Type.PairOf p) return false;
        return t == Types.INT || t == Types.DOUBLE || t == Types.BOOL || t == Types.CHAR || t instanceof Type.EnumType || Types.isNullable(t);
    }

    private void checkEntry(ClassDecl cls) {
        Type.Function entry = decls.entry();
        FunctionDecl main = null;
        for (Stmt s : cls.members) {
            if (!(s instanceof FunctionDecl f) || f.property) continue;
            boolean isMain = entry != null && f.name.name.equals(Declarations.ENTRY_NAME) && main == null;
            if (isMain) main = f;
            for (Mod m : f.modifiers) {
                if (m.kind() == Modifier.OVERRIDE && !isMain) report(DiagCode.OVERRIDE_NOTHING, m.span());
            }
        }
        if (entry == null) return;
        String wanted = entrySignature(entry);
        if (main == null) {
            report(DiagCode.MISSING_MAIN, cls.name, wanted); // クラスの名前を指す（エディタで印が見える所）
            return;
        }
        if (!Ast.has(main.modifiers, Modifier.PUBLIC) || !Ast.has(main.modifiers, Modifier.OVERRIDE)
                || Ast.has(main.modifiers, Modifier.STATIC)) {
            report(DiagCode.MAIN_MODIFIERS, main.name, wanted);
        }
        Symbol sym = resolutions.get(main.name);
        if (sym == null || !(sym.type instanceof Type.Function actual)) return;
        boolean ok = actual.params().size() == entry.params().size() && actual.result().equals(entry.result())
                && main.async == (entry.result() instanceof Type.Task);
        for (int i = 0; ok && i < entry.params().size(); i++) {
            ok = actual.params().get(i).type().equals(entry.params().get(i).type()) && !actual.params().get(i).optional();
        }
        if (!ok) report(DiagCode.MAIN_SIGNATURE, main.name, wanted);
    }

    /** 入口の書き方（{@code public override async Task Main(Mob mob)}）。 */
    private static String entrySignature(Type.Function entry) {
        StringBuilder sb = new StringBuilder("public override ");
        if (entry.result() instanceof Type.Task) sb.append("async ");
        sb.append(show(entry.result())).append(' ').append(Declarations.ENTRY_NAME).append('(');
        for (int i = 0; i < entry.params().size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(show(entry.params().get(i).type())).append(' ').append(entry.params().get(i).name());
        }
        return sb.append(')').toString();
    }

    // ==================================================================
    // 名前
    // ==================================================================

    private Symbol declare(Ident name, Symbol.Kind kind, Node declaration) {
        Symbol sym = new Symbol(name.name, kind, declaration, fn);
        sym.home = this;
        sym.reassigned = kind.assignable() && fn.assignedInBody.contains(name.name);
        if (scope.names.containsKey(name.name)) {
            report(DiagCode.DUPLICATE_DECLARATION, name, name.name);
        } else {
            if (scope.lookupOuterUserName(name.name) != null) report(DiagCode.SHADOWED, name, name.name);
            scope.names.put(name.name, sym);
        }
        resolutions.put(name, sym);
        return sym;
    }

    /** 名前の記号。{@code this.x} はローカル変数を飛ばし、クラスのメンバーとホストの名前から探す（PC-6i）。なければ null。 */
    private Symbol lookup(Ident id) {
        if (!id.viaThis) return scope.lookup(id.name);
        for (Scope s = scope; s != null; s = s.parent) {
            if (s.global && s.names.get(id.name) instanceof Symbol sym) return sym;
        }
        return null;
    }

    private void reportUndeclared(Ident id, boolean assignment) {
        if (id.viaThis) report(DiagCode.UNKNOWN_PROPERTY, id.nameSpan(), id.name, "this");
        else if (library != null && decls.globals().containsKey(id.name)) {
            boolean wait = id.name.equals("Wait") && decls.globals().get("Server") instanceof Type.Opaque o && o.member("Wait") != null;
            if (wait) report(DiagCode.LIBRARY_WAIT, id);
            else report(DiagCode.LIBRARY_INHERITED, id, id.name);
        }
        else report(assignment ? DiagCode.ASSIGN_TO_UNDECLARED : DiagCode.UNDECLARED, id, id.name);
    }

    private Type identType(Ident id) {
        Symbol sym = lookup(id);
        if (sym != null && id == typeNameAllowed && !id.viaThis && colorColor(sym, typeNameMember) instanceof Symbol type) sym = type;
        if (sym == null) {
            reportUndeclared(id, false);
            return Types.ERROR;
        }
        resolutions.put(id, sym);
        checkMemberAccess(id, sym);
        if (sym.type instanceof Type.Event) {
            report(DiagCode.EVENT_USAGE, id, id.name);
            return Types.ERROR;
        }
        if (sym.kind == Symbol.Kind.FUNCTION) {
            if (sym.record != null && id != calleeName) report(DiagCode.RECORD_METHOD_GROUP, id, id.name);
            Type t = ensureFunction(sym);
            if (!sym.computed()) return t;
            // 式のプロパティ: 読むと呼ぶ（引数のない関数の呼び出しと同じ規則。PC-6i）
            if (!((Type.Function) t).observer()) effect(id, DiagCode.OBSERVER_CALL, id.name);
            invalidateVolatile();
            return sym.valueType();
        }
        if (!sym.initialized || sym.type == null) {
            report(DiagCode.USE_BEFORE_DECLARATION, id, id.name);
            return Types.ERROR;
        }
        if (sym.patternVariable) checkPatternVariableCapture(id, sym);
        // dynamic は null の可能性を型で表せないので、まだ初期化していない static は読めなくする
        if (sym.type == Types.JSON && fieldInit > 0 && reach != null && pendingStatics.contains(sym)) report(DiagCode.POSSIBLY_NULL, id, text(id));
        Type narrowed = narrow.get(sym);
        if (narrowed == UNASSIGNED) {
            report(DiagCode.UNASSIGNED, id, id.name);
            return sym.type;
        }
        return narrowed != null ? narrowed : sym.type;
    }

    /**
     * 型と同じ名前の項目（{@code record Order(State State)} のメソッドの中の {@code State.Idle}）。C# と同じく、続く名前が列挙の項目なら
     * 型の名前として読む（C# の言語仕様 12.8.7.2。{@code State.ToString()} は項目の値）。違えば null。
     */
    private Symbol colorColor(Symbol sym, String member) {
        if (sym.kind != Symbol.Kind.PROPERTY || member == null || !(sym.type instanceof Type.EnumType et)
                || !et.name().equals(sym.name) || !et.members().containsKey(member)) {
            return null;
        }
        for (Scope s = scope; s != null; s = s.parent) {
            if (s.names.get(sym.name) instanceof Symbol t && t.type instanceof Type.TypeName) return t;
        }
        return null;
    }

    /** ローカル関数の中から外側のパターンの変数を使っていないか（呼ぶ所ごとの確実な代入を追わないので、狭く誤りにする）。 */
    private void checkPatternVariableCapture(Ident id, Symbol sym) {
        for (FnCtx c = fn; c != null && c != sym.owner; c = c.parent) {
            if (c.localFunction) {
                report(DiagCode.PATTERN_VARIABLE_CAPTURE, id, id.name);
                return;
            }
        }
    }

    /** インスタンスのメンバーを、フィールドの初期値・static のメソッドの中で使っていないか。 */
    private void checkMemberAccess(Ident id, Symbol sym) {
        use(sym, id);
        if (!sym.instanceMember()) {
            if (id.viaThis) report(DiagCode.THIS_STATIC_MEMBER, id, id.name);
            return;
        }
        if (fn != null && fn.record != null) report(DiagCode.INSTANCE_FROM_RECORD, id, id.text(), fn.record.name.name);
        else if (fieldInit > 0) report(DiagCode.FIELD_INITIALIZER_INSTANCE, id, id.text());
        else if (fn != null && fn.member != null && Ast.has(fn.member.modifiers, Modifier.STATIC)) {
            report(DiagCode.INSTANCE_FROM_STATIC, id, id.text());
        }
    }

    /** 関数宣言の型（本体がまだなら検査して、値を読むだけの関数かを決める）。 */
    private Type ensureFunction(Symbol sym) {
        if (sym.functionState != 0) return sym.type;
        if (sym.home != this) return sym.home.ensureFunction(sym); // 補助クラスのメソッド・その record のメソッド（PC-7）
        int savedQuiet = quiet;
        int savedFieldInit = fieldInit;
        Type savedOwner = calleeOwner; // 呼び先の項目（record のメソッド）を調べる途中で、本体の中の呼び出しに書き換えられないように
        Reach savedReach = reach;
        // ローカル関数は、それを含むメソッド・初期値の一部として数える
        if (sym.member || sym.record != null) {
            reach = new Reach();
            reaches.put(sym, reach);
        }
        quiet = 0;
        fieldInit = 0; // フィールドの初期値から参照されても、メソッドの本体は初期値ではない
        try {
            FunctionDecl decl = (FunctionDecl) sym.declaration;
            sym.functionState = 1;
            Type.Function signature = (Type.Function) sym.type;
            sym.type = checkFunction(decl, signature, sym.functionScope, sym.owner, Map.of());
            sym.functionState = 2;
            return sym.type;
        } finally {
            quiet = savedQuiet;
            fieldInit = savedFieldInit;
            reach = savedReach;
            calleeOwner = savedOwner;
        }
    }

    private static void collectAssigned(Node n, boolean inClosure, Set<String> out) {
        if (n instanceof Lambda || n instanceof FunctionDecl) inClosure = true;
        if (inClosure) {
            if (n instanceof Assign a) collectTargets(a.target, out);
            if (n instanceof Update u && u.target instanceof Ident id) out.add(id.name);
            if (n instanceof OutArg o && o.target instanceof Ident id) out.add(id.name);
        }
        for (Node c : n.children()) collectAssigned(c, inClosure, out);
    }

    /** 代入の左辺の変数の名前（分解の中の変数を含む。PC-6e）。 */
    private static void collectTargets(Expr target, Set<String> out) {
        if (target instanceof Ident id) out.add(id.name);
        if (target instanceof TupleExpr t) for (Expr e : t.elements) collectTargets(e, out);
    }

    /** ノードの中で代入される名前（ループの前に絞り込みを外す）。 */
    private static Set<String> assignedNames(Node n) {
        Set<String> out = new HashSet<>();
        collectAssigned(n, true, out);
        return out;
    }

    // ==================================================================
    // 絞り込み
    // ==================================================================

    private static boolean narrowable(Symbol s) {
        // (int, int)? は C# の Nullable<T> で、null でないと確かめても (int, int) にはならない（PC-6e）
        return s != null && !Types.isNullableStruct(s.type) && (s.kind == Symbol.Kind.LOCAL || s.kind == Symbol.Kind.CONST || s.kind == Symbol.Kind.PARAM
                || s.kind == Symbol.Kind.PROPERTY);
    }

    /** まだ初期化していない static の印（null にならない型なのに null になりうる。{@link #pendingStatics}）。 */
    private static boolean uninitialized(Map.Entry<Symbol, Type> e) {
        Symbol sym = e.getKey();
        return sym.isStatic && e.getValue() != UNASSIGNED && sym.type != null && !Types.isNullable(sym.type) && Types.isNullable(e.getValue());
    }

    /** 関数呼び出し・await の後: 代入されうる捕捉変数の絞り込みを外す。 */
    private void invalidateVolatile() {
        narrow.entrySet().removeIf(e -> e.getValue() != UNASSIGNED && !uninitialized(e) && e.getKey().reassigned
                && (e.getKey().owner != fn || fn.assignedInClosures.contains(e.getKey().name)));
    }

    private void invalidateNames(Set<String> names) {
        narrow.entrySet().removeIf(e -> e.getValue() != UNASSIGNED && names.contains(e.getKey().name));
    }

    /**
     * 2 つの経路の合流: 両方で絞り込まれた名前だけを、両方の型の和で残す。値の入っていない印（{@link #UNASSIGNED}）は
     * どちらかにあれば残す。
     */
    private static Map<Symbol, Type> merge(Map<Symbol, Type> a, Map<Symbol, Type> b) {
        Map<Symbol, Type> out = new HashMap<>();
        for (Map.Entry<Symbol, Type> e : a.entrySet()) {
            Type other = b.get(e.getKey());
            if (e.getValue() == UNASSIGNED || other == UNASSIGNED) {
                out.put(e.getKey(), UNASSIGNED);
                continue;
            }
            if (other == null) {
                if (uninitialized(e)) out.put(e.getKey(), e.getValue());
                continue;
            }
            Type u = Types.union(e.getValue(), other);
            if (!u.equals(e.getKey().type)) out.put(e.getKey(), u);
        }
        for (Map.Entry<Symbol, Type> e : b.entrySet()) {
            if (e.getValue() == UNASSIGNED) out.put(e.getKey(), UNASSIGNED);
            else if (uninitialized(e) && !a.containsKey(e.getKey())) out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    /** 代入した値の型への絞り込み（{@code Entity? e = x;} で x が null でなければ e も null でない）。 */
    private void narrowOnAssign(Symbol sym, Type value) {
        if (!narrowable(sym) || sym.type == null) return;
        Type declared = sym.type;
        Type w = Types.widen(value);
        if (Types.isNullable(declared) && value != Types.ERROR && Types.isAssignable(w, declared) && !w.equals(declared)
                && (w == Types.NULL || !Types.isNullable(w))) {
            narrow.put(sym, w == Types.NULL ? Types.NULL : Types.nonNull(declared));
        } else {
            narrow.remove(sym);
        }
    }

    // ==================================================================
    // 文
    // ==================================================================

    /** 文の並び（ブロックの中身）。関数と変数を先に宣言し、関数の本体は最後に（参照されたらその場で）検査する。 */
    private boolean checkStatements(List<Stmt> body) {
        List<Symbol> functions = new ArrayList<>();
        for (Stmt s : body) hoist(s, functions);
        boolean normal = true;
        for (Stmt s : body) normal &= checkStmt(s);
        for (Symbol f : functions) ensureFunction(f);
        return normal;
    }

    private void hoist(Stmt s, List<Symbol> functions) {
        if (s instanceof FunctionDecl f) {
            for (Mod m : f.modifiers) report(DiagCode.MODIFIER_NOT_ALLOWED, m.span(), m.kind().text());
            if (f.block != null) report(DiagCode.ATTRIBUTE_PLACE, f.block);
            Symbol sym = declare(f.name, Symbol.Kind.FUNCTION, f);
            sym.functionScope = scope;
            sym.initialized = true;
            sym.type = signature(f);
            functions.add(sym);
        } else if (s instanceof VarDecl v) {
            for (Mod m : v.modifiers) report(DiagCode.MODIFIER_NOT_ALLOWED, m.span(), m.kind().text());
            for (Declarator d : v.declarators) {
                declare(d.name, v.kind == VarKind.CONST ? Symbol.Kind.CONST : Symbol.Kind.LOCAL, d);
            }
            for (Declarator d : v.declarators) predeclareVariables(d.init);
        } else {
            // var (a, b) = …; の変数も、囲むブロックの変数（PC-6e）
            if (s instanceof ExprStmt e) declareDeconstructed(e.expr);
            // 式の文・return・if の条件・switch の値のパターンの変数は、囲むブロックの変数（C# と同じ）
            predeclareVariables(blockLevelExpression(s));
        }
    }

    /** 分解の文で宣言する変数を、今の範囲に先に宣言する（型と値は {@link #checkDeconstruction} で決まる）。 */
    private void declareDeconstructed(Expr e) {
        Assign a = Ast.deconstruction(e);
        if (a == null) return;
        for (DeclExpr d : Ast.declaredVariables(a.target)) declare(d.name, Symbol.Kind.LOCAL, d);
    }

    /** 文のうち、パターンの変数を囲むブロックに置く式（{@code VarDecl} の初期値は別に扱う）。なければ null。 */
    public static Expr blockLevelExpression(Stmt s) {
        return switch (s) {
            case ExprStmt e -> e.expr;
            case Return r -> r.value;
            case If i -> i.test;
            case Switch sw -> sw.discriminant;
            case Throw t -> t.value;
            default -> null;
        };
    }

    /**
     * {@code roots} の中のパターンの変数・{@code out var} の変数（PC-6f）を、今の範囲に先に宣言する（宣言より前の参照・外側の名前との重なりを
     * C# と同じく誤りにする）。型と値はパターン・呼び出しを検査するときに決まり、そこを通らない経路では値のない印（{@link #UNASSIGNED}）が残る。
     */
    private List<Symbol> predeclareVariables(Node... roots) {
        List<Symbol> out = new ArrayList<>();
        for (Ast.ExpressionVariable v : Ast.expressionVariables(roots)) {
            Symbol sym = declare(v.name(), Symbol.Kind.LOCAL, v.declaration());
            sym.patternVariable = true;
            narrow.put(sym, UNASSIGNED);
            predeclared.put(v.name(), sym);
            out.add(sym);
        }
        return out;
    }

    /** 関数宣言の型（引数と戻り値の型は必須なので、本体を見ずに決まる）。 */
    private Type.Function signature(FunctionDecl f) {
        List<Type.Param> params = new ArrayList<>();
        for (Param p : f.params) {
            Type t = p.type == null ? Types.ERROR : resolver.resolve(p.type);
            types.put(p.type, t);
            params.add(new Type.Param(p.name.name, t, p.defaultValue != null, false));
        }
        Type ret = f.property ? resolver.resolve(f.returnType) : resolver.resolveResult(f.returnType); // void のプロパティはない
        types.put(f.returnType, ret);
        if (f.async && !(ret instanceof Type.Task) && ret != Types.ERROR) {
            report(DiagCode.ASYNC_RETURN_TYPE, f.returnType);
            ret = Types.ERROR;
        }
        return new Type.Function(List.of(), params, ret, false);
    }

    private boolean checkStmt(Stmt s) {
        switch (s) {
            case UsingDirective u -> {
                report(DiagCode.UNSUPPORTED_MODULE, u, "using");
                return true;
            }
            case ClassDecl c -> {
                report(DiagCode.UNSUPPORTED_CLASS, c.name, "nested class");
                return true;
            }
            case EnumDecl e -> {
                report(DiagCode.ENUM_PLACE, e.name);
                return true;
            }
            case RecordDecl r -> {
                report(DiagCode.RECORD_PLACE, r.name);
                return true;
            }
            case VarDecl v -> {
                for (Declarator d : v.declarators) checkDeclarator(v, d);
                return true;
            }
            case FunctionDecl f -> {
                return true; // 本体はブロックの最後か、参照されたときに検査する
            }
            case Return r -> {
                checkReturn(r);
                return false;
            }
            case If i -> {
                return checkIf(i);
            }
            case Switch sw -> {
                return checkSwitch(sw);
            }
            case For f -> {
                return checkFor(f);
            }
            case ForEach f -> {
                return checkForEach(f);
            }
            case While w -> {
                // 条件のパターンの変数は while の中だけ（反復ごとに新しい変数。C# と同じ）
                Scope saved = scope;
                scope = new Scope(saved, false);
                try {
                    predeclareVariables(w.test);
                    invalidateNames(assignedNames(w));
                    Map<Symbol, Type> before = new HashMap<>(narrow);
                    Facts facts = condition(w.test);
                    narrow = new HashMap<>(facts.whenTrue);
                    boolean[] target = {false};
                    fn.breakTargets.push(target);
                    checkBody(w.body);
                    fn.breakTargets.pop();
                    narrow = before;
                    return !isAlwaysTrue(w.test) || target[0];
                } finally {
                    scope = saved;
                }
            }
            case DoWhile d -> {
                Scope saved = scope;
                scope = new Scope(saved, false);
                try {
                    predeclareVariables(d.test);
                    invalidateNames(assignedNames(d));
                    Map<Symbol, Type> before = new HashMap<>(narrow);
                    boolean[] target = {false};
                    fn.breakTargets.push(target);
                    checkBody(d.body);
                    fn.breakTargets.pop();
                    condition(d.test);
                    narrow = before;
                    return !isAlwaysTrue(d.test) || target[0];
                } finally {
                    scope = saved;
                }
            }
            case Try t -> {
                return checkTry(t);
            }
            case Throw t -> {
                if (t.value != null) checkThrown(t.value);
                return false;
            }
            case Break b -> {
                if (!fn.breakTargets.isEmpty()) fn.breakTargets.peek()[0] = true;
                return false;
            }
            case Continue c -> {
                return false;
            }
            case Block b -> {
                return checkBody(b);
            }
            case ExprStmt e -> {
                checkStatementExpr(e.expr);
                return true;
            }
            case Empty e -> {
                return true;
            }
            case ErrorStmt e -> {
                return true;
            }
        }
    }

    // ---- 例外（PC-6g） ----

    /** 例外の型の親 {@code Exception}。 */
    private Type.Opaque exceptionRoot() {
        return (Type.Opaque) namedTypes.get(Exceptions.ROOT);
    }

    /**
     * {@code try} 文。誤りは try の中のどこでも起きうるので、catch・finally の頭では、try（と catch）の中で代入される名前の絞り込みを外す。
     * 文の後は try と各 catch の終わりの合流で、finally で代入した名前だけ finally の終わりの状態になる。
     */
    private boolean checkTry(Try t) {
        Map<Symbol, Type> before = new HashMap<>(narrow);
        boolean normal = checkBody(t.body);
        Map<Symbol, Type> after = normal ? narrow : null;
        narrow = new HashMap<>(before);
        invalidateNames(assignedNames(t.body));
        Map<Symbol, Type> thrown = narrow;
        List<Type.Opaque> caught = new ArrayList<>();
        for (int i = 0; i < t.catches.size(); i++) {
            CatchClause c = t.catches.get(i);
            narrow = new HashMap<>(thrown);
            boolean n = checkCatch(c, i == t.catches.size() - 1, caught);
            if (n) after = after == null ? narrow : merge(after, narrow);
            normal |= n;
        }
        if (t.finallyBody == null) {
            narrow = after == null ? thrown : after;
            return normal;
        }
        narrow = new HashMap<>(before);
        invalidateNames(assignedNames(t));
        boolean last = checkBody(t.finallyBody);
        if (after != null) {
            Map<Symbol, Type> end = narrow;
            Set<String> assigned = assignedNames(t.finallyBody);
            narrow = new HashMap<>(after);
            narrow.keySet().removeIf(s -> assigned.contains(s.name));
            for (Map.Entry<Symbol, Type> e : end.entrySet()) {
                if (e.getValue() != UNASSIGNED && assigned.contains(e.getKey().name)) narrow.put(e.getKey(), e.getValue());
                else if (e.getValue() == UNASSIGNED && after.get(e.getKey()) == UNASSIGNED) narrow.put(e.getKey(), UNASSIGNED);
            }
        }
        return normal && last;
    }

    /** @param caught 前の {@code when} のない catch が受ける型 */
    private boolean checkCatch(CatchClause c, boolean last, List<Type.Opaque> caught) {
        Scope saved = scope;
        scope = new Scope(saved, false);
        try {
            Type t = exceptionRoot();
            boolean bad = false;
            if (c.type != null) {
                t = resolver.resolve(c.type);
                types.put(c.type, t);
                if (t != Types.ERROR && !Exceptions.isException(t)) {
                    report(DiagCode.NOT_AN_EXCEPTION, c.type, show(t));
                    t = Types.ERROR;
                }
                bad = t == Types.ERROR;
                if (t instanceof Type.Opaque o && caught.stream().anyMatch(o::isSubtypeOf)) report(DiagCode.CATCH_UNREACHABLE, c.type, show(o));
            } else if (!last && c.guard == null) {
                report(DiagCode.GENERAL_CATCH_ORDER, head(c, 5));
            }
            if (c.guard == null && !bad && c.type != null) caught.add((Type.Opaque) t);
            if (c.name != null) {
                Symbol sym = declare(c.name, Symbol.Kind.LOCAL, c);
                sym.type = t;
                sym.initialized = true;
                types.put(c.name, t);
            }
            if (c.guard != null) {
                predeclareVariables(c.guard); // 条件で宣言した変数は catch の本体でも使える（C# と同じ）
                narrow = condition(c.guard).whenTrue;
            }
            return checkBody(c.body);
        } finally {
            scope = saved;
        }
    }

    /** 投げる値（null でない例外）。 */
    private void checkThrown(Expr value) {
        Type t = value(value);
        if (t == Types.ERROR) return;
        if (t == Types.NULL || Types.isNullable(t) && Exceptions.isException(Types.nonNull(t))) report(DiagCode.POSSIBLY_NULL, value, text(value));
        else if (!Exceptions.isException(t)) report(DiagCode.NOT_AN_EXCEPTION, value, show(t));
    }

    /**
     * 例外を作る（{@code new InvalidOperationException("…")}）。呼び方は .NET の構築子と同じで、C# と同じく 1 つに決まらなければ誤り
     * （{@code new ArgumentException("…", null)} は 2 つ目が引数の名前か元の例外か決まらない）。
     */
    private Type newException(Type.Opaque type, New n) {
        types.put(n.callee, type);
        List<Type.Function> fits = new ArrayList<>();
        for (Type.Function s : Exceptions.signatures(type, exceptionRoot()).signatures()) if (Arguments.bind(s, n.args).ok()) fits.add(s);
        if (fits.size() > 1) fits.removeIf(s -> !quietlyAccepts(s, n.args));
        if (fits.size() != 1) {
            report(DiagCode.NO_MATCHING_OVERLOAD, n, type.name());
            for (Expr a : n.args) check(Arguments.value(a), null);
            return type;
        }
        constructors.put(n, fits.get(0));
        return callFunction(fits.get(0), n.args, n, type.name());
    }

    private static boolean isAlwaysTrue(Expr test) {
        return test == null || (test instanceof BoolLit b && b.value);
    }

    /** if・ループの本体。ブロックなら新しい範囲。 */
    private boolean checkBody(Stmt body) {
        Scope saved = scope;
        scope = new Scope(saved, false);
        try {
            if (body instanceof Block b) return checkStatements(b.body);
            return checkStatements(List.of(body));
        } finally {
            scope = saved;
        }
    }

    private void checkDeclarator(VarDecl v, Declarator d) {
        Symbol sym = resolutions.get(d.name); // 持ち上げで宣言済み
        Type value;
        if (v.type != null) {
            Type declared = types.containsKey(v.type) ? types.get(v.type) : resolver.resolve(v.type);
            types.put(v.type, declared);
            if (v.kind == VarKind.CONST && declared != Types.ERROR && !(declared instanceof Type.Prim) && !(declared instanceof Type.EnumType)) {
                if (v.declarators.get(0) == d) report(DiagCode.CONST_TYPE, v.type, show(declared));
                declared = Types.ERROR;
            }
            if (d.init == null) {
                value = Types.ERROR;
            } else {
                if (v.kind == VarKind.CONST && !isConstant(d.init)) report(DiagCode.NOT_CONSTANT, d.init);
                value = checkAssignable(d.init, declared);
                if (sym != null && v.kind == VarKind.CONST) {
                    Object c = constants.get(d.init);
                    if (c instanceof Character ch && (declared == Types.INT || declared == Types.DOUBLE)) c = (long) ch;
                    sym.constant = declared == Types.DOUBLE && c instanceof Long l ? (Object) (double) l : c;
                }
            }
            if (sym != null) {
                sym.type = declared;
                sym.initialized = true;
                narrowOnAssign(sym, value);
            }
            return;
        }
        // var
        if (d.init == null) {
            value = Types.ERROR;
        } else {
            value = check(d.init, null);
            if (value == Types.VOID) {
                report(DiagCode.VOID_VALUE, d.init);
                value = Types.ERROR;
            } else if (value == Types.NULL || Types.containsNever(value) || undecided(value)) {
                report(DiagCode.ANNOTATION_REQUIRED, d.name, d.name.name);
                value = Types.ERROR;
            }
        }
        if (sym != null) {
            sym.type = naturalType(Types.widen(value));
            sym.initialized = true;
        }
    }

    /**
     * var に入れたラムダ・メソッドの型（C# 10 の自然な型: {@code Func<…>}・{@code Action<…>}）。名前のないデリゲートの型を
     * Func・Action にする（var の変数は {@code Predicate<T>} などには渡せない。C# と同じ）。
     */
    private static Type naturalType(Type t) {
        if (t instanceof Type.Function f && f.delegate() == null && f.typeParams().isEmpty()
                && f.params().stream().noneMatch(p -> p.optional() || p.rest())) {
            return f.withDelegate(f.result() == Types.VOID ? "Action" : "Func");
        }
        return t;
    }

    /** 多重定義のメソッド（{@code var f = int.Parse;}。C# の自然な型がなく CS8917）。 */
    private static boolean undecided(Type t) {
        return t instanceof Type.Overloads || t instanceof Type.Tuple x && x.elements().stream().anyMatch(Checker::undecided);
    }

    /** コンパイル時の定数（const の値・引数の既定値・case のラベル）か。 */
    private boolean isConstant(Expr e) {
        return switch (e) {
            case NumberLit n -> true;
            case StringLit s -> true;
            case CharLit c -> true;
            case NameOf n -> true;
            case DefaultExpr d -> true;
            case BoolLit b -> true;
            case NullLit n -> true;
            case ErrorExpr x -> true;
            case Ident id -> {
                Symbol sym = lookup(id);
                yield sym != null && sym.kind == Symbol.Kind.CONST;
            }
            case Member m when libraryMember(m) instanceof Symbol s -> s.kind == Symbol.Kind.CONST; // Storage.Max（PC-7）
            case Member m when libraryMember(m.object) instanceof Symbol s -> // Storage.Kind.A
                    !m.optional && !m.object.parenthesized && s.type instanceof Type.TypeName tn && tn.enumType() != null;
            case Member m -> !m.optional && m.object instanceof Ident id && !id.parenthesized
                    && lookup(id) instanceof Symbol sym
                    && (sym.type instanceof Type.TypeName || standardConstant(sym, m.property.name) != null || colorColor(sym, m.property.name) != null);
            case Unary u -> isConstant(u.operand);
            case Cast c -> isConstant(c.operand);
            // 文字列と数・bool の連結は C# では定数ではない（"a" + 1。null は定数のまま）
            case Binary b -> !b.op.equals("??") && isConstant(b.left) && isConstant(b.right)
                    && !(b.op.equals("+") && isConstantString(b.left) != isConstantString(b.right)
                    && !(b.left instanceof NullLit) && !(b.right instanceof NullLit));
            case Conditional c -> isConstant(c.test) && isConstant(c.then) && isConstant(c.otherwise);
            // C# と同じく、定数の文字列だけを埋め込んだ補間が定数（$"{1}" と、書式・幅の付いたものは定数ではない）
            case InterpolatedString t -> t.formats.stream().allMatch(java.util.Objects::isNull) && t.exprs.stream().allMatch(this::isConstantString);
            default -> false;
        };
    }

    /** 文字列の定数か（{@link #isConstant} のうち、型が string のもの）。 */
    private boolean isConstantString(Expr e) {
        return isConstant(e) && switch (e) {
            case StringLit s -> true;
            case NameOf n -> true;
            case InterpolatedString t -> true;
            case ErrorExpr x -> true;
            case Ident id -> lookup(id) instanceof Symbol sym && (sym.type == null || sym.type == Types.ERROR || isString(sym.type));
            case Member m -> libraryMember(m) instanceof Symbol sym && (sym.type == null || sym.type == Types.ERROR || isString(sym.type));
            case Binary b -> b.op.equals("+") && (isConstantString(b.left) || isConstantString(b.right));
            case Conditional c -> isConstantString(c.then) && isConstantString(c.otherwise);
            default -> false;
        };
    }

    /** {@code int.MaxValue}・{@code Math.PI} などの標準の定数の値（{@code owner} は型の名前か入れ物）。違えば null。 */
    private static Object standardConstant(Symbol owner, String member) {
        return owner != null && owner.kind == Symbol.Kind.GLOBAL && owner.type instanceof Type.Opaque o && o.isNamespace()
                ? StandardLibrary.constant(owner.name, member) : null;
    }

    private void checkReturn(Return r) {
        if (!fn.isFunction) {
            if (r.value != null) check(r.value, null);
            return;
        }
        Type expected = fn.expectedReturn;
        if (r.value == null) {
            fn.bareReturn = true;
            if (expected != null && expected != Types.VOID && expected != Types.ERROR) {
                report(DiagCode.MISSING_RETURN, head(r, 6), show(expected));
            }
            return;
        }
        if (expected == Types.VOID) {
            check(r.value, null);
            report(DiagCode.VOID_RETURNS_VALUE, r.value);
            return;
        }
        if (expected != null) {
            fn.returnTypes.add(checkAssignable(r.value, expected));
        } else {
            Type t = check(r.value, null);
            if (t == Types.VOID) {
                report(DiagCode.VOID_VALUE, r.value);
                t = Types.ERROR;
            }
            fn.returnTypes.add(t);
            fn.returnNodes.add(r.value);
        }
    }

    private boolean checkIf(If i) {
        Facts facts = condition(i.test);
        narrow = new HashMap<>(facts.whenTrue);
        boolean thenNormal = checkBody(i.then);
        Map<Symbol, Type> afterThen = narrow;
        narrow = new HashMap<>(facts.whenFalse);
        boolean elseNormal = i.otherwise == null || checkBody(i.otherwise);
        Map<Symbol, Type> afterElse = narrow;
        if (thenNormal && elseNormal) narrow = merge(afterThen, afterElse);
        else if (thenNormal) narrow = afterThen;
        else narrow = afterElse;
        return thenNormal || elseNormal;
    }

    /**
     * switch 文（PC-6b でパターンと when）。{@code case} のパターンの変数はその節だけの変数。前の {@code case} がすべて受ける
     * {@code case} は誤り（C# と同じ）。{@code default} は書いた位置によらず最後に調べる。
     */
    private boolean checkSwitch(Switch sw) {
        Type disc = value(sw.discriminant); // 中で宣言した変数は囲むブロックの変数（C# と同じ。blockLevelExpression）
        Space.Domain domain = patternDomain(sw.discriminant, disc);
        Symbol subject = subjectSymbol(sw.discriminant);
        Scope saved = scope;
        scope = new Scope(saved, false);
        invalidateNames(assignedNames(sw));
        Map<Symbol, Type> base = new HashMap<>(narrow);
        List<Symbol> functions = new ArrayList<>();
        for (SwitchCase c : sw.cases) for (Stmt s : c.body) hoist(s, functions);
        boolean[] target = {false};
        fn.breakTargets.push(target);
        boolean hasDefault = false;
        boolean bad = disc == Types.ERROR;
        Set<Object> labels = new HashSet<>();
        Space remaining = domain.universe;
        try {
            int k = 0;
            while (k < sw.cases.size()) {
                // 節: 本体のない case の並びと、本体のある case（空の節は次の節とラベルを共有する）
                int end = k;
                while (end < sw.cases.size() - 1 && sw.cases.get(end).body.isEmpty()) end++;
                Scope switchScope = scope;
                scope = new Scope(switchScope, false);
                try {
                    List<Symbol> sectionVars = new ArrayList<>();
                    for (int j = k; j <= end; j++) sectionVars.addAll(predeclareVariables(sw.cases.get(j).pattern, sw.cases.get(j).guard));
                    Map<Symbol, Type> sectionBase = new HashMap<>(base);
                    for (Symbol v : sectionVars) sectionBase.put(v, UNASSIGNED);
                    Map<Symbol, Type> entry = null;
                    for (int j = k; j <= end; j++) {
                        SwitchCase c = sw.cases.get(j);
                        narrow = new HashMap<>(sectionBase);
                        Map<Symbol, Type> labelState;
                        if (c.pattern == null) {
                            hasDefault = true;
                            labelState = narrow;
                        } else {
                            PatternResult pr = checkPattern(c.pattern, domain, PatternPlace.CASE, true, false, false);
                            boolean labelBad = bad || pr.bad;
                            if (!labelBad) {
                                Object label = c.pattern instanceof ConstantPattern cp && !patternTypes.containsKey(cp) ? constants.get(cp.value) : null;
                                if (label instanceof Character ch && domain.kind != Space.Domain.Kind.CHAR) label = (long) ch;
                                if (label instanceof Long n && domain.kind == Space.Domain.Kind.DOUBLE) label = (double) n;
                                if (label != null && !labels.add(label)) {
                                    report(DiagCode.DUPLICATE_CASE, c.pattern, text(c.pattern));
                                } else if (pr.matched.intersect(domain.universe).isEmpty()) {
                                    report(DiagCode.PATTERN_NEVER_MATCHES, c.pattern);
                                } else if (pr.matched.intersect(remaining).isEmpty()) {
                                    report(DiagCode.SUBSUMED_PATTERN, c.pattern);
                                }
                            }
                            Facts f = patternFacts(pr, subject, domain, labelBad ? domain.universe : remaining, labelBad);
                            narrow = f.whenTrue;
                            labelState = c.guard != null ? condition(c.guard).whenTrue : narrow;
                            if (c.guard == null && !labelBad) remaining = remaining.minus(pr.matched);
                        }
                        entry = entry == null ? labelState : merge(entry, labelState);
                    }
                    narrow = entry;
                    SwitchCase last = sw.cases.get(end);
                    boolean normal = true;
                    for (Stmt s : last.body) normal &= checkStmt(s);
                    if (normal) report(DiagCode.SWITCH_FALLTHROUGH, head(last, last.pattern == null ? 7 : 4));
                } finally {
                    scope = switchScope;
                }
                k = end + 1;
            }
            for (Symbol f : functions) ensureFunction(f);
        } finally {
            fn.breakTargets.pop();
            scope = saved;
            narrow = base;
        }
        // パターンですべての値を扱えば、default がなくても最後まで進まない（C# と同じ）
        boolean exhaustive = hasDefault || (!bad && remaining.intersect(domain.required()).isEmpty());
        return !exhaustive || target[0];
    }

    // ==================================================================
    // パターン（PC-6b）
    // ==================================================================

    private enum PatternPlace { IS, CASE, ARM }

    /**
     * パターンの検査の結果。{@code matched} は合う値、{@code bad} は誤りを出した（網羅などの誤りを重ねない）、
     * {@code whenTrue}・{@code whenFalse} は合ったとき・合わなかったときに値の入る変数、{@code variables} は宣言した変数。
     */
    private record PatternResult(Space matched, boolean bad, Set<Symbol> whenTrue, Set<Symbol> whenFalse, List<Symbol> variables) {
        static PatternResult of(Space matched) {
            return new PatternResult(matched, false, Set.of(), Set.of(), List.of());
        }

        static PatternResult failed(Space.Domain d) {
            return new PatternResult(d.universe, true, Set.of(), Set.of(), List.of());
        }
    }

    /** {@code x is パターン} の真・偽の絞り込み。 */
    private Facts isFacts(IsPattern ip) {
        Type input = value(ip.subject);
        Space.Domain d = patternDomain(ip.subject, input);
        PatternResult pr = checkPattern(ip.pattern, d, PatternPlace.IS, true, false, false);
        boolean bad = pr.bad || input == Types.ERROR;
        if (!bad && pr.matched.intersect(d.universe).isEmpty()) report(DiagCode.PATTERN_NEVER_MATCHES, ip.pattern);
        return patternFacts(pr, subjectSymbol(ip.subject), d, d.universe, bad);
    }

    /**
     * パターンで調べる値の型。変数なら宣言の型で調べ（{@code int? n = null;} の後の {@code n is > 0} も書ける。C# と同じく
     * 合わない・前の腕に含まれるの判定は型で決める）、網羅に null が要るかだけ今の絞り込みを見る。
     */
    private Space.Domain patternDomain(Expr subject, Type flow) {
        Symbol sym = subjectSymbol(subject);
        Type declared = sym != null && sym.type != null && flow != Types.ERROR ? sym.type : flow;
        return Space.Domain.of(declared, namedTypes).withFlow(flow);
    }

    /** 絞り込める調べる値（名前 1 つの変数・引数）。 */
    private Symbol subjectSymbol(Expr e) {
        if (!(e instanceof Ident id)) return null;
        Symbol sym = resolutions.get(id);
        return narrowable(sym) ? sym : null;
    }

    /**
     * パターンに合ったとき・合わなかったときの絞り込み。{@code reach} はパターンまで届く値（switch なら前の腕が受けなかった値）。
     * 調べる値が変数なら null かどうかを絞り込み、パターンの変数は値の入る側でだけ読めるようにする。
     * 合わない値がなければ（{@code int x; x is int k}）、合わなかった側へは進まないので、合った側と同じにする（C# と同じ）。
     */
    private Facts patternFacts(PatternResult pr, Symbol subject, Space.Domain d, Space reach, boolean bad) {
        Map<Symbol, Type> whenTrue = new HashMap<>(narrow);
        Map<Symbol, Type> whenFalse = new HashMap<>(narrow);
        for (Symbol v : pr.variables) {
            if (pr.whenTrue.contains(v)) whenTrue.remove(v);
            else whenTrue.put(v, UNASSIGNED);
            if (pr.whenFalse.contains(v)) whenFalse.remove(v);
            else whenFalse.put(v, UNASSIGNED);
        }
        Space yes = pr.matched.intersect(reach);
        Space no = reach.minus(pr.matched);
        if (!bad && subject != null) {
            Type current = narrow.getOrDefault(subject, subject.type);
            if (current == Types.NULL) current = subject.type; // null を入れた変数も、null でない側では宣言の型の値
            if (current != null && current != UNASSIGNED && Types.isNullable(current)) {
                if (!yes.nul) whenTrue.put(subject, Types.nonNull(current));
                else if (!yes.hasValues()) whenTrue.put(subject, Types.NULL);
                if (!no.nul) whenFalse.put(subject, Types.nonNull(current));
                else if (!no.hasValues()) whenFalse.put(subject, Types.NULL);
            }
        }
        if (!bad && no.isEmpty()) whenFalse = new HashMap<>(whenTrue);
        return new Facts(whenTrue, whenFalse);
    }

    /**
     * パターン 1 つを、調べる値の型 {@code d} で検査する。{@code top} はパターンの一番外（括弧の中を含む）、
     * {@code underOr}・{@code underNot} は {@code or}・{@code not} の中か（変数を宣言できるか）。
     */
    private PatternResult checkPattern(Pattern p, Space.Domain d, PatternPlace place, boolean top, boolean underOr, boolean underNot) {
        return switch (p) {
            case DiscardPattern x -> {
                if (!(place == PatternPlace.ARM && top)) {
                    report(DiagCode.DISCARD_PLACE, x);
                    yield PatternResult.failed(d);
                }
                yield PatternResult.of(d.universe);
            }
            case ConstantPattern cp -> {
                if (cp.value instanceof Ident id && !id.parenthesized) {
                    Type named = patternTypeName(id);
                    if (named != null) yield typeTest(cp, named, d, null, place, underOr, underNot);
                }
                if (libraryMember(cp.value) instanceof Symbol s && s.type instanceof Type.TypeName tn) { // e is Storage.Point（PC-7）
                    memberLink((Member) cp.value);
                    yield typeTest(cp, tn.type(), d, null, place, underOr, underNot);
                }
                Type ct = value(cp.value);
                if (ct == Types.ERROR || d.type == Types.ERROR) yield PatternResult.failed(d);
                if (!isConstant(cp.value)) {
                    report(DiagCode.PATTERN_NOT_CONSTANT, cp.value);
                    yield PatternResult.failed(d);
                }
                Object c = constants.get(cp.value);
                if (c == null) yield PatternResult.failed(d); // 定数の計算の誤り（診断済み）
                if (c == NULL_CONSTANT) {
                    if (!d.universe.nul) {
                        report(DiagCode.PATTERN_TYPE, cp, show(d.type), "null");
                        yield PatternResult.failed(d);
                    }
                    yield PatternResult.of(Space.NULL);
                }
                if (d.dynamic) {
                    report(DiagCode.PATTERN_ON_DYNAMIC, cp);
                    yield PatternResult.failed(d);
                }
                if (c instanceof Double x && Double.isNaN(x)) {
                    report(DiagCode.PATTERN_NAN, cp);
                    yield PatternResult.failed(d);
                }
                Long v = constantKey(c, ct, d);
                if (v != null) yield PatternResult.of(Space.point(v));
                if (d.kind == Space.Domain.Kind.STRING && c instanceof String str) yield PatternResult.of(Space.string(str));
                report(DiagCode.PATTERN_TYPE, cp, show(d.type), text(cp));
                yield PatternResult.failed(d);
            }
            case RelationalPattern rp -> {
                Type ct = value(rp.value);
                if (ct == Types.ERROR || d.type == Types.ERROR) yield PatternResult.failed(d);
                if (!isConstant(rp.value)) {
                    report(DiagCode.PATTERN_NOT_CONSTANT, rp.value);
                    yield PatternResult.failed(d);
                }
                if (d.dynamic) {
                    report(DiagCode.PATTERN_ON_DYNAMIC, rp);
                    yield PatternResult.failed(d);
                }
                if (d.kind != Space.Domain.Kind.INT && d.kind != Space.Domain.Kind.CHAR && d.kind != Space.Domain.Kind.DOUBLE && d.kind != Space.Domain.Kind.ENUM) {
                    report(DiagCode.RELATIONAL_PATTERN_TYPE, rp, show(d.type));
                    yield PatternResult.failed(d);
                }
                Object c = constants.get(rp.value);
                if (c == null) yield PatternResult.failed(d);
                if (c instanceof Double x && Double.isNaN(x)) {
                    report(DiagCode.PATTERN_NAN, rp);
                    yield PatternResult.failed(d);
                }
                Long v = c == NULL_CONSTANT ? null : constantKey(c, ct, d);
                if (v == null) {
                    report(DiagCode.PATTERN_TYPE, rp, show(d.type), text(rp));
                    yield PatternResult.failed(d);
                }
                yield PatternResult.of(d.relational(rp.op, v));
            }
            case TypePattern tp -> {
                Type t = resolver.resolve(tp.type);
                types.put(tp.type, t);
                yield typeTest(tp, t, d, tp.designation, place, underOr, underNot);
            }
            case NotPattern np -> {
                PatternResult inner = checkPattern(np.operand, d, place, false, underOr, true);
                yield new PatternResult(d.universe.minus(inner.matched), inner.bad, inner.whenFalse, inner.whenTrue, inner.variables);
            }
            case BinaryPattern bp -> {
                boolean or = bp.op.equals("or");
                PatternResult l = checkPattern(bp.left, d, place, false, underOr || or, underNot);
                PatternResult r = checkPattern(bp.right, d, place, false, underOr || or, underNot);
                List<Symbol> vars = new ArrayList<>(l.variables);
                vars.addAll(r.variables);
                Set<Symbol> wt = new HashSet<>(or ? l.whenTrue : union(l.whenTrue, r.whenTrue));
                Set<Symbol> wf = new HashSet<>(or ? union(l.whenFalse, r.whenFalse) : l.whenFalse);
                if (or) wt.retainAll(r.whenTrue);
                else wf.retainAll(r.whenFalse);
                Space m = or ? l.matched.union(r.matched) : l.matched.intersect(r.matched);
                yield new PatternResult(m, l.bad || r.bad, wt, wf, vars);
            }
        };
    }

    private static Set<Symbol> union(Set<Symbol> a, Set<Symbol> b) {
        Set<Symbol> out = new HashSet<>(a);
        out.addAll(b);
        return out;
    }

    /**
     * 定数の値の区間の鍵（bool は 0・1、int・char・enum は値、double は {@link Space.Domain#key}）。型が合わなければ null。
     * C# と同じく char の値は int・double の、int の値は double のパターンに使える。enum には同じ enum の項目だけ（C# は 0 も許すが、Lunex は enum に int を入れない）。
     */
    private static Long constantKey(Object c, Type ct, Space.Domain d) {
        Type t = Types.widen(ct);
        if (c instanceof Character ch && d.kind != Space.Domain.Kind.CHAR) {
            c = (long) ch;
            t = Types.INT;
        }
        return switch (d.kind) {
            case CHAR -> c instanceof Character ch ? (Long) (long) ch : null;
            case BOOL -> c instanceof Boolean b ? (Long) (b ? 1L : 0L) : null;
            case INT -> c instanceof Long l && t == Types.INT ? l : null;
            case DOUBLE -> c instanceof Long l && t == Types.INT ? (Long) Space.Domain.key(l)
                    : c instanceof Double x ? (Long) Space.Domain.key(x) : null;
            case ENUM -> c instanceof EnumConst ec && ec.type().equals(d.type) ? (Long) ec.value() : null;
            default -> null;
        };
    }

    /** パターンに書いた名前 1 つが型の名前なら、その型（{@code e is Mob}・{@code s is State}）。値の名前なら null。 */
    private Type patternTypeName(Ident id) {
        if (id.viaThis) return null;
        Symbol sym = lookup(id);
        if (sym != null) {
            if (!(sym.type instanceof Type.TypeName tn)) return null;
            resolutions.put(id, sym);
            return tn.type();
        }
        Type named = namedTypes.get(id.name);
        if (named == null || (named instanceof Type.Opaque o && o.isNamespace())) return null;
        return named;
    }

    /** 型のパターン（{@code Mob m}・{@code int}・名前 1 つの {@code Mob}）。 */
    private PatternResult typeTest(Pattern p, Type t, Space.Domain d, Ident designation, PatternPlace place, boolean underOr, boolean underNot) {
        Space m = null;
        if (t == Types.ERROR || d.type == Types.ERROR) {
            m = d.values();
        } else if (d.dynamic) {
            if (t == Types.INT || t == Types.DOUBLE || t == Types.BOOL || t == Types.STRING) m = d.atomsOf(a -> a == t);
        } else if (d.type instanceof Type.Opaque s && t instanceof Type.Opaque to && !to.isNamespace()) {
            if (s.isSubtypeOf(to)) m = d.values();
            else if (to.isSubtypeOf(s)) m = d.atomsOf(a -> a instanceof Type.Opaque ao && ao.isSubtypeOf(to));
        } else if (t.equals(d.type)) {
            m = d.values();
        } else if (t != Types.JSON && !Types.isValueType(t) && !Types.isValueType(d.type) && !(t instanceof Type.Opaque)
                && Types.isAssignable(d.type, t)) {
            m = d.values();
        }
        boolean bad = t == Types.ERROR || d.type == Types.ERROR;
        if (m == null) {
            report(DiagCode.PATTERN_TYPE, p, show(d.type), text(p instanceof TypePattern tp ? tp.type : p));
            m = d.values();
            bad = true;
        }
        patternTypes.put(p, t);
        if (designation == null || designation.name.equals("_")) return new PatternResult(m, bad, Set.of(), Set.of(), List.of());
        if (underOr || (underNot && place != PatternPlace.IS)) report(DiagCode.PATTERN_VARIABLE_PLACE, designation, designation.name);
        Symbol sym = bindPatternVariable(designation, p, t);
        return new PatternResult(m, bad, Set.of(sym), Set.of(), List.of(sym));
    }

    /** パターンの変数を、先に宣言した記号（なければ今の範囲に宣言して）に結び、型を決める。 */
    private Symbol bindPatternVariable(Ident name, Pattern declaration, Type t) {
        Symbol sym = predeclared.remove(name);
        if (sym == null) {
            sym = declare(name, Symbol.Kind.LOCAL, declaration);
            sym.patternVariable = true;
        }
        sym.type = t;
        sym.initialized = true;
        narrow.remove(sym); // 合わなかった側の印は patternFacts が付ける
        types.put(name, t);
        return sym;
    }

    /**
     * {@code x switch { … }}。腕は上から調べ、型は腕の値の共通の型（C# の自然な型。null と値の型が混ざるなど決まらなければ渡し先の型）。
     * すべての値を扱わない（C# が警告する）・前の腕がすべて受ける腕は誤り。
     */
    private Type checkSwitchExpr(SwitchExpr sx, Type expected) {
        Type input = value(sx.subject);
        Space.Domain d = patternDomain(sx.subject, input);
        Symbol subject = subjectSymbol(sx.subject);
        boolean bad = input == Types.ERROR;
        Map<Symbol, Type> base = new HashMap<>(narrow);
        Space remaining = d.universe;
        List<Type> values = new ArrayList<>();
        Map<Symbol, Type> after = null;
        for (SwitchArm arm : sx.arms) {
            Scope saved = scope;
            scope = new Scope(saved, false);
            try {
                narrow = new HashMap<>(base);
                predeclareVariables(arm.pattern, arm.guard, arm.value);
                PatternResult pr = checkPattern(arm.pattern, d, PatternPlace.ARM, true, false, false);
                boolean armBad = bad || pr.bad;
                if (!armBad) {
                    if (pr.matched.intersect(d.universe).isEmpty()) report(DiagCode.PATTERN_NEVER_MATCHES, arm.pattern);
                    else if (pr.matched.intersect(remaining).isEmpty()) report(DiagCode.SUBSUMED_PATTERN, arm.pattern);
                }
                Facts f = patternFacts(pr, subject, d, armBad ? d.universe : remaining, armBad);
                narrow = f.whenTrue;
                if (arm.guard != null) narrow = condition(arm.guard).whenTrue;
                Type t = check(arm.value, expected);
                if (t == Types.VOID) {
                    report(DiagCode.VOID_VALUE, arm.value);
                    t = Types.ERROR;
                }
                values.add(t);
                if (!(arm.value instanceof ThrowExpr)) after = after == null ? narrow : merge(after, narrow);
                if (arm.guard == null && !armBad) remaining = remaining.minus(pr.matched);
                bad |= pr.bad;
            } finally {
                scope = saved;
            }
        }
        narrow = after == null ? base : after;
        if (!bad) {
            Space left = remaining.intersect(d.required());
            if (!left.isEmpty()) report(DiagCode.SWITCH_NOT_EXHAUSTIVE, switchKeyword(sx), d.example(left));
        }
        if (values.contains(Types.ERROR)) return Types.ERROR;
        Type natural = naturalSwitchType(values);
        if (natural != null) return natural;
        if (expected != null && expected != Types.VOID && expected != Types.ERROR && !values.isEmpty()
                && values.stream().allMatch(t -> Types.isAssignable(t, expected))) {
            return expected; // 渡し先の型で決まる（C# の target-typed switch）
        }
        if (values.size() >= 2) {
            report(DiagCode.SWITCH_EXPRESSION_TYPE, switchKeyword(sx), show(Types.widen(values.get(0))), show(Types.widen(values.get(values.size() - 1))));
        } else {
            report(DiagCode.ANNOTATION_REQUIRED, switchKeyword(sx), "switch");
        }
        return Types.ERROR;
    }

    /** 診断の位置: {@code switch} の語。 */
    private Span switchKeyword(SwitchExpr sx) {
        int at = source.text().indexOf("switch", sx.subject.span().end());
        return at < 0 || at > sx.span().end() ? sx.span() : new Span(at, at + 6);
    }

    /**
     * 腕の値の自然な型（C# の最適な共通の型）: どの値も入る型が値の中にあればそれ。{@code null} は参照型と null になりうる型には入るが、
     * {@code int} などの値の型との組では型が決まらない（C# と同じ）。決まらなければ null。
     */
    private static Type naturalSwitchType(List<Type> values) {
        boolean sawNull = false;
        Type best = null;
        for (Type v : values) {
            Type t = Types.widen(v);
            if (t == Types.NEVER) continue;
            if (t == Types.NULL) {
                sawNull = true;
                continue;
            }
            if (best != null && Types.sameType(best, t)) {
                best = Types.mergeNames(best, t);
            } else if (best == null || Types.isAssignable(best, t)) {
                best = t;
            } else if (!Types.isAssignable(t, best)) {
                return null;
            }
        }
        if (best == null) return sawNull ? null : Types.NEVER;
        if (sawNull) {
            if (!Types.isNullable(best) && Types.isValueType(best)) return null;
            best = Types.nullable(best);
        }
        return best;
    }

    private boolean checkFor(For f) {
        Scope saved = scope;
        scope = new Scope(saved, false);
        try {
            if (f.init instanceof VarDecl v) {
                for (Declarator d : v.declarators) declare(d.name, v.kind == VarKind.CONST ? Symbol.Kind.CONST : Symbol.Kind.LOCAL, d);
                for (Declarator d : v.declarators) predeclareVariables(d.init);
            } else if (f.init instanceof ExprStmt e) {
                declareDeconstructed(e.expr);
                predeclareVariables(e.expr);
            }
            if (f.update != null) declareDeconstructed(f.update);
            predeclareVariables(f.test, f.update);
            if (f.init instanceof VarDecl v) {
                for (Declarator d : v.declarators) checkDeclarator(v, d);
            } else if (f.init instanceof ExprStmt e) {
                checkStatementExpr(e.expr);
            }
            invalidateNames(assignedNames(f));
            Map<Symbol, Type> before = new HashMap<>(narrow);
            if (f.test != null) narrow = new HashMap<>(condition(f.test).whenTrue);
            boolean[] target = {false};
            fn.breakTargets.push(target);
            checkBody(f.body);
            fn.breakTargets.pop();
            if (f.update != null) checkInnerStatementExpr(f.update);
            narrow = before;
            return !isAlwaysTrue(f.test) || target[0];
        } finally {
            scope = saved;
        }
    }

    private boolean checkForEach(ForEach f) {
        Scope saved = scope;
        scope = new Scope(saved, false);
        predeclareVariables(f.iterable); // 並びの式で宣言した変数は、本体でも使える（C# と同じ）
        Type iterable = value(f.iterable);
        Type element;
        if (Types.elementOf(iterable) != null) {
            element = Types.elementOf(iterable);
            if (element == Types.NEVER) element = Types.ERROR;
        } else if (isString(iterable)) element = Types.CHAR;
        else if (iterable == Types.JSON) element = Types.JSON;
        else if (iterable == Types.ERROR) element = Types.ERROR;
        else {
            if (Types.isNullable(iterable)) report(DiagCode.POSSIBLY_NULL, f.iterable, text(f.iterable));
            else report(DiagCode.NOT_ITERABLE, f.iterable, show(iterable));
            element = Types.ERROR;
        }
        scope = new Scope(scope, false);
        try {
            if (f.target != null) {
                for (DeclExpr d : Ast.declaredVariables(f.target)) declare(d.name, Symbol.Kind.LOCAL, d).iterationVariable = true;
                checkForEachTargets(f.target);
                for (Runnable assign : receive(f.target, element, null, f.iterable, true)) assign.run();
                return checkForEachBody(f);
            }
            Symbol sym = declare(f.name, Symbol.Kind.LOCAL, f);
            sym.iterationVariable = true;
            if (f.type != null) {
                Type declared = resolver.resolve(f.type);
                types.put(f.type, declared);
                if (!Types.isAssignable(element, declared)) {
                    report(element == Types.DOUBLE && declared == Types.INT ? DiagCode.NARROWING_CONVERSION : DiagCode.TYPE_MISMATCH,
                            f.type, show(element), show(declared));
                } else if (element == Types.JSON && declared != Types.JSON) {
                    runtimeChecks.put(f.iterable, new Type.Array(declared));
                }
                sym.type = declared;
            } else {
                sym.type = element;
            }
            sym.initialized = true;
            return checkForEachBody(f);
        } finally {
            scope = saved;
        }
    }

    private boolean checkForEachBody(ForEach f) {
        invalidateNames(assignedNames(f));
        Map<Symbol, Type> before = new HashMap<>(narrow);
        boolean[] target = {false};
        fn.breakTargets.push(target);
        checkBody(f.body);
        fn.breakTargets.pop();
        narrow = before;
        return true;
    }

    // ==================================================================
    // 分解（PC-6e）
    // ==================================================================

    /** for の更新と {@code =>} の後の分解。C# と同じく変数の宣言は書けない（CS8185。式の文と for の初期化だけ）。 */
    private void checkInnerStatementExpr(Expr e) {
        Assign a = Ast.deconstruction(e);
        if (a != null && declaration(a.target) instanceof DeclExpr d) report(DiagCode.DECONSTRUCTION_PLACE, d);
        checkStatementExpr(e);
    }

    /** 分解の左にある最初の宣言（破棄の宣言 {@code var _} を含む）。 */
    private static DeclExpr declaration(Expr target) {
        if (target instanceof DeclExpr d) return d;
        if (target instanceof TupleExpr t) for (Expr e : t.elements) if (declaration(e) instanceof DeclExpr d) return d;
        return null;
    }

    /** 文として書いた式（式の文・for の初期化と更新・値を返さない関数の {@code =>} の後）。分解はここにだけ書ける。 */
    private void checkStatementExpr(Expr e) {
        Assign a = Ast.deconstruction(e);
        if (a == null) check(e, null);
        else checkDeconstruction(a);
    }

    /**
     * {@code var (a, b) = 値;}・{@code (int a, xs[0]) = 値;}・{@code (a, b) = (b, a);}。C# と同じく、左辺の受け手と添字 → 右辺 →
     * 代入（左から）の順に調べる。宣言する変数は代入の後から使える。
     */
    private void checkDeconstruction(Assign a) {
        Map<Expr, Type> places = new IdentityHashMap<>();
        checkTargets(a.target, a, places);
        List<Runnable> assigns = receive(a.target, null, a.value, a.value, false, places);
        assigns.forEach(Runnable::run);
        types.put(a, Types.VOID);
    }

    /** 左辺の代入先（宣言でない変数・添字）を左から検査し、その場所の型を {@code places} に入れる。 */
    private void checkTargets(Expr target, Assign at, Map<Expr, Type> places) {
        switch (target) {
            case TupleExpr t -> t.elements.forEach(e -> checkTargets(e, at, places));
            case DeclExpr d -> {
            }
            case Ident id when isDiscard(id) -> {
            }
            case Ident id -> {
                assignTarget(id, at);
                Symbol sym = resolutions.get(id);
                boolean ok = sym != null && sym.kind.assignable() && sym.type != null && sym.initialized && types.containsKey(id);
                places.put(id, ok ? sym.type : Types.ERROR);
            }
            case Member m -> places.put(m, peekEvent(m) != null ? eventTarget(m) : assignTarget(m, at));
            case Index i -> places.put(i, assignTarget(i, at));
            default -> {
                report(DiagCode.DECONSTRUCTION_TARGET, target, text(target));
                places.put(target, Types.ERROR);
            }
        }
    }

    private Type eventTarget(Member m) {
        report(DiagCode.EVENT_USAGE, m, m.property.name);
        return Types.ERROR;
    }

    /** foreach の分解の左には、宣言と破棄だけを書ける（C# の CS8186）。 */
    private void checkForEachTargets(TupleExpr target) {
        for (Expr e : target.elements) {
            if (e instanceof TupleExpr t) checkForEachTargets(t);
            else if (!(e instanceof DeclExpr) && !(e instanceof Ident id && isDiscard(id))) report(DiagCode.DECONSTRUCTION_TARGET, e, text(e));
        }
    }

    /** 値を捨てる {@code _}（同じ名前の変数がないとき。C# と同じ）。 */
    private boolean isDiscard(Ident id) {
        return id.name.equals("_") && !id.viaThis && !id.parenthesized && scope.lookup("_") == null;
    }

    private List<Runnable> receive(Expr target, Type from, Expr value, Node at, boolean foreach) {
        return receive(target, from, value, at, foreach, Map.of());
    }

    /**
     * 分解の左 1 つが値を受け取れるかを調べ、代入（変数の型・絞り込みを決める）を左から並べて返す。
     *
     * @param from  受け取る値の型（{@code value} があれば null）
     * @param value 受け取る式。タプルの式なら要素ごとに対応させる（C# と同じく {@code (x, y) = (1, null)} の null も要素の型で決まる）
     */
    private List<Runnable> receive(Expr target, Type from, Expr value, Node at, boolean foreach, Map<Expr, Type> places) {
        List<Runnable> out = new ArrayList<>();
        if (target instanceof TupleExpr t) {
            if (value instanceof TupleExpr v && v.form == TupleExpr.Form.PLAIN) {
                if (v.elements.size() != t.elements.size()) {
                    report(DiagCode.DECONSTRUCTION_COUNT, t, v.elements.size(), t.elements.size());
                    v.elements.forEach(e -> check(Arguments.value(e), null));
                    return failed(t);
                }
                checkTupleNames(v);
                List<Type> elements = new ArrayList<>();
                for (int i = 0; i < v.elements.size(); i++) {
                    Expr e = Arguments.value(v.elements.get(i));
                    out.addAll(receive(t.elements.get(i), null, e, e, foreach, places));
                    Type et = types.getOrDefault(e, Types.ERROR);
                    if (v.elements.get(i) instanceof NamedArg na) types.put(na, et);
                    elements.add(et);
                }
                types.put(v, elements.contains(Types.ERROR) ? Types.ERROR : new Type.Tuple(elements, java.util.Collections.nCopies(elements.size(), null)));
                return out;
            }
            Type whole = value == null ? from : value(value);
            List<Type> parts = components(whole);
            if (whole == Types.ERROR) return failed(t);
            if (Types.isNullable(whole) && !(whole == Types.NULL)) {
                reportNullable(at, whole);
                return failed(t);
            }
            if (parts == null) {
                report(DiagCode.NOT_DECONSTRUCTIBLE, at, show(whole));
                return failed(t);
            }
            if (parts.size() != t.elements.size()) {
                report(DiagCode.DECONSTRUCTION_COUNT, t, parts.size(), t.elements.size());
                return failed(t);
            }
            for (int i = 0; i < parts.size(); i++) out.addAll(receive(t.elements.get(i), parts.get(i), null, at, foreach, places));
            return out;
        }
        if (target instanceof DeclExpr d) {
            Type declared = null;
            if (d.type != null) {
                declared = resolver.resolve(d.type);
                types.put(d.type, declared);
            }
            Type got = declared == null ? inferred(value == null ? from : check(value, null), value, d.name) : received(from, value, declared, d);
            Type t = declared != null ? declared : got;
            types.put(d, t);
            types.put(d.name, t);
            Symbol sym = resolutions.get(d.name);
            if (sym != null) {
                sym.type = t;
                out.add(() -> {
                    sym.initialized = true;
                    narrowOnAssign(sym, got);
                });
            }
            return out;
        }
        if (target instanceof Ident id && !places.containsKey(id)) {
            // 破棄 _
            Type t = inferred(value == null ? from : check(value, null), value, id);
            types.put(id, t);
            return out;
        }
        Type place = places.getOrDefault(target, Types.ERROR);
        if (place == Types.ERROR) {
            if (value != null) check(value, null);
            return out;
        }
        Type got = received(from, value, place, target);
        if (target instanceof Ident id) {
            Symbol sym = resolutions.get(id);
            out.add(() -> narrowOnAssign(sym, got));
        }
        return out;
    }

    /** 型の決まった場所に値を入れられるか確かめて、入れた値の型を返す。 */
    private Type received(Type from, Expr value, Type to, Node at) {
        if (value != null) return checkAssignable(value, to);
        if (!Types.isAssignable(from, to)) reportMismatch(at, from, to);
        return from;
    }

    /** {@code var}・破棄で受けた値の型（{@code var} の変数と同じ規則）。 */
    private Type inferred(Type t, Expr value, Ident name) {
        if (t == Types.VOID) {
            report(DiagCode.VOID_VALUE, value);
            return Types.ERROR;
        }
        if (t == Types.NULL || Types.containsNever(t) || undecided(t)) {
            report(DiagCode.ANNOTATION_REQUIRED, name, name.name);
            return Types.ERROR;
        }
        return naturalType(Types.widen(t));
    }

    /** 誤りのあった分解の変数を、続きの誤りを出さない型で宣言済みにする。 */
    private List<Runnable> failed(TupleExpr target) {
        for (DeclExpr d : Ast.declaredVariables(target)) {
            Symbol sym = resolutions.get(d.name);
            if (d.type != null) types.put(d.type, resolver.resolve(d.type));
            if (sym == null) continue;
            sym.type = d.type != null ? types.get(d.type) : Types.ERROR;
            sym.initialized = true;
        }
        return List.of();
    }

    /** 分解できる値の、要素の型の並び（タプル・KeyValuePair・record の項目。C# の位置指定の record は Deconstruct を持つ）。できなければ null。 */
    public static List<Type> components(Type t) {
        return switch (t) {
            case Type.Tuple x -> x.elements();
            case Type.PairOf p -> List.of(p.key(), p.value());
            case Type.Obj o when o.name() != null -> o.fields().values().stream().map(Type.Field::type).toList();
            default -> null;
        };
    }

    // ---- タプルの式（PC-6e） ----

    /** 明示した要素の名前が使えるか（C# の CS8125〜CS8127）。 */
    private void checkTupleNames(TupleExpr t) {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < t.elements.size(); i++) {
            if (!(t.elements.get(i) instanceof NamedArg na)) continue;
            types.put(na.name, Types.VOID);
            if (!TypeResolver.validTupleName(na.name.name, i) || !seen.add(na.name.name)) {
                report(DiagCode.TUPLE_ELEMENT_NAME, na.name, na.name.name);
            }
        }
    }

    /** 要素の名前。書かなければ変数・項目の名前から決める（{@code (x, p.Y)} の x と Y。C# 7.1。使えない名前・重なる名前は付けない）。 */
    private static List<String> tupleNames(TupleExpr t) {
        List<String> names = new ArrayList<>();
        Map<String, Integer> count = new HashMap<>();
        for (int i = 0; i < t.elements.size(); i++) {
            Expr e = t.elements.get(i);
            String n = switch (e) {
                case NamedArg na -> TypeResolver.validTupleName(na.name.name, i) ? na.name.name : null;
                case Ident id when !id.parenthesized -> id.name;
                case Member m when !m.parenthesized -> m.property.name;
                default -> null;
            };
            // ItemN は、その番号の要素でも推論では付けない（C# と同じ）
            if (n != null && !(e instanceof NamedArg) && (Type.Tuple.itemNumber(n) > 0 || !TypeResolver.validTupleName(n, i))) n = null;
            names.add(n);
            if (n != null) count.merge(n, 1, Integer::sum);
        }
        for (int i = 0; i < names.size(); i++) {
            // 重なれば推論した名前だけを付けない（書いた名前は残る）
            if (names.get(i) != null && count.get(names.get(i)) > 1 && !(t.elements.get(i) instanceof NamedArg)) names.set(i, null);
        }
        return names;
    }

    /**
     * タプルの式。渡し先がタプルなら、要素をそれぞれの型に合わせて作る（{@code (string?, double) t = (null, 1);}。C# の
     * タプルの式の変換）。渡し先がなければ要素の型で決まり、null だけの要素は型が決まらない。
     *
     * @param comparing {@code ==} の項（null の要素も比べられる）
     */
    private Type checkTuple(TupleExpr t, Type expected, boolean comparing) {
        if (t.form != TupleExpr.Form.PLAIN || t.elements.stream().anyMatch(DeclExpr.class::isInstance)) {
            report(DiagCode.DECONSTRUCTION_PLACE, t);
            return Types.ERROR;
        }
        checkTupleNames(t);
        Type.Tuple target = expected != null && Types.nonNull(expected) instanceof Type.Tuple x && x.elements().size() == t.elements.size() ? x : null;
        List<Type> elements = new ArrayList<>();
        boolean fits = target != null;
        boolean bad = false;
        for (int i = 0; i < t.elements.size(); i++) {
            Expr e = Arguments.value(t.elements.get(i));
            Type want = target == null ? null : target.elements().get(i);
            if (want != null && Types.containsTypeVar(want)) want = null;
            runtimeChecks.remove(e); // 呼び方の候補を試したときの記録
            Type et = comparing && e instanceof TupleExpr inner ? checkElement(inner) : check(e, want);
            if (et == Types.VOID) {
                report(DiagCode.VOID_VALUE, e);
                et = Types.ERROR;
            }
            if (want == null || !Types.isAssignable(et, want)) {
                fits = false;
                if (et == Types.NULL && !comparing && target == null || Types.containsNever(et)) {
                    report(DiagCode.ANNOTATION_REQUIRED, e, text(e));
                    et = Types.ERROR;
                }
            } else if (containsJson(et) && want != Types.JSON && want != Types.ERROR) {
                runtimeChecks.put(e, want);
            }
            if (t.elements.get(i) instanceof NamedArg na) types.put(na, et);
            bad |= et == Types.ERROR;
            elements.add(naturalType(Types.widen(et)));
        }
        if (bad) return Types.ERROR;
        if (fits) return target;
        Type.Tuple type = new Type.Tuple(elements, tupleNames(t));
        if (Types.size(type) > Types.MAX_TUPLE_SIZE) {
            report(DiagCode.TUPLE_TOO_LARGE, t, Types.MAX_TUPLE_SIZE);
            return Types.ERROR;
        }
        return type;
    }

    private Type checkElement(TupleExpr inner) {
        Type t = checkTuple(inner, null, true);
        types.put(inner, t);
        return t;
    }

    /** {@code ==} の項（タプルの式なら null の要素を許す）。(int, int)? を絞り込まないので、変数の型はそのまま使える。 */
    private Type equalityOperand(Expr e) {
        return e instanceof TupleExpr t ? checkElement(t) : value(e);
    }

    // ==================================================================
    // 関数
    // ==================================================================

    /**
     * 関数の本体を検査して型を返す。
     *
     * @param contextual 関数宣言ならその型、ラムダなら渡し先が期待する関数の型（引数の型を省ける）
     * @param defScope   関数を定義した範囲
     * @param lexical    関数を定義した関数の文脈
     * @param outerNarrow 定義した場所の絞り込み（宣言の後で代入されない名前の分だけ持ち込む）
     */
    private Type.Function checkFunction(FunctionLike f, Type.Function contextual, Scope defScope, FnCtx lexical,
                                        Map<Symbol, Type> outerNarrow) {
        Scope savedScope = scope;
        FnCtx savedFn = fn;
        Map<Symbol, Type> savedNarrow = narrow;
        boolean declared = f instanceof FunctionDecl;
        boolean observer = (!declared && contextual != null && contextual.observer()) || (lexical != null && lexical.observer);
        FnCtx ctx = new FnCtx(lexical, f.isAsync(), observer, true, f.body());
        ctx.member = lexical != null && lexical.isFunction ? lexical.member
                : (f instanceof FunctionDecl fd && fieldInit == 0 ? fd : null);
        ctx.localFunction = declared && lexical != null && lexical.isFunction;
        ctx.record = lexical != null && lexical.isFunction ? lexical.record : f instanceof FunctionDecl fd ? recordOf(fd) : null;
        if (ctx.record != null && !ctx.localFunction && f instanceof FunctionDecl fd) {
            Symbol self = new Symbol("this", Symbol.Kind.PARAM, null, ctx);
            self.type = types.get(ctx.record);
            self.initialized = true;
            receivers.put(fd, self);
        }
        // 初期値で作るだけのラムダの本体は、初期化では動かない（呼び出しの引数なら呼び先が動かしうる）
        Reach savedReach = reach;
        if (!declared && callDepth == 0 && reach != null && reach.deferred != null) reach = reach.deferred;
        try {
            // C# 8 から、ラムダ・ローカル関数の引数と中の変数は外側のローカルを隠してよい
            scope = new Scope(defScope, false, true);
            fn = ctx;
            narrow = new HashMap<>();
            for (Map.Entry<Symbol, Type> e : outerNarrow.entrySet()) {
                // 値の入っていないパターンの変数は、ラムダを作る所で値がないので中でも読めない（C# と同じ）
                if (!e.getKey().reassigned || e.getValue() == UNASSIGNED || uninitialized(e)) narrow.put(e.getKey(), e.getValue());
            }
            // 引数
            List<Type.Param> params = new ArrayList<>();
            for (int i = 0; i < f.params().size(); i++) {
                Param p = f.params().get(i);
                Type t;
                if (declared) {
                    t = contextual.params().get(i).type();
                    if (p.defaultValue != null) {
                        if (!isConstant(p.defaultValue)) report(DiagCode.NOT_CONSTANT, p.defaultValue);
                        checkAssignable(p.defaultValue, t);
                    }
                } else {
                    Type ctxType = contextual == null ? null : contextual.paramTypeAt(i);
                    if (p.type != null) {
                        t = resolver.resolve(p.type);
                        types.put(p.type, t);
                    } else if (ctxType != null && !Types.containsTypeVar(ctxType)) {
                        t = ctxType;
                    } else {
                        // 呼び先がすでに誤り（ない関数など）なら、続きの誤りにしない（C# のコンパイラと同じく、元の誤りだけを示す）
                        if (unknownCallee == 0) report(DiagCode.ANNOTATION_REQUIRED, p.name, p.name.name);
                        t = Types.ERROR;
                    }
                }
                params.add(new Type.Param(p.name.name, t, p.defaultValue != null, false));
                Symbol sym = declare(p.name, Symbol.Kind.PARAM, p);
                sym.type = t;
                sym.initialized = true;
                types.put(p.name, t);
            }
            // 戻り値
            Type expected = null;   // 値の型（Task なら中身）。null は本体から推論する
            boolean asyncVoid = false; // Action に渡す async のラムダ（C# の async void。完了を待てない）
            if (declared) {
                Type r = contextual.result();
                expected = f.isAsync() ? (r instanceof Type.Task task ? task.result() : Types.ERROR) : r;
            } else if (contextual != null) {
                Type r = contextual.result();
                if (f.isAsync()) {
                    if (r instanceof Type.Task task) r = task.result();
                    else if (r == Types.VOID) asyncVoid = true;
                    else if (!Types.containsTypeVar(r)) r = Types.ERROR; // 型の誤りは渡すときに出す
                }
                if (!Types.containsTypeVar(r)) expected = r;
            }
            ctx.expectedReturn = expected;
            // 本体
            boolean normal;
            Node body = f.body();
            if (body instanceof Block b) {
                normal = checkStatements(b.body);
            } else {
                Expr e = (Expr) body;
                predeclareVariables(e);
                if (expected == Types.VOID) {
                    // 値を返さない関数の => の後は、文にできる式だけ（値は捨てる）
                    declareDeconstructed(e);
                    checkInnerStatementExpr(e);
                    if (!isStatementExpression(e)) report(DiagCode.VOID_RETURNS_VALUE, e);
                } else if (expected != null) {
                    ctx.returnTypes.add(checkAssignable(e, expected));
                } else {
                    Type t = check(e, null);
                    if (e instanceof ThrowExpr) {
                        report(DiagCode.ANNOTATION_REQUIRED, e, text(e)); // x => throw … だけからは結果の型が決まらない（C# と同じ）
                        t = Types.ERROR;
                    }
                    if (t != Types.VOID) {
                        ctx.returnTypes.add(t);
                        ctx.returnNodes.add(e);
                    }
                }
                normal = false;
            }
            // 結果の型
            Type result;
            Span head = f.name() != null ? f.name().span() : new Span(f.span().start(), Math.max(f.span().start(), body.span().start()));
            if (expected == Types.VOID) {
                result = Types.VOID;
            } else if (expected != null) {
                result = expected;
                if (normal && expected != Types.ERROR) report(DiagCode.MISSING_RETURN, head, show(expected));
            } else if (ctx.returnTypes.isEmpty()) {
                result = Types.VOID;
            } else {
                result = commonType(ctx.returnTypes, ctx.returnNodes);
                if ((normal || ctx.bareReturn) && result != Types.ERROR) report(DiagCode.MISSING_RETURN, head, show(result));
            }
            if (f.isAsync() && !declared && !asyncVoid) result = new Type.Task(result);
            if (declared) result = contextual.result();
            return new Type.Function(List.of(), params, result, observer || !ctx.effects);
        } finally {
            reach = savedReach;
            scope = savedScope;
            fn = savedFn;
            narrow = savedNarrow;
        }
    }

    /** record のメソッドなら、その record。 */
    private RecordDecl recordOf(FunctionDecl f) {
        Symbol sym = resolutions.get(f.name);
        return sym == null ? null : sym.record;
    }

    private static boolean isStatementExpression(Expr e) {
        return !e.parenthesized && (e instanceof Assign || e instanceof Call || e instanceof Update || e instanceof Await
                || e instanceof New || e instanceof ThrowExpr || e instanceof ErrorExpr);
    }

    /** 副作用を記録する。条件の中なら誤り。 */
    private void effect(Node at, DiagCode code, String what) {
        fn.effects = true;
        if (fn.observer) report(code, at, what);
    }

    /**
     * 値の並びの共通の型（C# の最適な共通の型に近い）。null は他の型を null になりうる型にし、int と double は double にまとめる。
     * 共通の型がなければ、最初に食い違った値で誤りにする。
     */
    private Type commonType(List<Type> values, List<? extends Node> at) {
        Type cur = null;
        for (int i = 0; i < values.size(); i++) {
            Type t = Types.widen(values.get(i));
            if (t == Types.ERROR) return Types.ERROR;
            if (t == Types.NEVER) continue;
            if (cur == null || cur == Types.NEVER) {
                cur = t;
            } else if (t == Types.NULL) {
                cur = Types.nullable(cur);
            } else if (cur == Types.NULL) {
                cur = Types.nullable(t);
            } else if (Types.sameType(t, cur)) {
                cur = Types.mergeNames(cur, t); // タプルの要素の名前は、両方で同じものだけを残す（PC-6e）
            } else if (Types.isAssignable(t, cur)) {
                // そのまま
            } else if (Types.isAssignable(cur, t)) {
                cur = t;
            } else if (!Types.isValueType(t) && !Types.isValueType(Types.nonNull(cur))
                    && (Types.isAssignable(Types.nonNull(cur), t) || Types.isAssignable(t, Types.nonNull(cur)))) {
                cur = Types.nullable(Types.isAssignable(Types.nonNull(cur), t) ? t : Types.nonNull(cur));
            } else {
                if (i < at.size()) report(DiagCode.TYPE_MISMATCH, at.get(i), show(t), show(cur));
                return Types.ERROR;
            }
        }
        return cur == null ? Types.NEVER : cur;
    }

    // ==================================================================
    // 式
    // ==================================================================

    /** 型を検査して {@code target} に入れられることを確かめる。json は境界の検査として記録する。 */
    private Type checkAssignable(Expr e, Type target) {
        DefaultExpr bare = bareDefault(e);
        if (bare != null) targetedDefault = bare;
        Type t = check(e, target);
        if (t == Types.VOID && target != Types.VOID) {
            if (target == Types.ERROR) return Types.ERROR;
            report(DiagCode.VOID_VALUE, e);
            return Types.ERROR;
        }
        if (!Types.isAssignable(t, target)) {
            reportMismatch(e, t, target);
        } else if (containsJson(t) && target != Types.JSON && target != Types.ERROR) {
            runtimeChecks.put(e, target);
        }
        return t;
    }

    private void reportMismatch(Node at, Type t, Type target) {
        if (Types.nonNull(t) == Types.DOUBLE && Types.nonNull(target) == Types.INT) {
            report(DiagCode.NARROWING_CONVERSION, at);
        } else if (Types.isNullableStruct(t) && Types.isAssignable(Types.nonNull(t), target)) {
            reportNullable(at, t);
        } else if (target instanceof Type.Function tf && tf.observer() && isFunctionLike(t)
                && Types.isAssignable(asObserver(t), target)) {
            report(DiagCode.NOT_OBSERVER, at, text(at));
        } else if (Types.isNullable(t) && t != Types.NULL && Types.isAssignable(Types.nonNull(t), target)) {
            report(DiagCode.POSSIBLY_NULL, at, text(at));
        } else {
            report(DiagCode.TYPE_MISMATCH, at, show(Types.widen(t)), show(target));
        }
    }

    /** null になりうる値をそのまま使ったときの誤り（タプルは != null で確かめても使えない）。 */
    private void reportNullable(Node at, Type t) {
        if (Types.isNullableStruct(t)) report(DiagCode.NULLABLE_TUPLE, at, text(at), show(t));
        else report(DiagCode.POSSIBLY_NULL, at, text(at));
    }

    private static boolean isFunctionLike(Type t) {
        return t instanceof Type.Function || t instanceof Type.Overloads;
    }

    private static Type asObserver(Type t) {
        if (t instanceof Type.Function f) return new Type.Function(f.typeParams(), f.params(), f.result(), true, f.delegate());
        List<Type.Function> sigs = new ArrayList<>();
        for (Type.Function f : ((Type.Overloads) t).signatures()) sigs.add(new Type.Function(f.typeParams(), f.params(), f.result(), true, f.delegate()));
        return new Type.Overloads(sigs);
    }

    private static boolean containsJson(Type t) {
        return t == Types.JSON || (t instanceof Type.Union u && u.members().contains(Types.JSON));
    }

    /** 値として使う式（void は誤り）。 */
    private Type value(Expr e) {
        return value(e, null);
    }

    private Type value(Expr e, Type expected) {
        Type t = check(e, expected);
        if (t == Types.VOID) {
            report(DiagCode.VOID_VALUE, e);
            return Types.ERROR;
        }
        return t;
    }

    /** 式の型。{@code expected} は文脈の型（オブジェクト・配列・ラムダ・new() の推論に使う。代入の検査はしない）。 */
    private Type check(Expr e, Type expected) {
        Type t = checkCore(e, expected);
        types.put(e, t);
        if (t != Types.ERROR) fold(e, t);
        return t;
    }

    // ---- コンパイル時の定数（C# と同じく、定数の計算のあふれ・0 での割り算・範囲外の変換を誤りにする） ----

    /** 定数の値。int は Long（int の範囲）、double は Double、string、bool、null は {@link #NULL_CONSTANT}。 */
    private final Map<Expr, Object> constants;
    private static final Object NULL_CONSTANT = new Object() {
        @Override
        public String toString() {
            return "null";
        }
    };

    private void fold(Expr e, Type t) {
        Object v = switch (e) {
            case NumberLit n -> n.integer ? (n.intValue <= Integer.MAX_VALUE ? (Object) n.intValue : null) : (Object) n.value;
            case StringLit s -> s.value;
            case CharLit c -> c.value;
            case NameOf n -> n.name();
            case DefaultExpr d -> defaultConstant(t);
            case BoolLit b -> b.value;
            case NullLit n -> NULL_CONSTANT;
            case Ident id -> {
                Symbol sym = resolutions.get(id);
                yield sym != null && sym.kind == Symbol.Kind.CONST ? sym.constant : null;
            }
            case Member m when resolutions.get(m.property) instanceof Symbol sym && sym.kind == Symbol.Kind.CONST -> sym.constant; // Storage.Max
            case Member m when t instanceof Type.EnumType et && types.get(m.object) instanceof Type.TypeName ->
                    new EnumConst(et, et.members().get(m.property.name));
            case Member m when m.object instanceof Ident id -> standardConstant(resolutions.get(id), m.property.name);
            case Unary u -> foldUnary(u);
            case Cast c -> foldCast(c, t);
            case Binary b -> foldBinary(b, t);
            default -> null;
        };
        if (v != null) constants.put(e, v);
    }

    /** {@code default(T)} の定数の値（タプルなど、定数にならない型なら null）。 */
    private static Object defaultConstant(Type t) {
        if (t == Types.INT) return 0L;
        if (t == Types.DOUBLE) return 0.0;
        if (t == Types.BOOL) return false;
        if (t == Types.CHAR) return '\0';
        if (t instanceof Type.EnumType e) return new EnumConst(e, 0);
        return Types.isNullable(t) ? NULL_CONSTANT : null;
    }

    private static boolean inInt(long v) {
        return v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE;
    }

    private Object foldUnary(Unary u) {
        Object o = constants.get(u.operand);
        if (u.op.equals("-") && u.operand instanceof NumberLit n && n.integer && n.intValue == 2147483648L && !n.parenthesized) {
            return (long) Integer.MIN_VALUE;
        }
        if (o == null) return null;
        if (o instanceof Character ch) o = (long) ch;
        switch (u.op) {
            case "-" -> {
                if (o instanceof Long l) {
                    if (!inInt(-l)) {
                        report(DiagCode.CONSTANT_OVERFLOW, u);
                        return null;
                    }
                    return -l;
                }
                if (o instanceof Double d) return -d;
            }
            case "+" -> {
                if (o instanceof Long || o instanceof Double) return o;
            }
            case "~" -> {
                if (o instanceof Long l) return ~l;
            }
            case "!" -> {
                if (o instanceof Boolean b) return !b;
            }
            default -> {
            }
        }
        return null;
    }

    private Object foldCast(Cast c, Type target) {
        Object o = constants.get(c.operand);
        if (o == null) return null;
        if (target instanceof Type.EnumType et) {
            if (o instanceof Long l) return new EnumConst(et, l);
            if (o instanceof EnumConst ec) return new EnumConst(et, ec.value());
            return null;
        }
        if (target == Types.CHAR) {
            if (o instanceof Long l && (l < Character.MIN_VALUE || l > Character.MAX_VALUE)) {
                report(DiagCode.CONSTANT_CONVERSION, c, text(c.operand), "char");
                return null;
            }
            return o instanceof Long l ? (Object) (char) l.longValue() : o instanceof Character ? o : null;
        }
        if (o instanceof Character ch && (target == Types.INT || target == Types.DOUBLE)) o = (long) ch;
        if (target == Types.INT) {
            if (o instanceof EnumConst ec) return ec.value();
            if (o instanceof Long) return o;
            if (o instanceof Double d) {
                double tr = d < 0 ? Math.ceil(d) : Math.floor(d);
                if (Double.isNaN(d) || tr < Integer.MIN_VALUE || tr > Integer.MAX_VALUE) {
                    report(DiagCode.CONSTANT_CONVERSION, c, text(c.operand), "int");
                    return null;
                }
                return (long) tr;
            }
            return null;
        }
        if (target == Types.DOUBLE) {
            if (o instanceof Long l) return (double) l;
            if (o instanceof Double) return o;
            return null;
        }
        return o instanceof String || o instanceof Boolean ? o : null;
    }

    private Object foldBinary(Binary b, Type t) {
        Object l = constants.get(b.left);
        Object r = constants.get(b.right);
        if (l == null || r == null) return null;
        String op = b.op;
        if (l instanceof Character x) l = (long) x;
        if (r instanceof Character x) r = (long) x;
        if (l instanceof Boolean x && r instanceof Boolean y) {
            return switch (op) {
                case "&&", "&" -> x && y;
                case "||", "|" -> x || y;
                case "^", "!=" -> x != y;
                case "==" -> x == y;
                default -> null;
            };
        }
        if (l instanceof EnumConst x && r instanceof EnumConst y) {
            int cmp = Long.compare(x.value(), y.value());
            return switch (op) {
                case "==" -> cmp == 0;
                case "!=" -> cmp != 0;
                case "<" -> cmp < 0;
                case ">" -> cmp > 0;
                case "<=" -> cmp <= 0;
                case ">=" -> cmp >= 0;
                default -> null;
            };
        }
        if (l instanceof String x && r instanceof String y) {
            return switch (op) {
                case "+" -> x + y;
                case "==" -> x.equals(y);
                case "!=" -> !x.equals(y);
                default -> null;
            };
        }
        if (l instanceof Long x && r instanceof Long y && t != Types.DOUBLE) {
            long v;
            switch (op) {
                case "+" -> v = x + y;
                case "-" -> v = x - y;
                case "*" -> v = x * y;
                case "/", "%" -> {
                    if (y == 0) {
                        report(DiagCode.CONSTANT_DIVISION_BY_ZERO, b);
                        return null;
                    }
                    v = op.equals("/") ? x / y : x % y;
                }
                case "<<" -> v = x.intValue() << (y & 31);
                case ">>" -> v = x.intValue() >> (y & 31);
                case "&" -> v = x & y;
                case "|" -> v = x | y;
                case "^" -> v = x ^ y;
                case "==" -> {
                    return x.longValue() == y.longValue();
                }
                case "!=" -> {
                    return x.longValue() != y.longValue();
                }
                case "<" -> {
                    return x < y;
                }
                case ">" -> {
                    return x > y;
                }
                case "<=" -> {
                    return x <= y;
                }
                case ">=" -> {
                    return x >= y;
                }
                default -> {
                    return null;
                }
            }
            if (!inInt(v)) {
                report(DiagCode.CONSTANT_OVERFLOW, b);
                return null;
            }
            return v;
        }
        if ((l instanceof Long || l instanceof Double) && (r instanceof Long || r instanceof Double)) {
            double x = ((Number) l).doubleValue();
            double y = ((Number) r).doubleValue();
            return switch (op) {
                case "+" -> x + y;
                case "-" -> x - y;
                case "*" -> x * y;
                case "/" -> x / y;
                case "%" -> x % y;
                case "==" -> x == y;
                case "!=" -> x != y;
                case "<" -> x < y;
                case ">" -> x > y;
                case "<=" -> x <= y;
                case ">=" -> x >= y;
                default -> null;
            };
        }
        return null;
    }

    private Type checkCore(Expr e, Type expected) {
        return switch (e) {
            case Ident id -> {
                if (id == probeTarget) captureProbe(expected);
                Type t = identType(id);
                if (t instanceof Type.TypeName && id != typeNameAllowed) {
                    report(DiagCode.TYPE_AS_VALUE, id, id.name);
                    yield Types.ERROR;
                }
                yield t;
            }
            case Ast.ThisExpr t -> {
                // クラスのプログラムの型は値の型として持たないので、this を値にできるのは record のメソッドの中だけ
                if (fn.record == null) {
                    report(DiagCode.THIS_VALUE, t);
                    yield Types.ERROR;
                }
                yield types.get(fn.record);
            }
            case NumberLit n -> {
                if (!n.integer) {
                    if (Double.isInfinite(n.value)) report(DiagCode.DOUBLE_OUT_OF_RANGE, n, n.raw);
                    yield Types.DOUBLE;
                }
                if (n.intValue > Integer.MAX_VALUE) report(DiagCode.INT_OUT_OF_RANGE, n, n.raw);
                yield Types.INT;
            }
            case StringLit s -> new Type.StringLiteral(s.value);
            case CharLit c -> Types.CHAR;
            case NameOf n -> checkNameOf(n);
            case DefaultExpr d -> checkDefault(d, expected);
            case NotNull n -> suppressed(n, value(n.operand, expected), expected);
            case FromEnd f -> {
                check(f.operand, null);
                yield Types.ERROR; // 構文で診断済み（添字の中のものは indexLink が調べる）
            }
            case RangeExpr r -> {
                if (r.start != null) check(r.start, null);
                if (r.end != null) check(r.end, null);
                yield Types.ERROR;
            }
            case BoolLit b -> Types.BOOL;
            case NullLit n -> Types.NULL;
            case ErrorExpr x -> Types.ERROR;
            case InterpolatedString t -> {
                // C# と同じく null は空の文字になる（null になりうる値も埋め込める）
                for (int i = 0; i < t.exprs.size(); i++) {
                    Expr part = t.exprs.get(i);
                    Type pt = value(part);
                    if (!printable(pt)) report(DiagCode.TYPE_MISMATCH, part, show(pt), "string");
                    InterpolatedString.HoleFormat h = t.formats.get(i);
                    if (h != null && h.width() != null) {
                        Type wt = value(h.width());
                        boolean ok = wt == Types.INT && isConstant(h.width()) && constants.get(h.width()) instanceof Long w && Math.abs(w) <= MAX_WIDTH;
                        if (!ok && wt != Types.ERROR) report(DiagCode.INVALID_WIDTH, h.width());
                    }
                    if (h != null && h.format() != null) {
                        if (h.format().isEmpty()) report(DiagCode.INVALID_FORMAT, h.at(), "", show(pt));
                        else checkFormat(h.format(), h.at(), pt);
                    }
                }
                yield Types.STRING;
            }
            case ArrayLit a -> checkArray(a, expected);
            case NamedArg n -> {
                report(DiagCode.NAMED_ARGUMENT_PLACE, n.name, n.name.name);
                check(n.value, null);
                yield Types.ERROR; // 渡し先がないので型の誤りを重ねない
            }
            case OutArg o -> {
                if (unknownCallee == 0) report(DiagCode.OUT_ARGUMENT, o);
                outArgument(o, null, new ArrayList<>());
                yield Types.ERROR;
            }
            case TupleExpr t -> checkTuple(t, expected, false);
            case DeclExpr d -> {
                report(DiagCode.DECONSTRUCTION_PLACE, d);
                yield Types.ERROR;
            }
            case Lambda f -> checkFunction(f, functionTarget(expected), scope, fn, narrow);
            case Unary u -> checkUnary(u);
            case Cast c -> checkCast(c);
            case Update u -> {
                Type t = assignTarget(u.target, u);
                if (t != Types.ERROR && !Types.isArithmetic(t)) report(DiagCode.UNARY_OPERATOR_TYPE, u, u.op, show(t));
                if (u.target instanceof Ident id && resolutions.get(id) != null) narrow.remove(resolutions.get(id));
                yield Types.isArithmetic(t) ? t : Types.ERROR;
            }
            case Binary b -> checkBinary(b, expected);
            case Assign a -> checkAssign(a);
            case Conditional c -> {
                Facts facts = condition(c.test);
                narrow = new HashMap<>(facts.whenTrue);
                Type a = check(c.then, expected);
                Map<Symbol, Type> afterThen = narrow;
                narrow = new HashMap<>(facts.whenFalse);
                Type b = check(c.otherwise, expected);
                if (c.otherwise instanceof ThrowExpr) narrow = afterThen; // throw した側からは続かない
                else if (!(c.then instanceof ThrowExpr)) narrow = merge(afterThen, narrow);
                if (a == Types.VOID || b == Types.VOID) {
                    report(DiagCode.VOID_VALUE, a == Types.VOID ? c.then : c.otherwise);
                    yield Types.ERROR;
                }
                if (expected != null && expected != Types.VOID && Types.isAssignable(a, expected) && Types.isAssignable(b, expected)
                        && !(Types.isAssignable(a, b) || Types.isAssignable(b, a))) {
                    yield expected; // 渡し先の型で決まる（C# 9 の target-typed conditional）
                }
                yield commonType(List.of(a, b), List.of(c.then, c.otherwise));
            }
            case Call c -> callLink(c).value();
            case Member m -> {
                Type t = memberLink(m).value();
                if (t instanceof Type.TypeName) { // var k = Storage.Kind;（PC-7）
                    report(DiagCode.TYPE_AS_VALUE, m, text(m));
                    yield Types.ERROR;
                }
                yield t;
            }
            case Index i -> indexLink(i).value();
            case New n -> checkNew(n, expected);
            case IsPattern ip -> {
                Facts f = condition(ip);
                narrow = merge(f.whenTrue, f.whenFalse);
                yield Types.BOOL;
            }
            case ThrowExpr t -> {
                checkThrown(t.value);
                yield Types.NEVER; // 値にならない（どの型の場所にも書ける。C# の throw 式の変換）
            }
            case SwitchExpr sx -> checkSwitchExpr(sx, expected);
            case WithExpr w -> checkWith(w);
            case Await a -> {
                Type t = value(a.operand);
                effect(a, DiagCode.OBSERVER_CALL, "await");
                hostEffect(a, "await");
                invalidateVolatile();
                if (t instanceof Type.Task task) yield task.result();
                if (t != Types.ERROR) report(DiagCode.AWAIT_NOT_TASK, a.operand, show(t));
                yield Types.ERROR;
            }
        };
    }

    /** 補間の幅の上限（C# はこれより大きいと警告する）。 */
    private static final int MAX_WIDTH = 32767;

    /**
     * 書いてある書式が値の型に使えるか（PC-6f）。C# の補間は書式を持たない値（文字列・bool・record）の書式を読み飛ばすが、書き間違いなので
     * 誤りにする。dynamic の値は実行時に決まる。
     */
    private void checkFormat(String format, Span at, Type type) {
        Type n = Types.nonNull(type);
        if (n == Types.ERROR || type == Types.NULL) return; // null は書式によらず空の文字
        if (n != Types.INT && n != Types.DOUBLE && n != Types.JSON) {
            report(DiagCode.INVALID_FORMAT, at, format, show(type));
            return;
        }
        switch (NumberFormat.validity(format, n != Types.DOUBLE)) {
            case INVALID -> report(DiagCode.INVALID_FORMAT, at, format, show(type));
            case UNSUPPORTED -> report(DiagCode.UNSUPPORTED_FORMAT, at, format);
            default -> {
            }
        }
    }

    /** 文字列に埋め込める・つなげられる値（数・文字列・bool・dynamic。null になりうる値も。C# と同じく null は空の文字）。 */
    private static boolean printable(Type t) {
        return Types.isPrintable(t);
    }

    private Type checkUnary(Unary u) {
        if (u.op.equals("!")) {
            Facts f = condition(u);
            narrow = merge(f.whenTrue, f.whenFalse);
            return Types.BOOL;
        }
        // -2147483648 は int の最小値（2147483648 だけでは範囲外）
        if (u.op.equals("-") && u.operand instanceof NumberLit n && n.integer && n.intValue == 2147483648L && !n.parenthesized) {
            types.put(n, Types.INT);
            return Types.INT;
        }
        Type t = operand(u.operand);
        if (t == Types.ERROR) return Types.ERROR;
        if (u.op.equals("~")) {
            if (t != Types.INT && t != Types.CHAR) report(DiagCode.UNARY_OPERATOR_TYPE, u, u.op, show(t));
            return Types.INT;
        }
        if (!Types.isArithmetic(t)) {
            report(DiagCode.UNARY_OPERATOR_TYPE, u, u.op, show(t));
            return Types.ERROR;
        }
        return t == Types.CHAR ? Types.INT : t; // -'a' は int（C# と同じ）
    }

    private Type checkCast(Cast c) {
        Type target = resolver.resolve(c.type);
        types.put(c.type, target);
        Type t = operand(c.operand);
        if (t == Types.ERROR || target == Types.ERROR) return target;
        if (t == Types.JSON) {
            if (Types.nonNull(target) == Types.CHAR) report(DiagCode.INVALID_CAST, c, show(t), show(target)); // dynamic に char は入らない
            else runtimeChecks.put(c.operand, target);
            return target;
        }
        boolean ok;
        if (target instanceof Type.EnumType) ok = t == Types.INT || t.equals(target); // (State)1。ほかの enum・double からは変えない
        else if (target == Types.INT && t instanceof Type.EnumType) ok = true; // (int)State.Idle
        else if (t == Types.NEVER) ok = !Types.isValueType(target); // (string)null!
        else if (target == Types.CHAR) ok = t == Types.CHAR || t == Types.INT; // (char)65。double・enum からは変えない（C# より狭い）
        else ok = Types.isNumeric(target) ? Types.isArithmetic(t) : Types.isAssignable(t, target);
        if (!ok) report(DiagCode.INVALID_CAST, c, show(t), show(target));
        return target;
    }

    private Type checkBinary(Binary b, Type expected) {
        switch (b.op) {
            case "&&", "||" -> {
                Facts f = condition(b);
                narrow = merge(f.whenTrue, f.whenFalse);
                return Types.BOOL;
            }
            case "==", "!=" -> {
                return checkEquality(b);
            }
            case "??" -> {
                Type left = value(b.left);
                Type nonNull = Types.nonNull(left);
                Map<Symbol, Type> skipped = new HashMap<>(narrow);
                Type right = check(b.right, expected != null ? expected : nonNull);
                if (b.right instanceof ThrowExpr) {
                    // e ?? throw … の後では e は null でない（C# と同じ）
                    narrow = skipped;
                    Symbol sym = subjectSymbol(b.left);
                    if (left == Types.NULL && sym != null && sym.type != null) nonNull = Types.nonNull(sym.type); // null を入れた変数も宣言の型の値
                    if (sym != null && Types.isNullable(left) && nonNull != Types.NEVER) narrow.put(sym, nonNull);
                    if (nonNull != Types.NEVER) return nonNull;
                } else {
                    narrow = merge(skipped, narrow); // 右は評価しないことがある
                }
                if (right == Types.VOID) {
                    report(DiagCode.VOID_VALUE, b.right);
                    return Types.ERROR;
                }
                if (nonNull == Types.NEVER) return right;
                return commonType(List.of(nonNull, right), List.of(b.left, b.right));
            }
            default -> {
                if (b.op.equals("+")) {
                    // 文字列の連結は C# と同じく null を空の文字としてつなぐ（string? + string も string）
                    Type left = value(b.left);
                    Type right = value(b.right);
                    boolean concat = isString(Types.nonNull(left)) || isString(Types.nonNull(right));
                    if (concat && printable(left) && printable(right)) return Types.STRING;
                    return arithmetic(b, b.op, nonNullOperand(b.left, left), nonNullOperand(b.right, right));
                }
                Type left = operand(b.left);
                Type right = operand(b.right);
                return arithmetic(b, b.op, left, right);
            }
        }
    }

    /** 演算の項。null の可能性があれば診断して null を除く（続く誤りを出さない）。 */
    private Type operand(Expr e) {
        return nonNullOperand(e, value(e));
    }

    private Type nonNullOperand(Expr e, Type t) {
        if (Types.isNullable(t)) {
            reportNullable(e, t);
            Type nn = Types.nonNull(t);
            return nn == Types.NEVER ? Types.ERROR : nn;
        }
        return t;
    }

    private Type arithmetic(Node at, String op, Type left, Type right) {
        if (left == Types.ERROR || right == Types.ERROR) {
            if (relational(op)) return Types.BOOL;
            if (op.equals("+") && (isString(left) || isString(right))) return Types.STRING;
            return Types.ERROR;
        }
        // 同じ enum どうしは値の大小で比べられる（C# と同じ。足し算などの計算はない）
        if (relational(op) && left instanceof Type.EnumType && left.equals(right)) return Types.BOOL;
        boolean nums = Types.isArithmetic(left) && Types.isArithmetic(right);
        boolean ints = nums && left != Types.DOUBLE && right != Types.DOUBLE; // char は int になる
        Type numeric = left == Types.DOUBLE || right == Types.DOUBLE ? Types.DOUBLE : Types.INT;
        switch (op) {
            case "+" -> {
                if (nums) return numeric;
                // 文字列の連結（C# と同じく、片方が文字列なら数・bool をつなげられる）
                if ((isString(left) && printable(right)) || (isString(right) && printable(left))) return Types.STRING;
            }
            case "-", "*", "/", "%" -> {
                if (nums) return numeric;
            }
            case "<", ">", "<=", ">=" -> {
                if (nums) return Types.BOOL;
                report(DiagCode.OPERATOR_TYPE, at, op, show(left), show(right));
                return Types.BOOL;
            }
            case "&", "|", "^" -> {
                if (ints) return Types.INT;
                if (left == Types.BOOL && right == Types.BOOL) return Types.BOOL;
            }
            case "<<", ">>" -> {
                if (ints) return Types.INT;
            }
            default -> {
            }
        }
        report(DiagCode.OPERATOR_TYPE, at, op, show(left), show(right));
        return Types.ERROR;
    }

    private static boolean relational(String op) {
        return op.equals("<") || op.equals(">") || op.equals("<=") || op.equals(">=");
    }

    private static boolean isString(Type t) {
        return t == Types.STRING || t instanceof Type.StringLiteral;
    }

    private Type checkEquality(Binary b) {
        Type left = equalityOperand(b.left);
        Type right = equalityOperand(b.right);
        // null との比較は C# と同じくどの型でも書ける（null にならない型ならいつも false）。タプルと KeyValuePair だけは書けない（CS0019）
        if (!Types.comparable(left, right)) report(DiagCode.NO_OVERLAP, b, show(left), show(right));
        return Types.BOOL;
    }

    // ---- 条件と絞り込み ----

    /** 条件として検査し（bool か json）、真・偽それぞれの絞り込みを返す。{@code narrow} は検査後の状態になる。 */
    private Facts condition(Expr e) {
        if (e instanceof IsPattern ip) {
            Facts f = isFacts(ip);
            types.put(ip, Types.BOOL);
            return f;
        }
        if (e instanceof Unary u && u.op.equals("!")) {
            Facts f = condition(u.operand);
            types.put(u, Types.BOOL);
            return new Facts(f.whenFalse, f.whenTrue);
        }
        if (e instanceof Binary b && (b.op.equals("&&") || b.op.equals("||"))) {
            Facts left = condition(b.left);
            boolean and = b.op.equals("&&");
            narrow = new HashMap<>(and ? left.whenTrue : left.whenFalse);
            Facts right = condition(b.right);
            types.put(b, Types.BOOL);
            Facts result = and
                    ? new Facts(right.whenTrue, merge(left.whenFalse, right.whenFalse))
                    : new Facts(merge(left.whenTrue, right.whenTrue), right.whenFalse);
            narrow = merge(result.whenTrue, result.whenFalse);
            return result;
        }
        if (e instanceof Binary b && (b.op.equals("==") || b.op.equals("!="))) {
            check(b, Types.BOOL);
            Ident subject = null;
            if (b.right instanceof NullLit && b.left instanceof Ident id) subject = id;
            if (b.left instanceof NullLit && b.right instanceof Ident id) subject = id;
            Symbol sym = subject == null ? null : resolutions.get(subject);
            Map<Symbol, Type> base = new HashMap<>(narrow);
            if (narrowable(sym)) {
                Type current = base.getOrDefault(sym, sym.type);
                if (current == UNASSIGNED) current = null;
                // null を入れた変数も、null でない側では宣言の型の値（C# と同じく、その側を「届かない」とはしない）
                if (current == Types.NULL) current = sym.type;
                if (current != null && Types.isNullable(current)) {
                    Map<Symbol, Type> notNull = new HashMap<>(base);
                    notNull.put(sym, Types.nonNull(current));
                    Map<Symbol, Type> isNull = new HashMap<>(base);
                    isNull.put(sym, Types.NULL);
                    return b.op.equals("==") ? new Facts(isNull, notNull) : new Facts(notNull, isNull);
                }
            }
            return new Facts(base, new HashMap<>(base));
        }
        Type t = check(e, Types.BOOL);
        if (t == Types.JSON) {
            runtimeChecks.put(e, Types.BOOL);
        } else if (t != Types.BOOL && t != Types.ERROR && t != Types.NEVER) {
            report(DiagCode.CONDITION_NOT_BOOLEAN, e, show(t));
        }
        Facts facts = new Facts(new HashMap<>(narrow), new HashMap<>(narrow));
        // while (q.TryDequeue(out var s)): true なら s は null でない（C# の [MaybeNullWhen(false)] と同じ。PC-6h）
        if (e instanceof Call c && maybeNullOuts.get(c) instanceof Symbol s && narrowable(s) && s.type != null) {
            facts.whenTrue.put(s, Types.nonNull(s.type));
        }
        return facts;
    }

    // ---- 代入 ----

    private Type checkAssign(Assign a) {
        String op = a.op;
        if (a.target instanceof TupleExpr) {
            // 分解は値を持つ式としては書けない（C# は書ける。x = (a, b) = …）
            report(DiagCode.DECONSTRUCTION_PLACE, a.target);
            check(a.value, null);
            return Types.ERROR;
        }
        Type.Event event = peekEvent(a.target);
        if (event != null) return checkSubscription(a, event);
        Type target = assignTarget(a.target, a);
        Symbol sym = a.target instanceof Ident id ? resolutions.get(id) : null;
        Type declared = sym != null && sym.kind.assignable() && sym.type != null && sym.initialized ? sym.type : target;
        Type value;
        switch (op) {
            case "=" -> value = declared == Types.ERROR ? check(a.value, a.value instanceof ArrayLit ? Types.ERROR : null) : checkAssignable(a.value, declared);
            case "??=" -> {
                Type nn = Types.nonNull(declared);
                Map<Symbol, Type> skipped = new HashMap<>(narrow);
                value = checkAssignable(a.value, nn == Types.NEVER ? Types.ERROR : nn);
                narrow = merge(skipped, narrow);
            }
            default -> {
                Type left = target == Types.ERROR ? Types.ERROR : (Types.isNullable(target) ? nullableOperand(a.target, target) : target);
                Type right = operand(a.value);
                String binop = op.substring(0, op.length() - 1);
                value = arithmetic(a, binop, left, right);
                // char の c += x は、x が char のとき（シフトなら int も）だけ結果を char に戻す（C# と同じ。c += 1 は誤り）
                boolean back = left == Types.CHAR && value == Types.INT && (right == Types.CHAR || binop.equals("<<") || binop.equals(">>"));
                if (back) value = Types.CHAR;
                if (value != Types.ERROR && declared != Types.ERROR && !Types.isAssignable(value, declared)) {
                    reportMismatch(a, value, declared);
                }
            }
        }
        if (sym != null) {
            if (op.equals("=")) narrowOnAssign(sym, value);
            else narrow.remove(sym);
        }
        return op.equals("=") ? value : declared;
    }

    /**
     * 代入先がイベント（{@code Tick}・{@code mob.Hurt}）なら、その型。診断は出さない（{@code mob.Hurt} の {@code mob} は黙って調べ、
     * イベントだったときに {@link #checkSubscription} で改めて検査する）。
     */
    private Type.Event peekEvent(Expr target) {
        if (target instanceof Ident id) {
            Symbol sym = lookup(id);
            return sym != null && sym.type instanceof Type.Event ev ? ev : null;
        }
        if (!(target instanceof Member m)) return null;
        int before = suppressedErrors;
        Map<Symbol, Type> savedNarrow = new HashMap<>(narrow);
        boolean savedEffects = fn.effects;
        quiet++;
        try {
            Type owner = Types.nonNull(chainOf(m.object).own);
            return owner instanceof Type.Opaque o && o.member(m.property.name) instanceof Type.Event ev ? ev : null;
        } finally {
            quiet--;
            suppressedErrors = before;
            narrow = savedNarrow;
            fn.effects = savedEffects;
        }
    }

    /**
     * {@code mob.Hurt += (…) => { … };}（PC-3。C# のイベントへのハンドラーの登録）。{@code -=} と、{@code =} など {@code +=} 以外の
     * 代入は使えない（値はハンドラーの型で検査する。続きの誤りで埋もれないように）。
     */
    private Type checkSubscription(Assign a, Type.Event ev) {
        String name;
        switch (a.target) {
            case Ident id -> {
                Symbol sym = lookup(id);
                resolutions.put(id, sym);
                checkMemberAccess(id, sym);
                types.put(id, ev);
                name = id.name;
            }
            case Member m -> {
                objectOf(m.object, false);
                types.put(m.property, ev);
                types.put(m, ev);
                name = m.property.name;
            }
            default -> throw new IllegalStateException("event target");
        }
        if (!a.op.equals("+=") && !a.op.equals("-=")) {
            report(DiagCode.EVENT_USAGE, a.target, name);
            check(a.value, ev.handler());
            return Types.ERROR;
        }
        // -= は C# と同じく、同じハンドラー（同じメソッドか、同じ所で作ったラムダ）の最後の 1 つを外す。なければ何もしない
        checkAssignable(a.value, ev.handler());
        effect(a, DiagCode.OBSERVER_CALL, text(a.target) + " " + a.op);
        hostEffect(a, text(a.target) + " " + a.op);
        return Types.VOID;
    }

    private Type nullableOperand(Expr at, Type t) {
        report(DiagCode.POSSIBLY_NULL, at, text(at));
        Type nn = Types.nonNull(t);
        return nn == Types.NEVER ? Types.ERROR : nn;
    }

    /** 代入先を検査して、その場所の型を返す。const・関数・ホストの名前には代入できない。 */
    private Type assignTarget(Expr target, Node at) {
        switch (target) {
            case Ident id -> {
                Symbol sym = lookup(id);
                if (sym == null) {
                    reportUndeclared(id, true);
                    return Types.ERROR;
                }
                resolutions.put(id, sym);
                checkMemberAccess(id, sym);
                if (sym.type instanceof Type.Event) {
                    report(DiagCode.EVENT_USAGE, id, id.name);
                    return Types.ERROR;
                }
                if (sym.kind == Symbol.Kind.PROPERTY) {
                    report(DiagCode.RECORD_INIT_ONLY, id, id.name, sym.record.name.name);
                    return Types.ERROR;
                }
                if (sym.computed() || sym.autoProperty && sym.readonlyField) {
                    report(DiagCode.PROPERTY_READ_ONLY, id, id.name);
                    return Types.ERROR;
                }
                if (sym.autoProperty && at instanceof OutArg) {
                    report(DiagCode.PROPERTY_OUT, id, id.name);
                    return Types.ERROR;
                }
                if (!sym.kind.assignable()) {
                    report(DiagCode.ASSIGN_TO_CONST, id, id.name);
                    return Types.ERROR; // 値の型の誤りは重ねて出さない
                }
                if (sym.iterationVariable) {
                    report(DiagCode.ASSIGN_TO_ITERATION_VARIABLE, id, id.name);
                    return Types.ERROR;
                }
                if (sym.readonlyField) {
                    report(DiagCode.ASSIGN_TO_READONLY, id, id.name);
                    return Types.ERROR;
                }
                if (!sym.initialized || sym.type == null) {
                    report(DiagCode.USE_BEFORE_DECLARATION, id, id.name);
                    return Types.ERROR;
                }
                if (sym.owner != fn) effect(id, DiagCode.OBSERVER_ASSIGN, id.name);
                if (sym.patternVariable) checkPatternVariableCapture(id, sym);
                types.put(id, sym.type);
                Type narrowed = narrow.get(sym);
                if (narrowed == UNASSIGNED) {
                    // = は値を入れるだけなので読めなくてよい。+= や ++ は今の値を読む
                    if (!(at instanceof Assign a && a.op.equals("=") || at instanceof OutArg)) report(DiagCode.UNASSIGNED, id, id.name);
                    return sym.type;
                }
                return narrowed != null ? narrowed : sym.type;
            }
            case Member m -> {
                Link obj = objectOf(m.object, false);
                Type owner = obj.own;
                rootEffect(m);
                Type t = switch (owner) {
                    case Type.Obj o -> {
                        if (memberType(owner, m.property) == Types.ERROR && !o.fields().containsKey(m.property.name)) yield Types.ERROR;
                        // record の項目は作るときだけ決まる（C# の位置指定の record の init）
                        report(DiagCode.RECORD_INIT_ONLY, m.property, show(o) + "." + m.property.name, show(o));
                        yield Types.ERROR;
                    }
                    case Type.Special s when s == Types.JSON || s == Types.ERROR -> s;
                    case Type st when Types.isStruct(st) -> {
                        if (memberType(owner, m.property) != Types.ERROR) report(DiagCode.TUPLE_READ_ONLY, m, text(m));
                        yield Types.ERROR;
                    }
                    default -> {
                        if (memberType(owner, m.property) != Types.ERROR) report(DiagCode.ASSIGN_TO_CONST, m, text(m));
                        yield Types.ERROR;
                    }
                };
                types.put(m, t);
                return t;
            }
            case Index i -> {
                Link obj = objectOf(i.object, false);
                rootEffect(i);
                if (i.index instanceof FromEnd || i.index instanceof RangeExpr) {
                    Type t = positionIndex(i, obj.own);
                    if (t != Types.ERROR && i.index instanceof RangeExpr) report(DiagCode.RANGE_ASSIGN, i, text(i));
                    else if (t != Types.ERROR && isString(obj.own)) report(DiagCode.STRING_READ_ONLY, i, text(i.object));
                    if (i.index instanceof RangeExpr || isString(obj.own)) t = Types.ERROR;
                    types.put(i, t);
                    return t;
                }
                Type idx = value(i.index, obj.own instanceof Type.MapOf m ? m.key() : null);
                Type t = switch (obj.own) {
                    case Type.Array arr -> {
                        checkIndex(i.index, idx);
                        yield arr.element();
                    }
                    case Type.ListOf l -> {
                        checkIndex(i.index, idx);
                        yield l.element();
                    }
                    case Type.MapOf m -> {
                        checkKey(i.index, idx, m);
                        yield m.value();
                    }
                    case Type.Special s when s == Types.JSON || s == Types.ERROR -> s;
                    case Type st when isString(st) -> {
                        report(DiagCode.STRING_READ_ONLY, i, text(i.object));
                        yield Types.ERROR;
                    }
                    default -> {
                        report(DiagCode.INDEX_TYPE, i.object, show(obj.own));
                        yield Types.ERROR;
                    }
                };
                types.put(i, t);
                return t;
            }
            default -> {
                check(target, null);
                return Types.ERROR; // 構文で診断済み
            }
        }
    }

    private void checkIndex(Expr index, Type t) {
        if (!Types.isAssignable(t, Types.INT)) {
            if (Types.nonNull(t) == Types.DOUBLE) report(DiagCode.NARROWING_CONVERSION, index);
            else report(DiagCode.TYPE_MISMATCH, index, show(t), "int");
        } else if (t == Types.JSON) {
            runtimeChecks.put(index, Types.INT);
        }
    }

    /** {@code Dictionary} の添字の鍵の型。 */
    private void checkKey(Expr index, Type t, Type.MapOf m) {
        if (!Types.isAssignable(t, m.key())) reportMismatch(index, t, m.key());
        else if (t == Types.JSON && m.key() != Types.JSON) runtimeChecks.put(index, m.key());
    }

    /** {@code a.b = …} の根の変数がこの関数の外のものなら副作用。 */
    private void rootEffect(Expr target) {
        Expr root = target;
        while (true) {
            if (root instanceof Member m) root = m.object;
            else if (root instanceof Index i) root = i.object;
            else break;
        }
        Symbol sym = root instanceof Ident id ? resolutions.get(id) : null;
        if (sym == null || sym.owner != fn) effect(target, DiagCode.OBSERVER_ASSIGN, text(target));
    }

    // ---- 項目・添字・呼び出し（?. の鎖） ----

    /** 鎖の手前の式。括弧のない鎖の続きなら、その項目の型と打ち切りの有無を受け継ぐ。 */
    private Link chainOf(Expr e) {
        if (!e.parenthesized) {
            if (e instanceof Member m) return memberLink(m);
            if (e instanceof Index i) return indexLink(i);
            if (e instanceof Call c) return callLink(c);
            // a?.B()!.C の ! は鎖を切らない（C# と同じ。a が null なら全体が null）
            if (e instanceof NotNull n && !n.operand.parenthesized
                    && (n.operand instanceof Member || n.operand instanceof Index || n.operand instanceof Call)) {
                Link inner = chainOf(n.operand);
                Link out = new Link(suppressed(n, inner.own, null), inner.shorted);
                types.put(n, out.value());
                return out;
            }
        }
        return new Link(value(e), false);
    }

    /** {@code a.b}・{@code a[i]}・{@code a(…)} の {@code a}: null の可能性を {@code ?.} で外すか、診断する。 */
    private Link objectOf(Expr object, boolean optional) {
        return objectOf(object, optional, null);
    }

    /** {@code member} は続く項目の名前（{@code a.b} の b。添字・呼び出しなら null）。 */
    private Link objectOf(Expr object, boolean optional, String member) {
        Ident savedAllowed = typeNameAllowed;
        String savedMember = typeNameMember;
        typeNameAllowed = object instanceof Ident id && !id.parenthesized ? id : null;
        typeNameMember = member;
        Link base;
        try {
            base = chainOf(object);
        } finally {
            typeNameAllowed = savedAllowed;
            typeNameMember = savedMember;
        }
        Type t = base.own;
        boolean shorted = base.shorted;
        if (Types.isNullable(t)) {
            if (optional) {
                shorted = true;
            } else {
                reportNullable(object, t);
            }
            t = Types.nonNull(t);
            if (t == Types.NEVER) t = Types.ERROR;
        }
        return new Link(t, shorted);
    }

    private Link memberLink(Member m) {
        Link obj = objectOf(m.object, m.optional, m.optional ? null : m.property.name);
        boolean onType = obj.own instanceof Type.TypeName || obj.own instanceof Type.Opaque o && o.isNamespace();
        if (m.optional && onType) report(DiagCode.TYPE_AS_VALUE, m.object, text(m.object)); // Console?.WriteLine(1)（C# の CS0119）
        Type t = memberType(obj.own, m.property);
        Link out = new Link(t, obj.shorted);
        types.put(m, out.value());
        return out;
    }

    private Type memberType(Type owner, Ident name) {
        if (name == probeTarget) probeResult = new Probe(true, callableMethods(owner), null, owner);
        String key = name.name;
        boolean invoked = name == calleeProperty;
        if (owner instanceof Type.TypeName tn && tn.type() instanceof Type.Library l) {
            Type t = libraryMemberType(l, name);
            if (invoked) calleeOwner = null; // 自分のメソッドの呼び出しと同じに扱う
            return t;
        }
        if (invoked) calleeOwner = owner;
        Type t = switch (owner) {
            case Type.Opaque o -> o.member(key);
            case Type.Obj o -> {
                Type.Field f = o.fields().get(key);
                RecordInfo info = records.get(o.name());
                Symbol sym = info == null ? null : info.scope.names.get(key);
                if (sym != null) resolutions.put(name, sym);
                if (f != null) yield f.type();
                if (sym != null) yield recordMethod(sym, name, invoked);
                yield StandardLibrary.member(o, key);
            }
            case Type.Special s when s == Types.JSON -> Types.JSON;
            case Type.Special s when s == Types.ERROR || s == Types.NEVER -> Types.ERROR;
            default -> invoked ? StandardLibrary.invokedMember(owner, key) : StandardLibrary.member(owner, key);
        };
        if (t == null) {
            report(DiagCode.UNKNOWN_PROPERTY, name, key, show(owner));
            return Types.ERROR;
        }
        if (t instanceof Type.Event) {
            report(DiagCode.EVENT_USAGE, name, key);
            return Types.ERROR;
        }
        if (!invoked && t instanceof Type.Overloads || !invoked && t instanceof Type.Function) {
            // 呼び方を名前で分ける LINQ の項目は、呼ばずに関数として渡せない（PC-6c）
            boolean list = owner instanceof Type.ListOf;
            boolean sequence = Types.elementOf(owner) != null;
            if (sequence && (StandardLibrary.AGGREGATES.contains(key) || StandardLibrary.OR_DEFAULTS.contains(key) || key.equals("Reverse") && !list)) {
                report(DiagCode.LINQ_METHOD_GROUP, name, key);
            }
        }
        // out・params の引数を持つ標準の関数は、Func・Action にできない（PC-6f）
        if (!invoked && t instanceof Type.Function f && (f.hasOut() || f.hasRest() && owner instanceof Type.Opaque o && o.isNamespace())) {
            report(DiagCode.NOT_A_METHOD_GROUP, name, show(owner) + "." + key);
            return Types.ERROR;
        }
        String restricted = StandardLibrary.valueTypeRestriction(owner, key);
        if (restricted != null) {
            Type of = owner instanceof Type.ListOf l ? l.element() : ((Type.MapOf) owner).value();
            report(DiagCode.DEFAULT_OF_VALUE_TYPE, name, key, show(of), restricted);
        }
        types.put(name, t);
        return t;
    }

    /** 補完に出す record のメソッド（この場所から呼べるものだけ。PC-6d）。 */
    private List<Probe.Visible> callableMethods(Type owner) {
        RecordInfo info = owner instanceof Type.Obj o && o.name() != null ? records.get(o.name()) : null;
        if (info == null) return List.of();
        List<Probe.Visible> out = new ArrayList<>();
        for (Symbol m : info.methods) {
            List<Mod> mods = ((FunctionDecl) m.declaration).modifiers;
            boolean open = Ast.has(mods, Modifier.PUBLIC) || Ast.has(mods, Modifier.INTERNAL);
            if (open || (fn != null && fn.record == info.decl)) out.add(new Probe.Visible(m.name, m.kind, m.type, false));
        }
        return out;
    }

    /** {@code w.Dist(…)} の Dist（record のメソッド。PC-6d）。C# と同じく、省けば private（record の中からだけ呼べる）。 */
    private Type recordMethod(Symbol sym, Ident at, boolean invoked) {
        FunctionDecl f = (FunctionDecl) sym.declaration;
        boolean inside = fn != null && fn.record == sym.record;
        if (!inside && !Ast.has(f.modifiers, Modifier.PUBLIC) && !Ast.has(f.modifiers, Modifier.INTERNAL)) {
            report(DiagCode.INACCESSIBLE_MEMBER, at, at.name, sym.record.name.name);
        }
        if (!invoked) report(DiagCode.RECORD_METHOD_GROUP, at, at.name);
        use(sym, at);
        return ensureFunction(sym);
    }

    private Link indexLink(Index i) {
        Link obj = objectOf(i.object, i.optional);
        Map<Symbol, Type> skipped = obj.shorted ? new HashMap<>(narrow) : null;
        if (i.index instanceof FromEnd || i.index instanceof RangeExpr) {
            Link out = new Link(positionIndex(i, obj.own), obj.shorted);
            if (skipped != null) narrow = merge(skipped, narrow);
            types.put(i, out.value());
            return out;
        }
        Type idx = value(i.index, obj.own instanceof Type.MapOf m ? m.key() : null);
        if (skipped != null) narrow = merge(skipped, narrow);
        Type t = switch (obj.own) {
            case Type.Array a -> {
                checkIndex(i.index, idx);
                yield a.element() == Types.NEVER ? Types.ERROR : a.element();
            }
            case Type.ListOf l -> {
                checkIndex(i.index, idx);
                yield l.element();
            }
            case Type.MapOf m -> {
                checkKey(i.index, idx, m);
                yield m.value();
            }
            case Type st when isString(st) -> {
                checkIndex(i.index, idx);
                yield Types.CHAR; // s[i]（PC-6h）
            }
            case Type.Special s when s == Types.JSON -> {
                if (idx == Types.CHAR || !Types.isAssignable(idx, Types.INT) && !Types.isAssignable(idx, Types.STRING)) {
                    report(DiagCode.TYPE_MISMATCH, i.index, show(idx), "int | string");
                }
                yield Types.JSON;
            }
            case Type.Special s when s == Types.ERROR -> Types.ERROR;
            default -> {
                report(DiagCode.INDEX_TYPE, i.object, show(obj.own));
                yield Types.ERROR;
            }
        };
        Link out = new Link(t, obj.shorted);
        types.put(i, out.value());
        return out;
    }

    private Link callLink(Call c) {
        callDepth++;
        try {
            return checkCall(c);
        } finally {
            callDepth--;
        }
    }

    /** 名前が指す自分のメソッド・ローカル関数の宣言（式のプロパティは、読んだ値を呼ぶので含めない）。違えば null。 */
    private FunctionDecl declaredFunction(Ident name) {
        Symbol s = name == null ? null : resolutions.get(name);
        return s != null && s.declaration instanceof FunctionDecl fd && !fd.property ? fd : null;
    }

    private Link checkCall(Call c) {
        Ident savedProperty = calleeProperty;
        Ident savedName = calleeName;
        calleeProperty = c.callee instanceof Member cm ? cm.property : null;
        calleeName = c.callee instanceof Ident ci ? ci : null;
        calleeOwner = null;
        Link callee;
        try {
            callee = objectOf(c.callee, c.optional);
        } finally {
            calleeProperty = savedProperty;
            calleeName = savedName;
        }
        Type owner = c.callee instanceof Member ? calleeOwner : null;
        Ident target = c.callee instanceof Ident id ? id : c.callee instanceof Member cm ? cm.property : null;
        if (declaredFunction(target) instanceof FunctionDecl fd) {
            for (Expr a : c.args) if (a instanceof NamedArg na) namedToParams.add(Map.entry(na.name, fd.params));
        }
        Type ct = callee.own;
        String name = text(c.callee);
        Type result;
        boolean observerCallee;
        Map<Symbol, Type> skipped = callee.shorted ? new HashMap<>(narrow) : null;
        // 型のない default を渡せるのは、呼び方が 1 つに決まる自分のメソッドとデリゲートだけ（標準のメソッドは C# の多重定義で曖昧になりうる。PC-6h）
        boolean own = declaredFunction(target) != null || ct instanceof Type.Function df && df.delegate() != null;
        if (!own) {
            for (Expr a : c.args) {
                DefaultExpr bare = bareDefault(Arguments.value(a));
                if (bare != null && rejectedDefaults.add(bare)) report(DiagCode.DEFAULT_NEEDS_TYPE, a);
            }
        }
        switch (ct) {
            case Type.Function f -> {
                lastCalled = null;
                result = callFunction(f, c.args, c, name);
                observerCallee = f.observer();
                if (owner != null) result = linqCall(c, (Member) c.callee, owner, lastCalled, result);
            }
            case Type.Overloads o -> {
                lastCalled = null;
                result = callOverloads(o, c, name);
                observerCallee = o.signatures().stream().allMatch(Type.Function::observer);
                if (owner != null) result = linqCall(c, (Member) c.callee, owner, lastCalled, result);
            }
            case Type.Special s when s == Types.ERROR -> {
                unknownCallee++;
                try {
                    for (Expr a : c.args) check(Arguments.value(a), null);
                } finally {
                    unknownCallee--;
                }
                result = Types.ERROR;
                observerCallee = true;
            }
            default -> {
                report(DiagCode.NOT_CALLABLE, c.callee, show(ct));
                for (Expr a : c.args) check(Arguments.value(a), null);
                result = Types.ERROR;
                observerCallee = true;
            }
        }
        if (owner instanceof Type.Coll coll && lastCalled != null && lastCalled.hasOut() && c.args.size() == 1
                && !Types.isNullable(coll.element()) && !Types.isValueType(coll.element())
                && Arguments.value(c.args.get(0)) instanceof OutArg out && outSymbol(out) instanceof Symbol s) {
            maybeNullOuts.put(c, s);
        }
        if (skipped != null) narrow = merge(skipped, narrow); // ?. で呼ばないことがある
        if (owner != null) checkFormatCall(c, owner, ((Member) c.callee).property.name);
        // 何でも受ける引数は、C# では型ごとの多重定義。null そのものでは曖昧になる（Console.WriteLine(null)。型のある変数の null は渡せる）
        if (lastCalled != null) {
            for (int i = 0; i < Math.min(c.args.size(), lastCalled.params().size()); i++) {
                Type.Param p = lastCalled.params().get(i);
                if (p.type() == Types.PRINTABLE && isNullLiteral(Arguments.value(c.args.get(i)))) report(DiagCode.NULL_ARGUMENT, c.args.get(i), name);
            }
        }
        if (!observerCallee) {
            effect(c, DiagCode.OBSERVER_CALL, name);
            if (actsOutside(c.callee, owner)) hostEffect(c, name);
        }
        invalidateVolatile();
        Link out = new Link(result, callee.shorted);
        types.put(c, out.value());
        return out;
    }

    /** {@code null} か {@code null!}。 */
    private static boolean isNullLiteral(Expr e) {
        while (e instanceof NotNull n) e = n.operand;
        return e instanceof NullLit;
    }

    /** 書式を文字のまま渡した {@code x.ToString("F1")} の書式と、{@code string.Format} に渡せない値を確かめる（PC-6f）。 */
    private void checkFormatCall(Call c, Type owner, String name) {
        if ((owner == Types.INT || owner == Types.DOUBLE) && name.equals("ToString") && c.args.size() == 1
                && Arguments.value(c.args.get(0)) instanceof StringLit s && !s.value.isEmpty()) {
            checkFormat(s.value, s.span(), owner);
        }
        if (owner instanceof Type.Opaque o && o.isNamespace() && o.name().equals("string") && name.equals("Format")) {
            for (int i = 1; i < c.args.size(); i++) {
                Expr v = Arguments.value(c.args.get(i));
                Type t = types.get(v);
                // null 1 つと dynamic は、C# では値の配列そのものとして渡る（null なら ArgumentNullException）
                if (t == Types.JSON || isNullLiteral(v) && c.args.size() == 2) report(DiagCode.FORMAT_ARGUMENT, c.args.get(i), show(t));
            }
        }
    }

    /**
     * {@code out} の引数（PC-6f）。変数の型は引数の型と同じでなければならない（C# と同じ。int の結果を double の変数では受けられない）。
     * 変数に値が入るのは呼び出しの後なので、それは {@code after} に入れて返す。{@code type} が null なら渡し先がない（誤りは診断済み）。
     */
    private Type outArgument(OutArg o, Type type, List<Runnable> after) {
        Type result = type == null ? Types.ERROR : type;
        types.put(o, result);
        switch (o.target) {
            case DeclExpr d -> {
                Type declared = result;
                if (d.type != null) {
                    declared = resolver.resolve(d.type);
                    types.put(d.type, declared);
                    if (type != null && declared != Types.ERROR && !declared.equals(type)) report(DiagCode.TYPE_MISMATCH, d.type, show(type), show(declared));
                }
                types.put(d, declared);
                types.put(d.name, declared);
                Symbol sym = d.isDiscard() ? null : resolutions.get(d.name);
                if (sym != null) {
                    sym.type = declared;
                    after.add(() -> {
                        sym.initialized = true;
                        narrow.remove(sym);
                    });
                }
            }
            case Ident id when isDiscard(id) -> types.put(id, result);
            case Ident id when !id.parenthesized -> {
                Type t = assignTarget(id, o);
                Symbol sym = resolutions.get(id);
                if (t == Types.ERROR || sym == null) break;
                if (type != null && !sym.type.equals(type)) report(DiagCode.TYPE_MISMATCH, id, show(type), show(sym.type));
                after.add(() -> narrowOnAssign(sym, result));
            }
            default -> {
                if (type != null) report(DiagCode.OUT_TARGET, o.target, text(o.target));
                check(o.target, null);
            }
        }
        if (type == null) after.forEach(Runnable::run); // 続きの誤りを出さない
        return result;
    }

    /** {@code f(total: 1)} の {@code total} を、関数 {@code f} の引数 {@code total} の宣言へ結ぶ（引数の記号は本体の検査で作るので最後に）。 */
    private void linkNamedArguments() {
        for (Map.Entry<Ident, List<Param>> e : namedToParams) {
            for (Param p : e.getValue()) {
                if (!p.name.name.equals(e.getKey().name)) continue;
                Symbol param = resolutions.get(p.name);
                if (param != null) resolutions.put(e.getKey(), param);
            }
        }
    }

    /** {@code out} の変数の記号（捨てるなら null）。 */
    private Symbol outSymbol(OutArg o) {
        return switch (o.target) {
            case DeclExpr d when !d.isDiscard() -> resolutions.get(d.name);
            case Ident id -> resolutions.get(id);
            default -> null;
        };
    }

    private static String countText(int required, int max) {
        if (max == Integer.MAX_VALUE) return required + "+";
        return required == max ? String.valueOf(required) : required + "–" + max;
    }

    /**
     * 引数を検査して戻り値の型を返す。型引数は引数から決める。名前付き引数は宣言の名前で渡し先を決める（PC-3。{@link Arguments}）。
     * {@code name} は診断に出す関数の名前。
     */
    private Type callFunction(Type.Function f, List<Expr> args, Node at, String name) {
        Arguments.Result bound = Arguments.bind(f, args);
        reportBinding(bound, f, args, at, name);
        for (Expr a : args) if (a instanceof NamedArg na) types.put(na.name, Types.VOID);
        if (!f.typeParams().isEmpty()) {
            Type r = callGeneric(f, args, bound);
            lastCalled = f;
            return r;
        }
        List<Runnable> after = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            int slot = bound.slots()[i];
            Type p = Arguments.paramType(f, slot);
            Expr v = Arguments.value(args.get(i));
            boolean out = slot >= 0 && slot < f.params().size() && f.params().get(slot).out();
            Type t;
            if (out && v instanceof OutArg o) {
                t = outArgument(o, p, after);
            } else if (out) {
                report(DiagCode.OUT_REQUIRED, v, f.params().get(slot).name());
                t = check(v, null);
            } else {
                t = p == null || v instanceof OutArg ? check(v, null) : checkAssignable(v, p);
            }
            if (args.get(i) instanceof NamedArg na) types.put(na, t);
        }
        after.forEach(Runnable::run);
        lastCalled = f;
        return f.result();
    }

    /** 割り当ての誤りを診断する。位置の引数だけなら従来どおり数で示す。 */
    private void reportBinding(Arguments.Result bound, Type.Function f, List<Expr> args, Node at, String name) {
        // 名前の書き間違い（unknown_parameter）があれば、それで足りない引数（missing_argument）は重ねて出さない
        boolean misnamed = bound.issues().stream().anyMatch(i -> i.problem() == Arguments.Problem.UNKNOWN);
        for (Arguments.Issue issue : bound.issues()) {
            if (misnamed && issue.problem() == Arguments.Problem.MISSING) continue;
            switch (issue.problem()) {
                case ORDER -> report(DiagCode.NAMED_ARGUMENT_ORDER, issue.at());
                case UNKNOWN -> report(DiagCode.UNKNOWN_PARAMETER, issue.at(), issue.name(), name);
                case DUPLICATE -> report(DiagCode.DUPLICATE_ARGUMENT, issue.at(), issue.name());
                case MISSING -> report(DiagCode.MISSING_ARGUMENT, at, issue.name(), name);
                case COUNT -> report(DiagCode.ARGUMENT_COUNT, at, countText(f.requiredCount(), f.hasRest() ? Integer.MAX_VALUE : f.params().size()), args.size());
            }
        }
    }

    private Type callGeneric(Type.Function f, List<Expr> args, Arguments.Result bound) {
        Map<Type.TypeVar, Type> bindings = new LinkedHashMap<>();
        Type[] argTypes = new Type[args.size()];
        // ラムダでない引数から先に型引数を決める
        for (int i = 0; i < args.size(); i++) {
            Expr v = Arguments.value(args.get(i));
            if (v instanceof Lambda) continue;
            Type p = Arguments.paramType(f, bound.slots()[i]);
            argTypes[i] = check(v, p == null || Types.containsTypeVar(p) ? null : p);
            if (p != null) Types.unify(p, argTypes[i], bindings);
        }
        for (int i = 0; i < args.size(); i++) {
            if (!(Arguments.value(args.get(i)) instanceof Lambda fe)) continue;
            Type p = Arguments.paramType(f, bound.slots()[i]);
            Type ctx = p == null ? null : Types.substitute(p, bindings);
            argTypes[i] = check(fe, ctx);
            if (p != null) Types.unify(p, argTypes[i], bindings);
            Type expected = p == null ? null : Types.substitute(p, bindings);
            if (expected != null && !Types.containsTypeVar(expected) && !Types.isAssignable(argTypes[i], expected)) {
                reportMismatch(fe, argTypes[i], expected);
            }
        }
        // ラムダでない引数を、決まった型引数で確かめる
        for (int i = 0; i < args.size(); i++) {
            Type p = Arguments.paramType(f, bound.slots()[i]);
            Expr v = Arguments.value(args.get(i));
            if (args.get(i) instanceof NamedArg na) types.put(na, argTypes[i]);
            if (p == null || v instanceof Lambda) continue;
            Type expected = Types.substitute(p, bindings);
            if (!Types.containsTypeVar(expected) && !Types.isAssignable(argTypes[i], expected)) {
                reportMismatch(v, argTypes[i], expected);
            }
        }
        Type result = Types.substitute(f.result(), bindings);
        return Types.containsTypeVar(result) ? Types.ERROR : result;
    }

    private Type callOverloads(Type.Overloads o, Call c, String name) {
        List<Type.Function> fits = new ArrayList<>();
        for (Type.Function s : o.signatures()) {
            if (Arguments.bind(s, c.args).ok()) fits.add(s);
        }
        if (fits.isEmpty()) {
            report(DiagCode.NO_MATCHING_OVERLOAD, c, name);
            for (Expr a : c.args) check(Arguments.value(a), null);
            return Types.ERROR;
        }
        if (fits.size() > 1) {
            // xs.Min(x => 文字) は、int の呼び方ではなく総称の呼び方で char になる（C# の多重定義の選び方。PC-6h）
            Type.Function last = fits.get(fits.size() - 1);
            if (calledAggregate(c) && !last.typeParams().isEmpty() && quietlyAccepts(last, c.args)
                    && lambdaResult(c.args.get(0)) instanceof Type r && Types.nonNull(r) == Types.CHAR) {
                return callFunction(last, c.args, c, name);
            }
            for (Type.Function s : fits) {
                if (quietlyAccepts(s, c.args)) return callFunction(s, c.args, c, name);
            }
            report(DiagCode.NO_MATCHING_OVERLOAD, c, name);
            for (Expr a : c.args) check(Arguments.value(a), null);
            return Types.ERROR;
        }
        return callFunction(fits.get(0), c.args, c, name);
    }

    private static boolean calledAggregate(Call c) {
        return c.args.size() == 1 && c.callee instanceof Member m && (m.property.name.equals("Min") || m.property.name.equals("Max"));
    }

    // ---- LINQ（PC-6c） ----

    /**
     * 配列・List・並びの LINQ の呼び出しを確かめ、実行器へ渡す名前を決める（多重定義を名前で分ける。{@link CheckResult#methodNames}）。
     * 大小を比べられない型の OrderBy・Min・Max、鍵にできない型の ToDictionary、値の型の {@code FirstOrDefault()} などを拒む。
     */
    private Type linqCall(Call c, Member m, Type owner, Type.Function chosen, Type result) {
        Type recv = Types.nonNull(owner);
        if (Types.elementOf(recv) == null || chosen == null) return result;
        String name = m.property.name;
        Type element = Types.elementOf(recv);
        if (element == null) return result;
        int argc = c.args.size();
        switch (name) {
            case "Reverse" -> {
                // List<T>.Reverse() は List を逆にする（void）。配列・並びは LINQ の Reverse（新しい並び）
                if (!(recv instanceof Type.ListOf)) methodNames.put(c, "$Reverse");
            }
            case "FirstOrDefault", "LastOrDefault", "SingleOrDefault" -> {
                boolean withDefault = chosen.params().stream().anyMatch(p -> p.name().equals("defaultValue"));
                if (withDefault) {
                    methodNames.put(c, name + "$d");
                } else if (Types.isValueType(element)) {
                    report(DiagCode.DEFAULT_OF_VALUE_TYPE, m.property, name, show(element), name + "(" + (argc == 0 ? "" : "predicate, ") + "defaultValue)");
                }
            }
            case "OrderBy", "OrderByDescending", "ThenBy", "ThenByDescending" -> {
                if (argc == 1) requireComparable(lambdaResult(c.args.get(0)), c.args.get(0), name);
            }
            case "Min", "Max", "Sum", "Average" -> {
                Type value;
                if (argc == 0) {
                    value = element;
                } else {
                    value = lambdaResult(c.args.get(0));
                    // 選ぶ関数の int・double・int?・double? の呼び方を選んだなら、その型
                    if (chosen.params().size() == 1 && chosen.params().get(0).type() instanceof Type.Function sel
                            && StandardLibrary.numericName(sel.result()) != null) {
                        value = sel.result();
                    }
                }
                String numeric = value == null ? null : StandardLibrary.numericName(value);
                String category;
                if (numeric != null) {
                    category = numeric;
                } else {
                    if (value != null && value != Types.ERROR) requireComparable(value, argc == 0 ? m.property : c.args.get(0), name);
                    // 総称の Min・Max: 値の型（bool・enum）は T、ほかは T?（空なら null）
                    boolean valueType = value != null && Types.isValueType(value);
                    category = valueType ? "val" : "ref";
                    if (value != null && value != Types.ERROR) result = valueType ? value : Types.nullable(Types.widen(value));
                }
                methodNames.put(c, name + "$" + category);
            }
            case "ToDictionary" -> {
                if (Types.nonNull(result) instanceof Type.MapOf map && !Types.isDictionaryKey(map.key())) {
                    report(DiagCode.DICTIONARY_KEY, c.args.get(0), show(map.key()));
                }
            }
            default -> {
            }
        }
        return result;
    }

    /** ラムダ・メソッドの結果の型（分からなければ null）。 */
    private Type lambdaResult(Expr arg) {
        Type t = types.get(Arguments.value(arg));
        return t instanceof Type.Function f ? f.result() : null;
    }

    /** OrderBy・Min・Max が比べる型（int・double・string・bool・enum と、その T?。C# の Comparer で比べられて結果が同じもの）。 */
    private void requireComparable(Type t, Node at, String name) {
        if (t == null || t == Types.ERROR) return;
        Type n = Types.widen(Types.nonNull(t));
        if (!isOrdered(n)) report(DiagCode.NOT_COMPARABLE, at, show(t), name);
    }

    /** 大小を比べられる型か（タプルは要素を前から順に比べる。要素の null は最も小さい。PC-6e）。 */
    private static boolean isOrdered(Type t) {
        if (t instanceof Type.Tuple x) return x.elements().stream().allMatch(e -> isOrdered(Types.nonNull(e)));
        return t == Types.INT || t == Types.DOUBLE || t == Types.STRING || t == Types.BOOL || t == Types.CHAR
                || t instanceof Type.EnumType;
    }

    /** 診断を出さずに、引数がこの呼び方に合うか試す（宣言の順に試し、最初に合ったものを使う）。 */
    private boolean quietlyAccepts(Type.Function s, List<Expr> args) {
        int before = suppressedErrors;
        Map<Symbol, Type> savedNarrow = new HashMap<>(narrow);
        boolean savedEffects = fn.effects;
        Arguments.Result bound = Arguments.bind(s, args);
        quiet++;
        int errors = 0;
        try {
            if (!s.typeParams().isEmpty()) {
                // 総称の呼び方: 型引数を引数から決めて確かめる（callGeneric と同じ順。ラムダは後）
                Map<Type.TypeVar, Type> bindings = new LinkedHashMap<>();
                for (int pass = 0; pass < 2; pass++) {
                    for (int i = 0; i < args.size(); i++) {
                        Expr v = Arguments.value(args.get(i));
                        if ((v instanceof Lambda) != (pass == 1)) continue;
                        Type p = Arguments.paramType(s, bound.slots()[i]);
                        if (p == null) continue;
                        Type ctx = Types.substitute(p, bindings);
                        Type t = check(v, Types.containsTypeVar(ctx) && !(v instanceof Lambda) ? null : ctx);
                        Types.unify(p, t, bindings);
                        Type expected = Types.substitute(p, bindings);
                        if (!Types.containsTypeVar(expected) && !Types.isAssignable(t, expected)) errors++;
                    }
                }
                if (Types.containsTypeVar(Types.substitute(s.result(), bindings))) errors++;
            } else {
                for (int i = 0; i < args.size(); i++) {
                    Type p = Arguments.paramType(s, bound.slots()[i]);
                    if (p == null) continue;
                    Type t = check(Arguments.value(args.get(i)), p);
                    if (!Types.isAssignable(t, p)) errors++;
                }
            }
        } finally {
            quiet--;
            narrow = savedNarrow;
            fn.effects = savedEffects;
        }
        return errors == 0 && suppressedErrors == before;
    }

    // ---- 値の組み立て ----

    private static Type.Function functionTarget(Type expected) {
        if (expected instanceof Type.Function f) return f;
        if (expected instanceof Type.Union u) {
            for (Type m : u.members()) if (m instanceof Type.Function f) return f;
        }
        return null;
    }

    /** コレクション式の渡し先（{@code T[]}・{@code List<T>}・{@code HashSet<T>}・{@code IEnumerable<T>}。null になりうる型ならその中身）。 */
    private static Type collectionTarget(Type expected) {
        if (expected instanceof Type.Array || expected instanceof Type.ListOf || expected instanceof Type.Seq
                || expected instanceof Type.Coll c && c.kind() == Type.Coll.Kind.SET) {
            return expected;
        }
        if (expected instanceof Type.Union u) {
            for (Type m : u.members()) if (collectionTarget(m) != null) return m;
        }
        return null;
    }

    /**
     * コレクション式 {@code [ … ]}（C# 12）。C# と同じく型は渡し先から決まる（{@code var xs = [1, 2]} は誤り）。
     * {@code IEnumerable<T>} に渡すと配列を作る。dynamic にも渡せない（C# でもコレクション式は dynamic にならない）。
     */
    private Type checkArray(ArrayLit a, Type expected) {
        Type target = collectionTarget(expected);
        Type element = target == null ? null : Types.elementOf(target);
        if (element != null && !Types.containsTypeVar(element)) {
            for (Expr e : a.elements) checkAssignable(e, element);
            return target instanceof Type.Seq ? new Type.Array(element) : target;
        }
        if (expected != Types.ERROR) report(DiagCode.COLLECTION_TARGET, a);
        for (Expr e : a.elements) check(e, null);
        return Types.ERROR;
    }

    private Type checkNew(New n, Type expected) {
        if (n.callee == null) {
            // new()（型は渡し先から決める）
            Type target = expected != null && newable(Types.nonNull(expected)) ? Types.nonNull(expected) : null;
            if (expected != null && Exceptions.isException(Types.nonNull(expected))) return newException((Type.Opaque) Types.nonNull(expected), n);
            // Waypoint w = new(1, 2);（PC-6d）
            if (expected != null && Types.nonNull(expected) instanceof Type.Obj record && record.name() != null) return construct(record, n);
            if (n.args.size() == 1 && source(target) != null) {
                checkAssignable(n.args.get(0), source(target));
                return target;
            }
            checkNoArgs(n);
            if (target != null) return target;
            if (expected == null || expected == Types.ERROR) {
                if (expected == null) report(DiagCode.ANNOTATION_REQUIRED, n, "new()");
                return Types.ERROR;
            }
            report(DiagCode.NOT_CONSTRUCTIBLE, n, show(expected));
            return Types.ERROR;
        }
        if (n.callee.name.indexOf('.') > 0) {
            // new Storage.Point(1, 2)（PC-7）
            Type t = qualifiedType(n.callee.name, n.callee);
            if (t == null) report(DiagCode.UNSUPPORTED_TYPE_SYNTAX, n.callee, n.callee.name);
            else if (t != Types.ERROR && !(t instanceof Type.Obj && n.typeArgs.isEmpty())) report(DiagCode.NOT_CONSTRUCTIBLE, n.callee, n.callee.name);
            if (!(t instanceof Type.Obj record) || !n.typeArgs.isEmpty()) {
                for (Expr a : n.args) check(Arguments.value(a), null);
                return Types.ERROR;
            }
            types.put(n.callee, record);
            if (records.get(record.name()) instanceof RecordInfo info) resolutions.put(n.callee, resolutions.get(info.decl.name));
            return construct(record, n);
        }
        if (n.callee.name.equals("StringBuilder") && n.typeArgs.isEmpty()) {
            // new StringBuilder()・new StringBuilder("最初の文字列")（C# の容量の引数は使えない。PC-6h）
            Type t = resolver.resolve(new NamedType(n.callee.span(), n.callee.name, List.of()));
            types.put(n.callee, t);
            if (n.args.size() == 1) checkAssignable(n.args.get(0), Types.nullable(Types.STRING));
            else checkNoArgs(n);
            return t;
        }
        Type.Coll.Kind kind = Type.Coll.Kind.of(n.callee.name);
        if (n.callee.name.equals("List") || kind != null) {
            if (n.typeArgs.size() != 1) {
                report(DiagCode.TYPE_ARGUMENT_COUNT, n, n.callee.name, 1);
                for (Expr a : n.args) check(a, null);
                return Types.ERROR;
            }
            Type e = resolver.resolve(n.typeArgs.get(0));
            types.put(n.typeArgs.get(0), e);
            if (kind == Type.Coll.Kind.SET && e != Types.ERROR && !Types.isDictionaryKey(e)) {
                report(DiagCode.SET_ELEMENT, n.typeArgs.get(0), show(e));
                e = Types.ERROR;
            }
            if (e == Types.ERROR) {
                for (Expr a : n.args) check(a, null);
                return Types.ERROR;
            }
            // new List<T>(xs) は xs の写し（C# の容量の引数 new List<T>(n) は使えない）
            if (n.args.size() == 1) checkAssignable(n.args.get(0), new Type.Seq(e));
            else checkNoArgs(n);
            return kind == null ? new Type.ListOf(e) : new Type.Coll(kind, e);
        }
        if (n.typeArgs.isEmpty() && namedTypes.get(n.callee.name) instanceof Type.Obj record) {
            // new Pos(1, 2, 3)・new Pos(X: 1, Y: 2, Z: 3)（値の型。C# の位置指定のレコード。PC-3）・プログラムの record（PC-6d）
            types.put(n.callee, record);
            if (records.get(record.name()) instanceof RecordInfo info) resolutions.put(n.callee, resolutions.get(info.decl.name));
            return construct(record, n);
        }
        if (n.typeArgs.isEmpty() && Exceptions.isException(namedTypes.get(n.callee.name))) {
            return newException((Type.Opaque) namedTypes.get(n.callee.name), n);
        }
        if (!n.callee.name.equals("Dictionary")) {
            for (Expr a : n.args) check(Arguments.value(a), null);
            report(DiagCode.NOT_CONSTRUCTIBLE, n.callee, n.callee.name);
            return Types.ERROR;
        }
        checkNoArgs(n);
        if (n.typeArgs.size() == 2) {
            Type k = resolver.resolve(n.typeArgs.get(0));
            Type v = resolver.resolve(n.typeArgs.get(1));
            types.put(n.typeArgs.get(0), k);
            types.put(n.typeArgs.get(1), v);
            if (!Types.isDictionaryKey(k)) {
                report(DiagCode.DICTIONARY_KEY, n.typeArgs.get(0), show(k));
                return Types.ERROR;
            }
            return k == Types.ERROR || v == Types.ERROR ? Types.ERROR : new Type.MapOf(k, v);
        }
        report(DiagCode.TYPE_ARGUMENT_COUNT, n, "Dictionary", 2);
        return Types.ERROR;
    }

    /** 渡し先の型から {@code new()} で作れる、標準の入れ物の型か。 */
    private static boolean newable(Type t) {
        return t instanceof Type.MapOf || t instanceof Type.ListOf || t instanceof Type.Coll || t == Types.BUILDER;
    }

    /** {@code new List<T>(xs)} の {@code xs} の型（引数を取れない型なら null）。 */
    private static Type source(Type target) {
        if (target instanceof Type.ListOf || target instanceof Type.Coll) return new Type.Seq(Types.elementOf(target));
        return target == Types.BUILDER ? Types.nullable(Types.STRING) : null;
    }

    // ---- default・nameof・!・位置の添字（PC-6h） ----

    /** 型のない {@code default}（{@code default!} を含む）なら、その式。 */
    private static DefaultExpr bareDefault(Expr e) {
        while (e instanceof NotNull n) e = n.operand;
        return e instanceof DefaultExpr d && d.type == null ? d : null;
    }

    /**
     * {@code default(T)}・{@code default}。型のない形は、渡す先の型がそのまま決まる所（代入・宣言・return・自分のメソッドの引数）にだけ書ける。
     * C# は {@code ?:}・{@code ??}・{@code switch} の中でも書けるが、型がほかの項で決まって分かりにくい（{@code int? x = b ? default : 1;} は 0）
     * ので、型を書かせる。
     */
    private Type checkDefault(DefaultExpr d, Type expected) { // rejectedDefaults は、呼び出しですでに診断したもの
        Type t;
        if (d.type != null) {
            t = resolver.resolve(d.type);
            types.put(d.type, t);
        } else {
            if (rejectedDefaults.contains(d)) return Types.ERROR;
            t = expected;
            if (t != Types.ERROR && (d != targetedDefault || t == null || t == Types.VOID || t == Types.PRINTABLE || Types.containsTypeVar(t))) {
                report(DiagCode.DEFAULT_NEEDS_TYPE, d);
                return Types.ERROR;
            }
        }
        if (t == Types.ERROR || Types.isNullable(t)) return t;
        if (t == Types.JSON) return Types.NULL;
        if (!Types.isValueType(t)) return Types.nullable(t); // default(string) は null
        if (hasDefault(t)) return t;
        report(DiagCode.DEFAULT_UNAVAILABLE, d, show(t));
        return Types.ERROR;
    }

    /**
     * {@code x!} の型: 参照型なら null を除いた型。{@code int?} などの値の型は変わらない（C# の {@code Nullable<T>} のまま）。
     * {@code null!} は渡す先の型になる（渡す先がなければ、どの型にもなれる {@code NEVER}）。
     */
    private Type suppressed(NotNull n, Type t, Type expected) {
        if (t == Types.NULL) {
            Symbol sym = subjectSymbol(n.operand);
            if (sym != null && sym.type != null) {
                t = sym.type; // null を入れた変数も宣言の型の値
            } else {
                if (expected == null || expected == Types.VOID || expected == Types.PRINTABLE || Types.containsTypeVar(expected)) return Types.NEVER;
                if (Types.isValueType(Types.nonNull(expected))) {
                    if (!Types.isNullable(expected)) {
                        report(DiagCode.TYPE_MISMATCH, n, "null", show(expected));
                        return Types.ERROR;
                    }
                    return expected;
                }
                return Types.nonNull(expected);
            }
        }
        if (t instanceof Type.Overloads || t instanceof Type.Function f && f.delegate() == null) {
            report(DiagCode.SUPPRESS_OPERAND, n, text(n.operand));
            return Types.ERROR;
        }
        return Types.isValueType(Types.nonNull(t)) ? t : Types.nonNull(t);
    }

    /** {@code xs[^1]}・{@code xs[1..3]} の結果の型（配列・List・文字列だけ。範囲は同じ種類の写し）。 */
    private Type positionIndex(Index i, Type owner) {
        Type element = switch (owner) {
            case Type.Array a -> a.element() == Types.NEVER ? Types.ERROR : a.element();
            case Type.ListOf l -> l.element();
            case Type st when isString(st) -> Types.CHAR;
            default -> null;
        };
        if (i.index instanceof RangeExpr r) {
            if (r.start != null) checkPosition(r.start);
            if (r.end != null) checkPosition(r.end);
        } else {
            checkPosition(i.index);
        }
        types.put(i.index, Types.INT);
        if (element == null) {
            if (owner != Types.ERROR) report(DiagCode.INDEX_RANGE_TYPE, i.object, show(owner));
            return Types.ERROR;
        }
        return i.index instanceof RangeExpr ? Types.widen(owner) : element;
    }

    private void checkPosition(Expr e) {
        Expr at = e instanceof FromEnd f ? f.operand : e;
        checkIndex(at, value(at));
        types.put(e, Types.INT);
    }

    /** {@code nameof(x)}: 名前があることだけを確かめる（値は読まないので、絞り込み・代入の有無・static かどうかは問わない。C# と同じ）。 */
    private Type checkNameOf(NameOf n) {
        nameOwner(n.target);
        return new Type.StringLiteral(n.name());
    }

    /** {@code nameof} の中の名前の型（項目を調べるため）。見つからなければ診断して {@code ERROR}。 */
    private Type nameOwner(Expr e) {
        if (e instanceof Ident id) {
            if (id == probeTarget) captureProbe(null);
            Symbol sym = lookup(id);
            if (sym == null) {
                Type named = namedTypes.get(id.name);
                if (named == null) reportUndeclared(id, false);
                return named == null ? Types.ERROR : named;
            }
            resolutions.put(id, sym);
            if (sym.kind != Symbol.Kind.FUNCTION && (!sym.initialized || sym.type == null) && !sym.patternVariable) {
                report(DiagCode.USE_BEFORE_DECLARATION, id, id.name);
                return Types.ERROR;
            }
            if (id.viaThis) checkMemberAccess(id, sym); // this を使える所か（nameof でも C# は誤り）
            if (sym.type == null) return Types.ERROR;
            types.put(id, sym.valueType());
            return sym.valueType();
        }
        if (e instanceof Ast.ThisExpr) return check(e, null);
        if (!(e instanceof Member m)) return Types.ERROR; // 構文で診断済み
        Type owner = nameOwner(m.object);
        if (owner instanceof Type.TypeName tn && tn.type() instanceof Type.Library l) {
            Symbol sym = resolveLibraryMember(l, m.property);
            return sym == null || sym.type == null ? Types.ERROR : sym.valueType();
        }
        if (owner instanceof Type.TypeName tn) {
            if (tn.enumType() != null && tn.enumType().members().containsKey(m.property.name)) return tn.type();
            owner = tn.type();
        }
        if (owner instanceof Type.Opaque o && o.isNamespace()) {
            Type t = o.member(m.property.name);
            if (m.property == probeTarget) probeResult = new Probe(true, List.of(), null, o);
            if (t != null) return t;
            owner = switch (o.name()) { // nameof(string.Length)
                case "string" -> Types.STRING;
                case "int" -> Types.INT;
                case "double" -> Types.DOUBLE;
                case "char" -> Types.CHAR;
                default -> o;
            };
        }
        owner = Types.nonNull(owner);
        String key = m.property.name;
        if (m.property == probeTarget) probeResult = new Probe(true, callableMethods(owner), null, owner);
        if (owner == Types.ERROR) return Types.ERROR;
        Type t = switch (owner) {
            case Type.Opaque o -> o.member(key);
            case Type.Obj o when o.fields().containsKey(key) || records.get(o.name()) instanceof RecordInfo info && info.scope.names.containsKey(key) -> {
                if (records.get(o.name()) instanceof RecordInfo info && info.scope.names.get(key) instanceof Symbol sym) resolutions.put(m.property, sym);
                yield o.fields().containsKey(key) ? o.fields().get(key).type() : Types.ERROR;
            }
            default -> StandardLibrary.declares(owner, key) ? StandardLibrary.member(owner, key) : null;
        };
        if (t == null) report(DiagCode.UNKNOWN_PROPERTY, m.property, key, show(owner));
        return t == null ? Types.ERROR : t;
    }

    private Type construct(Type.Obj record, New n) {
        callFunction(recordConstructor(record), n.args, n, record.name());
        RecordInfo info = records.get(record.name());
        if (info != null) {
            for (Expr a : n.args) if (a instanceof NamedArg na) namedToParams.add(Map.entry(na.name, info.decl.params));
        }
        return record;
    }

    /** 値の型（レコード）を作る関数の形。項目を宣言の順に引数にする（既定値のある項目だけ省ける。C# の位置指定のレコードと同じ）。 */
    public static Type.Function recordConstructor(Type.Obj record) {
        List<Type.Param> params = new ArrayList<>();
        for (Map.Entry<String, Type.Field> e : record.fields().entrySet()) {
            params.add(new Type.Param(e.getKey(), e.getValue().type(), record.hasDefault(e.getKey()), false));
        }
        return new Type.Function(List.of(), params, record, false);
    }

    private void checkNoArgs(New n) {
        if (!n.args.isEmpty()) {
            report(DiagCode.ARGUMENT_COUNT, n, "0", n.args.size());
            for (Expr a : n.args) check(a, null);
        }
    }
}
