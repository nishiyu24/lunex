package com.nishiyu.lunex.gametest.compress;

import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.IBlockCapabilityProvider;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * 公開されていない所に触る口。コードを書き換えないので、ほかの MOD の Mixin とぶつからない。
 * 配布する MOD に入れるときは、access transformer（公開の範囲だけを広げる、NeoForge の仕組み）にする。
 */
final class CmInternals {

    private static final MethodHandle TICKERS = field(Level.class, "blockEntityTickers"), FRESH = field(Level.class, "freshBlockEntities"),
            CHUNK_TICKERS = field(LevelChunk.class, "tickersInLevel"), TICK_BLOCK_ENTITIES = method(Level.class, "tickBlockEntities"),
            EVENTS = field(ServerLevel.class, "blockEvents"), RUN_EVENTS = method(ServerLevel.class, "runBlockEvents"),
            DUE = field(LevelTicks.class, "toRunThisTick"), RUN_DUE = method(LevelTicks.class, "runCollectedTicks", BiConsumer.class), CLEANUP = method(LevelTicks.class, "cleanupAfterTick"),
            PROVIDERS = field(BlockCapability.class, "providers");

    private CmInternals() {
    }

    private static MethodHandle field(Class<?> owner, String name) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return MethodHandles.lookup().unreflectGetter(f);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(owner.getSimpleName() + "." + name, e);
        }
    }

    private static MethodHandle method(Class<?> owner, String name, Class<?>... types) {
        try {
            Method m = owner.getDeclaredMethod(name, types);
            m.setAccessible(true);
            return MethodHandles.lookup().unreflect(m);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(owner.getSimpleName() + "." + name, e);
        }
    }

    /** 中で起きた例外は、包まずにそのまま投げる。 */
    @SuppressWarnings("unchecked")
    private static <T> T call(MethodHandle h, Object... args) {
        try {
            return (T) h.invokeWithArguments(args);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    static List<TickingBlockEntity> tickers(Level level) {
        return call(TICKERS, level);
    }

    /** チャンクの BE の、動かす口。口に場所を尋ねると、休んでいる機械は答えないことがある（Lithium）。 */
    static Map<BlockPos, TickingBlockEntity> tickers(LevelChunk chunk) {
        return call(CHUNK_TICKERS, chunk);
    }

    static ArrayList<BlockEntity> fresh(Level level) {
        return call(FRESH, level);
    }

    static void tickBlockEntities(Level level) {
        call(TICK_BLOCK_ENTITIES, level);
    }

    static ObjectLinkedOpenHashSet<BlockEventData> blockEvents(ServerLevel level) {
        return call(EVENTS, level);
    }

    static void runBlockEvents(ServerLevel level) {
        call(RUN_EVENTS, level);
    }

    /** 予約された tick のうち、選んだ物だけを動かす。「この tick に動く予定か」の問い合わせにも、正しく答えられる。 */
    static <T> void run(LevelTicks<T> ticks, List<ScheduledTick<T>> due, BiConsumer<BlockPos, T> action) {
        CmInternals.<Queue<ScheduledTick<T>>>call(DUE, ticks).addAll(due);
        try {
            call(RUN_DUE, ticks, action);
        } finally {
            call(CLEANUP, ticks);
        }
    }

    // ---- 入れ物の口

    private static final Set<Block> OFFERS = new HashSet<>();
    private static boolean walled;

    /** すべての MOD の「入れ物の口」の登録に、仕切りを足す。登録が終わった後に、1 度だけ。 */
    static void wallCapabilities() {
        if (walled) return;
        for (BlockCapability<?, ?> cap : BlockCapability.getAll()) wall(cap);
        walled = true;
    }

    private static <T, C> void wall(BlockCapability<T, C> cap) {
        Map<Block, List<IBlockCapabilityProvider<T, C>>> providers = call(PROVIDERS, cap);
        OFFERS.addAll(providers.keySet());
        providers.replaceAll((block, list) -> {
            List<IBlockCapabilityProvider<T, C>> inner = List.copyOf(list);
            return List.of((level, pos, state, be, context) -> {
                if (CmBubble.hidden(level, pos)) return null;
                for (IBlockCapabilityProvider<T, C> p : inner) {
                    T got = p.getCapability(level, pos, state, be, context);
                    if (got != null) return got;
                }
                return null;
            });
        });
    }

    static boolean walled() {
        return walled;
    }

    /** アイテム・液体・電力や、MOD の動力の口を持つ種類か。BE を持たない物（コンポスター、大釜）もある。 */
    static boolean offers(Block block) {
        return OFFERS.contains(block);
    }
}
