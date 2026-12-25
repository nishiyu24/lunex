package com.nishiyu.lunex.common.item;

import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.common.block.ComputerBlockEntity;
import com.nishiyu.lunex.common.datagen.LunexLanguageProvider;
import com.nishiyu.lunex.common.datagen.LunexLanguageProvider.ITranslationGatherer;
import com.nishiyu.lunex.common.datagen.LunexLanguageProvider.Translatable;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.common.util.WorkspaceManager;
import com.nishiyu.lunex.network.OperationAccess;
import com.nishiyu.lunex.network.ProgramSync;
import com.nishiyu.lunex.script.computer.ComputerConsole;
import com.nishiyu.lunex.script.computer.ComputerHost;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;

import java.util.List;

public class ProgramDiskItem extends Item {

    @Translatable(en = "Program: %s", ja = "プログラム: %s")
    public static final String TOOLTIP_PROGRAM = "tooltip.lunex.program_disk.program";

    @Translatable(en = "Shift+Right-click to install into a Computer or Router", ja = "Shift+右クリックでコンピューターやルーターにインストール")
    public static final String TOOLTIP_INSTALL_HINT = "tooltip.lunex.program_disk.install_hint";

    @Translatable(en = "Empty Disk", ja = "空のディスク")
    public static final String TOOLTIP_EMPTY_DISK = "tooltip.lunex.program_disk.empty_disk";

    @Translatable(en = "This disk is empty.", ja = "このディスクは空です。")
    public static final String MSG_DISK_EMPTY = "message.lunex.program_disk.disk_empty";

    @Translatable(en = "Installed program '%s' to the computer.", ja = "コンピューターにプログラム '%s' をインストールしました。")
    public static final String MSG_INSTALLED_MACHINE = "message.lunex.program_disk.installed_machine";

    @Translatable(en = "Overwrote router program with '%s'.", ja = "ルーターのプログラムを '%s' に上書きインストールしました。")
    public static final String MSG_INSTALLED_ROUTER = "message.lunex.program_disk.installed_router";

    @Translatable(en = "Installation failed. %s", ja = "インストールに失敗しました。%s")
    public static final String MSG_INSTALL_FAILED = "message.lunex.program_disk.install_failed";

    @Translatable(en = "Use it on the core of an assembled mainframe.", ja = "組み立てたメインフレームのコアに使ってください。")
    public static final String MSG_NOT_A_MAINFRAME = "message.lunex.program_disk.not_a_mainframe";

    public ProgramDiskItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @NotNull TooltipContext context, @NotNull List<Component> tooltipComponents, @NotNull TooltipFlag tooltipFlag) {
        super.appendHoverText(stack, context, tooltipComponents, tooltipFlag);

        CustomData customData = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        if (customData.contains("ProgramName")) {
            String name = customData.copyTag().getString("ProgramName");
            tooltipComponents.add(Component.translatable(TOOLTIP_PROGRAM, name).withStyle(ChatFormatting.GREEN));
            tooltipComponents.add(Component.translatable(TOOLTIP_INSTALL_HINT).withStyle(ChatFormatting.GRAY));
        } else {
            tooltipComponents.add(Component.translatable(TOOLTIP_EMPTY_DISK).withStyle(ChatFormatting.GRAY));
        }
    }

    @Override
    public @NotNull InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        ItemStack stack = context.getItemInHand();

        if (level.isClientSide || player == null || !player.isShiftKeyDown()) {
            return InteractionResult.PASS;
        }

        CustomData customData = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        if (!customData.contains("ProgramName") || !customData.contains("ProgramCode")) {
            player.displayClientMessage(Component.translatable(MSG_DISK_EMPTY).withStyle(ChatFormatting.RED), true);
            return InteractionResult.FAIL;
        }

        String programName = customData.copyTag().getString("ProgramName");
        String programCode = customData.copyTag().getString("ProgramCode");

        // 拡張子のない名前は Lunex Script（.cs）
        programName = ComputerHost.fileName(programName);

        if (!(level.getBlockEntity(pos) instanceof ComputerBlockEntity computer) || !computer.isMainframeMaster) {
            return failed(player, Component.translatable(MSG_NOT_A_MAINFRAME));
        }
        if (player instanceof ServerPlayer serverPlayer && !OperationAccess.mayUseOrTell(computer, serverPlayer)) return InteractionResult.FAIL;
        // 書くのはこのファイルだけ。書けなければディスクは残す（S-1）
        String workspace = ComputerConsole.ensureWorkspace(computer);
        WorkspaceFiles.Result result = ProgramSync.files().write(workspace, programName, programCode, null);
        if (!result.ok()) return failed(player, Component.translatable(result.status().translationKey()));
        WorkspaceManager.updateAccessTime(workspace);

        boolean router = computer.getCore().hasFeature(MainframeConstants.FEATURE_ROUTER);
        player.displayClientMessage(Component.translatable(router ? MSG_INSTALLED_ROUTER : MSG_INSTALLED_MACHINE, result.name()).withStyle(ChatFormatting.GREEN), true);
        level.playSound(null, pos, SoundEvents.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, SoundSource.BLOCKS, 1.0F, 1.2F);
        if (!player.isCreative()) {
            stack.shrink(1);
        }
        return InteractionResult.SUCCESS;
    }

    private static InteractionResult failed(Player player, Component reason) {
        player.displayClientMessage(Component.translatable(MSG_INSTALL_FAILED, reason).withStyle(ChatFormatting.RED), true);
        return InteractionResult.FAIL;
    }

    public static class Translations implements ITranslationGatherer {
        @Override
        public void gatherTranslations(LunexLanguageProvider provider, String locale) {
            provider.addTranslation(TOOLTIP_PROGRAM, "Program: %s", "プログラム: %s");
            provider.addTranslation(TOOLTIP_INSTALL_HINT, "Shift+Right-click to install into a Computer or Router", "Shift+右クリックでコンピューターやルーターにインストール");
            provider.addTranslation(TOOLTIP_EMPTY_DISK, "Empty Disk", "空のディスク");
            provider.addTranslation(MSG_DISK_EMPTY, "This disk is empty.", "このディスクは空です。");
            provider.addTranslation(MSG_INSTALLED_MACHINE, "Installed program '%s' to the computer.", "コンピューターにプログラム '%s' をインストールしました。");
            provider.addTranslation(MSG_INSTALLED_ROUTER, "Overwrote router program with '%s'.", "ルーターのプログラムを '%s' に上書きインストールしました。");
            provider.addTranslation(MSG_INSTALL_FAILED, "Installation failed. %s", "インストールに失敗しました。%s");
            provider.addTranslation(MSG_NOT_A_MAINFRAME, "Use it on the core of an assembled mainframe.", "組み立てたメインフレームのコアに使ってください。");
        }
    }
}