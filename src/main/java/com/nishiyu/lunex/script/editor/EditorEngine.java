package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.ai.AiDefinition;
import com.nishiyu.lunex.script.ai.AiDefinitions;
import com.nishiyu.lunex.script.lang.Diagnostic;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.compile.Compiler;
import com.nishiyu.lunex.script.lang.decl.BlockForm;
import com.nishiyu.lunex.script.lang.decl.Doc;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.edit.SignatureEdit;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * エディタの言語の処理（PI-0。DESIGN_PLAN.md B §8.6）: 解析・ブロックの表示用データ・書き換え・補完・説明・保存の前の検査。
 * JSON にも通信にも画面にも依存しない。ブラウザのやり取り（{@link ScriptEditorService}）とゲーム内の編集の層
 * （{@link EditorController}）が同じものを使う。どのスレッドから呼んでもよい。
 */
public final class EditorEngine {

    /** 受け付ける文字の長さ（構文解析の上限と同じ）。 */
    public static final int MAX_TEXT_LENGTH = 512 * 1024;
    private static final int MAX_SHARED = 8;

    /**
     * 調べるファイル。{@code files} は同じワークスペースのほかのファイル（保存されている内容。{@link #usable} を通したもの。このファイル自身が
     * 混ざっていてもよい）で、使う補助クラスをここから探す（PC-7b）。
     */
    public record Target(ScriptLedger.Context ctx, String workspace, String path, List<Source> files) {
        /** 補助クラスとして調べるか。共有 AI のワークスペースでは置き場所（{@code lib/}）で、ほかでは中身（{@code static class}）で決まる。 */
        boolean library(Parser.Result parsed) {
            return workspace.equals(AiDefinitions.FOLDER) ? path.startsWith(AiDefinition.LIBRARY_FOLDER) : LunexScript.isLibrary(parsed);
        }
    }

    /**
     * 補助クラスの保存で、保存した実行状態を戻せなくなるプログラム（PC-7b）。{@code error} は、直した後に出る最初の誤り（なければ null）で、
     * {@code at} はその位置（{@code 行:列}。ほかのファイルなら {@code ファイル:行:列}）。
     */
    public record Affected(String path, Diagnostic error, String at) {
    }

    /**
     * 解析の結果。{@code tree}・{@code view} は、求めなかったか構文に誤りがあれば null。
     * {@code own} は自作ブロック（{@code [Block]} の付いたメソッド。PK-2）のパレットの項目で、このファイルのもの（分類 {@code own}）の後に、
     * 同じワークスペースの補助クラスのもの（分類はクラスの名前。PC-7c）が続く（同じときは空）。
     */
    public record Analyzed(Source source, LunexScript.Analysis analysis, BlockTree tree, BlockView.View view, List<BlockPalette.Item> own) {
        /** このファイルの診断（使う補助クラスの中の誤りは、使っている所に 1 つ）。 */
        public List<Diagnostic> diagnostics() {
            return analysis.ownDiagnostics();
        }

        /** 表示に使った文字の鍵（ブロックの操作で送り返す。ID はこの文字でだけ意味を持つ）。 */
        public String viewKey() {
            return EditorEngine.viewKey(source.text());
        }
    }

    /** 保存の前の検査。{@code formatted} は正規形（誤りがあれば null で、保存しない）。 */
    public record Checked(LunexScript.Analysis analysis, String formatted) {
        /** 保存できない理由（{@code syntax}・{@code errors}。できるなら空）。 */
        public String reason() {
            return formatted != null ? "" : analysis.syntax().hasErrors() ? "syntax" : "errors";
        }
    }

