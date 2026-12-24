package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.script.lang.decl.Param;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.common.util.ItemMoves;
import com.nishiyu.lunex.bio.entity.bt.Blackboard.Type;
import com.nishiyu.lunex.bio.entity.bt.BtNode.Resource;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec.Builder;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec.Params;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec.Ref;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;


/**
 * 行動の葉（{@code bt.action.*}。レジストリ {@code lunex:bt_node} の {@code action/<名前>}。COMPILATION_SPEC §10.5 PT）。
 * <p>
 * 行動は {@code start → update（RUNNING の間くり返す）→ stop} の順に呼ばれる。移動・採掘を使う行動は
 * {@link BtNode.Context#claim} で資源を取り、{@code stop}（中断を含む）で持ち主のときだけ片付ける。
 * 旧 Goal アクション部品（{@code GoalActions}）と、部品では表せなかった Java の Goal（{@code BehaviorGoals}）を葉に移したもの。
 */
public final class BtActions {

    private BtActions() {
    }

    static void bootstrap() {
    }

    private static Builder a(String name) {
        return BtNodeSpec.action(name);
    }

    @FunctionalInterface
    private interface Leaf {
        BtNode create(Params p);
    }

    private static Ref action(Builder builder, Leaf leaf) {
        return BtNodes.register(builder.create((p, children) -> leaf.create(p)));
    }

    private static Item requireItem(Params p, String name) {
        Item item = p.item(name);
        if (item == null) throw new IllegalArgumentException(p.owner() + ": 引数 " + name + " のアイテム " + p.str(name) + " が登録されていない");
        return item;
    }

    /**
     * 移動を使う行動の共通部分（開始で移動を取り、終了・中断で持ち主なら止める）。
     * 経路計算は {@link PathBudget} に要求する（PE-1）。予算を超えた要求は順番待ちになり、終了・中断で取り消す。
     */
    private abstract static class Moving extends BtNode {
        /** 最後に要求した経路（待っている・始まった・取り消された）。 */
        @Nullable
        protected PathBudget.Request path;

        @Override
        protected void start(Context ctx) {
            ctx.claim(Resource.MOVE, this);
            path = null;
            begin(ctx);
        }

        protected void begin(Context ctx) {
        }

        @Override
        protected void stop(Context ctx, boolean interrupted) {
            PathBudget.cancel(path);
            path = null;
            end(ctx, interrupted);
            if (ctx.release(Resource.MOVE, this)) ctx.mob().getNavigation().stop();
        }

        /** エンティティへの経路を要求する（待っている前の要求は置き換える）。 */
        protected void pathTo(Context ctx, Entity target, double speed) {
            path = PathBudget.request(ctx.mob(), this, target, speed);
        }

        protected void pathTo(Context ctx, double x, double y, double z, double speed) {
            path = PathBudget.request(ctx.mob(), this, x, y, z, speed);
        }

        /** 経路の順番待ち中。 */
        protected boolean pathPending() {
            return path != null && path.pending();
        }

        /** 要求した経路の計算が済み、見つからなかった（取り消しを含む）。 */
        protected boolean pathFailed() {
            return path != null && !path.pending() && !path.ok();
        }

        protected void end(Context ctx, boolean interrupted) {
        }
    }

    // ==========================================
    // 技（PE-3）
    // ==========================================

    public static final Ref SKILL = action(a("skill")
            .param("id", Param.STRING).readsOptional("key", Type.ENTITY)
            .describe("技 id（レジストリ lunex:skill。lunex:slam / lunex:dash / lunex:heal など）を使う。溜めの間は立ち止まって key の相手を見る。"
                            + "相手を取る技は、始めるときに相手が範囲外なら失敗する",
                    "Uses the skill id (registry lunex:skill, e.g. lunex:slam / lunex:dash / lunex:heal). Stands still facing the entity at key "
                            + "while winding up; a targeted skill fails when the target is out of range at the start")
                            .block("技 {id} を使う", "use skill {id}"),
            p -> {
                ResourceLocation id = p.id("id");
                SkillSpec spec = SkillSpec.get(id);
                if (spec == null) throw new IllegalArgumentException(p.owner() + ": 引数 id の技 " + p.str("id") + " が登録されていない");
                String key = p.key("key");
                if (spec.needsTarget() && key == null) throw new IllegalArgumentException(p.owner() + ": 技 " + id + " は相手を取るので key が要る");
                return new Skill(id.toString(), spec, key);
            });

    /**
     * 技の葉（溜め → 発動 → 硬直）。開始した tick を 0 として、発動は tick {@code windup}、成功は tick {@code windup + active + recovery}。
     * 溜めの途中で中断された・相手を失ったときは発動しない（理由 {@code target_lost}）。終了・中断で移動の資源を手放す。
     */
    public static final class Skill extends BtNode {
        private final String id;
        private final SkillSpec spec;
        @Nullable
        private final String key;
        private int startedAt;
        @Nullable
        private SkillSpec.Use use;

        public Skill(String id, SkillSpec spec, @Nullable String key) {
            this.id = id;
            this.spec = spec;
            this.key = key;
        }

        @Override
        protected void start(Context ctx) {
            startedAt = ctx.now();
            use = null;
            ctx.claim(Resource.MOVE, this);
            if (ctx.mob() != null) ctx.mob().getNavigation().stop();
        }

        @Override
        protected Status update(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            int t = ctx.now() - startedAt;
            if (use == null) {
                Entity target = key == null ? null : ctx.blackboard().entity(key);
                if (spec.needsTarget()) {
                    if (target == null) return fail(t == 0 ? "no_target" : "target_lost");
                    if (t == 0 && mob != null && mob.distanceTo(target) > spec.range()) return fail("out_of_range");
                    if (mob != null) mob.getLookControl().setLookAt(target, 30.0F, 30.0F);
                }
                if (t < spec.windup()) return Status.RUNNING;
                use = new SkillSpec.Use(mob, target);
                ctx.skillActivated(id, startedAt);
                if (!spec.effect().activate(use)) return fail("no_effect");
                return spec.active() + spec.recovery() == 0 ? Status.SUCCESS : Status.RUNNING;
            }
            int since = t - spec.windup();
            if (since <= spec.active()) spec.effect().during(use, since);
            return since >= spec.active() + spec.recovery() ? Status.SUCCESS : Status.RUNNING;
        }

