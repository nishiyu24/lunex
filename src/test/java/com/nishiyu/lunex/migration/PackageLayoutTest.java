package com.nishiyu.lunex.migration;

import com.nishiyu.lunex.Lunex;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P1（決定 LB）のパッケージ構成ゲート。6 つの大枠（common / bio / machine / lua / api / network）と
 * レジストリ集約（common/registry/ModRegistries）が崩れていないことを検証する。
 * エントリポイント {@code Lunex} だけはパッケージ直下（com.nishiyu.lunex）に置く。
 */
class PackageLayoutTest {

    private static final Set<String> DOMAINS = Set.of("common", "bio", "machine", "lua", "api", "network");
    /** パッケージ直下に置いてよいクラス（MOD エントリポイントのみ）。 */
    private static final Set<String> ROOT_CLASSES = Set.of("Lunex.java");
    /** P1 で解体した旧パッケージ（再作成の禁止）。 */
    private static final List<String> RETIRED = List.of(
            "block", "blockentity", "entity", "menu", "program", "mcnet", "client", "item", "util",
            "datagen", "jei", "recipe", "event", "server",
            // Block / BlockEntity は common/block/ に集約、api/ は Lua 公開 API のみ（UI・部品登録は machine/ へ移した）
            "machine/block", "bio/block", "api/lua", "api/mainframe", "api/client/ui", "api/client/jei");
    /** api/ 直下に置いてよいサブパッケージ（Lua 公開 API の分類）。 */
    private static final Set<String> API_SUBPACKAGES = Set.of("bio", "client", "machine");

    private static Path mainRoot() {
        return RegistrySnapshotTest.projectRoot().resolve(Path.of("src", "main", "java", "com", "nishiyu", "lunex"));
    }

    private static List<Path> mainSources() throws IOException {
        try (Stream<Path> s = Files.walk(mainRoot())) {
            return s.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    @Test
    void everyClassBelongsToOneOfTheSixDomains() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path p : mainSources()) {
            Path rel = mainRoot().relativize(p);
            if (rel.getNameCount() == 1 && ROOT_CLASSES.contains(rel.toString())) continue;
            if (rel.getNameCount() < 2 || !DOMAINS.contains(rel.getName(0).toString())) offenders.add(rel.toString());
        }
        assertEquals(List.of(), offenders, "大枠 6 領域の外に置かれたクラス");
    }

    @Test
    void packageNamesAreLowercaseAndDeclaredConsistently() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path p : mainSources()) {
            Path rel = mainRoot().relativize(p);
            for (int i = 0; i < rel.getNameCount() - 1; i++) {
                String seg = rel.getName(i).toString();
                if (!seg.equals(seg.toLowerCase()) || seg.equals("utiles")) offenders.add(rel.toString());
            }
            String expected = rel.getParent() == null ? "package com.nishiyu.lunex;"
                    : "package com.nishiyu.lunex." + rel.getParent().toString().replace('\\', '.').replace('/', '.') + ";";
            String firstPackageLine = Files.readAllLines(p, StandardCharsets.UTF_8).stream()
                    .filter(l -> l.startsWith("package ")).findFirst().orElse("");
            if (!firstPackageLine.equals(expected)) offenders.add(rel + " declares '" + firstPackageLine + "'");
        }
        assertEquals(List.of(), offenders, "命名規約違反またはパッケージ宣言とディレクトリの不一致");
    }

    @Test
    void retiredTechnicalLayerPackagesAreGone() {
        for (String old : RETIRED) {
            assertFalse(Files.exists(mainRoot().resolve(Path.of(old))), "旧パッケージが残っている: " + old);
        }
    }

    @Test
    void apiPackageHoldsOnlyLuaApis() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path p : mainSources()) {
            Path rel = mainRoot().relativize(p);
            if (!rel.getName(0).toString().equals("api")) continue;
            if (rel.getNameCount() > 3 || (rel.getNameCount() == 3 && !API_SUBPACKAGES.contains(rel.getName(1).toString()))) {
                offenders.add(rel + "（api/ のサブパッケージは " + API_SUBPACKAGES + " のみ）");
            } else if (Files.readString(p, StandardCharsets.UTF_8).contains("import net.minecraft.client.gui")) {
                offenders.add(rel + "（画面 UI は api/ に置かない）");
            }
        }
        assertEquals(List.of(), offenders, "api/ に Lua 公開 API 以外が置かれている");
    }

    @Test
    void deferredRegistersOnlyLiveInModRegistries() throws IOException {
        // 全登録は common/registry/ModRegistries に集約する（データ生成の翻訳収集もこのクラスだけを走査する）
        List<String> offenders = new ArrayList<>();
        for (Path p : mainSources()) {
            Path rel = mainRoot().relativize(p);
            boolean isModRegistries = rel.equals(Path.of("common", "registry", "ModRegistries.java"));
            if (!isModRegistries && Files.readString(p, StandardCharsets.UTF_8).contains("DeferredRegister.create(")) {
                offenders.add(rel.toString());
            }
        }
        assertEquals(List.of(), offenders, "ModRegistries 以外で DeferredRegister を生成している（翻訳が生成されない）");
    }

    @Test
    void lunexEntryPointHoldsNoRegistrations() {
        for (Field f : Lunex.class.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers())) continue;
            assertFalse(DeferredRegister.class.isAssignableFrom(f.getType()), "Lunex に DeferredRegister: " + f.getName());
            assertFalse(DeferredHolder.class.isAssignableFrom(f.getType()), "Lunex に登録ホルダー: " + f.getName());
        }
    }
}
