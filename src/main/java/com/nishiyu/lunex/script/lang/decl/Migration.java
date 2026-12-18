package com.nishiyu.lunex.script.lang.decl;

import java.util.Objects;

/**
 * 現行の Lua の公開項目 1 つの移行先（SCRIPT_LANGUAGE.md §7.1 の対応表の 1 行）。
 *
 * <p>{@code lua} は {@code <VM>/<種類>:<名前>}（{@code machine/fn:http.get}・{@code entity/event:hurt}・{@code machine/global:pcall}・
 * {@code machine/const:Direction.UP}）。種類は {@code fn}（関数）・{@code const}（定数）・{@code event}（イベントのリスナー名）・
 * {@code global}（グローバル名）。{@code target} は移行先の名前（{@code http.get}・{@code Mob.forward}・{@code on("tick")}）で、
 * ないときは {@code alternative} に書き方を示す。
 */
public record Migration(String lua, Status status, String target, String reason, String alternative) {

    /** 互換性の分類。 */
    public enum Status {
        /** 名前・引数・戻り値の形が同じ（数は int か double に、表は型の付いた値になる）。 */
        SAME("同等"),
        /** 名前・型・呼び方のどれかが変わる。理由と、移行先または書き方を添える。 */
        CHANGED("変更"),
        /** 移さない。理由と、代わりの手段の有無を添える。 */
        REMOVED("廃止");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public Migration {
        Objects.requireNonNull(lua, "lua");
        Objects.requireNonNull(status, "status");
        if (!lua.matches("(machine|entity|client)/(fn|const|event|global):.+")) {
            throw new IllegalArgumentException("Lua の項目の書き方が違う（<VM>/<種類>:<名前>）: " + lua);
        }
        reason = reason == null ? "" : reason;
        alternative = alternative == null ? "" : alternative;
        if (status != Status.SAME && reason.isBlank()) throw new IllegalArgumentException(lua + ": 変更・廃止には理由が要る");
        if (status == Status.CHANGED && (target == null || target.isBlank()) && alternative.isBlank()) {
            throw new IllegalArgumentException(lua + ": 変更には移行先か書き方が要る");
        }
        if (status == Status.SAME && (target == null || target.isBlank())) throw new IllegalArgumentException(lua + ": 同等には移行先が要る");
    }

    /** Lua の VM の名前（{@code machine}・{@code entity}・{@code client}）。 */
    public String vm() {
        return lua.substring(0, lua.indexOf('/'));
    }

    /** 種類（{@code fn}・{@code const}・{@code event}・{@code global}）。 */
    public String kind() {
        return lua.substring(lua.indexOf('/') + 1, lua.indexOf(':'));
    }

    /** 名前（{@code http.get}）。 */
    public String name() {
        return lua.substring(lua.indexOf(':') + 1);
    }

    public static String key(String vm, String kind, String name) {
        return vm + "/" + kind + ":" + name;
    }
}
