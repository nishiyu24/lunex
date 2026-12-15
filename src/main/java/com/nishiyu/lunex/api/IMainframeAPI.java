package com.nishiyu.lunex.api;

import com.nishiyu.lunex.lua.ServerLuaVM;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LUNEXのLua VMに登録されるAPIのひな型インターフェース。
 * アドオンで独自のLua APIを追加する場合は、このインターフェースを実装し、
 * {@link LuaAPIRegistry} に登録してください。
 */
public interface IMainframeAPI {
    /**
     * Luaスクリプトから呼び出す際の名前空間 (例: "fs", "net", "inventory")。
     * MainframeConstants で定義された API_xxx 定数の使用を推奨します。
     */
    String getNamespace();

    /**
     * このAPIを使用するために必要なメインフレームコンポーネントの機能名(Feature)。
     * MainframeConstants で定義された FEATURE_xxx を指定します。
     * 空文字 ("") を返した場合は、コンポーネント構成に依存せず常に利用可能になります。
     */
    String getRequiredFeature();

    /**
     * APIインスタンスを初期化して返します（VM生成・再構築ごとに呼ばれます）。
     */
    Object createInstance(ServerLuaVM vm);

    /**
     * Lua API (IMainframeAPI) を管理する公開レジストリ。
     * MODの初期化フェーズ (FMLCommonSetupEvent等) でアドオンから登録を行います。
     */
    class LuaAPIRegistry {
        // マルチスレッドでの安全な登録を保証
        private static final Map<String, IMainframeAPI> REGISTRY = new ConcurrentHashMap<>();

        /**
         * 独自のLua APIを登録します。名前空間が重複した場合は上書きされます。
         */
        public static void register(IMainframeAPI api) {
            REGISTRY.put(api.getNamespace(), api);
        }

        public static Map<String, IMainframeAPI> getAll() {
            return REGISTRY;
        }

        public static Object createAPI(String namespace, ServerLuaVM vm) {
            IMainframeAPI api = REGISTRY.get(namespace);
            return api != null ? api.createInstance(vm) : null;
        }
    }
}
