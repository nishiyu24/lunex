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
 * Lua からの移行中（PL-0〜PL-7）は Lunex Script の {@code script} を暫定の 7 つ目として許可する。
 * PL-7 で {@code lua} を外し、再び 6 領域に戻す（SCRIPT_LANGUAGE.md §9）。
 */
class PackageLayoutTest {

    private static final Set<String> DOMAINS = Set.of("common", "bio", "machine", "lua", "api", "network",
            // PL-0〜PL-7 の暫定（Lunex Script）。PL-7 で lua を外すときに 6 領域へ戻す
            "script");
    /** パッケージ直下に置いてよいクラス（MOD エントリポイントのみ）。 */
    private static final Set<String> ROOT_CLASSES = Set.of("Lunex.java");
    /** P1 で解体した旧パッケージ（再作成の禁止）。 */
    private static final List<String> RETIRED = List.of(
            "block", "blockentity", "entity", "menu", "program", "mcnet", "client", "item", "util",
            "datagen", "jei", "recipe", "event", "server",
            // Block / BlockEntity は common/block/ に集約、api/ は Lua 公開 API のみ（UI・部品登録は machine/ へ移した）
            "machine/block", "bio/block", "api/lua", "api/mainframe", "api/client/ui", "api/client/jei",
            // PT: BioMob の AI は bio/entity/bt/ のビヘイビアツリーへ（Goal 部品・プリセットは削除）
            "bio/entity/goals");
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
    void scriptLanguageCoreDependsOnlyOnTheJdk() throws IOException {
        // SCRIPT_LANGUAGE.md §5.1: script/lang/ は Minecraft・NeoForge・LuaJ・MOD の他の領域に依存しない
        Path langRoot = mainRoot().resolve(Path.of("script", "lang"));
        assertTrue(Files.isDirectory(langRoot), "script/lang/ がない");
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> s = Files.walk(langRoot)) {
            for (Path p : s.filter(x -> x.toString().endsWith(".java")).toList()) {
                for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                    String t = line.trim();
                    if (!t.startsWith("import ")) continue;
                    String target = t.substring("import ".length()).replace("static ", "");
                    if (target.startsWith("java.") || target.startsWith("com.nishiyu.lunex.script.lang.")) continue;
                    offenders.add(mainRoot().relativize(p) + ": " + t);
                }
            }
        }
        assertEquals(List.of(), offenders, "script/lang/ は JDK と script/lang/ だけを参照する");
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

    // ==========================================
    // 宣言台帳を迂回する書き方の検出（COMPILATION_SPEC §10.5 PX-5）
    // ==========================================

    /** コメント行を除いたソース行（行番号付き）。 */
    private static List<String> codeLines(Path p) throws IOException {
        List<String> out = new ArrayList<>();
        List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).trim();
            if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")) continue;
            out.add((i + 1) + ": " + t);
        }
        return out;
    }

    /** {@code pattern} を含むコード行を、{@code allowed} 以外のファイルから集める。 */
    private static List<String> offendersOf(java.util.regex.Pattern pattern, Set<Path> allowed) throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path p : mainSources()) {
            Path rel = mainRoot().relativize(p);
            if (allowed.contains(rel)) continue;
            for (String line : codeLines(p)) if (pattern.matcher(line).find()) offenders.add(rel + ":" + line);
        }
        return offenders;
    }

    @Test
    void editorSuggestionsAreOnlyBuiltByTheCatalog() throws IOException {
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile("new SuggestionDef\\("),
                Set.of(Path.of("lua", "EditorCatalog.java"))), "補完は EditorCatalog が台帳から作る");
    }

    @Test
    void luaApisAreOnlyBoundByTheBinder() throws IOException {
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile("\\b(registerAPI|injectAPI)\\s*\\("), Set.of()),
                "Lua API の注入は LuaModuleSpec の宣言と LuaBinder に限る");
    }

    @Test
    void luaEventsAreOnlyFiredThroughTheirDeclarations() throws IOException {
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile("(triggerEvent|enqueueEvent)\\(\\s*\""), Set.of()),
                "イベントは LuaEvents の宣言定数から fire する（文字列のイベント名で積まない）");
    }

    @Test
    void bioDeclarationsAreNotReferencedByIndexOrBareKey() throws IOException {
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile("1\\s*<<\\s*\\w+\\.id\\(\\)"), Set.of()),
                "ビヘイビアの int マスクは使わない（32 個上限）");
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile("(traits|behaviors)\\.contains\\(\""), Set.of()),
                "特性・ビヘイビアは ID の宣言定数で判定する");
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile("\"(trait|behavior)\\.lunex\\."), Set.of()),
                "翻訳キーは TraitSpec / BehaviorSpec の nameKey / descKey から作る");
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile("TraitRegistry\\.TRAITS|CustomBehaviorRegistry|AppearancePresets|GoalComponentRegistry|MobGoalRegistry"), Set.of()),
                "PX で削除した旧登録簿を参照しない");
    }

    @Test
    void bioMobAiGoesThroughTheBehaviorTree() throws IOException {
        // PT（決定 LM）: モブの Goal は FloatGoal と BehaviorTreeRunner だけ。旧 Goal 部品・共有ターゲット欄・Lua の Goal API は使わない
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile(
                        "GoalComponentSpec|GoalPresetSpec|GoalDefinition|DynamicComponentGoal|BehaviorGoals|CustomGoalAPI|AiSink|"
                                + "\\.targetPos\\b|\\.targetEntity\\b|aiBlackboard|aiBusyUntil|buildGoal|addGoal\\(\"|clearGoals"), Set.of()),
                "BioMob の AI はビヘイビアツリー（bio/entity/bt/）で書く");
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile("(goalSelector|targetSelector)\\.addGoal"),
                        Set.of(Path.of("bio", "entity", "CustomBioMobEntity.java"))),
                "Goal を足すのは CustomBioMobEntity#setupAI（FloatGoal と BehaviorTreeRunner）だけ");
    }
}
