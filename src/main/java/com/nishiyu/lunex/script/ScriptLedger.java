package com.nishiyu.lunex.script;

import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.decl.Doc;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.Migration;
import com.nishiyu.lunex.script.lang.decl.Migration.Status;
import com.nishiyu.lunex.script.lang.decl.Param;
import com.nishiyu.lunex.script.lang.decl.Permission;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec.EventDecl;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec.Member;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec.Origin;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec.TypeDecl;
import com.nishiyu.lunex.script.lang.run.Natives;
import com.nishiyu.lunex.script.lang.run.RuntimeCode;
import com.nishiyu.lunex.script.lang.run.ScriptError;
import com.nishiyu.lunex.script.lang.syntax.Ast;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;
import com.nishiyu.lunex.script.lang.types.Type;
import com.nishiyu.lunex.script.lang.types.TypeResolver;
import com.nishiyu.lunex.script.lang.types.Types;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Lunex Script の型付き台帳（PL-3。SCRIPT_LANGUAGE.md §7）。レジストリ {@code lunex:script_module} の宣言と BT のノード台帳から、
 * ホストごとの型の宣言（{@link Declarations}）・補完と説明（{@link #catalog}）・関数の結び付け（{@link #natives}）・
 * 現行の Lua からの対応表（{@link #migration}）を作る。どれも同じ宣言から作るので、候補・呼び出し・説明が食い違わない。
 *
 * <p><b>BT のノードからの導出</b>（アドオンの葉も同じ規則。宣言を二重に書かない）:
 * <ul>
 *   <li>組み立て・修飾（{@code bt.sequence} など）は {@code Node bt.<名前>(引数…, 子)}。子は組み立てなら {@code params Node[] children}、
 *       修飾なら {@code Node child}。省ける引数は、後ろから省いた呼び方を足す（{@code bt.loop(child)}・{@code bt.loop(3, child)}）。同等に分類する。</li>
 *   <li>条件の葉は {@code observe bool Mob.<camelCase>(…)}、行動の葉は {@code Act Mob.<camelCase>(…)}。記憶から読むキーの引数は値の引数
 *       （{@code target}。エンティティは {@code Entity}、ブロックは {@code Pos}、どちらでもよいものは両方の呼び方）になる。省ける引数は
 *       最後の {@code options} のオブジェクトにまとめる。変更に分類する（{@code bt.action.move_to{key = "enemy"}} → {@code mob.moveTo(enemy)}）。</li>
 *   <li>記憶へ書く葉と、何でも読む葉（{@code ANY}）は導けない。台帳の宣言で移行先を決める（なければ未分類）。</li>
 * </ul>
 */
public final class ScriptLedger {

    /** 登録された宣言 1 つ。 */
    public record Module(ResourceLocation id, ScriptModuleSpec spec) {
    }

    /** 登録された BT のノード 1 つ。 */
    public record Node(ResourceLocation id, BtNodeSpec spec) {
    }

    /** 宣言を作る条件: ホストと、マシンの機能・権限。 */
    public record Context(HostKind host, Set<String> features, Set<Permission> permissions) {
        public Context {
            features = Set.copyOf(features);
            permissions = permissions.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(permissions));
        }

        /** 機能・権限なし。 */
        public static Context bare(HostKind host) {
            return new Context(host, Set.of(), Set.of());
        }
    }

    /** 項目の種類。 */
    public enum Kind {
        TYPE, NAMESPACE, FUNCTION, PROPERTY, EVENT
    }

    /**
     * 台帳の 1 項目（宣言したもの、または BT のノードから導いたもの）。{@code qualified} は {@code http.get}・{@code Mob.on("hurt")}・
     * {@code Entity}。{@code signature} は宣言の型（型なら別名の中身か親の型）。
     */
    public record Entry(String source, Set<HostKind> hosts, String feature, Permission permission, Kind kind,
                        String owner, String name, String signature, Doc doc, List<Origin> origins, boolean derived) {
        public String qualified() {
            return switch (kind) {
                case EVENT -> (owner == null ? "" : owner + ".") + "on(\"" + name + "\")";
                case TYPE, NAMESPACE -> name;
                default -> owner == null ? name : owner + "." + name;
            };
        }

        boolean appliesTo(Context ctx) {
            return hosts.contains(ctx.host())
                    && (feature.isEmpty() || ctx.features().contains(feature))
                    && (permission == null || ctx.permissions().contains(permission));
        }
    }

    /**
     * 対応表の 1 行。{@code migration} が null なら未分類。{@code target} は {@code ai:Mob.moveTo} のようにホストを付けた名前。
     * {@code derived} は BT のノードから導いた移行先。
     */
    public record Row(LuaSurface.Item lua, Migration migration, String target, String source, boolean derived) {
        public boolean classified() {
            return migration != null;
        }
    }

    private final List<Module> modules;
    private final List<Node> nodes;
    private final LuaSurface lua;
    private final List<Entry> entries = new ArrayList<>();
    /** BT のノードのうち、導けず台帳でも扱っていないもの（Lua 名 → 理由）。 */
    private final Map<String, String> underivable = new LinkedHashMap<>();
    /** イベントの受け取る値の名前（{@code 宣言元|Mob.on("hurt")} → {@code [amount, source, attacker]}。ブロックのひな形に使う）。 */
    private final Map<String, List<String>> eventParamNames = new java.util.HashMap<>();
    private final List<String> buildProblems = new ArrayList<>();
    /** モジュールが持つ実装（{@code ホスト|入れ物.名前}）。 */
    private final Map<String, Natives.Function> implementations = new java.util.HashMap<>();
    private final Map<HostKind, Declarations> fullDeclarations = new java.util.EnumMap<>(HostKind.class);

    private ScriptLedger(List<Module> modules, List<Node> nodes, LuaSurface lua) {
        this.modules = List.copyOf(modules);
        this.nodes = nodes.stream().sorted(Comparator.comparing(n -> n.spec().luaName())).toList();
        this.lua = lua;
        collect();
    }

    public static ScriptLedger of(List<Module> modules, List<Node> nodes, LuaSurface lua) {
        return new ScriptLedger(modules, nodes, lua);
    }

    /** レジストリ（{@code lunex:script_module}・{@code lunex:bt_node}・Lua の台帳）から作る。 */
    public static ScriptLedger fromRegistries() {
        List<Module> modules = new ArrayList<>();
        for (var e : ModRegistries.SCRIPT_MODULE_REGISTRY.entrySet()) modules.add(new Module(e.getKey().location(), e.getValue()));
        // レジストリの並びは実行ごとに変わりうるので ID の順にする（型の宣言は順序に依らず解く）
        modules.sort(Comparator.comparing(m -> m.id().toString()));
        List<Node> nodes = new ArrayList<>();
        for (var e : ModRegistries.BT_NODE_REGISTRY.entrySet()) nodes.add(new Node(e.getKey().location(), e.getValue()));
        return of(modules, nodes, LuaSurface.fromRegistries());
    }

    public LuaSurface lua() {
        return lua;
    }

    /** 全項目（宣言の順、導いた BT の項目は後ろ）。 */
    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    // ==========================================
    // 集める
    // ==========================================

    private void collect() {
        Set<String> claimed = new java.util.HashSet<>();
        for (Module m : modules) {
            ScriptModuleSpec s = m.spec();
            String src = m.id().toString();
            for (TypeDecl t : s.types()) {
                entries.add(new Entry(src, s.hosts(), s.requiredFeature(), s.permission(), Kind.TYPE, null, t.name(),
                        t.alias() != null ? t.alias() : (t.supertype() == null ? "" : ": " + t.supertype()), t.doc(), List.of(), false));
            }
            for (String ns : s.namespaces()) {
                entries.add(new Entry(src, s.hosts(), s.requiredFeature(), s.permission(), Kind.NAMESPACE, null, ns, "", s.doc(), List.of(), false));
            }
            for (Member mem : s.members()) {
                entries.add(new Entry(src, s.hosts(), s.requiredFeature(), s.permission(), isFunctionSignature(mem.signature()) ? Kind.FUNCTION : Kind.PROPERTY,
                        mem.owner(), mem.name(), mem.signature(), resolveDoc(mem.doc(), mem.origins()), mem.origins(), false));
                mem.origins().forEach(o -> claimed.add(o.lua()));
            }
            for (EventDecl ev : s.events()) {
                Entry entry = new Entry(src, s.hosts(), s.requiredFeature(), s.permission(), Kind.EVENT, ev.owner(), ev.name(), ev.signature(),
                        resolveDoc(ev.doc(), ev.origins()), ev.origins(), false);
                entries.add(entry);
                eventParamNames.put(src + "|" + entry.qualified(), List.copyOf(ev.paramNames()));
                ev.origins().forEach(o -> claimed.add(o.lua()));
            }
            s.migrations().forEach(mg -> claimed.add(mg.lua()));
            for (var impl : s.implementations().entrySet()) {
                for (HostKind h : s.hosts()) implementations.putIfAbsent(h + "|" + impl.getKey(), impl.getValue());
            }
        }
        for (Node n : nodes) {
            String key = Migration.key("entity", "fn", n.spec().luaName());
            if (claimed.contains(key)) continue;
            try {
                entries.addAll(derive(n, key));
            } catch (Underivable u) {
                underivable.put(n.spec().luaName(), u.getMessage());
            }
        }
    }

    private Doc resolveDoc(Doc own, List<Origin> origins) {
        if (own != null) return own;
        for (Origin o : origins) {
            LuaSurface.Item item = lua.get(o.lua());
            if (item != null && !item.doc().isEmpty()) return item.doc();
        }
        return Doc.EMPTY;
    }

    private static boolean isFunctionSignature(String sig) {
        String t = sig.trim();
        if (t.startsWith("observe ") || t.startsWith("<")) return true;
        // 結果の型の後ろに「(引数…)」が続けば関数（{ … } や Func<…> の中の括弧は数えない）
        int depth = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '<' || c == '{' || c == '[') depth++;
            else if (c == '>' || c == '}' || c == ']') depth--;
            else if (c == '(' && depth == 0) return true;
        }
        return false;
    }

    // ==========================================
    // BT のノードから導く
    // ==========================================

    private static final class Underivable extends Exception {
        Underivable(String message) {
            super(message);
        }
    }

    private static final String LEAF_REASON = "記憶のキーではなく値を渡し、mob の関数として書く（条件は bt.check・bt.when の関数の中で、行動は bt.run の中で使う）";

    private List<Entry> derive(Node n, String key) throws Underivable {
        BtNodeSpec spec = n.spec();
        String src = n.id().toString();
        Set<HostKind> ai = EnumSet.of(HostKind.AI);
        List<Entry> out = new ArrayList<>();
        Map<String, BtNodeSpec.KeyUse> keys = new LinkedHashMap<>();
        for (BtNodeSpec.KeyUse k : spec.keys()) keys.put(k.param(), k);
        if (!spec.kind().isLeaf()) {
            if (!keys.isEmpty()) throw new Underivable("組み立て・修飾のノードが記憶のキーを使う");
            String children;
            if (spec.maxChildren() == 0) children = null;
            else if (spec.maxChildren() == 1) children = "Node child";
            else if (spec.maxChildren() == BtNodeSpec.UNBOUNDED) children = "params Node[] children";
            else throw new Underivable("子の数が " + spec.minChildren() + ".." + spec.maxChildren() + "（台帳で移行先を宣言する）");
            List<Param> params = spec.params().params();
            int firstOptionalSuffix = params.size();
            while (firstOptionalSuffix > 0 && !params.get(firstOptionalSuffix - 1).isRequired()) firstOptionalSuffix--;
            Origin origin = new Origin(key, Status.SAME, "");
            for (int keep = firstOptionalSuffix; keep <= params.size(); keep++) {
                List<String> parts = new ArrayList<>();
                for (int i = 0; i < keep; i++) parts.add(params.get(i).type() + " " + camel(params.get(i).name()));
                if (children != null) parts.add(children);
                out.add(new Entry(src, ai, "", null, Kind.FUNCTION, "bt", spec.name(), "Node (" + String.join(", ", parts) + ")",
                        spec.doc(), keep == firstOptionalSuffix ? List.of(origin) : List.of(), true));
            }
            return out;
        }
        // 葉
        List<String> required = new ArrayList<>();
        List<String> optional = new ArrayList<>();
        int targetIndex = -1;
        for (Param p : spec.params().params()) {
            BtNodeSpec.KeyUse k = keys.get(p.name());
            String name = k != null ? "target" : camel(p.name());
            if (k != null) {
                if (k.write()) throw new Underivable("記憶へ書くキー " + p.name() + " を持つ（台帳で移行先を宣言する）");
                String type = switch (k.type()) {
                    case ENTITY -> "Entity";
                    case BLOCK -> "Pos";
                    case TARGET -> p.isRequired() ? "@target" : null;
                    case NUMBER -> "double";
                    case STRING, ITEM -> "string";
                    case BOOL -> "bool";
                    case ANY -> null;
                };
                if (type == null) throw new Underivable("何でも読むキー " + p.name() + " を持つ（台帳で移行先を宣言する）");
                if (type.equals("@target")) targetIndex = required.size();
                if (p.isRequired()) required.add(type + " " + name);
                else optional.add(type + "? " + name + ";");
            } else if (p.isRequired()) {
                required.add(p.type() + " " + name);
            } else {
                optional.add(p.type() + "? " + name + ";");
            }
        }
        if (!optional.isEmpty()) required.add("{ " + String.join(" ", optional) + " }? options = null");
        boolean condition = spec.kind() == BtNodeSpec.Kind.CONDITION;
        String result = condition ? "observe bool" : "Act";
        List<String> variants = new ArrayList<>();
        if (targetIndex >= 0) {
            for (String t : List.of("Entity", "Pos")) {
                List<String> parts = new ArrayList<>(required);
                parts.set(targetIndex, parts.get(targetIndex).replace("@target", t));
                variants.add(result + " (" + String.join(", ", parts) + ")");
            }
        } else {
            variants.add(result + " (" + String.join(", ", required) + ")");
        }
        Origin origin = new Origin(key, Status.CHANGED, LEAF_REASON);
        for (int i = 0; i < variants.size(); i++) {
            out.add(new Entry(src, ai, "", null, Kind.FUNCTION, "Mob", camel(spec.name()), variants.get(i), spec.doc(),
                    i == 0 ? List.of(origin) : List.of(), true));
        }
        return out;
    }

    /** {@code move_to} → {@code moveTo}。 */
    static String camel(String snake) {
        StringBuilder sb = new StringBuilder();
        boolean up = false;
        for (char c : snake.toCharArray()) {
            if (c == '_') {
                up = true;
            } else {
                sb.append(up ? Character.toUpperCase(c) : c);
                up = false;
            }
        }
        return sb.toString();
    }

    // ==========================================
    // 型の宣言
    // ==========================================

    /** 台帳が知っている機能の一覧。 */
    public Set<String> knownFeatures() {
        Set<String> out = new TreeSet<>();
        for (Entry e : entries) if (!e.feature().isEmpty()) out.add(e.feature());
        return out;
    }

    /** 機能と権限をすべて持つ条件。 */
    public Context full(HostKind host) {
        return new Context(host, knownFeatures(), EnumSet.allOf(Permission.class));
    }

    /**
     * ホストの型の宣言（標準の名前・台帳の名前・入口の形）。AI のホストは {@code await} を使わないので {@code wait} を外す
     * （AI の入口・条件・購読は同期の呼び出しで動く。§5.3）。
     */
    public Declarations declarations(Context ctx) {
        Declarations.Builder b = Declarations.standard();
        if (ctx.host() == HostKind.AI) b.removeGlobal("wait");
        List<Entry> applicable = entries.stream().filter(e -> e.appliesTo(ctx)).toList();
        // 型: 名前で区別する型（親が先）→ 別名 → 入れ物 → 項目・イベント
        List<Entry> pending = new ArrayList<>(applicable.stream().filter(e -> e.kind() == Kind.TYPE && !isAlias(e)).toList());
        Set<String> declared = new java.util.HashSet<>();
        boolean progress = true;
        while (!pending.isEmpty() && progress) {
            progress = false;
            for (var it = pending.iterator(); it.hasNext(); ) {
                Entry t = it.next();
                String parent = t.signature().isEmpty() ? null : t.signature().substring(2).trim();
                if (parent != null && !declared.contains(parent)) continue;
                b.opaque(t.name(), parent);
                declared.add(t.name());
                it.remove();
                progress = true;
            }
        }
        if (!pending.isEmpty()) throw new IllegalArgumentException("親の型が見つからない: " + pending.stream().map(Entry::name).toList());
        // 別名は他の別名を参照しうるので、読めるものから順に入れる
        List<Entry> aliases = new ArrayList<>(applicable.stream().filter(e -> e.kind() == Kind.TYPE && isAlias(e)).toList());
        while (!aliases.isEmpty()) {
            IllegalArgumentException last = null;
            boolean added = false;
            for (var it = aliases.iterator(); it.hasNext(); ) {
                Entry a = it.next();
                try {
                    b.alias(a.name(), a.signature());
                    it.remove();
                    added = true;
                } catch (IllegalArgumentException ex) {
                    last = new IllegalArgumentException(a.source() + " " + a.name() + ": " + ex.getMessage(), ex);
                }
            }
            if (!added) throw last;
        }
        Set<String> namespaces = new java.util.HashSet<>();
        for (Entry e : applicable) if (e.kind() == Kind.NAMESPACE && namespaces.add(e.name())) b.namespace(e.name());
        for (Entry e : applicable) {
            try {
                switch (e.kind()) {
                    case FUNCTION, PROPERTY -> {
                        if (e.owner() == null) b.global(e.name(), e.signature());
                        else b.member(e.owner(), e.name(), e.signature());
                    }
                    case EVENT -> {
                        if (e.owner() == null) b.global("on", e.signature());
                        else b.member(e.owner(), "on", e.signature());
                    }
                    default -> {
                    }
                }
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(e.source() + " " + e.qualified() + ": " + ex.getMessage(), ex);
            }
        }
        b.entry(ctx.host().entry());
        return b.build();
    }

    private static boolean isAlias(Entry e) {
        return !e.signature().isEmpty() && !e.signature().startsWith(": ");
    }

    /** 機能・権限をすべて持つ宣言（対応表の移行先を調べる）。 */
    public Declarations fullDeclarations(HostKind host) {
        return fullDeclarations.computeIfAbsent(host, h -> declarations(full(h)));
    }

    // ==========================================
    // 補完と説明
    // ==========================================

    /**
     * 補完・パレット・API の説明 1 件。{@code signature} は宣言の書き方（{@code Task<HttpResponse> (string url)}。引数の名前と既定値を含む）。
     * 別名の型は中身を展開して見せる。{@code paramNames} はイベントの受け取る値の名前（PL-5 のブロックのひな形。ほかは空）。
     */
    public record CatalogEntry(Kind kind, String qualified, String signature, Doc doc, String source, List<String> paramNames) {
        public CatalogEntry {
            paramNames = List.copyOf(paramNames);
        }
    }

    /** ホストで使える台帳の項目（標準の名前は含めない）。宣言と同じ条件で選ぶ。 */
    public List<CatalogEntry> catalog(Context ctx) {
        Declarations decls = declarations(ctx);
        List<CatalogEntry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (!e.appliesTo(ctx)) continue;
            String sig = switch (e.kind()) {
                case TYPE -> isAlias(e) ? Types.display(decls.namedTypes().get(e.name())) : e.signature();
                case NAMESPACE -> "";
                default -> {
                    resolve(decls, e.signature()); // ホストの型の名前で読めることを確かめる
                    yield e.signature(); // 引数の名前と既定値を残すため、宣言の書き方のまま見せる
                }
            };
            List<String> names = e.kind() == Kind.EVENT ? eventParamNames.getOrDefault(e.source() + "|" + e.qualified(), List.of()) : List.of();
            out.add(new CatalogEntry(e.kind(), e.qualified(), sig, e.doc(), e.source(), names));
        }
        return out;
    }

    /** 宣言の型の文字列を、ホストの型の名前で解く。 */
    static Type resolve(Declarations decls, String signature) {
        List<Diagnostic> diags = new ArrayList<>();
        Ast.TypeNode node = Parser.parseType(signature, true, diags);
        if (node == null || !diags.isEmpty()) throw new IllegalArgumentException("bad type '" + signature + "': " + diags);
        Type t = new TypeResolver(decls.namedTypes(), diags::add).resolveResult(node);
        if (!diags.isEmpty()) throw new IllegalArgumentException("bad type '" + signature + "': " + diags);
        return t;
    }

    // ==========================================
    // 関数の結び付け
    // ==========================================

    /** モジュールが持つ {@code key}（{@code 入れ物.名前}）の実装（{@link ScriptModuleSpec#implementations}。なければ null）。 */
    public Natives.Function implementation(HostKind host, String key) {
        return implementations.get(host + "|" + key);
    }

    /** ホストの関数の実装（{@code Owner.member}・{@code .name}）を返す。null ならモジュールの実装、それもなければ {@link #unconnected}。 */
    @FunctionalInterface
    public interface Binder {
        Natives.Function bind(String key);
    }

    /** 実行先にまだつないでいない関数（PL-6 で実装する）。呼ぶと {@link RuntimeCode#MISSING_NATIVE} の誤り。 */
    public static Natives.Function unconnected(String key) {
        return c -> {
            throw new ScriptError(RuntimeCode.MISSING_NATIVE, key.startsWith(".") ? key.substring(1) : key);
        };
    }

    /**
     * ホストの関数の結び付け（標準の関数と、台帳の全項目）。宣言と同じ条件で選ぶので、権限・機能のない名前は結び付かず、
     * その名前を使うプログラムは読み込めない（{@code ScriptInstance.LinkException}）。
     */
    public Natives natives(Context ctx, Binder binder) {
        Declarations decls = declarations(ctx);
        Natives.Builder b = Natives.standard(decls);
        Set<String> done = new LinkedHashSet<>();
        for (Entry e : entries) {
            if (!e.appliesTo(ctx)) continue;
            String member = e.kind() == Kind.EVENT ? "on" : e.name();
            String owner = e.owner();
            String key = (owner == null ? "" : owner) + "." + member;
            if (e.kind() == Kind.TYPE || e.kind() == Kind.NAMESPACE || !done.add(key)) continue;
            Natives.Function fn = binder == null ? null : binder.bind(key);
            if (fn == null) fn = implementations.get(ctx.host() + "|" + key);
            if (fn == null) fn = unconnected(key);
            if (owner == null) b.global(member, fn);
            else if (e.kind() == Kind.PROPERTY) b.property(owner, member, fn);
            else b.function(owner, member, fn);
        }
        return b.build();
    }

    // ==========================================
    // 対応表
    // ==========================================

    /** Lua の項目から見た移行先のホスト（先にあるものを優先する。BT の関数は AI、ほかの Entity の項目は個別プログラム）。 */
    static List<HostKind> hostsFor(LuaSurface.Item item) {
        return switch (item.vm()) {
            case "machine" -> List.of(HostKind.MACHINE);
            case "entity" -> item.name().startsWith("bt.") || item.name().equals("bt") ? List.of(HostKind.AI, HostKind.MOB) : List.of(HostKind.MOB, HostKind.AI);
            case "client" -> List.of(HostKind.SCREEN);
            default -> List.of();
        };
    }

    /** 現行の Lua の全項目と移行先（キーの順）。 */
    public List<Row> migration() {
        Map<String, List<Row>> found = classify();
        List<Row> out = new ArrayList<>();
        for (LuaSurface.Item item : lua.items().values()) {
            List<Row> rows = found.get(item.key());
            out.add(rows == null || rows.isEmpty() ? new Row(item, null, null, null, false) : rows.get(0));
        }
        return out;
    }

    private Map<String, List<Row>> classify() {
        Map<String, List<Row>> out = new LinkedHashMap<>();
        for (Entry e : entries) {
            for (Origin o : e.origins()) {
                LuaSurface.Item item = lua.get(o.lua());
                if (item == null) continue;
                HostKind host = hostFor(item, e.hosts());
                String target = host == null ? null : host.id() + ":" + e.qualified();
                Migration m = new Migration(o.lua(), o.status(), target == null ? "?" : target, o.reason(), null);
                out.computeIfAbsent(o.lua(), k -> new ArrayList<>()).add(new Row(item, m, target, e.source(), e.derived()));
            }
        }
        for (Module m : modules) {
            for (Migration mg : m.spec().migrations()) {
                LuaSurface.Item item = lua.get(mg.lua());
                if (item == null) continue;
                String target = null;
                if (mg.target() != null && !mg.target().isBlank()) {
                    HostKind host = hostHaving(item, mg.target());
                    target = (host == null ? "?" : host.id()) + ":" + mg.target();
                }
                out.computeIfAbsent(mg.lua(), k -> new ArrayList<>()).add(new Row(item, mg, target, m.id().toString(), false));
            }
        }
        // グローバル名: 移行先のホストに同じ名前があれば同等（モジュールの入れ物 system・http など）
        for (LuaSurface.Item item : lua.items().values()) {
            if (!item.kind().equals("global") || out.containsKey(item.key())) continue;
            for (HostKind h : hostsFor(item)) {
                if (fullDeclarations(h).globals().containsKey(item.name())) {
                    Migration mg = new Migration(item.key(), Status.SAME, h.id() + ":" + item.name(), "", null);
                    out.computeIfAbsent(item.key(), k -> new ArrayList<>()).add(new Row(item, mg, h.id() + ":" + item.name(), "(同じ名前)", false));
                    break;
                }
            }
        }
        return out;
    }

    private static HostKind hostFor(LuaSurface.Item item, Set<HostKind> hosts) {
        for (HostKind h : hostsFor(item)) if (hosts.contains(h)) return h;
        return null;
    }

    /** {@code target}（{@code console.log}・{@code Mob.on}・{@code Math}）がある移行先のホスト。 */
    private HostKind hostHaving(LuaSurface.Item item, String target) {
        for (HostKind h : hostsFor(item)) if (exists(fullDeclarations(h), target)) return h;
        return null;
    }

    static boolean exists(Declarations d, String name) {
        int dot = name.indexOf('.');
        if (dot < 0) return d.globals().containsKey(name) || d.namedTypes().containsKey(name);
        String owner = name.substring(0, dot);
        String member = name.substring(dot + 1);
        Type t = d.globals().get(owner);
        if (!(t instanceof Type.Opaque)) t = d.namedTypes().get(owner);
        return t instanceof Type.Opaque o && o.member(member) != null;
    }

    /** 対応表の「確かめる試験」の列（試験の名前は {@code ScriptLedgerTest} と合わせる）。 */
    static String verifiedBy(Row r) {
        if (!r.classified()) return "—";
        if (r.derived()) return "btNodesAreDerived";
        return switch (r.migration().status()) {
            case SAME -> r.lua().kind().equals("global") ? "globalNamesExistInTheHost" : "sameItemsKeepTheirShape";
            case CHANGED -> "changedItemsPointToDeclaredNames";
            case REMOVED -> "removedItemsGiveAReason";
        };
    }

    /**
     * 対応表の Markdown（{@code docs/SCRIPT_API_MIGRATION.md}。試験が生成して比べる）。Lunex 本体の項目だけを載せ、
     * VM ごとに「現行の名前・引数と戻り値・必要な機能・分類・移行先・理由と代わりの手段・確かめる試験」を並べる。
     */
    public String migrationMarkdown() {
        List<Row> rows = migration().stream().filter(r -> r.lua().isLunex()).toList();
        StringBuilder sb = new StringBuilder();
        sb.append("# Lua から Lunex Script への API 対応表\n\n");
        sb.append("<!-- 生成物: ScriptLedgerTest が宣言台帳から作る。手で直さず、LUNEX_UPDATE_SNAPSHOTS=true で再生成する -->\n\n");
        sb.append("[SCRIPT_LANGUAGE.md §7](SCRIPT_LANGUAGE.md#language) の対応表。現行の Lua の公開項目（`@LuaFunction` のほか、前処理の関数・`bt`・定数・イベント・予約名）を、")
                .append("宣言台帳（`lunex:script_module` と BT のノード台帳）から数えて分類した。移行先の `ホスト:名前` のホストは ")
                .append("`machine`（マシン）・`mob`（モブの個別プログラム）・`ai`（BioMob の AI）・`screen`（画面）。\n\n");
        Map<Status, Integer> counts = new java.util.EnumMap<>(Status.class);
        for (Row r : rows) counts.merge(r.migration().status(), 1, Integer::sum);
        sb.append("| 分類 | 件数 |\n| --- | ---: |\n");
        for (Status st : Status.values()) sb.append("| ").append(st.label()).append(" | ").append(counts.getOrDefault(st, 0)).append(" |\n");
        sb.append("| 計 | ").append(rows.size()).append(" |\n\n");
        sb.append("確かめる試験はすべて `ScriptLedgerTest`。同等は名前・引数の数と型・戻り値が Lua と合うこと、変更は移行先が宣言にあること、")
                .append("廃止は理由があることを確かめる。BT のノードから導いた項目（`btNodesAreDerived`）は、ノードの引数・子の数から作る。\n");
        String vm = null;
        for (Row r : rows) {
            if (!r.lua().vm().equals(vm)) {
                vm = r.lua().vm();
                sb.append("\n## ").append(switch (vm) {
                    case "machine" -> "マシン（machine）";
                    case "entity" -> "BioMob（entity）";
                    default -> "画面（client）";
                }).append("\n\n");
                sb.append("| 現行 | 引数 → 戻り値 | 機能 | 分類 | 移行先 | 理由・代わりの手段 | 試験 |\n");
                sb.append("| --- | --- | --- | --- | --- | --- | --- |\n");
            }
            LuaSurface.Item item = r.lua();
            Migration mg = r.migration();
            String shape = item.kind().equals("fn") || item.kind().equals("event")
                    ? "(" + String.join(", ", item.args()) + ")" + (item.rets().isEmpty() ? "" : " → " + String.join(", ", item.rets()))
                    : "";
            String target = r.target() == null ? "—" : "`" + r.target() + "`";
            String note = mg.reason() == null ? "" : mg.reason();
            if (mg.alternative() != null && !mg.alternative().isBlank()) note += (note.isEmpty() ? "" : "。") + "代わり: " + mg.alternative();
            sb.append("| `").append(item.kind()).append(":").append(item.name()).append("` | ").append(cell(shape)).append(" | ")
                    .append(item.feature().isEmpty() ? "" : "`" + item.feature() + "`").append(" | ")
                    .append(mg.status().label()).append(" | ").append(target).append(" | ").append(cell(note)).append(" | ")
                    .append(verifiedBy(r)).append(" |\n");
        }
        return sb.toString();
    }

    private static String cell(String text) {
        return text.replace("|", "\\|").replace("\n", " ");
    }

    // ==========================================
    // 検証
    // ==========================================

    /**
     * 台帳の検証（起動時の {@code DeclarationLedger} と試験）。宣言の型が読めること、日英の説明、移行元が実在すること、
     * 同等とした項目の形が Lua と合うこと、1 つの Lua の項目を 2 か所で分類していないこと、Lunex 本体の Lua の項目に未分類がないこと。
     * アドオンの未分類は {@link #warnings()} に出す（起動は止めない）。
     */
    public List<String> validate() {
        List<String> problems = new ArrayList<>(buildProblems);
        for (HostKind h : HostKind.values()) {
            try {
                fullDeclarations(h);
            } catch (IllegalArgumentException e) {
                problems.add("script: " + h.id() + " の宣言を作れない: " + e.getMessage());
                return problems;
            }
        }
        for (Entry e : entries) {
            if (!e.doc().isComplete()) problems.add("script: " + e.source() + " " + e.qualified() + " の説明（日英）がそろっていない");
            for (Origin o : e.origins()) {
                LuaSurface.Item item = lua.get(o.lua());
                if (item == null) {
                    problems.add("script: " + e.source() + " " + e.qualified() + " の移行元 " + o.lua() + " がない");
                    continue;
                }
                if (hostFor(item, e.hosts()) == null) problems.add("script: " + o.lua() + " の移行先 " + e.qualified() + " は " + item.vm() + " に対応するホストにない");
                if (o.status() == Status.SAME && !e.derived()) {
                    String why = sameShape(item, e);
                    if (why != null) problems.add("script: " + o.lua() + " を同等としたが形が違う（" + why + "）");
                }
            }
        }
        for (Module m : modules) {
            for (Migration mg : m.spec().migrations()) {
                LuaSurface.Item item = lua.get(mg.lua());
                if (item == null) {
                    problems.add("script: " + m.id() + " の移行元 " + mg.lua() + " がない");
                } else if (mg.target() != null && !mg.target().isBlank() && hostHaving(item, mg.target()) == null) {
                    problems.add("script: " + mg.lua() + " の移行先 " + mg.target() + " がない");
                }
            }
        }
        for (Map.Entry<String, List<Row>> e : classify().entrySet()) {
            if (e.getValue().size() > 1) {
                problems.add("script: " + e.getKey() + " を 2 か所で分類している（" + e.getValue().stream().map(Row::source).toList() + "）");
            }
        }
        for (Row r : migration()) {
            if (!r.classified() && r.lua().isLunex()) problems.add("script: Lua の項目 " + r.lua().key() + " が未分類" + why(r.lua()));
        }
        return problems;
    }

    /** アドオンの未分類の Lua の項目（起動時に警告する。PL-3 の決定: アドオンは自分の宣言で移行先を書く）。 */
    public List<String> warnings() {
        List<String> out = new ArrayList<>();
        List<Row> rows;
        try {
            rows = migration();
        } catch (IllegalArgumentException e) {
            return out; // 宣言を作れないことは validate が報告する
        }
        for (Row r : rows) {
            if (!r.classified() && !r.lua().isLunex()) out.add("script: アドオン " + r.lua().namespace() + " の Lua の項目 " + r.lua().key() + " が未分類" + why(r.lua()));
        }
        return out;
    }

    private String why(LuaSurface.Item item) {
        if (item.kind().equals("fn") && item.vm().equals("entity") && item.name().startsWith("bt.")) {
            String reason = underivable.get(item.name());
            if (reason != null) return "（" + reason + "）";
        }
        return "";
    }

    /** 同等と言えるか。言えなければ理由（言えれば null）。 */
    private String sameShape(LuaSurface.Item item, Entry e) {
        Declarations d = fullDeclarations(hostFor(item, e.hosts()));
        String luaName = item.name().substring(item.name().lastIndexOf('.') + 1);
        switch (item.kind()) {
            case "event" -> {
                if (e.kind() != Kind.EVENT) return "イベントではない";
                if (!luaName.equals(e.name())) return "名前 " + luaName + " → " + e.name();
                Type.Function on = (Type.Function) resolve(d, e.signature());
                Type.Function handler = (Type.Function) on.params().get(1).type();
                if (handler.params().size() != item.args().size()) return "値の数 " + item.args().size() + " → " + handler.params().size();
                for (int i = 0; i < item.args().size(); i++) {
                    if (!compatible(item.args().get(i), handler.params().get(i).type())) return "値 " + item.args().get(i) + " → " + Types.display(handler.params().get(i).type());
                }
                return null;
            }
            case "const", "global" -> {
                if (!luaName.equals(e.name())) return "名前 " + luaName + " → " + e.name();
                if (item.kind().equals("const")) {
                    Type t = resolve(d, e.signature());
                    if (!compatible(item.rets().get(0), t)) return "型 " + item.rets().get(0) + " → " + Types.display(t);
                }
                return null;
            }
            default -> {
                if (!luaName.equals(e.name())) return "名前 " + luaName + " → " + e.name();
                Type t = resolve(d, e.signature());
                if (!(t instanceof Type.Function f)) return "関数ではない";
                int n = item.args().size();
                if (n < f.requiredCount() || n > f.params().size() || f.hasRest()) return "引数の数 " + n + " → " + Types.display(f);
                for (int i = 0; i < n; i++) {
                    if (!compatible(item.args().get(i), f.params().get(i).type())) return "引数 " + item.args().get(i) + " → " + Types.display(f.params().get(i).type());
                }
                if (f.result() instanceof Type.Task) return "戻り値が Task になる";
                if (item.rets().isEmpty()) return f.result() == Types.VOID ? null : "戻り値がなかった";
                if (item.rets().size() > 1) return "戻り値が " + item.rets().size() + " 個";
                if (f.result() == Types.VOID) return "戻り値がなくなる";
                return compatible(item.rets().get(0), f.result()) ? null : "戻り値 " + item.rets().get(0) + " → " + Types.display(f.result());
            }
        }
    }

    /** Lua の型名（{@code "num:x"} の型の部分）と Lunex Script の型が同じ値を表すか。 */
    static boolean compatible(String legacy, Type t) {
        String code = legacy.contains(":") ? legacy.substring(0, legacy.indexOf(':')) : "str";
        Type base = Types.nonNull(t);
        return switch (code.toLowerCase(Locale.ROOT)) {
            case "num" -> base == Types.INT || base == Types.DOUBLE;
            case "str" -> base == Types.STRING || base instanceof Type.StringLiteral;
            case "bool" -> base == Types.BOOL;
            case "table" -> base instanceof Type.Array || base instanceof Type.Obj || base instanceof Type.MapOf || base == Types.JSON;
            default -> true; // any・val
        };
    }
}
