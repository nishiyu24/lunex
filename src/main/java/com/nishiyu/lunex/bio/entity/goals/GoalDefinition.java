package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry.ArgSpec;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry.Kind;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;

import java.util.*;

/**
 * カスタム Goal の不変な定義（決定 LG）。
 * <p>
 * Lua の {@code mob.buildGoal} / {@code mob.addGoal} に渡されたテーブルは、呼び出し元（Lua スレッド）で
 * {@link #fromLua} によりこの Java 側スナップショットへ複製してからメインスレッドへ渡す。
 * メインスレッド（{@link DynamicComponentGoal}）は {@link LuaTable} を一切保持・評価しない。
 * 組み込みのプリセット（{@link MobGoalRegistry}）も同じ型で宣言する。
 */
public record GoalDefinition(boolean isTarget, List<Call> canUse, List<Call> tick) {

    public GoalDefinition {
        canUse = List.copyOf(canUse);
        tick = List.copyOf(tick);
    }

    /** 部品の呼び出し 1 つ。{@code conditions} はアクションの実行条件（AND）で、条件部品では常に空。 */
    public record Call(Args args, List<Call> conditions) {
        public Call {
            conditions = List.copyOf(conditions);
        }

        public Kind kind() {
            return args.kind();
        }

        public String type() {
            return args.type();
        }
    }

    // ==========================================
    // 検証（決定 LH）
    // ==========================================

    /** 未登録の部品名・必須引数の欠落を列挙する（空なら妥当）。 */
    public List<String> validate() {
        List<String> problems = new ArrayList<>();
        for (Call c : canUse) GoalComponentRegistry.problemOf(c.args()).ifPresent(problems::add);
        for (Call a : tick) {
            GoalComponentRegistry.problemOf(a.args()).ifPresent(problems::add);
            for (Call c : a.conditions()) GoalComponentRegistry.problemOf(c.args()).ifPresent(problems::add);
        }
        return problems;
    }

    // ==========================================
    // Lua → Java スナップショット（Lua スレッドで呼ぶ）
    // ==========================================

