package com.nishiyu.lunex.bio;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 外観の宣言（{@code lunex:bio_appearance}。旧 {@code AppearancePresetsTest} と同じ判定を台帳から行う。PX-3）。 */
class AppearanceSpecTest {

    /** Lunex 本体の外観だけ（同じクラスパスの拡張 MOD lunex_gametest の宣言を除く）。 */
    private static List<String> lunexOnly(List<String> keys) {
        return keys.stream().filter(k -> !k.contains(":")).toList();
    }

    @Test
    void mechanicalMobsCanPickTheTurtlePreset() {
        assertEquals(List.of("default", "turtle"), lunexOnly(AppearanceSpec.available(false, true)));
        assertTrue(AppearanceSpec.isAllowed("turtle", false, true));
        assertTrue(AppearanceSpec.isAllowed(" Turtle ", false, true), "正規化して判定");
        assertFalse(AppearanceSpec.isAllowed("zombie", false, true));
        assertFalse(AppearanceSpec.isAllowed("gecko:robot", false, true));
    }

    @Test
    void shapeshiftersCanPickEverything() {
        assertTrue(AppearanceSpec.available(true, false).containsAll(List.of("default", "zombie", "skeleton", "turtle")));
        assertTrue(AppearanceSpec.isAllowed("skeleton", true, false));
        assertTrue(AppearanceSpec.isAllowed("gecko:robot", true, true));
        assertFalse(AppearanceSpec.isAllowed("gecko:", true, true), "変種名の無い族は不可");
        assertFalse(AppearanceSpec.isAllowed("creeper", true, false));
    }

    @Test
    void ordinaryMobsOnlyKeepDefault() {
        assertEquals(List.of("default"), lunexOnly(AppearanceSpec.available(false, false)));
        assertTrue(AppearanceSpec.isAllowed("", false, false));
        assertFalse(AppearanceSpec.isAllowed("turtle", false, false));
        assertFalse(AppearanceSpec.hasModelTab(false, false));
        assertTrue(AppearanceSpec.hasModelTab(false, true));
        assertTrue(AppearanceSpec.hasModelTab(true, false));
    }

    @Test
    void normalizeAndResolve() {
        assertEquals("default", AppearanceSpec.normalize(null));
        assertEquals("default", AppearanceSpec.normalize("   "));
        assertEquals("turtle", AppearanceSpec.normalize("TURTLE"));
        assertEquals(ModAppearances.GECKO.getId(), AppearanceSpec.resolve("gecko:fox").id());
        assertEquals(ModAppearances.DEFAULT.getId(), AppearanceSpec.resolve(null).id());
        assertNull(AppearanceSpec.resolve("nope"));
    }

    @Test
    void keysAreThePathForLunexAndTheFullIdForAddons() {
        assertEquals("turtle", AppearanceSpec.keyOf(ModAppearances.TURTLE.getId()));
        assertEquals("addon:robot", AppearanceSpec.keyOf(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("addon", "robot")));
    }
}