        @Override
        protected void stop(Context ctx, boolean interrupted) {
            use = null;
            if (ctx.release(Resource.MOVE, this) && ctx.mob() != null) ctx.mob().getNavigation().stop();
        }
    }

    // ==========================================
    // 探す
    // ==========================================

    public static final Ref FIND_BLOCK = action(a("find_block")
            .param("block", Param.STRING).param("radius", Param.INT, 0).writes("store", Type.BLOCK).param("interval", Param.INT, 20)
            .describe("radius 以内（0 で感知範囲・上限 16）で見えている最も近い block を探して store に書く（探索中は実行中。見つからなければ interval の間は探し直さずに失敗する。初回と探し直しの時刻は、同時に読み込まれたモブが重ならないようモブごとに最大 19 tick ずらす）",
                    "Finds the nearest visible block within radius (0 = sensing range, max 16) and writes it to store "
                            + "(running while searching; after a miss, fails without searching again for interval ticks)"),
            p -> new FindBlock(BtConditions.requireBlock(p, "block")::equals, p.num("radius"), p.str("store"), p.integer("interval"), true));

    public static final Ref FIND_WATER = action(a("find_water")
            .param("radius", Param.INT, 8).writes("store", Type.BLOCK).param("interval", Param.INT, 40)
            .describe("radius 以内の最も近い水源を探して store に書く", "Finds the nearest water source within radius and writes it to store"),
            p -> new FindBlock(null, p.num("radius"), p.str("store"), p.integer("interval"), false));

    private static final class FindBlock extends BtNode {
        @Nullable
        private final java.util.function.Predicate<Block> block;
        private final double radius;
        private final String store;
        private final int interval;
        private final boolean needSight;
        @Nullable
        private BlockSearch search;
        /** 次に探してよい時刻。初回と見つからなかった後は、モブごとの位相に合わせた時刻まで待つ（同時に読み込まれたモブの探索を散らす）。 */
        private int retryAt = BtSensing.UNSCHEDULED;

        FindBlock(@Nullable java.util.function.Predicate<Block> block, double radius, String store, int interval, boolean needSight) {
            this.block = block;
            this.radius = radius;
            this.store = store;
            this.interval = interval;
            this.needSight = needSight;
        }

        private static boolean isWaterSource(BlockState s) {
            return s.getFluidState().getType() == Fluids.WATER;
        }

        @Override
        protected void start(Context ctx) {
            search = null;
        }

        @Override
        protected Status update(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            if (retryAt == BtSensing.UNSCHEDULED) retryAt = BtSensing.nextScan(mob, ctx.now(), BtSensing.SEARCH_INTERVAL);
            if (ctx.now() < retryAt) {
                ctx.wakeAt(retryAt);
                return Status.FAILURE;
            }
            if (search == null) {
                if (block != null) {
                    int r = (int) Math.min(BtSensing.sensingRadius(mob, radius), BlockSearch.MAX_RADIUS);
                    search = BlockSearch.matching(mob.blockPosition(), r, r, s -> block.test(s.getBlock()));
                } else {
                    int r = (int) Math.min(radius, BlockSearch.MAX_RADIUS);
                    search = BlockSearch.matching(mob.blockPosition(), r, 3, FindBlock::isWaterSource);
                }
            }
            if (!search.step(mob.level(), BlockSearch.BLOCKS_PER_STEP)) return Status.RUNNING;
            List<BlockPos> results = search.results();
            search = null;
            BlockPos target = needSight ? BtSensing.nearestVisible(mob, results) : (results.isEmpty() ? null : results.get(0));
            if (target == null) {
                retryAt = BtSensing.nextScan(mob, ctx.now() + interval, BtSensing.SEARCH_INTERVAL);
                ctx.wakeAt(retryAt);
                return Status.FAILURE;
            }
            ctx.blackboard().set(store, target);
            return Status.SUCCESS;
        }

        @Override
        protected void stop(Context ctx, boolean interrupted) {
            search = null;
        }
    }

    // ==========================================
    // 移動・視線
    // ==========================================

    public static final Ref MOVE_TO = action(a("move_to")
            .reads("key", Type.TARGET).param("distance", Param.DOUBLE, 0.0).param("speed", Param.DOUBLE, 1.0)
            .describe("key のエンティティ・ブロックへ distance 以内（0 で操作可能距離）まで近づく。距離が縮まらなくなったら失敗する",
                    "Moves within distance (0 = interact range) of the entity or block at key; fails when it stops getting closer")
            .block("{target} へ移動する", "move to {target}"),
            p -> new MoveTo(p.str("key"), p.num("distance"), p.num("speed")));

    /** 目標へ近づく。10 tick ごとに経路を引き直し、距離が 5 回続けて縮まなければ失敗する。 */
    private static final class MoveTo extends Moving {
        private final String key;
        private final double distance;
        private final double speed;
        private double lastDist;
        private int lastCalc;
        private int failCount;

        MoveTo(String key, double distance, double speed) {
            this.key = key;
            this.distance = distance;
            this.speed = speed;
        }

        @Override
        protected void begin(Context ctx) {
            lastDist = Double.NaN;
            lastCalc = Integer.MIN_VALUE / 2;
            failCount = 0;
        }

