package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry.ConditionComponent;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry.GoalConditionDef;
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

public class GoalConditions {

    /** 周辺探索の結果を保持する間隔（tick）。 */
    static final int SEARCH_INTERVAL = 20;
    /** 1 回の探索で視線判定を行う候補数の上限。 */
    static final int MAX_SIGHT_CHECKS = 8;

    // ==========================================
    // 1. TargetBlock (ブロック対象) の条件
    // ==========================================
    @GoalConditionDef(value = "TargetBlock.IsSet", desc = "ターゲットブロックが設定されている", descEn = "Target Block is set")
    public static final ConditionComponent TARGET_BLOCK_IS_SET = (mob, blackboard, args) -> mob.targetPos != null;

    @GoalConditionDef(value = "TargetBlock.IsType", args = {"str:blockId"}, desc = "ターゲットブロックが指定の種類である", descEn = "Target Block is Type")
    public static final ConditionComponent TARGET_BLOCK_IS_TYPE = (mob, blackboard, args) -> {
        if (mob.targetPos == null) return false;
        Block block = args.block("blockId");
        return block != null && mob.level().getBlockState(mob.targetPos).is(block);
    };

    @GoalConditionDef(value = "TargetBlock.IsNear", args = {"num:distance"}, defaults = {"distance=0"}, desc = "距離が指定値未満(0で操作可能距離内)", descEn = "Target Block is Near")
    public static final ConditionComponent TARGET_BLOCK_IS_NEAR = (mob, blackboard, args) -> {
        if (mob.targetPos == null) return false;
        double dist = args.num("distance");
        if (dist <= 0) dist = mob.traitManager.getInteractRange();

        return mob.distanceToSqr(Vec3.atCenterOf(mob.targetPos)) < dist * dist;
    };

    @GoalConditionDef(value = "TargetBlock.HasItem", args = {"str:itemId", "num:minCount"}, defaults = {"minCount=1"}, desc = "ターゲットのチェスト内に指定アイテムがN個以上ある", descEn = "Target Container has Item")
    public static final ConditionComponent TARGET_BLOCK_HAS_ITEM = (mob, blackboard, args) -> {
        if (mob.targetPos == null) return false;

        String timeKey = "chest_check_time_" + mob.targetPos.asLong();
        String resKey = "chest_check_res_" + mob.targetPos.asLong();
        long lastTime = blackboard.containsKey(timeKey) ? (long) blackboard.get(timeKey) : 0;
        if (mob.tickCount - lastTime < 10) {
            return blackboard.containsKey(resKey) && (boolean) blackboard.get(resKey);
        }
        blackboard.put(timeKey, (long) mob.tickCount);

        BlockEntity be = mob.level().getBlockEntity(mob.targetPos);
        Item targetItem = args.item("itemId");
        if (targetItem != null && be instanceof Container chest) {
            int count = 0;
            int min = args.integer("minCount");
            for (int i = 0; i < chest.getContainerSize(); i++) {
                ItemStack stack = chest.getItem(i);
                if (stack.is(targetItem)) {
                    count += stack.getCount();
                    if (count >= min) {
                        blackboard.put(resKey, true);
                        return true;
                    }
                }
            }
        }
        blackboard.put(resKey, false);
        return false;
    };


    // ==========================================
    // 2. TargetEntity (エンティティ対象) の条件
    // ==========================================
    @GoalConditionDef(value = "TargetEntity.IsSet", desc = "ターゲットモブが設定されている", descEn = "Target Entity is set")
    public static final ConditionComponent TARGET_ENTITY_IS_SET = (mob, blackboard, args) -> mob.targetEntity != null;

    @GoalConditionDef(value = "TargetEntity.IsType", args = {"str:entityId"}, desc = "ターゲットモブが指定の種類である", descEn = "Target Entity is Type")
    public static final ConditionComponent TARGET_ENTITY_IS_TYPE = (mob, blackboard, args) -> {
        if (mob.targetEntity == null) return false;
        EntityType<?> type = args.entityType("entityId");
        return type != null && mob.targetEntity.getType() == type;
    };

