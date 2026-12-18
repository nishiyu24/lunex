package com.nishiyu.lunex.script.lang.decl;

import java.util.Locale;

/**
 * Lunex Script を動かすホストの種類（SCRIPT_LANGUAGE.md §7.3）。ホストごとに入口 {@code main} の形と、使える API が決まる。
 * 現行の Lua の VM（{@code VmKind}）との対応は {@code MACHINE → MACHINE}、{@code ENTITY → MOB と AI}、{@code CLIENT → SCREEN}。
 */
public enum HostKind {
    /** シンプルマシン・メインフレームのプログラム。プログラムを読み込んだときに 1 回 {@code main} を呼ぶ。 */
    MACHINE("void ()"),
    /** Lua 制御 BioMob（{@code mechanical}）の個別プログラム。グリッドの動作を {@code await} で待つ。 */
    MOB("Task (Mob mob)"),
    /** 種類ごとの共有 AI（PE-5）。新しい個体の初期化で 1 回 {@code main} を呼び、返した木を評価する。{@code await} は使わない。 */
    AI("Node (Mob mob)"),
    /** クライアントの画面スクリプト。 */
    SCREEN("void ()");

    private final String entry;

    HostKind(String entry) {
        this.entry = entry;
    }

    /** 入口 {@code main} の形（{@code Declarations.Builder#entry} に渡す）。 */
    public String entry() {
        return entry;
    }

    /** 文書・スナップショットで使う名前（{@code machine}・{@code mob}・{@code ai}・{@code screen}）。 */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
