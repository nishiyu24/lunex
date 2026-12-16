package com.nishiyu.lunex.bio.entity.bt;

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

import static com.nishiyu.lunex.lua.LuaSchema.LuaType.NUM;
import static com.nishiyu.lunex.lua.LuaSchema.LuaType.STR;

/**
 * 条件の葉（{@code bt.cond.*}。レジストリ {@code lunex:bt_node} の {@code condition/<名前>}。COMPILATION_SPEC §10.5 PT）。
 * <p>
 * 条件はワールドを変えず（黒板への書き込みを除く）、1 tick で成功か失敗を返す。旧 Goal 条件部品（{@code GoalConditions}）を移したもの。
 * 旧「モブに 1 つのターゲット欄」は黒板のキー（{@code key} / {@code store}）に置き換えた。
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
                return ctx -> ctx.blackboard().has(key);
            });

    public static final Ref IS_TYPE = condition(c("is_type")
            .reads("key", Type.TARGET).param("type", STR)
            .describe("key のエンティティ・ブロックが type（ID か @monster 等）である", "The entity or block at key is of type (an ID or @monster etc.)"),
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
                return ctx -> {
                    Object v = ctx.blackboard().get(key);
                    if (v instanceof Entity e) return entity.test(e);
                    if (v instanceof BlockPos pos) return block != null && ctx.mob().level().getBlockState(pos).is(block);
                    return false;
                };
            });

    public static final Ref NEAR = condition(c("near")
            .reads("key", Type.TARGET).param("distance", NUM, 0.0)
            .describe("key のエンティティ・ブロックまでが distance 以内（0 で操作可能距離）", "The entity or block at key is within distance (0 = interact range)"),
            p -> {
                String key = p.str("key");
                double distance = p.num("distance");
                return ctx -> BtSensing.distanceTo(ctx.mob(), ctx.blackboard().get(key)) <= BtSensing.reach(ctx.mob(), distance);
            });

    public static final Ref CAN_SEE = condition(c("can_see")
            .reads("key", Type.ENTITY)
            .describe("key のエンティティが見えている", "The entity at key is in sight"),
            p -> {
                String key = p.str("key");
                return ctx -> ctx.mob().canSeeEntity(ctx.blackboard().entity(key));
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
            .param("type", STR).param("radius", NUM, 0.0).writesOptional("store", Type.ENTITY).param("filter", STR, "")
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
                return ctx -> {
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
                        return false;
                    }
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
            .param("block", STR).param("radius", NUM, 0.0)
            .describe("radius 以内（0 で感知範囲・上限 16）に block がある（探索は数 tick に分けて進み、結果は 20 tick ごとに更新）",
                    "block exists within radius (0 = sensing range, max 16; the search spans several ticks, refreshed every 20 ticks)"),
            p -> {
                Block block = requireBlock(p, "block");
                double radius = p.num("radius");
                BlockScan scan = new BlockScan();
                return ctx -> {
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
                };
            });

    public static final Ref HURT_BY = condition(c("hurt_by")
            .writesOptional("store", Type.ENTITY).param("ticks", NUM, 100.0)
            .describe("ticks 以内に攻撃された（攻撃してよい相手のとき）。相手を store に書く",
                    "Was hurt within ticks by an attackable entity; the attacker is written to store"),
            p -> {
                String store = p.key("store");
                int ticks = p.integer("ticks");
                return ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    LivingEntity attacker = mob.getLastHurtByMob();
                    if (attacker == null || mob.tickCount - mob.getLastHurtByMobTimestamp() > ticks) return false;
                    if (!BtSensing.attackable(mob, attacker)) return false;
                    if (store != null) ctx.blackboard().set(store, attacker);
                    return true;
                };
            });

    public static final Ref ATTACKED = condition(c("attacked")
            .param("ticks", NUM, 100.0)
            .describe("ticks 以内に何かに攻撃された（相手を問わない）", "Was hurt by anything within ticks"),
            p -> {
                int ticks = p.integer("ticks");
                return ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    return mob.getLastHurtByMob() != null && mob.tickCount - mob.getLastHurtByMobTimestamp() <= ticks;
                };
            });

    /** 主人（最寄りのプレイヤー）を脅かす相手の、最後に見た時刻。 */
    private static final class Threat {
        int nextCheck = BtSensing.UNSCHEDULED;
        @Nullable
        LivingEntity threat;
    }

    public static final Ref OWNER_THREAT = condition(c("owner_threat")
            .param("radius", NUM, 16.0).writesOptional("store", Type.ENTITY).param("ticks", NUM, 200.0)
            .describe("radius 以内の最寄りのプレイヤーを ticks 以内に攻撃した相手、またはそのプレイヤーが攻撃した相手がいる。相手を store に書く",
                    "Someone attacked, or was attacked by, the nearest player within radius in the last ticks; written to store"),
            p -> {
                double radius = p.num("radius");
                String store = p.key("store");
                int ticks = p.integer("ticks");
                Threat t = new Threat();
                return ctx -> {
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
                    if (t.threat == null || !t.threat.isAlive()) return false;
                    if (store != null) ctx.blackboard().set(store, t.threat);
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
            .describe("水中にいる", "Is in water"),
            p -> ctx -> ctx.mob().isInWater() || ctx.mob().level().isWaterAt(ctx.mob().blockPosition().below()));

    public static final Ref ON_GROUND = condition(c("on_ground")
            .describe("地面に足がついている", "Is on the ground"),
            p -> ctx -> ctx.mob().onGround());

    public static final Ref BURNING = condition(c("burning")
            .describe("燃えている", "Is burning"),
            p -> ctx -> ctx.mob().isOnFire());

    public static final Ref HEALTH_BELOW = condition(c("health_below")
            .param("percent", NUM)
            .describe("体力が percent % 以下", "Health is at or below percent %"),
            p -> {
                double percent = p.num("percent");
                return ctx -> ctx.mob().getHealth() / ctx.mob().getMaxHealth() * 100 <= percent;
            });

    public static final Ref HAS_ITEM = condition(c("has_item")
            .param("item", STR).param("count", NUM, 1.0)
            .describe("インベントリに item を count 個以上持っている", "Has at least count of item in the inventory"),
            p -> {
                Item item = requireItem(p, "item");
                int min = p.integer("count");
                return ctx -> countIn(ctx.mob().inventory, item, min);
            });

    public static final Ref HAS_EFFECT = condition(c("has_effect")
            .param("effect", STR)
            .describe("effect（ポーション効果の ID）を受けている", "Has the potion effect effect (an ID)"),
            p -> {
                ResourceLocation id = p.id("effect");
                if (id == null || !net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.containsKey(id)) {
                    throw new IllegalArgumentException(p.owner() + ": 引数 effect の効果 " + p.str("effect") + " が登録されていない");
                }
                return ctx -> {
                    for (var instance : ctx.mob().getActiveEffects()) {
                        if (instance.getEffect().is(id)) return true;
                    }
                    return false;
                };
            });

    public static final Ref DARK = condition(c("dark")
            .param("light", NUM, 8.0)
            .describe("足元の明るさが light 未満", "Light level at the feet is below light"),
            p -> {
                int light = p.integer("light");
                return ctx -> ctx.mob().level().getMaxLocalRawBrightness(ctx.mob().blockPosition()) < light;
            });

    // ==========================================
    // 世界
    // ==========================================

    public static final Ref DAYTIME = condition(c("daytime")
            .describe("昼間である", "It is daytime"),
            p -> ctx -> ctx.mob().level().isDay());

    public static final Ref CHANCE = condition(c("chance")
            .param("p", NUM)
            .describe("確率 p（0〜1）で成功する", "Succeeds with probability p (0-1)"),
            p -> {
                double chance = p.num("p");
                return ctx -> ctx.mob().getRandom().nextDouble() < chance;
            });

    public static final Ref CONTAINER_HAS = condition(c("container_has")
            .reads("key", Type.BLOCK).param("item", STR).param("count", NUM, 1.0)
            .describe("key の位置の容器（チェスト等）に item が count 個以上ある", "The container at key holds at least count of item"),
            p -> {
                String key = p.str("key");
                Item item = requireItem(p, "item");
                int min = p.integer("count");
                return ctx -> {
                    BlockPos pos = ctx.blackboard().block(key);
                    return pos != null && ctx.mob().level().getBlockEntity(pos) instanceof Container c && countIn(c, item, min);
                };
            });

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
