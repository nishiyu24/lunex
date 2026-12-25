package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.common.block.AdvancedMachineBlockEntity;
import com.nishiyu.lunex.common.block.CompressedMachineBlock;
import com.nishiyu.lunex.common.util.ItemMoves;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntConsumer;

/**
 * 圧縮マシンの稼働（C6）。中の機械は動かさず、工程の数字だけで進める。
 *
 * <p>1 回分の材料は、区間の個数を回数で割った端数になる。端数は「先に払った残り」（{@link #paid}）と「まだ 1 個に届かない分」
 * （{@link #owed}）として、{@code 1/cycles} 個の単位の整数で持つ。材料はいつも先に 1 個払うので、割り切れなくても得にならない。
 *
 * <p>止める・回数を決める・ためる量を決める・面を選ぶ・自動で出し入れする、という細かい設定も、ここが持つ。どれも、工程の速さと
 * 材料の割合は変えない。変えられるのは {@link AdvancedMachineBlockEntity} だけで、ふつうの圧縮マシンは、初めの設定のまま動く。
 */
public final class ProcessEngine {

    /** 1 度にまとめて進める長さの目安（tick）。速い機械でも、これより細かくは動かない。 */
    private static final int BATCH = 20;
    /** 自動の出し入れの間隔（tick）。 */
    private static final int MOVE_EVERY = 10;

    /** レッドストーンの信号の使い方。 */
    public enum Redstone { STOP, NEED, IGNORE }

    /** 今の様子。動いていなければ、その理由。 */
    public enum State {
        RUNNING(CompressText.RUNNING), NO_MATERIAL(CompressText.NO_MATERIAL), FULL(CompressText.FULL), STOPPED(CompressText.STOPPED), REDSTONE(CompressText.REDSTONE);

        final CompressText text;

        State(CompressText text) {
            this.text = text;
        }
    }

    private final BlockEntity be;

    private @Nullable UUID id;
    private @Nullable MachineProcess process;
    /** 知らない物が入っていて読めない工程。何も変えずに持ち続け、MOD が戻れば、また動く。 */
    private @Nullable CompoundTag unreadable;
    /** 見た目のデータの番号（{@link LookStore}）。 */
    private String look = "";
    private long[] stock = {}, paid = {}, ready = {}, owed = {};
    private long running, startedAt, doneAt, rest;
    private boolean idle;
    /** 枠を出した SimpleMachine のあった側（枠での面）。置いたときに、人の方を向く。 */
    private Direction front = Direction.NORTH;
    private boolean taken;
    private IntConsumer onFinish = n -> {
    };

    // ---- 設定
    private boolean on = true;
    /** あと何回動いたら止めるか。負なら、止めない。 */
    private long left = -1;
    private Redstone redstone = Redstone.STOP;
    /** 出力を、これだけたまったら作るのを止める量。負なら、入るだけ。 */
    private long[] limits = {};
    /** 口を開ける面（枠での向き）。初めは、試運転でポートのあった面。 */
    private List<Set<Direction>> inFaces = List.of(), outFaces = List.of();
    /** 開けた面の隣から取ってくるか・隣へ送るか。初めは、電力の出力だけ（ふつうの発電機と同じ）。 */
    private boolean[] pulls = {}, pushes = {};

    // ---- 動かしてからの合計
    private long runs;
    private long[] used = {}, made = {};

    public ProcessEngine(BlockEntity be) {
        this.be = be;
    }

    /** まとめて進めた分が終わるたびに、その回数を渡す。 */
    public void onFinish(IntConsumer action) {
        onFinish = action;
    }

    /** 壊した人に、もう渡したか（{@link CompressedMachineBlock#playerWillDestroy}）。渡した後は、落とさない。 */
    public boolean isTaken() {
        return taken;
    }

    public void setTaken() {
        taken = true;
    }

    private @Nullable Level level() {
        return be.getLevel();
    }

    public void init(UUID id, MachineProcess process, String look, Direction front) {
        this.id = id;
        this.front = front;
        this.look = look;
        setProcess(process);
        changed();
    }

