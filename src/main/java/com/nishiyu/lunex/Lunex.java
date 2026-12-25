package com.nishiyu.lunex;

import com.mojang.logging.LogUtils;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry;
import com.nishiyu.lunex.common.Config;
import com.nishiyu.lunex.common.datagen.LunexLanguageProvider;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.network.NetworkHandler;
import com.nishiyu.lunex.network.web.LocalWebServer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;

/**
 * MOD エントリポイント。登録処理は {@link ModRegistries} が担い、ここには置かない。
 */
@Mod(Lunex.MODID)
public class Lunex {
    public static final String MODID = "lunex";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Lunex(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.COMMON, Config.SPEC);

        ModRegistries.register(modEventBus);

        modEventBus.addListener(this::setup);
        // 全 MOD の登録・共通セットアップの後に宣言台帳の参照を検証する（決定 LH）
        modEventBus.addListener((net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent e) ->
                e.enqueueWork(com.nishiyu.lunex.common.registry.DeclarationLedger::validateOnStartup));
        modEventBus.addListener(NetworkHandler::register);
        modEventBus.addListener(LunexLanguageProvider::gatherData);

        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
        com.nishiyu.lunex.bio.entity.bt.PathBudget.register();
        com.nishiyu.lunex.script.ai.AiDefinitions.register();
        com.nishiyu.lunex.script.ai.AiScheduler.register();
        com.nishiyu.lunex.script.ai.AiCommands.register();
        com.nishiyu.lunex.script.computer.ComputerScripts.register();
        com.nishiyu.lunex.script.Radio.register();
        com.nishiyu.lunex.script.mob.MobScripts.register();
        com.nishiyu.lunex.network.WorkspaceAccess.register();
        com.nishiyu.lunex.machine.compress.Compression.register(modEventBus);
    }

    private void setup(final FMLCommonSetupEvent event) {
        event.enqueueWork(MainframeComponentRegistry::registerCoreComponents);
    }

    private void onServerStopping(ServerStoppingEvent event) {
        LocalWebServer.stop();
    }
}
