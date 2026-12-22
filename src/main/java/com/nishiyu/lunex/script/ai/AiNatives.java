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
 *   <li>{@code Bt.*}（組み立て・修飾・{@code When}・{@code Check}・{@code Run}・{@code Chance}・{@code Named}）は木の形（{@link AiValues} の Node）を作るだけ</li>
 *   <li>行動の葉（{@code mob.AttackMelee(target, speed: 1.2)} など）は {@code Act} を作るだけ。始めるのは主スレッド</li>
 *   <li>条件の葉（{@code mob.HealthBelow(0.5)} など）は主スレッドが用意した観測の値を返す（{@link AiAgent#observe}）</li>
 *   <li>{@code Entity.Health}・{@code Entity.Type}・{@code Entity.Position}・{@code Player.Name} は取っ手の写しを返す</li>
 *   <li>葉の引数は、必須の引数（宣言の順）→ 省ける引数（宣言の順）の位置で受け取る。省いた引数は既定値（ノードの宣言）にする（PC-3）</li>
 * </ul>
 */
final class AiNatives implements ScriptLedger.Binder {

    /** 葉の引数の並び（台帳が導いた呼び方と同じ規則。{@code ScriptLedger#derive}）。 */
    private record Shape(String id, BtNodeSpec spec, List<Param> required, List<Param> optional, Map<String, BtNodeSpec.KeyUse> keys) {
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
            if (spec.kind().isLeaf()) leaves.putIfAbsent(pascal(spec.name()), shape);
            else structural.putIfAbsent(pascal(spec.name()), shape);
        }
        guardId = BtNodes.GUARD.id().toString();
        chanceId = BtConditions.CHANCE.id().toString();
        findBlockId = BtActions.FIND_BLOCK.id().toString();
        findWaterId = BtActions.FIND_WATER.id().toString();
    }

    @Override
    public Natives.Function bind(String key) {
        switch (key) {
            case "Bt.When":
                return c -> AiValues.node(guardId, Map.of(), List.of(AiValues.node(AiTree.CHECK, Map.of(), List.of(), c.arg(0), null), node(c, 1)), null, null);
            case "Bt.Check":
                return c -> AiValues.node(AiTree.CHECK, Map.of(), List.of(), c.arg(0), null);
            case "Bt.Run":
                return c -> AiValues.node(AiTree.RUN, Map.of(), List.of(), c.arg(0), null);
            case "Bt.Chance":
                return c -> {
                    double p = c.doubleArg(0);
                    if (!(p >= 0 && p <= 1)) throw hostError("Bt.Chance", "p は 0 以上 1 以下（" + p + "）");
                    return AiValues.node(chanceId, Map.of("p", p), List.of(), null, null);
                };
            case "Bt.Named":
                return c -> AiValues.withLabel((ScriptArray) node(c, 1), c.stringArg(0));
            case "Mob.Sense":
                return this::sense;
            case "Mob.on":
                // mob.Hurt += h・mob.Command += h（PC-3。イベントの名前は PascalCase）
                return c -> {
                    agent(c).subscribe(c.stringArg(0), c.arg(1));
                    return null;
                };
            case "Mob.off":
                // mob.Hurt -= h（ハンドラーは記憶ではなく結び付けで持つので、外すのもこちらで行う）
                return c -> {
                    agent(c).unsubscribe(c.stringArg(0), c.arg(1));
                    return null;
                };
            case "Mob.FindBlock":
                return c -> {
                    String block = c.stringArg(0);
                    Map<String, Object> params = new LinkedHashMap<>();
                    params.put("block", block);
                    optional(c, 2, params, "radius", "interval");
                    return AiValues.act(findBlockId, params, null, c.arg(1), "store");
                };
            case "Mob.FindWater":
                return c -> {
                    Map<String, Object> params = new LinkedHashMap<>();
                    optional(c, 1, params, "radius", "interval");
                    return AiValues.act(findWaterId, params, null, c.arg(0), "store");
                };
            case "Entity.Health":
                return c -> {
                    EntityRef r = (EntityRef) c.receiver();
                    agent(c).touch(r);
                    return r.health();
                };
            case "Entity.Type":
                return c -> {
                    EntityRef r = (EntityRef) c.receiver();
                    agent(c).touch(r);
                    return r.entityType();
                };
            case "Entity.Position":
                return c -> {
                    EntityRef r = (EntityRef) c.receiver();
                    agent(c).touch(r);
                    return r.present() ? AiValues.pos(r.x(), r.y(), r.z()) : null;
                };
            case "Player.Name":
                return c -> {
                    EntityRef r = (EntityRef) c.receiver();
                    agent(c).touch(r);
                    return r.name();
                };
            default:
                break;
        }
        if (key.startsWith("Bt.")) {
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
            else if (v instanceof ScriptArray a) for (Object o : a.toList()) children.add(requireNode("Bt." + pascal(s.spec().name()), o));
            else if (v != null) throw hostError("Bt." + pascal(s.spec().name()), "子に Node 以外の値（" + v + "）");
        }
        List<String> problems = new ArrayList<>(s.spec().validate(values));
        problems.addAll(s.spec().validateChildren(children.size()));
        if (!problems.isEmpty()) throw hostError("Bt." + pascal(s.spec().name()), String.join("; ", problems));
        if (s.spec().isExpander() && s.spec().expand(values) == null) {
            throw hostError("Bt." + pascal(s.spec().name()), "展開先がない（未登録の ID " + values + "）");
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

    /**
     * 引数を宣言の名前で集める。対象（記憶のキーの引数）は {@code target[0]} に入れる。引数は必須の引数 → 省ける引数の位置で並ぶ
     * （名前付き引数で途中を省いた所は渡らない。{@link NativeCall#has}）。
     */
    private Map<String, Object> leafParams(Shape s, NativeCall c, Object[] target) {
        Map<String, Object> values = new LinkedHashMap<>();
        int i = 0;
        for (Param p : s.required()) {
            Object v = c.arg(i++);
            if (s.keys().containsKey(p.name())) target[0] = v;
            else values.put(p.name(), v);
        }
        for (Param p : s.optional()) {
            Object v = c.arg(i++);
            if (v == null) continue;
            if (s.keys().containsKey(p.name())) target[0] = v;
            else values.put(p.name(), v);
        }
        // 記憶のキーの引数は主スレッドが決める（ここでは仮の名前で数と型だけを確かめる）
        Map<String, Object> check = new LinkedHashMap<>(values);
        for (String k : s.keys().keySet()) check.putIfAbsent(k, "_");
        List<String> problems = s.spec().validate(check);
        if (!problems.isEmpty()) throw hostError("mob." + pascal(s.spec().name()), String.join("; ", problems));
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
        return agent(c).observe(s.id(), values, target[0], "mob." + pascal(s.spec().name()));
    }

    // ==========================================
    // 感知
    // ==========================================

    /** {@code mob.Sense(group, radius: 16, filter: "…", found: e => …, lost: e => …)}。 */
    private Object sense(NativeCall c) {
        String group = c.stringArg(0);
        try {
            BtSensing.entityType("mob.Sense", "group", group);
        } catch (IllegalArgumentException e) {
            throw hostError("mob.Sense", e.getMessage());
        }
        int radius = c.arg(1) instanceof Number n ? n.intValue() : 0;
        String filter = c.arg(2) instanceof String f ? f : "";
        if (!BtSensing.FILTERS.contains(filter)) throw hostError("mob.Sense", "filter は " + BtSensing.FILTERS + " のどれか（" + filter + "）");
        agent(c).sense(group, radius, filter, c.arg(3), c.arg(4));
        return null;
    }

    // ==========================================
    // 補助
    // ==========================================

    /** 位置 {@code index} から並ぶ省ける引数を、渡されたものだけ {@code into} に入れる。 */
    private static void optional(NativeCall c, int index, Map<String, Object> into, String... names) {
        for (int i = 0; i < names.length; i++) {
            Object v = c.arg(index + i);
            if (v != null) into.put(names[i], v);
        }
    }

    private static AiAgent agent(NativeCall c) {
        if (c.instance().host() instanceof AiAgent a) return a;
        throw new ScriptError(RuntimeCode.MISSING_NATIVE, c.name());
    }

    private static ScriptError hostError(String where, String message) {
        return new ScriptError(RuntimeCode.HOST_ERROR, where, message);
    }

    /** {@code move_to} → {@code MoveTo}（{@code ScriptLedger} と同じ規則）。 */
    static String pascal(String snake) {
        StringBuilder sb = new StringBuilder();
        boolean up = true;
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
