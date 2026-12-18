package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.lua.LuaSchema.LuaDoc;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Java の技の宣言（レジストリ {@code lunex:skill}。COMPILATION_SPEC §10.5 PE-3）。
 * <p>
 * 技は <b>溜め</b>（{@link #windup()} tick。立ち止まって相手を見る）→ <b>発動</b>（{@link Effect#activate} を 1 回。
 * {@link #active()} tick の間 {@link Effect#during} を毎 tick）→ <b>硬直</b>（{@link #recovery()} tick）の順に進む。
 * 開始した tick を 0 として、発動は tick {@code windup}、終了（成功）は tick {@code windup + active + recovery}。
 * 溜めの途中で中断・相手を失ったときは発動しない。木からは {@code bt.action.skill{id=…, key=…}} で使う。
 */
public final class SkillSpec {

    /** 技の 1 回の使用（発動から終わりまで。効果が途中の状態を持つ）。 */
    public static final class Use {
        @Nullable
        public final CustomBioMobEntity mob;
        @Nullable
        public final Entity target;
        /** 効果が使う印（突進の「もう当てた」など）。 */
        public boolean hit;

        public Use(@Nullable CustomBioMobEntity mob, @Nullable Entity target) {
            this.mob = mob;
            this.target = target;
        }
    }

    /** 技の効果。 */
    public interface Effect {
        /** 発動の tick に 1 回。false なら失敗（理由 {@code no_effect}）として硬直に入らずに終わる。 */
        boolean activate(Use use);

        /** 発動中の毎 tick（発動の tick の次から {@code active} tick の間）。{@code tick} は発動からの経過（1 始まり）。 */
        default void during(Use use, int tick) {
        }
    }

    private final int windup;
    private final int active;
    private final int recovery;
    private final double range;
    private final boolean needsTarget;
    private final Effect effect;
    private final LuaDoc doc;

    private SkillSpec(Builder b) {
        if (b.windup < 0 || b.active < 0 || b.recovery < 0) throw new IllegalArgumentException("技の時間は 0 以上");
        this.windup = b.windup;
        this.active = b.active;
        this.recovery = b.recovery;
        this.range = b.range;
        this.needsTarget = b.needsTarget;
        this.effect = Objects.requireNonNull(b.effect, "effect");
        this.doc = Objects.requireNonNull(b.doc, "describe");
    }

    public int windup() {
        return windup;
    }

    public int active() {
        return active;
    }

    public int recovery() {
        return recovery;
    }

    /** 使える距離（相手まで。相手を取らない技は 0）。 */
    public double range() {
        return range;
    }

    public boolean needsTarget() {
        return needsTarget;
    }

    public Effect effect() {
        return effect;
    }

    public LuaDoc doc() {
        return doc;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private int windup, active, recovery;
        private double range;
        private boolean needsTarget;
        private Effect effect;
        private LuaDoc doc;

        /** 溜め・発動・硬直の tick 数。 */
        public Builder timing(int windup, int active, int recovery) {
            this.windup = windup;
            this.active = active;
            this.recovery = recovery;
            return this;
        }

        /** 相手（記憶の {@code key}）を要し、{@code range} 以内でだけ使える。 */
        public Builder target(double range) {
            this.needsTarget = true;
            this.range = range;
            return this;
        }

        public Builder effect(Effect effect) {
            this.effect = effect;
            return this;
        }

        public Builder describe(String ja, String en) {
            this.doc = LuaDoc.of(ja, en);
            return this;
        }

        public SkillSpec build() {
            return new SkillSpec(this);
        }
    }

    public static DeferredHolder<SkillSpec, SkillSpec> register(DeferredRegister<SkillSpec> register, String path, java.util.function.Supplier<SkillSpec> spec) {
        return register.register(path, spec);
    }

    @Nullable
    public static SkillSpec get(@Nullable ResourceLocation id) {
        return id == null ? null : ModRegistries.SKILL_REGISTRY.get(id);
    }

    @Nullable
    public static ResourceLocation idOf(SkillSpec spec) {
        return ModRegistries.SKILL_REGISTRY.getKey(spec);
    }
}
