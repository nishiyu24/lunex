package com.nishiyu.lunex.script.lang.syntax;

import com.nishiyu.lunex.script.lang.DiagCode;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.syntax.Ast.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 再帰下降の構文解析。C# に近い文法（型を前に書く宣言、{@code var}、ラムダ、{@code foreach}、文末の {@code ;} は必須）。
 * v1 で使わない構文と JS の書き方は、読み飛ばさずに理由付きで診断する。
 *
 * <p>エラーからの回復は文の単位で行う。読めなかった文は {@link ErrorStmt} に原文ごと残す。
 * 入れ子の深さ・構文木の大きさ・ソースの長さには上限があり、超えたら解析をやめて診断を返す（スタックを使い切らない）。
 */
public final class Parser {

    /** 解析の再帰の上限（括弧・ブロック・単項演算などの入れ子）。 */
    public static final int MAX_NESTING = 128;
    /** 構文木の高さの上限（{@code a + b + c …} のような左に伸びる鎖も数える）。 */
    public static final int MAX_TREE_HEIGHT = 512;
    public static final int MAX_NODES = 200_000;
    public static final int MAX_SOURCE_CHARS = 512 * 1024;

    /** 組み込みの型の名前（予約語）。 */
    public static final Set<String> TYPE_KEYWORDS = Set.of("int", "double", "bool", "char", "string", "void", "dynamic");
    private static final Set<String> UNSUPPORTED_NUMERIC = Set.of("float", "long", "byte", "short", "decimal", "uint", "ulong");

    public record Result(Source source, Program program, List<Comment> comments, List<Diagnostic> diagnostics) {
        public boolean hasErrors() {
            return diagnostics.stream().anyMatch(Diagnostic::isError);
        }
    }

    /** ソースを解析し、コメントを木に付ける。 */
    public static Result parse(Source source) {
        return parse(source, 0);
    }

    /** {@code start} から最後までを 1 つのファイルとして解析する（{@link Source#append} でつないだ補助クラス。PC-7）。位置は全体での添字。 */
    public static Result parse(Source source, int start) {
        List<Diagnostic> diags = new ArrayList<>();
        // 補助クラスは、つないだ全体でも同じ大きさまで
        if (source.text().length() > MAX_SOURCE_CHARS) {
            diags.add(Diagnostic.of(DiagCode.SOURCE_TOO_LARGE, new Span(start, start), MAX_SOURCE_CHARS));
            return new Result(source, new Program(new Span(start, start), List.of()), List.of(), diags);
        }
        Lexer.Result lexed = Lexer.lex(source, start, diags);
        Parser p = new Parser(source, lexed.tokens(), diags, false);
        Program program = p.parseProgram(start);
        CommentAttacher.attach(source, program, lexed.comments(), lexed.tokens());
        // 字句と構文の診断を位置の順に並べる（同じ位置なら見つけた順）
        diags.sort(java.util.Comparator.comparingInt(d -> d.span().start()));
        return new Result(source, program, lexed.comments(), diags);
    }

    public static Result parse(String text) {
        return parse(Source.of(text));
    }

    /**
     * 型を 1 つ解析する。{@code declaration} が真なら、ホストの宣言だけに許す書き方を受け付ける:
     * 関数の形 {@code <U> U[] (Func<T, U> f, int? n = null)}、条件の印 {@code observe}、
     * オブジェクトの形 {@code { int radius; string? filter; }}、イベント名の型 {@code "command"}、{@code params T[] rest}。
     */
    public static TypeNode parseType(String text, boolean declaration, List<Diagnostic> diags) {
        Source source = Source.of(text);
        Lexer.Result lexed = Lexer.lex(source, diags);
        Parser p = new Parser(source, lexed.tokens(), diags, declaration);
        try {
            TypeNode t = declaration ? p.parseDeclarationType() : p.parseType();
            if (p.cur().kind() != Token.Kind.EOF) p.fail(DiagCode.EXPECTED, "end of type", p.cur().display());
            return t;
        } catch (ParseError | Abort e) {
            return null;
        }
    }

    // ------------------------------------------------------------------

    /** 文の単位で回復する構文エラー。 */
    private static final class ParseError extends RuntimeException {
        ParseError() {
            super(null, null, false, false);
        }
    }

    /** 上限超過で解析をやめる。 */
    private static final class Abort extends RuntimeException {
        Abort() {
            super(null, null, false, false);
        }
    }

    /** {@code throw;} を書けるか（PC-6g）: {@code catch} の中・{@code catch} の中の {@code finally} の中・どちらでもない。 */
    private enum Rethrow { NONE, CATCH, FINALLY }

    /**
     * 文の文脈（break / continue / return / await を使えるか、クラスのメンバーの並びか）。
     *
     * @param rethrow       {@code throw;} を書けるか
     * @param outer         {@code finally} の中なら、その外側（break・continue・return が外へ出られない。PC-6g）。なければ null
     * @param filter        {@code catch} の {@code when} の条件の中（await を書けない）
     */
    private record Context(boolean function, boolean async, int loops, int breakables, boolean classBody, Rethrow rethrow, Context outer,
                           boolean filter) {
        Context(boolean function, boolean async, int loops, int breakables, boolean classBody) {
            this(function, async, loops, breakables, classBody, Rethrow.NONE, null, false);
        }

        Context loop() {
            return new Context(function, async, loops + 1, breakables + 1, false, rethrow, outer, false);
        }

        Context breakable() {
            return new Context(function, async, loops, breakables + 1, false, rethrow, outer, false);
        }

        Context catchBody() {
            return new Context(function, async, loops, breakables, false, Rethrow.CATCH, outer, false);
        }

        Context finallyBody() {
            return new Context(function, async, 0, 0, false, rethrow == Rethrow.NONE ? Rethrow.NONE : Rethrow.FINALLY, this, false);
        }

        Context catchFilter() {
            return new Context(function, async, loops, breakables, classBody, rethrow, outer, true);
        }

        /** {@code finally} の外側に、break（{@code continue} なら false）の飛び先があるか。 */
        boolean leavesFinally(boolean isBreak) {
            for (Context c = outer; c != null; c = c.outer) if ((isBreak ? c.breakables : c.loops) > 0) return true;
            return false;
        }

        /** 一番外側（{@code using} とクラスを書ける）。 */
        boolean topLevel() {
            return !function && !classBody;
        }
    }

    private final Source source;
    private final List<Token> tokens;
    private final List<Diagnostic> diags;
    private final boolean declarationMode;
    private int pos;
    private int prevEnd;
    private int nesting;
    private int nodes;
    private Context ctx = new Context(false, false, 0, 0, false);
    /** record の中（{@code this} は record の値。クラスの中の {@code this.x} はクラスのメンバー。PC-6i）。 */
    private boolean inRecord;

    private Parser(Source source, List<Token> tokens, List<Diagnostic> diags, boolean declarationMode) {
        this.source = source;
        this.tokens = new ArrayList<>(tokens);
        this.diags = diags;
        this.declarationMode = declarationMode;
    }

    // ==================================================================
    // 字句の操作
    // ==================================================================

    private Token cur() {
        return tokens.get(pos);
    }

    private Token peek(int n) {
        return tokens.get(Math.min(pos + n, tokens.size() - 1));
    }

    private Token tokenAt(int i) {
        return tokens.get(Math.min(i, tokens.size() - 1));
    }

    private Token next() {
        Token t = tokens.get(pos);
        if (t.kind() != Token.Kind.EOF) pos++;
        prevEnd = t.end();
        return t;
    }

    private boolean at(String s) {
        return cur().is(s);
    }

    private boolean eat(String s) {
        if (at(s)) {
            next();
            return true;
        }
        return false;
    }

    private Token expect(String s) {
        if (!at(s)) fail(DiagCode.EXPECTED, "'" + s + "'", cur().display());
        return next();
    }

    private void report(DiagCode code, Span span, Object... args) {
        diags.add(Diagnostic.of(code, span, args));
    }

    private void report(DiagCode code, Token at, Object... args) {
        report(code, at.span(), args);
    }

    private ParseError fail(DiagCode code, Object... args) {
        diags.add(Diagnostic.of(code, cur().span(), args));
        throw new ParseError();
    }

    private Span from(int start) {
        return new Span(start, Math.max(start, prevEnd));
    }

    /** ノードを仕上げる: 高さと数を数え、上限を確かめる。 */
    private <T extends Node> T fin(T node) {
        int h = 0;
        for (Node c : node.children()) h = Math.max(h, c.depth);
        node.depth = h + 1;
        if (node.depth > MAX_TREE_HEIGHT) {
            diags.add(Diagnostic.of(DiagCode.TOO_DEEP, node.span(), MAX_TREE_HEIGHT));
            throw new Abort();
        }
        if (++nodes > MAX_NODES) {
            diags.add(Diagnostic.of(DiagCode.TOO_MANY_NODES, node.span(), MAX_NODES));
            throw new Abort();
        }
        return node;
    }

    private void enter() {
        if (++nesting > MAX_NESTING) {
            diags.add(Diagnostic.of(DiagCode.TOO_DEEP, cur().span(), MAX_NESTING));
            throw new Abort();
        }
    }

    private void exit() {
        nesting--;
    }

    private static boolean isIdent(Token t) {
        return t.kind() == Token.Kind.IDENT;
    }

    /** {@code string.Join(…)}・{@code int.Parse(…)}・{@code double.NaN} の型の名前（型ではなく静的なメンバーの入れ物。PC-2・PC-6f）。 */
    private boolean isTypeStatic(Token t) {
        return (t.is("string") || t.is("int") || t.is("double") || t.is("char")) && peek(1).is(".");
    }

    /** {@code (Name)} の次の字句が型変換の値の始まりか（C# 12.9.7 の規則）。 */
    private static boolean castFollows(Token t) {
        return switch (t.kind()) {
            case IDENT, NUMBER, STRING, CHAR, INTERP_FULL, INTERP_HEAD -> true;
            case KEYWORD -> !t.text().equals("as") && !t.text().equals("is");
            case PUNCT -> t.is("~") || t.is("!") || t.is("(");
            default -> false;
        };
    }

    private static boolean isTypeKeyword(Token t) {
        return t.kind() == Token.Kind.KEYWORD && TYPE_KEYWORDS.contains(t.text());
    }

    /** 名前を読む。予約語なら診断して続ける。 */
    private Ident parseBindingName() {
        Token t = cur();
        if (t.kind() == Token.Kind.KEYWORD && !t.is("in")) {
            report(DiagCode.RESERVED_WORD, t, t.text());
            next();
            return fin(new Ident(t.span(), t.text()));
        }
        if (at("(")) fail(DiagCode.DECONSTRUCTION_PLACE);
        // C# では nameof という名前のメソッドがあると、nameof(x) はその呼び出しになる。混ざらないように名前にはしない
        if (t.isIdent("nameof")) report(DiagCode.RESERVED_WORD, t, t.text());
        if (!isIdent(t)) fail(DiagCode.EXPECTED, "name", t.display());
        next();
        return fin(new Ident(t.span(), t.text()));
    }

