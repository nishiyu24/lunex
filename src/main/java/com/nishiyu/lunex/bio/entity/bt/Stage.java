package com.nishiyu.lunex.bio.entity.bt;

/**
 * 木の段（COMPILATION_SPEC §10.5 PT・決定 LM）。モブの木の根は、上の段ほど優先する {@code priority} で、
 * 上の段が成り立てば下の段の実行中の行動を中断する（例: 敵が来たら伐採を中断して戦い、倒したら伐採に戻る）。
 * <p>
 * 同じ段に複数のビヘイビアがあれば、モブに選んだ順に優先する。{@link #AMBIENT} だけは根の外で毎 tick 並行に動く
 * （松明置きのように、移動を伴わず他の行動を妨げない行動のため。§10.5 PT の逸脱）。
 */
public enum Stage {
    /** Java から載せた木（{@code MobBrain.setScriptTree}。アドオンと試験用）。 */
    SCRIPT,
    /** Lunex Script の共有 AI（PE-5。{@code lunex_ai} の定義）。ビヘイビアの段より優先し、失敗・何もしないときはビヘイビアの段が動く。 */
    AI,
    /** 身を守る（逃げる・消火）。 */
    SURVIVAL,
    /** 戦う。 */
    COMBAT,
    /** 仕事（伐採・収集・釣りなど）。 */
    WORK,
    /** プレイヤーに付いて行く。 */
    FOLLOW,
    /** 手が空いたとき（歩き回る・見回す）。 */
    IDLE,
    /** 根の外で毎 tick 並行に動く。移動・採掘を使わない行動だけを置く。 */
    AMBIENT
}
