package com.nishiyu.lunex.bio.entity;

import com.nishiyu.lunex.common.registry.ModRegistries;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.grid.GridMath;
import com.nishiyu.lunex.bio.entity.grid.MobEnergyBuffer;
import com.nishiyu.lunex.bio.entity.grid.MobGridController;
import com.nishiyu.lunex.bio.entity.bt.BehaviorTreeRunner;
import com.nishiyu.lunex.bio.entity.bt.BrainMetrics;
import com.nishiyu.lunex.bio.entity.bt.MobBrain;
import com.nishiyu.lunex.bio.entity.bt.PathBudget;
import com.nishiyu.lunex.lua.EntityServerLuaVM;
import com.nishiyu.lunex.lua.ServerProgramData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.npc.VillagerTrades;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;

public class CustomBioMobEntity extends PathfinderMob implements Merchant {

    private static final EntityDataAccessor<String> SYNCED_TRAITS = SynchedEntityData.defineId(CustomBioMobEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> SYNCED_BEHAVIORS = SynchedEntityData.defineId(CustomBioMobEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> SYNCED_ABILITIES = SynchedEntityData.defineId(CustomBioMobEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> SYNCED_APPEARANCE = SynchedEntityData.defineId(CustomBioMobEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> SYNCED_ENERGY = SynchedEntityData.defineId(CustomBioMobEntity.class, EntityDataSerializers.INT);
    /** bit3: グリッドロック中, bit0-1: グリッド向き（2D データ値） */
    private static final EntityDataAccessor<Byte> SYNCED_GRID = SynchedEntityData.defineId(CustomBioMobEntity.class, EntityDataSerializers.BYTE);
    private static final byte GRID_LOCKED_BIT = 0x08;
    /** 木の実行中の枝（設定画面の表示用。{@link MobBrain#runningPath}）。 */
    private static final EntityDataAccessor<String> SYNCED_RUNNING_PATH = SynchedEntityData.defineId(CustomBioMobEntity.class, EntityDataSerializers.STRING);

    /** 特性の ID（{@code lunex:vitality}。宣言は {@code ModTraits}）。 */
    public final Set<ResourceLocation> traits = new LinkedHashSet<>();
    public final Set<String> abilities = new HashSet<>();
    /** ビヘイビアの ID（選択順。宣言は {@link ModBehaviors}）。 */
    public final List<ResourceLocation> behaviors = new ArrayList<>();

    public final MobTraitManager traitManager = new MobTraitManager(this);
    public final MobFakePlayerContext fakePlayerContext = new MobFakePlayerContext(this);
    /** Lua 制御時の稼働エネルギー（旧タートルの FE バッファ）。 */
    public final MobEnergyBuffer energy = new MobEnergyBuffer(this::onEnergyChanged);
    /** グリッドスナップ移動・旋回・採掘・設置（旧タートル機能）。 */
    public final MobGridController grid = new MobGridController(this);

    /**
     * ビヘイビアツリー（PT・決定 LM）。ビヘイビアの木と Lua の木（{@code mob.setTree}）を 1 本の木として動かし、
     * 黒板（{@link MobBrain#blackboard}）で行動の間の値を受け渡す。旧 {@code targetPos} / {@code targetEntity} / {@code aiBlackboard} を置き換える。
     */
    public final MobBrain brain = new MobBrain(this);
    /** Lunex Script の共有 AI（PE-5。{@code lunex_ai} の定義を載せたときだけ動く）。 */
    public final com.nishiyu.lunex.script.ai.MobAi ai = new com.nishiyu.lunex.script.ai.MobAi(this);

    public SimpleContainer inventory;
    public int inventorySize = 0;
    public EntityServerLuaVM vm = null;

    /** 保存時に Lua プログラムが動いていた。ワールド参加後の最初の tick で 1 回だけ再開する（決定 LI）。 */
    private boolean pendingAutoStart = false;

    public String workspaceId = "";
    public String programName = "";

    public int shearCooldown = 0;
    public boolean isSaddled = false;
    private Player tradingPlayer;
    private MerchantOffers offers;
    private String customSkinName = "default";

    public CustomBioMobEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.inventory = new SimpleContainer(Math.max(this.inventorySize, 0));
    }

    public static AttributeSupplier.Builder createBaseAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 10.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.25D)
                .add(Attributes.ARMOR, 0.0D)
                .add(Attributes.ATTACK_DAMAGE, 0.5D)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.0D)
                .add(Attributes.STEP_HEIGHT, 0.6D)
                .add(Attributes.SCALE, 1.0D);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.@NotNull Builder builder) {
        super.defineSynchedData(builder);
        builder.define(SYNCED_TRAITS, "");
        builder.define(SYNCED_BEHAVIORS, "");
        builder.define(SYNCED_ABILITIES, "");
        builder.define(SYNCED_APPEARANCE, "default");
        builder.define(SYNCED_ENERGY, 0);
        builder.define(SYNCED_GRID, (byte) 0);
        builder.define(SYNCED_RUNNING_PATH, "");
    }

