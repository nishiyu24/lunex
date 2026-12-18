// ブラウザ側の Lunex Script の文書（src/main/resources/web/js/lunex-script.js）の試験（PL-4）。
// 実行（プロジェクトのルートで）: node src/test/js/lunex_script_check.mjs
// JUnit の LunexScriptJsTest からも実行する（node がなければ飛ばす）。
// 応答の逆転・まとめ送り・stale の破棄・競合・下書き・unknown_document からの開き直し・診断の形を確かめる。
import assert from 'node:assert/strict';
import {MemoryStorage, ScriptDocument, draftKey, toMarkers} from '../../main/resources/web/js/lunex-script.js';

let failures = 0;
const tests = [];
const test = (name, fn) => tests.push({name, fn});

/** 手で進める時計。 */
function fakeTimers() {
    let next = 1;
    const pending = new Map();
    return {
        set: (f, ms) => {
            const id = next++;
            pending.set(id, f);
            return id;
        },
        clear: id => pending.delete(id),
        fire() {
            const fs = [...pending.values()];
            pending.clear();
            fs.forEach(f => f());
        },
        get size() {
            return pending.size;
        },
    };
}

/** 応答の順番を試験が決める偽の Java。 */
function fakeServer(handler) {
    const calls = [];
    const held = [];
    let hold = false;
    const request = (action, payload) => {
        calls.push({action, ...payload});
        const res = handler(action, payload, calls);
        if (!hold) return Promise.resolve(res);
        return new Promise(resolve => held.push(() => resolve(res)));
    };
    return {
        calls, request,
        holdReplies() {
            hold = true;
        },
        /** 止めていた応答を order（添字）の順に返す。 */
        async release(order) {
            for (const i of order) held[i]();
            await flush();
        },
    };
}

const flush = () => new Promise(r => setTimeout(r, 0));

const opened = (text, revision, extra = {}) => ({type: "script_opened", host: "machine", text, revision, template: "void main() {\n}\n", epoch: 0, ...extra});
const diag = (version, message, extra = {}) => ({
    type: "script_diagnostics", version, stale: false, syntaxOk: true,
    diagnostics: [{code: "undeclared", severity: "error", message, range: {start: {line: 2, column: 5}, end: {line: 2, column: 9}}}], ...extra,
});

test("診断は Java の行・列のまま Monaco のマーカーになる", () => {
    const m = toMarkers(diag(1, "x").diagnostics);
    assert.deepEqual(m, [{startLineNumber: 2, startColumn: 5, endLineNumber: 2, endColumn: 9, message: "x", code: "undeclared", severity: "error"}]);
    assert.deepEqual(toMarkers(undefined), []);
});

test("入力が止まるまで解析をまとめ、最後の版だけ送る", async () => {
    const timers = fakeTimers();
    const srv = fakeServer((a, p) => a === "script_open" ? opened("", "r0") : diag(p.version, "v" + p.version));
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.lx", timers});
    await doc.open();
    const got = [];
    for (let v = 2; v <= 6; v++) doc.scheduleAnalyze("text" + v, v, (markers) => got.push(markers[0].message));
    assert.equal(timers.size, 1, "待っている解析は 1 つ");
    timers.fire();
    await flush();
    const analyses = srv.calls.filter(c => c.action === "script_analyze");
    assert.deepEqual(analyses.map(c => c.version), [6]);
    assert.equal(analyses[0].text, "text6");
    assert.equal(analyses[0].docId, "ws/a.lx");
    assert.deepEqual(got, ["v6"]);
});

test("応答が逆に届いても古い版の診断は使わない", async () => {
    const srv = fakeServer((a, p) => a === "script_open" ? opened("", "r0") : diag(p.version, "v" + p.version));
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.lx"});
    await doc.open();
    srv.holdReplies();
    const r1 = doc.analyzeNow("a", 1);
    const r2 = doc.analyzeNow("ab", 2);
    await srv.release([1, 0]); // 版 2 の応答が先、版 1 が後
    assert.equal((await r2).markers[0].message, "v2");
    assert.equal(await r1, null, "後から届いた版 1 は捨てる");
});

