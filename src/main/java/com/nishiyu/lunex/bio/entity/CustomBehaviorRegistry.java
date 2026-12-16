package com.nishiyu.lunex.bio.entity;

import com.nishiyu.lunex.common.registry.ModRegistries;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.datagen.LunexLanguageProvider;
import com.nishiyu.lunex.common.datagen.LunexLanguageProvider.ITranslationGatherer;
import com.nishiyu.lunex.bio.entity.goals.MobGoalRegistry;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.*;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

public class CustomBehaviorRegistry implements ITranslationGatherer {

    public static final List<BehaviorDef> BEHAVIORS = List.of(
            new BehaviorDef(0, "follower", "Follow Player", true, List.of(), counts -> true, (ai, prio) -> {
                ai.named(prio, "FollowPlayer", 1.2D, Map.of("startDist", 10.0, "stopDist", 3.0));
            }),
            new BehaviorDef(1, "wait", "Wait / Stay", true, List.of(), counts -> true, (ai, prio) -> {
            }),
            new BehaviorDef(2, "wander", "Wander Freely", true, List.of(), counts -> true, (ai, prio) -> {
                ai.goal(prio, FloatGoal::new);
                ai.goal(prio + 1, mob -> new WaterAvoidingRandomStrollGoal(mob, 1.0D));
                ai.goal(prio + 2, mob -> new LookAtPlayerGoal(mob, Player.class, 6.0F));
                ai.goal(prio + 3, RandomLookAroundGoal::new);
            }),
            new BehaviorDef(3, "autonomous", "Autonomous (Act Naturally)", true, List.of(), counts -> true, (ai, prio) -> {
                ai.goal(prio, FloatGoal::new);
                ai.goal(prio + 1, mob -> new LookAtPlayerGoal(mob, Player.class, 6.0F));
                ai.goal(prio + 2, RandomLookAroundGoal::new);
            }),
            new BehaviorDef(4, "hostile", "Hostile (Attack)", true, List.of(), counts -> true, (ai, prio) -> {
                ai.goal(prio, mob -> new MeleeAttackGoal(mob, 1.2D, false));
                ai.target(prio, mob -> new NearestAttackableTargetGoal<>(mob, Player.class, true));
            }),
            new BehaviorDef(5, "fighter", "Fighter (Defend)", true, List.of(), counts -> true, (ai, prio) -> {
                ai.goal(prio, mob -> new MeleeAttackGoal(mob, 1.2D, false));
                ai.target(prio, HurtByTargetGoal::new);
                ai.target(prio + 1, mob -> new NearestAttackableTargetGoal<>(mob, Monster.class, true));
            }),
            new BehaviorDef(6, "timid", "Timid (Flee)", true, List.of(), counts -> true, (ai, prio) -> {
                ai.goal(prio, mob -> new PanicGoal(mob, 1.25D));
            }),
            new BehaviorDef(7, "loyal", "Loyal (Guard Player)", false, List.of(Items.LEAD), counts -> BioMobGenerator.getCount(counts, Items.LEAD) >= 5, (ai, prio) -> {
                ai.goal(prio, mob -> new MeleeAttackGoal(mob, 1.2D, false));
                ai.named(prio, "LoyalTarget", 1.0D, Map.of());
            }),
            new BehaviorDef(8, "berserker", "Berserker (Attack All)", false, List.of(Items.REDSTONE_BLOCK), counts -> BioMobGenerator.getCount(counts, Items.REDSTONE_BLOCK) >= 3, (ai, prio) -> {
                ai.goal(prio, mob -> new MeleeAttackGoal(mob, 1.2D, false));
                ai.target(prio, mob -> new NearestAttackableTargetGoal<>(mob, LivingEntity.class, 10, true, false, e -> !(e instanceof CustomBioMobEntity)));
            }),
            new BehaviorDef(9, "archer", "Archer (Ranged)", false, List.of(Items.BOW), counts -> BioMobGenerator.getCount(counts, Items.BOW) >= 5, (ai, prio) -> {
                ai.named(prio, "RangedAttack", 1.0D, Map.of());
                ai.target(prio, HurtByTargetGoal::new);
                ai.target(prio + 1, mob -> new NearestAttackableTargetGoal<>(mob, Monster.class, true));
            }),
            new BehaviorDef(10, "swordsman", "Swordsman (Dash Attack)", false, List.of(Items.SHIELD), counts -> BioMobGenerator.getCount(counts, Items.SHIELD) >= 3, (ai, prio) -> {
                ai.goal(prio, mob -> new MeleeAttackGoal(mob, 1.5D, true));
                ai.target(prio, HurtByTargetGoal::new);
                ai.target(prio + 1, mob -> new NearestAttackableTargetGoal<>(mob, Monster.class, true));
            }),
            new BehaviorDef(11, "hit_and_run", "Hit and Run", false, List.of(Items.RABBIT_FOOT), counts -> BioMobGenerator.getCount(counts, Items.RABBIT_FOOT) >= 2, (ai, prio) -> {
                ai.named(prio, "HitAndRun", 1.2D, Map.of("fleeSpeed", 1.5D));
                ai.target(prio, HurtByTargetGoal::new);
                ai.target(prio + 1, mob -> new NearestAttackableTargetGoal<>(mob, Monster.class, true));
            }),
            new BehaviorDef(12, "kamikaze", "Kamikaze (Explode)", false, List.of(Items.TNT), counts -> BioMobGenerator.getCount(counts, Items.TNT) >= 10, (ai, prio) -> {
                ai.named(prio, "Kamikaze", 1.3D, Map.of());
                ai.target(prio, mob -> new NearestAttackableTargetGoal<>(mob, Monster.class, true));
            }),
            new BehaviorDef(13, "torch_placing", "Torch Placer", false, List.of(Items.TORCH), counts -> BioMobGenerator.getCount(counts, Items.TORCH) >= 5, (ai, prio) -> {
                ai.named(prio, "PlaceTorch", 1.0D, Map.of());
            }),
            new BehaviorDef(14, "farming", "Farming", false, List.of(Items.IRON_HOE), counts -> BioMobGenerator.getCount(counts, Items.IRON_HOE) >= 1, (ai, prio) -> {
                ai.named(prio, "Farming", 1.0D, Map.of("searchRange", 16));
            }),
            new BehaviorDef(15, "collector", "Item Collector", false, List.of(Items.HOPPER), counts -> BioMobGenerator.getCount(counts, Items.HOPPER) >= 3, (ai, prio) -> {
                ai.named(prio, "PickupItem", 1.2D, Map.of());
            }),
            new BehaviorDef(16, "lumberjack", "Lumberjack", false, List.of(Items.IRON_AXE), counts -> BioMobGenerator.getCount(counts, Items.IRON_AXE) >= 3, (ai, prio) -> {
                ai.named(prio, "Lumberjack", 1.0D, Map.of("searchRange", 16));
            }),
            new BehaviorDef(17, "breeder", "Animal Breeder", false, List.of(Items.WHEAT), counts -> BioMobGenerator.getCount(counts, Items.WHEAT) >= 20, (ai, prio) -> {
                ai.named(prio, "Breeder", 1.2D, Map.of());
            }),
            new BehaviorDef(18, "fisher", "Fisher", false, List.of(Items.FISHING_ROD), counts -> BioMobGenerator.getCount(counts, Items.FISHING_ROD) >= 3, (ai, prio) -> {
                ai.named(prio, "Fisher", 1.0D, Map.of());
            }),
            // ★ 表記を "Lua Control" に変更
            new BehaviorDef(19, "mechanical", "Lua Control", false, List.of(ModRegistries.SIMPLE_MACHINE_ITEM.get()), counts -> {
                Item machineItem = ModRegistries.SIMPLE_MACHINE_ITEM.get();
                int machineBlocks = BioMobGenerator.getCount(counts, machineItem);
                if (machineBlocks < 1) return false;
                int machinePoints = BioMobGenerator.getMachinePoints(counts);
                int totalPoints = machinePoints + BioMobGenerator.getMonsterPoints(counts) + BioMobGenerator.getAnimalPoints(counts);
                if (totalPoints == 0) totalPoints = 1;
                return ((double) machinePoints / totalPoints) >= 0.15;
            }, (ai, prio) -> {
                ai.named(prio, "MachineMove", 1.0D, Map.of());
            })
    );