    private void onEnergyChanged(int value) {
        if (!this.level().isClientSide) this.entityData.set(SYNCED_ENERGY, value);
    }

    /** クライアント UI でも参照できる同期済みエネルギー量。 */
    public int getSyncedEnergy() {
        return this.level().isClientSide ? this.entityData.get(SYNCED_ENERGY) : this.energy.getEnergyStored();
    }

    /** グリッド状態をクライアントへ同期する（{@link MobGridController} から呼ばれる）。 */
    public void onGridStateChanged() {
        if (this.level().isClientSide) return;
        byte value = (byte) (this.grid.getFacing().get2DDataValue() & 0x03);
        if (this.grid.isLocked()) value |= GRID_LOCKED_BIT;
        this.entityData.set(SYNCED_GRID, value);
    }

    /** グリッドロック中か（サーバー・クライアント共通）。 */
    public boolean isGridLocked() {
        return (this.entityData.get(SYNCED_GRID) & GRID_LOCKED_BIT) != 0;
    }

    /** 同期済みのグリッド向き。 */
    public net.minecraft.core.Direction getSyncedGridFacing() {
        return net.minecraft.core.Direction.from2DDataValue(this.entityData.get(SYNCED_GRID) & 0x03);
    }

    @Override
    protected boolean isImmobile() {
        // グリッドロック中は AI ゴール（MachineMove 含む）を停止し、位置は MobGridController が制御する
        return super.isImmobile() || this.isGridLocked();
    }

    public String getAppearance() {
        return this.entityData.get(SYNCED_APPEARANCE);
    }

    public void setAppearance(String newAppearance) {
        this.entityData.set(SYNCED_APPEARANCE, newAppearance);
    }

    public void syncDataToClient() {
        if (!this.level().isClientSide) {
            this.entityData.set(SYNCED_TRAITS, joinIds(this.traits));
            this.entityData.set(SYNCED_BEHAVIORS, joinIds(this.behaviors));
            this.entityData.set(SYNCED_ABILITIES, String.join(",", this.abilities));
        }
    }

    @Override
    public void onSyncedDataUpdated(@NotNull EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (this.level().isClientSide) {
            if (SYNCED_TRAITS.equals(key)) {
                this.traits.clear();
                String data = this.entityData.get(SYNCED_TRAITS);
                this.traits.addAll(parseIds(Arrays.asList(data.split(","))));
                this.traitManager.updateTraits(this.traits);
            } else if (SYNCED_BEHAVIORS.equals(key)) {
                this.behaviors.clear();
                String data = this.entityData.get(SYNCED_BEHAVIORS);
                this.behaviors.addAll(parseIds(Arrays.asList(data.split(","))));
            } else if (SYNCED_ABILITIES.equals(key)) {
                this.abilities.clear();
                String data = this.entityData.get(SYNCED_ABILITIES);
                if (!data.isEmpty()) this.abilities.addAll(Arrays.asList(data.split(",")));
            }
        }
    }

    private static String joinIds(Collection<ResourceLocation> ids) {
        StringJoiner j = new StringJoiner(",");
        for (ResourceLocation id : ids) j.add(id.toString());
        return j.toString();
    }

