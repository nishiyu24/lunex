package com.nishiyu.lunex.common.client;

import com.nishiyu.lunex.common.registry.ModRegistries;

import com.nishiyu.lunex.common.Config;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.machine.menu.MainframeUIRegistry;
import com.nishiyu.lunex.machine.menu.MainframePanels.CrafterUIExtension;
import com.nishiyu.lunex.machine.menu.MainframePanels.DatabaseUIExtension;
import com.nishiyu.lunex.machine.menu.MainframePanels.FurnaceUIExtension;
import com.nishiyu.lunex.machine.menu.MainframePanels.MachineUIExtension;
import com.nishiyu.lunex.machine.menu.MainframePanels.ProbeUIExtension;
import com.nishiyu.lunex.machine.menu.MainframePanels.ScreenUIExtension;
import com.nishiyu.lunex.machine.menu.MainframeBottomTabs.NetworkStatusBottomTab;
import com.nishiyu.lunex.machine.menu.MainframeBottomTabs.SystemStorageBottomTab;
import com.nishiyu.lunex.bio.client.CustomBioMobRenderer;
import com.nishiyu.lunex.machine.client.MachineFrameRenderer;
import com.nishiyu.lunex.machine.client.PortableScreenItemRenderer;
import com.nishiyu.lunex.machine.client.PrinterBlockEntityRenderer;
import com.nishiyu.lunex.machine.client.compress.CompressClient;
import com.nishiyu.lunex.machine.menu.MainframeOverviewScreen;
import com.nishiyu.lunex.machine.menu.PortableScreenScreen;
import com.nishiyu.lunex.machine.menu.PrinterScreen;
import com.nishiyu.lunex.machine.menu.ProbeScreen;
import com.nishiyu.lunex.machine.menu.SimpleMachineScreen;
import com.nishiyu.lunex.bio.menu.bioentity.BioEntitySettingsScreen;
import com.nishiyu.lunex.bio.menu.bioprinter.BioPrinterScreen;
import com.nishiyu.lunex.network.web.LocalWebServer;
import com.nishiyu.lunex.network.web.LocalWebSocketServer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import org.jetbrains.annotations.NotNull;

@EventBusSubscriber(modid = Lunex.MODID, value = Dist.CLIENT)
public class ClientModEvents {

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        com.nishiyu.lunex.common.util.SkinLoader.init();
        boolean isWebServerEnabled = Config.ENABLE_WEB_SERVER.get();
        LocalWebSocketServer.start(isWebServerEnabled);
        LocalWebServer.start(isWebServerEnabled);
        // BioMob の GeckoLib アニメーション状態を、エンティティがクライアントのワールドから外れたら解放する（PB-4）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent.class, CustomBioMobRenderer::onEntityLeaveLevel);

        CompressClient.setup();

        event.enqueueWork(() -> {
            MainframeUIRegistry.registerGlobal(
                    SystemStorageBottomTab::new,
                    (master, level) -> master.getCore() != null && !master.getCore().resourceCapacities.isEmpty()
            );

            MainframeUIRegistry.registerBlockTab(ModRegistries.ROUTER_BLOCK.get(), NetworkStatusBottomTab::new);

            MainframeUIRegistry.register(ModRegistries.PROBE_BLOCK.get(), ProbeUIExtension::new);
            MainframeUIRegistry.register(ModRegistries.SCREEN_BLOCK.get(), ScreenUIExtension::new);
            MainframeUIRegistry.register(ModRegistries.DATABASE_BLOCK.get(), DatabaseUIExtension::new);
            MainframeUIRegistry.register(ModRegistries.SIMPLE_MACHINE.get(), MachineUIExtension::new);
            MainframeUIRegistry.register(net.minecraft.world.level.block.Blocks.CRAFTER, CrafterUIExtension::new);
            MainframeUIRegistry.register(net.minecraft.world.level.block.Blocks.FURNACE, FurnaceUIExtension::new);
        });
    }

    @SubscribeEvent
    public static void registerScreens(RegisterMenuScreensEvent event) {
        event.register(ModRegistries.SIMPLE_MACHINE_MENU.get(), SimpleMachineScreen::new);
        event.register(ModRegistries.PROBE_MENU.get(), ProbeScreen::new);
        event.register(ModRegistries.PORTABLE_SCREEN_MENU.get(), PortableScreenScreen::new);
        event.register(ModRegistries.PRINTER_MENU.get(), PrinterScreen::new);
        event.register(ModRegistries.BIO_PRINTER_MENU.get(), BioPrinterScreen::new);
        event.register(ModRegistries.BIO_MOB_SETTINGS_MENU.get(), BioEntitySettingsScreen::new);
        event.register(ModRegistries.MAINFRAME_OVERVIEW_MENU.get(), MainframeOverviewScreen::new);
        CompressClient.registerScreens(event);
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        // SCREEN_BE: UI フレームワーク再統合まではブロックモデルのみ表示（Web描画なし）
        event.registerBlockEntityRenderer(ModRegistries.PRINTER_BE.get(), PrinterBlockEntityRenderer::new);
        CompressClient.registerRenderers(event);

        event.registerBlockEntityRenderer(ModRegistries.PROBE_BE.get(), MachineFrameRenderer::new);
        event.registerBlockEntityRenderer(ModRegistries.DATABASE_BE.get(), MachineFrameRenderer::new);
        event.registerBlockEntityRenderer(ModRegistries.ROUTER_BE.get(), MachineFrameRenderer::new);
        event.registerBlockEntityRenderer(ModRegistries.MACHINE_FRAME_BE.get(), MachineFrameRenderer::new);
        event.registerBlockEntityRenderer(ModRegistries.MAINFRAME_ADAPTER_BE.get(), MachineFrameRenderer::new);
        event.registerBlockEntityRenderer(ModRegistries.SIMPLE_MACHINE_BE.get(), MachineFrameRenderer::new);

        event.registerEntityRenderer(ModRegistries.CUSTOM_BIO_MOB.get(), CustomBioMobRenderer::new);
    }

    @SubscribeEvent
    public static void registerAdditionalModels(net.neoforged.neoforge.client.event.ModelEvent.RegisterAdditional event) {
        // BioMob の "turtle" 外観プリセット（旧タートルボットのモデルを移植）
        event.register(CustomBioMobRenderer.TURTLE_MODEL);
    }

    @SubscribeEvent
    public static void registerClientExtensions(RegisterClientExtensionsEvent event) {
        event.registerItem(new IClientItemExtensions() {
            @Override
            public @NotNull BlockEntityWithoutLevelRenderer getCustomRenderer() {
                return new PortableScreenItemRenderer(
                        Minecraft.getInstance().getBlockEntityRenderDispatcher(),
                        Minecraft.getInstance().getEntityModels()
                );
            }
        }, ModRegistries.PORTABLE_SCREEN.get());
        CompressClient.registerExtensions(event);
    }

    @SubscribeEvent
    public static void registerReloadListeners(net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent event) {
        CompressClient.registerReload(event);
    }
}