    // ==================================================================
    // 型の先読み（文の頭が宣言か式か）
    // ==================================================================

    /** {@code i} から型として読める字句の並びの次の位置。型でなければ -1。 */
    private int scanType(int i) {
        return scanType(i, 0);
    }

    /** {@code level} は括弧の入れ子の深さ（{@code ((((…} で再帰がスタックを使い切らないように止める）。 */
    private int scanType(int i, int level) {
        Token t = tokenAt(i);
        if (t.is("(")) {
            i = scanTupleType(i, level);
            if (i < 0) return -1;
        } else if (isTypeKeyword(t)) {
            i++;
        } else if (isIdent(t)) {
            int end = scanQualifiedName(i);
            boolean qualified = end > i + 1;
            i = end;
            if (!qualified && tokenAt(i).is("<")) {
                int depth = 0;
                while (true) {
                    Token a = tokenAt(i);
                    if (a.is("<")) depth++;
                    else if (a.is(">")) depth--;
                    else if (a.is(">>")) depth -= 2;
                    else if (a.is("(")) {
                        i = scanTupleType(i, level);
                        if (i < 0) return -1;
                        continue;
                    } else if (!(isIdent(a) || isTypeKeyword(a) || a.is(",") || a.is(".") || a.is("?") || a.is("[") || a.is("]"))) return -1;
                    i++;
                    if (depth == 0) break;
                    if (depth < 0) return -1;
                }
            }
        } else {
            return -1;
        }
        while (true) {
            Token a = tokenAt(i);
            if (a.is("?")) i++;
            else if (a.is("[") && tokenAt(i + 1).is("]")) i += 2;
            else return i;
        }
    }

    /** {@code i} の名前から、続く {@code .名前}（{@code Storage.Kind}。PC-7）まで読んだ次の位置。 */
    private int scanQualifiedName(int i) {
        i++;
        while (tokenAt(i).is(".") && isIdent(tokenAt(i + 1))) i += 2;
        return i;
    }

    /** 名前と、続く {@code .名前} を読む（{@code Storage.Kind}）。 */
    private String parseQualifiedName() {
        StringBuilder sb = new StringBuilder(next().text());
        while (at(".") && isIdent(peek(1))) {
            next();
            sb.append('.').append(next().text());
        }
        return sb.toString();
    }

    /** {@code (} の位置 {@code i} からタプルの型（{@code (int, string s)}）として読める字句の並びの次の位置。型でなければ -1。 */
    private int scanTupleType(int i, int level) {
        if (level >= MAX_NESTING) return -1;
        int count = 0;
        do {
            i = scanType(i + 1, level + 1);
            if (i < 0) return -1;
            if (isIdent(tokenAt(i))) i++;
            count++;
        } while (tokenAt(i).is(","));
        return count >= 2 && tokenAt(i).is(")") ? i + 1 : -1;
    }

    /** 現在位置から {@code 型 名前} の宣言が始まるか。 */
    private boolean isDeclarationStart() {
        int after = scanType(pos);
        if (after < 0 || !isIdent(tokenAt(after))) return false;
        if (tokenAt(after).isIdent("with") && tokenAt(after + 1).is("{")) return false; // a with { … }
        // a ? b : c の a? を型と読まない
        boolean nullable = false;
        for (int i = pos; i < after; i++) if (tokenAt(i).is("?")) nullable = true;
        if (!nullable) return true;
        Token follow = tokenAt(after + 1);
        if (follow.is("(")) {
            // Entity? find() { … } と a ? b() : c を分ける
            int close = matchingParen(after + 1);
            return close > 0 && (tokenAt(close + 1).is("{") || tokenAt(close + 1).is("=>"));
        }
        if (!ctx.function && (follow.is("{") || follow.is("=>"))) return true; // int? X { get; set; }・int? X => …
        return follow.is("=") || follow.is(";") || follow.is(",") || follow.is("in");
    }

    // ==================================================================
    // 文
    // ==================================================================

    private Program parseProgram(int start) {
        List<Stmt> body = new ArrayList<>();
        try {
            while (cur().kind() != Token.Kind.EOF) {
                if (at("}")) {
                    report(DiagCode.UNEXPECTED_TOKEN, cur(), "'}'");
                    next();
                    continue;
                }
                body.add(parseStatement());
            }
        } catch (Abort a) {
            // 上限超過: ここまでの木を返す
        }
        return new Program(new Span(start, source.text().length()), body);
    }

    /** if・ループの本体（C# と同じく、ブロックで囲まない宣言は書けない）。 */
    private Stmt parseEmbedded() {
        Stmt s = parseStatement();
        if (s instanceof VarDecl || s instanceof FunctionDecl) report(DiagCode.EMBEDDED_DECLARATION, s.span());
        return s;
    }

    private Stmt parseStatement() {
        int start = cur().start();
        int startPos = pos;
        enter();
        try {
            return parseStatementInner();
        } catch (ParseError e) {
            return recover(start, startPos);
        } finally {
            exit();
        }
    }

    /** 読めなかった文を、次の文の切れ目まで読み飛ばす。 */
    private Stmt recover(int start, int startPos) {
        if (pos == startPos) next();
        int depth = 0;
        while (cur().kind() != Token.Kind.EOF) {
            Token t = cur();
            if (depth == 0) {
                if (t.is(";")) {
                    next();
                    break;
                }
                if (t.is("}")) break;
                if (pos > startPos && t.newlineBefore() && !t.is("else") && !t.is(".") && !t.is("?.")
                        && !t.is("catch") && !t.is("finally")) break;
            }
            if (t.is("(") || t.is("[") || t.is("{") || t.kind() == Token.Kind.INTERP_HEAD) depth++;
            if (t.is(")") || t.is("]") || t.is("}") || t.kind() == Token.Kind.INTERP_TAIL) depth--;
            next();
            if (depth < 0) break;
        }
        Span span = from(start);
        return fin(new ErrorStmt(span, source.slice(span)));
    }

    /** 文末の {@code ;}。なければ前の字句の直後を指して診断する。行が続いていれば文を読み直す。 */
    /** 本体の {@code }} の後に {@code ;} は書けない（C# の CS1597）。 */
    private void noSemicolon() {
        if (!at(";")) return;
        report(DiagCode.UNEXPECTED_TOKEN, cur(), "';'");
        next();
    }

    private void expectSemicolon() {
        if (eat(";")) return;
        Token t = cur();
        if (t.is("}") || t.kind() == Token.Kind.EOF || t.newlineBefore()) {
            report(DiagCode.EXPECTED, new Span(prevEnd, prevEnd), "';'", t.display());
            return;
        }
        fail(DiagCode.EXPECTED, "';'", t.display());
    }

    private Stmt parseStatementInner() {
        Token t = cur();
        if (t.kind() == Token.Kind.PUNCT) {
            if (t.is("{")) return parseBlock();
            if (t.is(";")) {
                next();
                return fin(new Empty(t.span()));
            }
            if (t.is("[") && isAttributeStart()) return parseAttributed();
            // タプルの型の宣言（(int, int) p = …;・(int X, int Z) F() { … }。PC-6e）。(a, b) = …; は下の式の文
            if (t.is("(") && isDeclarationStart()) {
                TypeNode type = parseType();
                return parseDeclarationRest(t.start(), List.of(), type, false);
            }
        } else if (t.kind() == Token.Kind.KEYWORD) {
            switch (t.text()) {
                case "var" -> {
                    if (peek(1).is("(")) {
                        Expr e = parseDeconstruction();
                        expectSemicolon();
                        return fin(new ExprStmt(from(t.start()), e));
                    }
                    next();
                    VarDecl v = parseDeclarators(t.start(), List.of(), VarKind.VAR, null);
                    expectSemicolon();
                    v.setSpan(from(t.start()));
                    return v;
                }
                case "const" -> {
                    return parseConst(t.start(), List.of());
                }
                case "async" -> {
                    if (scanType(pos + 1) > 0 && isIdent(tokenAt(scanType(pos + 1)))) {
                        next();
                        TypeNode type = parseType();
                        return parseDeclarationRest(t.start(), List.of(), type, true);
                    }
                }
                case "using" -> {
                    if (!ctx.topLevel()) throw fail(DiagCode.UNSUPPORTED_MODULE, t.text());
                    return parseUsing();
                }
                case "class" -> {
                    if (!ctx.topLevel()) throw fail(DiagCode.UNSUPPORTED_CLASS, "nested class");
                    return parseClass(t.start(), List.of());
                }
                case "public", "private", "protected", "internal", "static", "readonly", "override" -> {
                    return parseModified(t.start());
                }
                case "if" -> {
                    return parseIf();
                }
                case "for" -> {
                    return parseFor();
                }
                case "foreach" -> {
                    return parseForEach();
                }
                case "while" -> {
                    next();
                    expect("(");
                    Expr test = parseExpression();
                    expect(")");
                    Stmt body = withContext(ctx.loop(), this::parseEmbedded);
                    return fin(new While(from(t.start()), test, body));
                }
                case "do" -> {
                    next();
                    Stmt body = withContext(ctx.loop(), this::parseEmbedded);
                    expect("while");
                    expect("(");
                    Expr test = parseExpression();
                    expect(")");
                    expectSemicolon();
                    return fin(new DoWhile(from(t.start()), body, test));
                }
                case "return" -> {
                    next();
                    if (!ctx.function) report(DiagCode.RETURN_OUTSIDE_FUNCTION, t);
                    else if (ctx.outer != null) report(DiagCode.JUMP_OUT_OF_FINALLY, t, "return");
                    Expr value = at(";") || at("}") ? null : parseExpression();
                    expectSemicolon();
                    return fin(new Return(from(t.start()), value));
                }
                case "break", "continue" -> {
                    next();
                    boolean isBreak = t.is("break");
                    if ((isBreak ? ctx.breakables : ctx.loops) == 0) {
                        if (ctx.leavesFinally(isBreak)) report(DiagCode.JUMP_OUT_OF_FINALLY, t, t.text());
                        else report(isBreak ? DiagCode.BREAK_OUTSIDE_LOOP : DiagCode.CONTINUE_OUTSIDE_LOOP, t);
                    }
                    expectSemicolon();
                    return fin(isBreak ? new Break(from(t.start())) : new Continue(from(t.start())));
                }
                case "switch" -> {
                    return parseSwitch();
                }
                case "enum" -> {
                    if (!ctx.classBody) throw fail(DiagCode.ENUM_PLACE);
                    return parseEnum(t.start(), List.of());
                }
                case "record" -> {
                    if (!ctx.classBody) throw fail(DiagCode.RECORD_PLACE);
                    return parseRecord(t.start(), List.of());
                }
                case "struct", "interface" -> throw fail(DiagCode.UNSUPPORTED_CLASS, t.text());
                case "try" -> {
                    return parseTry();
                }
                case "catch", "finally" -> throw fail(DiagCode.UNEXPECTED_TOKEN, t.display());
                case "throw" -> {
                    next();
                    if (at(";") && ctx.rethrow != Rethrow.CATCH) {
                        report(ctx.rethrow == Rethrow.FINALLY ? DiagCode.RETHROW_IN_FINALLY : DiagCode.RETHROW_OUTSIDE_CATCH, t);
                    }
                    Expr value = at(";") || at("}") ? null : parseExpression();
                    expectSemicolon();
                    return fin(new Throw(from(t.start()), value));
                }
                case "namespace" -> throw fail(DiagCode.UNSUPPORTED_MODULE, t.text());
                case "goto" -> throw fail(DiagCode.UNSUPPORTED_LABEL);
                case "yield" -> throw fail(DiagCode.UNSUPPORTED_GENERATOR);
                case "abstract", "virtual", "sealed", "partial" -> throw fail(DiagCode.UNSUPPORTED_KEYWORD, t.text());
                case "case", "default" -> throw fail(DiagCode.UNEXPECTED_TOKEN, t.display());
                default -> {
                    if (UNSUPPORTED_NUMERIC.contains(t.text())) throw fail(DiagCode.UNSUPPORTED_NUMERIC_TYPE, t.text());
                    if (t.is("object")) throw fail(DiagCode.UNSUPPORTED_KEYWORD, t.text());
                    if (isTypeKeyword(t) && !isTypeStatic(t)) {
                        TypeNode type = parseType();
                        return parseDeclarationRest(t.start(), List.of(), type, false);
                    }
                }
            }
        } else if (t.kind() == Token.Kind.IDENT) {
            if (peek(1).is(":") && !peek(2).is(":")) throw fail(DiagCode.UNSUPPORTED_LABEL);
            if (isDeclarationStart()) {
                TypeNode type = parseType();
                return parseDeclarationRest(t.start(), List.of(), type, false);
            }
        }
        Expr e = parseExpression();
        if (!isStatementExpression(e)) report(DiagCode.INVALID_EXPRESSION_STATEMENT, e.span());
        expectSemicolon();
        return fin(new ExprStmt(from(t.start()), e));
    }

