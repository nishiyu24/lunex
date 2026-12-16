package com.nishiyu.lunex.bio.entity;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

import java.util.UUID;

public class MobFakePlayerContext {
    private final CustomBioMobEntity mob;
    private FakePlayer fakePlayer;
    private BlockPos currentMiningPos = null;
    private float miningProgress = 0.0f;

    private int lastSwingTick = 0;

    public MobFakePlayerContext(CustomBioMobEntity mob) {
        this.mob = mob;
    }

    /** モブごとに一定の FakePlayer プロファイル。 */
    public static GameProfile profileFor(UUID mobUuid) {
        UUID id = UUID.nameUUIDFromBytes(("lunex:biomob_fake_player:" + mobUuid).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return new GameProfile(id, "[Bot]" + mobUuid.toString().substring(0, 8));
    }

    public FakePlayer getFakePlayer() {
        if (mob.level() instanceof ServerLevel serverLevel) {
            if (this.fakePlayer == null) {
                // UUID と名前はモブの UUID から決定的に作る。毎回ランダムにすると、読み込みのたびに
                // FakePlayerFactory のキャッシュ（と PlayerList の進捗表）へ新しい項目が溜まり続ける（PB-4）
                GameProfile profile = profileFor(mob.getUUID());
                this.fakePlayer = FakePlayerFactory.get(serverLevel, profile);
            }
            this.fakePlayer.setPos(mob.getX(), mob.getY(), mob.getZ());
            // FakePlayer は tick されないため接地状態が更新されない。空中扱いだと採掘速度が 1/5 になる
            // （素手の原木 3 秒が 15 秒になり、途中で他の Goal に割り込まれて採掘が終わらなかった）
            this.fakePlayer.setOnGround(mob.onGround());
            this.fakePlayer.setYRot(mob.getYRot());
            this.fakePlayer.setXRot(mob.getXRot());
            this.fakePlayer.setYHeadRot(mob.getYHeadRot());

            this.fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, mob.getItemInHand(InteractionHand.MAIN_HAND));
            this.fakePlayer.setItemInHand(InteractionHand.OFF_HAND, mob.getItemInHand(InteractionHand.OFF_HAND));
            return this.fakePlayer;
        }
        return null;
    }

    public boolean tickMining(BlockPos pos) {
        if (mob.level().isClientSide) return false;

        FakePlayer player = this.getFakePlayer();
        if (player == null) return false;

        if (!pos.equals(this.currentMiningPos)) {
            if (this.currentMiningPos != null) {
                mob.level().destroyBlockProgress(mob.getId(), this.currentMiningPos, -1);
            }
            this.currentMiningPos = pos;
            this.miningProgress = 0.0f;
        }

        BlockState state = mob.level().getBlockState(pos);
        if (state.isAir()) {
            this.currentMiningPos = null;
            mob.level().destroyBlockProgress(mob.getId(), pos, -1);
            return true;
        }

        float destroySpeed = state.getDestroyProgress(player, mob.level(), pos) * mob.traitManager.getMiningSpeedMultiplier();
        this.miningProgress += destroySpeed;

        mob.level().destroyBlockProgress(mob.getId(), pos, (int) (this.miningProgress * 10.0F));

        if (mob.tickCount - this.lastSwingTick >= 4) {
            mob.swing(InteractionHand.MAIN_HAND, true);
            this.lastSwingTick = mob.tickCount;
        }

        if (mob.tickCount % 4 == 0) {
            net.minecraft.world.level.block.SoundType soundtype = state.getSoundType(mob.level(), pos, player);
            mob.playSound(soundtype.getHitSound(), (soundtype.getVolume() + 1.0F) / 8.0F, soundtype.getPitch() * 0.5F);
        }

        if (this.miningProgress >= 1.0f) {
            player.gameMode.destroyBlock(pos);
            mob.setItemInHand(InteractionHand.MAIN_HAND, player.getItemInHand(InteractionHand.MAIN_HAND));

            this.currentMiningPos = null;
            this.miningProgress = 0.0f;
            mob.level().destroyBlockProgress(mob.getId(), pos, -1);
            return true;
        }
        return false;
    }

    /** 採掘中の位置（していなければ null）。 */
    @org.jetbrains.annotations.Nullable
    public BlockPos miningPos() {
        return this.currentMiningPos;
    }

    /** 採掘の進み具合（0〜1）。 */
    public float miningProgress() {
        return this.miningProgress;
    }

    public void resetMining() {
        if (this.currentMiningPos != null && !mob.level().isClientSide) {
            mob.level().destroyBlockProgress(mob.getId(), this.currentMiningPos, -1);
            this.currentMiningPos = null;
        }
        this.miningProgress = 0.0f;
        this.lastSwingTick = 0;
    }
}