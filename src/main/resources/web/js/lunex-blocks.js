// ブロック表示を描く（PL-5。DESIGN_PLAN.md B §8.4）。
//
// 形・型・変数の範囲・診断の付け先は Java の表示用データ（lunex-blocks-model.js の BlockSession が持つ）にあり、ここでは描くだけ。
// 操作はすべて Java（script_apply / script_refactor）に送り、Java が書式化した文字で文字の表示を置き換える。
// ブラウザでは型の判定もコードの生成もしない。
//
// 操作:
//   - パレットの項目を文の間（細い帯）へ運ぶと追加、式の欄へ運ぶと置き換え
//   - 文のブロックを運ぶと移動、ごみ箱へ運ぶか ✕ で削除
//   - 変数の札（宣言した名前）は、参照できる範囲の欄にだけ運べる。式のブロックを運ぶと、その文字を写す
//   - 名前・値・式はダブルクリックで文字として書き換える。札をダブルクリックすると名前の変更
//   - 文の間の帯をクリックすると、その位置で検索して追加。欄の … は、その位置で使える変数とパレットを検索
//   - Shift／Ctrl を押しながら文をクリックして範囲を選び、「関数に切り出す」
//   - ▾ で折りたたむ（文字の表示はそのまま）

import {BlockSession, Ops, canDropVar, captionLines, docText, itemHeading, paletteGroups, partAt, reasonText, varsInScope, visibleDiagnostics} from './lunex-blocks-model.js';

const T = {
    en: {
        search: "Search blocks…", trash: "Drop here to delete", extract: "Extract function", undo: "Undo", redo: "Redo",
        extractName: "Name of the new function:", renameTo: "Rename to:", renameOthers: "Other files use this name. Rename it there too and save them all?", waiting: "Waiting for analysis…",
        syntax: "The text has a syntax error. Fix it in the text view; blocks show the last valid version.",
        selectHint: "Shift/Ctrl+click statements to select a range", insertHere: "Add here", slotMenu: "Choose a value",
        variables: "Variables here", blocks: "blocks", noMatch: "No matching blocks",
        showCode: "Show as code", showLabels: "Show as words", omitted: "Left out (default):",
    },
    ja: {
        search: "ブロックを検索…", trash: "ここへ運ぶと削除", extract: "関数に切り出す", undo: "元に戻す", redo: "やり直す",
        extractName: "新しい関数の名前:", renameTo: "新しい名前:", renameOthers: "ほかのファイルでも使っている名前です。そこでも変えて、すべて保存しますか?", waiting: "解析を待っています…",
        syntax: "文字に構文の誤りがあります。文字の表示で直してください（ブロックは最後に正しかった版です）。",
        selectHint: "Shift／Ctrl を押しながら文をクリックで範囲を選ぶ", insertHere: "ここに追加", slotMenu: "値を選ぶ",
        variables: "ここで使える変数", blocks: "個のブロック", noMatch: "見つかりません",
        showCode: "コードで表示", showLabels: "言葉で表示", omitted: "省いた引数（既定値）:",
    },
};

let dragging = null; // {type: "palette"|"stmt"|"var"|"expr", ...}

export class BlockEditor {
    /**
     * @param root    描く先の要素
     * @param notify  (message, type) => void
     * @param lang    Minecraft の言語（ja で始まれば日本語）
     */
    constructor(root, {notify = () => {}, lang = "en_us"} = {}) {
        this.root = root;
        this.notify = notify;
        this.lang = lang;
        this.t = lang.toLowerCase().startsWith("ja") ? T.ja : T.en;
        this.palette = [];
        this.session = null;
        this.editor = null;
        this.selection = null; // {list, from, to}
        this.syntaxOk = true;
        this.labels = sessionStorage.getItem("lunex.blockLabels") !== "false"; // 言葉（ラベル）で見せるか、コードの形で見せるか（PK-1）
        this.build();
    }

    // ---------- つなぐ ----------

