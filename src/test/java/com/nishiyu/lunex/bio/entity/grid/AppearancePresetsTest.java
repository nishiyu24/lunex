package com.nishiyu.lunex.bio.entity.grid;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AppearancePresetsTest {

    @Test
    void mechanicalMobsCanPickTheTurtlePreset() {
        assertEquals(List.of("default", "turtle"), AppearancePresets.available(false, true));
        assertTrue(AppearancePresets.isAllowed("turtle", false, true));
        assertTrue(AppearancePresets.isAllowed(" Turtle ", false, true), "正規化して判定");
        assertFalse(AppearancePresets.isAllowed("zombie", false, true));
        assertFalse(AppearancePresets.isAllowed("gecko:robot", false, true));
    }

    @Test
    void shapeshiftersCanPickEverything() {
        assertTrue(AppearancePresets.available(true, false).containsAll(List.of("default", "zombie", "skeleton", "turtle")));
        assertTrue(AppearancePresets.isAllowed("skeleton", true, false));
        assertTrue(AppearancePresets.isAllowed("gecko:robot", true, true));
        assertFalse(AppearancePresets.isAllowed("creeper", true, false));
    }

    @Test
    void ordinaryMobsOnlyKeepDefault() {
        assertEquals(List.of("default"), AppearancePresets.available(false, false));
        assertTrue(AppearancePresets.isAllowed("", false, false));
        assertFalse(AppearancePresets.isAllowed("turtle", false, false));
        assertFalse(AppearancePresets.hasModelTab(false, false));
        assertTrue(AppearancePresets.hasModelTab(false, true));
        assertTrue(AppearancePresets.hasModelTab(true, false));
    }

    @Test
    void normalize() {
        assertEquals("default", AppearancePresets.normalize(null));
        assertEquals("default", AppearancePresets.normalize("   "));
        assertEquals("turtle", AppearancePresets.normalize("TURTLE"));
    }
}
