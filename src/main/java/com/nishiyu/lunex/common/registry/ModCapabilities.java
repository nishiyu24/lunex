package com.nishiyu.lunex.common.registry;

import com.nishiyu.lunex.machine.frame.MainframeCapabilityHandler;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

/**
 * Capability の登録。旧 {@code Lunex#registerCapabilities}・{@code event/ModCapabilitiesEvent}・
 * {@link MainframeCapabilityHandler} に分散していた登録をここへ集約した（登録内容は不変）。
 */
public final class ModCapabilities {

    private ModCapabilities() {
    }

    static void register(RegisterCapabilitiesEvent event) {
        // Lua 制御 BioMob の稼働エネルギー（旧タートルの FE 受電口を移植）
        event.registerEntity(Capabilities.EnergyStorage.ENTITY, ModEntities.CUSTOM_BIO_MOB.get(), (mob, side) -> mob.isMechanical() ? mob.energy : null);

        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, ModBlockEntities.PRINTER_BE.get(), (be, side) -> be.itemHandler);
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, ModBlockEntities.PRINTER_BE.get(), (be, side) -> be.energyStorage);

        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, ModBlockEntities.BIO_PRINTER_BE.get(), (be, side) -> be.itemHandler);
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, ModBlockEntities.BIO_PRINTER_BE.get(), (be, side) -> be.energyStorage);

        // マルチブロック部品（Probe）はマスターの在庫・エネルギーを中継する
        MainframeCapabilityHandler.registerCapabilities(event);
    }
}