        @Override
        protected Status update(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            Object target = ctx.blackboard().get(key);
            if (target == null) return Status.FAILURE;
            double current = BtSensing.distanceTo(mob, target);
            double reach = BtSensing.reach(mob, distance);
            if (current <= reach) {
                mob.getNavigation().stop();
                return Status.SUCCESS;
            }
            // 経路は目標のブロックの手前で終わる。すぐそばで経路が尽きたら、最後は目標へ直接寄る（小柄なモブ・アイテム）
            if (mob.getNavigation().isDone() && current < reach + 2.0) {
                Vec3 to = ctx.blackboard().position(key);
                if (to != null) mob.getMoveControl().setWantedPosition(to.x, to.y, to.z, mob.getSafeSpeed(speed));
            }
            // 経路の順番待ちの間は、距離が縮まないことを失敗に数えない
            if (pathPending()) return Status.RUNNING;
            if (ctx.now() - lastCalc < 10) return Status.RUNNING;
            lastCalc = ctx.now();
            if (!Double.isNaN(lastDist) && Math.abs(lastDist - current) < 0.1) {
                if (++failCount >= 5) return Status.FAILURE;
            } else {
                failCount = 0;
            }
            lastDist = current;
            double s = mob.getSafeSpeed(speed);
            if (target instanceof Entity e) pathTo(ctx, e, s);
            else if (target instanceof BlockPos pos) pathTo(ctx, pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, s);
            return Status.RUNNING;
        }
    }

    public static final Ref MOVE_AWAY = action(a("move_away")
            .reads("key", Type.TARGET).param("distance", Param.DOUBLE, 8.0).param("speed", Param.DOUBLE, 1.5)
            .describe("key のエンティティ・ブロックから distance 以上離れる", "Moves at least distance away from the entity or block at key")
            .block("{target} から {distance} マス以上離れる", "move at least {distance} blocks away from {target}"),
            p -> new MoveAway(p.str("key"), p.num("distance"), p.num("speed")));

    private static final class MoveAway extends Moving {
        private final String key;
        private final double distance;
        private final double speed;
        private int misses;

        MoveAway(String key, double distance, double speed) {
            this.key = key;
            this.distance = distance;
            this.speed = speed;
        }

        @Override
        protected void begin(Context ctx) {
            misses = 0;
        }

        @Override
        protected Status update(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            Vec3 from = ctx.blackboard().position(key);
            if (from == null || mob.distanceToSqr(from) >= distance * distance) return Status.SUCCESS;
            if (pathPending()) return Status.RUNNING;
            if (pathFailed()) {
                path = null;
                if (++misses >= 3) return Status.FAILURE;
            }
            if (mob.getNavigation().isDone()) {
                Vec3 away = DefaultRandomPos.getPosAway(mob, (int) Math.max(distance + 4, 8), 7, from);
                if (away == null) {
                    if (++misses >= 3) return Status.FAILURE;
                } else {
                    pathTo(ctx, away.x, away.y, away.z, mob.getSafeSpeed(speed));
                    if (pathFailed()) {
                        path = null;
                        if (++misses >= 3) return Status.FAILURE;
                    }
                }
            }
            return Status.RUNNING;
        }
    }

    public static final Ref PANIC = action(a("panic")
            .param("speed", Param.DOUBLE, 1.25)
            .describe("近くの適当な場所へ走って逃げる（燃えていれば水を目指す）", "Runs to a random nearby spot (towards water when burning)")
            .block("走って逃げる", "run away"),
            p -> new Panic(p.num("speed")));

    private static final class Panic extends Moving {
        private final double speed;
        private boolean moving;

        Panic(double speed) {
            this.speed = speed;
        }

        @Override
        protected void begin(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            Vec3 to = null;
            if (mob.isOnFire()) {
                Optional<BlockPos> water = BlockPos.findClosestMatch(mob.blockPosition(), 5, 1,
                        pos -> mob.level().getFluidState(pos).is(FluidTags.WATER));
                if (water.isPresent()) to = Vec3.atBottomCenterOf(water.get());
            }
            // 逃げ先は乱数で選ぶため、見つからない tick がある。同じ tick に 4 回まで試す（PE-4 の反応時間の計測で、
            // 見つからずに数 tick 遅れる外れ値が出たため）
            for (int i = 0; i < 4 && to == null; i++) to = DefaultRandomPos.getPos(mob, 5, 4);
            moving = to != null;
            if (moving) pathTo(ctx, to.x, to.y, to.z, mob.getSafeSpeed(speed));
        }

        @Override
        protected Status update(Context ctx) {
            if (!moving || pathFailed()) return Status.FAILURE;
            if (pathPending()) return Status.RUNNING;
            return ctx.mob().getNavigation().isDone() ? Status.SUCCESS : Status.RUNNING;
        }
    }

    public static final Ref WANDER = action(a("wander")
            .param("speed", Param.DOUBLE, 1.0).param("radius", Param.INT, 10)
            .describe("radius 以内の陸地の適当な場所へ歩く（着いたら成功）", "Walks to a random land spot within radius (succeeds on arrival)")
            .block("歩き回る", "wander around"),
            p -> new Wander(p.num("speed"), p.integer("radius")));

    private static final class Wander extends Moving {
        private final double speed;
        private final int radius;
        private boolean moving;
        private int startedAt;

        Wander(double speed, int radius) {
            this.speed = speed;
            this.radius = radius;
        }

        @Override
        protected void begin(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            Vec3 to = mob.isInWaterOrBubble() ? LandRandomPos.getPos(mob, 15, 7) : LandRandomPos.getPos(mob, radius, 7);
            if (to == null) to = DefaultRandomPos.getPos(mob, radius, 7);
            moving = to != null;
            if (moving) pathTo(ctx, to.x, to.y, to.z, mob.getSafeSpeed(speed));
            startedAt = ctx.now();
        }

        @Override
        protected Status update(Context ctx) {
            if (!moving || pathFailed()) return Status.FAILURE;
            if (pathPending()) return ctx.now() - startedAt > 200 ? Status.SUCCESS : Status.RUNNING;
            // 経路の途中で詰まっても 10 秒で歩くのをやめる
            if (ctx.mob().getNavigation().isDone() || ctx.now() - startedAt > 200) return Status.SUCCESS;
            return Status.RUNNING;
        }
    }

    public static final Ref STOP_MOVING = action(a("stop_moving")
            .describe("移動を止める", "Stops moving")
            .block("移動を止める", "stop moving"),
            p -> BtNode.instant(ctx -> {
                ctx.mob().getNavigation().stop();
                return true;
            }));

