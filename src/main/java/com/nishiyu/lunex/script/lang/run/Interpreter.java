package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.compile.CompiledProgram;
import com.nishiyu.lunex.script.lang.compile.FunctionProto;
import com.nishiyu.lunex.script.lang.compile.Op;
import com.nishiyu.lunex.script.lang.run.Fiber.Frame;
import com.nishiyu.lunex.script.lang.run.Fiber.LoopFrame;
import com.nishiyu.lunex.script.lang.run.Fiber.ScriptFrame;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.Types;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
 *   <li>誤りはそのタスクを失敗にし、起きたときに 1 度だけホストへ通知する。{@code await} で待っていた側へは失敗として伝える</li>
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
            fail(f, e);
            return Outcome.DONE;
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
            if (top instanceof LoopFrame lf) {
                try {
                    Object r = advanceLoop(f, lf);
                    if (r == SPAWNED) return Outcome.SPAWN;
                } catch (ScriptError e) {
                    fail(f, at(e, f));
                    return Outcome.DONE;
                } catch (RuntimeException e) {
                    fail(f, at(internal(e), f));
                    return Outcome.DONE;
                }
                continue;
            }
            ScriptFrame fr = (ScriptFrame) top;
            int pc = fr.pc;
            try {
                Outcome o = exec(f, fr, pc);
                if (o != null) return o;
            } catch (ScriptError e) {
                fail(f, e.at(fr.proto.spanAt(pc), fr.proto.name));
                return Outcome.DONE;
            } catch (RuntimeException e) {
                fail(f, internal(e).at(fr.proto.spanAt(pc), fr.proto.name));
                return Outcome.DONE;
            }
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
            case Op.CALL, Op.CALL_METHOD -> true;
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

    private static ScriptError internal(RuntimeException e) {
        return new ScriptError(RuntimeCode.HOST_ERROR, "runtime", e.getClass().getSimpleName() + ": " + e.getMessage());
    }

    /** 呼んだ関数の結果を、呼び出し元の枠へ渡す。 */
    private void deliver(Fiber f, Object v) {
        Frame top = f.top();
        if (top instanceof ScriptFrame sf) {
            sf.push(v);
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
                boolean eq = Values.equal(a, b);
                fr.push(code[pc] == Op.EQ ? eq : !eq);
                fr.pc = pc + 1;
            }
            case Op.CONCAT -> {
                Object b = fr.pop();
                Object a = fr.pop();
                String s = Values.display(a).concat(Values.display(b));
                inst.checkString(s);
                fr.push(s);
                fr.pc = pc + 1;
            }
            case Op.INTERP -> {
                int n = code[pc + 1];
                String[] parts = new String[n];
                for (int i = n - 1; i >= 0; i--) parts[i] = Values.display(fr.pop());
                String s = String.join("", parts);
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
                    if (obj == null) throw new ScriptError(RuntimeCode.NULL_REFERENCE, name);
                    throw new ScriptError(RuntimeCode.JSON_NOT_CONTAINER, name, Values.typeName(obj));
                }
                if (!m.entries.containsKey(name)) checkSize(m.entries.size() + 1);
                m.entries.put(name, v);
                fr.push(v);
                fr.pc = pc + 2;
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
                if (recv == null) throw new ScriptError(RuntimeCode.NULL_REFERENCE, name);
                return afterCall(fr, callMethod(f, recv, name, args));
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
                for (int i = 0; i < n; i++) m.entries.put(program.name(code[pc + 2 + i]), values[i]);
                fr.push(m);
                fr.pc = pc + 2 + n;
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
                        fail(f, t.error.at(fr.proto.spanAt(pc), fr.proto.name));
                        return Outcome.DONE;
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
                else if (v == null) throw new ScriptError(RuntimeCode.NULL_REFERENCE, "foreach");
                else throw new ScriptError(RuntimeCode.JSON_TYPE, "foreach", "array", describe(v));
                fr.pc = pc + 1;
            }
            default -> throw new IllegalStateException("bad opcode " + code[pc] + " at " + pc);
        }
        return null;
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
        Object r;
        try {
            r = e.function().call(new NativeCall(inst, budget, e.key(), receiver, args));
        } catch (ScriptError se) {
            throw se;
        } catch (RuntimeException ex) {
            throw new ScriptError(RuntimeCode.HOST_ERROR, e.key(), ex.getMessage());
        }
        try {
            return Values.fromJava(r);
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
            case String s -> name.equals("length") ? (Object) s.length() : new MethodRef(s, name);
            case ScriptArray a -> name.equals("length") ? (Object) a.items.size() : new MethodRef(a, name);
            case ScriptMap m -> name.equals("size") ? (Object) m.entries.size() : new MethodRef(m, name);
            case Namespace n -> {
                Natives.Entry e = natives.entry(n.name() + "." + name);
                if (e != null && e.property()) yield callNative(e, n.name() + "." + name, n, new Object[0]);
                yield new MethodRef(n, name);
            }
            case HostValue h -> {
                Natives.Entry e = natives.hostMember(h.hostType(), name);
                if (e != null && e.property()) yield callNative(e, h.hostType() + "." + name, h, new Object[0]);
                yield new MethodRef(h, name);
            }
            default -> new MethodRef(recv, name);
        };
    }

    private Object getField(Object recv, String name) {
        if (recv instanceof ScriptMap m) return m.entries.get(name);
        if (recv == null) throw new ScriptError(RuntimeCode.NULL_REFERENCE, name);
        throw new ScriptError(RuntimeCode.JSON_NOT_CONTAINER, name, describe(recv));
    }

    private Object getIndex(Object obj, Object idx) {
        switch (obj) {
            case null -> throw new ScriptError(RuntimeCode.NULL_REFERENCE, "[" + Values.display(idx) + "]");
            case ScriptArray a -> {
                if (!(idx instanceof Integer i)) throw new ScriptError(RuntimeCode.JSON_TYPE, "[" + Values.display(idx) + "]", "int", describe(idx));
                if (i < 0 || i >= a.items.size()) throw new ScriptError(RuntimeCode.INDEX_OUT_OF_RANGE, i, a.items.size());
                return a.items.get(i);
            }
            case String s -> {
                int i = (Integer) idx;
                if (i < 0 || i >= s.length()) throw new ScriptError(RuntimeCode.INDEX_OUT_OF_RANGE, i, s.length());
                return String.valueOf(s.charAt(i));
            }
            case ScriptMap m -> {
                if (!(idx instanceof String)) throw new ScriptError(RuntimeCode.JSON_TYPE, "[" + Values.display(idx) + "]", "string", describe(idx));
                return m.entries.get(idx);
            }
            default -> throw new ScriptError(RuntimeCode.JSON_NOT_CONTAINER, "[" + Values.display(idx) + "]", describe(obj));
        }
    }

    private void setIndex(Object obj, Object idx, Object v) {
        switch (obj) {
            case null -> throw new ScriptError(RuntimeCode.NULL_REFERENCE, "[" + Values.display(idx) + "]");
            case ScriptArray a -> {
                if (!(idx instanceof Integer i)) throw new ScriptError(RuntimeCode.JSON_TYPE, "[" + Values.display(idx) + "]", "int", describe(idx));
                if (i < 0 || i >= a.items.size()) throw new ScriptError(RuntimeCode.INDEX_OUT_OF_RANGE, i, a.items.size());
                a.items.set(i, v);
            }
            case ScriptMap m -> {
                if (!(idx instanceof String)) throw new ScriptError(RuntimeCode.JSON_TYPE, "[" + Values.display(idx) + "]", "string", describe(idx));
                if (!m.entries.containsKey(idx)) checkSize(m.entries.size() + 1);
                m.entries.put(idx, v);
            }
            default -> throw new ScriptError(RuntimeCode.JSON_NOT_CONTAINER, "[" + Values.display(idx) + "]", describe(obj));
        }
    }

    /** 値の型が持つ関数を呼ぶ（文字列・数・配列・Map は実行器、ホストの値・API の入れ物は登録した関数）。 */
    private Object callMethod(Fiber f, Object recv, String name, Object[] args) {
        return switch (recv) {
            case Namespace n -> callNative(natives.entry(n.name() + "." + name), n.name() + "." + name, n, args);
            case HostValue h -> callNative(natives.hostMember(h.hostType(), name), h.hostType() + "." + name, h, args);
            case String s -> stringMethod(s, name, args);
            case Integer i -> numberMethod(i, name, args);
            case Double d -> numberMethod(d, name, args);
            case ScriptArray a -> arrayMethod(f, a, name, args);
            case ScriptMap m -> mapMethod(m, name, args);
            default -> throw new ScriptError(RuntimeCode.MISSING_NATIVE, Values.typeName(recv) + "." + name);
        };
    }

    // ---- 文字列・数 ----

    private static boolean present(Object[] args, int i) {
        return i < args.length && args[i] != Values.UNSET && args[i] != null;
    }

    private Object stringMethod(String s, String name, Object[] args) {
        charge(s.length() / 32);
        Object r = switch (name) {
            case "includes" -> s.contains((String) args[0]);
            case "startsWith" -> s.startsWith((String) args[0]);
            case "endsWith" -> s.endsWith((String) args[0]);
            case "indexOf" -> s.indexOf((String) args[0]);
            case "slice" -> {
                int len = s.length();
                int start = clampIndex((Integer) args[0], len);
                int end = present(args, 1) ? clampIndex((Integer) args[1], len) : len;
                yield start >= end ? "" : s.substring(start, end);
            }
            case "toUpperCase" -> s.toUpperCase(Locale.ROOT);
            case "toLowerCase" -> s.toLowerCase(Locale.ROOT);
            case "trim" -> s.strip();
            case "split" -> split(s, (String) args[0]);
            case "replaceAll" -> {
                String search = (String) args[0];
                yield search.isEmpty() ? s : s.replace(search, (String) args[1]);
            }
            case "padStart" -> {
                int len = (Integer) args[0];
                String fill = present(args, 1) ? (String) args[1] : " ";
                if (len > limits.maxStringLength()) throw new ScriptError(RuntimeCode.STRING_TOO_LONG, limits.maxStringLength());
                if (s.length() >= len || fill.isEmpty()) yield s;
                StringBuilder sb = new StringBuilder();
                while (sb.length() < len - s.length()) sb.append(fill);
                sb.setLength(len - s.length());
                yield sb + s;
            }
            case "toString" -> s;
            default -> throw new ScriptError(RuntimeCode.MISSING_NATIVE, "string." + name);
        };
        if (r instanceof String str) inst.checkString(str);
        return r;
    }

    private ScriptArray split(String s, String sep) {
        List<Object> parts = new ArrayList<>();
        if (sep.isEmpty()) {
            for (int i = 0; i < s.length(); i++) parts.add(String.valueOf(s.charAt(i)));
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

    /** JS の slice と同じ添字（負なら後ろから数え、範囲に収める）。 */
    private static int clampIndex(int i, int len) {
        if (i < 0) return Math.max(0, len + i);
        return Math.min(i, len);
    }

    private static Object numberMethod(Number n, String name, Object[] args) {
        return switch (name) {
            case "toString" -> Values.display(n);
            case "toFixed" -> {
                int digits = (Integer) args[0];
                if (digits < 0 || digits > 20) throw new ScriptError(RuntimeCode.HOST_ERROR, "toFixed", "digits must be 0-20");
                double d = n.doubleValue();
                if (Double.isNaN(d) || Double.isInfinite(d)) yield Values.formatDouble(d);
                yield new BigDecimal(d).setScale(digits, RoundingMode.HALF_UP).toPlainString();
            }
            default -> throw new ScriptError(RuntimeCode.MISSING_NATIVE, Values.typeName(n) + "." + name);
        };
    }

    // ---- 配列 ----

    private Object arrayMethod(Fiber f, ScriptArray a, String name, Object[] args) {
        List<Object> items = a.items;
        switch (name) {
            case "push" -> {
                checkSize(items.size() + 1);
                items.add(args[0]);
                return null;
            }
            case "pop" -> {
                return items.isEmpty() ? null : items.remove(items.size() - 1);
            }
            case "indexOf", "includes" -> {
                charge(items.size() / 16);
                int found = -1;
                for (int i = 0; i < items.size(); i++) {
                    if (Values.equal(items.get(i), args[0])) {
                        found = i;
                        break;
                    }
                }
                return name.equals("indexOf") ? (Object) found : (Object) (found >= 0);
            }
            case "join" -> {
                charge(items.size() / 16);
                String sep = present(args, 0) ? (String) args[0] : ",";
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < items.size(); i++) {
                    if (i > 0) sb.append(sep);
                    Object v = items.get(i);
                    if (v != null) sb.append(Values.display(v));
                    if (sb.length() > limits.maxStringLength()) throw new ScriptError(RuntimeCode.STRING_TOO_LONG, limits.maxStringLength());
                }
                return sb.toString();
            }
            case "slice" -> {
                charge(items.size() / 16);
                int len = items.size();
                int start = present(args, 0) ? clampIndex((Integer) args[0], len) : 0;
                int end = present(args, 1) ? clampIndex((Integer) args[1], len) : len;
                return new ScriptArray(start >= end ? List.of() : new ArrayList<>(items.subList(start, end)));
            }
            case "map", "filter", "find", "some", "every", "forEach" -> {
                LoopFrame.Kind kind = switch (name) {
                    case "map" -> LoopFrame.Kind.MAP;
                    case "filter" -> LoopFrame.Kind.FILTER;
                    case "find" -> LoopFrame.Kind.FIND;
                    case "some" -> LoopFrame.Kind.SOME;
                    case "every" -> LoopFrame.Kind.EVERY;
                    default -> LoopFrame.Kind.FOR_EACH;
                };
                if (f.frames.size() >= limits.maxFrames()) throw new ScriptError(RuntimeCode.RECURSION_LIMIT, limits.maxFrames());
                ScriptArray out = kind == LoopFrame.Kind.MAP || kind == LoopFrame.Kind.FILTER ? new ScriptArray() : null;
                f.frames.add(new LoopFrame(kind, a, args[0], items.size(), 0, out));
                return PUSHED;
            }
            default -> throw new ScriptError(RuntimeCode.MISSING_NATIVE, "array." + name);
        }
    }

    /** 配列の関数の枠を 1 歩進める。関数を呼んだら {@link #PUSHED}・{@link #SPAWNED}、それ以外は null。 */
    private Object advanceLoop(Fiber f, LoopFrame lf) {
        if (lf.hasResult) {
            Object r = lf.result;
            lf.hasResult = false;
            lf.result = null;
            Object item = lf.current;
            switch (lf.kind) {
                case MAP -> lf.out.items.add(r);
                case FILTER -> {
                    if ((Boolean) r) lf.out.items.add(item);
                }
                case FIND -> {
                    if ((Boolean) r) return finishLoop(f, item);
                }
                case SOME -> {
                    if ((Boolean) r) return finishLoop(f, Boolean.TRUE);
                }
                case EVERY -> {
                    if (!(Boolean) r) return finishLoop(f, Boolean.FALSE);
                }
                case FOR_EACH -> {
                }
            }
            lf.index++;
        }
        int end = Math.min(lf.end, lf.source.items.size());
        if (lf.index >= end) {
            return finishLoop(f, switch (lf.kind) {
                case MAP, FILTER -> lf.out;
                case SOME -> Boolean.FALSE;
                case EVERY -> Boolean.TRUE;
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

    // ---- Map ----

    private Object mapMethod(ScriptMap m, String name, Object[] args) {
        Map<Object, Object> e = m.entries;
        return switch (name) {
            case "get" -> e.get(args[0]);
            case "has" -> e.containsKey(args[0]);
            case "set" -> {
                if (!e.containsKey(args[0])) checkSize(e.size() + 1);
                e.put(args[0], args[1]);
                yield null;
            }
            case "delete" -> {
                boolean had = e.containsKey(args[0]);
                e.remove(args[0]);
                yield had;
            }
            case "clear" -> {
                e.clear();
                yield null;
            }
            case "keys" -> {
                charge(e.size() / 16);
                yield new ScriptArray(new ArrayList<>(e.keySet()));
            }
            case "values" -> {
                charge(e.size() / 16);
                yield new ScriptArray(new ArrayList<>(e.values()));
            }
            default -> throw new ScriptError(RuntimeCode.MISSING_NATIVE, "Map." + name);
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
            default -> Values.typeName(v);
        };
    }

    /** json の値が型 {@code t} に合うか確かめる（double の場所へは int を double にして返す）。 */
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
                if (!(v instanceof ScriptArray arr)) throw mismatch(path, t, v);
                charge(arr.items.size());
                for (int i = 0; i < arr.items.size(); i++) checkJson(arr.items.get(i), a.element(), path + "[" + i + "]");
                return v;
            }
            case Type.MapOf m -> {
                if (!(v instanceof ScriptMap map)) throw mismatch(path, t, v);
                charge(map.entries.size());
                for (Map.Entry<Object, Object> e : map.entries.entrySet()) {
                    checkJson(e.getValue(), m.value(), path + "[" + Values.toJsonText(Values.display(e.getKey())) + "]");
                }
                return v;
            }
            case Type.Obj o -> {
                if (!(v instanceof ScriptMap map)) throw mismatch(path, t, v);
                for (Map.Entry<String, Type.Field> e : o.fields().entrySet()) {
                    String p = path + "." + e.getKey();
                    if (!map.entries.containsKey(e.getKey())) {
                        if (e.getValue().optional() || Types.isNullable(e.getValue().type())) continue;
                        throw new ScriptError(RuntimeCode.JSON_TYPE, p, Types.display(e.getValue().type()), "missing");
                    }
                    checkJson(map.entries.get(e.getKey()), e.getValue().type(), p);
                }
                return v;
            }
            default -> {
                return v;
            }
        }
    }

    private static ScriptError mismatch(String path, Type t, Object v) {
        return new ScriptError(RuntimeCode.JSON_TYPE, path, Types.display(t), describe(v));
    }
}
