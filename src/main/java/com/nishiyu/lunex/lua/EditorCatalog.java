package com.nishiyu.lunex.lua;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.bio.entity.bt.BtSensing;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.lua.LuaModuleSpec.ApiBinding;
import com.nishiyu.lunex.lua.LuaModuleSpec.Binding;
import com.nishiyu.lunex.lua.LuaModuleSpec.ConstantsBinding;
import com.nishiyu.lunex.lua.LuaModuleSpec.CustomBinding;
import com.nishiyu.lunex.lua.LuaModuleSpec.FunctionDoc;
import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import com.nishiyu.lunex.lua.LuaSchema.LuaType;
import com.nishiyu.lunex.script.lang.decl.ParamList;

import java.lang.reflect.Method;
import java.util.*;

/**
 * エディタカタログ（WebSocket の {@code get_api_data} の応答）を、VM 種別に応じて台帳から生成する（COMPILATION_SPEC §10.5 PX・決定 LJ）。
 * <p>
 * 旧 {@code APIRegistry}（{@code MachineAPIRegistry} / {@code EntityAPIRegistry} / {@code ClientAPIRegistry}）の手書きの補完一覧と、
 * {@code LocalWebSocketServer} 内の Goal 部品の特別扱いを置き換える。ENTITY VM ではツリーエディタのノード一覧（{@code btNodes}）も返す（PT）。JSON の形（{@link SuggestionDef} の項目名）はエディタとの互換のため変えない。
 */
public final class EditorCatalog {

    private static final Gson GSON = new Gson();

    private EditorCatalog() {
    }

    /** 補完 1 件（エディタの JS が読む形。項目名を変えないこと）。 */
    public static final class SuggestionDef {
        public final String type;
        public final String module;
        public final String name;
        public final List<String> args;
        public final List<String> rets;
        public final String description;
        public final String descriptionEn;
        public final boolean isAsync;
        public final boolean hasExecIn;
        public final List<String> execOuts;

        public SuggestionDef(String type, String module, String name, List<String> args, List<String> rets,
                             String description, String descriptionEn, boolean isAsync, boolean hasExecIn, List<String> execOuts) {
            this.type = type;
            this.module = module;
            this.name = name;
            this.args = List.copyOf(args);
            this.rets = List.copyOf(rets);
            this.description = description;
            this.descriptionEn = descriptionEn;
            this.isAsync = isAsync;
            this.hasExecIn = hasExecIn;
            this.execOuts = List.copyOf(execOuts);
        }
    }

    /** VM 種別の補完一覧（モジュールの関数・定数、イベント、使われている型）。 */
    public static List<SuggestionDef> suggestions(VmKind kind) {
        List<SuggestionDef> out = new ArrayList<>();
        for (LuaModuleSpec spec : LuaBinder.modulesFor(kind)) {
            for (FunctionDoc d : spec.docs()) {
                out.add(new SuggestionDef("api", d.module(), d.name(), d.args(), d.rets(),
                        d.doc().ja(), d.doc().en(), d.async(), true, d.execOuts()));
            }
            for (Binding b : spec.bindings()) {
                if (b instanceof ApiBinding api) {
                    for (Method m : api.apiClass().getDeclaredMethods()) {
                        if (m.isAnnotationPresent(LuaFunction.class)) out.add(apiSuggestion(api.global(), m));
                    }
                } else if (b instanceof CustomBinding custom && custom.global().equals("bt")) {
                    // ビヘイビアツリーのノード（bt.sequence / bt.cond.near / bt.action.move_to …）。ノード台帳から作る
                    for (BtNodeSpec node : BtNodeSpec.all()) {
                        out.add(new SuggestionDef("api", node.kind().luaPrefix(), node.name(), legacy(node.params()), List.of("val:node"),
                                node.doc().ja(), node.doc().en(), false, true, List.of("Out")));
                    }
                } else if (b instanceof ConstantsBinding c) {
                    for (String key : c.values().get().keySet()) {
                        out.add(new SuggestionDef("enum", c.global(), key, List.of(), List.of("str:value"),
                                c.doc().ja(), c.doc().en(), false, true, List.of("Out")));
                    }
                }
            }
        }
        for (LuaEventSpec ev : LuaBinder.eventsFor(kind)) {
            if (ev.hidden()) continue;
            out.add(new SuggestionDef("event", "events", ev.handlerName(), List.of(), List.of(),
                    ev.doc().ja(), ev.doc().en(), true, false, List.of("Out")));
        }
        addTypes(out);
        return out;
    }

