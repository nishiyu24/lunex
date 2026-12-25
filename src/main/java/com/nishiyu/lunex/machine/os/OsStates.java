package com.nishiyu.lunex.machine.os;

import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.packet.s2c.OsS2CPackets.OsStateS2CPacket;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * コンピューターとアドバンスドマシンの OS の、画面とのやり取り。開いている画面の分だけを、変わった項目だけ送る（履歴やファイルの一覧は長いので、
 * 進みが変わるたびには送らない）。操作は、送った人が今開いている画面の物にだけ効く（使ってよい人かは、画面の {@code stillValid} が確かめる）。
 */
public final class OsStates {

    /** 様子を調べ直す間隔（tick）。 */
    private static final int EVERY = 4;

    private OsStates() {
    }

    /** OS の画面を持つメニュー。 */
    public interface Source {
        /** {@code p} に見せる内容。離れたときなど、見せられなければ {@code null}。 */
        @Nullable CompoundTag state(ServerPlayer p);

        void act(ServerPlayer p, Target target, String action, String value);
    }

    private record Sent(int menu, CompoundTag tag) {
    }

    private static final Map<ServerPlayer, Sent> SENT = new WeakHashMap<>();

    /** クライアントに届いた内容を、項目ごとに重ねた物。届くたびに、別の物になる。 */
    private static Sent shown = new Sent(0, new CompoundTag());

    /** @param whole すべての項目か。{@code false} なら、変わった項目だけ */
    public static void receive(int menu, boolean whole, CompoundTag tag) {
        if (!whole && shown.menu != menu) return;
        shown = new Sent(menu, whole ? tag : overlay(shown.tag, tag));
    }

    private static CompoundTag overlay(CompoundTag under, CompoundTag over) {
        CompoundTag out = new CompoundTag();
        for (CompoundTag t : new CompoundTag[]{under, over}) for (String k : t.getAllKeys()) out.put(k, t.get(k));
        return out;
    }

    /** クライアントで、開いている画面の内容。まだ届いていなければ {@code null}。 */
    public static @Nullable CompoundTag shown(int menu) {
        return shown.menu == menu && !shown.tag.isEmpty() ? shown.tag : null;
    }

    public static void register(IEventBus bus) {
        bus.addListener((PlayerTickEvent.Post e) -> {
            if (e.getEntity() instanceof ServerPlayer p && p.connection != null && p.tickCount % EVERY == 0) send(p);
        });
    }

    private static void send(ServerPlayer p) {
        CompoundTag now = p.containerMenu instanceof Source os ? os.state(p) : null;
        if (now == null) {
            SENT.remove(p);
            return;
        }
        int menu = p.containerMenu.containerId;
        Sent before = SENT.put(p, new Sent(menu, now));
        boolean whole = before == null || before.menu != menu;
        CompoundTag changed = whole ? now : new CompoundTag();
        if (!whole) for (String k : now.getAllKeys()) if (!now.get(k).equals(before.tag.get(k))) changed.put(k, now.get(k));
        if (!changed.isEmpty()) PacketDistributor.sendToPlayer(p, new OsStateS2CPacket(menu, whole, changed));
    }

    /** 一覧にある操作だけが届く（{@code ClientOperations}）。開いている画面に合わない対象は、何もしない。 */
    public static void act(ServerPlayer p, int menu, Target target, String action, String value) {
        if (p.containerMenu.containerId != menu || !(p.containerMenu instanceof Source os)) return;
        os.act(p, target, action, value);
        send(p);
    }
}
