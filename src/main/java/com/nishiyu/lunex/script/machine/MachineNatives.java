package com.nishiyu.lunex.script.machine;

import com.google.gson.JsonParser;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.Config;
import com.nishiyu.lunex.common.block.DatabaseBlockEntity;
import com.nishiyu.lunex.common.block.PrinterBlockEntity;
import com.nishiyu.lunex.common.block.ProbeBlock;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.ScreenBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.block.SpeakerBlockEntity;
import com.nishiyu.lunex.common.util.TargetUtil;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.machine.frame.MainframeCore;
import com.nishiyu.lunex.network.mcnet.DeviceAPIRegistry;
import com.nishiyu.lunex.network.mcnet.MCNetUtil;
import com.nishiyu.lunex.network.mcnet.ScreenSession;
import com.nishiyu.lunex.script.ScriptDirections;
import com.nishiyu.lunex.script.ServerViews;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.run.HostOp;
import com.nishiyu.lunex.script.lang.run.NativeCall;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptArray;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.ScriptMap;
import com.nishiyu.lunex.script.lang.run.Values;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CollectionTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.wrapper.CombinedInvWrapper;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * マシンのホストの関数（PL-6。台帳 {@link ScriptLedger} のマシンの項目に結び付ける）。
 * スクリプトの所有スレッド（サーバーの主スレッド）でその場で行う。別のスレッドから主スレッドに頼んで待つ処理と、動作ごとの待ち時間はない。待つときはスクリプトが {@code await wait(ticks)} を書く。
 *
 * <p>対象（{@code target}）の文字列の規則: {@code "self"}・{@code "localhost"}・メインフレームの部品のネットワークタグ・
 * {@code "タグ:方向"}（{@code "self:north"}）。見つからなければ失敗の値（false・0・空）を返す（誤りにしない）。
 * 型で防げる誤り（方向に相対方向を渡すなど）と、値の範囲の誤りは位置付きの誤りにする。
 */
final class MachineNatives implements ScriptLedger.Binder {

    private final Map<String, Natives.Function> functions = new HashMap<>();

    MachineNatives() {
        system();
        events();
        machineApi();
        inventory();
        database();
        net();
        radio();
        printer();
        probe();
        router();
        screen();
        speaker();
        commands();
        fs();
        http();
    }

    @Override
    public Natives.Function bind(String key) {
        return functions.get(key);
    }

    /** 実装した名前（試験で、台帳のマシンの項目と過不足がないことを確かめる）。 */
    java.util.Set<String> keys() {
        return new java.util.TreeSet<>(functions.keySet());
    }

    private void fn(String key, Natives.Function f) {
        if (functions.put(key, f) != null) throw new IllegalStateException("duplicate " + key);
    }

    // ==========================================
    // 共通
    // ==========================================

    static MachineHost host(NativeCall c) {
        if (c.instance().host() instanceof MachineHost h) return h;
        throw new ScriptError(RuntimeCode.HOST_ERROR, c.name(), "マシンの外では使えません");
    }

    static SimpleMachineBlockEntity machine(NativeCall c) {
        return host(c).machine();
    }

    static Level level(NativeCall c) {
        Level l = machine(c).getLevel();
        if (l == null) throw new ScriptError(RuntimeCode.HOST_ERROR, c.name(), "ワールドがありません");
        return l;
    }