    /** ID 文字列の並びを読む。名前空間の無い旧形式（{@code vitality}）は {@code lunex:} として読む（決定 LK）。重複・空・不正は捨てる。 */
    static List<ResourceLocation> parseIds(Collection<String> raw) {
        List<ResourceLocation> out = new ArrayList<>();
        for (String s : raw) {
            ResourceLocation id = ModRegistries.parseId(s.trim());
            if (id != null && !out.contains(id)) out.add(id);
        }
        return out;
    }

    /** 木の実行中の枝が変わった（{@link MobBrain} から呼ばれる）。クライアントの設定画面へ同期する。 */
    public void onRunningPathChanged(String path) {
        if (!this.level().isClientSide) this.entityData.set(SYNCED_RUNNING_PATH, path.length() > 256 ? path.substring(0, 256) : path);
    }

    /** 設定画面へ同期している実行中の枝（サーバー・クライアント共通。256 文字まで。何も実行していなければ空）。 */
    public String getSyncedRunningPath() {
        return this.entityData.get(SYNCED_RUNNING_PATH);
    }

    public boolean hasTrait(ResourceLocation id) {
        return this.traits.contains(id);
    }

    /** 変身（shapeshifter）特性を持つか（外観の選択範囲に使う）。 */
    public boolean isShapeshifter() {
        return hasTrait(com.nishiyu.lunex.bio.entity.traits.ModTraits.SHAPESHIFTER.getId());
    }

    public void initializeMob(Collection<ResourceLocation> traits, List<String> abilities, List<ResourceLocation> behaviors,
                              int invSize, BioMobGenerator.MobStatus status) {
        this.traits.clear();
        this.abilities.clear();
        this.behaviors.clear();
        this.traits.addAll(traits);
        this.abilities.addAll(abilities);
        for (ResourceLocation b : behaviors) if (!this.behaviors.contains(b)) this.behaviors.add(b);

        this.traitManager.updateTraits(this.traits);
        this.traitManager.applyStatus(status);

        this.inventorySize = GridMath.inventorySize(invSize, this.isMechanical());
        this.inventory = new SimpleContainer(Math.max(this.inventorySize, 0));

        Objects.requireNonNull(this.getAttribute(Attributes.MAX_HEALTH)).setBaseValue(status.maxHealth());
        this.setHealth((float) status.maxHealth());
        Objects.requireNonNull(this.getAttribute(Attributes.ARMOR)).setBaseValue(status.armor());
        Objects.requireNonNull(this.getAttribute(Attributes.MOVEMENT_SPEED)).setBaseValue(status.speed());
        Objects.requireNonNull(this.getAttribute(Attributes.ATTACK_DAMAGE)).setBaseValue(status.attackDamage());
        Objects.requireNonNull(this.getAttribute(Attributes.SCALE)).setBaseValue(status.scale());
        Objects.requireNonNull(this.getAttribute(Attributes.STEP_HEIGHT)).setBaseValue(status.stepHeight());

        this.applyTraitAttributes();
        setupAI();
        syncDataToClient();
    }

    public void applyTraitAttributes() {
        if (this.getAttribute(Attributes.KNOCKBACK_RESISTANCE) != null) {
            Objects.requireNonNull(this.getAttribute(Attributes.KNOCKBACK_RESISTANCE)).setBaseValue(this.traitManager.getKnockbackResistance());
        }
    }

    private void setupAI() {
        if (this.level().isClientSide) return;
        this.goalSelector.removeAllGoals(goal -> true);
        this.targetSelector.removeAllGoals(goal -> true);

        if (this.isMechanical()) {
            if (this.vm == null) this.vm = new EntityServerLuaVM(this);
        }

        // Goal は水に浮く FloatGoal と、木を動かす BehaviorTreeRunner（唯一の移動・視線の Goal）の 2 つだけ（PT・決定 LM）
        this.goalSelector.addGoal(0, new net.minecraft.world.entity.ai.goal.FloatGoal(this));
        this.goalSelector.addGoal(1, new BehaviorTreeRunner(this.brain));
        this.brain.setBehaviors(this.behaviors);
    }

