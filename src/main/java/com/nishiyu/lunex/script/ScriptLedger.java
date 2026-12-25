package com.nishiyu.lunex.script;

import com.nishiyu.lunex.bio.entity.bt.BtNodeSpec;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.decl.BlockForm;
import com.nishiyu.lunex.script.lang.decl.Doc;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.decl.Param;
import com.nishiyu.lunex.script.lang.decl.Permission;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec.EventDecl;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec.Member;
import com.nishiyu.lunex.script.lang.decl.ScriptModuleSpec.TypeDecl;
import com.nishiyu.lunex.script.lang.decl.StandardBlocks;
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
 * Lunex Script の型付き台帳（PL-3。DESIGN_PLAN.md B §7）。レジストリ {@code lunex:script_module} の宣言と BT のノード台帳から、
 * ホストごとの型の宣言（{@link Declarations}）・補完と説明（{@link #catalog}）・関数の結び付け（{@link #natives}）を作る。
 * どれも同じ宣言から作るので、候補・呼び出し・説明が食い違わない。
 *
 * <p><b>BT のノードからの導出</b>（アドオンの葉も同じ規則。宣言を二重に書かない。名前は C# の PascalCase。PC-3）:
 * <ul>
 *   <li>組み立て・修飾（{@code bt.sequence} など）は {@code Node Bt.<PascalCase>(引数…, 子)}。子は組み立てなら {@code params Node[] children}、
 *       修飾なら {@code Node child}。省ける引数は、後ろから省いた呼び方を足す（{@code Bt.Loop(child)}・{@code Bt.Loop(3, child)}）。</li>
 *   <li>条件の葉は {@code observe bool Mob.<PascalCase>(…)}、行動の葉は {@code Act Mob.<PascalCase>(…)}。記憶から読むキーの引数は値の引数
 *       （{@code target}。エンティティは {@code Entity}、ブロックは {@code Pos}、どちらでもよいものは両方の呼び方）になる。省ける引数は
 *       必須の引数の後ろに既定値付きで並べる（C# の省略可能な引数。名前付き引数で途中だけ渡せる）。ノード {@code bt.action.move_to} →
 *       {@code mob.MoveTo(enemy, speed: 1.2)}。引数の名前は camelCase。</li>
 *   <li>記憶へ書く葉と、何でも読む葉（{@code ANY}）は導けない。宣言で書き表して {@code coversNodes} に載せる（本体のノードで載せていなければ検証の誤り）。</li>
 * </ul>
 *
 * <p><b>名前の規則</b>（PC-3。{@link #validate} が確かめる）: 型・入れ物・関数・項目・イベント・値の型の項目は PascalCase、引数は camelCase。
 * 値の型の中に無名の形（{@code { … }}）を書かない（名前の付いた値の型にする。スクリプトが {@code new} で作れるように）。
 */
public final class ScriptLedger {

    /** 登録された宣言 1 つ。 */
    public record Module(ResourceLocation id, ScriptModuleSpec spec) {
    }

    /** 登録された BT のノード 1 つ。 */
    public record Node(ResourceLocation id, BtNodeSpec spec) {
    }

    /** 宣言を作る条件: ホストと、コンピューターの機能・権限。 */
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

    /** 項目の種類。{@code ENUM} は enum の型（PC-6a）、{@code CONSTANT} はその項目（{@code Direction.Up}。owner が enum の名前）。 */
    public enum Kind {
        TYPE, NAMESPACE, FUNCTION, PROPERTY, EVENT, ENUM, CONSTANT
    }

    /**
     * 台帳の 1 項目（宣言したもの、または BT のノードから導いたもの）。{@code qualified} は {@code Http.Get}・{@code Mob.Hurt}・
     * {@code Entity}。{@code signature} は宣言の型（型なら別名の中身か親の型、イベントならハンドラーの型）。{@code block} はブロックの
     * ラベルと形（PK-0。ラベルがないか、誤りがあれば null。誤りは {@link #validate} が出す）。
     */
    public record Entry(String source, Set<HostKind> hosts, String feature, Permission permission, Kind kind,
                        String owner, String name, String signature, Doc doc, boolean derived, BlockForm block) {
        public String qualified() {
            return switch (kind) {
                case TYPE, NAMESPACE, ENUM -> name;
                default -> owner == null ? name : owner + "." + name;
            };
        }

        boolean appliesTo(Context ctx) {
            return hosts.contains(ctx.host())
                    && (feature.isEmpty() || ctx.features().contains(feature))
                    && (permission == null || ctx.permissions().contains(permission));
        }
    }

    private final List<Module> modules;
    private final List<Node> nodes;
    private final List<Entry> entries = new ArrayList<>();
    /** BT のノードのうち、導けず宣言でも書き表していないもの（ノードの名前 → 理由）。 */
    private final Map<String, String> underivable = new LinkedHashMap<>();
    /** イベントの受け取る値の名前（{@code 宣言元|Mob.Hurt} → {@code [amount, source, attacker]}。ブロックのひな形に使う）。 */
    private final Map<String, List<String>> eventParamNames = new java.util.HashMap<>();
    /** ラベルの誤り（多重定義で同じ文が重ならないように集合で持つ）。 */
    private final Set<String> blockProblems = new LinkedHashSet<>();
    /** ラベルのない Lunex 本体の項目（PK-1 から誤り。アドオンの項目は数えない）。 */
    private final Set<String> unlabeled = new LinkedHashSet<>();
    /** モジュールが持つ実装（{@code ホスト|入れ物.名前}）。 */
    private final Map<String, Natives.Function> implementations = new java.util.HashMap<>();
    private final Map<HostKind, Declarations> fullDeclarations = new java.util.EnumMap<>(HostKind.class);
    private ScriptLedger(List<Module> modules, List<Node> nodes) {
        this.modules = List.copyOf(modules);
        this.nodes = nodes.stream().sorted(Comparator.comparing(n -> n.spec().qualifiedName())).toList();
        collect();
    }

    public static ScriptLedger of(List<Module> modules, List<Node> nodes) {
        return new ScriptLedger(modules, nodes);
    }

    /** レジストリ（{@code lunex:script_module}・{@code lunex:bt_node}）から作る。 */
    public static ScriptLedger fromRegistries() {
        List<Module> modules = new ArrayList<>();
        for (var e : ModRegistries.SCRIPT_MODULE_REGISTRY.entrySet()) modules.add(new Module(e.getKey().location(), e.getValue()));
        // レジストリの並びは実行ごとに変わりうるので ID の順にする（型の宣言は順序に依らず解く）
        modules.sort(Comparator.comparing(m -> m.id().toString()));
        List<Node> nodes = new ArrayList<>();
        for (var e : ModRegistries.BT_NODE_REGISTRY.entrySet()) nodes.add(new Node(e.getKey().location(), e.getValue()));
        return of(modules, nodes);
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
                        t.alias() != null ? t.alias() : (t.supertype() == null ? "" : ": " + t.supertype()), t.doc(), false, null));
            }
            for (ScriptModuleSpec.EnumDecl en : s.enums()) {
                entries.add(new Entry(src, s.hosts(), s.requiredFeature(), s.permission(), Kind.ENUM, null, en.name(),
                        "enum { " + String.join(", ", en.names()) + " }", en.doc(), false, null));
                for (ScriptModuleSpec.EnumConstant c : en.constants()) {
                    entries.add(new Entry(src, s.hosts(), s.requiredFeature(), s.permission(), Kind.CONSTANT, en.name(), c.name(), en.name(),
                            c.doc() == null ? Doc.EMPTY : c.doc(), false, member(src, en.name() + "." + c.name(), c.block(), en.name())));
                }
            }
            for (String ns : s.namespaces()) {
                entries.add(new Entry(src, s.hosts(), s.requiredFeature(), s.permission(), Kind.NAMESPACE, null, ns, "", s.doc(), false, null));
            }
            for (Member mem : s.members()) {
                entries.add(new Entry(src, s.hosts(), s.requiredFeature(), s.permission(), isFunctionSignature(mem.signature()) ? Kind.FUNCTION : Kind.PROPERTY,
                        mem.owner(), mem.name(), mem.signature(), mem.doc() == null ? Doc.EMPTY : mem.doc(), false,
                        member(src, mem.qualified(), mem.block(), mem.signature())));
            }
            for (EventDecl ev : s.events()) {
                Entry entry = new Entry(src, s.hosts(), s.requiredFeature(), s.permission(), Kind.EVENT, ev.owner(), ev.name(), ev.signature(),
                        ev.doc() == null ? Doc.EMPTY : ev.doc(), false,
                        block(src, ev.qualified(), ev.block(), out -> BlockForm.ofEvent(ev.block(), ev.paramTypes(), ev.paramNames(), out)));
                entries.add(entry);
                eventParamNames.put(src + "|" + entry.qualified(), List.copyOf(ev.paramNames()));
            }
            claimed.addAll(s.coveredNodes());
            for (var impl : s.implementations().entrySet()) {
                for (HostKind h : s.hosts()) implementations.putIfAbsent(h + "|" + impl.getKey(), impl.getValue());
            }
        }
        for (Node n : nodes) {
            if (claimed.contains(n.spec().qualifiedName())) {
                if (n.spec().block() != null) {
                    blockProblems.add("script: " + n.id() + " のラベルは使われない（coversNodes に載っている。ラベルは書き表した宣言に書く）");
                }
                continue;
            }
            try {
                entries.addAll(derive(n));
            } catch (Underivable u) {
                underivable.put(n.spec().qualifiedName(), u.getMessage());
            }
        }
    }

    /** ラベルの形を作り、誤りを {@link #blockProblems} に集める。ラベルがなければ null。 */
    private BlockForm block(String source, String qualified, Doc label, java.util.function.Function<List<String>, BlockForm> build) {
        if (label == null) {
            if (source.startsWith(com.nishiyu.lunex.Lunex.MODID + ":")) unlabeled.add("script: " + source + " " + qualified + " にブロックのラベル（日英）がない");
            return null;
        }
        List<String> problems = new ArrayList<>();
        BlockForm form = build.apply(problems);
        for (String p : problems) blockProblems.add("script: " + source + " " + qualified + " のラベル" + p);
        return form;
    }

    private BlockForm member(String source, String qualified, Doc label, String signature) {
        return block(source, qualified, label, out -> BlockForm.ofMember(label, signature, out));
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

    private List<Entry> derive(Node n) throws Underivable {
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
            // 子は既定値を持てない引数の後ろに来るので、省ける引数は後ろから省いた呼び方（多重定義）にする
            List<String> signatures = new ArrayList<>();
            Map<String, String> defaults = new LinkedHashMap<>();
            for (int keep = firstOptionalSuffix; keep <= params.size(); keep++) {
                List<String> parts = new ArrayList<>();
                for (int i = 0; i < keep; i++) parts.add(params.get(i).type() + " " + camel(params.get(i).name()));
                if (children != null) parts.add(children);
                signatures.add("Node (" + String.join(", ", parts) + ")");
                if (keep < params.size()) defaults.put(camel(params.get(keep).name()), params.get(keep).defaultLiteral());
            }
            // ラベルはすべての引数を持つ呼び方で書き、どの呼び方でも同じものを使う
            String name = pascal(spec.name());
            for (String signature : signatures) {
                out.add(new Entry(src, ai, "", null, Kind.FUNCTION, "Bt", name, signature, spec.doc(), true,
                        block(src, "Bt." + name, spec.block(),
                                problems -> BlockForm.ofOverload(spec.block(), signature, signatures.get(signatures.size() - 1), defaults, problems))));
            }
            return out;
        }
        // 葉: 必須の引数（宣言の順）→ 省ける引数（既定値付き、宣言の順）
        List<String> required = new ArrayList<>();
        List<String> optional = new ArrayList<>();
        int targetIndex = -1;
        boolean keyNamed = false;
        for (Param p : spec.params().params()) {
            BtNodeSpec.KeyUse k = keys.get(p.name());
            String name = k != null && !keyNamed ? "target" : camel(p.name());
            if (k != null) {
                keyNamed = true;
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
                // 記憶から読む値は、省けば記憶のキーの既定値から読む（null で表す）
                if (p.isRequired()) required.add(type + " " + name);
                else optional.add(type + "? " + name + " = null");
            } else if (p.isRequired()) {
                required.add(p.type() + " " + name);
            } else {
                optional.add(p.type() + " " + name + " = " + literal(p));
            }
        }
        List<String> all = new ArrayList<>(required);
        all.addAll(optional);
        boolean condition = spec.kind() == BtNodeSpec.Kind.CONDITION;
        String result = condition ? "observe bool" : "Act";
        List<String> variants = new ArrayList<>();
        if (targetIndex >= 0) {
            for (String t : List.of("Entity", "Pos")) {
                List<String> parts = new ArrayList<>(all);
                parts.set(targetIndex, parts.get(targetIndex).replace("@target", t));
                variants.add(result + " (" + String.join(", ", parts) + ")");
            }
        } else {
            variants.add(result + " (" + String.join(", ", all) + ")");
        }
        for (String variant : variants) {
            out.add(new Entry(src, ai, "", null, Kind.FUNCTION, "Mob", pascal(spec.name()), variant, spec.doc(), true,
                    member(src, "Mob." + pascal(spec.name()), spec.block(), variant)));
        }
        return out;
    }

    /** 省ける引数の既定値の書き方（{@code 1.0}・{@code 16}・{@code true}・{@code "minecraft:stone"}）。 */
    private static String literal(Param p) throws Underivable {
        Object v = p.defaultValue();
        return switch (v) {
            case Boolean b -> b.toString();
            case Integer i when p.type().equals(Param.DOUBLE) -> i + ".0";
            case Integer i -> i.toString();
            case Double d -> {
                if (d.isNaN() || d.isInfinite()) throw new Underivable("既定値 " + d + " を書き表せない");
                String t = Double.toString(d);
                yield t.contains("E") ? new java.math.BigDecimal(d).toPlainString() : t;
            }
            case Number num -> num.toString();
            case String str -> com.nishiyu.lunex.script.lang.syntax.Formatter.quote(str);
            default -> throw new Underivable("既定値 " + v + " を書き表せない");
        };
    }

    /** {@code move_to} → {@code moveTo}（引数の名前）。 */
    static String camel(String snake) {
        String p = pascal(snake);
        return p.isEmpty() ? p : Character.toLowerCase(p.charAt(0)) + p.substring(1);
    }

    /** {@code move_to} → {@code MoveTo}（関数の名前）。 */
    static String pascal(String snake) {
        StringBuilder sb = new StringBuilder();
        boolean up = true;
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
     * ホストの型の宣言（標準の名前・台帳の名前・入口の形）。AI のホストは {@code await} を使わないので {@code Wait} を外す
     * （AI の入口・条件・購読は同期の呼び出しで動く。§5.3）。
     */
    public Declarations declarations(Context ctx) {
        Declarations.Builder b = Declarations.standard();
        if (ctx.host() == HostKind.AI) b.removeGlobal("Wait");
        List<Entry> applicable = entries.stream().filter(e -> e.appliesTo(ctx)).toList();
        // enum（PC-6a）が先（ほかの型・関数の形に書ける）。項目の値は宣言の順に 0, 1, 2 …
        Set<String> enums = new java.util.HashSet<>();
        for (Entry e : applicable) {
            if (e.kind() != Kind.ENUM || !enums.add(e.name())) continue;
            List<String> names = new ArrayList<>();
            for (Entry c : applicable) {
                if (c.kind() == Kind.CONSTANT && c.source().equals(e.source()) && e.name().equals(c.owner())) names.add(c.name());
            }
            b.enumType(e.name(), names);
        }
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
                    case EVENT -> b.event(e.owner(), e.name(), e.signature());
                    default -> {
                    }
                }
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(e.source() + " " + e.qualified() + ": " + ex.getMessage(), ex);
            }
        }
        b.entry(ctx.host().entry(), ctx.host().baseClass());
        if (ctx.host() == HostKind.AI) b.shared();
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
     * {@code block} はブロックのラベルと形（PK-0。なければ null）。
     */
    public record CatalogEntry(Kind kind, String qualified, String signature, Doc doc, String source, List<String> paramNames, BlockForm block) {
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
                case TYPE -> isAlias(e) && decls.namedTypes().get(e.name()) instanceof Type.Obj o ? Types.displayFields(o)
                        : isAlias(e) ? Types.display(decls.namedTypes().get(e.name())) : e.signature();
                case NAMESPACE -> "";
                case ENUM -> e.signature();
                default -> {
                    resolve(decls, e.signature()); // ホストの型の名前で読めることを確かめる
                    yield e.signature(); // 引数の名前と既定値を残すため、宣言の書き方のまま見せる
                }
            };
            List<String> names = e.kind() == Kind.EVENT ? eventParamNames.getOrDefault(e.source() + "|" + e.qualified(), List.of()) : List.of();
            out.add(new CatalogEntry(e.kind(), e.qualified(), sig, e.doc(), e.source(), names, e.block()));
        }
        return out;
    }

    /** ホストで使える API のラベル（{@code 入れ物.名前} → 呼び方ごとの形。標準ライブラリを含む。PK-1）。宣言と同じ条件で選ぶ。 */
    public Map<String, List<BlockForm>> blockForms(Context ctx) {
        Map<String, List<BlockForm>> out = new LinkedHashMap<>(StandardBlocks.FORMS);
        for (Entry e : entries) {
            if (e.block() == null || !e.appliesTo(ctx)) continue;
            List<BlockForm> forms = new ArrayList<>(out.getOrDefault(e.qualified(), List.of()));
            forms.add(e.block());
            out.put(e.qualified(), List.copyOf(forms));
        }
        return java.util.Collections.unmodifiableMap(out);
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
            // enum の項目は値（定数）で、関数の結び付けは要らない
            if (e.kind() == Kind.TYPE || e.kind() == Kind.NAMESPACE || e.kind() == Kind.ENUM || e.kind() == Kind.CONSTANT
                    || !done.add(key)) continue;
            Natives.Function fn = binder == null ? null : binder.bind(key);
            if (fn == null) fn = implementations.get(ctx.host() + "|" + key);
            if (fn == null) fn = unconnected(key);
            if (e.kind() == Kind.EVENT) {
                b.subscription(owner, fn);
                // -= の処理（なければ NativeCall.subscribe で購読するホスト向けの既定の処理）
                String offKey = (owner == null ? "" : owner) + ".off";
                Natives.Function off = binder == null ? null : binder.bind(offKey);
                if (off == null) off = implementations.get(ctx.host() + "|" + offKey);
                if (off != null) b.unsubscription(owner, off);
            } else if (owner == null) b.global(member, fn);
            else if (e.kind() == Kind.PROPERTY) b.property(owner, member, fn);
            else b.function(owner, member, fn);
        }
        return b.build();
    }

    /** 宣言に名前があるか（{@code Http.Get}・{@code Mob.MoveTo}・{@code Wait}。試験が使う）。 */
    static boolean exists(Declarations d, String name) {
        int dot = name.indexOf('.');
        if (dot < 0) return d.globals().containsKey(name) || d.namedTypes().containsKey(name);
        String owner = name.substring(0, dot);
        String member = name.substring(dot + 1);
        if (d.namedTypes().get(owner) instanceof Type.EnumType en) return en.members().containsKey(member);
        Type t = d.globals().get(owner);
        if (!(t instanceof Type.Opaque)) t = d.namedTypes().get(owner);
        return t instanceof Type.Opaque o && o.member(member) != null;
    }

    // ==========================================
    // 検証
    // ==========================================

    /**
     * 台帳の検証（起動時の {@code DeclarationLedger} と試験）。宣言の型が読めること、日英の説明、ブロックのラベルの書式（書いてあれば）、
     * Lunex 本体の項目がすべてラベルを持つこと（PK-1。アドオンには求めない）、
     * Lunex 本体の BT のノードがすべて導けるか宣言で書き表されていること（{@link ScriptModuleSpec#coveredNodes}）。
     * アドオンのノードで導けないものは {@link #warnings()} に出す（起動は止めない）。
     */
    public List<String> validate() {
        List<String> problems = new ArrayList<>(blockProblems);
        problems.addAll(unlabeled);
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
            problems.addAll(naming(e));
        }
        Set<String> nodeNames = new java.util.HashSet<>();
        for (Node n : nodes) nodeNames.add(n.spec().qualifiedName());
        for (Module m : modules) {
            for (String covered : m.spec().coveredNodes()) {
                if (!nodeNames.contains(covered)) problems.add("script: " + m.id() + " が書き表すノード " + covered + " がない");
            }
        }
        for (Node n : nodes) {
            String reason = underivable.get(n.spec().qualifiedName());
            if (reason != null && n.id().getNamespace().equals(com.nishiyu.lunex.Lunex.MODID)) {
                problems.add("script: BT のノード " + n.spec().qualifiedName() + " を導けない（" + reason + "）。宣言で書き表して coversNodes に載せる");
            }
        }
        return problems;
    }

    /**
     * 名前の規則（PC-3）: 型・入れ物・関数・項目・イベント・値の型の項目は PascalCase、引数とイベントの受け取る値は camelCase。
     * 値の型の中・関数の形の中に無名の形 {@code { … }} を書かない（名前の付いた値の型にする）。
     */
    static List<String> naming(Entry e) {
        List<String> out = new ArrayList<>();
        String where = "script: " + e.source() + " " + e.qualified();
        if (!isPascal(e.name())) {
            out.add(where + " の名前は PascalCase で書く（C# の命名規則。例: " + suggestPascal(e.name()) + "）");
        }
        if (e.owner() != null && !isPascal(e.owner())) out.add(where + " の入れ物・型の名前は PascalCase で書く");
        String sig = e.signature();
        switch (e.kind()) {
            case TYPE -> {
                if (isAlias(e)) {
                    String body = sig.trim();
                    if (!body.startsWith("{")) break;
                    for (String field : recordFields(body)) {
                        if (!isPascal(field)) out.add(where + " の項目 " + field + " は PascalCase で書く（例: " + suggestPascal(field) + "）");
                    }
                    if (body.substring(1).contains("{")) out.add(where + " の中に無名の形 { … } がある（名前の付いた値の型にする）");
                }
            }
            case FUNCTION, PROPERTY -> {
                if (sig.contains("{")) out.add(where + " の形に無名の形 { … } がある（名前の付いた値の型にする）");
                for (String param : paramNames(sig)) {
                    if (!isCamel(param)) out.add(where + " の引数 " + param + " は camelCase で書く");
                }
            }
            default -> {
            }
        }
        return out;
    }

    /** {@code MoveTo}・{@code Ok}・{@code X}（英大文字で始まり、_ を含まない）。 */
    static boolean isPascal(String name) {
        return !name.isEmpty() && Character.isUpperCase(name.charAt(0)) && name.chars().allMatch(Character::isLetterOrDigit);
    }

    /** {@code targetIp}（英小文字で始まり、_ を含まない）。 */
    static boolean isCamel(String name) {
        return !name.isEmpty() && Character.isLowerCase(name.charAt(0)) && name.chars().allMatch(Character::isLetterOrDigit);
    }

    private static String suggestPascal(String name) {
        if (name.equals(name.toUpperCase(Locale.ROOT)) && name.length() > 1) {
            return pascal(name.toLowerCase(Locale.ROOT));
        }
        return pascal(name.replace('.', '_'));
    }

    /** {@code { int X; int Y; }} の項目の名前。 */
    private static List<String> recordFields(String body) {
        List<String> out = new ArrayList<>();
        String inner = body.substring(1, body.lastIndexOf('}'));
        int depth = 0;
        int start = 0;
        for (int i = 0; i <= inner.length(); i++) {
            char c = i < inner.length() ? inner.charAt(i) : ';';
            if (c == '<' || c == '{' || c == '(' || c == '[') depth++;
            else if (c == '>' || c == '}' || c == ')' || c == ']') depth--;
            else if (c == ';' && depth == 0) {
                String part = inner.substring(start, i).trim();
                start = i + 1;
                if (part.isEmpty()) continue;
                out.add(part.substring(part.lastIndexOf(' ') + 1));
            }
        }
        return out;
    }

    /** 関数の形 {@code R (T a, U b = 1)} の引数の名前（項目なら空）。 */
    private static List<String> paramNames(String sig) {
        List<String> out = new ArrayList<>();
        List<Diagnostic> diags = new ArrayList<>();
        Ast.TypeNode node = Parser.parseType(sig, true, diags);
        if (node instanceof Ast.ObservedType o) node = o.inner;
        if (node instanceof Ast.FunctionSig f) {
            for (Ast.TypeMember p : f.params) out.add(p.name);
        }
        return out;
    }

    /** アドオンの BT のノードで、導けず宣言でも書き表していないもの（起動時に警告する。Lunex Script からは使えない）。 */
    public List<String> warnings() {
        List<String> out = new ArrayList<>();
        for (Node n : nodes) {
            String reason = underivable.get(n.spec().qualifiedName());
            if (reason != null && !n.id().getNamespace().equals(com.nishiyu.lunex.Lunex.MODID)) {
                out.add("script: アドオン " + n.id().getNamespace() + " の BT のノード " + n.spec().qualifiedName() + " を導けない（" + reason + "）");
            }
        }
        return out;
    }
}
