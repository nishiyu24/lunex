package com.nishiyu.lunex.network.mcnet;

import com.nishiyu.lunex.common.block.ScreenBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.item.ARGlassesItem;
import com.nishiyu.lunex.common.item.PortableScreenItem;
import com.nishiyu.lunex.common.util.LoadedChunks;
import com.nishiyu.lunex.common.util.TargetUtil;
import com.nishiyu.lunex.network.packet.s2c.S2CPackets.AppMessageS2CPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * VM ごとのスクリーンセッション管理。
 * Enderframe から切り離している間は {@link ScreenSession}（内容を保持するだけの仮置き）を使う。
 */
public class ScreenSessionManager {
    /** 画面スクリプトの fetch を受け取る側（Lunex Script のマシン。PL-6）。 */
    @FunctionalInterface
    public interface FetchHandler {
        void onFetch(String playerName, String requestId, String endpoint, String payload);
    }

    private static final Map<Object, ScreenSessionManager> MANAGERS = new ConcurrentHashMap<>();

    /** セッションの持ち主（Lunex Script のマシンのホスト）。 */
    private final Object owner;
    private final java.util.function.Supplier<SimpleMachineBlockEntity> machine;
    private final FetchHandler fetchHandler;
    private final String fallbackSessionId;
    private final Map<String, ScreenSession> sessions = new ConcurrentHashMap<>();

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

    /**
     * クライアントからの fetch を、セッションを持つ VM の {@code FetchRequest} へ渡す。その画面を見ている人からだけ受ける（S-3）。
     * プログラムに渡す番号はサーバーが付ける。クライアントの番号のままだと、ほかの人の番号をまねて応答を横取りできる。
     */
    public static void handleFetchRequest(ServerPlayer player, String sessionId, String requestId, String endpoint, String jsonPayload) {
        if (player.isSpectator()) return;
        for (ScreenSessionManager manager : MANAGERS.values()) {
            if (!manager.mayOwn(sessionId) || !manager.viewerIds(sessionId).contains(player.getUUID())) continue;
            String id = manager.remember(player.getUUID(), requestId);
            manager.fetchHandler.onFetch(player.getName().getString(), id, endpoint, jsonPayload);
            return;
        }
    }

    // ==========================================
    // 見ている人と、fetch の応答（S-3）
    // ==========================================

    /** 応答を待っている fetch の数の上限（1 人あたり・全体）。超えたら、古いものから忘れる。 */
    static final int MAX_WAITING_PER_PLAYER = 32, MAX_WAITING = 1024;

    private record Waiting(UUID player, String requestId) {
    }

    /** サーバーが付けた番号 → 要求した人と、その人の番号。古い順。 */
    private final Map<String, Waiting> waiting = new LinkedHashMap<>();
    /** セッション → 見ている人。{@link #viewersAt} の tick に作ったもの。 */
    private final Map<String, Set<UUID>> viewers = new HashMap<>();
    private long viewersAt = Long.MIN_VALUE;

    private String remember(UUID player, String requestId) {
        List<String> own = waiting.entrySet().stream().filter(e -> e.getValue().player().equals(player)).map(Map.Entry::getKey).toList();
        if (own.size() >= MAX_WAITING_PER_PLAYER) waiting.remove(own.getFirst());
        else if (waiting.size() >= MAX_WAITING) waiting.remove(waiting.keySet().iterator().next());
        String id = UUID.randomUUID().toString();
        waiting.put(id, new Waiting(player, requestId));
        return id;
    }

    /** {@code Screen.SendFetchResponse}: 要求した人だけに返す。知らない番号・もう応答した番号は、何もしない。 */
    public void respond(String id, String json) {
        Waiting w = waiting.remove(id);
        SimpleMachineBlockEntity sm = machine.get();
        if (w == null || sm == null || !(sm.getLevel() instanceof ServerLevel level)) return;
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(w.player());
        if (player == null) return;
        CompoundTag tag = new CompoundTag();
        tag.putString("requestId", w.requestId());
        tag.putString("json", json);
        PacketDistributor.sendToPlayer(player, new AppMessageS2CPacket("global", "fetch_response", tag));
    }

