package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.bio.entity.bt.BtConditions;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.bio.entity.bt.BtNodes;
import com.nishiyu.lunex.bio.entity.bt.BtSensing;
import com.nishiyu.lunex.bio.entity.bt.BtActions;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.decl.Param;
import com.nishiyu.lunex.script.lang.run.NativeCall;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptArray;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.run.ScriptMap;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI のホストの関数（PE-5）。台帳（{@link ScriptLedger}）の AI の項目に結び付ける。全個体・全定義で 1 組を共有し、個体の状態は
 * 呼び出しの個体（{@link AiAgent}）に持つ。どの関数もワールドを読まない（ワーカーで動くため）。
 *
 * <ul>
 *   <li>{@code bt.*}（組み立て・修飾・{@code when}・{@code check}・{@code run}・{@code chance}・{@code named}）は木の形（{@link AiValues} の Node）を作るだけ</li>
 *   <li>行動の葉（{@code mob.attackMelee(target, …)} など）は {@code Act} を作るだけ。始めるのは主スレッド</li>
 *   <li>条件の葉（{@code mob.healthBelow(0.5)} など）は主スレッドが用意した観測の値を返す（{@link AiAgent#observe}）</li>
 *   <li>{@code Entity.health}・{@code Entity.type} は取っ手の写しを返す</li>
 * </ul>
 */
final class AiNatives implements ScriptLedger.Binder {

    /** 葉の引数の並び（台帳が導いた呼び方と同じ規則。{@code ScriptLedger#derive}）。 */
    private record Shape(String id, BtNodeSpec spec, List<Param> required, List<Param> optional, Map<String, BtNodeSpec.KeyUse> keys) {
        String argName(Param p) {
            return keys.containsKey(p.name()) ? "target" : camel(p.name());
        }
    }

    private final Map<String, Shape> structural = new HashMap<>();
    private final Map<String, Shape> leaves = new HashMap<>();
    private final String guardId;
    private final String chanceId;
    private final String findBlockId;
    private final String findWaterId;

    AiNatives(Map<ResourceLocation, BtNodeSpec> nodes) {
        for (Map.Entry<ResourceLocation, BtNodeSpec> e : nodes.entrySet()) {
            BtNodeSpec spec = e.getValue();
            List<Param> required = new ArrayList<>();
            List<Param> optional = new ArrayList<>();
            for (Param p : spec.params().params()) (p.isRequired() ? required : optional).add(p);
            Map<String, BtNodeSpec.KeyUse> keys = new LinkedHashMap<>();
            for (BtNodeSpec.KeyUse k : spec.keys()) keys.put(k.param(), k);
            Shape shape = new Shape(e.getKey().toString(), spec, required, optional, keys);
            if (spec.kind().isLeaf()) leaves.putIfAbsent(camel(spec.name()), shape);
            else structural.putIfAbsent(spec.name(), shape);
        }
        guardId = BtNodes.GUARD.id().toString();
        chanceId = BtConditions.CHANCE.id().toString();
        findBlockId = BtActions.FIND_BLOCK.id().toString();
        findWaterId = BtActions.FIND_WATER.id().toString();
    }

    @Override
    public Natives.Function bind(String key) {
        switch (key) {
            case "bt.when":
                return c -> AiValues.node(guardId, Map.of(), List.of(AiValues.node(AiTree.CHECK, Map.of(), List.of(), c.arg(0), null), node(c, 1)), null, null);
            case "bt.check":
                return c -> AiValues.node(AiTree.CHECK, Map.of(), List.of(), c.arg(0), null);
            case "bt.run":
                return c -> AiValues.node(AiTree.RUN, Map.of(), List.of(), c.arg(0), null);
            case "bt.chance":
                return c -> {
                    double p = c.doubleArg(0);
                    if (!(p >= 0 && p <= 1)) throw hostError("bt.chance", "p は 0 以上 1 以下（" + p + "）");
                    return AiValues.node(chanceId, Map.of("p", p), List.of(), null, null);
                };
            case "bt.named":
                return c -> AiValues.withLabel((ScriptArray) node(c, 1), c.stringArg(0));
            case "Mob.sense":
                return this::sense;
            case "Mob.on":
                return c -> {
                    agent(c).subscribe(c.stringArg(0), c.arg(1));
                    return null;
                };
            case "Mob.findBlock":
                return c -> {
                    String block = c.stringArg(0);
                    Map<String, Object> params = new LinkedHashMap<>();
                    params.put("block", block);
                    options(c, 2, params, "radius", "interval");
                    return AiValues.act(findBlockId, params, null, c.arg(1), "store");
                };
            case "Mob.findWater":
                return c -> {
                    Map<String, Object> params = new LinkedHashMap<>();
                    options(c, 1, params, "radius", "interval");
                    return AiValues.act(findWaterId, params, null, c.arg(0), "store");
                };
            case "Entity.health":
                return c -> {
                    EntityRef r = (EntityRef) c.receiver();
                    agent(c).touch(r);
                    return r.health();
                };
            case "Entity.type":
                return c -> {
                    EntityRef r = (EntityRef) c.receiver();
                    agent(c).touch(r);
                    return r.entityType();
                };
            default:
                break;
        }
        if (key.startsWith("bt.")) {
            Shape s = structural.get(key.substring(3));
            return s == null ? null : c -> structuralNode(s, c);
        }
        if (key.startsWith("Mob.")) {
            Shape s = leaves.get(key.substring(4));
            if (s == null) return null;
            if (s.spec().kind() == BtNodeSpec.Kind.ACTION) return c -> act(s, c);
            return c -> observe(s, c);
        }
        return null;
    }

    // ==========================================
    // 組み立て・修飾
    // ==========================================

    private Object structuralNode(Shape s, NativeCall c) {
        // 引数は宣言の順に前から（省いた引数は後ろから）。残りが子
        List<Param> params = s.spec().params().params();
        Map<String, Object> values = new LinkedHashMap<>();
        int i = 0;
        while (i < c.argCount() && i < params.size() && (c.arg(i) instanceof String || c.arg(i) instanceof Number || c.arg(i) instanceof Boolean)) {
            values.put(params.get(i).name(), c.arg(i));
            i++;
        }
        List<Object> children = new ArrayList<>();
        for (; i < c.argCount(); i++) {
            Object v = c.arg(i);
            if (AiValues.isNode(v)) children.add(v);
            else if (v instanceof ScriptArray a) for (Object o : a.toList()) children.add(requireNode("bt." + s.spec().name(), o));
            else if (v != null) throw hostError("bt." + s.spec().name(), "子に Node 以外の値（" + v + "）");
        }
        List<String> problems = new ArrayList<>(s.spec().validate(values));
        problems.addAll(s.spec().validateChildren(children.size()));
        if (!problems.isEmpty()) throw hostError("bt." + s.spec().name(), String.join("; ", problems));
        if (s.spec().isExpander() && s.spec().expand(values) == null) {
            throw hostError("bt." + s.spec().name(), "展開先がない（未登録の ID " + values + "）");
        }
        return AiValues.node(s.id(), values, children, null, null);
    }

    private static Object node(NativeCall c, int i) {
        return requireNode(c.name(), c.arg(i));
    }

    private static Object requireNode(String where, Object v) {
        if (!AiValues.isNode(v)) throw new ScriptError(RuntimeCode.NULL_REFERENCE, where + " の Node");
        return v;
    }

    // ==========================================
    // 葉
    // ==========================================

    /** 引数を宣言の名前で集める。対象（記憶のキーの引数）は {@code target[0]} に入れる。 */
    private Map<String, Object> leafParams(Shape s, NativeCall c, Object[] target) {
        Map<String, Object> values = new LinkedHashMap<>();
        int i = 0;
        for (Param p : s.required()) {
            Object v = c.arg(i++);
            if (s.keys().containsKey(p.name())) target[0] = v;
            else values.put(p.name(), v);
        }
        if (!s.optional().isEmpty() && c.arg(i) instanceof ScriptMap opts) {
            for (Param p : s.optional()) {
                Object v = opts.get(s.argName(p));
                if (v == null) continue;
                if (s.keys().containsKey(p.name())) target[0] = v;
                else values.put(p.name(), v);
            }
        }
        // 記憶のキーの引数は主スレッドが決める（ここでは仮の名前で数と型だけを確かめる）
        Map<String, Object> check = new LinkedHashMap<>(values);
        for (String k : s.keys().keySet()) check.putIfAbsent(k, "_");
        List<String> problems = s.spec().validate(check);
        if (!problems.isEmpty()) throw hostError("mob." + camel(s.spec().name()), String.join("; ", problems));
        return values;
    }

    private Object act(Shape s, NativeCall c) {
        Object[] target = new Object[1];
        Map<String, Object> values = leafParams(s, c, target);
        return AiValues.act(s.id(), values, target[0], null, null);
    }

    private Object observe(Shape s, NativeCall c) {
        Object[] target = new Object[1];
        Map<String, Object> values = leafParams(s, c, target);
        if (target[0] instanceof EntityRef r) agent(c).touch(r);
        return agent(c).observe(s.id(), values, target[0], "mob." + camel(s.spec().name()));
    }

    // ==========================================
    // 感知
    // ==========================================

    private Object sense(NativeCall c) {
        String group = c.stringArg(0);
        try {
            BtSensing.entityType("mob.sense", "group", group);
        } catch (IllegalArgumentException e) {
            throw hostError("mob.sense", e.getMessage());
        }
        int radius = 0;
        String filter = "";
        if (c.arg(1) instanceof ScriptMap opts) {
            if (opts.get("radius") instanceof Number n) radius = n.intValue();
            if (opts.get("filter") instanceof String f) filter = f;
        }
        if (!BtSensing.FILTERS.contains(filter)) throw hostError("mob.sense", "filter は " + BtSensing.FILTERS + " のどれか（" + filter + "）");
        Object found = null;
        Object lost = null;
        if (c.arg(2) instanceof ScriptMap h) {
            found = h.get("found");
            lost = h.get("lost");
        }
        agent(c).sense(group, radius, filter, found, lost);
        return null;
    }

    // ==========================================
    // 補助
    // ==========================================

    private static void options(NativeCall c, int index, Map<String, Object> into, String... names) {
        if (!(c.arg(index) instanceof ScriptMap opts)) return;
        for (String n : names) {
            Object v = opts.get(n);
            if (v != null) into.put(n, v);
        }
    }

    private static AiAgent agent(NativeCall c) {
        if (c.instance().host() instanceof AiAgent a) return a;
        throw new ScriptError(RuntimeCode.MISSING_NATIVE, c.name());
    }

    private static ScriptError hostError(String where, String message) {
        return new ScriptError(RuntimeCode.HOST_ERROR, where, message);
    }

    /** {@code move_to} → {@code moveTo}（{@code ScriptLedger} と同じ規則）。 */
    static String camel(String snake) {
        StringBuilder sb = new StringBuilder();
        boolean up = false;
        for (char ch : snake.toCharArray()) {
            if (ch == '_') {
                up = true;
            } else {
                sb.append(up ? Character.toUpperCase(ch) : ch);
                up = false;
            }
        }
        return sb.toString();
    }
}
