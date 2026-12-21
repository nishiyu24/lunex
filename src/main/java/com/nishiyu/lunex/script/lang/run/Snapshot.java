package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.Span;
import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.compile.FunctionProto;
import com.nishiyu.lunex.script.lang.compile.Op;
import com.nishiyu.lunex.script.lang.run.Fiber.Frame;
import com.nishiyu.lunex.script.lang.run.Fiber.LinqFrame;
import com.nishiyu.lunex.script.lang.run.Fiber.LoopFrame;
import com.nishiyu.lunex.script.lang.run.Fiber.ScriptFrame;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * 実行状態の保存と復元（DESIGN_PLAN.md B §6）。
 *
 * <p>保存するもの: プログラムの ID、個体の時刻と世代、一番外側の値、動いているタスク（呼び出しの枠・命令位置・ローカル変数・演算スタック）、
 * 完了を待っている処理（時間待ちの残り・外部の処理の種類と ID）、購読、受け付け待ちのイベント。配列・オブジェクト・格納場所・関数・タスクは
 * 参照 ID を付けて 1 度だけ書くので、共有（同じ変数を捕捉した 2 つの関数）と循環（自分を呼ぶローカル関数）が保たれる。
 * ゲームの値は型と識別子だけを書き、復元時にホストが解決し直す。
 *
 * <p>復元を拒むもの（{@link Rejected}）: 形式・版の違い、プログラムの ID の違い（古い命令位置では再開しない）、壊れたデータ、上限超過、
 * 解決できないゲームの値、ホストにない関数。拒んだときは原データと理由を返し、{@code Main} の再実行などはホストが決める。
 */
public final class Snapshot {

    /**
     * 保存形式の版（形を変えたら上げる）。版 2（PE-5）でホストが持ち続ける値（{@link ScriptInstance#pin}）を末尾に足した。
     * 版 3（PC-2）で配列・辞書の変更の版、辞書の Keys・Values（{@link ScriptView}）、{@code ForEach} の枠の版を足した。
     * 版 4（PC-3）で辞書の置き場所と空きの順（{@link SlotMap}。.NET の Dictionary と同じ並び）、record の名前、ホストの処理を始めた関数の名前を足した。
     * 版 5（PC-6a）で enum の値（型の名前と int の値）を足した。{@code Direction} はホストの値から enum の値になった。
     * 版 6（PC-6c）で LINQ の並び・列挙子・読む処理の状態（{@link Linq.State}）と、その枠（{@link LinqFrame}）を足した。
     * 版 7（PC-6e）でタプルと {@code KeyValuePair}（{@link ScriptTuple}）、辞書を並びとして読む形（{@link ScriptView.Kind}）を足した。
     * 版 8（PC-6g）で例外の値（{@link ScriptError}。参照として書き、同じ例外は同じ値のまま戻す）、巻き戻しの途中の状態（{@link Fiber.Unwinding}）、
     * catch の {@code when} の枠（{@link Fiber.Filter}）を足し、誤りの文言の長さの上限（64 KB）をなくした。
     * 版 9（PC-6h）で char、HashSet・Queue・Stack（{@link ScriptColl}）、{@link ScriptBuilder}、{@code Console.Write} の書きかけの行を足し、
     * サロゲートの片方だけを含む文字列（{@code s[0]} で作れる）も元のまま戻るようにした。
     * この版だけを読む（版 8 以前は {@link Reason#FORMAT_VERSION} で拒む）。
     */
    public static final int FORMAT_VERSION = 9;
    private static final int MAGIC = 0x4C58534E; // "LXSN"

    public enum Reason {
        /** Lunex Script の保存データではない。 */
        NOT_A_SNAPSHOT,
        /** 保存形式の版が違う。 */
        FORMAT_VERSION,
        /** 保存したときとプログラム（実行内容・版・API の契約）が違う。 */
        PROGRAM_CHANGED,
        /** 壊れている（検査和の不一致・範囲外の命令位置など）。 */
        CORRUPT,
        /** 上限を超えている。 */
        TOO_LARGE,
        /** ゲームの値を解決できない。 */
        UNRESOLVED_REFERENCE,
        /** プログラムが使う関数がホストにない。 */
        LINK
    }

    public sealed interface Result permits Restored, Rejected {
    }

    public record Restored(ScriptInstance instance) implements Result {
    }

    /** 復元しなかった。{@code data} は受け取った原データ（捨てずに残す）。 */
    public record Rejected(Reason reason, String detail, byte[] data) implements Result {
    }

    /** 保存できない（上限超過など）。 */
    public static final class SaveException extends IllegalStateException {
        SaveException(String message) {
            super(message);
        }
    }

    private Snapshot() {
    }

    // 値の印
    private static final int V_NULL = 0, V_FALSE = 1, V_TRUE = 2, V_INT = 3, V_DOUBLE = 4, V_STRING = 5, V_REF = 6, V_UNSET = 7,
            V_HOST = 8, V_NAMESPACE = 9, V_METHOD = 10, V_ENUM = 11, V_TUPLE = 12, V_PAIR = 13,
            V_UNWINDING = 14, V_CHAR = 15;
    /** 読むときのタプルの入れ子の深さの上限（型の大きさの上限 {@code Types.MAX_TUPLE_SIZE} より深くはならない）。 */
    private static final int MAX_TUPLE_DEPTH = 512;
    // 参照する値の種類
    private static final int H_ARRAY = 0, H_MAP = 1, H_CELL = 2, H_CLOSURE = 3, H_TASK = 4, H_VIEW = 5, H_LINQ = 6, H_ERROR = 7, H_COLL = 8,
            H_BUILDER = 9;

    // ==================================================================
    // 保存
    // ==================================================================

