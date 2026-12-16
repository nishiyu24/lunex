package com.nishiyu.lunex.lua;

import java.util.Locale;

/**
 * Lua VM の種別（COMPILATION_SPEC §10.5 PX）。VM と WebSocket セッションが保持し、
 * Lua モジュール・イベント・エディタカタログの対象を選ぶ（旧 {@code vmId} の接頭辞判定を置き換える）。
 * P3 で Sealed ランナー用の {@code SEALED} を追加する。
 */
public enum VmKind {
    /** シンプルマシン・メインフレームの VM（{@link CoreMachineServerLuaVM}）。 */
    MACHINE,
    /** Lua 制御 BioMob の VM（{@link EntityServerLuaVM}）。 */
    ENTITY,
    /** クライアントの画面スクリプト（{@code ClientScriptManager}）。 */
    CLIENT;

    /** WebSocket セッション・エディタで使う名前（{@code machine} / {@code entity} / {@code client}）。 */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
