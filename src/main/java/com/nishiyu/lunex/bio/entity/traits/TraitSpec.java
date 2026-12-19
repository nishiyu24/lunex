package com.nishiyu.lunex.bio.entity.traits;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 特性の宣言（レジストリ {@code lunex:bio_trait}。COMPILATION_SPEC §10.5 PX・決定 LJ / LL）。
 * <p>
 * 分類・前提特性・必要素材・ステータス補正・説明（ja/en）と、効果を表す <b>フック</b>を 1 つの宣言に同居させる。
 * {@link com.nishiyu.lunex.bio.entity.MobTraitManager} は、モブが持つ特性のフックをフック種別ごとに前計算した一覧へ配送するだけの役を持つ。
 * 宣言は純データ（ID 参照・素材・補正）＋フック参照の形にしておき、将来の Codec 化（データパック定義）に備える。
 * <p>
 * ID はレジストリの ResourceLocation（{@code lunex:vitality}）。翻訳キーは {@code trait.<名前空間>.<パス>.name / .desc}。
 */
public final class TraitSpec {

    public enum Category {
        BASE_ENHANCEMENT("Base Enhancement"),
        COMBAT_ABILITY("Combat Ability"),
        ELEMENTAL_CORE("Elemental Core"),
        MORPHOLOGY("Morphology"),
        ENVIRONMENTAL("Environmental"),
        UTILITY("Utility"),
        WEAKNESS_STAT("Stat Weakness"),
        WEAKNESS_TRAIT("Trait Weakness");

        private final String displayName;

        Category(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }
    }

    /** 解放に必要な素材と数。 */
    public record ItemRequirement(Supplier<? extends ItemLike> itemSupplier, int count) {
        public Item item() {
            return itemSupplier.get().asItem();
        }
    }

    // ==========================================
    // フック
    // ==========================================

    /** 毎 tick（サーバー）。{@code staggeredTick} はモブごとに位相をずらした tick 数（範囲効果を同じ tick に重ねない）。 */
    @FunctionalInterface
    public interface TickHook {
        void onTick(CustomBioMobEntity mob, int staggeredTick);
    }

    /** 被ダメージの計算（{@code hurt} の前）。倍率を掛ける・無効化する。 */
    @FunctionalInterface
    public interface IncomingDamageHook {
        void onIncomingDamage(CustomBioMobEntity mob, IncomingDamage damage);
    }

    /** 被弾の後（{@code hurt} の後）。攻撃者への反撃・テレポート要求。 */
    @FunctionalInterface
    public interface HurtByHook {
        void onHurtBy(CustomBioMobEntity mob, HurtBy context);
    }

    /** 近接攻撃が当たった後。 */
    @FunctionalInterface
    public interface AttackHook {
        void onAttack(CustomBioMobEntity mob, Entity target);
    }

    /** 死亡時（サーバー）。 */
    @FunctionalInterface
    public interface DeathHook {
        void onDeath(CustomBioMobEntity mob, DamageSource cause);
    }

    /** 落下ダメージの前。true を返すと落下ダメージを受けない。 */
    @FunctionalInterface
    public interface FallHook {
        boolean onFall(CustomBioMobEntity mob, float fallDistance);
    }

    /** 移動入力の補正（乗られていないとき）。 */
    @FunctionalInterface
    public interface TravelHook {
        Vec3 onTravel(CustomBioMobEntity mob, Vec3 travelVector);
    }

    /** 右クリック（両サイドで呼ばれる）。PASS 以外を返すと以降の処理を止める。 */
    @FunctionalInterface
    public interface InteractHook {
        InteractionResult onInteract(CustomBioMobEntity mob, Player player, InteractionHand hand, ItemStack stack);
    }

    /** 被ダメージの計算中の値。 */
    public static final class IncomingDamage {
        private final DamageSource source;
        private float amount;
        private boolean cancelled;

        public IncomingDamage(DamageSource source, float amount) {
            this.source = source;
            this.amount = amount;
        }

        public DamageSource source() {
            return source;
        }

        public float amount() {
            return amount;
        }

        public void multiply(float factor) {
            this.amount *= factor;
        }

        /** このダメージを受けない。 */
        public void cancel() {
            this.cancelled = true;
        }

        public boolean cancelled() {
            return cancelled;
        }
    }

    /** 被弾後の文脈。テレポートは複数の特性が要求しても 1 度だけ判定する。 */
    public static final class HurtBy {
        private final DamageSource source;
        private final boolean wasHurt;
        private boolean teleportRequested;

