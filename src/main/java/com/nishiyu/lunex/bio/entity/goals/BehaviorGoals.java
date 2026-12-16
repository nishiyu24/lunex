package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.target.TargetGoal;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.List;

/**
 * 部品（{@link GoalDefinition}）の組み合わせでは表せない、ビヘイビア専用の Goal（PB-2）。
 * <p>
 * いずれもバニラの攻撃対象（{@code mob.getTarget()}、ビヘイビアが追加する {@code HurtByTargetGoal} 等が設定する）や
 * 状態機械（往復・導火線・待ち時間）を使うため、Java の Goal として実装する。{@link GoalPresets} に Java の Goal プリセットとして宣言する。
 */
public final class BehaviorGoals {

    private BehaviorGoals() {
    }

    /** モブから対象へ矢を放つ（拾えない矢。{@code TargetEntity.ShootArrow} と共用）。 */
    public static void shootArrow(CustomBioMobEntity mob, LivingEntity target) {
        Arrow arrow = new Arrow(EntityType.ARROW, mob.level());
        arrow.setOwner(mob);
        arrow.setPos(mob.getX(), mob.getEyeY() - 0.1D, mob.getZ());
        double d0 = target.getX() - mob.getX(), d1 = target.getY(0.33D) - arrow.getY(), d2 = target.getZ() - mob.getZ();
        arrow.shoot(d0, d1 + Math.sqrt(d0 * d0 + d2 * d2) * 0.2D, d2, 1.6f, 1.0f);
        arrow.setBaseDamage(arrow.getBaseDamage() + mob.getAttributeValue(Attributes.ATTACK_DAMAGE));
        mob.level().addFreshEntity(arrow);
        mob.swing(InteractionHand.MAIN_HAND, true);
    }

    @Nullable
    private static LivingEntity liveTarget(CustomBioMobEntity mob) {
        LivingEntity t = mob.getTarget();
        return t != null && t.isAlive() ? t : null;
    }

    private static boolean staggered(CustomBioMobEntity mob, int interval) {
        return (mob.tickCount + mob.getId()) % interval == 0;
    }

    // ==========================================
    // RangedAttack（archer）
    // ==========================================

    /** 攻撃対象と距離を取り、射線が通れば矢を放つ（スケルトンと同じく矢の所持は不要）。 */
    public static final class RangedAttackGoal extends Goal {
        private static final double RANGE = 12.0;
        private final CustomBioMobEntity mob;
        private final double speed;
        private int cooldown;

        public RangedAttackGoal(CustomBioMobEntity mob, double speed) {
            this.mob = mob;
            this.speed = speed;
            this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            return liveTarget(mob) != null;
        }

        @Override
        public void stop() {
            mob.getNavigation().stop();
            cooldown = 0;
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        @Override
        public void tick() {
            LivingEntity target = liveTarget(mob);
            if (target == null) return;
            mob.getLookControl().setLookAt(target, 30.0F, 30.0F);
            boolean canSee = mob.getSensing().hasLineOfSight(target);
            if (mob.distanceToSqr(target) > RANGE * RANGE || !canSee) {
                if (mob.tickCount % 10 == 0) mob.getNavigation().moveTo(target, mob.getSafeSpeed(speed));
            } else {
                mob.getNavigation().stop();
            }
            if (--cooldown <= 0 && canSee && mob.distanceToSqr(target) <= RANGE * RANGE) {
                shootArrow(mob, target);
                cooldown = 30;
            }
        }
    }

    // ==========================================
    // Kamikaze
    // ==========================================

    /** 攻撃対象へ近づき、1.5 秒の導火線ののち自爆する（クリーパー相当）。 */
    public static final class KamikazeGoal extends Goal {
        static final int FUSE_TICKS = 30;
        private static final double TRIGGER_DISTANCE = 3.0;
        private final CustomBioMobEntity mob;
        private final double speed;
        private int fuse;

        public KamikazeGoal(CustomBioMobEntity mob, double speed) {
            this.mob = mob;
            this.speed = speed;
            this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            return liveTarget(mob) != null;
        }

        @Override
        public void stop() {
            fuse = 0;
            mob.getNavigation().stop();
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        @Override
        public void tick() {
            LivingEntity target = liveTarget(mob);
            if (target == null) return;
            mob.getLookControl().setLookAt(target, 30.0F, 30.0F);
            if (mob.distanceToSqr(target) > TRIGGER_DISTANCE * TRIGGER_DISTANCE) {
                fuse = Math.max(0, fuse - 1);
                if (mob.tickCount % 10 == 0) mob.getNavigation().moveTo(target, mob.getSafeSpeed(speed));
                return;
            }
            mob.getNavigation().stop();
            if (fuse++ == 0) mob.playSound(SoundEvents.CREEPER_PRIMED, 1.0F, 0.5F);
            if (fuse >= FUSE_TICKS) {
                mob.level().explode(mob, mob.getX(), mob.getY(), mob.getZ(), mob.getSafeExplosionPower(3.0F), Level.ExplosionInteraction.MOB);
                mob.kill();
                if (mob.isAlive()) mob.discard();
            }
        }
    }

