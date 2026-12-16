package com.nishiyu.lunex.bio.entity.traits;

import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * 特性レジストリ（{@code lunex:bio_trait}）への問い合わせ。ID は ResourceLocation（決定 LK）。
 * 宣言は {@link ModTraits}（他 MOD は自分の DeferredRegister から追加できる）。一覧の順序はレジストリ順。
 */
public final class TraitRegistry {

    private TraitRegistry() {
    }

    /** 特性 1 件（ID と宣言）。 */
    public record Entry(ResourceLocation id, TraitSpec spec) {
        /** ID の文字列形（{@code lunex:vitality}）。 */
        public String key() {
            return id.toString();
        }
    }

    private static volatile List<Entry> cache;
    private static volatile Set<Item> validMaterialsCache;

    /** 全特性（レジストリ順）。レジストリの凍結後に作って保持する。 */
    public static List<Entry> all() {
        List<Entry> c = cache;
        if (c == null) {
            List<Entry> out = new ArrayList<>();
            Registry<TraitSpec> reg = ModRegistries.BIO_TRAIT_REGISTRY;
            for (TraitSpec spec : reg) out.add(new Entry(reg.getKey(spec), spec));
            c = List.copyOf(out);
            if (!c.isEmpty()) cache = c; // 登録前（空）の結果は保持しない
        }
        return c;
    }

    @Nullable
    public static TraitSpec get(@Nullable ResourceLocation id) {
        return id == null ? null : ModRegistries.BIO_TRAIT_REGISTRY.get(id);
    }

    public static boolean exists(@Nullable ResourceLocation id) {
        return id != null && ModRegistries.BIO_TRAIT_REGISTRY.containsKey(id);
    }

    public static Set<Item> getAllValidMaterials() {
        Set<Item> c = validMaterialsCache;
        if (c == null) {
            Set<Item> out = new HashSet<>();
            for (Entry e : all()) for (TraitSpec.ItemRequirement req : e.spec().requirements()) out.add(req.item());
            c = Set.copyOf(out);
            if (!out.isEmpty()) validMaterialsCache = c;
        }
        return c;
    }

    /** 素材が揃い、前提特性もすべて解放されているか。デメリット特性は素材不要。 */
    public static boolean isUnlocked(ResourceLocation id, Map<String, Integer> mats) {
        return isUnlocked(id, mats, new HashSet<>());
    }

    private static boolean isUnlocked(ResourceLocation id, Map<String, Integer> mats, Set<ResourceLocation> visiting) {
        TraitSpec def = get(id);
        if (def == null || !visiting.add(id)) return false;
        if (!def.isNegative()) {
            for (TraitSpec.ItemRequirement req : def.requirements()) {
                if (BioMobGenerator.getCount(mats, req.item()) < req.count()) return false;
            }
        }
        for (ResourceLocation pre : def.prerequisites()) {
            if (!isUnlocked(pre, mats, visiting)) return false;
        }
        return true;
    }

    public static BioMobGenerator.MobStatus applyTraitModifiers(Collection<ResourceLocation> traitIds, BioMobGenerator.MobStatus baseStatus) {
        MobStatusBuilder builder = new MobStatusBuilder(baseStatus);
        for (ResourceLocation id : traitIds) {
            TraitSpec def = get(id);
            if (def != null) def.statusModifier().accept(builder);
        }
        return builder.build();
    }

    public static int getBaseMaxTraits(Map<String, Integer> materialCounts) {
        int base = 2;
        int bonus = (BioMobGenerator.getCount(materialCounts, Items.BOOK) / 64) +
                (BioMobGenerator.getCount(materialCounts, Items.GOLD_INGOT) / 32) +
                BioMobGenerator.getCount(materialCounts, Items.NETHER_STAR);
        return base + bonus;
    }

    /** 選べる特性ポイントの上限（デメリット特性 1 つにつき +1）。 */
    public static int getMaxPoints(Map<String, Integer> materialCounts, Collection<ResourceLocation> selectedTraits) {
        int max = getBaseMaxTraits(materialCounts);
        int negativeBonus = 0;
        for (ResourceLocation id : selectedTraits) {
            TraitSpec def = get(id);
            if (def != null && def.isNegative()) negativeBonus += 1;
        }
        return Math.min(max + negativeBonus, all().size());
    }

