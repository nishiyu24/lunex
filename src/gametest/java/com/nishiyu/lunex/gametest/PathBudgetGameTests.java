package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.BehaviorTree;
import com.nishiyu.lunex.bio.entity.bt.BrainMetrics;
import com.nishiyu.lunex.bio.entity.bt.PathBudget;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

import static com.nishiyu.lunex.gametest.BioMobBehaviorGameTests.spawn;

/**
 * 経路計算の開始数の予算（COMPILATION_SPEC §10.5 PE-1）をワールドで確かめる。
 * <p>
 * 計測（{@link BrainMetrics}）はサーバー全体の値なので、専用のバッチで単独に走らせる。
 * 40 体（{@code mechanical}）に同じ tick に目的地を与えても、1 tick の開始数は上限（既定 8）以内で、順番待ちの個体を含め全員が着く。
 * 途中で除去した個体の予約は残らない。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class PathBudgetGameTests {

    private static final String TEMPLATE = "grid_floor";

    @GameTest(template = TEMPLATE, batch = "lunex_path_budget", timeoutTicks = 600)
    public static void pathStartsStayWithinTheBudgetAndQueuedMobsArrive(GameTestHelper helper) {
        int size = 24;
        GameTestArena.build(helper, size, 2);
        List<CustomBioMobEntity> mobs = new ArrayList<>();
        List<BlockPos> goals = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            double a = i * Math.PI * 2 / 40;
            double r = 7 + (i % 3);
            BlockPos at = new BlockPos((int) Math.round(12 + r * Math.cos(a)), 2, (int) Math.round(12 + r * Math.sin(a)));
            mobs.add(spawn(helper, at, List.of(), List.of("mechanical"), 18));
            // 輪の反対側へ（全員が同じ tick に経路を求める）
            goals.add(new BlockPos(24 - at.getX(), 2, 24 - at.getZ()));
        }
        for (int i = 0; i < 40; i++) mobs.get(i).brain.blackboard().set(BehaviorTree.DESTINATION, helper.absolutePos(goals.get(i)));
        List<CustomBioMobEntity> removed = new ArrayList<>(mobs.subList(30, 40));
        List<CustomBioMobEntity> kept = new ArrayList<>(mobs.subList(0, 30));
        int limit = PathBudget.startsPerTick();
        int[] maxStarts = {0};
        int[] maxQueue = {0};
        long start = helper.getTick();
        BrainMetrics.enable(true);
        helper.onEachTick(() -> {
            BrainMetrics.Tick t = BrainMetrics.takeTick();
            maxStarts[0] = Math.max(maxStarts[0], t.pathStarts());
            maxQueue[0] = Math.max(maxQueue[0], PathBudget.pending(helper.getLevel()));
            if (helper.getTick() - start == 2) {
                // 順番待ちの個体を除去すると、その予約は消える
                for (CustomBioMobEntity m : removed) m.discard();
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(maxStarts[0] <= limit, "1 tick の開始数 " + maxStarts[0] + " が上限 " + limit + " 以内");
            helper.assertTrue(maxQueue[0] > 0, "上限を超えた要求は待ち行列に入る");
            for (CustomBioMobEntity m : removed) helper.assertTrue(PathBudget.pendingFor(m) == 0, "除去した個体の予約が残らない");
            for (int i = 0; i < kept.size(); i++) {
                CustomBioMobEntity m = kept.get(i);
                double d = Math.sqrt(m.distanceToSqr(Vec3.atBottomCenterOf(helper.absolutePos(goals.get(i)))));
                helper.assertTrue(d <= 2.0, "順番待ちの個体も目的地に着く: 残り " + d + " 枝 " + m.brain.runningPath());
            }
            helper.assertTrue(PathBudget.pending(helper.getLevel()) == 0, "待ち行列が空になる");
            BrainMetrics.enable(false);
            for (CustomBioMobEntity m : kept) m.discard();
            GameTestArena.clear(helper, size, 2);
        });
    }
}
