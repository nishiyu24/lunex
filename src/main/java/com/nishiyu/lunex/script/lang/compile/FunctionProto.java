package com.nishiyu.lunex.script.lang.compile;

import com.nishiyu.lunex.script.lang.Span;

/**
 * 関数 1 つ分の不変の命令列（関数宣言・ラムダ・一番外側の初期化）。同じプログラムを使う全個体で共有する。
 *
 * <p>{@code spans} は命令ごとのソースの範囲（実行時の誤りの位置）。プログラムの ID には含めない
 * （コメントや書式だけの変更で、保存した実行位置が無効にならないように）。
 */
public final class FunctionProto {

    /** プログラムの中の番号（保存した実行状態はこの番号で関数を指す）。 */
    public final int index;
    /** 診断用の名前（ラムダは {@code <lambda>}）。 */
    public final String name;
    public final int paramCount;
    public final boolean async;
    public final int localCount;
    public final int captureCount;
    public final int[] code;
    final Span[] spans;

    FunctionProto(int index, String name, int paramCount, boolean async, int localCount, int captureCount, int[] code, Span[] spans) {
        this.index = index;
        this.name = name;
        this.paramCount = paramCount;
        this.async = async;
        this.localCount = localCount;
        this.captureCount = captureCount;
        this.code = code;
        this.spans = spans;
    }

    /** {@code pc} の命令（またはそれより前で最も近い命令）のソースの範囲。 */
    public Span spanAt(int pc) {
        for (int i = Math.min(pc, spans.length - 1); i >= 0; i--) {
            if (spans[i] != null) return spans[i];
        }
        return Span.NONE;
    }

    @Override
    public String toString() {
        return "fn#" + index + " " + name;
    }
}
