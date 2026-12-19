package com.nishiyu.lunex.script.lang.check;

import com.nishiyu.lunex.script.lang.DiagCode;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Ast.*;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;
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
            "System", "System.Collections.Generic", "System.Linq", "System.Threading.Tasks", "Lunex");

    private static final Set<Modifier> METHOD_MODIFIERS = java.util.EnumSet.of(
            Modifier.PUBLIC, Modifier.PROTECTED, Modifier.INTERNAL, Modifier.PRIVATE, Modifier.STATIC, Modifier.OVERRIDE);
    private static final Set<Modifier> FIELD_MODIFIERS = java.util.EnumSet.of(
            Modifier.PUBLIC, Modifier.PROTECTED, Modifier.INTERNAL, Modifier.PRIVATE, Modifier.READONLY);
    private static final Set<Modifier> CONST_MODIFIERS = java.util.EnumSet.of(
            Modifier.PUBLIC, Modifier.PROTECTED, Modifier.INTERNAL, Modifier.PRIVATE);
    private static final Set<Modifier> CLASS_MODIFIERS = java.util.EnumSet.of(Modifier.PUBLIC, Modifier.INTERNAL);
    private static final Set<Modifier> TYPE_MODIFIERS = java.util.EnumSet.of(
            Modifier.PUBLIC, Modifier.PROTECTED, Modifier.INTERNAL, Modifier.PRIVATE);
    /** 型の名前として書ける組み込みの名前（自分の型の名前に使えない。PC-6a）。 */
    private static final Set<String> BUILTIN_TYPE_NAMES = Set.of("Task", "Func", "Action", "Predicate", "Converter", "List",
            "Dictionary", "IEnumerable", "Program");

    /** 誤りの呼び先の引数を検査している深さ（型のないラムダの引数を続きの誤りにしない）。 */
    private int unknownCallee;

    private final Source source;
    private final Declarations decls;
    /** 型の名前（宣言の型と、プログラムのクラスの中で宣言した enum。PC-6a）。 */
    private final Map<String, Type> namedTypes;
    private TypeResolver resolver;
    /** プログラムで宣言した enum と、その見える範囲（{@link #checkAccessibility}）。 */
    private final Map<Type.EnumType, List<Mod>> userEnums = new LinkedHashMap<>();
    /** プログラムのクラスの修飾子（クラスがなければ空）。 */
    private List<Mod> classModifiers = List.of();
    /** 項目を読むために書いた型の名前（{@code State.Idle} の {@code State}。ここ以外で型の名前を値にすると誤り）。 */
    private Ident typeNameAllowed;
    private final List<Diagnostic> diags = new ArrayList<>();
    private final Map<Node, Type> types = new IdentityHashMap<>();
    private final Map<Ident, Symbol> resolutions = new IdentityHashMap<>();
    private final Map<Expr, Type> runtimeChecks = new IdentityHashMap<>();

    private Scope scope;
    private FnCtx fn;
    /** フィールドの初期値を検査している深さと、その文脈（初期値の中で直接の呼び出しを禁じる）。 */
    private int fieldInit;
    private FnCtx fieldInitFn;
    private Map<Symbol, Type> narrow = new HashMap<>();
    /** 呼び方の候補を試す間は診断を出さない。 */
    private int quiet;
    /** 黙っている間に出るはずだった誤りの数（呼び方の候補の判定に使う）。 */
    private int suppressedErrors;
    /** 補完の位置に置いた仮の名前（{@link #probe}。なければ null）と、そこへ届いたときの様子。 */
    private Ident probeTarget;
    private Probe probeResult = Probe.NONE;
    /** 自分の関数へ渡した名前付き引数の名前と、その関数（検査の終わりに引数の宣言へ結ぶ。名前の変更が呼び出しにも届く）。 */
    private final List<Map.Entry<Ident, FunctionDecl>> namedToParams = new ArrayList<>();

    private Checker(Source source, Declarations decls) {
        this.source = source;
        this.decls = decls;
        this.namedTypes = new LinkedHashMap<>(decls.namedTypes());
        this.resolver = new TypeResolver(namedTypes, this::addDiagnostic);
    }

    /** 構文解析の結果を検査する。構文の診断も合わせて返す。 */
    public static CheckResult check(Parser.Result parsed, Declarations decls) {
        Checker c = new Checker(parsed.source(), decls);
        c.diags.addAll(parsed.diagnostics());
        c.checkProgram(parsed.program());
        c.linkNamedArguments();
        List<Diagnostic> sorted = new ArrayList<>(c.diags);
        sorted.sort(Comparator.comparingInt((Diagnostic d) -> d.span().start()).thenComparingInt(d -> d.span().end()));
        return new CheckResult(sorted, c.types, c.resolutions, c.runtimeChecks);
    }

    /**
     * 検査して、{@code target}（構文木の中の名前 1 つ）に届いたときの様子を返す（PL-4。エディタの補完）。
     * 見える名前は、検査がその名前の式に届いた時点の範囲から集める。{@code a.target} なら {@code a} の型を返す。
     */
    public static Probe probe(Parser.Result parsed, Declarations decls, Ident target) {
        Checker c = new Checker(parsed.source(), decls);
        c.probeTarget = target;
        c.checkProgram(parsed.program());
        return c.probeResult;
    }

    private void captureProbe(Type expected) {
        Map<String, Probe.Visible> out = new LinkedHashMap<>();
        for (Scope s = scope; s != null; s = s.parent) {
            for (Symbol sym : s.names.values()) {
                if (out.containsKey(sym.name) || sym.type == null) continue;
                if (sym.kind != Symbol.Kind.FUNCTION && !sym.initialized) continue; // 宣言より前・初期化中
                Type narrowed = narrow.get(sym);
                out.put(sym.name, new Probe.Visible(sym.name, sym.kind, narrowed != null ? narrowed : sym.type, s.global));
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

    private void checkProgram(Program program) {
        Scope global = new Scope(null, true);
        for (Map.Entry<String, Type> e : decls.globals().entrySet()) {
            Symbol s = new Symbol(e.getKey(), Symbol.Kind.GLOBAL, null, null);
            s.type = e.getValue();
            s.initialized = true;
            global.names.put(e.getKey(), s);
        }
        ClassDecl cls = null;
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
        scope = new Scope(global, true);
        List<Stmt> members;
        if (cls != null) {
            members = cls.members;
            classModifiers = cls.modifiers;
            checkClassHeader(cls);
        } else {
            // クラスのない文字（入口を求めない部品の検査。入口があれば外枠の誤り）
            if (decls.baseClass() != null) {
                int end = source.text().length();
                report(DiagCode.MISSING_CLASS, new Span(end, end), "public class Program : " + decls.baseClass() + " { … }");
            }
            members = new ArrayList<>();
            for (Stmt s : program.body) if (s instanceof FunctionDecl || s instanceof VarDecl) members.add(s);
        }
        fn = new FnCtx(null, false, false, false, members);
        declareEnums(members, cls);
        checkMembers(members);
        checkAccessibility(members);
        if (cls != null) checkEntry(cls);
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
            checkModifiers(e.modifiers, TYPE_MODIFIERS);
            String name = e.name.name;
            if (decls.namedTypes().containsKey(name) || decls.globals().containsKey(name) || BUILTIN_TYPE_NAMES.contains(name)
                    || name.equals(Declarations.ENTRY_NAME) || (cls != null && name.equals(cls.name.name))) {
                report(DiagCode.TYPE_NAME_TAKEN, e.name, name);
            }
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
            Type.EnumType type = new Type.EnumType(name, values);
            types.put(e, type);
            Symbol sym = declare(e.name, Symbol.Kind.TYPE, e);
            sym.member = true;
            sym.type = new Type.TypeName(type);
            sym.initialized = true;
            if (!namedTypes.containsKey(name)) namedTypes.put(name, type);
            userEnums.put(type, e.modifiers);
        }
        if (any) resolver = new TypeResolver(namedTypes, this::addDiagnostic);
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
    private int accessMask(List<Mod> mods) {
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
     * メンバーの型に、メンバーより見える範囲の狭い enum を使っていないか（C# の CS0050・CS0051・CS0052。PC-6a）。
     * 例: {@code enum State { … }}（private）を {@code public State Get()} の戻り値に使う。
     */
    private void checkAccessibility(List<Stmt> members) {
        if (userEnums.isEmpty()) return;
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
                default -> {
                }
            }
        }
    }

    private boolean accessible(List<Mod> memberMods, Type t, Ident at) {
        if (t == null) return true;
        int member = accessMask(memberMods);
        for (Type.EnumType e : enumsIn(t, new ArrayList<>())) {
            List<Mod> mods = userEnums.get(e);
            if (mods == null) continue;
            if ((member & ~accessMask(mods)) != 0) {
                report(DiagCode.INCONSISTENT_ACCESSIBILITY, at, at.name, accessText(memberMods), e.name());
                return false;
            }
        }
        return true;
    }

    private static String accessText(List<Mod> mods) {
        for (Mod m : mods) if (m.kind().isAccess()) return m.kind().text();
        return "private";
    }

    private static List<Type.EnumType> enumsIn(Type t, List<Type.EnumType> out) {
        switch (t) {
            case Type.EnumType e -> out.add(e);
            case Type.Array a -> enumsIn(a.element(), out);
            case Type.ListOf l -> enumsIn(l.element(), out);
            case Type.Seq q -> enumsIn(q.element(), out);
            case Type.MapOf m -> {
                enumsIn(m.key(), out);
                enumsIn(m.value(), out);
            }
            case Type.Task task -> enumsIn(task.result(), out);
            case Type.Union u -> u.members().forEach(m -> enumsIn(m, out));
            case Type.Function f -> {
                enumsIn(f.result(), out);
                for (Type.Param p : f.params()) enumsIn(p.type(), out);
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
            if (m.kind() == Modifier.STATIC && allowed == FIELD_MODIFIERS) report(DiagCode.STATIC_FIELD, m.span());
            else report(DiagCode.MODIFIER_NOT_ALLOWED, m.span(), m.kind().text());
        }
    }

    /**
     * クラスのメンバー。フィールド・const・メソッドを先に宣言し（どの順でも参照できる）、フィールドの初期値を書いた順に、
     * メソッドの本体を最後に（参照されたらその場で）検査する。
     */
    private void checkMembers(List<Stmt> members) {
        List<Symbol> functions = new ArrayList<>();
        for (Stmt s : members) hoistMember(s, functions);
        for (Stmt s : members) {
            switch (s) {
                case VarDecl v -> {
                    fieldInit++;
                    fieldInitFn = fn;
                    try {
                        for (Declarator d : v.declarators) checkField(v, d);
                    } finally {
                        fieldInit--;
                    }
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
                default -> {
                    report(DiagCode.CLASS_MEMBER, head(s, 1 + firstWordLength(s)));
                    checkStmt(s);
                }
            }
        }
        for (Symbol f : functions) ensureFunction(f);
    }

    private void hoistMember(Stmt s, List<Symbol> functions) {
        if (s instanceof FunctionDecl f) {
            checkModifiers(f.modifiers, METHOD_MODIFIERS);
            Symbol sym = declare(f.name, Symbol.Kind.FUNCTION, f);
            sym.member = true;
            sym.isStatic = Ast.has(f.modifiers, Modifier.STATIC);
            sym.functionScope = scope;
            sym.initialized = true;
            sym.type = signature(f);
            functions.add(sym);
        } else if (s instanceof VarDecl v) {
            boolean isConst = v.kind == VarKind.CONST;
            checkModifiers(v.modifiers, isConst ? CONST_MODIFIERS : FIELD_MODIFIERS);
            if (v.kind == VarKind.VAR) report(DiagCode.VAR_FIELD, head(v, 3));
            Type declared = null;
            if (v.type != null) {
                declared = resolver.resolve(v.type);
                types.put(v.type, declared);
            }
            for (Declarator d : v.declarators) {
                Symbol sym = declare(d.name, isConst ? Symbol.Kind.CONST : Symbol.Kind.LOCAL, d);
                sym.member = true;
                sym.readonlyField = !isConst && Ast.has(v.modifiers, Modifier.READONLY);
                if (sym.readonlyField) sym.reassigned = false;
                if (declared != null) {
                    // 型を書いたフィールドと const は、宣言の順によらず参照できる
                    sym.type = declared;
                    sym.initialized = true;
                }
            }
        }
    }

    /** フィールド 1 つの初期値。省けるのは既定値のある型（int・double・bool と null になりうる型）だけ。 */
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
        return t == Types.INT || t == Types.DOUBLE || t == Types.BOOL || t instanceof Type.EnumType || Types.isNullable(t);
    }

    private void checkEntry(ClassDecl cls) {
        Type.Function entry = decls.entry();
        FunctionDecl main = null;
        for (Stmt s : cls.members) {
            if (!(s instanceof FunctionDecl f)) continue;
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

    private void reportUndeclared(Ident id, boolean assignment) {
        report(assignment ? DiagCode.ASSIGN_TO_UNDECLARED : DiagCode.UNDECLARED, id, id.name);
    }

    private Type identType(Ident id) {
        Symbol sym = scope.lookup(id.name);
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
        if (sym.kind == Symbol.Kind.FUNCTION) return ensureFunction(sym);
        if (!sym.initialized || sym.type == null) {
            report(DiagCode.USE_BEFORE_DECLARATION, id, id.name);
            return Types.ERROR;
        }
        Type narrowed = narrow.get(sym);
        return narrowed != null ? narrowed : sym.type;
    }

    /** インスタンスのメンバーを、フィールドの初期値・static のメソッドの中で使っていないか。 */
    private void checkMemberAccess(Ident id, Symbol sym) {
        if (!sym.instanceMember()) return;
        if (fieldInit > 0) report(DiagCode.FIELD_INITIALIZER_INSTANCE, id, id.name);
        else if (fn != null && fn.member != null && Ast.has(fn.member.modifiers, Modifier.STATIC)) {
            report(DiagCode.INSTANCE_FROM_STATIC, id, id.name);
        }
    }

    /** 関数宣言の型（本体がまだなら検査して、値を読むだけの関数かを決める）。 */
    private Type ensureFunction(Symbol sym) {
        if (sym.functionState != 0) return sym.type;
        int savedQuiet = quiet;
        int savedFieldInit = fieldInit;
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
        }
    }

    private static void collectAssigned(Node n, boolean inClosure, Set<String> out) {
        if (n instanceof Lambda || n instanceof FunctionDecl) inClosure = true;
        if (inClosure) {
            if (n instanceof Assign a && a.target instanceof Ident id) out.add(id.name);
            if (n instanceof Update u && u.target instanceof Ident id) out.add(id.name);
        }
        for (Node c : n.children()) collectAssigned(c, inClosure, out);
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
        return s != null && (s.kind == Symbol.Kind.LOCAL || s.kind == Symbol.Kind.CONST || s.kind == Symbol.Kind.PARAM);
    }

    /** 関数呼び出し・await の後: 代入されうる捕捉変数の絞り込みを外す。 */
    private void invalidateVolatile() {
        narrow.keySet().removeIf(s -> s.reassigned && (s.owner != fn || fn.assignedInClosures.contains(s.name)));
    }

    private void invalidateNames(Set<String> names) {
        narrow.keySet().removeIf(s -> names.contains(s.name));
    }

    /** 2 つの経路の合流: 両方で絞り込まれた名前だけを、両方の型の和で残す。 */
    private static Map<Symbol, Type> merge(Map<Symbol, Type> a, Map<Symbol, Type> b) {
        Map<Symbol, Type> out = new HashMap<>();
        for (Map.Entry<Symbol, Type> e : a.entrySet()) {
            Type other = b.get(e.getKey());
            if (other == null) continue;
            Type u = Types.union(e.getValue(), other);
            if (!u.equals(e.getKey().type)) out.put(e.getKey(), u);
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
        }
    }

    /** 関数宣言の型（引数と戻り値の型は必須なので、本体を見ずに決まる）。 */
    private Type.Function signature(FunctionDecl f) {
        List<Type.Param> params = new ArrayList<>();
        for (Param p : f.params) {
            Type t = p.type == null ? Types.ERROR : resolver.resolve(p.type);
            types.put(p.type, t);
            params.add(new Type.Param(p.name.name, t, p.defaultValue != null, false));
        }
        Type ret = resolver.resolveResult(f.returnType);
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
            }
            case DoWhile d -> {
                invalidateNames(assignedNames(d));
                Map<Symbol, Type> before = new HashMap<>(narrow);
                boolean[] target = {false};
                fn.breakTargets.push(target);
                checkBody(d.body);
                fn.breakTargets.pop();
                condition(d.test);
                narrow = before;
                return !isAlwaysTrue(d.test) || target[0];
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
                check(e.expr, null);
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
            } else if (value == Types.NULL || Types.containsNever(value)) {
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

    /** コンパイル時の定数（const の値・引数の既定値・case のラベル）か。 */
    private boolean isConstant(Expr e) {
        return switch (e) {
            case NumberLit n -> true;
            case StringLit s -> true;
            case BoolLit b -> true;
            case NullLit n -> true;
            case ErrorExpr x -> true;
            case Ident id -> {
                Symbol sym = scope.lookup(id.name);
                yield sym != null && sym.kind == Symbol.Kind.CONST;
            }
            case Member m -> !m.optional && m.object instanceof Ident id && !id.parenthesized
                    && scope.lookup(id.name) instanceof Symbol sym && sym.type instanceof Type.TypeName;
            case Unary u -> isConstant(u.operand);
            case Cast c -> isConstant(c.operand);
            case Binary b -> !b.op.equals("??") && isConstant(b.left) && isConstant(b.right);
            case Conditional c -> isConstant(c.test) && isConstant(c.then) && isConstant(c.otherwise);
            case InterpolatedString t -> t.exprs.stream().allMatch(this::isConstant);
            default -> false;
        };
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

    private boolean checkSwitch(Switch sw) {
        Type disc = value(sw.discriminant);
        Scope saved = scope;
        scope = new Scope(saved, false);
        invalidateNames(assignedNames(sw));
        Map<Symbol, Type> base = new HashMap<>(narrow);
        List<Symbol> functions = new ArrayList<>();
        for (SwitchCase c : sw.cases) for (Stmt s : c.body) hoist(s, functions);
        boolean[] target = {false};
        fn.breakTargets.push(target);
        boolean hasDefault = false;
        Set<Object> labels = new HashSet<>();
        try {
            for (int k = 0; k < sw.cases.size(); k++) {
                SwitchCase c = sw.cases.get(k);
                narrow = new HashMap<>(base);
                if (c.test == null) {
                    hasDefault = true;
                } else {
                    Type t = value(c.test);
                    if (!isConstant(c.test)) report(DiagCode.NOT_CONSTANT, c.test);
                    else if (!Types.overlaps(t, disc)) report(DiagCode.NO_OVERLAP, c.test, show(t), show(disc));
                    else {
                        Object label = constants.get(c.test);
                        if (label instanceof Long n && disc == Types.DOUBLE) label = (double) n;
                        if (label != null && !labels.add(label)) report(DiagCode.DUPLICATE_CASE, c.test, text(c.test));
                    }
                }
                boolean normal = true;
                for (Stmt s : c.body) normal &= checkStmt(s);
                // 空の節は次の節とラベルを共有する（case 1: case 2: …）。最後の節だけは空にできない
                boolean last = k == sw.cases.size() - 1;
                if (normal && (!c.body.isEmpty() || last)) {
                    report(DiagCode.SWITCH_FALLTHROUGH, head(c, c.test == null ? 7 : 4));
                }
            }
            for (Symbol f : functions) ensureFunction(f);
        } finally {
            fn.breakTargets.pop();
            scope = saved;
            narrow = base;
        }
        return !hasDefault || target[0];
    }

    private boolean checkFor(For f) {
        Scope saved = scope;
        scope = new Scope(saved, false);
        try {
            if (f.init instanceof VarDecl v) {
                for (Declarator d : v.declarators) declare(d.name, v.kind == VarKind.CONST ? Symbol.Kind.CONST : Symbol.Kind.LOCAL, d);
                for (Declarator d : v.declarators) checkDeclarator(v, d);
            } else if (f.init instanceof ExprStmt e) {
                check(e.expr, null);
            }
            invalidateNames(assignedNames(f));
            Map<Symbol, Type> before = new HashMap<>(narrow);
            if (f.test != null) narrow = new HashMap<>(condition(f.test).whenTrue);
            boolean[] target = {false};
            fn.breakTargets.push(target);
            checkBody(f.body);
            fn.breakTargets.pop();
            if (f.update != null) check(f.update, null);
            narrow = before;
            return !isAlwaysTrue(f.test) || target[0];
        } finally {
            scope = saved;
        }
    }

    private boolean checkForEach(ForEach f) {
        Type iterable = value(f.iterable);
        Type element;
        if (iterable instanceof Type.Array || iterable instanceof Type.ListOf || iterable instanceof Type.Seq) {
            element = Types.elementOf(iterable);
            if (element == Types.NEVER) element = Types.ERROR;
        } else if (iterable == Types.JSON) element = Types.JSON;
        else if (iterable == Types.ERROR) element = Types.ERROR;
        else {
            if (Types.isNullable(iterable)) report(DiagCode.POSSIBLY_NULL, f.iterable, text(f.iterable));
            else report(DiagCode.NOT_ITERABLE, f.iterable, show(iterable));
            element = Types.ERROR;
        }
        Scope saved = scope;
        scope = new Scope(saved, false);
        try {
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
            invalidateNames(assignedNames(f));
            Map<Symbol, Type> before = new HashMap<>(narrow);
            boolean[] target = {false};
            fn.breakTargets.push(target);
            checkBody(f.body);
            fn.breakTargets.pop();
            narrow = before;
            return true;
        } finally {
            scope = saved;
        }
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
        try {
            // C# 8 から、ラムダ・ローカル関数の引数と中の変数は外側のローカルを隠してよい
            scope = new Scope(defScope, false, true);
            fn = ctx;
            narrow = new HashMap<>();
            for (Map.Entry<Symbol, Type> e : outerNarrow.entrySet()) {
                if (!e.getKey().reassigned) narrow.put(e.getKey(), e.getValue());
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
                if (expected == Types.VOID) {
                    // 値を返さない関数の => の後は、文にできる式だけ（値は捨てる）
                    check(e, null);
                    if (!isStatementExpression(e)) report(DiagCode.VOID_RETURNS_VALUE, e);
                } else if (expected != null) {
                    ctx.returnTypes.add(checkAssignable(e, expected));
                } else {
                    Type t = check(e, null);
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
            scope = savedScope;
            fn = savedFn;
            narrow = savedNarrow;
        }
    }

    private static boolean isStatementExpression(Expr e) {
        return !e.parenthesized && (e instanceof Assign || e instanceof Call || e instanceof Update || e instanceof Await
                || e instanceof New || e instanceof ErrorExpr);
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
            } else if (Types.isAssignable(t, cur)) {
                // そのまま
            } else if (Types.isAssignable(cur, t)) {
                cur = t;
            } else if (Types.isAssignable(Types.nonNull(cur), t) || Types.isAssignable(t, Types.nonNull(cur))) {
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
        } else if (target instanceof Type.Function tf && tf.observer() && isFunctionLike(t)
                && Types.isAssignable(asObserver(t), target)) {
            report(DiagCode.NOT_OBSERVER, at, text(at));
        } else if (Types.isNullable(t) && t != Types.NULL && Types.isAssignable(Types.nonNull(t), target)) {
            report(DiagCode.POSSIBLY_NULL, at, text(at));
        } else {
            report(DiagCode.TYPE_MISMATCH, at, show(Types.widen(t)), show(target));
        }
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
        Type t = check(e, null);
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
    private final Map<Expr, Object> constants = new HashMap<>();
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
            case BoolLit b -> b.value;
            case NullLit n -> NULL_CONSTANT;
            case Ident id -> {
                Symbol sym = resolutions.get(id);
                yield sym != null && sym.kind == Symbol.Kind.CONST ? sym.constant : null;
            }
            case Member m when t instanceof Type.EnumType et && types.get(m.object) instanceof Type.TypeName ->
                    new EnumConst(et, et.members().get(m.property.name));
            case Unary u -> foldUnary(u);
            case Cast c -> foldCast(c, t);
            case Binary b -> foldBinary(b, t);
            default -> null;
        };
        if (v != null) constants.put(e, v);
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
            case NumberLit n -> {
                if (!n.integer) {
                    if (Double.isInfinite(n.value)) report(DiagCode.DOUBLE_OUT_OF_RANGE, n, n.raw);
                    yield Types.DOUBLE;
                }
                if (n.intValue > Integer.MAX_VALUE) report(DiagCode.INT_OUT_OF_RANGE, n, n.raw);
                yield Types.INT;
            }
            case StringLit s -> new Type.StringLiteral(s.value);
            case BoolLit b -> Types.BOOL;
            case NullLit n -> Types.NULL;
            case ErrorExpr x -> Types.ERROR;
            case InterpolatedString t -> {
                // C# と同じく null は空の文字になる（null になりうる値も埋め込める）
                for (Expr part : t.exprs) {
                    Type pt = value(part);
                    if (!printable(pt)) report(DiagCode.TYPE_MISMATCH, part, show(pt), "string");
                }
                yield Types.STRING;
            }
            case ArrayLit a -> checkArray(a, expected);
            case NamedArg n -> {
                report(DiagCode.NAMED_ARGUMENT_PLACE, n.name, n.name.name);
                check(n.value, null);
                yield Types.ERROR; // 渡し先がないので型の誤りを重ねない
            }
            case Lambda f -> checkFunction(f, functionTarget(expected), scope, fn, narrow);
            case Unary u -> checkUnary(u);
            case Cast c -> checkCast(c);
            case Update u -> {
                Type t = assignTarget(u.target, u);
                if (t != Types.ERROR && !Types.isNumeric(t)) report(DiagCode.UNARY_OPERATOR_TYPE, u, u.op, show(t));
                if (u.target instanceof Ident id && resolutions.get(id) != null) narrow.remove(resolutions.get(id));
                yield Types.isNumeric(t) ? t : Types.ERROR;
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
                narrow = merge(afterThen, narrow);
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
            case Member m -> memberLink(m).value();
            case Index i -> indexLink(i).value();
            case New n -> checkNew(n, expected);
            case Await a -> {
                Type t = value(a.operand);
                effect(a, DiagCode.OBSERVER_CALL, "await");
                invalidateVolatile();
                if (t instanceof Type.Task task) yield task.result();
                if (t != Types.ERROR) report(DiagCode.AWAIT_NOT_TASK, a.operand, show(t));
                yield Types.ERROR;
            }
        };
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
            if (t != Types.INT) report(DiagCode.UNARY_OPERATOR_TYPE, u, u.op, show(t));
            return Types.INT;
        }
        if (!Types.isNumeric(t)) {
            report(DiagCode.UNARY_OPERATOR_TYPE, u, u.op, show(t));
            return Types.ERROR;
        }
        return t;
    }

    private Type checkCast(Cast c) {
        Type target = resolver.resolve(c.type);
        types.put(c.type, target);
        Type t = operand(c.operand);
        if (t == Types.ERROR || target == Types.ERROR) return target;
        if (t == Types.JSON) {
            runtimeChecks.put(c.operand, target);
            return target;
        }
        boolean ok;
        if (target instanceof Type.EnumType) ok = t == Types.INT || t.equals(target); // (State)1。ほかの enum・double からは変えない
        else if (target == Types.INT && t instanceof Type.EnumType) ok = true; // (int)State.Idle
        else ok = Types.isNumeric(target) ? Types.isNumeric(t) : Types.isAssignable(t, target);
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
                Type right = check(b.right, expected != null ? expected : nonNull);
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
            report(DiagCode.POSSIBLY_NULL, e, text(e));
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
        boolean nums = Types.isNumeric(left) && Types.isNumeric(right);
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
                if (left == Types.INT && right == Types.INT) return Types.INT;
                if (left == Types.BOOL && right == Types.BOOL) return Types.BOOL;
            }
            case "<<", ">>" -> {
                if (left == Types.INT && right == Types.INT) return Types.INT;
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
        Type left = value(b.left);
        Type right = value(b.right);
        // null との比較は C# と同じくどの型でも書ける（null にならない型ならいつも false）
        boolean withNull = left == Types.NULL || right == Types.NULL;
        if (!withNull && !Types.overlaps(left, right)) report(DiagCode.NO_OVERLAP, b, show(left), show(right));
        return Types.BOOL;
    }

    // ---- 条件と絞り込み ----

    /** 条件として検査し（bool か json）、真・偽それぞれの絞り込みを返す。{@code narrow} は検査後の状態になる。 */
    private Facts condition(Expr e) {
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
        return new Facts(new HashMap<>(narrow), new HashMap<>(narrow));
    }

    // ---- 代入 ----

    private Type checkAssign(Assign a) {
        String op = a.op;
        Type.Event event = peekEvent(a.target);
        if (event != null) return checkSubscription(a, event);
        Type target = assignTarget(a.target, a);
        Symbol sym = a.target instanceof Ident id ? resolutions.get(id) : null;
        Type declared = sym != null && sym.kind.assignable() && sym.type != null && sym.initialized ? sym.type : target;
        Type value;
        switch (op) {
            case "=" -> value = declared == Types.ERROR ? check(a.value, null) : checkAssignable(a.value, declared);
            case "??=" -> {
                Type nn = Types.nonNull(declared);
                value = checkAssignable(a.value, nn == Types.NEVER ? Types.ERROR : nn);
            }
            default -> {
                Type left = target == Types.ERROR ? Types.ERROR : (Types.isNullable(target) ? nullableOperand(a.target, target) : target);
                Type right = operand(a.value);
                String binop = op.substring(0, op.length() - 1);
                value = arithmetic(a, binop, left, right);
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
            Symbol sym = scope.lookup(id.name);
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
                Symbol sym = scope.lookup(id.name);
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
                Symbol sym = scope.lookup(id.name);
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
                types.put(id, sym.type);
                Type narrowed = narrow.get(sym);
                return narrowed != null ? narrowed : sym.type;
            }
            case Member m -> {
                Link obj = objectOf(m.object, false);
                Type owner = obj.own;
                rootEffect(m);
                Type t = switch (owner) {
                    case Type.Obj o -> {
                        Type.Field f = o.fields().get(m.property.name);
                        if (f == null) {
                            report(DiagCode.UNKNOWN_PROPERTY, m.property, m.property.name, show(o));
                            yield Types.ERROR;
                        }
                        // record の項目は作るときだけ決まる（C# の位置指定の record の init）
                        report(DiagCode.RECORD_INIT_ONLY, m.property, show(o) + "." + m.property.name, show(o));
                        yield Types.ERROR;
                    }
                    case Type.Special s when s == Types.JSON || s == Types.ERROR -> s;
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
                Type idx = value(i.index);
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
                    case Type.Prim p when p == Types.STRING -> {
                        report(DiagCode.STRING_INDEX, i, text(i.object));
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
        }
        return new Link(value(e), false);
    }

    /** {@code a.b}・{@code a[i]}・{@code a(…)} の {@code a}: null の可能性を {@code ?.} で外すか、診断する。 */
    private Link objectOf(Expr object, boolean optional) {
        Ident savedAllowed = typeNameAllowed;
        typeNameAllowed = object instanceof Ident id && !id.parenthesized ? id : null;
        Link base;
        try {
            base = chainOf(object);
        } finally {
            typeNameAllowed = savedAllowed;
        }
        Type t = base.own;
        boolean shorted = base.shorted;
        if (Types.isNullable(t)) {
            if (optional) {
                shorted = true;
            } else {
                report(DiagCode.POSSIBLY_NULL, object, text(object));
            }
            t = Types.nonNull(t);
            if (t == Types.NEVER) t = Types.ERROR;
        }
        return new Link(t, shorted);
    }

    private Link memberLink(Member m) {
        Link obj = objectOf(m.object, m.optional);
        Type t = memberType(obj.own, m.property);
        Link out = new Link(t, obj.shorted);
        types.put(m, out.value());
        return out;
    }

    private Type memberType(Type owner, Ident name) {
        if (name == probeTarget) probeResult = new Probe(true, List.of(), null, owner);
        String key = name.name;
        Type t = switch (owner) {
            case Type.Opaque o -> o.member(key);
            case Type.Obj o -> {
                Type.Field f = o.fields().get(key);
                yield f == null ? null : f.type();
            }
            case Type.Special s when s == Types.JSON -> Types.JSON;
            case Type.Special s when s == Types.ERROR || s == Types.NEVER -> Types.ERROR;
            default -> StandardLibrary.member(owner, key);
        };
        if (t == null) {
            report(DiagCode.UNKNOWN_PROPERTY, name, key, show(owner));
            return Types.ERROR;
        }
        if (t instanceof Type.Event) {
            report(DiagCode.EVENT_USAGE, name, key);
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

    private Link indexLink(Index i) {
        Link obj = objectOf(i.object, i.optional);
        Type idx = value(i.index);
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
            case Type.Prim p when p == Types.STRING -> {
                report(DiagCode.STRING_INDEX, i, text(i.object));
                yield Types.ERROR;
            }
            case Type.StringLiteral s -> {
                report(DiagCode.STRING_INDEX, i, text(i.object));
                yield Types.ERROR;
            }
            case Type.Special s when s == Types.JSON -> {
                if (!Types.isAssignable(idx, Types.INT) && !Types.isAssignable(idx, Types.STRING)) {
                    report(DiagCode.TYPE_MISMATCH, i.index, show(idx), "int | string");
                }
                yield Types.JSON;
            }
            case Type.Obj o when i.index instanceof StringLit key -> {
                Type.Field f = o.fields().get(key.value);
                if (f == null) {
                    report(DiagCode.UNKNOWN_PROPERTY, i.index, key.value, show(o));
                    yield Types.ERROR;
                }
                yield f.type();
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
        if (fieldInit > 0 && fieldInitFn == fn) report(DiagCode.FIELD_INITIALIZER_CALL, c);
        Link callee = objectOf(c.callee, c.optional);
        if (c.callee instanceof Ident id && resolutions.get(id) instanceof Symbol s && s.declaration() instanceof FunctionDecl fd) {
            for (Expr a : c.args) if (a instanceof NamedArg na) namedToParams.add(Map.entry(na.name, fd));
        }
        Type ct = callee.own;
        String name = text(c.callee);
        Type result;
        boolean observerCallee;
        switch (ct) {
            case Type.Function f -> {
                result = callFunction(f, c.args, c, name);
                observerCallee = f.observer();
            }
            case Type.Overloads o -> {
                result = callOverloads(o, c, name);
                observerCallee = o.signatures().stream().allMatch(Type.Function::observer);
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
        if (!observerCallee) effect(c, DiagCode.OBSERVER_CALL, name);
        invalidateVolatile();
        Link out = new Link(result, callee.shorted);
        types.put(c, out.value());
        return out;
    }

    /** {@code f(total: 1)} の {@code total} を、関数 {@code f} の引数 {@code total} の宣言へ結ぶ（引数の記号は本体の検査で作るので最後に）。 */
    private void linkNamedArguments() {
        for (Map.Entry<Ident, FunctionDecl> e : namedToParams) {
            for (Param p : e.getValue().params) {
                if (!p.name.name.equals(e.getKey().name)) continue;
                Symbol param = resolutions.get(p.name);
                if (param != null) resolutions.put(e.getKey(), param);
            }
        }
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
        if (!f.typeParams().isEmpty()) return callGeneric(f, args, bound);
        for (int i = 0; i < args.size(); i++) {
            Type p = Arguments.paramType(f, bound.slots()[i]);
            Expr v = Arguments.value(args.get(i));
            Type t = p == null ? check(v, null) : checkAssignable(v, p);
            if (args.get(i) instanceof NamedArg na) types.put(na, t);
        }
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
            for (Type.Function s : fits) {
                if (quietlyAccepts(s, c.args)) return callFunction(s, c.args, c, name);
            }
            report(DiagCode.NO_MATCHING_OVERLOAD, c, name);
            for (Expr a : c.args) check(Arguments.value(a), null);
            return Types.ERROR;
        }
        return callFunction(fits.get(0), c.args, c, name);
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
            for (int i = 0; i < args.size(); i++) {
                Type p = Arguments.paramType(s, bound.slots()[i]);
                if (p == null) continue;
                Type t = check(Arguments.value(args.get(i)), p);
                if (!Types.isAssignable(t, p)) errors++;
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

    /** コレクション式の渡し先（{@code T[]}・{@code List<T>}・{@code IEnumerable<T>}。null になりうる型ならその中身）。 */
    private static Type collectionTarget(Type expected) {
        if (expected instanceof Type.Array || expected instanceof Type.ListOf || expected instanceof Type.Seq) return expected;
        if (expected instanceof Type.Union u) {
            for (Type m : u.members()) if (m instanceof Type.Array || m instanceof Type.ListOf || m instanceof Type.Seq) return m;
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
            Type target = expected instanceof Type.MapOf || expected instanceof Type.ListOf ? expected : null;
            if (expected instanceof Type.Union u) {
                for (Type t : u.members()) if (t instanceof Type.MapOf || t instanceof Type.ListOf) target = t;
            }
            if (target instanceof Type.ListOf l && n.args.size() == 1) {
                checkAssignable(n.args.get(0), new Type.Seq(l.element()));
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
        if (n.callee.name.equals("List")) {
            if (n.typeArgs.size() != 1) {
                report(DiagCode.TYPE_ARGUMENT_COUNT, n, "List", 1);
                for (Expr a : n.args) check(a, null);
                return Types.ERROR;
            }
            Type e = resolver.resolve(n.typeArgs.get(0));
            types.put(n.typeArgs.get(0), e);
            if (e == Types.ERROR) {
                for (Expr a : n.args) check(a, null);
                return Types.ERROR;
            }
            // new List<T>(xs) は xs の写し（C# の容量の引数 new List<T>(n) は使えない）
            if (n.args.size() == 1) checkAssignable(n.args.get(0), new Type.Seq(e));
            else checkNoArgs(n);
            return new Type.ListOf(e);
        }
        if (n.typeArgs.isEmpty() && decls.namedTypes().get(n.callee.name) instanceof Type.Obj record) {
            // new Pos(1, 2, 3)・new Pos(X: 1, Y: 2, Z: 3)（値の型。C# の位置指定のレコード。PC-3）
            types.put(n.callee, record);
            callFunction(recordConstructor(record), n.args, n, n.callee.name);
            return record;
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

    /** 値の型（レコード）を作る関数の形。項目を宣言の順に引数にする（どれも省けない。C# の位置指定のレコードと同じ）。 */
    public static Type.Function recordConstructor(Type.Obj record) {
        List<Type.Param> params = new ArrayList<>();
        for (Map.Entry<String, Type.Field> e : record.fields().entrySet()) {
            params.add(new Type.Param(e.getKey(), e.getValue().type(), false, false));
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
