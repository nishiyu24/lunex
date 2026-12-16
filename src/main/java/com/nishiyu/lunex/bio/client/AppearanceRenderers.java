package com.nishiyu.lunex.bio.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.nishiyu.lunex.bio.AppearanceSpec;
import com.nishiyu.lunex.bio.ModAppearances;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 外観（{@link AppearanceSpec}）の描画の登録先（クライアント専用。COMPILATION_SPEC §10.5 PX-3）。
 * <p>
 * 外観 ID ごとに描画の生成関数を登録する。{@link CustomBioMobRenderer} はリソース再読込のたびに作り直され、
 * そのたびに登録済みの生成関数から描画を作る。描画が未登録、または生成関数が null を返した外観は既定の人型で描く。
 * 拡張 MOD はクライアントのセットアップ（レンダラ登録より前）で {@link #register} を呼ぶ。
 */
public final class AppearanceRenderers {

    private AppearanceRenderers() {
    }

    /** 1 体の描画。 */
    @FunctionalInterface
    public interface Renderer {
        void render(CustomBioMobEntity entity, float entityYaw, float partialTicks, PoseStack poseStack, MultiBufferSource buffer, int packedLight);
    }

    /** 描画の生成関数。描けない環境（任意依存の MOD が無いなど）では null を返す。 */
    @FunctionalInterface
    public interface Factory {
        @Nullable
        Renderer create(EntityRendererProvider.Context context, CustomBioMobRenderer owner);
    }

    private static final Map<ResourceLocation, Factory> FACTORIES = new LinkedHashMap<>();

    static {
        // Lunex 本体の外観（既定の人型は CustomBioMobRenderer 自身が描く）
        register(ModAppearances.ZOMBIE.getId(), CustomBioMobRenderer::zombieRenderer);
        register(ModAppearances.SKELETON.getId(), CustomBioMobRenderer::skeletonRenderer);
        register(ModAppearances.TURTLE.getId(), (context, owner) -> owner::renderTurtle);
        register(ModAppearances.GECKO.getId(), CustomBioMobRenderer::geckoRenderer);
    }

    /** 外観 ID に描画を登録する。同じ ID の二重登録は誤りとして拒否する。 */
    public static synchronized void register(ResourceLocation appearanceId, Factory factory) {
        if (FACTORIES.putIfAbsent(appearanceId, factory) != null) {
            throw new IllegalStateException("Appearance renderer already registered: " + appearanceId);
        }
    }

    /** 登録済みの外観と同じ描画を使う生成関数（拡張 MOD が既存の描画を流用するとき）。 */
    public static Factory sameAs(ResourceLocation existingAppearanceId) {
        return (context, owner) -> {
            Factory f;
            synchronized (AppearanceRenderers.class) {
                f = FACTORIES.get(existingAppearanceId);
            }
            return f == null ? null : f.create(context, owner);
        };
    }

    public static synchronized boolean isRegistered(ResourceLocation appearanceId) {
        return FACTORIES.containsKey(appearanceId);
    }

    /** 登録済みの生成関数から描画を作る（null を返したものは含めない）。 */
    static synchronized Map<ResourceLocation, Renderer> bake(EntityRendererProvider.Context context, CustomBioMobRenderer owner) {
        Map<ResourceLocation, Renderer> out = new LinkedHashMap<>();
        FACTORIES.forEach((id, factory) -> {
            Renderer r = factory.create(context, owner);
            if (r != null) out.put(id, r);
        });
        return out;
    }
}
