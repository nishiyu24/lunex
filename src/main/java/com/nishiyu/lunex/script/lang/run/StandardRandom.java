package com.nishiyu.lunex.script.lang.run;

/**
 * {@code Random.Shared}（C# の {@code System.Random.Shared}）の値。乱数の状態は個体ごと（{@link ScriptInstance} が持ち、保存される）。
 * ゲームの値と同じく型と識別子で保存し、復元ではホストに尋ねずにこの値に戻す。
 */
enum StandardRandom implements HostValue {
    SHARED;

    static final String TYPE = "Random";

    @Override
    public String hostType() {
        return TYPE;
    }

    @Override
    public String hostId() {
        return "shared";
    }
}
