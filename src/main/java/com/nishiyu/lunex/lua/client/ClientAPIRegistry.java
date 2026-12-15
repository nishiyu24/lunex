package com.nishiyu.lunex.lua.client;

import com.nishiyu.lunex.api.lua.client.ClientFetchAPI;
import com.nishiyu.lunex.lua.APIRegistry;

public class ClientAPIRegistry extends APIRegistry {

    @Override
    protected void registerAPIs() {
        // document API（クライアントDOM操作）と element のサジェストは UI フレームワーク再統合まで無効。
        // 退避版: src/enderframe-parked/java/com/nishiyu/lunex/program/client/ClientAPIRegistry.java
        registerAPIClass("", ClientFetchAPI.class);
    }
}
