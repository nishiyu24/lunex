package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.AdvancedMachineBlockEntity;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.gametest.compress.CompressDemo;
import com.nishiyu.lunex.gametest.compress.CompressSamples;
import com.nishiyu.lunex.machine.compress.AdvancedMachineMenu;
import com.nishiyu.lunex.machine.compress.CompressBench;
import com.nishiyu.lunex.machine.compress.CompressRegion;
import com.nishiyu.lunex.machine.compress.CompressText;
import com.nishiyu.lunex.machine.compress.FlowKey;
import com.nishiyu.lunex.machine.compress.MachineProcess;
import com.nishiyu.lunex.machine.compress.ProbePort;
import com.nishiyu.lunex.machine.compress.ProcessEngine;
import com.nishiyu.lunex.machine.compress.ProcessHolder;
import com.nishiyu.lunex.machine.compress.TrialBubble;
import com.nishiyu.lunex.machine.menu.MachineMenus.ProbeMenu;
import com.nishiyu.lunex.machine.os.ComputerMenu;
import com.nishiyu.lunex.machine.os.OsStates;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.network.packet.c2s.OsC2SPackets.OsActionC2SPacket;
import com.nishiyu.lunex.script.computer.ComputerHost;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.nishiyu.lunex.gametest.CompressGameTests.insert;
import static com.nishiyu.lunex.gametest.CompressGameTests.none;
import static com.nishiyu.lunex.gametest.CompressGameTests.sample;

