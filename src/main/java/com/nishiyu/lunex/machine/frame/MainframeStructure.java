package com.nishiyu.lunex.machine.frame;

import com.nishiyu.lunex.common.block.MainframeAdapterBlockEntity;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeComponentData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * メインフレームの構成。置いてある部品だけから決まる値（DESIGN_PLAN.md A §5.3 の「構造」）。
 *
 * <p>組み立てと、読み込みの後の確認が、同じ {@link #scan} で作る。保存した値と違えば、部品のほうが正しい（S-2）。
 *
 * @param parts      部品の位置（親機を含む。渡した順）
 * @param features   使える機能
 * @param capacities 資源の容量（{@code item}・{@code energy}）
 * @param positions  ブロックの ID → 位置（組み込んだ外のブロックは、元のブロックの ID）
 * @param extensions 要る拡張
 */
public record MainframeStructure(List<BlockPos> parts, Set<String> features, Map<String, Long> capacities,
                                 Map<String, List<BlockPos>> positions, Set<ResourceLocation> extensions) {

    /** 部品 1 つで増えるエネルギーの容量。 */
    private static final long ENERGY_PER_PART = 100L;

    /** 親機から届くか（組み立てられる大きさの中）。写したコンピューターの NBT には、遠い元の部品の位置が残る。 */
    public static boolean inReach(BlockPos master, BlockPos part) {
        return Math.abs(master.getX() - part.getX()) < MainframeScanner.MAX_SIZE
                && Math.abs(master.getY() - part.getY()) < MainframeScanner.MAX_SIZE
                && Math.abs(master.getZ() - part.getZ()) < MainframeScanner.MAX_SIZE;
    }

    /**
     * {@code candidates} のうち、今も {@code master} に組み込まれている部品から計算する。部品のチャンクが使えることを、呼ぶ側が先に確かめる。
     */
    public static MainframeStructure scan(Level level, BlockPos master, List<BlockPos> candidates) {
        List<BlockPos> parts = new ArrayList<>();
        Set<String> features = new TreeSet<>();
        Map<String, Long> capacities = new HashMap<>();
        Map<String, List<BlockPos>> positions = new HashMap<>();
        Set<ResourceLocation> extensions = new HashSet<>();
        for (BlockPos pos : candidates) {
            if (!inReach(master, pos)) continue;
            BlockEntity be = level.getBlockEntity(pos);
            if (!(be instanceof IMainframePart part) || !master.equals(part.getMasterPos())) continue;
            BlockState state = be instanceof MainframeAdapterBlockEntity adapter ? adapter.getOriginalState() : level.getBlockState(pos);
            if (state == null) continue;
            parts.add(pos);
            positions.computeIfAbsent(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), k -> new ArrayList<>()).add(pos);
            MainframeComponentData data = MainframeComponentRegistry.get(state.getBlock());
            if (data == null) continue;
            features.addAll(data.getFeatures());
            data.getResourceCapacities().forEach((key, amount) -> capacities.merge(key, amount, Long::sum));
            extensions.addAll(data.getExtensions().keySet());
        }
        capacities.merge("item", 0L, Long::sum);
        capacities.merge("energy", parts.size() * ENERGY_PER_PART, Long::sum);
        return new MainframeStructure(parts, features, capacities, positions, extensions);
    }
}
