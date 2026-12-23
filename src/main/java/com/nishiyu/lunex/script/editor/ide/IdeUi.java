package com.nishiyu.lunex.script.editor.ide;

import java.util.ArrayDeque;
import java.util.concurrent.Executor;

/**
 * IDE の状態を触る処理を、順に 1 つずつ動かす（PI-1）。画面がある間は View の論理のスレッドで、閉じた後は {@code after} で動かす。
 *
 * <p>画面を閉じた後に届く保存の応答も落とさない: 下書きの基準の版を進めないと、次に開いたときに自分の保存と競合する。
 */
final class IdeUi implements Executor {

    private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private final Executor view;
    private final Executor after;
    private boolean detached;

    /**
     * @param view  画面の論理のスレッドへ渡す（画面が閉じていれば捨ててよい）
     * @param after 画面を閉じた後に使う
     */
    IdeUi(Executor view, Executor after) {
        this.view = view;
        this.after = after;
    }

    @Override
    public void execute(Runnable task) {
        boolean gone;
        synchronized (queue) {
            queue.add(task);
            gone = detached;
        }
        (gone ? after : view).execute(this::drain);
    }

    /** 画面を閉じた。{@code last} と、まだ動いていない処理を {@code after} で動かす。 */
    void detach(Runnable last) {
        synchronized (queue) {
            detached = true;
            queue.add(last);
        }
        after.execute(this::drain);
    }

    /** 画面のイベントの処理など、呼んだスレッドで今すぐ動かすもの（ほかの処理とは重ならない）。 */
    synchronized void now(Runnable task) {
        task.run();
    }

    private synchronized void drain() {
        while (true) {
            Runnable next;
            synchronized (queue) {
                next = queue.poll();
            }
            if (next == null) return;
            try {
                next.run();
            } catch (RuntimeException e) {
                com.nishiyu.lunex.Lunex.LOGGER.error("[Lunex IDE] task failed", e);
            }
        }
    }
}
