package com.nishiyu.lunex.bio.entity;

import com.nishiyu.lunex.bio.entity.bt.BehaviorTree;
import com.nishiyu.lunex.bio.entity.bt.Stage;
import com.nishiyu.lunex.bio.entity.bt.TreeSpec;
import com.nishiyu.lunex.common.datagen.LunexLanguageProvider;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.registries.DeferredHolder;

import java.util.Map;
import java.util.function.Supplier;

import static com.nishiyu.lunex.bio.entity.bt.BtActions.*;
import static com.nishiyu.lunex.bio.entity.bt.BtConditions.*;
import static com.nishiyu.lunex.bio.entity.bt.BtNodes.*;
import static com.nishiyu.lunex.common.registry.ModRegistries.BIO_BEHAVIORS;

/**
 * Lunex 本体のビヘイビア宣言（レジストリ {@code lunex:bio_behavior}。COMPILATION_SPEC §10.5 PX-3）。
 * <p>
 * BioPrinter の AI タブ・解放判定・排他・生成・保存（ID 文字列）・翻訳はここから派生する。一覧はこの宣言順（＝レジストリ順）。
 * AI は段ごとのビヘイビアツリー（PT。{@link Stage}）で宣言する。葉は {@code BtConditions} / {@code BtActions}、組み立ては {@code BtNodes}。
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

    // ==========================================
    // 木の部品
    // ==========================================

    /** 戦う相手を入れる黒板のキー（戦闘のビヘイビアで共有する）。 */
    static final String ENEMY = "enemy";

    /** 攻撃してきた相手、いなければ見えている {@code group} を {@link #ENEMY} に入れて {@code attack} する。 */
    private static TreeSpec defend(String group, TreeSpec attack) {
        return selector(
                sequence(HURT_BY.with("store", ENEMY), attack).named("retaliate"),
                sequence(ENTITY_NEAR.with("type", group, "store", ENEMY, "filter", "attackable"), attack).named("engage"));
    }

    private static TreeSpec melee(double speed) {
        return ATTACK_MELEE.with("key", ENEMY, "speed", speed);
    }

    /** ブロックを探して近づき、壊す（農業・伐採）。 */
    private static TreeSpec harvest(String block, int radius, double approach) {
        String key = "harvest";
        return sequence(
                FIND_BLOCK.with("block", block, "radius", radius, "store", key),
                MOVE_TO.with("key", key, "distance", approach),
                MINE.with("key", key));
    }

    /** 近くのプレイヤーを見る（{@code look_target}）。 */
    private static TreeSpec lookAtPlayer() {
        return sequence(ENTITY_NEAR.with("type", "@player", "radius", 6, "store", "look_target"),
                LOOK_AT.with("key", "look_target", "ticks", 40)).named("look_at_player");
    }

    private static TreeSpec lookAround() {
        return sequence(CHANCE.with("p", 0.02), LOOK_AROUND.with()).named("look_around");
    }

    // ==========================================
    // ビヘイビア
    // ==========================================

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> FOLLOWER = behavior("follower", () -> BehaviorSpec.builder()
            .name("Follow Player", "Follow Player")
            .describe("Follows the player.", "プレイヤーに追従します。")
            .unlockedByDefault()
            // 10 ブロック以内のプレイヤーが 3 ブロックより離れたら、2.5 ブロックまで近づく。そばにいる間は他の段（収集・伐採など）に譲る
            .tree(Stage.FOLLOW, sequence(
                    ENTITY_NEAR.with("type", "@player", "radius", 10, "store", "leader"),
                    invert(NEAR.with("key", "leader", "distance", 3)),
                    MOVE_TO.with("key", "leader", "distance", 2.5, "speed", 1.2)))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> WAIT = behavior("wait", () -> BehaviorSpec.builder()
            .name("Wait / Stay", "Wait / Stay")
            .describe("Stays in the current location.", "その場に待機します。")
            .unlockedByDefault()
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> WANDER = behavior("wander", () -> BehaviorSpec.builder()
            .name("Wander Freely", "Wander Freely")
            .describe("Wanders around freely.", "自由に行動します。")
            .unlockedByDefault()
            // 1 tick に 1/120 の確率で歩き出す。それ以外はプレイヤーを見る・見回す。見る・見回す間は抽選しないので、歩き出すのは平均で約 190 tick に
            // 1 回（バニラの散歩は、見回しに割り込んで約 120 tick に 1 回。DESIGN_PLAN.md D-33）
            .tree(Stage.IDLE, selector(
                    sequence(CHANCE.with("p", 1.0 / 120), com.nishiyu.lunex.bio.entity.bt.BtActions.WANDER.with("speed", 1.0)).named("stroll"),
                    lookAtPlayer(),
                    lookAround()))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> AUTONOMOUS = behavior("autonomous", () -> BehaviorSpec.builder()
            .name("Autonomous", "Autonomous")
            .describe("Acts naturally on its own.", "自律的に自然な行動をとります。")
            .unlockedByDefault()
            .tree(Stage.IDLE, selector(lookAtPlayer(), lookAround()))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> HOSTILE = behavior("hostile", () -> BehaviorSpec.builder()
            .name("Hostile (Attack)", "Hostile (Attack)")
            .describe("Attacks players on sight.", "プレイヤーを見つけると攻撃します。")
            .unlockedByDefault()
            .tree(Stage.COMBAT, sequence(
                    ENTITY_NEAR.with("type", "@player", "store", ENEMY, "filter", "attackable"),
                    melee(1.2)))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> FIGHTER = behavior("fighter", () -> BehaviorSpec.builder()
            .name("Fighter (Defend)", "Fighter (Defend)")
            .describe("Fights back against hostile monsters.", "敵対的なモンスターに応戦します。")
            .unlockedByDefault()
            .tree(Stage.COMBAT, defend("@monster", melee(1.2)))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> TIMID = behavior("timid", () -> BehaviorSpec.builder()
            .name("Timid (Flee)", "Timid (Flee)")
            .describe("Flees when attacked.", "攻撃されると逃亡します。")
            .unlockedByDefault()
            // 攻撃されて 5 秒の間・燃えている間は走って逃げる（バニラの PanicGoal と同じ）
            .tree(Stage.SURVIVAL, sequence(
                    selector(ATTACKED.with("ticks", 100), BURNING.with()),
                    PANIC.with("speed", 1.25)))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> LOYAL = behavior("loyal", () -> BehaviorSpec.builder()
            .name("Loyal (Guard Player)", "Loyal (Guard Player)")
            .describe("Guards and attacks threats to the player.", "プレイヤーを守り、脅威を排除します。")
            .unlockWith(Items.LEAD, 5)
            .tree(Stage.COMBAT, sequence(
                    OWNER_THREAT.with("radius", 16, "store", ENEMY),
                    melee(1.2)))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> BERSERKER = behavior("berserker", () -> BehaviorSpec.builder()
            .name("Berserker (Attack All)", "Berserker (Attack All)")
            .describe("Attacks all living entities.", "周囲のあらゆる生物を無差別に攻撃します。")
            .unlockWith(Items.REDSTONE_BLOCK, 3)
            .tree(Stage.COMBAT, sequence(
                    ENTITY_NEAR.with("type", "@living", "store", ENEMY, "filter", "attackable"),
                    melee(1.2)))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> ARCHER = behavior("archer", () -> BehaviorSpec.builder()
            .name("Archer (Ranged)", "Archer (Ranged)")
            .describe("Attacks from a distance using ranged weapons.", "遠距離から飛び道具で攻撃します。")
            .unlockWith(Items.BOW, 5)
            .tree(Stage.COMBAT, defend("@monster", SHOOT.with("key", ENEMY, "speed", 1.0)))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> SWORDSMAN = behavior("swordsman", () -> BehaviorSpec.builder()
            .name("Swordsman (Dash Attack)", "Swordsman (Dash Attack)")
            .describe("Dashes towards targets to perform melee attacks.", "標的に突進して近接攻撃を行います。")
            .unlockWith(Items.SHIELD, 3)
            .tree(Stage.COMBAT, defend("@monster", melee(1.5)))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> HIT_AND_RUN = behavior("hit_and_run", () -> BehaviorSpec.builder()
            .name("Hit and Run", "Hit and Run")
            .describe("Attacks and immediately retreats.", "攻撃を当てた直後に距離を取ります。")
            .unlockWith(Items.RABBIT_FOOT, 2)
            // 1 撃当てたら 2 秒（または 8 ブロック離れるまで）逃げ、また近づく
            .tree(Stage.COMBAT, defend("@monster", sequence(
                    ATTACK_MELEE.with("key", ENEMY, "speed", 1.2, "hits", 1),
                    timeout(40, MOVE_AWAY.with("key", ENEMY, "distance", 8, "speed", 1.5)))))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> KAMIKAZE = behavior("kamikaze", () -> BehaviorSpec.builder()
            .name("Kamikaze (Explode)", "Kamikaze (Explode)")
            .describe("Explodes upon reaching the target.", "標的に接近して自爆します。")
            .unlockWith(Items.TNT, 10)
            // 3 ブロック以内で 1.5 秒の導火線ののち自爆する（離れられたら追い直す）
            .tree(Stage.COMBAT, sequence(
                    ENTITY_NEAR.with("type", "@monster", "store", ENEMY, "filter", "attackable"),
                    MOVE_TO.with("key", ENEMY, "distance", 2.5, "speed", 1.3),
                    EXPLODE.with("key", ENEMY, "distance", 3, "fuse", 30, "power", 3)))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> TORCH_PLACING = behavior("torch_placing", () -> BehaviorSpec.builder()
            .name("Torch Placer", "Torch Placer")
            .describe("Automatically places torches in dark areas.", "周囲の暗い場所に自動で松明を設置します。")
            .unlockWith(Items.TORCH, 5)
            // 移動を伴わないため、他の行動と並行に 1 秒ごとに足元を確かめる
            .tree(Stage.AMBIENT, cooldown(20, PLACE_TORCH.with("light", 8)))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> FARMING = behavior("farming", () -> BehaviorSpec.builder()
            .name("Farming", "Farming")
            .describe("Harvests and replants crops.", "周囲の作物を収穫し、種を植え直します。")
            .unlockWith(Items.IRON_HOE, 1)
            .tree(Stage.WORK, harvest("minecraft:wheat", 16, 1.5))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> COLLECTOR = behavior("collector", () -> BehaviorSpec.builder()
            .name("Item Collector", "Item Collector")
            .describe("Picks up items lying on the ground.", "周囲に落ちているアイテムを拾い集めます。")
            .unlockWith(Items.HOPPER, 3)
            .tree(Stage.WORK, sequence(
                    ENTITY_NEAR.with("type", "@item", "radius", 8, "store", "item", "filter", "pickable"),
                    MOVE_TO.with("key", "item", "distance", 1.0, "speed", 1.2),
                    PICK_UP.with("key", "item")))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> LUMBERJACK = behavior("lumberjack", () -> BehaviorSpec.builder()
            .name("Lumberjack", "Lumberjack")
            .describe("Chops down trees.", "周囲の木を伐採します。")
            .unlockWith(Items.IRON_AXE, 3)
            .tree(Stage.WORK, harvest("minecraft:oak_log", 16, 2.0))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> BREEDER = behavior("breeder", () -> BehaviorSpec.builder()
            .name("Animal Breeder", "Animal Breeder")
            .describe("Breeds animals.", "周囲の動物を繁殖させます。")
            .unlockWith(Items.WHEAT, 20)
            .tree(Stage.WORK, sequence(
                    HAS_ITEM.with("item", "minecraft:wheat"),
                    ENTITY_NEAR.with("type", "minecraft:cow", "radius", 10, "store", "animal", "filter", "breedable"),
                    MOVE_TO.with("key", "animal", "distance", 2.0, "speed", 1.2),
                    BREED.with("key", "animal")))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> FISHER = behavior("fisher", () -> BehaviorSpec.builder()
            .name("Fisher", "Fisher")
            .describe("Fishes at nearby water sources.", "周囲の水場で釣りをします。")
            .unlockWith(Items.FISHING_ROD, 3)
            .tree(Stage.WORK, sequence(
                    FIND_WATER.with("radius", 8, "store", "water"),
                    MOVE_TO.with("key", "water", "distance", 3.5),
                    FISH.with("key", "water")))
            .build());

    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> MECHANICAL = behavior("mechanical", () -> BehaviorSpec.builder()
            .name("Program Control", "プログラム制御")
            .describe("Controlled by its own Lunex Script program (.cs).", "個別プログラム（Lunex Script の .cs）によって行動を制御されます。")
            .exclusive()
            .unlockWhen(ModRegistries.SIMPLE_MACHINE_ITEM, ModBehaviors::programControlUnlocked)
            // mob.moveTo(x, y, z) の目的地（記憶の destination。mob.stop() まで保持する）へ向かう
            .tree(Stage.WORK, sequence(
                    HAS.with("key", BehaviorTree.DESTINATION),
                    MOVE_TO.with("key", BehaviorTree.DESTINATION, "distance", 1.0)))
            .build());

    /** プログラム制御（mechanical）の解放条件: シンプルマシン 1 個以上、かつ機械ポイントが全ポイントの 15% 以上。 */
    private static boolean programControlUnlocked(Map<String, Integer> counts) {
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
