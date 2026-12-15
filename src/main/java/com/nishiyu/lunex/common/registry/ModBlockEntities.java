package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.bio.block.BioPrinterBlockEntity;
import com.nishiyu.lunex.common.Lunex;
import com.nishiyu.lunex.machine.block.CameraBlockEntity;
import com.nishiyu.lunex.machine.block.DatabaseBlockEntity;
import com.nishiyu.lunex.machine.block.MachineFrameBlockEntity;
import com.nishiyu.lunex.machine.block.MainframeAdapterBlockEntity;
import com.nishiyu.lunex.machine.block.PrinterBlockEntity;
import com.nishiyu.lunex.machine.block.ProbeBlockEntity;
import com.nishiyu.lunex.machine.block.RouterBlockEntity;
import com.nishiyu.lunex.machine.block.ScreenBlockEntity;
import com.nishiyu.lunex.machine.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.machine.block.SpeakerBlockEntity;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** BlockEntityType の登録。 {@link LunexRegistries} から MOD バスへ登録される。 */
public final class ModBlockEntities {

    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(BuiltInRegistries.BLOCK_ENTITY_TYPE, Lunex.MODID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SimpleMachineBlockEntity>> SIMPLE_MACHINE_BE = BLOCK_ENTITIES.register("simple_machine", () -> BlockEntityType.Builder.of(SimpleMachineBlockEntity::new, ModBlocks.SIMPLE_MACHINE.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ScreenBlockEntity>> SCREEN_BE = BLOCK_ENTITIES.register("screen_block", () -> BlockEntityType.Builder.of(ScreenBlockEntity::new, ModBlocks.SCREEN_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ProbeBlockEntity>> PROBE_BE = BLOCK_ENTITIES.register("probe_block", () -> BlockEntityType.Builder.of(ProbeBlockEntity::new, ModBlocks.PROBE_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SpeakerBlockEntity>> SPEAKER_BE = BLOCK_ENTITIES.register("speaker_block", () -> BlockEntityType.Builder.of(SpeakerBlockEntity::new, ModBlocks.SPEAKER_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineFrameBlockEntity>> MACHINE_FRAME_BE = BLOCK_ENTITIES.register("machine_frame", () -> BlockEntityType.Builder.of(MachineFrameBlockEntity::new, ModBlocks.MACHINE_FRAME.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<RouterBlockEntity>> ROUTER_BE = BLOCK_ENTITIES.register("router_block", () -> BlockEntityType.Builder.of(RouterBlockEntity::new, ModBlocks.ROUTER_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PrinterBlockEntity>> PRINTER_BE = BLOCK_ENTITIES.register("printer", () -> BlockEntityType.Builder.of(PrinterBlockEntity::new, ModBlocks.PRINTER.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<BioPrinterBlockEntity>> BIO_PRINTER_BE = BLOCK_ENTITIES.register("bio_printer_block", () -> BlockEntityType.Builder.of(BioPrinterBlockEntity::new, ModBlocks.BIO_PRINTER_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CameraBlockEntity>> CAMERA_BE = BLOCK_ENTITIES.register("camera_block", () -> BlockEntityType.Builder.of(CameraBlockEntity::new, ModBlocks.CAMERA_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MainframeAdapterBlockEntity>> MAINFRAME_ADAPTER_BE = BLOCK_ENTITIES.register("mainframe_adapter_block", () -> BlockEntityType.Builder.of(MainframeAdapterBlockEntity::new, ModBlocks.MAINFRAME_ADAPTER_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<DatabaseBlockEntity>> DATABASE_BE = BLOCK_ENTITIES.register("database_block", () -> BlockEntityType.Builder.of(DatabaseBlockEntity::new, ModBlocks.DATABASE_BLOCK.get()).build(null));

    private ModBlockEntities() {
    }

    static void register(IEventBus modEventBus) {
        BLOCK_ENTITIES.register(modEventBus);
    }
}
