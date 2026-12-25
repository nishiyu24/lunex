package com.nishiyu.lunex.gametest.compress;

import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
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
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 枠: 枠を出した SimpleMachine の裏側の、隣のチャンク。SimpleMachine の高さから 16×16×16（DESIGN_PLAN.md C2）。1 つのチャンクに
 * 収めるので、元の構造と、置き換えた後の 1 ブロックが、同じ保存に入る。枠を出した SimpleMachine は枠の外にあり、圧縮する物に入らない。
 */
public record CmRegion(BlockPos frame, BlockPos origin) {

    public static final int SIZE = 16;
    public static final int CELLS = SIZE * SIZE * SIZE;

    public static CmRegion of(BlockPos frame, Direction toward) {
        ChunkPos c = new ChunkPos(frame.relative(toward, SIZE));
        return new CmRegion(frame.immutable(), new BlockPos(c.getMinBlockX(), frame.getY(), c.getMinBlockZ()));
    }

    /** 圧縮マシンを置く所: 枠の中で、枠を出した SimpleMachine にいちばん近い所。枠の外に置くと、元の構造とは別のチャンクの保存に入ってしまう。 */
    public BlockPos output() {
        return new BlockPos(Math.clamp(frame.getX(), origin.getX(), origin.getX() + SIZE - 1), origin.getY(),
                Math.clamp(frame.getZ(), origin.getZ(), origin.getZ() + SIZE - 1));
    }

    public BlockPos at(int index) {
        return origin.offset(index & 15, index >> 8, (index >> 4) & 15);
    }

    public BlockPos at(int x, int y, int z) {
        return origin.offset(x, y, z);
    }

    public int index(BlockPos p) {
        return (p.getY() - origin.getY()) << 8 | (p.getZ() - origin.getZ()) << 4 | (p.getX() - origin.getX());
    }

    public boolean contains(BlockPos p) {
        int x = p.getX() - origin.getX(), y = p.getY() - origin.getY(), z = p.getZ() - origin.getZ();
        return x >= 0 && y >= 0 && z >= 0 && x < SIZE && y < SIZE && z < SIZE;
    }

    public AABB box() {
        return AABB.encapsulatingFullBlocks(origin, origin.offset(SIZE - 1, SIZE - 1, SIZE - 1));
    }

    void forEach(Consumer<BlockPos> action) {
        BlockPos.betweenClosed(origin, origin.offset(SIZE - 1, SIZE - 1, SIZE - 1)).forEach(action);
    }

    /** ポートになる、枠の面の Probe。 */
    public List<CmPort> ports(Level level) {
        List<CmPort> out = new ArrayList<>();
        for (BlockEntity be : entitiesIn(level)) {
            if (!(be instanceof ProbeBlockEntity probe)) continue;
            CmPort port = CmPort.of(probe);
            if (port.facing(this) != null) out.add(port);
        }
        out.sort((a, b) -> Integer.compare(index(a.pos()), index(b.pos())));
        return out;
    }

    /** 枠の中のコンピューター。一緒に圧縮すると、AdvancedMachine になる。 */
    public List<SimpleMachineBlockEntity> computers(ServerLevel level) {
        List<SimpleMachineBlockEntity> out = new ArrayList<>();
        for (BlockEntity be : entitiesIn(level)) if (be instanceof SimpleMachineBlockEntity m && be.getType() == ModRegistries.SIMPLE_MACHINE_BE.get()) out.add(m);
        return out;
    }

    private List<BlockEntity> entitiesIn(Level level) {
        return level.getChunkAt(origin).getBlockEntities().values().stream().filter(be -> contains(be.getBlockPos())).toList();
    }

    public List<Entity> entities(ServerLevel level) {
        return level.getEntities((Entity) null, box(), e -> !(e instanceof Player));
    }

