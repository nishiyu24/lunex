package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.LoadedChunks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 枠: 枠を出した SimpleMachine の背中の側に、1 マス空けて、左右の中央にそろえた 16×16×16（DESIGN_PLAN.md C2）。チャンクの境目とは関わりがなく、
 * 4 つのチャンクにまたがることがある。チャンクは別々に保存されるので、保存に付ける物はチャンクごとに分け（{@link #parts}）、入れ替えた結果は
 * まとめて残す（{@link FrameCommit}）。
 *
 * @param frame 枠を出した SimpleMachine。枠の外にあり、圧縮する物に入らない
 * @param origin 座標のいちばん小さい角
 */
public record CompressRegion(BlockPos frame, BlockPos origin, Vec3i size) {

    public static final int SIZE = 16;
    public static final int CELLS = SIZE * SIZE * SIZE;

    private static final Vec3i WHOLE = new Vec3i(SIZE, SIZE, SIZE);
    /** SimpleMachine と枠の間。隣に置いたケーブルや周辺機器が、枠に触れる物として断られないように、空けておく。 */
    private static final int GAP = 1;

    /** @param toward SimpleMachine の背中の向き */
    public static CompressRegion of(BlockPos frame, Direction toward) {
        Direction right = toward.getClockWise();
        BlockPos a = frame.relative(toward, GAP + 1).relative(right, 1 - SIZE / 2), b = a.relative(toward, SIZE - 1).relative(right, SIZE - 1);
        return new CompressRegion(frame.immutable(), new BlockPos(Math.min(a.getX(), b.getX()), frame.getY(), Math.min(a.getZ(), b.getZ())), WHOLE);
    }

    /** 枠が {@code origin} から始まるようにするには、背中が {@code toward} を向いた SimpleMachine を、どこに置けばよいか。 */
    static BlockPos frameFor(BlockPos origin, Direction toward) {
        return origin.subtract(of(BlockPos.ZERO, toward).origin);
    }

    /** 圧縮マシンを置く所: 枠の中で、枠を出した SimpleMachine にいちばん近い所。 */
    public BlockPos output() {
        return new BlockPos(Math.clamp(frame.getX(), origin.getX(), origin.getX() + size.getX() - 1), origin.getY(),
                Math.clamp(frame.getZ(), origin.getZ(), origin.getZ() + size.getZ() - 1));
    }

    // ---- 控え（保存するデータ）との対応

    static CompressRegion load(CompoundTag saved) {
        BlockPos origin = BlockPos.of(saved.getLong("Origin"));
        int[] s = saved.getIntArray("Size"); // 枠がいつも 1 つのチャンクだった頃の控えにはない
        return new CompressRegion(origin, origin, s.length == 3 ? new Vec3i(s[0], s[1], s[2]) : WHOLE);
    }

    void save(CompoundTag to) {
        to.putLong("Origin", origin.asLong());
        to.putIntArray("Size", new int[]{size.getX(), size.getY(), size.getZ()});
    }

    // ---- チャンク

    /** チャンクごとに分けた物。1 つから 4 つ。 */
    List<CompressRegion> parts() {
        List<CompressRegion> out = new ArrayList<>();
        BlockPos end = origin.offset(size);
        for (int x = origin.getX(); x < end.getX(); x = (x | 15) + 1) for (int z = origin.getZ(); z < end.getZ(); z = (z | 15) + 1) {
            BlockPos from = new BlockPos(x, origin.getY(), z);
            out.add(new CompressRegion(frame, from, new Vec3i(Math.min((x | 15) + 1, end.getX()) - x, size.getY(), Math.min((z | 15) + 1, end.getZ()) - z)));
        }
        return out;
    }

    /** まわり {@code around} マスまでを含むチャンク。 */
    List<ChunkPos> chunks(int around) {
        return ChunkPos.rangeClosed(new ChunkPos(origin.offset(-around, 0, -around)), new ChunkPos(origin.offset(size.getX() - 1 + around, 0, size.getZ() - 1 + around))).toList();
    }

    /** まわりの 1 マスまで、すぐに使えるか。 */
    boolean loaded(Level level) {
        return chunks(1).stream().allMatch(c -> LoadedChunks.isLoaded(level, c.x, c.z));
    }

    boolean touches(CompressRegion r) {
        return box().intersects(r.box());
    }

    // ---- マス

    int cells() {
        return size.getX() * size.getY() * size.getZ();
    }

    public BlockPos at(int index) {
        int row = size.getX(), floor = row * size.getZ();
        return origin.offset(index % row, index / floor, index % floor / row);
    }

    public BlockPos at(int x, int y, int z) {
        return origin.offset(x, y, z);
    }

    public int index(BlockPos p) {
        return ((p.getY() - origin.getY()) * size.getZ() + p.getZ() - origin.getZ()) * size.getX() + p.getX() - origin.getX();
    }

    public boolean contains(BlockPos p) {
        int x = p.getX() - origin.getX(), y = p.getY() - origin.getY(), z = p.getZ() - origin.getZ();
        return x >= 0 && y >= 0 && z >= 0 && x < size.getX() && y < size.getY() && z < size.getZ();
    }

    private BlockPos last() {
        return origin.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1);
    }

    BoundingBox bounds() {
        return BoundingBox.fromCorners(origin, last());
    }

    public AABB box() {
        return AABB.encapsulatingFullBlocks(origin, last());
    }

    void forEach(Consumer<BlockPos> action) {
        BlockPos.betweenClosed(origin, last()).forEach(action);
    }

    /** ポートになる、枠の面の Probe。 */
    public List<ProbePort> ports(Level level) {
        List<ProbePort> out = new ArrayList<>();
        for (BlockEntity be : blockEntities(level)) {
            if (!(be instanceof ProbeBlockEntity probe)) continue;
            ProbePort port = ProbePort.of(probe);
            if (port.facing(this) != null) out.add(port);
        }
        out.sort((a, b) -> Integer.compare(index(a.pos()), index(b.pos())));
        return out;
    }

    /** 枠の中のコンピューター。一緒に圧縮すると、AdvancedMachine になる。 */
    public List<SimpleMachineBlockEntity> computers(ServerLevel level) {
        List<SimpleMachineBlockEntity> out = new ArrayList<>();
        for (BlockEntity be : blockEntities(level)) if (be instanceof SimpleMachineBlockEntity m && be.getType() == ModRegistries.SIMPLE_MACHINE_BE.get()) out.add(m);
        return out;
    }

    List<BlockEntity> blockEntities(Level level) {
        List<BlockEntity> out = new ArrayList<>();
        for (ChunkPos c : chunks(0)) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(c.x, c.z);
            if (chunk != null) for (BlockEntity be : chunk.getBlockEntities().values()) if (contains(be.getBlockPos())) out.add(be);
        }
        return out;
    }

    public List<Entity> entities(ServerLevel level) {
        return level.getEntities((Entity) null, box(), e -> !(e instanceof Player));
    }

    /** 始める前に断る理由（C2・C4）。空なら始められる。 */
    public List<Component> problems(ServerLevel level) {
        List<Component> out = new ArrayList<>();
        List<ProbePort> ports = ports(level);
        if (ports.stream().allMatch(ProbePort::isInput)) out.add(CompressText.NO_OUTPUT.with());
        for (ProbePort port : ports) {
            if (port.givesPower() && !port.feedsPower(this)) out.add(CompressText.NO_SAMPLE.with(where(port.pos())));
        }
        if (computers(level).size() > 1) out.add(CompressText.ONE_COMPUTER.with());
        forEach(p -> {
            BlockState s = level.getBlockState(p);
            Component denied = s.isAir() ? null : denied(level, p, s);
            if (denied != null) out.add(denied);
        });
        out.addAll(links(level));
        for (Entity e : movers(level)) out.add(CompressText.MOVER_NEAR.with(e.getName()));
        for (Entity e : entities(level)) {
            out.add(e instanceof ItemEntity i ? CompressText.ITEM_INSIDE.with(i.getItem().getHoverName()) : CompressText.ENTITY_INSIDE.with(e.getName()));
        }
        return out;
    }

    /**
     * 枠の外と中をつなぐ物（C2）。まわりの 1 マスにあれば断る。Probe の正面も同じ。材料と電力は Probe がいくらでも出すので、試運転の間は、
     * 外とつなぐ必要がない。
     */
    List<Component> links(ServerLevel level) {
        List<Component> out = new ArrayList<>();
        // 角も調べる（Create の大きい歯車は、斜めにもつながる）
        BlockPos.betweenClosed(origin.offset(-1, -1, -1), origin.offset(size)).forEach(p -> {
            if (contains(p)) return;
            BlockState s = level.getBlockState(p);
            if (links(s)) out.add(CompressText.LINK.with(s.getBlock().getName(), where(p)));
        });
        return out;
    }

    /** 枠に触れそうな、動く構造物。ブロックを壊しながら進む物は、中のブロックを何度でも掘れてしまう。 */
    List<Entity> movers(ServerLevel level) {
        return level.getEntities((Entity) null, box().inflate(2), e -> e.getType().is(Compression.MOVERS) && !TrialBubble.hidden(e));
    }

    /** かまどの残り火を消す。残り火は、使った数に現れない燃料なので、燃えたまま測ると燃料が少なく見える。 */
    void extinguish(ServerLevel level) {
        forEach(p -> {
            if (!(level.getBlockEntity(p) instanceof AbstractFurnaceBlockEntity be) || !be.getBlockState().getOptionalValue(BlockStateProperties.LIT).orElse(false)) return;
            CompoundTag t = be.saveWithoutMetadata(level.registryAccess());
            t.putShort("BurnTime", (short) 0);
            be.loadWithComponents(t, level.registryAccess());
            level.setBlock(p, be.getBlockState().setValue(BlockStateProperties.LIT, false), Block.UPDATE_ALL);
        });
    }

    private @Nullable Component denied(ServerLevel level, BlockPos p, BlockState s) {
        if (s.is(Compression.DENIED)) return CompressText.DENIED.with(s.getBlock().getName(), where(p));
        BlockEntity be = s.hasBlockEntity() ? level.getBlockEntity(p) : null;
        if (be instanceof ProbeBlockEntity probe) {
            if (probe.getMasterPos() != null) return CompressText.MAINFRAME_PROBE.with(where(p));
            return ProbePort.of(probe).facing(this) == null ? CompressText.PROBE_INSIDE.with(where(p)) : null;
        }
        if (be instanceof SimpleMachineBlockEntity m && be.getType() == ModRegistries.SIMPLE_MACHINE_BE.get())
            return m.isMainframeMaster || m.getMasterPos() != null ? CompressText.MAINFRAME.with(where(p)) : null;
        return BuiltInRegistries.BLOCK.getKey(s.getBlock()).getNamespace().equals(Lunex.MODID) ? CompressText.OURS.with(s.getBlock().getName(), where(p)) : null;
    }

    /** 隣のブロックと、物や信号をやり取りしうるか。地面や壁や飾りは、しない。粘る物とピストンは、中のブロックを引き出しうる。 */
    private static boolean links(BlockState s) {
        return !s.isAir() && (s.hasBlockEntity() || !s.getFluidState().isEmpty() || s.isSignalSource() || s.isStickyBlock() || s.getBlock() instanceof PistonBaseBlock || CapabilityWall.offers(s.getBlock()));
    }

    private static String where(BlockPos p) {
        return p.toShortString();
    }
}
