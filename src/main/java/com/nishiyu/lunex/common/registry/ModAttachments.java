package com.nishiyu.lunex.common.registry;

import com.mojang.serialization.Codec;
import com.nishiyu.lunex.common.Lunex;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** データアタッチメントの登録。 {@link LunexRegistries} から MOD バスへ登録される。 */
public final class ModAttachments {

    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS = DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Lunex.MODID);

    public static final DeferredHolder<AttachmentType<?>, AttachmentType<Boolean>> HAS_CAMERA_ATTACHMENT = ATTACHMENTS.register("has_camera",
            () -> AttachmentType.builder(() -> false).serialize(Codec.BOOL).build());

    private ModAttachments() {
    }

    static void register(IEventBus modEventBus) {
        ATTACHMENTS.register(modEventBus);
    }
}
