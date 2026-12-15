package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.bio.menu.bioentity.BioEntitySettingsMenu;
import com.nishiyu.lunex.bio.menu.bioprinter.BioPrinterMenu;
import com.nishiyu.lunex.common.Lunex;
import com.nishiyu.lunex.machine.menu.MainframeOverviewMenu;
import com.nishiyu.lunex.machine.menu.PortableScreenMenu;
import com.nishiyu.lunex.machine.menu.PrinterMenu;
import com.nishiyu.lunex.machine.menu.ProbeMenu;
import com.nishiyu.lunex.machine.menu.SimpleMachineMenu;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** MenuType の登録。 {@link LunexRegistries} から MOD バスへ登録される。 */
public final class ModMenus {

    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(BuiltInRegistries.MENU, Lunex.MODID);

    public static final DeferredHolder<MenuType<?>, MenuType<SimpleMachineMenu>> SIMPLE_MACHINE_MENU = MENUS.register("simple_machine", () -> IMenuTypeExtension.create((windowId, inv, data) -> new SimpleMachineMenu(windowId, inv, data.readBlockPos())));

    public static final DeferredHolder<MenuType<?>, MenuType<ProbeMenu>> PROBE_MENU = MENUS.register("probe_menu", () -> IMenuTypeExtension.create((windowId, inv, data) -> new ProbeMenu(windowId, inv, data.readBlockPos())));

    public static final DeferredHolder<MenuType<?>, MenuType<PortableScreenMenu>> PORTABLE_SCREEN_MENU = MENUS.register("portable_screen", () -> IMenuTypeExtension.create((windowId, inv, data) -> new PortableScreenMenu(windowId, inv, data.readUtf())));

    public static final DeferredHolder<MenuType<?>, MenuType<PrinterMenu>> PRINTER_MENU = MENUS.register("printer", () -> IMenuTypeExtension.create((windowId, inv, data) -> new PrinterMenu(windowId, inv, data.readBlockPos())));

    public static final DeferredHolder<MenuType<?>, MenuType<BioPrinterMenu>> BIO_PRINTER_MENU = MENUS.register("bio_printer", () -> IMenuTypeExtension.create(BioPrinterMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<BioEntitySettingsMenu>> BIO_MOB_SETTINGS_MENU = MENUS.register("bio_mob_settings", () -> IMenuTypeExtension.create(BioEntitySettingsMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<MainframeOverviewMenu>> MAINFRAME_OVERVIEW_MENU = MENUS.register("mainframe_overview", () -> IMenuTypeExtension.create((windowId, inv, data) -> new MainframeOverviewMenu(windowId, inv, data.readBlockPos())));

    private ModMenus() {
    }

    static void register(IEventBus modEventBus) {
        MENUS.register(modEventBus);
    }
}
