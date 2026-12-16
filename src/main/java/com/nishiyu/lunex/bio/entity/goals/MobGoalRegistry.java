package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition.Args;
import com.nishiyu.lunex.bio.entity.goals.BehaviorGoals.*;
import net.minecraft.world.entity.ai.goal.Goal;
import org.jetbrains.annotations.Nullable;

import java.util.*;

import static com.nishiyu.lunex.bio.entity.goals.GoalDefinition.*;

/**
 * 名前付きの AI Goal（ビヘイビア・{@code mob.addGoal} から使う）の登録簿。
 * <ul>
 *   <li><b>プリセット</b>: 部品（{@link GoalComponentRegistry}）の組み合わせを {@link GoalDefinition} として宣言する純データ。
 *       モブ無しで組み立てられるため、部品名・必須引数の整合を単体テストで検査できる（{@code GoalComponentIntegrityTest}）。</li>
 *   <li><b>Java Goal</b>: 部品では表せない状態機械（{@link BehaviorGoals}）。</li>
 * </ul>
 * 引数 {@code options} は呼び出し元で Java 側へ複製済みの {@link Args}（Lua テーブルは渡さない。決定 LG）。
 */
public final class MobGoalRegistry {

    @FunctionalInterface
    public interface PresetFactory {
        GoalDefinition build(double speed, Args options);
    }

    @FunctionalInterface
    public interface GoalFactory {
        Goal create(CustomBioMobEntity mob, double speed, Args options);
    }

    private static final Map<String, PresetFactory> PRESETS = new LinkedHashMap<>();
    private static final Map<String, GoalFactory> JAVA_GOALS = new LinkedHashMap<>();

    static {
        // --- Lua 制御モブ: mob.moveTo(x, y, z) の目的地へ向かう（目的地は mob.stop() まで保持する） ---
        preset("MachineMove", (speed, o) -> builder()
                .canUse(cond("TargetBlock.IsSet"))
                .tick(act("Move.ToTargetBlock", "speed", speed, "distance", 1.0))
                .build());

        // --- フォロワー (Follow Player) ---
        preset("FollowPlayer", (speed, o) -> {
            double startDist = o.num("startDist", 10.0);
            double stopDist = o.num("stopDist", 2.0);
            return builder()
                    .canUse(cond("System.IsEntityNear", "entityId", "minecraft:player", "distance", startDist))
                    .tick(act("TargetEntity.FindAndTarget", "entityId", "minecraft:player", "radius", startDist), not("TargetEntity.IsSet"))
                    .tick(act("Look.AtTargetEntity"), cond("TargetEntity.IsSet"))
                    .tick(act("Move.ToTargetEntity", "speed", speed, "distance", stopDist), cond("TargetEntity.IsSet"))
                    .tick(act("TargetEntity.ClearTarget"), cond("TargetEntity.IsSet"), not("TargetEntity.IsNear", "distance", startDist * 2.0))
                    .build();
        });

        // --- アイテム回収 (Pickup Item) ---
        preset("PickupItem", (speed, o) -> {
            double range = o.num("searchRange", 8.0);
            return builder()
                    .canUse(cond("System.IsEntityNear", "entityId", "minecraft:item", "distance", range))
                    .tick(act("TargetEntity.FindAndTarget", "entityId", "minecraft:item", "radius", range), not("TargetEntity.IsSet"))
                    .tick(act("Move.ToTargetEntity", "speed", speed, "distance", 1.0), cond("TargetEntity.IsSet"))
                    .tick(act("TargetEntity.PickUpItem"), cond("TargetEntity.IsSet"), cond("TargetEntity.IsNear", "distance", 2.0))
                    .tick(act("TargetEntity.ClearTarget"), cond("TargetEntity.IsSet"), not("TargetEntity.IsAlive"))
                    .build();
        });

        // --- 農業 (Farming) ---
        preset("Farming", (speed, o) -> harvest(speed, o, "minecraft:wheat", 1.5, 2.0));

        // --- 伐採 (Lumberjack) ---
        preset("Lumberjack", (speed, o) -> harvest(speed, o, "minecraft:oak_log", 2.0, 3.0));

        // --- 繁殖 (Breeder) ---
        preset("Breeder", (speed, o) -> {
            double range = o.num("searchRange", 10.0);
            return builder()
                    .canUse(cond("System.IsEntityNear", "entityId", "minecraft:cow", "distance", range))
                    .tick(act("TargetEntity.FindAndTarget", "entityId", "minecraft:cow", "radius", range), not("TargetEntity.IsSet"))
                    .tick(act("Move.ToTargetEntity", "speed", speed, "distance", 2.0), cond("TargetEntity.IsSet"))
                    .tick(act("TargetEntity.BreedAnimal"), cond("TargetEntity.IsSet"), cond("TargetEntity.IsNear", "distance", 3.0))
                    .tick(act("TargetEntity.ClearTarget"), cond("TargetEntity.IsSet"), cond("System.RandomChance", "chance", 0.05))
                    .build();
        });

        // --- バニラの攻撃対象・状態機械を使う Goal ---
        javaGoal("LoyalTarget", (mob, speed, o) -> new LoyalGuardGoal(mob));
        javaGoal("HitAndRun", (mob, speed, o) -> new HitAndRunGoal(mob, o.num("approachSpeed", speed), o.num("fleeSpeed", speed * 1.5)));
        javaGoal("RangedAttack", (mob, speed, o) -> new RangedAttackGoal(mob, speed));
        javaGoal("Kamikaze", (mob, speed, o) -> new KamikazeGoal(mob, speed));
        javaGoal("PlaceTorch", (mob, speed, o) -> new PlaceTorchGoal(mob));
        javaGoal("Fisher", (mob, speed, o) -> new FisherGoal(mob, speed));
    }

