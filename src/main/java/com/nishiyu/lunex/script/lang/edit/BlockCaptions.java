package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.check.CheckResult;
import com.nishiyu.lunex.script.lang.check.Symbol;
import com.nishiyu.lunex.script.lang.decl.BlockForm;
import com.nishiyu.lunex.script.lang.decl.BlockLabel;
import com.nishiyu.lunex.script.lang.edit.BlockCaption.Default;
import com.nishiyu.lunex.script.lang.edit.BlockCaption.Piece;
import com.nishiyu.lunex.script.lang.edit.BlockCaption.Receiver;
import com.nishiyu.lunex.script.lang.edit.BlockCaption.Ref;
import com.nishiyu.lunex.script.lang.edit.BlockCaption.Words;
import com.nishiyu.lunex.script.lang.edit.BlockView.Body;
import com.nishiyu.lunex.script.lang.edit.BlockView.Name;
import com.nishiyu.lunex.script.lang.edit.BlockView.Part;
import com.nishiyu.lunex.script.lang.edit.BlockView.Slot;
import com.nishiyu.lunex.script.lang.edit.BlockView.Var;
import com.nishiyu.lunex.script.lang.edit.BlockView.View;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Ast.*;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * ラベルを作る（PK-1）。API の呼び出し・項目・イベントは台帳のラベル（{@link BlockForm}）で、文と一部の式はここの言葉で見せる。
 * ラベルのない書き方・ラベルにすると見えなくなるものがある書き方（{@code ?.}、隠れる所のコメントなど）は null を返し、コードの形のまま見せる。
 */
final class BlockCaptions {

    private final BlockTree tree;
    private final CheckResult check;
    private final Map<String, List<BlockForm>> forms;
    /** このファイルと、使う補助クラスのファイルをつないだ文字（{@link Span} の添字の先）。 */
    private final String all;
    private final Function<Expr, View> detached;
    private final Map<FunctionDecl, java.util.Optional<BlockForm>> own = new java.util.IdentityHashMap<>();

    /** {@code detached} は、{@code rows} に出ない式（受け手）のブロックを作る。 */
    BlockCaptions(BlockTree tree, CheckResult check, Map<String, List<BlockForm>> forms, String all, Function<Expr, View> detached) {
        this.tree = tree;
        this.check = check;
        this.forms = forms;
        this.all = all;
        this.detached = detached;
    }

    BlockCaption of(Node n, List<List<Part>> rows) {
        return switch (n) {
            case ExprStmt e -> of(e.expr, rows);
            case Stmt s -> statement(s, rows);
            case Expr e -> expression(e, rows);
            default -> null;
        };
    }

    // ==========================================
    // 組み立ての道具
    // ==========================================

    /** 部品を役割の名前で、並んだ順に取り出す（欄・並びは役割、変数の札は {@code var}、型は {@code type}）。 */
    private static final class Parts {
        private final Map<String, Deque<Ref>> byName = new HashMap<>();
        private final Map<Ref, Part> parts = new HashMap<>();

        Parts(List<Integer> prefix, List<List<Part>> rows) {
            for (int r = 0; r < rows.size(); r++) {
                for (int p = 0; p < rows.get(r).size(); p++) {
                    Part part = rows.get(r).get(p);
                    String name = switch (part) {
                        case Slot s -> s.role();
                        case Body b -> b.role();
                        case Var v -> "var";
                        case Name n -> n.role();
                        case BlockView.Text t -> null;
                    };
                    if (name == null) continue;
                    List<Integer> path = new ArrayList<>(prefix);
                    path.add(r);
                    path.add(p);
                    Ref ref = new Ref(path);
                    byName.computeIfAbsent(name, k -> new ArrayDeque<>()).add(ref);
                    parts.put(ref, part);
                }
            }
        }

        Ref take(String name) {
            Ref r = byName.getOrDefault(name, new ArrayDeque<>()).poll();
            if (r == null) throw new IllegalStateException("no part " + name);
            return r;
        }

        Part part(Ref r) {
            return parts.get(r);
        }

        /** 欄の中のブロック（空なら null）。 */
        View child(Ref r) {
            return parts.get(r) instanceof Slot s ? s.child() : null;
        }

