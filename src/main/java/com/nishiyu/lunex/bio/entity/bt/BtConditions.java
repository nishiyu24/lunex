package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.script.lang.decl.Param;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.Blackboard.Type;
import com.nishiyu.lunex.bio.entity.bt.BtNode.Condition;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec.Builder;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec.Params;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec.Ref;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;


/**
 * 条件の葉（{@code bt.cond.*}。レジストリ {@code lunex:bt_node} の {@code condition/<名前>}。COMPILATION_SPEC §10.5 PT）。
 * <p>
 * 条件はワールドを変えず（黒板への書き込みを除く）、1 tick で成功か失敗を返す。旧 Goal 条件部品（{@code GoalConditions}）を移したもの。
 * 旧「モブに 1 つのターゲット欄」は黒板のキー（{@code key} / {@code store}）に置き換えた。
 * <p>
 * <b>PE-2・PE-4</b>: 条件の結果は、ノードごとのセンサー（{@link Sensor}。種類は {@link ModSensors}）の値だけから決める。
 * イベント駆動の評価は、評価の間もそのセンサーを見回り、値が変わったときだけ木を評価し直す。確率（{@code chance}）は
 * 当たる時刻を先に引いて予約する（{@link Chance}）。
 */
public final class BtConditions {

    private BtConditions() {
    }

    static void bootstrap() {
    }

    private static Builder c(String name) {
        return BtNodeSpec.condition(name);
    }

    @FunctionalInterface
    private interface Compiler {
        BtNode.Test compile(Params p);
    }

    private static Ref condition(Builder builder, Compiler compiler) {
        return BtNodes.register(builder.create((p, children) -> new Condition(compiler.compile(p))));
    }

    /** 関数から作るセンサー（ノードごとに 1 つ）。 */
    private static Sensor sensor(SensorSpec.Ref kind, java.util.function.Function<BtNode.Context, Object> sample) {
        return new Sensor(kind) {
            @Override
            protected Object sample(BtNode.Context ctx) {
                return sample.apply(ctx);
            }
        };
    }

    /** 真偽のセンサーを読む。 */
    private static boolean sensed(BtNode.Context ctx, Sensor sensor) {
        return Boolean.TRUE.equals(ctx.sense(sensor));
    }

    private static Item requireItem(Params p, String name) {
        Item item = p.item(name);
        if (item == null) throw new IllegalArgumentException(p.owner() + ": 引数 " + name + " のアイテム " + p.str(name) + " が登録されていない");
        return item;
    }

    static Block requireBlock(Params p, String name) {
        Block block = p.block(name);
        if (block == null) throw new IllegalArgumentException(p.owner() + ": 引数 " + name + " のブロック " + p.str(name) + " が登録されていない");
        return block;
    }

    // ==========================================
    // 黒板の値
    // ==========================================

    public static final Ref HAS = condition(c("has")
            .reads("key", Type.ANY)
            .describe("黒板に key の値がある（消えた・死んだエンティティは無いものとする）", "The blackboard holds a value for key (removed or dead entities count as none)"),
            p -> {
                String key = p.str("key");
                Sensor memory = sensor(ModSensors.MEMORY, ctx -> ctx.blackboard().get(key));
                return ctx -> ctx.sense(memory) != null;
            });

    public static final Ref IS_TYPE = condition(c("is_type")
            .reads("key", Type.TARGET).param("type", Param.STRING)
            .describe("key のエンティティ・ブロックが type（ID か @monster 等）である", "The entity or block at key is of type (an ID or @monster etc.)")
            .block("{target} の種類が {type}", "{target} is of type {type}"),
            p -> {
                String key = p.str("key");
                String text = p.str("type");
                boolean group = text.startsWith("@");
                ResourceLocation id = group ? null : p.id("type");
                boolean isEntity = group || (id != null && net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.containsKey(id));
                Block block = group ? null : p.block("type");
                if (!isEntity && block == null) {
                    throw new IllegalArgumentException(p.owner() + ": 引数 type の " + text + " はエンティティ種別にもブロックにも登録されていない");
                }
                Predicate<Entity> entity = isEntity ? BtSensing.entityType(p.owner(), "type", text) : e -> false;
                Sensor target = sensor(ModSensors.TARGET, ctx -> {
                    Object v = ctx.blackboard().get(key);
                    if (v instanceof Entity e) return entity.test(e);
                    if (v instanceof BlockPos pos) return block != null && ctx.mob().level().getBlockState(pos).is(block);
                    return false;
                });
                return ctx -> sensed(ctx, target);
            });

