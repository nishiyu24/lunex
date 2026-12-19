package com.nishiyu.lunex.script.lang.decl;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Lunex Script の API の宣言 1 つ（レジストリ {@code lunex:script_module}。SCRIPT_LANGUAGE.md §7.2）。
 * 型・関数・項目・イベントの形（C# 風の文字列）と説明、使えるホスト・必要な機能・権限、現行の Lua の項目からの移行（対応表）をまとめて持つ。
 * 型の宣言（{@code Declarations}）・補完・説明・関数の結び付け・対応表は、すべてこの宣言から作る（{@code ScriptLedger}）。
 *
 * <pre>{@code
 * ScriptModuleSpec.builder(HostKind.MACHINE).permission(Permission.NETWORK)
 *     .describe("ゲームの外への HTTP", "HTTP outside the game")
 *     .alias("HttpResponse", "{ bool ok; int status; string body; string error; }")
 *     .namespace("http")
 *     .function("get", "Task<HttpResponse> (string url)").doc("GET を送る", "Sends a GET request")
 *     .changed("完了を await で待つ", "machine/fn:http.get")
 *     .build();
 * }</pre>
 *
 * <p>説明（{@link #doc}）を省いた項目は、移行元の Lua の項目の説明を使う（同じ機能の説明を二重に持たない。§7.2）。
 * 省いてよいのは移行元がある項目だけで、台帳の検証で日英の両方がそろっていることを確かめる。
 */
public final class ScriptModuleSpec {

    /** 型の宣言。{@code alias} があれば別名、なければ名前で区別する型（{@code supertype} はその親）。 */
    public record TypeDecl(String name, String supertype, String alias, Doc doc) {
    }

    /** 移行元の Lua の項目（{@link Migration#lua} の書き方）と分類。 */
    public record Origin(String lua, Migration.Status status, String reason) {
        public Origin {
            Objects.requireNonNull(lua);
            if (status == Migration.Status.REMOVED) throw new IllegalArgumentException("宣言の移行元は同等か変更");
            if (status == Migration.Status.CHANGED && (reason == null || reason.isBlank())) throw new IllegalArgumentException(lua + ": 変更の理由がない");
        }
    }

    /**
     * 関数・項目 1 つ。{@code owner} は API の入れ物か型の名前で、null なら一番外側。{@code signature} は C# 風の型
     * （{@code Task<HttpResponse> (string url)}・{@code double}）。{@code doc} が null なら移行元の説明を使う。
     */
    public record Member(String owner, String name, String signature, Doc doc, List<Origin> origins) {
        public Member {
            origins = List.copyOf(origins);
        }

        /** {@code http.get}・{@code Mob.forward}・{@code wait}。 */
        public String qualified() {
            return owner == null ? name : owner + "." + name;
        }
    }

    /**
     * イベント 1 つ。{@code owner} が null なら一番外側の {@code on}、型の名前なら {@code Mob.on}。{@code params} は受け取る値
     * （{@code Direction side, int power}）。宣言では {@code void ("名前" event, Action<…> handler)} の呼び方になる。
     */
    public record EventDecl(String owner, String name, String params, Doc doc, List<Origin> origins) {
        public EventDecl {
            origins = List.copyOf(origins);
        }

        /** {@code on("redstone")}・{@code Mob.on("hurt")}。 */
        public String qualified() {
            return (owner == null ? "" : owner + ".") + "on(\"" + name + "\")";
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

        /** {@code on} の呼び方 1 つ。 */
        public String signature() {
            List<String> types = paramTypes();
            String handler = types.isEmpty() ? "Action" : "Action<" + String.join(", ", types) + ">";
            return "void (\"" + name + "\" event, " + handler + " handler)";
        }
    }

    private final Set<HostKind> hosts;
    private final String requiredFeature;
    private final Permission permission;
    private final Doc doc;
    private final List<TypeDecl> types;
    private final List<String> namespaces;
    private final List<Member> members;
    private final List<EventDecl> events;
    private final List<Migration> migrations;
    private final java.util.Map<String, com.nishiyu.lunex.script.lang.run.Natives.Function> implementations;

    private ScriptModuleSpec(Builder b) {
        this.hosts = Collections.unmodifiableSet(EnumSet.copyOf(b.hosts));
        this.requiredFeature = b.requiredFeature;
        this.permission = b.permission;
        this.doc = b.doc;
        this.types = List.copyOf(b.types);
        this.namespaces = List.copyOf(b.namespaces);
        this.members = b.members.stream().map(MemberDraft::build).toList();
        this.events = b.events.stream().map(EventDraft::build).toList();
        this.migrations = List.copyOf(b.migrations);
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

    /** 必要なマシンの機能（{@code MainframeConstants} の feature）。空なら常に使える。 */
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

    /** 宣言を伴わない移行（廃止と、既にある名前への変更）。 */
    public List<Migration> migrations() {
        return migrations;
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
        final List<Origin> origins = new ArrayList<>();
        com.nishiyu.lunex.script.lang.run.Natives.Function implementation;

        MemberDraft(String owner, String name, String signature) {
            this.owner = owner;
            this.name = name;
            this.signature = signature;
        }

        Member build() {
            return new Member(owner, name, signature, doc, origins);
        }
    }

    private static final class EventDraft {
        final String owner;
        final String name;
        final String params;
        Doc doc;
        final List<Origin> origins = new ArrayList<>();

        EventDraft(String owner, String name, String params) {
            this.owner = owner;
            this.name = name;
            this.params = params;
        }

        EventDecl build() {
            return new EventDecl(owner, name, params, doc, origins);
        }
    }

    public static final class Builder {
        private final Set<HostKind> hosts;
        private String requiredFeature = "";
        private Permission permission;
        private Doc doc = Doc.EMPTY;
        private final List<TypeDecl> types = new ArrayList<>();
        private final List<String> namespaces = new ArrayList<>();
        private final List<MemberDraft> members = new ArrayList<>();
        private final List<EventDraft> events = new ArrayList<>();
        private final List<Migration> migrations = new ArrayList<>();
        /** {@link #function} の入れ物（null なら一番外側）。 */
        private String current;
        /** {@link #doc}・{@link #same}・{@link #changed} を付ける先。 */
        private Object last;

        private Builder(Set<HostKind> hosts) {
            this.hosts = hosts;
        }

        /** 必要なマシンの機能。満たさないマシンでは、このモジュールの名前が宣言に現れない。 */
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

        /** 型の別名（{@code alias("Pos", "{ int x; int y; int z; }")}）。 */
        public Builder alias(String name, String type, String ja, String en) {
            types.add(new TypeDecl(name, null, Objects.requireNonNull(type), Doc.of(ja, en)));
            last = null;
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

        /** 一番外側の {@code on("名前", …)} のイベント。{@code params} は受け取る値（{@code "Direction side, int power"}、なければ空）。 */
        public Builder event(String name, String params) {
            return event(null, name, params);
        }

        /** 型の {@code on}（{@code mob.on("hurt", …)}）のイベント。 */
        public Builder event(String owner, String name, String params) {
            EventDraft e = new EventDraft(owner, name, params == null ? "" : params);
            splitParams(e.params);
            events.add(e);
            last = e;
            return this;
        }

        /**
         * 直前の関数・項目の実装（拡張 MOD 用）。所有スレッド（サーバーの主スレッド）で呼ばれる。ホストは
         * {@code c.instance().host()} で分かる（マシンなら {@code com.nishiyu.lunex.script.machine.MachineHost}）。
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
                case null, default -> throw new IllegalStateException("doc を付ける関数・イベントがない");
            }
            return this;
        }

        /** 直前の関数・イベントは、これらの Lua の項目と同等（名前と形が同じ）。 */
        public Builder same(String... lua) {
            for (String l : lua) origins().add(new Origin(l, Migration.Status.SAME, ""));
            return this;
        }

        /** 直前の関数・イベントは、これらの Lua の項目を変えたもの。 */
        public Builder changed(String reason, String... lua) {
            for (String l : lua) origins().add(new Origin(l, Migration.Status.CHANGED, reason));
            return this;
        }

        private List<Origin> origins() {
            return switch (last) {
                case MemberDraft m -> m.origins;
                case EventDraft e -> e.origins;
                case null, default -> throw new IllegalStateException("移行元を付ける関数・イベントがない");
            };
        }

        /** これらの Lua の項目は移さない。{@code alternative} は代わりの手段（なければ null）。 */
        public Builder removed(String reason, String alternative, String... lua) {
            for (String l : lua) migrations.add(new Migration(l, Migration.Status.REMOVED, null, reason, alternative));
            return this;
        }

        /**
         * これらの Lua の項目は、既にある名前（標準の {@code Math}・{@code console.log} など）か書き方に変わる。
         * {@code target} がなければ {@code alternative} に書き方を書く。
         */
        public Builder changedTo(String target, String reason, String alternative, String... lua) {
            for (String l : lua) migrations.add(new Migration(l, Migration.Status.CHANGED, target, reason, alternative));
            return this;
        }

        public ScriptModuleSpec build() {
            return new ScriptModuleSpec(this);
        }
    }

    /** {@code "Direction side, Map<string, int> data"} を {@code [[Direction, side], [Map<string, int>, data]]} に分ける。 */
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
