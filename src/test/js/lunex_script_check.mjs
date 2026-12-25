// ブラウザ側の Lunex Script の文書（src/main/resources/web/js/lunex-script.js）の試験（PL-4）。
// 実行（プロジェクトのルートで）: node src/test/js/lunex_script_check.mjs
// JUnit の LunexScriptJsTest からも実行する（node がなければ飛ばす）。
// 応答の逆転・まとめ送り・stale の破棄・競合・下書き・unknown_document からの開き直し・診断の形を確かめる。
import assert from 'node:assert/strict';
import {MemoryStorage, ScriptDocument, draftKey, toMarkers} from '../../main/resources/web/js/lunex-script.js';
import {BlockSession, Ops, canDropVar, captionLines, diagnosticsByNode, drawnNodes, indexView, itemHeading, paletteGroups, partAt, reasonText, varsInScope, visibleDiagnostics} from '../../main/resources/web/js/lunex-blocks-model.js';
import {readFileSync} from 'node:fs';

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

const opened = (text, revision, extra = {}) => ({type: "script_opened", host: "computer", text, revision, template: "public class Program : ComputerScript {\n    public override void Main() {\n    }\n}\n", epoch: 0, ...extra});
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
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.cs", timers});
    await doc.open();
    const got = [];
    for (let v = 2; v <= 6; v++) doc.scheduleAnalyze("text" + v, v, (markers) => got.push(markers[0].message));
    assert.equal(timers.size, 1, "待っている解析は 1 つ");
    timers.fire();
    await flush();
    const analyses = srv.calls.filter(c => c.action === "script_analyze");
    assert.deepEqual(analyses.map(c => c.version), [6]);
    assert.equal(analyses[0].text, "text6");
    assert.equal(analyses[0].docId, "ws/a.cs");
    assert.deepEqual(got, ["v6"]);
});

test("応答が逆に届いても古い版の診断は使わない", async () => {
    const srv = fakeServer((a, p) => a === "script_open" ? opened("", "r0") : diag(p.version, "v" + p.version));
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.cs"});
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
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.cs"});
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
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.cs"});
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
        if (a === "script_save") return {type: "script_saved", revision: "r1", text: "formatted\n", affected: [{name: "b.cs"}]};
        if (a === "script_refactor") return p.everywhere ? {type: "script_refactored", version: p.version, text: "renamed\n", revision: "r2", files: ["a.cs", "b.cs"]}
            : {type: "script_refactor_rejected", reason: "other_files", detail: "b.cs"};
    });
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.cs", storage});
    await doc.open();
    doc.noteEdit("new text");
    assert.ok(storage.getItem(draftKey("ws/a.cs")));
    const r = await doc.save("new text");
    assert.deepEqual(r, {ok: true, text: "formatted\n", revision: "r1", affected: [{name: "b.cs"}]});
    assert.equal(srv.calls.at(-1).baseRevision, "r0", "開いたときの版を基準に送る");
    assert.equal(storage.getItem(draftKey("ws/a.cs")), null);
    await doc.save("again");
    assert.equal(srv.calls.at(-1).baseRevision, "r1", "次の保存は新しい版が基準");

    // 補助クラスの名前の変更（PC-7b）: 確かめるまでは何も変わらず、まとめて保存したら基準の版が進む
    const refused = await doc.refactor("formatted\n", 9, "k", {kind: "rename", node: 1, name: "N", everywhere: false});
    assert.deepEqual([refused.ok, refused.reason, refused.detail], [false, "other_files", "b.cs"]);
    assert.equal(doc.baseRevision, "r1");
    const renamed = await doc.refactor("formatted\n", 9, "k", {kind: "rename", node: 1, name: "N", everywhere: true});
    assert.equal(renamed.text, "renamed\n");
    assert.equal(doc.baseRevision, "r2");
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
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.cs"});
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
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.cs", storage});
    await doc.open();
    doc.noteEdit("bad text");
    const r = await doc.save("bad text");
    assert.equal(r.reason, "errors");
    assert.equal(r.diagnostics[0].message, "bad");
    assert.equal(JSON.parse(storage.getItem(draftKey("ws/a.cs"))).text, "bad text");
});

