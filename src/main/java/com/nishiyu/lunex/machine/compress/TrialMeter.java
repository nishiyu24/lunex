package com.nishiyu.lunex.machine.compress;

import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 試運転の記録と、工程の決め方（C3）。ワールドを知らないので、数字だけで試せる。
 *
 * <p>決まった間隔で「ポートを通った数」と「中の在庫」を控える。区間の収支は、種類ごとに {@code 出た − 入った ＋ 在庫の増え} で、
 * 正なら作った物、負なら使った物。立ち上がりで中にたまる分は、在庫の増えと打ち消し合う。
 */
public final class TrialMeter {

    /** 控える間隔（tick）。 */
    public static final int STEP = 20;
    /**
     * 控える時刻（ゲーム時刻を {@link #STEP} で割った余り）。ポートが押し込んだ直後は、相手の NBT にまだ現れない物がある
     * （Create のベルトは、次の tick に載せる）。同じ tick に数えると、材料が実際より少なく測れてしまう。
     */
    public static final int PHASE = 15;
    /** 同じ動きを、これだけ続けて見つけたら決める。それまでは圧縮できない。 */
    public static final int TIMES = 3;
    /** くり返しを探す長さの下限。1 回が短くても、これだけの間は続くことを求める。短いと、立ち上がりの途中でたまたま合う。 */
    static final int MIN_CYCLES_SPAN = 2400;
    /** ぴったりのくり返しがない（乱数で変わる、周期が長い）ときに、平均を比べる 1 回分の長さ。 */
    static final int MEAN_PART = 6000;
    /** 控えを残す数（20 分）。古いものから捨てる。始めの 1 つは、使った物の合計のために別に持つ。 */
    static final int KEEP = 1200;
    /** 平均で決めるときに要る、出力の個数（液体と電力は、まとまりの数）。 */
    static final int MIN_COUNT = 20;
    /** 平均で決めるときの、回ごとの差の上限（乱数で変わる分は別に見込む）。 */
    static final double DRIFT = 0.05;

    private record Point(long tick, Map<FlowKey, Long> in, Map<FlowKey, Long> out, TrialStock stock) {
    }

    private final List<Point> points = new ArrayList<>();
    private final Map<FlowKey, Set<Direction>> inFaces = new HashMap<>();
    private final Map<FlowKey, Set<Direction>> outFaces = new HashMap<>();
    private Point first;
    private long firstOut = -1, windowStart;
    private MachineProcess result;
    private Component problem = Component.empty();
    private int seen;
    private boolean drained;

    /** ポートを通った面を覚える。 */
    public void passed(FlowKey item, Direction face, boolean input) {
        (input ? inFaces : outFaces).computeIfAbsent(item, k -> EnumSet.noneOf(Direction.class)).add(face);
    }

    /**
     * @param in  始めてからポートで入った数（種類ごとの合計）
     * @param out 始めてからポートで出た数
     */
    public void point(long tick, Map<FlowKey, Long> in, Map<FlowKey, Long> out, TrialStock stock) {
        points.add(new Point(tick, Map.copyOf(in), Map.copyOf(out), stock));
        if (first == null) first = points.getFirst();
        if (points.size() > KEEP) points.removeFirst();
        if (firstOut < 0 && !out.isEmpty()) firstOut = windowStart = tick;
        evaluate();
    }

    public MachineProcess result() {
        return result;
    }

    /** 同じ動きを、続けて何回見つけたか（{@link #TIMES} まで）。 */
    public int seen() {
        return seen;
    }

    /** まだ決まらない理由（決まっていれば空の文）。 */
    public Component problem() {
        return problem;
    }

    private static long get(Map<FlowKey, Long> m, FlowKey k) {
        return m.getOrDefault(k, 0L);
    }

    /** NBT で数えた在庫での収支。 */
    private long net(FlowKey k, Point a, Point b) {
        return flow(k, a, b) + get(b.stock.saved(), k) - get(a.stock.saved(), k);
    }

    /** 2 通りの数え方のうち、作った物は少なく、使った物は多く見える方の収支。 */
    private long least(FlowKey k, Point a, Point b) {
        return Math.min(net(k, a, b), flow(k, a, b) + get(b.stock.seen(), k) - get(a.stock.seen(), k));
    }

    private static long flow(FlowKey k, Point a, Point b) {
        return get(b.out, k) - get(a.out, k) - (get(b.in, k) - get(a.in, k));
    }

