package com.nishiyu.lunex.lua;

import org.junit.jupiter.api.Test;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * LuaJ の変換キャッシュ（CoerceJavaToLua.COERCIONS）が、多数の VM スレッドからの同時アクセスでも
 * String / 数値の変換規則を失わないことを確認する。
 */
class LuaJHardeningTest {

    @Test
    void stringAndNumbersStayPrimitiveUnderConcurrentCacheGrowth() throws Exception {
        LuaJHardening.apply();
        assertTrue(LuaJHardening.isApplied());
        Map<Object, Object> cache = LuaJHardening.coercionCache();
        assertNotNull(cache, "リフレクションで COERCIONS へアクセスできる");
        Object stringRule = cache.get(String.class);
        Object intRule = cache.get(Integer.class);
        assertNotNull(stringRule);

        int writers = 8, readers = 8, keysPerWriter = 300; // 計 2,400 < 予約 3,000
        ExecutorService pool = Executors.newFixedThreadPool(writers + readers);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wrong = new AtomicInteger();
        List<Object> inserted = java.util.Collections.synchronizedList(new ArrayList<>());

        for (int w = 0; w < writers; w++) {
            pool.submit(() -> {
                start.await();
                // LuaJ の遅延 put と同じ操作（未登録キーの追加）を並行に行う
                for (int i = 0; i < keysPerWriter; i++) {
                    Object key = new Object();
                    inserted.add(key);
                    cache.put(key, cache.get(Object.class));
                }
                return null;
            });
        }
        for (int r = 0; r < readers; r++) {
            pool.submit(() -> {
                start.await();
                for (int i = 0; i < 20_000; i++) {
                    if (!CoerceJavaToLua.coerce("abc").isstring() || !CoerceJavaToLua.coerce(16000).isnumber()) {
                        wrong.incrementAndGet();
                    }
                }
                return null;
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS));
        for (Object key : inserted) cache.remove(key);

        assertEquals(0, wrong.get(), "String/Integer が userdata として変換された回数");
        // HashMap.size は非同期 put で数え漏れ得る（LuaJ 自体と同じ挙動）ため検証しない。変換規則そのものが保たれていること:
        assertSame(stringRule, cache.get(String.class), "String の変換規則が置き換わっていない");
        assertSame(intRule, cache.get(Integer.class), "Integer の変換規則が置き換わっていない");
        assertEquals(LuaValue.valueOf("abc"), CoerceJavaToLua.coerce("abc"));
        assertEquals(16000, CoerceJavaToLua.coerce(16000).toint());
    }

    @Test
    void applyIsIdempotent() {
        LuaJHardening.apply();
        LuaJHardening.apply();
        assertTrue(CoerceJavaToLua.coerce("x").isstring());
    }
}
