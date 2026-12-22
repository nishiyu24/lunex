package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Ast.*;
import com.nishiyu.lunex.script.lang.types.Declarations;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * ブロックの面に置く根（PI-0。DESIGN_PLAN.md B §8.6）。根はクラスのメンバーで、座標を持つのは根だけ。
 *
 * <p>根は ID（その文字の版だけで有効）ではなく<b>鍵</b>で指す: {@code 種類:名前(引数の型)}。空白と書式の違いでは変わらないので、
 * 保存して正規形に置き換えても同じ鍵になる。同じ鍵が 2 つあれば（宣言の重なり。型検査の誤り）、2 つ目から {@code #2} を付ける。
 *
 * <p>クラスの外に置かれた宣言（2 つ目のクラスなど。型検査の誤り）も、表示から消えないように根として並べる。{@code using} は根にしない。
 */
public final class BlockRoots {

    /**
     * 根 1 つ。
     *
     * @param kind  {@code method}・{@code field}・{@code enum}・{@code record}・{@code class}・{@code other}
     * @param node  ノードの ID（その文字の版だけで有効）
     * @param entry 入口（{@code Main}。「開始したとき」のハット）
     */
    public record Root(String key, String kind, int node, boolean entry) {
    }

    private BlockRoots() {
    }

    /** 根をソースの順に返す。 */
    public static List<Root> of(BlockTree tree) {
        List<Root> out = new ArrayList<>();
        Map<String, Integer> seen = new HashMap<>();
        ClassDecl main = tree.program().classDecl();
        for (Stmt s : tree.program().body) {
            if (s == main) for (Stmt m : main.members) add(out, seen, tree, m);
            else if (!(s instanceof UsingDirective) && !(s instanceof Empty)) add(out, seen, tree, s);
        }
        return out;
    }

    /** 新しい根を足す並び（クラスのメンバー。クラスがなければ一番外側）。 */
    public static BlockTree.StmtList members(BlockTree tree) {
        ClassDecl main = tree.program().classDecl();
        return tree.list(main != null ? tree.id(main) + ":members" : tree.id(tree.program()) + ":body");
    }

    private static void add(List<Root> out, Map<String, Integer> seen, BlockTree tree, Stmt s) {
        String kind = switch (s) {
            case FunctionDecl f -> f.property ? "property" : "method";
            case VarDecl v -> v.property() ? "property" : "field";
            case EnumDecl e -> "enum";
            case RecordDecl r -> "record";
            case ClassDecl c -> "class";
            default -> "other";
        };
        String key = kind + ":" + name(tree, s);
        int n = seen.merge(key, 1, Integer::sum);
        boolean entry = s instanceof FunctionDecl f && f.name.name.equals(Declarations.ENTRY_NAME);
        out.add(new Root(n == 1 ? key : key + "#" + n, kind, tree.id(s), entry));
    }

    private static String name(BlockTree tree, Stmt s) {
        return switch (s) {
            case FunctionDecl f when f.property -> f.name.name;
            case FunctionDecl f -> f.name.name + "(" + types(tree, f.params) + ")";
            case VarDecl v -> v.declarators.stream().map(d -> d.name.name).collect(Collectors.joining(","));
            case EnumDecl e -> e.name.name;
            case RecordDecl r -> r.name.name;
            case ClassDecl c -> c.name.name;
            default -> BlockTree.kindName(s);
        };
    }

    /** 引数の型（書いた文字から空白を除いたもの。書式化しても変わらない）。 */
    private static String types(BlockTree tree, List<Ast.Param> params) {
        String text = tree.source().text();
        return params.stream().map(p -> p.type == null ? "" : text.substring(p.type.span().start(), p.type.span().end()).replaceAll("\\s+", ""))
                .collect(Collectors.joining(","));
    }

    /** 操作で根がどう動いたか。{@code match} は前の鍵 → 後の鍵、{@code added} は新しくできた根の鍵。 */
    public record Change(Map<String, String> match, List<String> added) {
    }

    /**
     * ブロックの操作の前と後の根の対応。操作で増減する根は、除いた文と足した文だけで、ほかの根の順は変わらない。そのため鍵ではなく
     * 順で対応させる（引数の型を変えた根も、同じ鍵が重なった根も、正しく引き継げる）。
     */
    public static Change change(BlockTree before, BlockTree after, BlockEdit.Op op) {
        int removed = -1;
        int inserted = -1;
        switch (op) {
            case BlockEdit.Insert i -> inserted = position(before, i.list(), i.index());
            case BlockEdit.Delete d -> removed = index(before, d.node());
            case BlockEdit.Move m -> {
                removed = index(before, m.node());
                inserted = position(before, m.list(), m.index());
                if (removed >= 0 && inserted > removed) inserted--; // 除いた後の並びでの位置
            }
            case BlockEdit.Replace r -> {
            }
            case BlockEdit.Shift s -> {
            }
        }
        return change(of(before), of(after), removed, inserted);
    }

    /** 名前の変更の前と後の対応（根の数も順も変わらない）。 */
    public static Change renamed(BlockTree before, BlockTree after) {
        return change(of(before), of(after), -1, -1);
    }

    /** 関数への切り出しの前と後の対応（切り出した元の根の次に、新しい根ができる）。 */
    public static Change extracted(BlockTree before, BlockTree after, String list) {
        int at = -1;
        BlockTree.StmtList l = before.list(list);
        List<Root> roots = of(before);
        for (int i = 0; l != null && i < roots.size(); i++) if (before.within(l.owner(), before.node(roots.get(i).node()))) at = i + 1;
        return change(roots, of(after), -1, at);
    }

    /**
     * {@code removed} は除いた根（なければ負）、{@code inserted} は除いた後の並びで根を足した位置（なければ負）。数が合わなければ
     * （書き換えで根が増減したときなど）、同じ鍵どうしを対応させる。
     */
    static Change change(List<Root> before, List<Root> after, int removed, int inserted) {
        List<Root> kept = new ArrayList<>(before);
        Root gone = removed >= 0 ? kept.remove(removed) : null;
        int added = after.size() - kept.size();
        Map<String, String> match = new LinkedHashMap<>();
        if (added < 0 || added > 0 && (inserted < 0 || inserted > kept.size())) {
            for (Root b : before) for (Root a : after) if (a.key().equals(b.key())) match.put(b.key(), a.key());
        } else {
            for (int i = 0; i < kept.size(); i++) match.put(kept.get(i).key(), after.get(added > 0 && i >= inserted ? i + added : i).key());
            if (gone != null && added == 1) match.put(gone.key(), after.get(inserted).key()); // 並べ替えた根
        }
        List<String> fresh = new ArrayList<>();
        for (Root a : after) if (!match.containsValue(a.key())) fresh.add(a.key());
        return new Change(match, fresh);
    }

    private static int index(BlockTree tree, int node) {
        List<Root> roots = of(tree);
        for (int i = 0; i < roots.size(); i++) if (roots.get(i).node() == node) return i;
        return -1;
    }

    /** 並び {@code list} の {@code index} 番目が、根の何番目になるか（根の並びでなければ負）。 */
    private static int position(BlockTree tree, String list, int index) {
        BlockTree.StmtList l = tree.list(list);
        ClassDecl main = tree.program().classDecl();
        if (l == null || l.owner() != tree.program() && l.owner() != main) return -1;
        int count = 0;
        List<Stmt> top = tree.program().body;
        for (int i = 0; i < top.size(); i++) {
            Stmt s = top.get(i);
            if (l.owner() == tree.program() && i == index) return count;
            if (s == main) {
                if (l.owner() == main) return count + index;
                count += main.members.size();
            } else if (!(s instanceof UsingDirective) && !(s instanceof Empty)) {
                count++;
            }
        }
        return count;
    }
}