        /** 欄の中のブロックの部品。 */
        Parts inside(Ref slot) {
            return new Parts(slot.path(), child(slot).rows());
        }
    }

    private static final Map<String, List<BlockLabel.Part>> TEMPLATES = new ConcurrentHashMap<>();

    /** 日英の行を同時に書く。 */
    private static final class Lines {
        final List<List<Piece>> ja = new ArrayList<>();
        final List<List<Piece>> en = new ArrayList<>();
        View receiver;
        List<BlockForm.Arg> details = List.of();

        Lines() {
            row();
        }

        Lines row() {
            for (List<List<Piece>> l : List.of(ja, en)) if (l.isEmpty() || !l.get(l.size() - 1).isEmpty()) l.add(new ArrayList<>());
            return this;
        }

        Lines words(String j, String e) {
            put(ja, new Words(j));
            put(en, new Words(e));
            return this;
        }

        Lines piece(Piece p) {
            put(ja, p);
            put(en, p);
            return this;
        }

        /** 1 行を占める部品（文の並び）。 */
        Lines body(Ref r) {
            return row().piece(r).row();
        }

        /** 今の行に書き足す。{@code {名前}} の所に {@code at} の部品を置く。 */
        Lines write(String j, String e, Map<String, Ref> at) {
            fill(ja, j, at);
            fill(en, e, at);
            return this;
        }

        private static void fill(List<List<Piece>> to, String template, Map<String, Ref> at) {
            List<BlockLabel.Part> parts = TEMPLATES.computeIfAbsent(template, t -> {
                BlockLabel l = BlockLabel.parse(t, new ArrayList<>());
                if (l == null) throw new IllegalStateException(t);
                return l.parts();
            });
            for (BlockLabel.Part p : parts) {
                switch (p) {
                    case BlockLabel.Words w -> put(to, new Words(w.text()));
                    case BlockLabel.Slot s -> put(to, java.util.Objects.requireNonNull(at.get(s.name()), s.name()));
                }
            }
        }

        static void put(List<List<Piece>> to, Piece p) {
            List<Piece> row = to.get(to.size() - 1);
            if (p instanceof Words w) {
                String t = w.text();
                // 行の頭に読点・空白を残さない（中に文を持つ欄の後ろで折り返したとき）
                if (row.isEmpty()) t = t.replaceFirst("^[、,\\s]+", "");
                if (t.isEmpty()) return;
                if (!row.isEmpty() && row.get(row.size() - 1) instanceof Words before) {
                    row.set(row.size() - 1, new Words(before.text() + t));
                    return;
                }
                p = new Words(t);
            }
            row.add(p);
        }

        BlockCaption done() {
            for (List<List<Piece>> l : List.of(ja, en)) l.removeIf(List::isEmpty);
            return new BlockCaption(receiver, ja, en, details);
        }
    }

    private static Lines line(String ja, String en, Map<String, Ref> at) {
        return new Lines().write(ja, en, at);
    }

    /** 役割の名前がそのまま差し込みの名前になる 1 行。 */
    private static BlockCaption simple(Parts p, String ja, String en, String... names) {
        return line(ja, en, at(p, names)).done();
    }

    private static Map<String, Ref> at(Parts p, String... names) {
        Map<String, Ref> m = new HashMap<>();
        for (String n : names) m.put(n, p.take(n));
        return m;
    }

    /** 何行も占めるブロックか（中に文を持つか、ラベルが 2 行以上）。 */
    private static boolean tall(View v) {
        return v.caption() != null && v.caption().ja().size() > 1 || v.rows().stream().flatMap(List::stream).anyMatch(Body.class::isInstance);
    }

    private static boolean commented(View v) {
        return !v.leading().isEmpty() || !v.trailing().isEmpty() || !v.dangling().isEmpty();
    }

    // ==========================================
    // 文
    // ==========================================