    public static final Ref NEAR = condition(c("near")
            .reads("key", Type.TARGET).param("distance", Param.DOUBLE, 0.0)
            .describe("key のエンティティ・ブロックまでが distance 以内（0 で操作可能距離）", "The entity or block at key is within distance (0 = interact range)")
            .block("{target} まで {distance} マス以内（0 は手の届く距離）", "{target} is within {distance} blocks (0 is reach)"),
            p -> {
                String key = p.str("key");
                double distance = p.num("distance");
                Sensor.Hysteresis inside = new Sensor.Hysteresis();
                Sensor near = sensor(ModSensors.DISTANCE, ctx -> {
                    double d = BtSensing.distanceTo(ctx.mob(), ctx.blackboard().get(key));
                    double reach = BtSensing.reach(ctx.mob(), distance);
                    return inside.update(d <= reach, d <= reach + BtConditions.DISTANCE_MARGIN);
                });
                return ctx -> sensed(ctx, near);
            });

    public static final Ref CAN_SEE = condition(c("can_see")
            .reads("key", Type.ENTITY)
            .describe("key のエンティティが見えている", "The entity at key is in sight")
            .block("{target} が見えている", "{target} is in sight"),
            p -> {
                String key = p.str("key");
                Sensor sight = sensor(ModSensors.SIGHT, ctx -> ctx.mob().canSeeEntity(ctx.blackboard().entity(key)));
                return ctx -> sensed(ctx, sight);
            });

    // ==========================================
    // 周辺
    // ==========================================

    /** 周辺探索の結果（ノードごとに 1 つ）。 */
    private static final class Scan {
        int nextCheck = BtSensing.UNSCHEDULED;
        @Nullable
        Entity found;
        /** type と filter を合わせた判定（ノードはモブ 1 体に 1 つなので、モブに結び付けて 1 回だけ作る）。 */
        @Nullable
        Predicate<Entity> match;
        @Nullable
        Predicate<Entity> filter;
    }

