package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Action;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Builder;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Context;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Ref;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import static com.nishiyu.lunex.lua.LuaSchema.LuaType.NUM;
import static com.nishiyu.lunex.lua.LuaSchema.LuaType.STR;

/**
 * Lunex 本体の Goal アクション部品の宣言（レジストリ {@code lunex:goal_component}。COMPILATION_SPEC §10.5 PX-4）。
 * <p>
 * 実行間隔・移動の詰まり検出などの状態は部品インスタンスのフィールドに持つ（旧 {@code aiBlackboard} の
 * {@code last_attack_time} / {@code ent_fail_count} 等を置き換える）。移動・採掘中にステート遷移を待たせる印は、
 * 部品をまたぐためモブの {@link CustomBioMobEntity#aiBusyUntil} に持つ。
 */
public final class GoalActions {

    private GoalActions() {
    }

    /** {@code ModRegistries#register} から呼ばれ、このクラスの宣言を DeferredRegister へ載せる。 */
    public static void bootstrap() {
    }

    private static Ref<Action> action(Builder<Action> builder) {
        return GoalComponentSpec.register(ModRegistries.GOAL_COMPONENTS, builder);
    }

    private static Builder<Action> a(String name) {
        return GoalComponentSpec.action(name);
    }

    private static final Action NOTHING = ctx -> {
    };

    /** 一定間隔でだけ動くアクション。{@code body} が true を返した（動いた）ときだけ間隔を消費する。 */
    private static Action every(int interval, Predicate<Context> body) {
        return new Action() {
            private int last = Integer.MIN_VALUE / 2;

            @Override
            public void run(Context ctx) {
                if (ctx.mob().tickCount - last < interval) return;
                if (body.test(ctx)) last = ctx.mob().tickCount;
            }
        };
    }

    // ==========================================
    // 1. ターゲット設定 (Targeting)
    // ==========================================
    public static final Ref<Action> TARGET_ENTITY_FIND_AND_TARGET = action(a("TargetEntity.FindAndTarget")
            .param("entityId", STR).param("radius", NUM, 0.0)
            .describe("視界内の指定モブを探してターゲットにする(半径0で感知範囲。別の種類をターゲット中なら乗り換える)", "Find & Target near Entity (switches from a target of another type)")
            .compile(p -> {
                EntityType<?> type = p.entityType("entityId");
                double requested = p.num("radius");
                if (type == null) return NOTHING;
                return new Action() {
                    private int nextCheck;

                    @Override
                    public void run(Context ctx) {
                        CustomBioMobEntity mob = ctx.mob();
                        // ターゲット欄はモブに 1 つで、Goal どうしで共有する。探している種類を生きたまま捕まえていれば維持し、
                        // 別の種類（追従中のプレイヤーなど）なら探し直して、見つかったときだけ乗り換える（見つからなければ残す）
                        if (mob.targetEntity != null) {
                            if (!mob.targetEntity.isAlive()) mob.targetEntity = null;
                            else if (mob.targetEntity.getType() == type) return;
                        }
                        if (mob.tickCount < nextCheck) return;
                        nextCheck = mob.tickCount + GoalConditions.SEARCH_INTERVAL;
                        Entity found = GoalConditions.nearestVisible(mob, type, GoalConditions.sensingRadius(mob, requested));
                        if (found != null) mob.targetEntity = found;
                    }
                };
            }));

    public static final Ref<Action> TARGET_ENTITY_TARGET_ATTACKER = action(a("TargetEntity.TargetAttacker")
            .describe("攻撃してきた相手をターゲットにする", "Target Attacker")
            .compile(p -> ctx -> {
                CustomBioMobEntity mob = ctx.mob();
                if (mob.getTarget() != null) mob.targetEntity = mob.getTarget();
                else if (mob.getLastHurtByMob() != null) mob.targetEntity = mob.getLastHurtByMob();
            }));

