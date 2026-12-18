package com.nishiyu.lunex.api.bio;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridInventory;
import com.nishiyu.lunex.bio.entity.grid.GridMath;
import com.nishiyu.lunex.bio.entity.bt.BehaviorTree;
import com.nishiyu.lunex.bio.entity.bt.Blackboard;
import com.nishiyu.lunex.bio.entity.bt.TreeSpec;
import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import com.nishiyu.lunex.lua.EntityServerLuaVM;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

public class MobEntityAPI {
    private final CustomBioMobEntity mob;
    private final EntityServerLuaVM vm;
    private final Map<String, List<LuaValue>> eventListeners = new ConcurrentHashMap<>();

    public MobEntityAPI(CustomBioMobEntity mob, EntityServerLuaVM vm) {
        this.mob = mob;
        this.vm = vm;
    }

    @LuaFunction(
            value = "イベントリスナーを登録します。",
            en = "Registers an event listener.",
            args = {"str:eventName", "val:callback"},
            rets = {}
    )
    public void addEventListener(String eventName, LuaValue callback) {
        if (callback.isfunction()) {
            eventListeners.computeIfAbsent(eventName, k -> new CopyOnWriteArrayList<>()).add(callback);
        }
    }

    @LuaFunction(
            value = "イベントリスナーを登録します(addEventListenerのエイリアス)。",
            en = "Registers an event listener (alias for addEventListener).",
            args = {"str:eventName", "val:callback"},
            rets = {}
    )
    public void on(String eventName, LuaValue callback) {
        addEventListener(eventName, callback);
    }

    @LuaFunction(
            value = "イベントを強制発火させます。(システム内部から呼ばれます)",
            en = "Dispatches an event.",
            args = {"str:eventName", "table:argsTable"},
            rets = {}
    )
    public void dispatchEvent(String eventName, LuaTable argsTable) {
        List<LuaValue> listeners = eventListeners.get(eventName);
        if (listeners != null) {
            for (LuaValue listener : listeners) {
                try {
                    if (argsTable != null && argsTable.istable() && argsTable.length() > 0) {
                        LuaValue arg1 = argsTable.get(1);
                        LuaValue arg2 = argsTable.get(2);
                        LuaValue arg3 = argsTable.get(3);
                        if (!arg3.isnil()) listener.call(arg1, arg2, arg3);
                        else if (!arg2.isnil()) listener.call(arg1, arg2);
                        else if (!arg1.isnil()) listener.call(arg1);
                        else listener.call();
                    } else {
                        listener.call();
                    }
                } catch (Exception e) {
                    Lunex.LOGGER.error("Event error: " + eventName, e);
                }
            }
        }
    }

    // ==========================================================
    // ビヘイビアツリー（PT・決定 LM）
    //   木は bt.* で組み立て、mob.setTree で載せる。木の検証は呼び出し時（Lua スレッド）に行い、
    //   メインスレッドへは不変の宣言（TreeSpec）だけを渡す（決定 LG）。
    // ==========================================================

    @LuaFunction(
            value = "ビヘイビアツリーを載せます。既定ではビヘイビアの木より優先する SCRIPT 段に載り、options.replace = true なら木全体を置き換えます。"
                    + "options.inputs には mob.setBlackboard で入れる黒板のキーを並べます（例: {\"home\"}）。",
            en = "Sets a behavior tree. By default it runs in the SCRIPT stage above the behaviors' trees; options.replace = true replaces the whole tree. "
                    + "List blackboard keys you set with mob.setBlackboard in options.inputs (e.g. {\"home\"}).",
            args = {"val:tree", "table:options"},
            rets = {}
    )
    public void setTree(Object tree, LuaValue options) {
        TreeSpec spec = BehaviorTreeAPI.toSpec(tree, "mob.setTree の引数");
        boolean replace = false;
        Map<String, Blackboard.Type> inputs = new HashMap<>();
        if (options != null && options.istable()) {
            replace = options.get("replace").toboolean();
            LuaValue in = options.get("inputs");
            if (in.istable()) {
                for (int i = 1; i <= in.length(); i++) inputs.put(in.get(i).checkjstring(), Blackboard.Type.ANY);
            } else if (!in.isnil()) {
                throw new LuaError("mob.setTree: options.inputs はキー名の配列");
            }
        } else if (options != null && !options.isnil()) {
            throw new LuaError("mob.setTree: options はテーブル");
        }
        List<String> problems = BehaviorTree.validate(spec, inputs);
        if (!problems.isEmpty()) throw new LuaError("mob.setTree: " + String.join("; ", problems));
        boolean replaceTree = replace;
        vm.executeInMainThreadSync(() -> {
            mob.grid.release(); // 木を使ったらグリッドモードを抜ける
            mob.brain.setScriptTree(spec, replaceTree);
            return null;
        }, 0, false);
    }