    private void setProcess(MachineProcess p) {
        process = p;
        be.invalidateCapabilities(); // 口は、工程が決まってから現れる
        stock = new long[p.needs().size()];
        paid = new long[p.needs().size()];
        ready = new long[p.gives().size()];
        owed = new long[p.gives().size()];
        used = new long[p.needs().size()];
        made = new long[p.gives().size()];
        limits = new long[p.gives().size()];
        Arrays.fill(limits, -1);
        inFaces = faces(p.needs());
        outFaces = faces(p.gives());
        pulls = new boolean[p.needs().size()];
        pushes = new boolean[p.gives().size()];
        for (int i = 0; i < pushes.length; i++) pushes[i] = p.gives().get(i).key().kind() == FlowKey.Kind.POWER;
    }

    private static List<Set<Direction>> faces(List<MachineProcess.Entry> entries) {
        return entries.stream().map(e -> (Set<Direction>) (e.faces().isEmpty() ? EnumSet.noneOf(Direction.class) : EnumSet.copyOf(e.faces()))).toList();
    }

    public @Nullable UUID id() {
        return id;
    }

    public @Nullable MachineProcess process() {
        return process;
    }

    /** 工程に、知らない物（MOD を抜いたとき）が入っているか。 */
    public boolean isUnreadable() {
        return unreadable != null;
    }

    /** 見た目のデータの番号（{@link LookStore}）。まだ届いていなければ、空。 */
    public String look() {
        return look;
    }

    /** 今の、正面の向き。 */
    public Direction front() {
        return CompressedMachineBlock.world(be.getBlockState(), front);
    }

    // ==========================================
    // 稼働
    // ==========================================

    /** 隣が変わった。止まっていたら、調べ直す。 */
    public void wake() {
        idle = false;
    }

    private void changed() {
        idle = false;
        be.setChanged();
    }

    public void serverTick() {
        Level level = level();
        if (process == null || level == null) return;
        long now = level.getGameTime();
        move(level, now);
        if (idle) return;
        if (running > 0) {
            if (now < doneAt) return;
            finish();
        }
        begin(now);
    }

    long capacity(MachineProcess.Entry e) {
        return Math.max(switch (e.key().kind()) {
            case ITEM -> e.key().maxStack() * 4L;
            case FLUID -> 8 * FluidType.BUCKET_VOLUME;
            case POWER -> 10_000;
        }, perBatch(e) * 4);
    }

    private long perBatch(MachineProcess.Entry e) {
        return Math.ceilDiv(batch() * e.count(), process.cycles());
    }

    private long batch() {
        return Math.max(1, BATCH * process.cycles() / process.ticks());
    }

    /** 今ある材料で、何回分を始められるか。 */
    private long byStock(long n) {
        for (int i = 0; i < stock.length; i++) n = Math.min(n, (stock[i] * process.cycles() + paid[i]) / process.needs().get(i).count());
        return n;
    }

    /** 出力の空きに、何回分が入るか。 */
    private long bySpace(long n) {
        for (int i = 0; i < ready.length; i++) {
            MachineProcess.Entry e = process.gives().get(i);
            n = Math.min(n, fits(i, capacity(e)));
            // 1 回でたくさんできる物は、決めた量を少し超える。超えないようにすると、いつまでも始められないことがある
            if (limits[i] >= 0) n = Math.min(n, ready[i] >= limits[i] ? 0 : Math.max(1, fits(i, limits[i])));
        }
        return n;
    }

    private long fits(int i, long most) {
        return ((most - ready[i] + 1) * process.cycles() - 1 - owed[i]) / process.gives().get(i).count();
    }

    private boolean signalStops() {
        return level() != null && redstone != Redstone.IGNORE && level().hasNeighborSignal(be.getBlockPos()) == (redstone == Redstone.STOP);
    }

    public State state() {
        if (running > 0) return State.RUNNING;
        if (!on) return State.STOPPED;
        if (signalStops()) return State.REDSTONE;
        if (process == null || byStock(1) <= 0) return State.NO_MATERIAL;
        return bySpace(1) <= 0 ? State.FULL : State.RUNNING;
    }

    private void begin(long now) {
        long n = !on || signalStops() ? 0 : bySpace(byStock(left < 0 ? batch() : Math.min(batch(), left))), unit = process.cycles();
        if (n <= 0) {
            idle = true; // 材料か空きか信号が変わるまで、何も調べない
            return;
        }
        for (int i = 0; i < stock.length; i++) {
            long cost = n * process.needs().get(i).count() - paid[i];
            long take = cost <= 0 ? 0 : Math.ceilDiv(cost, unit);
            stock[i] -= take;
            used[i] += take;
            paid[i] = take * unit - cost;
        }
        running = n;
        long time = n * process.ticks() + rest;
        startedAt = now;
        doneAt = now + Math.max(1, time / unit);
        rest = time / unit >= 1 ? time % unit : 0;
        be.setChanged();
    }