    public static final Ref LOOK_AT = action(a("look_at")
            .reads("key", Type.TARGET).param("ticks", Param.INT, 40)
            .describe("key のエンティティ・ブロックの方を ticks の間見る（0 で 1 tick）", "Looks at the entity or block at key for ticks (0 = one tick)")
            .block("{target} を {ticks} tick の間見る", "look at {target} for {ticks} ticks"),
            p -> new LookAt(p.str("key"), p.integer("ticks")));

    private static final class LookAt extends BtNode {
        private final String key;
        private final int ticks;
        private int startedAt;

        LookAt(String key, int ticks) {
            this.key = key;
            this.ticks = ticks;
        }

        @Override
        protected void start(Context ctx) {
            startedAt = ctx.now();
        }

        @Override
        protected Status update(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            Object target = ctx.blackboard().get(key);
            if (target instanceof Entity e) mob.getLookControl().setLookAt(e, 10.0F, (float) mob.getMaxHeadXRot());
            else if (target instanceof BlockPos pos) mob.getLookControl().setLookAt(Vec3.atCenterOf(pos));
            else return Status.FAILURE;
            return ctx.now() - startedAt >= ticks ? Status.SUCCESS : Status.RUNNING;
        }
    }

    public static final Ref LOOK_AROUND = action(a("look_around")
            .describe("ランダムな方向を 1〜2 秒見回す", "Looks in a random direction for 1-2 seconds")
            .block("周りを見回す", "look around"),
            p -> new LookAround());

    private static final class LookAround extends BtNode {
        private double relX, relZ;
        private int lookTime;

        @Override
        protected void start(Context ctx) {
            double angle = Math.PI * 2 * ctx.mob().getRandom().nextDouble();
            relX = Math.cos(angle);
            relZ = Math.sin(angle);
            lookTime = 20 + ctx.mob().getRandom().nextInt(20);
        }

        @Override
        protected Status update(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            mob.getLookControl().setLookAt(mob.getX() + relX, mob.getEyeY(), mob.getZ() + relZ);
            return --lookTime <= 0 ? Status.SUCCESS : Status.RUNNING;
        }
    }

    public static final Ref WAIT = action(a("wait")
            .param("ticks", Param.INT, 20)
            .describe("ticks の間待つ（0 で終わらない）", "Waits for ticks (0 = forever)")
            .block("{ticks} tick 待つ（0 はずっと）", "wait {ticks} ticks (0 is forever)"),
            p -> new Wait(p.integer("ticks")));

    private static final class Wait extends BtNode {
        private final int ticks;
        private int startedAt;

        Wait(int ticks) {
            this.ticks = ticks;
        }

        @Override
        protected void start(Context ctx) {
            startedAt = ctx.now();
        }

        @Override
        protected Status update(Context ctx) {
            return ticks > 0 && ctx.now() - startedAt >= ticks ? Status.SUCCESS : Status.RUNNING;
        }
    }

    // ==========================================
    // 戦闘
    // ==========================================

    /** 攻撃の相手（黒板のエンティティ）を追う行動の共通部分。相手が倒れたら成功、最初から居なければ失敗。 */
    private abstract static class Engage extends Moving {
        protected final String key;
        protected boolean engaged;
        @Nullable
        protected LivingEntity target;

        Engage(String key) {
            this.key = key;
        }

        @Override
        protected void begin(Context ctx) {
            target = ctx.blackboard().entity(key) instanceof LivingEntity le && BtSensing.attackable(ctx.mob(), le) ? le : null;
            engaged = target != null;
            // 攻撃中はバニラの攻撃対象にも入れる（特性・他のモブからの参照用）
            if (target != null) ctx.mob().setTarget(target);
            onEngage(ctx);
        }

        protected void onEngage(Context ctx) {
        }

        @Override
        protected Status update(Context ctx) {
            if (target == null) return Status.FAILURE;
            if (!target.isAlive() || target.isRemoved()) return Status.SUCCESS;
            if (!BtSensing.attackable(ctx.mob(), target)) return Status.FAILURE;
            // 見失うほど離れたら諦める
            double giveUp = ctx.mob().traitManager.getSensingRangeMax() + 8.0;
            if (ctx.mob().distanceToSqr(target) > giveUp * giveUp) return Status.FAILURE;
            return fight(ctx, target);
        }

        protected abstract Status fight(Context ctx, LivingEntity target);

        @Override
        protected void end(Context ctx, boolean interrupted) {
            if (target != null && ctx.mob().getTarget() == target) ctx.mob().setTarget(null);
            target = null;
        }
    }

    public static final Ref ATTACK_MELEE = action(a("attack_melee")
            .reads("key", Type.ENTITY).param("speed", Param.DOUBLE, 1.2).param("cooldown", Param.INT, 20).param("hits", Param.INT, 0)
            .describe("key の相手を追いかけて殴る。相手が倒れたら成功（hits > 0 なら hits 回当てたら成功）",
                    "Chases and hits the entity at key; succeeds when it falls (or after hits hits when hits > 0)")
            .block("{target} を速さ {speed} で追いかけて殴る", "chase and hit {target} at speed {speed}"),
            p -> new AttackMelee(p.str("key"), p.num("speed"), p.integer("cooldown"), p.integer("hits")));

    /** バニラの MeleeAttackGoal 相当（経路は 4〜10 tick ごとに引き直し、遠いほど間隔をあける）。 */
    private static final class AttackMelee extends Engage {
        private final double speed;
        private final int cooldown;
        private final int hits;
        private int lastAttack = Integer.MIN_VALUE / 2;
        private int pathDelay;
        private int failedPaths;
        private int hitsDone;
        /** 要求した経路の結果をまだ数えていない。 */
        private boolean awaitingPath;

        AttackMelee(String key, double speed, int cooldown, int hits) {
            super(key);
            this.speed = speed;
            this.cooldown = cooldown;
            this.hits = hits;
        }

        @Override
        protected void onEngage(Context ctx) {
            pathDelay = 0;
            failedPaths = 0;
            hitsDone = 0;
            awaitingPath = false;
        }

