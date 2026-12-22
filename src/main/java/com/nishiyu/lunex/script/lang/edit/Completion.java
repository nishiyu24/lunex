package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.check.Probe;
import com.nishiyu.lunex.script.lang.check.Symbol;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Lexer;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.syntax.Token;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.StandardLibrary;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 文字編集の補完（PL-4。DESIGN_PLAN.md B §8.2 の {@code script_complete}）。
 *
 * <p>入力中の文字は構文が途中で切れていることが多いので、カーソルの語を仮の名前 {@link #PROBE} に置き換えて構文解析し、
 * 型検査がその名前に届いた時点の範囲から候補を集める（{@link Checker#probe}）。そのため次が型検査と同じ規則で決まる。
 * <ul>
 *   <li>見える名前: ブロックの外・宣言より前の変数は出ない。関数は持ち上げるので前からも出る。null の絞り込みも反映する</li>
 *   <li>期待する型: 引数・型を書いた変数の初期値・戻り値などの型。合う候補を先に並べる（{@link Item#expected}）</li>
 *   <li>項目: {@code a.} の後は {@code a} の型の項目（ゲームの型・入れ物・オブジェクト・文字列・配列など）</li>
 * </ul>
 * 文字列・コメントの中では候補を出さない。検査が届かない位置（読めない文の中・型を書く位置など）では、一番外側の名前・型・予約語を出す。
 */
public final class Completion {

    /** 補完の位置に置く仮の名前。利用者の名前とぶつからないよう長くしてある。 */
    public static final String PROBE = "__lunex_complete_probe__";

    public enum ItemKind {
        LOCAL, PARAMETER, CONSTANT, FUNCTION, GLOBAL, NAMESPACE, PROPERTY, METHOD, EVENT, TYPE, KEYWORD
    }

    /**
     * 候補 1 つ。{@code detail} は型の表示（予約語は空）。{@code owner} は項目を宣言した型・入れ物の名前（説明を台帳から引く。
     * 項目でなければ null）。{@code expected} は期待する型に合う。
     */
    public record Item(String label, ItemKind kind, String detail, String owner, boolean expected) {
        /** 台帳の項目名（{@code Mob.moveTo}・{@code http}）。説明を引くのに使う。 */
        public String qualified() {
            return owner == null ? label : owner + "." + label;
        }
    }

    /** 候補と、選んだ候補で置き換える範囲（カーソルの語）。{@code member} は {@code a.} の後。 */
    public record Result(Span replace, List<Item> items, boolean member) {
        static Result none(int offset) {
            return new Result(new Span(offset, offset), List.of(), false);
        }
    }

    /** 文の頭などで出す予約語（型の名前は {@link #BUILTIN_TYPES}）。 */
    static final List<String> KEYWORDS = List.of(
            "if", "else", "for", "foreach", "in", "while", "do", "switch", "case", "default", "break", "continue",
            "return", "var", "const", "new", "async", "await", "true", "false", "null",
            // PC-1: 外枠とメンバー
            "using", "class", "public", "private", "protected", "internal", "static", "readonly", "override",
            // PC-6i: this と自動プロパティ
            "this", "get", "set",
            // PC-6: 型の宣言・パターン・with
            "enum", "record", "is", "with",
            // PC-6f: out の引数
            "out",
            // PC-6g: 例外
            "try", "catch", "when", "finally", "throw",
            // PC-6h
            "nameof");
    static final List<String> BUILTIN_TYPES = List.of("int", "double", "bool", "char", "string", "void", "dynamic", "Task", "Func", "Action", "Predicate", "Converter",
            "List", "Dictionary", "HashSet", "Queue", "Stack", "StringBuilder", "IEnumerable", "IOrderedEnumerable", "KeyValuePair");

    private Completion() {
    }

    public static Result complete(Source source, int offset, Declarations decls) {
        return complete(source, offset, List.of(), decls);
    }

    /** {@code files} は同じワークスペースのファイル（補助クラスの名前とメンバーも出す。PC-7b）。 */
    public static Result complete(Source source, int offset, List<Source> files, Declarations decls) {
        String text = source.text();
        if (offset < 0 || offset > text.length()) throw new IndexOutOfBoundsException(offset);
        if (insideLiteralOrComment(source, offset)) return Result.none(offset);
        int start = offset;
        while (start > 0 && isIdentPart(text.charAt(start - 1))) start--;
        int end = offset;
        while (end < text.length() && isIdentPart(text.charAt(end))) end++;
        if (start < end && Character.isDigit(text.charAt(start))) return Result.none(offset); // 数の途中
        int before = start;
        while (before > 0 && (text.charAt(before - 1) == ' ' || text.charAt(before - 1) == '\t')) before--;
        boolean member = before > 0 && text.charAt(before - 1) == '.';
        if (member && before > 1 && Character.isDigit(text.charAt(before - 2)) && !isAfterIdentifier(text, before - 2)) {
            return Result.none(offset); // 1. のような数の小数点
        }
        Span replace = new Span(start, end);
        // クラスのメンバーの前の [ の後は、属性の名前だけ（PK-2）
        if (before > 0 && text.charAt(before - 1) == '[' && isAttributePlace(source, before - 1)) {
            return new Result(replace, List.of(new Item("Block", ItemKind.TYPE, "[Block(string label)]", null, false)), false);
        }

        String probed = text.substring(0, start) + PROBE + text.substring(end);
        Parser.Result parsed = Parser.parse(new Source(source.name(), probed));
        Ast.Ident target = findProbe(parsed.program(), start);
        Probe probe = target == null ? Probe.NONE : LunexScript.probe(parsed, files, decls, target);

        // w with { | } は、その record の項目だけ（PC-6d）
        List<Item> items = target != null && target.viaThis ? thisMembers(probe) : member ? members(probe) : probe.receiver() instanceof Type.Obj o ? properties(o)
                : names(probe, decls, parsed.program(), LunexScript.libraryNames(files));
        // new Storage.| のように、式でない所の Storage. の後は、補助クラスの型だけ
        if (member && target == null) items = libraryTypes(source, before - 1, files, decls);
        return new Result(replace, items, member);
    }

    /** {@code offset} の {@code [} が、クラスのメンバーの頭にあるか。 */
    private static boolean isAttributePlace(Source source, int offset) {
        int depth = 0;
        Token last = null;
        for (Token t : Lexer.lex(source, new ArrayList<>()).tokens()) {
            if (t.start() >= offset) break;
            if (t.is("{")) depth++;
            else if (t.is("}")) depth--;
            last = t;
        }
        return depth == 1 && last != null && (last.is("{") || last.is("}") || last.is(";") || last.is("]"));
    }

    /** {@code dot} の {@code .} の前が補助クラスの名前なら、その中の型。 */
    private static List<Item> libraryTypes(Source source, int dot, List<Source> files, Declarations decls) {
        String text = source.text();
        int from = dot;
        while (from > 0 && isIdentPart(text.charAt(from - 1))) from--;
        String name = text.substring(from, dot);
        if (!LunexScript.libraryNames(files).contains(name)) return List.of();
        String asked = "void __f() { " + name + "." + PROBE + "; }";
        Parser.Result parsed = Parser.parse(new Source("<probe>", asked));
        Ast.Ident target = findProbe(parsed.program(), asked.indexOf(PROBE));
        if (target == null) return List.of();
        return members(LunexScript.probe(parsed, files, decls.withoutEntry(), target)).stream().filter(i -> i.kind() == ItemKind.TYPE).toList();
    }

    // ------------------------------------------------------------------
    // 候補を集める
    // ------------------------------------------------------------------

    /** {@code this.} の後: クラスのインスタンスのメンバーと、ホストから継承した名前（PC-6i）。 */
    private static List<Item> thisMembers(Probe probe) {
        List<Item> out = new ArrayList<>();
        for (Probe.Visible v : probe.visible()) out.add(new Item(v.name(), kindOf(v), Types.display(v.type()), null, false));
        out.sort(Comparator.comparingInt((Item i) -> rank(i.kind())).thenComparing(Item::label));
        return out;
    }

    private static List<Item> members(Probe probe) {
        if (!probe.reached() || probe.receiver() == null) return List.of();
        Type receiver = Types.nonNull(probe.receiver());
        List<Item> out = new ArrayList<>();
        switch (receiver) {
            case Type.Opaque o -> {
                for (String name : o.memberNames()) {
                    Type t = o.member(name);
                    Type.Opaque declaring = o.declaringType(name);
                    out.add(new Item(name, memberKind(t), Types.display(t), declaring == null ? o.name() : declaring.name(), false));
                }
            }
            case Type.Obj obj -> {
                out.addAll(properties(obj));
                for (Probe.Visible m : probe.visible()) out.add(new Item(m.name(), ItemKind.METHOD, Types.display(m.type()), null, false));
                for (String name : StandardLibrary.memberNames(obj)) {
                    out.add(new Item(name, ItemKind.METHOD, Types.display(StandardLibrary.member(obj, name)), null, false));
                }
            }
            case Type.TypeName n when n.type() instanceof Type.Library -> {
                for (Probe.Visible v : probe.visible()) out.add(new Item(v.name(), kindOf(v), Types.display(v.type()), null, false));
            }
            case Type.TypeName n -> {
                // enum の項目は宣言の順（State.Idle・State.Walking …）
                String owner = Types.display(n);
                for (String name : StandardLibrary.memberNames(n)) out.add(new Item(name, ItemKind.CONSTANT, owner, owner, false));
                return out;
            }
            default -> {
                for (String name : StandardLibrary.memberNames(receiver)) {
                    Type t = StandardLibrary.member(receiver, name);
                    if (t != null) out.add(new Item(name, isCallable(t) ? ItemKind.METHOD : ItemKind.PROPERTY, Types.display(t), null, false));
                }
            }
        }
        out.sort(Comparator.comparing(Item::label));
        return out;
    }

    /** record の項目（宣言の順）。 */
    private static List<Item> properties(Type.Obj record) {
        List<Item> out = new ArrayList<>();
        record.fields().forEach((name, f) -> out.add(new Item(name, ItemKind.PROPERTY,
                Types.display(f.optional() ? Types.nullable(f.type()) : f.type()), null, false)));
        return out;
    }

    private static List<Item> names(Probe probe, Declarations decls, Ast.Program program, Set<String> libraries) {
        Map<String, Item> out = new LinkedHashMap<>();
        Type expected = usableExpected(probe.expected());
        if (probe.reached()) {
            for (Probe.Visible v : probe.visible()) {
                if (v.name().equals(PROBE)) continue;
                out.put(v.name(), new Item(v.name(), kindOf(v), Types.display(v.type()), null, matches(v.type(), expected)));
            }
        } else {
            for (Map.Entry<String, Type> e : decls.globals().entrySet()) {
                Type t = e.getValue();
                ItemKind k = globalKind(t);
                out.put(e.getKey(), new Item(e.getKey(), k, k == ItemKind.NAMESPACE ? "" : Types.display(t), null, false));
            }
        }
        Set<String> typeNames = new java.util.LinkedHashSet<>(BUILTIN_TYPES);
        typeNames.addAll(decls.namedTypes().keySet());
        // 検査が届かない位置（型を書く所など）でも、プログラムの enum・record の名前を出す
        for (Ast.Stmt s : program.members()) {
            String name = s instanceof Ast.EnumDecl e ? e.name.name : s instanceof Ast.RecordDecl r ? r.name.name : PROBE;
            if (!name.equals(PROBE)) typeNames.add(name);
        }
        typeNames.addAll(libraries);
        for (String t : typeNames) out.putIfAbsent(t, new Item(t, ItemKind.TYPE, "", null, false));
        for (String k : KEYWORDS) {
            boolean exp = expected != null && (k.equals("true") || k.equals("false")) && matches(Types.BOOL, expected)
                    || expected != null && k.equals("null") && Types.isNullable(expected);
            out.putIfAbsent(k, new Item(k, ItemKind.KEYWORD, "", null, exp));
        }
        List<Item> items = new ArrayList<>(out.values());
        items.sort(Comparator.comparing((Item i) -> !i.expected()).thenComparingInt(i -> rank(i.kind())).thenComparing(Item::label));
        return items;
    }

    private static ItemKind kindOf(Probe.Visible v) {
        return switch (v.kind()) {
            case LOCAL -> ItemKind.LOCAL;
            case PARAM -> ItemKind.PARAMETER;
            case CONST -> ItemKind.CONSTANT;
            case FUNCTION -> ItemKind.FUNCTION;
            case GLOBAL -> globalKind(v.type());
            case TYPE -> ItemKind.TYPE;
            case PROPERTY -> ItemKind.PROPERTY;
        };
    }

    /** 一番外側のホストの名前: 入れ物・イベント（{@code Tick += …}。PC-3）・それ以外。 */
    private static ItemKind globalKind(Type t) {
        if (t instanceof Type.Opaque o && o.isNamespace()) return ItemKind.NAMESPACE;
        if (t instanceof Type.TypeName) return ItemKind.TYPE; // 台帳の enum（Direction）
        return t instanceof Type.Event ? ItemKind.EVENT : ItemKind.GLOBAL;
    }

    private static ItemKind memberKind(Type t) {
        if (t instanceof Type.Event) return ItemKind.EVENT;
        return isCallable(t) ? ItemKind.METHOD : ItemKind.PROPERTY;
    }

    /** 並べる順: 手元の名前 → 関数 → 定数 → ホストの名前 → 型 → 予約語。 */
    private static int rank(ItemKind k) {
        return switch (k) {
            case LOCAL, PARAMETER, PROPERTY -> 0;
            case FUNCTION -> 1;
            case CONSTANT -> 2;
            case GLOBAL, NAMESPACE, METHOD, EVENT -> 3;
            case TYPE -> 4;
            case KEYWORD -> 5;
        };
    }

    private static Type usableExpected(Type t) {
        if (t == null || t == Types.ERROR || t == Types.VOID || t == Types.NEVER) return null;
        return t;
    }

    /** 期待する型に合うか。関数の候補は、期待する型が関数でなければ呼んだ結果で比べる。 */
    static boolean matches(Type t, Type expected) {
        if (expected == null || t == null || t == Types.ERROR) return false;
        if (t instanceof Type.Opaque o && o.isNamespace()) return false;
        if (t instanceof Type.TypeName) return false;
        if (Types.isAssignable(t, expected)) return true;
        if (!isCallable(expected)) {
            if (t instanceof Type.Function f) return f.result() != Types.VOID && Types.isAssignable(f.result(), expected);
            if (t instanceof Type.Overloads os) {
                for (Type.Function f : os.signatures()) if (f.result() != Types.VOID && Types.isAssignable(f.result(), expected)) return true;
            }
        }
        return false;
    }

    private static boolean isCallable(Type t) {
        return t instanceof Type.Function || t instanceof Type.Overloads;
    }

    // ------------------------------------------------------------------
    // 位置
    // ------------------------------------------------------------------

    static boolean isIdentPart(char c) {
        return c == '_' || Character.isLetterOrDigit(c);
    }

    private static boolean isAfterIdentifier(String text, int digitPos) {
        int i = digitPos;
        while (i >= 0 && isIdentPart(text.charAt(i))) i--;
        // 語の先頭が数字なら数（1.）、名前なら項目（a1.）
        return i + 1 <= digitPos && !Character.isDigit(text.charAt(i + 1));
    }

    /** 文字列・補間文字列の文字の部分・コメントの中か。 */
    static boolean insideLiteralOrComment(Source source, int offset) {
        Lexer.Result lexed = Lexer.lex(source, new ArrayList<>());
        for (var c : lexed.comments()) {
            Span s = c.span();
            boolean line = c.kind() == com.nishiyu.lunex.script.lang.syntax.Comment.Kind.LINE;
            if (s.start() < offset && (offset < s.end() || line && offset == s.end())) return true;
        }
        for (var t : lexed.tokens()) {
            if (t.start() >= offset) break;
            boolean literal = t.kind() == com.nishiyu.lunex.script.lang.syntax.Token.Kind.STRING
                    || t.kind() == com.nishiyu.lunex.script.lang.syntax.Token.Kind.CHAR || t.isInterpolation();
            // 書式（{x:F1| } の中）は、終わりの } の直前まで文字そのもの（PC-6f）
            boolean format = t.kind() == com.nishiyu.lunex.script.lang.syntax.Token.Kind.INTERP_FORMAT;
            if (!literal || (format ? offset > t.end() : offset >= t.end())) continue;
            // 補間の {…} の中は式（別の字句）。字句の端（"…{ の直後・}…" の直前）は字句の外として扱う
            return true;
        }
        return false;
    }

    /** 構文木から、{@code start} の位置にある仮の名前を探す。 */
    static Ast.Ident findProbe(Ast.Node root, int start) {
        Ast.Node[] found = new Ast.Node[1];
        walk(root, n -> {
            if (found[0] == null && n instanceof Ast.Ident id && id.name.equals(PROBE) && id.nameSpan().start() == start) found[0] = id;
        });
        return (Ast.Ident) found[0];
    }

    static void walk(Ast.Node root, java.util.function.Consumer<Ast.Node> visit) {
        java.util.ArrayDeque<Ast.Node> stack = new java.util.ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            Ast.Node n = stack.pop();
            visit.accept(n);
            List<Ast.Node> ch = n.children();
            for (int i = ch.size() - 1; i >= 0; i--) stack.push(ch.get(i));
        }
    }
}
