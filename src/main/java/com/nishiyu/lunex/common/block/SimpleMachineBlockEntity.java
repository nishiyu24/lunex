package com.nishiyu.lunex.common.block;

import com.nishiyu.lunex.common.registry.ModRegistries;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.util.LoadedChunks;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeConstants;
import com.nishiyu.lunex.machine.frame.MainframeExtensions.IMainframeExtension;
import com.nishiyu.lunex.machine.frame.MainframeComponentRegistry.MainframeExtensionRegistry;
import com.nishiyu.lunex.machine.frame.MainframeCore;
import com.nishiyu.lunex.machine.frame.IMainframePart;
import com.nishiyu.lunex.machine.frame.MainframeItemHandler;
import com.nishiyu.lunex.machine.frame.MainframeScanner;
import com.nishiyu.lunex.machine.frame.MainframeStructure;
import com.nishiyu.lunex.machine.frame.MainframeCore.IResourceProvider;
import com.nishiyu.lunex.network.mcnet.IMCNetDevice;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.energy.EnergyStorage;
import org.jetbrains.annotations.NotNull;

import java.util.*;

public class SimpleMachineBlockEntity extends BlockEntity implements IMainframePart, IMCNetDevice {

    private static final String TAG_FEATURES = "ActiveFeatures";

    private MainframeCore core;
    /** getUpdateTag の中（スクリプトの実行状態を書かない）。 */
    private boolean writingUpdateTag;

    public boolean isMainframeMaster = false;
    public BlockPos masterPos = null;
    /** 部品の位置（親機を含む）。書くのはこのクラスだけ。 */
    public final List<BlockPos> mainframeParts = new ArrayList<>();
    /** 親機と部品のあるチャンク（{@link #partsLoaded} が作る。部品が変わったら null に戻す）。 */
    private long[] partChunks;
    /** 読み込んだ構成を、実際の部品と比べ終えたか（{@link #checkStructure}）。 */
    private boolean structureChecked = true;
    /** 読み込んだデータに機能が書いてあったか（S-2 より前のデータにはない）。 */
    private boolean featuresSaved = true;

    public int mainframeMachines = 1;
    public final Map<String, List<BlockPos>> componentPositions = new HashMap<>();
    public final Map<ResourceLocation, IMainframeExtension> extensions = new HashMap<>();

    public class DynamicEnergyStorage extends EnergyStorage {
        public DynamicEnergyStorage(int capacity) { super(capacity, 10000, 10000); }
        public void setCapacity(int newCapacity) {
            this.capacity = newCapacity;
            if (this.energy > this.capacity) this.energy = this.capacity;
        }

        @Override
        public int receiveEnergy(int maxReceive, boolean simulate) {
            int received = super.receiveEnergy(maxReceive, simulate);
            if (received > 0 && !simulate) {
                setChanged();
                updateResourceUsages();
                sync();
            }
            return received;
        }

        @Override
        public int extractEnergy(int maxExtract, boolean simulate) {
            int extracted = super.extractEnergy(maxExtract, simulate);
            if (extracted > 0 && !simulate) {
                setChanged();
                updateResourceUsages();
                sync();
            }
            return extracted;
        }
    }

    public final DynamicEnergyStorage energyStorage = new DynamicEnergyStorage(1000000);

