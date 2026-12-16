package com.nishiyu.lunex.bio.entity.traits;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.MobInteractHandler;
import com.nishiyu.lunex.bio.entity.traits.TraitSpec.HurtBy;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.Holder;

import java.util.List;

/**
 * 特性の効果の実装（{@link ModTraits} の宣言からフックとして参照する）。
 * 旧 {@code MobTraitManager} のフラグ分岐・{@code CustomBioMobEntity} / {@code MobInteractHandler} の特性分岐を移したもの（挙動は同じ）。
 */
public final class TraitEffects {

    private TraitEffects() {
    }

    /** 範囲効果 1 回で作用させる対象の上限（PB-4）。 */
    public static final int MAX_AREA_TARGETS = 8;

    // ==========================================
    // tick（範囲効果はモブごとの位相に加え、効果ごとに周期内の位相をずらして同じ tick に重ねない。PB-4）
    // ==========================================

    private static boolean inSunlight(CustomBioMobEntity mob) {
        return mob.level().isDay() && !mob.level().isRaining() && mob.level().canSeeSky(mob.blockPosition());
    }

    static void photosensitive(CustomBioMobEntity mob, int t) {
        if (t % 20 == 5 && inSunlight(mob)) mob.igniteForSeconds(8.0F);
    }

    /** 炎・虚無の核、エンダーの血: 水に触れると傷つく（複数持っても 1 回。同じフックは 1 度だけ配送される）。 */
    static final TraitSpec.TickHook WATER_WEAKNESS = (mob, t) -> {
        if (t % 20 == 0 && mob.isInWaterRainOrBubble()) mob.hurt(mob.damageSources().drown(), 1.0F);
    };

    static void absorbent(CustomBioMobEntity mob, int t) {
        if (t % 40 == 0 && mob.isInWaterRainOrBubble()) mob.heal(1.0F);
    }

    static void amphibious(CustomBioMobEntity mob, int t) {
        mob.setAirSupply(mob.getMaxAirSupply());
    }

    static void regeneration(CustomBioMobEntity mob, int t) {
        if (t % 100 == 0) mob.heal(1.0F);
    }

    /** 20 tick ごとに自分へ効果を掛け続ける。 */
    static TraitSpec.TickHook selfEffect(Holder<MobEffect> effect, int duration) {
        return (mob, t) -> {
            if (t % 20 == 0) mob.addEffect(new MobEffectInstance(effect, duration, 0, false, false));
        };
    }

    /** 発光が次の周期（20 tick）までに切れる対象だけ掛け直す（付け直しの重複を避けつつ点滅させない）。 */
    private static boolean needsGlowRefresh(LivingEntity e) {
        MobEffectInstance glow = e.getEffect(MobEffects.GLOWING);
        return glow == null || glow.getDuration() <= 25;
    }

    static void echolocation(CustomBioMobEntity mob, int t) {
        if (t % 20 != 10) return;
        mob.level().getEntitiesOfClass(LivingEntity.class, mob.getBoundingBox().inflate(16.0D), e -> e != mob && needsGlowRefresh(e))
                .stream().limit(MAX_AREA_TARGETS)
                .forEach(e -> e.addEffect(new MobEffectInstance(MobEffects.GLOWING, 40, 0, false, false)));
    }

    static void fragrance(CustomBioMobEntity mob, int t) {
        if (t % 40 != 15) return;
        if (mob.level() instanceof ServerLevel sl) {
            sl.sendParticles(net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER, mob.getX(), mob.getY() + 1.0, mob.getZ(), 3, 0.5, 0.5, 0.5, 0);
        }
        mob.level().getEntitiesOfClass(net.minecraft.world.entity.animal.Bee.class, mob.getBoundingBox().inflate(16.0D),
                        bee -> bee.getTarget() == null && bee.getNavigation().isDone())
                .stream().limit(MAX_AREA_TARGETS)
                .forEach(bee -> bee.getNavigation().moveTo(mob, 1.0D));
    }

