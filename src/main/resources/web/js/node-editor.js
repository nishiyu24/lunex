// ビヘイビアツリーエディタ（entity.html）。COMPILATION_SPEC §10.5 PT。
//
// ノード一覧はエディタカタログの btNodes（ノード台帳）から作る。出力は bt.* で木を組み立てて mob.setTree で載せる Lua で、
// 木そのものは末尾の --[==[@BT_TREE_DATA ...]==] に JSON で残し、読み込み時はそこから復元する。
// 旧ステートマシンエディタの --[[@NODE_GRAPH_DATA]] は読み込めない（Goal は廃止。木で組み直す）。

const KINDS = ["composite", "decorator", "condition", "action"];
const KIND_ICONS = {composite: "◆", decorator: "◇", condition: "?", action: "▶"};
const DATA_TAG = "@BT_TREE_DATA";

function el(tag, attrs = {}, ...children) {
    const e = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs)) {
        if (v === undefined || v === null || v === false) continue;
        if (k === "class") e.className = v;
        else if (k === "text") e.textContent = v;
        else if (k.startsWith("on")) e.addEventListener(k.substring(2), v);
        else e.setAttribute(k, v === true ? "" : v);
    }
    for (const c of children.flat()) {
        if (c === null || c === undefined || c === false) continue;
        e.appendChild(typeof c === "string" ? document.createTextNode(c) : c);
    }
    return e;
}

