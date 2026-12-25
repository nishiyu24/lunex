package com.nishiyu.lunex.machine.compress;

import com.google.common.collect.MapMaker;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.AdvancedMachineBlockEntity;
import com.nishiyu.lunex.common.block.MachineBlock;
import com.nishiyu.lunex.common.block.ComputerBlock;
import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringUtil;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * コンピューターの圧縮の機能: 枠を出す・試運転・圧縮・元に戻す（C2・C3・C5）。コンピューターにデータを付けるだけで、ふだんの仕組みは変えない。
 * 枠は、背中の側に、1 マス空けて出る（{@link CompressRegion#of}）。試運転は {@link TrialBubble} の中で動き、終わると始める前に戻る。途中で読み込み直したら、
 * 測り直す（記録は保存しない）。
 */
public final class CompressBench {

    /** 今の様子。枠の線の色になる（青・緑・金・赤）。 */
    public enum Phase {
        IDLE, RUNNING, READY, FAILED
    }

    /** 結果の履歴に残す出来事。 */
    public enum Event {
        /** くり返しを見つけた。 */
        EXACT,
        /** 平均で決めた。 */
        MEAN, COMPRESSED, RESTORED, FAILED
    }

    /** @param at 起きた時刻（エポックからのミリ秒） @param text {@link CompressText#pack} した文 */
    private record Past(long at, Event event, String text) {
    }

    /** 残す履歴の数と、1 つの文の長さ。名前を長くした物が並んでも、保存と通信が大きくならないようにする。 */
    public static final int MAX_HISTORY = 20;
    private static final int MAX_TEXT = 2000;
    /** 付ける名前の長さ。 */
    public static final int MAX_NAME = 48;

    private final ComputerBlockEntity be;
    /** 枠を出しているか。ふつうのコンピューターとして使う人の前に、枠が出ないように、初めは出さない。 */
    private boolean shown;
    /** 倍速で始めるか。 */
    private boolean fast = true;
    /** 圧縮したマシンに付ける名前。 */
    private String name = "";
    /** 最後の試運転か圧縮が、失敗で終わったか。 */
    private boolean failed;
    /** 新しい物が前。 */
    private final Deque<Past> history = new ArrayDeque<>();

    private @Nullable TrialMeter trial;
    private @Nullable TrialBubble bubble;
    /** 枠の時刻。 */
    private long pressedAt, startedAt;
    /** 数え始めたか（始めてから最初の控えまで、少し待つ）。 */
    private boolean begun;
    /** 画面に出す文（{@code progress} は試運転の間）。 */
    private List<Component> message = List.of(), progress = List.of();
    /** 試運転の間に、入った量と出た量。 */
    private Map<FlowKey, Long> in = Map.of(), out = Map.of();
    /** 等速に切り替えた理由。試運転の間、出しておく。 */
    private @Nullable Component note;
    /** 枠の中の側で様子が変わった。外の側に戻ってから、保存の印を付けて知らせる（{@link #advanced}）。 */
    private boolean changed;
    private boolean announced, exactAnnounced;
    /** 何倍速で試運転するか。 */
    private int speed = 1;

    private List<ProbePort> ports = List.of();
    /** クライアントに届いた様子。 */
    private Phase clientPhase = Phase.IDLE;

    /** いまある物。枠はどこにでも出せるので、「この位置を枠に入れているコンピューター」を、まわりのブロックを調べずに答えられるようにする。 */
    private static final Set<CompressBench> ALL = Collections.newSetFromMap(new MapMaker().weakKeys().makeMap());

    public CompressBench(ComputerBlockEntity be) {
        this.be = be;
        ALL.add(this);
    }

    /** {@code level} で、枠を出している物。 */
    public static List<CompressBench> shown(Level level) {
        return ALL.stream().filter(b -> b.shown && b.level() == level && !b.gone() && usable(b.be)).sorted(Comparator.comparing(CompressBench::pos)).toList();
    }

    public static final IAttachmentSerializer<CompoundTag, CompressBench> SAVED = new IAttachmentSerializer<>() {
        @Override
        public CompressBench read(IAttachmentHolder holder, CompoundTag tag, HolderLookup.Provider reg) {
            CompressBench bench = new CompressBench((ComputerBlockEntity) holder);
            bench.shown = tag.getBoolean("Shown");
            bench.clientPhase = value(Phase.values(), tag.getString("Phase"), Phase.IDLE);
            bench.failed = bench.clientPhase == Phase.FAILED; // 途中だった試運転は、始めからになる
            bench.fast = !tag.getBoolean("Slow");
            bench.name = tag.getString("Name");
            for (Tag t : tag.getList("History", Tag.TAG_COMPOUND)) {
                CompoundTag h = (CompoundTag) t;
                if (bench.history.size() < MAX_HISTORY) bench.history.addLast(new Past(h.getLong("At"), value(Event.values(), h.getString("Event"), Event.FAILED), h.getString("Text")));
            }
            return bench;
        }

        /** クライアントへの更新には、枠を描くのに要る物だけを載せる。設定と履歴は、画面を開いた人にだけ送る（{@link #state}）。 */
        @Override
        public CompoundTag write(CompressBench bench, HolderLookup.Provider reg) {
            CompoundTag tag = new CompoundTag();
            tag.putBoolean("Shown", bench.shown);
            tag.putString("Phase", bench.phase().name());
            if (bench.be.isWritingUpdateTag()) return tag;
            tag.putBoolean("Slow", !bench.fast);
            tag.putString("Name", bench.name);
            tag.put("History", bench.history());
            return tag;
        }
    };

    private static <E extends Enum<E>> E value(E[] all, String name, E or) {
        for (E e : all) if (e.name().equals(name)) return e;
        return or;
    }

    private ListTag history() {
        ListTag out = new ListTag();
        for (Past p : history) {
            CompoundTag t = new CompoundTag();
            t.putLong("At", p.at);
            t.putString("Event", p.event.name());
            t.putString("Text", p.text);
            out.add(t);
        }
        return out;
    }

    /** 圧縮に使えるコンピューターか。メインフレームの部品や、マシンに組み込んだ物は使えない。 */
    public static @Nullable CompressBench of(@Nullable BlockEntity be) {
        return usable(be) ? be.getData(ModRegistries.COMPRESS_BENCH) : null;
    }

    private static boolean usable(@Nullable BlockEntity be) {
        return be instanceof ComputerBlockEntity m && be.getType() == ModRegistries.COMPUTER_BE.get() && !m.isMainframeMaster && m.masterPos == null;
    }

    /** 枠を出していれば、その圧縮の機能。 */
    public static @Nullable CompressBench shown(@Nullable BlockEntity be) {
        return usable(be) ? be.getExistingData(ModRegistries.COMPRESS_BENCH).filter(CompressBench::isShown).orElse(null) : null;
    }

    public ComputerBlockEntity computer() {
        return be;
    }

    public BlockPos pos() {
        return be.getBlockPos();
    }

    public Level level() {
        return be.getLevel();
    }

    public boolean isShown() {
        return shown;
    }

    /** 枠を出す・しまう。 @return 断る理由。空なら変えた */
    public List<Component> show(boolean on) {
        if (running()) return List.of(CompressText.NOT_DURING_TRIAL.with());
        if (shown == on) return List.of();
        shown = on;
        failed = false;
        for (ChunkPos c : region().chunks(16)) if (server().hasChunk(c.x, c.z)) server().invalidateCapabilities(c);
        message = on ? List.of(CompressText.FRAME_SHOWN.with()) : List.of();
        be.setChanged();
        sync();
        return on && overlaps() ? List.of(CompressText.TWO_FRAMES.with()) : List.of();
    }

    /** コンピューターの画面のある側（枠での、マシンの正面になる面）。 */
    Direction front() {
        return be.getBlockState().getValue(ComputerBlock.FACING);
    }

    public CompressRegion region() {
        return CompressRegion.of(pos(), front().getOpposite());
    }

    /** 壊したか、読み込みから外れたか、データが入れ替わった。 */
    boolean gone() {
        return be.isRemoved() || be.getExistingData(ModRegistries.COMPRESS_BENCH).orElse(null) != this;
    }

    public boolean running() {
        return trial != null;
    }

    /** 今の様子（サーバー）。 */
    public Phase phase() {
        return trial == null ? failed ? Phase.FAILED : Phase.IDLE : trial.result() == null ? Phase.RUNNING : Phase.READY;
    }

    public String name() {
        return name;
    }

    /** 圧縮したマシンに付ける名前を決める。空なら付けない。 */
    public void setName(String text) {
        String one = StringUtil.filterText(text).strip();
        name = one.substring(0, Math.min(MAX_NAME, one.length())).strip();
        be.setChanged();
    }

    public @Nullable MachineProcess result() {
        return trial == null ? null : trial.result();
    }

    public List<Component> message() {
        return message;
    }

    /** 試運転の速さ。試運転の間でなければ、次に始めるときの速さ。 */
    public int speed() {
        return trial == null ? fast ? TrialBubble.FAST : 1 : speed;
    }

    /** 試運転の間でなければ、次に始めるときの速さにする。 @return 断る理由。空なら変えた */
    public List<Component> setSpeed(int times) {
        if (times > 1 && running() && bubble.joint()) return List.of(CompressText.JOINT_ONLY_NORMAL.with());
        speed = times;
        fast = times > 1;
        be.setChanged();
        return List.of();
    }

    /** 倍速では、一緒に動く仕組みだけが遅れて、機械が実際より遅く測れてしまう。等速にして、初めから数え直す。 */
    void slowDown() {
        speed = 1;
        trial = new TrialMeter();
        startedAt = next(bubble.clock());
        announced = exactAnnounced = changed = false;
        note = CompressText.JOINT_SLOWED.with();
        sync();
    }

    /** 始めてから、枠の時計でどれだけたったか。 */
    public long ticks() {
        return bubble == null ? 0 : bubble.clock() - pressedAt;
    }

    /** 枠の中の側として読み書きする。試運転の間は、外からは中が見えない。 */
    public void inside(Runnable action) {
        if (bubble == null) action.run();
        else bubble.run(action);
    }

    private ServerLevel server() {
        return (ServerLevel) level();
    }

    /** {@code pos} を枠に入れているコンピューター。 */
    static List<CompressBench> around(Level level, BlockPos pos) {
        return shown(level).stream().filter(b -> b.region().contains(pos)).toList();
    }

    /** {@code pos} を枠に入れて試運転しているか。クライアントでも分かる。 */
    static boolean locked(Level level, BlockPos pos) {
        return level.isClientSide ? around(level, pos).stream().anyMatch(f -> f.clientPhase == Phase.RUNNING || f.clientPhase == Phase.READY) : TrialBubble.at(level, pos) != null;
    }

    // ==========================================
    // 試運転
    // ==========================================

    /** @return 断る理由。空なら始めた */
    public List<Component> start() {
        if (!shown) return List.of(CompressText.SHOW_FIRST.with());
        if (overlaps()) return List.of(CompressText.TWO_FRAMES.with());
        CompressRegion region = region();
        if (!region.loaded(server())) return List.of(CompressText.NOT_LOADED.with());
        if (TrialBubble.busy(server(), region)) return List.of(CompressText.ALREADY_TRYING.with());
        if (!TrialBubble.intact(server())) return List.of(CompressText.NO_WALL.with());
        List<Component> problems = region.problems(server());
        if (!problems.isEmpty()) return problems;
        bubble = TrialBubble.begin(this, region);
        trial = new TrialMeter();
        begun = false;
        pressedAt = bubble.clock();
        startedAt = next(pressedAt);
        message = List.of();
        progress = List.of(CompressText.TRIAL_STARTED.with());
        in = out = Map.of();
        note = null;
        announced = exactAnnounced = failed = changed = false;
        speed = fast ? TrialBubble.FAST : 1;
        sync();
        return List.of();
    }

    /** {@code now} より後で、控えを取る時刻にそろった最初の tick。 */
    private static long next(long now) {
        return now + Math.floorMod(TrialMeter.PHASE - now - 1, TrialMeter.STEP) + 1;
    }

    /** やめて、枠の中を始める前に戻す。 @param why 人が押したのでなければ、その理由 */
    public void stop(@Nullable Component why) {
        end();
        message = why == null ? List.of() : List.of(why);
        if (why != null) fail(why);
        sync();
    }

    private void fail(Component why) {
        failed = true;
        remember(Event.FAILED, why);
        chime(SoundEvents.NOTE_BLOCK_BASS.value(), 0.7f);
    }

    private void remember(Event event, Component text) {
        String packed = CompressText.pack(text);
        if (packed.length() > MAX_TEXT) packed = CompressText.pack(Component.literal(StringUtil.truncateStringIfNecessary(text.getString(), 300, true)));
        history.addFirst(new Past(System.currentTimeMillis(), event, packed));
        while (history.size() > MAX_HISTORY) history.removeLast();
        be.setChanged();
    }

    /** 近くの人に、音で知らせる。画面を閉じて、離れて待っていることがある。 */
    private void chime(SoundEvent sound, float pitch) {
        for (ServerPlayer p : near()) p.playNotifySound(sound, SoundSource.BLOCKS, 1, pitch);
    }

    private void end() {
        trial = null;
        ports = List.of();
        if (bubble != null) bubble.end();
        bubble = null;
    }

    /** 枠の時計が 1 つ進むたびに、中の機械より先に呼ばれる。 */
    void feed() {
        for (ProbePort port : ports) port.tick();
    }

    /** 枠の時計が 1 つ進むたびに、中の側として呼ばれる。 */
    void ticked() {
        long t = bubble.clock() - startedAt;
        if (t < 0) return;
        if (!begun) {
            begun = true;
            region().extinguish(server());
            ports = region().ports(server());
            for (ProbePort port : ports) port.beginTrial(region());
        }
        if (t % TrialMeter.STEP == 0) point();
        MachineProcess result = trial.result();
        if (result != null && (!announced || result.exact() && !exactAnnounced)) {
            announced = true;
            exactAnnounced = result.exact();
            speed = 1;
            changed = true;
        }
    }

    /** 枠の時計を進め終わって、外の側に戻ったとき。 */
    void advanced() {
        MachineProcess result = result();
        if (!changed || result == null) return;
        changed = false;
        remember(result.exact() ? Event.EXACT : Event.MEAN, (result.exact() ? CompressText.REPEAT_FOUND : CompressText.MEAN_FOUND).with(TrialMeter.TIMES, result.describe()));
        chime(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.2f);
        sync();
    }

    private void point() {
        Map<FlowKey, Long> in = new LinkedHashMap<>(), out = new LinkedHashMap<>();
        for (ProbePort port : ports) {
            Direction face = port.side();
            port.passed.forEach((k, n) -> {
                FlowKey.add(port.isInput() ? in : out, k, n);
                trial.passed(k, face, port.isInput());
            });
        }
        long t = bubble.clock() - startedAt;
        trial.point(t, in, out, TrialStock.of(server(), region()));
        this.in = in;
        this.out = out;
        List<Component> now = new ArrayList<>();
        now.add(speed > 1 ? CompressText.PROGRESS_FAST.with(t / 20, speed) : CompressText.PROGRESS.with(t / 20));
        now.add(trial.result() != null ? CompressText.PRESS_COMPRESS.with() : trial.problem());
        progress = now;
    }

    // ==========================================
    // 圧縮・元に戻す
    // ==========================================

    /** @return 断る理由。空なら圧縮した */
    public List<Component> compress() {
        MachineProcess process = result();
        if (process == null) return List.of(trial == null ? CompressText.TRY_FIRST.with() : CompressText.NOT_MEASURED.with(trial.problem()));
        ServerLevel server = server();
        CompressRegion region = region();
        if (server.noSave()) return List.of(CompressText.SAVING_IS_OFF.with());
        List<Component> problems = region.links(server);
        if (!problems.isEmpty()) return problems;
        end(); // しまうのは、始める前の構造
        ComputerBlockEntity computer = region.computers(server).stream().findFirst().orElse(null);
        UUID id = UUID.randomUUID();
        CompoundTag saved = StructureSnapshot.take(server, region);
        CompoundTag inside = computer == null ? null : computer.saveWithoutMetadata(server.registryAccess()).copy();
        String look;
        try {
            StructureSnapshot.write(server, id, saved);
            look = LookStore.put(server.getServer(), StructureSnapshot.look(server, region, saved));
        } catch (IOException e) {
            Lunex.LOGGER.error("Compress: the original build cannot be written", e);
            return notSaved(e);
        }
        StructureSnapshot.clear(server, region);
        // 消したときに出たアイテムは、しまった構造の中身と二重になる
        for (Entity e : region.entities(server)) {
            Lunex.LOGGER.warn("Compress: removed an entity that came out while clearing the frame: {}", e);
            e.discard();
        }
        // コンピューターが入っていれば、その続きを引き継ぐ AdvancedMachine になる
        server.setBlockAndUpdate(region.output(), (inside == null ? ModRegistries.MACHINE : ModRegistries.ADVANCED_MACHINE).get().defaultBlockState());
        BlockEntity made = server.getBlockEntity(region.output());
        if (made instanceof AdvancedMachineBlockEntity a) a.install(inside);
        if (made instanceof ProcessHolder h) {
            h.engine().init(id, process, look, front());
            if (!name.isEmpty()) h.setName(name);
            MachineBlock.connect(server, region.output());
        }
        try {
            FrameCommit.decide(server, StructureSnapshot.take(server, region), null);
        } catch (IOException e) {
            Lunex.LOGGER.error("Compress: the result cannot be written", e);
            StructureSnapshot.clear(server, region);
            StructureSnapshot.restore(server, List.of(saved));
            return notSaved(e);
        }
        FrameCommit.finish(server, region);
        message = inside == null ? List.of(CompressText.COMPRESSED.with()) : List.of(CompressText.COMPRESSED_ADVANCED.with(), CompressText.CARRY.with());
        remember(Event.COMPRESSED, CompressText.HISTORY_COMPRESSED.with(name.isEmpty() ? ModRegistries.MACHINE.get().getName() : name, process.describe()));
        name = "";
        sync();
        return List.of();
    }

    /** 枠の中は、試運転を始める前に戻っている。 */
    private List<Component> notSaved(IOException e) {
        Component why = CompressText.CANNOT_SAVE.with(String.valueOf(e.getMessage()));
        fail(why);
        sync();
        return List.of(why);
    }

    /** @return 断る理由。空なら戻した */
    public List<Component> undo() {
        if (running()) return List.of(CompressText.NOT_DURING_TRIAL.with());
        if (!shown) return List.of(CompressText.SHOW_FIRST.with());
        if (overlaps()) return List.of(CompressText.TWO_FRAMES.with());
        ServerLevel server = server();
        CompressRegion region = region();
        if (!region.loaded(server)) return List.of(CompressText.NOT_LOADED.with());
        if (server.noSave()) return List.of(CompressText.SAVING_IS_OFF.with());
        if (TrialBubble.busy(server, region)) return List.of(CompressText.ALREADY_TRYING.with());
        List<BlockEntity> machines = region.blockEntities(server).stream().filter(b -> b instanceof ProcessHolder h && h.engine().id() != null).toList();
        if (machines.size() != 1) return List.of(CompressText.PUT_ONE_BACK.with());
        BlockEntity machine = machines.getFirst();
        ProcessEngine engine = ((ProcessHolder) machine).engine();
        if (engine.isUnreadable()) return List.of(CompressText.UNREADABLE.with()); // 残っている材料を返せない
        CompoundTag saved;
        try {
            saved = StructureSnapshot.read(server, engine.id());
        } catch (IOException e) {
            return List.of(CompressText.NO_ORIGINAL.with());
        }
        CompressRegion was = CompressRegion.load(saved);
        if (!was.origin().equals(region.origin()) || !saved.getString("Dimension").equals(server.dimension().location().toString()))
            return List.of(CompressText.OTHER_PLACE.with(CompressRegion.frameFor(was.origin(), front().getOpposite()).toShortString(), saved.getString("Dimension")));
        if (StructureSnapshot.unknown(saved)) return List.of(CompressText.UNKNOWN_BLOCKS.with());
        boolean[] busy = {false};
        region.forEach(p -> busy[0] |= !p.equals(machine.getBlockPos()) && !server.getBlockState(p).isAir());
        if (busy[0]) return List.of(CompressText.CLEAR_FRAME.with());
        if (machine instanceof AdvancedMachineBlockEntity a) StructureSnapshot.setComputer(saved, a.computer(server.registryAccess())); // 名前・プログラム・動いている続きは、今の物を返す
        try {
            FrameCommit.decide(server, saved, engine.id());
        } catch (IOException e) {
            return List.of(CompressText.CANNOT_USE_ORIGINAL.with(String.valueOf(e.getMessage())));
        }
        List<Component> lost = new ArrayList<>();
        List<ItemStack> rest = engine.takeAll(lost);
        String named = ((ProcessHolder) machine).name();
        server.removeBlock(machine.getBlockPos(), false);
        StructureSnapshot.restore(server, List.of(saved));
        FrameCommit.finish(server, region);
        message = new ArrayList<>(List.of(CompressText.RESTORED.with()));
        if (!lost.isEmpty()) message.add(CompressText.LOST.with(CompressText.list(lost)));
        for (Component m : message.reversed()) remember(Event.RESTORED, m);
        failed = false;
        if (name.isEmpty()) name = named; // もう一度圧縮するときに、付け直さなくてよいように
        sync();
        give(rest);
        return List.of();
    }

    private void give(List<ItemStack> stacks) {
        // 枠の中に落とすと、次の試運転と圧縮の邪魔になる。近くの人に渡し、いなければ枠の外に落とす
        ServerPlayer to = near().stream().findFirst().orElse(null);
        BlockPos outside = pos().relative(front());
        for (ItemStack s : stacks) {
            if (to != null) to.getInventory().placeItemBackInInventory(s);
            else Block.popResource(level(), outside, s);
        }
    }

    // ==========================================
    // 見せる
    // ==========================================

    private List<ServerPlayer> near() {
        return server().getPlayers(p -> p.distanceToSqr(pos().getCenter()) < 48 * 48);
    }

    /** コンピューターの OS のシミュレーションのタブに出す内容。 */
    public void state(CompoundTag t) {
        t.putBoolean("Shown", shown);
        t.putString("Phase", phase().name());
        t.putInt("Speed", speed());
        t.putInt("Fast", TrialBubble.FAST);
        t.putString("MachineName", name);
        List<Component> text = new ArrayList<>(running() ? progress : message);
        if (running() && note != null) text.add(note);
        t.put("Text", CompressText.pack(text));
        t.putString("Result", result() == null ? "" : CompressText.pack(result().describe()));
        t.put("In", amounts(running() ? in : Map.of()));
        t.put("Out", amounts(running() ? out : Map.of()));
        ListTag list = new ListTag();
        if (shown) for (ProbePort port : running() ? ports : region().ports(level())) list.add(port.state(region()));
        t.put("Ports", list);
        t.put("History", history());
    }

    private static ListTag amounts(Map<FlowKey, Long> all) {
        ListTag out = new ListTag();
        all.forEach((k, n) -> {
            CompoundTag t = k.shown();
            t.putLong("N", n);
            out.add(t);
        });
        return out;
    }

    /** 1 度に見せる、断った理由の数。 */
    private static final int MAX_TOLD = 4;

    /** 画面か端末から操作したとき。 @return 断った理由（多ければ、初めのいくつかと残りの数）。空なら済んだ */
    public List<Component> act(String action, String value) {
        List<Component> problems = switch (action) {
            case "show" -> show(true);
            case "hide" -> show(false);
            case "start" -> running() ? List.of(CompressText.ALREADY_TRYING.with()) : start();
            case "fast" -> setSpeed(TrialBubble.FAST);
            case "slow" -> setSpeed(1);
            case "stop" -> {
                if (running()) stop(null);
                yield List.of();
            }
            case "name" -> {
                setName(value);
                yield List.of();
            }
            case "compress" -> compress();
            case "undo" -> undo();
            default -> List.of();
        };
        if (problems.isEmpty()) return problems;
        List<Component> told = new ArrayList<>(problems.subList(0, Math.min(MAX_TOLD, problems.size())));
        if (problems.size() > MAX_TOLD) told.add(CompressText.MORE.with(problems.size() - MAX_TOLD));
        if (running()) note = told.getFirst();
        else message = told;
        return told;
    }

    /** 出入口の一覧から操作したとき。 @param value 出入口の場所（{@link BlockPos#asLong}）と、見本の名前 */
    public void port(String action, String value) {
        if (running() || !shown) return;
        String[] words = value.split(" ", 2);
        for (ProbePort port : region().ports(level()))
            if (String.valueOf(port.pos().asLong()).equals(words[0])) port.act(action, words.length > 1 ? words[1] : "");
    }

    /** 端末に出す、今の様子。 */
    public List<Component> report() {
        List<Component> out = new ArrayList<>(running() ? progress : message);
        if (running() && note != null) out.add(note);
        if (result() != null) out.add(result().describe());
        return out;
    }

    private void sync() {
        be.sync();
    }

    /** 描く側で見る、今の様子（枠の色）。 */
    public Phase shownPhase() {
        return clientPhase;
    }

    /** ほかのコンピューターと枠が重なるか。 */
    boolean overlaps() {
        CompressRegion mine = region();
        return shown(level()).stream().anyMatch(b -> b != this && b.region().touches(mine));
    }
}
