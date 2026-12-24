package com.nishiyu.lunex.script.lang.run;

import java.util.ArrayList;
import java.util.List;

/**
 * 個体を tick ごとに進める（DESIGN_PLAN.md B §5.2・§5.3）。所有スレッドから {@link #tick()} を 1 tick に 1 回呼ぶ。
 *
 * <ol>
 *   <li>全個体の時刻を進め、期限の来た時間待ちと、受付順のイベント・外部の処理の完了を受け取る</li>
 *   <li>全体の予算 {@link Limits#tickBudget()} の範囲で、個体を順番に進める。1 個体は {@link Limits#instanceBudget()}、
 *       1 タスクは {@link Limits#taskBudget()} まで</li>
 *   <li>全体の予算を使い切ったら、まだ進めていない個体を次の tick の先頭に回す（使い切ること自体は誤りにしない）</li>
 * </ol>
 * ホストが {@link ScriptHost#paused()} の個体は、時刻も進めずに飛ばす。
 */
public final class ScriptScheduler {

    private final Limits limits;
    private final List<ScriptInstance> instances = new ArrayList<>();
    private int cursor;
    private long tick;
    private long lastUsed;

    public ScriptScheduler(Limits limits) {
        this.limits = limits;
    }

    public void add(ScriptInstance inst) {
        if (!instances.contains(inst)) instances.add(inst);
    }

    /** 外す（停止はしない。アンロードでは先に {@link ScriptInstance#save()} してから {@link ScriptInstance#stop()}）。 */
    public void remove(ScriptInstance inst) {
        int i = instances.indexOf(inst);
        if (i < 0) return;
        instances.remove(i);
        if (cursor > i) cursor--;
        if (cursor >= instances.size()) cursor = 0;
    }

    public List<ScriptInstance> instances() {
        return List.copyOf(instances);
    }

    public long ticks() {
        return tick;
    }

    /** 直前の tick で使った命令数。 */
    public long lastUsed() {
        return lastUsed;
    }

    public void tick() {
        tick++;
        instances.removeIf(ScriptInstance::isStopped);
        for (ScriptInstance inst : instances) {
            inst.paused = inst.host().paused();
            if (!inst.paused) inst.beginTick();
        }
        long budget = limits.tickBudget();
        long used = 0;
        int n = instances.size();
        if (n == 0) {
            lastUsed = 0;
            return;
        }
        int start = cursor % n;
        int next = (start + 1) % n;
        for (int k = 0; k < n; k++) {
            int idx = (start + k) % n;
            if (budget - used <= 0) {
                next = idx; // ここから先は次の tick に先に回す
                break;
            }
            ScriptInstance inst = instances.get(idx);
            if (inst.paused) continue;
            used += inst.runReady(Math.min(limits.instanceBudget(), budget - used));
        }
        cursor = next;
        lastUsed = used;
    }
}
