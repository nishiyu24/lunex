package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.bio.entity.goals.BehaviorGoals.*;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Params;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.neoforged.neoforge.registries.DeferredHolder;

import static com.nishiyu.lunex.bio.entity.goals.GoalActions.*;
import static com.nishiyu.lunex.bio.entity.goals.GoalConditions.*;
import static com.nishiyu.lunex.lua.LuaSchema.LuaType.NUM;

/**
 * Lunex 本体の名前付き AI Goal の宣言（レジストリ {@code lunex:goal_preset}。COMPILATION_SPEC §10.5 PX-4）。
 * 部品は名前の文字列ではなく宣言定数（{@link GoalConditions} / {@link GoalActions}）で参照する。
 */
public final class GoalPresets {

    private GoalPresets() {
    }

    /** {@code ModRegistries#register} から呼ばれ、このクラスの宣言を DeferredRegister へ載せる。 */
    public static void bootstrap() {
    }

    private static final String PLAYER = "minecraft:player";
    private static final String ITEM = "minecraft:item";
    private static final String COW = "minecraft:cow";

    private static DeferredHolder<GoalPresetSpec, GoalPresetSpec> preset(GoalPresetSpec.Builder builder) {
        GoalPresetSpec spec = builder.build();
        return ModRegistries.GOAL_PRESETS.register(GoalPresetSpec.pathOf(spec.name()), () -> spec);
    }

    private static GoalPresetSpec.Builder p(String name) {
        return GoalPresetSpec.builder(name);
    }

    /** Lua 制御モブ: {@code mob.moveTo(x, y, z)} の目的地へ向かう（目的地は {@code mob.stop()} まで保持する）。 */
    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> MACHINE_MOVE = preset(p("MachineMove")
            .describe("Lua 制御モブが目的地へ向かう", "Moves a Lua-controlled mob to its destination")
            .define((speed, o) -> GoalDefinition.builder()
                    .canUse(TARGET_BLOCK_IS_SET.with())
                    .tick(MOVE_TO_TARGET_BLOCK.with("speed", speed, "distance", 1.0))
                    .build()));

    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> FOLLOW_PLAYER = preset(p("FollowPlayer")
            .option("startDist", NUM, 10.0).option("stopDist", NUM, 2.0)
            .describe("プレイヤーに追従する", "Follows the player")
            .define((speed, o) -> {
                double startDist = o.num("startDist");
                double stopDist = o.num("stopDist");
                // プレイヤーが stopDist より離れているときだけ動く。そばにいる間は移動を手放し、他のビヘイビア（収集・伐採など）に譲る
                return GoalDefinition.builder()
                        .canUse(SYSTEM_IS_ENTITY_NEAR.with("entityId", PLAYER, "distance", startDist),
                                SYSTEM_IS_ENTITY_NEAR.not("entityId", PLAYER, "distance", stopDist))
                        .tick(TARGET_ENTITY_FIND_AND_TARGET.with("entityId", PLAYER, "radius", startDist), TARGET_ENTITY_IS_TYPE.not("entityId", PLAYER))
                        .tick(LOOK_AT_TARGET_ENTITY.with(), TARGET_ENTITY_IS_TYPE.with("entityId", PLAYER))
                        .tick(MOVE_TO_TARGET_ENTITY.with("speed", speed, "distance", stopDist), TARGET_ENTITY_IS_TYPE.with("entityId", PLAYER))
                        .build();
            }));

    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> PICKUP_ITEM = preset(p("PickupItem")
            .option("searchRange", NUM, 8.0)
            .describe("近くのアイテムを拾う", "Picks up nearby items")
            .define((speed, o) -> {
                double range = o.num("searchRange");
                return GoalDefinition.builder()
                        .canUse(SYSTEM_IS_ENTITY_NEAR.with("entityId", "minecraft:item", "distance", range))
                        .tick(TARGET_ENTITY_FIND_AND_TARGET.with("entityId", ITEM, "radius", range), TARGET_ENTITY_IS_TYPE.not("entityId", ITEM))
                        .tick(MOVE_TO_TARGET_ENTITY.with("speed", speed, "distance", 1.0), TARGET_ENTITY_IS_TYPE.with("entityId", ITEM))
                        .tick(TARGET_ENTITY_PICK_UP_ITEM.with(), TARGET_ENTITY_IS_TYPE.with("entityId", ITEM), TARGET_ENTITY_IS_NEAR.with("distance", 2.0))
                        .tick(TARGET_ENTITY_CLEAR_TARGET.with(), TARGET_ENTITY_IS_TYPE.with("entityId", ITEM), TARGET_ENTITY_IS_ALIVE.not())
                        .build();
            }));

    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> FARMING = preset(p("Farming")
            .option("searchRange", NUM, 8.0)
            .describe("小麦を探して収穫する", "Finds and harvests wheat")
            .define((speed, o) -> harvest(speed, o, "minecraft:wheat", 1.5, 2.0)));

    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> LUMBERJACK = preset(p("Lumberjack")
            .option("searchRange", NUM, 8.0)
            .describe("オークの原木を探して伐採する", "Finds and chops oak logs")
            .define((speed, o) -> harvest(speed, o, "minecraft:oak_log", 2.0, 3.0)));

    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> BREEDER = preset(p("Breeder")
            .option("searchRange", NUM, 10.0)
            .describe("牛に餌を与えて繁殖させる", "Feeds cows to breed them")
            .define((speed, o) -> {
                double range = o.num("searchRange");
                return GoalDefinition.builder()
                        .canUse(SYSTEM_IS_ENTITY_NEAR.with("entityId", "minecraft:cow", "distance", range))
                        .tick(TARGET_ENTITY_FIND_AND_TARGET.with("entityId", COW, "radius", range), TARGET_ENTITY_IS_TYPE.not("entityId", COW))
                        .tick(MOVE_TO_TARGET_ENTITY.with("speed", speed, "distance", 2.0), TARGET_ENTITY_IS_TYPE.with("entityId", COW))
                        .tick(TARGET_ENTITY_BREED_ANIMAL.with(), TARGET_ENTITY_IS_TYPE.with("entityId", COW), TARGET_ENTITY_IS_NEAR.with("distance", 3.0))
                        .tick(TARGET_ENTITY_CLEAR_TARGET.with(), TARGET_ENTITY_IS_TYPE.with("entityId", COW), SYSTEM_RANDOM_CHANCE.with("chance", 0.05))
                        .build();
            }));

