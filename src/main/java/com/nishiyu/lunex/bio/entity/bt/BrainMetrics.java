package com.nishiyu.lunex.bio.entity.bt;

import java.util.EnumMap;
import java.util.Map;

/**
 * BioMob の AI の計測（COMPILATION_SPEC §10.5 PE-0）。メインスレッド専用。
 * <p>
 * 既定では無効。無効の間は各所の {@code if (BrainMetrics.on)} が偽になるだけで、時刻の取得も集計もしない（通常の試験に計測負荷を加えない）。
 * 計測用の GameTest（{@code LUNEX_BENCH=true} のときだけ登録される）が {@link #enable} で有効にし、tick ごとに {@link #takeTick} で回収する。
 * <ul>
 *   <li><b>判断</b>（decide）: 木の評価（根からたどる 1 回）。回数は {@link Tick#evaluations()}</li>
 *   <li><b>感覚</b>（sense）: センサーの標本化（PE-2）</li>
 *   <li><b>行動</b>（task）: 評価の間に開始済みの行動を進める処理（PE-3）</li>
 *   <li><b>経路</b>: 経路計算の開始数・1 回の最長時間・待ち行列の長さ・最大の待ち tick（PE-1）</li>
 *   <li><b>共有 AI</b>（script）: tick の終わりの 3 区間（PE-5）。前後の区間（主スレッド）と並列の区間の経過時間、動かした個体と命令の数（PE-6）</li>
 * </ul>
 */
public final class BrainMetrics {

    private BrainMetrics() {
    }

    /** 木を評価した理由（PE-4）。 */
    public enum Wake {
        /** 初回・木の組み直し・停止後の再開。 */
        INIT,
        /** 通知（被害・クリック・命令）。 */
        EVENT,
        /** センサーの値の変化。 */
        SENSOR,
        /** 予約した時刻（タイマー・期限）。 */
        DEADLINE,
        /** 開始済みの行動の完了。 */
        TASK,
        /** 評価が途切れた後の再開（tick されなかった間がある）。 */
        RESUME,
        /** 依存先を宣言しなかった葉のため、次の tick にも評価した。 */
        VOLATILE,
        /** 参照実装（毎 tick 評価）。 */
        REFERENCE
    }

    /** 有効か。読むのはメインスレッドだけなので volatile にしない。 */
    public static boolean on;

    private static long decideNanos, senseNanos, taskNanos, mobNanos, pathNanos, pathMaxNanos;
    private static int evaluations, sensorPolls, taskSteps, mobTicks, pathStarts, pathQueue, pathMaxWait;
    private static long scriptMainNanos, scriptParallelNanos, scriptInstructions;
    private static int scriptAgents;
    private static final EnumMap<Wake, Integer> wakes = new EnumMap<>(Wake.class);

    public static void enable(boolean enabled) {
        on = enabled;
        reset();
    }

    public static void reset() {
        decideNanos = senseNanos = taskNanos = mobNanos = pathNanos = pathMaxNanos = 0;
        evaluations = sensorPolls = taskSteps = mobTicks = pathStarts = pathQueue = pathMaxWait = 0;
        scriptMainNanos = scriptParallelNanos = scriptInstructions = 0;
        scriptAgents = 0;
        wakes.clear();
    }

    public static void decide(long nanos, Wake why) {
        decideNanos += nanos;
        evaluations++;
        wakes.merge(why, 1, Integer::sum);
    }

    public static void sense(long nanos, int polls) {
        senseNanos += nanos;
        sensorPolls += polls;
    }

    public static void task(long nanos, int steps) {
        taskNanos += nanos;
        taskSteps += steps;
    }

    public static void mobTick(long nanos) {
        mobNanos += nanos;
        mobTicks++;
    }

    /** 経路計算を 1 回始めた（{@code nanos} はその計算にかかった時間）。 */
    public static void pathStart(long nanos) {
        pathStarts++;
        pathNanos += nanos;
        if (nanos > pathMaxNanos) pathMaxNanos = nanos;
    }

    /** 経路の待ち行列の状態（tick ごとに最大値を残す）。 */
    public static void pathQueue(int length, int maxWaitTicks) {
        if (length > pathQueue) pathQueue = length;
        if (maxWaitTicks > pathMaxWait) pathMaxWait = maxWaitTicks;
    }

    /**
     * 共有 AI の 1 tick（PE-6）。{@code mainNanos} は主スレッドの前後の区間（ワールドを読む・BT へ渡す）、{@code parallelNanos} は
     * 並列の区間の経過時間（主スレッドが待つ時間。ワーカーの CPU 時間の合計ではない）、{@code agents} は動かした個体の数。
     */
    public static void script(long mainNanos, long parallelNanos, int agents, long instructions) {
        scriptMainNanos += mainNanos;
        scriptParallelNanos += parallelNanos;
        scriptAgents += agents;
        scriptInstructions += instructions;
    }

    /** 1 tick 分の集計。 */
    public record Tick(long decideNanos, long senseNanos, long taskNanos, long mobNanos, int mobTicks,
                       int evaluations, int sensorPolls, int taskSteps,
                       int pathStarts, long pathNanos, long pathMaxNanos, int pathQueue, int pathMaxWait,
                       Map<Wake, Integer> wakes,
                       long scriptMainNanos, long scriptParallelNanos, int scriptAgents, long scriptInstructions) {
        /** 感覚・判断・行動の合計（BT の時間。共有 AI のスクリプトは含まない）。 */
        public long aiNanos() {
            return decideNanos + senseNanos + taskNanos;
        }

        /** 共有 AI の 3 区間の経過時間（主スレッドが使った・待った時間）。 */
        public long scriptNanos() {
            return scriptMainNanos + scriptParallelNanos;
        }
    }

    /** この tick の集計を返し、0 に戻す。 */
    public static Tick takeTick() {
        Tick t = new Tick(decideNanos, senseNanos, taskNanos, mobNanos, mobTicks, evaluations, sensorPolls, taskSteps,
                pathStarts, pathNanos, pathMaxNanos, pathQueue, pathMaxWait, Map.copyOf(wakes),
                scriptMainNanos, scriptParallelNanos, scriptAgents, scriptInstructions);
        reset();
        return t;
    }
}
