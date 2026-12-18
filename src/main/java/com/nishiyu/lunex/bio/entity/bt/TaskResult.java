package com.nishiyu.lunex.bio.entity.bt;

/**
 * タスク（開始済みの行動）の結末（COMPILATION_SPEC §10.5 PE-3）。1 つのタスクにつき 1 度だけ通知する。
 *
 * @param id      タスクの通し番号（評価器ごと。木を組み直しても続けて増える）
 * @param label   葉の表示名
 * @param outcome 成功・失敗・中断
 * @param reason  理由（{@code done} / {@code failed} / {@code preempted} / {@code guard_failed} / {@code timeout} /
 *                {@code parallel_done} / {@code halted} / {@code interrupted} / 葉が {@code fail} で渡した理由）
 */
public record TaskResult(int id, String label, Outcome outcome, String reason) {

    public enum Outcome {
        SUCCESS, FAILURE, INTERRUPTED
    }
}
