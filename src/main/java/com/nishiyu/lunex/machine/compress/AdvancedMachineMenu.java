package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.common.block.AdvancedMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.machine.menu.MachineMenus.SimpleMachineMenu;
import com.nishiyu.lunex.network.OperationAccess;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.machine.MachineConsole;
import com.nishiyu.lunex.script.machine.MachineHost;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** AdvancedMachine の OS。SimpleMachine の端末の画面でもあるので、端末・エディタの操作は、そのまま使える。 */
public final class AdvancedMachineMenu extends SimpleMachineMenu {

    /** ファイルの一覧を読み直す間隔（{@link #state} の回数）。 */
    private static final int LIST_EVERY = 10;
    private static final int MAX_FILES = 200, MAX_NAME = 48;
    private static final long MAX_RUNS = 1_000_000_000;

    private final Player owner;
    private List<String> files = List.of();
    private int asked;

    public AdvancedMachineMenu(int id, Inventory inventory, BlockPos pos) {
        super(id, inventory, pos);
        owner = inventory.player;
    }

    @Override
    public MenuType<?> getType() {
        return ModRegistries.ADVANCED_MACHINE_MENU.get();
    }

    @Override
    public boolean stillValid(Player player) {
        return OperationAccess.canStayOpen(owner.level(), blockPos, ModRegistries.ADVANCED_MACHINE.get(), player);
    }

    private AdvancedMachineBlockEntity machine(ServerPlayer p) {
        return OperationAccess.terminal(p, blockPos) instanceof AdvancedMachineBlockEntity be ? be : null;
    }

    // ==========================================
    // 見せる
    // ==========================================

    /** 離れたときや、工程を読めないときは {@code null}（何も送らない）。 */
    @Nullable CompoundTag state(ServerPlayer p) {
        AdvancedMachineBlockEntity be = machine(p);
        if (be == null || be.engine().process() == null) return null;
        CompoundTag t = new CompoundTag();
        MachineHost host = be.getCore().script();
        t.putString("Name", be.getMachineLabel());
        t.putString("Boot", be.getProgramName());
        t.putString("Program", host != null && host.isRunning() ? host.program() : "");
        t.putBoolean("Private", Ownership.isPrivate(be.getPersistentData()));
        t.putString("Owner", Ownership.ownerName(be.getPersistentData(), p.getServer()));
        t.putString("Address", be.getPersistentData().getString("IPAddress"));
        if (asked++ % LIST_EVERY == 0) files = ProgramSync.files().list(MachineConsole.ensureWorkspace(be)).stream().map(e -> e.name()).sorted().limit(MAX_FILES).toList();
        ListTag list = new ListTag();
        for (String f : files) list.add(StringTag.valueOf(f));
        t.put("Files", list);

        ProcessEngine e = be.engine();
        t.putBoolean("On", e.isOn());
        t.putString("State", e.state().name());
        t.putString("StateText", CompressText.pack(e.state().text.with()));
        t.putInt("Progress", Math.round(e.progress() * 10) * 10);
        t.putLong("Left", e.left());
        t.putLong("Runs", e.runs());
        t.putString("Redstone", e.redstone().name());
        t.putString("Recipe", CompressText.pack(e.process().describe()));
        t.putString("Once", CompressText.pack(e.process().once()));
        t.putString("Front", e.front().getSerializedName());
        List<CompoundTag> slots = new ArrayList<>();
        for (int slot : e.slots()) {
            MachineProcess.Entry entry = e.entry(slot);
            CompoundTag s = CompressStates.key(entry.key());
            s.putInt("Slot", slot);
            s.putLong("Amount", e.amount(slot));
            s.putLong("Capacity", e.capacity(entry));
            s.putLong("Limit", e.limit(slot));
            s.putLong("Total", e.total(slot));
            s.putString("Rate", CompressText.pack(e.process().rate(entry)));
            s.putBoolean("Auto", e.auto(slot));
            int faces = 0;
            for (Direction d : Direction.values()) if (e.face(slot, d)) faces |= 1 << d.get3DDataValue();
            s.putInt("Faces", faces);
            slots.add(s);
        }
        t.put("Slots", CompressStates.list(slots));
        return t;
    }

    // ==========================================
    // 操作
    // ==========================================

    void act(ServerPlayer p, String action, String value) {
        AdvancedMachineBlockEntity be = machine(p);
        MachineHost host = be == null ? null : be.getCore().script();
        if (host == null || be.engine().process() == null) return;
        String[] words = value.split(" ");
        switch (action) {
            case "on" -> be.engine().setOn(true);
            case "off" -> be.engine().setOn(false);
            case "run" -> be.engine().run(Math.min(number(value, 0), MAX_RUNS));
            case "redstone" -> Arrays.stream(ProcessEngine.Redstone.values()).filter(r -> r.name().equals(value)).findFirst().ifPresent(be.engine()::setRedstone);
            case "take" -> {
                for (ItemStack s : be.engine().takeOutputs()) p.getInventory().placeItemBackInInventory(s);
            }
            case "limit", "face", "auto" -> {
                int slot = (int) number(words[0], Integer.MAX_VALUE);
                Direction side = words.length > 1 ? Direction.byName(words[1]) : null;
                if (!be.engine().has(slot)) return;
                if (action.equals("limit")) be.engine().setLimit(slot, words.length > 1 ? number(words[1], -1) : -1);
                else if (action.equals("auto")) be.engine().setAuto(slot, !be.engine().auto(slot));
                else if (side != null) be.engine().setFace(slot, side, !be.engine().face(slot, side));
            }
            case "name" -> be.setMachineLabel(value.strip().substring(0, Math.min(MAX_NAME, value.strip().length())));
            case "boot" -> {
                if (value.isEmpty() || ProgramFiles.isValidProgram(value)) be.setProgramName(value);
            }
            case "start" -> {
                if (!ProgramFiles.isValidProgram(value)) return;
                host.setOperator(p.getUUID());
                host.start(value);
            }
            case "stop" -> host.stop();
            case "edit" -> MachineConsole.handle(be, p, "edit", "", value);
            case "line" -> line(be, p, host, value.strip());
            default -> {
            }
        }
    }

    /** 端末の 1 行。{@code /} で始まれば命令、ほかは Lunex Script の 1 行。 */
    private void line(AdvancedMachineBlockEntity be, ServerPlayer p, MachineHost host, String line) {
        if (line.isEmpty()) return;
        if (!line.startsWith("/")) {
            MachineConsole.handle(be, p, "execute", "", line);
            return;
        }
        String[] words = line.substring(1).split("\\s+", 2);
        String command = words[0].toLowerCase(Locale.ROOT), rest = words.length > 1 ? words[1] : "";
        switch (command) {
            case "help" -> {
                host.system("§e--- Available Commands ---§r");
                host.system("  /clear    - Clear the screen");
                host.system("  /wipe     - Stop the program and wipe the terminal");
                host.system("  /edit [file] - Open this machine's programs in the editor");
                host.system("  /private [on|off] - Who can use this machine");
                host.system("  /exit     - Close this screen");
                host.system("  Lunex Script: one statement or expression per line (e.g. Process.Run(10), Process.GetOutputs())");
                be.sync();
            }
            case "clear", "wipe", "edit", "private" -> MachineConsole.handle(be, p, command, "", rest);
            case "exit" -> p.closeContainer();
            default -> MachineConsole.handle(be, p, "unknown_cmd", "", line);
        }
    }

    private static long number(String s, long or) {
        try {
            return Long.parseLong(s.strip());
        } catch (NumberFormatException e) {
            return or;
        }
    }
}
