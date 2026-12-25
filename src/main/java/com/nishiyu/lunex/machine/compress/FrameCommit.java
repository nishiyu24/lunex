package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.Lunex;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/**
 * 枠の中を入れ替えた結果（圧縮と、元に戻すこと）を、まとめて残す（C5）。
 *
 * <p>枠は 4 つのチャンクにまたがることがあり、チャンクは別々のときに保存される。何もしないと、途中で落ちたときに、圧縮マシンと元の構造の一部が両方残る。
 * そこで、枠の中がどうなるかを先にファイルに書き、その場で全部のチャンクを保存してから、ファイルを消す。ファイルを書いた時点で、結果は決まる。ファイルが
 * 残っていたら、途中で落ちたということなので、次に始めるときに、その通りに置き直す。すべて 1 tick の中で終わるので、ファイルは 1 つで足りる。
 */
public final class FrameCommit {

    private FrameCommit() {
    }

    static void register(IEventBus bus) {
        bus.addListener((ServerStartedEvent e) -> recover(e.getServer()));
    }

    private static Path file(MinecraftServer server) {
        return StructureSnapshot.folder(server).resolve("pending.nbt");
    }

    /**
     * 結果を決める。例外なら、何も決まっていない（枠の中を変えていれば、戻す）。
     *
     * @param after 入れ替えた後の、枠の中
     * @param used 使い切る、元の構造
     */
    static void decide(ServerLevel level, CompoundTag after, @Nullable UUID used) throws IOException {
        CompoundTag t = new CompoundTag();
        t.put("After", after);
        t.putLong("Time", level.getGameTime());
        if (used != null) t.putUUID("Used", used);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(t, bytes);
        Path file = file(level.getServer());
        StructureSnapshot.replace(file, bytes.toByteArray());
        if (used == null) return;
        try {
            StructureSnapshot.markUsed(level, used);
        } catch (IOException e) {
            Files.deleteIfExists(file);
            throw e;
        }
    }

    /** 枠の中を入れ替え終わった。チャンクを保存する。 */
    static void finish(ServerLevel level, CompressRegion region) {
        try {
            ChunkMap chunks = level.getChunkSource().chunkMap;
            for (ChunkPos c : region.chunks(0)) {
                LevelChunk chunk = level.getChunk(c.x, c.z);
                chunk.setUnsaved(true);
                if (!chunks.save(chunk)) throw new IOException("chunk " + c + " is not saved");
            }
            chunks.flushWorker();
            Files.deleteIfExists(file(level.getServer()));
        } catch (IOException | RuntimeException e) {
            // ファイルは残す。この後にチャンクが保存できないまま落ちても、置き直せる。保存できていれば、次に始めるときに捨てる
            Lunex.LOGGER.error("Compress: the chunks of the frame cannot be saved now", e);
        }
    }

    /** 途中で落ちていたら、決まった通りに置き直す。 */
    public static void recover(MinecraftServer server) {
        Path file = file(server);
        if (!Files.exists(file)) return;
        try {
            CompoundTag t = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()), after = t.getCompound("After");
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(after.getString("Dimension"))));
            // ワールドがその後に保存されていれば、消しそこねたファイル。置き直すと、その後に建てた物を消してしまう
            if (level == null || level.getGameTime() > t.getLong("Time")) {
                Files.delete(file);
                return;
            }
            CompressRegion region = CompressRegion.load(after);
            Lunex.LOGGER.warn("Compress: the game stopped while a frame was being saved; finishing it at {}", region.origin());
            for (ChunkPos c : region.chunks(1)) level.getChunk(c.x, c.z);
            TrialBubble.forget(level, region); // チャンクが試運転の途中で保存されていると、始める前の構造に戻ってしまう
            StructureSnapshot.clear(level, region);
            StructureSnapshot.restore(level, List.of(after));
            if (t.hasUUID("Used") && StructureSnapshot.exists(level, t.getUUID("Used"))) StructureSnapshot.markUsed(level, t.getUUID("Used"));
            finish(level, region);
        } catch (IOException | RuntimeException e) {
            Lunex.LOGGER.error("Compress: {} cannot be finished", file, e);
        }
    }
}
