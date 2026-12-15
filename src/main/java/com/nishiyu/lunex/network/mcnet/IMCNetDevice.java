package com.nishiyu.lunex.network.mcnet;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public interface IMCNetDevice {
    /**
     * ネットワーク上でアクティブかどうかを返します。
     * デフォルトは true ですが、ProbeBlockEntity のように条件がある場合はオーバーライドします。
     */
    default boolean isNetworkActive() {
        return true;
    }

    /**
     * ネットワーク・クライアントへブロックのデータを同期（更新）します。
     * 各BlockEntityで重複していた処理をここに集約しています。
     */
    default void sync() {
        if (this instanceof BlockEntity be) {
            if (be.getLevel() != null && !be.getLevel().isClientSide()) {
                be.getLevel().sendBlockUpdated(be.getBlockPos(), be.getBlockState(), be.getBlockState(), 2);
            }
        }
    }

    /**
     * デバイスの種類（タイプ名）を返します。
     * DHCPサーバー等で登録する際に使用されます。
     */
    default String getDeviceType() {
        return "default";
    }

    public interface IMCNetBlock {

        /**
         * ブロックが設置されたときのネットワーク更新処理
         */
        default void updateNetworkOnPlace(BlockState state, Level level, BlockPos pos, BlockState oldState) {
            if (!state.is(oldState.getBlock())) {
                MCNetUtil.triggerNetworkUpdate(level, pos);
            }
        }

        /**
         * ブロックが破壊・撤去されたときのネットワーク更新処理
         */
        default void updateNetworkOnRemove(BlockState state, Level level, BlockPos pos, BlockState newState) {
            if (!state.is(newState.getBlock())) {
                MCNetUtil.triggerNetworkUpdate(level, pos);
            }
        }
    }
}