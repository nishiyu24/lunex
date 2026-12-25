package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.item.WrenchItem;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.network.OperationAccess;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** 試運転の間、枠の中を人の手で変えさせない（C3）。見るだけはできる（{@link TrialWatch}、画面を持たない物は {@link TrialViewMenu}）。 */
final class TrialLock {

    private TrialLock() {
    }

    static void register(IEventBus bus) {
        bus.addListener((BlockEvent.BreakEvent e) -> {
            if (!refuse(e.getLevel(), e.getPos(), e.getPlayer())) return;
            e.setCanceled(true);
            // クライアントは、先に壊したつもりで中身も消している
            if (e.getLevel() instanceof Level level) level.sendBlockUpdated(e.getPos(), e.getState(), e.getState(), Block.UPDATE_CLIENTS);
        });
        bus.addListener((BlockEvent.EntityPlaceEvent e) -> {
            // まわりの 1 マスも。境目を越えてつながる物を、始めた後に置かせない
            if (e.getEntity() instanceof Player p && BlockPos.betweenClosedStream(new AABB(e.getPos()).inflate(0.5)).anyMatch(near -> refuse(e.getLevel(), near, p))) e.setCanceled(true);
        });
        // 左クリックで中身を出す容器がある
        bus.addListener((PlayerInteractEvent.LeftClickBlock e) -> {
            if (refuse(e.getLevel(), e.getPos(), e.getEntity())) e.setCanceled(true);
        });
        bus.addListener(TrialLock::use);
        // バケツ・舟・投げる物は、ブロックへの操作としては届かない。食べるのは止めない
        bus.addListener((PlayerInteractEvent.RightClickItem e) -> {
            if (!(e.getEntity() instanceof ServerPlayer p) || e.getItemStack().has(DataComponents.FOOD) || !aims(p)) return;
            e.setCanceled(true);
            if (!TrialWatch.watching(p)) say(p);
            resync(p);
        });
        bus.addListener((PlayerInteractEvent.EntityInteract e) -> {
            if (refuse(e.getTarget(), e.getEntity())) e.setCanceled(true);
        });
        bus.addListener((PlayerInteractEvent.EntityInteractSpecific e) -> {
            if (refuse(e.getTarget(), e.getEntity())) e.setCanceled(true);
        });
        bus.addListener((AttackEntityEvent e) -> {
            if (refuse(e.getTarget(), e.getEntity())) e.setCanceled(true);
        });
        bus.addListener((ItemEntityPickupEvent.Pre e) -> {
            if (!e.getItemEntity().level().isClientSide && TrialBubble.hidden(e.getItemEntity())) e.setCanPickup(TriState.FALSE);
        });
    }

