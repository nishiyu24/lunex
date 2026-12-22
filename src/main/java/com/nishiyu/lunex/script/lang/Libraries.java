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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * プログラムが使う補助クラス（ほかのファイルの {@code public static class}。PC-7）を集める。
 *
 * <p>C# では同じプロジェクトのファイルが互いに見えるので、読み込みの宣言はない。ここでは {@code Storage.Sort()}・{@code Storage.Kind} の
 * ように書いた名前のクラスが、同じ名前のファイルにあるものだけを（補助クラスが使う補助クラスも）集める。使わないファイルは関係しないので、
 * その誤りも中身の変更も、このプログラムには影響しない。
 *
 * <p>ファイルの名前とクラスの名前は、大文字・小文字と {@code _}・{@code -} の違いを除いて同じにする（{@code target_rules.cs} に
 * {@code TargetRules}）。共有 AI のファイルの名前は、ゲームの決まりで小文字しか使えないため（PC-7b）。
 */
final class Libraries {

    private static final Pattern DECLARED = Pattern.compile("\\bstatic\\s+class\\s+([A-Za-z_]\\w*)");

    /** 使う補助クラス 1 つ。{@code name} は使う側が書いた名前（{@code Storage}）。 */
    record Library(String name, Parser.Result syntax) {
    }

    /**
     * 使う補助クラス（名前の順）と、全部をつないだソースと、集めたときの診断（同じ名前のファイルが 2 つある）。{@code files} は結果に関係した
     * ファイル（使う順。同じ名前の 2 つ目も含む）。
     */
    record Resolved(List<Library> libraries, Source source, List<Diagnostic> problems, List<Source> files) {
    }

    private Libraries() {
    }

    /** ファイルの名前（{@code lib/Storage.cs} なら {@code Storage}）。 */
    static String nameOf(Source file) {
        String n = file.name().replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1);
        return n.endsWith(LunexScript.FILE_EXTENSION) ? n.substring(0, n.length() - LunexScript.FILE_EXTENSION.length()) : n;
    }

    private static String key(String name) {
        return name.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
    }

    /** ファイルの名前とクラスの名前が合うか。 */
    static boolean sameName(String file, String cls) {
        return key(file).equals(key(cls));
    }

    /** 補助クラスとして開いたファイルの、クラスの名前（合わなければファイルの名前。合わないことは検査で知らせる）。 */
    static String ownName(Parser.Result syntax) {
        String file = nameOf(syntax.source());
        Ast.ClassDecl c = syntax.program().classDecl();
        return c != null && sameName(file, c.name.name) ? c.name.name : file;
    }

    /** {@code files} にある補助クラスの名前（補完の候補。中身は調べない）。 */
    static Set<String> declared(List<Source> files) {
        Set<String> out = new TreeSet<>();
        for (Source f : files) {
            Matcher m = DECLARED.matcher(f.text());
            if (m.find() && sameName(nameOf(f), m.group(1))) out.add(m.group(1));
        }
        return out;
    }

    /**
     * {@code files} は同じワークスペースのファイル。プログラムのファイルが混ざっていてもよい。{@code self} は、調べるファイル自身が
     * 補助クラスのときの名前（プログラムなら null）。
     */
    static Resolved resolve(Parser.Result program, String self, List<Source> files) {
        Map<String, List<Source>> byKey = new LinkedHashMap<>();
        for (Source f : files) byKey.computeIfAbsent(key(nameOf(f)), k -> new ArrayList<>()).add(f);
        Source all = program.source();
        List<Library> out = new ArrayList<>();
        List<Diagnostic> problems = new ArrayList<>();
        List<Source> touched = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (self != null) {
            seen.add(self);
            for (Source f : byKey.getOrDefault(key(self), List.of())) {
                Ast.ClassDecl own = program.program().classDecl();
                if (own != null && accepts(Parser.parse(f), f, self)) {
                    problems.add(Diagnostic.of(DiagCode.LIBRARY_DUPLICATE, own.name.span(), self, program.source().name(), f.name()));
                    touched.add(f);
                }
            }
        }
        Deque<String> todo = new ArrayDeque<>(names(program.program()));
        while (!todo.isEmpty()) {
            String name = todo.poll();
            if (!seen.add(name)) continue;
            Library found = null;
            Source from = null;
            for (Source file : byKey.getOrDefault(key(name), List.of())) {
                if (found != null) {
                    if (accepts(Parser.parse(file), file, name)) {
                        Ast.ClassDecl c = found.syntax.program().classDecl();
                        Span at = c != null ? c.name.span() : new Span(all.lastStart(), all.lastStart());
                        problems.add(Diagnostic.of(DiagCode.LIBRARY_DUPLICATE, at, name, from.name(), file.name()));
                        touched.add(file);
                    }
                    continue;
                }
                Source next = all.append(file);
                Parser.Result parsed = Parser.parse(next, next.lastStart());
                if (!accepts(parsed, file, name)) continue;
                all = next;
                from = file;
                touched.add(file);
                found = new Library(name, parsed);
            }
            if (found == null) continue;
            out.add(found);
            todo.addAll(names(found.syntax.program()));
        }
        out.sort(Comparator.comparing(Library::name));
        return new Resolved(List.copyOf(out), all, problems, List.copyOf(touched));
    }

    /**
     * {@code name} と書いたときに使う補助クラスのファイルか。基底のあるクラスはプログラムなので、名前が合っても使わない。形の誤り
     * （{@code static} がないなど）と構文の誤りは、使ったプログラムの検査で知らせる。大文字・小文字だけが違う名前（変数の {@code storage}）は、
     * クラスを指さない。
     */
    private static boolean accepts(Parser.Result parsed, Source file, String name) {
        Ast.ClassDecl c = parsed.program().classDecl();
        String base = nameOf(file);
        if (c == null) return parsed.hasErrors() && (base.equals(name) || Character.isUpperCase(name.charAt(0)));
        if (c.base != null && !Ast.has(c.modifiers, Ast.Modifier.STATIC)) return false;
        return c.name.name.equals(name) || base.equals(name) && !sameName(base, c.name.name);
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

    /** ファイル {@code file} の補助クラスを最初に書いた所（なければクラスの名前）。 */
    static Span firstUse(Ast.Program program, String file) {
        String base = nameOf(new Source(file, ""));
        Span[] first = new Span[1];
        Deque<Ast.Node> stack = new ArrayDeque<>(List.of(program));
        while (!stack.isEmpty()) {
            Ast.Node n = stack.pop();
            Span at = null;
            String name = null;
            if (n instanceof Ast.Member m && m.object instanceof Ast.Ident id && !id.viaThis) {
                name = id.name;
                at = id.span();
            } else if (n instanceof Ast.NamedType t && t.name.indexOf('.') > 0) {
                name = t.name.substring(0, t.name.indexOf('.'));
                at = new Span(t.span().start(), t.span().start() + name.length());
            }
            if (name != null && sameName(base, name) && (first[0] == null || at.start() < first[0].start())) first[0] = at;
            n.children().forEach(stack::push);
        }
        if (first[0] != null) return first[0];
        return program.classDecl() == null ? new Span(program.span().start(), program.span().start()) : program.classDecl().name.span();
    }

    private static void qualifier(String name, Set<String> out) {
        int dot = name.indexOf('.');
        if (dot > 0) out.add(name.substring(0, dot));
    }
}
