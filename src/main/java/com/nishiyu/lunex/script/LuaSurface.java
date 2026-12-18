package com.nishiyu.lunex.script;

import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.lua.EditorCatalog;
import com.nishiyu.lunex.lua.EditorCatalog.SuggestionDef;
import com.nishiyu.lunex.lua.LuaEventSpec;
import com.nishiyu.lunex.lua.LuaModuleSpec;
import com.nishiyu.lunex.lua.LuaModuleSpec.ApiBinding;
import com.nishiyu.lunex.lua.LuaModuleSpec.Binding;
import com.nishiyu.lunex.lua.LuaModuleSpec.ConstantsBinding;
import com.nishiyu.lunex.lua.LuaModuleSpec.CustomBinding;
import com.nishiyu.lunex.lua.LuaModuleSpec.FunctionDoc;
import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import com.nishiyu.lunex.lua.VmKind;
import com.nishiyu.lunex.script.lang.decl.Doc;
import com.nishiyu.lunex.script.lang.decl.Migration;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 現行の Lua の公開面（SCRIPT_LANGUAGE.md §7.1。対応表の左側）。宣言台帳（Lua モジュール・イベント・BT のノード）から、
 * VM ごとに関数・定数・イベント・グローバル名を数える。{@code @LuaFunction} の数だけでなく、前処理スクリプトの関数・
 * {@code bt} の独自の関数・定数・予約名も含める。PL-7 で Lua と一緒に撤去する。
 */
public final class LuaSurface {

    /**
     * Lua の公開項目 1 つ。{@code key} は {@link Migration#lua} の書き方。{@code args}・{@code rets} は旧形式の {@code "型:名前"}。
     * {@code namespace} は宣言した MOD（{@code lunex} 以外はアドオン）。
     */
    public record Item(String key, String vm, String kind, String name, List<String> args, List<String> rets, Doc doc,
                       String namespace, String feature) {
        public Item {
            args = List.copyOf(args);
            rets = List.copyOf(rets);
        }

        public boolean isLunex() {
            return "lunex".equals(namespace);
        }
    }

    private final Map<String, Item> items;

    private LuaSurface(Map<String, Item> items) {
        this.items = java.util.Collections.unmodifiableMap(new TreeMap<>(items));
    }

    /** キーの順の全項目。 */
    public Map<String, Item> items() {
        return items;
    }

    public Item get(String key) {
        return items.get(key);
    }

    public static LuaSurface of(Collection<Item> items) {
        Map<String, Item> out = new LinkedHashMap<>();
        for (Item i : items) merge(out, i);
        return new LuaSurface(out);
    }

    /** 宣言台帳（レジストリ）から数える。 */
    public static LuaSurface fromRegistries() {
        Map<String, Item> out = new LinkedHashMap<>();
        for (VmKind vm : VmKind.values()) collect(out, vm);
        return new LuaSurface(out);
    }

    private static void collect(Map<String, Item> out, VmKind vm) {
        String v = vm.id();
        // イベント（隠したものも数える。ハンドラの名前はグローバルの数え方から外す）
        Set<String> handlers = new HashSet<>();
        for (var e : ModRegistries.LUA_EVENT_REGISTRY.entrySet()) {
            LuaEventSpec ev = e.getValue();
            if (!ev.appliesTo(vm)) continue;
            if (!ev.hidden()) handlers.add(ev.handlerName());
            List<String> args = ev.args().stream().map(LuaEventSpec.Arg::legacy).toList();
            merge(out, new Item(Migration.key(v, "event", ev.listenerName()), v, "event", ev.listenerName(), args, List.of(), ev.doc(),
                    e.getKey().location().getNamespace(), ""));
        }
        List<Map.Entry<net.minecraft.resources.ResourceKey<LuaModuleSpec>, LuaModuleSpec>> modules = new ArrayList<>(ModRegistries.LUA_MODULE_REGISTRY.entrySet());
        modules.sort(Comparator.comparing(e -> e.getKey().location().toString()));
        for (var e : modules) {
            LuaModuleSpec spec = e.getValue();
            if (!spec.appliesTo(vm)) continue;
            String ns = e.getKey().location().getNamespace();
            String feature = spec.requiredFeature();
            for (FunctionDoc d : spec.docs()) {
                String name = d.module().isEmpty() ? d.name() : d.module() + "." + d.name();
                merge(out, new Item(Migration.key(v, "fn", name), v, "fn", name, d.args(), d.rets(), d.doc(), ns, feature));
            }
            for (Binding b : spec.bindings()) {
                switch (b) {
                    case ApiBinding api -> {
                        Method[] methods = api.apiClass().getDeclaredMethods();
                        Arrays.sort(methods, Comparator.comparing(Method::getName));
                        for (Method m : methods) {
                            if (!m.isAnnotationPresent(LuaFunction.class)) continue;
                            SuggestionDef s = EditorCatalog.apiSuggestion(api.global(), m);
                            String name = api.global().isEmpty() ? m.getName() : api.global() + "." + m.getName();
                            merge(out, new Item(Migration.key(v, "fn", name), v, "fn", name, s.args, s.rets,
                                    Doc.of(s.description, s.descriptionEn), ns, feature));
                        }
                    }
                    case ConstantsBinding c -> {
                        for (String key : c.values().get().keySet()) {
                            String name = c.global() + "." + key;
                            merge(out, new Item(Migration.key(v, "const", name), v, "const", name, List.of(), List.of("str:value"), c.doc(), ns, feature));
                        }
                    }
                    case CustomBinding custom when custom.global().equals("bt") -> {
                        for (var n : ModRegistries.BT_NODE_REGISTRY.entrySet()) {
                            BtNodeSpec node = n.getValue();
                            merge(out, new Item(Migration.key(v, "fn", node.luaName()), v, "fn", node.luaName(), EditorCatalog.legacy(node.params()),
                                    List.of("val:node"), node.doc(), n.getKey().location().getNamespace(), feature));
                        }
                        // BehaviorTreeAPI が置く独自の関数（ノード台帳にない）
                        merge(out, new Item(Migration.key(v, "fn", "bt.named"), v, "fn", "bt.named", List.of("str:label", "val:node"), List.of("val:node"),
                                Doc.of("実行中の枝の表示名を付ける", "Names a branch for the running-path display"), ns, feature));
                    }
                    case CustomBinding custom -> {
                    }
                }
            }
            for (String g : spec.globals()) {
                if (handlers.contains(g)) continue;
                merge(out, new Item(Migration.key(v, "global", g), v, "global", g, List.of(), List.of(), spec.doc(), ns, feature));
            }
        }
    }

    /** 同じ項目を複数の宣言が出すとき（前処理の説明と Java の関数など）は先に見つけたものを使い、説明が空なら補う。 */
    private static void merge(Map<String, Item> out, Item item) {
        Item prev = out.get(item.key());
        if (prev == null) {
            out.put(item.key(), item);
            return;
        }
        Doc doc = prev.doc();
        if (doc.ja().isBlank() || doc.en().isBlank()) {
            doc = Doc.of(doc.ja().isBlank() ? item.doc().ja() : doc.ja(), doc.en().isBlank() ? item.doc().en() : doc.en());
        }
        out.put(item.key(), new Item(prev.key(), prev.vm(), prev.kind(), prev.name(), prev.args(), prev.rets(), doc, prev.namespace(), prev.feature()));
    }
}
