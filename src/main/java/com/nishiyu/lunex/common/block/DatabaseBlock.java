package com.nishiyu.lunex.common.block;

import com.nishiyu.lunex.common.registry.ModRegistries;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.item.WrenchItem;
import com.nishiyu.lunex.common.util.ItemMoves;
import com.nishiyu.lunex.machine.frame.IMainframePart;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;

public class DatabaseBlock extends Block implements EntityBlock {

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty UP = BlockStateProperties.UP;
    public static final BooleanProperty DOWN = BlockStateProperties.DOWN;
    public static final BooleanProperty NORTH = BlockStateProperties.NORTH;
    public static final BooleanProperty SOUTH = BlockStateProperties.SOUTH;
    public static final BooleanProperty EAST = BlockStateProperties.EAST;
    public static final BooleanProperty WEST = BlockStateProperties.WEST;
    public static final BooleanProperty ASSEMBLED = BooleanProperty.create("assembled");

    /** アイテムに持たせるデータの上限。アイテムのデータは、2 MiB（{@code NbtAccounter} の数え方）を超えるとクライアントが読めない。 */
    private static final int MAX_ITEM_DATA = 1_500_000;

    public DatabaseBlock(Properties properties) {
        super(properties);
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(UP, false).setValue(DOWN, false)
                .setValue(NORTH, false).setValue(SOUTH, false)
                .setValue(EAST, false).setValue(WEST, false)
                .setValue(ASSEMBLED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, UP, DOWN, NORTH, SOUTH, EAST, WEST, ASSEMBLED);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return this.defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(@NotNull BlockPos pos, @NotNull BlockState state) {
        return new DatabaseBlockEntity(pos, state);
    }

    // ★追加: 重複していた解体処理を共通メソッドとして切り出し
    private void triggerDisassembly(Level level, BlockPos pos) {
        if (level.isClientSide) return;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof IMainframePart part && part.getMasterPos() != null) {
            BlockEntity masterBe = level.getBlockEntity(part.getMasterPos());
            if (masterBe instanceof SimpleMachineBlockEntity master) {
                master.disassembleMainframe();
            }
        }
    }

    /** どう壊れても、解体で戻ってきた分も含めて、中身の入ったデータベースを落とす（爆発・{@code Machine.Dig} など）。 */
    @Override
    public void onRemove(@NotNull BlockState state, Level level, @NotNull BlockPos pos, @NotNull BlockState newState, boolean isMoving) {
        if (!level.isClientSide && state.getBlock() != newState.getBlock()) {
            triggerDisassembly(level, pos);
            if (level.getBlockEntity(pos) instanceof DatabaseBlockEntity db && !db.contentsHandled) dropWithContents(level, pos, db);
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }

    @Override
    public @NotNull BlockState playerWillDestroy(Level level, @NotNull BlockPos pos, @NotNull BlockState state, @NotNull Player player) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity instanceof DatabaseBlockEntity db) {
            if (!level.isClientSide) {
                // マスターの解体を先に行い、中身を受け取ってから落とす
                triggerDisassembly(level, pos);

                // レンチを持ってスニークで壊すと部品に分ける。中身があるときは分けない（中身の行き場がない）
                if (player.getMainHandItem().getItem() instanceof WrenchItem && player.isShiftKeyDown()) {
                    if (db.hasContents()) player.displayClientMessage(Component.translatable("message.lunex.database_not_empty"), true);
                    else takeApart(level, pos, db);
                }
                if (!db.contentsHandled) dropWithContents(level, pos, db);

                // クリエイティブでも確実に出現させ、バニラドロップを防ぐためにブロックを即座に消去する
                level.levelEvent(player, 2001, pos, Block.getId(state));
                level.removeBlock(pos, false);
                return state;
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    private static void takeApart(Level level, BlockPos pos, DatabaseBlockEntity db) {
        db.contentsHandled = true;
        for (int i = 0; i < db.upgradeHandler.getSlots(); i++) ItemMoves.drop(level, pos, db.upgradeHandler.getStackInSlot(i));
        ItemMoves.drop(level, pos, new ItemStack(ModRegistries.MACHINE_FRAME_ITEM.get()));
    }

    private void dropWithContents(Level level, BlockPos pos, DatabaseBlockEntity db) {
        db.contentsHandled = true;
        CompoundTag beTag = db.saveWithoutMetadata(level.registryAccess());
        if (beTag.sizeInBytes() > MAX_ITEM_DATA) {
            // 送れる大きさを超えると、近くのプレイヤーの接続が切れる。読めるアイテムは、チェストのようにそのまま落とす
            for (int i = 0; i < db.items().slots(); i++) ItemMoves.drop(level, pos, db.extractItem(i, Integer.MAX_VALUE, false));
            beTag = db.saveWithoutMetadata(level.registryAccess());
        }
        beTag.remove("MainframeMasterPos"); // 親機が見つからなかったとき。置き直した先では意味がない
        ItemStack stack = new ItemStack(this.asItem());
        BlockItem.setBlockEntityData(stack, db.getType(), beTag);

        ItemEntity itemEntity = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack);
        itemEntity.setDefaultPickUpDelay();
        level.addFreshEntity(itemEntity);
    }

    @Override
    protected @NotNull ItemInteractionResult useItemOn(@NotNull ItemStack stack, @NotNull BlockState state, Level level, @NotNull BlockPos pos, @NotNull Player player, @NotNull InteractionHand hand, @NotNull BlockHitResult hitResult) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof DatabaseBlockEntity db) {
            if (player.isShiftKeyDown() && stack.getItem() instanceof WrenchItem) {
                if (!level.isClientSide) {
                    level.removeBlock(pos, false); // 中身ごと落とすのは onRemove
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hitResult);
    }

    @Override
    public @NotNull InteractionResult useWithoutItem(@NotNull BlockState state, Level level, @NotNull BlockPos pos, @NotNull Player player, @NotNull BlockHitResult hit) {
        if (!level.isClientSide()) {
            BlockEntity be = level.getBlockEntity(pos);
            if (be instanceof com.nishiyu.lunex.machine.frame.IMainframePart part) {
                InteractionResult delegateResult = part.delegateToMaster(level, player, hit);
                if (delegateResult != null) {
                    return delegateResult;
                }
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide());
    }
}