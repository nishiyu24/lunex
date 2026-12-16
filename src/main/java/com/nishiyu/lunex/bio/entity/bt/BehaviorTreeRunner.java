package com.nishiyu.lunex.bio.entity.bt;

import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/**
 * モブの唯一の移動・視線の Goal（COMPILATION_SPEC §10.5 PT・決定 LM）。毎 tick {@link MobBrain#tick} を呼ぶ。
 * <p>
 * バニラの GoalSelector は、この Goal と水に浮く {@code FloatGoal}（JUMP）だけを持つ。攻撃対象の選択（旧 targetSelector の Goal）も
 * 木の葉（{@code entity_near}・{@code hurt_by} など）が行う。グリッドロック中はモブの AI 自体が止まる（{@code isImmobile}）。
 */
public final class BehaviorTreeRunner extends Goal {

    private final MobBrain brain;

    public BehaviorTreeRunner(MobBrain brain) {
        this.brain = brain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return brain.hasTree();
    }

    @Override
    public boolean canContinueToUse() {
        return brain.hasTree();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        brain.tick();
    }

    @Override
    public void stop() {
        brain.halt();
    }
}
