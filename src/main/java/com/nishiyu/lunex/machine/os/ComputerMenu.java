package com.nishiyu.lunex.machine.os;

import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.machine.compress.CompressBench;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.OperationAccess;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.computer.ComputerConsole;
import com.nishiyu.lunex.script.computer.ComputerHost;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * コンピューターの OS（DESIGN_PLAN.md C7）: 端末・プログラム・シミュレーション・設定。1 ブロックのままでも、組み立てた後（全体画面の
 * 「Terminal」から）でも、同じ画面を開く。
 */
public class ComputerMenu extends AbstractContainerMenu implements OsStates.Source {

    /** ファイルの一覧を読み直す間隔（{@link #state} の回数）。 */
    private static final int LIST_EVERY = 10;
    private static final int MAX_FILES = 200, MAX_NAME = 48;

    public final BlockPos blockPos;
    protected final Level level;
    private List<String> files = List.of();
    private int asked;

    public ComputerMenu(int id, Inventory inventory, BlockPos pos) {
        this(ModRegistries.COMPUTER_MENU.get(), id, inventory, pos);
    }

    protected ComputerMenu(MenuType<?> type, int id, Inventory inventory, BlockPos pos) {
        super(type, id);
        this.blockPos = pos;
        this.level = inventory.player.level();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY; // 物を入れる枠はない
    }

    @Override
    public boolean stillValid(Player player) {
        return OperationAccess.canStayOpen(level, blockPos, ModRegistries.COMPUTER.get(), player);
    }

    // ==========================================
    // 見せる
    // ==========================================

    @Override
    public @Nullable CompoundTag state(ServerPlayer p) {
        ComputerBlockEntity be = OperationAccess.terminal(p, blockPos);
        if (be == null) return null;
        CompoundTag t = common(be, p);
        CompressBench bench = CompressBench.of(be);
        t.putBoolean("Simulation", bench != null);
        if (bench != null) bench.state(t);
        return t;
    }

    /** 端末のほかの、どの OS にもある内容（プログラムと設定）。端末の行は、ブロックの更新と一緒に届く。 */
    protected CompoundTag common(ComputerBlockEntity be, ServerPlayer p) {
        CompoundTag t = new CompoundTag();
        ComputerHost host = be.getCore().script();
        CompoundTag data = be.getPersistentData();
        t.putString("Name", be.getComputerLabel() == null ? "" : be.getComputerLabel());
        t.putString("Boot", be.getProgramName() == null ? "" : be.getProgramName());
        t.putString("Program", host != null && host.isRunning() ? host.program() : "");
        t.putString("Trouble", host != null ? host.trouble() : "");
        t.putBoolean("Private", Ownership.isPrivate(data));
        t.putString("Owner", Ownership.ownerName(data, p.getServer()));
        t.putString("Address", data.getString("IPAddress"));
        if (asked++ % LIST_EVERY == 0) files = ProgramSync.files().list(ComputerConsole.ensureWorkspace(be)).stream().map(e -> e.name()).sorted().limit(MAX_FILES).toList();
        ListTag list = new ListTag();
        for (String f : files) list.add(StringTag.valueOf(f));
        t.put("Files", list);
        return t;
    }

    // ==========================================
    // 操作
    // ==========================================

    @Override
    public void act(ServerPlayer p, Target target, String action, String value) {
        ComputerBlockEntity be = OperationAccess.terminal(p, blockPos);
        if (be == null) return;
        if (target == Target.OS) {
            common(be, p, action, value);
            return;
        }
        CompressBench bench = CompressBench.of(be);
        if (bench == null) return;
        if (target == Target.COMPRESS) bench.act(action, value);
        if (target == Target.PORT) bench.port(action, value);
    }

    /** どの OS にもある操作。 */
    protected void common(ComputerBlockEntity be, ServerPlayer p, String action, String value) {
        ComputerHost host = be.getCore().script();
        if (host == null) return;
        switch (action) {
            case "name" -> be.setComputerLabel(value.strip().substring(0, Math.min(MAX_NAME, value.strip().length())));
            case "boot" -> {
                if (ProgramFiles.isValidProgram(value)) be.setProgramName(value);
            }
            case "start" -> {
                if (!ProgramFiles.isValidProgram(value)) return;
                host.setOperator(p.getUUID());
                host.start(value);
            }
            case "stop" -> host.stop();
            case "edit" -> ComputerConsole.edit(be, p, value);
            case "line" -> ComputerConsole.line(be, p, value);
            default -> {
            }
        }
    }
}