    private Set<FlowKey> keys(Point a, Point b) {
        Set<FlowKey> out = new HashSet<>(b.in.keySet());
        out.addAll(b.out.keySet());
        for (Point p : List.of(a, b)) {
            out.addAll(p.stock.saved().keySet());
            out.addAll(p.stock.seen().keySet());
        }
        return out;
    }

    private void evaluate() {
        Point last = points.getLast();
        // 始めてから今までに使った物。どの工程にも、これが全部入っていなければならない（燃料は、たまにしか減らない）
        Map<FlowKey, Long> used = new HashMap<>();
        for (FlowKey k : keys(first, last)) {
            // ためてある電力は、始めは満タンで、動き出すと減るのがふつう。減り続けるかどうかは、区間ごとに見る
            if (k.kind() == FlowKey.Kind.POWER && !inFaces.containsKey(k)) continue;
            long n = least(k, first, last);
            // 口から数えた分だけが減って見えるのは、見えない倉庫へ移っただけかもしれない
            if (n < 0 && (inFaces.containsKey(k) || net(k, first, last) < 0)) used.put(k, -n);
        }
        if (last.out.isEmpty()) {
            problem = CompressText.NOTHING_OUT.with();
            return;
        }
        for (FlowKey k : used.keySet()) {
            if (!inFaces.containsKey(k)) {
                problem = CompressText.INSIDE_SHRINKS.with(k.name());
                result = null;
                return;
            }
        }
        drained = false;
        MachineProcess cycle = cycle(used);
        if (cycle != null) {
            result = cycle;
            problem = Component.empty();
        } else if (result == null || !result.exact()) {
            MachineProcess mean = mean(used);
            if (mean != null) {
                result = mean;
                problem = Component.empty();
            } else if (drained) {
                result = null;
                problem = CompressText.POWER_SHRINKS.with();
            } else if (result == null) {
                long parts = (last.tick - points.get(from()).tick) / MEAN_PART;
                problem = seen < 2 && parts > 0 ? CompressText.COMPARING_MEANS.with(Math.min(parts, TIMES - 1), TIMES) : CompressText.CONFIRMING_REPEAT.with(seen, TIMES);
            }
        }
    }

    /** 区間の始めに使える、最も古い控えの番号。 */
    private int from() {
        int i = 0;
        while (points.get(i).tick < windowStart) i++;
        return i;
    }

    /**
     * どの時点から測っても、同じ収支になる長さを探す。{@link #TIMES} 回続けば、割合も速さも正確に分かる。途中までの回数は {@link #seen} に残す。
     *
     * <p>隣り合う区間を比べるだけでは足りない。石炭のように、たまにまとめて減る物は、長さの違う区間にも、たまたま同じ回数入る。
     * 立ち上がりの途中で合うのを避けるため、最初の出力から今までの半分より長く続いていて、使った物をすべて含むことも求める。
     */
    private MachineProcess cycle(Map<FlowKey, Long> used) {
        int j = points.size() - 1, from = from();
        Point b = points.get(j);
        int span = (int) (Math.max(MIN_CYCLES_SPAN, (b.tick - firstOut) / 2) / STEP);
        Set<FlowKey> keys = keys(points.get(from), b);
        seen = 0;
        for (int len = 1; j - len >= from; len++) {
            Point m = points.get(j - len);
            Map<FlowKey, Long> want = new HashMap<>();
            for (FlowKey k : keys) want.put(k, net(k, m, b));
            if (used.keySet().stream().anyMatch(k -> want.getOrDefault(k, 0L) >= 0)) continue;
            boolean drains = drains(want.getOrDefault(FlowKey.POWER, 0L));
            if (want.entrySet().stream().noneMatch(e -> e.getValue() > 0 && outFaces.containsKey(e.getKey()))) continue;
            int need = Math.max(TIMES * len, span), have = len;
            while (have < need && j - have - 1 >= from && same(j - have - 1, len, want)) have++;
            if (have >= need && drains) {
                drained = true;
                return null;
            }
            if (have >= need) {
                seen = TIMES;
                return build(m, b, null, true);
            }
            seen = Math.max(seen, have * TIMES / need);
        }
        return null;
    }

    /** 口から入れていない電力が減っている。始めにためておいた分で動いているだけなので、続かない。 */
    private boolean drains(long power) {
        return power < 0 && !inFaces.containsKey(FlowKey.POWER);
    }

    private boolean same(int start, int len, Map<FlowKey, Long> want) {
        Point a = points.get(start), b = points.get(start + len);
        for (Map.Entry<FlowKey, Long> e : want.entrySet()) if (net(e.getKey(), a, b) != e.getValue()) return false;
        return true;
    }