        /** 経路の結果を 1 回だけ数える（失敗が 5 回続き、届かなければ諦める）。 */
        private boolean countPathResult(CustomBioMobEntity mob, LivingEntity target) {
            if (!awaitingPath || pathPending()) return true;
            awaitingPath = false;
            if (path != null && path.ok()) {
                failedPaths = 0;
                return true;
            }
            pathDelay += 15;
            return ++failedPaths < 5 || mob.isWithinMeleeAttackRange(target);
        }

        @Override
        protected Status fight(Context ctx, LivingEntity target) {
            CustomBioMobEntity mob = ctx.mob();
            mob.getLookControl().setLookAt(target, 30.0F, 30.0F);
            if (!countPathResult(mob, target)) return Status.FAILURE;
            if (!awaitingPath && --pathDelay <= 0) {
                double d = mob.distanceToSqr(target);
                pathDelay = 4 + mob.getRandom().nextInt(7);
                if (d > 1024.0) pathDelay += 10;
                else if (d > 256.0) pathDelay += 5;
                pathTo(ctx, target, mob.getSafeSpeed(speed));
                awaitingPath = true;
                if (!countPathResult(mob, target)) return Status.FAILURE;
            }
            boolean inRange = mob.isWithinMeleeAttackRange(target);
            // 経路は相手のブロックの手前で終わる。小柄なモブはそこから届かないので、最後は相手へ直接寄る
            if (!inRange && mob.getNavigation().isDone()) {
                mob.getMoveControl().setWantedPosition(target.getX(), target.getY(), target.getZ(), mob.getSafeSpeed(speed));
            }
            if (ctx.now() - lastAttack >= cooldown && inRange && mob.getSensing().hasLineOfSight(target)) {
                lastAttack = ctx.now();
                mob.swing(InteractionHand.MAIN_HAND, true);
                mob.doHurtTarget(target);
                if (hits > 0 && ++hitsDone >= hits) return Status.SUCCESS;
            }
            return Status.RUNNING;
        }
    }

    public static final Ref SHOOT = action(a("shoot")
            .reads("key", Type.ENTITY).param("speed", Param.DOUBLE, 1.0).param("range", Param.DOUBLE, 12.0).param("cooldown", Param.INT, 30).param("consume", Param.BOOL, false)
            .describe("key の相手と range 以内の距離を保ち、見えていれば矢を撃つ。相手が倒れたら成功（consume なら矢を消費し、無ければ失敗）",
                    "Keeps within range of the entity at key and shoots arrows when in sight; succeeds when it falls "
                            + "(consume: uses arrows from the inventory and fails without them)")
                            .block("{target} を {range} マス以内から矢で撃つ", "shoot arrows at {target} within {range} blocks"),
            p -> new Shoot(p.str("key"), p.num("speed"), p.num("range"), p.integer("cooldown"), p.bool("consume")));

    private static final class Shoot extends Engage {
        private final double speed;
        private final double range;
        private final int cooldown;
        private final boolean consume;
        private int lastShot = Integer.MIN_VALUE / 2;

        Shoot(String key, double speed, double range, int cooldown, boolean consume) {
            super(key);
            this.speed = speed;
            this.range = range;
            this.cooldown = cooldown;
            this.consume = consume;
        }

        @Override
        protected Status fight(Context ctx, LivingEntity target) {
            CustomBioMobEntity mob = ctx.mob();
            mob.getLookControl().setLookAt(target, 30.0F, 30.0F);
            boolean canSee = mob.getSensing().hasLineOfSight(target);
            boolean inRange = mob.distanceToSqr(target) <= range * range;
            if (!inRange || !canSee) {
                if (ctx.now() % 10 == 0) pathTo(ctx, target, mob.getSafeSpeed(speed));
            } else {
                mob.getNavigation().stop();
            }
            if (ctx.now() - lastShot >= cooldown && canSee && inRange) {
                if (consume && !takeArrow(mob)) return Status.FAILURE;
                shootArrow(mob, target);
                lastShot = ctx.now();
            }
            return Status.RUNNING;
        }

