package com.nishiyu.lunex.script.lang.check;

import com.nishiyu.lunex.script.lang.syntax.Ast.Expr;
import com.nishiyu.lunex.script.lang.syntax.Ast.NamedArg;
import com.nishiyu.lunex.script.lang.syntax.Ast.Node;
import com.nishiyu.lunex.script.lang.types.Type;

import java.util.ArrayList;
import java.util.List;

/**
 * 実引数を関数の引数に割り当てる（PC-3 の名前付き引数。C# と同じ規則の部分集合）。検査器とコンパイラーが同じ規則を使う。
 *
 * <ul>
 *   <li>位置の引数を前に、名前付き引数（{@code speed: 1.2}）を後ろに書く。名前付き引数の後の位置の引数は誤り
 *       （C# 7.2 は位置が合えば許すが、Lunex は書き方を 1 つにする）</li>
 *   <li>名前付き引数は宣言の引数の名前で渡し先を決める。{@code params} の引数は名前で渡せない</li>
 *   <li>省けない引数がすべてそろっていること。同じ引数を 2 回渡さないこと</li>
 * </ul>
 *
 * <p>割り当ての結果は「置き場所」（{@link Result#slots}）で表す。位置の引数 {@code i} は {@code i}、名前付き引数は宣言の番号。
 * 実行時の引数の並びは置き場所の順で、間の省いた引数は「省いた」印（{@code Values.UNSET}）になる。値は書いた順に評価する。
 */
public final class Arguments {

    private Arguments() {
    }

    /** 割り当ての誤り。 */
    public enum Problem {
        /** 名前付き引数の後の位置の引数。 */
        ORDER,
        /** 宣言にない名前。 */
        UNKNOWN,
        /** 同じ引数を 2 回渡した。 */
        DUPLICATE,
        /** 省けない引数がない（名前付き引数を使ったとき）。 */
        MISSING,
        /** 引数の数が合わない（位置の引数だけのとき）。 */
        COUNT
    }

    /** 誤り 1 つ。{@code at} は診断の位置、{@code name} は引数の名前（{@link Problem#COUNT}・{@link Problem#ORDER} は null）。 */
    public record Issue(Problem problem, Node at, String name) {
    }

    /**
     * 割り当ての結果。{@code slots[i]} は実引数 {@code i} の置き場所（割り当てられなければ -1）。{@code length} は実行時に渡す
     * 引数の数（最後の置き場所 + 1）。{@code issues} が空なら呼べる。
     */
    public record Result(int[] slots, int length, List<Issue> issues, boolean named) {
        public boolean ok() {
            return issues.isEmpty();
        }

        /** 置き場所が書いた順に 0, 1, 2… と並ぶ（並べ替えも省いた引数の印も要らない）。 */
        public boolean inOrder() {
            if (length != slots.length) return false;
            for (int i = 0; i < slots.length; i++) if (slots[i] != i) return false;
            return true;
        }
    }

    /** 名前付き引数なら中身、そうでなければそのまま。 */
    public static Expr value(Expr arg) {
        return arg instanceof NamedArg n ? n.value : arg;
    }

    /** 名前付き引数を含むか。 */
    public static boolean hasNamed(List<Expr> args) {
        for (Expr a : args) if (a instanceof NamedArg) return true;
        return false;
    }

    /** 置き場所 {@code slot} の引数の型（{@code params} の残りなら要素の型）。範囲外なら null。 */
    public static Type paramType(Type.Function f, int slot) {
        return slot < 0 ? null : f.paramTypeAt(slot);
    }

    public static Result bind(Type.Function f, List<Expr> args) {
        List<Type.Param> params = f.params();
        int n = args.size();
        int[] slots = new int[n];
        boolean[] filled = new boolean[params.size()];
        List<Issue> issues = new ArrayList<>();
        boolean sawNamed = false;
        boolean tooMany = false;
        int length = 0;
        for (int i = 0; i < n; i++) {
            Expr arg = args.get(i);
            if (arg instanceof NamedArg na) {
                sawNamed = true;
                int idx = -1;
                for (int p = 0; p < params.size(); p++) {
                    if (!params.get(p).rest() && na.name.name.equals(params.get(p).name())) {
                        idx = p;
                        break;
                    }
                }
                slots[i] = -1;
                if (idx < 0) {
                    issues.add(new Issue(Problem.UNKNOWN, na.name, na.name.name));
                } else if (filled[idx]) {
                    issues.add(new Issue(Problem.DUPLICATE, na.name, na.name.name));
                } else {
                    filled[idx] = true;
                    slots[i] = idx;
                    length = Math.max(length, idx + 1);
                }
                continue;
            }
            if (sawNamed) {
                issues.add(new Issue(Problem.ORDER, arg, null));
                slots[i] = -1;
                continue;
            }
            slots[i] = i;
            if (i < params.size() && !params.get(i).rest()) {
                filled[i] = true;
            } else if (!f.hasRest()) {
                tooMany = true;
                slots[i] = -1;
                continue;
            }
            length = Math.max(length, i + 1);
        }
        boolean missing = false;
        for (int p = 0; p < params.size(); p++) {
            Type.Param param = params.get(p);
            if (param.optional() || param.rest() || filled[p]) continue;
            if (sawNamed) issues.add(new Issue(Problem.MISSING, null, param.name()));
            else missing = true;
        }
        if (tooMany || missing) issues.add(new Issue(Problem.COUNT, null, null));
        return new Result(slots, length, List.copyOf(issues), sawNamed);
    }
}
