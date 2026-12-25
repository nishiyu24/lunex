package com.nishiyu.lunex.script.computer;

import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.common.block.PrinterBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.LoadedChunks;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.machine.compress.CompressBench;
import com.nishiyu.lunex.machine.compress.CompressText;
import com.nishiyu.lunex.machine.frame.MainframeScanner;
import com.nishiyu.lunex.machine.os.ComputerMenu;
import com.nishiyu.lunex.network.OperationAccess;
import com.nishiyu.lunex.network.WorkspaceAccess;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * コンピューターの端末（OS の「端末」のタブ）の 1 行。{@code /} で始まれば命令、ほかは Lunex Script として動かす。アドバンスドマシンの端末も同じ物を
 * 使うが、組み立てと圧縮の命令はない。
 *
 * <p>受ける操作は {@code ClientOperations}、だれがどこからできるかは {@link OperationAccess} が決める。ここでは確かめない。
 */
public final class ComputerConsole {

    /** ファイルの名前の長さの上限。 */
    private static final int MAX_NAME = 128;

    private ComputerConsole() {
    }

    public static void line(ComputerBlockEntity computer, ServerPlayer player, String text) {
        ComputerHost host = computer.getCore() == null ? null : computer.getCore().script();
        String line = text.strip();
        if (host == null || line.isEmpty()) return;
        host.setOperator(player.getUUID());
        if (!line.startsWith("/")) {
            host.execute(line);
        } else {
            String[] words = line.substring(1).split("\\s+", 2);
            String name = words[0].toLowerCase(Locale.ROOT), rest = words.length > 1 ? words[1].strip() : "";
            if (!name.equals("clear") && !name.equals("wipe")) host.system("> " + line);
            boolean plain = computer.getType() == ModRegistries.COMPUTER_BE.get();
            if (!common(computer, host, player, name, rest) && !(plain && own(computer, host, player, name, rest))) say(host, "§c", CompressText.CMD_UNKNOWN.with("/" + name));
        }
        computer.sync();
    }

    private static void say(ComputerHost host, String color, Component text) {
        host.system(CompressText.line(color, text));
    }

    /** どの端末にもある命令。 @return あったか */
    private static boolean common(ComputerBlockEntity computer, ComputerHost host, ServerPlayer player, String name, String rest) {
        switch (name) {
            case "help" -> help(computer, host);
            case "clear" -> host.clearLog();
            case "wipe" -> host.wipe();
            case "edit" -> edit(computer, player, rest);
            case "private" -> setPrivate(computer, host, player, rest);
            case "exit" -> player.closeContainer();
            default -> {
                return false;
            }
        }
        return true;
    }

    private static void help(ComputerBlockEntity computer, ComputerHost host) {
        say(host, "§e", CompressText.CMD_HELP.with());
        say(host, "  ", CompressText.CMD_CLEAR.with("/clear"));
        say(host, "  ", CompressText.CMD_WIPE.with("/wipe"));
        say(host, "  ", CompressText.CMD_EDIT.with("/edit [file]"));
        say(host, "  ", CompressText.CMD_PRIVATE.with("/private [on|off]"));
        if (computer.getType() == ModRegistries.COMPUTER_BE.get()) {
            say(host, "  ", CompressText.CMD_FRAME.with("/frame [on|off]"));
            say(host, "  ", CompressText.CMD_TRIAL.with("/trial [stop|fast|slow]"));
            say(host, "  ", CompressText.CMD_COMPRESS.with("/compress [name]"));
            say(host, "  ", CompressText.CMD_UNDO.with("/undo"));
            say(host, "  ", CompressText.CMD_ASSEMBLE.with("/assemble"));
            say(host, "  ", CompressText.CMD_TIDY.with("/tidy"));
            say(host, "  ", CompressText.CMD_EXPORT.with("/export <name>"));
        }
        say(host, "  ", CompressText.CMD_EXIT.with("/exit"));
        say(host, "  ", CompressText.CMD_SCRIPT.with(computer.getType() == ModRegistries.COMPUTER_BE.get() ? "1 + 2, Computer.GetLabel()" : "Process.Run(10), Process.GetOutputs()"));
    }

