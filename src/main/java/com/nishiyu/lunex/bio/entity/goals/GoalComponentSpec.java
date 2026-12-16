package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.lua.LuaSchema.LuaDoc;
import com.nishiyu.lunex.lua.LuaSchema.LuaType;
import com.nishiyu.lunex.lua.LuaSchema.Param;
import com.nishiyu.lunex.lua.LuaSchema.ParamSchema;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredHolder;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Supplier;

/**
 * Goal 部品（条件・アクション）の宣言（レジストリ {@code lunex:goal_component}。COMPILATION_SPEC §10.5 PX-4）。
 * <p>
 * 部品は Lua から見える名前（{@code "TargetBlock.IsSet"}）、引数スキーマ（{@link ParamSchema}：型・既定値・必須）、
 * 必要特性、説明を持ち、{@link #compile} で<b>部品インスタンス</b>を作る。探索キャッシュ・タイマーなどの内部状態は
 * インスタンスのフィールドに持つ（旧 {@code aiBlackboard} の文字列キー {@code "rem_blk_" + id} 等を置き換える）。
 * ブラックボードに残すのは、ユーザーが見る {@code state_*} キーと {@code System.StartTimer} の {@code timer_*} だけ。
 * <p>
 * 引数は構築時（Lua の呼び出し時・プリセットの組み立て時）に {@link #validate} で検証し、未知の引数・型違い・必須引数の欠落を
 * 部品名と引数名を含む文で返す（決定 LH）。
 *
 * @param <I> インスタンスの型（{@link Condition} または {@link Action}）
 */
public final class GoalComponentSpec<I> {

    /** 部品の種別。 */
    public enum Kind {
        CONDITION("条件", "GoalCondition"), ACTION("アクション", "GoalAction");

        private final String label;
        private final String luaGlobal;

        Kind(String label, String luaGlobal) {
            this.label = label;
            this.luaGlobal = luaGlobal;
        }

        public String label() {
            return label;
        }

        /** Lua DSL のグローバル名（{@code GoalCondition} / {@code GoalAction}）。 */
        public String luaGlobal() {
            return luaGlobal;
        }

        /** レジストリ ID のパスの接頭辞。 */
        String pathPrefix() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** 部品インスタンスの実行時の文脈（Goal 1 つにつき 1 つ）。 */
    public interface Context {
        CustomBioMobEntity mob();

        /** ユーザーが見るステート（{@code state_*}）・タイマー（{@code timer_*}）。モブごとに共有。 */
        Map<String, Object> blackboard();

        /** この Goal が始まった tick。始まっていなければ -1。 */
        int goalStartTick();
    }

    /** 条件のインスタンス。 */
    @FunctionalInterface
    public interface Condition {
        boolean test(Context ctx);

        Condition ALWAYS_FALSE = ctx -> false;
    }

    /** アクションのインスタンス。 */
    @FunctionalInterface
    public interface Action {
        void run(Context ctx);
    }

    /** 検証済みの引数からインスタンスを作る。 */
    @FunctionalInterface
    public interface Compiler<I> {
        I compile(Params params);
    }

    private final Kind kind;
    private final String name;
    private final ParamSchema params;
    private final List<ResourceLocation> requiredTraits;
    private final LuaDoc doc;
    private final boolean internal;
    private final boolean evaluatedFirst;
    private final Compiler<I> compiler;

    private GoalComponentSpec(Builder<I> b) {
        this.kind = b.kind;
        this.name = b.name;
        this.params = new ParamSchema(b.params);
        this.requiredTraits = List.copyOf(b.requiredTraits);
        this.doc = Objects.requireNonNull(b.doc, name + ": describe がない");
        this.internal = b.internal;
        this.evaluatedFirst = b.evaluatedFirst;
        this.compiler = Objects.requireNonNull(b.compiler, name + ": compile がない");
    }

    public Kind kind() {
        return kind;
    }

    /** Lua から見える名前（{@code "TargetBlock.IsSet"}）。種別ごとに一意。 */
    public String name() {
        return name;
    }

    public ParamSchema params() {
        return params;
    }

    public List<ResourceLocation> requiredTraits() {
        return requiredTraits;
    }

    public LuaDoc doc() {
        return doc;
    }

    /** ノードエディタの選択肢に出さない内部用（ステート遷移の部品）。 */
    public boolean internal() {
        return internal;
    }

    /** canUse の中で他の条件より先に評価する（ステート判定の部品）。 */
    public boolean evaluatedFirst() {
        return evaluatedFirst;
    }

    /** 引数の値を検証する（空なら妥当）。値は String / Double / Boolean。 */
    public List<String> validate(Map<String, ?> values) {
        return params.check(kind.luaGlobal() + "." + name, values);
    }

