package com.nishiyu.lunex.script.lang.edit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 表示用データ（{@link BlockView.View}）の索引（PI-2。DESIGN_PLAN.md B §8.9）: ID からブロック・札・名前、並びの中の位置、欄で使える変数を引く。
 * 画面がクリックした要素から元のデータを知るのに使う。ID はその文字の版だけで有効。
 */
public final class BlockIndex {

    /** 文のある所（並び {@code list} の {@code index} 番目）。 */
    public record Spot(String list, int index) {
    }

    private final Map<Integer, BlockView.View> views = new HashMap<>();
    private final Map<Integer, Spot> spots = new HashMap<>();
    private final Map<Integer, BlockView.Name> names = new HashMap<>();
    private final Map<Integer, BlockView.Var> vars = new HashMap<>();

    public BlockIndex(BlockView.View program) {
        add(program);
    }

    private void add(BlockView.View v) {
        views.put(v.id(), v);
        if (v.caption() != null && v.caption().receiver() != null) add(v.caption().receiver());
        for (List<BlockView.Part> row : v.rows()) {
            for (BlockView.Part p : row) {
                switch (p) {
                    case BlockView.Slot s when s.child() != null -> add(s.child());
                    case BlockView.Body b -> {
                        for (int i = 0; i < b.items().size(); i++) {
                            spots.put(b.items().get(i).id(), new Spot(b.list(), i));
                            add(b.items().get(i));
                        }
                    }
                    case BlockView.Var var -> vars.put(var.node(), var);
                    case BlockView.Name n -> names.put(n.node(), n);
                    default -> {
                    }
                }
            }
        }
    }

    /** ブロック（なければ null）。 */
    public BlockView.View view(int id) {
        return views.get(id);
    }

    /** 文の位置（並びの中の文でなければ null）。 */
    public Spot spot(int id) {
        return spots.get(id);
    }

    /** 書き換えられる名前（なければ null）。 */
    public BlockView.Name name(int id) {
        return names.get(id);
    }

    /** 変数の札（なければ null）。 */
    public BlockView.Var var(int id) {
        return vars.get(id);
    }

    /** 欄 {@code slot} から参照できる変数（名前の順。同じ名前は内側のもの）。入口の {@code Main} は出さない。 */
    public List<BlockView.Var> varsFor(BlockView.View slot) {
        Map<String, BlockView.Var> byName = new HashMap<>();
        for (BlockView.Var v : vars.values()) {
            if (v.from() > slot.start() || slot.end() > v.to() || v.kind().equals("function") && v.name().equals("Main")) continue;
            byName.merge(v.name(), v, (a, b) -> b.to() - b.from() < a.to() - a.from() ? b : a);
        }
        List<BlockView.Var> out = new ArrayList<>(byName.values());
        out.sort(Comparator.comparing(BlockView.Var::name));
        return out;
    }
}
