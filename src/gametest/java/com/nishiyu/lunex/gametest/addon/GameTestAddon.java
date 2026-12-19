package com.nishiyu.lunex.gametest.addon;

import com.nishiyu.lunex.bio.AppearanceSpec;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.bt.BtConditions;
import com.nishiyu.lunex.bio.entity.bt.BtNode;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.bio.entity.bt.BtNodes;
import com.nishiyu.lunex.bio.entity.bt.Stage;
import com.nishiyu.lunex.bio.entity.traits.TraitSpec;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.gametest.LunexGameTestMod;
import com.nishiyu.lunex.lua.LuaEventSpec;
import com.nishiyu.lunex.lua.LuaModuleSpec;
import com.nishiyu.lunex.lua.LuaSchema.LuaType;
import com.nishiyu.lunex.lua.VmKind;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.Param;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 拡張 MOD（アドオン）経路の証明（COMPILATION_SPEC §10.5 PX-5）。
 * <p>
 * {@code lunex_gametest:} 名前空間で、7 種類の拡張点（Lua モジュール・イベント・特性・ビヘイビア・ビヘイビアツリーの葉・外観・
 * Lunex Script の宣言）をそれぞれ「宣言＋登録 1 行」で追加する（翻訳は拡張 MOD 自身の言語ファイル、描画は {@code GameTestAddonClient} の 1 行）。
 * ビヘイビアツリーの葉は Lunex Script の AI では {@code mob.spin()} になる（ScriptLedger がノードから導く。宣言は要らない）。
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
    private static final DeferredRegister<BtNodeSpec> NODES = DeferredRegister.create(ModRegistries.BT_NODE_KEY, NS);
    private static final DeferredRegister<AppearanceSpec> APPEARANCES = DeferredRegister.create(ModRegistries.BIO_APPEARANCE_KEY, NS);
    private static final DeferredRegister<ScriptModuleSpec> SCRIPT_MODULES = DeferredRegister.create(ModRegistries.SCRIPT_MODULE_KEY, NS);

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

    /** 5. ビヘイビアツリーの葉: 毎 tick 向きを degrees 度回し続ける（Lua では bt.action.spin）。 */
    public static final BtNodeSpec.Ref SPIN = BtNodeSpec.register(NODES, BtNodeSpec.action("spin")
            .param("degrees", Param.DOUBLE, 15.0)
            .describe("向きを回し続ける", "Keeps spinning in place")
            .create((p, children) -> {
                float degrees = (float) p.num("degrees");
                return new BtNode() {
                    @Override
                    protected Status update(Context ctx) {
                        float yaw = ctx.mob().getYRot() + degrees;
                        ctx.mob().setYRot(yaw);
                        ctx.mob().setYBodyRot(yaw);
                        ctx.mob().setYHeadRot(yaw);
                        return Status.RUNNING;
                    }
                };
            }));

    /** 4. ビヘイビア: 既定で解放され、地面にいる間は上の葉で回り続ける木（IDLE 段）。 */
    public static final DeferredHolder<BehaviorSpec, BehaviorSpec> IDLE_SPIN = BEHAVIORS.register("idle_spin",
            () -> BehaviorSpec.builder()
                    .name("Idle Spin", "その場で回転")
                    .describe("Spins in place.", "その場で回り続けます。")
                    .unlockedByDefault()
                    .tree(Stage.IDLE, BtNodes.sequence(BtConditions.ON_GROUND.with(), SPIN.with()))
                    .build());

    /** 6. 外観: Lua 制御モブが選べる機械系の外観（描画は GameTestAddonClient で既存のタートルを流用）。 */
    public static final DeferredHolder<AppearanceSpec, AppearanceSpec> ROBOT = APPEARANCES.register("robot",
            () -> AppearanceSpec.of(AppearanceSpec.Access.MECHANICAL));

    /** 7. Lunex Script の宣言: 1 の gtaddon と 2 のイベントの型と移行（同等）。関数の実装もモジュールが持つ（implement。PL-6）。 */
    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> SCRIPT = SCRIPT_MODULES.register("gtaddon",
            () -> ScriptModuleSpec.builder(HostKind.MACHINE, HostKind.MOB)
                    .describe("GameTest の拡張 MOD", "GameTest addon")
                    .namespace("gtaddon")
                    .function("ping", "string (string text)").same("machine/fn:gtaddon.ping", "entity/fn:gtaddon.ping")
                    .implement(c -> "pong:" + c.stringArg(0))
                    .build());

    /** 7'. モブのイベントは Mob 型があるホスト（個別プログラム・AI）だけに宣言する。 */
    public static final DeferredHolder<ScriptModuleSpec, ScriptModuleSpec> SCRIPT_EVENTS = SCRIPT_MODULES.register("gtaddon_events",
            () -> ScriptModuleSpec.builder(HostKind.MOB, HostKind.AI)
                    .describe("GameTest の拡張 MOD のイベント", "GameTest addon events")
                    .event("Mob", "gt_ping", "double value").same("entity/event:gt_ping")
                    .build());

    public static void register(IEventBus modBus) {
        MODULES.register(modBus);
        EVENTS.register(modBus);
        TRAITS.register(modBus);
        BEHAVIORS.register(modBus);
        NODES.register(modBus);
        APPEARANCES.register(modBus);
        SCRIPT_MODULES.register(modBus);
    }
}
