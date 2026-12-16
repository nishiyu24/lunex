package com.nishiyu.lunex.lua.client;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.nishiyu.lunex.lua.LuaBinder;
import com.nishiyu.lunex.lua.LuaModuleSpec;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class ClientScriptManager {

    public static final ClientLuaVM CLIENT_VM = new ClientLuaVM();
    private static final Map<String, LuaTable> sessionEnvironments = new ConcurrentHashMap<>();
    private static final Map<String, LuaValue> pendingRequests = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, LuaValue>> serverEventListeners = new ConcurrentHashMap<>();
    private static final Gson GSON = new Gson();

    public static void addPendingRequest(String requestId, LuaValue callback) {
        pendingRequests.put(requestId, callback);
    }

    public static void addServerEventListener(String sessionId, String eventName, LuaValue callback) {
        serverEventListeners.computeIfAbsent(sessionId, k -> new ConcurrentHashMap<>()).put(eventName, callback);
    }

    public static void loadClientScript(String sessionId, String scriptContent) {
        if (scriptContent == null || scriptContent.trim().isEmpty()) return;

        CLIENT_VM.executeLocally(() -> {
            LuaTable env = new LuaTable();
            LuaTable mt = new LuaTable();
            mt.set(LuaValue.INDEX, CLIENT_VM.globals);
            env.setmetatable(mt);

            // クライアント向けの Lua モジュール（fetch など）を台帳から注入する
            LuaBinder.install(env, CLIENT_VM.vmKind(), new LuaModuleSpec.Context(CLIENT_VM, sessionId), spec -> true, null);

            sessionEnvironments.put(sessionId, env);

            try {
                LuaValue chunk = CLIENT_VM.globals.load(scriptContent, "script_" + sessionId, env);
                chunk.call();
            } catch (Exception e) {
                System.err.println("[ClientLua Script Error] Session " + sessionId + ": " + e.getMessage());
            }
        });
    }

    public static void triggerClientEvent(String sessionId, String functionName, Object arg) {
        LuaTable env = sessionEnvironments.get(sessionId);
        if (env != null) {
            LuaValue func = env.get(functionName);
            if (func.isfunction()) {
                CLIENT_VM.executeLocally(() -> {
                    try {
                        if (arg != null) {
                            LuaValue luaArg;
                            if (arg instanceof String) luaArg = LuaValue.valueOf((String) arg);
                            else if (arg instanceof Integer) luaArg = LuaValue.valueOf((Integer) arg);
                            else if (arg instanceof Double) luaArg = LuaValue.valueOf((Double) arg);
                            else if (arg instanceof Float) luaArg = LuaValue.valueOf((Float) arg);
                            else if (arg instanceof Boolean) luaArg = LuaValue.valueOf((Boolean) arg);
                            else luaArg = LuaValue.valueOf(arg.toString());

                            func.call(luaArg);
                        } else {
                            func.call();
                        }
                    } catch (Exception e) {
                        System.err.println("[ClientLua Callback Error] " + e.getMessage());
                        e.printStackTrace();
                    }
                });
            }
        }
    }

    public static void handleFetchResponse(String requestId, String jsonResponse) {
        LuaValue callback = pendingRequests.remove(requestId);
        if (callback != null && callback.isfunction()) {
            CLIENT_VM.executeLocally(() -> {
                try {
                    LuaValue responseTable = jsonToLuaTable(jsonResponse);
                    callback.call(responseTable);
                } catch (Exception e) {
                    System.err.println("[ClientLua Fetch Callback Error] " + e.getMessage());
                }
            });
        }
    }

    public static void handleServerEvent(String sessionId, String eventName, String jsonPayload) {
        handleLocalEvent(sessionId, eventName, jsonToLuaTable(jsonPayload));
    }

    public static void handleLocalEvent(String sessionId, String eventName, LuaValue payload) {
        Map<String, LuaValue> listeners = serverEventListeners.get(sessionId);
        if (listeners != null) {
            LuaValue callback = listeners.get(eventName);
            if (callback != null && callback.isfunction()) {
                CLIENT_VM.executeLocally(() -> {
                    try {
                        callback.call(payload);
                    } catch (Exception e) {
                        System.err.println("[ClientLua ServerEvent Error] " + e.getMessage());
                    }
                });
            }
        }
    }

    private static LuaTable jsonToLuaTable(String jsonStr) {
        try {
            JsonObject json = GSON.fromJson(jsonStr, JsonObject.class);
            return jsonObjectToLuaTable(json);
        } catch (Exception e) {
            return new LuaTable();
        }
    }

    private static LuaTable jsonObjectToLuaTable(JsonObject json) {
        LuaTable table = new LuaTable();
        for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
            JsonElement el = entry.getValue();
            if (el.isJsonPrimitive()) {
                if (el.getAsJsonPrimitive().isNumber()) table.set(entry.getKey(), LuaValue.valueOf(el.getAsDouble()));
                else if (el.getAsJsonPrimitive().isBoolean())
                    table.set(entry.getKey(), LuaValue.valueOf(el.getAsBoolean()));
                else table.set(entry.getKey(), LuaValue.valueOf(el.getAsString()));
            } else if (el.isJsonObject()) {
                table.set(entry.getKey(), jsonObjectToLuaTable(el.getAsJsonObject()));
            }
        }
        return table;
    }

    public static LuaTable getEnv(String sessionId) {
        return sessionEnvironments.get(sessionId);
    }

    public static void clearSession(String sessionId) {
        sessionEnvironments.remove(sessionId);
        serverEventListeners.remove(sessionId);
    }
}