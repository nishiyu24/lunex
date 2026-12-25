package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.gametest.addon.GameTestAddon;
import com.nishiyu.lunex.gametest.addon.GameTestAddonClient;
import com.nishiyu.lunex.gametest.compress.CmPrototype;
import com.nishiyu.lunex.gametest.compress.client.CmClient;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;

/**
 * GameTest 専用の開発用 MOD。テストは {@link BioMobGridGameTests} などの {@code @GameTestHolder} クラスに置く。
 * 拡張 MOD（アドオン）経路の証明として、{@code lunex_gametest:} 名前空間の宣言（{@link GameTestAddon}）も登録する。
 */
@Mod(LunexGameTestMod.MODID)
public class LunexGameTestMod {
    public static final String MODID = "lunex_gametest";

    public LunexGameTestMod(IEventBus modBus) {
        GameTestReport.install();
        GameTestChunks.install();
        GameTestAddon.register(modBus);
        CmPrototype.register(modBus);
        if (FMLEnvironment.dist.isClient()) {
            GameTestAddonClient.register();
            CmClient.register(modBus);
        }
    }
}
