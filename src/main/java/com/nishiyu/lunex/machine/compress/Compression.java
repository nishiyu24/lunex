package com.nishiyu.lunex.machine.compress;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.os.OsStates;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

/**
 * 機械を 1 ブロックに圧縮する機能（DESIGN_PLAN.md C）のイベントの登録。ブロック・画面・データの登録は {@link ModRegistries}、通信は
 * {@code network/packet} にある。
 */
public final class Compression {

    /** 圧縮できないブロック: 離れた所とつながる物と、環境に頼る物。データパックで足せる。 */
    static final TagKey<Block> DENIED = TagKey.create(Registries.BLOCK, ModRegistries.id("compression_denied"));

    /** ブロックを運んだり、掘ったりしながら動くエンティティ。枠の近くにいる間は、試運転できない。 */
    static final TagKey<EntityType<?>> MOVERS = TagKey.create(Registries.ENTITY_TYPE, ModRegistries.id("compression_movers"));

    private Compression() {
    }

    /** 圧縮してできた物のアイテムか。 */
    static boolean isMachine(ItemStack s) {
        return s.is(ModRegistries.MACHINE_ITEM.get()) || s.is(ModRegistries.ADVANCED_MACHINE_ITEM.get());
    }

    public static void register(IEventBus modBus) {
        TrialBubble.register(modBus, NeoForge.EVENT_BUS);
        FrameCommit.register(NeoForge.EVENT_BUS);
        TrialLock.register(NeoForge.EVENT_BUS);
        TrialWatch.register(NeoForge.EVENT_BUS);
        OsStates.register(NeoForge.EVENT_BUS);
        LookStore.register(NeoForge.EVENT_BUS);
        // マシンは 1 つしかない。クリエイティブでは、置いても手に残り、持ち物がいっぱいのときに拾うと消えるので、どちらも防ぐ
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, (BlockEvent.EntityPlaceEvent e) -> {
            if (!(e.getEntity() instanceof Player p) || !p.hasInfiniteMaterials() || !(e.getLevel().getBlockEntity(e.getPos()) instanceof ProcessHolder h) || h.engine().id() == null) return;
            for (InteractionHand hand : InteractionHand.values()) if (h.engine().id().equals(ProcessEngine.idOf(p.getItemInHand(hand)))) p.setItemInHand(hand, ItemStack.EMPTY);
        });
        NeoForge.EVENT_BUS.addListener((ItemEntityPickupEvent.Pre e) -> {
            if (isMachine(e.getItemEntity().getItem()) && e.getPlayer().getInventory().getFreeSlot() < 0) e.setCanPickup(TriState.FALSE);
        });
    }
}
