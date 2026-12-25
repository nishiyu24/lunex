package com.nishiyu.lunex.gametest.compress;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.gametest.LunexGameTestMod;
import com.nishiyu.lunex.machine.menu.MachineMenus.SimpleMachineMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SpreadingSnowyDirtBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.ticks.SerializableTickContainer;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.PistonEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * 試運転している枠。建てた場所のまま、<b>専用の時計</b>で動き、外とは<b>仕切られている</b>（C3）。
 *
 * <ul>
 * <li><b>時計</b>: 枠の中のブロック（予約された tick・乱数の tick・ピストンなどのイベント・BE）と、枠で生まれたエンティティだけを、1 tick の間に
 *     何回か動かす。その間だけ、ゲーム時刻も枠の時刻に見せる。外の時間は進まない</li>
 * <li><b>仕切り</b>: 中が動いている間は中だけ、外が動いている間は外だけが見える。ブロックを変えること、BE・入れ物・エンティティを見ることが、
 *     境目を越えない。材料は見本からいくらでも出すので、1 つでも外へ出ると、物が増えてしまう</li>
 * <li><b>巻き戻し</b>: 終わると、始める前の構造に戻す。始める前の構造は、チャンクの保存に付けておく。途中で落ちても、次に読み込んだときに戻る</li>
 * </ul>
 */
public final class CmBubble {

