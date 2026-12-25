package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.common.block.AdvancedMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.os.ComputerMenu;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.OperationAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

/** アドバンスドマシンの OS。端末・プログラム・設定は、コンピューターの OS と同じ物を使う。 */
public final class AdvancedMachineMenu extends ComputerMenu {

    private static final long MAX_RUNS = 1_000_000_000;

    public AdvancedMachineMenu(int id, Inventory inventory, BlockPos pos) {
        super(ModRegistries.ADVANCED_MACHINE_MENU.get(), id, inventory, pos);
    }

    @Override
    public boolean stillValid(Player player) {
        return OperationAccess.canStayOpen(level, blockPos, ModRegistries.ADVANCED_MACHINE.get(), player);
    }

    private AdvancedMachineBlockEntity machine(ServerPlayer p) {
        return OperationAccess.terminal(p, blockPos) instanceof AdvancedMachineBlockEntity be ? be : null;
    }

    // ==========================================
    // 見せる
    // ==========================================

    /** 工程を読めないときも、{@code null}（何も送らない）。 */
    @Override
    public @Nullable CompoundTag state(ServerPlayer p) {
        AdvancedMachineBlockEntity be = machine(p);
        if (be == null || be.engine().process() == null) return null;
        CompoundTag t = common(be, p);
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
        ListTag slots = new ListTag();
        for (int slot : e.slots()) {
            MachineProcess.Entry entry = e.entry(slot);
            CompoundTag s = entry.key().shown();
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
        t.put("Slots", slots);
        return t;
    }

    // ==========================================
    // 操作
    // ==========================================

    @Override
    public void act(ServerPlayer p, Target target, String action, String value) {
        AdvancedMachineBlockEntity be = machine(p);
        if (be == null || be.engine().process() == null) return;
        if (target == Target.OS) {
            common(be, p, action, value);
            return;
        }
        if (target != Target.ADVANCED) return;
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
            default -> {
            }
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
