package com.nishiyu.lunex.machine.client.compress;

import com.google.common.collect.MapMaker;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.nishiyu.lunex.common.block.CompressedMachineBlock;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.compress.CompressBench;
import com.nishiyu.lunex.machine.compress.CompressRegion;
import com.nishiyu.lunex.machine.compress.CompressText;
import com.nishiyu.lunex.machine.compress.ProbePort;
import com.nishiyu.lunex.machine.compress.ProcessEngine;
import com.nishiyu.lunex.machine.compress.ProcessHolder;
import com.nishiyu.lunex.machine.compress.TrialWatch;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.Arrays;
import java.util.Map;

/** 圧縮マシンの、画面と描画の登録（{@code ClientModEvents} から呼ぶ）。 */
public final class CompressClient {

    private CompressClient() {
    }

    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers e) {
        e.registerBlockEntityRenderer(ModRegistries.COMPRESSED_MACHINE_BE.get(), c -> new MachineRenderer<>());
        e.registerBlockEntityRenderer(ModRegistries.ADVANCED_MACHINE_BE.get(), c -> new MachineRenderer<>());
    }

    public static void registerExtensions(RegisterClientExtensionsEvent e) {
        e.registerItem(new IClientItemExtensions() {
            private BlockEntityWithoutLevelRenderer renderer;

            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) renderer = new ItemRenderer();
                return renderer;
            }
        }, ModRegistries.COMPRESSED_MACHINE_ITEM.get(), ModRegistries.ADVANCED_MACHINE_ITEM.get());
    }

    public static void registerScreens(RegisterMenuScreensEvent e) {
        e.register(ModRegistries.TRIAL_VIEW_MENU.get(), TrialViewScreen::new);
        e.register(ModRegistries.ADVANCED_MACHINE_MENU.get(), AdvancedMachineScreen::new);
    }

    /** テクスチャーが変わったら、焼き直す。 */
    public static void registerReload(RegisterClientReloadListenersEvent e) {
        e.registerReloadListener((barrier, manager, p1, p2, background, game) -> barrier.wait(null).thenRunAsync(MiniMesh::clear, game));
    }

    public static void setup() {
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            MiniMesh.clear();
            LookCache.clear();
        });
        watch(NeoForge.EVENT_BUS);
        CompressPanel.register(NeoForge.EVENT_BUS);
        NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent e) -> {
            if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
            MiniMesh.flush();
            frames(e.getPoseStack(), e.getCamera().getPosition());
        });
    }

    /** 見るだけの、元の画面。札を出し、動かしたように見える操作を止める（サーバーも受け付けない）。画面の中だけで済むタブやページは動く。 */
    private static void watch(IEventBus bus) {
        bus.addListener((ScreenEvent.Render.Post e) -> {
            if (!(e.getScreen() instanceof AbstractContainerScreen<?> s) || !TrialWatch.shown(s.getMenu())) return;
            Component text = CompressText.VIEW_ONLY.with();
            Font font = Minecraft.getInstance().font;
            int x = Math.max(2, s.getGuiLeft()), y = Math.max(2, s.getGuiTop() - 14);
            e.getGuiGraphics().fill(x, y, x + font.width(text) + 6, y + 12, 0xE0204060);
            e.getGuiGraphics().drawString(font, text, x + 3, y + 2, 0xFFFFFF, false);
        });
        bus.addListener((ScreenEvent.MouseButtonPressed.Pre e) -> {
            if (overSlot(e.getScreen())) e.setCanceled(true);
        });
        bus.addListener((ScreenEvent.KeyPressed.Pre e) -> {
            if (!overSlot(e.getScreen())) return;
            InputConstants.Key key = InputConstants.getKey(e.getKeyCode(), e.getScanCode());
            Options o = Minecraft.getInstance().options;
            if (o.keyDrop.isActiveAndMatches(key) || o.keySwapOffhand.isActiveAndMatches(key) || Arrays.stream(o.keyHotbarSlots).anyMatch(k -> k.isActiveAndMatches(key))) e.setCanceled(true);
        });
        bus.addListener((ScreenEvent.Closing e) -> {
            if (e.getScreen() instanceof AbstractContainerScreen<?> s && TrialWatch.shown(s.getMenu())) TrialWatch.forget();
        });
    }

    private static boolean overSlot(Screen screen) {
        return screen instanceof AbstractContainerScreen<?> s && TrialWatch.shown(s.getMenu()) && s.getSlotUnderMouse() != null;
    }

    /** まだ作っていない間の、代わりの箱。 */
    private static void box(PoseStack pose, MultiBufferSource buffers) {
        LevelRenderer.renderLineBox(pose, buffers.getBuffer(RenderType.lines()), 0, 0, 0, 1, 1, 1, 0.6f, 0.8f, 1, 0.8f);
    }

    /** 枠の線。青は待っている、緑は試運転中。枠の面のプローブは、水色が入力、橙が出力。 */
    private static void frames(PoseStack pose, Vec3 eye) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        ChunkPos here = new ChunkPos(BlockPos.containing(eye));
        pose.pushPose();
        pose.translate(-eye.x, -eye.y, -eye.z);
        for (int x = -SEEN; x <= SEEN; x++) for (int z = -SEEN; z <= SEEN; z++) {
            LevelChunk chunk = mc.level.getChunkSource().getChunkNow(here.x + x, here.z + z);
            if (chunk != null) for (BlockEntity be : chunk.getBlockEntities().values()) {
                CompressBench bench = CompressBench.shown(be);
                if (bench != null) frame(pose, lines, bench);
            }
        }
        pose.popPose();
        buffers.endBatch(RenderType.lines());
    }

    /** 枠の線を描く、まわりのチャンクの数。 */
    private static final int SEEN = 6;

    private static void frame(PoseStack pose, VertexConsumer lines, CompressBench bench) {
        CompressRegion region = bench.region();
        boolean on = bench.shownRunning();
        LevelRenderer.renderLineBox(pose, lines, region.box().inflate(0.01), on ? 0.3f : 0.35f, on ? 1 : 0.7f, on ? 0.4f : 1, 1);
        for (ProbePort port : region.ports(bench.machine().getLevel())) {
            boolean in = port.isInput();
            LevelRenderer.renderLineBox(pose, lines, new AABB(port.pos()).inflate(0.02), in ? 0.3f : 1, in ? 0.85f : 0.6f, in ? 1 : 0.15f, 1);
        }
    }

    private static final class MachineRenderer<T extends BlockEntity & ProcessHolder> implements BlockEntityRenderer<T> {
        @Override
        public void render(T be, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
            MiniMesh mesh = MiniMesh.of(be.engine().look());
            pose.pushPose();
            turn(pose, be.getBlockState().getValue(CompressedMachineBlock.FACING));
            if (mesh == null) box(pose, buffers);
            else mesh.add(pose, be.getLevel() == null ? 1 : brightness(be.getLevel().dimensionType(), be.getLevel().getMaxLocalRawBrightness(be.getBlockPos())));
            pose.popPose();
        }

        @Override
        public int getViewDistance() {
            return 96;
        }
    }

    private static void turn(PoseStack pose, Direction facing) {
        pose.translate(0.5f, 0, 0.5f);
        pose.mulPose(Axis.YP.rotationDegrees(180 - facing.toYRot()));
        pose.translate(-0.5f, 0, -0.5f);
    }

    private static float brightness(DimensionType dim, int light) {
        return Math.max(0.12f, LightTexture.getBrightness(dim, light));
    }

    private record Held(String look, Direction facing) {
        static Held of(ItemStack s) {
            return new Held(ProcessEngine.lookOf(s), CompressedMachineBlock.turned(ProcessEngine.frontOf(s), Direction.NORTH)); // 北が、アイテムの絵の正面
        }
    }

    private static final Map<CustomData, Held> LOOKS = new MapMaker().weakKeys().makeMap();

    private static final class ItemRenderer extends BlockEntityWithoutLevelRenderer {
        ItemRenderer() {
            super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
        }

        @Override
        public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
            CustomData data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
            Held held = data == null ? null : LOOKS.computeIfAbsent(data, d -> Held.of(stack));
            MiniMesh mesh = held == null ? null : MiniMesh.of(held.look());
            if (mesh == null) {
                box(pose, buffers);
                return;
            }
            if (buffers instanceof MultiBufferSource.BufferSource source) source.endBatch();
            boolean gui = context == ItemDisplayContext.GUI || Minecraft.getInstance().level == null;
            turn(pose, held.facing()); // 呼ぶ側が、アイテムごとに pose を戻す
            mesh.draw(pose, gui ? 1 : brightness(Minecraft.getInstance().level.dimensionType(), Math.max(LightTexture.block(light), LightTexture.sky(light) - Minecraft.getInstance().level.getSkyDarken())));
        }
    }
}
