package com.nishiyu.lunex.script.lang.run;

/**
 * 個体を動かすホストへの通知と、復元に必要な解決（DESIGN_PLAN.md B §6）。
 */
public interface ScriptHost {

    /** {@code Console.WriteLine}。 */
    default void log(String text) {
    }

    /**
     * 今は進めてはいけないか（ホストの置き場所が読み込まれていないなど）。true の間は時刻も進まず、時間待ちは減らない。
     * {@link ScriptScheduler} が tick ごとに 1 度聞く。
     */
    default boolean paused() {
        return false;
    }

    /** 実行時の誤り（起きた処理で 1 度だけ）。 */
    default void reportError(ScriptError error) {
    }

    /**
     * 保存したゲームの値を解決し直す。未読込・消滅を区別できる値（取っ手）を返す。解決できなければ null（復元を拒む）。
     */
    default HostValue resolve(String hostType, String hostId) {
        return null;
    }

    /** 復元時に、結果を待っていた外部の処理をどう扱うか。 */
    sealed interface Pending permits Reattach, Complete, Interrupt {
    }

    /** ホストが同じ処理を続けていて、{@link RestoredOp#op()} の取っ手で後から完了させる。 */
    record Reattach() implements Pending {
    }

    /** この値で完了したことにする（HTTP の待ちを {@code ok = false} の応答にするなど）。 */
    record Complete(Object value) implements Pending {
    }

    /** 再開できないので中断する（待っていた処理は {@link RuntimeCode#TASK_INTERRUPTED} で失敗する）。 */
    record Interrupt() implements Pending {
    }

    /** 復元した、完了していない外部の処理。{@code op} は新しい世代の取っ手。 */
    record RestoredOp(String kind, String payload, HostOp op) {
    }

    /** 既定では中断する（結果の分からない要求を自動で再送しない）。 */
    default Pending restorePending(RestoredOp op) {
        return new Interrupt();
    }
}