    /**
     * 文の頭の {@code [} が属性か（PK-2）。C# では文の頭の {@code [名前} はいつも属性。JavaScript の {@code [a, b] = …} のような書き間違いは、
     * 今までどおり式として診断する。
     */
    private boolean isAttributeStart() {
        if (!isIdent(peek(1))) return false;
        int depth = 0;
        int i = pos;
        do {
            Token t = tokenAt(i++);
            if (t.kind() == Token.Kind.EOF) return true; // 入力の途中
            if (t.is("[") || t.is("(") || t.is("{")) depth++;
            else if (t.is("]") || t.is(")") || t.is("}")) depth--;
        } while (depth > 0);
        Token after = tokenAt(i);
        return isIdent(after) || after.kind() == Token.Kind.KEYWORD || after.is("[") || after.is("(") || after.is("}")
                || after.kind() == Token.Kind.EOF;
    }

    /**
     * 属性の付いた文（PK-2）。付けられるのは、メソッドの {@code [Block("ラベル")]} 1 つだけ。C# と同じく {@code [A, B]}・{@code [A] [B]} の形も
     * 読む。クラスのメソッドか、ラベルの書式が正しいかは検査で確かめる。
     */
    private Stmt parseAttributed() {
        int start = cur().start();
        boolean seen = false;
        BlockAttribute block = null;
        while (at("[")) {
            int open = cur().start();
            StringLit label = null;
            next();
            do {
                int as = cur().start();
                StringBuilder name = new StringBuilder();
                do {
                    if (!isIdent(cur())) fail(DiagCode.EXPECTED, "attribute name", cur().display());
                    name.append(name.isEmpty() ? "" : ".").append(next().text());
                } while (eat("."));
                if (at(":")) name.append(next().text()); // [method: Block(…)]
                Span at = from(as);
                if (!name.toString().equals("Block")) {
                    report(DiagCode.UNKNOWN_ATTRIBUTE, at, name);
                    if (name.charAt(name.length() - 1) == ':') next();
                    if (at("(")) skipParentheses();
                } else {
                    if (seen) report(DiagCode.ATTRIBUTE_REPEATED, at, name);
                    StringLit read = parseBlockLabel(at);
                    if (!seen) label = read;
                    seen = true;
                }
            } while (eat(",") && !at("]"));
            expect("]");
            if (label != null) block = fin(new BlockAttribute(from(open), label));
        }
        if (at("}") || cur().kind() == Token.Kind.EOF) throw fail(DiagCode.EXPECTED, "method", cur().display());
        Stmt s = parseStatementInner();
        if (s instanceof FunctionDecl f && !f.property) {
            return block == null ? f : fin(new FunctionDecl(from(start), block, f.modifiers, f.async, f.returnType, f.name, f.params, f.body));
        }
        if (!(s instanceof ErrorStmt)) report(DiagCode.ATTRIBUTE_PLACE, new Span(start, start + 1));
        return s;
    }

    /** {@code ("ラベル")}。文字列リテラル 1 つでなければ診断して null。 */
    private StringLit parseBlockLabel(Span at) {
        if (at("(") && peek(1).kind() == Token.Kind.STRING && peek(2).is(")")) {
            next();
            StringLit label = (StringLit) parsePrimary();
            expect(")");
            return label;
        }
        report(DiagCode.BLOCK_LABEL_LITERAL, at);
        if (at("(")) skipParentheses();
        return null;
    }

    private void skipParentheses() {
        int depth = 0;
        do {
            if (cur().kind() == Token.Kind.EOF) fail(DiagCode.EXPECTED, "')'", cur().display());
            Token t = next();
            if (t.is("(")) depth++;
            else if (t.is(")")) depth--;
        } while (depth > 0);
    }

    private static boolean isStatementExpression(Expr e) {
        return !e.parenthesized && (e instanceof Assign || e instanceof Call || e instanceof Update || e instanceof Await
                || e instanceof New || e instanceof ErrorExpr);
    }

    private <T> T withContext(Context c, java.util.function.Supplier<T> body) {
        Context saved = ctx;
        ctx = c;
        try {
            return body.get();
        } finally {
            ctx = saved;
        }
    }

    private Block parseBlock() {
        Token open = expect("{");
        List<Stmt> body = new ArrayList<>();
        while (!at("}")) {
            if (cur().kind() == Token.Kind.EOF) fail(DiagCode.EXPECTED, "'}'", cur().display());
            body.add(parseStatement());
        }
        Token close = next();
        boolean single = source.newlinesBetween(open.start(), close.end()) == 0;
        return fin(new Block(from(open.start()), body, single));
    }

    /** {@code const int A = 1;}（{@code const} の位置から）。 */
    private VarDecl parseConst(int start, List<Mod> mods) {
        expect("const");
        if (at("var")) fail(DiagCode.EXPECTED, "type", cur().display());
        TypeNode type = parseType();
        VarDecl v = parseDeclarators(start, mods, VarKind.CONST, type);
        expectSemicolon();
        v.setSpan(from(start));
        return v;
    }

    /** 修飾子の並び（{@code public static} など）。重なり・組み合わせは検査で確かめる。 */
    private List<Mod> parseModifiers() {
        List<Mod> mods = new ArrayList<>();
        while (cur().kind() == Token.Kind.KEYWORD && Modifier.of(cur().text()) != null) {
            Token m = next();
            mods.add(new Mod(Modifier.of(m.text()), m.span()));
        }
        return mods;
    }

    /** 修飾子で始まる宣言（クラス・フィールド・メソッド・const）。 */
    private Stmt parseModified(int start) {
        List<Mod> mods = parseModifiers();
        if (at("class")) {
            if (!ctx.topLevel()) throw fail(DiagCode.UNSUPPORTED_CLASS, "nested class");
            return parseClass(start, mods);
        }
        if (at("const")) return parseConst(start, mods);
        if (at("enum")) {
            if (!ctx.classBody) throw fail(DiagCode.ENUM_PLACE);
            return parseEnum(start, mods);
        }
        if (at("record")) {
            if (!ctx.classBody) throw fail(DiagCode.RECORD_PLACE);
            return parseRecord(start, mods);
        }
        boolean async = false;
        if (at("async") && scanType(pos + 1) > 0 && isIdent(tokenAt(scanType(pos + 1)))) {
            next();
            async = true;
        }
        if (at("var")) {
            next();
            VarDecl v = parseDeclarators(start, mods, VarKind.VAR, null);
            expectSemicolon();
            v.setSpan(from(start));
            return v;
        }
        int after = scanType(pos);
        if (after > 0 && isIdent(tokenAt(after))) {
            TypeNode type = parseType();
            return parseDeclarationRest(start, mods, type, async);
        }
        throw fail(DiagCode.EXPECTED, "declaration", cur().display());
    }

    /** {@code using System.Linq;}（一番外側だけ）。 */
    private Stmt parseUsing() {
        Token kw = expect("using");
        if (at("static") || at("var") || at("(")) throw fail(DiagCode.UNSUPPORTED_USING);
        int ns = cur().start();
        if (!isIdent(cur())) fail(DiagCode.EXPECTED, "namespace", cur().display());
        StringBuilder name = new StringBuilder(next().text());
        while (at(".")) {
            next();
            if (!isIdent(cur())) fail(DiagCode.EXPECTED, "name", cur().display());
            name.append('.').append(next().text());
        }
        if (at("=")) throw fail(DiagCode.UNSUPPORTED_USING);
        Ident id = fin(new Ident(from(ns), name.toString()));
        expectSemicolon();
        return fin(new UsingDirective(from(kw.start()), id));
    }

    /**
     * {@code class 名前 : 基底 { メンバー }}（一番外側だけ。PC-1）。メンバーは文として読み、フィールド・メソッド以外は検査で誤りにする。
     * 閉じ括弧がないまま終わったときは、読めたメンバーを残す（入力中でも補完・診断を続ける）。
     */
    private Stmt parseClass(int start, List<Mod> mods) {
        expect("class");
        Ident name = parseBindingName();
        if (at("<")) throw fail(DiagCode.UNSUPPORTED_CLASS, "generic class");
        TypeNode base = null;
        if (eat(":")) {
            base = parseType();
            if (at(",")) throw fail(DiagCode.UNSUPPORTED_CLASS, "interfaces");
        }
        expect("{");
        List<Stmt> members = new ArrayList<>();
        Context saved = ctx;
        ctx = new Context(false, false, 0, 0, true);
        try {
            while (!at("}")) {
                if (cur().kind() == Token.Kind.EOF) {
                    report(DiagCode.EXPECTED, cur(), "'}'", cur().display());
                    return fin(new ClassDecl(from(start), mods, name, base, members));
                }
                members.add(parseStatement());
            }
        } finally {
            ctx = saved;
        }
        next();
        return fin(new ClassDecl(from(start), mods, name, base, members));
    }

