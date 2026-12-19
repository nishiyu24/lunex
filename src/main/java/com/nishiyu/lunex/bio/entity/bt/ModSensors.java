package com.nishiyu.lunex.bio.entity.bt;

import static com.nishiyu.lunex.common.registry.ModRegistries.SENSORS;

/**
 * Lunex 本体のセンサーの種類（レジストリ {@code lunex:sensor}。COMPILATION_SPEC §10.5 PE-2）。
 * <p>
 * 間隔は「評価の間に値の変化を見回る間隔」。評価のときは間隔によらず今の値を読む。周辺の探索は、間隔とは別に
 * {@link BtSensing#SEARCH_INTERVAL} ごと（モブごとに位相をずらす）に行い、間の見回りは前回の結果が有効かだけを確かめる。
 */
public final class ModSensors {

    private ModSensors() {
    }

    static void bootstrap() {
    }

    private static SensorSpec.Ref sensor(String path, int interval, boolean hysteresis, String ja, String en) {
        return SensorSpec.register(SENSORS, path, SensorSpec.of(interval, hysteresis, ja, en));
    }

    public static final SensorSpec.Ref MEMORY = sensor("memory", 1, false,
            "記憶の値（キーの値と、消えた・死んだエンティティ）", "A memory value (the key's value; removed or dead entities count as none)");
    public static final SensorSpec.Ref ENTITY = sensor("entity", 1, false,
            "周辺の見えている最も近いエンティティ（探索は 20 tick ごと、間は有効かだけを確かめる）",
            "The nearest visible entity around (searched every 20 ticks; validity checked in between)");
    public static final SensorSpec.Ref THREAT = sensor("threat", 1, false,
            "主人（最寄りのプレイヤー）を脅かす相手（10 tick ごとに確かめる）", "A threat to the nearest player (checked every 10 ticks)");
    public static final SensorSpec.Ref HURT = sensor("hurt", 1, false,
            "最後に攻撃してきた相手と、その時刻からの経過", "The last attacker and the time since");
    public static final SensorSpec.Ref DISTANCE = sensor("distance", 1, true,
            "記憶のエンティティ・ブロックまでの距離（境界の 0.5 ブロック外まで内側とみなす）",
            "Distance to the entity or block in memory (stays inside until 0.5 blocks past the boundary)");
    public static final SensorSpec.Ref SIGHT = sensor("sight", 5, false,
            "記憶のエンティティが見えているか（視線判定のため 5 tick ごと）", "Whether the entity in memory is in sight (every 5 ticks: ray casts)");
    public static final SensorSpec.Ref HEALTH = sensor("health", 1, true,
            "体力の割合（境界の 2% 上まで下回っているとみなす）", "Health ratio (stays below until 2% above the boundary)");
    public static final SensorSpec.Ref STATE = sensor("state", 1, false,
            "自身の状態（水中・接地・燃焼・ポーション効果）", "The mob's own state (in water, on ground, burning, potion effects)");
    public static final SensorSpec.Ref INVENTORY = sensor("inventory", 1, false,
            "インベントリの個数", "Item counts in the inventory");
    public static final SensorSpec.Ref LIGHT = sensor("light", 5, true,
            "足元の明るさ（境界の 1 段上まで暗いとみなす。5 tick ごと）", "Light level at the feet (stays dark until one level above the boundary; every 5 ticks)");
    public static final SensorSpec.Ref TIME = sensor("time", 20, false,
            "昼か夜か・1 日の時刻（20 tick ごと）", "Day or night, and the time of day (every 20 ticks)");
    public static final SensorSpec.Ref BLOCK = sensor("block", 1, false,
            "周辺のブロックの有無（数 tick に分けて探索し、20 tick ごとに更新）", "Whether a block exists around (searched over several ticks; refreshed every 20 ticks)");
    public static final SensorSpec.Ref CONTAINER = sensor("container", 10, false,
            "記憶の位置の容器の中身（10 tick ごと）", "Contents of the container at a memory position (every 10 ticks)");
    public static final SensorSpec.Ref TARGET = sensor("target", 1, false,
            "記憶のエンティティ・ブロックの種類", "The type of the entity or block in memory");
}
