package com.nishiyu.lunex.lua;

import com.nishiyu.lunex.lua.LuaSchema.LuaFunction;
import com.nishiyu.lunex.lua.LuaSchema.LuaType;
import com.nishiyu.lunex.script.lang.decl.Doc;
import org.jetbrains.annotations.Nullable;
import org.luaj.vm2.LuaTable;

import java.lang.reflect.Method;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Lua モジュールの宣言（レジストリ {@code lunex:lua_module}。COMPILATION_SPEC §10.5 PX・決定 LJ）。
 * <p>
 * 1 つの宣言が、対象 VM 種別・必要なマシン機能・グローバルへの結び付け（API クラス／定数表／独自の値）・
 * Lua 前処理スクリプト・補完用の説明をまとめて持つ。VM への注入（{@link LuaBinder}）、予約グローバル名、
 * エディタカタログ（{@link EditorCatalog}）はすべてこの宣言から派生する。手書きの一覧は持たない。
 * <pre>{@code
 * public static final DeferredHolder<LuaModuleSpec, LuaModuleSpec> FS = ModRegistries.LUA_MODULES.register("fs",
 *         () -> LuaModuleSpec.builder(VmKind.MACHINE).api("fs", FileAPI.class, LuaModuleSpec.machine(FileAPI.class, FileAPI::new))
 *                 .prelude("/assets/lunex/lua/modules/fs.lua", "package", "require").build());
 * }</pre>
 */
public final class LuaModuleSpec {

    /** 注入先の VM と、クライアント画面スクリプトのセッション ID。 */
    public record Context(BaseLuaVM vm, @Nullable String sessionId) {
    }

    /** API インスタンスを作る（VM 生成・再構築ごとに呼ばれる）。 */
    @FunctionalInterface
    public interface Factory {
        Object create(Context ctx);
    }

    /** 独自のグローバル値を作る（ビヘイビアツリーの bt テーブルなど）。 */
    @FunctionalInterface
    public interface Installer {
        org.luaj.vm2.LuaValue create(Context ctx);
    }

    /** グローバル 1 つの結び付け。{@code global} が空なら API の関数を注入先の直下へ展開する（クライアントの fetch）。 */
    public sealed interface Binding permits ApiBinding, ConstantsBinding, CustomBinding {
        String global();
    }

    /** {@link LuaFunction} 付きメソッドを持つ API クラス。 */
    public record ApiBinding(String global, Class<?> apiClass, Factory factory) implements Binding {
    }

    /** 文字列定数の表（{@code Direction.UP == "up"} など）。値は注入のたびに取り直す。 */
    public record ConstantsBinding(String global, Supplier<Map<String, String>> values, Doc doc) implements Binding {
    }

    /** 独自の値（説明は {@link FunctionDoc} で別途宣言する）。 */
    public record CustomBinding(String global, Installer installer) implements Binding {
    }

    /**
     * Lua 前処理スクリプトなど、Java メソッドを持たない関数の補完用の説明。{@code args}・{@code rets} は旧形式の {@code "型:名前"}
     * （エディタカタログにそのまま出す。Lua だけで使い、PL-7 で撤去する）。
     */
    public record FunctionDoc(String module, String name, List<String> args, List<String> rets, Doc doc,
                              boolean async, List<String> execOuts) {
        public FunctionDoc {
            args = legacy(args);
            rets = legacy(rets);
            execOuts = List.copyOf(execOuts);
        }

        /** 旧形式（{@code "型:名前"}）の引数・戻り値で宣言する。 */
        public static FunctionDoc of(String module, String name, String[] args, String[] rets, String ja, String en,
                                     boolean async, String... execOuts) {
            return new FunctionDoc(module, name, List.of(args), List.of(rets), Doc.of(ja, en), async,
                    execOuts.length == 0 ? List.of("Out") : List.of(execOuts));
        }

        /** 型を省いた {@code "名前"} は {@code str}。未知の型名は起動時に止める（決定 LH）。 */
        private static List<String> legacy(List<String> defs) {
            List<String> out = new ArrayList<>();
            for (String d : defs) {
                int colon = d.indexOf(':');
                String type = colon < 0 ? "str" : d.substring(0, colon);
                if (LuaType.parse(type) == null) throw new IllegalArgumentException("未知の型名: " + d);
                out.add(colon < 0 ? "str:" + d : d);
            }
            return List.copyOf(out);
        }
    }

    /** Lua 前処理スクリプト（{@code order} の小さい順、同順はレジストリ順に実行。スケジューラ本体は 0、モジュールのラッパーは 100）。 */
    public record Prelude(String resourcePath, int order, Set<String> definesGlobals) {
        public Prelude {
            definesGlobals = Set.copyOf(definesGlobals);
        }
    }

    private final Set<VmKind> vmKinds;
    private final String requiredFeature;
    private final List<Binding> bindings;
    @Nullable
    private final Prelude prelude;
    private final Set<String> reserved;
    private final List<FunctionDoc> docs;
    private final Doc doc;

