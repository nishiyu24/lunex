package com.nishiyu.lunex.machine.frame;

import com.nishiyu.lunex.common.block.SimpleMachineBlockEntity;
import com.nishiyu.lunex.network.mcnet.VirtualStorage;
import net.minecraft.nbt.CompoundTag;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class MainframeCore {
    public UUID machineId;
    /** このマシンの Lunex Script（サーバーだけ。最初に使うときに作る）。 */
    private com.nishiyu.lunex.script.machine.MachineHost script;
    public CompoundTag persistentData = new CompoundTag();

    // クライアント同期用のログ・サジェスト
    public final List<String> clientTerminalLog = new ArrayList<>();
    public final List<String> clientSuggestions = new ArrayList<>();
    /** クライアント: サーバーで動いているか・権限（エディタと画面の表示に使う）。 */
    public boolean clientRunning;
    public final Set<String> clientScriptPermissions = new HashSet<>();

    /** 部品が持つ機能（使える Lunex Script の名前は台帳がこの機能から決める）。書くのは、組み立てと読み込みを行う {@link SimpleMachineBlockEntity} だけ。 */
    private Set<String> features = Set.of();

    public Set<String> features() {
        return features;
    }

    public boolean hasFeature(String feature) {
        return features.contains(feature);
    }

    /** 組み立て・読み込み・解体の結果を入れる（{@link SimpleMachineBlockEntity} だけが呼ぶ）。 */
    public void setFeatures(Collection<String> next) {
        features = Collections.unmodifiableSet(new TreeSet<>(next));
    }

    /** 有効な機能で使える Lunex Script の名前空間（台帳から派生。表示用）。 */
    public List<String> activeScriptApis() {
        return com.nishiyu.lunex.script.machine.MachineScripts.namespaces(features, clientPermissions());
    }

    /** クライアント: サーバーから届いた権限（{@code ScriptPermissions}）。読めない名前は無視する。 */
    public Set<com.nishiyu.lunex.script.lang.decl.Permission> clientPermissions() {
        Set<com.nishiyu.lunex.script.lang.decl.Permission> out = java.util.EnumSet.noneOf(com.nishiyu.lunex.script.lang.decl.Permission.class);
        for (String p : clientScriptPermissions) {
            try {
                out.add(com.nishiyu.lunex.script.lang.decl.Permission.valueOf(p));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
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
        if (this.script != null) this.script.dispose();
        this.boundEntity = null;
    }

    // ==========================================
    // 実行・停止（Lunex Script。PL-6）
    // ==========================================

    /** このマシンのスクリプトのホスト（サーバーで、結び付いた BE があるときだけ。なければ null）。 */
    public com.nishiyu.lunex.script.machine.MachineHost script() {
        if (this.script == null && this.boundEntity != null && !this.disposed
                && (this.boundEntity.getLevel() == null || !this.boundEntity.getLevel().isClientSide)) {
            this.script = new com.nishiyu.lunex.script.machine.MachineHost(this.boundEntity);
        }
        return this.script;
    }

    public boolean isRunning() {
        if (this.boundEntity != null && this.boundEntity.getLevel() != null && this.boundEntity.getLevel().isClientSide) return this.clientRunning;
        return this.script != null && this.script.isRunning();
    }

    /** 起動プログラムで起動する（動いていれば起動し直す）か、止める。 */
    public void setRunning(boolean running) {
        var host = script();
        if (host == null) return;
        if (running) host.start("");
        else host.stop();
        if (this.boundEntity != null && this.boundEntity.getLevel() != null && !this.boundEntity.getLevel().isClientSide) {
            this.boundEntity.setChanged();
            this.boundEntity.sync();
        }
    }

    /** 容量・使用量を提供するメインフレーム部品（リソース集計用）。 */
    public interface IResourceProvider {
        long getAmount();
        long getCapacity();
    }
}