    private BlockCaption statement(Stmt s, List<List<Part>> rows) {
        Parts p = new Parts(List.of(), rows);
        return switch (s) {
            case If i -> {
                Lines l = line("もし {test} なら", "if {test}", at(p, "test")).body(p.take("then"));
                if (i.otherwise != null) l.words("でなければ", "otherwise").body(p.take("else"));
                yield l.done();
            }
            case Switch sw -> {
                Lines l = line("{value} で分ける", "choose by {value}", at(p, "value"));
                for (SwitchCase c : sw.cases) {
                    l.row();
                    if (c.pattern == null) l.words("どれでもないとき", "otherwise");
                    else if (c.guard == null) l.write("{case} のとき", "when {case}", at(p, "case"));
                    else l.write("{case} で、{guard} のとき", "when {case} and {guard}", at(p, "case", "guard"));
                    l.body(p.take("body"));
                }
                yield l.done();
            }
            case For f -> {
                Lines l = counting(f, p);
                if (l == null) {
                    l = line("{init} から始めて、{test} の間、毎回 {update} をしながらくり返す",
                            "start with {init}, repeat while {test}, and each time do {update}", at(p, "init", "test", "update"));
                }
                yield l.body(p.take("body")).done();
            }
            case ForEach f -> {
                Lines l;
                if (f.target != null) l = line("{items} の中の {target} ごとにくり返す", "for each {target} in {items}", at(p, "target", "items"));
                else if (f.type == null) l = line("{items} の中の {var} ごとにくり返す", "for each {var} in {items}", at(p, "var", "items"));
                else l = line("{items} の中の {var}（{type}）ごとにくり返す", "for each {var} ({type}) in {items}", at(p, "var", "type", "items"));
                yield l.body(p.take("body")).done();
            }
            case While w -> line("{test} の間くり返す", "repeat while {test}", at(p, "test")).body(p.take("body")).done();
            case DoWhile d -> new Lines().words("まず行い、その後もくり返す", "do once, then repeat").body(p.take("body"))
                    .write("{test} の間", "while {test}", at(p, "test")).done();
            case Try t -> {
                Lines l = new Lines().words("次を試す", "try this").body(p.take("body"));
                for (CatchClause c : t.catches) {
                    l.row();
                    if (c.type == null) l.words("失敗したら", "if it fails");
                    else l.write("失敗したら（{type}）", "if it fails with {type}", at(p, "type"));
                    if (c.name != null) l.write("、誤りを {var} として", ", as {var}", at(p, "var"));
                    if (c.guard != null) l.write("、{guard} のとき", ", when {guard}", at(p, "guard"));
                    l.body(p.take("body"));
                }
                if (t.finallyBody != null) l.words("最後に必ず行う", "finally, always").body(p.take("finally"));
                yield l.done();
            }
            case Return r when r.value == null -> new Lines().words("この関数を終える", "leave this function").done();
            // 何行もある値の後ろに「を返す」と書くと、離れて読めない
            case Return r when tall(p.child(p.byName.get("value").peek())) -> new Lines().words("次を返す", "return").body(p.take("value")).done();
            case Return r -> simple(p, "{value} を返す", "return {value}", "value");
            case Throw t when t.value == null -> new Lines().words("同じ誤りをもう一度起こす", "raise the same error again").done();
            case Throw t -> simple(p, "誤り {value} を起こす", "raise {value}", "value");
            case Break b -> leavesSwitch(b) ? new Lines().words("この場合を終える", "end this case").done()
                    : new Lines().words("くり返しを抜ける", "leave the loop").done();
            case Continue c -> new Lines().words("くり返しの次の回へ進む", "go to the next round").done();
            case VarDecl v -> variable(v, p);
            case FunctionDecl f -> function(f, p);
            default -> null; // using・クラス・enum・record・{ } ・誤り
        };
    }

    private boolean leavesSwitch(Break b) {
        for (Node p = tree.parent(b); p != null; p = tree.parent(p)) {
            if (p instanceof SwitchCase) return true;
            if (p instanceof While || p instanceof DoWhile || p instanceof For || p instanceof ForEach) return false;
        }
        return false;
    }

