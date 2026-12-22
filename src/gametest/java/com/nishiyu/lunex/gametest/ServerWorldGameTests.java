package com.nishiyu.lunex.gametest;

import com.mojang.authlib.GameProfile;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.common.Config;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.machine.MachineHost;
import com.nishiyu.lunex.script.mob.MobHost;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 時刻・天気・近くのプレイヤー・チャット（PH-3）。
 * <ul>
 *   <li>ガイドの「夜だけ明かりをつける」「近づいた人に扉を開ける」「呼びかけで扉を開ける」の例が、実際のブロックを動かす</li>
 *   <li>マシンと個別プログラムで同じ値になる。ネザーでは雨が降らない</li>
 *   <li>チャットは、設定で許したとき、近くの人の、記号で始まる発言だけが届く</li>
 * </ul>
 * 時刻・天気・設定はワールド全体に効くので、ほかの試験と別の組（batch）で 1 つずつ動かす。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class ServerWorldGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos POS = new BlockPos(3, 2, 3);
    private static final BlockPos PROBE = new BlockPos(3, 2, 1);

    // ==========================================
    // 準備
    // ==========================================

    /** プローブ（ネットワークのタグ {@code tag}）を持つメインフレームの代わりのマシン。まだ起動しない。 */
    private static SimpleMachineBlockEntity machine(GameTestHelper helper, String tag, String code) {
        helper.setBlock(POS, ModRegistries.SIMPLE_MACHINE.get());
        SimpleMachineBlockEntity m = (SimpleMachineBlockEntity) helper.getBlockEntity(POS);
        String ws = "gt_world_" + UUID.randomUUID().toString().substring(0, 8);
        m.getCore().setWorkspaceId(ws);
        m.getCore().setProgramName("startup.cs");
        ProgramSync.save(helper.getLevel().getServer(), ws, "startup.cs", code, null);
        m.isMainframeMaster = true;
        m.getCore().activeFeatures.add(MainframeConstants.FEATURE_PROBE);
        helper.setBlock(PROBE, ModRegistries.PROBE_BLOCK.get());
        ProbeBlockEntity probe = (ProbeBlockEntity) helper.getBlockEntity(PROBE);
        probe.setMasterPos(helper.absolutePos(POS));
        probe.setNetworkTag(tag);
        m.mainframeParts.add(helper.absolutePos(PROBE));
        return m;
    }

    private static MachineHost start(GameTestHelper helper, String tag, String code) {
        MachineHost h = machine(helper, tag, code).getCore().script();
        helper.assertTrue(h.start(""), "起動した: " + h.log());
        return h;
    }

    private static MobHost mobProgram(GameTestHelper helper, BlockPos at, String code) {
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), new Vec3(at.getX() + 0.5, at.getY(), at.getZ() + 0.5));
        mob.initializeMob(List.of(), List.of(), List.of(ModBehaviors.MECHANICAL.getId()), 0, BioMobGenerator.calculateStatus(Map.of(), List.of()));
        mob.workspaceId = "lunex_gametest_mob_" + mob.getUUID().toString().substring(0, 8);
        mob.programName = "test.cs";
        ProgramSync.save(helper.getLevel().getServer(), mob.workspaceId, "test.cs", code, null);
        helper.assertTrue(mob.script().start(""), "起動する: " + mob.getPersistentData().getString("LastError"));
        return mob.script();
    }

    /** 観戦中にもできるプレイヤー（{@code makeMockServerPlayerInLevel} は観戦中にならない）。 */
    private static ServerPlayer player(GameTestHelper helper, String name, Vec3 at) {
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), name), false);
        ServerLevel level = helper.getLevel();
        ServerPlayer p = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, p, cookie);
        p.setGameMode(GameType.CREATIVE);
        move(helper, p, at);
        return p;
    }

    private static void move(GameTestHelper helper, ServerPlayer p, Vec3 at) {
        Vec3 v = helper.absoluteVec(at);
        p.teleportTo(helper.getLevel(), v.x, v.y, v.z, 0, 0);
    }

    private static void leave(GameTestHelper helper, ServerPlayer... players) {
        for (ServerPlayer p : players) helper.getLevel().getServer().getPlayerList().remove(p);
    }

    /** マシンの中心から東へ {@code blocks} 離れた所。 */
    private static Vec3 east(double blocks) {
        return Vec3.atCenterOf(POS).add(blocks, 0, 0);
    }

    private static String last(List<String> log, String prefix) {
        String out = "";
        for (String l : log) if (l.startsWith(prefix)) out = l;
        return out;
    }

    private static long count(List<String> log, String prefix) {
        return log.stream().filter(l -> l.startsWith(prefix)).count();
    }

    // ==========================================
    // 時刻と天気
    // ==========================================

    @GameTest(template = TEMPLATE, batch = "lunex_ph3_night", timeoutTicks = 300)
    public static void theNightLightSampleFollowsTheTimeOfDay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long original = level.getDayTime();
        long day = original - Math.floorMod(original, 24000L) + 24000L * 3; // 何日目でも同じ
        BlockPos lamp = PROBE.west();
        helper.setBlock(lamp, Blocks.REDSTONE_LAMP);
        level.setDayTime(day + 1000);
        start(helper, "lamp", """
                public class Program : MachineScript {
                    public override void Main() {
                        watch();
                    }

                    async Task watch() {
                        while (true) {
                            int time = Server.GetDayTime();
                            bool night = time >= 13000 && time < 23000;
                            Redstone.SetRedstoneOutput("lamp", night ? 15 : 0);
                            await Wait(20);
                        }
                    }
                }
                """);
        helper.startSequence()
                .thenExecuteAfter(30, () -> {
                    helper.assertBlockProperty(lamp, RedstoneLampBlock.LIT, false);
                    level.setDayTime(day + 14000);
                })
                .thenWaitUntil(() -> helper.assertBlockProperty(lamp, RedstoneLampBlock.LIT, true))
                .thenExecute(() -> level.setDayTime(day + 23500))
                .thenWaitUntil(() -> helper.assertBlockProperty(lamp, RedstoneLampBlock.LIT, false))
                .thenExecute(() -> level.setDayTime(original))
                .thenSucceed();
    }

    /** {@code Server.Wait}（PC-7a）は、マシンでもモブでも {@code Wait} と同じだけ待つ。0 は同じ誤り。 */
    @GameTest(template = TEMPLATE, batch = "lunex_pc7_wait", timeoutTicks = 200)
    public static void serverWaitTakesAsLongAsWait(GameTestHelper helper) {
        String members = """
                    int n;
                    async Task Count() { while (true) { await Wait(1); n++; } }
                    async Task Plain() { await Wait(12); Console.WriteLine($"plain {n}"); }
                    async Task Static() { await Server.Wait(12); Console.WriteLine($"static {n}"); await Server.Wait(0); Console.WriteLine("not reached"); }
                """;
        String body = "        Count();\n        Plain();\n        Static();\n";
        MachineHost machine = start(helper, "x", "public class Program : MachineScript {\n" + members + "    public override void Main() {\n" + body + "    }\n}\n");
        MobHost mob = mobProgram(helper, new BlockPos(5, 2, 5),
                "public class Program : MobScript {\n" + members + "    public override async Task Main(Mob mob) {\n" + body + "        await Wait(60);\n    }\n}\n");
        helper.succeedWhen(() -> {
            for (List<String> log : List.of(machine.log(), mob.log())) {
                String plain = last(log, "plain "), other = last(log, "static ");
                helper.assertTrue(!plain.isEmpty() && plain.substring(6).equals(other.substring(Math.min(7, other.length()))), "同じ長さ: " + log);
                int waited = Integer.parseInt(plain.substring(6));
                helper.assertTrue(waited == 11 || waited == 12, "12 tick: " + log);
                helper.assertTrue(log.stream().anyMatch(l -> l.contains("5:90 ") && l.contains("(Static)")), "0 の誤り: " + log);
                helper.assertFalse(log.contains("not reached"), "誤りの後は進まない: " + log);
            }
        });
    }

    private static final String REPORT = """
                        while (true) {
                            Console.WriteLine($"now {Server.GetDayTime()} {Server.IsRaining()} {Server.IsThundering()}");
                            await Wait(1);
                        }
            """;

    @GameTest(template = TEMPLATE, batch = "lunex_ph3_weather", timeoutTicks = 300)
    public static void machinesAndMobsSeeTheSameTimeAndWeather(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long original = level.getDayTime();
        level.setDayTime(24000L * 5 + 23999);
        level.setWeatherParameters(6000, 0, false, false);
        MachineHost machine = start(helper, "x", "public class Program : MachineScript {\n    public override void Main() {\n        report();\n    }\n\n    async Task report() {\n" + REPORT + "    }\n}\n");
        MobHost mob = mobProgram(helper, new BlockPos(5, 2, 5), "public class Program : MobScript {\n    public override async Task Main(Mob mob) {\n" + REPORT + "    }\n}\n");
        // 時刻は試験の前後で 1 tick ずれるので、天気と分けて比べる
        Consumer<String> both = weather -> {
            String a = last(machine.log(), "now ");
            String b = last(mob.log(), "now ");
            helper.assertTrue(!a.isEmpty() && a.equals(b), "マシンとモブで同じ: " + a + " / " + b);
            helper.assertTrue(a.endsWith(weather), "天気: " + a + " / " + weather);
            int time = Integer.parseInt(a.split(" ")[1]);
            int behind = Math.floorMod((int) Math.floorMod(level.getDayTime(), 24000L) - time, 24000);
            helper.assertTrue(time < 24000 && behind <= 2, "時刻: " + a + " / " + level.getDayTime());
        };
        ServerLevel nether = level.getServer().getLevel(Level.NETHER);
        helper.startSequence()
                .thenWaitUntil(() -> both.accept(" False False"))
                .thenExecute(() -> level.setWeatherParameters(0, 6000, true, false))
                .thenWaitUntil(() -> both.accept(" True False"))
                .thenExecute(() -> level.setWeatherParameters(0, 6000, true, true))
                .thenWaitUntil(() -> both.accept(" True True"))
                .thenExecute(() -> helper.assertFalse(nether.isRaining() || nether.isThundering(), "ネザーでは降らない"))
                .thenExecute(() -> {
                    level.setWeatherParameters(6000, 0, false, false);
                    level.setRainLevel(0);
                    level.setThunderLevel(0);
                    level.setDayTime(original);
                })
                .thenSucceed();
    }

    // ==========================================
    // 近くのプレイヤー
    // ==========================================

    @GameTest(template = TEMPLATE, batch = "lunex_ph3_door", timeoutTicks = 300)
    public static void theDoorSampleOpensForNearbyPlayers(GameTestHelper helper) {
        BlockPos door = PROBE.west();
        helper.setBlock(door, Blocks.IRON_DOOR);
        helper.setBlock(door.above(), Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        start(helper, "door", """
                public class Program : MachineScript {
                    public override void Main() {
                        watch();
                    }

                    async Task watch() {
                        while (true) {
                            bool someone = Server.GetNearbyPlayers(4).Length > 0;
                            Redstone.SetRedstoneOutput("door", someone ? 15 : 0);
                            await Wait(5);
                        }
                    }
                }
                """);
        ServerPlayer p = player(helper, "gt_door", east(10));
        helper.startSequence()
                .thenExecuteAfter(15, () -> {
                    helper.assertBlockProperty(door, DoorBlock.OPEN, false);
                    move(helper, p, east(3));
                })
                .thenWaitUntil(() -> helper.assertBlockProperty(door, DoorBlock.OPEN, true))
                .thenExecute(() -> move(helper, p, east(10)))
                .thenWaitUntil(() -> helper.assertBlockProperty(door, DoorBlock.OPEN, false))
                .thenExecute(() -> leave(helper, p))
                .thenSucceed();
    }

    @GameTest(template = TEMPLATE, batch = "lunex_ph3_players", timeoutTicks = 200)
    public static void nearbyPlayersAreSortedAndSkipSpectatorsAndOtherDimensions(GameTestHelper helper) {
        ServerPlayer near = player(helper, "gt_near", east(2));
        ServerPlayer edge = player(helper, "gt_edge", east(5));
        ServerPlayer out = player(helper, "gt_out", east(5.1));
        ServerPlayer watcher = player(helper, "gt_watcher", east(1));
        watcher.setGameMode(GameType.SPECTATOR);
        ServerPlayer dead = player(helper, "gt_dead", east(1));
        dead.setHealth(0);
        ServerPlayer nether = player(helper, "gt_nether", east(1));
        Vec3 same = helper.absoluteVec(east(1));
        nether.teleportTo(helper.getLevel().getServer().getLevel(Level.NETHER), same.x, same.y, same.z, 0, 0);
        MachineHost h = start(helper, "x", """
                public class Program : MachineScript {
                    public override void Main() {
                        Console.WriteLine("five " + string.Join(",", Server.GetNearbyPlayers(5)));
                        Console.WriteLine("zero " + Server.GetNearbyPlayers(0).Length);
                        Console.WriteLine("max " + (Server.GetNearbyPlayers(64).Length >= 3));
                        tooFar();
                        negative();
                    }

                    async Task tooFar() {
                        Server.GetNearbyPlayers(65);
                        Console.WriteLine("not reached");
                    }

                    async Task negative() {
                        Server.GetNearbyPlayers(-1);
                        Console.WriteLine("not reached");
                    }
                }
                """);
        MobHost mob = mobProgram(helper, new BlockPos(1, 2, 5), """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        Console.WriteLine("mob " + string.Join(",", Server.GetNearbyPlayers(5)));
                    }
                }
                """);
        helper.succeedWhen(() -> {
            helper.assertTrue(h.log().contains("five gt_near,gt_edge"), "近い順。端は含み、観戦中・死んだ人・ネザーの人は含まない: " + h.log());
            helper.assertTrue(h.log().contains("zero 0") && h.log().contains("max True"), h.log().toString());
            helper.assertTrue(h.log().stream().anyMatch(l -> l.contains("65")) && h.log().stream().anyMatch(l -> l.contains("-1")), "半径の誤り: " + h.log());
            helper.assertFalse(h.log().contains("not reached"), "誤りの後は進まない: " + h.log());
            helper.assertTrue(mob.log().contains("mob gt_near"), "モブからの距離: " + mob.log());
            leave(helper, near, edge, out, watcher, dead, nether);
        });
    }

    // ==========================================
    // チャット
    // ==========================================

    private static void say(ServerPlayer p, String text) {
        Component shown = CommonHooks.onServerChatSubmittedEvent(p, text, Component.literal(text));
        if (shown != null && !shown.getString().equals(text)) throw new IllegalStateException("発言を変えない: " + shown.getString());
    }

    private static final String CHAT_SAMPLE = """
                public class Program : MachineScript {
                    public override void Main() {
                        ChatReceived += (player, message) => {
                            Console.WriteLine($"{player}: {message}");
                            if (message == "open") {
                                Redstone.SetRedstoneOutput("door", 15);
                            } else if (message == "close") {
                                Redstone.SetRedstoneOutput("door", 0);
                            }
                        };
                    }
                }
                """;

    @GameTest(template = TEMPLATE, batch = "lunex_ph3_chat", timeoutTicks = 200)
    public static void onlyNearbyPrefixedMessagesReachMachines(GameTestHelper helper) {
        BlockPos door = PROBE.west();
        helper.setBlock(door, Blocks.IRON_DOOR);
        helper.setBlock(door.above(), Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        SimpleMachineBlockEntity m = machine(helper, "door", CHAT_SAMPLE);
        MachineHost h = m.getCore().script();
        helper.assertFalse(Config.ENABLE_CHAT_EVENT.get(), "既定は無効");
        helper.assertFalse(h.start(""), "許していなければ、使うプログラムは起動しない");
        helper.assertTrue(h.log().stream().anyMatch(l -> l.contains("ChatReceived")), "理由が端末に出る: " + h.log());
        Config.ENABLE_CHAT_EVENT.set(true);
        ServerPlayer near = player(helper, "gt_near", east(15));
        ServerPlayer far = player(helper, "gt_far", east(17));
        ServerPlayer watcher = player(helper, "gt_watcher", east(1));
        watcher.setGameMode(GameType.SPECTATOR);
        Consumer<ServerChatEvent> filter = e -> {
            if (e.getRawText().contains("canceled")) e.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(ServerChatEvent.class, filter);
        helper.assertTrue(h.start(""), "許せば起動する: " + h.log());
        helper.startSequence()
                .thenExecuteAfter(3, () -> {
                    say(near, "hello everyone");
                    say(near, "open");
                    say(near, "!");
                    say(near, "!canceled");
                    say(far, "!open");
                    say(watcher, "!open");
                })
                .thenExecuteAfter(5, () -> {
                    helper.assertTrue(count(h.log(), "gt_") == 0, "どれも届かない: " + h.log());
                    helper.assertBlockProperty(door, DoorBlock.OPEN, false);
                    say(near, " !  open ");
                })
                .thenWaitUntil(() -> {
                    helper.assertTrue(h.log().contains("gt_near: open"), "記号と空白を除いて届く: " + h.log());
                    helper.assertBlockProperty(door, DoorBlock.OPEN, true);
                })
                .thenExecute(() -> {
                    Config.ENABLE_CHAT_EVENT.set(false); // 動いているプログラムにも、すぐ届かなくなる
                    say(near, "!close");
                })
                .thenExecuteAfter(5, () -> {
                    helper.assertTrue(h.isRunning() && count(h.log(), "gt_") == 1, "切った後は届かない: " + h.log());
                    helper.assertBlockProperty(door, DoorBlock.OPEN, true);
                    NeoForge.EVENT_BUS.unregister(filter);
                    leave(helper, near, far, watcher);
                })
                .thenSucceed();
    }
}
