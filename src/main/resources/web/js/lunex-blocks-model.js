// ブロック表示の状態とやり取り（PL-5。DESIGN_PLAN.md B §8.4）。
//
// DOM に依存しない（Node で試験する: src/test/js/lunex_script_check.mjs）。ブロックの形・型・変数の範囲・診断の付け先は
// Java が返す表示用データ（script_analyze の blocks）に入っている。ここでは次だけを受け持つ。
//   - 表示用データの索引（ID → ブロック、並び → 項目）と、診断をブロックへ振り分ける
//   - 変数の札をどの欄に置けるか（Java が返した範囲 from〜to に欄が入っているか）。置いた後の誤りは Java の型検査が出す
//   - パレットの検索（置く場所: 文の並び・式の欄）
//   - 操作（script_apply）と書き換え（script_refactor）を、表示に使った文字と鍵で送る。表示の後に文字が変わっていれば送らない
//   - 折りたたみ（位置の道筋で覚える。文字を変えても同じ場所なら保つ）

/** 表示用データを索引する。 */
export function indexView(root) {
    const byId = new Map();       // id → {view, parent（ブロック）, path}
    const lists = new Map();      // list → {items（ブロック）, owner（ブロック）, path}
    const vars = [];              // 変数の札（範囲付き）
    const slots = [];             // 中身のある式の欄 {view, owner, role}
    const walk = (view, parent, path) => {
        byId.set(view.id, {view, parent, path});
        if (view.cap && view.cap.rc) walk(view.cap.rc, view, `${path}/rc`); // 受け手（ラベルのときだけ見える。PK-1）
        (view.rows || []).forEach((row, r) => row.forEach((part, p) => {
            if (part.t === "slot" && part.b) {
                slots.push({view: part.b, owner: view, role: part.role});
                walk(part.b, view, `${path}/${r}.${p}`);
            } else if (part.t === "body") {
                lists.set(part.list, {items: part.items, owner: view, path: `${path}/${r}.${p}`});
                part.items.forEach((item, i) => walk(item, view, `${path}/${r}.${p}/${i}`));
            } else if (part.t === "var") {
                vars.push(part);
            } else if (part.t === "name") {
                if (!byId.has(part.node)) byId.set(part.node, {view: null, name: part, parent: view, path: `${path}/${r}.${p}`});
            }
        }));
    };
    if (root) walk(root, null, "");
    return {root, byId, lists, vars, slots};
}

/** ラベルの行（PK-1。ja で始まる言語なら日本語）。ラベルがなければ null で、コードの形（rows）を描く。 */
export function captionLines(view, lang) {
    if (!view.cap) return null;
    return (lang || "").toLowerCase().startsWith("ja") ? view.cap.ja : view.cap.en;
}

/** ラベルの部品 {at: [行, 位置, …]} が指す rows の部品（2 組目からは欄の中のブロックの rows）。 */
export function partAt(view, at) {
    let part = null;
    for (let i = 0, v = view; i < at.length; i += 2) {
        part = v.rows[at[i]][at[i + 1]];
        v = part.b;
    }
    return part;
}

/** 描くノードの ID。labels なら、ラベルのあるブロックはラベルに出る部品だけ。 */
export function drawnNodes(root, {labels = false, lang = "en"} = {}) {
    const out = new Set();
    const part = p => {
        if (p.t === "slot" && p.b) walk(p.b);
        else if (p.t === "body") p.items.forEach(walk);
        else if (p.t === "var" || p.t === "name") out.add(p.node);
    };
    const walk = view => {
        out.add(view.id);
        const lines = labels ? captionLines(view, lang) : null;
        if (!lines) view.rows.forEach(row => row.forEach(part));
        else lines.forEach(line => line.forEach(p => {
            if (p.at) part(partAt(view, p.at));
            else if (p.rc) walk(view.cap.rc);
        }));
    };
    if (root) walk(root);
    return out;
}

/** 診断を描くブロックごとに分ける。ラベルで見えない部品の診断は、見えている最も近い外側のブロックに出す（隠さない）。 */
export function visibleDiagnostics(index, diagnostics, options) {
    const drawn = drawnNodes(index.root, options);
    const out = new Map();
    for (const [node, list] of diagnostics) {
        let id = node;
        while (!drawn.has(id) && index.byId.has(id) && index.byId.get(id).parent) id = index.byId.get(id).parent.id;
        out.set(id, [...(out.get(id) || []), ...list]);
    }
    return out;
}