    /** 印刷されたモブは自然消滅しない（プレイヤーから離れても、放置時間が長くても残す）。 */
    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public boolean requiresCustomPersistence() {
        return true;
    }

    public boolean isMechanical() {
        return this.behaviors.contains(ModBehaviors.MECHANICAL.getId());
    }

    @Nullable
    @Override
    public LivingEntity getControllingPassenger() {
        if (this.isSaddled && this.getFirstPassenger() instanceof Player player) {
            return player;
        }
        return super.getControllingPassenger();
    }

    @Override
    public void travel(@NotNull Vec3 travelVector) {
        if (this.isAlive() && this.isVehicle() && this.getControllingPassenger() instanceof Player player) {
            this.setYRot(player.getYRot());
            this.yRotO = this.getYRot();
            this.setXRot(player.getXRot() * 0.5F);
            this.setRot(this.getYRot(), this.getXRot());
            this.yBodyRot = this.getYRot();
            this.yHeadRot = this.yBodyRot;
            float f = player.xxa * 0.5F;
            float f1 = player.zza;
            if (f1 <= 0.0F) {
                f1 *= 0.25F;
            }
            this.setSpeed((float) this.getAttributeValue(Attributes.MOVEMENT_SPEED));
            super.travel(new Vec3(f, travelVector.y, f1));
            return;
        }

        if (this.isAlive()) travelVector = this.traitManager.onTravel(travelVector);
        super.travel(travelVector);
    }

    @Override
    public void tick() {
        if (BrainMetrics.on && !this.level().isClientSide()) {
            long t0 = System.nanoTime();
            tickBody();
            BrainMetrics.mobTick(System.nanoTime() - t0);
        } else {
            tickBody();
        }
    }

    private void tickBody() {
        super.tick();

        if (this.level().isClientSide() && this.swinging) {
            this.updateSwingTime();
        }

        if (!this.level().isClientSide()) {
            if (this.shearCooldown > 0) this.shearCooldown--;
            int staggeredTick = this.tickCount + this.getId();

            this.traitManager.tick(staggeredTick);
            if (this.pendingAutoStart) {
                this.pendingAutoStart = false;
                this.autoStartProgram();
            }
            if (this.isMechanical() && this.vm != null) {
                this.vm.tick();
            }
            this.grid.tick();
            this.ai.tick();
        }
    }

    @Override
    public void remove(@NotNull RemovalReason reason) {
        if (!this.level().isClientSide) {
            // 待機中の Lua（mob.forward() 等）を解放する
            this.grid.release();
            this.shutdownVm();
            PathBudget.cancelAll(this);
            this.ai.onRemoved();
        }
        super.remove(reason);
    }

    /**
     * ワールドから外れた（除去・チャンクのアンロード・ディメンション移動）。VM・タイマー・待機中のメインスレッド呼び出しを止める（決定 LI）。
     * チャンクのアンロードは {@link #remove} を経由しないため、ここでも止める。
     */
    @Override
    public void onRemovedFromLevel() {
        super.onRemovedFromLevel();
        if (!this.level().isClientSide) {
            this.grid.release();
            this.shutdownVm();
            PathBudget.cancelAll(this);
            this.ai.onRemoved();
        }
    }

    private void shutdownVm() {
        EntityServerLuaVM v = this.vm;
        if (v != null && v.hasActiveThread()) v.shutdown();
    }

    /** 保存時に動いていたプログラムを再開する（ワールド参加後の最初の tick で 1 回だけ）。 */
    private void autoStartProgram() {
        if (!this.isMechanical() || this.vm == null || this.vm.isRunning || this.programName == null || this.programName.isEmpty()) return;
        try {
            String wsId = this.workspaceId != null && !this.workspaceId.isEmpty() ? this.workspaceId : "biomob_" + this.getUUID().toString().substring(0, 8);
            ServerProgramData.load(wsId);
            String code = ServerProgramData.getPrograms(wsId).get(this.programName);
            if (code != null && !code.isEmpty()) {
                this.vm.startCode(code, this.programName);
            } else {
                Lunex.LOGGER.warn("[BioMob] 自動再開するプログラム '{}' がワークスペース '{}' に見つかりません", this.programName, wsId);
            }
        } catch (Exception e) {
            Lunex.LOGGER.error("[BioMob] Auto-start failed", e);
        }
    }

