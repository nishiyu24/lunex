package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.bio.entity.CustomBehaviorRegistry;
import com.nishiyu.lunex.bio.entity.CustomBehaviorRegistry.BehaviorDef;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.MobFakePlayerContext;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry.ArgSpec;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentRegistry.Kind;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition.Args;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition.Call;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.ZeroArgFunction;

import java.util.*;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * BioMob の AI 定義の整合（COMPILATION_SPEC.md §10.5 PB-1・決定 LH）。
 * <p>
 * 修正前は、プリセットが実在しない部品名 14 種を参照して黙って捨てられ、ビヘイビア 4 種が未登録の Goal を
 * {@code Objects.requireNonNull} で取得して生成・読込が NPE で失敗していた。ここではモブ無しで定義を組み立てて検査する。
 */
class GoalComponentIntegrityTest {

    /** 修正前のプリセットが参照していた、実在しない部品名（§10.5 PB の対応表）。 */
    private static final Set<String> LEGACY_MISSING_NAMES = Set.of(
            "TargetEntity.HasTarget", "TargetBlock.HasTarget",
            "TargetEntity.Forget", "TargetBlock.Forget",
            "TargetEntity.DistanceLessThan", "TargetBlock.DistanceLessThan",
            "TargetEntity.RememberNear", "TargetBlock.RememberNear",
            "System.HasEntityNear", "System.HasBlockTypeNear",
            "TargetEntity.RememberAttacker",
            "TargetEntity.Attack", "TargetEntity.PickUp", "TargetEntity.Breed");

    /** ビヘイビアの AI 構成を、モブを作らずに記録する。 */
    private record Recorded(String goal, double speed, Map<String, ?> options) {
    }

    private static List<Recorded> record(BehaviorDef def) {
        List<Recorded> named = new ArrayList<>();
        def.aiSetup().apply(new CustomBehaviorRegistry.AiSink() {
            @Override
            public void goal(int priority, Function<CustomBioMobEntity, Goal> factory) {
                assertNotNull(factory);
            }

            @Override
            public void target(int priority, Function<CustomBioMobEntity, Goal> factory) {
                assertNotNull(factory);
            }

            @Override
            public void named(int priority, String goalName, double speed, Map<String, ?> options) {
                named.add(new Recorded(goalName, speed, options));
            }
        }, 10);
        return named;
    }

    private static List<Call> allCalls(GoalDefinition def) {
        List<Call> calls = new ArrayList<>(def.canUse());
        for (Call a : def.tick()) {
            calls.add(a);
            calls.addAll(a.conditions());
        }
        return calls;
    }

    // ==========================================
    // プリセット
    // ==========================================

    @Test
    void everyPresetReferencesOnlyRegisteredComponentsWithRequiredArgs() {
        assertFalse(MobGoalRegistry.presetNames().isEmpty());
        for (String name : MobGoalRegistry.presetNames()) {
            GoalDefinition def = MobGoalRegistry.buildPreset(name, 1.0, Args.emptyOptions());
            assertNotNull(def, name);
            assertEquals(List.of(), def.validate(), "プリセット " + name + " の不整合");
            assertFalse(def.tick().isEmpty(), name + " に実行するアクションがない");
        }
    }

    @Test
    void noPresetUsesTheLegacyMissingNames() {
        for (String name : MobGoalRegistry.presetNames()) {
            for (Call c : allCalls(MobGoalRegistry.buildPreset(name, 1.0, Args.emptyOptions()))) {
                assertFalse(LEGACY_MISSING_NAMES.contains(c.type()), name + " が旧名 " + c.type() + " を参照している");
            }
        }
    }

    @Test
    void movementGoalsPassTheirSpeed() {
        for (String name : MobGoalRegistry.presetNames()) {
            for (Call c : allCalls(MobGoalRegistry.buildPreset(name, 1.37, Args.emptyOptions()))) {
                if (c.type().startsWith("Move.To")) {
                    assertEquals(1.37, c.args().num("speed"), 1e-9, name + " の " + c.type() + " に speed が渡っていない");
                }
            }
        }
    }

    @Test
    void nonTargetPresetsAreGuardedByACondition() {
        // canUse が空だと常に真になり、MOVE/LOOK を握り続けて他の Goal が動かない（修正前の不具合）
        for (String name : MobGoalRegistry.presetNames()) {
            GoalDefinition def = MobGoalRegistry.buildPreset(name, 1.0, Args.emptyOptions());
            if (!def.isTarget()) assertFalse(def.canUse().isEmpty(), name + " の canUse が空");
        }
    }

    // ==========================================
    // ビヘイビア
    // ==========================================

    @Test
    void everyBehaviorReferencesRegisteredGoals() {
        for (BehaviorDef def : CustomBehaviorRegistry.BEHAVIORS) {
            for (Recorded r : record(def)) {
                assertTrue(MobGoalRegistry.exists(r.goal()), def.key() + " が未登録の Goal " + r.goal() + " を参照している");
                GoalDefinition preset = MobGoalRegistry.buildPreset(r.goal(), r.speed(), Args.options(r.options()));
                if (preset != null) assertEquals(List.of(), preset.validate(), def.key() + " → " + r.goal());
            }
        }
    }

