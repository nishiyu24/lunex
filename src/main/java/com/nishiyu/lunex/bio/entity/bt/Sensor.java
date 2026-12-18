package com.nishiyu.lunex.bio.entity.bt;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.Function;

/**
 * センサー（COMPILATION_SPEC §10.5 PE-2）。条件の葉が読む値の出どころ。
 * <p>
 * 条件はセンサーの値だけから結果を決める（{@link BtNode.Context#sense}）。イベント駆動の評価（{@link BtRunner}）は、評価の間も
 * 読まれたセンサーを {@link #interval()} ごとに読み直し、評価のときの値と変わったときだけ木を評価し直す。
 * <p>
 * 値は 1 tick に 1 度だけ計算する（{@link #read}。評価と見回りが同じ tick に読んでも二重に探索しない）。
 * 周辺の探索のような重い処理は、センサーの中で位相をずらした間隔で行い、間の tick は前回の結果が有効かだけを確かめる。
 * 境界の往復（距離・体力・明るさ）は、センサーが履歴（{@link Hysteresis}）を持って抑える。
 * <p>
 * センサーはノードと同じくモブ 1 体の木 1 つにつき 1 つ（状態を持ってよい）。種類の宣言はレジストリ {@code lunex:sensor}（{@link SensorSpec}）。
 */
public abstract class Sensor {

    private final String kind;
    private final int interval;
    private int sampledAt = Integer.MIN_VALUE;
    @Nullable
    private Object cached;

    /**
     * @param kind     種類（{@code lunex:entity} などの宣言の ID。計測・表示用）
     * @param interval 見回りの間隔（tick。1 で毎 tick）
     */
    protected Sensor(String kind, int interval) {
        this.kind = kind;
        this.interval = Math.max(1, interval);
    }

    protected Sensor(SensorSpec.Ref kind) {
        this(kind.id(), kind.get().interval());
    }

    public final String kind() {
        return kind;
    }

    public final int interval() {
        return interval;
    }

    /** 今の値（この tick にまだ計算していなければ計算する）。 */
    @Nullable
    public final Object read(BtNode.Context ctx) {
        int now = ctx.now();
        if (sampledAt != now) {
            cached = sample(ctx);
            sampledAt = now;
        }
        return cached;
    }

    /** 値を計算する（1 tick に 1 回まで呼ばれる）。 */
    @Nullable
    protected abstract Object sample(BtNode.Context ctx);

    /** 2 つの値を同じとみなすか（エンティティは同一性、それ以外は equals）。 */
    public boolean same(@Nullable Object a, @Nullable Object b) {
        if (a instanceof net.minecraft.world.entity.Entity || b instanceof net.minecraft.world.entity.Entity) return a == b;
        return Objects.equals(a, b);
    }

    /** 関数から作るセンサー（単体テスト・アドオン用）。 */
    public static Sensor of(String kind, int interval, Function<BtNode.Context, Object> sample) {
        return new Sensor(kind, interval) {
            @Override
            protected Object sample(BtNode.Context ctx) {
                return sample.apply(ctx);
            }
        };
    }

    @Override
    public String toString() {
        return kind;
    }

    /**
     * 境界の往復を抑える判定。{@code enter} を満たした時点で真になり、{@code leave} を満たすまで真のまま
     * （例: 距離 3 以内で真、3.5 を超えたら偽）。
     */
    public static final class Hysteresis {
        private boolean on;

        /**
         * @param enter 偽から真に変わる条件
         * @param stay  真のまま留まる条件（{@code enter} より広い）
         */
        public boolean update(boolean enter, boolean stay) {
            on = on ? stay : enter;
            return on;
        }
    }
}