test("Java が stale と答えた応答は使わない", async () => {
    const srv = fakeServer((a, p) => a === "script_open" ? opened("", "r0") : {type: "script_diagnostics", version: p.version, stale: true});
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.lx"});
    await doc.open();
    assert.equal(await doc.analyzeNow("a", 3), null);
});

test("補完・説明も古い版の応答を捨てる", async () => {
    const srv = fakeServer((a, p) => {
        if (a === "script_open") return opened("", "r0");
        if (a === "script_complete") return {type: "script_completions", version: p.version, stale: false, items: [{label: "x" + p.version}], range: {}};
        if (a === "script_hover") return {type: "script_hover", version: p.version, stale: false, found: true, name: "n"};
        return diag(p.version, "d");
    });
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.lx"});
    await doc.open();
    srv.holdReplies();
    const c1 = doc.complete("t", 4, 1, 1);
    const a2 = doc.analyzeNow("tt", 5);
    await srv.release([0, 1]);
    assert.equal(await c1, null, "版 5 を送った後の版 4 の補完");
    assert.notEqual(await a2, null);
    const h = doc.hover("tt", 5, 1, 1);
    await srv.release([2]);
    assert.equal((await h).name, "n");
});

test("保存すると Java の正規形と新しい版を受け取り、下書きを消す", async () => {
    const storage = new MemoryStorage();
    const srv = fakeServer((a, p) => {
        if (a === "script_open") return opened("old", "r0");
        if (a === "script_save") return {type: "script_saved", revision: "r1", text: "formatted\n"};
    });
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.lx", storage});
    await doc.open();
    doc.noteEdit("new text");
    assert.ok(storage.getItem(draftKey("ws/a.lx")));
    const r = await doc.save("new text");
    assert.deepEqual(r, {ok: true, text: "formatted\n", revision: "r1"});
    assert.equal(srv.calls.at(-1).baseRevision, "r0", "開いたときの版を基準に送る");
    assert.equal(storage.getItem(draftKey("ws/a.lx")), null);
    await doc.save("again");
    assert.equal(srv.calls.at(-1).baseRevision, "r1", "次の保存は新しい版が基準");
});

test("競合なら今の版を返し、上書きを選ぶまで基準の版を変えない", async () => {
    let current = "r9";
    const srv = fakeServer((a, p) => {
        if (a === "script_open") return opened("old", "r0");
        if (a === "script_save") {
            if (p.baseRevision !== current) return {type: "script_save_rejected", reason: "conflict", currentRevision: current};
            current = "r10";
            return {type: "script_saved", revision: "r10", text: p.text};
        }
    });
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.lx"});
    await doc.open();
    const r = await doc.save("mine");
    assert.equal(r.ok, false);
    assert.equal(r.reason, "conflict");
    assert.equal(r.currentRevision, "r9");
    assert.equal(doc.baseRevision, "r0");
    doc.acceptRevision(r.currentRevision);
    assert.equal((await doc.save("mine")).ok, true);
});

test("誤りで拒まれた保存は診断を返し、下書きを残す", async () => {
    const storage = new MemoryStorage();
    const srv = fakeServer((a) => {
        if (a === "script_open") return opened("", "r0");
        return {type: "script_save_rejected", reason: "errors", diagnostics: diag(1, "bad").diagnostics};
    });
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.lx", storage});
    await doc.open();
    doc.noteEdit("bad text");
    const r = await doc.save("bad text");
    assert.equal(r.reason, "errors");
    assert.equal(r.diagnostics[0].message, "bad");
    assert.equal(JSON.parse(storage.getItem(draftKey("ws/a.lx"))).text, "bad text");
});