    /** 文書と文字の編集器をつなぐ。editor: {getText, getVersion, setText, undo, redo}。 */
    attach(doc, editor) {
        this.editor = editor;
        this.session = doc ? new BlockSession({doc, editor}) : null;
        this.selection = null;
        this.syntaxOk = true;
        this.own = [];
        this.renderPalette();
        this.render();
    }

    setPalette(palette) {
        this.palette = palette || [];
        this.renderPalette();
    }

    /** 解析の応答（blocks 付き）を受ける。text はその応答の文字。 */
    update(response, text) {
        if (!this.session || !response) return;
        this.syntaxOk = response.syntaxOk !== false;
        if (this.session.accept(response, text)) this.selection = null;
        if (response.own && JSON.stringify(response.own) !== JSON.stringify(this.own)) {
            this.own = response.own; // 自作ブロック（PK-2）
            this.renderPalette();
        }
        this.render();
    }

    // ---------- 枠 ----------

    build() {
        this.root.innerHTML = "";
        this.root.classList.add("lx-blocks");
        const side = el("div", "lx-palette");
        this.search = el("input", "lx-search");
        this.search.placeholder = this.t.search;
        this.search.addEventListener("input", () => this.renderPalette());
        this.paletteList = el("div", "lx-palette-list");
        const trash = el("div", "lx-trash", "🗑 " + this.t.trash);
        trash.addEventListener("dragover", e => {
            if (dragging && dragging.type === "stmt") e.preventDefault();
        });
        trash.addEventListener("drop", e => {
            e.preventDefault();
            if (dragging && dragging.type === "stmt") this.run(this.session.apply(Ops.remove(dragging.node)));
        });
        side.append(this.search, this.paletteList, trash);

        const main = el("div", "lx-canvas");
        const bar = el("div", "lx-toolbar");
        this.extractBtn = button(this.t.extract, () => this.extractSelection());
        this.extractBtn.disabled = true;
        bar.append(button("↶ " + this.t.undo, () => this.editor && this.editor.undo()),
            button("↷ " + this.t.redo, () => this.editor && this.editor.redo()), this.extractBtn);
        this.labelsBtn = button("", () => this.setLabels(!this.labels));
        this.labelsBtn.textContent = this.labels ? this.t.showCode : this.t.showLabels;
        bar.append(this.labelsBtn);
        this.status = el("span", "lx-status", this.t.selectHint);
        bar.append(this.status);
        this.canvas = el("div", "lx-program");
        main.append(bar, this.canvas);
        this.root.append(side, main);
        this.root.addEventListener("dragend", () => {
            dragging = null;
            this.root.querySelectorAll(".lx-drop-ok").forEach(n => n.classList.remove("lx-drop-ok"));
        });
        document.addEventListener("click", e => {
            if (this.popup && !this.popup.contains(e.target)) this.closePopup();
        }, true);
    }

    setLabels(on) {
        this.labels = on;
        sessionStorage.setItem("lunex.blockLabels", String(on));
        this.labelsBtn.textContent = on ? this.t.showCode : this.t.showLabels;
        this.renderPalette();
        this.render();
    }

    /** パレットの項目（自作ブロックが先）。 */
    items() {
        return [...this.own, ...this.palette];
    }

    /** 見せ方（ラベルか・言語）。 */
    view() {
        return {labels: this.labels, lang: this.lang};
    }

    renderPalette() {
        this.paletteList.innerHTML = "";
        const groups = paletteGroups(this.items(), {query: this.search.value, place: "any", lang: this.lang});
        for (const g of groups) {
            const head = el("div", "lx-palette-group", g.group);
            this.paletteList.append(head);
            for (const item of g.items) {
                const it = el("div", `lx-palette-item lx-cat-${item.c}`, itemHeading(item, this.view()));
                it.title = (this.labels && item.title ? item.label + "\n" : "") + (item.sig ? item.sig + "\n" : "") + docText(item, this.lang);
                it.draggable = true;
                it.addEventListener("dragstart", e => {
                    dragging = {type: "palette", item};
                    e.dataTransfer.setData("text/plain", item.stmt || item.expr || "");
                    e.dataTransfer.effectAllowed = "copy";
                });
                this.paletteList.append(it);
            }
        }
    }

