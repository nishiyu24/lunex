package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.machine.compress.CompressBench;
import com.nishiyu.lunex.machine.compress.CompressRegion;
import com.nishiyu.lunex.machine.compress.CompressText;
import com.nishiyu.lunex.machine.compress.FlowKey;
import com.nishiyu.lunex.machine.compress.MachineProcess;
import com.nishiyu.lunex.machine.compress.ProbePort;
import com.nishiyu.lunex.machine.compress.TrialBubble;
import com.nishiyu.lunex.machine.compress.TrialViewMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.ItemStackHandler;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Create を入れたときだけ動く、圧縮の試験: {@code ./gradlew runCreateGameTestServer}。
 * 名前空間を分けてあるので、いつもの GameTest には入らない。
 */
@GameTestHolder("lunex_create")
@PrefixGameTestTemplate(false)
public class CompressCreateGameTests {

    private static final String TEMPLATE = "grid_floor";

    /** 試運転でないときに、本物の小麦を流し、出た物を数える。入力の Probe と同じ量を、同じ所へ押し込み、出力の Probe の手前で受け取る。 */
    private static void serve(CompressBench f, ServerLevel level, Map<FlowKey, Long> got) {
        if (f.running() || level.getGameTime() % 10 != 0) return;
        for (ProbePort port : f.region().ports(level)) {
            Direction out = port.facing(f.region());
            IItemHandler next = level.getCapability(Capabilities.ItemHandler.BLOCK, port.pos().relative(out.getOpposite()), out);
            if (port.isInput()) ItemHandlerHelper.insertItem(next, new ItemStack(Items.WHEAT, 20), false);
            else for (int i = 0; next != null && i < next.getSlots(); i++) {
                ItemStack s = next.extractItem(i, 64, false);
                if (!s.isEmpty()) got.merge(FlowKey.of(s), (long) s.getCount(), Long::sum);
            }
        }
    }

    /** 乱数で変わる数を {@code n} 個数えたときに、許す差の割合。 */
    private static double luck(double n) {
        return Math.max(0.05, 4 / Math.sqrt(Math.max(1, n)));
    }

    /** 動かない原因を見るための、回転と中身の一覧。 */
    private static String kinetics(ServerLevel level, CompressRegion region) {
        StringBuilder sb = new StringBuilder();
        CompressGameTests.contents(level, region).forEach((p, s) -> {
            if (s.contains("Speed") || s.contains("probe_block") || s.contains("belt")) sb.append("\n  ").append(p).append(' ').append(s, 0, Math.min(420, s.length()));
        });
        return sb.toString();
    }

    /** 列を建てて、小麦 1 個だけで、測れるまで動かす。 */
    private static GameTestSequence measure(GameTestHelper helper, CompressBench f, Runnable beforeStart) {
        return helper.startSequence().thenIdle(100) // 水が落ちて、水車が回り始めるまで
                .thenExecute(() -> {
                    beforeStart.run();
                    CompressGameTests.none(helper, f.start(), "始める");
                })
                .thenWaitUntil(() -> helper.assertTrue(f.ticks() >= 3000, "動く: " + f.message()))
                .thenExecute(() -> {
                    long out = f.region().ports(helper.getLevel()).stream().filter(p -> !p.isInput()).mapToLong(ProbePort::count).sum();
                    if (out == 0) helper.fail("3,000 tick たっても何も出ない:" + CompressGameTests.inside(f, () -> kinetics(helper.getLevel(), f.region())));
                })
                .thenWaitUntil(() -> helper.assertTrue(f.result() != null, "測れる: " + f.message()));
    }