    @Override
    public boolean causeFallDamage(float fallDistance, float multiplier, @NotNull DamageSource source) {
        multiplier *= this.traitManager.getFallDamageMultiplier();
        if (multiplier <= 0.0f) return false;

        if (this.traitManager.onFall(fallDistance)) return false;
        return super.causeFallDamage(fallDistance, multiplier, source);
    }

    @Override
    public boolean doHurtTarget(@NotNull net.minecraft.world.entity.Entity target) {
        var attr = this.getAttribute(Attributes.ATTACK_DAMAGE);
        double originalDamage = attr != null ? attr.getBaseValue() : 2.0;

        boolean flag = super.doHurtTarget(target);

        // スイングは木の葉（attack_melee など）が行う
        if (flag) this.traitManager.onAttack(target);
        return flag;
    }

    @Override
    public boolean hurt(@NotNull DamageSource source, float amount) {
        // 特性による被ダメージの補正・無効化（フック）
        Float adjusted = this.traitManager.applyIncomingDamage(source, amount * this.traitManager.getDamageTakenMultiplier());
        if (adjusted == null) return false;
        amount = adjusted;

        boolean wasHurt = super.hurt(source, amount);

        // 攻撃者への反撃・テレポート（フック）
        this.traitManager.afterHurt(source, wasHurt);

        // 木を見回りを待たずに起こす（PE-2。逃げる・反撃する枝への切り替え）
        if (wasHurt && !this.level().isClientSide()) {
            this.brain.post(new com.nishiyu.lunex.bio.entity.bt.MobEvent(com.nishiyu.lunex.bio.entity.bt.MobEvent.Kind.HURT,
                    this.tickCount, source.getEntity(), source.getMsgId()));
            this.ai.onHurt(amount, source);
        }

        // 実際にダメージが入ったときだけ通知する（無敵時間中に弾かれた呼び出し・窒息の毎 tick の判定では出さない）
        if (wasHurt && !this.level().isClientSide() && this.isMechanical() && this.vm != null) {
            String sourceName = source.getEntity() != null ? source.getEntity().getName().getString() : "unknown";
            com.nishiyu.lunex.api.LuaEvents.HURT.get().fire(this.vm, amount, sourceName);
        }
        return wasHurt;
    }

    @Nullable
    @Override
    public Player getTradingPlayer() {
        return this.tradingPlayer;
    }

    @Override
    public void setTradingPlayer(@Nullable Player player) {
        this.tradingPlayer = player;
    }

    @Override
    public @NotNull MerchantOffers getOffers() {
        if (this.offers == null) {
            this.offers = new MerchantOffers();
            this.generateRandomOffers();
        }
        return this.offers;
    }

    private void generateRandomOffers() {
        List<VillagerProfession> professions = BuiltInRegistries.VILLAGER_PROFESSION.stream().toList();
        if (professions.isEmpty()) return;
        VillagerProfession profession = professions.get(this.random.nextInt(professions.size()));
        var trades = VillagerTrades.TRADES.get(profession);
        if (trades != null) {
            for (int i = 1; i <= 5; i++) {
                var levelTrades = trades.get(i);
                if (levelTrades != null && levelTrades.length > 0) {
                    var trade = levelTrades[this.random.nextInt(levelTrades.length)];
                    var offer = trade.getOffer(this, this.random);
                    if (offer != null) this.offers.add(offer);
                }
            }
        }
    }

    @Override
    public void overrideOffers(@NotNull MerchantOffers offers) {
        this.offers = offers;
    }

    @Override
    public void notifyTrade(MerchantOffer offer) {
        offer.increaseUses();
        this.level().playSound(null, this.blockPosition(), SoundEvents.VILLAGER_YES, this.getSoundSource(), 1.0F, 1.0F);
    }

