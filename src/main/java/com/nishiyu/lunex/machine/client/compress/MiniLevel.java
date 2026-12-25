package com.nishiyu.lunex.machine.client.compress;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.machine.compress.CompressRegion;
import com.nishiyu.lunex.machine.compress.StructureSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.LevelTickAccess;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * 描くためだけの、小さなワールド（C9）。しまった構造の見た目だけを持ち、進まない。明るさはどこも最大で、場所の明るさは描くときに掛ける。
 * 座標は元の場所のまま（BE の NBT に、親の絶対の座標を書く MOD がある）。本物のクライアントのワールドではないので、
 * Flywheel などの一括描画には載らず、いつもの BE の描画が使われる。
 */
final class MiniLevel extends Level {

    final BlockPos origin;
    private final ClientLevel real;
    private final BlockState[] states = new BlockState[CompressRegion.CELLS];
    final Map<BlockPos, BlockEntity> entities = new HashMap<>();

    MiniLevel(CompoundTag look) {
        super(new ClientLevel.ClientLevelData(Difficulty.NORMAL, false, false), real().dimension(), real().registryAccess(), real().dimensionTypeRegistration(),
                real().getProfilerSupplier(), true, false, 0, 0);
        real = real();
        origin = BlockPos.of(look.getLong("Origin"));
        List<BlockState> palette = StructureSnapshot.palette(look, real.holderLookup(Registries.BLOCK));
        int[] cells = look.getIntArray("Cells");
        for (int i = 0; i < states.length; i++) states[i] = i < cells.length && cells[i] < palette.size() ? palette.get(cells[i]) : Blocks.AIR.defaultBlockState();
        for (Tag t : look.getList("BlockEntities", Tag.TAG_COMPOUND)) {
            CompoundTag e = (CompoundTag) t;
            int i = e.getInt("Cell");
            BlockPos p = origin.offset(i & 15, i >> 8, (i >> 4) & 15);
            if (!(states[i].getBlock() instanceof EntityBlock b)) continue;
            try {
                BlockEntity be = b.newBlockEntity(p, states[i]);
                if (be == null) continue;
                entities.put(p, be);
                be.setLevel(this);
                be.handleUpdateTag(e.getCompound("Nbt"), registryAccess());
            } catch (RuntimeException | LinkageError x) {
                Lunex.LOGGER.warn("Compress: the block entity of {} cannot be read in a look", states[i], x);
            }
        }
    }

    private static ClientLevel real() {
        return Minecraft.getInstance().level;
    }

    BlockState state(int x, int y, int z) {
        return states[y << 8 | z << 4 | x];
    }

    private boolean inside(BlockPos p) {
        int x = p.getX() - origin.getX(), y = p.getY() - origin.getY(), z = p.getZ() - origin.getZ();
        return ((x | y | z) & ~15) == 0;
    }

    @Override
    public BlockState getBlockState(BlockPos p) {
        return inside(p) ? state(p.getX() - origin.getX(), p.getY() - origin.getY(), p.getZ() - origin.getZ()) : Blocks.AIR.defaultBlockState();
    }

    @Override
    public FluidState getFluidState(BlockPos p) {
        return getBlockState(p).getFluidState();
    }

    @Override
    public @Nullable BlockEntity getBlockEntity(BlockPos p) {
        return entities.get(p);
    }

    @Override
    public ModelData getModelData(BlockPos p) {
        BlockEntity be = entities.get(p);
        return be == null ? ModelData.EMPTY : be.getModelData();
    }

    @Override
    public boolean setBlock(BlockPos pos, BlockState state, int flags, int recursion) {
        return false;
    }

    @Override
    public void setBlockEntity(BlockEntity be) {
    }

    @Override
    public void removeBlockEntity(BlockPos pos) {
    }

    @Override
    public void blockEntityChanged(BlockPos pos) {
    }

    @Override
    public boolean isLoaded(BlockPos pos) {
        return true;
    }

    // ---- 明るさと色

    @Override
    public int getBrightness(LightLayer type, BlockPos pos) {
        return 15;
    }

