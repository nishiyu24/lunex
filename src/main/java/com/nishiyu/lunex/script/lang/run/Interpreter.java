package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.compile.FunctionProto;
import com.nishiyu.lunex.script.lang.compile.Op;
import com.nishiyu.lunex.script.lang.run.Fiber.Frame;
import com.nishiyu.lunex.script.lang.run.Fiber.LinqFrame;
import com.nishiyu.lunex.script.lang.run.Fiber.LoopFrame;
import com.nishiyu.lunex.script.lang.run.Fiber.ScriptFrame;
import com.nishiyu.lunex.script.lang.run.Fiber.Unwinding;
import com.nishiyu.lunex.script.lang.types.Exceptions;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 命令列の実行器（PL-2）。1 個体（{@link ScriptInstance}）に 1 つ。
 *
 * <ul>
 *   <li>命令 1 個で予算を 1 使う。ホストの関数は宣言した費用を使い、量に応じた処理は {@link NativeCall#charge} で足す。
 *       予算が尽きたらその命令の手前で止め、次の tick に続きから動かす（状態はすべて {@link Fiber} のデータ）</li>
 *   <li>{@code async} 関数の呼び出しは、C# と同じく最初の未完了の {@code await} まで呼び出し元の中で動かし、{@code Task} を返す</li>
 *   <li>.NET の例外に当たる誤りは、枠を上から調べて受ける catch を探し（{@link #raise}）、その間の finally を動かしてから移る。受ける所がなければ
 *       タスクを失敗にし、{@code await} で待っている側へ伝える。だれも待っていなければ 1 度だけホストへ通知する（PC-6g）</li>
 * </ul>
 */
final class Interpreter {

    /** 命令数の予算。 */
    static final class Budget {
        long remaining;

        Budget(long remaining) {
            this.remaining = remaining;
        }
    }

    enum Outcome { DONE, WAITING, PREEMPTED, SPAWN }

    /** 呼び出しで枠を積んだ（結果は後で届く）。 */
    private static final Object PUSHED = new Object();
    /** async 関数のタスクを作った（{@link Fiber#spawned}。呼び出し元の中で始める）。 */
    private static final Object SPAWNED = new Object();

    private final ScriptInstance inst;
    private final CompiledProgram program;
    private final Natives natives;
    private final Limits limits;
    private Budget budget;

    Interpreter(ScriptInstance inst) {
        this.inst = inst;
        this.program = inst.program();
        this.natives = inst.natives();
        this.limits = inst.limits();
    }

    // ==================================================================
    // タスクを進める
    // ==================================================================

    /** タスクを、完了・待ち・予算切れまで進める（途中で同期的に始めた async 関数も含む）。 */
    void run(Fiber start, Budget b) {
        Budget saved = budget;
        budget = b;
        try {
            Fiber f = start;
            while (true) {
                Outcome o = step(f, b);
                if (inst.isStopped()) return;
                if (o == Outcome.SPAWN) {
                    Fiber child = f.spawned;
                    f.spawned = null;
                    child.returnTo = f;
                    child.lastRunTick = inst.clock(); // 呼び出し元の予算で動くので、この tick にもう一度は動かさない
                    f = child;
                    continue;
                }
                if (o == Outcome.PREEMPTED) {
                    // 呼び出し元へは Task を返し、両方を次の tick に回す（中から先に）
                    while (f.returnTo != null) {
                        Fiber p = f.returnTo;
                        f.returnTo = null;
                        inst.makeReady(f);
                        deliver(p, f.task);
                        f = p;
                    }
                    if (f.sync) fail(f, new ScriptError(RuntimeCode.SYNC_BUDGET, limits.syncBudget()));
                    else inst.makeReady(f);
                    return;
                }
                if (f.returnTo == null) return;
                Fiber p = f.returnTo;
                f.returnTo = null;
                deliver(p, f.task);
                f = p;
            }
        } finally {
            budget = saved;
        }
    }

    private Outcome step(Fiber f, Budget b) {
        if (f.resumeError != null) {
            ScriptError e = f.resumeError;
            f.resumeError = null;
            Outcome o = raise(f, at(e, f));
            if (o != null) return o;
        }
        if (f.resumeValue != Values.UNSET) {
            Object v = f.resumeValue;
            f.resumeValue = Values.UNSET;
            deliver(f, v);
        }
        while (true) {
            // ホストの関数が自分の実行状態を止めた（stop がタスクの枠を消す）。続けずに終える
            if (f.frames.isEmpty() || inst.isStopped()) return Outcome.DONE;
            Frame top = f.top();
            if (b.remaining <= 0 && safePoint(top)) return Outcome.PREEMPTED;
            b.remaining--;
            if (top instanceof LinqFrame lq) {
                try {
                    Object r = advanceLinq(f, lq);
                    if (r == SPAWNED) return Outcome.SPAWN;
                } catch (ScriptError e) {
                    Outcome o = raise(f, lq.run.target != null ? atCurrent(e, f) : at(e, f));
                    if (o != null) return o;
                } catch (RuntimeException e) {
                    Outcome o = raise(f, lq.run.target != null ? atCurrent(internal(e), f) : at(internal(e), f));
                    if (o != null) return o;
                }
                continue;
            }
            if (top instanceof LoopFrame lf) {
                try {
                    Object r = advanceLoop(f, lf);
                    if (r == SPAWNED) return Outcome.SPAWN;
                } catch (ScriptError e) {
                    Outcome o = raise(f, at(e, f));
                    if (o != null) return o;
                } catch (RuntimeException e) {
                    Outcome o = raise(f, at(internal(e), f));
                    if (o != null) return o;
                }
                continue;
            }
            ScriptFrame fr = (ScriptFrame) top;
            int pc = fr.pc;
            try {
                Outcome o = exec(f, fr, pc);
                if (o != null) return o;
            } catch (ScriptError e) {
                fr.pc = pc + Op.length(fr.proto.code, pc); // どの枠でも「次の命令」を指すようにする
                Outcome o = raise(f, e.at(fr.proto.spanAt(pc), fr.proto.name));
                if (o != null) return o;
            } catch (RuntimeException e) {
                fr.pc = pc + Op.length(fr.proto.code, pc);
                Outcome o = raise(f, internal(e).at(fr.proto.spanAt(pc), fr.proto.name));
                if (o != null) return o;
            }
        }
    }

    // ---- 例外（PC-6g） ----

    /**
     * 誤りを受ける所を探す。C# と同じ 2 段階で、まず枠を上から調べて型と {@code when} の合う catch を決め（この間は何も片付けない）、
     * 決まってから間の finally を動かして移る。続けて動かすなら null、タスクが終われば {@link Outcome#DONE}。
     *
     * <p>枠の {@code pc} は「次の命令」を指すので、誤りの起きた命令は {@code pc - 1} を含む命令。foreach が LINQ の次の要素を読んでいる枠だけは
     * その命令を指しているが、foreach の前の命令も同じ try の中にある。
     */
    private Outcome raise(Fiber f, ScriptError e) {
        if (e.exceptionType() == null) return giveUp(f, e);
        return search(f, e, f.frames.size() - 1, 0);
    }

    /** 上限の超過・ホストの内部の失敗など: catch も finally も動かさずにタスクを失敗にする。 */
    private Outcome giveUp(Fiber f, ScriptError e) {
        fail(f, e);
        return Outcome.DONE;
    }

    /** 1 段目: 枠 {@code frame} の {@code from} 番目から、受ける catch を探す。 */
    private Outcome search(Fiber f, ScriptError e, int frame, int from) {
        for (int i = frame; i >= 0; i--, from = 0) {
            charge(1);
            if (!(f.frames.get(i) instanceof ScriptFrame fr)) continue;
            // when の条件の中で受けられなかった誤りは、条件が false だったことにする（C# と同じ）
            if (fr.filter != null) return unwind(f, new Unwinding(e, i, -1));
            List<FunctionProto.Handler> handlers = fr.proto.handlers;
            for (int h = from; h < handlers.size(); h++) {
                FunctionProto.Handler c = handlers.get(h);
                if (!c.covers(fr.pc - 1)) continue;
                if (c.awaits()) return unwind(f, new Unwinding(e, i, h)); // ここまで巻き戻して finally を動かし、その後で探し直す
                if (c.isFinally() || !Exceptions.isA(e.exceptionType(), c.type())) continue;
                if (c.filter() < 0) return unwind(f, new Unwinding(e, i, h));
                if (f.frames.size() >= limits.maxFrames()) return giveUp(f, at(new ScriptError(RuntimeCode.RECURSION_LIMIT, limits.maxFrames()), f));
                ScriptFrame filter = new ScriptFrame(fr.proto, fr.closure, fr.locals);
                filter.filter = new Fiber.Filter(e, i, h);
                filter.pc = c.filter();
                filter.push(e);
                f.frames.add(filter);
                return null;
            }
        }
        return unwind(f, new Unwinding(e, -1, -1));
    }

    /** 2 段目: 決めた catch の枠まで枠を捨てる。間に finally があれば先に動かし、その終わり（{@link Op#END_FINALLY}）から続ける。 */
    private Outcome unwind(Fiber f, Unwinding u) {
        while (true) {
            charge(1);
            int i = f.frames.size() - 1;
            if (f.frames.get(i) instanceof ScriptFrame fr) {
                if (i == u.frame() && u.handler() < 0) {
                    Fiber.Filter filter = fr.filter;
                    f.frames.remove(i);
                    return search(f, filter.error(), filter.frame(), filter.handler() + 1);
                }
                List<FunctionProto.Handler> handlers = fr.proto.handlers;
                int end = i == u.frame() ? u.handler() : handlers.size();
                for (int h = 0; h < end; h++) {
                    FunctionProto.Handler c = handlers.get(h);
                    if (!c.isFinally() || !c.covers(fr.pc - 1)) continue;
                    fr.clearStack();
                    fr.locals[c.slot()] = u;
                    fr.pc = c.target();
                    return null;
                }
                if (i == u.frame()) {
                    FunctionProto.Handler c = handlers.get(u.handler());
                    fr.clearStack();
                    if (c.isFinally()) fr.locals[c.slot()] = u;
                    else fr.push(u.error());
                    fr.pc = c.target();
                    return null;
                }
            }
            f.frames.remove(i);
            if (f.frames.isEmpty()) return giveUp(f, u.error());
        }
    }

    /**
     * 止めてよい位置か。ループの戻り（後ろへの分岐）と関数の呼び出しの手前、配列の関数の次の要素の手前だけで止める。
     * 間の直線のコードは割り込まれないので、{@code counter++} のような読んで書く式が他のタスクと混ざらない。
     * 直線のコードは命令列の長さで抑えられるので、予算を超えるのは関数 1 つの長さまで。
     */
    private static boolean safePoint(Frame top) {
        if (!(top instanceof ScriptFrame fr)) return true;
        int[] code = fr.proto.code;
        int pc = fr.pc;
        return switch (code[pc]) {
            case Op.CALL, Op.CALL_METHOD, Op.CALL_MODULE -> true;
            case Op.JUMP, Op.JUMP_IF_FALSE, Op.JUMP_IF_TRUE, Op.JUMP_IF_NULL, Op.JUMP_IF_NOT_NULL -> code[pc + 1] <= pc;
            default -> false;
        };
    }

    /** 配列の関数の枠で起きた誤りの位置は、呼び出した命令。 */
    private static ScriptError at(ScriptError e, Fiber f) {
        for (int i = f.frames.size() - 1; i >= 0; i--) {
            if (f.frames.get(i) instanceof ScriptFrame sf) return e.at(sf.proto.spanAt(Math.max(0, sf.pc - 1)), sf.proto.name);
        }
        return e;
    }

    /** foreach の次の要素を読む LINQ の枠で起きた誤りの位置は、foreach の命令（まだ進めていない）。 */
    private static ScriptError atCurrent(ScriptError e, Fiber f) {
        for (int i = f.frames.size() - 1; i >= 0; i--) {
            if (f.frames.get(i) instanceof ScriptFrame sf) return e.at(sf.proto.spanAt(sf.pc), sf.proto.name);
        }
        return e;
    }

    private static ScriptError internal(RuntimeException e) {
        return new ScriptError(RuntimeCode.HOST_ERROR, "runtime", e.getClass().getSimpleName() + ": " + e.getMessage());
    }

    /** 呼んだ関数の結果を、呼び出し元の枠へ渡す。 */
    private void deliver(Fiber f, Object v) {
        Frame top = f.top();
        if (top instanceof ScriptFrame sf) {
            sf.push(v);
        } else if (top instanceof LinqFrame lq) {
            lq.run.result = v;
            lq.run.hasResult = true;
        } else {
            LoopFrame lf = (LoopFrame) top;
            lf.result = v;
            lf.hasResult = true;
        }
    }

    private Outcome returnFrom(Fiber f, Object v) {
        f.frames.remove(f.frames.size() - 1);
        if (f.frames.isEmpty()) {
            inst.completeFiber(f, v);
            return Outcome.DONE;
        }
        deliver(f, v);
        return null;
    }

    private void fail(Fiber f, ScriptError e) {
        inst.failFiber(f, e);
    }

    // ==================================================================
    // 命令
    // ==================================================================

    private Outcome exec(Fiber f, ScriptFrame fr, int pc) {
        int[] code = fr.proto.code;
        switch (code[pc]) {
            case Op.CONST -> {
                fr.push(program.constant(code[pc + 1]));
                fr.pc = pc + 2;
            }
            case Op.NULL -> {
                fr.push(null);
                fr.pc = pc + 1;
            }
            case Op.TRUE -> {
                fr.push(Boolean.TRUE);
                fr.pc = pc + 1;
            }
            case Op.FALSE -> {
                fr.push(Boolean.FALSE);
                fr.pc = pc + 1;
            }
            case Op.INT -> {
                fr.push(code[pc + 1]);
                fr.pc = pc + 2;
            }
            case Op.POP -> {
                fr.pop();
                fr.pc = pc + 1;
            }
            case Op.DUP -> {
                fr.push(fr.peek());
                fr.pc = pc + 1;
            }
            case Op.LOAD_LOCAL -> {
                fr.push(fr.locals[code[pc + 1]]);
                fr.pc = pc + 2;
            }
            case Op.STORE_LOCAL -> {
                fr.locals[code[pc + 1]] = fr.pop();
                fr.pc = pc + 2;
            }
            case Op.NEW_CELL -> {
                fr.locals[code[pc + 1]] = new Cell(Values.UNSET);
                fr.pc = pc + 2;
            }
            case Op.BOX_LOCAL -> {
                int s = code[pc + 1];
                fr.locals[s] = new Cell(fr.locals[s]);
                fr.pc = pc + 2;
            }
            case Op.LOAD_CELL -> {
                fr.push(read((Cell) fr.locals[code[pc + 1]]));
                fr.pc = pc + 2;
            }
            case Op.STORE_CELL -> {
                ((Cell) fr.locals[code[pc + 1]]).value = fr.pop();
                fr.pc = pc + 2;
            }
            case Op.LOAD_CAPTURE -> {
                fr.push(read(fr.closure.captures[code[pc + 1]]));
                fr.pc = pc + 2;
            }
            case Op.STORE_CAPTURE -> {
                fr.closure.captures[code[pc + 1]].value = fr.pop();
                fr.pc = pc + 2;
            }
            case Op.LOAD_MODULE -> {
                Object v = inst.module[code[pc + 1]];
                if (v == Values.UNSET) throw new ScriptError(RuntimeCode.UNINITIALIZED);
                fr.push(v);
                fr.pc = pc + 2;
            }
            case Op.STORE_MODULE -> {
                inst.module[code[pc + 1]] = fr.pop();
                fr.pc = pc + 2;
            }
            case Op.LOAD_GLOBAL -> {
                fr.push(global(program.name(code[pc + 1])));
                fr.pc = pc + 2;
            }
            case Op.MAKE_CLOSURE -> {
                int n = code[pc + 2];
                Cell[] cells = new Cell[n];
                for (int k = 0; k < n; k++) {
                    int kind = code[pc + 3 + 2 * k];
                    int idx = code[pc + 4 + 2 * k];
                    cells[k] = kind == 0 ? (Cell) fr.locals[idx] : fr.closure.captures[idx];
                }
                fr.push(new Closure(program.function(code[pc + 1]), cells));
                fr.pc = pc + 3 + 2 * n;
            }
            case Op.JUMP -> fr.pc = code[pc + 1];
            case Op.JUMP_IF_FALSE -> fr.pc = (Boolean) fr.pop() ? pc + 2 : code[pc + 1];
            case Op.JUMP_IF_TRUE -> fr.pc = (Boolean) fr.pop() ? code[pc + 1] : pc + 2;
            case Op.JUMP_IF_NULL -> fr.pc = fr.peek() == null ? code[pc + 1] : pc + 2;
            case Op.JUMP_IF_NOT_NULL -> {
                if (fr.peek() != null) {
                    fr.pc = code[pc + 1];
                } else {
                    fr.pop();
                    fr.pc = pc + 2;
                }
            }
            case Op.JUMP_IF_PRESENT -> fr.pc = fr.locals[code[pc + 1]] != Values.UNSET ? code[pc + 2] : pc + 3;
            case Op.ADD_I, Op.SUB_I, Op.MUL_I, Op.DIV_I, Op.MOD_I, Op.BAND, Op.BOR, Op.BXOR, Op.SHL, Op.SHR,
                 Op.LT_I, Op.LE_I, Op.GT_I, Op.GE_I -> {
                Object b = fr.pop();
                Object a = fr.pop();
                fr.push(intOp(code[pc], a, b));
                fr.pc = pc + 1;
            }
            case Op.ADD_D, Op.SUB_D, Op.MUL_D, Op.DIV_D, Op.MOD_D, Op.LT_D, Op.LE_D, Op.GT_D, Op.GE_D -> {
                double b = Values.toDouble(fr.pop());
                double a = Values.toDouble(fr.pop());
                fr.push(switch (code[pc]) {
                    case Op.ADD_D -> (Object) (a + b);
                    case Op.SUB_D -> a - b;
                    case Op.MUL_D -> a * b;
                    case Op.DIV_D -> a / b;
                    case Op.MOD_D -> a % b;
                    case Op.LT_D -> a < b;
                    case Op.LE_D -> a <= b;
                    case Op.GT_D -> a > b;
                    default -> a >= b;
                });
                fr.pc = pc + 1;
            }
            case Op.NEG_I -> {
                fr.push(-(Integer) fr.pop());
                fr.pc = pc + 1;
            }
            case Op.NEG_D -> {
                fr.push(-Values.toDouble(fr.pop()));
                fr.pc = pc + 1;
            }
            case Op.BNOT -> {
                fr.push(~(Integer) fr.pop());
                fr.pc = pc + 1;
            }
            case Op.NOT -> {
                fr.push(!(Boolean) fr.pop());
                fr.pc = pc + 1;
            }
            case Op.EQ, Op.NE -> {
                Object b = fr.pop();
                Object a = fr.pop();
                boolean eq;
                if (a instanceof ScriptMap || a instanceof ScriptTuple) {
                    // 入れ子の record・タプルは中まで比べるので、比べた数だけ予算を使う
                    long[] compared = {0};
                    eq = Values.equal(a, b, compared);
                    charge(compared[0] / 4);
                } else {
                    eq = Values.equal(a, b);
                }
                fr.push(code[pc] == Op.EQ ? eq : !eq);
                fr.pc = pc + 1;
            }
            case Op.CONCAT -> {
                Object b = fr.pop();
                Object a = fr.pop();
                String s = Values.text(a).concat(Values.text(b));
                inst.checkString(s);
                fr.push(s);
                fr.pc = pc + 1;
            }
            case Op.INTERP -> {
                int n = code[pc + 1];
                String[] parts = new String[n];
                for (int i = n - 1; i >= 0; i--) parts[i] = Values.text(fr.pop());
                String s = String.join("", parts);
                inst.checkString(s);
                fr.push(s);
                fr.pc = pc + 2;
            }
            case Op.FORMAT -> {
                int width = (Integer) fr.pop();
                String s = Formats.value(fr.pop(), code[pc + 1] < 0 ? null : program.name(code[pc + 1]));
                s = com.nishiyu.lunex.script.lang.types.NumberFormat.align(s, width);
                inst.checkString(s);
                fr.push(s);
                fr.pc = pc + 2;
            }
            case Op.I2D -> {
                Object v = fr.pop();
                fr.push(v instanceof Integer i ? (Object) (double) i : v);
                fr.pc = pc + 1;
            }
            case Op.D2I -> {
                Object v = fr.pop();
                fr.push(v instanceof Double d ? (Object) StandardNatives.toInt(d) : v);
                fr.pc = pc + 1;
            }
            case Op.C2I -> {
                Object v = fr.pop();
                fr.push(v instanceof Character c ? (Object) (int) c : v);
                fr.pc = pc + 1;
            }
            case Op.I2C -> {
                Object v = fr.pop();
                fr.push(v instanceof Integer i ? (Object) (char) (int) i : v);
                fr.pc = pc + 1;
            }
            case Op.FROM_END -> {
                int n = (Integer) fr.pop();
                fr.push(lengthOf(fr.pop(), "^" + n) - n);
                fr.pc = pc + 1;
            }
            case Op.SLICE -> {
                int form = code[pc + 1];
                int end = (form & Op.SLICE_END) != 0 ? (Integer) fr.pop() : 0;
                int start = (form & Op.SLICE_START) != 0 ? (Integer) fr.pop() : 0;
                fr.push(slice(fr.pop(), form, start, end));
                fr.pc = pc + 2;
            }
            case Op.NEW_COLL -> {
                int kind = code[pc + 1];
                fr.push(kind == Op.NEW_BUILDER ? new ScriptBuilder(Values.text(fr.pop())) : new ScriptColl(Type.Coll.Kind.values()[kind]));
                fr.pc = pc + 2;
            }
            case Op.GET_PROPERTY -> {
                Object recv = fr.pop();
                fr.pc = pc + 2;
                String name = program.name(code[pc + 1]);
                if (recv == null) throw new ScriptError(RuntimeCode.NULL_REFERENCE, name);
                fr.push(getField(recv, name));
            }
            case Op.GET_ELEMENT -> {
                Object idx = fr.pop();
                Object obj = fr.pop();
                requireIndexed(obj, idx);
                fr.push(getIndex(obj, idx));
                fr.pc = pc + 1;
            }
            case Op.SET_ELEMENT -> {
                Object v = fr.pop();
                Object idx = fr.pop();
                Object obj = fr.pop();
                requireIndexed(obj, idx);
                setIndex(obj, idx, v);
                fr.push(v);
                fr.pc = pc + 1;
            }
            case Op.E2I -> {
                Object v = fr.pop();
                fr.push(v instanceof EnumValue e ? (Object) e.value() : v);
                fr.pc = pc + 1;
            }
            case Op.TO_ENUM -> {
                Object v = fr.pop();
                fr.push(new EnumValue((Type.EnumType) program.constant(code[pc + 1]), (Integer) v));
                fr.pc = pc + 2;
            }
            case Op.IS_TYPE -> {
                Object v = fr.pop();
                fr.push(isType(v, program.checkType(code[pc + 1])));
                fr.pc = pc + 2;
            }
            case Op.NO_MATCH -> {
                Object v = fr.pop();
                fr.pc = pc + 1;
                throw new ScriptError(RuntimeCode.SWITCH_NO_MATCH, Values.display(v));
            }
            case Op.CHECK_TYPE -> {
                Object v = fr.pop();
                fr.push(checkJson(v, program.checkType(code[pc + 1]), program.name(code[pc + 2])));
                fr.pc = pc + 3;
            }
            case Op.GET_MEMBER -> {
                Object recv = fr.pop();
                fr.pc = pc + 2;
                fr.push(getMember(recv, program.name(code[pc + 1])));
            }
            case Op.GET_FIELD -> {
                Object recv = fr.pop();
                fr.pc = pc + 2;
                fr.push(getField(recv, program.name(code[pc + 1])));
            }
            case Op.SET_MEMBER -> {
                Object v = fr.pop();
                Object obj = fr.pop();
                String name = program.name(code[pc + 1]);
                if (!(obj instanceof ScriptMap m)) {
                    if (obj == null) throw ScriptError.nullDynamic(name);
                    throw new ScriptError(RuntimeCode.JSON_NOT_CONTAINER, name, Values.typeName(obj));
                }
                if (m.record != null) throw notAssignable(m, name);
                if (!m.entries.containsKey(name)) {
                    checkSize(m.entries.size() + 1);
                    m.version++;
                }
                m.entries.put(name, v);
                fr.push(v);
                fr.pc = pc + 2;
            }
            case Op.THROW -> {
                Object v = fr.pop();
                if (!(v instanceof ScriptError e)) throw new ScriptError(RuntimeCode.NULL_REFERENCE, "throw");
                e.restoreLocation(fr.proto.spanAt(pc), fr.proto.name);
                e.reported = false; // 使い回した例外も、投げるたびに知らせる
                e.thrown++;
                throw e;
            }
            case Op.RETHROW -> throw (ScriptError) fr.pop();
            case Op.END_FILTER -> {
                boolean matched = (Boolean) fr.pop();
                Fiber.Filter filter = fr.filter;
                f.frames.remove(f.frames.size() - 1);
                return matched ? unwind(f, new Unwinding(filter.error(), filter.frame(), filter.handler()))
                        : search(f, filter.error(), filter.frame(), filter.handler() + 1);
            }
            case Op.END_FINALLY -> {
                int slot = code[pc + 1];
                fr.pc = pc + 2;
                if (fr.locals[slot] instanceof Unwinding u) {
                    fr.locals[slot] = 0;
                    int top = f.frames.size() - 1;
                    boolean again = u.frame() == top && u.handler() >= 0 && fr.proto.handlers.get(u.handler()).slot() == slot;
                    return again ? search(f, u.error(), top, 0) : unwind(f, u);
                }
            }
            case Op.NEW_EXCEPTION -> {
                String type = program.name(code[pc + 1]);
                String message = null;
                String paramName = null;
                ScriptError inner = null;
                boolean given = false;
                int n = 0;
                for (int roles = code[pc + 2]; roles != 0; roles >>= 2) n++;
                Object[] args = popArgs(fr, n);
                for (int i = 0; i < n; i++) {
                    switch (Exceptions.Role.values()[(code[pc + 2] >> (2 * i) & 3) - 1]) {
                        case MESSAGE -> {
                            message = (String) args[i];
                            given = true;
                        }
                        case PARAM_NAME -> paramName = (String) args[i];
                        case INNER -> inner = (ScriptError) args[i];
                    }
                }
                String text = Exceptions.message(type, given, message, paramName);
                inst.checkString(text);
                fr.push(ScriptError.created(type, text, inner));
                fr.pc = pc + 3;
            }
            case Op.GET_LIST_ITEM -> {
                Object idx = fr.pop();
                Object obj = fr.pop();
                requireIndexed(obj, idx);
                fr.push(listIndex(obj, idx, () -> getIndex(obj, idx)));
                fr.pc = pc + 1;
            }
            case Op.GET_INDEX -> {
                Object idx = fr.pop();
                Object obj = fr.pop();
                fr.push(getIndex(obj, idx));
                fr.pc = pc + 1;
            }
            case Op.SET_INDEX -> {
                Object v = fr.pop();
                Object idx = fr.pop();
                Object obj = fr.pop();
                setIndex(obj, idx, v);
                fr.push(v);
                fr.pc = pc + 1;
            }
            case Op.CALL -> {
                int argc = code[pc + 1];
                Object[] args = popArgs(fr, argc);
                Object fn = fr.pop();
                fr.pc = pc + 2;
                return afterCall(fr, invoke(f, fn, args));
            }
            case Op.CALL_METHOD -> {
                String name = program.name(code[pc + 1]);
                int argc = code[pc + 2];
                Object[] args = popArgs(fr, argc);
                Object recv = fr.pop();
                fr.pc = pc + 3;
                // 頭の $ は拡張メソッド（LINQ）と、並びを受け取る作り方（new List<T>(xs)）。C# では受け手も引数なので、null の例外が違う
                if (recv == null) throw name.charAt(0) == '$' ? ScriptError.argumentNull("source") : new ScriptError(RuntimeCode.NULL_REFERENCE, name);
                return afterCall(fr, callMethod(f, recv, name, args));
            }
            case Op.CALL_MODULE -> {
                // record のメソッド（PC-6d）。受け手を 0 番の引数にして呼ぶ
                Object[] args = popArgs(fr, code[pc + 2] + 1);
                fr.pc = pc + 3;
                Closure method = (Closure) inst.module[code[pc + 1]];
                if (args[0] == null) throw new ScriptError(RuntimeCode.NULL_REFERENCE, method.proto.name);
                return afterCall(fr, invoke(f, method, args));
            }
            case Op.WITH -> {
                int n = code[pc + 1];
                Object[] values = popArgs(fr, n);
                Object recv = fr.pop();
                if (!(recv instanceof ScriptMap m)) throw new ScriptError(RuntimeCode.NULL_REFERENCE, "with");
                ScriptMap copy = new ScriptMap();
                copy.record = m.record;
                copy.entries.putAll(m.entries);
                for (int i = 0; i < n; i++) copy.entries.put(program.name(code[pc + 2 + i]), values[i]);
                fr.push(copy);
                fr.pc = pc + 2 + n;
            }
            case Op.NEW_TUPLE -> {
                fr.push(new ScriptTuple(popArgs(fr, code[pc + 1]), false));
                fr.pc = pc + 2;
            }
            case Op.TUPLE_ITEM -> {
                Object v = fr.pop();
                if (!(v instanceof ScriptTuple t)) throw new ScriptError(RuntimeCode.NULL_REFERENCE, "Item" + (code[pc + 1] + 1));
                fr.push(t.items[code[pc + 1]]);
                fr.pc = pc + 2;
            }
            case Op.CONVERT_TUPLE -> {
                fr.push(convertTuple(fr.pop(), program.checkType(code[pc + 1])));
                fr.pc = pc + 2;
            }
            case Op.RETURN -> {
                return returnFrom(f, fr.pop());
            }
            case Op.NEW_ARRAY -> {
                int n = code[pc + 1];
                checkSize(n);
                Object[] items = new Object[n];
                for (int i = n - 1; i >= 0; i--) items[i] = fr.pop();
                fr.push(new ScriptArray(java.util.Arrays.asList(items)));
                fr.pc = pc + 2;
            }
            case Op.NEW_OBJECT -> {
                int n = code[pc + 1];
                Object[] values = new Object[n];
                for (int i = n - 1; i >= 0; i--) values[i] = fr.pop();
                ScriptMap m = new ScriptMap();
                String record = program.name(code[pc + 2]);
                m.record = record.isEmpty() ? null : record;
                for (int i = 0; i < n; i++) m.entries.put(program.name(code[pc + 3 + i]), values[i]);
                fr.push(m);
                fr.pc = pc + 3 + n;
            }
            case Op.ARRANGE -> {
                int k = code[pc + 1];
                int n = code[pc + 2];
                Object[] written = popArgs(fr, k);
                Object[] arranged = new Object[n];
                java.util.Arrays.fill(arranged, Values.UNSET);
                for (int i = 0; i < k; i++) arranged[code[pc + 3 + i]] = written[i];
                for (Object v : arranged) fr.push(v);
                fr.pc = pc + 3 + k;
            }
            case Op.NEW_MAP -> {
                fr.push(new ScriptMap());
                fr.pc = pc + 1;
            }
            case Op.AWAIT -> {
                Object v = fr.pop();
                fr.pc = pc + 1;
                if (!(v instanceof ScriptTask t)) {
                    throw new ScriptError(RuntimeCode.NULL_REFERENCE, "await");
                }
                switch (t.state) {
                    case DONE -> fr.push(t.result);
                    case FAILED -> {
                        t.observed = true;
                        throw t.error;
                    }
                    case PENDING -> {
                        if (f.sync) throw new ScriptError(RuntimeCode.AWAIT_IN_SYNC);
                        f.state = Fiber.State.WAITING;
                        f.waitingOn = t;
                        t.waiters.add(f);
                        return Outcome.WAITING;
                    }
                }
            }
            case Op.ARRAY_LEN -> {
                Object v = fr.pop();
                if (v instanceof ScriptArray a) fr.push(a.items.size());
                else if (v instanceof String s) fr.push(s.length()); // foreach (char c in s)（PC-6h）
                else if (v == null) throw new ScriptError(RuntimeCode.NULL_REFERENCE, "foreach");
                else throw new ScriptError(RuntimeCode.JSON_TYPE, "foreach", "array", describe(v));
                fr.pc = pc + 1;
            }
            case Op.GET_ITEM -> {
                Object key = fr.pop();
                Object obj = fr.pop();
                fr.push(getItem(obj, key));
                fr.pc = pc + 1;
            }
            case Op.SET_ITEM -> {
                Object v = fr.pop();
                Object key = fr.pop();
                Object obj = fr.pop();
                setItem(obj, key, v);
                fr.push(v);
                fr.pc = pc + 1;
            }
            case Op.SET_LIST_ITEM -> {
                Object v = fr.pop();
                Object idx = fr.pop();
                Object obj = fr.pop();
                requireIndexed(obj, idx);
                listIndex(obj, idx, () -> {
                    setIndex(obj, idx, v);
                    return null;
                });
                ((ScriptArray) obj).version++;
                fr.push(v);
                fr.pc = pc + 1;
            }
            case Op.ITER_START -> {
                Object src = fr.pop();
                switch (src) {
                    case ScriptArray a -> {
                        fr.push(a);
                        fr.push(a.version);
                    }
                    case ScriptColl c -> {
                        fr.push(c);
                        fr.push(c.version);
                    }
                    case ScriptView w -> iterateMap(fr, w.source);
                    case ScriptMap m when m.record == null -> iterateMap(fr, m); // Dictionary は KeyValuePair の並び（PC-6e）
                    case Linq.Seq q -> {
                        // LINQ の並び（PC-6c）: 列挙子を作る。要素は ITER_NEXT が MoveNext で読む
                        fr.push(q.enumerator());
                        fr.push(0);
                    }
                    case null -> throw new ScriptError(RuntimeCode.NULL_REFERENCE, "foreach");
                    default -> throw new ScriptError(RuntimeCode.JSON_TYPE, "foreach", "IEnumerable", describe(src));
                }
                fr.pc = pc + 1;
            }
            case Op.ITER_NEXT -> {
                Object src = fr.locals[code[pc + 1]];
                if (src instanceof Linq.Seq) {
                    Linq.En en = (Linq.En) fr.locals[code[pc + 2]];
                    if (en.ready == 0) {
                        // MoveNext。関数を呼ぶなら枠を積み、終わってからこの命令をもう一度動かす
                        Object r = startLinq(f, en, en);
                        if (r == PUSHED) return null;
                        en.ready = r == Boolean.TRUE ? 1 : 2;
                    }
                    if (en.ready == 1) {
                        en.ready = 0;
                        fr.push(en.current);
                        fr.pc = pc + 6;
                    } else {
                        fr.pc = code[pc + 5];
                    }
                    return null;
                }
                if (src instanceof ScriptColl c) {
                    if (c.version != (Integer) fr.locals[code[pc + 3]]) throw new ScriptError(RuntimeCode.COLLECTION_MODIFIED);
                    int i = (Integer) fr.locals[code[pc + 4]];
                    Object item = Values.UNSET;
                    while (item == Values.UNSET && i < c.places()) item = c.at(i++); // HashSet から消した要素の場所は飛ばす
                    fr.locals[code[pc + 4]] = i;
                    if (item == Values.UNSET) {
                        fr.pc = code[pc + 5];
                    } else {
                        fr.push(item);
                        fr.pc = pc + 6;
                    }
                    return null;
                }
                ScriptArray items = (ScriptArray) fr.locals[code[pc + 2]];
                int ver = (Integer) fr.locals[code[pc + 3]];
                int idxSlot = code[pc + 4];
                ScriptView view = src instanceof ScriptView w ? w : src instanceof ScriptMap m ? ScriptView.pairs(m) : null;
                int current = view != null ? view.source.version : ((ScriptArray) src).version;
                if (current != ver) throw new ScriptError(RuntimeCode.COLLECTION_MODIFIED);
                int i = (Integer) fr.locals[idxSlot];
                while (true) {
                    if (i >= items.items.size()) {
                        fr.locals[idxSlot] = i;
                        fr.pc = code[pc + 5];
                        break;
                    }
                    Object item = items.items.get(i++);
                    if (view != null) {
                        // foreach の途中で消した鍵は読まない（C# の Dictionary は削除では版を進めない）
                        if (!view.source.entries.containsKey(item)) continue;
                        item = view.at(item);
                    }
                    fr.locals[idxSlot] = i;
                    fr.push(item);
                    fr.pc = pc + 6;
                    break;
                }
            }
            default -> throw new IllegalStateException("bad opcode " + code[pc] + " at " + pc);
        }
        return null;
    }

    private void iterateMap(ScriptFrame fr, ScriptMap m) {
        charge(m.entries.size() / 16);
        fr.push(new ScriptArray(new ArrayList<>(m.entries.keySet())));
        fr.push(m.version);
    }

    /** タプルの int・char の要素を、{@code t} の要素の型（double・int）に合わせる（{@code (int, int)} を {@code (double, double)} に入れるとき。PC-6e）。 */
    private static Object convertTuple(Object v, Type t) {
        Type to = Types.nonNull(t);
        if (to == Types.DOUBLE) return v instanceof Integer i ? (Object) (double) i : v instanceof Character c ? (Object) (double) c : v;
        if (to == Types.INT) return v instanceof Character c ? (Object) (int) c : v;
        if (!(to instanceof Type.Tuple x) || !(v instanceof ScriptTuple s)) return v;
        Object[] items = new Object[s.items.length];
        for (int i = 0; i < items.length; i++) items[i] = convertTuple(s.items[i], x.elements().get(i));
        return new ScriptTuple(items, false);
    }

    private static Object read(Cell c) {
        Object v = c.value;
        if (v == Values.UNSET) throw new ScriptError(RuntimeCode.UNINITIALIZED);
        return v;
    }

    private static Object[] popArgs(ScriptFrame fr, int argc) {
        Object[] args = new Object[argc];
        for (int i = argc - 1; i >= 0; i--) args[i] = fr.pop();
        return args;
    }

    private static Outcome afterCall(ScriptFrame fr, Object r) {
        if (r == PUSHED) return null;
        if (r == SPAWNED) return Outcome.SPAWN;
        fr.push(r);
        return null;
    }

    private static Object intOp(int op, Object x, Object y) {
        if (op == Op.BAND || op == Op.BOR || op == Op.BXOR) {
            if (x instanceof Boolean a) {
                boolean b = (Boolean) y;
                return op == Op.BAND ? a & b : op == Op.BOR ? a | b : a ^ b;
            }
        }
        int a = (Integer) x;
        int b = (Integer) y;
        return switch (op) {
            case Op.ADD_I -> a + b;
            case Op.SUB_I -> a - b;
            case Op.MUL_I -> a * b;
            case Op.DIV_I -> {
                if (b == 0) throw new ScriptError(RuntimeCode.DIVIDE_BY_ZERO);
                if (a == Integer.MIN_VALUE && b == -1) throw new ScriptError(RuntimeCode.OVERFLOW, a + " / -1");
                yield a / b;
            }
            case Op.MOD_I -> {
                if (b == 0) throw new ScriptError(RuntimeCode.DIVIDE_BY_ZERO);
                if (a == Integer.MIN_VALUE && b == -1) throw new ScriptError(RuntimeCode.OVERFLOW, a + " % -1");
                yield a % b;
            }
            case Op.BAND -> a & b;
            case Op.BOR -> a | b;
            case Op.BXOR -> a ^ b;
            case Op.SHL -> a << b;
            case Op.SHR -> a >> b;
            case Op.LT_I -> a < b;
            case Op.LE_I -> a <= b;
            case Op.GT_I -> a > b;
            default -> a >= b;
        };
    }

    // ==================================================================
    // 呼び出し
    // ==================================================================

    /** 関数の値を呼ぶ。結果の値か、{@link #PUSHED}・{@link #SPAWNED}。 */
    Object invoke(Fiber f, Object fn, Object[] args) {
        if (fn instanceof Closure c) {
            if (c.proto.async) {
                f.spawned = inst.newFiber(c, args);
                return SPAWNED;
            }
            pushFrame(f, c, args);
            return PUSHED;
        }
        if (fn instanceof MethodRef m) {
            if (m.receiver() == null) return callNative(natives.entry("." + m.name()), m.name(), null, args);
            return callMethod(f, m.receiver(), m.name(), args);
        }
        if (fn == null) throw new ScriptError(RuntimeCode.NULL_REFERENCE, "function");
        throw new ScriptError(RuntimeCode.HOST_ERROR, "call", Values.typeName(fn) + " is not a function");
    }

    void pushFrame(Fiber f, Closure c, Object[] args) {
        if (f.frames.size() >= limits.maxFrames()) throw new ScriptError(RuntimeCode.RECURSION_LIMIT, limits.maxFrames());
        f.frames.add(newFrame(c, args));
    }

    static ScriptFrame newFrame(Closure c, Object[] args) {
        FunctionProto p = c.proto;
        Object[] locals = new Object[Math.max(p.localCount, p.paramCount)];
        for (int i = 0; i < p.paramCount; i++) locals[i] = i < args.length ? args[i] : Values.UNSET;
        return new ScriptFrame(p, c, locals);
    }

    private Object callNative(Natives.Entry e, String name, Object receiver, Object[] args) {
        if (e == null) throw new ScriptError(RuntimeCode.MISSING_NATIVE, name);
        if (budget != null) budget.remaining -= e.cost() - 1;
        for (int i = 0; i < args.length; i++) {
            // null を渡せない引数には、null! と書いたときだけ null が来る（PC-6h）
            if (args[i] == null && !natives.acceptsNull(e.key(), i)) throw ScriptError.argumentNull(name);
        }
        Object r;
        try {
            r = e.function().call(new NativeCall(inst, budget, e.key(), receiver, args));
        } catch (ScriptError se) {
            throw se;
        } catch (RuntimeException ex) {
            throw new ScriptError(RuntimeCode.HOST_ERROR, e.key(), ex.getMessage());
        }
        try {
            // 宣言の型で record の名前を付ける（ホストは record を Map で返す）
            return natives.tagResult(e.key(), Values.fromJava(r));
        } catch (IllegalArgumentException ex) {
            throw new ScriptError(RuntimeCode.HOST_ERROR, e.key(), ex.getMessage());
        }
    }

    private Object global(String name) {
        Type t = natives.declarations().globals().get(name);
        if (t instanceof Type.Opaque o && o.isNamespace()) return new Namespace(name);
        Natives.Entry e = natives.entry("." + name);
        if (e == null) throw new ScriptError(RuntimeCode.MISSING_NATIVE, name);
        if (e.property()) return callNative(e, name, null, new Object[0]);
        return new MethodRef(null, name);
    }

    private Object getMember(Object recv, String name) {
        return switch (recv) {
            case null -> throw new ScriptError(RuntimeCode.NULL_REFERENCE, name);
            case String s -> name.equals("Length") ? (Object) s.length() : new MethodRef(s, name);
            case ScriptColl c -> name.equals("Count") ? (Object) c.size() : new MethodRef(c, name);
            case ScriptBuilder b -> name.equals("Length") ? (Object) b.text.length() : new MethodRef(b, name);
            case ScriptArray a -> name.equals("Length") || name.equals("Count") ? (Object) a.items.size() : new MethodRef(a, name);
            case ScriptMap m -> switch (name) {
                case "Count" -> m.entries.size();
                case "Keys" -> new ScriptView(m, ScriptView.Kind.KEYS);
                case "Values" -> new ScriptView(m, ScriptView.Kind.VALUES);
                default -> new MethodRef(m, name);
            };
            case Namespace n -> {
                Natives.Entry e = natives.entry(n.name() + "." + name);
                if (e != null && e.property()) yield callNative(e, n.name() + "." + name, n, new Object[0]);
                yield new MethodRef(n, name);
            }
            case ScriptError e -> name.equals("InnerException") ? e.inner : e.exceptionMessage(); // 例外の項目（PC-6g）
            case HostValue h -> {
                Natives.Entry e = natives.hostMember(h.hostType(), name);
                if (e != null && e.property()) yield callNative(e, h.hostType() + "." + name, h, new Object[0]);
                yield new MethodRef(h, name);
            }
            default -> new MethodRef(recv, name);
        };
    }

    private Object getField(Object recv, String name) {
        if (recv instanceof ScriptMap m) {
            // dynamic に入れた record の、ない項目（C# も実行時の誤り。JSON のオブジェクトのない項目は null）
            if (m.record != null && !m.entries.containsKey(name)) throw new ScriptError(RuntimeCode.RECORD_NO_PROPERTY, m.record, name);
            return m.entries.get(name);
        }
        if (recv == null) throw ScriptError.nullDynamic(name);
        // dynamic に入れた record の項目にあるタプル（C# も実行時は Item1… だけ。書いた名前は型にしかない）
        if (recv instanceof ScriptTuple t) {
            int i = t.pair ? List.of("Key", "Value").indexOf(name) : Type.Tuple.itemNumber(name) - 1;
            if (i >= 0 && i < t.items.length) return t.items[i];
            throw new ScriptError(RuntimeCode.RECORD_NO_PROPERTY, Values.typeName(t), name);
        }
        throw new ScriptError(RuntimeCode.JSON_NOT_CONTAINER, name, describe(recv));
    }

    /** dynamic に入れた record の項目への代入（C# と同じく実行時の誤り）。 */
    private static ScriptError notAssignable(ScriptMap m, String name) {
        return m.entries.containsKey(name) ? new ScriptError(RuntimeCode.RECORD_INIT_ONLY, m.record, name)
                : new ScriptError(RuntimeCode.RECORD_NO_PROPERTY, m.record, name);
    }

    /** 型の決まった受け手が null（{@code null!} で入る）なら、dynamic と違って NullReferenceException。 */
    private static void requireIndexed(Object obj, Object idx) {
        if (obj == null) throw new ScriptError(RuntimeCode.NULL_REFERENCE, "[" + Values.display(idx) + "]");
    }

    private static int lengthOf(Object obj, String what) {
        return switch (obj) {
            case ScriptArray a -> a.items.size();
            case String s -> s.length();
            case null -> throw new ScriptError(RuntimeCode.NULL_REFERENCE, "[" + what + "]");
            default -> throw new ScriptError(RuntimeCode.JSON_NOT_CONTAINER, "[" + what + "]", describe(obj));
        };
    }

    /**
     * {@code xs[a..b]}（PC-6h）。配列は {@code RuntimeHelpers.GetSubArray}、文字列は {@code Substring}、List は {@code Slice}（{@code GetRange}）と
     * 同じ範囲の検査と例外。
     */
    private Object slice(Object obj, int form, int a, int b) {
        boolean list = (form & Op.SLICE_LIST) != 0;
        boolean string = (form & Op.SLICE_STRING) != 0;
        String what = ((form & Op.SLICE_START) == 0 ? "" : ((form & Op.SLICE_START_FROM_END) != 0 ? "^" : "") + a) + ".."
                + ((form & Op.SLICE_END) == 0 ? "" : ((form & Op.SLICE_END_FROM_END) != 0 ? "^" : "") + b);
        if (!list && !string) {
            // 配列は System.Index を作る所で負の数が誤りになる（元が null かを見るより先）
            if (a < 0 || b < 0) throw outOfRange("[" + what + "]", "negative index");
            if (obj == null) throw ScriptError.argumentNull("[" + what + "]");
        }
        int length = lengthOf(obj, what);
        int start = (form & Op.SLICE_START_FROM_END) != 0 ? length - a : a;
        int end = (form & Op.SLICE_END) == 0 ? length : (form & Op.SLICE_END_FROM_END) != 0 ? length - b : b;
        int count = end - start;
        if (start < 0 || count < 0 || length - start < count) {
            ScriptError e = outOfRange("[" + what + "]", "length " + length);
            throw list && start >= 0 && count >= 0 ? e.as("ArgumentException") : e;
        }
        charge(count / 16);
        if (obj instanceof String s) return s.substring(start, end);
        return new ScriptArray(((ScriptArray) obj).items.subList(start, end));
    }

    private Object getIndex(Object obj, Object idx) {
        switch (obj) {
            case null -> throw ScriptError.nullDynamic("[" + Values.display(idx) + "]");
            case ScriptArray a -> {
                if (!(idx instanceof Integer i)) throw new ScriptError(RuntimeCode.JSON_TYPE, "[" + Values.display(idx) + "]", "int", describe(idx));
                if (i < 0 || i >= a.items.size()) throw new ScriptError(RuntimeCode.INDEX_OUT_OF_RANGE, i, a.items.size());
                return a.items.get(i);
            }
            case String s when idx instanceof Integer i -> {
                if (i < 0 || i >= s.length()) throw new ScriptError(RuntimeCode.INDEX_OUT_OF_RANGE, i, s.length());
                return s.charAt(i);
            }
            case ScriptMap m -> {
                if (!(idx instanceof String)) throw new ScriptError(RuntimeCode.JSON_TYPE, "[" + Values.display(idx) + "]", "string", describe(idx));
                if (m.record != null) throw new ScriptError(RuntimeCode.JSON_NOT_CONTAINER, "[" + Values.display(idx) + "]", m.record);
                return m.entries.get(idx);
            }
            default -> throw new ScriptError(RuntimeCode.JSON_NOT_CONTAINER, "[" + Values.display(idx) + "]", describe(obj));
        }
    }

    /** {@code List} の添字の範囲外は、C# と同じく ArgumentOutOfRangeException（配列は IndexOutOfRangeException。PC-6g）。 */
    private static Object listIndex(Object obj, Object idx, java.util.function.Supplier<Object> access) {
        try {
            return access.get();
        } catch (ScriptError e) {
            throw e.code() == RuntimeCode.INDEX_OUT_OF_RANGE ? e.as("ArgumentOutOfRangeException") : e;
        }
    }

    private void setIndex(Object obj, Object idx, Object v) {
        switch (obj) {
            case null -> throw ScriptError.nullDynamic("[" + Values.display(idx) + "]");
            case ScriptArray a -> {
                if (!(idx instanceof Integer i)) throw new ScriptError(RuntimeCode.JSON_TYPE, "[" + Values.display(idx) + "]", "int", describe(idx));
                if (i < 0 || i >= a.items.size()) throw new ScriptError(RuntimeCode.INDEX_OUT_OF_RANGE, i, a.items.size());
                a.items.set(i, v);
            }
            case ScriptMap m -> {
                if (!(idx instanceof String)) throw new ScriptError(RuntimeCode.JSON_TYPE, "[" + Values.display(idx) + "]", "string", describe(idx));
                if (m.record != null) throw new ScriptError(RuntimeCode.JSON_NOT_CONTAINER, "[" + Values.display(idx) + "]", m.record);
                if (!m.entries.containsKey(idx)) {
                    checkSize(m.entries.size() + 1);
                    m.version++;
                }
                m.entries.put(idx, v);
            }
            default -> throw new ScriptError(RuntimeCode.JSON_NOT_CONTAINER, "[" + Values.display(idx) + "]", describe(obj));
        }
    }

    /** 値の型が持つ関数を呼ぶ（文字列・数・配列・List・Dictionary は実行器、ホストの値・API の入れ物は登録した関数）。 */
    private Object callMethod(Fiber f, Object recv, String name, Object[] args) {
        return switch (recv) {
            case Namespace n when n.name().equals("Array") && StandardNatives.ARRAY_LOOPS.contains(name) -> arrayStatic(f, name, args);
            // string.Join(区切り, LINQ の並び) は並びを列挙する（関数を呼ぶので枠で動かす。PC-6c）
            case Namespace n when n.name().equals("string") && name.equals("Join") && args.length == 2 && args[1] instanceof Linq.Seq q ->
                    startLinq(f, Linq.join(Values.text(args[0]), q), null);
            case Namespace n -> callNative(natives.entry(n.name() + "." + name), n.name() + "." + name, n, args);
            case HostValue h -> callNative(natives.hostMember(h.hostType(), name), h.hostType() + "." + name, h, args);
            case String s -> stringMethod(s, name, args);
            case Character c -> {
                if (!name.equals("ToString")) throw new ScriptError(RuntimeCode.MISSING_NATIVE, "char." + name);
                yield c.toString();
            }
            case ScriptColl c -> collMethod(f, c, name, args);
            case ScriptBuilder b -> builderMethod(b, name, args);
            case Integer i -> numberMethod(i, name, args);
            case Double d -> numberMethod(d, name, args);
            case Boolean b -> {
                if (!name.equals("ToString")) throw new ScriptError(RuntimeCode.MISSING_NATIVE, "bool." + name);
                yield Values.text(b);
            }
            case EnumValue e -> {
                if (!name.equals("ToString")) throw new ScriptError(RuntimeCode.MISSING_NATIVE, e.type().name() + "." + name);
                yield e.text();
            }
            case ScriptArray a -> arrayMethod(f, a, name, args);
            case ScriptView w -> linqMethod(f, w, name, args);
            case Linq.Seq q -> linqMethod(f, q, name, args);
            case ScriptMap m when m.record != null -> {
                if (!name.equals("ToString")) throw new ScriptError(RuntimeCode.MISSING_NATIVE, m.record + "." + name);
                String s = Values.text(m);
                inst.checkString(s);
                yield s;
            }
            case ScriptMap m -> mapMethod(f, m, name, args);
            case ScriptTuple t -> {
                if (!name.equals("ToString")) throw new ScriptError(RuntimeCode.MISSING_NATIVE, Values.typeName(t) + "." + name);
                String s = Values.text(t);
                inst.checkString(s);
                yield s;
            }
            default -> throw new ScriptError(RuntimeCode.MISSING_NATIVE, Values.typeName(recv) + "." + name);
        };
    }

    // ---- 文字列・数（PC-2: C# の名前と結果） ----

    private static boolean present(Object[] args, int i) {
        return i < args.length && args[i] != Values.UNSET && args[i] != null;
    }

    private static ScriptError outOfRange(String what, Object... detail) {
        StringBuilder sb = new StringBuilder();
        for (Object d : detail) sb.append(sb.isEmpty() ? "" : ", ").append(d);
        return new ScriptError(RuntimeCode.ARGUMENT_OUT_OF_RANGE, what, sb.toString());
    }

    private Object stringMethod(String s, String name, Object[] args) {
        charge(s.length() / 32);
        Object r = switch (name) {
            // 引数は文字列か char（PC-6h）
            case "Contains" -> s.contains(textArg(args[0]));
            case "StartsWith" -> s.startsWith(textArg(args[0]));
            case "EndsWith" -> s.endsWith(textArg(args[0]));
            case "IndexOf" -> s.indexOf(textArg(args[0]));
            case "Substring" -> {
                int start = (Integer) args[0];
                int len = args.length > 1 && args[1] != Values.UNSET ? (Integer) args[1] : s.length() - start;
                if (start < 0 || start > s.length() || len < 0 || start > s.length() - len) {
                    throw outOfRange("Substring", "startIndex " + start, "length " + len, "string length " + s.length());
                }
                yield s.substring(start, start + len);
            }
            case "ToUpper" -> Casing.upper(s);
            case "ToLower" -> Casing.lower(s);
            case "Trim" -> args.length == 0 ? trim(s) : trim(s, (Character) args[0]);
            case "Split" -> split(s, Values.text(args[0])); // null は区切りなし（空と同じ）
            case "Replace" -> replace(s, args);
            case "ToCharArray" -> {
                checkSize(s.length());
                charge(s.length() / 16);
                List<Object> chars = new ArrayList<>(s.length());
                for (int i = 0; i < s.length(); i++) chars.add(s.charAt(i));
                yield new ScriptArray(chars);
            }
            case "PadLeft", "PadRight" -> {
                int width = (Integer) args[0];
                if (width < 0) throw outOfRange(name, "totalWidth " + width);
                if (width > limits.maxStringLength()) throw new ScriptError(RuntimeCode.STRING_TOO_LONG, limits.maxStringLength());
                if (s.length() >= width) yield s;
                String pad = (args.length > 1 ? args[1].toString() : " ").repeat(width - s.length());
                yield name.equals("PadLeft") ? pad + s : s + pad;
            }
            case "ToString" -> s;
            default -> throw new ScriptError(RuntimeCode.MISSING_NATIVE, "string." + name);
        };
        if (r instanceof String str) inst.checkString(str);
        return r;
    }

    /** 探す文字列か char（null は {@code null!} で来たときだけ）。 */
    private static String textArg(Object v) {
        if (v == null) throw ScriptError.argumentNull("value");
        return v.toString();
    }

    /** {@code Replace}（文字列と StringBuilder。新しい方の null は空と同じ）。 */
    private static String replace(String s, Object[] args) {
        String old = textArg(args[0]);
        if (old.isEmpty()) throw new ScriptError(RuntimeCode.INVALID_ARGUMENT, "Replace", "oldValue is empty");
        return s.replace(old, Values.text(args[1]));
    }

    private static String trim(String s, char c) {
        int start = 0;
        int end = s.length();
        while (start < end && s.charAt(start) == c) start++;
        while (end > start && s.charAt(end - 1) == c) end--;
        return s.substring(start, end);
    }

    static String trim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && Chars.isWhiteSpace(s.charAt(start))) start++;
        while (end > start && Chars.isWhiteSpace(s.charAt(end - 1))) end--;
        return s.substring(start, end);
    }

    /** C# の {@code Split(string separator)}。区切りが空なら元の文字 1 つの配列（C# と同じ。JS のように 1 文字ずつには分けない）。 */
    private ScriptArray split(String s, String sep) {
        List<Object> parts = new ArrayList<>();
        if (sep.isEmpty()) {
            parts.add(s);
        } else {
            int from = 0;
            while (true) {
                int at = s.indexOf(sep, from);
                if (at < 0) {
                    parts.add(s.substring(from));
                    break;
                }
                parts.add(s.substring(from, at));
                from = at + sep.length();
            }
        }
        checkSize(parts.size());
        return new ScriptArray(parts);
    }

    private static Object numberMethod(Number n, String name, Object[] args) {
        if (!name.equals("ToString")) throw new ScriptError(RuntimeCode.MISSING_NATIVE, Values.typeName(n) + "." + name);
        if (!present(args, 0)) return Values.text(n);
        return Formats.number(n, (String) args[0]);
    }

    // ---- StringBuilder（PC-6h） ----

    private Object builderMethod(ScriptBuilder b, String name, Object[] args) {
        StringBuilder sb = b.text;
        charge(sb.length() / (name.equals("Append") || name.equals("AppendLine") ? 1024 : 32));
        switch (name) {
            case "Append" -> {
                if (args.length > 1) {
                    int n = (Integer) args[1];
                    if (n < 0) throw outOfRange("Append", "repeatCount " + n);
                    checkGrowth(sb, n);
                    charge(n / 32);
                    sb.repeat((Character) args[0], n);
                } else {
                    append(sb, sb.length(), Values.text(args[0]));
                }
            }
            case "AppendLine" -> append(sb, sb.length(), (args.length == 0 ? "" : Values.text(args[0])) + "\n");
            case "Insert" -> {
                int at = (Integer) args[0];
                if (at < 0 || at > sb.length()) throw outOfRange("Insert", "index " + at, "Length " + sb.length());
                append(sb, at, Values.text(args[1]));
            }
            case "Remove" -> {
                int start = (Integer) args[0];
                int n = (Integer) args[1];
                if (start < 0 || n < 0 || n > sb.length() - start) throw outOfRange("Remove", "startIndex " + start, "length " + n, "Length " + sb.length());
                sb.delete(start, start + n);
            }
            case "Replace" -> {
                String s = replace(sb.toString(), args);
                inst.checkString(s);
                sb.setLength(0);
                sb.append(s);
            }
            case "Clear" -> sb.setLength(0);
            case "ToString" -> {
                return sb.toString();
            }
            default -> throw new ScriptError(RuntimeCode.MISSING_NATIVE, "StringBuilder." + name);
        }
        return b;
    }

    private void append(StringBuilder sb, int at, String text) {
        checkGrowth(sb, text.length());
        charge(text.length() / 32);
        sb.insert(at, text);
    }

    private void checkGrowth(StringBuilder sb, int more) {
        if ((long) sb.length() + more > limits.maxStringLength()) throw new ScriptError(RuntimeCode.STRING_TOO_LONG, limits.maxStringLength());
    }

    // ---- HashSet・Queue・Stack（PC-6h） ----

    private Object collMethod(Fiber f, ScriptColl c, String name, Object[] args) {
        switch (name) {
            case "Contains" -> {
                if (c.set == null) charge(c.size() / 16);
                return c.contains(args[0]);
            }
            case "Clear" -> {
                c.clear();
                return null;
            }
            // HashSet
            case "Add" -> {
                if (c.contains(args[0])) return false;
                checkSize(c.size() + 1);
                return c.add(args[0]);
            }
            case "Remove" -> {
                return c.remove(args[0]);
            }
            case "UnionWith" -> {
                Object other = operand(args[0]);
                if (other instanceof Linq.Seq q) return startLinq(f, Linq.addAll(c, q, false), null);
                addEach(c, other);
                return null;
            }
            case "ExceptWith" -> {
                Object other = operand(args[0]);
                if (c.size() == 0) return null;
                if (other == c) {
                    c.clear();
                    return null;
                }
                if (other instanceof Linq.Seq q) return startLinq(f, Linq.removeAll(c, q), null);
                List<Object> items = ScriptSeqs.items(other);
                charge(items.size() / 4);
                items.forEach(c::remove);
                return null;
            }
            case "IntersectWith" -> {
                Object other = operand(args[0]);
                if (c.size() == 0 || other == c) return null;
                if (isCollection(other) && Linq.nonEnumeratedCount(other) == 0) {
                    c.clear();
                    return null;
                }
                if (other instanceof Linq.Seq q) return startLinq(f, Linq.intersect(c, q), null);
                List<Object> items = ScriptSeqs.items(other);
                charge((items.size() + c.places()) / 4);
                int[] marks = new int[(c.places() >> 5) + 1];
                for (Object v : items) c.mark(marks, v);
                c.retain(marks, c.places());
                return null;
            }
            // Queue・Stack
            case "Enqueue", "Push" -> {
                checkSize(c.size() + 1);
                c.push(args[0]);
                return null;
            }
            case "Dequeue", "Pop", "Peek" -> {
                if (c.size() == 0) throw new ScriptError(RuntimeCode.EMPTY_COLLECTION, c.kind.text());
                return name.equals("Peek") ? c.peek() : c.take();
            }
            // 取り出せたかと要素（変数への代入はコンパイラーの出す命令がする）
            case "TryDequeue", "TryPop", "TryPeek" -> {
                boolean found = c.size() > 0;
                Object v = !found ? null : name.equals("TryPeek") ? c.peek() : c.take();
                return new ScriptTuple(new Object[]{found, v}, false);
            }
            default -> {
                return linqMethod(f, c, name, args);
            }
        }
    }

    private static Object operand(Object other) {
        if (other == null) throw ScriptError.argumentNull("other");
        return other instanceof ScriptMap m ? ScriptView.pairs(m) : other;
    }

    /** .NET の {@code ICollection<T>} か（読まずに数が分かり、まとめて写せる。Queue・Stack と LINQ の並びは違う）。 */
    private static boolean isCollection(Object v) {
        return v instanceof ScriptArray || v instanceof ScriptView || v instanceof Linq.ListSkipTakeSeq
                || v instanceof ScriptColl c && c.set != null;
    }

    private void addEach(ScriptColl set, Object source) {
        if (source == set) return; // どれも重なりなので変わらない
        List<Object> items = ScriptSeqs.items(source);
        charge(items.size() / 4);
        for (Object v : items) if (set.add(v)) checkSize(set.size());
    }

    /** {@code new HashSet<T>(xs)}。{@code sized} は .NET が初めに xs の数だけ場所を取る形（コレクション式 {@code [1, 2]} は 1 つずつ足す）。 */
    private Object newSet(Object src, boolean sized) {
        if (src instanceof ScriptColl c && c.set != null) {
            charge(c.places() / 4);
            return ScriptColl.copyOf(c);
        }
        ScriptColl set = new ScriptColl(Type.Coll.Kind.SET);
        if (src instanceof Linq.Seq q && !isCollection(src)) return Linq.addAll(set, q, true);
        Object items = src instanceof Linq.ListSkipTakeSeq l ? new ScriptArray(l.slice()) : src;
        if (sized && isCollection(src)) set.reserve(ScriptSeqs.items(items).size());
        addEach(set, items);
        set.trim();
        return set;
    }

    /** {@code new Queue<T>(xs)}・{@code new Stack<T>(xs)}（Stack は最後の要素が上）。 */
    private Object newLine(Object src, boolean queue) {
        if (src instanceof Linq.Seq q && !isCollection(src)) return Linq.newColl(q, queue);
        ScriptColl c = new ScriptColl(queue ? Type.Coll.Kind.QUEUE : Type.Coll.Kind.STACK);
        List<Object> items = src instanceof Linq.ListSkipTakeSeq l ? l.slice() : ScriptSeqs.items(src);
        charge(items.size() / 16);
        c.items.addAll(items);
        return c;
    }

    // ---- 配列・List・IEnumerable ----

    private Object arrayMethod(Fiber f, ScriptArray a, String name, Object[] args) {
        List<Object> items = a.items;
        switch (name) {
            case "Add" -> {
                checkSize(items.size() + 1);
                items.add(args[0]);
                a.version++;
                return null;
            }
            case "AddRange" -> {
                // C# の List<T>.AddRange: ICollection（配列・List・Keys・配列の Skip/Take）は数を読んで写し（0 個なら版は進めない）、
                // ほかの並びは列挙して 1 つずつ Add（版も 1 つずつ進む）
                Object src = args[0];
                if (src == null) throw ScriptError.argumentNull("collection");
                if (src instanceof Linq.Seq q && !(q instanceof Linq.ListSkipTakeSeq)) return startLinq(f, Linq.addAll(a, q, false), null);
                List<Object> more = src instanceof Linq.ListSkipTakeSeq l ? l.slice() : new ArrayList<>(ScriptSeqs.items(src));
                if (more.isEmpty()) return null;
                checkSize(items.size() + more.size());
                charge(more.size() / 16);
                items.addAll(more);
                a.version++;
                return null;
            }
            case "Insert" -> {
                int i = (Integer) args[0];
                if (i < 0 || i > items.size()) throw outOfRange("Insert", "index " + i, "Count " + items.size());
                checkSize(items.size() + 1);
                items.add(i, args[1]);
                a.version++;
                return null;
            }
            case "Remove" -> {
                charge(items.size() / 16);
                int i = a.indexOf(args[0]);
                if (i < 0) return false;
                items.remove(i);
                a.version++;
                return true;
            }
            case "RemoveAt" -> {
                int i = (Integer) args[0];
                if (i < 0 || i >= items.size()) throw outOfRange("RemoveAt", "index " + i, "Count " + items.size());
                items.remove(i);
                a.version++;
                return null;
            }
            case "Clear" -> {
                items.clear();
                a.version++;
                return null;
            }
            case "Reverse" -> {
                java.util.Collections.reverse(items);
                a.version++;
                return null;
            }
            case "IndexOf" -> {
                charge(items.size() / 16);
                return a.indexOf(args[0]);
            }
            case "GetRange" -> {
                int i = (Integer) args[0];
                int n = (Integer) args[1];
                if (i < 0 || n < 0 || items.size() - i < n) {
                    ScriptError e = outOfRange("GetRange", "index " + i, "count " + n, "Count " + items.size());
                    throw i < 0 || n < 0 ? e : e.as("ArgumentException"); // C# と同じく、負の数でなければ ArgumentException
                }
                charge(n / 16);
                return new ScriptArray(new ArrayList<>(items.subList(i, i + n)));
            }
            case "Find", "FindIndex", "FindAll", "Exists", "TrueForAll", "ConvertAll", "ForEach" -> {
                return pushLoop(f, loopKind(name), a, args[0], name.equals("ForEach"));
            }
            default -> {
                return linqMethod(f, a, name, args);
            }
        }
    }

    // ---- LINQ（PC-6c。Linq が .NET の System.Linq を写す） ----

    /**
     * 配列・List・辞書の Keys・Values・LINQ の並びの LINQ のメソッド。並びを作るもの（Where・Select など）は値をそのまま返し、
     * 読むもの（ToList・First など）は {@link Linq.Co} を動かす（関数を呼ぶなら {@link LinqFrame} を積んで {@link #PUSHED}）。
     * コンパイラーは名前の後ろに {@code $型}（集計の型。Sum$int など）・{@code $d}（既定値を渡す OrDefault）を付け、
     * 先頭の {@code $} は拡張メソッドの印（List の同名のメソッドと分ける {@code $Reverse}、受け手が null のときの例外）と、並びからの作り方
     * （{@code $NewList}・{@code $NewSet}）。
     */
    private Object linqMethod(Fiber f, Object recv, String name, Object[] args) {
        String base = name.charAt(0) == '$' ? name.substring(1) : name;
        String tag = null;
        int dollar = base.indexOf('$');
        if (dollar > 0) {
            tag = base.substring(dollar + 1);
            base = base.substring(0, dollar);
        }
        Object r = switch (base) {
            case "Where" -> Linq.where(recv, args[0]);
            case "Select" -> Linq.select(recv, args[0]);
            case "Skip" -> Linq.skip(recv, (Integer) args[0]);
            case "Take" -> Linq.take(recv, (Integer) args[0]);
            case "OrderBy", "OrderByDescending" -> {
                Linq.requireFunction(args[0], "keySelector");
                yield new Linq.OrderedSeq(recv, new Object[]{args[0]}, new int[]{base.equals("OrderBy") ? 0 : 1});
            }
            case "ThenBy", "ThenByDescending" -> {
                Linq.requireFunction(args[0], "keySelector");
                if (!(recv instanceof Linq.OrderedSeq o)) throw new ScriptError(RuntimeCode.MISSING_NATIVE, "IEnumerable." + base);
                yield o.thenBy(args[0], base.equals("ThenByDescending"));
            }
            case "Distinct" -> new Linq.DistinctSeq(recv);
            case "Reverse" -> new Linq.ReverseSeq(recv);
            case "ToList", "ToArray" -> Linq.toListOf(recv);
            case "NewList" -> newList(recv);
            case "NewSet" -> newSet(recv, true);
            case "SetOf" -> newSet(recv, false);
            case "NewQueue" -> newLine(recv, true);
            case "NewStack" -> newLine(recv, false);
            case "Count" -> args.length == 0 ? Linq.countOf(recv) : whereScan(recv, args[0], Linq.Scan.COUNT);
            case "Any" -> args.length == 0 ? Linq.anyOf(recv) : whereScan(recv, args[0], Linq.Scan.ANY);
            case "All" -> whereScan(recv, args[0], Linq.Scan.ALL);
            case "Contains" -> Linq.containsOf(recv, args[0]);
            case "First" -> args.length == 0
                    ? new Linq.Post(Linq.firstOf(recv), Linq.Post.OR_THROW, 0, 0)
                    : new Linq.Post(whereScan(recv, args[0], Linq.Scan.FIRST), Linq.Post.OR_THROW_MATCH, 0, 0);
            case "Last" -> args.length == 0
                    ? new Linq.Post(Linq.lastOf(recv), Linq.Post.OR_THROW, 0, 0)
                    : new Linq.Post(Linq.lastWhere(recv, args[0]), Linq.Post.OR_THROW_MATCH, 0, 0);
            case "Single" -> args.length == 0
                    ? new Linq.Post(Linq.singleOf(recv), Linq.Post.OR_THROW, 0, 0)
                    : new Linq.Post(whereScan(recv, args[0], Linq.Scan.SINGLE), Linq.Post.OR_THROW_MATCH, 0, 0);
            case "FirstOrDefault", "LastOrDefault", "SingleOrDefault" -> orDefault(recv, base, tag, args);
            case "ToDictionary" -> {
                if (args.length > 1) Linq.requireFunction(args[1], "elementSelector");
                yield Linq.toDictionary(recv, args[0], args.length > 1 ? args[1] : null);
            }
            case "Sum", "Average", "Min", "Max" -> {
                Object selector = args.length > 0 ? args[0] : null;
                if (args.length > 0) Linq.requireFunction(selector, "selector");
                yield Linq.Scan.aggregate(Linq.enumOf(recv), selector, Linq.aggregateKind(base, tag == null ? "int" : tag));
            }
            default -> throw new ScriptError(RuntimeCode.MISSING_NATIVE, "IEnumerable." + base);
        };
        if (r instanceof Linq.Co co) return startLinq(f, co, null);
        return r;
    }

    /** 条件を 1 つ渡す読み方（Count(pred)・Any(pred)・All・First(pred)・Single(pred)）。配列・List は span、ほかは列挙子。 */
    private static Linq.Co whereScan(Object recv, Object predicate, int mode) {
        Linq.requireFunction(predicate, "predicate");
        return new Linq.Scan(Linq.enumOf(recv), new Object[]{predicate}, Linq.NO_FNS, mode);
    }

    /** FirstOrDefault・LastOrDefault・SingleOrDefault（{@code $d} は既定値を渡す形。見つからなければ既定値か null）。 */
    private static Linq.Co orDefault(Object recv, String base, String tag, Object[] args) {
        Object predicate = null;
        Object fallback = null;
        boolean hasPredicate = false;
        if (args.length == 2) {
            predicate = args[0];
            fallback = args[1];
            hasPredicate = true;
        } else if (args.length == 1) {
            boolean isDefault = "d".equals(tag) || (tag == null && !(args[0] instanceof Closure || args[0] instanceof MethodRef));
            if (isDefault) {
                fallback = args[0];
            } else {
                predicate = args[0];
                hasPredicate = true;
            }
        }
        Linq.Co inner;
        if (!hasPredicate) {
            inner = switch (base) {
                case "FirstOrDefault" -> Linq.firstOf(recv);
                case "LastOrDefault" -> Linq.lastOf(recv);
                default -> Linq.singleOf(recv);
            };
        } else {
            inner = switch (base) {
                case "FirstOrDefault" -> whereScan(recv, predicate, Linq.Scan.FIRST);
                case "LastOrDefault" -> Linq.lastWhere(recv, predicate);
                default -> whereScan(recv, predicate, Linq.Scan.SINGLE);
            };
        }
        return Linq.Post.orDefault(inner, fallback);
    }

    /** {@code new List<T>(並び)}（ICollection は写し、ほかは列挙して 1 つずつ Add。C# の List の作り方と同じ）。 */
    private static Object newList(Object src) {
        return switch (src) {
            case Linq.ListSkipTakeSeq l -> new ScriptArray(l.slice());
            case Linq.Seq q -> Linq.addAll(new ScriptArray(), q, true);
            default -> Linq.toListOf(src);
        };
    }

    /** LINQ の処理を始める。関数を呼ばずに終われば結果、呼ぶなら枠を積んで {@link #PUSHED}。 */
    private Object startLinq(Fiber f, Linq.Co co, Linq.En target) {
        Linq.Run run = new Linq.Run(co, target);
        linqCtx.run = run;
        Object r = co.run(linqCtx);
        if (r != Linq.PENDING) return r;
        if (f.frames.size() >= limits.maxFrames()) throw new ScriptError(RuntimeCode.RECURSION_LIMIT, limits.maxFrames());
        f.frames.add(new LinqFrame(run));
        return PUSHED;
    }

    /** LINQ の枠を 1 歩進める（頼まれた関数を呼ぶか、結果を受けて続きを動かす）。 */
    private Object advanceLinq(Fiber f, LinqFrame lf) {
        Linq.Run run = lf.run;
        if (run.pending) {
            run.pending = false;
            Object fn = run.fn;
            Object arg = run.arg;
            run.fn = null;
            run.arg = null;
            Object r = invoke(f, fn, new Object[]{arg});
            if (r == PUSHED || r == SPAWNED) return r;
            run.result = r;
            run.hasResult = true;
            return null;
        }
        linqCtx.run = run;
        Object r = run.co.run(linqCtx);
        if (r == Linq.PENDING) return null;
        f.frames.remove(f.frames.size() - 1);
        if (run.target != null) run.target.ready = r == Boolean.TRUE ? 1 : 2;
        else deliver(f, r);
        return null;
    }

    private final LinqCtx linqCtx = new LinqCtx();

    /** {@link Linq.Ctx} の実装（今動かしている {@link Linq.Run} に関数の呼び出しを頼む）。 */
    private final class LinqCtx implements Linq.Ctx {
        Linq.Run run;

        @Override
        public void request(Object fn, Object arg) {
            if (fn == null) throw new ScriptError(RuntimeCode.NULL_REFERENCE, "function");
            run.fn = fn;
            run.arg = arg;
            run.pending = true;
        }

        @Override
        public Object take() {
            if (!run.hasResult) throw new IllegalStateException("no result for LINQ");
            Object v = run.result;
            run.result = null;
            run.hasResult = false;
            return v;
        }

        @Override
        public void charge(long units) {
            Interpreter.this.charge(units);
        }

        @Override
        public void checkSize(int n) {
            Interpreter.this.checkSize(n);
        }

        @Override
        public int maxStringLength() {
            return limits.maxStringLength();
        }
    }

    private static LoopFrame.Kind loopKind(String name) {
        return switch (name) {
            case "Find" -> LoopFrame.Kind.FIND;
            case "FindIndex" -> LoopFrame.Kind.FIND_INDEX;
            case "FindAll" -> LoopFrame.Kind.FIND_ALL;
            case "Exists" -> LoopFrame.Kind.EXISTS;
            case "TrueForAll" -> LoopFrame.Kind.TRUE_FOR_ALL;
            case "ConvertAll" -> LoopFrame.Kind.CONVERT_ALL;
            default -> LoopFrame.Kind.FOR_EACH;
        };
    }

    /** {@code Array.Exists(xs, f)} などの静的なメソッド（配列は大きさが変わらないので版は見ない）。 */
    private Object arrayStatic(Fiber f, String name, Object[] args) {
        if (!(args[0] instanceof ScriptArray a)) throw ScriptError.argumentNull("Array." + name);
        if (args[1] == null) throw ScriptError.argumentNull("Array." + name);
        return pushLoop(f, loopKind(name), a, args[1], false);
    }

    /**
     * 関数を要素ごとに呼ぶ枠を積む。C# の {@code List<T>} と同じく、毎回その時の要素数まで読む（途中で足した要素も読む）。
     * {@code checkVersion} なら（{@code List<T>.ForEach}）、途中で List が変わったら誤りにする。
     */
    private Object pushLoop(Fiber f, LoopFrame.Kind kind, ScriptArray a, Object function, boolean checkVersion) {
        if (function == null) throw ScriptError.argumentNull("match");
        if (f.frames.size() >= limits.maxFrames()) throw new ScriptError(RuntimeCode.RECURSION_LIMIT, limits.maxFrames());
        ScriptArray out = kind == LoopFrame.Kind.CONVERT_ALL || kind == LoopFrame.Kind.FIND_ALL ? new ScriptArray() : null;
        f.frames.add(new LoopFrame(kind, a, function, checkVersion ? a.version : -1, 0, out));
        return PUSHED;
    }

    /** 配列の関数の枠を 1 歩進める。関数を呼んだら {@link #PUSHED}・{@link #SPAWNED}、それ以外は null。 */
    private Object advanceLoop(Fiber f, LoopFrame lf) {
        if (lf.hasResult) {
            Object r = lf.result;
            lf.hasResult = false;
            lf.result = null;
            Object item = lf.current;
            switch (lf.kind) {
                case CONVERT_ALL -> {
                    checkSize(lf.out.items.size() + 1);
                    lf.out.items.add(r);
                }
                case FIND_ALL -> {
                    if ((Boolean) r) lf.out.items.add(item);
                }
                case FIND -> {
                    if ((Boolean) r) return finishLoop(f, item);
                }
                case FIND_INDEX -> {
                    if ((Boolean) r) return finishLoop(f, lf.index);
                }
                case EXISTS -> {
                    if ((Boolean) r) return finishLoop(f, Boolean.TRUE);
                }
                case TRUE_FOR_ALL -> {
                    if (!(Boolean) r) return finishLoop(f, Boolean.FALSE);
                }
                case FOR_EACH -> {
                }
            }
            lf.index++;
        }
        boolean changed = lf.version >= 0 && lf.version != lf.source.version;
        if (changed || lf.index >= lf.source.items.size()) {
            if (changed) throw new ScriptError(RuntimeCode.COLLECTION_MODIFIED);
            return finishLoop(f, switch (lf.kind) {
                case CONVERT_ALL, FIND_ALL -> lf.out;
                case FIND_INDEX -> -1;
                case EXISTS -> Boolean.FALSE;
                case TRUE_FOR_ALL -> Boolean.TRUE;
                default -> null;
            });
        }
        lf.current = lf.source.items.get(lf.index);
        Object r = invoke(f, lf.function, new Object[]{lf.current});
        if (r == PUSHED || r == SPAWNED) return r;
        lf.result = r;
        lf.hasResult = true;
        return null;
    }

    private Object finishLoop(Fiber f, Object value) {
        f.frames.remove(f.frames.size() - 1);
        deliver(f, value);
        return null;
    }

    // ---- Dictionary ----

    private static Object dictKey(Object key, String what) {
        if (key == null) throw ScriptError.argumentNull(what + " key");
        return ScriptSeqs.key(key);
    }

    private Object getItem(Object obj, Object key) {
        if (!(obj instanceof ScriptMap m)) throw new ScriptError(RuntimeCode.NULL_REFERENCE, "[" + Values.display(key) + "]");
        Object k = dictKey(key, "Dictionary");
        if (!m.entries.containsKey(k)) throw new ScriptError(RuntimeCode.KEY_NOT_FOUND, Values.display(key));
        return m.entries.get(k);
    }

    private void setItem(Object obj, Object key, Object v) {
        if (!(obj instanceof ScriptMap m)) throw new ScriptError(RuntimeCode.NULL_REFERENCE, "[" + Values.display(key) + "]");
        Object k = dictKey(key, "Dictionary");
        // 新しい鍵だけ版を進める。既存の鍵の書き換えは列挙を止めない（.NET 10 で確かめた。試験 CSharpRunTest）
        if (!m.entries.containsKey(k)) {
            checkSize(m.entries.size() + 1);
            m.version++;
        }
        m.entries.put(k, v);
    }

    private Object mapMethod(Fiber f, ScriptMap m, String name, Object[] args) {
        Map<Object, Object> e = m.entries;
        return switch (name) {
            case "Add" -> {
                Object k = dictKey(args[0], "Add");
                if (e.containsKey(k)) throw new ScriptError(RuntimeCode.DUPLICATE_KEY, Values.display(args[0]));
                checkSize(e.size() + 1);
                e.put(k, args[1]);
                m.version++;
                yield null;
            }
            case "ContainsKey" -> e.containsKey(dictKey(args[0], "ContainsKey"));
            case "ContainsValue" -> {
                charge(e.size() / 16);
                for (Object v : e.values()) if (ScriptSeqs.itemEquals(v, args[0])) yield true;
                yield false;
            }
            case "Remove" -> {
                Object k = dictKey(args[0], "Remove");
                boolean had = e.containsKey(k);
                e.remove(k);
                yield had;
            }
            case "Clear" -> {
                // 版は進めない（.NET Core 3.0 以降と同じ。foreach は消えた鍵を読まずに終わる）
                e.clear();
                yield null;
            }
            case "GetValueOrDefault", "$GetValueOrDefault" -> e.get(dictKey(args[0], "GetValueOrDefault"));
            // LINQ は KeyValuePair<K, V> の並びとして（PC-6e）
            default -> linqMethod(f, ScriptView.pairs(m), name, args);
        };
    }

    private void charge(long units) {
        if (units > 0 && budget != null) budget.remaining -= units;
    }

    private void checkSize(int n) {
        if (n > limits.maxCollectionSize()) throw new ScriptError(RuntimeCode.COLLECTION_TOO_LARGE, limits.maxCollectionSize());
    }

    // ==================================================================
    // json の境界
    // ==================================================================

    /** 誤りの文言に出す値の説明（{@code string "120"}・{@code int 5}・{@code object}）。 */
    static String describe(Object v) {
        return switch (v) {
            case null -> "null";
            case String s -> {
                StringBuilder sb = new StringBuilder("string ");
                Values.quote(sb, s.length() > 40 ? s.substring(0, 37) + "..." : s);
                yield sb.toString();
            }
            case Integer i -> "int " + i;
            case Double d -> "double " + Values.formatDouble(d);
            case Boolean b -> "bool " + b;
            case Character c -> "char " + com.nishiyu.lunex.script.lang.syntax.Formatter.quote(c);
            default -> Values.typeName(v);
        };
    }

    /** 型のパターンの判定（PC-6b。{@link Op#IS_TYPE}）。ホストの値は宣言の型の親をたどって比べる。 */
    private boolean isType(Object v, Type t) {
        if (v == null) return false;
        return switch (t) {
            case Type.Prim p when p == Types.INT -> v instanceof Integer;
            case Type.Prim p when p == Types.DOUBLE -> v instanceof Double;
            case Type.Prim p when p == Types.BOOL -> v instanceof Boolean;
            case Type.Prim p when p == Types.STRING -> v instanceof String;
            case Type.Prim p when p == Types.CHAR -> v instanceof Character;
            case Type.EnumType et -> v instanceof EnumValue ev && ev.type().equals(et);
            case Type.Opaque o -> v instanceof HostValue h && natives.isA(h.hostType(), o.name())
                    || v instanceof ScriptError e && Exceptions.isA(e.exceptionType(), o.name());
            case Type.Obj o when o.name() != null -> v instanceof ScriptMap m && o.name().equals(m.record());
            default -> true;
        };
    }

    /** dynamic の値が型 {@code t} に合うか確かめる（double の場所へは int を double にして返す）。 */
    Object checkJson(Object v, Type t, String path) {
        if (t instanceof Type.Union u) {
            if (v == null && u.members().contains(Types.NULL)) return null;
            Type nn = Types.nonNull(t);
            if (!(nn instanceof Type.Union rest)) return checkJson(v, nn, path);
            for (Type m : rest.members()) {
                try {
                    return checkJson(v, m, path);
                } catch (ScriptError ignored) {
                    // 次の型を試す
                }
            }
            throw mismatch(path, t, v);
        }
        switch (t) {
            case Type.Prim p -> {
                boolean ok = switch (p) {
                    case INT -> v instanceof Integer;
                    case DOUBLE -> v instanceof Number;
                    case BOOL -> v instanceof Boolean;
                    case STRING -> v instanceof String;
                    case CHAR -> v instanceof Character;
                };
                if (!ok) throw mismatch(path, t, v);
                return p == Type.Prim.DOUBLE ? (Object) ((Number) v).doubleValue() : v;
            }
            case Type.StringLiteral s -> {
                if (!s.value().equals(v)) throw mismatch(path, t, v);
                return v;
            }
            case Type.Special s -> {
                if (s == Types.NULL && v != null) throw mismatch(path, t, v);
                return v;
            }
            case Type.Array a -> {
                return checkJsonItems(v, t, a.element(), path);
            }
            case Type.ListOf l -> {
                return checkJsonItems(v, t, l.element(), path);
            }
            case Type.Seq q -> {
                return checkJsonItems(v, t, q.element(), path);
            }
            case Type.MapOf m -> {
                if (!(v instanceof ScriptMap map)) throw mismatch(path, t, v);
                charge(map.entries.size());
                // record を含むなら写しを作る（dynamic の値と分ける。下の Type.Obj を見る）
                ScriptMap copy = RecordTags.needs(m.value()) ? new ScriptMap() : null;
                for (Map.Entry<Object, Object> e : map.entries.entrySet()) {
                    Object x = checkJson(e.getValue(), m.value(), path + "[" + Values.toJsonText(Values.display(e.getKey())) + "]");
                    if (copy != null) copy.entries.put(e.getKey(), x);
                }
                return copy != null ? copy : v;
            }
            case Type.Obj o -> {
                if (!(v instanceof ScriptMap map)) throw mismatch(path, t, v);
                // dynamic に入れた record を戻すときは同じ値（違う record なら誤り。C# の変換と同じ。PC-6d）
                if (map.record != null) {
                    if (!map.record.equals(o.name())) throw mismatch(path, t, v);
                    return map;
                }
                // record は dynamic の値の写しにする（C# の JsonSerializer.Deserialize<T> と同じく、新しい値。元の dynamic を
                // 書き換えても record は変わらない）。項目は宣言の順で、ない項目（null になりうるもの）は null
                ScriptMap record = new ScriptMap();
                record.record = o.name();
                for (Map.Entry<String, Type.Field> e : o.fields().entrySet()) {
                    String p = path + "." + e.getKey();
                    if (!map.entries.containsKey(e.getKey())) {
                        if (e.getValue().optional() || Types.isNullable(e.getValue().type())) {
                            record.entries.put(e.getKey(), null);
                            continue;
                        }
                        throw new ScriptError(RuntimeCode.JSON_TYPE, p, Types.display(e.getValue().type()), "missing");
                    }
                    record.entries.put(e.getKey(), checkJson(map.entries.get(e.getKey()), e.getValue().type(), p));
                }
                return record;
            }
            // JSON からタプル・KeyValuePair は作れない（検査器も許さない）
            case Type.Tuple x -> throw mismatch(path, t, v);
            case Type.PairOf p -> throw mismatch(path, t, v);
            default -> {
                return v;
            }
        }
    }

    private Object checkJsonItems(Object v, Type t, Type element, String path) {
        if (!(v instanceof ScriptArray arr)) throw mismatch(path, t, v);
        charge(arr.items.size());
        if (!RecordTags.needs(element)) {
            for (int i = 0; i < arr.items.size(); i++) checkJson(arr.items.get(i), element, path + "[" + i + "]");
            return v;
        }
        // record を含む配列は写しにする（要素の record が dynamic の値の写しになるため）
        List<Object> items = new ArrayList<>(arr.items.size());
        for (int i = 0; i < arr.items.size(); i++) items.add(checkJson(arr.items.get(i), element, path + "[" + i + "]"));
        return new ScriptArray(items);
    }

    private static ScriptError mismatch(String path, Type t, Object v) {
        return new ScriptError(RuntimeCode.JSON_TYPE, path, Types.display(t), describe(v));
    }
}