    /** ぴったりのくり返しが見つからないとき: 同じ長さの区間を {@link #TIMES} 回続けて比べ、作る速さがそろっていれば、その平均。 */
    private MachineProcess mean(Map<FlowKey, Long> used) {
        int j = points.size() - 1, from = from(), part = (j - from) / TIMES;
        if (part * STEP < MEAN_PART) return null;
        Point[] at = new Point[TIMES + 1];
        for (int i = 0; i <= TIMES; i++) at[i] = points.get(j - (TIMES - i) * part);
        boolean any = false, down = true;
        for (int i = 0; i < TIMES; i++) down &= drains(least(FlowKey.POWER, at[i], at[i + 1]));
        if (down) {
            drained = true;
            return null;
        }
        // 個と mB と FE は足せないので、別々に比べる
        for (FlowKey.Kind kind : FlowKey.Kind.values()) {
            long[] made = new long[TIMES];
            long all = 0;
            for (FlowKey k : outFaces.keySet()) if (k.kind() == kind) for (int i = 0; i < TIMES; i++) made[i] += Math.max(0, least(k, at[i], at[i + 1]));
            for (long n : made) all += n;
            if (all == 0) continue;
            if (all < (long) MIN_COUNT * kind.grain) return null;
            any = true;
            for (int x = 0; x < TIMES; x++) for (int y = x + 1; y < TIMES; y++) {
                long both = made[x] + made[y];
                if (Math.abs(made[y] - made[x]) <= Math.max(DRIFT * both / 2, 2 * Math.sqrt((double) both * kind.grain))) continue;
                if (made[y] > made[x]) windowStart = at[y].tick; // まだ速くなっている途中
                return null;
            }
        }
        if (!any) return null;
        return build(at[0], at[TIMES], used, false);
    }

    /**
     * 平均のときは、作った数を 1σ（アイテムなら √個数）だけ少なく見る。乱数の工程で、運のよい測定が出るまで撮り直しても、得にならない。
     * 長く回すほど、本当の値に近づく。
     *
     * @param floor 使った物の下限の割合を決める、始めからの合計（平均のとき）。たまにしか減らない燃料を、少なく数えないため
     */
    private MachineProcess build(Point a, Point b, Map<FlowKey, Long> floor, boolean exact) {
        List<MachineProcess.Entry> needs = new ArrayList<>(), gives = new ArrayList<>();
        MachineProcess.Entry main = null; // 主な出力。アイテムがあれば、いちばん多いアイテム
        for (FlowKey k : keys(a, b)) {
            long n = exact ? net(k, a, b) : least(k, a, b);
            if (k.kind() == FlowKey.Kind.POWER) n = Math.min(n, flow(k, a, b)); // 電線の分を、何重にも数えていることがある
            if (n > 0 && outFaces.containsKey(k)) {
                long sure = exact ? n : n - (long) Math.ceil(Math.sqrt((double) n * k.kind().grain));
                if (sure > 0) gives.add(new MachineProcess.Entry(k, sure, outFaces.get(k)));
                if (main == null || k.isItem() && !main.key().isItem() || k.isItem() == main.key().isItem() && n > main.count()) main = new MachineProcess.Entry(k, n, Set.of());
            } else if (n < 0 && inFaces.containsKey(k)) {
                needs.add(new MachineProcess.Entry(k, -n, inFaces.get(k)));
            }
        }
        if (gives.isEmpty()) return null;
        long ticks = b.tick - a.tick;
        if (floor != null) {
            long allOut = Math.max(1, least(main.key(), first, b));
            for (Map.Entry<FlowKey, Long> e : floor.entrySet()) {
                long least = (long) Math.ceil((double) e.getValue() * main.count() / allOut);
                needs.removeIf(x -> x.key().equals(e.getKey()) && x.count() < least);
                if (needs.stream().noneMatch(x -> x.key().equals(e.getKey()))) needs.add(new MachineProcess.Entry(e.getKey(), least, inFaces.get(e.getKey())));
            }
        }
        Comparator<MachineProcess.Entry> order = Comparator.<MachineProcess.Entry, FlowKey.Kind>comparing(e -> e.key().kind()).thenComparing(e -> -e.count());
        needs.sort(order);
        gives.sort(order);
        return new MachineProcess(List.copyOf(needs), List.copyOf(gives), Math.min(main.count(), ticks), ticks, exact);
    }
}
