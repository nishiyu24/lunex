package com.nishiyu.lunex.script.lang.edit;

import com.nishiyu.lunex.script.lang.decl.BlockForm;

import java.util.List;

/**
 * ブロックのラベルの見せ方（PK-1。DESIGN_PLAN.md B §8.7）。{@link BlockView.View#rows} はいつもコードの形で、ラベルはその<b>並べ替え</b>。
 * 欄・変数の札・文の並びは {@link Ref} で {@code rows} の部品を指すだけなので、どちらの見せ方でも同じ欄を触る
 * （ラベルから文字を作ることはない）。
 *
 * <p>{@code rows} にあってラベルにない欄は、ラベルの言葉が意味を表している（{@code for (int i = 0; i < 3; i++)} の {@code i++} など）。
 * 描く側は、見えない部品に付いた診断を、見えている最も近い外側のブロックに出す。
 *
 * @param receiver 受け手の式のブロック（{@link Receiver} の所に置く。{@code rows} では名前の一部なので別に持つ。なければ null）
 * @param ja       日本語の行
 * @param en       英語の行（欄は同じ。順は違ってよい）
 * @param details  「詳しい設定」に出す、省いた引数
 */
public record BlockCaption(BlockView.View receiver, List<List<Piece>> ja, List<List<Piece>> en, List<BlockForm.Arg> details) {

    public BlockCaption {
        ja = ja.stream().map(List::copyOf).toList();
        en = en.stream().map(List::copyOf).toList();
        details = List.copyOf(details);
    }

    public sealed interface Piece permits Words, Ref, Receiver, Default {
    }

    /** 言葉。 */
    public record Words(String text) implements Piece {
    }

    /**
     * {@code rows} の部品。{@code path} は {@code [行, 位置]} の並びで、2 つ目からは欄の中のブロックの {@code rows} の位置
     * （{@code [0, 2, 0, 1]} は、0 行目の 2 番目の欄にあるブロックの、0 行目の 1 番目）。
     */
    public record Ref(List<Integer> path) implements Piece {
        public Ref {
            path = List.copyOf(path);
        }
    }

    /** 受け手の欄（{@link BlockCaption#receiver}）。 */
    public record Receiver() implements Piece {
    }

    /** 省いた引数の既定値（薄く見せる。欄ではない）。 */
    public record Default(String name, String type, String value) implements Piece {
    }

    public List<List<Piece>> lines(boolean japanese) {
        return japanese ? ja : en;
    }

    /** {@code view} の部品を取り出す。 */
    public static BlockView.Part resolve(BlockView.View view, Ref ref) {
        List<Integer> p = ref.path();
        BlockView.View v = view;
        for (int i = 0; ; i += 2) {
            BlockView.Part part = v.rows().get(p.get(i)).get(p.get(i + 1));
            if (i + 2 == p.size()) return part;
            v = ((BlockView.Slot) part).child();
        }
    }
}
