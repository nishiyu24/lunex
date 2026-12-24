package com.nishiyu.lunex.bio.entity;

import com.nishiyu.lunex.common.item.TabletItem;
import com.nishiyu.lunex.bio.menu.bioentity.BioEntitySettingsMenu;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

public class MobInteractHandler {

    public static InteractionResult handleInteract(CustomBioMobEntity mob, Player player, InteractionHand hand) {
        ItemStack stackInHand = player.getItemInHand(hand);

        if (stackInHand.getItem() instanceof TabletItem) {
            if (!player.isShiftKeyDown()) {
                if (!mob.level().isClientSide && player instanceof ServerPlayer serverPlayer) {
                    if (!mayUseOrTell(mob, serverPlayer)) return InteractionResult.CONSUME;
                    if (mob.workspaceId == null || mob.workspaceId.isEmpty()) {
                        mob.workspaceId = "biomob_" + mob.getUUID().toString().substring(0, 8);
                        WorkspaceManager.initializeWorkspace(mob.workspaceId);
                    }
                    // 設定画面を開いた人は、このモブのワークスペースをエディタとファイル管理から読み書きできる（PL-6c）
                    com.nishiyu.lunex.network.WorkspaceAccess.grant(serverPlayer, mob.workspaceId);
                    serverPlayer.openMenu(new SimpleMenuProvider(
                            (id, inventory, p) -> new BioEntitySettingsMenu(id, inventory, mob.getId()),
                            Component.literal("Bio Mob Settings")
                    ), buf -> buf.writeInt(mob.getId()));
                }
                return InteractionResult.sidedSuccess(mob.level().isClientSide);
            }
        }

        if (mob.isMechanical()) {
            // 個別プログラムが mob.Click += … を登録していれば、素手の右クリックはプログラムへ渡す（サーバーだけが購読を知る）
            if (!mob.level().isClientSide && !player.isShiftKeyDown() && stackInHand.isEmpty() && hand == InteractionHand.MAIN_HAND) {
                com.nishiyu.lunex.script.mob.MobHost host = mob.script();
                if (host != null && host.isRunning() && host.onClick(player)) return InteractionResult.SUCCESS;
            }
        }

        // 特性の右クリック処理（乗騎 → 商人 → 装備 → 搾乳 → 毛刈り → 荷運び。順序は各特性のフックの優先度）
        InteractionResult traitResult = mob.traitManager.onInteract(player, hand, stackInHand);
        if (traitResult != InteractionResult.PASS) return traitResult;

        // mechanical（旧タートル相当のスロット操作）のモブはスニーク右クリックでインベントリを開く
        if (mob.isMechanical() && mob.inventorySize > 0 && player.isShiftKeyDown()) {
            if (hand == InteractionHand.MAIN_HAND) {
                if (!mob.level().isClientSide) {
                    openInventory(mob, player);
                }
                return InteractionResult.sidedSuccess(mob.level().isClientSide);
            }
        }

        return InteractionResult.PASS; // 元の処理へパス
    }

    /** 非公開のモブを使ってよい人か。使えなければ、理由を画面の下に出す。 */
    private static boolean mayUseOrTell(CustomBioMobEntity mob, ServerPlayer player) {
        if (Ownership.mayUse(mob.getPersistentData(), player)) return true;
        player.displayClientMessage(Ownership.refusal(mob.getPersistentData(), player), true);
        return false;
    }

    /** モブのインベントリをチェスト型 UI で開く（サーバー側で呼ぶ）。非公開なら、持ち主と管理者だけ。 */
    public static void openInventory(CustomBioMobEntity mob, Player player) {
        if (player instanceof ServerPlayer serverPlayer && !mayUseOrTell(mob, serverPlayer)) return;
        player.openMenu(new SimpleMenuProvider(
                (id, playerInv, p) -> switch (mob.inventorySize) {
                    case 18 -> new ChestMenu(MenuType.GENERIC_9x2, id, playerInv, mob.inventory, 2);
                    case 27 -> new ChestMenu(MenuType.GENERIC_9x3, id, playerInv, mob.inventory, 3);
                    case 36 -> new ChestMenu(MenuType.GENERIC_9x4, id, playerInv, mob.inventory, 4);
                    case 45 -> new ChestMenu(MenuType.GENERIC_9x5, id, playerInv, mob.inventory, 5);
                    case 54 -> new ChestMenu(MenuType.GENERIC_9x6, id, playerInv, mob.inventory, 6);
                    default -> new ChestMenu(MenuType.GENERIC_9x1, id, playerInv, mob.inventory, 1);
                },
                Component.literal("Bio Mob Inventory")
        ));
    }
}