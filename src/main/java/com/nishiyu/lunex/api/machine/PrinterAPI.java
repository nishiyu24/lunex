package com.nishiyu.lunex.api.machine;

import com.nishiyu.lunex.common.block.PrinterBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.lua.CoreMachineServerLuaVM;
import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import com.nishiyu.lunex.lua.ServerLuaVM;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.luaj.vm2.LuaValue;

public class PrinterAPI {
    private ServerLuaVM vm;

    public PrinterAPI(ServerLuaVM vm) { this.vm = vm; }




    private PrinterBlockEntity getPrinter(String targetStr) {
        SimpleMachineBlockEntity machine = ((CoreMachineServerLuaVM) vm).simpleMachine;
        if (machine == null || targetStr == null) return null;

        BlockPos targetPos = machine.resolveDevice(targetStr);

        if (targetPos != null && machine.getLevel() != null) {
            BlockEntity be = machine.getLevel().getBlockEntity(targetPos);
            if (be instanceof PrinterBlockEntity printer) {
                return printer;
            }
        }
        return null;
    }

    @LuaFunction(
            value = "ディスクにプログラムを書き込みます。",
            en = "Writes a program to a disc.",
            args = {"str:target", "str:scriptName", "str:code"},
            rets = {"bool:success"}
    )
    public LuaValue writeDisc(String targetStr, String scriptName, String code) {
        return vm.executeInMainThreadSync(() -> {
            PrinterBlockEntity printer = getPrinter(targetStr);
            if (printer == null) return LuaValue.FALSE;

            boolean result = printer.createDisc(scriptName, code);
            return LuaValue.valueOf(result);
        });
    }

    @LuaFunction(
            value = "本を印刷します。",
            en = "Prints a book.",
            args = {"str:target", "str:title", "str:content"},
            rets = {"bool:success"}
    )
    public LuaValue printBook(String targetStr, String title, String content) {
        return vm.executeInMainThreadSync(() -> {
            PrinterBlockEntity printer = getPrinter(targetStr);
            if (printer == null) return LuaValue.FALSE;

            return LuaValue.valueOf(printer.printBook(title, content));
        });
    }
}