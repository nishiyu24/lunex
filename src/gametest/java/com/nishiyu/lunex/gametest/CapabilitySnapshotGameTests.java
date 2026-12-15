package com.nishiyu.lunex.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Capability 登録の不変性ゲート（P1 でレジストリ・Capability 登録処理を分割しても公開面が変わらないことを固定する）。
 * <p>
 * BlockEntity を持つ lunex ブロックを 1 つずつ単独設置し、ItemHandler / EnergyStorage / FluidHandler の有無と
 * 主要値（スロット数・容量）を面ごと（null＝面指定なし＋6 面）に記録して {@code src/gametest/resources/snapshots/capabilities.txt} と比較する。
 * 意図的に変更したときは環境変数 {@code LUNEX_UPDATE_SNAPSHOTS=true} で再生成し、差分をレビューすること。
 */
@GameTestHolder("lunex")
@PrefixGameTestTemplate(false)
public class CapabilitySnapshotGameTests {

    private static final Path SNAPSHOT = Path.of("src", "gametest", "resources", "snapshots", "capabilities.txt");

    @GameTest(template = "grid_floor", timeoutTicks = 40)
    public static void blockCapabilitiesMatchSnapshot(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(3, 2, 3));
        StringBuilder sb = new StringBuilder();

        List<ResourceLocation> ids = BuiltInRegistries.BLOCK.keySet().stream()
                .filter(id -> id.getNamespace().equals("lunex")).sorted().toList();
        for (ResourceLocation id : ids) {
            Block block = BuiltInRegistries.BLOCK.get(id);
            if (!block.defaultBlockState().hasBlockEntity()) continue;
            level.setBlockAndUpdate(pos, block.defaultBlockState());
            sb.append("[").append(id.getPath()).append("]\n");
            describe(sb, level, pos, "item", Capabilities.ItemHandler.BLOCK, (IItemHandler h) -> "slots=" + h.getSlots());
            describe(sb, level, pos, "energy", Capabilities.EnergyStorage.BLOCK,
                    (IEnergyStorage e) -> "capacity=" + e.getMaxEnergyStored() + " receive=" + e.canReceive() + " extract=" + e.canExtract());
            describe(sb, level, pos, "fluid", Capabilities.FluidHandler.BLOCK, (IFluidHandler f) -> "tanks=" + f.getTanks());
            level.removeBlock(pos, false);
        }

        String actual = sb.toString();
        try {
            Path file = projectRoot().resolve(SNAPSHOT);
            boolean update = "true".equalsIgnoreCase(System.getenv("LUNEX_UPDATE_SNAPSHOTS"));
            if (update || !Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, actual, StandardCharsets.UTF_8);
                if (!update) {
                    helper.fail("スナップショットが無かったため生成した: " + file);
                    return;
                }
            } else {
                String expected = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
                if (!expected.equals(actual)) {
                    helper.fail("Capability 公開面がスナップショットと異なる:\n--- expected\n" + expected + "\n--- actual\n" + actual);
                    return;
                }
            }
        } catch (IOException e) {
            helper.fail("スナップショット入出力に失敗: " + e);
            return;
        }
        helper.succeed();
    }

    private static <T> void describe(StringBuilder sb, ServerLevel level, BlockPos pos, String name,
                                     BlockCapability<T, Direction> cap, Function<T, String> detail) {
        List<String> sides = new ArrayList<>();
        sides.add(side(level.getCapability(cap, pos, null), "null", detail));
        for (Direction d : Direction.values()) sides.add(side(level.getCapability(cap, pos, d), d.getName(), detail));
        sb.append("  ").append(name).append(": ").append(String.join(", ", sides)).append("\n");
    }

    private static <T> String side(T value, String side, Function<T, String> detail) {
        return side + "=" + (value == null ? "-" : detail.apply(value));
    }

    private static Path projectRoot() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("settings.gradle"))) dir = dir.getParent();
        if (dir == null) throw new IllegalStateException("プロジェクトルートが見つからない");
        return dir;
    }
}
