package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.MobInteractHandler;
import com.nishiyu.lunex.common.block.LANCableBlock;
import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.gametest.OperationSamples.Sample;
import com.nishiyu.lunex.gametest.OperationSamples.Scene;
import com.nishiyu.lunex.machine.frame.IMainframePart;
import com.nishiyu.lunex.machine.os.ComputerMenu;
import com.nishiyu.lunex.network.ClientOperations;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.network.WorkspaceAccess;
import com.nishiyu.lunex.network.mcnet.MCNetUtil;
import com.nishiyu.lunex.network.packet.c2s.AppMessageC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.MainframeOverviewActionC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.ProbeUpdateC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.ComputerActionC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.OsC2SPackets.OsActionC2SPacket;
import com.nishiyu.lunex.network.packet.s2c.S2CPackets.AppMessageS2CPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * クライアントから届く操作（S-3。DESIGN_PLAN.md A §4.2）。パケットは、登録したハンドラーまで本物と同じ経路を通す（{@link TestPlayer}）。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class OperationGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final String BATCH = "lunex_operations";
    private static final BlockPos POS = new BlockPos(3, 2, 3);

    private static Vec3 near(GameTestHelper helper) {
        return Vec3.atBottomCenterOf(helper.absolutePos(POS.south(2)));
    }

    private static ComputerBlockEntity computer(GameTestHelper helper, BlockPos pos) {
        helper.setBlock(pos, ModRegistries.COMPUTER.get());
        return (ComputerBlockEntity) helper.getBlockEntity(pos);
    }

    // ==========================================
    // すべての操作（D-9・D-11）
    // ==========================================

    /** 断る場面。どれも、画面を開いた後にそうなった場合を含む。 */
    private enum Denial {
        /** 60 ブロック離れた。 */
        FAR,
        OTHER_DIMENSION,
        SPECTATING,
        /** 別の人が非公開にした。 */
        PRIVATE,
        NOT_OPENED;

        void apply(Scene s) {
            if (this != NOT_OPENED) s.open(s.player);
            switch (this) {
                case FAR -> s.player.moveTo(s.level, s.player.player.position().add(0, 60, 0));
                case OTHER_DIMENSION -> s.player.moveTo(s.level.getServer().getLevel(Level.NETHER), new Vec3(8.5, 100, 8.5));
                case SPECTATING -> s.player.player.setGameMode(GameType.SPECTATOR);
                case PRIVATE -> s.makePrivate();
                default -> {
                }
            }
        }
    }

    private static final Set<String> READS = Set.of("WORKSPACE/editor_request_program", "WORKSPACE/editor_request_sources", "WORKSPACE/editor_request_files");

    /** その操作を断る場面。モブは同じワールドなら離れてもよく、ファイルは一度開けばどこからでもよい。プローブと BioPrinter に持ち主はない。 */
    private static Set<Denial> denials(String name, Target target) {
        return switch (target) {
            case TERMINAL, OS, OVERVIEW, COMPRESS, PORT, ADVANCED -> EnumSet.allOf(Denial.class); // 圧縮の出入口は、枠を出したコンピューターの持ち主が決める
            case PROBE, BIO_PRINTER -> EnumSet.complementOf(EnumSet.of(Denial.PRIVATE));
            case MOB -> EnumSet.complementOf(EnumSet.of(Denial.FAR));
            case WORKSPACE -> READS.contains(name) ? EnumSet.of(Denial.PRIVATE, Denial.NOT_OPENED) : EnumSet.of(Denial.PRIVATE, Denial.NOT_OPENED, Denial.SPECTATING);
            case SCREEN, LOOK -> throw new IllegalArgumentException(name);
        };
    }

    private static void check(GameTestHelper helper, Target target) {
        for (var e : OperationSamples.all().entrySet()) {
            if (e.getValue().target() != target) continue;
            Set<Denial> denials = denials(e.getKey(), target);
            send(helper, e.getKey(), e.getValue(), null, true);
            // 断らない場面では、通る
            for (Denial d : EnumSet.complementOf(EnumSet.copyOf(denials))) if (d != Denial.PRIVATE) send(helper, e.getKey(), e.getValue(), d, true);
            for (Denial d : denials) send(helper, e.getKey(), e.getValue(), d, false);
        }
        helper.succeed();
    }

    /** 1 つの操作を送り、何かが変わる（{@code works}）か、何も変わらず何も答えないかを確かめる。 */
    private static void send(GameTestHelper helper, String name, Sample sample, @Nullable Denial denial, boolean works) {
        Scene s = new Scene(helper);
        try {
            sample.prepare().accept(s);
            if (denial == null) s.open(s.player);
            else denial.apply(s);
            CustomPacketPayload packet = sample.packet().apply(s);
            s.player.received();
            s.player.notices();
            Map<String, String> before = s.snapshot();
            s.player.send(packet);
            Map<String, String> after = s.snapshot();
            List<CustomPacketPayload> answers = s.player.received();
            String where = name + (denial == null ? "" : "（" + denial + "）") + ": ";
            if (works) {
                helper.assertTrue(!after.equals(before) || !answers.isEmpty(), where + "使ってよい人が送っても、何も起きない");
                for (CustomPacketPayload a : answers) helper.assertTrue(!refused(a), where + "断られた " + a);
            } else {
                for (String k : before.keySet()) helper.assertTrue(before.get(k).equals(after.get(k)), where + k + " が変わった\n前 " + before.get(k) + "\n後 " + after.get(k));
                helper.assertTrue(after.keySet().equals(before.keySet()), where + "増えた " + after.keySet());
                for (CustomPacketPayload a : answers) helper.assertTrue(sample.target() == Target.WORKSPACE && refused(a), where + "答えた " + a);
            }
        } finally {
            s.clear();
        }
    }

    /** ファイルの要求を断った答えか（中身も名前も入っていない）。 */
    private static boolean refused(CustomPacketPayload answer) {
        if (!(answer instanceof AppMessageS2CPacket m)) return false;
        CompoundTag t = m.payload();
        return (t.getString("error").equals("permission") || t.getString("reason").equals("permission")) && !t.contains("content") && !t.contains("files") && !t.contains("sources");
    }

    /**
     * 操作を足したら、見本も足す。画面からの要求は {@link #screensTalkOnlyToTheirViewers}、マシンの見た目は
     * {@link CompressGameTests#looksAreKeptOnceAndSentOnRequest} が確かめる。
     */
    @GameTest(template = TEMPLATE, batch = BATCH)
    public static void everyOperationHasASample(GameTestHelper helper) {
        Set<String> tested = new TreeSet<>(OperationSamples.all().keySet());
        tested.addAll(List.of("SCREEN/fetch_request", "LOOK/request"));
        helper.assertTrue(tested.equals(ClientOperations.all()), "見本 " + tested + "\n一覧 " + ClientOperations.all());
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_terminal", timeoutTicks = 400)
    public static void terminalOperationsNeedTheOpenTerminal(GameTestHelper helper) {
        check(helper, Target.TERMINAL);
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_os", timeoutTicks = 400)
    public static void osOperationsNeedTheOpenComputer(GameTestHelper helper) {
        check(helper, Target.OS);
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_overview", timeoutTicks = 400)
    public static void overviewOperationsNeedTheOpenMainframe(GameTestHelper helper) {
        check(helper, Target.OVERVIEW);
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_probe", timeoutTicks = 400)
    public static void probeOperationsNeedTheOpenProbe(GameTestHelper helper) {
        check(helper, Target.PROBE);
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_printer", timeoutTicks = 400)
    public static void bioPrinterOperationsNeedTheOpenPrinter(GameTestHelper helper) {
        check(helper, Target.BIO_PRINTER);
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_mob", timeoutTicks = 400)
    public static void mobOperationsNeedTheOpenSettings(GameTestHelper helper) {
        check(helper, Target.MOB);
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_files", timeoutTicks = 400)
    public static void fileOperationsNeedSomeoneWhoOpenedTheOwner(GameTestHelper helper) {
        check(helper, Target.WORKSPACE);
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_compress", timeoutTicks = 400)
    public static void compressOperationsNeedTheOpenMachine(GameTestHelper helper) {
        check(helper, Target.COMPRESS);
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_port", timeoutTicks = 400)
    public static void portOperationsNeedTheOpenComputer(GameTestHelper helper) {
        check(helper, Target.PORT);
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_advanced", timeoutTicks = 400)
    public static void processOperationsNeedTheOpenAdvancedMachine(GameTestHelper helper) {
        check(helper, Target.ADVANCED);
    }

    /** 一覧にない操作、長すぎる値、開いているメインフレームの部品でないもの、部品の値の範囲の外。 */
    @GameTest(template = TEMPLATE, batch = BATCH + "_bad", timeoutTicks = 100)
    public static void unknownAndOversizedOperationsAreDropped(GameTestHelper helper) {
        Scene m = new Scene(helper);
        try {
            OperationSamples.all().get("OVERVIEW/minecraft:crafter/set_crafter_recipe").prepare().accept(m);
            m.open(m.player);
            BlockPos outside = m.pos.west(2);
            m.level.setBlockAndUpdate(outside, ModRegistries.PROBE_BLOCK.get().defaultBlockState());
            m.player.received();
            Map<String, String> before = m.snapshot();
            m.player.send(new ComputerActionC2SPacket(m.pos, "no_such_action"));
            m.player.send(new OsActionC2SPacket(m.player.player.containerMenu.containerId, Target.OS, "line", "1")); // 開いているのは全体画面で、OS ではない
            m.player.send(new MainframeOverviewActionC2SPacket(m.part, "no_such_action", ""));
            m.player.send(new MainframeOverviewActionC2SPacket(outside, "toggle_active", ""));
            m.player.send(new MainframeOverviewActionC2SPacket(m.part, "set_crafter_recipe", "77:minecraft:oak_log"));
            m.player.send(new MainframeOverviewActionC2SPacket(m.part, "set_crafter_recipe", "0:Not An Id"));
            m.player.send(new MainframeOverviewActionC2SPacket(m.part, "set_crafter_recipe", "0:minecraft:" + "a".repeat(2000)));
            CompoundTag old = new CompoundTag();
            old.putLong("pos", m.pos.asLong());
            old.putString("command", "execute");
            old.putString("arg", "1");
            for (String action : List.of("machine_command", "broadcast_event", "request_sync", "no_such_action")) m.player.send(new AppMessageC2SPacket("global", action, old.copy()));
            helper.assertTrue(m.snapshot().equals(before), "何も変わらない\n前 " + before + "\n後 " + m.snapshot());
            helper.assertTrue(m.player.received().isEmpty(), "何も答えない");
        } finally {
            m.clear();
        }

        Scene c = new Scene(helper);
        try {
            OperationSamples.all().get("OS/name").prepare().accept(c);
            c.open(c.player);
            c.player.received();
            Map<String, String> before = c.snapshot();
            int menu = c.player.player.containerMenu.containerId;
            for (OsActionC2SPacket p : List.of(new OsActionC2SPacket(menu, Target.OS, "no_such_action", ""), new OsActionC2SPacket(menu, Target.OS, "name", "x".repeat(300)), new OsActionC2SPacket(menu, Target.OS, "boot", "../evil.cs"),
                    new OsActionC2SPacket(menu, Target.OS, "show", ""), new OsActionC2SPacket(menu, Target.COMPRESS, "name", "x".repeat(300)), new OsActionC2SPacket(menu, Target.ADVANCED, "off", ""),
                    new OsActionC2SPacket(menu, Target.PORT, "mode", "not a place"), new OsActionC2SPacket(menu, Target.TERMINAL, "edit", ""), new OsActionC2SPacket(menu + 1, Target.OS, "name", "x"))) c.player.send(p);
            helper.assertTrue(c.snapshot().equals(before) && c.player.received().stream().noneMatch(AppMessageS2CPacket.class::isInstance), "OS も変わらない\n前 " + before + "\n後 " + c.snapshot());
        } finally {
            c.clear();
        }

        Scene b = new Scene(helper);
        try {
            OperationSamples.all().get("MOB/label").prepare().accept(b);
            b.open(b.player);
            b.player.received();
            Map<String, String> before = b.snapshot();
            for (String[] m2 : new String[][]{{"label", "set " + "x".repeat(300)}, {"touch", "x".repeat(300)}, {"toggle_private", ""}, {"set_startup", "a.cs"}, {"no_such_command", ""}}) {
                CompoundTag tag = new CompoundTag();
                tag.putInt("entityId", b.mob.getId());
                tag.putString("command", m2[0]);
                tag.putString("arg", m2[1]);
                b.player.send(new AppMessageC2SPacket("global", "bio_mob_command", tag));
            }
            helper.assertTrue(b.snapshot().equals(before) && b.player.received().isEmpty(), "モブも変わらない\n前 " + before + "\n後 " + b.snapshot());
        } finally {
            b.clear();
        }
        helper.succeed();
    }

    /** 離れる・非公開になると、開いていた画面はすぐ閉じる。 */
    @GameTest(template = TEMPLATE, batch = BATCH + "_close", timeoutTicks = 100)
    public static void screensCloseWhenTheyMayNoLongerBeUsed(GameTestHelper helper) {
        Scene s = new Scene(helper);
        OperationSamples.all().get("OS/line").prepare().accept(s);
        s.open(s.player);
        TestPlayer walker = TestPlayer.join(helper, near(helper));
        walker.use(s.pos);
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(s.player.player.containerMenu instanceof ComputerMenu && walker.player.containerMenu instanceof ComputerMenu, "近くにいる間は開いたまま");
            s.makePrivate();
            walker.moveTo(s.level, near(helper).add(0, 60, 0));
        });
        helper.runAfterDelay(6, () -> {
            helper.assertTrue(s.other.player.containerMenu instanceof ComputerMenu, "非公開にした人は開いたまま");
            helper.assertTrue(!(s.player.player.containerMenu instanceof ComputerMenu), "ほかの人の画面は閉じる");
            helper.assertTrue(!(walker.player.containerMenu instanceof ComputerMenu), "離れた人の画面は閉じる");
            s.clear();
            helper.succeed();
        });
    }

    // ==========================================
    // 画面（D-10）
    // ==========================================

    /** 別のワールドにいる人には届かず、別のワールドからは要求できない。携帯画面のセッションは、それを持つ人だけのもの。 */
    @GameTest(template = TEMPLATE, batch = BATCH + "_screen", timeoutTicks = 200)
    public static void screensTalkOnlyToTheirViewers(GameTestHelper helper) {
        Scene s = new Scene(helper);
        OperationSamples.all().get("OVERVIEW/lunex:screen_block/set_screen_mode").prepare().accept(s);
        ProgramSync.save(s.ws, "startup.cs", """
                public class Program : ComputerScript {
                    public override void Main() {
                        FetchRequest += (playerName, requestId, endpoint, payload) => {
                            Console.WriteLine("fetch " + playerName + " " + endpoint + " " + payload);
                            Screen.SendFetchResponse(requestId, "answer " + payload);
                            Screen.SendFetchResponse(requestId, "again");
                            Screen.BroadcastEvent(endpoint, "hello", payload);
                        };
                    }
                }
                """, null);
        TestPlayer nether = TestPlayer.join(helper, near(helper));
        nether.moveTo(s.level.getServer().getLevel(Level.NETHER), new Vec3(8.5, 100, 8.5));
        helper.assertTrue(s.computer.getCore().script().start(""), "起動した: " + s.computer.getCore().script().log());
        String session = s.computer.getCore().script().screens().getUniversalSessionId();
        ItemStack device = new ItemStack(ModRegistries.PORTABLE_SCREEN.get());
        CompoundTag tag = new CompoundTag();
        tag.putUUID("NetworkId", UUID.fromString(session));
        tag.putString("IPAddress", "10.0.0.5");
        device.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));

        helper.startSequence().thenIdle(20).thenExecute(() -> {
            for (TestPlayer p : List.of(s.player, s.other, nether)) p.received();
            s.player.send(fetch(session, "all", "one"));
            nether.send(fetch(session, "all", "forged"));
            s.player.send(fetch(session + ":10.0.0.5", "all", "forged"));
        }).thenIdle(10).thenExecute(() -> {
            List<String> log = s.computer.getCore().script().log();
            helper.assertTrue(log.stream().anyMatch(l -> l.contains("all one")), "見ている人の要求が届く: " + log);
            helper.assertTrue(log.stream().noneMatch(l -> l.contains("forged")), "見ていない人の要求は届かない: " + log);
            List<AppMessageS2CPacket> mine = messages(s.player), others = messages(s.other);
            helper.assertTrue(payloads(mine, "fetch_response").equals(List.of("answer one")), "答えは 1 回だけ: " + mine);
            helper.assertTrue(mine.stream().filter(m -> m.action().equals("fetch_response")).allMatch(m -> m.payload().getString("requestId").equals("my id")), "本人の番号で返す: " + mine);
            helper.assertTrue(payloads(others, "fetch_response").isEmpty(), "ほかの人に、答えは届かない: " + others);
            helper.assertTrue(payloads(mine, "server_event").equals(List.of("one")) && payloads(others, "server_event").equals(List.of("one")), "イベントは見ている全員に届く: " + mine + others);
            helper.assertTrue(messages(nether).isEmpty(), "見ていない人には、何も届かない");
            nether.player.setItemInHand(InteractionHand.MAIN_HAND, device);
        }).thenIdle(2).thenExecute(() -> {
            nether.send(fetch(session + ":10.0.0.5", "10.0.0.5", "two"));
            nether.send(fetch(session + ":10.0.0.6", "10.0.0.5", "forged"));
        }).thenIdle(10).thenExecute(() -> {
            List<AppMessageS2CPacket> theirs = messages(nether);
            helper.assertTrue(payloads(theirs, "fetch_response").equals(List.of("answer two")) && payloads(theirs, "server_event").equals(List.of("two")), "携帯画面は離れても使える: " + theirs);
            helper.assertTrue(messages(s.player).isEmpty() && messages(s.other).isEmpty(), "携帯画面へのイベントは、持っている人だけ");
            helper.assertTrue(s.computer.getCore().script().log().stream().noneMatch(l -> l.contains("forged")), "ほかの端末のふりはできない");
            s.clear();
        }).thenSucceed();
    }

    private static AppMessageC2SPacket fetch(String session, String endpoint, String json) {
        CompoundTag tag = new CompoundTag();
        tag.putString("requestId", "my id");
        tag.putString("endpoint", endpoint);
        tag.putString("json", json);
        return new AppMessageC2SPacket(session, "fetch_request", tag);
    }

    private static List<AppMessageS2CPacket> messages(TestPlayer p) {
        return p.received().stream().filter(AppMessageS2CPacket.class::isInstance).map(AppMessageS2CPacket.class::cast)
                .filter(m -> m.action().equals("fetch_response") || m.action().equals("server_event")).toList();
    }

    private static List<String> payloads(List<AppMessageS2CPacket> from, String action) {
        return from.stream().filter(m -> m.action().equals(action)).map(m -> m.payload().getString("json")).toList();
    }

    // ==========================================
    // 持ち主（D-11）
    // ==========================================

    @GameTest(template = TEMPLATE, batch = BATCH)
    public static void aPlacedMachineRemembersWhoPlacedIt(GameTestHelper helper) {
        TestPlayer p = TestPlayer.join(helper, near(helper));
        p.player.getInventory().setItem(0, new ItemStack(ModRegistries.COMPUTER_ITEM.get()));
        p.player.getInventory().selected = 0;
        BlockPos floor = helper.absolutePos(POS.below());
        p.use(floor);
        BlockPos placed = floor.above();
        helper.assertTrue(helper.getLevel().getBlockEntity(placed) instanceof ComputerBlockEntity, "置けた");
        CompoundTag data = ((ComputerBlockEntity) helper.getLevel().getBlockEntity(placed)).getCore().persistentData;
        helper.assertTrue(p.player.getUUID().equals(Ownership.owner(data)), "設置した人が持ち主: " + data);
        helper.assertTrue(!Ownership.isPrivate(data), "初めは公開");
        helper.succeed();
    }

    private static boolean opens(Scene s, TestPlayer p) {
        p.player.closeContainer();
        p.notices();
        s.open(p);
        return p.player.containerMenu != p.player.inventoryMenu;
    }

    private static void command(Scene s, TestPlayer p, String arg) {
        Scene.type(p, s.pos, "/private " + arg);
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_private", timeoutTicks = 100)
    public static void aPrivateMachineIsOnlyForItsOwnerAndOperators(GameTestHelper helper) {
        Scene s = new Scene(helper);
        try {
            OperationSamples.all().get("TERMINAL/terminal").prepare().accept(s); // 持ち主のいない、組み立てたコンピューター
            CompoundTag data = s.computer.getCore().persistentData;
            helper.assertTrue(opens(s, s.player) && opens(s, s.other), "初めはだれでも開ける");
            command(s, s.player, "off");
            helper.assertTrue(Ownership.owner(data) == null, "公開のままなら、持ち主は決まらない");
            command(s, s.other, "maybe");
            helper.assertTrue(!Ownership.isPrivate(data), "on か off だけ");
            s.makePrivate();

            helper.assertTrue(!opens(s, s.player), "ほかの人は開けない");
            List<String> why = s.player.notices();
            helper.assertTrue(why.size() == 1 && why.getFirst().contains(s.other.player.getGameProfile().getName()), "持ち主の名前を出す: " + why);
            s.player.use(s.pos.offset(2, 0, 0));
            helper.assertTrue(s.player.player.containerMenu == s.player.player.inventoryMenu, "部品からも開けない");
            helper.assertTrue(!WorkspaceAccess.canEdit(s.player.player, s.ws), "前に開いた人も、ファイルを読めない");
            helper.assertTrue(opens(s, s.other) && WorkspaceAccess.canEdit(s.other.player, s.ws), "持ち主は使える");

            // ディスク・携帯画面
            ItemStack disk = new ItemStack(ModRegistries.PROGRAM_DISK.get());
            CompoundTag program = new CompoundTag();
            program.putString("ProgramName", "evil");
            program.putString("ProgramCode", "// evil");
            disk.set(DataComponents.CUSTOM_DATA, CustomData.of(program));
            s.player.player.setItemInHand(InteractionHand.MAIN_HAND, disk);
            s.player.player.setShiftKeyDown(true);
            s.player.use(s.pos);
            helper.assertTrue(!s.files().containsKey("evil.cs"), "ディスクも入れられない: " + s.files().keySet());
            s.player.player.setShiftKeyDown(false);
            s.player.player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);

            // OP は使えて、公開に戻せる。持ち主は変わらない
            s.player.permissions = 2;
            helper.assertTrue(opens(s, s.player), "OP は開ける");
            command(s, s.player, "off");
            helper.assertTrue(!Ownership.isPrivate(data) && s.other.player.getUUID().equals(Ownership.owner(data)), "公開に戻った。持ち主は同じ: " + data);
            s.player.permissions = 0;
            helper.assertTrue(opens(s, s.player), "公開なら、だれでも開ける");
            command(s, s.player, "on");
            helper.assertTrue(!Ownership.isPrivate(data), "持ち主がいるコンピューターは、ほかの人が非公開にできない");
            helper.succeed();
        } finally {
            s.clear();
        }
    }

    @GameTest(template = TEMPLATE, batch = BATCH + "_private", timeoutTicks = 100)
    public static void aPrivateMobIsOnlyForItsOwnerAndOperators(GameTestHelper helper) {
        Scene s = new Scene(helper);
        try {
            OperationSamples.all().get("MOB/set_private").prepare().accept(s);
            s.mob.getPersistentData().putBoolean("PrivateMode", true); // 古い印（どこにも効いていなかった）
            helper.assertTrue(opens(s, s.player), "古い印だけのモブは公開");
            s.makePrivate();
            helper.assertTrue(!opens(s, s.player), "ほかの人は設定画面を開けない");
            helper.assertTrue(s.player.notices().stream().anyMatch(n -> n.contains(s.other.player.getGameProfile().getName())), "持ち主の名前を出す");
            MobInteractHandler.openInventory(s.mob, s.player.player);
            helper.assertTrue(s.player.player.containerMenu == s.player.player.inventoryMenu, "インベントリも開けない");
            helper.assertTrue(!WorkspaceAccess.canEdit(s.player.player, s.ws), "前に開いた人も、ファイルを読めない");
            helper.assertTrue(opens(s, s.other), "持ち主は開ける");
            CompoundTag saved = s.mob.saveWithoutId(new CompoundTag());
            CustomBioMobEntity again = ModRegistries.CUSTOM_BIO_MOB.get().create(s.level);
            again.load(saved);
            helper.assertTrue(Ownership.isPrivate(again.getPersistentData()) && s.other.player.getUUID().equals(Ownership.owner(again.getPersistentData())), "保存して読み直しても非公開");
            helper.succeed();
        } finally {
            s.clear();
        }
    }

    // ==========================================
    // チャンクを読み込まない（D-9・D-12）
    // ==========================================

    @GameTest(template = TEMPLATE, batch = BATCH)
    public static void packetsNeverLoadChunks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestPlayer p = TestPlayer.join(helper, near(helper));
        ChunkPos chunk = GameTestArena.farChunk(helper);
        BlockPos pos = chunk.getMiddleBlockPosition(0);
        CompoundTag tag = new CompoundTag();
        tag.putLong("pos", pos.asLong());
        tag.putString("programName", "a.cs");
        tag.putString("command", "boot");
        tag.putString("requestId", "r");
        p.send(new ComputerActionC2SPacket(pos, "edit"));
        helper.assertTrue(GameTestArena.loaded(level, chunk) == null, "端末の操作で読み込まない");
        p.send(new MainframeOverviewActionC2SPacket(pos, "stop_vm", ""));
        helper.assertTrue(GameTestArena.loaded(level, chunk) == null, "Overview の操作で読み込まない");
        p.send(new ProbeUpdateC2SPacket(pos, ProbeUpdateC2SPacket.Action.TOGGLE_VISIBLE, null, ""));
        helper.assertTrue(GameTestArena.loaded(level, chunk) == null, "プローブの操作で読み込まない");
        for (String action : List.of("machine_command", "bio_mob_command", "editor_request_program", "sync_program", "delete_program")) {
            p.send(new AppMessageC2SPacket("global", action, tag.copy()));
            helper.assertTrue(GameTestArena.loaded(level, chunk) == null, action + " で読み込まない");
        }
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, batch = BATCH, timeoutTicks = 200)
    public static void theNetworkSearchStopsAtUnloadedChunks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos first = GameTestArena.farChunk(helper);
        level.setChunkForced(first.x, first.z, true);
        // 強制読み込みで使えるようになるのは、2 つ隣まで。途中で始めると、残りの読み込みが探索のせいに見える
        helper.startSequence().thenWaitUntil(() -> {
            for (ChunkPos c : ChunkPos.rangeClosed(first, 2).toList()) helper.assertTrue(GameTestArena.loaded(level, c) != null, "読み込みが終わった: " + c);
        }).thenIdle(5).thenExecute(() -> {
            // 使えるチャンクの東の端まで LAN ケーブルを引く
            int last = first.x;
            while (GameTestArena.loaded(level, new ChunkPos(last + 1, first.z)) != null) last++;
            ChunkPos beyond = new ChunkPos(last + 1, first.z);
            BlockState cable = ModRegistries.LAN_CABLE_BLOCK.get().defaultBlockState()
                    .setValue(LANCableBlock.EAST, LANCableBlock.CableState.CONNECTED).setValue(LANCableBlock.WEST, LANCableBlock.CableState.CONNECTED)
                    .setValue(LANCableBlock.UP, LANCableBlock.CableState.CONNECTED);
            BlockPos start = new BlockPos(new ChunkPos(last, first.z).getMinBlockX(), 100, first.getMinBlockZ() + 8);
            BlockPos end = new BlockPos(new ChunkPos(last, first.z).getMaxBlockX(), 100, first.getMinBlockZ() + 8);
            for (BlockPos p : BlockPos.betweenClosed(start, end)) level.setBlock(p, cable, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            helper.assertTrue(GameTestArena.loaded(level, beyond) == null, "ケーブルを置いても、隣のチャンクを読み込まない");

            // 親機が読み込まれていない部品
            BlockPos part = start.above();
            level.setBlock(part, ModRegistries.MACHINE_FRAME.get().defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            BlockPos master = new BlockPos(beyond.getMinBlockX() + 1, 100, part.getZ());
            ((IMainframePart) level.getBlockEntity(part)).setMasterPos(master);
            List<BlockPos> found = MCNetUtil.getConnectedDevices(level, start);
            helper.assertTrue(GameTestArena.loaded(level, beyond) == null, "探索で隣のチャンクを読み込まない");
            helper.assertTrue(!found.contains(master), "使えない親機は見つからないのと同じ: " + found);

            // 離れたルーターの位置を覚えているコンピューター
            BlockPos inner = start.offset(4, 2, 0); // 端のブロックは、変わるたびにバニラが隣のチャンクを待つ
            level.setBlock(inner, ModRegistries.COMPUTER.get().defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            ComputerBlockEntity m = (ComputerBlockEntity) level.getBlockEntity(inner);
            helper.assertTrue(GameTestArena.loaded(level, beyond) == null, "コンピューターを置いても、隣のチャンクを読み込まない");
            m.getCore().persistentData.putLong("RouterPos", master.asLong());
            m.getCore().script().screens().getUniversalSessionId();
            helper.assertTrue(GameTestArena.loaded(level, beyond) == null, "覚えているルーターのチャンクを読み込まない");
            for (BlockPos p : BlockPos.betweenClosed(start, end.above(2))) level.removeBlock(p, false);
            level.setChunkForced(first.x, first.z, false);
            helper.succeed();
        });
    }

    // ==========================================
    // モブのインベントリ
    // ==========================================

    @GameTest(template = TEMPLATE, batch = BATCH)
    public static void aMobInventoryClosesWhenTheMobIsGone(GameTestHelper helper) {
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), Vec3.atBottomCenterOf(POS));
        mob.initializeMob(List.of(), List.of(), List.of(ModBehaviors.MECHANICAL.getId()), 9, BioMobGenerator.calculateStatus(Map.of(), List.of()));
        mob.inventory.setItem(0, new ItemStack(Items.DIAMOND, 3));
        TestPlayer p = TestPlayer.join(helper, near(helper));
        MobInteractHandler.openInventory(mob, p.player);
        helper.assertTrue(p.player.containerMenu instanceof ChestMenu, "開ける");
        helper.assertTrue(p.player.containerMenu.stillValid(p.player), "モブがいる間は使える");
        mob.remove(net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK);
        helper.assertTrue(!p.player.containerMenu.stillValid(p.player), "アンロードされたモブからは取り出せない（読み直すとアイテムが増える）");
        helper.succeed();
    }
}