    /** 仮の材料で、10 倍速で測った値が、本物の材料で、いつもの速さで動かした量と合う。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 70000)
    public static void aRandomLineIsMeasuredWithoutLuck(GameTestHelper helper) {
        CompressBench f = CompressGameTests.sample(helper, "create");
        ServerLevel level = helper.getLevel();
        Map<FlowKey, Long> got = new HashMap<>();
        long[] at = new long[2];
        MachineProcess[] found = new MachineProcess[2];
        helper.onEachTick(() -> serve(f, level, got));
        measure(helper, f, () -> at[0] = level.getGameTime())
                .thenExecute(() -> {
                    Lunex.LOGGER.info("[圧縮] Create: {} tick の試運転に、ワールドは {} tick", f.ticks(), level.getGameTime() - at[0]);
                    helper.assertTrue((level.getGameTime() - at[0]) * 8 < f.ticks(), "ワールドの時間は、ほとんど進まない");
                    found[0] = f.result();
                    CompressGameTests.none(helper, f.setSpeed(TrialBubble.FAST), "続けて測る");
                    at[1] = f.ticks();
                })
                .thenWaitUntil(() -> helper.assertTrue(f.ticks() >= at[1] + 24000, "長く回す"))
                .thenExecute(() -> {
                    found[1] = f.result();
                    Lunex.LOGGER.info("[圧縮] Create: 早く決めると {}、長く回すと {}", found[0].describe().getString(), found[1].describe().getString());
                    for (MachineProcess p : found) {
                        double each = (double) p.ticks() / CompressGameTests.count(p, true, Items.WHEAT);
                        helper.assertTrue(each > 135 && each < 160, "石臼は 151 tick に小麦 1 個: " + each + " tick " + p.describe().getString());
                    }
                    f.stop(null);
                })
                .thenIdle(1000)
                .thenExecute(() -> {
                    got.clear();
                    at[0] = level.getGameTime();
                })
                .thenIdle(24000)
                .thenExecute(() -> {
                    long ticks = level.getGameTime() - at[0];
                    for (MachineProcess.Entry e : found[1].gives()) {
                        double real = got.getOrDefault(e.key(), 0L) * 72000.0 / ticks;
                        Lunex.LOGGER.info("[圧縮] Create: {} は 1 時間に、測定 {}、実際 {}", e.key(), Math.round(found[1].perHour(e)), Math.round(real));
                        CompressGameTests.near(helper, found[1].perHour(e), real, luck(e.count()), e.key() + " の量");
                    }
                })
                .thenSucceed();
    }

    private static TrialViewMenu.Gauge water(GameTestHelper helper, TestPlayer player) {
        helper.assertTrue(player.player.containerMenu instanceof TrialViewMenu, "写しの画面: " + player.player.containerMenu);
        List<TrialViewMenu.Gauge> all = ((TrialViewMenu) player.player.containerMenu).gauges();
        helper.assertTrue(all.size() == 1 && all.getFirst().kind() == TrialViewMenu.Kind.FLUID, "液体の棒が 1 つ: " + all);
        return all.getFirst();
    }

    private static BlockEntity put(GameTestHelper helper, BlockPos p, String id) {
        helper.assertTrue(helper.getLevel().getBlockState(p).isAir(), "空いている: " + p);
        helper.getLevel().setBlockAndUpdate(p, BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id)).defaultBlockState());
        return helper.getLevel().getBlockEntity(p);
    }

    /** Create の画面は元のまま、画面を持たない物（タンクと石臼）は写しで見る。素手で触ると粉が取れる石臼からも、減らない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void createMachinesCanBeSeenDuringATrial(GameTestHelper helper) {
        CompressBench f = CompressGameTests.sample(helper, "create");
        ServerLevel level = helper.getLevel();
        BlockPos p = f.region().at(12, 1, 12), cannon = f.region().at(10, 1, 12), mill = f.region().at(12, 1, 10);
        put(helper, p, "create:fluid_tank");
        put(helper, cannon, "create:schematicannon");
        BlockEntity stone = put(helper, mill, "create:millstone");
        CompoundTag tag = stone.saveWithoutMetadata(level.registryAccess());
        ItemStackHandler flour = new ItemStackHandler(9);
        flour.setStackInSlot(0, new ItemStack(Items.SUGAR, 5));
        helper.assertTrue(tag.contains("OutputInventory"), "石臼の NBT: " + tag);
        tag.put("OutputInventory", flour.serializeNBT(level.registryAccess()));
        stone.loadWithComponents(tag, level.registryAccess());
        TestPlayer player = TestPlayer.join(helper, f.region().at(11, 1, 11).getCenter());
        CompressGameTests.none(helper, f.start(), "始める");
        helper.startSequence().thenIdle(20)
                .thenExecute(() -> f.inside(() -> {
                    IFluidHandler tank = level.getCapability(Capabilities.FluidHandler.BLOCK, p, null);
                    tank.fill(new FluidStack(Fluids.WATER, 3000), IFluidHandler.FluidAction.EXECUTE);
                    player.use(p);
                    helper.assertValueEqual(water(helper, player).now(), 3000, "水の量");
                    helper.assertValueEqual(water(helper, player).max(), tank.getTankCapacity(0), "タンクの大きさ");
                    tank.drain(1000, IFluidHandler.FluidAction.EXECUTE);
                }))
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertValueEqual(water(helper, player).now(), 2000, "減るにつれて変わる");
                    player.use(cannon);
                    CompressGameTests.watching(helper, player, BuiltInRegistries.MENU.get(ResourceLocation.parse("create:schematicannon")));
                    for (int i = 0; i < 2; i++) {
                        player.player.closeContainer();
                        player.use(mill);
                        helper.assertTrue(player.player.containerMenu instanceof TrialViewMenu, "石臼は写し: " + player.player.containerMenu);
                        helper.assertTrue(player.player.containerMenu.getItems().stream().anyMatch(x -> x.is(Items.SUGAR) && x.getCount() == 5), "中が見える: " + player.player.containerMenu.getItems());
                        helper.assertTrue(player.player.getInventory().isEmpty(), "手に入らない");
                    }
                    f.stop(null);
                    player.player.closeContainer();
                    player.use(mill);
                    helper.assertTrue(player.player.getInventory().contains(new ItemStack(Items.SUGAR)), "やめれば、いつもどおり取れる");
                })
                .thenSucceed();
    }

    /** 液体の見本を付けた Probe は、Create のタンクにも、ポンプのない配管なしで入る。動く構造物が近くにあれば、始めない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void createTanksFillAndContraptionsStayAway(GameTestHelper helper) {
        CompressBench f = CompressGameTests.sample(helper, "create");
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        BlockPos tank = r.at(1, 1, 3);
        put(helper, tank, "create:fluid_tank");
        ProbePort port = CompressGameTests.port(level, tank.west(), true);
        port.sample(FlowKey.of(new FluidStack(Fluids.LAVA, 1)), 1);
        Entity mover = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("create:contraption")).create(level);
        mover.setPos(r.at(-1, 2, 5).getCenter());
        helper.startSequence().thenIdle(20) // 隣のチャンクのエンティティが動き出すまで
                .thenExecute(() -> {
                    level.addFreshEntity(mover);
                    CompressGameTests.refused(helper, f, CompressText.MOVER_NEAR);
                    mover.discard();
                    CompressGameTests.none(helper, f.start(), "始める");
                })
                .thenIdle(10)
                .thenExecute(() -> {
                    f.inside(() -> helper.assertValueEqual(level.getCapability(Capabilities.FluidHandler.BLOCK, tank, null).getFluidInTank(0).getAmount(), 8000, "タンクが満ちる"));
                    helper.assertValueEqual(port.count(), 8000L, "入った量");
                    f.stop(null);
                    helper.assertTrue(level.getCapability(Capabilities.FluidHandler.BLOCK, tank, null).getFluidInTank(0).isEmpty(), "仮の溶岩は残らない");
                })
                .thenSucceed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 50000)
    public static void theLineRunsAgainAfterUndo(GameTestHelper helper) {
        CompressBench f = CompressGameTests.sample(helper, "create");
        ServerLevel level = helper.getLevel();
        CompressRegion region = f.region();
        Map<FlowKey, Long> got = new HashMap<>();
        Map<String, String> before = new HashMap<>();
        long[] at = new long[1];
        helper.onEachTick(() -> serve(f, level, got));
        measure(helper, f, () -> before.putAll(CompressGameTests.contents(level, region)))
                .thenExecute(() -> {
                    CompressGameTests.none(helper, f.compress(), "圧縮する");
                    helper.assertValueEqual(CompressGameTests.contents(level, region).size(), 1, "枠の中は圧縮マシンだけ");
                    helper.assertTrue(region.entities(level).isEmpty(), "物が落ちていない");
                })
                .thenIdle(40)
                .thenExecute(() -> {
                    helper.assertValueEqual(CompressGameTests.contents(level, region).size(), 1, "後から水や物が出てこない");
                    helper.assertTrue(region.entities(level).isEmpty(), "後からも落ちていない");
                    CompressGameTests.none(helper, f.undo(), "元に戻す");
                    Map<String, String> now = CompressGameTests.contents(level, region);
                    // 読み込んだ直後に Create が自分で付ける印だけは違ってよい（次の tick に速さを見直す）
                    now.replaceAll((p, s) -> s.replace("NeedsSpeedUpdate:1b,", ""));
                    before.forEach((p, s) -> helper.assertValueEqual(now.get(p), s, p));
                    helper.assertValueEqual(now.keySet(), before.keySet(), "ブロックの数");
                    got.clear();
                    at[0] = level.getGameTime();
                })
                .thenIdle(8000)
                .thenExecute(() -> {
                    FlowKey flour = got.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
                    double real = got.get(flour), want = (level.getGameTime() - at[0]) / 151.0 * 1.5; // 小麦 1 個から平均 1.5 個
                    Lunex.LOGGER.info("[圧縮] Create: 戻した後、{} が {} 個（期待 {}）", flour, real, Math.round(want));
                    CompressGameTests.near(helper, real, want, luck(want), "戻した後も同じ速さで動く");
                })
                .thenSucceed();
    }
}
