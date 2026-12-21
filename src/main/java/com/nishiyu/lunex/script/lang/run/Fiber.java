package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.compile.FunctionProto;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * タスク 1 つの実行状態（呼び出しの枠の並び）。スクリプト専用のスレッドは持たず、tick ごとの予算で進める（決定 LO-5）。
 * 状態はすべてデータなので、そのまま保存・復元できる。
 */
final class Fiber {

    enum State { READY, WAITING, DONE }

    /** 呼び出しの枠。 */
    abstract static sealed class Frame permits ScriptFrame, LoopFrame, LinqFrame {
    }

    /**
     * 調べている catch（PC-6g）。
     *
     * @param frame   catch のある枠の番号
     * @param handler {@link FunctionProto#handlers} の番号
     */
    record Filter(ScriptError error, int frame, int handler) {
    }

    /**
     * 巻き戻しの途中の状態（PC-6g）。finally を動かす間、その枠の局所変数に置く。
     *
     * @param frame   移る先の枠の番号（どこも受けないなら -1）
     * @param handler 移る先の catch の番号（中で await する finally なら、そこまで巻き戻して動かし、その後で探し直す。-1 なら、{@code when} の条件の
     *                枠を捨てて次の catch を探す）
     */
    record Unwinding(ScriptError error, int frame, int handler) {
    }

    /** スクリプトの関数の枠。 */
    static final class ScriptFrame extends Frame {
        final FunctionProto proto;
        final Closure closure;
        int pc;
        final Object[] locals;
        Object[] stack = new Object[8];
        int sp;

        /** catch の {@code when} の条件を調べる枠なら、調べている誤り（PC-6g）。{@link #locals} は catch のある枠と同じ配列。 */
        Filter filter;

        ScriptFrame(FunctionProto proto, Closure closure, Object[] locals) {
            this.proto = proto;
            this.closure = closure;
            this.locals = locals;
        }

        void push(Object v) {
            if (sp == stack.length) stack = Arrays.copyOf(stack, sp * 2);
            stack[sp++] = v;
        }

        Object pop() {
            Object v = stack[--sp];
            stack[sp] = null;
            return v;
        }

        Object peek() {
            return stack[sp - 1];
        }

        void clearStack() {
            while (sp > 0) stack[--sp] = null;
        }
    }

    /**
     * {@code List<T>} の {@code ConvertAll}・{@code FindAll} などと {@code Array} の同じ名前の静的なメソッドが、関数を要素ごとに呼ぶ枠
     * （途中で予算が切れても続きから動かせる）。C# と同じく、毎回その時の要素数まで読む。
     */
    static final class LoopFrame extends Frame {
        enum Kind { CONVERT_ALL, FIND_ALL, FIND, FIND_INDEX, EXISTS, TRUE_FOR_ALL, FOR_EACH }

        final Kind kind;
        final ScriptArray source;
        final Object function;
        /** {@code List<T>.ForEach} が始めたときの版（-1 なら版を見ない）。 */
        final int version;
        int index;
        final ScriptArray out;
        /** 今の要素（関数に渡した値）。 */
        Object current;
        /** 呼んだ関数の結果を受け取った。 */
        boolean hasResult;
        Object result;

        LoopFrame(Kind kind, ScriptArray source, Object function, int version, int index, ScriptArray out) {
            this.kind = kind;
            this.source = source;
            this.function = function;
            this.version = version;
            this.index = index;
            this.out = out;
        }
    }

    /**
     * LINQ の読む処理（PC-6c。{@link Linq.Run}）の枠。渡した関数を呼ぶたびに、この枠の上にスクリプトの枠を積む。
     * 状態はすべて {@link Linq.Run} にあり、途中で予算が切れても保存しても続きから動かせる。
     */
    static final class LinqFrame extends Frame {
        final Linq.Run run;

        LinqFrame(Linq.Run run) {
            this.run = run;
        }
    }

    final long id;
    final ScriptTask task;
    final ArrayList<Frame> frames = new ArrayList<>();
    State state = State.READY;
    ScriptTask waitingOn;
    /** 再開するときに渡す await の結果（{@link Values#UNSET} ならなし）。 */
    Object resumeValue = Values.UNSET;
    /** 再開するときに伝える、待っていた処理の失敗。 */
    ScriptError resumeError;
    /** 最後に動いた個体の時刻（同じ tick に 2 度動かさない）。 */
    long lastRunTick = Long.MIN_VALUE;
    /** 同期の呼び出し（{@link ScriptInstance#invoke}）の根。待てない・予算切れは誤り。 */
    boolean sync;
    /** 実行中だけ: 同期的に始めた async 関数の呼び出し元（完了か待ちで制御を返す）。保存しない。 */
    transient Fiber returnTo;
    /** 実行中だけ: これから同期的に始める async 関数のタスク。 */
    transient Fiber spawned;

    Fiber(long id, ScriptTask task) {
        this.id = id;
        this.task = task;
    }

    Frame top() {
        return frames.get(frames.size() - 1);
    }

    @Override
    public String toString() {
        return "Fiber#" + id + " " + state;
    }
}
