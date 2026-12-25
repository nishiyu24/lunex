package com.nishiyu.lunex.script.lang.decl;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Lunex Script の API の宣言 1 つ（レジストリ {@code lunex:script_module}。DESIGN_PLAN.md B §7.2）。
 * 型・関数・項目・イベントの形（C# 風の文字列）と説明、使えるホスト・必要な機能・権限をまとめて持つ。
 * 型の宣言（{@code Declarations}）・補完・説明・関数の結び付けは、すべてこの宣言から作る（{@code ScriptLedger}）。
 *
 * <pre>{@code
 * ScriptModuleSpec.builder(HostKind.COMPUTER).permission(Permission.NETWORK)
 *     .describe("ゲームの外への HTTP", "HTTP outside the game")
 *     .alias("HttpResponse", "{ bool Ok; int Status; string Body; string Error; }", "HTTP の応答", "An HTTP response")
 *     .namespace("Http")
 *     .function("Get", "Task<HttpResponse> (string url)").doc("GET を送る", "Sends a GET request")
 *         .block("{url} から読み込む", "get {url}")
 *     .build();
 * }</pre>
 *
 * <p>関数・項目・イベントには日英の説明（{@link Builder#doc}）を書く。台帳の検証で両方がそろっていることを確かめる。
 * ブロックのラベル（{@link Builder#block}。書式は {@link BlockLabel}）も同じ所に日英で書く。省けるが、書いたラベルは台帳の検証が確かめる。
 *
 * <p><b>名前</b>（PC-3。C# の命名規則）: 型・入れ物・関数・項目・イベント・値の型の項目は PascalCase（{@code Http.Get}・
 * {@code Mob.MoveTo}・{@code Pos.X}・{@code Tick}）、引数とイベントの受け取る値の名前は camelCase（{@code targetIp}）。
 * 台帳の検証がこの規則を確かめる。
 */
public final class ScriptModuleSpec {

    /** 型の宣言。{@code alias} があれば別名、なければ名前で区別する型（{@code supertype} はその親）。 */
    public record TypeDecl(String name, String supertype, String alias, Doc doc) {
    }

    /**
     * enum（PC-6a。C# の {@code enum}）。項目の値は宣言の順に 0, 1, 2 …。スクリプトは {@code Direction.Up} で読み、
     * ホストの関数は {@code com.nishiyu.lunex.script.lang.run.EnumValue} で受け取る（{@code name()} が項目の名前）。
     */
    public record EnumDecl(String name, List<EnumConstant> constants, Doc doc) {
        public List<String> names() {
            return constants.stream().map(EnumConstant::name).toList();
        }
    }

    /** enum の項目 1 つ。{@code doc} が null なら説明がない（台帳の検証で誤り）。{@code block} はブロックのラベル（なければ null）。 */
    public record EnumConstant(String name, Doc doc, Doc block) {
    }

    /**
     * 関数・項目 1 つ。{@code owner} は API の入れ物か型の名前で、null なら一番外側。{@code signature} は C# 風の型
     * （{@code Task<HttpResponse> (string url)}・{@code double}）。{@code doc} が null なら説明がない（台帳の検証で誤り）。
     * {@code block} はブロックのラベル（なければ null）。
     */
    public record Member(String owner, String name, String signature, Doc doc, Doc block) {
        /** {@code Http.Get}・{@code Mob.Forward}・{@code Wait}。 */
        public String qualified() {
            return owner == null ? name : owner + "." + name;
        }
    }

    /**
     * イベント 1 つ（PC-3。C# の {@code event}）。{@code owner} が null ならホストの基底クラスのイベント（{@code Tick += …}）、
     * 型の名前ならその型の値のイベント（{@code mob.Hurt += …}）。{@code params} は受け取る値（{@code Direction side, int power}）。
     * 宣言ではハンドラーの型 {@code Action<Direction, int>} になる。{@code block} はブロックのラベル（なければ null）。
     */
    public record EventDecl(String owner, String name, String params, Doc doc, Doc block) {
        /** {@code RedstoneChanged}・{@code Mob.Hurt}。 */
        public String qualified() {
            return owner == null ? name : owner + "." + name;
        }

        /** 受け取る値の型（{@code [Direction, int]}）。 */
        public List<String> paramTypes() {
            List<String> out = new ArrayList<>();
            for (String[] p : splitParams(params)) out.add(p[0]);
            return out;
        }

        /** 受け取る値の名前（{@code [side, power]}）。 */
        public List<String> paramNames() {
            List<String> out = new ArrayList<>();
            for (String[] p : splitParams(params)) out.add(p[1]);
            return out;
        }

        /** 登録できるハンドラーの型（{@code Action<Direction, int>}。受け取る値がなければ {@code Action}）。 */
        public String signature() {
            List<String> types = paramTypes();
            return types.isEmpty() ? "Action" : "Action<" + String.join(", ", types) + ">";
        }
    }

    private final Set<HostKind> hosts;
    private final String requiredFeature;
    private final Permission permission;
    private final Doc doc;
    private final List<TypeDecl> types;
    private final List<EnumDecl> enums;
    private final List<String> namespaces;
    private final List<Member> members;
    private final List<EventDecl> events;
    private final List<String> coveredNodes;
    private final java.util.Map<String, com.nishiyu.lunex.script.lang.run.Natives.Function> implementations;

    private ScriptModuleSpec(Builder b) {
        this.hosts = Collections.unmodifiableSet(EnumSet.copyOf(b.hosts));
        this.requiredFeature = b.requiredFeature;
        this.permission = b.permission;
        this.doc = b.doc;
        this.types = List.copyOf(b.types);
        this.enums = b.enums.stream().map(EnumDraft::build).toList();
        this.namespaces = List.copyOf(b.namespaces);
        this.members = b.members.stream().map(MemberDraft::build).toList();
        this.events = b.events.stream().map(EventDraft::build).toList();
        this.coveredNodes = List.copyOf(b.coveredNodes);
        java.util.Map<String, com.nishiyu.lunex.script.lang.run.Natives.Function> impl = new java.util.LinkedHashMap<>();
        for (MemberDraft m : b.members) if (m.implementation != null) impl.put((m.owner == null ? "" : m.owner) + "." + m.name, m.implementation);
        this.implementations = java.util.Collections.unmodifiableMap(impl);
    }

    /**
     * モジュールが自分で持つ関数の実装（{@link Builder#implement}。キーは {@code 入れ物.名前}、一番外側は {@code .名前}）。
     * ホストが同じ名前を実装していればホストのほうを使う。拡張 MOD はここで自分の関数をつなぐ（PL-6）。
     */
    public java.util.Map<String, com.nishiyu.lunex.script.lang.run.Natives.Function> implementations() {
        return implementations;
    }

    public Set<HostKind> hosts() {
        return hosts;
    }

    public boolean appliesTo(HostKind host) {
        return hosts.contains(host);
    }

    /** 必要なコンピューターの機能（{@code MainframeConstants} の feature）。空なら常に使える。 */
    public String requiredFeature() {
        return requiredFeature;
    }

    /** 必要な権限。null なら要らない。 */
    public Permission permission() {
        return permission;
    }

    public Doc doc() {
        return doc;
    }

    public List<TypeDecl> types() {
        return types;
    }

    /** このモジュールが作る enum（{@link Builder#enumType}）。 */
    public List<EnumDecl> enums() {
        return enums;
    }

    /** このモジュールが作る API の入れ物（{@code http}）。 */
    public List<String> namespaces() {
        return namespaces;
    }

    public List<Member> members() {
        return members;
    }

    public List<EventDecl> events() {
        return events;
    }

    /** ノード台帳から導かず、このモジュールの宣言で書き表す BT のノードの名前（{@code bt.guard}）。 */
    public List<String> coveredNodes() {
        return coveredNodes;
    }

    public static Builder builder(HostKind first, HostKind... rest) {
        return new Builder(EnumSet.of(first, rest));
    }

    // ==========================================
    // 組み立て
    // ==========================================

    private static final class MemberDraft {
        final String owner;
        final String name;
        final String signature;
        Doc doc;
        Doc block;
        com.nishiyu.lunex.script.lang.run.Natives.Function implementation;

        MemberDraft(String owner, String name, String signature) {
            this.owner = owner;
            this.name = name;
            this.signature = signature;
        }

        Member build() {
            return new Member(owner, name, signature, doc, block);
        }
    }

    private static final class EnumDraft {
        final String name;
        final Doc doc;
        final List<ConstantDraft> constants = new ArrayList<>();

        EnumDraft(String name, Doc doc) {
            this.name = name;
            this.doc = doc;
        }

        EnumDecl build() {
            return new EnumDecl(name, constants.stream().map(c -> new EnumConstant(c.name, c.doc, c.block)).toList(), doc);
        }
    }

    private static final class ConstantDraft {
        final String name;
        Doc doc;
        Doc block;

        ConstantDraft(String name) {
            this.name = name;
        }
    }

    private static final class EventDraft {
        final String owner;
        final String name;
        final String params;
        Doc doc;
        Doc block;

        EventDraft(String owner, String name, String params) {
            this.owner = owner;
            this.name = name;
            this.params = params;
        }

        EventDecl build() {
            return new EventDecl(owner, name, params, doc, block);
        }
    }

    public static final class Builder {
        private final Set<HostKind> hosts;
        private String requiredFeature = "";
        private Permission permission;
        private Doc doc = Doc.EMPTY;
        private final List<TypeDecl> types = new ArrayList<>();
        private final List<EnumDraft> enums = new ArrayList<>();
        private EnumDraft currentEnum;
        private final List<String> namespaces = new ArrayList<>();
        private final List<MemberDraft> members = new ArrayList<>();
        private final List<EventDraft> events = new ArrayList<>();
        private final List<String> coveredNodes = new ArrayList<>();
        /** {@link #function} の入れ物（null なら一番外側）。 */
        private String current;
        /** {@link #doc} を付ける先。 */
        private Object last;

        private Builder(Set<HostKind> hosts) {
            this.hosts = hosts;
        }

        /** 必要なコンピューターの機能。満たさないコンピューターでは、このモジュールの名前が宣言に現れない。 */
        public Builder requires(String feature) {
            this.requiredFeature = Objects.requireNonNull(feature);
            return this;
        }

        public Builder permission(Permission permission) {
            this.permission = Objects.requireNonNull(permission);
            return this;
        }

        public Builder describe(String ja, String en) {
            this.doc = Doc.of(ja, en);
            return this;
        }

        /** 名前で区別する型（{@code Entity}）。{@code supertype} を渡すと、その型の値としても使える。 */
        public Builder opaque(String name, String supertype, String ja, String en) {
            types.add(new TypeDecl(name, supertype, null, Doc.of(ja, en)));
            last = null;
            return this;
        }

        public Builder opaque(String name, String ja, String en) {
            return opaque(name, null, ja, en);
        }

        /**
         * 値の型（{@code alias("Pos", "{ int X; int Y; int Z; }")}。C# の位置指定のレコード）。スクリプトは {@code new Pos(1, 2, 3)}
         * で作れる。項目は PascalCase で書く。
         */
        public Builder alias(String name, String type, String ja, String en) {
            types.add(new TypeDecl(name, null, Objects.requireNonNull(type), Doc.of(ja, en)));
            last = null;
            return this;
        }

        /**
         * enum（PC-6a）。続く {@link #constant} がその項目になる（値は宣言の順に 0, 1, 2 …）。
         * <pre>{@code .enumType("Direction", "方向", "A direction").constant("Up").doc("上", "Up") …}</pre>
         */
        public Builder enumType(String name, String ja, String en) {
            currentEnum = new EnumDraft(Objects.requireNonNull(name), Doc.of(ja, en));
            enums.add(currentEnum);
            last = null;
            return this;
        }

        /** 直前の {@link #enumType} の項目。 */
        public Builder constant(String name) {
            if (currentEnum == null) throw new IllegalStateException("項目を足す enum がない");
            ConstantDraft c = new ConstantDraft(Objects.requireNonNull(name));
            currentEnum.constants.add(c);
            last = c;
            return this;
        }

        /** API の入れ物を作り、続く {@link #function}・{@link #property} の入れ物にする。 */
        public Builder namespace(String name) {
            namespaces.add(name);
            current = name;
            last = null;
            return this;
        }

        /** 続く {@link #function} を一番外側の名前にする。 */
        public Builder topLevel() {
            current = null;
            last = null;
            return this;
        }

        /** 今の入れ物（{@link #namespace}）の関数。入れ物がなければ一番外側の関数。 */
        public Builder function(String name, String signature) {
            return member(current, name, signature);
        }

        /** 今の入れ物の項目（値の読み取り。{@code Math.PI} のような定数も）。 */
        public Builder property(String name, String type) {
            return member(current, name, type);
        }

        /** 型（{@code Mob}）か入れ物の関数・項目。{@code owner} が null なら一番外側。 */
        public Builder member(String owner, String name, String signature) {
            MemberDraft m = new MemberDraft(owner, name, Objects.requireNonNull(signature));
            members.add(m);
            last = m;
            return this;
        }

        /**
         * ホストの基底クラスのイベント（{@code Tick += () => { … };}）。{@code params} は受け取る値（{@code "Direction side, int power"}、
         * なければ空）。
         */
        public Builder event(String name, String params) {
            return event(null, name, params);
        }

        /** 型の値のイベント（{@code mob.Hurt += (amount, source, attacker) => { … };}）。 */
        public Builder event(String owner, String name, String params) {
            EventDraft e = new EventDraft(owner, name, params == null ? "" : params);
            splitParams(e.params);
            events.add(e);
            last = e;
            return this;
        }

        /**
         * 直前の関数・項目の実装（拡張 MOD 用）。所有スレッド（サーバーの主スレッド）で呼ばれる。ホストは
         * {@code c.instance().host()} で分かる（コンピューターなら {@code com.nishiyu.lunex.script.computer.ComputerHost}）。
         */
        public Builder implement(com.nishiyu.lunex.script.lang.run.Natives.Function fn) {
            if (!(last instanceof MemberDraft m)) throw new IllegalStateException("実装を付ける関数・項目がない");
            m.implementation = Objects.requireNonNull(fn);
            return this;
        }

        /** 直前の関数・項目・イベントの説明。 */
        public Builder doc(String ja, String en) {
            Doc d = Doc.of(ja, en);
            switch (last) {
                case MemberDraft m -> m.doc = d;
                case EventDraft e -> e.doc = d;
                case ConstantDraft c -> c.doc = d;
                case null, default -> throw new IllegalStateException("doc を付ける関数・イベントがない");
            }
            return this;
        }

        /**
         * 直前の関数・項目・イベント・enum の項目を、ブロックで見せるときのラベル（PK-0。書式は {@link BlockLabel}）。必須の引数は
         * {@code {名前}} で 1 度ずつ差し込む。省ける引数とイベントの値は、書いても書かなくてもよい。差し込む引数は日英でそろえる。
         */
        public Builder block(String ja, String en) {
            Doc label = Doc.of(ja, en);
            switch (last) {
                case MemberDraft m -> m.block = label;
                case EventDraft e -> e.block = label;
                case ConstantDraft c -> c.block = label;
                case null, default -> throw new IllegalStateException("block を付ける関数・イベントがない");
            }
            return this;
        }

        /** これらの BT のノード（{@code bt.cond.has}）は導かない。このモジュールの宣言で書き表すか、Lunex Script には出さない。 */
        public Builder coversNodes(String... nodeNames) {
            coveredNodes.addAll(Arrays.asList(nodeNames));
            return this;
        }

        public ScriptModuleSpec build() {
            return new ScriptModuleSpec(this);
        }
    }

    /** {@code "Direction side, Dictionary<string, int> data"} を {@code [[Direction, side], [Dictionary<string, int>, data]]} に分ける。 */
    static List<String[]> splitParams(String params) {
        List<String[]> out = new ArrayList<>();
        if (params == null || params.isBlank()) return out;
        int depth = 0;
        int start = 0;
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < params.length(); i++) {
            char c = params.charAt(i);
            if (c == '<' || c == '(' || c == '{' || c == '[') depth++;
            else if (c == '>' || c == ')' || c == '}' || c == ']') depth--;
            else if (c == ',' && depth == 0) {
                parts.add(params.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(params.substring(start));
        for (String p : parts) {
            String t = p.trim();
            int sp = t.lastIndexOf(' ');
            if (sp <= 0) throw new IllegalArgumentException("イベントの値は「型 名前」で書く: " + params);
            out.add(new String[]{t.substring(0, sp).trim(), t.substring(sp + 1)});
        }
        return out;
    }

    @Override
    public String toString() {
        return "ScriptModuleSpec" + Arrays.asList(hosts.toArray()) + namespaces;
    }
}