    public static GoalDefinition fromLua(LuaTable def) {
        boolean isTarget = def.get("isTarget").toboolean();
        List<Call> canUse = new ArrayList<>();
        LuaValue canUseList = def.get("canUse");
        if (canUseList.istable()) {
            for (int i = 1; i <= canUseList.length(); i++) {
                LuaValue item = canUseList.get(i);
                if (item.istable()) canUse.add(new Call(Args.fromLua(Kind.CONDITION, (LuaTable) item), List.of()));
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
                            if (c.istable()) conds.add(new Call(Args.fromLua(Kind.CONDITION, (LuaTable) c), List.of()));
                        }
                    } else {
                        conds.add(new Call(Args.fromLua(Kind.CONDITION, (LuaTable) condVal), List.of()));
                    }
                }
                tick.add(new Call(Args.fromLua(Kind.ACTION, (LuaTable) item), conds));
            }
        }
        return new GoalDefinition(isTarget, canUse, tick);
    }

    // ==========================================
    // Java からの宣言（プリセット用）
    // ==========================================

    public static Builder builder() {
        return new Builder();
    }

    /** 条件部品。{@code kv} は 名前, 値, 名前, 値 … */
    public static Call cond(String type, Object... kv) {
        return new Call(Args.of(Kind.CONDITION, type, false, kv), List.of());
    }

    /** 否定した条件部品。 */
    public static Call not(String type, Object... kv) {
        return new Call(Args.of(Kind.CONDITION, type, true, kv), List.of());
    }

    /** アクション部品。 */
    public static Call act(String type, Object... kv) {
        return new Call(Args.of(Kind.ACTION, type, false, kv), List.of());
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
            tick.add(new Call(action.args(), Arrays.asList(when)));
            return this;
        }

        public GoalDefinition build() {
            return new GoalDefinition(isTarget, canUse, tick);
        }
    }

    // ==========================================
    // 部品の引数
    // ==========================================

    /**
     * 部品 1 つ分の引数（不変）。値は String / Double / Boolean のいずれか。
     * ブロック・アイテム・エンティティ種別への解決結果は初回に 1 度だけ計算してキャッシュする
     * （毎 tick の {@code ResourceLocation.parse} を避ける）。キャッシュはメインスレッドからのみ触る。
     */
    public static final class Args {
        private final Kind kind;
        private final String type;
        private final boolean isNot;
        private final Map<String, Object> values;
        private final Map<String, Object> resolved = new HashMap<>();

        private Args(@Nullable Kind kind, String type, boolean isNot, Map<String, Object> values) {
            this.kind = kind;
            this.type = type;
            this.isNot = isNot;
            this.values = Map.copyOf(values);
        }

        public static Args of(Kind kind, String type, boolean isNot, Object... kv) {
            Map<String, Object> map = new HashMap<>();
            for (int i = 0; i + 1 < kv.length; i += 2) {
                Object v = kv[i + 1];
                if (v instanceof Number n) v = n.doubleValue();
                if (v != null) map.put((String) kv[i], v);
            }
            return new Args(kind, type, isNot, map);
        }

        /** 部品に属さないオプション表（{@code mob.addGoal} の options など）。既定値は呼び出し側が渡す。 */
        public static Args options(Map<String, ?> values) {
            Map<String, Object> map = new HashMap<>();
            values.forEach((k, v) -> {
                if (v instanceof Number n) map.put(k, n.doubleValue());
                else if (v != null) map.put(k, v);
            });
            return new Args(null, "", false, map);
        }

        public static Args emptyOptions() {
            return options(Map.of());
        }

        /** Lua テーブルの文字列キーと、数値・文字列・真偽値の値だけを複製する（関数・テーブルは捨てる）。 */
        public static Args fromLua(@Nullable Kind kind, @Nullable LuaTable table) {
            Map<String, Object> map = new HashMap<>();
            String type = "";
            boolean isNot = false;
            if (table != null) {
                LuaValue k = LuaValue.NIL;
                while (true) {
                    Varargs n = table.next(k);
                    k = n.arg1();
                    if (k.isnil()) break;
                    if (k.type() != LuaValue.TSTRING) continue;
                    String key = k.tojstring();
                    LuaValue v = n.arg(2);
                    switch (key) {
                        case "type" -> type = v.tojstring();
                        case "isNot" -> isNot = v.toboolean();
                        default -> {
                            switch (v.type()) {
                                case LuaValue.TNUMBER -> map.put(key, v.todouble());
                                case LuaValue.TSTRING -> map.put(key, v.tojstring());
                                case LuaValue.TBOOLEAN -> map.put(key, v.toboolean());
                                default -> {
                                }
                            }
                        }
                    }
                }
            }
            return new Args(kind, type, isNot, map);
        }

        @Nullable
        public Kind kind() {
            return kind;
        }

        public String type() {
            return type;
        }

        public boolean isNot() {
            return isNot;
        }

        public Map<String, Object> values() {
            return values;
        }

        public boolean has(String name) {
            return values.containsKey(name);
        }

        /** 値、無ければ部品宣言の既定値。どちらも無ければ {@link MissingArgumentException}。 */
        private Object raw(String name) {
            Object v = values.get(name);
            if (v != null) return v;
            if (kind != null) {
                ArgSpec spec = GoalComponentRegistry.argSpec(kind, type, name);
                if (spec != null && spec.defaultValue() != null) return spec.defaultValue();
            }
            throw new MissingArgumentException(type, name);
        }

        public String str(String name) {
            return String.valueOf(raw(name));
        }

        public double num(String name) {
            Object v = raw(name);
            if (v instanceof Number n) return n.doubleValue();
            try {
                return Double.parseDouble(String.valueOf(v));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(type + ": 引数 " + name + " が数値ではない: " + v);
            }
        }

        public int integer(String name) {
            return (int) num(name);
        }

        public double num(String name, double def) {
            return has(name) ? num(name) : def;
        }

        public int integer(String name, int def) {
            return has(name) ? integer(name) : def;
        }

        public boolean bool(String name, boolean def) {
            Object v = values.get(name);
            return v instanceof Boolean b ? b : def;
        }

        public ResourceLocation id(String name) {
            return (ResourceLocation) cached("id:" + name, () -> ResourceLocation.parse(str(name)));
        }

        /** 登録されていない ID は空気ではなく null（空気と誤一致させない）。 */
        @Nullable
        public Block block(String name) {
            Object o = cached("block:" + name, () -> {
                ResourceLocation rl = id(name);
                return BuiltInRegistries.BLOCK.containsKey(rl) ? BuiltInRegistries.BLOCK.get(rl) : NONE;
            });
            return o instanceof Block b ? b : null;
        }

        @Nullable
        public Item item(String name) {
            Object o = cached("item:" + name, () -> {
                ResourceLocation rl = id(name);
                return BuiltInRegistries.ITEM.containsKey(rl) ? BuiltInRegistries.ITEM.get(rl) : NONE;
            });
            return o instanceof Item i ? i : null;
        }

        @Nullable
        public EntityType<?> entityType(String name) {
            Object o = cached("entity:" + name, () -> {
                ResourceLocation rl = id(name);
                return BuiltInRegistries.ENTITY_TYPE.containsKey(rl) ? BuiltInRegistries.ENTITY_TYPE.get(rl) : NONE;
            });
            return o instanceof EntityType<?> t ? t : null;
        }

        /** 解決結果のキャッシュ（入れ子で解決するため computeIfAbsent は使わない）。 */
        private Object cached(String key, java.util.function.Supplier<Object> compute) {
            Object v = resolved.get(key);
            if (v == null) {
                v = compute.get();
                resolved.put(key, v);
            }
            return v;
        }

        private static final Object NONE = new Object();

        @Override
        public String toString() {
            return (isNot ? "!" : "") + type + values;
        }
    }

    /** 必須引数が欠けている。構築時の検証で検出し、実行時には起きないようにする。 */
    public static final class MissingArgumentException extends IllegalArgumentException {
        public MissingArgumentException(String type, String name) {
            super(type + ": 必須引数 " + name + " がない");
        }
    }
}