    private LuaModuleSpec(Builder b) {
        this.vmKinds = Collections.unmodifiableSet(EnumSet.copyOf(b.vmKinds));
        this.requiredFeature = b.requiredFeature;
        this.bindings = List.copyOf(b.bindings);
        this.prelude = b.prelude;
        this.reserved = Set.copyOf(b.reserved);
        this.docs = List.copyOf(b.docs);
        this.doc = b.doc;
    }

    public Set<VmKind> vmKinds() {
        return vmKinds;
    }

    public boolean appliesTo(VmKind kind) {
        return vmKinds.contains(kind);
    }

    /** 必要なマシン機能（{@code MainframeComponentRegistry} の feature）。空なら常に利用可。 */
    public String requiredFeature() {
        return requiredFeature;
    }

    public List<Binding> bindings() {
        return bindings;
    }

    @Nullable
    public Prelude prelude() {
        return prelude;
    }

    public List<FunctionDoc> docs() {
        return docs;
    }

    public Doc doc() {
        return doc;
    }

    /**
     * このモジュールが占有するグローバル名（結び付け・前処理スクリプトが定義する名前・明示した予約名）。
     * 予約名はユーザーメモリの保存・復元から除外される。
     */
    public Set<String> globals() {
        Set<String> out = new TreeSet<>(reserved);
        for (Binding b : bindings) {
            if (!b.global().isEmpty()) out.add(b.global().split("\\.")[0]);
            else if (b instanceof ApiBinding api) out.addAll(luaFunctionNames(api.apiClass()));
        }
        if (prelude != null) out.addAll(prelude.definesGlobals());
        return out;
    }

    static List<String> luaFunctionNames(Class<?> apiClass) {
        List<String> names = new ArrayList<>();
        for (Method m : apiClass.getDeclaredMethods()) if (m.isAnnotationPresent(LuaFunction.class)) names.add(m.getName());
        names.sort(null);
        return names;
    }

    // ==========================================
    // API インスタンスの生成ヘルパー（VM の API キャッシュを通し、API 同士の参照で同じインスタンスを使う）
    // ==========================================

    /** マシン VM 用。 */
    public static <T> Factory machine(Class<T> apiClass, Function<ServerLuaVM, T> ctor) {
        return ctx -> ((ServerLuaVM) ctx.vm()).getOrCreateAPI(apiClass, ctor);
    }

    /** Entity VM 用。 */
    public static <T> Factory entity(Class<T> apiClass, Function<EntityServerLuaVM, T> ctor) {
        return ctx -> ((EntityServerLuaVM) ctx.vm()).getOrCreateAPI(apiClass, ctor);
    }

    /** クライアント画面スクリプト用（セッションごとに作る）。 */
    public static Factory client(Function<String, Object> ctor) {
        return ctx -> ctor.apply(Objects.requireNonNull(ctx.sessionId(), "sessionId"));
    }

    public static Builder builder(VmKind first, VmKind... rest) {
        return new Builder(EnumSet.of(first, rest));
    }

    public static final class Builder {
        private final Set<VmKind> vmKinds;
        private String requiredFeature = "";
        private final List<Binding> bindings = new ArrayList<>();
        private Prelude prelude;
        private final Set<String> reserved = new LinkedHashSet<>();
        private final List<FunctionDoc> docs = new ArrayList<>();
        private Doc doc = Doc.EMPTY;

        private Builder(Set<VmKind> vmKinds) {
            this.vmKinds = vmKinds;
        }

        /** 必要なマシン機能。満たさない VM には「not found」を返す無効化テーブルを置く。 */
        public Builder requires(String feature) {
            this.requiredFeature = Objects.requireNonNull(feature);
            return this;
        }

        public Builder api(String global, Class<?> apiClass, Factory factory) {
            bindings.add(new ApiBinding(global, apiClass, factory));
            return this;
        }

        public Builder constants(String global, Supplier<Map<String, String>> values, Doc doc) {
            bindings.add(new ConstantsBinding(global, values, doc));
            return this;
        }

        public Builder custom(String global, Installer installer) {
            bindings.add(new CustomBinding(global, installer));
            return this;
        }

        public Builder prelude(String resourcePath, int order, String... definesGlobals) {
            this.prelude = new Prelude(resourcePath, order, Set.of(definesGlobals));
            return this;
        }

        /** 結び付けを持たないが予約するグローバル名（Lua 標準ライブラリ・VM 内部関数など）。 */
        public Builder reserve(String... names) {
            reserved.addAll(Arrays.asList(names));
            return this;
        }

        public Builder doc(FunctionDoc functionDoc) {
            docs.add(functionDoc);
            return this;
        }

        public Builder describe(String ja, String en) {
            this.doc = Doc.of(ja, en);
            return this;
        }

        public LuaModuleSpec build() {
            return new LuaModuleSpec(this);
        }
    }

    /** 実行時に Lua テーブルへ定数表を作る。 */
    static LuaTable constantsTable(ConstantsBinding c) {
        LuaTable t = new LuaTable();
        c.values().get().forEach((k, v) -> t.set(k, org.luaj.vm2.LuaValue.valueOf(v)));
        return t;
    }
}