    private void finish() {
        for (int i = 0; i < ready.length; i++) {
            long got = owed[i] + running * process.gives().get(i).count();
            ready[i] += got / process.cycles();
            made[i] += got / process.cycles();
            owed[i] = got % process.cycles();
        }
        int done = (int) running;
        runs += running;
        running = 0;
        if (left > 0) left = Math.max(0, left - done);
        if (left == 0) { // 決めた回数が終わった
            on = false;
            left = -1;
        }
        be.setChanged();
        onFinish.accept(done);
    }

    // ==========================================
    // 細かい操作。口の番号は、0 以上が材料、負が出力（~番号）
    // ==========================================

    public boolean isOn() {
        return on;
    }

    /** 続けて動かす・止める。始めている 1 回分は、終わるまで進む。 */
    public void setOn(boolean on) {
        this.on = on;
        left = -1;
        changed();
    }

    /** {@code n} 回だけ動かして止める。今進めている分も数える。 */
    public void run(long n) {
        on = n > 0;
        left = n > 0 ? n : -1;
        changed();
    }

    /** あと何回動くか。負なら、止めない。 */
    public long left() {
        return left;
    }

    public Redstone redstone() {
        return redstone;
    }

    public void setRedstone(Redstone r) {
        redstone = r;
        changed();
    }

