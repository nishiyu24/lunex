package com.nishiyu.lunex.api.bio;

import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.bio.entity.bt.TreeSpec;
import com.nishiyu.lunex.script.lang.decl.Param;
import org.luaj.vm2.*;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.VarArgFunction;

import java.util.*;

/**
 * Lua の {@code bt} テーブル（COMPILATION_SPEC §10.5 PT・決定 LM）。木を組み立てるだけで、ワールドには触れない（決定 LG）。
 * <pre>
 * local tree = bt.priority(
 *     bt.sequence(bt.cond.hurt_by{store = "enemy"}, bt.action.attack_melee{key = "enemy"}),
 *     bt.behavior("lunex:follower"))
 * mob.setTree(tree)
 * </pre>
 * <ul>
 *   <li>組み立て・修飾: {@code bt.sequence / selector / priority / parallel / invert / succeed / loop / retry / cooldown / timeout / guard / behavior}</li>
 *   <li>条件: {@code bt.cond.<名前>}、行動: {@code bt.action.<名前>}（一覧はノード台帳 {@code lunex:bt_node} から作る）</li>
 *   <li>{@code bt.named(名前, ノード)}: 実行中の枝の表示名を付ける</li>
 * </ul>
 * 引数は、名前付きのテーブル（{@code {key = "enemy", distance = 3}}）か、宣言順の位置引数（{@code ("enemy", 3)}）。ノード（子）は
 * 位置引数にもテーブルの配列部分にも書ける（{@code bt.loop(child, 3)} / {@code bt.loop{child, times = 3}}）。
 * 誤り（未知の引数・型違い・必須引数の欠落・子の数）は、その場でノード名と引数名を含む {@link LuaError} になる（決定 LH）。
 * 返す値は不変の宣言（{@link TreeSpec}）を包んだ userdata で、メインスレッドへはその宣言だけを渡す。
 */
public final class BehaviorTreeAPI {

    private BehaviorTreeAPI() {
    }

    private static final LuaTable NODE_META = new LuaTable();

    static {
        NODE_META.set(LuaValue.TOSTRING, new OneArgFunction() {
            @Override
            public LuaValue call(LuaValue self) {
                return LuaValue.valueOf("bt:" + self.checkuserdata(TreeSpec.class));
            }
        });
        NODE_META.set("__name", LuaValue.valueOf("bt.node"));
    }

    /** {@code bt} テーブルを作る（VM ごと）。 */
    public static LuaTable create() {
        LuaTable bt = new LuaTable();
        LuaTable cond = new LuaTable();
        LuaTable action = new LuaTable();
        for (BtNodeSpec spec : BtNodeSpec.all()) {
            LuaTable target = switch (spec.kind()) {
                case COMPOSITE, DECORATOR -> bt;
                case CONDITION -> cond;
                case ACTION -> action;
            };
            target.set(spec.name(), factory(spec));
        }
        bt.set("cond", cond);
        bt.set("action", action);
        bt.set("named", new TwoArgFunction() {
            @Override
            public LuaValue call(LuaValue label, LuaValue node) {
                return wrap(toSpec(node, "bt.named の 2 つ目の引数").named(label.checkjstring()));
            }
        });
        return bt;
    }

    /** ノードの userdata。 */
    public static LuaValue wrap(TreeSpec spec) {
        return new LuaUserdata(spec, NODE_META);
    }

    public static boolean isNode(LuaValue v) {
        return v.isuserdata(TreeSpec.class);
    }

    /** ノードの userdata から宣言を取り出す（ノードでなければ {@link LuaError}）。 */
    public static TreeSpec toSpec(LuaValue v, String what) {
        if (!isNode(v)) throw new LuaError(what + " が bt のノードではない（" + v.typename() + "）");
        return (TreeSpec) v.touserdata(TreeSpec.class);
    }

    /**
     * Java メソッドの引数で受けたノードから宣言を取り出す。luaj は userdata を Java の引数へ渡すときに中身（{@link TreeSpec}）へ
     * 剥がすため、{@code @LuaFunction} の引数は {@code Object} で受けてここへ渡す。
     */
    public static TreeSpec toSpec(Object v, String what) {
        if (v instanceof TreeSpec spec) return spec;
        if (v instanceof LuaValue lua) return toSpec(lua, what);
        throw new LuaError(what + " が bt のノードではない（" + (v == null ? "nil" : v instanceof String ? "string" : v.getClass().getSimpleName()) + "）");
    }

    /** ノード 1 つの生成関数。 */
    static VarArgFunction factory(BtNodeSpec spec) {
        return new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return wrap(build(spec, args));
            }
        };
    }

    /** Lua の引数からノードの宣言を作り、検証する。 */
    public static TreeSpec build(BtNodeSpec spec, Varargs args) {
        Map<String, Object> params = new LinkedHashMap<>();
        List<TreeSpec> children = new ArrayList<>();
        List<Param> declared = spec.params().params();
        int[] positional = {0};
        for (int i = 1; i <= args.narg(); i++) {
            LuaValue v = args.arg(i);
            if (isNode(v)) {
                children.add(toSpec(v, spec.luaName()));
            } else if (v.istable()) {
                LuaTable t = (LuaTable) v;
                int n = t.length();
                for (int j = 1; j <= n; j++) {
                    LuaValue e = t.get(j);
                    if (isNode(e)) children.add(toSpec(e, spec.luaName()));
                    else positional(spec, declared, positional, params, e);
                }
                LuaValue k = LuaValue.NIL;
                while (true) {
                    Varargs next = t.next(k);
                    k = next.arg1();
                    if (k.isnil()) break;
                    if (k.type() == LuaValue.TNUMBER && k.toint() >= 1 && k.toint() <= n && k.todouble() == k.toint()) continue;
                    if (k.type() != LuaValue.TSTRING) throw new LuaError(spec.luaName() + ": 引数のキーは名前（文字列）: " + k.tojstring());
                    params.put(k.tojstring(), toJava(spec, k.tojstring(), next.arg(2)));
                }
            } else if (v.isnil()) {
                positional[0]++; // 省略した位置引数
            } else {
                positional(spec, declared, positional, params, v);
            }
        }
        List<String> problems = new ArrayList<>(spec.validate(params));
        problems.addAll(spec.validateChildren(children.size()));
        if (problems.isEmpty() && spec.isExpander() && spec.expand(params) == null) {
            problems.add(spec.luaName() + ": 展開先がない（" + params + "）");
        }
        if (!problems.isEmpty()) throw new LuaError(String.join("; ", problems));
        return new TreeSpec(Objects.requireNonNull(BtNodeSpec.idOf(spec)), params, children, "");
    }

    private static void positional(BtNodeSpec spec, List<Param> declared, int[] index, Map<String, Object> params, LuaValue v) {
        if (index[0] >= declared.size()) {
            throw new LuaError(spec.luaName() + ": 位置引数が多すぎる（引数: " + spec.params().names() + "）: " + v.tojstring());
        }
        String name = declared.get(index[0]++).name();
        params.put(name, toJava(spec, name, v));
    }

    /** 引数の値を Java の不変値へ複製する（数値は Double、文字列、真偽値）。 */
    private static Object toJava(BtNodeSpec spec, String name, LuaValue v) {
        return switch (v.type()) {
            case LuaValue.TNUMBER -> v.todouble();
            case LuaValue.TSTRING -> v.tojstring();
            case LuaValue.TBOOLEAN -> v.toboolean();
            default -> throw new LuaError(spec.luaName() + ": 引数 " + name + " に " + v.typename() + " は渡せない（数値・文字列・真偽値）");
        };
    }
}
