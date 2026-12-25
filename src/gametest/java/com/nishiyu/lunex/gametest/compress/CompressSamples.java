package com.nishiyu.lunex.gametest.compress;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.machine.compress.CompressBench;
import com.nishiyu.lunex.machine.compress.CompressRegion;
import com.nishiyu.lunex.machine.compress.FlowKey;
import com.nishiyu.lunex.machine.compress.ProbePort;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.List;

/** すぐ試せる見本。Create のクラスは使わず、ID と右クリックだけで建てる（圧縮の側も、Create を知らない）。 */
public final class CompressSamples {

    public static final List<String> NAMES = List.of("furnace", "hoppers", "power", "create");

    private final ServerLevel level;
    private final CompressRegion region;

    private CompressSamples(ServerLevel level, CompressRegion region) {
        this.level = level;
        this.region = region;
    }

    /** @return 断る理由。空なら建てた */
    public static List<String> build(String name, CompressBench frame) {
        if (!frame.isShown()) return List.of("先に「枠を出す」を押してください");
        if (frame.running()) return List.of("試運転の間は建てられません");
        ServerLevel level = (ServerLevel) frame.level();
        CompressRegion region = frame.region();
        for (int i = 0; i < CompressRegion.CELLS; i++) if (!level.getBlockState(region.at(i)).isAir()) return List.of("枠の中を空けてください");
        CompressSamples s = new CompressSamples(level, region);
        Runnable sample = switch (name) {
            case "furnace" -> s::furnaces;
            case "hoppers" -> s::hopperChain;
            case "power" -> s::powerAndWater;
            case "create" -> s::create;
            default -> null;
        };
        if (sample == null) return List.of("見本は " + NAMES + " です");
        if (name.equals("create") && !ModList.get().isLoaded("create")) return List.of("Create が入っていません");
        sample.run();
        return List.of();
    }

    /** ホッパーの列のかまどの数。 */
    public static final int CHAIN = 4;

    /** 見本の図面の高さは、床を 1 と数える。 */
    private BlockPos at(int x, int y, int z) {
        return region.at(x, y - 1, z);
    }