    /** {@code get_api_data} の応答本体（{@code type}・{@code msgId}・{@code mcLang}・{@code registries} は呼び出し側で足す）。 */
    public static JsonObject toJson(VmKind kind) {
        JsonObject res = new JsonObject();
        res.add("suggestions", GSON.toJsonTree(suggestions(kind)));
        JsonArray nodes = new JsonArray();
        if (kind == VmKind.ENTITY) {
            // ツリーエディタのノード一覧（ノード台帳から。Lua での名前順）
            for (BtNodeSpec spec : BtNodeSpec.all()) nodes.add(btNode(spec));
            JsonArray groups = new JsonArray();
            BtSensing.GROUPS.keySet().forEach(groups::add);
            res.add("btEntityGroups", groups);
            // bt.behavior の引数 id の候補
            JsonArray behaviors = new JsonArray();
            ModRegistries.BIO_BEHAVIOR_REGISTRY.keySet().stream().map(Object::toString).sorted().forEach(behaviors::add);
            res.add("btBehaviors", behaviors);
        }
        res.add("btNodes", nodes);
        return res;
    }

    private static JsonObject btNode(BtNodeSpec spec) {
        JsonObject obj = new JsonObject();
        obj.addProperty("kind", spec.kind().name().toLowerCase(Locale.ROOT));
        obj.addProperty("name", spec.name());
        obj.addProperty("lua", spec.luaName());
        obj.addProperty("desc", spec.doc().ja());
        obj.addProperty("descEn", spec.doc().en());
        obj.addProperty("minChildren", spec.minChildren());
        obj.addProperty("maxChildren", spec.maxChildren() == BtNodeSpec.UNBOUNDED ? -1 : spec.maxChildren());
        JsonArray params = new JsonArray();
        for (var p : spec.params().params()) {
            JsonObject param = new JsonObject();
            param.addProperty("name", p.name());
            param.addProperty("type", LuaType.ofScript(p.type()).code());
            param.addProperty("required", p.isRequired());
            // 数の既定値は Lua の数（double）として出す（エディタの表示を PL-3 の前と変えない）
            if (p.defaultValue() != null) param.add("default", GSON.toJsonTree(p.defaultValue() instanceof Number n ? (Object) n.doubleValue() : p.defaultValue()));
            for (BtNodeSpec.KeyUse use : spec.keys()) {
                if (use.param().equals(p.name())) param.addProperty("key", (use.write() ? "write:" : "read:") + use.type().code());
            }
            params.add(param);
        }
        obj.add("params", params);
        return obj;
    }

    /** 引数の旧形式の表記（{@code "num:radius"}）。型名は Lunex Script の型から導く。 */
    public static List<String> legacy(ParamList params) {
        return params.params().stream().map(p -> LuaType.ofScript(p.type()).code() + ":" + p.name()).toList();
    }

    /** {@link LuaFunction} 付きメソッド 1 つの補完（引数・戻り値は旧形式）。Lunex Script の対応表も同じものを使う。 */
    public static SuggestionDef apiSuggestion(String prefix, Method method) {
        Class<?>[] params = method.getParameterTypes();
        LuaFunction ann = method.getAnnotation(LuaFunction.class);
        List<String> args = new ArrayList<>();
        String[] declaredArgs = ann.args();
        for (int i = 0; i < params.length; i++) {
            if (i < declaredArgs.length && !declaredArgs[i].isEmpty()) {
                String def = declaredArgs[i];
                if (!def.contains(":")) def = LuaType.ofJava(params[i]).code() + ":" + def;
                args.add(def);
            } else {
                args.add(LuaType.ofJava(params[i]).code() + ":arg" + (i + 1));
            }
        }
        List<String> rets = new ArrayList<>();
        if (ann.rets().length > 0) {
            for (String r : ann.rets()) rets.add(r.contains(":") ? r : "any:" + r);
        } else if (method.getReturnType() != void.class) {
            rets.add(LuaType.ofJava(method.getReturnType()).code() + ":out");
        }
        return new SuggestionDef("api", prefix, method.getName(), args, rets, ann.value(), ann.en(),
                ann.isAsync(), ann.hasExecIn(), Arrays.asList(ann.execOuts()));
    }

    private static void addTypes(List<SuggestionDef> out) {
        Set<String> used = new TreeSet<>();
        for (SuggestionDef d : out) {
            for (String a : d.args) if (a.contains(":")) used.add(a.split(":")[0].trim());
            for (String r : d.rets) if (r.contains(":")) used.add(r.split(":")[0].trim());
        }
        for (String t : used) {
            out.add(new SuggestionDef("type", "global", t, List.of(), List.of(),
                    "APIで使用される型", "Type used in the API", false, false, List.of()));
        }
    }
}