/** パレットの見出し（labels ならラベルの言葉。なければコードの形）。 */
export function itemHeading(item, {labels = false, lang = "en"} = {}) {
    if (!labels || !item.title) return item.label;
    return lang.toLowerCase().startsWith("ja") ? item.title.ja : item.title.en;
}

/** 診断を付け先のノードごとに分ける（node のない診断は 0 = プログラム）。 */
export function diagnosticsByNode(diagnostics) {
    const out = new Map();
    for (const d of diagnostics || []) {
        const node = typeof d.node === "number" ? d.node : 0;
        if (!out.has(node)) out.set(node, []);
        out.get(node).push(d);
    }
    return out;
}

/** 変数の札をこの欄（範囲 s〜e の式）に置けるか。範囲の外なら置かせない（for の i をループの外に置けない）。 */
export function canDropVar(variable, target) {
    return !!variable && !!target && variable.from <= target.s && target.e <= variable.to;
}

/** 欄の位置で使える変数（札の範囲に入るもの）。名前の重なりは内側（範囲の狭い方）を残す。 */
export function varsInScope(index, target) {
    const byName = new Map();
    for (const v of index.vars) {
        if (!canDropVar(v, target)) continue;
        const prev = byName.get(v.v);
        if (!prev || (v.to - v.from) < (prev.to - prev.from)) byName.set(v.v, v);
    }
    return [...byName.values()].sort((a, b) => a.v.localeCompare(b.v));
}

/** パレットの説明（ja で始まる言語なら日本語）。 */
export function docText(item, lang) {
    const d = item.doc || {};
    return (lang || "").toLowerCase().startsWith("ja") ? (d.ja || d.en || "") : (d.en || d.ja || "");
}

/**
 * パレットを見出しごとに並べる。place は "stmt"（文の並びに足す）か "expr"（式の欄に置く）。query は空白で区切った語（すべてを含む項目）。
 */
export function paletteGroups(palette, {query = "", place = "stmt", lang = "en"} = {}) {
    const words = query.toLowerCase().split(/\s+/).filter(Boolean);
    const groups = new Map();
    for (const item of palette || []) {
        if (place === "stmt" && !item.stmt) continue;
        if (place === "expr" && !item.expr) continue;
        const hay = `${item.label} ${itemHeading(item, {labels: true, lang})} ${item.group} ${docText(item, lang)} ${item.sig || ""}`.toLowerCase();
        if (!words.every(w => hay.includes(w))) continue;
        if (!groups.has(item.group)) groups.set(item.group, []);
        groups.get(item.group).push(item);
    }
    return [...groups.entries()].map(([group, items]) => ({group, items}));
}

export const Ops = {
    // task: Task を返す API（待てる所なら Java が await を付ける）
    insert: (list, index, code, task = false) => ({kind: "insert", list, index, code, ...(task ? {task} : {})}),
    move: (node, list, index) => ({kind: "move", node, list, index}),
    remove: node => ({kind: "delete", node}),
    replace: (node, code, task = false) => ({kind: "replace", node, code, ...(task ? {task} : {})}),
};

/**
 * ブロック表示 1 つの状態。表示に使った文字（text）と鍵（viewKey）を覚え、操作はその文字に対して送る。
 *
 * @param doc       ScriptDocument（apply・refactor）
 * @param editor    {getText(), getVersion(), setText(text)}（Monaco。setText は元に戻す履歴に残す）
 */
export class BlockSession {
    constructor({doc, editor}) {
        this.doc = doc;
        this.editor = editor;
        this.text = null;
        this.viewKey = null;
        this.index = indexView(null);
        this.diagnostics = new Map();
        this.folded = new Set();
        this.busy = false;
    }

    /** 解析・操作の応答（blocks があるもの）を受ける。text はその応答の文字。表示を変えたら true。 */
    accept(response, text) {
        if (!response || !response.blocks) return false;
        this.text = text;
        this.viewKey = response.viewKey;
        this.index = indexView(response.blocks);
        this.diagnostics = diagnosticsByNode(response.diagnostics);
        return true;
    }

    /** 表示が今の文字のものか（文字の表示で書き換えた後は、次の解析まで操作しない）。 */
    isCurrent() {
        return this.text !== null && this.editor.getText() === this.text;
    }

