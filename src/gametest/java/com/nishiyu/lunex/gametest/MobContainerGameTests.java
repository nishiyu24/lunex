package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection;
import com.nishiyu.lunex.bio.entity.grid.GridView;
import com.nishiyu.lunex.bio.entity.grid.MobGridController.MobGridTemplates;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.mob.MobHost;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;

/**
 * 個別プログラムのモブが隣のブロックを調べ、容器とアイテムを出し入れする（PH-1。DESIGN_PLAN.md B §5.10）。
 * どの試験も、アイテムの総数が変わらないことを確かめる。
 * <p>
 * GameTest の処理は、モブの tick の後・スクリプトの tick の前に動く。動作が終わって結果がまだ届いていない時点を、ここで作れる。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class MobContainerGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos START = new BlockPos(3, 2, 3);

    private static CustomBioMobEntity spawn(GameTestHelper helper, BlockPos at) {
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), new Vec3(at.getX() + 0.5, at.getY(), at.getZ() + 0.5));
        mob.initializeMob(List.of(), List.of(), List.of(ModBehaviors.MECHANICAL.getId()), 0, BioMobGenerator.calculateStatus(Map.of(), List.of()));
        float yaw = GridDirection.toYaw(Direction.NORTH);
        mob.setYRot(yaw);
        mob.setYBodyRot(yaw);
        mob.setYHeadRot(yaw);
        mob.energy.setStored(10_000);
        return mob;
    }

    private static MobHost start(GameTestHelper helper, CustomBioMobEntity mob, String code) {
        mob.workspaceId = "lunex_gametest_box_" + mob.getUUID().toString().substring(0, 8);
        mob.programName = "test.cs";
        ProgramSync.save(helper.getLevel().getServer(), mob.workspaceId, "test.cs", code, null);
        MobHost host = mob.script();
        helper.assertTrue(host.start(""), "起動する: " + mob.getPersistentData().getString("LastError"));
        return host;
    }

    /** {@code Main} の中身だけを書いたプログラム。 */
    private static String main(String body) {
        return "public class Program : MobScript {\n    public override async Task Main(Mob mob) {\n" + body.indent(8) + "    }\n}\n";
    }

    private static void logged(GameTestHelper helper, CustomBioMobEntity mob, String... lines) {
        String err = mob.getPersistentData().getString("LastError");
        if (!err.isEmpty()) helper.fail("誤り: " + err);
        hasLines(helper, mob, lines);
    }

    private static void hasLines(GameTestHelper helper, CustomBioMobEntity mob, String... lines) {
        for (String line : lines) helper.assertTrue(mob.script().log().contains(line), "「" + line + "」がない: " + mob.script().log());
    }

    private static Container box(GameTestHelper helper, BlockPos pos) {
        return helper.getBlockEntity(pos);
    }

    /** モブ・容器・地面の {@code item} の総数。 */
    private static int total(GameTestHelper helper, CustomBioMobEntity mob, Container box, Item item) {
        int ground = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(START)).inflate(6)).stream()
                .filter(e -> e.getItem().is(item)).mapToInt(e -> e.getItem().getCount()).sum();
        return mob.inventory.countItem(item) + box.countItem(item) + ground;
    }

    /** 保存して除去し、読み込み直したモブ（チャンクのアンロードと読み込みに当たる）。 */
    private static CustomBioMobEntity reload(GameTestHelper helper, CustomBioMobEntity mob) {
        CompoundTag tag = mob.saveWithoutId(new CompoundTag());
        mob.discard();
        CustomBioMobEntity copy = ModRegistries.CUSTOM_BIO_MOB.get().create(helper.getLevel());
        helper.assertTrue(copy != null, "エンティティ生成");
        copy.load(tag);
        helper.assertTrue(helper.getLevel().addFreshEntity(copy), "ワールドへ追加");
        return copy;
    }

    // ==========================================
    // 隣のブロック
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void neighborsAreReadWithoutEnteringGridMode(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, START);
        helper.setBlock(START.north(), Blocks.STONE);
        helper.setBlock(START.north().above(), Blocks.IRON_ORE);
        helper.setBlock(START.north().above(2), Blocks.GOLD_ORE); // 身長（2）より上
        helper.setBlock(START.above(2), Blocks.CAVE_AIR);
        helper.setBlock(START.west(), Blocks.FARMLAND);
        helper.setBlock(START.west().above(), Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7));
        start(helper, mob, main("""
                Console.WriteLine($"front:{mob.GetBlockName(Direction.Front)},{mob.GetBlockName(Direction.North, 1)}");
                Console.WriteLine($"ore:{mob.IsBlock(Direction.Front, "#c:ores")},{mob.IsBlock(Direction.Front, "#c:ores", 1)}");
                Console.WriteLine($"id:{mob.IsBlock(Direction.Front, "stone")},{mob.IsBlock(Direction.Front, "minecraft:dirt")}");
                Console.WriteLine($"out:{mob.GetBlockName(Direction.Front, 2)},{mob.GetBlockName(Direction.Front, -1)},{mob.GetBlockName(Direction.Down, 1)}");
                Console.WriteLine($"up:{mob.GetBlockName(Direction.Up)} down:{mob.GetBlockName(Direction.Down)} right:{mob.GetBlockName(Direction.Right)}");
                Console.WriteLine($"age:{mob.GetBlockState(Direction.Left, "age", 1)},{mob.GetBlockState(Direction.Left, "facing", 1) ?? "none"}");
                Console.WriteLine($"box:{mob.GetContainerSize(Direction.Front)},{mob.GetContainerItem(Direction.Front, 1) == null}");
                Console.WriteLine($"state:{mob.IsGridLocked()},[{mob.GetLastGridError()}]");
                mob.IsBlock(Direction.Front, "minecraft:no_such_block");
                Console.WriteLine("not reached");
                """));
        helper.succeedWhen(() -> {
            String err = mob.getPersistentData().getString("LastError");
            helper.assertTrue(err.contains("no_such_block") && err.contains("11:"), "知らないブロックは位置付きの誤り: " + err);
            hasLines(helper, mob, "front:minecraft:stone,minecraft:iron_ore", "ore:False,True", "id:True,False",
                    "out:minecraft:air,minecraft:air,minecraft:air", "up:minecraft:air down:minecraft:stone right:minecraft:air",
                    "age:7,none", "box:0,True", "state:False,[]");
            helper.assertTrue(!mob.script().log().contains("not reached"), "誤りで止まる");
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void unloadedChunksCountAsNothingAndStayUnloaded(GameTestHelper helper) {
        CustomBioMobEntity mob = ModRegistries.CUSTOM_BIO_MOB.get().create(helper.getLevel());
        helper.assertTrue(mob != null, "エンティティ生成");
        BlockPos far = helper.absolutePos(START).offset(20_000, 0, 20_000);
        mob.setPos(Vec3.atBottomCenterOf(far));
        for (Direction d : Direction.values()) {
            helper.assertTrue(GridView.block(mob, d, 0).isAir(), "読み込んでいない所は空気: " + d);
            helper.assertTrue(GridView.container(mob, d) == null, "読み込んでいない所に容器はない: " + d);
        }
        helper.assertTrue(helper.getLevel().getChunkSource().getChunkNow(far.getX() >> 4, far.getZ() >> 4) == null, "チャンクを読み込まない");
        mob.discard();
        helper.succeed();
    }

    // ==========================================
    // 出し入れ
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void itemsMoveBetweenTheMobAndAChest(GameTestHelper helper) {
        BlockPos chest = START.south();
        helper.setBlock(chest, Blocks.CHEST);
        box(helper, chest).setItem(4, new ItemStack(Items.COAL, 40));
        CustomBioMobEntity mob = spawn(helper, START);
        mob.inventory.setItem(2, new ItemStack(Items.COAL, 50));
        start(helper, mob, main("""
                Console.WriteLine($"size:{mob.GetContainerSize(Direction.Back)} item:{mob.GetContainerItem(Direction.Back, 5)?.Count} none:{mob.GetContainerItem(Direction.Back, 28) == null}");
                Console.WriteLine($"put:{await mob.PushItem(Direction.Back, 3, 30)}");
                Console.WriteLine($"first:{mob.GetContainerItem(Direction.Back, 1)?.Count} merged:{mob.GetContainerItem(Direction.Back, 5)?.Count}");
                Console.WriteLine($"got:{await mob.PullItem(Direction.Back, 5, 10)} have:{mob.GetItemCount(3)}");
                Console.WriteLine($"nothing:{await mob.PushItem(Direction.Back, 3, 0)},[{mob.GetLastGridError()}]");
                Console.WriteLine($"empty:{await mob.PushItem(Direction.Back, 4, 1)},{mob.GetLastGridError()}");
                Console.WriteLine($"badslot:{await mob.PushItem(Direction.Back, 99, 1)},{mob.GetLastGridError()}");
                Console.WriteLine($"badbox:{await mob.PullItem(Direction.Back, 28, 1)},{mob.GetLastGridError()}");
                Console.WriteLine($"zero:{await mob.PullItem(Direction.Back, 0, 1)},{mob.GetLastGridError()}");
                Console.WriteLine($"front:{await mob.PushItem(Direction.Front, 3, 1)},{mob.GetLastGridError()}");
                Task<int> one = mob.PushItem(Direction.Back, 3, 1);
                Task<int> two = mob.PushItem(Direction.Back, 3, 1);
                Console.WriteLine($"twice:{await one},{await two}");
                Console.WriteLine($"energy:{mob.GetEnergy()} locked:{mob.IsGridLocked()}");
                """));
        helper.succeedWhen(() -> {
            logged(helper, mob, "size:27 item:40 none:True", "put:30", "first:6 merged:64", "got:10 have:30", "nothing:0,[]",
                    "empty:0,empty_slot", "badslot:0,invalid_slot", "badbox:0,invalid_slot", "zero:0,invalid_slot", "front:0,no_container",
                    "twice:1,0", "energy:10000 locked:True");
            helper.assertTrue(total(helper, mob, box(helper, chest), Items.COAL) == 90, "石炭の総数は変わらない");
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void fullContainersAndInventoriesMoveOnlyWhatFits(GameTestHelper helper) {
        BlockPos chest = START.south();
        helper.setBlock(chest, Blocks.CHEST);
        Container box = box(helper, chest);
        for (int i = 0; i < 27; i++) box.setItem(i, new ItemStack(Items.DIRT, 64));
        box.setItem(0, new ItemStack(Items.COAL, 60));
        CustomBioMobEntity mob = spawn(helper, START);
        for (int i = 0; i < 18; i++) mob.inventory.setItem(i, new ItemStack(Items.COAL, 64));
        start(helper, mob, main("""
                Console.WriteLine($"part:{await mob.PushItem(Direction.Back, 1, 64)}");
                Console.WriteLine($"full:{await mob.PushItem(Direction.Back, 1, 64)},{mob.GetLastGridError()}");
                Console.WriteLine($"back:{await mob.PullItem(Direction.Back, 1, 64)}");
                Console.WriteLine($"nospace:{await mob.PullItem(Direction.Back, 2, 64)},{mob.GetLastGridError()}");
                """));
        helper.succeedWhen(() -> {
            logged(helper, mob, "part:4", "full:0,container_full", "back:4", "nospace:0,inventory_full");
            helper.assertTrue(total(helper, mob, box, Items.COAL) == 60 + 18 * 64, "石炭の総数");
            helper.assertTrue(total(helper, mob, box, Items.DIRT) == 26 * 64, "土の総数");
            mob.discard();
        });
    }

    /** 触れている面の capability を使う（かまどの上は材料、横は燃料、下は完成品）。ラージチェストは 54 スロット。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void theTouchedSideDecidesTheSlots(GameTestHelper helper) {
        BlockPos below = START.below();
        helper.setBlock(below, Blocks.FURNACE);
        helper.setBlock(START.north(), Blocks.FURNACE);
        helper.setBlock(START.above(2), Blocks.FURNACE);
        box(helper, START.above(2)).setItem(2, new ItemStack(Items.IRON_INGOT, 3));
        BlockPos left = START.south();
        helper.setBlock(left, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH).setValue(ChestBlock.TYPE, ChestType.LEFT));
        helper.setBlock(left.relative(ChestBlock.getConnectedDirection(helper.getBlockState(left))),
                Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH).setValue(ChestBlock.TYPE, ChestType.RIGHT));
        CustomBioMobEntity mob = spawn(helper, START);
        mob.inventory.setItem(0, new ItemStack(Items.RAW_IRON, 2));
        mob.inventory.setItem(1, new ItemStack(Items.STICK, 2));
        start(helper, mob, main("""
                Console.WriteLine($"input:{await mob.PushItem(Direction.Down, 1, 1)}");
                Console.WriteLine($"fuel:{await mob.PushItem(Direction.Front, 2, 1)}");
                Console.WriteLine($"notfuel:{await mob.PushItem(Direction.Front, 1, 1)},{mob.GetLastGridError()}");
                Console.WriteLine($"output:{await mob.PullItem(Direction.Up, 1, 64)}");
                Console.WriteLine($"double:{mob.GetContainerSize(Direction.Back)}");
                """));
        helper.succeedWhen(() -> {
            logged(helper, mob, "input:1", "fuel:1", "notfuel:0,container_full", "output:3", "double:54");
            helper.assertTrue(box(helper, below).getItem(0).is(Items.RAW_IRON), "上の面から材料のスロットへ");
            helper.assertTrue(box(helper, START.north()).getItem(1).is(Items.STICK), "横の面から燃料のスロットへ");
            helper.assertTrue(mob.inventory.countItem(Items.IRON_INGOT) == 3, "下の面から完成品を取る");
            mob.discard();
        });
    }

    // ==========================================
    // 途中の除去・保存と復元
    // ==========================================

    private static final String LOOP = main("""
            Console.WriteLine("main");
            int moved = 0;
            while (moved < 60) {
                int n = await mob.PushItem(Direction.Back, 1, 1);
                if (n == 0 && mob.GetLastGridError() != "aborted") {
                    Console.WriteLine("failed:" + mob.GetLastGridError());
                }
                moved += n;
                Console.WriteLine($"moved:{moved} left:{mob.GetItemCount(1)}");
            }
            """);

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void removingOrStoppingBeforeTheTransferMovesNothing(GameTestHelper helper) {
        BlockPos chest = START.south();
        helper.setBlock(chest, Blocks.CHEST);
        CustomBioMobEntity mob = spawn(helper, START);
        mob.inventory.setItem(0, new ItemStack(Items.COAL, 10));
        var push = mob.grid.requestTransfer(true, 0, Direction.SOUTH, 10);
        helper.assertTrue(mob.grid.isBusy() && !push.isDone(), "次の tick まで動かさない");
        mob.script().stop();
        mob.resetForProgram();
        helper.assertTrue(push.isDone() && push.join() == 0 && mob.grid.getLastFailure().equals("aborted"), "止めると 0 で終わる");
        var removed = mob.grid.requestTransfer(true, 0, Direction.SOUTH, 10);
        CompoundTag tag = mob.saveWithoutId(new CompoundTag());
        mob.discard();
        helper.assertTrue(removed.isDone() && removed.join() == 0, "除去でも 0 で終わる");
        helper.assertTrue(box(helper, chest).isEmpty() && mob.inventory.countItem(Items.COAL) == 10, "何も動いていない");
        CustomBioMobEntity copy = ModRegistries.CUSTOM_BIO_MOB.get().create(helper.getLevel());
        helper.assertTrue(copy != null, "エンティティ生成");
        copy.load(tag);
        helper.assertTrue(copy.inventory.countItem(Items.COAL) == 10 && !copy.grid.isBusy(), "保存にも途中の動作は残らない");
        copy.discard();
        helper.succeed();
    }

    /** 毎 tick のように読み込み直しても、総数が変わらず、スクリプトが数えた数と実際に動いた数が同じ。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void reloadingNeverLosesItemsOrMiscounts(GameTestHelper helper) {
        BlockPos chest = START.south();
        helper.setBlock(chest, Blocks.CHEST);
        CustomBioMobEntity[] mob = {spawn(helper, START)};
        mob[0].inventory.setItem(0, new ItemStack(Items.COAL, 64));
        start(helper, mob[0], LOOP);
        int[] seen = new int[3]; // tick の数、読み込み直した数、結果が届く前に保存した数
        helper.onEachTick(() -> {
            if (mob[0].isRemoved() || !mob[0].script().isRunning()) return;
            helper.assertTrue(total(helper, mob[0], box(helper, chest), Items.COAL) == 64, "石炭の総数は変わらない");
            if (++seen[0] % 3 != 0) return;
            if (mob[0].script().instance().hasPendingIntake()) seen[2]++;
            mob[0] = reload(helper, mob[0]);
            seen[1]++;
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(mob[0].script().log().contains("moved:60 left:4"), "数えた数と残りが合う: " + mob[0].script().log());
            helper.assertTrue(box(helper, chest).countItem(Items.COAL) == 60, "数えた数だけ入っている");
            helper.assertTrue(!mob[0].script().log().contains("main"), "Main はやり直さない");
            helper.assertTrue(seen[1] > 5 && seen[2] > 5, "結果が届く前の保存を通る: " + seen[1] + "," + seen[2]);
            mob[0].discard();
        });
    }

    /** 途中の移動を保存すると、始める前の位置に戻り、失敗として返る（位置とスクリプトの数えた歩数がずれない）。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 400)
    public static void reloadingWhileMovingKeepsTheStepCount(GameTestHelper helper) {
        CustomBioMobEntity[] mob = {spawn(helper, new BlockPos(3, 2, 6))};
        start(helper, mob[0], main("""
                int steps = 0;
                while (steps < 5) {
                    if (await mob.Forward()) {
                        steps++;
                    } else if (mob.GetLastGridError() != "aborted") {
                        Console.WriteLine("failed:" + mob.GetLastGridError());
                    }
                }
                Console.WriteLine("steps:" + steps);
                """));
        int[] ticks = new int[2];
        helper.onEachTick(() -> {
            if (mob[0].isRemoved() || !mob[0].script().isRunning() || ++ticks[0] % 8 != 0) return;
            mob[0] = reload(helper, mob[0]);
            ticks[1]++;
        });
        helper.succeedWhen(() -> {
            logged(helper, mob[0], "steps:5");
            helper.assertTrue(ticks[1] >= 3, "途中で読み込み直している: " + ticks[1]);
            BlockPos at = mob[0].blockPosition().subtract(helper.absolutePos(BlockPos.ZERO));
            helper.assertTrue(at.equals(new BlockPos(3, 2, 1)), "数えた歩数だけ進んでいる: " + at);
            mob[0].discard();
        });
    }

    // ==========================================
    // 見本（ore_miner.cs）
    // ==========================================

    private static final BlockPos ENTRANCE = new BlockPos(3, 2, 5);
    private static final BlockPos STORE = ENTRANCE.south();
    private static final Map<Block, Item> ORES = Map.of(Blocks.COAL_ORE, Items.COAL, Blocks.IRON_ORE, Items.RAW_IRON,
            Blocks.GOLD_ORE, Items.RAW_GOLD, Blocks.DIAMOND_ORE, Items.DIAMOND, Blocks.EMERALD_ORE, Items.EMERALD);

    /** 石の壁の通路（x=3、z=1〜5）と鉱石、入口の後ろのチェスト。持ち物は 14 枠を土で埋め、途中で満杯になるようにする。 */
    private static CustomBioMobEntity mine(GameTestHelper helper, Block store) {
        for (int z = 0; z <= 5; z++) {
            for (int y = 2; y <= 3; y++) {
                helper.setBlock(new BlockPos(2, y, z), Blocks.STONE);
                helper.setBlock(new BlockPos(4, y, z), Blocks.STONE);
                if (z == 0) helper.setBlock(new BlockPos(3, y, z), Blocks.STONE);
            }
        }
        helper.setBlock(new BlockPos(2, 2, 4), Blocks.COAL_ORE);
        helper.setBlock(new BlockPos(4, 3, 4), Blocks.IRON_ORE);
        helper.setBlock(new BlockPos(3, 1, 3), Blocks.GOLD_ORE); // 足元の真下
        helper.setBlock(new BlockPos(3, 4, 2), Blocks.DIAMOND_ORE); // 頭上
        helper.setBlock(new BlockPos(2, 3, 1), Blocks.EMERALD_ORE);
        helper.setBlock(STORE, store);
        CustomBioMobEntity mob = spawn(helper, ENTRANCE);
        mob.inventory.setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
        mob.inventory.setItem(1, new ItemStack(Items.CHARCOAL, 8));
        mob.energy.setStored(0); // 燃料を入れて動き始める
        mob.setYRot(GridDirection.toYaw(Direction.EAST)); // 見本が、チェストが後ろに来るまで回る
        for (int i = 2; i < 16; i++) mob.inventory.setItem(i, new ItemStack(Items.DIRT, 64));
        start(helper, mob, MobGridTemplates.ORE_SAMPLE_PROGRAM);
        return mob;
    }

    private static void assertMined(GameTestHelper helper, CustomBioMobEntity mob) {
        String err = mob.getPersistentData().getString("LastError");
        helper.assertTrue(err.isEmpty(), "誤り: " + err);
        helper.assertTrue(mob.script().log().contains("finished: "), "最後まで動く: " + mob.script().log());
        Container box = box(helper, STORE);
        ORES.forEach((ore, drop) -> helper.assertTrue(box.countItem(drop) == 1, drop + " がチェストに 1 個: " + box.countItem(drop)));
        helper.assertTrue(box.countItem(Items.DIRT) == 14 * 64, "埋めておいた土もしまう: " + box.countItem(Items.DIRT));
        // 鉱石と同じ列の石。採掘の途中で読み込み直すと、鉱石だけを掘り終えて残ることがある
        long left = java.util.stream.Stream.of(new BlockPos(2, 3, 4), new BlockPos(4, 2, 4), new BlockPos(2, 2, 1))
                .filter(p -> helper.getBlockState(p).is(Blocks.STONE)).count();
        helper.assertTrue(box.countItem(Items.COBBLESTONE) + left == 3, "掘った石はすべてしまう: " + box.countItem(Items.COBBLESTONE) + "+" + left);
        helper.assertTrue(helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(START)).inflate(6)).isEmpty(), "地面に落とさない");
        for (int z : new int[]{0, 2, 3, 5}) {
            for (int x : new int[]{2, 4}) helper.assertBlockPresent(Blocks.STONE, new BlockPos(x, 2, z)); // 鉱石のない列は掘らない
        }
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 1200)
    public static void theOreMinerSampleStoresAndContinues(GameTestHelper helper) {
        CustomBioMobEntity mob = mine(helper, Blocks.CHEST);
        int[] returned = new int[1];
        helper.onEachTick(() -> {
            if (!mob.isRemoved() && mob.script().isRunning() && !box(helper, STORE).isEmpty()
                    && helper.getBlockState(new BlockPos(2, 3, 1)).is(Blocks.EMERALD_ORE)) returned[0]++;
        });
        helper.succeedWhen(() -> {
            assertMined(helper, mob);
            helper.assertTrue(returned[0] > 0, "掘り終える前に 1 度しまい、続きを掘っている");
            mob.discard();
        });
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 2400)
    public static void theOreMinerSampleSurvivesReloads(GameTestHelper helper) {
        CustomBioMobEntity[] mob = {mine(helper, Blocks.CHEST)};
        int[] ticks = new int[2];
        helper.onEachTick(() -> {
            if (mob[0].isRemoved() || !mob[0].script().isRunning() || ++ticks[0] % 23 != 0) return;
            mob[0] = reload(helper, mob[0]);
            ticks[1]++;
        });
        helper.succeedWhen(() -> {
            assertMined(helper, mob[0]);
            helper.assertTrue(ticks[1] >= 5, "途中で何度も読み込み直している: " + ticks[1]);
            mob[0].discard();
        });
    }

    /** しまう所が足りなければ（ホッパーは 5 枠）、落とさずに持ったまま止まる。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 1200)
    public static void theOreMinerSampleStopsWhenTheStoreIsFull(GameTestHelper helper) {
        CustomBioMobEntity mob = mine(helper, Blocks.HOPPER);
        helper.succeedWhen(() -> {
            helper.assertTrue(mob.script().log().contains("finished: container_full"), "理由を出して終わる: " + mob.script().log());
            helper.assertTrue(total(helper, mob, box(helper, STORE), Items.DIRT) == 14 * 64, "土の総数は変わらない");
            helper.assertTrue(box(helper, STORE).countItem(Items.DIRT) == 5 * 64, "入る分だけ入る");
            mob.discard();
        });
    }
}
