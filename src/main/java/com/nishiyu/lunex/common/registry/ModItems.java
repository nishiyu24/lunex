package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.common.Lunex;
import com.nishiyu.lunex.common.datagen.Translatable;
import com.nishiyu.lunex.common.item.ARGlassesItem;
import com.nishiyu.lunex.common.item.InactiveBookItem;
import com.nishiyu.lunex.common.item.PortableScreenItem;
import com.nishiyu.lunex.common.item.ProgramDiskItem;
import com.nishiyu.lunex.common.item.TabletItem;
import com.nishiyu.lunex.common.item.WrenchItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** アイテム（BlockItem を含む）の登録。 {@link LunexRegistries} から MOD バスへ登録される。 */
public final class ModItems {

    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(BuiltInRegistries.ITEM, Lunex.MODID);

    @Translatable(en = "Simple Machine", ja = "シンプルマシン")
    public static final DeferredHolder<Item, BlockItem> SIMPLE_MACHINE_ITEM = ITEMS.register("simple_machine", () -> new BlockItem(ModBlocks.SIMPLE_MACHINE.get(), new Item.Properties()));

    @Translatable(en = "Screen", ja = "スクリーン")
    public static final DeferredHolder<Item, BlockItem> SCREEN_BLOCK_ITEM = ITEMS.register("screen_block", () -> new BlockItem(ModBlocks.SCREEN_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Probe", ja = "プローブ")
    public static final DeferredHolder<Item, BlockItem> PROBE_BLOCK_ITEM = ITEMS.register("probe_block", () -> new BlockItem(ModBlocks.PROBE_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "LAN Cable", ja = "LANケーブル")
    public static final DeferredHolder<Item, BlockItem> LAN_CABLE_BLOCK_ITEM = ITEMS.register("lan_cable_block", () -> new BlockItem(ModBlocks.LAN_CABLE_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Speaker", ja = "スピーカー")
    public static final DeferredHolder<Item, BlockItem> SPEAKER_BLOCK_ITEM = ITEMS.register("speaker_block", () -> new BlockItem(ModBlocks.SPEAKER_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Machine Frame", ja = "マシンフレーム")
    public static final DeferredHolder<Item, BlockItem> MACHINE_FRAME_ITEM = ITEMS.register("machine_frame", () -> new BlockItem(ModBlocks.MACHINE_FRAME.get(), new Item.Properties()));

    @Translatable(en = "Portable Screen", ja = "携帯スクリーン")
    public static final DeferredHolder<Item, PortableScreenItem> PORTABLE_SCREEN = ITEMS.register("portable_screen", () -> new PortableScreenItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "AR Glasses", ja = "ARグラス")
    public static final DeferredHolder<Item, ARGlassesItem> AR_GLASSES = ITEMS.register("ar_glasses", () -> new ARGlassesItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "Printer", ja = "プリンター")
    public static final DeferredHolder<Item, BlockItem> PRINTER_ITEM = ITEMS.register("printer", () -> new BlockItem(ModBlocks.PRINTER.get(), new Item.Properties()));

    @Translatable(en = "Bio Printer", ja = "バイオプリンター")
    public static final DeferredHolder<Item, BlockItem> BIO_PRINTER_BLOCK_ITEM = ITEMS.register("bio_printer_block", () -> new BlockItem(ModBlocks.BIO_PRINTER_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Screwdriver", ja = "ドライバー", descEn = "Used for configuring machines.", descJa = "マシンの設定に使用します。")
    public static final DeferredHolder<Item, WrenchItem> WRENCH = ITEMS.register("wrench", () -> new WrenchItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "Programmer Tablet", ja = "プログラム登録タブレット")
    public static final DeferredHolder<Item, TabletItem> PROGRAMMER_TABLET = ITEMS.register("programmer_tablet", () -> new TabletItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "Program Disk", ja = "プログラムディスク")
    public static final DeferredHolder<Item, ProgramDiskItem> PROGRAM_DISK = ITEMS.register("program_disk", () -> new ProgramDiskItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "Router", ja = "ルーター")
    public static final DeferredHolder<Item, BlockItem> ROUTER_BLOCK_ITEM = ITEMS.register("router_block", () -> new BlockItem(ModBlocks.ROUTER_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Camera", ja = "カメラ")
    public static final DeferredHolder<Item, BlockItem> CAMERA_BLOCK_ITEM = ITEMS.register("camera_block", () -> new BlockItem(ModBlocks.CAMERA_BLOCK.get(), new Item.Properties()));

    @Translatable(en = "Inactive Book", ja = "未活性の本")
    public static final DeferredHolder<Item, InactiveBookItem> INACTIVE_BOOK = ITEMS.register("inactive_book", () -> new InactiveBookItem(new Item.Properties().stacksTo(1)));

    @Translatable(en = "Database", ja = "データベース")
    public static final DeferredHolder<Item, BlockItem> DATABASE_BLOCK_ITEM = ITEMS.register("database_block", () -> new BlockItem(ModBlocks.DATABASE_BLOCK.get(), new Item.Properties()));

    private ModItems() {
    }

    static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
    }
}
