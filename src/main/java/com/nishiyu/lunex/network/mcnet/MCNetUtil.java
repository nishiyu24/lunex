package com.nishiyu.lunex.network.mcnet;

import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.lua.CoreMachineServerLuaVM;
import com.nishiyu.lunex.lua.ServerLuaVM;
import com.nishiyu.lunex.common.block.LANCableBlock;
import com.nishiyu.lunex.common.block.ScreenBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.machine.frame.IMainframePart;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCNet（LAN ケーブルで繋がる仮想ネットワーク）のユーティリティ: 接続探索・IP アドレス計算・WAN ノード表。
 */
public class MCNetUtil {

    public static List<BlockPos> getConnectedDevices(Level level, BlockPos startPos) {
        return getConnectedDevices(level, startPos, 2048);
    }

    public static List<BlockPos> getConnectedDevices(Level level, BlockPos startPos, int maxNodes) {
        List<BlockPos> connectedDevices = new ArrayList<>();
        Set<BlockPos> visited = new HashSet<>();
        Queue<BlockPos> queue = new LinkedList<>();

        visited.add(startPos);
        queue.add(startPos);

        int scannedCount = 0;

        while (!queue.isEmpty() && scannedCount < maxNodes) {
            BlockPos currentPos = queue.poll();
            Block currentBlock = level.getBlockState(currentPos).getBlock();
            scannedCount++;

            for (Direction dir : Direction.values()) {
                BlockPos neighborPos = currentPos.relative(dir);

                if (visited.contains(neighborPos)) continue;

                if (currentBlock instanceof LANCableBlock) {
                    LANCableBlock.CableState outState = level.getBlockState(currentPos).getValue(LANCableBlock.PROPERTY_BY_DIRECTION.get(dir));
                    if (outState != LANCableBlock.CableState.CONNECTED) continue;
                }

                Block neighborBlock = level.getBlockState(neighborPos).getBlock();
                BlockEntity neighborBE = level.getBlockEntity(neighborPos);
                boolean isCable = neighborBlock instanceof LANCableBlock;

                if (isCable) {
                    LANCableBlock.CableState inState = level.getBlockState(neighborPos).getValue(LANCableBlock.PROPERTY_BY_DIRECTION.get(dir.getOpposite()));
                    if (inState != LANCableBlock.CableState.CONNECTED) continue;
                }

                boolean isDevice = isMCNetDevice(neighborBE);

                if (isCable) {
                    visited.add(neighborPos);
                    queue.add(neighborPos);
                }

                if (isDevice) {
                    visited.add(neighborPos);

                    BlockPos targetPos = neighborPos;

                    if (neighborBE instanceof IMainframePart part && part.getMasterPos() != null) {
                        targetPos = part.getMasterPos();
                    }
                    else if (neighborBE instanceof ScreenBlockEntity sbe && !sbe.isMaster && sbe.masterPos != null) {
                        targetPos = sbe.masterPos;
                    }

                    if (!connectedDevices.contains(targetPos)) {
                        connectedDevices.add(targetPos);
                    }
                }
            }
        }
        return connectedDevices;
    }

    public static void triggerNetworkUpdate(Level level, BlockPos eventPos) {
        if (level.isClientSide) return;

        Set<BlockPos> routersToUpdate = new HashSet<>();
        List<BlockPos> searchStarts = new ArrayList<>();
        searchStarts.add(eventPos);

        for (Direction dir : Direction.values()) {
            searchStarts.add(eventPos.relative(dir));
        }

        for (BlockPos start : searchStarts) {
            List<BlockPos> connected = getConnectedDevices(level, start, 2048);
            for (BlockPos p : connected) {
                if (level.getBlockEntity(p) instanceof SimpleMachineBlockEntity sm
                        && sm.isMainframeMaster
                        && sm.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER)) { // ★修正
                    routersToUpdate.add(p);
                }
            }
        }

