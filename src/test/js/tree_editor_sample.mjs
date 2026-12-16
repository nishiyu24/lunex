// ツリーエディタ（web/js/node-editor.js）の Lua 生成を DOM なしで動かし、TreeEditorOutputTest の入力を作る。
// 実行（プロジェクトのルートで）:
//   LUNEX_DUMP_CATALOG=true ./gradlew test --tests '*TreeEditorOutputTest*'   → build/editor_catalog_entity.json
//   node src/test/js/tree_editor_sample.mjs src/main/resources/web/js/node-editor.js build/editor_catalog_entity.json src/test/resources/web/tree_editor_sample.lua
// あわせて、エディタ側の検証（誰も書かない黒板のキー）・読み込み → 生成の往復・旧形式の通知も確かめる。
import fs from 'node:fs';
import path from 'node:path';
import {pathToFileURL} from 'node:url';

const [, , editorPath, catalogPath, outPath] = process.argv;
const {NodeEditor: E} = await import(pathToFileURL(path.resolve(editorPath)).href);
const catalog = JSON.parse(fs.readFileSync(catalogPath, 'utf8'));
E.mcLang = 'ja_jp';
for (const d of catalog.btNodes) E.defs[d.lua] = d;
if (!catalog.btBehaviors || !catalog.btBehaviors.includes('lunex:lumberjack')) throw new Error('btBehaviors missing');

const n = (type, params = {}, children = [], label = '') => {
    const node = E.newNode(type);
    node.label = label;
    for (const [k, v] of Object.entries(params)) node.params[k] = String(v);
    node.children = children;
    return node;
};
E.root = n('bt.priority', {}, [
    n('bt.sequence', {}, [
        n('bt.cond.hurt_by', {store: 'enemy', ticks: 100}),
        n('bt.action.attack_melee', {key: 'enemy', speed: 1.3}),
    ], 'retaliate "quoted" ]==] label'),
    n('bt.sequence', {}, [
        n('bt.cond.has', {key: 'home'}),
        n('bt.invert', {}, [n('bt.cond.near', {key: 'home', distance: 2})]),
        n('bt.action.move_to', {key: 'home', distance: 1.5}),
    ], 'go_home'),
    n('bt.parallel', {policy: 'any'}, [
        n('bt.action.shoot', {key: 'enemy', consume: 'false'}),
        n('bt.cooldown', {ticks: 40}, [n('bt.action.look_around')]),
    ]),
    n('bt.behavior', {id: 'lunex:lumberjack'}),
    n('bt.loop', {times: 0}, [n('bt.action.wait', {ticks: 20})]),
]);
E.replace = false;
E.inputs = 'home';

// 検証: 誰も書かないキーはエディタでも弾く
const bad = E.newNode('bt.action.mine');
bad.params.key = 'nowhere';
E.root.children.push(bad);
let rejected = '';
try { E.generateLua(); } catch (e) { rejected = e.message; }
if (!rejected.includes('nowhere')) throw new Error('expected rejection, got: ' + rejected);
E.root.children.pop();

const lua = E.generateLua();
fs.writeFileSync(outPath, lua, 'utf8');

// 往復: 読み込み → もう一度生成して同じ
E.loadLua(lua);
const again = E.generateLua();
if (again !== lua) throw new Error('round trip differs');
E.loadLua('--[[@NODE_GRAPH_DATA\n{}\n]]');
if (!E.notice.includes('旧ステートマシン')) throw new Error('legacy notice missing');
console.log('OK', lua.length);
