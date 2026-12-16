package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Builder;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Condition;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Context;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Ref;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.nishiyu.lunex.lua.LuaSchema.LuaType.NUM;
import static com.nishiyu.lunex.lua.LuaSchema.LuaType.STR;

/**
 * Lunex 本体の Goal 条件部品の宣言（レジストリ {@code lunex:goal_component}。COMPILATION_SPEC §10.5 PX-4）。
 * <p>
 * 各部品は {@code compile} で引数を 1 度だけ解決し、探索キャッシュなどの状態をインスタンスのフィールドに持つ。
 */
public final class GoalConditions {

    private GoalConditions() {
    }

    /** {@code ModRegistries#register} から呼ばれ、このクラスの宣言を DeferredRegister へ載せる。 */
    public static void bootstrap() {
    }

    private static Ref<Condition> condition(Builder<Condition> builder) {
        return GoalComponentSpec.register(ModRegistries.GOAL_COMPONENTS, builder);
    }

    private static Builder<Condition> c(String name) {
        return GoalComponentSpec.condition(name);
    }

    /** 周辺探索の結果を保持する間隔（tick）。 */
    static final int SEARCH_INTERVAL = 20;
    /** 1 回の探索で視線判定を行う候補数の上限。 */
    static final int MAX_SIGHT_CHECKS = 8;
    /** ユーザーが見るステートキーの接頭辞。 */
    static final String STATE_PREFIX = "state_";

    // ==========================================
    // 1. TargetBlock (ブロック対象) の条件
    // ==========================================
    public static final Ref<Condition> TARGET_BLOCK_IS_SET = condition(c("TargetBlock.IsSet")
            .describe("ターゲットブロックが設定されている", "Target Block is set")
            .compile(p -> ctx -> ctx.mob().targetPos != null));

    public static final Ref<Condition> TARGET_BLOCK_IS_TYPE = condition(c("TargetBlock.IsType")
            .param("blockId", STR)
            .describe("ターゲットブロックが指定の種類である", "Target Block is Type")
            .compile(p -> {
                Block block = p.block("blockId");
                if (block == null) return Condition.ALWAYS_FALSE;
                return ctx -> ctx.mob().targetPos != null && ctx.mob().level().getBlockState(ctx.mob().targetPos).is(block);
            }));

