package com.nishiyu.lunex.migration;

import com.nishiyu.lunex.common.Lunex;
import com.nishiyu.lunex.common.registry.LunexRegistries;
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
 * レジストリ集約（common/registry/）が崩れていないことを検証する。
 */
class PackageLayoutTest {

    private static final Set<String> DOMAINS = Set.of("common", "bio", "machine", "lua", "api", "network");
    /** P1 で解体した旧パッケージ（再作成の禁止）。 */
    private static final List<String> RETIRED = List.of(
            "block", "blockentity", "entity", "menu", "program", "mcnet", "client", "item", "util",
            "datagen", "jei", "recipe", "event", "server");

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
            String expected = "package com.nishiyu.lunex." + rel.getParent().toString().replace('\\', '.').replace('/', '.') + ";";
            String firstPackageLine = Files.readAllLines(p, StandardCharsets.UTF_8).stream()
                    .filter(l -> l.startsWith("package ")).findFirst().orElse("");
            if (!firstPackageLine.equals(expected)) offenders.add(rel + " declares '" + firstPackageLine + "'");
        }
        assertEquals(List.of(), offenders, "命名規約違反またはパッケージ宣言とディレクトリの不一致");
    }

    @Test
    void retiredTechnicalLayerPackagesAreGone() {
        for (String old : RETIRED) {
            assertFalse(Files.exists(mainRoot().resolve(old)), "旧パッケージが残っている: " + old);
        }
    }

    @Test
    void deferredRegistersOnlyLiveInCommonRegistry() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path p : mainSources()) {
            Path rel = mainRoot().relativize(p);
            boolean inRegistry = rel.getParent().equals(Path.of("common", "registry"));
            if (!inRegistry && Files.readString(p, StandardCharsets.UTF_8).contains("DeferredRegister.create(")) {
                offenders.add(rel.toString());
            }
        }
        assertEquals(List.of(), offenders, "common/registry/ 以外で DeferredRegister を生成している");
    }

    @Test
    void lunexEntryPointHoldsNoRegistrations() {
        for (Field f : Lunex.class.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers())) continue;
            assertFalse(DeferredRegister.class.isAssignableFrom(f.getType()), "Lunex に DeferredRegister: " + f.getName());
            assertFalse(DeferredHolder.class.isAssignableFrom(f.getType()), "Lunex に登録ホルダー: " + f.getName());
        }
    }

    @Test
    void everyRegistryClassIsScannedForTranslations() throws Exception {
        // common/registry/ 内で DeferredHolder を持つクラスは、すべて翻訳収集対象（HOLDER_CLASSES）に含まれていること
        try (Stream<Path> s = Files.list(mainRoot().resolve(Path.of("common", "registry")))) {
            for (Path p : s.toList()) {
                String name = p.getFileName().toString().replace(".java", "");
                Class<?> c = Class.forName("com.nishiyu.lunex.common.registry." + name);
                boolean holdsHolders = false;
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) && DeferredRegister.class.isAssignableFrom(f.getType())) holdsHolders = true;
                }
                if (holdsHolders) {
                    assertTrue(LunexRegistries.HOLDER_CLASSES.contains(c), name + " が LunexRegistries.HOLDER_CLASSES に無い（翻訳が生成されない）");
                }
            }
        }
    }
}