    @LuaFunction(
            value = "mob.setTree で載せた木を外し、ビヘイビアの木だけに戻します。",
            en = "Removes the tree set with mob.setTree, leaving only the behaviors' trees.",
            args = {},
            rets = {}
    )
    public void clearTree() {
        vm.executeInMainThreadSync(() -> {
            mob.brain.clearScriptTree();
            return null;
        }, 0, false);
    }

    @LuaFunction(
            value = "木の実行中の枝を返します（例: \"root > COMBAT > fighter > engage > attack_melee\"。何もしていなければ空文字列）。",
            en = "Returns the running branch of the tree (e.g. \"root > COMBAT > fighter > engage > attack_melee\"; empty when idle).",
            args = {},
            rets = {"str:path"},
            isAsync = false
    )
    public String getRunningPath() {
        return mob.brain.runningPath();
    }

    @LuaFunction(
            value = "黒板の値の写しを返します（数値・文字列・真偽値。エンティティは {kind=\"entity\", type, uuid, name, x, y, z}、"
                    + "ブロック位置は {kind=\"block\", block, x, y, z}。無ければ nil）。",
            en = "Returns a copy of a blackboard value (number, string, boolean; entities as {kind=\"entity\", type, uuid, name, x, y, z}, "
                    + "block positions as {kind=\"block\", block, x, y, z}; nil when absent).",
            args = {"str:key"},
            rets = {"val:value"}
    )
    public LuaValue getBlackboard(String key) {
        Object snapshot = vm.executeInMainThreadSync(() -> snapshotOf(mob.brain.blackboard().get(key)), 0, false);
        return toLua(snapshot);
    }

    @LuaFunction(
            value = "黒板に値を入れます（数値・文字列・真偽値、{x, y, z} のテーブルはブロック位置。nil で消す）。",
            en = "Puts a value on the blackboard (number, string, boolean; an {x, y, z} table is a block position; nil removes it).",
            args = {"str:key", "val:value"},
            rets = {}
    )
    public void setBlackboard(String key, Object value) {
        // luaj は数値・文字列・真偽値を Java の値へ、nil を null へ写してから渡す（テーブルは LuaTable のまま）
        Object v = switch (value) {
            case null -> null;
            case Number n -> n.doubleValue();
            case String str -> str;
            case Boolean bool -> bool;
            case LuaValue t when t.istable() -> {
                LuaValue x = t.get("x"), y = t.get("y"), z = t.get("z");
                if (!x.isnumber() || !y.isnumber() || !z.isnumber()) throw new LuaError("mob.setBlackboard: テーブルは {x, y, z}");
                yield BlockPos.containing(x.todouble(), y.todouble(), z.todouble());
            }
            case LuaValue other when other.isnil() -> null;
            default -> throw new LuaError("mob.setBlackboard: " + (value instanceof LuaValue lv ? lv.typename() : value.getClass().getSimpleName())
                    + " は入れられない（数値・文字列・真偽値・{x, y, z}）");
        };
        vm.executeInMainThreadSync(() -> {
            mob.brain.blackboard().set(key, v);
            mob.brain.command("setBlackboard"); // 木を見回りを待たずに起こす（PE-2）
            return null;
        }, 0, false);
    }

