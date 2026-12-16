package com.nishiyu.lunex.bio.entity;

import com.nishiyu.lunex.common.datagen.LunexLanguageProvider;
import com.nishiyu.lunex.bio.entity.goals.GoalPresets;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.*;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.registries.DeferredHolder;

import java.util.Map;
import java.util.function.Supplier;

import static com.nishiyu.lunex.common.registry.ModRegistries.BIO_BEHAVIORS;

/**
 * Lunex 本体のビヘイビア宣言（レジストリ {@code lunex:bio_behavior}。COMPILATION_SPEC §10.5 PX-3）。
 * <p>
 * BioPrinter の AI タブ・解放判定・排他・生成・保存（ID 文字列）・翻訳はここから派生する。一覧はこの宣言順（＝レジストリ順）。
 */
public final class ModBehaviors {

    private ModBehaviors() {
    }

    /** {@code ModRegistries#register} から呼ばれ、このクラスの宣言を DeferredRegister へ載せる。 */
    public static void bootstrap() {
    }

    private static DeferredHolder<BehaviorSpec, BehaviorSpec> behavior(String path, Supplier<BehaviorSpec> spec) {
        return BIO_BEHAVIORS.register(path, spec);
    }

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> FOLLOWER = behavior("follower", () -> BehaviorSpec.builder()
            .name("Follow Player", "Follow Player")
            .describe("Follows the player.", "プレイヤーに追従します。")
            .unlockedByDefault()
            .ai((ai, prio) -> {
                ai.preset(prio, GoalPresets.FOLLOW_PLAYER, 1.2D, Map.of("startDist", 10.0, "stopDist", 3.0));
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> WAIT = behavior("wait", () -> BehaviorSpec.builder()
            .name("Wait / Stay", "Wait / Stay")
            .describe("Stays in the current location.", "その場に待機します。")
            .unlockedByDefault()
            .ai((ai, prio) -> {
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> WANDER = behavior("wander", () -> BehaviorSpec.builder()
            .name("Wander Freely", "Wander Freely")
            .describe("Wanders around freely.", "自由に行動します。")
            .unlockedByDefault()
            .ai((ai, prio) -> {
                ai.goal(prio, FloatGoal::new);
                ai.goal(prio + 1, mob -> new WaterAvoidingRandomStrollGoal(mob, 1.0D));
                ai.goal(prio + 2, mob -> new LookAtPlayerGoal(mob, Player.class, 6.0F));
                ai.goal(prio + 3, RandomLookAroundGoal::new);
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> AUTONOMOUS = behavior("autonomous", () -> BehaviorSpec.builder()
            .name("Autonomous", "Autonomous")
            .describe("Acts naturally on its own.", "自律的に自然な行動をとります。")
            .unlockedByDefault()
            .ai((ai, prio) -> {
                ai.goal(prio, FloatGoal::new);
                ai.goal(prio + 1, mob -> new LookAtPlayerGoal(mob, Player.class, 6.0F));
                ai.goal(prio + 2, RandomLookAroundGoal::new);
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> HOSTILE = behavior("hostile", () -> BehaviorSpec.builder()
            .name("Hostile (Attack)", "Hostile (Attack)")
            .describe("Attacks players on sight.", "プレイヤーを見つけると攻撃します。")
            .unlockedByDefault()
            .ai((ai, prio) -> {
                ai.goal(prio, mob -> new MeleeAttackGoal(mob, 1.2D, false));
                ai.target(prio, mob -> new NearestAttackableTargetGoal<>(mob, Player.class, true));
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> FIGHTER = behavior("fighter", () -> BehaviorSpec.builder()
            .name("Fighter (Defend)", "Fighter (Defend)")
            .describe("Fights back against hostile monsters.", "敵対的なモンスターに応戦します。")
            .unlockedByDefault()
            .ai((ai, prio) -> {
                ai.goal(prio, mob -> new MeleeAttackGoal(mob, 1.2D, false));
                ai.target(prio, HurtByTargetGoal::new);
                ai.target(prio + 1, mob -> new NearestAttackableTargetGoal<>(mob, Monster.class, true));
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> TIMID = behavior("timid", () -> BehaviorSpec.builder()
            .name("Timid (Flee)", "Timid (Flee)")
            .describe("Flees when attacked.", "攻撃されると逃亡します。")
            .unlockedByDefault()
            .ai((ai, prio) -> {
                ai.goal(prio, mob -> new PanicGoal(mob, 1.25D));
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> LOYAL = behavior("loyal", () -> BehaviorSpec.builder()
            .name("Loyal (Guard Player)", "Loyal (Guard Player)")
            .describe("Guards and attacks threats to the player.", "プレイヤーを守り、脅威を排除します。")
            .unlockWith(Items.LEAD, 5)
            .ai((ai, prio) -> {
                ai.goal(prio, mob -> new MeleeAttackGoal(mob, 1.2D, false));
                ai.preset(prio, GoalPresets.LOYAL_TARGET, 1.0D, Map.of());
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> BERSERKER = behavior("berserker", () -> BehaviorSpec.builder()
            .name("Berserker (Attack All)", "Berserker (Attack All)")
            .describe("Attacks all living entities.", "周囲のあらゆる生物を無差別に攻撃します。")
            .unlockWith(Items.REDSTONE_BLOCK, 3)
            .ai((ai, prio) -> {
                ai.goal(prio, mob -> new MeleeAttackGoal(mob, 1.2D, false));
                ai.target(prio, mob -> new NearestAttackableTargetGoal<>(mob, LivingEntity.class, 10, true, false, e -> !(e instanceof CustomBioMobEntity)));
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> ARCHER = behavior("archer", () -> BehaviorSpec.builder()
            .name("Archer (Ranged)", "Archer (Ranged)")
            .describe("Attacks from a distance using ranged weapons.", "遠距離から飛び道具で攻撃します。")
            .unlockWith(Items.BOW, 5)
            .ai((ai, prio) -> {
                ai.preset(prio, GoalPresets.RANGED_ATTACK, 1.0D, Map.of());
                ai.target(prio, HurtByTargetGoal::new);
                ai.target(prio + 1, mob -> new NearestAttackableTargetGoal<>(mob, Monster.class, true));
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> SWORDSMAN = behavior("swordsman", () -> BehaviorSpec.builder()
            .name("Swordsman (Dash Attack)", "Swordsman (Dash Attack)")
            .describe("Dashes towards targets to perform melee attacks.", "標的に突進して近接攻撃を行います。")
            .unlockWith(Items.SHIELD, 3)
            .ai((ai, prio) -> {
                ai.goal(prio, mob -> new MeleeAttackGoal(mob, 1.5D, true));
                ai.target(prio, HurtByTargetGoal::new);
                ai.target(prio + 1, mob -> new NearestAttackableTargetGoal<>(mob, Monster.class, true));
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> HIT_AND_RUN = behavior("hit_and_run", () -> BehaviorSpec.builder()
            .name("Hit and Run", "Hit and Run")
            .describe("Attacks and immediately retreats.", "攻撃を当てた直後に距離を取ります。")
            .unlockWith(Items.RABBIT_FOOT, 2)
            .ai((ai, prio) -> {
                ai.preset(prio, GoalPresets.HIT_AND_RUN, 1.2D, Map.of("fleeSpeed", 1.5D));
                ai.target(prio, HurtByTargetGoal::new);
                ai.target(prio + 1, mob -> new NearestAttackableTargetGoal<>(mob, Monster.class, true));
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> KAMIKAZE = behavior("kamikaze", () -> BehaviorSpec.builder()
            .name("Kamikaze (Explode)", "Kamikaze (Explode)")
            .describe("Explodes upon reaching the target.", "標的に接近して自爆します。")
            .unlockWith(Items.TNT, 10)
            .ai((ai, prio) -> {
                ai.preset(prio, GoalPresets.KAMIKAZE, 1.3D, Map.of());
                ai.target(prio, mob -> new NearestAttackableTargetGoal<>(mob, Monster.class, true));
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> TORCH_PLACING = behavior("torch_placing", () -> BehaviorSpec.builder()
            .name("Torch Placer", "Torch Placer")
            .describe("Automatically places torches in dark areas.", "周囲の暗い場所に自動で松明を設置します。")
            .unlockWith(Items.TORCH, 5)
            .ai((ai, prio) -> {
                ai.preset(prio, GoalPresets.PLACE_TORCH, 1.0D, Map.of());
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> FARMING = behavior("farming", () -> BehaviorSpec.builder()
            .name("Farming", "Farming")
            .describe("Harvests and replants crops.", "周囲の作物を収穫し、種を植え直します。")
            .unlockWith(Items.IRON_HOE, 1)
            .ai((ai, prio) -> {
                ai.preset(prio, GoalPresets.FARMING, 1.0D, Map.of("searchRange", 16.0));
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> COLLECTOR = behavior("collector", () -> BehaviorSpec.builder()
            .name("Item Collector", "Item Collector")
            .describe("Picks up items lying on the ground.", "周囲に落ちているアイテムを拾い集めます。")
            .unlockWith(Items.HOPPER, 3)
            .ai((ai, prio) -> {
                ai.preset(prio, GoalPresets.PICKUP_ITEM, 1.2D, Map.of());
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> LUMBERJACK = behavior("lumberjack", () -> BehaviorSpec.builder()
            .name("Lumberjack", "Lumberjack")
            .describe("Chops down trees.", "周囲の木を伐採します。")
            .unlockWith(Items.IRON_AXE, 3)
            .ai((ai, prio) -> {
                ai.preset(prio, GoalPresets.LUMBERJACK, 1.0D, Map.of("searchRange", 16.0));
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> BREEDER = behavior("breeder", () -> BehaviorSpec.builder()
            .name("Animal Breeder", "Animal Breeder")
            .describe("Breeds animals.", "周囲の動物を繁殖させます。")
            .unlockWith(Items.WHEAT, 20)
            .ai((ai, prio) -> {
                ai.preset(prio, GoalPresets.BREEDER, 1.2D, Map.of());
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> FISHER = behavior("fisher", () -> BehaviorSpec.builder()
            .name("Fisher", "Fisher")
            .describe("Fishes at nearby water sources.", "周囲の水場で釣りをします。")
            .unlockWith(Items.FISHING_ROD, 3)
            .ai((ai, prio) -> {
                ai.preset(prio, GoalPresets.FISHER, 1.0D, Map.of());
            })
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> MECHANICAL = behavior("mechanical", () -> BehaviorSpec.builder()
            .name("Lua Control", "Lua Control")
            .describe("Controlled by a Lua program.", "Luaプログラムによって行動を制御されます。")
            .exclusive()
            .unlockWhen(ModRegistries.SIMPLE_MACHINE_ITEM, ModBehaviors::luaControlUnlocked)
            .ai((ai, prio) -> {
                ai.preset(prio, GoalPresets.MACHINE_MOVE, 1.0D, Map.of());
            })
            .build());

    /** Lua 制御の解放条件: シンプルマシン 1 個以上、かつ機械ポイントが全ポイントの 15% 以上。 */
    private static boolean luaControlUnlocked(Map<String, Integer> counts) {
        Item machineItem = ModRegistries.SIMPLE_MACHINE_ITEM.get();
        int machineBlocks = BioMobGenerator.getCount(counts, machineItem);
        if (machineBlocks < 1) return false;
        int machinePoints = BioMobGenerator.getMachinePoints(counts);
        int totalPoints = machinePoints + BioMobGenerator.getMonsterPoints(counts) + BioMobGenerator.getAnimalPoints(counts);
        if (totalPoints == 0) totalPoints = 1;
        return ((double) machinePoints / totalPoints) >= 0.15;
    }

    /** データ生成: lunex 名前空間のビヘイビアの名前・説明を言語ファイルへ書き出す。 */
    public static void gatherTranslations(LunexLanguageProvider provider) {
        for (BehaviorSpec.Entry e : BehaviorSpec.all()) {
            ResourceLocation id = e.id();
            if (!id.getNamespace().equals(com.nishiyu.lunex.Lunex.MODID)) continue;
            provider.addTranslation(BehaviorSpec.nameKey(id), e.spec().nameEn(), e.spec().nameJa());
            provider.addTranslation(BehaviorSpec.descKey(id), e.spec().descEn(), e.spec().descJa());
        }
    }
}
