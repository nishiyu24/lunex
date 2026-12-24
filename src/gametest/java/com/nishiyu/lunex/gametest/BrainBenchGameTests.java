package com.nishiyu.lunex.gametest;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.BrainMetrics;
import com.nishiyu.lunex.bio.entity.bt.BtRunner;
import com.nishiyu.lunex.bio.entity.bt.MobBrain;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;

import static com.nishiyu.lunex.gametest.BioMobBehaviorGameTests.spawn;

/**
 * AI の性能の基準計測（COMPILATION_SPEC §10.5 PE-0）。環境変数 {@code LUNEX_BENCH=true} のときだけ登録する
 * （通常の {@code runGameTestServer} には計測も負荷も加えない）。
 * <p>
 * 各シナリオは専用のバッチで単独に走らせる（他のテストと同じ tick に重ならない）。64×64 の床と壁を作り、
 * 100 tick の慣らしの後、600 tick を計る。結果は作業ディレクトリ（{@code run/gametest/}）の {@code lunex-bench/} に JSON で書き、ログにも要約を出す。
 * <ul>
 *   <li>{@code idle_wander}: {@code wander} の 500 体（周りに何もない）</li>
 *   <li>{@code idle_worker}: {@code fighter} + {@code lumberjack} + {@code follower} の 500 体（敵・原木・プレイヤーなし）</li>
 *   <li>{@code active}: 追従 50 体（40 tick ごとに動くプレイヤー）と、体力 1000 の動かない敵 10 体を攻める {@code fighter} 50 体</li>
 *   <li>{@code reaction}: {@code timid} 20 体を同時に攻撃したときの {@code panic} 開始までと、{@code fighter} 20 体の前に敵を出したときの
 *       {@code attack_melee} 開始までの tick</li>
 *   <li>{@code ai_idle_maid}・{@code ai_idle_boss}（PE-6）: 同梱の共有 AI {@code lunex:maid}・{@code lunex:boss} の 500 体（敵・カボチャ・プレイヤーなし）</li>
 *   <li>{@code ai_active}（PE-6）: {@code lunex:maid} の 100 体と、体力 1000 の動かない敵 10 体（全員が戦う）</li>
 * </ul>
 * {@code LUNEX_BENCH_ONLY}（シナリオ名の前方一致。{@code ,} 区切り）で一部だけを走らせる（例: {@code ai_}）。
 * 時間はモブの処理（{@code CustomBioMobEntity#tick}）と AI（判断・感覚・行動）を {@link BrainMetrics} で測る。spark ではなく GameTest サーバーでの値。
 */
@GameTestHolder(Lunex.MODID)
public class BrainBenchGameTests {

    private static final String TEMPLATE = Lunex.MODID + ":grid_floor";
    private static final int SIZE = 64;
    private static final int WARMUP = 100;
    private static final int MEASURE = 600;
    private static final int REPEAT = 3;

    static boolean benchRequested() {
        return "true".equalsIgnoreCase(System.getenv("LUNEX_BENCH")) || Boolean.getBoolean("lunex.bench");
    }

    @GameTestGenerator
    public static Collection<TestFunction> bench() {
        if (!benchRequested()) return List.of();
        // LUNEX_BENCH_MODE=reference で毎 tick 評価（PT と同じ）に固定して比べる
        if ("reference".equalsIgnoreCase(System.getenv("LUNEX_BENCH_MODE"))) MobBrain.forcedMode = BtRunner.Mode.REFERENCE;
        List<TestFunction> out = new ArrayList<>();
        for (int rep = 1; rep <= REPEAT; rep++) {
            out.add(test("idle_wander", rep, h -> load(h, "idle_wander", 500, BrainBenchGameTests::idleWander)));
            out.add(test("idle_worker", rep, h -> load(h, "idle_worker", 500, BrainBenchGameTests::idleWorker)));
            out.add(test("active", rep, h -> load(h, "active", 100, BrainBenchGameTests::active)));
            out.add(test("reaction", rep, BrainBenchGameTests::reaction));
            out.add(test("ai_idle_maid", rep, h -> load(h, "ai_idle_maid", 500, (g, m, o) -> idleAi(g, m, "lunex:maid"))));
            out.add(test("ai_idle_boss", rep, h -> load(h, "ai_idle_boss", 500, (g, m, o) -> idleAi(g, m, "lunex:boss"))));
            out.add(test("ai_active", rep, h -> load(h, "ai_active", 100, BrainBenchGameTests::activeAi)));
        }
        String only = System.getenv("LUNEX_BENCH_ONLY");
        if (only != null && !only.isBlank()) {
            List<String> prefixes = Arrays.stream(only.split(",")).map(String::trim).filter(p -> !p.isEmpty()).toList();
            out.removeIf(f -> prefixes.stream().noneMatch(p -> f.testName().startsWith("brainbenchgametests.bench_" + p)));
        }
        return out;
    }

