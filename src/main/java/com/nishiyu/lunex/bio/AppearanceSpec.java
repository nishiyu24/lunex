package com.nishiyu.lunex.bio;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * BioMob の外観の宣言（レジストリ {@code lunex:bio_appearance}。COMPILATION_SPEC §10.5 PX-3）。
 * <p>
 * 誰が選べるか（{@link Access}）をサーバー側の許可判定とモデルタブの選択肢の両方に使う。描画はクライアント側の
 * {@code bio/client/AppearanceRenderers} に ID で登録する（未登録の外観は既定の人型で描く）。
 * <p>
 * モブの NBT・同期データには外観の <b>キー</b>を保存する。キーは lunex 名前空間ならパス（{@code turtle}）、
 * 他 MOD なら ID 全体（{@code modid:robot}）。{@link #hasVariants()} の外観は {@code キー:変種}（{@code gecko:fox}）で保存する。
 */
public final class AppearanceSpec {

    /** 外観を選べるモブ。 */
    public enum Access {
        /** どのモブも選べる（既定の外観）。 */
        ANYONE,
        /** 変身（shapeshifter）特性を持つモブ。 */
        SHAPESHIFTER,
        /** 変身特性を持つか、mechanical（機械系の外観）。 */
        MECHANICAL
    }

    private final Access access;
    private final boolean hasVariants;

    private AppearanceSpec(Access access, boolean hasVariants) {
        this.access = access;
        this.hasVariants = hasVariants;
    }

    public static AppearanceSpec of(Access access) {
        return new AppearanceSpec(access, false);
    }

    /** 変種（{@code キー:変種名}）を持つ外観の族（GeckoLib のモデル群など）。変種の一覧はクライアント側が資源から作る。 */
    public static AppearanceSpec family(Access access) {
        return new AppearanceSpec(access, true);
    }

    public Access access() {
        return access;
    }

    public boolean hasVariants() {
        return hasVariants;
    }

    public boolean allowedFor(boolean shapeshifter, boolean mechanical) {
        return switch (access) {
            case ANYONE -> true;
            case SHAPESHIFTER -> shapeshifter;
            case MECHANICAL -> shapeshifter || mechanical;
        };
    }

    // ==========================================
    // キーと解決
    // ==========================================

    /** 外観のキー（保存・同期に使う文字列）。 */
    public static String keyOf(ResourceLocation id) {
        return id.getNamespace().equals(Lunex.MODID) ? id.getPath() : id.toString();
    }

    public record Entry(ResourceLocation id, String key, AppearanceSpec spec) {
    }

    public static List<Entry> all() {
        List<Entry> out = new ArrayList<>();
        Registry<AppearanceSpec> reg = ModRegistries.BIO_APPEARANCE_REGISTRY;
        for (AppearanceSpec spec : reg) {
            ResourceLocation id = reg.getKey(spec);
            out.add(new Entry(id, keyOf(id), spec));
        }
        return out;
    }

    /** 保存された外観の文字列を正規化する（空・null は既定の外観）。 */
    public static String normalize(@Nullable String appearance) {
        if (appearance == null) return DEFAULT_KEY;
        String s = appearance.trim().toLowerCase(Locale.ROOT);
        return s.isEmpty() ? DEFAULT_KEY : s;
    }

    /** 外観の文字列（キー、または {@code キー:変種}）を宣言へ解決する。未登録なら null。 */
    @Nullable
    public static Entry resolve(@Nullable String appearance) {
        String s = normalize(appearance);
        for (Entry e : all()) {
            if (e.key().equals(s)) return e;
            if (e.spec().hasVariants() && s.startsWith(e.key() + ":") && s.length() > e.key().length() + 1) return e;
        }
        return null;
    }

    /** モデルタブに出す選択肢（変種の族は含めない。変種はクライアントが資源から加える）。 */
    public static List<String> available(boolean shapeshifter, boolean mechanical) {
        List<String> out = new ArrayList<>();
        for (Entry e : all()) if (!e.spec().hasVariants() && e.spec().allowedFor(shapeshifter, mechanical)) out.add(e.key());
        return out;
    }

    /** サーバー側で外観変更要求を受理してよいか。 */
    public static boolean isAllowed(@Nullable String appearance, boolean shapeshifter, boolean mechanical) {
        Entry e = resolve(appearance);
        return e != null && e.spec().allowedFor(shapeshifter, mechanical);
    }

    /** モデルタブを表示するか（既定以外に選べる外観があるか）。 */
    public static boolean hasModelTab(boolean shapeshifter, boolean mechanical) {
        for (Entry e : all()) if (e.spec().access() != Access.ANYONE && e.spec().allowedFor(shapeshifter, mechanical)) return true;
        return false;
    }

    /** 既定の外観のキー。 */
    public static final String DEFAULT_KEY = "default";
}
