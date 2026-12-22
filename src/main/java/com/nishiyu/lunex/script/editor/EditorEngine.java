package com.nishiyu.lunex.script.editor;

import com.nishiyu.lunex.common.util.ProgramFiles;
import com.nishiyu.lunex.script.ScriptLedger;
import com.nishiyu.lunex.script.lang.LunexScript;
import com.nishiyu.lunex.script.lang.Source;
import com.nishiyu.lunex.script.lang.check.Checker;
import com.nishiyu.lunex.script.lang.decl.BlockForm;
import com.nishiyu.lunex.script.lang.decl.Doc;
import com.nishiyu.lunex.script.lang.decl.HostKind;
import com.nishiyu.lunex.script.lang.edit.BlockTree;
import com.nishiyu.lunex.script.lang.edit.BlockView;
import com.nishiyu.lunex.script.lang.edit.Completion;
import com.nishiyu.lunex.script.lang.edit.Hover;
import com.nishiyu.lunex.script.lang.edit.Refactor;
import com.nishiyu.lunex.script.lang.syntax.Parser;
import com.nishiyu.lunex.script.lang.types.Declarations;

import java.util.HashMap;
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

    /**
     * 解析の結果。{@code tree}・{@code view} は、求めなかったか構文に誤りがあれば null。
     * {@code own} はこのプログラムの自作ブロック（{@code [Block]} の付いたメソッド。PK-2）のパレットの項目（同じときは空）。
     */
    public record Analyzed(Source source, LunexScript.Analysis analysis, BlockTree tree, BlockView.View view, List<BlockPalette.Item> own) {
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

    public EditorEngine(Supplier<ScriptLedger> ledger) {
        this.ledgerSupplier = ledger;
    }

    public static String viewKey(String text) {
        return ProgramFiles.revision(text).substring(0, 16);
    }

    // ==========================================
    // 言語
    // ==========================================

    public Analyzed analyze(ScriptLedger.Context ctx, String path, String text, boolean blocks) {
        Source source = new Source(path, text);
        LunexScript.Analysis a = LunexScript.analyze(source, declarations(ctx));
        BlockTree tree = blocks && !a.syntax().hasErrors() ? BlockTree.of(a.syntax()) : null;
        if (tree == null) return new Analyzed(source, a, null, null, List.of());
        return new Analyzed(source, a, tree, BlockView.build(tree, a.check(), blockForms(ctx)),
                BlockPalette.own(a.syntax().program(), source.text(), a.check(), declarations(ctx)));
    }

    /** 関数への切り出し。名前解決は表示に使った構文木そのものに対して行う（ID と参照の対応を保つ）。 */
    public Refactor.Result extract(ScriptLedger.Context ctx, BlockTree tree, String list, int from, int to, String name) {
        Declarations decls = declarations(ctx);
        return Refactor.extract(tree, Checker.check(tree.parsed(), decls), decls, list, from, to, name);
    }

    public Refactor.Result rename(ScriptLedger.Context ctx, BlockTree tree, int node, String name) {
        Declarations decls = declarations(ctx);
        return Refactor.rename(tree, Checker.check(tree.parsed(), decls), decls, node, name);
    }

    public Completion.Result complete(ScriptLedger.Context ctx, Source source, int offset) {
        return Completion.complete(source, offset, declarations(ctx));
    }

    /** 説明（名前の上でなければ null）。 */
    public Hover.Info hover(ScriptLedger.Context ctx, Source source, int offset) {
        return offset < source.text().length() ? Hover.at(source, offset, declarations(ctx)) : null;
    }

    /** 保存する文字を決める。保存先は実行する版なので、誤りのある版は保存しない。 */
    public Checked check(ScriptLedger.Context ctx, String path, String text) {
        LunexScript.Analysis a = LunexScript.analyze(new Source(path, text), declarations(ctx));
        return new Checked(a, a.hasErrors() ? null : LunexScript.format(a.syntax().source()));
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