/**
 * Probe を出入口に、コンピューターを圧縮の道具に使うことと、コンピューターを組み込んで圧縮した AdvancedMachine（DESIGN_PLAN.md C）。
 * 機械は、砂 1 個・水 100 mB・2,000 FE から粘土玉 1 個を作る見本（{@code power}）を使う。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class CompressAdvancedGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final String SAND = "minecraft:sand", WATER = "minecraft:water", CLAY = "minecraft:clay_ball", POWER = "power";

    /** 毎 tick 数える。 */
    private static final String COUNTER = """
            public class Program : ComputerScript {
                public override void Main() {
                    int n = 0;
                    Tick += () => {
                        n = n + 1;
                        Console.WriteLine($"n {n}");
                    };
                }
            }
            """;

    // ==========================================
    // 準備
    // ==========================================

    /** 見本の枠の中に、プログラムを入れたコンピューターを置く。 */
    private static ComputerBlockEntity builtIn(GameTestHelper helper, CompressBench f, String code) {
        BlockPos p = f.region().at(8, 1, 8);
        helper.getLevel().setBlockAndUpdate(p, ModRegistries.COMPUTER.get().defaultBlockState());
        ComputerBlockEntity m = (ComputerBlockEntity) helper.getLevel().getBlockEntity(p);
        String ws = GameTestArena.workspace(helper, "gt_cm_");
        m.getCore().setWorkspaceId(ws);
        m.setProgramName("startup.cs");
        ProgramSync.save(ws, "startup.cs", code, null);
        return m;
    }

    /** 試運転をして、圧縮する。 */
    private static GameTestSequence compress(GameTestHelper helper, CompressBench f) {
        none(helper, f.start(), "始める");
        return helper.startSequence().thenWaitUntil(() -> helper.assertTrue(f.result() != null && f.result().exact(), "くり返しを見つける: " + f.message()))
                .thenExecute(() -> none(helper, f.compress(), "圧縮する"));
    }

    private static AdvancedMachineBlockEntity machine(GameTestHelper helper, BlockPos p) {
        BlockEntity be = helper.getLevel().getBlockEntity(p);
        helper.assertTrue(be instanceof AdvancedMachineBlockEntity, "AdvancedMachine がある: " + be);
        return (AdvancedMachineBlockEntity) be;
    }

    /** 口の番号。0 以上が材料、負が出力。 */
    private static int slot(ProcessEngine e, String id) {
        List<MachineProcess.Entry> in = e.process().needs(), out = e.process().gives();
        for (int i = 0; i < in.size(); i++) if (in.get(i).key().toString().equals(id)) return i;
        for (int i = 0; i < out.size(); i++) if (out.get(i).key().toString().equals(id)) return ~i;
        throw new IllegalArgumentException(id);
    }

    /** 水と電力を、口からいっぱいまで入れる。 */
    private static void feed(ServerLevel level, BlockPos p) {
        IFluidHandler water = level.getCapability(Capabilities.FluidHandler.BLOCK, p, Direction.WEST);
        if (water != null) water.fill(new FluidStack(Fluids.WATER, 8000), IFluidHandler.FluidAction.EXECUTE);
        IEnergyStorage power = level.getCapability(Capabilities.EnergyStorage.BLOCK, p, Direction.NORTH);
        if (power != null) power.receiveEnergy(100_000, false);
    }

    private static int number(ComputerHost h) {
        return h.log().stream().filter(l -> l.contains("n ")).map(l -> l.replaceAll(".*\\bn (\\d+).*", "$1")).filter(l -> l.matches("\\d+")).mapToInt(Integer::parseInt).max().orElse(-1);
    }

    private static boolean logged(ComputerHost h, String text) {
        return h.log().stream().anyMatch(l -> l.contains(text));
    }

    /** 画面から押したのと同じパケットを送る。 */
    static void press(TestPlayer p, Target target, String action, String value) {
        p.send(new OsActionC2SPacket(p.player.containerMenu.containerId, target, action, value));
    }

    /** コンピューターの OS の、シミュレーションのタブ。 */
    static void bench(TestPlayer p, String action) {
        press(p, Target.COMPRESS, action, "");
    }

    /** アドバンスドマシンの OS。プログラム・設定・端末は、コンピューターの OS と同じ操作。 */
    private static void os(TestPlayer p, String action, String value) {
        press(p, Set.of("name", "boot", "start", "stop", "edit", "line").contains(action) ? Target.OS : Target.ADVANCED, action, value);
    }

    /** シミュレーションのタブに出ている文。 */
    static List<Component> texts(CompoundTag shown) {
        return shown.getList("Text", Tag.TAG_STRING).stream().map(t -> CompressText.unpack(t.getAsString())).toList();
    }

    static CompoundTag shown(GameTestHelper helper, TestPlayer p) {
        CompoundTag t = p.player.containerMenu instanceof OsStates.Source os ? os.state(p.player) : null;
        helper.assertTrue(t != null, "見せる内容がある: " + p.player.containerMenu);
        return t;
    }

    // ==========================================
    // Probe と Computer
    // ==========================================

    /** 枠の面の Probe は、手の物を見本にし、スニークと素手で入力と出力が替わる。元の画面も開く。枠の外の Probe は、いつもどおり。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void probesBecomePortsByHand(GameTestHelper helper) {
        CompressBench f = CompressGameTests.frame(helper);
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        BlockPos face = r.at(15, 1, 8), inside = r.at(12, 1, 8);
        for (BlockPos p : new BlockPos[]{face, inside}) level.setBlockAndUpdate(p, ModRegistries.PROBE_BLOCK.get().defaultBlockState());
        ProbePort port = ProbePort.of((ProbeBlockEntity) level.getBlockEntity(face)), other = ProbePort.of((ProbeBlockEntity) level.getBlockEntity(inside));
        TestPlayer player = TestPlayer.join(helper, r.at(13, 1, 10).getCenter());
        helper.assertTrue(port.isInput() && port.samples().isEmpty(), "初めは、見本のない入力");
        Consumer<ItemStack> hold = s -> player.player.setItemInHand(InteractionHand.MAIN_HAND, s);

        hold.accept(new ItemStack(Items.IRON_INGOT, 3));
        player.use(face);
        player.use(face);
        helper.assertValueEqual(port.samples().get(FlowKey.of(Items.IRON_INGOT)), 2, "右クリックのたびに、割合が 1 増える");
        helper.assertValueEqual(player.player.getMainHandItem().getCount(), 3, "手の物は減らない");
        hold.accept(new ItemStack(Items.LAVA_BUCKET));
        player.use(face);
        helper.assertTrue(port.samples().containsKey(FlowKey.of(new FluidStack(Fluids.LAVA, 1))) && player.player.getMainHandItem().is(Items.LAVA_BUCKET), "バケツは、中の液体が見本になる: " + port.samples());
        player.use(inside);
        helper.assertTrue(other.samples().isEmpty(), "枠の面にない Probe は、出入口にならない");
        player.player.closeContainer();

        hold.accept(ItemStack.EMPTY);
        player.use(face);
        helper.assertTrue(player.player.containerMenu instanceof ProbeMenu, "素手なら、元の画面が開く: " + player.player.containerMenu);
        player.player.closeContainer();
        // コンピューターの、出入口の一覧
        player.moveTo(level, f.pos().south(2).getCenter());
        player.use(f.pos());
        ListTag ports = shown(helper, player).getList("Ports", Tag.TAG_COMPOUND);
        String at = String.valueOf(face.asLong());
        helper.assertTrue(ports.size() == 1 && ports.getCompound(0).getString("Pos").equals(at) && ports.getCompound(0).getList("Samples", Tag.TAG_COMPOUND).size() == 2, "一覧に、出入口と見本が出る: " + ports);
        press(player, Target.PORT, "add", at + " minecraft:iron_ingot");
        helper.assertValueEqual(port.samples().get(FlowKey.of(Items.IRON_INGOT)), 3, "一覧から増やす");
        press(player, Target.PORT, "remove", at + " minecraft:lava");
        helper.assertValueEqual(port.samples().size(), 1, "一覧から消す");
        press(player, Target.PORT, "mode", String.valueOf(inside.asLong()));
        helper.assertTrue(port.isInput() && other.isInput(), "枠の面にない場所は、変えられない");
        press(player, Target.PORT, "mode", at);
        helper.assertTrue(!port.isInput(), "一覧から出力にする");
        player.player.closeContainer();
        press(player, Target.PORT, "mode", at);
        helper.assertTrue(!port.isInput(), "閉じた後は効かない");
        player.moveTo(level, r.at(13, 1, 10).getCenter());
        player.player.setShiftKeyDown(true);
        player.use(face);
        player.player.setShiftKeyDown(false);
        helper.assertTrue(port.isInput() && player.player.containerMenu == player.player.inventoryMenu, "スニークと素手で、入力に戻る");

        // 非公開のコンピューターの枠は、ほかの人には変えられない
        f.computer().getPersistentData().putUUID("OwnerUUID", java.util.UUID.randomUUID());
        f.computer().getPersistentData().putBoolean("IsPrivateMode", true);
        hold.accept(new ItemStack(Items.GOLD_INGOT));
        player.use(face);
        helper.assertTrue(!port.samples().containsKey(FlowKey.of(Items.GOLD_INGOT)), "ほかの人の枠の見本は変えられない");
        f.computer().getPersistentData().putBoolean("IsPrivateMode", false);

        none(helper, f.show(false), "枠をしまう");
        player.use(face);
        helper.assertTrue(!port.samples().containsKey(FlowKey.of(Items.GOLD_INGOT)) && player.player.containerMenu instanceof ProbeMenu, "枠がなければ、いつもの Probe");
        helper.succeed();
    }

    /** コンピューターの OS のシミュレーションのタブだけで、枠を出してから元に戻すまでができる。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 6000)
    public static void theComputerScreenDrivesTheTrial(GameTestHelper helper) {
        CompressBench f = CompressGameTests.frame(helper);
        ServerLevel level = helper.getLevel();
        BlockPos mp = f.region().output();
        none(helper, f.show(false), "枠をしまう");
        TestPlayer player = TestPlayer.join(helper, f.pos().south(2).getCenter());
        player.use(f.pos());
        helper.assertTrue(player.player.containerMenu.getClass() == ComputerMenu.class, "OS が開く: " + player.player.containerMenu);
        helper.assertTrue(!shown(helper, player).getBoolean("Shown"), "枠は、押すまで出ない");
        bench(player, "start");
        helper.assertTrue(!f.running() && CompressGameTests.says(texts(shown(helper, player)), CompressText.SHOW_FIRST), "先に枠を出す: " + shown(helper, player));
        bench(player, "show");
        bench(player, "start");
        helper.assertTrue(!f.running() && CompressGameTests.says(texts(shown(helper, player)), CompressText.NO_OUTPUT), "断った理由が、画面に残る: " + shown(helper, player));
        none(helper, CompressSamples.build("power", f), "見本を建てる");
        bench(player, "start");
        helper.assertTrue(f.running() && f.speed() == TrialBubble.FAST, "試運転: " + f.message());
        bench(player, "slow");
        helper.assertValueEqual(f.speed(), 1, "等速");
        bench(player, "fast");
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(shown(helper, player).getString("Phase").equals("READY"), "測れる"))
                .thenExecute(() -> {
                    bench(player, "compress");
                    helper.assertTrue(level.getBlockState(mp).is(ModRegistries.MACHINE.get()), "コンピューターがなければ、ふつうのマシン: " + level.getBlockState(mp));
                    bench(player, "undo");
                    helper.assertTrue(level.getBlockState(f.region().at(1, 2, 1)).is(CompressDemo.WASHER.get()), "元に戻る");
                    // 使えない人の操作は効かない
                    f.computer().getPersistentData().putUUID("OwnerUUID", java.util.UUID.randomUUID());
                    f.computer().getPersistentData().putBoolean("IsPrivateMode", true);
                    bench(player, "start");
                    helper.assertTrue(!f.running(), "非公開にされたら、開いたままの画面からも動かせない");
                })
                .thenSucceed();
    }

    // ==========================================
    // AdvancedMachine
    // ==========================================

    /** コンピューターを組み込むと AdvancedMachine になり、名前とプログラムの続きを引き継ぐ。元に戻すと、今の続きがコンピューターに戻る。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 6000)
    public static void aBuiltInComputerGoesOnInsideTheMachine(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        BlockPos mp = r.output(), home = r.at(8, 1, 8);
        ComputerBlockEntity inner = builtIn(helper, f, COUNTER);
        inner.setComputerLabel("clay");
        helper.assertTrue(inner.getCore().script().start(""), "起動: " + inner.getCore().script().log());
        Supplier<ComputerHost> host = () -> ((ComputerBlockEntity) level.getBlockEntity(home)).getCore().script();
        int[] at = new int[2];
        helper.startSequence().thenIdle(30)
                .thenExecute(() -> {
                    at[0] = number(host.get());
                    helper.assertTrue(at[0] >= 20, "数えている: " + at[0]);
                    none(helper, f.start(), "始める");
                })
                .thenIdle(40)
                .thenExecute(() -> {
                    helper.assertTrue(f.running(), "動いている: " + f.message());
                    f.stop(null);
                })
                .thenIdle(10)
                .thenExecute(() -> {
                    int now = number(host.get());
                    helper.assertTrue(host.get().isRunning() && now > at[0] && now <= at[0] + 15, "試運転の間は止まり、終わると続きから動く: " + at[0] + " → " + now);
                    none(helper, f.start(), "もう一度始める");
                    at[0] = now;
                })
                .thenWaitUntil(() -> helper.assertTrue(f.result() != null && f.result().exact(), "くり返しを見つける: " + f.message()))
                .thenExecute(() -> none(helper, f.compress(), "圧縮する"))
                .thenIdle(10)
                .thenExecute(() -> {
                    AdvancedMachineBlockEntity m = machine(helper, mp);
                    helper.assertValueEqual(CompressGameTests.contents(level, r).size(), 1, "枠の中は、AdvancedMachine だけ");
                    helper.assertValueEqual(m.getComputerLabel(), "clay", "名前");
                    int now = number(m.getCore().script());
                    helper.assertTrue(m.getCore().script().isRunning() && now > at[0] && now <= at[0] + 15, "プログラムは、続きから動く: " + at[0] + " → " + now);
                    insert(level, mp, Direction.NORTH, Items.SAND, 2);
                    feed(level, mp);
                })
                .thenIdle(110)
                .thenExecute(() -> {
                    AdvancedMachineBlockEntity m = machine(helper, mp);
                    helper.assertValueEqual(m.engine().amount(slot(m.engine(), CLAY)), 2L, "工程も動く");
                    m.setComputerLabel("renamed");
                    at[1] = number(m.getCore().script());
                    none(helper, f.undo(), "元に戻す");
                    helper.assertTrue(level.getBlockState(home).is(ModRegistries.COMPUTER.get()), "Computer に戻る: " + level.getBlockState(home));
                })
                .thenIdle(10)
                .thenExecute(() -> {
                    helper.assertValueEqual(((ComputerBlockEntity) level.getBlockEntity(home)).getComputerLabel(), "renamed", "変えた名前も戻る");
                    int now = number(host.get());
                    helper.assertTrue(host.get().isRunning() && now > at[1] && now <= at[1] + 15, "圧縮していた間の続きから動く: " + at[1] + " → " + now);
                })
                .thenSucceed();
    }

    /** OS の「機械」と「設定」の操作。使ってよい人の、開いている画面からだけ効く。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 6000)
    public static void theOsControlsTheProcess(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        ServerLevel level = helper.getLevel();
        BlockPos mp = f.region().output();
        builtIn(helper, f, COUNTER);
        TestPlayer owner = TestPlayer.join(helper, mp.offset(2, 1, 0).getCenter()), other = TestPlayer.join(helper, mp.offset(-2, 1, 0).getCenter());
        boolean[] feeding = new boolean[1];
        helper.onEachTick(() -> {
            if (feeding[0] && level.getBlockEntity(mp) instanceof ProcessHolder) feed(level, mp);
        });
        Supplier<ProcessEngine> engine = () -> machine(helper, mp).engine();
        compress(helper, f)
                .thenExecute(() -> {
                    owner.use(mp);
                    helper.assertTrue(owner.player.containerMenu instanceof AdvancedMachineMenu, "OS が開く: " + owner.player.containerMenu);
                    CompoundTag t = shown(helper, owner);
                    helper.assertTrue(t.getList("Slots", Tag.TAG_COMPOUND).size() == 4 && t.getList("Files", Tag.TAG_STRING).toString().contains("startup.cs"), "工程とファイルが見える: " + t);
                    os(owner, "off", "");
                    insert(level, mp, Direction.NORTH, Items.SAND, 64);
                    feeding[0] = true;
                })
                .thenIdle(120)
                .thenExecute(() -> {
                    helper.assertTrue(engine.get().runs() == 0 && engine.get().state() == ProcessEngine.State.STOPPED, "止めてある: " + engine.get().state());
                    os(owner, "run", "3");
                    helper.assertValueEqual(engine.get().left(), 3L, "あと 3 回");
                })
                .thenIdle(300)
                .thenExecute(() -> {
                    ProcessEngine e = engine.get();
                    helper.assertTrue(e.runs() == 3 && e.amount(slot(e, CLAY)) == 3 && e.state() == ProcessEngine.State.STOPPED, "3 回だけ動いて止まる: " + e.runs() + " " + e.state());
                    os(owner, "limit", slot(e, CLAY) + " 5");
                    os(owner, "on", "");
                })
                .thenIdle(300)
                .thenExecute(() -> {
                    ProcessEngine e = engine.get();
                    helper.assertTrue(e.amount(slot(e, CLAY)) == 5 && e.state() == ProcessEngine.State.FULL, "5 個たまったら待つ: " + e.amount(slot(e, CLAY)) + " " + e.state());
                    os(owner, "take", "");
                    helper.assertTrue(owner.player.getInventory().countItem(Items.CLAY_BALL) == 5 && e.amount(slot(e, CLAY)) == 0, "取り出す");
                    helper.assertValueEqual(e.total(slot(e, CLAY)), 5L, "作った数は残る");
                    // 口を開ける面
                    helper.assertTrue(CompressGameTests.side(level, mp, Direction.UP) == null, "上の口は、まだない");
                    os(owner, "face", slot(e, SAND) + " up");
                    helper.assertValueEqual(insert(level, mp, Direction.UP, Items.SAND, 1), 1, "開けた面から入る");
                    helper.assertValueEqual(insert(level, mp, Direction.UP, Items.CLAY_BALL, 1), 0, "材料のほかは入らない");
                    os(owner, "face", slot(e, SAND) + " up");
                    helper.assertTrue(CompressGameTests.side(level, mp, Direction.UP) == null, "閉じる");
                    // 信号
                    os(owner, "redstone", "NEED");
                })
                .thenIdle(60)
                .thenExecute(() -> {
                    helper.assertValueEqual(engine.get().state(), ProcessEngine.State.REDSTONE, "信号を待つ");
                    level.setBlockAndUpdate(mp.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertValueEqual(engine.get().state(), ProcessEngine.State.RUNNING, "信号で動く");
                    level.removeBlock(mp.above(), false);
                    os(owner, "redstone", "IGNORE");
                    // 名前・起動するプログラム・端末
                    os(owner, "name", "  Clay Works  ");
                    helper.assertValueEqual(machine(helper, mp).getComputerLabel(), "Clay Works", "名前");
                    os(owner, "boot", "../evil.cs");
                    helper.assertValueEqual(machine(helper, mp).getProgramName(), "startup.cs", "使えない名前は受けない");
                    ComputerHost h = machine(helper, mp).getCore().script();
                    os(owner, "start", "startup.cs");
                    helper.assertTrue(h.isRunning(), "起動: " + h.log());
                    os(owner, "line", "1 + 2");
                    os(owner, "line", "/assemble");
                    helper.assertTrue(logged(h, CompressText.CMD_UNKNOWN.key()), "メインフレームにはならない: " + h.log());
                })
                .thenIdle(3)
                .thenExecute(() -> {
                    ComputerHost h = machine(helper, mp).getCore().script();
                    os(owner, "stop", "");
                    helper.assertTrue(!h.isRunning() && h.log().stream().anyMatch(l -> l.strip().endsWith("3")), "端末の 1 行も動く: " + h.log());
                    // ほかの人
                    int menu = owner.player.containerMenu.containerId;
                    other.send(new OsActionC2SPacket(menu, Target.ADVANCED, "off", ""));
                    helper.assertTrue(engine.get().isOn(), "画面を開いていない人の操作は効かない");
                    other.use(mp);
                    os(other, "off", "");
                    helper.assertTrue(!engine.get().isOn(), "公開の間は、だれでも使える");
                    Ownership.placedBy(machine(helper, mp).getPersistentData(), owner.player);
                    os(owner, "line", "/private on");
                    helper.assertTrue(Ownership.isPrivate(machine(helper, mp).getPersistentData()), "非公開にする");
                    os(other, "on", "");
                    helper.assertTrue(!engine.get().isOn(), "開いたままの画面からも、もう動かせない");
                    other.player.closeContainer();
                    other.use(mp);
                    helper.assertTrue(!(other.player.containerMenu instanceof AdvancedMachineMenu), "開けない");
                    other.player.setShiftKeyDown(true);
                    other.use(mp);
                    helper.assertTrue(level.getBlockEntity(mp) instanceof ProcessHolder, "持ち去れない");
                    owner.player.closeContainer();
                })
                .thenSucceed();
    }

    /** 自動の出し入れは、隣の入れ物と過不足なくやり取りする。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 8000)
    public static void automaticTransferKeepsEveryItem(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        ServerLevel level = helper.getLevel();
        BlockPos mp = f.region().output(), from = mp.above(), to = mp.east();
        builtIn(helper, f, COUNTER);
        boolean[] on = new boolean[1];
        helper.onEachTick(() -> {
            if (!on[0]) return;
            feed(level, mp);
            ProcessEngine e = machine(helper, mp).engine();
            long sand = ((BarrelBlockEntity) level.getBlockEntity(from)).countItem(Items.SAND) + e.amount(slot(e, SAND)), clay = ((BarrelBlockEntity) level.getBlockEntity(to)).countItem(Items.CLAY_BALL) + e.amount(slot(e, CLAY));
            helper.assertTrue(sand + clay <= 40 && sand + clay >= 39, "増えも減りもしない（進めている 1 個のほかは）: 砂 " + sand + "、粘土玉 " + clay);
        });
        compress(helper, f)
                .thenExecute(() -> {
                    for (BlockPos p : new BlockPos[]{from, to}) level.setBlockAndUpdate(p, Blocks.BARREL.defaultBlockState());
                    BarrelBlockEntity barrel = (BarrelBlockEntity) level.getBlockEntity(from);
                    barrel.setItem(0, new ItemStack(Items.DIRT, 5));
                    barrel.setItem(3, new ItemStack(Items.SAND, 24));
                    barrel.setItem(9, new ItemStack(Items.SAND, 16));
                    ProcessEngine e = machine(helper, mp).engine();
                    e.setFace(slot(e, SAND), Direction.UP, true);
                    e.setAuto(slot(e, SAND), true);
                    e.setAuto(slot(e, CLAY), true);
                    on[0] = true;
                })
                .thenWaitUntil(() -> helper.assertValueEqual(((BarrelBlockEntity) level.getBlockEntity(to)).countItem(Items.CLAY_BALL), 40, "すべて粘土玉になって、隣に入る"))
                .thenExecute(() -> {
                    helper.assertValueEqual(((BarrelBlockEntity) level.getBlockEntity(from)).countItem(Items.DIRT), 5, "材料でない物は取らない");
                    on[0] = false;
                    for (BlockPos p : new BlockPos[]{from, to}) {
                        ((BarrelBlockEntity) level.getBlockEntity(p)).clearContent();
                        level.removeBlock(p, false);
                    }
                })
                .thenSucceed();
    }

    /** 組み込んだプログラムが、工程を動かす。保存して読み直しても、工程もプログラムも続く。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 9000)
    public static void programsRunTheProcess(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        ServerLevel level = helper.getLevel();
        BlockPos mp = f.region().output();
        ChunkPos c = new ChunkPos(mp);
        ComputerBlockEntity inner = builtIn(helper, f, """
                public class Program : ComputerScript {
                    public override void Main() {
                        int made = 0;
                        ProcessFinished += times => {
                            made += times;
                            Console.WriteLine($"made {made} state {Process.GetState()} left {Process.GetRemaining()} waiting {Process.GetOutput("minecraft:clay_ball")}");
                            if (made == 4) Process.Run(1000);
                        };
                        Process.SetFace("minecraft:sand", Direction.Up, true);
                        Process.SetFace("minecraft:clay_ball", Direction.Front, true);
                        Process.SetLimit("minecraft:clay_ball", 50);
                        Process.SetAuto("minecraft:clay_ball", true);
                        Console.WriteLine($"in {Process.GetInputs().Length} out {Process.GetOutputs()[0]}");
                        Process.Run(4);
                    }
                }
                """);
        boolean[] on = new boolean[1];
        helper.onEachTick(() -> {
            if (on[0] && level.isLoaded(mp) && level.getBlockEntity(mp) instanceof ProcessHolder) feed(level, mp);
        });
        Supplier<ComputerHost> host = () -> machine(helper, mp).getCore().script();
        long[] at = new long[1];
        inner.getCore().script().execute("Process.GetState()");
        helper.startSequence().thenIdle(3)
                .thenExecute(() -> {
                    helper.assertTrue(logged(inner.getCore().script(), "only works on an Advanced Machine"), "Computer では使えない: " + inner.getCore().script().log());
                    none(helper, f.start(), "始める");
                })
                .thenWaitUntil(() -> helper.assertTrue(f.result() != null && f.result().exact(), "くり返しを見つける: " + f.message()))
                .thenExecute(() -> none(helper, f.compress(), "圧縮する"))
                .thenExecute(() -> {
                    insert(level, mp, Direction.NORTH, Items.SAND, 200);
                    on[0] = true;
                    helper.assertTrue(host.get().start(""), "起動: " + host.get().log());
                })
                .thenWaitUntil(() -> helper.assertTrue(logged(host.get(), "made 4 state"), "4 回進む: " + host.get().log()))
                .thenExecute(() -> {
                    helper.assertTrue(logged(host.get(), "in 3 out minecraft:clay_ball"), "材料とできる物: " + host.get().log());
                    helper.assertTrue(logged(host.get(), "made 3 state Running left 1") && logged(host.get(), "made 4 state Stopped left -1"), "残りの回数と様子: " + host.get().log());
                    ProcessEngine e = machine(helper, mp).engine();
                    helper.assertTrue(e.face(slot(e, SAND), Direction.UP) && e.face(slot(e, CLAY), e.front()) && e.limit(slot(e, CLAY)) == 50 && e.auto(slot(e, CLAY)), "面・量・自動の設定が効く");
                    helper.assertValueEqual(e.front(), Direction.SOUTH, "正面は、コンピューターのあった側");
                })
                .thenWaitUntil(() -> helper.assertTrue(logged(host.get(), "made 6"), "イベントの中から、また動かせる: " + host.get().log()))
                .thenExecute(() -> {
                    at[0] = machine(helper, mp).engine().runs();
                    on[0] = false; // 触り続けると、チャンクが降りない
                    CompressGameTests.force(level, f.region().origin(), false);
                })
                .thenWaitUntil(() -> helper.assertTrue(GameTestArena.loaded(level, c) == null, "読み込みから外れる"))
                .thenExecute(() -> {
                    CompressGameTests.force(level, f.region().origin(), true);
                    on[0] = true;
                })
                .thenWaitUntil(() -> helper.assertTrue(level.isLoaded(mp) && level.getBlockEntity(mp) instanceof AdvancedMachineBlockEntity m && m.engine().runs() >= at[0] + 3,
                        "読み直した後も動く: " + at[0] + " " + level.isLoaded(mp) + " " + level.getBlockEntity(mp) + (level.getBlockEntity(mp) instanceof ProcessHolder h ? " " + h.engine().runs() + " " + h.engine().status().getString() + " " + host.get().log() : "")))
                .thenExecute(() -> {
                    ProcessEngine e = machine(helper, mp).engine();
                    helper.assertTrue(host.get().isRunning() && logged(host.get(), "made " + (e.runs() - 1)), "プログラムの数も、続きから増える: " + e.runs() + " " + host.get().log());
                    helper.assertTrue(e.auto(slot(e, CLAY)) && e.limit(slot(e, CLAY)) == 50 && e.left() > 900, "設定も残る");
                    long all = e.amount(slot(e, SAND)) + e.runs();
                    helper.assertTrue(all == 200 || all == 199, "砂は、作った分だけ減る: " + all);
                })
                .thenSucceed();
    }

    /** 組み込んだコンピューターごと、持ち運べる。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 6000)
    public static void anAdvancedMachineCanBeCarried(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        ServerLevel level = helper.getLevel();
        CompressRegion r = f.region();
        BlockPos mp = r.output(), to = r.at(4, 3, 9);
        ComputerBlockEntity inner = builtIn(helper, f, COUNTER);
        inner.setComputerLabel("clay");
        String ws = inner.getCore().getWorkspaceId();
        compress(helper, f)
                .thenExecute(() -> {
                    ProcessEngine e = machine(helper, mp).engine();
                    insert(level, mp, Direction.NORTH, Items.SAND, 30);
                    e.setLimit(slot(e, CLAY), 7);
                    e.setAuto(slot(e, SAND), true);
                    feed(level, mp);
                })
                .thenIdle(30)
                .thenExecute(() -> {
                    CompressGameTests.carry(helper, mp, to);
                    AdvancedMachineBlockEntity m = machine(helper, to);
                    helper.assertTrue(m.getComputerLabel().equals("clay") && ws.equals(m.getCore().getWorkspaceId()), "名前とプログラムの場所: " + m.getComputerLabel());
                    helper.assertTrue(m.engine().limit(slot(m.engine(), CLAY)) == 7 && m.engine().auto(slot(m.engine(), SAND)), "設定");
                    helper.assertTrue(m.getCore().script().start(""), "プログラムも動く: " + m.getCore().script().log());
                    none(helper, f.undo(), "どこに置いても、枠の中なら戻せる");
                    helper.assertTrue(level.getBlockEntity(r.at(8, 1, 8)) instanceof ComputerBlockEntity s && s.getComputerLabel().equals("clay"), "Computer に戻る");
                    r.entities(level).forEach(net.minecraft.world.entity.Entity::discard);
                })
                .thenSucceed();
    }
}
