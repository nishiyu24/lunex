package com.nishiyu.lunex.script.lang.compile;

import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.check.Arguments;
import com.nishiyu.lunex.script.lang.check.CheckResult;
import com.nishiyu.lunex.script.lang.check.Symbol;
import com.nishiyu.lunex.script.lang.run.EnumValue;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Ast.*;
import com.nishiyu.lunex.script.lang.syntax.Formatter;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Exceptions;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 型検査に通った構文木を命令列にする（PL-2）。
 *
 * <ul>
 *   <li>変数: 関数ごとの枠に置く。内側の関数が捕捉する変数だけを格納場所（セル）に入れる。ブロックに入るたびに新しい格納場所を作るので、
 *       ループの本体で宣言した変数と {@code foreach} の変数は反復ごとに別になる（C# と同じ。{@code for} の頭の変数はループ全体で 1 つ）</li>
 *   <li>数値: 演算は型から int と double の命令を選ぶ。int → double の暗黙の変換は、値を入れる場所（変数・引数・戻り値・要素）で行う</li>
 *   <li>json: 検査器が記録した境界に {@link Op#CHECK_TYPE} を置く。経路（{@code data.items[0].price}）は構文木から作る</li>
 * </ul>
 */
public final class Compiler {

    /** 誤りのあるプログラムはコンパイルしない。 */
    public static final class CompileException extends RuntimeException {
        public CompileException(String message) {
            super(message);
        }
    }

    private static final class Label {
        int target = -1;
        final List<Integer> refs = new ArrayList<>();
    }

    /** 命令を書き出す。 */
    private static final class Emitter {
        int[] code = new int[64];
        Span[] spans = new Span[64];
        int size;
        Span span = Span.NONE;

        void ensure(int n) {
            if (size + n > code.length) {
                int cap = Math.max(code.length * 2, size + n);
                code = Arrays.copyOf(code, cap);
                spans = Arrays.copyOf(spans, cap);
            }
        }

        int emit(int op, int... args) {
            ensure(1 + args.length);
            int at = size;
            spans[size] = span;
            code[size++] = op;
            for (int a : args) code[size++] = a;
            return at;
        }

        void jump(int op, Label label) {
            emit(op, 0);
            ref(label, size - 1);
        }

        void ref(Label label, int operandPos) {
            if (label.target >= 0) code[operandPos] = label.target;
            else label.refs.add(operandPos);
        }

        void place(Label label) {
            label.target = size;
            for (int r : label.refs) code[r] = size;
            label.refs.clear();
        }
    }

    /** ループ・switch の飛び先。{@code cont} が null なら continue の対象ではない（switch）。{@code depth} は外側の finally の数（PC-6g）。 */
    private record Loop(Label brk, Label cont, int depth) {
    }

    /**
     * 動かしている {@code try} の {@code finally}（PC-6g）。本体は 1 度だけ書き、どう終わったか（0 = 最後まで進んだ、k = k 番目の出口、
     * 巻き戻しの途中ならその状態）を局所変数 {@code kind} に入れてから入る。
     */
    private static final class Finally {
        final Label start = new Label();
        final int kind;
        final List<Exit> exits = new ArrayList<>();

        Finally(int kind) {
            this.kind = kind;
        }
    }

    /** finally を通って外へ出る先（{@code break}・{@code continue} のラベルか、{@code return}）。{@code depth} は出た後の finally の数。 */
    private record Exit(Object target, int depth, Runnable go) {
    }

    /** コンパイル中の関数。 */
    private final class Fn {
        final Fn parent;
        final Node node;
        final int index;
        final Emitter out = new Emitter();
        final Map<Symbol, Integer> slots = new HashMap<>();
        int nextSlot;
        final List<Symbol> captureSyms = new ArrayList<>();
        final List<int[]> captureSources = new ArrayList<>();
        /** return の値を入れる型（変換に使う）。 */
        Type returnType;
        final Deque<Loop> loops = new ArrayDeque<>();
        /** 囲んでいる try の finally（内側が先。PC-6g）。 */
        final Deque<Finally> finallies = new ArrayDeque<>();
        /** 囲んでいる catch が受けた例外の置き場所（内側が先。{@code throw;} で投げ直す）。 */
        final Deque<Integer> caught = new ArrayDeque<>();
        final List<FunctionProto.Handler> handlers = new ArrayList<>();
        /** finally を通る間、return の値を置く場所（使わなければ -1）。 */
        int returnSlot = -1;

        Fn(Fn parent, Node node) {
            this.parent = parent;
            this.node = node;
            this.index = functions.size();
            functions.add(null);
        }

        int allocate(Symbol sym) {
            Integer existing = slots.get(sym);
            if (existing != null) return existing;
            int s = nextSlot++;
            slots.put(sym, s);
            return s;
        }

        int temp() {
            return nextSlot++;
        }
    }

    private final CheckResult check;
    private final LunexScript.Analysis analysis;
    private final List<FunctionProto> functions = new ArrayList<>();
    private final List<Object> constants = new ArrayList<>();
    private final Map<Object, Integer> constantIndex = new HashMap<>();
    private final List<String> names = new ArrayList<>();
    private final Map<String, Integer> nameIndex = new HashMap<>();
    private final List<Type> checkTypes = new ArrayList<>();
    private final Map<Type, Integer> checkTypeIndex = new HashMap<>();
    private final Map<Symbol, Integer> moduleSlots = new LinkedHashMap<>();
    /** 宣言した関数（一番外側は {@link Program}）。 */
    private final Map<Symbol, Node> declaredIn = new IdentityHashMap<>();
    /** 宣言した関数の外から参照される名前。 */
    private final Set<Symbol> captured = new HashSet<>();
    private final Set<String> requiredNatives = new TreeSet<>();
    private final Map<String, String> contract = new TreeMap<>();
    /** プログラムの record の宣言（名前 → 宣言。作るときの既定値に使う。PC-6d）。 */
    private final Map<String, RecordDecl> records = new HashMap<>();
    /** 捕捉の解析で歩いている record のメソッドの受け手（{@code this}）。record の外なら null。 */
    private Symbol walkSelf;
    private Fn cur;

    private Compiler(LunexScript.Analysis analysis) {
        this.analysis = analysis;
        this.check = analysis.check();
    }

    /** 検査に通ったプログラムをコンパイルする。誤りがあれば {@link CompileException}。 */
    public static CompiledProgram compile(LunexScript.Analysis analysis) {
        if (analysis.hasErrors()) {
            throw new CompileException("program has errors: " + analysis.diagnostics());
        }
        List<Program> files = new ArrayList<>(List.of(analysis.syntax().program()));
        for (var l : analysis.libraries()) files.add(l.program()); // 名前の順（渡した順によらず同じ命令列になる。PC-7）
        return new Compiler(analysis).compileProgram(files);
    }

    // ==================================================================
    // 捕捉の解析
    // ==================================================================

    private void analyzeCaptures(List<Program> files) {
        List<Object[]> refs = new ArrayList<>();
        for (Program p : files) walk(p, p, refs);
        for (Object[] r : refs) {
            Symbol s = (Symbol) r[0];
            Node owner = declaredIn.get(s);
            if (owner != null && !(owner instanceof Program) && owner != r[1]) captured.add(s);
        }
    }

    private void declareIn(Ident name, Node fn) {
        Symbol s = check.resolutions().get(name);
        if (s != null) declaredIn.put(s, fn);
    }

    private void walk(Node n, Node fn, List<Object[]> refs) {
        switch (n) {
            case FunctionDecl f -> {
                declareIn(f.name, fn);
                for (Param p : f.params) {
                    declareIn(p.name, f);
                    if (p.defaultValue != null) walk(p.defaultValue, f, refs);
                }
                Symbol self = check.receivers().get(f);
                if (self == null) {
                    walk(f.body, f, refs);
                    return;
                }
                // record のメソッド: 本体の X・Dist() は this.X・this.Dist() なので、ラムダの中から使えば this を捕捉する
                declaredIn.put(self, f);
                walkSelf = self;
                walk(f.body, f, refs);
                walkSelf = null;
                return;
            }
            case RecordDecl r -> {
                for (Stmt m : r.members) if (m instanceof FunctionDecl) walk(m, fn, refs); // 項目の既定値は定数
                return;
            }
            case WithExpr w -> {
                walk(w.operand, fn, refs);
                for (WithInit i : w.inits) walk(i.value, fn, refs); // 項目名は名前の参照ではない
                return;
            }
            case Lambda l -> {
                for (Param p : l.params) declareIn(p.name, l);
                walk(l.body, l, refs);
                return;
            }
            case Declarator d -> {
                declareIn(d.name, fn);
                if (d.init != null) walk(d.init, fn, refs);
                return;
            }
            case DeclExpr d -> {
                declareIn(d.name, fn); // 分解で宣言する変数（PC-6e）
                return;
            }
            case ForEach f -> {
                if (f.target != null) walk(f.target, fn, refs);
                else declareIn(f.name, fn);
                walk(f.iterable, fn, refs);
                walk(f.body, fn, refs);
                return;
            }
            case CatchClause c -> {
                if (c.name != null) declareIn(c.name, fn);
                if (c.guard != null) walk(c.guard, fn, refs);
                walk(c.body, fn, refs);
                return;
            }
            case Member m -> {
                walk(m.object, fn, refs); // 項目名は名前の参照ではない
                return;
            }
            case NamedArg na -> {
                walk(na.value, fn, refs); // 引数の名前は名前の参照ではない
                return;
            }
            case NameOf no -> {
                return; // 名前だけで、値は読まない（PC-6h）
            }
            case TypePattern tp -> {
                if (tp.designation != null) declareIn(tp.designation, fn);
                return;
            }
            case Ast.ThisExpr t -> {
                refs.add(new Object[]{walkSelf, fn});
                return;
            }
            case Ident id -> {
                Symbol s = check.resolutions().get(id);
                if (s != null) refs.add(new Object[]{s.record() != null ? walkSelf : s, fn});
                return;
            }
            default -> {
            }
        }
        for (Node c : n.children()) walk(c, fn, refs);
    }

    // ==================================================================
    // 表
    // ==================================================================

    private int constant(Object value) {
        Object key = value instanceof Double d ? "D" + Double.doubleToRawLongBits(d) : value.getClass().getSimpleName() + ":" + value;
        return constantIndex.computeIfAbsent(key, k -> {
            constants.add(value);
            return constants.size() - 1;
        });
    }

    private int name(String n) {
        return nameIndex.computeIfAbsent(n, k -> {
            names.add(k);
            return names.size() - 1;
        });
    }

    private int checkType(Type t) {
        return checkTypeIndex.computeIfAbsent(t, k -> {
            checkTypes.add(k);
            return checkTypes.size() - 1;
        });
    }

    private Emitter out() {
        return cur.out;
    }

    private Type typeOf(Node n) {
        return check.types().get(n);
    }

    private Symbol symbol(Ident id) {
        return check.resolutions().get(id);
    }

    // ==================================================================
    // プログラム
    // ==================================================================

    /**
     * プログラム（クラス 1 つ）。フィールド・const・メソッドは個体ごとの格納場所（{@code module}）に置き、初期化の関数
     * {@code <module>} がメソッドの値を作ってからフィールドの初期値を書いた順に計算する（C# のコンストラクターに当たる）。
     * 使う補助クラスのメンバー（const とメソッドだけ。PC-7）も同じ格納場所に続けて置くので、補助クラスの中身もプログラムの ID に入る。
     */
    private CompiledProgram compileProgram(List<Program> files) {
        analyzeCaptures(files);
        List<Stmt> members = new ArrayList<>();
        for (Program p : files) members.addAll(p.members());
        Fn init = new Fn(null, files.get(0));
        cur = init;
        int entry = -1;
        for (Stmt s : members) {
            if (s instanceof FunctionDecl f) {
                int slot = moduleSlot(symbol(f.name));
                if (f.name.name.equals(Declarations.ENTRY_NAME)) entry = slot;
            } else if (s instanceof VarDecl v) {
                for (Declarator d : v.declarators) moduleSlot(symbol(d.name));
            } else if (s instanceof RecordDecl r) {
                records.put(((Type.Obj) typeOf(r)).name(), r);
                for (Stmt m : r.members) if (m instanceof FunctionDecl f) moduleSlot(symbol(f.name));
            }
        }
        for (Stmt s : members) {
            if (s instanceof FunctionDecl f) {
                out().span = f.name.span();
                int idx = compileFunction(f, (Type.Function) symbol(f.name).type());
                emitClosure(idx);
                store(symbol(f.name));
            } else if (s instanceof RecordDecl r) {
                for (Stmt m : r.members) {
                    if (!(m instanceof FunctionDecl f)) continue;
                    out().span = f.name.span();
                    emitClosure(compileFunction(f, (Type.Function) symbol(f.name).type()));
                    store(symbol(f.name));
                }
            }
        }
        // const はコンパイル時の値なので、書いた順によらずフィールドの初期値より先に（ほかの const を使うならその後に）計算する
        Map<Symbol, Declarator> consts = new LinkedHashMap<>();
        for (Stmt s : members) {
            if (s instanceof VarDecl v && v.kind == VarKind.CONST) for (Declarator d : v.declarators) consts.put(symbol(d.name), d);
        }
        Set<Symbol> done = new HashSet<>();
        for (Symbol s : consts.keySet()) initConst(s, consts, done);
        // C# と同じく、static のフィールドを（書いた順に）インスタンスのフィールドより先に初期化する。先に全部を既定値で埋めておき、
        // 後ろの static を読んだ初期値は既定値を受け取る（PC-6i。static がなければ何も足さない）
        List<Declarator> statics = new ArrayList<>();
        List<Declarator> fields = new ArrayList<>();
        for (Stmt s : members) {
            if (s instanceof VarDecl v && v.kind != VarKind.CONST) (Ast.has(v.modifiers, Modifier.STATIC) ? statics : fields).addAll(v.declarators);
        }
        for (Declarator d : statics) {
            if (d.init == null) continue; // 下で既定値を入れる
            out().span = d.span();
            emitDefault(symbol(d.name).type());
            store(symbol(d.name));
        }
        for (Declarator d : statics) initField(d);
        for (Declarator d : fields) initField(d);
        out().emit(Op.NULL);
        out().emit(Op.RETURN);
        finish(init, "<module>", 0, false);
        int slots = moduleSlots.size();
        List<Type.EnumType> enums = new ArrayList<>();
        for (Stmt s : members) if (s instanceof EnumDecl e && typeOf(e) instanceof Type.EnumType et) enums.add(et);
        List<Type.Obj> recordTypes = new ArrayList<>();
        for (Stmt s : members) if (s instanceof RecordDecl r && typeOf(r) instanceof Type.Obj t) recordTypes.add(t);
        List<String> contractList = new ArrayList<>();
        contract.forEach((k, v) -> contractList.add(k + ": " + v));
        return new CompiledProgram(functions, constants, names, checkTypes, slots, entry, requiredNatives, contractList, enums, recordTypes,
                analysis.source());
    }

    private void initField(Declarator d) {
        Symbol sym = symbol(d.name);
        out().span = d.span();
        newPatternCells(d.init);
        if (d.init != null) exprTo(d.init, sym.type());
        else emitDefault(sym.type());
        store(sym);
    }

    private void initConst(Symbol s, Map<Symbol, Declarator> consts, Set<Symbol> done) {
        if (!done.add(s)) return;
        Declarator d = consts.get(s);
        constsIn(d.init, consts, done);
        initField(d);
    }

    private void constsIn(Node n, Map<Symbol, Declarator> consts, Set<Symbol> done) {
        if (n instanceof NameOf) return; // 値は読まない
        if (n instanceof Ident id && symbol(id) instanceof Symbol s && consts.containsKey(s)) initConst(s, consts, done);
        for (Node c : n.children()) constsIn(c, consts, done);
    }

    /** enum の値を積む（PC-6a）。使った enum の項目と値は API の契約に入れる（台帳の値が変われば別のプログラムになる）。 */
    private void emitEnum(Type.EnumType type, int value) {
        contract.put("enum " + type.name(), type.describe());
        out().emit(Op.CONST, constant(new EnumValue(type, value)));
    }

    /** {@code State.Idle}（型の名前の項目）なら定数を積んで true。 */
    private boolean enumConstant(Member m) {
        if (!(typeOf(m) instanceof Type.EnumType et) || !(typeOf(m.object) instanceof Type.TypeName)) return false;
        Integer v = et.members().get(m.property.name);
        if (v == null) throw new IllegalStateException("enum member " + m.property.name);
        emitEnum(et, v);
        return true;
    }

    /** 初期値を省いたフィールドと {@code default} の値（int は 0、double は 0.0、bool は false、char は {@code '\0'}、null になりうる型は null）。 */
    private void emitDefault(Type t) {
        if (t instanceof Type.EnumType et) emitEnum(et, 0); // C# と同じく値 0（0 の項目がなくても）
        else if (t == Types.INT) out().emit(Op.INT, 0);
        else if (t == Types.DOUBLE) out().emit(Op.CONST, constant(0.0));
        else if (t == Types.BOOL) out().emit(Op.FALSE);
        else if (t == Types.CHAR) out().emit(Op.CONST, constant('\0'));
        else if (t instanceof Type.Tuple x) {
            for (Type e : x.elements()) emitDefault(e);
            out().emit(Op.NEW_TUPLE, x.elements().size());
        }
        else out().emit(Op.NULL);
    }

    private int moduleSlot(Symbol s) {
        return moduleSlots.computeIfAbsent(s, k -> moduleSlots.size());
    }

    private void finish(Fn fn, String name, int params, boolean async) {
        Emitter e = fn.out;
        functions.set(fn.index, new FunctionProto(fn.index, name, params, async, fn.nextSlot, fn.captureSyms.size(),
                Arrays.copyOf(e.code, e.size), Arrays.copyOf(e.spans, e.size), fn.handlers));
    }

    // ==================================================================
    // 関数
    // ==================================================================

    private int compileFunction(FunctionLike f, Type.Function type) {
        Fn saved = cur;
        Fn fn = new Fn(saved, (Node) f);
        cur = fn;
        try {
            out().span = f.span();
            List<Param> params = f.params();
            // record のメソッドは受け手（this）を 0 番の引数に取る（PC-6d）
            Symbol self = f instanceof FunctionDecl fd ? check.receivers().get(fd) : null;
            int base = self == null ? 0 : 1;
            if (self != null) {
                fn.allocate(self);
                if (captured.contains(self)) out().emit(Op.BOX_LOCAL, 0);
            }
            for (Param p : params) fn.allocate(symbol(p.name));
            Type result = type.result();
            if (f.isAsync() && result instanceof Type.Task t) result = t.result();
            fn.returnType = result;
            for (int i = 0; i < params.size(); i++) {
                Param p = params.get(i);
                Type pt = i < type.params().size() ? type.params().get(i).type() : null;
                int slot = base + i;
                out().span = p.span();
                if (p.defaultValue != null) {
                    Label present = new Label();
                    out().emit(Op.JUMP_IF_PRESENT, slot, 0);
                    out().ref(present, out().size - 1);
                    exprTo(p.defaultValue, pt);
                    out().emit(Op.STORE_LOCAL, slot);
                    out().place(present);
                }
                if (pt != null && isDoubleTarget(pt)) { // ホストが int を渡した所（スクリプトからの呼び出しは引数の所で変換する）
                    out().emit(Op.LOAD_LOCAL, slot);
                    out().emit(Op.I2D);
                    out().emit(Op.STORE_LOCAL, slot);
                }
                if (captured.contains(symbol(p.name))) out().emit(Op.BOX_LOCAL, slot);
            }
            Node body = f.body();
            if (body instanceof Block b) {
                compileBlock(b.body);
                out().span = endOf(b);
                out().emit(Op.NULL);
                out().emit(Op.RETURN);
            } else {
                Expr e = (Expr) body;
                newPatternCells(e);
                if (result == Types.VOID) {
                    if (Ast.deconstruction(e) instanceof Assign a) declareDeconstructed(a);
                    statementExpr(e);
                    out().emit(Op.NULL);
                } else {
                    exprTo(e, result);
                }
                out().emit(Op.RETURN);
            }
            String name = f.name() != null ? f.name().name : "<lambda>";
            if (f instanceof FunctionDecl fd && symbol(fd.name) instanceof Symbol s && s.member() && s.library() != null) name = s.library() + "." + name;
            if (self != null) name = self.type() instanceof Type.Obj o ? o.name() + "." + name : name; // 誤りの位置に Waypoint.Dist と出す
            finish(fn, name, base + params.size(), f.isAsync());
            finishedChildren.put(fn.index, fn);
            return fn.index;
        } finally {
            cur = saved;
        }
    }

    private static Span endOf(Node n) {
        int end = Math.max(n.span().start(), n.span().end() - 1);
        return new Span(end, n.span().end());
    }

    /** 直前にコンパイルした関数の値を作る（捕捉する格納場所を並べる）。 */
    private void emitClosure(int index) {
        // 捕捉の一覧は子の Fn が持つ（子はコンパイル済み）
        Fn child = finishedChildren.get(index);
        int n = child == null ? 0 : child.captureSyms.size();
        int[] args = new int[2 + 2 * n];
        args[0] = index;
        args[1] = n;
        for (int i = 0; i < n; i++) {
            Symbol s = child.captureSyms.get(i);
            Integer slot = cur.slots.get(s);
            if (slot != null) {
                args[2 + 2 * i] = 0;
                args[3 + 2 * i] = slot;
            } else {
                args[2 + 2 * i] = 1;
                args[3 + 2 * i] = resolveCapture(cur, s);
            }
        }
        out().emit(Op.MAKE_CLOSURE, args);
    }

    private final Map<Integer, Fn> finishedChildren = new HashMap<>();

    private int resolveCapture(Fn f, Symbol s) {
        int i = f.captureSyms.indexOf(s);
        if (i >= 0) return i;
        Fn p = f.parent;
        if (p == null || p.node instanceof Program) throw new IllegalStateException("cannot capture " + s);
        if (!p.slots.containsKey(s)) resolveCapture(p, s);
        f.captureSyms.add(s);
        return f.captureSyms.size() - 1;
    }

    // ==================================================================
    // 変数
    // ==================================================================

    private void load(Symbol s) {
        if (s.kind() == Symbol.Kind.GLOBAL) {
            if (!(s.type() instanceof Type.Opaque o && o.isNamespace())) requireGlobal(s.name(), s.type());
            out().emit(Op.LOAD_GLOBAL, name(s.name()));
            return;
        }
        Integer m = moduleSlots.get(s);
        if (m != null) {
            out().emit(Op.LOAD_MODULE, m);
            return;
        }
        Integer slot = cur.slots.get(s);
        if (slot != null) {
            out().emit(captured.contains(s) ? Op.LOAD_CELL : Op.LOAD_LOCAL, slot);
        } else {
            out().emit(Op.LOAD_CAPTURE, resolveCapture(cur, s));
        }
    }

    private void store(Symbol s) {
        Integer m = moduleSlots.get(s);
        if (m != null) {
            out().emit(Op.STORE_MODULE, m);
            return;
        }
        Integer slot = cur.slots.get(s);
        if (slot != null) {
            out().emit(captured.contains(s) ? Op.STORE_CELL : Op.STORE_LOCAL, slot);
        } else {
            out().emit(Op.STORE_CAPTURE, resolveCapture(cur, s));
        }
    }

    private void requireGlobal(String name, Type type) {
        requiredNatives.add("." + name);
        contract.put("." + name, Types.display(type));
    }

    private void requireMember(Type owner, String member) {
        if (!(Types.nonNull(owner) instanceof Type.Opaque o)) return;
        Type.Opaque decl = o.declaringType(member);
        if (decl == null || Exceptions.isException(o)) return; // 例外の項目は実行器が読む（PC-6g）
        String key = decl.name() + "." + member;
        requiredNatives.add(key);
        contract.put(key, Types.display(decl.member(member)));
    }

    // ==================================================================
    // 文
    // ==================================================================

    /** ブロックの中身: 名前の枠を取り、捕捉される変数の格納場所を作り、関数を持ち上げてから文を並べる。 */
    private void compileBlock(List<Stmt> body) {
        List<FunctionDecl> fns = new ArrayList<>();
        List<Symbol> declared = new ArrayList<>();
        collectDeclarations(body, declared, fns);
        enterScope(declared, fns);
        blockPatternCells(body);
        for (Stmt s : body) compileStmt(s);
    }

    /** ブロックの文（式の文・宣言の初期値・return・if の条件）で宣言するパターンの変数の格納場所（PC-6b）。 */
    private void blockPatternCells(List<Stmt> body) {
        for (Stmt s : body) {
            if (s instanceof VarDecl v) {
                for (Declarator d : v.declarators) newPatternCells(d.init);
            } else {
                newPatternCells(com.nishiyu.lunex.script.lang.check.Checker.blockLevelExpression(s));
            }
        }
    }

    /**
     * パターンの変数と out var の変数（PC-6f）のうち、ラムダが捕捉するものの格納場所を範囲の頭で新しく作る（PC-6b）。while・for の条件では反復ごとに作り直す
     * （C# と同じく反復ごとに別の変数）。捕捉されない変数は枠を取るだけ。
     */
    private void newPatternCells(Node... roots) {
        for (Ast.ExpressionVariable v : Ast.expressionVariables(roots)) {
            Symbol s = symbol(v.name());
            if (s == null) continue;
            int slot = cur.allocate(s);
            if (captured.contains(s)) out().emit(Op.NEW_CELL, slot);
        }
    }

    private static void collectDeclarations(List<Stmt> body, List<Symbol> declared, List<FunctionDecl> fns,
                                            CheckResult check) {
        for (Stmt s : body) {
            if (s instanceof VarDecl v) {
                for (Declarator d : v.declarators) declared.add(check.resolutions().get(d.name));
            } else if (s instanceof ExprStmt e && Ast.deconstruction(e.expr) instanceof Assign a) {
                for (DeclExpr d : Ast.declaredVariables(a.target)) declared.add(check.resolutions().get(d.name));
            } else if (s instanceof FunctionDecl f) {
                declared.add(check.resolutions().get(f.name));
                fns.add(f);
            }
        }
    }

    private void collectDeclarations(List<Stmt> body, List<Symbol> declared, List<FunctionDecl> fns) {
        collectDeclarations(body, declared, fns, check);
    }

    private void enterScope(List<Symbol> declared, List<FunctionDecl> fns) {
        for (Symbol s : declared) {
            int slot = cur.allocate(s);
            if (captured.contains(s)) out().emit(Op.NEW_CELL, slot);
        }
        for (FunctionDecl f : fns) {
            Span saved = out().span;
            out().span = f.name.span();
            int idx = compileFunction(f, (Type.Function) symbol(f.name).type());
            emitClosure(idx);
            store(symbol(f.name));
            out().span = saved;
        }
    }

    private void body(Stmt s) {
        if (s instanceof Block b) compileBlock(b.body);
        else compileBlock(List.of(s));
    }

    private void compileStmt(Stmt s) {
        Span saved = out().span;
        out().span = s.span();
        try {
            compileStmtCore(s);
        } finally {
            out().span = saved;
        }
    }

    private void compileStmtCore(Stmt s) {
        switch (s) {
            case UsingDirective u -> throw new IllegalStateException("using in a body"); // 検査で誤りにする
            case ClassDecl c -> throw new IllegalStateException("class in a body");
            case EnumDecl e -> throw new IllegalStateException("enum in a body");
            case RecordDecl r -> throw new IllegalStateException("record in a body");
            case VarDecl v -> {
                for (Declarator d : v.declarators) {
                    Symbol sym = symbol(d.name);
                    out().span = d.span();
                    exprTo(d.init, sym.type());
                    store(sym);
                }
            }
            case FunctionDecl f -> {
                // ブロックの先頭で作った
            }
            case Return r -> {
                if (r.value != null) exprTo(r.value, cur.returnType);
                else out().emit(Op.NULL);
                if (cur.finallies.isEmpty()) {
                    out().emit(Op.RETURN);
                    return;
                }
                // 値を先に計算して置き、finally を動かしてから返す（C# と同じ）
                if (cur.returnSlot < 0) cur.returnSlot = cur.temp();
                out().emit(Op.STORE_LOCAL, cur.returnSlot);
                leave("return", 0, () -> {
                    out().emit(Op.LOAD_LOCAL, cur.returnSlot);
                    out().emit(Op.RETURN);
                });
            }
            case Try t -> compileTry(t);
            case Throw t -> {
                if (t.value == null) {
                    out().emit(Op.LOAD_LOCAL, cur.caught.element());
                    out().emit(Op.RETHROW);
                } else {
                    expr(t.value);
                    out().emit(Op.THROW);
                }
            }
            case If i -> {
                Label otherwise = new Label();
                Label end = new Label();
                expr(i.test);
                out().jump(Op.JUMP_IF_FALSE, otherwise);
                body(i.then);
                if (i.otherwise != null) {
                    out().jump(Op.JUMP, end);
                    out().place(otherwise);
                    body(i.otherwise);
                } else {
                    out().place(otherwise);
                }
                out().place(end);
            }
            case While w -> {
                Label top = new Label();
                Label end = new Label();
                out().place(top);
                newPatternCells(w.test);
                expr(w.test);
                out().jump(Op.JUMP_IF_FALSE, end);
                loop(new Loop(end, top, cur.finallies.size()), w.body);
                out().jump(Op.JUMP, top);
                out().place(end);
            }
            case DoWhile d -> {
                Label top = new Label();
                Label cont = new Label();
                Label end = new Label();
                out().place(top);
                loop(new Loop(end, cont, cur.finallies.size()), d.body);
                out().place(cont);
                newPatternCells(d.test);
                expr(d.test);
                out().jump(Op.JUMP_IF_TRUE, top);
                out().place(end);
            }
            case For f -> compileFor(f);
            case ForEach f -> compileForEach(f);
            case Switch sw -> compileSwitch(sw);
            case Break b -> jumpTo(cur.loops.peek().brk(), cur.loops.peek().depth());
            case Continue c -> {
                for (Loop l : cur.loops) {
                    if (l.cont() != null) {
                        jumpTo(l.cont(), l.depth());
                        return;
                    }
                }
                throw new IllegalStateException("continue outside loop");
            }
            case Block b -> compileBlock(b.body);
            case ExprStmt e -> statementExpr(e.expr);
            case Empty e -> {
            }
            case ErrorStmt e -> throw new IllegalStateException("error statement");
        }
    }

    // ---- 例外（PC-6g） ----

    private void jumpTo(Label target, int depth) {
        leave(target, depth, () -> out().jump(Op.JUMP, target));
    }

    /** 囲む finally が {@code depth} 個になるまで内側から順に動かして、{@code go} で出る。 */
    private void leave(Object target, int depth, Runnable go) {
        if (cur.finallies.size() <= depth) {
            go.run();
            return;
        }
        Finally f = cur.finallies.element();
        int id = 0;
        while (id < f.exits.size() && f.exits.get(id).target() != target) id++;
        if (id == f.exits.size()) f.exits.add(new Exit(target, depth, go));
        out().emit(Op.INT, id + 1);
        out().emit(Op.STORE_LOCAL, f.kind);
        out().jump(Op.JUMP, f.start);
    }

    /**
     * {@code try} 文。誤りを受ける所は {@link FunctionProto.Handler} の表に置く（内側の try が先）。例外は実行器が演算スタックに積んで
     * フィルター（{@code when}）か catch の頭へ移る。finally は、最後まで進んだとき・外へ出るとき・巻き戻しの途中の 3 通りから入る。
     */
    private void compileTry(Try t) {
        Finally fin = t.finallyBody == null ? null : new Finally(cur.temp());
        if (fin != null) cur.finallies.push(fin);
        Label end = new Label();
        int from = out().size;
        compileBlock(t.body.body);
        int to = out().size;
        out().jump(Op.JUMP, end);
        for (CatchClause c : t.catches) {
            out().span = c.span();
            Symbol sym = c.name == null ? null : symbol(c.name);
            int hidden = cur.temp();
            int filter = -1;
            if (c.guard != null) {
                filter = out().size;
                catchVariable(sym);
                newPatternCells(c.guard);
                expr(c.guard);
                out().emit(Op.END_FILTER);
            }
            int target = out().size;
            out().emit(Op.STORE_LOCAL, hidden);
            if (c.guard == null) {
                out().emit(Op.LOAD_LOCAL, hidden);
                catchVariable(sym);
            }
            String type = c.type == null ? Exceptions.ROOT : ((Type.Opaque) typeOf(c.type)).name();
            cur.handlers.add(new FunctionProto.Handler(from, to, type, filter, target, -1, false));
            cur.caught.push(hidden);
            compileBlock(c.body.body);
            cur.caught.pop();
            out().jump(Op.JUMP, end);
        }
        out().place(end);
        if (fin == null) return;
        int covered = out().size;
        out().span = t.finallyBody.span();
        out().emit(Op.INT, 0);
        out().emit(Op.STORE_LOCAL, fin.kind);
        out().place(fin.start);
        cur.handlers.add(new FunctionProto.Handler(from, covered, null, -1, fin.start.target, fin.kind, awaits(t.finallyBody)));
        cur.finallies.pop();
        compileBlock(t.finallyBody.body);
        out().emit(Op.END_FINALLY, fin.kind);
        for (int i = 0; i < fin.exits.size(); i++) {
            Label next = new Label();
            out().emit(Op.LOAD_LOCAL, fin.kind);
            out().emit(Op.INT, i + 1);
            out().emit(Op.EQ);
            out().jump(Op.JUMP_IF_FALSE, next);
            Exit x = fin.exits.get(i);
            leave(x.target(), x.depth(), x.go());
            out().place(next);
        }
    }

    /** 中で {@code await} するか（内側の関数・ラムダは別）。 */
    private static boolean awaits(Node body) {
        Deque<Node> stack = new ArrayDeque<>(List.of(body));
        while (!stack.isEmpty()) {
            Node n = stack.pop();
            if (n instanceof Await) return true;
            if (!(n instanceof Lambda) && !(n instanceof FunctionDecl)) n.children().forEach(stack::push);
        }
        return false;
    }

    /** 積んである例外を catch の変数に入れる（変数がなければ捨てる）。 */
    private void catchVariable(Symbol sym) {
        if (sym == null) {
            out().emit(Op.POP);
            return;
        }
        int slot = cur.allocate(sym);
        if (captured.contains(sym)) out().emit(Op.NEW_CELL, slot);
        store(sym);
    }

    private void loop(Loop l, Stmt b) {
        cur.loops.push(l);
        body(b);
        cur.loops.pop();
    }

    private void compileFor(For f) {
        // for の頭の変数はループ全体で 1 つ（C# と同じ）
        if (f.init instanceof VarDecl v) {
            List<Symbol> declared = new ArrayList<>();
            for (Declarator d : v.declarators) declared.add(symbol(d.name));
            enterScope(declared, List.of());
            for (Declarator d : v.declarators) newPatternCells(d.init);
            compileStmt(v);
        } else if (f.init instanceof ExprStmt es) {
            if (Ast.deconstruction(es.expr) instanceof Assign a) declareDeconstructed(a);
            newPatternCells(es.expr);
            compileStmt(f.init);
        }
        Label top = new Label();
        Label cont = new Label();
        Label end = new Label();
        out().place(top);
        newPatternCells(f.test, f.update);
        if (f.test != null) {
            expr(f.test);
            out().jump(Op.JUMP_IF_FALSE, end);
        }
        loop(new Loop(end, cont, cur.finallies.size()), f.body);
        out().place(cont);
        if (f.update != null) statementExpr(f.update);
        out().jump(Op.JUMP, top);
        out().place(end);
    }

    private void compileForEach(ForEach f) {
        Type iterable = typeOf(f.iterable);
        if (iterable instanceof Type.ListOf || iterable instanceof Type.Seq || iterable instanceof Type.MapOf || iterable instanceof Type.Coll) {
            compileForEachEnumerable(f, Types.elementOf(iterable));
            return;
        }
        int arr = cur.temp();
        int idx = cur.temp();
        Type element = iterable instanceof Type.Array a ? a.element() : isString(iterable) ? Types.CHAR : Types.JSON;
        newPatternCells(f.iterable);
        expr(f.iterable);
        out().emit(Op.STORE_LOCAL, arr);
        out().emit(Op.INT, 0);
        out().emit(Op.STORE_LOCAL, idx);
        Label top = new Label();
        Label cont = new Label();
        Label end = new Label();
        out().place(top);
        out().span = f.iterable.span();
        out().emit(Op.LOAD_LOCAL, idx);
        out().emit(Op.LOAD_LOCAL, arr);
        out().emit(Op.ARRAY_LEN);
        out().emit(Op.LT_I);
        out().jump(Op.JUMP_IF_FALSE, end);
        out().emit(Op.LOAD_LOCAL, arr);
        out().emit(Op.LOAD_LOCAL, idx);
        out().emit(element == Types.JSON && !(iterable instanceof Type.Array) ? Op.GET_INDEX : Op.GET_ELEMENT);
        forEachVariable(f, element);
        out().span = f.span();
        loop(new Loop(end, cont, cur.finallies.size()), f.body);
        out().place(cont);
        out().emit(Op.LOAD_LOCAL, idx);
        out().emit(Op.INT, 1);
        out().emit(Op.ADD_I);
        out().emit(Op.STORE_LOCAL, idx);
        out().jump(Op.JUMP, top);
        out().place(end);
    }

    /**
     * {@code List<T>}・{@code IEnumerable<T>} の foreach（PC-2）。C# の列挙子と同じく、次の要素を読むたびに元の版を確かめ、
     * 途中で List・Dictionary に足した・消した（辞書は足した・空にした）なら誤りにする。配列と dynamic は版を見ない（上の形）。
     */
    private void compileForEachEnumerable(ForEach f, Type element) {
        int src = cur.temp();
        int items = cur.temp();
        int ver = cur.temp();
        int idx = cur.temp();
        newPatternCells(f.iterable);
        expr(f.iterable);
        out().emit(Op.DUP);
        out().emit(Op.STORE_LOCAL, src);
        out().span = f.iterable.span();
        out().emit(Op.ITER_START);
        out().emit(Op.STORE_LOCAL, ver);
        out().emit(Op.STORE_LOCAL, items);
        out().emit(Op.INT, 0);
        out().emit(Op.STORE_LOCAL, idx);
        Label top = new Label();
        Label cont = new Label();
        Label end = new Label();
        out().place(top);
        out().span = f.iterable.span();
        out().emit(Op.ITER_NEXT, src, items, ver, idx, 0);
        out().ref(end, out().size - 1);
        forEachVariable(f, element);
        out().span = f.span();
        loop(new Loop(end, cont, cur.finallies.size()), f.body);
        out().place(cont);
        out().jump(Op.JUMP, top);
        out().place(end);
    }

    /**
     * 積んである要素を foreach の変数に入れる（分解なら要素ごとに。PC-6e）。変数は反復ごとに別の格納場所（C# 5 以降と同じ）。
     */
    private void forEachVariable(ForEach f, Type element) {
        if (f.target == null) {
            Symbol var = symbol(f.name);
            int slot = cur.allocate(var);
            if (captured.contains(var)) out().emit(Op.NEW_CELL, slot);
            convert(element, var.type());
            store(var);
            return;
        }
        enterScope(declaredSymbols(f.target), List.of());
        int value = cur.temp();
        out().emit(Op.STORE_LOCAL, value);
        List<Part> parts = new ArrayList<>();
        split(f.target, value, element, path(f.iterable) + "[…]", Map.of(), parts);
        assignParts(parts);
    }

    // ==================================================================
    // 分解（PC-6e）
    // ==================================================================

    /** 分解の左 1 つ: 入れる場所と、値を置いた一時の枠。 */
    private record Part(Expr target, int[] place, int value, Type from, Type runtimeCheck, String path) {
    }

    private List<Symbol> declaredSymbols(Expr target) {
        List<Symbol> out = new ArrayList<>();
        for (DeclExpr d : Ast.declaredVariables(target)) out.add(symbol(d.name));
        return out;
    }

    private void declareDeconstructed(Assign a) {
        enterScope(declaredSymbols(a.target), List.of());
    }

    /** 文として書いた式（値を捨てる）。 */
    private void statementExpr(Expr e) {
        Assign a = Ast.deconstruction(e);
        if (a != null) {
            compileDeconstruction(a);
            return;
        }
        expr(e);
        out().emit(Op.POP);
    }

    /**
     * {@code (a, xs[i], var c) = 値;}。C# と同じ順に動かす: 左辺の受け手と添字（左から）→ 右辺の要素（左から）→ 変換と dynamic の検査（左から）→
     * 代入（左から）。値はすべて一時の枠に置いてから入れるので、{@code (a, b) = (b, a);} で入れ替わる。
     */
    private void compileDeconstruction(Assign a) {
        Map<Expr, int[]> places = new IdentityHashMap<>();
        evaluatePlaces(a.target, places);
        List<Part> parts = new ArrayList<>();
        evaluateParts(a.target, a.value, places, parts);
        assignParts(parts);
    }

    private void evaluatePlaces(Expr target, Map<Expr, int[]> places) {
        switch (target) {
            case TupleExpr t -> t.elements.forEach(e -> evaluatePlaces(e, places));
            case Member m -> {
                int obj = cur.temp();
                expr(m.object);
                out().emit(Op.STORE_LOCAL, obj);
                places.put(m, new int[]{obj});
            }
            case Index i -> {
                int obj = cur.temp();
                int idx = cur.temp();
                place(i, obj, idx);
                places.put(i, new int[]{obj, idx});
            }
            default -> {
            }
        }
    }

    private void evaluateParts(Expr target, Expr value, Map<Expr, int[]> places, List<Part> parts) {
        if (target instanceof TupleExpr t && value instanceof TupleExpr v) {
            for (int i = 0; i < t.elements.size(); i++) evaluateParts(t.elements.get(i), Arguments.value(v.elements.get(i)), places, parts);
            return;
        }
        int slot = cur.temp();
        Type check = this.check.runtimeChecks().get(value);
        if (check == null) {
            expr(value);
        } else {
            // dynamic の検査は、ほかの要素を読み終えてから（C# の変換と同じ順）
            Span saved = out().span;
            out().span = value.span();
            exprCore(value);
            out().span = saved;
        }
        out().emit(Op.STORE_LOCAL, slot);
        if (target instanceof TupleExpr) split(target, slot, typeOf(value), path(value), places, parts);
        else parts.add(new Part(target, places.get(target), slot, typeOf(value), check, path(value)));
    }

    /** 枠 {@code slot} の値（タプル・KeyValuePair・record）を要素ごとに読み、一時の枠に置く。 */
    private void split(Expr target, int slot, Type type, String path, Map<Expr, int[]> places, List<Part> parts) {
        if (!(target instanceof TupleExpr t)) {
            Type to = isDiscard(target) ? null : targetType(target instanceof DeclExpr d ? d.name : target);
            boolean dynamic = type == Types.JSON && to != null && to != Types.JSON;
            parts.add(new Part(target, places.get(target), slot, type, dynamic ? to : null, path));
            return;
        }
        List<Type> elements = com.nishiyu.lunex.script.lang.check.Checker.components(type);
        List<String> fields = type instanceof Type.Obj o ? List.copyOf(o.fields().keySet()) : null;
        for (int i = 0; i < elements.size(); i++) {
            String item = fields != null ? fields.get(i) : type instanceof Type.Tuple x ? x.nameAt(i) : i == 0 ? "Key" : "Value";
            int part = cur.temp();
            out().emit(Op.LOAD_LOCAL, slot);
            if (fields != null) out().emit(Op.GET_PROPERTY, name(item));
            else out().emit(Op.TUPLE_ITEM, i);
            out().emit(Op.STORE_LOCAL, part);
            split(t.elements.get(i), part, elements.get(i), path + "." + item, places, parts);
        }
    }

    private void assignParts(List<Part> parts) {
        for (Part p : parts) {
            if (isDiscard(p.target)) continue;
            Type to = targetType(p.target instanceof DeclExpr d ? d.name : p.target);
            if (p.runtimeCheck == null && !converts(p.from, to)) continue;
            out().emit(Op.LOAD_LOCAL, p.value);
            if (p.runtimeCheck != null) out().emit(Op.CHECK_TYPE, checkType(p.runtimeCheck), name(p.path));
            else convert(p.from, to);
            out().emit(Op.STORE_LOCAL, p.value);
        }
        for (Part p : parts) {
            if (isDiscard(p.target)) continue;
            switch (p.target) {
                case DeclExpr d -> {
                    out().emit(Op.LOAD_LOCAL, p.value);
                    store(symbol(d.name));
                }
                case Ident id -> {
                    out().emit(Op.LOAD_LOCAL, p.value);
                    store(symbol(id));
                }
                case Member m -> {
                    out().emit(Op.LOAD_LOCAL, p.place[0]);
                    out().emit(Op.LOAD_LOCAL, p.value);
                    out().emit(Op.SET_MEMBER, name(m.property.name));
                    out().emit(Op.POP);
                }
                case Index i -> {
                    out().emit(Op.LOAD_LOCAL, p.place[0]);
                    out().emit(Op.LOAD_LOCAL, p.place[1]);
                    out().emit(Op.LOAD_LOCAL, p.value);
                    out().emit(setOp(i));
                    out().emit(Op.POP);
                }
                default -> throw new IllegalStateException("deconstruction target");
            }
        }
    }

    /** 破棄 {@code _}（宣言の {@code var _} と、変数でない {@code _}）。 */
    private boolean isDiscard(Expr target) {
        return target instanceof DeclExpr d ? d.isDiscard() : target instanceof Ident id && symbol(id) == null;
    }

    /**
     * switch 文。{@code case} のパターンを書いた順に調べ（{@code when} があればそれも）、合った節へ飛ぶ。どれにも合わなければ
     * {@code default}（書いた位置によらない。C# と同じ）、なければ終わりへ。
     */
    private void compileSwitch(Switch sw) {
        int disc = cur.temp();
        Type discType = typeOf(sw.discriminant);
        expr(sw.discriminant);
        out().emit(Op.STORE_LOCAL, disc);
        // switch の節は全体で 1 つの範囲（C# と同じ）
        List<Symbol> declared = new ArrayList<>();
        List<FunctionDecl> fns = new ArrayList<>();
        for (SwitchCase c : sw.cases) collectDeclarations(c.body, declared, fns);
        enterScope(declared, fns);
        for (SwitchCase c : sw.cases) blockPatternCells(c.body);
        Label end = new Label();
        List<Label> labels = new ArrayList<>();
        Label dflt = null;
        for (SwitchCase c : sw.cases) {
            Label l = new Label();
            labels.add(l);
            if (c.pattern == null) {
                dflt = l;
                continue;
            }
            Label next = new Label();
            out().span = c.pattern.span();
            newPatternCells(c.pattern, c.guard);
            testPattern(c.pattern, disc, discType, next);
            if (c.guard != null) {
                expr(c.guard);
                out().jump(Op.JUMP_IF_FALSE, next);
            }
            out().jump(Op.JUMP, l);
            out().place(next);
        }
        out().jump(Op.JUMP, dflt != null ? dflt : end);
        cur.loops.push(new Loop(end, null, cur.finallies.size()));
        for (int k = 0; k < sw.cases.size(); k++) {
            out().place(labels.get(k));
            for (Stmt s : sw.cases.get(k).body) compileStmt(s);
        }
        cur.loops.pop();
        out().place(end);
    }

    // ==================================================================
    // パターン（PC-6b）
    // ==================================================================

    /**
     * 枠 {@code slot} の値（型 {@code input}）がパターンに合わなければ {@code fail} へ飛ぶ。合えば続き、パターンの変数に値を入れる。
     * {@code and} は両方、{@code or} は左が合わなければ右、{@code not} は中が合えば失敗。
     */
    private void testPattern(Pattern p, int slot, Type input, Label fail) {
        Span saved = out().span;
        out().span = p.span();
        try {
            switch (p) {
                case DiscardPattern d -> {
                }
                case ConstantPattern c -> {
                    Type t = check.patternTypes().get(c);
                    if (t != null) {
                        typeTest(t, slot, input, fail);
                        return;
                    }
                    out().emit(Op.LOAD_LOCAL, slot);
                    exprTo(c.value, Types.nonNull(Types.widen(input)));
                    out().emit(Op.EQ);
                    out().jump(Op.JUMP_IF_FALSE, fail);
                }
                case RelationalPattern r -> {
                    Type nn = Types.nonNull(Types.widen(input));
                    if (Types.isNullable(input)) {
                        out().emit(Op.LOAD_LOCAL, slot);
                        out().emit(Op.NULL);
                        out().emit(Op.EQ);
                        out().jump(Op.JUMP_IF_TRUE, fail);
                    }
                    boolean isEnum = nn instanceof Type.EnumType;
                    boolean isDouble = nn == Types.DOUBLE;
                    out().emit(Op.LOAD_LOCAL, slot);
                    if (isEnum) out().emit(Op.E2I);
                    if (nn == Types.CHAR) out().emit(Op.C2I); // char は値で比べる（PC-6h）
                    exprTo(r.value, isDouble ? Types.DOUBLE : isEnum ? null : Types.INT);
                    if (isEnum) out().emit(Op.E2I);
                    out().emit(switch (r.op) {
                        case "<" -> isDouble ? Op.LT_D : Op.LT_I;
                        case "<=" -> isDouble ? Op.LE_D : Op.LE_I;
                        case ">" -> isDouble ? Op.GT_D : Op.GT_I;
                        default -> isDouble ? Op.GE_D : Op.GE_I;
                    });
                    out().jump(Op.JUMP_IF_FALSE, fail);
                }
                case TypePattern t -> {
                    typeTest(check.patternTypes().get(t), slot, input, fail);
                    if (t.designation != null && !t.designation.name.equals("_")) {
                        Symbol sym = symbol(t.designation);
                        if (!cur.slots.containsKey(sym)) {
                            int s = cur.allocate(sym);
                            if (captured.contains(sym)) out().emit(Op.NEW_CELL, s);
                        }
                        out().emit(Op.LOAD_LOCAL, slot);
                        store(sym);
                    }
                }
                case NotPattern n -> {
                    Label innerFail = new Label();
                    testPattern(n.operand, slot, input, innerFail);
                    out().jump(Op.JUMP, fail);
                    out().place(innerFail);
                }
                case BinaryPattern b -> {
                    if (b.op.equals("and")) {
                        testPattern(b.left, slot, input, fail);
                        testPattern(b.right, slot, input, fail);
                    } else {
                        Label right = new Label();
                        Label ok = new Label();
                        testPattern(b.left, slot, input, right);
                        out().jump(Op.JUMP, ok);
                        out().place(right);
                        testPattern(b.right, slot, input, fail);
                        out().place(ok);
                    }
                }
            }
        } finally {
            out().span = saved;
        }
    }

    /**
     * 型のパターン。調べる値の型がその型（か派生の型）なら null でないかだけを見る。dynamic の値と、ホストの型の派生の型
     * （{@code Entity} の値の {@code is Mob}）は {@link Op#IS_TYPE} で実行時の型を見る。
     */
    private void typeTest(Type t, int slot, Type input, Label fail) {
        Type in = Types.nonNull(Types.widen(input));
        boolean runtime = in == Types.JSON || (in instanceof Type.Opaque s && t instanceof Type.Opaque to && !s.isSubtypeOf(to));
        out().emit(Op.LOAD_LOCAL, slot);
        if (runtime) {
            out().emit(Op.IS_TYPE, checkType(t));
            out().jump(Op.JUMP_IF_FALSE, fail);
        } else {
            out().emit(Op.NULL);
            out().emit(Op.EQ);
            out().jump(Op.JUMP_IF_TRUE, fail);
        }
    }

    /** {@code x is パターン}: 合えば true。 */
    private void compileIs(IsPattern ip) {
        int slot = cur.temp();
        expr(ip.subject);
        out().emit(Op.STORE_LOCAL, slot);
        Label fail = new Label();
        Label end = new Label();
        testPattern(ip.pattern, slot, typeOf(ip.subject), fail);
        out().emit(Op.TRUE);
        out().jump(Op.JUMP, end);
        out().place(fail);
        out().emit(Op.FALSE);
        out().place(end);
    }

    /** {@code x switch { … }}: 腕を上から調べ、最初に合った腕の値。どれにも合わなければ実行時の誤り（網羅の検査で起きない）。 */
    private void compileSwitchExpr(SwitchExpr sx) {
        int slot = cur.temp();
        Type input = typeOf(sx.subject);
        Type result = typeOf(sx);
        expr(sx.subject);
        out().emit(Op.STORE_LOCAL, slot);
        Label end = new Label();
        for (SwitchArm arm : sx.arms) {
            Label next = new Label();
            newPatternCells(arm.pattern, arm.guard, arm.value);
            testPattern(arm.pattern, slot, input, next);
            if (arm.guard != null) {
                expr(arm.guard);
                out().jump(Op.JUMP_IF_FALSE, next);
            }
            exprTo(arm.value, result);
            out().jump(Op.JUMP, end);
            out().place(next);
        }
        out().span = sx.span();
        out().emit(Op.LOAD_LOCAL, slot);
        out().emit(Op.NO_MATCH);
        out().place(end);
    }

    // ==================================================================
    // 式
    // ==================================================================

    private static boolean isDoubleTarget(Type t) {
        return t != null && Types.nonNull(t) == Types.DOUBLE;
    }

    private static boolean converts(Type from, Type to) {
        return from != null && to != null && Types.needsConversion(from, to);
    }

    /** int の値を double の、char の値を int・double の場所へ入れるなら変換する（タプルは要素ごとに。PC-6e）。null はそのまま。 */
    private void convert(Type from, Type to) {
        if (!converts(from, to)) return;
        charToInt(from);
        if (isDoubleTarget(to)) out().emit(Op.I2D);
        else if (Types.nonNull(to) != Types.INT) out().emit(Op.CONVERT_TUPLE, checkType(Types.nonNull(to)));
    }

    private static boolean isChar(Type t) {
        return t != null && Types.nonNull(t) == Types.CHAR;
    }

    /** 積んである値が char なら int にする（C# の char は計算・大小の比較の前に int になる。PC-6h）。 */
    private void charToInt(Type t) {
        if (isChar(t)) out().emit(Op.C2I);
    }

    /** 計算する項。文字列の連結（{@code concat}）でなければ char を int にする。 */
    private void operand(Expr e, boolean concat) {
        expr(e);
        if (!concat) charToInt(typeOf(e));
    }

    private static boolean concatenates(String op, Type left, Type right) {
        return op.equals("+") && (isString(left) || isString(right));
    }

    private void exprTo(Expr e, Type target) {
        expr(e);
        if (target != null && !Types.containsTypeVar(target) && !check.runtimeChecks().containsKey(e)) convert(typeOf(e), target);
    }

    private void expr(Expr e) {
        Span saved = out().span;
        out().span = e.span();
        try {
            exprCore(e);
            Type rt = check.runtimeChecks().get(e);
            if (rt != null) {
                out().span = e.span();
                out().emit(Op.CHECK_TYPE, checkType(rt), name(path(e)));
            }
        } finally {
            out().span = saved;
        }
    }

    private void exprCore(Expr e) {
        switch (e) {
            case Ident id -> {
                Symbol s = symbol(id);
                if (s.kind() == Symbol.Kind.PROPERTY) {
                    load(self());
                    out().emit(Op.GET_PROPERTY, name(s.name()));
                } else {
                    load(s);
                    if (s.computed()) out().emit(Op.CALL, 0); // 式のプロパティ（PC-6i）
                }
            }
            case Ast.ThisExpr t -> load(self());
            case NumberLit n -> {
                if (n.integer) out().emit(Op.INT, (int) n.intValue);
                else out().emit(Op.CONST, constant(n.value));
            }
            case StringLit s -> out().emit(Op.CONST, constant(s.value));
            case CharLit c -> out().emit(Op.CONST, constant(c.value));
            case NameOf n -> out().emit(Op.CONST, constant(n.name()));
            case DefaultExpr d -> emitDefault(typeOf(d));
            case NotNull n -> {
                // x! は検査だけの書き方で、実行時は何もしない（PC-6h）
                if (isChainLink(n)) chainTop(n);
                else expr(n.operand);
            }
            case FromEnd f -> throw new IllegalStateException("^ outside an index");
            case RangeExpr r -> throw new IllegalStateException("range outside an index");
            case InterpolatedString t -> {
                int parts = 0;
                for (int i = 0; i < t.cooked.size(); i++) {
                    if (!t.cooked.get(i).isEmpty()) {
                        out().emit(Op.CONST, constant(t.cooked.get(i)));
                        parts++;
                    }
                    if (i < t.exprs.size()) {
                        expr(t.exprs.get(i));
                        InterpolatedString.HoleFormat h = t.formats.get(i);
                        if (h != null) {
                            if (h.width() == null) out().emit(Op.INT, 0);
                            else expr(h.width());
                            out().span = t.exprs.get(i).span();
                            out().emit(Op.FORMAT, h.format() == null ? -1 : name(h.format()));
                            out().span = t.span();
                        }
                        parts++;
                    }
                }
                out().emit(Op.INTERP, parts);
            }
            case BoolLit b -> out().emit(b.value ? Op.TRUE : Op.FALSE);
            case NullLit n -> out().emit(Op.NULL);
            case ArrayLit a -> {
                Type element = Types.elementOf(typeOf(a));
                for (Expr el : a.elements) exprTo(el, element);
                out().emit(Op.NEW_ARRAY, a.elements.size());
                if (Types.nonNull(typeOf(a)) instanceof Type.Coll) out().emit(Op.CALL_METHOD, name("$SetOf"), 0); // HashSet<int> s = [1, 2];
            }
            case NamedArg n -> throw new IllegalStateException("named argument outside a call");
            case OutArg o -> throw new IllegalStateException("out argument outside a call");
            case DeclExpr d -> throw new IllegalStateException("declaration outside a deconstruction");
            case TupleExpr t -> {
                Type.Tuple type = (Type.Tuple) Types.nonNull(typeOf(t));
                for (int i = 0; i < t.elements.size(); i++) exprTo(Arguments.value(t.elements.get(i)), type.elements().get(i));
                out().emit(Op.NEW_TUPLE, t.elements.size());
            }
            case Lambda l -> {
                int idx = compileFunction(l, (Type.Function) typeOf(l));
                emitClosure(idx);
            }
            case Unary u -> compileUnary(u);
            case Update u -> compileUpdate(u);
            case Binary b -> compileBinary(b);
            case Assign a -> compileAssign(a);
            case Conditional c -> {
                Type rt = typeOf(c);
                Label otherwise = new Label();
                Label end = new Label();
                expr(c.test);
                out().jump(Op.JUMP_IF_FALSE, otherwise);
                exprTo(c.then, rt);
                out().jump(Op.JUMP, end);
                out().place(otherwise);
                exprTo(c.otherwise, rt);
                out().place(end);
            }
            case Call c -> chainTop(c);
            case Member m -> chainTop(m);
            case Index i -> chainTop(i);
            case New n -> {
                Type t = Types.nonNull(typeOf(n));
                if (Exceptions.isException(t)) {
                    Type.Function ctor = check.constructors().get(n);
                    arguments(n.args, ctor);
                    out().span = n.span();
                    int roles = 0;
                    List<Exceptions.Role> list = Exceptions.roles(ctor);
                    for (int i = 0; i < list.size(); i++) roles |= (list.get(i).ordinal() + 1) << (2 * i);
                    out().emit(Op.NEW_EXCEPTION, name(((Type.Opaque) t).name()), roles);
                } else if (t instanceof Type.Obj record) {
                    // new Pos(1, 2, 3)（項目を宣言の順に並べてから作る。PC-3）
                    Type.Function ctor = com.nishiyu.lunex.script.lang.check.Checker.recordConstructor(record);
                    recordArguments(n.args, ctor, record);
                    int[] args = new int[2 + record.fields().size()];
                    args[0] = record.fields().size();
                    args[1] = name(record.name() == null ? "" : record.name());
                    int i = 2;
                    for (String field : record.fields().keySet()) args[i++] = name(field);
                    out().span = n.span();
                    out().emit(Op.NEW_OBJECT, args);
                } else if (t instanceof Type.ListOf) {
                    // new List<T>() は空、new List<T>(xs) は xs の写し（LINQ の並びは列挙して 1 つずつ足す。C# の List の作り方と同じ）
                    if (n.args.isEmpty()) {
                        out().emit(Op.NEW_ARRAY, 0);
                    } else {
                        expr(n.args.get(0));
                        out().span = n.span();
                        out().emit(Op.CALL_METHOD, name("$NewList"), 0);
                    }
                } else if (t instanceof Type.Coll c) {
                    if (n.args.isEmpty()) {
                        out().emit(Op.NEW_COLL, c.kind().ordinal());
                    } else {
                        expr(n.args.get(0));
                        out().span = n.span();
                        out().emit(Op.CALL_METHOD, name("$New" + switch (c.kind()) {
                            case SET -> "Set";
                            case QUEUE -> "Queue";
                            case STACK -> "Stack";
                        }), 0);
                    }
                } else if (t == Types.BUILDER) {
                    if (n.args.isEmpty()) out().emit(Op.NULL);
                    else expr(n.args.get(0));
                    out().emit(Op.NEW_COLL, Op.NEW_BUILDER);
                } else {
                    for (Expr a : n.args) {
                        expr(a);
                        out().emit(Op.POP);
                    }
                    out().emit(Op.NEW_MAP);
                }
            }
            case Cast c -> {
                expr(c.operand);
                if (check.runtimeChecks().containsKey(c.operand)) return; // 検査が変換も行う
                Type target = typeOf(c.type);
                Type from = Types.nonNull(typeOf(c.operand));
                if (target == Types.INT && from == Types.DOUBLE) out().emit(Op.D2I);
                else if (target == Types.CHAR && from == Types.INT) out().emit(Op.I2C);
                else if (target == Types.INT && from instanceof Type.EnumType) out().emit(Op.E2I);
                else if (target instanceof Type.EnumType et && from == Types.INT) {
                    contract.put("enum " + et.name(), et.describe());
                    out().emit(Op.TO_ENUM, constant(et));
                } else convert(typeOf(c.operand), target);
            }
            case Await a -> {
                expr(a.operand);
                out().emit(Op.AWAIT);
            }
            case ThrowExpr t -> {
                expr(t.value);
                out().emit(Op.THROW);
            }
            case IsPattern ip -> compileIs(ip);
            case SwitchExpr sx -> compileSwitchExpr(sx);
            case WithExpr w -> {
                Type.Obj record = (Type.Obj) typeOf(w);
                expr(w.operand);
                int[] args = new int[1 + w.inits.size()];
                args[0] = w.inits.size();
                for (int i = 0; i < w.inits.size(); i++) {
                    WithInit init = w.inits.get(i);
                    exprTo(init.value, record.fields().get(init.name.name).type());
                    args[1 + i] = name(init.name.name);
                }
                out().span = w.span();
                out().emit(Op.WITH, args);
            }
            case ErrorExpr x -> throw new IllegalStateException("error expression");
        }
    }

    private void compileUnary(Unary u) {
        switch (u.op) {
            case "!" -> {
                expr(u.operand);
                out().emit(Op.NOT);
            }
            case "~" -> {
                operand(u.operand, false);
                out().emit(Op.BNOT);
            }
            case "+" -> operand(u.operand, false);
            default -> {
                if (u.operand instanceof NumberLit n && n.integer && n.intValue == 2147483648L && !n.parenthesized) {
                    out().emit(Op.INT, Integer.MIN_VALUE);
                    return;
                }
                operand(u.operand, false);
                out().emit(Types.nonNull(typeOf(u.operand)) == Types.DOUBLE ? Op.NEG_D : Op.NEG_I);
            }
        }
    }

    private static boolean isString(Type t) {
        Type n = t == null ? null : Types.nonNull(t);
        return n == Types.STRING || n instanceof Type.StringLiteral;
    }

    /** 二項演算の命令（{@code +} は文字列なら連結）。 */
    private void binaryOp(String op, Type left, Type right) {
        Type l = Types.nonNull(left);
        Type r = Types.nonNull(right);
        boolean dbl = l == Types.DOUBLE || r == Types.DOUBLE;
        int code = switch (op) {
            case "+" -> concatenates(op, l, r) ? Op.CONCAT : dbl ? Op.ADD_D : Op.ADD_I;
            case "-" -> dbl ? Op.SUB_D : Op.SUB_I;
            case "*" -> dbl ? Op.MUL_D : Op.MUL_I;
            case "/" -> dbl ? Op.DIV_D : Op.DIV_I;
            case "%" -> dbl ? Op.MOD_D : Op.MOD_I;
            case "<" -> dbl ? Op.LT_D : Op.LT_I;
            case "<=" -> dbl ? Op.LE_D : Op.LE_I;
            case ">" -> dbl ? Op.GT_D : Op.GT_I;
            case ">=" -> dbl ? Op.GE_D : Op.GE_I;
            case "&" -> Op.BAND;
            case "|" -> Op.BOR;
            case "^" -> Op.BXOR;
            case "<<" -> Op.SHL;
            case ">>" -> Op.SHR;
            default -> throw new IllegalStateException("operator " + op);
        };
        out().emit(code);
    }

    private void compileBinary(Binary b) {
        switch (b.op) {
            case "&&", "||" -> {
                Label end = new Label();
                expr(b.left);
                out().emit(Op.DUP);
                out().jump(b.op.equals("&&") ? Op.JUMP_IF_FALSE : Op.JUMP_IF_TRUE, end);
                out().emit(Op.POP);
                expr(b.right);
                out().place(end);
            }
            case "??" -> {
                Type rt = typeOf(b);
                Label keep = new Label();
                Label end = new Label();
                expr(b.left);
                out().jump(Op.JUMP_IF_NOT_NULL, keep);
                exprTo(b.right, rt);
                out().jump(Op.JUMP, end);
                out().place(keep);
                convert(Types.nonNull(typeOf(b.left)), rt);
                out().place(end);
            }
            case "==", "!=" -> {
                expr(b.left);
                expr(b.right);
                out().emit(b.op.equals("==") ? Op.EQ : Op.NE);
            }
            default -> {
                if (Types.nonNull(typeOf(b.left)) instanceof Type.EnumType) {
                    // enum の大小は値で比べる（PC-6a）
                    expr(b.left);
                    out().emit(Op.E2I);
                    expr(b.right);
                    out().emit(Op.E2I);
                    binaryOp(b.op, Types.INT, Types.INT);
                    return;
                }
                boolean concat = concatenates(b.op, typeOf(b.left), typeOf(b.right));
                operand(b.left, concat);
                operand(b.right, concat);
                binaryOp(b.op, typeOf(b.left), typeOf(b.right));
            }
        }
    }

    /** 代入先の型（変数は宣言した型、項目・添字は検査器が記録した型）。 */
    private Type targetType(Expr target) {
        if (target instanceof Ident id) {
            Symbol s = symbol(id);
            return s.type();
        }
        return typeOf(target);
    }

    private void compileAssign(Assign a) {
        if (typeOf(a.target) instanceof Type.Event ev) {
            compileSubscription(a, ev);
            return;
        }
        Type declared = targetType(a.target);
        String op = a.op;
        switch (a.target) {
            case Ident id -> {
                Symbol s = symbol(id);
                if (op.equals("=")) {
                    exprTo(a.value, declared);
                    out().emit(Op.DUP);
                    store(s);
                } else if (op.equals("??=")) {
                    Label end = new Label();
                    load(s);
                    out().jump(Op.JUMP_IF_NOT_NULL, end);
                    exprTo(a.value, Types.nonNull(declared));
                    out().emit(Op.DUP);
                    store(s);
                    out().place(end);
                } else {
                    load(s);
                    compound(op, declared, a.value);
                    out().emit(Op.DUP);
                    store(s);
                }
            }
            case Member m -> {
                int obj = cur.temp();
                expr(m.object);
                out().emit(Op.STORE_LOCAL, obj);
                int nm = name(m.property.name);
                if (op.equals("=")) {
                    out().emit(Op.LOAD_LOCAL, obj);
                    exprTo(a.value, declared);
                    out().emit(Op.SET_MEMBER, nm);
                } else if (op.equals("??=")) {
                    Label end = new Label();
                    out().emit(Op.LOAD_LOCAL, obj);
                    out().emit(Op.GET_FIELD, nm);
                    out().jump(Op.JUMP_IF_NOT_NULL, end);
                    out().emit(Op.LOAD_LOCAL, obj);
                    exprTo(a.value, Types.nonNull(declared));
                    out().emit(Op.SET_MEMBER, nm);
                    out().place(end);
                } else {
                    out().emit(Op.LOAD_LOCAL, obj);
                    out().emit(Op.LOAD_LOCAL, obj);
                    out().emit(Op.GET_FIELD, nm);
                    compound(op, declared, a.value);
                    out().emit(Op.SET_MEMBER, nm);
                }
            }
            case Index i -> {
                int obj = cur.temp();
                int idx = cur.temp();
                int get = getOp(i);
                int set = setOp(i);
                place(i, obj, idx);
                if (op.equals("=")) {
                    out().emit(Op.LOAD_LOCAL, obj);
                    out().emit(Op.LOAD_LOCAL, idx);
                    exprTo(a.value, declared);
                    out().emit(set);
                } else if (op.equals("??=")) {
                    Label end = new Label();
                    out().emit(Op.LOAD_LOCAL, obj);
                    out().emit(Op.LOAD_LOCAL, idx);
                    out().emit(get);
                    out().jump(Op.JUMP_IF_NOT_NULL, end);
                    out().emit(Op.LOAD_LOCAL, obj);
                    out().emit(Op.LOAD_LOCAL, idx);
                    exprTo(a.value, Types.nonNull(declared));
                    out().emit(set);
                    out().place(end);
                } else {
                    out().emit(Op.LOAD_LOCAL, obj);
                    out().emit(Op.LOAD_LOCAL, idx);
                    out().emit(Op.LOAD_LOCAL, obj);
                    out().emit(Op.LOAD_LOCAL, idx);
                    out().emit(get);
                    compound(op, declared, a.value);
                    out().emit(set);
                }
            }
            default -> throw new IllegalStateException("assignment target");
        }
    }

    /**
     * {@code Tick += h}・{@code mob.Hurt += h}（PC-3）。ホストの購読の関数 {@code on}（一番外側は {@code .on}、型なら {@code Mob.on}）を
     * イベントの名前とハンドラーで呼ぶ。{@code -=} は外す関数 {@code off}。式の値は null（void）。
     */
    private void compileSubscription(Assign a, Type.Event ev) {
        String event;
        String fn = a.op.equals("-=") ? "off" : "on";
        switch (a.target) {
            case Ident id -> {
                event = id.name;
                requiredNatives.add("." + fn);
                contract.put(".on." + event, Types.display(ev));
                out().emit(Op.LOAD_GLOBAL, name(fn));
                out().emit(Op.CONST, constant(event));
                exprTo(a.value, ev.handler());
                out().span = a.span();
                out().emit(Op.CALL, 2);
            }
            case Member m -> {
                event = m.property.name;
                chainTop(m.object);
                if (Types.nonNull(typeOf(m.object)) instanceof Type.Opaque o && o.declaringType(event) != null) {
                    String owner = o.declaringType(event).name();
                    requiredNatives.add(owner + "." + fn);
                    contract.put(owner + ".on." + event, Types.display(ev));
                }
                out().emit(Op.CONST, constant(event));
                exprTo(a.value, ev.handler());
                out().span = a.span();
                out().emit(Op.CALL_METHOD, name(fn), 2);
            }
            default -> throw new IllegalStateException("event target");
        }
    }

    /** 積んである今の値と {@code e} を計算する（{@code c += (char)1} は int で計算して char に戻す。PC-6h）。 */
    private void compound(String op, Type target, Expr e) {
        String binop = op.substring(0, op.length() - 1);
        Type t = Types.nonNull(target);
        Type value = typeOf(e);
        boolean concat = concatenates(binop, t, value);
        if (!concat) charToInt(t);
        operand(e, concat);
        binaryOp(binop, t, value);
        if (t == Types.CHAR) out().emit(Op.I2C);
        boolean dbl = Types.nonNull(t) == Types.DOUBLE || Types.nonNull(value) == Types.DOUBLE;
        if (isDoubleTarget(target) && !dbl && !isString(t)) out().emit(Op.I2D);
    }

    private void compileUpdate(Update u) {
        Type t = targetType(u.target);
        boolean dbl = Types.nonNull(t) == Types.DOUBLE;
        int one = dbl ? constant(1.0) : -1;
        boolean chr = isChar(t);
        Runnable addOne = () -> {
            if (chr) out().emit(Op.C2I);
            if (dbl) out().emit(Op.CONST, one);
            else out().emit(Op.INT, 1);
            out().emit(u.op.equals("++") ? (dbl ? Op.ADD_D : Op.ADD_I) : (dbl ? Op.SUB_D : Op.SUB_I));
            if (chr) out().emit(Op.I2C); // 0 と 65535 の間を回る（C# の unchecked と同じ）
        };
        switch (u.target) {
            case Ident id -> {
                Symbol s = symbol(id);
                load(s);
                if (!u.prefix) out().emit(Op.DUP);
                addOne.run();
                if (u.prefix) out().emit(Op.DUP);
                store(s);
            }
            case Member m -> {
                int obj = cur.temp();
                int old = cur.temp();
                int nm = name(m.property.name);
                expr(m.object);
                out().emit(Op.STORE_LOCAL, obj);
                out().emit(Op.LOAD_LOCAL, obj);
                out().emit(Op.LOAD_LOCAL, obj);
                out().emit(Op.GET_FIELD, nm);
                out().emit(Op.DUP);
                out().emit(Op.STORE_LOCAL, old);
                addOne.run();
                out().emit(Op.SET_MEMBER, nm);
                if (!u.prefix) {
                    out().emit(Op.POP);
                    out().emit(Op.LOAD_LOCAL, old);
                }
            }
            case Index i -> {
                int obj = cur.temp();
                int idx = cur.temp();
                int old = cur.temp();
                place(i, obj, idx);
                out().emit(Op.LOAD_LOCAL, obj);
                out().emit(Op.LOAD_LOCAL, idx);
                out().emit(Op.LOAD_LOCAL, obj);
                out().emit(Op.LOAD_LOCAL, idx);
                out().emit(getOp(i));
                out().emit(Op.DUP);
                out().emit(Op.STORE_LOCAL, old);
                addOne.run();
                out().emit(setOp(i));
                if (!u.prefix) {
                    out().emit(Op.POP);
                    out().emit(Op.LOAD_LOCAL, old);
                }
            }
            default -> throw new IllegalStateException("update target");
        }
    }

    // ---- ?. の鎖 ----

    private static boolean isChainLink(Expr e) {
        if (e instanceof NotNull n) return !e.parenthesized && isChainLink(n.operand); // a?.B()!.C の ! は鎖を切らない（PC-6h）
        return !e.parenthesized && (e instanceof Member || e instanceof Index || e instanceof Call);
    }

    private void chainTop(Expr e) {
        Label end = new Label();
        chainLink(e, end);
        out().place(end);
    }

    private void chainObject(Expr object, Label end) {
        if (isChainLink(object)) {
            Span saved = out().span;
            out().span = object.span();
            chainLink(object, end);
            Type rt = check.runtimeChecks().get(object);
            if (rt != null) out().emit(Op.CHECK_TYPE, checkType(rt), name(path(object)));
            out().span = saved;
        } else {
            expr(object);
        }
    }

    private void chainLink(Expr e, Label end) {
        switch (e) {
            case Member m -> {
                if (enumConstant(m)) return;
                if (libraryMember(m) instanceof Symbol s) { // Storage.Max・Storage.Sort（PC-7）
                    out().span = m.property.span();
                    load(s);
                    return;
                }
                chainObject(m.object, end);
                if (m.optional) out().jump(Op.JUMP_IF_NULL, end);
                out().span = m.property.span();
                int item = tupleItem(m);
                if (item >= 0) {
                    out().emit(Op.TUPLE_ITEM, item);
                } else if (isFieldAccess(m)) {
                    out().emit(Types.nonNull(typeOf(m.object)) == Types.JSON ? Op.GET_FIELD : Op.GET_PROPERTY, name(m.property.name));
                } else {
                    requireMember(typeOf(m.object), m.property.name);
                    out().emit(Op.GET_MEMBER, name(m.property.name));
                }
            }
            case Index i -> {
                chainObject(i.object, end);
                if (i.optional) out().jump(Op.JUMP_IF_NULL, end);
                if (i.index instanceof RangeExpr r) {
                    slice(i, r);
                    return;
                }
                if (i.index instanceof FromEnd) out().emit(Op.DUP);
                indexExpr(i);
                out().span = i.span();
                out().emit(getOp(i));
            }
            case Call c -> callLink(c, end);
            case NotNull n -> chainObject(n.operand, end);
            default -> expr(e);
        }
    }

    /** 添字の式（{@code Dictionary} の鍵は鍵の型へ。{@code Dictionary<double, V>} の {@code d[1]} は 1.0 の鍵）。 */
    private void indexExpr(Index i) {
        if (i.index instanceof FromEnd f) {
            // 先に積んである元（読む側で DUP したもの）の長さから数える（PC-6h）
            position(f.operand);
            out().span = i.span();
            out().emit(Op.FROM_END);
        } else if (Types.nonNull(typeOf(i.object)) instanceof Type.MapOf m) {
            exprTo(i.index, m.key());
        } else if (Types.nonNull(typeOf(i.object)) == Types.JSON) {
            expr(i.index);
        } else {
            position(i.index);
        }
    }

    /** 位置（int。char の位置は int にする。{@code counts[c]}）。 */
    private void position(Expr e) {
        exprTo(e, Types.INT);
    }

    /** 代入先の受け手と添字を一時の枠に置く（{@code ^1} の長さは、右辺を計算する前に読む。C# と同じ）。 */
    private void place(Index i, int obj, int idx) {
        expr(i.object);
        out().emit(Op.STORE_LOCAL, obj);
        if (i.index instanceof FromEnd) out().emit(Op.LOAD_LOCAL, obj);
        indexExpr(i);
        out().emit(Op.STORE_LOCAL, idx);
    }

    /** {@code xs[a..b]}（PC-6h）。端を書いた順に計算してから、長さを読んで写す。 */
    private void slice(Index i, RangeExpr r) {
        Type t = Types.nonNull(typeOf(i.object));
        int form = t instanceof Type.ListOf ? Op.SLICE_LIST : isString(t) ? Op.SLICE_STRING : 0;
        if (r.start != null) {
            boolean back = r.start instanceof FromEnd;
            position(back ? ((FromEnd) r.start).operand : r.start);
            form |= Op.SLICE_START | (back ? Op.SLICE_START_FROM_END : 0);
        }
        if (r.end != null) {
            boolean back = r.end instanceof FromEnd;
            position(back ? ((FromEnd) r.end).operand : r.end);
            form |= Op.SLICE_END | (back ? Op.SLICE_END_FROM_END : 0);
        }
        out().span = i.span();
        out().emit(Op.SLICE, form);
    }

    /**
     * 添字を読む命令（{@code Dictionary} は鍵がなければ誤りの {@link Op#GET_ITEM}、List は範囲外の例外が違う {@link Op#GET_LIST_ITEM}、
     * 配列と文字列は {@link Op#GET_ELEMENT}、dynamic は {@link Op#GET_INDEX}）。
     */
    private int getOp(Index i) {
        Type t = Types.nonNull(typeOf(i.object));
        return t instanceof Type.MapOf ? Op.GET_ITEM : t instanceof Type.ListOf ? Op.GET_LIST_ITEM : t == Types.JSON ? Op.GET_INDEX : Op.GET_ELEMENT;
    }

    /** 添字に入れる命令（{@code Dictionary} は {@link Op#SET_ITEM}、{@code List} は版を進める {@link Op#SET_LIST_ITEM}）。 */
    private int setOp(Index i) {
        Type t = Types.nonNull(typeOf(i.object));
        if (t instanceof Type.MapOf) return Op.SET_ITEM;
        if (t instanceof Type.ListOf) return Op.SET_LIST_ITEM;
        return t == Types.JSON ? Op.SET_INDEX : Op.SET_ELEMENT;
    }

    /** タプルの要素・KeyValuePair の Key・Value を読むなら、その番号（PC-6e）。違えば -1。 */
    private int tupleItem(Member m) {
        String name = m.property.name;
        return switch (Types.nonNull(typeOf(m.object))) {
            case Type.Tuple t -> t.indexOf(name);
            case Type.PairOf p -> name.equals("Key") ? 0 : name.equals("Value") ? 1 : -1;
            default -> -1;
        };
    }

    /** オブジェクト・dynamic の項目か（それ以外は文字列・配列・List・Dictionary・ホストの値などが持つ項目）。 */
    private boolean isFieldAccess(Member m) {
        Type owner = Types.nonNull(typeOf(m.object));
        // record の ToString() は項目ではなく、値の型が持つ関数（PC-6d）
        if (tupleItem(m) >= 0) return true;
        return owner instanceof Type.Obj o ? o.fields().containsKey(m.property.name) : owner == Types.JSON;
    }

    /** 今の関数を含む record のメソッドの受け手（{@code this}）。 */
    private Symbol self() {
        for (Fn f = cur; f != null; f = f.parent) {
            if (f.node instanceof FunctionDecl d && check.receivers().get(d) instanceof Symbol s) return s;
        }
        throw new IllegalStateException("not in a record method");
    }

    /** 補助クラスのメンバー（{@code Storage.Sort}。PC-7）なら、その記号。 */
    private Symbol libraryMember(Member m) {
        return typeOf(m.object) instanceof Type.TypeName tn && tn.type() instanceof Type.Library ? symbol(m.property) : null;
    }

    /** 呼び先が record のメソッド（{@code w.Dist(…)}・record の中の {@code Dist(…)}）なら、その記号。 */
    private Symbol recordMethod(Expr callee) {
        Ident name = callee instanceof Ident id ? id : callee instanceof Member m ? m.property : null;
        Symbol s = name == null ? null : symbol(name);
        return s != null && s.record() != null && s.kind() == Symbol.Kind.FUNCTION ? s : null;
    }

    /** 項目を呼ぶとき、受け手の型が持つ関数として呼ぶか（オブジェクトの項目に入った関数なら値を取り出して呼ぶ）。 */
    private boolean isMethodCall(Member m) {
        return !isFieldAccess(m);
    }

    private void callLink(Call c, Label end) {
        Type.Function sig = signature(c);
        Symbol method = recordMethod(c.callee);
        if (method != null) {
            if (c.callee instanceof Member m) {
                chainObject(m.object, end);
                if (m.optional) out().jump(Op.JUMP_IF_NULL, end);
            } else {
                load(self());
            }
            int argc = arguments(c.args, sig);
            out().span = c.span();
            out().emit(Op.CALL_MODULE, moduleSlot(method), argc);
            return;
        }
        if (c.callee instanceof Member m && !m.parenthesized && libraryMember(m) == null && isMethodCall(m)) {
            chainObject(m.object, end);
            if (m.optional) out().jump(Op.JUMP_IF_NULL, end);
            requireMember(typeOf(m.object), m.property.name);
            if (sig != null && sig.hasOut()) {
                callWithOut(c, m, sig);
                return;
            }
            int argc = arguments(c.args, sig);
            out().span = c.span();
            // LINQ の多重定義は検査器の決めた名前で呼ぶ（Sum$int・FirstOrDefault$d・$Reverse など。PC-6c）
            String called = check.methodNames().getOrDefault(c, m.property.name);
            if (isExtension(m) && !called.startsWith("$")) called = "$" + called;
            out().emit(Op.CALL_METHOD, name(called), argc);
            return;
        }
        if (isChainLink(c.callee)) chainLink(c.callee, end);
        else expr(c.callee);
        if (c.optional) out().jump(Op.JUMP_IF_NULL, end);
        int argc = arguments(c.args, sig);
        out().span = c.span();
        out().emit(Op.CALL, argc);
    }

    /** C# の拡張メソッド（LINQ と GetValueOrDefault）の呼び出しか。受け手が null なら ArgumentNullException になる（名前の頭の {@code $} で実行器に伝える）。 */
    private boolean isExtension(Member m) {
        Type owner = Types.nonNull(typeOf(m.object));
        boolean collection = Types.elementOf(owner) != null;
        String name = m.property.name;
        return collection && (name.equals("Count") || !com.nishiyu.lunex.script.lang.types.StandardLibrary.declares(owner, name));
    }

    /**
     * {@code int.TryParse(s, out n)}（PC-6f）。標準の関数は読めた値か null を返すので、null なら 0 を変数に入れ、null でないかを結果にする
     * （C# と同じく、失敗すると変数は 0 になる）。変数への代入は呼び出しの後（{@code out} は最後の引数で、変数だけなので評価の順は変わらない）。
     */
    private void callWithOut(Call c, Member m, Type.Function sig) {
        List<Expr> in = new ArrayList<>();
        Expr target = null;
        for (Expr a : c.args) {
            if (Arguments.value(a) instanceof OutArg o) target = o.target;
            else in.add(a);
        }
        List<Type.Param> params = sig.params().stream().filter(p -> !p.out()).toList();
        Type result = sig.params().get(sig.params().size() - 1).type();
        int argc = arguments(in, new Type.Function(List.of(), params, sig.result(), sig.observer()));
        out().span = c.span();
        out().emit(Op.CALL_METHOD, name(m.property.name), argc);
        int slot = cur.temp();
        out().emit(Op.STORE_LOCAL, slot);
        if (Types.nonNull(typeOf(m.object)) instanceof Type.Coll) {
            // q.TryDequeue(out x) など（PC-6h）: 実行器は（取り出せたか, 要素）のタプルを返す（要素が null のことがあるため）
            if (!isDiscard(target)) {
                Label none = new Label();
                Label done = new Label();
                out().emit(Op.LOAD_LOCAL, slot);
                out().emit(Op.TUPLE_ITEM, 0);
                out().jump(Op.JUMP_IF_FALSE, none);
                out().emit(Op.LOAD_LOCAL, slot);
                out().emit(Op.TUPLE_ITEM, 1);
                out().jump(Op.JUMP, done);
                out().place(none);
                emitDefault(result);
                out().place(done);
                store(symbol(target instanceof DeclExpr d ? d.name : (Ident) target));
            }
            out().emit(Op.LOAD_LOCAL, slot);
            out().emit(Op.TUPLE_ITEM, 0);
            return;
        }
        if (!isDiscard(target)) {
            Label parsed = new Label();
            out().emit(Op.LOAD_LOCAL, slot);
            out().jump(Op.JUMP_IF_NOT_NULL, parsed);
            if (result == Types.INT) out().emit(Op.INT, 0);
            else out().emit(Op.CONST, constant(0.0));
            out().place(parsed);
            store(symbol(target instanceof DeclExpr d ? d.name : (Ident) target));
        }
        out().emit(Op.LOAD_LOCAL, slot);
        out().emit(Op.NULL);
        out().emit(Op.NE);
    }

    /**
     * 引数を書いた順に評価し、実行時の並び（置き場所の順）にして置く。名前付き引数で順番が変わるか間を省いたときは
     * {@link Op#ARRANGE} で並べ替え、省いた所に「省いた」印を入れる（PC-3）。積んだ引数の数を返す。
     */
    private int arguments(List<Expr> args, Type.Function sig) {
        if (sig != null && !sig.typeParams().isEmpty()) sig = instantiate(args, sig);
        if (sig == null || !Arguments.hasNamed(args)) {
            for (int i = 0; i < args.size(); i++) {
                Type p = sig == null ? null : sig.paramTypeAt(i);
                exprTo(Arguments.value(args.get(i)), p);
            }
            return args.size();
        }
        Arguments.Result bound = Arguments.bind(sig, args);
        if (!bound.ok()) throw new IllegalStateException("arguments do not bind");
        for (int i = 0; i < args.size(); i++) exprTo(Arguments.value(args.get(i)), Arguments.paramType(sig, bound.slots()[i]));
        if (bound.inOrder()) return args.size();
        int[] operands = new int[2 + args.size()];
        operands[0] = args.size();
        operands[1] = bound.length();
        for (int i = 0; i < args.size(); i++) operands[2 + i] = bound.slots()[i];
        out().emit(Op.ARRANGE, operands);
        return bound.length();
    }

    /** 総称の関数の引数の型を、ラムダでない引数から決めた型引数で置き換える（{@code Array.IndexOf(ints, 'a')} の 'a' は int になる）。 */
    private Type.Function instantiate(List<Expr> args, Type.Function sig) {
        Arguments.Result bound = Arguments.bind(sig, args);
        if (!bound.ok()) return sig;
        Map<Type.TypeVar, Type> bindings = new LinkedHashMap<>();
        for (int i = 0; i < args.size(); i++) {
            Expr v = Arguments.value(args.get(i));
            Type p = Arguments.paramType(sig, bound.slots()[i]);
            if (!(v instanceof Lambda) && p != null && typeOf(v) != null) Types.unify(p, typeOf(v), bindings);
        }
        List<Type.Param> params = sig.params().stream()
                .map(p -> new Type.Param(p.name(), Types.substitute(p.type(), bindings), p.optional(), p.rest(), p.out())).toList();
        return new Type.Function(List.of(), params, sig.result(), sig.observer());
    }

    /**
     * record を作る引数を、項目の宣言の順に積む（PC-6d）。省いた項目には、書いた引数の後で既定値（定数）を積んでから並べる。
     */
    private void recordArguments(List<Expr> args, Type.Function ctor, Type.Obj record) {
        int fields = ctor.params().size();
        if (args.size() == fields) {
            arguments(args, ctor);
            return;
        }
        Arguments.Result bound = Arguments.bind(ctor, args);
        if (!bound.ok()) throw new IllegalStateException("arguments do not bind");
        int[] operands = new int[2 + fields];
        operands[0] = fields;
        operands[1] = fields;
        boolean[] given = new boolean[fields];
        int n = 0;
        for (Expr a : args) {
            int slot = bound.slots()[n];
            exprTo(Arguments.value(a), ctor.params().get(slot).type());
            given[slot] = true;
            operands[2 + n++] = slot;
        }
        RecordDecl decl = records.get(record.name());
        boolean inOrder = bound.inOrder();
        for (int slot = 0; slot < fields; slot++) {
            if (given[slot]) continue;
            exprTo(decl.params.get(slot).defaultValue, ctor.params().get(slot).type());
            operands[2 + n++] = slot;
        }
        for (int i = 0; i < fields; i++) inOrder &= operands[2 + i] == i;
        if (!inOrder) out().emit(Op.ARRANGE, operands);
    }

    /** 呼び出す関数の形（呼び方が複数あれば、検査器と同じ規則で選ぶ）。 */
    private Type.Function signature(Call c) {
        Type t = typeOf(c.callee);
        if (t == null) return null;
        t = Types.nonNull(t);
        if (t instanceof Type.Function f) return f;
        if (!(t instanceof Type.Overloads o)) return null;
        for (Type.Function s : o.signatures()) {
            Arguments.Result bound = Arguments.bind(s, c.args);
            if (!bound.ok()) continue;
            boolean ok = true;
            for (int i = 0; ok && i < c.args.size(); i++) {
                Type p = Arguments.paramType(s, bound.slots()[i]);
                Type a = typeOf(Arguments.value(c.args.get(i)));
                if (p != null && a != null && !Types.containsTypeVar(p)) ok = Types.isAssignable(a, p);
            }
            if (ok) return s;
        }
        return null;
    }

    /** json の境界の経路（{@code data.items[0].price}）。書式によらず同じになるように構文木から作る。 */
    static String path(Expr e) {
        return switch (e) {
            case Ident id -> id.name;
            case Member m -> path(m.object) + (m.optional ? "?." : ".") + m.property.name;
            case Index i -> path(i.object) + (i.optional ? "?[" : "[") + indexPath(i.index) + "]";
            case NotNull n -> path(n.operand);
            case Call c -> path(c.callee) + "(…)";
            default -> "…";
        };
    }

    private static String indexPath(Expr e) {
        return switch (e) {
            case NumberLit n -> n.raw;
            case StringLit s -> Formatter.quote(s.value);
            case CharLit c -> Formatter.quote(c.value);
            case Ident id -> id.name;
            case FromEnd f -> "^" + indexPath(f.operand);
            case RangeExpr r -> (r.start == null ? "" : indexPath(r.start)) + ".." + (r.end == null ? "" : indexPath(r.end));
            default -> "…";
        };
    }
}
