package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.AppearanceSpec;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.bio.entity.traits.ModTraits;
import com.nishiyu.lunex.bio.entity.traits.TraitRegistry;
import com.nishiyu.lunex.common.block.BioPrinterBlockEntity;
import com.nishiyu.lunex.common.registry.DeclarationLedger;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.gametest.addon.GameTestAddon;
import com.nishiyu.lunex.lua.EditorCatalog;
import com.nishiyu.lunex.lua.LuaBinder;
import com.nishiyu.lunex.lua.VmKind;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.google.gson.JsonElement;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.luaj.vm2.LuaValue;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 宣言台帳（COMPILATION_SPEC §10.5 PX）のワールド上テスト。
 * <ul>
 *   <li>拡張 MOD（{@code lunex_gametest:}）の 7 種類の宣言が、VM・エディタカタログ・BioPrinter UI の一覧・生成・Lunex Script の台帳に現れる（PX-5・PL-3）</li>
 *   <li>旧 NBT（BioPrinter の int 配列・モブの素の特性キー）が同じ選択・同じ特性で読める（決定 LK）</li>
 *   <li>{@code on_hurt} と {@code "hurt"} リスナーの両方が呼ばれる（PX-2）</li>
 *   <li>{@code bt.*}・{@code mob.setTree} の誤りが、ノード名・引数名・キー名を含む LuaError として呼び出し元へ返る（PT・決定 LH）</li>
 * </ul>
 */
@GameTestHolder(Lunex.MODID)
@PrefixGameTestTemplate(false)
public class LedgerAddonGameTests {

    private static final String TEMPLATE = "grid_floor";
    private static final BlockPos CENTER = new BlockPos(3, 2, 3);

    private static CustomBioMobEntity spawn(GameTestHelper helper, List<ResourceLocation> traits, List<ResourceLocation> behaviors) {
        CustomBioMobEntity mob = helper.spawn(ModRegistries.CUSTOM_BIO_MOB.get(), new Vec3(CENTER.getX() + 0.5, CENTER.getY(), CENTER.getZ() + 0.5));
        mob.initializeMob(traits, List.of(), behaviors, 0, com.nishiyu.lunex.bio.entity.BioMobGenerator.calculateStatus(Map.of(), traits));
        return mob;
    }

    private static LuaValue global(CustomBioMobEntity mob, String name) {
        return mob.vm.globals == null ? LuaValue.NIL : mob.vm.globals.get(name);
    }

    // ==========================================
    // 拡張 MOD の宣言（PX-5）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void addonDeclarationsResolve(GameTestHelper helper) {
        List<String> problems = DeclarationLedger.validate();
        helper.assertTrue(problems.isEmpty(), "拡張 MOD を含めて台帳の参照が解決する: " + problems);
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void addonAppearsInEditorCatalogAndReservedNames(GameTestHelper helper) {
        boolean hasPing = EditorCatalog.suggestions(VmKind.ENTITY).stream().anyMatch(d -> "gtaddon".equals(d.module) && "ping".equals(d.name));
        helper.assertTrue(hasPing, "Entity VM の補完に gtaddon.ping");
        boolean machinePing = EditorCatalog.suggestions(VmKind.MACHINE).stream().anyMatch(d -> "gtaddon".equals(d.module) && "ping".equals(d.name));
        helper.assertTrue(machinePing, "マシン VM の補完に gtaddon.ping");
        boolean hasEvent = EditorCatalog.suggestions(VmKind.ENTITY).stream().anyMatch(d -> "event".equals(d.type) && "on_gt_ping".equals(d.name));
        helper.assertTrue(hasEvent, "Entity VM の補完にイベント on_gt_ping");

        Set<String> reserved = LuaBinder.reservedGlobals(VmKind.ENTITY);
        helper.assertTrue(reserved.contains("gtaddon") && reserved.contains("on_gt_ping"), "予約名（メモリ保存から除外）");

        boolean hasSpin = false;
        for (JsonElement e : EditorCatalog.toJson(VmKind.ENTITY).getAsJsonArray("btNodes")) {
            if (e.getAsJsonObject().get("lua").getAsString().equals("bt.action.spin")) hasSpin = true;
        }
        helper.assertTrue(hasSpin, "ツリーエディタのノード一覧に bt.action.spin");
        helper.assertTrue(BtNodeSpec.byName(BtNodeSpec.Kind.ACTION, "spin") != null, "Lua 名で引ける");
        boolean suggested = EditorCatalog.suggestions(VmKind.ENTITY).stream().anyMatch(d -> "bt.action".equals(d.module) && "spin".equals(d.name));
        helper.assertTrue(suggested, "コードエディタの補完に bt.action.spin");
        helper.succeed();
    }

