package com.nishiyu.lunex.script.machine;

import com.nishiyu.lunex.common.block.PrinterBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.machine.frame.MainframeScanner;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * マシンの端末の操作（{@code SimpleMachineActionC2SPacket}。PL-6）。1 行の実行・消去・{@code /wipe}・{@code /help}・
 * {@code /assemble}・書き出し（プリンターのディスク）。
 */
public final class MachineConsole {

    private MachineConsole() {
    }

    public static void handle(SimpleMachineBlockEntity machine, ServerPlayer player, String action, String name, String payload) {
        if (machine.getCore() == null) return;
        MachineHost host = machine.getCore().script();
        if (host == null) return;
        host.setOperator(player.getUUID());
        Level level = machine.getLevel();
        switch (action) {
            case "execute" -> host.execute(payload);
            case "clear" -> host.clearLog();
            case "wipe" -> host.wipe();
            case "help" -> {
                host.system("§e--- Available Commands ---§r");
                host.system("  /help     - Show this help message");
                host.system("  /clear    - Clear the screen");
                host.system("  /wipe     - Stop the program and wipe the terminal");
                host.system("  /assemble - Attempt to assemble the mainframe");
                host.system("  /exit     - Close the terminal");
                host.system("  Lunex Script: one statement or expression per line (e.g. 1 + 2, machine.getLabel())");
            }
            case "assemble" -> {
                if (machine.isMainframeMaster) {
                    host.system("§cMainframe is already assembled.§r");
                } else if (level != null && !MainframeScanner.attemptFormMainframe(level, machine.getBlockPos(), player)) {
                    host.system("§cFailed to assemble mainframe. Invalid structure.§r");
                }
            }
            case "unknown_cmd" -> host.system("§cUnknown command: " + payload + "§r");
            case "export" -> {
                String code = host.exportProgram();
                if (code.isEmpty()) {
                    host.system("§cNo valid program to export.§r");
                    break;
                }
                String file = MachineHost.fileName(name);
                if (level == null) break;
                for (Direction dir : Direction.values()) {
                    BlockEntity neighbor = level.getBlockEntity(machine.getBlockPos().relative(dir));
                    if (neighbor instanceof PrinterBlockEntity printer && printer.createDisc(file, code)) {
                        host.system("§a[Success] Program '" + file + "' exported to disk.§r");
                        break;
                    }
                }
            }
            default -> {
            }
        }
        machine.sync();
    }
}