    public static final Ref ENTITY_NEAR = condition(c("entity_near")
            .param("type", Param.STRING).param("radius", Param.INT, 0).writesOptional("store", Type.ENTITY).param("filter", Param.STRING, "")
            .describe("radius 以内（0 で感知範囲）に見えている type（ID か @monster / @animal / @player / @item / @living）がいる。"
                            + "最も近いものを store に書く。filter: attackable / breedable / pickable",
                    "A visible type (ID or @monster / @animal / @player / @item / @living) is within radius (0 = sensing range); "
                            + "the nearest is written to store. filter: attackable / breedable / pickable"),
            p -> {
                Predicate<Entity> type = BtSensing.entityType(p.owner(), "type", p.str("type"));
                double radius = p.num("radius");
                String store = p.key("store");
                String filterName = p.str("filter");
                if (!BtSensing.FILTERS.contains(filterName)) {
                    throw new IllegalArgumentException(p.owner() + ": 引数 filter は " + BtSensing.FILTERS + " のどれか（渡された値: " + filterName + "）");
                }
                Scan scan = new Scan();
                Sensor nearest = sensor(ModSensors.ENTITY, ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (scan.match == null) {
                        scan.filter = BtSensing.filter(mob, filterName);
                        scan.match = type.and(scan.filter);
                    }
                    double r = BtSensing.sensingRadius(mob, radius);
                    // 探索は SEARCH_INTERVAL ごとで、時刻はモブごとの位相でずらす（同時に読み込まれたモブが同じ tick に探索しない）。
                    // 間の tick は前回の結果がまだ有効かだけを確かめる
                    if (scan.nextCheck == BtSensing.UNSCHEDULED) scan.nextCheck = BtSensing.nextScan(mob, ctx.now(), BtSensing.SEARCH_INTERVAL);
                    if (ctx.now() >= scan.nextCheck) {
                        scan.nextCheck = BtSensing.nextScan(mob, ctx.now() + 1, BtSensing.SEARCH_INTERVAL);
                        scan.found = BtSensing.nearestVisible(mob, scan.match, r);
                    }
                    Entity e = scan.found;
                    if (e == null || !e.isAlive() || e.isRemoved() || !scan.filter.test(e) || mob.distanceToSqr(e) > r * r) {
                        scan.found = null;
                        return null;
                    }
                    return e;
                });
                return ctx -> {
                    if (!(ctx.sense(nearest) instanceof Entity e)) return false;
                    if (store != null) ctx.blackboard().set(store, e);
                    return true;
                };
            });

    /** ブロックの周辺探索（複数 tick に分けて進める）。 */
    private static final class BlockScan {
        int nextCheck = BtSensing.UNSCHEDULED;
        boolean result;
        @Nullable
        BlockSearch search;
    }

    public static final Ref BLOCK_NEAR = condition(c("block_near")
            .param("block", Param.STRING).param("radius", Param.INT, 0)
            .describe("radius 以内（0 で感知範囲・上限 16）に block がある（探索は数 tick に分けて進み、結果は 20 tick ごとに更新）",
                    "block exists within radius (0 = sensing range, max 16; the search spans several ticks, refreshed every 20 ticks)")
                    .block("近くの {radius} マス以内（0 は感知範囲）に {block} がある", "{block} is within {radius} blocks (0 is the sensing range)"),
            p -> {
                Block block = requireBlock(p, "block");
                double radius = p.num("radius");
                BlockScan scan = new BlockScan();
                Sensor found = sensor(ModSensors.BLOCK, ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (scan.nextCheck == BtSensing.UNSCHEDULED) scan.nextCheck = BtSensing.nextScan(mob, ctx.now(), BtSensing.SEARCH_INTERVAL);
                    if (scan.search == null && ctx.now() >= scan.nextCheck) {
                        int r = (int) Math.min(BtSensing.sensingRadius(mob, radius), BlockSearch.MAX_RADIUS);
                        scan.search = BlockSearch.forBlock(mob.blockPosition(), r, Math.min(r, 4), block);
                    }
                    if (scan.search != null && scan.search.step(mob.level(), BlockSearch.BLOCKS_PER_STEP)) {
                        scan.result = scan.search.foundAny();
                        scan.search = null;
                        scan.nextCheck = BtSensing.nextScan(mob, ctx.now() + 1, BtSensing.SEARCH_INTERVAL);
                    }
                    return scan.result;
                });
                return ctx -> sensed(ctx, found);
            });

    public static final Ref HURT_BY = condition(c("hurt_by")
            .writesOptional("store", Type.ENTITY).param("ticks", Param.INT, 100)
            .describe("ticks 以内に攻撃された（攻撃してよい相手のとき）。相手を store に書く",
                    "Was hurt within ticks by an attackable entity; the attacker is written to store"),
            p -> {
                String store = p.key("store");
                int ticks = p.integer("ticks");
                Sensor hurt = sensor(ModSensors.HURT, ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    LivingEntity attacker = mob.getLastHurtByMob();
                    if (attacker == null || mob.tickCount - mob.getLastHurtByMobTimestamp() > ticks) return null;
                    return BtSensing.attackable(mob, attacker) ? attacker : null;
                });
                return ctx -> {
                    ctx.watchEvent(MobEvent.Kind.HURT);
                    if (!(ctx.sense(hurt) instanceof LivingEntity attacker)) return false;
                    if (store != null) ctx.blackboard().set(store, attacker);
                    return true;
                };
            });

    public static final Ref ATTACKED = condition(c("attacked")
            .param("ticks", Param.INT, 100)
            .describe("ticks 以内に何かに攻撃された（相手を問わない）", "Was hurt by anything within ticks")
            .block("{ticks} tick 以内に攻撃された", "was attacked within {ticks} ticks"),
            p -> {
                int ticks = p.integer("ticks");
                Sensor hurt = sensor(ModSensors.HURT, ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    return mob.getLastHurtByMob() != null && mob.tickCount - mob.getLastHurtByMobTimestamp() <= ticks;
                });
                return ctx -> {
                    ctx.watchEvent(MobEvent.Kind.HURT);
                    return sensed(ctx, hurt);
                };
            });

    /** 主人（最寄りのプレイヤー）を脅かす相手の、最後に見た時刻。 */
    private static final class Threat {
        int nextCheck = BtSensing.UNSCHEDULED;
        @Nullable
        LivingEntity threat;
    }

    public static final Ref OWNER_THREAT = condition(c("owner_threat")
            .param("radius", Param.INT, 16).writesOptional("store", Type.ENTITY).param("ticks", Param.INT, 200)
            .describe("radius 以内の最寄りのプレイヤーを ticks 以内に攻撃した相手、またはそのプレイヤーが攻撃した相手がいる。相手を store に書く",
                    "Someone attacked, or was attacked by, the nearest player within radius in the last ticks; written to store"),
            p -> {
                double radius = p.num("radius");
                String store = p.key("store");
                int ticks = p.integer("ticks");
                Threat t = new Threat();
                Sensor threat = sensor(ModSensors.THREAT, ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (t.nextCheck == BtSensing.UNSCHEDULED) t.nextCheck = BtSensing.nextScan(mob, ctx.now(), 10);
                    if (ctx.now() >= t.nextCheck) {
                        t.nextCheck = BtSensing.nextScan(mob, ctx.now() + 1, 10);
                        t.threat = null;
                        Player player = mob.level().getNearestPlayer(mob, radius);
                        if (player != null && !player.isSpectator()) {
                            LivingEntity attacker = player.getLastHurtByMob();
                            LivingEntity victim = player.getLastHurtMob();
                            if (attacker != null && player.tickCount - player.getLastHurtByMobTimestamp() <= ticks && valid(mob, attacker)) {
                                t.threat = attacker;
                            } else if (victim != null && player.tickCount - player.getLastHurtMobTimestamp() <= ticks && valid(mob, victim)) {
                                t.threat = victim;
                            }
                        }
                    }
                    return t.threat == null || !t.threat.isAlive() ? null : t.threat;
                });
                return ctx -> {
                    if (!(ctx.sense(threat) instanceof LivingEntity e)) return false;
                    if (store != null) ctx.blackboard().set(store, e);
                    return true;
                };
            });

    private static boolean valid(CustomBioMobEntity mob, LivingEntity e) {
        return !(e instanceof Player) && BtSensing.attackable(mob, e);
    }

    // ==========================================
    // 自身
    // ==========================================

    public static final Ref IN_WATER = condition(c("in_water")
            .describe("水中にいる", "Is in water")
            .block("水中にいる", "is in water"),
            p -> state(ctx -> ctx.mob().isInWater() || ctx.mob().level().isWaterAt(ctx.mob().blockPosition().below())));

    public static final Ref ON_GROUND = condition(c("on_ground")
            .describe("地面に足がついている", "Is on the ground")
            .block("地面に足がついている", "is on the ground"),
            p -> state(ctx -> ctx.mob().onGround()));

    public static final Ref BURNING = condition(c("burning")
            .describe("燃えている", "Is burning")
            .block("燃えている", "is burning"),
            p -> state(ctx -> ctx.mob().isOnFire()));

    public static final Ref HEALTH_BELOW = condition(c("health_below")
            .param("percent", Param.DOUBLE)
            .describe("体力が percent % 以下", "Health is at or below percent %")
            .block("体力が {percent} % 以下", "health is {percent}% or less"),
            p -> {
                double percent = p.num("percent");
                Sensor.Hysteresis below = new Sensor.Hysteresis();
                Sensor health = sensor(ModSensors.HEALTH, ctx -> {
                    double ratio = ctx.mob().getHealth() / ctx.mob().getMaxHealth() * 100;
                    return below.update(ratio <= percent, ratio <= percent + BtConditions.HEALTH_MARGIN);
                });
                return ctx -> sensed(ctx, health);
            });

    public static final Ref HAS_ITEM = condition(c("has_item")
            .param("item", Param.STRING).param("count", Param.INT, 1)
            .describe("インベントリに item を count 個以上持っている", "Has at least count of item in the inventory")
            .block("{item} を {count} 個以上持っている", "has at least {count} of {item}"),
            p -> {
                Item item = requireItem(p, "item");
                int min = p.integer("count");
                Sensor inventory = sensor(ModSensors.INVENTORY, ctx -> countIn(ctx.mob().inventory, item, min));
                return ctx -> sensed(ctx, inventory);
            });

    public static final Ref HAS_EFFECT = condition(c("has_effect")
            .param("effect", Param.STRING)
            .describe("effect（ポーション効果の ID）を受けている", "Has the potion effect effect (an ID)")
            .block("効果 {effect} を受けている", "has effect {effect}"),
            p -> {
                ResourceLocation id = p.id("effect");
                if (id == null || !net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.containsKey(id)) {
                    throw new IllegalArgumentException(p.owner() + ": 引数 effect の効果 " + p.str("effect") + " が登録されていない");
                }
                return state(ctx -> {
                    for (var instance : ctx.mob().getActiveEffects()) {
                        if (instance.getEffect().is(id)) return true;
                    }
                    return false;
                });
            });

    public static final Ref DARK = condition(c("dark")
            .param("light", Param.INT, 8)
            .describe("足元の明るさが light 未満", "Light level at the feet is below light")
            .block("足元の明るさが {light} 未満", "light at the feet is below {light}"),
            p -> {
                int light = p.integer("light");
                Sensor.Hysteresis dark = new Sensor.Hysteresis();
                Sensor level = sensor(ModSensors.LIGHT, ctx -> {
                    int l = ctx.mob().level().getMaxLocalRawBrightness(ctx.mob().blockPosition());
                    return dark.update(l < light, l < light + 1);
                });
                return ctx -> sensed(ctx, level);
            });

    // ==========================================
    // 世界
    // ==========================================

    public static final Ref DAYTIME = condition(c("daytime")
            .describe("昼間である", "It is daytime")
            .block("昼間である", "it is daytime"),
            p -> {
                Sensor time = sensor(ModSensors.TIME, ctx -> ctx.mob().level().isDay());
                return ctx -> sensed(ctx, time);
            });

    /** 1 日の tick 数（{@code time_between} の範囲）。 */
    public static final int DAY_TICKS = 24000;

    public static final Ref TIME_BETWEEN = condition(c("time_between")
            .param("from", Param.INT).param("to", Param.INT)
            .describe("1 日の時刻（0〜24000 の tick。0 は朝 6 時、6000 は正午、12000 は夕方 6 時、18000 は真夜中）が from 以上 to 未満。"
                            + "from が to より大きければ日付をまたぐ（22000〜2000 など）。from と to が同じなら成功しない",
                    "The time of day (0-24000 ticks; 0 = 6 AM, 6000 = noon, 12000 = 6 PM, 18000 = midnight) is at least from and below to. "
                            + "When from is greater than to the range wraps past midnight (e.g. 22000-2000); equal values never succeed")
                            .block("時刻が {from} から {to} の間", "time is between {from} and {to}"),
            p -> {
                int from = p.integer("from");
                int to = p.integer("to");
                for (String name : new String[]{"from", "to"}) {
                    int v = p.integer(name);
                    if (v < 0 || v > DAY_TICKS) throw new IllegalArgumentException(p.owner() + ": 引数 " + name + " は 0 以上 " + DAY_TICKS + " 以下（" + v + "）");
                }
                Sensor time = sensor(ModSensors.TIME, ctx -> timeBetween(ctx.mob().level().getDayTime(), from, to));
                return ctx -> sensed(ctx, time);
            });

    /** {@code dayTime}（{@code Level#getDayTime}。日数を含む）が 1 日の中で {@code from} 以上 {@code to} 未満か（{@code from > to} なら日付をまたぐ）。 */
    public static boolean timeBetween(long dayTime, int from, int to) {
        int t = (int) Math.floorMod(dayTime, (long) DAY_TICKS);
        if (from == to) return false;
        return from < to ? t >= from && t < to : t >= from || t < to;
    }

    public static final Ref CHANCE = BtNodes.register(c("chance")
            .param("p", Param.DOUBLE)
            .describe("評価のたびに確率 p（0〜1）で成功する（当たる時刻を先に引いて予約する。毎 tick 評価したときと同じ分布）",
                    "Succeeds with probability p (0-1) per evaluation (the hit time is drawn ahead and scheduled; same distribution as evaluating every tick)")
            .create((p, children) -> new Chance(p.num("p"))));

    /**
     * 確率の条件。毎 tick 評価したときに初めて当たる tick（幾何分布）を先に引き、その時刻に評価し直すよう予約する。
     * 引いた時刻より後に評価された（その間この条件まで評価が届かなかった）ときは引き直す。乱数は文脈から取る（参照実装と比べられる）。
     */
    public static final class Chance extends BtNode {
        private static final int UNSET = Integer.MIN_VALUE;
        private final double p;
        private int hitAt = UNSET;

        public Chance(double p) {
            this.p = p;
        }

        @Override
        protected Status update(Context ctx) {
            int now = ctx.now();
            if (hitAt == UNSET || hitAt < now) hitAt = draw(now, p, ctx.nextRandom());
            if (hitAt == now) {
                hitAt = UNSET;
                return Status.SUCCESS;
            }
            ctx.wakeAt(hitAt);
            return Status.FAILURE;
        }

        /** {@code now} から毎 tick 確率 p で試したとき、初めて当たる tick。 */
        static int draw(int now, double p, double random) {
            if (p >= 1) return now;
            if (p <= 0 || Double.isNaN(p)) return Integer.MAX_VALUE;
            double u = 1.0 - random; // (0, 1]
            double k = Math.floor(Math.log(u) / Math.log1p(-p));
            long at = (long) now + (long) Math.min(k, Integer.MAX_VALUE);
            return (int) Math.min(at, Integer.MAX_VALUE - 1);
        }
    }

    public static final Ref CONTAINER_HAS = condition(c("container_has")
            .reads("key", Type.BLOCK).param("item", Param.STRING).param("count", Param.INT, 1)
            .describe("key の位置の容器（チェスト等）に item が count 個以上ある", "The container at key holds at least count of item")
            .block("{target} の容器に {item} が {count} 個以上ある", "the container at {target} has at least {count} of {item}"),
            p -> {
                String key = p.str("key");
                Item item = requireItem(p, "item");
                int min = p.integer("count");
                Sensor contents = sensor(ModSensors.CONTAINER, ctx -> {
                    BlockPos pos = ctx.blackboard().block(key);
                    return pos != null && ctx.mob().level().getBlockEntity(pos) instanceof Container c && countIn(c, item, min);
                });
                return ctx -> sensed(ctx, contents);
            });

    /** 距離の境界の外側の幅（この幅を超えて離れるまで「近い」のまま）。 */
    public static final double DISTANCE_MARGIN = 0.5;
    /** 体力の境界の上側の幅（%）。 */
    public static final double HEALTH_MARGIN = 2.0;

    /** 自身の状態を見る条件（{@code lunex:state}）。 */
    private static BtNode.Test state(java.util.function.Predicate<BtNode.Context> test) {
        Sensor state = sensor(ModSensors.STATE, test::test);
        return ctx -> sensed(ctx, state);
    }

    static boolean countIn(Container container, Item item, int min) {
        int count = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (stack.is(item)) {
                count += stack.getCount();
                if (count >= min) return true;
            }
        }
        return false;
    }
}
