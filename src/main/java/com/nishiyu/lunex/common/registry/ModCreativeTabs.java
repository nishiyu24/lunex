package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.common.Lunex;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** クリエイティブタブの登録。 {@link LunexRegistries} から MOD バスへ登録される。 */
public final class ModCreativeTabs {

    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS = DeferredRegister.create(BuiltInRegistries.CREATIVE_MODE_TAB, Lunex.MODID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> LUNEX_TAB = CREATIVE_MODE_TABS.register("lunex_tab", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.lunex"))
            .withTabsBefore(CreativeModeTabs.COMBAT)
            .icon(() -> ModItems.SIMPLE_MACHINE_ITEM.get().getDefaultInstance())
            .displayItems((parameters, output) -> {
                output.accept(ModItems.MACHINE_FRAME_ITEM.get());
                output.accept(ModItems.SIMPLE_MACHINE_ITEM.get());
                output.accept(ModItems.ROUTER_BLOCK_ITEM.get());
                output.accept(ModItems.DATABASE_BLOCK_ITEM.get());
                output.accept(ModItems.PRINTER_ITEM.get());
                output.accept(ModBlocks.SCREEN_BLOCK.get());
                output.accept(ModItems.SPEAKER_BLOCK_ITEM.get());
                output.accept(ModItems.PROBE_BLOCK_ITEM.get());
                output.accept(ModItems.LAN_CABLE_BLOCK_ITEM.get());
                output.accept(ModItems.BIO_PRINTER_BLOCK_ITEM.get());
                output.accept(ModItems.CAMERA_BLOCK_ITEM.get());

                output.accept(ModItems.WRENCH.get());
                output.accept(ModItems.PROGRAMMER_TABLET.get());
                output.accept(ModItems.PORTABLE_SCREEN.get());
                output.accept(ModItems.AR_GLASSES.get());

                output.accept(ModItems.PROGRAM_DISK.get());
                output.accept(ModItems.INACTIVE_BOOK.get());
            }).build());

    private ModCreativeTabs() {
    }

    static void register(IEventBus modEventBus) {
        CREATIVE_MODE_TABS.register(modEventBus);
    }
}
