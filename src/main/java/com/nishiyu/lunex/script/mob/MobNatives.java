package com.nishiyu.lunex.script.mob;

import com.google.gson.JsonParser;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.BehaviorTree;
import com.nishiyu.lunex.bio.entity.grid.GridMath;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridInventory;
import com.nishiyu.lunex.script.ScriptDirections;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import com.nishiyu.lunex.script.ai.EntityRef;
import com.nishiyu.lunex.script.lang.run.HostOp;
import com.nishiyu.lunex.script.lang.run.NativeCall;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.Values;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * モブの個別プログラムのホストの関数（PL-6b。台帳 {@link ScriptLedger} のモブの項目に結び付ける）。Lua の {@code MobEntityAPI}・
 * {@code EntitySystemAPI} と同じ処理を、スクリプトの所有スレッド（サーバーの主スレッド）でその場で行う。
 *
 * <ul>
 *   <li>グリッドの動作（{@code forward}・{@code back}・{@code up}・{@code down}・{@code turnLeft}・{@code turnRight}・{@code dig}・{@code place}）は
 *       外部の処理（{@link HostOp}）として始め、{@code Task<bool>} を返す。動作はモブの tick で進み、終わると次のスクリプトの tick に結果が届く。
 *       {@code place} は即時に終わるが、形をそろえて同じく {@code Task<bool>}</li>
 *   <li>スロット番号は 1 から（Lua と同じ）。範囲外は失敗の値（0・{@code false}・{@code null}）。個数が負なら位置付きの誤り</li>
 *   <li>関数はホストのモブに対して働く（受け手の {@code mob} はこのモブだけ）</li>
 * </ul>
 */
final class MobNatives implements ScriptLedger.Binder {

    private final Map<String, Natives.Function> functions = new HashMap<>();

    MobNatives() {
        system();
        entities();
        movement();
        grid();
        inventory();
        ai();
    }

    @Override
    public Natives.Function bind(String key) {
        Natives.Function d = ScriptDirections.bind(key);
        if (d != null) return d;
        return functions.get(key);
    }

    /** 実装した名前（試験で、台帳のモブの項目と過不足がないことを確かめる）。 */
    Set<String> keys() {
        Set<String> out = new TreeSet<>(functions.keySet());
        for (String n : ScriptDirections.NAMES) out.add(ScriptDirections.TYPE + "." + n);
        return out;
    }

    private void fn(String key, Natives.Function f) {
        if (functions.put(key, f) != null) throw new IllegalStateException("duplicate " + key);
    }

    // ==========================================
    // 共通
    // ==========================================

    static MobHost host(NativeCall c) {
        if (c.instance().host() instanceof MobHost h) return h;
        throw new ScriptError(RuntimeCode.HOST_ERROR, c.name(), "モブの外では使えません");
    }

    static CustomBioMobEntity mob(NativeCall c) {
        return host(c).mob();
    }

    private static ScriptError hostError(NativeCall c, String message) {
        return new ScriptError(RuntimeCode.HOST_ERROR, c.name(), message);
    }

    /** 1 から数えるスロットを 0 からの番号にする（範囲外は -1）。 */
    private static int slot(NativeCall c, int i) {
        return GridMath.toSlotIndex(c.intArg(i), mob(c).inventory.getContainerSize());
    }

    private static int count(NativeCall c, int i) {
        if (!c.has(i) || c.arg(i) == null) return Integer.MAX_VALUE;
        int n = c.intArg(i);
        if (n < 0) throw hostError(c, "count は 0 以上（" + n + "）");
        return n;
    }

    // ==========================================
    // system
    // ==========================================