    private static void use(PlayerInteractEvent.RightClickBlock e) {
        Level level = e.getLevel();
        if (TrialWatch.isStandIn(e.getEntity())) return;
        if (CompressBench.locked(level, e.getPos())) {
            e.setCanceled(true); // クライアントでも止める。サーバーを通らずに開く設定の画面があるため
            if (e.getHand() != InteractionHand.MAIN_HAND || !(e.getEntity() instanceof ServerPlayer p)) return;
            resync(p);
            Component told = TrialBubble.inside(level, e.getPos(), () -> switch (level.getBlockEntity(e.getPos())) {
                case ProbeBlockEntity probe when ProbePort.of(probe).trying() -> ProbePort.of(probe).flow();
                case SimpleMachineBlockEntity m -> CompressText.COMPUTER_PAUSED.with();
                case null, default -> null;
            });
            if (told != null) {
                say(p, told);
                return;
            }
            if (p.isSecondaryUseActive() || !TrialBubble.inside(level, e.getPos(), () -> TrialWatch.open(p, e.getHitVec()) || TrialViewMenu.open(p, e.getPos()))) say(p);
        } else if (level.getBlockEntity(e.getPos()) instanceof ProbeBlockEntity probe && sample(e, probe)) {
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.SUCCESS); // ほかの結果では、クライアントが手の物を空へも使う（バケツなど）
        } else if (!e.getItemStack().isEmpty() && e.getFace() != null && refuse(level, e.getPos().relative(e.getFace()), e.getEntity())) {
            e.setUseItem(TriState.FALSE); // 外のブロックの、枠に面した側に使う物（トロッコやモブの卵）。外のブロックを開くのは止めない
        }
    }

    /**
     * 枠の面の Probe への右クリック。手の物を見本に足す（手の物は減らない）。スニークして素手なら、入力と出力を切り替える。
     *
     * @return ここで済ませたか。{@code false} なら、いつもの Probe の画面が開く
     */
    private static boolean sample(PlayerInteractEvent.RightClickBlock e, ProbeBlockEntity probe) {
        ItemStack held = e.getItemStack();
        Player player = e.getEntity();
        boolean sneak = player.isSecondaryUseActive(), swap = sneak && player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty();
        if (!swap && (sneak || held.isEmpty() || held.is(ModRegistries.PROBE_BLOCK.get().asItem()) || held.getItem() instanceof WrenchItem)) return false;
        List<CompressBench> frames = CompressBench.around(e.getLevel(), e.getPos());
        if (frames.isEmpty() || ProbePort.of(probe).facing(frames.getFirst().region()) == null || !swap && !ProbePort.of(probe).isInput()) return false; // 見本が要るのは入力だけ
        if (!(player instanceof ServerPlayer p)) return true;
        if (swap && e.getHand() != InteractionHand.MAIN_HAND || !OperationAccess.mayUseOrTell(frames.getFirst().machine(), p)) return true;
        ProbePort port = ProbePort.of(probe);
        if (swap) {
            port.setInput(!port.isInput());
        } else {
            FluidStack fluid = FluidUtil.getFluidContained(held).orElse(FluidStack.EMPTY);
            if (!port.sample(fluid.isEmpty() ? FlowKey.of(held) : FlowKey.of(fluid), 1)) {
                say(p, CompressText.TOO_MANY_SAMPLES.with(ProbePort.MAX_KINDS).withStyle(ChatFormatting.YELLOW));
                return true;
            }
        }
        say(p, port.contents());
        resync(p);
        return true;
    }

    private static boolean refuse(LevelAccessor accessor, BlockPos pos, Player player) {
        if (!(accessor instanceof Level level) || !CompressBench.locked(level, pos)) return false;
        say(player);
        if (player instanceof ServerPlayer p) resync(p);
        return true;
    }

    private static boolean refuse(Entity target, Player player) {
        return !(target instanceof Player) && refuse(target.level(), target.blockPosition(), player);
    }

    /** 枠の中にいるか、手の届く所で枠の中を狙っているか。 */
    private static boolean aims(ServerPlayer p) {
        if (CompressBench.locked(p.level(), BlockPos.containing(p.getEyePosition()))) return true;
        for (boolean fluids : new boolean[]{false, true}) {
            if (p.pick(p.blockInteractionRange(), 1, fluids) instanceof BlockHitResult hit
                    && (CompressBench.locked(p.level(), hit.getBlockPos()) || CompressBench.locked(p.level(), hit.getBlockPos().relative(hit.getDirection())))) return true;
        }
        return false;
    }

    /** 知らせた文を出した時刻。毎秒の経過の表示で、すぐに消さないため。 */
    private static final Map<Player, Long> SAID = new WeakHashMap<>();

    static boolean justSaid(ServerPlayer p) {
        return Util.getMillis() - SAID.getOrDefault(p, Long.MIN_VALUE / 2) < 2000;
    }

    private static void say(Player player) {
        say(player, CompressText.LOCKED.with().withStyle(ChatFormatting.YELLOW));
    }

    static void say(Player player, Component text) {
        SAID.put(player, Util.getMillis());
        player.displayClientMessage(text, true);
    }

    /** クライアントは、先に使ったつもりで手の物を減らしている。 */
    private static void resync(ServerPlayer p) {
        p.inventoryMenu.sendAllDataToRemote();
    }
}