    public static final Ref<Action> TARGET_ENTITY_CLEAR_TARGET = action(a("TargetEntity.ClearTarget")
            .describe("モブのターゲットを解除する", "Clear Entity Target")
            .compile(p -> ctx -> ctx.mob().targetEntity = null));

    public static final Ref<Action> TARGET_BLOCK_FIND_AND_TARGET = action(a("TargetBlock.FindAndTarget")
            .param("blockId", STR).param("radius", NUM, 0.0)
            .describe("視界内の指定ブロックを探してターゲットにする(半径0で感知範囲・上限16。別のブロックをターゲット中なら乗り換える)", "Find & Target near Block (switches from another target)")
            .compile(p -> {
                Block block = p.block("blockId");
                double requested = p.num("radius");
                if (block == null) return NOTHING;
                // 探索は複数 tick に分割して進め、終わってから視線判定を候補の近い順に行う（PB-4）
                GoalConditions.NearCache cache = new GoalConditions.NearCache();
                return ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    // ターゲット位置は Goal どうしで共有する。そこに探しているブロックがあれば維持し、
                    // 別のもの（他の Goal の目標・mob.moveTo の行き先）なら探し直して、見つかったときだけ乗り換える
                    if (mob.targetPos != null && mob.level().getBlockState(mob.targetPos).is(block)) return;
                    if (cache.search == null && mob.tickCount >= cache.nextCheck) {
                        int radius = (int) Math.min(GoalConditions.sensingRadius(mob, requested), BlockSearch.MAX_RADIUS);
                        cache.search = BlockSearch.forBlock(mob.blockPosition(), radius, radius, block);
                    }
                    if (cache.search != null && cache.search.step(mob.level(), BlockSearch.BLOCKS_PER_STEP)) {
                        BlockPos target = GoalConditions.nearestVisible(mob, cache.search.results());
                        cache.search = null;
                        cache.nextCheck = mob.tickCount + GoalConditions.SEARCH_INTERVAL;
                        if (target != null) mob.targetPos = target;
                    }
                };
            }));

    public static final Ref<Action> TARGET_BLOCK_CLEAR_TARGET = action(a("TargetBlock.ClearTarget")
            .describe("ブロックのターゲットを解除する", "Clear Block Target")
            .compile(p -> ctx -> ctx.mob().targetPos = null));

    /** ユーザーが見るタイマー（{@code timer_<timerId>} に tick 数を書く）。 */
    public static final Ref<Action> SYSTEM_START_TIMER = action(a("System.StartTimer")
            .param("timerId", STR).param("ticks", NUM)
            .describe("Nチック後に発火するタイマーを開始する", "Start Timer (Ticks)")
            .compile(p -> {
                String key = "timer_" + p.str("timerId");
                int ticks = p.integer("ticks");
                return ctx -> ctx.blackboard().put(key, ticks);
            }));

    // ==========================================
    // 2. 移動・視点 (Movement & Look)
    // ==========================================

    /** 目標へ近づく。10 tick ごとに経路を引き直し、距離が 5 回続けて縮まなければ目標を諦める。 */
    private abstract static class Approach implements Action {
        private final double requestedStop;
        private final double speed;
        private double lastDist = Double.NaN;
        private int lastCalc = Integer.MIN_VALUE / 2;
        private int failCount;

        Approach(double requestedStop, double speed) {
            this.requestedStop = requestedStop;
            this.speed = speed;
        }

        abstract boolean hasTarget(CustomBioMobEntity mob);

        abstract double distanceTo(CustomBioMobEntity mob);

        abstract void moveTo(CustomBioMobEntity mob, double speed);

        abstract void giveUp(CustomBioMobEntity mob);

        @Override
        public void run(Context ctx) {
            CustomBioMobEntity mob = ctx.mob();
            if (!hasTarget(mob)) return;
            double stopDist = requestedStop <= 0 ? mob.traitManager.getInteractRange() : requestedStop;
            double currentDist = distanceTo(mob);
            if (currentDist <= stopDist) {
                mob.getNavigation().stop();
                failCount = 0;
                return;
            }
            mob.aiBusyUntil = mob.tickCount + 2;
            if (mob.tickCount - lastCalc < 10) return;
            lastCalc = mob.tickCount;
            double previous = Double.isNaN(lastDist) ? currentDist : lastDist;
            if (Math.abs(previous - currentDist) < 0.1) {
                if (++failCount >= 5) {
                    giveUp(mob);
                    mob.getNavigation().stop();
                    failCount = 0;
                    mob.aiBusyUntil = 0;
                    return;
                }
            } else {
                failCount = 0;
            }
            lastDist = currentDist;
            moveTo(mob, mob.getSafeSpeed(speed));
        }
    }

    public static final Ref<Action> MOVE_TO_TARGET_ENTITY = action(a("Move.ToTargetEntity")
            .param("distance", NUM, 0.0).param("speed", NUM, 1.0)
            .describe("ターゲットモブへ近づく(距離0で操作可能距離)", "Move To Target Entity")
            .compile(p -> new Approach(p.num("distance"), p.num("speed")) {
                @Override
                boolean hasTarget(CustomBioMobEntity mob) {
                    return mob.targetEntity != null;
                }

                @Override
                double distanceTo(CustomBioMobEntity mob) {
                    return mob.distanceTo(mob.targetEntity);
                }

                @Override
                void moveTo(CustomBioMobEntity mob, double speed) {
                    mob.getNavigation().moveTo(mob.targetEntity, speed);
                }

                @Override
                void giveUp(CustomBioMobEntity mob) {
                    mob.targetEntity = null;
                }
            }));

    public static final Ref<Action> MOVE_TO_TARGET_BLOCK = action(a("Move.ToTargetBlock")
            .param("distance", NUM, 0.0).param("speed", NUM, 1.0)
            .describe("ターゲットブロックへ近づく(距離0で操作可能距離)", "Move To Target Block")
            .compile(p -> new Approach(p.num("distance"), p.num("speed")) {
                @Override
                boolean hasTarget(CustomBioMobEntity mob) {
                    return mob.targetPos != null;
                }

                @Override
                double distanceTo(CustomBioMobEntity mob) {
                    return Math.sqrt(mob.distanceToSqr(Vec3.atCenterOf(mob.targetPos)));
                }

                @Override
                void moveTo(CustomBioMobEntity mob, double speed) {
                    mob.getNavigation().moveTo(mob.targetPos.getX() + 0.5D, mob.targetPos.getY(), mob.targetPos.getZ() + 0.5D, speed);
                }

                @Override
                void giveUp(CustomBioMobEntity mob) {
                    mob.targetPos = null;
                }
            }));

    public static final Ref<Action> MOVE_STOP = action(a("Move.Stop")
            .describe("移動を停止する", "Stop Moving")
            .compile(p -> ctx -> ctx.mob().getNavigation().stop()));

    public static final Ref<Action> LOOK_AT_TARGET_ENTITY = action(a("Look.AtTargetEntity")
            .describe("ターゲットモブの方を向く", "Look At Target Entity")
            .compile(p -> ctx -> {
                CustomBioMobEntity mob = ctx.mob();
                if (mob.targetEntity != null) mob.getLookControl().setLookAt(mob.targetEntity, 10.0F, (float) mob.getMaxHeadXRot());
            }));

    // ==========================================
    // 3. アクション・操作 (Combat & Interact)
    // ==========================================
    public static final Ref<Action> TARGET_ENTITY_ATTACK_MELEE = action(a("TargetEntity.AttackMelee")
            .describe("ターゲットに近接攻撃を行う", "Melee Attack Target")
            .compile(p -> every(15, ctx -> {
                CustomBioMobEntity mob = ctx.mob();
                if (mob.targetEntity == null) return false;
                mob.swing(InteractionHand.MAIN_HAND, true);
                mob.doHurtTarget(mob.targetEntity);
                return true;
            })));

    public static final Ref<Action> TARGET_ENTITY_SHOOT_ARROW = action(a("TargetEntity.ShootArrow")
            .describe("ターゲットに矢を撃つ", "Shoot Arrow at Target")
            .compile(p -> every(20, ctx -> {
                CustomBioMobEntity mob = ctx.mob();
                LivingEntity target = mob.getTarget() != null ? mob.getTarget()
                        : (mob.targetEntity instanceof LivingEntity le ? le : null);
                if (target == null) return false;
                for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
                    ItemStack stack = mob.inventory.getItem(i);
                    if (stack.getItem() instanceof net.minecraft.world.item.ArrowItem && !stack.isEmpty()) {
                        stack.shrink(1);
                        BehaviorGoals.shootArrow(mob, target);
                        return true;
                    }
                }
                return false;
            })));

    public static final Ref<Action> TARGET_ENTITY_PICK_UP_ITEM = action(a("TargetEntity.PickUpItem")
            .describe("ターゲットアイテムを拾う", "Pick up Target Item")
            .compile(p -> ctx -> {
                CustomBioMobEntity mob = ctx.mob();
                if (!(mob.targetEntity instanceof net.minecraft.world.entity.item.ItemEntity itemEntity)) return;
                double reach = mob.traitManager.getInteractRange();
                if (mob.distanceToSqr(itemEntity) > reach * reach) return;
                ItemStack remainder = mob.inventory.addItem(itemEntity.getItem());
                if (remainder.isEmpty()) itemEntity.discard();
                else itemEntity.setItem(remainder);
                mob.onItemPickup(itemEntity);
                mob.targetEntity = null;
            }));

    public static final Ref<Action> TARGET_ENTITY_BREED_ANIMAL = action(a("TargetEntity.BreedAnimal")
            .describe("ターゲットの動物に餌を与えて繁殖させる", "Breed Target Animal")
            .compile(p -> ctx -> {
                CustomBioMobEntity mob = ctx.mob();
                if (!(mob.targetEntity instanceof net.minecraft.world.entity.animal.Animal animal)) return;
                double reach = mob.traitManager.getInteractRange();
                if (mob.distanceToSqr(animal) > reach * reach || animal.getAge() != 0 || !animal.canFallInLove()) return;
                for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
                    ItemStack stack = mob.inventory.getItem(i);
                    if (animal.isFood(stack)) {
                        stack.shrink(1);
                        animal.setInLove(mob.getFakePlayer());
                        mob.swing(InteractionHand.MAIN_HAND, true);
                        mob.targetEntity = null;
                        break;
                    }
                }
            }));

    public static final Ref<Action> TARGET_BLOCK_BREAK = action(a("TargetBlock.Break")
            .describe("ターゲットブロックを採掘する", "Mine Target Block")
            .compile(p -> ctx -> {
                CustomBioMobEntity mob = ctx.mob();
                if (mob.targetPos == null) return;
                if (mob.tickMining(mob.targetPos)) mob.targetPos = null;
                else mob.aiBusyUntil = mob.tickCount + 2;
            }));

    public static final Ref<Action> TARGET_BLOCK_PLACE = action(a("TargetBlock.Place")
            .param("blockId", STR)
            .describe("ターゲット位置にブロックを置く", "Place Block at Target Position")
            .compile(p -> {
                Block block = p.block("blockId");
                if (block == null) return NOTHING;
                Item blockItem = block.asItem();
                return every(10, ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (mob.targetPos == null) return false;
                    for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
                        ItemStack stack = mob.inventory.getItem(i);
                        if (stack.is(blockItem) && !stack.isEmpty()) {
                            stack.shrink(1);
                            mob.level().setBlock(mob.targetPos, block.defaultBlockState(), 3);
                            mob.swing(InteractionHand.MAIN_HAND, true);
                            return true;
                        }
                    }
                    return false;
                });
            }));

    public static final Ref<Action> TARGET_BLOCK_INTERACT = action(a("TargetBlock.Interact")
            .describe("ターゲットブロックを右クリック(操作)する", "Interact with Target Block")
            .compile(p -> every(10, ctx -> {
                CustomBioMobEntity mob = ctx.mob();
                if (mob.targetPos == null) return false;
                if (mob.level() instanceof net.minecraft.server.level.ServerLevel) {
                    var fakePlayer = mob.getFakePlayer();
                    if (fakePlayer != null) {
                        net.minecraft.world.phys.BlockHitResult hitResult = new net.minecraft.world.phys.BlockHitResult(
                                Vec3.atCenterOf(mob.targetPos), net.minecraft.core.Direction.UP, mob.targetPos, false);
                        fakePlayer.gameMode.useItemOn(fakePlayer, mob.level(), fakePlayer.getItemInHand(InteractionHand.MAIN_HAND),
                                InteractionHand.MAIN_HAND, hitResult);
                    }
                }
                mob.swing(InteractionHand.MAIN_HAND, true);
                return true;
            })));

    // ==========================================
    // 4. マクロ動作 (Complex Actions)
    // ==========================================

    /** 材料 1 種（{@code "minecraft:stick*2"}）。 */
    private record Ingredient(Item item, int count) {
    }

    /** {@code "id*個数,id*個数"} を解析する。書式の誤り・未登録のアイテムがあれば null（クラフトしない）。 */
    private static List<Ingredient> parseIngredients(String text) {
        List<Ingredient> out = new ArrayList<>();
        for (String part : text.split(",")) {
            String[] itemAndCount = part.trim().split("\\*");
            if (itemAndCount.length != 2) continue;
            ResourceLocation id = ResourceLocation.tryParse(itemAndCount[0].trim());
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) return null;
            try {
                out.add(new Ingredient(BuiltInRegistries.ITEM.get(id), Integer.parseInt(itemAndCount[1].trim())));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return out;
    }

    private static int countInInventory(CustomBioMobEntity mob, Item item) {
        int current = 0;
        for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
            ItemStack stack = mob.inventory.getItem(i);
            if (stack.is(item)) current += stack.getCount();
        }
        return current;
    }

    public static final Ref<Action> SELF_CRAFT_ITEM = action(a("Self.CraftItem")
            .param("resultId", STR).param("resultCount", NUM).param("ingredients", STR)
            .describe("インベントリ内でアイテムをクラフトする", "Craft Item in Inventory")
            .compile(p -> {
                // 材料は構築時に 1 度だけ解析する（旧実装は 20 tick ごとに ResourceLocation を解析していた）
                List<Ingredient> ingredients = parseIngredients(p.str("ingredients"));
                Item resultItem = p.item("resultId");
                int resultCount = p.integer("resultCount");
                if (ingredients == null || resultItem == null) return NOTHING;
                return every(20, ctx -> {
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
                    ItemStack remainder = mob.inventory.addItem(new ItemStack(resultItem, resultCount));
                    if (!remainder.isEmpty()) mob.spawnAtLocation(remainder);
                    mob.swing(InteractionHand.MAIN_HAND, true);
                    return true;
                });
            }));

    public static final Ref<Action> TARGET_BLOCK_PUT_ITEM_IN_FURNACE = action(a("TargetBlock.PutItemInFurnace")
            .param("slotType", STR).param("itemId", STR).param("count", NUM)
            .describe("ターゲットのかまどにアイテムを入れる", "Put Item in Furnace")
            .compile(p -> {
                int targetSlot = p.str("slotType").equals("fuel") ? 1 : 0;
                Item targetItem = p.item("itemId");
                int count = p.integer("count");
                if (targetItem == null) return NOTHING;
                return every(10, ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (mob.targetPos == null) return false;
                    if (!(mob.level().getBlockEntity(mob.targetPos) instanceof Container f)) return false;
                    int required = count;
                    for (int i = 0; i < mob.inventory.getContainerSize() && required > 0; i++) {
                        ItemStack stack = mob.inventory.getItem(i);
                        if (!stack.is(targetItem)) continue;
                        ItemStack furnaceStack = f.getItem(targetSlot);
                        if (furnaceStack.isEmpty() || (ItemStack.isSameItemSameComponents(furnaceStack, stack) && furnaceStack.getCount() < furnaceStack.getMaxStackSize())) {
                            int move = Math.min(stack.getCount(), Math.min(required, f.getMaxStackSize() - furnaceStack.getCount()));
                            if (furnaceStack.isEmpty()) {
                                f.setItem(targetSlot, stack.split(move));
                            } else {
                                furnaceStack.grow(move);
                                stack.shrink(move);
                            }
                            required -= move;
                        }
                    }
                    mob.swing(InteractionHand.MAIN_HAND, true);
                    return true;
                });
            }));

    public static final Ref<Action> TARGET_BLOCK_TAKE_ITEM_FROM_CONTAINER = action(a("TargetBlock.TakeItemFromContainer")
            .param("itemId", STR).param("count", NUM)
            .describe("ターゲットのチェスト等からアイテムを取り出す", "Take Item From Container")
            .compile(p -> {
                Item targetItem = p.item("itemId");
                int count = p.integer("count");
                if (targetItem == null) return NOTHING;
                return every(10, ctx -> {
                    CustomBioMobEntity mob = ctx.mob();
                    if (mob.targetPos == null) return false;
                    if (!(mob.level().getBlockEntity(mob.targetPos) instanceof Container chest)) return false;
                    int amountNeeded = count;
                    for (int j = 0; j < chest.getContainerSize() && amountNeeded > 0; j++) {
                        ItemStack chestStack = chest.getItem(j);
                        if (chestStack.isEmpty() || !chestStack.is(targetItem)) continue;
                        int take = Math.min(chestStack.getCount(), amountNeeded);
                        ItemStack takenStack = chest.removeItem(j, take);
                        for (int i = 0; i < mob.inventory.getContainerSize() && !takenStack.isEmpty(); i++) {
                            ItemStack mobStack = mob.inventory.getItem(i);
                            if (mobStack.isEmpty()) {
                                mob.inventory.setItem(i, takenStack.copy());
                                takenStack.setCount(0);
                            } else if (ItemStack.isSameItemSameComponents(mobStack, takenStack) && mobStack.getCount() < mobStack.getMaxStackSize()) {
                                int move = Math.min(takenStack.getCount(), mobStack.getMaxStackSize() - mobStack.getCount());
                                mobStack.grow(move);
                                takenStack.shrink(move);
                            }
                        }
                        if (!takenStack.isEmpty()) mob.spawnAtLocation(takenStack);
                        amountNeeded -= take;
                    }
                    mob.swing(InteractionHand.MAIN_HAND, true);
                    return true;
                });
            }));

    // ==========================================
    // 5. 内部ステート遷移 (Hidden State Transition)
    // ==========================================
    public static final Ref<Action> SYSTEM_SET_STATE_KEY = action(a("System.SetStateKey")
            .param("key", STR)
            .describe("(内部処理用) ステートを移行する", "(Internal) Set State Key")
            .internal()
            .compile(p -> {
                String targetKey = p.str("key");
                return ctx -> {
                    if (ctx.mob().isAiBusy()) return;
                    ctx.blackboard().keySet().removeIf(k -> k.startsWith(GoalConditions.STATE_PREFIX));
                    ctx.blackboard().put(targetKey, true);
                };
            }));

    public static final Ref<Action> SYSTEM_CLEAR_STATE_KEY = action(a("System.ClearStateKey")
            .describe("(内部処理用) ステートを初期状態に戻す", "(Internal) Clear All States")
            .internal()
            .compile(p -> ctx -> {
                if (ctx.mob().isAiBusy()) return;
                ctx.blackboard().keySet().removeIf(k -> k.startsWith(GoalConditions.STATE_PREFIX));
            }));
}