        private static boolean takeArrow(CustomBioMobEntity mob) {
            for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
                ItemStack stack = mob.inventory.getItem(i);
                if (stack.getItem() instanceof ArrowItem && !stack.isEmpty()) {
                    stack.shrink(1);
                    return true;
                }
            }
            return false;
        }
    }

    /** モブから対象へ矢を放つ（拾えない矢）。 */
    static void shootArrow(CustomBioMobEntity mob, LivingEntity target) {
        Arrow arrow = new Arrow(EntityType.ARROW, mob.level());
        arrow.setOwner(mob);
        arrow.setPos(mob.getX(), mob.getEyeY() - 0.1D, mob.getZ());
        double d0 = target.getX() - mob.getX(), d1 = target.getY(0.33D) - arrow.getY(), d2 = target.getZ() - mob.getZ();
        arrow.shoot(d0, d1 + Math.sqrt(d0 * d0 + d2 * d2) * 0.2D, d2, 1.6f, 1.0f);
        arrow.setBaseDamage(arrow.getBaseDamage() + mob.getAttributeValue(Attributes.ATTACK_DAMAGE));
        mob.level().addFreshEntity(arrow);
        mob.swing(InteractionHand.MAIN_HAND, true);
    }

    public static final Ref EXPLODE = action(a("explode")
            .reads("key", Type.TARGET).param("distance", Param.DOUBLE, 3.0).param("fuse", Param.INT, 30).param("power", Param.DOUBLE, 3.0)
            .describe("key が distance 以内にある間 fuse tick 導火線を燃やし、自爆する（離れたら失敗）",
                    "Burns a fuse for fuse ticks while key stays within distance, then explodes (fails if it moves away)")
                    .block("{target} のそばで自爆する", "explode next to {target}"),
            p -> new Explode(p.str("key"), p.num("distance"), p.integer("fuse"), (float) p.num("power")));

    private static final class Explode extends Moving {
        private final String key;
        private final double distance;
        private final int fuse;
        private final float power;
        private int burnt;

        Explode(String key, double distance, int fuse, float power) {
            this.key = key;
            this.distance = distance;
            this.fuse = fuse;
            this.power = power;
        }

        @Override
        protected void begin(Context ctx) {
            burnt = 0;
        }

        @Override
        protected Status update(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            Object target = ctx.blackboard().get(key);
            if (BtSensing.distanceTo(mob, target) > distance) return Status.FAILURE;
            mob.getNavigation().stop();
            Vec3 at = ctx.blackboard().position(key);
            if (at != null) mob.getLookControl().setLookAt(at);
            if (burnt++ == 0) mob.playSound(SoundEvents.CREEPER_PRIMED, 1.0F, 0.5F);
            if (burnt < fuse) return Status.RUNNING;
            mob.level().explode(mob, mob.getX(), mob.getY(), mob.getZ(), mob.getSafeExplosionPower(power), Level.ExplosionInteraction.MOB);
            mob.kill();
            if (mob.isAlive()) mob.discard();
            return Status.SUCCESS;
        }
    }

    // ==========================================
    // エンティティへの操作
    // ==========================================

    public static final Ref PICK_UP = action(a("pick_up")
            .reads("key", Type.ENTITY)
            .describe("操作可能距離にある key のアイテムを拾う", "Picks up the item at key within interact range")
            .block("{target} を拾う", "pick up {target}"),
            p -> {
                String key = p.str("key");
                return BtNode.instant(ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (!(ctx.blackboard().entity(key) instanceof ItemEntity item)) return false;
                    double reach = Math.max(mob.traitManager.getInteractRange(), 1.5);
                    if (mob.distanceToSqr(item) > reach * reach) return false;
                    int before = item.getItem().getCount();
                    ItemStack remainder = mob.inventory.addItem(item.getItem().copy());
                    if (remainder.getCount() == before) return false;
                    mob.take(item, before - remainder.getCount());
                    if (remainder.isEmpty()) item.discard();
                    else item.setItem(remainder);
                    mob.onItemPickup(item);
                    ctx.blackboard().remove(key);
                    return true;
                });
            });

    public static final Ref BREED = action(a("breed")
            .reads("key", Type.ENTITY)
            .describe("操作可能距離にある key の動物に、インベントリの餌を与えて繁殖させる", "Feeds the animal at key within interact range from the inventory to breed it")
            .block("{target} に餌をやって繁殖させる", "feed {target} to breed it"),
            p -> {
                String key = p.str("key");
                return BtNode.instant(ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (!(ctx.blackboard().entity(key) instanceof Animal animal)) return false;
                    double reach = Math.max(mob.traitManager.getInteractRange(), 2.5);
                    if (mob.distanceToSqr(animal) > reach * reach || animal.getAge() != 0 || !animal.canFallInLove()) return false;
                    for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
                        ItemStack stack = mob.inventory.getItem(i);
                        if (animal.isFood(stack)) {
                            stack.shrink(1);
                            animal.setInLove(mob.getFakePlayer());
                            mob.swing(InteractionHand.MAIN_HAND, true);
                            ctx.blackboard().remove(key);
                            return true;
                        }
                    }
                    return false;
                });
            });

    // ==========================================
    // ブロックへの操作
    // ==========================================

    public static final Ref MINE = action(a("mine")
            .reads("key", Type.BLOCK)
            .describe("key のブロックを掘る（壊れたら成功し、key を消す。中断すると掘りかけは元に戻る）",
                    "Mines the block at key (succeeds when it breaks and clears key; progress resets when interrupted)")
                    .block("{target} のブロックを掘る", "mine the block at {target}"),
            p -> new Mine(p.str("key")));

    private static final class Mine extends BtNode {
        private final String key;

        Mine(String key) {
            this.key = key;
        }

        @Override
        protected void start(Context ctx) {
            ctx.claim(Resource.MINE, this);
        }

        @Override
        protected Status update(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            BlockPos pos = ctx.blackboard().block(key);
            if (pos == null) return Status.FAILURE;
            BlockState state = mob.level().getBlockState(pos);
            if (state.isAir() || state.getDestroySpeed(mob.level(), pos) < 0) return Status.FAILURE;
            double reach = Math.max(mob.traitManager.getInteractRange(), 2.0) + 1.5;
            if (mob.distanceToSqr(Vec3.atCenterOf(pos)) > reach * reach) return Status.FAILURE;
            mob.getLookControl().setLookAt(Vec3.atCenterOf(pos));
            if (!mob.tickMining(pos)) return Status.RUNNING;
            ctx.blackboard().remove(key);
            return Status.SUCCESS;
        }

        @Override
        protected void stop(Context ctx, boolean interrupted) {
            if (ctx.release(Resource.MINE, this)) ctx.mob().fakePlayerContext.resetMining();
        }
    }

    public static final Ref PLACE_BLOCK = action(a("place_block")
            .reads("key", Type.BLOCK).param("block", Param.STRING)
            .describe("インベントリの block を 1 つ使い、key の位置に置く", "Places one block from the inventory at key")
            .block("{block} を {target} に置く", "place {block} at {target}"),
            p -> {
                String key = p.str("key");
                Block block = BtConditions.requireBlock(p, "block");
                Item item = block.asItem();
                return BtNode.instant(ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    BlockPos pos = ctx.blackboard().block(key);
                    if (pos == null || !mob.level().getBlockState(pos).canBeReplaced()) return false;
                    for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
                        ItemStack stack = mob.inventory.getItem(i);
                        if (stack.is(item) && !stack.isEmpty()) {
                            if (!placeWithEvent(mob, pos, block.defaultBlockState())) return false;
                            ItemMoves.copyToPlaced(mob.level(), pos, stack);
                            stack.shrink(1);
                            mob.swing(InteractionHand.MAIN_HAND, true);
                            return true;
                        }
                    }
                    return false;
                });
            });

    /** 設置イベントを出して置く（取り消されたら戻して false）。 */
    private static boolean placeWithEvent(CustomBioMobEntity mob, BlockPos pos, BlockState state) {
        if (!(mob.level() instanceof ServerLevel level)) return false;
        BlockSnapshot snapshot = BlockSnapshot.create(level.dimension(), level, pos);
        if (!level.setBlock(pos, state, 3)) return false;
        if (EventHooks.onBlockPlace(mob, snapshot, Direction.UP)) {
            snapshot.restore();
            return false;
        }
        return true;
    }

    public static final Ref INTERACT = action(a("interact")
            .reads("key", Type.BLOCK)
            .describe("key のブロックを右クリック（操作）する", "Right-clicks (uses) the block at key")
            .block("{target} のブロックを右クリックする", "right-click the block at {target}"),
            p -> {
                String key = p.str("key");
                return BtNode.instant(ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    BlockPos pos = ctx.blackboard().block(key);
                    if (pos == null || !(mob.level() instanceof ServerLevel)) return false;
                    var fakePlayer = mob.getFakePlayer();
                    if (fakePlayer == null) return false;
                    BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
                    var result = fakePlayer.gameMode.useItemOn(fakePlayer, mob.level(), fakePlayer.getItemInHand(InteractionHand.MAIN_HAND),
                            InteractionHand.MAIN_HAND, hit);
                    mob.swing(InteractionHand.MAIN_HAND, true);
                    return result.consumesAction();
                });
            });

    public static final Ref PLACE_TORCH = action(a("place_torch")
            .param("light", Param.INT, 8)
            .describe("足元の明るさが light 未満なら、インベントリの松明を 1 本使って足元に置く",
                    "Places a torch from the inventory at the feet when the light level there is below light")
                    .block("足元の明るさが {light} 未満なら松明を置く", "place a torch if light at the feet is below {light}"),
            p -> {
                int light = p.integer("light");
                return BtNode.instant(ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (!mob.onGround()) return false;
                    BlockPos feet = mob.blockPosition();
                    Level level = mob.level();
                    if (!level.getBlockState(feet).isAir() || level.getMaxLocalRawBrightness(feet) >= light
                            || !Blocks.TORCH.defaultBlockState().canSurvive(level, feet)) return false;
                    int slot = -1;
                    for (int i = 0; i < mob.inventory.getContainerSize() && slot < 0; i++) {
                        if (mob.inventory.getItem(i).is(Items.TORCH)) slot = i;
                    }
                    if (slot < 0 || !placeWithEvent(mob, feet, Blocks.TORCH.defaultBlockState())) return false;
                    mob.inventory.getItem(slot).shrink(1);
                    mob.inventory.setChanged();
                    mob.swing(InteractionHand.MAIN_HAND, true);
                    return true;
                });
            });

    public static final Ref FISH = action(a("fish")
            .reads("key", Type.BLOCK).param("min_wait", Param.INT, 200).param("max_wait", Param.INT, 600)
            .describe("key の水辺（4 ブロック以内）で min_wait〜max_wait tick 待ち、釣りのルートテーブルから獲物を得る",
                    "Waits min_wait to max_wait ticks by the water at key (within 4 blocks) and gets a catch from the fishing loot table")
                    .block("{target} の水辺で釣りをする", "fish at the water at {target}"),
            p -> new Fish(p.str("key"), p.integer("min_wait"), p.integer("max_wait")));

    private static final class Fish extends Moving {
        private static final double CAST_DISTANCE = 4.5;
        private final String key;
        private final int minWait;
        private final int maxWait;
        private int wait;

        Fish(String key, int minWait, int maxWait) {
            this.key = key;
            this.minWait = minWait;
            this.maxWait = Math.max(minWait, maxWait);
        }

        @Override
        protected void begin(Context ctx) {
            wait = minWait + ctx.mob().getRandom().nextInt(maxWait - minWait + 1);
        }

        @Override
        protected Status update(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            BlockPos water = ctx.blackboard().block(key);
            if (water == null || mob.level().getFluidState(water).getType() != Fluids.WATER) return Status.FAILURE;
            Vec3 center = Vec3.atCenterOf(water);
            if (mob.distanceToSqr(center) > CAST_DISTANCE * CAST_DISTANCE) return Status.FAILURE;
            mob.getNavigation().stop();
            mob.getLookControl().setLookAt(center.x, center.y, center.z);
            if (--wait > 0) return Status.RUNNING;
            if (mob.level() instanceof ServerLevel level) {
                LootParams params = new LootParams.Builder(level)
                        .withParameter(LootContextParams.ORIGIN, center)
                        .withParameter(LootContextParams.TOOL, new ItemStack(Items.FISHING_ROD))
                        .withParameter(LootContextParams.THIS_ENTITY, mob)
                        .create(LootContextParamSets.FISHING);
                LootTable table = level.getServer().reloadableRegistries().getLootTable(BuiltInLootTables.FISHING);
                for (ItemStack stack : table.getRandomItems(params)) {
                    ItemStack rest = mob.inventory.addItem(stack);
                    if (!rest.isEmpty()) mob.spawnAtLocation(rest);
                }
            }
            mob.swing(InteractionHand.MAIN_HAND, true);
            mob.playSound(SoundEvents.FISHING_BOBBER_RETRIEVE, 1.0F, 1.0F);
            return Status.SUCCESS;
        }
    }

    // ==========================================
    // インベントリ・容器
    // ==========================================

    /** 材料 1 種（{@code "minecraft:stick*2"}）。 */
    private record Ingredient(Item item, int count) {
    }

    /** {@code "id*個数,id*個数"} を解析する（作るときに 1 度だけ。誤りは引数名を含む例外）。 */
    private static List<Ingredient> parseIngredients(Params p, String name) {
        List<Ingredient> out = new ArrayList<>();
        for (String part : p.str(name).split(",")) {
            if (part.isBlank()) continue;
            String[] itemAndCount = part.trim().split("\\*");
            ResourceLocation id = ResourceLocation.tryParse(itemAndCount[0].trim());
            if (itemAndCount.length > 2 || id == null || !BuiltInRegistries.ITEM.containsKey(id)) {
                throw new IllegalArgumentException(p.owner() + ": 引数 " + name + " の書式は \"ID*個数,ID*個数\"（不正な部分: " + part.trim() + "）");
            }
            int count;
            try {
                count = itemAndCount.length == 2 ? Integer.parseInt(itemAndCount[1].trim()) : 1;
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(p.owner() + ": 引数 " + name + " の個数が数値ではない: " + part.trim());
            }
            out.add(new Ingredient(BuiltInRegistries.ITEM.get(id), count));
        }
        if (out.isEmpty()) throw new IllegalArgumentException(p.owner() + ": 引数 " + name + " が空");
        return out;
    }

    private static int countInInventory(CustomBioMobEntity mob, Item item) {
        int n = 0;
        for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
            ItemStack stack = mob.inventory.getItem(i);
            if (stack.is(item)) n += stack.getCount();
        }
        return n;
    }

    public static final Ref CRAFT = action(a("craft")
            .param("result", Param.STRING).param("count", Param.INT, 1).param("ingredients", Param.STRING)
            .describe("インベントリの材料（\"ID*個数,…\"）を使って result を count 個作る", "Crafts count of result from inventory ingredients (\"ID*count,...\")")
            .block("{ingredients} から {result} を {count} 個作る", "craft {count} of {result} from {ingredients}"),
            p -> {
                List<Ingredient> ingredients = parseIngredients(p, "ingredients");
                Item result = requireItem(p, "result");
                int count = p.integer("count");
                return BtNode.instant(ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    for (Ingredient ing : ingredients) {
                        if (countInInventory(mob, ing.item()) < ing.count()) return false;
                    }
                    for (Ingredient ing : ingredients) {
                        int required = ing.count();
                        for (int i = 0; i < mob.inventory.getContainerSize() && required > 0; i++) {
                            ItemStack stack = mob.inventory.getItem(i);
                            if (stack.is(ing.item())) {
                                int take = Math.min(stack.getCount(), required);
                                stack.shrink(take);
                                required -= take;
                            }
                        }
                    }
                    ItemStack remainder = mob.inventory.addItem(new ItemStack(result, count));
                    if (!remainder.isEmpty()) mob.spawnAtLocation(remainder);
                    mob.swing(InteractionHand.MAIN_HAND, true);
                    return true;
                });
            });

    public static final Ref FURNACE_PUT = action(a("furnace_put")
            .reads("key", Type.BLOCK).param("item", Param.STRING).param("count", Param.INT, 1).param("slot", Param.STRING, "input")
            .describe("key のかまどの slot（input / fuel）にインベントリの item を count 個まで入れる",
                    "Puts up to count of item from the inventory into slot (input / fuel) of the furnace at key")
                    .block("{target} のかまどの {slot} に {item} を {count} 個入れる", "put {count} of {item} into the {slot} of the furnace at {target}"),
            p -> {
                String key = p.str("key");
                Item item = requireItem(p, "item");
                int count = p.integer("count");
                String slotName = p.str("slot").toLowerCase(Locale.ROOT);
                if (!slotName.equals("input") && !slotName.equals("fuel")) {
                    throw new IllegalArgumentException(p.owner() + ": 引数 slot は input か fuel（渡された値: " + p.str("slot") + "）");
                }
                int slot = slotName.equals("fuel") ? 1 : 0;
                return BtNode.instant(ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    BlockPos pos = ctx.blackboard().block(key);
                    if (pos == null || !(mob.level().getBlockEntity(pos) instanceof Container f)) return false;
                    int moved = 0;
                    for (int i = 0; i < mob.inventory.getContainerSize() && moved < count; i++) {
                        ItemStack stack = mob.inventory.getItem(i);
                        if (!stack.is(item)) continue;
                        ItemStack in = f.getItem(slot);
                        if (in.isEmpty() || (ItemStack.isSameItemSameComponents(in, stack) && in.getCount() < in.getMaxStackSize())) {
                            int move = Math.min(stack.getCount(), Math.min(count - moved, Math.min(f.getMaxStackSize(), stack.getMaxStackSize()) - in.getCount()));
                            if (move <= 0) continue;
                            if (in.isEmpty()) f.setItem(slot, stack.split(move));
                            else {
                                in.grow(move);
                                stack.shrink(move);
                            }
                            moved += move;
                        }
                    }
                    if (moved == 0) return false;
                    f.setChanged();
                    mob.swing(InteractionHand.MAIN_HAND, true);
                    return true;
                });
            });

    public static final Ref CONTAINER_TAKE = action(a("container_take")
            .reads("key", Type.BLOCK).param("item", Param.STRING).param("count", Param.INT, 1)
            .describe("key の容器（チェスト等）から item を count 個まで取り出す", "Takes up to count of item from the container at key")
            .block("{target} の容器から {item} を {count} 個取り出す", "take {count} of {item} from the container at {target}"),
            p -> {
                String key = p.str("key");
                Item item = requireItem(p, "item");
                int count = p.integer("count");
                return BtNode.instant(ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    BlockPos pos = ctx.blackboard().block(key);
                    if (pos == null || !(mob.level().getBlockEntity(pos) instanceof Container chest)) return false;
                    int needed = count;
                    for (int j = 0; j < chest.getContainerSize() && needed > 0; j++) {
                        ItemStack stack = chest.getItem(j);
                        if (stack.isEmpty() || !stack.is(item)) continue;
                        ItemStack taken = chest.removeItem(j, Math.min(stack.getCount(), needed));
                        needed -= taken.getCount();
                        ItemStack rest = mob.inventory.addItem(taken);
                        if (!rest.isEmpty()) mob.spawnAtLocation(rest);
                    }
                    if (needed == count) return false;
                    chest.setChanged();
                    mob.swing(InteractionHand.MAIN_HAND, true);
                    return true;
                });
            });

    // ==========================================
    // 黒板
    // ==========================================

    public static final Ref CLEAR = action(a("clear")
            .reads("key", Type.ANY)
            .describe("黒板の key を消す", "Removes key from the blackboard"),
            p -> {
                String key = p.str("key");
                return BtNode.instant(ctx -> {
                    ctx.blackboard().remove(key);
                    return true;
                });
            });
}
