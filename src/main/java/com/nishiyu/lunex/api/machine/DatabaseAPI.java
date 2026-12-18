package com.nishiyu.lunex.api.machine;

import com.nishiyu.lunex.common.block.DatabaseBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.machine.frame.MainframeCore.IResourceProvider;
import com.nishiyu.lunex.lua.CoreMachineServerLuaVM;
import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import com.nishiyu.lunex.lua.ServerLuaVM;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

import java.util.Map;

public class DatabaseAPI {
    private ServerLuaVM vm;

    public DatabaseAPI(ServerLuaVM vm) { this.vm = vm; }




    private SimpleMachineBlockEntity getMainframe(String targetStr) {
        SimpleMachineBlockEntity machine = ((CoreMachineServerLuaVM) vm).simpleMachine;
        if (machine == null) return null;
        if ("self".equals(targetStr) || "localhost".equals(targetStr)) return machine;

        BlockPos pos = vm.getOrCreateAPI(DeviceAPI.class, DeviceAPI::new).getActionTargetPos(targetStr);
        if (pos != null && machine.getLevel() != null) {
            BlockEntity be = machine.getLevel().getBlockEntity(pos);
            if (be instanceof SimpleMachineBlockEntity master && master.isMainframeMaster) {
                return master;
            }
        }
        return null;
    }

    @LuaFunction(
            value = "データベースのストレージ使用量を文字列形式（使用数 / 最大数）で取得します。",
            en = "Returns the database storage usage as text (used / max).",
            args = {"str:target"},
            rets = {"str:usage"},
            isAsync = false
    )
    public String getUsage(String targetStr) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity master = getMainframe(targetStr);
            if (master == null) return "0 / 0";

