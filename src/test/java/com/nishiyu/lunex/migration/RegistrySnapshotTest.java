package com.nishiyu.lunex.migration;

import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 登録内容の不変性ゲート（P1 のパッケージ再編・レジストリ分割で挙動が変わらないことを固定する）。
 * <p>
 * lunex 名前空間の全登録エントリ（ID・実装クラスの単純名・主要プロパティ・BE の対象ブロック・クリエイティブタブの並び）を
 * テキスト化し、{@code src/test/resources/snapshots/registry.txt} と比較する。
 * 登録を意図的に変更したときは {@code -Dlunex.updateSnapshots=true}（環境変数 {@code LUNEX_UPDATE_SNAPSHOTS=true}）で再生成し、差分をレビューすること。
 * <p>
 * パッケージ名は含めない（再編で変わるのが正しいため）。単純名でクラスの取り違えは検出できる。
 */
class RegistrySnapshotTest {

    private static final String NS = "lunex";
    private static final Path SNAPSHOT = Path.of("src", "test", "resources", "snapshots", "registry.txt");

    @Test
    void registrationsMatchSnapshot() throws IOException {
        String actual = buildSnapshot();
        Path file = projectRoot().resolve(SNAPSHOT);
        if (updateRequested() || !Files.exists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, actual, StandardCharsets.UTF_8);
            if (!updateRequested()) fail("スナップショットが無かったため生成した: " + file + "（内容を確認して再実行）");
            return;
        }
        String expected = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertEquals(expected, actual, "登録内容がスナップショットと異なる（意図した変更なら再生成して差分をレビュー）");
    }

    static String buildSnapshot() {
        StringBuilder sb = new StringBuilder();
        List<Block> blocks = entries(BuiltInRegistries.BLOCK);

        section(sb, "block", BuiltInRegistries.BLOCK, b -> {
            BlockState s = b.defaultBlockState();
            return b.getClass().getSimpleName()
                    + " hardness=" + b.defaultDestroyTime()
                    + " resistance=" + b.getExplosionResistance()
                    + " sound=" + s.getSoundType().getBreakSound().getLocation()
                    + " toolRequired=" + s.requiresCorrectToolForDrops()
                    + " occludes=" + s.canOcclude()
                    + " loot=" + b.getLootTable().location()
                    + " hasBE=" + s.hasBlockEntity();
        });
        section(sb, "item", BuiltInRegistries.ITEM, i -> i.getClass().getSimpleName()
                + " maxStack=" + new ItemStack(i).getMaxStackSize()
                + (i instanceof BlockItem bi ? " block=" + BuiltInRegistries.BLOCK.getKey(bi.getBlock()) : ""));
        section(sb, "block_entity_type", BuiltInRegistries.BLOCK_ENTITY_TYPE, t -> {
            List<String> valid = new ArrayList<>();
            for (Block b : blocks) if (t.isValid(b.defaultBlockState())) valid.add(BuiltInRegistries.BLOCK.getKey(b).getPath());
            return "blocks=" + valid;
        });
        section(sb, "menu", BuiltInRegistries.MENU, m -> "");
        section(sb, "entity_type", BuiltInRegistries.ENTITY_TYPE, (EntityType<?> e) -> "size=" + e.getWidth() + "x" + e.getHeight()
                + " category=" + e.getCategory().getName().toLowerCase(Locale.ROOT));
        section(sb, "data_component_type", BuiltInRegistries.DATA_COMPONENT_TYPE, c -> "");
        section(sb, "attachment_type", NeoForgeRegistries.ATTACHMENT_TYPES, a -> "");
        section(sb, "recipe_type", BuiltInRegistries.RECIPE_TYPE, r -> "");
        section(sb, "recipe_serializer", BuiltInRegistries.RECIPE_SERIALIZER, r -> r.getClass().getSimpleName());
        section(sb, "sound_event", BuiltInRegistries.SOUND_EVENT, s -> "");
        section(sb, "creative_mode_tab", BuiltInRegistries.CREATIVE_MODE_TAB, RegistrySnapshotTest::describeTab);
        return sb.toString();
    }

    private static String describeTab(CreativeModeTab tab) {
        tab.buildContents(new CreativeModeTab.ItemDisplayParameters(
                FeatureFlags.DEFAULT_FLAGS, false, RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)));
        List<String> items = new ArrayList<>();
        for (ItemStack stack : tab.getDisplayItems()) items.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        return "title=" + tab.getDisplayName().getString() + " items=" + items;
    }

    private static <T> List<T> entries(Registry<T> registry) {
        List<T> out = new ArrayList<>();
        for (ResourceLocation id : registry.keySet().stream().filter(k -> k.getNamespace().equals(NS)).sorted().toList()) {
            out.add(registry.get(id));
        }
        return out;
    }

    private static <T> void section(StringBuilder sb, String name, Registry<T> registry, Function<T, String> describe) {
        sb.append("[").append(name).append("]\n");
        registry.keySet().stream().filter(k -> k.getNamespace().equals(NS)).sorted().forEach(id -> {
            String detail = describe.apply(registry.get(id));
            sb.append(id.getPath());
            if (!detail.isEmpty()) sb.append(" ").append(detail);
            sb.append("\n");
        });
    }

    private static boolean updateRequested() {
        return Boolean.getBoolean("lunex.updateSnapshots") || "true".equalsIgnoreCase(System.getenv("LUNEX_UPDATE_SNAPSHOTS"));
    }

    static Path projectRoot() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("settings.gradle"))) dir = dir.getParent();
        assertNotNull(dir, "プロジェクトルートが見つからない");
        return dir;
    }
}