    /** 指定ブロックを探して近づき、壊す（農業・伐採）。 */
    private static GoalDefinition harvest(double speed, Args o, String blockId, double approach, double reach) {
        int range = o.integer("searchRange", 8);
        return builder()
                .canUse(cond("System.IsBlockNear", "blockId", blockId, "distance", range))
                .tick(act("TargetBlock.FindAndTarget", "blockId", blockId, "radius", range), not("TargetBlock.IsSet"))
                .tick(act("Move.ToTargetBlock", "speed", speed, "distance", approach), cond("TargetBlock.IsSet"))
                .tick(act("TargetBlock.Break"), cond("TargetBlock.IsSet"), cond("TargetBlock.IsNear", "distance", reach))
                .tick(act("TargetBlock.ClearTarget"), cond("TargetBlock.IsSet"), cond("TargetBlock.IsType", "blockId", "minecraft:air"))
                .build();
    }

    private MobGoalRegistry() {
    }

    public static void preset(String name, PresetFactory factory) {
        if (PRESETS.containsKey(name) || JAVA_GOALS.containsKey(name)) throw new IllegalStateException("重複した Goal 名: " + name);
        PRESETS.put(name, factory);
    }

    public static void javaGoal(String name, GoalFactory factory) {
        if (PRESETS.containsKey(name) || JAVA_GOALS.containsKey(name)) throw new IllegalStateException("重複した Goal 名: " + name);
        JAVA_GOALS.put(name, factory);
    }

    public static boolean exists(String name) {
        return PRESETS.containsKey(name) || JAVA_GOALS.containsKey(name);
    }

    public static Set<String> presetNames() {
        return Collections.unmodifiableSet(PRESETS.keySet());
    }

    public static Set<String> javaGoalNames() {
        return Collections.unmodifiableSet(JAVA_GOALS.keySet());
    }

    /** プリセットの定義（モブ不要）。未登録なら null。 */
    @Nullable
    public static GoalDefinition buildPreset(String name, double speed, Args options) {
        PresetFactory f = PRESETS.get(name);
        return f == null ? null : f.build(speed, options);
    }

    /**
     * 名前付き Goal を生成する。未登録の名前は WARN を出して null を返す（決定 LH: 黙って捨てない・NPE で落とさない）。
     * メインスレッドから呼ぶ。
     */
    @Nullable
    public static Goal createGoal(String name, CustomBioMobEntity mob, double speed, Args options) {
        GoalDefinition def = buildPreset(name, speed, options);
        if (def != null) return new DynamicComponentGoal(mob, def, name);
        GoalFactory f = JAVA_GOALS.get(name);
        if (f != null) return f.create(mob, speed, options);
        Lunex.LOGGER.warn("[BioMob] 未登録の AI Goal: {}（モブ {}）", name, mob.getUUID());
        return null;
    }

    /** 攻撃対象を選ぶ Goal（targetSelector へ入れる）か。 */
    public static boolean isTargetGoal(Goal goal) {
        return goal.getFlags().contains(Goal.Flag.TARGET);
    }
}
