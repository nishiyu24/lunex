package com.nishiyu.lunex.common.block;

import com.nishiyu.lunex.common.registry.ModRegistries;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.machine.frame.IMainframePart;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class DatabaseBlockEntity extends BlockEntity implements IMainframePart {

    /** 入るアイテムの数。組み込んだときに倉庫に足す容量と同じ（違うと、解体したときに収まらない）。 */
    public static final int CAPACITY = 3000;

    private final DatabaseItems items = new DatabaseItems();
    /** 壊れるときに、中身の行き先が決まったか（{@link DatabaseBlock} だけが使う）。 */
    boolean contentsHandled;

    public final Map<String, String> storedPrograms = new ConcurrentHashMap<>();
    public final Map<String, Long> fluidCounts = new ConcurrentHashMap<>();

    private int clientItemCount = 0;
    private int clientFluidCount = 0;
    private int clientProgramCount = 0;
    private int clientUnreadableCount = 0;

    public BlockPos mainframeMasterPos = null;

    public final ItemStackHandler upgradeHandler = new ItemStackHandler(7) {
        @Override
        protected void onContentsChanged(int slot) {
            setChanged();
            if (level != null && !level.isClientSide) {
                level.sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), 2);
            }
        }
    };

    public DatabaseBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistries.DATABASE_BE.get(), pos, state);
    }

    @Override
    public void setMasterPos(BlockPos pos) { this.mainframeMasterPos = pos; this.setChanged(); }
    @Override
    public BlockPos getMasterPos() { return this.mainframeMasterPos; }

    public int getMaxCapacity() {
        return CAPACITY;
    }

    /** 中のアイテム（読むだけ）。クライアントには届かない。 */
    public DatabaseItems items() {
        return items;
    }

    /** 読めない項目に入っているアイテムの数（なくなった MOD のものなど。原文のまま残してある）。 */
    public int getUnreadableCount() {
        return this.level != null && this.level.isClientSide ? this.clientUnreadableCount : (int) items.unreadable();
    }

    /** アイテム・読めない項目・液体・プログラムのどれかが入っているか。 */
    public boolean hasContents() {
        return items.total() > 0 || items.unreadable() > 0 || !fluidCounts.isEmpty() || !storedPrograms.isEmpty();
    }

    public int getItemUsedCount() {
        if (this.level != null && this.level.isClientSide) {
            return this.clientItemCount;
        }
        return (int) items.total();
    }

    public int getFluidUsedCount() {
        if (this.level != null && this.level.isClientSide) {
            return this.clientFluidCount;
        }
        long count = 0;
        for (long mb : fluidCounts.values()) {
            count += mb; // 1mB = 1アイテム
        }
        return (int) count;
    }

    public int getProgramUsedCount() {
        if (this.level != null && this.level.isClientSide) {
            return this.clientProgramCount;
        }
        return storedPrograms.size() * 5; // 1プログラム = 5アイテム
    }

    public int getUsedCount() {
        return getItemUsedCount() + getUnreadableCount() + getFluidUsedCount() + getProgramUsedCount();
    }

    public String getStorageUsageString() {
        return String.format("%d / %d", getUsedCount(), getMaxCapacity());
    }

    /** 容量に収まる分を入れ、残りを返す。 */
    public ItemStack insertItem(ItemStack stack, boolean simulate) {
        int n = Math.min(stack.getCount(), getMaxCapacity() - getUsedCount());
        if (stack.isEmpty() || n <= 0) return stack.copy();
        if (!simulate) {
            items.add(stack.copyWithCount(n));
            itemsChanged();
        }
        return stack.copyWithCount(stack.getCount() - n);
    }

    /** {@code slot}（{@link DatabaseItems} の番号）から、最大 {@code amount} 個を取り出す。1 スタックより多いことがある。 */
    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        ItemStack out = items.take(slot, amount, simulate);
        if (!simulate && !out.isEmpty()) itemsChanged();
        return out;
    }

    /** 読めないアイテムの原文を引き取る。容量を超えても受け取る（捨てるよりよい）。 */
    public void keepUnreadable(CompoundTag item) {
        items.keepUnreadable(item);
        itemsChanged();
    }

    private void itemsChanged() {
        this.setChanged();
        if (this.level != null && !this.level.isClientSide) {
            this.level.sendBlockUpdated(this.getBlockPos(), this.getBlockState(), this.getBlockState(), 2);
        }
    }

    public long insertFluid(String fluidId, long amountMb, boolean simulate) {
        if (amountMb <= 0) return 0;

        int currentUsed = getUsedCount();
        long insertAmount = amountMb;

        if (currentUsed + insertAmount > getMaxCapacity()) {
            insertAmount = getMaxCapacity() - currentUsed;
            if (insertAmount <= 0) return 0;
        }

        if (!simulate) {
            fluidCounts.put(fluidId, fluidCounts.getOrDefault(fluidId, 0L) + insertAmount);
            this.setChanged();
            if (this.level != null && !this.level.isClientSide) {
                this.level.sendBlockUpdated(this.getBlockPos(), this.getBlockState(), this.getBlockState(), 2);
            }
        }
        return insertAmount;
    }

    @Override
    protected void saveAdditional(@NotNull CompoundTag tag, HolderLookup.@NotNull Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("PersistentData", this.getPersistentData().copy());
        tag.put("UpgradeInventory", upgradeHandler.serializeNBT(registries));

        items.save(tag, registries);

        CompoundTag fluidTag = new CompoundTag();
        for (Map.Entry<String, Long> entry : fluidCounts.entrySet()) {
            fluidTag.putLong(entry.getKey(), entry.getValue());
        }
        tag.put("DatabaseFluids", fluidTag);

        CompoundTag progTag = new CompoundTag();
        for (Map.Entry<String, String> entry : storedPrograms.entrySet()) {
            progTag.putString(entry.getKey(), entry.getValue());
        }
        tag.put("DatabasePrograms", progTag);

        if (this.mainframeMasterPos != null) tag.putLong("MainframeMasterPos", this.mainframeMasterPos.asLong());
    }

    @Override
    protected void loadAdditional(@NotNull CompoundTag tag, HolderLookup.@NotNull Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("PersistentData")) {
            this.getPersistentData().merge(tag.getCompound("PersistentData"));
        }
        if (tag.contains("UpgradeInventory")) {
            upgradeHandler.deserializeNBT(registries, tag.getCompound("UpgradeInventory"));
        }

        items.load(tag, registries);

        fluidCounts.clear();
        if (tag.contains("DatabaseFluids")) {
            CompoundTag fluidTag = tag.getCompound("DatabaseFluids");
            for (String key : fluidTag.getAllKeys()) {
                fluidCounts.put(key, fluidTag.getLong(key));
            }
        }

        storedPrograms.clear();
        if (tag.contains("DatabasePrograms")) {
            CompoundTag progTag = tag.getCompound("DatabasePrograms");
            for (String key : progTag.getAllKeys()) {
                storedPrograms.put(key, progTag.getString(key));
            }
        }

        if (tag.contains("MainframeMasterPos")) {
            this.mainframeMasterPos = BlockPos.of(tag.getLong("MainframeMasterPos"));
        } else {
            this.mainframeMasterPos = null;
        }
    }

    @Override
    public @NotNull CompoundTag getUpdateTag(HolderLookup.@NotNull Provider provider) {
        CompoundTag tag = super.getUpdateTag(provider);
        tag.put("PersistentData", this.getPersistentData().copy());
        tag.put("UpgradeInventory", upgradeHandler.serializeNBT(provider));
        tag.putInt("ClientItemCount", this.getItemUsedCount());
        tag.putInt("ClientFluidCount", this.getFluidUsedCount());
        tag.putInt("ClientProgramCount", this.getProgramUsedCount());
        tag.putInt("ClientUnreadableCount", this.getUnreadableCount());
        if (this.mainframeMasterPos != null) tag.putLong("MainframeMasterPos", this.mainframeMasterPos.asLong());
        return tag;
    }

    @Override
    public void handleUpdateTag(@NotNull CompoundTag tag, HolderLookup.@NotNull Provider provider) {
        super.handleUpdateTag(tag, provider);
        if (tag.contains("ClientItemCount")) {
            this.clientItemCount = tag.getInt("ClientItemCount");
            this.clientProgramCount = tag.getInt("ClientProgramCount");
            this.clientUnreadableCount = tag.getInt("ClientUnreadableCount");
        }
        if (tag.contains("ClientFluidCount")) {
            this.clientFluidCount = tag.getInt("ClientFluidCount");
        }
        if (tag.contains("PersistentData")) {
            this.getPersistentData().merge(tag.getCompound("PersistentData"));
        }
        if (tag.contains("UpgradeInventory")) {
            upgradeHandler.deserializeNBT(provider, tag.getCompound("UpgradeInventory"));
        }
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void onDataPacket(net.minecraft.network.@NotNull Connection net, ClientboundBlockEntityDataPacket pkt, HolderLookup.@NotNull Provider provider) {
        CompoundTag tag = pkt.getTag();
        handleUpdateTag(tag, provider);
    }
}