    static byte[] save(ScriptInstance inst) {
        if (inst.stopped) throw new SaveException("stopped instance");
        try {
            Writer w = new Writer(inst);
            byte[] payload = w.write();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(payload.length + 64);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeInt(FORMAT_VERSION);
            out.writeUTF(inst.program().id());
            out.writeInt(payload.length);
            out.write(payload);
            CRC32 crc = new CRC32();
            crc.update(payload);
            out.writeLong(crc.getValue());
            byte[] data = bytes.toByteArray();
            if (data.length > inst.limits().maxSnapshotBytes()) {
                throw new SaveException("snapshot is " + data.length + " bytes (limit " + inst.limits().maxSnapshotBytes() + ")");
            }
            return data;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class Writer {
        final ScriptInstance inst;
        final Map<Object, Integer> ids = new IdentityHashMap<>();
        final List<Object> heap = new ArrayList<>();
        final Deque<Object> pending = new ArrayDeque<>();
        DataOutputStream out;

        Writer(ScriptInstance inst) {
            this.inst = inst;
        }

        byte[] write() throws IOException {
            // 1. 参照する値を集める
            for (Object v : inst.module) discover(v);
            for (Fiber f : inst.fibers.values()) discoverFiber(f);
            for (ScriptInstance.Subscription s : inst.subscriptions) discover(s.function());
            for (ScriptInstance.Pin p : inst.pins) discover(p.value());
            List<ScriptInstance.EventIntake> events = pendingEvents();
            for (ScriptInstance.EventIntake e : events) for (Object a : e.args()) discover(a);
            for (ScriptTask t : inst.timers) discover(t);
            for (ScriptTask t : inst.hostOps.values()) discover(t);
            while (!pending.isEmpty()) children(pending.poll());
            if (heap.size() > inst.limits().maxSnapshotObjects()) {
                throw new SaveException(heap.size() + " values (limit " + inst.limits().maxSnapshotObjects() + ")");
            }
            // 2. 書く
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            out = new DataOutputStream(bytes);
            out.writeLong(inst.clock);
            out.writeInt(inst.generation);
            out.writeLong(inst.nextFiberId);
            out.writeLong(inst.nextTaskId);
            out.writeLong(inst.nextOpId);
            out.writeLong(inst.nextSubscriptionId);
            out.writeLong(inst.rng);
            out.writeBoolean(inst.started);
            out.writeInt(inst.module.length);
            for (Object v : inst.module) value(v);
            out.writeInt(heap.size());
            for (Object o : heap) out.writeByte(kind(o));
            for (Object o : heap) contents(o);
            out.writeInt(inst.fibers.size());
            for (Fiber f : inst.fibers.values()) fiber(f);
            List<Fiber> ready = new ArrayList<>();
            for (Fiber f : inst.ready) if (f.state == Fiber.State.READY && inst.fibers.get(f.id) == f && !ready.contains(f)) ready.add(f);
            out.writeInt(ready.size());
            for (Fiber f : ready) out.writeLong(f.id);
            out.writeInt(inst.subscriptions.size());
            for (ScriptInstance.Subscription s : inst.subscriptions) {
                out.writeLong(s.id());
                out.writeUTF(s.event());
                value(s.function());
            }
            out.writeInt(events.size());
            for (ScriptInstance.EventIntake e : events) {
                out.writeUTF(e.event());
                out.writeInt(e.args().length);
                for (Object a : e.args()) value(a);
            }
            out.writeInt(inst.pins.size());
            for (ScriptInstance.Pin p : inst.pins) {
                out.writeUTF(p.tag());
                value(p.value());
            }
            text(inst.line.toString());
            out.flush();
            return bytes.toByteArray();
        }

        private List<ScriptInstance.EventIntake> pendingEvents() {
            List<ScriptInstance.EventIntake> out = new ArrayList<>();
            for (ScriptInstance.Intake x : inst.intake) if (x instanceof ScriptInstance.EventIntake e) out.add(e);
            return out;
        }

        void discover(Object v) {
            if (v instanceof MethodRef m) {
                discover(m.receiver());
                return;
            }
            if (v instanceof ScriptTuple t) {
                for (Object x : t.items) discover(x);
                return;
            }
            if (v instanceof Fiber.Unwinding u) {
                discover(u.error());
                return;
            }
            if (!(v instanceof ScriptArray || v instanceof ScriptMap || v instanceof Cell || v instanceof Closure || v instanceof ScriptTask
                    || v instanceof ScriptView || v instanceof Linq.State || v instanceof ScriptError
                    || v instanceof ScriptColl || v instanceof ScriptBuilder)) {
                return;
            }
            if (ids.containsKey(v)) return;
            ids.put(v, heap.size());
            heap.add(v);
            pending.add(v);
        }

        void discoverFiber(Fiber f) {
            discover(f.task);
            discover(f.waitingOn);
            discover(f.resumeValue);
            discover(f.resumeError);
            for (Frame fr : f.frames) {
                switch (fr) {
                    case ScriptFrame sf -> {
                        discover(sf.closure);
                        if (sf.filter != null) discover(sf.filter.error());
                        for (Object v : sf.locals) discover(v);
                        for (int i = 0; i < sf.sp; i++) discover(sf.stack[i]);
                    }
                    case LoopFrame lf -> {
                        discover(lf.source);
                        discover(lf.function);
                        discover(lf.out);
                        discover(lf.current);
                        discover(lf.result);
                    }
                    case LinqFrame lq -> discover(lq.run);
                }
            }
        }

        void children(Object o) {
            switch (o) {
                case ScriptArray a -> a.items.forEach(this::discover);
                case ScriptMap m -> m.entries.forEach((k, v) -> {
                    discover(k);
                    discover(v);
                });
                case Cell c -> discover(c.value);
                case ScriptColl c -> {
                    if (c.items != null) c.items.forEach(this::discover); // HashSet の要素は参照を持たない
                }
                case Closure c -> {
                    for (Cell cell : c.captures) discover(cell);
                }
                case ScriptTask t -> {
                    discover(t.result);
                    discover(t.error);
                }
                case ScriptError e -> discover(e.inner);
                case ScriptView w -> discover(w.source);
                case Linq.State st -> {
                    for (java.lang.reflect.Field fd : Linq.fields(st.getClass())) {
                        Object v = get(fd, st);
                        if (v instanceof Object[] items) {
                            for (Object x : items) discover(x);
                        } else {
                            discover(v);
                        }
                    }
                }
                default -> {
                }
            }
        }

        static Object get(java.lang.reflect.Field fd, Object o) {
            try {
                return fd.get(o);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }

        int kind(Object o) {
            return switch (o) {
                case ScriptArray a -> H_ARRAY;
                case ScriptMap m -> H_MAP;
                case ScriptView w -> H_VIEW;
                case Linq.State st -> H_LINQ;
                case Cell c -> H_CELL;
                case Closure c -> H_CLOSURE;
                case ScriptError e -> H_ERROR;
                case ScriptColl c -> H_COLL;
                case ScriptBuilder b -> H_BUILDER;
                default -> H_TASK;
            };
        }

        void contents(Object o) throws IOException {
            switch (o) {
                case ScriptArray a -> {
                    out.writeInt(a.version);
                    out.writeInt(a.items.size());
                    for (Object v : a.items) value(v);
                }
                case ScriptView w -> {
                    value(w.source);
                    out.writeByte(w.kind.ordinal());
                }
                case ScriptMap m -> {
                    out.writeInt(m.version);
                    nullableString(m.record);
                    SlotMap slots = m.entries;
                    out.writeInt(slots.slotCount());
                    for (int k = 0; k < slots.slotCount(); k++) {
                        boolean used = !slots.isFree(k);
                        out.writeBoolean(used);
                        if (used) {
                            value(slots.slotKey(k));
                            value(slots.slotValue(k));
                        }
                    }
                    freeSlots(slots);
                }
                case ScriptColl c -> {
                    out.writeByte(c.kind.ordinal());
                    out.writeInt(c.version);
                    if (c.set == null) {
                        out.writeInt(c.size());
                        for (Object v : c.items.subList(c.head, c.items.size())) value(v);
                        return;
                    }
                    out.writeInt(c.capacity);
                    out.writeInt(c.places());
                    for (int i = 0; i < c.places(); i++) {
                        out.writeBoolean(!c.set.isFree(i));
                        if (!c.set.isFree(i)) value(c.set.slotValue(i));
                    }
                    freeSlots(c.set);
                }
                case ScriptBuilder b -> text(b.text.toString());
                case Cell c -> value(c.value);
                case Linq.State st -> {
                    // 型の番号と項目（Linq.fields の順。基本の型はそのまま、配列は長さと中身、ほかは値）
                    out.writeInt(Linq.CLASSES.indexOf(st.getClass()));
                    for (java.lang.reflect.Field fd : Linq.fields(st.getClass())) {
                        Class<?> t = fd.getType();
                        Object v = get(fd, st);
                        if (t == int.class) {
                            out.writeInt((Integer) v);
                        } else if (t == boolean.class) {
                            out.writeBoolean((Boolean) v);
                        } else if (t == long.class) {
                            out.writeLong((Long) v);
                        } else if (t == double.class) {
                            out.writeDouble((Double) v);
                        } else if (t == int[].class) {
                            int[] a = (int[]) v;
                            out.writeInt(a == null ? -1 : a.length);
                            if (a != null) for (int x : a) out.writeInt(x);
                        } else if (t == Object[].class) {
                            Object[] a = (Object[]) v;
                            out.writeInt(a == null ? -1 : a.length);
                            if (a != null) for (Object x : a) value(x);
                        } else {
                            value(v);
                        }
                    }
                }
                case Closure c -> {
                    out.writeInt(c.proto.index);
                    out.writeInt(c.captures.length);
                    for (Cell cell : c.captures) value(cell);
                }
                case ScriptTask t -> {
                    out.writeLong(t.id);
                    out.writeByte(t.kind.ordinal());
                    out.writeByte(t.state.ordinal());
                    value(t.result);
                    value(t.error);
                    out.writeLong(t.deadline);
                    nullableString(t.hostKind);
                    nullableString(t.nativeKey);
                    out.writeLong(t.opId);
                    nullableString(t.payload);
                    out.writeInt(t.waiters.size());
                    for (Fiber w : t.waiters) out.writeLong(w.id);
                }
                case ScriptError e -> error(e);
                default -> throw new IllegalStateException(o.toString());
            }
        }

        private void freeSlots(SlotMap slots) throws IOException {
            List<Integer> free = slots.freeSlots();
            out.writeInt(free.size());
            for (int f : free) out.writeInt(f);
        }

        /** 文字列: UTF-8。サロゲートの片方だけを含むなら UTF-8 では戻せないので、UTF-16 の並びのまま書く。 */
        void text(String s) throws IOException {
            byte[] b = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            boolean exact = new String(b, java.nio.charset.StandardCharsets.UTF_8).equals(s);
            out.writeBoolean(exact);
            out.writeInt(exact ? b.length : s.length());
            if (exact) out.write(b);
            else out.writeChars(s);
        }

        void fiber(Fiber f) throws IOException {
            out.writeLong(f.id);
            value(f.task);
            out.writeByte(f.state.ordinal());
            value(f.waitingOn);
            out.writeBoolean(f.resumeValue != Values.UNSET);
            if (f.resumeValue != Values.UNSET) value(f.resumeValue);
            value(f.resumeError);
            out.writeLong(f.lastRunTick);
            out.writeInt(f.frames.size());
            for (Frame fr : f.frames) {
                switch (fr) {
                    case ScriptFrame sf when sf.filter != null -> {
                        // when の条件の枠: 関数と局所変数は catch のある枠と同じ
                        out.writeByte(3);
                        value(sf.filter.error());
                        out.writeInt(sf.filter.frame());
                        out.writeInt(sf.filter.handler());
                        out.writeInt(sf.pc);
                        out.writeInt(sf.sp);
                        for (int i = 0; i < sf.sp; i++) value(sf.stack[i]);
                    }
                    case ScriptFrame sf -> {
                        out.writeByte(0);
                        out.writeInt(sf.proto.index);
                        value(sf.closure);
                        out.writeInt(sf.pc);
                        out.writeInt(sf.locals.length);
                        for (Object v : sf.locals) value(v);
                        out.writeInt(sf.sp);
                        for (int i = 0; i < sf.sp; i++) value(sf.stack[i]);
                    }
                    case LinqFrame lq -> {
                        out.writeByte(2);
                        value(lq.run);
                    }
                    case LoopFrame lf -> {
                        out.writeByte(1);
                        out.writeByte(lf.kind.ordinal());
                        value(lf.source);
                        value(lf.function);
                        out.writeInt(lf.version);
                        out.writeInt(lf.index);
                        value(lf.out);
                        value(lf.current);
                        out.writeBoolean(lf.hasResult);
                        value(lf.result);
                    }
                }
            }
        }

        void nullableString(String s) throws IOException {
            out.writeBoolean(s != null);
            if (s != null) out.writeUTF(s);
        }

        void error(ScriptError e) throws IOException {
            out.writeUTF(e.code().name());
            nullableString(e.type);
            value(e.inner);
            out.writeInt(e.args().size());
            for (String a : e.args()) text(a);
            Span s = e.span();
            out.writeBoolean(s != null);
            if (s != null) {
                out.writeInt(s.start());
                out.writeInt(s.end());
            }
            nullableString(e.function());
            out.writeBoolean(e.reported);
        }

        void value(Object v) throws IOException {
            switch (v) {
                case null -> out.writeByte(V_NULL);
                case Boolean b -> out.writeByte(b ? V_TRUE : V_FALSE);
                case Integer i -> {
                    out.writeByte(V_INT);
                    out.writeInt(i);
                }
                case Double d -> {
                    out.writeByte(V_DOUBLE);
                    out.writeDouble(d);
                }
                case String s -> {
                    out.writeByte(V_STRING);
                    text(s);
                }
                case Character c -> {
                    out.writeByte(V_CHAR);
                    out.writeChar(c);
                }
                case HostValue h -> {
                    out.writeByte(V_HOST);
                    out.writeUTF(h.hostType());
                    out.writeUTF(h.hostId());
                }
                case Namespace n -> {
                    out.writeByte(V_NAMESPACE);
                    out.writeUTF(n.name());
                }
                case EnumValue e -> {
                    out.writeByte(V_ENUM);
                    out.writeUTF(e.type().name());
                    out.writeInt(e.value());
                }
                case ScriptTuple t -> {
                    // 変わらない値なので、参照にせず中身を書く
                    out.writeByte(t.pair ? V_PAIR : V_TUPLE);
                    if (!t.pair) out.writeInt(t.items.length);
                    for (Object x : t.items) value(x);
                }
                case Fiber.Unwinding u -> {
                    out.writeByte(V_UNWINDING);
                    value(u.error());
                    out.writeInt(u.frame());
                    out.writeInt(u.handler());
                }
                case MethodRef m -> {
                    out.writeByte(V_METHOD);
                    value(m.receiver());
                    out.writeUTF(m.name());
                }
                default -> {
                    if (v == Values.UNSET) {
                        out.writeByte(V_UNSET);
                        return;
                    }
                    Integer id = ids.get(v);
                    if (id == null) throw new SaveException("cannot save " + Values.typeName(v));
                    out.writeByte(V_REF);
                    out.writeInt(id);
                }
            }
        }
    }

    // ==================================================================
    // 復元
    // ==================================================================

    /** 実行内容とは別の理由で復元を拒む。 */
    private static final class RejectException extends Exception {
        final Reason reason;

        RejectException(Reason reason, String detail) {
            super(detail, null, false, false);
            this.reason = reason;
        }
    }

    static Result restore(CompiledProgram program, Natives natives, ScriptHost host, Limits limits, byte[] data) {
        byte[] raw = data.clone();
        if (data.length > limits.maxSnapshotBytes()) return new Rejected(Reason.TOO_LARGE, data.length + " bytes", raw);
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            if (data.length < 8 || in.readInt() != MAGIC) return new Rejected(Reason.NOT_A_SNAPSHOT, "bad magic", raw);
            int version = in.readInt();
            if (version != FORMAT_VERSION) {
                return new Rejected(Reason.FORMAT_VERSION, "format " + version + " (expected " + FORMAT_VERSION + ")", raw);
            }
            String id = in.readUTF();
            if (!id.equals(program.id())) {
                return new Rejected(Reason.PROGRAM_CHANGED, "saved for program " + id + ", current is " + program.id(), raw);
            }
            int len = in.readInt();
            if (len < 0 || len > data.length) return new Rejected(Reason.CORRUPT, "bad length", raw);
            byte[] payload = in.readNBytes(len);
            if (payload.length != len) return new Rejected(Reason.CORRUPT, "truncated", raw);
            long crc = in.readLong();
            CRC32 c = new CRC32();
            c.update(payload);
            if (c.getValue() != crc) return new Rejected(Reason.CORRUPT, "checksum mismatch", raw);
            ScriptInstance inst;
            try {
                inst = ScriptInstance.blank(program, natives, host, limits);
            } catch (ScriptInstance.LinkException e) {
                return new Rejected(Reason.LINK, e.getMessage(), raw);
            }
            new Reader(inst, payload).read();
            reattach(inst);
            return new Restored(inst);
        } catch (RejectException e) {
            return new Rejected(e.reason, e.getMessage(), raw);
        } catch (IOException | RuntimeException e) {
            return new Rejected(Reason.CORRUPT, e.getClass().getSimpleName() + ": " + e.getMessage(), raw);
        }
    }

    /** 結果を待っていた外部の処理を、ホストの判断で再接続・完了・中断する（結果の分からない要求を自動で再送しない）。 */
    private static void reattach(ScriptInstance inst) {
        for (ScriptTask t : new ArrayList<>(inst.hostOps.values())) {
            HostOp op = new HostOp(inst, t, inst.generation);
            ScriptHost.Pending decision;
            try {
                decision = inst.host().restorePending(new ScriptHost.RestoredOp(t.hostKind, t.payload, op));
            } catch (RuntimeException e) {
                decision = new ScriptHost.Interrupt();
            }
            switch (decision) {
                case ScriptHost.Reattach r -> {
                }
                case ScriptHost.Complete done -> {
                    inst.hostOps.remove(t.opId);
                    t.result = inst.natives().tagTaskResult(t.nativeKey, Values.fromJava(done.value()));
                    t.state = ScriptTask.State.DONE;
                    inst.wakeTask(t);
                }
                case ScriptHost.Interrupt i -> {
                    inst.hostOps.remove(t.opId);
                    t.state = ScriptTask.State.FAILED;
                    t.error = new ScriptError(RuntimeCode.TASK_INTERRUPTED, t.hostKind);
                    inst.wakeTask(t);
                }
            }
        }
    }

    private static final class Reader {
        final ScriptInstance inst;
        final CompiledProgram program;
        final DataInputStream in;
        final int total;
        Object[] heap;
        final Map<Long, Fiber> fibersById = new HashMap<>();
        final List<long[]> waiterLinks = new ArrayList<>(); // [heap index of task, fiber id]
        final BitSet[] boundaries;

        Reader(ScriptInstance inst, byte[] payload) {
            this.inst = inst;
            this.program = inst.program();
            this.in = new DataInputStream(new ByteArrayInputStream(payload));
            this.total = payload.length;
            this.boundaries = new BitSet[program.functions().size()];
        }

        void read() throws IOException, RejectException {
            inst.clock = in.readLong();
            inst.generation = in.readInt() + 1; // 復元で世代を変える（古い完了を捨てる）
            inst.nextFiberId = in.readLong();
            inst.nextTaskId = in.readLong();
            inst.nextOpId = in.readLong();
            inst.nextSubscriptionId = in.readLong();
            inst.rng = in.readLong();
            inst.started = in.readBoolean();
            int moduleLen = in.readInt();
            if (moduleLen != inst.module.length) throw corrupt("module size");
            // 値は heap を読んだ後で埋める（一番外側の値も参照を含むため、2 度に分けて読む）
            List<Object> moduleRaw = new ArrayList<>();
            for (int i = 0; i < moduleLen; i++) moduleRaw.add(rawValue());
            int count = in.readInt();
            if (count < 0 || count > inst.limits().maxSnapshotObjects()) throw new RejectException(Reason.TOO_LARGE, count + " values");
            if (count > total) throw corrupt("value count");
            heap = new Object[count];
            int[] kinds = new int[count];
            for (int i = 0; i < count; i++) {
                kinds[i] = in.readByte();
                heap[i] = switch (kinds[i]) {
                    case H_ARRAY -> new ScriptArray();
                    case H_MAP -> new ScriptMap();
                    case H_CELL -> new Cell(Values.UNSET);
                    case H_CLOSURE -> null; // 命令列が要るので中身を読むときに作る
                    case H_TASK -> null;
                    case H_VIEW -> null; // 辞書を解決してから作る
                    case H_LINQ -> null; // 型の番号を読んでから作る
                    case H_ERROR -> null;
                    case H_COLL -> null; // 種類を読んでから作る
                    case H_BUILDER -> null;
                    default -> throw corrupt("value kind " + kinds[i]);
                };
            }
            // 関数とタスクは他の値から参照されるので、先に殻を作る
            List<Object[]> deferredClosures = new ArrayList<>();
            List<Object[]> deferredViews = new ArrayList<>();
            List<Object[]> deferredLinq = new ArrayList<>();
            List<Object[]> deferredErrors = new ArrayList<>(); // [タスクか例外, その誤り（InnerException）の参照]
            for (int i = 0; i < count; i++) {
                switch (kinds[i]) {
                    case H_ARRAY -> {
                        ScriptArray a = (ScriptArray) heap[i];
                        a.version = in.readInt();
                        int n = size();
                        for (int k = 0; k < n; k++) a.items.add(rawValue());
                    }
                    case H_VIEW -> deferredViews.add(new Object[]{i, rawValue(), enumAt(ScriptView.Kind.values(), in.readByte())});
                    case H_LINQ -> {
                        Linq.State st = newLinqState(in.readInt());
                        List<java.lang.reflect.Field> fs = Linq.fields(st.getClass());
                        Object[] raw = new Object[fs.size()];
                        for (int k = 0; k < raw.length; k++) {
                            Class<?> t = fs.get(k).getType();
                            if (t == int.class) {
                                raw[k] = in.readInt();
                            } else if (t == boolean.class) {
                                raw[k] = in.readBoolean();
                            } else if (t == long.class) {
                                raw[k] = in.readLong();
                            } else if (t == double.class) {
                                raw[k] = in.readDouble();
                            } else if (t == int[].class) {
                                int n = in.readInt();
                                if (n < -1 || n > total) throw corrupt("LINQ array");
                                int[] a = n < 0 ? null : new int[n];
                                for (int x = 0; x < n; x++) a[x] = in.readInt();
                                raw[k] = a;
                            } else if (t == Object[].class) {
                                int n = in.readInt();
                                if (n < -1 || n > total) throw corrupt("LINQ array");
                                Object[] a = n < 0 ? null : new Object[n];
                                for (int x = 0; x < n; x++) a[x] = rawValue();
                                raw[k] = new LinqArray(a);
                            } else {
                                raw[k] = rawValue();
                            }
                        }
                        heap[i] = st;
                        deferredLinq.add(new Object[]{st, raw});
                    }
                    case H_MAP -> {
                        ScriptMap m = (ScriptMap) heap[i];
                        m.version = in.readInt();
                        m.record = nullableString();
                        int n = size();
                        int freeCount = 0;
                        for (int k = 0; k < n; k++) {
                            if (in.readBoolean()) {
                                Object key = rawValue();
                                // 鍵は数・文字列・bool・enum と、それらのタプルだけ（参照の解決をしないので、参照や重なりは壊れた保存）
                                if (!ScriptTuple.isKey(key) || m.entries.containsKey(key)) {
                                    throw corrupt("dictionary key");
                                }
                                m.entries.restoreSlot(key, rawValue());
                            } else {
                                m.entries.restoreSlot(null, null);
                                freeCount++;
                            }
                        }
                        freeSlots(m.entries, freeCount);
                    }
                    case H_COLL -> {
                        ScriptColl c = new ScriptColl(enumAt(com.nishiyu.lunex.script.lang.types.Type.Coll.Kind.values(), in.readByte()));
                        c.version = in.readInt();
                        heap[i] = c;
                        if (c.set == null) {
                            int n = size();
                            for (int k = 0; k < n; k++) c.items.add(rawValue());
                        } else {
                            c.capacity = in.readInt();
                            int n = size();
                            if (c.capacity < n) throw corrupt("set capacity");
                            int freeCount = 0;
                            for (int k = 0; k < n; k++) {
                                if (in.readBoolean()) {
                                    Object v = rawValue();
                                    if (v != null && !ScriptTuple.isKey(v) || c.contains(v)) throw corrupt("set element");
                                    c.set.restoreSlot(ScriptColl.toKey(v), v);
                                } else {
                                    c.set.restoreSlot(null, null);
                                    freeCount++;
                                }
                            }
                            freeSlots(c.set, freeCount);
                        }
                    }
                    case H_BUILDER -> heap[i] = new ScriptBuilder(text());
                    case H_CELL -> ((Cell) heap[i]).value = rawValue();
                    case H_CLOSURE -> {
                        int proto = in.readInt();
                        if (proto < 0 || proto >= program.functions().size()) throw corrupt("function " + proto);
                        FunctionProto p = program.function(proto);
                        int n = size();
                        if (n != p.captureCount) throw corrupt("capture count");
                        Object[] caps = new Object[n];
                        for (int k = 0; k < n; k++) caps[k] = rawValue();
                        Closure cl = new Closure(p, new Cell[n]);
                        heap[i] = cl;
                        deferredClosures.add(new Object[]{cl, caps});
                    }
                    case H_TASK -> {
                        long id = in.readLong();
                        ScriptTask.Kind kind = enumAt(ScriptTask.Kind.values(), in.readByte());
                        ScriptTask t = new ScriptTask(id, kind);
                        t.state = enumAt(ScriptTask.State.values(), in.readByte());
                        t.result = rawValue();
                        deferredErrors.add(new Object[]{t, rawValue()});
                        t.deadline = in.readLong();
                        t.hostKind = nullableString();
                        t.nativeKey = nullableString();
                        t.opId = in.readLong();
                        t.payload = nullableString();
                        int n = size();
                        for (int k = 0; k < n; k++) waiterLinks.add(new long[]{i, in.readLong()});
                        heap[i] = t;
                    }
                    case H_ERROR -> {
                        RuntimeCode code;
                        try {
                            code = RuntimeCode.valueOf(in.readUTF());
                        } catch (IllegalArgumentException e) {
                            throw corrupt("error code");
                        }
                        String type = nullableString();
                        Object inner = rawValue();
                        ScriptError e = error(code).as(type);
                        if (code == RuntimeCode.EXCEPTION && e.args().size() != 2) throw corrupt("exception");
                        heap[i] = e;
                        deferredErrors.add(new Object[]{e, inner});
                    }
                    default -> throw corrupt("value kind");
                }
            }
            for (Object[] d : deferredErrors) {
                if (d[0] instanceof ScriptTask t) t.error = errorRef(d[1]);
                else ((ScriptError) d[0]).inner = errorRef(d[1]);
            }
            // 辞書の Keys・Values は辞書を指すだけなので、ほかの参照より先に作る
            for (Object[] d : deferredViews) {
                if (!(d[1] instanceof Ref r) || r.id() < 0 || r.id() >= count || !(heap[r.id()] instanceof ScriptMap m)) {
                    throw corrupt("view source");
                }
                heap[(Integer) d[0]] = new ScriptView(m, (ScriptView.Kind) d[2]);
            }
            // 参照を解決する
            for (int i = 0; i < count; i++) {
                switch (heap[i]) {
                    case ScriptArray a -> a.items.replaceAll(this::resolve);
                    // 置き場所と空きの順を保つため、値だけをその場で解決する（鍵は数・文字列・bool・enum とそれらのタプルだけで、参照を持たない）
                    case ScriptMap m -> m.entries.replaceValues(this::resolve);
                    case Cell c -> c.value = resolve(c.value);
                    case ScriptColl c when c.items != null -> c.items.replaceAll(this::resolve);
                    case ScriptTask t -> t.result = resolve(t.result);
                    default -> {
                    }
                }
            }
            for (Object[] d : deferredClosures) {
                Closure cl = (Closure) d[0];
                Object[] caps = (Object[]) d[1];
                for (int k = 0; k < caps.length; k++) {
                    if (!(resolve(caps[k]) instanceof Cell cell)) throw corrupt("capture is not a cell");
                    cl.captures[k] = cell;
                }
            }
            // LINQ の状態の項目を埋める（型が合わなければ壊れた保存）
            for (Object[] d : deferredLinq) {
                Linq.State st = (Linq.State) d[0];
                Object[] raw = (Object[]) d[1];
                List<java.lang.reflect.Field> fs = Linq.fields(st.getClass());
                for (int k = 0; k < raw.length; k++) {
                    Object v = raw[k];
                    if (v instanceof LinqArray(Object[] a)) {
                        if (a != null) for (int x = 0; x < a.length; x++) a[x] = resolve(a[x]);
                        v = a;
                    } else if (!(v instanceof int[])) {
                        v = resolve(v);
                    }
                    try {
                        fs.get(k).set(st, v);
                    } catch (IllegalArgumentException | IllegalAccessException e) {
                        throw corrupt("LINQ state " + st.getClass().getSimpleName() + "." + fs.get(k).getName());
                    }
                }
            }
            for (int i = 0; i < moduleLen; i++) inst.module[i] = resolve(moduleRaw.get(i));
            // タスク
            int fibers = size();
            for (int i = 0; i < fibers; i++) {
                Fiber f = fiber();
                inst.fibers.put(f.id, f);
                fibersById.put(f.id, f);
            }
            if (inst.fibers.size() > inst.limits().maxTasks()) throw new RejectException(Reason.TOO_LARGE, inst.fibers.size() + " tasks");
            for (long[] link : waiterLinks) {
                Fiber w = fibersById.get(link[1]);
                if (w == null) throw corrupt("waiter " + link[1]);
                ((ScriptTask) heap[(int) link[0]]).waiters.add(w);
            }
            int ready = size();
            for (int i = 0; i < ready; i++) {
                Fiber f = fibersById.get(in.readLong());
                if (f == null || f.state != Fiber.State.READY) throw corrupt("ready task");
                inst.ready.add(f);
            }
            for (Fiber f : fibersById.values()) {
                if (f.state == Fiber.State.READY && !inst.ready.contains(f)) throw corrupt("ready task not queued");
                if (f.state == Fiber.State.WAITING && (f.waitingOn == null || !f.waitingOn.waiters.contains(f))) throw corrupt("waiting task");
            }
            // 時間待ちと外部の処理の待ち
            for (Object o : heap) {
                if (o instanceof ScriptTask t && t.state == ScriptTask.State.PENDING) {
                    if (t.kind == ScriptTask.Kind.TIMER) inst.timers.add(t);
                    else if (t.kind == ScriptTask.Kind.HOST) inst.hostOps.put(t.opId, t);
                }
            }
            // 購読と受け付け待ちのイベント
            int subs = size();
            for (int i = 0; i < subs; i++) {
                long id = in.readLong();
                String event = in.readUTF();
                Object fn = resolve(rawValue());
                if (!(fn instanceof Closure) && !(fn instanceof MethodRef)) throw corrupt("subscription");
                inst.subscriptions.add(new ScriptInstance.Subscription(id, event, fn));
            }
            int events = size();
            for (int i = 0; i < events; i++) {
                String event = in.readUTF();
                int n = size();
                Object[] args = new Object[n];
                for (int k = 0; k < n; k++) args[k] = resolve(rawValue());
                inst.restoreIntake(new ScriptInstance.EventIntake(event, args));
            }
            int pins = size();
            if (pins > inst.limits().maxTasks()) throw corrupt("pin count");
            for (int i = 0; i < pins; i++) {
                String tag = in.readUTF();
                inst.pins.add(new ScriptInstance.Pin(tag, resolve(rawValue())));
            }
            inst.line.append(text());
            if (in.available() != 0) throw corrupt("trailing data");
        }

        Fiber fiber() throws IOException, RejectException {
            long id = in.readLong();
            if (!(resolve(rawValue()) instanceof ScriptTask task)) throw corrupt("fiber task");
            Fiber f = new Fiber(id, task);
            f.state = enumAt(Fiber.State.values(), in.readByte());
            if (f.state == Fiber.State.DONE) throw corrupt("finished task saved");
            Object waiting = resolve(rawValue());
            f.waitingOn = waiting instanceof ScriptTask t ? t : null;
            if (in.readBoolean()) f.resumeValue = resolve(rawValue());
            f.resumeError = errorRef(rawValue());
            f.lastRunTick = in.readLong();
            int frames = size();
            if (frames == 0 || frames > inst.limits().maxFrames()) throw corrupt("frame count");
            for (int i = 0; i < frames; i++) {
                int tag = in.readByte();
                if (tag == 0) {
                    int proto = in.readInt();
                    if (proto < 0 || proto >= program.functions().size()) throw corrupt("function " + proto);
                    FunctionProto p = program.function(proto);
                    Object cl = resolve(rawValue());
                    if (!(cl instanceof Closure closure) || closure.proto != p) throw corrupt("frame closure");
                    int pc = in.readInt();
                    if (!isBoundary(p, pc)) throw corrupt("instruction position " + pc + " in " + p.name);
                    int nLocals = size();
                    if (nLocals != Math.max(p.localCount, p.paramCount)) throw corrupt("locals");
                    Object[] locals = new Object[nLocals];
                    for (int k = 0; k < nLocals; k++) locals[k] = resolve(rawValue());
                    ScriptFrame sf = new ScriptFrame(p, closure, locals);
                    sf.pc = pc;
                    int sp = size();
                    for (int k = 0; k < sp; k++) sf.push(resolve(rawValue()));
                    f.frames.add(sf);
                } else if (tag == 1) {
                    LoopFrame.Kind kind = enumAt(LoopFrame.Kind.values(), in.readByte());
                    if (!(resolve(rawValue()) instanceof ScriptArray source)) throw corrupt("loop source");
                    Object fn = resolve(rawValue());
                    int version = in.readInt();
                    int index = in.readInt();
                    Object out = resolve(rawValue());
                    LoopFrame lf = new LoopFrame(kind, source, fn, version, index, out instanceof ScriptArray a ? a : null);
                    lf.current = resolve(rawValue());
                    lf.hasResult = in.readBoolean();
                    lf.result = resolve(rawValue());
                    if (i == 0) throw corrupt("loop frame without caller");
                    f.frames.add(lf);
                } else if (tag == 2) {
                    if (!(resolve(rawValue()) instanceof Linq.Run run) || run.co == null) throw corrupt("LINQ frame");
                    if (i == 0) throw corrupt("LINQ frame without caller");
                    f.frames.add(new LinqFrame(run));
                } else if (tag == 3) {
                    ScriptError error = errorRef(rawValue());
                    int target = in.readInt();
                    int handler = in.readInt();
                    if (error == null || !isHandler(f, target, handler, false)) throw corrupt("filter");
                    ScriptFrame owner = (ScriptFrame) f.frames.get(target);
                    ScriptFrame sf = new ScriptFrame(owner.proto, owner.closure, owner.locals);
                    sf.filter = new Fiber.Filter(error, target, handler);
                    sf.pc = in.readInt();
                    if (!isBoundary(sf.proto, sf.pc)) throw corrupt("instruction position " + sf.pc + " in " + sf.proto.name);
                    int sp = size();
                    for (int k = 0; k < sp; k++) sf.push(resolve(rawValue()));
                    f.frames.add(sf);
                } else {
                    throw corrupt("frame tag " + tag);
                }
            }
            for (int i = 0; i < frames; i++) {
                if (!(f.frames.get(i) instanceof ScriptFrame sf) || sf.filter != null) continue;
                for (Object v : sf.locals) {
                    if (!(v instanceof Fiber.Unwinding u)) continue;
                    boolean toFilter = u.frame() >= 0 && u.frame() < i && u.handler() == -1
                            && f.frames.get(u.frame()) instanceof ScriptFrame t && t.filter != null;
                    boolean uncaught = u.frame() == -1 && u.handler() == -1;
                    if (u.frame() > i || !toFilter && !uncaught && !isHandler(f, u.frame(), u.handler(), true)) throw corrupt("unwinding");
                }
            }
            return f;
        }

        /** {@code frame} の枠に {@code handler} 番目の catch（{@code finallyToo} なら、中で await する finally も）があるか。 */
        static boolean isHandler(Fiber f, int frame, int handler, boolean finallyToo) {
            return frame >= 0 && frame < f.frames.size() && f.frames.get(frame) instanceof ScriptFrame t && t.filter == null
                    && handler >= 0 && handler < t.proto.handlers.size() && (!t.proto.handlers.get(handler).isFinally() || finallyToo && t.proto.handlers.get(handler).awaits());
        }

        ScriptError errorRef(Object raw) throws RejectException {
            if (raw == null) return null;
            if (raw instanceof Ref && resolve(raw) instanceof ScriptError e) return e;
            throw corrupt("error reference");
        }

        /** 読んだ LINQ の配列の項目（{@code int[]} と分ける）。 */
        record LinqArray(Object[] items) {
        }

        static Linq.State newLinqState(int index) throws RejectException {
            if (index < 0 || index >= Linq.CLASSES.size()) throw corrupt("LINQ kind " + index);
            try {
                return Linq.CLASSES.get(index).getDeclaredConstructor().newInstance();
            } catch (ReflectiveOperationException e) {
                throw corrupt("LINQ kind " + index);
            }
        }

        /** {@code pc} が命令の先頭か。 */
        boolean isBoundary(FunctionProto p, int pc) {
            BitSet b = boundaries[p.index];
            if (b == null) {
                b = new BitSet(p.code.length);
                for (int i = 0; i < p.code.length; i += Op.length(p.code, i)) b.set(i);
                boundaries[p.index] = b;
            }
            return pc >= 0 && pc < p.code.length && b.get(pc);
        }

        int size() throws IOException, RejectException {
            int n = in.readInt();
            if (n < 0 || n > total) throw corrupt("size " + n);
            return n;
        }

        static <E> E enumAt(E[] values, int ordinal) throws RejectException {
            if (ordinal < 0 || ordinal >= values.length) throw corrupt("enum " + ordinal);
            return values[ordinal];
        }

        String nullableString() throws IOException {
            return in.readBoolean() ? in.readUTF() : null;
        }

        ScriptError error(RuntimeCode code) throws IOException, RejectException {
            int n = size();
            Object[] args = new Object[n];
            for (int i = 0; i < n; i++) args[i] = text();
            ScriptError e = new ScriptError(code, args);
            Span span = null;
            if (in.readBoolean()) {
                int start = in.readInt();
                int end = in.readInt();
                if (start < 0 || end < start) throw corrupt("span");
                span = new Span(start, end);
            }
            e.restoreLocation(span, nullableString());
            e.reported = in.readBoolean();
            return e;
        }

        /** 空きの順（空いている置き場所の並べ替えになっていること）。 */
        private void freeSlots(SlotMap slots, int count) throws IOException, RejectException {
            int f = size();
            if (f != count) throw corrupt("free slots");
            List<Integer> order = new ArrayList<>(f);
            java.util.Set<Integer> seen = new java.util.HashSet<>();
            for (int k = 0; k < f; k++) {
                int slot = in.readInt();
                if (slot < 0 || slot >= slots.slotCount() || !slots.isFree(slot) || !seen.add(slot)) throw corrupt("free slot " + slot);
                order.add(slot);
            }
            slots.restoreFree(order);
        }

        /** {@link Writer#text}。 */
        private String text() throws IOException, RejectException {
            boolean utf8 = in.readBoolean();
            int n = size();
            if (utf8) return new String(in.readNBytes(n), java.nio.charset.StandardCharsets.UTF_8);
            char[] c = new char[n];
            for (int i = 0; i < n; i++) c[i] = in.readChar();
            return new String(c);
        }

        /** 参照は {@link Ref} のまま読む（全部読んだ後で {@link #resolve} する）。 */
        record Ref(int id) {
        }

        int tupleDepth;

        ScriptTuple rawTuple(int n, boolean pair) throws IOException, RejectException {
            if (++tupleDepth > MAX_TUPLE_DEPTH) throw corrupt("tuple nesting");
            Object[] items = new Object[n];
            for (int i = 0; i < n; i++) items[i] = rawValue();
            tupleDepth--;
            return new ScriptTuple(items, pair);
        }

        Object rawValue() throws IOException, RejectException {
            int tag = in.readByte();
            return switch (tag) {
                case V_NULL -> null;
                case V_FALSE -> Boolean.FALSE;
                case V_TRUE -> Boolean.TRUE;
                case V_INT -> in.readInt();
                case V_DOUBLE -> in.readDouble();
                case V_STRING -> {
                    String s = text();
                    if (s.length() > inst.limits().maxStringLength() * 4L) throw new RejectException(Reason.TOO_LARGE, "string"); // ホストの渡した長い文字列も戻せるように、上限より緩く見る
                    yield s;
                }
                case V_CHAR -> in.readChar();
                case V_REF -> {
                    int id = in.readInt();
                    if (heap != null && (id < 0 || id >= heap.length)) throw corrupt("reference " + id);
                    yield new Ref(id);
                }
                case V_UNSET -> Values.UNSET;
                case V_HOST -> {
                    String type = in.readUTF();
                    String hid = in.readUTF();
                    HostValue h = type.equals(StandardRandom.TYPE) && hid.equals(StandardRandom.SHARED.hostId())
                            ? StandardRandom.SHARED : inst.host().resolve(type, hid);
                    if (h == null) throw new RejectException(Reason.UNRESOLVED_REFERENCE, type + " " + hid);
                    yield h;
                }
                case V_NAMESPACE -> new Namespace(in.readUTF());
                case V_ENUM -> {
                    // プログラムで宣言した enum、なければ宣言（台帳）の enum。名前で引く（項目と値はプログラムの ID が保証する）
                    String type = in.readUTF();
                    int value = in.readInt();
                    com.nishiyu.lunex.script.lang.types.Type.EnumType et = program.enumType(type);
                    if (et == null && inst.natives().declarations().namedTypes().get(type)
                            instanceof com.nishiyu.lunex.script.lang.types.Type.EnumType d) {
                        et = d;
                    }
                    if (et == null) throw new RejectException(Reason.UNRESOLVED_REFERENCE, "enum " + type);
                    yield new EnumValue(et, value);
                }
                case V_TUPLE -> {
                    int n = size();
                    if (n < 2) throw corrupt("tuple size " + n);
                    yield rawTuple(n, false);
                }
                case V_PAIR -> rawTuple(2, true);
                case V_UNWINDING -> {
                    Object error = rawValue();
                    yield new UnwindingPending(error, in.readInt(), in.readInt());
                }
                case V_METHOD -> {
                    Object recv = rawValue();
                    yield new MethodRefPending(recv, in.readUTF());
                }
                default -> throw corrupt("value tag " + tag);
            };
        }

        /** 受け手に参照を含む {@link MethodRef}（解決は後）。 */
        record MethodRefPending(Object receiver, String name) {
        }

        record UnwindingPending(Object error, int frame, int handler) {
        }

        Object resolve(Object v) {
            if (v instanceof UnwindingPending u) {
                if (!(resolve(u.error()) instanceof ScriptError e)) throw new IllegalStateException("bad unwinding");
                return new Fiber.Unwinding(e, u.frame(), u.handler());
            }
            if (v instanceof Ref r) {
                if (r.id() < 0 || r.id() >= heap.length || heap[r.id()] == null) throw new IllegalStateException("bad reference " + r.id());
                return heap[r.id()];
            }
            if (v instanceof ScriptTuple t) {
                Object[] items = new Object[t.items.length];
                for (int i = 0; i < items.length; i++) items[i] = resolve(t.items[i]);
                return new ScriptTuple(items, t.pair);
            }
            if (v instanceof MethodRefPending m) return new MethodRef(resolve(m.receiver()), m.name());
            return v;
        }

        static RejectException corrupt(String what) {
            return new RejectException(Reason.CORRUPT, what);
        }
    }

    /** 試験用: 中身を 1 バイト変える（壊れたデータの検出を確かめる）。 */
    static byte[] flipByte(byte[] data, int at) {
        byte[] copy = Arrays.copyOf(data, data.length);
        copy[at] ^= 0x5A;
        return copy;
    }
}
