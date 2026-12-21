// Monaco に Lunex Script（.cs）をつなぐ（PL-4。DESIGN_PLAN.md B §8.2）。
//
// Monaco からは色分け（Monarch）と表示だけを使う。JS／TS の言語サービスは使わない（独自の言語 ID "lunex" で登録するので、
// TS の診断・補完は動かない）。診断・補完・説明は Java（script_analyze / script_complete / script_hover）が返す。
// 文書ごとのやり取りは lunex-script.js の ScriptDocument。
//
// ブロック表示（PL-5）: 表示の切り替え（文字・文字とブロック・ブロック）は #lunex-view-select。ブロックが見えている間は解析に
// ブロックの表示用データを付けてもらい、lunex-blocks.js の BlockEditor に渡す。ブロックの操作の結果は Monaco の文字の置き換えになるので、
// 元に戻す操作（Ctrl+Z）は文字とブロックで共通。

import {ScriptDocument} from './lunex-script.js';
import {BlockEditor} from './lunex-blocks.js';

export const LANGUAGE_ID = "lunex";
const MARKER_OWNER = "lunex";

const KEYWORDS = ["var", "const", "if", "else", "for", "foreach", "in", "while", "do", "switch", "case", "default", "break",
    "continue", "return", "new", "async", "await", "true", "false", "null",
    "using", "class", "public", "private", "protected", "internal", "static", "readonly", "override",
    "enum", "record", "is", "with", "out", "try", "catch", "when", "finally", "throw", "nameof"];
const TYPE_KEYWORDS = ["void", "int", "double", "bool", "char", "string", "dynamic"];

