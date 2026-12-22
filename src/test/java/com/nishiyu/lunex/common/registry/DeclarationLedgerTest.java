package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.bio.AppearanceSpec;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.bio.entity.traits.ModTraits;
import com.nishiyu.lunex.bio.entity.traits.TraitRegistry;
import com.nishiyu.lunex.bio.entity.traits.TraitSpec;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 宣言台帳（7 つのカスタムレジストリ）の整合（COMPILATION_SPEC §10.5 PX・決定 LH / LK）。
 * 起動時検証（{@link DeclarationLedger}）と同じ検査に加え、ID の読み方（名前空間が必要）・BioPrinter の選択規則を固定する。
 */
class DeclarationLedgerTest {

    @BeforeAll
    static void registerMainframeComponents() {
        // 必要機能の提供元は共通セットアップで登録される（起動時検証は FMLLoadCompleteEvent で行う）
        if (MainframeComponentRegistry.getAll().isEmpty()) MainframeComponentRegistry.registerCoreComponents();
    }

    @Test
    void ledgerResolvesEveryReference() {
        assertEquals(List.of(), DeclarationLedger.validate());
    }

    @Test
    void everyRegistryIsPopulated() {
        // Lunex 本体の宣言数（同じクラスパスの拡張 MOD lunex_gametest の宣言を除く）
        assertEquals(92, lunex(ModRegistries.BIO_TRAIT_REGISTRY));
        assertEquals(20, lunex(ModRegistries.BIO_BEHAVIOR_REGISTRY));
        // 組み立て・修飾・展開 12、条件 20（PE-6 の time_between を含む）、行動 25（PE-3 の skill を含む）
        assertEquals(57, lunex(ModRegistries.BT_NODE_REGISTRY));
        assertEquals(5, lunex(ModRegistries.BIO_APPEARANCE_REGISTRY));
        // PE-2 のセンサーの種類 14、PE-3 の技の見本 3
        assertEquals(14, lunex(ModRegistries.SENSOR_REGISTRY));
        assertEquals(3, lunex(ModRegistries.SKILL_REGISTRY));
        // PL-3 の Lunex Script の API の宣言（共通の型・マシン 15・マシンとモブの無線・BioMob 3・画面 1）
        assertEquals(21, lunex(ModRegistries.SCRIPT_MODULE_REGISTRY));
    }

    private static long lunex(net.minecraft.core.Registry<?> registry) {
        return registry.keySet().stream().filter(id -> id.getNamespace().equals("lunex")).count();
    }

    // ==========================================
    // 特性
    // ==========================================

    @Test
    void traitIdsTranslationsAndPrerequisites() {
        TraitSpec vitality = ModTraits.VITALITY.get();
        assertEquals("trait.lunex.vitality.name", TraitSpec.nameKey(ModTraits.VITALITY.getId()));
        assertFalse(vitality.nameEn().isEmpty() || vitality.nameJa().isEmpty() || vitality.descEn().isEmpty() || vitality.descJa().isEmpty());
        for (TraitRegistry.Entry e : TraitRegistry.all()) {
            e.spec().prerequisites().forEach(p -> assertTrue(TraitRegistry.exists(p), e.id() + " → " + p));
        }
    }

    @Test
    void traitUnlockFollowsMaterialsAndPrerequisites() {
        ResourceLocation core = ModTraits.BIO_CORE.getId();
        // 前提のない特性は、必要素材だけで解放される
        TraitSpec spec = TraitRegistry.get(core);
        assertNotNull(spec);
        Map<String, Integer> mats = new HashMap<>();
        for (TraitSpec.ItemRequirement r : spec.requirements()) mats.put(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(r.item()).toString(), r.count());
        assertTrue(TraitRegistry.isUnlocked(core, mats));
        assertFalse(TraitRegistry.isUnlocked(ModRegistries.id("no_such_trait"), mats));
    }

    @Test
    void onlyTraitsWithEffectsRunHooks() {
        // 効果を持たない特性（ステータス補正だけ）はフック一覧に入らない（毎 tick 回さない）
        long withoutEffects = TraitRegistry.all().stream().filter(e -> !e.spec().hasEffects()).count();
        assertTrue(withoutEffects > 0);
        assertTrue(ModTraits.REGENERATION.get().hasEffects());
        assertFalse(ModTraits.VITALITY.get().hasEffects());
    }

    // ==========================================
    // ID の読み方
    // ==========================================

    @Test
    void idsNeedANamespace() {
        assertEquals(ModTraits.VITALITY.getId(), ModRegistries.parseId("lunex:vitality"));
        assertNull(ModRegistries.parseId("vitality"), "名前空間のない名前は読まない");
        assertNull(ModRegistries.parseId(":vitality"));
        assertNull(ModRegistries.parseId("lunex:Bad Name"));
        assertNull(ModRegistries.parseId(""));
        assertNull(ModRegistries.parseId(null));
    }

