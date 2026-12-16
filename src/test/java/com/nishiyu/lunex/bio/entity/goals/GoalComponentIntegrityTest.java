package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.api.bio.CustomGoalAPI;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.MobFakePlayerContext;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Kind;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Params;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition.Call;
import com.nishiyu.lunex.common.registry.DeclarationLedger.RecordingSink;
import com.nishiyu.lunex.lua.LuaSchema.LuaType;
import com.nishiyu.lunex.lua.LuaSchema.Param;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.ZeroArgFunction;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * BioMob の AI 定義の整合（COMPILATION_SPEC.md §10.5 PB-1・PX-4・決定 LH）。
 * <p>
 * プリセットは部品の宣言定数から組み立て、Lua の DSL と {@code mob.buildGoal} は呼び出し時に検証する。
 * ここではモブ無しで定義を組み立て、誤りが部品名・引数名を含む文で返ることを確かめる。
 */
class GoalComponentIntegrityTest {

    /** PB 以前のプリセットが参照していた、実在しない部品名（§10.5 PB の対応表）。 */
    private static final Set<String> LEGACY_MISSING_NAMES = Set.of(
            "TargetEntity.HasTarget", "TargetBlock.HasTarget",
            "TargetEntity.Forget", "TargetBlock.Forget",
            "TargetEntity.DistanceLessThan", "TargetBlock.DistanceLessThan",
            "TargetEntity.RememberNear", "TargetBlock.RememberNear",
            "System.HasEntityNear", "System.HasBlockTypeNear",
            "TargetEntity.RememberAttacker",
            "TargetEntity.Attack", "TargetEntity.PickUp", "TargetEntity.Breed");

    private static List<Call> allCalls(GoalDefinition def) {
        List<Call> calls = new ArrayList<>(def.canUse());
        for (Call a : def.tick()) {
            calls.add(a);
            calls.addAll(a.conditions());
        }
        return calls;
    }

    private static List<GoalPresetSpec> componentPresets() {
        return GoalPresetSpec.all().stream().filter(p -> !p.isJavaGoal()).toList();
    }

    // ==========================================
    // プリセット
    // ==========================================

    @Test
    void everyPresetReferencesOnlyRegisteredComponentsWithValidArgs() {
        assertFalse(componentPresets().isEmpty());
        for (GoalPresetSpec preset : componentPresets()) {
            GoalDefinition def = preset.definition(1.0, Map.of());
            assertNotNull(def, preset.name());
            assertEquals(List.of(), def.validate(), "プリセット " + preset.name() + " の不整合");
            assertFalse(def.tick().isEmpty(), preset.name() + " に実行するアクションがない");
        }
    }

    @Test
    void noPresetUsesTheLegacyMissingNames() {
        for (GoalPresetSpec preset : componentPresets()) {
            for (Call c : allCalls(preset.definition(1.0, Map.of()))) {
                assertFalse(LEGACY_MISSING_NAMES.contains(c.type()), preset.name() + " が旧名 " + c.type() + " を参照している");
            }
        }
    }

    @Test
    void movementGoalsPassTheirSpeed() {
        for (GoalPresetSpec preset : componentPresets()) {
            for (Call c : allCalls(preset.definition(1.37, Map.of()))) {
                if (c.type().startsWith("Move.To")) {
                    assertEquals(1.37, (Double) c.values().get("speed"), 1e-9, preset.name() + " の " + c.type() + " に speed が渡っていない");
                }
            }
        }
    }

    @Test
    void nonTargetPresetsAreGuardedByACondition() {
        // canUse が空だと常に真になり、MOVE/LOOK を握り続けて他の Goal が動かない（PB 以前の不具合）
        for (GoalPresetSpec preset : componentPresets()) {
            GoalDefinition def = preset.definition(1.0, Map.of());
            if (!def.isTarget()) assertFalse(def.canUse().isEmpty(), preset.name() + " の canUse が空");
        }
    }

