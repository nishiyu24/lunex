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
 * @param key      ソースと、使う補助クラスの中身（同じなら読み直しても作り直さない。PC-7b）
 * @param program  命令列
 * @param natives  関数の結び付け（全定義で同じもの）
 * @param version  読み込みの通し番号。内容が変わった定義を読み込むたびに増え、個体はこれで世代交代に気付く
 */
public record AiDefinition(String id, String origin, String source, String key, CompiledProgram program, Natives natives, long version) {

    public static final String DATAPACK = "datapack";
    public static final String WORLD = "world";

    /** 補助クラスのフォルダ（{@code lunex_ai/lib/}）。この中のファイルは AI の定義ではなく、同じ名前空間の定義が使う（PC-7b）。 */
    public static final String LIBRARY_FOLDER = "lib/";

    /** 補助クラスの ID（{@code mymod:lib/target_rules}）か。 */
    public static boolean isLibrary(String id) {
        return id.startsWith(LIBRARY_FOLDER, id.indexOf(':') + 1);
    }

    /** プログラムの ID（実行内容のハッシュ。コメント・書式・ローカル変数の名前だけの違いでは変わらない）。 */
    public String programId() {
        return program.id();
    }
}
