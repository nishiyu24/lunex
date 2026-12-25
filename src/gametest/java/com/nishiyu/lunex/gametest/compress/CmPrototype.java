package com.nishiyu.lunex.gametest.compress;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.nishiyu.lunex.gametest.LunexGameTestMod;
import com.nishiyu.lunex.common.block.ProbeBlock;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlock;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.network.OperationAccess;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 圧縮マシンの試作 CM-0（DESIGN_PLAN.md C）。枠・ポート・試運転・圧縮・縮小の表示・元に戻すを、アイテムだけで通す。
 * 進めると決まったら、CM-1 で作り直す。配布する MOD には入らない。
 */
public final class CmPrototype {

    /** 離れた所とつながる物と、環境に頼る物。 */
    static final TagKey<Block> DENIED = TagKey.create(Registries.BLOCK, id("compression_denied"));

    /** ブロックを運んだり、掘ったりしながら動くエンティティ。 */
    static final TagKey<EntityType<?>> MOVERS = TagKey.create(Registries.ENTITY_TYPE, id("compression_movers"));

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(LunexGameTestMod.MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(LunexGameTestMod.MODID);
    private static final DeferredRegister<BlockEntityType<?>> TYPES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, LunexGameTestMod.MODID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, LunexGameTestMod.MODID);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, LunexGameTestMod.MODID);

    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS = DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, LunexGameTestMod.MODID);

    /** Probe に付ける、ポートの設定。 */
    public static final Supplier<AttachmentType<CmPort>> PORT = ATTACHMENTS.register("cm_port", () -> AttachmentType.builder(h -> new CmPort((ProbeBlockEntity) h)).serialize(CmPort.SAVED).build());
    /** SimpleMachine に付ける、圧縮の機能。 */
    public static final Supplier<AttachmentType<CmBench>> BENCH = ATTACHMENTS.register("cm_bench", () -> AttachmentType.builder(h -> new CmBench((SimpleMachineBlockEntity) h)).serialize(CmBench.SAVED).build());

    public static final DeferredBlock<CmMachineBlock> MACHINE = BLOCKS.registerBlock("cm_machine", CmMachineBlock::new, props().noOcclusion().isViewBlocking((s, l, p) -> false));

    /** SimpleMachine を組み込んで圧縮した物。 */
    public static final DeferredBlock<CmAdvancedBlock> ADVANCED = BLOCKS.registerBlock("cm_advanced", CmAdvancedBlock::new, props().noOcclusion().isViewBlocking((s, l, p) -> false));

    /** 電気と水を使う機械の見本。バニラにも Create にも、FE の機械がないため。 */
    public static final DeferredBlock<CmDemoBlock> WASHER = BLOCKS.registerBlock("cm_washer", p -> new CmDemoBlock(p, false), props());
    public static final DeferredBlock<CmDemoBlock> GENERATOR = BLOCKS.registerBlock("cm_generator", p -> new CmDemoBlock(p, true), props());

    public static final DeferredItem<BlockItem> MACHINE_ITEM = ITEMS.registerSimpleBlockItem(MACHINE, new Item.Properties().stacksTo(1));
    public static final DeferredItem<BlockItem> ADVANCED_ITEM = ITEMS.registerSimpleBlockItem(ADVANCED, new Item.Properties().stacksTo(1));

    public static final DeferredItem<BlockItem> WASHER_ITEM = ITEMS.registerSimpleBlockItem(WASHER);
    public static final DeferredItem<BlockItem> GENERATOR_ITEM = ITEMS.registerSimpleBlockItem(GENERATOR);

    public static final Supplier<BlockEntityType<CmMachineBlockEntity>> MACHINE_BE = TYPES.register("cm_machine", () -> BlockEntityType.Builder.of(CmMachineBlockEntity::new, MACHINE.get()).build(null));
    public static final Supplier<BlockEntityType<CmAdvancedBlockEntity>> ADVANCED_BE = TYPES.register("cm_advanced", () -> BlockEntityType.Builder.of(CmAdvancedBlockEntity::new, ADVANCED.get()).build(null));

    public static final Supplier<BlockEntityType<CmDemoBlock.Entity>> DEMO_BE = TYPES.register("cm_demo", () -> BlockEntityType.Builder.of(CmDemoBlock.Entity::new, WASHER.get(), GENERATOR.get()).build(null));

    /** 試運転の間に、元の画面を持たない物の中を見る画面。 */
    public static final Supplier<MenuType<CmViewMenu>> VIEW = MENUS.register("cm_view", () -> IMenuTypeExtension.create((id, inventory, buf) -> CmViewMenu.receive(id, buf)));
    /** AdvancedMachine の OS。 */
    public static final Supplier<MenuType<CmOsMenu>> OS = MENUS.register("cm_os", () -> IMenuTypeExtension.create((id, inventory, buf) -> new CmOsMenu(id, inventory, buf.readBlockPos())));

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("cm0", () -> CreativeModeTab.builder()
            .title(Component.literal("圧縮マシン（試作 CM-0）")).icon(() -> new ItemStack(ModRegistries.SIMPLE_MACHINE_ITEM.get()))
            .displayItems((p, out) -> {
                out.accept(ModRegistries.SIMPLE_MACHINE_ITEM.get());
                out.accept(ModRegistries.PROBE_BLOCK.get());
                out.accept(WASHER_ITEM.get());
                out.accept(GENERATOR_ITEM.get());
            }).build());

    private CmPrototype() {
    }

    private static BlockBehaviour.Properties props() {
        return BlockBehaviour.Properties.of().strength(1.5f);
    }

    static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(LunexGameTestMod.MODID, path);
    }

    /** 量を数えない物: 口がいくらでも出す Probe と、止まっているコンピューター。 */
    static boolean isOurs(BlockState s) {
        return s.getBlock() instanceof ProbeBlock || s.getBlock() instanceof SimpleMachineBlock || s.getBlock() instanceof CmMachineBlock;
    }

    /** 圧縮してできた物のアイテムか。 */
    static boolean isMachine(ItemStack s) {
        return s.is(MACHINE_ITEM.get()) || s.is(ADVANCED_ITEM.get());
    }

    public static void register(IEventBus modBus) {
        // 前の試作で置いた、ポートと圧縮台は、Probe と SimpleMachine になる（向きと見本は、付け直しになる）
        BLOCKS.addAlias(id("cm_port"), ModRegistries.PROBE_BLOCK.getId());
        BLOCKS.addAlias(id("cm_frame"), ModRegistries.SIMPLE_MACHINE.getId());
        ITEMS.addAlias(id("cm_port"), ModRegistries.PROBE_BLOCK.getId());
        ITEMS.addAlias(id("cm_frame"), ModRegistries.SIMPLE_MACHINE_ITEM.getId());
        TYPES.addAlias(id("cm_port"), ModRegistries.PROBE_BE.getId());
        TYPES.addAlias(id("cm_frame"), ModRegistries.SIMPLE_MACHINE_BE.getId());
        ATTACHMENTS.register(modBus);
        CmScript.register(modBus);
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        TYPES.register(modBus);
        MENUS.register(modBus);
        TABS.register(modBus);
        modBus.addListener(CmViewMenu::register);
        modBus.addListener((RegisterCapabilitiesEvent e) -> {
            e.registerBlockEntity(Capabilities.ItemHandler.BLOCK, ModRegistries.PROBE_BE.get(), CmPort::items);
            e.registerBlockEntity(Capabilities.FluidHandler.BLOCK, ModRegistries.PROBE_BE.get(), CmPort::fluids);
            e.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, ModRegistries.PROBE_BE.get(), CmPort::power);
            for (var type : List.of(MACHINE_BE.get(), ADVANCED_BE.get())) {
                e.registerBlockEntity(Capabilities.ItemHandler.BLOCK, type, (be, side) -> ((CmHolder) be).engine().items(side));
                e.registerBlockEntity(Capabilities.FluidHandler.BLOCK, type, (be, side) -> ((CmHolder) be).engine().fluids(side));
                e.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, type, (be, side) -> ((CmHolder) be).engine().power(side));
            }
            CmDemoBlock.registerCapabilities(e);
        });
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> e.getDispatcher().register(commands()));
        CmLock.register(NeoForge.EVENT_BUS);
        CmWatch.register(modBus, NeoForge.EVENT_BUS);
        CmNet.register(modBus, NeoForge.EVENT_BUS);
        CmBubble.register(modBus, NeoForge.EVENT_BUS);
        // 圧縮マシンは 1 つしかない。クリエイティブでは、置いても手に残り、持ち物がいっぱいのときに拾うと消えるので、どちらも防ぐ
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (BlockEvent.EntityPlaceEvent e) -> {
            if (!(e.getEntity() instanceof Player p) || !p.hasInfiniteMaterials() || !(e.getLevel().getBlockEntity(e.getPos()) instanceof CmHolder h) || h.engine().id() == null) return;
            for (InteractionHand hand : InteractionHand.values()) if (h.engine().id().equals(CmEngine.idOf(p.getItemInHand(hand)))) p.setItemInHand(hand, ItemStack.EMPTY);
        });
        NeoForge.EVENT_BUS.addListener((ItemEntityPickupEvent.Pre e) -> {
            if (isMachine(e.getItemEntity().getItem()) && e.getPlayer().getInventory().getFreeSlot() < 0) e.setCanPickup(TriState.FALSE);
        });
    }

    private static LiteralArgumentBuilder<CommandSourceStack> commands() {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("cm0");
        root.then(action("show", f -> f.show(true), "枠を出しました。青い線の中に機械を建て、枠の面に Probe を置いてください"));
        root.then(action("hide", f -> f.show(false), "枠をしまいました"));
        root.then(action("start", CmBench::start, "試運転を始めました（枠の中だけ " + CmBubble.FAST + " 倍速）。材料は減らず、終わると機械は始める前に戻ります"));
        root.then(Commands.literal("speed").then(Commands.argument("frame", BlockPosArgument.blockPos()).then(Commands.argument("times", IntegerArgumentType.integer(1, CmBubble.FAST)).executes(c -> {
            int times = IntegerArgumentType.getInteger(c, "times");
            return run(c, f -> f.setSpeed(times), times == 1 ? "等速にしました" : times + " 倍速にしました");
        }))));
        root.then(action("stop", f -> {
            f.stop("");
            return List.of();
        }, "試運転をやめました"));
        root.then(action("compress", CmBench::compress, "圧縮しました。スニークして、素手で右クリックすると持ち運べます"));
        root.then(action("undo", CmBench::undo, "元に戻しました"));
        root.then(Commands.literal("sample").then(Commands.argument("name", StringArgumentType.word()).then(Commands.argument("frame", BlockPosArgument.blockPos()).executes(c -> {
            String name = StringArgumentType.getString(c, "name");
            return run(c, f -> CmSamples.build(name, f, c.getSource().getPlayer()), "見本を建てました。入力の Probe には、材料の見本を付けてあります");
        }))));
        return root;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> action(String name, Function<CmBench, List<String>> action, String done) {
        return Commands.literal(name).then(Commands.argument("frame", BlockPosArgument.blockPos()).executes(c -> run(c, action, done)));
    }

    private static int run(CommandContext<CommandSourceStack> c, Function<CmBench, List<String>> action, String done) throws CommandSyntaxException {
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(c, "frame");
        CmBench frame = CmBench.of(c.getSource().getLevel().getBlockEntity(pos));
        if (frame == null) {
            c.getSource().sendFailure(Component.literal("SimpleMachine がないか、メインフレームの部品です: " + pos.toShortString()));
            return 0;
        }
        if (c.getSource().getPlayer() != null && !OperationAccess.mayUseOrTell(frame.machine(), c.getSource().getPlayer())) return 0;
        List<String> problems = action.apply(frame);
        if (problems.isEmpty()) {
            c.getSource().sendSuccess(() -> Component.literal("[圧縮] " + done).withStyle(ChatFormatting.GREEN), false);
            return 1;
        }
        for (String p : problems.subList(0, Math.min(8, problems.size()))) c.getSource().sendFailure(Component.literal("・" + p));
        if (problems.size() > 8) c.getSource().sendFailure(Component.literal("ほか " + (problems.size() - 8) + " 件"));
        return 0;
    }
}
