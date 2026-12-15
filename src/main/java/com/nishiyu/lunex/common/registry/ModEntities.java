package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.common.Lunex;
import com.nishiyu.lunex.common.datagen.Translatable;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** エンティティ種別と属性の登録。 {@link LunexRegistries} から MOD バスへ登録される。 */
public final class ModEntities {

    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(BuiltInRegistries.ENTITY_TYPE, Lunex.MODID);

    @Translatable(en = "Custom Bio Mob", ja = "カスタムバイオモブ")
    public static final DeferredHolder<EntityType<?>, EntityType<CustomBioMobEntity>> CUSTOM_BIO_MOB = ENTITY_TYPES.register("custom_bio_mob",
            () -> EntityType.Builder.of(CustomBioMobEntity::new, MobCategory.CREATURE).sized(0.6F, 1.8F).build("custom_bio_mob"));

    static void registerAttributes(EntityAttributeCreationEvent event) {
        event.put(CUSTOM_BIO_MOB.get(), CustomBioMobEntity.createBaseAttributes().build());
    }

    private ModEntities() {
    }

    static void register(IEventBus modEventBus) {
        ENTITY_TYPES.register(modEventBus);
    }
}
