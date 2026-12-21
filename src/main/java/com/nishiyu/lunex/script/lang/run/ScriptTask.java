package com.nishiyu.lunex.script.lang.run;

import java.util.ArrayList;
import java.util.List;

/**
 * 完了を待てる処理（{@code Task}・{@code Task<T>}）。{@code async} 関数の実行、{@code wait} の時間待ち、ホストの外部の処理の 3 種類。
 * 完了と失敗は 1 度だけ起き、待っていたタスクを受付順に再開する。
 */
public final class ScriptTask {

    public enum State { PENDING, DONE, FAILED }

    public enum Kind {
        /** {@code async} 関数・イベントの処理・{@code Main}。 */
        FIBER,
        /** {@code Wait(n)}。 */
        TIMER,
        /** ホストの外部の処理（{@link HostOp}）。 */
        HOST
    }

    final long id;
    final Kind kind;
    State state = State.PENDING;
    Object result;
    ScriptError error;
    /** 失敗を await で受け取った側がいる（ホストへ通知しない。PC-6g）。 */
    boolean observed;
    /** TIMER: 完了する個体の時刻。 */
    long deadline;
    /** HOST: 処理の種類・ID・ホストが復元に使う文字列。 */
    String hostKind;
    /** ホストの処理を始めた関数（{@code Http.Get}）。完了した値に、その関数の宣言の型で record の名前を付ける。 */
    String nativeKey;
    long opId;
    String payload;
    /** 完了を待っているタスク（受付順）。 */
    final List<Fiber> waiters = new ArrayList<>();

    ScriptTask(long id, Kind kind) {
        this.id = id;
        this.kind = kind;
    }

    public long id() {
        return id;
    }

    public Kind kind() {
        return kind;
    }

    public State state() {
        return state;
    }

    public boolean isDone() {
        return state != State.PENDING;
    }

    /** 完了した値（完了していなければ null）。 */
    public Object result() {
        return result;
    }

    /** 失敗の理由（失敗していなければ null）。 */
    public ScriptError error() {
        return error;
    }

    @Override
    public String toString() {
        return "Task#" + id + " " + kind + " " + state;
    }
}