    private final Supplier<ScriptLedger> ledgerSupplier;
    private volatile ScriptLedger ledger;
    private final Map<ScriptLedger.Context, Declarations> declarations = new ConcurrentHashMap<>();
    private final Map<ScriptLedger.Context, Map<String, Doc>> docs = new ConcurrentHashMap<>();
    private final Map<ScriptLedger.Context, Map<String, List<BlockForm>>> blockForms = new ConcurrentHashMap<>();
    private final Map<ScriptLedger.Context, List<BlockPalette.Item>> palettes = new ConcurrentHashMap<>();
    /** {@link #sharedBlocks} の結果（最近使った {@link #MAX_SHARED} 個）。 */
    private final Map<SharedKey, Map<String, List<BlockPalette.Item>>> shared = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<SharedKey, Map<String, List<BlockPalette.Item>>> eldest) {
            return size() > MAX_SHARED;
        }
    };

    public EditorEngine(Supplier<ScriptLedger> ledger) {
        this.ledgerSupplier = ledger;
    }

    public static String viewKey(String text) {
        return ProgramFiles.revision(text).substring(0, 16);
    }

    // ==========================================
    // 言語
    // ==========================================

    /** ワークスペースのファイルのうち、補助クラスを探すのに使うもの（共有 AI では、{@code lib/} の外の {@code static class} は使えない）。 */
    public static List<Source> usable(String workspace, List<Source> files) {
        if (!workspace.equals(AiDefinitions.FOLDER)) return List.copyOf(files);
        return files.stream().filter(f -> f.name().startsWith(AiDefinition.LIBRARY_FOLDER) || !LunexScript.isLibrary(Parser.parse(f))).toList();
    }

    /** 1 つのファイルの内容を入れ替えた一覧（null なら除く）。 */
    public static List<Source> with(List<Source> files, String path, String text) {
        List<Source> out = new ArrayList<>(files.stream().filter(f -> !f.name().equals(path)).toList());
        if (text != null) out.add(new Source(path, text));
        out.sort(Comparator.comparing(Source::name));
        return List.copyOf(out);
    }

    private LunexScript.Analysis analysis(Target t, String text) {
        Parser.Result parsed = Parser.parse(new Source(t.path(), text));
        return LunexScript.analyzeFile(parsed, t.library(parsed), t.files(), declarations(t.ctx()));
    }

    public Analyzed analyze(Target t, String text, boolean blocks) {
        ScriptLedger.Context ctx = t.ctx();
        Source source = new Source(t.path(), text);
        LunexScript.Analysis a = analysis(t, text);
        BlockTree tree = blocks && !a.syntax().hasErrors() ? BlockTree.of(a.syntax()) : null;
        if (tree == null) return new Analyzed(source, a, null, null, List.of());
        List<BlockPalette.Item> own = new ArrayList<>(BlockPalette.own(a.syntax().program(), source.text(), a.check(), declarations(ctx)));
        sharedBlocks(ctx, t.files()).forEach((path, items) -> {
            if (!path.equals(t.path())) own.addAll(items);
        });
        return new Analyzed(source, a, tree, BlockView.build(tree, a.check(), blockForms(ctx), a.source().text()), List.copyOf(own));
    }

    /**
     * 補助クラスのファイル → その自作ブロック（クラスの名前の順。PC-7c）。文字を打つたびに解析するので、保存されているファイルの一覧が
     * 同じ間は覚えておく（{@link Source} は同じものかで比べる）。
     */
    private Map<String, List<BlockPalette.Item>> sharedBlocks(ScriptLedger.Context ctx, List<Source> files) {
        SharedKey key = new SharedKey(ctx, files);
        synchronized (shared) {
            Map<String, List<BlockPalette.Item>> known = shared.get(key);
            if (known != null) return known;
        }
        Map<String, List<BlockPalette.Item>> found = new LinkedHashMap<>();
        for (Source f : files) {
            List<BlockPalette.Item> items = BlockPalette.shared(f, files, declarations(ctx));
            if (!items.isEmpty()) found.put(f.name(), items);
        }
        Map<String, List<BlockPalette.Item>> out = new LinkedHashMap<>();
        found.entrySet().stream().sorted(Comparator.comparing(e -> e.getValue().get(0).group())).forEach(e -> out.put(e.getKey(), e.getValue()));
        synchronized (shared) {
            shared.put(key, out);
        }
        return out;
    }

    private record SharedKey(ScriptLedger.Context ctx, List<Source> files) {
    }

    /**
     * 関数への切り出し。{@code label} があれば「ブロックにする」（PK-3。null ならただの関数）。名前解決は表示に使った構文木そのものに対して
     * 行う（ID と参照の対応を保つ）。
     */
    public Refactor.Result extract(Target t, BlockTree tree, String list, int from, int to, String name, String label) {
        Declarations decls = declarations(t.ctx());
        return Refactor.extract(tree, LunexScript.analyzeFile(tree.parsed(), t.files(), decls).check(), t.files(), decls, list, from, to, name, label);
    }

    /** 名前の変更。補助クラスの名前なら、使っているほかのファイルの新しい文字も返す（{@link Refactor#renameAll}）。 */
    public Refactor.Everywhere rename(Target t, BlockTree tree, int node, String name) {
        return Refactor.renameAll(tree, t.files(), p -> declarations(contextOf(p, t.ctx())), node, name);
    }

    /** 引数とラベルの変更（PK-3。{@link SignatureEdit}）。補助クラスのメソッドなら、使っているほかのファイルの新しい文字も返す。 */
    public Refactor.Everywhere reshape(Target t, BlockTree tree, int node, SignatureEdit.Change change) {
        return SignatureEdit.apply(tree, t.files(), p -> declarations(contextOf(p, t.ctx())), node, change);
    }

    /** ファイルのホスト（基底のクラスで決まる）の条件。補助クラスなど、決まらなければ {@code ctx}。 */
    private static ScriptLedger.Context contextOf(Parser.Result parsed, ScriptLedger.Context ctx) {
        HostKind host = hostOf(parsed);
        return host == null || host == ctx.host() ? ctx : new ScriptLedger.Context(host, ctx.features(), ctx.permissions());
    }

    /** 書いてある基底のクラスのホスト（補助クラスなど、決まらなければ null）。 */
    static HostKind hostOf(String text) {
        return hostOf(Parser.parse(Source.of(text)));
    }

    private static HostKind hostOf(Parser.Result parsed) {
        var c = parsed.program().classDecl();
        if (c == null || c.base == null) return null;
        for (HostKind h : HostKind.values()) if (parsed.source().slice(c.base.span()).equals(h.baseClass())) return h;
        return null;
    }

    public Completion.Result complete(Target t, Source source, int offset) {
        return Completion.complete(source, offset, t.files(), declarations(t.ctx()));
    }

    /** 説明（名前の上でなければ null）。 */
    public Hover.Info hover(Target t, Source source, int offset) {
        return offset < source.text().length() ? Hover.at(source, offset, t.files(), declarations(t.ctx())) : null;
    }

    /**
     * 保存する文字を決める。保存先は実行する版なので、誤りのある版は保存しない。補助クラスは、それ自身に誤りがなければ保存できる
     * （互いに使う 2 つの補助クラスを、1 つずつ直せるように）。
     */
    public Checked check(Target t, String text) {
        LunexScript.Analysis a = analysis(t, text);
        boolean refused = t.library(a.syntax()) ? a.hasOwnErrors() : a.hasErrors();
        return new Checked(a, refused ? null : LunexScript.format(a.syntax().source()));
    }

    /**
     * {@code t} のファイルを {@code text}（null なら消す）にすると影響を受けるプログラム（名前の順。PC-7b）。補助クラスを使っていても、
     * 実行内容の ID が変わらないもの（コメント・書式だけの変更）は含めない。
     * もともと誤りのあるプログラムも含めない。
     */
    public List<Affected> affected(Target t, String text) {
        List<Source> before = t.files();
        List<Source> after = with(before, t.path(), text);
        List<Affected> out = new ArrayList<>();
        for (Source f : before) {
            if (f.name().equals(t.path())) continue;
            Parser.Result parsed = Parser.parse(f);
            if (hostOf(parsed) == null || !uses(parsed, before, t.path()) && !uses(parsed, after, t.path())) continue;
            Declarations decls = declarations(contextOf(parsed, t.ctx()));
            String old = programId(LunexScript.analyzeFile(parsed, false, before, decls));
            if (old == null) continue;
            LunexScript.Analysis now = LunexScript.analyzeFile(parsed, false, after, decls);
            if (old.equals(programId(now))) continue;
            Diagnostic error = now.diagnostics().stream().filter(Diagnostic::isError).findFirst().orElse(null);
            out.add(new Affected(f.name(), error, error == null ? "" : now.source().locate(error.span().start())));
        }
        out.sort(Comparator.comparing(Affected::path));
        return List.copyOf(out);
    }

    private static boolean uses(Parser.Result parsed, List<Source> files, String path) {
        return LunexScript.usedFiles(parsed, files).stream().anyMatch(f -> f.name().equals(path));
    }

    /** 実行内容の ID（保存した実行状態を戻せるかを決めるもの）。動かせないプログラムなら null。 */
    private static String programId(LunexScript.Analysis a) {
        if (a.hasErrors()) return null;
        try {
            return Compiler.compile(a).id();
        } catch (Compiler.CompileException e) {
            return null;
        }
    }

    /** 操作の対象の構文木（構文に誤りがあれば null）。 */
    static BlockTree tree(String path, String text) {
        Parser.Result parsed = Parser.parse(new Source(path, text));
        return parsed.hasErrors() ? null : BlockTree.of(parsed);
    }

    // ==========================================
    // 台帳
    // ==========================================

    ScriptLedger ledger() {
        ScriptLedger l = ledger;
        if (l == null) {
            synchronized (this) {
                if (ledger == null) ledger = ledgerSupplier.get();
                l = ledger;
            }
        }
        return l;
    }

    public ScriptLedger.Context context(EditorSession session, HostKind host) {
        Set<String> features = session.features() == null ? ledger().knownFeatures() : session.features();
        return new ScriptLedger.Context(host, features, session.permissions());
    }

    public Declarations declarations(ScriptLedger.Context ctx) {
        return declarations.computeIfAbsent(ctx, c -> ledger().declarations(c));
    }

    /** API のブロックのラベル（PK-1）。 */
    public Map<String, List<BlockForm>> blockForms(ScriptLedger.Context ctx) {
        return blockForms.computeIfAbsent(ctx, c -> ledger().blockForms(c));
    }

    /** 台帳の項目名 → 説明。 */
    public Map<String, Doc> docs(ScriptLedger.Context ctx) {
        return docs.computeIfAbsent(ctx, c -> {
            Map<String, Doc> out = new HashMap<>();
            for (ScriptLedger.CatalogEntry e : ledger().catalog(c)) out.putIfAbsent(e.qualified(), e.doc());
            return out;
        });
    }

    public List<BlockPalette.Item> palette(ScriptLedger.Context ctx) {
        return palettes.computeIfAbsent(ctx, c -> BlockPalette.build(ledger().catalog(c), declarations(c)));
    }
}
