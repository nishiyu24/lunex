package com.nishiyu.lunex.bio.entity.grid;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * BioMob の外観プリセット一覧と選択可否の判定。
 * <ul>
 *   <li>{@code shapeshifter} 特性: すべてのプリセット（＋GeckoLib モデル）を選択可</li>
 *   <li>{@code mechanical}（Lua Control）: {@code default} と機械系プリセット（{@code turtle}）のみ選択可</li>
 * </ul>
 */
public final class AppearancePresets {

    public static final String DEFAULT = "default";
    /** 旧タートルボットの外観を移植した機械系プリセット。 */
    public static final String TURTLE = "turtle";

    public static final List<String> SHAPESHIFTER_PRESETS = List.of(DEFAULT, "zombie", "skeleton", TURTLE);
    public static final List<String> MECHANICAL_PRESETS = List.of(DEFAULT, TURTLE);

    private AppearancePresets() {
    }

    public static String normalize(String appearance) {
        if (appearance == null) return DEFAULT;
        String s = appearance.trim().toLowerCase(Locale.ROOT);
        return s.isEmpty() ? DEFAULT : s;
    }

    /** モデルタブに出す選択肢（GeckoLib 由来の {@code gecko:*} は呼び出し側で追加する）。 */
    public static List<String> available(boolean shapeshifter, boolean mechanical) {
        if (shapeshifter) return new ArrayList<>(SHAPESHIFTER_PRESETS);
        if (mechanical) return new ArrayList<>(MECHANICAL_PRESETS);
        return new ArrayList<>(List.of(DEFAULT));
    }

    /** サーバー側で外観変更要求を受理してよいか。 */
    public static boolean isAllowed(String appearance, boolean shapeshifter, boolean mechanical) {
        String app = normalize(appearance);
        if (shapeshifter) return SHAPESHIFTER_PRESETS.contains(app) || app.startsWith("gecko:");
        if (mechanical) return MECHANICAL_PRESETS.contains(app);
        return DEFAULT.equals(app);
    }

    /** モデルタブを表示するか。 */
    public static boolean hasModelTab(boolean shapeshifter, boolean mechanical) {
        return shapeshifter || mechanical;
    }
}
