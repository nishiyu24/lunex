package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.common.Lunex;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

/** データコンポーネントの登録（現状なし。P2 以降の受け皿）。 {@link LunexRegistries} から MOD バスへ登録される。 */
public final class ModDataComponents {

    public static final DeferredRegister<DataComponentType<?>> DATA_COMPONENTS = DeferredRegister.create(BuiltInRegistries.DATA_COMPONENT_TYPE, Lunex.MODID);

    private ModDataComponents() {
    }

    static void register(IEventBus modEventBus) {
        DATA_COMPONENTS.register(modEventBus);
    }
}
