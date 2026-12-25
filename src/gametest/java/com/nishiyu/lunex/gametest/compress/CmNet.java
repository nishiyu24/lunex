package com.nishiyu.lunex.gametest.compress;

import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.machine.menu.MachineMenus.ProbeMenu;
import com.nishiyu.lunex.machine.menu.MachineMenus.SimpleMachineMenu;
import com.nishiyu.lunex.network.OperationAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 画面とのやり取り。SimpleMachine・Probe の元の画面の横に出す欄と、AdvancedMachine の OS が使う。開いている画面の分だけを、変わったときに送る。
 * 操作は、送った人が今開いている画面の物にだけ効く（使ってよい人かは、画面の {@code stillValid} が確かめる）。
 */
public final class CmNet {

    /** 様子を調べ直す間隔（tick）。 */
    private static final int EVERY = 4;

    private CmNet() {
    }

    /** @param menu 開いている画面の番号。@param tag 見せる内容。空なら、出す物がない */
    public record State(int menu, CompoundTag tag) implements CustomPacketPayload {
        static final Type<State> TYPE = new Type<>(CmPrototype.id("cm_state"));
        static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, State::menu, ByteBufCodecs.TRUSTED_COMPOUND_TAG, State::tag, State::new);

        @Override
        public Type<State> type() {
            return TYPE;
        }
    }

    public record Act(int menu, String action, String value) implements CustomPacketPayload {
        static final Type<Act> TYPE = new Type<>(CmPrototype.id("cm_act"));
        static final StreamCodec<RegistryFriendlyByteBuf, Act> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Act::menu, ByteBufCodecs.stringUtf8(32), Act::action, ByteBufCodecs.stringUtf8(1024), Act::value, Act::new);

        @Override
        public Type<Act> type() {
            return TYPE;
        }
    }

    private static final Map<ServerPlayer, State> SENT = new WeakHashMap<>();

    /** クライアントに、最後に届いた内容。 */
    private static volatile State shown = new State(0, new CompoundTag());

    /** クライアントで、開いている画面の内容。まだ届いていなければ {@code null}。 */
    public static @Nullable CompoundTag shown(int menu) {
        State s = shown;
        return s.menu() == menu && !s.tag().isEmpty() ? s.tag() : null;
    }

    static void register(IEventBus modBus, IEventBus bus) {
        modBus.addListener((RegisterPayloadHandlersEvent e) -> e.registrar("1")
                .playToClient(State.TYPE, State.CODEC, (s, c) -> shown = s)
                .playToServer(Act.TYPE, Act.CODEC, (a, c) -> act((ServerPlayer) c.player(), a)));
        bus.addListener((PlayerTickEvent.Post e) -> {
            if (e.getEntity() instanceof ServerPlayer p && p.connection != null && p.tickCount % EVERY == 0) send(p);
        });
    }

    private static void send(ServerPlayer p) {
        CompoundTag now = state(p);
        State before = SENT.get(p);
        if (now == null) {
            SENT.remove(p);
        } else if (before == null || before.menu() != p.containerMenu.containerId || !before.tag().equals(now)) {
            State s = new State(p.containerMenu.containerId, now);
            SENT.put(p, s);
            PacketDistributor.sendToPlayer(p, s);
        }
    }

    // ==========================================
    // 見せる
    // ==========================================

    /** {@code p} が開いている画面に見せる内容。圧縮に関わらない画面なら {@code null}。 */
    public static @Nullable CompoundTag state(ServerPlayer p) {
        CmBench bench = bench(p);
        if (bench != null) return bench.state();
        CmPort port = port(p);
        if (port != null) return port.state();
        return p.containerMenu instanceof CmOsMenu os ? os.state(p) : null;
    }

    private static @Nullable CmBench bench(ServerPlayer p) {
        return p.containerMenu.getClass() == SimpleMachineMenu.class ? CmBench.of(OperationAccess.terminal(p, ((SimpleMachineMenu) p.containerMenu).blockPos)) : null;
    }

    private static @Nullable CmPort port(ServerPlayer p) {
        ProbeBlockEntity probe = p.containerMenu instanceof ProbeMenu menu ? OperationAccess.probe(p, menu.getPos()) : null;
        return probe == null ? null : port(p, probe);
    }

    /** {@code p} が設定を変えてよい、枠の面の Probe。 */
    static @Nullable CmPort port(ServerPlayer p, ProbeBlockEntity probe) {
        List<CmBench> frames = CmBench.around(p.level(), probe.getBlockPos());
        if (frames.isEmpty() || !OperationAccess.mayUse(frames.getFirst().machine(), p)) return null;
        CmPort port = CmPort.of(probe);
        return port.facing(frames.getFirst().region()) == null ? null : port;
    }

    /** 物の名前と絵。 */
    static CompoundTag key(CmKey key) {
        CompoundTag t = new CompoundTag();
        t.putString("Id", key.toString());
        t.putString("Kind", key.kind().name());
        t.putString("Name", key.name());
        t.putString("Unit", key.kind().unit);
        return t;
    }

    // ==========================================
    // 操作
    // ==========================================

    public static void act(ServerPlayer p, Act a) {
        if (p.containerMenu.containerId != a.menu()) return;
        CmBench bench = bench(p);
        CmPort port = port(p);
        if (bench != null) bench.act(p, a.action());
        else if (port != null) port.act(a.action(), a.value());
        else if (p.containerMenu instanceof CmOsMenu os) os.act(p, a.action(), a.value());
        send(p);
    }

    static ListTag list(List<CompoundTag> tags) {
        ListTag out = new ListTag();
        out.addAll(tags);
        return out;
    }
}