test("下書きは文書ごとに残り、開き直すと基準の版ごと戻る", async () => {
    const storage = new MemoryStorage();
    const srv = fakeServer((a) => opened("stored", "r5"));
    const a = new ScriptDocument({request: srv.request, docId: "ws/a.cs", storage});
    const first = await a.open();
    assert.equal(first.text, "stored");
    assert.equal(first.restoredDraft, false);
    a.noteEdit("my edits");
    a.dispose();
    const b = new ScriptDocument({request: srv.request, docId: "ws/b.cs", storage});
    assert.equal((await b.open()).text, "stored", "別の文書には影響しない");

    const again = new ScriptDocument({request: fakeServer(() => opened("changed elsewhere", "r6")).request, docId: "ws/a.cs", storage});
    const o = await again.open();
    assert.equal(o.text, "my edits");
    assert.equal(o.restoredDraft, true);
    assert.equal(o.staleBase, true, "下書きの後に別の保存があった");
    assert.equal(again.baseRevision, "r5", "保存すれば競合として知らせる");
    assert.equal(await again.discardAndReload(), "changed elsewhere");
    assert.equal(storage.getItem(draftKey("ws/a.cs")), null);
    assert.equal(again.baseRevision, "r6");

    // 保存されている内容と同じに戻したら下書きを消す
    again.noteEdit("x");
    again.noteEdit("changed elsewhere");
    assert.equal(storage.getItem(draftKey("ws/a.cs")), null);
});

test("新しいファイルはホストのひな形で始まる", async () => {
    const doc = new ScriptDocument({request: fakeServer(() => opened("", "e")).request, docId: "ws/new.cs"});
    const o = await doc.open();
    assert.equal(o.isNew, true);
    assert.equal(o.text, "public class Program : ComputerScript {\n    public override void Main() {\n    }\n}\n");
});

test("編集中の文字を保って開く（名前を入れた・再接続した）", async () => {
    const doc = new ScriptDocument({request: fakeServer(() => opened("stored", "r1")).request, docId: "ws/a.cs"});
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
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.cs"});
    await doc.open();
    known = false; // 切り替えで Java 側の文書が消えた
    const r = await doc.analyzeNow("t", 2);
    assert.equal(r.markers[0].message, "ok");
    assert.equal(opens, 2);
    assert.equal(doc.baseRevision, "r1", "開き直しで基準の版は変えない（入力中の文字の基準のまま）");

    const never = fakeServer((a) => a === "script_open" ? opened("", "r") : {type: "script_error", reason: "unknown_document"});
    const d2 = new ScriptDocument({request: never.request, docId: "ws/a.cs"});
    await d2.open();
    assert.equal(await d2.analyzeNow("t", 1), null);
    assert.equal(never.calls.filter(c => c.action === "script_open").length, 2, "やり直しは 1 回だけ");
});

test("閉じたセッションの理由を覚え、閉じた文書は何もしない", async () => {
    const timers = fakeTimers();
    const srv = fakeServer((a) => a === "script_open" ? opened("", "r") : {type: "script_error", reason: "session_closed", detail: "replaced"});
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.cs", timers});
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
    const doc = new ScriptDocument({request: fakeServer(() => ({type: "script_error", reason: "outside_workspace"})).request, docId: "x/a.cs"});
    await assert.rejects(doc.open(), e => e.reason === "outside_workspace");
});

// ---------- ブロック表示（PL-5） ----------
// LunexScriptJsTest が Java（ScriptEditorService）の実際の応答を LUNEX_BLOCKS_FIXTURE に書いて渡す。単独で動かすときは小さな手書きの形を使う。

const FIXTURE_TEXT = "public class Program : ComputerScript {\n    public override void Main() {\n        int total = 0;\n        for (int i = 0; i < 3; i++) {\n            total += i;\n        }\n        Console.WriteLine(total + undefinedName);\n    }\n}\n";