    private void system() {
        fn("system.chat", c -> {
            CustomBioMobEntity mob = mob(c);
            String message = c.stringArg(0);
            if (mob.level() instanceof ServerLevel sl) {
                Lunex.LOGGER.info("[BioMob Chat] {}", message);
                sl.getServer().getPlayerList().broadcastSystemMessage(
                        Component.literal("§e[" + mob.getDisplayName().getString() + "] §f" + message), false);
            }
            return null;
        });
        fn("system.getTime", c -> (double) System.currentTimeMillis());
        fn("system.isJson", c -> {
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

    // ==========================================
    // エンティティ・イベント
    // ==========================================

    private void entities() {
        fn("Mob.on", c -> {
            c.subscribe(c.stringArg(0), c.arg(1));
            return null;
        });
        fn("Entity.type", c -> {
            Entity e = host(c).live((EntityRef) c.receiver());
            return e == null || e.isRemoved() ? "" : BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
        });
        fn("Entity.health", c -> {
            Entity e = host(c).live((EntityRef) c.receiver());
            return e instanceof LivingEntity le && !e.isRemoved() ? (double) le.getHealth() : 0.0;
        });
    }

    // ==========================================
    // 目的地への移動（mechanical の木）
    // ==========================================

    private void movement() {
        fn("Mob.moveTo", c -> {
            CustomBioMobEntity mob = mob(c);
            mob.grid.release(); // 木で動くので、グリッドモードを抜ける
            mob.brain.blackboard().set(BehaviorTree.DESTINATION, new BlockPos(c.intArg(0), c.intArg(1), c.intArg(2)));
            mob.brain.command("moveTo");
            return null;
        });
        fn("Mob.stop", c -> {
            CustomBioMobEntity mob = mob(c);
            mob.brain.blackboard().remove(BehaviorTree.DESTINATION);
            mob.getNavigation().stop();
            mob.brain.command("stop");
            return null;
        });
        fn("Mob.isMechanical", c -> mob(c).isMechanical() && !mob(c).isRemoved());
        fn("Mob.getRunningPath", c -> mob(c).brain.runningPath());
    }

    // ==========================================
    // グリッドの動作
    // ==========================================

    /** グリッドの動作を始め、終わったら結果が届く {@code Task<bool>} を返す。 */
    private static Object await(NativeCall c, Function<CustomBioMobEntity, CompletableFuture<Boolean>> starter) {
        CustomBioMobEntity mob = mob(c);
        HostOp op = c.beginHostOp(MobHost.GRID_OP, c.name());
        CompletableFuture<Boolean> f = mob.isRemoved() ? CompletableFuture.completedFuture(false) : starter.apply(mob);
        // 完了はモブの tick（主スレッド）。止めた・復元した後の完了は、世代が違うので捨てられる
        f.whenComplete((v, ex) -> op.complete(ex == null && Boolean.TRUE.equals(v)));
        return op.task();
    }

    private static Object done(NativeCall c, boolean value) {
        HostOp op = c.beginHostOp(MobHost.GRID_OP, c.name());
        op.complete(value);
        return op.task();
    }

    /** {@code Direction} の値をワールドの方向にする（相対方向はグリッドの向きから）。 */
    private static Direction direction(NativeCall c, int i, CustomBioMobEntity mob) {
        if (!(c.arg(i) instanceof ScriptDirections.Value v)) throw new ScriptError(RuntimeCode.NULL_REFERENCE, c.name() + " の direction");
        return GridDirection.resolve(mob.grid.getFacing(), v.name().toLowerCase(Locale.ROOT));
    }

    private void grid() {
        fn("Mob.forward", c -> await(c, m -> m.grid.requestMove(m.grid.getFacing())));
        fn("Mob.back", c -> await(c, m -> m.grid.requestMove(m.grid.getFacing().getOpposite())));
        fn("Mob.up", c -> await(c, m -> m.grid.requestMove(Direction.UP)));
        fn("Mob.down", c -> await(c, m -> m.grid.requestMove(Direction.DOWN)));
        fn("Mob.turnLeft", c -> await(c, m -> m.grid.requestTurn(true)));
        fn("Mob.turnRight", c -> await(c, m -> m.grid.requestTurn(false)));
        fn("Mob.dig", c -> {
            CustomBioMobEntity mob = mob(c);
            Direction dir = direction(c, 2, mob);
            int toolSlot = c.intArg(0);
            int tool = toolSlot == 0 ? -1 : slot(c, 0);
            int recovery = slot(c, 1);
            if ((toolSlot != 0 && tool < 0) || recovery < 0) return done(c, false);
            return await(c, m -> m.grid.requestDig(tool, recovery, dir));
        });
        fn("Mob.place", c -> {
            CustomBioMobEntity mob = mob(c);
            Direction dir = direction(c, 1, mob);
            int index = slot(c, 0);
            return done(c, index >= 0 && !mob.isRemoved() && mob.grid.place(index, dir));
        });
        fn("Mob.getFacing", c -> ScriptDirections.of(mob(c).grid.getFacing()));
        fn("Mob.isGridLocked", c -> mob(c).isGridLocked());
        fn("Mob.releaseGrid", c -> {
            mob(c).grid.release();
            return null;
        });
        fn("Mob.getLastGridError", c -> mob(c).grid.getLastFailure());
        fn("Mob.getEnergy", c -> mob(c).energy.getEnergyStored());
        fn("Mob.getMaxEnergy", c -> mob(c).energy.getMaxEnergyStored());
        fn("Mob.refuel", c -> {
            int max = count(c, 1);
            int index = slot(c, 0);
            return index < 0 ? 0 : mob(c).grid.refuel(index, max);
        });
    }

    // ==========================================
    // インベントリ
    // ==========================================

    private void inventory() {
        fn("Mob.getInventorySize", c -> mob(c).inventory.getContainerSize());
        fn("Mob.getItemCount", c -> {
            int index = slot(c, 0);
            return index < 0 ? 0 : mob(c).inventory.getItem(index).getCount();
        });
        fn("Mob.getItemDetail", c -> {
            int index = slot(c, 0);
            if (index < 0) return null;
            ItemStack stack = mob(c).inventory.getItem(index);
            if (stack.isEmpty()) return null;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            item.put("count", stack.getCount());
            return Values.fromJava(item);
        });
        fn("Mob.transferTo", c -> {
            int max = count(c, 2);
            int size = mob(c).inventory.getContainerSize();
            return GridInventory.transfer(mob(c).inventory, GridMath.toSlotIndex(c.intArg(0), size), GridMath.toSlotIndex(c.intArg(1), size), max);
        });
    }

    // ==========================================
    // 共有 AI
    // ==========================================

    private void ai() {
        fn("Mob.setAi", c -> {
            String id = c.stringArg(0).trim();
            if (ResourceLocation.tryParse(id) == null || AiDefinitions.get(id) == null) {
                String problem = AiDefinitions.problem(id);
                throw hostError(c, "AI " + id + " がありません" + (problem == null ? "" : "（" + problem + "）"));
            }
            CustomBioMobEntity mob = mob(c);
            mob.grid.release(); // AI の木で動くので、グリッドモードを抜ける
            mob.ai.assign(id);
            return null;
        });
        fn("Mob.clearAi", c -> {
            mob(c).ai.clear();
            return null;
        });
        fn("Mob.command", c -> {
            mob(c).ai.command(c.stringArg(0));
            return null;
        });
    }
}
