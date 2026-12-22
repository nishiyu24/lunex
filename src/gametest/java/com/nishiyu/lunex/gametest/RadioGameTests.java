package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.Radio;
import com.nishiyu.lunex.script.machine.MachineHost;
import com.nishiyu.lunex.script.mob.MobHost;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 無線（PH-4）を、本物のマシンとモブで確かめる。上限と合言葉の規則は単体試験（{@code RadioTest}）。
 * 合言葉は試験ごとに変える（並んで動くほかの試験に届かないように）。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class RadioGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos MACHINE = new BlockPos(1, 2, 5);
    private static final BlockPos MOB = new BlockPos(3, 2, 3);

    // ==========================================
    // 準備
    // ==========================================

    private static MachineHost machine(GameTestHelper helper, BlockPos pos, String code) {
        helper.setBlock(pos, ModRegistries.SIMPLE_MACHINE.get());
        SimpleMachineBlockEntity m = (SimpleMachineBlockEntity) helper.getBlockEntity(pos);
        String ws = "gt_radio_" + UUID.randomUUID().toString().substring(0, 8);
        m.getCore().setWorkspaceId(ws);
        m.getCore().setProgramName("startup.cs");
        ProgramSync.save(helper.getLevel().getServer(), ws, "startup.cs", code, null);
        MachineHost h = m.getCore().script();
        helper.assertTrue(h.start(""), "起動した: " + h.log());
        return h;
    }

    private static CustomBioMobEntity mob(GameTestHelper helper, String code) {
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), new Vec3(MOB.getX() + 0.5, MOB.getY(), MOB.getZ() + 0.5));
        mob.initializeMob(List.of(), List.of(), List.of(ModBehaviors.MECHANICAL.getId()), 0, BioMobGenerator.calculateStatus(Map.of(), List.of()));
        float yaw = GridDirection.toYaw(Direction.NORTH);
        mob.setYRot(yaw);
        mob.setYBodyRot(yaw);
        mob.setYHeadRot(yaw);
        mob.energy.setStored(10_000);
        mob.workspaceId = "lunex_gametest_mob_" + mob.getUUID().toString().substring(0, 8);
        mob.programName = "test.cs";
        ProgramSync.save(helper.getLevel().getServer(), mob.workspaceId, "test.cs", code, null);
        helper.assertTrue(mob.script().start(""), "起動する: " + mob.getPersistentData().getString("LastError"));
        return mob;
    }

    private static long count(List<String> log, String text) {
        return log.stream().filter(l -> l.contains(text)).count();
    }

    private record Fake(Object radioWorld, Vec3 radioPosition) implements Radio.Station {
        @Override
        public void radioDropped(String channel, int count) {
        }
    }

    // ==========================================
    // ガイドの例
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void aMinerReportsToAMachineAndObeysIt(GameTestHelper helper) {
        MachineHost h = machine(helper, MACHINE, """
                public class Program : MachineScript {
                    public override void Main() {
                        Radio.Listen("mine-1");
                        RadioReceived += (channel, data) => {
                            Console.WriteLine($"{channel}: {data}");
                        };
                    }
                }
                """);
        helper.setBlock(MOB.north(), Blocks.DIRT);
        CustomBioMobEntity mob = mob(helper, """
                public class Program : MobScript {
                    bool stopped = false;

                    public override async Task Main(Mob mob) {
                        Radio.Listen("mine-1");
                        RadioReceived += (channel, data) => {
                            if (data == "stop") {
                                stopped = true;
                            }
                        };
                        int steps = 0;
                        while (!stopped && steps < 16) {
                            await mob.Dig(1, 2, Direction.Front);
                            if (!await mob.Forward()) {
                                break;
                            }
                            steps++;
                            Radio.Send("mine-1", $"{steps} blocks, {mob.GetEnergy()} FE left");
                        }
                        Radio.Send("mine-1", stopped ? "stopped" : "ended: " + mob.GetLastGridError());
                    }
                }
                """);
        mob.inventory.setItem(0, new ItemStack(Items.IRON_SHOVEL));
        boolean[] told = {false};
        helper.succeedWhen(() -> {
            helper.assertTrue(count(h.log(), "mine-1: 1 blocks, ") == 1, "進み具合が端末に出る: " + h.log());
            if (!told[0]) {
                told[0] = true;
                helper.assertTrue(h.execute("Radio.Send(\"mine-1\", \"stop\")"), "端末から送る: " + h.log());
            }
            helper.assertTrue(count(h.log(), "mine-1: stopped") == 1, "マシンの指示で止まる: " + h.log());
            helper.assertTrue(count(h.log(), "mine-1: stop") == 1, "自分の送ったものは自分に届かない: " + h.log());
            mob.discard();
        });
    }

    // ==========================================
    // 時間・範囲
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void eachHopTakesExactlyOneTick(GameTestHelper helper) {
        String ch = "hop-" + UUID.randomUUID();
        CustomBioMobEntity mob = mob(helper, """
                public class Program : MobScript {
                    public override async Task Main(Mob mob) {
                        Radio.Listen("%s");
                        RadioReceived += (channel, data) => { Radio.Send(channel, data); };
                    }
                }
                """.formatted(ch));
        MachineHost h = machine(helper, MACHINE, """
                public class Program : MachineScript {
                    int now = 0;
                    public override void Main() {
                        Radio.Listen("%s");
                        Tick += () => {
                            now++;
                            if (now %% 10 == 5) Radio.Send("%s", now.ToString());
                        };
                        RadioReceived += (channel, data) => { Console.WriteLine($"trip {data} {now}"); };
                    }
                }
                """.formatted(ch, ch));
        helper.succeedWhen(() -> {
            List<String> trips = h.log().stream().filter(l -> l.startsWith("trip ")).toList();
            helper.assertTrue(trips.size() >= 3, "往復した: " + h.log());
            for (String t : trips) {
                String[] p = t.split(" ");
                int ticks = Integer.parseInt(p[2]) - Integer.parseInt(p[1]);
                if (ticks != 2) helper.fail("往復は 2 tick: " + t);
            }
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void rangeIsMeasuredFromTheMachineAndTheMob(GameTestHelper helper) {
        String ch = "range-" + UUID.randomUUID();
        String body = "Radio.Listen(\"" + ch + "\");\n        RadioReceived += (channel, data) => { Console.WriteLine(\"got \" + data); };\n";
        MachineHost h = machine(helper, MACHINE, "public class Program : MachineScript {\n    public override void Main() {\n        " + body + "    }\n}\n");
        CustomBioMobEntity mob = mob(helper, "public class Program : MobScript {\n    public override async Task Main(Mob mob) {\n        " + body + "    }\n}\n");
        MobHost mh = mob.script();
        Object level = helper.getLevel();
        Object nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        helper.runAfterDelay(5, () -> {
            Vec3 m = Vec3.atCenterOf(helper.absolutePos(MACHINE));
            Vec3 b = mob.position();
            Radio radio = Radio.server();
            radio.send(new Fake(level, m.add(0, 63.9, 0)), ch, "machine in");
            radio.send(new Fake(level, m.add(0, -64.1, 0)), ch, "machine out");
            radio.send(new Fake(level, b.add(0, -63.9, 0)), ch, "mob in");
            radio.send(new Fake(level, b.add(0, 64.1, 0)), ch, "mob out");
            radio.send(new Fake(nether, m), ch, "nether");
        });
        helper.runAfterDelay(10, () -> {
            helper.assertTrue(count(h.log(), "got machine in") == 1 && count(h.log(), "got machine out") == 0, "マシン: " + h.log());
            helper.assertTrue(count(mh.log(), "got mob in") == 1 && count(mh.log(), "got mob out") == 0, "モブ: " + mh.log());
            helper.assertTrue(count(h.log(), "nether") == 0 && count(mh.log(), "nether") == 0, "別のディメンション");
            mob.discard();
            helper.succeed();
        });
    }

    // ==========================================
    // 保存・上限
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void listeningSurvivesSavingAndLoading(GameTestHelper helper) {
        String ch = "save-" + UUID.randomUUID();
        String body = "Radio.Listen(\"" + ch + "\");\n        Console.WriteLine(\"started\");\n        RadioReceived += (channel, data) => { Console.WriteLine(\"got \" + data); };\n";
        MachineHost h = machine(helper, MACHINE, "public class Program : MachineScript {\n    public override void Main() {\n        " + body + "    }\n}\n");
        CustomBioMobEntity mob = mob(helper, "public class Program : MobScript {\n    public override async Task Main(Mob mob) {\n        " + body + "    }\n}\n");
        var registries = helper.getLevel().registryAccess();
        MachineHost[] second = {null};
        CustomBioMobEntity[] copy = {null};
        helper.runAfterDelay(5, () -> {
            CompoundTag saved = h.machine().saveWithFullMetadata(registries);
            CompoundTag savedMob = mob.saveWithoutId(new CompoundTag());
            helper.setBlock(MACHINE, Blocks.AIR);
            mob.discard();
            helper.setBlock(MACHINE, ModRegistries.SIMPLE_MACHINE.get());
            SimpleMachineBlockEntity fresh = (SimpleMachineBlockEntity) helper.getBlockEntity(MACHINE);
            fresh.loadWithComponents(saved, registries);
            second[0] = fresh.getCore().script();
            copy[0] = ModRegistries.CUSTOM_BIO_MOB.get().create(helper.getLevel());
            copy[0].load(savedMob);
            helper.getLevel().addFreshEntity(copy[0]);
        });
        helper.runAfterDelay(12, () -> {
            helper.assertTrue(second[0].isRunning() && copy[0].script().isRunning(), "続きから動く: " + second[0].log() + copy[0].script().log());
            Radio.server().send(new Fake(helper.getLevel(), copy[0].position()), ch, "after");
        });
        helper.runAfterDelay(16, () -> {
            helper.assertTrue(count(second[0].log(), "got after") == 1, "マシンは聞き続ける: " + second[0].log());
            helper.assertTrue(count(copy[0].script().log(), "got after") == 1, "モブも聞き続ける: " + copy[0].script().log());
            helper.assertTrue(count(second[0].log(), "started") == 0 && count(copy[0].script().log(), "started") == 0, "Main はやり直さない");
            copy[0].discard();
            helper.succeed();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void sendingTooMuchIsRefusedAndTooLongIsAnError(GameTestHelper helper) {
        String ch = "much-" + UUID.randomUUID();
        MachineHost to = machine(helper, MACHINE, """
                public class Program : MachineScript {
                    int n = 0;
                    public override void Main() {
                        Radio.Listen("%s");
                        RadioReceived += (channel, data) => {
                            n++;
                            Console.WriteLine($"received {n}");
                        };
                    }
                }
                """.formatted(ch));
        MachineHost from = machine(helper, new BlockPos(5, 2, 5), """
                public class Program : MachineScript {
                    public override void Main() {
                        sendLater();
                    }

                    async Task sendLater() {
                        await Wait(5);
                        int ok = 0;
                        for (int i = 0; i < 20; i++) {
                            if (Radio.Send("%s", "x")) ok++;
                        }
                        Console.WriteLine($"accepted {ok}");
                        await Wait(1);
                        Console.WriteLine($"later {Radio.Send("%s", "x")}");
                        tooLong();
                        noChannel();
                    }

                    async Task tooLong() {
                        string big = "0123456789abcdef";
                        while (big.Length <= 1024) big += big;
                        Radio.Send("%s", big);
                        Console.WriteLine("not reached");
                    }

                    async Task noChannel() {
                        Radio.Listen("");
                        Console.WriteLine("not reached");
                    }
                }
                """.formatted(ch, ch, ch));
        helper.succeedWhen(() -> {
            helper.assertTrue(from.log().contains("accepted 8") && from.log().contains("later True"), "1 tick に 8 件まで: " + from.log());
            helper.assertTrue(count(from.log(), "2048") == 1 && count(from.log(), "Radio.Listen") == 1, "長すぎる・空の合言葉は位置付きの誤り: " + from.log());
            helper.assertTrue(count(from.log(), "not reached") == 0, "誤りの後は進まない: " + from.log());
            helper.assertTrue(to.log().contains("received 9") && !to.log().contains("received 10"), "受け付けた数だけ届く: " + to.log());
        });
    }
}
