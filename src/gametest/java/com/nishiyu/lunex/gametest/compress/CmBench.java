package com.nishiyu.lunex.gametest.compress;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.SimpleMachineBlock;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * SimpleMachine の圧縮の機能: 枠を出す・試運転・圧縮・元に戻す（C2・C3・C5）。SimpleMachine にデータを付けるだけで、ふだんの仕組みは変えない。
 * 枠は、画面の裏側の、隣のチャンク（{@link CmRegion#of}）。試運転は {@link CmBubble} の中で動き、終わると始める前に戻る。途中で読み込み直したら、
 * 測り直す（記録は保存しない）。
 */
public final class CmBench {

    private final SimpleMachineBlockEntity be;
    /** 枠を出しているか。ふつうのコンピューターとして使う人の前に、枠が出ないように、初めは出さない。 */
    private boolean shown;

    private @Nullable CmTrial trial;
    private @Nullable CmBubble bubble;
    /** 枠の時刻。 */
    private long pressedAt, startedAt;
    /** 数え始めたか（始めてから最初の控えまで、少し待つ）。 */
    private boolean begun;
    private String message = "", progress = "";
    private boolean announced, exactAnnounced;
    /** 何倍速で試運転するか。 */
    private int speed = 1;

    private List<CmPort> ports = List.of();
    /** クライアントで、試運転中か。 */
    private boolean clientRunning;

    CmBench(SimpleMachineBlockEntity be) {
        this.be = be;
    }

    static final IAttachmentSerializer<CompoundTag, CmBench> SAVED = new IAttachmentSerializer<>() {
        @Override
        public CmBench read(IAttachmentHolder holder, CompoundTag tag, HolderLookup.Provider reg) {
            CmBench bench = new CmBench((SimpleMachineBlockEntity) holder);
            bench.shown = tag.getBoolean("Shown");
            bench.clientRunning = tag.getBoolean("Running");
            return bench;
        }

        /** クライアントへの更新にも、同じ物が載る。 */
        @Override
        public CompoundTag write(CmBench bench, HolderLookup.Provider reg) {
            CompoundTag tag = new CompoundTag();
            tag.putBoolean("Shown", bench.shown);
            tag.putBoolean("Running", bench.running());
            return tag;
        }
    };

    /** 圧縮に使える SimpleMachine か。メインフレームの部品や、圧縮マシンに組み込んだ物は使えない。 */
    public static @Nullable CmBench of(@Nullable BlockEntity be) {
        return usable(be) ? be.getData(CmPrototype.BENCH) : null;
    }

    private static boolean usable(@Nullable BlockEntity be) {
        return be instanceof SimpleMachineBlockEntity m && be.getType() == ModRegistries.SIMPLE_MACHINE_BE.get() && !m.isMainframeMaster && m.masterPos == null;
    }

    /** 枠を出していれば、その圧縮の機能。 */
    public static @Nullable CmBench shown(@Nullable BlockEntity be) {
        return usable(be) ? be.getExistingData(CmPrototype.BENCH).filter(CmBench::isShown).orElse(null) : null;
    }

    public SimpleMachineBlockEntity machine() {
        return be;
    }

    public BlockPos pos() {
        return be.getBlockPos();
    }

    Level level() {
        return be.getLevel();
    }

    public boolean isShown() {
        return shown;
    }

    private static final List<String> TWO = List.of("同じ所を枠にしている SimpleMachine が、もう 1 つあります。どちらかの枠をしまってください");

    /** 枠を出す・しまう。 @return 断る理由。空なら変えた */
    public List<String> show(boolean on) {
        if (running()) return List.of("試運転の間は変えられません");
        shown = on;
        ChunkPos c = new ChunkPos(region().origin());
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (server().hasChunk(c.x + x, c.z + z)) server().invalidateCapabilities(new ChunkPos(c.x + x, c.z + z));
        message = on ? "青い線の中が枠です。その中に機械を建て、枠の面に Probe を置いてください" : "";
        be.setChanged();
        sync();
        return on && overlaps() ? TWO : List.of();
    }

    /** SimpleMachine の画面のある側（枠での、圧縮マシンの正面になる面）。 */
    Direction front() {
        return be.getBlockState().getValue(SimpleMachineBlock.FACING);
    }

    public CmRegion region() {
        return CmRegion.of(pos(), front().getOpposite());
    }

    /** 壊したか、読み込みから外れたか、データが入れ替わった。 */
    boolean gone() {
        return be.isRemoved() || be.getExistingData(CmPrototype.BENCH).orElse(null) != this;
    }

    public boolean running() {
        return trial != null;
    }

    public @Nullable CmProcess result() {
        return trial == null ? null : trial.result();
    }

    public String message() {
        return message;
    }

    public int speed() {
        return trial == null ? 1 : speed;
    }

    /** @return 断る理由。空なら変えた */
    public List<String> setSpeed(int times) {
        if (!running()) return List.of("試運転の間だけ変えられます");
        if (times > 1 && bubble.joint()) return List.of(JOINT + "ので、等速でしか測れません");
        speed = times;
        return List.of();
    }

    private static final String JOINT = "枠の中に、ワールドと一緒に動く MOD の仕組み（電線や配管など）がある";

    /** 倍速では、一緒に動く仕組みだけが遅れて、機械が実際より遅く測れてしまう。等速にして、初めから数え直す。 */
    void slowDown() {
        speed = 1;
        trial = new CmTrial();
        startedAt = next(bubble.clock());
        announced = exactAnnounced = false;
        tell(Component.literal("[圧縮] " + JOINT + "ので、等速に切り替えて、初めから測り直します").withStyle(ChatFormatting.YELLOW));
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

    /** {@code pos} を枠に入れている SimpleMachine。枠の隣のチャンクにある。 */
    static List<CmBench> around(Level level, BlockPos pos) {
        List<CmBench> out = new ArrayList<>();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            ChunkPos c = new ChunkPos(pos.relative(d, CmRegion.SIZE));
            LevelChunk chunk = level.getChunkSource().getChunkNow(c.x, c.z);
            if (chunk != null) for (BlockEntity be : chunk.getBlockEntities().values()) {
                CmBench b = shown(be);
                if (b != null && b.region().contains(pos)) out.add(b);
            }
        }
        return out;
    }

    /** {@code pos} を枠に入れて試運転しているか。クライアントでも分かる。 */
    static boolean locked(Level level, BlockPos pos) {
        return level.isClientSide ? around(level, pos).stream().anyMatch(f -> f.clientRunning) : CmBubble.at(level, pos) != null;
    }

    // ==========================================
    // 試運転
    // ==========================================

    /** @return 断る理由。空なら始めた */
    public List<String> start() {
        if (!shown) return List.of("先に「枠を出す」を押してください");
        if (overlaps()) return TWO;
        CmRegion region = region();
        if (CmBubble.busy(server(), region)) return List.of("このチャンクでは、もう試運転しています");
        if (!CmBubble.intact(server())) return List.of("ほかの MOD とぶつかっていて、枠の中と外を仕切れません。物が増えるおそれがあるので、試運転は使えません");
        List<String> problems = region.problems(server());
        if (!problems.isEmpty()) return problems;
        bubble = CmBubble.begin(this, region);
        trial = new CmTrial();
        begun = false;
        pressedAt = bubble.clock();
        startedAt = next(pressedAt);
        message = "";
        progress = "試運転を始めました";
        announced = exactAnnounced = false;
        speed = CmBubble.FAST;
        sync();
        return List.of();
    }

    /** {@code now} より後で、控えを取る時刻にそろった最初の tick。 */
    private static long next(long now) {
        return now + Math.floorMod(CmTrial.PHASE - now - 1, CmTrial.STEP) + 1;
    }

    /** やめて、枠の中を始める前に戻す。 */
    public void stop(String why) {
        end();
        message = why;
        sync();
        if (!why.isEmpty()) tell(Component.literal("[圧縮] " + why).withStyle(ChatFormatting.YELLOW));
    }

    private void end() {
        trial = null;
        ports = List.of();
        if (bubble != null) bubble.end();
        bubble = null;
    }

    /** 枠の時計が 1 つ進むたびに、中の機械より先に呼ばれる。 */
    void feed() {
        for (CmPort port : ports) port.tick();
    }

    /** 枠の時計が 1 つ進むたびに、中の側として呼ばれる。 */
    void ticked() {
        long t = bubble.clock() - startedAt;
        if (t < 0) return;
        if (!begun) {
            begun = true;
            region().extinguish(server());
            ports = region().ports(server());
            for (CmPort port : ports) port.beginTrial(region());
        }
        if (t % CmTrial.STEP == 0) point();
        CmProcess result = trial.result();
        if (result != null && (!announced || result.exact() && !exactAnnounced)) {
            announced = true;
            exactAnnounced = result.exact();
            speed = 1;
            String how = "同じ動きのくり返しを " + CmTrial.TIMES + " 回確かめました: ";
            if (!result.exact()) how = "動きが乱数で変わるので、5 分ずつの平均が " + CmTrial.TIMES + " 回そろったところで決めました（少なめに見ています。続けるほど、本当の値に近づきます）: ";
            tell(Component.literal("[圧縮] " + how + result.describe()).withStyle(result.exact() ? ChatFormatting.GREEN : ChatFormatting.AQUA)
                    .append(button(" [圧縮する]", "compress")));
        }
    }

    private void point() {
        Map<CmKey, Long> in = new HashMap<>(), out = new HashMap<>();
        for (CmPort port : ports) {
            Direction face = port.side();
            port.passed.forEach((k, n) -> {
                CmKey.add(port.isInput() ? in : out, k, n);
                trial.passed(k, face, port.isInput());
            });
        }
        long t = bubble.clock() - startedAt;
        trial.point(t, in, out, CmStock.of(server(), region()));
        // 画面の下の 1 行に収める。決まった後は、通った量より、決まった内容を見せる
        String state = trial.result() != null ? trial.result().describe() : "入 " + sum(in) + "、出 " + sum(out) + " ｜ " + trial.problem();
        progress = "試運転 " + t / 20 + " 秒" + (speed > 1 ? "（" + speed + " 倍速）" : "") + " ｜ " + state;
        if (t % (CmTrial.STEP * speed) == 0) // 1 秒に 1 回
            for (ServerPlayer p : near()) if (!CmLock.justSaid(p) && p.containerMenu == p.inventoryMenu) p.displayClientMessage(Component.literal(progress), true);
    }

    /** 種類の違う量は足せないので、アイテムだけを足し、液体と電力はそのまま並べる。 */
    private static String sum(Map<CmKey, Long> m) {
        long items = m.entrySet().stream().filter(e -> e.getKey().isItem()).mapToLong(Map.Entry::getValue).sum();
        List<String> out = new ArrayList<>();
        if (items > 0 || m.isEmpty()) out.add(items + " 個");
        m.forEach((k, n) -> {
            if (!k.isItem()) out.add(k.text(n));
        });
        return String.join("＋", out);
    }

    // ==========================================
    // 圧縮・元に戻す
    // ==========================================

    /** @return 断る理由。空なら圧縮した */
    public List<String> compress() {
        CmProcess process = result();
        if (process == null) return List.of(trial == null ? "先に試運転をしてください" : "まだ測れていません: " + trial.problem());
        ServerLevel server = server();
        CmRegion region = region();
        List<String> problems = region.links(server);
        if (!problems.isEmpty()) return problems;
        end(); // しまうのは、始める前の構造
        SimpleMachineBlockEntity computer = region.computers(server).stream().findFirst().orElse(null);
        UUID id = UUID.randomUUID();
        CompoundTag saved = CmSnapshot.take(server, region);
        CompoundTag look = CmSnapshot.look(server, region, saved);
        CompoundTag inside = computer == null ? null : computer.saveWithoutMetadata(server.registryAccess()).copy();
        try {
            CmSnapshot.write(server, id, saved);
        } catch (IOException e) {
            Lunex.LOGGER.error("元の構造を書けませんでした", e);
            sync();
            return List.of("元の構造をファイルに書けませんでした: " + e.getMessage());
        }
        CmSnapshot.clear(server, region);
        // 消したときに出たアイテムは、しまった構造の中身と二重になる
        for (Entity e : region.entities(server)) {
            Lunex.LOGGER.warn("圧縮で出たエンティティを消しました: {}", e);
            e.discard();
        }
        // コンピューターが入っていれば、その続きを引き継ぐ AdvancedMachine になる
        server.setBlockAndUpdate(region.output(), (inside == null ? CmPrototype.MACHINE : CmPrototype.ADVANCED).get().defaultBlockState());
        BlockEntity made = server.getBlockEntity(region.output());
        if (made instanceof CmAdvancedBlockEntity a) a.install(inside);
        if (made instanceof CmHolder h) {
            h.engine().init(id, process, look, front());
            CmMachineBlock.connect(server, region.output());
        }
        message = inside == null ? "圧縮しました" : "圧縮しました。コンピューターが入っているので、AdvancedMachine になりました";
        sync();
        return List.of();
    }

    /** @return 断る理由。空なら戻した */
    public List<String> undo() {
        if (!shown) return List.of("先に「枠を出す」を押してください");
        if (running()) return List.of("試運転の間は戻せません");
        if (overlaps()) return TWO;
        ServerLevel server = server();
        CmRegion region = region();
        List<BlockEntity> machines = server.getChunkAt(region.origin()).getBlockEntities().values().stream()
                .filter(b -> b instanceof CmHolder h && h.engine().id() != null && region.contains(b.getBlockPos())).toList();
        if (machines.size() != 1) return List.of("戻したい圧縮マシンを、枠の中に 1 つだけ置いてください");
        BlockEntity machine = machines.getFirst();
        CmEngine engine = ((CmHolder) machine).engine();
        CompoundTag saved;
        try {
            saved = CmSnapshot.read(server, engine.id());
        } catch (IOException e) {
            return List.of("元の構造を読めません（もう戻した物か、別のワールドの物です）");
        }
        if (saved.getLong("Origin") != region.origin().asLong() || !saved.getString("Dimension").equals(server.dimension().location().toString()))
            return List.of("圧縮したのと同じ場所でだけ戻せます: " + BlockPos.of(saved.getLong("Origin")).toShortString());
        if (CmSnapshot.unknown(saved)) return List.of("知らないブロックがあります（MOD を抜いていませんか）");
        boolean[] busy = {false};
        region.forEach(p -> busy[0] |= !p.equals(machine.getBlockPos()) && !server.getBlockState(p).isAir());
        if (busy[0]) return List.of("枠の中を、圧縮マシンのほかは空けてください");
        try {
            CmSnapshot.markUsed(server, engine.id());
        } catch (IOException e) {
            return List.of("元の構造のファイルを使えません: " + e.getMessage());
        }
        List<String> lost = new ArrayList<>();
        List<ItemStack> rest = engine.takeAll(lost);
        if (machine instanceof CmAdvancedBlockEntity a) CmSnapshot.setComputer(saved, a.computer(server.registryAccess())); // 名前・プログラム・動いている続きは、今の物を返す
        server.removeBlock(machine.getBlockPos(), false);
        CmSnapshot.restore(server, region, saved);
        message = "元に戻しました";
        sync();
        give(rest);
        if (!lost.isEmpty()) tell(Component.literal("[圧縮] 圧縮マシンに残っていた液体と電力は、手に持てないので捨てました: " + String.join("、", lost)).withStyle(ChatFormatting.YELLOW));
        return List.of();
    }

    private void give(List<ItemStack> stacks) {
        // 枠の中に落とすと、次の試運転と圧縮の邪魔になる。近くの人に渡し、いなければ枠の外に落とす
        ServerPlayer to = near().stream().findFirst().orElse(null);
        BlockPos outside = region().origin().offset(-2, 1, -2);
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

    private void tell(Component c) {
        for (ServerPlayer p : near()) p.sendSystemMessage(c);
    }

    private MutableComponent button(String label, String action) {
        String at = pos().getX() + " " + pos().getY() + " " + pos().getZ();
        return Component.literal(label).withStyle(s -> s.withColor(ChatFormatting.AQUA).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/cm0 " + action + " " + at)));
    }

    /** SimpleMachine の画面の横に出す内容。 */
    CompoundTag state() {
        CompoundTag t = new CompoundTag();
        t.putBoolean("Shown", shown);
        t.putBoolean("Running", running());
        t.putBoolean("Ready", result() != null);
        t.putInt("Speed", speed());
        t.putString("Text", running() ? progress : message);
        return t;
    }

    /** 画面から押したとき。断った理由は、画面に残す。 */
    void act(ServerPlayer player, String action) {
        List<String> problems = switch (action) {
            case "show" -> show(true);
            case "hide" -> show(false);
            case "start" -> start();
            case "fast" -> setSpeed(CmBubble.FAST);
            case "slow" -> setSpeed(1);
            case "stop" -> {
                stop("");
                yield List.of();
            }
            case "compress" -> compress();
            case "undo" -> undo();
            default -> action.startsWith("sample ") ? CmSamples.build(action.substring(7), this, player) : List.of();
        };
        if (problems.isEmpty()) return;
        if (!running()) message = String.join(" ／ ", problems.subList(0, Math.min(3, problems.size()))) + (problems.size() > 3 ? " ／ ほか " + (problems.size() - 3) + " 件" : "");
        for (String p : problems) player.sendSystemMessage(Component.literal("・" + p).withStyle(ChatFormatting.RED));
    }

    private void sync() {
        be.sync();
    }

    /** 描く側で、試運転中か（枠の色を変える）。 */
    public boolean shownRunning() {
        return clientRunning;
    }

    /** ほかの SimpleMachine と枠が重なるか。どれも 1 つのチャンクと同じ広さなので、下の端か上の端が、必ずもう一方に入る。 */
    boolean overlaps() {
        BlockPos low = region().origin();
        List<CmBench> all = around(level(), low);
        all.addAll(around(level(), low.above(CmRegion.SIZE - 1)));
        return all.stream().anyMatch(f -> f != this);
    }
}
