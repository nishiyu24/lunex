package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.AppearanceSpec;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec;
import com.nishiyu.lunex.bio.entity.traits.ModTraits;
import com.nishiyu.lunex.bio.entity.traits.TraitRegistry;
import com.nishiyu.lunex.common.block.BioPrinterBlockEntity;
import com.nishiyu.lunex.common.registry.DeclarationLedger;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.gametest.addon.GameTestAddon;
import com.nishiyu.lunex.lua.EditorCatalog;
import com.nishiyu.lunex.lua.LuaBinder;
import com.nishiyu.lunex.lua.VmKind;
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
 *   <li>拡張 MOD（{@code lunex_gametest:}）の 6 種類の宣言が、VM・エディタカタログ・BioPrinter UI の一覧・生成に現れる（PX-5）</li>
 *   <li>旧 NBT（BioPrinter の int 配列・モブの素の特性キー）が同じ選択・同じ特性で読める（決定 LK）</li>
 *   <li>{@code on_hurt} と {@code "hurt"} リスナーの両方が呼ばれる（PX-2）</li>
 *   <li>Goal の DSL・{@code mob.buildGoal}・{@code mob.addGoal} の誤りが LuaError として呼び出し元へ返る（PX-4）</li>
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
        for (JsonElement e : EditorCatalog.toJson(VmKind.ENTITY).getAsJsonArray("actions")) {
            if (e.getAsJsonObject().get("name").getAsString().equals("GameTest.Spin")) hasSpin = true;
        }
        helper.assertTrue(hasSpin, "ノードエディタのアクション一覧に GameTest.Spin");
        helper.assertTrue(GoalComponentSpec.byName(GoalComponentSpec.Kind.ACTION, "GameTest.Spin") != null, "部品名で引ける");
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
            helper.assertTrue(Math.abs(sturdy.getYRot() - startYaw) > 30.0F, "拡張ビヘイビア → 拡張プリセット → 拡張部品で回る: " + startYaw + " → " + sturdy.getYRot());
            helper.assertTrue(sturdy.aiErrorCount == 0, "AI 部品エラーなし");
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
            "local ok1, e1 = pcall(mob.buildGoal, { tick = { { type = 'Nope.Missing' } } })",
            "build_err = tostring(e1)",
            "local ok2, e2 = pcall(function() return GoalAction.TargetBlock.Place({ blockID = 'minecraft:stone' }) end)",
            "dsl_err = tostring(e2)",
            "local ok3, e3 = pcall(mob.addGoal, 'NoSuchGoal', {})",
            "add_err = tostring(e3)",
            "local ok4, e4 = pcall(mob.addGoal, 'FollowPlayer', { startDistance = 3 })",
            "opt_err = tostring(e4)",
            "ok_spin = pcall(mob.buildGoal, { canUse = { GoalCondition.Self.OnGround() }, tick = { GoalAction.GameTest.Spin({ degrees = 5 }) } })",
            "ready = true",
            "");

    // VM は別スレッドで実時間で動く。GameTest サーバーは tick を詰めて進めるため、tick 数には余裕を持たせる
    @GameTest(template = TEMPLATE, timeoutTicks = 1200)
    public static void entityVmSeesAddonAndReportsGoalErrors(GameTestHelper helper) {
        CustomBioMobEntity mob = spawn(helper, List.of(), List.of(ModBehaviors.MECHANICAL.getId()));
        mob.energy.setStored(10_000);
        mob.vm.startCode(LUA, "ledger_test.lua");
        boolean[] fired = new boolean[1];
        helper.succeedWhen(() -> {
            helper.assertTrue(global(mob, "ready").toboolean(), "スクリプトが最後まで動く: " + mob.getPersistentData().getString("LastError"));
            helper.assertTrue(global(mob, "gt_reply").tojstring().equals("pong:x"), "拡張モジュール: " + global(mob, "gt_reply"));
            String buildErr = global(mob, "build_err").tojstring();
            helper.assertTrue(buildErr.contains("Nope.Missing") && !buildErr.contains("vm error"), "buildGoal の誤り: " + buildErr);
            String dslErr = global(mob, "dsl_err").tojstring();
            helper.assertTrue(dslErr.contains("GoalAction.TargetBlock.Place") && dslErr.contains("blockID"), "DSL の誤り: " + dslErr);
            helper.assertTrue(global(mob, "add_err").tojstring().contains("NoSuchGoal"), "addGoal の未登録名: " + global(mob, "add_err"));
            helper.assertTrue(global(mob, "opt_err").tojstring().contains("startDistance"), "addGoal の未知のオプション: " + global(mob, "opt_err"));
            helper.assertTrue(global(mob, "ok_spin").toboolean(), "拡張部品は DSL から使える");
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