    public final MainframeItemHandler mainframeStorage = new MainframeItemHandler() {
        @Override
        protected void onContentsChanged(int slot) {
            super.onContentsChanged(slot);
            updateResourceUsages();
            setChanged();
            if (level != null && !level.isClientSide) {
                level.sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), 3);
            }
        }
    };

    public SimpleMachineBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistries.SIMPLE_MACHINE_BE.get(), pos, state);

        // 仮想コアの初期化
        this.core = new MainframeCore(UUID.randomUUID());
        this.core.bind(this);

        this.core.registerResourceProvider("item", new IResourceProvider() {
            @Override public long getAmount() { return mainframeStorage.getTotalItems(); }
            @Override public long getCapacity() { return mainframeStorage.getCapacity(); }
        });

        this.core.registerResourceProvider("energy", new IResourceProvider() {
            @Override public long getAmount() { return energyStorage.getEnergyStored(); }
            @Override public long getCapacity() { return energyStorage.getMaxEnergyStored(); }
        });
    }

    public MainframeCore getCore() { return this.core; }

    @Override
    public boolean isNetworkActive() { return true; }

    @Override
    public void setMasterPos(BlockPos pos) { this.masterPos = pos; this.setChanged(); }

    @Override
    public BlockPos getMasterPos() { return this.masterPos; }

    public IMainframeExtension getExtension(ResourceLocation id) { return this.extensions.get(id); }

    public BlockPos resolveDevice(String targetStr) {
        if (targetStr == null) return null;
        if (targetStr.equals("self") || targetStr.equals("localhost")) return this.getBlockPos();

        if (this.level != null && this.isMainframeMaster) {
            for (BlockPos pos : this.mainframeParts) {
                BlockEntity be = LoadedChunks.blockEntity(this.level, pos);
                if (be != null && targetStr.equals(be.getPersistentData().getString("NetworkTag"))) {
                    return pos;
                }
            }
        }

        if (targetStr.equals(this.core.persistentData.getString("NetworkTag"))) {
            return this.getBlockPos();
        }
        return null;
    }

    public int getEnergy() {
        return this.energyStorage.getEnergyStored();
    }

    public boolean consumeActionEnergy(int amount) {
        if (this.energyStorage.getEnergyStored() >= amount) {
            this.energyStorage.extractEnergy(amount, false);
            return true;
        }
        return false;
    }

    // 古い参照元との互換性のためのデリゲートメソッド
    public UUID getMachineId() { return this.core.machineId; }
    public String getMachineLabel() { return this.core.getMachineLabel(); }
    public void setMachineLabel(String label) { this.core.setMachineLabel(label); }
    public String getProgramName() { return this.core.getProgramName(); }
    public void setProgramName(String name) { this.core.setProgramName(name); }
    public String getWorkspaceId() { return this.core.getWorkspaceId(); }
    public void setWorkspaceId(String id) { this.core.setWorkspaceId(id); }
    public CompoundTag getPersistentData() { return this.core.persistentData; }

    public boolean isValidSlot(int slot) {
        return slot >= 1 && slot <= this.mainframeStorage.getSlots();
    }

    public void updateResourceUsages() {
        if (level == null || level.isClientSide) return;

        for (Map.Entry<String, IResourceProvider> entry : this.core.resourceProviders.entrySet()) {
            this.core.resourceUsages.put(entry.getKey(), entry.getValue().getAmount());
        }

        for (IMainframeExtension ext : this.extensions.values()) {
            ext.updateResourceUsages(this.core.resourceUsages);
        }
    }

    // ==========================================
    // メインフレームの構成（S-2。DESIGN_PLAN.md A §5.3・B §5.6）
    // ==========================================

    /**
     * 組み立てる。{@link MainframeScanner} が形を確かめ、すべての部品に親機の位置を書いた後に呼ぶ。
     */
    public void assembleMainframe(List<BlockPos> parts) {
        if (level == null || level.isClientSide) return;

        this.isMainframeMaster = true;
        this.structureChecked = true;
        applyStructure(MainframeStructure.scan(level, worldPosition, parts));

        for (BlockPos partPos : this.mainframeParts) {
            BlockEntity be = level.getBlockEntity(partPos);
            if (be instanceof com.nishiyu.lunex.common.block.DatabaseBlockEntity db) {
                java.util.List<ItemStack> recoveredItems = db.extractAllItems();
                for (ItemStack stack : recoveredItems) {
                    ItemStack remainder = this.mainframeStorage.insertItem(0, stack, false);
                    if (!remainder.isEmpty()) {
                        net.minecraft.world.Containers.dropItemStack(level, partPos.getX(), partPos.getY(), partPos.getZ(), remainder);
                    }
                }
            }
        }

        updateResourceUsages();

        for (IMainframeExtension ext : this.extensions.values()) {
            ext.onAssembled(this);
        }

        if (this.core.script() != null) {
            this.core.script().system("[System] Mainframe assembled.");
            this.core.script().system("[System] CPUs: " + this.mainframeMachines + ", Item Capacity: " + this.mainframeStorage.getCapacity());
            this.core.script().reconfigured();
        }

        this.setChanged();
        this.sync();
    }

    /** 今の構成（保存してあったもの、または最後に組み立てたもの）。 */
    private MainframeStructure structure() {
        return new MainframeStructure(List.copyOf(this.mainframeParts), this.core.features(), Map.copyOf(this.core.resourceCapacities),
                Map.copyOf(this.componentPositions), Set.copyOf(this.extensions.keySet()));
    }

    /** 構成を入れ替える。部品の位置・機能・容量・拡張を書くのは、ここと読み込みと解体だけ。 */
    private void applyStructure(MainframeStructure next) {
        this.mainframeParts.clear();
        this.mainframeParts.addAll(next.parts());
        this.mainframeMachines = next.parts().size();
        this.partChunks = null;
        this.componentPositions.clear();
        this.componentPositions.putAll(next.positions());
        this.core.setFeatures(next.features());
        this.core.resourceCapacities.clear();
        this.core.resourceCapacities.putAll(next.capacities());

        this.extensions.keySet().retainAll(next.extensions());
        for (ResourceLocation id : next.extensions()) {
            if (this.extensions.containsKey(id)) continue;
            IMainframeExtension ext = MainframeExtensionRegistry.createInstance(id);
            if (ext != null) this.extensions.put(id, ext);
        }
        applyCapacities();
    }

    private void applyCapacities() {
        this.mainframeStorage.updateCapacity((int) Math.min(Integer.MAX_VALUE, this.core.resourceCapacities.getOrDefault("item", 0L)));
        this.energyStorage.setCapacity((int) Math.min(Integer.MAX_VALUE, this.core.resourceCapacities.getOrDefault("energy", 0L)));
    }

    /**
     * 親機と部品のチャンクが、すべて使えるか（読み込ませない）。そろっている間だけ、メインフレームの処理とプログラムが進む。
     * 部品は親機のとなりのチャンクまでにしかないので、親機が tick していれば、部品のチャンクも読み込みの途中にある。
     */
    public boolean partsLoaded() {
        if (this.level == null) return false;
        if (this.partChunks == null) {
            Set<Long> chunks = new LinkedHashSet<>();
            chunks.add(ChunkPos.asLong(this.worldPosition));
            for (BlockPos p : this.mainframeParts) if (MainframeStructure.inReach(this.worldPosition, p)) chunks.add(ChunkPos.asLong(p));
            this.partChunks = chunks.stream().mapToLong(Long::longValue).toArray();
        }
        for (long c : this.partChunks) if (!LoadedChunks.isLoaded(this.level, ChunkPos.getX(c), ChunkPos.getZ(c))) return false;
        return true;
    }

    /** 構成を確かめ終えたか。読み込みの後、部品がそろうまでは false で、プログラムを動かさない。 */
    public boolean isStructureReady() {
        return !this.isMainframeMaster || this.structureChecked;
    }

    /**
     * 読み込んだ構成を、実際の部品と比べる。違えば実際のほうに合わせて、端末に知らせる。
     * 機能を書いていない古いデータと、容量の決まりだけが変わったとき（MOD の更新）は、知らせずに作り直す。
     */
    private void checkStructure() {
        if (this.structureChecked || !this.isMainframeMaster) return;
        this.structureChecked = true;
        MainframeStructure saved = structure();
        MainframeStructure actual = MainframeStructure.scan(this.level, this.worldPosition, this.mainframeParts);
        if (actual.equals(saved)) return;
        boolean moved = !actual.positions().equals(saved.positions()) || !actual.features().equals(saved.features());
        applyStructure(actual);
        updateResourceUsages();
        for (IMainframeExtension ext : this.extensions.values()) ext.onAssembled(this);
        if (moved && this.featuresSaved && this.core.script() != null) this.core.script().structureChanged(saved.features(), actual.features());
        this.featuresSaved = true;
        this.setChanged();
        this.sync();
    }

    public void disassembleMainframe() {
        if (level == null || level.isClientSide || !isMainframeMaster) return;

        for (IMainframeExtension ext : this.extensions.values()) {
            ext.onDisassembled(this);
        }

        if (this.core.script() != null) {
            this.core.script().system("[System] CRITICAL: Mainframe connection lost. Disassembled.");
        }

        MainframeScanner.updateMainframeVisuals(level, this.mainframeParts, false);

        List<com.nishiyu.lunex.common.block.DatabaseBlockEntity> databases = new ArrayList<>();
        for (BlockPos partPos : this.mainframeParts) {
            BlockEntity be = level.getBlockEntity(partPos);
            if (be instanceof com.nishiyu.lunex.common.block.DatabaseBlockEntity db) {
                databases.add(db);
            }
        }

        databases.sort((d1, d2) -> {
            int p1 = d1.getPersistentData().contains("Priority") ? d1.getPersistentData().getInt("Priority") : 1;
            int p2 = d2.getPersistentData().contains("Priority") ? d2.getPersistentData().getInt("Priority") : 1;
            return Integer.compare(p1, p2);
        });

        if (!databases.isEmpty()) {
            List<ItemStack> allItems = new ArrayList<>();
            for (ItemStack stack : this.mainframeStorage.getStacks()) {
                if (!stack.isEmpty()) {
                    allItems.add(stack.copy());
                }
            }
            this.mainframeStorage.getStacks().clear();

            for (ItemStack stack : allItems) {
                ItemStack remainder = stack;
                for (com.nishiyu.lunex.common.block.DatabaseBlockEntity db : databases) {
                    if (remainder.isEmpty()) break;
                    remainder = db.insertItem(remainder, false);
                }

                if (!remainder.isEmpty()) {
                    net.minecraft.world.Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), remainder);
                }
            }
        } else {
            for (ItemStack stack : this.mainframeStorage.getStacks()) {
                if (!stack.isEmpty()) {
                    net.minecraft.world.Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), stack);
                }
            }
            this.mainframeStorage.getStacks().clear();
        }

        for (BlockPos pos : this.mainframeParts) {
            BlockEntity be = level.getBlockEntity(pos);
            if (be instanceof IMainframePart part) {
                part.setMasterPos(null);
                if (part instanceof MainframeAdapterBlockEntity adapter) {
                    adapter.restoreOriginalBlock();
                }
                BlockState state = level.getBlockState(pos);
                level.sendBlockUpdated(pos, state, state, 3);
            }
        }

        this.isMainframeMaster = false;
        this.structureChecked = true;
        this.mainframeParts.clear();
        this.partChunks = null;
        this.mainframeMachines = 1;

        this.core.resourceCapacities.clear();
        this.core.resourceUsages.clear();

        this.mainframeStorage.updateCapacity(0);
        this.energyStorage.setCapacity(0);

        this.componentPositions.clear();
        this.core.setFeatures(Set.of());

        this.setChanged();
        this.sync();
    }

    @Override
    public void onLoad() {
        super.onLoad();
        // スクリプトの実行状態は loadAdditional で受け取り、最初の tick で戻す（MachineHost）
    }

    public static void tick(Level level, BlockPos pos, BlockState state, SimpleMachineBlockEntity entity) {
        if (level.isClientSide || entity.core == null || entity.core.isDisposed()) return;

        if (entity.isMainframeMaster && entity.partsLoaded()) {
            entity.checkStructure();
            if (entity.core.hasFeature(MainframeConstants.FEATURE_ROUTER)) {
                entity.core.virtualStorage.tick(level);
            }
            for (IMainframeExtension ext : entity.extensions.values()) {
                ext.tick(level, entity);
            }
        }

        var script = entity.core.script();
        if (script != null) script.tick();
    }

    @Override
    public void setRemoved() {
        if (this.core != null) this.core.dispose();
        super.setRemoved();
    }

    public void sync() {
        if (this.level != null && !this.level.isClientSide) {
            this.level.sendBlockUpdated(this.worldPosition, this.getBlockState(), this.getBlockState(), 3);
        }
    }

    @Override
    protected void saveAdditional(@NotNull CompoundTag tag, HolderLookup.@NotNull Provider registries) {
        super.saveAdditional(tag, registries);

        if (this.core != null) {
            tag.putUUID("MachineId", this.core.machineId);

            CompoundTag capTag = new CompoundTag();
            for (Map.Entry<String, Long> entry : this.core.resourceCapacities.entrySet()) capTag.putLong(entry.getKey(), entry.getValue());
            tag.put("ResourceCapacities", capTag);

            ListTag features = new ListTag();
            for (String f : this.core.features()) features.add(StringTag.valueOf(f));
            tag.put(TAG_FEATURES, features);

            CompoundTag usageTag = new CompoundTag();
            for (Map.Entry<String, Long> entry : this.core.resourceUsages.entrySet()) usageTag.putLong(entry.getKey(), entry.getValue());
            tag.put("ResourceUsages", usageTag);

            tag.put("PersistentData", this.core.persistentData);
        }

        tag.putBoolean("IsMainframeMaster", this.isMainframeMaster);
        tag.putInt("MainframeMachines", this.mainframeMachines);

        CompoundTag posTag = new CompoundTag();
        for (Map.Entry<String, List<BlockPos>> entry : this.componentPositions.entrySet()) {
            long[] arr = new long[entry.getValue().size()];
            for (int i = 0; i < entry.getValue().size(); i++) {
                arr[i] = entry.getValue().get(i).asLong();
            }
            posTag.putLongArray(entry.getKey(), arr);
        }
        tag.put("ComponentPositions", posTag);

        if (this.masterPos != null) tag.putLong("MasterPos", this.masterPos.asLong());
        // スクリプトの実行状態（クライアントへの更新には載せない）
        if (!this.writingUpdateTag && this.core != null && this.core.script() != null) this.core.script().save(tag);
        tag.put("MainframeStorage", this.mainframeStorage.serializeNBT(registries));
        tag.put("Energy", this.energyStorage.serializeNBT(registries));

        CompoundTag extTag = new CompoundTag();
        for (Map.Entry<ResourceLocation, IMainframeExtension> entry : this.extensions.entrySet()) {
            extTag.put(entry.getKey().toString(), entry.getValue().serializeNBT(registries));
        }
        tag.put("MainframeExtensions", extTag);

        if (!this.mainframeParts.isEmpty()) {
            long[] partsArray = new long[this.mainframeParts.size()];
            for (int i = 0; i < this.mainframeParts.size(); i++) partsArray[i] = this.mainframeParts.get(i).asLong();
            tag.putLongArray("MainframeParts", partsArray);
        }
    }

    @Override
    protected void loadAdditional(@NotNull CompoundTag tag, HolderLookup.@NotNull Provider registries) {
        super.loadAdditional(tag, registries);

        UUID loadedId = tag.contains("MachineId") ? tag.getUUID("MachineId") : UUID.randomUUID();
        if (this.core == null || !this.core.machineId.equals(loadedId)) {
            this.core = new MainframeCore(loadedId);
            this.core.bind(this);
            // ※再生成時はリソースプロバイダーの再登録を確実に行う
            this.core.registerResourceProvider("item", new IResourceProvider() {
                @Override public long getAmount() { return mainframeStorage.getTotalItems(); }
                @Override public long getCapacity() { return mainframeStorage.getCapacity(); }
            });
            this.core.registerResourceProvider("energy", new IResourceProvider() {
                @Override public long getAmount() { return energyStorage.getEnergyStored(); }
                @Override public long getCapacity() { return energyStorage.getMaxEnergyStored(); }
            });
        }

        updateDataFromTag(tag);
        this.featuresSaved = tag.contains(TAG_FEATURES);
        this.structureChecked = !this.isMainframeMaster;
        // 実行状態はサーバーの保存データにだけある（クライアントへの更新には載せない）
        if (tag.contains("LunexScript") && this.core.script() != null) this.core.script().load(tag);

        applyCapacities();

        if (tag.contains("MasterPos")) this.masterPos = BlockPos.of(tag.getLong("MasterPos"));
        if (tag.contains("MainframeStorage")) {
            this.mainframeStorage.deserializeNBT(registries, tag.getCompound("MainframeStorage"));
        }
        if (tag.contains("Energy")) {
            this.energyStorage.deserializeNBT(registries, Objects.requireNonNull(tag.get("Energy")));
        }

        if (tag.contains("MainframeExtensions")) {
            CompoundTag extTag = tag.getCompound("MainframeExtensions");
            for (String keyStr : extTag.getAllKeys()) {
                ResourceLocation extId = ResourceLocation.parse(keyStr);
                IMainframeExtension ext = this.extensions.get(extId);
                if (ext == null) {
                    ext = MainframeExtensionRegistry.createInstance(extId);
                    if (ext != null) {
                        this.extensions.put(extId, ext);
                    }
                }
                if (ext != null) {
                    ext.deserializeNBT(extTag.getCompound(keyStr), registries);
                }
            }
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.@NotNull Provider provider) {
        CompoundTag tag = super.getUpdateTag(provider);
        this.writingUpdateTag = true;
        try {
            saveAdditional(tag, provider);
        } finally {
            this.writingUpdateTag = false;
        }
        if (this.core != null && this.core.script() != null) this.core.script().writeClientData(tag);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void onDataPacket(@NotNull Connection net, @NotNull ClientboundBlockEntityDataPacket pkt, HolderLookup.@NotNull Provider lookupProvider) {
        super.onDataPacket(net, pkt, lookupProvider);
        CompoundTag tag = pkt.getTag();
        if (tag != null) {
            updateDataFromTag(tag);
            applyCapacities();
        }
    }

    private void updateDataFromTag(CompoundTag tag) {
        if (this.core == null) return;

        if (tag.contains("TerminalLog")) {
            this.core.clientTerminalLog.clear();
            ListTag logTag = tag.getList("TerminalLog", 8);
            for (int i = 0; i < logTag.size(); i++) this.core.clientTerminalLog.add(logTag.getString(i));
        }
        if (tag.contains("Suggestions")) {
            this.core.clientSuggestions.clear();
            ListTag suggestTag = tag.getList("Suggestions", 8);
            for (int i = 0; i < suggestTag.size(); i++) this.core.clientSuggestions.add(suggestTag.getString(i));
        }
        if (tag.contains("ScriptRunning")) this.core.clientRunning = tag.getBoolean("ScriptRunning");
        if (tag.contains("ScriptPermissions")) {
            this.core.clientScriptPermissions.clear();
            ListTag l = tag.getList("ScriptPermissions", 8);
            for (int i = 0; i < l.size(); i++) this.core.clientScriptPermissions.add(l.getString(i));
        }
        if (tag.contains("PersistentData")) this.core.persistentData.merge(tag.getCompound("PersistentData"));

        if (tag.contains("IsMainframeMaster")) this.isMainframeMaster = tag.getBoolean("IsMainframeMaster");
        if (tag.contains("MainframeMachines")) this.mainframeMachines = tag.getInt("MainframeMachines");

        this.core.resourceCapacities.clear();
        if (tag.contains("ResourceCapacities")) {
            CompoundTag capTag = tag.getCompound("ResourceCapacities");
            for (String key : capTag.getAllKeys()) this.core.resourceCapacities.put(key, capTag.getLong(key));
        }

        this.core.resourceUsages.clear();
        if (tag.contains("ResourceUsages")) {
            CompoundTag usageTag = tag.getCompound("ResourceUsages");
            for (String key : usageTag.getAllKeys()) this.core.resourceUsages.put(key, usageTag.getLong(key));
        }

        if (tag.contains(TAG_FEATURES)) {
            ListTag list = tag.getList(TAG_FEATURES, 8);
            List<String> features = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) features.add(list.getString(i));
            this.core.setFeatures(features);
        }

        if (tag.contains("MainframeParts")) {
            this.partChunks = null;
            this.mainframeParts.clear();
            for (long l : tag.getLongArray("MainframeParts")) this.mainframeParts.add(BlockPos.of(l));
        }

        this.componentPositions.clear();
        if (tag.contains("ComponentPositions")) {
            CompoundTag posTag = tag.getCompound("ComponentPositions");
            for (String key : posTag.getAllKeys()) {
                long[] arr = posTag.getLongArray(key);
                List<BlockPos> list = new ArrayList<>(arr.length);
                for (long l : arr) list.add(BlockPos.of(l));
                this.componentPositions.put(key, list);
            }
        }
    }
}