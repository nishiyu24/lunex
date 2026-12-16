package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Kind;
import org.jetbrains.annotations.Nullable;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;

import java.util.*;

/**
 * カスタム Goal の不変な定義（決定 LG）。
 * <p>
 * Lua の {@code mob.buildGoal} に渡されたテーブルは、呼び出し元（Lua スレッド）で {@link #fromLua} により
 * この Java 側スナップショットへ複製し、{@link #validate} で検証してからメインスレッドへ渡す。
 * メインスレッド（{@link DynamicComponentGoal}）は {@link LuaTable} を一切保持・評価しない。
 * 組み込みのプリセット（{@link GoalPresets}）も同じ型で、部品の宣言定数（{@link GoalComponentSpec.Ref}）から組み立てる。
 */
public record GoalDefinition(boolean isTarget, List<Call> canUse, List<Call> tick) {

    public GoalDefinition {
        canUse = List.copyOf(canUse);
        tick = List.copyOf(tick);
    }

    /**
     * 部品の呼び出し 1 つ。値は String / Double / Boolean。{@code conditions} はアクションの実行条件（AND）で、条件部品では常に空。
     */
    public record Call(Kind kind, String type, boolean isNot, Map<String, Object> values, List<Call> conditions) {
        public Call {
            Objects.requireNonNull(kind);
            values = Map.copyOf(values);
            conditions = List.copyOf(conditions);
        }

        /** {@code kv} は 名前, 値, 名前, 値 … （数値は Double にそろえる）。 */
        static Call of(Kind kind, String type, boolean isNot, Object... kv) {
            if (kv.length % 2 != 0) throw new IllegalArgumentException(type + ": 引数は 名前, 値 の組で渡す");
            Map<String, Object> map = new LinkedHashMap<>();
            for (int i = 0; i < kv.length; i += 2) {
                Object v = kv[i + 1];
                if (v instanceof Number n) v = n.doubleValue();
                if (v != null) map.put((String) kv[i], v);
            }
            return new Call(kind, type, isNot, map, List.of());
        }

        Call withConditions(List<Call> when) {
            return new Call(kind, type, isNot, values, when);
        }

        @Override
        public String toString() {
            return (isNot ? "!" : "") + type + values;
        }
    }

    // ==========================================
    // 検証（決定 LH）
    // ==========================================

    /** 未登録の部品・未知の引数・型違い・必須引数の欠落を列挙する（空なら妥当）。 */
    public List<String> validate() {
        List<String> problems = new ArrayList<>();
        for (Call c : canUse) problems.addAll(GoalComponentSpec.problemsOf(c));
        for (Call a : tick) {
            problems.addAll(GoalComponentSpec.problemsOf(a));
            for (Call c : a.conditions()) problems.addAll(GoalComponentSpec.problemsOf(c));
        }
        return problems;
    }

    // ==========================================
    // Lua → Java スナップショット（Lua スレッドで呼ぶ）
    // ==========================================

    /** 部品テーブルのうち、引数ではない予約キー。 */
    static final Set<String> RESERVED_KEYS = Set.of("type", "isNot", "condition");

    public static GoalDefinition fromLua(LuaTable def) {
        boolean isTarget = def.get("isTarget").toboolean();
        List<Call> canUse = new ArrayList<>();
        LuaValue canUseList = def.get("canUse");
        if (canUseList.istable()) {
            for (int i = 1; i <= canUseList.length(); i++) {
                LuaValue item = canUseList.get(i);
                if (item.istable()) canUse.add(callFromLua(Kind.CONDITION, (LuaTable) item, List.of()));
            }
        }
        List<Call> tick = new ArrayList<>();
        LuaValue tickList = def.get("tick");
        if (tickList.istable()) {
            for (int i = 1; i <= tickList.length(); i++) {
                LuaValue item = tickList.get(i);
                if (!item.istable()) continue;
                List<Call> conds = new ArrayList<>();
                LuaValue condVal = item.get("condition");
                if (condVal.istable()) {
                    if (condVal.get("type").isnil()) {
                        for (int j = 1; j <= condVal.length(); j++) {
                            LuaValue c = condVal.get(j);
                            if (c.istable()) conds.add(callFromLua(Kind.CONDITION, (LuaTable) c, List.of()));
                        }
                    } else {
                        conds.add(callFromLua(Kind.CONDITION, (LuaTable) condVal, List.of()));
                    }
                }
                tick.add(callFromLua(Kind.ACTION, (LuaTable) item, conds));
            }
        }
        return new GoalDefinition(isTarget, canUse, tick);
    }

    /**
     * 部品テーブルを複製する。文字列キーの数値・文字列・真偽値だけを引数として写し、空文字列は「指定なし」として扱う
     * （ノードエディタが未入力の欄を {@code ""} で出すため）。
     */
    static Call callFromLua(Kind kind, LuaTable table, List<Call> conditions) {
        String type = table.get("type").isstring() ? table.get("type").tojstring() : "";
        boolean isNot = table.get("isNot").toboolean();
        return new Call(kind, type, isNot, valuesFromLua(table, RESERVED_KEYS), conditions);
    }

    /** テーブルの文字列キーの数値・文字列・真偽値を写す（{@code skip} のキーと空文字列は除く）。関数・テーブルは捨てる。 */
    public static Map<String, Object> valuesFromLua(@Nullable LuaTable table, Set<String> skip) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (table == null) return map;
        LuaValue k = LuaValue.NIL;
        while (true) {
            Varargs n = table.next(k);
            k = n.arg1();
            if (k.isnil()) break;
            if (k.type() != LuaValue.TSTRING) continue;
            String key = k.tojstring();
            if (skip.contains(key)) continue;
            LuaValue v = n.arg(2);
            switch (v.type()) {
                case LuaValue.TNUMBER -> map.put(key, v.todouble());
                case LuaValue.TSTRING -> {
                    String s = v.tojstring();
                    if (!s.isEmpty()) map.put(key, s);
                }
                case LuaValue.TBOOLEAN -> map.put(key, v.toboolean());
                default -> {
                }
            }
        }
        return map;
    }

    // ==========================================
    // Java からの宣言（プリセット用）
    // ==========================================

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private boolean isTarget;
        private final List<Call> canUse = new ArrayList<>();
        private final List<Call> tick = new ArrayList<>();

        public Builder target() {
            this.isTarget = true;
            return this;
        }

        public Builder canUse(Call... conditions) {
            canUse.addAll(Arrays.asList(conditions));
            return this;
        }

        /** 条件付きアクション（条件はすべて満たしたときに実行）。 */
        public Builder tick(Call action, Call... when) {
            tick.add(action.withConditions(Arrays.asList(when)));
            return this;
        }

        public GoalDefinition build() {
            return new GoalDefinition(isTarget, canUse, tick);
        }
    }
}
