package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.common.Config;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;

/**
 * 経路計算の開始数の予算（COMPILATION_SPEC §10.5 PE-1）。ディメンションごとに 1 tick あたりの開始数を
 * {@code bioPathStartsPerTick}（既定 {@value #DEFAULT_STARTS_PER_TICK}）までに制限する。メインスレッド専用。
 * <ul>
 *   <li>待ち行列が空で予算が残っていれば、要求したその場で始める（負荷が低いときは PT と同じ時刻に始まる）</li>
 *   <li>超えた要求は待ち行列に入り、次の tick の初め（{@link LevelTickEvent.Pre}）に<b>最寄りのプレイヤーに近い個体から</b>始める。
 *       待った tick 数だけ順位を繰り上げる（{@link Queue#AGING} ブロック／tick）ので、遠い個体もいずれ処理される</li>
 *   <li>同じ持ち主（行動の葉）の新しい要求は、待っている古い要求を置き換える（無効な旧経路を捨てる）。
 *       葉の終了・中断（{@link #cancel}）と個体の除去（{@link #cancelAll}）で予約を消す</li>
 * </ul>
 * 開始数を制限しても、1 回の経路計算の時間は制限できない。最長時間・待ち行列長・最大の待ち tick は {@link BrainMetrics} に記録する。
 */
public final class PathBudget {

    private PathBudget() {
    }

    public static final int DEFAULT_STARTS_PER_TICK = 8;

    private static final Map<Level, Queue> QUEUES = new WeakHashMap<>();

