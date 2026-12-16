package com.nishiyu.lunex.bio.entity.traits;

import com.nishiyu.lunex.bio.entity.traits.TraitSpec.Category;
import com.nishiyu.lunex.common.datagen.LunexLanguageProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.registries.DeferredHolder;

import java.util.function.Supplier;

import static com.nishiyu.lunex.common.registry.ModRegistries.BIO_TRAITS;

/**
 * Lunex 本体の特性宣言（レジストリ {@code lunex:bio_trait}。COMPILATION_SPEC §10.5 PX-3）。
 * <p>
 * 1 特性 = 1 宣言（分類・前提・必要素材・ステータス補正・説明・効果のフック）。BioPrinter の一覧・前提ツリー・解放判定、
 * 生成、保存（ID 文字列）、翻訳はここから派生する。BioPrinter の一覧はこの宣言順（＝レジストリ順）に並ぶ。
 * 効果の実装は {@link TraitEffects}。
 */
public final class ModTraits {

    private ModTraits() {
    }

    /** {@code ModRegistries#register} から呼ばれ、このクラスの宣言を DeferredRegister へ載せる。 */
    public static void bootstrap() {
    }

    private static DeferredHolder<TraitSpec, TraitSpec> trait(String path, Supplier<TraitSpec> spec) {
        return BIO_TRAITS.register(path, spec);
    }