    /** 引数からインスタンスを作る。値は {@link #validate} 済みであること。 */
    public I compile(Map<String, ?> values) {
        return compiler.compile(new Params(kind.luaGlobal() + "." + name, params, values));
    }

    // ==========================================
    // 参照（プリセットの組み立て・Lua DSL 用）
    // ==========================================

    /**
     * 部品の宣言定数。プリセットは名前の文字列ではなくこれを参照して組み立てる（{@code TARGET_BLOCK_IS_SET.with()}）。
     */
    public static final class Ref<I> implements Supplier<GoalComponentSpec<I>> {
        private final Kind kind;
        private final String name;
        private final DeferredHolder<GoalComponentSpec<?>, GoalComponentSpec<I>> holder;

        Ref(Kind kind, String name, DeferredHolder<GoalComponentSpec<?>, GoalComponentSpec<I>> holder) {
            this.kind = kind;
            this.name = name;
            this.holder = holder;
        }

        public Kind kind() {
            return kind;
        }

        public String name() {
            return name;
        }

        public ResourceLocation id() {
            return holder.getId();
        }

        @Override
        public GoalComponentSpec<I> get() {
            return holder.get();
        }

        /** 引数付きの呼び出し。{@code kv} は 名前, 値, 名前, 値 … */
        public GoalDefinition.Call with(Object... kv) {
            return GoalDefinition.Call.of(kind, name, false, kv);
        }

        /** 否定した条件の呼び出し。 */
        public GoalDefinition.Call not(Object... kv) {
            if (kind != Kind.CONDITION) throw new IllegalStateException(name + ": アクションは否定できない");
            return GoalDefinition.Call.of(kind, name, true, kv);
        }
    }

    /** 部品を宣言して登録する（{@code namespace} の DeferredRegister へ）。レジストリ ID は名前から作る。 */
    public static <I> Ref<I> register(net.neoforged.neoforge.registries.DeferredRegister<GoalComponentSpec<?>> register,
                                      Builder<I> builder) {
        String name = builder.name;
        DeferredHolder<GoalComponentSpec<?>, GoalComponentSpec<I>> holder = register.register(pathOf(builder.kind, name), builder::build);
        return new Ref<>(builder.kind, name, holder);
    }

    /** {@code "TargetBlock.IsSet"} → {@code "condition/target_block/is_set"}。 */
    static String pathOf(Kind kind, String name) {
        StringBuilder sb = new StringBuilder(kind.pathPrefix());
        for (String seg : name.split("\\.")) {
            sb.append('/');
            for (int i = 0; i < seg.length(); i++) {
                char c = seg.charAt(i);
                if (Character.isUpperCase(c)) {
                    if (i > 0) sb.append('_');
                    sb.append(Character.toLowerCase(c));
                } else {
                    sb.append(c);
                }
            }
        }
        return sb.toString();
    }

    // ==========================================
    // レジストリへの問い合わせ
    // ==========================================

    private static volatile Map<Kind, Map<String, GoalComponentSpec<?>>> byName;

    private static Map<Kind, Map<String, GoalComponentSpec<?>>> index() {
        Map<Kind, Map<String, GoalComponentSpec<?>>> m = byName;
        if (m != null) return m;
        Map<Kind, Map<String, GoalComponentSpec<?>>> built = new EnumMap<>(Kind.class);
        for (Kind k : Kind.values()) built.put(k, new TreeMap<>());
        Registry<GoalComponentSpec<?>> reg = ModRegistries.GOAL_COMPONENT_REGISTRY;
        for (GoalComponentSpec<?> spec : reg) built.get(spec.kind()).putIfAbsent(spec.name(), spec);
        boolean empty = built.values().stream().allMatch(Map::isEmpty);
        if (!empty) byName = built;
        return built;
    }

    /** 名前から部品を引く。未登録なら null。 */
    @Nullable
    public static GoalComponentSpec<?> byName(Kind kind, String name) {
        return index().get(kind).get(name);
    }

    /** 種別ごとの全部品（名前順）。 */
    public static Collection<GoalComponentSpec<?>> all(Kind kind) {
        return Collections.unmodifiableCollection(index().get(kind).values());
    }

    @Nullable
    public static ResourceLocation idOf(GoalComponentSpec<?> spec) {
        return ModRegistries.GOAL_COMPONENT_REGISTRY.getKey(spec);
    }

    /** 呼び出し 1 つを検証する（部品の存在・引数）。空なら妥当。 */
    public static List<String> problemsOf(GoalDefinition.Call call) {
        String label = call.kind().label();
        if (call.type().isEmpty()) return List.of(call.kind().luaGlobal() + ": " + label + "部品に type がない");
        GoalComponentSpec<?> spec = byName(call.kind(), call.type());
        if (spec == null) return List.of(call.kind().luaGlobal() + ": 未登録の" + label + "部品 " + call.type());
        return spec.validate(call.values());
    }

