package com.nishiyu.lunex.script.lang.edit;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 根の座標（PI-0。DESIGN_PLAN.md B §8.6）。鍵 → 座標の、変わらない表。子の位置は親から決まるので持たない。
 *
 * <p>座標はソースの意味に影響せず、ソースにもサーバーにも書かない。自動の並べ方は、ソースの順に 1 列・左揃え・決まった間隔で、
 * 文字だけから決まる（同じ文字なら同じ配置）。座標のない根は、いちばん下の根の下に置く。
 */
public final class RootLayout {

    /** 座標（標準の CSS の px。移動と拡大をかける前の値）。 */
    public record Point(int x, int y) {
        public Point {
            x = Math.clamp(x, -LIMIT, LIMIT);
            y = Math.clamp(y, -LIMIT, LIMIT);
        }
    }

    /** 並べる根 1 つ（{@code height} は {@link Metrics} の高さ）。 */
    public record Item(String key, int height) {
    }

    /** 根の高さ。描く側が実際の高さを渡せる。渡さなければ {@link #ESTIMATE}。 */
    public interface Metrics {
        int height(BlockView.View root);
    }

    public static final int LIMIT = 1_000_000;
    public static final int LEFT = 24;
    public static final int TOP = 24;
    public static final int GAP = 32;
    /** 見積もりの 1 行の高さ。 */
    public static final int ROW = 28;

    /** 行の数からの見積もり（描かずに決まる）。 */
    public static final Metrics ESTIMATE = root -> rows(root) * ROW;
    public static final RootLayout EMPTY = new RootLayout(Map.of());

    private final Map<String, Point> positions;

    private RootLayout(Map<String, Point> positions) {
        this.positions = Collections.unmodifiableMap(new LinkedHashMap<>(positions));
    }

    /** 並べる根を集める。{@code program} は表示用データの一番外側。 */
    public static List<Item> items(List<BlockRoots.Root> roots, BlockView.View program, Metrics metrics) {
        Map<Integer, BlockView.View> byId = new java.util.HashMap<>();
        // 根は一番外側（クラスの外の宣言）か、その中のクラスのメンバー
        for (BlockView.View top : children(program)) {
            byId.put(top.id(), top);
            for (BlockView.View member : children(top)) byId.put(member.id(), member);
        }
        List<Item> out = new ArrayList<>();
        for (BlockRoots.Root r : roots) out.add(new Item(r.key(), Math.max(1, metrics.height(byId.get(r.node())))));
        return out;
    }

    private static List<BlockView.View> children(BlockView.View v) {
        List<BlockView.View> out = new ArrayList<>();
        for (List<BlockView.Part> row : v.rows()) for (BlockView.Part p : row) if (p instanceof BlockView.Body b) out.addAll(b.items());
        return out;
    }

    /** 自動の並べ方（「整頓」も同じ）。 */
    public static RootLayout arrange(List<Item> items) {
        return EMPTY.settle(items);
    }

    /** 今の根に合わせる: 鍵の合う根はそのまま、座標のない根はソースの順に、いちばん下の根の下へ置く。ない根の座標は捨てる。 */
    public RootLayout settle(List<Item> items) {
        Map<String, Point> out = new LinkedHashMap<>();
        int bottom = Integer.MIN_VALUE;
        for (Item i : items) {
            Point p = positions.get(i.key());
            if (p == null) continue;
            out.put(i.key(), p);
            bottom = Math.max(bottom, p.y() + i.height());
        }
        for (Item i : items) {
            if (out.containsKey(i.key())) continue;
            Point p = new Point(LEFT, bottom == Integer.MIN_VALUE ? TOP : bottom + GAP);
            out.put(i.key(), p);
            bottom = p.y() + i.height();
        }
        return new RootLayout(out);
    }

    /**
     * 左端の列（自動で置いた根）で、上の根が伸びて重なるようになった根を下へずらす（PI-2）。重ならなければ動かさない。ほかの場所の根は、利用者が
     * 置いたものなので動かさない。
     */
    public RootLayout spread(List<Item> items) {
        List<Item> column = items.stream().filter(i -> positions.containsKey(i.key()) && positions.get(i.key()).x() == LEFT)
                .sorted(java.util.Comparator.comparingInt(i -> positions.get(i.key()).y())).toList();
        Map<String, Point> out = new LinkedHashMap<>(positions);
        int bottom = Integer.MIN_VALUE;
        for (Item i : column) {
            Point p = positions.get(i.key());
            if (p.y() < bottom) p = new Point(LEFT, bottom + GAP);
            out.put(i.key(), p);
            bottom = p.y() + i.height();
        }
        return new RootLayout(out);
    }

    /** {@code keys} の座標を捨てる（{@link #settle} で置き直す）。 */
    public RootLayout without(Collection<String> keys) {
        Map<String, Point> out = new LinkedHashMap<>(positions);
        keys.forEach(out::remove);
        return new RootLayout(out);
    }

    /** 鍵を付け替える（{@code match}: 前の鍵 → 後の鍵。ない鍵の座標は捨てる）。 */
    public RootLayout rekey(Map<String, String> match) {
        Map<String, Point> out = new LinkedHashMap<>();
        positions.forEach((k, p) -> {
            String now = match.get(k);
            if (now != null) out.put(now, p);
        });
        return new RootLayout(out);
    }

    /** {@code now} にある根はその座標にする（元に戻すとき、今ある根を動かさず、消えた根だけを元の場所に出す）。 */
    public RootLayout overlay(RootLayout now) {
        Map<String, Point> out = new LinkedHashMap<>(positions);
        out.putAll(now.positions);
        return new RootLayout(out);
    }

    public RootLayout with(String key, Point at) {
        Map<String, Point> out = new LinkedHashMap<>(positions);
        out.put(key, at);
        return new RootLayout(out);
    }

    /** 座標（なければ null）。 */
    public Point at(String key) {
        return positions.get(key);
    }

    public Collection<String> keys() {
        return positions.keySet();
    }

    public Map<String, Point> positions() {
        return positions;
    }

    /** ブロックの行の数（中の並びとコメントを含む）。 */
    static int rows(BlockView.View v) {
        int n = v.leading().size() + v.trailing().size() + v.dangling().size();
        for (List<BlockView.Part> row : v.rows()) {
            int tallest = 1;
            for (BlockView.Part p : row) {
                if (p instanceof BlockView.Slot s && s.child() != null) tallest = Math.max(tallest, rows(s.child()));
                else if (p instanceof BlockView.Body b) tallest = Math.max(tallest, b.items().stream().mapToInt(RootLayout::rows).sum());
            }
            n += tallest;
        }
        return Math.max(1, n);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof RootLayout l && l.positions.equals(positions);
    }

    @Override
    public int hashCode() {
        return positions.hashCode();
    }

    @Override
    public String toString() {
        return positions.toString();
    }
}
