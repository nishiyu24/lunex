package com.nishiyu.lunex.gametest.compress;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.gametest.LunexGameTestMod;
import com.nishiyu.lunex.machine.compress.CompressBench;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * 圧縮マシンを試すための、開発用の物。見本の機械（電気と水）、見本を建てるコマンド（{@code /lunex_sample furnace}）と、試作（CM-0）のときの
 * 開発用ワールドの引き継ぎ。
 */
public final class CompressDemo {

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(LunexGameTestMod.MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(LunexGameTestMod.MODID);
    private static final DeferredRegister<BlockEntityType<?>> TYPES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, LunexGameTestMod.MODID);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, LunexGameTestMod.MODID);
    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS = DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, LunexGameTestMod.MODID);

    /** 電気と水を使う機械の見本。バニラにも Create にも、FE の機械がないため。 */
    public static final DeferredBlock<DemoMachineBlock> WASHER = BLOCKS.registerBlock("cm_washer", p -> new DemoMachineBlock(p, false), BlockBehaviour.Properties.of().strength(1.5f));
    public static final DeferredBlock<DemoMachineBlock> GENERATOR = BLOCKS.registerBlock("cm_generator", p -> new DemoMachineBlock(p, true), BlockBehaviour.Properties.of().strength(1.5f));

    private static final DeferredItem<BlockItem> WASHER_ITEM = ITEMS.registerSimpleBlockItem(WASHER), GENERATOR_ITEM = ITEMS.registerSimpleBlockItem(GENERATOR);

    static final Supplier<BlockEntityType<DemoMachineBlock.Entity>> DEMO_BE = TYPES.register("cm_demo", () -> BlockEntityType.Builder.of(DemoMachineBlock.Entity::new, WASHER.get(), GENERATOR.get()).build(null));

    static {
        TABS.register("compress_demo", () -> CreativeModeTab.builder()
                .title(Component.literal("Lunex 圧縮マシンの見本")).icon(() -> new ItemStack(ModRegistries.SIMPLE_MACHINE_ITEM.get()))
                .displayItems((p, out) -> {
                    out.accept(ModRegistries.SIMPLE_MACHINE_ITEM.get());
                    out.accept(ModRegistries.PROBE_BLOCK.get());
                    out.accept(WASHER_ITEM.get());
                    out.accept(GENERATOR_ITEM.get());
                }).build());
    }

    private CompressDemo() {
    }

    public static void register(IEventBus modBus) {
        aliases();
        for (DeferredRegister<?> r : List.of(BLOCKS, ITEMS, TYPES, TABS, ATTACHMENTS)) r.register(modBus);
        modBus.addListener(DemoMachineBlock::registerCapabilities);
        NeoForge.EVENT_BUS.addListener((ServerAboutToStartEvent e) -> adoptFiles(e.getServer()));
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> e.getDispatcher().register(Commands.literal("lunex_sample")
                .then(Commands.argument("name", StringArgumentType.word()).suggests((c, b) -> SharedSuggestionProvider.suggest(CompressSamples.NAMES, b)).executes(CompressDemo::sample))));
    }

    // ==========================================
    // 見本を建てる
    // ==========================================

    private static int sample(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer player = c.getSource().getPlayerOrException();
        CompressBench frame = nearest(player);
        List<String> problems = frame == null ? List.of("近くに、枠を出したシンプルマシンがありません") : CompressSamples.build(StringArgumentType.getString(c, "name"), frame);
        for (String p : problems) c.getSource().sendFailure(Component.literal(p));
        if (!problems.isEmpty()) return 0;
        c.getSource().sendSuccess(() -> Component.literal("見本を建てました").withStyle(ChatFormatting.GREEN), false);
        return 1;
    }

    private static CompressBench nearest(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        Stream.Builder<CompressBench> found = Stream.builder();
        for (ChunkPos c : ChunkPos.rangeClosed(player.chunkPosition(), 2).toList()) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(c.x, c.z);
            if (chunk != null) for (BlockEntity be : List.copyOf(chunk.getBlockEntities().values())) {
                CompressBench b = CompressBench.shown(be);
                if (b != null) found.add(b);
            }
        }
        return found.build().min(Comparator.comparingDouble(b -> b.pos().distSqr(player.blockPosition()))).orElse(null);
    }

    // ==========================================
    // 試作のときのワールド
    // ==========================================

    private static ResourceLocation old(String path) {
        return ResourceLocation.fromNamespaceAndPath(LunexGameTestMod.MODID, path);
    }

    private static void aliases() {
        BLOCKS.addAlias(old("cm_port"), ModRegistries.PROBE_BLOCK.getId());
        BLOCKS.addAlias(old("cm_frame"), ModRegistries.SIMPLE_MACHINE.getId());
        BLOCKS.addAlias(old("cm_machine"), ModRegistries.COMPRESSED_MACHINE.getId());
        BLOCKS.addAlias(old("cm_advanced"), ModRegistries.ADVANCED_MACHINE.getId());
        ITEMS.addAlias(old("cm_port"), ModRegistries.PROBE_BLOCK.getId());
        ITEMS.addAlias(old("cm_frame"), ModRegistries.SIMPLE_MACHINE_ITEM.getId());
        ITEMS.addAlias(old("cm_machine"), ModRegistries.COMPRESSED_MACHINE_ITEM.getId());
        ITEMS.addAlias(old("cm_advanced"), ModRegistries.ADVANCED_MACHINE_ITEM.getId());
        TYPES.addAlias(old("cm_port"), ModRegistries.PROBE_BE.getId());
        TYPES.addAlias(old("cm_frame"), ModRegistries.SIMPLE_MACHINE_BE.getId());
        TYPES.addAlias(old("cm_machine"), ModRegistries.COMPRESSED_MACHINE_BE.getId());
        TYPES.addAlias(old("cm_advanced"), ModRegistries.ADVANCED_MACHINE_BE.getId());
        ATTACHMENTS.addAlias(old("cm_bench"), ModRegistries.id("compress_bench"));
        ATTACHMENTS.addAlias(old("cm_port"), ModRegistries.id("compress_port"));
    }

    /** 試作がしまった元の構造を、今の置き場へ写す（前のファイルは、そのまま残す）。 */
    private static void adoptFiles(MinecraftServer server) {
        Path root = server.getWorldPath(LevelResource.ROOT), from = root.resolve("lunex_cm0"), to = root.resolve("lunex_compress/structures");
        if (!Files.isDirectory(from) || Files.exists(to)) return;
        try (Stream<Path> files = Files.list(from)) {
            Files.createDirectories(to);
            for (Path f : files.filter(Files::isRegularFile).toList()) Files.copy(f, to.resolve(f.getFileName()));
        } catch (IOException e) {
            Lunex.LOGGER.error("前の試作の構造を写せません: {}", from, e);
        }
    }
}