    @Override
    public void notifyTradeUpdated(@NotNull ItemStack stack) {
    }

    @Override
    public int getVillagerXp() {
        return 0;
    }

    @Override
    public void overrideXp(int xp) {
    }

    @Override
    public boolean showProgressBar() {
        return false;
    }

    @Override
    public @NotNull SoundEvent getNotifyTradeSound() {
        return SoundEvents.VILLAGER_YES;
    }

    @Override
    public boolean isClientSide() {
        return this.level().isClientSide;
    }

    public boolean hasTraits(Collection<ResourceLocation> requiredTraits) {
        return this.traits.containsAll(requiredTraits);
    }

    public boolean canSeeEntity(net.minecraft.world.entity.Entity entity) {
        if (entity == null) return false;
        double maxDist = this.traitManager.getSensingRangeMax();
        if (this.distanceToSqr(entity) > maxDist * maxDist) return false;
        if (this.traitManager.seesThroughWalls()) return true;
        return this.getSensing().hasLineOfSight(entity);
    }

    public double getSensingRange(double requestedRadius) {
        return Math.min(requestedRadius, this.traitManager.getSensingRangeMax());
    }

    public double getSafeSpeed(double requestedSpeed) {
        return Math.min(requestedSpeed, this.traitManager.getMaxMovementSpeed());
    }

    public double getSafeInteractRange(double requestedRange) {
        return Math.min(requestedRange, this.traitManager.getInteractRange());
    }

    public float getSafeHealAmount(float requestedAmount) {
        float maxHeal = this.getMaxHealth() * 0.25F;
        return Math.min(requestedAmount, maxHeal);
    }

    public float getSafeExplosionPower(float requestedPower) {
        return Math.min(requestedPower, 5.0F);
    }

    public boolean tickMining(BlockPos pos) {
        return this.fakePlayerContext.tickMining(pos);
    }

    @Override
    protected @NotNull InteractionResult mobInteract(@NotNull Player player, @NotNull InteractionHand hand) {
        if (!this.level().isClientSide()) {
            this.brain.post(new com.nishiyu.lunex.bio.entity.bt.MobEvent(com.nishiyu.lunex.bio.entity.bt.MobEvent.Kind.INTERACT,
                    this.tickCount, player, hand.name()));
            if (hand == InteractionHand.MAIN_HAND) this.ai.onClick(player);
        }
        InteractionResult result = MobInteractHandler.handleInteract(this, player, hand);
        if (result != InteractionResult.PASS) return result;
        return super.mobInteract(player, hand);
    }

    @Override
    public void die(@NotNull DamageSource cause) {
        if (!this.level().isClientSide) this.traitManager.onDeath(cause);
        super.die(cause);
    }

    @Override
    protected void dropCustomDeathLoot(@NotNull ServerLevel level, @NotNull DamageSource damageSource, boolean recentlyHit) {
        super.dropCustomDeathLoot(level, damageSource, recentlyHit);
        if (this.inventory != null) {
            for (int i = 0; i < this.inventory.getContainerSize(); i++) {
                if (!this.inventory.getItem(i).isEmpty()) this.spawnAtLocation(this.inventory.getItem(i));
            }
        }
    }

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("ShearCooldown", this.shearCooldown);
        tag.putBoolean("IsSaddled", this.isSaddled);

        ListTag traitsTag = new ListTag();
        for (ResourceLocation trait : traits) traitsTag.add(StringTag.valueOf(trait.toString()));
        tag.put("Traits", traitsTag);

        ListTag behaviorsTag = new ListTag();
        for (ResourceLocation behavior : behaviors) behaviorsTag.add(StringTag.valueOf(behavior.toString()));
        tag.put("Behaviors", behaviorsTag);

        ListTag abilitiesTag = new ListTag();
        for (String ability : abilities) abilitiesTag.add(StringTag.valueOf(ability));
        tag.put("Abilities", abilitiesTag);

        tag.putInt("InventorySize", this.inventorySize);
        if (this.inventorySize > 0) tag.put("Inventory", this.inventory.createTag(this.registryAccess()));

