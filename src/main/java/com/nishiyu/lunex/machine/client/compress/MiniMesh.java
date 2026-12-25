package com.nishiyu.lunex.machine.client.compress;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.nishiyu.lunex.Lunex;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1 つの見た目の、焼いた頂点（C9）。ブロックのモデル・液体・BE（チェストや歯車）の描画を 1 度だけ呼んで GPU に置き、後は描くだけにする。
 * 同じ見た目の機械は、同じ物を使う。
 */
final class MiniMesh {

    private record Layer(RenderType type, VertexBuffer buffer) {
    }

    /** 見た目の番号 → 焼いた物。 */
    private static final Map<String, MiniMesh> ALL = new HashMap<>();
    private static long builtAt;
    /** 計測のため: 前に読んでからの、描いた数と時間（ナノ秒）。 */
    static long draws, nanos;

    private final List<Layer> layers = new ArrayList<>();
    long vertices, bytes, buildNanos;

    /** 1 フレームに 1 つだけ作る（たくさん見えたときに、止まらないように）。まだ作っていないか、見た目が届いていなければ {@code null}。 */
    static @Nullable MiniMesh of(String id) {
        MiniMesh m = ALL.get(id);
        if (m != null || id.isEmpty() || Minecraft.getInstance().level == null) return m;
        CompoundTag look = LookCache.get(id);
        if (look == null || look.isEmpty()) return null;
        long frame = Minecraft.getInstance().getFrameTimeNs() ^ Minecraft.getInstance().level.getGameTime();
        if (frame == builtAt) return null;
        builtAt = frame;
        m = new MiniMesh();
        ALL.put(id, m);
        long start = System.nanoTime();
        try {
            m.build(new MiniLevel(look));
        } catch (RuntimeException | LinkageError e) {
            Lunex.LOGGER.error("Compress: a look cannot be built", e);
        }
        m.buildNanos = System.nanoTime() - start;
        Lunex.LOGGER.debug("Compress: built a look ({} layers, {} vertices, {} KB, {} ms)", m.layers.size(), m.vertices, m.bytes / 1024, m.buildNanos / 1_000_000);
        return m;
    }

    static int count() {
        return ALL.size();
    }

    static long totalBytes() {
        return ALL.values().stream().mapToLong(m -> m.bytes).sum();
    }

    static void clear() {
        QUEUE.clear();
        for (MiniMesh m : ALL.values()) for (Layer l : m.layers) l.buffer.close();
        ALL.clear();
    }

    private void build(MiniLevel level) {
        Map<RenderType, ByteBufferBuilder> memory = new LinkedHashMap<>();
        Map<RenderType, BufferBuilder> builders = new LinkedHashMap<>();
        java.util.function.Function<RenderType, VertexConsumer> to = type -> builders.computeIfAbsent(type, t -> {
            ByteBufferBuilder b = new ByteBufferBuilder(1 << 16);
            memory.put(t, b);
            return new BufferBuilder(b, t.mode(), t.format());
        });
        try {
            blocks(level, to);
            blockEntities(level, to);
            for (Map.Entry<RenderType, BufferBuilder> e : builders.entrySet()) {
                MeshData mesh = e.getValue().build();
                if (mesh == null) continue;
                vertices += mesh.drawState().vertexCount();
                bytes += (long) mesh.drawState().vertexCount() * e.getKey().format().getVertexSize();
                VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
                buffer.bind();
                buffer.upload(mesh);
                VertexBuffer.unbind();
                layers.add(new Layer(e.getKey(), buffer));
            }
        } finally {
            memory.values().forEach(ByteBufferBuilder::close);
        }
    }

    private static void blocks(MiniLevel level, java.util.function.Function<RenderType, VertexConsumer> to) {
        BlockRenderDispatcher dispatcher = Minecraft.getInstance().getBlockRenderer();
        RandomSource random = RandomSource.create();
        PoseStack pose = new PoseStack();
        for (BlockPos p : BlockPos.betweenClosed(level.origin, level.origin.offset(15, 15, 15))) {
            BlockState s = level.getBlockState(p);
            if (s.isAir()) continue;
            int x = p.getX() - level.origin.getX(), y = p.getY() - level.origin.getY(), z = p.getZ() - level.origin.getZ();
            try {
                FluidState fluid = s.getFluidState();
                if (!fluid.isEmpty()) {
                    // 液体の頂点は、16 で割った余りの座標で出てくる
                    VertexConsumer moved = new Moved(to.apply(ItemBlockRenderTypes.getRenderLayer(fluid)), x - (p.getX() & 15), y - (p.getY() & 15), z - (p.getZ() & 15));
                    dispatcher.renderLiquid(p, level, moved, s, fluid);
                }
                if (s.getRenderShape() != RenderShape.MODEL) continue;
                var model = dispatcher.getBlockModel(s);
                ModelData data = model.getModelData(level, p, s, level.getModelData(p));
                random.setSeed(s.getSeed(p));
                for (RenderType type : model.getRenderTypes(s, random, data)) {
                    pose.pushPose();
                    pose.translate(x, y, z);
                    dispatcher.renderBatched(s, p, level, pose, to.apply(type), true, random, data, type);
                    pose.popPose();
                }
            } catch (RuntimeException | LinkageError e) {
                Lunex.LOGGER.warn("Compress: {} cannot be drawn in a look", s, e);
            }
        }
    }

