package com.nishiyu.lunex.script.editor.ide;

import com.nishiyu.lunex.script.lang.decl.BlockForm;
import com.nishiyu.lunex.script.lang.edit.BlockCaption;
import com.nishiyu.lunex.script.lang.edit.BlockRoots;
import com.nishiyu.lunex.script.lang.edit.BlockShape;
import com.nishiyu.lunex.script.lang.edit.BlockView;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 根 1 つの HTML（PI-2。DESIGN_PLAN.md B §8.9）。表示用データの形をそのまま描き、型や構文は判断しない。
 *
 * <p>ノードの ID は、根のノードからの差（{@code data-n}・{@code data-s}・{@code data-l}）で書く。前の根の文が増減しても、変わっていない根の
 * HTML は同じになり、DOM を作り直さずに済む。診断と選択は HTML に入れない（描いた後に付ける）。
 *
 * <pre>
 * .b[data-n]    ブロック（.st 文・.ex 式、.c-分類、.sh-形、.lone 値だけの式）
 * .slot[data-s] 式の欄（置き換える式。書き換えられない欄には付けない）
 * .body[data-l] 文の並び。.gap[data-i] はその間（置く所）
 * .nm[data-n]   書き換えられる名前。.v[data-n] は変数の札
 * .fold・.del・.more[data-s] は、折りたたむ・消す・値を選ぶ
 * </pre>
 */
final class BlockHtml {

    /** 描いた根。{@code drawn} は描いたノード（根からの差）。 */
    record Drawn(String html, Set<Integer> drawn) {
    }

    private final boolean labels;
    private final boolean japanese;
    private final Set<String> folded;
    private final int base;
    private final StringBuilder out = new StringBuilder();
    private final Set<Integer> drawn = new HashSet<>();

    private BlockHtml(boolean labels, boolean japanese, Set<String> folded, int base) {
        this.labels = labels;
        this.japanese = japanese;
        this.folded = folded;
        this.base = base;
    }

    /**
     * @param labels 言葉（ラベル）で見せる。false ならコードの形
     * @param folded 折りたたんだブロックの道筋（根の鍵から始まる）
     */
    static Drawn root(BlockRoots.Root root, BlockView.View view, boolean labels, boolean japanese, Set<String> folded) {
        BlockHtml h = new BlockHtml(labels, japanese, folded, root.node());
        h.block(view, root.key());
        return new Drawn(h.out.toString(), h.drawn);
    }

    private void block(BlockView.View v, String path) {
        int id = v.id() - base;
        drawn.add(id);
        List<List<BlockCaption.Piece>> lines = labels && v.caption() != null ? v.caption().lines(japanese) : null;
        boolean body = hasBody(v, lines);
        boolean fold = body && folded.contains(path);
        out.append("<div class=\"b ").append(v.statement() ? "st" : "ex").append(" c-").append(v.category()).append(" sh-").append(v.shape().id());
        if (isLone(v)) out.append(" lone");
        out.append("\" data-n=\"").append(id).append('"');
        if (v.type() != null) attribute("title", v.type());
        out.append('>');
        comments(v.leading());
        boolean first = true;
        if (lines == null) {
            for (int r = 0; r < v.rows().size(); r++) {
                Row row = new Row(first && v.statement() ? path : null, body, fold);
                for (int p = 0; p < v.rows().get(r).size(); p++) part(row, v.rows().get(r).get(p), path + "/" + r + "." + p, fold);
                row.close();
                first = false;
            }
        } else {
            for (List<BlockCaption.Piece> line : lines) {
                Row row = new Row(first && v.statement() ? path : null, body, fold);
                for (BlockCaption.Piece piece : line) {
                    switch (piece) {
                        case BlockCaption.Words w -> {
                            if (!w.text().isBlank()) row.span("w", w.text().strip());
                        }
                        case BlockCaption.Ref ref -> part(row, BlockCaption.resolve(v, ref), path + "/" + ref.path(), fold);
                        case BlockCaption.Receiver x -> slot(row, v.caption().receiver(), path + "/receiver");
                        case BlockCaption.Default d -> {
                            row.open();
                            out.append("<span class=\"df\"");
                            attribute("title", d.type() + " " + d.name() + " = " + d.value());
                            out.append('>').append(escape(d.value())).append("</span>");
                        }
                    }
                }
                if (line == lines.get(0) && !v.caption().details().isEmpty()) details(row, v.caption().details());
                row.close();
                first = false;
            }
        }
        comments(v.dangling());
        comments(v.trailing());
        out.append("</div>");
    }