    public static final Ref<Condition> TARGET_BLOCK_IS_NEAR = condition(c("TargetBlock.IsNear")
            .param("distance", NUM, 0.0)
            .describe("距離が指定値未満(0で操作可能距離内)", "Target Block is Near")
            .compile(p -> {
                double requested = p.num("distance");
                return ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (mob.targetPos == null) return false;
                    double dist = requested <= 0 ? mob.traitManager.getInteractRange() : requested;
                    return mob.distanceToSqr(Vec3.atCenterOf(mob.targetPos)) < dist * dist;
                };
            }));

    public static final Ref<Condition> TARGET_BLOCK_HAS_ITEM = condition(c("TargetBlock.HasItem")
            .param("itemId", STR).param("minCount", NUM, 1.0)
            .describe("ターゲットのチェスト内に指定アイテムがN個以上ある", "Target Container has Item")
            .compile(p -> {
                Item targetItem = p.item("itemId");
                int min = p.integer("minCount");
                if (targetItem == null) return Condition.ALWAYS_FALSE;
                return new Condition() {
                    /** 最後に調べた位置・時刻・結果（同じ位置なら 10 tick 使い回す）。 */
                    private long checkedPos = Long.MIN_VALUE;
                    private int checkedAt;
                    private boolean result;

                    @Override
                    public boolean test(Context ctx) {
                        CustomBioMobEntity mob = ctx.mob();
                        if (mob.targetPos == null) return false;
                        long pos = mob.targetPos.asLong();
                        if (pos == checkedPos && mob.tickCount - checkedAt < 10) return result;
                        checkedPos = pos;
                        checkedAt = mob.tickCount;
                        result = countIn(mob.level().getBlockEntity(mob.targetPos), targetItem, min);
                        return result;
                    }
                };
            }));

    private static boolean countIn(@Nullable BlockEntity be, Item targetItem, int min) {
        if (!(be instanceof Container chest)) return false;
        int count = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            ItemStack stack = chest.getItem(i);
            if (stack.is(targetItem)) {
                count += stack.getCount();
                if (count >= min) return true;
            }
        }
        return false;
    }

    // ==========================================
    // 2. TargetEntity (エンティティ対象) の条件
    // ==========================================
    public static final Ref<Condition> TARGET_ENTITY_IS_SET = condition(c("TargetEntity.IsSet")
            .describe("ターゲットモブが設定されている", "Target Entity is set")
            .compile(p -> ctx -> ctx.mob().targetEntity != null));

    public static final Ref<Condition> TARGET_ENTITY_IS_TYPE = condition(c("TargetEntity.IsType")
            .param("entityId", STR)
            .describe("ターゲットモブが指定の種類である", "Target Entity is Type")
            .compile(p -> {
                EntityType<?> type = p.entityType("entityId");
                if (type == null) return Condition.ALWAYS_FALSE;
                return ctx -> ctx.mob().targetEntity != null && ctx.mob().targetEntity.getType() == type;
            }));

    public static final Ref<Condition> TARGET_ENTITY_IS_NEAR = condition(c("TargetEntity.IsNear")
            .param("distance", NUM, 0.0)
            .describe("距離が指定値未満(0で操作可能距離内)", "Target Entity is Near")
            .compile(p -> {
                double requested = p.num("distance");
                return ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (mob.targetEntity == null) return false;
                    double dist = requested <= 0 ? mob.traitManager.getInteractRange() : requested;
                    return mob.distanceToSqr(mob.targetEntity) < dist * dist;
                };
            }));

    public static final Ref<Condition> TARGET_ENTITY_CAN_SEE = condition(c("TargetEntity.CanSee")
            .describe("ターゲットモブへの射線が通っている", "Can see Target Entity")
            .compile(p -> ctx -> ctx.mob().targetEntity != null && ctx.mob().getSensing().hasLineOfSight(ctx.mob().targetEntity)));

    public static final Ref<Condition> TARGET_ENTITY_IS_ALIVE = condition(c("TargetEntity.IsAlive")
            .describe("ターゲットモブが生きている", "Target Entity is Alive")
            .compile(p -> ctx -> ctx.mob().targetEntity != null && ctx.mob().targetEntity.isAlive()));

    // ==========================================
    // 3. Self (自身) の条件
    // ==========================================
    public static final Ref<Condition> SELF_IN_WATER = condition(c("Self.InWater")
            .describe("自分が水中にいる", "Is in Water")
            .compile(p -> ctx -> ctx.mob().isInWater() || ctx.mob().level().isWaterAt(ctx.mob().blockPosition().below())));

    public static final Ref<Condition> SELF_ON_GROUND = condition(c("Self.OnGround")
            .describe("自分が地面に足がついている", "Is on Ground")
            .compile(p -> ctx -> ctx.mob().onGround()));

    public static final Ref<Condition> SELF_IS_BURNING = condition(c("Self.IsBurning")
            .describe("自分が燃えている", "Is Burning")
            .compile(p -> ctx -> ctx.mob().isOnFire()));

    public static final Ref<Condition> SELF_IS_HEALTH_LOW = condition(c("Self.IsHealthLow")
            .param("percent", NUM)
            .describe("自分の体力がN%未満である", "Health is Low (%)")
            .compile(p -> {
                double percent = p.num("percent");
                return ctx -> (ctx.mob().getHealth() / ctx.mob().getMaxHealth()) * 100 <= percent;
            }));

    public static final Ref<Condition> SELF_HAS_ITEM = condition(c("Self.HasItem")
            .param("itemId", STR).param("minCount", NUM, 1.0)
            .describe("インベントリに指定アイテムをN個以上持っている", "Has Item in Inventory")
            .compile(p -> {
                Item targetItem = p.item("itemId");
                int min = p.integer("minCount");
                if (targetItem == null) return Condition.ALWAYS_FALSE;
                return ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (mob.inventorySize == 0) return false;
                    int count = 0;
                    for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
                        ItemStack stack = mob.inventory.getItem(i);
                        if (stack.is(targetItem)) {
                            count += stack.getCount();
                            if (count >= min) return true;
                        }
                    }
                    return false;
                };
            }));

    public static final Ref<Condition> SELF_HAS_EFFECT = condition(c("Self.HasEffect")
            .param("effectId", STR)
            .describe("指定のポーション効果を受けている", "Has Potion Effect")
            .compile(p -> {
                ResourceLocation id = p.id("effectId");
                if (id == null) return Condition.ALWAYS_FALSE;
                return ctx -> {
                    for (net.minecraft.world.effect.MobEffectInstance instance : ctx.mob().getActiveEffects()) {
                        if (instance.getEffect().is(id)) return true;
                    }
                    return false;
                };
            }));

    // ==========================================
    // 4. System (システム) の条件
    // ==========================================
    public static final Ref<Condition> SYSTEM_IS_ENTITY_NEAR = condition(c("System.IsEntityNear")
            .param("entityId", STR).param("distance", NUM, 0.0)
            .describe("指定モブが視界内か指定距離(0で視界)にいる", "Entity is Near")
            .compile(p -> {
                EntityType<?> type = p.entityType("entityId");
                double requested = p.num("distance");
                if (type == null) return Condition.ALWAYS_FALSE;
                NearCache cache = new NearCache();
                return ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (mob.tickCount >= cache.nextCheck) {
                        cache.nextCheck = mob.tickCount + SEARCH_INTERVAL;
                        cache.result = nearestVisible(mob, type, sensingRadius(mob, requested)) != null;
                    }
                    return cache.result;
                };
            }));

    public static final Ref<Condition> SYSTEM_IS_BLOCK_NEAR = condition(c("System.IsBlockNear")
            .param("blockId", STR).param("distance", NUM, 0.0)
            .describe("指定ブロックが視界内か指定距離(0で視界)にある", "Block is Near")
            .compile(p -> {
                Block block = p.block("blockId");
                double requested = p.num("distance");
                if (block == null) return Condition.ALWAYS_FALSE;
                NearCache cache = new NearCache();
                return ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (cache.search == null && mob.tickCount >= cache.nextCheck) {
                        int r = (int) Math.min(sensingRadius(mob, requested), BlockSearch.MAX_RADIUS);
                        cache.search = BlockSearch.forBlock(mob.blockPosition(), r, 2, block);
                    }
                    if (cache.search != null && cache.search.step(mob.level(), BlockSearch.BLOCKS_PER_STEP)) {
                        cache.result = cache.search.foundAny();
                        cache.search = null;
                        cache.nextCheck = mob.tickCount + SEARCH_INTERVAL;
                    }
                    return cache.result;
                };
            }));

    public static final Ref<Condition> SYSTEM_IS_DAYTIME = condition(c("System.IsDaytime")
            .describe("昼間である", "Is Daytime")
            .compile(p -> ctx -> ctx.mob().level().isDay()));

    public static final Ref<Condition> SYSTEM_RANDOM_CHANCE = condition(c("System.RandomChance")
            .param("chance", NUM)
            .describe("指定確率(0.0~1.0)で真になる", "Random chance to be true")
            .compile(p -> {
                double chance = p.num("chance");
                return ctx -> ctx.mob().getRandom().nextDouble() < chance;
            }));

    /** ユーザーが UI で指定時間を設けてステートを抜けるためのタイマー条件（この Goal が始まってからの経過）。 */
    public static final Ref<Condition> SYSTEM_TIME_IN_STATE = condition(c("System.TimeInState")
            .param("ticks", NUM)
            .describe("このノードに入ってからNチック経過", "Time in State")
            .compile(p -> {
                int ticks = p.integer("ticks");
                return ctx -> ctx.goalStartTick() >= 0 && (ctx.mob().tickCount - ctx.goalStartTick()) >= ticks;
            }));

    // ==========================================
    // 5. 内部ステート遷移用 (Hidden State Hooks)
    // ==========================================
    public static final Ref<Condition> SYSTEM_HAS_STATE_KEY = condition(c("System.HasStateKey")
            .param("key", STR)
            .describe("(内部処理用) ステートキー判定", "(Internal) Has State Key")
            .internal().evaluatedFirst()
            .compile(p -> {
                String key = p.str("key");
                return ctx -> ctx.blackboard().containsKey(key);
            }));

    public static final Ref<Condition> SYSTEM_IS_INITIAL_STATE = condition(c("System.IsInitialState")
            .param("key", STR)
            .describe("(内部処理用) 初期ステート判定", "(Internal) Is Initial State")
            .internal().evaluatedFirst()
            .compile(p -> {
                String key = p.str("key");
                return ctx -> !ctx.blackboard().containsKey(key)
                        && ctx.blackboard().keySet().stream().noneMatch(k -> k.startsWith(STATE_PREFIX));
            }));

    // ==========================================
    // 共通処理
    // ==========================================

    /** 周辺探索の結果キャッシュ（部品インスタンスごとに 1 つ）。 */
    static final class NearCache {
        int nextCheck;
        boolean result;
        @Nullable
        BlockSearch search;
    }

    /** 要求半径（0 以下で感知範囲）を感知範囲で頭打ちにする。 */
    static double sensingRadius(CustomBioMobEntity mob, double requested) {
        double max = mob.traitManager.getSensingRangeMax();
        return requested <= 0 ? max : Math.min(requested, max);
    }

    /**
     * 半径内の指定種別のうち、見えている最も近いエンティティ。種別は参照で比較し、
     * 視線判定は近い順に最大 {@link #MAX_SIGHT_CHECKS} 体まで行う。
     */
    @Nullable
    static Entity nearestVisible(CustomBioMobEntity mob, EntityType<?> type, double radius) {
        List<Entity> candidates = new ArrayList<>(entitiesOf(mob, type, radius));
        if (candidates.isEmpty()) return null;
        candidates.sort(Comparator.comparingDouble(mob::distanceToSqr));
        int checks = 0;
        for (Entity e : candidates) {
            if (checks++ >= MAX_SIGHT_CHECKS) break;
            if (mob.canSeeEntity(e)) return e;
        }
        return null;
    }

    private static <T extends Entity> List<? extends Entity> entitiesOf(CustomBioMobEntity mob, EntityType<T> type, double radius) {
        // 箱で大まかに集めてから実際の距離（球）で絞る（箱のままだと斜め方向は指定の 1.4 倍まで「以内」になる）
        double r2 = radius * radius;
        return mob.level().getEntities(type, mob.getBoundingBox().inflate(radius), e -> e != mob && e.isAlive() && mob.distanceToSqr(e) <= r2);
    }

    /** 探索結果のうち、目の位置から見える最も近い位置。 */
    @Nullable
    static BlockPos nearestVisible(CustomBioMobEntity mob, List<BlockPos> candidates) {
        Vec3 eye = mob.getEyePosition();
        int checks = 0;
        for (BlockPos p : candidates) {
            if (checks++ >= MAX_SIGHT_CHECKS) break;
            var hit = mob.level().clip(new net.minecraft.world.level.ClipContext(eye, Vec3.atCenterOf(p),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, mob));
            if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS || hit.getBlockPos().equals(p)) return p;
        }
        return null;
    }
}
