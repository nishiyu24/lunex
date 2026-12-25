package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.traits.ModTraits;
import com.nishiyu.lunex.bio.entity.traits.TraitRegistry;
import com.nishiyu.lunex.common.block.AdvancedMachineBlockEntity;
import com.nishiyu.lunex.common.block.BioPrinterBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlock;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import com.nishiyu.lunex.machine.compress.CompressBench;
import com.nishiyu.lunex.machine.compress.FlowKey;
import com.nishiyu.lunex.machine.compress.MachineProcess;
import com.nishiyu.lunex.machine.compress.ProcessEngine;
import com.nishiyu.lunex.machine.frame.MainframeActionProviders.CrafterActionProvider;
import com.nishiyu.lunex.machine.frame.MainframeActionProviders.FurnaceActionProvider;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.ProgramPackets;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.network.packet.c2s.AppMessageC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.BioPrinterAiC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.BioPrinterSelectC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.CompressC2SPackets.CompressActionC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.MainframeOverviewActionC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.ProbeUpdateC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.SimpleMachineActionC2SPacket;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * クライアントから受けるすべての操作の見本（S-3）。1 つの操作につき 1 つ。どれも、使ってよい人が送れば {@link Scene#snapshot} が変わる。
 * 操作を足して見本を足し忘れると、{@code OperationGameTests.everyOperationHasASample} が落ちる。
 */
final class OperationSamples {

    /** 対象を置く場所（GameTest の中の位置）。 */
    static final BlockPos POS = new BlockPos(3, 2, 3);

    /** プログラムの中身（動き続けるだけ）。 */
    private static final String MOB_PROGRAM = "public class Program : MobScript {\n    public override async Task Main(Mob mob) {\n        await Wait(1000);\n    }\n}\n";
    private static final String MACHINE_PROGRAM = "public class Program : MachineScript {\n    public override void Main() {\n        Tick += () => { };\n    }\n}\n";

    /** 1 つの操作。{@code prepare} は場面を作り、{@code packet} は画面を開いた後に作る。 */
    record Sample(Target target, Consumer<Scene> prepare, Function<Scene, CustomPacketPayload> packet) {
    }

    private OperationSamples() {
    }

    // ==========================================
    // 場面
    // ==========================================

    /** 操作の対象と、それを使う人。終わったら {@link #clear} で片付ける。 */
    static final class Scene {
        final GameTestHelper helper;
        final ServerLevel level;
        BlockPos pos;
        /** 操作する人。 */
        TestPlayer player;
        /** 別の人（持ち主になる）。 */
        TestPlayer other;
        SimpleMachineBlockEntity machine;
        CustomBioMobEntity mob;
        BioPrinterBlockEntity printer;
        /** 部品の位置。 */
        BlockPos part;
        String ws = "";

        Scene(GameTestHelper helper) {
            this.helper = helper;
            this.level = helper.getLevel();
            this.pos = helper.absolutePos(POS);
            this.player = join();
            this.other = join();
        }

        /** 場面を {@code p} へ移す。 */
        void at(BlockPos p) {
            pos = p;
            for (TestPlayer t : List.of(player, other)) t.moveTo(level, Vec3.atBottomCenterOf(p.south(2)));
        }

        private TestPlayer join() {
            return TestPlayer.join(helper, Vec3.atBottomCenterOf(pos.south(2)));
        }

        /** 対象を、本物の入口（右クリック・タブレット）で開く。 */
        void open(TestPlayer p) {
            if (mob != null) {
                p.player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModRegistries.PROGRAMMER_TABLET.get()));
                p.player.interactOn(mob, InteractionHand.MAIN_HAND);
            } else {
                p.use(pos);
            }
        }

        /** 別の人が開いて、非公開にする。 */
        void makePrivate() {
            if (mob != null) {
                open(other);
                other.send(mobCommand(this, "set_private", "true", ""));
            } else {
                other.use(machine.getBlockPos());
                other.send(new SimpleMachineActionC2SPacket(machine.getBlockPos(), "private", "", "on"));
            }
            CompoundTag data = mob != null ? mob.getPersistentData() : machine.getCore().persistentData;
            helper.assertTrue(Ownership.isPrivate(data) && other.player.getUUID().equals(Ownership.owner(data)), "非公開にした: " + data);
        }

        /** 操作が変えうるもののすべて。初めて読むと空の入れ物が作られるものがあるので、2 回目に読んだ値を使う。 */
        Map<String, String> snapshot() {
            read();
            return read();
        }

        private Map<String, String> read() {
            Map<String, String> out = new LinkedHashMap<>();
            for (BlockPos p : BlockPos.betweenClosed(pos.offset(-3, 0, -3), pos.offset(3, 3, 3))) {
                if (level.getBlockState(p).isAir()) continue;
                BlockEntity be = level.getBlockEntity(p);
                out.put("block " + p.toShortString(), level.getBlockState(p) + (be == null ? "" : " " + be.saveWithFullMetadata(level.registryAccess())));
            }
            if (machine != null) {
                out.put("log", machine.getCore().script().log().toString());
                out.put("machine", machine.getCore().script().isRunning() + " " + machine.isMainframeMaster);
                CompressBench bench = CompressBench.of(machine);
                if (bench != null) out.put("compress", bench.isShown() + " " + bench.running() + " " + bench.speed() + " " + bench.message());
            }
            if (mob != null) {
                out.put("mob", mob.saveWithoutId(new CompoundTag()).toString());
                out.put("mob state", mob.programName + " " + mob.script().state() + " " + mob.script().log() + " " + mob.grid.isLocked() + " " + mob.getAppearance());
            }
            out.put("files", files().toString());
            out.put("menu", player.player.containerMenu.getClass().getSimpleName() + " " + player.player.containerMenu.containerId);
            return out;
        }

        Map<String, String> files() {
            Path root = WorkspaceManager.getBaseDir().resolve(ws);
            Map<String, String> out = new TreeMap<>();
            if (ws.isEmpty() || !Files.isDirectory(root)) return out;
            try (Stream<Path> s = Files.walk(root)) {
                for (Path p : s.filter(x -> !x.equals(root)).toList()) {
                    out.put(root.relativize(p).toString().replace('\\', '/'), Files.isDirectory(p) ? "" : Files.readString(p));
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return out;
        }

        void clear() {
            CompressBench bench = machine == null ? null : CompressBench.of(machine);
            if (bench != null && bench.running()) bench.stop(null);
            player.leave();
            other.leave();
            if (mob != null) mob.discard();
            for (BlockPos p : BlockPos.betweenClosed(pos.offset(-3, 0, -3), pos.offset(3, 3, 3))) level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, new AABB(pos).inflate(8)).forEach(net.minecraft.world.entity.Entity::discard);
        }
    }

    // ==========================================
    // 対象を置く
    // ==========================================

    private static void machine(Scene s) {
        s.level.setBlockAndUpdate(s.pos, ModRegistries.SIMPLE_MACHINE.get().defaultBlockState());
        s.level.setBlockAndUpdate(s.pos.east(), ModRegistries.MACHINE_FRAME.get().defaultBlockState());
        s.machine = (SimpleMachineBlockEntity) s.level.getBlockEntity(s.pos);
        workspace(s);
        s.machine.getCore().setWorkspaceId(s.ws);
        s.machine.getCore().setProgramName("startup.cs");
        ProgramSync.save(s.ws, "startup.cs", MACHINE_PROGRAM, null);
    }

    private static void workspace(Scene s) {
        s.ws = GameTestArena.workspace(s.helper, "gt_op_");
        ProgramSync.save(s.ws, "a.cs", "// a", null);
    }

    /** 3×3×3 のメインフレーム。中心は、ものを入れられるようにデータベース。{@code block} は、データベースなら中心、そうでなければ上の面に置く。 */
    private static Consumer<Scene> mainframe(Block block) {
        return s -> {
            machine(s);
            BlockPos center = new BlockPos(1, 1, -1);
            Block database = ModRegistries.DATABASE_BLOCK.get();
            BlockPos at = block == database ? center : center.above();
            s.level.removeBlock(s.pos.east(), false);
            GameTestArena.assemble(s.helper, s.pos, new BlockPos(0, 0, -2), new BlockPos(2, 2, 0), block == null || block == database ? Map.of(center, database) : Map.of(center, database, at, block));
            s.part = block == null ? s.pos : s.pos.offset(at);
        };
    }

    private static BlockEntity part(Scene s) {
        return s.level.getBlockEntity(s.part);
    }

    private static void probe(Scene s) {
        s.level.setBlockAndUpdate(s.pos, ModRegistries.PROBE_BLOCK.get().defaultBlockState());
    }

    private static void printer(Scene s) {
        s.level.setBlockAndUpdate(s.pos, ModRegistries.BIO_PRINTER_BLOCK.get().defaultBlockState());
        s.printer = (BioPrinterBlockEntity) s.level.getBlockEntity(s.pos);
    }

    private static void mob(Scene s) {
        workspace(s);
        ProgramSync.save(s.ws, "mob.cs", MOB_PROGRAM, null);
        s.mob = ModRegistries.CUSTOM_BIO_MOB.get().create(s.level);
        s.mob.moveTo(Vec3.atBottomCenterOf(s.pos));
        s.mob.initializeMob(List.of(ModTraits.SHAPESHIFTER.getId()), List.of(), List.of(ModBehaviors.MECHANICAL.getId()), 9, BioMobGenerator.calculateStatus(Map.of(), List.of()));
        s.mob.workspaceId = s.ws;
        s.level.addFreshEntity(s.mob);
    }

    private static void runningMob(Scene s) {
        mob(s);
        s.mob.programName = "mob.cs";
        s.helper.assertTrue(s.mob.script().start("mob.cs"), "モブのプログラムが動く: " + s.mob.script().log());
    }

    /** 圧縮の枠に使う場所。広く読み込むので、試験ごとに 1 つを使い回す。プローブは、一緒に片付くように、マシンの近くに置く（{@link Scene#clear}）。 */
    private static final Map<GameTestHelper, BlockPos> FRAMES = new WeakHashMap<>();

    private static CompressBench bench(Scene s) {
        s.at(FRAMES.computeIfAbsent(s.helper, h -> CompressGameTests.frame(h).pos()));
        s.level.setBlockAndUpdate(s.pos, ModRegistries.SIMPLE_MACHINE.get().defaultBlockState().setValue(SimpleMachineBlock.FACING, Direction.SOUTH));
        s.machine = (SimpleMachineBlockEntity) s.level.getBlockEntity(s.pos);
        workspace(s);
        s.machine.getCore().setWorkspaceId(s.ws);
        return CompressBench.of(s.machine);
    }

    private static void frame(Scene s) {
        CompressGameTests.none(s.helper, bench(s).show(true), "枠を出す");
    }

    private static void ready(Scene s) {
        frame(s);
        CompressGameTests.port(s.level, CompressBench.of(s.machine).region().at(8, 0, 15), false);
    }

    private static void trial(Scene s) {
        ready(s);
        CompressGameTests.none(s.helper, CompressBench.of(s.machine).start(), "試運転");
    }

    /** 枠の面のプローブ。 */
    private static void port(Scene s) {
        frame(s);
        BlockPos p = CompressBench.of(s.machine).region().at(8, 0, 15);
        CompressGameTests.port(s.level, p, true).sample(FlowKey.of(Items.IRON_INGOT), 2);
        s.at(p);
    }

    /** 石炭 1 個からダイヤモンド 1 個を作り、3 個できている。 */
    private static void advanced(Scene s) {
        s.level.setBlockAndUpdate(s.pos, ModRegistries.ADVANCED_MACHINE.get().defaultBlockState());
        AdvancedMachineBlockEntity be = (AdvancedMachineBlockEntity) s.level.getBlockEntity(s.pos);
        be.engine().init(UUID.randomUUID(), new MachineProcess(List.of(new MachineProcess.Entry(FlowKey.of(Items.COAL), 1, EnumSet.of(Direction.NORTH))),
                List.of(new MachineProcess.Entry(FlowKey.of(Items.DIAMOND), 1, EnumSet.of(Direction.EAST))), 1, 100, true), "", Direction.SOUTH);
        CompoundTag tag = be.saveWithoutMetadata(s.level.registryAccess()).copy();
        tag.getCompound(ProcessEngine.TAG).putLongArray("Ready", new long[]{3});
        be.loadWithComponents(tag, s.level.registryAccess());
        s.machine = be;
        workspace(s);
        be.getCore().setWorkspaceId(s.ws);
        be.getCore().setProgramName("startup.cs");
        ProgramSync.save(s.ws, "startup.cs", MACHINE_PROGRAM, null);
    }

    // ==========================================
    // 見本
    // ==========================================

    private static CompoundTag tag(String... pairs) {
        CompoundTag out = new CompoundTag();
        for (int i = 0; i < pairs.length; i += 2) out.putString(pairs[i], pairs[i + 1]);
        return out;
    }

    private static AppMessageC2SPacket mobCommand(Scene s, String command, String arg, String to) {
        CompoundTag tag = tag("command", command, "arg", arg, "to", to);
        tag.putInt("entityId", s.mob.getId());
        return new AppMessageC2SPacket("global", "bio_mob_command", tag);
    }

    private static CompoundTag save(Scene s, String text) {
        CompoundTag tag = tag("programName", s.ws + "/a.cs", "requestId", "r", "baseRevision", ProgramFiles.revision("// a"));
        ProgramPackets.putText(tag, "code", text);
        return tag;
    }

    private static CompoundTag saveAll(Scene s) {
        CompoundTag tag = ProgramPackets.changes(s.ws, List.of(new WorkspaceFiles.Change("a.cs", "// b", ProgramFiles.revision("// a"))));
        tag.putString("requestId", "r");
        return tag;
    }

    /** 今選べて、選ぶと変わる特性。 */
    private static ResourceLocation trait() {
        for (TraitRegistry.Entry e : TraitRegistry.all()) {
            if (TraitRegistry.isUnlocked(e.id(), Map.of()) && TraitRegistry.getConsumedPoints(List.of(e.id())) <= TraitRegistry.getMaxPoints(Map.of(), List.of(e.id()))) return e.id();
        }
        throw new IllegalStateException("材料なしで選べる特性がない");
    }

    private static ResourceLocation behavior() {
        for (BehaviorSpec.Entry e : BehaviorSpec.all()) if (BehaviorSpec.toggled(List.of(), e.id(), Map.of()) != null) return e.id();
        throw new IllegalStateException("材料なしで選べる行動がない");
    }

    private static final Map<String, Sample> ALL = new TreeMap<>();

    private static void terminal(String action, String payload, Consumer<Scene> prepare) {
        ALL.put(Target.TERMINAL + "/" + action, new Sample(Target.TERMINAL, prepare, s -> new SimpleMachineActionC2SPacket(s.pos, action, "", payload)));
    }

    private static void probe(ProbeUpdateC2SPacket.Action action, String name) {
        ALL.put(Target.PROBE + "/" + action.name().toLowerCase(java.util.Locale.ROOT), new Sample(Target.PROBE, OperationSamples::probe,
                s -> new ProbeUpdateC2SPacket(s.pos, action, Direction.EAST, name)));
    }

    private static void bioPrinter(String action, Function<Scene, CustomPacketPayload> packet) {
        ALL.put(Target.BIO_PRINTER + "/" + action, new Sample(Target.BIO_PRINTER, OperationSamples::printer, packet));
    }

    private static void mob(String command, String arg, String to, Consumer<Scene> prepare) {
        ALL.put(Target.MOB + "/" + command, new Sample(Target.MOB, prepare, s -> mobCommand(s, command, arg, to)));
    }

    private static void workspace(String action, Function<Scene, CompoundTag> tag) {
        ALL.put(Target.WORKSPACE + "/" + action, new Sample(Target.WORKSPACE, OperationSamples::machine, s -> new AppMessageC2SPacket("global", action, tag.apply(s))));
    }

    private static void compress(Target target, String action, String value, Consumer<Scene> prepare) {
        ALL.put(target + "/" + action, new Sample(target, prepare, s -> new CompressActionC2SPacket(s.player.player.containerMenu.containerId, target, action, value)));
    }

    private static void overview(Block block, String action, String payload, Consumer<Scene> more) {
        Consumer<Scene> prepare = mainframe(block == ModRegistries.SIMPLE_MACHINE.get() ? null : block);
        ALL.put(Target.OVERVIEW + "/" + BuiltInRegistries.BLOCK.getKey(block) + "/" + action, new Sample(Target.OVERVIEW, more == null ? prepare : prepare.andThen(more),
                s -> new MainframeOverviewActionC2SPacket(s.part, action, payload)));
    }

    static Map<String, Sample> all() {
        if (!ALL.isEmpty()) return ALL;

        Consumer<Scene> logged = s -> {
            machine(s);
            s.machine.getCore().script().system("before");
        };
        terminal("execute", "1 + 41", OperationSamples::machine);
        terminal("clear", "", logged);
        terminal("wipe", "", logged);
        terminal("help", "", OperationSamples::machine);
        terminal("assemble", "", OperationSamples::machine);
        terminal("tidy", "", OperationSamples::machine);
        terminal("edit", "", OperationSamples::machine);
        terminal("private", "on", OperationSamples::machine);
        terminal("terminal", "", mainframe(null));
        terminal("unknown_cmd", "/x", OperationSamples::machine);
        terminal("export", "", OperationSamples::machine);

        probe(ProbeUpdateC2SPacket.Action.TOGGLE_VISIBLE, "");
        probe(ProbeUpdateC2SPacket.Action.TOGGLE_FACE, "");
        probe(ProbeUpdateC2SPacket.Action.SET_NAME, "tag");

        bioPrinter("toggle_trait", s -> new BioPrinterSelectC2SPacket(s.player.player.containerMenu.containerId, true, trait()));
        bioPrinter("toggle_behavior", s -> new BioPrinterSelectC2SPacket(s.player.player.containerMenu.containerId, false, behavior()));
        bioPrinter("select_ai", s -> new BioPrinterAiC2SPacket(s.player.player.containerMenu.containerId, AiDefinitions.all().keySet().iterator().next()));

        mob("request_bio_info", "", "", OperationSamples::mob);
        mob("set_private", "true", "", OperationSamples::mob);
        mob("toggle_debug", "", "", OperationSamples::mob);
        mob("clear_error", "", "", ((Consumer<Scene>) OperationSamples::mob).andThen(s -> s.mob.getPersistentData().putString("LastError", "x")));
        mob("label", "set Named", "", OperationSamples::mob);
        mob("appearance", "zombie", "", OperationSamples::mob);
        mob("open_inventory", "", "", OperationSamples::mob);
        mob("release_grid", "", "", ((Consumer<Scene>) OperationSamples::mob).andThen(s -> s.mob.grid.lock()));
        mob("wipe_memory", "", "", OperationSamples::runningMob);
        mob("boot", "mob.cs", "", OperationSamples::mob);
        mob("reboot", "mob.cs", "", OperationSamples::mob);
        mob("stop", "", "", OperationSamples::runningMob);
        mob("sync_files", "", "", OperationSamples::mob);
        mob("touch", "new.cs", "", OperationSamples::mob);
        mob("rm", "a.cs", "", OperationSamples::mob);
        mob("rename", "a.cs", "b.cs", OperationSamples::mob);
        mob("create_grid_sample", "", "", OperationSamples::mob);

        workspace("editor_request_program", s -> tag("programName", s.ws + "/a.cs", "requestId", "r"));
        workspace("editor_request_sources", s -> tag("workspace", s.ws, "requestId", "r"));
        workspace("editor_request_files", s -> tag("workspace", s.ws, "requestId", "r"));
        workspace("sync_program", s -> save(s, "// b"));
        workspace("sync_programs", OperationSamples::saveAll);
        workspace("delete_program", s -> tag("programName", s.ws + "/a.cs", "requestId", "r"));

        Block machine = ModRegistries.SIMPLE_MACHINE.get(), database = ModRegistries.DATABASE_BLOCK.get(), screen = ModRegistries.SCREEN_BLOCK.get(), probe = ModRegistries.PROBE_BLOCK.get();
        overview(machine, "start_vm", "", null);
        overview(machine, "stop_vm", "", s -> s.machine.getCore().setRunning(true));
        overview(database, "set_priority", "5", null);
        overview(screen, "set_screen_mode", "x", null);
        overview(screen, "set_screen_filter", "x", null);
        overview(probe, "toggle_active", "", null);
        overview(probe, "toggle_mode", "", null);
        overview(probe, "toggle_target", "ITEM", null);
        overview(probe, "set_nbt_filter", "x", null);
        Consumer<Scene> recipe = s -> {
            new CrafterActionProvider().handleAction("set_crafter_recipe", "0:minecraft:oak_log", part(s), s.level, s.player.player);
            s.machine.mainframeStorage.insert(new ItemStack(Items.OAK_LOG, 4), false);
        };
        overview(Blocks.CRAFTER, "set_crafter_recipe", "0:minecraft:oak_log", null);
        overview(Blocks.CRAFTER, "toggle_autocraft", "", recipe);
        overview(Blocks.CRAFTER, "force_craft", "", recipe);
        overview(Blocks.CRAFTER, "clear_crafter_recipe", "", recipe);
        overview(Blocks.FURNACE, "set_furnace_target", "minecraft:raw_iron", null);
        overview(Blocks.FURNACE, "toggle_autosmelt", "",
                s -> new FurnaceActionProvider().handleAction("set_furnace_target", "minecraft:raw_iron", part(s), s.level, s.player.player));

        compress(Target.COMPRESS, "show", "", OperationSamples::bench);
        compress(Target.COMPRESS, "hide", "", OperationSamples::frame);
        compress(Target.COMPRESS, "start", "", OperationSamples::ready);
        compress(Target.COMPRESS, "slow", "", OperationSamples::trial);
        compress(Target.COMPRESS, "fast", "", ((Consumer<Scene>) OperationSamples::trial).andThen(s -> CompressBench.of(s.machine).setSpeed(1)));
        compress(Target.COMPRESS, "stop", "", OperationSamples::trial);
        // 測り終わる前なので、どちらも理由が画面に出るだけ。実際に圧縮して戻すのは CompressAdvancedGameTests
        compress(Target.COMPRESS, "compress", "", OperationSamples::frame);
        compress(Target.COMPRESS, "undo", "", OperationSamples::frame);
        compress(Target.PORT, "mode", "", OperationSamples::port);
        for (String action : List.of("add", "less", "remove")) compress(Target.PORT, action, "minecraft:iron_ingot", OperationSamples::port);

        compress(Target.ADVANCED, "on", "", ((Consumer<Scene>) OperationSamples::advanced).andThen(s -> ((AdvancedMachineBlockEntity) s.machine).engine().setOn(false)));
        compress(Target.ADVANCED, "stop", "", ((Consumer<Scene>) OperationSamples::advanced).andThen(s -> s.helper.assertTrue(s.machine.getCore().script().start(""), "プログラムが動く")));
        for (String action : List.of("off", "take")) compress(Target.ADVANCED, action, "", OperationSamples::advanced);
        for (String[] a : new String[][]{{"run", "3"}, {"redstone", "NEED"}, {"limit", "-1 5"}, {"face", "0 up"}, {"auto", "0"}, {"name", "Named"}, {"boot", "a.cs"}, {"start", "startup.cs"},
                {"edit", "a.cs"}, {"line", "1 + 2"}}) compress(Target.ADVANCED, a[0], a[1], OperationSamples::advanced);
        return ALL;
    }

    /** 見本の名前の、対象ごとの一覧（試験の失敗の文に使う）。 */
    static List<String> names(Target... targets) {
        return all().entrySet().stream().filter(e -> Arrays.asList(targets).contains(e.getValue().target())).map(Map.Entry::getKey).toList();
    }
}