    /** {@code for (int i = a; i < b; i++)} の形なら「a から b の手前まで」（ほかの形・隠れる所にコメントがあれば null）。 */
    private static Lines counting(For f, Parts p) {
        if (!(f.init instanceof VarDecl v) || v.kind == VarKind.CONST || v.declarators.size() != 1 || v.declarators.get(0).init == null) return null;
        String name = v.declarators.get(0).name.name;
        if (!(f.test instanceof Binary b) || !(b.op.equals("<") || b.op.equals("<=")) || !(b.left instanceof Ident i) || !i.name.equals(name)) return null;
        if (!(f.update instanceof Update u) || !u.op.equals("++") || !(u.target instanceof Ident t) || !t.name.equals(name)) return null;
        Ref init = p.byName.get("init").peek();
        Ref test = p.byName.get("test").peek();
        Ref update = p.byName.get("update").peek();
        for (Ref r : List.of(init, test, update)) if (commented(p.child(r))) return null;
        Parts tested = p.inside(test);
        if (commented(tested.child(tested.take("left"))) || commented(p.inside(update).child(p.inside(update).take("target")))) return null;
        Parts declared = p.inside(init);
        Map<String, Ref> at = Map.of("var", declared.take("var"), "from", declared.take("init"), "to", tested.take("right"));
        return b.op.equals("<")
                ? line("{var} を {from} から {to} の手前まで 1 ずつ増やしてくり返す", "repeat counting {var} from {from} up to but not including {to}", at)
                : line("{var} を {from} から {to} まで 1 ずつ増やしてくり返す", "repeat counting {var} from {from} to {to}", at);
    }

    private static String modifiers(List<Mod> mods) {
        StringBuilder sb = new StringBuilder();
        mods.stream().sorted(java.util.Comparator.comparingInt(m -> m.kind().ordinal())).forEach(m -> sb.append(m.kind().text()).append(' '));
        return sb.toString();
    }

    private static BlockCaption variable(VarDecl v, Parts p) {
        if (v.declarators.size() != 1) return null;
        Lines l = new Lines().words(modifiers(v.modifiers), modifiers(v.modifiers));
        boolean fixed = v.kind == VarKind.CONST;
        if (fixed) l.words("変わらない値 ", "constant ");
        else if (v.property()) l.words("プロパティ ", "property ");
        else l.words("変数 ", "variable ");
        l.piece(p.take("var"));
        if (v.type != null) l.write("（{type}）", " ({type})", at(p, "type"));
        if (v.property()) {
            java.util.List<Ast.Accessor> a = v.declarators.get(0).accessors;
            if (a.size() == 1) l.words("（読むだけ）", " (read only)");
            for (Ast.Accessor x : a) {
                if (!x.modifiers().isEmpty()) l.words("（" + (x.set() ? "set" : "get") + " は " + modifiers(x.modifiers()).trim() + "）", " (" + modifiers(x.modifiers()) + (x.set() ? "set" : "get") + ")");
            }
        }
        String gap = v.type == null ? " " : "";
        if (v.declarators.get(0).init == null) return l.words(gap + "を作る", "").done();
        return l.write(gap + (fixed ? "を {init} と決める" : "を {init} で作る"), fixed ? " is {init}" : " starting at {init}", at(p, "init")).done();
    }

    private BlockCaption function(FunctionDecl f, Parts p) {
        Lines l = new Lines();
        Ref result = p.take("type");
        Ref name = p.take("var");
        if (f.property) {
            return l.words(modifiers(f.modifiers) + "プロパティ ", modifiers(f.modifiers) + "property ").piece(name).words("（", " (").piece(result)
                    .words("）は ", ") is ").piece(p.take("body")).done();
        }
        if (f.name.name.equals(Declarations.ENTRY_NAME) && tree.parent(f) instanceof ClassDecl) {
            // 入口。形はホストが決めているので、使える値だけを見せる
            l.words("プログラムを始めたとき", "when the program starts");
            for (int i = 0; i < f.params.size(); i++) {
                l.words(i == 0 ? "（使える値 " : "・", i == 0 ? " (with " : ", ").piece(p.take("var"));
            }
            if (!f.params.isEmpty()) l.words("）", ")");
        } else {
            if (f.block != null) l.write("ブロック {lit}", "block {lit}", at(p, "lit")).row();
            l.words(modifiers(f.modifiers) + "関数 ", modifiers(f.modifiers) + "function ").piece(name);
            for (int i = 0; i < f.params.size(); i++) {
                Ast.Param a = f.params.get(i);
                l.words(i == 0 ? "（引数 " : "、", i == 0 ? " (inputs " : ", ");
                if (a.type != null) l.piece(p.take("type"));
                l.piece(p.take("var"));
                if (a.defaultValue != null) l.write("（省くと {default}）", "({default} if left out)", at(p, "default"));
            }
            if (!f.params.isEmpty()) l.words("）", ")");
            boolean nothing = f.returnType instanceof NamedType t && t.args.isEmpty() && (t.name.equals("void") || t.name.equals("Task"));
            if (!nothing) l.words("、結果 ", ", result ").piece(result);
            if (f.async) l.words("（中で待てる）", " (can wait inside)");
        }
        if (f.body instanceof Block) return l.body(p.take("body")).done();
        return l.row().write("結果は {body}", "gives {body}", at(p, "body")).done();
    }

