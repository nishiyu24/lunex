package com.nishiyu.lunex.api.machine;

import com.nishiyu.lunex.common.block.ScreenBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.network.mcnet.ScreenSession;
import com.nishiyu.lunex.network.mcnet.ScreenSessionManager;
import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import com.nishiyu.lunex.lua.ServerLuaVM;
import com.nishiyu.lunex.lua.CoreMachineServerLuaVM;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.luaj.vm2.LuaTable;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lua の screen API。
 * Enderframe から切り離している間は描画を行わない仮置き実装で、
 * load された内容はセッションに保持されるだけ（データバインディングは未対応）。
 */
public class ScreenAPI implements AutoCloseable {
    private ServerLuaVM vm;
    private ScreenSessionManager sessionManager;

    private final java.util.Set<BlockPos> linkedScreenPositions = ConcurrentHashMap.newKeySet();

    public ScreenAPI(ServerLuaVM vm) {
        this.vm = vm;
        this.sessionManager = vm.getOrCreateAPI(ScreenSessionManager.class, ScreenSessionManager::new);
    }




    @LuaFunction(
            value = "このスクリーンの横幅（ピクセル数）を取得します。",
            en = "Returns the width of this screen in pixels.",
            args = {"str:target"}, rets = {"num:width"}, isAsync = false
    )
    public int getWidth(String targetStr) {
        List<ScreenSession> resolved = sessionManager.resolveSessions(targetStr);
        return resolved.isEmpty() ? 0 : resolved.get(0).getWidth();
    }

    @LuaFunction(
            value = "このスクリーンの縦幅（ピクセル数）を取得します。",
            en = "Returns the height of this screen in pixels.",
            args = {"str:target"}, rets = {"num:height"}, isAsync = false
    )
    public int getHeight(String targetStr) {
        List<ScreenSession> resolved = sessionManager.resolveSessions(targetStr);
        return resolved.isEmpty() ? 0 : resolved.get(0).getHeight();
    }

    @LuaFunction(
            value = "HTML/ファイル/URL、CSS、Luaスクリプトを組み合わせてスクリーンに描画します。",
            en = "Renders HTML (or a file or URL), CSS and a script on the screen.",
            args = {"str:target", "str:source", "str:css", "str:script"}, rets = {"bool:success"}, isAsync = false
    )
    public boolean load(String targetStr, String source, String css, String script) {
        return loadWithBindings(targetStr, source, null, css, script);
    }

    public boolean loadWithBindings(String targetStr, String source, LuaTable bindings, String css, String script) {
        if (source == null || source.trim().isEmpty()) {
            throw new org.luaj.vm2.LuaError("DOM Error: Provided source string is empty.");
        }

        return vm.executeInMainThreadSync(() -> {
            List<ScreenSession> resolved = sessionManager.resolveSessions(targetStr);
            if (resolved.isEmpty()) return false;
            for (ScreenSession session : resolved) session.load(source, css, script);
            return true;
        }, 50, true);
    }

    public boolean load(String targetStr, String source, String css) { return load(targetStr, source, css, null); }
    public boolean load(String targetStr, String source) { return load(targetStr, source, null, null); }

    @LuaFunction(
            value = "直前にロードしたHTML/ファイル/URLを再読み込みして描画を更新します。",
            en = "Reloads the last loaded HTML, file or URL and redraws the screen.",
            args = {"str:target"}, rets = {"bool:success"}, isAsync = false
    )
    public boolean reload(String targetStr) {
        return vm.executeInMainThreadSync(() -> {
            List<ScreenSession> resolved = sessionManager.resolveSessions(targetStr);
            if (resolved.isEmpty()) return false;
            for (ScreenSession session : resolved) session.reload();
            return true;
        }, 50, true);
    }

    @LuaFunction(
            value = "このスクリーンの表示内容をすべて消去します。",
            en = "Clears everything shown on this screen.",
            args = {"str:target"}, rets = {}, isAsync = false
    )
    public void clearScreen(String targetStr) {
        vm.executeInMainThreadSync(() -> {
            for (ScreenSession session : sessionManager.resolveSessions(targetStr)) session.clear();
            return null;
        }, 50, true);
    }

    @LuaFunction(
            value = "スクリーンが遠く離れた際に表示されるフォールバックの単色を設定します。",
            en = "Sets the plain color shown when the screen is far away.",
            args = {"str:target", "num:argbColor"}, rets = {}, isAsync = false
    )
    public void setLODColor(String targetStr, int argbColor) {
        vm.executeInMainThreadSync(() -> {
            for (ScreenBlockEntity screen : sessionManager.getScreensFast(targetStr)) screen.setLODColor(argbColor);
            return null;
        }, 50, true);
    }