        public HurtBy(DamageSource source, boolean wasHurt) {
            this.source = source;
            this.wasHurt = wasHurt;
        }

        public DamageSource source() {
            return source;
        }

        public boolean wasHurt() {
            return wasHurt;
        }

        /** ダメージが通り、攻撃者が生物なら攻撃者。それ以外は null。 */
        @Nullable
        public LivingEntity livingAttacker() {
            return wasHurt && source.getEntity() instanceof LivingEntity le ? le : null;
        }

        public void requestTeleport() {
            this.teleportRequested = true;
        }

        public boolean teleportRequested() {
            return teleportRequested;
        }
    }

    /** 優先度つきのフック（小さい順。同順は特性の登録順）。 */
    public record Hooked<H>(H hook, int priority) {
    }

    /** 優先度を指定しないフックの既定値。 */
    public static final int DEFAULT_PRIORITY = 1000;

    private final Category category;
    private final List<ResourceLocation> prerequisites;
    private final List<ItemRequirement> requirements;
    private final Consumer<TraitRegistry.MobStatusBuilder> statusModifier;
    private final String nameEn, nameJa, descEn, descJa;
    private final List<Hooked<TickHook>> tick;
    private final List<Hooked<IncomingDamageHook>> incomingDamage;
    private final List<Hooked<HurtByHook>> hurtBy;
    private final List<Hooked<AttackHook>> attack;
    private final List<Hooked<DeathHook>> death;
    private final List<Hooked<FallHook>> fall;
    private final List<Hooked<TravelHook>> travel;
    private final List<Hooked<InteractHook>> interact;
    private final boolean seesThroughWalls;

    private TraitSpec(Builder b) {
        this.category = b.category;
        this.prerequisites = List.copyOf(b.prerequisites);
        this.requirements = List.copyOf(b.requirements);
        this.statusModifier = b.statusModifier;
        this.nameEn = Objects.requireNonNull(b.nameEn, "name");
        this.nameJa = Objects.requireNonNull(b.nameJa, "name");
        this.descEn = Objects.requireNonNull(b.descEn, "describe");
        this.descJa = Objects.requireNonNull(b.descJa, "describe");
        this.tick = List.copyOf(b.tick);
        this.incomingDamage = List.copyOf(b.incomingDamage);
        this.hurtBy = List.copyOf(b.hurtBy);
        this.attack = List.copyOf(b.attack);
        this.death = List.copyOf(b.death);
        this.fall = List.copyOf(b.fall);
        this.travel = List.copyOf(b.travel);
        this.interact = List.copyOf(b.interact);
        this.seesThroughWalls = b.seesThroughWalls;
    }

    public Category category() {
        return category;
    }

    /** 前提特性の ID。 */
    public List<ResourceLocation> prerequisites() {
        return prerequisites;
    }

    public List<ItemRequirement> requirements() {
        return requirements;
    }

    public Consumer<TraitRegistry.MobStatusBuilder> statusModifier() {
        return statusModifier;
    }

    public String nameEn() {
        return nameEn;
    }

    public String nameJa() {
        return nameJa;
    }

    public String descEn() {
        return descEn;
    }

    public String descJa() {
        return descJa;
    }

    public List<Hooked<TickHook>> tickHooks() {
        return tick;
    }

    public List<Hooked<IncomingDamageHook>> incomingDamageHooks() {
        return incomingDamage;
    }

    public List<Hooked<HurtByHook>> hurtByHooks() {
        return hurtBy;
    }

    public List<Hooked<AttackHook>> attackHooks() {
        return attack;
    }

    public List<Hooked<DeathHook>> deathHooks() {
        return death;
    }

    public List<Hooked<FallHook>> fallHooks() {
        return fall;
    }

    public List<Hooked<TravelHook>> travelHooks() {
        return travel;
    }

    public List<Hooked<InteractHook>> interactHooks() {
        return interact;
    }

    /** 障害物越しに対象を感知できる（反響定位）。 */
    public boolean seesThroughWalls() {
        return seesThroughWalls;
    }

    /** ステータス弱体化・特性弱体化の分類は「デメリット」（解放素材が不要で、選ぶと特性枠が増える）。 */
    public boolean isNegative() {
        return category == Category.WEAKNESS_STAT || category == Category.WEAKNESS_TRAIT;
    }

    /** 効果（フック・特殊フラグ）を持つか。持たない特性は毎 tick の配送に載らない。 */
    public boolean hasEffects() {
        return !tick.isEmpty() || !incomingDamage.isEmpty() || !hurtBy.isEmpty() || !attack.isEmpty() || !death.isEmpty()
                || !fall.isEmpty() || !travel.isEmpty() || !interact.isEmpty() || seesThroughWalls;
    }