    // ==========================================
    // ビヘイビアの選択規則（BioPrinter・AI タブ共通）
    // ==========================================

    @Test
    void behaviorSelectionRules() {
        Map<String, Integer> mats = new HashMap<>();
        mats.put("minecraft:bone", 64);
        mats.put("minecraft:rotten_flesh", 64);
        ResourceLocation follower = ModBehaviors.FOLLOWER.getId();
        ResourceLocation wait = ModBehaviors.WAIT.getId();
        ResourceLocation wander = ModBehaviors.WANDER.getId();
        ResourceLocation autonomous = ModBehaviors.AUTONOMOUS.getId();

        List<ResourceLocation> sel = BehaviorSpec.toggled(List.of(), follower, mats);
        assertEquals(List.of(follower), sel);
        sel = BehaviorSpec.toggled(sel, wait, mats);
        sel = BehaviorSpec.toggled(sel, wander, mats);
        assertEquals(3, sel.size());
        assertNull(BehaviorSpec.toggled(sel, autonomous, mats), "同時選択は 3 つまで");
        assertEquals(List.of(wait, wander), BehaviorSpec.toggled(sel, follower, mats), "選択済みは外せる");
        assertNull(BehaviorSpec.toggled(List.of(), ModRegistries.id("no_such_behavior"), mats));
    }

    @Test
    void exclusiveBehaviorIsSelectedAlone() {
        List<ResourceLocation> exclusive = BehaviorSpec.all().stream().filter(e -> e.spec().exclusive()).map(BehaviorSpec.Entry::id).toList();
        assertEquals(List.of(ModBehaviors.MECHANICAL.getId()), exclusive);
        assertFalse(ModBehaviors.MECHANICAL.get().isUnlocked(Map.of()), "プログラム制御は素材が必要");
        Map<String, Integer> mats = new HashMap<>();
        mats.put(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(ModRegistries.SIMPLE_MACHINE_ITEM.get()).toString(), 1);
        assertFalse(ModBehaviors.MECHANICAL.get().isUnlocked(mats), "機械ポイントが 15% 未満");
        mats.put("minecraft:redstone", 10);
        assertTrue(ModBehaviors.MECHANICAL.get().isUnlocked(mats));
        List<ResourceLocation> sel = BehaviorSpec.toggled(List.of(ModBehaviors.FOLLOWER.getId()), ModBehaviors.MECHANICAL.getId(), mats);
        assertEquals(List.of(ModBehaviors.MECHANICAL.getId()), sel, "排他ビヘイビアは他を外す");
        assertNull(BehaviorSpec.toggled(sel, ModBehaviors.FOLLOWER.getId(), mats), "排他ビヘイビアの選択中は他を選べない");
    }

    @Test
    void behaviorTranslationKeysAreUnchanged() {
        assertEquals("behavior.lunex.mechanical.name", BehaviorSpec.nameKey(ModBehaviors.MECHANICAL.getId()));
        assertEquals("Program Control", ModBehaviors.MECHANICAL.get().nameEn());
        assertTrue(BehaviorSpec.allMaterials().contains(Items.LEAD));
        assertTrue(BehaviorSpec.allMaterials().contains(ModRegistries.SIMPLE_MACHINE_ITEM.get()));
    }

    // ==========================================
    // ビヘイビアツリーのノード・外観
    // ==========================================

    @Test
    void btNodeNamesAreUniqueAndIdsFollowTheKind() {
        Set<String> names = new HashSet<>();
        for (BtNodeSpec spec : ModRegistries.BT_NODE_REGISTRY) {
            assertTrue(names.add(spec.qualifiedName()), spec.qualifiedName());
            ResourceLocation id = BtNodeSpec.idOf(spec);
            assertEquals(spec.kind().name().toLowerCase(Locale.ROOT) + "/" + spec.name(), Objects.requireNonNull(id).getPath());
            assertFalse(spec.doc().ja().isEmpty() || spec.doc().en().isEmpty(), id + " の説明");
        }
        assertEquals(Set.of(), Set.copyOf(names.stream().filter(n -> n.startsWith("bt.cond.") || n.startsWith("bt.action.")).filter(n -> n.contains("-")).toList()));
    }

    @Test
    void everyBehaviorExceptWaitDeclaresATree() {
        for (BehaviorSpec.Entry e : BehaviorSpec.all()) {
            if (!e.id().getNamespace().equals("lunex")) continue;
            assertEquals(e.id().equals(ModBehaviors.WAIT.getId()), e.spec().trees().isEmpty(), e.id().toString());
        }
    }

    @Test
    void defaultAppearanceIsDeclared() {
        assertNotNull(AppearanceSpec.resolve(AppearanceSpec.DEFAULT_KEY));
    }
}