    public static final DeferredHolder<TraitSpec, TraitSpec> BIO_CORE = trait("bio_core", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Bio Core", "バイオコア")
            .describe("Source of life. The starting point of everything.", "生命の源。すべての起点。")
            .material(Items.APPLE, 1)
            .status(builder -> {
                builder.addHealth(10.0D);
                builder.addAttack(2.0D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> VITALITY = trait("vitality", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Vitality", "生命力")
            .describe("Increases max health.", "最大体力が上昇する。")
            .requires("bio_core")
            .material(Items.BEEF, 2)
            .status(builder -> {
                builder.addHealth(5.0D);
                builder.multiplyHealth(1.2D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> HYPER_METABOLISM = trait("hyper_metabolism", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Hyper Metabolism", "超代謝")
            .describe("Greatly increases max health.", "最大体力が大きく上昇する。")
            .requires("vitality")
            .material(Items.GOLDEN_CARROT, 2)
            .status(builder -> {
                builder.addHealth(10.0D);
                builder.multiplyHealth(1.1D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> THICK_FAT = trait("thick_fat", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Thick Fat", "厚い脂肪")
            .describe("Increases max health and armor.", "最大体力とアーマー値が上昇する。")
            .requires("hyper_metabolism")
            .material(Items.PORKCHOP, 4)
            .status(builder -> {
                builder.addHealth(5.0D);
                builder.addArmor(2.0D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> IMMORTAL_CELLS = trait("immortal_cells", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Immortal Cells", "不死の細胞")
            .describe("Dramatically increases max health.", "最大体力が劇的に上昇する。")
            .requires("thick_fat")
            .material(Items.TOTEM_OF_UNDYING, 1)
            .status(builder -> {
                builder.addHealth(20.0D);
                builder.multiplyHealth(1.5D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> FRAGILE = trait("fragile", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Fragile", "虚弱")
            .describe("Decreases max health.", "最大体力が低下する。")
            .requires("vitality")
            .status(builder -> builder.multiplyHealth(0.7D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> TOUGH_SKIN = trait("tough_skin", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Tough Skin", "硬い皮膚")
            .describe("Increases armor.", "アーマー値が上昇する。")
            .requires("bio_core")
            .material(Items.LEATHER, 2)
            .status(builder -> {
                builder.addArmor(4.0D);
                builder.multiplyArmor(1.5D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> HARDENED_SCALES = trait("hardened_scales", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Hardened Scales", "硬質鱗")
            .describe("Further increases armor.", "アーマー値がさらに上昇する。")
            .requires("tough_skin")
            .material(Items.PRISMARINE_SHARD, 2)
            .status(builder -> {
                builder.addArmor(2.0D);
                builder.multiplyArmor(1.2D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> SHOCK_ABSORPTION = trait("shock_absorption", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Shock Absorption", "衝撃吸収")
            .describe("Increases max health and armor.", "最大体力とアーマー値が同時に上昇する。")
            .requires("hardened_scales")
            .material(Items.SLIME_BALL, 4)
            .status(builder -> {
                builder.addHealth(5.0D);
                builder.addArmor(2.0D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> TITANIUM_CARAPACE = trait("titanium_carapace", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Titanium Carapace", "チタンの甲殻")
            .describe("Greatly increases armor and health, but slightly reduces speed.", "アーマー値と最大体力が大幅に上昇するが、移動速度が少し低下する。")
            .requires("shock_absorption")
            .material(Items.IRON_BLOCK, 2)
            .status(builder -> {
                builder.addArmor(6.0D);
                builder.multiplyArmor(1.5D);
                builder.multiplyHealth(1.2D);
                builder.multiplySpeed(0.85D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> WEAK_SKIN = trait("weak_skin", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Weak Skin", "脆い皮膚")
            .describe("Decreases armor.", "アーマー値が低下する。")
            .requires("tough_skin")
            .status(builder -> builder.multiplyArmor(0.5D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> AGILE = trait("agile", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Agile", "俊敏")
            .describe("Increases movement speed.", "移動速度が上昇する。")
            .requires("bio_core")
            .material(Items.SUGAR, 2)
            .status(builder -> {
                builder.addSpeed(0.1D);
                builder.multiplySpeed(1.2D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> FLEXIBLE_JOINTS = trait("flexible_joints", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Flexible Joints", "柔軟な関節")
            .describe("Further increases movement speed.", "移動速度がさらに上昇する。")
            .requires("agile")
            .material(Items.RABBIT_HIDE, 4)
            .status(builder -> {
                builder.addSpeed(0.05D);
                builder.multiplySpeed(1.1D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> LIGHT_WEIGHT = trait("light_weight", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Light Weight", "軽量化")
            .describe("Increases speed but slightly reduces armor.", "移動速度が上がるが、アーマー値が少し低下する。")
            .requires("flexible_joints")
            .material(Items.FEATHER, 4)
            .status(builder -> {
                builder.multiplySpeed(1.2D);
                builder.multiplyArmor(0.8D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> AERODYNAMIC = trait("aerodynamic", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Aerodynamic", "流線型の体")
            .describe("Extremely increases movement speed.", "移動速度が極めて高くなる。")
            .requires("light_weight")
            .material(Items.PHANTOM_MEMBRANE, 2)
            .status(builder -> {
                builder.addSpeed(0.1D);
                builder.multiplySpeed(1.3D);
                builder.addMaxMovementSpeed(0.5D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> LETHARGIC = trait("lethargic", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Lethargic", "無気力")
            .describe("Decreases movement speed.", "移動速度が低下する。")
            .requires("agile")
            .status(builder -> builder.multiplySpeed(0.8D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> PHOTOSENSITIVE = trait("photosensitive", () -> TraitSpec.builder(Category.WEAKNESS_TRAIT)
            .name("Photosensitive", "光過敏症")
            .describe("Burns when exposed to sunlight.", "日光を浴びると炎上する。")
            .requires("weak_skin")
            .onTick(TraitEffects::photosensitive)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> STURDY = trait("sturdy", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Sturdy", "頑強")
            .describe("Has high durability and knockback resistance.", "高い耐久力とノックバック耐性を持つ。")
            .requires("tough_skin")
            .material(Items.IRON_INGOT, 2)
            .status(builder -> {
                builder.addHealth(10.0D);
                builder.multiplyHealth(1.5D);
                builder.addKnockbackResistance(0.5D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> HEAVY = trait("heavy", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Heavy", "重量級")
            .describe("Greatly decreases movement speed.", "体が重く、移動速度が大きく低下する。")
            .requires("sturdy")
            .status(builder -> builder.multiplySpeed(0.6D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> SHARP_CLAWS = trait("sharp_claws", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Sharp Claws", "鋭い爪")
            .describe("Slightly increases attack power.", "攻撃力が少し上昇する。")
            .requires("bio_core")
            .material(Items.FLINT, 2)
            .status(builder -> {
                builder.addAttack(3.0D);
                builder.multiplyAttack(1.2D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> SERRATED_TEETH = trait("serrated_teeth", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Serrated Teeth", "鋸歯")
            .describe("Further increases attack power.", "攻撃力がさらに上昇する。")
            .requires("sharp_claws")
            .material(Items.IRON_NUGGET, 4)
            .status(builder -> {
                builder.addAttack(2.0D);
                builder.multiplyAttack(1.1D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> MUSCLE_FIBER = trait("muscle_fiber", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Muscle Fiber", "強化筋繊維")
            .describe("Increases attack power and movement speed.", "攻撃力と移動速度がバランスよく上昇する。")
            .requires("serrated_teeth")
            .material(Items.LEATHER, 4)
            .status(builder -> {
                builder.addAttack(2.0D);
                builder.multiplySpeed(1.1D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> BONE_CRUSHER = trait("bone_crusher", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Bone Crusher", "骨砕き")
            .describe("Greatly increases attack power but decreases speed.", "攻撃力が大きく跳ね上がるが、少し動きが重くなる。")
            .requires("muscle_fiber")
            .material(Items.IRON_BLOCK, 1)
            .status(builder -> {
                builder.addAttack(4.0D);
                builder.multiplyAttack(1.3D);
                builder.multiplySpeed(0.9D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> DULL_CLAWS = trait("dull_claws", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Dull Claws", "鈍い爪")
            .describe("Decreases attack power.", "爪が鈍り、攻撃力が低下する。")
            .requires("sharp_claws")
            .status(builder -> builder.multiplyAttack(0.7D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> LETHAL_CLAWS = trait("lethal_claws", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Lethal Claws", "致命の爪")
            .describe("Greatly increases attack power.", "極めて鋭い爪。攻撃力が大幅に上昇する。")
            .requires("dull_claws")
            .material(Items.DIAMOND, 2)
            .material(Items.IRON_SWORD, 1)
            .status(builder -> {
                builder.addAttack(5.0D);
                builder.multiplyAttack(1.5D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> GLASS_CANNON = trait("glass_cannon", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Glass Cannon", "ガラスの大砲")
            .describe("Extreme attack power, but takes much more damage.", "超攻撃力を持つが、受けるダメージも激増する。")
            .requires("lethal_claws")
            .material(Items.TNT, 2)
            .status(builder -> {
                builder.multiplyAttack(2.0D);
                builder.multiplyDamageTaken(1.5f);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> REGENERATION = trait("regeneration", () -> TraitSpec.builder(Category.COMBAT_ABILITY)
            .name("Regeneration", "自己再生")
            .describe("Gradually restores health.", "体力が自然に回復するようになる。")
            .requires("vitality")
            .material(Items.GHAST_TEAR, 1)
            .material(Items.GOLDEN_APPLE, 1)
            .onTick(TraitEffects::regeneration)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> BRITTLE_BONES = trait("brittle_bones", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Brittle Bones", "脆い骨")
            .describe("Decreases armor.", "骨がもろくなり、アーマー値が低下する。")
            .requires("agile")
            .status(builder -> builder.multiplyArmor(0.6D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> STEEL_BONES = trait("steel_bones", () -> TraitSpec.builder(Category.COMBAT_ABILITY)
            .name("Steel Bones", "鋼鉄の骨")
            .describe("Greatly increases armor and durability.", "鋼鉄の骨格。防御力と耐久力が大幅に上昇する。")
            .requires("brittle_bones")
            .material(Items.NETHERITE_SCRAP, 1)
            .material(Items.IRON_BLOCK, 2)
            .status(builder -> {
                builder.addArmor(8.0D);
                builder.multiplyArmor(2.0D);
                builder.multiplyHealth(1.3D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> CORE_FRAGMENT = trait("core_fragment", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Core Fragment", "コアの欠片")
            .describe("Slightly increases all stats.", "微弱な属性エネルギー。全ステータスが少し上昇。")
            .material(Items.REDSTONE, 2)
            .status(builder -> {
                builder.addHealth(5.0D);
                builder.addAttack(2.0D);
                builder.addSpeed(0.05D);
                builder.multiplyHealth(1.05D);
                builder.multiplyAttack(1.05D);
                builder.multiplySpeed(1.05D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> ENERGY_CONDENSATION = trait("energy_condensation", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Energy Condensation", "エネルギー圧縮")
            .describe("Slightly increases all stats.", "全ステータスがバランスよく上昇する。")
            .requires("core_fragment")
            .material(Items.REDSTONE_BLOCK, 1)
            .status(builder -> {
                builder.addHealth(2.0D);
                builder.addAttack(1.0D);
                builder.multiplyHealth(1.05D);
                builder.multiplyAttack(1.05D);
                builder.multiplySpeed(1.05D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> MANA_INFUSED = trait("mana_infused", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Mana Infused", "魔力付与")
            .describe("Further increases all stats.", "さらに全ステータスが上昇する。")
            .requires("energy_condensation")
            .material(Items.LAPIS_BLOCK, 1)
            .status(builder -> {
                builder.addHealth(2.0D);
                builder.addArmor(1.0D);
                builder.multiplyHealth(1.05D);
                builder.multiplyArmor(1.05D);
                builder.multiplyAttack(1.05D);
                builder.multiplySpeed(1.05D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> REACTOR_CORE = trait("reactor_core", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Reactor Core", "リアクターコア")
            .describe("A powerful core that enhances everything. Leads to elemental cores.", "全てを強化する強力なコア。各属性コアへの派生元となる。")
            .requires("mana_infused")
            .material(Items.DIAMOND_BLOCK, 1)
            .status(builder -> {
                builder.addHealth(5.0D);
                builder.addAttack(2.0D);
                builder.multiplyHealth(1.1D);
                builder.multiplyAttack(1.1D);
                builder.multiplySpeed(1.1D);
                builder.multiplyArmor(1.1D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> UNSTABLE_ENERGY = trait("unstable_energy", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Unstable Energy", "不安定なエネルギー")
            .describe("Decreases health due to instability.", "エネルギーが不安定になり、体力が低下する。")
            .requires("core_fragment")
            .status(builder -> builder.multiplyHealth(0.8D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> OVERCHARGED = trait("overcharged", () -> TraitSpec.builder(Category.BASE_ENHANCEMENT)
            .name("Overcharged", "オーバーチャージ")
            .describe("Greatly increases attack power.", "過剰なエネルギーで攻撃力が大幅に上昇する。")
            .requires("unstable_energy")
            .material(Items.GLOWSTONE_DUST, 2)
            .status(builder -> {
                builder.addAttack(4.0D);
                builder.multiplyAttack(1.3D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> FIRE_CORE = trait("fire_core", () -> TraitSpec.builder(Category.ELEMENTAL_CORE)
            .name("Fire Core", "ファイアコア")
            .describe("Grants immunity to fire/lava and sets attackers on fire.", "炎やマグマを無効化し、攻撃者に発火を付与する。")
            .requires("reactor_core")
            .material(Items.MAGMA_CREAM, 2)
            .material(Items.BLAZE_ROD, 2)
            .onTick(TraitEffects.WATER_WEAKNESS)
            .onIncomingDamage(TraitEffects.immuneTo(DamageTypeTags.IS_FIRE))
            .onHurtBy(10, TraitEffects.retaliate((mob, attacker) -> attacker.igniteForSeconds(5)))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> ICE_CORE = trait("ice_core", () -> TraitSpec.builder(Category.ELEMENTAL_CORE)
            .name("Ice Core", "アイスコア")
            .describe("Grants immunity to freezing and slows attackers.", "凍結を無効化し、攻撃者に移動低下を付与する。")
            .requires("reactor_core")
            .material(Items.SNOWBALL, 2)
            .material(Items.ICE, 2)
            .onIncomingDamage(TraitEffects.immuneTo(DamageTypeTags.IS_FREEZING))
            .onHurtBy(20, TraitEffects.retaliate((mob, attacker) -> attacker.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 1))))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> ELECTRIC_CORE = trait("electric_core", () -> TraitSpec.builder(Category.ELEMENTAL_CORE)
            .name("Electric Core", "エレクトリックコア")
            .describe("Grants immunity to lightning and shocks nearby enemies.", "雷を無効化し、周囲の敵を感電させる。")
            .requires("reactor_core")
            .material(Items.COPPER_INGOT, 2)
            .material(Items.LIGHTNING_ROD, 2)
            .onIncomingDamage(TraitEffects.immuneTo(DamageTypeTags.IS_LIGHTNING))
            .onHurtBy(70, TraitEffects.retaliate(TraitEffects::electricRetaliation))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> VENOM_CORE = trait("venom_core", () -> TraitSpec.builder(Category.ELEMENTAL_CORE)
            .name("Venom Core", "ヴェノムコア")
            .describe("Inflicts poison and thorns damage to attackers.", "攻撃者に毒と反射ダメージを付与する。")
            .requires("reactor_core")
            .material(Items.SPIDER_EYE, 2)
            .material(Items.PUFFERFISH, 2)
            .onHurtBy(30, TraitEffects.retaliate(TraitEffects::venomRetaliation))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> VOID_CORE = trait("void_core", () -> TraitSpec.builder(Category.ELEMENTAL_CORE)
            .name("Void Core", "ヴォイドコア")
            .describe("Grants immunity to projectiles and a chance to teleport when hit.", "飛び道具を無効化し、被弾時に確率でワープする。")
            .requires("reactor_core")
            .material(Items.ENDER_PEARL, 2)
            .onTick(TraitEffects.WATER_WEAKNESS)
            .onIncomingDamage(TraitEffects.immuneTo(DamageTypeTags.IS_PROJECTILE))
            .onHurtBy(80, TraitEffects.TELEPORT_ON_HIT)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> SENSOR_CORE = trait("sensor_core", () -> TraitSpec.builder(Category.ELEMENTAL_CORE)
            .name("Sensor Core", "センサーコア")
            .describe("Greatly expands sensing range.", "感知範囲が大幅に広がる。")
            .requires("void_core")
            .material(Items.OBSERVER, 2)
            .material(Items.REDSTONE_BLOCK, 2)
            .status(builder -> builder.addSensingRange(24.0D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> ENERGY_LEAK = trait("energy_leak", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Energy Leak", "エネルギー漏出")
            .describe("Leaking energy decreases all stats.", "エネルギーが漏れ出し、全ステータスが低下する。")
            .requires("core_fragment")
            .status(builder -> {
                builder.multiplyHealth(0.85D);
                builder.multiplyAttack(0.85D);
                builder.multiplySpeed(0.85D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> WIND_CORE = trait("wind_core", () -> TraitSpec.builder(Category.ELEMENTAL_CORE)
            .name("Wind Core", "ウィンドコア")
            .describe("Manipulates wind to increase movement speed.", "風を操り、移動速度が向上する。")
            .requires("reactor_core")
            .material(Items.FEATHER, 4)
            .material(Items.PHANTOM_MEMBRANE, 2)
            .status(builder -> {
                builder.addSpeed(0.1D);
                builder.multiplySpeed(1.4D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> EARTH_CORE = trait("earth_core", () -> TraitSpec.builder(Category.ELEMENTAL_CORE)
            .name("Earth Core", "アースコア")
            .describe("Greatly increases durability but decreases speed.", "大地の力で耐久力が跳ね上がるが、動きは鈍くなる。")
            .requires("reactor_core")
            .material(Items.OBSIDIAN, 4)
            .material(Items.DIAMOND_BLOCK, 1)
            .status(builder -> {
                builder.addHealth(15.0D);
                builder.addArmor(10.0D);
                builder.multiplyHealth(1.6D);
                builder.multiplyArmor(1.6D);
                builder.multiplySpeed(0.8D);
                builder.multiplyDamageTaken(0.8f);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> LIGHT_CORE = trait("light_core", () -> TraitSpec.builder(Category.ELEMENTAL_CORE)
            .name("Light Core", "ライトコア")
            .describe("Deals extra damage to undead mobs.", "聖なる光を放ち、アンデッドに対して追加ダメージを与える。")
            .requires("reactor_core")
            .material(Items.GLOWSTONE, 4)
            .material(Items.AMETHYST_SHARD, 4)
            .onAttack(TraitEffects::lightCoreSmite)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> DARK_CORE = trait("dark_core", () -> TraitSpec.builder(Category.ELEMENTAL_CORE)
            .name("Dark Core", "ダークコア")
            .describe("Inflicts blindness on attackers.", "闇の力で攻撃者に盲目を付与する。")
            .requires("reactor_core")
            .material(Items.SCULK, 4)
            .material(Items.ECHO_SHARD, 1)
            .onHurtBy(40, TraitEffects.retaliate((mob, attacker) -> attacker.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 100, 0))))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> AMPHIBIOUS = trait("amphibious", () -> TraitSpec.builder(Category.ENVIRONMENTAL)
            .name("Amphibious", "水陸両用")
            .describe("Can breathe underwater and will not drown.", "水中でも呼吸ができ、溺れない。")
            .material(Items.KELP, 2)
            .onTick(TraitEffects::amphibious)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> MUSCLE_MASS = trait("muscle_mass", () -> TraitSpec.builder(Category.MORPHOLOGY)
            .name("Muscle Mass", "筋骨隆々")
            .describe("Increases attack power.", "筋肉量が増加し、攻撃力が上がる。")
            .requires("amphibious")
            .material(Items.PORKCHOP, 2)
            .status(builder -> {
                builder.addAttack(3.0D);
                builder.multiplyAttack(1.2D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> GIGANTISM = trait("gigantism", () -> TraitSpec.builder(Category.MORPHOLOGY)
            .name("Gigantism", "巨大化")
            .describe("Increases size, health, and attack power.", "巨大化し、高い体力と攻撃力を持つ。")
            .requires("muscle_mass")
            .material(Items.SLIME_BALL, 2)
            .status(builder -> {
                builder.addHealth(15.0D);
                builder.addAttack(4.0D);
                builder.multiplyHealth(1.2D);
                builder.multiplyAttack(1.2D);
                builder.setScale(1.5D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> SLUGGISH = trait("sluggish", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Sluggish", "鈍重")
            .describe("Decreases movement speed.", "動作が鈍くなり、移動速度が低下する。")
            .requires("gigantism")
            .status(builder -> builder.multiplySpeed(0.6D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> DWARFISM = trait("dwarfism", () -> TraitSpec.builder(Category.MORPHOLOGY)
            .name("Dwarfism", "小型化")
            .describe("Decreases size and increases movement speed.", "小型化し、素早く移動する。")
            .requires("amphibious")
            .material(Items.RABBIT, 2)
            .status(builder -> {
                builder.addSpeed(0.1D);
                builder.multiplySpeed(1.2D);
                builder.setScale(0.75D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> FEEBLE = trait("feeble", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Feeble", "非力")
            .describe("Decreases health and attack power.", "攻撃力と体力が低下する。")
            .requires("dwarfism")
            .status(builder -> {
                builder.multiplyHealth(0.8D);
                builder.multiplyAttack(0.8D);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> HOLLOW_BONES = trait("hollow_bones", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Hollow Bones", "空洞骨")
            .describe("Decreases armor.", "骨がスカスカになり、アーマーが低下する。")
            .requires("dwarfism")
            .status(builder -> builder.multiplyArmor(0.7D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> WINGS = trait("wings", () -> TraitSpec.builder(Category.MORPHOLOGY)
            .name("Wings", "翼")
            .describe("Negates fall damage and grants slow falling.", "落下ダメージを無効化し、ゆっくり落下する。")
            .requires("hollow_bones")
            .material(Items.PHANTOM_MEMBRANE, 2)
            .status(builder -> builder.setFallDamage(0.0f))
            .onTick(TraitEffects.selfEffect(MobEffects.SLOW_FALLING, 40))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> WALL_CLIMBING = trait("wall_climbing", () -> TraitSpec.builder(Category.MORPHOLOGY)
            .name("Wall Climbing", "壁登り")
            .describe("Can climb walls like a spider.", "クモのように壁を登ることができる。")
            .requires("feeble")
            .material(Items.STRING, 2)
            .onTravel(TraitEffects::wallClimb)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> EXTRA_EYES = trait("extra_eyes", () -> TraitSpec.builder(Category.MORPHOLOGY)
            .name("Extra Eyes", "複眼")
            .describe("Grants night vision.", "視界が広がり、暗闇でも目が見えるようになる。")
            .requires("amphibious")
            .material(Items.SPIDER_EYE, 4)
            .onTick(TraitEffects.selfEffect(MobEffects.NIGHT_VISION, 220))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> CAMOUFLAGE = trait("camouflage", () -> TraitSpec.builder(Category.MORPHOLOGY)
            .name("Camouflage", "保護色")
            .describe("Blends into the environment, increasing stealth.", "周囲の環境に溶け込み、敵から見つかりにくくなる。")
            .requires("extra_eyes")
            .material(Items.VINE, 4)
            .material(Items.LEATHER, 2)
            .status(builder -> builder.setStealth(1.5f))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> BLINDNESS = trait("blindness", () -> TraitSpec.builder(Category.WEAKNESS_TRAIT)
            .name("Blindness", "盲目")
            .describe("Greatly reduces vision range.", "目が退化し、視界が極端に狭まる。")
            .requires("extra_eyes")
            .onTick(TraitEffects.selfEffect(MobEffects.BLINDNESS, 220))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> ECHOLOCATION = trait("echolocation", () -> TraitSpec.builder(Category.COMBAT_ABILITY)
            .name("Echolocation", "反響定位")
            .describe("Senses nearby entities using sound.", "音で周囲を感知し、見えない敵も捕捉する。")
            .requires("blindness")
            .material(Items.SCULK_SENSOR, 1)
            .material(Items.ECHO_SHARD, 2)
            .status(builder -> builder.addSensingRange(16.0D))
            .onTick(TraitEffects::echolocation)
            .seesThroughWalls()
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> LONG_LEGS = trait("long_legs", () -> TraitSpec.builder(Category.MORPHOLOGY)
            .name("Long Legs", "長脚")
            .describe("Increases step height.", "足が長くなり、高い段差を飛び越えられる。")
            .requires("gigantism")
            .material(Items.RABBIT_FOOT, 2)
            .material(Items.SLIME_BLOCK, 2)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> SHORT_LEGS = trait("short_legs", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Short Legs", "短脚")
            .describe("Decreases movement speed.", "足が極端に短くなり、移動速度が大きく低下する。")
            .requires("dwarfism")
            .status(builder -> builder.multiplySpeed(0.7D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> THORNS_SKIN = trait("thorns_skin", () -> TraitSpec.builder(Category.COMBAT_ABILITY)
            .name("Thorns Skin", "茨の皮膚")
            .describe("Deals thorns damage to attackers.", "皮膚に棘が生え、攻撃者にダメージを返す。")
            .requires("muscle_mass")
            .material(Items.CACTUS, 4)
            .material(Items.POINTED_DRIPSTONE, 4)
            .onHurtBy(60, TraitEffects.retaliate(TraitEffects::thornsRetaliation))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> BUOYANT = trait("buoyant", () -> TraitSpec.builder(Category.ENVIRONMENTAL)
            .name("Buoyant", "浮力")
            .describe("Naturally floats upwards in water.", "水に入ると自然に浮き上がりやすくなる。")
            .material(Items.KELP, 4)
            .onTick(TraitEffects::buoyant)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> SOFT_BODY = trait("soft_body", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Soft Body", "軟体")
            .describe("Decreases armor.", "体が柔らかくなり、アーマーが低下する。")
            .requires("buoyant")
            .status(builder -> builder.multiplyArmor(0.8D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> BOUNCY = trait("bouncy", () -> TraitSpec.builder(Category.ENVIRONMENTAL)
            .name("Bouncy", "弾力")
            .describe("Negates fall damage and bounces upon landing.", "落下ダメージを無効化し、着地時に弾む。")
            .requires("soft_body")
            .material(Items.SLIME_BLOCK, 2)
            .status(builder -> builder.setFallDamage(0.0f))
            .onFall(TraitEffects::bounce)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> GLOWING = trait("glowing", () -> TraitSpec.builder(Category.ENVIRONMENTAL)
            .name("Glowing", "発光")
            .describe("Emits light in the dark.", "暗闇で光を放ち、周囲を照らす。")
            .material(Items.GLOW_INK_SAC, 2)
            .onTick(TraitEffects.selfEffect(MobEffects.GLOWING, 220))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> VOLATILE = trait("volatile", () -> TraitSpec.builder(Category.WEAKNESS_TRAIT)
            .name("Volatile", "揮発性")
            .describe("Takes more damage from explosions.", "爆発耐性が下がり、ダメージを受けやすくなる。")
            .requires("glowing")
            .onIncomingDamage(TraitEffects.weakTo(DamageTypeTags.IS_EXPLOSION, 2.0F))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> EXPLOSIVE_DEATH = trait("explosive_death", () -> TraitSpec.builder(Category.COMBAT_ABILITY)
            .name("Explosive Death", "爆発四散")
            .describe("Explodes violently upon death.", "死亡時に大爆発を起こす。")
            .requires("volatile")
            .material(Items.TNT, 2)
            .onDeath(TraitEffects::explodeOnDeath)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> PHOTOSYNTHESIS = trait("photosynthesis", () -> TraitSpec.builder(Category.ENVIRONMENTAL)
            .name("Photosynthesis", "光合成")
            .describe("Periodically generates seeds when exposed to sunlight.", "日光を浴びると定期的に種を生成する。")
            .material(Items.OAK_LEAVES, 8)
            .onTick(TraitEffects::photosynthesis)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> MAGNETIC = trait("magnetic", () -> TraitSpec.builder(Category.UTILITY)
            .name("Magnetic", "磁力")
            .describe("Automatically pulls nearby dropped items.", "周囲に落ちているアイテムを自動で引き寄せる。")
            .material(Items.IRON_BLOCK, 1)
            .status(builder -> builder.addInteractRange(4.0D))
            .onTick(TraitEffects::magnetic)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> DRY_SKIN = trait("dry_skin", () -> TraitSpec.builder(Category.WEAKNESS_TRAIT)
            .name("Dry Skin", "乾燥肌")
            .describe("Takes more damage from fire.", "極度の乾燥肌。炎によるダメージが増加する。")
            .requires("buoyant")
            .onIncomingDamage(TraitEffects.weakTo(DamageTypeTags.IS_FIRE, 2.0F))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> ABSORBENT = trait("absorbent", () -> TraitSpec.builder(Category.ENVIRONMENTAL)
            .name("Absorbent", "吸水性")
            .describe("Heals when touching water.", "水を吸収する体質。水に触れると体力が回復する。")
            .requires("dry_skin")
            .material(Items.SPONGE, 2)
            .material(Items.HEART_OF_THE_SEA, 1)
            .onTick(TraitEffects::absorbent)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> STICKY = trait("sticky", () -> TraitSpec.builder(Category.COMBAT_ABILITY)
            .name("Sticky", "粘着質")
            .describe("Slows down attackers.", "粘着質の体液で、攻撃してきた相手の動きを遅くする。")
            .requires("soft_body")
            .material(Items.SLIME_BALL, 4)
            .material(Items.COBWEB, 2)
            .onHurtBy(50, TraitEffects.retaliate((mob, attacker) -> attacker.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, 1))))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> ENDER_BLOOD = trait("ender_blood", () -> TraitSpec.builder(Category.WEAKNESS_TRAIT)
            .name("Ender Blood", "エンダーの血")
            .describe("Takes damage when touching water.", "エンダーの血が混ざり、水に触れるとダメージを受ける。")
            .requires("glowing")
            .onTick(TraitEffects.WATER_WEAKNESS)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> TELEPORTATION = trait("teleportation", () -> TraitSpec.builder(Category.COMBAT_ABILITY)
            .name("Teleportation", "瞬間移動")
            .describe("Randomly teleports when hit.", "空間を歪め、被弾時にランダムにテレポートする。")
            .requires("ender_blood")
            .material(Items.CHORUS_FRUIT, 4)
            .material(Items.ENDER_EYE, 2)
            .onHurtBy(80, TraitEffects.TELEPORT_ON_HIT)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> FRAGRANCE = trait("fragrance", () -> TraitSpec.builder(Category.ENVIRONMENTAL)
            .name("Fragrance", "芳香")
            .describe("Emits a sweet scent, growing flowers and attracting bees.", "甘い香りを放ち、周囲に花を咲かせたりミツバチを引き寄せる。")
            .requires("photosynthesis")
            .material(Items.SPORE_BLOSSOM, 1)
            .material(Items.TALL_GRASS, 4)
            .onTick(TraitEffects::fragrance)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> DOCILE = trait("docile", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Docile", "温厚")
            .describe("Decreases attack power.", "大人しくなり、攻撃力が低下する。")
            .status(builder -> builder.multiplyAttack(0.8D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> MILKABLE = trait("milkable", () -> TraitSpec.builder(Category.UTILITY)
            .name("Milkable", "乳分泌")
            .describe("Can be milked with a bucket.", "バケツでミルクを採取できる。")
            .requires("docile")
            .material(Items.MILK_BUCKET, 1)
            .material(Items.BEEF, 2)
            .onInteract(400, TraitEffects::milkable)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> SHEARABLE = trait("shearable", () -> TraitSpec.builder(Category.UTILITY)
            .name("Shearable", "羊毛体質")
            .describe("Can be sheared for wool.", "ハサミで羊毛を採取できる。")
            .requires("docile")
            .material(Items.WHITE_WOOL, 2)
            .material(Items.MUTTON, 2)
            .onInteract(500, TraitEffects::shearable)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> MOUNT = trait("mount", () -> TraitSpec.builder(Category.UTILITY)
            .name("Mount", "乗騎")
            .describe("Can be ridden with a saddle.", "サドルをつけて乗ることができるようになる。")
            .requires("docile")
            .material(Items.SADDLE, 1)
            .onInteract(100, TraitEffects::mount)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> PACK_MULE = trait("pack_mule", () -> TraitSpec.builder(Category.UTILITY)
            .name("Pack Mule", "荷運び")
            .describe("Can carry items in its inventory (9 slots).", "インベントリを持ち、アイテムを運搬できる（9スロット）。")
            .material(Items.CHEST, 1)
            .status(builder -> builder.addInventorySize(1))
            .onInteract(600, TraitEffects::packMule)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> EXPANDED_STORAGE = trait("expanded_storage", () -> TraitSpec.builder(Category.UTILITY)
            .name("Expanded Storage", "拡張インベントリ")
            .describe("Expands inventory space (27 slots).", "インベントリが拡張され、より多くのアイテムを運搬できる（27スロット）。")
            .requires("pack_mule")
            .material(Items.CHEST, 2)
            .status(builder -> builder.addInventorySize(2))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> EXCAVATOR = trait("excavator", () -> TraitSpec.builder(Category.UTILITY)
            .name("Excavator", "掘削器官")
            .describe("Greatly increases mining speed.", "採掘速度が大幅に向上する。")
            .requires("expanded_storage")
            .material(Items.IRON_PICKAXE, 1)
            .material(Items.DIAMOND, 2)
            .status(builder -> {
                builder.addMiningSpeed(3.0f);
                builder.multiplyMiningSpeed(1.5f);
            })
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> MASSIVE_STORAGE = trait("massive_storage", () -> TraitSpec.builder(Category.UTILITY)
            .name("Massive Storage", "大容量インベントリ")
            .describe("Greatly expands inventory space (54 slots).", "大容量インベントリを持ち、大量のアイテムを運搬できる（54スロット）。")
            .requires("expanded_storage")
            .material(Items.CHEST, 4)
            .material(Items.IRON_BLOCK, 1)
            .status(builder -> builder.addInventorySize(3))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> HEAVY_LOAD = trait("heavy_load", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Heavy Load", "重荷")
            .describe("Decreases movement speed.", "荷物の重さで移動速度が低下する。")
            .requires("expanded_storage")
            .status(builder -> builder.multiplySpeed(0.85D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> UPRIGHT_POSTURE = trait("upright_posture", () -> TraitSpec.builder(Category.MORPHOLOGY)
            .name("Upright Posture", "直立姿勢")
            .describe("Slightly increases movement speed.", "直立姿勢になり、移動速度が少し上がる。")
            .material(Items.BONE, 2)
            .status(builder -> builder.multiplySpeed(1.1D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> WEAK_ARMS = trait("weak_arms", () -> TraitSpec.builder(Category.WEAKNESS_STAT)
            .name("Weak Arms", "腕力低下")
            .describe("Decreases attack power.", "腕の力が弱く、攻撃力が低下する。")
            .requires("upright_posture")
            .status(builder -> builder.multiplyAttack(0.8D))
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> EQUIPABLE = trait("equipable", () -> TraitSpec.builder(Category.UTILITY)
            .name("Equipable", "武装可能")
            .describe("Can equip armor.", "防具を装備できるようになる。")
            .requires("weak_arms")
            .material(Items.IRON_CHESTPLATE, 1)
            .material(Items.LEATHER_CHESTPLATE, 1)
            .onInteract(300, TraitEffects::equipable)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> MERCHANT = trait("merchant", () -> TraitSpec.builder(Category.UTILITY)
            .name("Merchant", "交易可能")
            .describe("Can trade with players.", "プレイヤーと交易できるようになる。")
            .requires("weak_arms")
            .material(Items.EMERALD, 2)
            .onInteract(200, TraitEffects::merchant)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> NOISY = trait("noisy", () -> TraitSpec.builder(Category.WEAKNESS_TRAIT)
            .name("Noisy", "騒音")
            .describe("Attracts nearby hostile mobs.", "常に騒音を立て、周囲の敵対モブを引き寄せてしまう。")
            .requires("docile")
            .onTick(TraitEffects::noisy)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> LUMINOUS_LURE = trait("luminous_lure", () -> TraitSpec.builder(Category.UTILITY)
            .name("Luminous Lure", "発光ルアー")
            .describe("Attracts friendly mobs with beautiful light and sound.", "美しい光と音で、友好的なモブを引き寄せる。")
            .requires("noisy")
            .material(Items.GLOW_BERRIES, 4)
            .material(Items.SEA_LANTERN, 1)
            .onTick(TraitEffects::luminousLure)
            .build());

    public static final DeferredHolder<TraitSpec, TraitSpec> SHAPESHIFTER = trait("shapeshifter", () -> TraitSpec.builder(Category.UTILITY)
            .name("Shapeshifter", "変幻自在")
            .describe("Can change its appearance freely. Unlocks the Model tab.", "自身の姿を自由に変えることができるようになる。専用のModelタブが解放される。")
            .requires("bio_core")
            .material(Items.SLIME_BALL, 4)
            .material(Items.MAGMA_CREAM, 4)
            .build());

    /** データ生成: 全特性（他 MOD の宣言を含む）の名前・説明を言語ファイルへ書き出す。 */
    public static void gatherTranslations(LunexLanguageProvider provider) {
        for (TraitRegistry.Entry e : TraitRegistry.all()) {
            ResourceLocation id = e.id();
            if (!id.getNamespace().equals(com.nishiyu.lunex.Lunex.MODID)) continue;
            provider.addTranslation(TraitSpec.nameKey(id), e.spec().nameEn(), e.spec().nameJa());
            provider.addTranslation(TraitSpec.descKey(id), e.spec().descEn(), e.spec().descJa());
        }
    }
}
