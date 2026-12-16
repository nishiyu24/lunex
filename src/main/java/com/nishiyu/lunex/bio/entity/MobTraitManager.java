package com.nishiyu.lunex.bio.entity;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.traits.TraitEffects;
import com.nishiyu.lunex.bio.entity.traits.TraitRegistry;
import com.nishiyu.lunex.bio.entity.traits.TraitSpec;
import com.nishiyu.lunex.bio.entity.traits.TraitSpec.Hooked;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * モブが持つ特性の効果を配送する（COMPILATION_SPEC §10.5 PX-3）。
 * <p>
 * 特性の効果は {@link TraitSpec} のフックとして宣言に同居している。ここは、有効な特性のフックをフック種別ごとに
 * 前計算した一覧（優先度順・同じフックは 1 度だけ）へ配送するだけの役を持つ。効果を持たない特性は一覧に載らない。
 */
public class MobTraitManager {
    private final CustomBioMobEntity mob;

    /** 未登録の特性 ID の警告は 1 ID 1 回（決定 LH: 黙って捨てない）。 */
    private static final Set<ResourceLocation> WARNED_UNKNOWN = ConcurrentHashMap.newKeySet();

    private List<TraitSpec.TickHook> tickHooks = List.of();
    private List<TraitSpec.IncomingDamageHook> incomingDamageHooks = List.of();
    private List<TraitSpec.HurtByHook> hurtByHooks = List.of();
    private List<TraitSpec.AttackHook> attackHooks = List.of();
    private List<TraitSpec.DeathHook> deathHooks = List.of();
    private List<TraitSpec.FallHook> fallHooks = List.of();
    private List<TraitSpec.TravelHook> travelHooks = List.of();
    private List<TraitSpec.InteractHook> interactHooks = List.of();
    private boolean seesThroughWalls;

    // 変動ステータス
    private float miningSpeedMultiplier = 0.5f;
    private double interactRange = 2.0;
    private double sensingRangeMax = 12.0;
    private double maxMovementSpeed = 1.0;
    private float damageTakenMultiplier = 1.5f;
    private float fallDamageMultiplier = 1.0f;
    private double knockbackResistance = 0.0;
    private float stealthMultiplier = 1.0f;

    public MobTraitManager(CustomBioMobEntity mob) {
        this.mob = mob;
    }

    /** 特性の集合からフック一覧を作り直す（生成・読み込み・同期のたびに呼ぶ）。 */
    public void updateTraits(Collection<ResourceLocation> traitIds) {
        List<TraitSpec> specs = new ArrayList<>();
        for (ResourceLocation id : traitIds) {
            TraitSpec spec = TraitRegistry.get(id);
            if (spec == null) {
                if (WARNED_UNKNOWN.add(id)) Lunex.LOGGER.warn("[BioMob] 未登録の特性 '{}' を無視します", id);
                continue;
            }
            if (spec.hasEffects()) specs.add(spec);
        }
        // 登録順（＝ BioPrinter の一覧順）に並べ、フック種別ごとに優先度順の一覧を作る
        specs.sort(Comparator.comparingInt(MobTraitManager::registryIndex));
        this.tickHooks = collect(specs, TraitSpec::tickHooks);
        this.incomingDamageHooks = collect(specs, TraitSpec::incomingDamageHooks);
        this.hurtByHooks = collect(specs, TraitSpec::hurtByHooks);
        this.attackHooks = collect(specs, TraitSpec::attackHooks);
        this.deathHooks = collect(specs, TraitSpec::deathHooks);
        this.fallHooks = collect(specs, TraitSpec::fallHooks);
        this.travelHooks = collect(specs, TraitSpec::travelHooks);
        this.interactHooks = collect(specs, TraitSpec::interactHooks);
        this.seesThroughWalls = specs.stream().anyMatch(TraitSpec::seesThroughWalls);
    }

    private static int registryIndex(TraitSpec spec) {
        return com.nishiyu.lunex.common.registry.ModRegistries.BIO_TRAIT_REGISTRY.getId(spec);
    }