    private static TestFunction test(String name, int rep, Consumer<GameTestHelper> body) {
        String id = "bench_" + name + "_" + rep;
        // バッチ名をテストごとに分け、単独で走らせる
        return new TestFunction("lunex_" + id, "brainbenchgametests." + id, TEMPLATE, Rotation.NONE,
                WARMUP + MEASURE + 400, 0, true, false, 1, 1, false, body);
    }

    // ==========================================
    // 場所
    // ==========================================

    private static void arena(GameTestHelper helper) {
        GameTestArena.build(helper, SIZE, 3);
    }

    private static void clear(GameTestHelper helper, List<? extends net.minecraft.world.entity.Entity> entities) {
        for (var e : entities) if (!e.isRemoved()) e.discard();
        GameTestArena.clear(helper, SIZE, 3);
    }

    /** 格子状の配置（床の内側、間隔 2.5 ブロック）。 */
    private static BlockPos slot(int i, int n) {
        int side = (int) Math.ceil(Math.sqrt(n));
        double step = Math.min(2.5, (SIZE - 4) / (double) side);
        return new BlockPos(2 + (int) ((i % side) * step), 2, 2 + (int) ((i / side) * step));
    }

    // ==========================================
    // シナリオ
    // ==========================================

    private interface Setup {
        /** モブを生成し、tick ごとの追加処理（無ければ null）を返す。 */
        Runnable spawn(GameTestHelper helper, List<CustomBioMobEntity> mobs, List<net.minecraft.world.entity.Entity> others);
    }

    private static Runnable idleWander(GameTestHelper helper, List<CustomBioMobEntity> mobs, List<net.minecraft.world.entity.Entity> others) {
        for (int i = 0; i < 500; i++) mobs.add(spawn(helper, slot(i, 500), List.of(), List.of("wander"), 18));
        return null;
    }

    private static Runnable idleWorker(GameTestHelper helper, List<CustomBioMobEntity> mobs, List<net.minecraft.world.entity.Entity> others) {
        for (int i = 0; i < 500; i++) mobs.add(spawn(helper, slot(i, 500), List.of(), List.of("fighter", "lumberjack", "follower"), 18));
        return null;
    }