function handMadeFixture() {
    const t = FIXTURE_TEXT;
    const at = s => t.indexOf(s);
    const name = (v, node, role = "ref") => ({t: "name", v, node, role});
    const expr = (id, s, len, rows, extra = {}) => ({id, k: "Expr", c: "variable", s, e: s + len, st: false, rows, ...extra});
    const iUse = expr(20, at("+= i") + 3, 1, [[name("i", 20)]]);
    const totalUse = expr(30, at("total + undefinedName"), 5, [[name("total", 30)]]);
    const undef = expr(31, at("undefinedName"), 13, [[name("undefinedName", 31)]]);
    const loopBody = {t: "body", role: "body", list: "12:body", items: [{id: 15, k: "ExprStmt", c: "variable", s: at("total += i"), e: at("total += i") + 11, st: true,
        rows: [[{t: "slot", role: "target", b: expr(17, at("total += i"), 5, [[name("total", 17)]])}, {t: "text", v: "+=", style: "op"}, {t: "slot", role: "value", b: iUse}]]}]};
    const forStmt = {id: 5, k: "For", c: "control", s: at("for"), e: at("        }\n        Console") + 9, st: true, rows: [
        [{t: "text", v: "for", style: "kw"}, {t: "slot", role: "init", b: {id: 6, k: "VarDecl", c: "variable", s: at("int i"), e: at("i < 3"), st: true,
            rows: [[{t: "name", v: "int", node: 7, role: "type"}, {t: "var", v: "i", node: 9, kind: "local", ty: "int", from: at("i < 3") - 2, to: at("        }\n        Console") + 9}]]}}],
        [loopBody]]};
    const log = {id: 25, k: "ExprStmt", c: "call", s: at("Console.WriteLine"), e: at("Console.WriteLine") + 41, st: true, rows: [[name("Console.WriteLine", 26, "callee"),
        {t: "slot", role: "arg", b: {id: 29, k: "Binary", c: "operator", s: at("total + und"), e: at("total + und") + 21, st: false,
            rows: [[{t: "slot", role: "left", b: totalUse}, {t: "text", v: "+", style: "op"}, {t: "slot", role: "right", b: undef}]]}}]]};
    const mainBody = {t: "body", role: "body", list: "4:body", items: [
        {id: 2, k: "VarDecl", c: "variable", s: at("int total"), e: at("int total") + 14, st: true,
            rows: [[{t: "name", v: "int", node: 3, role: "type"}, {t: "var", v: "total", node: 8, kind: "local", ty: "int", from: at("int total") + 14, to: t.lastIndexOf("    }\n}") + 4}]]},
        forStmt, log]};
    const main = {id: 1, k: "FunctionDecl", c: "function", s: at("public override"), e: t.lastIndexOf("    }\n}") + 5, st: true,
        rows: [[{t: "text", v: "public", style: "kw"}, {t: "text", v: "override", style: "kw"}, {t: "name", v: "void", node: 40, role: "type"},
            {t: "var", v: "Main", node: 41, kind: "function", from: 0, to: t.length}], [mainBody]]};
    // クラス（PC-1）: メンバーの並びに Main がある
    const cls = {id: 50, k: "ClassDecl", c: "class", s: 0, e: t.length - 1, st: true,
        rows: [[{t: "text", v: "public", style: "kw"}, {t: "text", v: "class", style: "kw"}, {t: "text", v: "Program", style: "lit"},
            {t: "text", v: ":", style: "punct"}, {t: "name", v: "ComputerScript", node: 51, role: "type"}], [{t: "body", role: "members", list: "50:members", items: [main]}]]};
    return {
        analyzed: {type: "script_diagnostics", version: 1, viewKey: "k1", syntaxOk: true,
            diagnostics: [{code: "undeclared", severity: "error", message: "undefinedName is not declared", node: 31, range: {}}],
            blocks: {id: 0, k: "Program", c: "program", s: 0, e: t.length, st: true, rows: [[{t: "body", role: "body", list: "0:body", items: [cls]}]]}},
        catalog: {palette: [
            {group: "control", c: "control", label: "if", stmt: "if (true) {\n}", doc: {ja: "条件", en: "Condition"}},
            {group: "event", c: "event", label: "RedstoneChanged", stmt: "RedstoneChanged += (side, power) => {\n};", doc: {ja: "", en: "Redstone"}},
            {group: "value", c: "value", label: "0", expr: "0", doc: {ja: "整数", en: "Integer"}},
            {group: "Math", c: "operator", label: "Math.Abs", stmt: "Math.Abs(0);", expr: "Math.Abs(0)", doc: {ja: "", en: "Absolute"}},
        ]},
    };
}

