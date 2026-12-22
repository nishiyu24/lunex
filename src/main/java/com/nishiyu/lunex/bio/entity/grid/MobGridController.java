package com.nishiyu.lunex.bio.entity.grid;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridActionCost;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridInventory;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridMotion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * mechanical の BioMob のグリッドスナップ動作（旧タートル機能の移植先）。
 * <p>
 * <b>AI との調停規約</b>: グリッド命令（移動・旋回・採掘・設置・出し入れ）を受けるとモブは「グリッドロック」状態になり、
 * 現在のブロック中心へアンカーされる。ロック中は重力・ナビゲーション・AI ゴール（{@code MachineMove} を含む）が停止し、
 * {@link #release()}（個別プログラムの {@code mob.ReleaseGrid()} / {@code mob.MoveTo()} / {@code mob.SetAi()}、
 * または UI の Release ボタン）で通常 AI へ戻る。最後に使った API 系統が優先される。
 * プログラムの停止・再起動では進行中の動作のみ中断し（{@link #abortActions()}）、アンカーは維持する。
 * <p>
 * すべてのメソッドはサーバーのメインスレッドから呼ぶこと。非同期の完了は {@link CompletableFuture} で通知する。
 */
public class MobGridController {

    public static final int MOVE_TICKS = 6;
    public static final int TURN_TICKS = 6;
    /** 中断した動作の理由（止めた・解除した・保存から戻した）。 */
    public static final String ABORTED = "aborted";

    private final CustomBioMobEntity mob;

    private boolean locked = false;
    private Direction facing = Direction.SOUTH;
    private Vec3 anchor = Vec3.ZERO;
    private boolean previousNoGravity = false;

    private GridMotion motion;
    private Direction motionFacing;
    private DigTask dig;
    private TransferTask transfer;
    private CompletableFuture<Boolean> pending;
    private String lastFailure = "";

    public MobGridController(CustomBioMobEntity mob) {
        this.mob = mob;
    }

    // ==========================================
    // 状態
    // ==========================================

    public boolean isLocked() {
        return this.locked;
    }

    public boolean isBusy() {
        return this.motion != null || this.dig != null || this.transfer != null;
    }

    public Direction getFacing() {
        return this.locked ? this.facing : GridDirection.fromYaw(this.mob.getYRot());
    }

    public Vec3 getAnchor() {
        return this.anchor;
    }

    public String getLastFailure() {
        return this.lastFailure;
    }

    /** 足元セル（アンカー位置のブロック）。 */
    public BlockPos feetCell() {
        return BlockPos.containing(this.locked ? this.anchor : this.mob.position());
    }

    // ==========================================
    // ロック / 解除
    // ==========================================

    /** 現在位置のブロック中心へアンカーしてグリッドモードへ入る（既にロック中なら何もしない）。 */
    public void lock() {
        if (this.locked) return;
        this.previousNoGravity = this.mob.isNoGravity();
        this.facing = GridDirection.fromYaw(this.mob.getYRot());
        this.anchor = new Vec3(Mth.floor(this.mob.getX()) + 0.5, this.mob.getY(), Mth.floor(this.mob.getZ()) + 0.5);
        this.locked = true;

        // 木（目的地への移動・SCRIPT 段の木）との競合を断つ。木はロック中は動かず、解除後に根から始め直す
        this.mob.brain.blackboard().remove(com.nishiyu.lunex.bio.entity.bt.BehaviorTree.DESTINATION);
        this.mob.brain.halt();
        this.mob.getNavigation().stop();
        this.mob.setNoGravity(true);
        hold();
        this.mob.onGridStateChanged();
    }

    /** 進行中の移動・旋回・採掘・出し入れを中断し、待っているプログラムへ失敗を返す。ロック状態は維持する。 */
    public void abortActions() {
        cancelDig();
        if (this.motion != null) {
            this.motion = null;
            if (this.locked) hold(); // 移動元セルへ戻す
        }
        if (this.transfer != null) completeTransfer(0, ABORTED); // まだ動かしていない
        completePending(false, ABORTED);
    }

    /** 前のプログラムの失敗の理由を消す（個別プログラムの起動）。 */
    public void clearFailure() {
        this.lastFailure = "";
    }

    /** 保存の時点で終わっていなかった動作を、中断として扱う（個別プログラムの復元。{@code script/mob/MobHost}）。 */
    public void noteInterrupted() {
        this.lastFailure = ABORTED;
    }

    /** グリッドモードを解除して通常 AI へ戻す。進行中の動作は失敗として完了する。 */
    public void release() {
        abortActions();
        if (!this.locked) return;
        this.locked = false;
        this.mob.setNoGravity(this.previousNoGravity);
        this.mob.onGridStateChanged();
    }

    // ==========================================
    // 動作要求（メインスレッド）
    // ==========================================

    /** 指定ワールド方向へ 1 マス移動する。 */
    public CompletableFuture<Boolean> requestMove(Direction worldDir) {
        if (isBusy()) return failed("busy");
        lock();

        Vec3 target = this.anchor.add(worldDir.getStepX(), worldDir.getStepY(), worldDir.getStepZ());
        if (!canOccupy(target)) return failed("blocked");
        if (!this.mob.energy.consume(GridActionCost.MOVE.cost())) return failed("no_energy");

        float yaw = GridDirection.toYaw(this.facing);
        this.motion = new GridMotion(this.anchor, target, yaw, yaw, MOVE_TICKS);
        this.motionFacing = this.facing;
        return beginPending();
    }

    /** 90 度旋回する。 */
    public CompletableFuture<Boolean> requestTurn(boolean left) {
        if (isBusy()) return failed("busy");
        lock();
        if (!this.mob.energy.consume(GridActionCost.TURN.cost())) return failed("no_energy");

        Direction next = GridDirection.turn(this.facing, left);
        this.motion = new GridMotion(this.anchor, this.anchor, GridDirection.toYaw(this.facing), GridDirection.toYaw(next), TURN_TICKS);
        this.motionFacing = next;
        return beginPending();
    }

    /**
     * 指定方向のブロックを採掘し、ドロップを回収スロットへ格納する。
     * 水平方向はモブの身長分の縦 1 列（例: 高さ 1.8 なら 2 ブロック）、上は頭上 1 ブロック、下は足元 1 ブロック。
     *
     * @param toolSlot     ツールスロット（0 始まり、-1 で素手）
     * @param recoverySlot 回収スロット（0 始まり）
     */
    public CompletableFuture<Boolean> requestDig(int toolSlot, int recoverySlot, Direction dir) {
        if (isBusy()) return failed("busy");
        SimpleContainer inv = this.mob.inventory;
        if (toolSlot >= inv.getContainerSize() || toolSlot < -1 || recoverySlot < 0 || recoverySlot >= inv.getContainerSize()) {
            return failed("invalid_slot");
        }
        lock();

        Level level = this.mob.level();
        ItemStack tool = toolSlot >= 0 ? inv.getItem(toolSlot) : ItemStack.EMPTY;
        List<BlockPos> targets = new ArrayList<>();
        List<Integer> ticks = new ArrayList<>();
        for (BlockPos pos : digTargets(dir)) {
            int t = digTicksFor(level, pos, tool);
            if (t > 0) {
                targets.add(pos);
                ticks.add(t);
            }
        }
        if (targets.isEmpty()) return failed("nothing_to_dig");
        if (!this.mob.energy.consume(GridActionCost.DIG.cost())) return failed("no_energy");

        this.dig = new DigTask(targets, ticks, toolSlot, recoverySlot);
        return beginPending();
    }

    /**
     * 指定スロットのブロックを指定方向へ設置する（即時）。
     *
     * @param slot 0 始まりスロット
     */
    public boolean place(int slot, Direction dir) {
        if (isBusy()) return fail("busy");
        SimpleContainer inv = this.mob.inventory;
        if (slot < 0 || slot >= inv.getContainerSize()) return fail("invalid_slot");
        ItemStack stack = inv.getItem(slot);
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem)) return fail("not_a_block");
        if (!(this.mob.level() instanceof ServerLevel serverLevel)) return fail("client_side");
        lock();

        BlockPos target = placeTarget(dir);
        if (!serverLevel.getBlockState(target).canBeReplaced()) return fail("blocked");
        if (!this.mob.energy.consume(GridActionCost.PLACE.cost())) return fail("no_energy");

        FakePlayer player = this.mob.getFakePlayer();
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(target), dir.getOpposite(), target, false);
        InteractionResult result = stack.useOn(new UseOnContext(serverLevel, player, InteractionHand.MAIN_HAND, stack, hit));
        if (stack.isEmpty()) inv.setItem(slot, ItemStack.EMPTY);
        inv.setChanged();

        if (!result.consumesAction()) {
            this.mob.energy.add(GridActionCost.PLACE.cost()); // 設置できなかった場合は返却
            return fail("place_rejected");
        }
        this.lastFailure = "";
        return true;
    }

    /**
     * 隣の容器へアイテムを入れる（{@code push}）か、取り出す。次のモブの tick に 1 度で動かす（それまでに中断すれば何も動かない）ので、
     * 1 体が 1 tick に動かすのは 1 回だけ。エネルギーは使わない。
     *
     * @param slot  入れるときはモブの、取り出すときは容器のスロット（0 始まり）
     * @param count 最大の個数（0 なら何もせずに終わる）
     * @return 実際に動いた数
     */
    public CompletableFuture<Integer> requestTransfer(boolean push, int slot, Direction dir, int count) {
        if (isBusy()) return failedTransfer("busy");
        if (slot < 0 || push && slot >= this.mob.inventory.getContainerSize()) return failedTransfer("invalid_slot");
        lock();
        if (count <= 0) return failedTransfer("");
        this.lastFailure = "";
        this.transfer = new TransferTask(push, slot, dir, count, new CompletableFuture<>());
        return this.transfer.done();
    }

    /**
     * 指定スロットの燃料を燃やしてエネルギーへ変換する。
     *
     * @return 得たエネルギー量（燃料でない・満タンなら 0）
     */
    public int refuel(int slot, int maxItems) {
        SimpleContainer inv = this.mob.inventory;
        if (slot < 0 || slot >= inv.getContainerSize()) {
            this.lastFailure = "invalid_slot";
            return 0;
        }
        ItemStack stack = inv.getItem(slot);
        int burn = stack.isEmpty() ? 0 : stack.getBurnTime(RecipeType.SMELTING);
        int items = GridMath.fuelItemsToBurn(burn, stack.getCount(), maxItems, this.mob.energy.space());
        if (items <= 0) {
            this.lastFailure = burn <= 0 ? "not_fuel" : "energy_full";
            return 0;
        }

        ItemStack remainder = stack.getCraftingRemainingItem();
        stack.shrink(items);
        if (stack.isEmpty()) inv.setItem(slot, ItemStack.EMPTY);
        if (!remainder.isEmpty()) {
            ItemStack rest = GridInventory.insert(inv, slot, remainder.copyWithCount(items));
            if (!rest.isEmpty()) this.mob.spawnAtLocation(rest);
        }
        inv.setChanged();
        this.lastFailure = "";
        return this.mob.energy.add(GridMath.fuelEnergy(burn, items));
    }

    // ==========================================
    // tick
    // ==========================================

    /** サーバー tick ごとに呼ぶ。 */
    public void tick() {
        if (!this.locked || this.mob.level().isClientSide) return;

        if (this.motion != null) {
            this.motion.tick();
            this.mob.setPos(this.motion.position());
            applyYaw(this.motion.yaw());
            if (this.motion.isDone()) {
                this.anchor = this.motion.target();
                boolean turned = this.facing != this.motionFacing;
                this.facing = this.motionFacing;
                this.motion = null;
                hold();
                if (turned) this.mob.onGridStateChanged(); // 向きをクライアントへ同期
                completePending(true, "");
            }
        } else if (this.dig != null) {
            hold();
            tickDig();
        } else if (this.transfer != null) {
            hold();
            tickTransfer();
        } else {
            hold();
        }
        this.mob.setDeltaMovement(Vec3.ZERO);
        this.mob.fallDistance = 0;
    }

    private void tickDig() {
        DigTask task = this.dig;
        Level level = this.mob.level();
        BlockPos pos = task.current();
        task.elapsed++;

        int stage = (int) ((float) task.elapsed / task.currentTicks() * 10.0f);
        level.destroyBlockProgress(this.mob.getId(), pos, Math.min(stage, 9));
        if (task.elapsed % 4 == 1) this.mob.swing(InteractionHand.MAIN_HAND, true);

        if (task.elapsed >= task.currentTicks()) {
            level.destroyBlockProgress(this.mob.getId(), pos, -1);
            if (breakBlock(pos, task.toolSlot, task.recoverySlot)) task.brokeAny = true;
            task.advance();
            if (task.isFinished()) {
                this.dig = null;
                completePending(task.brokeAny, task.brokeAny ? "" : "dig_failed");
            }
        }
    }

    private void tickTransfer() {
        TransferTask t = this.transfer;
        IItemHandler container = GridView.container(this.mob, t.dir());
        if (container == null) {
            completeTransfer(0, "no_container");
            return;
        }
        GridTransfer.Result r = t.push()
                ? GridTransfer.push(this.mob.inventory, t.slot(), container, t.count())
                : GridTransfer.pull(container, t.slot(), this.mob.inventory, t.count());
        if (!r.spilled().isEmpty()) this.mob.spawnAtLocation(r.spilled());
        if (r.moved() > 0) this.mob.swing(InteractionHand.MAIN_HAND, true);
        completeTransfer(r.moved(), r.failure());
    }

    private boolean breakBlock(BlockPos pos, int toolSlot, int recoverySlot) {
        if (!(this.mob.level() instanceof ServerLevel level)) return false;
        BlockState state = level.getBlockState(pos);
        SimpleContainer inv = this.mob.inventory;
        ItemStack tool = toolSlot >= 0 && toolSlot < inv.getContainerSize() ? inv.getItem(toolSlot) : ItemStack.EMPTY;
        if (digTicksFor(level, pos, tool) <= 0) return false; // 採掘中に状態が変わった

        FakePlayer player = this.mob.getFakePlayer();
        if (player != null && CommonHooks.fireBlockBreak(level, GameType.SURVIVAL, player, pos, state).isCanceled()) {
            return false;
        }

        BlockEntity be = level.getBlockEntity(pos);
        List<ItemStack> drops = Block.getDrops(state, level, pos, be, this.mob, tool);
        if (!level.destroyBlock(pos, false, this.mob)) return false;

        if (!tool.isEmpty() && tool.isDamageableItem()) {
            tool.hurtAndBreak(1, level, this.mob, item -> {
            });
            if (tool.isEmpty()) inv.setItem(toolSlot, ItemStack.EMPTY);
        }
        for (ItemStack drop : drops) {
            ItemStack rest = GridInventory.insert(inv, recoverySlot, drop);
            if (!rest.isEmpty()) Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, rest);
        }
        inv.setChanged();
        return true;
    }

    private void cancelDig() {
        if (this.dig != null) {
            if (!this.dig.isFinished()) this.mob.level().destroyBlockProgress(this.mob.getId(), this.dig.current(), -1);
            this.dig = null;
        }
    }

    // ==========================================
    // 幾何
    // ==========================================

    /** 採掘対象セル。 */
    public List<BlockPos> digTargets(Direction dir) {
        BlockPos feet = feetCell();
        int h = GridMath.cellHeight(this.mob.getBbHeight());
        List<BlockPos> list = new ArrayList<>();
        if (dir == Direction.UP) {
            list.add(feet.above(h));
        } else if (dir == Direction.DOWN) {
            list.add(feet.below());
        } else {
            BlockPos base = feet.relative(dir);
            for (int k = 0; k < h; k++) list.add(base.above(k));
        }
        return list;
    }

    /** 設置対象セル（水平は足元の高さ、上は頭上、下は足元の真下）。 */
    public BlockPos placeTarget(Direction dir) {
        BlockPos feet = feetCell();
        if (dir == Direction.UP) return feet.above(GridMath.cellHeight(this.mob.getBbHeight()));
        if (dir == Direction.DOWN) return feet.below();
        return feet.relative(dir);
    }

    private boolean canOccupy(Vec3 target) {
        Level level = this.mob.level();
        BlockPos cell = BlockPos.containing(target);
        if (!level.isInWorldBounds(cell) || !level.hasChunkAt(cell)) return false;
        AABB box = this.mob.getBoundingBox().move(target.subtract(this.mob.position())).deflate(1.0E-4);
        return level.noCollision(this.mob, box);
    }

    private int digTicksFor(Level level, BlockPos pos, ItemStack tool) {
        BlockState state = level.getBlockState(pos);
        if (state.isAir() || !state.getFluidState().isEmpty() && state.canBeReplaced()) return -1;
        float hardness = state.getDestroySpeed(level, pos);
        boolean correct = !state.requiresCorrectToolForDrops() || (!tool.isEmpty() && tool.isCorrectToolForDrops(state));
        float speed = tool.isEmpty() ? 1.0f : tool.getDestroySpeed(state);
        return GridMath.digTicks(hardness, speed, correct, this.mob.traitManager.getMiningSpeedMultiplier());
    }

    private void hold() {
        if (this.mob.position().distanceToSqr(this.anchor) > 1.0E-8) this.mob.setPos(this.anchor);
        applyYaw(GridDirection.toYaw(this.facing));
    }

    private void applyYaw(float yaw) {
        this.mob.setYRot(yaw);
        this.mob.setYBodyRot(yaw);
        this.mob.setYHeadRot(yaw);
    }

    // ==========================================
    // 完了通知
    // ==========================================

    private CompletableFuture<Boolean> beginPending() {
        this.lastFailure = "";
        this.pending = new CompletableFuture<>();
        return this.pending;
    }

    private void completePending(boolean result, String failure) {
        CompletableFuture<Boolean> p = this.pending;
        this.pending = null;
        if (p == null) return; // 中断する動作がなければ、前の理由を残す
        if (!result && !failure.isEmpty()) this.lastFailure = failure;
        p.complete(result);
    }

    private void completeTransfer(int moved, String failure) {
        TransferTask t = this.transfer;
        this.transfer = null;
        this.lastFailure = failure;
        t.done().complete(moved);
    }

    private CompletableFuture<Integer> failedTransfer(String reason) {
        this.lastFailure = reason;
        return CompletableFuture.completedFuture(0);
    }

    private CompletableFuture<Boolean> failed(String reason) {
        this.lastFailure = reason;
        return CompletableFuture.completedFuture(false);
    }

    private boolean fail(String reason) {
        this.lastFailure = reason;
        return false;
    }

    // ==========================================
    // 永続化
    // ==========================================

    public void save(CompoundTag tag) {
        tag.putBoolean("GridLocked", this.locked);
        tag.putString("GridFailure", this.lastFailure);
        if (!this.locked) return;
        // 途中の移動・旋回は、中断（abortActions）と同じく始める前に戻す。待っていたプログラムには失敗が返るので、位置と向きもそれに合わせる
        tag.putDouble("GridAnchorX", this.anchor.x);
        tag.putDouble("GridAnchorY", this.anchor.y);
        tag.putDouble("GridAnchorZ", this.anchor.z);
        tag.putString("GridFacing", this.facing.getName());
        tag.putBoolean("GridPrevNoGravity", this.previousNoGravity);
    }

    public void load(CompoundTag tag) {
        this.motion = null;
        this.dig = null;
        this.transfer = null;
        this.lastFailure = tag.getString("GridFailure");
        this.locked = tag.getBoolean("GridLocked");
        if (this.locked) {
            this.anchor = new Vec3(tag.getDouble("GridAnchorX"), tag.getDouble("GridAnchorY"), tag.getDouble("GridAnchorZ"));
            Direction d = Direction.byName(tag.getString("GridFacing"));
            this.facing = d != null && d.getAxis().isHorizontal() ? d : Direction.SOUTH;
            this.previousNoGravity = tag.getBoolean("GridPrevNoGravity");
            this.mob.setNoGravity(true);
            this.mob.setPos(this.anchor);
        }
        this.mob.onGridStateChanged();
    }

    // ==========================================

    /** 次の tick に行う出し入れ。 */
    private record TransferTask(boolean push, int slot, Direction dir, int count, CompletableFuture<Integer> done) {
    }

    private static final class DigTask {
        final List<BlockPos> targets;
        final List<Integer> ticks;
        final int toolSlot;
        final int recoverySlot;
        int index = 0;
        int elapsed = 0;
        boolean brokeAny = false;

        DigTask(List<BlockPos> targets, List<Integer> ticks, int toolSlot, int recoverySlot) {
            this.targets = targets;
            this.ticks = ticks;
            this.toolSlot = toolSlot;
            this.recoverySlot = recoverySlot;
        }

        BlockPos current() {
            return this.targets.get(this.index);
        }

        int currentTicks() {
            return this.ticks.get(this.index);
        }

        void advance() {
            this.index++;
            this.elapsed = 0;
        }

        boolean isFinished() {
            return this.index >= this.targets.size();
        }
    }

    /**
     * Files タブの「Grid Sample」から生成するサンプルプログラム（旧タートル IDE のスニペットを統合）。
     */
    public static final class MobGridTemplates {

        public static final String SAMPLE_FILE_NAME = "grid_miner.cs";

        /** グリッド移動・採掘の見本（Lunex Script。PL-6b。試験で台帳の宣言に対して診断 0 件・正規形を確かめる）。 */
        public static final String SAMPLE_PROGRAM = """
                // grid_miner.cs: グリッド移動・採掘の見本
                // スロットは 1 から。1 番にツルハシ、2 番を回収先、3 番に燃料を入れておく。
                public class GridMiner : MobScript {
                    const int TOOL = 1;
                    const int LOOT = 2;
                    const int FUEL = 3;
                    const int LENGTH = 8;

                    public override async Task Main(Mob mob) {
                        if (mob.GetEnergy() < 2000) {
                            mob.Refuel(FUEL, 4);
                        }
                        Console.WriteLine("energy: " + mob.GetEnergy());
                        for (int i = 1; i <= LENGTH; i++) {
                            await mob.Dig(TOOL, LOOT, Direction.Front);
                            if (!await mob.Forward()) {
                                Console.WriteLine("blocked at step " + i + ": " + mob.GetLastGridError());
                                break;
                            }
                        }
                        await mob.TurnRight();
                        await mob.TurnRight();
                        for (int i = 1; i <= LENGTH; i++) {
                            await mob.Forward();
                        }
                        mob.ReleaseGrid();
                    }
                }
                """;

        public static final String ORE_SAMPLE_FILE_NAME = "ore_miner.cs";

        /** 隣のブロックを調べて鉱石だけを掘り、いっぱいになったらチェストにしまって続ける見本（PH-1）。 */
        public static final String ORE_SAMPLE_PROGRAM = """
                // ore_miner.cs: 通路を進みながら鉱石だけを掘り、いっぱいになったらチェストにしまって続ける見本
                // モブを通路の入口に置き、通路と反対側の隣（足元の高さ）にチェストを置く。向きは自分で合わせる。
                // 1 番にツルハシ、2 番に燃料を入れておく。掘ったものは 3 番から先に入る。
                public class OreMiner : MobScript {
                    const int TOOL = 1;
                    const int FUEL = 2;
                    const int LOOT = 3;
                    const int LENGTH = 32;

                    int steps = 0;

                    public override async Task Main(Mob mob) {
                        AddFuel(mob);
                        for (int i = 0; i < 8 && mob.GetContainerSize(Direction.Back) == 0; i++) {
                            await mob.TurnRight();
                        }
                        if (mob.GetContainerSize(Direction.Back) == 0) {
                            Console.WriteLine("put a chest next to the mob: " + mob.GetLastGridError());
                            return;
                        }
                        bool stored = await MineAround(mob);
                        while (stored && steps < LENGTH && await Step(mob, true)) {
                            steps++;
                            stored = await MineAround(mob);
                        }
                        if (stored) {
                            await Store(mob);
                        }
                        Console.WriteLine("finished: " + mob.GetLastGridError());
                    }

                    // まわりの鉱石を掘る。水平は身長分の縦 1 列をまとめて掘る。しまえなくなったら false
                    async Task<bool> MineAround(Mob mob) {
                        Direction[] sides = [Direction.Front, Direction.Left, Direction.Right, Direction.Up, Direction.Down];
                        foreach (Direction side in sides) {
                            while (HasOre(mob, side)) {
                                if (EmptySlots(mob) < 2 && !await Store(mob)) {
                                    return false;
                                }
                                if (!await mob.Dig(TOOL, LOOT, side) && mob.GetLastGridError() != "aborted") {
                                    break; // このツールでは掘れない
                                }
                            }
                        }
                        return true;
                    }

                    // 身長より上は空気として返るので、モブの大きさを気にせず調べられる
                    bool HasOre(Mob mob, Direction side) {
                        for (int height = 0; height < 4; height++) {
                            if (mob.IsBlock(side, "#c:ores", height)) {
                                return true;
                            }
                        }
                        return false;
                    }

                    int EmptySlots(Mob mob) {
                        int empty = 0;
                        for (int slot = LOOT; slot <= mob.GetInventorySize(); slot++) {
                            if (mob.GetItemCount(slot) == 0) {
                                empty++;
                            }
                        }
                        return empty;
                    }

                    // 入口へ戻ってチェストにしまい、元の場所へ進む。チェストがいっぱいか、戻れなければ false
                    async Task<bool> Store(Mob mob) {
                        for (int i = 0; i < steps; i++) {
                            if (!await Step(mob, false)) {
                                return false;
                            }
                        }
                        for (int slot = LOOT; slot <= mob.GetInventorySize(); slot++) {
                            while (mob.GetItemCount(slot) > 0) {
                                if (await mob.PushItem(Direction.Back, slot, 64) == 0 && mob.GetLastGridError() != "aborted") {
                                    return false;
                                }
                            }
                        }
                        for (int i = 0; i < steps; i++) {
                            if (!await Step(mob, true)) {
                                return false;
                            }
                        }
                        return true;
                    }

                    void AddFuel(Mob mob) {
                        if (mob.GetEnergy() < 1000) {
                            mob.Refuel(FUEL, 1);
                        }
                    }

                    // 1 マス動く。ワールドを読み込み直して中断した動作は、やり直す
                    async Task<bool> Step(Mob mob, bool forward) {
                        while (true) {
                            AddFuel(mob);
                            bool moved = forward ? await mob.Forward() : await mob.Back();
                            if (moved) {
                                return true;
                            }
                            if (mob.GetLastGridError() != "aborted") {
                                return false;
                            }
                        }
                    }
                }
                """;

        /** Files タブの「Grid Sample」が作るファイル（名前 → 内容）。 */
        public static final java.util.Map<String, String> SAMPLES = java.util.Map.of(
                SAMPLE_FILE_NAME, SAMPLE_PROGRAM, ORE_SAMPLE_FILE_NAME, ORE_SAMPLE_PROGRAM);

        private MobGridTemplates() {
        }
    }
}
