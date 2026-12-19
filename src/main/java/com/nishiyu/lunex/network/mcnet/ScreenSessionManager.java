package com.nishiyu.lunex.network.mcnet;

import com.nishiyu.lunex.common.block.ScreenBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.lua.ServerLuaVM;
import com.nishiyu.lunex.lua.CoreMachineServerLuaVM;
import com.nishiyu.lunex.common.util.TargetUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * VM ごとのスクリーンセッション管理。
 * Enderframe から切り離している間は {@link ScreenSession}（内容を保持するだけの仮置き）を使う。
 */
public class ScreenSessionManager {
    /** 画面スクリプトの fetch を受け取る側（Lua の VM か、Lunex Script のマシン。PL-6）。 */
    @FunctionalInterface
    public interface FetchHandler {
        void onFetch(String playerName, String requestId, String endpoint, String payload);
    }

    private static final Map<Object, ScreenSessionManager> MANAGERS = new ConcurrentHashMap<>();

    /** セッションの持ち主（Lua の VM か、Lunex Script のマシンのホスト）。 */
    private final Object owner;
    private final java.util.function.Supplier<SimpleMachineBlockEntity> machine;
    private final FetchHandler fetchHandler;
    private final String fallbackSessionId;
    private final Map<String, ScreenSession> sessions = new ConcurrentHashMap<>();

    public ScreenSessionManager(ServerLuaVM vm) {
        this(vm, () -> (vm instanceof CoreMachineServerLuaVM cvm) ? cvm.simpleMachine : null,
                (player, requestId, endpoint, payload) -> com.nishiyu.lunex.api.LuaEvents.FETCH_REQUEST.get().fireEvenIfStopped(vm, player, requestId, endpoint, payload));
    }

    public ScreenSessionManager(Object owner, java.util.function.Supplier<SimpleMachineBlockEntity> machine, FetchHandler fetchHandler) {
        this.owner = owner;
        this.machine = machine;
        this.fetchHandler = fetchHandler;

        ScreenSessionManager oldManager = MANAGERS.put(owner, this);
        if (oldManager != null) {
            oldManager.onShutdown();
        }

        String determinedId = UUID.randomUUID().toString();

        SimpleMachineBlockEntity sm = machine.get();
        if (sm != null) {
            CompoundTag data = sm.getCore().persistentData;
            if (data.contains("NetworkId")) {
                determinedId = data.getString("NetworkId");
            } else {
                data.putString("NetworkId", determinedId);
                sm.setChanged();
            }
            if (sm.isMainframeMaster && sm.getCore().machineId != null) {
                determinedId = sm.getCore().machineId.toString();
            }
        }

        this.fallbackSessionId = determinedId;

        for (ScreenBlockEntity screen : getScreensFast("all")) {
            getSession("all");
            break;
        }
    }

    /** UI 描画がない間は同期する DOM がないため何もしない（仮置き）。 */
    public static void forceSyncToPlayer(ServerPlayer player, String sessionId) {}

    /** クライアントからの fetch を、セッションを持つ VM の on_fetch_request イベントへ渡す。 */
    public static void handleFetchRequest(ServerPlayer player, String sessionId, String requestId, String endpoint, String jsonPayload) {
        for (ScreenSessionManager manager : MANAGERS.values()) {
            if (manager.isSessionMatch(sessionId)) {
                manager.fetchHandler.onFetch(player.getName().getString(), requestId, endpoint, jsonPayload);
                return;
            }
        }
    }

    public String getUniversalSessionId() {
        SimpleMachineBlockEntity sm = machine.get();
        if (sm != null && sm.getLevel() != null) {
            if (sm.getCore().persistentData.contains("RouterPos")) {
                BlockPos routerPos = BlockPos.of(sm.getCore().persistentData.getLong("RouterPos"));
                BlockEntity be = sm.getLevel().getBlockEntity(routerPos);
                if (be instanceof SimpleMachineBlockEntity router && router.isMainframeMaster && router.getCore().machineId != null) {
                    return router.getCore().machineId.toString();
                }
            }
            if (sm.isMainframeMaster && sm.getCore().machineId != null) {
                return sm.getCore().machineId.toString();
            }
            if (sm.getCore().persistentData.contains("NetworkId")) {
                return sm.getCore().persistentData.getString("NetworkId");
            }
        }
        return this.fallbackSessionId;
    }