    /** 口の番号。材料が先。 */
    public List<Integer> slots() {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < stock.length; i++) out.add(i);
        for (int i = 0; i < ready.length; i++) out.add(~i);
        return out;
    }

    public boolean has(int slot) {
        return slot >= 0 ? slot < stock.length : ~slot < ready.length;
    }

    /** 出力をためる量。負なら、入るだけ。 */
    public long limit(int slot) {
        return slot >= 0 ? -1 : limits[~slot];
    }

    public void setLimit(int slot, long n) {
        if (slot >= 0) return;
        limits[~slot] = n < 0 ? -1 : Math.min(n, capacity(entry(slot)));
        changed();
    }

    private Set<Direction> open(int slot) {
        return slot >= 0 ? inFaces.get(slot) : outFaces.get(~slot);
    }

    /** ワールドでの面 {@code side} に、口を開けているか。 */
    public boolean face(int slot, Direction side) {
        return open(slot).contains(CompressedMachineBlock.local(be.getBlockState(), side));
    }

    public void setFace(int slot, Direction side, boolean open) {
        Direction face = CompressedMachineBlock.local(be.getBlockState(), side);
        if (!(open ? open(slot).add(face) : open(slot).remove(face))) return;
        changed();
        be.invalidateCapabilities();
        if (level() != null) CompressedMachineBlock.connect(level(), be.getBlockPos());
    }

    /** 開けた面の隣と、自動で出し入れするか。 */
    public boolean auto(int slot) {
        return slot >= 0 ? pulls[slot] : pushes[~slot];
    }

    public void setAuto(int slot, boolean auto) {
        if (slot >= 0) pulls[slot] = auto;
        else pushes[~slot] = auto;
        changed();
    }

    public long runs() {
        return runs;
    }

    /** 動かしてから使った（作った）量。 */
    public long total(int slot) {
        return slot >= 0 ? used[slot] : made[~slot];
    }

    /** 今まとめて進めている分の、進み具合（0〜1）。 */
    float progress() {
        return running <= 0 || level() == null ? 0 : Math.clamp((level().getGameTime() - startedAt) / (float) Math.max(1, doneAt - startedAt), 0, 1);
    }

    // ---- 自動の出し入れ

    private void move(Level level, long now) {
        boolean turn = now % MOVE_EVERY == 0;
        for (int slot = -ready.length; slot < stock.length; slot++) {
            boolean power = entry(slot).key().kind() == FlowKey.Kind.POWER;
            if (!auto(slot) || !turn && !power || slot < 0 && ready[~slot] <= 0) continue;
            for (Direction d : Direction.values()) if (face(slot, d)) move(level, slot, be.getBlockPos().relative(d), d.getOpposite());
        }
    }

    private void move(Level level, int slot, BlockPos pos, Direction side) {
        switch (entry(slot).key().kind()) {
            case ITEM -> {
                IItemHandler there = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, side), here = new Items(List.of(slot));
                if (there == null) return;
                if (slot < 0) {
                    while (ItemMoves.move(here, 0, 64, there, ItemMoves.ANY, s -> ItemMoves.drop(level, pos, s)) > 0) if (ready[~slot] <= 0) return;
                    return;
                }
                for (int i = 0; i < there.getSlots(); i++)
                    if (entry(slot).key().matches(there.getStackInSlot(i))) ItemMoves.move(there, i, 64, here, 0, s -> ItemMoves.drop(level, pos, s));
            }
            case FLUID -> {
                IFluidHandler there = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, side), here = new Tanks(List.of(slot));
                FluidStack most = entry(slot).key().fluid((int) Math.min(Integer.MAX_VALUE, slot < 0 ? ready[~slot] : capacity(entry(slot)) - stock[slot]));
                if (there != null && !most.isEmpty()) FluidUtil.tryFluidTransfer(slot < 0 ? there : here, slot < 0 ? here : there, most, true);
            }
            case POWER -> {
                IEnergyStorage there = level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, side);
                if (there == null) return;
                if (slot < 0 && there.canReceive()) take(~slot, there.receiveEnergy((int) Math.min(ready[~slot], Integer.MAX_VALUE), false), false);
                if (slot >= 0 && there.canExtract()) add(slot, there.extractEnergy((int) Math.min(capacity(entry(slot)) - stock[slot], Integer.MAX_VALUE), false), false);
            }
        }
    }

    // ==========================================
    // 出し入れ
    // ==========================================

    public boolean wants(ItemStack s) {
        return process != null && process.needs().stream().anyMatch(e -> e.key().matches(s));
    }

    /** 材料を足す。 @return 入った量 */
    private long add(int i, long n, boolean simulate) {
        n = Math.clamp(capacity(process.needs().get(i)) - stock[i], 0, n);
        if (n > 0 && !simulate) {
            stock[i] += n;
            changed();
        }
        return n;
    }

    /** できた物を取る。 @return 取れた量 */
    private long take(int i, long n, boolean simulate) {
        n = Math.clamp(ready[i], 0, n);
        if (n > 0 && !simulate) {
            ready[i] -= n;
            changed();
        }
        return n;
    }

    private ItemStack insert(int i, ItemStack s, boolean simulate) {
        return process.needs().get(i).key().matches(s) ? s.copyWithCount(s.getCount() - (int) add(i, s.getCount(), simulate)) : s;
    }

    private ItemStack extract(int i, int amount, boolean simulate) {
        FlowKey key = process.gives().get(i).key();
        return key.isItem() && amount > 0 ? key.stack((int) take(i, Math.min(amount, key.maxStack()), simulate)) : ItemStack.EMPTY;
    }

    /** 人の手で入れる。入らなかった分を返す。 */
    public ItemStack fill(ItemStack s) {
        for (int i = 0; i < stock.length && !s.isEmpty(); i++) s = insert(i, s, false);
        return s;
    }

    public List<ItemStack> takeOutputs() {
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < ready.length; i++) for (ItemStack s = extract(i, 64, false); !s.isEmpty(); s = extract(i, 64, false)) out.add(s);
        return out;
    }

    /** 入れ物の中身をすべて取り出す。始めている 1 回分は、材料に戻す。 @param lost 手に持てない物（液体と電力）を、捨てた量として書く */
    List<ItemStack> takeAll(List<Component> lost) {
        List<ItemStack> out = takeOutputs();
        for (int i = 0; i < ready.length; i++) if (!process.gives().get(i).key().isItem() && ready[i] > 0) lost.add(process.gives().get(i).key().text(take(i, Long.MAX_VALUE, false)));
        for (int i = 0; i < stock.length; i++) {
            MachineProcess.Entry e = process.needs().get(i);
            stock[i] += (paid[i] + running * e.count()) / process.cycles();
            paid[i] = 0;
            if (!e.key().isItem() && stock[i] > 0) {
                lost.add(e.key().text(stock[i]));
                stock[i] = 0;
            }
            for (; stock[i] > 0; stock[i] -= Math.min(stock[i], e.key().maxStack())) out.add(e.key().stack((int) Math.min(stock[i], e.key().maxStack())));
        }
        running = 0;
        changed();
        return out;
    }

    // ---- 開けた面だけに、通った物だけを見せる

    /** 面 {@code side} の口の番号。0 以上は材料、負は出力（~番号）。{@code side} が {@code null} なら、すべての面。 */
    private List<Integer> slots(@Nullable Direction side, FlowKey.Kind kind) {
        List<Integer> out = new ArrayList<>();
        if (process == null) return out;
        for (int slot : slots()) if (entry(slot).key().kind() == kind && (side == null || face(slot, side))) out.add(slot);
        return out;
    }

    public @Nullable IItemHandler items(@Nullable Direction side) {
        List<Integer> slots = side == null ? List.of() : slots(side, FlowKey.Kind.ITEM);
        return slots.isEmpty() ? null : new Items(slots);
    }

    public @Nullable IFluidHandler fluids(@Nullable Direction side) {
        List<Integer> slots = side == null ? List.of() : slots(side, FlowKey.Kind.FLUID);
        return slots.isEmpty() ? null : new Tanks(slots);
    }

    public @Nullable IEnergyStorage power(@Nullable Direction side) {
        List<Integer> slots = side == null ? List.of() : slots(side, FlowKey.Kind.POWER);
        return slots.isEmpty() ? null : new Battery(slots);
    }

    /** 人がバケツを使うときの口。面を選ばない。 */
    public IFluidHandler anyFluid() {
        return new Tanks(slots(null, FlowKey.Kind.FLUID));
    }

    public MachineProcess.Entry entry(int slot) {
        return slot >= 0 ? process.needs().get(slot) : process.gives().get(~slot);
    }

    public long amount(int slot) {
        return slot >= 0 ? stock[slot] : ready[~slot];
    }

    private final class Items implements IItemHandler {
        private final List<Integer> slots;

        Items(List<Integer> slots) {
            this.slots = slots;
        }

        @Override
        public int getSlots() {
            return slots.size();
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            int i = slots.get(slot);
            return amount(i) <= 0 ? ItemStack.EMPTY : entry(i).key().stack((int) Math.min(amount(i), 99));
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack s, boolean simulate) {
            int i = slots.get(slot);
            return i < 0 || s.isEmpty() ? s : insert(i, s, simulate);
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            int i = slots.get(slot);
            return i >= 0 ? ItemStack.EMPTY : extract(~i, amount, simulate);
        }

        @Override
        public int getSlotLimit(int slot) {
            return (int) capacity(entry(slots.get(slot)));
        }

        @Override
        public boolean isItemValid(int slot, ItemStack s) {
            int i = slots.get(slot);
            return i >= 0 && process.needs().get(i).key().matches(s);
        }
    }

    private final class Tanks implements IFluidHandler {
        private final List<Integer> slots;

        Tanks(List<Integer> slots) {
            this.slots = slots;
        }

        @Override
        public int getTanks() {
            return slots.size();
        }

        @Override
        public FluidStack getFluidInTank(int tank) {
            int i = slots.get(tank);
            return entry(i).key().fluid((int) Math.min(amount(i), Integer.MAX_VALUE));
        }

        @Override
        public int getTankCapacity(int tank) {
            return (int) Math.min(capacity(entry(slots.get(tank))), Integer.MAX_VALUE);
        }

        @Override
        public boolean isFluidValid(int tank, FluidStack f) {
            int i = slots.get(tank);
            return i >= 0 && process.needs().get(i).key().matches(f);
        }

        @Override
        public int fill(FluidStack f, FluidAction action) {
            for (int i : slots) if (i >= 0 && process.needs().get(i).key().matches(f)) return (int) add(i, f.getAmount(), action.simulate());
            return 0;
        }

        @Override
        public FluidStack drain(FluidStack want, FluidAction action) {
            for (int i : slots) if (i < 0 && process.gives().get(~i).key().matches(want)) return want.copyWithAmount((int) take(~i, want.getAmount(), action.simulate()));
            return FluidStack.EMPTY;
        }

        @Override
        public FluidStack drain(int most, FluidAction action) {
            for (int i : slots) if (i < 0 && ready[~i] > 0 && most > 0) return entry(i).key().fluid((int) take(~i, most, action.simulate()));
            return FluidStack.EMPTY;
        }
    }

    private final class Battery implements IEnergyStorage {
        private final List<Integer> slots;

        Battery(List<Integer> slots) {
            this.slots = slots;
        }

        @Override
        public int receiveEnergy(int n, boolean simulate) {
            for (int i : slots) if (i >= 0) return n <= 0 ? 0 : (int) add(i, n, simulate);
            return 0;
        }

        @Override
        public int extractEnergy(int n, boolean simulate) {
            for (int i : slots) if (i < 0) return n <= 0 ? 0 : (int) take(~i, n, simulate);
            return 0;
        }

        @Override
        public int getEnergyStored() {
            return (int) Math.min(slots.stream().mapToLong(ProcessEngine.this::amount).sum(), Integer.MAX_VALUE);
        }

        @Override
        public int getMaxEnergyStored() {
            return (int) Math.min(slots.stream().mapToLong(i -> capacity(entry(i))).sum(), Integer.MAX_VALUE);
        }

        @Override
        public boolean canExtract() {
            return slots.stream().anyMatch(i -> i < 0);
        }

        @Override
        public boolean canReceive() {
            return slots.stream().anyMatch(i -> i >= 0);
        }
    }

    // ==========================================
    // 見せる
    // ==========================================

    public Component status() {
        if (process == null) return (unreadable == null ? CompressText.EMPTY_MACHINE : CompressText.UNREADABLE).with();
        List<Component> in = new ArrayList<>(), out = new ArrayList<>();
        for (int i = 0; i < stock.length; i++) in.add(process.needs().get(i).key().text(stock[i]));
        for (int i = 0; i < ready.length; i++) out.add(process.gives().get(i).key().text(ready[i]));
        return CompressText.STATUS.with(state().text.with(), CompressText.list(in), CompressText.list(out));
    }

    /** 右クリックしたときに出す説明。 */
    public Component describe() {
        if (process == null) return status();
        MutableComponent out = CompressText.TITLE.with().append("\n").append(process.describe());
        for (int slot : slots().reversed()) {
            MachineProcess.Entry e = entry(slot);
            out.append("\n").append((slot < 0 ? CompressText.MAKES : CompressText.NEEDS).with(e.key().name(), process.rate(e), faces(slot)));
        }
        return out.append("\n").append(status()).append("\n").append(CompressText.CARRY.with());
    }

    private Component faces(int slot) {
        List<Component> out = new ArrayList<>();
        for (Direction d : Direction.values()) if (face(slot, d)) out.add(name(d));
        return CompressText.list(out);
    }

    public static Component name(Direction d) {
        return CompressText.valueOf(d.name()).with();
    }

    // ==========================================
    // 保存
    // ==========================================

    /** AdvancedMachine は、コンピューターの保存と同じ名前を使わないように、分けて入れる。 */
    public static final String TAG = "Engine";

    private static CompoundTag tagOf(ItemStack s) {
        CompoundTag t = s.getOrDefault(DataComponents.BLOCK_ENTITY_DATA, CustomData.EMPTY).copyTag();
        return t.contains(TAG) ? t.getCompound(TAG) : t;
    }

    /** 持ち運ぶアイテムの個体の ID。圧縮マシンでなければ {@code null}。 */
    public static @Nullable UUID idOf(ItemStack s) {
        CompoundTag t = Compression.isMachine(s) ? tagOf(s) : new CompoundTag();
        return t.hasUUID("MachineId") ? t.getUUID("MachineId") : null;
    }

    /** 持ち運ぶアイテムの、見た目のデータの番号。 */
    public static String lookOf(ItemStack s) {
        return tagOf(s).getString("Look");
    }

    /** 持ち運ぶアイテムの、正面にする面。 */
    public static Direction frontOf(ItemStack s) {
        return front(tagOf(s));
    }

    private static Direction front(CompoundTag t) {
        return t.contains("Front") ? Direction.from2DDataValue(t.getInt("Front")) : Direction.NORTH;
    }

    /** クライアントへ送る分。工程の数は、画面を開いた人にだけ送る（{@link CompressStates}）。 */
    public CompoundTag shownTag() {
        CompoundTag t = new CompoundTag();
        t.putString("Look", look);
        return t;
    }

    public void save(CompoundTag tag, HolderLookup.Provider reg) {
        if (unreadable != null) tag.merge(unreadable.copy());
        if (id == null || process == null) return;
        tag.putUUID("MachineId", id);
        tag.putInt("Front", front.get2DDataValue());
        tag.put("Process", process.save(reg));
        tag.putString("Look", look);
        tag.putLongArray("Stock", stock);
        tag.putLongArray("Paid", paid);
        tag.putLongArray("Ready", ready);
        tag.putLongArray("Owed", owed);
        tag.putLong("Running", running);
        tag.putLong("Rest", rest);
        tag.putLong("Left", running > 0 && level() != null ? Math.max(0, doneAt - level().getGameTime()) : 0);
        tag.putBoolean("On", on);
        tag.putLong("RunsLeft", left);
        tag.putString("Redstone", redstone.name());
        tag.putLongArray("Limits", limits);
        tag.putIntArray("InFaces", bits(inFaces));
        tag.putIntArray("OutFaces", bits(outFaces));
        tag.putIntArray("Pulls", bits(pulls));
        tag.putIntArray("Pushes", bits(pushes));
        tag.putLong("Runs", runs);
        tag.putLongArray("Used", used);
        tag.putLongArray("Made", made);
    }

    private static int[] bits(List<Set<Direction>> faces) {
        return faces.stream().mapToInt(s -> s.stream().mapToInt(d -> 1 << d.get3DDataValue()).sum()).toArray();
    }

    private static int[] bits(boolean[] list) {
        int[] out = new int[list.length];
        for (int i = 0; i < out.length; i++) out[i] = list[i] ? 1 : 0;
        return out;
    }

    private long loadedLeft = -1;

    public void load(CompoundTag tag, HolderLookup.Provider reg) {
        look = tag.getString("Look");
        if (!tag.hasUUID("MachineId")) return;
        id = tag.getUUID("MachineId");
        front = front(tag);
        MachineProcess known = MachineProcess.load(tag.getCompound("Process"), reg);
        unreadable = known == null ? tag.copy() : null;
        if (known == null) {
            process = null;
            be.invalidateCapabilities();
            return;
        }
        setProcess(known);
        read(tag, "Stock", stock);
        read(tag, "Paid", paid);
        read(tag, "Ready", ready);
        read(tag, "Owed", owed);
        running = tag.getLong("Running");
        rest = tag.getLong("Rest");
        loadedLeft = tag.getLong("Left");
        on = tag.getBoolean("On");
        left = tag.getLong("RunsLeft");
        redstone = Arrays.stream(Redstone.values()).filter(r -> r.name().equals(tag.getString("Redstone"))).findFirst().orElse(Redstone.STOP);
        read(tag, "Limits", limits);
        read(tag.getIntArray("InFaces"), inFaces);
        read(tag.getIntArray("OutFaces"), outFaces);
        read(tag.getIntArray("Pulls"), pulls);
        read(tag.getIntArray("Pushes"), pushes);
        runs = tag.getLong("Runs");
        read(tag, "Used", used);
        read(tag, "Made", made);
        if (level() != null) startClock();
    }

    private static void read(CompoundTag tag, String key, long[] into) {
        long[] from = tag.getLongArray(key);
        System.arraycopy(from, 0, into, 0, Math.min(into.length, from.length));
    }

    private static void read(int[] from, List<Set<Direction>> into) {
        for (int i = 0; i < Math.min(from.length, into.size()); i++) {
            into.get(i).clear();
            for (Direction d : Direction.values()) if ((from[i] & 1 << d.get3DDataValue()) != 0) into.get(i).add(d);
        }
    }

    private static void read(int[] from, boolean[] into) {
        for (int i = 0; i < Math.min(from.length, into.length); i++) into[i] = from[i] != 0;
    }

    /** 残り時間から、終わる時刻を決め直す。止まっていた間は進めない。 */
    public void startClock() {
        if (loadedLeft < 0 || level() == null) return;
        startedAt = level().getGameTime();
        doneAt = startedAt + loadedLeft;
        loadedLeft = -1;
        idle = false;
    }

    /** ワールドに置いた圧縮マシンの、持ち運ぶアイテム。中身・工程・設定を、すべて持つ。 */
    public ItemStack toItem(ItemStack empty, Component name) {
        if (level() == null || id == null) return empty;
        CompoundTag t = be.saveCustomOnly(level().registryAccess()).copy();
        BlockEntity.addEntityType(t, be.getType());
        empty.set(DataComponents.BLOCK_ENTITY_DATA, CustomData.of(t));
        empty.set(DataComponents.ITEM_NAME, process == null ? name : name.copy().append(": ").append(CompressText.list(process.gives().stream().map(e -> e.key().name()).toList())));
        return empty;
    }
}