    /** 黒板の値をメインスレッドで不変の Java 値へ写す。 */
    private Object snapshotOf(Object value) {
        if (value instanceof net.minecraft.world.entity.Entity e) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", "entity");
            m.put("type", String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType())));
            m.put("uuid", e.getUUID().toString());
            m.put("name", e.getName().getString());
            m.put("x", e.getX());
            m.put("y", e.getY());
            m.put("z", e.getZ());
            return m;
        }
        if (value instanceof BlockPos p) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", "block");
            m.put("block", String.valueOf(BuiltInRegistries.BLOCK.getKey(mob.level().getBlockState(p).getBlock())));
            m.put("x", (double) p.getX());
            m.put("y", (double) p.getY());
            m.put("z", (double) p.getZ());
            return m;
        }
        if (value instanceof net.minecraft.world.item.Item item) return String.valueOf(BuiltInRegistries.ITEM.getKey(item));
        return value;
    }

    private static LuaValue toLua(Object v) {
        if (v == null) return LuaValue.NIL;
        if (v instanceof Double d) return LuaValue.valueOf(d);
        if (v instanceof String s) return LuaValue.valueOf(s);
        if (v instanceof Boolean b) return LuaValue.valueOf(b);
        if (v instanceof Map<?, ?> m) {
            LuaTable t = new LuaTable();
            m.forEach((k, val) -> t.set(String.valueOf(k), toLua(val)));
            return t;
        }
        return LuaValue.valueOf(String.valueOf(v));
    }

    @LuaFunction(
            value = "指定した座標へ移動します（黒板の destination に入れ、mechanical の木が向かいます。mob.stop() まで保持します）。",
            en = "Moves to the specified coordinates (sets the blackboard's destination for the mechanical tree; kept until mob.stop()).",
            args = {"num:x", "num:y", "num:z"},
            rets = {}
    )
    public void moveTo(int x, int y, int z) {
        vm.executeInMainThreadSync(() -> {
            mob.grid.release();
            mob.brain.blackboard().set(BehaviorTree.DESTINATION, new BlockPos(x, y, z));
            mob.brain.command("moveTo");
            return null;
        }, 50, false);
    }

    @LuaFunction(
            value = "移動を停止します。",
            en = "Stops movement.",
            args = {},
            rets = {}
    )
    public void stop() {
        vm.executeInMainThreadSync(() -> {
            mob.brain.blackboard().remove(BehaviorTree.DESTINATION);
            mob.getNavigation().stop();
            mob.brain.command("stop");
            return null;
        }, 10, false);
    }

    // ==========================================================
    // グリッド動作（旧タートル API の移植）
    //   スロット番号は他の Lua API（inventory 等）と同じく 1 始まり。
    // ==========================================================

    @LuaFunction(
            value = "このモブが Lua 制御（mechanical）でグリッド動作 API を使えるか判定します。",
            en = "Returns whether this mob is Lua-controlled (mechanical) and can use the grid API.",
            args = {},
            rets = {"bool:isMechanical"},
            isAsync = false
    )
    public boolean isMechanical() {
        return mob.isMechanical() && !mob.isRemoved();
    }

    @LuaFunction(
            value = "向いている方向へ1マス前進します（グリッドモードへ入ります）。",
            en = "Moves forward by 1 block in the facing direction (enters grid mode).",
            args = {},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean forward() {
        return awaitGrid(() -> mob.grid.requestMove(mob.grid.getFacing()));
    }

    @LuaFunction(
            value = "1マス後退します（向きは変わりません）。",
            en = "Moves backward by 1 block (keeps facing).",
            args = {},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean back() {
        return awaitGrid(() -> mob.grid.requestMove(mob.grid.getFacing().getOpposite()));
    }

    @LuaFunction(
            value = "1マス上昇します。",
            en = "Moves up by 1 block.",
            args = {},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean up() {
        return awaitGrid(() -> mob.grid.requestMove(Direction.UP));
    }

    @LuaFunction(
            value = "1マス下降します。",
            en = "Moves down by 1 block.",
            args = {},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean down() {
        return awaitGrid(() -> mob.grid.requestMove(Direction.DOWN));
    }

    @LuaFunction(
            value = "左に90度旋回します。",
            en = "Turns 90 degrees to the left.",
            args = {},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean turnLeft() {
        return awaitGrid(() -> mob.grid.requestTurn(true));
    }

    @LuaFunction(
            value = "右に90度旋回します。",
            en = "Turns 90 degrees to the right.",
            args = {},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean turnRight() {
        return awaitGrid(() -> mob.grid.requestTurn(false));
    }

    @LuaFunction(
            value = "指定方向のブロックをツールで採掘し、ドロップを回収スロットへ格納します。水平方向は身長分の縦1列を掘ります。toolSlot に 0 を指定すると素手で掘ります。",
            en = "Digs the block(s) in the given direction with the tool and stores drops in the recovery slot. Horizontal digs clear a column as tall as the mob. toolSlot 0 means bare hand.",
            args = {"num:toolSlot", "num:recoverySlot", "str:direction"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean dig(int toolSlot, int recoverySlot, String direction) {
        return awaitGrid(() -> {
            Direction dir = GridDirection.resolve(mob.grid.getFacing(), direction);
            if (dir == null) return CompletableFuture.completedFuture(false);
            int size = mob.inventory.getContainerSize();
            int tool = toolSlot == 0 ? -1 : GridMath.toSlotIndex(toolSlot, size);
            int recovery = GridMath.toSlotIndex(recoverySlot, size);
            if ((toolSlot != 0 && tool < 0) || recovery < 0) return CompletableFuture.completedFuture(false);
            return mob.grid.requestDig(tool, recovery, dir);
        });
    }

    @LuaFunction(
            value = "指定スロットのブロックを指定方向へ設置します。",
            en = "Places the block from the given slot in the given direction.",
            args = {"num:slot", "str:direction"},
            rets = {"bool:success"},
            isAsync = true
    )
    public boolean place(int slot, String direction) {
        return vm.executeInMainThreadSync(() -> {
            Direction dir = GridDirection.resolve(mob.grid.getFacing(), direction);
            int index = GridMath.toSlotIndex(slot, mob.inventory.getContainerSize());
            return dir != null && index >= 0 && mob.grid.place(index, dir);
        });
    }

    @LuaFunction(
            value = "現在のグリッド向き（north/south/east/west）を返します。",
            en = "Returns the current grid facing (north/south/east/west).",
            args = {},
            rets = {"str:facing"},
            isAsync = false
    )
    public String getFacing() {
        // ロック中はグリッド向き、非ロック時は現在の体の向きに最も近い水平方向
        return mob.grid.getFacing().getName();
    }

    @LuaFunction(
            value = "グリッドモード（位置固定・AI停止）中かどうかを返します。",
            en = "Returns whether the mob is in grid mode (anchored, AI suspended).",
            args = {},
            rets = {"bool:locked"},
            isAsync = false
    )
    public boolean isGridLocked() {
        return mob.isGridLocked();
    }

    @LuaFunction(
            value = "グリッドモードを解除し、通常のAI・重力へ戻します。",
            en = "Leaves grid mode and returns to normal AI and gravity.",
            args = {},
            rets = {}
    )
    public void releaseGrid() {
        vm.executeInMainThreadSync(() -> {
            mob.grid.release();
            return null;
        });
    }

    @LuaFunction(
            value = "直前に失敗したグリッド動作の理由（blocked / no_energy / busy / invalid_slot / nothing_to_dig 等）を返します。",
            en = "Returns the reason the last grid action failed (blocked / no_energy / busy / invalid_slot / nothing_to_dig ...).",
            args = {},
            rets = {"str:reason"},
            isAsync = false
    )
    public String getLastGridError() {
        return mob.grid.getLastFailure();
    }

    @LuaFunction(
            value = "現在の稼働エネルギー(FE)を返します。",
            en = "Returns the current operating energy (FE).",
            args = {},
            rets = {"num:energy"},
            isAsync = false
    )
    public int getEnergy() {
        return mob.energy.getEnergyStored();
    }

    @LuaFunction(
            value = "稼働エネルギーの最大容量(FE)を返します。",
            en = "Returns the maximum operating energy (FE).",
            args = {},
            rets = {"num:maxEnergy"},
            isAsync = false
    )
    public int getMaxEnergy() {
        return mob.energy.getMaxEnergyStored();
    }

    @LuaFunction(
            value = "指定スロットの燃料を燃やしてエネルギーへ変換します。count 省略時は可能な限り投入します。得たエネルギー量を返します。",
            en = "Burns fuel from the given slot into energy. Omit count to use as much as fits. Returns the energy gained.",
            args = {"num:slot", "num:count"},
            rets = {"num:gained"},
            isAsync = false
    )
    public int refuel(int slot, Object count) {
        int max = optionalCount(count, "mob.refuel");
        return vm.executeInMainThreadSync(() -> {
            int index = GridMath.toSlotIndex(slot, mob.inventory.getContainerSize());
            return index < 0 ? 0 : mob.grid.refuel(index, max);
        });
    }

    @LuaFunction(
            value = "インベントリのスロット数を返します。",
            en = "Returns the number of inventory slots.",
            args = {},
            rets = {"num:size"},
            isAsync = false
    )
    public int getInventorySize() {
        return mob.inventory.getContainerSize();
    }

    @LuaFunction(
            value = "指定スロットのアイテム情報 {name, count} を返します。空なら nil です。",
            en = "Returns {name, count} for the given slot, or nil if empty.",
            args = {"num:slot"},
            rets = {"table:item"},
            isAsync = false
    )
    public LuaValue getItemDetail(int slot) {
        return vm.executeInMainThreadSync(() -> {
            int index = GridMath.toSlotIndex(slot, mob.inventory.getContainerSize());
            if (index < 0) return LuaValue.NIL;
            ItemStack stack = mob.inventory.getItem(index);
            if (stack.isEmpty()) return LuaValue.NIL;
            LuaTable t = new LuaTable();
            t.set("name", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            t.set("count", stack.getCount());
            return t;
        });
    }

    @LuaFunction(
            value = "指定スロットのアイテム数を返します。",
            en = "Returns the item count in the given slot.",
            args = {"num:slot"},
            rets = {"num:count"},
            isAsync = false
    )
    public int getItemCount(int slot) {
        return vm.executeInMainThreadSync(() -> {
            int index = GridMath.toSlotIndex(slot, mob.inventory.getContainerSize());
            return index < 0 ? 0 : mob.inventory.getItem(index).getCount();
        });
    }

    @LuaFunction(
            value = "スロット間でアイテムを移動し、移動した個数を返します。count 省略時はスタック全体です。",
            en = "Moves items between slots and returns the moved amount. Omit count to move the whole stack.",
            args = {"num:fromSlot", "num:toSlot", "num:count"},
            rets = {"num:moved"},
            isAsync = false
    )
    public int transferTo(int fromSlot, int toSlot, Object count) {
        int max = optionalCount(count, "mob.transferTo");
        return vm.executeInMainThreadSync(() -> {
            int size = mob.inventory.getContainerSize();
            return GridInventory.transfer(mob.inventory, GridMath.toSlotIndex(fromSlot, size), GridMath.toSlotIndex(toSlot, size), max);
        });
    }

    /**
     * 省略できる個数の引数（省略・nil で上限なし）。LuaJ は数値を Java の数値に変換してから渡すため、{@code LuaValue} 型の引数では
     * 個数を明示したときに「argument type mismatch」になっていた（PE-0 で再現・修正）。
     */
    static int optionalCount(Object count, String fn) {
        if (count == null || (count instanceof LuaValue v && v.isnil())) return Integer.MAX_VALUE;
        double d;
        if (count instanceof Number n) d = n.doubleValue();
        else if (count instanceof LuaValue v && v.isnumber()) d = v.todouble();
        else throw new LuaError(fn + ": count は数値（渡された値: " + count + "）");
        if (d < 0 || d != Math.floor(d) || d > Integer.MAX_VALUE) throw new LuaError(fn + ": count は 0 以上の整数（渡された値: " + count + "）");
        return (int) d;
    }

    /**
     * メインスレッドでグリッド動作を開始し、完了まで Lua スレッドを待機させる。
     * VM 停止・モブ消滅時は false を返す。
     */
    private boolean awaitGrid(Supplier<CompletableFuture<Boolean>> starter) {
        CompletableFuture<Boolean> future = vm.executeInMainThreadSync(starter::get);
        while (true) {
            try {
                return Boolean.TRUE.equals(future.get(250, TimeUnit.MILLISECONDS));
            } catch (TimeoutException e) {
                if (!vm.isRunning || mob.isRemoved()) return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LuaError("VM Stopped");
            } catch (ExecutionException e) {
                return false;
            }
        }
    }
}