// Lunex Script の文書 1 つと Java とのやり取り（PL-4。DESIGN_PLAN.md B §8.2）。
//
// DOM と Monaco に依存しない（Node で試験する: src/test/js/lunex_script_check.mjs）。検査・補完・書式化はすべて Java が行い、
// ここでは次だけを受け持つ。
//   - 入力の版（Monaco のモデルの versionId）を付けて送り、今の版でない応答と stale の応答を捨てる（応答の逆転）
//   - 入力が止まってから 150 ms 後に解析を送る（それまでの要求はまとめる）
//   - 保存の基準の版（baseRevision）を持ち、競合（conflict）を呼び出し元へ返す。保存した文字は Java が書式化した正規形
//   - 未保存の入力を文書ごとに下書きとして残す（編集対象の切替・再接続・ページの再読込で消さない）
//   - unknown_document（対象の切替・再接続の後）なら開き直して 1 回だけやり直す
//   - ブロック表示（PL-5）: blocks を立てると解析にブロックの表示用データを付けてもらう。ブロックの操作（script_apply）と
//     書き換え（script_refactor）は、表示に使った文字と鍵（viewKey）を送り返し、Java が書式化した文字を受け取る

export const ANALYZE_DELAY_MS = 150;

export function draftKey(docId) {
    return "lunex.draft:" + docId;
}

/** Java の診断を Monaco のマーカーの形にする（行・列は Java と Monaco で同じ規約なのでそのまま使う）。 */
export function toMarkers(diagnostics) {
    return (diagnostics || []).map(d => ({
        startLineNumber: d.range.start.line,
        startColumn: d.range.start.column,
        endLineNumber: d.range.end.line,
        endColumn: d.range.end.column,
        message: d.message,
        code: d.code,
        severity: d.severity === "warning" ? "warning" : "error",
    }));
}

/** 書き換えずに残す下書きの保存先（sessionStorage と同じ形）。 */
export class MemoryStorage {
    constructor() {
        this.map = new Map();
    }

    getItem(k) {
        return this.map.has(k) ? this.map.get(k) : null;
    }

    setItem(k, v) {
        this.map.set(k, String(v));
    }

    removeItem(k) {
        this.map.delete(k);
    }
}

export class ScriptDocument {
    /**
     * @param request  (action, payload) => Promise<応答>
     * @param docId    "ワークスペース/名前.cs"
     */
    constructor({request, docId, host = "", lang = "en_us", storage = new MemoryStorage(), delayMs = ANALYZE_DELAY_MS,
                    timers = {set: (f, ms) => setTimeout(f, ms), clear: id => clearTimeout(id)}}) {
        this.request = request;
        this.docId = docId;
        this.host = host;
        this.lang = lang;
        this.storage = storage;
        this.delayMs = delayMs;
        this.timers = timers;
        this.baseRevision = null;
        this.savedText = null;
        this.latestVersion = -Infinity;   // 送った入力の版の最大
        this.timer = null;
        this.disposed = false;
        this.closedReason = "";           // session_closed の理由（replaced なら開き直さない）
        this.blocks = false;              // 解析にブロックの表示用データを付けるか（ブロック表示が見えている間）
    }

    // ---------- 開く ----------

    /**
     * 開く。keepText を渡すと（編集中の文字がある）、その文字を保ち、保存されている内容とは比べるだけにする。
     * 返す text は編集器に入れる文字。restoredDraft は下書きから戻した、differsFromStored は保存されている内容と違う。
     */
    async open({keepText = null} = {}) {
        const res = await this.request("script_open", {docId: this.docId, host: this.host || undefined});
        if (res.type !== "script_opened") throw this.failure(res);
        this.host = res.host;
        this.savedText = res.text;
        const draft = this.readDraft();
        let text = res.text;
        let restoredDraft = false;
        this.baseRevision = res.revision;
        if (keepText !== null) {
            text = keepText;
            if (draft && draft.text === keepText) this.baseRevision = draft.baseRevision;
        } else if (draft && draft.text !== res.text) {
            text = draft.text;
            this.baseRevision = draft.baseRevision;
            restoredDraft = true;
        }
        const isNew = res.text === "" && keepText === null && !restoredDraft;
        if (isNew) text = res.template || "";
        return {
            text, restoredDraft, isNew,
            differsFromStored: res.text !== "" && text !== res.text,
            staleBase: this.baseRevision !== res.revision,
            revision: res.revision,
        };
    }

    /** 対象の切替・再接続の後に開き直す（入力中の文字と基準の版はそのまま）。 */
    async reopen() {
        const base = this.baseRevision;
        const res = await this.request("script_open", {docId: this.docId, host: this.host || undefined});
        if (res.type !== "script_opened") throw this.failure(res);
        this.savedText = res.text;
        if (base === null) this.baseRevision = res.revision;
        return res;
    }

    /** 要求を送り、unknown_document なら開き直して 1 回だけやり直す。 */
    async call(action, payload) {
        let res = await this.request(action, {docId: this.docId, lang: this.lang, ...payload});
        if (res.type === "script_error" && res.reason === "unknown_document" && !this.disposed) {
            await this.reopen();
            res = await this.request(action, {docId: this.docId, lang: this.lang, ...payload});
        }
        if (res.type === "script_error" && res.reason === "session_closed") this.closedReason = res.detail || "closed";
        return res;
    }

    failure(res) {
        const e = new Error(res.reason || res.type);
        e.reason = res.reason;
        e.response = res;
        return e;
    }

    // ---------- 解析・補完・説明 ----------

