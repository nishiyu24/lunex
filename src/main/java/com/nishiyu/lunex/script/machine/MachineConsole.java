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
 * {@code /assemble}・書き出し（プリンターのディスク）・{@code /edit}（ブラウザのエディタをこのマシンに結び付けて開く。PL-6c）・
 * 組み立て後の端末を開く（Overview の「Terminal」）。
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
                host.system("  /edit [file] - Open this machine's programs in the browser editor");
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
            case "edit" -> openEditor(machine, host, player, payload);
            case "terminal" -> openTerminal(machine, player);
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

    // ==========================================
    // エディタ（PL-6c）
    // ==========================================

    /** 使ってよいか（個人用のマシンは持ち主だけ。{@code machine_command} と同じ規則）。 */
    public static boolean mayUse(SimpleMachineBlockEntity machine, ServerPlayer player) {
        var data = machine.getCore().persistentData;
        if (!data.getBoolean("IsPrivateMode") || !data.hasUUID("OwnerUUID")) return true;
        return data.getUUID("OwnerUUID").equals(player.getUUID());
    }

    /** マシンのワークスペース（なければマシンの ID で作る。ディスクの読み込み・{@code fs} と同じ）。 */
    public static String ensureWorkspace(SimpleMachineBlockEntity machine) {
        String ws = machine.getCore().getWorkspaceId();
        if (ws == null || ws.isEmpty() || !com.nishiyu.lunex.common.util.ProgramFiles.isValidWorkspace(ws)) {
            ws = machine.getCore().machineId != null ? machine.getCore().machineId.toString() : java.util.UUID.randomUUID().toString();
            machine.getCore().setWorkspaceId(ws);
            machine.setChanged();
        }
        return ws;
    }

    /** マシンの画面を開いた: 使ってよければ、そのワークスペースをエディタから読み書きできるようにする（{@link com.nishiyu.lunex.network.WorkspaceAccess}）。 */
    public static void grantOnOpen(SimpleMachineBlockEntity machine, ServerPlayer player) {
        if (machine.getCore() == null || !mayUse(machine, player)) return;
        com.nishiyu.lunex.network.WorkspaceAccess.grant(player, ensureWorkspace(machine));
    }

    /**
     * Overview の「Terminal」: 組み立てた後も端末を開く（右クリックは Overview を開くため）。
     * このマシンの Overview を開いている人だけ（右クリックで開けた人と同じ）。
     */
    private static void openTerminal(SimpleMachineBlockEntity machine, ServerPlayer player) {
        net.minecraft.core.BlockPos pos = machine.getBlockPos();
        if (!(player.containerMenu instanceof com.nishiyu.lunex.machine.menu.MachineMenus.MainframeOverviewMenu overview)
                || !overview.getMasterPos().equals(pos)) return;
        grantOnOpen(machine, player);
        player.openMenu(new net.minecraft.world.SimpleMenuProvider(
                (id, inventory, p) -> new com.nishiyu.lunex.machine.menu.MachineMenus.SimpleMachineMenu(id, inventory, pos),
                net.minecraft.network.chat.Component.literal("Core Terminal")), pos);
    }

    /** {@code /edit [file]}: エディタをこのマシンに結び付けて、プレイヤーのブラウザで開く（機能・権限は補完と検査に使う）。 */
    private static void openEditor(SimpleMachineBlockEntity machine, MachineHost host, ServerPlayer player, String file) {
        if (!mayUse(machine, player)) {
            host.system("§cThis machine is private.§r");
            return;
        }
        String ws = ensureWorkspace(machine);
        com.nishiyu.lunex.network.WorkspaceAccess.grant(player, ws);
        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        tag.putString("vmId", "machine_" + ws);
        tag.putString("workspaceId", ws);
        tag.putString("file", MachineHost.fileName(file == null || file.isBlank() ? machine.getCore().getProgramName() : file));
        net.minecraft.nbt.ListTag features = new net.minecraft.nbt.ListTag();
        for (String f : host.features()) features.add(net.minecraft.nbt.StringTag.valueOf(f));
        tag.put("features", features);
        net.minecraft.nbt.ListTag perms = new net.minecraft.nbt.ListTag();
        for (var p : host.permissions()) perms.add(net.minecraft.nbt.StringTag.valueOf(p.name()));
        tag.put("permissions", perms);
        host.system("§a[System] Opening the editor (workspace " + ws + ")§r");
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new com.nishiyu.lunex.network.packet.s2c.S2CPackets.AppMessageS2CPacket("global", "open_editor", tag));
    }
}
