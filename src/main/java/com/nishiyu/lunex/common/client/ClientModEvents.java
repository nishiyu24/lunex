package com.nishiyu.lunex.common.client;

import com.nishiyu.lunex.common.registry.ModBlockEntities;
import com.nishiyu.lunex.common.registry.ModBlocks;
import com.nishiyu.lunex.common.registry.ModEntities;
import com.nishiyu.lunex.common.registry.ModItems;
import com.nishiyu.lunex.common.registry.ModMenus;

import com.nishiyu.lunex.common.Config;
import com.nishiyu.lunex.common.Lunex;
import com.nishiyu.lunex.api.client.MainframeBottomTabRegistry;
import com.nishiyu.lunex.api.client.MainframeUIRegistry;
import com.nishiyu.lunex.api.client.ui.panel.CrafterUIExtension;
import com.nishiyu.lunex.api.client.ui.panel.DatabaseUIExtension;
import com.nishiyu.lunex.api.client.ui.panel.FurnaceUIExtension;
import com.nishiyu.lunex.api.client.ui.panel.MachineUIExtension;
import com.nishiyu.lunex.api.client.ui.panel.ProbeUIExtension;
import com.nishiyu.lunex.api.client.ui.panel.ScreenUIExtension;
import com.nishiyu.lunex.api.client.ui.tabs.NetworkStatusBottomTab;
import com.nishiyu.lunex.api.client.ui.tabs.SystemStorageBottomTab;
import com.nishiyu.lunex.bio.client.CustomBioMobRenderer;
import com.nishiyu.lunex.machine.client.MachineFrameRenderer;
import com.nishiyu.lunex.machine.client.PortableScreenItemRenderer;
import com.nishiyu.lunex.machine.client.PrinterBlockEntityRenderer;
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

        event.enqueueWork(() -> {
            MainframeBottomTabRegistry.registerGlobal(
                    SystemStorageBottomTab::new,
                    (master, level) -> master.getCore() != null && !master.getCore().resourceCapacities.isEmpty()
            );

            MainframeBottomTabRegistry.registerBlockTab(ModBlocks.ROUTER_BLOCK.get(), NetworkStatusBottomTab::new);

            MainframeUIRegistry.register(ModBlocks.PROBE_BLOCK.get(), ProbeUIExtension::new);
            MainframeUIRegistry.register(ModBlocks.SCREEN_BLOCK.get(), ScreenUIExtension::new);
            MainframeUIRegistry.register(ModBlocks.DATABASE_BLOCK.get(), DatabaseUIExtension::new);
            MainframeUIRegistry.register(ModBlocks.SIMPLE_MACHINE.get(), MachineUIExtension::new);
            MainframeUIRegistry.register(net.minecraft.world.level.block.Blocks.CRAFTER, CrafterUIExtension::new);
            MainframeUIRegistry.register(net.minecraft.world.level.block.Blocks.FURNACE, FurnaceUIExtension::new);
        });
    }

    @SubscribeEvent
    public static void registerScreens(RegisterMenuScreensEvent event) {
        event.register(ModMenus.SIMPLE_MACHINE_MENU.get(), SimpleMachineScreen::new);
        event.register(ModMenus.PROBE_MENU.get(), ProbeScreen::new);
        event.register(ModMenus.PORTABLE_SCREEN_MENU.get(), PortableScreenScreen::new);
        event.register(ModMenus.PRINTER_MENU.get(), PrinterScreen::new);
        event.register(ModMenus.BIO_PRINTER_MENU.get(), BioPrinterScreen::new);
        event.register(ModMenus.BIO_MOB_SETTINGS_MENU.get(), BioEntitySettingsScreen::new);
        event.register(ModMenus.MAINFRAME_OVERVIEW_MENU.get(), MainframeOverviewScreen::new);
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        // SCREEN_BE: UI フレームワーク再統合まではブロックモデルのみ表示（Web描画なし）
        event.registerBlockEntityRenderer(ModBlockEntities.PRINTER_BE.get(), PrinterBlockEntityRenderer::new);

        event.registerBlockEntityRenderer(ModBlockEntities.PROBE_BE.get(), MachineFrameRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.DATABASE_BE.get(), MachineFrameRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.ROUTER_BE.get(), MachineFrameRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.MACHINE_FRAME_BE.get(), MachineFrameRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.MAINFRAME_ADAPTER_BE.get(), MachineFrameRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.SIMPLE_MACHINE_BE.get(), MachineFrameRenderer::new);

        event.registerEntityRenderer(ModEntities.CUSTOM_BIO_MOB.get(), CustomBioMobRenderer::new);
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
        }, ModItems.PORTABLE_SCREEN.get());
    }
}