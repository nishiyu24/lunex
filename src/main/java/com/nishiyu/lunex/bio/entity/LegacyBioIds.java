package com.nishiyu.lunex.bio.entity;

import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * PX 以前の数値 ID の読み替え表（決定 LK）。旧 BioPrinter は特性・ビヘイビアをリストの添字（int 配列）で保存していた。
 * <p>
 * 表は PX 直前（2026-12-16）の並び順を<b>固定</b>したもので、今後宣言の順序を変えても書き換えない。
 * 新しい保存形式は ID 文字列（{@code lunex:vitality}）。
 */
public final class LegacyBioIds {

    private LegacyBioIds() {
    }

    /** 旧 {@code TraitRegistry.TRAITS} の添字 → 特性のパス（lunex 名前空間）。 */
    public static final List<String> TRAITS = List.of(
            "bio_core", "vitality", "hyper_metabolism", "thick_fat", "immortal_cells", "fragile", "tough_skin",
            "hardened_scales", "shock_absorption", "titanium_carapace", "weak_skin", "agile", "flexible_joints",
            "light_weight", "aerodynamic", "lethargic", "photosensitive", "sturdy", "heavy", "sharp_claws",
            "serrated_teeth", "muscle_fiber", "bone_crusher", "dull_claws", "lethal_claws", "glass_cannon",
            "regeneration", "brittle_bones", "steel_bones", "core_fragment", "energy_condensation", "mana_infused",
            "reactor_core", "unstable_energy", "overcharged", "fire_core", "ice_core", "electric_core", "venom_core",
            "void_core", "sensor_core", "energy_leak", "wind_core", "earth_core", "light_core", "dark_core",
            "amphibious", "muscle_mass", "gigantism", "sluggish", "dwarfism", "feeble", "hollow_bones", "wings",
            "wall_climbing", "extra_eyes", "camouflage", "blindness", "echolocation", "long_legs", "short_legs",
            "thorns_skin", "buoyant", "soft_body", "bouncy", "glowing", "volatile", "explosive_death",
            "photosynthesis", "magnetic", "dry_skin", "absorbent", "sticky", "ender_blood", "teleportation",
            "fragrance", "docile", "milkable", "shearable", "mount", "pack_mule", "expanded_storage", "excavator",
            "massive_storage", "heavy_load", "upright_posture", "weak_arms", "equipable", "merchant", "noisy",
            "luminous_lure", "shapeshifter");

    /** 旧 {@code CustomBehaviorRegistry.BehaviorDef#id} → ビヘイビアのパス（lunex 名前空間）。 */
    public static final List<String> BEHAVIORS = List.of(
            "follower", "wait", "wander", "autonomous", "hostile", "fighter", "timid", "loyal", "berserker", "archer",
            "swordsman", "hit_and_run", "kamikaze", "torch_placing", "farming", "collector", "lumberjack", "breeder",
            "fisher", "mechanical");

    @Nullable
    public static ResourceLocation trait(int legacyIndex) {
        return legacyIndex >= 0 && legacyIndex < TRAITS.size() ? ModRegistries.id(TRAITS.get(legacyIndex)) : null;
    }

    @Nullable
    public static ResourceLocation behavior(int legacyId) {
        return legacyId >= 0 && legacyId < BEHAVIORS.size() ? ModRegistries.id(BEHAVIORS.get(legacyId)) : null;
    }

    /** 旧 int 配列を ID の並びへ読み替える（範囲外の値は捨てる）。 */
    public static List<ResourceLocation> traits(int[] legacy) {
        List<ResourceLocation> out = new ArrayList<>();
        for (int v : legacy) {
            ResourceLocation id = trait(v);
            if (id != null && !out.contains(id)) out.add(id);
        }
        return out;
    }

    public static List<ResourceLocation> behaviors(int[] legacy) {
        List<ResourceLocation> out = new ArrayList<>();
        for (int v : legacy) {
            ResourceLocation id = behavior(v);
            if (id != null && !out.contains(id)) out.add(id);
        }
        return out;
    }
}
