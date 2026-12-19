package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.nishiyu.lunex.bio.entity.bt.BtActions.*;
import static com.nishiyu.lunex.bio.entity.bt.BtConditions.*;
import static com.nishiyu.lunex.bio.entity.bt.BtNodes.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 木の宣言の検証・組み立て（COMPILATION_SPEC §10.5 PT-2 / PT-3・決定 LH）。
 * 誤りは宣言の時点で、ノード名・引数名・記憶のキー名を含む文になることを固定する。
 */
class BehaviorTreeTest {

    // ==========================================
    // ビヘイビアの木
    // ==========================================

    @Test
    void everyBehaviorTreeValidatesAndCompiles() {
        for (BehaviorSpec.Entry e : BehaviorSpec.all()) {
            for (BehaviorSpec.StageTree t : e.spec().trees()) {
                assertEquals(List.of(), BehaviorTree.validate(t.tree()), e.id() + " " + t.stage());
                assertNotNull(BehaviorTree.compile(t.tree()));
            }
            TreeSpec combined = e.spec().combinedTree(e.id());
            assertEquals(List.of(), BehaviorTree.validate(combined), e.id() + " combined");
            assertEquals(e.id().getPath(), BehaviorTree.compile(combined).label());
        }
    }

    @Test
    void behaviorsUseTheIntendedStages() {
        assertEquals(Stage.FOLLOW, stageOf(ModBehaviors.FOLLOWER.get()));
        assertEquals(Stage.SURVIVAL, stageOf(ModBehaviors.TIMID.get()));
        assertEquals(Stage.COMBAT, stageOf(ModBehaviors.FIGHTER.get()));
        assertEquals(Stage.WORK, stageOf(ModBehaviors.LUMBERJACK.get()));
        assertEquals(Stage.IDLE, stageOf(ModBehaviors.WANDER.get()));
        assertEquals(Stage.AMBIENT, stageOf(ModBehaviors.TORCH_PLACING.get()));
        assertEquals(Stage.WORK, stageOf(ModBehaviors.MECHANICAL.get()));
    }

    private static Stage stageOf(BehaviorSpec spec) {
        assertEquals(1, spec.trees().size());
        return spec.trees().get(0).stage();
    }

    @Test
    void behaviorExpansionInlinesTheBehaviorsTree() {
        TreeSpec tree = sequence(behavior(ModBehaviors.FOLLOWER.getId()), WAIT.with("ticks", 5));
        assertEquals(List.of(), BehaviorTree.validate(tree));
        BtNode root = BehaviorTree.compile(tree);
        assertEquals("follower", root.children().get(0).label());
        List<String> problems = BehaviorTree.validate(BEHAVIOR.with("id", "lunex:no_such_behavior"));
        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("bt.behavior") && problems.get(0).contains("no_such_behavior"), problems.get(0));
    }

    // ==========================================
    // 検証
    // ==========================================

    @Test
    void aKeyThatNobodyWritesIsAnError() {
        List<String> problems = BehaviorTree.validate(ATTACK_MELEE.with("key", "enemy"));
        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("bt.action.attack_melee") && problems.get(0).contains("enemy") && problems.get(0).contains("key"),
                problems.get(0));
        assertEquals(List.of(), BehaviorTree.validate(ATTACK_MELEE.with("key", "enemy"), Map.of("enemy", Blackboard.Type.ANY)),
                "mob.setTree の inputs で宣言すれば読める");
        assertEquals(List.of(), BehaviorTree.validate(MOVE_TO.with("key", BehaviorTree.DESTINATION)), "システムのキーは書かなくてよい");
    }

    @Test
    void readAndWriteTypesMustMatch() {
        TreeSpec tree = sequence(
                FIND_BLOCK.with("block", "minecraft:oak_log", "store", "x"),
                ATTACK_MELEE.with("key", "x"));
        List<String> problems = BehaviorTree.validate(tree);
        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("entity") && problems.get(0).contains("block"), problems.get(0));
        // move_to はエンティティでもブロックでもよい
        assertEquals(List.of(), BehaviorTree.validate(sequence(
                FIND_BLOCK.with("block", "minecraft:oak_log", "store", "x"), MOVE_TO.with("key", "x"))));
    }

    @Test
    void paramsAndChildrenAreChecked() {
        List<String> unknown = BehaviorTree.validate(WAIT.with("tiks", 5));
        assertTrue(unknown.get(0).contains("bt.action.wait") && unknown.get(0).contains("tiks"), unknown.toString());
        List<String> missing = BehaviorTree.validate(HEALTH_BELOW.with());
        assertTrue(missing.get(0).contains("percent"), missing.toString());
        List<String> wrongType = BehaviorTree.validate(WAIT.with("ticks", true));
        assertTrue(wrongType.get(0).contains("ticks"), wrongType.toString());
        List<String> children = BehaviorTree.validate(INVERT.of());
        assertTrue(children.get(0).contains("bt.invert") && children.get(0).contains("子"), children.toString());
        List<String> guard = BehaviorTree.validate(GUARD.of(DAYTIME.with()));
        assertTrue(guard.get(0).contains("bt.guard"), guard.toString());
    }

    @Test
    void unresolvableIdsAreReportedWithTheParamName() {
        List<String> entity = BehaviorTree.validate(ENTITY_NEAR.with("type", "minecraft:no_such_mob"));
        assertTrue(entity.get(0).contains("bt.cond.entity_near") && entity.get(0).contains("type"), entity.toString());
        List<String> block = BehaviorTree.validate(FIND_BLOCK.with("block", "minecraft:no_such_block", "store", "b"));
        assertTrue(block.get(0).contains("bt.action.find_block") && block.get(0).contains("block"), block.toString());
        List<String> filter = BehaviorTree.validate(ENTITY_NEAR.with("type", "@monster", "filter", "friendly"));
        assertTrue(filter.get(0).contains("filter"), filter.toString());
        List<String> policy = BehaviorTree.validate(new TreeSpec(PARALLEL.id(), Map.of("policy", "most"), List.of(WAIT.with()), ""));
        assertTrue(policy.get(0).contains("policy"), policy.toString());
        List<String> ingredients = BehaviorTree.validate(CRAFT.with("result", "minecraft:stick", "ingredients", "minecraft:oak_planks*x"));
        assertTrue(ingredients.get(0).contains("ingredients"), ingredients.toString());
    }

    @Test
    void compiledNodesAreIndependentInstances() {
        TreeSpec tree = sequence(WAIT.with("ticks", 3));
        BtNode a = BehaviorTree.compile(tree);
        BtNode b = BehaviorTree.compile(tree);
        assertNotSame(a, b);
        assertNotSame(a.children().get(0), b.children().get(0), "モブごと・木ごとに別のノード（状態を共有しない）");
        assertEquals("wait", a.children().get(0).label());
        assertEquals("named", BehaviorTree.compile(tree.named("named")).label());
    }

    @Test
    void treeSpecIsImmutableData() {
        TreeSpec spec = MOVE_TO.with("key", "a", "distance", 2);
        assertEquals(2.0, spec.params().get("distance"), "数値は Double にそろえる");
        assertThrows(UnsupportedOperationException.class, () -> spec.params().put("x", 1.0));
        assertThrows(UnsupportedOperationException.class, () -> spec.children().add(spec));
    }
}