        if (this.workspaceId != null) tag.putString("WorkspaceId", this.workspaceId);
        if (this.programName != null) tag.putString("ProgramName", this.programName);

        tag.putString("Appearance", this.getAppearance());
        tag.putInt("Energy", this.energy.getEnergyStored());
        this.grid.save(tag);
        this.ai.save(tag);
        tag.putBoolean("WasRunning", (this.vm != null && this.vm.isRunning) || this.pendingAutoStart);
    }

    public void resetForProgram() {
        if (this.level().isClientSide) return;

        // 前のプログラムの木（SCRIPT 段）と黒板を消す。ビヘイビアの木（mechanical の目的地への移動など）は残す
        this.brain.clearScriptTree();
        this.brain.halt();
        this.brain.blackboard().clear();
        this.fakePlayerContext.resetMining();
        // 進行中のグリッド動作は中断するが、アンカー（ロック）は維持する（旧タートルと同じくその場に留まる）
        this.grid.abortActions();
        this.getNavigation().stop();
        this.setTarget(null);
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("ShearCooldown")) this.shearCooldown = tag.getInt("ShearCooldown");
        if (tag.contains("IsSaddled")) this.isSaddled = tag.getBoolean("IsSaddled");

        // 読み込みは何度呼ばれても同じ結果にする（追記すると重複する）
        this.traits.clear();
        this.behaviors.clear();
        this.abilities.clear();
        if (tag.contains("Traits")) {
            ListTag t = tag.getList("Traits", Tag.TAG_STRING);
            List<String> raw = new ArrayList<>();
            for (int i = 0; i < t.size(); i++) raw.add(t.getString(i));
            this.traits.addAll(parseIds(raw));
        }
        if (tag.contains("Behaviors")) {
            ListTag b = tag.getList("Behaviors", Tag.TAG_STRING);
            List<String> raw = new ArrayList<>();
            for (int i = 0; i < b.size(); i++) raw.add(b.getString(i));
            this.behaviors.addAll(parseIds(raw));
        }
        if (tag.contains("Abilities")) {
            ListTag a = tag.getList("Abilities", Tag.TAG_STRING);
            for (int i = 0; i < a.size(); i++) this.abilities.add(a.getString(i));
        }

        this.traitManager.updateTraits(this.traits);

        BioMobGenerator.MobStatus status = BioMobGenerator.calculateStatus(Collections.emptyMap(), this.traits);
        this.traitManager.applyStatus(status);

        this.applyTraitAttributes();

        int rawSize = tag.contains("InventorySize") ? tag.getInt("InventorySize") : this.inventorySize;
        this.inventorySize = GridMath.inventorySize(rawSize, this.isMechanical());
        this.inventory = new SimpleContainer(Math.max(this.inventorySize, 0));

        if (tag.contains("Inventory") && this.inventorySize > 0) {
            this.inventory.fromTag(tag.getList("Inventory", 10), this.registryAccess());
        }

        if (tag.contains("WorkspaceId")) this.workspaceId = tag.getString("WorkspaceId");
        if (tag.contains("ProgramName")) this.programName = tag.getString("ProgramName");

        if (tag.contains("Appearance")) this.setAppearance(tag.getString("Appearance"));
        this.energy.setStored(tag.getInt("Energy"));
        this.grid.load(tag);
        this.ai.load(tag);

        setupAI();
        syncDataToClient();

        // VM の再開は読み込み処理中ではなく、ワールドに参加した後の最初の tick で行う（決定 LI）
        this.pendingAutoStart = !this.level().isClientSide && tag.getBoolean("WasRunning")
                && this.isMechanical() && this.programName != null && !this.programName.isEmpty();
    }

    public String getCustomSkinName() {
        return this.customSkinName;
    }

    public void setCustomSkinName(String skinName) {
        this.customSkinName = skinName;
    }

    public FakePlayer getFakePlayer() {
        return this.fakePlayerContext.getFakePlayer();
    }

    public void startConsumingItem(InteractionHand hand) {
        ItemStack stack = this.getItemInHand(hand);
        if (!stack.isEmpty()) {
            this.startUsingItem(hand);
        }
    }
}