    // --- 部品では表せない状態機械（Java の Goal） ---

    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> LOYAL_TARGET = preset(p("LoyalTarget")
            .describe("主人を攻撃した相手・主人が攻撃した相手を狙う", "Targets whoever attacks or is attacked by the owner")
            .javaGoal((mob, speed, o) -> new LoyalGuardGoal(mob)));

    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> HIT_AND_RUN = preset(p("HitAndRun")
            .option("approachSpeed", NUM, 0.0).option("fleeSpeed", NUM, 0.0)
            .describe("攻撃しては離れる（速度 0 以下は speed から決める）", "Attacks then retreats (speeds of 0 or less derive from speed)")
            .javaGoal((mob, speed, o) -> {
                double approach = o.num("approachSpeed");
                double flee = o.num("fleeSpeed");
                return new HitAndRunGoal(mob, approach > 0 ? approach : speed, flee > 0 ? flee : speed * 1.5);
            }));

    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> RANGED_ATTACK = preset(p("RangedAttack")
            .describe("距離を取って矢を撃つ", "Keeps distance and shoots arrows")
            .javaGoal((mob, speed, o) -> new RangedAttackGoal(mob, speed)));

    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> KAMIKAZE = preset(p("Kamikaze")
            .describe("近づいて自爆する", "Approaches and explodes")
            .javaGoal((mob, speed, o) -> new KamikazeGoal(mob, speed)));

    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> PLACE_TORCH = preset(p("PlaceTorch")
            .describe("暗い場所に松明を置く", "Places torches in dark places")
            .javaGoal((mob, speed, o) -> new PlaceTorchGoal(mob)));

    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> FISHER = preset(p("Fisher")
            .describe("水辺で釣りをする", "Fishes near water")
            .javaGoal((mob, speed, o) -> new FisherGoal(mob, speed)));

    /** 指定ブロックを探して近づき、壊す（農業・伐採）。 */
    private static GoalDefinition harvest(double speed, Params o, String blockId, double approach, double reach) {
        int range = o.integer("searchRange");
        return GoalDefinition.builder()
                .canUse(SYSTEM_IS_BLOCK_NEAR.with("blockId", blockId, "distance", range))
                .tick(TARGET_BLOCK_FIND_AND_TARGET.with("blockId", blockId, "radius", range), TARGET_BLOCK_IS_TYPE.not("blockId", blockId))
                .tick(MOVE_TO_TARGET_BLOCK.with("speed", speed, "distance", approach), TARGET_BLOCK_IS_TYPE.with("blockId", blockId))
                .tick(TARGET_BLOCK_BREAK.with(), TARGET_BLOCK_IS_TYPE.with("blockId", blockId), TARGET_BLOCK_IS_NEAR.with("distance", reach))
                .build();
    }
}
