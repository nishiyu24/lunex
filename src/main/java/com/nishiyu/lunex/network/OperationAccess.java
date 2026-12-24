package com.nishiyu.lunex.network;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.menu.bioentity.BioEntitySettingsMenu;
import com.nishiyu.lunex.bio.menu.bioprinter.BioPrinterMenu;
import com.nishiyu.lunex.common.block.BioPrinterBlockEntity;
import com.nishiyu.lunex.common.block.ProbeBlockEntity;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.common.util.LoadedChunks;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.machine.frame.IMainframePart;
import com.nishiyu.lunex.machine.menu.MachineMenus.MainframeOverviewMenu;
import com.nishiyu.lunex.machine.menu.MachineMenus.ProbeMenu;
import com.nishiyu.lunex.machine.menu.MachineMenus.SimpleMachineMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

/**
 * クライアントの操作の対象を、確かめてから渡す（S-3。DESIGN_PLAN.md A §4.2）。パケットの処理は、届いた座標や番号から対象を自分で引かず、
 * 必ずここを通す。許さないとき、対象がないときは null。チャンクは読み込まない。
 *
 * <ul>
 *   <li>対象は、送った人が今開いている画面のもの。届いた座標や番号は、それと同じかを確かめるためだけに使う</li>
 *   <li>マシン・プローブ・BioPrinter は、同じワールドで、バニラの容器と同じ距離にいる間だけ</li>
 *   <li>モブは、同じワールドにいる間（離れてもよい）</li>
 *   <li>非公開のものは、持ち主と管理者だけ（{@link Ownership}）。観戦中は、どれもできない</li>
 * </ul>
 * プログラムのファイルは {@link WorkspaceAccess}、画面のセッションは {@code ScreenSessionManager} が確かめる。
 */
public final class OperationAccess {

    private OperationAccess() {
    }

    // ==========================================
    // パケットの対象
    // ==========================================

    /** マシンの端末の操作。端末か、組み立てた後の Overview を開いている人だけ。 */
    @Nullable
    public static SimpleMachineBlockEntity terminal(ServerPlayer player, BlockPos pos) {
        BlockPos open = switch (player.containerMenu) {
            case SimpleMachineMenu m -> m.blockPos;
            case MainframeOverviewMenu m -> m.getMasterPos();
            default -> null;
        };
        if (!pos.equals(open) || !usable(player)) return null;
        return LoadedChunks.blockEntity(player.level(), open) instanceof SimpleMachineBlockEntity m && m.getCore() != null ? m : null;
    }

    /** Overview の操作。開いているメインフレームの親機か部品だけ。 */
    @Nullable
    public static BlockEntity overviewPart(ServerPlayer player, BlockPos pos) {
        if (!(player.containerMenu instanceof MainframeOverviewMenu menu) || !usable(player)) return null;
        BlockPos masterPos = menu.getMasterPos();
        if (!(LoadedChunks.blockEntity(player.level(), masterPos) instanceof SimpleMachineBlockEntity master)) return null;
        if (pos.equals(masterPos)) return master;
        return master.isMainframeMaster && master.mainframeParts.contains(pos) ? LoadedChunks.blockEntity(player.level(), pos) : null;
    }

    @Nullable
    public static ProbeBlockEntity probe(ServerPlayer player, BlockPos pos) {
        if (!(player.containerMenu instanceof ProbeMenu menu) || !pos.equals(menu.getPos()) || !usable(player)) return null;
        return LoadedChunks.blockEntity(player.level(), menu.getPos()) instanceof ProbeBlockEntity probe ? probe : null;
    }

    @Nullable
    public static BioPrinterBlockEntity bioPrinter(ServerPlayer player, int containerId) {
        return player.containerMenu instanceof BioPrinterMenu menu && menu.containerId == containerId && usable(player) ? menu.blockEntity : null;
    }

    @Nullable
    public static CustomBioMobEntity mob(ServerPlayer player, int entityId) {
        return player.containerMenu instanceof BioEntitySettingsMenu menu && menu.getEntityId() == entityId && usable(player) ? menu.getBioMob() : null;
    }

    /** 開いている画面を、今も操作してよいか。画面を閉じる前に離れた・非公開にされた場合も、ここで止まる。 */
    private static boolean usable(ServerPlayer player) {
        return !player.isSpectator() && player.containerMenu.stillValid(player);
    }

    // ==========================================
    // 開いてよいか・開いたままでよいか
    // ==========================================

    /** ブロックを使ってよい人か。メインフレームの部品は、親機の決まりにも従う。 */
    public static boolean mayUse(@Nullable BlockEntity be, ServerPlayer player) {
        CompoundTag data = privateData(be, player);
        return data == null || Ownership.mayUse(data, player);
    }

    /** {@link #mayUse} と同じ。使えなければ、理由を画面の下に出す。 */
    public static boolean mayUseOrTell(@Nullable BlockEntity be, ServerPlayer player) {
        CompoundTag data = privateData(be, player);
        if (data == null || Ownership.mayUse(data, player)) return true;
        player.displayClientMessage(Ownership.refusal(data, player), true);
        return false;
    }

    /** {@code player} を止める決まりがあれば、それを持つマシンの値。なければ null。 */
    @Nullable
    private static CompoundTag privateData(@Nullable BlockEntity be, ServerPlayer player) {
        if (be instanceof SimpleMachineBlockEntity m && m.getCore() != null && !Ownership.mayUse(m.getCore().persistentData, player)) return m.getCore().persistentData;
        if (be instanceof IMainframePart part && part.getMasterPos() != null && !part.getMasterPos().equals(be.getBlockPos()) && be.getLevel() != null
                && LoadedChunks.blockEntity(be.getLevel(), part.getMasterPos()) instanceof SimpleMachineBlockEntity master && master.getCore() != null) {
            return master.getCore().persistentData;
        }
        return null;
    }

    /** ブロックの画面を開いたままでよいか（メニューの {@code stillValid}）。クライアントの側では、使ってよい人かは見ない。 */
    public static boolean canStayOpen(Level level, BlockPos pos, Block block, Player player) {
        if (player.level() != level || !LoadedChunks.isLoaded(level, pos) || !level.getBlockState(pos).is(block) || !player.canInteractWithBlock(pos, 4.0)) return false;
        return !(player instanceof ServerPlayer p) || mayUse(level.getBlockEntity(pos), p);
    }
}
