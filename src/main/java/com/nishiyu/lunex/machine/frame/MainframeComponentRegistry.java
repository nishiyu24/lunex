package com.nishiyu.lunex.machine.frame;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.api.IMainframeAPI;
import com.nishiyu.lunex.api.IMainframeAPI.LuaAPIRegistry;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.machine.frame.MainframeActionProviders.CrafterActionProvider;
import com.nishiyu.lunex.machine.frame.MainframeActionProviders.DatabaseActionProvider;
import com.nishiyu.lunex.machine.frame.MainframeActionProviders.FurnaceActionProvider;
import com.nishiyu.lunex.machine.frame.MainframeActionProviders.IMainframeActionProvider;
import com.nishiyu.lunex.machine.frame.MainframeActionProviders.MachineActionProvider;
import com.nishiyu.lunex.machine.frame.MainframeActionProviders.ProbeActionProvider;
import com.nishiyu.lunex.machine.frame.MainframeActionProviders.ScreenActionProvider;
import com.nishiyu.lunex.machine.frame.MainframeExtensions.FurnaceExtension; // ★追加
import com.nishiyu.lunex.machine.frame.MainframeExtensions.IMainframeExtension;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public class MainframeComponentRegistry {
    private static final Map<Block, MainframeComponentData> REGISTRY = new ConcurrentHashMap<>();

    public static void register(Block block, MainframeComponentData data) {
        REGISTRY.put(block, data);
        data.getExtensions().forEach(MainframeExtensionRegistry::register);
        data.getLuaAPIs().forEach(LuaAPIRegistry::register);
    }

    public static MainframeComponentData get(Block block) { return REGISTRY.get(block); }
    public static boolean isRegistered(Block block) { return REGISTRY.containsKey(block); }
    public static Map<Block, MainframeComponentData> getAll() { return REGISTRY; }

    public static void registerCoreComponents() {

        register(ModRegistries.ROUTER_BLOCK.get(), MainframeComponentData.builder()
                .maxCount(1)
                .addFeature(MainframeConstants.FEATURE_ROUTER)
                .addApi(MainframeConstants.API_NET)
                .addApi(MainframeConstants.API_ROUTER)
                .addApi(MainframeConstants.API_STORAGE)
                .addPlacement(MainframeConstants.PLACEMENT_INSIDE)
                .build());

        register(ModRegistries.DATABASE_BLOCK.get(), MainframeComponentData.builder()
                .maxCount(16)
                .addFeature(MainframeConstants.FEATURE_DATABASE)
                .addApi(MainframeConstants.API_DATABASE)
                .addApi(MainframeConstants.API_FS)
                .addPlacement(MainframeConstants.PLACEMENT_INSIDE)
                .addResourceCapacity("item", 3000)
                .setActionProvider(new DatabaseActionProvider())
                .build());

        register(ModRegistries.SPEAKER_BLOCK.get(), MainframeComponentData.builder()
                .maxCount(8)
                .addFeature(MainframeConstants.FEATURE_SPEAKER)
                .addApi(MainframeConstants.API_SPEAKER)
                .addPlacement(MainframeConstants.PLACEMENT_FACE)
                .addPlacement(MainframeConstants.PLACEMENT_EDGE)
                .build());

        register(ModRegistries.PROBE_BLOCK.get(), MainframeComponentData.builder()
                .maxCount(32)
                .addFeature(MainframeConstants.FEATURE_PROBE)
                .addFeature("IO_PORT")
                .addApi(MainframeConstants.API_RS)
                .addApi(MainframeConstants.API_INVENTORY)
                .addApi("net")
                .addPlacement(MainframeConstants.PLACEMENT_EDGE)
                .addPlacement(MainframeConstants.PLACEMENT_FACE)
                .setActionProvider(new ProbeActionProvider())
                .build());

        register(ModRegistries.SCREEN_BLOCK.get(), MainframeComponentData.builder()
                .maxCount(9999)
                .addFeature(MainframeConstants.FEATURE_SCREEN)
                .addApi(MainframeConstants.API_SCREEN)
                .addPlacement(MainframeConstants.PLACEMENT_FACE)
                .addPlacement(MainframeConstants.PLACEMENT_EDGE)
                .setActionProvider(new ScreenActionProvider())
                .build());

        register(Blocks.CRAFTER, MainframeComponentData.builder()
                .maxCount(4)
                .addFeature("lunex:crafter")
                .addApi("crafter")
                .addPlacement(MainframeConstants.PLACEMENT_FACE)
                .addPlacement(MainframeConstants.PLACEMENT_INSIDE)
                .setActionProvider(new CrafterActionProvider())
                .addExtension(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "crafter"), com.nishiyu.lunex.machine.frame.MainframeExtensions.CrafterExtension::new)
                .build());


        register(Blocks.FURNACE, MainframeComponentData.builder()
                .maxCount(4)
                .addFeature("lunex:furnace")
                .addApi("furnace")
                .addPlacement(MainframeConstants.PLACEMENT_FACE)
                .addPlacement(MainframeConstants.PLACEMENT_INSIDE)
                .setActionProvider(new FurnaceActionProvider())
                .addExtension(ResourceLocation.fromNamespaceAndPath(Lunex.MODID, "furnace"), FurnaceExtension::new)
                .build());

        register(ModRegistries.MACHINE_FRAME.get(), MainframeComponentData.builder()
                .maxCount(9999)
                .addFeature("CPU_CORE")
                .addPlacement(MainframeConstants.PLACEMENT_EDGE)
                .addPlacement(MainframeConstants.PLACEMENT_FACE)
                .addPlacement(MainframeConstants.PLACEMENT_INSIDE)
                .build());

        register(ModRegistries.SIMPLE_MACHINE.get(), MainframeComponentData.builder()
                .maxCount(10)
                .addPlacement(MainframeConstants.PLACEMENT_EDGE)
                .addPlacement(MainframeConstants.PLACEMENT_FACE)
                .addResourceCapacity("energy", 10000)
                .setActionProvider(new MachineActionProvider())
                .build());

        register(ModRegistries.MAINFRAME_ADAPTER_BLOCK.get(), MainframeComponentData.builder()
                .maxCount(9999)
                .addPlacement(MainframeConstants.PLACEMENT_EDGE)
                .addPlacement(MainframeConstants.PLACEMENT_FACE)
                .addPlacement(MainframeConstants.PLACEMENT_INSIDE)
                .build());
    }

    public static class MainframeComponentData {
        private final int maxCount;
        private final Set<String> features;
        private final Set<String> apis;
        private final Set<String> placements;
        private final Map<String, Long> resourceCapacities;

        private final IMainframeActionProvider<?> actionProvider;
        private final Map<ResourceLocation, Supplier<IMainframeExtension>> extensions;
        private final List<IMainframeAPI> luaAPIs;

        private MainframeComponentData(int maxCount, Set<String> features, Set<String> apis, Set<String> placements, Map<String, Long> resourceCapacities, IMainframeActionProvider<?> actionProvider, Map<ResourceLocation, Supplier<IMainframeExtension>> extensions, List<IMainframeAPI> luaAPIs) {
            this.maxCount = maxCount;
            this.features = features;
            this.apis = apis;
            this.placements = placements;
            this.resourceCapacities = resourceCapacities;
            this.actionProvider = actionProvider;
            this.extensions = extensions;
            this.luaAPIs = luaAPIs;
        }

        public int getMaxCount() { return maxCount; }
        public Set<String> getFeatures() { return features; }
        public Set<String> getApis() { return apis; }
        public Set<String> getPlacements() { return placements; }
        public Map<String, Long> getResourceCapacities() { return resourceCapacities; }
        public IMainframeActionProvider<?> getActionProvider() { return actionProvider; }
        public Map<ResourceLocation, Supplier<IMainframeExtension>> getExtensions() { return extensions; }
        public List<IMainframeAPI> getLuaAPIs() { return luaAPIs; }

        public static Builder builder() {
            return new Builder();
        }

        public static class Builder {
            private int maxCount = -1;
            private final Set<String> features = new HashSet<>();
            private final Set<String> apis = new HashSet<>();
            private final Set<String> placements = new HashSet<>();
            private final Map<String, Long> resourceCapacities = new HashMap<>();
            private IMainframeActionProvider<?> actionProvider = null;
            private final Map<ResourceLocation, Supplier<IMainframeExtension>> extensions = new HashMap<>();
            private final List<IMainframeAPI> luaAPIs = new ArrayList<>();

            public Builder maxCount(int count) { this.maxCount = count; return this; }
            public Builder addFeature(String feature) { this.features.add(feature); return this; }
            public Builder addApi(String api) { this.apis.add(api); return this; }
            public Builder addPlacement(String placement) { this.placements.add(placement); return this; }
            public Builder addResourceCapacity(String type, long amount) { this.resourceCapacities.put(type, amount); return this; }

            public Builder setActionProvider(IMainframeActionProvider<?> provider) { this.actionProvider = provider; return this; }
            public Builder addExtension(ResourceLocation id, Supplier<IMainframeExtension> factory) { this.extensions.put(id, factory); return this; }
            public Builder addLuaAPI(IMainframeAPI api) { this.luaAPIs.add(api); return this; }

            public MainframeComponentData build() {
                return new MainframeComponentData(maxCount, features, apis, placements, resourceCapacities, actionProvider, extensions, luaAPIs);
            }
        }
    }

    public static final class MainframeConstants {
        // 既存の FEATURE_, API_ 定数はそのまま残してください
        public static final String FEATURE_DATABASE = "lunex:database";
        public static final String FEATURE_ROUTER   = "lunex:router";
        public static final String FEATURE_PRINTER  = "lunex:printer";
        public static final String FEATURE_PROBE    = "lunex:probe";
        public static final String FEATURE_SCREEN   = "lunex:screen";
        public static final String FEATURE_SPEAKER  = "lunex:speaker";
        public static final String FEATURE_COMMAND  = "lunex:command";

        public static final String API_FS        = "fs";
        public static final String API_NET       = "net";
        public static final String API_ROUTER    = "router";
        public static final String API_PRINTER   = "printer";
        public static final String API_DATABASE  = "database";
        public static final String API_SCREEN    = "screen";
        public static final String API_SPEAKER   = "speaker";
        public static final String API_INVENTORY = "inventory";
        public static final String API_STORAGE   = "storage";
        public static final String API_RS        = "rs";
        public static final String API_DEVICE    = "device";
        public static final String API_MACHINE   = "machine";
        public static final String API_COMMANDS  = "commands";
        public static final String API_HTTP      = "http";
        public static final String API_LAN       = "lan";

        // =========================================
        // ★追加: 構成パーツ配置ルール (Placements)
        // =========================================
        public static final String PLACEMENT_EDGE   = "edge";   // 辺および角（フレームなど）
        public static final String PLACEMENT_FACE   = "face";   // 外面（プローブ、スクリーンなど）
        public static final String PLACEMENT_INSIDE = "inside"; // 内部（ルーター、データベースなど）
    }

    /**
     * メインフレームの内部機能拡張（IMainframeExtension）を管理する公開レジストリ。
     */
    public static class MainframeExtensionRegistry {
        // マルチスレッドでの安全な登録を保証
        private static final Map<ResourceLocation, Supplier<IMainframeExtension>> FACTORIES = new ConcurrentHashMap<>();

        /**
         * アドオン初期化時に、独自の拡張モジュールを登録します。
         */
        public static void register(ResourceLocation id, Supplier<IMainframeExtension> factory) {
            FACTORIES.put(id, factory);
        }

        /**
         * マスターノード生成時に、登録されたすべての拡張を実体化してマップとして返します。
         * （LUNEXコアのSimpleMachineBlockEntity内で自動的に呼ばれます）
         */
        public static Map<ResourceLocation, IMainframeExtension> createAllInstances() {
            Map<ResourceLocation, IMainframeExtension> instances = new ConcurrentHashMap<>();
            for (Map.Entry<ResourceLocation, Supplier<IMainframeExtension>> entry : FACTORIES.entrySet()) {
                instances.put(entry.getKey(), entry.getValue().get());
            }
            return instances;
        }

        /**
         * ★追加: 指定したIDの拡張機能のみを実体化して返します。
         * （構成パーツに応じた動的ロードで使用されます）
         */
        public static IMainframeExtension createInstance(ResourceLocation id) {
            Supplier<IMainframeExtension> factory = FACTORIES.get(id);
            return factory != null ? factory.get() : null;
        }
    }
}