    /** 版より新しい入力を送ったか（送った最大の版でない応答は捨てる）。 */
    isCurrent(version) {
        return version === this.latestVersion;
    }

    /** 入力が止まってから解析する。onResult(markers, 応答) は今の版の応答のときだけ呼ぶ。 */
    scheduleAnalyze(text, version, onResult) {
        if (this.disposed) return;
        this.latestVersion = Math.max(this.latestVersion, version);
        if (this.timer !== null) this.timers.clear(this.timer);
        this.timer = this.timers.set(() => {
            this.timer = null;
            this.analyzeNow(text, version).then(r => {
                if (r) onResult(r.markers, r.response);
            }, () => {
            });
        }, this.delayMs);
    }

    /** すぐ解析する。古い版になった・stale なら null。 */
    async analyzeNow(text, version) {
        this.latestVersion = Math.max(this.latestVersion, version);
        const res = await this.call("script_analyze", this.blocks ? {version, text, blocks: true} : {version, text});
        if (this.disposed || res.type !== "script_diagnostics" || res.stale || !this.isCurrent(version)) return null;
        return {markers: toMarkers(res.diagnostics), response: res};
    }

    async complete(text, version, line, column) {
        this.latestVersion = Math.max(this.latestVersion, version);
        const res = await this.call("script_complete", {version, text, line, column});
        if (this.disposed || res.type !== "script_completions" || res.stale || !this.isCurrent(version)) return null;
        return res;
    }

    async hover(text, version, line, column) {
        this.latestVersion = Math.max(this.latestVersion, version);
        const res = await this.call("script_hover", {version, text, line, column});
        if (this.disposed || res.type !== "script_hover" || res.stale || !res.found || !this.isCurrent(version)) return null;
        return res;
    }

    // ---------- ブロックの操作（PL-5） ----------

    /**
     * ブロックの操作を送る。text・viewKey は表示に使った文字と鍵（その版のノード ID だけが通じる）。
     * 成功なら {ok: true, text（書式化した文字）, response}。古い版なら null。拒まれたら {ok: false, reason, detail, diagnostics}。
     */
    async apply(text, version, viewKey, op) {
        this.latestVersion = Math.max(this.latestVersion, version);
        const res = await this.call("script_apply", {version, text, viewKey, op});
        return this.editResult(res, "script_applied", version);
    }

    /** 書き換え（kind: extract は list・from・to・name、rename は node・name・everywhere）。 */
    async refactor(text, version, viewKey, payload) {
        this.latestVersion = Math.max(this.latestVersion, version);
        const res = await this.call("script_refactor", {version, text, viewKey, ...payload});
        if (res.type === "script_refactored" && res.revision) { // ほかのファイルと一緒に保存した（PC-7b）
            this.baseRevision = res.revision;
            this.savedText = res.text;
            this.storage.removeItem(draftKey(this.docId));
        }
        return this.editResult(res, "script_refactored", version);
    }

    editResult(res, okType, version) {
        if (this.disposed) return null;
        if (res.type === okType) {
            if (res.stale || !this.isCurrent(version)) return null;
            return {ok: true, text: res.text, response: res};
        }
        return {
            ok: false,
            reason: res.reason || res.type,
            detail: res.detail || "",
            diagnostics: res.diagnostics ? toMarkers(res.diagnostics) : null,
        };
    }

    // ---------- 下書き ----------

    readDraft() {
        try {
            const raw = this.storage.getItem(draftKey(this.docId));
            return raw ? JSON.parse(raw) : null;
        } catch (e) {
            return null;
        }
    }

    /** 入力のたびに呼ぶ。保存した内容と同じなら下書きを消す。 */
    noteEdit(text) {
        if (this.disposed) return;
        if (text === this.savedText) this.storage.removeItem(draftKey(this.docId));
        else this.storage.setItem(draftKey(this.docId), JSON.stringify({text, baseRevision: this.baseRevision}));
    }

    hasDraft() {
        return this.readDraft() !== null;
    }

    // ---------- 保存 ----------

    /**
     * 保存する。成功なら {ok: true, text（書式化した文字）, revision}。拒まれたら {ok: false, reason, diagnostics, currentRevision}。
     * reason: conflict（他の保存が先）・syntax / errors（誤りのある版は保存しない）・unknown（応答なし。送り直さない）など。
     */
    async save(text) {
        const res = await this.call("script_save", {baseRevision: this.baseRevision, text});
        if (res.type === "script_saved") {
            this.baseRevision = res.revision;
            this.savedText = res.text;
            this.storage.removeItem(draftKey(this.docId));
            return {ok: true, text: res.text, revision: res.revision, affected: res.affected || []};
        }
        return {
            ok: false,
            reason: res.reason || res.type,
            diagnostics: res.diagnostics ? toMarkers(res.diagnostics) : null,
            currentRevision: res.currentRevision || null,
        };
    }

    /** 競合のとき、相手の保存を上書きすると決めたら呼ぶ（次の保存の基準を今の版にする）。 */
    acceptRevision(revision) {
        this.baseRevision = revision;
    }

    /** 保存されている内容を読み直して、入力中の文字を捨てる。 */
    async discardAndReload() {
        this.storage.removeItem(draftKey(this.docId));
        const res = await this.reopen();
        this.baseRevision = res.revision;
        return res.text === "" ? (res.template || "") : res.text;
    }

    dispose() {
        this.disposed = true;
        if (this.timer !== null) this.timers.clear(this.timer);
        this.timer = null;
        this.request("script_close", {docId: this.docId}).catch(() => {
        });
    }
}
