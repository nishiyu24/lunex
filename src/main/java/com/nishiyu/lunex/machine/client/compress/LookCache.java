package com.nishiyu.lunex.machine.client.compress;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.machine.compress.LookStore;
import com.nishiyu.lunex.network.packet.c2s.CompressC2SPackets.LookRequestC2SPacket;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** 届いた見た目のデータ（番号 → 内容）。持っていない番号は、サーバーに頼む。 */
public final class LookCache {

    /** 返事を待っている数の上限と、頼み直すまでの時間（ミリ秒）。 */
    private static final int MAX_WAITING = 16;
    private static final long AGAIN = 5000;

    private static final Map<String, CompoundTag> LOOKS = new HashMap<>();
    private static final Map<String, Long> ASKED = new HashMap<>();

    private LookCache() {
    }

    /** @return まだ届いていなければ {@code null}。サーバーにもなければ、空 */
    static @Nullable CompoundTag get(String id) {
        CompoundTag look = LOOKS.get(id);
        if (look != null) return look;
        long now = Util.getMillis();
        ASKED.values().removeIf(at -> now - at > AGAIN);
        if (LookStore.isId(id) && ASKED.size() < MAX_WAITING && ASKED.putIfAbsent(id, now) == null) PacketDistributor.sendToServer(new LookRequestC2SPacket(id));
        return null;
    }

    public static void receive(String id, byte[] data) {
        if (ASKED.remove(id) == null) return; // 頼んでいない
        CompoundTag look = new CompoundTag();
        try {
            if (data.length > 0) look = LookStore.read(data);
        } catch (IOException | RuntimeException e) {
            Lunex.LOGGER.warn("Compress: a look cannot be read", e);
        }
        LOOKS.put(id, look);
    }

    static void clear() {
        LOOKS.clear();
        ASKED.clear();
    }
}
