package com.nishiyu.lunex.api.machine;

import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.lua.CoreMachineServerLuaVM;
import com.nishiyu.lunex.network.mcnet.DeviceAPIRegistry;
import com.nishiyu.lunex.network.mcnet.MCNetUtil;
import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import com.nishiyu.lunex.lua.ServerLuaVM;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.luaj.vm2.LuaTable;

import java.util.List;

public class NetAPI {
    private ServerLuaVM vm;

    public NetAPI(ServerLuaVM vm) { this.vm = vm; }




    private CompoundTag getBeData(BlockEntity be) {
        // ★修正: SimpleMachineBlockEntity の場合は getCore() の NBT を返す
        if (be instanceof SimpleMachineBlockEntity sm && sm.getCore() != null) {
            return sm.getCore().persistentData;
        }
        return be.getPersistentData();
    }

    private String getDeviceType(BlockEntity be) {
        if (be == null || be.getLevel() == null) return "unknown";
        String rawType = BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock()).toString();
        return DeviceAPIRegistry.getDeviceTypeFromBlockName(rawType);
    }

    private SimpleMachineBlockEntity findConnectedRouter() {
        SimpleMachineBlockEntity machine = ((CoreMachineServerLuaVM) vm).simpleMachine;
        if (machine == null || machine.getLevel() == null || machine.getCore() == null) return null;

        // ★修正: activeFeatures の参照を getCore() 経由に変更
        if (machine.isMainframeMaster && machine.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER)) {
            return machine;
        }

        CompoundTag data = getBeData(machine);
        if (data != null && data.contains("RouterPos")) {
            BlockPos routerPos = BlockPos.of(data.getLong("RouterPos"));
            BlockEntity be = machine.getLevel().getBlockEntity(routerPos);
            if (be instanceof SimpleMachineBlockEntity router && router.isMainframeMaster && router.getCore() != null && router.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER)) {
                return router;
            }
        }
        return null;
    }

    @LuaFunction(
            value = "ネットワーク設定を行います。",
            en = "Configures the network settings.",
            args = {"str:ip", "str:subnet", "str:gateway"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean setConfig(String ip, String subnet, String gateway) {
        if (!MCNetUtil.isValidIp(ip) || !MCNetUtil.isValidIp(subnet) || !MCNetUtil.isValidIp(gateway)) return false;
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity machine = ((CoreMachineServerLuaVM) vm).simpleMachine;
            if (machine == null) return false;

            CompoundTag data = getBeData(machine);
            if (data != null) {
                data.putString("IPAddress", ip);
                data.putString("SubnetMask", subnet);
                data.putString("DefaultGateway", gateway);
                machine.setChanged();
                return true;
            }
            return false;
        });
    }

    @LuaFunction(
            value = "現在のIPアドレスを取得します。",
            en = "Returns the current IP address.",
            args = {},
            rets = {"str:ip"},
            isAsync = false
    )
    public String getIp() {
        SimpleMachineBlockEntity machine = ((CoreMachineServerLuaVM) vm).simpleMachine;
        if (machine == null) return "0.0.0.0";
        CompoundTag data = getBeData(machine);
        return (data != null && data.contains("IPAddress")) ? data.getString("IPAddress") : "0.0.0.0";
    }

    @LuaFunction(
            value = "現在のサブネットマスクを取得します。",
            en = "Returns the current subnet mask.",
            args = {},
            rets = {"str:subnet"},
            isAsync = false
    )
    public String getSubnet() {
        SimpleMachineBlockEntity machine = ((CoreMachineServerLuaVM) vm).simpleMachine;
        if (machine == null) return "0.0.0.0";
        CompoundTag data = getBeData(machine);
        return (data != null && data.contains("SubnetMask")) ? data.getString("SubnetMask") : "0.0.0.0";
    }

    @LuaFunction(
            value = "現在のデフォルトゲートウェイを取得します。",
            en = "Returns the current default gateway.",
            args = {},
            rets = {"str:gateway"},
            isAsync = false
    )
    public String getGateway() {
        SimpleMachineBlockEntity machine = ((CoreMachineServerLuaVM) vm).simpleMachine;
        if (machine == null) return "0.0.0.0";
        CompoundTag data = getBeData(machine);
        return (data != null && data.contains("DefaultGateway")) ? data.getString("DefaultGateway") : "0.0.0.0";
    }

    @LuaFunction(
            value = "指定したIPアドレスに向けてデータを送信します。",
            en = "Sends data to the given IP address.",
            args = {"str:targetIp", "num:port", "str:data"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean send(String targetIp, int port, String data) {
        String myIp = getIp();
        String mySubnet = getSubnet();

        if ("0.0.0.0".equals(myIp) || "0.0.0.0".equals(targetIp)) return false;

        if ("127.0.0.1".equals(targetIp) || myIp.equals(targetIp)) {
            com.nishiyu.lunex.api.LuaEvents.NET_RECEIVE.get().fire(vm, "127.0.0.1", port, data);
            return true;
        }

        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = findConnectedRouter();
            if (router == null) {
                com.nishiyu.lunex.api.LuaEvents.SYSTEM_MESSAGE.get().fire(vm, "Network Error: Gateway unreachable. (No Router found)");
                return false;
            }

            boolean isSameSubnet = MCNetUtil.isSameSubnet(myIp, targetIp, mySubnet);

            if (isSameSubnet) {
                List<BlockPos> connected = MCNetUtil.getConnectedDevices(router.getLevel(), router.getBlockPos());
                BlockPos targetPos = null;

                for (BlockPos p : connected) {
                    BlockEntity be = router.getLevel().getBlockEntity(p);
                    if (be != null) {
                        CompoundTag tag = getBeData(be);
                        if (targetIp.equals(tag.getString("IPAddress"))) {
                            targetPos = p;
                            break;
                        }
                    }
                }

                if (targetPos != null) {
                    BlockEntity targetBe = router.getLevel().getBlockEntity(targetPos);
                    // ★修正: getCore()経由のVMにアクセスする
                    if (targetBe instanceof SimpleMachineBlockEntity targetMachine && targetMachine.getCore() != null && targetMachine.getCore().vm != null && targetMachine.getCore().vm.isRunning) {
                        com.nishiyu.lunex.api.LuaEvents.NET_RECEIVE.get().fire(targetMachine.getCore().vm, myIp, port, data);
                        return true;
                    }
                }
            } else {
                // ★修正: getCore()経由のNBTやVMにアクセスする
                if (router.getCore().persistentData.getBoolean("IsRunningStatus") || (router.getCore().vm != null && router.getCore().vm.isRunning)) {
                    boolean sent = false;
                    for (ServerLuaVM wanNode : MCNetUtil.getAllWanNodes().values()) {
                        String routerWanIp = router.getCore().persistentData.contains("AssignedWanIP") ? router.getCore().persistentData.getString("AssignedWanIP") : "0.0.0.0";
                        com.nishiyu.lunex.api.LuaEvents.NET_WAN_RECEIVE.get().fire(wanNode, routerWanIp, port, data);
                        sent = true;
                    }
                    return sent;
                }
            }
            return false;
        });
    }

    @LuaFunction(
            value = "ドメイン名からIPを解決します。",
            en = "Resolves a domain name to an IP.",
            args = {"str:domain"},
            rets = {"str:ip"},
            isAsync = true
    )
    public String resolve(String domain) {
        if (domain == null || domain.isEmpty()) return null;
        if (MCNetUtil.isValidIp(domain)) return domain;

        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = findConnectedRouter();
            if (router != null && router.getCore() != null) {
                // ★修正: getCore() 経由に変更
                CompoundTag rData = router.getCore().persistentData;
                if (rData != null && rData.getBoolean("DNSServerEnabled")) {
                    CompoundTag records = rData.getCompound("DNSRecords");
                    if (records.contains(domain)) {
                        return records.getString(domain);
                    }
                }
            }
            return null;
        });
    }

    @LuaFunction(
            value = "ネットワークに接続されている全デバイスのリスト(ip, type, tag)を返します。",
            en = "Returns every device connected to the network (ip, type, tag).",
            args = {},
            rets = {"table:devices"},
            isAsync = true
    )
    public LuaTable scan() {
        return vm.executeInMainThreadSync(() -> {
            LuaTable result = new LuaTable();
            SimpleMachineBlockEntity router = findConnectedRouter();
            if (router == null) return result;
            Level level = router.getLevel();
            if (level == null) return result;

            int index = 1;

            List<BlockPos> connected = MCNetUtil.getConnectedDevices(level, router.getBlockPos());
            for (BlockPos pos : connected) {
                BlockEntity be = level.getBlockEntity(pos);
                if (be != null) {
                    CompoundTag data = getBeData(be);
                    if (data != null && data.contains("IPAddress")) {
                        String ip = data.getString("IPAddress");
                        if (ip != null && !ip.isEmpty() && !"0.0.0.0".equals(ip)) {
                            LuaTable dev = new LuaTable();
                            dev.set("ip", ip);
                            dev.set("type", getDeviceType(be));
                            dev.set("tag", data.getString("NetworkTag"));
                            result.set(index++, dev);
                        }
                    }
                }
            }

            // ★修正: getCore() 経由に変更
            CompoundTag rData = router.getCore().persistentData;
            if (rData != null && rData.contains("DHCPLeases")) {
                CompoundTag leases = rData.getCompound("DHCPLeases");
                for (String macOrUuid : leases.getAllKeys()) {
                    if (macOrUuid.length() == 36 && macOrUuid.split("-").length == 5) {
                        LuaTable dev = new LuaTable();
                        dev.set("ip", leases.getString(macOrUuid));
                        dev.set("type", "portable_screen");
                        dev.set("tag", "");
                        result.set(index++, dev);
                    }
                }
            }

            return result;
        });
    }

    @LuaFunction(
            value = "指定したブロックタイプのIP一覧を取得します。",
            en = "Returns the IPs of the given block type.",
            args = {"str:type"},
            rets = {"table:ips"},
            isAsync = true
    )
    public LuaTable getIPsByType(String type) {
        return vm.executeInMainThreadSync(() -> {
            LuaTable result = new LuaTable();
            LuaTable all = scan();
            int index = 1;
            for (int i = 1; i <= all.length(); i++) {
                LuaTable dev = (LuaTable) all.get(i);
                if (type.equalsIgnoreCase(dev.get("type").tojstring())) {
                    result.set(index++, dev.get("ip"));
                }
            }
            return result;
        });
    }

    @LuaFunction(
            value = "指定したネットワークタグのIP一覧を取得します。",
            en = "Returns the IPs that have the given network tag.",
            args = {"str:tag"},
            rets = {"table:ips"},
            isAsync = true
    )
    public LuaTable getIPsByTag(String tag) {
        return vm.executeInMainThreadSync(() -> {
            LuaTable result = new LuaTable();
            LuaTable all = scan();
            int index = 1;
            for (int i = 1; i <= all.length(); i++) {
                LuaTable dev = (LuaTable) all.get(i);
                if (tag.equals(dev.get("tag").tojstring())) {
                    result.set(index++, dev.get("ip"));
                }
            }
            return result;
        });
    }

    @LuaFunction(
            value = "このデバイスにネットワークタグを設定します。（検索用）",
            en = "Sets a network tag on this device (for lookups).",
            args = {"str:tag"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean setTag(String tag) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity machine = ((CoreMachineServerLuaVM) vm).simpleMachine;
            if (machine == null || machine.getCore() == null) return false;

            // ★修正: getCore() 経由に変更
            machine.getCore().setMachineLabel(tag);
            return true;
        });
    }
}