    /** {@code Lunex} のコンストラクタから 1 回呼ぶ。 */
    public static void register() {
        NeoForge.EVENT_BUS.addListener((LevelTickEvent.Pre e) -> {
            if (e.getLevel() instanceof ServerLevel level) {
                Queue q = QUEUES.get(level);
                if (q != null) q.beginTick(level.getGameTime(), startsPerTick());
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> QUEUES.clear());
    }

    /** 設定の開始数（設定未ロード時は既定値）。 */
    public static int startsPerTick() {
        try {
            return Config.BIO_PATH_STARTS_PER_TICK.get();
        } catch (IllegalStateException | NullPointerException e) {
            return DEFAULT_STARTS_PER_TICK;
        }
    }

    private static Queue queue(Level level) {
        return QUEUES.computeIfAbsent(level, l -> new Queue());
    }

    /** エンティティへの経路を要求する。{@code owner} は要求した葉（同じ持ち主の待っている要求を置き換える）。 */
    public static Request request(Mob mob, Object owner, Entity target, double speed) {
        return submit(mob, owner, () -> mob.getNavigation().moveTo(target, speed));
    }

    /** 座標への経路を要求する。 */
    public static Request request(Mob mob, Object owner, double x, double y, double z, double speed) {
        return submit(mob, owner, () -> mob.getNavigation().moveTo(x, y, z, speed));
    }

    private static Request submit(Mob mob, Object owner, BooleanSupplier start) {
        Level level = mob.level();
        Queue q = queue(level);
        return q.submit(mob, owner, () -> distanceToNearestPlayer(mob), () -> !mob.isRemoved() && mob.isAlive(), start, level.getGameTime());
    }

    private static double distanceToNearestPlayer(Mob mob) {
        Player p = mob.level().getNearestPlayer(mob, -1);
        return p == null ? Double.POSITIVE_INFINITY : Math.sqrt(mob.distanceToSqr(p));
    }

    /** 待っている要求を取り消す（始まった経路はそのまま。止めるのは葉の役目）。 */
    public static void cancel(@Nullable Request request) {
        if (request != null) request.cancel();
    }

    /** 個体の待っている要求をすべて取り消す（除去・アンロード時）。 */
    public static void cancelAll(Mob mob) {
        Queue q = QUEUES.get(mob.level());
        if (q != null) q.cancelMob(mob);
    }

    /** 個体の待っている要求の数（テスト・診断用）。 */
    public static int pendingFor(Mob mob) {
        Queue q = QUEUES.get(mob.level());
        return q == null ? 0 : q.pendingFor(mob);
    }

    /** 待ち行列の長さ（テスト・診断用）。 */
    public static int pending(Level level) {
        Queue q = QUEUES.get(level);
        return q == null ? 0 : q.size();
    }

    // ==========================================
    // 要求
    // ==========================================

    /** 経路の要求。 */
    public static final class Request {
        public enum State {
            /** 待ち行列にいる。 */
            PENDING,
            /** 経路計算を行った（{@link #ok()} が結果）。 */
            STARTED,
            /** 取り消された（置き換え・終了・除去）。 */
            CANCELLED
        }

        final Object mob;
        final Object owner;
        final DoubleSupplier distance;
        final BooleanSupplier valid;
        final BooleanSupplier start;
        final long requestedAt;
        private State state = State.PENDING;
        private boolean ok;
        @Nullable
        private Queue queue;

        Request(Object mob, Object owner, DoubleSupplier distance, BooleanSupplier valid, BooleanSupplier start, long requestedAt) {
            this.mob = mob;
            this.owner = owner;
            this.distance = distance;
            this.valid = valid;
            this.start = start;
            this.requestedAt = requestedAt;
        }

        public State state() {
            return state;
        }

        public boolean pending() {
            return state == State.PENDING;
        }

        public boolean started() {
            return state == State.STARTED;
        }

        /** 経路が見つかった（{@link #started()} のときだけ意味がある）。 */
        public boolean ok() {
            return state == State.STARTED && ok;
        }

        public void cancel() {
            if (state != State.PENDING) return;
            state = State.CANCELLED;
            if (queue != null) queue.remove(this);
        }

        void run() {
            long t0 = BrainMetrics.on ? System.nanoTime() : 0;
            boolean result;
            try {
                result = start.getAsBoolean();
            } finally {
                if (BrainMetrics.on) BrainMetrics.pathStart(System.nanoTime() - t0);
            }
            ok = result;
            state = State.STARTED;
        }
    }

    // ==========================================
    // 待ち行列（ワールドに依存しない。単体テストで網羅する）
    // ==========================================

    /** 1 ディメンションの待ち行列と、その tick に使った開始数。 */
    public static final class Queue {
        /** 1 tick 待つごとに繰り上げる距離（ブロック）。 */
        public static final double AGING = 2.0;
        /** 距離の上限（プレイヤーがいない・遠いときもこの距離として並べる）。 */
        public static final double DISTANCE_CAP = 256.0;

        private final List<Request> pending = new ArrayList<>();
        private int limit = DEFAULT_STARTS_PER_TICK;
        private int started;

        /** tick の初め: 開始数を戻し、待ち行列から予算の分だけ始める。 */
        public void beginTick(long now, int startsPerTick) {
            limit = Math.max(1, startsPerTick);
            started = 0;
            pending.removeIf(r -> {
                if (r.valid.getAsBoolean()) return false;
                r.state = Request.State.CANCELLED;
                return true;
            });
            int maxWait = 0;
            for (Request r : pending) maxWait = (int) Math.max(maxWait, now - r.requestedAt);
            if (BrainMetrics.on) BrainMetrics.pathQueue(pending.size(), maxWait);
            if (pending.isEmpty()) return;
            List<Request> order = new ArrayList<>(pending);
            Map<Request, Double> score = new IdentityHashMap<>();
            for (Request r : order) {
                double d = Math.min(r.distance.getAsDouble(), DISTANCE_CAP);
                score.put(r, d - AGING * (now - r.requestedAt));
            }
            // 点数の低い順（近い・長く待った）。同点は要求の古い順
            order.sort(Comparator.<Request>comparingDouble(score::get).thenComparingLong(r -> r.requestedAt));
            for (Request r : order) {
                if (started >= limit) break;
                pending.remove(r);
                started++;
                r.run();
            }
        }

        /** 要求を受け付ける。待ち行列が空で予算が残っていればその場で始める。 */
        public Request submit(Object mob, Object owner, DoubleSupplier distance, BooleanSupplier valid, BooleanSupplier start, long now) {
            // 開始数を戻すのは beginTick だけ。ゲーム時刻は LevelTickEvent.Pre の後（エンティティの tick の前）に進むため、
            // 時刻の違いで戻すと 1 tick に上限の 2 倍まで始まってしまう（PE-1 の計測で判明）
            for (Request old : new ArrayList<>(pending)) {
                if (old.owner == owner) old.cancel();
            }
            Request r = new Request(mob, owner, distance, valid, start, now);
            if (pending.isEmpty() && started < limit) {
                started++;
                r.run();
                return r;
            }
            r.queue = this;
            pending.add(r);
            return r;
        }

        void remove(Request r) {
            pending.remove(r);
        }

        public void cancelMob(Object mob) {
            for (Request r : new ArrayList<>(pending)) {
                if (r.mob == mob) r.cancel();
            }
        }

        public int size() {
            return pending.size();
        }

        public int pendingFor(Object mob) {
            int n = 0;
            for (Request r : pending) if (r.mob == mob) n++;
            return n;
        }

        /** この tick に始めた数（テスト用）。 */
        public int startedThisTick() {
            return started;
        }
    }
}