    // ---------- 描く ----------

    render() {
        const scroll = this.canvas.scrollTop;
        this.canvas.innerHTML = "";
        const s = this.session;
        if (!s || !s.index.root) {
            this.canvas.append(el("div", "lx-note", this.t.waiting));
            return;
        }
        if (!this.syntaxOk || !s.isCurrent()) this.canvas.append(el("div", "lx-note lx-warn", this.t.syntax));
        this.diagnostics = visibleDiagnostics(s.index, s.diagnostics, this.view());
        const program = s.index.root;
        for (const row of program.rows) for (const part of row) {
            if (part.t === "body") this.canvas.append(this.renderBody(part, "/0.0"));
        }
        this.canvas.scrollTop = scroll;
        this.extractBtn.disabled = !this.selection;
    }

    renderBody(part, path) {
        const box = el("div", "lx-body");
        const items = part.items;
        box.append(this.dropZone(part.list, 0));
        items.forEach((item, i) => {
            box.append(this.renderBlock(item, `${path}/${i}`, {list: part.list, index: i}));
            box.append(this.dropZone(part.list, i + 1));
        });
        return box;
    }

    /** 文の間の帯（運ぶ先・クリックで追加の検索）。 */
    dropZone(list, index) {
        const z = el("div", "lx-drop");
        z.title = this.t.insertHere;
        z.addEventListener("dragover", e => {
            if (!dragging) return;
            if ((dragging.type === "palette" && dragging.item.stmt) || dragging.type === "stmt") {
                e.preventDefault();
                z.classList.add("lx-drop-ok");
            }
        });
        z.addEventListener("dragleave", () => z.classList.remove("lx-drop-ok"));
        z.addEventListener("drop", e => {
            e.preventDefault();
            z.classList.remove("lx-drop-ok");
            const d = dragging;
            dragging = null;
            if (!d) return;
            if (d.type === "palette") this.run(this.session.apply(Ops.insert(list, index, d.item.stmt, d.item.task)));
            else if (d.type === "stmt") this.run(this.session.apply(Ops.move(d.node, list, index)));
        });
        z.addEventListener("click", e => {
            e.stopPropagation();
            this.openPopup(z, {place: "stmt"}, (code, task) => Ops.insert(list, index, code, task));
        });
        return z;
    }

    renderBlock(view, path, at) {
        const s = this.session;
        const diagnostics = this.diagnostics;
        const b = el("div", `lx-block lx-cat-${view.c} ${view.st ? "lx-stmt" : "lx-expr"}`);
        b.dataset.id = view.id;
        const diags = diagnostics.get(view.id) || [];
        if (at && this.selection && this.selection.list === at.list && at.index >= this.selection.from && at.index <= this.selection.to) {
            b.classList.add("lx-selected");
        }
        for (const c of view.lc || []) b.append(el("div", "lx-comment", "// " + c));
        const hasBody = view.rows.some(r => r.some(p => p.t === "body"));
        const folded = hasBody && s.isFolded(path);
        const caption = this.labels ? captionLines(view, this.lang) : null;
        if (caption) this.renderCaption(b, view, caption, path, folded);
        else view.rows.forEach((row, r) => {
            const line = el("div", "lx-row");
            row.forEach((part, p) => {
                const node = this.renderPart(part, view, `${path}/${r}.${p}`, folded);
                if (node) line.append(node);
            });
            if (line.childNodes.length) b.append(line);
        });
        for (const c of [...(view.dc || []), ...(view.tc || [])]) b.append(el("div", "lx-comment", "// " + c));
        const allDiags = [...diags];
        // 名前の部品に付いた診断もこのブロックに出す
        view.rows.forEach(row => row.forEach(part => {
            if ((part.t === "name" || part.t === "var") && diagnostics.has(part.node)) allDiags.push(...diagnostics.get(part.node));
        }));
        if (allDiags.length) {
            b.classList.add(allDiags.some(d => d.severity === "error") ? "lx-has-error" : "lx-has-warning");
            const mark = el("span", "lx-diag", "!");
            mark.title = allDiags.map(d => d.message).join("\n");
            b.prepend(mark);
        }
        if (view.ty) b.title = view.ty;
        if (view.st && at) this.statementControls(b, view, path, at, hasBody, folded);
        else if (!view.st) this.expressionControls(b, view);
        return b;
    }

