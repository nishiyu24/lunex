package com.nishiyu.lunex.bio.entity.goals;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.bio.entity.goals.GoalComponentSpec.Params;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.lua.LuaSchema.LuaDoc;
import com.nishiyu.lunex.lua.LuaSchema.LuaType;
import com.nishiyu.lunex.lua.LuaSchema.Param;
import com.nishiyu.lunex.lua.LuaSchema.ParamSchema;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.goal.Goal;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * 名前付きの AI Goal の宣言（レジストリ {@code lunex:goal_preset}。COMPILATION_SPEC §10.5 PX-4）。
 * ビヘイビア（{@code BehaviorSpec}）と Lua の {@code mob.addGoal(name, options)} から使う。
 * <ul>
 *   <li><b>部品の組み合わせ</b>（{@link Builder#define}）: 部品の宣言定数（{@link GoalComponentSpec.Ref}）を直接参照して
 *       {@link GoalDefinition} を組む純データ。モブ無しで組み立てられ、整合を単体テストで検査できる。</li>
 *   <li><b>Java Goal</b>（{@link Builder#javaGoal}）: 部品では表せない状態機械（{@link BehaviorGoals}）。</li>
 * </ul>
 * オプションは {@link ParamSchema} で宣言し、未知のオプション・型違いは構築時に検出する（決定 LH）。
 */
public final class GoalPresetSpec {

    /** 部品の組み合わせを組む。 */
    @FunctionalInterface
    public interface Definer {
        GoalDefinition define(double speed, Params options);
    }

    /** Java の Goal を作る。 */
    @FunctionalInterface
    public interface GoalFactory {
        Goal create(CustomBioMobEntity mob, double speed, Params options);
    }

    private final String name;
    private final ParamSchema options;
    private final LuaDoc doc;
    @Nullable
    private final Definer definer;
    @Nullable
    private final GoalFactory factory;

    private GoalPresetSpec(Builder b) {
        this.name = b.name;
        this.options = new ParamSchema(b.options);
        this.doc = b.doc;
        this.definer = b.definer;
        this.factory = b.factory;
        if ((definer == null) == (factory == null)) throw new IllegalStateException(name + ": define と javaGoal のどちらか 1 つを指定する");
    }

    /** Lua から見える名前（{@code "FollowPlayer"}）。 */
    public String name() {
        return name;
    }

    public ParamSchema options() {
        return options;
    }

    public LuaDoc doc() {
        return doc;
    }

    public boolean isJavaGoal() {
        return factory != null;
    }

    /** オプションの値を検証する（空なら妥当）。 */
    public List<String> validateOptions(Map<String, ?> values) {
        return options.check("Goal " + name, values);
    }

    private Params params(Map<String, ?> values) {
        return new Params("Goal " + name, options, values);
    }

    /** 部品の組み合わせの定義（モブ不要）。Java Goal なら null。 */
    @Nullable
    public GoalDefinition definition(double speed, Map<String, ?> options) {
        return definer == null ? null : definer.define(speed, params(options));
    }

    /** Goal を作る（メインスレッドから呼ぶ）。オプションは {@link #validateOptions} 済みであること。 */
    public Goal create(CustomBioMobEntity mob, double speed, Map<String, ?> options) {
        if (factory != null) return factory.create(mob, speed, params(options));
        return new DynamicComponentGoal(mob, Objects.requireNonNull(definition(speed, options)), name);
    }

    /** 攻撃対象を選ぶ Goal（targetSelector へ入れる）か。 */
    public static boolean isTargetGoal(Goal goal) {
        return goal.getFlags().contains(Goal.Flag.TARGET);
    }

    /** {@code "FollowPlayer"} → {@code "follow_player"}。 */
    static String pathOf(String name) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) sb.append('_');
                sb.append(Character.toLowerCase(c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    // ==========================================
    // レジストリへの問い合わせ
    // ==========================================

    private static volatile Map<String, GoalPresetSpec> byName;

    private static Map<String, GoalPresetSpec> index() {
        Map<String, GoalPresetSpec> m = byName;
        if (m != null) return m;
        Map<String, GoalPresetSpec> built = new LinkedHashMap<>();
        for (GoalPresetSpec spec : ModRegistries.GOAL_PRESET_REGISTRY) built.putIfAbsent(spec.name(), spec);
        if (!built.isEmpty()) byName = built;
        return built;
    }

    @Nullable
    public static GoalPresetSpec byName(String name) {
        return index().get(name);
    }

    /** 全プリセット（レジストリ順）。 */
    public static Collection<GoalPresetSpec> all() {
        return Collections.unmodifiableCollection(index().values());
    }

    @Nullable
    public static ResourceLocation idOf(GoalPresetSpec spec) {
        Registry<GoalPresetSpec> reg = ModRegistries.GOAL_PRESET_REGISTRY;
        return reg.getKey(spec);
    }

    // ==========================================
    // 宣言
    // ==========================================

    public static Builder builder(String name) {
        return new Builder(name);
    }

    public static final class Builder {
        private final String name;
        private final List<Param> options = new ArrayList<>();
        private LuaDoc doc = LuaDoc.EMPTY;
        private Definer definer;
        private GoalFactory factory;

        private Builder(String name) {
            this.name = Objects.requireNonNull(name);
        }

        /** 省略可能なオプション（既定値付き）。 */
        public Builder option(String name, LuaType type, Object defaultValue) {
            options.add(Param.optional(name, type, defaultValue));
            return this;
        }

        public Builder describe(String ja, String en) {
            this.doc = LuaDoc.of(ja, en);
            return this;
        }

        public Builder define(Definer definer) {
            this.definer = definer;
            return this;
        }

        public Builder javaGoal(GoalFactory factory) {
            this.factory = factory;
            return this;
        }

        public GoalPresetSpec build() {
            return new GoalPresetSpec(this);
        }
    }
}
