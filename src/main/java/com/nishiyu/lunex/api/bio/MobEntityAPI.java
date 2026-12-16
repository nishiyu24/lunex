package com.nishiyu.lunex.api.bio;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridInventory;
import com.nishiyu.lunex.bio.entity.grid.GridMath;
import com.nishiyu.lunex.bio.entity.goals.DynamicComponentGoal;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition;
import com.nishiyu.lunex.bio.entity.goals.GoalPresetSpec;
import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import com.nishiyu.lunex.lua.EntityServerLuaVM;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.ai.goal.Goal;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import java.util.HashMap;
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

    @LuaFunction(
            value = "モブに事前定義されたAIゴールを追加します。",
            en = "Adds a predefined AI goal to the mob.",
            args = {"str:goalName", "table:options"},
            rets = {}
    )
    public void addGoal(String name, LuaTable options) {
        // 名前とオプションは呼び出し時に検証し、誤りは LuaError として呼び出し元へ返す（PX-4・決定 LH）
        GoalPresetSpec preset = GoalPresetSpec.byName(name);
        if (preset == null) {
            throw new LuaError("mob.addGoal: 未登録の Goal " + name + "（登録済み: "
                    + GoalPresetSpec.all().stream().map(GoalPresetSpec::name).toList() + "）");
        }
        // Lua テーブルは呼び出し元（Lua スレッド）で Java 側へ複製し、メインスレッドへは不変データだけを渡す（決定 LG）
        Map<String, Object> raw = GoalDefinition.valuesFromLua(options, Set.of());
        int priority = raw.get("priority") instanceof Number n ? n.intValue() : 5;
        double speed = raw.get("speed") instanceof Number n ? n.doubleValue() : 1.0;
        boolean isTargetOption = raw.get("isTarget") instanceof Boolean b && b;
        Map<String, Object> presetOptions = new HashMap<>(raw);
        presetOptions.keySet().removeAll(ADD_GOAL_KEYS);
        List<String> problems = preset.validateOptions(presetOptions);
        if (!problems.isEmpty()) throw new LuaError("mob.addGoal: " + String.join("; ", problems));
        Map<String, Object> opts = Map.copyOf(presetOptions);

        if (options != null && options.get("onAction").isfunction()) {
            String callbackId = "goal_" + name.toLowerCase() + "_" + UUID.randomUUID();
            eventListeners.computeIfAbsent(callbackId, k -> new CopyOnWriteArrayList<>()).add(options.get("onAction"));
        }

        vm.executeInMainThreadSync(() -> {
            mob.grid.release(); // AI ゴール系 API を使ったらグリッドモードを抜ける
            Goal goal = preset.create(mob, speed, opts);
            boolean isTargetGoal = GoalPresetSpec.isTargetGoal(goal)
                    || (goal instanceof DynamicComponentGoal && isTargetOption);
            if (isTargetGoal) {
                mob.targetSelector.addGoal(priority, goal);
            } else {
                mob.goalSelector.addGoal(priority, goal);
            }
            return null;
        }, 0, false);
    }

    /** {@code mob.addGoal} のオプションのうち、Goal 自体ではなく追加の仕方を決めるキー。 */
    private static final Set<String> ADD_GOAL_KEYS = Set.of("priority", "speed", "isTarget");

    @LuaFunction(
            value = "カスタムAIゴール(JSON)を定義・追加します。",
            en = "Defines and adds a custom AI goal using JSON.",
            args = {"table:definition"},
            rets = {}
    )
    public void buildGoal(LuaTable definition) {
        int priority = definition.get("priority").isnil() ? 5 : definition.get("priority").checkint();
        // Lua スレッドで不変スナップショットへ複製し（決定 LG）、部品と引数を検証する。誤りは LuaError（PX-4・決定 LH）
        GoalDefinition snapshot = GoalDefinition.fromLua(definition);
        List<String> problems = snapshot.validate();
        if (!problems.isEmpty()) throw new LuaError("mob.buildGoal: " + String.join("; ", problems));

        vm.executeInMainThreadSync(() -> {
            mob.grid.release();
            // シンプルな Goal (canUse + tick) を生成
            DynamicComponentGoal customGoal = new DynamicComponentGoal(mob, snapshot);
            if (snapshot.isTarget()) {
                mob.targetSelector.addGoal(priority, customGoal);
            } else {
                mob.goalSelector.addGoal(priority, customGoal);
            }
            return null;
        }, 0, false);
    }

    @LuaFunction(
            value = "設定されたAIゴールを全てクリアします。",
            en = "Clears all set AI goals.",
            args = {},
            rets = {}
    )
    public void clearGoals() {
        vm.executeInMainThreadSync(() -> {
            mob.goalSelector.getAvailableGoals().forEach(net.minecraft.world.entity.ai.goal.WrappedGoal::stop);
            mob.targetSelector.getAvailableGoals().forEach(net.minecraft.world.entity.ai.goal.WrappedGoal::stop);

            mob.goalSelector.removeAllGoals(g -> true);
            mob.targetSelector.removeAllGoals(g -> true);
            return null;
        }, 0, false);
    }

    @LuaFunction(
            value = "指定した座標へ移動します。",
            en = "Moves to the specified coordinates.",
            args = {"num:x", "num:y", "num:z"},
            rets = {}
    )
    public void moveTo(int x, int y, int z) {
        vm.executeInMainThreadSync(() -> {
            mob.grid.release();
            mob.targetPos = new BlockPos(x, y, z);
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
            mob.targetPos = null;
            mob.getNavigation().stop();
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
    public int refuel(int slot, LuaValue count) {
        int max = (count == null || count.isnil()) ? Integer.MAX_VALUE : count.checkint();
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
    public int transferTo(int fromSlot, int toSlot, LuaValue count) {
        int max = (count == null || count.isnil()) ? Integer.MAX_VALUE : count.checkint();
        return vm.executeInMainThreadSync(() -> {
            int size = mob.inventory.getContainerSize();
            return GridInventory.transfer(mob.inventory, GridMath.toSlotIndex(fromSlot, size), GridMath.toSlotIndex(toSlot, size), max);
        });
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