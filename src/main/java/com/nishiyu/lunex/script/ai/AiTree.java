package com.nishiyu.lunex.script.ai;

import java.util.List;
import java.util.Map;

/**
 * {@code Main} が返した木の形（PE-5）。ワーカーがスクリプトの値（{@link AiValues} の Node）から作り、主スレッドがこれから
 * {@code BtNode} の木を組む（{@link MobAi}）。スクリプトの関数は持たず、条件と行動の関数は番号（{@code slot}）で指す。
 *
 * @param kind     {@link #CHECK}・{@link #RUN} か、BT のノードの ID（{@code lunex:composite/sequence}）
 * @param params   ノードの引数（String・Integer・Double・Boolean）
 * @param children 子
 * @param slot     条件（{@link #CHECK}）・行動（{@link #RUN}）の番号。それ以外は -1
 * @param label    表示名（{@code bt.named}。なければ空）
 */
public record AiTree(String kind, Map<String, Object> params, List<AiTree> children, int slot, String label) {

    /** {@code bt.check}（{@code bt.when} は BT の guard と、この条件で組む）。 */
    public static final String CHECK = "$check";
    /** {@code bt.run}。 */
    public static final String RUN = "$run";

    public AiTree {
        params = Map.copyOf(params);
        children = List.copyOf(children);
        label = label == null ? "" : label;
    }

    /** ノードの数（自分を含む）。 */
    public int size() {
        int n = 1;
        for (AiTree c : children) n += c.size();
        return n;
    }
}
