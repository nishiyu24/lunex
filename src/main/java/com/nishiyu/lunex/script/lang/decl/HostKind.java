package com.nishiyu.lunex.script.lang.decl;

import java.util.Locale;

/**
 * Lunex Script を動かすホストの種類（DESIGN_PLAN.md B §7.3）。ホストごとに入口 {@code Main} の形とクラスの基底と、使える API が決まる。
 * エディタのページ（{@code VmKind}）との対応は {@code COMPUTER → COMPUTER}、{@code ENTITY → MOB と AI}。
 */
public enum HostKind {
    /** コンピューター・メインフレームのプログラム。プログラムを読み込んだときに 1 回 {@code Main} を呼ぶ。 */
    COMPUTER("void ()", "ComputerScript"),
    /** {@code mechanical} の BioMob の個別プログラム。グリッドの動作を {@code await} で待つ。 */
    MOB("Task (Mob mob)", "MobScript"),
    /** 種類ごとの共有 AI（PE-5）。新しい個体の初期化で 1 回 {@code Main} を呼び、返した木を評価する。{@code await} は使わない。 */
    AI("Node (Mob mob)", "AiScript"),
    /** クライアントの画面スクリプト。 */
    SCREEN("void ()", "ScreenScript");

    private final String entry;
    private final String baseClass;

    HostKind(String entry, String baseClass) {
        this.entry = entry;
        this.baseClass = baseClass;
    }

    /** 入口 {@code Main} の形（{@code Declarations.Builder#entry} に渡す）。 */
    public String entry() {
        return entry;
    }

    /** プログラムのクラスが継承する基底のクラス（PC-1。{@code public class Maid : AiScript}）。 */
    public String baseClass() {
        return baseClass;
    }

    /** 文書・スナップショットで使う名前（{@code machine}・{@code mob}・{@code ai}・{@code screen}）。 */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
