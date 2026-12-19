package com.nishiyu.lunex.script.lang.run;

/**
 * ホスト・標準の関数を値として渡したもの（{@code later(Console.WriteLine)}・{@code xs.ForEach(ys.Add)}）。
 * {@code receiver} が null なら一番外側の関数、{@link Namespace} なら API の入れ物の関数、それ以外はその値の項目。
 */
public record MethodRef(Object receiver, String name) {
}