    @Override
    public int getRawBrightness(BlockPos pos, int darken) {
        return 15;
    }

    @Override
    public float getShade(Direction d, boolean shade) {
        return real.getShade(d, shade);
    }

    @Override
    public float getShade(float x, float y, float z, boolean shade) {
        return real.getShade(x, y, z, shade);
    }

    @Override
    public int getBlockTint(BlockPos pos, ColorResolver resolver) {
        return resolver.getColor(real.getBiome(pos).value(), pos.getX(), pos.getZ());
    }

    // ---- 借り物

    @Override
    public ChunkSource getChunkSource() {
        return real.getChunkSource();
    }

    @Override
    public RecipeManager getRecipeManager() {
        return real.getRecipeManager();
    }

    @Override
    public Scoreboard getScoreboard() {
        return real.getScoreboard();
    }

    @Override
    public TickRateManager tickRateManager() {
        return real.tickRateManager();
    }

    @Override
    public PotionBrewing potionBrewing() {
        return real.potionBrewing();
    }

    @Override
    public FeatureFlagSet enabledFeatures() {
        return real.enabledFeatures();
    }

    @Override
    public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) {
        return real.getUncachedNoiseBiome(x, y, z);
    }

    @Override
    public @Nullable MapItemSavedData getMapData(MapId id) {
        return real.getMapData(id);
    }

    // ---- 何もしない

    @Override
    public void sendBlockUpdated(BlockPos pos, BlockState old, BlockState now, int flags) {
    }

    @Override
    public void playSeededSound(@Nullable Player player, double x, double y, double z, Holder<SoundEvent> sound, SoundSource category, float volume, float pitch, long seed) {
    }

    @Override
    public void playSeededSound(@Nullable Player player, Entity entity, Holder<SoundEvent> sound, SoundSource category, float volume, float pitch, long seed) {
    }

    @Override
    public void levelEvent(@Nullable Player player, int type, BlockPos pos, int data) {
    }

    @Override
    public void gameEvent(Holder<GameEvent> event, Vec3 pos, GameEvent.Context context) {
    }

    @Override
    public void destroyBlockProgress(int breaker, BlockPos pos, int progress) {
    }

    @Override
    public void setMapData(MapId id, MapItemSavedData data) {
    }

    @Override
    public MapId getFreeMapId() {
        return new MapId(0);
    }

    @Override
    public String gatherChunkSourceStats() {
        return "";
    }

    @Override
    public LevelTickAccess<Block> getBlockTicks() {
        return BlackholeTickAccess.emptyLevelList();
    }

    @Override
    public LevelTickAccess<Fluid> getFluidTicks() {
        return BlackholeTickAccess.emptyLevelList();
    }

    @Override
    public @Nullable Entity getEntity(int id) {
        return null;
    }

    @Override
    public List<? extends Player> players() {
        return List.of();
    }

    @Override
    protected LevelEntityGetter<Entity> getEntities() {
        return NoEntities.INSTANCE;
    }

    @Override
    public void setDayTimeFraction(float f) {
    }

    @Override
    public float getDayTimeFraction() {
        return 0;
    }

    @Override
    public float getDayTimePerTick() {
        return -1;
    }

    @Override
    public void setDayTimePerTick(float f) {
    }

    private enum NoEntities implements LevelEntityGetter<Entity> {
        INSTANCE;

        @Override
        public @Nullable Entity get(int id) {
            return null;
        }

        @Override
        public @Nullable Entity get(UUID uuid) {
            return null;
        }

        @Override
        public Iterable<Entity> getAll() {
            return List.of();
        }

        @Override
        public <U extends Entity> void get(net.minecraft.world.level.entity.EntityTypeTest<Entity, U> test, net.minecraft.util.AbortableIterationConsumer<U> consumer) {
        }

        @Override
        public void get(AABB box, Consumer<Entity> consumer) {
        }

        @Override
        public <U extends Entity> void get(net.minecraft.world.level.entity.EntityTypeTest<Entity, U> test, AABB box, net.minecraft.util.AbortableIterationConsumer<U> consumer) {
        }
    }
}