const FIXTURE = process.env.LUNEX_BLOCKS_FIXTURE ? JSON.parse(readFileSync(process.env.LUNEX_BLOCKS_FIXTURE, "utf8")) : handMadeFixture();

/** 名前 v の札と、文字 needle の位置にある欄。 */
const findVar = (index, v) => index.vars.find(x => x.v === v);
const slotAt = (index, needle, nth = 0) => {
    const at = FIXTURE_TEXT.split(needle, nth + 1).join(needle).length;
    return index.slots.find(sl => sl.view.s === at);
};

test("ブロックの表示用データを索引し、並び・札・欄・診断を引ける", () => {
    const index = indexView(FIXTURE.analyzed.blocks);
    assert.ok(index.lists.size >= 4, "一番外側・クラス・Main・for の並び");
    for (const [ref, l] of index.lists) assert.match(ref, /^\d+:(body|then|else|members)$/), assert.ok(Array.isArray(l.items));
    assert.ok(findVar(index, "total") && findVar(index, "i"));
    const diags = diagnosticsByNode(FIXTURE.analyzed.diagnostics);
    const undef = FIXTURE.analyzed.diagnostics.find(d => d.message.includes("undefinedName"));
    assert.ok(undef, "診断");
    assert.ok(index.byId.has(undef.node), "診断の付け先はブロックか名前");
    assert.equal(diags.get(undef.node)[0], undef);
});

test("変数の札は範囲の中の欄にだけ置ける（for の i はループの外に置けない）", () => {
    const index = indexView(FIXTURE.analyzed.blocks);
    const i = findVar(index, "i");
    const total = findVar(index, "total");
    const inLoop = slotAt(index, "i;\n        }", 0) || index.slots.find(sl => FIXTURE_TEXT.slice(sl.view.s, sl.view.e) === "i" && sl.view.s > FIXTURE_TEXT.indexOf("+="));
    const afterLoop = index.slots.find(sl => FIXTURE_TEXT.slice(sl.view.s, sl.view.e) === "undefinedName");
    assert.ok(inLoop && afterLoop, "欄");
    assert.ok(canDropVar(i, inLoop.view));
    assert.ok(!canDropVar(i, afterLoop.view), "ループの後");
    assert.ok(canDropVar(total, inLoop.view) && canDropVar(total, afterLoop.view));
    assert.deepEqual(varsInScope(index, afterLoop.view).map(v => v.v).filter(v => v !== "Main"), ["total"]);
    assert.ok(varsInScope(index, inLoop.view).some(v => v.v === "i"));
    assert.ok(!canDropVar(null, inLoop.view));
});

test("パレットは置く場所と検索語で絞る", () => {
    const palette = FIXTURE.catalog.palette;
    const stmtGroups = paletteGroups(palette, {place: "stmt"});
    assert.ok(stmtGroups.every(g => g.items.every(i => i.stmt)));
    const exprGroups = paletteGroups(palette, {place: "expr"});
    assert.ok(exprGroups.length > 0 && exprGroups.every(g => g.items.every(i => i.expr)));
    const red = paletteGroups(palette, {place: "stmt", query: "REDSTONE changed"}).flatMap(g => g.items);
    const changed = red.find(i => i.label === "RedstoneChanged");
    assert.ok(changed, JSON.stringify(red.map(i => i.label)));
    assert.equal(changed.stmt, "RedstoneChanged += (side, power) => {\n};", "イベントは += で登録する（PC-3）");
    assert.ok(red.every(i => JSON.stringify(i).toLowerCase().includes("redstone")));
    assert.deepEqual(paletteGroups(palette, {place: "stmt", query: "no-such-thing"}), []);
    assert.ok(paletteGroups(palette, {place: "stmt", query: "条件", lang: "ja_jp"}).length > 0, "日本語の説明も検索する");
});

function fakeEditor(text) {
    let version = 1;
    return {
        text, sets: [],
        getText() { return this.text; },
        getVersion() { return version; },
        setText(t) { this.text = t; this.sets.push(t); version++; },
        type(t) { this.text = t; version++; },
    };
}