    /** 優先度順（同順は特性の登録順）に並べ、同じフックの重複（複数の特性が共有する効果）を 1 つにまとめる。 */
    private static <H> List<H> collect(List<TraitSpec> specs, Function<TraitSpec, List<Hooked<H>>> getter) {
        List<Hooked<H>> all = new ArrayList<>();
        for (TraitSpec s : specs) all.addAll(getter.apply(s));
        all.sort(Comparator.comparingInt(Hooked::priority)); // 安定ソート
        Set<H> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<H> out = new ArrayList<>();
        for (Hooked<H> h : all) if (seen.add(h.hook())) out.add(h.hook());
        return List.copyOf(out);
    }

    // ★追加: ビルド済みのステータスを適用する
    public void applyStatus(BioMobGenerator.MobStatus status) {
        this.miningSpeedMultiplier = status.miningSpeed();
        this.interactRange = status.interactRange();
        this.sensingRangeMax = status.sensingRange();
        this.maxMovementSpeed = status.maxMovementSpeed();
        this.damageTakenMultiplier = status.damageTaken();
        this.fallDamageMultiplier = status.fallDamage();
        this.knockbackResistance = status.knockbackResistance();
        this.stealthMultiplier = status.stealth();
    }

    // Getters
    public float getMiningSpeedMultiplier() { return this.miningSpeedMultiplier; }
    public double getInteractRange() { return this.interactRange; }
    public double getSensingRangeMax() { return this.sensingRangeMax; }
    public double getMaxMovementSpeed() { return this.maxMovementSpeed; }
    public float getDamageTakenMultiplier() { return this.damageTakenMultiplier; }
    public float getFallDamageMultiplier() { return this.fallDamageMultiplier; }
    public double getKnockbackResistance() { return this.knockbackResistance; }
    public float getStealthMultiplier() { return this.stealthMultiplier; }

    /** 障害物越しに対象を感知できるか（反響定位など）。 */
    public boolean seesThroughWalls() { return this.seesThroughWalls; }

    /** 毎 tick のフックの数（テスト・診断用。効果を持たない特性は載らない）。 */
    public int tickHookCount() { return this.tickHooks.size(); }

    // ==========================================
    // 配送
    // ==========================================

    public void tick(int staggeredTick) {
        for (TraitSpec.TickHook h : tickHooks) h.onTick(mob, staggeredTick);
    }

    /** 被ダメージの補正。受けないなら null。 */
    @Nullable
    public Float applyIncomingDamage(DamageSource source, float amount) {
        TraitSpec.IncomingDamage dmg = new TraitSpec.IncomingDamage(source, amount);
        for (TraitSpec.IncomingDamageHook h : incomingDamageHooks) {
            h.onIncomingDamage(mob, dmg);
            if (dmg.cancelled()) return null;
        }
        return dmg.amount();
    }

    public void afterHurt(DamageSource source, boolean wasHurt) {
        if (hurtByHooks.isEmpty()) return;
        TraitSpec.HurtBy ctx = new TraitSpec.HurtBy(source, wasHurt);
        for (TraitSpec.HurtByHook h : hurtByHooks) h.onHurtBy(mob, ctx);
        TraitEffects.teleportIfRequested(mob, ctx);
    }

    public void onAttack(Entity target) {
        for (TraitSpec.AttackHook h : attackHooks) h.onAttack(mob, target);
    }

    public void onDeath(DamageSource cause) {
        for (TraitSpec.DeathHook h : deathHooks) h.onDeath(mob, cause);
    }

    /** true なら落下ダメージを受けない。 */
    public boolean onFall(float fallDistance) {
        for (TraitSpec.FallHook h : fallHooks) if (h.onFall(mob, fallDistance)) return true;
        return false;
    }

    public Vec3 onTravel(Vec3 travelVector) {
        Vec3 v = travelVector;
        for (TraitSpec.TravelHook h : travelHooks) v = h.onTravel(mob, v);
        return v;
    }

    public InteractionResult onInteract(Player player, InteractionHand hand, ItemStack stack) {
        for (TraitSpec.InteractHook h : interactHooks) {
            InteractionResult r = h.onInteract(mob, player, hand, stack);
            if (r != InteractionResult.PASS) return r;
        }
        return InteractionResult.PASS;
    }
}