    static void luminousLure(CustomBioMobEntity mob, int t) {
        if (t % 40 != 25) return;
        mob.level().getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, mob.getBoundingBox().inflate(16.0D),
                        animal -> animal.getTarget() == null && animal.getNavigation().isDone())
                .stream().limit(MAX_AREA_TARGETS)
                .forEach(animal -> animal.getNavigation().moveTo(mob, 1.0D));
    }

    static void noisy(CustomBioMobEntity mob, int t) {
        if (t % 40 != 35) return;
        mob.level().getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class, mob.getBoundingBox().inflate(16.0D),
                        monster -> monster.getTarget() == null)
                .stream().limit(MAX_AREA_TARGETS)
                .forEach(monster -> monster.setTarget(mob));
    }

    static void magnetic(CustomBioMobEntity mob, int t) {
        if (t % 4 != 0) return;
        List<ItemEntity> items = mob.level().getEntitiesOfClass(ItemEntity.class, mob.getBoundingBox().inflate(4.0D));
        for (ItemEntity item : items) {
            Vec3 vec3 = new Vec3(mob.getX() - item.getX(), mob.getY() + (double) mob.getEyeHeight() / 2.0D - item.getY(), mob.getZ() - item.getZ());
            if (vec3.lengthSqr() < 16.0D) {
                item.setDeltaMovement(item.getDeltaMovement().add(vec3.normalize().scale(0.08D)));
            }
        }
    }

    static void photosynthesis(CustomBioMobEntity mob, int t) {
        if (t % 600 == 0 && inSunlight(mob) && mob.getRandom().nextBoolean()) mob.spawnAtLocation(Items.WHEAT_SEEDS);
    }

    static void buoyant(CustomBioMobEntity mob, int t) {
        if (!mob.isInWater()) return;
        Vec3 vec3 = mob.getDeltaMovement();
        if (vec3.y < 0.1D) mob.setDeltaMovement(vec3.x, 0.1D, vec3.z);
    }

    // ==========================================
    // 被ダメージ・被弾後・攻撃・死亡・落下・移動
    // ==========================================

    static TraitSpec.IncomingDamageHook immuneTo(TagKey<DamageType> tag) {
        return (mob, dmg) -> {
            if (dmg.source().is(tag)) dmg.cancel();
        };
    }

    static TraitSpec.IncomingDamageHook weakTo(TagKey<DamageType> tag, float factor) {
        return (mob, dmg) -> {
            if (dmg.source().is(tag)) dmg.multiply(factor);
        };
    }

    /** 攻撃者へ効果を返す（ダメージが通り、攻撃者が生物のとき）。 */
    static TraitSpec.HurtByHook retaliate(java.util.function.BiConsumer<CustomBioMobEntity, LivingEntity> effect) {
        return (mob, ctx) -> {
            LivingEntity attacker = ctx.livingAttacker();
            if (attacker != null) effect.accept(mob, attacker);
        };
    }

    static void venomRetaliation(CustomBioMobEntity mob, LivingEntity attacker) {
        attacker.hurt(mob.damageSources().thorns(mob), 2.0F);
        attacker.addEffect(new MobEffectInstance(MobEffects.POISON, 60, 0));
    }

    /** 棘の皮膚（毒の核がある場合は毒の核の反撃が優先される）。 */
    static void thornsRetaliation(CustomBioMobEntity mob, LivingEntity attacker) {
        if (!mob.hasTrait(ModTraits.VENOM_CORE.getId())) attacker.hurt(mob.damageSources().thorns(mob), 2.0F);
    }

    static void electricRetaliation(CustomBioMobEntity mob, LivingEntity attacker) {
        List<LivingEntity> nearby = mob.level().getEntitiesOfClass(LivingEntity.class, mob.getBoundingBox().inflate(3.0D), e -> e != mob && e != attacker);
        attacker.hurt(mob.damageSources().lightningBolt(), 2.0F);
        for (LivingEntity e : nearby) e.hurt(mob.damageSources().lightningBolt(), 1.0F);
    }

    /** 虚無の核・瞬間移動: 被弾時にテレポートを要求する（複数持っても判定は 1 回）。 */
    static final TraitSpec.HurtByHook TELEPORT_ON_HIT = (mob, ctx) -> {
        if (ctx.source().getEntity() != null) ctx.requestTeleport();
    };

    /** テレポート要求の実行（被弾後のフックをすべて回した後に 1 度だけ）。 */
    public static void teleportIfRequested(CustomBioMobEntity mob, HurtBy ctx) {
        if (!ctx.teleportRequested() || mob.level().isClientSide) return;
        var random = mob.getRandom();
        if (random.nextFloat() < 0.25f) {
            mob.randomTeleport(mob.getX() + (random.nextDouble() - 0.5) * 16, mob.getY() + (random.nextDouble() - 0.5) * 8, mob.getZ() + (random.nextDouble() - 0.5) * 16, true);
        }
    }

    static void lightCoreSmite(CustomBioMobEntity mob, Entity target) {
        if (target instanceof LivingEntity le && le.isInvertedHealAndHarm()) le.hurt(mob.damageSources().magic(), 4.0F);
    }

    static void explodeOnDeath(CustomBioMobEntity mob, net.minecraft.world.damagesource.DamageSource cause) {
        if (!mob.level().isClientSide) mob.level().explode(mob, mob.getX(), mob.getY(), mob.getZ(), 3.0F, Level.ExplosionInteraction.MOB);
    }

    static boolean bounce(CustomBioMobEntity mob, float fallDistance) {
        if (fallDistance <= 2.0F) return false;
        mob.playSound(SoundEvents.SLIME_SQUISH, 1.0F, 1.0F);
        Vec3 vec3 = mob.getDeltaMovement();
        mob.setDeltaMovement(vec3.x, fallDistance * 0.2F, vec3.z);
        return true;
    }

    static Vec3 wallClimb(CustomBioMobEntity mob, Vec3 travel) {
        return mob.horizontalCollision ? new Vec3(travel.x, 0.2D, travel.z) : travel;
    }

    // ==========================================
    // 右クリック（優先度: 乗騎 100 → 商人 200 → 装備 300 → 搾乳 400 → 毛刈り 500 → 荷運び 600）
    // ==========================================

    private static InteractionResult success(CustomBioMobEntity mob) {
        return InteractionResult.sidedSuccess(mob.level().isClientSide);
    }

    static InteractionResult mount(CustomBioMobEntity mob, Player player, InteractionHand hand, ItemStack stack) {
        if (stack.is(Items.SADDLE) && !mob.isSaddled) {
            if (!mob.level().isClientSide) {
                mob.isSaddled = true;
                mob.playSound(SoundEvents.HORSE_SADDLE, 1.0F, 1.0F);
                if (!player.isCreative()) stack.shrink(1);
            }
            return success(mob);
        } else if (mob.isSaddled && stack.isEmpty() && !player.isShiftKeyDown()) {
            if (!mob.level().isClientSide) player.startRiding(mob);
            return success(mob);
        }
        return InteractionResult.PASS;
    }

    static InteractionResult merchant(CustomBioMobEntity mob, Player player, InteractionHand hand, ItemStack stack) {
        if (stack.isEmpty() && !player.isShiftKeyDown() && mob.getTradingPlayer() == null && hand == InteractionHand.MAIN_HAND) {
            if (!mob.level().isClientSide) {
                mob.setTradingPlayer(player);
                mob.openTradingScreen(player, mob.getDisplayName(), 1);
            }
            return success(mob);
        }
        return InteractionResult.PASS;
    }

    static InteractionResult equipable(CustomBioMobEntity mob, Player player, InteractionHand hand, ItemStack stack) {
        if (player.isShiftKeyDown() && stack.isEmpty() && hand == InteractionHand.MAIN_HAND) {
            boolean removedAny = false;
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                if (slot.isArmor() && !mob.getItemBySlot(slot).isEmpty()) {
                    removedAny = true;
                    if (mob.level().isClientSide) break;
                    mob.spawnAtLocation(mob.getItemBySlot(slot));
                    mob.setItemSlot(slot, ItemStack.EMPTY);
                }
            }
            if (removedAny) return success(mob);
        }
        if (!stack.isEmpty() && stack.getItem() instanceof net.minecraft.world.item.Equipable equipable) {
            EquipmentSlot slot = equipable.getEquipmentSlot();
            if (slot.isArmor()) {
                if (!mob.level().isClientSide) {
                    ItemStack currentArmor = mob.getItemBySlot(slot);
                    mob.setItemSlot(slot, stack.copyWithCount(1));
                    mob.setDropChance(slot, 1.0F);
                    if (!player.isCreative()) stack.shrink(1);
                    if (!currentArmor.isEmpty()) mob.spawnAtLocation(currentArmor);
                }
                return success(mob);
            }
        }
        return InteractionResult.PASS;
    }

    static InteractionResult milkable(CustomBioMobEntity mob, Player player, InteractionHand hand, ItemStack stack) {
        if (!stack.is(Items.BUCKET)) return InteractionResult.PASS;
        if (!mob.level().isClientSide) {
            player.playSound(SoundEvents.COW_MILK, 1.0F, 1.0F);
            player.setItemInHand(hand, ItemUtils.createFilledResult(stack, player, Items.MILK_BUCKET.getDefaultInstance()));
        }
        return success(mob);
    }

    static InteractionResult shearable(CustomBioMobEntity mob, Player player, InteractionHand hand, ItemStack stack) {
        if (!stack.is(Items.SHEARS) || mob.shearCooldown != 0) return InteractionResult.PASS;
        if (!mob.level().isClientSide) {
            player.playSound(SoundEvents.SHEEP_SHEAR, 1.0F, 1.0F);
            mob.spawnAtLocation(Items.WHITE_WOOL, 1);
            stack.hurtAndBreak(1, player, LivingEntity.getSlotForHand(hand));
            mob.shearCooldown = 6000;
        }
        return success(mob);
    }

    /** 荷運び: スニーク右クリックでインベントリを開く。 */
    static InteractionResult packMule(CustomBioMobEntity mob, Player player, InteractionHand hand, ItemStack stack) {
        if (mob.inventorySize > 0 && player.isShiftKeyDown() && hand == InteractionHand.MAIN_HAND) {
            if (!mob.level().isClientSide) MobInteractHandler.openInventory(mob, player);
            return success(mob);
        }
        return InteractionResult.PASS;
    }
}