    private static void blockEntities(MiniLevel level, java.util.function.Function<RenderType, VertexConsumer> to) {
        for (BlockEntity be : level.entities.values()) {
            BlockPos p = be.getBlockPos().subtract(level.origin);
            PoseStack pose = new PoseStack();
            pose.translate(p.getX(), p.getY(), p.getZ());
            try {
                render(be, pose, to);
            } catch (RuntimeException | LinkageError e) {
                Lunex.LOGGER.warn("Compress: the block entity of {} cannot be drawn in a look", be.getBlockState(), e);
            }
        }
    }

    private static <T extends BlockEntity> void render(T be, PoseStack pose, java.util.function.Function<RenderType, VertexConsumer> to) {
        BlockEntityRenderer<T> renderer = Minecraft.getInstance().getBlockEntityRenderDispatcher().getRenderer(be);
        if (renderer != null) renderer.render(be, 0, pose, to::apply, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
    }

    private record Piece(VertexBuffer buffer, Matrix4f pose, float brightness) {
    }

    /** このフレームで描く分。描画の設定（シェーダー・テクスチャー）を切り替えるのが重いので、種類ごとにまとめる。 */
    private static final Map<RenderType, List<Piece>> QUEUE = new LinkedHashMap<>();

    /** {@code pose} の (0,0,0)〜(1,1,1) に収めて、{@link #flush} で描く。 */
    void add(PoseStack pose, float brightness) {
        Matrix4f at = new Matrix4f(pose.last().pose()).scale(1 / 16f);
        for (Layer l : layers) QUEUE.computeIfAbsent(l.type, t -> new ArrayList<>()).add(new Piece(l.buffer, at, brightness));
        draws++;
    }

    /** ためた分を描く。設定は種類ごとに 1 度、置き場所と明るさだけを 1 つずつ変える。 */
    static void flush() {
        if (draws == 0 && QUEUE.isEmpty()) return;
        long start = System.nanoTime();
        flush(false);
        flush(true); // 透ける物は後で
        nanos += System.nanoTime() - start;
    }

    private static void flush(boolean sorted) {
        QUEUE.forEach((type, pieces) -> {
            if (pieces.isEmpty() || type.sortOnUpload() != sorted) return;
            type.setupRenderState();
            ShaderInstance shader = RenderSystem.getShader();
            shader.setDefaultUniforms(type.mode(), RenderSystem.getModelViewMatrix(), RenderSystem.getProjectionMatrix(), Minecraft.getInstance().getWindow());
            shader.apply();
            Matrix4f view = new Matrix4f();
            for (Piece p : pieces) {
                if (shader.MODEL_VIEW_MATRIX != null) {
                    shader.MODEL_VIEW_MATRIX.set(view.set(RenderSystem.getModelViewMatrix()).mul(p.pose));
                    shader.MODEL_VIEW_MATRIX.upload();
                }
                if (shader.COLOR_MODULATOR != null) {
                    shader.COLOR_MODULATOR.set(p.brightness, p.brightness, p.brightness, 1f);
                    shader.COLOR_MODULATOR.upload();
                }
                p.buffer.bind();
                p.buffer.draw();
            }
            shader.clear();
            VertexBuffer.unbind();
            type.clearRenderState();
            pieces.clear();
        });
    }

    /** アイテムのように、その場で描く。 */
    void draw(PoseStack pose, float brightness) {
        flush(); // ほかの機械の分が残っていれば、先に描く
        add(pose, brightness);
        flush();
    }

    /** 座標をずらして渡す。 */
    private record Moved(VertexConsumer to, float dx, float dy, float dz) implements VertexConsumer {

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            to.addVertex(x + dx, y + dy, z + dz);
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            to.setColor(r, g, b, a);
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            to.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            to.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            to.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            to.setNormal(x, y, z);
            return this;
        }
    }
}
