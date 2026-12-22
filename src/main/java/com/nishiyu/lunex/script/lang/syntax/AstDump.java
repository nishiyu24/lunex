package com.nishiyu.lunex.script.lang.syntax;

import com.nishiyu.lunex.script.lang.syntax.Ast.*;

import java.util.List;

/**
 * 構文木を位置なしの S 式で書く。評価順と構造の比較（文字 → 木 → 文字 → 木の一致）と、優先順位の試験に使う。
 * コメントは付け先ごとに {@code #前"…"}・{@code #後"…"}・{@code #中"…"} で記す（中身だけを比べ、行・ブロックの違いは見ない）。
 * 括弧は意味が変わる {@code (a?.b).c}・{@code (a?.b)()} だけを {@code (paren …)} で残す。
 */
public final class AstDump {

    private final StringBuilder sb = new StringBuilder();
    private final boolean comments;

    private AstDump(boolean comments) {
        this.comments = comments;
    }

    public static String dump(Node node) {
        return dump(node, true);
    }

    public static String dump(Node node, boolean withComments) {
        AstDump d = new AstDump(withComments);
        d.node(node);
        return d.sb.toString();
    }

    private void open(String head) {
        sb.append('(').append(head);
    }

    private void close() {
        sb.append(')');
    }

    private void atom(String s) {
        sb.append(' ').append(s);
    }

    private void mods(List<Ast.Mod> mods) {
        for (Ast.Mod m : mods) atom(m.kind().text());
    }

    private void child(Node n) {
        sb.append(' ');
        if (n == null) sb.append('_');
        else node(n);
    }

