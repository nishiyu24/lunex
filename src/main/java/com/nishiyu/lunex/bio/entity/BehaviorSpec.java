package com.nishiyu.lunex.bio.entity;

import com.nishiyu.lunex.bio.entity.bt.BtNodes;
import com.nishiyu.lunex.bio.entity.bt.Stage;
import com.nishiyu.lunex.bio.entity.bt.TreeSpec;
import com.nishiyu.lunex.common.registry.ModRegistries;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ItemLike;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * ビヘイビアの宣言（レジストリ {@code lunex:bio_behavior}。COMPILATION_SPEC §10.5 PX-3・決定 LJ / LK）。
 * <p>
 * 既定で解放か・解放条件・解放に使う素材・排他（mechanical のように単独でしか選べない）・木（段ごとのビヘイビアツリー）・説明（ja/en）を持つ。
 * 旧 {@code CustomBehaviorRegistry} の手動連番 ID・{@code 1 << id} マスク（32 個上限）・AITab の {@code 19} を置き換える。
 * <p>
 * 木は {@link #tree(Stage, TreeSpec)} で段ごとに宣言する（PT。旧 {@code ai(...)} の Goal の追加を置き換える）。
 * 木は起動時の台帳検証（{@code DeclarationLedger}）で検証する。
 * 翻訳キーは {@code behavior.<名前空間>.<パス>.name / .desc}。
 */
public final class BehaviorSpec {

    /** 同時に選べるビヘイビアの数（排他ビヘイビアは単独）。 */
    public static final int MAX_SELECTED = 3;

    /** 段と、その段に載せる木。 */
    public record StageTree(Stage stage, TreeSpec tree) {
    }

    private final boolean unlockedByDefault;
    private final Predicate<Map<String, Integer>> unlockCondition;
    private final List<Supplier<? extends ItemLike>> materials;
    private final boolean exclusive;
    private final List<StageTree> trees;
    private final String nameEn, nameJa, descEn, descJa;

    private BehaviorSpec(Builder b) {
        this.unlockedByDefault = b.unlockedByDefault;
        this.unlockCondition = b.unlockCondition;
        this.materials = List.copyOf(b.materials);
        this.exclusive = b.exclusive;
        this.trees = List.copyOf(b.trees);
        this.nameEn = Objects.requireNonNull(b.nameEn, "name");
        this.nameJa = Objects.requireNonNull(b.nameJa, "name");
        this.descEn = Objects.requireNonNull(b.descEn, "describe");
        this.descJa = Objects.requireNonNull(b.descJa, "describe");
    }

    public boolean unlockedByDefault() {
        return unlockedByDefault;
    }

    /** 素材の数から解放されているか。 */
    public boolean isUnlocked(Map<String, Integer> materialCounts) {
        return unlockedByDefault || unlockCondition.test(materialCounts);
    }

    /** 解放に使う素材（BioPrinter が受け入れる素材）。 */
    public List<Item> materials() {
        List<Item> out = new ArrayList<>();
        for (Supplier<? extends ItemLike> s : materials) out.add(s.get().asItem());
        return out;
    }

    /** 単独でしか選べない（選ぶと他の選択を外し、選択中は他を選べない）。 */
    public boolean exclusive() {
        return exclusive;
    }

    /** 段ごとの木（宣言順）。 */
    public List<StageTree> trees() {
        return trees;
    }

    /**
     * ビヘイビア全体を 1 本の木にしたもの（{@code bt.behavior(id)} の展開先）。段が 1 つならその木、複数なら段の順の {@code priority}。
     * 木が無い（wait など）なら、終わらない {@code wait}。
     */
    public TreeSpec combinedTree(ResourceLocation id) {
        List<StageTree> sorted = new ArrayList<>(trees);
        sorted.sort(Comparator.comparing(StageTree::stage));
        if (sorted.isEmpty()) return com.nishiyu.lunex.bio.entity.bt.BtActions.WAIT.with("ticks", 0).named(id.getPath());
        if (sorted.size() == 1) return sorted.get(0).tree().named(id.getPath());
        List<TreeSpec> parts = new ArrayList<>();
        for (StageTree t : sorted) parts.add(t.tree().named(t.stage().name()));
        return BtNodes.priority(parts).named(id.getPath());
    }

    public String nameEn() {
        return nameEn;
    }

    public String nameJa() {
        return nameJa;
    }

    public String descEn() {
        return descEn;
    }

    public String descJa() {
        return descJa;
    }

    public static String nameKey(ResourceLocation id) {
        return "behavior." + id.getNamespace() + "." + id.getPath() + ".name";
    }

    public static String descKey(ResourceLocation id) {
        return "behavior." + id.getNamespace() + "." + id.getPath() + ".desc";
    }

    // ==========================================
    // レジストリへの問い合わせ
    // ==========================================

    /** ビヘイビア 1 件（ID と宣言）。 */
    public record Entry(ResourceLocation id, BehaviorSpec spec) {
    }

    /** 全ビヘイビア（レジストリ順）。 */
    public static List<Entry> all() {
        List<Entry> out = new ArrayList<>();
        Registry<BehaviorSpec> reg = ModRegistries.BIO_BEHAVIOR_REGISTRY;
        for (BehaviorSpec spec : reg) out.add(new Entry(reg.getKey(spec), spec));
        return out;
    }

    @Nullable
    public static BehaviorSpec get(@Nullable ResourceLocation id) {
        return id == null ? null : ModRegistries.BIO_BEHAVIOR_REGISTRY.get(id);
    }

    public static boolean isExclusive(ResourceLocation id) {
        BehaviorSpec spec = get(id);
        return spec != null && spec.exclusive();
    }

    public static Set<Item> allMaterials() {
        Set<Item> out = new HashSet<>();
        for (Entry e : all()) out.addAll(e.spec().materials());
        return out;
    }

    /** 解放されているビヘイビアの ID（レジストリ順）。 */
    public static List<ResourceLocation> unlocked(Map<String, Integer> materialCounts) {
        List<ResourceLocation> out = new ArrayList<>();
        for (Entry e : all()) if (e.spec().isUnlocked(materialCounts)) out.add(e.id());
        return out;
    }

    /**
     * 選択を切り替えた結果（BioPrinter のサーバー側・UI の両方で使う）。切り替えられないときは null。
     * 排他ビヘイビアは選ぶと他を外す。排他ビヘイビアの選択中は他を選べない。同時選択は {@link #MAX_SELECTED} まで。
     */
    @Nullable
    public static List<ResourceLocation> toggled(List<ResourceLocation> selected, ResourceLocation id, Map<String, Integer> materialCounts) {
        BehaviorSpec spec = get(id);
        if (spec == null || !spec.isUnlocked(materialCounts)) return null;
        List<ResourceLocation> next = new ArrayList<>(selected);
        if (next.contains(id)) {
            next.remove(id);
            return next;
        }
        if (spec.exclusive()) return new ArrayList<>(List.of(id));
        if (next.stream().anyMatch(BehaviorSpec::isExclusive)) return null;
        if (next.size() >= MAX_SELECTED) return null;
        next.add(id);
        return next;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private boolean unlockedByDefault;
        private Predicate<Map<String, Integer>> unlockCondition = m -> false;
        private final List<Supplier<? extends ItemLike>> materials = new ArrayList<>();
        private boolean exclusive;
        private final List<StageTree> trees = new ArrayList<>();
        private String nameEn, nameJa, descEn, descJa;

        private Builder() {
        }

        public Builder name(String en, String ja) {
            this.nameEn = en;
            this.nameJa = ja;
            return this;
        }

        public Builder describe(String en, String ja) {
            this.descEn = en;
            this.descJa = ja;
            return this;
        }

        public Builder unlockedByDefault() {
            this.unlockedByDefault = true;
            return this;
        }

        /** 素材 {@code item} が {@code count} 個以上で解放する。 */
        public Builder unlockWith(ItemLike item, int count) {
            this.materials.add(() -> item);
            this.unlockCondition = m -> BioMobGenerator.getCount(m, item.asItem()) >= count;
            return this;
        }

        /** 独自の解放条件（{@code material} は BioPrinter が受け入れる素材）。 */
        public Builder unlockWhen(Supplier<? extends ItemLike> material, Predicate<Map<String, Integer>> condition) {
            this.materials.add(material);
            this.unlockCondition = Objects.requireNonNull(condition);
            return this;
        }

        public Builder exclusive() {
            this.exclusive = true;
            return this;
        }

        /** 段 {@code stage} に木を載せる（1 つのビヘイビアが複数の段に木を持ってよい）。 */
        public Builder tree(Stage stage, TreeSpec tree) {
            if (stage == Stage.SCRIPT) throw new IllegalArgumentException("SCRIPT 段は Java から載せる木（MobBrain.setScriptTree）専用");
            if (stage == Stage.AI) throw new IllegalArgumentException("AI 段は Lunex Script の共有 AI 専用");
            this.trees.add(new StageTree(stage, Objects.requireNonNull(tree)));
            return this;
        }

        public BehaviorSpec build() {
            return new BehaviorSpec(this);
        }
    }
}
