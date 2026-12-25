package com.nishiyu.lunex.gametest.mixin;

import com.nishiyu.lunex.gametest.compress.CmBubble;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 試運転している枠の中と外が、互いを変えられず、互いの BE を見られないようにする。公開された仕組みで止められない、この 3 か所だけに割り込む。
 *
 * <p>どれも、メソッドの入り口で断るだけで、中身は書き換えない（ほかの MOD の割り込みと並べられる）。試運転している枠がなければ、すぐに抜ける。
 * 割り込めなかったときは、ゲームは止めずに、試運転だけを断る（{@link CmBubble#intact}）。
 */
@Mixin(Level.class)
abstract class LevelMixin {

    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"), cancellable = true)
    private void lunex_cm$setBlock(BlockPos pos, BlockState state, int flags, int recursion, CallbackInfoReturnable<Boolean> result) {
        if (CmBubble.stopsSet((Level) (Object) this, pos, state, recursion)) result.setReturnValue(false);
    }

    @Inject(method = "getBlockEntity", at = @At("HEAD"), cancellable = true)
    private void lunex_cm$getBlockEntity(BlockPos pos, CallbackInfoReturnable<BlockEntity> result) {
        if (CmBubble.stopsRead((Level) (Object) this, pos)) result.setReturnValue(null);
    }

    @Inject(method = "removeBlockEntity", at = @At("HEAD"), cancellable = true)
    private void lunex_cm$removeBlockEntity(BlockPos pos, CallbackInfo info) {
        if (CmBubble.stopsRemove((Level) (Object) this, pos)) info.cancel();
    }
}