    private static Direction parseFace(String s) {
        if (s == null) return null;
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "up" -> Direction.UP;
            case "down" -> Direction.DOWN;
            case "north" -> Direction.NORTH;
            case "south" -> Direction.SOUTH;
            case "west" -> Direction.WEST;
            case "east" -> Direction.EAST;
            default -> null;
        };
    }

    /** 操作の位置。プローブなら有効な最初の面の先。 */
    static BlockPos actionPos(SimpleMachineBlockEntity machine, String target) {
        Level level = machine.getLevel();
        if (level == null || target == null) return null;
        if (target.contains(":")) {
            String[] parts = target.split(":", 2);
            BlockPos base = machine.resolveDevice(parts[0]);
            Direction dir = parseFace(parts[1]);
            return base != null && dir != null ? base.relative(dir) : null;
        }
        BlockPos pos = machine.resolveDevice(target);
        if (pos == null) return null;
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ProbeBlock) {
            for (Direction dir : Direction.values()) {
                if (state.getValue(ProbeBlock.getPropertyByDirection(dir))) return pos.relative(dir);
            }
        }
        return pos;
    }

    private static Object list(List<?> items) {
        return Values.fromJava(items);
    }

    private static Object map(Map<String, ?> items) {
        return Values.fromJava(items);
    }

    private static int clampInt(long v) {
        return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, v));
    }

    // ==========================================
    // system・イベント
    // ==========================================

    private void system() {
        fn("Server.Chat", c -> {
            String message = c.stringArg(0);
            if (machine(c).getLevel() instanceof ServerLevel sl) {
                Lunex.LOGGER.info("[Lunex Chat] {}", message);
                sl.getServer().getPlayerList().broadcastSystemMessage(Component.literal("§e[システム] §f" + message), false);
            }
            return null;
        });
        fn("Server.Wait", com.nishiyu.lunex.script.lang.run.NativeCall::waitTicks);
        fn("Server.GetTime", c -> (double) System.currentTimeMillis());
        fn("Server.GetDayTime", c -> ServerViews.dayTime(level(c).getDayTime()));
        fn("Server.IsRaining", c -> level(c).isRaining());
        fn("Server.IsThundering", c -> level(c).isThundering());
        fn("Server.GetNearbyPlayers", c -> {
            try {
                return ServerViews.nearbyPlayers(level(c), net.minecraft.world.phys.Vec3.atCenterOf(machine(c).getBlockPos()), c.intArg(0));
            } catch (IllegalArgumentException e) {
                throw new ScriptError(RuntimeCode.HOST_ERROR, c.name(), e.getMessage());
            }
        });
        fn("Server.IsJson", c -> {
            String s = c.stringArg(0);
            if (s == null || s.isEmpty()) return false;
            try {
                JsonParser.parseString(s);
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        });
    }

    private void events() {
        fn(".on", c -> {
            c.subscribe(c.stringArg(0), c.arg(1));
            return null;
        });
        fn(".off", c -> {
            c.unsubscribe(c.stringArg(0), c.arg(1));
            return null;
        });
    }

    // ==========================================
    // machine
    // ==========================================

    private static SimpleMachineBlockEntity remote(NativeCall c, String target) {
        SimpleMachineBlockEntity self = machine(c);
        if (target == null || target.isEmpty() || target.equals("self") || target.equals("localhost")) return self;
        BlockPos pos = self.resolveDevice(target);
        if (pos != null && self.getLevel() != null && self.getLevel().getBlockEntity(pos) instanceof SimpleMachineBlockEntity m) return m;
        return null;
    }

    private void machineApi() {
        fn("Machine.GetEnergy", c -> {
            SimpleMachineBlockEntity m = machine(c);
            String target = c.stringArg(0);
            BlockPos pos = actionPos(m, target);
            if (pos == null) return "self".equalsIgnoreCase(target) ? (double) m.getEnergy() : 0.0;
            var energy = level(c).getCapability(Capabilities.EnergyStorage.BLOCK, pos, null);
            return energy != null ? (double) energy.getEnergyStored() : 0.0;
        });
        fn("Machine.GetItemCount", c -> inventoryCount(c, c.stringArg(0), c.intArg(1)));
        fn("Machine.GetItemName", c -> inventoryName(c, c.stringArg(0), c.intArg(1)));
        fn("Machine.Dig", c -> {
            SimpleMachineBlockEntity m = machine(c);
            if (!m.consumeActionEnergy(100)) return false;
            BlockPos pos = actionPos(m, c.stringArg(0));
            if (pos == null) return false;
            Level level = level(c);
            if (level.isEmptyBlock(pos) || level.getBlockState(pos).getDestroySpeed(level, pos) < 0) return false;
            level.destroyBlock(pos, true);
            return true;
        });
        fn("Machine.Place", c -> {
            SimpleMachineBlockEntity m = machine(c);
            int slot = c.intArg(1);
            if (!m.consumeActionEnergy(50)) return false;
            if (slot < 1 || slot > m.mainframeStorage.getSlots()) return false;
            BlockPos pos = actionPos(m, c.stringArg(0));
            if (pos == null) return false;
            Level level = level(c);
            if (!level.isEmptyBlock(pos) && !level.getBlockState(pos).canBeReplaced()) return false;
            ItemStack stack = m.mainframeStorage.getStackInSlot(slot - 1);
            if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) return false;
            level.setBlockAndUpdate(pos, blockItem.getBlock().defaultBlockState());
            m.mainframeStorage.extractItem(slot - 1, 1, false);
            m.setChanged();
            return true;
        });
        fn("Machine.GetLabel", c -> {
            MainframeCore core = machine(c).getCore();
            return core != null && core.getMachineLabel() != null ? core.getMachineLabel() : "";
        });
        fn("Machine.SetLabel", c -> {
            machine(c).getCore().setMachineLabel(c.stringArg(0));
            return null;
        });
        fn("Machine.GetBootProgram", c -> {
            String p = machine(c).getCore().getProgramName();
            return p == null || p.isEmpty() ? "startup.cs" : p;
        });
        fn("Machine.SetBootProgram", c -> {
            machine(c).getCore().setProgramName(c.stringArg(0));
            return null;
        });
        // 自分を止める・起動し直すのは、この呼び出しが終わってから（動いているタスクの中で自分を止めない）
        fn("Machine.Shutdown", c -> lifecycle(c, c.stringArg(0), h -> h.stop()));
        fn("Machine.Reboot", c -> {
            String prog = c.has(1) && c.arg(1) != null && !c.stringArg(1).isEmpty() ? c.stringArg(1) : "";
            return lifecycle(c, c.stringArg(0), h -> h.reboot(prog));
        });
        fn("Machine.RunRemoteProgram", c -> {
            String target = c.stringArg(0);
            String prog = c.stringArg(1);
            if (target == null || target.isEmpty() || prog == null || prog.isEmpty()) return false;
            return lifecycle(c, target, h -> h.start(prog));
        });
    }

    private static boolean lifecycle(NativeCall c, String target, java.util.function.Consumer<MachineHost> action) {
        SimpleMachineBlockEntity m = remote(c, target);
        if (m == null || m.getCore() == null || m.getCore().script() == null) return false;
        MachineHost h = m.getCore().script();
        // 自分自身も他のマシンも、スクリプトの tick が終わってから行う（実行の順番を回している途中で足し引きしない。
        // MinecraftServer.execute は主スレッドからだとその場で動くので使わない）
        MachineScripts.later(() -> {
            if (!h.isDisposed()) action.accept(h);
        });
        return true;
    }

    // ==========================================
    // inventory
    // ==========================================

    private record TargetInfo(BlockPos pos, Direction side) {
    }

    private static TargetInfo resolveTarget(SimpleMachineBlockEntity machine, String target) {
        if (machine.getLevel() == null || target == null) return null;
        if (target.contains(":")) {
            String[] parts = target.split(":", 2);
            BlockPos base = machine.resolveDevice(parts[0]);
            Direction dir = parseFace(parts[1]);
            return base != null && dir != null ? new TargetInfo(base.relative(dir), dir.getOpposite()) : null;
        }
        BlockPos pos = machine.resolveDevice(target);
        return pos == null ? null : new TargetInfo(pos, null);
    }

    private static DatabaseBlockEntity database(SimpleMachineBlockEntity machine, String target) {
        TargetInfo info = resolveTarget(machine, target);
        return info != null && machine.getLevel().getBlockEntity(info.pos()) instanceof DatabaseBlockEntity db ? db : null;
    }

    private static IItemHandler inventory(SimpleMachineBlockEntity machine, String target) {
        Level level = machine.getLevel();
        if (level == null || target == null) return null;
        if (target.contains(":")) {
            TargetInfo info = resolveTarget(machine, target);
            return info == null ? null : level.getCapability(Capabilities.ItemHandler.BLOCK, info.pos(), info.side());
        }
        BlockPos pos = machine.resolveDevice(target);
        if (pos == null) return null;
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ProbeBlock) {
            List<IItemHandlerModifiable> handlers = new ArrayList<>();
            for (Direction dir : Direction.values()) {
                if (state.getValue(ProbeBlock.getPropertyByDirection(dir))) {
                    IItemHandler h = level.getCapability(Capabilities.ItemHandler.BLOCK, pos.relative(dir), dir.getOpposite());
                    if (h instanceof IItemHandlerModifiable mod) handlers.add(mod);
                }
            }
            if (handlers.isEmpty()) return null;
            if (handlers.size() == 1) return handlers.getFirst();
            return new CombinedInvWrapper(handlers.toArray(new IItemHandlerModifiable[0]));
        }
        return level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
    }

    private static String dbKey(DatabaseBlockEntity db, int slot) {
        if (slot < 1 || slot > db.itemCounts.size()) return null;
        return (String) db.itemCounts.keySet().toArray()[slot - 1];
    }

    private static int inventoryCount(NativeCall c, String target, int slot) {
        SimpleMachineBlockEntity m = machine(c);
        DatabaseBlockEntity db = database(m, target);
        if (db != null) {
            String key = dbKey(db, slot);
            return key == null ? 0 : clampInt(db.itemCounts.get(key));
        }
        IItemHandler inv = inventory(m, target);
        if (inv == null || slot < 1 || slot > inv.getSlots()) return 0;
        return inv.getStackInSlot(slot - 1).getCount();
    }

    private static String inventoryName(NativeCall c, String target, int slot) {
        SimpleMachineBlockEntity m = machine(c);
        DatabaseBlockEntity db = database(m, target);
        if (db != null) {
            String key = dbKey(db, slot);
            return key == null ? "empty" : db.itemIds.get(key);
        }
        IItemHandler inv = inventory(m, target);
        if (inv == null || slot < 1 || slot > inv.getSlots()) return "empty";
        ItemStack stack = inv.getStackInSlot(slot - 1);
        return stack.isEmpty() ? "empty" : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private void inventory() {
        fn("Inventory.GetInventorySize", c -> {
            SimpleMachineBlockEntity m = machine(c);
            DatabaseBlockEntity db = database(m, c.stringArg(0));
            if (db != null) return db.itemCounts.size();
            IItemHandler inv = inventory(m, c.stringArg(0));
            return inv != null ? inv.getSlots() : 0;
        });
        fn("Inventory.GetItemCount", c -> inventoryCount(c, c.stringArg(0), c.intArg(1)));
        fn("Inventory.GetItemName", c -> inventoryName(c, c.stringArg(0), c.intArg(1)));
        fn("Inventory.GetMaxStackSize", c -> {
            SimpleMachineBlockEntity m = machine(c);
            if (database(m, c.stringArg(0)) != null) return Integer.MAX_VALUE;
            IItemHandler inv = inventory(m, c.stringArg(0));
            int slot = c.intArg(1);
            if (inv == null || slot < 1 || slot > inv.getSlots()) return 0;
            ItemStack s = inv.getStackInSlot(slot - 1);
            return s.isEmpty() ? 0 : s.getMaxStackSize();
        });
        fn("Inventory.GetTags", c -> {
            SimpleMachineBlockEntity m = machine(c);
            if (database(m, c.stringArg(0)) != null) return "";
            IItemHandler inv = inventory(m, c.stringArg(0));
            int slot = c.intArg(1);
            if (inv == null || slot < 1 || slot > inv.getSlots()) return "";
            ItemStack s = inv.getStackInSlot(slot - 1);
            return s.isEmpty() ? "" : s.getTags().map(t -> t.location().toString()).collect(Collectors.joining(","));
        });
        fn("Inventory.GetItemData", c -> {
            SimpleMachineBlockEntity m = machine(c);
            if (database(m, c.stringArg(0)) != null) return null;
            IItemHandler inv = inventory(m, c.stringArg(0));
            int slot = c.intArg(1);
            if (inv == null || slot < 1 || slot > inv.getSlots()) return null;
            ItemStack s = inv.getStackInSlot(slot - 1);
            if (s.isEmpty()) return null;
            Object data = tagToJava(s.saveOptional(level(c).registryAccess()), 0);
            c.charge(64);
            return Values.fromJava(data);
        });
        fn("Inventory.ListItems", c -> {
            SimpleMachineBlockEntity m = machine(c);
            List<Map<String, Object>> out = new ArrayList<>();
            DatabaseBlockEntity db = database(m, c.stringArg(0));
            if (db != null) {
                for (Map.Entry<String, Long> e : db.itemCounts.entrySet()) out.add(item(db.itemIds.get(e.getKey()), clampInt(e.getValue())));
            } else {
                IItemHandler inv = inventory(m, c.stringArg(0));
                if (inv != null) {
                    for (int i = 0; i < inv.getSlots(); i++) {
                        ItemStack s = inv.getStackInSlot(i);
                        if (!s.isEmpty()) out.add(item(BuiltInRegistries.ITEM.getKey(s.getItem()).toString(), s.getCount()));
                    }
                }
            }
            c.charge(out.size());
            return list(out);
        });
        fn("Inventory.SearchItem", c -> {
            SimpleMachineBlockEntity m = machine(c);
            String target = c.stringArg(0);
            String name = c.stringArg(1);
            List<Map<String, Object>> out = new ArrayList<>();
            DatabaseBlockEntity db = database(m, target);
            if (db != null) {
                int slot = 1;
                for (Map.Entry<String, String> e : db.itemIds.entrySet()) {
                    if (e.getValue().equals(name)) out.add(match(target, slot, clampInt(db.itemCounts.getOrDefault(e.getKey(), 0L))));
                    slot++;
                }
            } else {
                IItemHandler inv = inventory(m, target);
                if (inv != null) {
                    for (int i = 0; i < inv.getSlots(); i++) {
                        ItemStack s = inv.getStackInSlot(i);
                        if (!s.isEmpty() && BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals(name)) out.add(match(target, i + 1, s.getCount()));
                    }
                }
            }
            return list(out);
        });
        fn("Inventory.MoveItem", c -> {
            SimpleMachineBlockEntity m = machine(c);
            String target = c.stringArg(0);
            int from = c.intArg(1), to = c.intArg(2), amount = c.intArg(3);
            if (database(m, target) != null) return false;
            IItemHandler inv = inventory(m, target);
            if (inv == null) return false;
            int slots = inv.getSlots();
            if (from < 1 || from > slots || to < 1 || to > slots || from == to || amount <= 0) return false;
            ItemStack sim = inv.extractItem(from - 1, amount, true);
            if (sim.isEmpty()) return false;
            ItemStack rest = inv.insertItem(to - 1, sim, false);
            int moved = sim.getCount() - rest.getCount();
            if (moved <= 0) return false;
            inv.extractItem(from - 1, moved, false);
            m.setChanged();
            return true;
        });
        fn("Inventory.PushItem", c -> {
            SimpleMachineBlockEntity m = machine(c);
            String target = c.stringArg(0);
            int slot = c.intArg(1), amount = c.intArg(2);
            IItemHandler storage = m.mainframeStorage;
            if (amount <= 0 || slot < 1 || slot > storage.getSlots()) return false;
            ItemStack sim = storage.extractItem(slot - 1, amount, true);
            if (sim.isEmpty()) return false;
            DatabaseBlockEntity db = database(m, target);
            if (db != null) {
                int inserted = sim.getCount() - db.insertItem(sim.copy(), true).getCount();
                if (inserted <= 0) return false;
                db.insertItem(storage.extractItem(slot - 1, inserted, false), false);
                m.setChanged();
                return true;
            }
            IItemHandler inv = inventory(m, target);
            if (inv == null) return false;
            int inserted = sim.getCount() - ItemHandlerHelper.insertItem(inv, sim, false).getCount();
            if (inserted <= 0) return false;
            storage.extractItem(slot - 1, inserted, false);
            m.setChanged();
            return true;
        });
        fn("Inventory.PullItem", c -> {
            SimpleMachineBlockEntity m = machine(c);
            String target = c.stringArg(0);
            int slot = c.intArg(1), amount = c.intArg(2);
            IItemHandler storage = m.mainframeStorage;
            if (amount <= 0) return false;
            DatabaseBlockEntity db = database(m, target);
            if (db != null) {
                String key = dbKey(db, slot);
                if (key == null) return false;
                String id = db.itemIds.get(key);
                ItemStack sim = db.extractItem(id, amount, true);
                if (sim.isEmpty()) return false;
                int accepted = sim.getCount() - ItemHandlerHelper.insertItem(storage, sim.copy(), true).getCount();
                if (accepted <= 0) return false;
                ItemHandlerHelper.insertItem(storage, db.extractItem(id, accepted, false), false);
                m.setChanged();
                return true;
            }
            IItemHandler inv = inventory(m, target);
            if (inv == null || slot < 1 || slot > inv.getSlots()) return false;
            ItemStack sim = inv.extractItem(slot - 1, amount, true);
            if (sim.isEmpty()) return false;
            int inserted = sim.getCount() - ItemHandlerHelper.insertItem(storage, sim, false).getCount();
            if (inserted <= 0) return false;
            inv.extractItem(slot - 1, inserted, false);
            m.setChanged();
            return true;
        });
    }

    private static Map<String, Object> item(String name, int count) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Name", name);
        m.put("Count", count);
        return m;
    }

    private static Map<String, Object> match(String target, int slot, int count) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Id", target);
        m.put("Slot", slot);
        m.put("Count", count);
        return m;
    }

    /** NBT を JSON の形の Java の値にする（{@code json} の戻り値）。 */
    static Object tagToJava(Tag tag, int depth) {
        if (tag == null || depth > 32) return null;
        if (tag instanceof CompoundTag ct) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (String k : ct.getAllKeys()) m.put(k, tagToJava(ct.get(k), depth + 1));
            return m;
        }
        if (tag instanceof CollectionTag<?> list) {
            List<Object> out = new ArrayList<>();
            for (Tag t : list) out.add(tagToJava(t, depth + 1));
            return out;
        }
        if (tag instanceof NumericTag n) {
            return switch (tag.getId()) {
                case Tag.TAG_FLOAT, Tag.TAG_DOUBLE -> n.getAsDouble();
                case Tag.TAG_LONG -> n.getAsLong();
                default -> n.getAsInt();
            };
        }
        if (tag instanceof StringTag s) return s.getAsString();
        return tag.getAsString();
    }

    // ==========================================
    // database
    // ==========================================

    private static SimpleMachineBlockEntity mainframe(NativeCall c, String target) {
        SimpleMachineBlockEntity m = machine(c);
        if ("self".equals(target) || "localhost".equals(target)) return m;
        BlockPos pos = actionPos(m, target);
        if (pos != null && m.getLevel() != null && m.getLevel().getBlockEntity(pos) instanceof SimpleMachineBlockEntity master && master.isMainframeMaster) return master;
        return null;
    }

    private static List<DatabaseBlockEntity> databases(SimpleMachineBlockEntity master) {
        List<DatabaseBlockEntity> out = new ArrayList<>();
        if (master.getLevel() == null) return out;
        for (BlockPos p : master.mainframeParts) if (master.getLevel().getBlockEntity(p) instanceof DatabaseBlockEntity db) out.add(db);
        return out;
    }

    private void database() {
        fn("Database.GetUsage", c -> {
            SimpleMachineBlockEntity m = mainframe(c, c.stringArg(0));
            if (m == null) return "0 / 0";
            return m.getCore().getResourceAmount("item") + " / " + m.getCore().getResourceCapacity("item");
        });
        fn("Database.GetUsedCount", c -> {
            SimpleMachineBlockEntity m = mainframe(c, c.stringArg(0));
            return m == null ? 0 : clampInt(m.getCore().getResourceAmount("item"));
        });
        fn("Database.GetMaxCount", c -> {
            SimpleMachineBlockEntity m = mainframe(c, c.stringArg(0));
            return m == null ? 0 : clampInt(m.getCore().getResourceCapacity("item"));
        });
        fn("Database.GetResourceUsage", c -> {
            SimpleMachineBlockEntity m = mainframe(c, c.stringArg(0));
            return m == null ? 0.0 : (double) m.getCore().getResourceAmount(c.stringArg(1));
        });
        fn("Database.GetResourceCapacity", c -> {
            SimpleMachineBlockEntity m = mainframe(c, c.stringArg(0));
            return m == null ? 0.0 : (double) m.getCore().getResourceCapacity(c.stringArg(1));
        });
        fn("Database.GetResources", c -> {
            SimpleMachineBlockEntity m = mainframe(c, c.stringArg(0));
            Map<String, Object> out = new LinkedHashMap<>();
            if (m != null) {
                for (Map.Entry<String, MainframeCore.IResourceProvider> e : m.getCore().resourceProviders.entrySet()) {
                    Map<String, Object> info = new LinkedHashMap<>();
                    info.put("Amount", (double) e.getValue().getAmount());
                    info.put("Capacity", (double) e.getValue().getCapacity());
                    out.put(e.getKey(), info);
                }
            }
            return map(out);
        });
        fn("Database.UploadProgram", c -> {
            SimpleMachineBlockEntity m = mainframe(c, c.stringArg(0));
            String name = c.stringArg(1), code = c.stringArg(2);
            if (m == null) return false;
            c.charge(code.length() / 32);
            for (DatabaseBlockEntity db : databases(m)) {
                if (db.storedPrograms.containsKey(name)) {
                    db.storedPrograms.put(name, code);
                    db.setChanged();
                    return true;
                }
            }
            for (DatabaseBlockEntity db : databases(m)) {
                if (db.getUsedCount() + 5 <= db.getMaxCapacity()) {
                    db.storedPrograms.put(name, code);
                    db.setChanged();
                    return true;
                }
            }
            return false;
        });
        fn("Database.DownloadProgram", c -> {
            SimpleMachineBlockEntity m = mainframe(c, c.stringArg(0));
            if (m == null) return null;
            for (DatabaseBlockEntity db : databases(m)) {
                String code = db.storedPrograms.get(c.stringArg(1));
                if (code != null) return code;
            }
            return null;
        });
        fn("Database.ListPrograms", c -> {
            SimpleMachineBlockEntity m = mainframe(c, c.stringArg(0));
            List<String> out = new ArrayList<>();
            if (m != null) for (DatabaseBlockEntity db : databases(m)) out.addAll(db.storedPrograms.keySet());
            return list(out);
        });
    }

    // ==========================================
    // net
    // ==========================================

    private static CompoundTag beData(BlockEntity be) {
        if (be instanceof SimpleMachineBlockEntity sm && sm.getCore() != null) return sm.getCore().persistentData;
        return be.getPersistentData();
    }

    private static String ip(SimpleMachineBlockEntity m) {
        CompoundTag d = beData(m);
        return d.contains("IPAddress") ? d.getString("IPAddress") : "0.0.0.0";
    }

    private static SimpleMachineBlockEntity router(SimpleMachineBlockEntity m) {
        if (m.getLevel() == null || m.getCore() == null) return null;
        if (m.isMainframeMaster && m.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER)) return m;
        CompoundTag d = beData(m);
        if (d.contains("RouterPos")) {
            BlockEntity be = m.getLevel().getBlockEntity(BlockPos.of(d.getLong("RouterPos")));
            if (be instanceof SimpleMachineBlockEntity r && r.isMainframeMaster && r.getCore() != null && r.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER)) return r;
        }
        return null;
    }

    private static List<Map<String, Object>> scan(SimpleMachineBlockEntity m) {
        List<Map<String, Object>> out = new ArrayList<>();
        SimpleMachineBlockEntity router = router(m);
        if (router == null || router.getLevel() == null) return out;
        Level level = router.getLevel();
        for (BlockPos p : MCNetUtil.getConnectedDevices(level, router.getBlockPos())) {
            BlockEntity be = level.getBlockEntity(p);
            if (be == null) continue;
            CompoundTag d = beData(be);
            String ip = d.getString("IPAddress");
            if (!ip.isEmpty() && !"0.0.0.0".equals(ip)) {
                Map<String, Object> dev = new LinkedHashMap<>();
                dev.put("Ip", ip);
                dev.put("Type", DeviceAPIRegistry.getDeviceTypeFromBlockName(BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock()).toString()));
                dev.put("Tag", d.getString("NetworkTag"));
                out.add(dev);
            }
        }
        CompoundTag rData = router.getCore().persistentData;
        if (rData.contains("DHCPLeases")) {
            CompoundTag leases = rData.getCompound("DHCPLeases");
            for (String key : leases.getAllKeys()) {
                if (key.length() == 36 && key.split("-").length == 5) {
                    Map<String, Object> dev = new LinkedHashMap<>();
                    dev.put("Ip", leases.getString(key));
                    dev.put("Type", "portable_screen");
                    dev.put("Tag", "");
                    out.add(dev);
                }
            }
        }
        return out;
    }

    private void net() {
        fn("Net.GetIp", c -> ip(machine(c)));
        fn("Net.GetSubnet", c -> {
            CompoundTag d = beData(machine(c));
            return d.contains("SubnetMask") ? d.getString("SubnetMask") : "0.0.0.0";
        });
        fn("Net.GetGateway", c -> {
            CompoundTag d = beData(machine(c));
            return d.contains("DefaultGateway") ? d.getString("DefaultGateway") : "0.0.0.0";
        });
        fn("Net.SetConfig", c -> {
            String ip = c.stringArg(0), subnet = c.stringArg(1), gateway = c.stringArg(2);
            if (!MCNetUtil.isValidIp(ip) || !MCNetUtil.isValidIp(subnet) || !MCNetUtil.isValidIp(gateway)) return false;
            SimpleMachineBlockEntity m = machine(c);
            CompoundTag d = beData(m);
            d.putString("IPAddress", ip);
            d.putString("SubnetMask", subnet);
            d.putString("DefaultGateway", gateway);
            m.setChanged();
            return true;
        });
        fn("Net.SetTag", c -> {
            machine(c).getCore().setMachineLabel(c.stringArg(0));
            return true;
        });
        fn("Net.Scan", c -> {
            List<Map<String, Object>> all = scan(machine(c));
            c.charge(all.size() * 4L);
            return list(all);
        });
        fn("Net.GetIPsByType", c -> {
            List<String> out = new ArrayList<>();
            for (Map<String, Object> d : scan(machine(c))) if (c.stringArg(0).equalsIgnoreCase((String) d.get("type"))) out.add((String) d.get("ip"));
            return list(out);
        });
        fn("Net.GetIPsByTag", c -> {
            List<String> out = new ArrayList<>();
            for (Map<String, Object> d : scan(machine(c))) if (c.stringArg(0).equals(d.get("tag"))) out.add((String) d.get("ip"));
            return list(out);
        });
        fn("Net.Resolve", c -> {
            String domain = c.stringArg(0);
            if (domain == null || domain.isEmpty()) return null;
            if (MCNetUtil.isValidIp(domain)) return domain;
            SimpleMachineBlockEntity router = router(machine(c));
            if (router != null && router.getCore().persistentData.getBoolean("DNSServerEnabled")) {
                CompoundTag records = router.getCore().persistentData.getCompound("DNSRecords");
                if (records.contains(domain)) return records.getString(domain);
            }
            return null;
        });
        fn("Net.Send", c -> {
            SimpleMachineBlockEntity m = machine(c);
            String targetIp = c.stringArg(0);
            int port = c.intArg(1);
            String data = c.stringArg(2);
            c.charge(data.length() / 32);
            String myIp = ip(m);
            if ("0.0.0.0".equals(myIp) || "0.0.0.0".equals(targetIp)) return false;
            if ("127.0.0.1".equals(targetIp) || myIp.equals(targetIp)) {
                host(c).fire("NetReceive", "127.0.0.1", port, data);
                return true;
            }
            SimpleMachineBlockEntity router = router(m);
            if (router == null) {
                host(c).log("Network Error: Gateway unreachable. (No Router found)");
                return false;
            }
            CompoundTag d = beData(m);
            String subnet = d.contains("SubnetMask") ? d.getString("SubnetMask") : "0.0.0.0";
            if (!MCNetUtil.isSameSubnet(myIp, targetIp, subnet)) {
                // WAN（別のサブネット）はない（PL-6c で宣言から外した）
                return false;
            }
            Level level = router.getLevel();
            for (BlockPos p : MCNetUtil.getConnectedDevices(level, router.getBlockPos())) {
                BlockEntity be = level.getBlockEntity(p);
                if (be != null && targetIp.equals(beData(be).getString("IPAddress"))) {
                    if (be instanceof SimpleMachineBlockEntity target && target.getCore() != null && target.getCore().script() != null
                            && target.getCore().script().isRunning()) {
                        return target.getCore().script().fire("NetReceive", myIp, port, data);
                    }
                    return false;
                }
            }
            return false;
        });
    }

    // ==========================================
    // 無線（PH-4）
    // ==========================================

    private interface RadioOp {
        Object run(com.nishiyu.lunex.script.Radio radio, MachineHost host, NativeCall c);
    }

    private void radioFn(String key, RadioOp op) {
        fn(key, c -> {
            try {
                return op.run(com.nishiyu.lunex.script.Radio.server(), host(c), c);
            } catch (IllegalArgumentException e) {
                throw new ScriptError(RuntimeCode.HOST_ERROR, c.name(), e.getMessage());
            }
        });
    }

    private void radio() {
        radioFn("Radio.Send", (radio, host, c) -> {
            String data = c.stringArg(1);
            c.charge(data == null ? 0 : data.length() / 32);
            return radio.send(host, c.stringArg(0), data);
        });
        radioFn("Radio.Listen", (radio, host, c) -> {
            radio.listen(host, c.instance(), c.stringArg(0));
            return null;
        });
        radioFn("Radio.StopListening", (radio, host, c) -> {
            radio.stopListening(c.instance(), c.stringArg(0));
            return null;
        });
    }

    // ==========================================
    // printer・probe・rs
    // ==========================================

    private void printer() {
        fn("Printer.PrintBook", c -> {
            PrinterBlockEntity p = printerAt(c, c.stringArg(0));
            return p != null && p.printBook(c.stringArg(1), c.stringArg(2));
        });
        fn("Printer.WriteDisc", c -> {
            PrinterBlockEntity p = printerAt(c, c.stringArg(0));
            return p != null && p.createDisc(c.stringArg(1), c.stringArg(2));
        });
    }

    private static PrinterBlockEntity printerAt(NativeCall c, String target) {
        SimpleMachineBlockEntity m = machine(c);
        BlockPos pos = m.resolveDevice(target);
        return pos != null && m.getLevel() != null && m.getLevel().getBlockEntity(pos) instanceof PrinterBlockEntity p ? p : null;
    }

    private static ProbeBlockEntity probeAt(NativeCall c, String target) {
        SimpleMachineBlockEntity m = machine(c);
        BlockPos pos = m.resolveDevice(target);
        return pos != null && m.getLevel() != null && m.getLevel().getBlockEntity(pos) instanceof ProbeBlockEntity p ? p : null;
    }

    private void probe() {
        fn("Probe.SetFaceEnabled", c -> {
            Direction dir = ScriptDirections.requireAbsolute(c.arg(1), "Probe.SetFaceEnabled");
            ProbeBlockEntity probe = probeAt(c, c.stringArg(0));
            if (probe == null || probe.getLevel() == null) return false;
            BlockState state = probe.getLevel().getBlockState(probe.getBlockPos());
            if (!(state.getBlock() instanceof ProbeBlock)) return false;
            BooleanProperty prop = ProbeBlock.getPropertyByDirection(dir);
            boolean enabled = c.boolArg(2);
            if (state.getValue(prop) == enabled) return false;
            probe.getLevel().setBlock(probe.getBlockPos(), state.setValue(prop, enabled), 3);
            probe.notifyNetworkTagChanged();
            return true;
        });
        fn("Probe.GetFaceEnabled", c -> {
            Direction dir = ScriptDirections.requireAbsolute(c.arg(1), "Probe.GetFaceEnabled");
            ProbeBlockEntity probe = probeAt(c, c.stringArg(0));
            if (probe == null || probe.getLevel() == null) return false;
            BlockState state = probe.getLevel().getBlockState(probe.getBlockPos());
            return state.getBlock() instanceof ProbeBlock && state.getValue(ProbeBlock.getPropertyByDirection(dir));
        });
        fn("Probe.SetRedstone", c -> {
            Direction dir = ScriptDirections.requireAbsolute(c.arg(1), "Probe.SetRedstone");
            ProbeBlockEntity probe = probeAt(c, c.stringArg(0));
            if (probe == null || probe.getLevel() == null) return false;
            probe.redstoneOutputs.put(dir, Math.max(0, Math.min(15, c.intArg(2))));
            probe.setChanged();
            probe.getLevel().updateNeighborsAt(probe.getBlockPos(), probe.getBlockState().getBlock());
            probe.getLevel().updateNeighborsAt(probe.getBlockPos().relative(dir), probe.getBlockState().getBlock());
            return true;
        });
        fn("Probe.GetRedstone", c -> {
            Direction dir = ScriptDirections.requireAbsolute(c.arg(1), "Probe.GetRedstone");
            ProbeBlockEntity probe = probeAt(c, c.stringArg(0));
            if (probe == null || probe.getLevel() == null) return 0;
            return probe.getLevel().getSignal(probe.getBlockPos().relative(dir), dir);
        });
        fn("Probe.GetBlockName", c -> {
            Direction dir = ScriptDirections.requireAbsolute(c.arg(1), "Probe.GetBlockName");
            ProbeBlockEntity probe = probeAt(c, c.stringArg(0));
            if (probe == null || probe.getLevel() == null) return "minecraft:air";
            return BuiltInRegistries.BLOCK.getKey(probe.getLevel().getBlockState(probe.getBlockPos().relative(dir)).getBlock()).toString();
        });
        fn("Redstone.SetRedstoneOutput", c -> {
            SimpleMachineBlockEntity m = machine(c);
            String target = c.stringArg(0);
            int power = Math.max(0, Math.min(15, c.intArg(1)));
            Level level = level(c);
            ProbeBlockEntity probe = null;
            Direction dir = null;
            if (target.contains(":")) {
                String[] parts = target.split(":", 2);
                BlockPos base = m.resolveDevice(parts[0]);
                dir = parseFace(parts[1]);
                if (base != null && dir != null && level.getBlockEntity(base) instanceof ProbeBlockEntity p) probe = p;
            } else {
                BlockPos pos = m.resolveDevice(target);
                if (pos != null && level.getBlockEntity(pos) instanceof ProbeBlockEntity p) probe = p;
            }
            if (probe == null) return null;
            if (dir != null) probe.redstoneOutputs.put(dir, power);
            else for (Direction d : Direction.values()) probe.redstoneOutputs.put(d, power);
            probe.sync();
            level.updateNeighborsAt(probe.getBlockPos(), probe.getBlockState().getBlock());
            return null;
        });
        fn("Redstone.GetAnalogRedstoneInput", c -> analogInput(c, c.stringArg(0)));
        fn("Redstone.GetRedstoneInput", c -> analogInput(c, c.stringArg(0)) > 0);
    }

    private static int analogInput(NativeCall c, String target) {
        SimpleMachineBlockEntity m = machine(c);
        Level level = level(c);
        if (target.contains(":")) {
            String[] parts = target.split(":", 2);
            BlockPos base = m.resolveDevice(parts[0]);
            Direction dir = parseFace(parts[1]);
            if (base != null && dir != null) return level.getSignal(base.relative(dir), dir);
        }
        BlockPos pos = m.resolveDevice(target);
        return pos != null ? level.getBestNeighborSignal(pos) : 0;
    }

    // ==========================================
    // router
    // ==========================================

    private static SimpleMachineBlockEntity targetRouter(NativeCall c, String target) {
        SimpleMachineBlockEntity m = machine(c);
        if (m.getCore() == null || target == null || target.isEmpty()) return null;
        if (target.equals("self") || target.equals("localhost")) {
            return m.isMainframeMaster && m.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER) ? m : null;
        }
        BlockPos pos = m.resolveDevice(target);
        if (pos != null && m.getLevel() != null && m.getLevel().getBlockEntity(pos) instanceof SimpleMachineBlockEntity r
                && r.isMainframeMaster && r.getCore() != null && r.getCore().activeFeatures.contains(MainframeConstants.FEATURE_ROUTER)) return r;
        return null;
    }

    private interface RouterOp {
        boolean apply(SimpleMachineBlockEntity router, CompoundTag data);
    }

    private void routerFn(String key, RouterOp op) {
        fn(key, c -> {
            SimpleMachineBlockEntity r = targetRouter(c, c.stringArg(0));
            if (r == null) return false;
            boolean ok = op.apply(r, r.getCore().persistentData);
            if (ok) r.setChanged();
            return ok;
        });
    }

    private void router() {
        fn("Router.StartDHCPServer", c -> {
            SimpleMachineBlockEntity r = targetRouter(c, c.stringArg(0));
            if (r == null) return false;
            CompoundTag d = r.getCore().persistentData;
            d.putBoolean("DHCPServerEnabled", true);
            d.putString("DHCPBaseIP", c.stringArg(1));
            d.putInt("DHCPStartOctet", c.intArg(2));
            d.putInt("DHCPPoolSize", c.intArg(3));
            d.putString("DHCPSubnet", c.stringArg(4));
            d.putString("DHCPGateway", c.stringArg(5));
            if (!d.contains("DHCPLeases")) d.put("DHCPLeases", new CompoundTag());
            r.setChanged();
            if (r.getCore().script() != null) r.getCore().script().fire("NetworkUpdated");
            return true;
        });
        routerFn("Router.StopDHCPServer", (r, d) -> {
            d.putBoolean("DHCPServerEnabled", false);
            return true;
        });
        routerFn("Router.StartDNSServer", (r, d) -> {
            d.putBoolean("DNSServerEnabled", true);
            if (!d.contains("DNSRecords")) d.put("DNSRecords", new CompoundTag());
            return true;
        });
        fn("Router.AddDNSRecord", c -> {
            SimpleMachineBlockEntity r = targetRouter(c, c.stringArg(0));
            if (r == null || !r.getCore().persistentData.getBoolean("DNSServerEnabled")) return false;
            CompoundTag records = r.getCore().persistentData.getCompound("DNSRecords");
            records.putString(c.stringArg(1), c.stringArg(2));
            r.getCore().persistentData.put("DNSRecords", records);
            r.setChanged();
            return true;
        });
        fn("Router.SetPortForward", c -> {
            SimpleMachineBlockEntity r = targetRouter(c, c.stringArg(0));
            if (r == null) return false;
            CompoundTag d = r.getCore().persistentData;
            CompoundTag pf = d.contains("PortForwards") ? d.getCompound("PortForwards") : new CompoundTag();
            pf.putString(String.valueOf(c.intArg(1)), c.stringArg(2));
            d.put("PortForwards", pf);
            r.setChanged();
            return true;
        });
        fn("Router.RemovePortForward", c -> {
            SimpleMachineBlockEntity r = targetRouter(c, c.stringArg(0));
            if (r == null || !r.getCore().persistentData.contains("PortForwards")) return false;
            CompoundTag pf = r.getCore().persistentData.getCompound("PortForwards");
            pf.remove(String.valueOf(c.intArg(1)));
            r.getCore().persistentData.put("PortForwards", pf);
            r.setChanged();
            return true;
        });
        fn("Router.AddReplaceRule", c -> {
            SimpleMachineBlockEntity r = targetRouter(c, c.stringArg(0));
            if (r == null) return false;
            CompoundTag d = r.getCore().persistentData;
            ListTag rules = d.contains("ReplaceRules") ? d.getList("ReplaceRules", Tag.TAG_COMPOUND) : new ListTag();
            CompoundTag rule = new CompoundTag();
            rule.putInt("port", c.intArg(1));
            rule.putString("search", c.stringArg(2));
            rule.putString("replace", c.stringArg(3));
            rules.add(rule);
            d.put("ReplaceRules", rules);
            r.setChanged();
            return true;
        });
        routerFn("Router.ClearReplaceRules", (r, d) -> {
            d.remove("ReplaceRules");
            return true;
        });
        fn("Router.AddFilterRule", c -> {
            SimpleMachineBlockEntity r = targetRouter(c, c.stringArg(0));
            if (r == null) return false;
            CompoundTag d = r.getCore().persistentData;
            CompoundTag filters = d.contains("FilterRules") ? d.getCompound("FilterRules") : new CompoundTag();
            filters.putBoolean(c.stringArg(1), c.boolArg(2));
            d.put("FilterRules", filters);
            r.setChanged();
            return true;
        });
        fn("Router.GetPacketLogs", c -> {
            SimpleMachineBlockEntity r = targetRouter(c, c.stringArg(0));
            List<Map<String, Object>> out = new ArrayList<>();
            if (r != null && r.getCore().persistentData.contains("PacketLogs")) {
                ListTag logs = r.getCore().persistentData.getList("PacketLogs", Tag.TAG_COMPOUND);
                for (int i = 0; i < logs.size(); i++) {
                    CompoundTag e = logs.getCompound(i);
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("SrcIp", e.getString("srcIp"));
                    m.put("DestIp", e.getString("destIp"));
                    m.put("Port", e.getInt("port"));
                    m.put("Data", e.getString("data"));
                    m.put("Time", (double) e.getLong("time"));
                    out.add(m);
                }
            }
            c.charge(out.size());
            return list(out);
        });
        routerFn("Router.ClearPacketLogs", (r, d) -> {
            d.remove("PacketLogs");
            return true;
        });
    }

    // ==========================================
    // screen・speaker
    // ==========================================

    private void screen() {
        fn("Screen.GetWidth", c -> {
            List<ScreenSession> s = host(c).screens().resolveSessions(c.stringArg(0));
            return s.isEmpty() ? 0 : s.get(0).getWidth();
        });
        fn("Screen.GetHeight", c -> {
            List<ScreenSession> s = host(c).screens().resolveSessions(c.stringArg(0));
            return s.isEmpty() ? 0 : s.get(0).getHeight();
        });
        fn("Screen.Load", c -> {
            String source = c.stringArg(1);
            if (source == null || source.trim().isEmpty()) throw new ScriptError(RuntimeCode.HOST_ERROR, "Screen.Load", "source が空です");
            String css = c.has(2) ? c.stringArg(2) : null;
            String script = c.has(3) ? c.stringArg(3) : null;
            if (script != null) script = host(c).withHelpers(script);
            List<ScreenSession> s = host(c).screens().resolveSessions(c.stringArg(0));
            if (s.isEmpty()) return false;
            for (ScreenSession session : s) session.load(source, css, script);
            return true;
        });
        fn("Screen.Reload", c -> {
            List<ScreenSession> s = host(c).screens().resolveSessions(c.stringArg(0));
            if (s.isEmpty()) return false;
            for (ScreenSession session : s) session.reload();
            return true;
        });
        fn("Screen.ClearScreen", c -> {
            for (ScreenSession session : host(c).screens().resolveSessions(c.stringArg(0))) session.clear();
            return null;
        });
        fn("Screen.SetLODColor", c -> {
            for (ScreenBlockEntity s : host(c).screens().getScreensFast(c.stringArg(0))) s.setLODColor(c.intArg(1));
            return null;
        });
        fn("Screen.LinkSpeakers", c -> {
            SimpleMachineBlockEntity m = machine(c);
            List<ScreenBlockEntity> screens = host(c).screens().getScreensFast(c.stringArg(0));
            if (screens.isEmpty()) return false;
            ScriptArray targets = (ScriptArray) c.arg(1);
            List<BlockPos> speakers = new ArrayList<>();
            for (Object t : targets.toList()) {
                BlockPos p = actionPos(m, (String) t);
                if (p != null && level(c).getBlockEntity(p) instanceof SpeakerBlockEntity && !speakers.contains(p)) speakers.add(p);
            }
            boolean any = false;
            for (ScreenBlockEntity sbe : screens) {
                if (speakers.isEmpty() && targets.size() > 0) {
                    sbe.setLinkedSpeakers(new ArrayList<>());
                } else {
                    sbe.setLinkedSpeakers(new ArrayList<>(speakers));
                    host(c).linkedScreen(sbe.isMaster ? sbe.getBlockPos() : (sbe.masterPos != null ? sbe.masterPos : sbe.getBlockPos()));
                    any = true;
                }
            }
            return any || targets.size() == 0;
        });
        fn("Screen.SendFetchResponse", c -> {
            CompoundTag tag = new CompoundTag();
            tag.putString("requestId", c.stringArg(0));
            tag.putString("json", c.stringArg(1));
            net.neoforged.neoforge.network.PacketDistributor.sendToAllPlayers(
                    new com.nishiyu.lunex.network.packet.s2c.S2CPackets.AppMessageS2CPacket("global", "fetch_response", tag));
            return null;
        });
        fn("Screen.BroadcastEvent", c -> {
            for (ScreenSession session : host(c).screens().resolveSessions(c.stringArg(0))) {
                CompoundTag tag = new CompoundTag();
                tag.putString("eventName", c.stringArg(1));
                tag.putString("json", c.stringArg(2));
                net.neoforged.neoforge.network.PacketDistributor.sendToAllPlayers(
                        new com.nishiyu.lunex.network.packet.s2c.S2CPackets.AppMessageS2CPacket(session.getSessionId(), "server_event", tag));
            }
            return null;
        });
    }

    private void speaker() {
        fn("Speaker.SetMaxSoundDistance", c -> {
            BlockPos pos = actionPos(machine(c), c.stringArg(0));
            if (pos != null && level(c).getBlockEntity(pos) instanceof SpeakerBlockEntity s) {
                s.setMaxDistance((float) c.doubleArg(1));
                return true;
            }
            return false;
        });
        fn("Speaker.PlaySound", c -> {
            BlockPos pos = actionPos(machine(c), c.stringArg(0));
            Level level = level(c);
            if (pos == null || !(level.getBlockEntity(pos) instanceof SpeakerBlockEntity s)) return false;
            ResourceLocation id = ResourceLocation.tryParse(c.stringArg(1));
            var sound = id == null ? null : BuiltInRegistries.SOUND_EVENT.get(id);
            if (sound == null) return false;
            level.playSound(null, pos, sound, SoundSource.RECORDS, s.getMaxDistance() / 16.0f, (float) c.doubleArg(2));
            return true;
        });
    }

    // ==========================================
    // commands・fs・http（権限が要る）
    // ==========================================

    private void commands() {
        fn("Commands.ExecCommand", c -> {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("Success", false);
            result.put("Output", List.of());
            if (!(machine(c).getLevel() instanceof ServerLevel sl)) return map(result);
            List<String> lines = new ArrayList<>();
            CommandSource sink = new CommandSource() {
                @Override
                public void sendSystemMessage(Component component) {
                    lines.add(component.getString());
                }

                @Override
                public boolean acceptsSuccess() {
                    return true;
                }

                @Override
                public boolean acceptsFailure() {
                    return true;
                }

                @Override
                public boolean shouldInformAdmins() {
                    return false;
                }
            };
            CommandSourceStack stack = new CommandSourceStack(sink, Vec3.atCenterOf(machine(c).getBlockPos()), Vec2.ZERO, sl, 4,
                    "Lunex", Component.literal("Lunex Machine"), sl.getServer(), null).withSuppressedOutput();
            try {
                sl.getServer().getCommands().performPrefixedCommand(stack, c.stringArg(0));
                result.put("Success", true);
                result.put("Output", lines);
            } catch (RuntimeException e) {
                Lunex.LOGGER.warn("[Lunex] Command execution failed: {}", e.getMessage());
            }
            return map(result);
        });
    }

    /** マシンのワークスペースのフォルダ（なければマシンの ID で作る）。 */
    private static Path workspaceDir(NativeCall c) {
        SimpleMachineBlockEntity m = machine(c);
        String ws = m.getCore().getWorkspaceId();
        if (ws.isEmpty() || ws.contains("..") || ws.contains("/") || ws.contains("\\")) {
            ws = m.getCore().machineId.toString();
            m.getCore().setWorkspaceId(ws);
        }
        var server = m.getLevel() == null ? null : m.getLevel().getServer();
        Path base = server != null ? WorkspaceManager.getBaseDir(server) : Path.of(Config.WORKSPACE_DIR.get());
        Path dir = base.resolve(ws).toAbsolutePath().normalize();
        try {
            Files.createDirectories(dir);
        } catch (Exception ignored) {
        }
        return dir;
    }

    /** ワークスペースの中の位置（外を指す名前・{@code .lifespan} は null）。 */
    static Path safePath(Path base, String relative) {
        if (relative == null || relative.contains("..") || relative.contains(":")) return null;
        while (relative.startsWith("/") || relative.startsWith("\\")) relative = relative.substring(1);
        Path target = base.resolve(relative).toAbsolutePath().normalize();
        if (!target.startsWith(base)) return null;
        if (target.getFileName() != null && target.getFileName().toString().equals(".lifespan")) return null;
        return target;
    }

    private void fs() {
        fn("Fs.ReadFile", c -> {
            Path p = safePath(workspaceDir(c), c.stringArg(0));
            if (p == null || !Files.isRegularFile(p)) return null;
            try {
                String text = Files.readString(p, StandardCharsets.UTF_8);
                c.charge(text.length() / 32);
                return text;
            } catch (Exception e) {
                return null;
            }
        });
        fn("Fs.SaveFile", c -> {
            Path p = safePath(workspaceDir(c), c.stringArg(0));
            String content = c.stringArg(1);
            if (p == null || content == null) return false;
            c.charge(content.length() / 32);
            try {
                if (p.getParent() != null) Files.createDirectories(p.getParent());
                Files.writeString(p, content, StandardCharsets.UTF_8);
                return true;
            } catch (Exception e) {
                return false;
            }
        });
        fn("Fs.List", c -> {
            String rel = c.stringArg(0);
            Path p = safePath(workspaceDir(c), rel == null || rel.isEmpty() ? "." : rel);
            List<String> out = new ArrayList<>();
            if (p == null || !Files.isDirectory(p)) return list(out);
            try (Stream<Path> s = Files.list(p)) {
                for (Path x : s.sorted().toList()) {
                    String n = x.getFileName().toString();
                    if (!n.equals(".lifespan")) out.add(n);
                }
            } catch (Exception ignored) {
            }
            return list(out);
        });
        fn("Fs.Exists", c -> {
            Path p = safePath(workspaceDir(c), c.stringArg(0));
            return p != null && Files.exists(p);
        });
        fn("Fs.IsDir", c -> {
            Path p = safePath(workspaceDir(c), c.stringArg(0));
            return p != null && Files.isDirectory(p);
        });
        fn("Fs.MakeDir", c -> {
            Path p = safePath(workspaceDir(c), c.stringArg(0));
            if (p == null) return false;
            try {
                Files.createDirectories(p);
                return true;
            } catch (Exception e) {
                return false;
            }
        });
        fn("Fs.Delete", c -> {
            Path base = workspaceDir(c);
            Path p = safePath(base, c.stringArg(0));
            if (p == null || p.equals(base)) return false;
            try {
                return Files.deleteIfExists(p);
            } catch (Exception e) {
                return false;
            }
        });
    }

    /** HTTP の結果（{@code HttpResponse}）。 */
    static Map<String, Object> response(boolean ok, int status, String body, String error) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Ok", ok);
        m.put("Status", status);
        m.put("Body", body);
        m.put("Error", error);
        return m;
    }

    private void http() {
        fn("Http.Get", c -> request(c, c.stringArg(0), "GET", null, Map.of()));
        fn("Http.Post", c -> request(c, c.stringArg(0), "POST", c.stringArg(1), Map.of()));
        fn("Http.Request", c -> {
            String method = c.has(1) ? c.stringArg(1) : "GET";
            String body = c.has(2) ? c.stringArg(2) : null;
            Map<String, String> headers = new LinkedHashMap<>();
            if (c.has(3) && c.arg(3) instanceof ScriptMap h) {
                for (Map.Entry<Object, Object> e : h.toMap().entrySet()) {
                    if (e.getValue() instanceof String v) headers.put(String.valueOf(e.getKey()), v);
                }
            }
            return request(c, c.stringArg(0), method, body, headers);
        });
    }

    /** 外部の処理として始め、別のスレッド（仮想スレッド）で送る。完了は次のスクリプトの tick に受け取る。 */
    private static Object request(NativeCall c, String url, String method, String body, Map<String, String> headers) {
        HostOp op = c.beginHostOp("http", method + " " + url);
        if (!MachineScripts.httpEnabled()) {
            op.complete(response(false, 0, "", "HTTP API is disabled in the config"));
            return op.task();
        }
        Thread.startVirtualThread(() -> op.complete(send(url, method, body, headers)));
        return op.task();
    }

    /** HTTP を送る（制限: http・https だけ、既定でローカルの宛先を拒む、5 秒の期限）。 */
    static Map<String, Object> send(String urlStr, String method, String body, Map<String, String> headers) {
        try {
            URL url = URI.create(urlStr).toURL();
            String scheme = url.getProtocol();
            if (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https")) {
                return response(false, 0, "", "unsupported protocol: " + scheme);
            }
            boolean allowLocal;
            try {
                allowLocal = Config.HTTP_ALLOW_LOCAL_IP.get();
            } catch (IllegalStateException e) {
                allowLocal = false;
            }
            if (!allowLocal) {
                InetAddress a = InetAddress.getByName(url.getHost());
                if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()) {
                    return response(false, 0, "", "access to local/private addresses is blocked");
                }
            }
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method == null || method.isEmpty() ? "GET" : method.toUpperCase(Locale.ROOT));
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            for (Map.Entry<String, String> e : headers.entrySet()) conn.setRequestProperty(e.getKey(), e.getValue());
            if (body != null && !body.isEmpty() && (conn.getRequestMethod().equals("POST") || conn.getRequestMethod().equals("PUT"))) {
                conn.setDoOutput(true);
                try (var os = conn.getOutputStream()) {
                    os.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            String text = "";
            try (InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
                if (is != null) text = new String(is.readNBytes(1 << 20), StandardCharsets.UTF_8);
            }
            return response(code < 400, code, text, code < 400 ? "" : "HTTP " + code);
        } catch (Exception e) {
            return response(false, 0, "", String.valueOf(e.getMessage()));
        }
    }
}
