package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.common.block.ProbeBlock;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 枠の面に置いた Probe を、機械の出入口（ポート）として使う（C2）。Probe のブロックにデータを付けるだけで、Probe の仕組みは変えない。
 * 入力か出力かは、Probe がもともと持っている設定（{@code IOMode}）を使う。
 *
 * <p>入力の Probe は、<b>見本</b>と同じ物を、試運転の間だけ、いくらでも出す。見本は種類と割合の写しで、手の物は減らない。見本がなければ、
 * <b>電力</b>を出す。出力の Probe は、数えてから捨てる。どちらも仮の物なので、試運転が終わると残らない（{@link TrialBubble}）。
 * 外の面には口がない。本物の配管や電線をつなぐのは、圧縮した後の 1 ブロックになる。
 */
public final class ProbePort {

    /** 入力の Probe が、アイテムを内側の隣へ押し込む間隔と個数。押し込むのは、時刻がこの倍数の tick だけ。控えは、相手が受け取り終わった後の時刻に取る（{@link TrialMeter#PHASE}）。 */
    private static final int PUSH_EVERY = 10, PUSH_COUNT = 20;
    /** 出し切った種類を、残りの種類が動かなくても補うまでの tick。種類を選んで取る相手のため。 */
    private static final int STALL = 20;
    /** 液体と電力を、1 度に出す量の上限。相手が受け取る分だけ入るので、ないのと同じ。int の上限にすると、足し算であふれる MOD がある。 */
    private static final int PLENTY = 1_000_000_000;
    /** 1 つの Probe に付けられる見本の種類と、割合の数字の上限。 */
    static final int MAX_KINDS = 9, MAX_WEIGHT = 64;
    /** 外の面を選ぶ順。上と下は、横に面していないときだけ。 */
    private static final Direction[] ORDER = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.UP, Direction.DOWN};

    private final ProbeBlockEntity be;
    /** 見本 → 割合（液体の割合に意味はない）。 */
    private final Map<FlowKey, Integer> samples = new LinkedHashMap<>();

    // ---- 試運転の間だけの物。保存しない
    /** 試運転を始めてから、内側を通った量。 */
    final Map<FlowKey, Long> passed = new HashMap<>();
    private ItemStackHandler items = new ItemStackHandler(0);
    /** くり返し出すアイテムの 1 回り分。試運転でなければ {@code null} */
    private @Nullable List<ItemStack> round;
    private @Nullable Direction out;
    private int idle;

    public ProbePort(ProbeBlockEntity be) {
        this.be = be;
    }

    public static ProbePort of(ProbeBlockEntity be) {
        return be.getData(ModRegistries.COMPRESS_PORT);
    }

    public static final IAttachmentSerializer<CompoundTag, ProbePort> SAVED = new IAttachmentSerializer<>() {
        @Override
        public ProbePort read(IAttachmentHolder holder, CompoundTag tag, HolderLookup.Provider reg) {
            ProbePort port = new ProbePort((ProbeBlockEntity) holder);
            for (Tag t : tag.getList("Samples", Tag.TAG_COMPOUND)) {
                FlowKey key = FlowKey.load((CompoundTag) t, reg);
                if (key != null) port.samples.put(key, Math.clamp(((CompoundTag) t).getInt("N"), 1, MAX_WEIGHT));
            }
            return port;
        }

        /** 見本がなくても書く。書かないと、クライアントに前の見本が残る。 */
        @Override
        public CompoundTag write(ProbePort port, HolderLookup.Provider reg) {
            ListTag list = new ListTag();
            port.samples.forEach((k, n) -> {
                CompoundTag t = k.save(reg);
                t.putInt("N", n);
                list.add(t);
            });
            CompoundTag tag = new CompoundTag();
            tag.put("Samples", list);
            return tag;
        }
    };

    // ==========================================
    // 設定
    // ==========================================

    public ProbeBlockEntity probe() {
        return be;
    }

    public BlockPos pos() {
        return be.getBlockPos();
    }

    public boolean isInput() {
        return !"OUT".equals(be.getPersistentData().getString("IOMode"));
    }

    public void setInput(boolean input) {
        be.getPersistentData().putString("IOMode", input ? "IN" : "OUT");
        changed();
    }

    /** クライアントと、口を覚えている隣にも知らせる。 */
    private void changed() {
        be.setChanged();
        Level level = be.getLevel();
        if (level == null || level.isClientSide) return;
        level.sendBlockUpdated(pos(), be.getBlockState(), be.getBlockState(), Block.UPDATE_CLIENTS);
        level.invalidateCapabilities(pos());
    }

    /** 見本（種類と割合）。 */
    public Map<FlowKey, Integer> samples() {
        return Collections.unmodifiableMap(samples);
    }

    /** 見本の割合を {@code n} だけ増やす（なければ足し、0 になれば消す）。 @return 足せたか */
    public boolean sample(FlowKey key, int n) {
        int now = samples.getOrDefault(key, 0);
        if (now == 0 && (n <= 0 || samples.size() >= MAX_KINDS)) return false;
        int next = key.isItem() ? Math.clamp(now + n, 0, MAX_WEIGHT) : n > 0 ? 1 : 0;
        if (next == 0) samples.remove(key);
        else samples.put(key, next);
        changed();
        return true;
    }

    public void clearSamples() {
        samples.clear();
        changed();
    }

    /**
     * 枠の外を向く面。枠の面になければ {@code null}。角と辺では 2 つ以上の面が外を向くので、Probe の画面で選んだ面、内側の隣に機械がある面の順に選ぶ。
     */
    public @Nullable Direction facing(CompressRegion r) {
        Direction first = null, near = null;
        for (Direction d : ORDER) {
            if (r.contains(pos().relative(d))) continue;
            if (chosen(d) || chosen(d.getOpposite())) return d;
            if (first == null) first = d;
            if (near == null && be.getLevel() != null && be.getLevel().getBlockState(pos().relative(d.getOpposite())).hasBlockEntity()) near = d;
        }
        return near != null ? near : first;
    }

    private boolean chosen(Direction d) {
        return be.getBlockState().getOptionalValue(ProbeBlock.getPropertyByDirection(d)).orElse(false);
    }

    /** 電力を出すポートか。 */
    boolean givesPower() {
        return isInput() && samples.isEmpty();
    }

    /** 見本がないとき、代わりに電力を受け取る相手がいるか。 */
    boolean feedsPower(CompressRegion r) {
        IEnergyStorage to = givesPower() ? next(Capabilities.EnergyStorage.BLOCK, facing(r)) : null;
        return to != null && to.canReceive();
    }

    /** 内側の隣。 */
    private <T> @Nullable T next(BlockCapability<T, @Nullable Direction> cap, @Nullable Direction out) {
        Level level = be.getLevel();
        return level == null || out == null ? null : level.getCapability(cap, pos().relative(out.getOpposite()), out);
    }

    // ==========================================
    // 試運転
    // ==========================================

    boolean trying() {
        return round != null;
    }

    /** 試運転の間の、枠の外を向く面。 */
    @Nullable Direction side() {
        return out;
    }

    void beginTrial(CompressRegion r) {
        out = facing(r);
        passed.clear();
        idle = 0;
        Map<FlowKey, Integer> n = new LinkedHashMap<>(samples);
        n.keySet().removeIf(k -> !k.isItem());
        // 見本の割合のまま、なるべく細かく混ぜる。ただし、1 回に押し込む数よりは細かくしない（ベルトの同じ所に、1 個ずつ重なる）
        int each = n.values().stream().map(BigInteger::valueOf).reduce(BigInteger.ZERO, BigInteger::gcd).intValue();
        int all = n.values().stream().mapToInt(c -> c / each).sum();
        round = new ArrayList<>();
        n.forEach((k, c) -> round.add(k.stack(c / each * Math.ceilDiv(PUSH_COUNT, all))));
        items = new ItemStackHandler(round.stream().mapToInt(s -> Math.ceilDiv(s.getCount(), s.getMaxStackSize())).sum());
        if (isInput()) refill();
        be.getLevel().invalidateCapabilities(pos());
    }

    /** 出し切った種類を補う。 @return 補った物があったか */
    private boolean refill() {
        boolean any = false;
        for (ItemStack s : round) {
            boolean have = false;
            for (int i = 0; i < items.getSlots(); i++) have |= ItemStack.isSameItemSameComponents(items.getStackInSlot(i), s);
            if (have) continue;
            for (int left = s.getCount(); left > 0; left -= s.getMaxStackSize()) ItemHandlerHelper.insertItem(items, s.copyWithCount(Math.min(left, s.getMaxStackSize())), false);
            any = true;
        }
        idle = 0;
        return any;
    }

    private void count(FlowKey key, long n) {
        if (n > 0) FlowKey.add(passed, key, n);
    }

    private boolean isEmpty() {
        for (int i = 0; i < items.getSlots(); i++) if (!items.getStackInSlot(i).isEmpty()) return false;
        return true;
    }

    /** 液体の見本。 */
    private List<FlowKey> fluids() {
        return samples.keySet().stream().filter(k -> k.kind() == FlowKey.Kind.FLUID).toList();
    }

    /** 枠の時計が 1 つ進むたびに、中の機械より先に動く。 */
    void tick() {
        if (round == null || !isInput() || be.isRemoved()) return;
        pour();
        if (++idle >= STALL) refill();
        if (be.getLevel().getGameTime() % PUSH_EVERY != 0) return;
        IItemHandler to = round.isEmpty() ? null : next(Capabilities.ItemHandler.BLOCK, out);
        if (to == null) return;
        boolean topped = false;
        for (int left = PUSH_COUNT; left > 0; ) {
            int moved = push(to, left);
            left -= moved;
            if (moved == 0) { // 残りの種類が入らないだけなら、入る種類を補って続ける
                if (topped || !refill()) return;
                topped = true;
            } else {
                topped = false;
                if (isEmpty()) refill();
            }
        }
    }

    /** 液体と電力は、受け取る分だけ、いくらでも入れる。 */
    private void pour() {
        List<FlowKey> fluids = fluids();
        IFluidHandler tank = fluids.isEmpty() ? null : next(Capabilities.FluidHandler.BLOCK, out);
        if (tank != null) for (FlowKey f : fluids) count(f, tank.fill(f.fluid(PLENTY), IFluidHandler.FluidAction.EXECUTE));
        IEnergyStorage battery = givesPower() ? next(Capabilities.EnergyStorage.BLOCK, out) : null;
        if (battery != null) count(FlowKey.POWER, battery.receiveEnergy(PLENTY, false));
    }

    private int push(IItemHandler to, int most) {
        int left = most;
        for (int slot = 0; slot < items.getSlots() && left > 0; slot++) {
            ItemStack have = items.extractItem(slot, left, true);
            if (have.isEmpty()) continue;
            int moved = have.getCount() - ItemHandlerHelper.insertItem(to, have.copy(), false).getCount();
            if (moved == 0) continue;
            count(FlowKey.of(have), moved);
            items.extractItem(slot, moved, false);
            left -= moved;
        }
        if (left < most) idle = 0;
        return most - left;
    }

    /** 試運転を始めてから、内側を通った量の合計。 */
    public long count() {
        return passed.values().stream().mapToLong(Long::longValue).sum();
    }

    // ---- 中の機械が、自分で取りに来る（入れに来る）口。外の面のほかに開く。建てている間も見える（配管や電線がつながる）が、試運転の間しか、出しも受けもしない

    /** {@code side} の口を持つポート。枠を出していないか、外の面なら {@code null}。 */
    private static @Nullable ProbePort at(ProbeBlockEntity be, @Nullable Direction side) {
        if (side == null || be.getLevel() == null) return null;
        ProbePort p = be.getExistingData(ModRegistries.COMPRESS_PORT).orElse(null);
        if (p != null && p.round != null) return side != p.out ? p : null;
        List<CompressBench> frames = CompressBench.around(be.getLevel(), be.getBlockPos());
        if (frames.isEmpty()) return null;
        if (p == null) p = of(be);
        Direction out = p.facing(frames.getFirst().region());
        return out != null && side != out ? p : null;
    }

    public static @Nullable IItemHandler items(ProbeBlockEntity be, @Nullable Direction side) {
        ProbePort p = at(be, side);
        return p == null ? null : p.itemGate;
    }

    public static @Nullable IFluidHandler fluids(ProbeBlockEntity be, @Nullable Direction side) {
        ProbePort p = at(be, side);
        return p == null ? null : p.fluidGate;
    }

    public static @Nullable IEnergyStorage power(ProbeBlockEntity be, @Nullable Direction side) {
        ProbePort p = at(be, side);
        return p == null || p.isInput() && !p.givesPower() ? null : p.powerGate;
    }

    private final IItemHandler itemGate = new IItemHandler() {

        @Override
        public int getSlots() {
            return isInput() ? items.getSlots() : 1;
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            return isInput() ? items.getStackInSlot(slot) : ItemStack.EMPTY;
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            if (isInput() || round == null || stack.isEmpty()) return stack;
            if (!simulate) count(FlowKey.of(stack), stack.getCount());
            return ItemStack.EMPTY;
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (!isInput() || round == null) return ItemStack.EMPTY;
            ItemStack got = items.extractItem(slot, amount, simulate);
            if (!simulate && !got.isEmpty()) {
                count(FlowKey.of(got), got.getCount());
                idle = 0;
                if (isEmpty()) refill();
            }
            return got;
        }

        @Override
        public int getSlotLimit(int slot) {
            return 99;
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return !isInput();
        }
    };

    private final IFluidHandler fluidGate = new IFluidHandler() {

        @Override
        public int getTanks() {
            return isInput() ? fluids().size() : 1;
        }

        @Override
        public FluidStack getFluidInTank(int tank) {
            return isInput() && round != null && tank < fluids().size() ? fluids().get(tank).fluid(PLENTY) : FluidStack.EMPTY;
        }

        @Override
        public int getTankCapacity(int tank) {
            return PLENTY;
        }

        @Override
        public boolean isFluidValid(int tank, FluidStack stack) {
            return !isInput();
        }

        @Override
        public int fill(FluidStack f, FluidAction action) {
            if (isInput() || round == null || f.isEmpty()) return 0;
            if (action.execute()) count(FlowKey.of(f), f.getAmount());
            return f.getAmount();
        }

        @Override
        public FluidStack drain(FluidStack want, FluidAction action) {
            if (!isInput() || round == null || want.isEmpty() || !samples.containsKey(FlowKey.of(want))) return FluidStack.EMPTY;
            if (action.execute()) count(FlowKey.of(want), want.getAmount());
            return want.copy();
        }

        @Override
        public FluidStack drain(int most, FluidAction action) {
            List<FlowKey> fluids = fluids();
            return fluids.isEmpty() || most <= 0 ? FluidStack.EMPTY : drain(fluids.getFirst().fluid(most), action);
        }
    };

    private final IEnergyStorage powerGate = new IEnergyStorage() {

        @Override
        public int receiveEnergy(int n, boolean simulate) {
            if (isInput() || round == null || n <= 0) return 0;
            if (!simulate) count(FlowKey.POWER, n);
            return n;
        }

        @Override
        public int extractEnergy(int n, boolean simulate) {
            if (!givesPower() || round == null || n <= 0) return 0;
            if (!simulate) count(FlowKey.POWER, n);
            return n;
        }

        @Override
        public int getEnergyStored() {
            return isInput() && round != null ? PLENTY : 0;
        }

        @Override
        public int getMaxEnergyStored() {
            return PLENTY;
        }

        @Override
        public boolean canExtract() {
            return isInput();
        }

        @Override
        public boolean canReceive() {
            return !isInput();
        }
    };

    // ==========================================
    // 見せる
    // ==========================================

    /** 出入口の一覧の 1 行（コンピューターの OS）。 */
    CompoundTag state(CompressRegion r) {
        CompoundTag t = new CompoundTag();
        Direction face = trying() ? side() : facing(r);
        t.putString("Pos", String.valueOf(pos().asLong()));
        t.putString("Where", pos().toShortString());
        t.putString("Face", face == null ? "" : CompressText.pack(ProcessEngine.name(face)));
        t.putBoolean("Input", isInput());
        t.putString("Text", trying() ? CompressText.pack(flow()) : "");
        ListTag list = new ListTag();
        samples.forEach((k, n) -> {
            CompoundTag s = k.shown();
            s.putInt("N", n);
            list.add(s);
        });
        t.put("Samples", list);
        return t;
    }

    /** 画面から押したとき。 */
    void act(String action, String value) {
        if (trying() || be.getLevel() == null) return;
        if (action.equals("mode")) {
            setInput(!isInput());
            return;
        }
        // 番号でなく名前で受ける。押す間に、並びが変わることがある
        for (FlowKey k : List.copyOf(samples.keySet())) {
            if (k.toString().equals(value)) {
                sample(k, action.equals("add") ? 1 : action.equals("less") ? -1 : -MAX_WEIGHT);
                return;
            }
        }
    }

    Component contents() {
        if (!isInput()) return CompressText.PORT_OUTPUT.with();
        if (samples.isEmpty()) return CompressText.PORT_POWER.with();
        List<Component> out = new ArrayList<>();
        samples.forEach((k, n) -> out.add(k.isItem() ? k.text(n) : k.name()));
        return CompressText.PORT_INPUT.with(CompressText.list(out));
    }

    /** 試運転の間に見せる文。 */
    Component flow() {
        List<Component> out = new ArrayList<>();
        passed.forEach((k, c) -> out.add(k.text(c)));
        return (isInput() ? CompressText.FLOW_IN : CompressText.FLOW_OUT).with(CompressText.list(out));
    }
}