    public ScreenSession getSession(String targetStr) {
        String currentUniversalId = getUniversalSessionId();
        String sessionId = currentUniversalId;
        int w = 3 * (int) ScreenBlockEntity.RESOLUTION;
        int h = 4 * (int) ScreenBlockEntity.RESOLUTION;

        if (targetStr != null && targetStr.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$")) {
            sessionId = currentUniversalId + ":" + targetStr;
        } else {
            List<ScreenBlockEntity> screens = getScreensFast(targetStr);
            if (!screens.isEmpty()) {
                ScreenBlockEntity screen = screens.get(0);
                ScreenBlockEntity master = screen.isMaster ? screen :
                        (screen.masterPos != null && screen.getLevel() != null && screen.getLevel().getBlockEntity(screen.masterPos) instanceof ScreenBlockEntity m ? m : screen);
                w = (int) (master.screenWidth * ScreenBlockEntity.RESOLUTION);
                h = (int) (master.screenHeight * ScreenBlockEntity.RESOLUTION);
            }
        }

        final int finalW = w;
        final int finalH = h;
        return sessions.computeIfAbsent(sessionId, id -> new ScreenSession(id, finalW, finalH));
    }

    public List<ScreenSession> resolveSessions(String targetStr) {
        if ("all".equals(targetStr)) {
            if (sessions.isEmpty()) {
                return List.of(getSession("all"));
            }
            return new ArrayList<>(sessions.values());
        }

        if (targetStr != null && !targetStr.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$")) {
            List<ScreenBlockEntity> screens = getScreensFast(targetStr);
            if (screens.isEmpty()) {
                return List.of();
            }
        }

        return List.of(getSession(targetStr));
    }

    private boolean isSessionMatch(String clientId) {
        String currentUniversalId = getUniversalSessionId();
        if (clientId.equals(currentUniversalId)) return true;
        if (clientId.startsWith(currentUniversalId + ":")) return true;

        if (clientId.startsWith("block:")) {
            for (ScreenBlockEntity screen : getScreensFast("all")) {
                BlockPos pos = screen.getScreenMasterPos();
                String bId = "block:" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
                if (clientId.equals(bId)) return true;
            }
        }
        return false;
    }

    public void onShutdown() {
        for (ScreenSession session : sessions.values()) {
            session.clear();
        }
        sessions.clear();
        MANAGERS.remove(owner, this);
    }

    public List<ScreenBlockEntity> getScreensFast(String targetStr) {
        List<ScreenBlockEntity> screens = new ArrayList<>();
        SimpleMachineBlockEntity sm = machine.get();
        if (sm == null || sm.getLevel() == null) return screens;

        if (targetStr != null && targetStr.matches("^\\d+\\.\\d+\\.\\d+\\.\\d+$")) {
            return screens;
        }

        Level level = sm.getLevel();
        BlockPos pos = sm.getBlockPos();

        if (targetStr != null && !targetStr.equals("all")) {
            BlockPos resolvedPos = TargetUtil.resolveDevice(sm, targetStr);
            if (resolvedPos != null) {
                if (level.getBlockEntity(resolvedPos) instanceof ScreenBlockEntity screen) {
                    forceSyncNetworkIdToScreen(screen);
                    screens.add(screen);
                }
            }
            return screens;
        }

        List<BlockPos> connected = MCNetUtil.getConnectedDevices(level, pos, 2048);
        for (BlockPos p : connected) {
            if (level.getBlockEntity(p) instanceof ScreenBlockEntity screen) {
                forceSyncNetworkIdToScreen(screen);
                screens.add(screen);
            }
        }
        return screens;
    }

    private void forceSyncNetworkIdToScreen(ScreenBlockEntity screen) {
        UUID targetUuid;
        try {
            targetUuid = UUID.fromString(this.getUniversalSessionId());
        } catch (IllegalArgumentException e) {
            return;
        }

        ScreenBlockEntity master = screen.isMaster ? screen :
                (screen.masterPos != null && screen.getLevel() != null && screen.getLevel().getBlockEntity(screen.masterPos) instanceof ScreenBlockEntity m ? m : screen);

        if (master.networkId == null || !master.networkId.equals(targetUuid)) {
            master.networkId = targetUuid;
            master.sync();

            Level level = master.getLevel();
            if (level != null && master.getBlockState().getBlock() instanceof com.nishiyu.lunex.common.block.ScreenBlock) {
                Direction facing = master.getBlockState().getValue(com.nishiyu.lunex.common.block.ScreenBlock.FACING);
                Direction screenRight = facing.getCounterClockWise();

                for (int x = 0; x < master.screenWidth; x++) {
                    for (int y = 0; y < master.screenHeight; y++) {
                        if (x == 0 && y == 0) continue;

                        BlockPos p = master.getBlockPos().relative(screenRight, x).above(y);
                        if (level.getBlockEntity(p) instanceof ScreenBlockEntity sbe) {
                            if (sbe.networkId == null || !sbe.networkId.equals(targetUuid)) {
                                sbe.networkId = targetUuid;
                                sbe.sync();
                            }
                        }
                    }
                }
            }
        } else if (screen.networkId == null || !screen.networkId.equals(targetUuid)) {
            screen.networkId = targetUuid;
            screen.sync();
        }
    }
}