package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.check.Symbol;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * 名前の上に置いたときの説明（PL-4。{@code script_hover}）。型は検査の結果をそのまま見せる。
 * 説明文は台帳の項目名（{@link Info#qualified}）で台帳から引く（{@code script/lang/} は台帳を知らない）。
 */
public final class Hover {

    /**
     * 説明 1 件。{@code kind} は {@link Symbol.Kind} の名前か {@code MEMBER}。{@code qualified} は台帳の項目名
     * （{@code Mob.moveTo}・{@code Http.Get}・{@code console}。ローカルの名前なら null）。
     */
    public record Info(Span span, String name, String kind, String type, String qualified) {
    }

    private Hover() {
    }

    /** {@code offset} の文字を含む名前の説明。名前でなければ null。 */
    public static Info at(Source source, int offset, Declarations decls) {
        return at(source, offset, List.of(), decls);
    }

    /** {@code files} は同じワークスペースのファイル（PC-7b）。 */
    public static Info at(Source source, int offset, List<Source> files, Declarations decls) {
        LunexScript.Analysis a = LunexScript.analyzeFile(Parser.parse(source), files, decls);
        Map<Ast.Node, Ast.Node> parents = new IdentityHashMap<>();
        Ast.Ident[] hit = new Ast.Ident[1];
        Completion.walk(a.syntax().program(), n -> {
            for (Ast.Node c : n.children()) parents.put(c, n);
            if (n instanceof Ast.Ident id && id.nameSpan().start() <= offset && offset < id.nameSpan().end()) hit[0] = id;
        });
        Ast.Ident id = hit[0];
        if (id == null) return null;
        if (parents.get(id) instanceof Ast.Member m && m.property == id) {
            Type t = a.check().typeOf(id);
            Type owner = a.check().typeOf(m.object);
            if (t == null || owner == null) return null;
            String qualified = null;
            if (Types.nonNull(owner) instanceof Type.Opaque o) {
                Type.Opaque declaring = o.declaringType(id.name);
                qualified = (declaring == null ? o.name() : declaring.name()) + "." + id.name;
            } else if (owner instanceof Type.TypeName n && !(n.type() instanceof Type.Library)) {
                qualified = Types.display(n) + "." + id.name; // enum の項目（Direction.Up。PC-6a）
            }
            return new Info(id.span(), id.name, "MEMBER", Types.display(t), qualified);
        }
        Symbol sym = a.check().resolutions().get(id);
        if (sym == null) return null;
        Type t = a.check().typeOf(id);
        if (t == null) t = sym.valueType();
        if (t == null) return null;
        // プログラムの record の名前には項目も出す（Waypoint { int X; int Z; }。PC-6d）
        if (sym.kind() == Symbol.Kind.TYPE && sym.type() instanceof Type.TypeName n && n.type() instanceof Type.Obj o) {
            return new Info(id.span(), id.name, sym.kind().name(), o.name() + " " + Types.displayFields(o), null);
        }
        String qualified = sym.kind() == Symbol.Kind.GLOBAL ? id.name : null;
        return new Info(id.nameSpan(), id.name, (sym.property() ? Symbol.Kind.PROPERTY : sym.kind()).name(), Types.display(t), qualified);
    }
}