    /**
     * {@code enum 名前 { 項目, 項目 = 値, … }}（クラスの中だけ。PC-6a）。最後の項目の後のカンマと、閉じ括弧の後の {@code ;} は C# と同じく
     * 書いてよい（書式化で消す）。値の型（{@code : byte}）は書けない。
     */
    private Stmt parseEnum(int start, List<Mod> mods) {
        expect("enum");
        Ident name = parseBindingName();
        if (at(":")) throw fail(DiagCode.ENUM_BASE);
        if (at("<")) throw fail(DiagCode.UNSUPPORTED_CLASS, "generic enum");
        Token open = expect("{");
        List<EnumMember> members = new ArrayList<>();
        while (!at("}")) {
            if (cur().kind() == Token.Kind.EOF) fail(DiagCode.EXPECTED, "'}'", cur().display());
            int ms = cur().start();
            Ident member = parseBindingName();
            Expr value = eat("=") ? parseConditional() : null;
            members.add(fin(new EnumMember(from(ms), member, value)));
            if (!eat(",")) {
                if (!at("}")) fail(DiagCode.EXPECTED, "',' or '}'", cur().display());
                break;
            }
        }
        Token close = next();
        boolean single = source.newlinesBetween(open.start(), close.end()) == 0;
        eat(";");
        return fin(new EnumDecl(from(start), mods, name, members, single));
    }

    /**
     * {@code record 名前(型 項目, …);} か {@code record 名前(型 項目, …) { メソッド }}（クラスの中だけ。PC-6d）。C# の
     * {@code record struct}・{@code record class}・項目の並びのない形・継承は書けない。本体の後の {@code ;} は C# と同じく書いてよい
     * （書式化で消す）。本体の中身は文として読み、メソッド以外は検査で誤りにする。
     */
    private Stmt parseRecord(int start, List<Mod> mods) {
        expect("record");
        if (at("struct") || at("class")) throw fail(DiagCode.RECORD_FORM, "record " + cur().text());
        Ident name = parseBindingName();
        if (at("<")) throw fail(DiagCode.RECORD_FORM, "generic record");
        if (!at("(")) throw fail(DiagCode.EXPECTED, "'('", cur().display());
        boolean savedRecord = inRecord;
        inRecord = true;
        try {
            return parseRecordRest(start, mods, name);
        } finally {
            inRecord = savedRecord;
        }
    }

    private Stmt parseRecordRest(int start, List<Mod> mods, Ident name) {
        List<Param> params = parseParams();
        if (at(":")) throw fail(DiagCode.RECORD_FORM, ":");
        List<Stmt> members = new ArrayList<>();
        if (!at("{")) {
            expectSemicolon();
            return fin(new RecordDecl(from(start), mods, name, params, members, -1));
        }
        int open = next().start();
        Context saved = ctx;
        ctx = new Context(false, false, 0, 0, false);
        try {
            while (!at("}")) {
                if (cur().kind() == Token.Kind.EOF) {
                    report(DiagCode.EXPECTED, cur(), "'}'", cur().display());
                    return fin(new RecordDecl(from(start), mods, name, params, members, open));
                }
                members.add(parseStatement());
            }
        } finally {
            ctx = saved;
        }
        next();
        RecordDecl r = fin(new RecordDecl(from(start), mods, name, params, members, open));
        eat(";");
        return r;
    }

    /** 型の後: {@code 名前(…)} なら関数、クラスの中の {@code 名前 { get; … }}・{@code 名前 => …} ならプロパティ、そうでなければ変数の宣言。 */
    private Stmt parseDeclarationRest(int start, List<Mod> mods, TypeNode type, boolean async) {
        if (isIdent(cur()) && peek(1).is("(")) {
            Ident name = parseBindingName();
            return parseFunctionRest(start, mods, async, type, name);
        }
        if (async) fail(DiagCode.EXPECTED, "'('", peek(1).display());
        if (isIdent(cur()) && (peek(1).is("{") || peek(1).is("=>"))) {
            if (ctx.function) throw fail(DiagCode.PROPERTY_PLACE);
            if (peek(1).is("{")) return parseAutoProperty(start, mods, type);
            Ident name = parseBindingName();
            next();
            Expr body = withContext(new Context(true, false, 0, 0, false), () -> parseOrThrow(this::parseAssignment));
            expectSemicolon();
            return fin(FunctionDecl.property(from(start), mods, type, name, body));
        }
        VarDecl v = parseDeclarators(start, mods, VarKind.TYPED, type);
        expectSemicolon();
        v.setSpan(from(start));
        return v;
    }

    /**
     * 自動プロパティ {@code int X { get; set; }}（PC-6i）。{@code { get; }}・{@code { get; private set; }} と、後ろの初期値 {@code = 値;}
     * も書ける。本体のあるアクセサーと {@code init} は書けない。
     */
    private Stmt parseAutoProperty(int start, List<Mod> mods, TypeNode type) {
        int ds = cur().start();
        Ident name = parseBindingName();
        int openAt = pos;
        int open = expect("{").start();
        List<Ast.Accessor> accessors = new ArrayList<>();
        boolean valid = true;
        while (!at("}")) {
            int as = cur().start();
            List<Mod> access = parseModifiers();
            Token word = cur();
            boolean set = word.isIdent("set");
            if (word.isIdent("init")) {
                report(DiagCode.PROPERTY_FORM, word, "init;");
                return unreadProperty(start, mods, type, ds, name, openAt);
            }
            if (!set && !word.isIdent("get")) {
                report(DiagCode.EXPECTED, word, "get; or set;", word.display());
                return unreadProperty(start, mods, type, ds, name, openAt);
            }
            next();
            if (at("{") || at("=>")) {
                report(DiagCode.PROPERTY_FORM, cur(), word.text() + " " + cur().text());
                return unreadProperty(start, mods, type, ds, name, openAt);
            }
            expectSemicolon();
            for (Ast.Accessor a : accessors) valid &= a.set() != set;
            accessors.add(new Ast.Accessor(set, access, from(as)));
        }
        next();
        if (!valid || accessors.stream().allMatch(Ast.Accessor::set)) report(DiagCode.PROPERTY_ACCESSORS, from(open));
        Expr init = eat("=") ? parseAssignment() : null;
        Declarator d = fin(new Declarator(from(ds), name, accessors, init));
        if (init != null) expectSemicolon();
        else noSemicolon();
        return fin(new VarDecl(from(start), mods, VarKind.TYPED, type, List.of(d)));
    }

    /** アクセサーを読めなかったプロパティ。閉じ括弧まで読み飛ばし、読み書きできる名前として残す（使う所を続きの誤りにしない）。 */
    private Stmt unreadProperty(int start, List<Mod> mods, TypeNode type, int nameStart, Ident name, int open) {
        pos = open;
        int depth = 0;
        do {
            if (cur().kind() == Token.Kind.EOF) break;
            Token t = next();
            if (t.is("{")) depth++;
            else if (t.is("}")) depth--;
        } while (depth > 0);
        Expr unknown = fin(new ErrorExpr(new Span(prevEnd, prevEnd)));
        List<Ast.Accessor> accessors = List.of(new Ast.Accessor(false, List.of(), name.span()), new Ast.Accessor(true, List.of(), name.span()));
        return fin(new VarDecl(from(start), mods, VarKind.TYPED, type, List.of(fin(new Declarator(from(nameStart), name, accessors, unknown)))));
    }

    /**
     * {@code 名前 = 値, 名前 = 値}。末尾の {@code ;} は呼び出し側。初期値は必須（クラスの型を書いたフィールドは省ける。
     * 省けるかは検査で型から決める）。
     */
    private VarDecl parseDeclarators(int start, List<Mod> mods, VarKind kind, TypeNode type) {
        List<Declarator> decls = new ArrayList<>();
        do {
            int ds = cur().start();
            Ident name = parseBindingName();
            Expr init = null;
            if (eat("=")) {
                init = parseAssignment();
            } else if (!(ctx.classBody && kind == VarKind.TYPED)) {
                String head = kind == VarKind.VAR ? "var" : kind == VarKind.CONST ? "const" : "";
                report(DiagCode.MISSING_INITIALIZER, name.span(), (head.isEmpty() ? "" : head + " ") + name.name);
            }
            decls.add(fin(new Declarator(from(ds), name, init)));
        } while (eat(","));
        return fin(new VarDecl(from(start), mods, kind, type, decls));
    }

    private FunctionDecl parseFunctionRest(int start, List<Mod> mods, boolean async, TypeNode returnType, Ident name) {
        List<Param> params = parseParams();
        Context fnCtx = new Context(true, async, 0, 0, false);
        Node body;
        if (at("{")) {
            body = withContext(fnCtx, this::parseBlock);
            if (!ctx.function) noSemicolon(); // 中の関数の後なら空の文
        } else if (eat("=>")) {
            body = withContext(fnCtx, () -> parseOrThrow(this::parseAssignment));
            expectSemicolon();
        } else {
            throw fail(DiagCode.EXPECTED, "'{'", cur().display());
        }
        return fin(new FunctionDecl(from(start), mods, async, returnType, name, params, body));
    }

    /** 関数の引数 {@code (int a, string b = "x")}。型は必須。 */
    private List<Param> parseParams() {
        expect("(");
        List<Param> params = new ArrayList<>();
        boolean sawOptional = false;
        while (!at(")")) {
            int ps = cur().start();
            if (at("params")) fail(DiagCode.UNSUPPORTED_KEYWORD, "params");
            if (at("var")) fail(DiagCode.EXPECTED, "type", cur().display());
            TypeNode type = parseType();
            Ident name = parseBindingName();
            Expr def = eat("=") ? parseAssignment() : null;
            Param p = fin(new Param(from(ps), type, name, def));
            checkParam(params, p, sawOptional);
            sawOptional |= def != null;
            params.add(p);
            if (!eat(",")) break;
        }
        expect(")");
        return params;
    }

    private void checkParam(List<Param> params, Param p, boolean sawOptional) {
        for (Param q : params) {
            if (q.name.name.equals(p.name.name)) report(DiagCode.DUPLICATE_PARAMETER, p.name.span(), p.name.name);
        }
        if (p.defaultValue == null && sawOptional) report(DiagCode.REQUIRED_AFTER_OPTIONAL, p.name.span(), p.name.name);
    }

    private Stmt parseIf() {
        Token kw = next();
        expect("(");
        Expr test = parseExpression();
        expect(")");
        Stmt then = parseEmbedded();
        Stmt otherwise = eat("else") ? parseEmbedded() : null;
        return fin(new If(from(kw.start()), test, then, otherwise));
    }

    private Stmt parseFor() {
        Token kw = next();
        expect("(");
        Stmt init = null;
        if (at("var") && peek(1).is("(")) {
            int start = cur().start();
            Expr e = parseDeconstruction();
            init = fin(new ExprStmt(from(start), e));
        } else if (at("var") || (isTypeKeyword(cur()) && !isTypeStatic(cur())) || ((isIdent(cur()) || at("(")) && isDeclarationStart())) {
            int start = cur().start();
            TypeNode type = eat("var") ? null : parseType();
            init = parseDeclarators(start, List.of(), type == null ? VarKind.VAR : VarKind.TYPED, type);
        } else if (!at(";")) {
            int start = cur().start();
            Expr e = parseExpression();
            // C# の for は初期化と更新にカンマで式を並べられるが、Lunex では 1 つだけ
            if (at(",")) fail(DiagCode.UNSUPPORTED_COMMA);
            init = fin(new ExprStmt(from(start), e));
        }
        expect(";");
        Expr test = at(";") ? null : parseExpression();
        expect(";");
        Expr update = at(")") ? null : parseExpression();
        if (at(",")) fail(DiagCode.UNSUPPORTED_COMMA);
        expect(")");
        Stmt body = withContext(ctx.loop(), this::parseEmbedded);
        return fin(new For(from(kw.start()), init, test, update, body));
    }

