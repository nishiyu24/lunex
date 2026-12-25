package com.nishiyu.lunex.script.lang.decl;

/**
 * 機能（コンピューターの部品）とは別に、ホストが与える権限（DESIGN_PLAN.md B §7.3）。権限のない API は宣言に現れず（型検査で未宣言）、
 * 実行時も関数が結び付かないので読み込みを拒む（{@code ScriptInstance.LinkException}）。
 */
public enum Permission {
    /** ゲームの外のネットワーク（{@code http}）。 */
    NETWORK,
    /** コンピューターのファイル（{@code fs}）。 */
    FILE,
    /** サーバーのコマンド（{@code commands}）。 */
    COMMAND,
    /** 近くの人のチャット（{@code ChatReceived}。PH-3）。 */
    CHAT
}