    /** 操作を送る。成功なら編集器の文字を書式化した文字に置き換える。結果 {ok, reason, detail, diagnostics}。 */
    async apply(op) {
        return this.send(version => this.doc.apply(this.text, version, this.viewKey, op));
    }

    /** 関数への切り出し（並び list の from〜to 番目）。 */
    async extract(list, from, to, name) {
        return this.send(version => this.doc.refactor(this.text, version, this.viewKey, {kind: "extract", list, from, to, name}));
    }

    /** 名前の変更。everywhere なら、補助クラスを使うほかのファイルも変えて保存する（なければ other_files で拒まれる）。 */
    async rename(node, name, everywhere = false) {
        return this.send(version => this.doc.refactor(this.text, version, this.viewKey, {kind: "rename", node, name, everywhere}));
    }

    async send(request) {
        if (!this.isCurrent()) return {ok: false, reason: "stale_view"};
        if (this.busy) return {ok: false, reason: "busy"};
        this.busy = true;
        try {
            const result = await request(this.editor.getVersion());
            if (!result) return {ok: false, reason: "stale"};
            if (!result.ok) return result;
            if (!this.isCurrent()) return {ok: false, reason: "stale_view"}; // 待つ間に文字が変わった（入力を上書きしない）
            this.editor.setText(result.text);
            this.accept(result.response, result.text);
            return {ok: true};
        } finally {
            this.busy = false;
        }
    }

    /** 折りたたみ（道筋で覚える）。 */
    toggleFold(path) {
        if (this.folded.has(path)) this.folded.delete(path);
        else this.folded.add(path);
    }

    isFolded(path) {
        return this.folded.has(path);
    }

    /** ブロックの元の文字（式の欄を文字で書き換えるときの初期値）。 */
    sourceOf(view) {
        return this.text === null || !view ? "" : this.text.slice(view.s, view.e);
    }
}

/** 拒まれた理由の説明（画面の通知に使う）。 */
export function reasonText(reason, lang) {
    const ja = (lang || "").toLowerCase().startsWith("ja");
    const m = {
        bad_code: ["その場所に置ける形ではありません", "That code does not fit there"],
        syntax: ["その場所では構文が成り立ちません", "That would break the syntax there"],
        bad_target: ["自分の中へは動かせません", "Cannot move a block into itself"],
        stale_view: ["文字が変わったので、ブロックを更新してからもう一度試してください", "The text changed; try again after the blocks refresh"],
        stale: ["新しい入力があったので取り消しました", "Cancelled because of newer input"],
        busy: ["前の操作の応答を待っています", "Waiting for the previous operation"],
        assigns_outer: ["外側の変数へ代入しているので切り出せません", "Cannot extract: it assigns to an outer variable"],
        used_after: ["範囲で宣言した名前を後で使っています", "Cannot extract: a name declared there is used later"],
        return: ["return があるので切り出せません", "Cannot extract: it contains return"],
        jump: ["範囲の外へ抜ける break・continue があります", "Cannot extract: break/continue leaves the range"],
        local_function: ["外側のローカル関数を使っています", "Cannot extract: it uses an outer local function"],
        reassigned_outer: ["後で変わる外側の変数を、ラムダか await の後で読んでいます", "Cannot extract: an outer variable that changes later is read by a lambda or after await"],
        unnamed_type: ["引数の型を書けません（オブジェクトの形など）", "Cannot extract: a parameter type cannot be written"],
        type_changed: ["切り出すと型の誤りが出ます", "Cannot extract: the result would not type-check"],
        top_level: ["一番外側の宣言は切り出せません", "Cannot extract top-level declarations"],
        has_errors: ["誤りを直してから切り出してください", "Fix the errors first"],
        name_in_use: ["その名前はもう使われています", "That name is already used"],
        bad_name: ["名前に使えない文字です", "That is not a valid name"],
        captured: ["別の名前を隠す（隠される）ので変えられません", "Renaming would capture or shadow another name"],
        other_files: ["ほかのファイルでも使っている名前です", "Other files use this name too"],
        other_file_syntax: ["ほかのファイルに構文の誤りがあるので変えられません", "Another file has a syntax error; fix it first"],
        unsaved: ["先にこのファイルを保存してください", "Save this file first"],
        not_renamable: ["この名前は変えられません", "This name cannot be renamed"],
    };
    const t = m[reason];
    return t ? t[ja ? 0 : 1] : reason;
}