    /** ラベルの行を描く。欄・札・文の並びは rows の部品そのものなので、操作はコードの形と同じ。 */
    renderCaption(b, view, lines, path, folded) {
        for (const pieces of lines) {
            const line = el("div", "lx-row");
            for (const p of pieces) {
                if (p.at) {
                    let at = path;
                    for (let i = 0; i < p.at.length; i += 2) at += `/${p.at[i]}.${p.at[i + 1]}`;
                    const node = this.renderPart(partAt(view, p.at), view, at, folded);
                    if (node) line.append(node);
                } else if (p.rc) {
                    line.append(this.renderSlot({t: "slot", role: "receiver", b: view.cap.rc}, `${path}/rc`));
                } else if (p.n) {
                    const d = el("span", "lx-default", p.v);
                    d.title = `${p.ty} ${p.n} = ${p.v}`;
                    line.append(d);
                } else {
                    line.append(el("span", "lx-word", p.w.trim()));
                }
            }
            if (line.childNodes.length) b.append(line);
        }
        if (view.cap.dt) {
            const more = el("span", "lx-details", "⋯");
            more.title = this.t.omitted + "\n" + view.cap.dt.map(d => `${d.n} = ${d.v}`).join("\n");
            (b.querySelector(":scope > .lx-row") || b).append(more);
        }
    }

    statementControls(b, view, path, at, hasBody, folded) {
        const tools = el("span", "lx-tools");
        if (hasBody) {
            tools.append(button(folded ? "▸" : "▾", e => {
                e.stopPropagation();
                this.session.toggleFold(path);
                this.render();
            }, "lx-tool"));
        }
        tools.append(button("✕", e => {
            e.stopPropagation();
            this.run(this.session.apply(Ops.remove(view.id)));
        }, "lx-tool"));
        b.prepend(tools);
        b.draggable = true;
        b.addEventListener("dragstart", e => {
            e.stopPropagation();
            dragging = {type: "stmt", node: view.id};
            e.dataTransfer.setData("text/plain", this.session.sourceOf(view));
            e.dataTransfer.effectAllowed = "move";
        });
        b.addEventListener("click", e => {
            if (!(e.shiftKey || e.ctrlKey || e.metaKey)) return;
            e.stopPropagation();
            this.select(at);
        });
        b.addEventListener("dblclick", e => {
            if (e.target !== b && !e.target.classList.contains("lx-row")) return;
            e.stopPropagation();
            this.editText(b, view);
        });
    }

    expressionControls(b, view) {
        b.draggable = true;
        b.addEventListener("dragstart", e => {
            e.stopPropagation();
            dragging = {type: "expr", code: this.session.sourceOf(view)};
            e.dataTransfer.setData("text/plain", dragging.code);
            e.dataTransfer.effectAllowed = "copy";
        });
        b.addEventListener("dblclick", e => {
            e.stopPropagation();
            this.editText(b, view);
        });
    }

