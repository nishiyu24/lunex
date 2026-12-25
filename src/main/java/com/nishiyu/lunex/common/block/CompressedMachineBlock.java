package com.nishiyu.lunex.common.block;

import com.nishiyu.lunex.machine.compress.ProcessEngine;
import com.nishiyu.lunex.machine.compress.ProcessHolder;
import com.nishiyu.lunex.network.OperationAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.fluids.FluidUtil;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** 圧縮マシン。{@code facing} が北なら、枠と同じ向き。手で置くと、枠を出した SimpleMachine のあった側が、置いた人の方を向く。 */
public class CompressedMachineBlock extends Block implements EntityBlock {

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;

    public CompressedMachineBlock(Properties p) {
        super(p);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        b.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(FACING, turned(ProcessEngine.frontOf(ctx.getItemInHand()), ctx.getHorizontalDirection().getOpposite()));
    }

    /** 中身は、ブロックが置かれた後に入る。配管と電線に、口ができたことを知らせる。 */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        connect(level, pos);
    }

    public static void connect(Level level, BlockPos pos) {
        if (level.isClientSide) return;
        BlockState state = level.getBlockState(pos);
        level.invalidateCapabilities(pos);
        state.updateNeighbourShapes(level, pos, Block.UPDATE_ALL);
        level.updateNeighborsAt(pos, state.getBlock());
    }

    /** 枠での面 {@code from} が、{@code to} を向く {@code facing}。 */
    public static Direction turned(Direction from, Direction to) {
        return Direction.from2DDataValue(Direction.NORTH.get2DDataValue() + to.get2DDataValue() - from.get2DDataValue() + 4);
    }

    /** 枠の向き → 今の向き。 */
    public static Rotation rotation(Direction facing) {
        return switch (facing) {
            case EAST -> Rotation.CLOCKWISE_90;
            case SOUTH -> Rotation.CLOCKWISE_180;
            case WEST -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    /** 今の面 → 枠での面。 */
    public static Direction local(BlockState state, Direction side) {
        return switch (rotation(state.getValue(FACING))) {
            case CLOCKWISE_90 -> Rotation.COUNTERCLOCKWISE_90.rotate(side);
            case CLOCKWISE_180 -> Rotation.CLOCKWISE_180.rotate(side);
            case COUNTERCLOCKWISE_90 -> Rotation.CLOCKWISE_90.rotate(side);
            default -> side;
        };
    }

    /** 枠での面 → 今の面。 */
    public static Direction world(BlockState state, Direction face) {
        return rotation(state.getValue(FACING)).rotate(face);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return true;
    }

    @Override
    protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
        return 1;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (level.isClientSide) return ItemInteractionResult.CONSUME;
        if (!(level.getBlockEntity(pos) instanceof ProcessHolder h) || !mayUse(level, pos, player)) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (h.engine().wants(stack)) player.setItemInHand(hand, h.engine().fill(stack.copy()));
        else if (!FluidUtil.interactWithFluidHandler(player, hand, h.engine().anyFluid())) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION; // バケツ
        player.displayClientMessage(h.engine().status(), true);
        return ItemInteractionResult.CONSUME;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(level.getBlockEntity(pos) instanceof ProcessHolder h) || !(player instanceof ServerPlayer p)) return InteractionResult.PASS;
        if (!OperationAccess.mayUseOrTell(level.getBlockEntity(pos), p)) return InteractionResult.CONSUME;
        if (p.isSecondaryUseActive()) p.gameMode.destroyBlock(pos); // 壊すのと同じ経路で取る（ほかの MOD の保護も、そのまま効く）
        else open(p, pos, h);
        return InteractionResult.CONSUME;
    }

    private static boolean mayUse(Level level, BlockPos pos, Player player) {
        return !(player instanceof ServerPlayer p) || OperationAccess.mayUse(level.getBlockEntity(pos), p);
    }

    /** 素手で右クリックしたとき。 */
    protected void open(ServerPlayer player, BlockPos pos, ProcessHolder h) {
        for (ItemStack s : h.engine().takeOutputs()) player.getInventory().placeItemBackInInventory(s);
        player.sendSystemMessage(h.engine().describe());
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos from, boolean moving) {
        super.neighborChanged(state, level, pos, block, from, moving);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof ProcessHolder h) h.engine().wake();
    }

    // ---- 壊しても、中身・工程・元の構造を失わない

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof ProcessHolder h && !h.engine().isTaken() ? List.of(h.toItem()) : List.of();
    }

    /** 人が壊したら、持ち物に直接入れる。空きがなければ落とす。1 つしかない物なので、クリエイティブでも、ブロックが物を落とさない設定でも失わない。 */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (player instanceof ServerPlayer && !(player instanceof FakePlayer) && level.getBlockEntity(pos) instanceof ProcessHolder h) {
            ItemStack item = h.toItem();
            h.engine().setTaken();
            if (player.getInventory().getFreeSlot() < 0 || !player.getInventory().add(item)) {
                ItemEntity drop = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.25, pos.getZ() + 0.5, item);
                drop.setDefaultPickUpDelay();
                level.addFreshEntity(drop);
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        return ItemStack.EMPTY; // 写しを作らせない（元の構造は 1 つしかない）
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CompressedMachineBlockEntity(pos, state);
    }

    @Override
    public @Nullable <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null : (l, p, s, be) -> {
            if (be instanceof ProcessHolder h) h.engine().serverTick();
        };
    }
}
