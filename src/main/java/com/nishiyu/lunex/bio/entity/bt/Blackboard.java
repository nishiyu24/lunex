package com.nishiyu.lunex.bio.entity.bt;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * ビヘイビアツリーの黒板（モブ 1 体につき 1 つ。COMPILATION_SPEC §10.5 PT・決定 LM）。
 * <p>
 * 行動の間で値を受け渡す、名前付き・型付きの値（エンティティ・ブロック位置・数値・文字列・真偽値・アイテム）。
 * 旧方式の「モブに 1 つのターゲット欄を全 Goal で共有する」作りを置き換える。葉は読む／書くキーを宣言し
 * （{@link BtNodeSpec.Builder#reads} / {@link BtNodeSpec.Builder#writes}）、構築時に「読むキーをどこかで書いているか」を検証する。
 * <p>
 * メインスレッド専用。Lua スレッドからの読み書きは {@code mob.getBlackboard} / {@code mob.setBlackboard} が複製して受け渡す（決定 LG）。
 * 保存はしない（ビヘイビア・スクリプトから毎回組み直す）。
 */
public final class Blackboard {

    /** 値の型。 */
    public enum Type {
        ENTITY, BLOCK, NUMBER, STRING, BOOL, ITEM,
        /** 読み取り専用: エンティティかブロック位置（移動先・視線の先など）。 */
        TARGET,
        /** 読み取り専用: 何でもよい。 */
        ANY;

        /** {@code written} の型で書かれた値を、この型として読めるか。 */
        public boolean accepts(Type written) {
            if (this == ANY || written == ANY || this == written) return true;
            return this == TARGET && (written == ENTITY || written == BLOCK);
        }

        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** 値の実際の型（{@code null} は不明）。 */
        @Nullable
        public static Type of(@Nullable Object value) {
            if (value instanceof Entity) return ENTITY;
            if (value instanceof BlockPos) return BLOCK;
            if (value instanceof Number) return NUMBER;
            if (value instanceof String) return STRING;
            if (value instanceof Boolean) return BOOL;
            if (value instanceof Item) return ITEM;
            return null;
        }
    }

    private final Map<String, Object> values = new HashMap<>();

    /** 値を置く（{@code null} で消す）。数値は Double にそろえる。 */
    public void set(String key, @Nullable Object value) {
        if (value == null) {
            values.remove(key);
            return;
        }
        if (value instanceof Number n && !(value instanceof Double)) value = n.doubleValue();
        if (Type.of(value) == null) throw new IllegalArgumentException("黒板に置けない値: " + key + " = " + value);
        values.put(key, value);
    }

    public void remove(String key) {
        values.remove(key);
    }

    public void clear() {
        values.clear();
    }

    /** 生の値。消えた・死んだエンティティは無いものとして扱う（取り除く）。 */
    @Nullable
    public Object get(String key) {
        Object v = values.get(key);
        if (v instanceof Entity e && (e.isRemoved() || !e.isAlive())) {
            values.remove(key);
            return null;
        }
        return v;
    }

    public boolean has(String key) {
        return get(key) != null;
    }

    @Nullable
    public Entity entity(String key) {
        return get(key) instanceof Entity e ? e : null;
    }

    @Nullable
    public BlockPos block(String key) {
        return get(key) instanceof BlockPos p ? p : null;
    }

    /** エンティティかブロック位置の、目標とする座標（足元の中心）。どちらでもなければ null。 */
    @Nullable
    public net.minecraft.world.phys.Vec3 position(String key) {
        Object v = get(key);
        if (v instanceof Entity e) return e.position();
        if (v instanceof BlockPos p) return net.minecraft.world.phys.Vec3.atCenterOf(p);
        return null;
    }

    public double number(String key, double fallback) {
        return get(key) instanceof Number n ? n.doubleValue() : fallback;
    }

    /** キーの一覧（名前順）。 */
    public Set<String> keys() {
        return Collections.unmodifiableSet(new TreeSet<>(values.keySet()));
    }
}