    /** 消費する特性ポイント（デメリット以外 1 つにつき 1）。 */
    public static int getConsumedPoints(Collection<ResourceLocation> selectedTraits) {
        int cost = 0;
        for (ResourceLocation id : selectedTraits) {
            TraitSpec def = get(id);
            if (def != null && !def.isNegative()) cost += 1;
        }
        return cost;
    }

    public static class MobStatusBuilder {
        private double health;
        private double armor;
        private double speed;
        private double attack;
        private double scale;
        private int inventorySize;
        private double stepHeight;

        private float miningSpeed;
        private double interactRange;
        private double sensingRange;
        private double maxMovementSpeed;
        private float damageTaken;
        private float fallDamage;
        private double knockbackResistance;
        private float stealth;

        public MobStatusBuilder(BioMobGenerator.MobStatus base) {
            this.health = base.maxHealth();
            this.armor = base.armor();
            this.speed = base.speed();
            this.attack = base.attackDamage();
            this.scale = base.scale();
            this.inventorySize = base.inventorySize();
            this.stepHeight = base.stepHeight();

            this.miningSpeed = base.miningSpeed();
            this.interactRange = base.interactRange();
            this.sensingRange = base.sensingRange();
            this.maxMovementSpeed = base.maxMovementSpeed();
            this.damageTaken = base.damageTaken();
            this.fallDamage = base.fallDamage();
            this.knockbackResistance = base.knockbackResistance();
            this.stealth = base.stealth();
        }

        public void addHealth(double amount) { this.health += amount; }
        public void addArmor(double amount) { this.armor += amount; }
        public void addSpeed(double amount) { this.speed += amount; }
        public void addAttack(double amount) { this.attack += amount; }
        public void addInventorySize(int rows) { this.inventorySize += rows * 9; }
        public void addScale(double amount) { this.scale += amount; }
        public void setStepHeight(double stepHeight) { this.stepHeight = stepHeight; }

        public void multiplyHealth(double factor) { this.health *= factor; }
        public void multiplyArmor(double factor) { this.armor *= factor; }
        public void multiplySpeed(double factor) { this.speed *= factor; }
        public void multiplyAttack(double factor) { this.attack *= factor; }
        public void setScale(double scale) { this.scale = scale; }

        // ★追加: 各種特殊ステータス操作メソッド
        public void addMiningSpeed(float amount) { this.miningSpeed += amount; }
        public void multiplyMiningSpeed(float factor) { this.miningSpeed *= factor; }
        public void addInteractRange(double amount) { this.interactRange += amount; }
        public void addSensingRange(double amount) { this.sensingRange += amount; }
        public void setSensingRange(double value) { this.sensingRange = value; }
        public void addMaxMovementSpeed(double amount) { this.maxMovementSpeed += amount; }
        public void addDamageTaken(float amount) { this.damageTaken += amount; }
        public void multiplyDamageTaken(float factor) { this.damageTaken *= factor; }
        public void setFallDamage(float value) { this.fallDamage = value; }
        public void addKnockbackResistance(double amount) { this.knockbackResistance += amount; }
        public void setStealth(float value) { this.stealth = value; }

        public BioMobGenerator.MobStatus build() {
            return new BioMobGenerator.MobStatus(
                    Math.clamp(health, 1.0D, 300.0D),
                    Math.clamp(armor, 0.0D, 30.0D),
                    Math.clamp(speed, 0.05D, 1.5D),
                    Math.clamp(attack, 0.0D, 50.0D),
                    Math.clamp(scale, 0.1D, 5.0D),
                    Math.clamp(inventorySize, 0, 54),
                    Math.clamp(stepHeight, 0.6D, 3.0D),
                    Math.clamp(miningSpeed, 0.1f, 10.0f),
                    Math.clamp(interactRange, 1.0D, 10.0D),
                    Math.clamp(sensingRange, 2.0D, 64.0D),
                    Math.clamp(maxMovementSpeed, 0.1D, 3.0D),
                    Math.clamp(damageTaken, 0.1f, 5.0f),
                    Math.clamp(fallDamage, 0.0f, 2.0f),
                    Math.clamp(knockbackResistance, 0.0D, 1.0D),
                    Math.clamp(stealth, 0.0f, 2.0f)
            );
        }
    }
}