    // ==========================================
    // PlaceTorch（torch_placing）
    // ==========================================

    /** 足元が暗ければ、インベントリの松明を 1 本消費して足元に設置する。移動は妨げない。 */
    public static final class PlaceTorchGoal extends Goal {
        static final int DARK_LEVEL = 8;
        private final CustomBioMobEntity mob;

        public PlaceTorchGoal(CustomBioMobEntity mob) {
            this.mob = mob;
            this.setFlags(EnumSet.noneOf(Flag.class));
        }

        @Override
        public boolean canUse() {
            if (!staggered(mob, 20) || !mob.onGround() || torchSlot() < 0) return false;
            BlockPos feet = mob.blockPosition();
            Level level = mob.level();
            return level.getBlockState(feet).isAir()
                    && level.getMaxLocalRawBrightness(feet) < DARK_LEVEL
                    && Blocks.TORCH.defaultBlockState().canSurvive(level, feet);
        }

        @Override
        public boolean canContinueToUse() {
            return false;
        }

        @Override
        public void start() {
            if (!(mob.level() instanceof ServerLevel level)) return;
            int slot = torchSlot();
            if (slot < 0) return;
            BlockPos feet = mob.blockPosition();
            BlockSnapshot snapshot = BlockSnapshot.create(level.dimension(), level, feet);
            level.setBlock(feet, Blocks.TORCH.defaultBlockState(), 3);
            if (EventHooks.onBlockPlace(mob, snapshot, Direction.UP)) {
                snapshot.restore();
                return;
            }
            mob.inventory.getItem(slot).shrink(1);
            mob.inventory.setChanged();
            mob.swing(InteractionHand.MAIN_HAND, true);
        }

        private int torchSlot() {
            for (int i = 0; i < mob.inventory.getContainerSize(); i++) {
                if (mob.inventory.getItem(i).is(Items.TORCH)) return i;
            }
            return -1;
        }
    }

    // ==========================================
    // Fisher
    // ==========================================

    /** 近くの水源のほとりで待ち、釣りのルートテーブルから獲物を得る。 */
    public static final class FisherGoal extends Goal {
        static final int SEARCH_RADIUS = 8;
        private static final double CAST_DISTANCE = 4.0;
        private static final int CATCHES_PER_RUN = 3;
        private final CustomBioMobEntity mob;
        private final double speed;
        @Nullable
        private BlockSearch search;
        @Nullable
        private BlockPos water;
        private int waitTicks;
        private int catches;
        private int stuckTicks;

        public FisherGoal(CustomBioMobEntity mob, double speed) {
            this.mob = mob;
            this.speed = speed;
            this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        private static boolean isWaterSource(BlockState s) {
            return s.getFluidState().getType() == Fluids.WATER;
        }

        @Override
        public boolean canUse() {
            if (search == null) {
                if (!staggered(mob, 40)) return false;
                search = BlockSearch.matching(mob.blockPosition(), SEARCH_RADIUS, 3, FisherGoal::isWaterSource);
            }
            if (!search.step(mob.level(), BlockSearch.BLOCKS_PER_STEP)) return false;
            List<BlockPos> found = search.results();
            search = null;
            water = found.isEmpty() ? null : found.get(0);
            return water != null;
        }

        @Override
        public boolean canContinueToUse() {
            return water != null && catches < CATCHES_PER_RUN && stuckTicks < 100
                    && isWaterSource(mob.level().getBlockState(water));
        }

        @Override
        public void start() {
            catches = 0;
            stuckTicks = 0;
            waitTicks = nextWait();
        }

        @Override
        public void stop() {
            water = null;
            mob.getNavigation().stop();
        }

        private int nextWait() {
            return 200 + mob.getRandom().nextInt(400);
        }

        @Override
        public void tick() {
            if (water == null) return;
            Vec3 center = Vec3.atCenterOf(water);
            mob.getLookControl().setLookAt(center.x, center.y, center.z);
            if (mob.distanceToSqr(center) > CAST_DISTANCE * CAST_DISTANCE) {
                stuckTicks++;
                if (mob.tickCount % 10 == 0) mob.getNavigation().moveTo(center.x, center.y, center.z, mob.getSafeSpeed(speed));
                return;
            }
            stuckTicks = 0;
            mob.getNavigation().stop();
            if (--waitTicks > 0) return;
            waitTicks = nextWait();
            catches++;
            if (!(mob.level() instanceof ServerLevel level)) return;
            LootParams params = new LootParams.Builder(level)
                    .withParameter(LootContextParams.ORIGIN, center)
                    .withParameter(LootContextParams.TOOL, new ItemStack(Items.FISHING_ROD))
                    .withParameter(LootContextParams.THIS_ENTITY, mob)
                    .create(LootContextParamSets.FISHING);
            LootTable table = level.getServer().reloadableRegistries().getLootTable(BuiltInLootTables.FISHING);
            for (ItemStack stack : table.getRandomItems(params)) {
                ItemStack rest = mob.inventory.addItem(stack);
                if (!rest.isEmpty()) mob.spawnAtLocation(rest);
            }
            mob.swing(InteractionHand.MAIN_HAND, true);
            mob.playSound(SoundEvents.FISHING_BOBBER_RETRIEVE, 1.0F, 1.0F);
        }
    }

