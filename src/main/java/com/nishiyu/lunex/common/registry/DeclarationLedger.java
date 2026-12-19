package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.AppearanceSpec;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.bt.BehaviorTree;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.bio.entity.traits.TraitRegistry;
import com.nishiyu.lunex.bio.entity.traits.TraitSpec;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.FMLEnvironment;

import java.util.*;
import java.util.function.Function;

/**
 * 宣言台帳（7 つのカスタムレジストリ。PT で goal_component / goal_preset を bt_node に置き換え、PE で sensor・skill を、
 * PL-3 で script_module を加えた）の起動時検証（COMPILATION_SPEC §10.5 PX・決定 LH）。
 * <p>
 * 全 MOD の登録と共通セットアップが終わった後（{@code FMLLoadCompleteEvent}）に、宣言どうしの参照を解決する。
 * 開発環境では 1 件でも解決できなければ起動を止め、本番環境ではエラーログに留める。
 * 同じ検査を {@code DeclarationLedgerTest} が単体テストとして実行する。
 */
public final class DeclarationLedger {

    private DeclarationLedger() {
    }

    /** 起動時に呼ぶ。問題があれば開発環境では例外で止める。 */
    public static void validateOnStartup() {
        for (String w : validateScriptWarnings()) Lunex.LOGGER.warn("[Lunex] {}", w);
        List<String> problems = validate();
        if (problems.isEmpty()) {
            Lunex.LOGGER.info("[Lunex] 宣言台帳の検証: 問題なし");
            return;
        }
        String report = "宣言台帳の参照を解決できません（" + problems.size() + " 件）:\n  - " + String.join("\n  - ", problems);
        if (!FMLEnvironment.production) throw new IllegalStateException(report);
        Lunex.LOGGER.error("[Lunex] {}", report);
    }

    /** すべての検査を行い、問題を列挙する（空なら妥当）。 */
    public static List<String> validate() {
        List<String> problems = new ArrayList<>();
        problems.addAll(validateTraits());
        problems.addAll(validateBtNodes());
        problems.addAll(validateBehaviors());
        problems.addAll(validateAppearances());
        problems.addAll(validateSensorsAndSkills());
        problems.addAll(validateScriptModules());
        return problems;
    }

    /**
     * Lunex Script の台帳（PL-3）: 宣言の型が読めること、日英の説明、本体の BT のノードがすべて Lunex Script に出ること、
     * 必要な機能を提供するメインフレームの部品があること。
     */
    public static List<String> validateScriptModules() {
        List<String> problems = new ArrayList<>(com.nishiyu.lunex.script.ScriptLedger.fromRegistries().validate());
        Set<String> features = new HashSet<>();
        MainframeComponentRegistry.getAll().values().forEach(d -> features.addAll(d.getFeatures()));
        for (var e : ModRegistries.SCRIPT_MODULE_REGISTRY.entrySet()) {
            String feature = e.getValue().requiredFeature();
            if (!feature.isEmpty() && !features.contains(feature)) {
                problems.add("script_module: " + e.getKey().location() + " の必要機能 " + feature + " を提供するメインフレーム部品がない");
            }
        }
        return problems;
    }

    /** アドオンの BT のノードのうち、Lunex Script に出せないもの（起動は止めず警告する）。 */
    public static List<String> validateScriptWarnings() {
        return com.nishiyu.lunex.script.ScriptLedger.fromRegistries().warnings();
    }

    /** センサー・技の宣言（説明があること。相手を取る技は範囲が正、技は少なくとも 1 tick かかる）。 */
    public static List<String> validateSensorsAndSkills() {
        List<String> problems = new ArrayList<>();
        for (var e : ModRegistries.SENSOR_REGISTRY.entrySet()) {
            if (e.getValue().doc().ja().isBlank() || e.getValue().doc().en().isBlank()) problems.add("sensor: " + e.getKey().location() + " の説明が空");
        }
        for (var e : ModRegistries.SKILL_REGISTRY.entrySet()) {
            var spec = e.getValue();
            ResourceLocation id = e.getKey().location();
            if (spec.doc().ja().isBlank() || spec.doc().en().isBlank()) problems.add("skill: " + id + " の説明が空");
            if (spec.needsTarget() && spec.range() <= 0) problems.add("skill: " + id + " は相手を取るのに範囲が 0 以下");
            if (spec.windup() + spec.active() + spec.recovery() <= 0) problems.add("skill: " + id + " の時間が 0（タスクにならない）");
        }
        return problems;
    }

    // ==========================================
    // Bio
    // ==========================================

