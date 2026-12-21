package com.nishiyu.lunex.script.lang.compile;

import com.nishiyu.lunex.script.lang.Span;

import java.util.List;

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
    /** 誤りを受ける所（内側の try が先。PC-6g）。 */
    public final List<Handler> handlers;

    /**
     * {@code [start, end)} の命令で起きた誤りを受ける所。
     *
     * @param type   受ける例外の型（{@code finally} なら null）
     * @param filter {@code when} の条件の位置（なければ -1）。例外を積んで始まり、{@link Op#END_FILTER} で終わる
     * @param target catch・finally の頭の位置（catch は例外を積んで始まる）
     * @param slot   finally なら、巻き戻しの状態を置く局所変数（catch なら -1）
     * @param awaits 中で {@code await} する finally か。C# のコンパイラは、これを「例外をすべて受け、finally を動かしてから投げ直す」形にするので、
     *               外側の catch の {@code when} は finally の後で調べる
     */
    public record Handler(int start, int end, String type, int filter, int target, int slot, boolean awaits) {
        public boolean isFinally() {
            return slot >= 0;
        }

        public boolean covers(int pc) {
            return start <= pc && pc < end;
        }
    }

    FunctionProto(int index, String name, int paramCount, boolean async, int localCount, int captureCount, int[] code, Span[] spans,
                  List<Handler> handlers) {
        this.handlers = List.copyOf(handlers);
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
