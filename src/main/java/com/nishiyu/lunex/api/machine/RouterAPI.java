package com.nishiyu.lunex.api.machine;

import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.lua.CoreMachineServerLuaVM;
import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import com.nishiyu.lunex.lua.ServerLuaVM;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.luaj.vm2.LuaTable;

public class RouterAPI {
    private ServerLuaVM vm;

    public RouterAPI(ServerLuaVM vm) { this.vm = vm; }




    private SimpleMachineBlockEntity getTargetRouter(String targetStr) {
        SimpleMachineBlockEntity machine = ((CoreMachineServerLuaVM) vm).simpleMachine;
        if (machine == null || machine.getCore() == null || targetStr == null || targetStr.isEmpty()) return null;

        // ★修正: getCore() の activeFeatures を判定
        if (targetStr.equals("self") || targetStr.equals("localhost")) {
            if (machine.isMainframeMaster && machine.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER)) {
                return machine;
            }
            return null;
        }

        BlockPos pos = machine.resolveDevice(targetStr);
        if (pos != null && machine.getLevel() != null) {
            net.minecraft.world.level.block.entity.BlockEntity be = machine.getLevel().getBlockEntity(pos);
            if (be instanceof SimpleMachineBlockEntity sm && sm.isMainframeMaster && sm.getCore() != null && sm.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER)) {
                return sm;
            }
        }
        return null;
    }

    @LuaFunction(
            value = "指定したルーターのDHCPサーバーを起動し、設定を適用します。",
            en = "Starts the DHCP server of the given router with the given settings.",
            args = {"str:target", "str:baseIp", "num:startOctet", "num:poolSize", "str:subnet", "str:gateway"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean startDHCPServer(String target, String baseIp, int startOctet, int poolSize, String subnet, String gateway) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = getTargetRouter(target);
            if (router != null && router.getCore() != null) {
                // ★修正: getCore() の persistentData を使用
                CompoundTag data = router.getCore().persistentData;
                data.putBoolean("DHCPServerEnabled", true);
                data.putString("DHCPBaseIP", baseIp);
                data.putInt("DHCPStartOctet", startOctet);
                data.putInt("DHCPPoolSize", poolSize);
                data.putString("DHCPSubnet", subnet);
                data.putString("DHCPGateway", gateway);
                if (!data.contains("DHCPLeases")) data.put("DHCPLeases", new CompoundTag());
                router.setChanged();
                if(router.getCore().vm != null) com.nishiyu.lunex.api.LuaEvents.NETWORK_UPDATED.get().fireEvenIfStopped(router.getCore().vm);
                return true;
            }
            return false;
        });
    }

    @LuaFunction(
            value = "指定したルーターのDHCPサーバーを停止します。",
            en = "Stops the DHCP server of the given router.",
            args = {"str:target"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean stopDHCPServer(String target) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = getTargetRouter(target);
            if (router != null && router.getCore() != null) {
                // ★修正: getCore() 経由に変更
                router.getCore().persistentData.putBoolean("DHCPServerEnabled", false);
                router.setChanged();
                return true;
            }
            return false;
        });
    }

    @LuaFunction(
            value = "指定したルーターのDNSサーバーを有効化します。",
            en = "Enables the DNS server of the given router.",
            args = {"str:target"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean startDNSServer(String target) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = getTargetRouter(target);
            if (router != null && router.getCore() != null) {
                // ★修正: getCore() 経由に変更
                router.getCore().persistentData.putBoolean("DNSServerEnabled", true);
                if (!router.getCore().persistentData.contains("DNSRecords"))
                    router.getCore().persistentData.put("DNSRecords", new CompoundTag());
                router.setChanged();
                return true;
            }
            return false;
        });
    }

    @LuaFunction(
            value = "指定したルーターのDNSにAレコードを登録します。",
            en = "Adds an A record to the DNS of the given router.",
            args = {"str:target", "str:domain", "str:ip"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean addDNSRecord(String target, String domain, String ip) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = getTargetRouter(target);
            // ★修正: getCore() 経由に変更
            if (router != null && router.getCore() != null && router.getCore().persistentData.getBoolean("DNSServerEnabled")) {
                CompoundTag records = router.getCore().persistentData.getCompound("DNSRecords");
                records.putString(domain, ip);
                router.getCore().persistentData.put("DNSRecords", records);
                router.setChanged();
                return true;
            }
            return false;
        });
    }

    @LuaFunction(
            value = "指定したルーターのWAN IPを取得します。",
            en = "Returns the WAN IP of the given router.",
            args = {"str:target"},
            rets = {"str:wanIp"},
            isAsync = false
    )
    public String getWanIp(String target) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = getTargetRouter(target);
            // ★修正: getCore() 経由に変更
            return (router != null && router.getCore() != null && router.getCore().persistentData.contains("AssignedWanIP"))
                    ? router.getCore().persistentData.getString("AssignedWanIP")
                    : "0.0.0.0";
        });
    }

    @LuaFunction(
            value = "指定したポートに届いたパケットを、指定したIPへ転送するルールを追加します。",
            en = "Adds a rule that forwards packets arriving on the given port to the given IP.",
            args = {"str:target", "num:port", "str:destIp"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean setPortForward(String target, int port, String destIp) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = getTargetRouter(target);
            if (router != null && router.getCore() != null) {
                // ★修正: getCore() 経由に変更
                CompoundTag pfTag = router.getCore().persistentData.contains("PortForwards") ? router.getCore().persistentData.getCompound("PortForwards") : new CompoundTag();
                pfTag.putString(String.valueOf(port), destIp);
                router.getCore().persistentData.put("PortForwards", pfTag);
                router.setChanged();
                return true;
            }
            return false;
        });
    }

    @LuaFunction(
            value = "指定したポートの転送ルールを削除します。",
            en = "Removes the forwarding rule of the given port.",
            args = {"str:target", "num:port"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean removePortForward(String target, int port) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = getTargetRouter(target);
            // ★修正: getCore() 経由に変更
            if (router != null && router.getCore() != null && router.getCore().persistentData.contains("PortForwards")) {
                CompoundTag pfTag = router.getCore().persistentData.getCompound("PortForwards");
                pfTag.remove(String.valueOf(port));
                router.getCore().persistentData.put("PortForwards", pfTag);
                router.setChanged();
                return true;
            }
            return false;
        });
    }

    @LuaFunction(
            value = "ルーターを通過する特定のデータ文字列を置換するルールを追加します。",
            en = "Adds a rule that replaces a data string passing through the router.",
            args = {"str:target", "num:port", "str:targetStr", "str:replaceStr"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean addReplaceRule(String target, int port, String targetStr, String replaceStr) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = getTargetRouter(target);
            if (router != null && router.getCore() != null) {
                // ★修正: getCore() 経由に変更
                ListTag rules = router.getCore().persistentData.contains("ReplaceRules") ? router.getCore().persistentData.getList("ReplaceRules", Tag.TAG_COMPOUND) : new ListTag();
                CompoundTag rule = new CompoundTag();
                rule.putInt("port", port);
                rule.putString("search", targetStr);
                rule.putString("replace", replaceStr);
                rules.add(rule);
                router.getCore().persistentData.put("ReplaceRules", rules);
                router.setChanged();
                return true;
            }
            return false;
        });
    }

    @LuaFunction(
            value = "設定されているデータ置換ルールをすべてクリアします。",
            en = "Clears every data replacement rule.",
            args = {"str:target"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean clearReplaceRules(String target) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = getTargetRouter(target);
            if (router != null && router.getCore() != null) {
                // ★修正: getCore() 経由に変更
                router.getCore().persistentData.remove("ReplaceRules");
                router.setChanged();
                return true;
            }
            return false;
        });
    }

    @LuaFunction(
            value = "特定の送信元IPからの通信をブロック（または許可）するフィルタを追加します。",
            en = "Adds a filter that blocks (or allows) traffic from a source IP.",
            args = {"str:target", "str:ip", "bool:isBlocked"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean addFilterRule(String target, String ip, boolean isBlocked) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = getTargetRouter(target);
            if (router != null && router.getCore() != null) {
                // ★修正: getCore() 経由に変更
                CompoundTag filters = router.getCore().persistentData.contains("FilterRules") ? router.getCore().persistentData.getCompound("FilterRules") : new CompoundTag();
                filters.putBoolean(ip, isBlocked);
                router.getCore().persistentData.put("FilterRules", filters);
                router.setChanged();
                return true;
            }
            return false;
        });
    }

    @LuaFunction(
            value = "ルーターが中継した直近のパケットのログ（送信元、送信先、ポート、データなど）を取得します。",
            en = "Returns the log of recent packets relayed by the router (source, destination, port, data, ...).",
            args = {"str:target"},
            rets = {"table:logs"},
            isAsync = false
    )
    public LuaTable getPacketLogs(String target) {
        return vm.executeInMainThreadSync(() -> {
            LuaTable logTable = new LuaTable();
            SimpleMachineBlockEntity router = getTargetRouter(target);
            // ★修正: getCore() 経由に変更
            if (router != null && router.getCore() != null && router.getCore().persistentData.contains("PacketLogs")) {
                ListTag logs = router.getCore().persistentData.getList("PacketLogs", Tag.TAG_COMPOUND);
                for (int i = 0; i < logs.size(); i++) {
                    CompoundTag logEntry = logs.getCompound(i);
                    LuaTable entryTable = new LuaTable();
                    entryTable.set("srcIp", logEntry.getString("srcIp"));
                    entryTable.set("destIp", logEntry.getString("destIp"));
                    entryTable.set("port", logEntry.getInt("port"));
                    entryTable.set("data", logEntry.getString("data"));
                    entryTable.set("time", logEntry.getLong("time"));
                    logTable.set(i + 1, entryTable);
                }
            }
            return logTable;
        });
    }

    @LuaFunction(
            value = "ルーターに記録されているパケットログをクリアします。",
            en = "Clears the packet logs recorded by the router.",
            args = {"str:target"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean clearPacketLogs(String target) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity router = getTargetRouter(target);
            if (router != null && router.getCore() != null) {
                // ★修正: getCore() 経由に変更
                router.getCore().persistentData.remove("PacketLogs");
                router.setChanged();
                return true;
            }
            return false;
        });
    }
}