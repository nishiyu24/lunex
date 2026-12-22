package com.nishiyu.lunex.bio.entity.bt;

import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.script.lang.decl.Doc;
import com.nishiyu.lunex.script.lang.decl.Param;
import com.nishiyu.lunex.script.lang.decl.ParamList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * ビヘイビアツリーのノードの宣言（レジストリ {@code lunex:bt_node}。COMPILATION_SPEC §10.5 PT・決定 LJ / LM）。
 * <p>
 * 組み立てノード（{@code Bt.Sequence} など）・修飾ノード（{@code bt.invert} など）・葉（条件 {@code bt.cond.*}・行動 {@code bt.action.*}）を
 * 同じ台帳に宣言する。引数は {@link ParamList}（型は Lunex Script の {@code int}・{@code double}・{@code string}・{@code bool}）、
 * 記憶のキーを指す引数は {@link KeyUse}（読む／書く・型）で宣言し、構築時（Java から木を載せるとき・起動時）に {@link BehaviorTree#validate} が検証する（決定 LH）。
 * Lunex Script の呼び方（{@code mob.MoveTo(target)} など）は
 * {@code ScriptLedger} がこの宣言から導く（PL-3。アドオンの葉も同じ規則で型検査できる）。
 * {@link #create} が実行時のノード（{@link BtNode}）をモブの木 1 つにつき 1 つ作る。
 * <p>
 * 旧 {@code lunex:goal_component}（Goal 部品）と {@code lunex:goal_preset}（Goal プリセット）を置き換える。
 */
public final class BtNodeSpec {

    /** ノードの種別。{@link #namePrefix()} は完全な名前の接頭辞（{@code bt.cond}）。 */
    public enum Kind {
        COMPOSITE("bt", "組み立て"),
        DECORATOR("bt", "修飾"),
        CONDITION("bt.cond", "条件"),
        ACTION("bt.action", "行動");

        private final String namePrefix;
        private final String label;

        Kind(String namePrefix, String label) {
            this.namePrefix = namePrefix;
            this.label = label;
        }

        public String namePrefix() {
            return namePrefix;
        }

        public String label() {
            return label;
        }

        public boolean isLeaf() {
            return this == CONDITION || this == ACTION;
        }

        String pathPrefix() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** 黒板のキーを値に持つ引数（{@code write} なら書く、そうでなければ読む）。 */
    public record KeyUse(String param, Blackboard.Type type, boolean write) {
    }

    /** 実行時のノードを作る。 */
    @FunctionalInterface
    public interface Factory {
        BtNode create(Params params, List<BtNode> children);
    }

    /** 別の木へ展開するノード（{@code Bt.Behavior(id)}）。展開先が無ければ null。 */
    @FunctionalInterface
    public interface Expander {
        @Nullable
        TreeSpec expand(Params params);
    }

    /** 子の数の上限なし。 */
    public static final int UNBOUNDED = Integer.MAX_VALUE;

    private final Kind kind;
    private final String name;
    private final ParamList params;
    private final List<KeyUse> keys;
    private final Doc doc;
    @Nullable
    private final Doc block;
    private final int minChildren;
    private final int maxChildren;
    @Nullable
    private final Factory factory;
    @Nullable
    private final Expander expander;

    private BtNodeSpec(Builder b) {
        this.kind = b.kind;
        this.name = b.name;
        this.params = new ParamList(b.params);
        this.keys = List.copyOf(b.keys);
        this.doc = Objects.requireNonNull(b.doc, name + ": describe がない");
        this.block = b.block;
        this.minChildren = b.minChildren;
        this.maxChildren = b.maxChildren;
        this.factory = b.factory;
        this.expander = b.expander;
        if ((factory == null) == (expander == null)) throw new IllegalStateException(name + ": create と expand のどちらか 1 つを指定する");
        if (kind.isLeaf() && maxChildren != 0) throw new IllegalStateException(name + ": 葉は子を持たない");
    }

    public Kind kind() {
        return kind;
    }

    /** ノードの名前（{@code move_to}）。接頭辞（{@link Kind#namePrefix()}）ごとに一意。 */
    public String name() {
        return name;
    }

    /** 完全な名前（{@code bt.action.move_to}）。誤りの文・文書に出し、Lunex Script の名前を導く元にする。 */
    public String qualifiedName() {
        return kind.namePrefix() + "." + name;
    }

    public ParamList params() {
        return params;
    }

    public List<KeyUse> keys() {
        return keys;
    }

    public Doc doc() {
        return doc;
    }

    /** Lunex Script の呼び方をブロックで見せるときのラベル（{@link Builder#block}。なければ null）。 */
    @Nullable
    public Doc block() {
        return block;
    }

    public int minChildren() {
        return minChildren;
    }

    public int maxChildren() {
        return maxChildren;
    }

    public boolean isExpander() {
        return expander != null;
    }

    /** 引数の値を検証する（空なら妥当）。値は String / Double / Boolean。 */
    public List<String> validate(Map<String, ?> values) {
        return params.check(qualifiedName(), values);
    }

    /** 子の数を検証する（空なら妥当）。 */
    public List<String> validateChildren(int count) {
        if (count < minChildren) return List.of(qualifiedName() + ": 子が " + count + " 個（" + minChildren + " 個以上必要）");
        if (count > maxChildren) return List.of(qualifiedName() + ": 子が " + count + " 個（" + maxChildren + " 個まで）");
        return List.of();
    }

    public Params paramsOf(Map<String, ?> values) {
        return new Params(qualifiedName(), params, values);
    }

    /** 実行時のノードを作る。値は {@link #validate} 済みであること。 */
    public BtNode create(Map<String, ?> values, List<BtNode> children) {
        return Objects.requireNonNull(factory, name + " は展開ノード").create(paramsOf(values), children);
    }

    @Nullable
    public TreeSpec expand(Map<String, ?> values) {
        return Objects.requireNonNull(expander, name + " は展開ノードではない").expand(paramsOf(values));
    }

    // ==========================================
    // 参照（ビヘイビアの宣言・テスト用）
    // ==========================================

    /** ノードの宣言定数。木は名前の文字列ではなくこれを参照して組み立てる（{@code MOVE_TO.with("key", "enemy")}）。 */
    public static final class Ref {
        private final Kind kind;
        private final String name;
        private final DeferredHolder<BtNodeSpec, BtNodeSpec> holder;

        Ref(Kind kind, String name, DeferredHolder<BtNodeSpec, BtNodeSpec> holder) {
            this.kind = kind;
            this.name = name;
            this.holder = holder;
        }

        public Kind kind() {
            return kind;
        }

        public String name() {
            return name;
        }

        public ResourceLocation id() {
            return holder.getId();
        }

        public BtNodeSpec get() {
            return holder.get();
        }

        /** 引数付きのノード（子なし）。{@code kv} は 名前, 値, 名前, 値 … */
        public TreeSpec with(Object... kv) {
            return new TreeSpec(id(), TreeSpec.kv(kv), List.of(), "");
        }

        /** 子を持つノード（引数なし）。 */
        public TreeSpec of(TreeSpec... children) {
            return new TreeSpec(id(), Map.of(), Arrays.asList(children), "");
        }
    }

    /** ノードを宣言して登録する。レジストリ ID は {@code <種別>/<名前>}（{@code action/move_to}）。 */
    public static Ref register(DeferredRegister<BtNodeSpec> register, Builder builder) {
        DeferredHolder<BtNodeSpec, BtNodeSpec> holder = register.register(builder.kind.pathPrefix() + "/" + builder.name, builder::build);
        return new Ref(builder.kind, builder.name, holder);
    }

    // ==========================================
    // レジストリへの問い合わせ
    // ==========================================

    private static volatile Map<String, BtNodeSpec> byQualifiedName;

    private static Map<String, BtNodeSpec> index() {
        Map<String, BtNodeSpec> m = byQualifiedName;
        if (m != null) return m;
        Map<String, BtNodeSpec> built = new TreeMap<>();
        for (BtNodeSpec spec : ModRegistries.BT_NODE_REGISTRY) built.putIfAbsent(spec.qualifiedName(), spec);
        if (!built.isEmpty()) byQualifiedName = built;
        return built;
    }

    /** 完全な名前（{@code bt.action.move_to}）から引く。未登録なら null。 */
    @Nullable
    public static BtNodeSpec byQualifiedName(String qualifiedName) {
        return index().get(qualifiedName);
    }

    /** 種別と名前から引く。組み立てと修飾は接頭辞が同じ（{@code bt.}）。 */
    @Nullable
    public static BtNodeSpec byName(Kind kind, String name) {
        return byQualifiedName(kind.namePrefix() + "." + name);
    }

    @Nullable
    public static BtNodeSpec get(@Nullable ResourceLocation id) {
        return id == null ? null : ModRegistries.BT_NODE_REGISTRY.get(id);
    }

    @Nullable
    public static ResourceLocation idOf(BtNodeSpec spec) {
        return ModRegistries.BT_NODE_REGISTRY.getKey(spec);
    }

    /** 全ノード（完全な名前の順）。 */
    public static Collection<BtNodeSpec> all() {
        return Collections.unmodifiableCollection(index().values());
    }

    // ==========================================
    // 宣言
    // ==========================================

    public static Builder composite(String name) {
        return new Builder(Kind.COMPOSITE, name).children(1, UNBOUNDED);
    }

    public static Builder decorator(String name) {
        return new Builder(Kind.DECORATOR, name).children(1, 1);
    }

    public static Builder condition(String name) {
        return new Builder(Kind.CONDITION, name).children(0, 0);
    }

    public static Builder action(String name) {
        return new Builder(Kind.ACTION, name).children(0, 0);
    }

    public static final class Builder {
        private final Kind kind;
        private final String name;
        private final List<Param> params = new ArrayList<>();
        private final List<KeyUse> keys = new ArrayList<>();
        private Doc doc;
        private Doc block;
        private int minChildren;
        private int maxChildren;
        private Factory factory;
        private Expander expander;

        private Builder(Kind kind, String name) {
            this.kind = kind;
            this.name = Objects.requireNonNull(name);
            if (!name.matches("[a-z][a-z0-9_]*")) throw new IllegalArgumentException("ノード名は snake_case: " + name);
        }

        /** 必須引数。型は {@code Param.STRING}・{@code INT}・{@code DOUBLE}・{@code BOOL}（Lunex Script の型の名前）。 */
        public Builder param(String name, String type) {
            params.add(primitive(Param.required(name, type)));
            return this;
        }

        /** 省略可能な引数（既定値付き。{@code int} の既定値は整数）。 */
        public Builder param(String name, String type, Object defaultValue) {
            params.add(primitive(Param.optional(name, type, defaultValue)));
            return this;
        }

        /** ノードの引数は Java の木から数・文字列・真偽値で届くので、基本の型だけを使う。 */
        private Param primitive(Param p) {
            if (!p.isPrimitive()) throw new IllegalArgumentException(this.name + ": 引数 " + p.name() + " の型は " + Param.PRIMITIVES + " のどれか: " + p.type());
            return p;
        }

        /** 黒板から読むキーの引数（必須の文字列引数として宣言する）。 */
        public Builder reads(String param, Blackboard.Type type) {
            params.add(Param.required(param, Param.STRING));
            keys.add(new KeyUse(param, type, false));
            return this;
        }

        /** 黒板から読むキーの引数（省略可能。空なら読まない）。 */
        public Builder readsOptional(String param, Blackboard.Type type) {
            params.add(Param.optional(param, Param.STRING, ""));
            keys.add(new KeyUse(param, type, false));
            return this;
        }

        /** 黒板へ書くキーの引数（必須）。 */
        public Builder writes(String param, Blackboard.Type type) {
            params.add(Param.required(param, Param.STRING));
            keys.add(new KeyUse(param, type, true));
            return this;
        }

        /** 黒板へ書くキーの引数（省略可能。空なら書かない）。 */
        public Builder writesOptional(String param, Blackboard.Type type) {
            params.add(Param.optional(param, Param.STRING, ""));
            keys.add(new KeyUse(param, type, true));
            return this;
        }

        public Builder children(int min, int max) {
            this.minChildren = min;
            this.maxChildren = max;
            return this;
        }

        public Builder describe(String ja, String en) {
            this.doc = Doc.of(ja, en);
            return this;
        }

        /**
         * 導いた呼び方（{@code mob.MoveTo(target, speed: 1.2)}）をブロックで見せるときのラベル（PK-0。書式は
         * {@link com.nishiyu.lunex.script.lang.decl.BlockLabel}）。差し込む名前は Lunex Script の引数の名前で書く
         * （camelCase、記憶のキーは {@code target}、子は {@code child} か {@code children}）。
         */
        public Builder block(String ja, String en) {
            this.block = Doc.of(ja, en);
            return this;
        }

        public Builder create(Factory factory) {
            this.factory = factory;
            return this;
        }

        public Builder expand(Expander expander) {
            this.expander = expander;
            return this;
        }

        public BtNodeSpec build() {
            return new BtNodeSpec(this);
        }
    }

    // ==========================================
    // 検証済みの引数
    // ==========================================

    /**
     * ノードを作るときの引数（既定値を補った値）。ID の解決（ブロック・アイテム・エンティティ種別）はノードを作るときに 1 度だけ行い、
     * 結果をノードに持たせる（毎 tick 解析しない）。
     */
    public static final class Params {
        private final String owner;
        private final ParamList schema;
        private final Map<String, ?> values;

        /** @param owner 誤りの文に出す名前（{@code bt.action.move_to}） */
        public Params(String owner, ParamList schema, Map<String, ?> values) {
            this.owner = owner;
            this.schema = schema;
            this.values = values;
        }

        public String owner() {
            return owner;
        }

        private Object raw(String name) {
            Object v = values.get(name);
            if (v != null) return v;
            Param p = schema.get(name).orElseThrow(() -> new IllegalStateException(owner + ": 宣言されていない引数 " + name));
            if (p.defaultValue() == null) throw new IllegalArgumentException(owner + ": 必須引数 " + name + " がない");
            return p.defaultValue();
        }

        public String str(String name) {
            Object v = raw(name);
            if (v instanceof Double d && d == Math.rint(d) && !Double.isInfinite(d)) return String.valueOf(d.longValue());
            return String.valueOf(v);
        }

        /** 黒板のキー（空なら null = 書かない）。 */
        @Nullable
        public String key(String name) {
            String s = str(name);
            return s.isEmpty() ? null : s;
        }

        public double num(String name) {
            Object v = raw(name);
            if (v instanceof Number n) return n.doubleValue();
            try {
                return Double.parseDouble(String.valueOf(v).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(owner + ": 引数 " + name + " が数値ではない: " + v);
            }
        }

        public int integer(String name) {
            return (int) num(name);
        }

        public boolean bool(String name) {
            Object v = raw(name);
            return v instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(v));
        }

        /** 不正な ID は null。 */
        @Nullable
        public ResourceLocation id(String name) {
            return ResourceLocation.tryParse(str(name));
        }

        /** 登録されていない ID は空気ではなく null（空気と誤一致させない）。 */
        @Nullable
        public Block block(String name) {
            ResourceLocation rl = id(name);
            return rl != null && BuiltInRegistries.BLOCK.containsKey(rl) ? BuiltInRegistries.BLOCK.get(rl) : null;
        }

        @Nullable
        public Item item(String name) {
            ResourceLocation rl = id(name);
            return rl != null && BuiltInRegistries.ITEM.containsKey(rl) ? BuiltInRegistries.ITEM.get(rl) : null;
        }

        @Nullable
        public EntityType<?> entityType(String name) {
            ResourceLocation rl = id(name);
            return rl != null && BuiltInRegistries.ENTITY_TYPE.containsKey(rl) ? BuiltInRegistries.ENTITY_TYPE.get(rl) : null;
        }
    }
}
