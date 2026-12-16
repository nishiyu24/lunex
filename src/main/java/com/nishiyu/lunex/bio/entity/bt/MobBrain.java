package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.BehaviorSpec;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * モブ 1 体のビヘイビアツリー（COMPILATION_SPEC §10.5 PT・決定 LM）。メインスレッド専用。
 * <p>
 * 根は {@link Stage} の順の {@code priority}（SCRIPT → SURVIVAL → COMBAT → WORK → FOLLOW → IDLE）。各段には、モブのビヘイビアのうち
 * その段の木を持つものを選んだ順に並べる。Lua の {@code mob.setTree(tree)} は SCRIPT 段に載り（{@code replace = true} なら根を置き換え）、
 * {@link Stage#AMBIENT} の木は根の外で毎 tick 並行に動く。
 * <p>
 * {@link BehaviorTreeRunner}（モブの唯一の移動・視線の Goal）が毎 tick {@link #tick} を呼ぶ。
 */
public final class MobBrain implements BtNode.Context {

    private final CustomBioMobEntity mob;
    private final Blackboard blackboard = new Blackboard();
    private final EnumMap<BtNode.Resource, BtNode> owners = new EnumMap<>(BtNode.Resource.class);
    private final Set<String> loggedErrors = new HashSet<>();

    /** ビヘイビアから組んだ段の木（段の順）。 */
    private final EnumMap<Stage, List<TreeSpec>> behaviorStages = new EnumMap<>(Stage.class);
    @Nullable
    private TreeSpec scriptTree;
    private boolean scriptReplaces;

    @Nullable
    private BtNode root;
    private final List<BtNode> ambient = new ArrayList<>();
    @Nullable
    private TreeSpec rootSpec;

    private int errorCount;
    private volatile String runningPath = "";
    /** 表示中の枝（ノードの並び）と、比較用の作業領域。メインスレッドだけが触る。 */
    private final List<BtNode> shownPath = new ArrayList<>();
    private final List<BtNode> scratchPath = new ArrayList<>();

    public MobBrain(CustomBioMobEntity mob) {
        this.mob = mob;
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

    /** 根の宣言（テスト・表示用。木が無ければ null）。 */
    @Nullable
    public TreeSpec rootSpec() {
        return rootSpec;
    }

    private void rebuild() {
        halt();
        root = null;
        ambient.clear();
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
        if (!scriptReplaces) {
            for (TreeSpec t : behaviorStages.getOrDefault(Stage.AMBIENT, List.of())) {
                BtNode n = compileOrLog(t);
                if (n != null) ambient.add(n);
            }
        }
        clearRunningPath();
    }

    @Nullable
    private TreeSpec assemble() {
        // 段は 1 段ぶんの priority で包む（実行中の枝に「SCRIPT > <木の名前> > …」と段と木の名前の両方が出る）
        if (scriptTree != null && scriptReplaces) return BtNodes.priority(scriptTree).named(Stage.SCRIPT.name());
        List<TreeSpec> stages = new ArrayList<>();
        if (scriptTree != null) stages.add(BtNodes.priority(scriptTree).named(Stage.SCRIPT.name()));
        for (Stage stage : Stage.values()) {
            if (stage == Stage.SCRIPT || stage == Stage.AMBIENT) continue;
            List<TreeSpec> trees = behaviorStages.get(stage);
            if (trees == null || trees.isEmpty()) continue;
            stages.add(BtNodes.priority(trees).named(stage.name()));
        }
        if (stages.isEmpty()) return null;
        return BtNodes.priority(stages).named("root");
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

    public boolean hasTree() {
        return root != null || !ambient.isEmpty();
    }

    /** 1 tick 進める。 */
    public void tick() {
        for (BtNode n : ambient) n.tick(this);
        if (root != null) root.tick(this);
        if ((mob.tickCount & 3) == 0) updateRunningPath();
    }

    /** 実行中のノードをすべて中断する（片付けを呼ぶ）。次の {@link #tick} で根から始め直す。 */
    public void halt() {
        if (root != null) root.halt(this);
        for (BtNode n : ambient) n.halt(this);
        owners.clear();
        clearRunningPath();
    }

    /**
     * 実行中の枝が変わったときだけ表示用の文字列を作り直す。枝はノードの同一性で比べ、変わらない間は割り当てをしない
     * （条件ノードは毎 tick 開始・終了するため「開始・終了があったか」では判定できない）。
     */
    private void updateRunningPath() {
        scratchPath.clear();
        for (BtNode n = root; n != null && n.isActive(); n = n.runningChild()) scratchPath.add(n);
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
    public void claim(BtNode.Resource resource, BtNode owner) {
        owners.put(resource, owner);
    }

    @Override
    public boolean release(BtNode.Resource resource, BtNode owner) {
        if (owners.get(resource) != owner) return false;
        owners.remove(resource);
        return true;
    }
}
