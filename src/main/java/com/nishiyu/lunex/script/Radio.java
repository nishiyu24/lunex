package com.nishiyu.lunex.script;

import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * コンピューターと個別プログラムの無線 {@code Radio}（PH-4。DESIGN_PLAN.md B5.13）。
 *
 * <p>送ったものは溜めておき、次の tick にスクリプトを進める前に（{@link #flush}）、同じワールドの {@link #RANGE} ブロック以内で、その合言葉を
 * 聞いているプログラムへ渡す。どの順番でコンピューターとモブを進めても、届くのは必ず次の tick になる。溜めたものは保存しない。
 *
 * <p>1 tick の作業量は、溜める数・受け取る数の上限で抑える。スレッドは主スレッドだけ。
 */
public final class Radio {

    /** 届く距離（ブロック。送ったときの場所から、届けるときの相手の場所まで）。 */
    public static final int RANGE = 64;
    /** 合言葉の長さの上限。 */
    public static final int MAX_CHANNEL_LENGTH = 64;
    /** 1 件の長さの上限。 */
    public static final int MAX_DATA_LENGTH = 1024;
    /** 1 台が 1 tick に送れる数。 */
    public static final int MAX_SENDS = 8;
    /** 1 つのプログラムが聞ける合言葉の数。 */
    public static final int MAX_CHANNELS = 16;
    /** サーバー全体で 1 tick に送れる数。 */
    public static final int MAX_PENDING = 512;
    /** 1 つのプログラムが 1 tick に受け取る数。 */
    public static final int MAX_RECEIVED = 64;
    /** 処理がこれだけ溜まっているプログラムには渡さない（ほかのイベントの分を残す）。 */
    static final int MAX_BACKLOG = Limits.DEFAULT.maxTasks() / 2;
    /** 捨てたことを知らせる間隔（tick）。 */
    static final int NOTICE_INTERVAL = 1200;

    static final String EVENT = "RadioReceived";
    private static final String TAG = "Radio";

    /** 無線を使うもの（コンピューター・モブ）。 */
    public interface Station {
        /** 今いるワールド（なければ null）。 */
        @Nullable
        Object radioWorld();

        Vec3 radioPosition();

        /** 受け取る数の上限を超えて捨てた（続く間は {@link #NOTICE_INTERVAL} に 1 度）。 */
        void radioDropped(String channel, int count);
    }

    private record Message(Station from, Object world, Vec3 at, String channel, String data) {
    }

    private static final class Listener {
        final Station station;
        final Set<String> channels = new LinkedHashSet<>();
        /** 下の 4 つを調べた tick（渡す間は変わらないので、1 tick に 1 度だけ調べる）。 */
        long checked = -1;
        Object world;
        Vec3 at;
        /** この tick にまだ渡せる数。 */
        int room;
        /** この tick に捨てたものがある。 */
        boolean droppedNow;
        int dropped;
        String droppedChannel = "";
        long nextNotice;

        Listener(Station station) {
            this.station = station;
        }

        /** 渡す前に、今の場所と空きを調べる。 */
        void check(ScriptInstance inst, long tick) {
            if (checked == tick) return;
            checked = tick;
            droppedNow = false;
            world = inst.isSubscribed(EVENT) ? station.radioWorld() : null; // null なら、どの送り主のワールドとも違う
            at = station.radioPosition();
            room = Math.min(MAX_RECEIVED, MAX_BACKLOG - inst.liveTasks());
        }
    }

    private static Radio server = new Radio();

    private final Map<ScriptInstance, Listener> listeners = new IdentityHashMap<>();
    /** 合言葉 → 聞いているプログラム（聞き始めた順）。 */
    private final Map<String, Map<ScriptInstance, Listener>> byChannel = new HashMap<>();
    private final Map<Station, Integer> sent = new IdentityHashMap<>();
    private List<Message> pending = new ArrayList<>();
    private long tick;

    Radio() {
    }

    /** サーバーの無線。 */
    public static Radio server() {
        return server;
    }

    public static void register() {
        // コンピューターとモブのスクリプトを進める前に渡す
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, (ServerTickEvent.Post e) -> server.flush());
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> server = new Radio());
    }

    // ==========================================
    // 聞く
    // ==========================================

    private static void checkChannel(String channel) {
        if (channel == null || channel.isBlank() || channel.length() > MAX_CHANNEL_LENGTH) {
            throw new IllegalArgumentException("channel は 1〜" + MAX_CHANNEL_LENGTH + " 文字（空白だけは不可）");
        }
    }

    /**
     * {@code channel} を聞く（もう聞いていれば何もしない）。
     *
     * @throws IllegalArgumentException 合言葉が使えないか、聞く数の上限を超える
     */
    public void listen(Station station, ScriptInstance inst, String channel) {
        checkChannel(channel);
        Listener l = listeners.get(inst);
        if (l != null && l.channels.contains(channel)) return;
        if (l != null && l.channels.size() >= MAX_CHANNELS) {
            throw new IllegalArgumentException("聞ける channel は " + MAX_CHANNELS + " 個まで");
        }
        if (l == null) listeners.put(inst, l = new Listener(station));
        l.channels.add(channel);
        byChannel.computeIfAbsent(channel, k -> new LinkedHashMap<>()).put(inst, l);
    }

    /** 聞くのをやめる（聞いていなければ何もしない）。 */
    public void stopListening(ScriptInstance inst, String channel) {
        Listener l = listeners.get(inst);
        if (l == null || !l.channels.remove(channel)) return;
        unlink(inst, channel);
        if (l.channels.isEmpty()) listeners.remove(inst);
    }

    private void unlink(ScriptInstance inst, String channel) {
        Map<ScriptInstance, Listener> m = byChannel.get(channel);
        if (m == null) return;
        m.remove(inst);
        if (m.isEmpty()) byChannel.remove(channel);
    }

    /** 聞いている合言葉（聞き始めた順）。 */
    public List<String> channels(ScriptInstance inst) {
        Listener l = listeners.get(inst);
        return l == null ? List.of() : List.copyOf(l.channels);
    }

    /** 聞いている合言葉を、実行状態と一緒に保存する。 */
    public void save(ScriptInstance inst, CompoundTag out) {
        List<String> channels = channels(inst);
        if (channels.isEmpty()) return;
        ListTag list = new ListTag();
        for (String c : channels) list.add(StringTag.valueOf(c));
        out.put(TAG, list);
    }

    /** {@link #save} した合言葉を、戻したプログラムで聞く。 */
    public void restore(Station station, ScriptInstance inst, CompoundTag in) {
        ListTag list = in.getList(TAG, Tag.TAG_STRING);
        for (int i = 0; i < Math.min(list.size(), MAX_CHANNELS); i++) {
            try {
                listen(station, inst, list.getString(i));
            } catch (IllegalArgumentException e) {
                // 手で書き換えた NBT など。使えない合言葉だけを飛ばす
            }
        }
    }

    // ==========================================
    // 送る
    // ==========================================

    /**
     * 次の tick に届ける。
     *
     * @return 受け付けたら true。1 tick の上限（この相手・サーバー全体）を超えたら false。だれかに届いたかは分からない
     * @throws IllegalArgumentException 合言葉が使えないか、長すぎる
     */
    public boolean send(Station from, String channel, String data) {
        checkChannel(channel);
        if (data == null || data.length() > MAX_DATA_LENGTH) {
            throw new IllegalArgumentException("data は " + MAX_DATA_LENGTH + " 文字まで（" + (data == null ? "null" : data.length()) + "）");
        }
        Object world = from.radioWorld();
        if (world == null || pending.size() >= MAX_PENDING) return false;
        int n = sent.getOrDefault(from, 0);
        if (n >= MAX_SENDS) return false;
        sent.put(from, n + 1);
        pending.add(new Message(from, world, from.radioPosition(), channel, data));
        return true;
    }

    /** 溜めたものを渡す（1 tick に 1 度、スクリプトを進める前に呼ぶ）。渡した数を返す。 */
    int flush() {
        tick++;
        sent.clear();
        List<ScriptInstance> stopped = null;
        for (ScriptInstance i : listeners.keySet()) if (i.isStopped()) (stopped == null ? stopped = new ArrayList<>() : stopped).add(i);
        if (stopped != null) for (ScriptInstance i : stopped) for (String c : listeners.remove(i).channels) unlink(i, c);
        if (pending.isEmpty()) return 0;
        List<Message> messages = pending;
        pending = new ArrayList<>();
        int delivered = 0;
        List<Listener> dropped = new ArrayList<>();
        for (Message m : messages) {
            Map<ScriptInstance, Listener> targets = byChannel.get(m.channel());
            if (targets == null) continue;
            for (Map.Entry<ScriptInstance, Listener> e : targets.entrySet()) {
                ScriptInstance inst = e.getKey();
                Listener l = e.getValue();
                l.check(inst, tick);
                if (l.station == m.from() || l.world != m.world() || l.at.distanceToSqr(m.at()) > (double) RANGE * RANGE) continue;
                if (l.room <= 0) {
                    l.dropped++;
                    l.droppedChannel = m.channel();
                    if (!l.droppedNow) dropped.add(l);
                    l.droppedNow = true;
                } else if (inst.dispatch(EVENT, m.channel(), m.data())) {
                    l.room--;
                    delivered++;
                }
            }
        }
        notifyDropped(dropped);
        return delivered;
    }

    private void notifyDropped(Collection<Listener> dropped) {
        for (Listener l : dropped) {
            if (tick < l.nextNotice) continue;
            l.nextNotice = tick + NOTICE_INTERVAL;
            l.station.radioDropped(l.droppedChannel, l.dropped);
            l.dropped = 0;
        }
    }

    /** 溜まっている数（試験用）。 */
    int pendingCount() {
        return pending.size();
    }

    /** 聞いているプログラムの数（試験用）。 */
    int listenerCount() {
        return listeners.size();
    }
}
