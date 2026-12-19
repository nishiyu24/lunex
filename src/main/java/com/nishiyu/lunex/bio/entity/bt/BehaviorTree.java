package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.bio.entity.bt.Blackboard.Type;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec.KeyUse;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * 木の宣言（{@link TreeSpec}）の検証と、実行時のノードへの変換（COMPILATION_SPEC §10.5 PT・決定 LH）。
 * <p>
 * 検証は宣言の時点（SCRIPT 段に載せる前・起動時の台帳検証）で行い、誤りはノード名・引数名・キー名を含む文で返す。
 * <ul>
 *   <li>ノードが登録されている、引数の名前・型・必須、子の数</li>
 *   <li>{@code bt.behavior} の展開先がある（循環・深すぎる展開は誤り）</li>
 *   <li>読む黒板のキーを、同じ木のどこかが書いている（またはシステムのキー・{@code inputs} で宣言したキー）</li>
 *   <li>読む型と書く型が合う（{@code move_to} は ENTITY / BLOCK のどちらでもよい）</li>
 *   <li>ノードを実際に作れる（ID が登録されている・{@code filter} などの値が正しい）</li>
 * </ul>
 */
public final class BehaviorTree {

    private BehaviorTree() {
    }

    /** {@code bt.behavior} の展開の深さの上限。 */
    public static final int MAX_EXPANSION_DEPTH = 8;

    /** 木の外（システム・ホストの関数）が書く記憶のキー。 */
    public static final String DESTINATION = "destination";
    public static final Map<String, Type> SYSTEM_KEYS = Map.of(DESTINATION, Type.BLOCK);

    /** 宣言の誤り（空なら妥当）。{@code inputs} は木の外から書かれるキー（{@code mob.setBlackboard} で入れる値など）。 */
    public static List<String> validate(TreeSpec root, Map<String, Type> inputs) {
        List<String> problems = new ArrayList<>();
        Map<String, Set<Type>> writes = new LinkedHashMap<>();
        List<Read> reads = new ArrayList<>();
        walk(root, 0, new ArrayDeque<>(), problems, writes, reads);
        if (!problems.isEmpty()) return problems;

        for (Read r : reads) {
            Set<Type> written = new LinkedHashSet<>(writes.getOrDefault(r.key, Set.of()));
            if (SYSTEM_KEYS.containsKey(r.key)) written.add(SYSTEM_KEYS.get(r.key));
            if (inputs.containsKey(r.key)) written.add(inputs.get(r.key));
            if (written.isEmpty()) {
                problems.add(r.node + ": 黒板のキー " + r.key + "（引数 " + r.param + "）を書くノードが木にない"
                        + "（entity_near の store などで書くか、mob.setTree の inputs で宣言する）");
            } else if (written.stream().noneMatch(r.type::accepts)) {
                problems.add(r.node + ": 黒板のキー " + r.key + " は " + r.type.code() + " として読むが、"
                        + written.stream().map(Type::code).toList() + " として書かれている");
            }
        }
        if (!problems.isEmpty()) return problems;

        try {
            compile(root);
        } catch (IllegalArgumentException e) {
            problems.add(e.getMessage());
        }
        return problems;
    }

    public static List<String> validate(TreeSpec root) {
        return validate(root, Map.of());
    }

    private record Read(String node, String param, String key, Type type) {
    }

    private static void walk(TreeSpec spec, int depth, Deque<String> expanding, List<String> problems,
                             Map<String, Set<Type>> writes, List<Read> reads) {
        BtNodeSpec node = BtNodeSpec.get(spec.node());
        if (node == null) {
            problems.add("未登録のノード " + spec.node());
            return;
        }
        List<String> own = new ArrayList<>(node.validate(spec.params()));
        own.addAll(node.validateChildren(spec.children().size()));
        problems.addAll(own);
        if (!own.isEmpty()) return;

        for (KeyUse use : node.keys()) {
            Object value = spec.params().get(use.param());
            String key = value == null ? "" : String.valueOf(value);
            if (key.isEmpty()) {
                boolean optional = node.params().get(use.param()).map(p -> p.defaultValue() != null).orElse(false);
                if (!use.write() && !optional) problems.add(node.qualifiedName() + ": 引数 " + use.param() + "（黒板のキー）が空");
                continue;
            }
            if (use.write()) writes.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(use.type());
            else reads.add(new Read(node.qualifiedName(), use.param(), key, use.type()));
        }

        if (node.isExpander()) {
            String what = node.qualifiedName() + spec.params();
            if (depth >= MAX_EXPANSION_DEPTH || expanding.contains(what)) {
                problems.add(node.qualifiedName() + ": 展開が循環しているか深すぎる（" + String.join(" → ", expanding) + " → " + what + "）");
                return;
            }
            TreeSpec expanded;
            try {
                expanded = node.expand(spec.params());
            } catch (IllegalArgumentException e) {
                problems.add(e.getMessage());
                return;
            }
            if (expanded == null) {
                problems.add(node.qualifiedName() + ": 展開先がない（" + spec.params() + "）");
                return;
            }
            expanding.push(what);
            walk(expanded, depth + 1, expanding, problems, writes, reads);
            expanding.pop();
            return;
        }
        for (TreeSpec child : spec.children()) walk(child, depth, expanding, problems, writes, reads);
    }

    /**
     * 実行時のノードを作る（モブ 1 体の木 1 つにつき 1 回）。{@link #validate} 済みであること。
     * 作れない（ID が未登録など）ときは、ノード名・引数名を含む {@link IllegalArgumentException}。
     */
    public static BtNode compile(TreeSpec spec) {
        return compile(spec, 0);
    }

    private static BtNode compile(TreeSpec spec, int depth) {
        BtNodeSpec node = BtNodeSpec.get(spec.node());
        if (node == null) throw new IllegalArgumentException("未登録のノード " + spec.node());
        if (node.isExpander()) {
            if (depth >= MAX_EXPANSION_DEPTH) throw new IllegalArgumentException(node.qualifiedName() + ": 展開が深すぎる");
            TreeSpec expanded = node.expand(spec.params());
            if (expanded == null) throw new IllegalArgumentException(node.qualifiedName() + ": 展開先がない（" + spec.params() + "）");
            BtNode inner = compile(expanded, depth + 1);
            if (!spec.label().isEmpty()) inner.label(spec.label());
            return inner;
        }
        List<BtNode> children = new ArrayList<>(spec.children().size());
        for (TreeSpec c : spec.children()) children.add(compile(c, depth));
        BtNode built = node.create(spec.params(), children);
        return built.label(spec.label().isEmpty() ? node.name() : spec.label());
    }

    /** 実行中の枝（根から、実行中の子をたどった表示名の並び）。何も実行していなければ空。 */
    public static List<String> runningPath(@Nullable BtNode root) {
        List<String> path = new ArrayList<>();
        BtNode n = root;
        while (n != null && n.isActive()) {
            path.add(n.label());
            n = n.runningChild();
        }
        return path;
    }
}
