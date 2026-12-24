package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.DatabaseBlockEntity;
import com.nishiyu.lunex.common.block.MainframeAdapterBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.MainframeOverviewActionC2SPacket;
import com.nishiyu.lunex.network.packet.c2s.MachineC2SPackets.SimpleMachineActionC2SPacket;
import com.nishiyu.lunex.script.machine.MachineHost;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * アイテムを失わない（S-4。DESIGN_PLAN.md A §10.5・B §5.15）。
 *
 * <p>どの試験も、場面にあるすべてのアイテム（倉庫・データベース・容器・組み込んだブロックの中・落ちているもの・それらのブロック自身）を、
 * 種類と追加の情報ごとに数え（{@link #census}）、操作の前と後で比べる。アイテムは、プログラム・プローブ・プレイヤーの操作で動かす。
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class ItemSafetyGameTests {

    private static final String TEMPLATE = "grid_floor";

    /** 親機（直方体の角）。西と南が外に面している。 */
    private static final BlockPos MASTER = new BlockPos(3, 2, 3);
    private static final BlockPos CHEST = MASTER.west();
    /** 組み込んでいないデータベース。 */
    private static final BlockPos OUTSIDE = MASTER.south();
    /** 直方体の角（親機からの位置）。 */
    private static final BlockPos MIN = new BlockPos(0, 0, -2);
    private static final BlockPos MAX = new BlockPos(2, 2, 0);
    private static final BlockPos CENTER = new BlockPos(1, 1, -1);
    private static final BlockPos TOP = CENTER.above();
    private static final BlockPos EAST_FACE = CENTER.east();

    // ==========================================
    // 準備
    // ==========================================

    /** 中心がデータベースの 3×3×3 を組み立て、西にチェストを置く。 */
    private static SimpleMachineBlockEntity mainframe(GameTestHelper helper, Map<BlockPos, Block> parts) {
        Map<BlockPos, Block> all = new LinkedHashMap<>(parts);
        all.putIfAbsent(CENTER, ModRegistries.DATABASE_BLOCK.get());
        SimpleMachineBlockEntity m = GameTestArena.assemble(helper, helper.absolutePos(MASTER), MIN, MAX, all);
        helper.setBlock(CHEST, Blocks.CHEST);
        m.getCore().setWorkspaceId(GameTestArena.workspace(helper, "gt_items_"));
        m.getCore().setProgramName("startup.cs");
        return m;
    }

    private static DatabaseBlockEntity outsideDatabase(GameTestHelper helper) {
        helper.setBlock(OUTSIDE, ModRegistries.DATABASE_BLOCK.get());
        return helper.getBlockEntity(OUTSIDE);
    }

    private static ChestBlockEntity chest(GameTestHelper helper, ItemStack... stacks) {
        ChestBlockEntity chest = helper.getBlockEntity(CHEST);
        for (int i = 0; i < stacks.length; i++) chest.setItem(i, stacks[i].copy());
        return chest;
    }

    /** {@code Main} の中身を動かし、終わったら続ける。プログラムの誤りは、その場で試験の失敗にする。 */
    private static void program(GameTestHelper helper, SimpleMachineBlockEntity m, String body, Runnable then) {
        String code = "public class Program : MachineScript {\n    public override void Main() {\n" + body.indent(8) + "        Console.WriteLine(\"done\");\n    }\n}\n";
        ProgramSync.save(m.getCore().getWorkspaceId(), "startup.cs", code, null);
        MachineHost h = m.getCore().script();
        h.clearLog();
        helper.assertTrue(h.start(""), "起動した: " + h.log());
        helper.runAfterDelay(3, () -> {
            helper.assertTrue(h.log().stream().anyMatch(l -> l.contains("done")), "プログラムが終わった: " + h.log());
            then.run();
        });
    }

    /** チェストの中身を、すべて倉庫へ入れる。 */
    private static final String PULL_ALL = "for (int i = 1; i <= 27; i++) Inventory.PullItem(\"self:west\", i, 64);\n";

    private static void overview(TestPlayer p, SimpleMachineBlockEntity m, BlockPos part, String action, String payload) {
        p.send(new MainframeOverviewActionC2SPacket(m.getBlockPos().offset(part), action, payload));
    }

    /** 親機の画面を開いた人。 */
    private static TestPlayer operator(GameTestHelper helper, SimpleMachineBlockEntity m) {
        TestPlayer p = TestPlayer.join(helper, Vec3.atBottomCenterOf(helper.absolutePos(MASTER.south(2))));
        p.use(m.getBlockPos());
        return p;
    }

    private static void recipe(TestPlayer p, SimpleMachineBlockEntity m, BlockPos crafter, String... slots) {
        for (int i = 0; i < slots.length; i++) if (!slots[i].isEmpty()) overview(p, m, crafter, "set_crafter_recipe", i + ":minecraft:" + slots[i]);
    }

    private static ItemStack named(ItemStack stack, String name) {
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return stack;
    }

    /** 名前・耐久・エンチャントの付いた剣。 */
    private static ItemStack treasure(ServerLevel level) {
        ItemStack sword = named(new ItemStack(Items.DIAMOND_SWORD), "Excalibur");
        sword.setDamageValue(123);
        sword.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS), 4);
        return sword;
    }

    // ==========================================
    // 数える
    // ==========================================

    private static final AABB AREA = new AABB(-1, 1, -1, 8, 9, 8);

    /** 場面にあるアイテムのすべて。種類と追加の情報 → 数。 */
    private static Map<String, Long> census(GameTestHelper helper) {
        Map<String, Long> out = new TreeMap<>();
        ServerLevel level = helper.getLevel();
        for (BlockPos p : BlockPos.betweenClosed(BlockPos.containing(AREA.minX, AREA.minY, AREA.minZ), BlockPos.containing(AREA.maxX, AREA.maxY, AREA.maxZ))) {
            BlockPos at = helper.absolutePos(p);
            BlockState state = level.getBlockState(at);
            BlockEntity be = level.getBlockEntity(at);
            if (be instanceof MainframeAdapterBlockEntity adapter) {
                state = adapter.getOriginalState();
                be = !state.hasBlockEntity() || adapter.getOriginalNbt() == null ? null
                        : ((net.minecraft.world.level.block.EntityBlock) state.getBlock()).newBlockEntity(at, state);
                if (be != null) be.loadWithComponents(adapter.getOriginalNbt(), level.registryAccess());
            }
            if (be == null) continue;
            add(level, out, new ItemStack(state.getBlock()), 1);
            contents(level, out, be);
        }
        for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class, area(helper))) add(level, out, e.getItem(), e.getItem().getCount());
        return out;
    }

    private static AABB area(GameTestHelper helper) {
        return AABB.encapsulatingFullBlocks(helper.absolutePos(BlockPos.containing(AREA.minX, AREA.minY, AREA.minZ)),
                helper.absolutePos(BlockPos.containing(AREA.maxX, AREA.maxY, AREA.maxZ)));
    }

    private static void contents(ServerLevel level, Map<String, Long> out, BlockEntity be) {
        if (be instanceof DatabaseBlockEntity db) {
            stored(db).forEach((stack, n) -> add(level, out, stack, n));
            unreadable(out, db.getUnreadableCount());
        } else if (be instanceof SimpleMachineBlockEntity m) {
            for (ItemStack s : m.mainframeStorage.getStacks()) add(level, out, s, s.getCount());
            unreadable(out, m.mainframeStorage.getUnreadableItems());
        } else if (be instanceof Container c) for (int i = 0; i < c.getContainerSize(); i++) add(level, out, c.getItem(i), c.getItem(i).getCount());
    }

    private static void unreadable(Map<String, Long> out, long count) {
        if (count > 0) out.merge("(unreadable)", count, Long::sum);
    }

    /** データベースの中身を持つアイテムは、中も数える。 */
    private static void add(ServerLevel level, Map<String, Long> out, ItemStack stack, long count) {
        if (stack.isEmpty() || count <= 0) return;
        ItemStack one = stack.copyWithCount(1);
        var data = one.get(DataComponents.BLOCK_ENTITY_DATA);
        if (one.is(ModRegistries.DATABASE_BLOCK_ITEM.get()) && data != null) {
            DatabaseBlockEntity db = new DatabaseBlockEntity(BlockPos.ZERO, ModRegistries.DATABASE_BLOCK.get().defaultBlockState());
            db.setLevel(level);
            data.loadInto(db, level.registryAccess());
            stored(db).forEach((s, n) -> add(level, out, s, n * count));
            unreadable(out, db.getUnreadableCount());
            one.remove(DataComponents.BLOCK_ENTITY_DATA);
        }
        String key = BuiltInRegistries.ITEM.getKey(one.getItem()).getPath() + (one.getComponentsPatch().isEmpty() ? "" : " " + ((net.minecraft.nbt.CompoundTag) one.save(level.registryAccess())).get("components"));
        out.merge(key, count, Long::sum);
    }

    private static Map<ItemStack, Long> stored(DatabaseBlockEntity db) {
        Map<ItemStack, Long> out = new java.util.IdentityHashMap<>();
        for (int i = 0; i < db.items().slots(); i++) if (db.items().count(i) > 0) out.put(db.items().get(i), db.items().count(i));
        return out;
    }

    private static void assertSame(GameTestHelper helper, Map<String, Long> before, String when) {
        Map<String, Long> now = census(helper);
        if (now.equals(before)) return;
        StringBuilder diff = new StringBuilder(when + " の後に、アイテムが変わった:");
        java.util.Set<String> keys = new java.util.TreeSet<>(before.keySet());
        keys.addAll(now.keySet());
        for (String k : keys) {
            long a = before.getOrDefault(k, 0L), b = now.getOrDefault(k, 0L);
            if (a != b) diff.append(' ').append(k).append(' ').append(a).append("→").append(b).append(';');
        }
        helper.fail(diff.toString());
    }

    private static long count(SimpleMachineBlockEntity m, net.minecraft.world.item.Item item) {
        return m.mainframeStorage.getStacks().stream().filter(s -> s.is(item)).mapToLong(ItemStack::getCount).sum();
    }

    /** 落ちているアイテム。 */
    private static List<ItemStack> dropped(GameTestHelper helper) {
        return helper.getLevel().getEntitiesOfClass(ItemEntity.class, area(helper)).stream().map(ItemEntity::getItem).toList();
    }

    // ==========================================
    // データベース（D-6・D-7）
    // ==========================================

    /** 名前・耐久・エンチャントの付いたものが、最後の 1 個まで同じ物で戻る。 */
    @GameTest(template = TEMPLATE)
    public static void theLastItemKeepsItsNameAndEnchantments(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of());
        outsideDatabase(helper);
        chest(helper, treasure(helper.getLevel()), named(new ItemStack(Items.STONE, 3), "Relic"));
        Map<String, Long> before = census(helper);
        program(helper, m, """
                Inventory.PullItem("self:west", 1, 1);
                Console.WriteLine($"push {Inventory.PushItem("self:south", 1, 1)}");
                Console.WriteLine($"pull {Inventory.PullItem("self:south", 1, 1)}");
                """, () -> {
            helper.assertTrue(m.getCore().script().log().stream().anyMatch(l -> l.contains("pull True")), "出し入れできた: " + m.getCore().script().log());
            assertSame(helper, before, "剣の出し入れ");
            helper.succeed();
        });
    }

    /** 入れた個数が違っても、同じアイテムは 1 つの項目になる。 */
    @GameTest(template = TEMPLATE)
    public static void theSameItemSharesOneEntry(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of());
        outsideDatabase(helper);
        chest(helper, named(new ItemStack(Items.STONE, 6), "Relic"));
        Map<String, Long> before = census(helper);
        program(helper, m, """
                Inventory.PullItem("self:west", 1, 6);
                Inventory.PushItem("self:south", 1, 1);
                Inventory.PushItem("self:south", 1, 2);
                Inventory.PushItem("self:south", 1, 3);
                Console.WriteLine($"kinds {Inventory.ListItems("self:south").Length} count {Inventory.GetItemCount("self:south", 1)}");
                """, () -> {
            helper.assertTrue(m.getCore().script().log().stream().anyMatch(l -> l.contains("kinds 1 count 6")), "1 項目に 6 個: " + m.getCore().script().log());
            assertSame(helper, before, "3 回に分けた搬入");
            helper.succeed();
        });
    }

    /** なくなった MOD のアイテムも、組み立て・解体・破壊・置き直しの後まで、数がそのまま残る。 */
    @GameTest(template = TEMPLATE)
    public static void unreadableItemsSurviveEveryMove(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        BlockPos center = MASTER.offset(CENTER);
        helper.setBlock(center, ModRegistries.DATABASE_BLOCK.get());
        ((DatabaseBlockEntity) helper.getBlockEntity(center)).loadWithComponents(snbt("{DatabaseStacks:[{Slot:0,Count:30L,Item:{id:\"gone_mod:gear\",count:1}},{Slot:1,Count:9L,Item:{id:\"minecraft:dirt\",count:1}}]}"), registries);
        SimpleMachineBlockEntity m = mainframe(helper, Map.of());
        DatabaseBlockEntity db = helper.getBlockEntity(center);
        helper.assertTrue(count(m, Items.DIRT) == 9 && db.getUnreadableCount() == 30, "読めるものだけが倉庫へ移る: " + census(helper));
        var sent = db.getUpdateTag(registries);
        helper.assertTrue(sent.getInt("ClientUnreadableCount") == 30 && sent.contains("MainframeMasterPos"), "画面に出す数が届く: " + sent);

        m.mainframeStorage.deserializeNBT(registries, snbt("{Items:[{id:\"gone_mod:gizmo\",count:5,Slot:2},{id:\"minecraft:dirt\",count:9,Slot:0}]}"));
        Map<String, Long> before = census(helper);
        helper.assertTrue(before.get("(unreadable)") == 35, "数えている: " + before);
        BlockPos at = helper.absolutePos(center);
        breaker(helper, new ItemStack(ModRegistries.WRENCH.get()), true).player.gameMode.destroyBlock(at);
        assertSame(helper, before, "読めないものの入ったデータベースの破壊");
        ItemEntity item = helper.getLevel().getEntitiesOfClass(ItemEntity.class, area(helper)).getFirst();
        TestPlayer p = breaker(helper, item.getItem().copy(), false);
        item.discard();
        p.use(helper.absolutePos(OUTSIDE.below()));
        helper.assertTrue(helper.getBlockState(OUTSIDE).is(ModRegistries.DATABASE_BLOCK.get()), "置けた");
        assertSame(helper, before, "置き直し");
        helper.succeed();
    }

    private static net.minecraft.nbt.CompoundTag snbt(String text) {
        try {
            return net.minecraft.nbt.TagParser.parseTag(text);
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 番号・中身・読めない項目が、本当のアンロードと読み込みの後も同じ。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 2000)
    public static void itemsSurviveARealChunkReload(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ChunkPos chunk = GameTestArena.farChunk(helper);
        BlockPos pos = new BlockPos(chunk.getMinBlockX() + 6, 0, chunk.getMinBlockZ() + 6), beside = pos.west(2);
        level.setChunkForced(chunk.x, chunk.z, true);
        SimpleMachineBlockEntity m = GameTestArena.assemble(helper, pos, MIN, MAX, Map.of(CENTER, ModRegistries.DATABASE_BLOCK.get()));
        for (ItemStack s : List.of(new ItemStack(Items.DIRT, 5), treasure(level), new ItemStack(Items.EGG, 3))) m.mainframeStorage.insert(s, false);
        level.setBlockAndUpdate(beside, ModRegistries.DATABASE_BLOCK.get().defaultBlockState());
        DatabaseBlockEntity db = (DatabaseBlockEntity) level.getBlockEntity(beside);
        db.loadWithComponents(snbt("{DatabaseStacks:[{Slot:0,Count:30L,Item:{id:\"gone_mod:gear\",count:1}}]}"), level.registryAccess());
        db.insertItem(new ItemStack(Items.DIRT, 64), false);
        db.insertItem(treasure(level), false);
        List<String> before = new java.util.ArrayList<>();
        helper.startSequence()
                .thenIdle(5)
                .thenExecute(() -> {
                    // 保存した後の変更も、印が付いて書かれる
                    GameTestArena.saveChunks(level);
                    m.mainframeStorage.extractItem(0, 64, false);
                    db.extractItem(0, 64, false);
                    before.add(m.mainframeStorage.getStacks() + " " + contentsOf(level, m) + " " + contentsOf(level, db));
                    level.setChunkForced(chunk.x, chunk.z, false);
                })
                .thenWaitUntil(() -> helper.assertTrue(m.isRemoved() && db.isRemoved(), "アンロードされた"))
                .thenExecute(() -> level.setChunkForced(chunk.x, chunk.z, true))
                .thenWaitUntil(() -> helper.assertTrue(level.getBlockEntity(pos) instanceof SimpleMachineBlockEntity next && next != m && next.isStructureReady(), "読み直した"))
                .thenExecute(() -> {
                    SimpleMachineBlockEntity next = (SimpleMachineBlockEntity) level.getBlockEntity(pos);
                    String now = next.mainframeStorage.getStacks() + " " + contentsOf(level, next) + " " + contentsOf(level, level.getBlockEntity(beside));
                    helper.assertTrue(now.equals(before.getFirst()), "同じ中身: " + before.getFirst() + " → " + now);
                    helper.assertTrue(next.mainframeStorage.getStackInSlot(0).isEmpty() && next.mainframeStorage.getStackInSlot(2).is(Items.EGG), "空いた番号も同じ: " + now);
                    level.setChunkForced(chunk.x, chunk.z, false);
                })
                .thenSucceed();
    }

    private static Map<String, Long> contentsOf(ServerLevel level, BlockEntity be) {
        Map<String, Long> out = new TreeMap<>();
        contents(level, out, be);
        return out;
    }

    // ==========================================
    // 倉庫と自動クラフト（D-8）
    // ==========================================

    /** プログラムの出し入れと自動クラフトを、乱数で並べる。原木 1 本は板 4 枚と数えて、種類ごとの合計が合う。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 600)
    public static void randomProgramsAndCraftsKeepEveryTotal(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of(TOP, Blocks.CRAFTER));
        outsideDatabase(helper);
        chest(helper, new ItemStack(Items.OAK_LOG, 64), named(new ItemStack(Items.OAK_LOG, 9), "Relic"), treasure(helper.getLevel()), new ItemStack(Items.ENDER_PEARL, 16),
                new ItemStack(Items.DIRT, 64), new ItemStack(Items.DIRT, 30), new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.EGG, 16));
        TestPlayer p = operator(helper, m);
        recipe(p, m, TOP, "oak_log");
        randomRound(helper, m, p, new java.util.Random(20261224), inPlanks(census(helper)), 0);
    }

    private static void randomRound(GameTestHelper helper, SimpleMachineBlockEntity m, TestPlayer p, java.util.Random random, Map<String, Long> before, int round) {
        if (round == 12) {
            helper.assertTrue(census(helper).getOrDefault("oak_planks", 0L) > 8, "クラフトもしている: " + census(helper));
            helper.succeed();
            return;
        }
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            int slot = 1 + random.nextInt(random.nextBoolean() ? 6 : 27), to = 1 + random.nextInt(27), n = 1 + random.nextInt(64);
            body.append(switch (random.nextInt(6)) {
                case 0, 1 -> "Inventory.PullItem(\"self:west\", " + slot + ", " + n + ");\n";
                case 2 -> "Inventory.PushItem(\"self:west\", " + slot + ", " + n + ");\n";
                case 3 -> "Inventory.PullItem(\"self:south\", " + slot + ", " + n + ");\n";
                case 4 -> "Inventory.PushItem(\"self:south\", " + slot + ", " + n + ");\n";
                default -> "Inventory.MoveItem(\"self:west\", " + slot + ", " + to + ", " + n + ");\n";
            });
        }
        program(helper, m, body.toString(), () -> {
            for (int i = random.nextInt(4); i > 0; i--) overview(p, m, TOP, "force_craft", "");
            Map<String, Long> now = inPlanks(census(helper));
            helper.assertTrue(now.equals(before), "合計が合う（" + round + " 回目）: " + before + " → " + now);
            randomRound(helper, m, p, random, before, round + 1);
        });
    }

    /** 原木を、名前によらず板 4 枚に直した数。 */
    private static Map<String, Long> inPlanks(Map<String, Long> census) {
        Map<String, Long> out = new TreeMap<>();
        census.forEach((k, n) -> out.merge(k.startsWith("oak_log") ? "oak_planks" : k, k.startsWith("oak_log") ? n * 4 : n, Long::sum));
        return out;
    }

    /** {@code /tidy} だけが番号を詰める。 */
    @GameTest(template = TEMPLATE)
    public static void slotsMoveOnlyWhenTidied(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of());
        chest(helper, new ItemStack(Items.DIRT, 10), new ItemStack(Items.EGG, 16), new ItemStack(Items.EGG, 7), new ItemStack(Items.DIAMOND, 5));
        Map<String, Long> before = census(helper);
        program(helper, m, PULL_ALL + """
                Inventory.PushItem("self:west", 1, 64);
                Inventory.PushItem("self:west", 2, 10);
                Console.WriteLine($"left {Machine.GetItemCount("self:west", 1)}");
                """, () -> {
            helper.assertTrue(m.mainframeStorage.getStacks().stream().map(ItemStack::getCount).toList().equals(List.of(0, 6, 7, 5)), "番号はそのまま: " + m.mainframeStorage.getStacks());
            TestPlayer p = operator(helper, m);
            p.send(new SimpleMachineActionC2SPacket(m.getBlockPos(), "terminal", "", ""));
            p.send(new SimpleMachineActionC2SPacket(m.getBlockPos(), "tidy", "", ""));
            helper.assertTrue(m.mainframeStorage.getStacks().stream().map(ItemStack::getCount).toList().equals(List.of(13, 5)), "詰めて、まとめる: " + m.mainframeStorage.getStacks());
            assertSame(helper, before, "整頓");
            helper.succeed();
        });
    }

    /** 全体画面の Shift クリックで、入る分だけが倉庫へ移る。 */
    @GameTest(template = TEMPLATE)
    public static void shiftClickMovesOnlyWhatFits(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of());
        fill(m, 10);
        TestPlayer p = operator(helper, m);
        p.player.getInventory().setItem(9, new ItemStack(Items.DIAMOND, 64));
        p.player.containerMenu.clicked(0, 0, net.minecraft.world.inventory.ClickType.QUICK_MOVE, p.player);
        long carried = p.player.getInventory().items.stream().filter(s -> s.is(Items.DIAMOND)).mapToLong(ItemStack::getCount).sum();
        helper.assertTrue(count(m, Items.DIAMOND) == 10 && carried == 54, "倉庫 " + count(m, Items.DIAMOND) + "・手持ち " + carried);
        helper.succeed();
    }

    /** 覚えたレシピを消しても、クラフターに入っていたものは消えない。 */
    @GameTest(template = TEMPLATE)
    public static void clearingTheRecipeKeepsTheCraftersItems(GameTestHelper helper) {
        helper.setBlock(MASTER.offset(TOP), Blocks.CRAFTER);
        ((Container) helper.getBlockEntity(MASTER.offset(TOP))).setItem(4, new ItemStack(Items.GOLD_INGOT, 9));
        SimpleMachineBlockEntity m = mainframe(helper, Map.of(TOP, Blocks.CRAFTER));
        Map<String, Long> before = census(helper);
        TestPlayer p = operator(helper, m);
        recipe(p, m, TOP, "oak_log");
        overview(p, m, TOP, "clear_crafter_recipe", "");
        assertSame(helper, before, "レシピの消去");
        helper.assertTrue(helper.getLevel().getBlockEntity(m.getBlockPos().offset(TOP)).getPersistentData().getCompound("CrafterRecipe").isEmpty(), "レシピは消えた");
        helper.succeed();
    }

    /** 板 3 と棒 2 のつるはしで、ダイヤが減らない。 */
    @GameTest(template = TEMPLATE)
    public static void craftingTakesOnlyItsIngredients(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of(TOP, Blocks.CRAFTER));
        chest(helper, new ItemStack(Items.OAK_PLANKS, 3), new ItemStack(Items.STICK, 2), new ItemStack(Items.DIAMOND, 5));
        program(helper, m, PULL_ALL, () -> {
            TestPlayer p = operator(helper, m);
            recipe(p, m, TOP, "oak_planks", "oak_planks", "oak_planks", "", "stick", "", "", "stick", "");
            overview(p, m, TOP, "force_craft", "");
            helper.assertTrue(count(m, Items.DIAMOND) == 5 && count(m, Items.WOODEN_PICKAXE) == 1 && count(m, Items.STICK) == 0 && count(m, Items.OAK_PLANKS) == 0,
                    "つるはし 1 本だけに変わった: " + census(helper));
            helper.succeed();
        });
    }

    /** 中身のあるシュルカーボックスを染めても、中身が残る。バケツも戻る。 */
    @GameTest(template = TEMPLATE)
    public static void craftingKeepsContentsAndReturnsBuckets(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of(TOP, Blocks.CRAFTER, EAST_FACE, Blocks.CRAFTER));
        ItemStack box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.NETHERITE_INGOT, 7))));
        ItemStack milk = new ItemStack(Items.MILK_BUCKET);
        chest(helper, box, new ItemStack(Items.RED_DYE), milk, milk, milk, new ItemStack(Items.SUGAR, 2), new ItemStack(Items.EGG), new ItemStack(Items.WHEAT, 3));
        program(helper, m, PULL_ALL, () -> {
            TestPlayer p = operator(helper, m);
            recipe(p, m, TOP, "shulker_box", "red_dye");
            overview(p, m, TOP, "force_craft", "");
            recipe(p, m, EAST_FACE, "milk_bucket", "milk_bucket", "milk_bucket", "sugar", "egg", "sugar", "wheat", "wheat", "wheat");
            overview(p, m, EAST_FACE, "force_craft", "");
            ItemStack red = m.mainframeStorage.getStacks().stream().filter(s -> s.is(Items.RED_SHULKER_BOX)).findFirst().orElse(ItemStack.EMPTY);
            helper.assertTrue(ItemContainerContents.fromItems(List.of(new ItemStack(Items.NETHERITE_INGOT, 7))).equals(red.get(DataComponents.CONTAINER)), "箱の中身が残る: " + census(helper));
            helper.assertTrue(count(m, Items.CAKE) == 1 && count(m, Items.BUCKET) == 3, "ケーキとバケツ 3 つ: " + census(helper));
            helper.succeed();
        });
    }

    /** 結果の置き場所がなければ、作らない。足元にも落とさない。 */
    @GameTest(template = TEMPLATE)
    public static void craftingWaitsForRoom(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of(TOP, Blocks.CRAFTER));
        chest(helper, new ItemStack(Items.OAK_LOG, 1));
        program(helper, m, PULL_ALL, () -> {
            fill(m, 0);
            Map<String, Long> before = census(helper);
            TestPlayer p = operator(helper, m);
            recipe(p, m, TOP, "oak_log");
            overview(p, m, TOP, "force_craft", "");
            assertSame(helper, before, "満杯でのクラフト");
            helper.succeed();
        });
    }

    /** 倉庫を、残り {@code room} 個まで丸石で埋める（多いので、ここだけ直接入れる）。 */
    private static void fill(SimpleMachineBlockEntity m, int room) {
        int left = m.mainframeStorage.getCapacity() - m.mainframeStorage.getTotalItems() - room;
        for (; left > 0; left -= 64) m.mainframeStorage.insert(new ItemStack(Items.COBBLESTONE, Math.min(64, left)), false);
    }

    /** 精錬の途中で対象を変えても、組み立てを解いても、始めた 1 個が残る。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void smeltingDoesNotSwallowItsInput(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of(TOP, Blocks.FURNACE, EAST_FACE, Blocks.FURNACE));
        chest(helper, new ItemStack(Items.RAW_IRON, 2), new ItemStack(Items.RAW_GOLD, 2));
        m.energyStorage.receiveEnergy(5000, false);
        Map<String, Long> before = census(helper);
        program(helper, m, PULL_ALL, () -> {
            TestPlayer p = operator(helper, m);
            overview(p, m, TOP, "set_furnace_target", "minecraft:raw_iron");
            overview(p, m, TOP, "toggle_autosmelt", "");
            overview(p, m, EAST_FACE, "set_furnace_target", "minecraft:raw_gold");
            overview(p, m, EAST_FACE, "toggle_autosmelt", "");
            helper.runAfterDelay(50, () -> {
                int cooking = helper.getLevel().getBlockEntity(m.getBlockPos().offset(TOP)).getPersistentData().getInt("CookTime");
                helper.assertTrue(cooking > 0, "精錬が始まっている");
                overview(p, m, TOP, "set_furnace_target", "minecraft:raw_copper");
                assertSame(helper, before, "対象の変更");
                m.disassembleMainframe();
                assertSame(helper, before, "精錬の途中の解体");
                helper.succeed();
            });
        });
    }

    /** 前の版で焼いている途中だった素材（もう取り出してある）が、倉庫に戻る。2 台が同じ 1 個を焼かない。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 600)
    public static void smeltingEndsWithOneResultPerInput(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of(TOP, Blocks.FURNACE, EAST_FACE, Blocks.FURNACE));
        m.energyStorage.receiveEnergy(100000, false);
        TestPlayer p = operator(helper, m);
        for (BlockPos f : List.of(TOP, EAST_FACE)) {
            overview(p, m, f, "set_furnace_target", "minecraft:raw_iron");
            overview(p, m, f, "toggle_autosmelt", "");
        }
        var old = helper.getLevel().getBlockEntity(m.getBlockPos().offset(TOP)).getPersistentData();
        old.remove("SmeltInputInStorage");
        old.putInt("CookTime", 101);
        helper.runAfterDelay(25, () -> {
            helper.assertTrue(count(m, Items.RAW_IRON) == 1, "前の版が取り出した 1 個が戻る: " + census(helper));
            helper.runAfterDelay(30, () -> {
                int first = old.getInt("CookTime"), second = helper.getLevel().getBlockEntity(m.getBlockPos().offset(EAST_FACE)).getPersistentData().getInt("CookTime");
                helper.assertTrue((first > 0) != (second > 0), "1 個を焼くのは 1 台だけ: " + first + " " + second);
            });
        });
        helper.runAfterDelay(300, () -> {
            helper.assertTrue(count(m, Items.IRON_INGOT) == 1 && count(m, Items.RAW_IRON) == 0, "1 個から 1 個: " + census(helper));
            helper.succeed();
        });
    }

    /** 残りが少ない倉庫へプローブが吸い込んでも、入った分だけチェストから減る。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public static void aProbeTakesOnlyWhatFits(GameTestHelper helper) {
        BlockPos probe = new BlockPos(0, 1, -1);
        SimpleMachineBlockEntity m = mainframe(helper, Map.of(probe, ModRegistries.PROBE_BLOCK.get()));
        fill(m, 10);
        BlockPos beside = MASTER.offset(probe).west();
        helper.setBlock(beside, Blocks.CHEST);
        ((ChestBlockEntity) helper.getBlockEntity(beside)).setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        Map<String, Long> before = census(helper);
        TestPlayer p = operator(helper, m);
        com.nishiyu.lunex.common.block.ProbeBlockEntity be = helper.getBlockEntity(MASTER.offset(probe));
        if (!be.isDetected) overview(p, m, probe, "toggle_active", "");
        overview(p, m, probe, "toggle_mode", "IN");
        helper.runAfterDelay(65, () -> {
            helper.assertTrue(((ChestBlockEntity) helper.getBlockEntity(beside)).getItem(0).getCount() < 64, "吸い込んだ");
            assertSame(helper, before, "プローブの搬入");
            helper.succeed();
        });
    }

    // ==========================================
    // 壊す・置く
    // ==========================================

    /** 中身の入ったデータベース。いろいろな壊し方で、中身が残る。 */
    private static void breakDatabase(GameTestHelper helper, boolean assembled, Consumer<BlockPos> destroy) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of());
        if (!assembled) outsideDatabase(helper);
        chest(helper, treasure(helper.getLevel()), new ItemStack(Items.DIRT, 40), named(new ItemStack(Items.STONE, 3), "Relic"));
        Map<String, Long> before = census(helper);
        String push = "for (int i = 1; i <= 3; i++) for (int j = 1; j <= 3; j++) Inventory.PushItem(\"self:south\", j, 64);\n";
        program(helper, m, assembled ? PULL_ALL : PULL_ALL + push, () -> {
            destroy.accept(helper.absolutePos(assembled ? MASTER.offset(CENTER) : OUTSIDE));
            assertSame(helper, before, "データベースの破壊");
            helper.succeed();
        });
    }

    private static TestPlayer breaker(GameTestHelper helper, ItemStack tool, boolean sneak) {
        TestPlayer p = TestPlayer.join(helper, Vec3.atBottomCenterOf(helper.absolutePos(MASTER.south(2))));
        p.player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        p.player.setShiftKeyDown(sneak);
        return p;
    }

    @GameTest(template = TEMPLATE)
    public static void minedDatabaseKeepsItsContents(GameTestHelper helper) {
        breakDatabase(helper, true, at -> breaker(helper, new ItemStack(Items.IRON_PICKAXE), false).player.gameMode.destroyBlock(at));
    }

    @GameTest(template = TEMPLATE)
    public static void aDatabaseWithContentsIsNotTakenApart(GameTestHelper helper) {
        breakDatabase(helper, false, at -> breaker(helper, new ItemStack(ModRegistries.WRENCH.get()), true).player.gameMode.destroyBlock(at));
    }

    @GameTest(template = TEMPLATE)
    public static void aWrenchedDatabaseKeepsTheMainframesItems(GameTestHelper helper) {
        breakDatabase(helper, true, at -> breaker(helper, new ItemStack(ModRegistries.WRENCH.get()), true).use(at));
    }

    @GameTest(template = TEMPLATE)
    public static void aDatabaseRemovedByTheWorldKeepsItsContents(GameTestHelper helper) {
        breakDatabase(helper, true, at -> helper.getLevel().destroyBlock(at, true));
    }

    /** クライアントが読めない大きさになるときは、アイテムをそのまま落とす。どの場合も、数は同じ。 */
    @GameTest(template = TEMPLATE)
    public static void aDatabaseTooBigForOneItemSpillsItsContents(GameTestHelper helper) {
        DatabaseBlockEntity db = outsideDatabase(helper);
        for (int i = 0; i < 100; i++) {
            ItemStack s = new ItemStack(Items.PAPER, 2);
            net.minecraft.nbt.CompoundTag data = new net.minecraft.nbt.CompoundTag();
            data.putString("text", i + "x".repeat(20000));
            s.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(data));
            helper.assertTrue(db.insertItem(s, false).isEmpty(), "入った");
        }
        helper.getLevel().destroyBlock(helper.absolutePos(OUTSIDE), true);
        List<ItemStack> items = dropped(helper);
        helper.assertTrue(items.stream().filter(s -> s.is(Items.PAPER)).mapToInt(ItemStack::getCount).sum() == 200, "紙が 200 枚: " + items.size());
        ItemStack block = items.stream().filter(s -> s.is(ModRegistries.DATABASE_BLOCK_ITEM.get())).findFirst().orElseThrow();
        helper.assertTrue(block.get(DataComponents.BLOCK_ENTITY_DATA).copyTag().sizeInBytes() < 2097152, "クライアントが読める大きさ");
        for (ItemEntity e : helper.getLevel().getEntitiesOfClass(ItemEntity.class, area(helper))) e.discard();
        helper.succeed();
    }

    /** 組み込んだクラフターとかまどを壊しても、中に入っていたものとブロックの数が変わらない。 */
    @GameTest(template = TEMPLATE)
    public static void brokenAdaptersKeepTheirContents(GameTestHelper helper) {
        for (BlockPos p : List.of(TOP, EAST_FACE)) helper.setBlock(MASTER.offset(p), p.equals(TOP) ? Blocks.CRAFTER : Blocks.FURNACE);
        ((Container) helper.getBlockEntity(MASTER.offset(TOP))).setItem(4, new ItemStack(Items.GOLD_INGOT, 9));
        ((Container) helper.getBlockEntity(MASTER.offset(EAST_FACE))).setItem(1, new ItemStack(Items.COAL, 12));
        SimpleMachineBlockEntity m = mainframe(helper, Map.of(TOP, Blocks.CRAFTER, EAST_FACE, Blocks.FURNACE));
        Map<String, Long> before = census(helper);
        helper.assertTrue(before.getOrDefault("gold_ingot", 0L) == 9 && before.getOrDefault("coal", 0L) == 12, "中身を数えている: " + before);
        TestPlayer p = breaker(helper, new ItemStack(Items.IRON_PICKAXE), false);
        p.player.gameMode.destroyBlock(m.getBlockPos().offset(TOP));
        assertSame(helper, before, "クラフターの破壊");
        helper.assertTrue(helper.getBlockState(MASTER.offset(TOP)).isAir(), "壊した所は空く: " + helper.getBlockState(MASTER.offset(TOP)));
        helper.getLevel().destroyBlock(m.getBlockPos().offset(EAST_FACE), true);
        assertSame(helper, before, "かまどの破壊");
        helper.succeed();
    }

    /** 倉庫から置いたブロックが、中身と名前を保つ。 */
    @GameTest(template = TEMPLATE)
    public static void placedBlocksKeepTheirContents(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of());
        ItemStack box = named(new ItemStack(Items.SHULKER_BOX), "Vault");
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.NETHERITE_INGOT, 7))));
        chest(helper, box);
        m.energyStorage.receiveEnergy(5000, false);
        program(helper, m, PULL_ALL + "Console.WriteLine($\"place {Machine.Place(\"self:south\", 1)}\");\n", () -> {
            helper.assertTrue(helper.getBlockState(OUTSIDE).is(Blocks.SHULKER_BOX), "置けた: " + m.getCore().script().log());
            Container placed = (Container) helper.getBlockEntity(OUTSIDE);
            helper.assertTrue(placed.getItem(0).is(Items.NETHERITE_INGOT) && placed.getItem(0).getCount() == 7, "中身: " + placed.getItem(0));
            helper.assertTrue(count(m, Items.SHULKER_BOX) == 0, "倉庫からは減る");
            helper.succeed();
        });
    }

    /** モブが置いたブロックも、中身を保つ。 */
    @GameTest(template = TEMPLATE)
    public static void blocksPlacedByAMobKeepTheirContents(GameTestHelper helper) {
        var mob = BioMobBehaviorGameTests.spawn(helper, MASTER, List.of(), List.of(), 9);
        ItemStack box = named(new ItemStack(Items.SHULKER_BOX), "Vault");
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.NETHERITE_INGOT, 7))));
        mob.inventory.setItem(3, box);
        mob.brain.blackboard().set("spot", helper.absolutePos(CHEST));
        mob.brain.setScriptTree(com.nishiyu.lunex.bio.entity.bt.BtActions.PLACE_BLOCK.with("key", "spot", "block", "minecraft:shulker_box"), false);
        helper.succeedWhen(() -> {
            helper.assertTrue(helper.getBlockState(CHEST).is(Blocks.SHULKER_BOX), "置いた");
            ItemStack inside = ((Container) helper.getBlockEntity(CHEST)).getItem(0);
            helper.assertTrue(inside.is(Items.NETHERITE_INGOT) && inside.getCount() == 7, "中身: " + inside);
            helper.assertTrue(mob.inventory.getItem(3).isEmpty(), "手持ちからは減る");
            mob.discard();
        });
    }

    /** バイオプリンターを壊すと、入れてあったディスクなどが落ちる。 */
    @GameTest(template = TEMPLATE)
    public static void aBrokenBioPrinterDropsItsItem(GameTestHelper helper) {
        helper.setBlock(CHEST, ModRegistries.BIO_PRINTER_BLOCK.get());
        ((com.nishiyu.lunex.common.block.BioPrinterBlockEntity) helper.getBlockEntity(CHEST)).itemHandler.setStackInSlot(0, named(new ItemStack(Items.PAPER, 3), "Relic"));
        breaker(helper, new ItemStack(Items.IRON_PICKAXE), false).player.gameMode.destroyBlock(helper.absolutePos(CHEST));
        helper.assertTrue(dropped(helper).stream().anyMatch(s -> ItemStack.matches(s, named(new ItemStack(Items.PAPER, 3), "Relic"))), "落ちている: " + dropped(helper));
        helper.succeed();
    }

    /** 満杯のメインフレームを解体しても、データベースに収まり、あふれて散らばらない。 */
    @GameTest(template = TEMPLATE)
    public static void aFullMainframeFitsBackIntoItsDatabase(GameTestHelper helper) {
        SimpleMachineBlockEntity m = mainframe(helper, Map.of());
        fill(m, 0);
        Map<String, Long> before = census(helper);
        m.disassembleMainframe();
        assertSame(helper, before, "解体");
        helper.assertTrue(dropped(helper).isEmpty(), "落ちていない: " + dropped(helper).size() + " 個のアイテム");
        helper.succeed();
    }
}
