package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.bio.block.BioPrinterBlock;
import com.nishiyu.lunex.common.Lunex;
import com.nishiyu.lunex.common.datagen.Translatable;
import com.nishiyu.lunex.machine.block.CameraBlock;
import com.nishiyu.lunex.machine.block.DatabaseBlock;
import com.nishiyu.lunex.machine.block.LANCableBlock;
import com.nishiyu.lunex.machine.block.MachineFrameBlock;
import com.nishiyu.lunex.machine.block.MainframeAdapterBlock;
import com.nishiyu.lunex.machine.block.PrinterBlock;
import com.nishiyu.lunex.machine.block.ProbeBlock;
import com.nishiyu.lunex.machine.block.RouterBlock;
import com.nishiyu.lunex.machine.block.ScreenBlock;
import com.nishiyu.lunex.machine.block.SimpleMachineBlock;
import com.nishiyu.lunex.machine.block.SpeakerBlock;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** ブロックの登録。 {@link LunexRegistries} から MOD バスへ登録される。 */
public final class ModBlocks {

    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(BuiltInRegistries.BLOCK, Lunex.MODID);

    @Translatable(en = "Simple Machine", ja = "シンプルマシン")
    public static final DeferredHolder<Block, SimpleMachineBlock> SIMPLE_MACHINE = BLOCKS.register("simple_machine",
            () -> new SimpleMachineBlock(Block.Properties.of().strength(5.0F, 6.0F).sound(SoundType.METAL).requiresCorrectToolForDrops().noOcclusion()));

    @Translatable(en = "Screen", ja = "スクリーン")
    public static final DeferredHolder<Block, ScreenBlock> SCREEN_BLOCK = BLOCKS.register("screen_block",
            () -> new ScreenBlock(Block.Properties.of().strength(3.0F).sound(SoundType.GLASS).noOcclusion()));

    @Translatable(en = "Probe", ja = "プローブ")
    public static final DeferredHolder<Block, ProbeBlock> PROBE_BLOCK = BLOCKS.register("probe_block",
            () -> new ProbeBlock(Block.Properties.of().strength(3.0F).sound(SoundType.METAL).requiresCorrectToolForDrops().noOcclusion()));

    @Translatable(en = "LAN Cable", ja = "LANケーブル")
    public static final DeferredHolder<Block, LANCableBlock> LAN_CABLE_BLOCK = BLOCKS.register("lan_cable_block",
            () -> new LANCableBlock(Block.Properties.of().strength(1.5F).sound(SoundType.METAL).noOcclusion()));

    @Translatable(en = "Speaker", ja = "スピーカー")
    public static final DeferredHolder<Block, SpeakerBlock> SPEAKER_BLOCK = BLOCKS.register("speaker_block",
            () -> new SpeakerBlock(Block.Properties.of().strength(3.0F).sound(SoundType.WOOD).noOcclusion()));

    @Translatable(en = "Machine Frame", ja = "マシンフレーム")
    public static final DeferredHolder<Block, MachineFrameBlock> MACHINE_FRAME = BLOCKS.register("machine_frame",
            () -> new MachineFrameBlock(Block.Properties.of().strength(5.0F, 6.0F).sound(SoundType.METAL).requiresCorrectToolForDrops().noOcclusion()));

    @Translatable(en = "Router", ja = "ルーター")
    public static final DeferredHolder<Block, RouterBlock> ROUTER_BLOCK = BLOCKS.register("router_block",
            () -> new RouterBlock(Block.Properties.of().strength(5.0F, 6.0F).sound(SoundType.METAL).requiresCorrectToolForDrops().noOcclusion()));

    @Translatable(en = "Printer", ja = "プリンター")
    public static final DeferredHolder<Block, PrinterBlock> PRINTER = BLOCKS.register("printer",
            () -> new PrinterBlock(Block.Properties.of().strength(5.0F, 6.0F).sound(SoundType.METAL).requiresCorrectToolForDrops().noOcclusion()));

    @Translatable(en = "Bio Printer", ja = "バイオプリンター")
    public static final DeferredHolder<Block, BioPrinterBlock> BIO_PRINTER_BLOCK = BLOCKS.register("bio_printer_block",
            () -> new BioPrinterBlock(Block.Properties.of().strength(3.0F).sound(SoundType.METAL).noOcclusion()));

    @Translatable(en = "Camera", ja = "カメラ")
    public static final DeferredHolder<Block, CameraBlock> CAMERA_BLOCK = BLOCKS.register("camera_block",
            () -> new CameraBlock(Block.Properties.of().strength(1.5F).sound(SoundType.METAL).noOcclusion()));

    public static final DeferredHolder<Block, MainframeAdapterBlock> MAINFRAME_ADAPTER_BLOCK = BLOCKS.register("mainframe_adapter_block",
            () -> new MainframeAdapterBlock(Block.Properties.of().strength(1.5F).sound(SoundType.METAL).noOcclusion().noLootTable()));

    @Translatable(en = "Database", ja = "データベース")
    public static final DeferredHolder<Block, DatabaseBlock> DATABASE_BLOCK = BLOCKS.register("database_block",
            () -> new DatabaseBlock(Block.Properties.of().strength(5.0F, 6.0F).sound(SoundType.METAL).requiresCorrectToolForDrops().noOcclusion()));

    private ModBlocks() {
    }

    static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
    }
}
