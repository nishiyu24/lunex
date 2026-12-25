package com.nishiyu.lunex.common.registry;

import com.mojang.serialization.Codec;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.AdvancedMachineBlock;
import com.nishiyu.lunex.common.block.AdvancedMachineBlockEntity;
import com.nishiyu.lunex.common.block.BioPrinterBlock;
import com.nishiyu.lunex.common.block.BioPrinterBlockEntity;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.menu.bioentity.BioEntitySettingsMenu;
import com.nishiyu.lunex.bio.menu.bioprinter.BioPrinterMenu;
import com.nishiyu.lunex.common.datagen.LunexLanguageProvider.Translatable;
import com.nishiyu.lunex.common.item.ARGlassesItem;
import com.nishiyu.lunex.common.item.InactiveBookItem;
import com.nishiyu.lunex.common.item.PortableScreenItem;
import com.nishiyu.lunex.common.item.ProgramDiskItem;
import com.nishiyu.lunex.common.item.TabletItem;
import com.nishiyu.lunex.common.item.WrenchItem;
import com.nishiyu.lunex.common.block.CameraBlock;
import com.nishiyu.lunex.common.block.CameraBlockEntity;
import com.nishiyu.lunex.common.block.MachineBlock;
import com.nishiyu.lunex.common.block.MachineBlockEntity;
import com.nishiyu.lunex.common.block.DatabaseBlock;
import com.nishiyu.lunex.common.block.DatabaseBlockEntity;
import com.nishiyu.lunex.common.block.LANCableBlock;
import com.nishiyu.lunex.common.block.MachineFrameBlock;
import com.nishiyu.lunex.common.block.MachineFrameBlockEntity;
import com.nishiyu.lunex.common.block.MainframeAdapterBlock;
import com.nishiyu.lunex.common.block.MainframeAdapterBlockEntity;
import com.nishiyu.lunex.common.block.PrinterBlock;
import com.nishiyu.lunex.common.block.PrinterBlockEntity;
import com.nishiyu.lunex.common.block.ProbeBlock;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.RouterBlock;
import com.nishiyu.lunex.common.block.RouterBlockEntity;
import com.nishiyu.lunex.common.block.ScreenBlock;
import com.nishiyu.lunex.common.block.ScreenBlockEntity;
import com.nishiyu.lunex.common.block.ComputerBlock;
import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.common.block.SpeakerBlock;
import com.nishiyu.lunex.common.block.SpeakerBlockEntity;
import com.nishiyu.lunex.machine.compress.AdvancedMachineMenu;
import com.nishiyu.lunex.machine.compress.CompressBench;
import com.nishiyu.lunex.machine.compress.ProbePort;
import com.nishiyu.lunex.machine.compress.ProcessHolder;
import com.nishiyu.lunex.machine.compress.TrialViewMenu;
import com.nishiyu.lunex.machine.frame.MainframeCapabilityHandler;
import com.nishiyu.lunex.machine.menu.MachineMenus.MainframeOverviewMenu;
import com.nishiyu.lunex.machine.menu.MachineMenus.PortableScreenMenu;
import com.nishiyu.lunex.machine.menu.MachineMenus.PrinterMenu;
import com.nishiyu.lunex.machine.menu.MachineMenus.ProbeMenu;
import com.nishiyu.lunex.machine.os.ComputerMenu;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import com.nishiyu.lunex.bio.AppearanceSpec;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.bio.entity.traits.TraitSpec;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * MOD の全登録（ブロック・アイテム・BlockEntity・Menu・クリエイティブタブ・エンティティ・データコンポーネント・
 * アタッチメント・Capability・エンティティ属性）。{@code Lunex} のコンストラクタから {@link #register} を 1 度だけ呼ぶ。
 * <p>
 * 新しい登録はこのクラスの該当セクションへ追加し、{@code Lunex.java} へは戻さない（COMPILATION_SPEC §10.7）。
 * {@code @Translatable} 付きのホルダーはデータ生成で翻訳キーが自動収集される。
 */
public final class ModRegistries {

    // ---- ブロック ----

    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(BuiltInRegistries.BLOCK, Lunex.MODID);

    @Translatable(en = "Computer", ja = "コンピューター")
    public static final DeferredHolder<Block, ComputerBlock> COMPUTER = BLOCKS.register("computer",
            () -> new ComputerBlock(Block.Properties.of().strength(5.0F, 6.0F).sound(SoundType.METAL).requiresCorrectToolForDrops().noOcclusion()));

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

    /** 圧縮してできた 1 ブロック（DESIGN_PLAN.md C）。作れるのは枠の圧縮だけなので、レシピもクリエイティブの一覧もない。 */
    @Translatable(en = "Machine", ja = "マシン")
    public static final DeferredHolder<Block, MachineBlock> MACHINE = BLOCKS.register("machine", () -> new MachineBlock(compressed()));

    /** コンピューターを組み込んで圧縮した 1 ブロック。 */
    @Translatable(en = "Advanced Machine", ja = "アドバンスドマシン")
    public static final DeferredHolder<Block, AdvancedMachineBlock> ADVANCED_MACHINE = BLOCKS.register("advanced_machine", () -> new AdvancedMachineBlock(compressed()));

    private static Block.Properties compressed() {
        return Block.Properties.of().strength(1.5F).sound(SoundType.METAL).noOcclusion().isViewBlocking((state, level, pos) -> false);
    }

    // ---- アイテム（BlockItem を含む） ----

    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(BuiltInRegistries.ITEM, Lunex.MODID);

    @Translatable(en = "Computer", ja = "コンピューター")
    public static final DeferredHolder<Item, BlockItem> COMPUTER_ITEM = ITEMS.register("computer", () -> new BlockItem(COMPUTER.get(), new Item.Properties()));

    @Translatable(en = "Screen", ja = "スクリーン")
    public static final DeferredHolder<Item, BlockItem> SCREEN_BLOCK_ITEM = ITEMS.register("screen_block", () -> new BlockItem(SCREEN_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Probe", ja = "プローブ")
    public static final DeferredHolder<Item, BlockItem> PROBE_BLOCK_ITEM = ITEMS.register("probe_block", () -> new BlockItem(PROBE_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "LAN Cable", ja = "LANケーブル")
    public static final DeferredHolder<Item, BlockItem> LAN_CABLE_BLOCK_ITEM = ITEMS.register("lan_cable_block", () -> new BlockItem(LAN_CABLE_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Speaker", ja = "スピーカー")
    public static final DeferredHolder<Item, BlockItem> SPEAKER_BLOCK_ITEM = ITEMS.register("speaker_block", () -> new BlockItem(SPEAKER_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Machine Frame", ja = "マシンフレーム")
    public static final DeferredHolder<Item, BlockItem> MACHINE_FRAME_ITEM = ITEMS.register("machine_frame", () -> new BlockItem(MACHINE_FRAME.get(), new Item.Properties()));

    @Translatable(en = "Portable Screen", ja = "携帯スクリーン")
    public static final DeferredHolder<Item, PortableScreenItem> PORTABLE_SCREEN = ITEMS.register("portable_screen", () -> new PortableScreenItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "AR Glasses", ja = "ARグラス")
    public static final DeferredHolder<Item, ARGlassesItem> AR_GLASSES = ITEMS.register("ar_glasses", () -> new ARGlassesItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "Printer", ja = "プリンター")
    public static final DeferredHolder<Item, BlockItem> PRINTER_ITEM = ITEMS.register("printer", () -> new BlockItem(PRINTER.get(), new Item.Properties()));

    @Translatable(en = "Bio Printer", ja = "バイオプリンター")
    public static final DeferredHolder<Item, BlockItem> BIO_PRINTER_BLOCK_ITEM = ITEMS.register("bio_printer_block", () -> new BlockItem(BIO_PRINTER_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Screwdriver", ja = "ドライバー", descEn = "Used for configuring machines.", descJa = "コンピューターの設定に使用します。")
    public static final DeferredHolder<Item, WrenchItem> WRENCH = ITEMS.register("wrench", () -> new WrenchItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "Programmer Tablet", ja = "プログラム登録タブレット")
    public static final DeferredHolder<Item, TabletItem> PROGRAMMER_TABLET = ITEMS.register("programmer_tablet", () -> new TabletItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "Program Disk", ja = "プログラムディスク")
    public static final DeferredHolder<Item, ProgramDiskItem> PROGRAM_DISK = ITEMS.register("program_disk", () -> new ProgramDiskItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "Router", ja = "ルーター")
    public static final DeferredHolder<Item, BlockItem> ROUTER_BLOCK_ITEM = ITEMS.register("router_block", () -> new BlockItem(ROUTER_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Camera", ja = "カメラ")
    public static final DeferredHolder<Item, BlockItem> CAMERA_BLOCK_ITEM = ITEMS.register("camera_block", () -> new BlockItem(CAMERA_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Inactive Book", ja = "未活性の本")
    public static final DeferredHolder<Item, InactiveBookItem> INACTIVE_BOOK = ITEMS.register("inactive_book", () -> new InactiveBookItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "Database", ja = "データベース")
    public static final DeferredHolder<Item, BlockItem> DATABASE_BLOCK_ITEM = ITEMS.register("database_block", () -> new BlockItem(DATABASE_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Machine", ja = "マシン")
    public static final DeferredHolder<Item, BlockItem> MACHINE_ITEM = ITEMS.register("machine", () -> new BlockItem(MACHINE.get(), new Item.Properties().stacksTo(1)));

    @Translatable(en = "Advanced Machine", ja = "アドバンスドマシン")
    public static final DeferredHolder<Item, BlockItem> ADVANCED_MACHINE_ITEM = ITEMS.register("advanced_machine", () -> new BlockItem(ADVANCED_MACHINE.get(), new Item.Properties().stacksTo(1)));

    // ---- BlockEntityType ----

    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(BuiltInRegistries.BLOCK_ENTITY_TYPE, Lunex.MODID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ComputerBlockEntity>> COMPUTER_BE = BLOCK_ENTITIES.register("computer", () -> BlockEntityType.Builder.of(ComputerBlockEntity::new, COMPUTER.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ScreenBlockEntity>> SCREEN_BE = BLOCK_ENTITIES.register("screen_block", () -> BlockEntityType.Builder.of(ScreenBlockEntity::new, SCREEN_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ProbeBlockEntity>> PROBE_BE = BLOCK_ENTITIES.register("probe_block", () -> BlockEntityType.Builder.of(ProbeBlockEntity::new, PROBE_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SpeakerBlockEntity>> SPEAKER_BE = BLOCK_ENTITIES.register("speaker_block", () -> BlockEntityType.Builder.of(SpeakerBlockEntity::new, SPEAKER_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineFrameBlockEntity>> MACHINE_FRAME_BE = BLOCK_ENTITIES.register("machine_frame", () -> BlockEntityType.Builder.of(MachineFrameBlockEntity::new, MACHINE_FRAME.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<RouterBlockEntity>> ROUTER_BE = BLOCK_ENTITIES.register("router_block", () -> BlockEntityType.Builder.of(RouterBlockEntity::new, ROUTER_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PrinterBlockEntity>> PRINTER_BE = BLOCK_ENTITIES.register("printer", () -> BlockEntityType.Builder.of(PrinterBlockEntity::new, PRINTER.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<BioPrinterBlockEntity>> BIO_PRINTER_BE = BLOCK_ENTITIES.register("bio_printer_block", () -> BlockEntityType.Builder.of(BioPrinterBlockEntity::new, BIO_PRINTER_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CameraBlockEntity>> CAMERA_BE = BLOCK_ENTITIES.register("camera_block", () -> BlockEntityType.Builder.of(CameraBlockEntity::new, CAMERA_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MainframeAdapterBlockEntity>> MAINFRAME_ADAPTER_BE = BLOCK_ENTITIES.register("mainframe_adapter_block", () -> BlockEntityType.Builder.of(MainframeAdapterBlockEntity::new, MAINFRAME_ADAPTER_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<DatabaseBlockEntity>> DATABASE_BE = BLOCK_ENTITIES.register("database_block", () -> BlockEntityType.Builder.of(DatabaseBlockEntity::new, DATABASE_BLOCK.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineBlockEntity>> MACHINE_BE = BLOCK_ENTITIES.register("machine", () -> BlockEntityType.Builder.of(MachineBlockEntity::new, MACHINE.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AdvancedMachineBlockEntity>> ADVANCED_MACHINE_BE = BLOCK_ENTITIES.register("advanced_machine", () -> BlockEntityType.Builder.of(AdvancedMachineBlockEntity::new, ADVANCED_MACHINE.get()).build(null));

    // ---- MenuType ----

    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(BuiltInRegistries.MENU, Lunex.MODID);

    public static final DeferredHolder<MenuType<?>, MenuType<ComputerMenu>> COMPUTER_MENU = MENUS.register("computer", () -> IMenuTypeExtension.create((windowId, inv, data) -> new ComputerMenu(windowId, inv, data.readBlockPos())));

    public static final DeferredHolder<MenuType<?>, MenuType<ProbeMenu>> PROBE_MENU = MENUS.register("probe_menu", () -> IMenuTypeExtension.create((windowId, inv, data) -> new ProbeMenu(windowId, inv, data.readBlockPos())));

    public static final DeferredHolder<MenuType<?>, MenuType<PortableScreenMenu>> PORTABLE_SCREEN_MENU = MENUS.register("portable_screen", () -> IMenuTypeExtension.create((windowId, inv, data) -> new PortableScreenMenu(windowId, inv, data.readUtf())));

    public static final DeferredHolder<MenuType<?>, MenuType<PrinterMenu>> PRINTER_MENU = MENUS.register("printer", () -> IMenuTypeExtension.create((windowId, inv, data) -> new PrinterMenu(windowId, inv, data.readBlockPos())));

    public static final DeferredHolder<MenuType<?>, MenuType<BioPrinterMenu>> BIO_PRINTER_MENU = MENUS.register("bio_printer", () -> IMenuTypeExtension.create(BioPrinterMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<BioEntitySettingsMenu>> BIO_MOB_SETTINGS_MENU = MENUS.register("bio_mob_settings", () -> IMenuTypeExtension.create(BioEntitySettingsMenu::new));

    public static final DeferredHolder<MenuType<?>, MenuType<MainframeOverviewMenu>> MAINFRAME_OVERVIEW_MENU = MENUS.register("mainframe_overview", () -> IMenuTypeExtension.create((windowId, inv, data) -> new MainframeOverviewMenu(windowId, inv, data.readBlockPos())));

    /** 試運転の間に、元の画面を持たない物の中を見る画面。 */
    public static final DeferredHolder<MenuType<?>, MenuType<TrialViewMenu>> TRIAL_VIEW_MENU = MENUS.register("trial_view", () -> IMenuTypeExtension.create((windowId, inv, data) -> TrialViewMenu.receive(windowId, data)));

    /** アドバンスドマシンの OS。 */
    public static final DeferredHolder<MenuType<?>, MenuType<AdvancedMachineMenu>> ADVANCED_MACHINE_MENU = MENUS.register("advanced_machine", () -> IMenuTypeExtension.create((windowId, inv, data) -> new AdvancedMachineMenu(windowId, inv, data.readBlockPos())));

    // ---- クリエイティブタブ ----

    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS = DeferredRegister.create(BuiltInRegistries.CREATIVE_MODE_TAB, Lunex.MODID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> LUNEX_TAB = CREATIVE_MODE_TABS.register("lunex_tab", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.lunex"))
            .withTabsBefore(CreativeModeTabs.COMBAT)
            .icon(() -> COMPUTER_ITEM.get().getDefaultInstance())
            .displayItems((parameters, output) -> {
                output.accept(MACHINE_FRAME_ITEM.get());
                output.accept(COMPUTER_ITEM.get());
                output.accept(ROUTER_BLOCK_ITEM.get());
                output.accept(DATABASE_BLOCK_ITEM.get());
                output.accept(PRINTER_ITEM.get());
                output.accept(SCREEN_BLOCK.get());
                output.accept(SPEAKER_BLOCK_ITEM.get());
                output.accept(PROBE_BLOCK_ITEM.get());
                output.accept(LAN_CABLE_BLOCK_ITEM.get());
                output.accept(BIO_PRINTER_BLOCK_ITEM.get());
                output.accept(CAMERA_BLOCK_ITEM.get());

                output.accept(WRENCH.get());
                output.accept(PROGRAMMER_TABLET.get());
                output.accept(PORTABLE_SCREEN.get());
                output.accept(AR_GLASSES.get());

                output.accept(PROGRAM_DISK.get());
                output.accept(INACTIVE_BOOK.get());
            }).build());

    // ---- エンティティ種別 ----

    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(BuiltInRegistries.ENTITY_TYPE, Lunex.MODID);

    @Translatable(en = "Custom Bio Mob", ja = "カスタムバイオモブ")
    public static final DeferredHolder<EntityType<?>, EntityType<CustomBioMobEntity>> CUSTOM_BIO_MOB = ENTITY_TYPES.register("custom_bio_mob",
            () -> EntityType.Builder.of(CustomBioMobEntity::new, MobCategory.CREATURE).sized(0.6F, 1.8F).build("custom_bio_mob"));

    // ---- データコンポーネント（現状なし。P2 以降の受け皿） ----

    public static final DeferredRegister<DataComponentType<?>> DATA_COMPONENTS = DeferredRegister.create(BuiltInRegistries.DATA_COMPONENT_TYPE, Lunex.MODID);

    // ---- データアタッチメント ----

    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS = DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Lunex.MODID);

    public static final DeferredHolder<AttachmentType<?>, AttachmentType<Boolean>> HAS_CAMERA_ATTACHMENT = ATTACHMENTS.register("has_camera",
            () -> AttachmentType.builder(() -> false).serialize(Codec.BOOL).build());

    /** プローブに付ける、圧縮の出入口の設定。 */
    public static final DeferredHolder<AttachmentType<?>, AttachmentType<ProbePort>> COMPRESS_PORT = ATTACHMENTS.register("compress_port",
            () -> AttachmentType.builder(holder -> new ProbePort((ProbeBlockEntity) holder)).serialize(ProbePort.SAVED).build());

    /** コンピューターに付ける、圧縮の機能。 */
    public static final DeferredHolder<AttachmentType<?>, AttachmentType<CompressBench>> COMPRESS_BENCH = ATTACHMENTS.register("compress_bench",
            () -> AttachmentType.builder(holder -> new CompressBench((ComputerBlockEntity) holder)).serialize(CompressBench.SAVED).build());

    /** 試運転している枠の、始める前の構造。これの付いたチャンクは、試運転の途中で保存された。 */
    public static final DeferredHolder<AttachmentType<?>, AttachmentType<CompoundTag>> COMPRESS_TRIAL = ATTACHMENTS.register("compress_trial",
            () -> AttachmentType.builder(() -> new CompoundTag()).serialize(CompoundTag.CODEC).build());

    // ---- 宣言台帳（COMPILATION_SPEC §10.5 PX・決定 LJ / LK。PL-3 で script_module を加えた。7 つ）----
    // 拡張点の宣言（Spec）を ID = ResourceLocation で登録するカスタムレジストリ。宣言は各ドメインの宣言クラス
    // （script/ScriptModules・bio/entity/bt/BtNodes など）から、ここの DeferredRegister へ 1 行で登録する。
    // 他 MOD（アドオン）も自分の DeferredRegister.create(ModRegistries.SCRIPT_MODULE_KEY, modid) から追加できる。


    public static final ResourceKey<Registry<TraitSpec>> BIO_TRAIT_KEY = ResourceKey.createRegistryKey(id("bio_trait"));
    public static final DeferredRegister<TraitSpec> BIO_TRAITS = DeferredRegister.create(BIO_TRAIT_KEY, Lunex.MODID);
    public static final Registry<TraitSpec> BIO_TRAIT_REGISTRY = BIO_TRAITS.makeRegistry(b -> b.sync(false));

    public static final ResourceKey<Registry<BehaviorSpec>> BIO_BEHAVIOR_KEY = ResourceKey.createRegistryKey(id("bio_behavior"));
    public static final DeferredRegister<BehaviorSpec> BIO_BEHAVIORS = DeferredRegister.create(BIO_BEHAVIOR_KEY, Lunex.MODID);
    public static final Registry<BehaviorSpec> BIO_BEHAVIOR_REGISTRY = BIO_BEHAVIORS.makeRegistry(b -> b.sync(false));

    public static final ResourceKey<Registry<AppearanceSpec>> BIO_APPEARANCE_KEY = ResourceKey.createRegistryKey(id("bio_appearance"));
    public static final DeferredRegister<AppearanceSpec> BIO_APPEARANCES = DeferredRegister.create(BIO_APPEARANCE_KEY, Lunex.MODID);
    public static final Registry<AppearanceSpec> BIO_APPEARANCE_REGISTRY = BIO_APPEARANCES.makeRegistry(b -> b.sync(false));

    /** ビヘイビアツリーのノード（PT。旧 goal_component / goal_preset を置き換える）。 */
    public static final ResourceKey<Registry<BtNodeSpec>> BT_NODE_KEY = ResourceKey.createRegistryKey(id("bt_node"));
    public static final DeferredRegister<BtNodeSpec> BT_NODES = DeferredRegister.create(BT_NODE_KEY, Lunex.MODID);
    public static final Registry<BtNodeSpec> BT_NODE_REGISTRY = BT_NODES.makeRegistry(b -> b.sync(false));

    /** センサーの種類（PE-2）。 */
    public static final ResourceKey<Registry<com.nishiyu.lunex.bio.entity.bt.SensorSpec>> SENSOR_KEY = ResourceKey.createRegistryKey(id("sensor"));
    public static final DeferredRegister<com.nishiyu.lunex.bio.entity.bt.SensorSpec> SENSORS = DeferredRegister.create(SENSOR_KEY, Lunex.MODID);
    public static final Registry<com.nishiyu.lunex.bio.entity.bt.SensorSpec> SENSOR_REGISTRY = SENSORS.makeRegistry(b -> b.sync(false));

    /** Java の技（PE-3）。 */
    public static final ResourceKey<Registry<com.nishiyu.lunex.bio.entity.bt.SkillSpec>> SKILL_KEY = ResourceKey.createRegistryKey(id("skill"));
    public static final DeferredRegister<com.nishiyu.lunex.bio.entity.bt.SkillSpec> SKILLS = DeferredRegister.create(SKILL_KEY, Lunex.MODID);
    public static final Registry<com.nishiyu.lunex.bio.entity.bt.SkillSpec> SKILL_REGISTRY = SKILLS.makeRegistry(b -> b.sync(false));

    /** Lunex Script の API の宣言（PL-3。型・説明・権限をまとめて持つ。ScriptLedger が型の宣言・補完・関数の結び付けを作る）。 */
    public static final ResourceKey<Registry<com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec>> SCRIPT_MODULE_KEY = ResourceKey.createRegistryKey(id("script_module"));
    public static final DeferredRegister<com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec> SCRIPT_MODULES = DeferredRegister.create(SCRIPT_MODULE_KEY, Lunex.MODID);
    public static final Registry<com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec> SCRIPT_MODULE_REGISTRY = SCRIPT_MODULES.makeRegistry(b -> b.sync(false));

    /** lunex 名前空間の ID。 */
    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Lunex.MODID, path);
    }

    /**
     * 保存データ・通信の ID 文字列を読む。名前空間が必要（{@code lunex:vitality}）。名前空間のない名前と書式の誤りは null。
     */
    @Nullable
    public static ResourceLocation parseId(@Nullable String text) {
        if (text == null || text.indexOf(':') <= 0) return null;
        return ResourceLocation.tryParse(text);
    }

    private ModRegistries() {
    }

    /** 前の版の ID を、今の ID に読み替える。置いてある物・持ち物・しまってある元の構造が、名前を変えた後も読める。 */
    private static void aliases() {
        for (DeferredRegister<?> r : List.of(BLOCKS, ITEMS, BLOCK_ENTITIES)) {
            r.addAlias(id("simple_machine"), COMPUTER.getId());
            r.addAlias(id("compressed_machine"), MACHINE.getId());
        }
    }

    public static void register(IEventBus modEventBus) {
        aliases();
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        BLOCK_ENTITIES.register(modEventBus);
        MENUS.register(modEventBus);
        CREATIVE_MODE_TABS.register(modEventBus);
        ENTITY_TYPES.register(modEventBus);
        DATA_COMPONENTS.register(modEventBus);
        ATTACHMENTS.register(modEventBus);

        // 宣言台帳: 宣言クラスを読み込んで DeferredRegister へ登録させてから、レジストリをバスへ結び付ける
        com.nishiyu.lunex.bio.entity.traits.ModTraits.bootstrap();
        com.nishiyu.lunex.bio.entity.bt.BtNodes.bootstrap(); // ビヘイビアの木が参照するため、ビヘイビアより先に（センサー・技も読み込む）
        com.nishiyu.lunex.bio.entity.ModBehaviors.bootstrap();
        com.nishiyu.lunex.bio.ModAppearances.bootstrap();
        com.nishiyu.lunex.script.ScriptModules.bootstrap();
        BIO_TRAITS.register(modEventBus);
        BIO_BEHAVIORS.register(modEventBus);
        BIO_APPEARANCES.register(modEventBus);
        BT_NODES.register(modEventBus);
        SENSORS.register(modEventBus);
        SKILLS.register(modEventBus);
        SCRIPT_MODULES.register(modEventBus);

        modEventBus.addListener(ModRegistries::registerCapabilities);
        modEventBus.addListener(ModRegistries::registerAttributes);
    }

    private static void registerAttributes(EntityAttributeCreationEvent event) {
        event.put(CUSTOM_BIO_MOB.get(), CustomBioMobEntity.createBaseAttributes().build());
    }

    /** Capability の登録（旧 {@code Lunex#registerCapabilities}・{@code event/ModCapabilitiesEvent} から集約）。 */
    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        // mechanical の BioMob の稼働エネルギー（旧タートルの FE 受電口を移植）
        event.registerEntity(Capabilities.EnergyStorage.ENTITY, CUSTOM_BIO_MOB.get(), (mob, side) -> mob.isMechanical() ? mob.energy : null);

        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, PRINTER_BE.get(), (be, side) -> be.itemHandler);
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, PRINTER_BE.get(), (be, side) -> be.energyStorage);

        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, BIO_PRINTER_BE.get(), (be, side) -> be.itemHandler);
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, BIO_PRINTER_BE.get(), (be, side) -> be.energyStorage);

        // マルチブロック部品（Probe）はマスターの在庫・エネルギーを中継する
        MainframeCapabilityHandler.registerCapabilities(event);

        // 圧縮の枠の面のプローブは、試運転の材料と行き先になる
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, PROBE_BE.get(), ProbePort::items);
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, PROBE_BE.get(), ProbePort::fluids);
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, PROBE_BE.get(), ProbePort::power);
        registerProcess(event, MACHINE_BE.get());
        registerProcess(event, ADVANCED_MACHINE_BE.get());
    }

    private static <T extends BlockEntity & ProcessHolder> void registerProcess(RegisterCapabilitiesEvent event, BlockEntityType<T> type) {
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, type, (be, side) -> be.engine().items(side));
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, type, (be, side) -> be.engine().fluids(side));
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, type, (be, side) -> be.engine().power(side));
    }
}
