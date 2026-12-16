package com.nishiyu.lunex.lua;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.lua.LuaModuleSpec.ApiBinding;
import com.nishiyu.lunex.lua.LuaModuleSpec.Binding;
import com.nishiyu.lunex.lua.LuaModuleSpec.ConstantsBinding;
import com.nishiyu.lunex.lua.LuaModuleSpec.Context;
import com.nishiyu.lunex.lua.LuaModuleSpec.CustomBinding;
import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import org.jetbrains.annotations.Nullable;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Lua モジュール台帳（{@link LuaModuleSpec}）から VM へ API を注入する唯一の実装（COMPILATION_SPEC §10.5 PX・決定 LJ）。
 * <p>
 * 旧 {@code ServerLuaVM#registerAPI}・{@code EntityServerLuaVM#registerAPI}（複製）・{@code ClientScriptManager#injectAPI} を統合した。
 * 予約グローバル名（ユーザーメモリの保存・復元から除外する名前）も台帳とイベント宣言から派生させる。
 */
public final class LuaBinder {

    private static final Map<VmKind, Set<String>> RESERVED = new ConcurrentHashMap<>();
    private static final Map<String, String> PRELUDE_SOURCES = new ConcurrentHashMap<>();

    private LuaBinder() {
    }

    /** VM 種別に適用されるモジュール（レジストリ順）。 */
    public static List<LuaModuleSpec> modulesFor(VmKind kind) {
        List<LuaModuleSpec> out = new ArrayList<>();
        for (LuaModuleSpec spec : ModRegistries.LUA_MODULE_REGISTRY) if (spec.appliesTo(kind)) out.add(spec);
        return out;
    }

    /** VM 種別に適用されるイベント（レジストリ順）。 */
    public static List<LuaEventSpec> eventsFor(VmKind kind) {
        List<LuaEventSpec> out = new ArrayList<>();
        for (LuaEventSpec spec : ModRegistries.LUA_EVENT_REGISTRY) if (spec.appliesTo(kind)) out.add(spec);
        return out;
    }

    /**
     * モジュールのグローバルを注入する。
     *
     * @param available 利用可能か（必要機能を満たすか）。満たさないモジュールのグローバルには無効化テーブルを置く
     * @param onMissing 無効化テーブルの関数が呼ばれたときの通知（null なら何もしない）
     */
    public static void install(LuaTable target, VmKind kind, Context ctx, Predicate<LuaModuleSpec> available,
                               @Nullable Consumer<String> onMissing) {
        for (LuaModuleSpec spec : modulesFor(kind)) {
            boolean ok = available.test(spec);
            for (Binding b : spec.bindings()) {
                if (!ok) {
                    if (!b.global().isEmpty()) setPath(target, b.global(), disabledTable(onMissing));
                    continue;
                }
                switch (b) {
                    case ApiBinding api -> bindObject(target, api.global(), api.factory().create(ctx));
                    case ConstantsBinding c -> setPath(target, c.global(), LuaModuleSpec.constantsTable(c));
                    case CustomBinding c -> setPath(target, c.global(), c.installer().create(ctx));
                }
            }
        }
    }

    /** 利用可能なモジュールの Lua 前処理スクリプトを順に実行する（プログラム実行モードの VM だけが呼ぶ）。 */
    public static void runPreludes(Globals globals, VmKind kind, Predicate<LuaModuleSpec> available) {
        List<LuaModuleSpec> specs = new ArrayList<>();
        for (LuaModuleSpec spec : modulesFor(kind)) if (spec.prelude() != null && available.test(spec)) specs.add(spec);
        specs.sort(Comparator.comparingInt(s -> s.prelude().order())); // 安定ソート: 同順はレジストリ順
        for (LuaModuleSpec spec : specs) {
            String path = spec.prelude().resourcePath();
            String source = preludeSource(path);
            if (source == null) {
                Lunex.LOGGER.error("[Lua] 前処理スクリプトが見つかりません: {}", path);
                continue;
            }
            globals.load(source, path.substring(path.lastIndexOf('/') + 1)).call();
        }
    }

    @Nullable
    public static String preludeSource(String path) {
        String cached = PRELUDE_SOURCES.get(path);
        if (cached != null) return cached;
        try (InputStream is = Lunex.class.getResourceAsStream(path)) {
            if (is == null) return null;
            String s = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            PRELUDE_SOURCES.put(path, s);
            return s;
        } catch (IOException e) {
            Lunex.LOGGER.error("[Lua] 前処理スクリプトの読み込みに失敗: {}", path, e);
            return null;
        }
    }

    /** 条件を満たすモジュールの API グローバル名（表示用。宣言順）。 */
    public static List<String> apiGlobals(VmKind kind, Predicate<LuaModuleSpec> filter) {
        List<String> out = new ArrayList<>();
        for (LuaModuleSpec spec : modulesFor(kind)) {
            if (!filter.test(spec)) continue;
            for (Binding b : spec.bindings()) if (b instanceof ApiBinding api && !api.global().isEmpty()) out.add(api.global());
        }
        return out;
    }

    /**
     * 予約グローバル名（モジュールのグローバル・前処理スクリプトが定義する名前・イベントのハンドラ名）。
     * レジストリ凍結後は変わらないため VM 種別ごとにキャッシュする。
     */
    public static Set<String> reservedGlobals(VmKind kind) {
        return RESERVED.computeIfAbsent(kind, k -> {
            Set<String> out = new TreeSet<>();
            for (LuaModuleSpec spec : modulesFor(k)) out.addAll(spec.globals());
            for (LuaEventSpec ev : eventsFor(k)) out.add(ev.handlerName());
            return Collections.unmodifiableSet(out);
        });
    }

    /**
     * Java オブジェクトの {@link LuaFunction} 付きメソッドを Lua テーブルとして結び付ける。
     * {@code namespace} は {@code "a.b"} のような入れ子も可。既存のテーブルがあれば関数を追記する。空なら {@code target} 直下へ展開する。
     */
    public static void bindObject(LuaTable target, String namespace, Object api) {
        LuaValue coerced = CoerceJavaToLua.coerce(api);
        LuaTable apiTable = new LuaTable();
        for (Method m : api.getClass().getDeclaredMethods()) {
            if (!m.isAnnotationPresent(LuaFunction.class)) continue;
            LuaValue method = coerced.get(m.getName());
            apiTable.set(m.getName(), new VarArgFunction() {
                @Override
                public Varargs invoke(Varargs args) {
                    int n = args.narg();
                    LuaValue[] combined = new LuaValue[n + 1];
                    combined[0] = coerced;
                    for (int i = 0; i < n; i++) combined[i + 1] = args.arg(i + 1);
                    try {
                        return method.invoke(LuaValue.varargsOf(combined));
                    } catch (LuaError e) {
                        // Java 側が投げた LuaError は LuaJ が "vm error: …" で包む。元の文（部品名・引数名を含む）をそのまま返す
                        if (e.getCause() instanceof LuaError inner) throw inner;
                        throw e;
                    }
                }
            });
        }
        if (namespace == null || namespace.isEmpty()) {
            for (LuaValue key : apiTable.keys()) target.set(key, apiTable.get(key));
            return;
        }
        LuaValue existing = getPath(target, namespace);
        if (existing.istable()) {
            LuaTable ex = (LuaTable) existing;
            for (LuaValue key : apiTable.keys()) ex.set(key, apiTable.get(key));
        } else {
            setPath(target, namespace, apiTable);
        }
    }

    private static LuaValue getPath(LuaTable target, String path) {
        LuaValue current = target;
        for (String part : path.split("\\.")) {
            if (!current.istable()) return LuaValue.NIL;
            current = current.get(part);
        }
        return current;
    }

    private static void setPath(LuaTable target, String path, LuaValue value) {
        String[] parts = path.split("\\.");
        LuaValue current = target;
        for (int i = 0; i < parts.length - 1; i++) {
            LuaValue next = current.get(parts[i]);
            if (next.isnil()) {
                next = new LuaTable();
                current.set(parts[i], next);
            }
            current = next;
        }
        current.set(parts[parts.length - 1], value);
    }

    /** 必要機能を満たさないモジュールの代わりに置くテーブル。どの関数を呼んでもエラーにせず「not found」を通知する。 */
    private static LuaTable disabledTable(@Nullable Consumer<String> onMissing) {
        LuaTable disabled = new LuaTable();
        LuaTable mt = new LuaTable();
        mt.set(LuaValue.INDEX, new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return new VarArgFunction() {
                    @Override
                    public Varargs invoke(Varargs inner) {
                        if (onMissing != null) onMissing.accept("not found");
                        return LuaValue.NIL;
                    }
                };
            }
        });
        disabled.setmetatable(mt);
        return disabled;
    }
}
