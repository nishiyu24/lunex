package com.nishiyu.lunex.lua;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaString;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.JsePlatform;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 文字列のメタテーブル（JVM 全体で 1 つ）の初期化順の回帰テスト。
 * JVM で最初に作られた VM が {@code StringLib} より先に空のメタテーブルを作ると、
 * 以後すべての VM で {@code s:find(...)} が「attempt to index ? (a string value)」になっていた（実機確認で判明）。
 */
class StringMetatableTest {

    private LuaValue saved;

    @BeforeEach
    void simulateFreshJvm() {
        saved = LuaString.s_metatable;
        LuaString.s_metatable = null; // まだ誰も StringLib を読み込んでいない状態
    }

    @AfterEach
    void restore() {
        LuaString.s_metatable = saved;
    }

    @Test
    void stringMethodsWorkWhenTheVmInitializesFirst() {
        BaseLuaVM.injectStringMetatable(); // VM のコンストラクタが StringLib より先に呼ぶ
        Globals g = JsePlatform.standardGlobals(); // その後でサンドボックスを作る
        assertEquals(1, g.load("return ('pong:x'):find('pong', 1, true)").call().toint());
        assertEquals("ABC", g.load("return ('abc'):upper()").call().tojstring());
        assertEquals("ab", g.load("return 'a' + 'b'").call().tojstring(), "連結の __add も残る");
    }

    @Test
    void anIndexlessMetatableIsRepaired() {
        LuaString.s_metatable = new LuaTable(); // 旧実装が作っていた __index のないメタテーブル
        BaseLuaVM.injectStringMetatable();
        Globals g = JsePlatform.standardGlobals();
        assertEquals("b", g.load("return ('abc'):sub(2, 2)").call().tojstring());
    }
}