    // ==========================================
    // 宣言
    // ==========================================

    public static Builder<Condition> condition(String name) {
        return new Builder<>(Kind.CONDITION, name);
    }

    public static Builder<Action> action(String name) {
        return new Builder<>(Kind.ACTION, name);
    }

    public static final class Builder<I> {
        private final Kind kind;
        private final String name;
        private final List<Param> params = new ArrayList<>();
        private final List<ResourceLocation> requiredTraits = new ArrayList<>();
        private LuaDoc doc;
        private boolean internal;
        private boolean evaluatedFirst;
        private Compiler<I> compiler;

        private Builder(Kind kind, String name) {
            this.kind = kind;
            this.name = Objects.requireNonNull(name);
        }

        /** 必須引数。 */
        public Builder<I> param(String name, LuaType type) {
            params.add(Param.required(name, type));
            return this;
        }

        /** 省略可能な引数（既定値付き）。 */
        public Builder<I> param(String name, LuaType type, Object defaultValue) {
            params.add(Param.optional(name, type, defaultValue));
            return this;
        }

        public Builder<I> requiresTraits(String... traitIds) {
            for (String t : traitIds) requiredTraits.add(Objects.requireNonNull(ModRegistries.parseId(t), t));
            return this;
        }

        public Builder<I> describe(String ja, String en) {
            this.doc = LuaDoc.of(ja, en);
            return this;
        }

        public Builder<I> internal() {
            this.internal = true;
            return this;
        }

        public Builder<I> evaluatedFirst() {
            this.evaluatedFirst = true;
            return this;
        }

        public Builder<I> compile(Compiler<I> compiler) {
            this.compiler = compiler;
            return this;
        }

        public GoalComponentSpec<I> build() {
            return new GoalComponentSpec<>(this);
        }
    }

    // ==========================================
    // 検証済みの引数
    // ==========================================

    /**
     * 部品インスタンスを作るときの引数（既定値を補った値）。ID の解決（ブロック・アイテム・エンティティ種別）は
     * {@code compile} の中で 1 度だけ行い、結果をインスタンスに持たせる（毎 tick の解析をしない）。
     */
    public static final class Params {
        private final String owner;
        private final ParamSchema schema;
        private final Map<String, ?> values;

        /** @param owner 誤りの文に出す名前（部品名・プリセット名） */
        public Params(String owner, ParamSchema schema, Map<String, ?> values) {
            this.owner = owner;
            this.schema = schema;
            this.values = values;
        }

        private Object raw(String name) {
            Object v = values.get(name);
            if (v != null) return v;
            Param p = schema.get(name).orElseThrow(() -> new IllegalStateException(owner + ": 宣言されていない引数 " + name));
            if (p.defaultValue() == null) throw new IllegalArgumentException(owner + ": 必須引数 " + name + " がない");
            return p.defaultValue();
        }

        public String str(String name) {
            Object v = raw(name);
            if (v instanceof Double d && d == Math.rint(d) && !Double.isInfinite(d)) return String.valueOf(d.longValue());
            return String.valueOf(v);
        }

        public double num(String name) {
            Object v = raw(name);
            if (v instanceof Number n) return n.doubleValue();
            try {
                return Double.parseDouble(String.valueOf(v).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(owner + ": 引数 " + name + " が数値ではない: " + v);
            }
        }

        public int integer(String name) {
            return (int) num(name);
        }

        public boolean bool(String name) {
            Object v = raw(name);
            return v instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(v));
        }

        /** 不正な ID は null。 */
        @Nullable
        public ResourceLocation id(String name) {
            return ResourceLocation.tryParse(str(name));
        }

        /** 登録されていない ID は空気ではなく null（空気と誤一致させない）。 */
        @Nullable
        public Block block(String name) {
            ResourceLocation rl = id(name);
            return rl != null && BuiltInRegistries.BLOCK.containsKey(rl) ? BuiltInRegistries.BLOCK.get(rl) : null;
        }

        @Nullable
        public Item item(String name) {
            ResourceLocation rl = id(name);
            return rl != null && BuiltInRegistries.ITEM.containsKey(rl) ? BuiltInRegistries.ITEM.get(rl) : null;
        }

        @Nullable
        public EntityType<?> entityType(String name) {
            ResourceLocation rl = id(name);
            return rl != null && BuiltInRegistries.ENTITY_TYPE.containsKey(rl) ? BuiltInRegistries.ENTITY_TYPE.get(rl) : null;
        }
    }
}