    // ==========================================
    // 式
    // ==========================================

    private BlockCaption expression(Expr e, List<List<Part>> rows) {
        Parts p = new Parts(List.of(), rows);
        return switch (e) {
            case Binary b when b.op.equals("&&") -> simple(p, "{left} かつ {right}", "{left} and {right}", "left", "right");
            case Binary b when b.op.equals("||") -> simple(p, "{left} または {right}", "{left} or {right}", "left", "right");
            case Unary u when u.op.equals("!") -> simple(p, "{operand} でない", "not {operand}", "operand");
            case Conditional c -> simple(p, "{test} なら {then}、でなければ {else}", "if {test} then {then} otherwise {else}", "test", "then", "else");
            case Update u -> updated(u, p);
            case Assign a -> assigned(a, p);
            case Await a -> awaited(p);
            case Lambda f -> lambda(f, p);
            case Call c -> call(c, p);
            case Member m -> member(m, p);
            default -> null;
        };
    }

    /** {@code i++}・{@code ++i}。値も使う所では、どちらの値になるかが隠れるのでコードの形で見せる。 */
    private BlockCaption updated(Update u, Parts p) {
        Node at = tree.parent(u);
        if (!(at instanceof ExprStmt) && !(at instanceof For f && f.update == u)) return null;
        return u.op.equals("++") ? simple(p, "{target} を 1 増やす", "increase {target} by 1", "target")
                : simple(p, "{target} を 1 減らす", "decrease {target} by 1", "target");
    }

    private BlockCaption assigned(Assign a, Parts p) {
        if (type(a.target) instanceof Type.Event) return a.op.equals("+=") ? event(a, p) : null;
        if (a.target instanceof TupleExpr || a.target instanceof DeclExpr) return null; // 分解
        return switch (a.op) {
            case "=" -> simple(p, "{target} を {value} にする", "set {target} to {value}", "target", "value");
            case "+=" -> simple(p, "{target} に {value} を足す", "add {value} to {target}", "target", "value");
            case "-=" -> simple(p, "{target} から {value} を引く", "subtract {value} from {target}", "target", "value");
            case "*=" -> simple(p, "{target} を {value} 倍にする", "multiply {target} by {value}", "target", "value");
            case "/=" -> simple(p, "{target} を {value} で割る", "divide {target} by {value}", "target", "value");
            default -> null;
        };
    }

    /** 待つ。ラベルのある呼び出しならその言葉だけを見せる（待つのが普通で、待たないときに断る）。 */
    private static BlockCaption awaited(Parts p) {
        Ref operand = p.take("operand");
        View v = p.child(operand);
        if (v.kind().equals("Call") && v.caption() != null && !commented(v)) {
            BlockCaption c = v.caption();
            return new BlockCaption(c.receiver(), under(operand, c.ja()), under(operand, c.en()), c.details());
        }
        return line("{operand} が終わるのを待つ", "wait for {operand}", Map.of("operand", operand)).done();
    }

    private static List<List<Piece>> under(Ref slot, List<List<Piece>> lines) {
        List<List<Piece>> out = new ArrayList<>();
        for (List<Piece> row : lines) {
            List<Piece> r = new ArrayList<>();
            for (Piece piece : row) {
                if (piece instanceof Ref ref) {
                    List<Integer> path = new ArrayList<>(slot.path());
                    path.addAll(ref.path());
                    r.add(new Ref(path));
                } else {
                    r.add(piece);
                }
            }
            out.add(r);
        }
        return out;
    }

