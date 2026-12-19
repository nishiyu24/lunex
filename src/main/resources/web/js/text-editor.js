import {Templates} from './templates.js';
import {API} from './api.js';
import {LunexEditor, LANGUAGE_ID as LUNEX} from './lunex-editor.js';

/** 実行時の誤り（vm_error）の印の持ち主。 */
const RUNTIME_OWNER = "runtime";

export const TextEditor = {
    editorInstance: null,
    currentFontSize: 14,
    errorDecorations: [],
    mcLang: "en_us",

    init(mcLang = "en_us") {
        return new Promise((resolve) => {
            this.mcLang = mcLang;

            require(['vs/editor/editor.main'], () => {
                const savedCode = sessionStorage.getItem('draft_code');
                // 下書きがなければ最初のひな形（PL-6c から Lunex Script。名前の欄の .lx を開くと Java の文書に置き換わる）
                const initialCode = savedCode !== null ? savedCode : Templates.list[0].code;

                this.editorInstance = monaco.editor.create(document.getElementById('editor-container'), {
                    value: initialCode,
                    language: 'plaintext',
                    theme: 'vs-dark',
                    automaticLayout: true,
                    fontSize: this.currentFontSize,
                    minimap: {enabled: false},
                    scrollBeyondLastLine: false,
                    wordWrap: 'on',
                    parameterHints: {enabled: true},
                    formatOnPaste: true,
                    formatOnType: true,
                    mouseWheelZoom: true,
                    bracketPairColorization: {enabled: true, independentColorPoolPerBracketType: true},
                    guides: {bracketPairs: true, indentation: true, highlightActiveIndentation: true}
                });

                // Lunex Script（.lx）: 色分けだけ Monaco、診断・補完・説明は Java（PL-4）
                LunexEditor.register(monaco, {editor: this.editorInstance, api: API, lang: this.mcLang});

                this.editorInstance.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS, () => {
                    document.getElementById('send-btn').click();
                });

                this.editorInstance.onDidChangeModelContent(() => {
                    sessionStorage.setItem('draft_code', this.editorInstance.getValue());
                    this.clearRuntimeError();
                    // Java の解析は LunexEditor が 150 ms 待ってまとめる（古い版の応答は捨てる）
                    if (this.isLunex()) LunexEditor.onEdit();
                });

                resolve();
            });
        });
    },

    /** 拡張子で言語を決める。.lx・HTML・CSS・JSON 以外（.txt など）は色分けなしの文字。 */
    updateLanguage(filename) {
        if (!this.editorInstance || !filename) return;
        const model = this.editorInstance.getModel();
        let lang = 'plaintext';

        const lowerName = filename.toLowerCase();
        if (lowerName.endsWith('.lx')) lang = LUNEX;
        else if (lowerName.endsWith('.html')) lang = 'html';
        else if (lowerName.endsWith('.css')) lang = 'css';
        else if (lowerName.endsWith('.json')) lang = 'json';

        if (model.getLanguageId() !== lang) {
            if (lang !== LUNEX) LunexEditor.unbind();
            monaco.editor.setModelLanguage(model, lang);
            this.validateCode();
        }
        LunexEditor.languageChanged(lang === LUNEX);
    },

    isLunex() {
        return !!this.editorInstance && this.editorInstance.getModel().getLanguageId() === LUNEX;
    },

    /** 実行時の誤りに印を付ける。位置は「main.lx 12:5 …」の 行:列（なければ 1 行目）。 */
    showRuntimeError(errMsg) {
        if (!this.editorInstance) return;
        const model = this.editorInstance.getModel();

        let line = 1;
        const match = errMsg.match(/(?:^|\s)(\d+):\d+\s/);
        if (match) {
            line = Math.min(parseInt(match[1], 10), model.getLineCount());
        }

        const marker = {
            severity: monaco.MarkerSeverity.Error,
            startLineNumber: line,
            startColumn: 1,
            endLineNumber: line,
            endColumn: 1000,
            message: "Runtime Error: " + errMsg
        };

        monaco.editor.setModelMarkers(model, RUNTIME_OWNER, [marker]);
        this.highlightErrorLine(line);
    },

    clearRuntimeError() {
        if (!this.editorInstance) return;
        const model = this.editorInstance.getModel();
        monaco.editor.setModelMarkers(model, RUNTIME_OWNER, []);
        this.clearErrorHighlight();
    },

    highlightErrorLine(lineNumber) {
        if (!this.editorInstance) return;
        this.errorDecorations = this.editorInstance.deltaDecorations(this.errorDecorations, [
            {
                range: new monaco.Range(lineNumber, 1, lineNumber, 1),
                options: {
                    isWholeLine: true,
                    className: 'error-line-highlight'
                }
            }
        ]);
    },

    clearErrorHighlight() {
        if (!this.editorInstance) return;
        this.errorDecorations = this.editorInstance.deltaDecorations(this.errorDecorations, []);
    },

    /** 文字を入れ替えた・言語が変わった: 行の強調を消し、.lx なら Java に解析させる。 */
    validateCode() {
        if (!this.editorInstance) return;
        this.clearErrorHighlight();
        if (this.isLunex()) LunexEditor.onEdit();
    },

    getCode() {
        return this.editorInstance ? this.editorInstance.getValue() : "";
    },

    setCode(code) {
        if (this.editorInstance) {
            this.editorInstance.setValue(code);
            this.validateCode();
        }
    },

    /** 保存を止める誤り（.html・.css・.json の Monaco の検査）。実行時の誤りの印は数えない。 */
    hasErrors() {
        if (!this.editorInstance) return false;
        // Lunex Script は保存時に Java が検査する（誤りがあれば保存を拒み、診断を返す）
        if (this.isLunex()) return false;
        const model = this.editorInstance.getModel();
        const markers = monaco.editor.getModelMarkers({resource: model.uri});
        return markers.some(marker => marker.owner !== RUNTIME_OWNER && marker.severity === monaco.MarkerSeverity.Error);
    }
};
