package com.nishiyu.lunex.bio.entity.bt;

import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

/**
 * モブへの直接の通知（COMPILATION_SPEC §10.5 PE-2）。被害・クリック・命令は見回りを待たずに木を起こす。
 * 評価の最中に届いた通知は次の tick の評価に回す。
 *
 * @param kind   種類
 * @param tick   受け付けた時刻（モブの tickCount）
 * @param source 相手（攻撃した・クリックしたエンティティ。命令では null）
 * @param detail 補足（命令の名前など）
 */
public record MobEvent(Kind kind, int tick, @Nullable Entity source, String detail) {

    public enum Kind {
        /** 被害を受けた。 */
        HURT,
        /** プレイヤーにクリックされた。 */
        INTERACT,
        /** プログラムなどからの命令（木の差し替え・記憶の書き換え・移動の指示）。 */
        COMMAND,
        /** Lunex Script の AI の条件の値が変わった（PE-5。並列の区間の後に届く）。 */
        SCRIPT
    }
}
