package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Action;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Condition;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Context;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition.Call;
import net.minecraft.world.entity.ai.goal.Goal;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * 部品の組み合わせ（{@link GoalDefinition}）で動く Goal。
 * <p>
 * 定義は構築時に 1 度だけ部品インスタンスへコンパイルする（{@link GoalComponentSpec#compile}）。部品の内部状態
 * （探索キャッシュ・実行間隔など）はインスタンスが持ち、Goal ごとに独立する。
 * 定義は呼び出し元（Lua の呼び出し時・プリセットの単体テスト）で検証済みの前提だが、それでも不正な部品があれば WARN を出し、
 * 条件なら「常に偽」、アクションなら「実行しない」として扱う（決定 LH）。必要特性を持たない部品は無効にする（DEBUG ログ）。
 * 実行時の例外はモブの {@link CustomBioMobEntity#aiErrorCount} に数え、ログは部品ごとに初回だけ出す。
 */
public class DynamicComponentGoal extends Goal implements Context {

    private final CustomBioMobEntity mob;
    private final String name;
    private final List<ConfiguredCondition> conditions = new ArrayList<>();
    private final List<ConfiguredAction> actions = new ArrayList<>();
    private final boolean isTargetGoal;
    private int startTick = -1;

    public DynamicComponentGoal(CustomBioMobEntity mob, GoalDefinition definition) {
        this(mob, definition, "custom");
    }

    public DynamicComponentGoal(CustomBioMobEntity mob, GoalDefinition definition, String name) {
        this.mob = mob;
        this.name = name;
        this.isTargetGoal = definition.isTarget();
        this.setFlags(this.isTargetGoal ? EnumSet.of(Goal.Flag.TARGET) : EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));

        List<ConfiguredCondition> first = new ArrayList<>();
        for (Call c : definition.canUse()) {
            ConfiguredCondition cc = compileCondition(c);
            if (cc == null) continue;
            // ステート判定の部品を先に評価する
            (cc.evaluatedFirst ? first : conditions).add(cc);
        }
        conditions.addAll(0, first);

        for (Call a : definition.tick()) {
            GoalComponentSpec<?> spec = resolve(a);
            if (spec == null) continue;
            if (!mob.hasTraits(spec.requiredTraits())) {
                Lunex.LOGGER.debug("[BioMob] 特性が無いためアクション {} を無効化（Goal {}）", a.type(), name);
                continue;
            }
            List<ConfiguredCondition> runConditions = new ArrayList<>();
            for (Call c : a.conditions()) {
                ConfiguredCondition cc = compileCondition(c);
                if (cc != null) runConditions.add(cc);
            }
            actions.add(new ConfiguredAction((Action) spec.compile(a.values()), a, runConditions));
        }
    }

    /** 部品を引き、検証する。不正なら WARN を出して null。 */
    @Nullable
    private GoalComponentSpec<?> resolve(Call call) {
        List<String> problems = GoalComponentSpec.problemsOf(call);
        if (!problems.isEmpty()) {
            Lunex.LOGGER.warn("[BioMob] Goal '{}' の部品を無効化しました: {}（モブ {}）", name, problems, mob.getUUID());
            return null;
        }
        return GoalComponentSpec.byName(call.kind(), call.type());
    }

    /** 条件をコンパイルする。不正な条件は「常に偽」として残し、特性が無い条件は無効化（null）する。 */
    @Nullable
    private ConfiguredCondition compileCondition(Call call) {
        GoalComponentSpec<?> spec = resolve(call);
        if (spec == null) return new ConfiguredCondition(Condition.ALWAYS_FALSE, call, false);
        if (!mob.hasTraits(spec.requiredTraits())) {
            Lunex.LOGGER.debug("[BioMob] 特性が無いため条件 {} を無効化（Goal {}）", call.type(), name);
            return null;
        }
        return new ConfiguredCondition((Condition) spec.compile(call.values()), call, spec.evaluatedFirst());
    }

    public String name() {
        return name;
    }

    public boolean isTargetGoal() {
        return isTargetGoal;
    }

    // ==========================================
    // Context（部品インスタンスへ渡す文脈）
    // ==========================================

    @Override
    public CustomBioMobEntity mob() {
        return mob;
    }

    @Override
    public Map<String, Object> blackboard() {
        return mob.aiBlackboard;
    }

    @Override
    public int goalStartTick() {
        return startTick;
    }

    // ==========================================
    // Goal
    // ==========================================

    private boolean evaluateCondition(ConfiguredCondition c) {
        try {
            boolean result = c.instance.test(this);
            return c.call.isNot() != result;
        } catch (Exception e) {
            reportError(c.call.type(), c.markReported(), e);
            return false;
        }
    }

    private void reportError(String type, boolean first, Exception e) {
        mob.aiErrorCount++;
        if (first) {
            Lunex.LOGGER.error("[BioMob] AI 部品の実行エラー: " + type + "（Goal " + name + "、以後この部品の同種エラーは数のみ記録）", e);
        }
    }

    @Override
    public boolean canUse() {
        for (ConfiguredCondition c : conditions) {
            if (!evaluateCondition(c)) return false;
        }
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public void start() {
        super.start();
        this.startTick = mob.tickCount;
    }

    @Override
    public void stop() {
        super.stop();
        this.startTick = -1;
        if (!this.isTargetGoal) {
            mob.getNavigation().stop();
        }
        mob.fakePlayerContext.resetMining();
    }

    @Override
    public void tick() {
        for (ConfiguredAction a : actions) {
            boolean canRun = true;
            for (ConfiguredCondition c : a.runConditions) {
                if (!evaluateCondition(c)) {
                    canRun = false;
                    break;
                }
            }
            if (!canRun) continue;
            try {
                a.instance.run(this);
            } catch (Exception e) {
                reportError(a.call.type(), a.markReported(), e);
            }
        }
    }

    private static final class ConfiguredCondition {
        final Condition instance;
        final Call call;
        final boolean evaluatedFirst;
        private boolean reported;

        ConfiguredCondition(Condition instance, Call call, boolean evaluatedFirst) {
            this.instance = instance;
            this.call = call;
            this.evaluatedFirst = evaluatedFirst;
        }

        boolean markReported() {
            boolean first = !reported;
            reported = true;
            return first;
        }
    }

    private static final class ConfiguredAction {
        final Action instance;
        final Call call;
        final List<ConfiguredCondition> runConditions;
        private boolean reported;

        ConfiguredAction(Action instance, Call call, List<ConfiguredCondition> runConditions) {
            this.instance = instance;
            this.call = call;
            this.runConditions = runConditions;
        }

        boolean markReported() {
            boolean first = !reported;
            reported = true;
            return first;
        }
    }
}