    /** 翻訳キー（{@code trait.lunex.vitality.name}）。 */
    public static String nameKey(ResourceLocation id) {
        return "trait." + id.getNamespace() + "." + id.getPath() + ".name";
    }

    public static String descKey(ResourceLocation id) {
        return "trait." + id.getNamespace() + "." + id.getPath() + ".desc";
    }

    public static Builder builder(Category category) {
        return new Builder(category);
    }

    public static final class Builder {
        private final Category category;
        private final List<ResourceLocation> prerequisites = new ArrayList<>();
        private final List<ItemRequirement> requirements = new ArrayList<>();
        private Consumer<TraitRegistry.MobStatusBuilder> statusModifier = s -> {
        };
        private String nameEn, nameJa, descEn, descJa;
        private final List<Hooked<TickHook>> tick = new ArrayList<>();
        private final List<Hooked<IncomingDamageHook>> incomingDamage = new ArrayList<>();
        private final List<Hooked<HurtByHook>> hurtBy = new ArrayList<>();
        private final List<Hooked<AttackHook>> attack = new ArrayList<>();
        private final List<Hooked<DeathHook>> death = new ArrayList<>();
        private final List<Hooked<FallHook>> fall = new ArrayList<>();
        private final List<Hooked<TravelHook>> travel = new ArrayList<>();
        private final List<Hooked<InteractHook>> interact = new ArrayList<>();
        private boolean seesThroughWalls;

        private Builder(Category category) {
            this.category = Objects.requireNonNull(category);
        }

        public Builder name(String en, String ja) {
            this.nameEn = en;
            this.nameJa = ja;
            return this;
        }

        public Builder describe(String en, String ja) {
            this.descEn = en;
            this.descJa = ja;
            return this;
        }

        /** 前提特性（{@code "vitality"} は {@code lunex:vitality}。他 MOD の特性は {@code "modid:path"}）。 */
        public Builder requires(String... traitIds) {
            for (String id : traitIds) {
                // 宣言の書き方の短縮（名前空間を省けば lunex）。保存データの ID は parseId で名前空間を必ず求める
                ResourceLocation rl = id.indexOf(':') < 0 ? ResourceLocation.tryBuild(com.nishiyu.lunex.Lunex.MODID, id) : ModRegistries.parseId(id);
                prerequisites.add(Objects.requireNonNull(rl, "不正な特性 ID: " + id));
            }
            return this;
        }

        public Builder material(ItemLike item, int count) {
            requirements.add(new ItemRequirement(() -> item, count));
            return this;
        }

        public Builder material(Supplier<? extends ItemLike> item, int count) {
            requirements.add(new ItemRequirement(item, count));
            return this;
        }

        public Builder status(Consumer<TraitRegistry.MobStatusBuilder> modifier) {
            this.statusModifier = Objects.requireNonNull(modifier);
            return this;
        }

        public Builder onTick(TickHook hook) {
            tick.add(new Hooked<>(hook, DEFAULT_PRIORITY));
            return this;
        }

        public Builder onIncomingDamage(IncomingDamageHook hook) {
            incomingDamage.add(new Hooked<>(hook, DEFAULT_PRIORITY));
            return this;
        }

        public Builder onHurtBy(int priority, HurtByHook hook) {
            hurtBy.add(new Hooked<>(hook, priority));
            return this;
        }

        public Builder onAttack(AttackHook hook) {
            attack.add(new Hooked<>(hook, DEFAULT_PRIORITY));
            return this;
        }

        public Builder onDeath(DeathHook hook) {
            death.add(new Hooked<>(hook, DEFAULT_PRIORITY));
            return this;
        }

        public Builder onFall(FallHook hook) {
            fall.add(new Hooked<>(hook, DEFAULT_PRIORITY));
            return this;
        }

        public Builder onTravel(TravelHook hook) {
            travel.add(new Hooked<>(hook, DEFAULT_PRIORITY));
            return this;
        }

        /** 右クリックの処理。{@code priority} の小さい順に試し、最初に PASS 以外を返したものが採られる。 */
        public Builder onInteract(int priority, InteractHook hook) {
            interact.add(new Hooked<>(hook, priority));
            return this;
        }

        public Builder seesThroughWalls() {
            this.seesThroughWalls = true;
            return this;
        }

        public TraitSpec build() {
            return new TraitSpec(this);
        }
    }
}
