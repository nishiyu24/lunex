package com.nishiyu.lunex.script.lang.run;

/**
 * ホストが渡すゲームの値（{@code Entity}・{@code Mob} など）。スクリプトは実体を直接持たず、安定した識別子で比べる。
 * 保存するのは {@link #hostType()} と {@link #hostId()} だけで、復元時に {@link ScriptHost#resolve} で解決し直す。
 */
public interface HostValue {

    /** 宣言の型の名前（{@code Mob}）。この型と親の型からホストの関数を探す。 */
    String hostType();

    /** 安定した識別子（エンティティなら UUID）。{@code ==} はこれで比べる。 */
    String hostId();
}