test("下書きは文書ごとに残り、開き直すと基準の版ごと戻る", async () => {
    const storage = new MemoryStorage();
    const srv = fakeServer((a) => opened("stored", "r5"));
    const a = new ScriptDocument({request: srv.request, docId: "ws/a.lx", storage});
    const first = await a.open();
    assert.equal(first.text, "stored");
    assert.equal(first.restoredDraft, false);
    a.noteEdit("my edits");
    a.dispose();
    const b = new ScriptDocument({request: srv.request, docId: "ws/b.lx", storage});
    assert.equal((await b.open()).text, "stored", "別の文書には影響しない");

    const again = new ScriptDocument({request: fakeServer(() => opened("changed elsewhere", "r6")).request, docId: "ws/a.lx", storage});
    const o = await again.open();
    assert.equal(o.text, "my edits");
    assert.equal(o.restoredDraft, true);
    assert.equal(o.staleBase, true, "下書きの後に別の保存があった");
    assert.equal(again.baseRevision, "r5", "保存すれば競合として知らせる");
    assert.equal(await again.discardAndReload(), "changed elsewhere");
    assert.equal(storage.getItem(draftKey("ws/a.lx")), null);
    assert.equal(again.baseRevision, "r6");

    // 保存されている内容と同じに戻したら下書きを消す
    again.noteEdit("x");
    again.noteEdit("changed elsewhere");
    assert.equal(storage.getItem(draftKey("ws/a.lx")), null);
});

test("新しいファイルはホストのひな形で始まる", async () => {
    const doc = new ScriptDocument({request: fakeServer(() => opened("", "e")).request, docId: "ws/new.lx"});
    const o = await doc.open();
    assert.equal(o.isNew, true);
    assert.equal(o.text, "void main() {\n}\n");
});

test("編集中の文字を保って開く（名前を入れた・再接続した）", async () => {
    const doc = new ScriptDocument({request: fakeServer(() => opened("stored", "r1")).request, docId: "ws/a.lx"});
    const o = await doc.open({keepText: "typed"});
    assert.equal(o.text, "typed");
    assert.equal(o.differsFromStored, true);
    assert.equal(doc.baseRevision, "r1");
});

test("unknown_document（対象の切替・再接続の後）なら開き直して 1 回だけやり直す", async () => {
    let opens = 0;
    let known = false;
    const srv = fakeServer((a, p) => {
        if (a === "script_open") {
            opens++;
            known = true;
            return opened("s", "r" + opens);
        }
        if (!known) return {type: "script_error", reason: "unknown_document", docId: p.docId};
        return diag(p.version, "ok");
    });
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.lx"});
    await doc.open();
    known = false; // 切り替えで Java 側の文書が消えた
    const r = await doc.analyzeNow("t", 2);
    assert.equal(r.markers[0].message, "ok");
    assert.equal(opens, 2);
    assert.equal(doc.baseRevision, "r1", "開き直しで基準の版は変えない（入力中の文字の基準のまま）");

    const never = fakeServer((a) => a === "script_open" ? opened("", "r") : {type: "script_error", reason: "unknown_document"});
    const d2 = new ScriptDocument({request: never.request, docId: "ws/a.lx"});
    await d2.open();
    assert.equal(await d2.analyzeNow("t", 1), null);
    assert.equal(never.calls.filter(c => c.action === "script_open").length, 2, "やり直しは 1 回だけ");
});

test("閉じたセッションの理由を覚え、閉じた文書は何もしない", async () => {
    const timers = fakeTimers();
    const srv = fakeServer((a) => a === "script_open" ? opened("", "r") : {type: "script_error", reason: "session_closed", detail: "replaced"});
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.lx", timers});
    await doc.open();
    const r = await doc.save("t");
    assert.equal(r.reason, "session_closed");
    assert.equal(doc.closedReason, "replaced");
    doc.scheduleAnalyze("t", 9, () => assert.fail("閉じた後"));
    doc.dispose();
    assert.equal(timers.size, 0);
    doc.scheduleAnalyze("t", 10, () => assert.fail("閉じた後"));
    assert.equal(timers.size, 0);
    assert.equal(srv.calls.at(-1).action, "script_close");
});

test("開けないときは理由付きの例外", async () => {
    const doc = new ScriptDocument({request: fakeServer(() => ({type: "script_error", reason: "outside_workspace"})).request, docId: "x/a.lx"});
    await assert.rejects(doc.open(), e => e.reason === "outside_workspace");
});

for (const t of tests) {
    try {
        await t.fn();
        console.log("ok   " + t.name);
    } catch (e) {
        failures++;
        console.log("FAIL " + t.name + "\n" + (e.stack || e));
    }
}
console.log(`${tests.length - failures}/${tests.length} passed`);
process.exit(failures === 0 ? 0 : 1);
