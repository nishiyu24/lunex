package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.bio.AppearanceSpec;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.LegacyBioIds;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.bio.entity.traits.ModTraits;
import com.nishiyu.lunex.bio.entity.traits.TraitRegistry;
import com.nishiyu.lunex.bio.entity.traits.TraitSpec;
import com.nishiyu.lunex.lua.LuaBinder;
import com.nishiyu.lunex.lua.LuaEventSpec;
import com.nishiyu.lunex.lua.VmKind;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 宣言台帳（9 つのカスタムレジストリ）の整合（COMPILATION_SPEC §10.5 PX・決定 LH / LK）。
 * 起動時検証（{@link DeclarationLedger}）と同じ検査に加え、旧 NBT の読み替え表・BioPrinter の選択規則を固定する。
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
        assertFalse(ModRegistries.LUA_MODULE_REGISTRY.keySet().isEmpty());
        assertFalse(ModRegistries.LUA_EVENT_REGISTRY.keySet().isEmpty());
        // Lunex 本体の宣言数（同じクラスパスの拡張 MOD lunex_gametest の宣言を除く）
        assertEquals(92, lunex(ModRegistries.BIO_TRAIT_REGISTRY));
        assertEquals(20, lunex(ModRegistries.BIO_BEHAVIOR_REGISTRY));
        // 組み立て・修飾・展開 12、条件 20（PE-6 の time_between を含む）、行動 25（PE-3 の skill を含む）
        assertEquals(57, lunex(ModRegistries.BT_NODE_REGISTRY));
        assertEquals(5, lunex(ModRegistries.BIO_APPEARANCE_REGISTRY));
        // PE-2 のセンサーの種類 14、PE-3 の技の見本 3
        assertEquals(14, lunex(ModRegistries.SENSOR_REGISTRY));
        assertEquals(3, lunex(ModRegistries.SKILL_REGISTRY));
        // PL-3 の Lunex Script の API の宣言（Lua の実行環境・共通の型・マシン 15・BioMob 3・画面 1）
        assertEquals(21, lunex(ModRegistries.SCRIPT_MODULE_REGISTRY));
    }

    private static long lunex(net.minecraft.core.Registry<?> registry) {
        return registry.keySet().stream().filter(id -> id.getNamespace().equals("lunex")).count();
    }

    // ==========================================
    // Lua
    // ==========================================

    @Test
    void hurtEventHasSeparateListenerAndHandlerNames() {
        LuaEventSpec hurt = com.nishiyu.lunex.api.LuaEvents.HURT.get();
        assertEquals("hurt", hurt.listenerName());
        assertEquals("on_hurt", hurt.handlerName());
        assertTrue(hurt.appliesTo(VmKind.ENTITY));
        assertFalse(hurt.appliesTo(VmKind.MACHINE));
    }

    @Test
    void reservedGlobalsCoverEveryModuleAndHandler() {
        for (VmKind kind : List.of(VmKind.MACHINE, VmKind.ENTITY)) {
            Set<String> reserved = LuaBinder.reservedGlobals(kind);
            LuaBinder.eventsFor(kind).forEach(e -> assertTrue(reserved.contains(e.handlerName()), kind + ": " + e.handlerName()));
            LuaBinder.modulesFor(kind).forEach(m -> assertTrue(reserved.containsAll(m.globals()), kind + ": " + m.globals()));
        }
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
    // 旧 NBT の読み替え（決定 LK）
    // ==========================================

    @Test
    void legacyTablesAreFixedAndResolve() {
        assertEquals(92, LegacyBioIds.TRAITS.size());
        assertEquals(20, LegacyBioIds.BEHAVIORS.size());
        assertEquals("bio_core", LegacyBioIds.TRAITS.get(0));
        assertEquals("shapeshifter", LegacyBioIds.TRAITS.get(91));
        assertEquals("follower", LegacyBioIds.BEHAVIORS.get(0));
        assertEquals("mechanical", LegacyBioIds.BEHAVIORS.get(19));
        assertEquals(new HashSet<>(LegacyBioIds.TRAITS).size(), LegacyBioIds.TRAITS.size(), "重複なし");
        for (int i = 0; i < LegacyBioIds.TRAITS.size(); i++) assertTrue(TraitRegistry.exists(LegacyBioIds.trait(i)), "trait " + i);
        for (int i = 0; i < LegacyBioIds.BEHAVIORS.size(); i++) assertNotNull(BehaviorSpec.get(LegacyBioIds.behavior(i)), "behavior " + i);
    }

    @Test
    void legacyArraysReadAsIdsDroppingOutOfRangeValues() {
        assertEquals(List.of(ModBehaviors.MECHANICAL.getId(), ModBehaviors.FOLLOWER.getId()),
                LegacyBioIds.behaviors(new int[]{19, 0, 0, 99, -1}));
        assertEquals(List.of(ModTraits.BIO_CORE.getId()), LegacyBioIds.traits(new int[]{0, 500}));
    }

    @Test
    void currentDeclarationOrderStillMatchesTheLegacyTables() {
        // 宣言順を変えても旧 NBT は表で読めるが、PX の時点では宣言順と表が一致していることを確かめておく
        List<String> traitPaths = TraitRegistry.all().stream().filter(e -> e.id().getNamespace().equals("lunex")).map(e -> e.id().getPath()).toList();
        assertEquals(LegacyBioIds.TRAITS, traitPaths);
        List<String> behaviorPaths = BehaviorSpec.all().stream().filter(e -> e.id().getNamespace().equals("lunex")).map(e -> e.id().getPath()).toList();
        assertEquals(LegacyBioIds.BEHAVIORS, behaviorPaths);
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
        assertFalse(ModBehaviors.MECHANICAL.get().isUnlocked(Map.of()), "Lua 制御は素材が必要");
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
        assertEquals("Lua Control", ModBehaviors.MECHANICAL.get().nameEn());
        assertTrue(BehaviorSpec.allMaterials().contains(Items.LEAD));
        assertTrue(BehaviorSpec.allMaterials().contains(ModRegistries.SIMPLE_MACHINE_ITEM.get()));
    }

    // ==========================================
    // ビヘイビアツリーのノード・外観
    // ==========================================

    @Test
    void btNodeLuaNamesAreUniqueAndIdsFollowTheKind() {
        Set<String> names = new HashSet<>();
        for (BtNodeSpec spec : ModRegistries.BT_NODE_REGISTRY) {
            assertTrue(names.add(spec.luaName()), spec.luaName());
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