function luaString(s) {
    return '"' + String(s).replace(/\\/g, "\\\\").replace(/"/g, '\\"').replace(/\n/g, "\\n").replace(/\r/g, "\\r") + '"';
}

function isIdentifier(s) {
    return /^[A-Za-z_][A-Za-z0-9_]*$/.test(s);
}

export const NodeEditor = {
    defs: {},          // lua 名 → カタログのノード定義
    mcLang: "en_us",
    entityGroups: [],
    behaviors: [],

    root: null,        // {uid, type, label, params: {name: 文字列}, children: [...]}
    replace: false,
    inputs: "",
    selected: null,
    nextUid: 1,
    notice: "",
    filter: "",

    els: {},

    t(ja, en) {
        return this.mcLang.startsWith("ja") ? ja : en;
    },

    init(payload) {
        this.mcLang = payload.mcLang || "en_us";
        this.defs = {};
        for (const def of payload.btNodes || []) this.defs[def.lua] = def;
        this.entityGroups = payload.btEntityGroups || [];
        this.behaviors = payload.btBehaviors || [];

        if (payload.registries) {
            this.createDataList("dl-entities", [...this.entityGroups, ...payload.registries.entities]);
            this.createDataList("dl-blocks", payload.registries.blocks);
            this.createDataList("dl-items", payload.registries.items);
        }
        this.createDataList("dl-bt-behaviors", this.behaviors);
        this.createDataList("dl-bt-policy", ["all", "any"]);
        this.createDataList("dl-bt-slot", ["input", "fuel"]);
        this.createDataList("dl-bt-filter", ["attackable", "breedable", "pickable"]);
        this.createDataList("dl-bt-keys", []);

        const toolbar = document.getElementById("node-toolbar");
        if (toolbar) toolbar.remove();
        const container = document.getElementById("node-container");
        container.innerHTML = "";

        this.els.palette = el("div", {class: "bt-palette"});
        this.els.tree = el("div", {class: "bt-tree", tabindex: "0"});
        this.els.problems = el("div", {class: "bt-problems"});
        this.els.inspector = el("div", {class: "bt-inspector"});
        this.els.replace = el("input", {type: "checkbox", onchange: e => this.replace = e.target.checked});
        this.els.inputs = el("input", {
            type: "text", placeholder: "home, spot",
            oninput: e => {
                this.inputs = e.target.value;
                this.refreshKeys();
                this.validateAndShow();
            }
        });
        const options = el("div", {class: "bt-options"},
            el("label", {title: this.t("オンにするとビヘイビアの木を使わず、この木だけで動きます", "When on, only this tree runs (the behaviors' trees are ignored)")},
                this.els.replace, " " + this.t("ビヘイビアを置き換える", "Replace behaviors")),
            el("label", {text: this.t("Lua で入れる黒板のキー:", "Blackboard inputs:")}),
            this.els.inputs,
            el("button", {class: "btn-secondary", text: this.t("全消去", "Clear"), onclick: () => this.loadLua("")}));
        container.appendChild(el("div", {class: "bt-layout"},
            this.els.palette,
            el("div", {class: "bt-center"}, options, this.els.tree, this.els.problems),
            this.els.inspector));

        this.els.tree.addEventListener("keydown", e => {
            if (!this.selected) return;
            if (e.key === "Delete") this.removeSelected();
            else if (e.key === "ArrowUp" && e.altKey) this.moveSelected(-1);
            else if (e.key === "ArrowDown" && e.altKey) this.moveSelected(1);
            else return;
            e.preventDefault();
        });

        this.renderPalette();
        this.loadLua("");
    },

    createDataList(id, items) {
        let dl = document.getElementById(id);
        if (!dl) {
            dl = document.createElement("datalist");
            dl.id = id;
            document.body.appendChild(dl);
        }
        dl.replaceChildren(...items.map(i => el("option", {value: i})));
    },

    // ==========================================
    // モデル
    // ==========================================

    newNode(type) {
        return {uid: this.nextUid++, type, label: "", params: {}, children: []};
    },

    parentOf(target, node = this.root) {
        if (!node) return null;
        for (const c of node.children) {
            if (c === target) return node;
            const p = this.parentOf(target, c);
            if (p) return p;
        }
        return null;
    },

    canTakeChild(node) {
        const def = this.defs[node.type];
        if (!def) return false;
        return def.maxChildren < 0 || node.children.length < def.maxChildren;
    },

    /** パレットのノードを足す: 選択中のノードの子へ。入らなければ選択中のノードの後ろへ。木が空なら根にする。 */
    addFromPalette(type) {
        const node = this.newNode(type);
        if (!this.root) {
            this.root = node;
        } else {
            const target = this.selected || this.root;
            if (this.canTakeChild(target)) {
                target.children.push(node);
            } else {
                const parent = this.parentOf(target);
                if (!parent || !this.canTakeChild(parent)) {
                    this.flash(this.t("ここには足せません。子を持てるノード（◆ / ◇）を選んでください", "Cannot add here: select a node that takes children (◆ / ◇)"));
                    return;
                }
                parent.children.splice(parent.children.indexOf(target) + 1, 0, node);
            }
        }
        this.selected = node;
        this.render();
    },

    /** 選択中のノードを、新しい組み立て・修飾ノードで包む。 */
    wrapSelected(type) {
        const target = this.selected;
        if (!target || !type) return;
        const wrapper = this.newNode(type);
        wrapper.children.push(target);
        const parent = this.parentOf(target);
        if (parent) parent.children[parent.children.indexOf(target)] = wrapper;
        else this.root = wrapper;
        this.selected = wrapper;
        this.render();
    },

    removeSelected() {
        const target = this.selected;
        if (!target) return;
        const parent = this.parentOf(target);
        if (parent) {
            const i = parent.children.indexOf(target);
            parent.children.splice(i, 1);
            this.selected = parent.children[Math.min(i, parent.children.length - 1)] || parent;
        } else {
            this.root = null;
            this.selected = null;
        }
        this.render();
    },

    moveSelected(delta) {
        const parent = this.selected && this.parentOf(this.selected);
        if (!parent) return;
        const i = parent.children.indexOf(this.selected);
        const j = i + delta;
        if (j < 0 || j >= parent.children.length) return;
        [parent.children[i], parent.children[j]] = [parent.children[j], parent.children[i]];
        this.render();
    },

    // ==========================================
    // 検証（サーバーの BehaviorTree.validate と同じ観点の、エディタで分かる範囲）
    // ==========================================

    inputKeys() {
        return this.inputs.split(",").map(s => s.trim()).filter(s => s.length > 0);
    },

    writtenKeys(node = this.root, out = new Set(["destination", ...this.inputKeys()])) {
        if (!node) return out;
        const def = this.defs[node.type];
        if (def) {
            for (const p of def.params) {
                if (p.key && p.key.startsWith("write:") && node.params[p.name]) out.add(node.params[p.name]);
            }
        }
        node.children.forEach(c => this.writtenKeys(c, out));
        return out;
    },

    problemsOf(node, written) {
        const def = this.defs[node.type];
        if (!def) return [this.t(`未登録のノード ${node.type}`, `Unknown node ${node.type}`)];
        const out = [];
        const n = node.children.length;
        if (n < def.minChildren || (def.maxChildren >= 0 && n > def.maxChildren)) {
            const range = def.maxChildren < 0 ? `${def.minChildren}+` : (def.minChildren === def.maxChildren ? `${def.minChildren}` : `${def.minChildren}..${def.maxChildren}`);
            out.push(this.t(`${def.lua}: 子は ${range} 個（今は ${n} 個）`, `${def.lua}: needs ${range} children (has ${n})`));
        }
        for (const p of def.params) {
            const v = (node.params[p.name] ?? "").trim();
            if (v === "") {
                if (p.required) out.push(this.t(`${def.lua}: 引数 ${p.name} は必須`, `${def.lua}: ${p.name} is required`));
                continue;
            }
            if (p.type === "num" && !isFinite(Number(v))) out.push(this.t(`${def.lua}: 引数 ${p.name} は数値`, `${def.lua}: ${p.name} must be a number`));
            if (p.type === "bool" && v !== "true" && v !== "false") out.push(this.t(`${def.lua}: 引数 ${p.name} は true / false`, `${def.lua}: ${p.name} must be true or false`));
            if (p.key && p.key.startsWith("read:") && !written.has(v)) {
                out.push(this.t(`${def.lua}: 黒板のキー "${v}" を書くノードがない（Lua で入れるなら上の欄へ）`,
                    `${def.lua}: no node writes the blackboard key "${v}" (list it above if Lua sets it)`));
            }
        }
        return out;
    },

    collectProblems(node = this.root, written = this.writtenKeys(), out = new Map()) {
        if (!node) return out;
        const p = this.problemsOf(node, written);
        if (p.length) out.set(node, p);
        node.children.forEach(c => this.collectProblems(c, written, out));
        return out;
    },

    validateAndShow() {
        const problems = this.collectProblems();
        this.els.problems.replaceChildren(...[...problems.values()].flat().map(msg => el("div", {text: "⚠ " + msg})));
        this.els.tree.querySelectorAll(".bt-row").forEach(row => {
            const node = this.nodeByUid(Number(row.dataset.uid));
            row.classList.toggle("invalid", !!node && problems.has(node));
        });
        return problems;
    },

    nodeByUid(uid, node = this.root) {
        if (!node) return null;
        if (node.uid === uid) return node;
        for (const c of node.children) {
            const found = this.nodeByUid(uid, c);
            if (found) return found;
        }
        return null;
    },

    refreshKeys() {
        this.createDataList("dl-bt-keys", [...this.writtenKeys()]);
    },

    flash(message) {
        this.els.problems.replaceChildren(el("div", {text: "ℹ " + message}));
        setTimeout(() => this.validateAndShow(), 2500);
    },

    // ==========================================
    // 描画
    // ==========================================

    renderPalette() {
        const search = el("input", {
            type: "text", placeholder: this.t("ノードを検索", "Search nodes"), value: this.filter,
            oninput: e => {
                this.filter = e.target.value.toLowerCase();
                this.renderPaletteList(list);
            }
        });
        const list = el("div");
        this.els.palette.replaceChildren(search, list);
        this.renderPaletteList(list);
    },

    renderPaletteList(list) {
        const titles = {
            composite: this.t("組み立て", "Composites"), decorator: this.t("修飾", "Decorators"),
            condition: this.t("条件", "Conditions"), action: this.t("行動", "Actions")
        };
        const groups = [];
        for (const kind of KINDS) {
            const items = Object.values(this.defs)
                .filter(d => d.kind === kind)
                .filter(d => !this.filter || d.lua.toLowerCase().includes(this.filter) || this.desc(d).toLowerCase().includes(this.filter));
            if (!items.length) continue;
            groups.push(el("div", {class: "bt-group-title", text: titles[kind]}));
            for (const d of items) {
                groups.push(el("div", {
                        class: `bt-palette-item bt-kind-${kind}`, title: this.desc(d),
                        onclick: () => this.addFromPalette(d.lua)
                    },
                    `${KIND_ICONS[kind]} ${d.lua}`, el("small", {text: this.desc(d)})));
            }
        }
        list.replaceChildren(...groups);
    },

    desc(def) {
        return (this.mcLang.startsWith("ja") ? def.desc : def.descEn) || "";
    },

    render() {
        this.refreshKeys();
        if (this.notice) {
            this.els.tree.replaceChildren(el("div", {class: "bt-notice", text: this.notice}));
        } else if (!this.root) {
            this.els.tree.replaceChildren(el("div", {
                class: "bt-empty",
                text: this.t("左の一覧からノードを選ぶと根になります。根には bt.selector や bt.priority がおすすめです。",
                    "Pick a node on the left to make it the root. bt.selector or bt.priority make good roots.")
            }));
        } else {
            this.els.tree.replaceChildren(this.renderNode(this.root));
        }
        this.renderInspector();
        this.validateAndShow();
    },

    renderNode(node) {
        const def = this.defs[node.type];
        const kind = def ? def.kind : "action";
        const params = def ? def.params
            .filter(p => (node.params[p.name] ?? "") !== "")
            .map(p => `${p.name}=${node.params[p.name]}`).join(", ") : "";
        const row = el("div", {
                class: `bt-row bt-kind-${kind}` + (node === this.selected ? " selected" : ""),
                "data-uid": String(node.uid),
                onclick: e => {
                    e.stopPropagation();
                    this.selected = node;
                    this.render();
                    this.els.tree.focus();
                }
            },
            el("span", {text: KIND_ICONS[kind]}),
            node.label ? el("span", {class: "bt-label", text: `[${node.label}]`}) : null,
            el("span", {class: "bt-name", text: node.type}),
            params ? el("span", {class: "bt-params", text: `{ ${params} }`}) : null);
        if (!node.children.length) return el("div", {}, row);
        return el("div", {}, row, el("div", {class: "bt-children"}, node.children.map(c => this.renderNode(c))));
    },

    datalistFor(def, p) {
        if (p.key) return "dl-bt-keys";
        if (p.name === "block") return "dl-blocks";
        if (p.name === "item" || p.name === "result") return "dl-items";
        if (p.name === "type") return "dl-entities";
        if (p.name === "id" && def.lua === "bt.behavior") return "dl-bt-behaviors";
        if (p.name === "policy") return "dl-bt-policy";
        if (p.name === "slot") return "dl-bt-slot";
        if (p.name === "filter") return "dl-bt-filter";
        return null;
    },

    renderInspector() {
        const node = this.selected;
        if (!node) {
            this.els.inspector.replaceChildren(el("div", {
                class: "bt-empty",
                text: this.t("ノードを選ぶと引数を編集できます。Delete で削除、Alt+↑↓ で並べ替え。",
                    "Select a node to edit it. Delete removes it; Alt+Up/Down reorders.")
            }));
            return;
        }
        const def = this.defs[node.type];
        const parts = [el("div", {class: "bt-name", text: node.type}), el("div", {class: "bt-hint", text: def ? this.desc(def) : ""})];

        parts.push(el("div", {class: "bt-field"},
            el("label", {text: this.t("名前（実行中の枝に出る。省略可）", "Name (shown in the running path, optional)")}),
            el("input", {
                type: "text", value: node.label, placeholder: def ? def.name : "",
                oninput: e => {
                    node.label = e.target.value.trim();
                    this.rerenderTreeOnly();
                }
            })));

        for (const p of def ? def.params : []) {
            const hint = [p.type, p.required ? this.t("必須", "required") : `${this.t("既定", "default")}: ${JSON.stringify(p.default ?? "")}`];
            if (p.key) hint.push(p.key.startsWith("write:") ? this.t(`黒板へ書く（${p.key.substring(6)}）`, `writes the blackboard (${p.key.substring(6)})`)
                : this.t(`黒板から読む（${p.key.substring(5)}）`, `reads the blackboard (${p.key.substring(5)})`));
            const list = this.datalistFor(def, p);
            const input = p.type === "bool"
                ? el("select", {
                    onchange: e => {
                        node.params[p.name] = e.target.value;
                        this.rerenderTreeOnly();
                    }
                }, ...["", "true", "false"].map(v => el("option", {value: v, text: v || this.t("（既定）", "(default)"), selected: (node.params[p.name] ?? "") === v})))
                : el("input", {
                    type: "text", value: node.params[p.name] ?? "", list,
                    placeholder: p.default !== undefined ? String(p.default) : "",
                    oninput: e => {
                        node.params[p.name] = e.target.value;
                        this.rerenderTreeOnly();
                    }
                });
            parts.push(el("div", {class: "bt-field"}, el("label", {text: p.name}), input, el("div", {class: "bt-hint", text: hint.join(" · ")})));
        }

        const wrappers = Object.values(this.defs).filter(d => (d.kind === "composite" || d.kind === "decorator") && (d.maxChildren < 0 || d.maxChildren >= 1));
        parts.push(el("div", {class: "bt-field"},
            el("label", {text: this.t("包む", "Wrap with")}),
            el("select", {onchange: e => this.wrapSelected(e.target.value)},
                el("option", {value: "", text: "—"}),
                ...wrappers.map(d => el("option", {value: d.lua, text: d.lua})))));

        parts.push(el("div", {class: "bt-buttons"},
            el("button", {class: "btn-secondary", text: "↑", onclick: () => this.moveSelected(-1)}),
            el("button", {class: "btn-secondary", text: "↓", onclick: () => this.moveSelected(1)}),
            el("button", {class: "btn-secondary", text: this.t("削除", "Delete"), onclick: () => this.removeSelected()})));
        this.els.inspector.replaceChildren(...parts);
    },

    /** 入力中はフォーカスを失わないよう、木だけ描き直す。 */
    rerenderTreeOnly() {
        this.refreshKeys();
        if (this.root) this.els.tree.replaceChildren(this.renderNode(this.root));
        this.validateAndShow();
    },

    // ==========================================
    // Lua 生成・読み込み
    // ==========================================

    nodeToLua(node, indent) {
        const def = this.defs[node.type];
        const pad = "    ".repeat(indent);
        const fields = [];
        for (const p of def.params) {
            const raw = (node.params[p.name] ?? "").trim();
            if (raw === "") continue;
            const value = p.type === "num" ? String(Number(raw)) : p.type === "bool" ? raw : luaString(raw);
            fields.push(isIdentifier(p.name) ? `${p.name} = ${value}` : `[${luaString(p.name)}] = ${value}`);
        }
        let code;
        if (!node.children.length) {
            code = fields.length ? `${node.type}{ ${fields.join(", ")} }` : `${node.type}()`;
        } else {
            const inner = "    ".repeat(indent + 1);
            const items = [...fields.map(f => inner + f), ...node.children.map(c => inner + this.nodeToLua(c, indent + 1))];
            code = `${node.type}{\n${items.join(",\n")}\n${pad}}`;
        }
        return node.label ? `bt.named(${luaString(node.label)}, ${code})` : code;
    },

    toData(node) {
        return {type: node.type, label: node.label, params: node.params, children: node.children.map(c => this.toData(c))};
    },

    fromData(data) {
        const node = this.newNode(String(data.type));
        node.label = data.label ? String(data.label) : "";
        for (const [k, v] of Object.entries(data.params || {})) node.params[k] = String(v);
        node.children = (data.children || []).map(c => this.fromData(c));
        return node;
    },

    generateLua() {
        if (this.notice) throw new Error(this.notice);
        if (!this.root) throw new Error(this.t("木が空です", "The tree is empty"));
        const problems = this.collectProblems();
        if (problems.size) throw new Error([...problems.values()].flat().slice(0, 5).join("\n"));

        const options = [`replace = ${this.replace}`];
        const inputs = this.inputKeys();
        if (inputs.length) options.push(`inputs = { ${inputs.map(luaString).join(", ")} }`);
        const data = JSON.stringify({version: 1, replace: this.replace, inputs, root: this.toData(this.root)}, null, 2)
            .replace(/]==]/g, "\\u005d==]"); // 長括弧の終わりと重ならないように（文字列の中にしか現れない）

        return "-- Behavior tree generated by the Lunex tree editor (bt.* / mob.setTree)\n"
            + `local tree = ${this.nodeToLua(this.root, 0)}\n\n`
            + `mob.setTree(tree, { ${options.join(", ")} })\n\n`
            + `--[==[${DATA_TAG}\n${data}\n]==]\n`;
    },

    loadLua(code) {
        this.root = null;
        this.selected = null;
        this.notice = "";
        this.replace = false;
        this.inputs = "";
        const text = code || "";
        const match = text.match(/--\[(=*)\[@BT_TREE_DATA\s*([\s\S]*?)\]\1\]/);
        if (match) {
            try {
                const data = JSON.parse(match[2]);
                this.root = data.root ? this.fromData(data.root) : null;
                this.replace = !!data.replace;
                this.inputs = (data.inputs || []).join(", ");
            } catch (e) {
                console.error("BT data parse error:", e);
                this.notice = this.t("木のデータを読めませんでした: ", "Could not read the tree data: ") + e.message;
            }
        } else if (text.includes("@NODE_GRAPH_DATA")) {
            this.notice = this.t(
                "旧ステートマシンエディタ（Goal）のファイルです。Goal は廃止されたため、ビヘイビアツリーで組み直してください（「全消去」で新しい木を始められます）。",
                "This file was made with the old state machine editor (Goals), which were removed. Rebuild it as a behavior tree (use Clear to start a new tree).");
        } else if (text.trim() !== "") {
            this.notice = this.t(
                "このファイルはツリーエディタで作られていません。コードエディタ（machine.html）で開くか、「全消去」で新しい木を始めてください。",
                "This file was not made with the tree editor. Open it in the code editor, or use Clear to start a new tree.");
        }
        if (this.els.replace) {
            this.els.replace.checked = this.replace;
            this.els.inputs.value = this.inputs;
            this.render();
        }
    }
};