    /** Lunex Script の台帳（PL-3）: 拡張 MOD の宣言と BT の葉が、型の宣言・補完・関数の結び付け・対応表に現れる。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void addonJoinsTheScriptLedger(GameTestHelper helper) {
        ScriptLedger ledger = ScriptLedger.fromRegistries();
        helper.assertTrue(ledger.validate().isEmpty(), "台帳の検証: " + ledger.validate());
        helper.assertTrue(ledger.warnings().isEmpty(), "拡張 MOD の Lua の項目も分類済み: " + ledger.warnings());
        for (HostKind host : List.of(HostKind.MACHINE, HostKind.MOB)) {
            boolean listed = ledger.catalog(ledger.full(host)).stream().anyMatch(c -> c.qualified().equals("gtaddon.ping"));
            helper.assertTrue(listed, host.id() + " の補完に gtaddon.ping");
        }
        helper.assertTrue(!ledger.fullDeclarations(HostKind.AI).globals().containsKey("gtaddon"), "AI には宣言していない");
        // BT の葉 bt.action.spin は宣言なしで mob.spin() になり、AI のプログラムが型検査を通る
        String src = "Node main(Mob mob) {\n    mob.on(\"gt_ping\", v => { });\n    return bt.run(() => mob.spin({ degrees: 30.0 }));\n}\n";
        var analysis = LunexScript.analyze(src, ledger.fullDeclarations(HostKind.AI));
        helper.assertTrue(analysis.diagnostics().isEmpty(), "AI の例の診断: " + analysis.diagnostics());
        Natives natives = ledger.natives(ledger.full(HostKind.AI), null);
        helper.assertTrue(natives.keys().contains("Mob.spin") && natives.keys().contains("Mob.on"), "関数の結び付けに Mob.spin・Mob.on");
        boolean classified = ledger.migration().stream().anyMatch(r -> r.lua().key().equals("entity/fn:bt.action.spin")
                && r.classified() && "ai:Mob.spin".equals(r.target()));
        helper.assertTrue(classified, "対応表で bt.action.spin → ai:Mob.spin");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void addonAppearsInBioPrinterLists(GameTestHelper helper) {
        // 特性タブ（前提ツリー）・AI タブ・モデルタブは、それぞれ台帳の一覧から作られる
        helper.assertTrue(TraitRegistry.all().stream().anyMatch(e -> e.id().equals(GameTestAddon.STURDY.getId())), "特性一覧に sturdy");
        helper.assertTrue(TraitRegistry.isUnlocked(GameTestAddon.STURDY.getId(), Map.of("minecraft:flint", 1)), "素材で解放");
        helper.assertTrue(!TraitRegistry.isUnlocked(GameTestAddon.STURDY.getId(), Map.of()), "素材が無ければ未解放");
        helper.assertTrue(BehaviorSpec.unlocked(Map.of()).contains(GameTestAddon.IDLE_SPIN.getId()), "AI タブに idle_spin（既定で解放）");
        helper.assertTrue(AppearanceSpec.available(false, true).contains("lunex_gametest:robot"), "Lua 制御モブのモデルタブに robot");
        helper.assertTrue(!AppearanceSpec.available(false, false).contains("lunex_gametest:robot"), "通常のモブには出ない");
        helper.assertTrue(AppearanceSpec.isAllowed("lunex_gametest:robot", false, true), "サーバー側の許可判定");

        // BioPrinter の選択は ID 文字列で保存・復元する
        BlockPos pos = CENTER;
        helper.setBlock(pos, ModRegistries.BIO_PRINTER_BLOCK.get());
        BioPrinterBlockEntity be = (BioPrinterBlockEntity) helper.getBlockEntity(pos);
        be.toggleBehavior(GameTestAddon.IDLE_SPIN.getId());
        helper.assertTrue(be.getSelectedBehaviors().equals(List.of(GameTestAddon.IDLE_SPIN.getId())), "選択: " + be.getSelectedBehaviors());
        CompoundTag saved = be.saveCustomOnly(helper.getLevel().registryAccess());
        ListTag ids = saved.getList("SelectedBehaviorIds", Tag.TAG_STRING);
        helper.assertTrue(ids.size() == 1 && ids.getString(0).equals("lunex_gametest:idle_spin"), "ID 文字列で保存: " + ids);
        helper.assertTrue(!saved.contains("SelectedBehaviors"), "旧 int 配列は書かない");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 60)
    public static void addonTraitHookAndBehaviorRun(GameTestHelper helper) {
        CustomBioMobEntity plain = spawn(helper, List.of(), List.of(ModBehaviors.WAIT.getId()));
        CustomBioMobEntity sturdy = spawn(helper, List.of(GameTestAddon.STURDY.getId()), List.of(GameTestAddon.IDLE_SPIN.getId()));
        float plainBefore = plain.getHealth();
        float sturdyBefore = sturdy.getHealth();
        plain.hurt(helper.getLevel().damageSources().generic(), 4.0F);
        sturdy.hurt(helper.getLevel().damageSources().generic(), 4.0F);
        float plainLoss = plainBefore - plain.getHealth();
        float sturdyLoss = sturdyBefore - sturdy.getHealth();
        helper.assertTrue(plainLoss > 0 && Math.abs(sturdyLoss - plainLoss * 0.5F) < 0.01F,
                "拡張特性のフックで被ダメージが半分: " + plainLoss + " / " + sturdyLoss);

        float startYaw = sturdy.getYRot();
        helper.succeedWhen(() -> {
            helper.assertTrue(Math.abs(sturdy.getYRot() - startYaw) > 30.0F, "拡張ビヘイビア → 拡張の葉で回る: " + startYaw + " → " + sturdy.getYRot());
            helper.assertTrue(sturdy.brain.errorCount() == 0, "木のエラーなし");
            helper.assertTrue(sturdy.brain.runningPath().endsWith("idle_spin > spin"), "実行中の枝: " + sturdy.brain.runningPath());
            plain.discard();
            sturdy.discard();
        });
    }

    // ==========================================
    // Entity VM: 拡張モジュール・イベント・on_hurt・呼び出し時の検証
    // ==========================================

    private static final String LUA = String.join("\n",
            "gt_reply = gtaddon.ping('x')",
            "hurt_count = 0",
            "hurt_listener = 0",
            "function on_hurt(amount, source) hurt_count = hurt_count + 1 end",
            "addEventListener('hurt', function(amount) hurt_listener = hurt_listener + 1 end)",
            "function on_gt_ping(v) gt_value = v end",
            "local ok1, e1 = pcall(mob.setTree, bt.action.attack_melee{ key = 'enemy' })",
            "key_err = tostring(e1)",
            "local ok2, e2 = pcall(function() return bt.action.place_block{ key = 'spot', blockID = 'minecraft:stone' } end)",
            "dsl_err = tostring(e2)",
            "local ok3, e3 = pcall(bt.behavior, 'lunex:no_such_behavior')",
            "behavior_err = tostring(e3)",
            "local ok4, e4 = pcall(mob.setTree, bt.cond.entity_near{ type = 'minecraft:no_such_mob' })",
            "id_err = tostring(e4)",
            "local ok5, e5 = pcall(mob.setTree, 'not a tree')",
            "arg_err = tostring(e5)",
            "ok_spin = pcall(mob.setTree, bt.sequence(bt.cond.on_ground(), bt.action.spin{ degrees = 5 }))",
            "spin_path = mob.getRunningPath()",
            "ready = true",
            "");

    // VM は別スレッドで実時間で動く。GameTest サーバーは tick を詰めて進めるため、tick 数には余裕を持たせる
    @GameTest(template = TEMPLATE, timeoutTicks = 1200)
    public static void entityVmSeesAddonAndReportsTreeErrors(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, List.of(), List.of(ModBehaviors.MECHANICAL.getId()));
        mob.energy.setStored(10_000);
        mob.vm.startCode(LUA, "ledger_test.lua");
        boolean[] fired = new boolean[1];
        helper.succeedWhen(() -> {
            helper.assertTrue(global(mob, "ready").toboolean(), "スクリプトが最後まで動く: " + mob.getPersistentData().getString("LastError"));
            helper.assertTrue(global(mob, "gt_reply").tojstring().equals("pong:x"), "拡張モジュール: " + global(mob, "gt_reply"));
            String keyErr = global(mob, "key_err").tojstring();
            helper.assertTrue(keyErr.contains("bt.action.attack_melee") && keyErr.contains("enemy") && !keyErr.contains("vm error"),
                    "誰も書かない黒板のキー: " + keyErr);
            String dslErr = global(mob, "dsl_err").tojstring();
            helper.assertTrue(dslErr.contains("bt.action.place_block") && dslErr.contains("blockID"), "未知の引数: " + dslErr);
            helper.assertTrue(global(mob, "behavior_err").tojstring().contains("no_such_behavior"), "未登録のビヘイビア: " + global(mob, "behavior_err"));
            String idErr = global(mob, "id_err").tojstring();
            helper.assertTrue(idErr.contains("bt.cond.entity_near") && idErr.contains("type"), "未登録の ID: " + idErr);
            helper.assertTrue(global(mob, "arg_err").tojstring().contains("mob.setTree"), "木ではない引数: " + global(mob, "arg_err"));
            helper.assertTrue(global(mob, "ok_spin").toboolean(), "拡張の葉は bt.action から使える");
            helper.assertTrue(mob.brain.hasScriptTree(), "setTree の木が載る");
            if (!fired[0]) {
                fired[0] = true;
                mob.hurt(helper.getLevel().damageSources().generic(), 1.0F);
                // 同じ tick の 2 回目は無敵時間で弾かれる（ダメージが入らない）ので、イベントも出ない
                mob.hurt(helper.getLevel().damageSources().generic(), 1.0F);
                GameTestAddon.PING.get().fire(mob.vm, 7);
            }
            helper.assertTrue(global(mob, "hurt_count").toint() == 1, "on_hurt はダメージが入ったときだけ呼ばれる: " + global(mob, "hurt_count"));
            helper.assertTrue(global(mob, "hurt_listener").toint() == 1, "'hurt' リスナーも呼ばれる: " + global(mob, "hurt_listener"));
            helper.assertTrue(global(mob, "gt_value").toint() == 7, "拡張イベントのハンドラ: " + global(mob, "gt_value"));
            mob.discard();
        });
    }

    // ==========================================
    // 旧 NBT（決定 LK）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void legacyBioPrinterIntArraysLoad(GameTestHelper helper) {
        helper.setBlock(CENTER, ModRegistries.BIO_PRINTER_BLOCK.get());
        BioPrinterBlockEntity be = (BioPrinterBlockEntity) helper.getBlockEntity(CENTER);
        CompoundTag legacy = new CompoundTag();
        legacy.putIntArray("SelectedTraits", new int[]{0, 1});
        legacy.putIntArray("SelectedBehaviors", new int[]{19, 0});
        be.loadCustomOnly(legacy, helper.getLevel().registryAccess());
        helper.assertTrue(be.getSelectedTraits().equals(List.of(ModTraits.BIO_CORE.getId(), ModTraits.VITALITY.getId())),
                "旧添字 0, 1 → bio_core, vitality: " + be.getSelectedTraits());
        helper.assertTrue(be.getSelectedBehaviors().equals(List.of(ModBehaviors.MECHANICAL.getId(), ModBehaviors.FOLLOWER.getId())),
                "旧 ID 19, 0 → mechanical, follower: " + be.getSelectedBehaviors());

        CompoundTag saved = be.saveCustomOnly(helper.getLevel().registryAccess());
        helper.assertTrue(!saved.contains("SelectedTraits") && saved.getList("SelectedTraitIds", Tag.TAG_STRING).getString(0).equals("lunex:bio_core"),
                "新形式で保存: " + saved);
        be.loadCustomOnly(saved, helper.getLevel().registryAccess());
        helper.assertTrue(be.getSelectedBehaviors().size() == 2, "新形式の往復");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void bareTraitAndBehaviorKeysLoadAsLunexIds(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, List.of(), List.of(ModBehaviors.WAIT.getId()));
        CompoundTag tag = mob.saveWithoutId(new CompoundTag());
        ListTag traits = new ListTag();
        traits.add(StringTag.valueOf("vitality"));
        traits.add(StringTag.valueOf("lunex_gametest:sturdy"));
        tag.put("Traits", traits);
        ListTag behaviors = new ListTag();
        behaviors.add(StringTag.valueOf("wander"));
        tag.put("Behaviors", behaviors);
        mob.load(tag);
        helper.assertTrue(mob.traits.equals(Set.of(ModTraits.VITALITY.getId(), GameTestAddon.STURDY.getId())), "素の特性キーは lunex: として読む: " + mob.traits);
        helper.assertTrue(mob.behaviors.equals(List.of(ModBehaviors.WANDER.getId())), "素のビヘイビアキー: " + mob.behaviors);
        ListTag resaved = mob.saveWithoutId(new CompoundTag()).getList("Traits", Tag.TAG_STRING);
        helper.assertTrue(resaved.getString(0).contains(":") && resaved.getString(1).contains(":"), "保存は ID 全体: " + resaved);
        mob.discard();
        helper.succeed();
    }
}
