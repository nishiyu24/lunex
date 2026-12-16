package com.nishiyu.lunex.gametest.addon;

import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;

/** 拡張 MOD の Lua API の例（{@code gtaddon.ping}）。 */
public class GameTestAddonAPI {

    @LuaFunction(value = "受け取った文字列に pong: を付けて返します。", en = "Returns the given text prefixed with pong:.",
            args = {"str:text"}, rets = {"str:reply"})
    public String ping(String text) {
        return "pong:" + text;
    }
}
