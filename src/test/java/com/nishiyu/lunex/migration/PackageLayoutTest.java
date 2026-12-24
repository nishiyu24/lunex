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
 * P1（決定 LB）のパッケージ構成ゲート。5 つの大枠（common / bio / machine / network / script）と
 * レジストリ集約（common/registry/ModRegistries）が崩れていないことを検証する。
 * エントリポイント {@code Lunex} だけはパッケージ直下（com.nishiyu.lunex）に置く。
 * 旧パッケージ（{@link #RETIRED}）は作り直さない。
 */
class PackageLayoutTest {

    private static final Set<String> DOMAINS = Set.of("common", "bio", "machine", "network", "script");
    /** パッケージ直下に置いてよいクラス（MOD エントリポイントのみ）。 */
    private static final Set<String> ROOT_CLASSES = Set.of("Lunex.java");
    /** P1 で解体した旧パッケージ（再作成の禁止）。 */
    private static final List<String> RETIRED = List.of(
            "block", "blockentity", "entity", "menu", "program", "mcnet", "client", "item", "util",
            "datagen", "jei", "recipe", "event", "server",
            // Block / BlockEntity は common/block/ に集約（UI・部品登録は machine/ へ移した）
            "machine/block", "bio/block",
            // PT: BioMob の AI は bio/entity/bt/ のビヘイビアツリーへ（Goal 部品・プリセットは削除）
            "bio/entity/goals");

    private static Path mainRoot() {
        return RegistrySnapshotTest.projectRoot().resolve(Path.of("src", "main", "java", "com", "nishiyu", "lunex"));
    }

    private static List<Path> mainSources() throws IOException {
        try (Stream<Path> s = Files.walk(mainRoot())) {
            return s.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    @Test
    void everyClassBelongsToOneOfTheFiveDomains() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path p : mainSources()) {
            Path rel = mainRoot().relativize(p);
            if (rel.getNameCount() == 1 && ROOT_CLASSES.contains(rel.toString())) continue;
            if (rel.getNameCount() < 2 || !DOMAINS.contains(rel.getName(0).toString())) offenders.add(rel.toString());
        }
        assertEquals(List.of(), offenders, "大枠 5 領域の外に置かれたクラス");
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
        // DESIGN_PLAN.md B §5.1: script/lang/ は Minecraft・NeoForge・MOD の他の領域に依存しない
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
    void scriptApisAreOnlyDeclaredInTheLedger() throws IOException {
        // スクリプトの関数・イベントは ScriptModuleSpec の宣言（ScriptModules・拡張 MOD）から作る
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile("\\b(registerAPI|injectAPI|triggerEvent)\\s*\\("), Set.of()),
                "スクリプトの API は宣言台帳（ScriptModuleSpec）を通す");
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
        // PT（決定 LM）: モブの Goal は FloatGoal と BehaviorTreeRunner だけ。旧 Goal 部品・共有ターゲット欄・旧 Goal API は使わない
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile(
                        "GoalComponentSpec|GoalPresetSpec|GoalDefinition|DynamicComponentGoal|BehaviorGoals|CustomGoalAPI|AiSink|"
                                + "\\.targetPos\\b|\\.targetEntity\\b|aiBlackboard|aiBusyUntil|buildGoal|addGoal\\(\"|clearGoals"), Set.of()),
                "BioMob の AI はビヘイビアツリー（bio/entity/bt/）で書く");
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile("(goalSelector|targetSelector)\\.addGoal"),
                        Set.of(Path.of("bio", "entity", "CustomBioMobEntity.java"))),
                "Goal を足すのは CustomBioMobEntity#setupAI（FloatGoal と BehaviorTreeRunner）だけ");
    }

    // ==========================================
    // クライアントから受ける操作（S-3。DESIGN_PLAN.md A §4.2）
    // ==========================================

    @Test
    void clientPacketsNeverLookUpTheirTargetThemselves() throws IOException {
        Path c2s = mainRoot().resolve(Path.of("network", "packet", "c2s"));
        List<String> offenders = new ArrayList<>();
        List<String> unchecked = new ArrayList<>();
        int handlers = 0;
        try (Stream<Path> s = Files.walk(c2s)) {
            for (Path p : s.filter(x -> x.toString().endsWith(".java")).toList()) {
                List<String> code = codeLines(p);
                for (String line : code) {
                    if (java.util.regex.Pattern.compile("\\.(getBlockEntity|getBlockState|getChunk|getChunkAt|getEntity|getEntities\\w*)\\((?!\\))").matcher(line).find()) offenders.add(p.getFileName() + ":" + line);
                }
                // 処理 1 つ（handle から次の handle まで）ごとに、操作の一覧を通す
                String[] bodies = String.join("\n", code).split("public (static )?void handle\\(");
                for (int i = 1; i < bodies.length; i++) {
                    handlers++;
                    if (!bodies[i].contains("ClientOperations.accepts")) unchecked.add(p.getFileName() + " の " + i + " つ目");
                }
            }
        }
        assertEquals(List.of(), offenders, "対象は OperationAccess から受け取る（座標や番号から自分で引くと、チャンクを読み込み、確認も抜ける）");
        assertEquals(List.of(), unchecked, "操作の一覧（ClientOperations）を通さない処理");
        long registered = codeLines(mainRoot().resolve(Path.of("network", "NetworkHandler.java"))).stream().filter(l -> l.contains(".playToServer(")).count();
        assertEquals(registered, handlers, "登録した C2S のパケットの数だけ、処理が見つかる");
    }

    @Test
    void ownershipKeysHaveOneOwner() throws IOException {
        assertEquals(List.of(), offendersOf(java.util.regex.Pattern.compile("\"(OwnerUUID|IsPrivateMode)\""), Set.of(Path.of("common", "util", "Ownership.java"))),
                "持ち主と非公開の鍵は Ownership だけが読み書きする");
    }
}
