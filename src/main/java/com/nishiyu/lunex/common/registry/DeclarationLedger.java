package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.AppearanceSpec;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition;
import com.nishiyu.lunex.bio.entity.goals.GoalPresetSpec;
import com.nishiyu.lunex.bio.entity.traits.TraitRegistry;
import com.nishiyu.lunex.bio.entity.traits.TraitSpec;
import com.nishiyu.lunex.lua.LuaBinder;
import com.nishiyu.lunex.lua.LuaEventSpec;
import com.nishiyu.lunex.lua.LuaModuleSpec;
import com.nishiyu.lunex.lua.VmKind;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.FMLEnvironment;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 宣言台帳（7 つのカスタムレジストリ）の起動時検証（COMPILATION_SPEC §10.5 PX・決定 LH）。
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
        problems.addAll(validateLuaModules());
        problems.addAll(validateLuaEvents());
        problems.addAll(validateTraits());
        problems.addAll(validateGoalComponents());
        problems.addAll(validateGoalPresets());
        problems.addAll(validateBehaviors());
        problems.addAll(validateAppearances());
        return problems;
    }

    // ==========================================
    // Lua モジュール・イベント
    // ==========================================

    /** VM 種別ごとのグローバル名の一意性・必要機能の提供元・前処理スクリプトの存在。 */
    public static List<String> validateLuaModules() {
        List<String> problems = new ArrayList<>();
        Set<String> features = new HashSet<>();
        MainframeComponentRegistry.getAll().values().forEach(d -> features.addAll(d.getFeatures()));
        for (VmKind kind : VmKind.values()) {
            Map<String, ResourceLocation> owners = new HashMap<>();
            for (LuaModuleSpec spec : LuaBinder.modulesFor(kind)) {
                ResourceLocation id = ModRegistries.LUA_MODULE_REGISTRY.getKey(spec);
                for (String global : definedGlobals(spec)) {
                    ResourceLocation prev = owners.putIfAbsent(global, id);
                    if (prev != null) problems.add("lua_module: " + kind.id() + " VM のグローバル " + global + " を " + prev + " と " + id + " が定義している");
                }
            }
        }
        for (LuaModuleSpec spec : ModRegistries.LUA_MODULE_REGISTRY) {
            ResourceLocation id = ModRegistries.LUA_MODULE_REGISTRY.getKey(spec);
            if (!spec.requiredFeature().isEmpty() && !features.contains(spec.requiredFeature())) {
                problems.add("lua_module: " + id + " の必要機能 " + spec.requiredFeature() + " を提供するメインフレーム部品がない");
            }
            if (spec.prelude() != null && LuaBinder.preludeSource(spec.prelude().resourcePath()) == null) {
                problems.add("lua_module: " + id + " の前処理スクリプト " + spec.prelude().resourcePath() + " が見つからない");
            }
        }
        return problems;
    }

    /** 結び付けと前処理スクリプトが実際に定義するグローバル名（予約するだけの名前は除く）。 */
    private static Set<String> definedGlobals(LuaModuleSpec spec) {
        Set<String> out = new TreeSet<>();
        for (LuaModuleSpec.Binding b : spec.bindings()) {
            if (!b.global().isEmpty()) out.add(b.global().split("\\.")[0]);
        }
        if (spec.prelude() != null) out.addAll(spec.prelude().definesGlobals());
        return out;
    }

    /** VM 種別ごとのハンドラ名・リスナー名の一意性。 */
    public static List<String> validateLuaEvents() {
        List<String> problems = new ArrayList<>();
        for (VmKind kind : VmKind.values()) {
            problems.addAll(unique("lua_event(" + kind.id() + ") のハンドラ名", LuaBinder.eventsFor(kind), LuaEventSpec::handlerName,
                    e -> ModRegistries.LUA_EVENT_REGISTRY.getKey(e)));
            problems.addAll(unique("lua_event(" + kind.id() + ") のリスナー名", LuaBinder.eventsFor(kind), LuaEventSpec::listenerName,
                    e -> ModRegistries.LUA_EVENT_REGISTRY.getKey(e)));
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

    /** 部品名の種別ごとの一意性・必要特性の解決。 */
    public static List<String> validateGoalComponents() {
        List<String> problems = new ArrayList<>();
        Map<String, ResourceLocation> seen = new HashMap<>();
        for (GoalComponentSpec<?> spec : ModRegistries.GOAL_COMPONENT_REGISTRY) {
            ResourceLocation id = GoalComponentSpec.idOf(spec);
            ResourceLocation prev = seen.putIfAbsent(spec.kind() + ":" + spec.name(), id);
            if (prev != null) problems.add("goal_component: " + spec.kind().luaGlobal() + "." + spec.name() + " を " + prev + " と " + id + " が宣言している");
            for (ResourceLocation t : spec.requiredTraits()) {
                if (!TraitRegistry.exists(t)) problems.add("goal_component: " + id + " の必要特性 " + t + " が未登録");
            }
        }
        return problems;
    }

    /** プリセット名の一意性・プリセット → 部品の解決（既定のオプションで組み立てて検証する）。 */
    public static List<String> validateGoalPresets() {
        List<String> problems = new ArrayList<>(unique("goal_preset の名前", ModRegistries.GOAL_PRESET_REGISTRY.stream().toList(),
                GoalPresetSpec::name, GoalPresetSpec::idOf));
        for (GoalPresetSpec spec : ModRegistries.GOAL_PRESET_REGISTRY) {
            if (spec.isJavaGoal()) continue;
            try {
                GoalDefinition def = spec.definition(1.0, Map.of());
                for (String p : Objects.requireNonNull(def).validate()) problems.add("goal_preset: " + GoalPresetSpec.idOf(spec) + ": " + p);
            } catch (RuntimeException ex) {
                problems.add("goal_preset: " + GoalPresetSpec.idOf(spec) + " を組み立てられない: " + ex.getMessage());
            }
        }
        return problems;
    }

    /** ビヘイビア → プリセットの解決（AI 構成を記録用の受け取り先へ流して、参照とオプションを検証する）。 */
    public static List<String> validateBehaviors() {
        List<String> problems = new ArrayList<>();
        for (BehaviorSpec.Entry e : BehaviorSpec.all()) {
            RecordingSink sink = new RecordingSink();
            try {
                e.spec().aiSetup().apply(sink, 10);
            } catch (RuntimeException ex) {
                problems.add("bio_behavior: " + e.id() + " の AI 構成を評価できない: " + ex.getMessage());
                continue;
            }
            for (RecordingSink.PresetUse use : sink.presets) {
                GoalPresetSpec preset;
                try {
                    preset = use.preset().get();
                } catch (RuntimeException ex) {
                    problems.add("bio_behavior: " + e.id() + " が未登録の Goal プリセットを参照している: " + ex.getMessage());
                    continue;
                }
                if (GoalPresetSpec.idOf(preset) == null) {
                    problems.add("bio_behavior: " + e.id() + " が未登録の Goal プリセット " + preset.name() + " を参照している");
                    continue;
                }
                Map<String, Object> options = new HashMap<>();
                use.options().forEach((k, v) -> options.put(k, v instanceof Number n ? n.doubleValue() : v));
                for (String p : preset.validateOptions(options)) problems.add("bio_behavior: " + e.id() + ": " + p);
                if (!preset.isJavaGoal()) {
                    for (String p : Objects.requireNonNull(preset.definition(use.speed(), options)).validate()) {
                        problems.add("bio_behavior: " + e.id() + " → " + preset.name() + ": " + p);
                    }
                }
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

    /** ビヘイビアの AI 構成が参照する Goal を記録する（モブを作らない）。 */
    public static final class RecordingSink implements BehaviorSpec.AiSink {
        public record PresetUse(int priority, Supplier<GoalPresetSpec> preset, double speed, Map<String, ?> options) {
        }

        public final List<PresetUse> presets = new ArrayList<>();
        public int goals;
        public int targets;

        @Override
        public void goal(int priority, Function<CustomBioMobEntity, Goal> factory) {
            goals++;
        }

        @Override
        public void target(int priority, Function<CustomBioMobEntity, Goal> factory) {
            targets++;
        }

        @Override
        public void preset(int priority, Supplier<GoalPresetSpec> preset, double speed, Map<String, ?> options) {
            presets.add(new PresetUse(priority, preset, speed, options));
        }
    }
}