            // ★修正: getCore()経由に変更
            long used = master.getCore().getResourceAmount("item");
            long max = master.getCore().getResourceCapacity("item");
            return String.format("%d / %d", used, max);
        });
    }

    @LuaFunction(
            value = "データベースの現在の使用容量（アイテム個数）を取得します。",
            en = "Returns the current usage of the database (item count).",
            args = {"str:target"},
            rets = {"num:usedCount"},
            isAsync = false
    )
    public int getUsedCount(String targetStr) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity master = getMainframe(targetStr);
            if (master == null) return 0;
            // ★修正: getCore()経由に変更
            return (int) master.getCore().getResourceAmount("item");
        });
    }

    @LuaFunction(
            value = "データベースの最大容量（アイテム個数）を取得します。",
            en = "Returns the maximum capacity of the database (item count).",
            args = {"str:target"},
            rets = {"num:maxCount"},
            isAsync = false
    )
    public int getMaxCount(String targetStr) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity master = getMainframe(targetStr);
            if (master == null) return 0;
            // ★修正: getCore()経由に変更
            return (int) master.getCore().getResourceCapacity("item");
        });
    }

    @LuaFunction(
            value = "指定した動的リソース（item, energy, gas, mana等）の現在の使用量を取得します。",
            en = "Returns the current usage of the given dynamic resource (item, energy, gas, mana, ...).",
            args = {"str:target", "str:resourceType"},
            rets = {"num:used"},
            isAsync = false
    )
    public int getResourceUsage(String targetStr, String resourceType) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity master = getMainframe(targetStr);
            if (master == null) return 0;
            // ★修正: getCore()経由に変更
            return (int) master.getCore().getResourceAmount(resourceType);
        });
    }

    @LuaFunction(
            value = "指定した動的リソース（item, energy, gas, mana等）の最大容量を取得します。",
            en = "Returns the maximum capacity of the given dynamic resource (item, energy, gas, mana, ...).",
            args = {"str:target", "str:resourceType"},
            rets = {"num:max"},
            isAsync = false
    )
    public int getResourceCapacity(String targetStr, String resourceType) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity master = getMainframe(targetStr);
            if (master == null) return 0;
            // ★修正: getCore()経由に変更
            return (int) master.getCore().getResourceCapacity(resourceType);
        });
    }

    @LuaFunction(
            value = "Mainframeに登録されているすべてのリソース情報をテーブルで取得します。",
            en = "Returns every resource registered on the mainframe as a table.",
            args = {"str:target"},
            rets = {"table:resources"},
            isAsync = false
    )
    public LuaTable getResources(String targetStr) {
        return vm.executeInMainThreadSync(() -> {
            LuaTable result = new LuaTable();
            SimpleMachineBlockEntity master = getMainframe(targetStr);
            if (master == null) return result;

            // ★修正: getCore()経由に変更
            for (Map.Entry<String, IResourceProvider> entry : master.getCore().resourceProviders.entrySet()) {
                LuaTable info = new LuaTable();
                info.set("amount", LuaValue.valueOf(entry.getValue().getAmount()));
                info.set("capacity", LuaValue.valueOf(entry.getValue().getCapacity()));
                result.set(entry.getKey(), info);
            }
            return result;
        });
    }

    @LuaFunction(
            value = "プログラム（文字列コード）をデータベースにアップロード(保存)します。",
            en = "Uploads (saves) a program (source code as a string) to the database.",
            args = {"str:target", "str:programName", "str:code"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean uploadProgram(String targetStr, String programName, String code) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity master = getMainframe(targetStr);
            if (master == null || master.getLevel() == null || programName == null || code == null) return false;

            for (BlockPos dbPos : master.mainframeParts) {
                if (master.getLevel().getBlockEntity(dbPos) instanceof DatabaseBlockEntity db) {
                    if (db.storedPrograms.containsKey(programName)) {
                        db.storedPrograms.put(programName, code);
                        db.setChanged();
                        return true;
                    }
                }
            }

            for (BlockPos dbPos : master.mainframeParts) {
                if (master.getLevel().getBlockEntity(dbPos) instanceof DatabaseBlockEntity db) {
                    if (db.getUsedCount() + 5 <= db.getMaxCapacity()) {
                        db.storedPrograms.put(programName, code);
                        db.setChanged();
                        return true;
                    }
                }
            }
            return false;
        });
    }

    @LuaFunction(
            value = "データベースからプログラム（文字列コード）をダウンロード(取得)します。",
            en = "Downloads a program (source code as a string) from the database.",
            args = {"str:target", "str:programName"},
            rets = {"str:code"},
            isAsync = false
    )
    public String downloadProgram(String targetStr, String programName) {
        return vm.executeInMainThreadSync(() -> {
            SimpleMachineBlockEntity master = getMainframe(targetStr);
            if (master == null || master.getLevel() == null) return null;

            for (BlockPos dbPos : master.mainframeParts) {
                if (master.getLevel().getBlockEntity(dbPos) instanceof DatabaseBlockEntity db) {
                    if (db.storedPrograms.containsKey(programName)) {
                        return db.storedPrograms.get(programName);
                    }
                }
            }
            return null;
        });
    }

    @LuaFunction(
            value = "データベースに保存されているプログラム名のリストを取得します。",
            en = "Returns the names of the programs stored in the database.",
            args = {"str:target"},
            rets = {"table:programs"},
            isAsync = false
    )
    public LuaTable listPrograms(String targetStr) {
        return vm.executeInMainThreadSync(() -> {
            LuaTable result = new LuaTable();
            SimpleMachineBlockEntity master = getMainframe(targetStr);
            if (master == null || master.getLevel() == null) return result;

            int i = 1;
            for (BlockPos dbPos : master.mainframeParts) {
                if (master.getLevel().getBlockEntity(dbPos) instanceof DatabaseBlockEntity db) {
                    for (String name : db.storedPrograms.keySet()) {
                        result.set(i++, LuaValue.valueOf(name));
                    }
                }
            }
            return result;
        });
    }
}