    /** 前提特性の解決・前提の循環・必要素材の解決。 */
    public static List<String> validateTraits() {
        List<String> problems = new ArrayList<>();
        for (TraitRegistry.Entry e : TraitRegistry.all()) {
            for (ResourceLocation pre : e.spec().prerequisites()) {
                if (!TraitRegistry.exists(pre)) problems.add("bio_trait: " + e.id() + " の前提特性 " + pre + " が未登録");
            }
            for (TraitSpec.ItemRequirement req : e.spec().requirements()) {
                try {
                    if (req.item() == Items.AIR) problems.add("bio_trait: " + e.id() + " の必要素材が空気");
                } catch (RuntimeException ex) {
                    problems.add("bio_trait: " + e.id() + " の必要素材を解決できない: " + ex.getMessage());
                }
            }
            if (reachesItself(e.id(), e.id(), new HashSet<>())) problems.add("bio_trait: " + e.id() + " の前提特性が循環している");
        }
        return problems;
    }

    private static boolean reachesItself(ResourceLocation start, ResourceLocation current, Set<ResourceLocation> seen) {
        TraitSpec spec = TraitRegistry.get(current);
        if (spec == null) return false;
        for (ResourceLocation pre : spec.prerequisites()) {
            if (pre.equals(start)) return true;
            if (seen.add(pre) && reachesItself(start, pre, seen)) return true;
        }
        return false;
    }

    /** BT のノードの名前で、組み立て・修飾ノードに使えない名前（{@code bt.cond.*}・{@code bt.action.*}・{@code bt.named} と重なる）。 */
    public static final Set<String> BT_RESERVED = Set.of("cond", "action", "named");

    /** ノード名の一意性・予約名・引数の既定値の型。 */
    public static List<String> validateBtNodes() {
        List<String> problems = new ArrayList<>(unique("bt_node の名前", ModRegistries.BT_NODE_REGISTRY.stream().toList(),
                BtNodeSpec::qualifiedName, BtNodeSpec::idOf));
        for (BtNodeSpec spec : ModRegistries.BT_NODE_REGISTRY) {
            ResourceLocation id = BtNodeSpec.idOf(spec);
            if (!spec.kind().isLeaf() && BT_RESERVED.contains(spec.name())) {
                problems.add("bt_node: " + id + " の名前 " + spec.name() + " は bt テーブルの予約名");
            }
            for (var p : spec.params().params()) {
                if (p.defaultValue() != null && !p.accepts(p.defaultValue())) {
                    problems.add("bt_node: " + id + " の引数 " + p.name() + " の既定値 " + p.defaultValue() + " が " + p.type() + " 型ではない");
                }
            }
        }
        return problems;
    }

    /** ビヘイビアの木の検証（ノード・引数・子の数・黒板のキーの読み書き・ノードを実際に作れるか）。 */
    public static List<String> validateBehaviors() {
        List<String> problems = new ArrayList<>();
        for (BehaviorSpec.Entry e : BehaviorSpec.all()) {
            for (BehaviorSpec.StageTree t : e.spec().trees()) {
                for (String p : BehaviorTree.validate(t.tree())) problems.add("bio_behavior: " + e.id() + "（" + t.stage() + "）: " + p);
            }
            for (String p : BehaviorTree.validate(e.spec().combinedTree(e.id()))) {
                problems.add("bio_behavior: " + e.id() + "（bt.behavior の展開）: " + p);
            }
        }
        return problems;
    }

    /** 外観のキーが、変種を持つ外観の {@code キー:変種} と重ならないこと。 */
    public static List<String> validateAppearances() {
        List<String> problems = new ArrayList<>();
        List<AppearanceSpec.Entry> all = AppearanceSpec.all();
        for (AppearanceSpec.Entry family : all) {
            if (!family.spec().hasVariants()) continue;
            for (AppearanceSpec.Entry other : all) {
                if (other.key().startsWith(family.key() + ":")) {
                    problems.add("bio_appearance: " + other.id() + " のキー " + other.key() + " が変種の族 " + family.id() + " と重なる");
                }
            }
        }
        if (all.stream().noneMatch(a -> a.key().equals(AppearanceSpec.DEFAULT_KEY))) {
            problems.add("bio_appearance: 既定の外観 " + AppearanceSpec.DEFAULT_KEY + " が未登録");
        }
        return problems;
    }

    // ==========================================
    // 共通
    // ==========================================

    private static <T> List<String> unique(String what, Collection<T> items, Function<T, String> key, Function<T, ResourceLocation> idOf) {
        List<String> problems = new ArrayList<>();
        Map<String, ResourceLocation> seen = new HashMap<>();
        for (T item : items) {
            ResourceLocation id = idOf.apply(item);
            ResourceLocation prev = seen.putIfAbsent(key.apply(item), id);
            if (prev != null) problems.add(what + " " + key.apply(item) + " を " + prev + " と " + id + " が宣言している");
        }
        return problems;
    }
}
