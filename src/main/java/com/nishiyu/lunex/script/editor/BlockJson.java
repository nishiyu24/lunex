package com.nishiyu.lunex.script.editor;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.nishiyu.lunex.script.lang.edit.BlockView;

import java.util.List;

/**
 * ブロック表示の表示用データとパレットの JSON（PL-5）。ブラウザの {@code lunex-blocks-model.js} と同じ形。
 *
 * <pre>
 * ブロック: {id, k: 種類, c: 色分け, sh: 形（hat・c・statement・value・boolean・pattern）, s, e: 範囲, st: 文か, rows: [[部品…]…], lc/tc/dc: 前・後ろ・中のコメント, ty: 式の型}
 * 部品:     {t: "text", v, style} | {t: "name", v, node, role} | {t: "slot", role, b: ブロック|null}
 *           | {t: "body", role, list, items: [ブロック…]} | {t: "var", v, node, kind, ty, from, to}
 * パレット: {group, c, label, stmt: 文の文字|null, expr: 式の文字|null, doc: {ja, en}, sig}
 * </pre>
 */
final class BlockJson {

    private BlockJson() {
    }

    static JsonObject view(BlockView.View v) {
        JsonObject o = new JsonObject();
        o.addProperty("id", v.id());
        o.addProperty("k", v.kind());
        o.addProperty("c", v.category());
        o.addProperty("sh", v.shape().id());
        o.addProperty("s", v.start());
        o.addProperty("e", v.end());
        o.addProperty("st", v.statement());
        JsonArray rows = new JsonArray();
        for (List<BlockView.Part> row : v.rows()) {
            JsonArray r = new JsonArray();
            for (BlockView.Part p : row) r.add(part(p));
            rows.add(r);
        }
        o.add("rows", rows);
        strings(o, "lc", v.leading());
        strings(o, "tc", v.trailing());
        strings(o, "dc", v.dangling());
        if (v.type() != null) o.addProperty("ty", v.type());
        return o;
    }

    private static void strings(JsonObject o, String key, List<String> values) {
        if (values.isEmpty()) return;
        JsonArray a = new JsonArray();
        values.forEach(a::add);
        o.add(key, a);
    }

    private static JsonObject part(BlockView.Part p) {
        JsonObject o = new JsonObject();
        switch (p) {
            case BlockView.Text t -> {
                o.addProperty("t", "text");
                o.addProperty("v", t.text());
                o.addProperty("style", t.style());
            }
            case BlockView.Name n -> {
                o.addProperty("t", "name");
                o.addProperty("v", n.text());
                o.addProperty("node", n.node());
                o.addProperty("role", n.role());
            }
            case BlockView.Slot s -> {
                o.addProperty("t", "slot");
                o.addProperty("role", s.role());
                o.add("b", s.child() == null ? null : view(s.child()));
            }
            case BlockView.Body b -> {
                o.addProperty("t", "body");
                o.addProperty("role", b.role());
                o.addProperty("list", b.list());
                JsonArray items = new JsonArray();
                for (BlockView.View v : b.items()) items.add(view(v));
                o.add("items", items);
            }
            case BlockView.Var v -> {
                o.addProperty("t", "var");
                o.addProperty("v", v.name());
                o.addProperty("node", v.node());
                o.addProperty("kind", v.kind());
                if (v.type() != null) o.addProperty("ty", v.type());
                o.addProperty("from", v.from());
                o.addProperty("to", v.to());
            }
        }
        return o;
    }

    static JsonArray palette(List<BlockPalette.Item> items) {
        JsonArray out = new JsonArray();
        for (BlockPalette.Item i : items) {
            JsonObject o = new JsonObject();
            o.addProperty("group", i.group());
            o.addProperty("c", i.category());
            o.addProperty("label", i.label());
            if (i.statement() != null) o.addProperty("stmt", i.statement());
            if (i.expression() != null) o.addProperty("expr", i.expression());
            JsonObject d = new JsonObject();
            d.addProperty("ja", i.doc().ja());
            d.addProperty("en", i.doc().en());
            o.add("doc", d);
            o.addProperty("sig", i.signature());
            out.add(o);
        }
        return out;
    }
}
