package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.script.lang.run.HostValue;

/**
 * AI のスクリプトに渡すエンティティの取っ手（PE-5。{@code Entity}・{@code Player}・{@code Mob}）。
 * <p>
 * スクリプトはワーカーのスレッドで動くので、ワールドのエンティティを直接読まない。主スレッドが tick ごとに写し（種類・体力・位置・名前・いるか）を更新し、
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
    private int x;
    private int y;
    private int z;
    /** プレイヤーの名前（知らなければ空。一度分かれば、いなくなっても残す）。 */
    private String name = "";
    /** 名前を調べたか（知らない人を毎 tick 調べない）。 */
    private boolean nameChecked;
    /** ワールドのエンティティ（主スレッドだけが触る。保存しない）。 */
    private Object live;
    /** 最後にスクリプトが読んだ・受け取った時刻（使われていない取っ手を写しの更新から外す）。 */
    long touchedAt;
    /** 最後に条件が読んだ計算の番号（条件が使っている取っ手は、値が変わるまで何 tick でも写しを更新し続ける）。 */
    long condPass = -1;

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

    /** ブロックの位置の X（{@link #present()} のときだけ意味がある）。 */
    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int z() {
        return z;
    }

    /** プレイヤーの名前（{@code Player} だけ。知らなければ空）。 */
    public String name() {
        return name;
    }

    public boolean nameChecked() {
        return nameChecked;
    }

    /** 名前を写す（主スレッド。空なら、調べたことだけを覚える）。 */
    public void name(String value) {
        nameChecked = true;
        if (!value.isEmpty()) name = value;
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

    /**
     * 位置を写す（主スレッド）。{@link #update} と違い、変わったことを知らせない。動くたびに条件を計算し直すと、
     * 全個体が毎 tick 動くため（距離の条件は {@code mob.Near}）。
     */
    public void moveTo(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    @Override
    public String toString() {
        return hostType + "(" + uuid + ")";
    }
}
