package com.nishiyu.lunex.gametest.compress;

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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** AdvancedMachine の OS。SimpleMachine の端末の画面でもあるので、端末・エディタの操作は、そのまま使える。 */
public final class CmOsMenu extends SimpleMachineMenu {

    /** ファイルの一覧を読み直す間隔（{@link #state} の回数）。 */
    private static final int LIST_EVERY = 10;
    private static final int MAX_FILES = 200, MAX_NAME = 48;
    private static final long MAX_RUNS = 1_000_000_000;

    private final Player owner;
    private List<String> files = List.of();
    private int asked;

    CmOsMenu(int id, Inventory inventory, BlockPos pos) {
        super(id, inventory, pos);
        owner = inventory.player;
    }

    @Override
    public MenuType<?> getType() {
        return CmPrototype.OS.get();
    }

    @Override
    public boolean stillValid(Player player) {
        return OperationAccess.canStayOpen(owner.level(), blockPos, CmPrototype.ADVANCED.get(), player);
    }

    private CmAdvancedBlockEntity machine(ServerPlayer p) {
        return OperationAccess.terminal(p, blockPos) instanceof CmAdvancedBlockEntity be ? be : null;
    }

    // ==========================================
    // 見せる
    // ==========================================

    CompoundTag state(ServerPlayer p) {
        CmAdvancedBlockEntity be = machine(p);
        CompoundTag t = new CompoundTag();
        if (be == null || be.engine().process() == null) return t;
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

        CmEngine e = be.engine();
        t.putBoolean("On", e.isOn());
        t.putString("State", e.state().name());
        t.putString("StateText", e.state().text);
        t.putInt("Progress", Math.round(e.progress() * 10) * 10);
        t.putLong("Left", e.left());
        t.putLong("Runs", e.runs());
        t.putString("Redstone", e.redstone().name());
        t.putString("Recipe", e.process().describe());
        t.putString("Once", e.process().once());
        t.putString("Front", e.front().getSerializedName());
        List<CompoundTag> slots = new ArrayList<>();
        for (int slot : e.slots()) {
            CmProcess.Entry entry = e.entry(slot);
            CompoundTag s = CmNet.key(entry.key());
            s.putInt("Slot", slot);
            s.putLong("Amount", e.amount(slot));
            s.putLong("Capacity", e.capacity(entry));
            s.putLong("Limit", e.limit(slot));
            s.putLong("Total", e.total(slot));
            s.putString("Rate", e.process().rate(entry));
            s.putBoolean("Auto", e.auto(slot));
            int faces = 0;
            for (Direction d : Direction.values()) if (e.face(slot, d)) faces |= 1 << d.get3DDataValue();
            s.putInt("Faces", faces);
            slots.add(s);
        }
        t.put("Slots", CmNet.list(slots));
        return t;
    }

    // ==========================================
    // 操作
    // ==========================================

    void act(ServerPlayer p, String action, String value) {
        CmAdvancedBlockEntity be = machine(p);
        MachineHost host = be == null ? null : be.getCore().script();
        if (host == null || be.engine().process() == null) return;
        String[] words = value.split(" ");
        switch (action) {
            case "on" -> be.engine().setOn(true);
            case "off" -> be.engine().setOn(false);
            case "run" -> be.engine().run(Math.min(number(value, 0), MAX_RUNS));
            case "redstone" -> Arrays.stream(CmEngine.Redstone.values()).filter(r -> r.name().equals(value)).findFirst().ifPresent(be.engine()::setRedstone);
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
            case "refresh" -> asked = 0;
            default -> {
            }
        }
    }

    /** 端末の 1 行。{@code /} で始まれば命令、ほかは Lunex Script の 1 行。 */
    private void line(CmAdvancedBlockEntity be, ServerPlayer p, MachineHost host, String line) {
        if (line.isEmpty()) return;
        if (!line.startsWith("/")) {
            MachineConsole.handle(be, p, "execute", "", line);
            return;
        }
        String[] words = line.substring(1).split("\\s+", 2);
        String command = words[0].toLowerCase(Locale.ROOT), rest = words.length > 1 ? words[1] : "";
        switch (command) {
            case "help" -> {
                host.system("/clear 表示を消す　/wipe 止めて消す　/edit [ファイル] エディタを開く　/private [on|off] 使える人を決める　/exit 閉じる");
                host.system("ほかは Lunex Script の 1 行として動きます（例: Process.Run(10)、Process.GetOutputs()）");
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
