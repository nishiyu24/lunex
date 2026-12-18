package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.registries.DeferredHolder;

import static com.nishiyu.lunex.common.registry.ModRegistries.SKILLS;

/**
 * Lunex 本体の技（レジストリ {@code lunex:skill}。COMPILATION_SPEC §10.5 PE-3）。見本の 3 種。
 */
public final class ModSkills {

    private ModSkills() {
    }

    static void bootstrap() {
    }

    /** 叩きつけ: 1 秒溜め、周囲 3 ブロックの攻撃してよい相手に 6 の被害と打ち上げ、1 秒の硬直。 */
    public static final DeferredHolder<SkillSpec, SkillSpec> SLAM = SkillSpec.register(SKILLS, "slam", () -> SkillSpec.builder()
            .timing(20, 0, 20)
            .target(3.0)
            .describe("1 秒溜めてから地面を叩き、周囲 3 ブロックの攻撃してよい相手に 6 の被害を与えて打ち上げる。1 秒硬直する",
                    "Winds up for 1 s, then slams the ground: 6 damage and knock-up to attackable entities within 3 blocks. 1 s recovery")
            .effect(use -> {
                CustomBioMobEntity mob = use.mob;
                if (mob == null) return true;
                boolean hit = false;
                for (LivingEntity e : mob.level().getEntitiesOfClass(LivingEntity.class, mob.getBoundingBox().inflate(3.0),
                        e -> BtSensing.attackable(mob, e) && !(e instanceof CustomBioMobEntity) && mob.distanceToSqr(e) <= 9.0)) {
                    hit |= e.hurt(mob.damageSources().mobAttack(mob), 6.0F);
                    e.push(0, 0.5, 0);
                }
                if (mob.level() instanceof ServerLevel level) {
                    level.sendParticles(ParticleTypes.EXPLOSION, mob.getX(), mob.getY(), mob.getZ(), 1, 0, 0, 0, 0);
                }
                return true;
            })
            .build());

    /** 突進: 0.5 秒溜め、相手の方へ跳ぶ。0.5 秒の間、触れたら 5 の被害（1 回）。0.5 秒の硬直。 */
    public static final DeferredHolder<SkillSpec, SkillSpec> DASH = SkillSpec.register(SKILLS, "dash", () -> SkillSpec.builder()
            .timing(10, 10, 10)
            .target(8.0)
            .describe("0.5 秒溜めてから相手の方へ突進し、0.5 秒の間に触れたら 5 の被害を与える（1 回）。0.5 秒硬直する",
                    "Winds up for 0.5 s, then dashes at the target; touching it within 0.5 s deals 5 damage (once). 0.5 s recovery")
            .effect(new SkillSpec.Effect() {
                @Override
                public boolean activate(SkillSpec.Use use) {
                    CustomBioMobEntity mob = use.mob;
                    if (mob == null || use.target == null) return true;
                    Vec3 d = use.target.position().subtract(mob.position());
                    Vec3 flat = new Vec3(d.x, 0, d.z);
                    if (flat.lengthSqr() < 1.0E-4) return true;
                    Vec3 v = flat.normalize().scale(1.2);
                    mob.setDeltaMovement(v.x, 0.25, v.z);
                    mob.hasImpulse = true;
                    return true;
                }

                @Override
                public void during(SkillSpec.Use use, int tick) {
                    CustomBioMobEntity mob = use.mob;
                    if (mob == null || use.target == null || use.hit) return;
                    if (mob.getBoundingBox().inflate(0.5).intersects(use.target.getBoundingBox())) {
                        use.target.hurt(mob.damageSources().mobAttack(mob), 5.0F);
                        use.hit = true;
                    }
                }
            })
            .build());

    /** 回復: 1.5 秒溜め、最大体力の 25% を回復する。0.5 秒の硬直。 */
    public static final DeferredHolder<SkillSpec, SkillSpec> HEAL = SkillSpec.register(SKILLS, "heal", () -> SkillSpec.builder()
            .timing(30, 0, 10)
            .describe("1.5 秒溜めてから最大体力の 25% を回復する。0.5 秒硬直する", "Winds up for 1.5 s, then heals 25% of max health. 0.5 s recovery")
            .effect(use -> {
                CustomBioMobEntity mob = use.mob;
                if (mob == null) return true;
                mob.heal(mob.getMaxHealth() * 0.25F);
                if (mob.level() instanceof ServerLevel level) {
                    level.sendParticles(ParticleTypes.HEART, mob.getX(), mob.getY() + mob.getBbHeight(), mob.getZ(), 5, 0.4, 0.3, 0.4, 0);
                }
                return true;
            })
            .build());
}
