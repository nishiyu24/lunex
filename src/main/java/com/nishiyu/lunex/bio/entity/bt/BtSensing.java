package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Predicate;

/**
 * 葉が共有する感知の処理（周辺の探索・視線・攻撃してよい相手の判定）。旧 {@code GoalConditions} の共通処理を移したもの。
 */
public final class BtSensing {

    private BtSensing() {
    }

    /** 周辺探索の結果を保持する間隔（tick）。 */
    public static final int SEARCH_INTERVAL = 20;
    /** 探索の予定がまだない（初回）ことを表す時刻。 */
    public static final int UNSCHEDULED = Integer.MIN_VALUE;

    /**
     * モブごとの探索の位相（0〜interval-1）。同じ tick に生成・読み込みされたモブの探索が、同じ tick に重ならないようにする。
     * 位相はエンティティの連番 ID から決めるので、まとめて読み込まれたモブほど均等に散らばる。
     */
    public static int phase(@Nullable Entity mob, int interval) {
        return mob == null || interval <= 1 ? 0 : Math.floorMod(mob.getId(), interval);
    }

    /** {@code from} 以降で、{@code (t + phase) % interval == 0} となる最初の時刻 t（そのモブの次の探索時刻）。 */
    public static int nextScan(int phase, int from, int interval) {
        if (interval <= 1) return from;
        return from + Math.floorMod(-(from + phase), interval);
    }

    public static int nextScan(@Nullable Entity mob, int from, int interval) {
        return nextScan(phase(mob, interval), from, interval);
    }

    /** 1 回の探索で視線判定を行う候補数の上限。 */
    public static final int MAX_SIGHT_CHECKS = 8;

    /** 要求半径（0 以下で感知範囲）を感知範囲で頭打ちにする。 */
    public static double sensingRadius(CustomBioMobEntity mob, double requested) {
        double max = mob.traitManager.getSensingRangeMax();
        return requested <= 0 ? max : Math.min(requested, max);
    }

    /** 操作できる距離（要求 0 以下でモブの操作可能距離）。 */
    public static double reach(CustomBioMobEntity mob, double requested) {
        return requested <= 0 ? mob.traitManager.getInteractRange() : requested;
    }

    /** モブから黒板の値（エンティティ・ブロック位置）までの距離。値が無ければ +∞。 */
    public static double distanceTo(CustomBioMobEntity mob, @Nullable Object target) {
        if (target instanceof Entity e) return mob.distanceTo(e);
        if (target instanceof BlockPos p) return Math.sqrt(mob.distanceToSqr(Vec3.atCenterOf(p)));
        return Double.POSITIVE_INFINITY;
    }

    // ==========================================
    // エンティティの種類
    // ==========================================

    /** {@code entity_near} の {@code type} に書ける種類のまとまり。 */
    public static final Map<String, Predicate<Entity>> GROUPS;

    static {
        Map<String, Predicate<Entity>> g = new LinkedHashMap<>();
        g.put("@monster", e -> e instanceof Enemy);
        g.put("@animal", e -> e instanceof Animal);
        g.put("@player", e -> e instanceof Player);
        g.put("@item", e -> e instanceof ItemEntity);
        // BioMob どうしは争わない（旧 berserker と同じ）
        g.put("@living", e -> e instanceof LivingEntity && !(e instanceof CustomBioMobEntity));
        GROUPS = Collections.unmodifiableMap(g);
    }

    /** エンティティの種類（ID かまとまり）を判定に変える。解決できなければ例外（引数名を含む）。 */
    public static Predicate<Entity> entityType(String owner, String param, String text) {
        Predicate<Entity> group = GROUPS.get(text);
        if (group != null) return group;
        ResourceLocation id = ResourceLocation.tryParse(text);
        if (id == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(id)) {
            throw new IllegalArgumentException(owner + ": 引数 " + param + " のエンティティ種別 " + text
                    + " が登録されていない（ID か " + GROUPS.keySet() + "）");
        }
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(id);
        return e -> e.getType() == type;
    }

    /** {@code entity_near} の {@code filter}。 */
    public static Predicate<Entity> filter(CustomBioMobEntity mob, String name) {
        return switch (name) {
            case "" -> e -> true;
            case "attackable" -> e -> attackable(mob, e);
            case "breedable" -> e -> e instanceof Animal a && a.getAge() == 0 && a.canFallInLove();
            case "pickable" -> e -> e instanceof ItemEntity item && mob.inventory.canAddItem(item.getItem());
            default -> throw new IllegalArgumentException("未知の filter: " + name);
        };
    }

    public static final List<String> FILTERS = List.of("", "attackable", "breedable", "pickable");

    /** 攻撃してよい相手か（生きていて、創造・観戦モードのプレイヤーではない）。 */
    public static boolean attackable(CustomBioMobEntity mob, @Nullable Entity e) {
        if (!(e instanceof LivingEntity le) || e == mob || !le.isAlive() || !mob.canAttack(le)) return false;
        return !(e instanceof Player p) || (!p.isCreative() && !p.isSpectator());
    }

    // ==========================================
    // 探索
    // ==========================================

    /**
     * 半径内で条件に合う、見えている最も近いエンティティ。箱で大まかに集めてから実際の距離（球）で絞り、
     * 視線判定は近い順に最大 {@link #MAX_SIGHT_CHECKS} 体まで行う。
     */
    @Nullable
    public static Entity nearestVisible(CustomBioMobEntity mob, Predicate<Entity> match, double radius) {
        double r2 = radius * radius;
        List<Entity> candidates = new ArrayList<>(mob.level().getEntities(mob, mob.getBoundingBox().inflate(radius),
                e -> e.isAlive() && mob.distanceToSqr(e) <= r2 && match.test(e)));
        if (candidates.isEmpty()) return null;
        candidates.sort(Comparator.comparingDouble(mob::distanceToSqr));
        int checks = 0;
        for (Entity e : candidates) {
            if (checks++ >= MAX_SIGHT_CHECKS) break;
            if (mob.canSeeEntity(e)) return e;
        }
        return null;
    }

    /** 探索結果のうち、目の位置から見える最も近い位置。 */
    @Nullable
    public static BlockPos nearestVisible(CustomBioMobEntity mob, List<BlockPos> candidates) {
        Vec3 eye = mob.getEyePosition();
        int checks = 0;
        for (BlockPos p : candidates) {
            if (checks++ >= MAX_SIGHT_CHECKS) break;
            var hit = mob.level().clip(new ClipContext(eye, Vec3.atCenterOf(p), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mob));
            if (hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(p)) return p;
        }
        return null;
    }
}
