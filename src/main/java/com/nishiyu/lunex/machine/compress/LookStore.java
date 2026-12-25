package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.network.packet.s2c.CompressS2CPackets.LookS2CPacket;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * 圧縮マシンの見た目のデータの置き場（C10）。ブロックとアイテムは番号（内容のハッシュ）だけを持ち、同じ見た目は 1 度しか保存しない。
 * クライアントは、持っていない番号だけを取りに来る（{@code LookRequestC2SPacket}）。
 *
 * <p>使われなくなったファイルは消さない。手元に写しのない所（別のワールドへ移したアイテムなど）から、参照が残っているかもしれないため。
 */
public final class LookStore {

    /** 番号の形。ファイルの名前になるので、これ以外は受けない。 */
    private static final String ID = "[0-9a-f]{64}";
    /** 1 つの見た目の大きさの上限（圧縮した後のバイト数）。1 つのパケットで送るため。 */
    static final int MAX_BYTES = 1 << 20;
    /** 読むときに広げてよい大きさ。 */
    private static final long MAX_MEMORY = 64L << 20;
    /** 覚えておく見た目の数と、1 人に 1 秒の間に返す数。 */
    private static final int MAX_CACHED = 128, PER_SECOND = 32;

    private static final Map<String, byte[]> CACHE = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            return size() > MAX_CACHED;
        }
    };
    /** この 1 秒の間に、返した数。 */
    private static final Map<UUID, Integer> SENT = new HashMap<>();

    private LookStore() {
    }

    static void register(IEventBus bus) {
        bus.addListener((ServerTickEvent.Post e) -> {
            if (e.getServer().getTickCount() % 20 == 0) SENT.clear();
        });
        bus.addListener((ServerStoppedEvent e) -> {
            CACHE.clear();
            SENT.clear();
        });
    }

    public static boolean isId(String id) {
        return id.matches(ID);
    }

    private static Path file(MinecraftServer server, String id) {
        return StructureSnapshot.folder(server).resolve("looks").resolve(id + ".nbt");
    }

    /** しまって、番号を返す。同じ見た目があれば、それを使う。大きすぎれば、ブロックの形だけにする。 */
    static String put(MinecraftServer server, CompoundTag look) throws IOException {
        byte[] bytes = bytes(look);
        if (bytes.length > MAX_BYTES) {
            Lunex.LOGGER.warn("Compress: the look has {} KB, so only its blocks are kept", bytes.length / 1024);
            look = look.copy();
            look.remove("BlockEntities");
            bytes = bytes(look);
        }
        String id = hash(look);
        Path to = file(server, id);
        if (!Files.exists(to)) StructureSnapshot.replace(to, bytes);
        CACHE.put(id, bytes);
        return id;
    }

    /** 名前の順に並べた文字にしてから計算する（同じ内容なら、入れた順が違っても同じ番号になる）。 */
    private static String hash(CompoundTag look) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(look.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] bytes(CompoundTag look) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(look, out);
        return out.toByteArray();
    }

    /** 届いたデータを読む（クライアントでも使う）。 */
    public static CompoundTag read(byte[] bytes) throws IOException {
        return NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.create(MAX_MEMORY));
    }

    /**
     * 頼まれた見た目を返す。番号は内容から決まるので、ブロックかアイテムを見た人しか知らない。なければ、空を返す（クライアントは、もう頼まない）。
     * 頼みすぎた分は、返事をしない（クライアントは、しばらくしてから頼み直す）。
     */
    public static void send(ServerPlayer player, String id) {
        if (!isId(id) || SENT.merge(player.getUUID(), 1, Integer::sum) > PER_SECOND) return;
        MinecraftServer server = player.server;
        byte[] have = CACHE.get(id);
        if (have != null) {
            PacketDistributor.sendToPlayer(player, new LookS2CPacket(id, have));
            return;
        }
        Path from = file(server, id);
        CompletableFuture.supplyAsync(() -> load(from), Util.ioPool()).thenAcceptAsync(bytes -> {
            if (bytes == null) return;
            if (bytes.length > 0) CACHE.put(id, bytes);
            if (!player.hasDisconnected()) PacketDistributor.sendToPlayer(player, new LookS2CPacket(id, bytes));
        }, server);
    }

    /** @return ファイルがなければ空、読めなければ {@code null} */
    private static byte @Nullable [] load(Path from) {
        try {
            return Files.size(from) > MAX_BYTES ? new byte[0] : Files.readAllBytes(from);
        } catch (NoSuchFileException e) {
            return new byte[0];
        } catch (IOException e) {
            Lunex.LOGGER.warn("Compress: {} cannot be read", from, e);
            return null;
        }
    }
}
