// docs/BEHAVIOR_TREE.md の「命令セット」章の表（ノード一覧）を、ノード台帳のカタログから作り直す。
// 実行（プロジェクトのルートで）:
//   LUNEX_DUMP_CATALOG=true ./gradlew test --tests '*TreeEditorOutputTest*'   → build/editor_catalog_entity.json
//   node src/test/js/gen_bt_reference.mjs build/editor_catalog_entity.json docs/BEHAVIOR_TREE.md
// 文書の <!-- BT_NODES:BEGIN --> と <!-- BT_NODES:END --> の間だけを書き換える。Lunex 本体のノードだけを載せる
// （カタログには GameTest 用アドオンのノード bt.action.spin も入るため、除外する）。
import fs from 'node:fs';

const [, , catalogPath, docPath] = process.argv;
const ADDON_NODES = new Set(['bt.action.spin']);
const catalog = JSON.parse(fs.readFileSync(catalogPath, 'utf8'));
const nodes = catalog.btNodes.filter(n => !ADDON_NODES.has(n.lua));

const fmtDefault = v => {
    if (typeof v === 'boolean') return '`' + v + '`';
    if (typeof v === 'string') return '`"' + v + '"`';
    return '`' + v + '`';
};
const paramCell = p => {
    let s = '`' + p.name + '`: ' + p.type + (p.required ? '（必須）' : ' = ' + fmtDefault(p.default));
    if (p.key) {
        const [rw, t] = p.key.split(':');
        s += '・' + (rw === 'read' ? '記憶を読む' : '記憶に書く') + '（' + t + '）';
    }
    return s;
};
const childCell = n => {
    if (n.maxChildren === 0) return '—';
    if (n.maxChildren === -1) return n.minChildren + ' 個以上';
    return n.minChildren === n.maxChildren ? n.minChildren + ' 個' : n.minChildren + '〜' + n.maxChildren + ' 個';
};
const sections = [['composite', '組み立て'], ['decorator', '修飾'], ['condition', '条件（`bt.cond.*`）'], ['action', '行動（`bt.action.*`）']];
const doc = fs.readFileSync(docPath, 'utf8');
const chapter = (doc.match(/^## (\d+)\. 命令セット/m) || [])[1];
if (!chapter) throw new Error(docPath + ' に「## N. 命令セット」の章がない');
const out = [];
sections.forEach(([kind, title], i) => {
    const ns = nodes.filter(n => n.kind === kind).sort((a, b) => a.name < b.name ? -1 : 1);
    const withChildren = kind === 'composite' || kind === 'decorator';
    out.push(`### ${chapter}.${i + 1} ${title}（${ns.length}）`, '');
    out.push(withChildren ? '| ノード | 子 | 引数（位置引数の順） | 説明 |' : '| ノード | 引数（位置引数の順） | 説明 |');
    out.push(withChildren ? '| :--- | :--- | :--- | :--- |' : '| :--- | :--- | :--- |');
    for (const n of ns) {
        const ps = n.params.map(paramCell).join('<br>') || '—';
        const desc = n.desc.replaceAll('黒板', '記憶');   // 文書では「記憶」と呼ぶ（ゲーム内の説明文は「黒板」のまま）
        out.push(withChildren ? `| \`${n.lua}\` | ${childCell(n)} | ${ps} | ${desc} |` : `| \`${n.lua}\` | ${ps} | ${desc} |`);
    }
    out.push('');
});

const begin = '<!-- BT_NODES:BEGIN -->', end = '<!-- BT_NODES:END -->';
const a = doc.indexOf(begin), b = doc.indexOf(end);
if (a < 0 || b < a) throw new Error(docPath + ' に ' + begin + ' / ' + end + ' がない');
fs.writeFileSync(docPath, doc.slice(0, a + begin.length) + '\n' + out.join('\n') + doc.slice(b));
console.log(`${nodes.length} ノードを書き出しました`);
