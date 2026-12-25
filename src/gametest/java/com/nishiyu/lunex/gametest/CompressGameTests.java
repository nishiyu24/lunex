package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.CompressedMachineBlock;
import com.nishiyu.lunex.common.block.CompressedMachineBlockEntity;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlock;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.gametest.compress.CompressDemo;
import com.nishiyu.lunex.gametest.compress.CompressSamples;
import com.nishiyu.lunex.gametest.compress.DemoMachineBlock;
import com.nishiyu.lunex.machine.compress.CompressBench;
import com.nishiyu.lunex.machine.compress.CompressRegion;
import com.nishiyu.lunex.machine.compress.CompressText;
import com.nishiyu.lunex.machine.compress.FlowKey;
import com.nishiyu.lunex.machine.compress.FrameCommit;
import com.nishiyu.lunex.machine.compress.LookStore;
import com.nishiyu.lunex.machine.compress.MachineProcess;
import com.nishiyu.lunex.machine.compress.ProbePort;
import com.nishiyu.lunex.machine.compress.ProcessEngine;
import com.nishiyu.lunex.machine.compress.ProcessHolder;
import com.nishiyu.lunex.machine.compress.TrialBubble;
import com.nishiyu.lunex.machine.compress.TrialMeter;
import com.nishiyu.lunex.machine.compress.TrialStock;
import com.nishiyu.lunex.machine.compress.TrialViewMenu;
import com.nishiyu.lunex.network.packet.c2s.CompressC2SPackets.LookRequestC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.ProbeUpdateC2SPacket;
import com.nishiyu.lunex.network.packet.s2c.CompressS2CPackets.LookS2CPacket;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.WeatheringCopper;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.PistonType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.network.payload.AdvancedContainerSetDataPayload;
import net.neoforged.neoforge.network.payload.AdvancedOpenScreenPayload;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.LongUnaryOperator;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * 機械を 1 ブロックにする圧縮（DESIGN_PLAN.md C）。バニラだけで、測った量・稼働・元に戻すこと・増やせないことを確かめる。
 * Create を入れた試験は {@link CompressCreateGameTests}（{@code ./gradlew runCreateGameTestServer}）。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class CompressGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final int Y = 0;

    /** 枠の中の、チャンクの境目。見本の機械とベルトが、どちらにもまたがる。 */
    private static final int EDGE_X = 4, EDGE_Z = 9;

    /** 離れた所に、枠を出した SimpleMachine を置く。枠はその北に出て、4 つのチャンクにまたがる。 */
    static CompressBench frame(GameTestHelper helper) {
        ChunkPos c = GameTestArena.farChunk(helper);
        BlockPos origin = new BlockPos(c.getMinBlockX() + 16 - EDGE_X, Y, c.getMinBlockZ() + 16 - EDGE_Z);
        force(helper.getLevel(), origin, true);
        CompressBench f = bench(helper, origin.offset(7, 0, 17), Direction.SOUTH);
        none(helper, f.show(true), "枠を出す");
        helper.assertValueEqual(f.region().origin(), origin, "枠の位置");
        return f;
    }

    static CompressBench bench(GameTestHelper helper, BlockPos pos, Direction front) {
        helper.getLevel().setBlockAndUpdate(pos, ModRegistries.SIMPLE_MACHINE.get().defaultBlockState().setValue(SimpleMachineBlock.FACING, front));
        return CompressBench.of(helper.getLevel().getBlockEntity(pos));
    }

    /** 枠のチャンクと、そのまわりを読み込み続ける・やめる。 */
    static void force(ServerLevel level, BlockPos origin, boolean on) {
        ChunkPos.rangeClosed(new ChunkPos(origin.offset(-16, 0, -16)), new ChunkPos(origin.offset(31, 0, 31))).forEach(c -> level.setChunkForced(c.x, c.z, on));
    }

    /** 枠のチャンク。 */
    static List<LevelChunk> chunks(ServerLevel level, CompressRegion r) {
        return ChunkPos.rangeClosed(new ChunkPos(r.origin()), new ChunkPos(r.at(15, 0, 15))).map(c -> level.getChunk(c.x, c.z)).toList();
    }

    /** 枠の面に Probe を置く。 */
    static ProbePort port(ServerLevel level, BlockPos p, boolean input) {
        level.setBlockAndUpdate(p, ModRegistries.PROBE_BLOCK.get().defaultBlockState());
        ProbePort port = ProbePort.of((ProbeBlockEntity) level.getBlockEntity(p));
        port.setInput(input);
        return port;
    }

    static CompressBench sample(GameTestHelper helper, String name) {
        CompressBench f = frame(helper);
        none(helper, CompressSamples.build(name, f), "見本を建てる");
        return f;
    }

    static void none(GameTestHelper helper, List<?> problems, String what) {
        helper.assertTrue(problems.isEmpty(), what + ": " + problems);
    }

    /** どの言語でも同じキーで、{@code t} の文かどうかを見る。中に入っている文も探す。 */
    static boolean says(Component c, CompressText t) {
        return c.getContents() instanceof TranslatableContents x && (x.getKey().equals(t.key()) || Arrays.stream(x.getArgs()).anyMatch(a -> a instanceof Component in && says(in, t)))
                || c.getSiblings().stream().anyMatch(in -> says(in, t));
    }

    static boolean says(List<Component> all, CompressText t) {
        return all.stream().anyMatch(c -> says(c, t));
    }

    static CompressedMachineBlockEntity machine(GameTestHelper helper, CompressBench f) {
        return machine(helper, f.region().output());
    }

    private static CompressedMachineBlockEntity machine(GameTestHelper helper, BlockPos p) {
        BlockEntity be = helper.getLevel().getBlockEntity(p);
        helper.assertTrue(be instanceof CompressedMachineBlockEntity, "圧縮マシンがある: " + be);
        return (CompressedMachineBlockEntity) be;
    }

    /** 試運転の間、枠の中の側として読む。外からは見えない。 */
    static <T> T inside(CompressBench f, Supplier<T> read) {
        List<T> out = new ArrayList<>();
        f.inside(() -> out.add(read.get()));
        return out.getFirst();
    }

    static long count(MachineProcess p, boolean needs, Item item) {
        return (needs ? p.needs() : p.gives()).stream().filter(e -> e.key().stack(1).is(item)).mapToLong(MachineProcess.Entry::count).sum();
    }

    static long count(MachineProcess p, boolean needs, FlowKey key) {
        return (needs ? p.needs() : p.gives()).stream().filter(e -> e.key().equals(key)).mapToLong(MachineProcess.Entry::count).sum();
    }

    static void near(GameTestHelper helper, double got, double want, double tolerance, String what) {
        helper.assertTrue(Math.abs(got - want) <= want * tolerance, what + ": " + got + "（期待 " + want + "）");
    }

    static IItemHandler side(ServerLevel level, BlockPos p, Direction d) {
        return level.getCapability(Capabilities.ItemHandler.BLOCK, p, d);
    }

    static int insert(ServerLevel level, BlockPos p, Direction d, Item item, int n) {
        IItemHandler h = side(level, p, d);
        int left = n;
        while (h != null && left > 0) {
            int give = Math.min(64, left);
            int rest = ItemHandlerHelper.insertItem(h, new ItemStack(item, give), false).getCount();
            left -= give - rest;
            if (rest > 0) break;
        }
        return n - left;
    }

    static List<ItemEntity> drops(ServerLevel level, BlockPos p) {
        return level.getEntitiesOfClass(ItemEntity.class, new AABB(p).inflate(2));
    }

    /** 素手でスニークして右クリックし、持ち物に入れる。手に持ち替えておく。 */
    static void pickUp(GameTestHelper helper, TestPlayer player, BlockPos p) {
        player.player.setShiftKeyDown(true);
        player.use(p);
        player.player.setShiftKeyDown(false);
        helper.assertTrue(helper.getLevel().getBlockState(p).isAir(), "取れる");
        helper.assertTrue(ProcessEngine.idOf(player.player.getMainHandItem()) != null, "手に持つ");
        helper.assertTrue(drops(helper.getLevel(), p).isEmpty(), "落とさない");
    }

    static BlockEntity place(GameTestHelper helper, TestPlayer player, BlockPos p) {
        player.player.gameMode.useItemOn(player.player, helper.getLevel(), player.player.getMainHandItem(), InteractionHand.MAIN_HAND, new BlockHitResult(p.getCenter(), Direction.UP, p.below(), false));
        helper.assertTrue(helper.getLevel().getBlockEntity(p) instanceof ProcessHolder, "置ける: " + helper.getLevel().getBlockState(p));
        helper.assertTrue(player.player.getMainHandItem().isEmpty(), "置いたら、手には残らない");
        return helper.getLevel().getBlockEntity(p);
    }

    /**
     * 動いている途中で持ち、同じ向きに置き直す。中身と進みは、アイテムが持っている。1 つしかない物なので、持ち物がいっぱいでも、
     * クリエイティブ（拾った物が消える）でも、ブロックが物を落とさない設定でも、失わず、増えない。
     *
     * @param to 置き直す所。元に戻すときは、枠の中ならどこに置いてもよい
     */
    static void carry(GameTestHelper helper, BlockPos from, BlockPos to) {
        ServerLevel level = helper.getLevel();
        TestPlayer player = TestPlayer.join(helper, from.south(2).getCenter());
        level.setBlockAndUpdate(from.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(to.below(), Blocks.STONE.defaultBlockState());
        pickUp(helper, player, from);
        for (Direction look : new Direction[]{Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.NORTH}) {
            player.player.setYRot(look.toYRot());
            Rotation turned = CompressedMachineBlock.rotation(place(helper, player, from).getBlockState().getValue(CompressedMachineBlock.FACING));
            helper.assertValueEqual(turned.rotate(Direction.SOUTH), look.getOpposite(), look + " を見て置く: SimpleMachine のあった側が、手前を向く");
            pickUp(helper, player, from);
        }
        // 最後は北を見ているので、枠と同じ向きになる
        CompoundTag held = place(helper, player, from).saveWithoutMetadata(level.registryAccess());
        for (GameType mode : new GameType[]{GameType.SURVIVAL, GameType.CREATIVE}) {
            player.player.setGameMode(mode);
            for (int i = 0; i < 36; i++) player.player.getInventory().setItem(i, new ItemStack(Items.DIRT, 64));
            boolean drop = level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS);
            level.getGameRules().getRule(GameRules.RULE_DOBLOCKDROPS).set(false, level.getServer());
            player.player.gameMode.destroyBlock(from);
            level.getGameRules().getRule(GameRules.RULE_DOBLOCKDROPS).set(drop, level.getServer());
            helper.assertValueEqual(drops(level, from).size(), 1, mode + ": いっぱいなら、1 つだけ落ちる");
            ItemEntity item = drops(level, from).getFirst();
            item.setNoPickUpDelay();
            item.playerTouch(player.player);
            helper.assertTrue(!item.isRemoved() && item.getItem().getCount() == 1, mode + ": いっぱいのまま触れても、消えない");
            player.player.getInventory().setItem(player.player.getInventory().selected, ItemStack.EMPTY);
            item.playerTouch(player.player);
            helper.assertTrue(item.isRemoved(), mode + ": 空きができれば拾える");
            place(helper, player, from);
        }
        pickUp(helper, player, from);
        CompoundTag now = place(helper, player, to).saveWithoutMetadata(level.registryAccess());
        helper.assertValueEqual(now, held, "中身と進みは変わらない");
        level.setBlockAndUpdate(from.below(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(to.below(), Blocks.AIR.defaultBlockState());
    }

    /** ブロックの状態と、BE の NBT。戻した後と比べる。 */
    static Map<String, String> contents(ServerLevel level, CompressRegion region) {
        Map<String, String> out = new TreeMap<>();
        for (int i = 0; i < CompressRegion.CELLS; i++) {
            BlockPos p = region.at(i);
            BlockState s = level.getBlockState(p);
            if (s.isAir()) continue;
            BlockEntity be = level.getBlockEntity(p);
            if (be != null) be.saveWithFullMetadata(level.registryAccess()); // Probe は、保存するときに自分のデータを書き足す。2 回目からは変わらない
            CompoundTag nbt = be == null ? new CompoundTag() : be.saveWithFullMetadata(level.registryAccess());
            out.put(p.toShortString(), s + " " + nbt);
        }
        return out;
    }

    private static Path looks(ServerLevel level) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve("lunex_compress/looks");
    }

    /** ワールドにしまった、見た目のデータ。 */
    private static CompoundTag look(ServerLevel level, String id) {
        try {
            return LookStore.read(Files.readAllBytes(looks(level).resolve(id + ".nbt")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ==========================================
    // 測る・動かす・戻す
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 40000)
    public static void furnaceLineIsMeasuredRunAndRestored(GameTestHelper helper) {
        CompressBench f = sample(helper, "furnace");
        ServerLevel level = helper.getLevel();
        CompressRegion region = f.region();
        for (ProbePort port : region.ports(level)) helper.assertTrue(!port.isInput() || port.samples().size() == 1 && port.samples().containsValue(1), "見本は 1 個ずつ: " + port.samples());
        Map<String, String> before = contents(level, region);
        ProbePort first = region.ports(level).stream().filter(ProbePort::isInput).findFirst().orElseThrow();
        Map<FlowKey, Integer> kept = Map.copyOf(first.samples());
        first.clearSamples();
        refused(helper, f, CompressText.NO_SAMPLE);
        kept.forEach(first::sample);
        none(helper, f.start(), "始める");
        long[] at = new long[2];
        BlockPos moved = region.at(4, 3, 9), furnace = region.at(2, 2, 1);
        helper.startSequence().thenIdle(100)
                .thenExecute(() -> f.inside(() -> {
                    boolean[] done = {false}; // 飾りの銅が錆びても、材料が減ったとは見ない
                    for (int i = 0; i < CompressRegion.CELLS && !done[0]; i++) {
                        BlockPos p = region.at(i);
                        WeatheringCopper.getNext(level.getBlockState(p).getBlock()).ifPresent(b -> done[0] = level.setBlockAndUpdate(p, b.withPropertiesOf(level.getBlockState(p))));
                    }
                    helper.assertTrue(done[0], "錆びる銅がある");
                }))
                .thenExecute(() -> helper.assertTrue(says(f.compress(), CompressText.NOT_MEASURED), "3 回そろうまで圧縮できない: " + f.compress()))
                .thenWaitUntil(() -> helper.assertTrue(f.result() != null && f.result().exact(), "くり返しを見つける"))
                .thenExecute(() -> {
                    MachineProcess p = f.result();
                    Lunex.LOGGER.info("[圧縮] かまど: {} tick で決まった: {}", f.ticks(), p.describe().getString());
                    long iron = count(p, false, Items.IRON_INGOT);
                    helper.assertValueEqual(count(p, true, Items.RAW_IRON), iron, "鉄 1 個に粗鉄 1 個");
                    helper.assertValueEqual(count(p, true, Items.COAL) * 8, iron, "石炭 1 個で 8 個");
                    near(helper, (double) iron / p.ticks(), 8 / 200.0, 0.02, "かまど 8 台の速さ");
                    none(helper, f.compress(), "圧縮する");
                    CompressedMachineBlockEntity m = machine(helper, f);
                    helper.assertValueEqual(contents(level, region).size(), 1, "枠の中は圧縮マシンだけ");
                    helper.assertTrue(region.entities(level).isEmpty(), "物が落ちていない");
                    CompoundTag shape = look(level, m.engine().look());
                    int[] look = shape.getIntArray("Cells");
                    for (int i = 0; i < 256; i++) helper.assertTrue(!shape.getList("Palette", 10).getCompound(look[i]).getString("Name").equals("minecraft:air"), "床に穴がない: " + region.at(i));
                    BlockPos mp = m.getBlockPos();
                    helper.assertValueEqual(mp, region.frame().north(2), "SimpleMachine の背中の、枠の中に出る");
                    helper.assertTrue(side(level, mp, Direction.SOUTH) == null, "ポートのない面は閉じている");
                    helper.assertValueEqual(insert(level, mp, Direction.EAST, Items.RAW_IRON, 1), 0, "出力の面からは入らない");
                    helper.assertValueEqual(insert(level, mp, Direction.NORTH, Items.DIRT, 1), 0, "測っていない物は入らない");
                    helper.assertValueEqual(insert(level, mp, Direction.NORTH, Items.RAW_IRON, 256), 256, "粗鉄が入る");
                    helper.assertValueEqual(insert(level, mp, Direction.NORTH, Items.COAL, 33), 33, "石炭が入る");
                    at[0] = level.getGameTime();
                })
                .thenIdle(500)
                .thenExecute(() -> carry(helper, region.output(), moved))
                .thenWaitUntil(() -> {
                    IItemHandler h = side(level, moved, Direction.EAST);
                    helper.assertValueEqual(h.getStackInSlot(0).getCount(), 99, "たまる"); // 表示は 99 まで
                    CompoundTag t = machine(helper, moved).saveWithoutMetadata(level.registryAccess());
                    helper.assertValueEqual(t.getLongArray("Ready")[0], 256L, "256 個できる");
                })
                .thenExecute(() -> {
                    near(helper, level.getGameTime() - at[0], 256 * 25, 0.02, "元の機械と同じ時間");
                    CompoundTag t = machine(helper, moved).saveWithoutMetadata(level.registryAccess());
                    long left = t.getLongArray("Stock")[0] + t.getLongArray("Stock")[1];
                    helper.assertValueEqual(left, 1L, "粗鉄 256 個と石炭 32 個を使い、石炭 1 個が残る");
                    machine(helper, moved).engine().takeOutputs();
                    none(helper, f.undo(), "元に戻す");
                    helper.assertValueEqual(String.valueOf(contents(level, region)), String.valueOf(before), "試運転を始める前と、全ブロックと中身が同じ");
                    FurnaceBlockEntity be = (FurnaceBlockEntity) level.getBlockEntity(furnace);
                    be.setItem(0, new ItemStack(Items.RAW_IRON, 64));
                    be.setItem(1, new ItemStack(Items.COAL));
                })
                .thenIdle(5)
                .thenExecute(() -> {
                    helper.assertTrue(level.getBlockState(furnace).getValue(FurnaceBlock.LIT), "燃えている");
                    none(helper, f.start(), "燃えたまま、もう一度始める");
                })
                .thenWaitUntil(() -> helper.assertTrue(f.result() != null && f.result().exact(), "もう一度くり返しを見つける"))
                .thenExecute(() -> {
                    MachineProcess p = f.result();
                    helper.assertValueEqual(count(p, true, Items.COAL) * 8, count(p, false, Items.IRON_INGOT), "残り火を消してから測るので、石炭は減らない: " + p.describe().getString());
                    f.stop(null);
                    helper.assertTrue(level.getBlockState(furnace).getValue(FurnaceBlock.LIT), "やめると、燃えていたところに戻る");
                    helper.assertValueEqual(((FurnaceBlockEntity) level.getBlockEntity(furnace)).getItem(0).getCount(), 64, "材料も減っていない");
                })
                .thenSucceed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60000)
    public static void aSlowStartIsNeverMeasuredTooFast(GameTestHelper helper) {
        CompressBench f = sample(helper, "hoppers");
        none(helper, f.start(), "始める");
        String[] last = {""};
        helper.onEachTick(() -> {
            MachineProcess p = f.result();
            if (p == null) return;
            double iron = count(p, false, Items.IRON_INGOT), speed = iron / p.ticks() / (CompressSamples.CHAIN / 200.0);
            helper.assertTrue(speed <= 1.02, "理屈より速く測らない: " + p.describe().getString());
            helper.assertTrue(count(p, true, Items.RAW_IRON) >= iron, "粗鉄を少なく見積もらない: " + p.describe().getString());
            helper.assertTrue(count(p, true, Items.COAL) * 8 >= iron * 0.98, "石炭を少なく見積もらない: " + p.describe().getString());
            String now = String.format(java.util.Locale.ROOT, "%s 速さ %.0f%% 石炭 1 個で %.1f 個", p.exact() ? "くり返し" : "平均", speed * 100, iron / count(p, true, Items.COAL));
            if (last[0].isEmpty() || p.exact() && !now.equals(last[0])) Lunex.LOGGER.info("[圧縮] ホッパーの列: {} tick で {}", f.ticks(), now);
            last[0] = now;
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(f.result() != null && f.result().exact(), "くり返しを見つける: " + f.message());
            helper.assertTrue(count(f.result(), false, Items.IRON_INGOT) * 200 == f.result().ticks() * CompressSamples.CHAIN, "立ち上がりの遅さは、残らない: " + f.result().describe().getString());
        });
    }

    /** 見た目のデータは、ワールドに 1 度だけしまう。ブロックとアイテムが持つのは番号だけで、持っていない人だけが取りに来る。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 6000)
    public static void looksAreKeptOnceAndSentOnRequest(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        ServerLevel level = helper.getLevel();
        BlockPos mp = f.region().output();
        TestPlayer player = TestPlayer.join(helper, mp.offset(2, 1, 0).getCenter());
        String[] id = new String[1];
        none(helper, f.start(), "始める");
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(f.result() != null, "測れる: " + f.message()))
                .thenExecute(() -> {
                    none(helper, f.compress(), "圧縮する");
                    id[0] = machine(helper, mp).engine().look();
                    helper.assertTrue(LookStore.isId(id[0]), "番号: " + id[0]);
                    level.setBlockAndUpdate(mp.below(), Blocks.STONE.defaultBlockState());
                    String sent = machine(helper, mp).getUpdateTag(level.registryAccess()).toString();
                    pickUp(helper, player, mp);
                    helper.assertValueEqual(ProcessEngine.lookOf(player.player.getMainHandItem()), id[0], "アイテムの番号");
                    String held = player.player.getMainHandItem().save(level.registryAccess()).toString();
                    for (String s : List.of(sent, held)) helper.assertTrue(s.contains(id[0]) && !s.contains("Palette") && s.length() < 2000, "番号だけを持つ: " + s);
                    place(helper, player, mp);
                    none(helper, f.undo(), "元に戻す");
                    none(helper, f.start(), "もう一度始める");
                })
                .thenWaitUntil(() -> helper.assertTrue(f.result() != null, "もう一度測れる: " + f.message()))
                .thenExecute(() -> {
                    none(helper, f.compress(), "もう一度圧縮する");
                    helper.assertValueEqual(machine(helper, mp).engine().look(), id[0], "同じ見た目は、同じ番号");
                    player.received();
                    for (String bad : new String[]{"", "../" + id[0].substring(3), id[0].substring(1), "0".repeat(65)}) player.send(new LookRequestC2SPacket(bad));
                    player.send(new LookRequestC2SPacket(id[0]));
                })
                .thenWaitUntil(() -> { // サーバーは、tick の終わりにまとめて流す
                    List<LookS2CPacket> got = lookAnswers(player);
                    helper.assertTrue(got.size() == 1 && got.getFirst().id().equals(id[0]), "頼んだ番号だけが届く: " + got.size());
                    try {
                        helper.assertValueEqual(LookStore.read(got.getFirst().data()), look(level, id[0]), "中身");
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                    player.send(new LookRequestC2SPacket("0".repeat(64)));
                })
                .thenWaitUntil(() -> {
                    List<LookS2CPacket> got = lookAnswers(player);
                    helper.assertTrue(got.size() == 1 && got.getFirst().data().length == 0, "ない物は、空で答える: " + got.size());
                })
                .thenExecute(() -> {
                    for (int i = 0; i < 200; i++) player.send(new LookRequestC2SPacket(id[0]));
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    int n = lookAnswers(player).size();
                    helper.assertTrue(n > 0 && n <= 32, "続けて頼んでも、返す数には限りがある: " + n);
                    level.removeBlock(mp.below(), false);
                })
                .thenSucceed();
    }

    /** 材料の MOD を抜くと、その材料が要らない機械になってはいけない。止まって、データを残し、MOD が戻れば続きから動く。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void aMachineWithMissingItemsStopsAndKeepsItsData(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos p = helper.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(p, ModRegistries.COMPRESSED_MACHINE.get().defaultBlockState());
        Set<Direction> up = EnumSet.of(Direction.UP), down = EnumSet.of(Direction.DOWN);
        machine(helper, p).engine().init(UUID.randomUUID(), new MachineProcess(List.of(new MachineProcess.Entry(FlowKey.of(Items.COAL), 1, up), new MachineProcess.Entry(FlowKey.of(Items.SAND), 1, up)),
                List.of(new MachineProcess.Entry(FlowKey.of(Items.DIAMOND), 1, down)), 1, 5, true), "", Direction.SOUTH);
        helper.assertValueEqual(insert(level, p, Direction.UP, Items.SAND, 4) + insert(level, p, Direction.UP, Items.COAL, 1), 5, "材料が入る");
        CompoundTag good = machine(helper, p).saveWithoutMetadata(level.registryAccess()).copy(), gone = good.copy();
        gone.getCompound("Process").getList("Needs", 10).getCompound(0).getCompound("Item").putString("id", "removed_mod:coal");
        machine(helper, p).loadWithComponents(gone.copy(), level.registryAccess());
        TestPlayer player = TestPlayer.join(helper, p.south(2).getCenter());
        helper.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    ProcessEngine e = machine(helper, p).engine();
                    helper.assertTrue(e.isUnreadable() && says(e.status(), CompressText.UNREADABLE), "止まって、理由を出す: " + e.status());
                    helper.assertTrue(side(level, p, Direction.UP) == null && side(level, p, Direction.DOWN) == null, "口も閉じる");
                    helper.assertValueEqual(machine(helper, p).saveWithoutMetadata(level.registryAccess()), gone, "データは変わらない");
                    level.setBlockAndUpdate(p.below(), Blocks.STONE.defaultBlockState());
                    pickUp(helper, player, p);
                    place(helper, player, p);
                    CompoundTag now = machine(helper, p).saveWithoutMetadata(level.registryAccess());
                    helper.assertValueEqual(now.get("Process"), gone.get("Process"), "持ち運んでも残る");
                    helper.assertTrue(Arrays.equals(now.getLongArray("Stock"), gone.getLongArray("Stock")), "材料も残る");
                    machine(helper, p).loadWithComponents(good.copy(), level.registryAccess());
                })
                .thenIdle(20)
                .thenExecute(() -> helper.assertValueEqual(machine(helper, p).engine().takeOutputs().getFirst().getCount(), 1, "MOD が戻れば、続きから動く"))
                .thenSucceed();
    }

    private static List<LookS2CPacket> lookAnswers(TestPlayer player) {
        return player.received().stream().filter(LookS2CPacket.class::isInstance).map(LookS2CPacket.class::cast).toList();
    }

    // ==========================================
    // 増やせない・断る
    // ==========================================

    /** 樽 → ホッパー → 出力の Probe。 */
    static void barrelToPort(ServerLevel level, CompressRegion r, Item item, int stacks) {
        level.setBlockAndUpdate(r.at(13, 2, 8), Blocks.BARREL.defaultBlockState());
        BarrelBlockEntity barrel = (BarrelBlockEntity) level.getBlockEntity(r.at(13, 2, 8));
        for (int i = 0; i < stacks; i++) barrel.setItem(i, new ItemStack(item, 64));
        level.setBlockAndUpdate(r.at(13, 1, 8), Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST));
        level.setBlockAndUpdate(r.at(14, 1, 8), Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST));
        port(level, r.at(15, 1, 8), false);
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 6000)
    public static void aStockedChestIsNotAMachine(GameTestHelper helper) {
        CompressBench f = frame(helper);
        BlockPos barrel = f.region().at(13, 2, 8);
        barrelToPort(helper.getLevel(), f.region(), Items.DIAMOND, 27);
        none(helper, f.start(), "始める");
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(f.ticks() >= 5000, "動く"))
                .thenExecute(() -> {
                    helper.assertTrue(f.result() == null, "工程にならない: " + f.result());
                    helper.assertTrue(!f.compress().isEmpty(), "圧縮も断る");
                    helper.assertTrue(inside(f, () -> held(helper.getLevel(), barrel)) < 27 * 64, "中では減っている");
                    f.stop(null);
                    helper.assertValueEqual(held(helper.getLevel(), barrel), 27 * 64, "やめると、減った分も戻る");
                })
                .thenSucceed();
    }

    /** 枠の角の金ブロックを、外の粘着ピストンとスライムで引く。信号がないので、置くとすぐに縮む。 */
    private static void pullsAt(ServerLevel level, CompressRegion r) {
        level.setBlockAndUpdate(r.at(-1, 1, 12), Blocks.SLIME_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(r.at(-2, 1, 12), Blocks.PISTON_HEAD.defaultBlockState().setValue(PistonHeadBlock.FACING, Direction.EAST).setValue(PistonHeadBlock.TYPE, PistonType.STICKY));
        level.setBlockAndUpdate(r.at(-3, 1, 12), Blocks.STICKY_PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST).setValue(PistonBaseBlock.EXTENDED, true));
    }

    /** 材料は仮の物なので、1 つでも外へ出れば増えてしまう。外の物も、巻き戻すと消えるので、中へ入れない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void nothingCrossesTheEdge(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 27);
        BlockPos barrel = r.at(13, 2, 8), port = r.at(15, 1, 8), hopper = r.at(6, 1, 6), edge = r.at(0, 1, 12), composter = r.at(8, 1, 6), stone = r.at(-1, 1, 12), chest = r.at(-3, 1, 9);
        level.setBlockAndUpdate(composter, Blocks.COMPOSTER.defaultBlockState());
        level.setBlockAndUpdate(hopper, Blocks.HOPPER.defaultBlockState());
        level.setBlockAndUpdate(edge, Blocks.GOLD_BLOCK.defaultBlockState());
        List<BlockCapabilityCache<IItemHandler, Direction>> remembered = List.of(
                BlockCapabilityCache.create(Capabilities.ItemHandler.BLOCK, level, port, Direction.WEST), BlockCapabilityCache.create(Capabilities.ItemHandler.BLOCK, level, barrel, Direction.UP));
        remembered.forEach(c -> helper.assertTrue(c.getCapability() != null, "はじめは口がある"));
        helper.assertTrue(side(level, port, Direction.EAST) == null, "Probe の外の面には、口がない");
        Map<String, String> before = contents(level, r);
        TestPlayer player = TestPlayer.join(helper, r.at(6, 1, 4).getCenter());
        player.use(barrel);
        helper.assertTrue(player.player.containerMenu instanceof ChestMenu, "樽を開いておく");
        none(helper, f.start(), "始める");
        helper.assertTrue(player.player.containerMenu == player.player.inventoryMenu, "開いていた画面は閉じる");
        ItemEntity[] thrown = new ItemEntity[1], born = new ItemEntity[1];
        helper.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    // 外から中へ
                    remembered.forEach(c -> helper.assertTrue(c.getCapability() == null, "口を覚えていた配管からも見えない"));
                    helper.assertTrue(level.getBlockEntity(barrel) == null && side(level, barrel, Direction.UP) == null, "中の入れ物は見えない");
                    helper.assertTrue(side(level, composter, Direction.UP) == null, "BE のない入れ物も見えない");
                    helper.assertTrue(!level.setBlockAndUpdate(edge, Blocks.DIRT.defaultBlockState()) && !level.destroyBlock(edge, true), "変えられない");
                    level.explode(null, r.at(-2, 1, 12).getX(), Y + 1.5, r.at(0, 1, 12).getZ() + 0.5, 6, Level.ExplosionInteraction.TNT);
                    helper.assertTrue(level.getBlockState(edge).is(Blocks.GOLD_BLOCK) && drops(level, edge).isEmpty(), "爆発でも壊れず、落ちた物もない");
                    thrown[0] = new ItemEntity(level, hopper.getX() + 0.5, hopper.getY() + 0.9, hopper.getZ() + 0.5, new ItemStack(Items.EMERALD));
                    thrown[0].setDeltaMovement(Vec3.ZERO);
                    level.addFreshEntity(thrown[0]);
                    // 中から外へ
                    f.inside(() -> {
                        helper.assertTrue(!level.setBlockAndUpdate(r.at(16, 3, 3), Blocks.DIAMOND_BLOCK.defaultBlockState()), "外に置けない");
                        born[0] = new ItemEntity(level, r.at(6, 1, 4).getX() + 0.5, Y + 1.5, r.at(6, 1, 4).getZ() + 0.5, new ItemStack(Items.DIAMOND), 0, 0, 0); // 人のいる所
                        born[0].setNoGravity(true);
                        born[0].setNoPickUpDelay();
                        level.addFreshEntity(born[0]);
                        helper.assertValueEqual(r.entities(level), List.of(born[0]), "中から見えるのは、中で生まれた物だけ");
                    });
                    helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, r.box()).equals(List.of(thrown[0])), "外から見えるのは、投げた物だけ");
                })
                .thenIdle(40)
                .thenExecute(() -> {
                    helper.assertTrue(f.running(), "続いている: " + f.message());
                    helper.assertTrue(thrown[0].isAlive() && thrown[0].getItem().getCount() == 1, "投げた物は、中のホッパーに吸われない");
                    helper.assertTrue(player.player.getInventory().isEmpty(), "中で生まれた物は拾えない");
                    helper.assertTrue(inside(f, () -> held(level, barrel)) < 27 * 64, "中は動いている");
                    f.stop(null);
                    helper.assertValueEqual(String.valueOf(contents(level, r)), String.valueOf(before), "始める前と同じ");
                    helper.assertTrue(born[0].isRemoved() && level.getEntitiesOfClass(ItemEntity.class, r.box().inflate(8)).equals(List.of(thrown[0])), "仮の物は残らない");
                    remembered.forEach(c -> helper.assertTrue(c.getCapability() != null, "口も戻る"));
                    thrown[0].discard();
                    // 外へ飛び出したら、そこでやめる
                    none(helper, f.start(), "もう一度始める");
                    f.inside(() -> {
                        ItemEntity out = new ItemEntity(level, r.at(1, 5, 4).getX(), Y + 5, r.at(1, 5, 4).getZ(), new ItemStack(Items.DIAMOND), -0.4, 0.2, 0);
                        level.addFreshEntity(out);
                    });
                })
                .thenWaitUntil(() -> helper.assertTrue(!f.running() && says(f.message(), CompressText.FLEW_OUT), "やめる: " + f.message()))
                .thenExecute(() -> {
                    helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, r.box().inflate(8)).isEmpty(), "外にも残らない");
                    helper.assertValueEqual(diamonds(level, r), 27 * 64, "減りも増えもしない");
                    // 外のブロックを掘ったら、そこでやめる。減らない鉱石から、いくらでも掘れてしまう
                    level.setBlockAndUpdate(stone, Blocks.DIAMOND_ORE.defaultBlockState());
                    none(helper, f.start(), "ただのブロックなら、隣にあってもよい");
                    f.inside(() -> helper.assertTrue(!level.destroyBlock(stone, true) && r.entities(level).isEmpty(), "掘れない"));
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertTrue(!f.running() && says(f.message(), CompressText.CHANGED_OUTSIDE), "やめる: " + f.message());
                    helper.assertTrue(level.getBlockState(stone).is(Blocks.DIAMOND_ORE) && drops(level, stone).isEmpty(), "外は変わらない");
                    // 離れた入れ物に手を伸ばしたら、そこでやめる
                    level.setBlockAndUpdate(chest, Blocks.BARREL.defaultBlockState());
                    ((BarrelBlockEntity) level.getBlockEntity(chest)).setItem(0, new ItemStack(Items.DIAMOND, 5));
                    none(helper, f.start(), "1 マス離れていれば始められる");
                    f.inside(() -> {
                        helper.assertTrue(level.getBlockEntity(chest) == null && side(level, chest, Direction.UP) == null, "外の入れ物は見えない");
                        level.removeBlockEntity(chest); // Create は、ブロックを運ぶ前に BE を外す
                    });
                    helper.assertValueEqual(held(level, chest), 5, "外の中身は失われない");
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertTrue(!f.running() && says(f.message(), CompressText.REACHED_OUTSIDE) && f.message().toString().contains(chest.toShortString()), "やめる: " + f.message());
                    none(helper, f.start(), "もう一度始める");
                })
                // 始めた後に、人の手によらず、つなぐ物が置かれたとき。見回りは 20 tick に 1 回で、ピストンは次の tick に縮む
                .thenWaitUntil(() -> helper.assertTrue(level.getGameTime() % 20 == 1, "見回りの直後"))
                .thenExecute(() -> pullsAt(level, r))
                .thenIdle(30)
                .thenExecute(() -> {
                    helper.assertTrue(!f.running() && says(f.message(), CompressText.LINK), "やめる: " + f.message());
                    helper.assertTrue(level.getBlockState(edge).is(Blocks.GOLD_BLOCK) && !level.getBlockState(stone).is(Blocks.GOLD_BLOCK), "ピストンで引き出せない: " + level.getBlockState(stone));
                    for (int x = -3; x < 0; x++) level.setBlock(r.at(x, 1, 12), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                    none(helper, f.start(), "片付ければ始められる");
                })
                .thenWaitUntil(() -> helper.assertTrue(level.getGameTime() % 20 == 0, "見回りの直前"))
                .thenExecute(() -> pullsAt(level, r))
                .thenIdle(30)
                .thenExecute(() -> {
                    // 先に試運転が終わり、元に戻った本物の金を、ピストンが引く。2 つにはならない
                    helper.assertTrue(!f.running() && says(f.message(), CompressText.LINK), "やめる: " + f.message());
                    helper.assertTrue(level.getBlockState(edge).isAir() && level.getBlockState(stone).is(Blocks.GOLD_BLOCK), "終わった後なら、ふつうに動く: " + level.getBlockState(edge) + " " + level.getBlockState(stone));
                    helper.assertValueEqual(diamonds(level, r), 27 * 64, "減りも増えもしない");
                })
                .thenSucceed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void unsafeBuildsAreRefusedWithAReason(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        refused(helper, f, CompressText.NO_OUTPUT);
        barrelToPort(level, r, Items.DIAMOND, 1);
        // 境目を越えてつながる物。入れ物、BE のない入れ物、中のブロックを引き出せる物。Probe の真正面も同じ
        for (BlockPos p : new BlockPos[]{r.at(13, 1, 16), r.at(16, 1, 8)}) for (Block b : new Block[]{Blocks.HOPPER, Blocks.COMPOSTER, Blocks.CAULDRON, Blocks.SLIME_BLOCK, Blocks.REDSTONE_BLOCK, Blocks.WATER}) {
            level.setBlockAndUpdate(p, b.defaultBlockState());
            refused(helper, f, CompressText.LINK);
            level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState()); // 地面や壁はよい
        }
        level.setBlockAndUpdate(r.at(4, 1, 4), Blocks.ENDER_CHEST.defaultBlockState());
        refused(helper, f, CompressText.DENIED);
        level.setBlockAndUpdate(r.at(4, 1, 4), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(r.at(4, 1, 4), ModRegistries.PROBE_BLOCK.get().defaultBlockState());
        refused(helper, f, CompressText.PROBE_INSIDE);
        // コンピューターは 1 つだけ。ほかの Lunex のブロックは、入れられない
        for (int z : new int[]{4, 6}) level.setBlockAndUpdate(r.at(4, 1, z), ModRegistries.SIMPLE_MACHINE.get().defaultBlockState());
        refused(helper, f, CompressText.ONE_COMPUTER);
        level.setBlockAndUpdate(r.at(4, 1, 6), ModRegistries.DATABASE_BLOCK.get().defaultBlockState());
        refused(helper, f, CompressText.OURS);
        for (int z : new int[]{4, 6}) level.setBlockAndUpdate(r.at(4, 1, z), Blocks.AIR.defaultBlockState());
        none(helper, f.show(false), "枠をしまう");
        refused(helper, f, CompressText.SHOW_FIRST);
        none(helper, f.show(true), "また出す");
        none(helper, f.start(), "直せば始められる");
        helper.succeed();
    }

    static void refused(GameTestHelper helper, CompressBench f, CompressText reason) {
        List<Component> problems = f.start();
        helper.assertTrue(says(problems, reason), reason + " で断る: " + problems);
        helper.assertTrue(!f.running(), "始まっていない");
    }

    /** 枠は、置いた人の見ている先に、SimpleMachine から 1 マス空けて、左右の中央にそろって出る。チャンクのどこに置いても、同じ形になる。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void theFrameStandsOutsideWhatItCompresses(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos home = GameTestArena.farChunk(helper).getMiddleBlockPosition(Y);
        force(level, home, true);
        TestPlayer player = TestPlayer.join(helper, home.getCenter());
        for (Direction d : Direction.Plane.HORIZONTAL) for (int shift : new int[]{0, 3, 8, 13}) {
            BlockPos p = home.offset(shift, 0, -shift);
            level.setBlockAndUpdate(p.below(), Blocks.STONE.defaultBlockState());
            player.moveTo(level, p.relative(d.getOpposite(), 2).getCenter());
            player.player.setYRot(d.toYRot());
            player.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModRegistries.SIMPLE_MACHINE_ITEM.get()));
            player.player.gameMode.useItemOn(player.player, level, player.player.getMainHandItem(), InteractionHand.MAIN_HAND, new BlockHitResult(p.getCenter(), Direction.UP, p.below(), false));
            CompressBench placed = CompressBench.of(level.getBlockEntity(p));
            helper.assertTrue(placed != null && !placed.isShown(), "置ける。初めは枠を出さない: " + d);
            CompressRegion now = placed.region();
            String at = d + " " + shift + ": ";
            Direction right = d.getClockWise();
            helper.assertTrue(!now.contains(p.relative(d)) && now.contains(p.relative(d, 2)) && now.contains(p.relative(d, 17)) && !now.contains(p.relative(d, 18)), at + "1 マス空けて、16 マス先まで");
            BlockPos near = p.relative(d, 2);
            helper.assertTrue(now.contains(near.relative(right, 8)) && !now.contains(near.relative(right, 9)) && now.contains(near.relative(right, -7)) && !now.contains(near.relative(right, -8)), at + "左右の中央");
            helper.assertTrue(now.contains(near.above(15)) && !now.contains(near.above(16)) && !now.contains(near.below()), at + "SimpleMachine の高さから 16 マス");
            helper.assertValueEqual(now.output(), near, at + "圧縮マシンは、背中のいちばん近い所に出る");
            level.removeBlock(p, false);
        }
        helper.succeed();
    }

    /** 枠が少しでも重なれば、どちらでも始められない。離れていれば、同じチャンクに入っていても、別々に試運転できる。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void twoFramesCanShareAChunk(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        force(level, r.at(17, 0, 0), true);
        barrelToPort(level, r, Items.DIAMOND, 27);
        CompressBench close = bench(helper, f.pos().east(15), Direction.SOUTH);
        helper.assertTrue(says(close.show(true), CompressText.TWO_FRAMES), "1 列だけ重なる");
        refused(helper, close, CompressText.TWO_FRAMES);
        refused(helper, f, CompressText.TWO_FRAMES);
        level.removeBlock(close.pos(), false);
        CompressBench g = bench(helper, f.pos().east(17), Direction.SOUTH);
        none(helper, g.show(true), "離せば出せる");
        CompressRegion s = g.region();
        barrelToPort(level, s, Items.EMERALD, 27);
        LevelChunk shared = level.getChunkAt(s.origin());
        helper.assertTrue(chunks(level, r).contains(shared), "同じチャンクに入っている");
        Map<String, String> before = contents(level, r), other = contents(level, s);
        none(helper, f.start(), "始める");
        none(helper, g.start(), "もう 1 つも始める");
        helper.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    for (CompressBench b : List.of(f, g)) helper.assertTrue(b.running() && b.ticks() > 100, "どちらも動く: " + b.ticks() + " " + b.message());
                    helper.assertValueEqual(kept(shared), 2, "どちらの元の構造も、チャンクに付いている");
                    f.stop(null);
                    helper.assertValueEqual(contents(level, r), before, "やめたほうだけ戻る"); // この後は、外の機械として、いつもの速さで動く
                    helper.assertTrue(g.running() && kept(shared) == 1, "もう一方は続く");
                })
                .thenIdle(5)
                .thenExecute(() -> {
                    helper.assertTrue(g.running(), "続いている: " + g.message());
                    g.stop(null);
                    helper.assertValueEqual(contents(level, s), other, "戻る");
                    helper.assertTrue(contents(level, r).keySet().equals(before.keySet()) && held(level, r.at(13, 2, 8)) > 27 * 64 - 3, "先に戻したほうは、いつもの速さで動いているだけ");
                    helper.assertTrue(!shared.hasData(ModRegistries.COMPRESS_TRIAL), "何も残らない");
                })
                .thenSucceed();
    }

    /** チャンクの保存に付いている、始める前の構造の数。 */
    private static int kept(LevelChunk chunk) {
        return chunk.getExistingData(ModRegistries.COMPRESS_TRIAL).map(t -> t.getList("Parts", 10).size()).orElse(0);
    }

    /** 枠の 4 つのチャンクに 1 つずつある、樽 → ホッパー → 樽。上の樽の位置を返す。 */
    private static List<BlockPos> fourBarrels(ServerLevel level, CompressRegion r) {
        List<BlockPos> out = new ArrayList<>();
        for (int x : new int[]{EDGE_X - 2, EDGE_X + 6}) for (int z : new int[]{EDGE_Z - 3, EDGE_Z + 3}) {
            BlockPos p = r.at(x, 3, z);
            level.setBlockAndUpdate(p.below(2), Blocks.BARREL.defaultBlockState());
            level.setBlockAndUpdate(p.below(), Blocks.HOPPER.defaultBlockState());
            level.setBlockAndUpdate(p, Blocks.BARREL.defaultBlockState());
            ((BarrelBlockEntity) level.getBlockEntity(p)).setItem(0, new ItemStack(Items.DIAMOND, 64));
            out.add(p);
        }
        return out;
    }

    /** 枠のチャンクの 1 つだけが、試運転の途中で読み込みから外れる。残りはすぐに、外れた分は次に読み込んだときに、始める前に戻る。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void eachChunkOfTheFrameComesBackOnItsOwn(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.EMERALD, 1);
        List<BlockPos> barrels = fourBarrels(level, r);
        Map<String, String> before = contents(level, r);
        LevelChunk first = level.getChunkAt(r.origin());
        BlockPos in = barrels.getFirst();
        helper.assertTrue(level.getChunkAt(in) == first && barrels.stream().map(level::getChunkAt).distinct().count() == 4, "4 つのチャンクに 1 つずつ");
        none(helper, f.start(), "始める");
        helper.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    for (BlockPos p : barrels) helper.assertTrue(inside(f, () -> held(level, p)) < 60, "どのチャンクの分も動いている: " + p);
                    f.inside(() -> Block.popResource(level, r.at(10, 4, 4), new ItemStack(Items.DIAMOND)));
                    NeoForge.EVENT_BUS.post(new ChunkEvent.Unload(first));
                    helper.assertTrue(!f.running() && says(f.message(), CompressText.UNLOADED), "やめる: " + f.message());
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertTrue(r.entities(level).isEmpty(), "仮の物は残らない: " + r.entities(level));
                    for (BlockPos p : barrels) helper.assertTrue(p == in ? held(level, p) < 60 : held(level, p) > 61, "残ったチャンクの分だけが戻る: " + p + " " + held(level, p));
                    for (LevelChunk c : chunks(level, r)) helper.assertValueEqual(kept(c), c == first ? 1 : 0, "戻していない分だけが付いている: " + c.getPos());
                    NeoForge.EVENT_BUS.post(new ChunkEvent.Load(first, false));
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertValueEqual(contents(level, r).keySet(), before.keySet(), "全部、始める前に戻る");
                    for (BlockPos p : barrels) helper.assertTrue(held(level, p) > 61 && held(level, p) + held(level, p.below(2)) >= 63, "中身も戻る: " + p + " " + held(level, p)); // ホッパーが 1 つ持っていることがある
                    helper.assertTrue(diamonds(level, r) <= 4 * 64, "増えない: " + diamonds(level, r));
                    helper.assertValueEqual(kept(first), 0, "何も残らない");
                    none(helper, f.start(), "もう一度始められる");
                    f.stop(null);
                })
                .thenSucceed();
    }

    /** 保存の途中のファイル。ふだんは、すぐに消える。 */
    private static Path pending(ServerLevel level) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve("lunex_compress/pending.nbt");
    }

    /** {@code action} が最初のチャンクを保存するときにあった、保存の途中のファイル。 */
    private static byte[] pendingDuring(ServerLevel level, Runnable action) {
        List<byte[]> seen = new ArrayList<>();
        Consumer<ChunkDataEvent.Save> spy = e -> {
            if (seen.isEmpty() && Files.exists(pending(level))) seen.add(read(pending(level)));
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, ChunkDataEvent.Save.class, spy);
        try {
            action.run();
        } finally {
            NeoForge.EVENT_BUS.unregister(spy);
        }
        return seen.isEmpty() ? null : seen.getFirst();
    }

    private static byte[] read(Path p) {
        try {
            return Files.readAllBytes(p);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 途中で落ちたときと同じファイルを置いて、ワールドを始めるときの処理を呼ぶ。 */
    private static void restartWith(GameTestHelper helper, byte[] file) {
        try {
            Files.write(pending(helper.getLevel()), file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        FrameCommit.recover(helper.getLevel().getServer());
        helper.assertTrue(!Files.exists(pending(helper.getLevel())), "ファイルは片付く");
    }

    /** ディスクに保存された、枠の中の BE の種類。 */
    private static List<String> onDisk(ServerLevel level, CompressRegion r) {
        List<String> out = new ArrayList<>();
        for (LevelChunk c : chunks(level, r)) for (Tag t : level.getChunkSource().chunkMap.read(c.getPos()).join().orElseThrow().getList("block_entities", 10)) {
            CompoundTag be = (CompoundTag) t;
            if (r.contains(new BlockPos(be.getInt("x"), be.getInt("y"), be.getInt("z")))) out.add(be.getString("id"));
        }
        return out;
    }

    /**
     * 圧縮するときも元に戻すときも、枠の 4 つのチャンクは、その場でまとめて保存される。その途中で落ちて、一部のチャンクだけが保存されていても、次に始める
     * ときに、圧縮マシンか元の構造の、どちらか一方だけになる。
     */
    @GameTest(template = TEMPLATE, timeoutTicks = 6000)
    public static void aFrameAcrossChunksIsSavedAsOne(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        List<BlockPos> barrels = fourBarrels(level, r);
        Map<String, String> before = contents(level, r);
        List<CompoundTag> trial = new ArrayList<>();
        byte[][] file = new byte[1][];
        none(helper, f.start(), "始める");
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(f.result() != null && f.result().exact(), "くり返しを見つける: " + f.message()))
                .thenExecute(() -> {
                    for (LevelChunk c : chunks(level, r)) trial.add(c.getData(ModRegistries.COMPRESS_TRIAL));
                    helper.assertTrue(trial.size() == 4 && trial.stream().allMatch(t -> t.getList("Parts", 10).size() == 1), "4 つのチャンクに、元の構造が付いている");
                    file[0] = pendingDuring(level, () -> none(helper, f.compress(), "圧縮する"));
                    helper.assertTrue(file[0] != null && !Files.exists(pending(level)), "決まった結果を書いてから保存し、終われば消す");
                    helper.assertValueEqual(onDisk(level, r), List.of("lunex:compressed_machine"), "もう保存されている");
                    Map<String, String> compressed = contents(level, r);
                    // 落ちたときのディスク: 圧縮マシンのチャンクは試運転の途中のまま、ほかも一部は元の構造のまま
                    level.removeBlock(r.output(), false);
                    fourBarrels(level, r);
                    for (int i = 0; i < 4; i++) chunks(level, r).get(i).setData(ModRegistries.COMPRESS_TRIAL, trial.get(i));
                    for (LevelChunk c : chunks(level, r)) NeoForge.EVENT_BUS.post(new ChunkEvent.Load(c, false));
                    restartWith(helper, file[0]);
                    helper.assertValueEqual(contents(level, r), compressed, "圧縮マシンだけになる");
                    helper.assertValueEqual(onDisk(level, r), List.of("lunex:compressed_machine"), "それも保存されている");
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    helper.assertValueEqual(contents(level, r).size(), 1, "後から、元の構造が戻ってこない");
                    level.setBlockAndUpdate(barrels.getFirst(), Blocks.STONE.defaultBlockState());
                    restartWith(helper, file[0]);
                    helper.assertTrue(level.getBlockState(barrels.getFirst()).is(Blocks.STONE), "その後に保存されたワールドは、古いファイルで上書きしない");
                    level.removeBlock(barrels.getFirst(), false);
                    // 枠がずれていれば、そろう場所を教える。どの側からでもよい
                    level.removeBlock(f.pos(), false);
                    CompressBench away = bench(helper, r.at(5, 0, -1), Direction.NORTH);
                    away.show(true);
                    List<Component> told = away.undo();
                    helper.assertTrue(says(told, CompressText.OTHER_PLACE), "ずれていれば断る: " + told);
                    int[] at = Arrays.stream(((TranslatableContents) told.getFirst().getContents()).getArgs()[0].toString().split(", ")).mapToInt(Integer::parseInt).toArray();
                    level.removeBlock(away.pos(), false);
                    CompressBench g = bench(helper, new BlockPos(at[0], at[1], at[2]), Direction.NORTH);
                    g.show(true);
                    UUID id = machine(helper, f).engine().id();
                    BlockState machine = level.getBlockState(r.output());
                    file[0] = pendingDuring(level, () -> none(helper, g.undo(), "教えた場所からなら戻せる"));
                    helper.assertTrue(file[0] != null && !Files.exists(pending(level)), "戻すときも同じ");
                    helper.assertValueEqual(contents(level, r), before, "元に戻る");
                    helper.assertTrue(onDisk(level, r).stream().noneMatch(s -> s.equals("lunex:compressed_machine")) && onDisk(level, r).size() > 12, "もう保存されている: " + onDisk(level, r));
                    // 落ちたときのディスク: 圧縮マシンがまだあり、元の構造は一部だけ
                    level.setBlockAndUpdate(r.output(), machine);
                    for (BlockPos p : barrels.subList(0, 2)) level.removeBlock(p, false);
                    restartWith(helper, file[0]);
                    helper.assertValueEqual(contents(level, r), before, "元の構造だけになる");
                    Path files = level.getServer().getWorldPath(LevelResource.ROOT).resolve("lunex_compress/structures");
                    helper.assertTrue(!Files.exists(files.resolve(id + ".nbt")) && Files.exists(files.resolve(id + ".used.nbt")), "二度は戻せない");
                })
                .thenSucceed();
    }

    /** ワールドの保存が止められている間（バックアップ中など）は、圧縮も元に戻すこともしない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 6000)
    public static void nothingIsCompressedWhileSavingIsOff(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        ServerLevel level = helper.getLevel();
        none(helper, f.start(), "始める");
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(f.result() != null, "決まる: " + f.message()))
                .thenExecute(() -> {
                    level.noSave = true;
                    try {
                        helper.assertTrue(says(f.compress(), CompressText.SAVING_IS_OFF) && f.running(), "断って、試運転は続ける");
                    } finally {
                        level.noSave = false;
                    }
                    none(helper, f.compress(), "圧縮する");
                    level.noSave = true;
                    try {
                        helper.assertTrue(says(f.undo(), CompressText.SAVING_IS_OFF), "断る");
                    } finally {
                        level.noSave = false;
                    }
                    machine(helper, f);
                    none(helper, f.undo(), "元に戻す");
                })
                .thenSucceed();
    }

    /** 試運転の間も、元の画面で中を見られる。見ても、触っても、機械は変わらない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void theInsideCanBeSeenButNotTouched(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 27);
        level.setBlockAndUpdate(r.at(4, 1, 4), Blocks.TRAPPED_CHEST.defaultBlockState());
        level.setBlockAndUpdate(r.at(4, 1, 6), Blocks.STONE.defaultBlockState());
        TestPlayer player = TestPlayer.join(helper, r.at(12, 1, 6).getCenter());
        player.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIRT, 64));
        none(helper, f.start(), "始める");
        BlockPos barrel = r.at(13, 2, 8);
        int[] seen = new int[1];
        helper.startSequence().thenIdle(1)
                .thenExecute(() -> {
                    player.received(Object.class);
                    player.use(barrel);
                    AbstractContainerMenu menu = watching(helper, player, MenuType.GENERIC_9x3);
                    seen[0] = shown(menu, 27);
                    helper.assertValueEqual(seen[0], inside(f, () -> held(level, barrel)), "同じ数が見える");
                    helper.assertValueEqual(menu.getSlot(27 + 27).getItem().getCount(), 64, "持ち物の欄には、本人の物が見える");
                    for (ClickType type : ClickType.values()) for (int slot : new int[]{0, 1, 26, 54, -999}) player.player.connection.handleContainerClick(
                            new ServerboundContainerClickPacket(menu.containerId, menu.getStateId(), slot, 0, type, ItemStack.EMPTY, new Int2ObjectOpenHashMap<>()));
                    helper.assertTrue(!menu.clickMenuButton(player.player, 0), "ボタンも効かない");
                    helper.assertTrue(menu.getCarried().isEmpty(), "つかめない");
                    helper.assertValueEqual(inside(f, () -> held(level, barrel)), seen[0], "取れない・入れられない");
                    helper.assertValueEqual(player.player.getMainHandItem().getCount(), 64, "手の物も動かない");
                    helper.assertTrue(!level.getBlockState(barrel).getValue(BarrelBlock.OPEN), "本物の樽は開かない");
                })
                .thenIdle(40)
                .thenExecute(() -> {
                    AbstractContainerMenu menu = watching(helper, player, MenuType.GENERIC_9x3);
                    helper.assertValueEqual(shown(menu, 27), inside(f, () -> held(level, barrel)), "動くにつれて変わる");
                    helper.assertTrue(inside(f, () -> held(level, barrel)) < seen[0], "機械は動いている");
                    List<Object> got = player.received(Object.class);
                    helper.assertTrue(got.stream().anyMatch(o -> o instanceof ClientboundOpenScreenPacket s && s.getType() == MenuType.GENERIC_9x3 && s.getContainerId() == menu.containerId), "クライアントでも、樽の画面が開く");
                    helper.assertTrue(got.stream().anyMatch(o -> o instanceof ClientboundContainerSetContentPacket s && s.getContainerId() == menu.containerId && s.getItems().size() == 63), "中身が届く");
                    helper.assertTrue(got.stream().anyMatch(o -> o instanceof ClientboundContainerSetSlotPacket s && s.getContainerId() == menu.containerId && s.getSlot() < 27), "減った分も届く");
                    player.moveTo(level, r.at(5, 1, 5).getCenter());
                    player.use(r.at(4, 1, 4));
                    watching(helper, player, MenuType.GENERIC_9x3);
                })
                .thenIdle(5)
                .thenExecute(() -> {
                    watching(helper, player, MenuType.GENERIC_9x3);
                    helper.assertValueEqual(inside(f, () -> level.getSignal(r.at(4, 1, 4), Direction.UP)), 0, "見ている間も、罠のチェストは信号を出さない");
                    player.player.closeContainer();
                    player.notices();
                    player.use(r.at(4, 1, 6));
                    helper.assertTrue(player.player.containerMenu == player.player.inventoryMenu, "中身のない物は開かない");
                    helper.assertTrue(level.getBlockState(r.at(4, 2, 6)).isAir(), "手の土は置けない");
                })
                .thenIdle(1) // サーバーは、tick の終わりにまとめて送る
                .thenExecute(() -> {
                    helper.assertTrue(player.notices().contains(CompressText.LOCKED.with().getString()), "理由を出す");
                    player.moveTo(level, r.at(12, 1, 6).getCenter());
                    player.use(barrel);
                    watching(helper, player, MenuType.GENERIC_9x3);
                    helper.assertTrue(f.running() && f.speed() == TrialBubble.FAST, "試運転は、10 倍のまま続いている");
                    f.stop(null);
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertTrue(player.player.containerMenu == player.player.inventoryMenu, "試運転が終わると閉じる");
                    player.use(barrel);
                    helper.assertTrue(player.player.containerMenu instanceof ChestMenu, "やめれば、触れる画面が開く");
                })
                .thenSucceed();
    }

    /** かまどの火と進みは、元の画面と同じパケットで届く。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void theFurnaceScreenShowsItsFire(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 27);
        BlockPos p = r.at(4, 1, 4);
        level.setBlockAndUpdate(p, Blocks.FURNACE.defaultBlockState());
        FurnaceBlockEntity furnace = (FurnaceBlockEntity) level.getBlockEntity(p);
        furnace.setItem(0, new ItemStack(Items.RAW_IRON, 8));
        furnace.setItem(1, new ItemStack(Items.COAL, 2));
        TestPlayer player = TestPlayer.join(helper, r.at(5, 1, 5).getCenter());
        none(helper, f.start(), "始める");
        none(helper, f.setSpeed(1), "等速");
        helper.startSequence().thenIdle(100)
                .thenExecute(() -> {
                    player.received(Object.class);
                    player.use(p);
                    helper.assertValueEqual(shown(watching(helper, player, MenuType.FURNACE), 1), 8, "粗鉄の数");
                })
                .thenIdle(30)
                .thenExecute(() -> {
                    int[] data = new int[4], times = new int[4];
                    for (ClientboundCustomPayloadPacket c : player.received(ClientboundCustomPayloadPacket.class)) if (c.payload() instanceof AdvancedContainerSetDataPayload d) { // NeoForge は、数をこの形で送る
                        data[d.dataId()] = d.value();
                        times[d.dataId()]++;
                    }
                    helper.assertTrue(data[0] > 1300 && data[1] == 1600, "火の残り: " + data[0] + " / " + data[1]);
                    helper.assertTrue(data[2] > 60 && data[2] < 190 && times[2] > 20, "進みが、毎 tick 届く: " + data[2] + "（" + times[2] + " 回）");
                })
                .thenSucceed();
    }

    /** MOD の画面も、開くためのデータごと、そのまま開く。画面から届く設定は受け取らない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 20000) // 最後に、実時間で 1 秒待つ
    public static void modScreensOpenButTheirSettingsAreIgnored(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 27);
        TestPlayer player = TestPlayer.join(helper, r.at(5, 1, 5).getCenter());
        none(helper, f.start(), "始める");
        // 始めるときは断る Lunex の機械を、ほかの MOD の代わりに後から置く
        BlockPos p = r.at(4, 1, 4), printer = r.at(6, 1, 4);
        f.inside(() -> {
            level.setBlockAndUpdate(p, ModRegistries.PROBE_BLOCK.get().defaultBlockState());
            level.setBlockAndUpdate(printer, ModRegistries.BIO_PRINTER_BLOCK.get().defaultBlockState());
        });
        ProbeBlockEntity probe = (ProbeBlockEntity) inside(f, () -> level.getBlockEntity(p));
        CustomPacketPayload setting = new ProbeUpdateC2SPacket(p, ProbeUpdateC2SPacket.Action.SET_NAME, null, "changed");
        helper.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    helper.assertTrue(player.wire(setting), "見ていないときは届く");
                    player.received(Object.class);
                    player.use(p);
                    AbstractContainerMenu menu = player.player.containerMenu;
                    helper.assertTrue(menu != player.player.inventoryMenu && !(menu instanceof TrialViewMenu) && BuiltInRegistries.MENU.getKey(menu.getType()).getNamespace().equals(Lunex.MODID), "元の画面: " + menu);
                    helper.assertTrue(!player.wire(setting), "見ている間は、MOD のパケットを受け取らない");
                    player.send(setting);
                    helper.assertValueEqual(probe.getNetworkTag(), "", "届いても、元の画面とは見なされない");
                    player.player.closeContainer();
                    helper.assertTrue(!player.wire(setting), "閉じるときに送ってくる設定も受け取らない");
                })
                .thenIdle(1)
                .thenExecute(() -> {
                    List<AdvancedOpenScreenPayload> opened = player.received(ClientboundCustomPayloadPacket.class).stream()
                            .map(ClientboundCustomPayloadPacket::payload).filter(AdvancedOpenScreenPayload.class::isInstance).map(AdvancedOpenScreenPayload.class::cast).toList();
                    helper.assertValueEqual(opened.size(), 1, "開くパケットは 1 つ");
                    helper.assertValueEqual(new FriendlyByteBuf(Unpooled.wrappedBuffer(opened.getFirst().additionalData())).readBlockPos(), p, "MOD が渡すデータも届く");
                    player.use(printer);
                    helper.assertTrue(!(player.player.containerMenu instanceof TrialViewMenu) && player.player.containerMenu != player.player.inventoryMenu, "ほかの画面も、続けて開ける");
                    player.player.closeContainer();
                })
                .thenWaitUntil(() -> helper.assertTrue(player.wire(setting), "しばらくすると、また届く"))
                .thenExecute(() -> {
                    f.stop(null);
                    helper.assertTrue(level.getBlockState(p).isAir(), "試運転の間に置いた物は、残らない");
                    level.setBlockAndUpdate(p, ModRegistries.PROBE_BLOCK.get().defaultBlockState());
                    player.use(p);
                    helper.assertTrue(player.wire(setting), "触れる画面では届く");
                    helper.assertValueEqual(((ProbeBlockEntity) level.getBlockEntity(p)).getNetworkTag(), "changed", "やめれば変えられる");
                })
                .thenSucceed();
    }

    /** 右クリックで中身が出る物や、切り替わる物は、画面を探すために触っても変わらない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void lookingForAScreenChangesNothing(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 27);
        BlockPos jukebox = r.at(4, 1, 4), lever = r.at(6, 1, 4), lamp = r.at(7, 1, 4), shelf = r.at(4, 1, 7);
        for (int x = 3; x <= 8; x++) level.setBlockAndUpdate(r.at(x, 0, 4), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(jukebox, Blocks.JUKEBOX.defaultBlockState());
        ((JukeboxBlockEntity) level.getBlockEntity(jukebox)).setTheItem(new ItemStack(Items.MUSIC_DISC_CAT));
        level.setBlockAndUpdate(lever, Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.FLOOR));
        level.setBlockAndUpdate(lamp, Blocks.REDSTONE_LAMP.defaultBlockState());
        level.setBlockAndUpdate(shelf, Blocks.CHISELED_BOOKSHELF.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH));
        ((ChiseledBookShelfBlockEntity) level.getBlockEntity(shelf)).setItem(0, new ItemStack(Items.BOOK));
        TestPlayer player = TestPlayer.join(helper, r.at(5, 1, 5).getCenter());
        none(helper, f.start(), "始める");
        helper.startSequence().thenIdle(5)
                .thenExecute(() -> {
                    for (int i = 0; i < 2; i++) for (BlockPos p : new BlockPos[]{jukebox, lever, shelf}) {
                        BlockState before = level.getBlockState(p);
                        for (Direction side : new Direction[]{Direction.UP, Direction.NORTH}) player.player.gameMode.useItemOn(player.player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND,
                                new BlockHitResult(new Vec3(p.getX() + 0.9, p.getY() + 0.9, p.getZ()), side, p, false));
                        helper.assertValueEqual(level.getBlockState(p), before, "変わらない");
                        player.player.closeContainer();
                    }
                    helper.assertTrue(inside(f, () -> ((JukeboxBlockEntity) level.getBlockEntity(jukebox)).getTheItem()).is(Items.MUSIC_DISC_CAT), "レコードは入ったまま");
                    helper.assertTrue(inside(f, () -> ((ChiseledBookShelfBlockEntity) level.getBlockEntity(shelf)).getItem(0)).is(Items.BOOK), "本も入ったまま");
                    helper.assertTrue(inside(f, () -> r.entities(level)).isEmpty() && r.entities(level).isEmpty(), "落ちた物もない");
                    helper.assertTrue(player.player.getInventory().isEmpty(), "手にも入らない");
                })
                .thenIdle(5)
                .thenExecute(() -> {
                    helper.assertTrue(!level.getBlockState(lamp).getValue(RedstoneLampBlock.LIT), "隣のランプもつかない");
                    helper.assertTrue(inside(f, () -> r.entities(level)).isEmpty() && f.running(), "試運転は続いている: " + f.message());
                    f.stop(null);
                    player.use(lever);
                    helper.assertTrue(level.getBlockState(lever).getValue(LeverBlock.POWERED), "やめれば動かせる");
                })
                .thenSucceed();
    }

    /** 元の画面（{@code type}）を、見るだけで開いている。 */
    static AbstractContainerMenu watching(GameTestHelper helper, TestPlayer player, MenuType<?> type) {
        AbstractContainerMenu menu = player.player.containerMenu;
        helper.assertTrue(menu != player.player.inventoryMenu && !(menu instanceof ChestMenu) && !(menu instanceof FurnaceMenu) && !(menu instanceof TrialViewMenu), "見るだけで開く: " + menu);
        helper.assertTrue(menu.getType() == type, "元と同じ画面: " + BuiltInRegistries.MENU.getKey(menu.getType()));
        return menu;
    }

    // ==========================================
    // 枠の時計・材料
    // ==========================================

    /** 樽の中身を、ホッパーで隣へ送る。1 個に 8 tick。 */
    private static BarrelBlockEntity feeding(ServerLevel level, BlockPos hopper) {
        level.setBlockAndUpdate(hopper, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST));
        level.setBlockAndUpdate(hopper.east(), Blocks.CHEST.defaultBlockState());
        level.setBlockAndUpdate(hopper.above(), Blocks.BARREL.defaultBlockState());
        BarrelBlockEntity barrel = (BarrelBlockEntity) level.getBlockEntity(hopper.above());
        for (int i = 0; i < 27; i++) barrel.setItem(i, new ItemStack(Items.DIAMOND, 64));
        return barrel;
    }

    private static void press(ServerLevel level, BlockPos p) {
        level.setBlockAndUpdate(p.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(p, Blocks.STONE_BUTTON.defaultBlockState().setValue(ButtonBlock.FACE, AttachFace.FLOOR).setValue(ButtonBlock.POWERED, true));
        level.scheduleTick(p, Blocks.STONE_BUTTON, 20);
    }

    private static boolean pressed(ServerLevel level, BlockPos p) {
        return level.getBlockState(p).getValue(ButtonBlock.POWERED);
    }

    /** 速いのは枠の中だけ。ワールドの時刻も、外の機械・モブ・落ちた物も、ほかの人がいても、元の速さのまま。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void onlyTheFrameRunsFaster(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 1);
        BlockPos in = r.at(4, 1, 4), out = r.at(4, 1, -8), button = r.at(8, 1, 4), outerButton = r.at(8, 1, -8), piston = r.at(10, 1, 4);
        feeding(level, in);
        BarrelBlockEntity outer = feeding(level, out);
        level.setBlockAndUpdate(piston, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.UP));
        TestPlayer.join(helper, r.at(8, 1, -6).getCenter());
        TestPlayer.join(helper, r.at(10, 1, -6).getCenter());
        Pig pig = new Pig(EntityType.PIG, level);
        pig.setPos(r.at(4, 6, -8).getCenter());
        pig.setNoGravity(true);
        pig.setNoAi(true);
        pig.setAge(-10000); // 子豚は、1 回動くたびに 1 つ育つ
        level.addFreshEntity(pig);
        helper.assertTrue(!f.setSpeed(TrialBubble.FAST).isEmpty(), "試運転の前は変えられない");
        none(helper, f.start(), "始める");
        ItemEntity[] born = new ItemEntity[1];
        long[] at = new long[7];
        LongSupplier[] all = {level::getGameTime, level::getDayTime, () -> outer.countItem(Items.DIAMOND), pig::getAge, f::ticks,
                () -> inside(f, () -> held(level, in.above())), () -> born[0].getAge()};
        helper.startSequence().thenIdle(1)
                .thenExecute(() -> {
                    f.inside(() -> {
                        press(level, button);
                        level.setBlockAndUpdate(piston.east(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                        born[0] = new ItemEntity(level, r.at(4, 8, 4).getX(), Y + 8, r.at(4, 8, 4).getZ(), new ItemStack(Items.DIRT), 0, 0, 0);
                        born[0].setNoGravity(true);
                        level.addFreshEntity(born[0]);
                        helper.assertTrue(level.getGameTime() == all[0].getAsLong(), "動かしていない間は、ワールドの時刻");
                    });
                    press(level, outerButton);
                    for (int i = 0; i < all.length; i++) at[i] = all[i].getAsLong();
                })
                .thenIdle(4)
                .thenExecute(() -> {
                    helper.assertTrue(!pressed(level, button) && pressed(level, outerButton), "予約された tick も、中だけが速い");
                    helper.assertTrue(level.getBlockState(piston).getValue(PistonBaseBlock.EXTENDED) && level.getBlockState(piston.above()).is(Blocks.PISTON_HEAD), "ピストンも動く");
                })
                .thenIdle(76)
                .thenExecute(() -> {
                    helper.assertTrue(f.running(), "動いている: " + f.message());
                    helper.assertTrue(!pressed(level, outerButton), "外のボタンは、いつもの時間で戻る");
                    // 枠の速さは、ほかの試験で混んでいると 10 倍に届かないことがある。中の物は、枠の時計と比べる
                    long passed = f.ticks() - at[4];
                    helper.assertTrue(passed > 240 && passed <= 810, "枠は速い: " + passed);
                    long[] want = {80, 80, -10, 80, passed, -passed / 8, passed};
                    long real = level.getGameTime() - at[0];
                    helper.assertTrue(Math.abs(real - 80) <= 1, "ワールドの時刻: " + real);
                    for (int i = 1; i < all.length; i++) {
                        long moved = all[i].getAsLong() - at[i];
                        helper.assertTrue(Math.abs(moved - want[i]) <= Math.max(1, Math.abs(want[i]) / 40), i + " 番目: " + moved + "（期待 " + want[i] + "）");
                    }
                    none(helper, f.setSpeed(1), "等速");
                    at[4] = f.ticks();
                })
                .thenIdle(40)
                .thenExecute(() -> {
                    helper.assertValueEqual(f.ticks() - at[4], 40L, "等速");
                    level.removeBlock(f.pos(), false);
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertTrue(held(level, in.above()) >= 27 * 64 - 1, "SimpleMachine を壊しても、始める前に戻る: " + held(level, in.above()));
                    pig.discard();
                })
                .thenSucceed();
    }

    /** 枠の中の MOD が例外を出しても、ワールドは落ちず、機械は始める前に戻る。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void aCrashInsideOnlyStopsTheTrial(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 27);
        none(helper, f.start(), "始める");
        long now = level.getGameTime();
        helper.startSequence().thenIdle(5)
                .thenExecute(() -> f.inside(() -> level.addFreshEntity(new ItemEntity(level, r.at(6, 4, 4).getX(), Y + 4, r.at(6, 4, 4).getZ(), new ItemStack(Items.DIRT)) {
                    @Override
                    public void tick() {
                        throw new IllegalStateException("試験のための例外");
                    }
                })))
                .thenIdle(3)
                .thenExecute(() -> {
                    helper.assertTrue(!f.running() && says(f.message(), CompressText.CRASHED), "やめる: " + f.message());
                    helper.assertTrue(level.getGameTime() - now <= 10, "時刻も元のまま");
                    helper.assertValueEqual(diamonds(level, r), 27 * 64, "始める前に戻る");
                    helper.assertTrue(r.entities(level).isEmpty(), "何も残らない");
                    none(helper, f.start(), "もう一度始められる");
                })
                .thenIdle(5)
                .thenExecute(() -> helper.assertTrue(f.ticks() >= 40, "また動く: " + f.ticks()))
                .thenSucceed();
    }

    /** 1 つの Probe に 2 種類の見本を付けると、その割合で混ぜて出す。片方が入らなくなっても、もう片方は止まらない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void aFewItemsAreEnoughToTry(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 1);
        for (int z : new int[]{4, 6, 10}) {
            ProbePort port = port(level, r.at(0, 2, z), true);
            port.sample(FlowKey.of(Items.RAW_IRON), 16);
            port.sample(FlowKey.of(Items.COAL), 2);
        }
        level.setBlockAndUpdate(r.at(1, 2, 4), Blocks.BARREL.defaultBlockState()); // 押し込む
        level.setBlockAndUpdate(r.at(1, 2, 6), Blocks.FURNACE.defaultBlockState().setValue(FurnaceBlock.FACING, Direction.EAST)); // 横からは燃料だけが入る
        level.setBlockAndUpdate(r.at(0, 1, 10), Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST)); // 吸い出す
        level.setBlockAndUpdate(r.at(1, 1, 10), Blocks.BARREL.defaultBlockState());
        List<Map<String, String>> before = new ArrayList<>();
        helper.startSequence().thenIdle(30)
                .thenExecute(() -> {
                    before.add(contents(level, r));
                    for (BlockPos p : new BlockPos[]{r.at(1, 2, 4), r.at(1, 1, 10)}) helper.assertTrue(((BarrelBlockEntity) level.getBlockEntity(p)).isEmpty(), "始めるまでは、材料は流れない: " + before);
                    none(helper, f.start(), "始める");
                })
                .thenIdle(60)
                .thenExecute(() -> {
                    f.inside(() -> {
                        for (BlockPos p : new BlockPos[]{r.at(1, 2, 4), r.at(1, 1, 10)}) {
                            BarrelBlockEntity barrel = (BarrelBlockEntity) level.getBlockEntity(p);
                            int iron = barrel.countItem(Items.RAW_IRON), coal = barrel.countItem(Items.COAL);
                            helper.assertTrue(coal > 0 && Math.abs(iron - coal * 8) <= 24, "8 対 1: 粗鉄 " + iron + "、石炭 " + coal);
                            helper.assertTrue(p.getY() == r.at(0, 1, 0).getY() || iron + coal > 18, "見本の数より多く出る: " + (iron + coal));
                        }
                        ItemStack fuel = ((FurnaceBlockEntity) level.getBlockEntity(r.at(1, 2, 6))).getItem(1);
                        helper.assertTrue(fuel.is(Items.COAL) && fuel.getCount() == 64, "粗鉄が入らなくても、石炭は入り続ける: " + fuel);
                    });
                    f.stop(null);
                    helper.assertValueEqual(String.valueOf(contents(level, r)), String.valueOf(before.getFirst()), "見本は減らない");
                })
                .thenSucceed();
    }

    /** 電線や配管の網は、MOD がサーバーの tick でまとめて動かす。枠の中の網も動き、速さをそろえるために、自動で等速になる。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void networksRunWithTheWorldSoTheTrialSlowsDown(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 27);
        BlockPos from = r.at(4, 1, 4), to = r.at(8, 1, 4);
        for (BlockPos p : new BlockPos[]{from, to}) level.setBlockAndUpdate(p, Blocks.BARREL.defaultBlockState());
        ((BarrelBlockEntity) level.getBlockEntity(from)).setItem(0, new ItemStack(Items.DIAMOND, 64));
        BlockCapabilityCache<IItemHandler, Direction> source = BlockCapabilityCache.create(Capabilities.ItemHandler.BLOCK, level, from, Direction.UP), target = BlockCapabilityCache.create(Capabilities.ItemHandler.BLOCK, level, to, Direction.UP);
        boolean[] on = new boolean[1];
        ItemEntity[] spilled = new ItemEntity[1];
        Consumer<ServerTickEvent.Post> network = e -> { // 1 tick に 1 個ずつ運ぶ網
            if (!on[0] || source.getCapability() == null || target.getCapability() == null) return;
            ItemHandlerHelper.insertItem(target.getCapability(), source.getCapability().extractItem(0, 1, false), false);
            if (spilled[0] != null) return;
            spilled[0] = new ItemEntity(level, r.at(6, 3, 8).getX(), Y + 3, r.at(6, 3, 8).getZ(), new ItemStack(Items.DIAMOND), 0, 0, 0);
            spilled[0].setNoGravity(true);
            level.addFreshEntity(spilled[0]);
        };
        NeoForge.EVENT_BUS.addListener(network);
        none(helper, f.start(), "始める");
        long[] at = new long[2];
        helper.startSequence().thenIdle(10)
                .thenExecute(() -> {
                    helper.assertValueEqual(f.speed(), TrialBubble.FAST, "網がなければ、10 倍のまま");
                    on[0] = true;
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    helper.assertValueEqual(f.speed(), 1, "等速になる");
                    helper.assertTrue(says(f.setSpeed(TrialBubble.FAST), CompressText.JOINT_ONLY_NORMAL), "倍速には戻せない");
                    helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, r.box().inflate(8)).isEmpty() && inside(f, () -> r.entities(level)).equals(List.of(spilled[0])), "網がこぼした物も、中の物");
                    at[0] = f.ticks();
                    at[1] = inside(f, () -> held(level, to));
                })
                .thenIdle(40)
                .thenExecute(() -> {
                    helper.assertTrue(f.running(), "続いている: " + f.message());
                    helper.assertValueEqual(f.ticks() - at[0], 40L, "枠の時計");
                    helper.assertValueEqual(inside(f, () -> held(level, to)) - at[1], 40L, "網も同じ速さ");
                    helper.assertTrue(level.getBlockEntity(to) == null, "ほかの時は、外から見えない");
                    on[0] = false;
                    f.stop(null);
                    helper.assertTrue(held(level, to) == 0 && held(level, from) == 64 && spilled[0].isRemoved(), "始める前に戻る");
                    NeoForge.EVENT_BUS.unregister(network);
                })
                .thenSucceed();
    }

    /** クライアントには、中の BE の変化も、同じチャンクの外の BE の変化も届く。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void clientsStillSeeBothSides(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 27);
        BlockPos in = r.at(4, 1, 4), out = r.at(4, 20, 4);
        for (BlockPos p : new BlockPos[]{in, out}) level.setBlockAndUpdate(p, Blocks.CAMPFIRE.defaultBlockState());
        TestPlayer player = TestPlayer.join(helper, r.at(6, 1, 6).getCenter());
        none(helper, f.start(), "始める");
        Consumer<BlockPos> cook = p -> ((CampfireBlockEntity) level.getBlockEntity(p)).placeFood(null, new ItemStack(Items.BEEF), 100000);
        helper.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    player.received(Object.class);
                    f.inside(() -> cook.accept(in));
                    cook.accept(out);
                })
                .thenIdle(5)
                .thenExecute(() -> {
                    List<BlockPos> seen = player.received(Packet.class).stream().flatMap(p -> p instanceof ClientboundBundlePacket b ? StreamSupport.stream(b.subPackets().spliterator(), false) : Stream.of(p))
                            .filter(ClientboundBlockEntityDataPacket.class::isInstance).map(p -> ((ClientboundBlockEntityDataPacket) p).getPos()).toList();
                    helper.assertTrue(seen.contains(in) && seen.contains(out), "届いた BE: " + seen);
                    helper.assertValueEqual(f.speed(), TrialBubble.FAST, "速さは変わらない");
                    level.removeBlock(out, false);
                })
                .thenSucceed();
    }

    private static <T> T face(ServerLevel level, BlockCapability<T, Direction> cap, BlockPos p, Direction d) {
        return level.getCapability(cap, p, d);
    }

    /** 電気も水も、試運転の間はいくらでも出る。使った量は工程に残り、圧縮した後は、外の発電機やタンクをつなぐ。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 6000)
    public static void powerAndWaterAreEndlessThenConnected(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        BlockPos washer = r.at(1, 2, 1), water = r.at(0, 2, 1);
        // 見本は、バケツの液体の種類だけを写す
        ProbePort.of((ProbeBlockEntity) level.getBlockEntity(water)).clearSamples();
        level.setBlockAndUpdate(washer, Blocks.STONE.defaultBlockState());
        refused(helper, f, CompressText.NO_SAMPLE); // 電力を受け取る相手もいない
        level.setBlockAndUpdate(washer, CompressDemo.WASHER.get().defaultBlockState());
        TestPlayer player = TestPlayer.join(helper, r.at(3, 3, 3).getCenter());
        player.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WATER_BUCKET));
        player.use(water);
        helper.assertTrue(player.player.getMainHandItem().is(Items.WATER_BUCKET), "手のバケツは減らない");
        Map<String, String> before = contents(level, r);
        none(helper, f.start(), "始める");
        BlockPos mp = r.output(), plant = mp.north();
        long[] at = new long[1];
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(f.result() != null && f.result().exact(), "くり返しを見つける: " + f.message()))
                .thenExecute(() -> {
                    MachineProcess p = f.result();
                    Lunex.LOGGER.info("[圧縮] 電気と水: {} tick で決まった: {}", f.ticks(), p.describe().getString());
                    long clay = count(p, false, Items.CLAY_BALL);
                    helper.assertValueEqual(count(p, true, Items.SAND), clay, "砂 1 個で 1 個");
                    helper.assertValueEqual(count(p, true, FlowKey.of(new FluidStack(Fluids.WATER, 1))), clay * DemoMachineBlock.WATER, "水");
                    helper.assertValueEqual(count(p, true, FlowKey.POWER), clay * DemoMachineBlock.USE * DemoMachineBlock.TIME, "電力");
                    helper.assertValueEqual(p.ticks(), clay * DemoMachineBlock.TIME, "時間");
                    none(helper, f.compress(), "圧縮する");
                    IFluidHandler west = face(level, Capabilities.FluidHandler.BLOCK, mp, Direction.WEST);
                    IEnergyStorage north = face(level, Capabilities.EnergyStorage.BLOCK, mp, Direction.NORTH);
                    helper.assertTrue(west != null && north != null && north.canReceive() && !north.canExtract(), "Probe のあった面が、そのままつなぎ口になる");
                    for (Direction d : Direction.values()) {
                        helper.assertTrue(d == Direction.WEST || face(level, Capabilities.FluidHandler.BLOCK, mp, d) == null, "水の口は西だけ: " + d);
                        helper.assertTrue(d == Direction.NORTH || face(level, Capabilities.EnergyStorage.BLOCK, mp, d) == null, "電気の口は北だけ: " + d);
                    }
                    helper.assertValueEqual(west.fill(new FluidStack(Fluids.LAVA, 1000), IFluidHandler.FluidAction.EXECUTE), 0, "測っていない液体は入らない");
                    helper.assertValueEqual(west.fill(new FluidStack(Fluids.WATER, 950), IFluidHandler.FluidAction.EXECUTE), 950, "水が入る");
                    helper.assertValueEqual(insert(level, mp, Direction.NORTH, Items.SAND, 20), 20, "砂が入る");
                })
                .thenIdle(120)
                .thenExecute(() -> {
                    helper.assertTrue(machine(helper, mp).engine().takeOutputs().isEmpty(), "電気がなければ動かない");
                    // 外の発電機をつなぐ
                    level.setBlockAndUpdate(plant, CompressDemo.GENERATOR.get().defaultBlockState());
                    helper.assertValueEqual(insert(level, plant, Direction.UP, Items.COAL, 1), 1, "石炭を入れる");
                    at[0] = level.getGameTime();
                })
                .thenWaitUntil(() -> helper.assertValueEqual(machine(helper, mp).saveWithoutMetadata(level.registryAccess()).getLongArray("Ready")[0], 9L, "水 950 mB で 9 個"))
                .thenExecute(() -> near(helper, level.getGameTime() - at[0], 9 * DemoMachineBlock.TIME, 0.15, "元の機械と同じ時間"))
                .thenIdle(100)
                .thenExecute(() -> {
                    helper.assertValueEqual(machine(helper, mp).engine().takeOutputs().getFirst().getCount(), 9, "水がなくなれば止まる");
                    player.moveTo(level, mp.offset(2, 1, 0).getCenter());
                    player.use(mp); // バケツは、どの面に使ってもよい
                    helper.assertTrue(player.player.getMainHandItem().is(Items.BUCKET), "手でも水を足せる: " + player.player.getMainHandItem());
                    level.removeBlock(plant, false);
                    player.received(Object.class);
                    none(helper, f.undo(), "元に戻す");
                    helper.assertValueEqual(String.valueOf(contents(level, r)), String.valueOf(before), "見本の水も、始める前のまま");
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    List<Component> said = player.received(ClientboundSystemChatPacket.class).stream().map(ClientboundSystemChatPacket::content).filter(c -> says(c, CompressText.LOST)).toList();
                    helper.assertTrue(says(said, CompressText.POWER) && said.toString().contains("mB"), "手に持てない残りは、捨てたと知らせる: " + said);
                    helper.assertTrue(level.getBlockEntity(washer) != null, "洗浄機も戻る");
                })
                .thenSucceed();
    }

    /** 発電する機械も、圧縮できる。電気は隣へ送る。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 3000)
    public static void aPowerPlantIsAMachineToo(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        level.setBlockAndUpdate(r.at(1, 1, 1), CompressDemo.GENERATOR.get().defaultBlockState());
        port(level, r.at(0, 1, 1), true).sample(FlowKey.of(Items.COAL), 1);
        port(level, r.at(1, 1, 0), false);
        none(helper, f.start(), "始める");
        BlockPos mp = r.output();
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(f.result() != null && f.result().exact(), "くり返しを見つける: " + f.message()))
                .thenExecute(() -> {
                    MachineProcess p = f.result();
                    helper.assertValueEqual(count(p, false, FlowKey.POWER), count(p, true, Items.COAL) * DemoMachineBlock.BURN * DemoMachineBlock.MAKE, "石炭 1 個の電力");
                    helper.assertValueEqual(p.ticks(), count(p, true, Items.COAL) * DemoMachineBlock.BURN, "燃える時間: " + p.describe().getString());
                    none(helper, f.compress(), "圧縮する");
                    level.setBlockAndUpdate(mp.north(), CompressDemo.WASHER.get().defaultBlockState());
                    helper.assertValueEqual(insert(level, mp, Direction.WEST, Items.COAL, 1), 1, "石炭が入る");
                })
                .thenIdle(200)
                .thenExecute(() -> {
                    int got = face(level, Capabilities.EnergyStorage.BLOCK, mp.north(), Direction.SOUTH).getEnergyStored();
                    helper.assertTrue(got >= 5000 && got <= 200 * DemoMachineBlock.MAKE, "外の機械へ送る。元より速くはならない: " + got);
                    level.removeBlock(mp.north(), false);
                })
                .thenSucceed();
    }

    // ==========================================
    // 3 回そろうまで決めない
    // ==========================================

    private static final FlowKey RAW = FlowKey.of(Items.RAW_IRON), IRON = FlowKey.of(Items.IRON_INGOT);

    /** {@code out(tick)} 個を作り終えた機械の控えを渡し、初めて決まった tick を返す。{@code seen} には、途中の回数が変わった順に入る。 */
    private static long decided(TrialMeter trial, LongUnaryOperator out, long limit, List<Integer> seen) {
        trial.passed(RAW, Direction.NORTH, true);
        trial.passed(IRON, Direction.EAST, false);
        for (long t = 0; t <= limit; t += TrialMeter.STEP) {
            long made = out.applyAsLong(t), in = made + 64;
            Map<FlowKey, Long> inside = Map.of(RAW, in - made);
            trial.point(t, Map.of(RAW, in), made == 0 ? Map.of() : Map.of(IRON, made), new TrialStock(inside, inside));
            if (seen.isEmpty() || seen.getLast() != trial.seen()) seen.add(trial.seen());
            if (trial.result() != null) return t;
        }
        return -1;
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void nothingIsDecidedBeforeThreeRepeats(GameTestHelper helper) {
        // 2,000 tick ごとに 10 個、1,000 tick から
        TrialMeter steady = new TrialMeter();
        List<Integer> seen = new ArrayList<>();
        long at = decided(steady, t -> (t + 1000) / 2000 * 10, 20000, seen);
        helper.assertTrue(at >= 7000 && at <= 7100, "2,000 tick を 3 回見てから決める: " + at);
        helper.assertTrue(steady.result().exact() && steady.result().ticks() == 2000 && count(steady.result(), false, Items.IRON_INGOT) == 10, "工程: " + steady.result().describe().getString());
        helper.assertValueEqual(seen, List.of(0, 1, 2, 3), "1 回ずつ数える");
        // 途中で速さが変わったら、変わった後の 3 回を待つ
        long changed = decided(new TrialMeter(), t -> t < 5700 ? Math.min(2, (t + 1000) / 2000) * 10 : 30 + (t - 5700) / 1500 * 10, 30000, new ArrayList<>());
        helper.assertTrue(changed >= 8700 && changed <= 8800, "変わる前の分は数えない: " + changed);
        // 乱数で変わる機械は、5 分ずつの平均が 3 回そろうまで
        TrialMeter random = new TrialMeter();
        RandomSource dice = RandomSource.create(7);
        long[] made = {0};
        long mean = decided(random, t -> made[0] += dice.nextInt(3) == 0 ? 1 : 0, 60000, new ArrayList<>());
        helper.assertTrue(mean >= 18000 && !random.result().exact(), "5 分を 3 回: " + mean);
        double each = 20 * 3.0, got = (double) random.result().ticks() / count(random.result(), false, Items.IRON_INGOT);
        helper.assertTrue(got >= each * 0.97 && got <= each * 1.2, "平均より少しだけ遅く見る: " + got + " tick に 1 個（本当は " + each + "）");
        // ためておいた電力だけで動く機械は、いつまでも決まらない。ためた分が上下するだけなら、枠の中で足りている
        for (boolean drains : new boolean[]{true, false}) {
            TrialMeter battery = new TrialMeter();
            battery.passed(IRON, Direction.EAST, false);
            for (long t = 0; t <= 20000; t += TrialMeter.STEP) {
                Map<FlowKey, Long> stock = Map.of(FlowKey.POWER, drains ? 10_000_000 - t * 40 : 5000 - t % 200 * 10);
                battery.point(t, Map.of(), t < 200 ? Map.of() : Map.of(IRON, t / 200), new TrialStock(stock, stock));
            }
            helper.assertTrue(drains == (battery.result() == null) && drains == says(battery.problem(), CompressText.POWER_SHRINKS), "電力: " + battery.problem());
        }
        helper.succeed();
    }

    private static int shown(AbstractContainerMenu menu, int slots) {
        int n = 0;
        for (int i = 0; i < slots; i++) n += menu.getSlot(i).getItem().getCount();
        return n;
    }

    /** 枠の中のダイヤの数。戻った後は、本物の機械がまた動くので、入れ物ごとの数は変わる。 */
    private static int diamonds(ServerLevel level, CompressRegion r) {
        int n = 0;
        for (int i = 0; i < CompressRegion.CELLS; i++) {
            IItemHandler h = level.getCapability(Capabilities.ItemHandler.BLOCK, r.at(i), Direction.UP);
            for (int slot = 0; h != null && slot < h.getSlots(); slot++) if (h.getStackInSlot(slot).is(Items.DIAMOND)) n += h.getStackInSlot(slot).getCount();
        }
        return n;
    }

    private static int held(ServerLevel level, BlockPos p) {
        return ((BarrelBlockEntity) level.getBlockEntity(p)).countItem(Items.DIAMOND);
    }

    /** 遠くて止まっている間は、枠の時計も止まる。途中で読み込みから外れても（サーバーが落ちたときと同じ保存になる）、始める前に戻る。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 3000)
    public static void anInterruptedTrialLeavesNoTrace(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        ChunkPos c = new ChunkPos(r.origin());
        barrelToPort(level, r, Items.DIAMOND, 27);
        Map<String, String> before = contents(level, r);
        none(helper, f.start(), "始める");
        long[] at = new long[1];
        helper.startSequence().thenIdle(20)
                .thenExecute(() -> {
                    helper.assertTrue(f.ticks() > 150, "動いている: " + f.ticks());
                    level.setChunkForced(c.x, c.z, false);
                })
                .thenIdle(20)
                .thenExecute(() -> at[0] = f.ticks())
                .thenIdle(20)
                .thenExecute(() -> {
                    helper.assertTrue(f.running() && f.ticks() == at[0], "止まって待つ: " + f.message());
                    level.setChunkForced(c.x, c.z, true);
                })
                .thenWaitUntil(() -> helper.assertTrue(f.ticks() > at[0] + 100, "続きから動く"))
                .thenExecute(() -> {
                    f.inside(() -> Block.popResource(level, r.at(6, 4, 4), new ItemStack(Items.DIAMOND)));
                    helper.assertTrue(inside(f, () -> held(level, r.at(13, 2, 8))) < 27 * 64, "中では減っている");
                    GameTestArena.saveChunks(level); // 自動保存
                    force(level, r.origin(), false);
                })
                .thenWaitUntil(() -> helper.assertTrue(GameTestArena.loaded(level, c) == null, "読み込みから外れる"))
                .thenExecute(() -> {
                    force(level, r.origin(), true);
                })
                .thenWaitUntil(() -> helper.assertTrue(level.getBlockEntity(r.at(13, 2, 8)) != null && chunks(level, r).stream().allMatch(x -> level.areEntitiesLoaded(x.getPos().toLong())), "もう一度読み込む"))
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertValueEqual(contents(level, r).keySet(), before.keySet(), "始める前に戻る");
                    helper.assertValueEqual(diamonds(level, r), 27 * 64, "減りも増えもしない");
                    helper.assertTrue(held(level, r.at(13, 2, 8)) > 27 * 64 - 5, "流れた分も、樽に戻っている");
                    helper.assertTrue(r.entities(level).isEmpty(), "仮の物も残らない: " + r.entities(level));
                    CompressBench again = CompressBench.of(level.getBlockEntity(r.frame()));
                    helper.assertTrue(!again.running() && again.isShown(), "試運転は終わっている。枠は出したまま");
                    none(helper, again.start(), "もう一度始められる");
                    again.stop(null);
                })
                .thenSucceed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 40)
    public static void theFrameIsLockedDuringATrial(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 1);
        TestPlayer player = TestPlayer.join(helper, r.at(12, 1, 6).getCenter());
        none(helper, f.start(), "始める");
        player.player.gameMode.destroyBlock(r.at(13, 2, 8));
        helper.assertTrue(level.getBlockState(r.at(13, 2, 8)).is(Blocks.BARREL), "試運転の間は壊せない");
        helper.assertTrue(CommonHooks.onLeftClickBlock(player.player, r.at(13, 2, 8), Direction.UP, ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK).isCanceled(), "左クリックで中身を出させない");
        f.stop(null);
        player.player.gameMode.destroyBlock(r.at(13, 2, 8));
        helper.assertTrue(level.getBlockState(r.at(13, 2, 8)).isAir(), "やめれば壊せる");
        helper.succeed();
    }

    /** ブロックへの操作として届かない手の操作（バケツ・舟・エンティティ・拾う）も止める。食べることと、枠の外は止めない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void bucketsAndEntitiesAreLockedToo(GameTestHelper helper) {
        CompressBench f = frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        barrelToPort(level, r, Items.DIAMOND, 27);
        for (int x = 3; x <= 9; x++) for (int z = 3; z <= 9; z++) level.setBlockAndUpdate(r.at(x, 0, z), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(r.at(3, 0, 3), Blocks.WATER.defaultBlockState());
        BlockPos wall = r.at(-1, 1, 8), floor = r.at(8, 0, 6); // 足元には、舟を置けない
        level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
        TestPlayer player = TestPlayer.join(helper, r.at(6, 1, 6).getBottomCenter());
        none(helper, f.start(), "始める");
        helper.startSequence().thenIdle(30)
                .thenExecute(() -> {
                    helper.assertTrue(f.running(), "動いている: " + f.message());
                    look(player, floor);
                    helper.assertTrue(useItem(player, Items.WATER_BUCKET).is(Items.WATER_BUCKET) && level.getFluidState(floor.above()).isEmpty(), "水を置けない");
                    helper.assertTrue(level.getBlockState(wall.above()).isAir() && !place(player, Items.HOPPER, wall, Direction.UP) && level.getBlockState(wall.above()).isAir(), "すぐ隣にも置けない");
                    helper.assertTrue(useItem(player, Items.OAK_BOAT).is(Items.OAK_BOAT) && r.entities(level).isEmpty(), "舟を置けない");
                    look(player, r.at(3, 0, 3));
                    helper.assertTrue(useItem(player, Items.BUCKET).is(Items.BUCKET) && !level.getFluidState(r.at(3, 0, 3)).isEmpty(), "水をくめない");
                    useItem(player, Items.GOLDEN_APPLE);
                    helper.assertTrue(player.player.isUsingItem(), "食べるのは止めない");
                    player.player.stopUsingItem();
                    // 外のブロックの、枠に面した側
                    ItemStack egg = new ItemStack(Items.PIG_SPAWN_EGG);
                    player.player.setItemInHand(InteractionHand.MAIN_HAND, egg);
                    player.player.gameMode.useItemOn(player.player, level, egg, InteractionHand.MAIN_HAND, new BlockHitResult(wall.getCenter(), Direction.EAST, wall, false));
                    helper.assertTrue(r.entities(level).isEmpty(), "外のブロック越しに、モブを出せない");
                    // 枠の中で生まれた物に触る
                    ArmorStand stand = new ArmorStand(level, floor.getX() + 0.5, floor.getY() + 1, floor.getZ() + 2.5);
                    ItemEntity item = new ItemEntity(level, floor.getX() + 0.5, floor.getY() + 1, floor.getZ() + 0.5, new ItemStack(Items.DIAMOND));
                    item.setNoPickUpDelay();
                    f.inside(() -> {
                        level.addFreshEntity(stand);
                        level.addFreshEntity(item);
                    });
                    item.playerTouch(player.player);
                    helper.assertTrue(!item.isRemoved(), "落ちた物を拾えない");
                    player.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_HELMET));
                    helper.assertTrue(CommonHooks.onInteractEntity(player.player, stand, InteractionHand.MAIN_HAND) != null, "エンティティに使えない");
                    helper.assertTrue(CommonHooks.onInteractEntityAt(player.player, stand, stand.position(), InteractionHand.MAIN_HAND) != null, "エンティティの位置にも使えない");
                    helper.assertTrue(!CommonHooks.onPlayerAttackTarget(player.player, stand), "たたけない");
                    // 枠の外へは使える
                    player.moveTo(level, r.at(6, 4, -4).getBottomCenter());
                    level.setBlockAndUpdate(r.at(8, 3, -4), Blocks.STONE.defaultBlockState());
                    look(player, r.at(8, 3, -4));
                    helper.assertTrue(useItem(player, Items.OAK_BOAT).isEmpty(), "枠の外では使える");
                    level.getEntitiesOfClass(Boat.class, new AABB(r.at(8, 4, -4)).inflate(3)).forEach(Entity::discard);
                    helper.assertTrue(f.running(), "試運転は続いている: " + f.message());
                    f.stop(null);
                    helper.assertTrue(item.isRemoved() && stand.isRemoved() && !player.player.getInventory().contains(new ItemStack(Items.DIAMOND)), "やめると、中で生まれた物は消える");
                    player.moveTo(level, r.at(6, 1, 6).getBottomCenter());
                    look(player, floor);
                    helper.assertTrue(useItem(player, Items.OAK_BOAT).isEmpty(), "やめれば舟を置ける");
                    r.entities(level).forEach(Entity::discard);
                    helper.assertTrue(useItem(player, Items.WATER_BUCKET).is(Items.BUCKET), "やめれば水を置ける");
                })
                .thenSucceed();
    }

    private static void look(TestPlayer player, BlockPos at) {
        player.player.lookAt(EntityAnchorArgument.Anchor.EYES, at.getCenter());
    }

    /** @return 置けたか */
    private static boolean place(TestPlayer player, Item item, BlockPos on, Direction face) {
        ItemStack stack = new ItemStack(item);
        player.player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        player.player.gameMode.useItemOn(player.player, player.player.serverLevel(), stack, InteractionHand.MAIN_HAND, new BlockHitResult(on.getCenter(), face, on, false));
        return player.player.getMainHandItem().isEmpty();
    }

    /** 空へ使う操作（右クリックの 2 つ目のパケット）を送り、手に残った物を返す。 */
    private static ItemStack useItem(TestPlayer player, Item item) {
        ItemStack stack = new ItemStack(item);
        player.player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        player.player.gameMode.useItem(player.player, player.player.serverLevel(), stack, InteractionHand.MAIN_HAND);
        return player.player.getMainHandItem();
    }
}