    @LuaFunction(
            value = "スクリーンとスピーカーをリンクし、音声の出力先を変更します。",
            en = "Links speakers to the screen and changes where its sound plays.",
            args = {"str:target", "table:speakers"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean linkSpeakers(String targetStr, LuaTable speakerTargets) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity machine = ((CoreMachineServerLuaVM) vm).simpleMachine;
            if (machine == null) return false;

            List<ScreenBlockEntity> screens = sessionManager.getScreensFast(targetStr);
            if (screens.isEmpty()) return false;

            DeviceAPI deviceApi = vm.getOrCreateAPI(DeviceAPI.class, DeviceAPI::new);
            Level level = machine.getLevel();
            if (level == null) return false;

            List<BlockPos> speakers = new java.util.ArrayList<>();
            for (int i = 1; i <= speakerTargets.length(); i++) {
                String spkTarget = speakerTargets.get(i).tojstring();
                BlockPos spPos = deviceApi.getActionTargetPos(spkTarget);
                if (spPos != null && level.getBlockEntity(spPos) instanceof com.nishiyu.lunex.common.block.SpeakerBlockEntity) {
                    if (!speakers.contains(spPos)) speakers.add(spPos);
                }
            }

            boolean anyUpdated = false;
            for (ScreenBlockEntity sbe : screens) {
                if (speakers.isEmpty() && speakerTargets.length() > 0) {
                    sbe.setLinkedSpeakers(new java.util.ArrayList<>());
                } else {
                    sbe.setLinkedSpeakers(new java.util.ArrayList<>(speakers));
                    BlockPos actualPos = sbe.isMaster ? sbe.getBlockPos() : (sbe.masterPos != null ? sbe.masterPos : sbe.getBlockPos());
                    linkedScreenPositions.add(actualPos);
                    anyUpdated = true;
                }
            }
            return anyUpdated || speakerTargets.length() == 0;
        }, 50, false);
    }

    @LuaFunction(
            value = "クライアントからのfetchリクエストに対してレスポンス(JSON文字列など)を返します。",
            en = "Answers a fetch request from a client (a JSON string, for example).",
            args = {"str:requestId", "str:responsePayload"}, rets = {}, isAsync = false
    )
    public void sendFetchResponse(String requestId, String responsePayload) {
        vm.executeInMainThreadSync(() -> {
            net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
            tag.putString("requestId", requestId);
            tag.putString("json", responsePayload);
            net.neoforged.neoforge.network.PacketDistributor.sendToAllPlayers(
                    new com.nishiyu.lunex.network.packet.s2c.S2CPackets.AppMessageS2CPacket("global", "fetch_response", tag)
            );
            return null;
        }, 0, false);
    }

    @LuaFunction(
            value = "指定したスクリーンの全クライアントへイベントをブロードキャストします。",
            en = "Broadcasts an event to every client of the given screen.",
            args = {"str:targetStr", "str:eventName", "str:payload"}, rets = {}, isAsync = false
    )
    public void broadcastEvent(String targetStr, String eventName, String payload) {
        vm.executeInMainThreadSync(() -> {
            for (ScreenSession session : sessionManager.resolveSessions(targetStr)) {
                net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
                tag.putString("eventName", eventName);
                tag.putString("json", payload);
                net.neoforged.neoforge.network.PacketDistributor.sendToAllPlayers(
                        new com.nishiyu.lunex.network.packet.s2c.S2CPackets.AppMessageS2CPacket(session.getSessionId(), "server_event", tag)
                );
            }
            return null;
        }, 0, false);
    }

    public void onShutdown() {
        if (sessionManager != null) sessionManager.onShutdown();
        clearSpeakerLinks();
    }

    @Override
    public void close() {
        if (sessionManager != null) sessionManager.onShutdown();
        clearSpeakerLinks();
    }

    private void clearSpeakerLinks() {
        if (vm == null) return;
        SimpleMachineBlockEntity machine = ((CoreMachineServerLuaVM) vm).simpleMachine;
        if (machine == null || machine.getLevel() == null) return;
        Level level = machine.getLevel();

        Runnable clearTask = () -> {
            for (BlockPos pos : linkedScreenPositions) {
                if (level.getBlockEntity(pos) instanceof ScreenBlockEntity sbe) {
                    sbe.setLinkedSpeakers(new java.util.ArrayList<>());
                }
            }
            linkedScreenPositions.clear();
        };

        if (level.getServer() != null && level.getServer().isSameThread()) level.getServer().execute(clearTask);
        else if (level.getServer() != null) level.getServer().execute(clearTask);
    }
}