    private static BlockCaption lambda(Lambda f, Parts p) {
        if (f.params.isEmpty() && !f.async && !(f.body instanceof Block)) return null; // () => 値
        Lines l = new Lines();
        for (int i = 0; i < f.params.size(); i++) {
            if (i > 0) l.words("・", ", ");
            else l.words("", "with ");
            if (f.params.get(i).type != null) l.piece(p.take("type"));
            l.piece(p.take("var"));
            if (f.params.get(i).defaultValue != null) return null;
        }
        if (!f.params.isEmpty()) l.words("を受け取って", "");
        else l.words("次を行う", "do this");
        if (f.async) l.words("（中で待てる）", " (can wait inside)");
        if (f.body instanceof Block) return l.body(p.take("body")).done();
        return l.words(" ", " → ").piece(p.take("body")).done();
    }

    // ==========================================
    // API
    // ==========================================

    private Type type(Node n) {
        return check == null ? null : check.typeOf(n);
    }

    /** 受け手の型（入れ物・型の名前は宣言から）。 */
    private Type typeOfReceiver(Expr e) {
        if (check == null) return null;
        Type t = check.typeOf(e);
        if (t == null && e instanceof Ident id) {
            Symbol s = check.resolutions().get(id);
            t = s == null ? null : s.valueType();
        }
        return t != null && Types.isNullable(t) && t != Types.NULL ? Types.nonNull(t) : t;
    }

    /** 台帳の項目のラベル（親の型の項目も探す。なければ空）。 */
    private List<BlockForm> lookup(Expr object, Ident property) {
        // 補助クラスの自作ブロック（Walk.Turn(…)。PC-7c）
        Symbol s = check == null ? null : check.resolutions().get(property);
        if (s != null && s.library() != null && s.member() && s.declaration() instanceof FunctionDecl f) return own(f);
        String name = property.name;
        Type t = typeOfReceiver(object);
        if (t instanceof Type.TypeName n && n.enumType() != null) return forms.getOrDefault(n.enumType().name() + "." + name, List.of());
        for (Type.Opaque o = t instanceof Type.Opaque x ? x : null; o != null; o = o.supertype()) {
            List<BlockForm> f = forms.get(o.name() + "." + name);
            if (f != null) return f;
        }
        return List.of();
    }

    /** 一番外側の名前のラベル: ホストの API（{@code Wait}・{@code Tick}）と、このプログラムの自作ブロック（PK-2）。 */
    private List<BlockForm> global(Ident id) {
        Symbol s = check == null ? null : check.resolutions().get(id);
        if (s != null && s.declaration() instanceof FunctionDecl f && f.block != null && tree.parent(f) instanceof ClassDecl) return own(f);
        return s != null && s.kind() == Symbol.Kind.GLOBAL ? forms.getOrDefault(id.name, List.of()) : List.of();
    }

    /** 自作のメソッドの形（ラベルがないか、誤りがあれば空）。 */
    private List<BlockForm> own(FunctionDecl f) {
        if (f.block == null) return List.of();
        return own.computeIfAbsent(f, x -> java.util.Optional.ofNullable(BlockForm.ofMethod(x, all, new ArrayList<>()))).stream().toList();
    }

    /** 受け手を見せないか: 入れ物（{@code Server}）・型の名前・入口の引数（{@code mob}）・{@code Random.Shared}。 */
    private boolean silent(Expr object) {
        if (object instanceof Member m) return m.property.name.equals("Shared") && typeOfReceiver(m.object) instanceof Type.Opaque o && o.isNamespace();
        if (!(object instanceof Ident id)) return false;
        Symbol s = check.resolutions().get(id);
        if (s == null) return true;
        if (s.kind() == Symbol.Kind.GLOBAL || s.kind() == Symbol.Kind.TYPE) return true;
        return s.kind() == Symbol.Kind.PARAM && tree.parent(s.declaration()) instanceof FunctionDecl f
                && f.name.name.equals(Declarations.ENTRY_NAME) && tree.parent(f) instanceof ClassDecl;
    }

