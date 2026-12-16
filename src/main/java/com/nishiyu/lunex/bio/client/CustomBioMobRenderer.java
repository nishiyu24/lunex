package com.nishiyu.lunex.bio.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.AppearanceSpec;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.AnimationUtils;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.CustomHeadLayer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.NotNull;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.RawAnimation;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoReplacedEntityRenderer;
import software.bernie.geckolib.util.GeckoLibUtil;

import java.util.Map;
import java.util.UUID;
import java.util.HashMap;

public class CustomBioMobRenderer extends MobRenderer<CustomBioMobEntity, HumanoidModel<CustomBioMobEntity>> {

    private static final ResourceLocation DEFAULT_TEXTURE = ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png");
    private static final ResourceLocation ZOMBIE_TEXTURE = ResourceLocation.withDefaultNamespace("textures/entity/zombie/zombie.png");
    private static final ResourceLocation SKELETON_TEXTURE = ResourceLocation.withDefaultNamespace("textures/entity/skeleton/skeleton.png");
    /** "turtle" 外観プリセット用の独立モデル（旧タートルボットのブロックモデルを移植）。 */
    public static final ModelResourceLocation TURTLE_MODEL = ModelResourceLocation.standalone(
            ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "entity/bio_turtle"));

    private final EntityRendererProvider.Context context;
    /** 外観 ID → 描画（{@link AppearanceRenderers} の登録から作る）。 */
    private final Map<ResourceLocation, AppearanceRenderers.Renderer> appearanceRenderers;

    public CustomBioMobRenderer(EntityRendererProvider.Context context) {
        super(context, new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER), false), 0.5f);
        this.context = context;

        this.appearanceRenderers = AppearanceRenderers.bake(context, this);

        this.addLayer(new HumanoidArmorLayer<>(this, new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)), new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)), context.getModelManager()));
        this.addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()));
        this.addLayer(new CustomHeadLayer<>(this, context.getModelSet(), context.getItemInHandRenderer()));

        // レンダラはリソース再読込のたびに作り直される。古い Context に結び付いた GeckoLib レンダラを捨てる（PB-4）
        if (ModList.get().isLoaded("geckolib")) GeckoRendererHelper.reset();
    }

    /** クライアントのワールドから外れた BioMob のアニメーション状態を解放する。 */
    public static void onEntityLeaveLevel(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide() && event.getEntity() instanceof CustomBioMobEntity mob && ModList.get().isLoaded("geckolib")) {
            GeckoRendererHelper.forget(mob.getUUID());
        }
    }

    @Override
    public void render(@NotNull CustomBioMobEntity entity, float entityYaw, float partialTicks, @NotNull PoseStack poseStack, @NotNull MultiBufferSource buffer, int packedLight) {
        // 外観の文字列（キー、または キー:変種）を宣言へ解決し、登録済みの描画へ渡す。未登録は既定の人型
        AppearanceSpec.Entry entry = AppearanceSpec.resolve(entity.getAppearance());
        AppearanceRenderers.Renderer renderer = entry == null ? null : this.appearanceRenderers.get(entry.id());
        if (renderer != null) {
            renderer.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
            return;
        }

        // ★追加: レンダリングの直前にモデルの腕のポーズ（採掘・食事など）を更新する
        updateModelPoses(entity, this.getModel());
        super.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
    }

    /**
     * 機械系 "turtle" プリセットの描画。移動・旋回はエンティティ自体の補間で表現し、
     * 採掘時はスイング（attackAnim）に合わせて前方へ小突く動きを加える。
     */
    static AppearanceRenderers.Renderer zombieRenderer(EntityRendererProvider.Context context, CustomBioMobRenderer owner) {
        return new ZombieRendererDelegate(context)::render;
    }

    static AppearanceRenderers.Renderer skeletonRenderer(EntityRendererProvider.Context context, CustomBioMobRenderer owner) {
        return new SkeletonRendererDelegate(context)::render;
    }

    /** GeckoLib のモデル（{@code gecko:<モデル名>}）。GeckoLib が無ければ描けない（既定の人型にする）。 */
    static AppearanceRenderers.Renderer geckoRenderer(EntityRendererProvider.Context context, CustomBioMobRenderer owner) {
        if (!ModList.get().isLoaded("geckolib")) return null;
        return (entity, yaw, pt, pose, buffer, light) -> GeckoRendererHelper.renderGeckoModel(context, entity, yaw, pt, pose, buffer, light);
    }

    void renderTurtle(CustomBioMobEntity entity, float entityYaw, float partialTicks, PoseStack poseStack, MultiBufferSource buffer, int packedLight) {
        BakedModel model = Minecraft.getInstance().getModelManager().getModel(TURTLE_MODEL);
        float bodyYaw = Mth.rotLerp(partialTicks, entity.yBodyRotO, entity.yBodyRot);
        float swing = entity.getAttackAnim(partialTicks);
        float scale = entity.getScale();

        poseStack.pushPose();
        poseStack.mulPose(Axis.YP.rotationDegrees(180.0F - bodyYaw));
        poseStack.translate(0.0, 0.0, -Mth.sin(swing * Mth.PI) * 0.12F);
        poseStack.scale(scale, scale, scale);
        poseStack.translate(-0.5, 0.0, -0.5);

        Minecraft.getInstance().getBlockRenderer().getModelRenderer().renderModel(
                poseStack.last(),
                buffer.getBuffer(RenderType.entityCutout(TextureAtlas.LOCATION_BLOCKS)),
                null,
                model,
                1.0F, 1.0F, 1.0F,
                packedLight,
                OverlayTexture.NO_OVERLAY,
                ModelData.EMPTY,
                RenderType.cutout()
        );
        poseStack.popPose();

        if (this.shouldShowName(entity)) {
            this.renderNameTag(entity, entity.getDisplayName(), poseStack, buffer, packedLight, partialTicks);
        }
    }

    // ★追加: エンティティのアイテム使用状態からモデルのポーズを決定する処理
    public static void updateModelPoses(CustomBioMobEntity entity, HumanoidModel<?> model) {
        model.rightArmPose = getArmPose(entity, InteractionHand.MAIN_HAND);
        model.leftArmPose = getArmPose(entity, InteractionHand.OFF_HAND);
        model.crouching = entity.isCrouching();
        model.riding = entity.isPassenger();
    }

    // ★追加: 左右の手に持っているアイテムから対応するモーション(食べる、弓、クロスボウ等)を算出する
    private static HumanoidModel.ArmPose getArmPose(CustomBioMobEntity entity, InteractionHand hand) {
        ItemStack itemstack = entity.getItemInHand(hand);
        if (itemstack.isEmpty()) {
            return HumanoidModel.ArmPose.EMPTY;
        }

        // アイテム使用中の場合のアニメーション処理
        if (entity.getUsedItemHand() == hand && entity.getUseItemRemainingTicks() > 0) {
            net.minecraft.world.item.UseAnim useanim = itemstack.getUseAnimation();
            if (useanim == net.minecraft.world.item.UseAnim.BLOCK) {
                return HumanoidModel.ArmPose.BLOCK;
            } else if (useanim == net.minecraft.world.item.UseAnim.BOW) {
                return HumanoidModel.ArmPose.BOW_AND_ARROW;
            } else if (useanim == net.minecraft.world.item.UseAnim.SPEAR) {
                return HumanoidModel.ArmPose.THROW_SPEAR;
            } else if (useanim == net.minecraft.world.item.UseAnim.CROSSBOW && hand == entity.getUsedItemHand()) {
                return HumanoidModel.ArmPose.CROSSBOW_CHARGE;
            } else if (useanim == net.minecraft.world.item.UseAnim.SPYGLASS) {
                return HumanoidModel.ArmPose.SPYGLASS;
            } else if (useanim == net.minecraft.world.item.UseAnim.TOOT_HORN) {
                return HumanoidModel.ArmPose.TOOT_HORN;
            } else if (useanim == net.minecraft.world.item.UseAnim.BRUSH) {
                return HumanoidModel.ArmPose.BRUSH;
            }
        } else if (!entity.swinging && itemstack.getItem() instanceof net.minecraft.world.item.CrossbowItem && net.minecraft.world.item.CrossbowItem.isCharged(itemstack)) {
            return HumanoidModel.ArmPose.CROSSBOW_HOLD;
        }

        // 通常のアイテム持ち・食事アニメーション等の標準ポーズ
        return HumanoidModel.ArmPose.ITEM;
    }

    @Override
    public @NotNull ResourceLocation getTextureLocation(@NotNull CustomBioMobEntity entity) {
        return com.nishiyu.lunex.common.util.SkinLoader.getSkinLocation(entity.getCustomSkinName());
    }

    private static class ZombieRendererDelegate extends MobRenderer<CustomBioMobEntity, HumanoidModel<CustomBioMobEntity>> {
        public ZombieRendererDelegate(EntityRendererProvider.Context context) {
            super(context, new BioZombieModel(context.bakeLayer(ModelLayers.ZOMBIE)), 0.5f);
            this.addLayer(new HumanoidArmorLayer<>(this, new HumanoidModel<>(context.bakeLayer(ModelLayers.ZOMBIE_INNER_ARMOR)), new HumanoidModel<>(context.bakeLayer(ModelLayers.ZOMBIE_OUTER_ARMOR)), context.getModelManager()));
            this.addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()));
            this.addLayer(new CustomHeadLayer<>(this, context.getModelSet(), context.getItemInHandRenderer()));
        }

        @Override
        public void render(@NotNull CustomBioMobEntity entity, float entityYaw, float partialTicks, @NotNull PoseStack poseStack, @NotNull MultiBufferSource buffer, int packedLight) {
            CustomBioMobRenderer.updateModelPoses(entity, this.getModel());
            super.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
        }

        @Override
        public @NotNull ResourceLocation getTextureLocation(@NotNull CustomBioMobEntity entity) {
            return ZOMBIE_TEXTURE;
        }
    }

    private static class SkeletonRendererDelegate extends MobRenderer<CustomBioMobEntity, HumanoidModel<CustomBioMobEntity>> {
        public SkeletonRendererDelegate(EntityRendererProvider.Context context) {
            super(context, new BioSkeletonModel(context.bakeLayer(ModelLayers.SKELETON)), 0.5f);
            this.addLayer(new HumanoidArmorLayer<>(this, new HumanoidModel<>(context.bakeLayer(ModelLayers.SKELETON_INNER_ARMOR)), new HumanoidModel<>(context.bakeLayer(ModelLayers.SKELETON_OUTER_ARMOR)), context.getModelManager()));
            this.addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()));
            this.addLayer(new CustomHeadLayer<>(this, context.getModelSet(), context.getItemInHandRenderer()));
        }

        @Override
        public void render(@NotNull CustomBioMobEntity entity, float entityYaw, float partialTicks, @NotNull PoseStack poseStack, @NotNull MultiBufferSource buffer, int packedLight) {
            CustomBioMobRenderer.updateModelPoses(entity, this.getModel());
            super.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
        }

        @Override
        public @NotNull ResourceLocation getTextureLocation(@NotNull CustomBioMobEntity entity) {
            return SKELETON_TEXTURE;
        }
    }

    private static class BioZombieModel extends HumanoidModel<CustomBioMobEntity> {
        public BioZombieModel(ModelPart root) {
            super(root);
        }

        @Override
        public void setupAnim(@NotNull CustomBioMobEntity entity, float limbSwing, float limbSwingAmount, float ageInTicks, float netHeadYaw, float headPitch) {
            super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
            AnimationUtils.animateZombieArms(this.leftArm, this.rightArm, true, this.attackTime, ageInTicks);
        }
    }

    private static class BioSkeletonModel extends HumanoidModel<CustomBioMobEntity> {
        public BioSkeletonModel(ModelPart root) {
            super(root);
        }

        @Override
        public void setupAnim(@NotNull CustomBioMobEntity entity, float limbSwing, float limbSwingAmount, float ageInTicks, float netHeadYaw, float headPitch) {
            super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
        }
    }

    public static class GeckoRendererHelper {

        // エンティティごとの状態キャッシュ。エンティティがワールドから外れたら forget で消す
        // （旧実装は WeakHashMap だったが、値が Entity を強参照していたため一度も解放されなかった）
        private static final Map<UUID, DummyAnimatable> ANIMATABLES = new HashMap<>();

        // ファイル名は決め打ち（.geo.json と .animation.json）に戻す
        private static final GeoModel<DummyAnimatable> DYNAMIC_MODEL = new GeoModel<>() {
            @Override
            public ResourceLocation getModelResource(DummyAnimatable animatable) {
                return ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "geo/" + animatable.currentModelName + ".geo.json");
            }

            @Override
            public ResourceLocation getTextureResource(DummyAnimatable animatable) {
                return ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "textures/entity/" + animatable.currentModelName + ".png");
            }

            @Override
            public ResourceLocation getAnimationResource(DummyAnimatable animatable) {
                return ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "animations/" + animatable.currentModelName + ".animation.json");
            }
        };

        private static DynamicGeckoRenderer RENDERER = null;

        static void reset() {
            RENDERER = null;
        }

        static void forget(UUID entityId) {
            ANIMATABLES.remove(entityId);
        }

        /** テスト・診断用: 保持しているアニメーション状態の数。 */
        public static int cachedAnimatables() {
            return ANIMATABLES.size();
        }

        public static void renderGeckoModel(EntityRendererProvider.Context context, CustomBioMobEntity entity, float entityYaw, float partialTicks, PoseStack poseStack, MultiBufferSource buffer, int packedLight) {

            DummyAnimatable animatable = ANIMATABLES.computeIfAbsent(entity.getUUID(), k -> new DummyAnimatable());

            String currentApp = entity.getAppearance();
            if (currentApp != null && currentApp.startsWith("gecko:")) {
                animatable.currentModelName = currentApp.substring(6);
            } else {
                animatable.currentModelName = "default";
            }

            animatable.entityRef = new java.lang.ref.WeakReference<>(entity);

            if (RENDERER == null) {
                RENDERER = new DynamicGeckoRenderer(context, DYNAMIC_MODEL, animatable);
            }

            RENDERER.setCurrentAnimatable(animatable);
            RENDERER.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
        }

        private static class DynamicGeckoRenderer extends GeoReplacedEntityRenderer<CustomBioMobEntity, DummyAnimatable> {
            private DummyAnimatable currentAnimatable;

            public DynamicGeckoRenderer(EntityRendererProvider.Context renderManager, GeoModel<DummyAnimatable> model, DummyAnimatable animatable) {
                super(renderManager, model, animatable);
            }

            public void setCurrentAnimatable(DummyAnimatable animatable) {
                this.currentAnimatable = animatable;
            }

            @Override
            public DummyAnimatable getAnimatable() {
                return this.currentAnimatable;
            }
        }

        public static class DummyAnimatable implements GeoAnimatable {
            private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
            public String currentModelName = "default";
            /** 描画中のエンティティ。弱参照にして、キャッシュがエンティティを生かし続けないようにする。 */
            private java.lang.ref.WeakReference<CustomBioMobEntity> entityRef = new java.lang.ref.WeakReference<>(null);

            @Override
            public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {

                // 移動・待機用コントローラー
                controllers.add(new AnimationController<>(this, "movement_controller", 5, state -> {
                    CustomBioMobEntity currentEntity = this.entityRef.get();
                    if (currentEntity == null) {
                        return state.setAndContinue(RawAnimation.begin().thenLoop("idle"));
                    }

                    String prefix = this.currentModelName.equals("default") ? "" : this.currentModelName + ":";

                    if (!currentEntity.isAlive()) {
                        return state.setAndContinue(RawAnimation.begin().thenPlayAndHold(prefix + "death"));
                    }

                    if (currentEntity.isPassenger()) {
                        return state.setAndContinue(RawAnimation.begin().thenLoop(prefix + "sit"));
                    }

                    if (currentEntity.isCrouching()) {
                        if (state.isMoving()) {
                            return state.setAndContinue(RawAnimation.begin().thenLoop(prefix + "sneak"));
                        }
                        return state.setAndContinue(RawAnimation.begin().thenLoop(prefix + "sneaking"));
                    }

                    if (currentEntity.isSprinting()) {
                        return state.setAndContinue(RawAnimation.begin().thenLoop(prefix + "run"));
                    }

                    if (state.isMoving()) {
                        return state.setAndContinue(RawAnimation.begin().thenLoop(prefix + "walk"));
                    }

                    return state.setAndContinue(RawAnimation.begin().thenLoop(prefix + "idle"));
                }));

                // アクション用コントローラー
                controllers.add(new AnimationController<>(this, "action_controller", 0, state -> {
                    CustomBioMobEntity currentEntity = this.entityRef.get();
                    if (currentEntity != null && currentEntity.swinging) {
                        String prefix = this.currentModelName.equals("default") ? "" : this.currentModelName + ":";
                        return state.setAndContinue(RawAnimation.begin().thenPlay(prefix + "combo_a1"));
                    }
                    return state.setAndContinue(RawAnimation.begin());
                }));
            }

            @Override
            public AnimatableInstanceCache getAnimatableInstanceCache() {
                return this.cache;
            }

            @Override
            public double getTick(Object entity) {
                if (entity instanceof CustomBioMobEntity mob) {
                    return mob.tickCount;
                }
                return 0;
            }
        }
    }
}