    private Stmt parseForEach() {
        Token kw = next();
        expect("(");
        TypeNode type = null;
        Ident name = null;
        TupleExpr target = null;
        if (at("var") && peek(1).is("(")) {
            target = parseVarTuple();
        } else if (at("(") && !isDeclarationStart()) {
            // foreach ((int k, var v) in …)
            Expr e = parsePrimary();
            if (!(e instanceof TupleExpr tuple) || e.parenthesized) {
                report(DiagCode.DECONSTRUCTION_PLACE, e.span());
                throw new ParseError();
            }
            target = tuple;
        } else {
            type = eat("var") ? null : parseType();
            name = parseBindingName();
        }
        expect("in");
        Expr iterable = parseExpression();
        expect(")");
        Stmt body = withContext(ctx.loop(), this::parseEmbedded);
        return fin(new ForEach(from(kw.start()), type, name, target, iterable, body));
    }

    /** {@code var (a, b) = 値}（{@code var} の位置から。PC-6e）。 */
    private Expr parseDeconstruction() {
        int start = cur().start();
        TupleExpr target = parseVarTuple();
        expect("=");
        Expr value = parseAssignment();
        return fin(new Assign(from(start), "=", target, value));
    }

    /** {@code var (a, (b, _))}。 */
    private TupleExpr parseVarTuple() {
        int start = next().start();
        return parseNames(start, TupleExpr.Form.VAR);
    }

    /** {@code var} の後の名前の並び {@code (a, (b, _))}。 */
    private TupleExpr parseNames(int start, TupleExpr.Form form) {
        enter();
        try {
            expect("(");
            List<Expr> elements = new ArrayList<>();
            do {
                if (at("(")) {
                    elements.add(parseNames(cur().start(), TupleExpr.Form.INNER));
                } else {
                    Ident name = parseBindingName();
                    elements.add(fin(new DeclExpr(name.span(), null, name, true)));
                }
            } while (eat(","));
            if (elements.size() < 2) fail(DiagCode.EXPECTED, "','", cur().display());
            expect(")");
            return fin(new TupleExpr(from(start), form, elements));
        } finally {
            exit();
        }
    }

    /** {@code try { … } catch (型 名前) when (条件) { … } finally { … }}（PC-6g）。 */
    private Stmt parseTry() {
        Token kw = next();
        Block body = parseBlock();
        List<CatchClause> catches = new ArrayList<>();
        while (at("catch")) {
            Token c = next();
            TypeNode type = null;
            Ident name = null;
            Expr guard = null;
            if (eat("(")) {
                type = parseType();
                if (!at(")")) name = parseBindingName();
                expect(")");
            }
            if (cur().isIdent("when")) {
                next();
                expect("(");
                guard = withContext(ctx.catchFilter(), this::parseExpression);
                expect(")");
            }
            Block handler = withContext(ctx.catchBody(), this::parseBlock);
            catches.add(fin(new CatchClause(from(c.start()), type, name, guard, handler)));
        }
        Block last = eat("finally") ? withContext(ctx.finallyBody(), this::parseBlock) : null;
        if (catches.isEmpty() && last == null) report(DiagCode.TRY_WITHOUT_CATCH, kw);
        return fin(new Try(from(kw.start()), body, catches, last));
    }

    /**
     * {@code throw} を書ける所（{@code ??} の右・{@code ?:} の枝・{@code =>} の後。PC-6g）の式。C# と同じく、投げる値は {@code ??} までの強さ。
     */
    private Expr parseOrThrow(java.util.function.Supplier<Expr> normal) {
        if (!at("throw")) return normal.get();
        enter();
        try {
            int start = next().start();
            Expr value = parseNullish();
            return fin(new ThrowExpr(from(start), value));
        } finally {
            exit();
        }
    }

    private Stmt parseSwitch() {
        Token kw = next();
        expect("(");
        Expr disc = parseExpression();
        expect(")");
        expect("{");
        List<SwitchCase> cases = new ArrayList<>();
        boolean sawDefault = false;
        Context saved = ctx;
        ctx = ctx.breakable();
        try {
            while (!at("}")) {
                Token c = cur();
                Pattern pattern = null;
                Expr guard = null;
                if (eat("case")) {
                    // case パターン when 条件:（PC-6b。case 1: は定数のパターン）
                    pattern = parsePattern();
                    if (cur().isIdent("when")) {
                        next();
                        guard = parseGuard();
                    }
                } else if (eat("default")) {
                    if (sawDefault) report(DiagCode.DUPLICATE_DEFAULT, c);
                    sawDefault = true;
                } else {
                    fail(DiagCode.EXPECTED, "'case' or 'default'", c.display());
                }
                expect(":");
                List<Stmt> body = new ArrayList<>();
                while (!at("case") && !at("default") && !at("}")) {
                    if (cur().kind() == Token.Kind.EOF) fail(DiagCode.EXPECTED, "'}'", cur().display());
                    body.add(parseStatement());
                }
                cases.add(fin(new SwitchCase(from(c.start()), pattern, guard, body)));
            }
        } finally {
            ctx = saved;
        }
        expect("}");
        return fin(new Switch(from(kw.start()), disc, cases));
    }

    // ==================================================================
    // 式
    // ==================================================================

    /** 次に読む式の後ろに {@code ..} が続いてよい（{@code [ ]} の中の範囲の端。PC-6h）。 */
    private boolean rangeAllowed;

    private Expr parseExpression() {
        return parseAssignment();
    }

    private Expr parseAssignment() {
        boolean allowed = rangeAllowed;
        rangeAllowed = false;
        Expr e = parseAssignmentInner();
        if (!allowed && at("..")) throw fail(DiagCode.INDEX_RANGE_PLACE, "..");
        return e;
    }

    private Expr parseAssignmentInner() {
        enter();
        try {
            Expr lambda = tryLambda();
            if (lambda != null) return lambda;
            int start = cur().start();
            Expr left = parseConditional();
            Token op = cur();
            if (op.kind() == Token.Kind.PUNCT) {
                switch (op.text()) {
                    case "=", "+=", "-=", "*=", "/=", "%=", "<<=", ">>=", "&=", "|=", "^=", "??=" -> {
                        boolean deconstruction = left instanceof TupleExpr && !left.parenthesized && op.is("=");
                        if (!deconstruction && !isSimpleTarget(left)) {
                            report(DiagCode.INVALID_ASSIGNMENT_TARGET, left.span());
                        }
                        next();
                        Expr right = parseAssignment();
                        return fin(new Assign(from(start), op.text(), left, right));
                    }
                    case ">>>=" -> throw fail(DiagCode.UNSUPPORTED_OPERATOR, op.text());
                    default -> {
                    }
                }
            }
            return left;
        } finally {
            exit();
        }
    }

    private static boolean isSimpleTarget(Expr e) {
        return !e.parenthesized && (e instanceof Ident || (e instanceof Member m && !m.optional && !isOptionalChain(m.object))
                || (e instanceof Index i && !i.optional && !isOptionalChain(i.object)));
    }

    /** 括弧で閉じていない {@code ?.} の鎖か。 */
    static boolean isOptionalChain(Expr e) {
        return !e.parenthesized && containsOptionalLink(e);
    }

    /** {@code e} 自身の括弧は見ずに、{@code ?.} の鎖か（{@code (a?.b).c} の括弧を残す判定に使う）。 */
    static boolean containsOptionalLink(Expr e) {
        boolean first = true;
        while (first || !e.parenthesized) {
            first = false;
            switch (e) {
                case Member m -> {
                    if (m.optional) return true;
                    e = m.object;
                }
                case Index i -> {
                    if (i.optional) return true;
                    e = i.object;
                }
                case Call c -> {
                    if (c.optional) return true;
                    e = c.callee;
                }
                case NotNull n -> e = n.operand; // a?.B!.C の ! は鎖を切らない（C# と同じ）
                default -> {
                    return false;
                }
            }
        }
        return false;
    }

    private Expr parseConditional() {
        int start = cur().start();
        Expr test = parseNullish();
        if (!at("?")) return test;
        next();
        Expr then = parseOrThrow(this::parseAssignment);
        // $"{a ? b : c}" の : は書式の始まり（C# と同じく、?: は括弧で囲む）
        if (cur().kind() == Token.Kind.INTERP_FORMAT) {
            Token format = next();
            report(DiagCode.INTERPOLATION_CONDITIONAL, from(start));
            return fin(new Conditional(from(start), test, then, fin(new ErrorExpr(format.span()))));
        }
        expect(":");
        Expr otherwise = parseOrThrow(this::parseAssignment);
        return fin(new Conditional(from(start), test, then, otherwise));
    }

    /** {@code ??} は右結合（C# と同じ）。 */
    private Expr parseNullish() {
        int start = cur().start();
        Expr left = parseBinary(1);
        if (!at("??")) return left;
        Token op = next();
        Expr right = parseOrThrow(this::parseNullish);
        return fin(new Binary(from(start), "??", left, right));
    }

    /** 二項演算子の優先順位（大きいほど強い）。{@code ??} は {@link #parseNullish} で扱う。 */
    private static int binaryPrecedence(Token t) {
        if (t.kind() == Token.Kind.KEYWORD) return t.is("is") || t.is("as") ? 8 : 0;
        if (t.kind() != Token.Kind.PUNCT) return 0;
        return switch (t.text()) {
            case "||" -> 2;
            case "&&" -> 3;
            case "|" -> 4;
            case "^" -> 5;
            case "&" -> 6;
            case "==", "!=" -> 7;
            case "<", ">", "<=", ">=" -> 8;
            case "<<", ">>", ">>>" -> 9;
            case "+", "-" -> 10;
            case "*", "/", "%" -> 11;
            default -> 0;
        };
    }

    private Expr parseBinary(int minPrec) {
        int start = cur().start();
        Expr left = parseSwitchOperand();
        while (true) {
            Token op = cur();
            int prec = binaryPrecedence(op);
            if (prec == 0 || prec < minPrec) return left;
            String text = op.text();
            switch (text) {
                case "as", ">>>" -> throw fail(DiagCode.UNSUPPORTED_OPERATOR, text);
                case "is" -> {
                    // x is パターン（PC-6b。関係演算子と同じ強さで左から）
                    next();
                    Pattern pattern = parsePattern();
                    left = fin(new IsPattern(from(start), left, pattern));
                    continue;
                }
                default -> {
                }
            }
            next();
            Expr right = parseBinary(prec + 1);
            left = fin(new Binary(from(start), text, left, right));
        }
    }

