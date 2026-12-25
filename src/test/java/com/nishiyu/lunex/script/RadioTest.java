package com.nishiyu.lunex.script;

import com.nishiyu.lunex.script.lang.decl.Permission;
import com.nishiyu.lunex.script.lang.run.Limits;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.ScriptHost;
import com.nishiyu.lunex.script.lang.run.ScriptInstance;
import com.nishiyu.lunex.script.lang.run.ScriptScheduler;
import com.nishiyu.lunex.script.computer.ComputerScripts;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 無線（PH-4）の規則と上限。コンピューター・モブへのつなぎは GameTest（{@code RadioGameTests}）で確かめる。 */
class RadioTest {

    private static final String ECHO = """
            public class Program : ComputerScript {
                public override void Main() {
                    RadioReceived += (channel, data) => { Console.WriteLine($"{channel}:{data}"); };
                }
            }
            """;
    private static final String SILENT = """
            public class Program : ComputerScript {
                public override void Main() {
                    Tick += () => { };
                }
            }
            """;

    /** ワールドの代わりの値と場所だけを持つ局。 */
    private static final class Fake implements Radio.Station, ScriptHost {
        Object world = "overworld";
        Vec3 at;
        final List<String> log = new ArrayList<>();
        final List<String> notices = new ArrayList<>();
        ScriptInstance inst;

        Fake(double x) {
            at = new Vec3(x, 0, 0);
        }

        @Override
        public Object radioWorld() {
            return world;
        }

        @Override
        public Vec3 radioPosition() {
            return at;
        }

        @Override
        public void radioDropped(String channel, int count) {
            notices.add(channel + " " + count);
        }

        @Override
        public void log(String text) {
            log.add(text);
        }

        @Override
        public void reportError(ScriptError error) {
            log.add("error " + error.message(Locale.ENGLISH));
        }
    }

    private final Radio radio = new Radio();
    private final ScriptScheduler scheduler = new ScriptScheduler(Limits.DEFAULT);

    private Fake station(double x, String program, String... channels) {
        Fake f = new Fake(x);
        ScriptLedger.Context ctx = ComputerScripts.context(Set.of(), Set.of(Permission.FILE));
        ComputerScripts.Compiled c = ComputerScripts.compile(program, ctx);
        assertTrue(c.ok(), c.errors().toString());
        f.inst = ScriptInstance.create(c.program(), ComputerScripts.natives(ctx), f, Limits.DEFAULT);
        f.inst.start();
        scheduler.add(f.inst);
        scheduler.tick(); // 購読する
        for (String ch : channels) radio.listen(f, f.inst, ch);
        return f;
    }

    private void tick() {
        radio.flush();
        scheduler.tick();
    }

    @Test
    void messagesArriveOnTheNextTickOnlyOnChosenChannels() {
        Fake from = new Fake(0);
        Fake a = station(1, ECHO, "mine-1", "farm");
        Fake b = station(2, ECHO, "Mine-1");
        Fake deaf = station(3, ECHO);
        assertTrue(radio.send(from, "mine-1", "hello"));
        assertTrue(radio.send(from, "secret", "nobody knows"));
        scheduler.tick();
        assertEquals(List.of(), a.log, "同じ tick には届かない");
        tick();
        assertEquals(List.of("mine-1:hello"), a.log);
        assertEquals(List.of(), b.log, "合言葉の大文字と小文字は区別する");
        assertEquals(List.of(), deaf.log, "聞いていなければ届かない（合言葉も見えない）");
        tick();
        assertEquals(1, a.log.size(), "1 度だけ");

        radio.stopListening(a.inst, "mine-1");
        radio.send(from, "mine-1", "again");
        radio.send(from, "farm", "wheat");
        tick();
        assertEquals(List.of("mine-1:hello", "farm:wheat"), a.log);
    }

    @Test
    void rangeAndWorldAreCheckedAndSendersDoNotHearThemselves() {
        Fake edge = station(64, ECHO, "c");
        Fake out = station(64.01, ECHO, "c");
        Fake nether = station(0, ECHO, "c");
        nether.world = "nether";
        Fake gone = station(0, ECHO, "c");
        gone.world = null;
        Fake self = station(0, ECHO, "c");
        Fake moved = new Fake(0);
        assertTrue(radio.send(moved, "c", "x"));
        moved.at = new Vec3(500, 0, 0); // 送った場所から測る
        assertTrue(radio.send(self, "none", "x"));
        radio.listen(self, self.inst, "own");
        assertTrue(radio.send(self, "own", "x"));
        tick();
        assertEquals(List.of("c:x"), edge.log);
        assertEquals(List.of(), out.log);
        assertEquals(List.of(), nether.log);
        assertEquals(List.of(), gone.log);
        assertEquals(List.of("c:x"), self.log, "自分の送ったものは届かない");
        assertFalse(radio.send(gone, "c", "x"), "ワールドにいなければ送れない");

        radio.send(new Fake(0), "c", "y");
        out.at = new Vec3(10, 0, 0); // 届くときの場所で決まる
        edge.at = new Vec3(100, 0, 0);
        tick();
        assertEquals(List.of("c:y"), out.log);
        assertEquals(List.of("c:x"), edge.log);
    }