test("ブロックの操作は表示に使った文字と鍵で送り、書式化した文字に置き換える", async () => {
    const after = FIXTURE_TEXT.replace("        int total = 0;\n", "        int total = 0;\n        Console.WriteLine(1);\n");
    const srv = fakeServer((a, p) => {
        if (a === "script_open") return opened(FIXTURE_TEXT, "r0");
        if (a === "script_apply") return {type: "script_applied", version: p.version, stale: false, text: after, viewKey: "k2", diagnostics: [], blocks: FIXTURE.analyzed.blocks};
        if (a === "script_refactor") return {type: "script_refactor_rejected", version: p.version, reason: "used_after", detail: "total"};
    });
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.cs"});
    await doc.open();
    const editor = fakeEditor(FIXTURE_TEXT);
    const session = new BlockSession({doc, editor});
    assert.equal((await session.apply(Ops.remove(2))).reason, "stale_view", "表示がまだない");
    assert.ok(session.accept(FIXTURE.analyzed, FIXTURE_TEXT));
    const r = await session.apply(Ops.insert("4:body", 1, "Console.WriteLine(1);"));
    assert.ok(r.ok, JSON.stringify(r));
    const call = srv.calls.find(c => c.action === "script_apply");
    assert.equal(call.text, FIXTURE_TEXT);
    assert.equal(call.viewKey, FIXTURE.analyzed.viewKey);
    assert.deepEqual(call.op, {kind: "insert", list: "4:body", index: 1, code: "Console.WriteLine(1);"});
    assert.deepEqual(editor.sets, [after]);
    assert.equal(session.viewKey, "k2");
    assert.equal(session.text, after);
    // 文字の表示で入力した後は、次の解析まで送らない
    editor.type(after + "// typing");
    assert.equal((await session.apply(Ops.remove(2))).reason, "stale_view");
    assert.equal(srv.calls.filter(c => c.action === "script_apply").length, 1);
    // 書き換えが拒まれたら理由を返し、文字は変えない
    editor.type(after);
    const rej = await session.extract("4:body", 0, 0, "f");
    assert.deepEqual([rej.ok, rej.reason, rej.detail], [false, "used_after", "total"]);
    assert.equal(editor.text, after);
    assert.match(reasonText("used_after", "ja_jp"), /後で使/);
});

test("応答を待つ間に入力があれば、操作の結果で上書きしない", async () => {
    const srv = fakeServer((a, p) => a === "script_open" ? opened(FIXTURE_TEXT, "r0")
        : {type: "script_applied", version: p.version, stale: false, text: "public class Program : ComputerScript {\n    public override void Main() {}\n}\n", viewKey: "k9", diagnostics: [], blocks: FIXTURE.analyzed.blocks});
    const doc = new ScriptDocument({request: srv.request, docId: "ws/a.cs"});
    await doc.open();
    const editor = fakeEditor(FIXTURE_TEXT);
    const session = new BlockSession({doc, editor});
    session.accept(FIXTURE.analyzed, FIXTURE_TEXT);
    srv.holdReplies();
    const pending = session.apply(Ops.remove(2));
    assert.equal((await session.apply(Ops.remove(2))).reason, "busy", "応答を待つ間の 2 つ目");
    editor.type(FIXTURE_TEXT + "\n// new input");
    await srv.release([0]);
    const r = await pending;
    assert.equal(r.ok, false);
    assert.deepEqual(editor.sets, [], "入力を上書きしない");
});

test("折りたたみは道筋で覚える", () => {
    const session = new BlockSession({doc: null, editor: fakeEditor("")});
    session.toggleFold("/0.0/0");
    assert.ok(session.isFolded("/0.0/0"));
    session.toggleFold("/0.0/0");
    assert.ok(!session.isFolded("/0.0/0"));
});

