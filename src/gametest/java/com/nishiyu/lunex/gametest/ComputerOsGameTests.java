package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.AdvancedMachineBlockEntity;
import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.common.block.MachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.gametest.compress.CompressDemo;
import com.nishiyu.lunex.machine.compress.CompressBench;
import com.nishiyu.lunex.machine.compress.CompressBench.Phase;
import com.nishiyu.lunex.machine.compress.CompressText;
import com.nishiyu.lunex.machine.compress.FlowKey;
import com.nishiyu.lunex.machine.compress.MachineProcess;
import com.nishiyu.lunex.machine.compress.StructureSnapshot;
import com.nishiyu.lunex.machine.os.ComputerMenu;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.computer.ComputerHost;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.nishiyu.lunex.gametest.CompressAdvancedGameTests.bench;
import static com.nishiyu.lunex.gametest.CompressAdvancedGameTests.press;
import static com.nishiyu.lunex.gametest.CompressAdvancedGameTests.shown;
import static com.nishiyu.lunex.gametest.CompressGameTests.none;
import static com.nishiyu.lunex.gametest.CompressGameTests.sample;

/** コンピューターの OS（DESIGN_PLAN.md C7）と、前の版の名前のワールド（C10）。 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class ComputerOsGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos POS = new BlockPos(3, 2, 3);
    /** 今の ID → 前の版の ID。ブロック・アイテム・ブロックエンティティで同じ。 */
    private static final Map<String, String> OLD = Map.of("lunex:computer", "lunex:simple_machine", "lunex:machine", "lunex:compressed_machine");

    // ==========================================
    // 前の版のワールド
    // ==========================================

    /** 保存するデータの中の ID を、前の版の物に替える。 */
    private static Tag old(Tag t) {
        if (t instanceof StringTag s) return StringTag.valueOf(OLD.getOrDefault(s.getAsString(), s.getAsString()));
        if (t instanceof CompoundTag c) {
            CompoundTag out = new CompoundTag();
            for (String k : c.getAllKeys()) out.put(k, old(c.get(k)));
            return out;
        }
        if (t instanceof ListTag l) {
            ListTag out = new ListTag();
            for (Tag e : l) out.add(old(e));
            return out;
        }
        return t.copy();
    }

    private static CompoundTag old(GameTestHelper helper, CompoundTag now) {
        CompoundTag out = (CompoundTag) old((Tag) now);
        String text = out.toString();
        helper.assertTrue(!out.equals(now) && !text.contains("\"lunex:computer\"") && !text.contains("\"lunex:machine\""), "前の版の ID にした: " + text);
        return out;
    }

    /** ダイヤモンドが 3 個できているマシン。 */
    private static void made(MachineBlockEntity m, HolderLookup.Provider reg) {
        m.engine().init(UUID.randomUUID(), new MachineProcess(List.of(new MachineProcess.Entry(FlowKey.of(Items.COAL), 1, EnumSet.of(Direction.NORTH))),
                List.of(new MachineProcess.Entry(FlowKey.of(Items.DIAMOND), 1, EnumSet.of(Direction.EAST))), 1, 100, true), "", Direction.SOUTH);
        CompoundTag tag = m.saveWithoutMetadata(reg).copy();
        tag.putLongArray("Ready", new long[]{3});
        m.loadWithComponents(tag, reg);
    }

    /** 前の版で保存したチャンクを読むと、コンピューターとマシンが、名前・プログラム・設定・中身を保ったまま、今の名前のブロックになる。 */
    @GameTest(template = TEMPLATE)
    public static void chunksSavedUnderTheOldNamesStillLoad(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        HolderLookup.Provider reg = level.registryAccess();
        BlockPos pos = helper.absolutePos(POS);
        ChunkPos chunk = new ChunkPos(pos);
        // 1 つのチャンクに収まる場所
        BlockPos c = chunk.getBlockAt(4, pos.getY(), 4), m = chunk.getBlockAt(6, pos.getY(), 4), b = chunk.getBlockAt(8, pos.getY(), 4);
        level.setBlockAndUpdate(c, ModRegistries.COMPUTER.get().defaultBlockState());
        level.setBlockAndUpdate(m, ModRegistries.MACHINE.get().defaultBlockState());
        level.setBlockAndUpdate(b, Blocks.BARREL.defaultBlockState());
        ComputerBlockEntity computer = (ComputerBlockEntity) level.getBlockEntity(c);
        String ws = GameTestArena.workspace(helper, "gt_old_");
        computer.getCore().setWorkspaceId(ws);
        computer.setProgramName("startup.cs");
        computer.setComputerLabel("office");
        CompressBench bench = CompressBench.of(computer);
        bench.setName("Mill");
        MachineBlockEntity machine = (MachineBlockEntity) level.getBlockEntity(m);
        made(machine, reg);
        BarrelBlockEntity barrel = (BarrelBlockEntity) level.getBlockEntity(b);
        barrel.setItem(0, new ItemStack(ModRegistries.COMPUTER_ITEM.get(), 7));
        ItemStack carried = new ItemStack(ModRegistries.MACHINE_ITEM.get());
        machine.saveToItem(carried, reg);
        barrel.setItem(1, carried);

        CompoundTag saved = old(helper, ChunkSerializer.write(level, level.getChunkAt(c)));
        for (BlockPos p : new BlockPos[]{c, m, b}) level.removeBlockEntity(p);
        for (BlockPos p : new BlockPos[]{c, m, b}) level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
        LevelChunk read = ((ImposterProtoChunk) ChunkSerializer.read(level, level.getPoiManager(), new RegionStorageInfo("gametest", level.dimension(), "chunk"), chunk, saved)).getWrapped();
        read.runPostLoad();

        helper.assertTrue(read.getBlockState(c).is(ModRegistries.COMPUTER.get()) && read.getBlockState(m).is(ModRegistries.MACHINE.get()), "今の名前のブロックになる: " + read.getBlockState(c) + " " + read.getBlockState(m));
        helper.assertTrue(read.getBlockEntity(c) instanceof ComputerBlockEntity now && now.getType() == ModRegistries.COMPUTER_BE.get() && now.getComputerLabel().equals("office")
                && now.getProgramName().equals("startup.cs") && now.getCore().getWorkspaceId().equals(ws) && CompressBench.of(now).name().equals("Mill"), "名前・プログラム・設定が残る: " + read.getBlockEntity(c));
        helper.assertTrue(read.getBlockEntity(m) instanceof MachineBlockEntity now && now.engine().amount(~0) == 3 && now.engine().id().equals(machine.engine().id()), "中身が残る: " + read.getBlockEntity(m));
        BarrelBlockEntity items = (BarrelBlockEntity) read.getBlockEntity(b);
        helper.assertTrue(items.getItem(0).is(ModRegistries.COMPUTER_ITEM.get()) && items.getItem(0).getCount() == 7, "アイテムも残る: " + items.getItem(0));
        helper.assertTrue(items.getItem(1).is(ModRegistries.MACHINE_ITEM.get()), "運んでいるマシンも残る: " + items.getItem(1));

        // 運んでいたマシンを置く
        TestPlayer player = TestPlayer.join(helper, pos.south(2).getCenter());
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        player.player.setItemInHand(InteractionHand.MAIN_HAND, items.getItem(1).copy());
        player.use(pos.below());
        helper.assertTrue(level.getBlockEntity(pos) instanceof MachineBlockEntity now && now.engine().amount(~0) == 3, "置くと、中身も戻る: " + level.getBlockEntity(pos));
        helper.succeed();
    }

    /** 前の版でしまった元の構造と見た目も、読める。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 6000)
    public static void originalsStoredUnderTheOldNamesCanBeRestored(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        ServerLevel level = helper.getLevel();
        BlockPos mp = f.region().output(), home = f.region().at(8, 1, 8);
        level.setBlockAndUpdate(home, ModRegistries.COMPUTER.get().defaultBlockState());
        ((ComputerBlockEntity) level.getBlockEntity(home)).setComputerLabel("inside");
        none(helper, f.start(), "始める");
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(f.result() != null && f.result().exact(), "くり返しを見つける: " + f.message()))
                .thenExecute(() -> {
                    none(helper, f.compress(), "圧縮する");
                    AdvancedMachineBlockEntity m = (AdvancedMachineBlockEntity) level.getBlockEntity(mp);
                    Path folder = level.getServer().getWorldPath(LevelResource.ROOT).resolve("lunex_compress"), file = folder.resolve("structures").resolve(m.engine().id() + ".nbt");
                    try {
                        NbtIo.writeCompressed(old(helper, NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap())), file);
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                    CompoundTag look = new CompoundTag();
                    ListTag palette = new ListTag();
                    for (String id : OLD.values()) {
                        CompoundTag t = new CompoundTag();
                        t.putString("Name", id);
                        palette.add(t);
                    }
                    look.put("Palette", palette);
                    helper.assertTrue(StructureSnapshot.palette(look, level.holderLookup(Registries.BLOCK)).stream().noneMatch(s -> s.isAir()), "見た目のブロックも分かる");
                    none(helper, f.undo(), "元に戻す");
                    helper.assertTrue(level.getBlockState(f.region().at(1, 2, 1)).is(CompressDemo.WASHER.get()), "元に戻る");
                    helper.assertTrue(level.getBlockEntity(home) instanceof ComputerBlockEntity c && c.getComputerLabel().equals("inside"), "コンピューターも、名前を保って戻る: " + level.getBlockEntity(home));
                })
                .thenSucceed();
    }

    // ==========================================
    // OS
    // ==========================================

    private static ComputerBlockEntity place(GameTestHelper helper, String code) {
        helper.setBlock(POS, ModRegistries.COMPUTER.get());
        ComputerBlockEntity m = (ComputerBlockEntity) helper.getBlockEntity(POS);
        String ws = GameTestArena.workspace(helper, "gt_os_");
        m.getCore().setWorkspaceId(ws);
        m.setProgramName("startup.cs");
        ProgramSync.save(ws, "startup.cs", code, null);
        return m;
    }

    /** 組み立てずに、OS からプログラムを始めて止められる。前の版の書き方のプログラムは、普通の誤りになり、ファイルは残る。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void programsStartAndStopWithoutAssembling(GameTestHelper helper) {
        String before = "public class Program : MachineScript {\n    public override void Main() {\n    }\n}\n";
        ComputerBlockEntity m = place(helper, """
                public class Program : ComputerScript {
                    public override void Main() {
                        Tick += () => { };
                        Console.WriteLine("hello " + Computer.GetLabel());
                    }
                }
                """);
        ProgramSync.save(m.getCore().getWorkspaceId(), "before.cs", before, null);
        TestPlayer player = TestPlayer.join(helper, helper.absolutePos(POS).south(2).getCenter());
        player.use(m.getBlockPos());
        helper.assertTrue(player.player.containerMenu.getClass() == ComputerMenu.class && !m.isMainframeMaster, "1 ブロックのまま開く: " + player.player.containerMenu);
        CompoundTag t = shown(helper, player);
        helper.assertTrue(t.getBoolean("Simulation") && t.getString("Program").isEmpty() && t.getList("Files", Tag.TAG_STRING).size() == 2, "ファイルが見える: " + t);
        press(player, Target.OS, "name", "office");
        press(player, Target.OS, "start", "startup.cs");
        ComputerHost host = m.getCore().script();
        helper.runAfterDelay(5, () -> {
            helper.assertTrue(host.isRunning() && host.log().stream().anyMatch(l -> l.contains("hello office")), "動く: " + host.log());
            helper.assertValueEqual(shown(helper, player).getString("Program"), "startup.cs", "動いている物が見える");
            press(player, Target.OS, "stop", "");
            helper.assertTrue(!host.isRunning() && shown(helper, player).getString("Program").isEmpty(), "止まる");
            press(player, Target.OS, "start", "before.cs");
            helper.assertTrue(!host.isRunning() && !shown(helper, player).getString("Trouble").isEmpty(), "動かない理由が見える: " + shown(helper, player));
            helper.assertValueEqual(ProgramSync.files().read(m.getCore().getWorkspaceId(), "before.cs").text(), before, "ファイルは残る");
            press(player, Target.OS, "start", "startup.cs");
            helper.assertTrue(shown(helper, player).getString("Trouble").isEmpty(), "起動できたら、理由は消える");
            helper.succeed();
        });
    }

    private static void type(TestPlayer p, String line) {
        press(p, Target.OS, "line", line);
    }

    /** 端末の、訳す前の文が入った行。 */
    private static boolean told(ComputerBlockEntity m, CompressText text) {
        return m.getCore().script().log().stream().anyMatch(l -> l.contains("\"" + text.key() + "\""));
    }

    /** 圧縮の文が、チャットか画面の下に出たか。 */
    private static List<String> talk(List<ClientboundSystemChatPacket> all) {
        return all.stream().map(ClientboundSystemChatPacket::content).filter(c -> c.getContents() instanceof TranslatableContents t && t.getKey().startsWith("compress.lunex.")).map(Component::getString).toList();
    }

    /** 端末だけで、枠を出してから元に戻すまでができる。結果は、OS の履歴と音で知らせ、画面の下とチャットには出さない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 6000)
    public static void theTerminalDrivesTheTrialAndTheResultStaysInTheOs(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        ServerLevel level = helper.getLevel();
        BlockPos mp = f.region().output();
        none(helper, f.show(false), "枠をしまう");
        ComputerBlockEntity m = f.computer();
        TestPlayer player = TestPlayer.join(helper, f.pos().south(2).getCenter());
        player.use(f.pos());
        type(player, "/trial");
        helper.assertTrue(!f.running() && told(m, CompressText.SHOW_FIRST), "断った理由は、端末に出る: " + m.getCore().script().log());
        type(player, "/frame");
        helper.assertTrue(f.isShown() && f.phase() == Phase.IDLE, "枠が出る");
        type(player, "/frame sideways");
        helper.assertTrue(f.isShown() && told(m, CompressText.CMD_USAGE), "使い方を出す");
        type(player, "/trial");
        helper.assertTrue(f.phase() == Phase.RUNNING, "試運転中: " + f.message());
        type(player, "/trial slow");
        helper.assertValueEqual(f.speed(), 1, "等速");
        type(player, "/trial fast");
        player.player.closeContainer(); // 画面を閉じても続く
        player.received(ClientboundSoundPacket.class);
        helper.startSequence().thenIdle(60)
                .thenExecute(() -> helper.assertTrue(talk(player.received(ClientboundSystemChatPacket.class)).isEmpty(), "経過は、画面の外に出ない"))
                .thenWaitUntil(() -> helper.assertTrue(f.result() != null && f.result().exact(), "くり返しを見つける: " + f.message()))
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertTrue(f.phase() == Phase.READY, "圧縮できる");
                    helper.assertTrue(!player.received(ClientboundSoundPacket.class).isEmpty(), "音で知らせる");
                    player.use(f.pos());
                    CompoundTag t = shown(helper, player);
                    helper.assertTrue(t.getString("Phase").equals("READY") && !t.getString("Result").isEmpty() && t.getList("In", Tag.TAG_COMPOUND).size() == 3, "タブに、結果と量が出る: " + t);
                    helper.assertValueEqual(t.getList("History", Tag.TAG_COMPOUND).getCompound(0).getString("Event"), "EXACT", "履歴に残る");
                    type(player, "/compress Clay Mill");
                    helper.assertTrue(level.getBlockEntity(mp) instanceof MachineBlockEntity made && made.name().equals("Clay Mill"), "付けた名前のマシンになる: " + level.getBlockEntity(mp) + f.message());
                    helper.assertTrue(f.name().isEmpty() && f.phase() == Phase.IDLE, "名前は 1 度だけ使う");
                    type(player, "/undo");
                    helper.assertTrue(level.getBlockState(f.region().at(1, 2, 1)).is(CompressDemo.WASHER.get()) && f.name().equals("Clay Mill"), "元に戻る。名前は、次に使えるように残る: " + f.message());
                    List<String> events = shown(helper, player).getList("History", Tag.TAG_COMPOUND).stream().map(x -> ((CompoundTag) x).getString("Event")).toList();
                    helper.assertTrue(events.size() >= 3 && events.subList(0, 3).equals(List.of("RESTORED", "COMPRESSED", "EXACT")), "新しい順に残る: " + events);
                    type(player, "/frame off");
                    helper.assertTrue(!f.isShown() && told(m, CompressText.FRAME_HIDDEN), "枠をしまう");
                    helper.assertTrue(talk(player.received(ClientboundSystemChatPacket.class)).isEmpty(), "結果も、チャットに出ない");
                })
                .thenSucceed();
    }

    /** 失敗は、枠の色・履歴・音で分かり、設定と一緒に保存する。クライアントへの更新には、枠を描く分しか載せない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void failuresAndSettingsAreSaved(GameTestHelper helper) {
        CompressBench f = sample(helper, "power");
        HolderLookup.Provider reg = helper.getLevel().registryAccess();
        TestPlayer player = TestPlayer.join(helper, f.pos().south(2).getCenter());
        player.use(f.pos());
        bench(player, "slow");
        press(player, Target.COMPRESS, "name", "  Mill§4\u0007 " + "x".repeat(100));
        helper.assertTrue(f.name().startsWith("Mill") && f.name().length() <= CompressBench.MAX_NAME && f.name().indexOf('\u0007') < 0, "名前は、短くして受ける: " + f.name());
        bench(player, "start");
        helper.assertTrue(f.running() && f.speed() == 1, "決めておいた速さで始まる: " + f.message());
        helper.runAfterDelay(20, () -> {
            player.received(ClientboundSoundPacket.class);
            f.stop(CompressText.NOT_LOADED.with());
            helper.assertTrue(f.phase() == Phase.FAILED, "失敗した");
            CompoundTag t = shown(helper, player);
            helper.assertTrue(t.getString("Phase").equals("FAILED") && t.getList("History", Tag.TAG_COMPOUND).getCompound(0).getString("Event").equals("FAILED"), "履歴に残る: " + t);

            ComputerBlockEntity again = (ComputerBlockEntity) BlockEntity.loadStatic(f.pos(), f.computer().getBlockState(), f.computer().saveWithFullMetadata(reg).copy(), reg);
            CompressBench loaded = again.getExistingData(ModRegistries.COMPRESS_BENCH).orElseThrow();
            helper.assertTrue(loaded.isShown() && loaded.phase() == Phase.FAILED && loaded.speed() == 1 && loaded.name().equals(f.name()), "枠・失敗・速さ・名前が残る");
            CompoundTag state = new CompoundTag();
            again.setLevel(helper.getLevel());
            loaded.state(state);
            helper.assertValueEqual(state.getList("History", Tag.TAG_COMPOUND), t.getList("History", Tag.TAG_COMPOUND), "履歴が残る");

            String update = f.computer().getUpdateTag(reg).toString();
            helper.assertTrue(update.contains("FAILED") && !update.contains("Mill") && !update.contains("History"), "名前と履歴は、画面を開いた人にだけ送る: " + update);
            bench(player, "hide");
            bench(player, "show");
            helper.assertTrue(f.phase() == Phase.IDLE, "枠を出し直すと、待っている様子に戻る");
        });
        helper.runAfterDelay(22, () -> { // 送った物は、tick の終わりに届く
            helper.assertTrue(!player.received(ClientboundSoundPacket.class).isEmpty(), "失敗を、音で知らせる");
            helper.succeed();
        });
    }
}
