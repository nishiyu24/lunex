package com.nishiyu.lunex.bio.entity.grid;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * グリッド移動・旋回 1 回分の補間状態（サーバー tick 駆動）。
 * <p>
 * 位置と Y 回転角を ease-in-out（サイン補間）で {@code from} → {@code to} へ動かす。
 * ワールドへの依存を持たないため単体テスト可能。
 */
public final class GridMotion {

    private final Vec3 from;
    private final Vec3 to;
    private final float fromYaw;
    private final float yawDelta;
    private final int totalTicks;
    private int elapsedTicks;

    public GridMotion(Vec3 from, Vec3 to, float fromYaw, float toYaw, int totalTicks) {
        this.from = from;
        this.to = to;
        this.fromYaw = fromYaw;
        this.yawDelta = Mth.wrapDegrees(toYaw - fromYaw);
        this.totalTicks = Math.max(1, totalTicks);
    }

    /** 1 tick 進める。 */
    public void tick() {
        if (this.elapsedTicks < this.totalTicks) this.elapsedTicks++;
    }

    public boolean isDone() {
        return this.elapsedTicks >= this.totalTicks;
    }

    /** 0..1 の線形進捗。 */
    public float linearProgress() {
        return (float) this.elapsedTicks / this.totalTicks;
    }

    /** 0..1 の ease-in-out 進捗。 */
    public float easedProgress() {
        return ease(linearProgress());
    }

    public Vec3 position() {
        return this.from.lerp(this.to, easedProgress());
    }

    public float yaw() {
        return this.fromYaw + this.yawDelta * easedProgress();
    }

    public Vec3 target() {
        return this.to;
    }

    public float targetYaw() {
        return this.fromYaw + this.yawDelta;
    }

    public int totalTicks() {
        return this.totalTicks;
    }

    static float ease(float t) {
        float clamped = Mth.clamp(t, 0.0f, 1.0f);
        return (float) (0.5 - 0.5 * Math.cos(clamped * Math.PI));
    }
}