test("ラベルは rows の部品を指し、見えない部品の診断は外側のブロックに出す（PK-1）", () => {
    const leaf = (id, v) => ({id, k: "Ident", c: "variable", rows: [[{t: "name", v, node: id, role: "name"}]]});
    const inner = {id: 2, k: "Call", c: "api", rows: [[{t: "name", v: "a.B", node: 3, role: "callee"}, {t: "slot", role: "arg", b: leaf(4, "x")}]]};
    const root = {id: 1, k: "Await", c: "control", rows: [[{t: "text", v: "await", style: "kw"}, {t: "slot", role: "operand", b: inner}]],
        cap: {ja: [[{rc: true}, {w: " に "}, {at: [0, 1, 0, 1]}]], en: [[{w: "give "}, {at: [0, 1, 0, 1]}, {w: " to "}, {rc: true}]], rc: leaf(5, "a")}};
    assert.equal(partAt(root, [0, 1]).role, "operand");
    assert.equal(partAt(root, [0, 1, 0, 1]).b.id, 4);
    assert.equal(captionLines(root, "ja_jp"), root.cap.ja);
    assert.equal(captionLines(root, "en_us"), root.cap.en);
    assert.equal(captionLines(leaf(9, "z"), "ja_jp"), null);
    const index = indexView(root);
    assert.ok(index.byId.has(5), "受け手も引ける");
    assert.deepEqual([...drawnNodes(root, {labels: true, lang: "ja"})].sort(), [1, 4, 5]);
    assert.deepEqual([...drawnNodes(root, {labels: false})].sort(), [1, 2, 3, 4]);
    const diags = new Map([[3, ["callee"]], [4, ["arg"]], [2, ["call"]]]);
    assert.deepEqual([...visibleDiagnostics(index, diags, {labels: true, lang: "ja"})], [[1, ["callee", "call"]], [4, ["arg"]]]);
    assert.deepEqual([...visibleDiagnostics(index, diags, {labels: false})].length, 3);
    const item = {label: "Mob.Forward", group: "Mob", stmt: "mob.Forward();", title: {ja: "前へ 1 マス進む", en: "move forward 1 block"}, doc: {ja: "", en: ""}};
    assert.equal(itemHeading(item, {labels: true, lang: "ja_jp"}), "前へ 1 マス進む");
    assert.equal(itemHeading(item, {labels: false, lang: "ja_jp"}), "Mob.Forward");
    assert.equal(paletteGroups([item], {place: "stmt", query: "マス", lang: "ja_jp"}).length, 1, "言葉でも検索できる");
    assert.deepEqual(Ops.insert("1:body", 0, "mob.Forward();", true), {kind: "insert", list: "1:body", index: 0, code: "mob.Forward();", task: true});
});

test("自作ブロックはパレットの先に並び、置ける所と検索に従う（PK-2）", () => {
    const own = {group: "own", label: "Hit", stmt: "Hit(mob, 0);", expr: "Hit(mob, 0)", title: {ja: "[target] を攻撃する", en: "[target] を攻撃する"}, doc: {ja: "", en: ""}, task: true};
    const api = {group: "Mob", label: "mob.Forward", stmt: "mob.Forward();", title: {ja: "前へ進む", en: "move forward"}, doc: {ja: "", en: ""}};
    assert.deepEqual(paletteGroups([own, api], {place: "any", lang: "ja_jp"}).map(g => g.group), ["own", "Mob"]);
    assert.deepEqual(paletteGroups([own, api], {place: "expr", lang: "ja_jp"}).map(g => g.items[0].label), ["Hit"]);
    assert.deepEqual(paletteGroups([own, api], {place: "stmt", query: "攻撃", lang: "en_us"}).map(g => g.group), ["own"]);
    // 補助クラスのものは、クラスの名前の見出しで続く。ファイルの名前でも探せる（PC-7c）
    const walk = {...own, group: "Walk", label: "Walk.Go", stmt: "Walk.Go(mob);", expr: null, title: {ja: "歩く", en: "歩く"}, doc: {ja: "補助クラス Walk（lib/Walk.cs）", en: "Helper class Walk (lib/Walk.cs)"}};
    assert.deepEqual(paletteGroups([own, walk, api], {place: "any", lang: "ja_jp"}).map(g => g.group), ["own", "Walk", "Mob"]);
    assert.deepEqual(paletteGroups([own, walk, api], {place: "any", query: "lib/walk", lang: "en_us"}).map(g => g.group), ["Walk"]);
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
