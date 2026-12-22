package com.nishiyu.lunex.bio.entity.grid;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/**
 * mechanical の BioMob が、隣のブロックと容器を見る（PH-1。DESIGN_PLAN.md B §5.10）。読むだけで、モブもワールドも変えない。
 *
 * <ul>
 *   <li>見えるのは隣の 1 マスだけ。水平は身長分の縦 1 列（{@code height} は足元から 0・1・…）、上は頭上、下は足元の真下（{@code height} は 0 だけ）。
 *       {@link MobGridController#digTargets} が掘るセルと同じ</li>
 *   <li>範囲の外・読み込んでいないチャンク・ワールドの高さの外は「何もない」（空気・容器なし）。チャンクは読み込まない</li>
 * </ul>
 */
public final class GridView {

    /** 容器の中で見る・動かすスロットの上限（呼び出しごとの作業量を決めるため。ラージチェストは 54）。 */
    public static final int MAX_CONTAINER_SLOTS = 512;

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private GridView() {
    }

    /** 見るセル。範囲の外なら null。 */
    @Nullable
    static BlockPos cell(BlockPos feet, int cellHeight, Direction dir, int height) {
        if (height < 0) return null;
        if (dir.getAxis().isVertical()) {
            if (height > 0) return null;
            return dir == Direction.UP ? feet.above(cellHeight) : feet.below();
        }
        return height < cellHeight ? feet.relative(dir).above(height) : null;
    }

    /** {@code dir} の隣の、足元から {@code height} 段上のブロック。見えなければ空気。洞窟の空気なども {@code minecraft:air} にそろえる。 */
    public static BlockState block(CustomBioMobEntity mob, Direction dir, int height) {
        BlockPos pos = cell(mob.grid.feetCell(), GridMath.cellHeight(mob.getBbHeight()), dir, height);
        if (pos == null || !(mob.level() instanceof ServerLevel level) || level.isOutsideBuildHeight(pos)) return AIR;
        LevelChunk chunk = loaded(level, pos);
        if (chunk == null) return AIR;
        BlockState state = chunk.getBlockState(pos);
        return state.isAir() ? AIR : state;
    }

    public static String name(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    /**
     * ブロックの ID か、{@code #} で始まるタグに合うか（名前空間を省くと {@code minecraft}）。
     *
     * @throws IllegalArgumentException 書式が誤っているか、ブロックの ID が登録されていない（登録のないタグは、合わないだけ）
     */
    public static boolean matches(BlockState state, String block) {
        String text = block.trim();
        boolean tag = text.startsWith("#");
        ResourceLocation id = ResourceLocation.tryParse(tag ? text.substring(1) : text);
        if (id == null || id.getPath().isEmpty()) {
            throw new IllegalArgumentException("block は minecraft:stone のような ID か #c:ores のようなタグ（" + block + "）");
        }
        if (tag) return state.is(TagKey.create(Registries.BLOCK, id));
        Block wanted = BuiltInRegistries.BLOCK.getOptional(id)
                .orElseThrow(() -> new IllegalArgumentException("ブロック " + id + " がありません"));
        return state.is(wanted);
    }

    /** ブロック状態の値（{@code "age"} なら {@code "7"} など）。その名前の状態がなければ null。 */
    @Nullable
    public static String property(BlockState state, String name) {
        Property<?> p = state.getBlock().getStateDefinition().getProperty(name);
        return p == null ? null : valueName(state, p);
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> p) {
        return p.getName(state.getValue(p));
    }

    /**
     * {@code dir} の隣の容器（足元の高さ・頭上・足元の真下。設置するセルと同じ）。モブに触れている面から見た capability で、なければ null。
     * ラージチェストの片割れを調べるときにチャンクを読み込まないよう、隣のセルのチャンクもあることを確かめる。
     */
    @Nullable
    public static IItemHandler container(CustomBioMobEntity mob, Direction dir) {
        if (!(mob.level() instanceof ServerLevel level)) return null;
        BlockPos pos = mob.grid.placeTarget(dir);
        if (level.isOutsideBuildHeight(pos) || loaded(level, pos) == null) return null;
        for (Direction side : Direction.Plane.HORIZONTAL) if (loaded(level, pos.relative(side)) == null) return null;
        return level.getCapability(Capabilities.ItemHandler.BLOCK, pos, dir.getOpposite());
    }

    /** 見る・動かすスロットの数。 */
    public static int slots(IItemHandler handler) {
        return Math.min(handler.getSlots(), MAX_CONTAINER_SLOTS);
    }

    @Nullable
    private static LevelChunk loaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }
}