    @Test
    void presetOptionsAreDeclared() {
        GoalPresetSpec follow = GoalPresets.FOLLOW_PLAYER.get();
        assertEquals(List.of(), follow.validateOptions(Map.of("startDist", 12.0)));
        List<String> unknown = follow.validateOptions(Map.of("startDistance", 12.0));
        assertEquals(1, unknown.size(), unknown.toString());
        assertTrue(unknown.get(0).contains("FollowPlayer") && unknown.get(0).contains("startDistance"), unknown.get(0));
        assertFalse(follow.validateOptions(Map.of("stopDist", true)).isEmpty(), "型違い");
        // オプションはプリセットの定義へ反映される
        GoalDefinition def = follow.definition(1.0, Map.of("startDist", 12.0));
        assertEquals(12.0, (Double) def.canUse().get(0).values().get("distance"));
    }

    @Test
    void presetIdsDeriveFromTheirNames() {
        assertEquals("follow_player", GoalPresets.FOLLOW_PLAYER.getId().getPath());
        assertSame(GoalPresets.FOLLOW_PLAYER.get(), GoalPresetSpec.byName("FollowPlayer"));
        assertNull(GoalPresetSpec.byName("NoSuchGoal"));
    }

    // ==========================================
    // ビヘイビア
    // ==========================================

    private static RecordingSink record(BehaviorSpec spec) {
        RecordingSink sink = new RecordingSink();
        spec.aiSetup().apply(sink, 10);
        return sink;
    }

    @Test
    void everyBehaviorReferencesRegisteredPresetsWithValidOptions() {
        for (BehaviorSpec.Entry e : BehaviorSpec.all()) {
            for (RecordingSink.PresetUse use : record(e.spec()).presets) {
                GoalPresetSpec preset = use.preset().get();
                assertNotNull(GoalPresetSpec.idOf(preset), e.id() + " が未登録のプリセットを参照している");
                Map<String, Object> options = new HashMap<>();
                use.options().forEach((k, v) -> options.put(k, v instanceof Number n ? n.doubleValue() : v));
                assertEquals(List.of(), preset.validateOptions(options), e.id() + " → " + preset.name());
            }
        }
    }

    @Test
    void previouslyCrashingBehaviorsNowHaveJavaGoals() {
        for (String key : List.of("archer", "kamikaze", "torch_placing", "fisher")) {
            BehaviorSpec spec = BehaviorSpec.get(com.nishiyu.lunex.common.registry.ModRegistries.id(key));
            assertNotNull(spec, key);
            List<RecordingSink.PresetUse> uses = record(spec).presets;
            assertFalse(uses.isEmpty(), key);
            uses.forEach(u -> assertTrue(u.preset().get().isJavaGoal(), key + " → " + u.preset().get().name()));
        }
    }

    @Test
    void mechanicalUsesTheMachineMovePreset() {
        List<RecordingSink.PresetUse> uses = record(ModBehaviors.MECHANICAL.get()).presets;
        assertEquals(1, uses.size());
        assertSame(GoalPresets.MACHINE_MOVE.get(), uses.get(0).preset().get());
    }

    // ==========================================
    // 部品の宣言
    // ==========================================

    @Test
    void componentDeclarationsAreWellFormed() {
        for (Kind kind : Kind.values()) {
            Collection<GoalComponentSpec<?>> all = GoalComponentSpec.all(kind);
            assertFalse(all.isEmpty(), kind.name());
            for (GoalComponentSpec<?> spec : all) {
                assertEquals(kind, spec.kind());
                for (Param p : spec.params().params()) {
                    assertTrue(Set.of(LuaType.STR, LuaType.NUM, LuaType.BOOL).contains(p.type()), spec.name() + " の型 " + p.type());
                }
                assertFalse(spec.doc().ja().isEmpty() || spec.doc().en().isEmpty(), spec.name() + " の説明");
            }
        }
        // Lunex 本体の部品数（同じクラスパスの拡張 MOD lunex_gametest の宣言を除く）
        for (Kind kind : Kind.values()) {
            long lunex = GoalComponentSpec.all(kind).stream().filter(s -> GoalComponentSpec.idOf(s).getNamespace().equals("lunex")).count();
            assertEquals(22, lunex, kind.name());
        }
    }