    private void details(Row row, List<BlockForm.Arg> omitted) {
        row.open();
        StringBuilder sb = new StringBuilder(IdeText.B_OMITTED.get(japanese ? Locale.JAPANESE : Locale.ENGLISH));
        for (BlockForm.Arg a : omitted) sb.append('\n').append(a.name()).append(" = ").append(a.defaultValue());
        out.append("<span class=\"dt\"");
        attribute("title", sb.toString());
        out.append(">⋯</span>");
    }

    private void comments(List<String> comments) {
        for (String c : comments) out.append("<div class=\"cm\">// ").append(escape(c.strip())).append("</div>");
    }

    /** 1 行。文の並びは行を占めるので、その前後で行を分ける。最初の行には、折りたたみと削除の印を付ける。 */
    private final class Row {
        private final String tools;
        private final boolean foldable;
        private final boolean fold;
        private boolean open;
        private boolean tooled;

        /** {@code path} が null なら印を付けない。 */
        Row(String path, boolean foldable, boolean fold) {
            this.tools = path;
            this.foldable = foldable;
            this.fold = fold;
        }

        void open() {
            if (open) return;
            open = true;
            out.append("<div class=\"row\">");
            if (tools != null && foldable && !tooled) {
                out.append("<span class=\"fold\"");
                attribute("data-f", tools);
                out.append('>').append(fold ? '▸' : '▾').append("</span>");
            }
        }

        void close() {
            if (!open) return;
            open = false;
            if (tools != null && !tooled) {
                tooled = true;
                out.append("<span class=\"del\">✕</span>");
            }
            out.append("</div>");
        }

        void span(String cls, String text) {
            open();
            out.append("<span class=\"").append(cls).append("\">").append(escape(text)).append("</span>");
        }
    }

    private void part(Row row, BlockView.Part part, String path, boolean fold) {
        switch (part) {
            case BlockView.Text t -> row.span(t.style(), t.text());
            case BlockView.Name n -> {
                row.open();
                drawn.add(n.node() - base);
                out.append("<span class=\"nm r-").append(n.role()).append("\" data-n=\"").append(n.node() - base).append("\">").append(escape(n.text())).append("</span>");
            }
            case BlockView.Var v -> {
                row.open();
                drawn.add(v.node() - base);
                out.append("<span class=\"v k-").append(v.kind()).append("\" data-n=\"").append(v.node() - base).append('"');
                if (v.type() != null) attribute("title", v.type());
                out.append('>').append(escape(v.name())).append("</span>");
            }
            case BlockView.Slot s -> slot(row, s.child(), path);
            case BlockView.Body b -> {
                row.close();
                if (fold) {
                    out.append("<div class=\"folded\">").append(escape(IdeText.B_FOLDED.get(japanese ? Locale.JAPANESE : Locale.ENGLISH, b.items().size()))).append("</div>");
                    return;
                }
                int colon = b.list().indexOf(':');
                out.append("<div class=\"body\" data-l=\"").append(Integer.parseInt(b.list().substring(0, colon)) - base).append(b.list().substring(colon)).append("\">");
                for (int i = 0; i < b.items().size(); i++) {
                    gap(i);
                    block(b.items().get(i), path + "/" + i);
                }
                gap(b.items().size());
                out.append("</div>");
            }
        }
    }

    private void gap(int index) {
        out.append("<div class=\"gap\" data-i=\"").append(index).append("\"></div>");
    }

    private void slot(Row row, BlockView.View child, String path) {
        row.open();
        if (child == null) {
            out.append("<div class=\"slot none\"></div>");
            return;
        }
        // パターンと for の初めの文は式ではないので、置き換えられる欄にしない
        boolean value = !child.statement() && child.shape() != BlockShape.PATTERN;
        out.append("<div class=\"slot\"");
        if (value) out.append(" data-s=\"").append(child.id() - base).append('"');
        out.append('>');
        block(child, path);
        if (value) out.append("<span class=\"more\">▾</span>");
        out.append("</div>");
    }

    private static boolean hasBody(BlockView.View v, List<List<BlockCaption.Piece>> lines) {
        if (!v.statement()) return false;
        for (List<BlockView.Part> row : v.rows()) for (BlockView.Part p : row) if (p instanceof BlockView.Body) return true;
        if (lines != null) for (List<BlockCaption.Piece> l : lines) for (BlockCaption.Piece p : l) if (p instanceof BlockCaption.Ref r && BlockCaption.resolve(v, r) instanceof BlockView.Body) return true;
        return false;
    }

    /** 値 1 つだけの式（{@code 1}・{@code "a"}）。面では欄の値として見せる。 */
    static boolean isLone(BlockView.View v) {
        return !v.statement() && v.rows().size() == 1 && v.rows().get(0).size() == 1 && v.rows().get(0).get(0) instanceof BlockView.Name n && n.role().equals("lit");
    }

    private void attribute(String name, String value) {
        out.append(' ').append(name).append("=\"").append(escape(value)).append('"');
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;");
    }
}