    /**
     * そのセッションの画面を、今見ることのできる人: 画面のブロックのあるチャンクを受け取っている人と、そのセッションの携帯画面か AR グラスを
     * 身に付けている人。
     */
    public List<ServerPlayer> viewers(String sessionId) {
        SimpleMachineBlockEntity sm = machine.get();
        if (sm == null || !(sm.getLevel() instanceof ServerLevel level)) return List.of();
        return viewerIds(sessionId).stream().map(level.getServer().getPlayerList()::getPlayer).filter(Objects::nonNull).toList();
    }

    /** 画面の探索は、1 tick に 1 回だけ（クライアントが違う ID を送り続けても、増えない）。 */
    private Set<UUID> viewerIds(String sessionId) {
        SimpleMachineBlockEntity sm = machine.get();
        if (sm == null || !(sm.getLevel() instanceof ServerLevel level)) return Set.of();
        if (viewersAt != level.getGameTime()) {
            viewersAt = level.getGameTime();
            viewers.clear();
            for (ServerPlayer p : level.getServer().getPlayerList().getPlayers()) {
                for (ItemStack worn : List.of(p.getMainHandItem(), p.getOffhandItem(), p.getItemBySlot(EquipmentSlot.HEAD))) {
                    String session = deviceSession(worn);
                    if (session != null) viewers.computeIfAbsent(session, k -> new HashSet<>()).add(p.getUUID());
                }
            }
            // つないだ画面と、メインフレームに組み込んだ画面（ネットワークの探索では、組み込んだ部品は親機になって見つからない）
            List<ScreenBlockEntity> screens = new ArrayList<>(getScreensFast("all"));
            for (BlockPos p : sm.mainframeParts) if (LoadedChunks.blockEntity(level, p) instanceof ScreenBlockEntity screen) screens.add(screen);
            for (ScreenBlockEntity screen : screens) {
                for (ServerPlayer p : level.getChunkSource().chunkMap.getPlayers(new ChunkPos(screen.getBlockPos()), false)) {
                    viewers.computeIfAbsent(getUniversalSessionId(), k -> new HashSet<>()).add(p.getUUID());
                    viewers.computeIfAbsent(blockSession(screen), k -> new HashSet<>()).add(p.getUUID());
                }
            }
        }
        return viewers.getOrDefault(sessionId, Set.of());
    }

    /** 携帯画面と AR グラスのセッション（登録先と IP）。ほかのもの・登録していないものは null。 */
    @Nullable
    private static String deviceSession(ItemStack stack) {
        if (!(stack.getItem() instanceof PortableScreenItem || stack.getItem() instanceof ARGlassesItem)) return null;
        CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return tag.hasUUID("NetworkId") ? tag.getUUID("NetworkId") + ":" + tag.getString("IPAddress") : null;
    }

    /** ネットワークがまだ決まっていない画面の ID。 */
    private static String blockSession(ScreenBlockEntity screen) {
        BlockPos pos = screen.getScreenMasterPos();
        return "block:" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    public String getUniversalSessionId() {
        SimpleMachineBlockEntity sm = machine.get();
        if (sm != null && sm.getLevel() != null) {
            if (sm.getCore().persistentData.contains("RouterPos")) {
                BlockPos routerPos = BlockPos.of(sm.getCore().persistentData.getLong("RouterPos"));
                BlockEntity be = LoadedChunks.blockEntity(sm.getLevel(), routerPos);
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
                        (screen.masterPos != null && screen.getLevel() != null && LoadedChunks.blockEntity(screen.getLevel(), screen.masterPos) instanceof ScreenBlockEntity m ? m : screen);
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

    /** この ID が、このマシンのセッションでありうるか（{@code block:} は、画面を探さないと分からない）。 */
    private boolean mayOwn(String clientId) {
        String id = getUniversalSessionId();
        return clientId.equals(id) || clientId.startsWith(id + ":") || clientId.startsWith("block:");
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
                if (LoadedChunks.blockEntity(level, resolvedPos) instanceof ScreenBlockEntity screen) {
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
                (screen.masterPos != null && screen.getLevel() != null && LoadedChunks.blockEntity(screen.getLevel(), screen.masterPos) instanceof ScreenBlockEntity m ? m : screen);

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
                        if (LoadedChunks.blockEntity(level, p) instanceof ScreenBlockEntity sbe) {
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