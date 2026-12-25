package com.nishiyu.lunex.machine.compress;

import com.google.common.collect.MapMaker;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.AdvancedMachineBlockEntity;
import com.nishiyu.lunex.common.block.CompressedMachineBlock;
import com.nishiyu.lunex.common.block.SimpleMachineBlock;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * SimpleMachine の圧縮の機能: 枠を出す・試運転・圧縮・元に戻す（C2・C3・C5）。SimpleMachine にデータを付けるだけで、ふだんの仕組みは変えない。
 * 枠は、背中の側に、1 マス空けて出る（{@link CompressRegion#of}）。試運転は {@link TrialBubble} の中で動き、終わると始める前に戻る。途中で読み込み直したら、
 * 測り直す（記録は保存しない）。
 */
public final class CompressBench {

    private final SimpleMachineBlockEntity be;
    /** 枠を出しているか。ふつうのコンピューターとして使う人の前に、枠が出ないように、初めは出さない。 */
    private boolean shown;

    private @Nullable TrialMeter trial;
    private @Nullable TrialBubble bubble;
    /** 枠の時刻。 */
    private long pressedAt, startedAt;
    /** 数え始めたか（始めてから最初の控えまで、少し待つ）。 */
    private boolean begun;
    /** 画面に出す文（{@code progress} は試運転の間）。 */
    private List<Component> message = List.of(), progress = List.of();
    private boolean announced, exactAnnounced;
    /** 何倍速で試運転するか。 */
    private int speed = 1;

    private List<ProbePort> ports = List.of();
    /** クライアントで、試運転中か。 */
    private boolean clientRunning;

    /** いまある物。枠はどこにでも出せるので、「この位置を枠に入れている SimpleMachine」を、まわりのブロックを調べずに答えられるようにする。 */
    private static final Set<CompressBench> ALL = Collections.newSetFromMap(new MapMaker().weakKeys().makeMap());

    public CompressBench(SimpleMachineBlockEntity be) {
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
            CompressBench bench = new CompressBench((SimpleMachineBlockEntity) holder);
            bench.shown = tag.getBoolean("Shown");
            bench.clientRunning = tag.getBoolean("Running");
            return bench;
        }

        /** クライアントへの更新にも、同じ物が載る。 */
        @Override
        public CompoundTag write(CompressBench bench, HolderLookup.Provider reg) {
            CompoundTag tag = new CompoundTag();
            tag.putBoolean("Shown", bench.shown);
            tag.putBoolean("Running", bench.running());
            return tag;
        }
    };

    /** 圧縮に使える SimpleMachine か。メインフレームの部品や、圧縮マシンに組み込んだ物は使えない。 */
    public static @Nullable CompressBench of(@Nullable BlockEntity be) {
        return usable(be) ? be.getData(ModRegistries.COMPRESS_BENCH) : null;
    }

    private static boolean usable(@Nullable BlockEntity be) {
        return be instanceof SimpleMachineBlockEntity m && be.getType() == ModRegistries.SIMPLE_MACHINE_BE.get() && !m.isMainframeMaster && m.masterPos == null;
    }

    /** 枠を出していれば、その圧縮の機能。 */
    public static @Nullable CompressBench shown(@Nullable BlockEntity be) {
        return usable(be) ? be.getExistingData(ModRegistries.COMPRESS_BENCH).filter(CompressBench::isShown).orElse(null) : null;
    }

    public SimpleMachineBlockEntity machine() {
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
        shown = on;
        for (ChunkPos c : region().chunks(16)) if (server().hasChunk(c.x, c.z)) server().invalidateCapabilities(c);
        message = on ? List.of(CompressText.FRAME_SHOWN.with()) : List.of();
        be.setChanged();
        sync();
        return on && overlaps() ? List.of(CompressText.TWO_FRAMES.with()) : List.of();
    }

    /** SimpleMachine の画面のある側（枠での、圧縮マシンの正面になる面）。 */
    Direction front() {
        return be.getBlockState().getValue(SimpleMachineBlock.FACING);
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

    public @Nullable MachineProcess result() {
        return trial == null ? null : trial.result();
    }

    public List<Component> message() {
        return message;
    }

    public int speed() {
        return trial == null ? 1 : speed;
    }

    /** @return 断る理由。空なら変えた */
    public List<Component> setSpeed(int times) {
        if (!running()) return List.of(CompressText.ONLY_DURING_TRIAL.with());
        if (times > 1 && bubble.joint()) return List.of(CompressText.JOINT_ONLY_NORMAL.with());
        speed = times;
        return List.of();
    }

    /** 倍速では、一緒に動く仕組みだけが遅れて、機械が実際より遅く測れてしまう。等速にして、初めから数え直す。 */
    void slowDown() {
        speed = 1;
        trial = new TrialMeter();
        startedAt = next(bubble.clock());
        announced = exactAnnounced = false;
        tell(CompressText.JOINT_SLOWED.with(), ChatFormatting.YELLOW);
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

    /** {@code pos} を枠に入れている SimpleMachine。 */
    static List<CompressBench> around(Level level, BlockPos pos) {
        return shown(level).stream().filter(b -> b.region().contains(pos)).toList();
    }

    /** {@code pos} を枠に入れて試運転しているか。クライアントでも分かる。 */
    static boolean locked(Level level, BlockPos pos) {
        return level.isClientSide ? around(level, pos).stream().anyMatch(f -> f.clientRunning) : TrialBubble.at(level, pos) != null;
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
        announced = exactAnnounced = false;
        speed = TrialBubble.FAST;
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
        sync();
        if (why != null) tell(why, ChatFormatting.YELLOW);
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
            tell((result.exact() ? CompressText.REPEAT_FOUND : CompressText.MEAN_FOUND).with(TrialMeter.TIMES, result.describe()), result.exact() ? ChatFormatting.GREEN : ChatFormatting.AQUA);
            tell(CompressText.PRESS_COMPRESS.with(), ChatFormatting.AQUA);
        }
    }

    private void point() {
        Map<FlowKey, Long> in = new HashMap<>(), out = new HashMap<>();
        for (ProbePort port : ports) {
            Direction face = port.side();
            port.passed.forEach((k, n) -> {
                FlowKey.add(port.isInput() ? in : out, k, n);
                trial.passed(k, face, port.isInput());
            });
        }
        long t = bubble.clock() - startedAt;
        trial.point(t, in, out, TrialStock.of(server(), region()));
        // 画面の下の 1 行に収める。決まった後は、通った量より、決まった内容を見せる
        List<Component> now = new ArrayList<>();
        now.add(speed > 1 ? CompressText.PROGRESS_FAST.with(t / 20, speed) : CompressText.PROGRESS.with(t / 20));
        now.addAll(trial.result() != null ? List.of(trial.result().describe()) : List.of(CompressText.IN_OUT.with(sum(in), sum(out)), trial.problem()));
        progress = now;
        if (t % (TrialMeter.STEP * speed) == 0) // 1 秒に 1 回
            for (ServerPlayer p : near()) if (!TrialLock.justSaid(p) && p.containerMenu == p.inventoryMenu) p.displayClientMessage(ComponentUtils.formatList(progress, Component.literal(" | "), c -> c), true);
    }

    /** 種類の違う量は足せないので、アイテムだけを足し、液体と電力はそのまま並べる。 */
    private static Component sum(Map<FlowKey, Long> m) {
        long items = m.entrySet().stream().filter(e -> e.getKey().isItem()).mapToLong(Map.Entry::getValue).sum();
        List<Component> out = new ArrayList<>();
        if (items > 0 || m.isEmpty()) out.add(CompressText.ITEMS.with(items));
        m.forEach((k, n) -> {
            if (!k.isItem()) out.add(k.text(n));
        });
        return ComponentUtils.formatList(out, Component.literal(" + "), c -> c);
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
        SimpleMachineBlockEntity computer = region.computers(server).stream().findFirst().orElse(null);
        UUID id = UUID.randomUUID();
        CompoundTag saved = StructureSnapshot.take(server, region);
        CompoundTag inside = computer == null ? null : computer.saveWithoutMetadata(server.registryAccess()).copy();
        String look;
        try {
            StructureSnapshot.write(server, id, saved);
            look = LookStore.put(server.getServer(), StructureSnapshot.look(server, region, saved));
        } catch (IOException e) {
            Lunex.LOGGER.error("Compress: the original build cannot be written", e);
            sync();
            return List.of(CompressText.CANNOT_SAVE.with(String.valueOf(e.getMessage())));
        }
        StructureSnapshot.clear(server, region);
        // 消したときに出たアイテムは、しまった構造の中身と二重になる
        for (Entity e : region.entities(server)) {
            Lunex.LOGGER.warn("Compress: removed an entity that came out while clearing the frame: {}", e);
            e.discard();
        }
        // コンピューターが入っていれば、その続きを引き継ぐ AdvancedMachine になる
        server.setBlockAndUpdate(region.output(), (inside == null ? ModRegistries.COMPRESSED_MACHINE : ModRegistries.ADVANCED_MACHINE).get().defaultBlockState());
        BlockEntity made = server.getBlockEntity(region.output());
        if (made instanceof AdvancedMachineBlockEntity a) a.install(inside);
        if (made instanceof ProcessHolder h) {
            h.engine().init(id, process, look, front());
            CompressedMachineBlock.connect(server, region.output());
        }
        try {
            FrameCommit.decide(server, StructureSnapshot.take(server, region), null);
        } catch (IOException e) {
            Lunex.LOGGER.error("Compress: the result cannot be written", e);
            StructureSnapshot.clear(server, region);
            StructureSnapshot.restore(server, List.of(saved));
            sync();
            return List.of(CompressText.CANNOT_SAVE.with(String.valueOf(e.getMessage())));
        }
        FrameCommit.finish(server, region);
        message = inside == null ? List.of(CompressText.COMPRESSED.with()) : List.of(CompressText.COMPRESSED_ADVANCED.with(), CompressText.CARRY.with());
        sync();
        return List.of();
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
        server.removeBlock(machine.getBlockPos(), false);
        StructureSnapshot.restore(server, List.of(saved));
        FrameCommit.finish(server, region);
        message = List.of(CompressText.RESTORED.with());
        sync();
        give(rest);
        if (!lost.isEmpty()) tell(CompressText.LOST.with(CompressText.list(lost)), ChatFormatting.YELLOW);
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

    private void tell(Component text, ChatFormatting color) {
        for (ServerPlayer p : near()) p.sendSystemMessage(CompressText.CHAT.with(text).withStyle(color));
    }

    /** SimpleMachine の画面の横に出す内容。 */
    CompoundTag state() {
        CompoundTag t = new CompoundTag();
        t.putBoolean("Shown", shown);
        t.putBoolean("Running", running());
        t.putBoolean("Ready", result() != null);
        t.putInt("Speed", speed());
        t.put("Text", CompressText.pack(running() ? progress : message));
        return t;
    }

    /** 1 度に見せる、断った理由の数。 */
    private static final int MAX_TOLD = 4;

    /** 画面から押したとき。断った理由は、画面に残す。 */
    void act(ServerPlayer player, String action) {
        List<Component> problems = switch (action) {
            case "show" -> show(true);
            case "hide" -> show(false);
            case "start" -> start();
            case "fast" -> setSpeed(TrialBubble.FAST);
            case "slow" -> setSpeed(1);
            case "stop" -> {
                stop(null);
                yield List.of();
            }
            case "compress" -> compress();
            case "undo" -> undo();
            default -> List.of();
        };
        if (problems.isEmpty()) return;
        List<Component> told = new ArrayList<>(problems.subList(0, Math.min(MAX_TOLD, problems.size())));
        if (problems.size() > MAX_TOLD) told.add(CompressText.MORE.with(problems.size() - MAX_TOLD));
        if (!running()) message = told;
        for (Component p : told) player.sendSystemMessage(CompressText.CHAT.with(p).withStyle(ChatFormatting.RED));
    }

    private void sync() {
        be.sync();
    }

    /** 描く側で、試運転中か（枠の色を変える）。 */
    public boolean shownRunning() {
        return clientRunning;
    }

    /** ほかの SimpleMachine と枠が重なるか。 */
    boolean overlaps() {
        CompressRegion mine = region();
        return shown(level()).stream().anyMatch(b -> b != this && b.region().touches(mine));
    }
}