    /** 単項の式と、それに続く {@code switch { … }}・{@code with { … }}（C# と同じく {@code *} より強く、単項演算より弱い。PC-6b・PC-6d）。 */
    private Expr parseSwitchOperand() {
        int start = cur().start();
        Expr e = parseUnary();
        while (true) {
            if (cur().isIdent("with") && peek(1).is("{")) {
                e = parseWith(start, e);
                continue;
            }
            if (!at("switch") || !peek(1).is("{")) return e;
            enter();
            try {
                next();
                int openIdx = pos;
                expect("{");
                List<SwitchArm> arms = new ArrayList<>();
                while (!at("}")) {
                    int armStart = cur().start();
                    Pattern pattern = parsePattern();
                    Expr guard = null;
                    if (cur().isIdent("when")) {
                        next();
                        guard = parseGuard();
                    }
                    expect("=>");
                    Expr value = parseOrThrow(this::parseExpression);
                    arms.add(fin(new SwitchArm(from(armStart), pattern, guard, value)));
                    if (!eat(",")) break;
                }
                expect("}");
                e = fin(new SwitchExpr(from(start), e, arms, multilineAfter(openIdx)));
            } finally {
                exit();
            }
        }
    }

    /** {@code e with { 項目 = 値, … }}（PC-6d）。最後の項目の後のカンマは C# と同じく書いてよい（書式化で消す）。 */
    private Expr parseWith(int start, Expr operand) {
        enter();
        try {
            next();
            int openIdx = pos;
            expect("{");
            List<WithInit> inits = new ArrayList<>();
            while (!at("}")) {
                int is = cur().start();
                Ident name = parseBindingName();
                Expr value;
                if (eat("=")) {
                    value = parseAssignment();
                } else {
                    // 入力の途中（w with { X| }）でも項目の名前を木に残す（補完で項目を出す）
                    report(DiagCode.EXPECTED, cur(), "'='", cur().display());
                    value = fin(new ErrorExpr(new Span(prevEnd, prevEnd)));
                }
                inits.add(fin(new WithInit(from(is), name, value)));
                if (!eat(",")) break;
            }
            expect("}");
            return fin(new WithExpr(from(start), operand, inits, multilineAfter(openIdx)));
        } finally {
            exit();
        }
    }

    /** {@code when} の条件（{@code when x => …} をラムダと読まない）。 */
    private Expr parseGuard() {
        return parseConditional();
    }

    // ------------------------------------------------------------------
    // パターン（PC-6b）
    // ------------------------------------------------------------------

    /** パターン: {@code or} → {@code and} → {@code not} → 基本の順に弱い（C# と同じ）。 */
    private Pattern parsePattern() {
        enter();
        try {
            int start = cur().start();
            Pattern left = parseAndPattern();
            while (cur().isIdent("or")) {
                next();
                Pattern right = parseAndPattern();
                left = fin(new BinaryPattern(from(start), "or", left, right));
            }
            return left;
        } finally {
            exit();
        }
    }

    private Pattern parseAndPattern() {
        int start = cur().start();
        Pattern left = parseNotPattern();
        while (cur().isIdent("and")) {
            next();
            Pattern right = parseNotPattern();
            left = fin(new BinaryPattern(from(start), "and", left, right));
        }
        return left;
    }

    private Pattern parseNotPattern() {
        enter();
        try {
            if (cur().isIdent("not")) {
                int start = next().start();
                Pattern operand = parseNotPattern();
                return fin(new NotPattern(from(start), operand));
            }
            return parsePrimaryPattern();
        } finally {
            exit();
        }
    }

    private Pattern parsePrimaryPattern() {
        Token t = cur();
        int start = t.start();
        if (t.is("(")) {
            next();
            Pattern inner = parsePattern();
            if (at(",")) fail(DiagCode.UNSUPPORTED_PATTERN, "(…, …)");
            expect(")");
            inner.parenthesized = true;
            inner.setSpan(from(start));
            return inner;
        }
        if (t.is("<") || t.is("<=") || t.is(">") || t.is(">=")) {
            next();
            Expr value = parseBinary(9);
            return fin(new RelationalPattern(from(start), t.text(), value));
        }
        if (t.is("{")) fail(DiagCode.UNSUPPORTED_PATTERN, "{ … }");
        if (t.is("[")) fail(DiagCode.UNSUPPORTED_PATTERN, "[ … ]");
        if (t.is("var")) fail(DiagCode.UNSUPPORTED_PATTERN, "var");
        if (t.isIdent("_") && !peek(1).is(".") && !peek(1).is("(") && !peek(1).is("[")) {
            next();
            return fin(new DiscardPattern(t.span()));
        }
        // 型（int・Mob m・List<int> xs）。名前 1 つで変数がなければ定数のパターンにする（型かは検査器が決める）
        boolean typeStart = isTypeKeyword(t) && !isTypeStatic(t);
        int after = -1;
        if (typeStart || isIdent(t)) after = scanPatternType(pos);
        if (after > 0) {
            Token follow = tokenAt(after);
            boolean designation = isIdent(follow) && !follow.isIdent("and") && !follow.isIdent("or") && !follow.isIdent("when");
            boolean complex = after > (typeStart ? pos + 1 : scanQualifiedName(pos)); // List<int>・int[]。State.Idle は定数か型かを検査器が決める
            if (typeStart || designation || complex) {
                TypeNode type = parsePatternType();
                Ident name = null;
                if (designation) name = parseBindingName();
                return fin(new TypePattern(from(start), type, name));
            }
        }
        Expr value = parseBinary(9);
        return fin(new ConstantPattern(from(start), value));
    }

    /** パターンの型を読める字句の並びの次の位置（{@code ?} は含めない。C# でもパターンに null になりうる型は書けない）。 */
    private int scanPatternType(int i) {
        int end = scanType(i);
        if (end < 0) return -1;
        // scanType は末尾の ? も読むので、? の手前で止める
        int j = i;
        Token t = tokenAt(j);
        j = isIdent(t) ? scanQualifiedName(j) : j + 1;
        if (tokenAt(j).is("<") && !isTypeKeyword(t)) {
            int depth = 0;
            while (j < end) {
                Token a = tokenAt(j);
                if (a.is("<")) depth++;
                else if (a.is(">")) depth--;
                else if (a.is(">>")) depth -= 2;
                j++;
                if (depth <= 0) break;
            }
        }
        while (j < end && tokenAt(j).is("[")) j += 2;
        return j;
    }

    /** パターンの型（{@link #parseType} と同じだが末尾の {@code ?} を読まない）。 */
    private TypeNode parsePatternType() {
        enter();
        try {
            int start = cur().start();
            TypeNode t = parseTypePrimary();
            while (at("[") && peek(1).is("]")) {
                next();
                next();
                t = fin(new ArrayType(from(start), t));
            }
            return t;
        } finally {
            exit();
        }
    }

    private Expr parseUnary() {
        enter();
        try {
            Token t = cur();
            int start = t.start();
            if (t.kind() == Token.Kind.PUNCT) {
                switch (t.text()) {
                    case "!", "-", "+", "~" -> {
                        next();
                        Expr operand = parseUnary();
                        return fin(new Unary(from(start), t.text(), operand));
                    }
                    case "++", "--" -> {
                        next();
                        Expr target = parseUnary();
                        if (!isSimpleTarget(target)) report(DiagCode.INVALID_ASSIGNMENT_TARGET, target.span());
                        return fin(new Update(from(start), t.text(), true, target));
                    }
                    case "(" -> {
                        // (int)x・(double)x。(State)1 のような名前の型は C# と同じく、閉じ括弧の次が ~ ! ( 名前 リテラル
                        // キーワード（as・is 以外）のときだけ型変換（(a)-1 は引き算。PC-6a）
                        int close = isIdent(peek(1)) ? scanQualifiedName(pos + 1) : pos + 2; // (Storage.Kind)1 も同じ（PC-7）
                        if ((isTypeKeyword(peek(1)) || isIdent(peek(1)) && castFollows(tokenAt(close + 1))) && tokenAt(close).is(")")) {
                            next();
                            TypeNode type = parseType();
                            expect(")");
                            Expr operand = parseUnary();
                            return fin(new Cast(from(start), type, operand));
                        }
                    }
                    default -> {
                    }
                }
            } else if (t.kind() == Token.Kind.KEYWORD) {
                switch (t.text()) {
                    case "await" -> {
                        next();
                        if (!ctx.async) report(DiagCode.AWAIT_OUTSIDE_ASYNC, t);
                        else if (ctx.filter) report(DiagCode.AWAIT_IN_FILTER, t);
                        Expr operand = parseUnary();
                        return fin(new Await(from(start), operand));
                    }
                    case "typeof", "sizeof", "checked", "unchecked" -> throw fail(DiagCode.UNSUPPORTED_OPERATOR, t.text());
                    default -> {
                    }
                }
            }
            return parsePostfix();
        } finally {
            exit();
        }
    }

    private Expr parsePostfix() {
        int start = cur().start();
        Expr e = parseCallMember();
        if (at("++") || at("--")) {
            Token op = next();
            if (!isSimpleTarget(e)) report(DiagCode.INVALID_ASSIGNMENT_TARGET, e.span());
            return fin(new Update(from(start), op.text(), false, e));
        }
        return e;
    }

    private Expr parseCallMember() {
        int start = cur().start();
        Expr e = at("new") ? parseNew() : parsePrimary();
        while (true) {
            Token t = cur();
            if (t.is(".")) {
                next();
                Ident name = parsePropertyName();
                e = fin(new Member(from(start), e, name, false));
            } else if (t.is("?.")) {
                next();
                if (at("(") || at("[")) fail(DiagCode.EXPECTED, "property name", cur().display());
                Ident name = parsePropertyName();
                e = fin(new Member(from(start), e, name, true));
            } else if (t.is("?") && peek(1).is("[") && peek(1).start() == t.end()) {
                // a?[i]（? と [ の間に空白がないときだけ。三項演算子は a ? [1] : b と書く）
                next();
                next();
                Expr idx = parseIndex();
                expect("]");
                e = fin(new Index(from(start), e, idx, true));
            } else if (t.is("[")) {
                next();
                Expr idx = parseIndex();
                expect("]");
                e = fin(new Index(from(start), e, idx, false));
            } else if (t.is("!")) {
                next();
                if (e instanceof NotNull && !e.parenthesized) report(DiagCode.SUPPRESSED_TWICE, t);
                e = fin(new NotNull(from(start), e));
            } else if (t.is("(")) {
                int openIdx = pos;
                List<Expr> args = parseArguments();
                e = fin(new Call(from(start), e, args, false, multilineAfter(openIdx)));
            } else {
                return e;
            }
        }
    }

    /** 添字: 式・{@code ^1}・{@code 1..3}（PC-6h）。 */
    private Expr parseIndex() {
        int start = cur().start();
        Expr first = at("..") ? null : parseIndexEnd();
        if (!at("..")) return first;
        if (first != null) checkRangeEnd(first);
        next();
        Expr last = at("]") ? null : parseIndexEnd();
        if (last != null) checkRangeEnd(last);
        return fin(new RangeExpr(from(start), first, last));
    }