    @Test
    void sizesAndCountsAreLimited() {
        Fake from = new Fake(0);
        Fake to = station(1, ECHO, "c");
        String big = "x".repeat(Radio.MAX_DATA_LENGTH);
        assertTrue(radio.send(from, "c", big));
        assertThrows(IllegalArgumentException.class, () -> radio.send(from, "c", big + "x"));
        for (String bad : new String[]{null, "", "  ", "c".repeat(Radio.MAX_CHANNEL_LENGTH + 1)}) {
            assertThrows(IllegalArgumentException.class, () -> radio.send(from, bad, "x"));
            assertThrows(IllegalArgumentException.class, () -> radio.listen(to, to.inst, bad));
        }
        for (int i = 1; i < Radio.MAX_SENDS; i++) assertTrue(radio.send(from, "c", "n" + i), "誤りは数に入らない");
        assertFalse(radio.send(from, "c", "too many"));
        assertTrue(radio.send(new Fake(0), "c", "other"), "上限は 1 台ごと");
        tick();
        assertEquals(Radio.MAX_SENDS + 1, to.log.size());
        assertTrue(radio.send(from, "c", "next tick"));

        for (int i = 1; i < Radio.MAX_CHANNELS; i++) radio.listen(to, to.inst, "ch" + i);
        radio.listen(to, to.inst, "ch1"); // もう聞いているものは数えない
        assertThrows(IllegalArgumentException.class, () -> radio.listen(to, to.inst, "one more"));
        radio.stopListening(to.inst, "ch1");
        radio.listen(to, to.inst, "one more");
    }

    @Test
    void floodsStayWithinTheLimitsAndAreReportedOnce() {
        List<Fake> receivers = new ArrayList<>();
        for (int i = 0; i < 20; i++) receivers.add(station(i, ECHO, "c"));
        List<Fake> senders = new ArrayList<>();
        for (int i = 0; i < 200; i++) senders.add(new Fake(0));
        for (int t = 0; t < 40; t++) {
            int accepted = 0;
            for (Fake s : senders) for (int i = 0; i < 20; i++) if (radio.send(s, "c", "x")) accepted++;
            assertEquals(Radio.MAX_PENDING, accepted, "全体の上限");
            assertTrue(radio.flush() <= receivers.size() * Radio.MAX_RECEIVED);
            assertEquals(0, radio.pendingCount(), "次の tick へ持ち越さない");
            scheduler.tick();
            for (Fake r : receivers) assertTrue(r.inst.liveTasks() <= Radio.MAX_BACKLOG, "溜まった処理 " + r.inst.liveTasks());
        }
        for (Fake r : receivers) {
            assertTrue(r.log.size() > 100, "受け取ってはいる");
            assertTrue(r.log.stream().noneMatch(l -> l.startsWith("error")), "誤りにしない: " + r.log.stream().filter(l -> l.startsWith("error")).findFirst());
            assertEquals(1, r.notices.size(), "知らせは間隔をあける");
        }
    }

    @Test
    void slowHandlersKeepRoomForOtherEvents() {
        Fake slow = station(0, """
                public class Program : ComputerScript {
                    public override void Main() {
                        RadioReceived += async (channel, data) => { await Wait(100000); };
                        NetworkUpdated += () => { Console.WriteLine("other"); };
                    }
                }
                """, "c");
        for (int t = 0; t < 60; t++) {
            for (int s = 0; s < 8; s++) {
                Fake from = new Fake(0);
                for (int i = 0; i < 8; i++) radio.send(from, "c", "x");
            }
            tick();
        }
        assertEquals(Radio.MAX_BACKLOG, slow.inst.liveTasks(), "待っている処理が溜まっても、上限で止まる");
        slow.inst.dispatch("NetworkUpdated");
        tick();
        assertEquals(List.of("other"), slow.log, "ほかのイベントは動く");
        assertFalse(slow.notices.isEmpty());
    }

    @Test
    void listeningIsSavedAndForgottenWhenStopped() {
        Fake a = station(0, ECHO, "one", "two");
        CompoundTag tag = new CompoundTag();
        radio.save(a.inst, tag);
        Fake silent = station(0, SILENT, "one");
        a.inst.stop();
        radio.send(new Fake(0), "one", "x");
        tick();
        assertEquals(List.of(), a.log);
        assertEquals(1, radio.listenerCount(), "止まったものは外れる（購読していないものは残る）");
        assertEquals(List.of(), silent.log, "RadioReceived を購読していなければ何もしない");

        Fake b = station(0, ECHO);
        radio.restore(b, b.inst, tag);
        assertEquals(List.of("one", "two"), radio.channels(b.inst));
        radio.send(new Fake(0), "two", "y");
        tick();
        assertEquals(List.of("two:y"), b.log);

        Fake old = station(0, ECHO);
        radio.restore(old, old.inst, new CompoundTag());
        assertEquals(List.of(), radio.channels(old.inst), "無線のない頃の保存");
    }
}