    /** コンピューターだけの命令。 @return あったか */
    private static boolean own(ComputerBlockEntity computer, ComputerHost host, ServerPlayer player, String name, String rest) {
        switch (name) {
            case "assemble" -> {
                if (computer.isMainframeMaster) host.system("§cMainframe is already assembled.§r");
                else if (computer.getLevel() == null || !MainframeScanner.attemptFormMainframe(computer.getLevel(), computer.getBlockPos(), player)) host.system("§cFailed to assemble mainframe. Invalid structure.§r");
                else player.closeContainer(); // 組み立てたら、右クリックで全体画面が開く
            }
            case "tidy" -> {
                if (!computer.isMainframeMaster) {
                    host.system("§cNo storage. Assemble a mainframe first.§r");
                    break;
                }
                computer.mainframeStorage.tidy();
                host.system("§a[System] Storage tidied. Slots have moved.§r");
            }
            case "export" -> export(computer, host, rest);
            case "frame", "trial", "compress", "undo" -> compress(computer, host, name, rest);
            default -> {
                return false;
            }
        }
        return true;
    }

    /** 打った行を 1 つのプログラムにして、隣のプリンターのディスクに書く。 */
    private static void export(ComputerBlockEntity computer, ComputerHost host, String name) {
        if (name.isEmpty() || name.length() > MAX_NAME) {
            host.system("§cUsage: /export <name>§r");
            return;
        }
        String code = host.exportProgram();
        if (code.isEmpty()) {
            host.system("§cNo valid program to export.§r");
            return;
        }
        String file = ComputerHost.fileName(name);
        if (computer.getLevel() != null) for (Direction dir : Direction.values()) {
            if (LoadedChunks.blockEntity(computer.getLevel(), computer.getBlockPos().relative(dir)) instanceof PrinterBlockEntity printer && printer.createDisc(file, code)) {
                host.system("§a[Success] Program '" + file + "' exported to disk.§r");
                return;
            }
        }
        host.system("§cNo printer that can write a disk is next to this computer.§r");
    }

    /** 枠・試運転・圧縮・元に戻す。シミュレーションのタブのボタンと同じことをする。 */
    private static void compress(ComputerBlockEntity computer, ComputerHost host, String name, String rest) {
        CompressBench bench = CompressBench.of(computer);
        if (bench == null) {
            say(host, "§c", CompressText.OS_NO_SIMULATION.with());
            return;
        }
        String word = rest.toLowerCase(Locale.ROOT);
        String action = switch (name) {
            case "frame" -> word.isEmpty() || word.equals("on") ? "show" : word.equals("off") ? "hide" : null;
            case "trial" -> word.isEmpty() ? bench.running() ? "" : "start" : Set.of("stop", "fast", "slow").contains(word) ? word : null;
            default -> name;
        };
        if (action == null) {
            say(host, "§c", CompressText.CMD_USAGE.with(name.equals("frame") ? "/frame [on|off]" : "/trial [stop|fast|slow]"));
            return;
        }
        if (name.equals("compress") && !rest.isEmpty()) bench.act("name", rest);
        List<Component> problems = action.isEmpty() ? List.of() : bench.act(action, "");
        for (Component p : problems) say(host, "§c", p);
        if (!problems.isEmpty()) return;
        List<Component> report = action.equals("hide") ? List.of(CompressText.FRAME_HIDDEN.with()) : bench.report();
        for (Component r : report.isEmpty() ? List.of(CompressText.CMD_DONE.with()) : report) say(host, "§a", r);
    }

