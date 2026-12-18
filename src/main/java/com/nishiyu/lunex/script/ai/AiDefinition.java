package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.run.Natives;

/**
 * 共有 AI の定義 1 件（PE-5）。命令列（{@link #program}）と関数の結び付け（{@link #natives}）は、この定義を使うすべての個体で共有する。
 * 個体ごとに持つのは変数・条件の値・行動の要求だけ（{@link AiAgent}）。
 *
 * @param id       AI の ID（{@code mymod:maid}・ワールドのフォルダなら {@code world:maid}）
 * @param origin   置き場所（{@code datapack}・{@code world}・{@code test}）
 * @param source   ソース（正規形とは限らない）
 * @param program  命令列
 * @param natives  関数の結び付け（全定義で同じもの）
 * @param version  読み込みの通し番号。内容が変わった定義を読み込むたびに増え、個体はこれで世代交代に気付く
 */
public record AiDefinition(String id, String origin, String source, CompiledProgram program, Natives natives, long version) {

    public static final String DATAPACK = "datapack";
    public static final String WORLD = "world";

    /** プログラムの ID（実行内容のハッシュ。コメント・書式・ローカル変数の名前だけの違いでは変わらない）。 */
    public String programId() {
        return program.id();
    }
}
