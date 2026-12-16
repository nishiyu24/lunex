package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry.ActionComponent;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry.ConditionComponent;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry.Kind;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition.Args;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition.Call;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.*;

/**
 * 部品の組み合わせ（{@link GoalDefinition}）で動く Goal。
 * <p>
 * 定義は構築時に 1 度だけ解決する（決定 LH）。未登録の部品名・必須引数の欠落は WARN を出し、
 * 条件なら「常に偽」、アクションなら「実行しない」として扱う（黙って捨てて canUse が常に真になることはない）。
 * 必要特性を持たない部品は従来どおり無効にする（意図された制限のため DEBUG ログ）。
 * 実行時の例外はモブの {@link CustomBioMobEntity#aiErrorCount} に数え、ログは部品ごとに初回だけ出す。
 */
public class DynamicComponentGoal extends Goal {
    private static final ConditionComponent ALWAYS_FALSE = (mob, blackboard, args) -> false;

    private final CustomBioMobEntity mob;
    private final String name;
    private final List<ConfiguredCondition> conditions = new ArrayList<>();
    private final List<ConfiguredAction> actions = new ArrayList<>();
    private final boolean isTargetGoal;

    public DynamicComponentGoal(CustomBioMobEntity mob, GoalDefinition definition) {
        this(mob, definition, "custom");
    }

    public DynamicComponentGoal(CustomBioMobEntity mob, GoalDefinition definition, String name) {
        this.mob = mob;
        this.name = name;
        this.isTargetGoal = definition.isTarget();
        this.setFlags(this.isTargetGoal ? EnumSet.of(Goal.Flag.TARGET) : EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));

        for (Call c : definition.canUse()) {
            ConfiguredCondition cc = resolveCondition(c.args());
            if (cc != null) conditions.add(cc);
        }
        // ステート遷移用の条件を先に評価する
        conditions.sort(Comparator.comparingInt(c -> isStateCondition(c.args().type()) ? 0 : 1));

        for (Call a : definition.tick()) {
            if (a.kind() != Kind.ACTION || !GoalComponentRegistry.exists(Kind.ACTION, a.type())) {
                warn(a.args());
                continue;
            }
            Optional<String> problem = GoalComponentRegistry.problemOf(a.args());
            if (problem.isPresent()) {
                warn(a.args());
                continue;
            }
            if (!mob.hasTraits(GoalComponentRegistry.getRequiredTraits(Kind.ACTION, a.type()))) {
                Lunex.LOGGER.debug("[BioMob] 特性が無いためアクション {} を無効化（Goal {}）", a.type(), name);
                continue;
            }
            List<ConfiguredCondition> runConditions = new ArrayList<>();
            for (Call c : a.conditions()) {
                ConfiguredCondition cc = resolveCondition(c.args());
                if (cc != null) runConditions.add(cc);
            }
            actions.add(new ConfiguredAction(GoalComponentRegistry.getAction(a.type()), a.args(), runConditions));
        }
    }

    private static boolean isStateCondition(String type) {
        return type.equals("System.HasStateKey") || type.equals("System.IsInitialState");
    }

    /** 条件を解決する。不正な条件は「常に偽」として残し、特性が無い条件は無効化（null）する。 */
    private ConfiguredCondition resolveCondition(Args args) {
        if (args.kind() != Kind.CONDITION || GoalComponentRegistry.problemOf(args).isPresent()) {
            warn(args);
            return new ConfiguredCondition(ALWAYS_FALSE, args);
        }
        if (!mob.hasTraits(GoalComponentRegistry.getRequiredTraits(Kind.CONDITION, args.type()))) {
            Lunex.LOGGER.debug("[BioMob] 特性が無いため条件 {} を無効化（Goal {}）", args.type(), name);
            return null;
        }
        return new ConfiguredCondition(GoalComponentRegistry.getCondition(args.type()), args);
    }

    private void warn(Args args) {
        String problem = GoalComponentRegistry.problemOf(args).orElse("種別の不一致: " + args.type());
        Lunex.LOGGER.warn("[BioMob] Goal '{}' の部品を無効化しました: {}（モブ {}）", name, problem, mob.getUUID());
    }

    public String name() {
        return name;
    }

    public boolean isTargetGoal() {
        return isTargetGoal;
    }

    private boolean evaluateCondition(ConfiguredCondition c) {
        try {
            boolean result = c.component().test(mob, mob.aiBlackboard, c.args());
            return c.args().isNot() != result;
        } catch (Exception e) {
            reportError(c.args().type(), c.markReported(), e);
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
        if (conditions.isEmpty()) return true;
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
        mob.aiBlackboard.put("goal_start_time", mob.tickCount);
    }

    @Override
    public void stop() {
        super.stop();
        if (!this.isTargetGoal) {
            mob.getNavigation().stop();
        }
        mob.fakePlayerContext.resetMining();
    }

    @Override
    public void tick() {
        for (ConfiguredAction a : actions) {
            boolean canRun = true;
            for (ConfiguredCondition c : a.runConditions()) {
                if (!evaluateCondition(c)) {
                    canRun = false;
                    break;
                }
            }
            if (canRun) {
                try {
                    a.component().execute(mob, mob.aiBlackboard, a.args());
                } catch (Exception e) {
                    reportError(a.args().type(), a.markReported(), e);
                }
            }
        }
    }

    private static final class ConfiguredCondition {
        private final ConditionComponent component;
        private final Args args;
        private boolean reported;

        ConfiguredCondition(ConditionComponent component, Args args) {
            this.component = component;
            this.args = args;
        }

        ConditionComponent component() {
            return component;
        }

        Args args() {
            return args;
        }

        boolean markReported() {
            boolean first = !reported;
            reported = true;
            return first;
        }
    }

    private record ConfiguredAction(ActionComponent component, Args args, List<ConfiguredCondition> runConditions,
                                    boolean[] reported) {
        ConfiguredAction(ActionComponent component, Args args, List<ConfiguredCondition> runConditions) {
            this(component, args, runConditions, new boolean[1]);
        }

        boolean markReported() {
            boolean first = !reported[0];
            reported[0] = true;
            return first;
        }
    }
}
