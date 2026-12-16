package com.nishiyu.lunex.gametest.addon;

import com.nishiyu.lunex.bio.AppearanceSpec;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Action;
import com.nishiyu.lunex.bio.entity.goals.GoalConditions;
import com.nishiyu.lunex.bio.entity.goals.GoalDefinition;
import com.nishiyu.lunex.bio.entity.goals.GoalPresetSpec;
import com.nishiyu.lunex.bio.entity.traits.TraitSpec;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.gametest.LunexGameTestMod;
import com.nishiyu.lunex.lua.LuaEventSpec;
import com.nishiyu.lunex.lua.LuaModuleSpec;
import com.nishiyu.lunex.lua.LuaSchema.LuaType;
import com.nishiyu.lunex.lua.VmKind;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Map;

/**
 * 拡張 MOD（アドオン）経路の証明（COMPILATION_SPEC §10.5 PX-5）。
 * <p>
 * {@code lunex_gametest:} 名前空間で、6 種類の拡張点（Lua モジュール・イベント・特性・ビヘイビア・Goal 部品・外観）を
 * それぞれ「宣言＋登録 1 行」で追加する（翻訳は拡張 MOD 自身の言語ファイル、描画は {@code GameTestAddonClient} の 1 行）。
 * Lunex 本体のコードには手を入れない。検証は {@code LedgerAddonGameTests}。
 */
public final class GameTestAddon {

    private GameTestAddon() {
    }

    private static final String NS = LunexGameTestMod.MODID;

    private static final DeferredRegister<LuaModuleSpec> MODULES = DeferredRegister.create(ModRegistries.LUA_MODULE_KEY, NS);
    private static final DeferredRegister<LuaEventSpec> EVENTS = DeferredRegister.create(ModRegistries.LUA_EVENT_KEY, NS);
    private static final DeferredRegister<TraitSpec> TRAITS = DeferredRegister.create(ModRegistries.BIO_TRAIT_KEY, NS);
    private static final DeferredRegister<BehaviorSpec> BEHAVIORS = DeferredRegister.create(ModRegistries.BIO_BEHAVIOR_KEY, NS);
    private static final DeferredRegister<GoalComponentSpec<?>> COMPONENTS = DeferredRegister.create(ModRegistries.GOAL_COMPONENT_KEY, NS);
    private static final DeferredRegister<GoalPresetSpec> PRESETS = DeferredRegister.create(ModRegistries.GOAL_PRESET_KEY, NS);
    private static final DeferredRegister<AppearanceSpec> APPEARANCES = DeferredRegister.create(ModRegistries.BIO_APPEARANCE_KEY, NS);

    /** 1. Lua モジュール: マシン・Entity の両 VM に {@code gtaddon} を注入する。 */
    public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> MODULE = MODULES.register("gtaddon",
            () -> LuaModuleSpec.builder(VmKind.MACHINE, VmKind.ENTITY).api("gtaddon", GameTestAddonAPI.class, ctx -> new GameTestAddonAPI()).build());

    /** 2. Lua イベント: リスナー名 {@code gt_ping}、ハンドラ {@code on_gt_ping}（Entity VM）。 */
    public static final DeferredHolder<LuaEventSpec, LuaEventSpec> PING = EVENTS.register("ping",
            () -> LuaEventSpec.builder("gt_ping", VmKind.ENTITY).handler("on_gt_ping").arg("value", LuaType.NUM)
                    .describe("GameTest の通知", "GameTest ping").build());

    /** 3. 特性: 被ダメージを半分にする（フック付き）。 */
    public static final DeferredHolder<TraitSpec, TraitSpec> STURDY = TRAITS.register("sturdy",
            () -> TraitSpec.builder(TraitSpec.Category.UTILITY)
                    .name("Sturdy", "頑丈")
                    .describe("Halves incoming damage.", "受けるダメージが半分になる。")
                    .material(Items.FLINT, 1)
                    .onIncomingDamage((mob, damage) -> damage.multiply(0.5F))
                    .build());

    /** 5. Goal 部品: 毎 tick 向きを 15 度回す。 */
    public static final GoalComponentSpec.Ref<Action> SPIN = GoalComponentSpec.register(COMPONENTS, GoalComponentSpec.action("GameTest.Spin")
            .param("degrees", LuaType.NUM, 15.0)
            .describe("向きを回す", "Spins in place")
            .compile(p -> {
                float degrees = (float) p.num("degrees");
                return ctx -> {
                    float yaw = ctx.mob().getYRot() + degrees;
                    ctx.mob().setYRot(yaw);
                    ctx.mob().setYBodyRot(yaw);
                    ctx.mob().setYHeadRot(yaw);
                };
            }));

    /** 5'. Goal プリセット: 地面にいる間は回り続ける。 */
    public static final DeferredHolder<GoalPresetSpec, GoalPresetSpec> SPIN_PRESET = PRESETS.register("spin",
            () -> GoalPresetSpec.builder("GameTestSpin")
                    .describe("その場で回る", "Spins in place")
                    .define((speed, o) -> GoalDefinition.builder()
                            .canUse(GoalConditions.SELF_ON_GROUND.with())
                            .tick(SPIN.with())
                            .build())
                    .build());

    /** 4. ビヘイビア: 既定で解放され、上の Goal プリセットを使う。 */
    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> IDLE_SPIN = BEHAVIORS.register("idle_spin",
            () -> BehaviorSpec.builder()
                    .name("Idle Spin", "その場で回転")
                    .describe("Spins in place.", "その場で回り続けます。")
                    .unlockedByDefault()
                    .ai((ai, prio) -> ai.preset(prio, SPIN_PRESET, 1.0, Map.of()))
                    .build());

    /** 6. 外観: Lua 制御モブが選べる機械系の外観（描画は GameTestAddonClient で既存のタートルを流用）。 */
    public static final DeferredHolder<AppearanceSpec, AppearanceSpec> ROBOT = APPEARANCES.register("robot",
            () -> AppearanceSpec.of(AppearanceSpec.Access.MECHANICAL));

    public static void register(IEventBus modBus) {
        MODULES.register(modBus);
        EVENTS.register(modBus);
        TRAITS.register(modBus);
        BEHAVIORS.register(modBus);
        COMPONENTS.register(modBus);
        PRESETS.register(modBus);
        APPEARANCES.register(modBus);
    }
}