    renderPart(part, owner, path, folded) {
        switch (part.t) {
            case "text":
                return el("span", `lx-${part.style}`, part.v);
            case "name": {
                const n = el("span", `lx-name lx-name-${part.role}`, part.v);
                n.addEventListener("dblclick", e => {
                    e.stopPropagation();
                    this.inlineEdit(n, part.v, code => Ops.replace(part.node, code));
                });
                return n;
            }
            case "var": {
                const v = el("span", "lx-var", part.v);
                v.title = (part.ty || "") + (part.kind ? ` (${part.kind})` : "");
                v.draggable = true;
                v.addEventListener("dragstart", e => {
                    e.stopPropagation();
                    dragging = {type: "var", variable: part};
                    e.dataTransfer.setData("text/plain", part.v);
                    e.dataTransfer.effectAllowed = "copy";
                });
                v.addEventListener("dblclick", e => {
                    e.stopPropagation();
                    const name = window.prompt(this.t.renameTo, part.v);
                    if (name && name !== part.v) this.run(this.rename(part.node, name.trim()));
                });
                return v;
            }
            case "slot":
                return this.renderSlot(part, path);
            case "body":
                if (folded) {
                    const f = el("div", "lx-folded", `… ${part.items.length} ${this.t.blocks}`);
                    return f;
                }
                return this.renderBody(part, path);
        }
        return null;
    }

    renderSlot(part, path) {
        const slot = el("span", "lx-slot");
        if (!part.b) {
            slot.classList.add("lx-slot-empty");
            return slot;
        }
        const child = part.b;
        slot.append(this.renderBlock(child, path, null));
        const more = button("…", e => {
            e.stopPropagation();
            this.openPopup(slot, {place: "expr", target: child}, (code, task) => Ops.replace(child.id, code, task));
        }, "lx-slot-menu");
        more.title = this.t.slotMenu;
        slot.append(more);
        slot.addEventListener("dragover", e => {
            if (!dragging) return;
            const ok = (dragging.type === "palette" && dragging.item.expr) || dragging.type === "expr"
                || (dragging.type === "var" && canDropVar(dragging.variable, child));
            if (ok) {
                e.preventDefault();
                e.stopPropagation();
                slot.classList.add("lx-drop-ok");
            }
        });
        slot.addEventListener("dragleave", () => slot.classList.remove("lx-drop-ok"));
        slot.addEventListener("drop", e => {
            const d = dragging;
            if (!d) return;
            e.preventDefault();
            e.stopPropagation();
            slot.classList.remove("lx-drop-ok");
            dragging = null;
            let code = null;
            const task = d.type === "palette" && d.item.task;
            if (d.type === "palette") code = d.item.expr;
            else if (d.type === "expr") code = d.code;
            else if (d.type === "var" && canDropVar(d.variable, child)) code = d.variable.v;
            if (code !== null) this.run(this.session.apply(Ops.replace(child.id, code, task)));
        });
        return slot;
    }

    // ---------- 文字で書き換える ----------

    inlineEdit(anchor, initial, makeOp) {
        const input = el("input", "lx-inline");
        input.value = initial;
        input.size = Math.max(4, initial.length + 2);
        anchor.replaceWith(input);
        input.focus();
        input.select();
        let done = false;
        const finish = commit => {
            if (done) return;
            done = true;
            if (commit && input.value !== initial) this.run(this.session.apply(makeOp(input.value)));
            else this.render();
        };
        input.addEventListener("keydown", e => {
            if (e.key === "Enter") finish(true);
            else if (e.key === "Escape") finish(false);
        });
        input.addEventListener("blur", () => finish(true));
    }

