package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.script.lang.edit.RootLayout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 元に戻す・やり直す（PI-0。DESIGN_PLAN.md B §8.6）。覚えるのは文字で、ブロックの操作なら操作ごとに 1 段、文字の入力なら
 * 入力が止まるまでを 1 段にする。根を動かしただけの操作は文字が変わらないので、段にしない。
 *
 * <p>段には、その文字を離れるときの根の座標も持つ。戻したとき、今ある根は動かさず、消えていた根だけを元の場所に出すため。
 */
final class EditHistory {

    static final int MAX_STEPS = 200;
    /** 覚える文字の合計（超えたら古い段から捨てる。最後の 1 段は残す）。 */
    static final int MAX_CHARS = 8 * 1024 * 1024;

    /** 戻した・やり直した後の文字と、根の座標（まだない根・もうない根は、次の解析で整える）。 */
    record State(String text, RootLayout layout) {
    }

    private static final class Step {
        final String before;
        String after;
        RootLayout beforeLayout;
        RootLayout afterLayout;
        /** 操作の前の鍵 → 後の鍵（文字の入力なら null。同じ鍵が同じ根）。 */
        final Map<String, String> match;

        Step(String before, String after, RootLayout beforeLayout, Map<String, String> match) {
            this.before = before;
            this.after = after;
            this.beforeLayout = beforeLayout;
            this.afterLayout = RootLayout.EMPTY;
            this.match = match;
        }
    }

    private final List<Step> steps = new ArrayList<>();
    /** 次にやり直す段（これより前が元に戻せる段）。 */
    private int next;
    /** 最後の段に、続く文字の入力をまとめるか。 */
    private boolean typing;

    /** ブロックの操作・保存での書式化。 */
    void operation(String before, String after, RootLayout layout, Map<String, String> match) {
        endTyping();
        if (!before.equals(after)) push(new Step(before, after, layout, match));
    }

    /** 文字の入力（{@link #endTyping} までを 1 段にする）。 */
    void typed(String before, String after, RootLayout layout) {
        if (typing) {
            steps.get(next - 1).after = after;
            return;
        }
        push(new Step(before, after, layout, null));
        typing = true;
    }

    /** 入力が止まった。打ち直して元の文字に戻っていれば、段を残さない。 */
    void endTyping() {
        if (!typing) return;
        typing = false;
        Step s = steps.get(next - 1);
        if (s.before.equals(s.after)) steps.remove(--next);
    }

    private void push(Step s) {
        steps.subList(next, steps.size()).clear();
        steps.add(s);
        long chars = 0;
        for (Step x : steps) chars += x.before.length() + x.after.length();
        while (steps.size() > 1 && (steps.size() > MAX_STEPS || chars > MAX_CHARS)) {
            Step old = steps.remove(0);
            chars -= old.before.length() + old.after.length();
        }
        next = steps.size();
    }

    boolean canUndo() {
        return next > 0;
    }

    boolean canRedo() {
        return next < steps.size();
    }

    /** 1 段戻す（なければ null）。{@code now} は今の座標。 */
    State undo(RootLayout now) {
        endTyping();
        if (!canUndo()) return null;
        Step s = steps.get(--next);
        s.afterLayout = now;
        Map<String, String> back = null;
        if (s.match != null) {
            back = new HashMap<>();
            for (Map.Entry<String, String> e : s.match.entrySet()) back.put(e.getValue(), e.getKey());
        }
        return new State(s.before, s.beforeLayout.overlay(back == null ? now : now.rekey(back)));
    }

    State redo(RootLayout now) {
        endTyping();
        if (!canRedo()) return null;
        Step s = steps.get(next++);
        s.beforeLayout = now;
        return new State(s.after, s.afterLayout.overlay(s.match == null ? now : now.rekey(s.match)));
    }
}