    // ==========================================
    // LoyalTarget（loyal）
    // ==========================================

    /**
     * 最寄りのプレイヤー（16 ブロック以内）を攻撃した相手、またはそのプレイヤーが攻撃した相手を攻撃対象にする
     * （オオカミの OwnerHurtByTarget / OwnerHurtTarget 相当）。
     */
    public static final class LoyalGuardGoal extends TargetGoal {
        private static final double GUARD_RANGE = 16.0;
        private final CustomBioMobEntity bio;
        @Nullable
        private LivingEntity threat;
        private int seenHurtByTimestamp;
        private int seenHurtTimestamp;

        public LoyalGuardGoal(CustomBioMobEntity mob) {
            super(mob, false);
            this.bio = mob;
            this.setFlags(EnumSet.of(Flag.TARGET));
        }

        @Override
        public boolean canUse() {
            if (!staggered(bio, 10)) return false;
            Player player = mob.level().getNearestPlayer(mob, GUARD_RANGE);
            if (player == null || player.isSpectator()) return false;
            LivingEntity attacker = player.getLastHurtByMob();
            if (attacker != null && player.getLastHurtByMobTimestamp() != seenHurtByTimestamp && isValidThreat(attacker)) {
                seenHurtByTimestamp = player.getLastHurtByMobTimestamp();
                threat = attacker;
                return true;
            }
            LivingEntity victim = player.getLastHurtMob();
            if (victim != null && player.getLastHurtMobTimestamp() != seenHurtTimestamp && isValidThreat(victim)) {
                seenHurtTimestamp = player.getLastHurtMobTimestamp();
                threat = victim;
                return true;
            }
            return false;
        }

        private boolean isValidThreat(LivingEntity e) {
            return e != mob && !(e instanceof Player) && canAttack(e, TargetingConditions.DEFAULT);
        }

        @Override
        public void start() {
            mob.setTarget(threat);
            super.start();
        }
    }

    // ==========================================
    // HitAndRun（hit_and_run）
    // ==========================================

    /** 攻撃対象へ近づいて 1 撃加え、すぐに離れる。離脱後に再び近づく。 */
    public static final class HitAndRunGoal extends Goal {
        private static final int FLEE_TICKS = 40;
        private final CustomBioMobEntity mob;
        private final double approachSpeed;
        private final double fleeSpeed;
        private int fleeTicks;
        private int cooldown;

        public HitAndRunGoal(CustomBioMobEntity mob, double approachSpeed, double fleeSpeed) {
            this.mob = mob;
            this.approachSpeed = approachSpeed;
            this.fleeSpeed = fleeSpeed;
            this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            return liveTarget(mob) != null;
        }

        @Override
        public void stop() {
            fleeTicks = 0;
            mob.getNavigation().stop();
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        @Override
        public void tick() {
            LivingEntity target = liveTarget(mob);
            if (target == null) return;
            cooldown--;
            if (fleeTicks > 0) {
                fleeTicks--;
                if (mob.getNavigation().isDone()) {
                    Vec3 away = DefaultRandomPos.getPosAway(mob, 10, 5, target.position());
                    if (away != null) mob.getNavigation().moveTo(away.x, away.y, away.z, mob.getSafeSpeed(fleeSpeed));
                }
                return;
            }
            mob.getLookControl().setLookAt(target, 30.0F, 30.0F);
            if (mob.tickCount % 10 == 0) mob.getNavigation().moveTo(target, mob.getSafeSpeed(approachSpeed));
            if (cooldown <= 0 && mob.isWithinMeleeAttackRange(target) && mob.getSensing().hasLineOfSight(target)) {
                mob.swing(InteractionHand.MAIN_HAND, true);
                mob.doHurtTarget(target);
                cooldown = 20;
                fleeTicks = FLEE_TICKS;
                mob.getNavigation().stop();
            }
        }
    }
}
