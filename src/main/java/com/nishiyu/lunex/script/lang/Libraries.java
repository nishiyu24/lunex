package com.nishiyu.lunex.script.lang;

import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Parser;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * プログラムが使う補助クラス（ほかのファイルの {@code public static class}。PC-7）を集める。
 *
 * <p>C# では同じプロジェクトのファイルが互いに見えるので、読み込みの宣言はない。ここでは {@code Storage.Sort()}・{@code Storage.Kind} の
 * ように書いた名前と、ファイルの名前が同じものだけを、使う順に（補助クラスが使う補助クラスも）集める。使わないファイルは読まないので、
 * その誤りも中身の変更も、このプログラムには関係しない。
 */
final class Libraries {

    /** 使う補助クラス 1 つ。{@code name} はファイルの名前（{@code .cs} を除く）。 */
    record Library(String name, Parser.Result syntax) {
    }

    /** 使う補助クラス（名前の順）と、全部をつないだソース。 */
    record Resolved(List<Library> libraries, Source source) {
    }

    private Libraries() {
    }

    /** ファイルの名前（{@code lib/Storage.cs} なら {@code Storage}）。 */
    static String nameOf(Source file) {
        String n = file.name().replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1);
        return n.endsWith(LunexScript.FILE_EXTENSION) ? n.substring(0, n.length() - LunexScript.FILE_EXTENSION.length()) : n;
    }

    /** {@code files} は同じワークスペースのファイル。プログラムのファイルが混ざっていてもよい（同じ名前なら先のものを使う）。 */
    static Resolved resolve(Parser.Result program, List<Source> files) {
        Map<String, Source> byName = new LinkedHashMap<>();
        for (Source f : files) byName.putIfAbsent(nameOf(f), f);
        Source all = program.source();
        List<Library> out = new ArrayList<>();
        Deque<String> todo = new ArrayDeque<>(names(program.program()));
        Set<String> seen = new LinkedHashSet<>();
        while (!todo.isEmpty()) {
            String name = todo.poll();
            Source file = byName.get(name);
            if (file == null || !seen.add(name)) continue;
            Source next = all.append(file);
            Parser.Result parsed = Parser.parse(next, next.lastStart());
            if (!isLibrary(parsed)) continue;
            all = next;
            out.add(new Library(name, parsed));
            todo.addAll(names(parsed.program()));
        }
        out.sort(Comparator.comparing(Library::name));
        return new Resolved(List.copyOf(out), all);
    }

    /**
     * 補助クラスのファイルか。基底のあるクラスはプログラムなので、名前が合っても使わない。形の誤り（{@code static} がないなど）と
     * 構文の誤りは、使ったプログラムの検査で知らせる。
     */
    private static boolean isLibrary(Parser.Result parsed) {
        Ast.ClassDecl c = parsed.program().classDecl();
        if (c == null) return parsed.hasErrors();
        return c.base == null || Ast.has(c.modifiers, Ast.Modifier.STATIC);
    }

    /** {@code 名前.項目}・{@code 名前.型} の {@code 名前} と {@code nameof(名前)}（出てくる順）。 */
    private static Set<String> names(Ast.Node root) {
        Set<String> out = new LinkedHashSet<>();
        Deque<Ast.Node> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            Ast.Node n = stack.pop();
            switch (n) {
                case Ast.Member m when m.object instanceof Ast.Ident id && !id.viaThis -> out.add(id.name);
                case Ast.NameOf no when no.target instanceof Ast.Ident id -> out.add(id.name);
                case Ast.NamedType t -> qualifier(t.name, out);
                case Ast.New w when w.callee != null -> qualifier(w.callee.name, out);
                default -> {
                }
            }
            List<Ast.Node> children = n.children();
            for (int i = children.size() - 1; i >= 0; i--) stack.push(children.get(i));
        }
        return out;
    }

    private static void qualifier(String name, Set<String> out) {
        int dot = name.indexOf('.');
        if (dot > 0) out.add(name.substring(0, dot));
    }
}
