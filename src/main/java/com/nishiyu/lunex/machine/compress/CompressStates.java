package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.machine.menu.MachineMenus.ProbeMenu;
import com.nishiyu.lunex.machine.menu.MachineMenus.SimpleMachineMenu;
import com.nishiyu.lunex.network.ClientOperations.Target;
import com.nishiyu.lunex.network.OperationAccess;
import com.nishiyu.lunex.network.packet.s2c.CompressS2CPackets.StateS2CPacket;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 画面とのやり取り。SimpleMachine・Probe の元の画面の横に出す欄と、AdvancedMachine の OS が使う。開いている画面の分だけを、変わったときに送る。
 * 操作は、送った人が今開いている画面の物にだけ効く（使ってよい人かは、画面の {@code stillValid} が確かめる）。
 */
public final class CompressStates {

    /** 様子を調べ直す間隔（tick）。 */
    private static final int EVERY = 4;

    private CompressStates() {
    }

    private static final Map<ServerPlayer, StateS2CPacket> SENT = new WeakHashMap<>();

    /** クライアントに、最後に届いた内容。 */
    private static StateS2CPacket shown = new StateS2CPacket(0, new CompoundTag());

    public static void receive(int menu, CompoundTag tag) {
        shown = new StateS2CPacket(menu, tag);
    }

    /** クライアントで、開いている画面の内容。まだ届いていなければ {@code null}。 */
    public static @Nullable CompoundTag shown(int menu) {
        return shown.menu() == menu && !shown.tag().isEmpty() ? shown.tag() : null;
    }

    static void register(IEventBus bus) {
        bus.addListener((PlayerTickEvent.Post e) -> {
            if (e.getEntity() instanceof ServerPlayer p && p.connection != null && p.tickCount % EVERY == 0) send(p);
        });
    }

    private static void send(ServerPlayer p) {
        CompoundTag now = state(p);
        StateS2CPacket before = SENT.get(p);
        if (now == null) {
            SENT.remove(p);
        } else if (before == null || before.menu() != p.containerMenu.containerId || !before.tag().equals(now)) {
            StateS2CPacket s = new StateS2CPacket(p.containerMenu.containerId, now);
            SENT.put(p, s);
            PacketDistributor.sendToPlayer(p, s);
        }
    }

    // ==========================================
    // 見せる
    // ==========================================

    /** {@code p} が開いている画面に見せる内容。圧縮に関わらない画面なら {@code null}。 */
    public static @Nullable CompoundTag state(ServerPlayer p) {
        CompressBench bench = bench(p);
        if (bench != null) return bench.state();
        ProbePort port = port(p);
        if (port != null) return port.state();
        return p.containerMenu instanceof AdvancedMachineMenu os ? os.state(p) : null;
    }

    private static @Nullable CompressBench bench(ServerPlayer p) {
        return p.containerMenu.getClass() == SimpleMachineMenu.class ? CompressBench.of(OperationAccess.terminal(p, ((SimpleMachineMenu) p.containerMenu).blockPos)) : null;
    }

    private static @Nullable ProbePort port(ServerPlayer p) {
        ProbeBlockEntity probe = p.containerMenu instanceof ProbeMenu menu ? OperationAccess.probe(p, menu.getPos()) : null;
        return probe == null ? null : port(p, probe);
    }

    /** {@code p} が設定を変えてよい、枠の面の Probe。 */
    static @Nullable ProbePort port(ServerPlayer p, ProbeBlockEntity probe) {
        List<CompressBench> frames = CompressBench.around(p.level(), probe.getBlockPos());
        if (frames.isEmpty() || !OperationAccess.mayUse(frames.getFirst().machine(), p)) return null;
        ProbePort port = ProbePort.of(probe);
        return port.facing(frames.getFirst().region()) == null ? null : port;
    }

    /** 物の名前と絵。 */
    static CompoundTag key(FlowKey key) {
        CompoundTag t = new CompoundTag();
        t.putString("Id", key.toString());
        t.putString("Kind", key.kind().name());
        t.putString("Name", CompressText.pack(key.name()));
        t.putString("Unit", key.kind().unit);
        return t;
    }

    // ==========================================
    // 操作
    // ==========================================

    /** 一覧にある操作だけが届く（{@code ClientOperations}）。開いている画面に合わない対象は、何もしない。 */
    public static void act(ServerPlayer p, int menu, Target target, String action, String value) {
        if (p.containerMenu.containerId != menu) return;
        switch (target) {
            case COMPRESS -> {
                CompressBench bench = bench(p);
                if (bench != null) bench.act(p, action);
            }
            case PORT -> {
                ProbePort port = port(p);
                if (port != null) port.act(action, value);
            }
            case ADVANCED -> {
                if (p.containerMenu instanceof AdvancedMachineMenu os) os.act(p, action, value);
            }
            default -> {
                return;
            }
        }
        send(p);
    }

    static ListTag list(List<CompoundTag> tags) {
        ListTag out = new ListTag();
        out.addAll(tags);
        return out;
    }
}
