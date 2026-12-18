package com.nishiyu.lunex.script.lang.run;

/**
 * ホストの外部の処理 1 つの取っ手（HTTP の要求・行動の完了待ちなど）。{@link #complete} と {@link #fail} は他のスレッドからでも呼べる。
 * 結果は不変のデータ（{@link Values#fromJava} で渡せる値）で返し、スクリプトの tick の開始時に受付順で反映する。
 *
 * <p>世代（{@link #generation()}）は個体の停止・復元で変わる。古い世代の完了と、2 度目の完了は捨てる（数は {@link ScriptInstance#staleCompletions()}）。
 */
public final class HostOp {

    private final ScriptInstance instance;
    private final ScriptTask task;
    private final int generation;

    HostOp(ScriptInstance instance, ScriptTask task, int generation) {
        this.instance = instance;
        this.task = task;
        this.generation = generation;
    }

    /** スクリプトへ返す値（{@code Task<T>}）。 */
    public ScriptTask task() {
        return task;
    }

    public String kind() {
        return task.hostKind;
    }

    public String payload() {
        return task.payload;
    }

    public long opId() {
        return task.opId;
    }

    public int generation() {
        return generation;
    }

    /** 成功の値で完了する。 */
    public void complete(Object value) {
        instance.enqueueCompletion(task.opId, generation, value, null);
    }

    /** 失敗で完了する（待っている処理は {@link RuntimeCode#HOST_ERROR} で失敗する）。 */
    public void fail(String message) {
        instance.enqueueCompletion(task.opId, generation, null, message == null ? "failed" : message);
    }
}