    /** 始める前に断る理由（C2・C4）。空なら始められる。 */
    public List<String> problems(ServerLevel level) {
        List<String> out = new ArrayList<>();
        List<CmPort> ports = ports(level);
        if (ports.stream().allMatch(CmPort::isInput)) out.add("出力の Probe がありません。枠の面に Probe を置き、スニークして素手で右クリックすると、出力に変わります");
        for (CmPort port : ports) {
            if (port.givesPower() && !port.feedsPower(this)) out.add("入力の Probe に見本がありません。材料か、液体の入ったバケツを手に持って右クリックしてください（電力を入れるなら、電力を受け取る機械の隣に置きます）: " + where(port.pos()));
        }
        if (computers(level).size() > 1) out.add("一緒に圧縮できる SimpleMachine は、1 つだけです");
        forEach(p -> {
            BlockState s = level.getBlockState(p);
            String denied = s.isAir() ? null : denied(level, p, s);
            if (denied != null) out.add(denied + ": " + where(p));
        });
        out.addAll(links(level));
        for (Entity e : movers(level)) out.add("枠のすぐ外に、動く構造物（" + e.getName().getString() + "）があります。離すか、止めてブロックに戻してください");
        for (Entity e : entities(level)) {
            out.add(e instanceof ItemEntity i ? "アイテムが落ちています: " + i.getItem().getHoverName().getString()
                    : "枠の中に " + e.getName().getString() + " がいます（動く構造物は、止めてブロックに戻してください）");
        }
        return out;
    }

    /**
     * 枠の外と中をつなぐ物（C2）。まわりの 1 マスにあれば断る。Probe の正面も同じ。材料と電力は Probe がいくらでも出すので、試運転の間は、
     * 外とつなぐ必要がない。
     */
    List<String> links(ServerLevel level) {
        List<String> out = new ArrayList<>();
        // 角も調べる（Create の大きい歯車は、斜めにもつながる）
        BlockPos.betweenClosed(origin.offset(-1, -1, -1), origin.offset(SIZE, SIZE, SIZE)).forEach(p -> {
            if (contains(p) || p.equals(frame)) return;
            BlockState s = level.getBlockState(p);
            if (links(s)) out.add("枠の外と中をつなぐ物が、すぐ外にあります。1 マス離してください: " + s.getBlock().getName().getString() + "（" + where(p) + "）");
        });
        return out;
    }

    /** 枠に触れそうな、動く構造物。ブロックを壊しながら進む物は、中のブロックを何度でも掘れてしまう。 */
    List<Entity> movers(ServerLevel level) {
        return level.getEntities((Entity) null, box().inflate(2), e -> e.getType().is(CmPrototype.MOVERS) && !CmBubble.hidden(e));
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

    private @Nullable String denied(ServerLevel level, BlockPos p, BlockState s) {
        String name = s.getBlock().getName().getString();
        if (s.is(CmPrototype.DENIED)) return "圧縮できないブロック（" + name + "）があります";
        BlockEntity be = s.hasBlockEntity() ? level.getBlockEntity(p) : null;
        if (be instanceof ProbeBlockEntity probe) {
            if (probe.getMasterPos() != null) return "メインフレームの部品の Probe は使えません";
            return CmPort.of(probe).facing(this) == null ? "Probe が枠の面にありません。いちばん外側のマスに置いてください" : null;
        }
        if (be instanceof SimpleMachineBlockEntity m && be.getType() == ModRegistries.SIMPLE_MACHINE_BE.get())
            return m.isMainframeMaster || m.getMasterPos() != null ? "メインフレームは圧縮できません。解体してください" : null;
        if (BuiltInRegistries.BLOCK.getKey(s.getBlock()).getNamespace().equals("lunex") || s.getBlock() instanceof CmMachineBlock)
            return "Lunex のブロック（" + name + "）は枠の外に置いてください";
        return null;
    }

    /** 隣のブロックと、物や信号をやり取りしうるか。地面や壁や飾りは、しない。粘る物とピストンは、中のブロックを引き出しうる。 */
    private static boolean links(BlockState s) {
        return !s.isAir() && (s.hasBlockEntity() || !s.getFluidState().isEmpty() || s.isSignalSource() || s.isStickyBlock() || s.getBlock() instanceof PistonBaseBlock || CmInternals.offers(s.getBlock()));
    }

    private static String where(BlockPos p) {
        return p.toShortString();
    }
}
