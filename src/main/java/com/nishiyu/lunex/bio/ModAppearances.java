package com.nishiyu.lunex.bio;

import com.nishiyu.lunex.bio.AppearanceSpec.Access;
import net.neoforged.neoforge.registries.DeferredHolder;

import java.util.function.Supplier;

import static com.nishiyu.lunex.common.registry.ModRegistries.BIO_APPEARANCES;

/**
 * Lunex 本体の外観宣言（レジストリ {@code lunex:bio_appearance}。COMPILATION_SPEC §10.5 PX-3）。
 * 描画の割り当ては {@code bio/client/AppearanceRenderers}。モデルタブの並びはこの宣言順。
 */
public final class ModAppearances {

    private ModAppearances() {
    }

    /** {@code ModRegistries#register} から呼ばれ、このクラスの宣言を DeferredRegister へ載せる。 */
    public static void bootstrap() {
    }

    private static DeferredHolder<AppearanceSpec, AppearanceSpec> appearance(String path, Supplier<AppearanceSpec> spec) {
        return BIO_APPEARANCES.register(path, spec);
    }

    /** 既定の人型（プレイヤースキン）。 */
    public static final DeferredHolder<AppearanceSpec, AppearanceSpec> DEFAULT = appearance(AppearanceSpec.DEFAULT_KEY, () -> AppearanceSpec.of(Access.ANYONE));
    public static final DeferredHolder<AppearanceSpec, AppearanceSpec> ZOMBIE = appearance("zombie", () -> AppearanceSpec.of(Access.SHAPESHIFTER));
    public static final DeferredHolder<AppearanceSpec, AppearanceSpec> SKELETON = appearance("skeleton", () -> AppearanceSpec.of(Access.SHAPESHIFTER));
    /** 旧タートルボットの外観を移植した機械系の外観。 */
    public static final DeferredHolder<AppearanceSpec, AppearanceSpec> TURTLE = appearance("turtle", () -> AppearanceSpec.of(Access.MECHANICAL));
    /** GeckoLib のモデル（{@code gecko:<モデル名>}。GeckoLib 導入時のみ描画される）。 */
    public static final DeferredHolder<AppearanceSpec, AppearanceSpec> GECKO = appearance("gecko", () -> AppearanceSpec.family(Access.SHAPESHIFTER));
}
