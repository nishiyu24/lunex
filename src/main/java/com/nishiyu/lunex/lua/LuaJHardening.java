package com.nishiyu.lunex.lua;

import com.nishiyu.lunex.common.Lunex;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * LuaJ 3.0.1 のスレッド安全性の欠陥への対策。
 * <p>
 * {@code CoerceJavaToLua.COERCIONS} は同期されていない {@link HashMap} で、未登録クラスを coerce するたびに遅延 {@code put} される。
 * 複数の VM スレッド（マシン・BioMob・コルーチン）が同時に coerce すると、リサイズ中の {@code get(String.class)} が一瞬取りこぼし、
 * {@code String}/{@code Integer} の変換規則が「userdata 化」で恒久的に上書きされる（Lua 側で文字列・数値が userdata になる）。
 * <p>
 * {@code static final} のため差し替えはできないので、VM が動き出す前に単一スレッドで次を行う:
 * <ol>
 *   <li>よく使う型を事前に coerce してキャッシュを埋める</li>
 *   <li>テーブルを十分な容量まで拡張しておく（HashMap は縮小しないため、以後の遅延 put でリサイズが起きない）</li>
 * </ol>
 * リサイズが起きなければ既存エントリ（String など）は並行 put 中も常に到達可能で、
 * 失われ得るのは新規クラスのエントリのみ（再計算結果は同一なので無害）。
 */
public final class LuaJHardening {

    /** 予約するエントリ数。HashMap のしきい値（容量 × 0.75）がこれを超えるまでテーブルを拡張する。 */
    static final int RESERVED_ENTRIES = 3000;

    private static volatile boolean applied = false;

    private LuaJHardening() {
    }

    public static boolean isApplied() {
        return applied;
    }

    public static synchronized void apply() {
        if (applied) return;
        Map<Object, Object> coercions = coercionCache();

        // 1. よく使う戻り値型を事前登録（ここで put されるのは単一スレッド）
        Object[] samples = {
                "", 0, 0L, 0.0, 0.0f, (short) 0, (byte) 0, 'c', true,
                new int[0], new String[0], new Object[0], new byte[0],
                LuaValue.NIL, LuaValue.TRUE, LuaValue.FALSE, LuaValue.valueOf(0), LuaValue.valueOf(0.5), LuaValue.valueOf(""),
                new LuaTable(), new ArrayList<>(), new HashMap<>()
        };
        for (Object sample : samples) CoerceJavaToLua.coerce(sample);

        // 2. テーブルを事前拡張（ダミーキーを入れて取り除く。HashMap は縮小しない）
        if (coercions instanceof HashMap<Object, Object> map) {
            Object anyValue = map.get(String.class);
            List<Object> dummies = new ArrayList<>(RESERVED_ENTRIES);
            for (int i = 0; i < RESERVED_ENTRIES; i++) {
                Object key = new Object();
                dummies.add(key);
                map.put(key, anyValue);
            }
            for (Object key : dummies) map.remove(key);
        } else if (coercions != null) {
            Lunex.LOGGER.info("[LuaJHardening] COERCIONS is {}, skipping capacity reservation", coercions.getClass().getName());
        }
        applied = true;
    }

    /** {@code CoerceJavaToLua.COERCIONS}（取得できない場合は null）。 */
    @SuppressWarnings("unchecked")
    static Map<Object, Object> coercionCache() {
        try {
            Field f = CoerceJavaToLua.class.getDeclaredField("COERCIONS");
            f.setAccessible(true);
            return (Map<Object, Object>) f.get(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Lunex.LOGGER.warn("[LuaJHardening] Could not access LuaJ coercion cache; concurrent VMs may mis-coerce values", e);
            return null;
        }
    }
}