    /** {@code /private [on|off]}: 公開・非公開を切り替えて、今の状態と持ち主を出す（{@link Ownership}）。 */
    private static void setPrivate(ComputerBlockEntity computer, ComputerHost host, ServerPlayer player, String arg) {
        CompoundTag data = computer.getCore().persistentData;
        String want = arg.trim().toLowerCase(Locale.ROOT);
        if (!want.isEmpty()) {
            if (!want.equals("on") && !want.equals("off")) {
                host.system("§cUsage: /private [on|off]§r");
                return;
            }
            if (!Ownership.setPrivate(data, player, want.equals("on"))) {
                host.system("§cOnly the owner (" + Ownership.ownerName(data, player.getServer()) + ") or an operator can change this.§r");
                return;
            }
            computer.setChanged();
            if (want.equals("on")) WorkspaceAccess.revokeOthers(ensureWorkspace(computer), Ownership.owner(data));
        }
        String owner = Ownership.ownerName(data, player.getServer());
        host.system(Ownership.isPrivate(data) ? "§ePrivate: only its owner and operators§r" : "§ePublic: anyone can use this computer§r");
        host.system(owner.isEmpty() ? "No owner is recorded." : "Owner: " + owner);
    }

    // ==========================================
    // エディタ（PL-6c）
    // ==========================================

    /** コンピューターのワークスペース（なければコンピューターの ID で作る。ディスクの読み込み・{@code fs} と同じ）。 */
    public static String ensureWorkspace(ComputerBlockEntity computer) {
        String ws = computer.getCore().getWorkspaceId();
        if (ws == null || ws.isEmpty() || !com.nishiyu.lunex.common.util.ProgramFiles.isValidWorkspace(ws)) {
            ws = computer.getCore().machineId != null ? computer.getCore().machineId.toString() : java.util.UUID.randomUUID().toString();
            computer.getCore().setWorkspaceId(ws);
            computer.setChanged();
        }
        return ws;
    }

    /** コンピューターの画面を開いた: 使ってよければ、そのワークスペースをエディタから読み書きできるようにする（{@link com.nishiyu.lunex.network.WorkspaceAccess}）。 */
    public static void grantOnOpen(ComputerBlockEntity computer, ServerPlayer player) {
        if (computer.getCore() == null || !OperationAccess.mayUse(computer, player)) return;
        com.nishiyu.lunex.network.WorkspaceAccess.grant(player, ensureWorkspace(computer));
    }

    /**
     * Overview の「Terminal」: 組み立てた後も端末を開く（右クリックは Overview を開くため）。
     * このコンピューターの Overview を開いている人だけ（右クリックで開けた人と同じ）。
     */
    public static void openTerminal(ComputerBlockEntity computer, ServerPlayer player) {
        net.minecraft.core.BlockPos pos = computer.getBlockPos();
        if (!(player.containerMenu instanceof com.nishiyu.lunex.machine.menu.MachineMenus.MainframeOverviewMenu overview)
                || !overview.getMasterPos().equals(pos)) return;
        grantOnOpen(computer, player);
        player.openMenu(new net.minecraft.world.SimpleMenuProvider(
                (id, inventory, p) -> new ComputerMenu(id, inventory, pos), computer.getBlockState().getBlock().getName()), pos);
    }

    /** {@code /edit [file]}: エディタをこのコンピューターに結び付けて開く（機能・権限は補完と検査に使う）。 */
    public static void edit(ComputerBlockEntity computer, ServerPlayer player, String file) {
        ComputerHost host = computer.getCore() == null ? null : computer.getCore().script();
        if (host == null) return;
        String ws = ensureWorkspace(computer);
        com.nishiyu.lunex.network.WorkspaceAccess.grant(player, ws);
        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        tag.putString("vmId", "computer_" + ws);
        tag.putString("workspaceId", ws);
        tag.putString("file", ComputerHost.fileName(file == null || file.isBlank() ? computer.getCore().getProgramName() : file));
        net.minecraft.nbt.ListTag features = new net.minecraft.nbt.ListTag();
        for (String f : host.features()) features.add(net.minecraft.nbt.StringTag.valueOf(f));
        tag.put("features", features);
        net.minecraft.nbt.ListTag perms = new net.minecraft.nbt.ListTag();
        for (var p : host.permissions()) perms.add(net.minecraft.nbt.StringTag.valueOf(p.name()));
        tag.put("permissions", perms);
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new com.nishiyu.lunex.network.packet.s2c.S2CPackets.AppMessageS2CPacket("global", "open_editor", tag));
    }
}
