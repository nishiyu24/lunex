package com.nishiyu.lunex.machine.frame;

import com.nishiyu.lunex.lua.CoreMachineServerLuaVM;
import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.network.mcnet.VirtualStorage;
import net.minecraft.nbt.CompoundTag;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class MainframeCore {
    public UUID machineId;
    public CoreMachineServerLuaVM vm;
    public CompoundTag persistentData = new CompoundTag();

    // クライアント同期用のログ・サジェスト
    public final List<String> clientTerminalLog = new ArrayList<>();
    public final List<String> clientSuggestions = new ArrayList<>();

    // マルチブロックによって有効化された機能（有効な Lua API は Lua モジュール台帳がこの機能から決める）
    public final Set<String> activeFeatures = new HashSet<>();

    /** 有効な機能で使える Lua API のグローバル名（台帳から派生。表示用）。 */
    public List<String> activeLuaApis() {
        return com.nishiyu.lunex.lua.LuaBinder.apiGlobals(com.nishiyu.lunex.lua.VmKind.MACHINE,
                spec -> spec.requiredFeature().isEmpty() || activeFeatures.contains(spec.requiredFeature()));
    }

    // リソース管理とプロバイダー
    public final Map<String, Long> resourceCapacities = new ConcurrentHashMap<>();
    public final Map<String, Long> resourceUsages = new ConcurrentHashMap<>();
    public final Map<String, IResourceProvider> resourceProviders = new ConcurrentHashMap<>();

    // 仮想ストレージ (ネットワークルーティングなど)
    // ※もしVirtualStorageのコンストラクタがSimpleMachineBlockEntityを要求している場合は、
    // 将来的にMainframeCoreを受け取るように変更することをお勧めします。
    public VirtualStorage virtualStorage;

    private SimpleMachineBlockEntity boundEntity;
    private boolean disposed = false;

    public MainframeCore(UUID machineId) {
        this.machineId = machineId != null ? machineId : UUID.randomUUID();
    }

    public void bind(SimpleMachineBlockEntity entity) {
        this.boundEntity = entity;
        if (this.virtualStorage == null) {
            this.virtualStorage = new VirtualStorage(entity);
        }
    }

    public SimpleMachineBlockEntity getBoundEntity() {
        return this.boundEntity;
    }

    public void registerResourceProvider(String resourceName, IResourceProvider provider) {
        this.resourceProviders.put(resourceName, provider);
    }

    public long getResourceAmount(String resourceName) {
        IResourceProvider provider = this.resourceProviders.get(resourceName);
        return provider != null ? provider.getAmount() : 0;
    }

    public long getResourceCapacity(String resourceName) {
        IResourceProvider provider = this.resourceProviders.get(resourceName);
        return provider != null ? provider.getCapacity() : 0;
    }

    public String getMachineLabel() { return this.persistentData.getString("NetworkTag"); }
    public void setMachineLabel(String label) {
        this.persistentData.putString("NetworkTag", label != null ? label : "");
        if (boundEntity != null) {
            boundEntity.setChanged();
            boundEntity.sync();
        }
    }

    public String getProgramName() { return this.persistentData.getString("BootProgram"); }
    public void setProgramName(String name) {
        this.persistentData.putString("BootProgram", name != null ? name : "");
        if (boundEntity != null) boundEntity.setChanged();
    }

    public String getWorkspaceId() { return this.persistentData.getString("WorkspaceId"); }
    public void setWorkspaceId(String id) {
        this.persistentData.putString("WorkspaceId", id != null ? id : "");
        if (boundEntity != null) boundEntity.setChanged();
    }

    public boolean isDisposed() {
        return this.disposed;
    }

    public void dispose() {
        if (this.disposed) return;
        this.disposed = true;
        if (this.vm != null) {
            this.vm.stopProgram();
            this.vm = null;
        }
        this.boundEntity = null;
    }

    // ==========================================
    // VM 実行・停止 制御メソッド
    // ==========================================

    public boolean isRunning() {
        return this.vm != null && this.vm.isRunning;
    }

    public void setRunning(boolean running) {
        if (this.vm != null) {
            this.vm.workspaceId = this.getWorkspaceId();
            boolean was = this.vm.isRunning;

            if (running) {
                if (was) this.vm.stopProgram(); // 既に動いていれば一度止める

                String progName = this.getProgramName();
                if (progName != null && !progName.isEmpty()) {
                    String runName = progName.replace(".lua", "");
                    this.vm.startProgram(runName);
                }
            } else if (was) {
                this.vm.stopProgram();
            }

            // クライアントへ状態を同期
            if (this.boundEntity != null && this.boundEntity.getLevel() != null && !this.boundEntity.getLevel().isClientSide) {
                this.boundEntity.setChanged();
                this.boundEntity.sync();
            }
        }
    }

    // ------------------------------------------------------------------
    // VM キャッシュ（旧 CoreMachineVMCache）: machineId ごとに 1 つの VM を共有する
    // ------------------------------------------------------------------

    private static final Map<UUID, CoreMachineServerLuaVM> VM_CACHE = new ConcurrentHashMap<>();

    public static CoreMachineServerLuaVM getOrCreateVM(UUID machineId, SimpleMachineBlockEntity entity) {
        return VM_CACHE.computeIfAbsent(machineId, id -> {
            // シンプルマシン用のVMを作成して返す
            return new CoreMachineServerLuaVM(entity);
        });
    }

    public static void removeVM(UUID machineId) {
        CoreMachineServerLuaVM vm = VM_CACHE.remove(machineId);
        if (vm != null) {
            vm.stopProgram();
        }
    }

    /** 容量・使用量を提供するメインフレーム部品（リソース集計用）。 */
    public interface IResourceProvider {
        long getAmount();
        long getCapacity();
    }
}