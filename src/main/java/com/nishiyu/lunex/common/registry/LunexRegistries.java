package com.nishiyu.lunex.common.registry;

import net.neoforged.bus.api.IEventBus;

import java.util.List;

/**
 * 全レジストリの登録窓口。{@code Lunex} のコンストラクタから 1 度だけ呼ぶ。
 * <p>
 * 新しいブロック・アイテム・BE・Menu・エンティティ・Capability は対応する {@code Mod*} クラスへ追加し、
 * {@code Lunex.java} へは戻さない（COMPILATION_SPEC §10.7）。
 */
public final class LunexRegistries {

    /** {@code @Translatable} 付き DeferredHolder を持つクラス（データ生成の翻訳収集対象）。 */
    public static final List<Class<?>> HOLDER_CLASSES = List.of(
            ModBlocks.class, ModItems.class, ModBlockEntities.class, ModMenus.class,
            ModCreativeTabs.class, ModEntities.class, ModDataComponents.class, ModAttachments.class);

    private LunexRegistries() {
    }

    public static void register(IEventBus modEventBus) {
        ModBlocks.register(modEventBus);
        ModItems.register(modEventBus);
        ModBlockEntities.register(modEventBus);
        ModMenus.register(modEventBus);
        ModCreativeTabs.register(modEventBus);
        ModEntities.register(modEventBus);
        ModDataComponents.register(modEventBus);
        ModAttachments.register(modEventBus);

        modEventBus.addListener(ModCapabilities::register);
        modEventBus.addListener(ModEntities::registerAttributes);
    }
}