    private void children(List<? extends Node> list) {
        sb.append(" [");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(' ');
            node(list.get(i));
        }
        sb.append(']');
    }

    private void comments(String mark, List<Comment> list) {
        if (!comments) return;
        for (Comment c : list) sb.append(" #").append(mark).append(Formatter.quote(c.content()));
    }

    private void node(Node n) {
        if (comments && n.hasComments()) sb.append('{');
        comments("前", n.leading());
        if (comments && !n.leading().isEmpty()) sb.append(' ');
        body(n);
        comments("中", n.dangling());
        comments("後", n.trailing());
        if (comments && n.hasComments()) sb.append('}');
    }

    /** {@code a.b} の {@code a}・{@code f()} の {@code f}。括弧で閉じた {@code ?.} の鎖は意味が違うので印を付ける。 */
    private void object(Expr e) {
        if (e.parenthesized && Parser.containsOptionalLink(e)) {
            sb.append(" (paren ");
            node(e);
            sb.append(')');
        } else {
            child(e);
        }
    }

    private void body(Node n) {
        switch (n) {
            case Program p -> {
                open("program");
                children(p.body);
                close();
            }
            case UsingDirective u -> {
                open("using");
                atom(u.name.name);
                close();
            }
            case ClassDecl c -> {
                open("class");
                mods(c.modifiers);
                child(c.name);
                child(c.base);
                children(c.members);
                close();
            }
            case EnumDecl e -> {
                open("enum");
                mods(e.modifiers);
                child(e.name);
                children(e.members);
                close();
            }
            case RecordDecl r -> {
                open("record");
                mods(r.modifiers);
                child(r.name);
                children(r.params);
                if (r.hasBody()) children(r.members);
                close();
            }
            case EnumMember m -> {
                open("member");
                child(m.name);
                child(m.value);
                close();
            }
            case VarDecl v -> {
                open(v.kind.name().toLowerCase(java.util.Locale.ROOT));
                mods(v.modifiers);
                child(v.type);
                children(v.declarators);
                close();
            }
            case Declarator d -> {
                open("decl");
                child(d.name);
                if (d.accessors != null) {
                    sb.append(' ');
                    open("accessors");
                    for (Ast.Accessor a : d.accessors) {
                        mods(a.modifiers());
                        atom(a.set() ? "set" : "get");
                    }
                    close();
                }
                child(d.init);
                close();
            }
            case FunctionDecl f -> {
                open(f.property ? "property" : f.async ? "async-function" : "function");
                if (f.block != null) child(f.block);
                mods(f.modifiers);
                child(f.returnType);
                child(f.name);
                children(f.params);
                child(f.body);
                close();
            }
            case Ast.BlockAttribute b -> {
                open("block");
                child(b.label);
                close();
            }
            case Param p -> {
                open("param");
                child(p.type);
                child(p.name);
                child(p.defaultValue);
                close();
            }
            case Return r -> {
                open("return");
                child(r.value);
                close();
            }
            case If i -> {
                open("if");
                child(i.test);
                child(i.then);
                child(i.otherwise);
                close();
            }
            case Switch s -> {
                open("switch");
                child(s.discriminant);
                children(s.cases);
                close();
            }
            case SwitchCase c -> {
                open(c.pattern == null ? "default" : "case");
                if (c.pattern != null) child(c.pattern);
                if (c.guard != null) {
                    atom("when");
                    child(c.guard);
                }
                children(c.body);
                close();
            }
            case For f -> {
                open("for");
                child(f.init);
                child(f.test);
                child(f.update);
                child(f.body);
                close();
            }
            case ForEach f -> {
                open("foreach");
                child(f.type);
                child(f.target != null ? f.target : f.name);
                child(f.iterable);
                child(f.body);
                close();
            }
            case While w -> {
                open("while");
                child(w.test);
                child(w.body);
                close();
            }
            case DoWhile d -> {
                open("do-while");
                child(d.body);
                child(d.test);
                close();
            }
            case Try t -> {
                open("try");
                child(t.body);
                children(t.catches);
                if (t.finallyBody != null) {
                    open("finally");
                    children(t.finallyBody.body);
                    close();
                }
                close();
            }
            case CatchClause c -> {
                open("catch");
                if (c.type != null) child(c.type);
                if (c.name != null) child(c.name);
                if (c.guard != null) {
                    atom("when");
                    child(c.guard);
                }
                children(c.body.body);
                close();
            }
            case Throw t -> {
                open("throw");
                child(t.value);
                close();
            }
            case ThrowExpr t -> {
                open("throw");
                child(t.value);
                close();
            }
            case Break b -> sb.append("(break)");
            case Continue c -> sb.append("(continue)");
            case Block b -> {
                open("block");
                children(b.body);
                close();
            }
            case ExprStmt e -> {
                open("expr");
                child(e.expr);
                close();
            }
            case Empty e -> sb.append("(empty)");
            case ErrorStmt e -> {
                open("error");
                atom(Formatter.quote(e.text));
                close();
            }
            case Ident id -> sb.append(id.text());
            case Ast.ThisExpr t -> sb.append("this");
            case NumberLit num -> sb.append(num.raw).append(num.integer ? "" : "#d");
            case StringLit s -> sb.append(Formatter.quote(s.value));
            case CharLit c -> sb.append(Formatter.quote(c.value));
            case NotNull nn -> {
                open("x!");
                child(nn.operand);
                close();
            }
            case DefaultExpr d -> {
                open("default");
                child(d.type);
                close();
            }
            case NameOf no -> {
                open("nameof");
                child(no.target);
                close();
            }
            case FromEnd f -> {
                open("^x");
                child(f.operand);
                close();
            }
            case RangeExpr r -> {
                open("range");
                if (r.start == null) atom("_");
                else child(r.start);
                if (r.end == null) atom("_");
                else child(r.end);
                close();
            }
            case BoolLit b -> sb.append(b.value);
            case NullLit x -> sb.append("null");
            case ErrorExpr x -> sb.append("(error-expr)");
            case InterpolatedString t -> {
                open("interp");
                for (int i = 0; i < t.raws.size(); i++) {
                    atom(Formatter.quote(t.raws.get(i)));
                    if (i >= t.exprs.size()) continue;
                    child(t.exprs.get(i));
                    InterpolatedString.HoleFormat h = t.formats.get(i);
                    if (h != null && h.width() != null) {
                        open("width");
                        child(h.width());
                        close();
                    }
                    if (h != null && h.format() != null) atom(":" + Formatter.quote(h.format()));
                }
                close();
            }
            case ArrayLit a -> {
                open("array");
                children(a.elements);
                close();
            }
            case NamedArg na -> {
                open("named");
                child(na.name);
                child(na.value);
                close();
            }
            case OutArg o -> {
                open("out");
                child(o.target);
                close();
            }
            case TupleExpr t -> {
                open(t.form == TupleExpr.Form.VAR ? "var-tuple" : "tuple");
                children(t.elements);
                close();
            }
            case DeclExpr d -> {
                open(d.bare ? "name" : "declare");
                if (!d.bare) child(d.type);
                child(d.name);
                close();
            }
            case Lambda f -> {
                open(f.async ? "async-lambda" : "lambda");
                children(f.params);
                child(f.body);
                close();
            }
            case Cast c -> {
                open("cast");
                child(c.type);
                child(c.operand);
                close();
            }
            case Unary u -> {
                open(u.op);
                child(u.operand);
                close();
            }
            case Update u -> {
                open(u.prefix ? u.op + "x" : "x" + u.op);
                child(u.target);
                close();
            }
            case Binary b -> {
                open(b.op);
                child(b.left);
                child(b.right);
                close();
            }
            case Assign a -> {
                open(a.op);
                child(a.target);
                child(a.value);
                close();
            }
            case Conditional c -> {
                open("?:");
                child(c.test);
                child(c.then);
                child(c.otherwise);
                close();
            }
            case Call c -> {
                open(c.optional ? "call?." : "call");
                object(c.callee);
                children(c.args);
                close();
            }
            case Member m -> {
                open(m.optional ? "?." : ".");
                object(m.object);
                child(m.property);
                close();
            }
            case Index i -> {
                open(i.optional ? "?[]" : "[]");
                object(i.object);
                child(i.index);
                close();
            }
            case New nw -> {
                open("new");
                child(nw.callee);
                children(nw.typeArgs);
                children(nw.args);
                close();
            }
            case Await a -> {
                open("await");
                child(a.operand);
                close();
            }
            case IsPattern p -> {
                open("is");
                child(p.subject);
                child(p.pattern);
                close();
            }
            case SwitchExpr x -> {
                open("switch-expr");
                child(x.subject);
                children(x.arms);
                close();
            }
            case WithExpr w -> {
                open("with");
                child(w.operand);
                children(w.inits);
                close();
            }
            case WithInit i -> {
                open("set");
                child(i.name);
                child(i.value);
                close();
            }
            case SwitchArm a -> {
                open("arm");
                child(a.pattern);
                if (a.guard != null) {
                    atom("when");
                    child(a.guard);
                }
                child(a.value);
                close();
            }
            case ConstantPattern p -> {
                open("const");
                child(p.value);
                close();
            }
            case TypePattern p -> {
                open("type");
                child(p.type);
                if (p.designation != null) child(p.designation);
                close();
            }
            case RelationalPattern p -> {
                open("rel" + p.op);
                child(p.value);
                close();
            }
            case NotPattern p -> {
                open("not");
                child(p.operand);
                close();
            }
            case BinaryPattern p -> {
                open(p.op);
                child(p.left);
                child(p.right);
                close();
            }
            case DiscardPattern p -> sb.append("(discard)");
            case NamedType t -> {
                if (t.args.isEmpty()) {
                    sb.append(':').append(t.name);
                } else {
                    open(":" + t.name);
                    children(t.args);
                    close();
                }
            }
            case TupleType t -> {
                open(":tuple");
                children(t.elements);
                close();
            }
            case TupleElement t -> {
                open("element");
                child(t.type);
                if (t.name != null) child(t.name);
                close();
            }
            case ArrayType t -> {
                open(":array");
                child(t.element);
                close();
            }
            case NullableType t -> {
                open(":nullable");
                child(t.inner);
                close();
            }
            case LiteralType t -> sb.append(':').append(Formatter.quote(t.value));
            case FunctionSig t -> {
                open(":fn");
                children(t.typeParams);
                child(t.result);
                children(t.params);
                close();
            }
            case ObservedType t -> {
                open(":observe");
                child(t.inner);
                close();
            }
            case ObjectType t -> {
                open(":object");
                children(t.members);
                close();
            }
            case TypeMember m -> {
                open((m.rest ? "params " : "") + m.name + (m.optional ? "=" : ""));
                child(m.type);
                close();
            }
            case TypeParam p -> sb.append('<').append(p.name).append('>');
        }
    }
}
