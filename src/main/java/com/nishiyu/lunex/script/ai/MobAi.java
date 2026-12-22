package com.nishiyu.lunex.script.ai;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.bt.BehaviorTree;
import com.nishiyu.lunex.bio.entity.bt.Blackboard;
import com.nishiyu.lunex.bio.entity.bt.BtConditions;
import com.nishiyu.lunex.bio.entity.bt.BtNode;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.bio.entity.bt.BtNodes;
import com.nishiyu.lunex.bio.entity.bt.BtSensing;
import com.nishiyu.lunex.bio.entity.bt.MobEvent;
import com.nishiyu.lunex.bio.entity.bt.TreeSpec;
import com.nishiyu.lunex.script.lang.run.Limits;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * BioMob 1 体の共有 AI（PE-5）。{@link AiAgent}（スクリプトの個体）とワールドをつなぐ主スレッドの側。
 * <ul>
 *   <li>並列の区間の前（{@link #gather}）: 定義の世代交代を確かめ、取っ手の写し・{@code mob.sense}・観測の値をワールドから読んで渡す</li>
 *   <li>並列の区間の後（{@link #publish}）: 木を組んで AI 段に載せ、条件の変化で木を起こし、行動を {@code Bt.Run} のノードへ渡す</li>
 *   <li>エンティティから: 被害・クリック・命令・アドオンのイベントを積む。保存・読み込み・除去</li>
 * </ul>
 * 失敗した・定義がない個体は AI 段を外し、ビヘイビアの木だけで動く（組み込み動作に戻す）。
 */
public final class MobAi {

    /** NBT の鍵。{@code Id} と、動いていれば {@code State}（実行状態）。 */
    public static final String TAG = "LunexAi";
    private static final String HIDDEN = "§ai.";

    private final CustomBioMobEntity mob;
    @Nullable
    private String id;
    @Nullable
    private AiAgent agent;
    @Nullable
    private byte[] pendingState;
    private boolean registered;
    private boolean treeInstalled;
    private String reported = "";
    private int starts;

    private final Map<Integer, AiAgent.ActResult> readyActs = new HashMap<>();
    /** {@code Bt.Run} ごとに最後に作った行動の葉（同じ行動なら使い回す。{@link #buildAct}）。 */
    private final Map<Integer, BuiltAct> builtActs = new HashMap<>();
    private final Map<Integer, SenseTracker> senses = new HashMap<>();
    private final Map<String, Observation> observations = new LinkedHashMap<>();
    @Nullable
    private Observation threat;
    private Entity lastThreat;
    private int nextHidden;

    public MobAi(CustomBioMobEntity mob) {
        this.mob = mob;
    }

    // ==========================================
    // 状態
    // ==========================================

    /** 載せた AI の ID（なければ null）。 */
    @Nullable
    public String id() {
        return id;
    }

    /** スクリプトの個体（テスト・診断用。定義がない・まだ始めていなければ null）。 */
    @Nullable
    public AiAgent agent() {
        return agent;
    }

    /** AI 段に木が載っている。 */
    public boolean isRunning() {
        return treeInstalled && agent != null && agent.state() == AiAgent.State.ACTIVE;
    }

    /** 実行状態を作り直した回数（初回・世代交代。テスト用）。 */
    public int starts() {
        return starts;
    }

    /** 状態の説明（コマンドの {@code status}）。 */
    public String describe() {
        if (id == null) return "no AI";
        AiDefinition def = AiDefinitions.get(id);
        if (def == null) return id + ": not loaded" + (AiDefinitions.problem(id) != null ? " (" + AiDefinitions.problem(id) + ")" : "");
        if (agent == null) return id + ": starting";
        return id + " v" + agent.definition().version() + ": " + agent.state().name().toLowerCase(java.util.Locale.ROOT)
                + (agent.state() == AiAgent.State.FAILED ? " (" + agent.failure() + ")" : "")
                + (agent.restoreNote().isEmpty() ? "" : " [restore: " + agent.restoreNote() + "]")
                + " | path: " + mob.brain.runningPath();
    }

    // ==========================================
    // 割り当て
    // ==========================================

    /** AI を載せる（次の tick に始める）。同じ ID でも始め直す。 */
    public void assign(String aiId) {
        reset();
        this.id = aiId;
        this.pendingState = null;
        tick();
    }

    /** AI を外し、ビヘイビアの木だけに戻す。 */
    public void clear() {
        reset();
        this.id = null;
        this.pendingState = null;
        if (registered) AiScheduler.unregister(this);
        registered = false;
    }

    /** 止めた AI をやり直す（定義が同じでも）。 */
    public void restart() {
        if (id == null) return;
        String keep = id;
        reset();
        this.id = keep;
    }

    private void reset() {
        if (agent != null) agent.stop();
        agent = null;
        uninstall();
        readyActs.clear();
        builtActs.clear();
        senses.clear();
        observations.clear();
        threat = null;
        lastThreat = null;
        reported = "";
    }

    private void uninstall() {
        if (treeInstalled) mob.brain.setAiTree(null);
        treeInstalled = false;
    }

    // ==========================================
    // エンティティから
    // ==========================================

    /** 毎 tick（サーバー）。区間に加わる。 */
    public void tick() {
        if (id != null && !registered && !mob.isRemoved() && mob.level() instanceof ServerLevel) {
            AiScheduler.register(this);
            registered = true;
        }
    }

    /** ワールドから外れた（除去・アンロード）。実行状態を解放する（保存は先に済んでいる）。 */
    public void onRemoved() {
        if (registered) AiScheduler.unregister(this);
        registered = false;
        if (agent != null) {
            if (agent.state() == AiAgent.State.ACTIVE) pendingState = safeSave(agent);
            agent.stop();
            agent = null;
        }
        treeInstalled = false;
        readyActs.clear();
        builtActs.clear();
        senses.clear();
        observations.clear();
        threat = null;
    }

    public void onHurt(float amount, DamageSource source) {
        if (!subscribed("Hurt")) return;
        Entity attacker = source.getEntity();
        agent.post("Hurt", (double) amount, source.getMsgId(), attacker == null ? null : ref(attacker));
    }

    public void onClick(Player player) {
        if (!subscribed("Click")) return;
        agent.post("Click", ref(player));
    }

    /** AI へ命令を送る（{@code mob.Command += name => …}）。 */
    public void command(String name) {
        if (subscribed("Command")) agent.post("Command", name);
    }

    /**
     * イベントを送る（アドオンが台帳に宣言したイベント）。値は数・文字列・真偽値・エンティティ（取っ手にする）・{@link BlockPos}（{@code Pos}）。
     * 購読していなければ送らない。
     */
    public void fire(String event, Object... args) {
        if (!subscribed(event)) return;
        Object[] a = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            Object v = args[i];
            if (v instanceof Entity e) v = ref(e);
            else if (v instanceof BlockPos p) v = AiValues.pos(p.getX(), p.getY(), p.getZ());
            else if (v instanceof Float f) v = (double) f;
            a[i] = v;
        }
        agent.post(event, a);
    }

    private boolean subscribed(String event) {
        return agent != null && agent.state() == AiAgent.State.ACTIVE && agent.isSubscribed(event);
    }

    // ==========================================
    // 保存
    // ==========================================

    public void save(CompoundTag tag) {
        if (id == null) return;
        CompoundTag t = new CompoundTag();
        t.putString("Id", id);
        byte[] state = pendingState;
        if (agent != null && agent.state() == AiAgent.State.ACTIVE) {
            try {
                state = agent.save();
            } catch (RuntimeException e) {
                // 大きすぎる・保存できない値。次の読み込みでは main からやり直す
                state = null;
                warnOnce("save", "AI {} の実行状態を保存できません（モブ {}。読み込み時に Main からやり直します）: {}", id, mob.getUUID(), e.getMessage());
            }
        }
        if (state != null) t.putByteArray("State", state);
        tag.put(TAG, t);
    }

    public void load(CompoundTag tag) {
        reset();
        if (!tag.contains(TAG)) {
            id = null;
            pendingState = null;
            return;
        }
        CompoundTag t = tag.getCompound(TAG);
        id = t.getString("Id");
        if (id.isEmpty()) id = null;
        pendingState = t.contains("State") ? t.getByteArray("State") : null;
    }

    // ==========================================
    // 区間の前（主スレッド）
    // ==========================================

    /** 区間の前に呼ぶ。仕事があれば個体を返す。 */
    @Nullable
    AiAgent gather(long tick) {
        if (id == null || mob.isRemoved()) return null;
        AiDefinition def = AiDefinitions.get(id);
        if (def == null) {
            if (agent != null) {
                pendingState = safeSave(agent);
                reset();
            }
            warnOnce("missing:" + id, "AI {} が見つかりません（モブ {} はビヘイビアの木だけで動きます）{}", id, mob.getUUID(),
                    AiDefinitions.problem(id) == null ? "" : ": " + AiDefinitions.problem(id));
            return null;
        }
        if (agent == null || agent.definition().version() != def.version()) {
            // 初回か世代交代。前の個体の状態を引き継ぐ（プログラムが変わっていれば復元を拒み、main からやり直す）
            byte[] state = agent != null ? safeSave(agent) : pendingState;
            reset();
            pendingState = null;
            agent = new AiAgent(def, ref(mob), state, Limits.DEFAULT);
            starts++;
        }
        if (agent.state() == AiAgent.State.FAILED) {
            if (treeInstalled) uninstall();
            warnOnce("failed:" + agent.failure(), "AI {} を止めました（モブ {} はビヘイビアの木だけで動きます）: {}", id, mob.getUUID(), agent.failure());
            return null;
        }
        if (agent.state() == AiAgent.State.STOPPED) return null;
        agent.setNow(tick);
        refreshHandles();
        if (agent.state() == AiAgent.State.ACTIVE) {
            for (SenseTracker s : senses.values()) s.poll();
            for (Observation o : observations.values()) o.evaluate();
            pollThreat();
        }
        if (!agent.needsWork()) return null;
        for (EntityRef r : agent.dormantHandles()) refresh(r, (ServerLevel) mob.level());
        return agent;
    }

    @Nullable
    private byte[] safeSave(AiAgent a) {
        try {
            return a.save();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void refreshHandles() {
        ServerLevel level = (ServerLevel) mob.level();
        boolean changed = false;
        for (EntityRef r : agent.liveHandles()) changed |= refresh(r, level);
        if (changed) agent.markDirty();
    }

    /** 取っ手の写しを更新する。条件を計算し直す値（種類・体力・いるか）が変わったら true（位置だけの変化は false）。 */
    private boolean refresh(EntityRef r, ServerLevel level) {
        // ディメンションを移ったプレイヤーは同じ Entity のままなので、ワールドも確かめる
        Entity e = r.live() instanceof Entity live && !live.isRemoved() && live.level() == level ? live : level.getEntity(UUID.fromString(r.hostId()));
        return copy(r, e, level);
    }

    private static boolean copy(EntityRef r, @Nullable Entity e, ServerLevel level) {
        boolean present = EntityViews.present(e, level);
        // 同じエンティティの種類は変わらないので、写した文字をそのまま使う（毎 tick 全個体で文字を作らない）
        String type = e == null || e == r.live() ? r.entityType() : BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
        if (present) {
            BlockPos p = e.blockPosition();
            r.moveTo(p.getX(), p.getY(), p.getZ());
        }
        if (r.name().isEmpty() && r.hostType().equals("Player") && (e != null || !r.nameChecked())) {
            r.name(EntityViews.playerName(level.getServer(), r.hostId(), e));
        }
        return r.update(e, type, e instanceof LivingEntity le ? le.getHealth() : 0, present);
    }

    /** エンティティの取っ手（同じエンティティには同じ取っ手。写しはすぐに更新する）。 */
    EntityRef ref(Entity e) {
        String type = e == mob ? "Mob" : e instanceof Player ? "Player" : "Entity";
        EntityRef r = agent == null ? new EntityRef(type, e.getStringUUID()) : agent.handle(e.getStringUUID(), type);
        copy(r, e, (ServerLevel) mob.level());
        return r;
    }

    // ==========================================
    // 区間の後（主スレッド）
    // ==========================================

    /** 区間の後に呼ぶ（仕事がなかった個体も）。 */
    void publish() {
        if (agent == null) return;
        if (agent.state() != AiAgent.State.ACTIVE) {
            if (treeInstalled) uninstall();
            return;
        }
        AiTree tree = agent.takeTree();
        if (tree != null) install(tree);
        if (agent.state() != AiAgent.State.ACTIVE) return;
        for (AiAgent.Sense s : agent.takeNewSenses()) senses.put(s.index(), new SenseTracker(s));
        for (String key : agent.takeDroppedObservations()) observations.remove(key);
        for (AiAgent.ObsRequest r : agent.takeObservationRequests()) {
            Observation o = observation(r);
            if (o == null) return; // 作れなかった（AI を止めた）
            observations.put(r.key(), o);
            o.evaluate(); // 次の区間で使えるよう、すぐに値を渡す
        }
        for (AiAgent.ActResult a : agent.takeActs()) readyActs.put(a.slot(), a);
        if (agent.takeAnyConditionChanged()) mob.brain.post(new MobEvent(MobEvent.Kind.SCRIPT, mob.tickCount, null, ""));
        if (threat == null && agent.isSubscribed("Threat")) threat = threatObservation();
    }

    private void install(AiTree tree) {
        BtNode root;
        try {
            root = build(tree, 0);
        } catch (RuntimeException e) {
            agent.stop();
            warnOnce("build", "AI {} の木を組めません（モブ {}）: {}", id, mob.getUUID(), e.getMessage());
            uninstall();
            return;
        }
        readyActs.clear();
        builtActs.clear();
        senses.clear();
        observations.clear();
        mob.grid.release(); // AI を使ったらグリッドモードを抜ける（mob.setTree と同じ）
        mob.brain.setAiTree(root.label(root.label().isEmpty() ? id : root.label()));
        treeInstalled = true;
    }

    private BtNode build(AiTree t, int depth) {
        if (depth > 64) throw new IllegalArgumentException("the tree is too deep");
        switch (t.kind()) {
            case AiTree.CHECK:
                return new AiNodes.Check(this, t.slot()).label(t.label().isEmpty() ? "check" : t.label());
            case AiTree.RUN:
                return new AiNodes.Run(this, t.slot()).label(t.label().isEmpty() ? "run" : t.label());
            default:
                break;
        }
        BtNodeSpec spec = BtNodeSpec.get(ResourceLocation.tryParse(t.kind()));
        if (spec == null) throw new IllegalArgumentException("unknown node " + t.kind());
        if (spec.isExpander()) {
            TreeSpec expanded = spec.expand(t.params());
            if (expanded == null) throw new IllegalArgumentException(spec.qualifiedName() + ": nothing to expand " + t.params());
            BtNode inner = BehaviorTree.compile(expanded);
            String name = t.params().get("id") instanceof String s ? s.substring(s.indexOf(':') + 1) : spec.name();
            return inner.label(t.label().isEmpty() ? name : t.label());
        }
        List<BtNode> children = new ArrayList<>(t.children().size());
        for (AiTree c : t.children()) children.add(build(c, depth + 1));
        String label = t.label();
        if (label.isEmpty()) label = spec == BtNodes.GUARD.get() ? "when" : spec.name();
        return spec.create(t.params(), children).label(label);
    }

    // ==========================================
    // bt.run と bt.check（AiNodes から）
    // ==========================================

    boolean condition(int slot) {
        return agent != null && agent.condition(slot);
    }

    boolean running() {
        return agent != null && agent.state() == AiAgent.State.ACTIVE;
    }

    /** 外からの入力を受けた回数（{@code Bt.Run} が失敗の後の待ちをやめる目安。{@link AiAgent#inputs()}）。 */
    long inputs() {
        return agent == null ? 0 : agent.inputs();
    }

    long requestRun(int slot) {
        if (!running()) return 0;
        readyActs.remove(slot);
        return agent.requestRun(slot);
    }

    void cancelRun(long request) {
        if (agent != null) agent.cancelRun(request);
    }

    @Nullable
    AiAgent.Act takeAct(int slot, long request) {
        AiAgent.ActResult r = readyActs.get(slot);
        if (r == null || r.requestId() != request) return null;
        readyActs.remove(slot);
        return r.act();
    }

    /** {@code Bt.Run} が作った行動の葉と、作ったときの行動の ID・引数。 */
    private record BuiltAct(String spec, Map<String, Object> params, BtNode node) {
    }

    /**
     * 行動の葉を作る（記憶のキーの引数は、隠したキーに対象を入れて渡す）。作れなければ null。
     * <p>
     * 同じ {@code Bt.Run} が前と同じ行動（ID と引数。対象は隠したキーで渡すので含めない）を返したら、前の葉を使い回す（PE-6）。
     * BT の木では同じ位置の葉は同じノードなので、葉が持つ状態（{@code find_block} の探し直しの予約など）は次の開始まで残る。
     * 毎回作り直すと、{@code find_block} は初回の探索をモブごとの位相まで待つ（失敗する）ので、いつまでも探さない。
     */
    @Nullable
    BtNode buildAct(int slot, AiAgent.Act act) {
        BtNodeSpec spec = BtNodeSpec.get(ResourceLocation.tryParse(act.spec()));
        if (spec == null) return null;
        String hidden = HIDDEN + "run" + slot;
        Map<String, Object> values = new HashMap<>(act.params());
        Blackboard bb = mob.brain.blackboard();
        for (BtNodeSpec.KeyUse k : spec.keys()) {
            if (k.write()) {
                values.put(k.param(), hidden);
                bb.remove(hidden);
            } else if (act.target() != null) {
                values.put(k.param(), hidden);
                Object target = resolve(act.target());
                if (target == null) bb.remove(hidden);
                else bb.set(hidden, target);
            }
        }
        BuiltAct previous = builtActs.get(slot);
        if (previous != null && previous.spec().equals(act.spec()) && previous.params().equals(values) && !previous.node().isActive()) {
            return previous.node();
        }
        List<String> problems = spec.validate(values);
        if (!problems.isEmpty()) {
            warnOnce("act:" + problems, "AI {} の行動を作れません（モブ {}）: {}", id, mob.getUUID(), problems);
            return null;
        }
        try {
            BtNode node = spec.create(values, List.of()).label(spec.name());
            builtActs.put(slot, new BuiltAct(act.spec(), Map.copyOf(values), node));
            return node;
        } catch (IllegalArgumentException e) {
            warnOnce("act:" + e.getMessage(), "AI {} の行動を作れません（モブ {}）: {}", id, mob.getUUID(), e.getMessage());
            return null;
        }
    }

    /** 探す行動が見つけた位置を、関数へ返す。 */
    void reportFound(int slot, AiAgent.Act act) {
        BlockPos p = mob.brain.blackboard().block(HIDDEN + "run" + slot);
        if (p != null && agent != null) agent.found(slot, act.callback(), p.getX(), p.getY(), p.getZ());
    }

    /** スクリプトの値（取っ手・{@code Pos}）をワールドの値にする。 */
    @Nullable
    private Object resolve(Object v) {
        if (v instanceof EntityRef r) {
            if (r.live() instanceof Entity e && EntityViews.present(e, mob.level())) return e;
            Entity e = ((ServerLevel) mob.level()).getEntity(UUID.fromString(r.hostId()));
            return e != null && e.isAlive() ? e : null;
        }
        int[] p = AiValues.posOf(v);
        return p == null ? null : new BlockPos(p[0], p[1], p[2]);
    }

    // ==========================================
    // 観測（条件の葉を主スレッドで評価する）
    // ==========================================

    /** 観測で葉を評価する文脈。モブの文脈に任せるが、木の依存先の登録・資源の取り合いには加わらない。 */
    private final BtNode.Context observeContext = new BtNode.Context() {
        @Override
        public CustomBioMobEntity mob() {
            return mob;
        }

        @Override
        public Blackboard blackboard() {
            return mob.brain.blackboard();
        }

        @Override
        public int now() {
            return mob.tickCount;
        }

        @Override
        public void reportError(BtNode node, RuntimeException e) {
            warnOnce("observe:" + node.label(), "AI {} の観測 {} が失敗しました（モブ {}）: {}", id, node.label(), mob.getUUID(), e.toString());
        }

        @Override
        public void claim(BtNode.Resource resource, BtNode owner) {
        }

        @Override
        public boolean release(BtNode.Resource resource, BtNode owner) {
            return false;
        }

        @Nullable
        @Override
        public MobEvent lastEvent(MobEvent.Kind kind) {
            return mob.brain.lastEvent(kind);
        }

        @Override
        public double nextRandom() {
            return mob.getRandom().nextDouble();
        }
    };

    private final class Observation {
        final String key;
        final BtNode leaf;
        final String hidden;
        final Object target;

        Observation(String key, BtNode leaf, String hidden, Object target) {
            this.key = key;
            this.leaf = leaf;
            this.hidden = hidden;
            this.target = target;
        }

        /** 評価して値を渡す。 */
        boolean evaluate() {
            if (hidden != null) {
                Object t = resolve(target);
                if (t == null) mob.brain.blackboard().remove(hidden);
                else mob.brain.blackboard().set(hidden, t);
            }
            boolean v = BtNode.stepInner(leaf, observeContext) == BtNode.Status.SUCCESS;
            if (key != null && agent != null) agent.setObservation(key, v);
            return v;
        }
    }

    @Nullable
    private Observation observation(AiAgent.ObsRequest r) {
        BtNodeSpec spec = BtNodeSpec.get(ResourceLocation.tryParse(r.spec()));
        if (spec == null) return null;
        Map<String, Object> values = new HashMap<>(r.params());
        String hidden = null;
        for (BtNodeSpec.KeyUse k : spec.keys()) {
            if (k.write() || r.target() == null) continue;
            if (hidden == null) hidden = HIDDEN + "obs" + (nextHidden++);
            values.put(k.param(), hidden);
        }
        try {
            return new Observation(r.key(), spec.create(values, List.of()).label(spec.name()), hidden, r.target());
        } catch (IllegalArgumentException e) {
            agent.stop();
            uninstall();
            warnOnce("observe", "AI {} の観測を作れません（モブ {}）: {}", id, mob.getUUID(), e.getMessage());
            return null;
        }
    }

    /** {@code mob.Threat += …}: 主人を脅かす相手（BT の owner_threat と同じ判定）が変わったら送る。 */
    private Observation threatObservation() {
        String hidden = HIDDEN + "threat";
        BtNode leaf = BtConditions.OWNER_THREAT.get().create(Map.of("store", hidden), List.of()).label("owner_threat");
        return new Observation(null, leaf, null, null);
    }

    private void pollThreat() {
        if (threat == null) return;
        Entity e = threat.evaluate() ? mob.brain.blackboard().entity(HIDDEN + "threat") : null;
        if (e != null && e != lastThreat) agent.post("Threat", ref(e));
        lastThreat = e;
    }

    // ==========================================
    // mob.sense
    // ==========================================

    /** 半径内で最も近い、見えている相手を見回る（BT の entity_near と同じ探索の間隔・位相・確かめ方）。 */
    private final class SenseTracker {
        final AiAgent.Sense sense;
        Predicate<Entity> match;
        Predicate<Entity> filter;
        int nextCheck = BtSensing.UNSCHEDULED;
        @Nullable
        Entity found;
        @Nullable
        Entity reported;

        SenseTracker(AiAgent.Sense sense) {
            this.sense = sense;
        }

        void poll() {
            if (match == null) {
                filter = BtSensing.filter(mob, sense.filter());
                match = BtSensing.entityType("mob.Sense", "group", sense.group()).and(filter);
            }
            double r = BtSensing.sensingRadius(mob, sense.radius());
            int now = mob.tickCount;
            if (nextCheck == BtSensing.UNSCHEDULED) nextCheck = BtSensing.nextScan(mob, now, BtSensing.SEARCH_INTERVAL);
            if (now >= nextCheck) {
                nextCheck = BtSensing.nextScan(mob, now + 1, BtSensing.SEARCH_INTERVAL);
                found = BtSensing.nearestVisible(mob, match, r);
            }
            Entity e = found;
            if (e != null && (!e.isAlive() || e.isRemoved() || !filter.test(e) || mob.distanceToSqr(e) > r * r)) {
                found = null;
                e = null;
            }
            if (e == reported) return;
            if (reported != null) agent.sensed(sense.index(), false, ref(reported));
            if (e != null) agent.sensed(sense.index(), true, ref(e));
            reported = e;
        }
    }

    // ==========================================
    // 補助
    // ==========================================

    private void warnOnce(String key, String format, Object... args) {
        if (key.equals(reported)) return;
        reported = key;
        Lunex.LOGGER.warn("[BioMob AI] " + format, args);
    }
}
