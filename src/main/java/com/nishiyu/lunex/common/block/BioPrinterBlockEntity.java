package com.nishiyu.lunex.common.block;

import com.nishiyu.lunex.common.registry.ModRegistries;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BioMobGenerator;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.traits.TraitRegistry;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import com.nishiyu.lunex.bio.menu.bioprinter.BioPrinterMenu;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.energy.EnergyStorage;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class BioPrinterBlockEntity extends BlockEntity implements MenuProvider {

    public final ItemStackHandler itemHandler = new ItemStackHandler(1) {
        @Override
        protected void onContentsChanged(int slot) {
            setChanged();
        }
    };

    /** 1 回に受け取れるのは 1,000 FE まで。 */
    public final EnergyStorage energyStorage = new EnergyStorage(100000, 1000, 100000) {
        @Override
        public int receiveEnergy(int amount, boolean simulate) {
            int received = super.receiveEnergy(amount, simulate);
            if (received > 0 && !simulate) setChanged();
            return received;
        }

        @Override
        public int extractEnergy(int amount, boolean simulate) {
            int extracted = super.extractEnergy(amount, simulate);
            if (extracted > 0 && !simulate) setChanged();
            return extracted;
        }
    };

    public final ContainerData dataAccess = new ContainerData() {
        @Override
        public int get(int index) {
            return switch (index) {
                case 0 -> energyStorage.getEnergyStored();
                case 1 -> currentTotal;
                case 2 -> maxMaterials;
                case 3 -> getMachinePoints();
                case 4 -> getAnimalPoints();
                case 5 -> getMonsterPoints();
                case 6 -> 0;
                case 7 -> (int) (getTotalFailureRate() * 100);
                case 8 -> TraitRegistry.getBaseMaxTraits(materialCounts);
                // ビヘイビアの解放状態はクライアントが同期済みの素材から台帳で判定する（旧 12 番の int マスクは 32 個上限のため廃止）
                default -> 0;
            };
        }

        @Override
        public void set(int index, int value) {
        }

        @Override
        public int getCount() {
            return 16;
        }
    };

    private final Map<String, Integer> materialCounts = new HashMap<>();
    /** 選択中のビヘイビア・特性の ID（選択順）。保存・通信も ID 文字列で行う（決定 LK）。 */
    private final List<ResourceLocation> selectedBehaviors = new ArrayList<>();
    private final List<ResourceLocation> selectedTraits = new ArrayList<>();
    /** 作るモブに載せる共有 AI の ID（PE-6。空ならなし）。 */
    private String aiId = "";
    /** 選べる共有 AI の ID（クライアントの写し。サーバーは {@code AiDefinitions} から作って更新タグで送る。保存しない）。 */
    private final List<String> aiChoices = new ArrayList<>();
    private int currentTotal = 0;
    private int maxMaterials = 100;
    private float failureRate = 0.0f;

    public BioPrinterBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistries.BIO_PRINTER_BE.get(), pos, state);
    }

    public static void tick(Level level, BlockPos pos, BlockState state, BioPrinterBlockEntity entity) {
        if (level.isClientSide) return;

        ItemStack stack = entity.itemHandler.getStackInSlot(0);

        if (!stack.isEmpty()) {
            if (entity.currentTotal < entity.maxMaterials && entity.isValidMaterial(stack)) {
                int consumeCount = Math.min(stack.getCount(), entity.maxMaterials - entity.currentTotal);
                if (consumeCount > 0) {
                    for (int i = 0; i < consumeCount; i++) {
                        ItemStack consumed = stack.copy();
                        consumed.setCount(1);
                        entity.processMaterial(consumed);
                    }
                    stack.shrink(consumeCount);
                    entity.setChanged();
                    level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private boolean isValidMaterial(ItemStack stack) {
        Item item = stack.getItem();
        if (TraitRegistry.getAllValidMaterials().contains(item)) return true;
        if (BehaviorSpec.allMaterials().contains(item)) return true;
        if (BioMobGenerator.STATUS_BONUS_ITEMS.contains(item)) return true;
        return false;
    }

    public boolean hasRequiredBaseMaterials() {
        int bones = BioMobGenerator.getCount(this.materialCounts, Items.BONE);
        int meats = BioMobGenerator.getCount(this.materialCounts, Items.ROTTEN_FLESH)
                + BioMobGenerator.getCount(this.materialCounts, Items.BEEF)
                + BioMobGenerator.getCount(this.materialCounts, Items.PORKCHOP)
                + BioMobGenerator.getCount(this.materialCounts, Items.CHICKEN)
                + BioMobGenerator.getCount(this.materialCounts, Items.MUTTON)
                + BioMobGenerator.getCount(this.materialCounts, Items.RABBIT);

        return bones >= 5 && meats >= 5;
    }

    public float getTotalFailureRate() {
        int activeTraitsCount = validSelectedTraits().size();
        float total = this.failureRate + (activeTraitsCount + this.selectedBehaviors.size()) * 0.10f;
        return Math.min(1.0f, Math.max(0.0f, total));
    }

    private void processMaterial(ItemStack stack) {
        Item item = stack.getItem();
        String itemName = BuiltInRegistries.ITEM.getKey(item).toString();
        materialCounts.put(itemName, materialCounts.getOrDefault(itemName, 0) + 1);
        if (stack.is(Items.NETHER_STAR)) this.failureRate += 0.30f;
        if (stack.is(Items.EXPERIENCE_BOTTLE)) this.failureRate -= 0.05f;
        this.currentTotal++;
    }

    private void syncSelection() {
        this.setChanged();
        if (this.level != null) this.level.sendBlockUpdated(this.worldPosition, this.getBlockState(), this.getBlockState(), Block.UPDATE_CLIENTS);
    }

    /** ビヘイビアの選択を切り替える（解放済み・排他・同時選択数の規則は {@link BehaviorSpec#toggled}）。 */
    public void toggleBehavior(ResourceLocation behaviorId) {
        List<ResourceLocation> next = BehaviorSpec.toggled(this.selectedBehaviors, behaviorId, this.materialCounts);
        if (next == null) return;
        this.selectedBehaviors.clear();
        this.selectedBehaviors.addAll(next);
        syncSelection();
    }

    /** 特性の選択を切り替える（解放済みで、切り替え後のポイントが上限内のときだけ）。 */
    public void toggleTrait(ResourceLocation traitId) {
        if (!TraitRegistry.isUnlocked(traitId, this.materialCounts)) return;
        List<ResourceLocation> temp = new ArrayList<>(this.selectedTraits);
        if (!temp.remove(traitId)) temp.add(traitId);
        if (TraitRegistry.getConsumedPoints(temp) <= TraitRegistry.getMaxPoints(this.materialCounts, temp)) {
            this.selectedTraits.clear();
            this.selectedTraits.addAll(temp);
            syncSelection();
        }
    }

    /**
     * 作るモブに載せる共有 AI を選ぶ（PE-6。サーバー）。空文字ならなし。読み込んだ定義（{@link AiDefinitions}）にない ID は拒む。
     *
     * @return 選んだ（拒んだら false）
     */
    public boolean selectAi(String id) {
        String next = id == null ? "" : id.trim();
        if (!next.isEmpty() && AiDefinitions.get(next) == null) return false;
        this.aiId = next;
        syncSelection();
        return true;
    }

    /** 選んだ共有 AI の ID（なければ空文字）。 */
    public String getAiId() {
        return this.aiId;
    }

    /** 選べる共有 AI の ID（クライアントは更新タグで受け取った写し。ID の順）。 */
    public List<String> getAiChoices() {
        if (this.level != null && !this.level.isClientSide) return List.copyOf(AiDefinitions.all().keySet());
        return this.aiChoices;
    }

    /** 選択中で、現在も解放されている特性（レジストリ順）。 */
    private List<ResourceLocation> validSelectedTraits() {
        List<ResourceLocation> valid = new ArrayList<>();
        for (TraitRegistry.Entry e : TraitRegistry.all()) {
            if (this.selectedTraits.contains(e.id()) && TraitRegistry.isUnlocked(e.id(), this.materialCounts)) valid.add(e.id());
        }
        return valid;
    }

    public void forceGenerate() {
        if (this.currentTotal >= this.maxMaterials && this.currentTotal > 0 && this.energyStorage.getEnergyStored() >= 100000 && hasRequiredBaseMaterials()) {
            int extracted = this.energyStorage.extractEnergy(100000, false);
            if (extracted < 100000) {
                return;
            }

            List<ResourceLocation> validBehaviors = new ArrayList<>();
            for (ResourceLocation id : this.selectedBehaviors) if (BehaviorSpec.get(id) != null) validBehaviors.add(id);

            BioMobGenerator.generateMob(this.level, this.worldPosition, this.materialCounts, getTotalFailureRate(), validBehaviors, validSelectedTraits(),
                    this.aiId);
            resetPrinter();
        }
    }

    public void extractMaterials(Player player) {
        if (this.level == null || this.level.isClientSide) return;
        for (Map.Entry<String, Integer> entry : this.materialCounts.entrySet()) {
            String itemName = entry.getKey();
            int count = entry.getValue();
            net.minecraft.resources.ResourceLocation location = net.minecraft.resources.ResourceLocation.parse(itemName);
            Item item = BuiltInRegistries.ITEM.getOptional(location).orElse(Items.AIR);

            if (item != Items.AIR) {
                while (count > 0) {
                    int stackSize = Math.min(count, item.getDefaultMaxStackSize());
                    ItemStack stackToGive = new ItemStack(item, stackSize);
                    if (!player.getInventory().add(stackToGive)) {
                        player.drop(stackToGive, false);
                    }
                    count -= stackSize;
                }
            }
        }
        resetPrinter();
    }

    public int getMachinePoints() {
        return BioMobGenerator.getMachinePoints(this.materialCounts);
    }

    public int getMonsterPoints() {
        return BioMobGenerator.getMonsterPoints(this.materialCounts);
    }

    public int getAnimalPoints() {
        return BioMobGenerator.getAnimalPoints(this.materialCounts);
    }

    public int getAbilityMask() {
        return BioMobGenerator.getAbilityMask(this.materialCounts);
    }

    public Map<String, Integer> getMaterialCounts() {
        return this.materialCounts;
    }

    public List<ResourceLocation> getSelectedBehaviors() {
        return this.selectedBehaviors;
    }

    public List<ResourceLocation> getSelectedTraits() {
        return this.selectedTraits;
    }

    private void resetPrinter() {
        this.materialCounts.clear();
        this.currentTotal = 0;
        this.maxMaterials = 100;
        this.failureRate = 0.0f;
        this.selectedBehaviors.clear();
        this.selectedTraits.clear();
        this.aiId = "";
        this.setChanged();
        if (this.level != null && !this.level.isClientSide) {
            this.level.sendBlockUpdated(this.worldPosition, this.getBlockState(), this.getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = super.getUpdateTag(registries);
        saveAdditional(tag, registries);
        // 選べる共有 AI の一覧（クライアントの選択欄に使う。ワールドには保存しない）
        ListTag choices = new ListTag();
        for (String id : AiDefinitions.all().keySet()) choices.add(StringTag.valueOf(id));
        tag.put("AiChoices", choices);
        return tag;
    }

    @Nullable
    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("CurrentTotal", this.currentTotal);
        tag.putInt("MaxMaterials", this.maxMaterials);
        tag.putFloat("FailureRate", this.failureRate);
        tag.putInt("Energy", this.energyStorage.getEnergyStored());
        tag.put("SelectedBehaviorIds", idList(this.selectedBehaviors));
        tag.put("SelectedTraitIds", idList(this.selectedTraits));
        if (!this.aiId.isEmpty()) tag.putString("AiId", this.aiId);
        tag.put("Inventory", this.itemHandler.serializeNBT(registries));

        CompoundTag materialsTag = new CompoundTag();
        for (Map.Entry<String, Integer> entry : materialCounts.entrySet()) {
            materialsTag.putInt(entry.getKey(), entry.getValue());
        }
        tag.put("Materials", materialsTag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.currentTotal = tag.getInt("CurrentTotal");
        this.maxMaterials = tag.getInt("MaxMaterials");
        this.failureRate = tag.getFloat("FailureRate");

        // 選択は ID 文字列で保存する（名前空間の付いた ID だけを読む）
        this.selectedBehaviors.clear();
        if (tag.contains("SelectedBehaviorIds")) this.selectedBehaviors.addAll(readIds(tag.getList("SelectedBehaviorIds", Tag.TAG_STRING)));

        this.selectedTraits.clear();
        if (tag.contains("SelectedTraitIds")) this.selectedTraits.addAll(readIds(tag.getList("SelectedTraitIds", Tag.TAG_STRING)));

        this.aiId = tag.getString("AiId");
        if (tag.contains("AiChoices")) {
            this.aiChoices.clear();
            ListTag choices = tag.getList("AiChoices", Tag.TAG_STRING);
            for (int i = 0; i < choices.size(); i++) this.aiChoices.add(choices.getString(i));
        }

        // 受け取りの上限（1 回 1,000 FE）を通さずに戻す（S-2）
        if (tag.contains("Energy", Tag.TAG_INT)) this.energyStorage.deserializeNBT(registries, tag.get("Energy"));
        if (tag.contains("Inventory")) this.itemHandler.deserializeNBT(registries, tag.getCompound("Inventory"));

        this.materialCounts.clear();
        if (tag.contains("Materials")) {
            CompoundTag materialsTag = tag.getCompound("Materials");
            for (String key : materialsTag.getAllKeys()) {
                this.materialCounts.put(key, materialsTag.getInt(key));
            }
        }
    }

    private static ListTag idList(List<ResourceLocation> ids) {
        ListTag list = new ListTag();
        for (ResourceLocation id : ids) list.add(StringTag.valueOf(id.toString()));
        return list;
    }

    private static List<ResourceLocation> readIds(ListTag list) {
        List<ResourceLocation> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            ResourceLocation id = com.nishiyu.lunex.common.registry.ModRegistries.parseId(list.getString(i));
            if (id != null && !out.contains(id)) out.add(id);
        }
        return out;
    }

    @Override
    public Component getDisplayName() {
        return Component.literal("Bio Printer");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inv, Player player) {
        syncSelection(); // 開くたびに選べる共有 AI の一覧を送り直す（定義の読み直しに追従する）
        return new BioPrinterMenu(id, inv, this, this.dataAccess);
    }
}