    @GoalConditionDef(value = "TargetEntity.IsNear", args = {"num:distance"}, defaults = {"distance=0"}, desc = "距離が指定値未満(0で操作可能距離内)", descEn = "Target Entity is Near")
    public static final ConditionComponent TARGET_ENTITY_IS_NEAR = (mob, blackboard, args) -> {
        if (mob.targetEntity != null) {
            double dist = args.num("distance");
            if (dist <= 0) dist = mob.traitManager.getInteractRange();

            return mob.distanceToSqr(mob.targetEntity) < dist * dist;
        }
        return false;
    };

    @GoalConditionDef(value = "TargetEntity.CanSee", desc = "ターゲットモブへの射線が通っている", descEn = "Can see Target Entity")
    public static final ConditionComponent TARGET_ENTITY_CAN_SEE = (mob, blackboard, args) -> {
        if (mob.targetEntity != null) {
            return mob.getSensing().hasLineOfSight(mob.targetEntity);
        }
        return false;
    };

    @GoalConditionDef(value = "TargetEntity.IsAlive", desc = "ターゲットモブが生きている", descEn = "Target Entity is Alive")
    public static final ConditionComponent TARGET_ENTITY_IS_ALIVE = (mob, blackboard, args) -> {
        return mob.targetEntity != null && mob.targetEntity.isAlive();
    };


    // ==========================================
    // 3. Self (自身) の条件
    // ==========================================
    @GoalConditionDef(value = "Self.InWater", desc = "自分が水中にいる", descEn = "Is in Water")
    public static final ConditionComponent SELF_IN_WATER = (mob, blackboard, args) -> mob.isInWater() || mob.level().isWaterAt(mob.blockPosition().below());

    @GoalConditionDef(value = "Self.OnGround", desc = "自分が地面に足がついている", descEn = "Is on Ground")
    public static final ConditionComponent SELF_ON_GROUND = (mob, blackboard, args) -> mob.onGround();

    @GoalConditionDef(value = "Self.IsBurning", desc = "自分が燃えている", descEn = "Is Burning")
    public static final ConditionComponent SELF_IS_BURNING = (mob, blackboard, args) -> mob.isOnFire();

    @GoalConditionDef(value = "Self.IsHealthLow", args = {"num:percent"}, desc = "自分の体力がN%未満である", descEn = "Health is Low (%)")
    public static final ConditionComponent SELF_IS_HEALTH_LOW = (mob, blackboard, args) -> (mob.getHealth() / mob.getMaxHealth()) * 100 <= args.num("percent");