        for (BlockPos p : routersToUpdate) {
            if (level.getBlockEntity(p) instanceof SimpleMachineBlockEntity sm) {
                // ★修正: getCore() 経由に変更
                if (sm.getCore().vm != null && sm.getCore().vm.isRunning) {
                    com.nishiyu.lunex.api.LuaEvents.NETWORK_UPDATED.get().fireEvenIfStopped(sm.getCore().vm);
                }
            }
        }
    }

    public static boolean isMCNetDevice(BlockEntity be) {
        if (be instanceof IMainframePart part && part.getMasterPos() != null) {
            return true;
        }
        if (be instanceof com.nishiyu.lunex.network.mcnet.IMCNetDevice device) {
            return device.isNetworkActive();
        }
        return false;
    }

    public static List<String> getIPsByTag(Level level, BlockPos startPos, String targetTag) {
        List<String> result = new ArrayList<>();
        if (level == null || targetTag == null || targetTag.isEmpty()) return result;

        List<BlockPos> connected = getConnectedDevices(level, startPos, 2048);
        for (BlockPos pos : connected) {
            BlockEntity be = level.getBlockEntity(pos);
            if (isMCNetDevice(be)) {
                String tag = "";
                String ip = "";

                // ★修正: SimpleMachineBlockEntity の場合は getCore() からデータを読む
                if (be instanceof com.nishiyu.lunex.common.block.SimpleMachineBlockEntity sm) {
                    CompoundTag data = sm.getCore().persistentData;
                    tag = data.getString("NetworkTag");
                    if (sm.isMainframeMaster && data.contains("MainframeNetworkTag") && !data.getString("MainframeNetworkTag").isEmpty()) {
                        tag = data.getString("MainframeNetworkTag");
                    }
                    ip = data.getString("IPAddress");
                } else {
                    CompoundTag data = be.getPersistentData();
                    tag = data.getString("NetworkTag");
                    ip = data.getString("IPAddress");
                }

                if (targetTag.equals(tag)) {
                    if (ip != null && !ip.isEmpty() && !"0.0.0.0".equals(ip)) {
                        result.add(ip);
                    }
                }
            }
        }
        return result;
    }

    public static boolean isTagFormat(String str) {
        if (str == null || str.isEmpty() || str.equals("all")) return false;
        String lower = str.toLowerCase();
        boolean isDirection = lower.equals("up") || lower.equals("down") || lower.equals("north") ||
                lower.equals("south") || lower.equals("east") || lower.equals("west") ||
                lower.equals("front") || lower.equals("forward") || lower.equals("back") ||
                lower.equals("backward") || lower.equals("left") || lower.equals("right");
        boolean isIp = str.matches("^\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}$");

        return !isDirection && !isIp;
    }

    public static boolean registerPortableDevice(Level level, SimpleMachineBlockEntity router, ItemStack stack, Player player, String deviceType, String msgRegistered, String msgFailedIp, String msgDhcpDisabled) {
        // ★修正: getCore() 経由に変更
        if (!router.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER)) {
            if (player != null) {
                player.displayClientMessage(Component.translatable(msgDhcpDisabled).withStyle(net.minecraft.ChatFormatting.RED), true);
            }
            return false;
        }

        CustomData customData = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        CompoundTag tag = customData.copyTag();

        String deviceId = tag.contains("DeviceId") ? tag.getString("DeviceId") : UUID.randomUUID().toString();
        tag.putString("DeviceId", deviceId);

        if (router.getCore().machineId == null) {
            router.getCore().machineId = UUID.randomUUID();
            router.setChanged();
        }
        tag.putUUID("NetworkId", router.getCore().machineId);

        tag.putLong("RouterPos", router.getBlockPos().asLong());
        tag.putString("RouterDim", level.dimension().location().toString());
        tag.putDouble("RouterRange", Double.MAX_VALUE);

        CompoundTag rData = router.getCore().persistentData;
        if (rData != null && rData.getBoolean("DHCPServerEnabled")) {
            CompoundTag leases = rData.contains("DHCPLeases") ? rData.getCompound("DHCPLeases") : new CompoundTag();
            CompoundTag deviceTypes = rData.contains("DeviceTypes") ? rData.getCompound("DeviceTypes") : new CompoundTag();
            String assignedIp = "";

            if (leases.contains(deviceId)) {
                assignedIp = leases.getString(deviceId);
            } else {
                String baseIp = rData.getString("DHCPBaseIP");
                int start = rData.getInt("DHCPStartOctet");
                int size = rData.getInt("DHCPPoolSize");

                for (int i = 0; i < size; i++) {
                    String testIp = baseIp + "." + (start + i);
                    boolean used = false;
                    for (String key : leases.getAllKeys()) {
                        if (leases.getString(key).equals(testIp)) {
                            used = true;
                            break;
                        }
                    }
                    if (!used) {
                        assignedIp = testIp;
                        break;
                    }
                }

                if (assignedIp.isEmpty()) {
                    for (String key : leases.getAllKeys()) {
                        if (key.length() == 36 && key.split("-").length == 5) {
                            assignedIp = leases.getString(key);
                            leases.remove(key);
                            deviceTypes.remove(key);
                            break;
                        }
                    }
                }

                if (!assignedIp.isEmpty()) {
                    leases.putString(deviceId, assignedIp);
                    deviceTypes.putString(deviceId, deviceType);
                    rData.put("DHCPLeases", leases);
                    rData.put("DeviceTypes", deviceTypes);
                    router.setChanged();
                    router.sync();
                }
            }

            if (!assignedIp.isEmpty()) {
                tag.putString("IPAddress", assignedIp);
                if (player != null) {
                    player.displayClientMessage(Component.translatable(msgRegistered, assignedIp).withStyle(net.minecraft.ChatFormatting.GREEN), true);
                }
            } else {
                if (player != null) {
                    player.displayClientMessage(Component.translatable(msgFailedIp).withStyle(net.minecraft.ChatFormatting.RED), true);
                }
            }
        } else {
            if (player != null) {
                player.displayClientMessage(Component.translatable(msgDhcpDisabled).withStyle(net.minecraft.ChatFormatting.RED), true);
            }
        }

        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return true;
    }

    // ------------------------------------------------------------------
    // IP アドレス計算（旧 IPUtils）
    // ------------------------------------------------------------------

    // IP文字列("192.64.1.10")を32bit整数のlong値に変換する
    public static long ipToLong(String ipAddress) {
        if (ipAddress == null || ipAddress.isEmpty()) return 0;
        String[] octets = ipAddress.split("\\.");
        if (octets.length != 4) return 0;

        long result = 0;
        try {
            for (int i = 0; i < 4; i++) {
                long octet = Long.parseLong(octets[i]);
                if (octet < 0 || octet > 255) return 0;
                result |= octet << (24 - (8 * i));
            }
        } catch (NumberFormatException e) {
            return 0;
        }
        return result;
    }

    // 32bit整数をIP文字列に戻す
    public static String longToIp(long ip) {
        return ((ip >> 24) & 0xFF) + "." +
                ((ip >> 16) & 0xFF) + "." +
                ((ip >> 8) & 0xFF) + "." +
                (ip & 0xFF);
    }

    // 2つのIPアドレスが、指定されたサブネットマスク上で同じネットワークに属しているか判定する
    public static boolean isSameSubnet(String ip1, String ip2, String subnetMask) {
        long addr1 = ipToLong(ip1);
        long addr2 = ipToLong(ip2);
        long mask = ipToLong(subnetMask);

        if (addr1 == 0 || addr2 == 0 || mask == 0) return false;

        // 論理積(AND演算)によるネットワークアドレスの一致判定
        return (addr1 & mask) == (addr2 & mask);
    }

    // IPアドレス形式として正しいかバリデーション
    public static boolean isValidIp(String ip) {
        return ipToLong(ip) != 0 || "0.0.0.0".equals(ip);
    }

    // ------------------------------------------------------------------
    // WAN ノード表（旧 McNetManager）
    // ------------------------------------------------------------------

    // WAN(グローバルIP)のルーティングテーブルのみを残す
    private static final Map<String, ServerLuaVM> ACTIVE_WAN_NODES = new ConcurrentHashMap<>();

    public static void registerWanNode(String ip, ServerLuaVM vm) {
        if (ip != null && !ip.isEmpty() && !"0.0.0.0".equals(ip)) {
            ACTIVE_WAN_NODES.put(ip, vm);
        }
    }

    public static void unregisterWanNode(String ip) {
        if (ip != null && !ip.isEmpty()) {
            ACTIVE_WAN_NODES.remove(ip);
        }
    }

    public static ServerLuaVM getWanNode(String ip) {
        return ACTIVE_WAN_NODES.get(ip);
    }

    public static Map<String, ServerLuaVM> getAllWanNodes() {
        return ACTIVE_WAN_NODES;
    }

    public static boolean canCommunicateWAN(String srcIp, String destIp) {
        ServerLuaVM srcVm = ACTIVE_WAN_NODES.get(srcIp);
        ServerLuaVM destVm = ACTIVE_WAN_NODES.get(destIp);

        if (srcVm == null || destVm == null) return false;

        // ★修正: getCore() を経由してルーター機能が有効か判定
        if (srcVm instanceof CoreMachineServerLuaVM cvmSrc && destVm instanceof CoreMachineServerLuaVM cvmDest) {
            if (cvmSrc.simpleMachine != null && cvmDest.simpleMachine != null) {
                return cvmSrc.simpleMachine.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER)
                        && cvmDest.simpleMachine.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER);
            }
        }
        return false;
    }
}