    private Expr parseIndexEnd() {
        rangeAllowed = true;
        if (!at("^")) return parseExpression();
        int start = next().start();
        Expr operand = parseExpression();
        checkRangeEnd(operand);
        return fin(new FromEnd(from(start), operand));
    }

    /** C# の {@code ^} と {@code ..} は {@code +} より強い（{@code xs[1..n + 1]} は {@code (1..n) + 1} で誤り）。弱い式は括弧で囲む。 */
    private void checkRangeEnd(Expr e) {
        if (!e.parenthesized && (e instanceof Binary || e instanceof Conditional || e instanceof Assign || e instanceof Lambda
                || e instanceof IsPattern || e instanceof SwitchExpr || e instanceof WithExpr)) {
            report(DiagCode.RANGE_NEEDS_PARENTHESES, e.span());
        }
    }

    /** {@code nameof(x)}（{@code nameof} の位置から。PC-6h）。 */
    private Expr parseNameOf() {
        int start = next().start();
        expect("(");
        Expr target = parseExpression();
        Expr e = target;
        while (e instanceof Member m && !m.optional && !e.parenthesized) e = m.object;
        if (!(e instanceof Ident) || e.parenthesized) report(DiagCode.NAMEOF_OPERAND, target.span());
        expect(")");
        return fin(new NameOf(from(start), target));
    }

    /** 開き括弧の次の字句が改行の後にあるか（1 項目 1 行で書かれていたか）。 */
    private boolean multilineAfter(int openIndex) {
        if (openIndex + 1 >= tokens.size()) return false;
        Token first = tokens.get(openIndex + 1);
        return first.newlineBefore() && !first.is(")") && !first.is("]") && !first.is("}");
    }

    private Ident parsePropertyName() {
        Token t = cur();
        if (!t.isIdentifierName()) fail(DiagCode.EXPECTED, "property name", t.display());
        next();
        return fin(new Ident(t.span(), t.text()));
    }

    /** 引数の並び。{@code 名前: 値} は名前付き引数（PC-3。位置と組み合わせの規則は検査器が確かめる）。 */
    private List<Expr> parseArguments() {
        expect("(");
        List<Expr> args = new ArrayList<>();
        while (!at(")")) {
            if (isIdent(cur()) && peek(1).is(":")) {
                Token nameTok = next();
                next();
                Ident name = fin(new Ident(nameTok.span(), nameTok.text()));
                Expr value = parseArgument();
                args.add(fin(new NamedArg(from(nameTok.start()), name, value)));
            } else {
                args.add(parseArgument());
            }
            if (!eat(",")) break;
        }
        expect(")");
        return args;
    }

    /** 引数 1 つの値: 式か、{@code out var n}・{@code out int n}・{@code out n}・{@code out _}（PC-6f）。 */
    private Expr parseArgument() {
        if (!at("out")) return parseAssignment();
        int start = next().start();
        int declStart = cur().start();
        Expr target;
        if (eat("var")) {
            Ident name = parseBindingName();
            target = fin(new DeclExpr(from(declStart), null, name, false));
        } else if (isTypeKeyword(cur()) && !isTypeStatic(cur()) || (isIdent(cur()) || at("(")) && isDeclarationStart()) {
            TypeNode type = parseType();
            Ident name = parseBindingName();
            target = fin(new DeclExpr(from(declStart), type, name, false));
        } else {
            target = parseAssignment();
        }
        return fin(new OutArg(from(start), target));
    }

    private Expr parseNew() {
        Token kw = next();
        if (at("(")) {
            // new()（型は代入先から決める）
            List<Expr> args = parseArguments();
            return fin(new New(from(kw.start()), null, List.of(), args));
        }
        if (isTypeKeyword(cur()) || at("[")) fail(DiagCode.UNSUPPORTED_ARRAY_CREATION);
        if (!isIdent(cur())) fail(DiagCode.EXPECTED, "type name", cur().display());
        int nameStart = cur().start();
        String name = parseQualifiedName();
        Ident callee = fin(new Ident(from(nameStart), name));
        List<TypeNode> typeArgs = new ArrayList<>();
        if (eat("<")) {
            do {
                typeArgs.add(parseType());
            } while (eat(","));
            expectCloseAngle();
        }
        if (at("[")) fail(DiagCode.UNSUPPORTED_ARRAY_CREATION);
        if (at("{")) fail(DiagCode.UNSUPPORTED_KEYWORD, "object initializer { … }");
        List<Expr> args = parseArguments();
        return fin(new New(from(kw.start()), callee, typeArgs, args));
    }

    private Expr parsePrimary() {
        Token t = cur();
        int start = t.start();
        switch (t.kind()) {
            case IDENT -> {
                if (t.isIdent("nameof") && peek(1).is("(")) return parseNameOf();
                next();
                return fin(new Ident(t.span(), t.text()));
            }
            case NUMBER -> {
                next();
                if (t.value() instanceof Long l) return fin(new NumberLit(t.span(), t.text(), true, l, l));
                return fin(new NumberLit(t.span(), t.text(), false, 0, (Double) t.value()));
            }
            case STRING -> {
                next();
                boolean plain = t.text().charAt(0) != '@' && !t.text().startsWith("\"\"\"");
                return fin(new StringLit(t.span(), (String) t.value(), plain ? null : Lexer.lf(t.text())));
            }
            case CHAR -> {
                next();
                return fin(t.value() == null ? new ErrorExpr(t.span()) : new CharLit(t.span(), (Character) t.value()));
            }
            case INTERP_FULL, INTERP_HEAD -> {
                return parseInterpolated();
            }
            case KEYWORD -> {
                switch (t.text()) {
                    case "true", "false" -> {
                        next();
                        return fin(new BoolLit(t.span(), t.is("true")));
                    }
                    case "null" -> {
                        next();
                        return fin(new NullLit(t.span()));
                    }
                    case "string", "int", "double", "char" -> {
                        // string.Join(…)・int.Parse(…) など（C# の string は System.String、int は System.Int32。PC-2・PC-6f）
                        if (!peek(1).is(".")) throw fail(DiagCode.EXPECTED, "expression", t.display());
                        next();
                        return fin(new Ident(t.span(), t.text()));
                    }
                    case "default" -> {
                        next();
                        TypeNode type = null;
                        if (eat("(")) {
                            type = parseType();
                            expect(")");
                        }
                        return fin(new DefaultExpr(from(start), type));
                    }
                    case "this" -> {
                        next();
                        // クラスのメンバーの this.x は 1 つの名前として読む（this.f(…)・this.x.y も先頭はこの名前）
                        if (!inRecord && at(".") && isIdent(peek(1))) {
                            next();
                            Token name = next();
                            return fin(new Ident(from(t.start()), name.text(), true));
                        }
                        return fin(new ThisExpr(t.span()));
                    }
                    case "base" -> throw fail(DiagCode.UNSUPPORTED_BASE);
                    case "var" -> {
                        if (peek(1).is("(")) throw fail(DiagCode.DECONSTRUCTION_PLACE);
                        throw fail(DiagCode.EXPECTED, "expression", t.display());
                    }
                    case "class", "struct", "interface", "enum", "record" -> throw fail(DiagCode.UNSUPPORTED_CLASS, t.text());
                    case "typeof", "sizeof", "checked", "unchecked" -> throw fail(DiagCode.UNSUPPORTED_OPERATOR, t.text());
                    case "throw" -> throw fail(DiagCode.THROW_PLACE);
                    default -> throw fail(DiagCode.EXPECTED, "expression", t.display());
                }
            }
            case PUNCT -> {
                switch (t.text()) {
                    case "(" -> {
                        next();
                        Expr e = parseTupleElement(true);
                        if (at(",") || e instanceof NamedArg || e instanceof DeclExpr) return parseTupleRest(start, e);
                        expect(")");
                        e.parenthesized = true;
                        e.setSpan(from(start)); // 括弧を含めた範囲（括弧の外のコメントと区別する）
                        return e;
                    }
                    case "[" -> {
                        return parseArray();
                    }
                    case "{" -> {
                        // 式の位置の { … } は C# と同じく式の誤り。括弧の終わりまで読み飛ばし、続きの名前を誤りにしない
                        report(DiagCode.EXPECTED, t, "expression", t.display());
                        int depth = 0;
                        do {
                            if (at("{")) depth++;
                            else if (at("}")) depth--;
                            next();
                        } while (depth > 0 && cur().kind() != Token.Kind.EOF);
                        return fin(new ErrorExpr(from(t.span().start())));
                    }
                    case "^", ".." -> throw fail(DiagCode.INDEX_RANGE_PLACE, t.text());
                    default -> throw fail(DiagCode.EXPECTED, "expression", t.display());
                }
            }
            default -> throw fail(DiagCode.EXPECTED, "expression", t.display());
        }
    }

    /** タプルの 2 つ目からの要素と閉じ括弧（PC-6e）。要素は 2 つ以上。 */
    private Expr parseTupleRest(int start, Expr first) {
        List<Expr> elements = new ArrayList<>();
        elements.add(first);
        if (!at(",")) fail(DiagCode.EXPECTED, "','", cur().display());
        while (eat(",")) elements.add(parseTupleElement(false));
        expect(")");
        return fin(new TupleExpr(from(start), TupleExpr.Form.PLAIN, elements));
    }

    /** 括弧の中の要素: 式・{@code 名前: 式}・分解で宣言する変数（{@code int a}・{@code var a}・{@code var (a, b)}）。 */
    private Expr parseTupleElement(boolean first) {
        int start = cur().start();
        if (isIdent(cur()) && peek(1).is(":")) {
            Token nameTok = next();
            next();
            Ident name = fin(new Ident(nameTok.span(), nameTok.text()));
            Expr value = parseAssignment();
            return fin(new NamedArg(from(start), name, value));
        }
        if (at("var")) {
            if (peek(1).is("(")) return parseVarTuple();
            next();
            Ident name = parseBindingName();
            return fin(new DeclExpr(from(start), null, name, false));
        }
        int after = scanType(pos);
        // C# と同じ見分け方: 最初の要素は後に , が続くときだけ宣言（(a < b, c > d) は 2 つの比較）
        if (after > 0 && isIdent(tokenAt(after)) && (tokenAt(after + 1).is(",") || !first && tokenAt(after + 1).is(")"))) {
            TypeNode type = parseType();
            Ident name = parseBindingName();
            return fin(new DeclExpr(from(start), type, name, false));
        }
        return parseExpression();
    }