    private static final int DEFAULT_UNLOCKED_MASK = calculateDefaultUnlockedMask();
    private static Set<Item> validMaterialsCache = null;

    private static int calculateDefaultUnlockedMask() {
        int mask = 0;
        for (BehaviorDef def : BEHAVIORS) if (def.isDefault()) mask |= (1 << def.id());
        return mask;
    }

    public static Set<Item> getAllValidMaterials() {
        if (validMaterialsCache == null) {
            validMaterialsCache = new HashSet<>();
            for (BehaviorDef def : BEHAVIORS) {
                if (def.validMaterials() != null) {
                    validMaterialsCache.addAll(def.validMaterials());
                }
            }
        }
        return validMaterialsCache;
    }

    public static int getUnlockedBehaviorsMask(Map<String, Integer> materialCounts) {
        int mask = DEFAULT_UNLOCKED_MASK;
        for (BehaviorDef def : BEHAVIORS) {
            if (!def.isDefault() && def.unlockCondition().test(materialCounts)) {
                mask |= (1 << def.id());
            }
        }
        return mask;
    }

    public static BehaviorDef getBehaviorByKey(String key) {
        for (BehaviorDef def : BEHAVIORS) if (def.key().equals(key)) return def;
        return null;
    }

    @Override
    public void gatherTranslations(LunexLanguageProvider provider, String locale) {
        provider.addTranslation("behavior.lunex.follower.name", "Follow Player", "Follow Player");
        provider.addTranslation("behavior.lunex.follower.desc", "Follows the player.", "プレイヤーに追従します。");

        provider.addTranslation("behavior.lunex.wait.name", "Wait / Stay", "Wait / Stay");
        provider.addTranslation("behavior.lunex.wait.desc", "Stays in the current location.", "その場に待機します。");

        provider.addTranslation("behavior.lunex.wander.name", "Wander Freely", "Wander Freely");
        provider.addTranslation("behavior.lunex.wander.desc", "Wanders around freely.", "自由に行動します。");

        provider.addTranslation("behavior.lunex.autonomous.name", "Autonomous", "Autonomous");
        provider.addTranslation("behavior.lunex.autonomous.desc", "Acts naturally on its own.", "自律的に自然な行動をとります。");

        provider.addTranslation("behavior.lunex.hostile.name", "Hostile (Attack)", "Hostile (Attack)");
        provider.addTranslation("behavior.lunex.hostile.desc", "Attacks players on sight.", "プレイヤーを見つけると攻撃します。");

        provider.addTranslation("behavior.lunex.fighter.name", "Fighter (Defend)", "Fighter (Defend)");
        provider.addTranslation("behavior.lunex.fighter.desc", "Fights back against hostile monsters.", "敵対的なモンスターに応戦します。");

        provider.addTranslation("behavior.lunex.timid.name", "Timid (Flee)", "Timid (Flee)");
        provider.addTranslation("behavior.lunex.timid.desc", "Flees when attacked.", "攻撃されると逃亡します。");

        provider.addTranslation("behavior.lunex.loyal.name", "Loyal (Guard Player)", "Loyal (Guard Player)");
        provider.addTranslation("behavior.lunex.loyal.desc", "Guards and attacks threats to the player.", "プレイヤーを守り、脅威を排除します。");

        provider.addTranslation("behavior.lunex.berserker.name", "Berserker (Attack All)", "Berserker (Attack All)");
        provider.addTranslation("behavior.lunex.berserker.desc", "Attacks all living entities.", "周囲のあらゆる生物を無差別に攻撃します。");

        provider.addTranslation("behavior.lunex.archer.name", "Archer (Ranged)", "Archer (Ranged)");
        provider.addTranslation("behavior.lunex.archer.desc", "Attacks from a distance using ranged weapons.", "遠距離から飛び道具で攻撃します。");

        provider.addTranslation("behavior.lunex.swordsman.name", "Swordsman (Dash Attack)", "Swordsman (Dash Attack)");
        provider.addTranslation("behavior.lunex.swordsman.desc", "Dashes towards targets to perform melee attacks.", "標的に突進して近接攻撃を行います。");

        provider.addTranslation("behavior.lunex.hit_and_run.name", "Hit and Run", "Hit and Run");
        provider.addTranslation("behavior.lunex.hit_and_run.desc", "Attacks and immediately retreats.", "攻撃を当てた直後に距離を取ります。");

        provider.addTranslation("behavior.lunex.kamikaze.name", "Kamikaze (Explode)", "Kamikaze (Explode)");
        provider.addTranslation("behavior.lunex.kamikaze.desc", "Explodes upon reaching the target.", "標的に接近して自爆します。");

        provider.addTranslation("behavior.lunex.torch_placing.name", "Torch Placer", "Torch Placer");
        provider.addTranslation("behavior.lunex.torch_placing.desc", "Automatically places torches in dark areas.", "周囲の暗い場所に自動で松明を設置します。");

        provider.addTranslation("behavior.lunex.farming.name", "Farming", "Farming");
        provider.addTranslation("behavior.lunex.farming.desc", "Harvests and replants crops.", "周囲の作物を収穫し、種を植え直します。");

        provider.addTranslation("behavior.lunex.collector.name", "Item Collector", "Item Collector");
        provider.addTranslation("behavior.lunex.collector.desc", "Picks up items lying on the ground.", "周囲に落ちているアイテムを拾い集めます。");

        provider.addTranslation("behavior.lunex.lumberjack.name", "Lumberjack", "Lumberjack");
        provider.addTranslation("behavior.lunex.lumberjack.desc", "Chops down trees.", "周囲の木を伐採します。");

        provider.addTranslation("behavior.lunex.breeder.name", "Animal Breeder", "Animal Breeder");
        provider.addTranslation("behavior.lunex.breeder.desc", "Breeds animals.", "周囲の動物を繁殖させます。");

        provider.addTranslation("behavior.lunex.fisher.name", "Fisher", "Fisher");
        provider.addTranslation("behavior.lunex.fisher.desc", "Fishes at nearby water sources.", "周囲の水場で釣りをします。");

        provider.addTranslation("behavior.lunex.mechanical.name", "Lua Control", "Lua Control");
        provider.addTranslation("behavior.lunex.mechanical.desc", "Controlled by a Lua program.", "Luaプログラムによって行動を制御されます。");
    }

    public record BehaviorDef(int id, String key, String displayName, boolean isDefault,
                              List<Item> validMaterials,
                              Predicate<Map<String, Integer>> unlockCondition,
                              AiSetup aiSetup) {
    }

    /** ビヘイビアの AI 構成。Goal の生成先を {@link AiSink} として受け取るため、モブ無しでも参照する Goal 名を検査できる。 */
    @FunctionalInterface
    public interface AiSetup {
        void apply(AiSink ai, int priority);
    }

    /** AI 構成の受け取り先。本番は {@link CustomBioMobEntity} がモブへ Goal を追加し、テストは名前を記録する。 */
    public interface AiSink {
        /** バニラ等の Goal を goalSelector へ追加する。 */
        void goal(int priority, Function<CustomBioMobEntity, Goal> factory);

        /** 攻撃対象を選ぶ Goal を targetSelector へ追加する。 */
        void target(int priority, Function<CustomBioMobEntity, Goal> factory);

        /** {@link MobGoalRegistry} の名前付き Goal を追加する（攻撃対象 Goal なら targetSelector へ）。 */
        void named(int priority, String goalName, double speed, Map<String, ?> options);
    }
}