    /** 始めたときの速さ。 */
    public static final int FAST = 10;
    /** 1 tick の間に、枠を動かすのに使ってよい時間（ナノ秒）。超えたら、その tick は出せた分だけにする。 */
    private static final long BUDGET = 25_000_000;
    /** 枠で生まれたエンティティの印。保存されたら、次に読み込むときに捨てる。 */
    private static final String MARK = "lunex_cm_trial";

    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS = DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, LunexGameTestMod.MODID);
    /** 始める前の構造。これの付いたチャンクは、試運転の途中で保存された。 */
    private static final Supplier<AttachmentType<CompoundTag>> BEFORE = ATTACHMENTS.register("cm_trial", () -> AttachmentType.builder(() -> new CompoundTag()).serialize(CompoundTag.CODEC).build());

    /** 仕切りの向こうのエンティティに、しばらく持たせる当たり判定の箱。どこにも触れないので、探されても見つからない。 */
    private static final AABB NOWHERE = new AABB(0, -1e6, 0, 0, -1e6, 0);
    /** 枠の外で、中から見えなくするエンティティを探す広さ。 */
    private static final int NEAR = 32;

    private static volatile List<CmBubble> all = List.of();
    /** 仕切りを調べる必要があるか。ほとんどいつも {@code false} なので、割り込みは、これだけを見て抜ける。 */
    private static volatile boolean active;
    /** いま中を動かしている（か、中を読んでいる）枠。サーバーのスレッドだけが使う。 */
    private static @Nullable CmBubble current;
    /** クライアントへ送る変化を集めている間。中も外も見える。 */
    private static boolean sending;
    /**
     * サーバーかワールドの tick のイベントの間（重なる深さ）。MOD は、電線や配管の網を、ここでまとめて動かす。枠の中の網も、この時に中を読むので、
     * 仕切らない。外の網は、まわりの 1 マスが空いているので、中には届かない。
     */
    private static int together;

    private final ServerLevel level;
    private final CmRegion region;
    private final CompoundTag before;
    /** 読み込んだときに見つけた、やりかけの枠なら {@code null}。 */
    private final @Nullable CmBench frame;
    private final Set<Entity> entities = new LinkedHashSet<>();
    /** 外が動いている間の、枠で生まれたエンティティの本当の箱。 */
    private final Map<Entity, AABB> boxes = new HashMap<>();
    private final List<TickingBlockEntity> tickers = new ArrayList<>();
    private final List<BlockEntity> fresh = new ArrayList<>();
    private final List<BlockEventData> events = new ArrayList<>();
    private long clock;
    /** 枠の中に、ワールドと一緒に動く MOD の仕組みがあるか。倍速にすると、そこだけが遅れる。 */
    private boolean joint;
    private String quit = "";

    private CmBubble(ServerLevel level, CmRegion region, CompoundTag before, @Nullable CmBench frame) {
        this.level = level;
        this.region = region;
        this.before = before;
        this.frame = frame;
        this.clock = level.getGameTime();
    }

    static void register(IEventBus modBus, IEventBus bus) {
        ATTACHMENTS.register(modBus);
        modBus.addListener((FMLLoadCompleteEvent e) -> e.enqueueWork(CmBubble::wall));
        together(bus, LevelTickEvent.Pre.class);
        together(bus, LevelTickEvent.Post.class);
        together(bus, ServerTickEvent.Pre.class);
        together(bus, ServerTickEvent.Post.class);
        bus.addListener((LevelTickEvent.Pre e) -> {
            for (CmBubble b : all) if (b.level == e.getLevel()) b.serverTick();
        });
        bus.addListener(EventPriority.LOWEST, CmBubble::join);
        bus.addListener((EntityTickEvent.Pre e) -> {
            if (e.getEntity().level().isClientSide || current != null || !hidden(e.getEntity())) return;
            e.setCanceled(true); // 枠の時計で動かす
            e.getEntity().tickCount--;
        });
        bus.addListener((ExplosionEvent.Detonate e) -> e.getAffectedBlocks().removeIf(p -> across(e.getLevel(), p)));
        bus.addListener(CmBubble::piston);
        // 壊すときは、ブロックが消えるより先に物が落ちる
        bus.addListener(EventPriority.HIGHEST, (BlockDropsEvent e) -> {
            if (across(e.getLevel(), e.getPos())) e.setCanceled(true);
        });
        bus.addListener((ChunkEvent.Load e) -> {
            if (!(e.getLevel() instanceof ServerLevel level) || !(e.getChunk() instanceof LevelChunk chunk) || !chunk.hasData(BEFORE)) return;
            CompoundTag before = chunk.getData(BEFORE);
            BlockPos origin = BlockPos.of(before.getLong("Origin"));
            add(new CmBubble(level, new CmRegion(origin, origin), before, null));
        });
        // 途中のまま保存される。次に読み込んだときに戻す
        bus.addListener((ChunkEvent.Unload e) -> {
            for (CmBubble b : all) {
                if (b.level != e.getLevel() || !b.chunkPos().equals(e.getChunk().getPos())) continue;
                remove(b);
                if (b.frame != null && !b.frame.gone()) b.frame.stop("枠の中が読み込まれなくなったので、試運転をやめました");
            }
        });
        bus.addListener((ServerStoppingEvent e) -> all.forEach(CmBubble::end));
        bus.addListener((ServerStoppedEvent e) -> {
            set(List.of());
            together = 0;
        });
    }

    private static <E extends Event> void together(IEventBus bus, Class<E> event) {
        bus.addListener(EventPriority.HIGHEST, false, event, e -> {
            if (server(e)) together++;
        });
        bus.addListener(EventPriority.LOWEST, true, event, e -> {
            if (server(e) && together > 0) together--;
        });
    }

    /** 1 人用のワールドでは、クライアントのワールドも、別のスレッドで同じイベントを出す。 */
    private static boolean server(Event e) {
        return !(e instanceof LevelTickEvent t) || !t.getLevel().isClientSide;
    }

    /** 失敗しても、ゲームは止めない。試運転だけを断る（{@link #intact}）。 */
    private static void wall() {
        try {
            CmInternals.wallCapabilities();
        } catch (LinkageError | RuntimeException e) {
            Lunex.LOGGER.error("[CM-0] 入れ物の口を仕切れません", e);
        }
    }

    private static void set(List<CmBubble> now) {
        all = List.copyOf(now);
        active = !now.isEmpty();
    }

    private static void add(CmBubble b) {
        List<CmBubble> now = new ArrayList<>(all);
        now.add(b);
        set(now);
    }

    private static void remove(CmBubble b) {
        set(all.stream().filter(x -> x != b).toList());
    }

    // ==========================================
    // 始める・終える
    // ==========================================

    static boolean busy(ServerLevel level, CmRegion region) {
        return all.stream().anyMatch(b -> b.level == level && b.chunkPos().equals(new ChunkPos(region.origin())));
    }

    static CmBubble begin(CmBench frame, CmRegion region) {
        ServerLevel level = (ServerLevel) frame.level();
        // 開いたままの入れ物から、仮の材料を取れてしまう。試運転を操作している画面は、開いたままにする
        for (ServerPlayer p : level.players()) {
            boolean own = p.containerMenu instanceof SimpleMachineMenu m && m.blockPos.equals(frame.pos());
            if (p.containerMenu != p.inventoryMenu && !own && region.box().inflate(16).contains(p.position())) p.closeContainer();
        }
        CmBubble b = new CmBubble(level, region, CmSnapshot.take(level, region), frame);
        // 中のコンピューターは止める。プログラムはワールドの側で動くので、戻した後に二重に動いてしまう。続きは、控えた構造と一緒に戻る
        for (SimpleMachineBlockEntity m : region.computers(level)) m.getCore().dispose();
        b.chunk().setData(BEFORE, b.before);
        b.chunk().setUnsaved(true);
        add(b);
        b.forget();
        return b;
    }

    /** 始める前の構造に戻す。試運転の間に中で起きたことは、何も残らない。 */
    void end() {
        if (!all.contains(this)) return;
        run(() -> {
            CmSnapshot.clear(level, region);
            CmSnapshot.restore(level, region, before);
        });
        List.copyOf(entities).forEach(Entity::discard);
        for (TickingBlockEntity t : tickers) if (!t.isRemoved()) level.addBlockEntityTicker(t);
        chunk().removeData(BEFORE);
        chunk().setUnsaved(true);
        remove(this);
        forget();
    }

    /** 入れ物の口を覚えている物に、尋ね直させる。境目を越えて覚えていると、仕切っても通じてしまう。 */
    private void forget() {
        ChunkPos c = chunkPos();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) if (level.hasChunk(c.x + x, c.z + z)) level.invalidateCapabilities(new ChunkPos(c.x + x, c.z + z));
    }

    private ChunkPos chunkPos() {
        return new ChunkPos(region.origin());
    }

    private LevelChunk chunk() {
        return level.getChunkAt(region.origin());
    }

    CmRegion region() {
        return region;
    }

    boolean running() {
        return all.contains(this);
    }

    long clock() {
        return clock;
    }

    /** この tick が終わったらやめる。 */
    void quit(String why) {
        if (quit.isEmpty()) quit = why;
    }

    // ==========================================
    // 仕切り
    // ==========================================

    static @Nullable CmBubble at(Level level, BlockPos pos) {
        for (CmBubble b : all) if (b.level == level && b.region.contains(pos)) return b;
        return null;
    }

    /** いま動いている側から見て、{@code pos} は仕切りの向こうか。 */
    private static boolean across(Level level, BlockPos pos) {
        return active && !level.isClientSide && !sending && level.getServer().isSameThread() && at(level, pos) != current;
    }

    /** {@code pos} の中身を見せないか。 */
    static boolean hidden(Level level, BlockPos pos) {
        if (!across(level, pos)) return false;
        if (together == 0 || current != null) return true;
        at(level, pos).joint = true;
        return false;
    }

    /** 枠の中に、ワールドと一緒に動く MOD の仕組みがあるか。 */
    boolean joint() {
        return joint;
    }

    static boolean hidden(Entity e) {
        if (current != null) return !current.entities.contains(e);
        for (CmBubble b : all) if (b.entities.contains(e)) return true;
        return false;
    }

    // ---- Mixin から呼ばれる

    private static final int SET = 1, READ = 2, REMOVE = 4;
    /** 割り込みが届いているかを試している間、どれが届いたか。試していなければ -1 */
    private static int probed = -1;

    /** 3 つの割り込みが、すべて届くか。ほかの MOD とぶつかって外れていたら、物が増えうるので、試運転を始めさせない。 */
    static boolean intact(ServerLevel level) {
        BlockPos sky = new BlockPos(0, level.getMaxBuildHeight() + 1, 0); // 届かなくても、何も起きない所
        boolean before = active;
        probed = 0;
        active = true;
        try {
            level.setBlock(sky, Blocks.AIR.defaultBlockState(), 0, 0);
            level.getBlockEntity(sky);
            level.removeBlockEntity(sky);
            return probed == (SET | READ | REMOVE) && CmInternals.walled();
        } catch (LinkageError | IllegalStateException e) { // 触るつもりの所が、なくなっていた
            Lunex.LOGGER.error("[CM-0] 枠を仕切れません", e);
            return false;
        } finally {
            probed = -1;
            active = before;
        }
    }

    private static boolean probing(Level level, int hook) {
        if (probed < 0 || level.isClientSide || !level.getServer().isSameThread()) return false;
        probed |= hook;
        return true;
    }

    /** {@code setBlock} を断るか。中の機械が外のブロックを変えようとしたら、試運転もやめる。掘っても減らない鉱石や、外のランプを使えてしまう。 */
    public static boolean stopsSet(Level level, BlockPos pos, BlockState now, int recursion) {
        if (!active) return false;
        if (probing(level, SET)) return true;
        if (!across(level, pos)) return false;
        // 隣の形が変わったのに合わせるだけの変化（塀のつながりなど）は、上限が 1 つ減って届く。土に草が広がるのも、ただ断る
        if (current != null && recursion >= 512 && !(now.getBlock() instanceof SpreadingSnowyDirtBlock)) {
            BlockState old = level.getBlockState(pos);
            if (!old.isAir() && !(old.getBlock() instanceof LiquidBlock)) current.quit("枠の中の機械が、枠の外の " + name(old, pos) + " を変えようとしたので、試運転をやめました（出口は Probe だけです）");
        }
        return true;
    }

    /** {@code getBlockEntity} を断るか。まわりの 1 マスに BE はないので、中から外の BE に届くのは、離れた所とつながる物だけ。 */
    public static boolean stopsRead(Level level, BlockPos pos) {
        if (!active) return false;
        if (probing(level, READ)) return true;
        if (!hidden(level, pos)) return false;
        LevelChunk chunk = current == null || !current.quit.isEmpty() ? null : current.level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
        if (chunk != null && chunk.getBlockEntities().containsKey(pos)) current.quit("枠の中の機械が、枠の外の " + name(chunk.getBlockState(pos), pos) + " とつながっているので、試運転をやめました（出口は Probe だけです）");
        return true;
    }

    /** {@code removeBlockEntity} を断るか。Create は、動く構造物にするとき、ブロックより先に BE を外す。 */
    public static boolean stopsRemove(Level level, BlockPos pos) {
        return active && (probing(level, REMOVE) || across(level, pos));
    }

    private static String name(BlockState s, BlockPos pos) {
        return s.getBlock().getName().getString() + "（" + pos.toShortString() + "）";
    }

    // ---- 側を切り替える

    /** 枠の中の側として動かす。その間は、中の物だけが当たり判定を持つ。 */
    <T> T call(Supplier<T> action) {
        if (current == this) return action.get();
        CmBubble back = current;
        Map<Entity, AABB> outer = new HashMap<>();
        for (Entity e : level.getEntities((Entity) null, region.box().inflate(NEAR), e -> true)) outer.put(e, e.getBoundingBox());
        outer.keySet().forEach(e -> e.setBoundingBox(NOWHERE));
        boxes.forEach(Entity::setBoundingBox);
        current = this;
        try {
            return action.get();
        } finally {
            current = back;
            boxes.clear();
            for (Entity e : entities) boxes.put(e, e.getBoundingBox());
            boxes.keySet().forEach(e -> e.setBoundingBox(NOWHERE));
            outer.forEach(Entity::setBoundingBox);
            send();
        }
    }

    /** 中で変わった分をクライアントへ送る。いつもの送り出しは外の側で動くので、中の BE が見えない。 */
    private void send() {
        ChunkHolder holder = level.getChunkSource().chunkMap.getVisibleChunkIfPresent(chunkPos().toLong());
        LevelChunk chunk = level.getChunkSource().getChunkNow(chunkPos().x, chunkPos().z);
        if (holder == null || chunk == null || !all.contains(this)) return;
        sending = true;
        try {
            holder.broadcastChanges(chunk);
        } finally {
            sending = false;
        }
    }

    void run(Runnable action) {
        call(() -> {
            action.run();
            return null;
        });
    }

    /** {@code pos} が試運転している枠の中なら、中の側として動かす。 */
    static <T> T inside(Level level, BlockPos pos, Supplier<T> action) {
        CmBubble b = level.isClientSide ? null : at(level, pos);
        return b == null ? action.get() : b.call(action);
    }

    private static void join(EntityJoinLevelEvent e) {
        if (e.getLevel().isClientSide()) return;
        CompoundTag data = e.getEntity().getPersistentData();
        if (e.loadedFromDisk()) {
            if (data.getBoolean(MARK)) e.setCanceled(true);
        } else if (!(e.getEntity() instanceof Player)) {
            CmBubble in = current != null ? current : together > 0 ? at(e.getLevel(), e.getEntity().blockPosition()) : null;
            if (in == null) return;
            data.putBoolean(MARK, true);
            if (in.level != e.getLevel()) e.setCanceled(true);
            else if (in.entities.add(e.getEntity()) && current == null) {
                in.boxes.put(e.getEntity(), e.getEntity().getBoundingBox());
                e.getEntity().setBoundingBox(NOWHERE);
            }
        }
    }

    /**
     * ピストンが境目を越えて押し引きすると、片方だけが変わって、ブロックが増えるか消える。動くブロックを自分でたどる。
     * イベントの {@code getStructureHelper} は、縮むときは、まだある頭に当たって「動かせない」と答える。
     */
    private static void piston(PistonEvent.Pre e) {
        if (!(e.getLevel() instanceof ServerLevel level) || !active) return;
        boolean push = e.getPistonMoveType().isExtend;
        Direction to = push ? e.getDirection() : e.getDirection().getOpposite();
        Set<BlockPos> seen = new HashSet<>(Set.of(e.getPos(), e.getFaceOffsetPos()));
        Deque<BlockPos> next = new ArrayDeque<>(List.of(e.getPos().relative(e.getDirection(), push ? 1 : 2)));
        while (!next.isEmpty() && seen.size() < 200) { // 1 度に動くのは 12 個まで
            BlockPos p = next.poll();
            if (across(level, p)) {
                e.setCanceled(true);
                return;
            }
            BlockState s = level.getBlockState(p);
            if (s.isAir()) continue;
            for (Direction d : s.isStickyBlock() ? Direction.values() : new Direction[]{to}) if (seen.add(p.relative(d))) next.add(p.relative(d));
        }
    }

    // ==========================================
    // 時計
    // ==========================================

    /** ワールドの tick の前に動かす。ワールドの側が、枠の予約された tick を先に取ってしまわないように、枠の時刻はいつもワールドより先にある。 */
    private void serverTick() {
        if (frame == null || frame.gone()) {
            if (level.getChunkSource().getChunkNow(chunkPos().x, chunkPos().z) != null) end();
            return;
        }
        if (level.getGameTime() % 20 == 0) region.links(level).stream().findFirst().ifPresent(this::quit);
        for (Entity e : region.movers(level)) quit("動く構造物（" + e.getName().getString() + "）が枠に近づいたので、試運転をやめました");
        // 遠くて止まっている間は、枠の時刻も止まる。測った長さは変わらない
        if (quit.isEmpty() && level.tickRateManager().runsNormally() && level.isPositionEntityTicking(region.origin())) advance(frame.speed());
        if (!quit.isEmpty()) frame.stop(quit);
        else if (joint && frame.speed() > 1) frame.slowDown();
    }

    private void advance(int times) {
        ServerLevelData data = level.getServer().getWorldData().overworldData();
        List<TickingBlockEntity> allTickers = CmInternals.tickers(level);
        List<BlockEntity> allFresh = CmInternals.fresh(level);
        Collection<BlockEventData> allEvents = CmInternals.blockEvents(level);
        long now = data.getGameTime(), firstTick = level.nextSubTickCount(), until = System.nanoTime() + BUDGET / all.size();
        Predicate<BlockEntity> isNew = b -> region.contains(b.getBlockPos());
        Predicate<BlockEventData> happens = b -> region.contains(b.pos());
        List<TickingBlockEntity> outerTickers = swapIn(allTickers, tickers, ownTickers()::contains);
        List<BlockEntity> outerFresh = swapIn(allFresh, fresh, isNew);
        List<BlockEventData> outerEvents = swapIn(allEvents, events, happens);
        try {
            run(() -> {
                for (int i = 0; i < times && quit.isEmpty() && (i == 0 || System.nanoTime() < until); i++) {
                    data.setGameTime(++clock);
                    frame.feed();
                    tick();
                    if (quit.isEmpty()) frame.ticked();
                }
            });
        } catch (RuntimeException | Error e) {
            Lunex.LOGGER.error("[CM-0] 試運転の途中で例外が出ました", e);
            quit("枠の中の機械が例外を出したので、試運転をやめました（" + e.getMessage() + "）");
        } finally {
            data.setGameTime(now);
            swapOut(allTickers, tickers, outerTickers, ownTickers()::contains);
            swapOut(allFresh, fresh, outerFresh, isNew);
            swapOut(allEvents, events, outerEvents, happens);
            dropOuterTicks(firstTick);
        }
    }

    private Set<TickingBlockEntity> ownTickers() {
        Set<TickingBlockEntity> out = Collections.newSetFromMap(new IdentityHashMap<>());
        CmInternals.tickers(chunk()).forEach((p, t) -> {
            if (region.contains(p)) out.add(t);
        });
        return out;
    }

    /** {@code all} を枠の分だけにして、残りを返す。 */
    private static <T> List<T> swapIn(Collection<T> all, List<T> mine, Predicate<T> inside) {
        List<T> outer = new ArrayList<>(all.size());
        for (T t : all) (inside.test(t) ? mine : outer).add(t);
        all.clear();
        all.addAll(mine);
        mine.clear();
        return outer;
    }

    private static <T> void swapOut(Collection<T> all, List<T> mine, List<T> outer, Predicate<T> inside) {
        for (T t : all) (inside.test(t) ? mine : outer).add(t);
        all.clear();
        all.addAll(outer);
    }

    /** 枠の時刻で、外に予約された tick を捨てる。残すと、外でずっと後に動く。 */
    private void dropOuterTicks(long first) {
        ChunkPos c = chunkPos();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(c.x + x, c.z + z);
            if (chunk == null) continue;
            ((LevelChunkTicks<?>) chunk.getTicksForSerialization().blocks()).removeIf(t -> t.subTickOrder() > first && !region.contains(t.pos()));
            ((LevelChunkTicks<?>) chunk.getTicksForSerialization().fluids()).removeIf(t -> t.subTickOrder() > first && !region.contains(t.pos()));
        }
    }

    /** {@code ServerLevel.tick} と同じ順に、枠の分だけを 1 回動かす。 */
    private void tick() {
        LevelChunk chunk = chunk();
        ticks(level.getBlockTicks(), chunk.getTicksForSerialization().blocks(), (p, block) -> {
            BlockState s = level.getBlockState(p);
            if (s.is(block)) s.tick(level, p, level.random);
        });
        ticks(level.getFluidTicks(), chunk.getTicksForSerialization().fluids(), (p, fluid) -> {
            FluidState s = level.getFluidState(p);
            if (s.is(fluid)) s.tick(level, p);
        });
        randomTicks(chunk);
        CmInternals.runBlockEvents(level);
        for (Entity e : List.copyOf(entities)) {
            if (!e.isRemoved() && !e.isPassenger()) level.guardEntityTick(level::tickNonPassenger, e);
            if (!e.isRemoved() && !e.getBoundingBox().intersects(region.box())) {
                e.discard();
                if (!(e instanceof ExperienceOrb)) quit("枠の外へ " + e.getName().getString() + " が飛び出したので、試運転をやめました（出口は Probe だけです）");
            }
            if (e.isRemoved()) entities.remove(e);
        }
        CmInternals.tickBlockEntities(level);
    }

    @SuppressWarnings("unchecked")
    private <T> void ticks(LevelTicks<T> to, SerializableTickContainer<T> from, BiConsumer<BlockPos, T> action) {
        LevelChunkTicks<T> waiting = (LevelChunkTicks<T>) from;
        List<ScheduledTick<T>> due = waiting.getAll().filter(t -> t.triggerTick() <= clock && region.contains(t.pos())).sorted(ScheduledTick.DRAIN_ORDER).toList();
        if (due.isEmpty()) return;
        waiting.removeIf(new HashSet<>(due)::contains);
        CmInternals.run(to, due, action);
    }

    /** 枠の高さは 16 の倍数にそろっていないので、2 つの区画にまたがることがある。 */
    private void randomTicks(LevelChunk chunk) {
        int times = level.getGameRules().getInt(GameRules.RULE_RANDOMTICKING), low = region.origin().getY();
        for (int section = SectionPos.blockToSectionCoord(low); section <= SectionPos.blockToSectionCoord(low + CmRegion.SIZE - 1); section++) {
            int y = SectionPos.sectionToBlockCoord(section);
            if (level.isOutsideBuildHeight(y)) continue;
            LevelChunkSection cells = chunk.getSection(chunk.getSectionIndexFromSectionY(section));
            if (!cells.isRandomlyTicking()) continue;
            for (int i = 0; i < times; i++) {
                BlockPos p = level.getBlockRandomPos(region.origin().getX(), y, region.origin().getZ(), 15);
                if (!region.contains(p)) continue;
                BlockState s = cells.getBlockState(p.getX() & 15, p.getY() & 15, p.getZ() & 15);
                if (s.isRandomlyTicking()) s.randomTick(level, p, level.random);
                FluidState f = s.getFluidState();
                if (f.isRandomlyTicking()) f.randomTick(level, p, level.random);
            }
        }
    }
}