    /**
     * 受け手を行の先頭に書く。{@code whole} は {@code 受け手.名前} の部品がある欄（1 つの名前として見せているなら null）。
     */
    private void receiver(Lines l, Member m, Parts whole, boolean property, BlockForm f) {
        if (silent(m.object)) return;
        if (whole == null) {
            l.receiver = detached.apply(m.object);
            l.piece(new Receiver());
        } else {
            l.piece(whole.take("object"));
        }
        boolean noun = property || f.shape() == BlockForm.Shape.VALUE && !f.result().equals("Act");
        l.words(noun ? " の " : " が ", property ? "'s " : ": ");
    }

    private BlockCaption member(Member m, Parts p) {
        if (m.optional) return null;
        List<BlockForm> found = lookup(m.object, m.property);
        if (found.isEmpty() || !found.get(0).args().isEmpty() || type(m) instanceof Type.Event || type(m) instanceof Type.Function
                || type(m) instanceof Type.Overloads) return null;
        Lines l = new Lines();
        receiver(l, m, BlockView.dotted(m) != null ? null : p, true, found.get(0));
        l.words(text(found.get(0).ja()), text(found.get(0).en()));
        return l.done();
    }

    private static String text(BlockLabel l) {
        StringBuilder sb = new StringBuilder();
        for (BlockLabel.Part p : l.parts()) if (p instanceof BlockLabel.Words w) sb.append(w.text());
        return sb.toString();
    }

    private BlockCaption call(Call c, Parts p) {
        if (c.optional) return null;
        Member m = c.callee instanceof Member x ? x : null;
        List<BlockForm> found = c.callee instanceof Ident id ? global(id) : m != null && !m.optional && !m.parenthesized ? lookup(m.object, m.property) : List.of();
        BlockForm form = null;
        Map<String, List<Integer>> given = null;
        for (BlockForm f : found) {
            given = match(f, c.args);
            if (given != null) {
                form = f;
                break;
            }
        }
        if (form == null) return null;

        Lines l = new Lines();
        if (m != null) {
            Parts whole = null;
            if (BlockView.dotted(m) == null) {
                Ref callee = p.take("callee");
                if (commented(p.child(callee))) return null;
                whole = p.inside(callee);
            }
            receiver(l, m, whole, false, form);
        }
        List<Ref> args = new ArrayList<>();
        Map<Ref, View> views = new HashMap<>();
        for (Expr a : c.args) {
            Ref r = p.take("arg");
            View v = p.child(r);
            if (a instanceof NamedArg && !commented(v)) {
                Parts named = p.inside(r);
                r = named.take("value");
                v = named.child(r);
            }
            args.add(r);
            views.put(r, v);
        }
        for (boolean ja : new boolean[]{true, false}) {
            List<List<Piece>> to = ja ? l.ja : l.en;
            BlockForm.Layout layout = form.layout(ja, false, given.keySet());
            for (BlockForm.Piece piece : layout.shown()) {
                switch (piece) {
                    case BlockForm.Receiver r -> {
                    }
                    case BlockForm.Words w -> Lines.put(to, new Words(w.text()));
                    case BlockForm.Field f -> {
                        BlockForm.Arg a = f.arg();
                        if (!f.labeled()) Lines.put(to, new Words((ja ? "、" : ", ") + a.name() + " "));
                        if (!f.given()) {
                            if (a.kind() != BlockForm.ArgKind.REST) Lines.put(to, new Default(a.name(), a.type(), "null".equals(a.defaultValue()) ? ja ? "なし" : "none" : a.defaultValue()));
                            continue;
                        }
                        for (int i : given.get(a.name())) {
                            // 中に文を持つ欄と、並べた子ノードは 1 行を占める
                            boolean tall = a.kind() == BlockForm.ArgKind.REST && a.type().startsWith("Node") || tall(views.get(args.get(i)));
                            if (tall) breakLine(to);
                            Lines.put(to, args.get(i));
                            if (tall) breakLine(to);
                        }
                    }
                }
            }
            l.details = layout.details();
        }
        if (form.awaitable() && !(tree.parent(c) instanceof Await)) l.words("（待たずに始める）", " (without waiting)");
        return l.done();
    }

    private static void breakLine(List<List<Piece>> to) {
        if (!to.get(to.size() - 1).isEmpty()) to.add(new ArrayList<>());
    }