    @Test
    void previouslyCrashingBehaviorsNowHaveGoals() {
        for (String key : List.of("archer", "kamikaze", "torch_placing", "fisher")) {
            BehaviorDef def = CustomBehaviorRegistry.getBehaviorByKey(key);
            assertNotNull(def, key);
            List<Recorded> named = record(def);
            assertFalse(named.isEmpty(), key);
            named.forEach(r -> assertTrue(MobGoalRegistry.javaGoalNames().contains(r.goal()), key + " → " + r.goal()));
        }
    }

    @Test
    void behaviorIdsAndKeysAreUnique() {
        Set<Integer> ids = new HashSet<>();
        Set<String> keys = new HashSet<>();
        for (BehaviorDef def : CustomBehaviorRegistry.BEHAVIORS) {
            assertTrue(ids.add(def.id()), "重複 ID " + def.id());
            assertTrue(keys.add(def.key()), "重複キー " + def.key());
        }
    }

    // ==========================================
    // 部品の宣言
    // ==========================================

    @Test
    void componentArgumentDeclarationsAreWellFormed() {
        for (Kind kind : Kind.values()) {
            Set<String> keys = kind == Kind.CONDITION ? GoalComponentRegistry.getConditionKeys() : GoalComponentRegistry.getActionKeys();
            assertFalse(keys.isEmpty(), kind.name());
            for (String type : keys) {
                Set<String> names = new HashSet<>();
                for (ArgSpec a : GoalComponentRegistry.getArgSpecs(kind, type)) {
                    assertTrue(Set.of("str", "num", "bool").contains(a.type()), type + " の型 " + a.type());
                    assertTrue(names.add(a.name()), type + " の引数名が重複: " + a.name());
                }
            }
        }
    }

    @Test
    void movementDistanceAndSpeedAreOptional() {
        for (String type : List.of("Move.ToTargetEntity", "Move.ToTargetBlock")) {
            assertEquals(0.0, GoalComponentRegistry.argSpec(Kind.ACTION, type, "distance").defaultValue(), type);
            assertEquals(1.0, GoalComponentRegistry.argSpec(Kind.ACTION, type, "speed").defaultValue(), type);
        }
        assertNotNull(GoalComponentRegistry.argSpec(Kind.ACTION, "TargetBlock.FindAndTarget", "radius"));
        assertNotNull(GoalComponentRegistry.argSpec(Kind.ACTION, "TargetEntity.FindAndTarget", "radius"));
    }

    @Test
    void validationReportsUnknownComponentsAndMissingArgs() {
        GoalDefinition bad = GoalDefinition.builder()
                .canUse(GoalDefinition.cond("Nope.Missing"))
                .tick(GoalDefinition.act("TargetBlock.Place"), GoalDefinition.cond("Self.IsHealthLow"))
                .build();
        List<String> problems = bad.validate();
        assertEquals(3, problems.size(), problems.toString());
        assertTrue(problems.get(0).contains("Nope.Missing"));
        assertTrue(problems.get(1).contains("blockId"));
        assertTrue(problems.get(2).contains("percent"));
    }

    @Test
    void parseRejectsDefaultsForUndeclaredArgs() {
        assertThrows(IllegalStateException.class,
                () -> GoalComponentRegistry.parseArgs("X", new String[]{"num:a"}, new String[]{"b=1"}));
        assertEquals(List.of(new ArgSpec("num", "a", 2.5)),
                GoalComponentRegistry.parseArgs("X", new String[]{"num:a"}, new String[]{"a=2.5"}));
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
        assertEquals(2.5, action.args().num("distance"));
        assertEquals(1.0, action.args().num("speed"), "省略した speed は既定値");
        assertFalse(action.args().has("callback"), "関数は複製しない");
        assertEquals(1, action.conditions().size());
        assertEquals("TargetBlock.IsSet", action.conditions().get(0).type());
        assertTrue(action.conditions().get(0).args().isNot());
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

    @Test
    void argumentIdsResolveOnceByReference() {
        Args args = Args.of(Kind.CONDITION, "TargetBlock.IsType", false,
                "blockId", "minecraft:wheat", "itemId", "minecraft:diamond", "entityId", "minecraft:cow", "bad", "lunex:no_such_block");
        assertSame(Blocks.WHEAT, args.block("blockId"));
        assertSame(args.block("blockId"), args.block("blockId"));
        assertSame(Items.DIAMOND, args.item("itemId"));
        assertSame(EntityType.COW, args.entityType("entityId"));
        assertNull(args.block("bad"), "未登録の ID は空気と誤一致させず null");
        assertNull(args.item("bad"));
        assertThrows(GoalDefinition.MissingArgumentException.class, () -> args.str("absent"));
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
