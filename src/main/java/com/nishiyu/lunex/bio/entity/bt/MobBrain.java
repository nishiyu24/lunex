package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * モブ 1 体のビヘイビアツリー（COMPILATION_SPEC §10.5 PT・PE・決定 LM）。メインスレッド専用。
 * <p>
 * 根は {@link Stage} の順の {@code priority}（SCRIPT → AI → SURVIVAL → COMBAT → WORK → FOLLOW → IDLE）。各段には、モブのビヘイビアのうち
 * その段の木を持つものを選んだ順に並べる。Lunex Script の共有 AI（PE-5）は AI 段に載る（{@link #setAiTree}）。
 * Lua の {@code mob.setTree(tree)} は SCRIPT 段に載り（{@code replace = true} なら根を置き換え）、
 * {@link Stage#AMBIENT} の木は根の外で毎 tick 並行に動く。
 * <p>
 * {@link BehaviorTreeRunner}（モブの唯一の移動・視線の Goal）が毎 tick {@link #tick} を呼ぶ。評価するかどうかは {@link BtRunner}
 * （イベント駆動。設定 {@code bioBrainEventDriven} が偽なら PT と同じく毎 tick 評価する）が決める。
 */
public final class MobBrain extends BtRunner {

    /** 計測・比較用に評価の方式を強制する（null で設定に従う）。 */
    @Nullable
    public static volatile Mode forcedMode;

    /** 間引きの倍率を見直す間隔（tick）。 */
    private static final int THROTTLE_INTERVAL = 20;

    private final CustomBioMobEntity mob;
    private final Blackboard blackboard = new Blackboard();
    private final Set<String> loggedErrors = new HashSet<>();
    /** 直近のタスクの結末（テスト・診断用。古い順に最大 {@link #RECENT_TASKS} 件）。 */
    private final ArrayDeque<TaskResult> recentTasks = new ArrayDeque<>();
    private static final int RECENT_TASKS = 32;

    /** ビヘイビアから組んだ段の木（段の順）。 */
    private final EnumMap<Stage, List<TreeSpec>> behaviorStages = new EnumMap<>(Stage.class);
    @Nullable
    private TreeSpec scriptTree;
    private boolean scriptReplaces;
    /** 共有 AI の木（PE-5。ノードは AI の個体が作る。宣言の形を持たないので {@link #rootSpec} には現れない）。 */
    @Nullable
    private BtNode aiTree;

    @Nullable
    private TreeSpec rootSpec;

    private int errorCount;
    private volatile String runningPath = "";
    /** 表示中の枝（ノードの並び）と、比較用の作業領域。メインスレッドだけが触る。 */
    private final List<BtNode> shownPath = new ArrayList<>();
    private final List<BtNode> scratchPath = new ArrayList<>();

    public MobBrain(CustomBioMobEntity mob) {
        this.mob = mob;
        setMode(configuredMode());
    }

    private static Mode configuredMode() {
        Mode forced = forcedMode;
        if (forced != null) return forced;
        try {
            return com.nishiyu.lunex.common.Config.BIO_BRAIN_EVENT_DRIVEN.get() ? Mode.EVENT : Mode.REFERENCE;
        } catch (IllegalStateException e) {
            return Mode.EVENT; // 設定の読み込み前（単体テストなど）
        }
    }

    private static boolean throttleEnabled() {
        try {
            return com.nishiyu.lunex.common.Config.BIO_SENSOR_THROTTLE.get();
        } catch (IllegalStateException e) {
            return false;
        }
    }

    // ==========================================
    // 組み立て
    // ==========================================

    /** モブのビヘイビアから段の木を組み直す（未登録のビヘイビアは WARN を出して飛ばす）。 */
    public void setBehaviors(List<ResourceLocation> behaviors) {
        behaviorStages.clear();
        for (ResourceLocation id : behaviors) {
            BehaviorSpec spec = BehaviorSpec.get(id);
            if (spec == null) {
                Lunex.LOGGER.warn("[BioMob] 未登録のビヘイビア '{}' を無視します（モブ {}）", id, mob.getUUID());
                continue;
            }
            for (BehaviorSpec.StageTree t : spec.trees()) {
                behaviorStages.computeIfAbsent(t.stage(), s -> new ArrayList<>()).add(t.tree().named(id.getPath()));
            }
        }
        rebuild();
    }

    /** Lua の木を載せる（{@code replace} なら根をこの木だけにする）。木は検証済みであること。 */
    public void setScriptTree(TreeSpec tree, boolean replace) {
        this.scriptTree = tree.named(tree.label().isEmpty() ? "script" : tree.label());
        this.scriptReplaces = replace;
        rebuild();
    }

    public void clearScriptTree() {
        if (scriptTree == null) return;
        scriptTree = null;
        scriptReplaces = false;
        rebuild();
    }

    public boolean hasScriptTree() {
        return scriptTree != null;
    }

    /** 共有 AI の木を AI 段に載せる（null で外し、ビヘイビアの木だけに戻す）。実行中の行動は中断する。 */
    public void setAiTree(@Nullable BtNode tree) {
        if (tree == null && aiTree == null) return;
        this.aiTree = tree;
        rebuild();
    }

    public boolean hasAiTree() {
        return aiTree != null;
    }

    /** 根の宣言（テスト・表示用。木が無ければ null）。 */
    @Nullable
    public TreeSpec rootSpec() {
        return rootSpec;
    }

    private void rebuild() {
        halt();
        BtNode root = null;
        List<BtNode> ambient = new ArrayList<>();
        rootSpec = assemble();
        if (rootSpec != null) root = compileOrLog(rootSpec);
        if (rootSpec != null && root == null && scriptTree != null) {
            // Lua の木は setTree の時点で検証済み。それでも組み立てられなければ Lua の木だけを外し、ビヘイビアの木は動かし続ける
            Lunex.LOGGER.error("[BioMob] mob.setTree の木を外します（モブ {}）", mob.getUUID());
            scriptTree = null;
            scriptReplaces = false;
            rootSpec = assemble();
            if (rootSpec != null) root = compileOrLog(rootSpec);
        }
        if (aiTree != null && !scriptReplaces) root = withAiStage();
        if (!scriptReplaces) {
            for (TreeSpec t : behaviorStages.getOrDefault(Stage.AMBIENT, List.of())) {
                BtNode n = compileOrLog(t);
                if (n != null) ambient.add(n);
            }
        }
        setTrees(root, ambient);
        clearRunningPath();
    }

    @Nullable
    private TreeSpec assemble() {
        // 段は 1 段ぶんの priority で包む（実行中の枝に「SCRIPT > <木の名前> > …」と段と木の名前の両方が出る）
        if (scriptTree != null && scriptReplaces) return BtNodes.priority(scriptTree).named(Stage.SCRIPT.name());
        List<TreeSpec> stages = new ArrayList<>();
        if (scriptTree != null) stages.add(BtNodes.priority(scriptTree).named(Stage.SCRIPT.name()));
        for (Stage stage : Stage.values()) {
            if (stage == Stage.SCRIPT || stage == Stage.AI || stage == Stage.AMBIENT) continue;
            List<TreeSpec> trees = behaviorStages.get(stage);
            if (trees == null || trees.isEmpty()) continue;
            stages.add(BtNodes.priority(trees).named(stage.name()));
        }
        if (stages.isEmpty()) return null;
        return BtNodes.priority(stages).named("root");
    }

    /** 段ごとに組み、SCRIPT 段の次に AI 段を入れた根（実行中の枝は {@code root > AI > …}）。 */
    private BtNode withAiStage() {
        List<BtNode> stages = new ArrayList<>();
        if (scriptTree != null) {
            BtNode s = compileOrLog(BtNodes.priority(scriptTree).named(Stage.SCRIPT.name()));
            if (s != null) stages.add(s);
        }
        stages.add(new BtComposites.Priority(List.of(aiTree)).label(Stage.AI.name()));
        for (Stage stage : Stage.values()) {
            if (stage == Stage.SCRIPT || stage == Stage.AI || stage == Stage.AMBIENT) continue;
            List<TreeSpec> trees = behaviorStages.get(stage);
            if (trees == null || trees.isEmpty()) continue;
            BtNode n = compileOrLog(BtNodes.priority(trees).named(stage.name()));
            if (n != null) stages.add(n);
        }
        return new BtComposites.Priority(stages).label("root");
    }

    @Nullable
    private BtNode compileOrLog(TreeSpec spec) {
        try {
            return BehaviorTree.compile(spec);
        } catch (IllegalArgumentException e) {
            // 宣言は起動時（ビヘイビア）・setTree の時点（Lua）で検証済み。ここに来るのは検証の漏れ
            errorCount++;
            Lunex.LOGGER.error("[BioMob] 木を組み立てられません（モブ {}）: {}", mob.getUUID(), e.getMessage());
            return null;
        }
    }

    // ==========================================
    // 実行
    // ==========================================

    /** 1 tick 進める。 */
    public void tick() {
        int now = mob.tickCount;
        if (Math.floorMod(now + mob.getId(), THROTTLE_INTERVAL) == 0) {
            Mode m = configuredMode();
            if (m != mode()) setMode(m);
            setThrottle(throttleEnabled() ? throttleFactor() : 1);
        }
        tickRunner();
        if ((now & 3) == 0) updateRunningPath();
    }

    /** 最寄りのプレイヤーとの距離から、見回りの間引きの倍率（32 ブロック以内 1、64 以内 2、それより遠い・いない 4）。 */
    private int throttleFactor() {
        net.minecraft.world.entity.player.Player p = mob.level().getNearestPlayer(mob, 64);
        if (p == null) return 4;
        return mob.distanceToSqr(p) <= 32 * 32 ? 1 : 2;
    }

    /** 実行中のノードをすべて中断する（片付けを呼ぶ）。次の {@link #tick} で根から始め直す。 */
    @Override
    public void halt() {
        super.halt();
        clearRunningPath();
    }

    /**
     * 実行中の枝が変わったときだけ表示用の文字列を作り直す。枝はノードの同一性で比べ、変わらない間は割り当てをしない
     * （条件ノードは毎 tick 開始・終了するため「開始・終了があったか」では判定できない）。
     */
    private void updateRunningPath() {
        scratchPath.clear();
        for (BtNode n = root(); n != null && n.isActive(); n = n.runningChild()) scratchPath.add(n);
        if (scratchPath.equals(shownPath)) return; // BtNode は equals を持たないので同一性の比較
        shownPath.clear();
        shownPath.addAll(scratchPath);
        StringBuilder sb = new StringBuilder();
        for (BtNode n : shownPath) {
            if (!sb.isEmpty()) sb.append(" > ");
            sb.append(n.label());
        }
        showRunningPath(sb.toString());
    }

    /** 木を組み直した・止めたとき。同期値も空にする（以前は内部の値だけ空にして、設定画面に古い枝が残ることがあった）。 */
    private void clearRunningPath() {
        shownPath.clear();
        showRunningPath("");
    }

    private void showRunningPath(String path) {
        if (path.equals(runningPath)) return;
        runningPath = path;
        mob.onRunningPathChanged(path);
    }

    /** 実行中の枝（{@code root > COMBAT > fighter > sequence > attack_melee}）。何も実行していなければ空。どのスレッドから読んでもよい。 */
    public String runningPath() {
        return runningPath;
    }

    /** 実行中の葉（根から実行中の子をたどった末端）の表示名。何も実行していなければ空。計測・テスト用（その場でたどる）。 */
    public String activeLeaf() {
        BtNode n = root();
        if (n == null || !n.isActive()) return "";
        for (BtNode c = n.runningChild(); c != null; c = n.runningChild()) n = c;
        return n.label();
    }

    /** 葉の実行時例外の累計（テスト・診断用）。 */
    public int errorCount() {
        return errorCount;
    }

    // ==========================================
    // BtNode.Context
    // ==========================================

    @Override
    public CustomBioMobEntity mob() {
        return mob;
    }

    @Override
    public Blackboard blackboard() {
        return blackboard;
    }

    @Override
    public int now() {
        return mob.tickCount;
    }

    @Override
    public void reportError(BtNode node, RuntimeException e) {
        errorCount++;
        if (loggedErrors.add(node.label() + ":" + e.getClass().getName())) {
            Lunex.LOGGER.error("[BioMob] 木のノード {} が例外を投げました（モブ {}。以後このノードの同じ例外は記録しません）",
                    node.label(), mob.getUUID(), e);
        }
    }

    @Override
    public double nextRandom() {
        return mob.getRandom().nextDouble();
    }

    @Override
    protected int phase(int interval) {
        return BtSensing.phase(mob, interval);
    }

    @Override
    public void taskEnded(BtNode leaf, TaskResult result) {
        if (recentTasks.size() >= RECENT_TASKS) recentTasks.removeFirst();
        recentTasks.addLast(result);
        super.taskEnded(leaf, result);
    }

    /** 命令（Lua の記憶の書き換え・移動の指示など）を通知する。 */
    public void command(String what) {
        post(new MobEvent(MobEvent.Kind.COMMAND, mob.tickCount, null, what));
    }

    /** 直近のタスクの結末（古い順）。 */
    public List<TaskResult> recentTasks() {
        return List.copyOf(recentTasks);
    }
}