    @GoalConditionDef(value = "Self.HasItem", args = {"str:itemId", "num:minCount"}, defaults = {"minCount=1"}, desc = "インベントリに指定アイテムをN個以上持っている", descEn = "Has Item in Inventory")
    public static final ConditionComponent SELF_HAS_ITEM = (mob, blackboard, args) -> {
        if (mob.inventorySize == 0) return false;
        Item targetItem = args.item("itemId");
        if (targetItem == null) return false;
        int count = 0;
        int min = args.integer("minCount");
        for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
            ItemStack stack = mob.inventory.getItem(i);
            if (stack.is(targetItem)) {
                count += stack.getCount();
                if (count >= min) return true;
            }
        }
        return false;
    };

    @GoalConditionDef(value = "Self.HasEffect", args = {"str:effectId"}, desc = "指定のポーション効果を受けている", descEn = "Has Potion Effect")
    public static final ConditionComponent SELF_HAS_EFFECT = (mob, blackboard, args) -> {
        ResourceLocation id = args.id("effectId");
        for (net.minecraft.world.effect.MobEffectInstance instance : mob.getActiveEffects()) {
            if (instance.getEffect().is(id)) {
                return true;
            }
        }
        return false;
    };


    // ==========================================
    // 4. System (システム) の条件
    // ==========================================
    @GoalConditionDef(value = "System.IsEntityNear", args = {"str:entityId", "num:distance"}, defaults = {"distance=0"}, desc = "指定モブが視界内か指定距離(0で視界)にいる", descEn = "Entity is Near")
    public static final ConditionComponent SYSTEM_IS_ENTITY_NEAR = (mob, blackboard, args) -> {
        EntityType<?> type = args.entityType("entityId");
        if (type == null) return false;
        double r = sensingRadius(mob, args.num("distance"));

        NearCache cache = (NearCache) blackboard.computeIfAbsent("sys_ent_" + args.str("entityId") + "@" + r, k -> new NearCache());
        if (mob.tickCount >= cache.nextCheck) {
            cache.nextCheck = mob.tickCount + SEARCH_INTERVAL;
            cache.result = nearestVisible(mob, type, r) != null;
        }
        return cache.result;
    };

    @GoalConditionDef(value = "System.IsBlockNear", args = {"str:blockId", "num:distance"}, defaults = {"distance=0"}, desc = "指定ブロックが視界内か指定距離(0で視界)にある", descEn = "Block is Near")
    public static final ConditionComponent SYSTEM_IS_BLOCK_NEAR = (mob, blackboard, args) -> {
        Block block = args.block("blockId");
        if (block == null) return false;
        int r = (int) Math.min(sensingRadius(mob, args.num("distance")), BlockSearch.MAX_RADIUS);

        NearCache cache = (NearCache) blackboard.computeIfAbsent("sys_blk_" + args.str("blockId") + "@" + r, k -> new NearCache());
        if (cache.search == null && mob.tickCount >= cache.nextCheck) {
            cache.search = BlockSearch.forBlock(mob.blockPosition(), r, 2, block);
        }
        if (cache.search != null && cache.search.step(mob.level(), BlockSearch.BLOCKS_PER_STEP)) {
            cache.result = cache.search.foundAny();
            cache.search = null;
            cache.nextCheck = mob.tickCount + SEARCH_INTERVAL;
        }
        return cache.result;
    };

    @GoalConditionDef(value = "System.IsDaytime", desc = "昼間である", descEn = "Is Daytime")
    public static final ConditionComponent SYSTEM_IS_DAYTIME = (mob, blackboard, args) -> mob.level().isDay();

    @GoalConditionDef(value = "System.RandomChance", args = {"num:chance"}, desc = "指定確率(0.0~1.0)で真になる", descEn = "Random chance to be true")
    public static final ConditionComponent SYSTEM_RANDOM_CHANCE = (mob, blackboard, args) -> mob.getRandom().nextDouble() < args.num("chance");

    // ★追加: ユーザーがUIで指定時間を設けてステートを抜けるためのタイマー条件
    @GoalConditionDef(value = "System.TimeInState", args = {"num:ticks"}, desc = "このノードに入ってからNチック経過", descEn = "Time in State")
    public static final ConditionComponent SYSTEM_TIME_IN_STATE = (mob, blackboard, args) -> {
        if (!blackboard.containsKey("goal_start_time")) return false;
        int startTime = (int) blackboard.get("goal_start_time");
        return (mob.tickCount - startTime) >= args.integer("ticks");
    };

    // ==========================================
    // 5. 内部ステート遷移用 (Hidden State Hooks)
    // ==========================================
    @GoalConditionDef(value = "System.HasStateKey", args = {"str:key"}, desc = "(内部処理用) ステートキー判定", descEn = "(Internal) Has State Key")
    public static final ConditionComponent SYSTEM_HAS_STATE_KEY = (mob, blackboard, args) -> blackboard.containsKey(args.str("key"));

    @GoalConditionDef(value = "System.IsInitialState", args = {"str:key"}, desc = "(内部処理用) 初期ステート判定", descEn = "(Internal) Is Initial State")
    public static final ConditionComponent SYSTEM_IS_INITIAL_STATE = (mob, blackboard, args) -> {
        String key = args.str("key");
        if (blackboard.containsKey(key)) return false;
        return blackboard.keySet().stream().noneMatch(k -> k.startsWith("state_"));
    };

    // ==========================================
    // 共通処理
    // ==========================================

    /** 周辺探索の結果キャッシュ（ブラックボード上に 1 つ）。 */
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
        return mob.level().getEntities(type, mob.getBoundingBox().inflate(radius), e -> e != mob && e.isAlive());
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