    private void put(int x, int y, int z, String state) {
        try {
            level.setBlock(at(x, y, z), BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK), state, false).blockState(), Block.UPDATE_ALL);
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException(state, e);
        }
    }

    private void base(String floor, String edge) {
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) put(x, 1, z, x == 0 || z == 0 || x == 15 || z == 15 ? edge : floor);
    }

    private void port(int x, int y, int z, boolean input) {
        put(x, y, z, "lunex:probe_block");
        portAt(x, y, z).setInput(input);
    }

    private ProbePort portAt(int x, int y, int z) {
        return ProbePort.of((ProbeBlockEntity) level.getBlockEntity(at(x, y, z)));
    }

    /** 入力の Probe に、見本を 1 個付ける。試運転では、同じ物がいくらでも出る。 */
    private void fill(int x, int y, int z, String item) {
        portAt(x, y, z).sample(FlowKey.of(BuiltInRegistries.ITEM.get(ResourceLocation.parse(item))), 1);
    }

    /** かまど 8 台。1 台ごとに、鉱石と石炭の Probe がある。理屈の上では、1,600 tick ごとに粗鉄 64 個と石炭 8 個から鉄 64 個。 */
    private void furnaces() {
        base("minecraft:polished_andesite", "minecraft:polished_deepslate");
        for (int x = 2; x <= 9; x++) {
            put(x, 2, 1, "minecraft:hopper[facing=east]");
            put(x, 3, 1, "minecraft:furnace[facing=south]");
            put(x, 4, 1, "minecraft:hopper[facing=down]");
            put(x, 5, 1, "minecraft:cut_copper_slab[type=bottom]");
            port(x, 3, 0, true);
            port(x, 4, 0, true);
            fill(x, 3, 0, "minecraft:coal");
            fill(x, 4, 0, "minecraft:raw_iron");
        }
        for (int x = 10; x <= 14; x++) put(x, 2, 1, "minecraft:hopper[facing=east]");
        port(15, 2, 1, false);
        for (int y = 2; y <= 5; y++) for (int x : new int[]{1, 10}) put(x, y, x == 1 ? 1 : 2, "minecraft:cut_copper");
        for (int x = 3; x <= 8; x += 5) for (int y = 5; y <= 9; y++) put(x, y, 1, "minecraft:bricks");
        // 飾り
        for (int x = 3; x <= 8; x++) put(x, 2, 6, "minecraft:chest[facing=north]");
        for (int y = 2; y <= 4; y++) for (int x = 3; x <= 8; x++) put(x, y, 7, "minecraft:bookshelf");
        for (int x : new int[]{1, 14}) for (int z : new int[]{4, 13}) for (int y = 2; y <= 8; y++) put(x, y, z, "minecraft:stripped_spruce_log[axis=y]");
        for (int x = 1; x <= 14; x++) for (int z = 4; z <= 13; z++) if (x % 13 == 1 || z == 4 || z == 13) put(x, 9, z, "minecraft:spruce_planks");
        put(7, 2, 10, "minecraft:lantern[hanging=false]");
    }

    /**
     * ホッパーの列で配るかまど {@link #CHAIN} 台。手前のかまどから順に半分ずつ取っていくので、奥まで届くのがとても遅い。
     * 立ち上がりの途中で決めても、得にならない（少なめに測れる）ことを確かめるのに使う。
     */
    private void hopperChain() {
        int last = CHAIN;
        base("minecraft:polished_andesite", "minecraft:polished_deepslate");
        for (int x = 1; x <= last; x++) {
            put(x, 2, 8, "minecraft:hopper[facing=east]");
            put(x, 3, 8, "minecraft:furnace[facing=north]");
            put(x, 4, 8, "minecraft:hopper[facing=down]");
            put(x, 5, 8, "minecraft:hopper[facing=" + (x == last ? "down" : "east") + "]");
            put(x, 3, 9, "minecraft:hopper[facing=north]");
            put(x, 4, 9, "minecraft:hopper[facing=" + (x == last ? "down" : "east") + "]");
        }
        for (int x = last + 1; x <= 14; x++) put(x, 2, 8, "minecraft:hopper[facing=east]");
        for (int y = 2; y <= 6; y++) for (int z : new int[]{7, 10}) for (int x : new int[]{0, 9}) put(x, y, z, "minecraft:cut_copper");
        for (int x = 0; x <= 9; x++) for (int z = 7; z <= 10; z++) put(x, 7, z, "minecraft:cut_copper_slab[type=bottom]");
        for (int y = 7; y <= 11; y++) put(4, y, 9, "minecraft:bricks");
        put(12, 2, 11, "minecraft:chest[facing=north]");
        put(13, 2, 11, "minecraft:barrel[facing=up]");
        port(0, 5, 8, true);
        port(0, 4, 9, true);
        port(15, 2, 8, false);
        fill(0, 5, 8, "minecraft:raw_iron");
        fill(0, 4, 9, "minecraft:coal");
    }

    /** 洗浄機 1 台。砂・水・電力を、別々の Probe から入れる。理屈の上では、50 tick ごとに砂 1 個・水 100 mB・2,000 FE から粘土玉 1 個。 */
    private void powerAndWater() {
        base("minecraft:smooth_stone", "minecraft:polished_deepslate");
        put(1, 3, 1, "lunex_gametest:cm_washer");
        put(1, 4, 1, "minecraft:hopper[facing=down]");
        for (int x = 1; x <= 14; x++) put(x, 2, 1, "minecraft:hopper[facing=east]");
        port(1, 4, 0, true); // 砂
        port(0, 3, 1, true); // 水
        port(1, 3, 0, true); // 何も入れなければ、電力
        port(15, 2, 1, false);
        fill(1, 4, 0, "minecraft:sand");
        portAt(0, 3, 1).sample(FlowKey.of(new FluidStack(Fluids.WATER, 1)), 1);
        // 飾り
        for (int x = 3; x <= 12; x++) put(x, 3, 1, x % 3 == 0 ? "minecraft:waxed_copper_block" : "minecraft:light_blue_stained_glass");
        for (int y = 2; y <= 5; y++) put(1, y, 3, "minecraft:lightning_rod[facing=up]");
        for (int z = 5; z <= 9; z++) for (int y = 2; y <= 4; y++) put(3, y, z, "minecraft:white_concrete");
        put(3, 5, 7, "minecraft:sea_lantern");
    }

    /** 水車で石臼とベルトを回し、小麦を粉にする。出力（小麦粉と種）は乱数で変わる。動力は枠の中だけで作る。 */
    private void create() {
        base("create:andesite_casing", "minecraft:spruce_planks");
        // 水車（軸は z）。西側を水が落ちる（東側だと、ベルトが逆に回る）。水は囲いの外へ出ない
        put(6, 4, 11, "minecraft:glass");
        for (int y = 5; y <= 7; y++) {
            put(5, y, 11, "minecraft:glass");
            put(6, y, 10, "minecraft:glass");
            put(6, y, 12, "minecraft:glass");
        }
        put(7, 7, 11, "minecraft:glass");
        put(7, 5, 11, "create:water_wheel[facing=north]");
        // 動力: 水車 → 歯車 → 傘歯車の箱 → 石臼、歯車の列 → ベルト
        put(7, 5, 10, "create:cogwheel[axis=z]");
        put(7, 5, 9, "create:gearbox[axis=x]");
        put(7, 4, 9, "create:shaft[axis=y]");
        put(7, 3, 9, "create:cogwheel[axis=y]");
        for (int y = 5; y >= 3; y--) put(6, y, 10, "create:cogwheel[axis=z]");
        put(6, 3, 9, "create:shaft[axis=z]");
        // ベルト（x 1 → 6）と石臼
        put(1, 3, 8, "create:shaft[axis=z]");
        put(6, 3, 8, "create:shaft[axis=z]");
        ItemStack connector = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("create:belt_connector")));
        use(connector, at(1, 3, 8));
        use(connector, at(6, 3, 8));
        put(7, 3, 8, "create:millstone");
        for (int x = 7; x <= 14; x++) put(x, 2, 8, "minecraft:hopper[facing=east]");
        port(0, 3, 8, true);
        port(15, 2, 8, false);
        put(12, 2, 11, "minecraft:chest[facing=north]");
        put(6, 7, 11, "minecraft:water");
        fill(0, 3, 8, "minecraft:wheat");
    }

    private void use(ItemStack stack, BlockPos p) {
        // Create のベルトは、プレイヤーがいないと張れない
        stack.useOn(new UseOnContext(level, FakePlayerFactory.getMinecraft(level), InteractionHand.MAIN_HAND, stack, new BlockHitResult(p.getCenter(), Direction.UP, p, false)));
    }
}