    private Expr parseInterpolated() {
        Token first = next();
        int start = first.start();
        List<String> raws = new ArrayList<>();
        List<String> cooked = new ArrayList<>();
        List<Expr> exprs = new ArrayList<>();
        List<InterpolatedString.HoleFormat> formats = new ArrayList<>();
        raws.add(interpolationRaw(first));
        cooked.add((String) first.value());
        if (first.kind() == Token.Kind.INTERP_HEAD) {
            while (true) {
                exprs.add(parseExpression());
                Expr width = eat(",") ? parseExpression() : null;
                Token format = cur().kind() == Token.Kind.INTERP_FORMAT ? next() : null;
                formats.add(width == null && format == null ? null : new InterpolatedString.HoleFormat(width,
                        format == null ? null : (String) format.value(), format == null ? null : format.span()));
                Token part = cur();
                if (part.kind() != Token.Kind.INTERP_MIDDLE && part.kind() != Token.Kind.INTERP_TAIL) {
                    fail(DiagCode.EXPECTED, "'}'", part.display());
                }
                next();
                raws.add(interpolationRaw(part));
                cooked.add((String) part.value());
                if (part.kind() == Token.Kind.INTERP_TAIL) break;
            }
        }
        return fin(new InterpolatedString(from(start), raws, cooked, exprs, formats));
    }

    /** 補間文字列の字句から区切り（{@code $"}・{@code {}・{@code }}・{@code "}）を除いた原文。 */
    private static String interpolationRaw(Token t) {
        String s = t.text();
        int b = t.kind() == Token.Kind.INTERP_FULL || t.kind() == Token.Kind.INTERP_HEAD ? 2 : 1;
        int e = s.length();
        if (t.kind() == Token.Kind.INTERP_HEAD || t.kind() == Token.Kind.INTERP_MIDDLE) e -= 1;
        else if (s.length() > b && s.endsWith("\"")) e -= 1;
        return s.substring(Math.min(b, e), Math.max(Math.min(b, e), e));
    }

    private Expr parseArray() {
        int openIdx = pos;
        Token open = next();
        List<Expr> elements = new ArrayList<>();
        while (!at("]")) {
            if (at("..")) fail(DiagCode.UNSUPPORTED_SPREAD); // C# 12 の展開 [..xs]
            elements.add(parseAssignment());
            if (!eat(",")) break;
        }
        expect("]");
        return fin(new ArrayLit(from(open.start()), elements, multilineAfter(openIdx)));
    }

    // ------------------------------------------------------------------
    // ラムダ
    // ------------------------------------------------------------------

    /** 現在位置がラムダなら読んで返す。違えば位置を動かさずに null。 */
    private Expr tryLambda() {
        Token t = cur();
        int start = t.start();
        int offset = 0;
        boolean async = false;
        if (t.is("async")) {
            async = true;
            offset = 1;
        }
        Token head = peek(offset);
        if (isIdent(head) && peek(offset + 1).is("=>")) {
            if (async) next();
            Token nameTok = next();
            Ident name = fin(new Ident(nameTok.span(), nameTok.text()));
            Param p = fin(new Param(nameTok.span(), null, name, null));
            next(); // =>
            return finishLambda(start, List.of(p), async);
        }
        if (head.is("(")) {
            int close = matchingParen(pos + offset);
            if (close > 0 && tokenAt(close + 1).is("=>")) {
                if (async) next();
                List<Param> params = parseLambdaParams();
                next(); // =>
                return finishLambda(start, params, async);
            }
        }
        if (async) fail(DiagCode.EXPECTED, "lambda", peek(1).display());
        return null;
    }

    /** {@code (a, b)} か {@code (int a, Entity b)}。 */
    private List<Param> parseLambdaParams() {
        expect("(");
        List<Param> params = new ArrayList<>();
        Boolean typed = null;
        while (!at(")")) {
            int ps = cur().start();
            TypeNode type = null;
            if (at("var")) fail(DiagCode.EXPECTED, "type or name", cur().display());
            if (!(isIdent(cur()) && (peek(1).is(",") || peek(1).is(")")))) type = parseType();
            Ident name = parseBindingName();
            if (at("=")) fail(DiagCode.UNSUPPORTED_KEYWORD, "default value in lambda");
            Param p = fin(new Param(from(ps), type, name, null));
            if (typed != null && typed != (type != null)) report(DiagCode.MIXED_LAMBDA_PARAMETERS, p.span());
            if (typed == null) typed = type != null;
            checkParam(params, p, false);
            params.add(p);
            if (!eat(",")) break;
        }
        expect(")");
        return params;
    }

    private Expr finishLambda(int start, List<Param> params, boolean async) {
        Context fnCtx = new Context(true, async, 0, 0, false);
        Node body = at("{") ? withContext(fnCtx, this::parseBlock)
                : withContext(fnCtx, () -> parseOrThrow(this::parseAssignment));
        return fin(new Lambda(from(start), params, body, async));
    }

    /** {@code (} の字句位置から、対応する {@code )} の字句位置。見つからなければ -1。 */
    private int matchingParen(int openIndex) {
        int depth = 0;
        for (int i = openIndex; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.kind() == Token.Kind.EOF) return -1;
            if (t.is("(") || t.is("[") || t.is("{") || t.kind() == Token.Kind.INTERP_HEAD) depth++;
            else if (t.is(")") || t.is("]") || t.is("}") || t.kind() == Token.Kind.INTERP_TAIL) {
                depth--;
                if (depth == 0) return t.is(")") ? i : -1;
                if (depth < 0) return -1;
            }
        }
        return -1;
    }

    // ==================================================================
    // 型
    // ==================================================================

    /** {@code int}・{@code Entity?}・{@code int[]}・{@code Map<string, Entity[]>}・{@code Func<Entity, bool>}。 */
    private TypeNode parseType() {
        enter();
        try {
            int start = cur().start();
            TypeNode t = parseTypePrimary();
            while (true) {
                if (at("?")) {
                    next();
                    t = fin(new NullableType(from(start), t));
                } else if (at("[") && peek(1).is("]")) {
                    next();
                    next();
                    t = fin(new ArrayType(from(start), t));
                } else {
                    return t;
                }
            }
        } finally {
            exit();
        }
    }

    private TypeNode parseTypePrimary() {
        Token t = cur();
        int start = t.start();
        if (isTypeKeyword(t)) {
            next();
            return fin(new NamedType(t.span(), t.text(), List.of()));
        }
        if (t.kind() == Token.Kind.KEYWORD) {
            if (UNSUPPORTED_NUMERIC.contains(t.text())) throw fail(DiagCode.UNSUPPORTED_NUMERIC_TYPE, t.text());
            if (t.is("object")) throw fail(DiagCode.UNSUPPORTED_KEYWORD, t.text());
            if (t.is("var")) throw fail(DiagCode.EXPECTED, "type", t.display());
        }
        if (declarationMode) {
            if (t.is("{")) return parseObjectType();
            if (t.kind() == Token.Kind.STRING) {
                next();
                return fin(new LiteralType(t.span(), (String) t.value()));
            }
        }
        if (t.is("(")) {
            // タプル（PC-6e）。ホストの宣言では使わない（台帳の API の型を増やさない）
            if (declarationMode) throw fail(DiagCode.UNSUPPORTED_TYPE_SYNTAX, "tuple ( … )");
            next();
            List<TupleElement> elements = new ArrayList<>();
            do {
                int es = cur().start();
                TypeNode type = parseType();
                Ident name = isIdent(cur()) ? parseBindingName() : null;
                elements.add(fin(new TupleElement(from(es), type, name)));
            } while (eat(","));
            if (elements.size() < 2) fail(DiagCode.EXPECTED, "','", cur().display());
            expect(")");
            return fin(new TupleType(from(start), elements));
        }
        if (isIdent(t)) {
            String name = parseQualifiedName();
            List<TypeNode> args = new ArrayList<>();
            if (at("<")) {
                next();
                do {
                    args.add(parseType());
                } while (eat(","));
                expectCloseAngle();
            }
            if (at(".")) fail(DiagCode.UNSUPPORTED_TYPE_SYNTAX, "qualified name");
            return fin(new NamedType(from(start), name, args));
        }
        throw fail(DiagCode.EXPECTED, "type", t.display());
    }

    /** 宣言の型: {@code [observe] [<U, …>] 型 [(引数, …)]}。 */
    private TypeNode parseDeclarationType() {
        int start = cur().start();
        boolean observe = false;
        if (cur().isIdent("observe")) {
            next();
            observe = true;
        }
        List<TypeParam> typeParams = new ArrayList<>();
        if (at("<")) {
            next();
            do {
                Token n = cur();
                if (!isIdent(n)) fail(DiagCode.EXPECTED, "type parameter", n.display());
                next();
                typeParams.add(fin(new TypeParam(n.span(), n.text())));
            } while (eat(","));
            expectCloseAngle();
        }
        TypeNode t = parseType();
        if (at("(")) {
            next();
            List<TypeMember> params = new ArrayList<>();
            while (!at(")")) {
                params.add(parseDeclarationParam());
                if (!eat(",")) break;
            }
            expect(")");
            t = fin(new FunctionSig(from(start), typeParams, t, params));
        } else if (!typeParams.isEmpty()) {
            fail(DiagCode.EXPECTED, "'('", cur().display());
        }
        return observe ? fin(new ObservedType(from(start), t)) : t;
    }

    /** 宣言の引数: {@code [params] [observe] 型 名前 [= 既定値]}。 */
    private TypeMember parseDeclarationParam() {
        int start = cur().start();
        boolean rest = false;
        if (at("params")) {
            next();
            rest = true;
        }
        boolean observe = false;
        if (cur().isIdent("observe")) {
            next();
            observe = true;
        }
        TypeNode type = parseType();
        if (observe) type = fin(new ObservedType(from(start), type));
        Token n = cur();
        if (!n.isIdentifierName()) fail(DiagCode.EXPECTED, "parameter name", n.display());
        next();
        boolean optional = false;
        if (eat("=")) {
            Token v = cur();
            if (!(v.kind() == Token.Kind.NUMBER || v.kind() == Token.Kind.STRING || v.is("null") || v.is("true") || v.is("false"))) {
                fail(DiagCode.EXPECTED, "default value", v.display());
            }
            next();
            optional = true;
        }
        return fin(new TypeMember(from(start), type, n.text(), optional, rest));
    }

    /** 宣言のオブジェクトの形 {@code { int radius; string? filter; }}。 */
    private TypeNode parseObjectType() {
        Token open = next();
        List<TypeMember> members = new ArrayList<>();
        while (!at("}")) {
            int ms = cur().start();
            TypeNode type = parseType();
            Token n = cur();
            if (!n.isIdentifierName()) fail(DiagCode.EXPECTED, "property name", n.display());
            next();
            members.add(fin(new TypeMember(from(ms), type, n.text(), false, false)));
            if (!eat(";") && !eat(",")) break;
        }
        expect("}");
        return fin(new ObjectType(from(open.start()), members));
    }

    /** 型引数の閉じ {@code >}。{@code >>} などは 1 文字ずつ分けて読む。 */
    private void expectCloseAngle() {
        Token t = cur();
        if (t.is(">")) {
            next();
            return;
        }
        if (t.kind() == Token.Kind.PUNCT && t.text().startsWith(">") && t.text().length() > 1) {
            Span rest = new Span(t.start() + 1, t.end());
            Token remainder = new Token(Token.Kind.PUNCT, t.text().substring(1), null, rest, false);
            tokens.set(pos, remainder);
            prevEnd = t.start() + 1;
            return;
        }
        fail(DiagCode.EXPECTED, "'>'", t.display());
    }
}