/** 色分けの規則（構文の検査には使わない）。 */
export const MONARCH = {
    defaultToken: "",
    keywords: KEYWORDS,
    typeKeywords: TYPE_KEYWORDS,
    operators: ["=", ">", "<", "!", "~", "?", ":", "==", "<=", ">=", "!=", "&&", "||", "++", "--", "+", "-", "*", "/", "&", "|",
        "^", "%", "<<", ">>", "+=", "-=", "*=", "/=", "&=", "|=", "^=", "%=", "<<=", ">>=", "=>", "??", "??=", "?.", ".."],
    symbols: /[=><!~?:&|+\-*\/\^%.]+/,
    escapes: /\\(?:[abfnrtv\\"'0]|x[0-9A-Fa-f]{1,4}|u[0-9A-Fa-f]{4}|U[0-9A-Fa-f]{8})/,
    tokenizer: {
        root: [
            [/\$"/, {token: "string.quote", next: "@interpolated"}],
            [/[A-Z][\w]*/, "type.identifier"],
            [/[a-zA-Z_][\w]*/, {cases: {"@typeKeywords": "keyword.type", "@keywords": "keyword", "@default": "identifier"}}],
            {include: "@whitespace"},
            [/[{}()\[\]]/, "@brackets"],
            [/@symbols/, {cases: {"@operators": "operator", "@default": ""}}],
            [/\d+\.\d+([eE][\-+]?\d+)?d?/, "number.float"],
            [/\d+[eE][\-+]?\d+d?/, "number.float"],
            [/0[xX][0-9a-fA-F_]+/, "number.hex"],
            [/\d[\d_]*d/, "number.float"],
            [/\d[\d_]*/, "number"],
            [/[;,.]/, "delimiter"],
            [/"""+/, {token: "string.quote", next: "@raw.$0"}],
            [/@"/, {token: "string.quote", next: "@verbatim"}],
            [/'(?:[^'\\]|@escapes)'/, "string"],
            [/'/, "string.invalid"],
            [/"([^"\\]|\\.)*$/, "string.invalid"],
            [/"/, {token: "string.quote", next: "@string"}],
        ],
        string: [
            [/[^\\"]+/, "string"],
            [/@escapes/, "string.escape"],
            [/\\./, "string.escape.invalid"],
            [/"/, {token: "string.quote", next: "@pop"}],
        ],
        // @"…"（"" が 1 つの "。改行を含められる）
        verbatim: [
            [/[^"]+/, "string"],
            [/""/, "string.escape"],
            [/"/, {token: "string.quote", next: "@pop"}],
        ],
        // """…"""（始まりと同じ数の " で終わる）
        raw: [
            [/[^"]+/, "string"],
            [/"+/, {cases: {"$0==$S2": {token: "string.quote", next: "@pop"}, "@default": "string"}}],
        ],
        interpolated: [
            [/\{\{|\}\}/, "string.escape"],
            [/\{/, {token: "delimiter.bracket", next: "@interpolation"}],
            [/[^\\"{}]+/, "string"],
            [/@escapes/, "string.escape"],
            [/"/, {token: "string.quote", next: "@pop"}],
        ],
        interpolation: [
            [/\}/, {token: "delimiter.bracket", next: "@pop"}],
            {include: "root"},
        ],
        whitespace: [
            [/[ \t\r\n]+/, ""],
            [/\/\*/, "comment", "@comment"],
            [/\/\/.*$/, "comment"],
        ],
        comment: [
            [/[^\/*]+/, "comment"],
            [/\*\//, "comment", "@pop"],
            [/[\/*]/, "comment"],
        ],
    },
};

const KIND_MAP = {
    local: "Variable", parameter: "Variable", constant: "Constant", function: "Function", global: "Function",
    namespace: "Module", property: "Property", method: "Method", event: "Event", type: "Class", keyword: "Keyword",
};

export const LunexEditor = {
    registered: false,
    doc: null,          // 今の文書（ScriptDocument）
    editor: null,
    api: null,
    lang: "en_us",
    notify: () => {
    },
    blockEditor: null,  // ブロック表示（#blocks-container があるページだけ）
    viewMode: sessionStorage.getItem("lunex.viewMode") || "text", // text | split | blocks
    paletteHost: null,

    /** 言語と補完・説明を Monaco に 1 度だけ登録する。 */
    register(monaco, {editor, api, lang, notify}) {
        this.editor = editor;
        this.api = api;
        this.lang = lang;
        if (notify) this.notify = notify;
        if (this.registered) return;
        this.registered = true;
        this.mountBlocks();
        monaco.languages.register({id: LANGUAGE_ID, extensions: [".cs"]});
        monaco.languages.setMonarchTokensProvider(LANGUAGE_ID, MONARCH);
        monaco.languages.setLanguageConfiguration(LANGUAGE_ID, {
            comments: {lineComment: "//", blockComment: ["/*", "*/"]},
            brackets: [["{", "}"], ["[", "]"], ["(", ")"]],
            autoClosingPairs: [{open: "{", close: "}"}, {open: "[", close: "]"}, {open: "(", close: ")"},
                {open: "\"", close: "\"", notIn: ["string", "comment"]},
                {open: "'", close: "'", notIn: ["string", "comment"]}, {open: "/*", close: " */", notIn: ["string"]}],
            surroundingPairs: [{open: "{", close: "}"}, {open: "[", close: "]"}, {open: "(", close: ")"}, {open: "\"", close: "\""}],
            indentationRules: {increaseIndentPattern: /^.*\{[^}"']*$/, decreaseIndentPattern: /^\s*\}/},
        });
        monaco.languages.registerCompletionItemProvider(LANGUAGE_ID, {
            triggerCharacters: ["."],
            provideCompletionItems: async (model, position) => {
                const doc = this.doc;
                if (!doc) return {suggestions: []};
                const res = await doc.complete(model.getValue(), model.getVersionId(), position.lineNumber, position.column);
                if (!res) return {suggestions: [], incomplete: true};
                const r = res.range;
                const range = new monaco.Range(r.start.line, r.start.column, r.end.line, r.end.column);
                return {
                    suggestions: res.items.map(it => ({
                        label: it.label,
                        kind: monaco.languages.CompletionItemKind[KIND_MAP[it.kind] || "Text"],
                        detail: it.detail || undefined,
                        documentation: it.documentation ? {value: it.documentation} : undefined,
                        insertText: it.label,
                        sortText: it.sortText,
                        preselect: it.expected && it.sortText === "00000",
                        range,
                    })),
                };
            },
        });
        monaco.languages.registerHoverProvider(LANGUAGE_ID, {
            provideHover: async (model, position) => {
                const doc = this.doc;
                if (!doc) return null;
                const res = await doc.hover(model.getValue(), model.getVersionId(), position.lineNumber, position.column);
                if (!res) return null;
                const r = res.range;
                const title = "```lunex\n" + (res.qualified || res.name) + ": " + res.typeText + "\n```";
                const contents = [{value: title}];
                if (res.documentation) contents.push({value: res.documentation});
                return {range: new monaco.Range(r.start.line, r.start.column, r.end.line, r.end.column), contents};
            },
        });
    },

    /** 文書を切り替える（前の文書は閉じる）。keepText は編集中の文字（あれば保つ）。host はホスト（エンティティのページの mob・ai）。 */
    async bind(docId, {keepText = null, host = ""} = {}) {
        if (this.doc && this.doc.docId === docId && (!host || this.doc.host === host)) return null;
        this.unbind();
        const doc = new ScriptDocument({
            request: (action, payload) => this.api.sendRequest(action, payload),
            docId, host, lang: this.lang, storage: sessionStorage,
        });
        this.doc = doc;
        doc.blocks = this.viewMode !== "text";
        const opened = await doc.open({keepText});
        if (this.doc !== doc) return null; // 開いている間に別の文書へ切り替わった
        // 書式化した文字（Java の正規形）は LF。ブロックの操作は表示に使った文字と比べるので、改行を揃える
        if (this.editor && window.monaco) this.editor.getModel().setEOL(monaco.editor.EndOfLineSequence.LF);
        if (this.blockEditor) {
            this.blockEditor.attach(doc, this.editorAdapter());
            this.loadPalette(doc.host);
        }
        return opened;
    },

    unbind() {
        if (this.doc) this.doc.dispose();
        this.doc = null;
        if (this.blockEditor) this.blockEditor.attach(null, null);
        if (this.editor && window.monaco) monaco.editor.setModelMarkers(this.editor.getModel(), MARKER_OWNER, []);
    },

    // ---------- ブロック表示（PL-5） ----------

    /** ブロック表示を置く（ページに #blocks-container があれば）。 */
    mountBlocks() {
        const container = document.getElementById('blocks-container');
        if (!container || this.blockEditor) return;
        this.blockEditor = new BlockEditor(container, {notify: (m, t) => this.notify(m, t), lang: this.lang});
        const select = document.getElementById('lunex-view-select');
        if (select) {
            select.value = this.viewMode;
            select.addEventListener('change', () => this.setViewMode(select.value));
        }
        this.applyViewMode();
    },

    editorAdapter() {
        const editor = this.editor;
        return {
            getText: () => editor.getModel().getValue(),
            getVersion: () => editor.getModel().getVersionId(),
            setText: text => this.replaceText(text),
            undo: () => editor.trigger('lunex-blocks', 'undo', null),
            redo: () => editor.trigger('lunex-blocks', 'redo', null),
        };
    },

    async loadPalette(host) {
        if (!this.blockEditor || this.paletteHost === host) return;
        this.paletteHost = host;
        try {
            const res = await this.api.sendRequest("script_catalog", {host});
            if (res.type === "script_catalog") this.blockEditor.setPalette(res.palette || []);
        } catch (e) {
            this.paletteHost = null;
        }
    },

    setViewMode(mode) {
        this.viewMode = mode;
        sessionStorage.setItem("lunex.viewMode", mode);
        if (this.doc) this.doc.blocks = mode !== "text";
        this.applyViewMode();
        if (mode !== "text") this.refreshBlocks();
    },

    /** 文字の表示とブロック表示の見せ方。.cs でなければ文字だけ。 */
    applyViewMode() {
        const area = document.getElementById('editor-area');
        const blocks = document.getElementById('blocks-container');
        const text = document.getElementById('editor-container');
        const select = document.getElementById('lunex-view-select');
        const lunex = !!this.doc || (this.editor && this.editor.getModel().getLanguageId() === LANGUAGE_ID);
        const mode = lunex ? this.viewMode : "text";
        if (select) select.classList.toggle('hidden', !lunex);
        if (!area || !blocks || !text) return;
        area.classList.toggle('lx-split', mode === "split");
        blocks.classList.toggle('hidden', mode === "text");
        text.classList.toggle('hidden', mode === "blocks");
        if (this.editor) setTimeout(() => this.editor.layout(), 0);
    },

    languageChanged(isLunex) {
        this.applyViewMode();
    },

    /** 今の文字ですぐ解析し、ブロックを描き直す。 */
    async refreshBlocks() {
        const doc = this.doc;
        if (!doc || !this.editor || !this.blockEditor) return;
        const model = this.editor.getModel();
        const text = model.getValue();
        const r = await doc.analyzeNow(text, model.getVersionId());
        if (r && this.doc === doc) {
            this.applyMarkers(r.markers);
            this.blockEditor.update(r.response, text);
        }
    },

    /** 入力のたびに呼ぶ（下書きを残し、止まってから解析する）。 */
    onEdit() {
        const doc = this.doc;
        if (!doc || !this.editor) return;
        const model = this.editor.getModel();
        const text = model.getValue();
        doc.noteEdit(text);
        doc.scheduleAnalyze(text, model.getVersionId(), (markers, response) => {
            this.applyMarkers(markers);
            if (this.blockEditor && doc.blocks && this.doc === doc) this.blockEditor.update(response, text);
        });
    },

    applyMarkers(markers) {
        if (!this.editor) return;
        const sev = {error: monaco.MarkerSeverity.Error, warning: monaco.MarkerSeverity.Warning};
        monaco.editor.setModelMarkers(this.editor.getModel(), MARKER_OWNER,
            markers.map(m => ({...m, severity: sev[m.severity] || monaco.MarkerSeverity.Error})));
    },

    hasErrors() {
        if (!this.editor) return false;
        return monaco.editor.getModelMarkers({owner: MARKER_OWNER, resource: this.editor.getModel().uri})
            .some(m => m.severity === monaco.MarkerSeverity.Error);
    },

    /** 文字を置き換える（元に戻す操作の履歴に残す）。 */
    replaceText(text) {
        const model = this.editor.getModel();
        if (model.getValue() === text) return;
        const pos = this.editor.getPosition();
        this.editor.pushUndoStop();
        this.editor.executeEdits("lunex-format", [{range: model.getFullModelRange(), text}]);
        this.editor.pushUndoStop();
        if (pos) this.editor.setPosition(model.validatePosition(pos));
    },
};
