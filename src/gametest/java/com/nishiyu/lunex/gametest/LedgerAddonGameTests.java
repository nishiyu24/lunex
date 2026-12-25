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

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 宣言台帳（COMPILATION_SPEC §10.5 PX）のワールド上テスト。
 * <ul>
 *   <li>拡張 MOD（{@code lunex_gametest:}）の 5 種類の宣言が、BioPrinter UI の一覧・生成・Lunex Script の台帳（補完・型の宣言・関数の結び付け）に現れる（PX-5・PL-3）</li>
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

    // ==========================================
    // 拡張 MOD の宣言（PX-5）
    // ==========================================

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void addonDeclarationsResolve(GameTestHelper helper) {
        List<String> problems = DeclarationLedger.validate();
        helper.assertTrue(problems.isEmpty(), "拡張 MOD を含めて台帳の参照が解決する: " + problems);
        helper.succeed();
    }

    /** Lunex Script の台帳（PL-3）: 拡張 MOD の宣言と BT の葉が、型の宣言・補完・関数の結び付けに現れる。 */
    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void addonJoinsTheScriptLedger(GameTestHelper helper) {
        ScriptLedger ledger = ScriptLedger.fromRegistries();
        helper.assertTrue(ledger.validate().isEmpty(), "台帳の検証: " + ledger.validate());
        helper.assertTrue(ledger.warnings().isEmpty(), "拡張 MOD のノードもすべて Lunex Script に出る: " + ledger.warnings());
        for (HostKind host : List.of(HostKind.COMPUTER, HostKind.MOB)) {
            boolean listed = ledger.catalog(ledger.full(host)).stream().anyMatch(c -> c.qualified().equals("GtAddon.Ping"));
            helper.assertTrue(listed, host.id() + " の補完に GtAddon.Ping");
        }
        helper.assertTrue(!ledger.fullDeclarations(HostKind.AI).globals().containsKey("GtAddon"), "AI には宣言していない");
        // BT の葉 bt.action.spin は宣言なしで mob.Spin() になり、AI のプログラムが型検査を通る
        String src = "public class Program : AiScript {\npublic override Node Main(Mob mob) {\n    mob.GtPing += v => { };\n    return Bt.Run(() => mob.Spin(degrees: 30.0));\n}\n}\n";
        var analysis = LunexScript.analyze(src, ledger.fullDeclarations(HostKind.AI));
        helper.assertTrue(analysis.diagnostics().isEmpty(), "AI の例の診断: " + analysis.diagnostics());
        Natives natives = ledger.natives(ledger.full(HostKind.AI), null);
        helper.assertTrue(natives.keys().contains("Mob.Spin") && natives.keys().contains("Mob.on"), "関数の結び付けに Mob.Spin・イベントの登録 Mob.on");
        boolean event = ledger.catalog(ledger.full(HostKind.MOB)).stream().anyMatch(c -> c.qualified().equals("Mob.GtPing"));
        helper.assertTrue(event, "個別プログラムの補完にイベント Mob.GtPing");
        boolean spin = ledger.catalog(ledger.full(HostKind.AI)).stream().anyMatch(c -> c.qualified().equals("Mob.Spin") && c.source().equals("lunex_gametest:action/spin"));
        helper.assertTrue(spin, "AI の補完に Mob.Spin（ノード lunex_gametest:action/spin から導く）");
        // ブロックのラベル（PK-0）は、宣言・BT の葉・イベントのどれにも付けられる
        for (var labeled : Map.of("GtAddon.Ping", HostKind.MOB, "Mob.GtPing", HostKind.AI, "Mob.Spin", HostKind.AI).entrySet()) {
            boolean ok = ledger.catalog(ledger.full(labeled.getValue())).stream()
                    .anyMatch(c -> c.qualified().equals(labeled.getKey()) && c.block() != null && c.block().ja().slots().size() == 1);
            helper.assertTrue(ok, "ブロックのラベル " + labeled.getKey());
        }
        helper.assertTrue(BtNodeSpec.byName(BtNodeSpec.Kind.ACTION, "spin") != null, "ノードの名前で引ける");
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 20)
    public static void addonAppearsInBioPrinterLists(GameTestHelper helper) {
        // 特性タブ（前提ツリー）・AI タブ・モデルタブは、それぞれ台帳の一覧から作られる
        helper.assertTrue(TraitRegistry.all().stream().anyMatch(e -> e.id().equals(GameTestAddon.STURDY.getId())), "特性一覧に sturdy");
        helper.assertTrue(TraitRegistry.isUnlocked(GameTestAddon.STURDY.getId(), Map.of("minecraft:flint", 1)), "素材で解放");
        helper.assertTrue(!TraitRegistry.isUnlocked(GameTestAddon.STURDY.getId(), Map.of()), "素材が無ければ未解放");
        helper.assertTrue(BehaviorSpec.unlocked(Map.of()).contains(GameTestAddon.IDLE_SPIN.getId()), "AI タブに idle_spin（既定で解放）");
        helper.assertTrue(AppearanceSpec.available(false, true).contains("lunex_gametest:robot"), "mechanical のモブのモデルタブに robot");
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

    // 個別プログラムから拡張モジュール・拡張イベントを使う試験は MobScriptGameTests（PL-6b）
}