    /** 渡した値がどの引数か（引数の名前 → 書いた順の番号）。この呼び方に合わなければ null。 */
    private Map<String, List<Integer>> match(BlockForm f, List<Expr> args) {
        List<BlockForm.Arg> params = f.args().stream().filter(BlockForm.Arg::declared).toList();
        Map<String, List<Integer>> given = new LinkedHashMap<>();
        for (int i = 0; i < args.size(); i++) {
            BlockForm.Arg a;
            if (args.get(i) instanceof NamedArg n) {
                a = params.stream().filter(x -> x.name().equals(n.name.name)).findFirst().orElse(null);
            } else if (i < params.size()) {
                a = params.get(i);
            } else {
                a = !params.isEmpty() && params.get(params.size() - 1).kind() == BlockForm.ArgKind.REST ? params.get(params.size() - 1) : null;
            }
            if (a == null || given.containsKey(a.name()) && a.kind() != BlockForm.ArgKind.REST) return null;
            if (a.kind() == BlockForm.ArgKind.REST && !joins(a, args.get(i))) return null;
            given.computeIfAbsent(a.name(), k -> new ArrayList<>()).add(i);
        }
        for (BlockForm.Arg a : params) if (a.kind() == BlockForm.ArgKind.REQUIRED && !given.containsKey(a.name())) return null;
        return given;
    }

    /** {@code params} に並べられる値か（{@code Bt.Parallel("any", a, b)} の {@code "any"} は {@code Node} の並びに入らない。引数の多い呼び方で読む）。 */
    private boolean joins(BlockForm.Arg rest, Expr e) {
        Type t = type(e);
        boolean plain = t == Types.INT || t == Types.DOUBLE || t == Types.BOOL || t == Types.STRING || t instanceof Type.StringLiteral;
        return !plain || rest.type().matches("(object|dynamic|string|int|double|bool)\\??\\[]");
    }

    /** {@code mob.Hurt += (amount, source, attacker) => { … }}。受け取る値と中の文を、ラムダの箱なしで見せる。 */
    private BlockCaption event(Assign a, Parts p) {
        List<BlockForm> found = a.target instanceof Ident id ? global(id)
                : a.target instanceof Member m && !m.optional ? lookup(m.object, m.property) : List.of();
        if (found.isEmpty() || found.get(0).shape() != BlockForm.Shape.EVENT) return null;
        BlockForm form = found.get(0);
        Ref target = p.take("target");
        if (commented(p.child(target))) return null;
        Lines l = new Lines();
        if (a.target instanceof Member m) receiver(l, m, BlockView.dotted(m) != null ? null : p.inside(target), false, form);

        Ref value = p.take("value");
        View handler = p.child(value);
        List<Ref> values = null;
        Parts inside = null;
        if (a.value instanceof Lambda f && !commented(handler) && f.params.size() == form.args().size()
                && f.params.stream().allMatch(x -> x.type == null && x.defaultValue == null)) {
            inside = p.inside(value);
            values = new ArrayList<>();
            for (int i = 0; i < f.params.size(); i++) values.add(inside.take("var"));
        }
        for (boolean ja : new boolean[]{true, false}) {
            List<List<Piece>> to = ja ? l.ja : l.en;
            boolean more = false;
            for (BlockForm.Piece piece : form.layout(ja, false, java.util.Set.of()).shown()) {
                switch (piece) {
                    case BlockForm.Receiver r -> {
                    }
                    case BlockForm.Words w -> Lines.put(to, new Words(w.text()));
                    case BlockForm.Field f -> {
                        if (!f.labeled() && values == null) continue; // 名前はラムダの箱に出る
                        if (!f.labeled()) {
                            Lines.put(to, new Words(more ? (ja ? "・" : ", ") : ja ? "（使える値 " : " (with "));
                            more = true;
                        }
                        Lines.put(to, values == null ? new Words(f.arg().name()) : values.get(form.args().indexOf(f.arg())));
                    }
                }
            }
            if (more) Lines.put(to, new Words(ja ? "）" : ")"));
        }
        if (inside == null) return l.row().piece(value).done();
        if (((Lambda) a.value).async) l.words("（中で待てる）", " (can wait inside)");
        return l.body(inside.take("body")).done();
    }
}