    @SuppressWarnings("removal")
    private static Runnable active(GameTestHelper helper, List<CustomBioMobEntity> mobs, List<net.minecraft.world.entity.Entity> others) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        others.add(player);
        for (int i = 0; i < 50; i++) mobs.add(spawn(helper, slot(i, 100), List.of(), List.of("follower"), 18));
        for (int i = 0; i < 10; i++) {
            Husk husk = helper.spawnWithNoFreeWill(EntityType.HUSK, new BlockPos(8 + i * 5, 2, SIZE - 6));
            var maxHealth = husk.getAttribute(Attributes.MAX_HEALTH);
            if (maxHealth != null) maxHealth.setBaseValue(1000.0);
            husk.setHealth(1000.0F);
            others.add(husk);
        }
        for (int i = 50; i < 100; i++) mobs.add(spawn(helper, slot(i, 100).offset(0, 0, 20), List.of(), List.of("fighter"), 18));
        int[] step = {0};
        return () -> {
            // プレイヤーは 40 tick ごとに床の上を円を描いて移る（追従が止まらないように）
            if (helper.getTick() % 40 != 0) return;
            double a = step[0]++ * Math.PI / 4;
            Vec3 p = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos((int) (20 + 12 * Math.cos(a)), 2, (int) (16 + 10 * Math.sin(a)))));
            player.teleportTo(helper.getLevel(), p.x, p.y, p.z, 0, 0);
        };
    }

    /** 共有 AI の待機（PE-6）。ビヘイビアは載せない（AI 段が失敗したときだけビヘイビアの段が動くので、空にして AI だけを測る）。 */
    private static Runnable idleAi(GameTestHelper helper, List<CustomBioMobEntity> mobs, String ai) {
        for (int i = 0; i < 500; i++) {
            CustomBioMobEntity m = spawn(helper, slot(i, 500), List.of(), List.of(), 18);
            m.ai.assign(ai);
            mobs.add(m);
        }
        return null;
    }

    /** 共有 AI の戦闘（PE-6）: lunex:maid 100 体が、体力 1000 の動かない敵 10 体を見つけて攻める。 */
    private static Runnable activeAi(GameTestHelper helper, List<CustomBioMobEntity> mobs, List<net.minecraft.world.entity.Entity> others) {
        for (int i = 0; i < 100; i++) {
            CustomBioMobEntity m = spawn(helper, slot(i, 100), List.of(), List.of(), 18);
            m.ai.assign("lunex:maid");
            mobs.add(m);
        }
        for (int i = 0; i < 10; i++) {
            Husk husk = helper.spawnWithNoFreeWill(EntityType.HUSK, slot(i * 10 + 5, 100).offset(1, 0, 1));
            var maxHealth = husk.getAttribute(Attributes.MAX_HEALTH);
            if (maxHealth != null) maxHealth.setBaseValue(1000.0);
            husk.setHealth(1000.0F);
            others.add(husk);
        }
        return null;
    }

    private static void load(GameTestHelper helper, String name, int count, Setup setup) {
        List<CustomBioMobEntity> mobs = new ArrayList<>();
        List<net.minecraft.world.entity.Entity> others = new ArrayList<>();
        arena(helper);
        Runnable perTick = setup.spawn(helper, mobs, others);
        List<BrainMetrics.Tick> ticks = new ArrayList<>(MEASURE);
        long start = helper.getTick();
        BrainMetrics.enable(true);
        helper.onEachTick(() -> {
            long t = helper.getTick() - start;
            if (perTick != null) perTick.run();
            BrainMetrics.Tick tick = BrainMetrics.takeTick();
            if (t > WARMUP && ticks.size() < MEASURE) ticks.add(tick);
            if (ticks.size() == MEASURE) {
                BrainMetrics.enable(false);
                int alive = (int) mobs.stream().filter(m -> m.isAlive() && !m.isRemoved()).count();
                report(name, count, alive, ticks);
                List<net.minecraft.world.entity.Entity> all = new ArrayList<>(mobs);
                all.addAll(others);
                others.stream().filter(e -> e instanceof ServerPlayer).forEach(e -> helper.getLevel().getServer().getPlayerList().remove((ServerPlayer) e));
                clear(helper, all);
                ticks.add(null); // 二重に報告しない
                helper.succeed();
            }
        });
    }

    /** 刺激から行動の開始までの tick（{@code timid} の panic・{@code fighter} の attack_melee）。 */
    private static void reaction(GameTestHelper helper) {
        arena(helper);
        List<CustomBioMobEntity> timid = new ArrayList<>();
        List<CustomBioMobEntity> fighters = new ArrayList<>();
        List<net.minecraft.world.entity.Entity> others = new ArrayList<>();
        for (int i = 0; i < 20; i++) timid.add(spawn(helper, new BlockPos(4 + (i % 5) * 3, 2, 4 + (i / 5) * 3), List.of(), List.of("timid"), 18));
        List<BlockPos> fighterSlots = new ArrayList<>();
        for (int i = 0; i < 20; i++) fighterSlots.add(new BlockPos(4 + (i % 5) * 10, 2, 30 + (i / 5) * 8));
        for (BlockPos slot : fighterSlots) fighters.add(spawn(helper, slot, List.of(), List.of("fighter"), 18));
        Husk attacker = helper.spawnWithNoFreeWill(EntityType.HUSK, new BlockPos(30, 2, 4));
        attacker.setInvulnerable(true);
        others.add(attacker);
        long start = helper.getTick();
        int stimulusAt = 60;
        Map<CustomBioMobEntity, Integer> panicAt = new HashMap<>();
        Map<CustomBioMobEntity, Integer> engageAt = new HashMap<>();
        boolean[] done = {false};
        helper.onEachTick(() -> {
            if (done[0]) return;
            int t = (int) (helper.getTick() - start);
            if (t == stimulusAt) {
                for (CustomBioMobEntity m : timid) m.hurt(helper.getLevel().damageSources().mobAttack(attacker), 0.5F);
                for (BlockPos slot : fighterSlots) {
                    Husk h = helper.spawnWithNoFreeWill(EntityType.HUSK, slot.offset(3, 0, 0));
                    var maxHealth = h.getAttribute(Attributes.MAX_HEALTH);
                    if (maxHealth != null) maxHealth.setBaseValue(1000.0);
                    h.setHealth(1000.0F);
                    others.add(h);
                }
            }
            if (t >= stimulusAt) {
                for (CustomBioMobEntity m : timid) if (!panicAt.containsKey(m) && m.brain.activeLeaf().equals("panic")) panicAt.put(m, t - stimulusAt);
                for (CustomBioMobEntity m : fighters) if (!engageAt.containsKey(m) && m.brain.activeLeaf().equals("attack_melee")) engageAt.put(m, t - stimulusAt);
            }
            if (t == stimulusAt + 200) {
                done[0] = true;
                reportReaction(timid.size(), panicAt.values(), fighters.size(), engageAt.values());
                List<net.minecraft.world.entity.Entity> all = new ArrayList<>(timid);
                all.addAll(fighters);
                all.addAll(others);
                clear(helper, all);
                helper.succeed();
            }
        });
    }

    // ==========================================
    // 集計と出力
    // ==========================================

    private static Path outDir() throws IOException {
        Path dir = Path.of(System.getProperty("user.dir"), "lunex-bench");
        Files.createDirectories(dir);
        return dir;
    }

    private static String environment() {
        Runtime rt = Runtime.getRuntime();
        return "{\"java\":\"" + System.getProperty("java.version") + " " + System.getProperty("java.vm.name") + "\""
                + ",\"os\":\"" + System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch") + "\""
                + ",\"cpu\":\"" + String.valueOf(System.getenv("PROCESSOR_IDENTIFIER")).replace("\"", "'") + "\""
                + ",\"processors\":" + rt.availableProcessors()
                + ",\"brainMode\":\"" + (MobBrain.forcedMode != null ? MobBrain.forcedMode : "config") + "\""
                + ",\"maxHeapMb\":" + rt.maxMemory() / (1024 * 1024)
                + ",\"minecraft\":\"" + SharedConstants.getCurrentVersion().getName() + "\""
                + ",\"lunex\":\"" + ModList.get().getModContainerById(Lunex.MODID).map(c -> c.getModInfo().getVersion().toString()).orElse("?") + "\"}";
    }

    /** 昇順に並べた値の分位点（最近接順位）。 */
    private static double percentile(double[] sorted, double p) {
        if (sorted.length == 0) return 0;
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, idx))];
    }

    private static String stats(String key, double[] values) {
        double[] s = values.clone();
        Arrays.sort(s);
        double sum = 0;
        for (double v : s) sum += v;
        double avg = s.length == 0 ? 0 : sum / s.length;
        return String.format(Locale.ROOT, "\"%s\":{\"avg\":%.4f,\"p95\":%.4f,\"p99\":%.4f,\"max\":%.4f}",
                key, avg, percentile(s, 0.95), percentile(s, 0.99), s.length == 0 ? 0 : s[s.length - 1]);
    }

    private static void report(String name, int count, int alive, List<BrainMetrics.Tick> ticks) {
        int n = ticks.size();
        double[] ai = new double[n], decide = new double[n], sense = new double[n], task = new double[n], mob = new double[n], path = new double[n];
        double[] evals = new double[n], polls = new double[n], steps = new double[n], paths = new double[n], pathMax = new double[n];
        double[] queue = new double[n], wait = new double[n];
        double[] scriptMain = new double[n], scriptParallel = new double[n], script = new double[n], total = new double[n];
        double[] scriptAgents = new double[n], scriptInstr = new double[n];
        Map<BrainMetrics.Wake, Integer> wakes = new EnumMap<>(BrainMetrics.Wake.class);
        int idleTicksWithoutEval = 0;
        for (int i = 0; i < n; i++) {
            BrainMetrics.Tick t = ticks.get(i);
            ai[i] = t.aiNanos() / 1e6;
            decide[i] = t.decideNanos() / 1e6;
            sense[i] = t.senseNanos() / 1e6;
            task[i] = t.taskNanos() / 1e6;
            mob[i] = t.mobNanos() / 1e6;
            path[i] = t.pathNanos() / 1e6;
            evals[i] = t.evaluations();
            polls[i] = t.sensorPolls();
            steps[i] = t.taskSteps();
            paths[i] = t.pathStarts();
            pathMax[i] = t.pathMaxNanos() / 1e6;
            queue[i] = t.pathQueue();
            wait[i] = t.pathMaxWait();
            scriptMain[i] = t.scriptMainNanos() / 1e6;
            scriptParallel[i] = t.scriptParallelNanos() / 1e6;
            script[i] = t.scriptNanos() / 1e6;
            total[i] = ai[i] + script[i];
            scriptAgents[i] = t.scriptAgents();
            scriptInstr[i] = t.scriptInstructions();
            t.wakes().forEach((k, v) -> wakes.merge(k, v, Integer::sum));
            if (t.evaluations() == 0) idleTicksWithoutEval++;
        }
        String json = "{\"scenario\":\"" + name + "\",\"time\":\"" + LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) + "\""
                + ",\"mobs\":" + count + ",\"alive\":" + alive + ",\"warmup\":" + WARMUP + ",\"ticks\":" + n
                + ",\"env\":" + environment()
                + ",\"ms\":{" + stats("ai", ai) + "," + stats("decide", decide) + "," + stats("sense", sense) + "," + stats("task", task)
                + "," + stats("mob", mob) + "," + stats("path", path)
                + "," + stats("script_main", scriptMain) + "," + stats("script_parallel", scriptParallel) + "," + stats("script", script)
                + "," + stats("ai_total", total) + "}"
                + ",\"per_tick\":{" + stats("evaluations", evals) + "," + stats("sensor_polls", polls) + "," + stats("task_steps", steps)
                + "," + stats("path_starts", paths) + "," + stats("path_max_ms", pathMax) + "," + stats("path_queue", queue)
                + "," + stats("path_max_wait", wait) + "," + stats("script_agents", scriptAgents)
                + "," + stats("script_instructions", scriptInstr) + "}"
                + ",\"ticks_without_evaluation\":" + idleTicksWithoutEval
                + ",\"wakes\":" + wakesJson(wakes) + "}";
        write(name, json);
        double avgAi = Arrays.stream(ai).average().orElse(0);
        Lunex.LOGGER.info("[Bench] {}: {} 体（生存 {}）AI 平均 {} ms/tick（1 体 {} µs）、モブ全体 平均 {} ms/tick、評価 平均 {} 回/tick、評価 0 回の tick {}/{}、経路開始 平均 {} 回/tick",
                name, count, alive, fmt(avgAi), fmt(avgAi * 1000 / Math.max(1, alive)), fmt(Arrays.stream(mob).average().orElse(0)),
                fmt(Arrays.stream(evals).average().orElse(0)), idleTicksWithoutEval, n, fmt(Arrays.stream(paths).average().orElse(0)));
        if (Arrays.stream(script).sum() > 0) {
            double[] sorted = total.clone();
            Arrays.sort(sorted);
            Lunex.LOGGER.info("[Bench] {}: 共有 AI 平均 {} ms/tick（主スレッド {}・並列 {}）、動かした個体 平均 {} 体/tick・命令 平均 {}/tick、BT と合わせて 平均 {}（p95 {}・p99 {}）ms/tick",
                    name, fmt(Arrays.stream(script).average().orElse(0)), fmt(Arrays.stream(scriptMain).average().orElse(0)),
                    fmt(Arrays.stream(scriptParallel).average().orElse(0)), fmt(Arrays.stream(scriptAgents).average().orElse(0)),
                    fmt(Arrays.stream(scriptInstr).average().orElse(0)), fmt(Arrays.stream(total).average().orElse(0)),
                    fmt(percentile(sorted, 0.95)), fmt(percentile(sorted, 0.99)));
        }
    }

    private static String wakesJson(Map<BrainMetrics.Wake, Integer> wakes) {
        StringBuilder sb = new StringBuilder("{");
        wakes.forEach((k, v) -> {
            if (sb.length() > 1) sb.append(',');
            sb.append('"').append(k.name().toLowerCase(Locale.ROOT)).append("\":").append(v);
        });
        return sb.append('}').toString();
    }

    private static void reportReaction(int timid, Collection<Integer> panic, int fighters, Collection<Integer> engage) {
        double[] p = panic.stream().mapToDouble(Integer::doubleValue).toArray();
        double[] e = engage.stream().mapToDouble(Integer::doubleValue).toArray();
        String json = "{\"scenario\":\"reaction\",\"time\":\"" + LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) + "\""
                + ",\"env\":" + environment()
                + ",\"panic\":{\"mobs\":" + timid + ",\"reacted\":" + p.length + "," + stats("ticks", p) + "}"
                + ",\"engage\":{\"mobs\":" + fighters + ",\"reacted\":" + e.length + "," + stats("ticks", e) + "}}";
        write("reaction", json);
        Lunex.LOGGER.info("[Bench] reaction: 被害→panic {}/{} 体 平均 {} tick 最大 {}、敵の出現→attack_melee {}/{} 体 平均 {} tick 最大 {}",
                p.length, timid, fmt(Arrays.stream(p).average().orElse(-1)), fmt(Arrays.stream(p).max().orElse(-1)),
                e.length, fighters, fmt(Arrays.stream(e).average().orElse(-1)), fmt(Arrays.stream(e).max().orElse(-1)));
    }

    private static void write(String name, String json) {
        try {
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
            Files.writeString(outDir().resolve(name + "-" + stamp + ".json"), json + "\n", StandardCharsets.UTF_8);
        } catch (IOException ex) {
            Lunex.LOGGER.error("[Bench] 結果を書けません", ex);
        }
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }
}