    editText(block, view) {
        const initial = this.session.sourceOf(view);
        const area = el("textarea", "lx-inline-area");
        area.value = initial;
        area.rows = Math.min(12, initial.split("\n").length + 1);
        block.replaceWith(area);
        area.focus();
        let done = false;
        const finish = commit => {
            if (done) return;
            done = true;
            if (commit && area.value !== initial) this.run(this.session.apply(Ops.replace(view.id, area.value)));
            else this.render();
        };
        area.addEventListener("keydown", e => {
            if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) finish(true);
            else if (e.key === "Escape") finish(false);
        });
        area.addEventListener("blur", () => finish(true));
    }

    // ---------- 検索して追加・置き換え ----------

    openPopup(anchor, {place, target = null}, makeOp) {
        this.closePopup();
        const pop = el("div", "lx-popup");
        const input = el("input", "lx-search");
        input.placeholder = this.t.search;
        const list = el("div", "lx-popup-list");
        pop.append(input, list);
        const fill = () => {
            list.innerHTML = "";
            const q = input.value.toLowerCase();
            let count = 0;
            if (target) {
                const vars = varsInScope(this.session.index, target).filter(v => v.kind !== "function" || v.v !== "Main")
                    .filter(v => !q || v.v.toLowerCase().includes(q));
                if (vars.length) list.append(el("div", "lx-palette-group", this.t.variables));
                for (const v of vars) {
                    list.append(this.popupItem(v.v + (v.ty ? " : " + v.ty : ""), "variable", () => makeOp(v.v)));
                    count++;
                }
            }
            for (const g of paletteGroups(this.items(), {query: input.value, place, lang: this.lang})) {
                list.append(el("div", "lx-palette-group", g.group));
                for (const item of g.items) {
                    list.append(this.popupItem(itemHeading(item, this.view()), item.c, () => makeOp(place === "stmt" ? item.stmt : item.expr, item.task), docText(item, this.lang)));
                    count++;
                }
            }
            if (!count) list.append(el("div", "lx-note", this.t.noMatch));
        };
        input.addEventListener("input", fill);
        input.addEventListener("keydown", e => {
            if (e.key === "Escape") this.closePopup();
            if (e.key === "Enter") {
                const first = list.querySelector(".lx-popup-item");
                if (first) first.click();
            }
        });
        fill();
        const r = anchor.getBoundingClientRect();
        const host = this.root.getBoundingClientRect();
        pop.style.left = Math.max(0, r.left - host.left) + "px";
        pop.style.top = (r.bottom - host.top + 2) + "px";
        this.root.append(pop);
        this.popup = pop;
        input.focus();
    }

    popupItem(label, category, makeOp, doc = "") {
        const it = el("div", `lx-popup-item lx-cat-${category}`, label);
        if (doc) it.title = doc;
        it.addEventListener("click", e => {
            e.stopPropagation();
            this.closePopup();
            this.run(this.session.apply(makeOp()));
        });
        return it;
    }

    closePopup() {
        if (this.popup) this.popup.remove();
        this.popup = null;
    }

    // ---------- 選択と切り出し ----------

    select(at) {
        const sel = this.selection;
        if (sel && sel.list === at.list) {
            const from = Math.min(sel.from, at.index);
            const to = Math.max(sel.to, at.index);
            this.selection = (from === sel.from && to === sel.to && sel.from === sel.to && sel.from === at.index) ? null : {list: at.list, from, to};
        } else {
            this.selection = {list: at.list, from: at.index, to: at.index};
        }
        this.render();
    }

    extractSelection() {
        const sel = this.selection;
        if (!sel) return;
        const name = window.prompt(this.t.extractName, "extracted");
        if (!name) return;
        this.run(this.session.extract(sel.list, sel.from, sel.to, name.trim()));
    }

    // ---------- 結果 ----------

    /** 名前の変更。ほかのファイルも変わるなら、確かめてからまとめて保存する（PC-7b）。 */
    async rename(node, name) {
        const r = await this.session.rename(node, name);
        if (!r || r.ok || r.reason !== "other_files" || !window.confirm(this.t.renameOthers + "\n" + r.detail)) return r;
        return this.session.rename(node, name, true);
    }

    async run(promise) {
        let r;
        try {
            r = await promise;
        } catch (e) {
            this.notify(String(e && e.message || e), "error");
            return;
        }
        if (r && r.ok) {
            this.selection = null;
            this.render();
            return;
        }
        const reason = r ? r.reason : "unknown";
        this.notify(reasonText(reason, this.lang) + (r && r.detail ? `\n(${r.detail})` : ""), reason === "stale" ? "warning" : "error");
        this.render();
    }
}

function el(tag, cls, text) {
    const n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text !== undefined) n.textContent = text;
    return n;
}

function button(label, onClick, cls = "btn-secondary lx-btn") {
    const b = el("button", cls, label);
    b.type = "button";
    b.addEventListener("click", onClick);
    return b;
}
