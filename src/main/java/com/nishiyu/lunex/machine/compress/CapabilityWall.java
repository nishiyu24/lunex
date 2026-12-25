package com.nishiyu.lunex.machine.compress;

import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.IBlockCapabilityProvider;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 入れ物の口（NeoForge の capability）を、試運転の仕切りに合わせる。登録された一覧は公開されておらず、access transformer も NeoForge のクラスには
 * 届かないので、ここだけ反射で読む。読めなければ、試運転だけを断る（{@link TrialBubble#intact}）。
 */
final class CapabilityWall {

    private static final Set<Block> OFFERS = new HashSet<>();
    private static boolean walled;

    private CapabilityWall() {
    }

    /** すべての MOD の「入れ物の口」の登録に、仕切りを足す。登録が終わった後に、1 度だけ。 */
    static void wallCapabilities() {
        if (walled) return;
        for (BlockCapability<?, ?> cap : BlockCapability.getAll()) wall(cap);
        walled = true;
    }

    private static <T, C> void wall(BlockCapability<T, C> cap) {
        Map<Block, List<IBlockCapabilityProvider<T, C>>> providers = providers(cap);
        OFFERS.addAll(providers.keySet());
        providers.replaceAll((block, list) -> {
            List<IBlockCapabilityProvider<T, C>> inner = List.copyOf(list);
            return List.of((level, pos, state, be, context) -> {
                if (TrialBubble.hidden(level, pos)) return null;
                for (IBlockCapabilityProvider<T, C> p : inner) {
                    T got = p.getCapability(level, pos, state, be, context);
                    if (got != null) return got;
                }
                return null;
            });
        });
    }

    @SuppressWarnings("unchecked")
    private static <T, C> Map<Block, List<IBlockCapabilityProvider<T, C>>> providers(BlockCapability<T, C> cap) {
        try {
            Field f = BlockCapability.class.getDeclaredField("providers");
            f.setAccessible(true);
            return (Map<Block, List<IBlockCapabilityProvider<T, C>>>) f.get(cap);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("BlockCapability.providers", e);
        }
    }

    static boolean walled() {
        return walled;
    }

    /** アイテム・液体・電力や、MOD の動力の口を持つ種類か。BE を持たない物（コンポスター、大釜）もある。 */
    static boolean offers(Block block) {
        return OFFERS.contains(block);
    }
}
