package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.lua.LuaSchema.LuaDoc;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.Objects;

/**
 * センサーの種類の宣言（レジストリ {@code lunex:sensor}。COMPILATION_SPEC §10.5 PE-2）。
 * <p>
 * 見回りの間隔（tick）、境界の往復を抑えるか、説明を持つ。条件の葉は宣言を参照して {@link Sensor} を作る。
 * アドオンは自分の DeferredRegister（{@code ModRegistries.SENSOR_KEY}）から種類を足せる。
 */
public final class SensorSpec {

    private final int interval;
    private final boolean hysteresis;
    private final LuaDoc doc;

    private SensorSpec(int interval, boolean hysteresis, LuaDoc doc) {
        if (interval < 1) throw new IllegalArgumentException("見回りの間隔は 1 tick 以上: " + interval);
        this.interval = interval;
        this.hysteresis = hysteresis;
        this.doc = Objects.requireNonNull(doc);
    }

    public static SensorSpec of(int interval, boolean hysteresis, String ja, String en) {
        return new SensorSpec(interval, hysteresis, LuaDoc.of(ja, en));
    }

    /** 見回りの間隔（tick）。評価のときは間隔によらず今の値を読む。 */
    public int interval() {
        return interval;
    }

    /** 境界の往復を抑える（{@link Sensor.Hysteresis}）。 */
    public boolean hysteresis() {
        return hysteresis;
    }

    public LuaDoc doc() {
        return doc;
    }

    /** 宣言への参照（登録前でも ID を持つ）。 */
    public record Ref(DeferredHolder<SensorSpec, SensorSpec> holder) {
        public SensorSpec get() {
            return holder.get();
        }

        public String id() {
            return holder.getId().toString();
        }
    }

    public static Ref register(DeferredRegister<SensorSpec> register, String path, SensorSpec spec) {
        return new Ref(register.register(path, () -> spec));
    }

    public static ResourceLocation idOf(SensorSpec spec) {
        return com.nishiyu.lunex.common.registry.ModRegistries.SENSOR_REGISTRY.getKey(spec);
    }
}
