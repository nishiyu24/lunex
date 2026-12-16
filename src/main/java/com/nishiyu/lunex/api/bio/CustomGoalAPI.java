package com.nishiyu.lunex.api.bio;

import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Kind;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition;
import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import com.nishiyu.lunex.lua.LuaSchema.Param;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Goal 部品の Lua DSL（{@code GoalCondition.System.IsDaytime()} / {@code goal.getAction("Move")}）。
 * <p>
 * 部品の一覧と引数は Goal 部品台帳（{@link GoalComponentSpec}）から作る。呼び出し時に引数を検証し、
 * 未知の引数・型違い・必須引数の欠落を、部品名と引数名を含む {@link LuaError} として呼び出し元へ返す（PX-4・決定 LH）。
 */
public class CustomGoalAPI {

    /** 部品テーブルのうち、引数ではないキー（{@code condition} はアクションの実行条件、{@code isNot} は条件の否定）。 */
    private static final Set<String> CONTROL_KEYS = Set.of("isNot", "condition");

    private final Map<String, LuaTable> actionCache = new ConcurrentHashMap<>();
    private final Map<String, LuaTable> conditionCache = new ConcurrentHashMap<>();

    // ========================================================
    // グローバル名前空間用ファクトリ（GoalCondition / GoalAction）
    // ========================================================

    /** {@code GoalCondition} / {@code GoalAction} のテーブル（部品名の {@code .} で入れ子にする）。 */
    public static LuaTable buildComponentFactories(Kind kind) {
        LuaTable wrapper = new LuaTable();
        for (GoalComponentSpec<?> spec : GoalComponentSpec.all(kind)) {
            String[] parts = spec.name().split("\\.");
            LuaValue current = wrapper;
            for (int i = 0; i < parts.length - 1; i++) {
                LuaValue next = current.get(parts[i]);
                if (next.isnil()) {
                    next = new LuaTable();
                    current.set(parts[i], next);
                }
                current = next;
            }
            current.set(parts[parts.length - 1], factory(spec));
        }
        return wrapper;
    }

    /**
     * 部品 1 つの生成関数。引数は、名前付きのテーブル 1 つ（{@code { blockId = "…", isNot = true }}）か、宣言順の位置引数。
     * 戻り値は {@code mob.buildGoal} が読む部品テーブル（{@code type} と引数）。
     */
    static VarArgFunction factory(GoalComponentSpec<?> spec) {
        String label = spec.kind().luaGlobal() + "." + spec.name();
        List<Param> params = spec.params().params();
        return new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                LuaTable comp = new LuaTable();
                comp.set("type", spec.name());
                if (args.narg() == 1 && args.arg1().istable()) {
                    LuaTable tableArg = args.arg1().checktable();
                    // 引数（予約キー以外）をすべて写す。未知の名前は検証で誤りになる
                    Map<String, Object> values = GoalDefinition.valuesFromLua(tableArg, CONTROL_KEYS);
                    check(label, spec, values);
                    values.forEach((k, v) -> comp.set(k, toLua(v)));
                    for (String key : CONTROL_KEYS) {
                        LuaValue v = tableArg.get(key);
                        if (!v.isnil()) comp.set(key, v);
                    }
                    LuaValue isNot = tableArg.get("isNot");
                    if (!isNot.isnil() && spec.kind() != Kind.CONDITION) {
                        throw new LuaError(label + ": isNot は条件部品にだけ指定できる");
                    }
                } else {
                    if (args.narg() > params.size()) {
                        throw new LuaError(label + ": 引数が多すぎる（" + args.narg() + " 個。引数: " + spec.params().names() + "）");
                    }
                    LuaTable positional = new LuaTable();
                    for (int i = 0; i < params.size(); i++) {
                        LuaValue val = args.arg(i + 1);
                        if (!val.isnil()) positional.set(params.get(i).name(), val);
                    }
                    Map<String, Object> values = GoalDefinition.valuesFromLua(positional, Set.of());
                    check(label, spec, values);
                    values.forEach((k, v) -> comp.set(k, toLua(v)));
                }
                return comp;
            }
        };
    }

    private static void check(String label, GoalComponentSpec<?> spec, Map<String, Object> values) {
        List<String> problems = spec.validate(values);
        if (!problems.isEmpty()) throw new LuaError(String.join("; ", problems));
    }

    private static LuaValue toLua(Object v) {
        if (v instanceof Double d) return LuaValue.valueOf(d);
        if (v instanceof Boolean b) return LuaValue.valueOf(b);
        return LuaValue.valueOf(String.valueOf(v));
    }

    @LuaFunction(
            value = "指定したカテゴリのアクションメソッド群をまとめたテーブルを返します。",
            en = "Gets a table containing action methods for the specified category.",
            args = {"str:category"},
            rets = {"table:actions"}
    )
    public LuaValue getAction(String category) {
        if (category == null || category.isEmpty()) return LuaValue.NIL;
        return actionCache.computeIfAbsent(category, k -> buildCategoryWrapper(k, Kind.ACTION));
    }

    @LuaFunction(
            value = "指定したカテゴリの条件メソッド群をまとめたテーブルを返します。",
            en = "Gets a table containing condition methods for the specified category.",
            args = {"str:category"},
            rets = {"table:conditions"}
    )
    public LuaValue getCondition(String category) {
        if (category == null || category.isEmpty()) return LuaValue.NIL;
        return conditionCache.computeIfAbsent(category, k -> buildCategoryWrapper(k, Kind.CONDITION));
    }

    private static LuaTable buildCategoryWrapper(String category, Kind kind) {
        LuaTable wrapper = new LuaTable();
        wrapper.set("category", LuaValue.valueOf(category));
        String prefix = category + ".";
        for (GoalComponentSpec<?> spec : GoalComponentSpec.all(kind)) {
            if (spec.name().startsWith(prefix)) wrapper.set(spec.name().substring(prefix.length()), factory(spec));
        }
        return wrapper;
    }
}