    @Test
    void componentIdsDeriveFromTheirNames() {
        assertEquals("condition/target_block/is_set", GoalConditions.TARGET_BLOCK_IS_SET.id().getPath());
        assertEquals("action/move/to_target_block", GoalActions.MOVE_TO_TARGET_BLOCK.id().getPath());
        assertEquals("action/self/craft_item", GoalComponentSpec.pathOf(Kind.ACTION, "Self.CraftItem"));
    }

    @Test
    void movementDistanceAndSpeedAreOptional() {
        for (GoalComponentSpec.Ref<?> ref : List.of(GoalActions.MOVE_TO_TARGET_ENTITY, GoalActions.MOVE_TO_TARGET_BLOCK)) {
            assertEquals(0.0, ref.get().params().get("distance").orElseThrow().defaultValue(), ref.name());
            assertEquals(1.0, ref.get().params().get("speed").orElseThrow().defaultValue(), ref.name());
        }
        assertTrue(GoalActions.TARGET_BLOCK_FIND_AND_TARGET.get().params().get("radius").isPresent());
        assertTrue(GoalActions.TARGET_ENTITY_FIND_AND_TARGET.get().params().get("radius").isPresent());
    }

    @Test
    void stateComponentsAreInternalAndEvaluatedFirst() {
        assertTrue(GoalConditions.SYSTEM_HAS_STATE_KEY.get().evaluatedFirst());
        assertTrue(GoalConditions.SYSTEM_IS_INITIAL_STATE.get().evaluatedFirst());
        assertTrue(GoalActions.SYSTEM_SET_STATE_KEY.get().internal());
        assertFalse(GoalConditions.SYSTEM_IS_DAYTIME.get().evaluatedFirst());
    }

    @Test
    void validationNamesTheComponentAndTheArgument() {
        GoalDefinition bad = new GoalDefinition(false,
                List.of(new Call(Kind.CONDITION, "Nope.Missing", false, Map.of(), List.of())),
                List.of(new Call(Kind.ACTION, "TargetBlock.Place", false, Map.of("blockID", "minecraft:stone"),
                        List.of(new Call(Kind.CONDITION, "Self.IsHealthLow", false, Map.of("percent", "low"), List.of())))));
        List<String> problems = bad.validate();
        assertEquals(4, problems.size(), problems.toString());
        assertTrue(problems.get(0).contains("Nope.Missing"), problems.get(0));
        assertTrue(problems.stream().anyMatch(p -> p.contains("GoalAction.TargetBlock.Place") && p.contains("blockID")), "未知の引数");
        assertTrue(problems.stream().anyMatch(p -> p.contains("GoalAction.TargetBlock.Place") && p.contains("blockId")), "必須引数の欠落");
        assertTrue(problems.stream().anyMatch(p -> p.contains("GoalCondition.Self.IsHealthLow") && p.contains("percent")), "型違い");
    }

    @Test
    void numericTextAndNumbersFollowLuaCoercion() {
        GoalComponentSpec<?> low = GoalConditions.SELF_IS_HEALTH_LOW.get();
        assertEquals(List.of(), low.validate(Map.of("percent", "50")), "数値として読める文字列は数値型に通す");
        GoalComponentSpec<?> timer = GoalActions.SYSTEM_START_TIMER.get();
        assertEquals(List.of(), timer.validate(Map.of("timerId", 1.0, "ticks", 20.0)), "数値は文字列型に通す");
    }

    // ==========================================
    // Lua DSL（呼び出し時の検証）
    // ==========================================

    private static LuaValue dsl(Kind kind, String name) {
        LuaValue t = CustomGoalAPI.buildComponentFactories(kind);
        for (String part : name.split("\\.")) t = t.get(part);
        assertTrue(t.isfunction(), name);
        return t;
    }

    @Test
    void dslBuildsComponentTablesFromNamedOrPositionalArgs() {
        LuaTable named = new LuaTable();
        named.set("blockId", "minecraft:stone");
        named.set("distance", 4);
        LuaValue comp = dsl(Kind.CONDITION, "System.IsBlockNear").call(named);
        assertEquals("System.IsBlockNear", comp.get("type").tojstring());
        assertEquals(4.0, comp.get("distance").todouble());

        LuaValue positional = dsl(Kind.CONDITION, "System.IsBlockNear").call(LuaValue.valueOf("minecraft:stone"), LuaValue.valueOf(4));
        assertEquals("minecraft:stone", positional.get("blockId").tojstring());

        LuaTable not = new LuaTable();
        not.set("isNot", LuaValue.TRUE);
        assertTrue(dsl(Kind.CONDITION, "TargetEntity.IsSet").call(not).get("isNot").toboolean());
    }

