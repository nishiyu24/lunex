package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.script.lang.run.HostValue;

/**
 * AI のスクリプトに渡すエンティティの取っ手（PE-5。{@code Entity}・{@code Player}・{@code Mob}）。
 * <p>
 * スクリプトはワーカーのスレッドで動くので、ワールドのエンティティを直接読まない。主スレッドが tick ごとに写し（種類・体力・いるか）を更新し、
 * スクリプトは写しだけを読む（{@link MobAi} が更新する）。{@code ==} は UUID で比べる。保存するのは型と UUID だけで、
 * 復元した取っ手は次の tick に主スレッドが見つけ直す（それまでは {@link #present()} が偽）。
 * <p>
 * 写しのフィールドは主スレッドだけが書き、ワーカーは並列の区間（{@link AiRunner}）の中でだけ読む。区間の開始と終了で
 * 前後関係ができるので volatile は要らない。
 */
public final class EntityRef implements HostValue {

    private final String hostType;
    private final String uuid;

    // ---- 写し（主スレッドが書く） ----
    private String entityType = "";
    private double health;
    private boolean present;
    /** ワールドのエンティティ（主スレッドだけが触る。保存しない）。 */
    private Object live;
    /** 最後にスクリプトが読んだ・受け取った時刻（使われていない取っ手を写しの更新から外す）。 */
    long touchedAt;

    public EntityRef(String hostType, String uuid) {
        this.hostType = hostType;
        this.uuid = uuid;
    }

    @Override
    public String hostType() {
        return hostType;
    }

    @Override
    public String hostId() {
        return uuid;
    }

    /** エンティティの種類の ID（{@code minecraft:zombie}）。まだ見つけていなければ空。 */
    public String entityType() {
        return entityType;
    }

    /** 体力。消えた・死んだら 0。 */
    public double health() {
        return health;
    }

    /** ワールドにいて生きている（写しの時点）。 */
    public boolean present() {
        return present;
    }

    public Object live() {
        return live;
    }

    /** 写しを更新する（主スレッド）。値が変わったら true。 */
    public boolean update(Object live, String entityType, double health, boolean present) {
        this.live = live;
        boolean changed = present != this.present || health != this.health || !entityType.equals(this.entityType);
        this.entityType = entityType;
        this.health = present ? health : 0;
        this.present = present;
        return changed;
    }

    @Override
    public String toString() {
        return hostType + "(" + uuid + ")";
    }
}
