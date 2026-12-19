package com.nishiyu.lunex.network.web;

import java.util.Locale;

/**
 * エディタのページの種別（マシンのページとエンティティのページ）。WebSocket のセッションが保持し、
 * 補完と検査のホスト（{@code EditorSession.Kind}）と、結び付ける対象を選ぶ。
 */
public enum VmKind {
    /** シンプルマシン・メインフレーム（Lunex Script のホスト {@code machine}）。 */
    MACHINE,
    /** BioMob（個別プログラム {@code mob} と共有 AI {@code ai}）。 */
    ENTITY;

    /** WebSocket セッション・エディタで使う名前（{@code machine} / {@code entity}）。 */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