    @Test
    void dslRejectsUnknownArgsWrongTypesAndMissingRequiredArgs() {
        LuaTable unknown = new LuaTable();
        unknown.set("blockID", "minecraft:stone");
        LuaError e1 = assertThrows(LuaError.class, () -> dsl(Kind.ACTION, "TargetBlock.Place").call(unknown));
        assertTrue(e1.getMessage().contains("GoalAction.TargetBlock.Place") && e1.getMessage().contains("blockID"), e1.getMessage());

        LuaTable wrongType = new LuaTable();
        wrongType.set("percent", "half");
        LuaError e2 = assertThrows(LuaError.class, () -> dsl(Kind.CONDITION, "Self.IsHealthLow").call(wrongType));
        assertTrue(e2.getMessage().contains("percent"), e2.getMessage());

        LuaError e3 = assertThrows(LuaError.class, () -> dsl(Kind.ACTION, "TargetBlock.Place").call());
        assertTrue(e3.getMessage().contains("blockId"), e3.getMessage());

        LuaError e4 = assertThrows(LuaError.class, () -> dsl(Kind.CONDITION, "System.IsDaytime").call(LuaValue.valueOf(1)));
        assertTrue(e4.getMessage().contains("System.IsDaytime"), e4.getMessage());

        LuaTable notOnAction = new LuaTable();
        notOnAction.set("isNot", LuaValue.TRUE);
        assertThrows(LuaError.class, () -> dsl(Kind.ACTION, "Move.Stop").call(notOnAction));
    }

    @Test
    void emptyStringsFromTheNodeEditorMeanOmitted() {
        // ノードエディタは未入力の欄を "" で出す。既定値のある引数は既定値、必須引数は欠落として扱う
        LuaTable t = new LuaTable();
        t.set("distance", "");
        t.set("speed", "");
        LuaValue comp = dsl(Kind.ACTION, "Move.ToTargetBlock").call(t);
        assertTrue(comp.get("distance").isnil());

        LuaTable missing = new LuaTable();
        missing.set("blockId", "");
        assertThrows(LuaError.class, () -> dsl(Kind.ACTION, "TargetBlock.Place").call(missing));
    }

    // ==========================================
    // Lua → Java スナップショット（決定 LG）
    // ==========================================

