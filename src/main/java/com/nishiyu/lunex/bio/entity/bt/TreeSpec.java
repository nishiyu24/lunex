package com.nishiyu.lunex.bio.entity.bt;

import net.minecraft.resources.ResourceLocation;

import java.util.*;

/**
 * 木の宣言（不変の純データ。COMPILATION_SPEC §10.5 PT・決定 LG / LM）。
 * <p>
 * ノードの ID（レジストリ {@code lunex:bt_node} の ID）・引数（String / Double / Boolean）・子・表示名だけを持つ。
 * Java のビヘイビア宣言（{@link BtNodes} の組み立て関数）と Lua の {@code bt.*}（Lua スレッドで作る）の両方がこの形を作り、
 * メインスレッドの {@link MobBrain} が {@link BehaviorTree#compile} で実行時のノードへ変換する。Lua の値（{@code LuaTable}）は持たない。
 * Codec 化できる形（ID＋純データ）にしてあり、木のデータパック化は将来の拡張とする。
 */
public record TreeSpec(ResourceLocation node, Map<String, Object> params, List<TreeSpec> children, String label) {

    public TreeSpec {
        Objects.requireNonNull(node, "node");
        Map<String, Object> copy = new LinkedHashMap<>();
        params.forEach((k, v) -> {
            if (v == null) return;
            copy.put(k, v instanceof Number n ? (Object) n.doubleValue() : v);
        });
        params = Collections.unmodifiableMap(copy);
        children = List.copyOf(children);
        label = label == null ? "" : label;
    }

    /** {@code kv} は 名前, 値, 名前, 値 … */
    static Map<String, Object> kv(Object... kv) {
        if (kv.length % 2 != 0) throw new IllegalArgumentException("引数は 名前, 値 の組で渡す");
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) map.put((String) kv[i], kv[i + 1]);
        return map;
    }

    /** 子を足した宣言。 */
    public TreeSpec withChildren(TreeSpec... more) {
        List<TreeSpec> all = new ArrayList<>(children);
        all.addAll(Arrays.asList(more));
        return new TreeSpec(node, params, all, label);
    }

    /** 表示名を付けた宣言（実行中の枝の表示に出る）。 */
    public TreeSpec named(String newLabel) {
        return new TreeSpec(node, params, children, newLabel);
    }

    /** ノード数（自身を含む）。 */
    public int size() {
        int n = 1;
        for (TreeSpec c : children) n += c.size();
        return n;
    }

    @Override
    public String toString() {
        BtNodeSpec spec = BtNodeSpec.get(node);
        StringBuilder sb = new StringBuilder(spec != null ? spec.luaName() : node.toString());
        if (!params.isEmpty()) sb.append(params);
        if (!children.isEmpty()) {
            sb.append('{');
            for (int i = 0; i < children.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(children.get(i));
            }
            sb.append('}');
        }
        return sb.toString();
    }
}