    @Test
    void luaDefinitionIsCopiedAndIndependentOfTheTable() {
        LuaTable move = new LuaTable();
        move.set("type", "Move.ToTargetBlock");
        move.set("distance", 2.5);
        move.set("callback", new ZeroArgFunction() {
            @Override
            public LuaValue call() {
                return LuaValue.NIL;
            }
        });
        LuaTable cond = new LuaTable();
        cond.set("type", "TargetBlock.IsSet");
        cond.set("isNot", LuaValue.TRUE);
        move.set("condition", cond);
        LuaTable tick = new LuaTable();
        tick.set(1, move);
        LuaTable canUse = new LuaTable();
        LuaTable c1 = new LuaTable();
        c1.set("type", "System.IsDaytime");
        canUse.set(1, c1);
        LuaTable def = new LuaTable();
        def.set("canUse", canUse);
        def.set("tick", tick);
        def.set("isTarget", LuaValue.TRUE);

        GoalDefinition snapshot = GoalDefinition.fromLua(def);
        // 後から Lua 側を書き換えても影響しない
        move.set("distance", 99);
        cond.set("type", "Other");

        assertTrue(snapshot.isTarget());
        assertEquals("System.IsDaytime", snapshot.canUse().get(0).type());
        Call action = snapshot.tick().get(0);
        assertEquals(Kind.ACTION, action.kind());
        assertEquals(2.5, action.values().get("distance"));
        assertFalse(action.values().containsKey("speed"), "省略した引数は値に入れない（既定値は部品の宣言から）");
        assertFalse(action.values().containsKey("callback"), "関数は複製しない");
        assertFalse(action.values().containsKey("condition"), "予約キーは引数ではない");
        assertEquals(1, action.conditions().size());
        assertEquals("TargetBlock.IsSet", action.conditions().get(0).type());
        assertTrue(action.conditions().get(0).isNot());
        assertEquals(List.of(), snapshot.validate());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.tick().add(action));
    }

    @Test
    void conditionListFormIsAccepted() {
        LuaTable a = new LuaTable();
        a.set("type", "TargetEntity.ClearTarget");
        LuaTable list = new LuaTable();
        LuaTable c1 = new LuaTable();
        c1.set("type", "TargetEntity.IsSet");
        LuaTable c2 = new LuaTable();
        c2.set("type", "TargetEntity.IsAlive");
        c2.set("isNot", LuaValue.TRUE);
        list.set(1, c1);
        list.set(2, c2);
        a.set("condition", list);
        LuaTable tick = new LuaTable();
        tick.set(1, a);
        LuaTable def = new LuaTable();
        def.set("tick", tick);

        GoalDefinition snapshot = GoalDefinition.fromLua(def);
        assertEquals(2, snapshot.tick().get(0).conditions().size());
        assertFalse(snapshot.isTarget());
    }

    // ==========================================
    // 構築時の解決と部品インスタンス
    // ==========================================

    @Test
    void argumentIdsResolveByReferenceAndUnknownIdsAreNull() {
        Params args = new Params("test", GoalConditions.TARGET_BLOCK_IS_TYPE.get().params(),
                Map.of("blockId", "minecraft:wheat"));
        assertSame(Blocks.WHEAT, args.block("blockId"));
        Params other = new Params("test", com.nishiyu.lunex.lua.LuaSchema.ParamSchema.of(
                Param.required("itemId", LuaType.STR), Param.required("entityId", LuaType.STR), Param.required("bad", LuaType.STR),
                Param.optional("n", LuaType.NUM, 3.0)),
                Map.of("itemId", "minecraft:diamond", "entityId", "minecraft:cow", "bad", "lunex:no_such_block"));
        assertSame(Items.DIAMOND, other.item("itemId"));
        assertSame(EntityType.COW, other.entityType("entityId"));
        assertNull(other.block("bad"), "未登録の ID は空気と誤一致させず null");
        assertNull(other.item("bad"));
        assertEquals(3, other.integer("n"), "既定値");
        assertThrows(IllegalStateException.class, () -> other.str("absent"), "宣言されていない引数");
    }

    @Test
    void eachCompileCreatesAnIndependentInstance() {
        // 探索キャッシュ・実行間隔はインスタンスが持つ（旧 aiBlackboard の文字列キーの置き換え）
        GoalComponentSpec<?> near = GoalConditions.SYSTEM_IS_ENTITY_NEAR.get();
        Map<String, Object> args = Map.of("entityId", "minecraft:player");
        assertNotSame(near.compile(args), near.compile(args));
        GoalComponentSpec<?> move = GoalActions.MOVE_TO_TARGET_BLOCK.get();
        assertNotSame(move.compile(Map.of()), move.compile(Map.of()));
        // 解決できない ID の部品は、毎 tick 解析し直すのではなく構築時に「常に偽」へ畳む
        assertSame(GoalComponentSpec.Condition.ALWAYS_FALSE, GoalConditions.TARGET_BLOCK_IS_TYPE.get().compile(Map.of("blockId", "lunex:nope")));
    }

    // ==========================================
    // FakePlayer（PB-4）
    // ==========================================

    @Test
    void fakePlayerProfileIsStablePerMob() {
        UUID mob = UUID.randomUUID();
        assertEquals(MobFakePlayerContext.profileFor(mob), MobFakePlayerContext.profileFor(mob), "同じモブは同じプロファイル");
        assertNotEquals(MobFakePlayerContext.profileFor(mob).getId(), MobFakePlayerContext.profileFor(UUID.randomUUID()).getId());
        assertTrue(MobFakePlayerContext.profileFor(mob).getName().length() <= 16, "プレイヤー名の上限 16 文字");
    }
}
